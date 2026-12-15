import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { AuthProvider } from '../context/AuthContext'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'
import type { DepositoJudicial } from '../types/deposito.types'
import type {
  AsociacionBeneficiario,
  BeneficiarioBusqueda,
  ExpedienteJudicial,
  SolicitudActuacion,
  SolicitudCambio,
} from '../types/expediente.types'

/** TASK-UX-03 (B): la búsqueda por N° de expediente es el modo inicial; el código interno se elige explícitamente. */
const elegirModoIdExpediente = () => {
  const radio = screen.queryByLabelText(/Por ID de Expediente/i) as HTMLInputElement | null
  if (radio && !radio.checked) fireEvent.click(radio)
}

/**
 * TASK-94-FIX-01: propiedad del estado de carga.
 *
 * Escenario común a todas las pruebas:
 *   1. La consulta A comienza.
 *   2. La consulta B reemplaza a A.
 *   3. A termina (con éxito o con error) después de que B haya empezado o terminado.
 *   4. A no puede apagar el indicador de carga de B ni modificar sus resultados o errores.
 *
 * Los servicios simulados ignoran la señal (peor caso): la protección debe estar en el componente.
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
  promise.catch(() => {})
  return { promise, resolve, reject }
}

/** Termina una promesa simulada dentro de act() para que React procese sus efectos. */
const terminar = async <T,>(d: Deferred<T>, resultado: { valor: T } | { error: unknown }) => {
  await act(async () => {
    if ('valor' in resultado) d.resolve(resultado.valor)
    else d.reject(resultado.error)
    await d.promise.catch(() => {})
  })
}

const USUARIO = '11111111-1111-4111-8111-111111111111'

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

const deposito = (idDeposito: number, numeroDeposito: string): DepositoJudicial =>
  ({
    idDeposito,
    idExpediente: 40,
    idBeneficiario: null,
    numeroDeposito,
    depositante: 'Depositante Sintetico',
    moneda: 'PEN',
    monto: 100,
    estadoDeposito: 'PENDIENTE_PROVEIDO',
  }) as unknown as DepositoJudicial

const busqueda = (idBeneficiario: number, dni: string, nombres: string): BeneficiarioBusqueda => ({
  idBeneficiario,
  dni,
  nombres,
  apellidos: 'Sintetico',
})

const asociacion = (idRelacion: number, idExpediente = 20): AsociacionBeneficiario => ({
  idRelacion,
  idBeneficiario: 12,
  idExpediente,
  relacionExpediente: 'BENEFICIARIO_DIRECTO',
  fechaInicio: '2026-10-01T10:00:00Z',
  fechaFin: null,
  estadoAsociacion: 'ACTIVO',
  autorizado: true,
  motivoDesvinculacion: null,
  creadoEn: '2026-10-01T10:00:00Z',
  idUsuarioRegistra: USUARIO,
  idUsuarioRevoca: null,
  idSolicitudRevocacion: null,
})

const solicitud = (
  idSolicitudCambio: number,
  idRelacion: number,
  estadoSolicitud: SolicitudCambio['estadoSolicitud'] = 'RECHAZADA'
): SolicitudCambio => ({
  idSolicitudCambio,
  idDeposito: null,
  idExpediente: 20,
  idRelacion,
  idUsuarioRegistra: USUARIO,
  idUsuarioValida: null,
  tipoCambio: 'REVOCACION_ASOCIACION',
  datosPropuestos: `{"accion":"REVOCACION_ASOCIACION","motivo":"Motivo ${idSolicitudCambio}"}`,
  estadoSolicitud,
  fechaRegistro: '2026-11-25T10:30:00Z',
  fechaValidacion: null,
  motivoObservacion: null,
})

const actuacion = (idSolicitudCambio: number): SolicitudActuacion => ({
  idActuacion: idSolicitudCambio * 10,
  idSolicitudCambio,
  idUsuario: USUARIO,
  // TASK-108: el marcador viaja en motivoObservacion; la acción se muestra con su etiqueta institucional.
  accion: 'REGISTRO',
  motivoObservacion: `ACCION_${idSolicitudCambio}`,
  tipoActuacion: 'REGISTRO',
  estadoAnterior: null,
  estadoNuevo: 'PENDIENTE',
  fechaActuacion: '2026-11-25T10:30:00Z',
})

