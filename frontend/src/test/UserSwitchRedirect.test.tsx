import React from 'react'
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter, useLocation } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { MainLayout } from '../components/layout/MainLayout'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'

const makeJwt = (payload: Record<string, unknown>): string => {
  const encode = (obj: Record<string, unknown>) =>
    btoa(JSON.stringify(obj)).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
  return `${encode({ alg: 'RS256', typ: 'JWT' })}.${encode(payload)}.synthetic-sig`
}

const PathWatcher: React.FC = () => {
  const location = useLocation()
  return (
    <div
      data-testid="location-state"
      data-pathname={location.pathname}
      data-has-from={Boolean((location.state as { from?: unknown } | null)?.from)}
    />
  )
}

const BENEFICIARIO_PAYLOAD = {
  sub: '33333333-3333-4333-8333-333333333333',
  username: 'demo_beneficiario',
  correo: 'beneficiario@example.invalid',
  roles: ['BENEFICIARIO'],
  authorities: [
    'BENEFICIARIO_EXPEDIENTE_CONSULTAR',
    'BENEFICIARIO_DEPOSITO_CONSULTAR',
    'REPORTE_CONSULTAR',
  ],
  exp: Math.floor(Date.now() / 1000) + 900,
}

const JUDICIAL_PAYLOAD = {
  sub: '11111111-1111-4111-8111-111111111111',
  username: 'demo_judicial',
  correo: 'judicial@example.invalid',
  roles: ['PERSONAL_JUDICIAL'],
  authorities: ['EXPEDIENTE_CONSULTAR', 'DEPOSITO_REGISTRAR', 'ASOCIACION_CONSULTAR', 'REPORTE_CONSULTAR'],
  exp: Math.floor(Date.now() / 1000) + 900,
}

const VALIDADOR_PAYLOAD = {
  sub: '44444444-4444-4444-8444-444444444444',
  username: 'demo_validador',
  correo: 'validador@example.invalid',
  roles: ['PERSONAL_VALIDADOR'],
  authorities: ['DEPOSITO_VALIDAR', 'ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_VALIDAR', 'REPORTE_CONSULTAR'],
  exp: Math.floor(Date.now() / 1000) + 900,
}

const renderFullApp = (initialEntry: string | { pathname: string; state?: unknown }) =>
  render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <AuthProvider>
        <PathWatcher />
        <MainLayout>
          <AppRoutes />
        </MainLayout>
      </AuthProvider>
    </MemoryRouter>
  )

const submitLogin = (username: string, password = 'PasswordDemo#1') => {
  fireEvent.change(screen.getByLabelText(/Usuario o correo electrónico/i), {
    target: { value: username },
  })
  fireEvent.change(screen.getByLabelText(/^Contraseña/i), {
    target: { value: password },
  })
  fireEvent.click(screen.getByRole('button', { name: 'Iniciar sesión' }))
}

describe('TASK-85A: Cambio de usuario tras logout manual y validación de redirección post-login', () => {
  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(JSON.stringify({ content: [], items: [] }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    )
  })

  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('beneficiario cierra sesión desde /portal/depositos/1 y personal judicial inicia sesión en la misma pestaña sin heredar /portal/depositos/1', async () => {
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, makeJwt(BENEFICIARIO_PAYLOAD))
    vi.spyOn(authService, 'login').mockImplementation(async () => {
      const token = makeJwt(JUDICIAL_PAYLOAD)
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)
      return { accessToken: token, refreshToken: 'ref-j', tokenType: 'Bearer', expiresIn: 900 }
    })

    renderFullApp('/portal/depositos/1')

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/portal/depositos/1')
    })

    fireEvent.click(screen.getByRole('button', { name: /Salir/i }))

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/login')
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-has-from', 'false')
    })

    submitLogin('demo_judicial')

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/')
    })
    expect(screen.queryByText(/Acceso no autorizado/i)).not.toBeInTheDocument()
  })

  it('personal judicial cierra sesión desde /judicial y beneficiario inicia sesión aterrizando en /portal', async () => {
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, makeJwt(JUDICIAL_PAYLOAD))
    vi.spyOn(authService, 'login').mockImplementation(async () => {
      const token = makeJwt(BENEFICIARIO_PAYLOAD)
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)
      return { accessToken: token, refreshToken: 'ref-b', tokenType: 'Bearer', expiresIn: 900 }
    })

    renderFullApp('/judicial')

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/judicial')
    })

    fireEvent.click(screen.getByRole('button', { name: /Salir/i }))

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/login')
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-has-from', 'false')
    })

    submitLogin('demo_beneficiario')

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/portal')
    })
    expect(screen.queryByText(/Acceso no autorizado/i)).not.toBeInTheDocument()
  })

  it('validador cierra sesión desde /judicial y beneficiario inicia sesión aterrizando en /portal', async () => {
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, makeJwt(VALIDADOR_PAYLOAD))
    vi.spyOn(authService, 'login').mockImplementation(async () => {
      const token = makeJwt(BENEFICIARIO_PAYLOAD)
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)
      return { accessToken: token, refreshToken: 'ref-b2', tokenType: 'Bearer', expiresIn: 900 }
    })

    renderFullApp('/judicial')

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/judicial')
    })

    fireEvent.click(screen.getByRole('button', { name: /Salir/i }))

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/login')
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-has-from', 'false')
    })

    submitLogin('demo_beneficiario')

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/portal')
    })
    expect(screen.queryByText(/Acceso no autorizado/i)).not.toBeInTheDocument()
  })

  it('inicio de sesión normal conserva una redirección legítima cuando el rol y permisos corresponden', async () => {
    vi.spyOn(authService, 'login').mockImplementation(async () => {
      const token = makeJwt(BENEFICIARIO_PAYLOAD)
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)
      return { accessToken: token, refreshToken: 'ref-legit', tokenType: 'Bearer', expiresIn: 900 }
    })

    // Acceso sin sesión a /portal/depositos/1 -> ProtectedRoute redirige a /login con state.from
    renderFullApp('/portal/depositos/1')

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/login')
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-has-from', 'true')
    })

    submitLogin('demo_beneficiario')

    await waitFor(() => {
      expect(screen.getByTestId('location-state')).toHaveAttribute('data-pathname', '/portal/depositos/1')
    })
  })

  it('acceso directo a una ruta no autorizada continúa bloqueado con 403', async () => {
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, makeJwt(BENEFICIARIO_PAYLOAD))

    renderFullApp('/judicial')

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
      expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|PERSONAL_|ADMINISTRADOR|BENEFICIARIO_|_CONSULTAR/)
    })
  })
})
