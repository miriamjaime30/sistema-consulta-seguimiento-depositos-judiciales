import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, waitFor, fireEvent } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'
import { ResumenCard } from '../components/judicial/ResumenCard'
import { TimelineView } from '../components/judicial/TimelineView'
import { ExpedienteResumen, ExpedienteTimeline } from '../types/expediente.types'

/**
 * TASK-93 (U6): consulta de expedientes con lenguaje comprensible.
 * Comprueba lo que ve el usuario: sin códigos HTTP, permisos, roles, servicios ni mensajes crudos del
 * servidor; sin confirmar la existencia de expedientes ante denegaciones; y con la protección intacta.
 */

const TERMINOS_TECNICOS =
  /HTTP|Forbidden|Unauthorized|Bad Request|REPORTE_CONSULTAR|EXPEDIENTE_CONSULTAR|ADMINISTRADOR|reports-service|judicial-service|beneficiario_expediente|api\/v1|JWT|API Gateway|causal|proyección|EN_TRAMITE|EN_EJECUCION|PROCESADO|DESCONOCIDO/

const jsonResponse = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

const problema = (status: number, detail: string) =>
  new Response(
    JSON.stringify({ type: 'https://pj.ayacucho.gob.pe/errors/x', title: 'Error interno', status, detail }),
    { status, headers: { 'Content-Type': 'application/problem+json' } }
  )

const RESUMEN: ExpedienteResumen = {
  expedienteId: 120501,
  numeroExpediente: '00123-2024-0-0501-JR-CI-01',
  distritoJudicial: 'Ayacucho',
  tipoOrgano: 'JUZGADO ESPECIALIZADO',
  especialidad: 'CIVIL',
  numeroJuzgado: '01',
  estadoActual: 'EN_TRAMITE',
  materia: 'INDEMNIZACION',
  fechaRegistro: '2026-11-20T10:00:00Z',
  fechaUltimaActualizacion: '2026-11-21T10:00:00Z',
  ultimaVersion: 2,
  totalVersiones: 2,
  primeraVersion: 1,
  esHistorialCompleto: true,
  tieneAnomalias: false,
}

const version = (n: number, estado: string) => ({
  version: n,
  numeroExpediente: RESUMEN.numeroExpediente,
  distritoJudicial: 'Ayacucho',
  tipoOrgano: 'JUZGADO ESPECIALIZADO',
  especialidad: 'CIVIL',
  numeroJuzgado: '01',
  estado,
  materia: 'INDEMNIZACION',
  fechaRegistro: '2026-11-20T10:00:00Z',
  fechaActualizacion: '2026-11-2' + n + 'T10:00:00Z',
  causalStatus: 'PROCESADO',
})

const TIMELINE: ExpedienteTimeline = {
  expedienteId: 120501,
  numeroExpediente: RESUMEN.numeroExpediente,
  totalVersionesRegistradas: 2,
  primeraVersionRegistrada: 1,
  ultimaVersionRegistrada: 2,
  historialCompleto: true,
  versionesFaltantes: [],
  versionesFaltantesTruncadas: false,
  totalVersionesFaltantes: 0,
  versiones: [version(1, 'EN_TRAMITE'), version(2, 'EN_EJECUCION')],
}

const mockUsuario = (roles: string[], authorities: string[], username = 'consulta.ux') =>
  vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
    id: '88888888-8888-4888-8888-888888888888',
    username,
    correo: `${username}@example.invalid`,
    roles,
    authorities,
    exp: Math.floor(Date.now() / 1000) + 900,
  })

const mockPersonalConsulta = (conBusquedaPorNumero = false) =>
  mockUsuario(
    ['PERSONAL_JUDICIAL'],
    conBusquedaPorNumero ? ['REPORTE_CONSULTAR', 'EXPEDIENTE_CONSULTAR'] : ['REPORTE_CONSULTAR']
  )

const renderConsulta = (ruta = '/seguimiento') =>
  render(
    <MemoryRouter initialEntries={[ruta]}>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </MemoryRouter>
  )

const buscar = (valor: string) => {
  fireEvent.change(screen.getByRole('searchbox'), { target: { value: valor } })
  fireEvent.click(screen.getByRole('button', { name: /Consultar/i }))
}

const textoVisible = () => document.body.textContent ?? ''

