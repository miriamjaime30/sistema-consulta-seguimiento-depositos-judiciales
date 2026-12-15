import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'
import type {
  AsociacionBeneficiario,
  BeneficiarioJudicial,
  ExpedienteJudicial,
} from '../types/expediente.types'

/**
 * TASK-110 (C2 de TASK-109): selección segura del expediente al crear una asociación.
 * La asociación solo se envía con un expediente verificado en pantalla y con su `idExpediente`;
 * nunca con un ID anterior que haya quedado en el campo. Los servicios simulados ignoran la señal
 * a propósito (peor caso): el componente debe descartar por sí mismo las respuestas tardías.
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

const BENEFICIARIO: BeneficiarioJudicial = {
  idBeneficiario: 30,
  dni: '30303030',
  nombres: 'Carmen',
  apellidos: 'Sintetico',
  creadoEn: '2026-12-02T12:00:00Z',
}

const expediente = (idExpediente: number, numeroExpediente: string): ExpedienteJudicial => ({
  idExpediente,
  numeroExpediente,
  anio: 2026,
  codigoDistritoJudicial: '0501',
  tipoOrgano: 'JR',
  especialidad: 'CI',
  numeroJuzgado: '01',
  estado: 'EN_TRAMITE',
  creadoEn: '2026-12-02T12:00:00Z',
  actualizadoEn: '2026-12-02T12:00:00Z',
})

const EXP_A = expediente(40, '00040-2026-0-0501-JR-CI-01')
const EXP_B = expediente(41, '00041-2026-0-0501-JR-CI-01')

const asociacion = (idExpediente: number): AsociacionBeneficiario => ({
  idRelacion: 900,
  idBeneficiario: 30,
  idExpediente,
  relacionExpediente: 'DEMANDANTE',
  fechaInicio: '2026-12-02T15:00:00Z',
  estadoAsociacion: 'ACTIVO',
  autorizado: true,
  creadoEn: '2026-12-02T15:00:00Z',
})

const renderPanel = () =>
  render(<BeneficiariosPanel canRegister={true} canConsultBeneficiario={true} canConsultExpediente={true} />)

const benefIdInput = () => screen.getByLabelText(/^ID de Beneficiario/i) as HTMLInputElement
const expIdInput = () => screen.getByLabelText(/^ID de Expediente/i) as HTMLInputElement
const expNumInput = () => screen.getByLabelText(/Buscar Expediente por Número/i) as HTMLInputElement
const buscarExpPorNumero = () => fireEvent.click(screen.getByRole('button', { name: /Buscar por N°/i }))
const verificarExpPorId = () => fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
const crearAsociacion = () => fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))

const verificarBeneficiario = async () => {
  fireEvent.change(benefIdInput(), { target: { value: '30' } })
  fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario/i }))
  expect(await screen.findByTestId('beneficiario-preview')).toHaveTextContent('Beneficiario: Carmen Sintetico')
}

const verificarExpedienteAPorNumero = async () => {
  fireEvent.change(expNumInput(), { target: { value: '00040-2026-0-0501-JR-CI-01' } })
  buscarExpPorNumero()
  expect(await screen.findByTestId('expediente-preview')).toHaveTextContent('Expediente: 00040-2026-0-0501-JR-CI-01')
  expect(expIdInput().value).toBe('40')
}

const MENSAJE_VERIFICAR = /Verifique el expediente \(por número o por ID\)/i
const MENSAJE_ESPERAR = /Espere a que termine la búsqueda del expediente/i

describe('TASK-110 (C2): selección segura del expediente en BeneficiariosPanel', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('A verificado y búsqueda de B en curso: el envío queda bloqueado', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BENEFICIARIO)
    const lentoB = deferred<ExpedienteJudicial>()
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation((numero) =>
      numero === '00040-2026-0-0501-JR-CI-01' ? Promise.resolve(EXP_A) : lentoB.promise
    )
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(40))

    renderPanel()
    await verificarBeneficiario()
    await verificarExpedienteAPorNumero()

    fireEvent.change(expNumInput(), { target: { value: '00041-2026-0-0501-JR-CI-01' } })
    buscarExpPorNumero()
    crearAsociacion()

    expect(await screen.findByText(MENSAJE_ESPERAR)).toBeInTheDocument()
    expect(screen.queryByTestId('expediente-preview')).not.toBeInTheDocument()
    expect(expIdInput().value).toBe('')
    expect(crearSpy).not.toHaveBeenCalled()

    // Al terminar la búsqueda de B, la selección vigente es B y se envía exactamente su ID.
    await act(async () => {
      lentoB.resolve(EXP_B)
      await lentoB.promise
    })
    expect(await screen.findByTestId('expediente-preview')).toHaveTextContent('Expediente: 00041-2026-0-0501-JR-CI-01')
    crearAsociacion()
    await waitFor(() => expect(crearSpy).toHaveBeenCalledTimes(1))
    expect(crearSpy).toHaveBeenCalledWith({
      idBeneficiario: 30,
      idExpediente: 41,
      relacionExpediente: 'DEMANDANTE',
      observacion: undefined,
      // TASK-UX-03 (C): identificadores de negocio verificados para la comprobación del backend.
      numeroExpedienteVerificado: '00041-2026-0-0501-JR-CI-01',
      dniBeneficiarioVerificado: '30303030',
    })
  })

  it('A verificado y se busca B: el ID de A deja de ser utilizable', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BENEFICIARIO)
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation((numero) =>
      numero === '00040-2026-0-0501-JR-CI-01'
        ? Promise.resolve(EXP_A)
        : Promise.reject(new ApiError(404, 'Not Found'))
    )
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(40))

    renderPanel()
    await verificarBeneficiario()
    await verificarExpedienteAPorNumero()

    // Editar el número buscado invalida de inmediato la selección de A y el ID que completó.
    fireEvent.change(expNumInput(), { target: { value: '00041-2026-0-0501-JR-CI-01' } })
    expect(screen.queryByTestId('expediente-preview')).not.toBeInTheDocument()
    expect(expIdInput().value).toBe('')
    crearAsociacion()
    expect(await screen.findByText(/El ID del expediente debe ser un entero positivo/i)).toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()

    // B no existe: sigue sin haber selección y volver a escribir el ID de A no lo verifica.
    buscarExpPorNumero()
    expect(await screen.findByText(/No se encontró un expediente con el número oficial indicado/i)).toBeInTheDocument()
    fireEvent.change(expIdInput(), { target: { value: '40' } })
    crearAsociacion()
    expect(await screen.findByText(MENSAJE_VERIFICAR)).toBeInTheDocument()
    expect(screen.queryByTestId('expediente-preview')).not.toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()
  })

  it('A verificado por ID y búsqueda por número de B sin resultado: el ID de A del campo no se envía', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BENEFICIARIO)
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP_A)
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockRejectedValue(new ApiError(404, 'Not Found'))
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(40))

    renderPanel()
    await verificarBeneficiario()
    fireEvent.change(expIdInput(), { target: { value: '40' } })
    verificarExpPorId()
    expect(await screen.findByTestId('expediente-preview')).toHaveTextContent('Expediente: 00040-2026-0-0501-JR-CI-01')

    fireEvent.change(expNumInput(), { target: { value: '00041-2026-0-0501-JR-CI-01' } })
    buscarExpPorNumero()
    expect(await screen.findByText(/No se encontró un expediente con el número oficial indicado/i)).toBeInTheDocument()
    // El ID escrito a mano se conserva, pero ya no corresponde a ninguna selección verificada.
    expect(expIdInput().value).toBe('40')
    crearAsociacion()
    expect(await screen.findByText(MENSAJE_VERIFICAR)).toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()
  })

  it('un ID de expediente introducido a mano y no verificado bloquea el envío', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BENEFICIARIO)
    const getExpSpy = vi.spyOn(judicialService, 'getExpediente')
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(999))

    renderPanel()
    await verificarBeneficiario()
    fireEvent.change(expIdInput(), { target: { value: '999' } })
    crearAsociacion()

    expect(await screen.findByText(MENSAJE_VERIFICAR)).toBeInTheDocument()
    expect(screen.queryByTestId('expediente-preview')).not.toBeInTheDocument()
    expect(getExpSpy).not.toHaveBeenCalled()
    expect(crearSpy).not.toHaveBeenCalled()
  })

  it('un expediente verificado y luego editado en el campo ID no se envía', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BENEFICIARIO)
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP_A)
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(40))

    renderPanel()
    await verificarBeneficiario()
    fireEvent.change(expIdInput(), { target: { value: '40' } })
    verificarExpPorId()
    await screen.findByTestId('expediente-preview')

    fireEvent.change(expIdInput(), { target: { value: '41' } })
    expect(screen.queryByTestId('expediente-preview')).not.toBeInTheDocument()
    crearAsociacion()
    expect(await screen.findByText(MENSAJE_VERIFICAR)).toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()
  })

  it('buscar un expediente inexistente bloquea el envío', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BENEFICIARIO)
    vi.spyOn(judicialService, 'getExpediente').mockRejectedValue(new ApiError(404, 'Not Found'))
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(77))

    renderPanel()
    await verificarBeneficiario()
    fireEvent.change(expIdInput(), { target: { value: '77' } })
    verificarExpPorId()

    expect(
      await screen.findByText(/No se encontró un expediente con el código interno indicado/i)
    ).toBeInTheDocument()
    crearAsociacion()
    expect(await screen.findByText(MENSAJE_VERIFICAR)).toBeInTheDocument()
    expect(screen.queryByTestId('expediente-preview')).not.toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()
  })

  it('una respuesta que no corresponde al ID solicitado no se convierte en selección', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BENEFICIARIO)
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP_B)
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(41))

    renderPanel()
    await verificarBeneficiario()
    fireEvent.change(expIdInput(), { target: { value: '40' } })
    verificarExpPorId()

    expect(
      await screen.findByText(/La respuesta del servidor no corresponde al expediente solicitado/i)
    ).toBeInTheDocument()
    expect(screen.queryByTestId('expediente-preview')).not.toBeInTheDocument()
    crearAsociacion()
    expect(await screen.findByText(MENSAJE_VERIFICAR)).toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()
  })

  it('la respuesta tardía de A tras iniciar la búsqueda de B no restaura la selección de A', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BENEFICIARIO)
    const lentoA = deferred<ExpedienteJudicial>()
    const lentoB = deferred<ExpedienteJudicial>()
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation((numero) =>
      numero === '00040-2026-0-0501-JR-CI-01' ? lentoA.promise : lentoB.promise
    )
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(41))

    renderPanel()
    await verificarBeneficiario()
    fireEvent.change(expNumInput(), { target: { value: '00040-2026-0-0501-JR-CI-01' } })
    buscarExpPorNumero()
    fireEvent.change(expNumInput(), { target: { value: '00041-2026-0-0501-JR-CI-01' } })
    buscarExpPorNumero()

    // A responde tarde: se descarta y no completa ni el campo ni la vista previa.
    await act(async () => {
      lentoA.resolve(EXP_A)
      await lentoA.promise
    })
    expect(screen.queryByTestId('expediente-preview')).not.toBeInTheDocument()
    expect(expIdInput().value).toBe('')
    crearAsociacion()
    expect(await screen.findByText(MENSAJE_ESPERAR)).toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()

    await act(async () => {
      lentoB.resolve(EXP_B)
      await lentoB.promise
    })
    expect(await screen.findByTestId('expediente-preview')).toHaveTextContent('Expediente: 00041-2026-0-0501-JR-CI-01')
    expect(expIdInput().value).toBe('41')
    crearAsociacion()
    await waitFor(() => expect(crearSpy).toHaveBeenCalledTimes(1))
    expect(crearSpy).toHaveBeenCalledWith(expect.objectContaining({ idBeneficiario: 30, idExpediente: 41 }))
    expect(crearSpy).not.toHaveBeenCalledWith(expect.objectContaining({ idExpediente: 40 }))
  })

  it('la selección verificada del beneficiario sigue siendo obligatoria con un expediente verificado', async () => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(EXP_A)
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(40))

    renderPanel()
    await verificarExpedienteAPorNumero()
    fireEvent.change(benefIdInput(), { target: { value: '30' } })
    crearAsociacion()

    expect(await screen.findByText(/Verifique el beneficiario/i)).toBeInTheDocument()
    expect(screen.queryByTestId('beneficiario-preview')).not.toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()
  })

  it('flujo válido: beneficiario y expediente verificados crean la asociación con los IDs mostrados', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BENEFICIARIO)
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(EXP_A)
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(40))

    renderPanel()
    await verificarBeneficiario()
    await verificarExpedienteAPorNumero()
    fireEvent.change(screen.getByLabelText(/Observación/i), { target: { value: 'Registro sintético' } })
    crearAsociacion()

    await waitFor(() => expect(crearSpy).toHaveBeenCalledTimes(1))
    expect(crearSpy).toHaveBeenCalledWith({
      idBeneficiario: 30,
      idExpediente: 40,
      relacionExpediente: 'DEMANDANTE',
      observacion: 'Registro sintético',
      numeroExpedienteVerificado: '00040-2026-0-0501-JR-CI-01',
      dniBeneficiarioVerificado: '30303030',
    })
    expect(await screen.findByText(/Asociación confirmada por el servidor/i)).toBeInTheDocument()
    expect(screen.queryByText(MENSAJE_VERIFICAR)).not.toBeInTheDocument()
    expect(screen.queryByText(MENSAJE_ESPERAR)).not.toBeInTheDocument()
  })
})
