import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'

const makeJwt = (payload: object) => {
  const header = btoa(JSON.stringify({ alg: 'RS256', typ: 'JWT' }))
  const body = btoa(JSON.stringify(payload))
  return `${header}.${body}.sig`
}

describe('Manejo de Respuestas HTTP 401 y 403 del API Gateway (Integración con Fetch Mocks)', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('HTTP 401 RFC 7807 del Gateway limpia sesión, expulsa de ruta protegida y redirige a /login', async () => {
    const token = makeJwt({
      sub: '22222222-2222-4222-8222-222222222222',
      username: 'admin.test',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR'],
      exp: Math.floor(Date.now() / 1000) + 600,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)

    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          type: 'https://pj.ayacucho.gob.pe/errors/unauthorized',
          title: 'No autorizado',
          status: 401,
          detail: 'Token de autenticación ausente, expirado o no válido.',
        }),
        {
          status: 401,
          headers: { 'Content-Type': 'application/problem+json' },
        }
      )
    )

    render(
      <MemoryRouter initialEntries={['/admin']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('Acceso Institucional')).toBeInTheDocument()
    })
    // El token de acceso seguía vigente: el 401 no demuestra vencimiento, así que no se afirma que la sesión expiró.
    expect(screen.getByText('Sesión no validada')).toBeInTheDocument()
    expect(screen.getByText('No se pudo validar su sesión. Inicie sesión nuevamente.')).toBeInTheDocument()
    expect(screen.queryByText(/Sesión expirada|Su sesión ha expirado/i)).not.toBeInTheDocument()
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
  })

  it('HTTP 403 RFC 7807 del Gateway en reports-service mantiene sesión y muestra alerta explícita de denegación', async () => {
    const token = makeJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 600,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)

    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(
        JSON.stringify({
          type: 'https://pj.ayacucho.gob.pe/errors/forbidden',
          title: 'Acceso denegado',
          status: 403,
          detail: 'Permiso REPORTE_CONSULTAR requerido',
        }),
        {
          status: 403,
          headers: { 'Content-Type': 'application/problem+json' },
        }
      )
    )

    render(
      <MemoryRouter initialEntries={['/seguimiento']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    const input = screen.getByLabelText(/código interno/i)
    fireEvent.change(input, { target: { value: '105' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar/i }))

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('Su cuenta no tiene autorización para consultar esta información.')
      expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|REPORTE_CONSULTAR|reports-service/)
    })
    // Ante 403 el usuario sigue autenticado (solo faltan privilegios para ese recurso)
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBe(token)
  })

  it('apiClient interpreta respuestas de error propias de judicial-service ({ mensaje, error })', async () => {
    const token = makeJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR'],
      exp: Math.floor(Date.now() / 1000) + 600,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)

    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          status: 403,
          error: 'Forbidden',
          mensaje: 'No tiene permiso para realizar esta operación',
          path: '/api/v1/expedientes',
        }),
        {
          status: 403,
          headers: { 'Content-Type': 'application/json' },
        }
      )
    )

    await expect(judicialService.getExpediente(99)).rejects.toMatchObject({
      status: 403,
      message: 'No tiene permiso para realizar esta operación',
    })
  })

  it('apiClient rechaza localmente con 401 si el JWT en sessionStorage expiró antes de enviarse', async () => {
    const expiredToken = makeJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      exp: Math.floor(Date.now() / 1000) - 10,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, expiredToken)
    const fetchSpy = vi.spyOn(globalThis, 'fetch')

    let caught: unknown
    try {
      await judicialService.getExpediente(1)
    } catch (err) {
      caught = err
    }

    expect(caught).toBeInstanceOf(ApiError)
    expect((caught as ApiError).status).toBe(401)
    expect(fetchSpy).not.toHaveBeenCalled()
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
  })
})