describe('TASK-93 U6: consulta de expedientes', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  it('1. con sesión válida y autorización muestra datos e historial con etiquetas comprensibles', async () => {
    mockPersonalConsulta()
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.endsWith('/reports/expedientes/120501/resumen')) return jsonResponse(200, RESUMEN)
      if (url.endsWith('/reports/expedientes/120501/timeline')) return jsonResponse(200, TIMELINE)
      return jsonResponse(404, {})
    })
    globalThis.fetch = fetchMock as typeof fetch

    renderConsulta()
    expect(screen.getByRole('heading', { level: 1, name: 'Consultar expedientes' })).toBeInTheDocument()
    expect(screen.getByText('Aún no ha consultado un expediente')).toBeInTheDocument()

    buscar('120501')

    await waitFor(() => {
      expect(screen.getByText('Datos del expediente')).toBeInTheDocument()
    })
    expect(screen.getByText('Historial del expediente')).toBeInTheDocument()
    expect(screen.getByText('00123-2024-0-0501-JR-CI-01')).toBeInTheDocument()
    expect(screen.getAllByText('En trámite').length).toBeGreaterThanOrEqual(1)
    expect(screen.getByText('En ejecución')).toBeInTheDocument()
    expect(screen.getByText('Actualización N.º 2')).toBeInTheDocument()
    // El indicador del historial no afirma integridad ni certificación.
    expect(screen.getByText('No se detectan actualizaciones faltantes en el historial registrado')).toBeInTheDocument()
    expect(screen.queryByText(/íntegro|certificad|Gaps/i)).not.toBeInTheDocument()
    expect(screen.queryByText('Aún no ha consultado un expediente')).not.toBeInTheDocument()
    expect(textoVisible()).not.toMatch(TERMINOS_TECNICOS)
    // Contratos sin cambios: mismos endpoints.
    const urls = fetchMock.mock.calls.map(([u]) => String(u))
    expect(urls).toContain('/api/v1/reports/expedientes/120501/resumen')
    expect(urls).toContain('/api/v1/reports/expedientes/120501/timeline')
  })

  it('2. sin sesión: explica que debe iniciar sesión, mantiene «Iniciar sesión» y no consulta nada', () => {
    const fetchSpy = vi.fn()
    globalThis.fetch = fetchSpy as typeof fetch

    renderConsulta('/seguimiento?expedienteId=120501')

    expect(screen.getByRole('heading', { level: 1, name: 'Consultar expedientes' })).toBeInTheDocument()
    expect(screen.getByText('Debe iniciar sesión para consultar')).toBeInTheDocument()
    expect(screen.getByText(/No es posible consultar expedientes de forma pública ni sin iniciar sesión/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Iniciar sesión' })).toHaveAttribute('href', '/login')
    expect(screen.queryByRole('search')).not.toBeInTheDocument()
    expect(screen.queryByRole('searchbox')).not.toBeInTheDocument()
    expect(fetchSpy).not.toHaveBeenCalled()
    expect(textoVisible()).not.toMatch(TERMINOS_TECNICOS)
  })

  it('3. cuenta sin autorización (beneficiario): acceso no autorizado sin datos de cuenta y con salida a su portal', () => {
    mockUsuario(['BENEFICIARIO'], ['BENEFICIARIO_EXPEDIENTE_CONSULTAR'], 'benef.consulta')
    const fetchSpy = vi.fn()
    globalThis.fetch = fetchSpy as typeof fetch

    renderConsulta('/seguimiento?expedienteId=120501')

    expect(screen.getByRole('alert')).toHaveTextContent('Acceso no autorizado')
    expect(screen.getByRole('alert')).toHaveTextContent('Su cuenta no tiene autorización para consultar esta información.')
    expect(screen.getByRole('link', { name: 'Ir a Mis Expedientes' })).toHaveAttribute('href', '/portal/expedientes')
    expect(screen.queryByRole('searchbox')).not.toBeInTheDocument()
    expect(screen.getByRole('alert')).not.toHaveTextContent(/benef\.consulta|BENEFICIARIO/)
    expect(fetchSpy).not.toHaveBeenCalled()
    expect(textoVisible()).not.toMatch(TERMINOS_TECNICOS)
  })

  it('3b. cuenta sin autorización que no es beneficiaria: no se le ofrece el portal', () => {
    mockUsuario(['ADMINISTRADOR'], ['USUARIO_CREAR'], 'admin.consulta')
    globalThis.fetch = vi.fn() as typeof fetch

    renderConsulta()

    expect(screen.getByRole('alert')).toHaveTextContent('Su cuenta no tiene autorización para consultar esta información.')
    expect(screen.queryByRole('link', { name: 'Ir a Mis Expedientes' })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Volver al inicio' })).toHaveAttribute('href', '/')
    expect(textoVisible()).not.toMatch(TERMINOS_TECNICOS)
  })

  it.each([
    [403, 'Su cuenta no tiene autorización para consultar esta información.'],
    [404, 'No se encontró la información solicitada.'],
    [400, 'El número o código ingresado no es válido. Revíselo e inténtelo nuevamente.'],
    [409, 'No fue posible completar la consulta. Inténtelo nuevamente.'],
    [500, 'No fue posible completar la consulta. Inténtelo nuevamente.'],
    [503, 'No fue posible completar la consulta. Inténtelo nuevamente.'],
  ])('4-6. un error %i muestra «%s» sin detalle del servidor ni datos del expediente', async (status, mensaje) => {
    mockPersonalConsulta()
    globalThis.fetch = vi.fn(async () =>
      problema(status, 'HistorialNoDisponibleException en reports-service para expediente 120501')
    ) as typeof fetch

    renderConsulta()
    buscar('120501')

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(mensaje)
    })
    const alerta = screen.getByRole('alert')
    expect(alerta).not.toHaveTextContent(/HistorialNoDisponibleException|reports-service|HTTP/)
    expect(alerta).not.toHaveTextContent(String(status))
    // No se confirma ni se describe el expediente buscado.
    expect(alerta).not.toHaveTextContent('120501')
    expect(screen.queryByText('Datos del expediente')).not.toBeInTheDocument()
    expect(screen.queryByText('Historial del expediente')).not.toBeInTheDocument()
    expect(textoVisible()).not.toMatch(TERMINOS_TECNICOS)
  })

  it('4. expediente inexistente buscado por número: no repite el número ni el servicio', async () => {
    mockPersonalConsulta(true)
    globalThis.fetch = vi.fn(async () => problema(404, 'Expediente no encontrado en judicial-service')) as typeof fetch

    renderConsulta()
    buscar('00999-2026-0-0501-JR-CI-09')

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('No se encontró la información solicitada.')
    })
    expect(screen.getByRole('alert')).not.toHaveTextContent(/00999-2026|judicial-service/)
  })

  it('5. error de conexión: mensaje de conexión sin detalles técnicos', async () => {
    mockPersonalConsulta()
    globalThis.fetch = vi.fn().mockRejectedValue(new TypeError('Failed to fetch')) as typeof fetch

    renderConsulta()
    buscar('120501')

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('No se pudo conectar con el sistema. Inténtelo nuevamente.')
    })
    expect(screen.getByRole('alert')).not.toHaveTextContent(/Failed to fetch|TypeError|Gateway/)
  })

  it('401 del recurso: no afirma que la sesión expiró ni muestra datos', async () => {
    mockPersonalConsulta()
    globalThis.fetch = vi.fn(async () => problema(401, 'Token de autenticación ausente, expirado o no válido.')) as typeof fetch

    renderConsulta()
    buscar('120501')

    // La sesión deja de considerarse válida: se presenta la vista protegida, sin datos ni buscador.
    await waitFor(() => {
      expect(screen.getByText('Debe iniciar sesión para consultar')).toBeInTheDocument()
    })
    expect(screen.queryByRole('searchbox')).not.toBeInTheDocument()
    expect(screen.queryByText('Datos del expediente')).not.toBeInTheDocument()
    expect(textoVisible()).not.toMatch(/ha expirado|Sesión expirada|Token de autenticación/i)
    expect(textoVisible()).not.toMatch(TERMINOS_TECNICOS)
  })

  it('10. controles: validaciones del buscador sin consultar al servidor y carga desde el enlace', async () => {
    mockPersonalConsulta()
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.endsWith('/resumen')) return jsonResponse(200, RESUMEN)
      if (url.endsWith('/timeline')) return jsonResponse(200, TIMELINE)
      return jsonResponse(404, {})
    })
    globalThis.fetch = fetchMock as typeof fetch

    renderConsulta()
    expect(screen.getByLabelText('Código interno del expediente')).toBeInTheDocument()
    expect(screen.getByText(/Su cuenta no permite buscar por número de expediente/)).toBeInTheDocument()

    buscar('   ')
    expect(screen.getByRole('alert')).toHaveTextContent('Ingrese el código interno del expediente.')
    buscar('0')
    expect(screen.getByRole('alert')).toHaveTextContent('El código interno debe ser un número entero mayor que cero.')
    buscar('abc')
    expect(screen.getByRole('alert')).toHaveTextContent('Ingrese un código interno válido (por ejemplo, 120501).')
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('10. un enlace con código interno carga la consulta automáticamente', async () => {
    mockPersonalConsulta(true)
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.endsWith('/resumen')) return jsonResponse(200, RESUMEN)
      if (url.endsWith('/timeline')) return jsonResponse(200, TIMELINE)
      return jsonResponse(404, {})
    }) as typeof fetch

    renderConsulta('/seguimiento?expedienteId=120501')

    expect(screen.getByLabelText('Número de expediente o código interno')).toBeInTheDocument()
    await waitFor(() => {
      expect(screen.getByText('Código interno: 120501')).toBeInTheDocument()
    })
  })

  it('12. distingue la carga de los resultados: anuncia la consulta en curso', async () => {
    mockPersonalConsulta()
    let liberar!: () => void
    const espera = new Promise<void>((r) => {
      liberar = r
    })
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      await espera
      return String(input).endsWith('/resumen') ? jsonResponse(200, RESUMEN) : jsonResponse(200, TIMELINE)
    }) as typeof fetch

    renderConsulta()
    buscar('120501')

    expect(await screen.findByRole('status')).toHaveTextContent('Consultando expediente...')
    expect(screen.queryByText('Aún no ha consultado un expediente')).not.toBeInTheDocument()
    liberar()
    await waitFor(() => {
      expect(screen.getByText('Datos del expediente')).toBeInTheDocument()
    })
    expect(screen.queryByText('Consultando expediente...')).not.toBeInTheDocument()
  })
})

