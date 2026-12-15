import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react'
import { AltaDepositoPanel } from '../components/judicial/AltaDepositoPanel'
import { ModificacionDepositoPanel } from '../components/judicial/ModificacionDepositoPanel'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'
import type { DepositoJudicial, DepositoVersion } from '../types/deposito.types'
import type { ExpedienteJudicial, SolicitudCambio } from '../types/expediente.types'
import { MENSAJE_ERROR_NO_DETERMINADO } from '../utils/erroresJudiciales'
import { MENSAJE_SESION_NO_VALIDADA, MENSAJE_SIN_CONEXION } from '../utils/etiquetasUI'

/**
 * TASK-100D: errores institucionales en AltaDepositoPanel y ModificacionDepositoPanel.
 * TASK-77F: DepositosPanel (alta directa) fue retirado; el alta solo se solicita vía ALTA_DEPOSITO.
 */

/** Términos técnicos que nunca deben aparecer en una alerta visible. */
const PATRON_TECNICO =
  /HTTP|\b[1-5]\d{2}\b|Forbidden|Unauthorized|Internal Server Error|Failed to fetch|Network|-service|Exception|[A-Z]{3,}_[A-Z_]{2,}|numeroDeposito|must not|uk_/

/** Nombres internos que no deben aparecer en ninguna parte de la interfaz de estos paneles. */
const PATRON_INTERNOS =
  /judicial-service|reports-service|DEPOSITO_REGISTRAR|DEPOSITO_VALIDAR|EXPEDIENTE_CONSULTAR|ALTA_DEPOSITO|MODIFICACION_DEPOSITO|PENDIENTE_PROVEIDO/

/** Error con el formato de api.client.ts y texto técnico en message, detail, title e invalidParams. */
const errorTecnico = (status: number) =>
  new ApiError(status, `HTTP error ${status} Forbidden — judicial-service DEPOSITO_REGISTRAR`, {
    status,
    title: 'Forbidden',
    detail: 'SolicitudDuplicadaException en judicial-service: uk_deposito_numero DEP-SECRETO-01',
    invalidParams: [{ name: 'numeroDeposito', reason: 'must not be blank' }],
  })

const abortError = () => new DOMException('The operation was aborted.', 'AbortError')

const deferred = <T,>() => {
  let resolve!: (v: T) => void
  let reject!: (e: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const expectAlertaSegura = async (esperado: string | RegExp) => {
  const nodo = await screen.findByText(esperado)
  const alerta = nodo.closest('[role="alert"]')
  expect(alerta).not.toBeNull()
  expect(alerta).not.toHaveTextContent(PATRON_TECNICO)
  expect(alerta).not.toHaveTextContent('DEP-SECRETO-01')
  expect(document.body).not.toHaveTextContent(PATRON_INTERNOS)
  return alerta as HTMLElement
}

const EXP: ExpedienteJudicial = {
  idExpediente: 2,
  numeroExpediente: '00998-2026-0-0501-JR-CI-01',
  anio: 2026,
  codigoDistritoJudicial: '0501',
  tipoOrgano: 'JR',
  especialidad: 'CI',
  numeroJuzgado: '01',
  estado: 'EN_TRAMITE',
}

const DEP: DepositoJudicial = {
  idDeposito: 3,
  idExpediente: 2,
  idBeneficiario: 2,
  numeroDeposito: 'DEP-SYNTH-0002',
  depositante: 'DEPOSITANTE INMUTABLE',
  moneda: 'PEN',
  monto: 750,
  estadoDeposito: 'PENDIENTE_PROVEIDO',
  fechaEmision: '2026-12-02T12:05:00Z',
  versionControl: 0,
  creadoEn: '2026-12-02T12:41:07Z',
  actualizadoEn: '2026-12-02T12:41:07Z',
}

const VERSION: DepositoVersion = {
  idVersion: 5,
  idDeposito: 3,
  numeroDeposito: 'DEP-SYNTH-0002',
  depositante: 'DEPOSITANTE INMUTABLE',
  moneda: 'PEN',
  monto: 750,
  organoJurisdiccional: '2DO JUZGADO CIVIL DE HUAMANGA',
  secretario: 'SEC. ORIGINAL',
  demandante: 'DEMANDANTE ORIGINAL',
  demandado: 'DEMANDADO ORIGINAL',
  motivoDeposito: 'MOTIVO ORIGINAL',
  esVigente: true,
  creadoEn: '2026-12-02T12:44:06Z',
} as DepositoVersion

const solicitud = (over: Partial<SolicitudCambio> = {}): SolicitudCambio => ({
  idSolicitudCambio: 14,
  idDeposito: 3,
  idExpediente: 2,
  idRelacion: null,
  idUsuarioRegistra: '11111111-1111-4111-8111-111111111111',
  tipoCambio: 'MODIFICACION_DEPOSITO',
  datosPropuestos: '{}',
  estadoSolicitud: 'PENDIENTE',
  fechaRegistro: '2026-12-02T13:00:00Z',
  ...over,
})

const fillCamposDeposito = (numero = 'DEP-2026-0001') => {
  fireEvent.change(screen.getByLabelText(/Número de Depósito/i), { target: { value: numero } })
  fireEvent.change(screen.getByLabelText(/^Depositante/i), { target: { value: 'BANCO DEPOSITANTE' } })
  fireEvent.change(screen.getByLabelText(/^Monto/i), { target: { value: '500.50' } })
  fireEvent.change(screen.getByLabelText(/Fecha de Emisión/i), { target: { value: '2026-12-02T10:30' } })
  fireEvent.change(screen.getByLabelText(/Órgano Jurisdiccional/i), { target: { value: '1ER JUZGADO CIVIL' } })
  fireEvent.change(screen.getByLabelText(/^Secretario/i), { target: { value: 'SEC. PRUEBA' } })
  fireEvent.change(screen.getByLabelText(/^Demandante/i), { target: { value: 'DEMANDANTE PRUEBA' } })
  fireEvent.change(screen.getByLabelText(/^Demandado/i), { target: { value: 'DEMANDADO PRUEBA' } })
}

const verificarExpedientePorId = async (testId: string) => {
  fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])
  fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
  fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
  await screen.findByTestId(testId)
}

