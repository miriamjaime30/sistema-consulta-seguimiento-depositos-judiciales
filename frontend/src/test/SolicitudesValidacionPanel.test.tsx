import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'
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

const SOLICITANTE_UUID = '11111111-1111-4111-8111-111111111111'
const VALIDADOR_UUID = '22222222-2222-4222-8222-222222222222'

const pendingRevocacion: SolicitudCambio = {
  idSolicitudCambio: 91,
  idDeposito: null,
  idExpediente: 20,
  idRelacion: 5,
  idUsuarioRegistra: SOLICITANTE_UUID,
  idUsuarioValida: null,
  tipoCambio: 'REVOCACION_ASOCIACION',
  datosPropuestos: '{"accion":"REVOCACION_ASOCIACION","estadoAsociacion":"REVOCADO","autorizado":false,"motivo":"Mandato judicial N° 08"}',
  estadoSolicitud: 'PENDIENTE',
  fechaRegistro: '2026-11-25T10:30:00Z',
  fechaValidacion: null,
  motivoObservacion: null,
}

const pendingDeposito: SolicitudCambio = {
  idSolicitudCambio: 92,
  idDeposito: 101,
  idExpediente: 20,
  idRelacion: null,
  idUsuarioRegistra: SOLICITANTE_UUID,
  idUsuarioValida: null,
  tipoCambio: 'MODIFICACION_DEPOSITO',
  datosPropuestos: '{"motivo":"Actualización de monto"}',
  estadoSolicitud: 'PENDIENTE',
  fechaRegistro: '2026-11-25T11:00:00Z',
  fechaValidacion: null,
  motivoObservacion: null,
}

const linkedAsocActivo: AsociacionBeneficiario = {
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
  idUsuarioRegistra: SOLICITANTE_UUID,
  idUsuarioRevoca: null,
  idSolicitudRevocacion: null,
}

