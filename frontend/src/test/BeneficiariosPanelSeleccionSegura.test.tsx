import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { judicialService } from '../services/judicial.service'
import type {
  AsociacionBeneficiario,
  BeneficiarioBusqueda,
  BeneficiarioJudicial,
  ExpedienteJudicial,
} from '../types/expediente.types'

/**
 * TASK-94 · Bloque 1 (A2 / B6 / B7): selección segura de beneficiarios por DNI e ID.
 * Los servicios simulados ignoran la señal a propósito (peor caso): el componente debe descartar
 * por sí mismo las respuestas que llegan después de cancelar.
 */

interface Deferred<T> {
  promise: Promise<T>
  resolve: (value: T) => void
  reject: (reason: unknown) => void
}

const deferred = <T,>(): Deferred<T> => {
  let resolve!: (value: T) => void
  let reject!: (reason: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const busqueda = (idBeneficiario: number, dni: string, nombres: string): BeneficiarioBusqueda => ({
  idBeneficiario,
  dni,
  nombres,
  apellidos: 'Sintetico',
})

const beneficiario = (idBeneficiario: number, dni: string, nombres: string): BeneficiarioJudicial => ({
  idBeneficiario,
  dni,
  nombres,
  apellidos: 'Sintetico',
  telefono: '999888777',
  correo: 'persona.sintetica@example.test',
  direccion: 'Jr. Ficticio 123',
  creadoEn: '2026-12-02T12:00:00Z',
})

const EXPEDIENTE: ExpedienteJudicial = {
  idExpediente: 40,
  numeroExpediente: 'EXP-2026-0040',
  anio: 2026,
  codigoDistritoJudicial: '0501',
  tipoOrgano: 'JR',
  especialidad: 'CI',
  numeroJuzgado: '01',
  estado: 'EN_TRAMITE',
  creadoEn: '2026-12-02T12:00:00Z',
  actualizadoEn: '2026-12-02T12:00:00Z',
}

const ASOCIACION: AsociacionBeneficiario = {
  idRelacion: 900,
  idBeneficiario: 30,
  idExpediente: 40,
  relacionExpediente: 'DEMANDANTE',
  fechaInicio: '2026-12-02T15:00:00Z',
  estadoAsociacion: 'ACTIVO',
  autorizado: true,
  creadoEn: '2026-12-02T15:00:00Z',
}

const renderPanel = () =>
  render(<BeneficiariosPanel canRegister={true} canConsultBeneficiario={true} canConsultExpediente={true} />)

const dniInput = () => screen.getByLabelText(/Buscar Beneficiario por DNI/i)
const idInput = () => screen.getByLabelText(/^ID de Beneficiario/i) as HTMLInputElement
const buscarPorDni = () => fireEvent.click(screen.getByRole('button', { name: /Buscar por DNI/i }))
const verificarPorId = () => fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario/i }))

