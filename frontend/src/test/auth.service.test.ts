import { describe, it, expect, beforeEach, vi, afterEach } from 'vitest'
import { authService } from '../services/auth.service'
import { AUTH_TOKEN_STORAGE_KEY, REFRESH_TOKEN_STORAGE_KEY } from '../services/api.client'

describe('AuthService (Pruebas Unitarias)', () => {
  beforeEach(() => {
    sessionStorage.clear()
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  const createMockToken = (payload: object) => {
    const header = btoa(JSON.stringify({ alg: 'RS256', typ: 'JWT' }))
    const body = btoa(JSON.stringify(payload))
    return `${header}.${body}.mock-signature`
  }

  it('debe decodificar correctamente los claims canónicos del JWT sin exponer tokens en consola', () => {
    const consoleLogSpy = vi.spyOn(console, 'log')
    const consoleErrorSpy = vi.spyOn(console, 'error')
    const consoleWarnSpy = vi.spyOn(console, 'warn')

    const mockPayload = {
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      correo: 'operador.test@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    }

    const token = createMockToken(mockPayload)
    const user = authService.decodeToken(token)

    expect(user).not.toBeNull()
    expect(user?.id).toBe('11111111-1111-4111-8111-111111111111')
    expect(user?.username).toBe('operador.test')
    expect(user?.correo).toBe('operador.test@example.test')
    expect(user?.roles).toContain('PERSONAL_JUDICIAL')
    expect(user?.authorities).toContain('REPORTE_CONSULTAR')

    expect(consoleLogSpy).not.toHaveBeenCalled()
    expect(consoleErrorSpy).not.toHaveBeenCalled()
    expect(consoleWarnSpy).not.toHaveBeenCalled()
  })

  it('debe rechazar tokens sin claim sub o malformados', () => {
    const noSub = createMockToken({ username: 'sin.sub', exp: Math.floor(Date.now() / 1000) + 300 })
    expect(authService.decodeToken(noSub)).toBeNull()
    expect(authService.decodeToken('invalido')).toBeNull()
  })

  it('debe validar roles mediante hasRole considerando prefijo ROLE_', () => {
    const user = {
      id: '22222222-2222-4222-8222-222222222222',
      username: 'admin.test',
      correo: 'admin.test@example.test',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR'],
    }

    expect(authService.hasRole(user, 'ADMINISTRADOR')).toBe(true)
    expect(authService.hasRole(user, 'ROLE_ADMINISTRADOR')).toBe(true)
    expect(authService.hasRole(user, 'PERSONAL_JUDICIAL')).toBe(false)
  })

  it('debe validar permisos específicos mediante hasAuthority', () => {
    const user = {
      id: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      correo: 'operador.test@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'REPORTE_CONSULTAR'],
    }

    expect(authService.hasAuthority(user, 'REPORTE_CONSULTAR')).toBe(true)
    expect(authService.hasAuthority(user, ' reporte_consultar ')).toBe(true)
    expect(authService.hasAuthority(user, 'USUARIO_CREAR')).toBe(false)
    expect(authService.hasAnyAuthority(user, ['EXPEDIENTE_CONSULTAR', 'DEPOSITO_REGISTRAR'])).toBe(true)
    expect(authService.hasAnyAuthority(user, ['DEPOSITO_VALIDAR', 'USUARIO_CREAR'])).toBe(false)
    expect(authService.hasAnyAuthority(null, ['DEPOSITO_REGISTRAR'])).toBe(false)
  })

  it('debe rechazar tokens expirados o sin exp preservando el refresh token y limpiando solo el access token', () => {
    const expiredPayload = {
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) - 60,
    }

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, createMockToken(expiredPayload))
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'refresh-valid-hex-token')

    const user = authService.getCurrentUser()
    expect(user).toBeNull()
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe('refresh-valid-hex-token')
    expect(authService.hasRefreshToken()).toBe(true)

    // Token sin claim exp también debe rechazarse sin destruir un refreshToken vigente
    const noExpToken = createMockToken({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, noExpToken)
    expect(authService.getCurrentUser()).toBeNull()
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe('refresh-valid-hex-token')
  })

  it('debe limpiar tokens e invocar /api/v1/auth/logout cuando hay sesión vigente', () => {
    const validToken = createMockToken({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      exp: Math.floor(Date.now() / 1000) + 600,
    })
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 204 }))

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, validToken)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'refresh-hex-token-test')

    authService.logout()

    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBeNull()
    expect(fetchSpy).toHaveBeenCalledTimes(1)
    expect(fetchSpy.mock.calls[0][0]).toBe('/api/v1/auth/logout')
  })
})
