import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'

describe('TASK-86C: BeneficiariosPanel y creación de asociaciones', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('valida campos obligatorios, DNI de 8 dígitos, correo y longitudes máximas sin invocar el servicio', () => {
    const spy = vi.spyOn(judicialService, 'crearBeneficiario')

    render(
      <BeneficiariosPanel
        canRegister={true}
        canConsultBeneficiario={true}
        canConsultExpediente={true}
      />
    )

    // TASK-UX-03 (F): formulario vacío — botón deshabilitado y sin errores de entrada.
    const registrar = screen.getByRole('button', { name: /Registrar Beneficiario/i })
    expect(registrar).toBeDisabled()
    expect(screen.queryByText(/El DNI es obligatorio\./i)).not.toBeInTheDocument()

    // Los errores aparecen al editar cada campo y se limpian al corregirlo.
    fireEvent.change(screen.getByLabelText(/DNI \(8 dígitos\)/i), { target: { value: '1234ABC' } })
    // El campo DNI no admite letras. TASK-UX-04E-FIX-02 (H-03): antes se retiraban en silencio («1234ABC» → «1234»);
    // ahora la inserción se rechaza entera, con aviso, y el campo conserva su valor.
    expect(screen.getByLabelText(/DNI \(8 dígitos\)/i)).toHaveValue('')
    expect(screen.getByText(/lo ingresado contiene «A»/i)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/DNI \(8 dígitos\)/i), { target: { value: '1234' } })
    expect(screen.getByLabelText(/DNI \(8 dígitos\)/i)).toHaveValue('1234')
    expect(screen.getByText(/exactamente 8 dígitos/i)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/DNI \(8 dígitos\)/i), { target: { value: '' } })
    expect(screen.getByText(/El DNI es obligatorio\./i)).toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/^Nombres/i), { target: { value: 'Juan2' } })
    expect(screen.getByText(/Los nombres solo pueden contener letras/i)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/^Nombres/i), { target: { value: 'A'.repeat(101) } })
    expect(screen.getByText(/Los nombres no pueden superar 100 caracteres/i)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/^Apellidos/i), { target: { value: 'Pérez @' } })
    expect(screen.getByText(/Los apellidos solo pueden contener letras/i)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/Teléfono/i), { target: { value: 'PHONE-1' } })
    expect(screen.getByText(/El teléfono debe tener entre 6 y 15 dígitos/i)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/Teléfono/i), { target: { value: '9'.repeat(21) } })
    expect(screen.getByText(/teléfono no puede superar 20 caracteres/i)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/Correo electrónico/i), { target: { value: 'correo-invalido' } })
    expect(screen.getByText(/Ingrese un correo electrónico válido/i)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText(/Dirección/i), { target: { value: 'D'.repeat(256) } })
    expect(screen.getByText(/dirección no puede superar 255 caracteres/i)).toBeInTheDocument()
    expect(registrar).toBeDisabled()

    // Corregir todo habilita el botón y limpia los errores.
    fireEvent.change(screen.getByLabelText(/DNI \(8 dígitos\)/i), { target: { value: '45128934' } })
    fireEvent.change(screen.getByLabelText(/^Nombres/i), { target: { value: 'María-José' } })
    fireEvent.change(screen.getByLabelText(/^Apellidos/i), { target: { value: "De la Cruz O'Higgins" } })
    fireEvent.change(screen.getByLabelText(/Teléfono/i), { target: { value: '+51 966 123 456' } })
    fireEvent.change(screen.getByLabelText(/Correo electrónico/i), { target: { value: 'maria@dominio.pe' } })
    fireEvent.change(screen.getByLabelText(/Dirección/i), { target: { value: 'Jr. Lima 123, Huamanga' } })
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(registrar).toBeEnabled()
    expect(spy).not.toHaveBeenCalled()
  })

  it('crea beneficiario exitosamente, muestra ID asignado, precarga asociación y no loguea PII', async () => {
    const logSpy = vi.spyOn(console, 'log').mockImplementation(() => {})
    const infoSpy = vi.spyOn(console, 'info').mockImplementation(() => {})
    const spy = vi.spyOn(judicialService, 'crearBeneficiario').mockResolvedValue({
      idBeneficiario: 10,
      dni: '45128934',
      nombres: 'María',
      apellidos: 'Quispe',
      correo: 'maria@example.invalid',
      creadoEn: '2026-12-02T15:00:00Z',
    })

    render(
      <BeneficiariosPanel
        canRegister={true}
        canConsultBeneficiario={true}
        canConsultExpediente={true}
      />
    )

    fireEvent.change(screen.getByLabelText(/DNI \(8 dígitos\)/i), { target: { value: '45128934' } })
    fireEvent.change(screen.getByLabelText(/^Nombres/i), { target: { value: 'María' } })
    fireEvent.change(screen.getByLabelText(/^Apellidos/i), { target: { value: 'Quispe' } })
    fireEvent.change(screen.getByLabelText(/Correo electrónico/i), { target: { value: 'maria@example.invalid' } })
    fireEvent.click(screen.getByRole('button', { name: /Registrar Beneficiario/i }))

    await waitFor(() => {
      expect(screen.getByText(/Beneficiario registrado/i)).toBeInTheDocument()
      expect(screen.getByRole('alert')).toHaveTextContent(/María Quispe \(DNI \*\*\*\*8934\) quedó registrado/i)
      expect(screen.getByRole('alert')).not.toHaveTextContent(/#10/)
    })

    expect(spy).toHaveBeenCalledWith({
      dni: '45128934',
      nombres: 'María',
      apellidos: 'Quispe',
      telefono: undefined,
      correo: 'maria@example.invalid',
      direccion: undefined,
    })
    expect((screen.getByLabelText(/ID de Beneficiario/i) as HTMLInputElement).value).toBe('10')
    expect(screen.getByTestId('beneficiario-preview')).toHaveTextContent('María Quispe')
    expect(logSpy).not.toHaveBeenCalled()
    expect(infoSpy).not.toHaveBeenCalled()
  })

  it('maneja HTTP 409 por DNI duplicado, error de red y previene doble envío', async () => {
    let resolvePending!: (val: never) => void
    const pendingPromise = new Promise<never>((resolve) => {
      resolvePending = resolve
    })
    const spy = vi
      .spyOn(judicialService, 'crearBeneficiario')
      .mockRejectedValueOnce(new ApiError(409, 'DNI duplicado'))
      .mockRejectedValueOnce(new TypeError('Network failure'))
      .mockReturnValueOnce(pendingPromise)

    render(
      <BeneficiariosPanel
        canRegister={true}
        canConsultBeneficiario={true}
        canConsultExpediente={true}
      />
    )

    const fillValid = () => {
      fireEvent.change(screen.getByLabelText(/DNI \(8 dígitos\)/i), { target: { value: '45128935' } })
      fireEvent.change(screen.getByLabelText(/^Nombres/i), { target: { value: 'Juan' } })
      fireEvent.change(screen.getByLabelText(/^Apellidos/i), { target: { value: 'Pérez' } })
    }

    // 409 Conflict
    fillValid()
    fireEvent.click(screen.getByRole('button', { name: /Registrar Beneficiario/i }))
    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/Ya existe un beneficiario registrado con el DNI ingresado/i)
      expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|409|Conflict|DNI duplicado|45128935/)
    })

    // Error de red
    fireEvent.click(screen.getByRole('button', { name: /Registrar Beneficiario/i }))
    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/No se pudo conectar con el sistema/i)
      expect(screen.getByRole('alert')).not.toHaveTextContent(/Network failure/)
    })

    // Prevención de doble envío
    const submitBtn = screen.getByRole('button', { name: /Registrar Beneficiario/i })
    fireEvent.click(submitBtn)
    fireEvent.click(submitBtn)
    expect(spy).toHaveBeenCalledTimes(3)
    resolvePending(undefined as never)
  })

  it('crea asociación tras verificar beneficiario y expediente, y maneja 409/404', async () => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue({
      idBeneficiario: 2,
      dni: '90000085',
      nombres: 'Beneficiario Sintetico',
      apellidos: 'Prueba',
      creadoEn: '2026-12-02T12:00:00Z',
    })
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue({
      idExpediente: 2,
      numeroExpediente: '00998-2026-0-0501-JR-CI-01',
      anio: 2026,
      codigoDistritoJudicial: '0501',
      tipoOrgano: 'JR',
      especialidad: 'CI',
      numeroJuzgado: '01',
      estado: 'EN_TRAMITE',
      creadoEn: '2026-12-02T12:00:00Z',
      actualizadoEn: '2026-12-02T12:00:00Z',
    })
    const asocSpy = vi
      .spyOn(judicialService, 'crearAsociacion')
      .mockResolvedValueOnce({
        idRelacion: 7,
        idBeneficiario: 2,
        idExpediente: 2,
        relacionExpediente: 'DEMANDANTE',
        fechaInicio: '2026-12-02T15:00:00Z',
        estadoAsociacion: 'ACTIVO',
        autorizado: true,
        creadoEn: '2026-12-02T15:00:00Z',
      })
      .mockRejectedValueOnce(new ApiError(409, 'Ya existe una asociación activa'))
      .mockRejectedValueOnce(new ApiError(404, 'Expediente no encontrado'))

    render(
      <BeneficiariosPanel
        canRegister={true}
        canConsultBeneficiario={true}
        canConsultExpediente={true}
      />
    )

    fireEvent.change(screen.getByLabelText(/ID de Beneficiario/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario/i }))
    await waitFor(() => {
      expect(screen.getByTestId('beneficiario-preview')).toHaveTextContent('Beneficiario Sintetico Prueba')
    })

    fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    await waitFor(() => {
      expect(screen.getByTestId('expediente-preview')).toHaveTextContent('00998-2026-0-0501-JR-CI-01')
    })

    fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))
    await waitFor(() => {
      expect(screen.getByText(/Asociación confirmada por el servidor/i)).toBeInTheDocument()
      expect(screen.getByText(/quedó asociado al expediente/)).toBeInTheDocument()
      expect(screen.queryByText(/#7/)).not.toBeInTheDocument()
      expect(screen.getByText(/Autorizado para consulta: Sí/i)).toBeInTheDocument()
    })
    expect(asocSpy).toHaveBeenCalledWith({
      idBeneficiario: 2,
      idExpediente: 2,
      relacionExpediente: 'DEMANDANTE',
      observacion: undefined,
      numeroExpedienteVerificado: '00998-2026-0-0501-JR-CI-01',
      dniBeneficiarioVerificado: '90000085',
    })

    // 409 asociación duplicada
    fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))
    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/Ya existe una asociación activa entre el beneficiario y el expediente seleccionados/i)
    })

    // 404 recurso inexistente
    fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))
    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/No se encontró el beneficiario o el expediente seleccionado/i)
      expect(screen.getByRole('alert')).not.toHaveTextContent(/Expediente no encontrado|HTTP|404/)
    })
  })

  it('respeta visibilidad RBAC: oculta formularios sin DEPOSITO_REGISTRAR y oculta pestaña sin permisos', () => {
    // Panel solo lectura (validador)
    const { unmount } = render(
      <BeneficiariosPanel
        canRegister={false}
        canConsultBeneficiario={true}
        canConsultExpediente={true}
      />
    )
    expect(screen.queryByRole('button', { name: /Registrar Beneficiario/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Crear Asociación/i })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Verificar Beneficiario/i })).toBeInTheDocument()
    unmount()

    // JudicialAreaPage con usuario solo EXPEDIENTE_CONSULTAR (sin DEPOSITO_REGISTRAR ni DEPOSITO_VALIDAR)
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111112',
      username: 'solo.consulta',
      correo: 'consulta@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.queryByRole('tab', { name: /Beneficiarios/i })).not.toBeInTheDocument()
  })
})
