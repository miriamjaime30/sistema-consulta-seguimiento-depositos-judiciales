import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, waitFor, fireEvent, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'
import { DepositoVerificacionCard } from '../components/portal/DepositoVerificacionCard'
import { DepositoHistorialTimeline } from '../components/portal/DepositoHistorialTimeline'
import { PortalErrorAlert } from '../components/portal/PortalErrorAlert'
import { MiDepositoDetalleResponse } from '../types/portalBeneficiario.types'

/**
 * TASK-92 (U5): lenguaje comprensible en el portal del beneficiario.
 * Verifica que no se expongan códigos de permisos, nombres de campos, identificadores internos,
 * códigos HTTP ni detalles del servidor, y que no se inventen datos ni verificaciones.
 */

const jsonResponse = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })

const problem = (status: number, detail: string) =>
  new Response(JSON.stringify({ status, detail, title: 'Internal', type: 'urn:problem:portal-service' }), {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  })

const pagina = (content: unknown[]) => ({
  content,
  page: 0,
  size: 10,
  totalElements: content.length,
  totalPages: 1,
  first: true,
  last: true,
})

// Términos técnicos que no deben verse en el portal.
const TERMINOS_TECNICOS =
  /BENEFICIARIO_[A-Z_]+|ROLE_|fechaUltimaVerificacion|idVersionVigente|Versión Vigente|portal-service|HTTP|token|asociación/i

const mockBeneficiario = (authorities: string[], extra: Partial<{ username: string; correo: string; roles: string[] }> = {}) =>
  vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
    id: '44444444-4444-4444-8444-444444444444',
    username: extra.username ?? 'benef.ux',
    correo: extra.correo ?? 'benef.ux@example.invalid',
    roles: extra.roles ?? ['BENEFICIARIO'],
    authorities,
    exp: Math.floor(Date.now() / 1000) + 900,
  })

const renderRuta = (ruta: string) =>
  render(
    <MemoryRouter initialEntries={[ruta]}>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </MemoryRouter>
  )

const AMBOS_PERMISOS = ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR']