describe('TASK-93 U6: presentación de datos del expediente', () => {
  it('7. estados conocidos y desconocidos: etiquetas legibles y salida segura sin interpretar', () => {
    render(<ResumenCard resumen={{ ...RESUMEN, estadoActual: 'ESTADO_NUEVO_X' }} />)
    expect(screen.getByText('Estado Nuevo X')).toBeInTheDocument()
    expect(screen.queryByText('ESTADO_NUEVO_X')).not.toBeInTheDocument()
  })

  it('8. datos opcionales ausentes: «No registrado» sin inventar valores', () => {
    const vacio = {
      ...RESUMEN,
      numeroExpediente: '',
      distritoJudicial: '',
      tipoOrgano: '  ',
      especialidad: undefined,
      numeroJuzgado: null,
      estadoActual: '',
      materia: '',
      fechaRegistro: '',
      fechaUltimaActualizacion: 'no-es-fecha',
      esHistorialCompleto: false,
    } as unknown as ExpedienteResumen

    render(<ResumenCard resumen={vacio} />)

    expect(screen.getByText('Número de expediente no registrado')).toBeInTheDocument()
    expect(screen.getByText('Estado no registrado')).toBeInTheDocument()
    expect(screen.getAllByText('No registrado').length).toBe(5)
    expect(screen.getAllByText('No registrada').length).toBe(2)
    expect(screen.queryByText(/DESCONOCIDO|no-es-fecha|Ayacucho|Civil|Sede Central/i)).not.toBeInTheDocument()
    expect(screen.getByText('Faltan actualizaciones en el historial registrado')).toBeInTheDocument()
    expect(screen.queryByText(/íntegro|certificad|completo/i)).not.toBeInTheDocument()
  })

  it('8. historial con datos ausentes y sin actualizaciones: textos neutrales', () => {
    const conVacios: ExpedienteTimeline = {
      ...TIMELINE,
      totalVersionesRegistradas: 1,
      versiones: [{ ...version(1, ''), tipoOrgano: '', materia: '', fechaActualizacion: '', fechaRegistro: '' }],
    }
    const { unmount } = render(<TimelineView timeline={conVacios} />)
    expect(screen.getByText('1 actualización registrada')).toBeInTheDocument()
    expect(screen.getByText('Estado no registrado')).toBeInTheDocument()
    expect(screen.getAllByText('No registrado').length).toBe(2)
    expect(screen.getByText('Fecha no registrada')).toBeInTheDocument()
    expect(screen.queryByText(/ACTUALIZACIÓN|PROCESADO|undefined/)).not.toBeInTheDocument()
    unmount()

    render(<TimelineView timeline={{ ...TIMELINE, totalVersionesRegistradas: 0, versiones: [] }} />)
    expect(screen.getByText('No hay actualizaciones registradas para este expediente.')).toBeInTheDocument()
  })

  it('9. historial incompleto truncado: informa el total faltante sin términos técnicos', () => {
    render(
      <TimelineView
        timeline={{
          ...TIMELINE,
          historialCompleto: false,
          versionesFaltantes: [3, 4, 5],
          versionesFaltantesTruncadas: true,
          totalVersionesFaltantes: 120,
        }}
      />
    )
    expect(screen.getByRole('alert')).toHaveTextContent('faltan 120 actualizaciones del expediente en el historial registrado.')
    expect(textoVisible()).not.toMatch(TERMINOS_TECNICOS)
  })
})
