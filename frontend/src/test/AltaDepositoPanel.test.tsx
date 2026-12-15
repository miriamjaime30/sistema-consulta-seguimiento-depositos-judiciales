import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AltaDepositoPanel } from '../components/judicial/AltaDepositoPanel'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { apiClient } from '../services/api.client'
import { ApiError } from '../types/api.types'

const EXP_SAMPLE = {
  idExpediente: 2,
  numeroExpediente: 'EXP-2026-0002-AYAC',
  anio: 2026,
  codigoDistritoJudicial: '0501',
  tipoOrgano: 'JR',
  especialidad: 'CI',
  numeroJuzgado: '01',
  estado: 'ACTIVO',
}

const BEN_SAMPLE = {
  idBeneficiario: 7,
  dni: '90000007',
  nombres: 'MARIA',
  apellidos: 'QUISPE HUAMAN',
  estado: 'ACTIVO',
}

const ASSOC_ACTIVA = {
  idRelacion: 15,
  idBeneficiario: 7,
  idExpediente: 2,
  relacionExpediente: 'DEMANDANTE',
  fechaInicio: '2026-01-01T00:00:00Z',
  fechaFin: null,
  estadoAsociacion: 'ACTIVO' as const,
  autorizado: true,
  creadoEn: '2026-01-01T00:00:00Z',
}

const ASSOC_REVOCADA = {
  ...ASSOC_ACTIVA,
  estadoAsociacion: 'REVOCADO' as const,
  autorizado: false,
}

const fillMandatoryFields = () => {
  fireEvent.change(screen.getByLabelText(/Número de Depósito/i), {
    target: { value: 'DEP-ALTA-2026-001' },
  })
  fireEvent.change(screen.getByLabelText(/^Depositante/i), {
    target: { value: 'BANCO DE LA NACION' },
  })
  fireEvent.change(screen.getByLabelText(/^Monto/i), {
    target: { value: '1250.50' },
  })
  fireEvent.change(screen.getByLabelText(/Fecha de Emisión/i), {
    target: { value: '2026-12-02T10:30' },
  })
  fireEvent.change(screen.getByLabelText(/Órgano Jurisdiccional/i), {
    target: { value: '1ER JUZGADO CIVIL DE HUAMANGA' },
  })
  fireEvent.change(screen.getByLabelText(/Secretario Judicial/i), {
    target: { value: 'CARLOS MENDOZA' },
  })
  fireEvent.change(screen.getByLabelText(/^Demandante/i), {
    target: { value: 'MARIA QUISPE HUAMAN' },
  })
  fireEvent.change(screen.getByLabelText(/^Demandado/i), {
    target: { value: 'JUAN PEREZ LOPEZ' },
  })
}

const renderPanel = (overrides?: Partial<React.ComponentProps<typeof AltaDepositoPanel>>) =>
  render(
    <AltaDepositoPanel
      canRegister={true}
      canConsultExpediente={true}
      canConsultBeneficiario={true}
      canConsultAsociaciones={true}
      {...overrides}
    />
  )

