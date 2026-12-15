import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { ReferenciaUsuario } from '../components/judicial/ReferenciaUsuario'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'
import { AuthProvider } from '../context/AuthContext'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { limpiarCacheReferenciasUsuario } from '../services/referenciasUsuario.service'
import type { PageResponse } from '../types/api.types'
import type {
  AsociacionBeneficiario,
  EstadoSolicitudCambio,
  ExpedienteJudicial,
  SolicitudActuacion,
  SolicitudCambio,
  TipoCambioSolicitud,
} from '../types/expediente.types'

/** TASK-UX-03 (B): la búsqueda por N° de expediente es el modo inicial; el código interno se elige explícitamente. */
const elegirModoIdExpediente = () => {
  const radio = screen.queryByLabelText(/Por ID de Expediente/i) as HTMLInputElement | null
  if (radio && !radio.checked) fireEvent.click(radio)
}

/**
 * TASK-108 (A1–A4, D1): la interfaz presenta etiquetas institucionales en lugar de códigos internos,
 * referencias abreviadas en lugar de UUID completos y terminología comprensible. Los valores
 * originales siguen usándose en filtros, permisos, decisiones y llamadas al servicio.
 */

/**
 * TASK-UX-03 (H): identity-service resuelve el nombre y el usuario institucional de cada actor. El solicitante y
 * el validador se resuelven; OTRO_VALIDADOR no (simula una referencia no disponible).
 */
vi.mock('../services/referenciasUsuario.service', async (importOriginal) => {
  const real = await importOriginal<typeof import('../services/referenciasUsuario.service')>()
  const refs: Record<string, { idUsuario: string; nombreCompleto: string }> = {
    '11111111-1111-4111-8111-111111111111': {
      idUsuario: '11111111-1111-4111-8111-111111111111',
      nombreCompleto: 'Rosa Quispe',
    },
    '22222222-2222-4222-8222-222222222222': {
      idUsuario: '22222222-2222-4222-8222-222222222222',
      nombreCompleto: 'Luis Pérez',
    },
  }
  return { ...real, resolverReferenciaUsuario: async (id: string) => refs[id] ?? null }
})

const SOLICITANTE = '11111111-1111-4111-8111-111111111111'
const VALIDADOR = '22222222-2222-4222-8222-222222222222'
const OTRO_VALIDADOR = '33333333-3333-4333-8333-333333333333'
const UUIDS = [SOLICITANTE, VALIDADOR, OTRO_VALIDADOR]

/** Códigos internos que nunca deben verse en las zonas auditadas. */
const CODIGOS_INTERNOS =
  /\b(PENDIENTE|APROBADA|OBSERVADA|RECHAZADA|ACTIVO|INACTIVO|REVOCADO|REVOCACION_ASOCIACION|ALTA_DEPOSITO|SOLICITUD_[A-Z_]+|EN_REVISION_FUTURA|TIPO_FUTURO|SUSPENDIDO_FUTURO|ACCION_FUTURA)\b|UUID/

/**
 * Texto visible: excluye el texto solo para lectores de pantalla, que conserva a propósito el
 * identificador completo para la trazabilidad.
 */
const textoVisible = (nodo: HTMLElement = document.body): string => {
  const copia = nodo.cloneNode(true) as HTMLElement
  copia.querySelectorAll('.visually-hidden').forEach((el) => el.remove())
  return copia.textContent ?? ''
}

/** TASK-77G: en la bandeja de validación ningún UUID llega al DOM (ni en title ni en texto accesible). */
const expectSinUuidEnDom = (nodo: HTMLElement = document.body) => {
  for (const uuid of UUIDS) expect(nodo.innerHTML).not.toContain(uuid)
}

const expectSinCodigosNiUuid = (nodo?: HTMLElement) => {
  const texto = textoVisible(nodo)
  expect(texto).not.toMatch(CODIGOS_INTERNOS)
  for (const uuid of UUIDS) expect(texto).not.toContain(uuid)
}

const solicitud = (over: Partial<SolicitudCambio>): SolicitudCambio => ({
  idSolicitudCambio: 70,
  idDeposito: null,
  idExpediente: 20,
  idRelacion: 5,
  idUsuarioRegistra: SOLICITANTE,
  idUsuarioValida: null,
  tipoCambio: 'REVOCACION_ASOCIACION',
  datosPropuestos: JSON.stringify({ accion: 'REVOCACION_ASOCIACION', motivo: 'Mandato judicial N° 08' }),
  estadoSolicitud: 'PENDIENTE',
  fechaRegistro: '2026-11-25T10:30:00Z',
  fechaValidacion: null,
  motivoObservacion: null,
  ...over,
})

