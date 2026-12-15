import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import {
  apiClient,
  AUTH_TOKEN_STORAGE_KEY,
  REFRESH_TOKEN_STORAGE_KEY,
} from '../services/api.client'
import { authService } from '../services/auth.service'
import { portalBeneficiarioService } from '../services/portalBeneficiario.service'
import { ApiError } from '../types/api.types'
import { isDepositoVerificado } from '../utils/portalBeneficiarioFormat'

const makeJwt = (payload: object) => {
  const encode = (obj: object) =>
    btoa(JSON.stringify(obj)).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
  return `${encode({ alg: 'RS256', typ: 'JWT' })}.${encode(payload)}.sig`
}

describe('Unit 1: PortalBeneficiarioService, AuthService recovery/change-password y ApiClient.getBlob', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  it('consume los 5 endpoints /mis-* sin enviar idBeneficiario, dni ni idUsuario', async () => {
    const token = makeJwt({
      sub: '99999999-9999-4999-8999-999999999999',
      username: 'benef.uno',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 600,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 0, first: true, last: true }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ idExpediente: 77, numeroExpediente: '00105-2026-0-0501-JR-FC-01' }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ content: [], page: 1, size: 50, totalElements: 0, totalPages: 0, first: false, last: true }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ idDeposito: 501, idExpediente: 77, numeroExpediente: '00105-2026', numeroDeposito: 'DEP-501', monto: 78.90, verificado: false }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify([{ idHistorial: 1, estadoAnterior: null, estadoNuevo: 'DISPONIBLE_COBRO', fechaCambio: '2026-11-26T10:00:00Z' }]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )

    globalThis.fetch = fetchMock as typeof fetch

    await portalBeneficiarioService.listarMisExpedientes({ page: -3, size: 10, sort: 'fechaAsociacion,desc' })
    await portalBeneficiarioService.obtenerMiExpediente(77)
    await portalBeneficiarioService.listarMisDepositos({
      page: 1,
      size: 200,
      idExpediente: 77,
      estado: 'DISPONIBLE_COBRO',
      sort: 'fechaEmision,desc',
    })
    await portalBeneficiarioService.obtenerMiDeposito(501)
    await portalBeneficiarioService.obtenerHistorialMiDeposito(501)

    const urls = fetchMock.mock.calls.map((c) => String(c[0]))
    expect(urls[0]).toBe('/api/v1/mis-expedientes?page=0&size=10&sort=fechaAsociacion%2Cdesc')
    expect(urls[1]).toBe('/api/v1/mis-expedientes/77')
    expect(urls[2]).toBe('/api/v1/mis-depositos?page=1&size=50&idExpediente=77&estado=DISPONIBLE_COBRO&sort=fechaEmision%2Cdesc')
    expect(urls[3]).toBe('/api/v1/mis-depositos/501')
    expect(urls[4]).toBe('/api/v1/mis-depositos/501/historial')

    for (const url of urls) {
      expect(url).not.toMatch(/idBeneficiario|dni|idUsuario/i)
    }
  })

  it('apiClient.getBlob() inyecta Bearer, renueva ante 401 una vez, parsea Content-Disposition y mapea ProblemDetails', async () => {
    const expiredJwt = makeJwt({
      sub: 'user-1',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 60,
    })
    const refreshedJwt = makeJwt({
      sub: 'user-1',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, expiredJwt)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'refresh-hex-1')

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ status: 401, detail: 'Expirado' }), {
          status: 401,
          headers: { 'Content-Type': 'application/problem+json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            accessToken: refreshedJwt,
            refreshToken: 'refresh-hex-2',
            tokenType: 'Bearer',
            expiresIn: 900,
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      )
      .mockResolvedValueOnce(
        new Response('%PDF-1.7 test', {
          status: 200,
          headers: {
            'Content-Type': 'application/pdf',
            'Content-Disposition': "attachment; filename*=UTF-8''constancia-501.pdf",
          },
        })
      )

    globalThis.fetch = fetchMock as typeof fetch

    const result = await apiClient.getBlob('/reports/constancias/501/pdf')
    expect(result.filename).toBe('constancia-501.pdf')
    expect(result.contentType).toBe('application/pdf')
    expect(result.blob.size).toBeGreaterThan(0)
    expect(fetchMock).toHaveBeenCalledTimes(3)
    expect(String(fetchMock.mock.calls[2][0])).toBe('/api/v1/reports/constancias/501/pdf')

    fetchMock.mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          type: 'urn:pj:problem:not-found',
          title: 'No encontrado',
          status: 404,
          detail: 'Documento no disponible',
        }),
        { status: 404, headers: { 'Content-Type': 'application/problem+json' } }
      )
    )

    await expect(apiClient.getBlob('/reports/constancias/999/pdf')).rejects.toMatchObject({
      status: 404,
      message: 'Documento no disponible',
    })
  })

  it('password-recovery/request y confirm no envían Bearer vencido; change-password sí envía Bearer y mapea errores', async () => {
    const staleJwt = makeJwt({
      sub: 'user-2',
      roles: ['BENEFICIARIO'],
      authorities: [],
      exp: Math.floor(Date.now() / 1000) - 300,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, staleJwt)

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ mensaje: 'Si el correo está registrado, procesaremos la solicitud.' }), {
          status: 202,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(new Response(null, { status: 204 }))

    globalThis.fetch = fetchMock as typeof fetch

    const reqRes = await authService.requestPasswordRecovery({ correo: '  ciudadano@example.test  ' })
    expect(reqRes.mensaje).toContain('Si el correo está registrado')
    const reqHeaders = fetchMock.mock.calls[0][1]?.headers as Headers
    expect(reqHeaders.has('Authorization')).toBe(false)

    await authService.confirmPasswordRecovery({ token: 'TEST-RECOVERY-TOKEN-FIXTURE-ONLY', newPassword: 'NuevaClave#2026' })
    const confHeaders = fetchMock.mock.calls[1][1]?.headers as Headers
    expect(confHeaders.has('Authorization')).toBe(false)

    const validJwt = makeJwt({
      sub: 'user-2',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 600,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, validJwt)

    fetchMock
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({ status: 422, detail: 'La contraseña actual ingresada es incorrecta.' }),
          { status: 422, headers: { 'Content-Type': 'application/problem+json' } }
        )
      )

    await authService.changePassword({ currentPassword: 'Old#2026', newPassword: 'New#2026Password' })
    const changeHeaders = fetchMock.mock.calls[2][1]?.headers as Headers
    expect(changeHeaders.get('Authorization')).toBe(`Bearer ${validJwt}`)

    await expect(
      authService.changePassword({ currentPassword: 'wrong', newPassword: 'New#2026Password' })
    ).rejects.toBeInstanceOf(ApiError)
  })

  it('isDepositoVerificado nunca infiere verificación si falta fechaUltimaVerificacion o es null', () => {
    expect(isDepositoVerificado({ verificado: true, fechaUltimaVerificacion: null })).toBe(false)
    expect(isDepositoVerificado({ verificado: true, fechaUltimaVerificacion: undefined })).toBe(false)
    expect(isDepositoVerificado({ verificado: false, fechaUltimaVerificacion: '2026-11-26T10:00:00Z' })).toBe(false)
    expect(isDepositoVerificado({ verificado: true, fechaUltimaVerificacion: '2026-11-26T10:00:00Z' })).toBe(true)
  })

  it('descargarReporteMisDepositosPdf y descargarReporteMiExpedientePdf envían Bearer y leen X-Report-SHA256', async () => {
    const validJwt = makeJwt({
      sub: 'ben-1',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, validJwt)

    const sha = 'b'.repeat(64)
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response('%PDF-1.5\n%%EOF\n', {
          status: 200,
          headers: {
            'Content-Type': 'application/pdf',
            'Content-Disposition': 'attachment; filename="reporte_depositos_exp_1.pdf"',
            'X-Report-SHA256': sha,
          },
        })
      )
      .mockResolvedValueOnce(
        new Response('%PDF-1.5\n%%EOF\n', {
          status: 200,
          headers: {
            'Content-Type': 'application/pdf',
            'Content-Disposition': 'attachment; filename="reporte_depositos.pdf"',
            'X-Report-SHA256': sha,
          },
        })
      )
    globalThis.fetch = fetchMock as typeof fetch

    const resExp = await portalBeneficiarioService.descargarReporteMiExpedientePdf(1)
    expect(resExp.filename).toBe('reporte_depositos_exp_1.pdf')
    expect(resExp.contentType).toBe('application/pdf')
    expect(resExp.sha256).toBe(sha)
    expect(String(fetchMock.mock.calls[0][0])).toBe('/api/v1/mis-expedientes/1/reporte-pdf')

    const resAll = await portalBeneficiarioService.descargarReporteMisDepositosPdf()
    expect(resAll.filename).toBe('reporte_depositos.pdf')
    expect(resAll.sha256).toBe(sha)
    expect(String(fetchMock.mock.calls[1][0])).toBe('/api/v1/mis-depositos/reporte-pdf')
  })
})
