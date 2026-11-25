export interface ProblemDetails {
  // Campos estándar RFC 7807 (api-gateway, identity-service, reports-service)
  type?: string
  title?: string
  status: number
  detail?: string
  instance?: string
  timestamp?: string
  correlationId?: string
  invalidParams?: Array<{ name: string; reason: string }> | Record<string, string>
  // Campos propios de judicial-service GlobalExceptionHandler
  error?: string
  mensaje?: string
  path?: string
  errores?: string[]
}

export interface PageResponse<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export class ApiError extends Error {
  status: number
  problemDetails?: ProblemDetails

  constructor(status: number, message: string, problemDetails?: ProblemDetails) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.problemDetails = problemDetails
  }
}
