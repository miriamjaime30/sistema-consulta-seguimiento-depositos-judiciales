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

export interface TokenResponse {
  accessToken: string
  refreshToken: string
  tokenType: string
  expiresIn: number
}

export interface AuthTokenResponse extends TokenResponse {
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

export interface PasswordRecoveryRequestPayload {
  correo: string
}

export interface PasswordRecoveryRequestResponse {
  mensaje: string
}

export interface PasswordRecoveryConfirmPayload {
  token: string
  newPassword: string
}

export interface ChangePasswordPayload {
  currentPassword: string
  newPassword: string
}
