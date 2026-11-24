import { AuthTokenResponse, LoginRequest, UserPrincipal } from '../types/auth.types'
import { apiClient } from './api.client'

const TOKEN_KEY = 'pj_auth_token'
const REFRESH_KEY = 'pj_refresh_token'

export class AuthService {
  async login(credentials: LoginRequest): Promise<AuthTokenResponse> {
    const response = await apiClient.post<AuthTokenResponse>('/auth/login', credentials)
    if (response?.accessToken) {
      sessionStorage.setItem(TOKEN_KEY, response.accessToken)
      if (response.refreshToken) {
        sessionStorage.setItem(REFRESH_KEY, response.refreshToken)
      }
    }
    return response
  }

  logout(): void {
    sessionStorage.removeItem(TOKEN_KEY)
    sessionStorage.removeItem(REFRESH_KEY)
  }

  getToken(): string | null {
    try {
      return sessionStorage.getItem(TOKEN_KEY)
    } catch {
      return null
    }
  }

  decodeToken(token: string): UserPrincipal | null {
    try {
      const parts = token.split('.')
      if (parts.length !== 3) {
        return null
      }
      // Decodificación base64url compatible con UTF-8
      const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/')
      const jsonPayload = decodeURIComponent(
        atob(base64)
          .split('')
          .map((c) => '%' + ('00' + c.charCodeAt(0).toString(16)).slice(-2))
          .join('')
      )
      const claims = JSON.parse(jsonPayload)

      return {
        id: claims.sub || '',
        username: claims.username || claims.sub || '',
        correo: claims.correo || '',
        roles: Array.isArray(claims.roles) ? claims.roles : [],
        authorities: Array.isArray(claims.authorities) ? claims.authorities : [],
        exp: claims.exp,
      }
    } catch {
      return null
    }
  }

  getCurrentUser(): UserPrincipal | null {
    const token = this.getToken()
    if (!token) return null

    const user = this.decodeToken(token)
    if (!user) {
      this.logout()
      return null
    }

    // Comprobar expiración del token
    if (user.exp && user.exp * 1000 < Date.now()) {
      this.logout()
      return null
    }

    return user
  }

  isAuthenticated(): boolean {
    return this.getCurrentUser() !== null
  }

  hasRole(user: UserPrincipal | null, role: string): boolean {
    if (!user) return false
    return user.roles.includes(role) || user.roles.includes(`ROLE_${role}`)
  }

  hasAuthority(user: UserPrincipal | null, authority: string): boolean {
    if (!user) return false
    return user.authorities.includes(authority)
  }
}

export const authService = new AuthService()
