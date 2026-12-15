import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, waitFor, act, fireEvent } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import {
  apiClient,
  AUTH_TOKEN_STORAGE_KEY,
  REFRESH_TOKEN_STORAGE_KEY,
} from '../services/api.client'
import { authService } from '../services/auth.service'
import { reportsService } from '../services/reports.service'
import { AuthProvider, useAuth } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { ApiError } from '../types/api.types'

function toBase64UrlNoPadding(obj: object): string {
  const bytes = new TextEncoder().encode(JSON.stringify(obj))
  let binary = ''
  for (const b of bytes) {
    binary += String.fromCharCode(b)
  }
  return btoa(binary).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
}

function makeStructuredJwt(overrides: {
  expOffsetSec: number
  sub?: string
  username?: string
  correo?: string
  roles?: string[]
  authorities?: string[]
  jti?: string
}): string {
  const nowSec = Math.floor(Date.now() / 1000)
  const header = { alg: 'RS256', typ: 'JWT', kid: 'pj-ayacucho-k1' }
  const payload = {
    iss: 'https://pj.ayacucho.gob.pe/identity',
    sub: overrides.sub ?? '11111111-1111-4111-8111-111111111111',
    username: overrides.username ?? 'operador.test',
    correo: overrides.correo ?? 'operador.test@example.invalid',
    roles: overrides.roles ?? ['PERSONAL_JUDICIAL'],
    authorities: overrides.authorities ?? ['DEPOSITO_REGISTRAR', 'REPORTE_CONSULTAR'],
    iat: nowSec - 960,
    exp: nowSec + overrides.expOffsetSec,
    jti: overrides.jti ?? `jti-${Math.random().toString(36).slice(2, 10)}`,
  }
  return `${toBase64UrlNoPadding(header)}.${toBase64UrlNoPadding(payload)}.mock-rsa-sig`
}

