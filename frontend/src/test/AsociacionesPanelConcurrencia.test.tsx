import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AsociacionesPanel, type AsociacionesPanelProps } from '../components/judicial/AsociacionesPanel'
import { AuthProvider } from '../context/AuthContext'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'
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
 * TASK-94 · Bloque 2 (M2 / B3 / B6): concurrencia, trazabilidad y permisos en AsociacionesPanel.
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

const USUARIO = '11111111-1111-4111-8111-111111111111'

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

const solicitud = (idSolicitudCambio: number, idRelacion: number): SolicitudCambio => ({
  idSolicitudCambio,
  idDeposito: null,
  idExpediente: 20,
  idRelacion,
  idUsuarioRegistra: USUARIO,
  idUsuarioValida: null,
  tipoCambio: 'REVOCACION_ASOCIACION',
  datosPropuestos: `{"accion":"REVOCACION_ASOCIACION","motivo":"Motivo de la solicitud ${idSolicitudCambio}"}`,
  estadoSolicitud: 'RECHAZADA',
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

const EXPEDIENTE: ExpedienteJudicial = {
  idExpediente: 30,
  numeroExpediente: '00030-2026-0-0501-JR-CI-01',
  anio: 2026,
  codigoDistritoJudicial: '0501',
  tipoOrgano: 'JR',
  especialidad: 'CI',
  numeroJuzgado: '01',
  estado: 'EN_TRAMITE',
  creadoEn: '2026-12-02T12:00:00Z',
  actualizadoEn: '2026-12-02T12:00:00Z',
}

const BENEFICIARIO: BeneficiarioBusqueda = {
  idBeneficiario: 14,
  dni: '90000014',
  nombres: 'Rosa',
  apellidos: 'Flores',
}

const renderPanel = (overrides: Partial<AsociacionesPanelProps> = {}) =>
  render(
    <AsociacionesPanel
      canConsult={true}
      canRequestRevocation={true}
      currentUserId={USUARIO}
      canConsultExpediente={true}
      canConsultBeneficiario={true}
      {...overrides}
    />
  )

const campoIdExpediente = () => {
    elegirModoIdExpediente()
    return screen.getByRole('textbox', { name: /^ID de Expediente/i })
  }
const consultar = () => fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

/** Carga filas por ID de expediente con una respuesta inmediata. */
const cargarFilas = async (filas: AsociacionBeneficiario[]) => {
  vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue(filas)
  fireEvent.change(campoIdExpediente(), { target: { value: '20' } })
  consultar()
  for (const fila of filas) {
    expect(await screen.findByText(`#${fila.idRelacion}`)).toBeInTheDocument()
  }
}

describe('TASK-94 B2: concurrencia y trazabilidad en AsociacionesPanel', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('respuestas fuera de orden: la búsqueda anterior no sobrescribe a la más reciente', async () => {
    const lentaA = deferred<AsociacionBeneficiario[]>()
    const signals: AbortSignal[] = []
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockImplementation((idExpediente, signal) => {
      if (signal) signals.push(signal)
      return idExpediente === 20 ? lentaA.promise : Promise.resolve([asociacion(21, 21)])
    })

    renderPanel()
    fireEvent.change(campoIdExpediente(), { target: { value: '20' } })
    consultar()
    fireEvent.change(campoIdExpediente(), { target: { value: '21' } })
    expect(signals[0].aborted).toBe(true)
    consultar()
    expect(await screen.findByText('#21')).toBeInTheDocument()

    await act(async () => {
      lentaA.resolve([asociacion(5)])
      await lentaA.promise
    })

    expect(screen.queryByText('#5')).not.toBeInTheDocument()
    expect(screen.getByText('#21')).toBeInTheDocument()
    expect(screen.getByText(/Asociaciones encontradas \(1\)/i)).toBeInTheDocument()
  })

  it('cambio de modo durante una búsqueda: cancela, no muestra filas tardías y libera el botón', async () => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(EXPEDIENTE)
    const lenta = deferred<AsociacionBeneficiario[]>()
    let segundoPasoSignal: AbortSignal | undefined
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockImplementation((_id, signal) => {
      segundoPasoSignal = signal
      return lenta.promise
    })

    renderPanel()
    fireEvent.click(screen.getByLabelText(/Por N° de Expediente/i))
    fireEvent.change(screen.getByRole('textbox', { name: /Número de Expediente/i }), {
      target: { value: '00030-2026-0-0501-JR-CI-01' },
    })
    consultar()
    await waitFor(() => expect(segundoPasoSignal).toBeDefined())

    fireEvent.click(screen.getByLabelText(/Por ID de Asociación/i))
    expect(segundoPasoSignal?.aborted).toBe(true)

    await act(async () => {
      lenta.resolve([asociacion(77, 30)])
      await lenta.promise
    })

    expect(screen.queryByText('#77')).not.toBeInTheDocument()
    expect(screen.queryByText(/Asociaciones encontradas/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/No se encontraron asociaciones/i)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Consultar asociaciones/i })).toBeEnabled()
  })

  it('trazabilidad del registro A seguida de B: prevalece B aunque A responda después', async () => {
    renderPanel()
    await cargarFilas([asociacion(5), asociacion(6)])

    const lentaA = deferred<SolicitudCambio[]>()
    let signalA: AbortSignal | undefined
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockImplementation((idRelacion, signal) => {
      if (idRelacion === 5) {
        signalA = signal
        return lentaA.promise
      }
      return Promise.resolve([solicitud(61, 6)])
    })

    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #6/i }))
    expect(await screen.findByText(/Solicitud #61/)).toBeInTheDocument()
    expect(signalA?.aborted).toBe(true)

    await act(async () => {
      lentaA.resolve([solicitud(51, 5)])
      await lentaA.promise
    })

    expect(screen.getByText(/Trazabilidad de Solicitudes — Asociación #6/)).toBeInTheDocument()
    expect(screen.queryByText(/Trazabilidad de Solicitudes — Asociación #5/)).not.toBeInTheDocument()
    expect(screen.queryByText(/Solicitud #51/)).not.toBeInTheDocument()
  })

  it('cancela las actuaciones de la solicitud anterior al consultar otra solicitud', async () => {
    renderPanel()
    await cargarFilas([asociacion(6)])
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([
      solicitud(61, 6),
      solicitud(62, 6),
    ])
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #6/i }))
    await screen.findByText(/Solicitud #62/)

    const lenta61 = deferred<SolicitudActuacion[]>()
    let signal61: AbortSignal | undefined
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation((idSolicitud, signal) => {
      if (idSolicitud === 61) {
        signal61 = signal
        return lenta61.promise
      }
      return Promise.resolve([actuacion(62)])
    })

    fireEvent.click(screen.getByRole('button', { name: /Ver actuaciones de solicitud #61/i }))
    fireEvent.click(screen.getByRole('button', { name: /Ver actuaciones de solicitud #62/i }))
    expect(await screen.findByText(/ACCION_62/)).toBeInTheDocument()
    expect(signal61?.aborted).toBe(true)

    await act(async () => {
      lenta61.resolve([actuacion(61)])
      await lenta61.promise
    })

    expect(screen.queryByText(/ACCION_61/)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Ver actuaciones de solicitud #61/i })).toBeEnabled()
    expect(screen.getByRole('button', { name: /Ver actuaciones de solicitud #62/i })).toBeEnabled()
  })

  it('cancela búsqueda, trazabilidad y verificación de bloqueo al desmontar', async () => {
    let searchSignal: AbortSignal | undefined
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockImplementation((_id, signal) => {
      searchSignal = signal
      return new Promise<AsociacionBeneficiario[]>(() => {})
    })
    const vista = renderPanel()
    fireEvent.change(campoIdExpediente(), { target: { value: '20' } })
    consultar()
    expect(searchSignal?.aborted).toBe(false)
    vista.unmount()
    expect(searchSignal?.aborted).toBe(true)

    vi.restoreAllMocks()
    const vista2 = renderPanel()
    await cargarFilas([asociacion(5), asociacion(6)])
    const signals = new Map<number, AbortSignal>()
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockImplementation((idRelacion, signal) => {
      if (signal) signals.set(idRelacion, signal)
      return new Promise<SolicitudCambio[]>(() => {})
    })
    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #6/i }))
    fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))
    // La verificación de bloqueo sustituye a la trazabilidad en curso.
    expect(signals.get(6)?.aborted).toBe(true)
    expect(signals.get(5)?.aborted).toBe(false)
    vista2.unmount()
    expect(signals.get(5)?.aborted).toBe(true)
  })

  it('no muestra filas obsoletas ni permite actuar sobre una asociación de una búsqueda anterior', async () => {
    renderPanel()
    await cargarFilas([asociacion(5)])
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([])

    // Editar el criterio retira las filas de la búsqueda anterior.
    fireEvent.change(campoIdExpediente(), { target: { value: '21' } })
    expect(screen.queryByText('#5')).not.toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: /Solicitar revocación de asociación #5/i })
    ).not.toBeInTheDocument()

    // Formulario de revocación abierto y cambio de modo: se cierra junto con las filas.
    fireEvent.change(campoIdExpediente(), { target: { value: '20' } })
    consultar()
    await screen.findByText('#5')
    fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))
    expect(await screen.findByText(/Solicitar revocación cuatro ojos — Asociación #5/)).toBeInTheDocument()

    fireEvent.click(screen.getByLabelText(/Por ID de Asociación/i))
    expect(screen.queryByText(/Solicitar revocación cuatro ojos — Asociación #5/)).not.toBeInTheDocument()
    expect(screen.queryByText('#5')).not.toBeInTheDocument()
    expect(screen.queryByText(/Trazabilidad de Solicitudes/)).not.toBeInTheDocument()
  })

  it.each([
    ['DNI inexistente', 'dni'],
    ['expediente inexistente', 'expediente'],
    ['ambos existen sin asociaciones', 'ninguno'],
  ])(
    'el modo DNI + expediente responde igual ante %s (no revela cuál dato falló)',
    async (_caso, falla) => {
      vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockImplementation(() =>
        falla === 'dni'
          ? Promise.reject(new ApiError(404, 'Beneficiario no encontrado con DNI: [DATO_PROTEGIDO]'))
          : Promise.resolve(BENEFICIARIO)
      )
      vi.spyOn(judicialService, 'getExpedienteByNumero').mockImplementation(() =>
        falla === 'expediente'
          ? Promise.reject(new ApiError(404, 'Expediente no encontrado con número: EXP-2026-9999'))
          : Promise.resolve(EXPEDIENTE)
      )
      vi.spyOn(judicialService, 'getAsociacionHistorial').mockResolvedValue([])

      renderPanel()
      fireEvent.click(screen.getByLabelText(/Historial por DNI y N° de Expediente/i))
      fireEvent.change(screen.getByRole('textbox', { name: /DNI del Beneficiario/i }), {
        target: { value: '90000014' },
      })
      fireEvent.change(screen.getByRole('textbox', { name: /Número de Expediente/i }), {
        target: { value: '09999-2026-0-0501-JR-CI-01' },
      })
      consultar()

      expect(
        await screen.findByText('No se encontraron asociaciones registradas para el criterio seleccionado.')
      ).toBeInTheDocument()
      expect(screen.queryByText(/no encontrado/i)).not.toBeInTheDocument()
      expect(screen.queryByText(/Beneficiario no encontrado/i)).not.toBeInTheDocument()
      expect(screen.queryByText(/Expediente no encontrado/i)).not.toBeInTheDocument()
      // El único aviso visible es el mensaje genérico, idéntico en los tres casos.
      const avisos = screen.queryAllByRole('alert').map((el) => el.textContent?.trim())
      expect(avisos).toEqual(['No se encontraron asociaciones registradas para el criterio seleccionado.'])
    }
  )
})

describe('TASK-94 B2: permisos de interfaz y modos de búsqueda visibles', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it.each([
    [false, false, false, false],
    [true, false, true, false],
    [false, true, false, false],
    [true, true, true, true],
  ])(
    'EXPEDIENTE_CONSULTAR=%s y consulta de beneficiario=%s → N° expediente visible=%s, DNI visible=%s',
    (canConsultExpediente, canConsultBeneficiario, numeroVisible, dniVisible) => {
      renderPanel({ canConsultExpediente, canConsultBeneficiario })
      expect(screen.getByLabelText(/Por ID de Expediente/i)).toBeInTheDocument()
      expect(screen.getByLabelText(/Por ID de Asociación/i)).toBeInTheDocument()
      expect(screen.getByLabelText(/Historial por códigos internos/i)).toBeInTheDocument()
      expect(screen.queryByLabelText(/Por N° de Expediente/i) !== null).toBe(numeroVisible)
      expect(screen.queryByLabelText(/Historial por DNI y N° de Expediente/i) !== null).toBe(dniVisible)
    }
  )

  it('por defecto (sin permisos adicionales declarados) no ofrece los modos por número ni por DNI', () => {
    render(<AsociacionesPanel canConsult={true} canRequestRevocation={false} />)
    expect(screen.queryByLabelText(/Por N° de Expediente/i)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/Historial por DNI y N° de Expediente/i)).not.toBeInTheDocument()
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

  it('JudicialAreaPage solo con ASOCIACION_CONSULTAR no ofrece los modos por número ni por DNI', () => {
    renderPagina(['ASOCIACION_CONSULTAR'])
    fireEvent.click(screen.getByRole('tab', { name: /Asociaciones/i }))
    expect(screen.getByLabelText(/Por ID de Expediente/i)).toBeInTheDocument()
    expect(screen.queryByLabelText(/Por N° de Expediente/i)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/Historial por DNI y N° de Expediente/i)).not.toBeInTheDocument()
  })

  it('JudicialAreaPage con EXPEDIENTE_CONSULTAR y DEPOSITO_VALIDAR ofrece ambos modos', () => {
    renderPagina(['ASOCIACION_CONSULTAR', 'EXPEDIENTE_CONSULTAR', 'DEPOSITO_VALIDAR'])
    fireEvent.click(screen.getByRole('tab', { name: /Asociaciones/i }))
    expect(screen.getByLabelText(/Por N° de Expediente/i)).toBeInTheDocument()
    expect(screen.getByLabelText(/Historial por DNI y N° de Expediente/i)).toBeInTheDocument()
  })

  it('JudicialAreaPage no ofrece registrar depósito ni solicitar alta sin EXPEDIENTE_CONSULTAR', () => {
    const vista = renderPagina(['DEPOSITO_REGISTRAR'])
    expect(screen.queryByRole('tab', { name: /^Registrar Depósito$/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('tab', { name: /Solicitar Alta Depósito/i })).not.toBeInTheDocument()
    // La modificación no depende de consultar expedientes y se mantiene.
    expect(screen.getByRole('tab', { name: /Solicitar Modificación/i })).toBeInTheDocument()
    vista.unmount()
    vi.restoreAllMocks()

    renderPagina(['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR'])
    // TASK-77F: el alta directa está retirada; solo se ofrece la solicitud de alta (cuatro ojos)
    expect(screen.queryByRole('tab', { name: /^Registrar Depósito$/i })).not.toBeInTheDocument()
    expect(screen.getByRole('tab', { name: /Solicitar Alta Depósito/i })).toBeInTheDocument()
  })
})
