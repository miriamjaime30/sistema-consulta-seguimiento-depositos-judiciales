import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { MainLayout } from '../components/layout/MainLayout'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'
import { AVISO_ACADEMICO } from '../utils/avisoAcademico'

/**
 * Regresión del despliegue público de demostración: el aviso académico exacto debe verse en todas las rutas
 * (públicas, de acceso, internas por rol y 404) y ninguna ruta debe mostrar escudo ni atribución institucional.
 */

type Perfil = {
  roles: string[]
  authorities: string[]
}

const PERFILES: Record<string, Perfil> = {
  beneficiario: {
    roles: ['BENEFICIARIO'],
    authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
  },
  judicial: {
    roles: ['PERSONAL_JUDICIAL'],
    authorities: ['EXPEDIENTE_CONSULTAR', 'DEPOSITO_REGISTRAR', 'REPORTE_CONSULTAR'],
  },
  administrador: {
    roles: ['ADMINISTRADOR'],
    authorities: ['USUARIO_CREAR'],
  },
}

const MARCA_INSTITUCIONAL = /Escudo|Poder Judicial|Corte Superior|Distrito Judicial de Ayacucho|©/i

const renderRuta = (ruta: string, perfil: Perfil | null) => {
  if (perfil) {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'usuario.demo',
      correo: 'usuario.demo@example.test',
      roles: perfil.roles,
      authorities: perfil.authorities,
      exp: Math.floor(Date.now() / 1000) + 900,
    })
  }
  return render(
    <MemoryRouter initialEntries={[ruta]}>
      <AuthProvider>
        <MainLayout>
          <AppRoutes />
        </MainLayout>
      </AuthProvider>
    </MemoryRouter>
  )
}

const comprobarAvisoYSinMarca = (container: HTMLElement) => {
  const aviso = screen.getByRole('note', { name: 'Aviso de demostración académica' })
  expect(aviso).toHaveTextContent(AVISO_ACADEMICO)
  expect(screen.getAllByText(AVISO_ACADEMICO)).toHaveLength(1)
  expect(container.textContent ?? '').not.toMatch(MARCA_INSTITUCIONAL)
  expect(container.innerHTML).not.toContain('logo-pj')
  expect(container.querySelector('img[src$=".png"]')).toBeNull()
}

describe('Aviso de demostración académica en el despliegue público', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    // Las páginas internas consultan la API al montarse: la petición queda pendiente para no depender del backend.
    globalThis.fetch = vi.fn(() => new Promise<Response>(() => {})) as typeof fetch
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    vi.restoreAllMocks()
  })

  it('el texto del aviso es exactamente el aprobado para la publicación', () => {
    expect(AVISO_ACADEMICO).toBe(
      'Demostración académica. No es un sistema oficial ni debe utilizarse para operaciones judiciales reales.'
    )
  })

  it.each([
    ['inicio', '/'],
    ['acceso', '/login'],
    ['recuperación de contraseña', '/recuperar-contrasena'],
    ['restablecimiento de contraseña', '/restablecer-contrasena'],
    ['consulta sin sesión', '/seguimiento'],
    ['404', '/ruta-que-no-existe'],
  ])('muestra el aviso y ninguna marca institucional en la ruta pública de %s', (_nombre, ruta) => {
    const { container } = renderRuta(ruta, null)
    comprobarAvisoYSinMarca(container)
  })

  it('muestra el aviso en la pantalla de acceso a la que redirige una ruta protegida sin sesión', () => {
    const { container } = renderRuta('/judicial', null)
    expect(screen.getByRole('heading', { name: 'Acceso al sistema' })).toBeInTheDocument()
    comprobarAvisoYSinMarca(container)
  })

  it.each([
    ['portal del beneficiario', '/portal', PERFILES.beneficiario],
    ['mis expedientes', '/portal/expedientes', PERFILES.beneficiario],
    ['área judicial', '/judicial', PERFILES.judicial],
    ['administración', '/admin', PERFILES.administrador],
  ])('muestra el aviso y ninguna marca institucional en la página interna de %s', (_nombre, ruta, perfil) => {
    const { container } = renderRuta(ruta, perfil)
    expect(screen.queryByRole('heading', { name: 'Acceso al sistema' })).not.toBeInTheDocument()
    comprobarAvisoYSinMarca(container)
  })
})
