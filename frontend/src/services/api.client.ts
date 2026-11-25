import { ApiError, ProblemDetails } from '../types/api.types'
import type { TokenResponse } from '../types/auth.types'

const BASE_URL = import.meta.env.VITE_API_URL || '/api/v1'
export const AUTH_TOKEN_STORAGE_KEY = 'pj_auth_token'
export const REFRESH_TOKEN_STORAGE_KEY = 'pj_refresh_token'

type UnauthorizedListener = () => void
type TokenRefreshedListener = () => void

/**
 * Decodifica el payload Base64URL (UTF-8) de un JWT únicamente para lectura visual/expiración local.
 * No valida la firma criptográfica RS256 (responsabilidad exclusiva del Gateway y microservicios).
 */
export function decodeJwtPayload(token: string): Record<string, unknown> | null {
  try {
    const parts = token.split('.')
    if (parts.length !== 3 || !parts[1]) return null
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/')
    const padLength = (4 - (base64.length % 4)) % 4
    const padded = base64 + '='.repeat(padLength)
    const jsonPayload = decodeURIComponent(
      atob(padded)
        .split('')
        .map((c) => '%' + ('00' + c.charCodeAt(0).toString(16)).slice(-2))
        .join('')
    )
    const parsed = JSON.parse(jsonPayload)
    return typeof parsed === 'object' && parsed !== null ? (parsed as Record<string, unknown>) : null
  } catch {
    return null
  }
}

/**
 * Comprueba únicamente el claim `exp` del JWT para evitar enviar tokens evidentemente expirados.
 */
function isJwtLocallyExpired(token: string): boolean {
  const payload = decodeJwtPayload(token)
  if (!payload || typeof payload.exp !== 'number' || !Number.isFinite(payload.exp)) {
    return true
  }
  return payload.exp * 1000 <= Date.now()
}

class ApiClient {
  private unauthorizedListeners = new Set<UnauthorizedListener>()
  private tokenRefreshedListeners = new Set<TokenRefreshedListener>()
  private refreshPromise: Promise<string | null> | null = null

  onUnauthorized(listener: UnauthorizedListener): () => void {
    this.unauthorizedListeners.add(listener)
    return () => {
      this.unauthorizedListeners.delete(listener)
    }
  }

  onTokenRefreshed(listener: TokenRefreshedListener): () => void {
    this.tokenRefreshedListeners.add(listener)
    return () => {
      this.tokenRefreshedListeners.delete(listener)
    }
  }

  private clearStoredTokens(): void {
    try {
      sessionStorage.removeItem(AUTH_TOKEN_STORAGE_KEY)
      sessionStorage.removeItem(REFRESH_TOKEN_STORAGE_KEY)
    } catch {
      // Ignorar si sessionStorage no está disponible
    }
  }

  private notifyUnauthorized(): void {
    this.clearStoredTokens()
    this.unauthorizedListeners.forEach((listener) => {
      try {
        listener()
      } catch {
        // Aislar fallos de listeners UI
      }
    })
  }

  private notifyTokenRefreshed(): void {
    this.tokenRefreshedListeners.forEach((listener) => {
      try {
        listener()
      } catch {
        // Aislar fallos de listeners UI
      }
    })
  }

