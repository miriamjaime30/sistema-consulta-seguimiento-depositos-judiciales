import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'

describe('TASK-88B: Integración frontend de búsquedas por identificadores de negocio', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('1. JudicialAreaPage consulta expediente por número oficial sin exigir ID interno y maneja 404/403', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '55555555-5555-4555-8555-555555555555',
      username: 'operador.judicial',
      correo: 'op@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['EXPEDIENTE_CONSULTAR', 'DEPOSITO_REGISTRAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const byNumSpy = vi
      .spyOn(judicialService, 'getExpedienteByNumero')
      .mockResolvedValueOnce({
        idExpediente: 44,
        numeroExpediente: '00044-2026-0-0501-JR-CI-01',
        anio: 2026,
        codigoDistritoJudicial: '0501',
        tipoOrgano: 'JR',
        especialidad: 'CI',
        numeroJuzgado: '01',
        estado: 'EN_TRAMITE',
      })
      .mockRejectedValueOnce(new ApiError(404, 'No encontrado'))
      .mockRejectedValueOnce(new ApiError(403, 'Prohibido'))

    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )

    const input = screen.getByRole('textbox', { name: /^Número de Expediente/i })
    fireEvent.change(input, { target: { value: '00044-2026-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))

    expect(await screen.findByText('00044-2026-0-0501-JR-CI-01')).toBeInTheDocument()
    expect(byNumSpy).toHaveBeenCalledWith('00044-2026-0-0501-JR-CI-01', expect.any(AbortSignal))

    // 404
    fireEvent.change(input, { target: { value: '00777-2026-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))
    expect(await screen.findByText(/No se encontró un expediente con el número oficial indicado/i)).toBeInTheDocument()

    // 403
    fireEvent.change(input, { target: { value: '00888-2026-0-0501-JR-CI-01' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))
    expect(await screen.findByText(/Su cuenta no tiene autorización para consultar expedientes/i)).toBeInTheDocument()
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|Prohibido/)
  })

  it('2. BeneficiariosPanel busca por DNI vía POST sin DNI en URL/query, valida 8 dígitos y omite PII extra', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          idBeneficiario: 18,
          dni: '90000018',
          nombres: 'Lucia',
          apellidos: 'Vargas',
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      )
    )
    vi.stubGlobal('fetch', fetchMock)

    render(
      <BeneficiariosPanel
        canRegister={true}
        canConsultBeneficiario={true}
        canConsultExpediente={true}
      />
    )

    // Validación DNI inválido (<8 dígitos)
    fireEvent.change(screen.getByLabelText(/Buscar Beneficiario por DNI/i), {
      target: { value: '1234' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por DNI/i }))
    expect(await screen.findByText(/DNI válido de exactamente 8 dígitos/i)).toBeInTheDocument()
    expect(fetchMock).not.toHaveBeenCalled()

    // Búsqueda exitosa por POST
    fireEvent.change(screen.getByLabelText(/Buscar Beneficiario por DNI/i), {
      target: { value: '90000018' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por DNI/i }))

    const preview = await screen.findByTestId('beneficiario-preview')
    expect(preview).toHaveTextContent('Beneficiario: Lucia Vargas')
    expect(preview).toHaveTextContent('Lucia Vargas')
    // TASK-94: el DNI se enmascara y solo se muestran los últimos cuatro dígitos.
    expect(preview).toHaveTextContent('****0018')
    expect(preview.textContent).not.toContain('90000018')
    expect(preview.textContent).not.toContain('•')

    // Verificar que fetch usó POST /api/v1/beneficiarios/buscar y NO incluyó el DNI en la URL
    expect(fetchMock).toHaveBeenCalledTimes(1)
    const [calledUrl, calledInit] = fetchMock.mock.calls[0] as [string, RequestInit]
    expect(calledUrl).toMatch(/\/api\/v1\/beneficiarios\/buscar$/)
    expect(calledUrl).not.toContain('90000018')
    expect(calledInit.method).toBe('POST')
    expect(JSON.parse(String(calledInit.body))).toEqual({ dni: '90000018' })
    expect((screen.getByLabelText(/ID de Beneficiario/i) as HTMLInputElement).value).toBe('18')
  })

  it('3. BeneficiariosPanel maneja errores HTTP 400, 401, 403 y 404 en búsqueda por DNI', async () => {
    vi.spyOn(judicialService, 'buscarBeneficiarioPorDni')
      .mockRejectedValueOnce(new ApiError(404, 'No encontrado'))
      .mockRejectedValueOnce(new ApiError(400, 'DNI inválido en servidor'))
      .mockRejectedValueOnce(new ApiError(403, 'Prohibido'))
      .mockRejectedValueOnce(new ApiError(401, 'No autorizado'))

    render(
      <BeneficiariosPanel
        canRegister={false}
        canConsultBeneficiario={true}
        canConsultExpediente={false}
      />
    )

    const dniInput = screen.getByLabelText(/Buscar Beneficiario por DNI/i)
    const btn = screen.getByRole('button', { name: /Buscar por DNI/i })
    fireEvent.change(dniInput, { target: { value: '90000099' } })

    fireEvent.click(btn)
    expect(await screen.findByText(/No se encontró un beneficiario con el DNI indicado/i)).toBeInTheDocument()
    expect(screen.getByRole('alert')).not.toHaveTextContent(/90000099|HTTP|404/)

    fireEvent.click(btn)
    expect(await screen.findByText(/El DNI indicado no es válido/i)).toBeInTheDocument()
    expect(screen.queryByText(/DNI inválido en servidor/i)).not.toBeInTheDocument()

    fireEvent.click(btn)
    expect(await screen.findByText(/Su cuenta no tiene autorización para consultar beneficiarios/i)).toBeInTheDocument()
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Prohibido/)

    fireEvent.click(btn)
    expect(await screen.findByText(/No se pudo validar su sesión/i)).toBeInTheDocument()
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|401|Unauthorized|No autorizado/)
  })

  it('4. AsociacionesPanel consulta por N° de Expediente y por DNI + N° de Expediente sin exigir IDs internos', async () => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue({
      idExpediente: 30,
      numeroExpediente: '00030-2026-0-0501-JR-CI-01',
      anio: 2026,
      codigoDistritoJudicial: '0501',
      tipoOrgano: 'JR',
      especialidad: 'CI',
      numeroJuzgado: '01',
      estado: 'EN_TRAMITE',
    })
    const dniSpy = vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockResolvedValue({
      idBeneficiario: 14,
      dni: '90000014',
      nombres: 'Rosa',
      apellidos: 'Flores',
    })
    const byExpSpy = vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([
      {
        idRelacion: 77,
        idBeneficiario: 14,
        idExpediente: 30,
        relacionExpediente: 'DEMANDANTE',
        fechaInicio: '2026-01-01T00:00:00Z',
        estadoAsociacion: 'ACTIVO',
        autorizado: true,
        creadoEn: '2026-01-01T00:00:00Z',
      },
    ])
    const histSpy = vi.spyOn(judicialService, 'getAsociacionHistorial').mockResolvedValue([
      {
        idRelacion: 77,
        idBeneficiario: 14,
        idExpediente: 30,
        relacionExpediente: 'DEMANDANTE',
        fechaInicio: '2026-01-01T00:00:00Z',
        estadoAsociacion: 'ACTIVO',
        autorizado: true,
        creadoEn: '2026-01-01T00:00:00Z',
      },
    ])

    // TASK-94: los modos por número y DNI requieren EXPEDIENTE_CONSULTAR y consulta de beneficiarios.
    render(
      <AsociacionesPanel
        canConsult={true}
        canRequestRevocation={false}
        canConsultExpediente={true}
        canConsultBeneficiario={true}
      />
    )

    // Modo 1: Por N° de Expediente
    fireEvent.click(screen.getByLabelText(/Por N° de Expediente/i))
    fireEvent.change(screen.getByLabelText(/Número de Expediente/i), {
      target: { value: '00030-2026-0-0501-JR-CI-01' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

    await waitFor(() => expect(byExpSpy).toHaveBeenCalledWith(30, expect.any(AbortSignal)))
    expect(await screen.findByText('#77')).toBeInTheDocument()
    // TASK-UX-03 (B): la fila se identifica con el número oficial del expediente, no con su código interno.
    expect(screen.getByTestId('asociacion-identificacion')).toHaveTextContent('00030-2026-0-0501-JR-CI-01')

    // Modo 2: Por DNI y N° Expediente
    fireEvent.click(screen.getByLabelText(/Historial por DNI y N° de Expediente/i))
    fireEvent.change(screen.getByLabelText(/DNI del Beneficiario/i), {
      target: { value: '90000014' },
    })
    fireEvent.change(screen.getByLabelText(/Número de Expediente/i), {
      target: { value: '00030-2026-0-0501-JR-CI-01' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

    await waitFor(() => expect(histSpy).toHaveBeenCalledWith(14, 30, expect.any(AbortSignal)))
    expect(dniSpy).toHaveBeenCalledWith('90000014', expect.any(AbortSignal))
  })
})
