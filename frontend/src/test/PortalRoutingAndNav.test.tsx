import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { Header } from '../components/layout/Header'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'

const createSyntheticJwt = (payload: Record<string, unknown>): string => {
  const encode = (obj: Record<string, unknown>) =>
    btoa(JSON.stringify(obj)).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
  return `${encode({ alg: 'RS256', typ: 'JWT' })}.${encode(payload)}.synthetic-sig`
}

const PathWatcher: React.FC = () => {
  const location = useLocation()
  return <span data-testid="watched-path">{location.pathname}</span>
}

describe('Unit 2: Rutas, Navegación y RBAC del Portal del Beneficiario', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  it('muestra enlaces de Portal, Mis Expedientes y Mis Depósitos solo para BENEFICIARIO con permisos y oculta enlaces de staff y Bloque B', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.prueba',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter initialEntries={['/portal/depositos']}>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('link', { name: 'Mi Portal' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Mis Expedientes' })).toBeInTheDocument()
    const depositosLink = screen.getByRole('link', { name: 'Mis Depósitos' })
    expect(depositosLink).toHaveAttribute('aria-current', 'page')
    expect(screen.getByRole('link', { name: 'Mi Perfil y Seguridad' })).toBeInTheDocument()

    // No deben exponerse áreas internas ni Bloque B
    expect(screen.queryByText('Área Judicial')).not.toBeInTheDocument()
    expect(screen.queryByText('Administración')).not.toBeInTheDocument()
    expect(screen.queryByText('Consultar expedientes')).not.toBeInTheDocument()
    expect(screen.queryByText(/Constancias/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Notificaciones/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Reportes PDF/i)).not.toBeInTheDocument()
  })

  it('H-B4 Parte B: marca aria-current="page" en Mi Perfil y Seguridad del Header desktop y oculta enlace al público y staff', () => {
    const spy = vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.perfil.nav',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const { unmount } = render(
      <MemoryRouter initialEntries={['/portal/perfil']}>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('link', { name: 'Mi Perfil y Seguridad' })).toHaveAttribute(
      'aria-current',
      'page'
    )
    unmount()

    spy.mockReturnValue({
      id: '22222222-2222-4222-8222-222222222222',
      username: 'admin.test',
      correo: 'admin@example.invalid',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const { unmount: unmountAdmin } = render(
      <MemoryRouter initialEntries={['/admin']}>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.queryByRole('link', { name: 'Mi Perfil y Seguridad' })).not.toBeInTheDocument()
    unmountAdmin()

    spy.mockReturnValue(null)
    render(
      <MemoryRouter initialEntries={['/']}>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.queryByRole('link', { name: 'Mi Perfil y Seguridad' })).not.toBeInTheDocument()
  })

  it('PERSONAL_JUDICIAL y ADMINISTRADOR reciben 403 en /portal sin invocar /mis-* ni mostrar navegación de beneficiario', () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch')
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      correo: 'operador@example.invalid',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['EXPEDIENTE_CONSULTAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter initialEntries={['/portal/expedientes']}>
        <AuthProvider>
          <Header />
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|PERSONAL_|ADMINISTRADOR|BENEFICIARIO_|_CONSULTAR/)
    expect(screen.queryByText('Mi Portal')).not.toBeInTheDocument()
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('BENEFICIARIO sin permiso BENEFICIARIO_DEPOSITO_CONSULTAR recibe HTTP 403 en /portal/depositos', () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch')
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.parcial',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter initialEntries={['/portal/depositos']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|PERSONAL_|ADMINISTRADOR|BENEFICIARIO_|_CONSULTAR/)
    expect(screen.queryByText(/BENEFICIARIO_DEPOSITO_CONSULTAR/i)).not.toBeInTheDocument()
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('BENEFICIARIO en /judicial y /admin recibe HTTP 403 Forbidden', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.uno',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const { unmount } = render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|PERSONAL_|ADMINISTRADOR|BENEFICIARIO_|_CONSULTAR/)
    unmount()

    render(
      <MemoryRouter initialEntries={['/admin']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|PERSONAL_|ADMINISTRADOR|BENEFICIARIO_|_CONSULTAR/)
  })

  it('LoginPage redirige automáticamente a /portal cuando inicia sesión un BENEFICIARIO y enlaza /recuperar-contrasena', async () => {
    const token = createSyntheticJwt({
      sub: '33333333-3333-4333-8333-333333333333',
      username: 'benef.uno',
      correo: 'benef.uno@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    globalThis.fetch = vi.fn().mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          accessToken: token,
          refreshToken: 'refresh-tok-benef',
          tokenType: 'Bearer',
          expiresIn: 900,
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      )
    ) as typeof fetch

    render(
      <MemoryRouter initialEntries={['/login']}>
        <AuthProvider>
          <AppRoutes />
          <Routes>
            <Route path="*" element={<PathWatcher />} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('link', { name: /¿Olvidaste tu contraseña\?/i })).toHaveAttribute(
      'href',
      '/recuperar-contrasena'
    )

    fireEvent.change(screen.getByLabelText(/Usuario o correo electrónico/i), {
      target: { value: 'benef.uno' },
    })
    fireEvent.change(screen.getByLabelText(/^Contraseña/i), {
      target: { value: 'ClaveBenef#2026' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Iniciar sesión' }))

    await waitFor(() => {
      expect(screen.getByTestId('watched-path')).toHaveTextContent('/portal')
    })
  })
})
