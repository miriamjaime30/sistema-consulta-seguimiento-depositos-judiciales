import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen } from '@testing-library/react'
import { AltaDepositoPanel } from '../components/judicial/AltaDepositoPanel'
import { judicialService } from '../services/judicial.service'
import { apiClient } from '../services/api.client'
import { ApiError } from '../types/api.types'
import type { DepositoJudicial } from '../types/deposito.types'
import type {
  AsociacionBeneficiario,
  BeneficiarioBusqueda,
  BeneficiarioJudicial,
  ExpedienteJudicial,
} from '../types/expediente.types'

interface Deferred<T> {
  promise: Promise<T>
  resolve: (value: T) => void
  reject: (reason?: unknown) => void
}

const deferred = <T,>(): Deferred<T> => {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const terminar = async <T,>(
  d: Deferred<T>,
  outcome: { valor: T } | { error: unknown }
) => {
  await act(async () => {
    if ('valor' in outcome) {
      d.resolve(outcome.valor)
    } else {
      d.reject(outcome.error)
    }
    await Promise.resolve()
    await Promise.resolve()
  })
}

const makeExp = (id: number, numero: string): ExpedienteJudicial => ({
  idExpediente: id,
  numeroExpediente: numero,
  organoJurisdiccional: '1ER JUZGADO CIVIL',
  estado: 'EN_TRAMITE',
  creadoEn: '2026-12-01T00:00:00Z',
})

const makeBenBusqueda = (id: number, dni: string, nombres: string): BeneficiarioBusqueda => ({
  idBeneficiario: id,
  dni,
  nombres,
  apellidos: 'QUISPE',
})

const makeBenJudicial = (id: number, dni: string, nombres: string): BeneficiarioJudicial => ({
  idBeneficiario: id,
  dni,
  nombres,
  apellidos: 'QUISPE',
  creadoEn: '2026-12-01T00:00:00Z',
})

const makeAssoc = (idRelacion: number, idBeneficiario: number, idExpediente: number): AsociacionBeneficiario => ({
  idRelacion,
  idBeneficiario,
  idExpediente,
  relacionExpediente: 'DEMANDANTE',
  fechaInicio: '2026-11-01T00:00:00Z',
  estadoAsociacion: 'ACTIVO',
  autorizado: true,
  creadoEn: '2026-11-01T00:00:00Z',
})

const makeDeposito = (id: number, numero: string): DepositoJudicial => ({
  idDeposito: id,
  idExpediente: 2,
  idBeneficiario: 7,
  numeroDeposito: numero,
  depositante: 'BANCO',
  moneda: 'PEN',
  monto: 200,
  estadoDeposito: 'PENDIENTE_PROVEIDO',
  fechaEmision: '2026-12-01T10:00:00Z',
  versionControl: 0,
  creadoEn: '2026-12-01T10:00:00Z',
  actualizadoEn: '2026-12-01T10:00:00Z',
})

const fillDepositoForm = () => {
  fireEvent.change(screen.getByLabelText(/Número de Depósito/i), { target: { value: 'DEP-2026-0099' } })
  fireEvent.change(screen.getByLabelText(/^Depositante/i), { target: { value: 'BANCO DE LA NACION' } })
  fireEvent.change(screen.getByLabelText(/^Monto/i), { target: { value: '350.00' } })
  fireEvent.change(screen.getByLabelText(/Fecha de Emisión/i), { target: { value: '2026-12-02T10:30' } })
  fireEvent.change(screen.getByLabelText(/Órgano Jurisdiccional/i), { target: { value: '1ER JUZGADO CIVIL' } })
  fireEvent.change(screen.getByLabelText(/^Secretario/i), { target: { value: 'CARLOS MENDOZA' } })
  fireEvent.change(screen.getByLabelText(/^Demandante/i), { target: { value: 'MARIA QUISPE' } })
  fireEvent.change(screen.getByLabelText(/^Demandado/i), { target: { value: 'JUAN PEREZ' } })
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe.each([
  {
    name: 'AltaDepositoPanel',
    renderPanel: () =>
      render(
        <AltaDepositoPanel
          canRegister={true}
          canConsultExpediente={true}
          canConsultBeneficiario={true}
          canConsultAsociaciones={true}
        />
      ),
    expPreviewTestId: 'alta-deposito-expediente-preview',
    benPreviewTestId: 'alta-deposito-asociacion-preview',
    submitBtnRegex: /Enviar Solicitud de Alta/i,
    // TASK-100D: en el alta no se afirma disponibilidad, porque la verificación no incluye
    // solicitudes ALTA_DEPOSITO pendientes con el mismo número.
    disponibleRe: (num: string) => new RegExp(`No existe un depósito registrado con el número "${num}"`, 'i'),
  },
])('TASK-97 (Bloque 5): $name — Identificadores de negocio y concurrencia segura', ({
  renderPanel,
  expPreviewTestId,
  benPreviewTestId,
  submitBtnRegex,
  disponibleRe,
}) => {
  it('1-2. busca expediente por número oficial y beneficiario por DNI sin requerir IDs internos', async () => {
    const expSpy = vi
      .spyOn(judicialService, 'getExpedienteByNumero')
      .mockResolvedValue(makeExp(22, '00123-2026-0-0501-JR-CI-01'))
    const dniSpy = vi
      .spyOn(judicialService, 'buscarBeneficiarioPorDni')
      .mockResolvedValue(makeBenBusqueda(77, '44556677', 'LUCIA'))
    const assocSpy = vi
      .spyOn(judicialService, 'getAsociacionHistorial')
      .mockResolvedValue([makeAssoc(501, 77, 22)])

    renderPanel()

    fireEvent.change(screen.getByRole('textbox', { name: /^Número de Expediente/i }), {
      target: { value: '  00123-2026-0-0501-JR-CI-01  ' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))

    // TASK-UX-03 (B): la vista previa identifica por número oficial, sin código interno.
    expect(await screen.findByTestId(expPreviewTestId)).toHaveTextContent('00123-2026-0-0501-JR-CI-01')
    expect(screen.getByTestId(expPreviewTestId)).not.toHaveTextContent('#22')
    expect(expSpy).toHaveBeenCalledWith('00123-2026-0-0501-JR-CI-01', expect.any(AbortSignal))

    fireEvent.change(screen.getByRole('textbox', { name: /^DNI de Beneficiario/i }), { target: { value: ' 44556677 ' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario y Asociación/i }))

    expect(await screen.findByTestId(benPreviewTestId)).toHaveTextContent('LUCIA')
    expect(screen.getByTestId(benPreviewTestId)).toHaveTextContent('DNI ****6677')
    expect(screen.getByTestId(benPreviewTestId)).not.toHaveTextContent('#77')
    expect(dniSpy).toHaveBeenCalledWith('44556677', expect.any(AbortSignal))
    expect(assocSpy).toHaveBeenCalledWith(77, 22, expect.any(AbortSignal))
  })

  it('3-4. permite búsqueda explícita por ID y rechaza IDs inválidos o DNI inválido', async () => {
    const expIdSpy = vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(makeExp(5, 'EXP-5'))
    const benIdSpy = vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(makeBenJudicial(9, '87654321', 'ANA'))
    vi.spyOn(judicialService, 'getAsociacionHistorial').mockResolvedValue([makeAssoc(300, 9, 5)])

    renderPanel()

    // DNI inválido en modo por defecto
    fireEvent.change(screen.getByRole('textbox', { name: /^Número de Expediente/i }), { target: { value: 'EXP-5' } })
    // Cambiar expediente a modo ID y probar IDs inválidos
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])

    // TASK-UX-04E-FIX-01 (H1): lo escrito se conserva tal cual y la verificación lo rechaza (lista original completa).
    for (const invalid of ['12abc', '0', '-5', '1.5', '9007199254740992']) {
      fireEvent.change(screen.getByRole('textbox', { name: /^ID de Expediente/i }), { target: { value: invalid } })
      expect(screen.getByRole('textbox', { name: /^ID de Expediente/i })).toHaveValue(invalid)
      fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
      expect(screen.getByText(/ID de expediente numérico positivo/i)).toBeInTheDocument()
    }
    expect(expIdSpy).not.toHaveBeenCalled()

    // ID válido de expediente
    fireEvent.change(screen.getByRole('textbox', { name: /^ID de Expediente/i }), { target: { value: '5' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(await screen.findByTestId(expPreviewTestId)).toHaveTextContent('EXP-5')

    // DNI inválido en beneficiario
    fireEvent.change(screen.getByRole('textbox', { name: /^DNI de Beneficiario/i }), { target: { value: '123' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario y Asociación/i }))
    expect(screen.getByText(/DNI válido de 8 dígitos/i)).toBeInTheDocument()

    // Cambiar beneficiario a modo ID, rechazar inválido y luego validar ID 9
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[1])
    // TASK-UX-04E-FIX-01 (H7): el DNI del criterio anterior no se conserva al cambiar a ID interno.
    expect(screen.getByRole('textbox', { name: /^ID de Beneficiario/i })).toHaveValue('')
    // H1: «12abc» se conserva tal cual (no se convierte en «12») y la verificación lo rechaza; también «0».
    for (const invalido of ['12abc', '0']) {
      fireEvent.change(screen.getByRole('textbox', { name: /^ID de Beneficiario/i }), { target: { value: invalido } })
      expect(screen.getByRole('textbox', { name: /^ID de Beneficiario/i })).toHaveValue(invalido)
      fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario y Asociación/i }))
      expect(screen.getByText(/ID de beneficiario numérico positivo/i)).toBeInTheDocument()
    }
    expect(benIdSpy).not.toHaveBeenCalled()

    fireEvent.change(screen.getByRole('textbox', { name: /^ID de Beneficiario/i }), { target: { value: '9' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario y Asociación/i }))
    expect(await screen.findByTestId(benPreviewTestId)).toHaveTextContent('ANA')
  }, 15000)

  it('5-8. cancela solicitudes al editar o cambiar modo y descarta respuestas o errores tardíos', async () => {
    const a = deferred<ExpedienteJudicial>()
    const b = deferred<ExpedienteJudicial>()
    const signals: (AbortSignal | undefined)[] = []
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation((num, signal) => {
      signals.push(signal)
      return num === '00101-2026-0-0501-JR-CI-01' ? a.promise : b.promise
    })

    renderPanel()

    const expInput = screen.getByRole('textbox', { name: /^Número de Expediente/i })
    fireEvent.change(expInput, { target: { value: '00101-2026-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(signals[0]?.aborted).toBe(false)

    // Editar criterio mientras A está pendiente: aborta A y descarta su respuesta tardía
    fireEvent.change(expInput, { target: { value: '00102-2026-0-0501-JR-CI-01' } })
    expect(signals[0]?.aborted).toBe(true)

    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    await terminar(b, { valor: makeExp(20, '00102-2026-0-0501-JR-CI-01') })
    expect(await screen.findByTestId(expPreviewTestId)).toHaveTextContent('00102-2026-0-0501-JR-CI-01')

    // Error tardío de A no reemplaza resultado de B
    await terminar(a, { error: new ApiError(404, 'No encontrado') })
    expect(screen.getByTestId(expPreviewTestId)).toHaveTextContent('00102-2026-0-0501-JR-CI-01')
    expect(screen.queryByText(/no encontrado/i)).not.toBeInTheDocument()

    // Cambiar de modo durante una solicitud pendiente aborta e invalida
    const c = deferred<ExpedienteJudicial>()
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementationOnce((_n, s) => {
      signals.push(s)
      return c.promise
    })
    // TASK-UX-03 (E): el expediente verificado queda bloqueado; para buscar otro se usa «Cambiar expediente».
    expect(expInput).toHaveAttribute('readonly')
    fireEvent.click(screen.getByRole('button', { name: /Cambiar expediente/i }))
    expect(expInput).toHaveValue('')
    fireEvent.change(expInput, { target: { value: '00103-2026-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(signals[2]?.aborted).toBe(false)

    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])
    expect(signals[2]?.aborted).toBe(true)

    await terminar(c, { valor: makeExp(30, '00103-2026-0-0501-JR-CI-01') })
    expect(screen.queryByTestId(expPreviewTestId)).not.toBeInTheDocument()
  })

  it('9-10. aborta búsquedas al desmontar y protege verificación de duplicidad de depósito ante concurrencia', async () => {
    const expSignals: (AbortSignal | undefined)[] = []
    const depSignals: (AbortSignal | undefined)[] = []
    const depA = deferred<DepositoJudicial>()
    const depB = deferred<DepositoJudicial>()

    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation((_n, s) => {
      expSignals.push(s)
      return new Promise(() => {})
    })
    vi.spyOn(judicialService, 'getDepositoByNumero').mockImplementation((num, s) => {
      depSignals.push(s)
      return num === 'DEP-A' ? depA.promise : depB.promise
    })

    const view = renderPanel()

    // Concurrencia en verificación de duplicidad: A luego B
    const numDepInput = screen.getByLabelText(/Número de Depósito/i)
    fireEvent.change(numDepInput, { target: { value: 'DEP-A' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar N°/i }))
    expect(depSignals[0]?.aborted).toBe(false)

    fireEvent.change(numDepInput, { target: { value: 'DEP-B' } })
    expect(depSignals[0]?.aborted).toBe(true)

    fireEvent.click(screen.getByRole('button', { name: /Verificar N°/i }))
    await terminar(depB, { error: new ApiError(404, 'Not Found') })
    expect(screen.getByText(disponibleRe('DEP-B'))).toBeInTheDocument()

    // Respuesta tardía de A (duplicado) no sobrescribe disponibilidad de B
    await terminar(depA, { valor: makeDeposito(99, 'DEP-A') })
    expect(screen.getByText(disponibleRe('DEP-B'))).toBeInTheDocument()
    expect(screen.queryByText(/Ya existe el depósito #99/i)).not.toBeInTheDocument()

    // Editar número de depósito limpia aviso previo
    fireEvent.change(numDepInput, { target: { value: 'DEP-C' } })
    expect(screen.queryByText(disponibleRe('DEP-B'))).not.toBeInTheDocument()

    // Iniciar búsqueda de expediente y desmontar: debe abortar
    fireEvent.change(screen.getByRole('textbox', { name: /^Número de Expediente/i }), { target: { value: '00101-2026-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(expSignals[0]?.aborted).toBe(false)

    view.unmount()
    expect(expSignals[0]?.aborted).toBe(true)
  })

  it('11-12. invalida expediente/beneficiario al editar y bloquea envío si los criterios no coinciden', async () => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(makeExp(22, '00022-2026-0-0501-JR-CI-01'))
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockResolvedValue(makeBenBusqueda(77, '44556677', 'LUCIA'))
    vi.spyOn(judicialService, 'getAsociacionHistorial').mockResolvedValue([makeAssoc(501, 77, 22)])
    // TASK-77F: el alta directa está retirada; nunca se invoca POST /depositos
    const apiPostSpy = vi.spyOn(apiClient, 'post')
    const crearSolSpy = vi.spyOn(judicialService, 'crearSolicitudCambio')

    renderPanel()

    fireEvent.change(screen.getByRole('textbox', { name: /^Número de Expediente/i }), {
      target: { value: '00022-2026-0-0501-JR-CI-01' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(await screen.findByTestId(expPreviewTestId)).toBeInTheDocument()

    fireEvent.change(screen.getByRole('textbox', { name: /^DNI de Beneficiario/i }), { target: { value: '44556677' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario y Asociación/i }))
    expect(await screen.findByTestId(benPreviewTestId)).toBeInTheDocument()

    fillDepositoForm()
    expect(screen.getByRole('button', { name: submitBtnRegex })).toBeEnabled()

    // TASK-UX-03 (E): el DNI verificado queda bloqueado; cambiarlo exige «Cambiar beneficiario», que invalida
    // la verificación de beneficiario/asociación y bloquea el envío.
    expect(screen.getByRole('textbox', { name: /^DNI de Beneficiario/i })).toHaveAttribute('readonly')
    fireEvent.click(screen.getByRole('button', { name: /Cambiar beneficiario/i }))
    fireEvent.change(screen.getByRole('textbox', { name: /^DNI de Beneficiario/i }), { target: { value: '99887766' } })
    expect(screen.queryByTestId(benPreviewTestId)).not.toBeInTheDocument()

    expect(screen.getByRole('button', { name: submitBtnRegex })).toBeDisabled()
    fireEvent.click(screen.getByRole('button', { name: submitBtnRegex }))
    expect(screen.getByText(/Debe comprobar que el beneficiario existe y tiene una asociación activa, autorizada y vigente/i)).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(apiPostSpy).not.toHaveBeenCalledWith('/depositos', expect.anything())
    expect(crearSolSpy).not.toHaveBeenCalled()

    // Editar expediente invalida expediente y bloquea envío
    fireEvent.change(screen.getByRole('textbox', { name: /^DNI de Beneficiario/i }), { target: { value: '' } })
    fireEvent.click(screen.getByRole('button', { name: /Cambiar expediente/i }))
    fireEvent.change(screen.getByRole('textbox', { name: /^Número de Expediente/i }), {
      target: { value: '00099-2026-0-0501-JR-CI-01' },
    })
    expect(screen.queryByTestId(expPreviewTestId)).not.toBeInTheDocument()

    expect(screen.getByRole('button', { name: submitBtnRegex })).toBeDisabled()
    fireEvent.click(screen.getByRole('button', { name: submitBtnRegex }))
    expect(screen.getByText(/Debe verificar la existencia del expediente/i)).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(apiPostSpy).not.toHaveBeenCalledWith('/depositos', expect.anything())
    expect(crearSolSpy).not.toHaveBeenCalled()
  })
})
