import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'

const jsonResponse = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })

describe('Unit 3: Portal Home, Mis Expedientes y Detalle de Expediente', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  it('BeneficiaryHomePage carga resumen según permisos y no llama a /mis-depositos si falta BENEFICIARIO_DEPOSITO_CONSULTAR', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.solo.exp',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const fetchMock = vi.fn().mockResolvedValueOnce(
      jsonResponse(200, {
        content: [
          {
            idExpediente: 10,
            numeroExpediente: '00222-2026-0-0501-JR-FC-01',
            anio: 2026,
            estado: 'EN_TRAMITE',
            materia: 'ALIMENTOS',
          },
        ],
        page: 0,
        size: 5,
        totalElements: 1,
        totalPages: 1,
        first: true,
        last: true,
      })
    )
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText(/Bienvenido, benef\.solo\.exp/i)).toBeInTheDocument()
      expect(screen.getByText('Ver mis expedientes')).toBeInTheDocument()
    })

    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(String(fetchMock.mock.calls[0][0])).toContain('/api/v1/mis-expedientes')
    expect(screen.queryByText('Ver mis depósitos')).not.toBeInTheDocument()
  })

  it('MisExpedientesPage soporta paginación, ordenamiento y limpia datos ante HTTP 403', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.paginacion',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        jsonResponse(200, {
          content: [
            {
              idExpediente: 101,
              numeroExpediente: '00101-2026-0-0501-JR-FC-01',
              anio: 2026,
              estado: 'EN_TRAMITE',
              materia: 'ALIMENTOS',
              relacionExpediente: 'ACTIVO',
              fechaAsociacion: '2026-10-01T10:00:00Z',
            },
          ],
          page: 0,
          size: 20,
          totalElements: 25,
          totalPages: 2,
          first: true,
          last: false,
        })
      )
      .mockResolvedValueOnce(
        jsonResponse(200, {
          content: [
            {
              idExpediente: 102,
              numeroExpediente: '00102-2026-0-0501-JR-FC-02',
              anio: 2026,
              estado: 'CONCLUIDO',
              materia: 'FAMILIA',
              relacionExpediente: 'ACTIVO',
              fechaAsociacion: '2026-10-02T10:00:00Z',
            },
          ],
          page: 1,
          size: 20,
          totalElements: 25,
          totalPages: 2,
          first: false,
          last: true,
        })
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({ status: 403, title: 'Acceso denegado', detail: 'Permiso revocado' }),
          { status: 403, headers: { 'Content-Type': 'application/problem+json' } }
        )
      )

    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/expedientes']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('00101-2026-0-0501-JR-FC-01')).toBeInTheDocument()
    })

    fireEvent.click(screen.getByRole('button', { name: /Página siguiente/i }))

    await waitFor(() => {
      expect(screen.getByText('00102-2026-0-0501-JR-FC-02')).toBeInTheDocument()
    })
    expect(String(fetchMock.mock.calls[1][0])).toContain('page=1')

    // Al ocurrir 403 en un cambio de orden, debe purgar los registros previos
    fireEvent.change(screen.getByLabelText(/Ordenar por:/i), { target: { value: 'anio,desc' } })

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/Acceso no autorizado/i)
      expect(screen.getByRole('alert')).toHaveTextContent(/Su cuenta no tiene autorización/i)
      expect(screen.getByRole('alert')).not.toHaveTextContent(/HTTP|403|Forbidden/i)
    })
    expect(screen.queryByText('00102-2026-0-0501-JR-FC-02')).not.toBeInTheDocument()
  })

  it('MiExpedienteDetailPage muestra ficha y depósitos asociados, y maneja HTTP 404 honestamente', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.detalle',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        jsonResponse(200, {
          idExpediente: 88,
          numeroExpediente: '00088-2026-0-0501-JR-FC-01',
          anio: 2026,
          codigoDistritoJudicial: 'AYACUCHO',
          tipoOrgano: 'JUZGADO_PAZ_LETRADO',
          especialidad: 'FAMILIA',
          numeroJuzgado: '1° JPL',
          estado: 'EN_TRAMITE',
          materia: 'ALIMENTOS',
          juez: 'JUEZ-TEST-A',
          secretario: 'SECRETARIO-TEST-A',
          relacionExpediente: 'ACTIVO',
          fechaInicio: '2026-09-01',
        })
      )
      .mockResolvedValueOnce(
        jsonResponse(200, {
          content: [
            {
              idDeposito: 901,
              idExpediente: 88,
              numeroExpediente: '00088-2026-0-0501-JR-FC-01',
              numeroDeposito: 'DEP-901',
              moneda: 'PEN',
              monto: 67.89,
              estadoDeposito: 'DISPONIBLE_COBRO',
              fechaEmision: '2026-11-15',
              verificado: true,
              fechaUltimaVerificacion: '2026-11-20T09:30:00Z',
            },
          ],
          page: 0,
          size: 10,
          totalElements: 1,
          totalPages: 1,
          first: true,
          last: true,
        })
      )

    globalThis.fetch = fetchMock as typeof fetch

    const { unmount } = render(
      <MemoryRouter initialEntries={['/portal/expedientes/88']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('JUEZ-TEST-A')).toBeInTheDocument()
      expect(screen.getByText('Depósito DEP-901')).toBeInTheDocument()
      expect(screen.getByText('Verificado')).toBeInTheDocument()
    })
    unmount()

    globalThis.fetch = vi.fn().mockResolvedValueOnce(
      new Response(JSON.stringify({ status: 404, detail: 'No encontrado' }), {
        status: 404,
        headers: { 'Content-Type': 'application/problem+json' },
      })
    ) as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/expedientes/999']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/No encontramos este expediente entre los que puede consultar/i)
      expect(screen.getByRole('alert')).not.toHaveTextContent(/asociación|HTTP|404/i)
    })
  })

  it('H-B1: ante HTTP 400 o fallo de red en MisExpedientesPage etiqueta datos previos explícitamente y no los confunde con respuesta actual', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.stale.exp',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        jsonResponse(200, {
          content: [
            {
              idExpediente: 101,
              numeroExpediente: '00101-PREVIO',
              anio: 2026,
              estado: 'EN_TRAMITE',
            },
          ],
          page: 0,
          size: 20,
          totalElements: 1,
          totalPages: 1,
          first: true,
          last: true,
        })
      )
      .mockRejectedValueOnce(new Error('Fallo de conexión temporal'))

    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/expedientes']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('00101-PREVIO')).toBeInTheDocument()
    })

    fireEvent.change(screen.getByLabelText(/Ordenar por:/i), { target: { value: 'anio,desc' } })

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('No se pudo conectar con el sistema. Inténtelo nuevamente.')
      expect(screen.getByRole('alert')).not.toHaveTextContent(/Fallo de conexión temporal|internet/i)
      expect(screen.getByRole('alert')).toHaveTextContent(/última consulta exitosa previa/i)
      expect(screen.getByText('Datos previos — No corresponden a la consulta actual')).toBeInTheDocument()
      expect(screen.getByText('00101-PREVIO')).toBeInTheDocument()
    })
  })
})
