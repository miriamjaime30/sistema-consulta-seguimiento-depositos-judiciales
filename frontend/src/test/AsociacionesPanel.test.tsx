import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'
import type {
  AsociacionBeneficiario,
  SolicitudActuacion,
  SolicitudCambio,
} from '../types/expediente.types'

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
    // TASK-108 (A2): la consecuencia se expresa sin códigos de estado.
    const dialogoRevocacion = screen.getByRole('dialog')
    expect(dialogoRevocacion).toHaveTextContent(
      'La asociación seguirá activa mientras la solicitud esté pendiente de validación.'
    )
    expect(dialogoRevocacion).not.toHaveTextContent(/ACTIVO|PENDIENTE/)

    fireEvent.click(screen.getByRole('button', { name: /Confirmar solicitud/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud cuatro ojos #91 registrada/i)).toBeInTheDocument()
    })
    // TASK-108 (A2): el aviso de registro usa etiquetas institucionales.
    const avisoRegistro = screen.getByText(/Solicitud cuatro ojos #91 registrada/i).closest('[role="alert"]') as HTMLElement
    expect(avisoRegistro).not.toBeNull()
    expect(avisoRegistro).toHaveTextContent(/quedó en estado Pendiente/)
    expect(avisoRegistro).toHaveTextContent(/asociación permanece activa hasta que un validador distinto la apruebe/)
    expect(avisoRegistro).not.toHaveTextContent(/ACTIVO|PENDIENTE/)

    // #5 sigue ACTIVO mientras no exista aprobación del validador
    const badgesActivo = screen.getAllByText('Activo')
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
    // TASK-103: mensaje institucional sin el nombre del permiso.
    expect(screen.getByText(/Su cuenta no tiene autorización para consultar asociaciones/i)).toBeInTheDocument()
    expect(screen.queryByText(/ASOCIACION_CONSULTAR/)).not.toBeInTheDocument()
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
      expect(screen.getByText(/Ya existe una solicitud de revocación abierta para esta asociación/i)).toBeInTheDocument()
    })
    // TASK-103: el texto del backend no se muestra.
    expect(screen.queryByText(/Ya existe una solicitud pendiente para la asociación 5/i)).not.toBeInTheDocument()
    expect(screen.getAllByText('Activo').length).toBeGreaterThanOrEqual(1)
    expect(screen.queryByText('Revocado')).not.toBeInTheDocument()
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
      expect(screen.getByText(/^Solicitud observada existente — Asociación #5$/)).toBeInTheDocument()
    })
    // TASK-108-FIX-TESTS (H2): el título no debe aceptar el código interno en mayúsculas.
    expect(screen.queryByText(/OBSERVADA/)).not.toBeInTheDocument()
    expect(screen.getAllByText(/#94/).length).toBeGreaterThanOrEqual(1)
    expect(
      screen.getAllByText(/Falta adjuntar resolución judicial firmada/i).length
    ).toBeGreaterThanOrEqual(1)
    expect(
      screen.getByText(/Debe atenderse o resolverse esta observación antes de iniciar otra solicitud/i)
    ).toBeInTheDocument()
    // TASK-103: el bloqueo se explica sin códigos HTTP.
    expect(screen.getByText(/el sistema\s+impide crear una nueva solicitud/i)).toBeInTheDocument()
    expect(screen.queryByText(/HTTP 409/i)).not.toBeInTheDocument()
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
      expect(screen.getByText(/^Solicitud pendiente existente — Asociación #5$/)).toBeInTheDocument()
    })
    // TASK-108-FIX-TESTS (H2): el título no debe aceptar el código interno en mayúsculas.
    expect(screen.queryByText(/PENDIENTE/)).not.toBeInTheDocument()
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
      expect(screen.getByText(/No se pudo verificar si la asociación tiene solicitudes abiertas/i)).toBeInTheDocument()
    })
    expect(screen.queryByText(/Falla temporal al consultar historial|HTTP 409/i)).not.toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/Motivo de la revocación/i), {
      target: { value: 'Intento concurrente' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y enviar solicitud/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar solicitud/i }))

    await waitFor(() => {
      expect(
        screen.getByText(/Ya existe una solicitud de revocación abierta para esta asociación/i)
      ).toBeInTheDocument()
      // TASK-103: el texto del backend no se muestra.
      expect(screen.queryByText(/Ya existe una solicitud abierta para la asociación 5/i)).not.toBeInTheDocument()
      expect(
        screen.getByText(/Se encontró la solicitud #99 en estado «Observada»/i)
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
    expect(screen.getByText(/Última actuación validadora:/i)).toBeInTheDocument()
    expect(screen.getByText(/Fecha última actuación:/i)).toBeInTheDocument()
    expect(screen.getByText(/Observación del validador:/i)).toBeInTheDocument()
    expect(screen.getAllByText(/Validador final:/i)).toHaveLength(2)
    expect(screen.getAllByText(/Resolución final:/i)).toHaveLength(2)
    expect(screen.getByText(/Motivo de rechazo del validador:/i)).toBeInTheDocument()
  })

  it('TASK-RBAC-07: permite subsanar OBSERVADA solo al solicitante original, valida documento/respuesta, muestra actuaciones y preserva estado ante error 422', async () => {
    const SOLICITANTE_ID = '11111111-1111-4111-8111-111111111111'
    const OTRO_PJ_ID = '99999999-9999-4999-8999-999999999999'

    let solObservada: SolicitudCambio = {
      idSolicitudCambio: 110,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: SOLICITANTE_ID,
      idUsuarioValida: '22222222-2222-4222-8222-222222222222',
      idUsuarioObserva: '22222222-2222-4222-8222-222222222222',
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"motivo":"Cese de patrocinio"}',
      estadoSolicitud: 'OBSERVADA',
      fechaRegistro: '2026-11-25T08:00:00Z',
      fechaValidacion: '2026-11-25T09:00:00Z',
      fechaObservacion: '2026-11-25T09:00:00Z',
      motivoObservacion: 'Adjuntar proveído con firma',
      rondaRevision: 1,
      validadoresObservadores: ['22222222-2222-4222-8222-222222222222'],
    }
    const actuacionesData: SolicitudActuacion[] = [
      {
        idActuacion: 1,
        idSolicitudCambio: 110,
        idUsuario: SOLICITANTE_ID,
        accion: 'SOLICITUD_REGISTRADA',
        tipoActuacion: 'REGISTRO',
        estadoAnterior: null,
        estadoNuevo: 'PENDIENTE',
        rondaRevision: 1,
        fechaActuacion: '2026-11-25T08:00:00Z',
      },
    ]

    let force422 = true
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/asociaciones/expediente/20')) {
        return new Response(JSON.stringify([sampleActivo]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/solicitudes-cambio/asociacion/5')) {
        return new Response(JSON.stringify([solObservada]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/solicitudes-cambio/110/actuaciones')) {
        return new Response(JSON.stringify(actuacionesData), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/asociaciones/5/solicitudes-revocacion/110/subsanar') && init?.method === 'POST') {
        if (force422) {
          return new Response(
            JSON.stringify({
              status: 422,
              detail: 'La asociación ya no está activa.',
            }),
            { status: 422, headers: { 'Content-Type': 'application/problem+json' } }
          )
        }
        solObservada = {
          ...solObservada,
          estadoSolicitud: 'PENDIENTE',
          idUsuarioSubsana: SOLICITANTE_ID,
          fechaSubsanacion: '2026-11-25T10:00:00Z',
          respuestaSubsanacion: 'Se adjunta resolución firmada',
          documentoSubsanacionHashSha256: 'e'.repeat(64),
          rondaRevision: 2,
        }
        return new Response(JSON.stringify(solObservada), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    // 1. Otro operador con la misma authority NO puede subsanar
    const viewOther = render(
      <AsociacionesPanel
        canConsult={true}
        canRequestRevocation={true}
        currentUserId={OTRO_PJ_ID}
      />
    )
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
    await waitFor(() => {
      expect(screen.getByText(/Únicamente el solicitante original/i)).toBeInTheDocument()
    })
    expect(screen.queryByRole('button', { name: /Subsanar solicitud #110/i })).not.toBeInTheDocument()
    viewOther.unmount()

    // 2. Solicitante original ve botón, historial, valida campos, maneja 422 y luego subsana con éxito
    render(
      <AsociacionesPanel
        canConsult={true}
        canRequestRevocation={true}
        currentUserId={SOLICITANTE_ID}
      />
    )
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Subsanar solicitud #110/i })).toBeInTheDocument()
    })

    // Consultar actuaciones inmutables
    fireEvent.click(screen.getByRole('button', { name: /Ver actuaciones de solicitud #110/i }))
    await waitFor(() => {
      expect(screen.getByText(/Historial inmutable de actuaciones \(1\)/i)).toBeInTheDocument()
    })

    // Abrir formulario de subsanación y validar respuesta y hash obligatorio si presenta documento
    fireEvent.click(screen.getByRole('button', { name: /Subsanar solicitud #110/i }))
    fireEvent.click(screen.getByRole('checkbox', { name: /Presenta nuevo documento de sustento/i }))
    fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))
    expect(screen.getByText(/La respuesta a la observación es obligatoria/i)).toBeInTheDocument()
    expect(screen.getByText(/El hash SHA-256 es obligatorio cuando se presenta un documento/i)).toBeInTheDocument()

    // Llenar formulario válido -> primer envío falla 422 preservando OBSERVADA
    fireEvent.change(screen.getByLabelText(/Respuesta a la observación/i), {
      target: { value: 'Se adjunta resolución firmada' },
    })
    fireEvent.change(screen.getByLabelText(/Hash SHA-256 del documento sustento \*/i), {
      target: { value: 'e'.repeat(64) },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar subsanación/i }))
    await waitFor(() => {
      expect(
        screen.getByText(/No se pudo completar la subsanación porque no se cumplen las condiciones requeridas/i)
      ).toBeInTheDocument()
    })
    expect(screen.queryByText(/La asociación ya no está activa\./i)).not.toBeInTheDocument()
    // TASK-103-FIX (O3): el 422 no se atribuye a una causa única.
    expect(screen.queryByText(/debe estar observada|asociación activa/i)).not.toBeInTheDocument()
    expect(screen.getByText('Observada')).toBeInTheDocument()

    // Segundo envío exitoso -> pasa a PENDIENTE y muestra respuesta de subsanación
    force422 = false
    fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar subsanación/i }))
    await waitFor(() => {
      expect(screen.getByText(/Subsanación enviada — Solicitud #110/i)).toBeInTheDocument()
    })
    expect(screen.getAllByText(/Se adjunta resolución firmada/i).length).toBeGreaterThanOrEqual(1)
    expect(screen.queryByRole('button', { name: /Subsanar solicitud #110/i })).not.toBeInTheDocument()
  })

  it('TASK-RBAC-07-FIX-02 (H4): maneja error HTTP 403 en subsanar mostrando falta de autorización sin fallo interno ni confirmación falsa', async () => {
    const SOLICITANTE_ID = '11111111-1111-4111-8111-111111111111'
    const solObservada: SolicitudCambio = {
      idSolicitudCambio: 120,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: SOLICITANTE_ID,
      idUsuarioValida: '22222222-2222-4222-8222-222222222222',
      idUsuarioObserva: '22222222-2222-4222-8222-222222222222',
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"motivo":"Cese de patrocinio"}',
      estadoSolicitud: 'OBSERVADA',
      fechaRegistro: '2026-11-25T08:00:00Z',
      fechaValidacion: '2026-11-25T09:00:00Z',
      fechaObservacion: '2026-11-25T09:00:00Z',
      motivoObservacion: 'Falta proveído',
      rondaRevision: 1,
      validadoresObservadores: ['22222222-2222-4222-8222-222222222222'],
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
        return new Response(JSON.stringify([solObservada]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/asociaciones/5/solicitudes-revocacion/120/subsanar') && init?.method === 'POST') {
        return new Response(
          JSON.stringify({
            status: 403,
            title: 'Forbidden',
            detail: 'Únicamente el usuario que registró originalmente la solicitud puede subsanarla',
          }),
          { status: 403, headers: { 'Content-Type': 'application/problem+json' } }
        )
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    render(
      <AsociacionesPanel
        canConsult={true}
        canRequestRevocation={true}
        currentUserId={SOLICITANTE_ID}
      />
    )
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Subsanar solicitud #120/i })).toBeInTheDocument()
    })

    // Iniciar subsanación y enviar
    fireEvent.click(screen.getByRole('button', { name: /Subsanar solicitud #120/i }))
    fireEvent.change(screen.getByLabelText(/Respuesta a la observación/i), {
      target: { value: 'Intento de subsanación no autorizado' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar subsanación/i }))

    // Comprobar manejo 403
    await waitFor(() => {
      expect(
        screen.getByText(/su cuenta no cumple las condiciones para subsanar esta solicitud de revocación/i)
      ).toBeInTheDocument()
    })
    // TASK-103-FIX (O2): el 403 no se atribuye solo a la falta de autorización.
    expect(screen.queryByText(/Su cuenta no tiene autorización|solicítela a la administración/i)).not.toBeInTheDocument()
    expect(
      screen.queryByText(/Únicamente el usuario que registró originalmente la solicitud puede subsanarla/i)
    ).not.toBeInTheDocument()

    // No se presenta como fallo interno
    expect(screen.queryByText(/error interno/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/fallo interno/i)).not.toBeInTheDocument()

    // No muestra confirmación falsa de éxito
    expect(screen.queryByText(/Subsanación enviada — Solicitud #120/i)).not.toBeInTheDocument()

    // No altera el estado local de la solicitud (sigue OBSERVADA)
    expect(screen.getByText('Observada')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Subsanar solicitud #120/i })).toBeInTheDocument()
  })

  it('TASK-RBAC-07-FIX-02 (H4): maneja error HTTP 409 en subsanar conservando detalle RFC 7807, recargando trazabilidad y sin reenvío automático ni confirmación falsa', async () => {
    const SOLICITANTE_ID = '11111111-1111-4111-8111-111111111111'
    let traceCallCount = 0
    let subsanarPostCount = 0

    const solObservada: SolicitudCambio = {
      idSolicitudCambio: 130,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: SOLICITANTE_ID,
      idUsuarioValida: '22222222-2222-4222-8222-222222222222',
      idUsuarioObserva: '22222222-2222-4222-8222-222222222222',
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"motivo":"Cese de patrocinio"}',
      estadoSolicitud: 'OBSERVADA',
      fechaRegistro: '2026-11-25T08:00:00Z',
      fechaValidacion: '2026-11-25T09:00:00Z',
      fechaObservacion: '2026-11-25T09:00:00Z',
      motivoObservacion: 'Falta proveído',
      rondaRevision: 1,
      validadoresObservadores: ['22222222-2222-4222-8222-222222222222'],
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
        traceCallCount++
        return new Response(JSON.stringify([solObservada]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/asociaciones/5/solicitudes-revocacion/130/subsanar') && init?.method === 'POST') {
        subsanarPostCount++
        return new Response(
          JSON.stringify({
            status: 409,
            title: 'Conflict',
            detail: 'Conflicto de concurrencia: la solicitud ya fue modificada por otro usuario.',
          }),
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } }
        )
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    render(
      <AsociacionesPanel
        canConsult={true}
        canRequestRevocation={true}
        currentUserId={SOLICITANTE_ID}
      />
    )
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Subsanar solicitud #130/i })).toBeInTheDocument()
    })
    const traceCountBeforeSubsanar = traceCallCount

    // Iniciar subsanación y confirmar
    fireEvent.click(screen.getByRole('button', { name: /Subsanar solicitud #130/i }))
    fireEvent.change(screen.getByLabelText(/Respuesta a la observación/i), {
      target: { value: 'Subsanación que causará 409' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar subsanación/i }))

    // 1. Conserva y presenta detalle RFC 7807
    await waitFor(() => {
      expect(
        screen.getByText(/No se pudo registrar la subsanación porque la solicitud cambió/i)
      ).toBeInTheDocument()
    })
    expect(screen.queryByText(/Conflicto de concurrencia/i)).not.toBeInTheDocument()

    // 2. No duplica el envío automáticamente (exactamente 1 llamada POST)
    expect(subsanarPostCount).toBe(1)

    // 3. Recarga/actualiza trazabilidad tras 409
    expect(traceCallCount).toBeGreaterThan(traceCountBeforeSubsanar)

    // 4. No muestra confirmación falsa de subsanación
    expect(screen.queryByText(/Subsanación enviada — Solicitud #130/i)).not.toBeInTheDocument()

    // 5. La solicitud sigue en OBSERVADA y no se altera a subsanada
    expect(screen.getByText('Observada')).toBeInTheDocument()
  })
})
