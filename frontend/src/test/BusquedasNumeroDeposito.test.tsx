import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { ModificacionDepositoPanel } from '../components/judicial/ModificacionDepositoPanel'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'
import { AltaDepositoPanel } from '../components/judicial/AltaDepositoPanel'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'

const DEP_SAMPLE = {
  idDeposito: 3,
  idExpediente: 2,
  idBeneficiario: 7,
  numeroDeposito: 'DEP-2026-0002',
  depositante: 'BANCO DE LA NACION',
  moneda: 'PEN',
  monto: 750,
  estadoDeposito: 'PENDIENTE_PROVEIDO',
  fechaEmision: '2026-12-02T12:05:00Z',
  versionControl: 0,
  creadoEn: '2026-12-02T12:41:07Z',
  actualizadoEn: '2026-12-02T12:41:07Z',
}

const VERSION_SAMPLE = {
  idVersion: 5,
  idDeposito: 3,
  numeroDeposito: 'DEP-2026-0002',
  depositante: 'BANCO DE LA NACION',
  moneda: 'PEN',
  monto: 750,
  organoJurisdiccional: '2DO JUZGADO CIVIL DE HUAMANGA',
  secretario: 'SEC. ORIGINAL',
  demandante: 'DEMANDANTE ORIGINAL',
  demandado: 'DEMANDADO ORIGINAL',
  motivoDeposito: 'MOTIVO ORIGINAL',
  esVigente: true,
  creadoEn: '2026-12-02T12:44:06Z',
}