const renderPagina = (authorities: string[]) => {
  vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
    id: '55555555-5555-4555-8555-555555555555',
    username: 'operador.prueba',
    correo: 'operador@example.test',
    roles: ['PERSONAL_JUDICIAL'],
    authorities,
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

/**
 * Mientras una consulta está en curso el botón se deshabilita, así que el reemplazo se provoca
 * enviando el formulario directamente (equivale a un segundo envío que llega mientras A sigue viva).
 */
const enviarFormularioDe = (input: HTMLElement) => {
  const form = input.closest('form')
  if (!form) throw new Error('El campo no pertenece a un formulario')
  fireEvent.submit(form)
}

afterEach(() => {
  vi.restoreAllMocks()
  sessionStorage.clear()
})

describe('TASK-94-FIX-01: JudicialAreaPage', () => {
  it('consulta de expediente: A termina después de B y no apaga la carga ni sobrescribe el resultado de B', async () => {
    const a = deferred<ExpedienteJudicial>()
    const b = deferred<ExpedienteJudicial>()
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation((numero) =>
      numero === '00001-2026-0-0501-JR-CI-01' ? a.promise : b.promise
    )
    renderPagina(['EXPEDIENTE_CONSULTAR'])
    const input = screen.getByRole('textbox', { name: /^Número de Expediente$/i })

    fireEvent.change(input, { target: { value: '00001-2026-0-0501-JR-CI-01' } })
    enviarFormularioDe(input)
    fireEvent.change(input, { target: { value: '00002-2026-0-0501-JR-CI-01' } })
    enviarFormularioDe(input)

    // A termina primero (con éxito): B sigue cargando y no aparece el resultado de A.
    await terminar(a, { valor: expediente(1, '00001-2026-0-0501-JR-CI-01') })
    expect(screen.queryByRole('button', { name: /Consultar en Despacho/i })).not.toBeInTheDocument()
    expect(screen.queryByText('00001-2026-0-0501-JR-CI-01')).not.toBeInTheDocument()

    await terminar(b, { valor: expediente(2, '00002-2026-0-0501-JR-CI-01') })
    expect(await screen.findByText('00002-2026-0-0501-JR-CI-01')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Consultar en Despacho/i })).toBeEnabled()
  })

  it('consulta de expediente: un error tardío de A no reemplaza el resultado de B', async () => {
    const a = deferred<ExpedienteJudicial>()
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation((numero) =>
      numero === '00001-2026-0-0501-JR-CI-01' ? a.promise : Promise.resolve(expediente(2, '00002-2026-0-0501-JR-CI-01'))
    )
    renderPagina(['EXPEDIENTE_CONSULTAR'])
    const input = screen.getByRole('textbox', { name: /^Número de Expediente$/i })

    fireEvent.change(input, { target: { value: '00001-2026-0-0501-JR-CI-01' } })
    enviarFormularioDe(input)
    fireEvent.change(input, { target: { value: '00002-2026-0-0501-JR-CI-01' } })
    enviarFormularioDe(input)
    expect(await screen.findByText('00002-2026-0-0501-JR-CI-01')).toBeInTheDocument()

    await terminar(a, { error: new ApiError(404, 'No encontrado') })
    expect(screen.getByText('00002-2026-0-0501-JR-CI-01')).toBeInTheDocument()
    expect(screen.queryByText(/no encontrado en judicial-service/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/No se encontró un expediente/i)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Consultar en Despacho/i })).toBeEnabled()
  })

  it('consulta de expediente: si B falla la validación local, el indicador no queda activo y A no escribe', async () => {
    const a = deferred<ExpedienteJudicial>()
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockReturnValue(a.promise)
    renderPagina(['EXPEDIENTE_CONSULTAR'])
    const input = screen.getByRole('textbox', { name: /^Número de Expediente$/i })

    fireEvent.change(input, { target: { value: '00001-2026-0-0501-JR-CI-01' } })
    enviarFormularioDe(input)
    fireEvent.change(input, { target: { value: '' } })
    enviarFormularioDe(input)

    expect(screen.getByText(/Por favor ingrese el número oficial del expediente/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Consultar en Despacho/i })).toBeEnabled()

    await terminar(a, { valor: expediente(1, '00001-2026-0-0501-JR-CI-01') })
    expect(screen.queryByText('00001-2026-0-0501-JR-CI-01')).not.toBeInTheDocument()
    expect(screen.getByText(/Por favor ingrese el número oficial del expediente/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Consultar en Despacho/i })).toBeEnabled()
  })

  it('consulta de depósito: A termina después de B y no apaga la carga ni sobrescribe el resultado de B', async () => {
    const a = deferred<DepositoJudicial>()
    const b = deferred<DepositoJudicial>()
    const signals: (AbortSignal | undefined)[] = []
    vi.spyOn(judicialService, 'getDeposito').mockImplementation((id, signal) => {
      signals.push(signal)
      return id === 1 ? a.promise : b.promise
    })
    renderPagina(['DEPOSITO_VALIDAR'])
    fireEvent.click(screen.getByRole('radio', { name: /Código Interno \(ID\)/i }))
    const input = screen.getByRole('textbox', { name: /Código Interno de Depósito \(ID\)/i })

    fireEvent.change(input, { target: { value: '1' } })
    enviarFormularioDe(input)
    fireEvent.change(input, { target: { value: '2' } })
    enviarFormularioDe(input)
    expect(signals[0]?.aborted).toBe(true)

    await terminar(a, { error: new ApiError(404, 'No encontrado') })
    expect(screen.queryByRole('button', { name: /Consultar Depósito/i })).not.toBeInTheDocument()
    expect(screen.queryByText(/Depósito #1 no encontrado/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/No se encontró un depósito/i)).not.toBeInTheDocument()

    await terminar(b, { valor: deposito(2, 'DEP-B') })
    expect(await screen.findByText(/DEP-B/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Consultar Depósito/i })).toBeEnabled()
  })

  it('consulta de depósito: se cancela al desmontar', () => {
    let signal: AbortSignal | undefined
    vi.spyOn(judicialService, 'getDeposito').mockImplementation((_id, s) => {
      signal = s
      return new Promise<DepositoJudicial>(() => {})
    })
    const vista = renderPagina(['DEPOSITO_VALIDAR'])
    fireEvent.click(screen.getByRole('radio', { name: /Código Interno \(ID\)/i }))
    const input = screen.getByRole('textbox', { name: /Código Interno de Depósito \(ID\)/i })
    fireEvent.change(input, { target: { value: '1' } })
    enviarFormularioDe(input)
    expect(signal?.aborted).toBe(false)
    vista.unmount()
    expect(signal?.aborted).toBe(true)
  })
})