const actuacion = (over: Partial<SolicitudActuacion>): SolicitudActuacion => ({
  idActuacion: 1,
  idSolicitudCambio: 70,
  idUsuario: VALIDADOR,
  accion: 'SOLICITUD_OBSERVADA',
  tipoActuacion: 'OBSERVACION',
  estadoAnterior: 'PENDIENTE',
  estadoNuevo: 'OBSERVADA',
  fechaActuacion: '2026-11-26T09:00:00Z',
  ...over,
})

const asociacion = (over: Partial<AsociacionBeneficiario>): AsociacionBeneficiario => ({
  idRelacion: 5,
  idBeneficiario: 12,
  idExpediente: 20,
  relacionExpediente: 'Hijo',
  fechaInicio: '2026-10-01T10:00:00Z',
  fechaFin: null,
  estadoAsociacion: 'ACTIVO',
  autorizado: true,
  motivoDesvinculacion: null,
  creadoEn: '2026-10-01T10:00:00Z',
  idUsuarioRegistra: SOLICITANTE,
  idUsuarioRevoca: null,
  idSolicitudRevocacion: null,
  ...over,
})

const pagina = (content: SolicitudCambio[]): PageResponse<SolicitudCambio> => ({
  content,
  page: 0,
  size: 20,
  totalElements: content.length,
  totalPages: 1,
  first: true,
  last: true,
})

/** Simula un valor que el backend podría enviar en el futuro y que el frontend no conoce. */
const desconocido = <T,>(valor: string) => valor as unknown as T

afterEach(() => {
  vi.restoreAllMocks()
  sessionStorage.clear()
  limpiarCacheReferenciasUsuario()
})

describe('TASK-108 (A3): ReferenciaUsuario', () => {
  it('TASK-UX-03: muestra nombre y usuario institucional, sin el UUID en pantalla, title ni texto oculto', async () => {
    const { container } = render(<ReferenciaUsuario id={SOLICITANTE} />)
    const ref = screen.getByTestId('referencia-usuario')
    await waitFor(() => expect(ref).toHaveTextContent('Rosa Quispe'))
    expect(ref).not.toHaveAttribute('title')
    expect(container.innerHTML).not.toContain(SOLICITANTE)
    expect(container.innerHTML).not.toContain('11111111')
    expect(screen.queryByText(/\(usted\)/)).not.toBeInTheDocument()
  })

  it('TASK-UX-03: si la identidad no puede resolverse muestra un texto neutral, nunca el UUID', async () => {
    const { container } = render(<ReferenciaUsuario id={OTRO_VALIDADOR} />)
    await waitFor(() =>
      expect(screen.getByTestId('referencia-usuario')).toHaveTextContent('Usuario interno (nombre no disponible)')
    )
    expect(container.innerHTML).not.toContain('33333333')
  })

  it('añade «(usted)» solo cuando coincide con el usuario autenticado', () => {
    const { rerender } = render(<ReferenciaUsuario id={VALIDADOR} currentUserId={VALIDADOR} />)
    expect(screen.getByText(/\(usted\)/)).toBeInTheDocument()
    rerender(<ReferenciaUsuario id={VALIDADOR} currentUserId={SOLICITANTE} />)
    expect(screen.queryByText(/\(usted\)/)).not.toBeInTheDocument()
  })

  it.each([null, undefined, '', '   '])('un identificador ausente (%j) se presenta como «—»', (valor) => {
    const { container } = render(<ReferenciaUsuario id={valor} currentUserId={VALIDADOR} />)
    expect(container).toHaveTextContent(/^—$/)
    expect(screen.queryByTestId('referencia-usuario')).not.toBeInTheDocument()
  })
})

