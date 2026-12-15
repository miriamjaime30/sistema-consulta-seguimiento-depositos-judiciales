import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react'
import { ModificacionDepositoPanel } from '../components/judicial/ModificacionDepositoPanel'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'
import type { DepositoJudicial, DepositoVersion } from '../types/deposito.types'

function createDeferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const makeDeposito = (id: number, numero: string): DepositoJudicial => ({
  idDeposito: id,
  idExpediente: 2,
  idBeneficiario: 7,
  numeroDeposito: numero,
  depositante: `DEPOSITANTE ${id}`,
  moneda: 'PEN',
  monto: 500 + id,
  estadoDeposito: 'PENDIENTE_PROVEIDO',
  fechaEmision: '2026-12-02T12:00:00Z',
  versionControl: 0,
  creadoEn: '2026-12-02T12:00:00Z',
  actualizadoEn: '2026-12-02T12:00:00Z',
})

const makeVersion = (idVersion: number, idDeposito: number, numero: string): DepositoVersion => ({
  idVersion,
  idDeposito,
  numeroDeposito: numero,
  depositante: `DEPOSITANTE ${idDeposito}`,
  moneda: 'PEN',
  monto: 500 + idDeposito,
  organoJurisdiccional: `JUZGADO ${idDeposito}`,
  secretario: `SEC ${idDeposito}`,
  demandante: `DEMANDANTE ${idDeposito}`,
  demandado: `DEMANDADO ${idDeposito}`,
  motivoDeposito: `MOTIVO ${idDeposito}`,
  esVigente: true,
  creadoEn: '2026-12-02T12:00:00Z',
})

