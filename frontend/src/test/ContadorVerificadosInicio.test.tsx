import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'

/**
 * TASK-92-FIX-01 (FIX-03): el contador de depósitos verificados del inicio se calcula sobre la página
 * cargada (page=0, size=5, sort=fechaEmision,desc). La etiqueta debe indicar ese conjunto y no presentarlo
 * como total global; el total (`totalElements`) solo se usa para indicar el alcance.
 */

const jsonResponse = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

const deposito = (id: number, verificado: boolean) => ({
  idDeposito: id,
  idExpediente: 90,
  numeroExpediente: '00090-2026-0-0501-JR-FC-01',
  numeroDeposito: `DEP-${id}`,
  moneda: 'PEN',
  monto: 100,
  estadoDeposito: 'REGISTRADO',
  verificado,
  fechaUltimaVerificacion: verificado ? '2026-11-20T10:00:00Z' : null,
})

const mockBeneficiario = (authorities: string[]) =>
  vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
    id: '77777777-7777-4777-8777-777777777777',
    username: 'benef.contador',
    correo: 'benef.contador@example.invalid',
    roles: ['BENEFICIARIO'],
    authorities,
    exp: Math.floor(Date.now() / 1000) + 900,
  })

const prepararDepositos = (content: unknown[], totalElements: number) => {
  const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
    if (String(input).includes('/mis-depositos')) {
      return Promise.resolve(
        jsonResponse(200, {
          content,
          page: 0,
          size: 5,
          totalElements,
          totalPages: Math.max(1, Math.ceil(totalElements / 5)),
          first: true,
          last: totalElements <= 5,
        })
      )
    }
    return Promise.resolve(jsonResponse(404, {}))
  })
  globalThis.fetch = fetchMock as typeof fetch
  return fetchMock
}

const renderInicio = () =>
  render(
    <MemoryRouter initialEntries={['/portal']}>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </MemoryRouter>
  )

const TITULO = 'Verificados entre sus depósitos más recientes'

describe('TASK-92-FIX-01 · FIX-03: contador de depósitos verificados del inicio', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  it('cuenta solo la página cargada (más recientes por emisión) y lo indica frente al total global', async () => {
    mockBeneficiario(['BENEFICIARIO_DEPOSITO_CONSULTAR'])
    const fetchMock = prepararDepositos(
      [deposito(1, true), deposito(2, false), deposito(3, true), deposito(4, false), deposito(5, false)],
      12
    )

    renderInicio()

    await waitFor(() => {
      expect(screen.getByText('2 de 5')).toBeInTheDocument()
    })
    expect(screen.getByText(TITULO)).toBeInTheDocument()
    expect(screen.getByText('Calculado sobre sus 5 depósitos más recientes, no sobre el total de 12.')).toBeInTheDocument()
    // El total global se muestra solo en la tarjeta de depósitos publicados, no como denominador.
    expect(screen.getByText('12')).toBeInTheDocument()
    expect(screen.queryByText(/de 12$/)).not.toBeInTheDocument()
    expect(screen.queryByText('Depósitos recientes verificados')).not.toBeInTheDocument()
    // La consulta es exactamente la página que se describe: primera página, 5 elementos, por fecha de emisión.
    const url = String(fetchMock.mock.calls.find(([u]) => String(u).includes('/mis-depositos'))![0])
    expect(url).toContain('page=0')
    expect(url).toContain('size=5')
    expect(url).toContain('sort=fechaEmision%2Cdesc')
    expect(fetchMock.mock.calls.filter(([u]) => String(u).includes('/mis-depositos'))).toHaveLength(1)
  })

  it.each([
    // [verificados en la página, tamaño de la página, total global, valor esperado, alcance esperado]
    [1, 2, 2, '1 de 2', 'Calculado sobre todos sus depósitos publicados (2).'],
    [3, 5, 5, '3 de 5', 'Calculado sobre todos sus depósitos publicados (5).'],
    [0, 5, 6, '0 de 5', 'Calculado sobre sus 5 depósitos más recientes, no sobre el total de 6.'],
    [5, 5, 48, '5 de 5', 'Calculado sobre sus 5 depósitos más recientes, no sobre el total de 48.'],
  ])(
    'con %i verificados de %i cargados y %i en total muestra «%s» con el alcance correcto',
    async (verificados, cargados, total, valor, alcance) => {
      mockBeneficiario(['BENEFICIARIO_DEPOSITO_CONSULTAR'])
      const content = Array.from({ length: cargados }, (_, i) => deposito(100 + i, i < verificados))
      prepararDepositos(content, total)

      renderInicio()

      await waitFor(() => {
        expect(screen.getByText(valor)).toBeInTheDocument()
      })
      expect(screen.getByText(alcance)).toBeInTheDocument()
      expect(screen.getByText(String(total))).toBeInTheDocument()
    }
  )

  it('sin depósitos: no muestra «0 de 0» y explica que aún no hay depósitos', async () => {
    mockBeneficiario(['BENEFICIARIO_DEPOSITO_CONSULTAR'])
    prepararDepositos([], 0)

    renderInicio()

    await waitFor(() => {
      expect(screen.getByText('Sin depósitos')).toBeInTheDocument()
    })
    expect(screen.getByText('Aún no tiene depósitos publicados para consultar.')).toBeInTheDocument()
    expect(screen.queryByText('0 de 0')).not.toBeInTheDocument()
    expect(screen.queryByText(/Calculado sobre/)).not.toBeInTheDocument()
  })

  it('sin permiso de consulta de depósitos: «No disponible» sin alcance ni consulta', async () => {
    mockBeneficiario(['BENEFICIARIO_EXPEDIENTE_CONSULTAR'])
    const fetchMock = vi.fn().mockResolvedValue(
      jsonResponse(200, { content: [], page: 0, size: 5, totalElements: 0, totalPages: 0, first: true, last: true })
    )
    globalThis.fetch = fetchMock as typeof fetch

    renderInicio()

    await waitFor(() => {
      expect(screen.getByText(TITULO)).toBeInTheDocument()
    })
    expect(screen.getAllByText('No disponible').length).toBeGreaterThanOrEqual(2)
    expect(screen.queryByText(/Calculado sobre|Aún no tiene depósitos/)).not.toBeInTheDocument()
    expect(fetchMock.mock.calls.some(([u]) => String(u).includes('/mis-depositos'))).toBe(false)
  })
})
