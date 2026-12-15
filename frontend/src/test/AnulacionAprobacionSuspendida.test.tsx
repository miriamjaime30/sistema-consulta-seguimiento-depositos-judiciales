import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'
import { judicialService } from '../services/judicial.service'
import type { PageResponse } from '../types/api.types'
import type { SolicitudCambio } from '../types/expediente.types'
import { aprobacionSuspendida, construirRevision } from '../utils/revisionSolicitud'

/**
 * TASK-77H (P1-2): contención del flujo de anulación. La aprobación de ANULACION_DEPOSITO está suspendida
 * (el backend la rechaza con 422); observar y rechazar siguen disponibles y ALTA/MODIFICACION no cambian.
 */

const SOLICITANTE = '11111111-1111-4111-8111-111111111111'
const VALIDADOR = '22222222-2222-4222-8222-222222222222'
const NUM_EXP = '00020-2026-0-0501-JR-CI-01'

const ANTERIORES = JSON.stringify({
  numeroDeposito: 'DEP-2026-0090',
  depositante: 'BANCO DE LA NACION',
  moneda: 'PEN',
  monto: 900,
  estadoDeposito: 'DISPONIBLE_COBRO',
  organoJurisdiccional: '1ER JUZGADO CIVIL',
  secretario: 'SEC. ANTERIOR',
  demandante: 'MARIA QUISPE',
  demandado: 'JUAN PEREZ',
  motivoDeposito: null,
  tieneProveido: false,
})

const base = (over: Partial<SolicitudCambio>): SolicitudCambio => ({
  idSolicitudCambio: 500,
  idDeposito: 90,
  idExpediente: 20,
  idRelacion: null,
  idUsuarioRegistra: SOLICITANTE,
  idUsuarioValida: null,
  tipoCambio: 'ANULACION_DEPOSITO',
  datosPropuestos: JSON.stringify({ accion: 'ANULACION_DEPOSITO', estadoDeposito: 'ANULADO', motivo: 'Duplicidad de registro' }),
  estadoSolicitud: 'PENDIENTE',
  fechaRegistro: '2026-11-25T10:30:00Z',
  fechaValidacion: null,
  motivoObservacion: null,
  numeroExpediente: NUM_EXP,
  numeroDeposito: 'DEP-2026-0090',
  datosAnteriores: ANTERIORES,
  beneficiarioNombre: 'Lucia Ramos',
  beneficiarioDniEnmascarado: '****6677',
  ...over,
})

const ANULACION = base({})

const ALTA = base({
  idSolicitudCambio: 501,
  idDeposito: null,
  tipoCambio: 'ALTA_DEPOSITO',
  numeroDeposito: null,
  datosAnteriores: null,
  beneficiarioNombre: null,
  beneficiarioDniEnmascarado: null,
  datosPropuestos: JSON.stringify({
    accion: 'ALTA_DEPOSITO',
    idExpediente: 20,
    numeroDeposito: 'DEP-2026-0101',
    depositante: 'BANCO DE LA NACION',
    moneda: 'PEN',
    monto: 1250.5,
    fechaEmision: '2026-12-02T15:30:00.000Z',
    organoJurisdiccional: '1ER JUZGADO CIVIL',
    secretario: 'SEC. PRUEBA',
    demandante: 'MARIA QUISPE',
    demandado: 'JUAN PEREZ',
  }),
})