describe('TASK-86F: AltaDepositoPanel — Solicitudes ALTA_DEPOSITO (cuatro ojos)', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('1. respeta visibilidad RBAC por DEPOSITO_REGISTRAR en panel y en JudicialAreaPage', () => {
    const { unmount } = renderPanel({ canRegister: false })
    expect(screen.queryByLabelText(/ID de Expediente/i)).not.toBeInTheDocument()
    unmount()

    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '44444444-4444-4444-8444-444444444444',
      username: 'validador.sin.reg',
      correo: 'val@example.test',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['DEPOSITO_VALIDAR', 'EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const { unmount: unmountPage } = render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.queryByRole('tab', { name: /Solicitar Alta Depósito/i })).not.toBeInTheDocument()
    unmountPage()

    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '55555555-5555-4555-8555-555555555555',
      username: 'operador.judicial',
      correo: 'op@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR', 'ASOCIACION_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.getByRole('tab', { name: /Solicitar Alta Depósito/i })).toBeInTheDocument()
  })

  it('2. TASK-UX-03: validación reactiva — el botón sigue deshabilitado y los errores aparecen y se limpian al escribir', async () => {
    const crearSolicitudSpy = vi.spyOn(judicialService, 'crearSolicitudCambio')
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP_SAMPLE)

    renderPanel()
    const enviar = screen.getByRole('button', { name: /Enviar Solicitud de Alta/i })
    // Formulario vacío: sin errores de entrada, botón deshabilitado y resumen de lo que falta.
    expect(enviar).toBeDisabled()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getByTestId('alta-deposito-pendientes')).toHaveTextContent(/expediente verificado, número de depósito/)

    // Verifica expediente y prueba monto con >2 decimales + UUID/SHA inválidos
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])
    fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(await screen.findByTestId('alta-deposito-expediente-preview')).toBeInTheDocument()
    // Tras verificar, el ID queda bloqueado y se ofrece cambiarlo explícitamente.
    expect(screen.getByLabelText(/ID de Expediente/i)).toHaveAttribute('readonly')
    expect(screen.getByRole('button', { name: /Cambiar expediente/i })).toBeInTheDocument()

    fillMandatoryFields()
    expect(enviar).toBeEnabled()

    fireEvent.change(screen.getByLabelText(/^Monto/i), { target: { value: '10.123' } })
    expect(screen.getByText(/hasta 2 decimales/i)).toBeInTheDocument()
    expect(enviar).toBeDisabled()
    fireEvent.change(screen.getByLabelText(/^Monto/i), { target: { value: '10.12' } })
    expect(screen.queryByText(/hasta 2 decimales/i)).not.toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/Identificador del archivo del proveído/i), { target: { value: 'uuid-malo' } })
    fireEvent.change(screen.getByLabelText(/Hash SHA-256 de Proveído/i), { target: { value: 'abc123' } })
    expect(screen.getByText(/El identificador del archivo del proveído no tiene un formato válido/)).toBeInTheDocument()
    expect(screen.getByText(/64 caracteres hexadecimales/i)).toBeInTheDocument()

    // Nombres con dígitos y símbolos arbitrarios en las partes.
    fireEvent.change(screen.getByLabelText(/Secretario Judicial/i), { target: { value: 'CARLOS 123' } })
    expect(screen.getByText(/El secretario judicial solo puede contener letras/)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/^Demandante/i), { target: { value: 'MARIA <b>' } })
    expect(screen.getByText(/El demandante contiene caracteres no permitidos/)).toBeInTheDocument()
    expect(enviar).toBeDisabled()
    fireEvent.click(enviar)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(crearSolicitudSpy).not.toHaveBeenCalled()
  })

  it('2b. TASK-UX-03: moneda controlada, fecha futura o anterior al año del expediente y número en mayúsculas', async () => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP_SAMPLE)
    renderPanel()
    const moneda = screen.getByLabelText(/^Moneda/i) as HTMLSelectElement
    expect(moneda.tagName).toBe('SELECT')
    // TASK-UX-03C: la captura solo ofrece soles (PEN).
    expect(Array.from(moneda.options).map((o) => o.value)).toEqual(['PEN'])

    fireEvent.change(screen.getByLabelText(/Número de Depósito/i), { target: { value: 'dep-2026-001' } })
    expect(screen.getByLabelText(/Número de Depósito/i)).toHaveValue('DEP-2026-001')
    fireEvent.change(screen.getByLabelText(/Número de Depósito/i), { target: { value: 'DEP 2026#1' } })
    expect(screen.getByText(/El número de depósito solo puede contener/)).toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/Fecha de Emisión/i), { target: { value: '2099-01-01T10:00' } })
    expect(screen.getByText(/no puede ser posterior a la fecha y hora actuales/)).toBeInTheDocument()

    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])
    fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(await screen.findByTestId('alta-deposito-expediente-preview')).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/Fecha de Emisión/i), { target: { value: '2025-06-01T10:00' } })
    expect(screen.getByText(/no puede ser anterior al año del expediente \(2026\)/)).toBeInTheDocument()
  })

  it('3. maneja expediente inexistente (404) y asociación no activa', async () => {
    vi.spyOn(judicialService, 'getExpediente')
      .mockRejectedValueOnce(new ApiError(404, 'Not Found'))
      .mockResolvedValueOnce(EXP_SAMPLE)
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BEN_SAMPLE)
    vi.spyOn(judicialService, 'getAsociacionHistorial').mockResolvedValue([ASSOC_REVOCADA])
    const crearSolicitudSpy = vi.spyOn(judicialService, 'crearSolicitudCambio')

    renderPanel()

    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])
    fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '999' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(await screen.findByText(/No se encontró un expediente con el código interno indicado/i)).toBeInTheDocument()
    expect(screen.queryByText(/HTTP|404|Not Found|#999/)).not.toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(await screen.findByTestId('alta-deposito-expediente-preview')).toBeInTheDocument()

    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[1])
    fireEvent.change(screen.getByLabelText(/ID de Beneficiario/i), { target: { value: '7' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario y Asociación/i }))
    expect(
      await screen.findByText(
        /El beneficiario #7 no tiene con el expediente #2 una asociación activa, autorizada y vigente a la fecha/i
      )
    ).toBeInTheDocument()
    expect(screen.queryByText(/ACTIVA|ACTIVO/)).not.toBeInTheDocument()

    fillMandatoryFields()
    expect(screen.getByRole('button', { name: /Enviar Solicitud de Alta/i })).toBeDisabled()
    expect(
      await screen.findByText(/Debe comprobar que el beneficiario existe y tiene una asociación activa, autorizada y vigente/i)
    ).toBeInTheDocument()
    expect(crearSolicitudSpy).not.toHaveBeenCalled()
  })

  it('4. permite cancelación en diálogo, construye payload ALTA_DEPOSITO exacto con asociación activa y no crea depósito local', async () => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP_SAMPLE)
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BEN_SAMPLE)
    vi.spyOn(judicialService, 'getAsociacionHistorial').mockResolvedValue([ASSOC_ACTIVA])
    // TASK-77F: el alta directa está retirada; el panel solo registra la solicitud ALTA_DEPOSITO
    const apiPostSpy = vi.spyOn(apiClient, 'post')
    const crearSolicitudSpy = vi.spyOn(judicialService, 'crearSolicitudCambio').mockResolvedValue({
      idSolicitudCambio: 321,
      idDeposito: null,
      idExpediente: 2,
      idRelacion: null,
      idUsuarioRegistra: '55555555-5555-4555-8555-555555555555',
      tipoCambio: 'ALTA_DEPOSITO',
      datosPropuestos: '{}',
      estadoSolicitud: 'PENDIENTE',
      fechaRegistro: '2026-12-02T15:00:00Z',
    })

    renderPanel()

    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])
    fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(await screen.findByTestId('alta-deposito-expediente-preview')).toBeInTheDocument()

    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[1])
    fireEvent.change(screen.getByLabelText(/ID de Beneficiario/i), { target: { value: '7' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario y Asociación/i }))
    expect(await screen.findByTestId('alta-deposito-asociacion-preview')).toBeInTheDocument()

    fillMandatoryFields()
    fireEvent.change(screen.getByLabelText(/Motivo del Depósito/i), {
      target: { value: 'Consignación alimentaria' },
    })

    // Abrir y cancelar diálogo
    fireEvent.click(screen.getByRole('button', { name: /Enviar Solicitud de Alta/i }))
    const dialogoAlta = await screen.findByRole('dialog')
    // TASK-108 (A4): la descripción usa lenguaje institucional, sin códigos internos.
    expect(dialogoAlta).toHaveTextContent('Se registrará una solicitud de alta de depósito pendiente de validación.')
    expect(dialogoAlta).not.toHaveTextContent(/ALTA_DEPOSITO|PENDIENTE/)
    fireEvent.click(screen.getByRole('button', { name: /^Cancelar$/i }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(crearSolicitudSpy).not.toHaveBeenCalled()

    // Abrir y confirmar envío
    fireEvent.click(screen.getByRole('button', { name: /Enviar Solicitud de Alta/i }))
    expect(await screen.findByRole('dialog')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: /Confirmar y Enviar Solicitud/i }))

    await waitFor(() => expect(crearSolicitudSpy).toHaveBeenCalledTimes(1))
    expect(apiPostSpy).not.toHaveBeenCalledWith('/depositos', expect.anything())
    expect('crearDeposito' in judicialService).toBe(false)

    const sentReq = crearSolicitudSpy.mock.calls[0][0]
    expect(sentReq.idDeposito).toBeNull()
    expect(sentReq.idExpediente).toBe(2)
    expect(sentReq.idRelacion).toBeNull()
    expect(sentReq.tipoCambio).toBe('ALTA_DEPOSITO')
    expect(sentReq.datosAnteriores).toBeNull()

    const propuestos = JSON.parse(sentReq.datosPropuestos) as Record<string, unknown>
    expect(propuestos.accion).toBe('ALTA_DEPOSITO')
    expect(propuestos.idExpediente).toBe(2)
    expect(propuestos.idBeneficiario).toBe(7)
    expect(propuestos.numeroDeposito).toBe('DEP-ALTA-2026-001')
    expect(propuestos.depositante).toBe('BANCO DE LA NACION')
    expect(propuestos.moneda).toBe('PEN')
    expect(propuestos.monto).toBe(1250.5)
    expect(typeof propuestos.fechaEmision).toBe('string')
    expect(propuestos.organoJurisdiccional).toBe('1ER JUZGADO CIVIL DE HUAMANGA')
    expect(propuestos.secretario).toBe('CARLOS MENDOZA')
    expect(propuestos.demandante).toBe('MARIA QUISPE HUAMAN')
    expect(propuestos.demandado).toBe('JUAN PEREZ LOPEZ')
    expect(propuestos.motivoDeposito).toBe('Consignación alimentaria')

    // Resultado muestra ID, estado PENDIENTE y aviso explícito de que no existe depósito aún
    expect(await screen.findByText(/#321/i)).toBeInTheDocument()
    expect(screen.getByText('Pendiente')).toBeInTheDocument()
    expect(screen.getByText(/El depósito todavía no existe en el sistema/i)).toBeInTheDocument()
    expect(screen.getByText(/validador independiente autorizado \(distinto al solicitante\)/i)).toBeInTheDocument()
    expect(document.body).not.toHaveTextContent(/DEPOSITO_VALIDAR|ALTA_DEPOSITO|judicial-service/)
  })

  it('5. maneja errores 409, 422, error de red y previene doble envío', async () => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP_SAMPLE)

    let resolvePending!: (value: Awaited<ReturnType<typeof judicialService.crearSolicitudCambio>>) => void
    const pendingPromise = new Promise<Awaited<ReturnType<typeof judicialService.crearSolicitudCambio>>>((resolve) => {
      resolvePending = resolve
    })

    const crearSolicitudSpy = vi
      .spyOn(judicialService, 'crearSolicitudCambio')
      .mockRejectedValueOnce(new ApiError(409, 'Ya existe un depósito con ese número'))
      .mockRejectedValueOnce(new ApiError(422, 'Regla de negocio incumplida'))
      .mockRejectedValueOnce(new Error('Network failure'))
      .mockReturnValueOnce(pendingPromise)

    renderPanel()

    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])
    fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(await screen.findByTestId('alta-deposito-expediente-preview')).toBeInTheDocument()
    fillMandatoryFields()

    // 409
    fireEvent.click(screen.getByRole('button', { name: /Enviar Solicitud de Alta/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar y Enviar Solicitud/i }))
    expect(
      await screen.findByText(/Ya existe un depósito registrado o una solicitud de alta pendiente con el número indicado/i)
    ).toBeInTheDocument()
    expect(screen.queryByText(/Ya existe un depósito con ese número/i)).not.toBeInTheDocument()

    // 422
    fireEvent.click(screen.getByRole('button', { name: /Enviar Solicitud de Alta/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar y Enviar Solicitud/i }))
    expect(await screen.findByText(/no cumple las reglas establecidas/i)).toBeInTheDocument()
    expect(screen.queryByText(/Regla de negocio incumplida/i)).not.toBeInTheDocument()

    // Error de red
    fireEvent.click(screen.getByRole('button', { name: /Enviar Solicitud de Alta/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar y Enviar Solicitud/i }))
    // Un Error genérico sin estado no se presenta como fallo de conexión ni expone su texto.
    expect(await screen.findByText(/No se pudo completar la operación\. Inténtelo nuevamente\./i)).toBeInTheDocument()
    expect(screen.queryByText(/Network failure/i)).not.toBeInTheDocument()

    // Doble envío
    fireEvent.click(screen.getByRole('button', { name: /Enviar Solicitud de Alta/i }))
    const confirmBtn = await screen.findByRole('button', { name: /Confirmar y Enviar Solicitud/i })
    fireEvent.click(confirmBtn)
    fireEvent.click(confirmBtn)
    expect(crearSolicitudSpy).toHaveBeenCalledTimes(4)

    resolvePending({
      idSolicitudCambio: 400,
      idDeposito: null,
      idExpediente: 2,
      idRelacion: null,
      idUsuarioRegistra: '55555555-5555-4555-8555-555555555555',
      tipoCambio: 'ALTA_DEPOSITO',
      datosPropuestos: '{}',
      estadoSolicitud: 'PENDIENTE',
      fechaRegistro: '2026-12-02T15:05:00Z',
    })
    expect(await screen.findByText(/#400/i)).toBeInTheDocument()
  })
})

