import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'
import { judicialService } from '../services/judicial.service'
import { ApiError, type PageResponse } from '../types/api.types'
import type { SolicitudCambio } from '../types/expediente.types'
import { apiClient } from '../services/api.client'
import {
  IMPEDIMENTO_PROVEIDO_INCOMPLETO,
  MENSAJE_REGISTRO_ANULACION_SUSPENDIDO,
  construirRevision,
  interpretarProveido,
  numeroDepositoVisible,
  registroSuspendido,
} from '../utils/revisionSolicitud'

/**
 * TASK-77G (P1-1): revisión completa de solicitudes por el validador.
 */

const SOLICITANTE = '11111111-1111-4111-8111-111111111111'
const VALIDADOR = '22222222-2222-4222-8222-222222222222'
const PROVEIDO_UUID = '9b2c4e1a-3f5d-4a7b-8c9d-0e1f2a3b4c5d'
const HASH = 'b'.repeat(64)
const UUIDS = [SOLICITANTE, VALIDADOR, PROVEIDO_UUID]
const NUM_EXP = '00020-2026-0-0501-JR-CI-01'

const PAYLOAD_ALTA = JSON.stringify({
  accion: 'ALTA_DEPOSITO',
  idExpediente: 20,
  idBeneficiario: 7,
  numeroDeposito: 'DEP-2026-0101',
  depositante: 'BANCO DE LA NACION',
  moneda: 'PEN',
  monto: 1250.5,
  fechaEmision: '2026-12-02T15:30:00.000Z',
  organoJurisdiccional: '1ER JUZGADO CIVIL',
  secretario: 'SEC. PRUEBA',
  demandante: 'MARIA QUISPE',
  demandado: 'JUAN PEREZ',
  motivoDeposito: 'Consignación alimentaria',
  proveidoArchivoUuid: PROVEIDO_UUID,
  proveidoHashSha256: HASH,
})

const ANTERIORES = JSON.stringify({
  numeroDeposito: 'DEP-2026-0090',
  depositante: 'BANCO DE LA NACION',
  moneda: 'PEN',
  monto: 900,
  estadoDeposito: 'PENDIENTE_PROVEIDO',
  organoJurisdiccional: '1ER JUZGADO CIVIL',
  secretario: 'SEC. ANTERIOR',
  demandante: 'MARIA QUISPE',
  demandado: 'JUAN PEREZ',
  motivoDeposito: 'Consignación alimentaria',
  tieneProveido: true,
})

const PAYLOAD_MOD = JSON.stringify({
  accion: 'MODIFICACION_DEPOSITO',
  organoJurisdiccional: '2DO JUZGADO CIVIL',
  secretario: 'SEC. NUEVO',
  demandante: 'MARIA QUISPE',
  demandado: 'JUAN PEREZ',
  motivoCambio: 'Corrección del juzgado asignado',
})

const PAYLOAD_ANUL = JSON.stringify({ accion: 'ANULACION_DEPOSITO', estadoDeposito: 'ANULADO', motivo: 'Duplicidad de registro' })

const base = (over: Partial<SolicitudCambio>): SolicitudCambio => ({
  idSolicitudCambio: 400,
  idDeposito: null,
  idExpediente: 20,
  idRelacion: null,
  idUsuarioRegistra: SOLICITANTE,
  idUsuarioValida: null,
  tipoCambio: 'ALTA_DEPOSITO',
  datosPropuestos: PAYLOAD_ALTA,
  estadoSolicitud: 'PENDIENTE',
  fechaRegistro: '2026-11-25T10:30:00Z',
  fechaValidacion: null,
  motivoObservacion: null,
  numeroExpediente: NUM_EXP,
  ...over,
})

const alta = (over: Partial<SolicitudCambio> = {}) =>
  base({ beneficiarioNombre: 'Lucia Ramos', beneficiarioDniEnmascarado: '****6677', ...over })

