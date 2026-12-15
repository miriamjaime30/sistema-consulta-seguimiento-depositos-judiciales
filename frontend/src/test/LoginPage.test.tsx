import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { BrowserRouter } from 'react-router-dom'
import { LoginPage } from '../pages/LoginPage'
import { AuthProvider } from '../context/AuthContext'
import { authService } from '../services/auth.service'
import { ApiError } from '../types/api.types'

const renderWithProviders = (ui: React.ReactElement) => {
  return render(
    <BrowserRouter>
      <AuthProvider>{ui}</AuthProvider>
    </BrowserRouter>
  )
}

describe('LoginPage (Autenticación y Seguridad)', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    vi.unstubAllEnvs()
  })

  it('debe renderizar formulario institucional con autocomplete estándar y sin credenciales codificadas', () => {
    const { container } = renderWithProviders(<LoginPage />)

    expect(screen.getByText('Demostración académica')).toBeInTheDocument()
    expect(screen.getByText('Acceso al sistema')).toBeInTheDocument()
    expect(screen.getByTestId('login-icon-slot').querySelector('img')).toBeNull()
    expect(container.textContent ?? '').not.toMatch(/Poder Judicial|Corte Superior/i)

    const userInput = screen.getByLabelText(/Usuario o correo electrónico/i) as HTMLInputElement
    const passInput = screen.getByLabelText(/^Contraseña/i) as HTMLInputElement

    expect(userInput).toHaveAttribute('autocomplete', 'username')
    expect(userInput).toHaveAttribute('enterkeyhint', 'next')
    expect(passInput).toHaveAttribute('autocomplete', 'current-password')
    expect(passInput).toHaveAttribute('enterkeyhint', 'done')
    expect(container.querySelector('form')).toHaveAttribute('method', 'POST')
    expect(container.querySelector('form')).toHaveAttribute('action', '/api/v1/auth/login')

    // No deben existir accesos sintéticos ni contraseñas codificadas visibles
    expect(screen.queryByTestId('dev-eval-access-panel')).not.toBeInTheDocument()
    expect(screen.queryByText(/Judicial#2026!/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Admin#2026!/i)).not.toBeInTheDocument()
  })

  it('no debe habilitar accesos sintéticos cuando se simula modo producción', () => {
    vi.stubEnv('DEV', false as unknown as string)
    vi.stubEnv('PROD', true as unknown as string)
    vi.stubEnv('VITE_ENABLE_SYNTHETIC_ACCESS', 'true')

    renderWithProviders(<LoginPage />)

    expect(screen.queryByTestId('dev-eval-access-panel')).not.toBeInTheDocument()
  })

  it('debe permitir alternar la visibilidad de la contraseña con aria-pressed', () => {
    renderWithProviders(<LoginPage />)

    const passInput = screen.getByLabelText(/^Contraseña/i) as HTMLInputElement
    expect(passInput.type).toBe('password')

    const toggleBtn = screen.getByRole('button', { name: /Ver contraseña/i })
    expect(toggleBtn).toHaveAttribute('aria-pressed', 'false')

    fireEvent.click(toggleBtn)

    expect(passInput.type).toBe('text')
    expect(toggleBtn).toHaveAttribute('aria-pressed', 'true')
  })

  it('debe invocar el endpoint real de login y mostrar alerta accesible ante HTTP 401 sin registrar contraseña o JWT', async () => {
    const loginSpy = vi
      .spyOn(authService, 'login')
      .mockRejectedValueOnce(new ApiError(401, 'Credenciales inválidas'))
    const consoleSpy = vi.spyOn(console, 'error')

    renderWithProviders(<LoginPage />)

    fireEvent.change(screen.getByLabelText(/Usuario o correo electrónico/i), {
      target: { value: 'usuario.prueba' },
    })
    fireEvent.change(screen.getByLabelText(/^Contraseña/i), {
      target: { value: 'ClaveTemporal#1' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Iniciar sesión' }))

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('Usuario o contraseña incorrectos. Verifique sus datos e inténtelo nuevamente.')
    })
    expect(loginSpy).toHaveBeenCalledWith({
      username: 'usuario.prueba',
      password: 'ClaveTemporal#1',
    })
    expect(consoleSpy).not.toHaveBeenCalled()
  })
})
