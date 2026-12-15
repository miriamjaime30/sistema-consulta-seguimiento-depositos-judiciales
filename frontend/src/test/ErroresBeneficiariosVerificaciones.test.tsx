import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { AltaDepositoPanel } from '../components/judicial/AltaDepositoPanel'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'
import type { BeneficiarioBusqueda, ExpedienteJudicial } from '../types/expediente.types'
import type { DepositoJudicial } from '../types/deposito.types'
import { MENSAJE_ERROR_NO_DETERMINADO } from '../utils/erroresJudiciales'
import { MENSAJE_SESION_NO_VALIDADA, MENSAJE_SIN_CONEXION } from '../utils/etiquetasUI'

/**
 * TASK-100C: errores institucionales en BeneficiariosPanel y en useDepositoAltaVerificaciones
 * (consumido aquí a través de AltaDepositoPanel; DepositosPanel fue retirado en TASK-77F).
 */

const DNI = '90000085'

/** Términos técnicos que nunca deben aparecer en una alerta visible. */
const PATRON_TECNICO =
  /HTTP|\b[1-5]\d{2}\b|Forbidden|Unauthorized|Internal Server Error|Failed to fetch|Network|-service|Exception|[A-Z]{3,}_[A-Z_]{2,}|numeroExpediente|must not|uk_/

