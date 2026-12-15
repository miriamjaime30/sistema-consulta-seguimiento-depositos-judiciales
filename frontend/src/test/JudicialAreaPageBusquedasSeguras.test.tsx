import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, act } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'
import type { ExpedienteJudicial } from '../types/expediente.types'
import type { DepositoJudicial } from '../types/deposito.types'

function createDeferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const makeExp = (id: number, numero: string): ExpedienteJudicial => ({
  idExpediente: id,
  numeroExpediente: numero,
  anio: 2026,
  codigoDistritoJudicial: '0501',
  tipoOrgano: 'JR',
  especialidad: 'CI',
  numeroJuzgado: '01',
  estado: 'EN_TRAMITE',
})

const makeDep = (id: number, numero: string): DepositoJudicial => ({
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

const renderPage = () => {
  vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
    id: '55555555-5555-4555-8555-555555555555',
    username: 'operador.judicial',
    correo: 'op@example.test',
    roles: ['PERSONAL_JUDICIAL'],
    authorities: ['EXPEDIENTE_CONSULTAR', 'DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR'],
    exp: Math.floor(Date.now() / 1000) + 900,
  })
  return render(
    <MemoryRouter>
      <AuthProvider>
        <JudicialAreaPage />
      </AuthProvider>
    </MemoryRouter>
  )
}

