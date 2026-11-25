import { AuthTokenResponse, LoginRequest, TokenResponse, UserPrincipal } from '../types/auth.types'
import {
  apiClient,
  AUTH_TOKEN_STORAGE_KEY,
  REFRESH_TOKEN_STORAGE_KEY,
  decodeJwtPayload,
} from './api.client'

/**
 * Servicio cliente de autenticación para identity-service (vía API Gateway).
 *
 * Notas de seguridad y arquitectura:
 * - El backend (`identity-service`) entrega Access/Refresh Tokens en el JSON de respuesta
 *   y el API Gateway autentica solicitudes protegidas mediante cabecera `Authorization: Bearer <JWT>`.
 * - Se emplea `sessionStorage` para aislar la sesión a la pestaña activa y evitar persistencia
 *   prolongada en disco (a diferencia de `localStorage`). Dado que `sessionStorage` es legible por
 *   JavaScript ante XSS, resulta obligatorio mantener codificación segura en DOM y políticas CSP.
 * - `decodeToken()` únicamente lee el payload Base64URL para fines de presentación de interfaz;
 *   NO valida la firma criptográfica RS256. La verificación criptográfica y la autorización real
 *   siempre recaen en `api-gateway` (JWKS) y en cada microservicio (`@PreAuthorize`).
 */
export class AuthService {
  async login(credentials: LoginRequest): Promise<AuthTokenResponse> {
    const response = await apiClient.post<AuthTokenResponse>('/auth/login', credentials)
    if (response?.accessToken) {
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, response.accessToken)
      if (response.refreshToken) {
        sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, response.refreshToken)
      }
    }
    return response
  }

  async refreshSession(): Promise<TokenResponse> {
    const refreshToken = sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)
    if (!refreshToken) {
      throw new Error('No hay token de refresco disponible.')
    }
    const response = await apiClient.post<TokenResponse>('/auth/refresh', { refreshToken })
    if (response?.accessToken) {
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, response.accessToken)
      if (response.refreshToken) {
        sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, response.refreshToken)
      }
    }
    return response
  }

  /**
   * Limpia inmediatamente el almacenamiento local y revoca de forma best-effort
   * el refresh token en identity-service (`POST /api/v1/auth/logout`) cuando
   * existe una sesión vigente en Bearer.
   */
  logout(): void {
    let accessToken: string | null = null
    let refreshToken: string | null = null

    try {
      accessToken = sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)
      refreshToken = sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)
      sessionStorage.removeItem(AUTH_TOKEN_STORAGE_KEY)
      sessionStorage.removeItem(REFRESH_TOKEN_STORAGE_KEY)
    } catch {
      return
    }

    if (accessToken && refreshToken) {
      const parsed = this.decodeToken(accessToken)
      if (parsed && !this.isExpired(parsed)) {
        void apiClient
          .post<void>(
            '/auth/logout',
            { refreshToken },
            { Authorization: `Bearer ${accessToken}` }
          )
          .catch(() => {
            // La sesión local ya fue revocada; ignorar errores de red durante el cierre best-effort
          })
      }
    }
  }

  /**
   * Elimina únicamente las credenciales en navegador (por ejemplo, tras detectar expiración o 401).
   */
  clearLocalSession(): void {
    try {
      sessionStorage.removeItem(AUTH_TOKEN_STORAGE_KEY)
      sessionStorage.removeItem(REFRESH_TOKEN_STORAGE_KEY)
    } catch {
      // Ignorar si sessionStorage no está disponible
    }
  }

  getToken(): string | null {
    try {
      return sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)
    } catch {
      return null
    }
  }

  isExpired(user: Pick<UserPrincipal, 'exp'> | null, nowMs: number = Date.now()): boolean {
    if (!user || typeof user.exp !== 'number' || !Number.isFinite(user.exp)) {
      return true
    }
    return user.exp * 1000 <= nowMs
  }

  decodeToken(token: string): UserPrincipal | null {
    const claims = decodeJwtPayload(token)
    if (!claims) {
      return null
    }
    const sub = typeof claims.sub === 'string' ? claims.sub : ''
    if (!sub) {
      return null
    }

    return {
      id: sub,
      username: typeof claims.username === 'string' && claims.username ? claims.username : sub,
      correo: typeof claims.correo === 'string' ? claims.correo : '',
      roles: Array.isArray(claims.roles) ? claims.roles.filter((r): r is string => typeof r === 'string') : [],
      authorities: Array.isArray(claims.authorities)
        ? claims.authorities.filter((a): a is string => typeof a === 'string')
        : [],
      exp: typeof claims.exp === 'number' && Number.isFinite(claims.exp) ? claims.exp : undefined,
    }
  }

  getCurrentUser(): UserPrincipal | null {
    const token = this.getToken()
    if (!token) return null

    const user = this.decodeToken(token)
    if (!user || this.isExpired(user)) {
      this.clearLocalSession()
      return null
    }

    return user
  }

  isAuthenticated(): boolean {
    return this.getCurrentUser() !== null
  }

  hasRole(user: UserPrincipal | null, role: string): boolean {
    if (!user) return false
    const normalized = role.replace(/^ROLE_/, '')
    return user.roles.some((r) => r.replace(/^ROLE_/, '') === normalized)
  }

  hasAuthority(user: UserPrincipal | null, authority: string): boolean {
    if (!user) return false
    return user.authorities.includes(authority)
  }
}

export const authService = new AuthService()