const ESTADOS_ENVIO = [
  [400, 'validacion'],
  [401, 'sesion'],
  [403, 'autorizacion'],
  [404, 'inexistencia'],
  [409, 'conflicto'],
  [422, /no cumple las reglas establecidas/],
  [500, /Inténtelo nuevamente más tarde/],
  [503, /no está disponible en este momento/],
] as const

afterEach(() => {
  vi.restoreAllMocks()
})

// ───────────────────────────── AltaDepositoPanel ─────────────────────────────

describe('TASK-100D: AltaDepositoPanel — solicitud ALTA_DEPOSITO', () => {
  const renderPanel = () =>
    render(
      <AltaDepositoPanel
        canRegister={true}
        canConsultExpediente={true}
        canConsultBeneficiario={true}
        canConsultAsociaciones={true}
      />
    )

  const enviar = async () => {
    fireEvent.click(screen.getByRole('button', { name: /Enviar Solicitud de Alta/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar y Enviar Solicitud/i }))
  }

  const esperados: Record<string, string | RegExp> = {
    validacion: /Los datos de la solicitud de alta no son válidos\./,
    sesion: MENSAJE_SESION_NO_VALIDADA,
    autorizacion: /Su cuenta no tiene autorización para solicitar altas de depósito\./,
    inexistencia: /No se encontró el expediente o el beneficiario indicado\./,
    conflicto: /Ya existe un depósito registrado o una solicitud de alta pendiente con el número indicado\./,
  }

  it.each(ESTADOS_ENVIO)('estado %i muestra un mensaje institucional sin detalles técnicos', async (status, clave) => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP)
    vi.spyOn(judicialService, 'crearSolicitudCambio').mockRejectedValue(errorTecnico(status))
    renderPanel()
    await verificarExpedientePorId('alta-deposito-expediente-preview')
    fillCamposDeposito()

    await enviar()

    await expectAlertaSegura(typeof clave === 'string' ? esperados[clave] : clave)
    expect(screen.queryByText(/Solicitud de alta registrada/i)).not.toBeInTheDocument()
  })

  it('un fallo de conexión no muestra el texto del navegador', async () => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP)
    vi.spyOn(judicialService, 'crearSolicitudCambio').mockRejectedValue(new ApiError(0, 'Failed to fetch'))
    renderPanel()
    await verificarExpedientePorId('alta-deposito-expediente-preview')
    fillCamposDeposito()

    await enviar()

    await expectAlertaSegura(MENSAJE_SIN_CONEXION)
  })

  it('duplicidad: un número sin depósito registrado no se presenta como disponible para el alta', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(errorTecnico(404))
    renderPanel()

    fireEvent.change(screen.getByLabelText(/Número de Depósito/i), { target: { value: 'DEP-NUEVO-09' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar N°/i }))

    const aviso = await screen.findByText(/No existe un depósito registrado con el número "DEP-NUEVO-09"/)
    // TASK-UX-03 (E): se informa que la unicidad frente a altas pendientes se comprueba al enviar.
    expect(aviso).toHaveTextContent(/el sistema comprobará además que no exista otra solicitud de alta pendiente/)
    expect(screen.queryByText(/disponible/i)).not.toBeInTheDocument()
    expect(aviso.closest('[role="alert"]')).not.toHaveTextContent(PATRON_TECNICO)
  })

  it('duplicidad: un depósito existente se advierte', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(DEP)
    renderPanel()

    fireEvent.change(screen.getByLabelText(/Número de Depósito/i), { target: { value: 'DEP-SYNTH-0002' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar N°/i }))

    expect(await screen.findByText(/Ya existe el depósito #3 \(DEP-SYNTH-0002\)/)).toBeInTheDocument()
    expect(screen.queryByText(/No existe un depósito registrado/)).not.toBeInTheDocument()
  })

  it.each([
    ['500', errorTecnico(500), /Inténtelo nuevamente más tarde/],
    ['403', errorTecnico(403), /Su cuenta no tiene autorización para consultar depósitos\./],
    ['TypeError de red', new TypeError('Failed to fetch'), MENSAJE_SIN_CONEXION],
  ] as const)('duplicidad: un error real (%s) no se confunde con ausencia de depósito', async (_caso, error, esperado) => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(error)
    renderPanel()

    fireEvent.change(screen.getByLabelText(/Número de Depósito/i), { target: { value: 'DEP-NUEVO-09' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar N°/i }))

    await expectAlertaSegura(esperado)
    expect(screen.queryByText(/No existe un depósito registrado/)).not.toBeInTheDocument()
  })

  it('flujo exitoso: etiqueta legible del tipo y estado, sin códigos internos', async () => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP)
    const spy = vi
      .spyOn(judicialService, 'crearSolicitudCambio')
      .mockResolvedValue(solicitud({ idSolicitudCambio: 321, idDeposito: null, tipoCambio: 'ALTA_DEPOSITO' }))
    renderPanel()
    await verificarExpedientePorId('alta-deposito-expediente-preview')
    fillCamposDeposito()

    await enviar()

    expect(await screen.findByText(/Solicitud de alta registrada/i)).toBeInTheDocument()
    expect(spy.mock.calls[0][0].tipoCambio).toBe('ALTA_DEPOSITO')
    expect(screen.getByText(/Alta de depósito/)).toBeInTheDocument()
    expect(screen.getByText('Pendiente')).toBeInTheDocument()
    expect(document.body).not.toHaveTextContent(PATRON_INTERNOS)
  })
})

