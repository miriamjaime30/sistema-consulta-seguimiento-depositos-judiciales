import { ApiError, ProblemDetails } from '../types/api.types'
import type { TokenResponse } from '../types/auth.types'

const BASE_URL = import.meta.env.VITE_API_URL || '/api/v1'
export const AUTH_TOKEN_STORAGE_KEY = 'pj_auth_token'
export const REFRESH_TOKEN_STORAGE_KEY = 'pj_refresh_token'

/**
 * Tipo RFC 7807 con el que identity-service responde (401) cuando la contraseña actual enviada a
 * POST /api/v1/auth/change-password no es correcta. Esa comprobación ocurre después de autenticar el JWT,
 * por lo que no indica un problema de sesión. Los rechazos de sesión del gateway y del identity-service
 * usan otro tipo (`https://pj.ayacucho.gob.pe/errors/unauthorized`) y siguen el tratamiento habitual.
 */
const TIPO_CONTRASENA_ACTUAL_INCORRECTA = 'urn:pj-ayacucho:problem:invalid-credentials'

/**
 * Motivo por el que se invalida la sesión local:
 * - 'sesion-expirada': hay evidencia local de que el token de acceso venció según su propio `exp`
 *   y no existe un token de renovación con el que continuar la sesión.
 * - 'sesion-no-validada': el servidor rechazó la sesión sin que conste un vencimiento. Incluye la renovación
 *   rechazada: el token de renovación es opaco y el servidor responde igual si venció, fue revocado o no es
 *   válido, por lo que no se afirma que la sesión haya expirado. También el 401 de un recurso tras una
 *   renovación correcta o con un token de acceso aún vigente.
 */
export type UnauthorizedReason = 'sesion-expirada' | 'sesion-no-validada'
type UnauthorizedListener = (reason: UnauthorizedReason) => void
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

/** Error que el navegador emite al cancelar una petición. Se identifica por nombre: no siempre hereda de Error. */
function isAbortError(error: unknown): boolean {
  return typeof error === 'object' && error !== null && (error as { name?: unknown }).name === 'AbortError'
}

/** La sesión cambió (inicio o cierre de sesión) mientras la petición estaba en curso: se descarta sin reintentos. */
const MENSAJE_SESION_CAMBIADA = 'La sesión cambió mientras se procesaba la solicitud.'

class ApiClient {
  private unauthorizedListeners = new Set<UnauthorizedListener>()
  private tokenRefreshedListeners = new Set<TokenRefreshedListener>()
  private refreshPromise: Promise<TokenResponse> | null = null
  // Época de sesión que originó refreshPromise: solo peticiones de esa misma sesión pueden compartirla.
  private refreshPromiseEpoch = -1
  private sessionEpoch = 0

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

