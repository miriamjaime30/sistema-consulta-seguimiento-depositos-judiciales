/**
 * TASK-112-FIX: aislamiento de sesión en api.client.ts.
 *
 * Una petición o renovación iniciada en la sesión A nunca debe ejecutarse con las credenciales de una
 * sesión B posterior ni invalidarla. Pruebas deterministas: cada fetch devuelve una promesa diferida que
 * la prueba resuelve explícitamente (sin temporizadores ni esperas arbitrarias).
 */
import { describe, it, expect, vi, beforeEach, afterEach, type Mock } from 'vitest'
import { render, screen, act } from '@testing-library/react'
import {
  apiClient,
  AUTH_TOKEN_STORAGE_KEY,
  REFRESH_TOKEN_STORAGE_KEY,
  type UnauthorizedReason,
} from '../services/api.client'
import { authService } from '../services/auth.service'
import { AuthProvider, useAuth } from '../context/AuthContext'
import { ApiError } from '../types/api.types'

const b64u = (o: object) =>
  btoa(String.fromCharCode(...new TextEncoder().encode(JSON.stringify(o))))
    .replace(/=/g, '')
    .replace(/\+/g, '-')
    .replace(/\//g, '_')

const makeJwt = (sub: string, expOffsetSec: number, jti: string) => {
  const now = Math.floor(Date.now() / 1000)
  return `${b64u({ alg: 'RS256', typ: 'JWT' })}.${b64u({ sub, username: sub, roles: [], authorities: [], exp: now + expOffsetSec, jti })}.mock-sig`
}

type Deferred<T> = { promise: Promise<T>; resolve: (v: T) => void; reject: (e: unknown) => void }
const deferred = <T,>(): Deferred<T> => {
  let resolve!: (v: T) => void
  let reject!: (e: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const problem = (status: number) =>
  new Response(JSON.stringify({ status, type: 'https://pj.ayacucho.gob.pe/errors/unauthorized' }), {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  })
const ok = (body: unknown) =>
  new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })
const tokenResponse = (accessToken: string, refreshToken: string) =>
  ok({ accessToken, refreshToken, tokenType: 'Bearer', expiresIn: 900 })

type Call = { url: string; auth: string | null; body: string | undefined; res: Deferred<Response> }
type Outcome<T> = { ok: true; value: T } | { ok: false; error: unknown }

let calls: Call[] = []
let callWaiters: Array<{ index: number; d: Deferred<Call> }> = []

/** Promesa que se cumple cuando se produce la llamada a fetch número `index` (base 0). */
const callAt = (index: number): Promise<Call> => {
  if (calls[index]) return Promise.resolve(calls[index])
  const d = deferred<Call>()
  callWaiters.push({ index, d })
  return d.promise
}

/** La llamada `index`, o 'settled' si la operación termina antes de producirla (prueba de que no hubo llamada). */
const callOrSettled = (index: number, outcome: Promise<unknown>): Promise<Call | 'settled'> =>
  Promise.race([callAt(index), outcome.then(() => 'settled' as const)])

const outcomeOf = <T,>(p: Promise<T>): Promise<Outcome<T>> =>
  p.then(
    (value) => ({ ok: true as const, value }),
    (error) => ({ ok: false as const, error })
  )

const SUB_A = 'usuario-a'
const SUB_B = 'usuario-b'
const REFRESH_A = 'refresh-a'
const REFRESH_A2 = 'refresh-a2'
const REFRESH_B = 'refresh-b'
const REFRESH_B2 = 'refresh-b2'
let jwtA: string
let jwtA2: string
let jwtB: string
let jwtB2: string

let unauthorized: Mock<(reason: UnauthorizedReason) => void>
let tokenRefreshed: Mock<() => void>
let unsubscribers: Array<() => void> = []
const originalFetch = globalThis.fetch

const loginA = () => apiClient.storeTokens(jwtA, REFRESH_A)
// Misma operación que AuthService.login() tras una respuesta correcta de /auth/login.
const loginB = () => apiClient.storeTokens(jwtB, REFRESH_B)
const storedTokens = () => ({
  access: sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY),
  refresh: sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY),
})
const bearerCallsWith = (token: string) => calls.filter((c) => c.auth === `Bearer ${token}`)
const refreshCallsMade = () => calls.filter((c) => c.url.includes('/auth/refresh'))

/**
 * Inicio de sesión real a través de AuthService.login: responde la llamada a /auth/login con el cuerpo dado.
 * Si `refreshToken` es undefined, la respuesta no incluye ese campo.
 */
const loginViaService = async (accessToken: string, refreshToken?: string) => {
  const index = calls.length
  const pending = authService.login({ username: 'usuario-sintetico', password: 'clave-sintetica' })
  const loginCall = await callAt(index)
  expect(loginCall.url).toContain('/auth/login')
  expect(loginCall.auth).toBeNull()
  loginCall.res.resolve(ok({ accessToken, refreshToken, tokenType: 'Bearer', expiresIn: 900 }))
  await pending
}