// ───────────────────────────── ModificacionDepositoPanel ─────────────────────────────

describe('TASK-100D: ModificacionDepositoPanel', () => {
  const renderPanel = () => render(<ModificacionDepositoPanel canRegister={true} />)

  const cargarPorNumero = (numero = 'DEP-SYNTH-0002') => {
    fireEvent.change(screen.getByLabelText(/Número de Depósito a Modificar/i), { target: { value: numero } })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por N° de Depósito/i }))
  }

  const cargarPorId = (id = '3') => {
    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: id } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito y Versión Vigente/i }))
  }

  const MENSAJE_VERSION = /No se pudo obtener la versión vigente del depósito/

  it.each([
    [400, /El número de depósito indicado no es válido\./],
    [401, MENSAJE_SESION_NO_VALIDADA],
    [403, /Su cuenta no tiene autorización para consultar depósitos\./],
    [404, /No se encontró un depósito con el número oficial indicado\./],
    [409, /entra en conflicto con información ya registrada/],
    [422, /no cumple las reglas establecidas/],
    [500, /Inténtelo nuevamente más tarde/],
    [503, /no está disponible en este momento/],
  ] as const)('carga por número: estado %i del depósito muestra un mensaje institucional', async (status, esperado) => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(errorTecnico(status))
    const versionSpy = vi.spyOn(judicialService, 'getVersionVigenteDeposito')
    renderPanel()

    cargarPorNumero('DEP-NO-EXISTE')

    const alerta = await expectAlertaSegura(esperado)
    expect(alerta).not.toHaveTextContent('DEP-NO-EXISTE')
    expect(versionSpy).not.toHaveBeenCalled()
    expect(screen.queryByTestId('modificacion-deposito-resumen')).not.toBeInTheDocument()
  })

  it.each([
    ['estado 0', new ApiError(0, 'Failed to fetch'), MENSAJE_SIN_CONEXION],
    ['TypeError de red', new TypeError('Failed to fetch'), MENSAJE_SIN_CONEXION],
    ['error sin estado', new Error('Boom'), MENSAJE_ERROR_NO_DETERMINADO],
  ])('carga por número: %s no muestra el texto técnico', async (_caso, error, esperado) => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(error)
    renderPanel()

    cargarPorNumero()

    await expectAlertaSegura(esperado)
  })

  it('carga por número: un 404 de la versión vigente no se presenta como depósito inexistente', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(DEP)
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockRejectedValue(errorTecnico(404))
    renderPanel()

    cargarPorNumero()

    await expectAlertaSegura(MENSAJE_VERSION)
    expect(screen.queryByText(/No se encontró un depósito/)).not.toBeInTheDocument()
    expect(screen.queryByTestId('modificacion-deposito-resumen')).not.toBeInTheDocument()
  })

  it('carga por número: un 500 de la versión vigente es un fallo temporal', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(DEP)
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockRejectedValue(errorTecnico(500))
    renderPanel()

    cargarPorNumero()

    await expectAlertaSegura(/Inténtelo nuevamente más tarde/)
    expect(screen.queryByText(/No se encontró un depósito/)).not.toBeInTheDocument()
  })

  it('carga por código: un 404 de la versión vigente no se presenta como depósito inexistente', async () => {
    vi.spyOn(judicialService, 'getDeposito').mockResolvedValue(DEP)
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockRejectedValue(errorTecnico(404))
    renderPanel()

    cargarPorId()

    await expectAlertaSegura(MENSAJE_VERSION)
    expect(screen.queryByText(/No se encontró un depósito/)).not.toBeInTheDocument()
  })

  it('carga por código: un 404 del depósito indica depósito inexistente sin repetir el código', async () => {
    vi.spyOn(judicialService, 'getDeposito').mockRejectedValue(errorTecnico(404))
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(VERSION)
    renderPanel()

    cargarPorId('4321')

    const alerta = await expectAlertaSegura(/No se encontró un depósito con el código interno indicado\./)
    expect(alerta).not.toHaveTextContent('4321')
    expect(screen.queryByText(MENSAJE_VERSION)).not.toBeInTheDocument()
  })

  it('carga por código: una cancelación no muestra alerta y libera el botón', async () => {
    vi.spyOn(judicialService, 'getDeposito').mockRejectedValue(abortError())
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockRejectedValue(abortError())
    renderPanel()

    cargarPorId()

    await waitFor(() =>
      expect(screen.getByRole('button', { name: /Consultar Depósito y Versión Vigente/i })).toBeEnabled()
    )
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('correspondencia: una versión de otro depósito bloquea la solicitud', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(DEP)
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue({ ...VERSION, idDeposito: 99 })
    renderPanel()

    cargarPorNumero()

    expect(await screen.findByText(/Inconsistencia detectada/i)).toBeInTheDocument()
    expect(screen.queryByTestId('modificacion-deposito-resumen')).not.toBeInTheDocument()
  })

  it('respuesta obsoleta: un error tardío de una carga anterior no reemplaza la carga vigente', async () => {
    const a = deferred<DepositoJudicial>()
    vi.spyOn(judicialService, 'getDepositoByNumero').mockImplementation((num) =>
      num === 'DEP-A' ? a.promise : Promise.resolve(DEP)
    )
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(VERSION)
    renderPanel()

    cargarPorNumero('DEP-A')
    cargarPorNumero('DEP-SYNTH-0002')
    expect(await screen.findByTestId('modificacion-deposito-resumen')).toBeInTheDocument()

    await act(async () => {
      a.reject(errorTecnico(500))
      await Promise.resolve()
    })
    expect(screen.getByTestId('modificacion-deposito-resumen')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('editar el criterio invalida la selección y el error anteriores', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValueOnce(DEP).mockRejectedValueOnce(errorTecnico(404))
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(VERSION)
    renderPanel()

    cargarPorNumero()
    expect(await screen.findByTestId('modificacion-deposito-resumen')).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/Número de Depósito a Modificar/i), { target: { value: 'DEP-OTRO' } })
    expect(screen.queryByTestId('modificacion-deposito-resumen')).not.toBeInTheDocument()

    cargarPorNumero('DEP-OTRO')
    await expectAlertaSegura(/No se encontró un depósito con el número oficial indicado/)
    fireEvent.change(screen.getByLabelText(/Número de Depósito a Modificar/i), { target: { value: 'DEP-OTRO-2' } })
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  describe('solicitud de modificación', () => {
    const prepararYEnviar = async () => {
      vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(DEP)
      vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(VERSION)
      renderPanel()
      cargarPorNumero()
      await screen.findByTestId('modificacion-deposito-resumen')
      fireEvent.change(screen.getByLabelText(/^Secretario/i), { target: { value: 'Rosa Quispe' } })
      fireEvent.change(screen.getByLabelText(/Motivo de la Modificación/i), { target: { value: 'Justificación válida' } })
      fireEvent.click(screen.getByRole('button', { name: /Solicitar Modificación de Depósito/i }))
      fireEvent.click(await screen.findByRole('button', { name: /Confirmar y Enviar Solicitud/i }))
    }

    it.each([
      [400, /Los datos de la solicitud de modificación no son válidos\./],
      [401, MENSAJE_SESION_NO_VALIDADA],
      [403, /Su cuenta no tiene autorización para solicitar modificaciones de depósitos\./],
      [404, /No se encontró el depósito seleccionado\./],
      [409, /entra en conflicto con información registrada \(por ejemplo, otra solicitud abierta/],
      [422, /no cumple las reglas establecidas/],
      [500, /Inténtelo nuevamente más tarde/],
      [503, /no está disponible en este momento/],
    ] as const)('estado %i muestra un mensaje institucional sin detalles técnicos', async (status, esperado) => {
      vi.spyOn(judicialService, 'crearSolicitudCambio').mockRejectedValue(errorTecnico(status))

      await prepararYEnviar()

      await expectAlertaSegura(esperado)
      expect(screen.queryByText(/Solicitud de modificación registrada/i)).not.toBeInTheDocument()
      // El formulario sigue disponible para corregir y reintentar.
      expect(screen.getByTestId('modificacion-deposito-resumen')).toBeInTheDocument()
    })

    it('un fallo de conexión no muestra el texto del navegador', async () => {
      vi.spyOn(judicialService, 'crearSolicitudCambio').mockRejectedValue(new TypeError('Failed to fetch'))

      await prepararYEnviar()

      await expectAlertaSegura(MENSAJE_SIN_CONEXION)
    })

    it('validación: sin motivo del cambio no se envía la solicitud', async () => {
      vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(DEP)
      vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(VERSION)
      const spy = vi.spyOn(judicialService, 'crearSolicitudCambio')
      renderPanel()
      cargarPorNumero()
      await screen.findByTestId('modificacion-deposito-resumen')

      fireEvent.change(screen.getByLabelText(/^Secretario/i), { target: { value: 'Rosa Quispe' } })
      fireEvent.change(screen.getByLabelText(/Motivo de la Modificación/i), { target: { value: 'x' } })
      fireEvent.change(screen.getByLabelText(/Motivo de la Modificación/i), { target: { value: '' } })
      expect(screen.getByRole('button', { name: /Solicitar Modificación de Depósito/i })).toBeDisabled()
      fireEvent.click(screen.getByRole('button', { name: /Solicitar Modificación de Depósito/i }))

      expect(await screen.findByText(/El motivo de la modificación es obligatorio/i)).toBeInTheDocument()
      expect(spy).not.toHaveBeenCalled()
    })

    it('flujo exitoso: registra la solicitud con estado legible y sin códigos internos', async () => {
      const spy = vi.spyOn(judicialService, 'crearSolicitudCambio').mockResolvedValue(solicitud())

      await prepararYEnviar()

      expect(await screen.findByText(/Solicitud de modificación registrada/i)).toBeInTheDocument()
      expect(spy).toHaveBeenCalledWith(
        expect.objectContaining({ idDeposito: 3, tipoCambio: 'MODIFICACION_DEPOSITO' })
      )
      expect(screen.getByText('Pendiente')).toBeInTheDocument()
      expect(screen.getByTestId('modificacion-deposito-resumen')).toHaveTextContent('Pendiente de proveído')
      expect(document.body).not.toHaveTextContent(PATRON_INTERNOS)
    })
  })
})