describe('TASK-95 (Bloque 3): ModificacionDepositoPanel — Concurrencia, Integridad e Invalidación', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('1-3 y 8. búsqueda por ID seguida de búsqueda por número: respuesta tardía o error tardío no sobrescriben ni apagan loading', async () => {
    const depId1 = createDeferred<DepositoJudicial>()
    const verId1 = createDeferred<DepositoVersion>()
    const depNum2 = createDeferred<DepositoJudicial>()
    const verNum2 = createDeferred<DepositoVersion>()

    const signals: AbortSignal[] = []
    vi.spyOn(judicialService, 'getDeposito').mockImplementation((_id, signal) => {
      if (signal) signals.push(signal)
      return depId1.promise
    })
    vi.spyOn(judicialService, 'getDepositoByNumero').mockImplementation((_num, signal) => {
      if (signal) signals.push(signal)
      return depNum2.promise
    })
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockImplementation((id, signal) => {
      if (signal) signals.push(signal)
      return id === 10 ? verId1.promise : verNum2.promise
    })

    render(<ModificacionDepositoPanel canRegister={true} />)

    // 1. Inicia búsqueda por ID=10 (queda pendiente)
    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '10' } })
    const btnPorId = screen.getByRole('button', { name: /Consultar Depósito y Versión Vigente/i })
    fireEvent.click(btnPorId)

    // 2. Inicia búsqueda por número DEP-20 -> debe abortar la primera
    fireEvent.change(screen.getByLabelText(/Número de Depósito a Modificar/i), {
      target: { value: 'DEP-20' },
    })
    const btnPorNum = screen.getByRole('button', { name: /Buscar por N° de Depósito/i })
    fireEvent.click(btnPorNum)

    expect(signals[0]?.aborted).toBe(true)
    expect(signals[1]?.aborted).toBe(true)
    expect(btnPorNum).toBeDisabled()

    // 3. Error tardío de la primera búsqueda (ignorando AbortSignal en un mock) NO debe apagar loading ni mostrar error
    await act(async () => {
      depId1.reject(new ApiError(404, 'No encontrado tardío'))
      verId1.reject(new ApiError(404, 'No encontrado tardío'))
      await Promise.resolve()
    })
    expect(btnPorNum).toBeDisabled()
    expect(screen.queryByText(/No encontrado tardío/i)).not.toBeInTheDocument()

    // 4. Resuelve la segunda búsqueda (depósito #20)
    await act(async () => {
      depNum2.resolve(makeDeposito(20, 'DEP-20'))
      await Promise.resolve()
      verNum2.resolve(makeVersion(200, 20, 'DEP-20'))
      await Promise.resolve()
    })

    const resumen = await screen.findByTestId('modificacion-deposito-resumen')
    expect(resumen).toHaveTextContent('Depósito DEP-20')
    expect(resumen).not.toHaveTextContent('#20')
    expect(btnPorNum).not.toBeDisabled()

    // 5. Respuesta tardía de otra consulta simulada ya no puede sobrescribir #20
    const depId30 = createDeferred<DepositoJudicial>()
    const verId30 = createDeferred<DepositoVersion>()
    vi.spyOn(judicialService, 'getDeposito').mockReturnValueOnce(depId30.promise)
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockReturnValueOnce(verId30.promise)

    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '30' } })
    fireEvent.click(btnPorId)

    // Editar criterio cancela la búsqueda #30
    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '31' } })
    await act(async () => {
      depId30.resolve(makeDeposito(30, 'DEP-30'))
      verId30.resolve(makeVersion(300, 30, 'DEP-30'))
      await Promise.resolve()
    })
    expect(screen.queryByTestId('modificacion-deposito-resumen')).not.toBeInTheDocument()
  })

  it('4. bloquea la operación cuando deposito.idDeposito !== version.idDeposito', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(makeDeposito(3, 'DEP-3'))
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(makeVersion(99, 888, 'DEP-888'))

    render(<ModificacionDepositoPanel canRegister={true} />)

    fireEvent.change(screen.getByLabelText(/Número de Depósito a Modificar/i), { target: { value: 'DEP-3' } })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por N° de Depósito/i }))

    expect(
      await screen.findByText(/Inconsistencia detectada: la versión vigente recibida.*no corresponde al depósito #3/i)
    ).toBeInTheDocument()
    expect(screen.queryByTestId('modificacion-deposito-resumen')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Solicitar Modificación/i })).not.toBeInTheDocument()
  })

  it('5, 6 y 9. editar depNumInput o depIdInput invalida la selección e impide enviar modificación obsoleta', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(makeDeposito(3, 'DEP-3'))
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(makeVersion(5, 3, 'DEP-3'))
    const crearSpy = vi.spyOn(judicialService, 'crearSolicitudCambio')

    render(<ModificacionDepositoPanel canRegister={true} />)

    fireEvent.change(screen.getByLabelText(/Número de Depósito a Modificar/i), { target: { value: 'DEP-3' } })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por N° de Depósito/i }))
    expect(await screen.findByTestId('modificacion-deposito-resumen')).toBeInTheDocument()

    // Editar depNumInput invalida depósito y versión cargados
    fireEvent.change(screen.getByLabelText(/Número de Depósito a Modificar/i), { target: { value: 'DEP-OTRO' } })
    expect(screen.queryByTestId('modificacion-deposito-resumen')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Solicitar Modificación/i })).not.toBeInTheDocument()

    // Recarga por ID=3 y luego edita depIdInput
    vi.spyOn(judicialService, 'getDeposito').mockResolvedValue(makeDeposito(3, 'DEP-3'))
    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '3' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito y Versión Vigente/i }))
    expect(await screen.findByTestId('modificacion-deposito-resumen')).toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '99' } })
    expect(screen.queryByTestId('modificacion-deposito-resumen')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Solicitar Modificación/i })).not.toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()
  })

  it('7. desmontar el componente aborta las consultas pendientes (getDeposito y getVersionVigenteDeposito)', async () => {
    const depPending = createDeferred<DepositoJudicial>()
    const verPending = createDeferred<DepositoVersion>()
    const signals: AbortSignal[] = []

    vi.spyOn(judicialService, 'getDeposito').mockImplementation((_id, signal) => {
      if (signal) signals.push(signal)
      return depPending.promise
    })
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockImplementation((_id, signal) => {
      if (signal) signals.push(signal)
      return verPending.promise
    })

    const { unmount } = render(<ModificacionDepositoPanel canRegister={true} />)
    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '3' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito y Versión Vigente/i }))

    expect(signals.length).toBe(2)
    expect(signals.every((s) => !s.aborted)).toBe(true)

    unmount()
    expect(signals.every((s) => s.aborted)).toBe(true)

    await act(async () => {
      depPending.resolve(makeDeposito(3, 'DEP-3'))
      verPending.resolve(makeVersion(5, 3, 'DEP-3'))
      await Promise.resolve()
    })
    await waitFor(() => expect(true).toBe(true))
  })
})
