import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, waitFor, fireEvent } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import {
  apiClient,
  AUTH_TOKEN_STORAGE_KEY,
  REFRESH_TOKEN_STORAGE_KEY,
  type UnauthorizedReason,
} from '../services/api.client'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'

/**
 * TASK-92-FIX-01 (FIX-01): una contraseña actual incorrecta en el cambio de contraseña no debe cerrar la
 * sesión. identity-service la rechaza con 401 y tipo `urn:pj-ayacucho:problem:invalid-credentials` después
 * de autenticar el JWT; los rechazos de sesión (gateway / entry point) usan otro tipo y conservan el
 * tratamiento de seguridad habitual (renovación única y cierre de sesión si falla).
 */

const TIPO_CONTRASENA_INCORRECTA = 'urn:pj-ayacucho:problem:invalid-credentials'
const TIPO_SESION_RECHAZADA = 'https://pj.ayacucho.gob.pe/errors/unauthorized'
const MENSAJE_CONTRASENA_INCORRECTA = 'La contraseña actual no es correcta. Verifíquela e inténtelo nuevamente.'
const AVISO_NO_VALIDADA = 'No se pudo validar su sesión. Inicie sesión nuevamente.'

function base64Url(obj: object): string {
  const bytes = new TextEncoder().encode(JSON.stringify(obj))
  let binary = ''
  for (const b of bytes) binary += String.fromCharCode(b)
  return btoa(binary).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
}

function jwt(expOffsetSec: number, username = 'benef.clave'): string {
  const now = Math.floor(Date.now() / 1000)
  const payload = {
    sub: '66666666-6666-4666-8666-666666666666',
    username,
    correo: `${username}@example.invalid`,
    roles: ['BENEFICIARIO'],
    authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
    iat: now - 60,
    exp: now + expOffsetSec,
    jti: `jti-${Math.random().toString(36).slice(2, 10)}`,
  }
  return `${base64Url({ alg: 'RS256', typ: 'JWT' })}.${base64Url(payload)}.firma-de-prueba`
}

const problema = (status: number, type: string | undefined, detail: string) =>
  new Response(JSON.stringify({ ...(type ? { type } : {}), title: 'Rechazo', status, detail }), {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  })

const tokensNuevos = (accessToken: string, refreshToken: string) =>
  new Response(JSON.stringify({ accessToken, refreshToken, tokenType: 'Bearer', expiresIn: 900 }), {
    status: 200,
    headers: { 'Content-Type': 'application/json' },
  })

const renderPerfil = () =>
  render(
    <MemoryRouter initialEntries={['/portal/perfil']}>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </MemoryRouter>
  )

const enviarCambio = (actual = 'ClaveErrada#1') => {
  fireEvent.change(screen.getByLabelText(/Contraseña actual/i), { target: { value: actual } })
  fireEvent.change(screen.getByLabelText(/^Nueva contraseña/i), { target: { value: 'ClaveNueva#2026' } })
  fireEvent.change(screen.getByLabelText(/Confirmar nueva contraseña/i), { target: { value: 'ClaveNueva#2026' } })
  fireEvent.click(screen.getByRole('button', { name: /Actualizar Contraseña/i }))
}

const llamadas = (fetchMock: ReturnType<typeof vi.fn>, fragmento: string) =>
  fetchMock.mock.calls.filter(([url]) => String(url).includes(fragmento))

