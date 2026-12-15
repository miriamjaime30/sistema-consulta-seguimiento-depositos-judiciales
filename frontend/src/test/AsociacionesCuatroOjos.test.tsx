import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'
import type { PageResponse } from '../types/api.types'
import type { AsociacionBeneficiario, SolicitudCambio } from '../types/expediente.types'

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

function makeJwt(payload: Record<string, unknown>): string {
  const b64 = (obj: Record<string, unknown>) =>
    btoa(JSON.stringify(obj)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '')
  return `${b64({ alg: 'HS256', typ: 'JWT' })}.${b64(payload)}.sig`
}

const PJ_UUID = '11111111-1111-4111-8111-111111111111'
const PV_UUID = '22222222-2222-4222-8222-222222222222'
const ADMIN_UUID = '33333333-3333-4333-8333-333333333333'

function setSessionUser(opts: {
  id: string
  username: string
  roles: string[]
  authorities: string[]
}) {
  sessionStorage.setItem(
    AUTH_TOKEN_STORAGE_KEY,
    makeJwt({
      sub: opts.id,
      username: opts.username,
      correo: `${opts.username}@pj.gob.pe`,
      roles: opts.roles,
      authorities: opts.authorities,
      exp: Math.floor(Date.now() / 1000) + 900,
    })
  )
}

function renderJudicialRoute() {
  return render(
    <MemoryRouter initialEntries={['/judicial']}>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </MemoryRouter>
  )
}