describe('SolicitudesValidacionPanel — Bandeja Cuatro Ojos', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    sessionStorage.setItem(
      AUTH_TOKEN_STORAGE_KEY,
      makeJwt({
        sub: VALIDADOR_UUID,
        username: 'validador.pj',
        roles: ['PERSONAL_VALIDADOR'],
        authorities: ['ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_VALIDAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })
    )
  })

  it('lista pendientes, filtra revocaciones, carga detalle y aprueba tras confirmación actualizando asociación a REVOCADO', async () => {
    let approved = false
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        return new Response(
          JSON.stringify(approved ? [] : [pendingRevocacion, pendingDeposito]),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      if (url.endsWith('/solicitudes-cambio/91') && (!init?.method || init.method === 'GET')) {
        return new Response(JSON.stringify(pendingRevocacion), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/asociaciones/5')) {
        return new Response(
          JSON.stringify(
            approved
              ? { ...linkedAsocActivo, estadoAsociacion: 'REVOCADO', autorizado: false, idSolicitudRevocacion: 91 }
              : linkedAsocActivo
          ),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      if (url.endsWith('/solicitudes-cambio/91/aprobar') && init?.method === 'POST') {
        approved = true
        return new Response(
          JSON.stringify({
            ...pendingRevocacion,
            estadoSolicitud: 'APROBADA',
            idUsuarioValida: VALIDADOR_UUID,
            fechaValidacion: '2026-11-25T12:00:00Z',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      return new Response('{}', { status: 404 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={true}
        currentUserId={VALIDADOR_UUID}
      />
    )

    expect(screen.getByText(/Cargando solicitudes pendientes/i)).toBeInTheDocument()

    await waitFor(() => {
      expect(screen.getByText('#91')).toBeInTheDocument()
    })

    // Con el filtro activo por defecto, solo muestra REVOCACION_ASOCIACION (#91) y oculta #92
    expect(screen.queryByText('#92')).not.toBeInTheDocument()

    // Abrir detalle
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #91/i }))

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Detalle de Solicitud #91/i })).toBeInTheDocument()
      expect(screen.getByText(/Estado actual de la Asociación #5/i)).toBeInTheDocument()
    })

    // Aprobar exige diálogo de confirmación
    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #91/i }))
    expect(screen.getByRole('heading', { name: /Confirmar aprobación — Solicitud #91/i })).toBeInTheDocument()
    expect(approved).toBe(false)

    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud #91 aprobada y aplicada atómicamente/i)).toBeInTheDocument()
      expect(screen.getByText('REVOCADO')).toBeInTheDocument()
    })
    expect(approved).toBe(true)
  })

  it('valida motivo obligatorio en Observar/Rechazar y procesa rechazo tras confirmación', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        return new Response(JSON.stringify([pendingRevocacion]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/91') && (!init?.method || init.method === 'GET')) {
        return new Response(JSON.stringify(pendingRevocacion), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/91/rechazar') && init?.method === 'POST') {
        return new Response(
          JSON.stringify({
            ...pendingRevocacion,
            estadoSolicitud: 'RECHAZADA',
            idUsuarioValida: VALIDADOR_UUID,
            motivoObservacion: 'Resolución incorrecta',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      return new Response('{}', { status: 404 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        currentUserId={VALIDADOR_UUID}
      />
    )

    await waitFor(() => expect(screen.getByText('#91')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #91/i }))
    await waitFor(() => expect(screen.getByRole('heading', { name: /Detalle de Solicitud #91/i })).toBeInTheDocument())

    // Intentar rechazar sin motivo bloquea envío
    fireEvent.click(screen.getByRole('button', { name: /Rechazar solicitud #91/i }))
    expect(screen.getByText(/Debe ingresar el motivo de la observación o rechazo/i)).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: /Confirmar rechazo/i })).not.toBeInTheDocument()

    // Llenar motivo y confirmar rechazo
    fireEvent.change(screen.getByLabelText(/Motivo de observación o rechazo/i), {
      target: { value: 'Resolución incorrecta' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Rechazar solicitud #91/i }))
    expect(screen.getByRole('heading', { name: /Confirmar rechazo — Solicitud #91/i })).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: /Confirmar rechazo/i }))
    await waitFor(() => {
      expect(screen.getByText(/rechazada definitivamente sin revocar la asociación/i)).toBeInTheDocument()
    })

    // Una vez RECHAZADA desaparecen botones de aprobar/observar/rechazar
    expect(screen.queryByRole('button', { name: /Aprobar solicitud #91/i })).not.toBeInTheDocument()
  })

  it('bloquea visualmente autoaprobación y aprobación por observador previo, y maneja HTTP 422 RFC 7807 del servidor', async () => {
    const observadorPrevioUuid = '33333333-3333-4333-8333-333333333333'
    const subsanadaPendiente: SolicitudCambio = {
      ...pendingRevocacion,
      idSolicitudCambio: 91,
      idUsuarioObserva: observadorPrevioUuid,
      fechaObservacion: '2026-11-25T11:00:00Z',
      motivoObservacion: 'Falta firma en proveído',
      idUsuarioSubsana: SOLICITANTE_UUID,
      fechaSubsanacion: '2026-11-25T11:20:00Z',
      respuestaSubsanacion: 'Se adjunta proveído firmado',
      rondaRevision: 2,
      validadoresObservadores: [observadorPrevioUuid],
    }

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        return new Response(JSON.stringify([subsanadaPendiente]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/91') && (!init?.method || init.method === 'GET')) {
        return new Response(JSON.stringify(subsanadaPendiente), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/91/actuaciones')) {
        return new Response(JSON.stringify([]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/91/aprobar') && init?.method === 'POST') {
        return new Response(
          JSON.stringify({
            type: 'about:blank',
            title: 'Unprocessable Entity',
            status: 422,
            detail: 'El solicitante no puede validar su propia solicitud (cuatro ojos).',
          }),
          { status: 422, headers: { 'Content-Type': 'application/problem+json' } }
        )
      }
      return new Response('{}', { status: 404 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    // 1. Bloqueo visual cuando currentUserId coincide con el solicitante original
    const viewSelf = render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        currentUserId={SOLICITANTE_UUID}
      />
    )
    await waitFor(() => expect(screen.getByText(/Propia \(no autoaprobable\)/i)).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #91/i }))
    await waitFor(() => expect(screen.getByText(/Restricción cuatro ojos/i)).toBeInTheDocument())
    expect(screen.getByRole('button', { name: /Aprobar solicitud #91/i })).toBeDisabled()
    viewSelf.unmount()

    // 2. Bloqueo visual cuando currentUserId es un observador previo
    const viewObserver = render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        currentUserId={observadorPrevioUuid}
      />
    )
    await waitFor(() => expect(screen.getByText('#91')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #91/i }))
    await waitFor(() => {
      expect(screen.getByText(/Separación de validadores — observador previo/i)).toBeInTheDocument()
    })
    expect(screen.getByRole('button', { name: /Aprobar solicitud #91/i })).toBeDisabled()
    viewObserver.unmount()

    // 3. Defensa del servidor: aunque el cliente intente aprobar (sin currentUserId en sesión), 422 se muestra sin falsificar éxito
    render(<SolicitudesValidacionPanel canValidate={true} canConsultAsociaciones={false} />)
    await waitFor(() => expect(screen.getByText('#91')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #91/i }))
    await waitFor(() => expect(screen.getByRole('button', { name: /Aprobar solicitud #91/i })).toBeEnabled())

    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #91/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))

    await waitFor(() => {
      expect(
        screen.getByText(/El solicitante no puede validar su propia solicitud \(cuatro ojos\)/i)
      ).toBeInTheDocument()
    })
    expect(screen.queryByText(/aprobada y aplicada/i)).not.toBeInTheDocument()
  })

  it('consulta solicitud ya resuelta (APROBADA) por ID e impide nuevas acciones', async () => {
    const resolvedSolicitud: SolicitudCambio = {
      ...pendingRevocacion,
      idSolicitudCambio: 77,
      estadoSolicitud: 'APROBADA',
      idUsuarioValida: VALIDADOR_UUID,
      fechaValidacion: '2026-11-20T09:00:00Z',
    }

    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        return new Response(JSON.stringify([]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/77')) {
        return new Response(JSON.stringify(resolvedSolicitud), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        currentUserId={VALIDADOR_UUID}
      />
    )

    await waitFor(() => {
      expect(screen.getByText(/No hay solicitudes pendientes/i)).toBeInTheDocument()
    })

    fireEvent.change(screen.getByLabelText(/ID de Solicitud de Cambio/i), {
      target: { value: '77' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar detalle/i }))

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Detalle de Solicitud #77/i })).toBeInTheDocument()
    })

    expect(screen.getByText(/no admite nuevas decisiones/i)).toBeInTheDocument()
    expect(screen.getByText(/Validador final \(UUID\)/i)).toBeInTheDocument()
    expect(screen.getByText(/Fecha de resolución final/i)).toBeInTheDocument()
    expect(screen.queryByText(/Última actuación validadora/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Aprobar solicitud/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Observar solicitud/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Rechazar solicitud/i })).not.toBeInTheDocument()
  })

  it('D2: distingue etiquetas de última actuación en OBSERVADA, resolución final en RECHAZADA y ausencia en PENDIENTE', async () => {
    const observadaSol: SolicitudCambio = {
      ...pendingRevocacion,
      idSolicitudCambio: 80,
      estadoSolicitud: 'OBSERVADA',
      idUsuarioValida: VALIDADOR_UUID,
      fechaValidacion: '2026-11-24T14:00:00Z',
      motivoObservacion: 'Adjuntar resolución firmada',
    }
    const rechazadaSol: SolicitudCambio = {
      ...pendingRevocacion,
      idSolicitudCambio: 81,
      estadoSolicitud: 'RECHAZADA',
      idUsuarioValida: VALIDADOR_UUID,
      fechaValidacion: '2026-11-24T16:00:00Z',
      motivoObservacion: 'Expediente no corresponde',
    }

    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        return new Response(JSON.stringify([pendingRevocacion]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/91')) {
        return new Response(JSON.stringify(pendingRevocacion), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/80')) {
        return new Response(JSON.stringify(observadaSol), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/81')) {
        return new Response(JSON.stringify(rechazadaSol), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        currentUserId={VALIDADOR_UUID}
      />
    )

    // 1. PENDIENTE: no atribuye validador final ni última actuación
    await waitFor(() => expect(screen.getByText('#91')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #91/i }))
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Detalle de Solicitud #91/i })).toBeInTheDocument()
    })
    expect(screen.queryByText(/Validador final \(UUID\)/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Última actuación validadora/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Fecha de resolución final/i)).not.toBeInTheDocument()

    // 2. OBSERVADA: muestra última actuación validadora, NUNCA validador final
    fireEvent.change(screen.getByLabelText(/ID de Solicitud de Cambio/i), {
      target: { value: '80' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar detalle/i }))
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Detalle de Solicitud #80/i })).toBeInTheDocument()
    })
    expect(screen.getByText(/Última actuación validadora \(UUID\)/i)).toBeInTheDocument()
    expect(screen.getByText(/Fecha de última actuación/i)).toBeInTheDocument()
    expect(screen.getByText(/^Motivo de observación$/i)).toBeInTheDocument()
    expect(screen.getByText(/sin resolución definitiva/i)).toBeInTheDocument()
    expect(screen.queryByText(/Validador final \(UUID\)/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Fecha de resolución final/i)).not.toBeInTheDocument()

    // 3. RECHAZADA: muestra Validador final, Fecha de resolución final y Motivo de rechazo
    fireEvent.change(screen.getByLabelText(/ID de Solicitud de Cambio/i), {
      target: { value: '81' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar detalle/i }))
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Detalle de Solicitud #81/i })).toBeInTheDocument()
    })
    expect(screen.getByText(/Validador final \(UUID\)/i)).toBeInTheDocument()
    expect(screen.getByText(/Fecha de resolución final/i)).toBeInTheDocument()
    expect(screen.getByText(/^Motivo de rechazo$/i)).toBeInTheDocument()
    expect(screen.queryByText(/Última actuación validadora/i)).not.toBeInTheDocument()
  })

  it('TASK-RBAC-07: muestra historial de actuaciones, permite rechazar OBSERVADA con motivo obligatorio y bloquea aprobación directa', async () => {
    const otroValidador = '44444444-4444-4444-8444-444444444444'
    let currentSol: SolicitudCambio = {
      ...pendingRevocacion,
      idSolicitudCambio: 85,
      estadoSolicitud: 'OBSERVADA',
      idUsuarioValida: VALIDADOR_UUID,
      fechaValidacion: '2026-11-24T14:00:00Z',
      idUsuarioObserva: VALIDADOR_UUID,
      fechaObservacion: '2026-11-24T14:00:00Z',
      motivoObservacion: 'Falta adjuntar resolución judicial',
      validadoresObservadores: [VALIDADOR_UUID],
      rondaRevision: 1,
    }
    const actuacionesMock: SolicitudActuacion[] = [
      {
        idActuacion: 1,
        idSolicitudCambio: 85,
        idUsuario: SOLICITANTE_UUID,
        accion: 'SOLICITUD_REGISTRADA',
        tipoActuacion: 'REGISTRO',
        estadoAnterior: null,
        estadoNuevo: 'PENDIENTE',
        rondaRevision: 1,
        fechaActuacion: '2026-11-24T10:00:00Z',
      },
      {
        idActuacion: 2,
        idSolicitudCambio: 85,
        idUsuario: VALIDADOR_UUID,
        accion: 'SOLICITUD_OBSERVADA',
        tipoActuacion: 'OBSERVACION',
        estadoAnterior: 'PENDIENTE',
        estadoNuevo: 'OBSERVADA',
        rondaRevision: 1,
        motivoObservacion: 'Falta adjuntar resolución judicial',
        fechaActuacion: '2026-11-24T14:00:00Z',
      },
    ]

    globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        return new Response(JSON.stringify([]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/85') && (!init?.method || init.method === 'GET')) {
        return new Response(JSON.stringify(currentSol), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/85/actuaciones')) {
        return new Response(JSON.stringify(actuacionesMock), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/85/rechazar') && init?.method === 'POST') {
        currentSol = {
          ...currentSol,
          estadoSolicitud: 'RECHAZADA',
          idUsuarioValida: otroValidador,
          fechaValidacion: '2026-11-25T09:00:00Z',
          motivoResolucion: 'Plazo vencido sin subsanación',
        }
        return new Response(JSON.stringify(currentSol), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        currentUserId={otroValidador}
      />
    )

    await waitFor(() => expect(screen.getByText(/No hay solicitudes pendientes/i)).toBeInTheDocument())
    fireEvent.change(screen.getByLabelText(/ID de Solicitud de Cambio/i), {
      target: { value: '85' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar detalle/i }))

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Detalle de Solicitud #85/i })).toBeInTheDocument()
    })
    expect(screen.getByText(/Historial de observaciones, subsanaciones y actuaciones \(2\)/i)).toBeInTheDocument()
    expect(screen.getByText(/SOLICITUD_OBSERVADA/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Aprobar solicitud #85/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Observar solicitud #85/i })).not.toBeInTheDocument()

    // Sin motivo no permite rechazar
    fireEvent.click(screen.getByRole('button', { name: /Rechazar solicitud #85/i }))
    expect(screen.getByText(/Debe ingresar el motivo de la observación o rechazo/i)).toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/Motivo de rechazo definitivo/i), {
      target: { value: 'Plazo vencido sin subsanación' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Rechazar solicitud #85/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar rechazo/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud #85 rechazada definitivamente sin revocar la asociación/i)).toBeInTheDocument()
    })
    expect(screen.getByText(/Validador final \(UUID\)/i)).toBeInTheDocument()
    expect(screen.getByText(/Plazo vencido sin subsanación/i)).toBeInTheDocument()
    expect(screen.getAllByText(/Falta adjuntar resolución judicial/i).length).toBeGreaterThanOrEqual(1)
  })
})
