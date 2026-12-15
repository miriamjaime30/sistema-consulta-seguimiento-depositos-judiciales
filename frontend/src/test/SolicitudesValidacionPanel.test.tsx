import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'
import { judicialService } from '../services/judicial.service'
import type { PageResponse } from '../types/api.types'
import type {
  AsociacionBeneficiario,
  SolicitudActuacion,
  SolicitudCambio,
} from '../types/expediente.types'

function makePageResponse(
  content: SolicitudCambio[],
  page = 0,
  size = 20,
  totalElements = content.length
): PageResponse<SolicitudCambio> {
  const totalPages = totalElements === 0 ? 0 : Math.ceil(totalElements / size)
  return {
    content,
    page,
    size,
    totalElements,
    totalPages,
    first: page === 0,
    last: totalPages === 0 || page >= totalPages - 1,
  }
}

function parseQueryParams(url: string): URLSearchParams {
  return new URL(url, 'http://localhost').searchParams
}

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
        const tipo = parseQueryParams(url).get('tipoCambio')
        const base = approved ? [] : tipo === 'REVOCACION_ASOCIACION' ? [pendingRevocacion] : [pendingRevocacion, pendingDeposito]
        return new Response(
          JSON.stringify(makePageResponse(base)),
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
      expect(screen.getByText(/Solicitud #91 aprobada; la asociación quedó revocada/i)).toBeInTheDocument()
      expect(screen.getByText('Revocado')).toBeInTheDocument()
    })
    expect(approved).toBe(true)
  })

  it('valida motivo obligatorio en Observar/Rechazar y procesa rechazo tras confirmación', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        return new Response(JSON.stringify(makePageResponse([pendingRevocacion])), {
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
        return new Response(JSON.stringify(makePageResponse([subsanadaPendiente])), {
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
        screen.getByText(/No se pudo completar la decisión porque no se cumplen las condiciones necesarias/i)
      ).toBeInTheDocument()
    })
    // TASK-103-CLEANUP-FIX: el 422 no se atribuye solo a las reglas de cuatro ojos.
    expect(screen.queryByText(/reglas de validación cuatro ojos/i)).not.toBeInTheDocument()
    // TASK-103: el texto del backend no se muestra.
    expect(screen.queryByText(/El solicitante no puede validar su propia solicitud/i)).not.toBeInTheDocument()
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
        return new Response(JSON.stringify(makePageResponse([])), {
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
    expect(screen.getByText(/Validador final/i)).toBeInTheDocument()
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
        return new Response(JSON.stringify(makePageResponse([pendingRevocacion])), {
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
    expect(screen.queryByText(/Validador final/i)).not.toBeInTheDocument()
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
    expect(screen.getByText(/Última actuación validadora/i)).toBeInTheDocument()
    expect(screen.getByText(/Fecha de última actuación/i)).toBeInTheDocument()
    expect(screen.getByText(/^Motivo de observación$/i)).toBeInTheDocument()
    expect(screen.getByText(/sin resolución definitiva/i)).toBeInTheDocument()
    expect(screen.queryByText(/Validador final/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Fecha de resolución final/i)).not.toBeInTheDocument()

    // 3. RECHAZADA: muestra Validador final, Fecha de resolución final y Motivo de rechazo
    fireEvent.change(screen.getByLabelText(/ID de Solicitud de Cambio/i), {
      target: { value: '81' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar detalle/i }))
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Detalle de Solicitud #81/i })).toBeInTheDocument()
    })
    expect(screen.getByText(/Validador final/i)).toBeInTheDocument()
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
        return new Response(JSON.stringify(makePageResponse([])), {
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
    expect(screen.getByText('Observación')).toBeInTheDocument()
    expect(screen.queryByText(/SOLICITUD_OBSERVADA/)).not.toBeInTheDocument()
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
    expect(screen.getByText(/Validador final/i)).toBeInTheDocument()
    expect(screen.getByText(/Plazo vencido sin subsanación/i)).toBeInTheDocument()
    expect(screen.getAllByText(/Falta adjuntar resolución judicial/i).length).toBeGreaterThanOrEqual(1)
  })

  it('FIX-03 contrato y navegación: primera página, intermedia, última, vacía y límites Anterior/Siguiente', async () => {
    const p0Item: SolicitudCambio = { ...pendingRevocacion, idSolicitudCambio: 201 }
    const p1Item: SolicitudCambio = { ...pendingRevocacion, idSolicitudCambio: 202 }
    const p2Item: SolicitudCambio = { ...pendingRevocacion, idSolicitudCambio: 203 }

    const requestedPages: Array<{ page: string | null; size: string | null }> = []
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        const sp = parseQueryParams(url)
        requestedPages.push({ page: sp.get('page'), size: sp.get('size') })
        const pageNum = Number(sp.get('page') ?? '0')
        const item = pageNum === 0 ? p0Item : pageNum === 1 ? p1Item : p2Item
        return new Response(JSON.stringify(makePageResponse([item], pageNum, 1, 3)), {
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
        canValidateRevocations={true}
        currentUserId={VALIDADOR_UUID}
        pageSize={1}
      />
    )

    // Primera página: Anterior deshabilitado, Siguiente habilitado
    await waitFor(() => expect(screen.getByText('#201')).toBeInTheDocument())
    expect(screen.getByText(/Página 1 de 3/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /^Anterior$/i })).toBeDisabled()
    expect(screen.getByRole('button', { name: /^Siguiente$/i })).toBeEnabled()

    // Página intermedia: ambos habilitados
    fireEvent.click(screen.getByRole('button', { name: /^Siguiente$/i }))
    await waitFor(() => expect(screen.getByText('#202')).toBeInTheDocument())
    expect(screen.getByText(/Página 2 de 3/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /^Anterior$/i })).toBeEnabled()
    expect(screen.getByRole('button', { name: /^Siguiente$/i })).toBeEnabled()

    // Última página: Anterior habilitado, Siguiente deshabilitado
    fireEvent.click(screen.getByRole('button', { name: /^Siguiente$/i }))
    await waitFor(() => expect(screen.getByText('#203')).toBeInTheDocument())
    expect(screen.getByText(/Página 3 de 3/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /^Anterior$/i })).toBeEnabled()
    expect(screen.getByRole('button', { name: /^Siguiente$/i })).toBeDisabled()

    // Volver con Anterior
    fireEvent.click(screen.getByRole('button', { name: /^Anterior$/i }))
    await waitFor(() => expect(screen.getByText('#202')).toBeInTheDocument())

    expect(requestedPages).toEqual([
      { page: '0', size: '1' },
      { page: '1', size: '1' },
      { page: '2', size: '1' },
      { page: '1', size: '1' },
    ])
  })

  it('FIX-03 filtro onlyRevocations y authority ASOCIACION_REVOCAR_VALIDAR: reinicia page=0, omite tipoCambio al desactivar y protege actor sin authority', async () => {
    const calls: Array<{ page: string | null; tipoCambio: string | null }> = []
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        const sp = parseQueryParams(url)
        const pageNum = Number(sp.get('page') ?? '0')
        const tipo = sp.get('tipoCambio')
        calls.push({ page: sp.get('page'), tipoCambio: tipo })
        if (tipo === 'REVOCACION_ASOCIACION') {
          const item = pageNum === 0 ? { ...pendingRevocacion, idSolicitudCambio: 301 } : { ...pendingRevocacion, idSolicitudCambio: 302 }
          return new Response(JSON.stringify(makePageResponse([item], pageNum, 1, 2)), {
            status: 200,
            headers: { 'Content-Type': 'application/json' },
          })
        }
        return new Response(JSON.stringify(makePageResponse([pendingRevocacion, pendingDeposito], pageNum, 1, 2)), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    const view = render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        canValidateRevocations={true}
        currentUserId={VALIDADOR_UUID}
        pageSize={1}
      />
    )

    await waitFor(() => expect(screen.getByText('#301')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /^Siguiente$/i }))
    await waitFor(() => expect(screen.getByText('#302')).toBeInTheDocument())

    // Desactivar checkbox desde página 1 -> reinicia page=0, limpia fila previa (#302) y omite tipoCambio
    const checkbox = screen.getByRole('checkbox', { name: /Mostrar solo revocaciones/i })
    fireEvent.click(checkbox)
    expect(screen.queryByText('#302')).not.toBeInTheDocument()

    await waitFor(() => expect(screen.getByText('#92')).toBeInTheDocument())
    expect(calls[0]).toEqual({ page: '0', tipoCambio: 'REVOCACION_ASOCIACION' })
    expect(calls[1]).toEqual({ page: '1', tipoCambio: 'REVOCACION_ASOCIACION' })
    expect(calls[2]).toEqual({ page: '0', tipoCambio: null })
    view.unmount()

    // Actor SIN authority ASOCIACION_REVOCAR_VALIDAR: no envía tipoCambio=REVOCACION_ASOCIACION por defecto y checkbox queda deshabilitado
    sessionStorage.setItem(
      AUTH_TOKEN_STORAGE_KEY,
      makeJwt({
        sub: VALIDADOR_UUID,
        username: 'validador.depositos',
        roles: ['PERSONAL_VALIDADOR'],
        authorities: ['DEPOSITO_VALIDAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })
    )
    calls.length = 0
    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        currentUserId={VALIDADOR_UUID}
      />
    )
    await waitFor(() => expect(screen.getByText('#92')).toBeInTheDocument())
    expect(calls).toEqual([{ page: '0', tipoCambio: null }])
    const disabledCheckbox = screen.getByRole('checkbox', { name: /Mostrar solo revocaciones/i })
    expect(disabledCheckbox).not.toBeChecked()
    expect(disabledCheckbox).toBeDisabled()
  })

  it('FIX-03 recuperación de página vacía: al aprobar último elemento de page=1 vuelve a totalPages-1 (page=0) sin bucle cuando queda vacía', async () => {
    const p0Item: SolicitudCambio = { ...pendingRevocacion, idSolicitudCambio: 401 }
    const p1Item: SolicitudCambio = { ...pendingRevocacion, idSolicitudCambio: 402 }
    let itemsP1 = [p1Item]
    let itemsP0 = [p0Item]
    const pendingPagesFetched: number[] = []

    globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      const method = (init?.method ?? 'GET').toUpperCase()
      if (url.includes('/solicitudes-cambio/pendientes')) {
        const pageNum = Number(parseQueryParams(url).get('page') ?? '0')
        pendingPagesFetched.push(pageNum)
        const total = itemsP0.length + itemsP1.length
        const content = pageNum === 0 ? itemsP0 : itemsP1
        const totalPages = total === 0 ? 0 : Math.ceil(total / 1)
        return new Response(
          JSON.stringify({
            content,
            page: pageNum,
            size: 1,
            totalElements: total,
            totalPages,
            first: pageNum === 0,
            last: totalPages === 0 || pageNum >= totalPages - 1,
          } satisfies PageResponse<SolicitudCambio>),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      if (url.endsWith('/solicitudes-cambio/402') && method === 'GET') {
        return new Response(JSON.stringify(p1Item), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.endsWith('/solicitudes-cambio/402/aprobar') && method === 'POST') {
        itemsP1 = []
        return new Response(
          JSON.stringify({ ...p1Item, estadoSolicitud: 'APROBADA', idUsuarioValida: VALIDADOR_UUID }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        canValidateRevocations={true}
        currentUserId={VALIDADOR_UUID}
        pageSize={1}
      />
    )

    await waitFor(() => expect(screen.getByText('#401')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /^Siguiente$/i }))
    await waitFor(() => expect(screen.getByText('#402')).toBeInTheDocument())

    // Aprobar el único elemento de page=1
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #402/i }))
    await waitFor(() => expect(screen.getByRole('button', { name: /Aprobar solicitud #402/i })).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #402/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))

    // Debe recuperar automáticamente a page=0 y mostrar #401 en lugar de pantalla vacía falsa
    await waitFor(() => {
      expect(screen.getByText('#401')).toBeInTheDocument()
      expect(screen.getByText(/Página 1 de 1/i)).toBeInTheDocument()
    })
    expect(pendingPagesFetched).toEqual([0, 1, 1, 0])

    // Si totalElements === 0 en respuesta posterior, no entra en bucle
    itemsP0 = []
    fireEvent.click(screen.getByRole('button', { name: /Actualizar bandeja/i }))
    await waitFor(() => expect(screen.getByText(/No hay solicitudes pendientes/i)).toBeInTheDocument())
    expect(pendingPagesFetched).toEqual([0, 1, 1, 0, 0])
  })

  it('FIX-03 concurrencia: descarta respuesta lenta obsoleta, no muestra AbortError como fallo y aborta al desmontar', async () => {
    let resolveSlowFirst: ((resp: Response) => void) | null = null
    const capturedSignals: Array<AbortSignal | undefined> = []

    globalThis.fetch = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        capturedSignals.push(init?.signal)
        const sp = parseQueryParams(url)
        const tipo = sp.get('tipoCambio')
        if (tipo === 'REVOCACION_ASOCIACION' && capturedSignals.length === 1) {
          // Primera petición lenta: se resolverá tarde con datos viejos
          return new Promise<Response>((resolve) => {
            resolveSlowFirst = resolve
          })
        }
        if (tipo === null && capturedSignals.length === 2) {
          // Segunda petición (filtro desactivado): responde rápido con #92
          return Promise.resolve(
            new Response(JSON.stringify(makePageResponse([pendingDeposito])), {
              status: 200,
              headers: { 'Content-Type': 'application/json' },
            })
          )
        }
        // Tercera petición pendiente al desmontar
        return new Promise<Response>(() => {
          // queda pendiente para probar abort en unmount
        })
      }
      return Promise.resolve(new Response('{}', { status: 404 }))
    }) as typeof fetch

    const view = render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        canValidateRevocations={true}
        currentUserId={VALIDADOR_UUID}
      />
    )

    // Mientras la primera petición está en vuelo, cambiar filtro rápidamente
    await waitFor(() => expect(capturedSignals).toHaveLength(1))
    const checkbox = screen.getByRole('checkbox', { name: /Mostrar solo revocaciones/i })
    fireEvent.click(checkbox)

    await waitFor(() => expect(screen.getByText('#92')).toBeInTheDocument())
    expect(capturedSignals[0]?.aborted).toBe(true)

    // Ahora llega la respuesta obsoleta de la primera petición: NO debe sobrescribir #92 ni mostrar error
    resolveSlowFirst?.(
      new Response(JSON.stringify(makePageResponse([pendingRevocacion])), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    )
    await Promise.resolve()
    expect(screen.getByText('#92')).toBeInTheDocument()
    expect(screen.queryByText('#91')).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()

    // Lanzar otra consulta y desmontar mientras está en vuelo: aborta signal limpiamente
    fireEvent.click(screen.getByRole('button', { name: /Actualizar bandeja/i }))
    await waitFor(() => expect(capturedSignals).toHaveLength(3))
    expect(capturedSignals[2]?.aborted).toBe(false)
    view.unmount()
    expect(capturedSignals[2]?.aborted).toBe(true)
  })

  it('FIX-03 regresión HTTP 403 en bandeja o aprobación y contrato judicialService.listarSolicitudesPendientes', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/solicitudes-cambio/pendientes')) {
        return new Response(
          JSON.stringify({
            type: 'https://pj.ayacucho.gob.pe/errors/forbidden',
            title: 'Acceso denegado',
            status: 403,
            detail: 'No tiene permiso para realizar esta operación',
          }),
          { status: 403, headers: { 'Content-Type': 'application/problem+json' } }
        )
      }
      return new Response('{}', { status: 404 })
    })
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        canValidateRevocations={true}
        currentUserId={VALIDADOR_UUID}
      />
    )

    await waitFor(() => {
      expect(
        screen.getByText(/Su cuenta no tiene autorización para consultar la bandeja de solicitudes/i)
      ).toBeInTheDocument()
    })
    expect(screen.queryByText(/No tiene permiso para realizar esta operación/i)).not.toBeInTheDocument()

    // Verificar serialización de parámetros y propagación de AbortSignal en judicialService
    const controller = new AbortController()
    globalThis.fetch = vi.fn(async () =>
      new Response(JSON.stringify(makePageResponse([pendingRevocacion], 2, 10, 21)), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    ) as typeof fetch

    const pageResp = await judicialService.listarSolicitudesPendientes({
      page: 2,
      size: 10,
      signal: controller.signal,
    })
    expect(pageResp.content).toHaveLength(1)
    expect(pageResp.page).toBe(2)
    expect(pageResp.totalElements).toBe(21)

    const [calledUrl, calledInit] = (globalThis.fetch as ReturnType<typeof vi.fn>).mock.calls[0] as [
      string,
      RequestInit,
    ]
    const sp = parseQueryParams(calledUrl)
    expect(sp.get('page')).toBe('2')
    expect(sp.get('size')).toBe('10')
    expect(sp.has('tipoCambio')).toBe(false)
    expect(calledInit.signal).toBe(controller.signal)
  })
})
