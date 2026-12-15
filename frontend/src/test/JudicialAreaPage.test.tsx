import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { apiClient } from '../services/api.client'
import { ApiError } from '../types/api.types'
import { MENSAJE_SESION_NO_VALIDADA, MENSAJE_SIN_CONEXION } from '../utils/etiquetasUI'

describe('JudicialAreaPage — Alineación RBAC granular (TASK-RBAC-02)', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('PERSONAL_JUDICIAL con DEPOSITO_REGISTRAR y EXPEDIENTE_CONSULTAR visualiza consultas y registro', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111111',
      username: 'jperez',
      correo: 'jperez@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('tab', { name: /Consultar Expediente \/ Depósito/i })).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: /Registrar Nuevo Expediente/i })).toBeInTheDocument()
    expect(screen.getByText(/Consultar Causa Judicial/i)).toBeInTheDocument()
    expect(screen.getByText(/Consultar Depósito Judicial/i)).toBeInTheDocument()
  })

  it('PERSONAL_VALIDADOR con DEPOSITO_VALIDAR y EXPEDIENTE_CONSULTAR ve consultas sin alta de expedientes', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '44444444-4444-4444-8444-444444444444',
      username: 'mvalenzuela',
      correo: 'validador@example.test',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['DEPOSITO_VALIDAR', 'EXPEDIENTE_CONSULTAR', 'REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('tab', { name: /Consultar Expediente \/ Depósito/i })).toBeInTheDocument()
    expect(screen.queryByRole('tab', { name: /Registrar Nuevo Expediente/i })).not.toBeInTheDocument()
    expect(screen.getByText(/sin autorización para registrar/i)).toBeInTheDocument()
    expect(document.body).not.toHaveTextContent(/DEPOSITO_REGISTRAR|judicial-service/)
    expect(screen.getByText(/Consultar Causa Judicial/i)).toBeInTheDocument()
    expect(screen.getByText(/Consultar Depósito Judicial/i)).toBeInTheDocument()
  })

  it('oculta consulta de expediente cuando falta EXPEDIENTE_CONSULTAR aunque exista DEPOSITO_VALIDAR', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '44444444-4444-4444-8444-444444444444',
      username: 'mvalenzuela.sin.exp',
      correo: 'validador@example.test',
      roles: ['PERSONAL_VALIDADOR'],
      authorities: ['DEPOSITO_VALIDAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.queryByText(/Consultar Causa Judicial/i)).not.toBeInTheDocument()
    expect(screen.getByText(/Consultar Depósito Judicial/i)).toBeInTheDocument()
  })

  it('ADMINISTRADOR queda completamente bloqueado de /judicial y sin permiso de alta', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '22222222-2222-4222-8222-222222222222',
      username: 'admin.test',
      correo: 'admin@example.test',
      roles: ['ADMINISTRADOR'],
      authorities: ['USUARIO_CREAR', 'USUARIO_MODIFICAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    render(
      <MemoryRouter initialEntries={['/judicial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
    expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden|PERSONAL_|ADMINISTRADOR|BENEFICIARIO_|_CONSULTAR/)
    expect(screen.queryByText(/Registrar Nuevo Expediente/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Consultar Causa Judicial/i)).not.toBeInTheDocument()
  })

  describe('H-01: Visibilidad de Bandeja Cuatro Ojos según autoridades del backend', () => {
    it('usuario con DEPOSITO_VALIDAR visualiza la bandeja y lista pendientes sin forzar filtro de revocaciones', async () => {
      vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
        id: '44444444-4444-4444-8444-444444444444',
        username: 'validador.deposito',
        correo: 'val.dep@example.test',
        roles: ['PERSONAL_VALIDADOR'],
        authorities: ['DEPOSITO_VALIDAR', 'EXPEDIENTE_CONSULTAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })
      const listSpy = vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue({
        content: [],
        page: 0,
        size: 20,
        totalElements: 0,
        totalPages: 0,
        first: true,
        last: true,
      })

      render(
        <MemoryRouter>
          <AuthProvider>
            <JudicialAreaPage />
          </AuthProvider>
        </MemoryRouter>
      )

      const tab = screen.getByRole('tab', { name: /Bandeja Cuatro Ojos/i })
      expect(tab).toBeInTheDocument()
      fireEvent.click(tab)

      await waitFor(() => {
        expect(listSpy).toHaveBeenCalledWith(expect.objectContaining({ page: 0, size: 20, tipoCambio: undefined }))
      })
    })

    it('usuario con ASOCIACION_REVOCAR_VALIDAR visualiza la bandeja', () => {
      vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
        id: '44444444-4444-4444-8444-444444444445',
        username: 'validador.asoc',
        correo: 'val.asoc@example.test',
        roles: ['PERSONAL_VALIDADOR'],
        authorities: ['ASOCIACION_REVOCAR_VALIDAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })

      render(
        <MemoryRouter>
          <AuthProvider>
            <JudicialAreaPage />
          </AuthProvider>
        </MemoryRouter>
      )

      expect(screen.getByRole('tab', { name: /Bandeja Cuatro Ojos/i })).toBeInTheDocument()
    })

    it('usuario con DEPOSITO_VALIDAR y ASOCIACION_REVOCAR_VALIDAR visualiza la bandeja', () => {
      vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
        id: '44444444-4444-4444-8444-444444444446',
        username: 'validador.ambos',
        correo: 'val.ambos@example.test',
        roles: ['PERSONAL_VALIDADOR'],
        authorities: ['DEPOSITO_VALIDAR', 'ASOCIACION_REVOCAR_VALIDAR', 'EXPEDIENTE_CONSULTAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })

      render(
        <MemoryRouter>
          <AuthProvider>
            <JudicialAreaPage />
          </AuthProvider>
        </MemoryRouter>
      )

      expect(screen.getByRole('tab', { name: /Bandeja Cuatro Ojos/i })).toBeInTheDocument()
    })

    it('usuario sin DEPOSITO_VALIDAR ni ASOCIACION_REVOCAR_VALIDAR no visualiza la bandeja ni puede ejecutar validación', () => {
      vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
        id: '11111111-1111-4111-8111-111111111111',
        username: 'jperez.sin.val',
        correo: 'jperez@example.test',
        roles: ['PERSONAL_JUDICIAL'],
        authorities: ['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR', 'ASOCIACION_CONSULTAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })
      const listSpy = vi.spyOn(judicialService, 'listarSolicitudesPendientes')

      render(
        <MemoryRouter>
          <AuthProvider>
            <JudicialAreaPage />
          </AuthProvider>
        </MemoryRouter>
      )

      expect(screen.queryByRole('tab', { name: /Bandeja Cuatro Ojos/i })).not.toBeInTheDocument()
      expect(screen.queryByRole('button', { name: /Aprobar/i })).not.toBeInTheDocument()
      expect(listSpy).not.toHaveBeenCalled()
    })
  })

  describe('H-04: Valores predeterminados institucionales del formulario de nuevo expediente', () => {
    it('TASK-UX-03 (G): deriva año, sede, órgano, especialidad y juzgado del número enmascarado y valida antes de enviar', async () => {
      vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
        id: '11111111-1111-4111-8111-111111111111',
        username: 'jperez',
        correo: 'jperez@example.test',
        roles: ['PERSONAL_JUDICIAL'],
        authorities: ['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })
      const crearSpy = vi.spyOn(judicialService, 'crearExpediente').mockResolvedValue({
        idExpediente: 99,
        numeroExpediente: '00125-2026-0-0501-JR-LA-02',
        anio: 2026,
        codigoDistritoJudicial: '0501',
        tipoOrgano: 'JR',
        especialidad: 'LA',
        numeroJuzgado: '02',
        estado: 'EN_TRAMITE',
        materia: 'Laboral',
      })

      render(
        <MemoryRouter>
          <AuthProvider>
            <JudicialAreaPage />
          </AuthProvider>
        </MemoryRouter>
      )

      fireEvent.click(screen.getByRole('tab', { name: /Registrar Nuevo Expediente/i }))

      const numeroInput = screen.getByLabelText(/Número de Expediente Único/i) as HTMLInputElement
      const distritoInput = screen.getByLabelText(/Código Distrito Judicial/i) as HTMLInputElement
      const organoInput = screen.getByLabelText(/Tipo Órgano/i) as HTMLInputElement
      const espInput = screen.getByLabelText(/Especialidad/i) as HTMLInputElement
      const juzgadoInput = screen.getByLabelText(/N° Juzgado/i) as HTMLInputElement
      const materiaInput = screen.getByLabelText(/Materia Procesal/i) as HTMLInputElement

      const anioInput = screen.getByLabelText(/Año Judicial/i) as HTMLInputElement
      const boton = screen.getByRole('button', { name: /Registrar en Sistema Judicial/i })

      // TASK-UX-03 (G): los atributos se derivan del número y son de solo lectura; sin número no hay valores
      // inventados ni envío posible.
      for (const campo of [anioInput, distritoInput, organoInput, espInput, juzgadoInput]) {
        expect(campo).toHaveAttribute('readonly')
        expect(campo.value).toBe('')
      }
      expect(numeroInput).toBeRequired()
      expect(boton).toBeDisabled()

      // Número parcial: sigue deshabilitado.
      fireEvent.change(numeroInput, { target: { value: '00125-2026' } })
      expect(boton).toBeDisabled()

      // TASK-UX-03C (D6): número pegado con espacios como separadores y en minúsculas: se normaliza y se derivan
      // los atributos. (Sin separadores sería ambiguo con el formato flexible del backend.)
      fireEvent.change(numeroInput, { target: { value: '00125 2026 0 0501 jr la 02' } })
      expect(numeroInput.value).toBe('00125-2026-0-0501-JR-LA-02')
      expect(anioInput.value).toBe('2026')
      expect(distritoInput.value).toBe('0501')
      expect(organoInput.value).toBe('JR')
      expect(espInput.value).toBe('LA')
      expect(juzgadoInput.value).toBe('02')

      // Materia con símbolos no permitidos: error reactivo y botón deshabilitado.
      fireEvent.change(materiaInput, { target: { value: 'Laboral <script>' } })
      expect(await screen.findByText(/La materia procesal contiene caracteres no permitidos/)).toBeInTheDocument()
      expect(boton).toBeDisabled()
      fireEvent.change(materiaInput, { target: { value: 'Laboral' } })
      expect(screen.queryByText(/La materia procesal contiene caracteres no permitidos/)).not.toBeInTheDocument()
      expect(boton).toBeEnabled()

      fireEvent.click(boton)

      await waitFor(() => {
        expect(crearSpy).toHaveBeenCalledWith(
          expect.objectContaining({
            numeroExpediente: '00125-2026-0-0501-JR-LA-02',
            anio: 2026,
            codigoDistritoJudicial: '0501',
            tipoOrgano: 'JR',
            especialidad: 'LA',
            numeroJuzgado: '02',
            materia: 'Laboral',
          })
        )
      })
      // Tras registrar, el formulario se limpia sin valores por defecto inventados.
      expect(await screen.findByText(/Expediente 00125-2026-0-0501-JR-LA-02 registrado correctamente/)).toBeInTheDocument()
      expect(numeroInput.value).toBe('')
      expect(distritoInput.value).toBe('')
    })
  })

  describe('TASK-100B: errores institucionales en consultas y registro', () => {
    /** Términos técnicos que nunca deben aparecer en los mensajes visibles. */
    const PATRON_TECNICO =
      /HTTP|\b[1-5]\d{2}\b|Forbidden|Unauthorized|Internal Server Error|Failed to fetch|-service|Exception|[A-Z]{3,}_[A-Z_]{2,}|numeroExpediente|numeroDeposito|uk_|must not/

    /** Error con el mismo formato que construye api.client.ts, con texto técnico en message y ProblemDetails. */
    const errorTecnico = (status: number) =>
      new ApiError(status, `HTTP error ${status} Forbidden — judicial-service DEPOSITO_REGISTRAR uk_expediente_numero`, {
        status,
        title: 'Forbidden',
        detail: 'DataIntegrityViolationException en judicial-service: EXPEDIENTE_CONSULTAR requerido',
        invalidParams: [{ name: 'numeroExpediente', reason: 'must not be blank' }],
      })

    const usuario = (authorities: string[]) =>
      vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
        id: '55555555-5555-4555-8555-555555555555',
        username: 'operador.judicial',
        correo: 'op@example.test',
        roles: ['PERSONAL_JUDICIAL'],
        authorities,
        exp: Math.floor(Date.now() / 1000) + 900,
      })

    const renderPagina = (authorities: string[]) => {
      usuario(authorities)
      return render(
        <MemoryRouter>
          <AuthProvider>
            <JudicialAreaPage />
          </AuthProvider>
        </MemoryRouter>
      )
    }

    const consultarExpediente = (valor: string) => {
      fireEvent.change(screen.getByRole('textbox', { name: /^Número de Expediente$/i }), { target: { value: valor } })
      fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))
    }

    const consultarDepositoPorNumero = (valor: string) => {
      fireEvent.change(screen.getByRole('textbox', { name: /Número de Depósito Judicial/i }), { target: { value: valor } })
      fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))
    }

    const registrarExpediente = () => {
      fireEvent.click(screen.getByRole('tab', { name: /Registrar Nuevo Expediente/i }))
      fireEvent.change(screen.getByLabelText(/Número de Expediente Único/i), {
        target: { value: '00125-2026-0-0501-JR-CI-01' },
      })
      fireEvent.click(screen.getByRole('button', { name: /Registrar en Sistema Judicial/i }))
    }

    const expectAlertaSegura = async (esperado: string | RegExp) => {
      const alerta = await screen.findByText(esperado)
      expect(alerta.closest('[role="alert"]')).not.toBeNull()
      expect(alerta.closest('[role="alert"]')).not.toHaveTextContent(PATRON_TECNICO)
      expect(document.body).not.toHaveTextContent(/judicial-service|reports-service|DEPOSITO_REGISTRAR|EXPEDIENTE_CONSULTAR/)
      return alerta
    }

    it.each([
      [401, MENSAJE_SESION_NO_VALIDADA],
      [403, /Su cuenta no tiene autorización para consultar expedientes\./],
      [404, /No se encontró un expediente con el número oficial indicado\./],
      [400, /El criterio de búsqueda no es válido\./],
      [409, /entra en conflicto con información ya registrada/],
      [422, /no cumple las reglas establecidas/],
      [500, /Inténtelo nuevamente más tarde/],
      [503, /no está disponible en este momento/],
    ] as const)('consulta de expediente: estado %i muestra un mensaje institucional sin detalles técnicos', async (status, esperado) => {
      vi.spyOn(judicialService, 'getExpedienteByNumero').mockRejectedValue(errorTecnico(status))
      renderPagina(['EXPEDIENTE_CONSULTAR'])

      consultarExpediente('00099-2026-0-0501-JR-CI-01')

      await expectAlertaSegura(esperado)
      expect(screen.queryByRole('heading', { name: '00099-2026-0-0501-JR-CI-01' })).not.toBeInTheDocument()
    })

    it('consulta de expediente: un fallo de conexión no muestra el texto del navegador', async () => {
      vi.spyOn(judicialService, 'getExpedienteByNumero').mockRejectedValue(new ApiError(0, 'Failed to fetch'))
      renderPagina(['EXPEDIENTE_CONSULTAR'])

      consultarExpediente('00099-2026-0-0501-JR-CI-01')

      await expectAlertaSegura(MENSAJE_SIN_CONEXION)
    })

    it('consulta de expediente: una cancelación (AbortError) no muestra alerta y libera el botón', async () => {
      vi.spyOn(judicialService, 'getExpedienteByNumero').mockRejectedValue(
        new DOMException('The operation was aborted.', 'AbortError')
      )
      renderPagina(['EXPEDIENTE_CONSULTAR'])

      consultarExpediente('00099-2026-0-0501-JR-CI-01')

      await waitFor(() => expect(screen.getByRole('button', { name: /Consultar en Despacho/i })).toBeEnabled())
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    })

    it('consulta de expediente: el flujo exitoso sigue mostrando el resultado', async () => {
      const spy = vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue({
        idExpediente: 44,
        numeroExpediente: '00044-2026-0-0501-JR-CI-01',
        anio: 2026,
        codigoDistritoJudicial: '0501',
        tipoOrgano: 'JR',
        especialidad: 'CI',
        numeroJuzgado: '01',
        estado: 'EN_TRAMITE',
      })
      renderPagina(['EXPEDIENTE_CONSULTAR'])

      consultarExpediente('00044-2026-0-0501-JR-CI-01')

      expect(await screen.findByRole('heading', { name: '00044-2026-0-0501-JR-CI-01' })).toBeInTheDocument()
      expect(spy).toHaveBeenCalledWith('00044-2026-0-0501-JR-CI-01', expect.any(AbortSignal))
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    })

    it.each([
      [401, MENSAJE_SESION_NO_VALIDADA],
      [403, /Su cuenta no tiene autorización para consultar depósitos\./],
      [404, /No se encontró un depósito con el número oficial indicado\./],
      [500, /Inténtelo nuevamente más tarde/],
    ] as const)('consulta de depósito por número: estado %i muestra un mensaje institucional', async (status, esperado) => {
      vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(errorTecnico(status))
      renderPagina(['DEPOSITO_VALIDAR'])

      consultarDepositoPorNumero('DEP-2026-0099')

      await expectAlertaSegura(esperado)
    })

    it('consulta de depósito por código interno: 404 indica el criterio sin repetir el identificador', async () => {
      vi.spyOn(judicialService, 'getDeposito').mockRejectedValue(errorTecnico(404))
      renderPagina(['DEPOSITO_VALIDAR'])

      fireEvent.click(screen.getByRole('radio', { name: /Código Interno \(ID\)/i }))
      fireEvent.change(screen.getByRole('textbox', { name: /Código Interno de Depósito \(ID\)/i }), {
        target: { value: '777' },
      })
      fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))

      const alerta = await expectAlertaSegura(/No se encontró un depósito con el código interno indicado\./)
      expect(alerta).not.toHaveTextContent('777')
    })

    it('consulta de depósito: un error de red sin estado se presenta como fallo de conexión', async () => {
      vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(new TypeError('Failed to fetch'))
      renderPagina(['DEPOSITO_VALIDAR'])

      consultarDepositoPorNumero('DEP-2026-0099')

      await expectAlertaSegura(MENSAJE_SIN_CONEXION)
    })

    it('consulta de depósito: una cancelación (AbortError) no muestra alerta', async () => {
      const abort = new Error('aborted')
      abort.name = 'AbortError'
      vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(abort)
      renderPagina(['DEPOSITO_VALIDAR'])

      consultarDepositoPorNumero('DEP-2026-0099')

      await waitFor(() => expect(screen.getByRole('button', { name: /Consultar Depósito/i })).toBeEnabled())
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    })

    it.each([
      [401, MENSAJE_SESION_NO_VALIDADA],
      [403, /Su cuenta no tiene autorización para registrar expedientes\./],
      [400, /Los datos del expediente no son válidos\./],
      [409, /ya existe uno con ese número o entra en conflicto con información registrada/],
      [422, /Los datos del expediente no cumplen las reglas de registro\./],
      [500, /Inténtelo nuevamente más tarde/],
      [503, /no está disponible en este momento/],
    ] as const)('registro de expediente: estado %i muestra un mensaje institucional sin detalles técnicos', async (status, esperado) => {
      vi.spyOn(judicialService, 'crearExpediente').mockRejectedValue(errorTecnico(status))
      renderPagina(['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR'])

      registrarExpediente()

      await expectAlertaSegura(esperado)
      expect(screen.queryByText(/registrado exitosamente/i)).not.toBeInTheDocument()
    })

    it('registro de expediente: un fallo de conexión no muestra el texto del navegador', async () => {
      vi.spyOn(judicialService, 'crearExpediente').mockRejectedValue(new ApiError(0, 'Failed to fetch'))
      renderPagina(['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR'])

      registrarExpediente()

      await expectAlertaSegura(MENSAJE_SIN_CONEXION)
    })

    it('registro de expediente: el flujo exitoso sigue confirmando el registro', async () => {
      vi.spyOn(judicialService, 'crearExpediente').mockResolvedValue({
        idExpediente: 99,
        numeroExpediente: '00125-2026-0-0501-JR-CI-01',
        anio: 2026,
        codigoDistritoJudicial: '0501',
        tipoOrgano: 'JR',
        especialidad: 'CI',
        numeroJuzgado: '01',
        estado: 'EN_TRAMITE',
      })
      renderPagina(['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR'])

      registrarExpediente()

      expect(await screen.findByText(/Expediente 00125-2026-0-0501-JR-CI-01 registrado correctamente/i)).toBeInTheDocument()
      expect(document.body).not.toHaveTextContent(/reports-service|outbox|UUID/)
    })
  })
})