describe('TASK-96 (Bloque 4): JudicialAreaPage — Búsquedas seguras y concurrencia', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('1 y 2. rechaza 12abc, cero, negativos, decimales y valores fuera de rango seguro como ID', async () => {
    const getDepSpy = vi.spyOn(judicialService, 'getDeposito')
    const getExpSpy = vi.spyOn(judicialService, 'getExpediente')

    renderPage()

    // Cambiar ambos buscadores a modo Código Interno (ID)
    const idRadios = screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })
    fireEvent.click(idRadios[0]) // Expediente ID
    fireEvent.click(idRadios[1]) // Depósito ID

    const depInput = screen.getByRole('textbox', { name: /Código Interno de Depósito/i })
    const expInput = screen.getByRole('textbox', { name: /Código Interno de Expediente/i })
    const btnDep = screen.getByRole('button', { name: /Consultar Depósito/i })
    const btnExp = screen.getByRole('button', { name: /Consultar en Despacho/i })

    // TASK-UX-04E-FIX-01 (H1): el campo conserva exactamente lo escrito (nunca lo convierte en otro ID) y la
    // consulta lo rechaza; vuelve a cubrirse la lista original completa de TASK-96.
    for (const invalid of ['12abc', '0', '-5', '1.5', '9007199254740992']) {
      fireEvent.change(depInput, { target: { value: invalid } })
      expect(depInput).toHaveValue(invalid)
      fireEvent.click(btnDep)
      expect(await screen.findByText(/El código interno de depósito debe ser un entero positivo válido/i)).toBeInTheDocument()

      fireEvent.change(expInput, { target: { value: invalid } })
      expect(expInput).toHaveValue(invalid)
      fireEvent.click(btnExp)
      expect(await screen.findByText(/El código interno de expediente debe ser un entero positivo válido/i)).toBeInTheDocument()
    }

    expect(getDepSpy).not.toHaveBeenCalled()
    expect(getExpSpy).not.toHaveBeenCalled()
  })

  it('3 y 4. busca depósito correctamente por número oficial y por ID interno', async () => {
    const byNumSpy = vi
      .spyOn(judicialService, 'getDepositoByNumero')
      .mockResolvedValue(makeDep(12, 'DEP-2026-0012'))
    const byIdSpy = vi
      .spyOn(judicialService, 'getDeposito')
      .mockResolvedValue(makeDep(15, 'DEP-2026-0015'))

    renderPage()

    // Por número oficial (predeterminado)
    fireEvent.change(screen.getByRole('textbox', { name: /Número de Depósito Judicial/i }), {
      target: { value: '  DEP-2026-0012  ' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))
    expect(await screen.findByText(/N° Depósito: DEP-2026-0012/i)).toBeInTheDocument()
    expect(byNumSpy).toHaveBeenCalledWith('DEP-2026-0012', expect.any(AbortSignal))

    // Por Código Interno (ID)
    const idRadios = screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })
    fireEvent.click(idRadios[1])
    fireEvent.change(screen.getByRole('textbox', { name: /Código Interno de Depósito/i }), {
      target: { value: '15' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))
    expect(await screen.findByText(/N° Depósito: DEP-2026-0015/i)).toBeInTheDocument()
    expect(byIdSpy).toHaveBeenCalledWith(15, expect.any(AbortSignal))
  })

  it('5 y 6. distingue explícitamente expediente con número puramente numérico vs código interno', async () => {
    const byNumSpy = vi
      .spyOn(judicialService, 'getExpedienteByNumero')
      .mockResolvedValue(makeExp(99, '00001-2026-0-0501-JR-CI-01'))
    const byIdSpy = vi
      .spyOn(judicialService, 'getExpediente')
      .mockResolvedValue(makeExp(20260001, 'EXP-INT-20260001'))

    renderPage()

    // TASK-UX-03C (D6): en modo Número, «20260001» no se redistribuye en segmentos inventados: se conserva
    // tal cual, se informa el segmento verdadero y no se consulta.
    const numero = screen.getByRole('textbox', { name: /^Número de Expediente$/i }) as HTMLInputElement
    fireEvent.change(numero, { target: { value: '20260001' } })
    expect(numero.value).toBe('20260001')
    expect(screen.getByText(/El número secuencial \(4 a 6 dígitos\) admite como máximo 6 caracteres/)).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))
    expect(await screen.findByText(/Complete el número oficial del expediente/)).toBeInTheDocument()
    expect(byNumSpy).not.toHaveBeenCalled()
    expect(byIdSpy).not.toHaveBeenCalled()

    // Un número oficial completo (pegado con espacios como separadores) va a getExpedienteByNumero
    fireEvent.change(numero, { target: { value: '00001 2026 0 0501 jr ci 01' } })
    expect(numero.value).toBe('00001-2026-0-0501-JR-CI-01')
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))
    expect(await screen.findByRole('heading', { name: '00001-2026-0-0501-JR-CI-01' })).toBeInTheDocument()
    expect(byNumSpy).toHaveBeenCalledWith('00001-2026-0-0501-JR-CI-01', expect.any(AbortSignal))
    expect(byIdSpy).not.toHaveBeenCalled()

    // En modo Código Interno (ID), "20260001" va a getExpediente
    const idRadios = screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })
    fireEvent.click(idRadios[0])
    fireEvent.change(screen.getByRole('textbox', { name: /Código Interno de Expediente/i }), {
      target: { value: '20260001' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))
    expect(await screen.findByText('EXP-INT-20260001')).toBeInTheDocument()
    expect(byIdSpy).toHaveBeenCalledWith(20260001, expect.any(AbortSignal))
  })

  it('7, 8, 9 y 11. edición de criterios, respuesta tardía, error tardío y conservación de loading', async () => {
    const dep1 = createDeferred<DepositoJudicial>()
    const dep2 = createDeferred<DepositoJudicial>()
    const signals: AbortSignal[] = []

    vi.spyOn(judicialService, 'getDepositoByNumero').mockImplementation((num, signal) => {
      if (signal) signals.push(signal)
      return num === 'DEP-1' ? dep1.promise : dep2.promise
    })

    renderPage()

    const depInput = screen.getByRole('textbox', { name: /Número de Depósito Judicial/i })
    const btnDep = screen.getByRole('button', { name: /Consultar Depósito/i })

    // Búsqueda 1 (DEP-1) queda pendiente
    fireEvent.change(depInput, { target: { value: 'DEP-1' } })
    fireEvent.click(btnDep)
    expect(btnDep).toBeDisabled()

    // Búsqueda 2 (DEP-2) reemplaza y aborta DEP-1
    fireEvent.change(depInput, { target: { value: 'DEP-2' } })
    fireEvent.click(btnDep)
    expect(signals[0]?.aborted).toBe(true)
    expect(btnDep).toBeDisabled()

    // Error tardío de DEP-1 no apaga loading de DEP-2 ni muestra error
    await act(async () => {
      dep1.reject(new ApiError(404, 'Error tardío DEP-1'))
      await Promise.resolve()
    })
    expect(btnDep).toBeDisabled()
    expect(screen.queryByText(/Error tardío DEP-1/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/No se encontró un depósito/i)).not.toBeInTheDocument()

    // Resuelve DEP-2
    await act(async () => {
      dep2.resolve(makeDep(2, 'DEP-2'))
      await Promise.resolve()
    })
    expect(await screen.findByText(/N° Depósito: DEP-2/i)).toBeInTheDocument()
    expect(btnDep).not.toBeDisabled()

    // Editar criterio invalida resultado mostrado y cancela nueva búsqueda si estaba en vuelo
    const expPending = createDeferred<ExpedienteJudicial>()
    const expSignals: AbortSignal[] = []
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation((_n, signal) => {
      if (signal) expSignals.push(signal)
      return expPending.promise
    })

    const expInput = screen.getByRole('textbox', { name: /^Número de Expediente$/i })
    fireEvent.change(expInput, { target: { value: '00011-2026-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))
    expect(expSignals[0]?.aborted).toBe(false)

    // Editar campo cancela la búsqueda en vuelo y la respuesta tardía no muestra resultado
    fireEvent.change(expInput, { target: { value: '00012-2026-0-0501-JR-CI-01' } })
    expect(expSignals[0]?.aborted).toBe(true)

    await act(async () => {
      expPending.resolve(makeExp(1, '00011-2026-0-0501-JR-CI-01'))
      await Promise.resolve()
    })
    expect(screen.queryByText('00011-2026-0-0501-JR-CI-01')).not.toBeInTheDocument()
  })

  it('10. cancela consultas pendientes al desmontar el componente', async () => {
    const expPending = createDeferred<ExpedienteJudicial>()
    const depPending = createDeferred<DepositoJudicial>()
    const signals: AbortSignal[] = []

    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation((_n, signal) => {
      if (signal) signals.push(signal)
      return expPending.promise
    })
    vi.spyOn(judicialService, 'getDepositoByNumero').mockImplementation((_n, signal) => {
      if (signal) signals.push(signal)
      return depPending.promise
    })

    const { unmount } = renderPage()

    fireEvent.change(screen.getByRole('textbox', { name: /^Número de Expediente$/i }), {
      target: { value: '00100-2026-0-0501-JR-CI-01' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))

    fireEvent.change(screen.getByRole('textbox', { name: /Número de Depósito Judicial/i }), {
      target: { value: 'DEP-100' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))

    expect(signals.length).toBe(2)
    expect(signals.every((s) => !s.aborted)).toBe(true)

    unmount()
    expect(signals.every((s) => s.aborted)).toBe(true)

    await act(async () => {
      expPending.resolve(makeExp(100, '00100-2026-0-0501-JR-CI-01'))
      depPending.resolve(makeDep(100, 'DEP-100'))
      await Promise.resolve()
    })
  })
})