describe('TASK-108 (A1/A3): bandeja de validación', () => {
  const montarBandeja = (
    sols: SolicitudCambio[],
    opciones: { actuaciones?: SolicitudActuacion[]; asociacion?: AsociacionBeneficiario } = {}
  ) => {
    const listar = vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina(sols))
    vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation(async (id) => {
      const sol = sols.find((s) => s.idSolicitudCambio === id)
      if (!sol) throw new Error('no encontrada')
      return sol
    })
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue(opciones.actuaciones ?? [])
    vi.spyOn(judicialService, 'getAsociacion').mockResolvedValue(opciones.asociacion ?? asociacion({}))
    const rechazar = vi
      .spyOn(judicialService, 'rechazarSolicitudCambio')
      .mockImplementation(async (id) => ({ ...sols.find((s) => s.idSolicitudCambio === id)!, estadoSolicitud: 'RECHAZADA' }))
    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canValidateRevocations={true}
        canConsultAsociaciones={true}
        canConsultDeposito={false}
        currentUserId={VALIDADOR}
      />
    )
    return { listar, rechazar }
  }

  const abrirDetalle = async (id: number) => {
    fireEvent.click(await screen.findByRole('button', { name: new RegExp(`Revisar solicitud #${id}`) }))
    return screen.findByRole('heading', { name: new RegExp(`Detalle de Solicitud #${id}`) })
  }

  it('la tabla muestra tipo, estado y solicitante sin códigos ni UUID, y el filtro sigue enviando el código original', async () => {
    const { listar } = montarBandeja([
      solicitud({ idSolicitudCambio: 70 }),
      solicitud({ idSolicitudCambio: 71, idUsuarioRegistra: VALIDADOR }),
    ])
    const tabla = await screen.findByRole('table')
    await within(tabla).findByText('#71')

    expect(within(tabla).getAllByText('Revocación de asociación')).toHaveLength(2)
    expect(within(tabla).getAllByText('Pendiente')).toHaveLength(2)
    expect(within(tabla).getByRole('columnheader', { name: 'Solicitante' })).toBeInTheDocument()
    // TASK-77G: sin identidad institucional verificable se muestra un texto neutral, nunca el UUID.
    // TASK-UX-03: el solicitante se identifica por nombre y usuario institucional.
    const referencias = within(tabla).getAllByTestId('identidad-institucional')
    await waitFor(() => expect(referencias.map((r) => r.textContent)).toEqual(['Rosa Quispe', 'Usted']))
    expectSinUuidEnDom(tabla)
    // La solicitud propia se identifica sin mostrar el UUID y sigue sin poder autoaprobarse.
    expect(within(tabla).getByText('Usted')).toBeInTheDocument()
    expect(within(tabla).getByText('Propia (no autoaprobable)')).toBeInTheDocument()

    expect(screen.getByRole('checkbox', { name: 'Mostrar solo revocaciones de asociación' })).toBeChecked()
    expect(listar).toHaveBeenCalledWith(expect.objectContaining({ tipoCambio: 'REVOCACION_ASOCIACION' }))
    expectSinCodigosNiUuid()
  })

  it('el detalle traduce estados, actuaciones, asociación y usuarios; la decisión usa el código original', async () => {
    const observada = solicitud({
      estadoSolicitud: 'OBSERVADA',
      idUsuarioObserva: OTRO_VALIDADOR,
      validadoresObservadores: [OTRO_VALIDADOR, VALIDADOR],
      idUsuarioValida: OTRO_VALIDADOR,
      motivoObservacion: 'Falta el mandato',
      rondaRevision: 1,
    })
    const { rechazar } = montarBandeja([observada], {
      actuaciones: [
        actuacion({ idActuacion: 1, accion: 'SOLICITUD_REGISTRADA', estadoAnterior: null, estadoNuevo: 'PENDIENTE', idUsuario: SOLICITANTE }),
        actuacion({ idActuacion: 2, idUsuario: OTRO_VALIDADOR }),
      ],
    })
    await abrirDetalle(70)
    const historial = await screen.findByText(/Historial de observaciones, subsanaciones y actuaciones \(2\)/)
    await screen.findByText(/Estado actual de la Asociación #5/)

    const detalle = screen.getByRole('heading', { name: /Detalle de Solicitud #70/ }).closest('section') ?? document.body
    expect(within(detalle).getByText('Tipo de solicitud')).toBeInTheDocument()
    expect(within(detalle).getByText(/^Revocación de asociación/)).toBeInTheDocument()
    expect(within(detalle).getAllByText('Observada').length).toBeGreaterThanOrEqual(2)
    expect(within(detalle).getByText('Activo')).toBeInTheDocument()
    expect(within(detalle).getByText('Observadores previos')).toBeInTheDocument()
    expect(within(detalle).getByText('Última actuación validadora')).toBeInTheDocument()

    const lista = historial.parentElement as HTMLElement
    const [registro, observacion] = within(lista).getAllByRole('listitem')
    await waitFor(() =>
      expect(textoVisible(registro)).toMatch(/^Registro de la solicitud \(— → Pendiente\) · Usuario: Rosa Quispe · /)
    )
    await waitFor(() =>
      expect(textoVisible(observacion)).toMatch(/^Observación \(Pendiente → Observada\) · Usuario: Usuario interno \(nombre no disponible\) · /)
    )

    // Los observadores previos se enumeran sin UUID, con «Usted» para el usuario autenticado (TASK-77G).
    const observadores = within(detalle).getByText('Observadores previos').nextElementSibling as HTMLElement
    await waitFor(() => expect(textoVisible(observadores)).toBe('Usuario interno (nombre no disponible), Usted'))
    expectSinCodigosNiUuid(detalle)
    expectSinUuidEnDom(detalle)

    // La lógica sigue basada en el estado original: una solicitud observada solo admite el rechazo.
    expect(screen.queryByRole('button', { name: /Aprobar solicitud #70/ })).not.toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/Motivo de rechazo definitivo/i), {
      target: { value: 'Plazo vencido sin subsanación' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Rechazar solicitud #70/ }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar rechazo/i }))
    await waitFor(() => expect(rechazar).toHaveBeenCalledWith(70, 'Plazo vencido sin subsanación'))
    expect(
      await screen.findByText('Solicitud #70 rechazada definitivamente sin revocar la asociación.')
    ).toBeInTheDocument()
  })

  it('un estado, un tipo y una acción desconocidos se presentan de forma neutral', async () => {
    montarBandeja([
      solicitud({
        estadoSolicitud: desconocido<EstadoSolicitudCambio>('EN_REVISION_FUTURA'),
        tipoCambio: desconocido<TipoCambioSolicitud>('TIPO_FUTURO'),
      }),
    ], {
      actuaciones: [actuacion({ accion: 'ACCION_FUTURA', estadoAnterior: 'PENDIENTE', estadoNuevo: 'EN_REVISION_FUTURA' })],
      asociacion: asociacion({ estadoAsociacion: desconocido('SUSPENDIDO_FUTURO') }),
    })
    const tabla = await screen.findByRole('table')
    expect(await within(tabla).findByText('Tipo de solicitud no reconocido')).toBeInTheDocument()
    expect(within(tabla).getByText('Estado no reconocido')).toBeInTheDocument()

    await abrirDetalle(70)
    const historial = await screen.findByText(/Historial de observaciones, subsanaciones y actuaciones \(1\)/)
    await screen.findByText(/Estado actual de la Asociación #5/)
    expect(textoVisible(within(historial.parentElement as HTMLElement).getByRole('listitem'))).toMatch(
      /^Actuación no reconocida \(Pendiente → Estado no reconocido\)/
    )
    expectSinCodigosNiUuid()
  })

  // TASK-108-FIX-TESTS (H1): regresiones de presentación en la bandeja de validación.

  it('H1: la consulta por número de depósito etiqueta el tipo y el estado de cada solicitud', async () => {
    vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina([]))
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue({
      idDeposito: 3,
      idExpediente: 2,
      idBeneficiario: 7,
      numeroDeposito: 'DEP-2026-0002',
      depositante: 'BANCO DE LA NACION',
      moneda: 'PEN',
      monto: 750,
      estadoDeposito: 'PENDIENTE_PROVEIDO',
      fechaEmision: '2026-12-02T12:05:00Z',
      versionControl: 0,
      creadoEn: '2026-12-02T12:41:07Z',
      actualizadoEn: '2026-12-02T12:41:07Z',
    })
    const delDeposito = { idDeposito: 3, idExpediente: 2, idRelacion: null }
    vi.spyOn(judicialService, 'getSolicitudesByDeposito').mockResolvedValue([
      solicitud({ ...delDeposito, idSolicitudCambio: 91, tipoCambio: 'MODIFICACION_DEPOSITO', estadoSolicitud: 'PENDIENTE' }),
      solicitud({ ...delDeposito, idSolicitudCambio: 92, tipoCambio: 'ALTA_DEPOSITO', estadoSolicitud: 'OBSERVADA' }),
      solicitud({ ...delDeposito, idSolicitudCambio: 93, tipoCambio: 'ANULACION_DEPOSITO', estadoSolicitud: 'RECHAZADA' }),
      solicitud({ ...delDeposito, idSolicitudCambio: 94, tipoCambio: 'MODIFICACION_DEPOSITO', estadoSolicitud: 'APROBADA' }),
    ])
    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canValidateRevocations={false}
        canConsultAsociaciones={true}
        canConsultDeposito={true}
        currentUserId={VALIDADOR}
      />
    )
    fireEvent.change(screen.getByLabelText(/Número de Depósito \(Historial de Solicitudes\)/i), {
      target: { value: 'DEP-2026-0002' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por N° Depósito/i }))

    const resultado = await screen.findByTestId('bandeja-deposito-lookup-result')
    const texto = textoVisible(resultado)
    expect(texto).toContain('Solicitud #91 • Modificación de depósito • Pendiente')
    expect(texto).toContain('Solicitud #92 • Alta de depósito • Observada')
    expect(texto).toContain('Solicitud #93 • Anulación de depósito • Rechazada')
    expect(texto).toContain('Solicitud #94 • Modificación de depósito • Aprobada')
    expect(texto).not.toMatch(/MODIFICACION_DEPOSITO|ANULACION_DEPOSITO/)
    // O1: el estado del propio depósito también se presenta con su etiqueta institucional.
    expect(texto).toContain('Depósito DEP-2026-0002 • Pendiente de proveído')
    expect(texto).not.toContain('PENDIENTE_PROVEIDO')
    expectSinCodigosNiUuid(resultado)
  })

  it('H1: una solicitud aprobada muestra «Validador final» sin «(UUID)», el historial etiquetado y los observadores sin UUID (TASK-77G)', async () => {
    const aprobada = solicitud({
      estadoSolicitud: 'APROBADA',
      idUsuarioValida: OTRO_VALIDADOR,
      fechaValidacion: '2026-11-28T09:00:00Z',
      idUsuarioObserva: VALIDADOR,
      validadoresObservadores: [VALIDADOR],
      motivoObservacion: 'Falta el mandato',
      idUsuarioSubsana: SOLICITANTE,
      fechaSubsanacion: '2026-11-27T09:00:00Z',
      respuestaSubsanacion: 'Se adjunta el mandato',
      rondaRevision: 2,
    })
    montarBandeja([aprobada], {
      actuaciones: [
        actuacion({ idActuacion: 1, accion: 'SOLICITUD_REGISTRADA', tipoActuacion: 'REGISTRO', estadoAnterior: null, estadoNuevo: 'PENDIENTE', idUsuario: SOLICITANTE }),
        actuacion({ idActuacion: 2, idUsuario: VALIDADOR }),
        actuacion({ idActuacion: 3, accion: 'SOLICITUD_SUBSANADA', tipoActuacion: 'SUBSANACION', estadoAnterior: 'OBSERVADA', estadoNuevo: 'PENDIENTE', idUsuario: SOLICITANTE }),
        actuacion({ idActuacion: 4, accion: 'SOLICITUD_APROBADA', tipoActuacion: 'APROBACION', estadoAnterior: 'PENDIENTE', estadoNuevo: 'APROBADA', idUsuario: OTRO_VALIDADOR }),
      ],
    })
    await abrirDetalle(70)
    const historial = await screen.findByText(/Historial de observaciones, subsanaciones y actuaciones \(4\)/)
    await screen.findByText(/Estado actual de la Asociación #5/)
    const detalle = screen.getByRole('heading', { name: /Detalle de Solicitud #70/ }).closest('section') ?? document.body

    // Validador final: rótulo institucional, sin «(UUID)» ni UUID (TASK-77G: identidad neutral).
    const rotuloFinal = within(detalle).getByText('Validador final')
    expect(rotuloFinal.tagName).toBe('DT')
    const validador = rotuloFinal.nextElementSibling as HTMLElement
    await waitFor(() => expect(textoVisible(validador)).toMatch(/^(Luis Pérez|Rosa Quispe|Usuario interno \(nombre no disponible\))$/))
    expect(textoVisible(detalle)).not.toMatch(/\(UUID\)|Última actuación validadora/)

    // Observadores previos: sin UUID; el usuario autenticado se reconoce como «Usted».
    const observadores = within(detalle).getByText('Observadores previos').nextElementSibling as HTMLElement
    expect(textoVisible(observadores)).toBe('Usted')
    expectSinUuidEnDom(detalle)

    // Estado anterior y nuevo de cada actuación.
    const items = within(historial.parentElement as HTMLElement).getAllByRole('listitem').map((li) => textoVisible(li))
    expect(items).toHaveLength(4)
    expect(items[0]).toMatch(/^Registro de la solicitud \(— → Pendiente\) · /)
    expect(items[1]).toMatch(/^Observación \(Pendiente → Observada\) · /)
    expect(items[2]).toMatch(/^Subsanación \(Observada → Pendiente\) · /)
    expect(items[3]).toMatch(/^Aprobación \(Pendiente → Aprobada\) · /)
    expectSinCodigosNiUuid(detalle)
  })

  it('H1 (O2): una solicitud rechazada muestra «Validador final» sin «(UUID)» y con identidad neutral (TASK-77G)', async () => {
    montarBandeja([
      solicitud({
        estadoSolicitud: 'RECHAZADA',
        idUsuarioValida: OTRO_VALIDADOR,
        fechaValidacion: '2026-11-28T09:00:00Z',
        motivoResolucion: 'Mandato no acreditado',
      }),
    ])
    await abrirDetalle(70)
    await screen.findByText(/Estado actual de la Asociación #5/)
    const detalle = screen.getByRole('heading', { name: /Detalle de Solicitud #70/ }).closest('section') as HTMLElement

    const rotuloFinal = within(detalle).getByText('Validador final')
    expect(rotuloFinal.tagName).toBe('DT')
    const validador = rotuloFinal.nextElementSibling as HTMLElement
    await waitFor(() => expect(textoVisible(validador)).toMatch(/^(Luis Pérez|Rosa Quispe|Usuario interno \(nombre no disponible\))$/))
    expectSinUuidEnDom(detalle)
    expect(textoVisible(detalle)).not.toMatch(/\(UUID\)|Última actuación validadora/)
    expectSinCodigosNiUuid(detalle)
  })

  it('H1: el aviso de solicitud observada y el rótulo del filtro de revocaciones usan etiquetas institucionales', async () => {
    montarBandeja([
      solicitud({
        estadoSolicitud: 'OBSERVADA',
        idUsuarioObserva: OTRO_VALIDADOR,
        validadoresObservadores: [OTRO_VALIDADOR],
        idUsuarioValida: OTRO_VALIDADOR,
        motivoObservacion: 'Falta el mandato',
      }),
    ])
    const filtro = await screen.findByRole('checkbox', { name: 'Mostrar solo revocaciones de asociación' })
    const rotulo = document.querySelector(`label[for="${filtro.id}"]`) as HTMLElement
    expect(rotulo.textContent?.trim()).toBe('Mostrar solo revocaciones de asociación')
    expect(rotulo.textContent).not.toMatch(/REVOCACION_ASOCIACION/)

    await abrirDetalle(70)
    const aviso = await screen.findByText(/Esta solicitud se encuentra en estado/)
    expect(textoVisible(aviso)).toMatch(/^Esta solicitud se encuentra en estado Observada \(sin resolución definitiva\)/)
    expect(within(aviso).getByText('Observada').tagName).toBe('STRONG')
    expect(textoVisible(aviso)).not.toMatch(CODIGOS_INTERNOS)
  })
})

describe('TASK-108 (A2/A3): asociaciones', () => {
  const montarAsociaciones = () =>
    render(
      <AsociacionesPanel
        canConsult={true}
        canRequestRevocation={true}
        currentUserId={SOLICITANTE}
        canConsultExpediente={true}
        canConsultBeneficiario={true}
      />
    )

  it('la consulta etiqueta los estados y muestra referencias de usuario; la revocación sigue limitada a las activas', async () => {
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([
      asociacion({ idRelacion: 5 }),
      asociacion({ idRelacion: 6, estadoAsociacion: 'INACTIVO' }),
      asociacion({ idRelacion: 7, estadoAsociacion: 'REVOCADO', idUsuarioRevoca: VALIDADOR, idSolicitudRevocacion: 88 }),
      asociacion({ idRelacion: 8, estadoAsociacion: desconocido('SUSPENDIDO_FUTURO') }),
    ])
    montarAsociaciones()
    elegirModoIdExpediente()
    fireEvent.change(screen.getByRole('textbox', { name: /^ID de Expediente/i }), { target: { value: '20' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    const tabla = await screen.findByRole('table')
    await within(tabla).findByText('#8')

    for (const etiqueta of ['Activo', 'Inactivo', 'Revocado', 'Estado no reconocido']) {
      expect(within(tabla).getByText(etiqueta)).toBeInTheDocument()
    }
    const referencias = within(tabla).getAllByTestId('referencia-usuario')
    expect(referencias).toHaveLength(5)
    await waitFor(() =>
      expect(referencias.every((r) => /^(Rosa Quispe|Luis Pérez)/.test(r.textContent ?? ''))).toBe(true)
    )
    expect(referencias.every((r) => !r.hasAttribute('title'))).toBe(true)
    expect(within(tabla).getAllByText(/\(usted\)/)).toHaveLength(4)

    // El permiso de revocación sigue evaluando el código original ACTIVO.
    const solicitar = screen.getAllByRole('button', { name: /Solicitar revocación/i })
    expect(solicitar).toHaveLength(1)
    expect(solicitar[0]).toHaveAttribute('aria-label', 'Solicitar revocación de asociación #5')
    expectSinCodigosNiUuid()
  })

  it('la trazabilidad etiqueta tipo, estado, actuaciones y usuarios, sin códigos ni UUID', async () => {
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([asociacion({ idRelacion: 5 })])
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([
      solicitud({
        estadoSolicitud: 'OBSERVADA',
        idUsuarioObserva: VALIDADOR,
        idUsuarioValida: VALIDADOR,
        fechaObservacion: '2026-11-26T09:00:00Z',
        fechaValidacion: '2026-11-26T09:00:00Z',
        motivoObservacion: 'Falta el mandato',
      }),
    ])
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([actuacion({ idUsuario: VALIDADOR })])
    montarAsociaciones()
    elegirModoIdExpediente()
    fireEvent.change(screen.getByRole('textbox', { name: /^ID de Expediente/i }), { target: { value: '20' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))

    const seccion = await screen.findByRole('region', { name: /Historial de solicitudes de la asociación 5/ })
    expect(await within(seccion).findByText(/Solicitud #70 · Revocación de asociación/)).toBeInTheDocument()
    expect(within(seccion).getByText('Observada')).toBeInTheDocument()
    await waitFor(() => expect(textoVisible(seccion)).toMatch(/Solicitante: Rosa Quispe \(usted\) · Registro:/))
    expect(textoVisible(seccion)).toMatch(/Observado por: Luis Pérez/)
    expect(textoVisible(seccion)).toMatch(/Última actuación validadora: Luis Pérez/)

    fireEvent.click(within(seccion).getByRole('button', { name: /Ver actuaciones de solicitud #70/i }))
    const item = within(await within(seccion).findByRole('list', { name: /Actuaciones de la solicitud 70/ })).getByRole('listitem')
    await waitFor(() => expect(textoVisible(item)).toMatch(/^Observación \(Pendiente → Observada\) · Usuario: Luis Pérez · /))
    expectSinCodigosNiUuid(seccion)
  })

  // TASK-108-FIX-TESTS (H1): regresiones de presentación en asociaciones.

  const consultarExpediente20 = () => {
    elegirModoIdExpediente()
    fireEvent.change(screen.getByRole('textbox', { name: /^ID de Expediente/i }), { target: { value: '20' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
  }

  const abrirFormularioRevocacion = async () => {
    consultarExpediente20()
    const solicitar = await screen.findByRole('button', { name: /Solicitar revocación de asociación #5/i })
    // La verificación de solicitudes bloqueantes es asíncrona: se espera dentro de act.
    await act(async () => {
      fireEvent.click(solicitar)
    })
  }

  it('H1: el formulario de revocación etiqueta el estado de la asociación y la solicitud observada bloqueante', async () => {
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([asociacion({ idRelacion: 5 })])
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([
      solicitud({
        idSolicitudCambio: 94,
        estadoSolicitud: 'OBSERVADA',
        idUsuarioObserva: VALIDADOR,
        idUsuarioValida: VALIDADOR,
        motivoObservacion: 'Falta el mandato',
      }),
    ])
    montarAsociaciones()
    await abrirFormularioRevocacion()

    const titulo = await screen.findByText('Solicitud observada existente — Asociación #5')
    expect(screen.queryByText(/Solicitud OBSERVADA existente/)).not.toBeInTheDocument()
    const alerta = titulo.closest('[role="alert"]') as HTMLElement
    expect(textoVisible(alerta)).toMatch(/Ya existe la solicitud #94 en estado Observada\./)
    expect(textoVisible(alerta)).toMatch(/Mientras permanezca en estado Observada, el sistema/)
    expectSinCodigosNiUuid(alerta)

    const formulario = titulo.closest('section') as HTMLElement
    expect(textoVisible(formulario)).toMatch(/Estado actual: Activo\. La revocación requiere/)
    expectSinCodigosNiUuid(formulario)
  })

  it('H1: la solicitud pendiente bloqueante se rotula con la etiqueta institucional', async () => {
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([asociacion({ idRelacion: 5 })])
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([solicitud({ idSolicitudCambio: 95 })])
    montarAsociaciones()
    await abrirFormularioRevocacion()

    const titulo = await screen.findByText('Solicitud pendiente existente — Asociación #5')
    expect(screen.queryByText(/Solicitud PENDIENTE existente/)).not.toBeInTheDocument()
    const alerta = titulo.closest('[role="alert"]') as HTMLElement
    expect(textoVisible(alerta)).toMatch(/Ya existe la solicitud #95 en estado Pendiente\./)
    expect(textoVisible(alerta)).toMatch(/pendiente de validación cuatro ojos/)
    expectSinCodigosNiUuid(alerta)
  })

  it('H1: la subsanación etiqueta el estado actual, el diálogo de confirmación y el resultado', async () => {
    const observada = solicitud({
      idSolicitudCambio: 110,
      estadoSolicitud: 'OBSERVADA',
      idUsuarioObserva: VALIDADOR,
      idUsuarioValida: VALIDADOR,
      validadoresObservadores: [VALIDADOR],
      fechaObservacion: '2026-11-26T09:00:00Z',
      fechaValidacion: '2026-11-26T09:00:00Z',
      motivoObservacion: 'Adjuntar proveído firmado',
      rondaRevision: 1,
    })
    const subsanada: SolicitudCambio = {
      ...observada,
      estadoSolicitud: 'PENDIENTE',
      idUsuarioSubsana: SOLICITANTE,
      fechaSubsanacion: '2026-11-27T09:00:00Z',
      respuestaSubsanacion: 'Se adjunta el proveído firmado',
      rondaRevision: 2,
    }
    let actual = observada
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([asociacion({ idRelacion: 5 })])
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockImplementation(async () => [actual])
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])
    const subsanar = vi.spyOn(judicialService, 'subsanarRevocacionAsociacion').mockImplementation(async () => {
      actual = subsanada
      return subsanada
    })
    montarAsociaciones()
    consultarExpediente20()
    fireEvent.click(await screen.findByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Subsanar solicitud #110/i }))

    // Estado actual durante la subsanación.
    const estadoActual = screen.getByText('Estado actual:', { selector: 'strong' }).parentElement as HTMLElement
    expect(textoVisible(estadoActual)).toBe('Estado actual: Observada · Ronda: #1')

    // Diálogo: la solicitud vuelve a quedar pendiente de validación, sin el código PENDIENTE.
    fireEvent.change(screen.getByLabelText(/Respuesta a la observación/i), {
      target: { value: 'Se adjunta el proveído firmado' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))
    const dialogo = screen
      .getByRole('heading', { name: /Confirmar subsanación — Solicitud #110/ })
      .closest('dialog') as HTMLElement
    const textoDialogo = textoVisible(dialogo)
    expect(textoDialogo).toContain(
      '¿Confirma el envío de la subsanación para que la solicitud vuelva a quedar pendiente de validación (cuatro ojos)?'
    )
    expect(textoDialogo).toContain(
      'Importante: La solicitud volverá a quedar pendiente de validación conservando su historial.'
    )
    expectSinCodigosNiUuid(dialogo)

    // Aviso y resultado tras la subsanación.
    fireEvent.click(screen.getByRole('button', { name: /Confirmar subsanación/i }))
    await waitFor(() => expect(subsanar).toHaveBeenCalled())
    const titulo = await screen.findByText('Subsanación enviada — Solicitud #110')
    const aviso = titulo.closest('[role="alert"]') as HTMLElement
    expect(textoVisible(aviso)).toMatch(/La solicitud #110 regresó a estado Pendiente \(ronda #2\)\. La asociación permanece activa/)
    expect(within(aviso).getByText('Pendiente').tagName).toBe('STRONG')
    expectSinCodigosNiUuid(aviso)
  })

  it('H1: el aviso al operador que no es el solicitante original lo identifica por nombre, sin UUID', async () => {
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([asociacion({ idRelacion: 5 })])
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([
      solicitud({
        estadoSolicitud: 'OBSERVADA',
        idUsuarioObserva: VALIDADOR,
        idUsuarioValida: VALIDADOR,
        motivoObservacion: 'Falta el mandato',
      }),
    ])
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])
    render(
      <AsociacionesPanel
        canConsult={true}
        canRequestRevocation={true}
        currentUserId={OTRO_VALIDADOR}
        canConsultExpediente={true}
        canConsultBeneficiario={true}
      />
    )
    consultarExpediente20()
    fireEvent.click(await screen.findByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))

    const aviso = await screen.findByText(/Únicamente el solicitante original/)
    await waitFor(() =>
      expect(textoVisible(aviso)).toBe('Únicamente el solicitante original (Rosa Quispe) puede subsanar esta observación.')
    )
    expect(aviso.innerHTML).not.toContain(SOLICITANTE)
    expect(screen.queryByRole('button', { name: /Subsanar solicitud #70/i })).not.toBeInTheDocument()
  })
})

describe('TASK-108 (A4): terminología del área jurisdiccional', () => {
  it('el expediente muestra «Versión del registro» en lugar de la versión del agregado', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '55555555-5555-4555-8555-555555555555',
      username: 'operador.judicial',
      correo: 'op@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    const expediente: ExpedienteJudicial = {
      idExpediente: 99,
      numeroExpediente: '00001-2026-0-0501-JR-CI-01',
      anio: 2026,
      codigoDistritoJudicial: '0501',
      tipoOrgano: 'JR',
      especialidad: 'CI',
      numeroJuzgado: '01',
      estado: 'EN_TRAMITE',
      creadoEn: '2026-12-02T12:00:00Z',
      actualizadoEn: '2026-12-02T12:00:00Z',
      versionAgregado: 3,
    }
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(expediente)
    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )
    fireEvent.change(screen.getByRole('textbox', { name: /^Número de Expediente$/i }), { target: { value: '00001-2026-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))
    const etiqueta = await screen.findByText('Versión del registro:')
    expect(etiqueta.parentElement).toHaveTextContent('Versión del registro: v3')
    expect(document.body).not.toHaveTextContent(/Agregado/i)
  })
})
