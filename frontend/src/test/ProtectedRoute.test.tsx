import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, act } from '@testing-library/react'
import { MemoryRouter, Routes, Route } from 'react-router-dom'
import { ProtectedRoute } from '../routes/ProtectedRoute'
import { AppRoutes } from '../routes/AppRoutes'
import { AuthProvider } from '../context/AuthContext'
import { authService } from '../services/auth.service'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'

const makeJwt = (payload: object) => {
  const header = btoa(JSON.stringify({ alg: 'RS256', typ: 'JWT' }))
  const body = btoa(JSON.stringify(payload))
  return `${header}.${body}.sig`
}

describe('ProtectedRoute y Control de Acceso por Rutas (Integración)', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    vi.useRealTimers()
    sessionStorage.clear()
  })

  it('usuario no autenticado al acceder directamente a /judicial y /admin redirige a /login', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue(null)

    const { unmount } = render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.getByText('Acceso Institucional')).toBeInTheDocument()
    expect(screen.queryByText(/Gestión Jurisdiccional/i)).not.toBeInTheDocument()
    unmount()

    render(
      <MemoryRouter initialEntries={['/admin']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.getByText('Acceso Institucional')).toBeInTheDocument()
    expect(screen.queryByText(/Diagnóstico Operacional/i)).not.toBeInTheDocument()
  })

  it('usuario no autenticado en / y /seguimiento no puede hacer búsquedas públicas ni dispara fetch', () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch')

    const { unmount } = render(
      <MemoryRouter initialEntries={['/']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.getByRole('heading', { level: 1, name: 'Sistema de Consulta y Seguimiento de Depósitos Judiciales' })).toBeInTheDocument()
    expect(screen.queryByText(/Ver Expediente #120501/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('search')).not.toBeInTheDocument()
    expect(fetchSpy).not.toHaveBeenCalled()
    unmount()

    render(
      <MemoryRouter initialEntries={['/seguimiento?expedienteId=120501']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.getByText('Debe iniciar sesión para consultar')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Iniciar sesión' })).toHaveAttribute('href', '/login')
    expect(screen.queryByText(/REPORTE_CONSULTAR|beneficiario_expediente|judicial-service|JWT/)).not.toBeInTheDocument()
    expect(screen.queryByRole('search')).not.toBeInTheDocument()
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('ADMINISTRADOR sin REPORTE_CONSULTAR en /seguimiento es bloqueado con 403 sin enviar petición al Gateway', () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch')
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '22222222-2222-4222-8222-222222222222',
      username: 'admin.test',
      correo: 'admin.test@example.test',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR', 'USUARIO_MODIFICAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter initialEntries={['/seguimiento?expedienteId=120501']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('alert')).toHaveTextContent('Acceso no autorizado')
    expect(screen.getByRole('alert')).toHaveTextContent('Su cuenta no tiene autorización para consultar esta información.')
    expect(screen.queryByText(/REPORTE_CONSULTAR|ADMINISTRADOR|reports-service|HTTP 403|admin\.test/)).not.toBeInTheDocument()
    expect(screen.queryByRole('search')).not.toBeInTheDocument()
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('PERSONAL_JUDICIAL sin rol ADMINISTRADOR al acceder directamente a /admin recibe 403 Forbidden', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      correo: 'operador.test@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter initialEntries={['/admin']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|PERSONAL_|ADMINISTRADOR|BENEFICIARIO_|_CONSULTAR/)
    expect(screen.queryByText(/Diagnóstico Operacional/i)).not.toBeInTheDocument()
  })

  it('ADMINISTRADOR al intentar acceder directamente a /judicial recibe HTTP 403 sin exponer controles judiciales', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '22222222-2222-4222-8222-222222222222',
      username: 'admin.test',
      correo: 'admin.test@example.test',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR', 'USUARIO_MODIFICAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|PERSONAL_|ADMINISTRADOR|BENEFICIARIO_|_CONSULTAR/)
    expect(screen.queryByText(/Gestión Jurisdiccional y Depósitos/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Registrar Nuevo Expediente/i)).not.toBeInTheDocument()
  })

  it('PERSONAL_JUDICIAL sin permisos granulares judiciales recibe HTTP 403 en /judicial', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111111',
      username: 'operador.sinpermiso',
      correo: 'operador.sinpermiso@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|PERSONAL_|ADMINISTRADOR|BENEFICIARIO_|_CONSULTAR/)
    expect(screen.queryByText(/EXPEDIENTE_CONSULTAR/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/ASOCIACION_REVOCAR_SOLICITAR/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Gestión Jurisdiccional y Depósitos/i)).not.toBeInTheDocument()
  })

  it('PERSONAL_VALIDADOR en /judicial no visualiza la pestaña Registrar Nuevo Expediente', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '44444444-4444-4444-8444-444444444444',
      username: 'validador.test',
      correo: 'validador.test@example.test',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['DEPOSITO_VALIDAR', 'EXPEDIENTE_CONSULTAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByText(/Consultar Expediente \/ Depósito/i)).toBeInTheDocument()
    expect(screen.queryByText(/Registrar Nuevo Expediente/i)).not.toBeInTheDocument()
  })

  it('debe invalidar sesión automáticamente al expirar el JWT en tiempo real y redirigir a /login', async () => {
    vi.useFakeTimers()
    const nowSec = Math.floor(Date.now() / 1000)
    const token = makeJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR', 'REPORTE_CONSULTAR'],
      exp: nowSec + 5, // Expira en 5 segundos
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)

    render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByText(/Gestión Jurisdiccional y Depósitos/i)).toBeInTheDocument()

    await act(async () => {
      vi.advanceTimersByTime(5500)
    })

    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(screen.getByText('Acceso Institucional')).toBeInTheDocument()
    expect(screen.getByText(/Sesión Expirada/i)).toBeInTheDocument()
  })

  it('debe validar requiredAuthority en ProtectedRoute devolviendo 403 cuando falta permiso específico', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '22222222-2222-4222-8222-222222222222',
      username: 'admin.test',
      correo: 'admin.test@example.test',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter initialEntries={['/privado']}>
        <AuthProvider>
          <Routes>
            <Route
              path="/privado"
              element={
                <ProtectedRoute requiredAuthority="REPORTE_CONSULTAR">
                  <div>Reporte Secreto</div>
                </ProtectedRoute>
              }
            />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|PERSONAL_|ADMINISTRADOR|BENEFICIARIO_|_CONSULTAR/)
    expect(screen.queryByText('Reporte Secreto')).not.toBeInTheDocument()
  })
})
