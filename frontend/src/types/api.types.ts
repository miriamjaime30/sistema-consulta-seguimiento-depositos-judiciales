export interface ProblemDetails {
  type?: string
  title: string
  status: number
  detail: string
  instance?: string
  timestamp?: string
  correlationId?: string
  invalidParams?: Array<{ name: string; reason: string }>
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
