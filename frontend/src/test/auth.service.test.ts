import { describe, it, expect, beforeEach } from 'vitest'
import { authService } from '../services/auth.service'

describe('AuthService', () => {
  beforeEach(() => {
    sessionStorage.clear()
  })

  // Helper para generar token JWT sintético válido
  const createMockToken = (payload: object) => {
    const header = btoa(JSON.stringify({ alg: 'RS256', typ: 'JWT' }))
    const body = btoa(JSON.stringify(payload))
    return `${header}.${body}.mock-signature`
  }

  it('debe decodificar correctamente los claims canónicos del JWT', () => {
    const mockPayload = {
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.judicial',
      correo: 'operador.judicial@pj.ayacucho.gob.pe',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    }

    const token = createMockToken(mockPayload)
    const user = authService.decodeToken(token)

    expect(user).not.toBeNull()
    expect(user?.id).toBe('11111111-1111-4111-8111-111111111111')
    expect(user?.username).toBe('operador.judicial')
    expect(user?.correo).toBe('operador.judicial@pj.ayacucho.gob.pe')
    expect(user?.roles).toContain('PERSONAL_JUDICIAL')
    expect(user?.authorities).toContain('REPORTE_CONSULTAR')
  })

  it('debe validar roles mediante hasRole considerando prefijo ROLE_', () => {
    const user = {
      id: '22222222-2222-4222-8222-222222222222',
      username: 'admin.general',
      correo: 'admin.general@pj.ayacucho.gob.pe',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR'],
    }

    expect(authService.hasRole(user, 'ADMINISTRADOR')).toBe(true)
    expect(authService.hasRole(user, 'PERSONAL_JUDICIAL')).toBe(false)
  })

  it('debe validar permisos específicos mediante hasAuthority', () => {
    const user = {
      id: '11111111-1111-4111-8111-111111111111',
      username: 'operador.judicial',
      correo: 'operador.judicial@pj.ayacucho.gob.pe',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'REPORTE_CONSULTAR'],
    }

    expect(authService.hasAuthority(user, 'REPORTE_CONSULTAR')).toBe(true)
    expect(authService.hasAuthority(user, 'USUARIO_CREAR')).toBe(false)
  })

  it('debe rechazar tokens expirados y limpiar la sesión', () => {
    const expiredPayload = {
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.judicial',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) - 60, // Expirado hace 60s
    }

    const token = createMockToken(expiredPayload)
    sessionStorage.setItem('pj_auth_token', token)

    const user = authService.getCurrentUser()
    expect(user).toBeNull()
    expect(sessionStorage.getItem('pj_auth_token')).toBeNull()
  })

  it('debe limpiar tokens en logout', () => {
    sessionStorage.setItem('pj_auth_token', 'token-test')
    sessionStorage.setItem('pj_refresh_token', 'refresh-test')

    authService.logout()

    expect(sessionStorage.getItem('pj_auth_token')).toBeNull()
    expect(sessionStorage.getItem('pj_refresh_token')).toBeNull()
  })
})