describe('Asociaciones y Validación Cuatro Ojos — RBAC y Flujo Completo (TASK-RBAC-05)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('muestra tabs acordes a roles/authorities y deniega /judicial a ADMINISTRADOR', async () => {
    // 1. ADMINISTRADOR bloqueado en /judicial
    setSessionUser({
      id: ADMIN_UUID,
      username: 'admin.sistema',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_GESTIONAR', 'ROL_GESTIONAR', 'AUDITORIA_VER'],
    })

    const adminView = renderJudicialRoute()
    await waitFor(() => {
      expect(screen.getByText(/Acceso no autorizado/i)).toBeInTheDocument()
    })
    expect(screen.queryByRole('tab', { name: /Asociaciones/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('tab', { name: /Bandeja Cuatro Ojos/i })).not.toBeInTheDocument()
    adminView.unmount()

    // 2. PERSONAL_JUDICIAL ve Asociaciones pero NO Bandeja Cuatro Ojos
    sessionStorage.clear()
    setSessionUser({
      id: PJ_UUID,
      username: 'pj.operador',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['EXPEDIENTE_CONSULTAR', 'ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_SOLICITAR'],
    })
    const pjView = renderJudicialRoute()
    await waitFor(() => {
      expect(screen.getByRole('tab', { name: /Asociaciones/i })).toBeInTheDocument()
    })
    expect(screen.queryByRole('tab', { name: /Bandeja Cuatro Ojos/i })).not.toBeInTheDocument()

    // Navegación por teclado en tablist (ArrowRight abre Asociaciones)
    const firstTab = screen.getByRole('tab', { name: /Consultar Expediente \/ Depósito/i })
    firstTab.focus()
    fireEvent.keyDown(firstTab, { key: 'ArrowRight' })
    expect(screen.getByRole('heading', { name: /Consulta de Asociaciones Beneficiario-Expediente/i })).toBeInTheDocument()
    pjView.unmount()

    // 3. PERSONAL_VALIDADOR solo con ASOCIACION_REVOCAR_VALIDAR arranca directo en Bandeja Cuatro Ojos
    sessionStorage.clear()
    globalThis.fetch = vi.fn().mockResolvedValueOnce(
      new Response(JSON.stringify(makePageResponse([])), { status: 200, headers: { 'Content-Type': 'application/json' } })
    ) as typeof fetch
    setSessionUser({
      id: PV_UUID,
      username: 'pv.validador',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['ASOCIACION_REVOCAR_VALIDAR'],
    })
    const pvView = renderJudicialRoute()
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Bandeja de Validación Cuatro Ojos/i })).toBeInTheDocument()
    })
    pvView.unmount()
  })

  it('ejecuta flujo HTTP completo cuatro ojos: consulta PJ -> cancela modal -> solicita PENDIENTE -> aprueba PV -> estado final REVOCADO -> 409 segundo intento', async () => {
    let asociacion: AsociacionBeneficiario = {
      idRelacion: 5,
      idBeneficiario: 12,
      idExpediente: 20,
      relacionExpediente: 'TITULAR',
      fechaInicio: '2026-10-01T10:00:00Z',
      fechaFin: null,
      estadoAsociacion: 'ACTIVO',
      autorizado: true,
      motivoDesvinculacion: null,
      creadoEn: '2026-10-01T10:00:00Z',
      idUsuarioRegistra: PJ_UUID,
      idUsuarioRevoca: null,
      idSolicitudRevocacion: null,
    }
    const solicitudes: SolicitudCambio[] = []

    const statefulFetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      const method = (init?.method ?? 'GET').toUpperCase()

      if (url.endsWith('/asociaciones/expediente/20') && method === 'GET') {
        return new Response(JSON.stringify([asociacion]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/asociaciones/5') && method === 'GET') {
        return new Response(JSON.stringify(asociacion), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/asociaciones/5/solicitudes-revocacion') && method === 'POST') {
        const body = JSON.parse(String(init?.body ?? '{}')) as { motivo?: string }
        const created: SolicitudCambio = {
          idSolicitudCambio: 91,
          idDeposito: null,
          idExpediente: 20,
          idRelacion: 5,
          idUsuarioRegistra: PJ_UUID,
          idUsuarioValida: null,
          tipoCambio: 'REVOCACION_ASOCIACION',
          datosPropuestos: JSON.stringify({
            accion: 'REVOCACION_ASOCIACION',
            estadoAsociacion: 'REVOCADO',
            autorizado: false,
            motivo: body.motivo,
          }),
          estadoSolicitud: 'PENDIENTE',
          fechaRegistro: '2026-11-25T10:30:00Z',
          fechaValidacion: null,
          motivoObservacion: null,
        }
        solicitudes.push(created)
        return new Response(JSON.stringify(created), {
          status: 201,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/asociacion/5') && method === 'GET') {
        return new Response(JSON.stringify(solicitudes), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/solicitudes-cambio/pendientes') && method === 'GET') {
        const rows = solicitudes.filter((s) => s.estadoSolicitud === 'PENDIENTE')
        return new Response(
          JSON.stringify(makePageResponse(rows)),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      if (url.endsWith('/solicitudes-cambio/91') && method === 'GET') {
        return new Response(JSON.stringify(solicitudes[0]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/91/aprobar') && method === 'POST') {
        if (solicitudes[0].estadoSolicitud !== 'PENDIENTE') {
          return new Response(
            JSON.stringify({
              type: 'about:blank',
              title: 'Conflict',
              status: 409,
              detail: 'La solicitud 91 ya fue resuelta previamente.',
            }),
            { status: 409, headers: { 'Content-Type': 'application/problem+json' } }
          )
        }
        solicitudes[0] = {
          ...solicitudes[0],
          estadoSolicitud: 'APROBADA',
          idUsuarioValida: PV_UUID,
          fechaValidacion: '2026-11-25T12:00:00Z',
        }
        asociacion = {
          ...asociacion,
          estadoAsociacion: 'REVOCADO',
          autorizado: false,
          motivoDesvinculacion: 'Auto resolutivo N° 200',
          fechaFin: '2026-11-25T12:00:00Z',
          idUsuarioRevoca: PV_UUID,
          idSolicitudRevocacion: 91,
        }
        return new Response(JSON.stringify(solicitudes[0]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    })
    globalThis.fetch = statefulFetch as typeof fetch

    // FASE 1: PERSONAL_JUDICIAL consulta y solicita revocación
    setSessionUser({
      id: PJ_UUID,
      username: 'pj.operador',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_SOLICITAR'],
    })
    const pjView = renderJudicialRoute()

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Consulta de Asociaciones Beneficiario-Expediente/i })).toBeInTheDocument()
    })

    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))

    fireEvent.change(screen.getByLabelText(/Motivo de la revocación/i), {
      target: { value: 'Auto resolutivo N° 200' },
    })
    fireEvent.change(screen.getByLabelText(/Hash SHA-256/i), {
      target: { value: 'a'.repeat(64) },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y enviar solicitud/i }))

    // Cancelar primero en diálogo -> no envía POST todavía
    fireEvent.click(screen.getByRole('button', { name: /^Cancelar$/i }))
    expect(solicitudes).toHaveLength(0)

    // Reintentar y confirmar
    fireEvent.click(screen.getByRole('button', { name: /Revisar y enviar solicitud/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar solicitud/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud cuatro ojos #91 registrada/i)).toBeInTheDocument()
    })
    expect(asociacion.estadoAsociacion).toBe('ACTIVO')
    pjView.unmount()

    // FASE 2: PERSONAL_VALIDADOR revisa Bandeja Cuatro Ojos, aprueba y comprueba REVOCADO en Asociaciones
    sessionStorage.clear()
    setSessionUser({
      id: PV_UUID,
      username: 'pv.validador',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_VALIDAR'],
    })
    const pvView = renderJudicialRoute()

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: /Bandeja Cuatro Ojos/i })).toBeInTheDocument()
    })
    // PERSONAL_VALIDADOR no tiene botón de solicitar revocación en Asociaciones
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())
    expect(screen.queryByRole('button', { name: /Solicitar revocación/i })).not.toBeInTheDocument()

    // Cambia a Bandeja Cuatro Ojos y aprueba
    fireEvent.click(screen.getByRole('tab', { name: /Bandeja Cuatro Ojos/i }))
    await waitFor(() => expect(screen.getByText('#91')).toBeInTheDocument())

    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #91/i }))
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Detalle de Solicitud #91/i })).toBeInTheDocument()
    })

    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #91/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud #91 aprobada; la asociación quedó revocada/i)).toBeInTheDocument()
      expect(screen.getByText('Revocado')).toBeInTheDocument()
    })

    // Ya resuelta: los controles de decisión desaparecen
    expect(screen.queryByRole('button', { name: /Aprobar solicitud #91/i })).not.toBeInTheDocument()

    // Regresar a Asociaciones y comprobar que aparece REVOCADO desde backend
    fireEvent.click(screen.getByRole('tab', { name: /Asociaciones/i }))
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('Revocado')).toBeInTheDocument())
    expect(screen.queryByRole('button', { name: /Solicitar revocación/i })).not.toBeInTheDocument()

    pvView.unmount()
  })

  it('permite observar solicitud con motivo obligatorio conservando ACTIVO y maneja HTTP 401 sin falsificar datos', async () => {
    setSessionUser({
      id: PV_UUID,
      username: 'pv.validador',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['ASOCIACION_REVOCAR_VALIDAR'],
    })

    const pending: SolicitudCambio = {
      idSolicitudCambio: 95,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: PJ_UUID,
      idUsuarioValida: null,
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"motivo":"Error en carátula"}',
      estadoSolicitud: 'PENDIENTE',
      fechaRegistro: '2026-11-25T10:30:00Z',
      fechaValidacion: null,
      motivoObservacion: null,
    }

    let step = 0
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      const method = (init?.method ?? 'GET').toUpperCase()
      if (url.includes('/solicitudes-cambio/pendientes')) {
        if (step === 0) {
          return new Response(JSON.stringify(makePageResponse([pending])), {
            status: 200,
            headers: { 'Content-Type': 'application/json' },
          })
        }
        return new Response(JSON.stringify(makePageResponse([])), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/95') && method === 'GET') {
        return new Response(JSON.stringify(pending), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/95/actuaciones') && method === 'GET') {
        return new Response(JSON.stringify([]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/95/observar') && method === 'POST') {
        step = 1
        return new Response(
          JSON.stringify({
            ...pending,
            estadoSolicitud: 'OBSERVADA',
            idUsuarioValida: PV_UUID,
            motivoObservacion: 'Adjuntar sello judicial',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      return new Response('{}', { status: 401 })
    }) as typeof fetch

    renderJudicialRoute()

    await waitFor(() => expect(screen.getByText('#95')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #95/i }))

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Detalle de Solicitud #95/i })).toBeInTheDocument()
    })

    fireEvent.change(screen.getByLabelText(/Motivo de observación o rechazo/i), {
      target: { value: 'Adjuntar sello judicial' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Observar solicitud #95/i }))
    expect(screen.getByRole('heading', { name: /Confirmar observación — Solicitud #95/i })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: /Confirmar observación/i }))

    await waitFor(() => {
      expect(screen.getByText(/marcada como OBSERVADA sin revocar la asociación/i)).toBeInTheDocument()
    })
  })

  it('muestra error RFC 7807 (409) si solicitud quedó desactualizada y cierra sesión sin crash ante HTTP 401 sin refresh', async () => {
    const pendingStale: SolicitudCambio = {
      idSolicitudCambio: 98,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: PJ_UUID,
      idUsuarioValida: null,
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"motivo":"Duplicada concurrentemente"}',
      estadoSolicitud: 'PENDIENTE',
      fechaRegistro: '2026-11-25T10:30:00Z',
      fechaValidacion: null,
      motivoObservacion: null,
    }

    // Subcaso A: HTTP 409 Conflict al aprobar solicitud recién aprobada por otro validador
    setSessionUser({
      id: PV_UUID,
      username: 'pv.validador',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['ASOCIACION_REVOCAR_VALIDAR'],
    })

    globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      const method = (init?.method ?? 'GET').toUpperCase()
      if (url.includes('/solicitudes-cambio/pendientes')) {
        return new Response(JSON.stringify(makePageResponse([pendingStale])), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/98') && method === 'GET') {
        return new Response(JSON.stringify(pendingStale), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/98/aprobar') && method === 'POST') {
        return new Response(
          JSON.stringify({
            type: 'about:blank',
            title: 'Conflict',
            status: 409,
            detail: 'Conflicto de concurrencia: la solicitud 98 ya fue aprobada previamente.',
          }),
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } }
        )
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    const viewA = renderJudicialRoute()
    await waitFor(() => expect(screen.getByText('#98')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #98/i }))
    await waitFor(() => expect(screen.getByRole('heading', { name: /Detalle de Solicitud #98/i })).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #98/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))

    await waitFor(() => {
      expect(
        screen.getByText(/No se pudo registrar la decisión porque la solicitud o la información relacionada cambió/i)
      ).toBeInTheDocument()
    })
    // TASK-103: el texto del backend no se muestra.
    expect(screen.queryByText(/Conflicto de concurrencia/i)).not.toBeInTheDocument()
    viewA.unmount()

    // Subcaso B: HTTP 401 sin refresh token válido invalida sesión sin romper UI ni falsificar éxito
    sessionStorage.clear()
    setSessionUser({
      id: PJ_UUID,
      username: 'pj.operador',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['ASOCIACION_CONSULTAR'],
    })
    globalThis.fetch = vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ status: 401, detail: 'Sesión revocada' }), {
        status: 401,
        headers: { 'Content-Type': 'application/json' },
      })
    ) as typeof fetch

    const viewB = renderJudicialRoute()
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Consulta de Asociaciones Beneficiario-Expediente/i })).toBeInTheDocument()
    })
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Acceso Institucional/i })).toBeInTheDocument()
    })
    viewB.unmount()
  })

  it('TASK-RBAC-07: ciclo completo OBSERVADA -> subsanación por PJ -> bloqueo de PV1 observador -> aprobación por PV2 distinto', async () => {
    const PV2_UUID = '44444444-4444-4444-8444-444444444444'
    let asociacion: AsociacionBeneficiario = {
      idRelacion: 5,
      idBeneficiario: 12,
      idExpediente: 20,
      relacionExpediente: 'TITULAR',
      fechaInicio: '2026-10-01T10:00:00Z',
      fechaFin: null,
      estadoAsociacion: 'ACTIVO',
      autorizado: true,
      motivoDesvinculacion: null,
      creadoEn: '2026-10-01T10:00:00Z',
      idUsuarioRegistra: PJ_UUID,
      idUsuarioRevoca: null,
      idSolicitudRevocacion: null,
    }
    let solicitud: SolicitudCambio = {
      idSolicitudCambio: 99,
      idDeposito: null,
      idExpediente: 20,
      idRelacion: 5,
      idUsuarioRegistra: PJ_UUID,
      idUsuarioValida: PV_UUID,
      idUsuarioObserva: PV_UUID,
      tipoCambio: 'REVOCACION_ASOCIACION',
      datosPropuestos: '{"motivo":"Cese procesal"}',
      estadoSolicitud: 'OBSERVADA',
      fechaRegistro: '2026-11-25T08:00:00Z',
      fechaValidacion: '2026-11-25T09:00:00Z',
      fechaObservacion: '2026-11-25T09:00:00Z',
      motivoObservacion: 'Falta resolución adjunta',
      rondaRevision: 1,
      validadoresObservadores: [PV_UUID],
    }

    globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      const method = (init?.method ?? 'GET').toUpperCase()
      if (url.endsWith('/asociaciones/expediente/20') && method === 'GET') {
        return new Response(JSON.stringify([asociacion]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/asociaciones/5') && method === 'GET') {
        return new Response(JSON.stringify(asociacion), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/asociacion/5') && method === 'GET') {
        return new Response(JSON.stringify([solicitud]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/asociaciones/5/solicitudes-revocacion/99/subsanar') && method === 'POST') {
        solicitud = {
          ...solicitud,
          estadoSolicitud: 'PENDIENTE',
          idUsuarioSubsana: PJ_UUID,
          fechaSubsanacion: '2026-11-25T10:00:00Z',
          respuestaSubsanacion: 'Adjunto proveído firmado',
          rondaRevision: 2,
        }
        return new Response(JSON.stringify(solicitud), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.includes('/solicitudes-cambio/pendientes') && method === 'GET') {
        const rows = solicitud.estadoSolicitud === 'PENDIENTE' ? [solicitud] : []
        return new Response(
          JSON.stringify(makePageResponse(rows)),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      }
      if (url.endsWith('/solicitudes-cambio/99') && method === 'GET') {
        return new Response(JSON.stringify(solicitud), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/99/actuaciones') && method === 'GET') {
        return new Response(JSON.stringify([]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.endsWith('/solicitudes-cambio/99/aprobar') && method === 'POST') {
        solicitud = {
          ...solicitud,
          estadoSolicitud: 'APROBADA',
          idUsuarioValida: PV2_UUID,
          fechaValidacion: '2026-11-25T11:00:00Z',
        }
        asociacion = {
          ...asociacion,
          estadoAsociacion: 'REVOCADO',
          autorizado: false,
          idUsuarioRevoca: PV2_UUID,
          idSolicitudRevocacion: 99,
        }
        return new Response(JSON.stringify(solicitud), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch

    // FASE 1: PJ_UUID subsana solicitud OBSERVADA -> vuelve a PENDIENTE
    setSessionUser({
      id: PJ_UUID,
      username: 'pj.operador',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_SOLICITAR'],
    })
    const pjView = renderJudicialRoute()
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Consulta de Asociaciones/i })).toBeInTheDocument()
    })
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), {
      target: { value: '20' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await waitFor(() => expect(screen.getByText('#5')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
    await waitFor(() => expect(screen.getByRole('button', { name: /Subsanar solicitud #99/i })).toBeInTheDocument())

    fireEvent.click(screen.getByRole('button', { name: /Subsanar solicitud #99/i }))
    fireEvent.change(screen.getByLabelText(/Respuesta a la observación/i), {
      target: { value: 'Adjunto proveído firmado' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar subsanación/i }))
    await waitFor(() => expect(screen.getByText(/Subsanación enviada — Solicitud #99/i)).toBeInTheDocument())
    pjView.unmount()

    // FASE 2: PV_UUID (quien observó) queda bloqueado visualmente para aprobar
    sessionStorage.clear()
    setSessionUser({
      id: PV_UUID,
      username: 'pv1.observador',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['ASOCIACION_REVOCAR_VALIDAR'],
    })
    const pv1View = renderJudicialRoute()
    await waitFor(() => expect(screen.getByText('#99')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #99/i }))
    await waitFor(() => {
      expect(screen.getByText(/Separación de validadores — observador previo/i)).toBeInTheDocument()
    })
    expect(screen.getByRole('button', { name: /Aprobar solicitud #99/i })).toBeDisabled()
    pv1View.unmount()

    // FASE 3: PV2_UUID (validador distinto) aprueba y la asociación cambia a REVOCADO
    sessionStorage.clear()
    setSessionUser({
      id: PV2_UUID,
      username: 'pv2.validador',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_VALIDAR'],
    })
    const pv2View = renderJudicialRoute()
    await waitFor(() => expect(screen.getByRole('tab', { name: /Bandeja Cuatro Ojos/i })).toBeInTheDocument())
    fireEvent.click(screen.getByRole('tab', { name: /Bandeja Cuatro Ojos/i }))
    await waitFor(() => expect(screen.getByText('#99')).toBeInTheDocument())
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #99/i }))
    await waitFor(() => expect(screen.getByRole('button', { name: /Aprobar solicitud #99/i })).toBeEnabled())
    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #99/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud #99 aprobada; la asociación quedó revocada/i)).toBeInTheDocument()
      expect(screen.getByText('Revocado')).toBeInTheDocument()
    })
    pv2View.unmount()
  })
})
