import { describe, it, expect, vi } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { BrowserRouter } from 'react-router-dom'
import { LoginPage } from '../pages/LoginPage'
import { AuthProvider } from '../context/AuthContext'
import { authService } from '../services/auth.service'

const renderWithProviders = (ui: React.ReactElement) => {
  return render(
    <BrowserRouter>
      <AuthProvider>{ui}</AuthProvider>
    </BrowserRouter>
  )
}

describe('LoginPage', () => {
  it('debe renderizar el membrete institucional y los campos de acceso', () => {
    renderWithProviders(<LoginPage />)

    expect(screen.getByText('PODER JUDICIAL DEL PERÚ', { exact: false })).toBeInTheDocument()
    expect(screen.getByText('Acceso Institucional')).toBeInTheDocument()
    expect(screen.getByLabelText(/Usuario Institucional/i)).toBeInTheDocument()
    expect(screen.getByPlaceholderText('••••••••••••')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Iniciar Sesión Segura/i })).toBeInTheDocument()
  })

  it('debe permitir autocompletar credenciales sintéticas de Personal Judicial', () => {
    renderWithProviders(<LoginPage />)

    const fillButton = screen.getByText(/Personal Judicial:/i)
    fireEvent.click(fillButton)

    const userInput = screen.getByLabelText(/Usuario Institucional/i) as HTMLInputElement
    const passInput = screen.getByPlaceholderText('••••••••••••') as HTMLInputElement

    expect(userInput.value).toBe('operador.judicial')
    expect(passInput.value).toBe('Judicial#2026!')
  })

  it('debe permitir alternar la visibilidad de la contraseña con aria-pressed', () => {
    renderWithProviders(<LoginPage />)

    const passInput = screen.getByPlaceholderText('••••••••••••') as HTMLInputElement
    expect(passInput.type).toBe('password')

    const toggleBtn = screen.getByRole('button', { name: /Ver contraseña/i })
    expect(toggleBtn).toHaveAttribute('aria-pressed', 'false')

    fireEvent.click(toggleBtn)

    expect(passInput.type).toBe('text')
    expect(toggleBtn).toHaveAttribute('aria-pressed', 'true')
  })

  it('debe mostrar error accesible al fallar la autenticación', async () => {
    vi.spyOn(authService, 'login').mockRejectedValueOnce(new Error('Credenciales inválidas'))

    renderWithProviders(<LoginPage />)

    const fillButton = screen.getByText(/Personal Judicial:/i)
    fireEvent.click(fillButton)

    const submitBtn = screen.getByRole('button', { name: /Iniciar Sesión Segura/i })
    fireEvent.click(submitBtn)

    await waitFor(() => {
      expect(screen.getByRole('alert')).toBeInTheDocument()
    })
  })
})