describe('TASK-92-FIX-01 · FIX-01: contraseña actual incorrecta frente a sesión inválida', () => {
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

  it('contraseña actual incorrecta: mensaje comprensible, sin renovar ni cerrar la sesión', async () => {
    const acceso = jwt(900)
    const renovacion = 'f1'.repeat(32)
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, acceso)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, renovacion)
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).includes('/auth/change-password')) {
        return problema(401, TIPO_CONTRASENA_INCORRECTA, 'La contraseña actual ingresada es incorrecta.')
      }
      return tokensNuevos(jwt(900), 'f2'.repeat(32))
    })
    globalThis.fetch = fetchMock as typeof fetch

    renderPerfil()
    enviarCambio()

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_CONTRASENA_INCORRECTA)
    })
    expect(screen.getByRole('alert')).not.toHaveTextContent(/401|HTTP|ingresada es incorrecta|credenciales/i)
    expect(llamadas(fetchMock, '/auth/change-password')).toHaveLength(1)
    expect(llamadas(fetchMock, '/auth/refresh')).toHaveLength(0)
    expect(motivos).toEqual([])
    // La sesión sigue intacta y el usuario permanece en su perfil.
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBe(acceso)
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe(renovacion)
    expect(screen.getByText('benef.clave')).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Acceso Institucional' })).not.toBeInTheDocument()
    expect(screen.queryByText(/Sesión expirada|Sesión no validada/i)).not.toBeInTheDocument()
  })

  it.each([
    ['tipo de sesión rechazada del gateway', TIPO_SESION_RECHAZADA],
    ['sin tipo RFC 7807', undefined],
  ])(
    'sesión realmente inválida (%s): se intenta una única renovación y, si se rechaza, se cierra la sesión',
    async (_caso, tipo) => {
      sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(900))
      sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'f3'.repeat(32))
      const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
        if (String(input).includes('/auth/refresh')) {
          return problema(401, 'https://pj.ayacucho.gob.pe/errors/invalid-token', 'El token de refresco es inválido.')
        }
        return problema(401, tipo, 'Token de autenticación ausente, expirado o no válido.')
      })
      globalThis.fetch = fetchMock as typeof fetch

      renderPerfil()
      enviarCambio()

      await waitFor(() => {
        expect(screen.getByRole('heading', { name: 'Acceso Institucional' })).toBeInTheDocument()
      })
      expect(llamadas(fetchMock, '/auth/refresh')).toHaveLength(1)
      expect(motivos).toEqual(['sesion-no-validada'])
      expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
      expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()
      expect(screen.getByText(AVISO_NO_VALIDADA)).toBeInTheDocument()
      expect(screen.queryByText(MENSAJE_CONTRASENA_INCORRECTA)).not.toBeInTheDocument()
      expect(screen.queryByText(/Sesión expirada|ha expirado/i)).not.toBeInTheDocument()
    }
  )

  it('sesión inválida que se recupera al renovar: el cambio se reintenta una vez con el token nuevo', async () => {
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(900))
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'f4'.repeat(32))
    const accesoNuevo = jwt(900)
    let intentos = 0
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).includes('/auth/refresh')) return tokensNuevos(accesoNuevo, 'f5'.repeat(32))
      intentos += 1
      return intentos === 1
        ? problema(401, TIPO_SESION_RECHAZADA, 'Token de autenticación ausente, expirado o no válido.')
        : new Response(null, { status: 204 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    renderPerfil()
    enviarCambio('ClaveCorrecta#1')

    await waitFor(() => {
      expect(screen.getByText(/Su contraseña se actualizó correctamente/i)).toBeInTheDocument()
    })
    expect(llamadas(fetchMock, '/auth/refresh')).toHaveLength(1)
    expect(llamadas(fetchMock, '/auth/change-password')).toHaveLength(2)
    const segundoIntento = llamadas(fetchMock, '/auth/change-password')[1][1] as RequestInit
    expect(new Headers(segundoIntento.headers).get('Authorization')).toBe(`Bearer ${accesoNuevo}`)
    expect(motivos).toEqual([])
  })

  it('el tipo de contraseña incorrecta fuera de /auth/change-password no evita el tratamiento de sesión', async () => {
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(900))
    const fetchMock = vi.fn().mockResolvedValue(problema(401, TIPO_CONTRASENA_INCORRECTA, 'Credenciales inválidas'))
    globalThis.fetch = fetchMock as typeof fetch

    await expect(apiClient.get('/mis-depositos')).rejects.toMatchObject({ status: 401 })

    expect(motivos).toEqual(['sesion-no-validada'])
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
  })

  it('renovación correcta previa al envío: un error de contraseña actual no cierra la sesión renovada', async () => {
    // Acceso vencido + token de renovación: la sesión se renueva correctamente antes de usar el formulario.
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(-60))
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'f6'.repeat(32))
    const accesoRenovado = jwt(900)
    const renovacionNueva = 'f7'.repeat(32)
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).includes('/auth/refresh')) return tokensNuevos(accesoRenovado, renovacionNueva)
      return problema(401, TIPO_CONTRASENA_INCORRECTA, 'La contraseña actual ingresada es incorrecta.')
    })
    globalThis.fetch = fetchMock as typeof fetch

    renderPerfil()
    await waitFor(() => {
      expect(screen.getByText('benef.clave')).toBeInTheDocument()
    })
    enviarCambio()

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_CONTRASENA_INCORRECTA)
    })
    expect(llamadas(fetchMock, '/auth/refresh')).toHaveLength(1)
    expect(llamadas(fetchMock, '/auth/change-password')).toHaveLength(1)
    expect(motivos).toEqual([])
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBe(accesoRenovado)
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe(renovacionNueva)
    expect(screen.queryByRole('heading', { name: 'Acceso Institucional' })).not.toBeInTheDocument()
  })

  it('tras un error de contraseña, el cierre de sesión manual funciona y no muestra avisos de sesión', async () => {
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt(900))
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'f8'.repeat(32))
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).includes('/auth/change-password')) {
        return problema(401, TIPO_CONTRASENA_INCORRECTA, 'La contraseña actual ingresada es incorrecta.')
      }
      return new Response(null, { status: 204 })
    }) as typeof fetch

    renderPerfil()
    enviarCambio()
    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_CONTRASENA_INCORRECTA)
    })

    fireEvent.click(screen.getByRole('button', { name: 'Cerrar sesión' }))

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Acceso Institucional' })).toBeInTheDocument()
    })
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(screen.queryByText(/Sesión expirada|Sesión no validada|No se pudo validar/i)).not.toBeInTheDocument()
    expect(motivos).toEqual([])
  })
})
