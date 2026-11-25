import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { Header } from '../components/layout/Header'
import { AuthProvider } from '../context/AuthContext'
import { authService } from '../services/auth.service'

describe('Header: Visualización del Logotipo, Navegación RBAC y Comportamiento Responsive', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('debe configurar atributos accesibles y preservación de proporción sin filtros para /assets/logo-pj.png', () => {
    render(
      <MemoryRouter>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )

    const img = screen.getByRole('img', { name: /Escudo Oficial del Poder Judicial del Perú/i })
    expect(img).toHaveAttribute('src', '/assets/logo-pj.png')
    expect(img).toHaveStyle({ objectFit: 'contain', width: 'auto', height: 'auto' })
    expect(img.style.filter).toBe('')
  })

  it('debe mostrar respaldo limpio sin imagen rota cuando falta logo-pj.png', () => {
    render(
      <MemoryRouter>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )

    const img = screen.getByRole('img', { name: /Escudo Oficial del Poder Judicial del Perú/i })
    fireEvent.error(img)

    expect(screen.getByTestId('institutional-logo-fallback')).toBeInTheDocument()
    expect(screen.queryByRole('img', { name: /Escudo Oficial/i })).not.toBeInTheDocument()
  })

  it('debe alternar menú móvil de forma accesible y declarar breakpoint responsive <= 820px', () => {
    const { container } = render(
      <MemoryRouter>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )

    const toggleBtn = container.querySelector('.mobile-menu-btn') as HTMLButtonElement
    expect(toggleBtn).not.toBeNull()
    expect(toggleBtn).toHaveAttribute('aria-label', 'Abrir menú de navegación')
    expect(toggleBtn).toHaveAttribute('aria-expanded', 'false')
    expect(toggleBtn).toHaveAttribute('aria-controls', 'mobile-nav-menu')

    fireEvent.click(toggleBtn)

    expect(toggleBtn).toHaveAttribute('aria-expanded', 'true')
    expect(toggleBtn).toHaveAttribute('aria-label', 'Cerrar menú de navegación')
    expect(screen.getByLabelText('Menú móvil')).toBeInTheDocument()

    const styleTag = container.querySelector('style')
    expect(styleTag?.textContent).toContain('@media (max-width: 820px)')
    expect(styleTag?.textContent).toContain('.desktop-nav')
    expect(styleTag?.textContent).toContain('.mobile-menu-btn')
  })

  it('ADMINISTRADOR ve enlace Administración pero NO Área Judicial ni Trazabilidad de Reportes', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '22222222-2222-4222-8222-222222222222',
      username: 'admin.test',
      correo: 'admin.test@example.test',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByText('Administración')).toBeInTheDocument()
    expect(screen.queryByText('Área Judicial')).not.toBeInTheDocument()
    expect(screen.queryByText('Trazabilidad de Reportes')).not.toBeInTheDocument()
    expect(screen.queryByText('Consulta Ciudadana')).not.toBeInTheDocument()
  })

  it('PERSONAL_JUDICIAL con REPORTE_CONSULTAR ve Área Judicial y Trazabilidad de Reportes pero NO Administración', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      correo: 'operador.test@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByText('Área Judicial')).toBeInTheDocument()
    expect(screen.getByText('Trazabilidad de Reportes')).toBeInTheDocument()
    expect(screen.queryByText('Administración')).not.toBeInTheDocument()
  })

  it('PERSONAL_VALIDADOR con permisos granulares ve Área Judicial y Trazabilidad de Reportes sin Administración', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '44444444-4444-4444-8444-444444444444',
      username: 'validador.test',
      correo: 'validador.test@example.test',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['DEPOSITO_VALIDAR', 'EXPEDIENTE_CONSULTAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByText('Área Judicial')).toBeInTheDocument()
    expect(screen.getByText('Trazabilidad de Reportes')).toBeInTheDocument()
    expect(screen.queryByText('Administración')).not.toBeInTheDocument()
  })

  it('PERSONAL_JUDICIAL sin autoridades judiciales no visualiza enlace Área Judicial', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111111',
      username: 'operador.reportes',
      correo: 'operador.reportes@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <Header />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.queryByText('Área Judicial')).not.toBeInTheDocument()
    expect(screen.getByText('Trazabilidad de Reportes')).toBeInTheDocument()
  })
})
