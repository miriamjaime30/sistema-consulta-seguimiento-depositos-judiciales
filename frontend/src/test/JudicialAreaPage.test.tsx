import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'

describe('JudicialAreaPage — Alineación RBAC granular (TASK-RBAC-02)', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('PERSONAL_JUDICIAL con DEPOSITO_REGISTRAR y EXPEDIENTE_CONSULTAR visualiza consultas y registro', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111111',
      username: 'jperez',
      correo: 'jperez@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('tab', { name: /Consultar Expediente \/ Depósito/i })).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: /Registrar Nuevo Expediente/i })).toBeInTheDocument()
    expect(screen.getByText(/Consultar Causa en judicial-service/i)).toBeInTheDocument()
    expect(screen.getByText(/Consultar Depósito Judicial/i)).toBeInTheDocument()
  })

  it('PERSONAL_VALIDADOR con DEPOSITO_VALIDAR y EXPEDIENTE_CONSULTAR ve consultas sin alta de expedientes', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '44444444-4444-4444-8444-444444444444',
      username: 'mvalenzuela',
      correo: 'validador@example.test',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['DEPOSITO_VALIDAR', 'EXPEDIENTE_CONSULTAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('tab', { name: /Consultar Expediente \/ Depósito/i })).toBeInTheDocument()
    expect(screen.queryByRole('tab', { name: /Registrar Nuevo Expediente/i })).not.toBeInTheDocument()
    expect(screen.getByText(/sin permiso DEPOSITO_REGISTRAR/i)).toBeInTheDocument()
    expect(screen.getByText(/Consultar Causa en judicial-service/i)).toBeInTheDocument()
    expect(screen.getByText(/Consultar Depósito Judicial/i)).toBeInTheDocument()
  })

  it('oculta consulta de expediente cuando falta EXPEDIENTE_CONSULTAR aunque exista DEPOSITO_VALIDAR', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '44444444-4444-4444-8444-444444444444',
      username: 'mvalenzuela.sin.exp',
      correo: 'validador@example.test',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['DEPOSITO_VALIDAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.queryByText(/Consultar Causa en judicial-service/i)).not.toBeInTheDocument()
    expect(screen.getByText(/Consultar Depósito Judicial/i)).toBeInTheDocument()
  })

  it('ADMINISTRADOR queda completamente bloqueado de /judicial y sin permiso de alta', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '22222222-2222-4222-8222-222222222222',
      username: 'admin.test',
      correo: 'admin@example.test',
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

    expect(screen.getByRole('alert')).toHaveTextContent(/Acceso Denegado \(HTTP 403 Forbidden\)/i)
    expect(screen.queryByText(/Registrar Nuevo Expediente/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Consultar Causa en judicial-service/i)).not.toBeInTheDocument()
  })
})