  private getValidToken(): string | null {
    try {
      return sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)
    } catch {
      return null
    }
  }

  private getRefreshToken(): string | null {
    try {
      const value = sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)
      return value && value.trim() ? value.trim() : null
    } catch {
      return null
    }
  }

  private generateCorrelationId(): string {
    if (typeof crypto !== 'undefined' && crypto.randomUUID) {
      return crypto.randomUUID()
    }
    return 'fe-' + Math.random().toString(36).substring(2, 15)
  }

  private isPublicAuthEndpoint(endpoint: string): boolean {
    return endpoint.includes('/auth/login') || endpoint.includes('/auth/refresh')
  }

  private isLogoutEndpoint(endpoint: string): boolean {
    return endpoint.includes('/auth/logout')
  }

  private async tryRefreshAccessToken(): Promise<string | null> {
    if (this.refreshPromise) {
      return this.refreshPromise
    }

    const refreshToken = this.getRefreshToken()
    if (!refreshToken) {
      return null
    }

    this.refreshPromise = (async () => {
      try {
        const response = await fetch(`${BASE_URL}/auth/refresh`, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            Accept: 'application/json, application/problem+json',
            'X-Correlation-Id': this.generateCorrelationId(),
          },
          body: JSON.stringify({ refreshToken }),
        })

        if (!response.ok) {
          this.notifyUnauthorized()
          return null
        }

        const data = (await response.json()) as TokenResponse
        if (!data?.accessToken) {
          this.notifyUnauthorized()
          return null
        }

        try {
          sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, data.accessToken)
          if (data.refreshToken) {
            sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, data.refreshToken)
          }
        } catch {
          return null
        }

        this.notifyTokenRefreshed()
        return data.accessToken
      } catch {
        this.notifyUnauthorized()
        return null
      } finally {
        this.refreshPromise = null
      }
    })()

    return this.refreshPromise
  }

  private formatInvalidParams(invalidParams: ProblemDetails['invalidParams']): string {
    if (!invalidParams) return ''
    if (Array.isArray(invalidParams)) {
      return invalidParams
        .map((item) => (item?.name && item?.reason ? `${item.name}: ${item.reason}` : ''))
        .filter(Boolean)
        .join('; ')
    }
    if (typeof invalidParams === 'object') {
      return Object.entries(invalidParams)
        .map(([field, reason]) => `${field}: ${reason}`)
        .join('; ')
    }
    return ''
  }

  private extractErrorMessage(payload: ProblemDetails | undefined, fallback: string): string {
    if (!payload) return fallback
    const invalidParamsText = this.formatInvalidParams(payload.invalidParams)

    if (typeof payload.detail === 'string' && payload.detail.trim()) {
      return invalidParamsText ? `${payload.detail} (${invalidParamsText})` : payload.detail
    }
    if (typeof payload.mensaje === 'string' && payload.mensaje.trim()) {
      if (Array.isArray(payload.errores) && payload.errores.length > 0) {
        return `${payload.mensaje}: ${payload.errores.join('; ')}`
      }
      return payload.mensaje
    }
    if (typeof payload.title === 'string' && payload.title.trim()) {
      return invalidParamsText ? `${payload.title}: ${invalidParamsText}` : payload.title
    }
    if (typeof payload.error === 'string' && payload.error.trim()) {
      return payload.error
    }
    return fallback
  }

  async request<T>(endpoint: string, options: RequestInit = {}, hasRetriedAfterRefresh = false): Promise<T> {
    const url = endpoint.startsWith('http') ? endpoint : `${BASE_URL}${endpoint}`
    const isPublicAuth = this.isPublicAuthEndpoint(endpoint)
    const isLogout = this.isLogoutEndpoint(endpoint)

    const headers = new Headers(options.headers || {})
    if (!headers.has('Content-Type') && !(options.body instanceof FormData)) {
      headers.set('Content-Type', 'application/json')
    }
    if (!headers.has('Accept')) {
      headers.set('Accept', 'application/json, application/problem+json')
    }

    let attemptedRefreshBeforeSend = false
    if (!isPublicAuth && !isLogout && !headers.has('Authorization')) {
      const token = this.getValidToken()
      if (token) {
        if (isJwtLocallyExpired(token)) {
          if (this.getRefreshToken()) {
            const refreshed = await this.tryRefreshAccessToken()
            if (!refreshed) {
              throw new ApiError(401, 'Su sesión ha expirado. Por favor inicie sesión nuevamente.')
            }
            attemptedRefreshBeforeSend = true
            headers.set('Authorization', `Bearer ${refreshed}`)
          } else {
            this.notifyUnauthorized()
            throw new ApiError(401, 'Su sesión ha expirado. Por favor inicie sesión nuevamente.')
          }
        } else {
          headers.set('Authorization', `Bearer ${token}`)
        }
      }
    }

    if (!headers.has('X-Correlation-Id')) {
      headers.set('X-Correlation-Id', this.generateCorrelationId())
    }

    try {
      const response = await fetch(url, {
        ...options,
        headers,
      })

      if (!response.ok) {
        let problemDetails: ProblemDetails | undefined
        let errorMessage = `HTTP error ${response.status} ${response.statusText}`.trim()

        const contentType = response.headers.get('content-type')
        if (contentType && (contentType.includes('json') || contentType.includes('problem'))) {
          try {
            problemDetails = (await response.json()) as ProblemDetails
            errorMessage = this.extractErrorMessage(problemDetails, errorMessage)
          } catch {
            // Ignorar fallo de parseo JSON en cuerpo de error sin exponer tokens
          }
        }

        // Ante 401 en rutas protegidas (excluyendo /auth/logout), intentar rotación única si existe refresh token
        if (response.status === 401 && !isPublicAuth && !isLogout) {
          if (!hasRetriedAfterRefresh && !attemptedRefreshBeforeSend && this.getRefreshToken()) {
            const refreshed = await this.tryRefreshAccessToken()
            if (refreshed) {
              const retryHeaders = new Headers(options.headers || {})
              retryHeaders.set('Authorization', `Bearer ${refreshed}`)
              return this.request<T>(endpoint, { ...options, headers: retryHeaders }, true)
            }
            throw new ApiError(401, errorMessage, problemDetails)
          }
          this.notifyUnauthorized()
        }

        throw new ApiError(response.status, errorMessage, problemDetails)
      }

      if (response.status === 204) {
        return {} as T
      }

      if (typeof response.text === 'function') {
        const rawText = await response.text()
        if (!rawText.trim()) {
          return {} as T
        }
        return JSON.parse(rawText) as T
      }

      return (await response.json()) as T
    } catch (error) {
      if (error instanceof ApiError) {
        throw error
      }
      throw new ApiError(
        0,
        error instanceof Error ? error.message : 'Error de conexión con el servicio'
      )
    }
  }

  get<T>(endpoint: string, headers?: HeadersInit): Promise<T> {
    return this.request<T>(endpoint, { method: 'GET', headers })
  }

  post<T>(endpoint: string, data?: unknown, headers?: HeadersInit): Promise<T> {
    return this.request<T>(endpoint, {
      method: 'POST',
      body: data ? JSON.stringify(data) : undefined,
      headers,
    })
  }

  put<T>(endpoint: string, data?: unknown, headers?: HeadersInit): Promise<T> {
    return this.request<T>(endpoint, {
      method: 'PUT',
      body: data ? JSON.stringify(data) : undefined,
      headers,
    })
  }

  delete<T>(endpoint: string, headers?: HeadersInit): Promise<T> {
    return this.request<T>(endpoint, { method: 'DELETE', headers })
  }
}

export const apiClient = new ApiClient()
