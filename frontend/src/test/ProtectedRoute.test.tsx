import { describe, it, expect, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Routes, Route } from 'react-router-dom'
import { ProtectedRoute } from '../routes/ProtectedRoute'
import { AuthProvider } from '../context/AuthContext'
import { authService } from '../services/auth.service'

describe('ProtectedRoute', () => {
  it('debe redirigir al login si el usuario no está autenticado', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue(null)

    render(
      <MemoryRouter initialEntries={['/protegido']}>
        <AuthProvider>
          <Routes>
            <Route path="/login" element={<div>Página de Login</div>} />
            <Route
              path="/protegido"
              element={
                <ProtectedRoute>
                  <div>Contenido Protegido</div>
                </ProtectedRoute>
              }
            />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByText('Página de Login')).toBeInTheDocument()
    expect(screen.queryByText('Contenido Protegido')).not.toBeInTheDocument()
  })

  it('debe mostrar alerta 403 Forbidden si el rol es insuficiente', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '22222222-2222-4222-8222-222222222222',
      username: 'admin.general',
      correo: 'admin@pj.ayacucho.gob.pe',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR'],
    })

    render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <Routes>
            <Route
              path="/judicial"
              element={
                <ProtectedRoute requiredRole="PERSONAL_JUDICIAL">
                  <div>Despacho Judicial</div>
                </ProtectedRoute>
              }
            />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('alert')).toBeInTheDocument()
    expect(screen.getByText(/Acceso Denegado \(HTTP 403 Forbidden\)/i)).toBeInTheDocument()
    expect(screen.queryByText('Despacho Judicial')).not.toBeInTheDocument()
  })

  it('debe renderizar el contenido cuando el usuario posee el rol autorizado', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111111',
      username: 'operador.judicial',
      correo: 'operador@pj.ayacucho.gob.pe',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
    })

    render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <Routes>
            <Route
              path="/judicial"
              element={
                <ProtectedRoute requiredRole="PERSONAL_JUDICIAL">
                  <div>Despacho Judicial Autorizado</div>
                </ProtectedRoute>
              }
            />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByText('Despacho Judicial Autorizado')).toBeInTheDocument()
  })
})