describe('TASK-92 U5: portal del beneficiario con lenguaje comprensible', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  it('Inicio: explica la vinculación sin jerga, muestra «No disponible» sin permisos y el conteo como «X de Y»', async () => {
    mockBeneficiario(['BENEFICIARIO_DEPOSITO_CONSULTAR'])
    globalThis.fetch = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/mis-depositos')) {
        return Promise.resolve(
          jsonResponse(
            200,
            pagina([
              {
                idDeposito: 801,
                idExpediente: 90,
                numeroExpediente: '00090-2026-0-0501-JR-FC-01',
                numeroDeposito: 'DEP-801',
                moneda: 'PEN',
                monto: 100,
                estadoDeposito: 'DISPONIBLE_COBRO',
                verificado: true,
                fechaUltimaVerificacion: '2026-11-20T10:00:00Z',
              },
              {
                idDeposito: 802,
                idExpediente: 90,
                numeroExpediente: '00090-2026-0-0501-JR-FC-01',
                numeroDeposito: 'DEP-802',
                moneda: 'PEN',
                monto: 50,
                estadoDeposito: 'ESTADO_NUEVO_DESCONOCIDO',
                fechaUltimaVerificacion: null,
              },
            ])
          )
        )
      }
      return Promise.resolve(jsonResponse(404, {}))
    }) as typeof fetch

    renderRuta('/portal')

    await waitFor(() => {
      expect(screen.getByText('DEP-801', { exact: false })).toBeInTheDocument()
    })
    expect(
      screen.getByText(/Solo se muestran los expedientes en los que el juzgado lo registró como beneficiario/i)
    ).toBeInTheDocument()
    expect(screen.queryByText(/beneficiario-expediente/i)).not.toBeInTheDocument()
    // Sin permiso de expedientes: no se expone el permiso interno.
    expect(screen.getByText('No disponible')).toBeInTheDocument()
    expect(screen.queryByText(/Sin permiso/i)).not.toBeInTheDocument()
    expect(screen.getByText('Verificados entre sus depósitos más recientes')).toBeInTheDocument()
    expect(screen.getByText('1 de 2')).toBeInTheDocument()
    expect(screen.getByText('Calculado sobre todos sus depósitos publicados (2).')).toBeInTheDocument()
    expect(screen.queryByText(/Verificados en Muestra/i)).not.toBeInTheDocument()
    // Estado conocido y estado desconocido legibles, sin códigos con guion bajo.
    expect(screen.getAllByText('Disponible para cobro').length).toBeGreaterThanOrEqual(1)
    expect(screen.getByText('Estado Nuevo Desconocido')).toBeInTheDocument()
    expect(screen.queryByText(/ESTADO_NUEVO_DESCONOCIDO|DISPONIBLE_COBRO/)).not.toBeInTheDocument()
    expect(document.body.textContent ?? '').not.toMatch(TERMINOS_TECNICOS)
  })

  it('Perfil: muestra el rol como «Beneficiario», no lista permisos internos y no menciona el token', () => {
    mockBeneficiario(AMBOS_PERMISOS, { correo: '', roles: ['ROLE_BENEFICIARIO'] })
    globalThis.fetch = vi.fn() as typeof fetch

    renderRuta('/portal/perfil')

    expect(screen.getByRole('heading', { name: 'Datos de su cuenta' })).toBeInTheDocument()
    expect(screen.getByText('Beneficiario')).toBeInTheDocument()
    expect(screen.getByText('No registrado')).toBeInTheDocument()
    expect(screen.queryByText(/Permisos Habilitados|Cuenta Autenticada|No registrado en token/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/BENEFICIARIO_EXPEDIENTE_CONSULTAR|BENEFICIARIO_DEPOSITO_CONSULTAR|ROLE_/)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Cerrar sesión' })).toBeInTheDocument()
    expect(document.body.textContent ?? '').not.toMatch(TERMINOS_TECNICOS)
  })

  it('Perfil: un error del servidor al cambiar la contraseña no muestra el detalle interno', async () => {
    mockBeneficiario(AMBOS_PERMISOS)
    globalThis.fetch = vi
      .fn()
      .mockResolvedValueOnce(problem(500, 'NullPointerException en PasswordService')) as typeof fetch

    renderRuta('/portal/perfil')

    fireEvent.change(screen.getByLabelText(/Contraseña actual/i), { target: { value: 'ClaveActual#1' } })
    fireEvent.change(screen.getByLabelText(/^Nueva contraseña/i), { target: { value: 'ClaveNueva#2026' } })
    fireEvent.change(screen.getByLabelText(/Confirmar nueva contraseña/i), { target: { value: 'ClaveNueva#2026' } })
    fireEvent.click(screen.getByRole('button', { name: /Actualizar Contraseña/i }))

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('Se produjo un error en el sistema. Inténtelo nuevamente más tarde.')
    })
    expect(screen.getByRole('alert')).not.toHaveTextContent(/NullPointerException|PasswordService|500/)
  })

  it('Tarjeta de verificación sin verificación: no muestra nombres de campos ni versión y no afirma verificación presencial', () => {
    const deposito = {
      idDeposito: 1,
      idExpediente: 2,
      numeroExpediente: 'X',
      numeroDeposito: 'D',
      moneda: 'PEN',
      monto: 1,
      estadoDeposito: 'REGISTRADO',
      fechaUltimaVerificacion: null,
      idVersionVigente: 'b7f4c2aa-1111-4222-8333-444455556666',
      fechaPublicacionVersion: '2026-11-01T10:00:00Z',
      fechaUltimaAprobacion: '2026-11-02T10:00:00Z',
    } as unknown as MiDepositoDetalleResponse

    render(<DepositoVerificacionCard deposito={deposito} />)

    expect(screen.getByText('Sin verificación registrada')).toBeInTheDocument()
    expect(screen.getByText(/Este depósito aún no registra una verificación documental/i)).toBeInTheDocument()
    expect(screen.getByText(/no acreditan una verificación presencial/i)).toBeInTheDocument()
    expect(screen.getByText('No verificada')).toBeInTheDocument()
    expect(screen.getByText('Fecha de actualización de datos')).toBeInTheDocument()
    expect(screen.queryByText(/Versión Vigente|Publicación de Versión/i)).not.toBeInTheDocument()
    expect(document.body.textContent ?? '').not.toMatch(/fechaUltimaVerificacion|b7f4c2aa|#b7f4/)
    expect(document.querySelector('code')).toBeNull()
  })

  it('Tarjeta de verificación con verificación registrada: informa la fecha sin datos internos', () => {
    const deposito = {
      idDeposito: 1,
      idExpediente: 2,
      numeroExpediente: 'X',
      numeroDeposito: 'D',
      moneda: 'PEN',
      monto: 1,
      estadoDeposito: 'REGISTRADO',
      verificado: true,
      fechaUltimaVerificacion: '2026-11-20T10:00:00Z',
      idVersionVigente: 99,
    } as unknown as MiDepositoDetalleResponse

    render(<DepositoVerificacionCard deposito={deposito} />)

    expect(screen.getByText('Verificado')).toBeInTheDocument()
    expect(screen.getByText(/Este depósito registra su última verificación documental el/i)).toBeInTheDocument()
    expect(screen.queryByText(/La versión vigente/i)).not.toBeInTheDocument()
    expect(screen.queryByText('#99')).not.toBeInTheDocument()
  })

  it('Historial: estados conocidos y desconocidos legibles y mensaje sin jerga cuando no hay cambios', () => {
    const { unmount } = render(
      <DepositoHistorialTimeline
        historial={[
          { idHistorial: 1, estadoAnterior: null, estadoNuevo: 'REGISTRADO', fechaCambio: '2026-11-01T10:00:00Z' },
          { idHistorial: 2, estadoAnterior: 'REGISTRADO', estadoNuevo: 'OTRO_ESTADO_X', fechaCambio: '2026-11-02T10:00:00Z' },
        ] as never}
      />
    )
    expect(screen.getAllByText('Registrado').length).toBe(2)
    expect(screen.getByText('Otro Estado X')).toBeInTheDocument()
    expect(screen.queryByText(/OTRO_ESTADO_X/)).not.toBeInTheDocument()
    unmount()

    render(<DepositoHistorialTimeline historial={[]} />)
    expect(screen.getByText('Este depósito aún no registra cambios de estado.')).toBeInTheDocument()
    expect(screen.queryByText(/transiciones/i)).not.toBeInTheDocument()
  })

  it.each([
    [403, 'Acceso no autorizado', /no tiene autorización/i],
    [409, 'No se pudo completar la consulta', /entra en conflicto con información ya registrada/i],
    [500, 'No se pudo completar la consulta', /Se produjo un error en el sistema/i],
    [503, 'No se pudo completar la consulta', /no está disponible en este momento/i],
  ])('Mis depósitos: el error %i se muestra con un mensaje comprensible y sin detalle interno', async (status, titulo, mensaje) => {
    mockBeneficiario(['BENEFICIARIO_DEPOSITO_CONSULTAR'])
    globalThis.fetch = vi
      .fn()
      .mockImplementation(() =>
        Promise.resolve(problem(status, 'SQLException en tabla deposito_version: permiso BENEFICIARIO_DEPOSITO_CONSULTAR'))
      ) as typeof fetch

    renderRuta('/portal/depositos')

    const alerta = await screen.findByRole('alert')
    await waitFor(() => {
      expect(alerta).toHaveTextContent(titulo)
      expect(alerta).toHaveTextContent(mensaje)
    })
    expect(alerta).not.toHaveTextContent(/SQLException|deposito_version|BENEFICIARIO_|HTTP|portal-service/)
    expect(alerta).not.toHaveTextContent(String(status))
  })

  it('Mis depósitos: sin conexión muestra el mensaje de conexión, sin detalles técnicos', async () => {
    mockBeneficiario(['BENEFICIARIO_DEPOSITO_CONSULTAR'])
    globalThis.fetch = vi.fn().mockRejectedValue(new TypeError('Failed to fetch')) as typeof fetch

    renderRuta('/portal/depositos')

    const alerta = await screen.findByRole('alert')
    expect(alerta).not.toHaveTextContent(/Failed to fetch|TypeError|HTTP/)
    expect(alerta.textContent ?? '').toMatch(/No se pudo conectar con el sistema|No fue posible consultar sus depósitos judiciales/)
  })

  it('Mis expedientes: un 404 del listado no muestra el detalle del servidor', async () => {
    mockBeneficiario(['BENEFICIARIO_EXPEDIENTE_CONSULTAR'])
    globalThis.fetch = vi
      .fn()
      .mockImplementation(() => Promise.resolve(problem(404, 'No static resource api/v1/mis-expedientes en portal-service'))) as typeof fetch

    renderRuta('/portal/expedientes')

    const alerta = await screen.findByRole('alert')
    await waitFor(() => {
      expect(alerta).toHaveTextContent('No se encontró la información solicitada.')
    })
    expect(alerta).not.toHaveTextContent(/static resource|portal-service|api\/v1|404/)
  })

  it('PortalErrorAlert 401: título y mensaje neutros, sin código HTTP ni texto del servidor', () => {
    render(<PortalErrorAlert status={401} message="JWT expired at 2026-12-02T10:00:00Z" />)
    const alerta = screen.getByRole('alert')
    expect(alerta).toHaveTextContent('Inicio de sesión requerido')
    expect(alerta).toHaveTextContent('Debe iniciar sesión para continuar.')
    expect(alerta).not.toHaveTextContent(/JWT|401|HTTP/)
  })

  it('Detalle de depósito: el depósito de otro beneficiario (404) no se muestra y el mensaje usa «vinculación»', async () => {
    mockBeneficiario(AMBOS_PERMISOS)
    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/mis-depositos/9999')) {
        return Promise.resolve(problem(404, 'Deposito 9999 pertenece al beneficiario 55555555-5555'))
      }
      return Promise.resolve(jsonResponse(404, {}))
    })
    globalThis.fetch = fetchMock as typeof fetch

    renderRuta('/portal/depositos/9999')

    const alerta = await screen.findByRole('alert')
    await waitFor(() => {
      expect(alerta).toHaveTextContent(/No encontramos este depósito entre los que puede consultar/i)
    })
    expect(alerta).toHaveTextContent(/vinculación con el expediente no esté vigente/i)
    expect(alerta).not.toHaveTextContent(/55555555|beneficiario 5|asociación|404/i)
    // No se renderiza información del depósito ajeno ni acciones de descarga.
    expect(screen.queryByText('Información del Depósito Judicial')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Descargar PDF informativo/i })).not.toBeInTheDocument()
    // Las migas de pan no muestran el identificador numérico interno.
    const migas = screen.getByRole('navigation', { name: 'Ruta de navegación' })
    expect(within(migas).queryByText(/#9999/)).not.toBeInTheDocument()
    // Solo se consultó el recurso propio del portal; no se usaron endpoints de otros perfiles.
    expect(fetchMock.mock.calls.every((c) => String(c[0]).includes('/api/v1/mis-'))).toBe(true)
  })

  it('Detalle de expediente con enlace inválido: mensaje comprensible y sin consulta al servidor', async () => {
    mockBeneficiario(AMBOS_PERMISOS)
    const fetchMock = vi.fn()
    globalThis.fetch = fetchMock as typeof fetch

    renderRuta('/portal/expedientes/abc')

    const alerta = await screen.findByRole('alert')
    expect(alerta).toHaveTextContent('El enlace que utilizó no es válido. Vuelva al listado e inténtelo nuevamente.')
    expect(alerta).not.toHaveTextContent(/identificador|URL/i)
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('Detalle de expediente: usa «vinculación»/«vigencia de su acceso» y no inventa la relación si no llega', async () => {
    mockBeneficiario(['BENEFICIARIO_EXPEDIENTE_CONSULTAR'])
    globalThis.fetch = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.endsWith('/mis-expedientes/91')) {
        return Promise.resolve(
          jsonResponse(200, {
            idExpediente: 91,
            numeroExpediente: '00091-2026-0-0501-JR-FC-01',
            estado: 'EN_TRAMITE',
            fechaAsociacion: '2026-10-01T10:00:00Z',
          })
        )
      }
      return Promise.resolve(jsonResponse(404, {}))
    }) as typeof fetch

    renderRuta('/portal/expedientes/91')

    await waitFor(() => {
      expect(screen.getByText('Ficha del Expediente')).toBeInTheDocument()
    })
    expect(screen.getByText('Vigencia de su acceso')).toBeInTheDocument()
    expect(screen.getByText('Relación: No registrada')).toBeInTheDocument()
    expect(screen.queryByText(/Vínculo: Activo|Relación: Activo/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Vigencia de Asociación/i)).not.toBeInTheDocument()
    expect(document.body.textContent ?? '').not.toMatch(TERMINOS_TECNICOS)
  })

  it('Mis expedientes: subtítulo, orden y columna usan «vinculación»; datos previos con texto comprensible', async () => {
    mockBeneficiario(AMBOS_PERMISOS)
    let llamadas = 0
    globalThis.fetch = vi.fn().mockImplementation(() => {
      llamadas += 1
      if (llamadas === 1) {
        return Promise.resolve(
          jsonResponse(
            200,
            pagina([
              {
                idExpediente: 92,
                numeroExpediente: '00092-2026-0-0501-JR-FC-01',
                estado: 'EN_TRAMITE',
                relacionExpediente: 'DEMANDANTE',
                fechaInicio: '2026-09-01T10:00:00Z',
              },
            ])
          )
        )
      }
      return Promise.resolve(problem(500, 'Timeout consultando vista mis_expedientes'))
    }) as typeof fetch

    renderRuta('/portal/expedientes')

    await waitFor(() => {
      expect(screen.getByText('00092-2026-0-0501-JR-FC-01')).toBeInTheDocument()
    })
    expect(screen.getByText('Expedientes judiciales en los que usted es beneficiario.')).toBeInTheDocument()
    expect(screen.getByText('Ordenar expedientes')).toBeInTheDocument()
    expect(screen.getByRole('columnheader', { name: 'Vinculación' })).toBeInTheDocument()
    expect(screen.getByRole('option', { name: 'Vinculación más reciente' })).toBeInTheDocument()
    expect(screen.getByRole('option', { name: 'Vinculación más antigua' })).toBeInTheDocument()
    expect(screen.getByText('Demandante')).toBeInTheDocument()
    expect(document.body.textContent ?? '').not.toMatch(TERMINOS_TECNICOS)

    // Cambio de orden con fallo: se conservan los datos previos con un texto comprensible.
    fireEvent.change(document.getElementById('expedientes-sort') as HTMLSelectElement, { target: { value: 'numeroExpediente,asc' } })
    await waitFor(() => {
      expect(
        screen.getByText('Mostrando la última información disponible (1). No se pudo actualizar; inténtelo nuevamente.')
      ).toBeInTheDocument()
    })
    expect(screen.queryByText(/Timeout|mis_expedientes/)).not.toBeInTheDocument()
  })

  it('Mis depósitos: el expediente filtrado ausente del listado se muestra sin su identificador interno', async () => {
    mockBeneficiario(AMBOS_PERMISOS)
    globalThis.fetch = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/mis-expedientes')) {
        return Promise.resolve(jsonResponse(200, pagina([{ idExpediente: 77, numeroExpediente: '00077-2026-0-0501-JR-FC-01' }])))
      }
      return Promise.resolve(jsonResponse(200, pagina([])))
    }) as typeof fetch

    renderRuta('/portal/depositos?idExpediente=12345')

    await waitFor(() => {
      expect(screen.getByRole('option', { name: 'Expediente seleccionado' })).toBeInTheDocument()
    })
    expect(screen.queryByText(/#12345|12345/)).not.toBeInTheDocument()
    expect(
      screen.getByText('Depósitos judiciales de los expedientes en los que usted es beneficiario.')
    ).toBeInTheDocument()
  })

  it('Detalle de depósito: un error al descargar el PDF no muestra el detalle del servidor y conserva el aviso informativo', async () => {
    mockBeneficiario(AMBOS_PERMISOS)
    globalThis.fetch = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.endsWith('/mis-depositos/610')) {
        return Promise.resolve(
          jsonResponse(200, {
            idDeposito: 610,
            idExpediente: 77,
            numeroExpediente: '00077-2026-0-0501-JR-FC-01',
            numeroDeposito: 'DEP-610',
            moneda: 'PEN',
            monto: 10,
            estadoDeposito: 'REGISTRADO',
            fechaUltimaVerificacion: null,
          })
        )
      }
      if (url.endsWith('/mis-depositos/610/historial')) {
        return Promise.resolve(jsonResponse(200, []))
      }
      if (url.includes('reporte-pdf')) {
        return Promise.resolve(problem(403, 'Falta authority REPORTE_PROPIO_CONSULTAR en reports-service'))
      }
      return Promise.resolve(jsonResponse(404, {}))
    }) as typeof fetch

    renderRuta('/portal/depositos/610')

    const boton = await screen.findByRole('button', { name: /Descargar PDF informativo/i })
    fireEvent.click(boton)

    await waitFor(() => {
      expect(screen.getByText(/Su cuenta no tiene autorización para descargar este reporte/i)).toBeInTheDocument()
    })
    expect(screen.queryByText(/REPORTE_PROPIO_CONSULTAR|reports-service|authority/)).not.toBeInTheDocument()
  })
})
