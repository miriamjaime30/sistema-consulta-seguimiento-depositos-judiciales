import type { ReactElement } from 'react'
import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { HomePage } from '../pages/HomePage'
import { Header } from '../components/layout/Header'
import { Footer } from '../components/layout/Footer'
import { AuthProvider } from '../context/AuthContext'
import { authService } from '../services/auth.service'

type UsuarioSimulado = ReturnType<typeof authService.getCurrentUser>

const TERMINOS_TECNICOS =
  /JWT|RS256|Gateway|microservicio|endpoint|beneficiario_expediente|-service|cuatro ojos|inmutable|causal|arquitect|HTTP|RFC 7807|TASK-|Forbidden|Unauthorized/i

const usuario = (roles: string[], authorities: string[]): UsuarioSimulado => ({
  id: '33333333-3333-4333-8333-333333333333',
  username: 'usuario.prueba',
  correo: 'usuario.prueba@example.test',
  roles,
  authorities,
  exp: Math.floor(Date.now() / 1000) + 900,
})

const PERFILES: Record<string, UsuarioSimulado> = {
  'sin sesión': null,
  beneficiario: usuario(['BENEFICIARIO'], ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR']),
  'personal judicial': usuario(['PERSONAL_JUDICIAL'], ['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR', 'REPORTE_CONSULTAR']),
  administrador: usuario(['ADMINISTRADOR'], ['USUARIO_CREAR']),
}

const renderConSesion = (ui: ReactElement, perfil: UsuarioSimulado) => {
  vi.spyOn(authService, 'getCurrentUser').mockReturnValue(perfil)
  return render(
    <MemoryRouter>
      <AuthProvider>{ui}</AuthProvider>
    </MemoryRouter>
  )
}

const enlace = (nombre: string) => screen.queryByRole('link', { name: nombre })

describe('TASK-90 U1: Página de inicio institucional', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it.each(Object.keys(PERFILES))('no muestra términos técnicos internos al perfil: %s', (perfil) => {
    const { container } = renderConSesion(<HomePage />, PERFILES[perfil])

    expect(container.textContent ?? '').not.toMatch(TERMINOS_TECNICOS)
    expect(container.querySelector('code')).toBeNull()
    expect(screen.getByRole('heading', { level: 1, name: 'Sistema de Consulta y Seguimiento de Depósitos Judiciales' })).toBeInTheDocument()
    expect(screen.queryByText('Consulta personal y protegida')).toBeNull()
  })

  it('presenta cinco preguntas frecuentes accesibles con details/summary', () => {
    const { container } = renderConSesion(<HomePage />, null)

    const seccion = screen.getByRole('region', { name: 'Preguntas frecuentes' })
    const detalles = seccion.querySelectorAll('details')
    expect(detalles).toHaveLength(5)
    detalles.forEach((detalle) => {
      expect(detalle.querySelector('summary')?.textContent?.trim()).toMatch(/^¿.+\?$/)
    })
    expect(within(seccion).getByText('¿Cómo consulto mis depósitos judiciales?')).toBeInTheDocument()
    expect(within(seccion).getByText('¿Qué hago si no encuentro mi información?')).toBeInTheDocument()
    expect(container.textContent).not.toMatch(/¿Cómo opera el acceso autorizado/)

    const primera = detalles[0] as HTMLDetailsElement
    expect(primera.open).toBe(false)
    fireEvent.click(primera.querySelector('summary') as HTMLElement)
    expect(primera.open).toBe(true)
  })

  it('usuario sin sesión ve solo los accesos de inicio de sesión y recuperación', () => {
    renderConSesion(<HomePage />, PERFILES['sin sesión'])

    expect(enlace('Iniciar sesión')).toHaveAttribute('href', '/login')
    expect(enlace('¿Olvidaste tu contraseña?')).toHaveAttribute('href', '/recuperar-contrasena')
    expect(enlace('Ir a Mi Portal del Beneficiario')).toBeNull()
    expect(enlace('Consultar expedientes')).toBeNull()
    expect(enlace('Ir al Área Judicial')).toBeNull()
    expect(enlace('Ir a Administración')).toBeNull()
  })

  it('beneficiario ve únicamente el acceso a su portal', () => {
    renderConSesion(<HomePage />, PERFILES.beneficiario)

    expect(enlace('Ir a Mi Portal del Beneficiario')).toHaveAttribute('href', '/portal')
    expect(enlace('Iniciar sesión')).toBeNull()
    expect(enlace('Consultar expedientes')).toBeNull()
    expect(enlace('Ir al Área Judicial')).toBeNull()
    expect(enlace('Ir a Administración')).toBeNull()
  })

  it('personal judicial con REPORTE_CONSULTAR ve la consulta de expedientes y el área judicial', () => {
    renderConSesion(<HomePage />, PERFILES['personal judicial'])

    expect(enlace('Consultar expedientes')).toHaveAttribute('href', '/seguimiento')
    expect(enlace('Ir al Área Judicial')).toHaveAttribute('href', '/judicial')
    expect(enlace('Iniciar sesión')).toBeNull()
    expect(enlace('Ir a Mi Portal del Beneficiario')).toBeNull()
    expect(enlace('Ir a Administración')).toBeNull()
  })

  it('administrador ve únicamente el acceso a administración', () => {
    renderConSesion(<HomePage />, PERFILES.administrador)

    expect(enlace('Ir a Administración')).toHaveAttribute('href', '/admin')
    expect(enlace('Iniciar sesión')).toBeNull()
    expect(enlace('Consultar expedientes')).toBeNull()
    expect(enlace('Ir al Área Judicial')).toBeNull()
    expect(enlace('Ir a Mi Portal del Beneficiario')).toBeNull()
  })
})

