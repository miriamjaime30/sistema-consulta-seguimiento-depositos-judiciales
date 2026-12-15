import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, waitFor, act, fireEvent } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import {
  apiClient,
  AUTH_TOKEN_STORAGE_KEY,
  REFRESH_TOKEN_STORAGE_KEY,
  type UnauthorizedReason,
} from '../services/api.client'
import { AuthProvider, useAuth } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'

/**
 * TASK-91-FIX-02 / TASK-92-FIX-01: el aviso «Su sesión ha expirado» solo aparece con evidencia local de
 * vencimiento (token de acceso vencido según su exp y sin token de renovación). Los demás rechazos, incluida
 * la renovación rechazada (el servidor no distingue vencido de revocado), usan un mensaje neutral.
 */

const AVISO_EXPIRADA = 'Su sesión ha expirado. Inicie sesión nuevamente.'
const AVISO_NO_VALIDADA = 'No se pudo validar su sesión. Inicie sesión nuevamente.'

function base64Url(obj: object): string {
  const bytes = new TextEncoder().encode(JSON.stringify(obj))
  let binary = ''
  for (const b of bytes) binary += String.fromCharCode(b)
  return btoa(binary).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
}

function jwt(expOffsetSec: number, roles = ['ADMINISTRADOR'], authorities = ['USUARIO_CREAR']): string {
  const now = Math.floor(Date.now() / 1000)
  const payload = {
    sub: '22222222-2222-4222-8222-222222222222',
    username: 'admin.prueba',
    correo: 'admin.prueba@example.invalid',
    roles,
    authorities,
    iat: now - 60,
    exp: now + expOffsetSec,
    jti: `jti-${Math.random().toString(36).slice(2, 10)}`,
  }
  return `${base64Url({ alg: 'RS256', typ: 'JWT' })}.${base64Url(payload)}.firma-de-prueba`
}

const problema = (status: number, detail: string) =>
  new Response(JSON.stringify({ status, title: 'Rechazo', detail }), {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  })

const tokensNuevos = (accessToken: string, refreshToken: string) =>
  new Response(JSON.stringify({ accessToken, refreshToken, tokenType: 'Bearer', expiresIn: 900 }), {
    status: 200,
    headers: { 'Content-Type': 'application/json' },
  })

const renderEn = (ruta: string) =>
  render(
    <MemoryRouter initialEntries={[ruta]}>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </MemoryRouter>
  )

const esperarLogin = () =>
  waitFor(() => {
    expect(screen.getByRole('heading', { name: 'Acceso Institucional' })).toBeInTheDocument()
  })