describe('TASK-77F (P0-1): alta directa de depósitos retirada en JudicialAreaPage', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  const renderJudicial = (authorities: string[]) => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '11111111-1111-4111-8111-111111111111',
      username: 'jperez',
      correo: 'jperez@example.test',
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

  it('no muestra la pestaña ni el formulario de registro directo; el alta se ofrece solo como solicitud', async () => {
    const apiPostSpy = vi.spyOn(apiClient, 'post')
    renderJudicial(['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR', 'ASOCIACION_CONSULTAR'])

    expect(screen.queryByRole('tab', { name: /^Registrar Depósito$/i })).not.toBeInTheDocument()
    expect(document.getElementById('tab-nuevo-deposito')).toBeNull()
    expect(document.getElementById('panel-nuevo-deposito')).toBeNull()

    // Recorre todas las pestañas visibles: ninguna ofrece el formulario de registro directo
    for (const tab of screen.getAllByRole('tab')) {
      fireEvent.click(tab)
      expect(screen.queryByRole('button', { name: /Registrar Depósito Judicial/i })).not.toBeInTheDocument()
    }

    // El alta oficial sigue disponible mediante la solicitud ALTA_DEPOSITO (cuatro ojos)
    fireEvent.click(screen.getByRole('tab', { name: /Solicitar Alta Depósito/i }))
    expect(await screen.findByRole('button', { name: /Enviar Solicitud de Alta/i })).toBeInTheDocument()
    expect(document.getElementById('panel-alta-deposito')).not.toBeNull()

    expect(apiPostSpy).not.toHaveBeenCalledWith('/depositos', expect.anything())
  })

  it('el servicio judicial ya no expone crearDeposito', () => {
    expect('crearDeposito' in judicialService).toBe(false)
    expect(typeof judicialService.crearSolicitudCambio).toBe('function')
  })
})
