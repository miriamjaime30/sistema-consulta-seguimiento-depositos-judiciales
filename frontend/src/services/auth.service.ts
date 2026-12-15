import {
  AuthTokenResponse,
  ChangePasswordPayload,
  LoginRequest,
  PasswordRecoveryConfirmPayload,
  PasswordRecoveryRequestPayload,
  PasswordRecoveryRequestResponse,
  TokenResponse,
  UserPrincipal,
} from '../types/auth.types'
import {
  apiClient,
  AUTH_TOKEN_STORAGE_KEY,
  REFRESH_TOKEN_STORAGE_KEY,
  decodeJwtPayload,
} from './api.client'
import { limpiarCacheReferenciasUsuario } from './referenciasUsuario.service'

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
      limpiarCacheReferenciasUsuario()
      apiClient.storeTokens(response.accessToken, response.refreshToken)
    }
    return response
  }

  async refreshSession(): Promise<TokenResponse> {
    return apiClient.refreshSession()
  }

  hasRefreshToken(): boolean {
    return apiClient.hasRefreshToken()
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
      apiClient.clearTokens()
      limpiarCacheReferenciasUsuario()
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
   * Elimina todas las credenciales en navegador (cuando la sesión o refresh token ya no es válido).
   */
  clearLocalSession(): void {
    apiClient.clearTokens()
    limpiarCacheReferenciasUsuario()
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
      // F-01: Nunca borrar refreshToken cuando únicamente caducó el accessToken.
      apiClient.clearAccessTokenOnly()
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
    if (!user || !authority) return false
    const normalized = authority.trim().toUpperCase()
    return user.authorities.some((a) => a.trim().toUpperCase() === normalized)
  }

  hasAnyAuthority(user: UserPrincipal | null, authorities: string[]): boolean {
    if (!user || authorities.length === 0) return false
    return authorities.some((authority) => this.hasAuthority(user, authority))
  }

  /**
   * Solicita un enlace/token de recuperación de contraseña.
   * El backend (`identity-service`) responde HTTP 202 con mensaje neutro para evitar enumeración.
   */
  async requestPasswordRecovery(
    payload: PasswordRecoveryRequestPayload
  ): Promise<PasswordRecoveryRequestResponse> {
    return apiClient.post<PasswordRecoveryRequestResponse>('/auth/password-recovery/request', {
      correo: payload.correo.trim(),
    })
  }

  /**
   * Confirma el restablecimiento de contraseña utilizando un token de un solo uso.
   * Responde HTTP 204 No Content si es válido.
   */
  async confirmPasswordRecovery(payload: PasswordRecoveryConfirmPayload): Promise<void> {
    await apiClient.post<void>('/auth/password-recovery/confirm', {
      token: payload.token.trim(),
      newPassword: payload.newPassword,
    })
  }

  /**
   * Permite a la persona autenticada actualizar su propia contraseña.
   * Requiere sesión vigente (`Authorization: Bearer`) y responde HTTP 204 No Content.
   */
  async changePassword(payload: ChangePasswordPayload): Promise<void> {
    await apiClient.post<void>('/auth/change-password', payload)
  }
}

export const authService = new AuthService()