const modificacion = (over: Partial<SolicitudCambio> = {}) =>
  base({
    idSolicitudCambio: 401,
    idDeposito: 90,
    tipoCambio: 'MODIFICACION_DEPOSITO',
    datosPropuestos: PAYLOAD_MOD,
    numeroDeposito: 'DEP-2026-0090',
    datosAnteriores: ANTERIORES,
    versionBaseVigente: true,
    ...over,
  })

const anulacion = (over: Partial<SolicitudCambio> = {}) =>
  base({
    idSolicitudCambio: 402,
    idDeposito: 90,
    tipoCambio: 'ANULACION_DEPOSITO',
    datosPropuestos: PAYLOAD_ANUL,
    numeroDeposito: 'DEP-2026-0090',
    datosAnteriores: ANTERIORES,
    beneficiarioNombre: 'Lucia Ramos',
    beneficiarioDniEnmascarado: '****6677',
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

const montar = (sols: SolicitudCambio[], currentUserId = VALIDADOR) => {
  vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina(sols))
  vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation(async (id) => {
    const sol = sols.find((s) => s.idSolicitudCambio === id)
    if (!sol) throw new ApiError(404, 'no encontrada')
    return sol
  })
  vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])
  const aprobar = vi.spyOn(judicialService, 'aprobarSolicitudCambio')
  const observar = vi.spyOn(judicialService, 'observarSolicitudCambio')
  const rechazar = vi.spyOn(judicialService, 'rechazarSolicitudCambio')
  render(
    <SolicitudesValidacionPanel
      canValidate={true}
      canValidateRevocations={false}
      canConsultAsociaciones={false}
      canConsultDeposito={false}
      currentUserId={currentUserId}
    />
  )
  return { aprobar, observar, rechazar }
}

const abrir = async (id: number) => {
  fireEvent.click(await screen.findByRole('button', { name: new RegExp(`Revisar solicitud #${id}`) }))
  await screen.findByRole('heading', { name: new RegExp(`Detalle de Solicitud #${id}`) })
  return screen.getByTestId('revision-solicitud')
}

const fila = (revision: HTMLElement, campo: string) =>
  revision.querySelector(`tr[data-campo="${campo}"]`) as HTMLTableRowElement

const celdas = (tr: HTMLTableRowElement) => Array.from(tr.querySelectorAll('td')).map((td) => td.textContent)

const dd = (rotulo: string) => screen.getByText(rotulo, { selector: 'dt' }).nextElementSibling as HTMLElement

