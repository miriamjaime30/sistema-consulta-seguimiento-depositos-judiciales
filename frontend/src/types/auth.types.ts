export interface LoginRequest {
  username: string
  password: string
}

export interface UserSummary {
  id: string
  username: string
  nombres: string
  apellidos: string
  correo: string
  roles: string[]
}

export interface AuthTokenResponse {
  accessToken: string
  refreshToken: string
  tokenType: string
  expiresIn: number
  user?: UserSummary
}

export interface UserPrincipal {
  id: string
  username: string
  correo: string
  roles: string[]
  authorities: string[]
  exp?: number
}