describe('TASK-94-FIX-01: BeneficiariosPanel', () => {
  it('búsqueda por DNI: A termina antes que B y no apaga el indicador de carga de B', async () => {
    const a = deferred<BeneficiarioBusqueda>()
    const b = deferred<BeneficiarioBusqueda>()
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockImplementation((dni) =>
      dni === '11111111' ? a.promise : b.promise
    )
    render(<BeneficiariosPanel canRegister={true} canConsultBeneficiario={true} canConsultExpediente={true} />)
    const dni = screen.getByLabelText(/Buscar Beneficiario por DNI/i)

    fireEvent.change(dni, { target: { value: '11111111' } })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por DNI/i }))
    fireEvent.change(dni, { target: { value: '22222222' } })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por DNI/i }))

    await terminar(a, { valor: busqueda(11, '11111111', 'Alberto') })
    // B sigue en curso: el botón continúa en estado de carga y no hay vista previa de A.
    expect(screen.queryByRole('button', { name: /Buscar por DNI/i })).not.toBeInTheDocument()
    expect(screen.queryByTestId('beneficiario-preview')).not.toBeInTheDocument()

    await terminar(b, { valor: busqueda(22, '22222222', 'Beatriz') })
    expect(await screen.findByTestId('beneficiario-preview')).toHaveTextContent('Beneficiario: Beatriz')
    // TASK-UX-03 (C): terminada la carga, la selección verificada queda bloqueada y se ofrece cambiarla.
    expect(screen.getByRole('button', { name: /Cambiar beneficiario/i })).toBeEnabled()
  })

  it('búsqueda por DNI: un error tardío de A no reemplaza la selección de B', async () => {
    const a = deferred<BeneficiarioBusqueda>()
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockImplementation((dni) =>
      dni === '11111111' ? a.promise : Promise.resolve(busqueda(22, '22222222', 'Beatriz'))
    )
    render(<BeneficiariosPanel canRegister={true} canConsultBeneficiario={true} canConsultExpediente={true} />)
    const dni = screen.getByLabelText(/Buscar Beneficiario por DNI/i)

    fireEvent.change(dni, { target: { value: '11111111' } })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por DNI/i }))
    fireEvent.change(dni, { target: { value: '22222222' } })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por DNI/i }))
    await screen.findByTestId('beneficiario-preview')

    await terminar(a, { error: new ApiError(404, 'No encontrado') })
    expect(screen.getByTestId('beneficiario-preview')).toHaveTextContent('Beneficiario: Beatriz')
    expect(screen.queryByText(/No se encontró ningún beneficiario/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/No se encontró un beneficiario/i)).not.toBeInTheDocument()
  })

  it('búsqueda de expediente por número: A termina antes que B y no apaga la carga de B', async () => {
    const a = deferred<ExpedienteJudicial>()
    const b = deferred<ExpedienteJudicial>()
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation((numero) =>
      numero === '00001-2026-0-0501-JR-CI-01' ? a.promise : b.promise
    )
    render(<BeneficiariosPanel canRegister={true} canConsultBeneficiario={true} canConsultExpediente={true} />)
    const numero = screen.getByLabelText(/Buscar Expediente por Número/i)

    fireEvent.change(numero, { target: { value: '00001-2026-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por N°/i }))
    fireEvent.change(numero, { target: { value: '00002-2026-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por N°/i }))

    await terminar(a, { valor: expediente(1, '00001-2026-0-0501-JR-CI-01') })
    expect(screen.queryByRole('button', { name: /Buscar por N°/i })).not.toBeInTheDocument()
    expect(screen.queryByTestId('expediente-preview')).not.toBeInTheDocument()

    await terminar(b, { valor: expediente(2, '00002-2026-0-0501-JR-CI-01') })
    expect(await screen.findByTestId('expediente-preview')).toHaveTextContent('00002-2026-0-0501-JR-CI-01')
    expect(screen.getByRole('button', { name: /Cambiar expediente/i })).toBeEnabled()
  })
})

describe('TASK-94-FIX-01: AsociacionesPanel', () => {
  const renderPanel = () =>
    render(
      <AsociacionesPanel
        canConsult={true}
        canRequestRevocation={true}
        currentUserId={USUARIO}
        canConsultExpediente={true}
        canConsultBeneficiario={true}
      />
    )
  const campoIdExpediente = () => {
    elegirModoIdExpediente()
    return screen.getByRole('textbox', { name: /^ID de Expediente/i })
  }

  const cargarFilas = async (filas: AsociacionBeneficiario[]) => {
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue(filas)
    fireEvent.change(campoIdExpediente(), { target: { value: '20' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    for (const fila of filas) {
      expect(await screen.findByText(`#${fila.idRelacion}`)).toBeInTheDocument()
    }
  }

  it('búsqueda: A termina antes que B y no apaga la carga ni muestra filas de A', async () => {
    const a = deferred<AsociacionBeneficiario[]>()
    const b = deferred<AsociacionBeneficiario[]>()
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockImplementation((id) =>
      id === 20 ? a.promise : b.promise
    )
    renderPanel()
    fireEvent.change(campoIdExpediente(), { target: { value: '20' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    fireEvent.change(campoIdExpediente(), { target: { value: '21' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

    await terminar(a, { valor: [asociacion(5)] })
    expect(screen.queryByRole('button', { name: /Consultar asociaciones/i })).not.toBeInTheDocument()
    expect(screen.queryByText('#5')).not.toBeInTheDocument()

    await terminar(b, { valor: [asociacion(21, 21)] })
    expect(await screen.findByText('#21')).toBeInTheDocument()
    expect(screen.queryByText('#5')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Consultar asociaciones/i })).toBeEnabled()
  })

  it('búsqueda: un error tardío de A no reemplaza las filas de B', async () => {
    const a = deferred<AsociacionBeneficiario[]>()
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockImplementation((id) =>
      id === 20 ? a.promise : Promise.resolve([asociacion(21, 21)])
    )
    renderPanel()
    fireEvent.change(campoIdExpediente(), { target: { value: '20' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    fireEvent.change(campoIdExpediente(), { target: { value: '21' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    expect(await screen.findByText('#21')).toBeInTheDocument()

    await terminar(a, { error: new ApiError(500, 'Fallo interno de A') })
    expect(screen.getByText('#21')).toBeInTheDocument()
    expect(screen.queryByText(/Fallo interno de A/i)).not.toBeInTheDocument()
  })

  it('trazabilidad: A termina antes que B y no apaga la carga de B ni muestra datos de A', async () => {
    renderPanel()
    await cargarFilas([asociacion(5), asociacion(6)])
    const a = deferred<SolicitudCambio[]>()
    const b = deferred<SolicitudCambio[]>()
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockImplementation((id) =>
      id === 5 ? a.promise : b.promise
    )

    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #6/i }))

    await terminar(a, { valor: [solicitud(51, 5)] })
    expect(screen.getByText(/Cargando solicitudes de la asociación/i)).toBeInTheDocument()
    expect(screen.queryByText(/Solicitud #51/)).not.toBeInTheDocument()

    await terminar(b, { valor: [solicitud(61, 6)] })
    expect(await screen.findByText(/Solicitud #61/)).toBeInTheDocument()
    expect(screen.queryByText(/Cargando solicitudes de la asociación/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Solicitud #51/)).not.toBeInTheDocument()
  })

  it('actuaciones: A termina antes que B y no apaga la carga de B', async () => {
    renderPanel()
    await cargarFilas([asociacion(6)])
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([
      solicitud(61, 6),
      solicitud(62, 6),
    ])
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #6/i }))
    await screen.findByText(/Solicitud #62/)

    const a = deferred<SolicitudActuacion[]>()
    const b = deferred<SolicitudActuacion[]>()
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation((id) =>
      id === 61 ? a.promise : b.promise
    )
    fireEvent.click(screen.getByRole('button', { name: /Ver actuaciones de solicitud #61/i }))
    fireEvent.click(screen.getByRole('button', { name: /Ver actuaciones de solicitud #62/i }))

    await terminar(a, { valor: [actuacion(61)] })
    expect(screen.getByRole('button', { name: /Ver actuaciones de solicitud #62/i })).toBeDisabled()
    expect(screen.queryByText(/ACCION_61/)).not.toBeInTheDocument()

    await terminar(b, { valor: [actuacion(62)] })
    expect(await screen.findByText(/ACCION_62/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Ver actuaciones de solicitud #62/i })).toBeEnabled()
    expect(screen.queryByText(/ACCION_61/)).not.toBeInTheDocument()
  })

  it('refresco tras 409: toma la trazabilidad en curso y apaga su indicador al terminar', async () => {
    renderPanel()
    await cargarFilas([asociacion(5), asociacion(6)])

    const trazaPendiente = deferred<SolicitudCambio[]>()
    const refresco = deferred<SolicitudCambio[]>()
    let llamadas5 = 0
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockImplementation((id) => {
      if (id === 6) return trazaPendiente.promise
      llamadas5 += 1
      // 1ª llamada: verificación de bloqueo al abrir el formulario; 2ª: refresco tras 409.
      return llamadas5 === 1 ? Promise.resolve([]) : refresco.promise
    })
    vi.spyOn(judicialService, 'solicitarRevocacionAsociacion').mockRejectedValue(
      new ApiError(409, 'Ya existe una solicitud abierta')
    )

    fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))
    await screen.findByText(/Solicitar revocación cuatro ojos — Asociación #5/)
    await waitFor(() => expect(screen.queryByText(/Verificando solicitudes existentes/i)).not.toBeInTheDocument())

    // Trazabilidad de otra asociación en curso (A).
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #6/i }))
    expect(screen.getByText(/Cargando solicitudes de la asociación/i)).toBeInTheDocument()

    // El 409 dispara el refresco (B), que reemplaza a A.
    fireEvent.change(screen.getByLabelText(/Motivo de la revocación/i), {
      target: { value: 'Resolución judicial sintética' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y enviar solicitud/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar solicitud/i }))

    await terminar(refresco, { valor: [solicitud(99, 5, 'PENDIENTE')] })
    expect(await screen.findByText(/Trazabilidad de Solicitudes — Asociación #5/)).toBeInTheDocument()
    expect(screen.queryByText(/Cargando solicitudes de la asociación/i)).not.toBeInTheDocument()

    // A termina después: no recupera la trazabilidad ni reactiva el indicador.
    await terminar(trazaPendiente, { valor: [solicitud(61, 6)] })
    expect(screen.getByText(/Trazabilidad de Solicitudes — Asociación #5/)).toBeInTheDocument()
    expect(screen.queryByText(/Solicitud #61/)).not.toBeInTheDocument()
    expect(screen.queryByText(/Cargando solicitudes de la asociación/i)).not.toBeInTheDocument()
  })

  it('refresco tras 409: no sobrescribe el bloqueo de un formulario abierto después para otra asociación', async () => {
    renderPanel()
    await cargarFilas([asociacion(5), asociacion(6)])

    const refresco = deferred<SolicitudCambio[]>()
    let llamadas5 = 0
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockImplementation((id) => {
      if (id === 6) return Promise.resolve([])
      llamadas5 += 1
      return llamadas5 === 1 ? Promise.resolve([]) : refresco.promise
    })
    vi.spyOn(judicialService, 'solicitarRevocacionAsociacion').mockRejectedValue(
      new ApiError(409, 'Ya existe una solicitud abierta')
    )

    fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))
    await screen.findByText(/Solicitar revocación cuatro ojos — Asociación #5/)
    await waitFor(() => expect(screen.queryByText(/Verificando solicitudes existentes/i)).not.toBeInTheDocument())
    fireEvent.change(screen.getByLabelText(/Motivo de la revocación/i), {
      target: { value: 'Resolución judicial sintética' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Revisar y enviar solicitud/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar solicitud/i }))

    // Mientras el refresco de #5 sigue pendiente, el operador abre el formulario de #6 (B).
    fireEvent.click(await screen.findByRole('button', { name: /Solicitar revocación de asociación #6/i }))
    expect(await screen.findByText(/Solicitar revocación cuatro ojos — Asociación #6/)).toBeInTheDocument()
    await waitFor(() => expect(screen.queryByText(/Verificando solicitudes existentes/i)).not.toBeInTheDocument())

    // El refresco de #5 termina con una solicitud PENDIENTE: no debe aparecer como bloqueo de #6.
    await terminar(refresco, { valor: [solicitud(99, 5, 'PENDIENTE')] })
    expect(screen.getByText(/Solicitar revocación cuatro ojos — Asociación #6/)).toBeInTheDocument()
    expect(screen.queryByText(/existente — Asociación #6/)).not.toBeInTheDocument()
    expect(screen.queryByText(/Ya existe la solicitud/i)).not.toBeInTheDocument()
  })
})
