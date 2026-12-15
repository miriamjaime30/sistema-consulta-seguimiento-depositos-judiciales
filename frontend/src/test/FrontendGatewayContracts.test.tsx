import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import {
  apiClient,
  AUTH_TOKEN_STORAGE_KEY,
  REFRESH_TOKEN_STORAGE_KEY,
  decodeJwtPayload,
} from '../services/api.client'
import { authService } from '../services/auth.service'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { ApiError } from '../types/api.types'

const toBase64UrlNoPadding = (obj: object): string => {
  const bytes = new TextEncoder().encode(JSON.stringify(obj))
  let binary = ''
  for (const b of bytes) {
    binary += String.fromCharCode(b)
  }
  return btoa(binary).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
}

const makeUnpaddedJwt = (payload: object): string =>
  `${toBase64UrlNoPadding({ alg: 'RS256', typ: 'JWT' })}.${toBase64UrlNoPadding(payload)}.sig`

describe('Contratos Frontend -> API Gateway (Integración con Mocks HTTP)', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
  })

  it('decodifica payloads Base64URL sin padding y con caracteres UTF-8', () => {
    const token = makeUnpaddedJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'josé.perez',
      correo: 'jose@example.invalid',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const decoded = decodeJwtPayload(token)
    expect(decoded?.username).toBe('josé.perez')

    const user = authService.decodeToken(token)
    expect(user?.username).toBe('josé.perez')
    expect(user?.roles).toEqual(['PERSONAL_JUDICIAL'])
  })

  it('extrae invalidParams RFC 7807 de identity-service y tolera respuestas 200 vacías', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            type: 'urn:pj-ayacucho:problem:invalid-request',
            title: 'Solicitud inválida',
            status: 400,
            detail: 'Los datos enviados en la solicitud son inválidos.',
            invalidParams: {
              username: 'El nombre de usuario es obligatorio',
              password: 'La contraseña debe tener entre 8 y 128 caracteres',
            },
          }),
          { status: 400, headers: { 'Content-Type': 'application/problem+json' } }
        )
      )
      .mockResolvedValueOnce(new Response('', { status: 200 }))
    globalThis.fetch = fetchMock

    let caught: unknown
    try {
      await apiClient.post('/auth/login', { username: '', password: '' })
    } catch (err) {
      caught = err
    }

    expect(caught).toBeInstanceOf(ApiError)
    expect((caught as ApiError).message).toContain('username: El nombre de usuario es obligatorio')

    const emptyOk = await apiClient.post('/auth/login', { username: 'a', password: 'b' })
    expect(emptyOk).toEqual({})
  })

  it('no dispara Sesión Expirada cuando POST /api/v1/auth/logout retorna HTTP 401', async () => {
    const validToken = makeUnpaddedJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 600,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, validToken)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'refresh-hex-token-123')

    const unauthorizedSpy = vi.fn()
    const unsubscribe = apiClient.onUnauthorized(unauthorizedSpy)

    const fetchMock = vi.fn().mockResolvedValueOnce(
      new Response(
        JSON.stringify({ status: 401, title: 'No autorizado', detail: 'Token revocado' }),
        { status: 401, headers: { 'Content-Type': 'application/problem+json' } }
      )
    )
    globalThis.fetch = fetchMock

    try {
      authService.logout()
      await waitFor(() => {
        expect(fetchMock).toHaveBeenCalledTimes(1)
      })
      expect(unauthorizedSpy).not.toHaveBeenCalled()
    } finally {
      unsubscribe()
    }
  })

  it('rota el token mediante /api/v1/auth/refresh cuando un JWT expira localmente y existe refreshToken', async () => {
    const expiredJwt = makeUnpaddedJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.refresh',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) - 30,
    })
    const freshJwt = makeUnpaddedJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.refresh',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, expiredJwt)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'refresh-old-hex')

    const refreshedSpy = vi.fn()
    const unsubRefresh = apiClient.onTokenRefreshed(refreshedSpy)

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            accessToken: freshJwt,
            refreshToken: 'refresh-new-hex',
            tokenType: 'Bearer',
            expiresIn: 900,
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ totalAnomalias: 0 }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
    globalThis.fetch = fetchMock

    try {
      const result = await apiClient.get<{ totalAnomalias: number }>('/reports/anomalies/metrics')
      expect(result.totalAnomalias).toBe(0)
      expect(fetchMock).toHaveBeenCalledTimes(2)
      expect(String(fetchMock.mock.calls[0][0])).toContain('/api/v1/auth/refresh')
      expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBe(freshJwt)
      expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe('refresh-new-hex')
      expect(refreshedSpy).toHaveBeenCalledTimes(1)
    } finally {
      unsubRefresh()
    }
  })

  it('en /seguimiento resuelve número oficial vía GET /api/v1/expedientes/numero/{numero} antes de consultar reportes', async () => {
    const token = makeUnpaddedJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.consulta',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['EXPEDIENTE_CONSULTAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)

    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/api/v1/expedientes/numero/00123-2024-0-0501-JR-CI-01')) {
        return new Response(
          JSON.stringify({
            idExpediente: 77,
            numeroExpediente: '00123-2024-0-0501-JR-CI-01',
            anio: 2024,
            codigoDistritoJudicial: 'AYAC',
            tipoOrgano: 'JR',
            especialidad: 'CI',
            numeroJuzgado: '01',
            estado: 'EN_TRAMITE',
            creadoEn: '2026-11-20T10:00:00Z',
            actualizadoEn: '2026-11-20T10:00:00Z',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      if (url.includes('/api/v1/reports/expedientes/77/resumen')) {
        return new Response(
          JSON.stringify({
            expedienteId: 77,
            numeroExpediente: '00123-2024-0-0501-JR-CI-01',
            distritoJudicial: 'AYAC',
            tipoOrgano: 'JR',
            especialidad: 'CI',
            numeroJuzgado: '01',
            estadoActual: 'EN_TRAMITE',
            materia: 'CIVIL',
            fechaRegistro: '2026-11-20T10:00:00Z',
            fechaUltimaActualizacion: '2026-11-20T10:00:00Z',
            ultimaVersion: 1,
            totalVersiones: 1,
            primeraVersion: 1,
            esHistorialCompleto: true,
            tieneAnomalias: false,
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      if (url.includes('/api/v1/reports/expedientes/77/timeline')) {
        return new Response(
          JSON.stringify({
            expedienteId: 77,
            numeroExpediente: '00123-2024-0-0501-JR-CI-01',
            totalVersionesRegistradas: 1,
            primeraVersionRegistrada: 1,
            ultimaVersionRegistrada: 1,
            historialCompleto: true,
            versionesFaltantes: [],
            versionesFaltantesTruncadas: false,
            totalVersionesFaltantes: 0,
            versiones: [
              {
                version: 1,
                numeroExpediente: '00123-2024-0-0501-JR-CI-01',
                distritoJudicial: 'AYAC',
                tipoOrgano: 'JR',
                especialidad: 'CI',
                numeroJuzgado: '01',
                estado: 'EN_TRAMITE',
                materia: 'CIVIL',
                fechaRegistro: '2026-11-20T10:00:00Z',
                fechaActualizacion: '2026-11-20T10:00:00Z',
                causalStatus: 'PROCESADO',
              },
            ],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      return new Response(JSON.stringify({ detail: 'Unexpected endpoint: ' + url }), {
        status: 404,
        headers: { 'Content-Type': 'application/json' },
      })
    })
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/seguimiento']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    const input = screen.getByLabelText('Número de expediente o código interno')
    fireEvent.change(input, { target: { value: '00123-2024-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar/i }))

    await waitFor(() => {
      expect(screen.getByText('Código interno: 77')).toBeInTheDocument()
    })

    const calledUrls = fetchMock.mock.calls.map((c) => String(c[0]))
    expect(calledUrls).toContain('/api/v1/expedientes/numero/00123-2024-0-0501-JR-CI-01')
    expect(calledUrls).toContain('/api/v1/reports/expedientes/77/resumen')
    expect(calledUrls).toContain('/api/v1/reports/expedientes/77/timeline')
    expect(calledUrls.some((u) => u.includes('12320240050101'))).toBe(false)
  })

  it('en /seguimiento sin EXPEDIENTE_CONSULTAR bloquea búsqueda por número oficial sin llamar a judicial-service', async () => {
    const token = makeUnpaddedJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'operador.solo.reportes',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)

    const fetchSpy = vi.spyOn(globalThis, 'fetch')

    render(
      <MemoryRouter initialEntries={['/seguimiento']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    const input = screen.getByLabelText('Código interno del expediente')
    fireEvent.change(input, { target: { value: '00123-2024-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar/i }))

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('Su cuenta no tiene autorización para consultar esta información.')
    })
    expect(screen.getByRole('alert')).toHaveTextContent(/código interno del expediente/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/EXPEDIENTE_CONSULTAR|HTTP|403/i)
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('judicialService consume endpoints reales de asociación y flujo cuatro ojos vía Gateway', async () => {
    const token = makeUnpaddedJwt({
      sub: '11111111-1111-4111-8111-111111111111',
      username: 'jperez',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_SOLICITAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)

    const { judicialService } = await import('../services/judicial.service')
    const fetchMock = vi.fn().mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          idSolicitudCambio: 91,
          idDeposito: null,
          idExpediente: 20,
          idRelacion: 5,
          idUsuarioRegistra: '11111111-1111-4111-8111-111111111111',
          idUsuarioValida: null,
          tipoCambio: 'REVOCACION_ASOCIACION',
          datosPropuestos: '{"motivo":"Resolución 04"}',
          estadoSolicitud: 'PENDIENTE',
          fechaRegistro: '2026-11-25T10:30:00Z',
          fechaValidacion: null,
          motivoObservacion: null,
        }),
        { status: 201, headers: { 'Content-Type': 'application/json' } }
      )
    )
    globalThis.fetch = fetchMock as typeof fetch

    const res = await judicialService.solicitarRevocacionAsociacion(5, { motivo: 'Resolución 04' })
    expect(res.estadoSolicitud).toBe('PENDIENTE')
    expect(res.tipoCambio).toBe('REVOCACION_ASOCIACION')
    expect(String(fetchMock.mock.calls[0][0])).toContain('/asociaciones/5/solicitudes-revocacion')
  })

  it('judicialService cubre historial de asociaciones, consulta/observación cuatro ojos y helpers de estado', async () => {
    const token = makeUnpaddedJwt({
      sub: '22222222-2222-4222-8222-222222222222',
      username: 'validador.test',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_VALIDAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token)

    const { judicialService } = await import('../services/judicial.service')
    const { extractSolicitudMotivo } = await import('../types/expediente.types')
    const { mapEstadoToBadgeVariant } = await import('../components/common/Badge')

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify([{ idRelacion: 5, idBeneficiario: 2, idExpediente: 20, estadoAsociacion: 'ACTIVO' }]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify([{ idSolicitudCambio: 91, idRelacion: 5, estadoSolicitud: 'PENDIENTE' }]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ idSolicitudCambio: 91, idRelacion: 5, estadoSolicitud: 'PENDIENTE' }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            idSolicitudCambio: 91,
            idRelacion: 5,
            estadoSolicitud: 'OBSERVADA',
            motivoObservacion: 'Adjuntar resolución completa',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            type: 'about:blank',
            title: 'Unprocessable Entity',
            status: 422,
            detail: 'El validador no puede aprobar su propia solicitud (cuatro ojos)',
          }),
          { status: 422, headers: { 'Content-Type': 'application/problem+json' } }
        )
      )

    globalThis.fetch = fetchMock as typeof fetch

    const hist = await judicialService.getAsociacionHistorial(2, 20)
    expect(hist).toHaveLength(1)
    expect(String(fetchMock.mock.calls[0][0])).toContain('/asociaciones/historial?idBeneficiario=2&idExpediente=20')

    const sols = await judicialService.getSolicitudesByAsociacion(5)
    expect(sols[0].idSolicitudCambio).toBe(91)
    expect(String(fetchMock.mock.calls[1][0])).toContain('/solicitudes-cambio/asociacion/5')

    const det = await judicialService.getSolicitudCambio(91)
    expect(det.idSolicitudCambio).toBe(91)
    expect(String(fetchMock.mock.calls[2][0])).toContain('/solicitudes-cambio/91')

    const obs = await judicialService.observarSolicitudCambio(91, 'Adjuntar resolución completa')
    expect(obs.estadoSolicitud).toBe('OBSERVADA')
    expect(String(fetchMock.mock.calls[3][0])).toContain('/solicitudes-cambio/91/observar')
    expect(JSON.parse(String(fetchMock.mock.calls[3][1]?.body))).toEqual({
      motivo: 'Adjuntar resolución completa',
    })

    await expect(judicialService.aprobarSolicitudCambio(91)).rejects.toMatchObject({
      status: 422,
      message: 'El validador no puede aprobar su propia solicitud (cuatro ojos)',
    })

    expect(extractSolicitudMotivo('{"accion":"REVOCACION_ASOCIACION","motivo":"Error de digitación"}')).toBe(
      'Error de digitación'
    )
    // TASK-102: datosPropuestos nunca se muestra completo; sin motivo JSON explícito se devuelve vacío.
    expect(extractSolicitudMotivo('Texto plano directo')).toBe('')
    expect(extractSolicitudMotivo(null)).toBe('')

    expect(mapEstadoToBadgeVariant('ACTIVO')).toBe('success')
    expect(mapEstadoToBadgeVariant('APROBADA')).toBe('success')
    expect(mapEstadoToBadgeVariant('PENDIENTE')).toBe('warning')
    expect(mapEstadoToBadgeVariant('OBSERVADA')).toBe('warning')
    expect(mapEstadoToBadgeVariant('REVOCADO')).toBe('danger')
    expect(mapEstadoToBadgeVariant('RECHAZADA')).toBe('danger')
    expect(mapEstadoToBadgeVariant('INACTIVO')).toBe('neutral')
  })
})
