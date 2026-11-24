import { ApiError, ProblemDetails } from '../types/api.types'

const BASE_URL = import.meta.env.VITE_API_URL || '/api/v1'

class ApiClient {
  private getToken(): string | null {
    try {
      return sessionStorage.getItem('pj_auth_token')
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

  async request<T>(endpoint: string, options: RequestInit = {}): Promise<T> {
    const url = endpoint.startsWith('http') ? endpoint : `${BASE_URL}${endpoint}`
    
    const headers = new Headers(options.headers || {})
    if (!headers.has('Content-Type') && !(options.body instanceof FormData)) {
      headers.set('Content-Type', 'application/json')
    }
    if (!headers.has('Accept')) {
      headers.set('Accept', 'application/json, application/problem+json')
    }

    const token = this.getToken()
    if (token && !headers.has('Authorization')) {
      headers.set('Authorization', `Bearer ${token}`)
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
        let errorMessage = `HTTP error ${response.status} ${response.statusText}`

        const contentType = response.headers.get('content-type')
        if (contentType && (contentType.includes('json') || contentType.includes('problem'))) {
          try {
            problemDetails = await response.json()
            if (problemDetails?.detail) {
              errorMessage = problemDetails.detail
            } else if (problemDetails?.title) {
              errorMessage = problemDetails.title
            }
          } catch {
            // Ignorar fallo de parseo JSON en cuerpo de error
          }
        }

        throw new ApiError(response.status, errorMessage, problemDetails)
      }

      // Si la respuesta es 204 No Content
      if (response.status === 204) {
        return {} as T
      }

      return await response.json()
    } catch (error) {
      if (error instanceof ApiError) {
        throw error
      }
      throw new ApiError(0, error instanceof Error ? error.message : 'Error de conexión con el servicio')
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