describe('TASK-94 B1: selección segura de beneficiarios en BeneficiariosPanel', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('DNI A lento y DNI B rápido: prevalece B y la respuesta tardía de A se descarta', async () => {
    const lentoA = deferred<BeneficiarioBusqueda>()
    const signals: AbortSignal[] = []
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockImplementation((dni, signal) => {
      if (signal) signals.push(signal)
      return dni === '11111111' ? lentoA.promise : Promise.resolve(busqueda(22, '22222222', 'Beatriz'))
    })

    renderPanel()
    fireEvent.change(dniInput(), { target: { value: '11111111' } })
    buscarPorDni()
    fireEvent.change(dniInput(), { target: { value: '22222222' } })
    buscarPorDni()

    const preview = await screen.findByTestId('beneficiario-preview')
    expect(preview).toHaveTextContent('Beneficiario: Beatriz Sintetico')
    expect(idInput().value).toBe('22')

    await act(async () => {
      lentoA.resolve(busqueda(11, '11111111', 'Alberto'))
      await lentoA.promise
    })

    expect(signals[0].aborted).toBe(true)
    expect(screen.getByTestId('beneficiario-preview')).toHaveTextContent('Beneficiario: Beatriz Sintetico')
    expect(screen.getByTestId('beneficiario-preview')).not.toHaveTextContent('Alberto')
    expect(idInput().value).toBe('22')
  })

  it('búsqueda por DNI lenta y verificación por ID rápida comparten controlador: prevalece la última', async () => {
    const lentoDni = deferred<BeneficiarioBusqueda>()
    let dniSignal: AbortSignal | undefined
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockImplementation((_dni, signal) => {
      dniSignal = signal
      return lentoDni.promise
    })
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(beneficiario(30, '30303030', 'Carmen'))

    renderPanel()
    fireEvent.change(dniInput(), { target: { value: '18181818' } })
    buscarPorDni()
    // El operador escribe otro ID: cancela la búsqueda por DNI pendiente y verifica por ID.
    fireEvent.change(idInput(), { target: { value: '30' } })
    verificarPorId()

    expect(await screen.findByTestId('beneficiario-preview')).toHaveTextContent('Beneficiario: Carmen Sintetico')
    expect(dniSignal?.aborted).toBe(true)

    await act(async () => {
      lentoDni.resolve(busqueda(18, '18181818', 'Daniel'))
      await lentoDni.promise
    })

    expect(screen.getByTestId('beneficiario-preview')).toHaveTextContent('Beneficiario: Carmen Sintetico')
    expect(screen.getByTestId('beneficiario-preview')).not.toHaveTextContent('Daniel')
    expect(idInput().value).toBe('30')
  })

  it('editar el DNI tras seleccionar un beneficiario invalida la selección y la vista previa', async () => {
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockResolvedValue(busqueda(18, '18181818', 'Daniel'))

    renderPanel()
    fireEvent.change(dniInput(), { target: { value: '18181818' } })
    buscarPorDni()
    await screen.findByTestId('beneficiario-preview')
    expect(idInput().value).toBe('18')

    fireEvent.change(dniInput(), { target: { value: '1818181' } })

    expect(screen.queryByTestId('beneficiario-preview')).not.toBeInTheDocument()
    expect(idInput().value).toBe('')
  })

  it('editar el ID invalida la vista previa del beneficiario verificado', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(beneficiario(30, '30303030', 'Carmen'))

    renderPanel()
    fireEvent.change(idInput(), { target: { value: '30' } })
    verificarPorId()
    await screen.findByTestId('beneficiario-preview')

    fireEvent.change(idInput(), { target: { value: '31' } })
    expect(screen.queryByTestId('beneficiario-preview')).not.toBeInTheDocument()
  })

  it('no permite crear la asociación con una selección obsoleta y envía el ID verificado', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(beneficiario(30, '30303030', 'Carmen'))
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXPEDIENTE)
    const lentoDni = deferred<BeneficiarioBusqueda>()
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockReturnValue(lentoDni.promise)
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(ASOCIACION)

    renderPanel()
    fireEvent.change(screen.getByLabelText(/^ID de Expediente/i), { target: { value: '40' } })
    // TASK-110 (C2): el expediente también debe estar verificado para que el envío sea posible.
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    await screen.findByTestId('expediente-preview')

    // 1. ID escrito a mano sin verificar: no se envía.
    fireEvent.change(idInput(), { target: { value: '30' } })
    fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))
    expect(await screen.findByText(/Verifique el beneficiario/i)).toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()

    // 2. Selección verificada y luego editada: la vista previa antigua no habilita el envío.
    verificarPorId()
    await screen.findByTestId('beneficiario-preview')
    fireEvent.change(idInput(), { target: { value: '31' } })
    fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))
    expect(await screen.findByText(/Verifique el beneficiario/i)).toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()

    // 3. Consulta por DNI pendiente: la verificación todavía no ha terminado, no se envía.
    fireEvent.change(idInput(), { target: { value: '30' } })
    verificarPorId()
    await screen.findByTestId('beneficiario-preview')
    fireEvent.change(dniInput(), { target: { value: '18181818' } })
    buscarPorDni()
    fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))
    expect(await screen.findByText(/Verifique el beneficiario/i)).toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()

    // 4. La búsqueda por DNI termina: es la selección vigente y se envía exactamente su ID.
    await act(async () => {
      lentoDni.resolve(busqueda(30, '18181818', 'Carmen'))
      await lentoDni.promise
    })
    expect(await screen.findByTestId('beneficiario-preview')).toHaveTextContent('Beneficiario: Carmen Sintetico')
    expect(idInput().value).toBe('30')
    fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))
    await waitFor(() => expect(crearSpy).toHaveBeenCalledTimes(1))
    expect(crearSpy).toHaveBeenCalledWith({
      idBeneficiario: 30,
      idExpediente: 40,
      relacionExpediente: 'DEMANDANTE',
      observacion: undefined,
      numeroExpedienteVerificado: 'EXP-2026-0040',
      dniBeneficiarioVerificado: '18181818',
    })
  })

  it('cancela la búsqueda por DNI y la verificación por ID al desmontar el componente', async () => {
    let dniSignal: AbortSignal | undefined
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockImplementation((_dni, signal) => {
      dniSignal = signal
      return new Promise<BeneficiarioBusqueda>(() => {})
    })
    const view = renderPanel()
    fireEvent.change(dniInput(), { target: { value: '18181818' } })
    buscarPorDni()
    expect(dniSignal?.aborted).toBe(false)
    view.unmount()
    expect(dniSignal?.aborted).toBe(true)

    let idSignal: AbortSignal | undefined
    vi.spyOn(judicialService, 'getBeneficiario').mockImplementation((_id, signal) => {
      idSignal = signal
      return new Promise<BeneficiarioJudicial>(() => {})
    })
    const view2 = renderPanel()
    fireEvent.change(idInput(), { target: { value: '30' } })
    verificarPorId()
    expect(idSignal?.aborted).toBe(false)
    view2.unmount()
    expect(idSignal?.aborted).toBe(true)
  })

  it('no muestra el DNI completo ni el correo u otros datos personales en la vista previa', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(beneficiario(30, '45128934', 'Carmen'))

    renderPanel()
    fireEvent.change(idInput(), { target: { value: '30' } })
    verificarPorId()

    const preview = await screen.findByTestId('beneficiario-preview')
    expect(preview).toHaveTextContent('****8934')
    expect(preview.textContent).not.toContain('45128934')
    expect(document.body.textContent).not.toContain('45128934')
    expect(document.body.textContent).not.toContain('persona.sintetica@example.test')
    expect(document.body.textContent).not.toContain('999888777')
    expect(document.body.textContent).not.toContain('Jr. Ficticio 123')
  })
})
