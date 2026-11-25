import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'
import type { AsociacionBeneficiario, SolicitudCambio } from '../types/expediente.types'

function makeJwt(payload: Record<string, unknown>): string {
  const b64 = (obj: Record<string, unknown>) =>
    btoa(JSON.stringify(obj)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '')
  return `${b64({ alg: 'HS256', typ: 'JWT' })}.${b64(payload)}.sig`
}

const sampleActivo: AsociacionBeneficiario = {
  idRelacion: 5,
  idBeneficiario: 12,
  idExpediente: 20,
  relacionExpediente: 'BENEFICIARIO_DIRECTO',
  fechaInicio: '2026-10-01T10:00:00Z',
  fechaFin: null,
  estadoAsociacion: 'ACTIVO',
  autorizado: true,
  motivoDesvinculacion: null,
  creadoEn: '2026-10-01T10:00:00Z',
  idUsuarioRegistra: '11111111-1111-4111-8111-111111111111',
  idUsuarioRevoca: null,
  idSolicitudRevocacion: null,
}

const sampleRevocado: AsociacionBeneficiario = {
  ...sampleActivo,
  idRelacion: 6,
  estadoAsociacion: 'REVOCADO',
  autorizado: false,
  fechaFin: '2026-11-10T15:00:00Z',
  motivoDesvinculacion: 'Resolución 12-2026',
  idUsuarioRevoca: '22222222-2222-4222-8222-222222222222',
  idSolicitudRevocacion: 88,
}