const MODIFICACION = base({
  idSolicitudCambio: 502,
  tipoCambio: 'MODIFICACION_DEPOSITO',
  versionBaseVigente: true,
  beneficiarioNombre: null,
  beneficiarioDniEnmascarado: null,
  datosPropuestos: JSON.stringify({
    accion: 'MODIFICACION_DEPOSITO',
    organoJurisdiccional: '2DO JUZGADO CIVIL',
    secretario: 'SEC. ANTERIOR',
    demandante: 'MARIA QUISPE',
    demandado: 'JUAN PEREZ',
    motivoCambio: 'Corrección del juzgado',
  }),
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

const montar = (sols: SolicitudCambio[]) => {
  vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina(sols))
  vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation(async (id) => {
    const sol = sols.find((s) => s.idSolicitudCambio === id)
    if (!sol) throw new Error('no encontrada')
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
      currentUserId={VALIDADOR}
    />
  )
  return { aprobar, observar, rechazar }
}

const abrir = async (id: number) => {
  fireEvent.click(await screen.findByRole('button', { name: new RegExp(`Revisar solicitud #${id}`) }))
  await screen.findByRole('heading', { name: new RegExp(`Detalle de Solicitud #${id}`) })
}

const dd = (rotulo: string) => screen.getByText(rotulo, { selector: 'dt' }).nextElementSibling as HTMLElement

const expectSinUuid = () => {
  const html = document.body.innerHTML
  for (const uuid of [SOLICITANTE, VALIDADOR]) expect(html).not.toContain(uuid)
  expect(html).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i)
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('TASK-77H: aprobación de anulaciones suspendida', () => {
  it('deshabilita Aprobar, explica la suspensión y no llama a la API de aprobación', async () => {
    const { aprobar } = montar([ANULACION])
    await abrir(500)

    const aviso = screen.getByTestId('aprobacion-suspendida')
    expect(aviso).toHaveTextContent('Aprobación de anulaciones temporalmente suspendida')
    expect(aviso).toHaveTextContent(/todavía no aplica de forma integral el cambio de estado del depósito/)
    expect(aviso).toHaveTextContent(/Puede observar o rechazar la solicitud/)
    // Sin jerga técnica ni códigos internos.
    expect(aviso).not.toHaveTextContent(/422|HTTP|ANULACION_DEPOSITO|backend|endpoint/i)

    const boton = screen.getByRole('button', { name: /Aprobar solicitud #500/ })
    expect(boton).toBeDisabled()
    expect(boton.getAttribute('aria-describedby')?.split(' ')).toContain(aviso.id)
    fireEvent.click(boton)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(aprobar).not.toHaveBeenCalled()
    // La revisión completa no tiene impedimentos de datos: la suspensión es la única causa.
    expect(screen.queryByTestId('impedimentos-aprobacion')).not.toBeInTheDocument()
  })

  it('no presenta la solicitud como aprobada ni el depósito como anulado; identifica el depósito por su número', async () => {
    montar([ANULACION])
    const fila = (await screen.findByText('#500')).closest('tr') as HTMLElement
    expect(within(fila).getByTestId('marca-aprobacion-suspendida')).toHaveTextContent('Aprobación suspendida')
    expect(fila).toHaveTextContent('Dep. DEP-2026-0090')
    expect(fila).toHaveTextContent(`Exp. ${NUM_EXP}`)

    await abrir(500)
    expect(dd('N° de depósito')).toHaveTextContent('DEP-2026-0090')
    expect(dd('N° de expediente')).toHaveTextContent(NUM_EXP)
    const revision = screen.getByTestId('revision-solicitud')
    expect(revision).toHaveTextContent('Disponible para cobro')
    expect(revision).toHaveTextContent('Sin cambios (aprobación suspendida)')
    expect(document.body).not.toHaveTextContent(/Anulado|ANULADO/)
    expect(document.body).not.toHaveTextContent(/Solicitud #500 aprobada/)
    expectSinUuid()
  })

  it('observar sigue funcionando', async () => {
    const { observar, aprobar } = montar([ANULACION])
    observar.mockResolvedValue({ ...ANULACION, estadoSolicitud: 'OBSERVADA' })
    await abrir(500)
    fireEvent.change(screen.getByLabelText(/Motivo de observación o rechazo/i), { target: { value: 'Adjunte la resolución' } })
    const botonObservar = screen.getByRole('button', { name: /Observar solicitud #500/ })
    expect(botonObservar).toBeEnabled()
    fireEvent.click(botonObservar)
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar observación/i }))
    await waitFor(() => expect(observar).toHaveBeenCalledWith(500, 'Adjunte la resolución'))
    expect(await screen.findByText(/Solicitud #500 observada/)).toBeInTheDocument()
    expect(aprobar).not.toHaveBeenCalled()
  })

  it('rechazar sigue funcionando', async () => {
    const { rechazar, aprobar } = montar([ANULACION])
    rechazar.mockResolvedValue({ ...ANULACION, estadoSolicitud: 'RECHAZADA' })
    await abrir(500)
    fireEvent.change(screen.getByLabelText(/Motivo de observación o rechazo/i), { target: { value: 'No procede' } })
    const botonRechazar = screen.getByRole('button', { name: /Rechazar solicitud #500/ })
    expect(botonRechazar).toBeEnabled()
    fireEvent.click(botonRechazar)
    const dialogo = await screen.findByRole('dialog')
    expect(dialogo).toHaveTextContent('el depósito no se modifica')
    fireEvent.click(within(dialogo).getByRole('button', { name: /Confirmar rechazo/i }))
    await waitFor(() => expect(rechazar).toHaveBeenCalledWith(500, 'No procede'))
    expect(aprobar).not.toHaveBeenCalled()
  })
})

describe('TASK-77H: ALTA y MODIFICACION conservan sus acciones', () => {
  it.each([
    ['ALTA_DEPOSITO', ALTA, 'Aprobar alta de depósito'],
    ['MODIFICACION_DEPOSITO', MODIFICACION, 'Aprobar modificación de depósito'],
  ] as const)('%s: Aprobar habilitado, sin aviso de suspensión y la aprobación se envía', async (_tipo, sol, textoBoton) => {
    const { aprobar } = montar([sol])
    aprobar.mockResolvedValue({ ...sol, estadoSolicitud: 'APROBADA', idUsuarioValida: VALIDADOR })
    const fila = (await screen.findByText(`#${sol.idSolicitudCambio}`)).closest('tr') as HTMLElement
    expect(within(fila).queryByTestId('marca-aprobacion-suspendida')).not.toBeInTheDocument()
    await abrir(sol.idSolicitudCambio)

    expect(screen.queryByTestId('aprobacion-suspendida')).not.toBeInTheDocument()
    const boton = screen.getByRole('button', { name: new RegExp(`Aprobar solicitud #${sol.idSolicitudCambio}`) })
    expect(boton).toBeEnabled()
    expect(boton).toHaveTextContent(textoBoton)
    expect(boton).not.toHaveAttribute('aria-describedby')
    fireEvent.click(boton)
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar aprobación/i }))
    await waitFor(() => expect(aprobar).toHaveBeenCalledWith(sol.idSolicitudCambio))
    expectSinUuid()
  })
})

describe('TASK-77H: escritorio y móvil', () => {
  it('la marca de suspensión está en la celda «Tipo / Vínculo» con data-label (apilable en móvil) y la revisión conserva su estructura responsive', async () => {
    montar([ANULACION, ALTA])
    const marca = await screen.findByTestId('marca-aprobacion-suspendida')
    expect(marca.closest('td')).toHaveAttribute('data-label', 'Tipo / Vínculo')
    expect(marca.closest('table')).toHaveClass('pj-responsive-table')
    expect(screen.getAllByTestId('marca-aprobacion-suspendida')).toHaveLength(1)

    // jsdom no aplica CSS: se verifica la estructura que usan las reglas de apilado (ver RevisionSolicitudValidador).
    await abrir(500)
    for (const td of Array.from(screen.getByTestId('revision-solicitud').querySelectorAll('tbody td'))) {
      expect(td.getAttribute('data-label')).toMatch(/^(Valor actual|Situación del depósito)$/)
    }
    expect(screen.getByRole('button', { name: /Aprobar solicitud #500/ })).toBeDisabled()
  })
})

describe('TASK-77H: utilidades', () => {
  it('solo ANULACION_DEPOSITO tiene la aprobación suspendida', () => {
    expect(aprobacionSuspendida('ANULACION_DEPOSITO')).toBe(true)
    for (const tipo of ['ALTA_DEPOSITO', 'MODIFICACION_DEPOSITO', 'REVOCACION_ASOCIACION', undefined, null]) {
      expect(aprobacionSuspendida(tipo)).toBe(false)
    }
  })

  it('la revisión de una anulación nunca propone el estado Anulado', () => {
    const revision = construirRevision(ANULACION)!
    expect(JSON.stringify(revision)).not.toMatch(/Anulado|ANULADO/)
    expect(revision.filas.find((f) => f.campo === 'estadoDeposito')).toMatchObject({
      actual: 'Disponible para cobro',
      propuesto: 'Sin cambios (aprobación suspendida)',
    })
  })
})