const expectSinUuid = () => {
  for (const uuid of UUIDS) expect(document.body.innerHTML).not.toContain(uuid)
  expect(document.body.innerHTML).not.toContain(HASH)
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('TASK-77G: identificación y datos de la solicitud', () => {
  it('ALTA: muestra todos los datos que se registrarán, números de negocio y beneficiario con DNI enmascarado', async () => {
    montar([alta()])
    const fila400 = (await screen.findByText('#400')).closest('tr') as HTMLElement
    expect(fila400).toHaveTextContent(`Exp. ${NUM_EXP}`)
    expect(fila400).toHaveTextContent('Dep. DEP-2026-0101 (propuesto)')

    const revision = await abrir(400)
    expect(within(revision).getByRole('heading', { name: 'Datos que se registrarán oficialmente al aprobar' })).toBeInTheDocument()
    expect(dd('N° de expediente')).toHaveTextContent(NUM_EXP)
    expect(dd('N° de depósito')).toHaveTextContent('DEP-2026-0101 (propuesto)')
    // TASK-UX-03 (H): sin respuesta de identity-service se muestra un texto neutral, nunca el UUID.
    await waitFor(() => expect(dd('Solicitante')).toHaveTextContent('Usuario interno (nombre no disponible)'))
    expect(dd('Fecha de registro')).not.toHaveTextContent('—')

    const esperado: Record<string, RegExp | string> = {
      numeroDeposito: 'DEP-2026-0101',
      numeroExpediente: NUM_EXP,
      beneficiario: 'Lucia Ramos · DNI ****6677',
      depositante: 'BANCO DE LA NACION',
      moneda: 'PEN',
      monto: /1,250\.50/,
      fechaEmision: /0?2\/12\/(20)?26/,
      organoJurisdiccional: '1ER JUZGADO CIVIL',
      secretario: 'SEC. PRUEBA',
      demandante: 'MARIA QUISPE',
      demandado: 'JUAN PEREZ',
      motivoDeposito: 'Consignación alimentaria',
      proveido: 'Sí',
    }
    for (const [campo, valor] of Object.entries(esperado)) {
      expect(fila(revision, campo), campo).toHaveTextContent(valor)
    }
    // Alta: sin columna de valor actual
    expect(within(revision).queryByRole('columnheader', { name: 'Valor actual' })).not.toBeInTheDocument()
    expect(screen.queryByTestId('impedimentos-aprobacion')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Aprobar solicitud #400/ })).toBeEnabled()
    expectSinUuid()
  })

  it('MODIFICACION: compara valores actuales y propuestos de todos los campos admitidos', async () => {
    montar([modificacion()])
    const revision = await abrir(401)
    expect(within(revision).getByRole('heading', { name: /valores actuales y propuestos/ })).toBeInTheDocument()
    expect(within(revision).getByRole('columnheader', { name: 'Valor actual' })).toBeInTheDocument()
    expect(within(revision).getByRole('columnheader', { name: 'Valor propuesto' })).toBeInTheDocument()
    expect(dd('N° de depósito')).toHaveTextContent('DEP-2026-0090')

    const organo = fila(revision, 'organoJurisdiccional')
    expect(celdas(organo)).toEqual(['1ER JUZGADO CIVIL', '2DO JUZGADO CIVIL'])
    expect(organo).toHaveClass('pj-revision-fila-cambia')
    expect(organo).toHaveTextContent('Modificado')
    expect(celdas(fila(revision, 'secretario'))).toEqual(['SEC. ANTERIOR', 'SEC. NUEVO'])

    const demandante = fila(revision, 'demandante')
    expect(demandante).toHaveClass('pj-revision-fila-sin-cambio')
    expect(demandante).toHaveTextContent('Sin cambios')
    expect(fila(revision, 'demandado')).toHaveClass('pj-revision-fila-sin-cambio')

    // Campos opcionales en tres estados: ausentes en la propuesta = se conservan.
    expect(celdas(fila(revision, 'motivoDeposito'))).toEqual(['Consignación alimentaria', 'Se conserva'])
    expect(celdas(fila(revision, 'proveido'))).toEqual(['Adjunto', 'Se conserva'])

    // Datos financieros visibles pero no modificables.
    for (const campo of ['numeroDeposito', 'depositante', 'moneda', 'monto']) {
      expect(fila(revision, campo), campo).toHaveClass('pj-revision-fila-no-modificable')
    }
    expect(fila(revision, 'monto')).toHaveTextContent(/900\.00/)
    expect(screen.getByTestId('revision-resumen')).toHaveTextContent('2 campos modificados.')
    expect(screen.getByRole('button', { name: /Aprobar solicitud #401/ })).toBeEnabled()
    expectSinUuid()
  })

  it('ANULACION: identifica el depósito afectado, su estado actual y el resultado, sin comparación de modificación', async () => {
    montar([anulacion()])
    const revision = await abrir(402)
    expect(within(revision).getByRole('heading', { name: 'Depósito afectado por la solicitud de anulación' })).toBeInTheDocument()
    // TASK-77H: la anulación no se aplica todavía; el depósito no se presenta como anulado.
    expect(within(revision).getByRole('columnheader', { name: 'Situación del depósito' })).toBeInTheDocument()
    expect(revision).not.toHaveTextContent('Anulado')
    expect(within(revision).queryByRole('heading', { name: /valores actuales y propuestos/ })).not.toBeInTheDocument()
    expect(celdas(fila(revision, 'numeroDeposito'))[0]).toBe('DEP-2026-0090')
    expect(celdas(fila(revision, 'estadoDeposito'))).toEqual(['Pendiente de proveído', 'Sin cambios (aprobación suspendida)'])
    expect(fila(revision, 'beneficiario')).toHaveTextContent('DNI ****6677')
    expect(dd('Motivo propuesto')).toHaveTextContent('Duplicidad de registro')
    expectSinUuid()
  })

  it('motivo del solicitante y observación del validador se muestran por separado', async () => {
    montar([modificacion({ motivoObservacion: 'Adjunte el oficio del juzgado', fechaObservacion: '2026-11-26T10:00:00Z' })])
    await abrir(401)
    expect(dd('Motivo propuesto')).toHaveTextContent('Corrección del juzgado asignado')
    expect(dd('Motivo propuesto')).not.toHaveTextContent('Adjunte el oficio')
    expect(dd('Motivo de observación')).toHaveTextContent('Adjunte el oficio del juzgado')
    expect(dd('Motivo de observación')).not.toHaveTextContent('Corrección del juzgado')
  })
})

describe('TASK-77G: bloqueo de aprobación ante datos esenciales faltantes', () => {
  const casos: Array<[string, SolicitudCambio, RegExp]> = [
    ['MODIFICACION sin datos anteriores', modificacion({ datosAnteriores: null }), /Datos vigentes del depósito/],
    ['MODIFICACION con versión base obsoleta', modificacion({ versionBaseVigente: false }), /La versión del depósito cambió/],
    ['MODIFICACION sin confirmación de versión', modificacion({ versionBaseVigente: undefined }), /versión del depósito sigue vigente/],
    ['MODIFICACION sin número de depósito', modificacion({ numeroDeposito: null }), /Número de depósito/],
    ['ALTA sin número de expediente', alta({ numeroExpediente: null }), /Número de expediente/],
    ['ALTA con beneficiario no resuelto', alta({ beneficiarioNombre: null, beneficiarioDniEnmascarado: null }), /Datos del beneficiario asignado/],
    ['ALTA con datos propuestos ilegibles', alta({ datosPropuestos: '{no-json' }), /no están disponibles o no son legibles/],
    ['ANULACION sin estado anterior', anulacion({ datosAnteriores: null }), /Datos vigentes del depósito/],
    // TASK-77J: proveído parcial (el backend lo rechaza también al aprobar)
    [
      'MODIFICACION que elimina el archivo y conserva el hash',
      modificacion({ datosPropuestos: JSON.stringify({ ...JSON.parse(PAYLOAD_MOD), proveidoArchivoUuid: null }) }),
      /Proveído completo/,
    ],
    [
      'ALTA con archivo del proveído sin hash',
      alta({ datosPropuestos: JSON.stringify({ ...JSON.parse(PAYLOAD_ALTA), proveidoHashSha256: undefined }) }),
      /Proveído completo/,
    ],
  ]

  it.each(casos)('%s: deshabilita aprobar, explica qué falta y no envía nada', async (_caso, sol, faltante) => {
    const { aprobar, observar } = montar([sol])
    await abrir(sol.idSolicitudCambio)

    const aviso = screen.getByTestId('impedimentos-aprobacion')
    expect(aviso).toHaveTextContent('No se puede aprobar: la revisión está incompleta')
    expect(aviso).toHaveTextContent(faltante)
    const botonAprobar = screen.getByRole('button', { name: new RegExp(`Aprobar solicitud #${sol.idSolicitudCambio}`) })
    expect(botonAprobar).toBeDisabled()
    expect(botonAprobar.getAttribute('aria-describedby')?.split(' ')).toContain(aviso.id)
    fireEvent.click(botonAprobar)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(aprobar).not.toHaveBeenCalled()

    // Observar y rechazar siguen disponibles.
    expect(screen.getByRole('button', { name: new RegExp(`Observar solicitud #${sol.idSolicitudCambio}`) })).toBeEnabled()
    expect(screen.getByRole('button', { name: new RegExp(`Rechazar solicitud #${sol.idSolicitudCambio}`) })).toBeEnabled()
    observar.mockResolvedValue({ ...sol, estadoSolicitud: 'OBSERVADA' })
    fireEvent.change(screen.getByLabelText(/Motivo de observación o rechazo/i), { target: { value: 'Faltan datos' } })
    fireEvent.click(screen.getByRole('button', { name: new RegExp(`Observar solicitud #${sol.idSolicitudCambio}`) }))
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar observación/i }))
    await waitFor(() => expect(observar).toHaveBeenCalledWith(sol.idSolicitudCambio, 'Faltan datos'))
  })

  it('la regla de cuatro ojos se mantiene aunque la revisión esté completa', async () => {
    montar([alta({ idUsuarioRegistra: VALIDADOR })])
    await abrir(400)
    expect(screen.queryByTestId('impedimentos-aprobacion')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Aprobar solicitud #400/ })).toBeDisabled()
    expect(screen.getByText(/Usted registró o subsanó esta solicitud/)).toBeInTheDocument()
    expect(dd('Solicitante')).toHaveTextContent('Usted')
  })
})

describe('TASK-77G: decisiones confirmadas por el servidor', () => {
  it('aprobar muestra el resumen con números de negocio, envía solo el id y no altera el estado antes de la respuesta', async () => {
    const sol = modificacion()
    const { aprobar } = montar([sol])
    let resolver: (v: SolicitudCambio) => void = () => {}
    aprobar.mockImplementation(() => new Promise<SolicitudCambio>((r) => { resolver = r }))
    await abrir(401)

    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #401/ }))
    const dialogo = await screen.findByRole('dialog')
    expect(dialogo).toHaveTextContent('N° de depósito')
    expect(dialogo).toHaveTextContent('DEP-2026-0090')
    expect(dialogo).toHaveTextContent('N° de expediente')
    expect(dialogo).toHaveTextContent(NUM_EXP)
    expect(dialogo).not.toHaveTextContent(/ID Expediente|ID Depósito/)
    fireEvent.click(within(dialogo).getByRole('button', { name: /Confirmar aprobación/i }))

    await waitFor(() => expect(aprobar).toHaveBeenCalledTimes(1))
    expect(aprobar.mock.calls[0]).toEqual([401])
    // Sin actualización optimista: mientras el servidor no responde, la solicitud sigue pendiente.
    const detalle = screen.getByRole('heading', { name: /Detalle de Solicitud #401/ }).closest('section') as HTMLElement
    expect(within(detalle).getAllByText('Pendiente').length).toBeGreaterThanOrEqual(1)
    expect(within(detalle).queryByText('Aprobada')).not.toBeInTheDocument()

    resolver({ ...sol, estadoSolicitud: 'APROBADA', idUsuarioValida: VALIDADOR })
    expect(await screen.findByText(/Solicitud #401 aprobada/)).toBeInTheDocument()
  })

  it('rechazar exige motivo y confirmación explícita', async () => {
    const sol = anulacion()
    const { rechazar } = montar([sol])
    rechazar.mockResolvedValue({ ...sol, estadoSolicitud: 'RECHAZADA' })
    await abrir(402)
    fireEvent.click(screen.getByRole('button', { name: /Rechazar solicitud #402/ }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(rechazar).not.toHaveBeenCalled()

    fireEvent.change(screen.getByLabelText(/Motivo de observación o rechazo/i), { target: { value: 'No procede' } })
    fireEvent.click(screen.getByRole('button', { name: /Rechazar solicitud #402/ }))
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar rechazo/i }))
    await waitFor(() => expect(rechazar).toHaveBeenCalledWith(402, 'No procede'))
  })
})

describe('TASK-77G: estados de carga y error', () => {
  it('muestra el estado de carga y luego un error institucional si falla la consulta de revisión', async () => {
    const sol = alta()
    vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina([sol]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])
    let rechazarConsulta: (e: unknown) => void = () => {}
    vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation(
      () => new Promise<SolicitudCambio>((_r, reject) => { rechazarConsulta = reject })
    )
    render(<SolicitudesValidacionPanel canValidate={true} canValidateRevocations={false} currentUserId={VALIDADOR} />)
    fireEvent.click(await screen.findByRole('button', { name: /Revisar solicitud #400/ }))
    expect(await screen.findByText(/Cargando detalle actualizado de la solicitud/)).toBeInTheDocument()
    expect(screen.queryByTestId('revision-solicitud')).not.toBeInTheDocument()

    rechazarConsulta(new ApiError(500, 'Internal Server Error judicial-service'))
    const alerta = await screen.findByRole('alert')
    expect(alerta).not.toHaveTextContent(/500|Internal Server Error|judicial-service/)
    expect(screen.queryByTestId('revision-solicitud')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Aprobar solicitud #400/ })).not.toBeInTheDocument()
  })
})

describe('TASK-77G: diseño responsive', () => {
  it('cada celda de la revisión declara su encabezado para apilarse en pantallas estrechas', async () => {
    montar([modificacion()])
    const revision = await abrir(401)
    const tabla = within(revision).getByRole('table')
    expect(tabla).toHaveClass('pj-revision-table')
    for (const td of Array.from(tabla.querySelectorAll('tbody td'))) {
      expect(td.getAttribute('data-label')).toMatch(/^(Valor actual|Valor propuesto)$/)
    }
  })

  it('la hoja de estilos apila la tabla de revisión en móvil y la muestra como tabla en escritorio', () => {
    const css = readFileSync(resolve(__dirname, '../components/judicial/judicial-workflows.css'), 'utf-8')
    const movil = css.slice(css.indexOf('@media (max-width: 640px)'))
    expect(movil).toContain('.pj-revision-table td::before')
    expect(movil).toContain('content: attr(data-label)')
    expect(movil).toMatch(/\.pj-revision-table tr,[\s\S]*display: block/)
    expect(css).toMatch(/\.pj-revision-table \{[^}]*width: 100%/)
  })
})

describe('TASK-77G: modelo de revisión (utilidad)', () => {
  it('no reconstruye valores actuales cuando falta la instantánea del servidor', () => {
    const r = construirRevision(modificacion({ datosAnteriores: '{"idVersionVigente":7}' }))!
    expect(r.impedimentos.join(' ')).toMatch(/Datos vigentes del depósito/)
    expect(r.filas.find((f) => f.campo === 'organoJurisdiccional')?.actual).toBe('No registrado')
  })

  it('interpreta los campos opcionales en tres estados (se conserva, se elimina, se reemplaza)', () => {
    const conNull = construirRevision(
      modificacion({
        datosPropuestos: JSON.stringify({
          ...JSON.parse(PAYLOAD_MOD),
          motivoDeposito: null,
          proveidoArchivoUuid: null,
          proveidoHashSha256: null,
        }),
      })
    )!
    expect(conNull.filas.find((f) => f.campo === 'motivoDeposito')?.propuesto).toBe('Se elimina')
    expect(conNull.filas.find((f) => f.campo === 'proveido')?.propuesto).toBe('Se elimina')
    const conValor = construirRevision(
      modificacion({
        datosPropuestos: JSON.stringify({
          ...JSON.parse(PAYLOAD_MOD),
          motivoDeposito: 'Nuevo motivo',
          proveidoArchivoUuid: PROVEIDO_UUID,
          proveidoHashSha256: HASH,
        }),
      })
    )!
    expect(conValor.filas.find((f) => f.campo === 'motivoDeposito')?.propuesto).toBe('Nuevo motivo')
    expect(conValor.filas.find((f) => f.campo === 'proveido')?.propuesto).toBe('Se adjunta un nuevo proveído')
    expect(JSON.stringify(conValor.filas)).not.toContain(PROVEIDO_UUID)
    expect(JSON.stringify(conValor.filas)).not.toContain(HASH)
    expect(conNull.impedimentos).toEqual([])
    expect(conValor.impedimentos).toEqual([])
  })

  it('exige motivo en modificación y anulación, y no aplica a revocaciones ni tipos desconocidos', () => {
    expect(construirRevision(modificacion({ datosPropuestos: JSON.stringify({ ...JSON.parse(PAYLOAD_MOD), motivoCambio: ' ' }) }))!.impedimentos)
      .toContain('Motivo de la modificación')
    expect(construirRevision(anulacion({ datosPropuestos: '{"accion":"ANULACION_DEPOSITO"}' }))!.impedimentos)
      .toContain('Motivo de la anulación')
    expect(construirRevision(base({ tipoCambio: 'REVOCACION_ASOCIACION' }))).toBeNull()
    expect(construirRevision(base({ tipoCambio: 'OTRO' as SolicitudCambio['tipoCambio'] }))).toBeNull()
    expect(construirRevision(alta())!.impedimentos).toEqual([])
    expect(construirRevision(modificacion())!.impedimentos).toEqual([])
    expect(construirRevision(anulacion())!.impedimentos).toEqual([])
  })

  it('el número de depósito visible usa el vinculado o, en un alta, el propuesto', () => {
    expect(numeroDepositoVisible(modificacion())).toBe('DEP-2026-0090')
    expect(numeroDepositoVisible(alta())).toBe('DEP-2026-0101 (propuesto)')
    expect(numeroDepositoVisible(anulacion({ numeroDeposito: null }))).toBeNull()
  })
})

describe('TASK-77J: proveído como unidad (UUID y hash)', () => {
  const conProveido = (extra: Record<string, unknown>) =>
    construirRevision(modificacion({ datosPropuestos: JSON.stringify({ ...JSON.parse(PAYLOAD_MOD), ...extra }) }))!
  const proveido = (r: ReturnType<typeof conProveido>) => r.filas.find((f) => f.campo === 'proveido')!

  it('interpreta igual que el backend: conservar, eliminar y reemplazar solo como unidad', () => {
    expect(interpretarProveido({})).toBe('conserva')
    expect(interpretarProveido({ proveidoArchivoUuid: null, proveidoHashSha256: null })).toBe('elimina')
    expect(interpretarProveido({ proveidoArchivoUuid: '', proveidoHashSha256: '  ' })).toBe('elimina')
    expect(interpretarProveido({ proveidoArchivoUuid: PROVEIDO_UUID, proveidoHashSha256: HASH })).toBe('reemplaza')
    for (const parcial of [
      { proveidoArchivoUuid: null },
      { proveidoHashSha256: null },
      { proveidoArchivoUuid: PROVEIDO_UUID },
      { proveidoHashSha256: HASH },
      { proveidoArchivoUuid: null, proveidoHashSha256: HASH },
      { proveidoArchivoUuid: PROVEIDO_UUID, proveidoHashSha256: null },
      { proveidoArchivoUuid: 123, proveidoHashSha256: HASH },
    ]) {
      expect(interpretarProveido(parcial), JSON.stringify(parcial)).toBe('incompleto')
    }
  })

  it.each([
    ['solo se vacía el archivo', { proveidoArchivoUuid: null }],
    ['solo se vacía el hash', { proveidoHashSha256: null }],
    ['archivo vaciado con hash nuevo', { proveidoArchivoUuid: null, proveidoHashSha256: HASH }],
    ['archivo nuevo con hash antiguo', { proveidoArchivoUuid: PROVEIDO_UUID }],
  ])('MODIFICACION parcial (%s): no anuncia eliminación ni reemplazo y bloquea la aprobación', (_c, extra) => {
    const r = conProveido(extra)
    expect(proveido(r).propuesto).not.toBe('Se elimina')
    expect(proveido(r).propuesto).not.toBe('Se adjunta un nuevo proveído')
    expect(proveido(r).propuesto).toMatch(/Incompleto/)
    expect(r.impedimentos).toContain(IMPEDIMENTO_PROVEIDO_INCOMPLETO)
  })

  it('MODIFICACION: solo la eliminación conjunta se presenta como "Se elimina"', () => {
    const r = conProveido({ proveidoArchivoUuid: null, proveidoHashSha256: null })
    expect(proveido(r).propuesto).toBe('Se elimina')
    expect(proveido(r).estado).toBe('cambia')
    expect(r.impedimentos).not.toContain(IMPEDIMENTO_PROVEIDO_INCOMPLETO)
  })

  it('ALTA: "Sí" solo con archivo y hash; parcial queda como incompleto y no aprobable', () => {
    const { proveidoArchivoUuid: _u, proveidoHashSha256: _h, ...sinProveido } = JSON.parse(PAYLOAD_ALTA)
    const fila = (datos: Record<string, unknown>) => {
      const r = construirRevision(alta({ datosPropuestos: JSON.stringify(datos) }))!
      return { propuesto: r.filas.find((f) => f.campo === 'proveido')!.propuesto, impedimentos: r.impedimentos }
    }
    expect(fila(JSON.parse(PAYLOAD_ALTA))).toEqual({ propuesto: 'Sí', impedimentos: [] })
    expect(fila(sinProveido)).toEqual({ propuesto: 'No', impedimentos: [] })
    expect(fila({ ...sinProveido, proveidoHashSha256: HASH }).impedimentos).toContain(IMPEDIMENTO_PROVEIDO_INCOMPLETO)
    expect(fila({ ...sinProveido, proveidoArchivoUuid: PROVEIDO_UUID }).propuesto).toMatch(/Incompleto/)
  })

  it('la interfaz refleja el rechazo 422 del backend al aprobar un proveído inconsistente', async () => {
    // Revisión aparentemente completa en el cliente: el backend sigue siendo la autoridad y responde 422.
    const sol = modificacion({
      datosPropuestos: JSON.stringify({ ...JSON.parse(PAYLOAD_MOD), proveidoArchivoUuid: PROVEIDO_UUID, proveidoHashSha256: HASH }),
    })
    const { aprobar } = montar([sol])
    const mensaje =
      'El proveído debe indicarse de forma completa: el identificador del archivo (proveidoArchivoUuid) y su hash ' +
      '(proveidoHashSha256) se registran, conservan o eliminan siempre juntos.'
    aprobar.mockRejectedValue(new ApiError(422, mensaje, { status: 422, detail: mensaje } as never))
    await abrir(401)
    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #401/ }))
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar aprobación/i }))
    await waitFor(() => expect(aprobar).toHaveBeenCalledWith(401))
    // La interfaz muestra el mensaje institucional del 422 (sin texto libre del backend) y no presenta la solicitud
    // como aprobada.
    expect(await screen.findByText(/no se cumplen las condiciones necesarias para registrarla/)).toBeInTheDocument()
    expect(screen.queryByText(/proveidoArchivoUuid/)).not.toBeInTheDocument()
    expect(screen.queryByText(/Solicitud aprobada|fue aprobada/i)).not.toBeInTheDocument()
  })
})

describe('TASK-77J: registro de anulaciones suspendido (cliente)', () => {
  it('crearSolicitudCambio no envía ANULACION_DEPOSITO y devuelve el 422 institucional', async () => {
    const post = vi.spyOn(apiClient, 'post')
    await expect(
      judicialService.crearSolicitudCambio({
        idDeposito: 90,
        idExpediente: null,
        idRelacion: null,
        tipoCambio: 'ANULACION_DEPOSITO',
        datosAnteriores: null,
        datosPropuestos: PAYLOAD_ANUL,
        documentoHashSha256: null,
      } as never)
    ).rejects.toMatchObject({ status: 422, message: MENSAJE_REGISTRO_ANULACION_SUSPENDIDO })
    expect(post).not.toHaveBeenCalled()
    expect(registroSuspendido('ANULACION_DEPOSITO')).toBe(true)
    expect(registroSuspendido('MODIFICACION_DEPOSITO')).toBe(false)
    expect(registroSuspendido('ALTA_DEPOSITO')).toBe(false)
  })

  it('ALTA y MODIFICACION siguen enviándose al backend', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({ idSolicitudCambio: 1 } as never)
    for (const tipoCambio of ['ALTA_DEPOSITO', 'MODIFICACION_DEPOSITO'] as const) {
      await judicialService.crearSolicitudCambio({ tipoCambio, datosPropuestos: '{}' } as never)
    }
    expect(post).toHaveBeenCalledTimes(2)
    expect(post.mock.calls.map((c) => c[0])).toEqual(['/solicitudes-cambio', '/solicitudes-cambio'])
  })
})
