import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { MainLayout } from '../components/layout/MainLayout'
import { AppRoutes } from '../routes/AppRoutes'
import { AUTH_TOKEN_STORAGE_KEY, REFRESH_TOKEN_STORAGE_KEY } from '../services/api.client'

const makeJwt = (payload: object) => {
  const encode = (obj: object) =>
    btoa(JSON.stringify(obj)).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
  return `${encode({ alg: 'RS256', typ: 'JWT' })}.${encode(payload)}.synthetic-rs256`
}

const jsonResponse = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })

describe('Unit 6: Flujo E2E Integrado del Portal del Beneficiario (Bloque A)', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    sessionStorage.clear()
  })

  it('recorrido completo autenticado: / -> /login -> /portal -> /portal/expedientes/44 -> /portal/depositos/700/historial -> /portal/perfil -> logout', async () => {
    const accessToken = makeJwt({
      sub: '44444444-4444-4444-8444-444444444444',
      username: 'benef.ayacucho',
      correo: 'benef.ayacucho@example.invalid',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    const fetchMock = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.endsWith('/api/v1/auth/login')) {
        return Promise.resolve(
          jsonResponse(200, {
            accessToken,
            refreshToken: 'refresh-tok-e2e-1',
            tokenType: 'Bearer',
            expiresIn: 900,
          })
        )
      }
      if (url.includes('/api/v1/mis-expedientes?')) {
        return Promise.resolve(
          jsonResponse(200, {
            content: [
              {
                idExpediente: 44,
                numeroExpediente: '00044-2026-0-0501-JR-FC-01',
                anio: 2026,
                estado: 'EN_TRAMITE',
                materia: 'ALIMENTOS',
                tipoOrgano: 'JUZGADO_PAZ_LETRADO',
                especialidad: 'FAMILIA',
                numeroJuzgado: '2° JPL',
                relacionExpediente: 'ACTIVO',
                fechaAsociacion: '2026-10-05T09:00:00Z',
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
      }
      if (url.endsWith('/api/v1/mis-expedientes/44')) {
        return Promise.resolve(
          jsonResponse(200, {
            idExpediente: 44,
            numeroExpediente: '00044-2026-0-0501-JR-FC-01',
            anio: 2026,
            codigoDistritoJudicial: 'AYACUCHO',
            tipoOrgano: 'JUZGADO_PAZ_LETRADO',
            especialidad: 'FAMILIA',
            numeroJuzgado: '2° JPL',
            estado: 'EN_TRAMITE',
            materia: 'ALIMENTOS',
            juez: 'JUEZ-TEST-B',
            secretario: 'SECRETARIO-TEST-B',
            relacionExpediente: 'ACTIVO',
            fechaInicio: '2026-10-05',
          })
        )
      }
      if (url.includes('/api/v1/mis-depositos?')) {
        return Promise.resolve(
          jsonResponse(200, {
            content: [
              {
                idDeposito: 700,
                idExpediente: 44,
                numeroExpediente: '00044-2026-0-0501-JR-FC-01',
                numeroDeposito: 'DEP-700',
                moneda: 'PEN',
                monto: 12.34,
                estadoDeposito: 'DISPONIBLE_COBRO',
                fechaEmision: '2026-11-18',
                verificado: false,
                fechaUltimaVerificacion: null,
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
      }
      if (url.endsWith('/api/v1/mis-depositos/700')) {
        return Promise.resolve(
          jsonResponse(200, {
            idDeposito: 700,
            idExpediente: 44,
            numeroExpediente: '00044-2026-0-0501-JR-FC-01',
            numeroDeposito: 'DEP-700',
            depositante: 'Carlos Huamán',
            moneda: 'PEN',
            monto: 12.34,
            estadoDeposito: 'DISPONIBLE_COBRO',
            fechaEmision: '2026-11-18',
            fechaPublicacionVersion: '2026-11-19T12:00:00Z',
            verificado: false,
            organoJurisdiccional: '2° Juzgado de Paz Letrado de Familia',
            motivoDeposito: 'Cuota alimentaria mensual',
          })
        )
      }
      if (url.endsWith('/api/v1/mis-depositos/700/historial')) {
        return Promise.resolve(
          jsonResponse(200, [
            {
              idHistorial: 11,
              estadoAnterior: null,
              estadoNuevo: 'DISPONIBLE_COBRO',
              fechaCambio: '2026-11-19T12:00:00Z',
            },
          ])
        )
      }
      if (url.endsWith('/api/v1/auth/logout')) {
        return Promise.resolve(new Response(null, { status: 204 }))
      }
      return Promise.reject(new Error(`Unexpected URL: ${url}`))
    })

    globalThis.fetch = fetchMock as typeof fetch

    render(
      <MemoryRouter initialEntries={['/']}>
        <AuthProvider>
          <MainLayout>
            <AppRoutes />
          </MainLayout>
        </AuthProvider>
      </MemoryRouter>
    )

    // 1. Inicio público sin búsquedas ni fetch
    expect(screen.getByRole('heading', { level: 1, name: 'Sistema de Consulta y Seguimiento de Depósitos Judiciales' })).toBeInTheDocument()
    expect(fetchMock).not.toHaveBeenCalled()

    // 2. Ir a /login e iniciar sesión como BENEFICIARIO
    fireEvent.click(within(screen.getByRole('main')).getByRole('link', { name: 'Iniciar sesión' }))
    expect(screen.getByRole('heading', { name: 'Acceso Institucional' })).toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/Usuario o correo electrónico/i), {
      target: { value: 'benef.ayacucho' },
    })
    fireEvent.change(screen.getByLabelText(/^Contraseña/i), {
      target: { value: 'ClaveBenef#2026' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Iniciar sesión' }))

    // 3. Redirección automática a /portal: primero la página (encabezado), después los datos cargados (depósito)
    expect(
      await screen.findByRole('heading', { name: /Bienvenido, benef\.ayacucho/i }, { timeout: 5000 })
    ).toBeInTheDocument()
    expect(await screen.findByText('Depósito DEP-700', {}, { timeout: 5000 })).toBeInTheDocument()

    // 4. Navegar a Mis Expedientes y abrir detalle del expediente #44
    fireEvent.click(screen.getByRole('link', { name: 'Ver mis expedientes' }))
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Mis Expedientes' })).toBeInTheDocument()
      expect(screen.getByText('00044-2026-0-0501-JR-FC-01')).toBeInTheDocument()
    })

    fireEvent.click(screen.getByRole('link', { name: 'Ver expediente' }))
    await waitFor(() => {
      expect(screen.getByText('JUEZ-TEST-B')).toBeInTheDocument()
      expect(screen.getByText('Depósito DEP-700')).toBeInTheDocument()
    })

    // 5. Navegar al depósito 700 desde la ficha del expediente
    fireEvent.click(screen.getByRole('link', { name: 'Ver depósito' }))
    await waitFor(() => {
      expect(screen.getByText('Cuota alimentaria mensual')).toBeInTheDocument()
      expect(screen.getByText('Sin verificación registrada')).toBeInTheDocument()
      expect(screen.getByText('Registro inicial →')).toBeInTheDocument()
    })

    // 6. Ir a Mi Perfil y Seguridad desde la barra principal y cerrar sesión
    const headerNav = screen.getByRole('navigation', { name: /Navegación principal/i })
    fireEvent.click(within(headerNav).getByRole('link', { name: 'Mi Perfil y Seguridad' }))
    await waitFor(() => {
      expect(screen.getByText('benef.ayacucho@example.invalid')).toBeInTheDocument()
    })

    fireEvent.click(screen.getByRole('button', { name: 'Cerrar sesión' }))
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Acceso Institucional' })).toBeInTheDocument()
    })
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBeNull()
  }, 15000)

  it('renueva JWT silenciosamente ante HTTP 401 durante consulta en /portal/depositos', async () => {
    const expiredJwt = makeJwt({
      sub: '44444444-4444-4444-8444-444444444444',
      username: 'benef.ayacucho',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 120,
    })
    const rotatedJwt = makeJwt({
      sub: '44444444-4444-4444-8444-444444444444',
      username: 'benef.ayacucho',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_DEPOSITO_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    sessionStorage.setItem(AUTH_TOKEN_STORAGE_KEY, expiredJwt)
    sessionStorage.setItem(REFRESH_TOKEN_STORAGE_KEY, 'refresh-tok-rotate-1')

    let depositoCalls = 0
    globalThis.fetch = vi.fn().mockImplementation((input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/api/v1/mis-depositos')) {
        depositoCalls += 1
        if (depositoCalls === 1) {
          return Promise.resolve(
            new Response(JSON.stringify({ status: 401, detail: 'Token revocado o expirado' }), {
              status: 401,
              headers: { 'Content-Type': 'application/problem+json' },
            })
          )
        }
        return Promise.resolve(
          jsonResponse(200, {
            content: [
              {
                idDeposito: 812,
                idExpediente: 44,
                numeroExpediente: '00044-2026-0-0501-JR-FC-01',
                numeroDeposito: 'DEP-RENOVADO-812',
                moneda: 'PEN',
                monto: 23.45,
                estadoDeposito: 'DISPONIBLE_COBRO',
                verificado: true,
                fechaUltimaVerificacion: '2026-11-26T15:00:00Z',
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
      }
      if (url.endsWith('/api/v1/auth/refresh')) {
        return Promise.resolve(
          jsonResponse(200, {
            accessToken: rotatedJwt,
            refreshToken: 'refresh-tok-rotate-2',
            tokenType: 'Bearer',
            expiresIn: 900,
          })
        )
      }
      return Promise.reject(new Error(`Unexpected URL: ${url}`))
    }) as typeof fetch

    render(
      <MemoryRouter initialEntries={['/portal/depositos']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('DEP-RENOVADO-812')).toBeInTheDocument()
      expect(screen.getByText('Verificado')).toBeInTheDocument()
    })

    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBe(rotatedJwt)
    expect(sessionStorage.getItem(REFRESH_TOKEN_STORAGE_KEY)).toBe('refresh-tok-rotate-2')
  })
})