  storeTokens(accessToken: string, refreshToken?: string | null): void {
    this.sessionEpoch += 1
    try {
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, accessToken)
      if (refreshToken) {
        sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, refreshToken)
      } else {
        // Sesión nueva sin token de renovación propio: no debe heredar el de una sesión anterior.
        sessionStorage.removeItem(REFRESH_TOKEN_STORAGE_KEY)
      }
    } catch {
      // Ignorar si sessionStorage no está disponible
    }
  }

  clearAccessTokenOnly(): void {
    try {
      sessionStorage.removeItem(AUTH_TOKEN_STORAGE_KEY)
    } catch {
      // Ignorar si sessionStorage no está disponible
    }
  }

  clearTokens(): void {
    this.sessionEpoch += 1
    try {
      sessionStorage.removeItem(AUTH_TOKEN_STORAGE_KEY)
      sessionStorage.removeItem(REFRESH_TOKEN_STORAGE_KEY)
    } catch {
      // Ignorar si sessionStorage no está disponible
    }
  }

  hasRefreshToken(): boolean {
    return this.getRefreshToken() !== null
  }

  private notifyUnauthorized(reason: UnauthorizedReason): void {
    this.clearTokens()
    this.unauthorizedListeners.forEach((listener) => {
      try {
        listener(reason)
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
    return (
      endpoint.includes('/auth/login') ||
      endpoint.includes('/auth/refresh') ||
      endpoint.includes('/auth/password-recovery/request') ||
      endpoint.includes('/auth/password-recovery/confirm')
    )
  }

  private isLogoutEndpoint(endpoint: string): boolean {
    return endpoint.includes('/auth/logout')
  }

  /**
   * 401 de cambio de contraseña por contraseña actual incorrecta (ver TIPO_CONTRASENA_ACTUAL_INCORRECTA).
   * Solo se reconoce en ese endpoint y con ese tipo exacto; cualquier otro 401 se trata como rechazo de sesión.
   */
  private isCurrentPasswordRejection(endpoint: string, status: number, problemDetails?: ProblemDetails): boolean {
    return (
      status === 401 &&
      endpoint.includes('/auth/change-password') &&
      problemDetails?.type === TIPO_CONTRASENA_ACTUAL_INCORRECTA
    )
  }

  private async readProblemDetails(response: Response): Promise<{ problemDetails?: ProblemDetails; errorMessage: string }> {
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

    return { problemDetails, errorMessage }
  }

  /**
   * Renueva de forma single-flight el par accessToken/refreshToken contra POST /api/v1/auth/refresh.
   * - Si backend rechaza con 400/401/403/423 (token inválido, expirado o revocado), limpia sesión y notifica 401.
   * - Si falla por infraestructura (ej. 503 o error de red), preserva refreshToken sin bucles y propaga ApiError real.
   */
  async refreshSession(): Promise<TokenResponse> {
    // Single-flight por sesión: una renovación pendiente de una sesión anterior no se comparte con la actual.
    if (this.refreshPromise && this.refreshPromiseEpoch === this.sessionEpoch) {
      return this.refreshPromise
    }

    const refreshToken = this.getRefreshToken()
    if (!refreshToken) {
      throw new ApiError(401, 'No hay token de refresco disponible.')
    }

    const startEpoch = this.sessionEpoch

    const flight: Promise<TokenResponse> = (async () => {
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
          const { problemDetails, errorMessage } = await this.readProblemDetails(response)
          const isAuthRejection =
            response.status === 400 ||
            response.status === 401 ||
            response.status === 403 ||
            response.status === 423

          if (isAuthRejection && startEpoch === this.sessionEpoch) {
            // El servidor no distingue un token de renovación vencido de uno revocado o inválido:
            // no hay evidencia suficiente para afirmar que la sesión expiró.
            this.notifyUnauthorized('sesion-no-validada')
          }

          throw new ApiError(response.status, errorMessage, problemDetails)
        }

        const data = (await response.json()) as TokenResponse
        if (!data?.accessToken || !data.accessToken.trim()) {
          if (startEpoch === this.sessionEpoch) {
            this.notifyUnauthorized('sesion-no-validada')
          }
          throw new ApiError(401, 'La respuesta de renovación no incluyó un token de acceso válido.')
        }

        // Evitar resucitar sesión si el usuario cerró sesión manualmente mientras refresh estaba en vuelo
        if (startEpoch !== this.sessionEpoch || this.getRefreshToken() !== refreshToken) {
          throw new ApiError(401, 'La sesión fue cerrada durante la renovación.')
        }

        sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, data.accessToken)
        if (data.refreshToken) {
          sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, data.refreshToken)
        }

        this.notifyTokenRefreshed()
        return data
      } catch (err) {
        if (err instanceof ApiError) {
          throw err
        }
        throw new ApiError(
          0,
          err instanceof Error ? err.message : 'Error de conexión al renovar la sesión.'
        )
      }
    })().finally(() => {
      // Solo la renovación vigente libera la referencia: una anterior no borra la de una sesión nueva.
      if (this.refreshPromise === flight) {
        this.refreshPromise = null
      }
    })

    this.refreshPromise = flight
    this.refreshPromiseEpoch = startEpoch
    return flight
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

  private parseContentDispositionFilename(headerValue: string | null): string | null {
    if (!headerValue) return null

    const utf8Match = /filename\*=UTF-8''([^;\r\n]+)/i.exec(headerValue)
    if (utf8Match?.[1]) {
      try {
        return decodeURIComponent(utf8Match[1].trim().replace(/^"|"$/g, ''))
      } catch {
        return utf8Match[1].trim().replace(/^"|"$/g, '')
      }
    }

    const quotedMatch = /filename="([^"]+)"/i.exec(headerValue)
    if (quotedMatch?.[1]) {
      return quotedMatch[1].trim()
    }

    const plainMatch = /filename=([^;\r\n]+)/i.exec(headerValue)
    return plainMatch?.[1]?.trim() || null
  }

  private async executeFetch(
    endpoint: string,
    options: RequestInit = {},
    defaultAccept: string,
    hasRetriedAfterRefresh = false,
    // Época de sesión en la que se inició la petición; los reintentos la heredan.
    requestEpoch = this.sessionEpoch
  ): Promise<Response> {
    const url = endpoint.startsWith('http') ? endpoint : `${BASE_URL}${endpoint}`
    const isPublicAuth = this.isPublicAuthEndpoint(endpoint)
    const isLogout = this.isLogoutEndpoint(endpoint)

    const headers = new Headers(options.headers || {})
    if (!headers.has('Content-Type') && !(options.body instanceof FormData)) {
      headers.set('Content-Type', 'application/json')
    }
    if (!headers.has('Accept')) {
      headers.set('Accept', defaultAccept)
    }

    let attemptedRefreshBeforeSend = false
    let sentBearerToken: string | null = null

    if (!isPublicAuth && !isLogout && !headers.has('Authorization')) {
      const token = this.getValidToken()
      const hasRefresh = this.hasRefreshToken()

      if ((!token && hasRefresh) || (token && isJwtLocallyExpired(token) && hasRefresh)) {
        const refreshed = await this.refreshSession()
        if (requestEpoch !== this.sessionEpoch) {
          throw new ApiError(401, MENSAJE_SESION_CAMBIADA)
        }
        attemptedRefreshBeforeSend = true
        sentBearerToken = refreshed.accessToken
        headers.set('Authorization', `Bearer ${refreshed.accessToken}`)
      } else if (token && isJwtLocallyExpired(token)) {
        this.notifyUnauthorized('sesion-expirada')
        throw new ApiError(401, 'Su sesión ha expirado. Por favor inicie sesión nuevamente.')
      } else if (token) {
        sentBearerToken = token
        headers.set('Authorization', `Bearer ${token}`)
      }
    }

    if (!headers.has('X-Correlation-Id')) {
      headers.set('X-Correlation-Id', this.generateCorrelationId())
    }

    if (options.signal?.aborted) {
      throw new DOMException('La solicitud fue cancelada.', 'AbortError')
    }

    try {
      const response = await fetch(url, {
        ...options,
        headers,
      })

      if (!response.ok) {
        const { problemDetails, errorMessage } = await this.readProblemDetails(response)

        // Ante 401 en rutas protegidas (excluyendo /auth/logout y endpoints públicos), intentar rotación única si procede
        // Una contraseña actual incorrecta no invalida la sesión: no se renueva ni se cierra la sesión.
        if (
          response.status === 401 &&
          !isPublicAuth &&
          !isLogout &&
          !this.isCurrentPasswordRejection(endpoint, response.status, problemDetails)
        ) {
          // El 401 pertenece a una sesión que ya no está activa: no se reintenta con las credenciales
          // de la sesión actual ni se invalida esta.
          if (requestEpoch !== this.sessionEpoch) {
            throw new ApiError(401, MENSAJE_SESION_CAMBIADA)
          }

          if (!hasRetriedAfterRefresh && !attemptedRefreshBeforeSend) {
            const latestToken = this.getValidToken()
            if (
              latestToken &&
              sentBearerToken &&
              latestToken !== sentBearerToken &&
              !isJwtLocallyExpired(latestToken)
            ) {
              const retryHeaders = new Headers(options.headers || {})
              retryHeaders.set('Authorization', `Bearer ${latestToken}`)
              return this.executeFetch(endpoint, { ...options, headers: retryHeaders }, defaultAccept, true, requestEpoch)
            }

            if (this.hasRefreshToken()) {
              const refreshed = await this.refreshSession()
              if (requestEpoch !== this.sessionEpoch) {
                throw new ApiError(401, MENSAJE_SESION_CAMBIADA)
              }
              const retryHeaders = new Headers(options.headers || {})
              retryHeaders.set('Authorization', `Bearer ${refreshed.accessToken}`)
              return this.executeFetch(endpoint, { ...options, headers: retryHeaders }, defaultAccept, true, requestEpoch)
            }
          }
          // 401 final del recurso: tras una renovación correcta, o con un token aún vigente según su exp.
          this.notifyUnauthorized('sesion-no-validada')
        }

        throw new ApiError(response.status, errorMessage, problemDetails)
      }

      return response
    } catch (error) {
      if (error instanceof ApiError) {
        throw error
      }
      if (isAbortError(error)) {
        throw error
      }
      throw new ApiError(
        0,
        error instanceof Error ? error.message : 'Error de conexión con el servicio'
      )
    }
  }

  async request<T>(endpoint: string, options: RequestInit = {}, hasRetriedAfterRefresh = false): Promise<T> {
    const response = await this.executeFetch(
      endpoint,
      options,
      'application/json, application/problem+json',
      hasRetriedAfterRefresh
    )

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
  }

  async getBlob(
    endpoint: string,
    headers?: HeadersInit,
    signal?: AbortSignal
  ): Promise<{ blob: Blob; filename: string | null; contentType: string | null; sha256: string | null }> {
    const response = await this.executeFetch(
      endpoint,
      { method: 'GET', headers, signal },
      'application/pdf, application/octet-stream, application/problem+json'
    )

    const blob = await response.blob()
    const contentDisposition = response.headers.get('content-disposition')
    return {
      blob,
      filename: this.parseContentDispositionFilename(contentDisposition),
      contentType: response.headers.get('content-type'),
      sha256: response.headers.get('x-report-sha256'),
    }
  }

  get<T>(endpoint: string, headers?: HeadersInit, signal?: AbortSignal): Promise<T> {
    return this.request<T>(endpoint, { method: 'GET', headers, signal })
  }

  post<T>(endpoint: string, data?: unknown, headers?: HeadersInit, signal?: AbortSignal): Promise<T> {
    return this.request<T>(endpoint, {
      method: 'POST',
      body: data ? JSON.stringify(data) : undefined,
      headers,
      signal,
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