const deferred = <T,>() => {
  let resolve!: (val: T) => void
  let reject!: (err: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

describe('TASK-FE-03-FIX-01: Ciclo de Renovación y Persistencia de Sesión', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
    vi.useRealTimers()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    vi.useRealTimers()
    sessionStorage.clear()
  })

  it('access token expirado por temporizador con refresh token válido renueva silenciosamente y rota ambos tokens', async () => {
    vi.useFakeTimers()
    const initialJwt = makeStructuredJwt({ expOffsetSec: 5, jti: 'jti-1' })
    const rotatedJwt = makeStructuredJwt({ expOffsetSec: 900, jti: 'jti-2' })
    const refresh1 = 'a1'.repeat(32)
    const refresh2 = 'b2'.repeat(32)

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, initialJwt)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, refresh1)

    const fetchMock = vi.fn().mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          accessToken: rotatedJwt,
          refreshToken: refresh2,
          tokenType: 'Bearer',
          expiresIn: 900,
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      )
    )
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByText(/Gestión Jurisdiccional y Depósitos/i)).toBeInTheDocument()

    await act(async () => {
      await vi.advanceTimersByTimeAsync(5300)
    })

    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(String(fetchMock.mock.calls[0][0])).toBe('/api/v1/auth/refresh')
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBe(rotatedJwt)
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe(refresh2)
    expect(screen.getByText(/Gestión Jurisdiccional y Depósitos/i)).toBeInTheDocument()
    expect(screen.queryByText(/Sesión Expirada/i)).not.toBeInTheDocument()
  })

  it('recupera la sesión automáticamente tras recargar página cuando el JWT expiró pero existe refresh token válido', async () => {
    const expiredJwt = makeStructuredJwt({ expOffsetSec: -120, jti: 'jti-expired' })
    const freshJwt = makeStructuredJwt({ expOffsetSec: 900, jti: 'jti-fresh' })
    const refreshOld = 'c3'.repeat(32)
    const refreshNew = 'd4'.repeat(32)

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, expiredJwt)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, refreshOld)

    const fetchMock = vi.fn().mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          accessToken: freshJwt,
          refreshToken: refreshNew,
          tokenType: 'Bearer',
          expiresIn: 900,
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      )
    )
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText(/Gestión Jurisdiccional y Depósitos/i)).toBeInTheDocument()
    })

    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBe(freshJwt)
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe(refreshNew)
    expect(screen.queryByText('Acceso Institucional')).not.toBeInTheDocument()
  })

  it('limpia sesión y redirige a /login cuando el refresh token ha expirado (HTTP 401 en /auth/refresh) sin bucles', async () => {
    const expiredJwt = makeStructuredJwt({ expOffsetSec: -600 })
    const expiredRefresh = 'e5'.repeat(32)

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, expiredJwt)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, expiredRefresh)

    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          type: 'https://pj.ayacucho.gob.pe/errors/invalid-token',
          title: 'Token inválido',
          status: 401,
          detail: 'El token de refresco es inválido, ha expirado o ha sido revocado.',
        }),
        { status: 401, headers: { 'Content-Type': 'application/problem+json' } }
      )
    )
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('Acceso Institucional')).toBeInTheDocument()
    })

    // El 401 de renovación no distingue vencimiento de revocación: se muestra el aviso neutral.
    expect(screen.getByText('No se pudo validar su sesión. Inicie sesión nuevamente.')).toBeInTheDocument()
    expect(screen.queryByText(/Sesión Expirada|Su sesión ha expirado/i)).not.toBeInTheDocument()
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('limpia sesión sin ciclos cuando una llamada recibe 401 y el refresh token fue revocado (401 en /auth/refresh)', async () => {
    const activeJwt = makeStructuredJwt({
      expOffsetSec: 600,
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR'],
    })
    const revokedRefresh = 'f6'.repeat(32)

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, activeJwt)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, revokedRefresh)

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            status: 401,
            title: 'No autorizado',
            detail: 'Token revocado o expirado.',
          }),
          { status: 401, headers: { 'Content-Type': 'application/problem+json' } }
        )
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            status: 401,
            title: 'Token inválido',
            detail: 'El token de refresco es inválido, ha expirado o ha sido revocado.',
          }),
          { status: 401, headers: { 'Content-Type': 'application/problem+json' } }
        )
      )
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/admin']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('Acceso Institucional')).toBeInTheDocument()
    })

    // El token de acceso seguía vigente: el 401 no demuestra vencimiento, así que no se afirma que la sesión expiró.
    expect(screen.getByText('Sesión no validada')).toBeInTheDocument()
    expect(screen.getByText('No se pudo validar su sesión. Inicie sesión nuevamente.')).toBeInTheDocument()
    expect(screen.queryByText(/Sesión expirada|Su sesión ha expirado/i)).not.toBeInTheDocument()
    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()
  })

  it('ante HTTP 503 en /auth/refresh detiene reintentos sin bucle, preserva refreshToken y no muestra falso Sesión Expirada', async () => {
    const expiredJwt = makeStructuredJwt({ expOffsetSec: -15 })
    const validRefresh = '19'.repeat(32)

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, expiredJwt)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, validRefresh)

    const unauthorizedSpy = vi.fn()
    const unsub = apiClient.onUnauthorized(unauthorizedSpy)

    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          type: 'https://pj.ayacucho.gob.pe/errors/service-unavailable',
          title: 'Servicio no disponible',
          status: 503,
          detail: 'El servicio de autenticación no se encuentra disponible temporalmente.',
        }),
        { status: 503, headers: { 'Content-Type': 'application/problem+json' } }
      )
    )
    globalThis.fetch = fetchMock as typeof fetch

    try {
      await expect(reportsService.getAnomalyMetrics()).rejects.toMatchObject({
        status: 503,
      })

      expect(fetchMock).toHaveBeenCalledTimes(1)
      expect(unauthorizedSpy).not.toHaveBeenCalled()
      expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe(validRefresh)

      // Recarga completa bajo 503 tampoco entra en bucle ni muestra "Sesión Expirada"
      fetchMock.mockClear()
      render(
        <MemoryRouter initialEntries={['/judicial']}>
          <AuthProvider>
            <AppRoutes />
          </AuthProvider>
        </MemoryRouter>
      )

      await waitFor(() => {
        expect(screen.getByText('Acceso Institucional')).toBeInTheDocument()
      })
      expect(fetchMock).toHaveBeenCalledTimes(1)
      expect(screen.getByText('El sistema no está disponible en este momento. Inténtelo más tarde.')).toBeInTheDocument()
      expect(screen.queryByText(/Sesión Expirada/i)).not.toBeInTheDocument()
      expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe(validRefresh)
    } finally {
      unsub()
    }
  })

  it('solicitudes concurrentes con JWT expirado o 401 comparten una única petición POST /api/v1/auth/refresh', async () => {
    const expiredJwt = makeStructuredJwt({ expOffsetSec: -45 })
    const rotatedJwt = makeStructuredJwt({ expOffsetSec: 900, jti: 'jti-shared-1' })
    const refresh1 = '28'.repeat(32)
    const refresh2 = '37'.repeat(32)

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, expiredJwt)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, refresh1)

    const refreshGate = deferred<Response>()
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/api/v1/auth/refresh')) {
        return refreshGate.promise
      }
      if (url.includes('/reports/expedientes/5/resumen')) {
        return new Response(JSON.stringify({ expedienteId: 5, numeroExpediente: '00005-2026-0-0501-JR-CI-01' }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/reports/expedientes/5/timeline')) {
        return new Response(JSON.stringify({ expedienteId: 5, versiones: [] }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    const p1 = reportsService.getResumen(5)
    const p2 = reportsService.getTimeline(5)
    const p3 = authService.refreshSession()

    // Solo debe haberse disparado UNA solicitud /auth/refresh
    await waitFor(() => {
      const refreshCalls = fetchMock.mock.calls.filter((c) => String(c[0]).includes('/api/v1/auth/refresh'))
      expect(refreshCalls).toHaveLength(1)
    })

    refreshGate.resolve(
      new Response(
        JSON.stringify({
          accessToken: rotatedJwt,
          refreshToken: refresh2,
          tokenType: 'Bearer',
          expiresIn: 900,
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      )
    )

    const [resumen, timeline, refreshed] = await Promise.all([p1, p2, p3])
    expect(resumen.expedienteId).toBe(5)
    expect(timeline.expedienteId).toBe(5)
    expect(refreshed.accessToken).toBe(rotatedJwt)

    const totalRefreshCalls = fetchMock.mock.calls.filter((c) => String(c[0]).includes('/api/v1/auth/refresh'))
    expect(totalRefreshCalls).toHaveLength(1)
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe(refresh2)
  })

  it('logout manual limpia tokens, evita falso Sesión Expirada e impide que refresh en vuelo resucite la sesión', async () => {
    const activeJwt = makeStructuredJwt({ expOffsetSec: 600 })
    const lateJwt = makeStructuredJwt({ expOffsetSec: 900, jti: 'jti-late' })
    const refresh1 = '46'.repeat(32)
    const refreshLate = '55'.repeat(32)

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, activeJwt)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, refresh1)

    const refreshGate = deferred<Response>()
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/api/v1/auth/refresh')) {
        return refreshGate.promise
      }
      if (url.includes('/api/v1/auth/logout')) {
        return new Response(null, { status: 204 })
      }
      return new Response('{}', { status: 200 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    const LogoutHarness = () => {
      const { user, logout } = useAuth()
      return (
        <div>
          <span data-testid="auth-user">{user ? user.username : 'ANON'}</span>
          <button type="button" onClick={logout}>
            Cerrar
          </button>
        </div>
      )
    }

    render(
      <MemoryRouter initialEntries={['/']}>
        <AuthProvider>
          <LogoutHarness />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByTestId('auth-user')).toHaveTextContent('operador.test')

    // Iniciar renovación manual o en segundo plano y luego ejecutar logout antes que responda
    const refreshPromise = authService.refreshSession().catch((err) => err)

    fireEvent.click(screen.getByRole('button', { name: 'Cerrar' }))
    expect(screen.getByTestId('auth-user')).toHaveTextContent('ANON')
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()

    refreshGate.resolve(
      new Response(
        JSON.stringify({
          accessToken: lateJwt,
          refreshToken: refreshLate,
          tokenType: 'Bearer',
          expiresIn: 900,
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      )
    )

    const outcome = await refreshPromise
    expect(outcome).toBeInstanceOf(ApiError)
    // Sesión NO debe resucitar
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(screen.getByTestId('auth-user')).toHaveTextContent('ANON')
  })

  it('rechazo persistente de API tras renovación exitosa se detiene tras 1 reintento sin ciclos ni fugas en consola', async () => {
    const jwt1 = makeStructuredJwt({ expOffsetSec: 600, jti: 'jti-orig' })
    const jwt2 = makeStructuredJwt({ expOffsetSec: 900, jti: 'jti-rotated' })
    const refresh1 = '64'.repeat(32)
    const refresh2 = '73'.repeat(32)

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt1)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, refresh1)

    const consoleLogSpy = vi.spyOn(console, 'log')
    const consoleWarnSpy = vi.spyOn(console, 'warn')
    const consoleErrorSpy = vi.spyOn(console, 'error')

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ status: 401, detail: 'Expirado en servidor' }), {
          status: 401,
          headers: { 'Content-Type': 'application/problem+json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            accessToken: jwt2,
            refreshToken: refresh2,
            tokenType: 'Bearer',
            expiresIn: 900,
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ status: 401, detail: 'Sigue sin autorización' }), {
          status: 401,
          headers: { 'Content-Type': 'application/problem+json' },
        })
      )
    globalThis.fetch = fetchMock as typeof fetch

    let capturedError: unknown
    try {
      await reportsService.getAnomalyMetrics()
    } catch (err) {
      capturedError = err
    }

    expect(capturedError).toBeInstanceOf(ApiError)
    expect((capturedError as ApiError).status).toBe(401)
    // Exactamente 3 llamadas: GET original + 1 POST /auth/refresh + 1 reintento GET (cero ciclos infinitos)
    expect(fetchMock).toHaveBeenCalledTimes(3)
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()

    const errorMsg = (capturedError as ApiError).message
    for (const secret of [jwt1, jwt2, refresh1, refresh2]) {
      expect(errorMsg).not.toContain(secret)
    }
    expect(consoleLogSpy).not.toHaveBeenCalled()
    expect(consoleWarnSpy).not.toHaveBeenCalled()
    expect(consoleErrorSpy).not.toHaveBeenCalled()
  })

  it('dos peticiones concurrentes que reciben HTTP 401 comparten una sola rotación de refresh token', async () => {
    const jwt1 = makeStructuredJwt({ expOffsetSec: 600, jti: 'jti-conc-1' })
    const jwt2 = makeStructuredJwt({ expOffsetSec: 900, jti: 'jti-conc-2' })
    const refresh1 = '82'.repeat(32)
    const refresh2 = '91'.repeat(32)

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, jwt1)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, refresh1)

    const refreshGate = deferred<Response>()
    let resumenAttempts = 0
    let timelineAttempts = 0

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/api/v1/auth/refresh')) {
        return refreshGate.promise
      }
      const authHeader = new Headers(init?.headers).get('Authorization')
      if (url.includes('/reports/expedientes/8/resumen')) {
        resumenAttempts++
        if (authHeader === `Bearer ${jwt1}`) {
          return new Response(JSON.stringify({ status: 401 }), {
            status: 401,
            headers: { 'Content-Type': 'application/problem+json' },
          })
        }
        return new Response(JSON.stringify({ expedienteId: 8, numeroExpediente: '00008-2026-0-0501-JR-CI-01' }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/reports/expedientes/8/timeline')) {
        timelineAttempts++
        if (authHeader === `Bearer ${jwt1}`) {
          return new Response(JSON.stringify({ status: 401 }), {
            status: 401,
            headers: { 'Content-Type': 'application/problem+json' },
          })
        }
        return new Response(JSON.stringify({ expedienteId: 8, versiones: [] }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    const pResumen = reportsService.getResumen(8)
    const pTimeline = reportsService.getTimeline(8)

    await waitFor(() => {
      const refreshCalls = fetchMock.mock.calls.filter((c) => String(c[0]).includes('/api/v1/auth/refresh'))
      expect(refreshCalls).toHaveLength(1)
    })

    refreshGate.resolve(
      new Response(
        JSON.stringify({
          accessToken: jwt2,
          refreshToken: refresh2,
          tokenType: 'Bearer',
          expiresIn: 900,
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      )
    )

    const [r, t] = await Promise.all([pResumen, pTimeline])
    expect(r.expedienteId).toBe(8)
    expect(t.expedienteId).toBe(8)
    expect(resumenAttempts).toBe(2)
    expect(timelineAttempts).toBe(2)
    const totalRefreshCalls = fetchMock.mock.calls.filter((c) => String(c[0]).includes('/api/v1/auth/refresh'))
    expect(totalRefreshCalls).toHaveLength(1)
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe(refresh2)
  })
})