describe('TASK-77J: AltaDepositoPanel — archivo del proveído y hash como unidad', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  const prepararFormulario = async () => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP_SAMPLE)
    renderPanel()
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])
    fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    expect(await screen.findByTestId('alta-deposito-expediente-preview')).toBeInTheDocument()
    fillMandatoryFields()
  }

  it('rechaza el archivo sin hash y no envía la solicitud', async () => {
    const crearSolicitudSpy = vi.spyOn(judicialService, 'crearSolicitudCambio')
    await prepararFormulario()
    fireEvent.change(screen.getByLabelText(/Identificador del archivo del proveído/i), {
      target: { value: '9b2c4e1a-3f5d-4a7b-8c9d-0e1f2a3b4c5d' },
    })
    expect(screen.getByRole('button', { name: /Enviar Solicitud de Alta/i })).toBeDisabled()
    expect(await screen.findByText(/Indique el hash SHA-256 del proveído/)).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(crearSolicitudSpy).not.toHaveBeenCalled()
  })

  it('rechaza el hash sin archivo y no envía la solicitud', async () => {
    const crearSolicitudSpy = vi.spyOn(judicialService, 'crearSolicitudCambio')
    await prepararFormulario()
    fireEvent.change(screen.getByLabelText(/Hash SHA-256 de Proveído/i), { target: { value: 'a'.repeat(64) } })
    expect(screen.getByRole('button', { name: /Enviar Solicitud de Alta/i })).toBeDisabled()
    expect(await screen.findByText(/Indique el identificador del archivo del proveído/)).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(crearSolicitudSpy).not.toHaveBeenCalled()
  })
})