/** Error con el formato de api.client.ts y texto técnico en message, detail, title e invalidParams. */
const errorTecnico = (status: number) =>
  new ApiError(status, `HTTP error ${status} Forbidden — judicial-service DEPOSITO_REGISTRAR dni=${DNI}`, {
    status,
    title: 'Forbidden',
    detail: `DataIntegrityViolationException en judicial-service: uk_beneficiario_dni (${DNI}) EXPEDIENTE_CONSULTAR`,
    invalidParams: [{ name: 'numeroExpediente', reason: 'must not be blank' }],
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

const BUSQUEDA: BeneficiarioBusqueda = {
  idBeneficiario: 2,
  dni: DNI,
  nombres: 'Beneficiario Sintetico',
  apellidos: 'Prueba',
} as BeneficiarioBusqueda

const DEPOSITO: DepositoJudicial = {
  idDeposito: 3,
  idExpediente: 2,
  idBeneficiario: 2,
  numeroDeposito: 'DEP-2026-0002',
  depositante: 'DEPOSITANTE',
  moneda: 'PEN',
  monto: 100,
  estadoDeposito: 'PENDIENTE_PROVEIDO',
  fechaEmision: '2026-12-02T12:00:00Z',
  versionControl: 0,
  creadoEn: '2026-12-02T12:00:00Z',
  actualizadoEn: '2026-12-02T12:00:00Z',
}

const PATRON_INTERNOS = /judicial-service|reports-service|DEPOSITO_REGISTRAR|EXPEDIENTE_CONSULTAR|ASOCIACION_CONSULTAR/

/**
 * Verifica que el texto esté en una alerta, que esa alerta no contenga datos técnicos ni el DNI completo
 * y que la página no muestre nombres internos. Desde TASK-100E esto incluye también el panel de alta de depósitos.
 */
const expectAlertaSegura = async (esperado: string | RegExp) => {
  const nodo = await screen.findByText(esperado)
  const alerta = nodo.closest('[role="alert"]')
  expect(alerta).not.toBeNull()
  expect(alerta).not.toHaveTextContent(PATRON_TECNICO)
  expect(alerta).not.toHaveTextContent(PATRON_INTERNOS)
  expect(alerta).not.toHaveTextContent(DNI)
  expect(document.body).not.toHaveTextContent(PATRON_INTERNOS)
  return alerta as HTMLElement
}

const renderBeneficiarios = (props: Partial<React.ComponentProps<typeof BeneficiariosPanel>> = {}) =>
  render(
    <BeneficiariosPanel canRegister={true} canConsultBeneficiario={true} canConsultExpediente={true} {...props} />
  )

const buscarPorDni = (dni = DNI) => {
  fireEvent.change(screen.getByLabelText(/Buscar Beneficiario por DNI/i), { target: { value: dni } })
  fireEvent.click(screen.getByRole('button', { name: /Buscar por DNI/i }))
}

const registrarBeneficiario = () => {
  fireEvent.change(screen.getByLabelText(/DNI \(8 dígitos\)/i), { target: { value: DNI } })
  fireEvent.change(screen.getByLabelText(/^Nombres/i), { target: { value: 'Juan' } })
  fireEvent.change(screen.getByLabelText(/^Apellidos/i), { target: { value: 'Pérez' } })
  fireEvent.click(screen.getByRole('button', { name: /Registrar Beneficiario/i }))
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('TASK-100C: BeneficiariosPanel — errores institucionales', () => {
  it.each([
    [400, /El DNI indicado no es válido/],
    [401, MENSAJE_SESION_NO_VALIDADA],
    [403, /Su cuenta no tiene autorización para consultar beneficiarios\./],
    [404, /No se encontró un beneficiario con el DNI indicado\./],
    [409, /entra en conflicto con información ya registrada/],
    [422, /El DNI indicado no es válido/],
    [500, /Inténtelo nuevamente más tarde/],
    [503, /no está disponible en este momento/],
  ] as const)('búsqueda por DNI: estado %i muestra un mensaje institucional sin DNI ni detalles técnicos', async (status, esperado) => {
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockRejectedValue(errorTecnico(status))
    renderBeneficiarios({ canRegister: false })

    buscarPorDni()

    await expectAlertaSegura(esperado)
    expect(screen.queryByTestId('beneficiario-preview')).not.toBeInTheDocument()
  })

  it.each([
    ['ApiError estado 0', new ApiError(0, 'Failed to fetch'), MENSAJE_SIN_CONEXION],
    ['TypeError de red', new TypeError('Failed to fetch'), MENSAJE_SIN_CONEXION],
    ['error sin estado', new Error('NullPointerException at BeneficiarioService.java:42'), MENSAJE_ERROR_NO_DETERMINADO],
  ])('búsqueda por DNI: %s no muestra el texto técnico', async (_caso, error, esperado) => {
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockRejectedValue(error)
    renderBeneficiarios({ canRegister: false })

    buscarPorDni()

    await expectAlertaSegura(esperado)
  })

  it('búsqueda por DNI: una cancelación no muestra alerta y libera el botón', async () => {
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockRejectedValue(abortError())
    renderBeneficiarios({ canRegister: false })

    buscarPorDni()

    await waitFor(() => expect(screen.getByRole('button', { name: /Buscar por DNI/i })).toBeEnabled())
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('búsqueda por DNI: un error tardío de una consulta anterior no reemplaza la selección vigente', async () => {
    const a = deferred<BeneficiarioBusqueda>()
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockImplementation((dni) =>
      dni === '11111111' ? a.promise : Promise.resolve({ ...BUSQUEDA, idBeneficiario: 22, dni: '22222222' })
    )
    renderBeneficiarios({ canRegister: false })

    buscarPorDni('11111111')
    buscarPorDni('22222222')
    expect(await screen.findByTestId('beneficiario-preview')).toHaveTextContent('Beneficiario: Beneficiario Sintetico Prueba')

    await act(async () => {
      a.reject(errorTecnico(500))
      await Promise.resolve()
    })
    expect(screen.getByTestId('beneficiario-preview')).toHaveTextContent('Beneficiario: Beneficiario Sintetico Prueba')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('editar el DNI invalida el resultado y el error anteriores', async () => {
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni')
      .mockResolvedValueOnce(BUSQUEDA)
      .mockRejectedValueOnce(errorTecnico(404))
    renderBeneficiarios({ canRegister: false })

    buscarPorDni()
    expect(await screen.findByTestId('beneficiario-preview')).toBeInTheDocument()
    expect(screen.getByTestId('beneficiario-preview')).not.toHaveTextContent(DNI)

    fireEvent.change(screen.getByLabelText(/Buscar Beneficiario por DNI/i), { target: { value: '9000008' } })
    expect(screen.queryByTestId('beneficiario-preview')).not.toBeInTheDocument()
    expect((screen.getByLabelText(/^ID de Beneficiario/i) as HTMLInputElement).value).toBe('')

    buscarPorDni('90000099')
    await expectAlertaSegura(/No se encontró un beneficiario con el DNI indicado/)
    fireEvent.change(screen.getByLabelText(/Buscar Beneficiario por DNI/i), { target: { value: '9000009' } })
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('DNI con formato incorrecto se rechaza localmente sin consultar al servidor', () => {
    const spy = vi.spyOn(judicialService, 'buscarBeneficiarioPorDni')
    renderBeneficiarios({ canRegister: false })

    buscarPorDni('1234')

    expect(screen.getByText(/Ingrese un DNI válido de exactamente 8 dígitos/i)).toBeInTheDocument()
    expect(spy).not.toHaveBeenCalled()
  })

  it('búsqueda por código interno: una respuesta que no coincide exactamente no habilita la asociación', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue({
      idBeneficiario: 99,
      dni: DNI,
      nombres: 'Otro',
      apellidos: 'Beneficiario',
      creadoEn: '2026-12-02T12:00:00Z',
    })
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP)
    const crearSpy = vi.spyOn(judicialService, 'crearAsociacion')
    renderBeneficiarios()

    fireEvent.change(screen.getByLabelText(/^ID de Beneficiario/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario/i }))
    expect(await screen.findByText(/no corresponde al beneficiario solicitado/i)).toBeInTheDocument()
    expect(screen.queryByTestId('beneficiario-preview')).not.toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/^ID de Expediente/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    await screen.findByTestId('expediente-preview')
    fireEvent.change(screen.getByLabelText(/Relación con el Expediente/i), { target: { value: 'DEMANDANTE' } })
    fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))

    expect(await screen.findByText(/Verifique el beneficiario \(por DNI o por ID\)/i)).toBeInTheDocument()
    expect(crearSpy).not.toHaveBeenCalled()
  })

  it.each([
    [404, /No se encontró un beneficiario con el código interno indicado\./],
    [403, /Su cuenta no tiene autorización para consultar beneficiarios\./],
  ] as const)('búsqueda de beneficiario por código interno: estado %i sin repetir el identificador', async (status, esperado) => {
    vi.spyOn(judicialService, 'getBeneficiario').mockRejectedValue(errorTecnico(status))
    renderBeneficiarios()

    fireEvent.change(screen.getByLabelText(/^ID de Beneficiario/i), { target: { value: '4321' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario/i }))

    const alerta = await expectAlertaSegura(esperado)
    expect(alerta).not.toHaveTextContent('4321')
  })

  it.each([
    ['número', 'getExpedienteByNumero', /Buscar Expediente por Número/i, /Buscar por N°/i, '00777-2026-0-0501-JR-CI-01', /No se encontró un expediente con el número oficial indicado\./],
    ['código interno', 'getExpediente', /^ID de Expediente/i, /Verificar Expediente/i, '777', /No se encontró un expediente con el código interno indicado\./],
  ] as const)('consulta de expediente por %s: 404 sin repetir el criterio', async (_modo, metodo, etiqueta, boton, valor, esperado) => {
    vi.spyOn(judicialService, metodo).mockRejectedValue(errorTecnico(404))
    renderBeneficiarios()

    fireEvent.change(screen.getByLabelText(etiqueta), { target: { value: valor } })
    fireEvent.click(screen.getByRole('button', { name: boton }))

    const alerta = await expectAlertaSegura(esperado)
    expect(alerta).not.toHaveTextContent(valor)
  })

  it.each([
    [404, /No se encontró un depósito con el número oficial indicado\./],
    [403, /Su cuenta no tiene autorización para consultar depósitos\./],
    [500, /Inténtelo nuevamente más tarde/],
  ] as const)('consulta de depósito por número: estado %i muestra un mensaje institucional', async (status, esperado) => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(errorTecnico(status))
    renderBeneficiarios({ canConsultDeposito: true })

    fireEvent.change(screen.getByLabelText(/^Número de Depósito/i), { target: { value: 'DEP-X-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))

    const alerta = await expectAlertaSegura(esperado)
    expect(alerta).not.toHaveTextContent('DEP-X-01')
  })

  it.each([
    [400, /Los datos del beneficiario no son válidos\./],
    [401, MENSAJE_SESION_NO_VALIDADA],
    [403, /Su cuenta no tiene autorización para registrar beneficiarios\./],
    [409, /Ya existe un beneficiario registrado con el DNI ingresado\./],
    [422, /no cumple las reglas establecidas/],
    [500, /Inténtelo nuevamente más tarde/],
    [503, /no está disponible en este momento/],
  ] as const)('registro de beneficiario: estado %i muestra un mensaje institucional sin DNI', async (status, esperado) => {
    vi.spyOn(judicialService, 'crearBeneficiario').mockRejectedValue(errorTecnico(status))
    renderBeneficiarios()

    registrarBeneficiario()

    await expectAlertaSegura(esperado)
    expect(screen.queryByText(/^Beneficiario registrado$/)).not.toBeInTheDocument()
  })

  it('registro de beneficiario: el flujo exitoso sigue funcionando', async () => {
    vi.spyOn(judicialService, 'crearBeneficiario').mockResolvedValue({
      idBeneficiario: 31,
      dni: DNI,
      nombres: 'Juan',
      apellidos: 'Pérez',
      creadoEn: '2026-12-02T12:00:00Z',
    })
    renderBeneficiarios()

    registrarBeneficiario()

    expect(await screen.findByText(/^Beneficiario registrado$/)).toBeInTheDocument()
    expect(screen.queryByText(/No se pudo|autorización|más tarde|no son válidos/i)).not.toBeInTheDocument()
  })

  describe('creación de asociación', () => {
    const prepararSeleccion = async () => {
      vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue({
        idBeneficiario: 2,
        dni: DNI,
        nombres: 'Beneficiario Sintetico',
        apellidos: 'Prueba',
        creadoEn: '2026-12-02T12:00:00Z',
      })
      vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP)
      renderBeneficiarios()
      fireEvent.change(screen.getByLabelText(/^ID de Beneficiario/i), { target: { value: '2' } })
      fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario/i }))
      await screen.findByTestId('beneficiario-preview')
      fireEvent.change(screen.getByLabelText(/^ID de Expediente/i), { target: { value: '2' } })
      fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
      await screen.findByTestId('expediente-preview')
      fireEvent.change(screen.getByLabelText(/Relación con el Expediente/i), { target: { value: 'DEMANDANTE' } })
    }

    it.each([
      [400, /Los datos de la asociación no son válidos\./],
      [401, MENSAJE_SESION_NO_VALIDADA],
      [403, /Su cuenta no tiene autorización para crear asociaciones\./],
      [404, /No se encontró el beneficiario o el expediente seleccionado\./],
      [409, /Ya existe una asociación activa entre el beneficiario y el expediente seleccionados\./],
      [422, /no cumple las reglas establecidas/],
      [500, /Inténtelo nuevamente más tarde/],
      [503, /no está disponible en este momento/],
    ] as const)('estado %i muestra un mensaje institucional', async (status, esperado) => {
      const crearSpy = vi.spyOn(judicialService, 'crearAsociacion').mockRejectedValue(errorTecnico(status))
      await prepararSeleccion()

      fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))

      await expectAlertaSegura(esperado)
      // Se envía el ID de la selección verificada, no el texto libre del campo.
      expect(crearSpy).toHaveBeenCalledWith(expect.objectContaining({ idBeneficiario: 2, idExpediente: 2 }))
    })

    it('un fallo de conexión no muestra el texto del navegador', async () => {
      vi.spyOn(judicialService, 'crearAsociacion').mockRejectedValue(new ApiError(0, 'Failed to fetch'))
      await prepararSeleccion()

      fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))

      await expectAlertaSegura(MENSAJE_SIN_CONEXION)
    })
  })
})

