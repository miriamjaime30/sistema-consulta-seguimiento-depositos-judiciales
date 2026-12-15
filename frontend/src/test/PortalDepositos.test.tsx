import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'

const jsonResponse = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })

describe('Unit 4: Mis Depósitos, Verificación Honesta e Historial Cronológico', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  it('MisDepositosPage filtra por estado/expediente y nunca marca verificado si fechaUltimaVerificacion falta o es null', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.depositos',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/mis-expedientes')) {
        return Promise.resolve(
          jsonResponse(200, {
            content: [
              { idExpediente: 77, numeroExpediente: '00077-2026-0-0501-JR-FC-01' },
            ],
            page: 0,
            size: 50,
            totalElements: 1,
            totalPages: 1,
            first: true,
            last: true,
          })
        )
      }
      return Promise.resolve(
        jsonResponse(200, {
          content: [
            {
              idDeposito: 501,
              idExpediente: 77,
              numeroExpediente: '00077-2026-0-0501-JR-FC-01',
              numeroDeposito: 'DEP-SIN-VERIF',
              moneda: 'PEN',
              monto: 12.34,
              estadoDeposito: 'DISPONIBLE_COBRO',
              fechaEmision: '2026-11-10',
              fechaPublicacionVersion: '2026-11-12T10:00:00Z',
              fechaUltimaAprobacion: '2026-11-12T09:50:00Z',
              verificado: true,
              fechaUltimaVerificacion: null,
            },
            {
              idDeposito: 502,
              idExpediente: 77,
              numeroExpediente: '00077-2026-0-0501-JR-FC-01',
              numeroDeposito: 'DEP-VERIFICADO',
              moneda: 'PEN',
              monto: 23.45,
              estadoDeposito: 'PENDIENTE_PROVEIDO',
              fechaEmision: '2026-11-14',
              verificado: true,
              fechaUltimaVerificacion: '2026-11-20T14:00:00Z',
            },
          ],
          page: 0,
          size: 20,
          totalElements: 2,
          totalPages: 1,
          first: true,
          last: true,
        })
      )
    })

    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/depositos?idExpediente=77']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('DEP-SIN-VERIF')).toBeInTheDocument()
      expect(screen.getByText('DEP-VERIFICADO')).toBeInTheDocument()
    })

    expect(screen.getByText('Sin verificación registrada')).toBeInTheDocument()
    expect(screen.getByText('Verificado')).toBeInTheDocument()

    // Cambiar filtro de estado debe incluir estado en query
    fireEvent.change(screen.getByLabelText(/Estado del depósito/i), {
      target: { value: 'DISPONIBLE_COBRO' },
    })

    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some((c) => String(c[0]).includes('estado=DISPONIBLE_COBRO'))
      ).toBe(true)
    })
  })

  it('MiDepositoDetailPage renderiza detalle, alerta honesta sin fechaUltimaVerificacion e historial cronológico', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.deposito.detalle',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        jsonResponse(200, {
          idDeposito: 610,
          idExpediente: 77,
          numeroExpediente: '00077-2026-0-0501-JR-FC-01',
          numeroDeposito: 'DEP-610',
          depositante: 'Juan Pérez',
          moneda: 'PEN',
          monto: 34.56,
          estadoDeposito: 'DISPONIBLE_COBRO',
          fechaEmision: '2026-11-10',
          fechaRegistro: '2026-11-11T08:00:00Z',
          idVersionVigente: 3,
          fechaPublicacionVersion: '2026-11-15T11:00:00Z',
          fechaUltimaAprobacion: '2026-11-15T10:55:00Z',
          verificado: false,
          organoJurisdiccional: '1° Juzgado de Familia',
          secretario: 'SECRETARIO-TEST-A',
          demandante: 'DEMANDANTE-TEST-A',
          demandado: 'Juan Pérez',
          motivoDeposito: 'Pensión alimenticia noviembre',
        })
      )
      .mockResolvedValueOnce(
        jsonResponse(200, [
          {
            idHistorial: 1,
            estadoAnterior: null,
            estadoNuevo: 'PENDIENTE_PROVEIDO',
            fechaCambio: '2026-11-11T08:00:00Z',
          },
          {
            idHistorial: 2,
            estadoAnterior: 'PENDIENTE_PROVEIDO',
            estadoNuevo: 'DISPONIBLE_COBRO',
            fechaCambio: '2026-11-15T11:00:00Z',
          },
        ])
      )

    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/depositos/610/historial']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('Pensión alimenticia noviembre')).toBeInTheDocument()
      expect(screen.getByText(/Este depósito aún no registra una verificación documental/i)).toBeInTheDocument()
      expect(screen.queryByText(/fechaUltimaVerificacion|Versión Vigente/i)).not.toBeInTheDocument()
      expect(screen.getByText('Sin verificación registrada')).toBeInTheDocument()
      expect(screen.getByText('Registro inicial →')).toBeInTheDocument()
      expect(screen.getAllByText('Disponible para cobro').length).toBeGreaterThanOrEqual(2)
    })

    // Constancias de cobro no pertenecen al alcance; PDF informativo sí está integrado
    expect(screen.queryByText(/Constancia/i)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Descargar PDF informativo/i })).toBeInTheDocument()
  })

  it('MiDepositoDetailPage maneja HTTP 404 y limpia vista', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.deposito.404',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    globalThis.fetch = vi.fn().mockImplementation(() =>
      Promise.resolve(
        new Response(JSON.stringify({ status: 404, detail: 'Depósito no encontrado' }), {
          status: 404,
          headers: { 'Content-Type': 'application/problem+json' },
        })
      )
    ) as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/depositos/9999']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/No encontramos este depósito entre los que puede consultar/i)
      expect(screen.getByRole('alert')).not.toHaveTextContent(/asociación|HTTP|404/i)
    })
  })

  it('H-M1: sincroniza idExpediente al navegar vía SPA entre /portal/depositos?idExpediente=77 y /portal/depositos sin duplicar peticiones', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.spa.sync',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const depositosRequests: string[] = []
    globalThis.fetch = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/mis-expedientes')) {
        return Promise.resolve(
          jsonResponse(200, {
            content: [{ idExpediente: 77, numeroExpediente: '00077-2026-0-0501-JR-FC-01' }],
            page: 0,
            size: 50,
            totalElements: 1,
            totalPages: 1,
            first: true,
            last: true,
          })
        )
      }
      if (url.includes('/mis-depositos')) {
        depositosRequests.push(url)
        const hasExp77 = url.includes('idExpediente=77')
        return Promise.resolve(
          jsonResponse(200, {
            content: hasExp77
              ? [
                  {
                    idDeposito: 501,
                    idExpediente: 77,
                    numeroExpediente: '00077-2026-0-0501-JR-FC-01',
                    numeroDeposito: 'DEP-FILTRADO-77',
                    moneda: 'PEN',
                    monto: 12.34,
                    estadoDeposito: 'DISPONIBLE_COBRO',
                    verificado: false,
                  },
                ]
              : [
                  {
                    idDeposito: 501,
                    idExpediente: 77,
                    numeroExpediente: '00077-2026-0-0501-JR-FC-01',
                    numeroDeposito: 'DEP-FILTRADO-77',
                    moneda: 'PEN',
                    monto: 12.34,
                    estadoDeposito: 'DISPONIBLE_COBRO',
                    verificado: false,
                  },
                  {
                    idDeposito: 509,
                    idExpediente: 88,
                    numeroExpediente: '00088-2026-0-0501-JR-FC-01',
                    numeroDeposito: 'DEP-GENERAL-88',
                    moneda: 'PEN',
                    monto: 45.67,
                    estadoDeposito: 'PENDIENTE_PROVEIDO',
                    verificado: false,
                  },
                ],
            page: 0,
            size: 20,
            totalElements: hasExp77 ? 1 : 2,
            totalPages: 1,
            first: true,
            last: true,
          })
        )
      }
      return Promise.reject(new Error(`Unexpected URL: ${url}`))
    }) as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/depositos?idExpediente=77']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('DEP-FILTRADO-77')).toBeInTheDocument()
    })
    expect(depositosRequests).toHaveLength(1)
    expect(depositosRequests[0]).toContain('idExpediente=77')

    // Navegación SPA mediante enlace de subnavegación "Mis Depósitos" (sin parámetro idExpediente)
    const portalNav = screen.getByRole('navigation', {
      name: /Navegación del portal del beneficiario/i,
    })
    fireEvent.click(within(portalNav).getByRole('link', { name: 'Mis Depósitos' }))

    await waitFor(() => {
      expect(screen.getByText('DEP-GENERAL-88')).toBeInTheDocument()
    })

    expect(depositosRequests).toHaveLength(2)
    expect(depositosRequests[1]).not.toContain('idExpediente=')
    const expSelect = screen.getByLabelText(/^Expediente$/i) as HTMLSelectElement
    expect(expSelect.value).toBe('')
  })

  it('H-B1: ante HTTP 500 o error de red tras una consulta previa marca datos como previos y muestra error inequívoco', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.stale.dep',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        jsonResponse(200, {
          content: [
            {
              idDeposito: 501,
              idExpediente: 77,
              numeroExpediente: '00077-2026-0-0501-JR-FC-01',
              numeroDeposito: 'DEP-PREVIO-501',
              moneda: 'PEN',
              monto: 12.34,
              estadoDeposito: 'DISPONIBLE_COBRO',
              verificado: false,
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
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ status: 500, detail: 'Fallo temporal de consulta' }), {
          status: 500,
          headers: { 'Content-Type': 'application/problem+json' },
        })
      )
      .mockResolvedValueOnce(
        jsonResponse(200, {
          content: [
            {
              idDeposito: 502,
              idExpediente: 77,
              numeroExpediente: '00077-2026-0-0501-JR-FC-01',
              numeroDeposito: 'DEP-ACTUALIZADO-502',
              moneda: 'PEN',
              monto: 56.78,
              estadoDeposito: 'COBRADO_TOTAL',
              verificado: false,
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

    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/depositos']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('DEP-PREVIO-501')).toBeInTheDocument()
    })

    fireEvent.change(screen.getByLabelText(/Estado del depósito/i), {
      target: { value: 'COBRADO_TOTAL' },
    })

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('Se produjo un error en el sistema. Inténtelo nuevamente más tarde.')
      expect(screen.getByRole('alert')).not.toHaveTextContent(/Fallo temporal de consulta|HTTP|500/)
      expect(screen.getByRole('alert')).toHaveTextContent(/última consulta exitosa previa/i)
      expect(screen.getByText('Datos previos — No corresponden a la consulta actual')).toBeInTheDocument()
      expect(screen.getByText('DEP-PREVIO-501')).toBeInTheDocument()
    })

    fireEvent.click(screen.getByRole('button', { name: /Reintentar consulta/i }))

    await waitFor(() => {
      expect(screen.getByText('DEP-ACTUALIZADO-502')).toBeInTheDocument()
      expect(screen.queryByText('Datos previos — No corresponden a la consulta actual')).not.toBeInTheDocument()
    })
  })

  it('H-B4 Parte A: fallo aislado de /historial conserva detalle y verificación del depósito mostrando error del historial', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.parcial.hist',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    globalThis.fetch = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.endsWith('/mis-depositos/610/historial')) {
        return Promise.resolve(
          new Response(JSON.stringify({ status: 500, detail: 'Fallo temporal del historial' }), {
            status: 500,
            headers: { 'Content-Type': 'application/problem+json' },
          })
        )
      }
      if (url.endsWith('/mis-depositos/610')) {
        return Promise.resolve(
          jsonResponse(200, {
            idDeposito: 610,
            idExpediente: 77,
            numeroExpediente: '00077-2026-0-0501-JR-FC-01',
            numeroDeposito: 'DEP-610-PARCIAL',
            moneda: 'PEN',
            monto: 34.56,
            estadoDeposito: 'DISPONIBLE_COBRO',
            verificado: false,
            motivoDeposito: 'Depósito conservado ante fallo de historial',
          })
        )
      }
      return Promise.reject(new Error(`Unexpected URL: ${url}`))
    }) as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/depositos/610']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('Depósito conservado ante fallo de historial')).toBeInTheDocument()
      expect(screen.getByText('Sin verificación registrada')).toBeInTheDocument()
      expect(screen.getByText(/Historial cronológico no disponible/i)).toBeInTheDocument()
      expect(screen.getByText(/Se produjo un error en el sistema. Inténtelo nuevamente más tarde./i)).toBeInTheDocument()
    })
    expect(screen.queryByText(/aún no registra cambios de estado/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Fallo temporal del historial/i)).not.toBeInTheDocument()
  })

  it('H-B4 Parte A: fallo total o del recurso principal de depósito muestra error completo sin mostrar historial huérfano', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '33333333-3333-4333-8333-333333333333',
      username: 'benef.total.fail',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    globalThis.fetch = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.endsWith('/mis-depositos/610/historial')) {
        return Promise.resolve(
          jsonResponse(200, [
            { idHistorial: 1, estadoAnterior: null, estadoNuevo: 'DISPONIBLE_COBRO', fechaCambio: '2026-11-19T12:00:00Z' },
          ])
        )
      }
      return Promise.resolve(
        new Response(JSON.stringify({ status: 500, detail: 'Fallo al obtener detalle del depósito' }), {
          status: 500,
          headers: { 'Content-Type': 'application/problem+json' },
        })
      )
    }) as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/depositos/610']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('Se produjo un error en el sistema. Inténtelo nuevamente más tarde.')
      expect(screen.getByRole('alert')).not.toHaveTextContent(/Fallo al obtener detalle del depósito|HTTP|500/)
    })
    expect(screen.queryByText('Registro inicial →')).not.toBeInTheDocument()
  })

  it('MiDepositoDetailPage permite descargar el PDF informativo del expediente y muestra aviso no certificador', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '44444444-4444-4444-8444-444444444444',
      username: 'beneficiario.pdf',
      correo: 'benef@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const createObjectUrlSpy = vi.fn().mockReturnValue('blob:http://localhost/report-pdf-1')
    const revokeObjectUrlSpy = vi.fn()
    Object.defineProperty(URL, 'createObjectURL', { writable: true, value: createObjectUrlSpy })
    Object.defineProperty(URL, 'revokeObjectURL', { writable: true, value: revokeObjectUrlSpy })
    const anchorClickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.endsWith('/mis-depositos/610')) {
        return Promise.resolve(
          jsonResponse(200, {
            idDeposito: 610,
            idExpediente: 77,
            numeroExpediente: '00999-2026-0-0501-JR-CI-01',
            numeroDeposito: 'DEP-DEV-DEMO-0001',
            organoJurisdiccional: '2° Juzgado Civil',
            secretario: 'Secretario Demo',
            depositante: 'Depositante Demo',
            demandante: 'Demandante Demo',
            demandado: 'Demandado Demo',
            motivoDeposito: 'Consignación',
            moneda: 'PEN',
            monto: 1500,
            estadoDeposito: 'PENDIENTE_PROVEIDO',
            fechaEmision: '2026-12-02T09:18:17Z',
            fechaRegistro: '2026-12-02T09:18:17Z',
            verificado: false,
            fechaUltimaVerificacion: null,
          })
        )
      }
      if (url.endsWith('/mis-depositos/610/historial')) {
        return Promise.resolve(jsonResponse(200, []))
      }
      if (url.endsWith('/mis-expedientes/77/reporte-pdf')) {
        return Promise.resolve(
          new Response('%PDF-1.5\n%%EOF\n', {
            status: 200,
            headers: {
              'Content-Type': 'application/pdf',
              'Content-Disposition': 'attachment; filename="reporte_depositos_exp_77.pdf"',
              'X-Report-SHA256': 'a'.repeat(64),
            },
          })
        )
      }
      return Promise.resolve(jsonResponse(404, {}))
    })
    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/depositos/610']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    const downloadBtn = await screen.findByRole('button', { name: /Descargar PDF informativo/i })
    fireEvent.click(downloadBtn)

    await waitFor(() => {
      expect(screen.getByRole('status')).toHaveTextContent(/estrictamente informativo/i)
      expect(screen.getByRole('status')).toHaveTextContent(/no constituye certificado judicial/i)
    })
    expect(createObjectUrlSpy).toHaveBeenCalledTimes(1)
    expect(anchorClickSpy).toHaveBeenCalledTimes(1)
    expect(revokeObjectUrlSpy).toHaveBeenCalledWith('blob:http://localhost/report-pdf-1')
    expect(fetchMock.mock.calls.some((c) => String(c[0]).endsWith('/api/v1/mis-expedientes/77/reporte-pdf'))).toBe(true)

    anchorClickSpy.mockRestore()
  })
})