const expectSessionBIntact = () => {
  expect(storedTokens()).toEqual({ access: jwtB, refresh: REFRESH_B })
  expect(unauthorized).not.toHaveBeenCalled()
}

const expectSessionChangedError = (outcome: Outcome<unknown>) => {
  expect(outcome.ok).toBe(false)
  const error = (outcome as { error: unknown }).error
  expect(error).toBeInstanceOf(ApiError)
  expect((error as ApiError).status).toBe(401)
}

describe('TASK-112-FIX: aislamiento de sesión en el cliente HTTP', () => {
  beforeEach(() => {
    sessionStorage.clear()
    calls = []
    callWaiters = []
    jwtA = makeJwt(SUB_A, 600, 'a1')
    jwtA2 = makeJwt(SUB_A, 900, 'a2')
    jwtB = makeJwt(SUB_B, 600, 'b1')
    jwtB2 = makeJwt(SUB_B, 900, 'b2')

    globalThis.fetch = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
      const res = deferred<Response>()
      const signal = init?.signal
      if (signal) {
        if (signal.aborted) res.reject(new DOMException('aborted', 'AbortError'))
        signal.addEventListener('abort', () => res.reject(new DOMException('aborted', 'AbortError')))
      }
      const call: Call = {
        url: String(input),
        auth: new Headers(init?.headers).get('Authorization'),
        body: typeof init?.body === 'string' ? init.body : undefined,
        res,
      }
      calls.push(call)
      callWaiters.filter((w) => w.index === calls.length - 1).forEach((w) => w.d.resolve(call))
      return res.promise
    }) as typeof fetch

    unauthorized = vi.fn<(reason: UnauthorizedReason) => void>()
    tokenRefreshed = vi.fn<() => void>()
    unsubscribers = [apiClient.onUnauthorized(unauthorized), apiClient.onTokenRefreshed(tokenRefreshed)]
  })

  afterEach(() => {
    unsubscribers.forEach((unsubscribe) => unsubscribe())
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  describe('P1-1: una petición de A nunca se ejecuta con la identidad de B', () => {
    it('S1a: el 401 tardío de A tras el inicio de sesión de B no se reenvía con el token de B', async () => {
      loginA()
      const request = outcomeOf(apiClient.post('/judicial/depositos', { monto: 100 }))
      const first = await callAt(0)
      expect(first.auth).toBe(`Bearer ${jwtA}`)

      loginB()
      first.res.resolve(problem(401))

      const next = await callOrSettled(1, request)
      if (next !== 'settled') next.res.resolve(ok({}))
      expect(next).toBe('settled')
      expectSessionChangedError(await request)
      expect(bearerCallsWith(jwtB)).toHaveLength(0)
      expect(calls).toHaveLength(1)
      expectSessionBIntact()
    })

    it('S1b: con el acceso de B vencido, el 401 de A no consume el token de renovación de B', async () => {
      loginA()
      const request = outcomeOf(apiClient.get('/judicial/depositos/1'))
      const first = await callAt(0)

      const expiredJwtB = makeJwt(SUB_B, -10, 'b-vencido')
      apiClient.storeTokens(expiredJwtB, REFRESH_B)
      first.res.resolve(problem(401))

      const next = await callOrSettled(1, request)
      if (next !== 'settled') {
        next.res.resolve(next.url.includes('/auth/refresh') ? tokenResponse(jwtB2, REFRESH_B2) : ok({}))
        const retry = await callOrSettled(2, request)
        if (retry !== 'settled') retry.res.resolve(ok({}))
      }
      expect(next).toBe('settled')
      expectSessionChangedError(await request)
      expect(calls.filter((c) => c.url.includes('/auth/refresh'))).toHaveLength(0)
      expect(storedTokens()).toEqual({ access: expiredJwtB, refresh: REFRESH_B })
      expect(unauthorized).not.toHaveBeenCalled()
    })

    it('S9a: A → logout → login de B; la petición y la renovación pendientes de A no afectan a B', async () => {
      loginA()
      const requestA = outcomeOf(apiClient.get('/judicial/expedientes'))
      const refreshA = outcomeOf(apiClient.refreshSession())
      const resourceCall = await callAt(0)
      const refreshCall = await callAt(1)
      expect(refreshCall.url).toContain('/auth/refresh')

      authService.logout()
      const logoutCall = await callAt(2)
      expect(logoutCall.url).toContain('/auth/logout')
      logoutCall.res.resolve(new Response(null, { status: 204 }))
      loginB()

      refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))
      expect((await refreshA).ok).toBe(false)
      resourceCall.res.resolve(problem(401))

      const next = await callOrSettled(3, requestA)
      if (next !== 'settled') next.res.resolve(problem(401))
      expect(next).toBe('settled')
      expectSessionChangedError(await requestA)
      expect(bearerCallsWith(jwtB)).toHaveLength(0)
      expect(bearerCallsWith(jwtA2)).toHaveLength(0)
      expectSessionBIntact()
      expect(tokenRefreshed).not.toHaveBeenCalled()
    })

    it('S5: cambio de sesión durante la renovación de A: no se reintenta con credenciales de B ni de A', async () => {
      loginA()
      const request = outcomeOf(apiClient.get('/judicial/expedientes'))
      const first = await callAt(0)
      expect(first.auth).toBe(`Bearer ${jwtA}`)
      first.res.resolve(problem(401))
      const refreshCall = await callAt(1)
      expect(refreshCall.url).toContain('/auth/refresh')
      // La renovación pertenece a A: usa el token de renovación de A y no lleva credenciales de acceso.
      expect(refreshCall.body).toBe(JSON.stringify({ refreshToken: REFRESH_A }))
      expect(refreshCall.auth).toBeNull()

      loginB()
      refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))

      const next = await callOrSettled(2, request)
      if (next !== 'settled') next.res.resolve(ok({}))
      expect(next).toBe('settled')
      expect(calls).toHaveLength(2)
      expect(bearerCallsWith(jwtB)).toHaveLength(0)
      expect(bearerCallsWith(jwtA2)).toHaveLength(0)
      expect(refreshCallsMade()).toHaveLength(1)
      expectSessionChangedError(await request)
      expectSessionBIntact()
      expect(tokenRefreshed).not.toHaveBeenCalled()
    })

    // Ventana entre el fin de la renovación y la continuación de la petición: el orden de reacciones de
    // las promesas es determinista, así que un observador suscrito antes que la petición inicia la sesión B
    // justo después de la renovación correcta de A y antes de que la petición continúe.
    it('S11a: B inicia sesión justo tras la renovación previa al envío de A: la petición de A no se envía', async () => {
      apiClient.storeTokens(makeJwt(SUB_A, -10, 'a-vencido'), REFRESH_A)
      const observer = apiClient.refreshSession().then(() => loginB())
      const request = outcomeOf(apiClient.get('/judicial/expedientes'))
      const refreshCall = await callAt(0)
      expect(refreshCall.url).toContain('/auth/refresh')

      refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))
      await observer

      const next = await callOrSettled(1, request)
      if (next !== 'settled') next.res.resolve(ok({}))
      expect(next).toBe('settled')
      expectSessionChangedError(await request)
      expectSessionBIntact()
    })

    it('S11b: B inicia sesión justo tras la renovación provocada por el 401 de A: no hay reintento', async () => {
      loginA()
      const originalRefresh = apiClient.refreshSession.bind(apiClient)
      const requestJoinedRefresh = deferred<void>()
      let refreshCalls = 0
      // 1.ª llamada: el observador; 2.ª: la petición tras recibir el 401.
      const refreshSpy = vi.spyOn(apiClient, 'refreshSession').mockImplementation(() => {
        const flight = originalRefresh()
        refreshCalls += 1
        if (refreshCalls === 2) requestJoinedRefresh.resolve()
        return flight
      })

      try {
        const request = outcomeOf(apiClient.get('/judicial/expedientes'))
        const resourceCall = await callAt(0)
        const observer = apiClient.refreshSession().then(() => loginB())
        const refreshCall = await callAt(1)
        expect(refreshCall.url).toContain('/auth/refresh')

        resourceCall.res.resolve(problem(401))
        await requestJoinedRefresh.promise
        refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))
        await observer

        const next = await callOrSettled(2, request)
        if (next !== 'settled') next.res.resolve(ok({}))
        expect(next).toBe('settled')
        expectSessionChangedError(await request)
        expect(calls.filter((c) => c.url.includes('/auth/refresh'))).toHaveLength(1)
        expectSessionBIntact()
      } finally {
        refreshSpy.mockRestore()
      }
    })
  })

  describe('P1-2: un 401 antiguo nunca invalida una sesión nueva', () => {
    it('S1c: el 401 tardío de A no puede cerrar la sesión B, que sigue operativa después', async () => {
      loginA()
      const request = outcomeOf(apiClient.get('/judicial/recurso-de-a'))
      const first = await callAt(0)
      expect(first.auth).toBe(`Bearer ${jwtA}`)
      loginB()
      first.res.resolve(problem(401))

      const next = await callOrSettled(1, request)
      if (next !== 'settled') next.res.resolve(problem(401))
      expect(next).toBe('settled')
      expectSessionChangedError(await request)
      expect(calls).toHaveLength(1)
      expect(refreshCallsMade()).toHaveLength(0)
      expectSessionBIntact()
      expect(tokenRefreshed).not.toHaveBeenCalled()

      // B no quedó invalidada: su siguiente petición sale con su propio token y se completa.
      const requestB = outcomeOf(apiClient.get<{ propietario: string }>('/judicial/recurso-de-b'))
      const callB = await callAt(1)
      expect(callB.auth).toBe(`Bearer ${jwtB}`)
      callB.res.resolve(ok({ propietario: SUB_B }))
      expect(await requestB).toEqual({ ok: true, value: { propietario: SUB_B } })
      expectSessionBIntact()
    })

    it('S3b: el 401 del reintento de A (tras renovar A) llega después del inicio de sesión de B y no invalida B', async () => {
      loginA()
      const request = outcomeOf(apiClient.get('/judicial/expedientes'))
      ;(await callAt(0)).res.resolve(problem(401))
      const refreshCall = await callAt(1)
      expect(refreshCall.url).toContain('/auth/refresh')
      refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))
      const retry = await callAt(2)
      expect(retry.auth).toBe(`Bearer ${jwtA2}`)

      loginB()
      retry.res.resolve(problem(401))

      expectSessionChangedError(await request)
      expect(calls).toHaveLength(3)
      expectSessionBIntact()
    })

    it('S3c: el contexto de autenticación conserva al usuario B ante el 401 tardío de A', async () => {
      loginA()
      const request = outcomeOf(apiClient.get('/judicial/expedientes'))
      ;(await callAt(0)).res.resolve(problem(401))
      ;(await callAt(1)).res.resolve(tokenResponse(jwtA2, REFRESH_A2))
      const retry = await callAt(2)
      loginB()

      const CurrentUser = () => {
        const { user, sessionErrorNotice, sessionExpiredNotice } = useAuth()
        return (
          <div>
            <span data-testid="usuario">{user?.id ?? 'ANON'}</span>
            <span data-testid="aviso">{sessionErrorNotice ?? (sessionExpiredNotice ? 'expirada' : 'ninguno')}</span>
          </div>
        )
      }
      render(
        <AuthProvider>
          <CurrentUser />
        </AuthProvider>
      )
      expect(screen.getByTestId('usuario')).toHaveTextContent(SUB_B)

      await act(async () => {
        retry.res.resolve(problem(401))
        await request
      })

      expect(screen.getByTestId('usuario')).toHaveTextContent(SUB_B)
      expect(screen.getByTestId('aviso')).toHaveTextContent('ninguno')
      expectSessionBIntact()
    })

    it('S9b: un 401 tardío después del logout no genera una notificación de sesión inválida', async () => {
      loginA()
      const request = outcomeOf(apiClient.get('/judicial/expedientes'))
      const first = await callAt(0)
      apiClient.clearTokens()
      first.res.resolve(problem(401))

      expectSessionChangedError(await request)
      expect(unauthorized).not.toHaveBeenCalled()
      expect(calls).toHaveLength(1)
    })
  })

  describe('P2-1: la renovación compartida está vinculada a la sesión que la originó', () => {
    it('S5b: B renueva su propia sesión sin reutilizar la renovación pendiente de A', async () => {
      loginA()
      const refreshA = outcomeOf(apiClient.refreshSession())
      const refreshCallA = await callAt(0)

      apiClient.storeTokens(makeJwt(SUB_B, -10, 'b-vencido'), REFRESH_B)
      const requestB = outcomeOf(apiClient.get<{ propietario: string }>('/judicial/expedientes'))
      // B inicia su propia renovación mientras la de A sigue pendiente.
      const callsWhileRefreshAPending = calls.length

      // La renovación antigua de A termina primero y no debe afectar a la de B.
      refreshCallA.res.resolve(tokenResponse(jwtA2, REFRESH_A2))
      expect((await refreshA).ok).toBe(false)

      const refreshCallB = await callOrSettled(1, requestB)
      let resourceCall: Call | 'settled' = 'settled'
      if (refreshCallB !== 'settled') {
        refreshCallB.res.resolve(tokenResponse(jwtB2, REFRESH_B2))
        resourceCall = await callOrSettled(2, requestB)
        if (resourceCall !== 'settled') resourceCall.res.resolve(ok({ propietario: SUB_B }))
      }

      const outcome = await requestB
      expect(callsWhileRefreshAPending).toBe(2)
      expect(refreshCallB).not.toBe('settled')
      expect((refreshCallB as Call).url).toContain('/auth/refresh')
      expect((refreshCallB as Call).body).toBe(JSON.stringify({ refreshToken: REFRESH_B }))
      expect((resourceCall as Call).auth).toBe(`Bearer ${jwtB2}`)
      expect(outcome).toEqual({ ok: true, value: { propietario: SUB_B } })
      expect(storedTokens()).toEqual({ access: jwtB2, refresh: REFRESH_B2 })
      expect(unauthorized).not.toHaveBeenCalled()
    })

    it('S5c: la renovación antigua de A no libera la referencia de la renovación de B (single-flight de B intacto)', async () => {
      loginA()
      const refreshA = outcomeOf(apiClient.refreshSession())
      const refreshCallA = await callAt(0)

      apiClient.storeTokens(makeJwt(SUB_B, -10, 'b-vencido'), REFRESH_B)
      const firstB = outcomeOf(apiClient.refreshSession())
      const callsAfterFirstB = calls.length

      // Termina la renovación antigua de A: su limpieza no debe liberar la renovación en curso de B.
      refreshCallA.res.resolve(problem(401))
      await refreshA
      expect(unauthorized).not.toHaveBeenCalled()

      const secondB = outcomeOf(apiClient.refreshSession())
      const callsAfterSecondB = calls.length
      calls.slice(1).forEach((c) => c.res.resolve(tokenResponse(jwtB2, REFRESH_B2)))

      const [first, second] = [await firstB, await secondB]
      expect(callsAfterFirstB).toBe(2)
      expect(callsAfterSecondB).toBe(2)
      expect(first.ok).toBe(true)
      expect(second.ok).toBe(true)
      expect(first).toEqual(second)
      expect(calls.filter((c) => c.url.includes('/auth/refresh'))).toHaveLength(2)
      expect(storedTokens()).toEqual({ access: jwtB2, refresh: REFRESH_B2 })
    })

    it('S4: varios 401 simultáneos de una misma sesión comparten una única renovación', async () => {
      loginA()
      const first = outcomeOf(apiClient.get('/judicial/a'))
      const second = outcomeOf(apiClient.get('/judicial/b'))
      const callA = await callAt(0)
      const callB = await callAt(1)
      callA.res.resolve(problem(401))
      callB.res.resolve(problem(401))

      const refreshCall = await callAt(2)
      expect(refreshCall.url).toContain('/auth/refresh')
      refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))

      const retryA = await callAt(3)
      const retryB = await callAt(4)
      expect([retryA.auth, retryB.auth]).toEqual([`Bearer ${jwtA2}`, `Bearer ${jwtA2}`])
      retryA.res.resolve(ok({}))
      retryB.res.resolve(ok({}))

      expect((await first).ok).toBe(true)
      expect((await second).ok).toBe(true)
      expect(calls.filter((c) => c.url.includes('/auth/refresh'))).toHaveLength(1)
      expect(storedTokens()).toEqual({ access: jwtA2, refresh: REFRESH_A2 })
      expect(unauthorized).not.toHaveBeenCalled()
    })
  })

  describe('TASK-112-FIX-TESTS: escenarios residuales de la revisión independiente', () => {
    it('K2b: la renovación antigua de A responde 200 sin accessToken tras el login de B: B se conserva', async () => {
      loginA()
      const refresh = outcomeOf(apiClient.refreshSession())
      const refreshCall = await callAt(0)
      expect(refreshCall.body).toBe(JSON.stringify({ refreshToken: REFRESH_A }))
      loginB()
      refreshCall.res.resolve(ok({ tokenType: 'Bearer', expiresIn: 900 }))

      const outcome = await refresh
      expect(outcome.ok).toBe(false)
      expect(((outcome as { error: unknown }).error as ApiError).status).toBe(401)
      expect(calls).toHaveLength(1)
      expectSessionBIntact()
      expect(tokenRefreshed).not.toHaveBeenCalled()
    })

    it('K2b (control): en la misma sesión, un 200 sin accessToken sí invalida esa sesión una vez', async () => {
      loginA()
      const refresh = outcomeOf(apiClient.refreshSession())
      ;(await callAt(0)).res.resolve(ok({ tokenType: 'Bearer', expiresIn: 900 }))

      expect((await refresh).ok).toBe(false)
      expect(storedTokens()).toEqual({ access: null, refresh: null })
      expect(unauthorized).toHaveBeenCalledTimes(1)
      expect(unauthorized).toHaveBeenCalledWith('sesion-no-validada')
    })

    it('K6a: B inicia sesión sin refreshToken: no hereda el de A y nunca renueva con él', async () => {
      await loginViaService(jwtA, REFRESH_A)
      expect(storedTokens()).toEqual({ access: jwtA, refresh: REFRESH_A })
      await loginViaService(jwtB)
      expect(storedTokens()).toEqual({ access: jwtB, refresh: null })

      // Siguiente renovación: B no tiene credencial de renovación propia; no se llama al servidor.
      const refresh = outcomeOf(apiClient.refreshSession())
      const refreshCall = await callOrSettled(2, refresh)
      if (refreshCall !== 'settled') refreshCall.res.resolve(problem(401))
      expect(refreshCall).toBe('settled')
      const refreshOutcome = await refresh
      expect(refreshOutcome.ok).toBe(false)
      expect(((refreshOutcome as { error: unknown }).error as ApiError).status).toBe(401)

      // Un 401 de B ya no puede renovarse: se invalida la propia sesión B, sin enviar el token de A.
      const requestB = outcomeOf(apiClient.get('/judicial/expedientes'))
      const callB = await callAt(2)
      expect(callB.auth).toBe(`Bearer ${jwtB}`)
      callB.res.resolve(problem(401))
      const next = await callOrSettled(3, requestB)
      if (next !== 'settled') next.res.resolve(problem(401))
      expect(next).toBe('settled')
      expect((await requestB).ok).toBe(false)
      expect(refreshCallsMade()).toHaveLength(0)
      expect(calls.some((c) => c.body?.includes(REFRESH_A))).toBe(false)
      expect(unauthorized).toHaveBeenCalledTimes(1)
      expect(unauthorized).toHaveBeenCalledWith('sesion-no-validada')
    })

    it('K6b: la renovación antigua correcta de A tras el login de B sin refreshToken no sobrescribe B', async () => {
      await loginViaService(jwtA, REFRESH_A)
      const refreshA = outcomeOf(apiClient.refreshSession())
      const refreshCall = await callAt(1)
      expect(refreshCall.body).toBe(JSON.stringify({ refreshToken: REFRESH_A }))

      await loginViaService(jwtB)
      refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))

      expect((await refreshA).ok).toBe(false)
      expect(storedTokens()).toEqual({ access: jwtB, refresh: null })
      expect(tokenRefreshed).not.toHaveBeenCalled()
      expect(unauthorized).not.toHaveBeenCalled()
    })

    /**
     * HeadersInit reentrante, solo como escenario controlado de defensa frente a reentrancia (la aplicación no
     * pasa cabeceras con getters): cuando se construyen las cabeceras con A ya renovada (A2), inicia la sesión B.
     * Así el cambio de sesión ocurre después de la comprobación de época y antes de la llamada de reintento.
     */
    const reentrantHeadersThatLogInB = () => {
      const state = { reentered: false }
      const headers = {
        get 'X-Trazabilidad'() {
          if (!state.reentered && sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY) === jwtA2) {
            state.reentered = true
            loginB()
          }
          return 'traza-reentrante'
        },
      }
      return { headers, state }
    }

    it('K5a: reentrada durante el reintento tras renovar: el 401 del reintento de A no invalida B', async () => {
      loginA()
      const { headers, state } = reentrantHeadersThatLogInB()
      const request = outcomeOf(apiClient.get('/judicial/expedientes', headers))
      const first = await callAt(0)
      expect(first.auth).toBe(`Bearer ${jwtA}`)
      first.res.resolve(problem(401))
      ;(await callAt(1)).res.resolve(tokenResponse(jwtA2, REFRESH_A2))

      const retry = await callOrSettled(2, request)
      expect(state.reentered).toBe(true)
      expect(retry).not.toBe('settled')
      // El reintento ya estaba construido con las credenciales de A; nunca con las de B.
      expect((retry as Call).auth).toBe(`Bearer ${jwtA2}`)
      ;(retry as Call).res.resolve(problem(401))

      expectSessionChangedError(await request)
      expect(calls).toHaveLength(3)
      expect(bearerCallsWith(jwtB)).toHaveLength(0)
      expectSessionBIntact()
    })

    it('K5b: reentrada durante el reintento por latestToken: el 401 del reintento de A no invalida B', async () => {
      loginA()
      const { headers, state } = reentrantHeadersThatLogInB()
      const first = outcomeOf(apiClient.get('/judicial/a'))
      const second = outcomeOf(apiClient.get('/judicial/b', headers))
      const callFirst = await callAt(0)
      const callSecond = await callAt(1)

      // La primera petición renueva A (A2) dentro de la misma sesión.
      callFirst.res.resolve(problem(401))
      ;(await callAt(2)).res.resolve(tokenResponse(jwtA2, REFRESH_A2))
      const retryFirst = await callAt(3)
      retryFirst.res.resolve(ok({}))
      expect((await first).ok).toBe(true)

      // La segunda recibe su 401 con A2 ya vigente: reintento por latestToken, con reentrada hacia B.
      callSecond.res.resolve(problem(401))
      const retrySecond = await callOrSettled(4, second)
      expect(state.reentered).toBe(true)
      expect(retrySecond).not.toBe('settled')
      expect((retrySecond as Call).auth).toBe(`Bearer ${jwtA2}`)
      ;(retrySecond as Call).res.resolve(problem(401))

      expectSessionChangedError(await second)
      expect(refreshCallsMade()).toHaveLength(1)
      expect(bearerCallsWith(jwtB)).toHaveLength(0)
      expectSessionBIntact()
    })

    it('latestToken: el reintento de A usa A2 (misma sesión), nunca B, y su 401 tras el login de B no invalida B', async () => {
      loginA()
      const first = outcomeOf(apiClient.get('/judicial/a'))
      const second = outcomeOf(apiClient.get('/judicial/b'))
      const callFirst = await callAt(0)
      const callSecond = await callAt(1)
      expect([callFirst.auth, callSecond.auth]).toEqual([`Bearer ${jwtA}`, `Bearer ${jwtA}`])

      callFirst.res.resolve(problem(401))
      ;(await callAt(2)).res.resolve(tokenResponse(jwtA2, REFRESH_A2))
      ;(await callAt(3)).res.resolve(ok({}))
      expect((await first).ok).toBe(true)

      // 401 de la segunda con A2 ya almacenado: reintento por latestToken sin una segunda renovación.
      callSecond.res.resolve(problem(401))
      const retrySecond = await callAt(4)
      expect(retrySecond.auth).toBe(`Bearer ${jwtA2}`)
      expect(refreshCallsMade()).toHaveLength(1)

      loginB()
      retrySecond.res.resolve(problem(401))

      expectSessionChangedError(await second)
      expect(calls).toHaveLength(5)
      expect(bearerCallsWith(jwtB)).toHaveLength(0)
      expectSessionBIntact()
    })

    it('getBlob: el 401 tardío de una descarga de A tras el login de B no se reintenta como B ni invalida B', async () => {
      loginA()
      const download = outcomeOf(apiClient.getBlob('/mis-depositos/reporte-pdf'))
      const first = await callAt(0)
      expect(first.auth).toBe(`Bearer ${jwtA}`)
      loginB()
      first.res.resolve(problem(401))

      const next = await callOrSettled(1, download)
      if (next !== 'settled') {
        next.res.resolve(new Response(new Blob(['%PDF-B']), { status: 200, headers: { 'Content-Type': 'application/pdf' } }))
      }
      expect(next).toBe('settled')
      expectSessionChangedError(await download)
      expect(calls).toHaveLength(1)
      expect(refreshCallsMade()).toHaveLength(0)
      expectSessionBIntact()
    })

    it('getBlob: cancelación durante la renovación de A (misma sesión): AbortError, sin reintento ni cierre', async () => {
      loginA()
      const controller = new AbortController()
      const download = outcomeOf(apiClient.getBlob('/mis-depositos/reporte-pdf', undefined, controller.signal))
      ;(await callAt(0)).res.resolve(problem(401))
      const refreshCall = await callAt(1)
      controller.abort()
      refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))

      const retry = await callOrSettled(2, download)
      if (retry !== 'settled') {
        retry.res.resolve(new Response(new Blob(['%PDF-A']), { status: 200, headers: { 'Content-Type': 'application/pdf' } }))
      }
      expect(retry).toBe('settled')
      const outcome = await download
      expect(outcome.ok).toBe(false)
      expect(((outcome as { error: unknown }).error as Error).name).toBe('AbortError')
      expect(calls).toHaveLength(2)
      // La renovación de la propia sesión A es legítima y se conserva; la cancelación no cierra la sesión.
      expect(storedTokens()).toEqual({ access: jwtA2, refresh: REFRESH_A2 })
      expect(unauthorized).not.toHaveBeenCalled()
    })
  })

  describe('Renovaciones antiguas tras un cambio de sesión', () => {
    it('S2: una renovación correcta de A no sobrescribe los tokens de B ni emite tokenRefreshed', async () => {
      loginA()
      const refresh = outcomeOf(apiClient.refreshSession())
      const refreshCall = await callAt(0)
      loginB()
      refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))

      expect((await refresh).ok).toBe(false)
      expectSessionBIntact()
      expect(tokenRefreshed).not.toHaveBeenCalled()
    })

    it('S3a: una renovación rechazada de A no notifica ni limpia la sesión B', async () => {
      loginA()
      const refresh = outcomeOf(apiClient.refreshSession())
      const refreshCall = await callAt(0)
      loginB()
      refreshCall.res.resolve(problem(401))

      expect((await refresh).ok).toBe(false)
      expectSessionBIntact()
    })
  })

  describe('Comportamiento que se preserva', () => {
    it('S6: un 403 no renueva ni cierra la sesión', async () => {
      loginA()
      const request = outcomeOf(apiClient.get('/judicial/prohibido'))
      ;(await callAt(0)).res.resolve(problem(403))

      const outcome = await request
      expect(outcome.ok).toBe(false)
      expect(((outcome as { error: unknown }).error as ApiError).status).toBe(403)
      expect(calls).toHaveLength(1)
      expect(storedTokens()).toEqual({ access: jwtA, refresh: REFRESH_A })
      expect(unauthorized).not.toHaveBeenCalled()
    })

    it('S7a: un 401 de la sesión actual con renovación rechazada invalida la sesión una sola vez', async () => {
      loginA()
      const request = outcomeOf(apiClient.get('/judicial/expedientes'))
      ;(await callAt(0)).res.resolve(problem(401))
      ;(await callAt(1)).res.resolve(problem(401))

      expect((await request).ok).toBe(false)
      expect(storedTokens()).toEqual({ access: null, refresh: null })
      expect(unauthorized).toHaveBeenCalledTimes(1)
      expect(unauthorized).toHaveBeenCalledWith('sesion-no-validada')
      expect(calls).toHaveLength(2)
    })

    it('S7b: un 401 del reintento tras una renovación correcta de la sesión actual sigue invalidándola', async () => {
      loginA()
      const request = outcomeOf(apiClient.get('/judicial/expedientes'))
      ;(await callAt(0)).res.resolve(problem(401))
      ;(await callAt(1)).res.resolve(tokenResponse(jwtA2, REFRESH_A2))
      ;(await callAt(2)).res.resolve(problem(401))

      expect((await request).ok).toBe(false)
      expect(storedTokens()).toEqual({ access: null, refresh: null })
      expect(unauthorized).toHaveBeenCalledTimes(1)
      expect(unauthorized).toHaveBeenCalledWith('sesion-no-validada')
      expect(calls).toHaveLength(3)
    })

    it('S7c: acceso vencido sin token de renovación → sesion-expirada sin llamar al servidor', async () => {
      apiClient.storeTokens(makeJwt(SUB_A, -10, 'a-vencido'))
      const outcome = await outcomeOf(apiClient.get('/judicial/expedientes'))

      expect(outcome.ok).toBe(false)
      expect(calls).toHaveLength(0)
      expect(unauthorized).toHaveBeenCalledWith('sesion-expirada')
    })

    it('S8a: logout durante una renovación correcta: la sesión no se restaura', async () => {
      loginA()
      const refresh = outcomeOf(apiClient.refreshSession())
      const refreshCall = await callAt(0)
      authService.logout()
      refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))

      expect((await refresh).ok).toBe(false)
      expect(storedTokens()).toEqual({ access: null, refresh: null })
      expect(tokenRefreshed).not.toHaveBeenCalled()
    })

    it('S8b: logout durante una renovación rechazada: no hay notificación de sesión inválida', async () => {
      loginA()
      const refresh = outcomeOf(apiClient.refreshSession())
      const refreshCall = await callAt(0)
      authService.logout()
      refreshCall.res.resolve(problem(401))

      expect((await refresh).ok).toBe(false)
      expect(unauthorized).not.toHaveBeenCalled()
    })

    it('S10a: una petición de A cancelada tras el inicio de sesión de B propaga AbortError y no afecta a B', async () => {
      loginA()
      const controller = new AbortController()
      const request = outcomeOf(apiClient.get('/judicial/expedientes', undefined, controller.signal))
      await callAt(0)
      loginB()
      controller.abort()

      const outcome = await request
      expect(outcome.ok).toBe(false)
      expect(((outcome as { error: unknown }).error as Error).name).toBe('AbortError')
      expect(calls).toHaveLength(1)
      expectSessionBIntact()
    })

    it('S10b: cancelación durante la renovación de A y cambio a B: sin reintento y B intacta', async () => {
      loginA()
      const controller = new AbortController()
      const request = outcomeOf(apiClient.get('/judicial/expedientes', undefined, controller.signal))
      ;(await callAt(0)).res.resolve(problem(401))
      const refreshCall = await callAt(1)
      expect(refreshCall.body).toBe(JSON.stringify({ refreshToken: REFRESH_A }))
      controller.abort()
      loginB()
      refreshCall.res.resolve(tokenResponse(jwtA2, REFRESH_A2))

      // La renovación de A se descarta por el cambio de sesión (401), antes de llegar al reintento cancelado.
      expectSessionChangedError(await request)
      expect(calls).toHaveLength(2)
      expect(bearerCallsWith(jwtB)).toHaveLength(0)
      expect(bearerCallsWith(jwtA2)).toHaveLength(0)
      expectSessionBIntact()
      expect(tokenRefreshed).not.toHaveBeenCalled()
    })

    it('S10c: una señal ya cancelada lanza AbortError sin red ni cierre de sesión', async () => {
      loginA()
      const controller = new AbortController()
      controller.abort()
      const outcome = await outcomeOf(apiClient.get('/judicial/expedientes', undefined, controller.signal))

      expect(((outcome as { error: unknown }).error as Error).name).toBe('AbortError')
      expect(calls).toHaveLength(0)
      expect(storedTokens()).toEqual({ access: jwtA, refresh: REFRESH_A })
      expect(unauthorized).not.toHaveBeenCalled()
    })
  })
})
