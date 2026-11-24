export interface LoginRequest {
  username: string
  password: string
}

export interface AuthTokenResponse {
  accessToken: string
  refreshToken: string
  tokenType: string
  expiresIn: number
}

export interface UserPrincipal {
  id: string
  username: string
  correo: string
  roles: string[]
  authorities: string[]
  exp?: number
}
