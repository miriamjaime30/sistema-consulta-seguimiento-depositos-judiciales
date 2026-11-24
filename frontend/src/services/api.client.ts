import { ApiError, ProblemDetails } from '../types/api.types'

const BASE_URL = import.meta.env.VITE_API_URL || '/api/v1'
export const AUTH_TOKEN_STORAGE_KEY = 'pj_auth_token'
export const REFRESH_TOKEN_STORAGE_KEY = 'pj_refresh_token'

type UnauthorizedListener = () => void

/**
 * Decodifica únicamente el campo `exp` del JWT sin validar firma criptográfica
 * (la firma RS256 se valida exclusivamente en API Gateway y microservicios).
 * Sirve únicamente para evitar enviar tokens evidentemente expirados desde el cliente.
 */
function isJwtLocallyExpired(token: string): boolean {
  try {
    const parts = token.split('.')
    if (parts.length !== 3) return true
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/')
    const payload = JSON.parse(atob(base64)) as { exp?: unknown }
    if (typeof payload.exp !== 'number' || !Number.isFinite(payload.exp)) {
      return true
    }
    return payload.exp * 1000 <= Date.now()
  } catch {
    return true
  }
}

class ApiClient {
  private unauthorizedListeners = new Set<UnauthorizedListener>()

  onUnauthorized(listener: UnauthorizedListener): () => void {
    this.unauthorizedListeners.add(listener)
    return () => {
      this.unauthorizedListeners.delete(listener)
    }
  }

  private notifyUnauthorized(): void {
    try {
      sessionStorage.removeItem(AUTH_TOKEN_STORAGE_KEY)
      sessionStorage.removeItem(REFRESH_TOKEN_STORAGE_KEY)
    } catch {
      // Ignorar si sessionStorage no está disponible
    }
    this.unauthorizedListeners.forEach((listener) => {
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

  private generateCorrelationId(): string {
    if (typeof crypto !== 'undefined' && crypto.randomUUID) {
      return crypto.randomUUID()
    }
    return 'fe-' + Math.random().toString(36).substring(2, 15)
  }

  private isPublicAuthEndpoint(endpoint: string): boolean {
    return endpoint.includes('/auth/login') || endpoint.includes('/auth/refresh')
  }

  private extractErrorMessage(payload: ProblemDetails | undefined, fallback: string): string {
    if (!payload) return fallback
    if (typeof payload.detail === 'string' && payload.detail.trim()) {
      return payload.detail
    }
    if (typeof payload.mensaje === 'string' && payload.mensaje.trim()) {
      if (Array.isArray(payload.errores) && payload.errores.length > 0) {
        return `${payload.mensaje}: ${payload.errores.join('; ')}`
      }
      return payload.mensaje
    }
    if (typeof payload.title === 'string' && payload.title.trim()) {
      return payload.title
    }
    if (typeof payload.error === 'string' && payload.error.trim()) {
      return payload.error
    }
    return fallback
  }

  async request<T>(endpoint: string, options: RequestInit = {}): Promise<T> {
    const url = endpoint.startsWith('http') ? endpoint : `${BASE_URL}${endpoint}`
    const isPublicAuth = this.isPublicAuthEndpoint(endpoint)

    const headers = new Headers(options.headers || {})
    if (!headers.has('Content-Type') && !(options.body instanceof FormData)) {
      headers.set('Content-Type', 'application/json')
    }
    if (!headers.has('Accept')) {
      headers.set('Accept', 'application/json, application/problem+json')
    }

    if (!isPublicAuth && !headers.has('Authorization')) {
      const token = this.getValidToken()
      if (token) {
        if (isJwtLocallyExpired(token)) {
          this.notifyUnauthorized()
          throw new ApiError(401, 'Su sesión ha expirado. Por favor inicie sesión nuevamente.')
        }
        headers.set('Authorization', `Bearer ${token}`)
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

        // Ante 401 en rutas protegidas, invalidar sesión local y notificar al AuthContext
        if (response.status === 401 && !isPublicAuth) {
          this.notifyUnauthorized()
        }

        throw new ApiError(response.status, errorMessage, problemDetails)
      }

      if (response.status === 204) {
        return {} as T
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
