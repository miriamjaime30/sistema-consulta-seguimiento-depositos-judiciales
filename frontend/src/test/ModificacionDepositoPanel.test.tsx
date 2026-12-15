import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { ModificacionDepositoPanel } from '../components/judicial/ModificacionDepositoPanel'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'

const DEP_SAMPLE = {
  idDeposito: 3,
  idExpediente: 2,
  idBeneficiario: 2,
  numeroDeposito: 'DEP-SYNTH-T85-0002',
  depositante: 'DEPOSITANTE INMUTABLE',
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
  numeroDeposito: 'DEP-SYNTH-T85-0002',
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
}

describe('TASK-86E: ModificacionDepositoPanel — Solicitudes MODIFICACION_DEPOSITO', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('1. respeta visibilidad por DEPOSITO_REGISTRAR en panel y en JudicialAreaPage', () => {
    const { unmount } = render(<ModificacionDepositoPanel canRegister={false} />)
    expect(screen.queryByLabelText(/ID de Depósito a Modificar/i)).not.toBeInTheDocument()
    unmount()

    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '44444444-4444-4444-8444-444444444444',
      username: 'validador.sin.reg',
      correo: 'val@example.test',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['DEPOSITO_VALIDAR', 'EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const { unmount: unmountVal } = render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.queryByRole('tab', { name: /Solicitar Modificación/i })).not.toBeInTheDocument()
    unmountVal()

    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111111',
      username: 'judicial.con.reg',
      correo: 'jud@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )
    expect(screen.getByRole('tab', { name: /Solicitar Modificación/i })).toBeInTheDocument()
  })

  it('2-3. bloquea el formulario ante depósito inexistente (404) o ausencia de versión vigente', async () => {
    vi.spyOn(judicialService, 'getDeposito')
      .mockRejectedValueOnce(new ApiError(404, 'No encontrado'))
      .mockResolvedValueOnce(DEP_SAMPLE)
    vi.spyOn(judicialService, 'getVersionVigenteDeposito')
      .mockRejectedValueOnce(new ApiError(404, 'No encontrado'))
      .mockResolvedValueOnce({ ...VERSION_SAMPLE, esVigente: false })

    render(<ModificacionDepositoPanel canRegister={true} />)

    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '999' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito y Versión Vigente/i }))
    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/No se encontró un depósito con el código interno indicado/i)
      expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|404|No encontrado|999/)
    })
    expect(screen.queryByRole('button', { name: /Solicitar Modificación de Depósito/i })).not.toBeInTheDocument()

    // Sin versión vigente verificable
    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '3' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito y Versión Vigente/i }))
    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/no cuenta con una versión vigente verificable/i)
    })
    expect(screen.queryByRole('button', { name: /Solicitar Modificación de Depósito/i })).not.toBeInTheDocument()
  })

  it('4-7. muestra versión vigente y campos financieros inmutables, y valida obligatorios y longitudes máximas', async () => {
    vi.spyOn(judicialService, 'getDeposito').mockResolvedValue(DEP_SAMPLE)
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(VERSION_SAMPLE)
    const crearSpy = vi.spyOn(judicialService, 'crearSolicitudCambio')

    render(<ModificacionDepositoPanel canRegister={true} />)

    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '3' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito y Versión Vigente/i }))

    await waitFor(() => {
      expect(screen.getByTestId('modificacion-deposito-resumen')).toBeInTheDocument()
    })

    const resumen = screen.getByTestId('modificacion-deposito-resumen')
    expect(resumen).toHaveTextContent('Versión vigente')
    expect(resumen).toHaveTextContent('DEPOSITANTE INMUTABLE')
    expect(resumen).toHaveTextContent('PEN 750')
    expect(screen.queryByLabelText(/^Monto/i)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/^Moneda/i)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/^Depositante/i)).not.toBeInTheDocument()

    // TASK-UX-03 (D): el depósito verificado queda bloqueado; se ofrece «Limpiar y buscar otro».
    expect(screen.getByLabelText(/ID de Depósito a Modificar/i)).toHaveAttribute('readonly')
    expect(screen.getByLabelText(/Número de Depósito a Modificar/i)).toHaveAttribute('readonly')
    expect(screen.getByLabelText(/Número de Depósito a Modificar/i)).toHaveValue('DEP-SYNTH-T85-0002')
    expect(screen.getByRole('button', { name: /Limpiar y buscar otro/i })).toBeInTheDocument()

    // Sin cambios: el botón está deshabilitado y se explica por qué.
    const enviar = screen.getByRole('button', { name: /Solicitar Modificación de Depósito/i })
    expect(enviar).toBeDisabled()
    expect(screen.getByTestId('modificacion-sin-cambios')).toBeInTheDocument()

    // Campos obligatorios vacíos: el error aparece al editar, no de entrada.
    expect(screen.queryByText(/El órgano jurisdiccional es obligatorio\./i)).not.toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/Órgano Jurisdiccional/i), { target: { value: '' } })
    expect(screen.getByText(/El órgano jurisdiccional es obligatorio\./i)).toBeInTheDocument()
    expect(screen.queryByTestId('modificacion-sin-cambios')).not.toBeInTheDocument()
    expect(enviar).toBeDisabled()

    // Motivo del cambio: obligatorio, con texto y longitud mínima; el error se limpia al corregir.
    fireEvent.change(screen.getByLabelText(/Motivo de la Modificación/i), { target: { value: 'corto' } })
    expect(screen.getByText(/al menos 10 caracteres/i)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/Motivo de la Modificación/i), { target: { value: '' } })
    expect(screen.getByText(/El motivo de la modificación es obligatorio\./i)).toBeInTheDocument()

    // Longitudes máximas y formato
    fireEvent.change(screen.getByLabelText(/Órgano Jurisdiccional/i), { target: { value: 'O'.repeat(151) } })
    fireEvent.change(screen.getByLabelText(/^Secretario/i), { target: { value: 'S'.repeat(101) } })
    fireEvent.change(screen.getByLabelText(/^Demandante/i), { target: { value: 'P'.repeat(151) } })
    fireEvent.change(screen.getByLabelText(/^Demandado/i), { target: { value: 'Q'.repeat(151) } })
    fireEvent.change(screen.getByLabelText(/Motivo del Depósito/i), { target: { value: 'M'.repeat(201) } })
    fireEvent.change(screen.getByLabelText(/Motivo de la Modificación/i), { target: { value: 'C'.repeat(501) } })

    expect(screen.getAllByText(/no puede superar 150 caracteres\./i)).toHaveLength(3)
    expect(screen.getByText(/El secretario no puede superar 100 caracteres\./i)).toBeInTheDocument()
    expect(screen.getByText(/motivo del depósito no puede superar 200 caracteres\./i)).toBeInTheDocument()
    expect(screen.getByText(/no puede superar 500 caracteres\./i)).toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/^Secretario/i), { target: { value: 'Sec. 2024' } })
    expect(screen.getByText(/El secretario solo puede contener letras/i)).toBeInTheDocument()
    expect(enviar).toBeDisabled()
    fireEvent.click(enviar)
    expect(crearSpy).not.toHaveBeenCalled()

    // «Limpiar y buscar otro» libera la búsqueda y descarta el formulario.
    fireEvent.click(screen.getByRole('button', { name: /Limpiar y buscar otro/i }))
    expect(screen.queryByTestId('modificacion-deposito-resumen')).not.toBeInTheDocument()
    expect(screen.getByLabelText(/ID de Depósito a Modificar/i)).toHaveValue('')
    expect(screen.getByLabelText(/ID de Depósito a Modificar/i)).not.toHaveAttribute('readonly')
  })

  it('8-11, 17-18. cancela diálogo, construye datosAnteriores/datosPropuestos exactos, registra PENDIENTE y no altera depósito local', async () => {
    vi.spyOn(judicialService, 'getDeposito').mockResolvedValue(DEP_SAMPLE)
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(VERSION_SAMPLE)
    const crearSpy = vi.spyOn(judicialService, 'crearSolicitudCambio').mockResolvedValue({
      idSolicitudCambio: 14,
      idDeposito: 3,
      idExpediente: 2,
      idUsuarioRegistra: '11111111-1111-4111-8111-111111111111',
      tipoCambio: 'MODIFICACION_DEPOSITO',
      datosPropuestos: '{}',
      estadoSolicitud: 'PENDIENTE',
      fechaRegistro: '2026-12-02T18:00:00Z',
    })

    render(<ModificacionDepositoPanel canRegister={true} />)

    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '3' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito y Versión Vigente/i }))
    await waitFor(() => expect(screen.getByTestId('modificacion-deposito-resumen')).toBeInTheDocument())

    fireEvent.change(screen.getByLabelText(/Órgano Jurisdiccional/i), {
      target: { value: '3ER JUZGADO CIVIL DE HUAMANGA' },
    })
    fireEvent.change(screen.getByLabelText(/^Secretario/i), {
      target: { value: 'SEC. NUEVO' },
    })
    fireEvent.change(screen.getByLabelText(/Motivo de la Modificación/i), {
      target: { value: 'Actualización de juzgado asignado' },
    })

    // 17. Cancelar diálogo no envía
    fireEvent.click(screen.getByRole('button', { name: /Solicitar Modificación de Depósito/i }))
    expect(screen.getByText(/Confirmar Solicitud de Modificación/i)).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: /Cancelar/i }))
    expect(crearSpy).not.toHaveBeenCalled()

    // Confirmar y enviar
    fireEvent.click(screen.getByRole('button', { name: /Solicitar Modificación de Depósito/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar y Enviar Solicitud/i }))

    await waitFor(() => {
      expect(screen.getByText(/Solicitud de modificación registrada/i)).toBeInTheDocument()
    })

    expect(crearSpy).toHaveBeenCalledTimes(1)
    const sentPayload = crearSpy.mock.calls[0][0]
    expect(sentPayload.idDeposito).toBe(3)
    expect(sentPayload.idExpediente).toBeNull()
    expect(sentPayload.idRelacion).toBeNull()
    expect(sentPayload.tipoCambio).toBe('MODIFICACION_DEPOSITO')

    const parsedPrev = JSON.parse(sentPayload.datosAnteriores!)
    expect(parsedPrev).toEqual({
      idVersionVigente: 5,
      organoJurisdiccional: '2DO JUZGADO CIVIL DE HUAMANGA',
      secretario: 'SEC. ORIGINAL',
      demandante: 'DEMANDANTE ORIGINAL',
      demandado: 'DEMANDADO ORIGINAL',
      motivoDeposito: 'MOTIVO ORIGINAL',
    })

    const parsedProp = JSON.parse(sentPayload.datosPropuestos)
    expect(parsedProp).toEqual({
      accion: 'MODIFICACION_DEPOSITO',
      organoJurisdiccional: '3ER JUZGADO CIVIL DE HUAMANGA',
      secretario: 'SEC. NUEVO',
      demandante: 'DEMANDANTE ORIGINAL',
      demandado: 'DEMANDADO ORIGINAL',
      motivoDeposito: 'MOTIVO ORIGINAL',
      motivoCambio: 'Actualización de juzgado asignado',
      numeroDepositoVerificado: 'DEP-SYNTH-T85-0002',
    })
    expect(parsedProp.monto).toBeUndefined()
    expect(parsedProp.moneda).toBeUndefined()

    // 11 & 18. Respuesta PENDIENTE y depósito local sin cambios
    expect(screen.getByText(/#14/)).toBeInTheDocument()
    expect(screen.getByText('Pendiente')).toBeInTheDocument()
    expect(screen.queryByText('PENDIENTE')).not.toBeInTheDocument()
    expect(screen.getByText(/no ha cambiado/i)).toBeInTheDocument()
    expect(screen.getByTestId('modificacion-deposito-resumen')).toHaveTextContent('Versión vigente')
  })

  it('12-16. maneja 409, 403, 422, error de red y previene doble envío', async () => {
    vi.spyOn(judicialService, 'getDeposito').mockResolvedValue(DEP_SAMPLE)
    vi.spyOn(judicialService, 'getVersionVigenteDeposito').mockResolvedValue(VERSION_SAMPLE)
    let resolvePending!: (val: never) => void
    const pendingPromise = new Promise<never>((resolve) => {
      resolvePending = resolve
    })
    const crearSpy = vi
      .spyOn(judicialService, 'crearSolicitudCambio')
      .mockRejectedValueOnce(new ApiError(409, 'Ya existe una solicitud abierta'))
      .mockRejectedValueOnce(new ApiError(403, 'Forbidden'))
      .mockRejectedValueOnce(new ApiError(422, 'Regla incumplida'))
      .mockRejectedValueOnce(new TypeError('Network failure'))
      .mockReturnValueOnce(pendingPromise)

    render(<ModificacionDepositoPanel canRegister={true} />)

    fireEvent.change(screen.getByLabelText(/ID de Depósito a Modificar/i), { target: { value: '3' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito y Versión Vigente/i }))
    await waitFor(() => expect(screen.getByTestId('modificacion-deposito-resumen')).toBeInTheDocument())

    fireEvent.change(screen.getByLabelText(/^Secretario/i), { target: { value: 'Rosa Quispe' } })
    fireEvent.change(screen.getByLabelText(/Motivo de la Modificación/i), {
      target: { value: 'Justificación válida' },
    })

    const submitAndConfirm = async (expectedRegex: RegExp) => {
      fireEvent.click(screen.getByRole('button', { name: /Solicitar Modificación de Depósito/i }))
      fireEvent.click(screen.getByRole('button', { name: /Confirmar y Enviar Solicitud/i }))
      await waitFor(() => {
        expect(screen.getByRole('alert')).toHaveTextContent(expectedRegex)
      })
    }

    await submitAndConfirm(/entra en conflicto con información registrada \(por ejemplo, otra solicitud abierta/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|409|Ya existe una solicitud abierta/)
    await submitAndConfirm(/Su cuenta no tiene autorización para solicitar modificaciones de depósitos/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|DEPOSITO_REGISTRAR/)
    await submitAndConfirm(/no cumple las reglas establecidas/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/Regla incumplida|422/)
    await submitAndConfirm(/No se pudo conectar con el sistema/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/Network failure/)

    // 16. Doble envío
    fireEvent.click(screen.getByRole('button', { name: /Solicitar Modificación de Depósito/i }))
    const confirmBtn = screen.getByRole('button', { name: /Confirmar y Enviar Solicitud/i })
    fireEvent.click(confirmBtn)
    fireEvent.click(confirmBtn)
    expect(crearSpy).toHaveBeenCalledTimes(5)
    resolvePending(undefined as never)
  })
})