describe('AsociacionesPanel — Consulta y Solicitud de Revocación Cuatro Ojos', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    sessionStorage.setItem(
      AUTH_TOKEN_STORAGE_KEY,
      makeJwt({
        sub: '11111111-1111-4111-8111-111111111111',
        username: 'jperez',
        roles: ['PERSONAL_JUDICIAL'],
        authorities: ['ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_SOLICITAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })
    )
  })

  it('consulta por expediente, respeta botones solo en ACTIVO y envía solicitud tras confirmación sin mutar a REVOCADO', async () => {
    const solicitudPendiente: SolicitudCambio = {
      idSolicitudCambio: 91,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: '11111111-1111-4111-8111-111111111111',
      idUsuarioValida: null,
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"accion":"REVOCACION_ASOCIACION","motivo":"Resolución Judicial N° 045"}',
      estadoSolicitud: 'PENDIENTE',
      fechaRegistro: '2026-11-25T10:30:00Z',
      fechaValidacion: null,
      motivoObservacion: null,
    }

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/asociaciones/expediente/20') && (!init?.method || init.method === 'GET')) {
        return new Response(JSON.stringify([sampleActivo, sampleRevocado]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/asociaciones/5/solicitudes-revocacion') && init?.method === 'POST') {
        return new Response(JSON.stringify(solicitudPendiente), {
          status: 201,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/solicitudes-cambio/asociacion/5')) {
        return new Response(JSON.stringify([solicitudPendiente]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    render(<AsociacionesPanel canConsult={true} canRequestRevocation={true} />)

    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

    await waitFor(() => {
      expect(screen.getByText('#5')).toBeInTheDocument()
      expect(screen.getByText('#6')).toBeInTheDocument()
    })

    // Solo debe existir botón de solicitar revocación para #5 (ACTIVO), NO para #6 (REVOCADO)
    const solicitarBtns = screen.getAllByRole('button', { name: /Solicitar revocación/i })
    expect(solicitarBtns).toHaveLength(1)
    expect(solicitarBtns[0]).toHaveAttribute('aria-label', 'Solicitar revocación de asociación #5')

    fireEvent.click(solicitarBtns[0])

    const motivoTextarea = screen.getByLabelText(/Motivo de la revocación/i)
    fireEvent.change(motivoTextarea, { target: { value: 'Resolución Judicial N° 045' } })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y enviar solicitud/i }))

    // Abre diálogo de confirmación nativo antes de invocar POST
    expect(
      screen.getByRole('heading', { name: /Confirmar solicitud de revocación cuatro ojos/i })
    ).toBeInTheDocument()
    expect(screen.queryByText(/Solicitud cuatro ojos #91 registrada/i)).not.toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: /Confirmar solicitud/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud cuatro ojos #91 registrada/i)).toBeInTheDocument()
    })

    // #5 sigue ACTIVO mientras no exista aprobación del validador
    const badgesActivo = screen.getAllByText('ACTIVO')
    expect(badgesActivo.length).toBeGreaterThanOrEqual(1)
    expect(fetchMock.mock.calls.some(([u]) => String(u).includes('/revocar'))).toBe(false)
  })

  it('valida criterio de consulta, motivo obligatorio y SHA-256 inválido antes de confirmar', async () => {
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/asociaciones/expediente/20')) {
        return new Response(JSON.stringify([sampleActivo]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/solicitudes-cambio/asociacion/5')) {
        return new Response(JSON.stringify([]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    render(<AsociacionesPanel canConsult={true} canRequestRevocation={true} />)

    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: 'abc' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    expect(screen.getByText(/Ingrese un ID de expediente entero positivo/i)).toBeInTheDocument()

    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

    await waitFor(() => {
      expect(screen.getByText('#5')).toBeInTheDocument()
    })

    fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))
    await waitFor(() => {
      expect(screen.getByText(/Esta asociación aún no registra solicitudes cuatro ojos/i)).toBeInTheDocument()
    })
    fireEvent.change(screen.getByLabelText(/Hash SHA-256/i), { target: { value: '1234' } })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y enviar solicitud/i }))

    expect(screen.getByText(/El motivo de revocación es obligatorio/i)).toBeInTheDocument()
    expect(screen.getByText(/exactamente 64 caracteres hexadecimales/i)).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: /Confirmar solicitud de revocación cuatro ojos/i })
    ).not.toBeInTheDocument()
  })

  it('oculta acciones de revocación cuando canRequestRevocation es false (ej. PERSONAL_VALIDADOR)', async () => {
    globalThis.fetch = vi.fn().mockResolvedValueOnce(
      new Response(JSON.stringify(sampleActivo), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    ) as typeof fetch

    render(<AsociacionesPanel canConsult={true} canRequestRevocation={false} />)

    fireEvent.click(screen.getByRole('radio', { name: /Por ID de Asociación/i }))
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Asociación/i }), {
      target: { value: '5' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

    await waitFor(() => {
      expect(screen.getByText('#5')).toBeInTheDocument()
    })

    expect(screen.getByText(/Modo de solo lectura/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Solicitar revocación/i })).not.toBeInTheDocument()
  })

  it('bloquea la vista si no posee ASOCIACION_CONSULTAR', () => {
    render(<AsociacionesPanel canConsult={false} canRequestRevocation={false} />)
    expect(screen.getByText(/ASOCIACION_CONSULTAR/i)).toBeInTheDocument()
  })

  it('muestra error RFC 7807 (409) al intentar duplicar solicitud pendiente y conserva asociación ACTIVO', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/asociaciones/expediente/20') && (!init?.method || init.method === 'GET')) {
        return new Response(JSON.stringify([sampleActivo]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/asociaciones/5/solicitudes-revocacion') && init?.method === 'POST') {
        return new Response(
          JSON.stringify({
            type: 'about:blank',
            title: 'Conflict',
            status: 409,
            detail: 'Ya existe una solicitud pendiente para la asociación 5',
          }),
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } }
        )
      }
      return new Response('{}', { status: 404 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    render(<AsociacionesPanel canConsult={true} canRequestRevocation={true} />)
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))
    fireEvent.change(screen.getByLabelText(/Motivo de la revocación/i), {
      target: { value: 'Nuevo intento' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y enviar solicitud/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar solicitud/i }))

    await waitFor(() => {
      expect(screen.getByText(/Ya existe una solicitud pendiente para la asociación 5/i)).toBeInTheDocument()
    })
    expect(screen.getAllByText('ACTIVO').length).toBeGreaterThanOrEqual(1)
    expect(screen.queryByText('REVOCADO')).not.toBeInTheDocument()
  })

  it('D1: consulta solicitudes existentes al abrir formulario y advierte sobre solicitud OBSERVADA bloqueante', async () => {
    const solicitudObservada: SolicitudCambio = {
      idSolicitudCambio: 94,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: '11111111-1111-4111-8111-111111111111',
      idUsuarioValida: '22222222-2222-4222-8222-222222222222',
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"accion":"REVOCACION_ASOCIACION","motivo":"Resolución 01"}',
      estadoSolicitud: 'OBSERVADA',
      fechaRegistro: '2026-11-24T10:30:00Z',
      fechaValidacion: '2026-11-24T12:00:00Z',
      motivoObservacion: 'Falta adjuntar resolución judicial firmada',
    }

    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/asociaciones/expediente/20')) {
        return new Response(JSON.stringify([sampleActivo]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/solicitudes-cambio/asociacion/5')) {
        return new Response(JSON.stringify([solicitudObservada]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    render(<AsociacionesPanel canConsult={true} canRequestRevocation={true} />)

    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())

    fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud OBSERVADA existente — Asociación #5/i)).toBeInTheDocument()
    })
    expect(screen.getAllByText(/#94/).length).toBeGreaterThanOrEqual(1)
    expect(
      screen.getAllByText(/Falta adjuntar resolución judicial firmada/i).length
    ).toBeGreaterThanOrEqual(1)
    expect(
      screen.getByText(/Debe atenderse o resolverse esta observación antes de iniciar otra solicitud/i)
    ).toBeInTheDocument()
    expect(screen.getByText(/HTTP 409/i)).toBeInTheDocument()
  })

  it('D1: advierte sobre solicitud PENDIENTE existente al abrir el formulario de revocación', async () => {
    const solicitudPendiente: SolicitudCambio = {
      idSolicitudCambio: 95,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: '11111111-1111-4111-8111-111111111111',
      idUsuarioValida: null,
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"motivo":"Cese de mandato"}',
      estadoSolicitud: 'PENDIENTE',
      fechaRegistro: '2026-11-25T09:00:00Z',
      fechaValidacion: null,
      motivoObservacion: null,
    }

    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/asociaciones/expediente/20')) {
        return new Response(JSON.stringify([sampleActivo]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/solicitudes-cambio/asociacion/5')) {
        return new Response(JSON.stringify([solicitudPendiente]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    render(<AsociacionesPanel canConsult={true} canRequestRevocation={true} />)

    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())

    fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud PENDIENTE existente — Asociación #5/i)).toBeInTheDocument()
    })
    expect(screen.getAllByText(/#95/).length).toBeGreaterThanOrEqual(1)
    expect(screen.getByText(/pendiente de validación cuatro ojos/i)).toBeInTheDocument()
  })

  it('D1: maneja error al consultar historial preventivo y mantiene manejo real de conflicto concurrente 409', async () => {
    let solicitaCalls = 0
    const concurrenteObservada: SolicitudCambio = {
      idSolicitudCambio: 99,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: '33333333-3333-4333-8333-333333333333',
      idUsuarioValida: '22222222-2222-4222-8222-222222222222',
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"motivo":"Creada por otro operador"}',
      estadoSolicitud: 'OBSERVADA',
      fechaRegistro: '2026-11-25T10:00:00Z',
      fechaValidacion: '2026-11-25T10:15:00Z',
      motivoObservacion: 'Subsanar documento',
    }

    globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/asociaciones/expediente/20')) {
        return new Response(JSON.stringify([sampleActivo]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/solicitudes-cambio/asociacion/5')) {
        solicitaCalls += 1
        if (solicitaCalls === 1) {
          return new Response(
            JSON.stringify({ status: 500, detail: 'Falla temporal al consultar historial' }),
            { status: 500, headers: { 'Content-Type': 'application/problem+json' } }
          )
        }
        return new Response(JSON.stringify([concurrenteObservada]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/asociaciones/5/solicitudes-revocacion') && init?.method === 'POST') {
        return new Response(
          JSON.stringify({
            type: 'about:blank',
            title: 'Conflict',
            status: 409,
            detail: 'Ya existe una solicitud abierta para la asociación 5',
          }),
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } }
        )
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    render(<AsociacionesPanel canConsult={true} canRequestRevocation={true} />)

    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())

    fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))

    // Error al consultar el historial preventivo muestra advertencia pero no oculta errores 409 reales
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /No se pudo verificar el historial de solicitudes/i })).toBeInTheDocument()
      expect(screen.getByText(/Falla temporal al consultar historial/i)).toBeInTheDocument()
    })

    fireEvent.change(screen.getByLabelText(/Motivo de la revocación/i), {
      target: { value: 'Intento concurrente' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y enviar solicitud/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar solicitud/i }))

    await waitFor(() => {
      expect(
        screen.getByText(/Ya existe una solicitud abierta para la asociación 5/i)
      ).toBeInTheDocument()
      expect(
        screen.getByText(/Se encontró la solicitud #99 en estado OBSERVADA/i)
      ).toBeInTheDocument()
      expect(
        screen.getByText(/Debe atenderse o resolverse la observación existente antes de iniciar otra/i)
      ).toBeInTheDocument()
    })
  })

  it('D2: distingue en trazabilidad PENDIENTE, OBSERVADA (última actuación) y APROBADA/RECHAZADA (validador final)', async () => {
    const solPendiente: SolicitudCambio = {
      idSolicitudCambio: 101,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: '11111111-1111-4111-8111-111111111111',
      idUsuarioValida: null,
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"motivo":"Pendiente inicial"}',
      estadoSolicitud: 'PENDIENTE',
      fechaRegistro: '2026-11-25T08:00:00Z',
      fechaValidacion: null,
      motivoObservacion: null,
    }
    const solObservada: SolicitudCambio = {
      ...solPendiente,
      idSolicitudCambio: 102,
      estadoSolicitud: 'OBSERVADA',
      idUsuarioValida: '22222222-2222-4222-8222-222222222222',
      fechaValidacion: '2026-11-25T09:00:00Z',
      motivoObservacion: 'Completar proveído',
    }
    const solAprobada: SolicitudCambio = {
      ...solPendiente,
      idSolicitudCambio: 103,
      estadoSolicitud: 'APROBADA',
      idUsuarioValida: '33333333-3333-4333-8333-333333333333',
      fechaValidacion: '2026-11-25T10:00:00Z',
      motivoObservacion: null,
    }
    const solRechazada: SolicitudCambio = {
      ...solPendiente,
      idSolicitudCambio: 104,
      estadoSolicitud: 'RECHAZADA',
      idUsuarioValida: '44444444-4444-4444-8444-444444444444',
      fechaValidacion: '2026-11-25T11:00:00Z',
      motivoObservacion: 'No procede',
    }

    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/asociaciones/expediente/20')) {
        return new Response(JSON.stringify([sampleActivo]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/solicitudes-cambio/asociacion/5')) {
        return new Response(
          JSON.stringify([solPendiente, solObservada, solAprobada, solRechazada]),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    render(<AsociacionesPanel canConsult={true} canRequestRevocation={true} />)

    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())

    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud #102/i)).toBeInTheDocument()
    })
    expect(screen.getByText(/Última actuación validadora \(UUID\):/i)).toBeInTheDocument()
    expect(screen.getByText(/Fecha última actuación:/i)).toBeInTheDocument()
    expect(screen.getByText(/Observación del validador:/i)).toBeInTheDocument()
    expect(screen.getAllByText(/Validador final \(UUID\):/i)).toHaveLength(2)
    expect(screen.getAllByText(/Resolución final:/i)).toHaveLength(2)
    expect(screen.getByText(/Motivo de rechazo del validador:/i)).toBeInTheDocument()
  })
})