describe('TASK-88C: Búsqueda por número oficial de depósito en componentes frontend', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('1. ModificacionDepositoPanel busca por N° de depósito con .trim(), carga versión vigente y permite enviar modificación', async () => {
    const byNumSpy = vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(DEP_SAMPLE)
    const verSpy = vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(VERSION_SAMPLE)
    const crearSolSpy = vi.spyOn(judicialService, 'crearSolicitudCambio').mockResolvedValue({
      idSolicitudCambio: 91,
      idDeposito: 3,
      idExpediente: 2,
      idRelacion: null,
      idUsuarioRegistra: '55555555-5555-4555-8555-555555555555',
      tipoCambio: 'MODIFICACION_DEPOSITO',
      datosPropuestos: '{}',
      estadoSolicitud: 'PENDIENTE',
      fechaRegistro: '2026-12-02T15:00:00Z',
    })

    render(<ModificacionDepositoPanel canRegister={true} />)

    // Parámetro vacío -> validación local
    fireEvent.click(screen.getByRole('button', { name: /Buscar por N° de Depósito/i }))
    expect(await screen.findByText(/Ingrese el número oficial del depósito/i)).toBeInTheDocument()
    expect(byNumSpy).not.toHaveBeenCalled()

    // Búsqueda con espacios laterales -> .trim() y carga de versión vigente
    fireEvent.change(screen.getByLabelText(/Número de Depósito a Modificar/i), {
      target: { value: '  DEP-2026-0002  ' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por N° de Depósito/i }))

    expect(await screen.findByTestId('modificacion-deposito-resumen')).toBeInTheDocument()
    expect(byNumSpy).toHaveBeenCalledWith('DEP-2026-0002', expect.any(AbortSignal))
    expect(verSpy).toHaveBeenCalledWith(3, expect.any(AbortSignal))

    // Enviar modificación sin haber ingresado manualmente el ID interno
    fireEvent.change(screen.getByLabelText(/^Secretario/i), { target: { value: 'Rosa Quispe' } })
    fireEvent.change(screen.getByLabelText(/Motivo de la Modificación/i), {
      target: { value: 'Corrección de secretario' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Solicitar Modificación/i }))
    fireEvent.click(await screen.findByRole('button', { name: /Confirmar y Enviar Solicitud/i }))

    await waitFor(() => expect(crearSolSpy).toHaveBeenCalledTimes(1))
    expect(crearSolSpy.mock.calls[0][0].idDeposito).toBe(3)
    expect(crearSolSpy.mock.calls[0][0].tipoCambio).toBe('MODIFICACION_DEPOSITO')
  })

  it('2. ModificacionDepositoPanel diferencia errores 404, 400, 401 y 403 al buscar por número', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero')
      .mockRejectedValueOnce(new ApiError(404, 'No encontrado'))
      .mockRejectedValueOnce(new ApiError(400, 'Formato inválido de número'))
      .mockRejectedValueOnce(new ApiError(403, 'Prohibido'))
      .mockRejectedValueOnce(new ApiError(401, 'No autorizado'))

    render(<ModificacionDepositoPanel canRegister={true} />)
    const input = screen.getByLabelText(/Número de Depósito a Modificar/i)
    const btn = screen.getByRole('button', { name: /Buscar por N° de Depósito/i })
    fireEvent.change(input, { target: { value: 'DEP-X' } })

    fireEvent.click(btn)
    expect(await screen.findByText(/No se encontró un depósito con el número oficial indicado/i)).toBeInTheDocument()
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|404|DEP-X/)

    fireEvent.click(btn)
    expect(await screen.findByText(/El número de depósito indicado no es válido/i)).toBeInTheDocument()
    expect(screen.queryByText(/Formato inválido de número/i)).not.toBeInTheDocument()

    fireEvent.click(btn)
    expect(await screen.findByText(/Su cuenta no tiene autorización para consultar depósitos/i)).toBeInTheDocument()
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Prohibido/)

    fireEvent.click(btn)
    expect(await screen.findByText(/No se pudo validar su sesión/i)).toBeInTheDocument()
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|401|Unauthorized|No autorizado/)
  })

  it('3. SolicitudesValidacionPanel resuelve depósito por número y carga solicitudes asociadas para revisión', async () => {
    vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue({
      content: [],
      page: 0,
      size: 20,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
    })
    const byNumSpy = vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(DEP_SAMPLE)
    const byDepSpy = vi.spyOn(judicialService, 'getSolicitudesByDeposito').mockResolvedValue([
      {
        idSolicitudCambio: 91,
        idDeposito: 3,
        idExpediente: 2,
        idRelacion: null,
        idUsuarioRegistra: '55555555-5555-4555-8555-555555555555',
        tipoCambio: 'MODIFICACION_DEPOSITO',
        datosPropuestos: '{"motivoCambio":"Ajuste"}',
        estadoSolicitud: 'PENDIENTE',
        fechaRegistro: '2026-12-02T15:00:00Z',
      },
    ])
    const getSolSpy = vi.spyOn(judicialService, 'getSolicitudCambio').mockResolvedValue({
      idSolicitudCambio: 91,
      idDeposito: 3,
      idExpediente: 2,
      idRelacion: null,
      idUsuarioRegistra: '55555555-5555-4555-8555-555555555555',
      tipoCambio: 'MODIFICACION_DEPOSITO',
      datosPropuestos: '{"motivoCambio":"Ajuste"}',
      estadoSolicitud: 'PENDIENTE',
      fechaRegistro: '2026-12-02T15:00:00Z',
    })
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={true}
        canValidateRevocations={false}
        currentUserId="44444444-4444-4444-8444-444444444444"
      />
    )

    fireEvent.change(screen.getByLabelText(/Número de Depósito \(Historial de Solicitudes\)/i), {
      target: { value: '  DEP-2026-0002  ' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por N° Depósito/i }))

    expect(await screen.findByTestId('bandeja-deposito-lookup-result')).toBeInTheDocument()
    expect(byNumSpy).toHaveBeenCalledWith('DEP-2026-0002', expect.any(AbortSignal))
    expect(byDepSpy).toHaveBeenCalledWith(3, expect.any(AbortSignal))

    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #91/i }))
    await waitFor(() => expect(getSolSpy).toHaveBeenCalledWith(91, expect.any(AbortSignal)))
  })

  it('4. AltaDepositoPanel y BeneficiariosPanel integran búsqueda por número de depósito con .trim() y manejo de 200 (TASK-77F: DepositosPanel retirado)', async () => {
    const byNumSpy = vi
      .spyOn(judicialService, 'getDepositoByNumero')
      .mockResolvedValueOnce(DEP_SAMPLE)
      .mockResolvedValueOnce(DEP_SAMPLE)

    // AltaDepositoPanel: 200 -> advierte depósito existente
    const { unmount: u2 } = render(
      <AltaDepositoPanel
        canRegister={true}
        canConsultExpediente={true}
        canConsultBeneficiario={true}
        canConsultAsociaciones={true}
      />
    )
    fireEvent.change(screen.getByLabelText(/Número de Depósito/i), {
      target: { value: '  DEP-2026-0002  ' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Verificar N°/i }))
    expect(await screen.findByText(/Ya existe el depósito #3 \(DEP-2026-0002\)/i)).toBeInTheDocument()
    u2()

    // BeneficiariosPanel: consulta depósito por número oficial
    render(
      <BeneficiariosPanel
        canRegister={false}
        canConsultBeneficiario={true}
        canConsultExpediente={false}
      />
    )
    fireEvent.change(screen.getByLabelText(/^Número de Depósito/i), {
      target: { value: '  DEP-2026-0002  ' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))
    expect(await screen.findByTestId('beneficiarios-deposito-preview')).toHaveTextContent('Depósito: DEP-2026-0002')
    expect(byNumSpy).toHaveBeenCalledTimes(2)
    expect(byNumSpy).toHaveBeenNthCalledWith(1, 'DEP-2026-0002', expect.any(AbortSignal))
  })
})