describe('TASK-90 U2: Encabezado y pie de página institucionales', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('el pie de página no muestra la etiqueta de prototipo ni referencias técnicas (TASK-UX-03)', () => {
    const { container } = renderConSesion(<Footer />, null)

    expect(container.textContent ?? '').not.toMatch(/prototipo académico/i)
    expect(container.textContent).toMatch(/no autoriza cobros bancarios/)
    expect(screen.getByText('Proyecto académico SCS · 2026')).toBeInTheDocument()
    expect(container.textContent ?? '').not.toMatch(/©|Poder Judicial|Corte Superior/)
    expect(container.querySelector('img')).toBeNull()
    expect(screen.getByText('Protección de la información')).toBeInTheDocument()
    expect(screen.getByText('Versión 1.0.1')).toBeInTheDocument()
    expect(container.textContent ?? '').not.toMatch(TERMINOS_TECNICOS)
  })

  it('el encabezado sin sesión muestra «Consultar expedientes» sin la etiqueta de prototipo (TASK-UX-03)', () => {
    const { container } = renderConSesion(<Header />, null)

    expect(screen.getByRole('link', { name: 'Consultar expedientes' })).toHaveAttribute('href', '/seguimiento')
    expect(container.textContent ?? '').not.toMatch(/prototipo académico/i)
    expect(screen.getByRole('link', { name: 'Iniciar sesión' })).toHaveAttribute('href', '/login')
    expect(container.textContent ?? '').not.toMatch(/Consulta Ciudadana|Trazabilidad de Reportes|Acceso al sistema/)
  })

  it('el menú móvil usa la misma denominación «Consultar expedientes»', () => {
    const { container } = renderConSesion(<Header />, PERFILES['personal judicial'])

    const botonMenu = container.querySelector('.mobile-menu-btn') as HTMLButtonElement
    expect(botonMenu).toHaveAttribute('aria-label', 'Abrir menú de navegación')
    fireEvent.click(botonMenu)
    const menuMovil = screen.getByLabelText('Menú móvil')
    expect(within(menuMovil).getByRole('link', { name: 'Consultar expedientes' })).toHaveAttribute('href', '/seguimiento')
  })

  it('el icono del encabezado es decorativo y no expone rutas internas de archivos', () => {
    const { container } = renderConSesion(<Header />, null)

    const icono = screen.getByTestId('app-icon-slot')
    expect(icono).toHaveAttribute('aria-hidden', 'true')
    expect(icono.getAttribute('title')).toBeNull()
    expect(container.innerHTML).not.toMatch(/frontend\/|public\/|\/assets\/|\.png/i)
  })
})