describe('TASK-91-FIX-02: clasificación del aviso de sesión', () => {
  const originalFetch = globalThis.fetch
  let motivos: UnauthorizedReason[]
  let desuscribir: () => void

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
    motivos = []
    desuscribir = apiClient.onUnauthorized((motivo) => {
      motivos.push(motivo)
    })
  })

  afterEach(() => {
    desuscribir()
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  describe('1. Token de renovación vencido o revocado', () => {
    it('con el acceso ya vencido, un 401 de renovación no afirma vencimiento (no se distingue de una revocación)', async () => {
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(-600))
      sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'a1'.repeat(32))
      const fetchMock = vi.fn().mockResolvedValue(problema(401, 'El token de refresco es inválido, ha expirado o ha sido revocado.'))
      globalThis.fetch = fetchMock as typeof fetch

      renderEn('/admin')
      await esperarLogin()

      expect(screen.getByText('Sesión no validada')).toBeInTheDocument()
      expect(screen.getByText(AVISO_NO_VALIDADA)).toBeInTheDocument()
      expect(screen.queryByText('Sesión expirada')).not.toBeInTheDocument()
      expect(screen.queryByText(AVISO_EXPIRADA)).not.toBeInTheDocument()
      expect(screen.queryByText(/token de refresco|revocado/i)).not.toBeInTheDocument()
      expect(motivos).toEqual(['sesion-no-validada'])
      expect(fetchMock).toHaveBeenCalledTimes(1)
      expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()
    })

    it('con el acceso aún vigente, un 401 de renovación no afirma vencimiento (posible revocación)', async () => {
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(600))
      sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'a2'.repeat(32))
      const fetchMock = vi.fn().mockResolvedValue(problema(401, 'No autorizado'))
      globalThis.fetch = fetchMock as typeof fetch

      renderEn('/admin')
      await esperarLogin()

      expect(screen.getByText('Sesión no validada')).toBeInTheDocument()
      expect(screen.getByText(AVISO_NO_VALIDADA)).toBeInTheDocument()
      expect(screen.queryByText(/Sesión expirada|ha expirado/i)).not.toBeInTheDocument()
      expect(motivos).toEqual(['sesion-no-validada'])
    })

    it('un rechazo de renovación distinto de 401 (cuenta inactiva o bloqueada) no afirma vencimiento', async () => {
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(-600))
      sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'a3'.repeat(32))
      globalThis.fetch = vi.fn().mockResolvedValue(problema(403, 'La cuenta de usuario se encuentra inactiva.')) as typeof fetch

      renderEn('/admin')
      await esperarLogin()

      expect(screen.getByText(AVISO_NO_VALIDADA)).toBeInTheDocument()
      expect(screen.queryByText(/Sesión expirada|inactiva/i)).not.toBeInTheDocument()
      expect(motivos).toEqual(['sesion-no-validada'])
      expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()
    })
  })

  describe('2. Sin token de renovación', () => {
    it('con el acceso vencido localmente se notifica vencimiento sin llamar al servidor', async () => {
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(-60))
      const fetchMock = vi.fn()
      globalThis.fetch = fetchMock as typeof fetch

      await expect(apiClient.get('/admin/usuarios')).rejects.toMatchObject({ status: 401 })

      expect(motivos).toEqual(['sesion-expirada'])
      expect(fetchMock).not.toHaveBeenCalled()
      expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    })

    it('con el acceso vigente, un 401 del servidor no se presenta como vencimiento', async () => {
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(600))
      const fetchMock = vi.fn().mockResolvedValue(problema(401, 'Token no válido'))
      globalThis.fetch = fetchMock as typeof fetch

      renderEn('/admin')
      await esperarLogin()

      expect(screen.getByText(AVISO_NO_VALIDADA)).toBeInTheDocument()
      expect(screen.queryByText(/Sesión expirada|ha expirado/i)).not.toBeInTheDocument()
      expect(motivos).toEqual(['sesion-no-validada'])
    })
  })

  it('3. un 401 del recurso tras una renovación correcta muestra el mensaje neutral, sin bucles de renovación', async () => {
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(600))
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'b1'.repeat(32))
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).includes('/auth/refresh')) {
        return tokensNuevos(jwt(900), 'b2'.repeat(32))
      }
      return problema(401, 'Token no aceptado')
    })
    globalThis.fetch = fetchMock as typeof fetch

    renderEn('/admin')
    await esperarLogin()

    const llamadasRefresh = fetchMock.mock.calls.filter(([url]) => String(url).includes('/auth/refresh'))
    expect(llamadasRefresh).toHaveLength(1)
    expect(screen.getByText('Sesión no validada')).toBeInTheDocument()
    expect(screen.getByText(AVISO_NO_VALIDADA)).toBeInTheDocument()
    expect(screen.queryByText(/Sesión expirada|ha expirado/i)).not.toBeInTheDocument()
    expect(motivos).toEqual(['sesion-no-validada'])
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()
  })

  it('4. un cierre manual durante la renovación no muestra ningún aviso de sesión', async () => {
    // Acceso vencido + token de renovación: AuthProvider inicia la renovación al montarse.
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(-600))
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'c1'.repeat(32))
    let liberarRenovacion!: (r: Response) => void
    const renovacion = new Promise<Response>((resolve) => {
      liberarRenovacion = resolve
    })
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).includes('/auth/refresh')) return renovacion
      return new Response(null, { status: 204 })
    }) as typeof fetch

    const BotonCerrar = () => {
      const { logout } = useAuth()
      return (
        <button type="button" onClick={logout}>
          Cerrar sesión de prueba
        </button>
      )
    }

    render(
      <MemoryRouter initialEntries={['/login']}>
        <AuthProvider>
          <BotonCerrar />
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    fireEvent.click(screen.getByRole('button', { name: 'Cerrar sesión de prueba' }))
    // Deja pasar el reinicio diferido de isManualLogoutRef antes de que responda la renovación.
    await act(async () => {
      await new Promise((r) => setTimeout(r, 20))
    })
    await act(async () => {
      liberarRenovacion(tokensNuevos(jwt(900), 'c2'.repeat(32)))
      await new Promise((r) => setTimeout(r, 20))
    })

    await esperarLogin()
    expect(screen.queryByText(/Sesión expirada|Sesión no validada|ha expirado|No se pudo validar/i)).not.toBeInTheDocument()
    expect(motivos).toEqual([])
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()
  })

  describe('5. Fallo de red o indisponibilidad al renovar', () => {
    it('sin respuesta del servidor informa del problema de conexión y conserva el token de renovación', async () => {
      const refresh = 'd1'.repeat(32)
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(-600))
      sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, refresh)
      const fetchMock = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'))
      globalThis.fetch = fetchMock as typeof fetch

      renderEn('/admin')
      await esperarLogin()

      expect(screen.getByText('No se pudo conectar con el sistema. Inténtelo nuevamente.')).toBeInTheDocument()
      expect(screen.queryByText(/Sesión expirada|ha expirado|Failed to fetch|internet/i)).not.toBeInTheDocument()
      expect(motivos).toEqual([])
      expect(fetchMock).toHaveBeenCalledTimes(1)
      expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe(refresh)
    })

    it('con el servicio no disponible lo indica de forma distinta al fallo de conexión', async () => {
      const refresh = 'd2'.repeat(32)
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(-600))
      sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, refresh)
      const fetchMock = vi.fn().mockResolvedValue(problema(503, 'Servicio no disponible'))
      globalThis.fetch = fetchMock as typeof fetch

      renderEn('/admin')
      await esperarLogin()

      expect(screen.getByText('El sistema no está disponible en este momento. Inténtelo más tarde.')).toBeInTheDocument()
      expect(screen.queryByText(/No se pudo conectar|Sesión expirada|ha expirado/i)).not.toBeInTheDocument()
      expect(motivos).toEqual([])
      expect(fetchMock).toHaveBeenCalledTimes(1)
      expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe(refresh)
    })
  })
})
