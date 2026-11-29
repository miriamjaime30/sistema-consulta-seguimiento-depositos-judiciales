import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'

const makeJwt = (payload: object) => {
  const encode = (obj: object) =>
    btoa(JSON.stringify(obj)).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
  return `${encode({ alg: 'RS256', typ: 'JWT' })}.${encode(payload)}.sig`
}

describe('Unit 5: Perfil, Cambio de Contraseña, Recuperación y Restablecimiento', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  it('BeneficiaryProfilePage permite cambiar contraseña vía POST /api/v1/auth/change-password y cerrar sesión', async () => {
    const token = makeJwt({
      sub: '33333333-3333-4333-8333-333333333333',
      username: 'benef.perfil',
      correo: 'benef.perfil@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({ status: 422, detail: 'La contraseña actual ingresada es incorrecta.' }),
          { status: 422, headers: { 'Content-Type': 'application/problem+json' } }
        )
      )
      .mockResolvedValueOnce(new Response(null, { status: 204 }))

    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/perfil']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByText('benef.perfil')).toBeInTheDocument()
    expect(screen.getByText('benef.perfil@example.invalid')).toBeInTheDocument()

    // Error 422 al fallar contraseña actual
    fireEvent.change(screen.getByLabelText(/Contraseña actual/i), { target: { value: 'ClaveErrada#1' } })
    fireEvent.change(screen.getByLabelText(/^Nueva contraseña/i), { target: { value: 'ClaveNueva#2026' } })
    fireEvent.change(screen.getByLabelText(/Confirmar nueva contraseña/i), { target: { value: 'ClaveNueva#2026' } })
    fireEvent.click(screen.getByRole('button', { name: /Actualizar Contraseña/i }))

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/contraseña actual ingresada es incorrecta/i)
    })

    // Reintento válido HTTP 204
    fireEvent.change(screen.getByLabelText(/Contraseña actual/i), { target: { value: 'ClaveCorrecta#1' } })
    fireEvent.click(screen.getByRole('button', { name: /Actualizar Contraseña/i }))

    await waitFor(() => {
      expect(screen.getByText(/Su contraseña se actualizó correctamente/i)).toBeInTheDocument()
    })

    // Cierre de sesión limpia storage y lleva a /login
    fireEvent.click(screen.getByRole('button', { name: /Cerrar Sesión Segura/i }))
    await waitFor(() => {
      expect(screen.getByText('Acceso Institucional')).toBeInTheDocument()
    })
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
  })

  it('H-B2: ForgotPasswordPage valida correo tras interacción, muestra aviso institucional sin exponer clases internas y maneja 202 y errores', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({ status: 503, detail: 'Servicio de identidad temporalmente no disponible.' }),
          { status: 503, headers: { 'Content-Type': 'application/problem+json' } }
        )
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            mensaje: 'Si el correo está asociado a una cuenta activa, se registró la solicitud.',
          }),
          { status: 202, headers: { 'Content-Type': 'application/json' } }
        )
      )
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/recuperar-contrasena']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    // No debe mostrar error prematuro antes de interactuar
    const emailInput = screen.getByLabelText(/Correo electrónico registrado/i)
    expect(emailInput).toHaveAttribute('aria-invalid', 'false')

    // No debe exponer nombres internos de adaptadores Java
    expect(screen.queryByText(/NoOpPasswordRecoveryDeliveryAdapter/i)).not.toBeInTheDocument()
    expect(screen.getByText(/sin confirmar ni revelar si el correo electrónico está registrado/i)).toBeInTheDocument()
    expect(screen.getByText(/envío automático de correos no se encuentra habilitado/i)).toBeInTheDocument()

    // Error tras blur inválido
    fireEvent.change(emailInput, { target: { value: 'correo-invalido' } })
    fireEvent.blur(emailInput)
    expect(emailInput).toHaveAttribute('aria-invalid', 'true')

    // Error de servidor (503) visible sin afirmar envío de correo
    fireEvent.change(emailInput, { target: { value: 'fixture-user-013@example.test' } })
    fireEvent.click(screen.getByRole('button', { name: /Solicitar Recuperación/i }))

    await waitFor(() => {
      expect(screen.getByText(/Error en la Solicitud/i)).toBeInTheDocument()
      expect(screen.getByText(/temporalmente no disponible/i)).toBeInTheDocument()
    })

    // Reintento exitoso HTTP 202 con mensaje neutro
    fireEvent.click(screen.getByRole('button', { name: /Solicitar Recuperación/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud Registrada \(HTTP 202\)/i)).toBeInTheDocument()
      expect(screen.getByText(/se registró la solicitud/i)).toBeInTheDocument()
    })
  })

  it('ResetPasswordPage lee ?token= desde URL, maneja errores 422 y confirma HTTP 204 hacia /login', async () => {
    const tokenEjemplo = 'TEST-RECOVERY-TOKEN-NOT-A-CREDENTIAL'
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({ status: 422, detail: 'El token de recuperación ha expirado o ya fue utilizado.' }),
          { status: 422, headers: { 'Content-Type': 'application/problem+json' } }
        )
      )
      .mockResolvedValueOnce(new Response(null, { status: 204 }))

    globalThis.fetch = fetchMock as typeof fetch

    const confirmSpy = vi.spyOn(authService, 'confirmPasswordRecovery')

    render(
      <MemoryRouter initialEntries={[`/restablecer-contrasena?token=${tokenEjemplo}`]}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    const tokenInput = screen.getByLabelText(/Token de recuperación/i) as HTMLInputElement
    expect(tokenInput.value).toBe(tokenEjemplo)

    fireEvent.change(screen.getByLabelText(/^Nueva contraseña/i), { target: { value: 'NuevaClave#2026' } })
    fireEvent.change(screen.getByLabelText(/Confirmar nueva contraseña/i), { target: { value: 'NuevaClave#2026' } })

    fireEvent.click(screen.getByRole('button', { name: /Confirmar Nueva Contraseña/i }))

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/expirado o ya fue utilizado/i)
    })

    fireEvent.click(screen.getByRole('button', { name: /Confirmar Nueva Contraseña/i }))

    await waitFor(() => {
      expect(screen.getByText(/Contraseña Restablecida/i)).toBeInTheDocument()
      expect(screen.getByRole('link', { name: /Ir a Iniciar Sesión/i })).toHaveAttribute('href', '/login')
    })

    expect(confirmSpy).toHaveBeenCalledWith({
      token: tokenEjemplo,
      newPassword: 'NuevaClave#2026',
    })
  })
})