describe('TASK-100C: useDepositoAltaVerificaciones (vía AltaDepositoPanel)', () => {
  const renderDepositos = (props: Partial<React.ComponentProps<typeof AltaDepositoPanel>> = {}) =>
    render(
      <AltaDepositoPanel
        canRegister={true}
        canConsultExpediente={true}
        canConsultBeneficiario={true}
        canConsultAsociaciones={true}
        {...props}
      />
    )

  const verificarNumero = (valor: string) => {
    fireEvent.change(screen.getByLabelText(/^Número de Depósito/i), { target: { value: valor } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar N°/i }))
  }

  const verificarExpediente = () => {
    fireEvent.change(screen.getByRole('textbox', { name: /^Número de Expediente$/i }), {
      target: { value: EXP.numeroExpediente },
    })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
  }

  const verificarBeneficiarioPorDni = () => {
    fireEvent.change(screen.getByRole('textbox', { name: /^DNI de Beneficiario \(opcional\)$/i }), {
      target: { value: DNI },
    })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario y Asociación/i }))
  }

  it('número de depósito existente: advierte la duplicidad', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(DEPOSITO)
    renderDepositos()

    verificarNumero('DEP-2026-0002')

    expect(await screen.findByText(/Ya existe el depósito #3 \(DEP-2026-0002\)/i)).toBeInTheDocument()
    expect(screen.queryByText(/disponible/i)).not.toBeInTheDocument()
  })

  it('número de depósito disponible: el 404 de unicidad se presenta como inexistencia, no como error', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(errorTecnico(404))
    renderDepositos()

    verificarNumero('DEP-NUEVO-01')

    expect(await screen.findByText(/No existe un depósito registrado con el número "DEP-NUEVO-01"/i)).toBeInTheDocument()
    expect(screen.queryByText(/No se encontró/i)).not.toBeInTheDocument()
    const aviso = screen.getByText(/No existe un depósito registrado con el número "DEP-NUEVO-01"/i).closest('[role="alert"]')
    expect(aviso).not.toHaveTextContent(PATRON_TECNICO)
    expect(aviso).not.toHaveTextContent(PATRON_INTERNOS)
  })

  it.each([
    ['400', errorTecnico(400), /El número de depósito indicado no tiene un formato válido\./],
    ['401', errorTecnico(401), MENSAJE_SESION_NO_VALIDADA],
    ['403', errorTecnico(403), /Su cuenta no tiene autorización para consultar depósitos\./],
    ['409', errorTecnico(409), /entra en conflicto con información ya registrada/],
    ['422', errorTecnico(422), /no cumple las reglas establecidas/],
    ['500', errorTecnico(500), /Inténtelo nuevamente más tarde/],
    ['503', errorTecnico(503), /no está disponible en este momento/],
    ['estado 0', new ApiError(0, 'Failed to fetch'), MENSAJE_SIN_CONEXION],
    ['TypeError de red', new TypeError('Failed to fetch'), MENSAJE_SIN_CONEXION],
    ['error sin estado', new Error('Boom'), MENSAJE_ERROR_NO_DETERMINADO],
  ] as const)('verificación de número: %s es un error real y nunca se presenta como disponibilidad', async (_caso, error, esperado) => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(error)
    renderDepositos()

    verificarNumero('DEP-2026-0099')

    await expectAlertaSegura(esperado)
    expect(screen.queryByText(/disponible \(no existe/i)).not.toBeInTheDocument()
  })

  it('verificación de número: una cancelación no muestra mensaje ni disponibilidad', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(abortError())
    renderDepositos()

    verificarNumero('DEP-2026-0099')

    await waitFor(() => expect(screen.getByRole('button', { name: /Verificar N°/i })).toBeEnabled())
    expect(screen.queryByText(/disponible/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('verificación de número: un resultado tardío no reemplaza la verificación vigente', async () => {
    const a = deferred<DepositoJudicial>()
    vi.spyOn(judicialService, 'getDepositoByNumero').mockImplementation((num) =>
      num === 'DEP-A' ? a.promise : Promise.reject(errorTecnico(404))
    )
    renderDepositos()

    verificarNumero('DEP-A')
    verificarNumero('DEP-B')
    expect(await screen.findByText(/No existe un depósito registrado con el número "DEP-B"/i)).toBeInTheDocument()

    await act(async () => {
      a.reject(errorTecnico(500))
      await Promise.resolve()
    })
    expect(screen.getByText(/No existe un depósito registrado con el número "DEP-B"/i)).toBeInTheDocument()
    expect(screen.queryByText(/más tarde/i)).not.toBeInTheDocument()
  })

  it.each([
    [401, MENSAJE_SESION_NO_VALIDADA],
    [403, /Su cuenta no tiene autorización para consultar expedientes\./],
    [404, /No se encontró un expediente con el número oficial indicado\./],
    [400, /El número de expediente indicado no es válido\./],
    [500, /Inténtelo nuevamente más tarde/],
  ] as const)('verificación de expediente: estado %i muestra un mensaje institucional', async (status, esperado) => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockRejectedValue(errorTecnico(status))
    renderDepositos()

    verificarExpediente()

    const alerta = await expectAlertaSegura(esperado)
    expect(alerta).not.toHaveTextContent(EXP.numeroExpediente)
    expect(screen.queryByTestId('alta-deposito-expediente-preview')).not.toBeInTheDocument()
  })

  it('verificación de expediente sin autorización: no consulta y no muestra nombres de permisos', async () => {
    const spy = vi.spyOn(judicialService, 'getExpedienteByNumero')
    renderDepositos({ canConsultExpediente: false })

    verificarExpediente()

    await expectAlertaSegura(/Su cuenta no tiene autorización para consultar expedientes/)
    expect(spy).not.toHaveBeenCalled()
  })

  it.each([
    [404, /No se encontró un beneficiario con el DNI indicado\./],
    [422, /El DNI indicado no es válido/],
    [403, /Su cuenta no tiene autorización para consultar beneficiarios y sus asociaciones\./],
    [503, /no está disponible en este momento/],
  ] as const)('verificación de beneficiario por DNI: estado %i sin DNI ni detalles técnicos', async (status, esperado) => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(EXP)
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockRejectedValue(errorTecnico(status))
    const historialSpy = vi.spyOn(judicialService, 'getAsociacionHistorial')
    renderDepositos()

    verificarExpediente()
    await screen.findByTestId('alta-deposito-expediente-preview')
    verificarBeneficiarioPorDni()

    await expectAlertaSegura(esperado)
    expect(historialSpy).not.toHaveBeenCalled()
    expect(screen.queryByTestId('alta-deposito-asociacion-preview')).not.toBeInTheDocument()
  })

  it('verificación de asociación: un 404 del historial se distingue de un beneficiario inexistente', async () => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(EXP)
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockResolvedValue(BUSQUEDA)
    vi.spyOn(judicialService, 'getAsociacionHistorial').mockRejectedValue(errorTecnico(404))
    renderDepositos()

    verificarExpediente()
    await screen.findByTestId('alta-deposito-expediente-preview')
    verificarBeneficiarioPorDni()

    await expectAlertaSegura(/No se encontró información de asociación entre el beneficiario y el expediente verificados/)
    expect(screen.queryByText(/No se encontró un beneficiario/i)).not.toBeInTheDocument()
    expect(screen.queryByTestId('alta-deposito-asociacion-preview')).not.toBeInTheDocument()
  })

  it('verificación de beneficiario sin autorización: no consulta y no muestra nombres de permisos', async () => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(EXP)
    const spy = vi.spyOn(judicialService, 'buscarBeneficiarioPorDni')
    renderDepositos({ canConsultAsociaciones: false })

    verificarExpediente()
    await screen.findByTestId('alta-deposito-expediente-preview')
    verificarBeneficiarioPorDni()

    await expectAlertaSegura(/Su cuenta no tiene autorización para consultar beneficiarios y asociaciones/)
    expect(spy).not.toHaveBeenCalled()
  })

  it('verificación de beneficiario: una cancelación no muestra alerta', async () => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(EXP)
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockRejectedValue(abortError())
    renderDepositos()

    verificarExpediente()
    await screen.findByTestId('alta-deposito-expediente-preview')
    verificarBeneficiarioPorDni()

    await waitFor(() =>
      expect(screen.getByRole('button', { name: /Verificar Beneficiario y Asociación/i })).toBeEnabled()
    )
    // TASK-UX-03: la única indicación es la validación reactiva del campo (verificación pendiente);
    // la cancelación no produce ningún aviso técnico.
    const alertas = screen.queryAllByRole('alert')
    expect(alertas).toHaveLength(1)
    expect(alertas[0]).toHaveTextContent(/^Debe comprobar que el beneficiario existe/)
  })

  it('flujo exitoso: expediente, beneficiario con asociación activa y número sin depósito registrado', async () => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(EXP)
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockResolvedValue(BUSQUEDA)
    vi.spyOn(judicialService, 'getAsociacionHistorial').mockResolvedValue([
      {
        idRelacion: 9,
        idBeneficiario: 2,
        idExpediente: 2,
        relacionExpediente: 'DEMANDANTE',
        fechaInicio: '2026-01-01T00:00:00Z',
        estadoAsociacion: 'ACTIVO',
        autorizado: true,
        creadoEn: '2026-01-01T00:00:00Z',
      },
    ])
    vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(new ApiError(404, 'Not Found'))
    renderDepositos()

    verificarExpediente()
    expect(await screen.findByTestId('alta-deposito-expediente-preview')).toHaveTextContent(EXP.numeroExpediente)
    verificarBeneficiarioPorDni()
    expect(await screen.findByTestId('alta-deposito-asociacion-preview')).toBeInTheDocument()
    verificarNumero('DEP-NUEVO-02')
    expect(await screen.findByText(/No existe un depósito registrado con el número "DEP-NUEVO-02"/i)).toBeInTheDocument()
    expect(screen.queryByRole('alert', { name: /error/i })).not.toBeInTheDocument()
  })
})
