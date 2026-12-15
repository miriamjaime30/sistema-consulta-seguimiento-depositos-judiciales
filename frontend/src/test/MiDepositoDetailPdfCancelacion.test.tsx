/**
 * TASK-113-FIX: cancelación segura de la descarga PDF de MiDepositoDetailPage.
 *
 * Una descarga cancelada (al salir de la pantalla, p. ej. por cierre de sesión) o reemplazada (al pasar a otro
 * depósito) nunca guarda el archivo ni modifica la interfaz. Pruebas deterministas: cada petición del PDF
 * devuelve una promesa diferida que la prueba resuelve explícitamente, sin temporizadores.
 */
import React from 'react'
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useNavigate } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { Header } from '../components/layout/Header'
import { MiDepositoDetailPage } from '../pages/portal/MiDepositoDetailPage'
import { apiClient, AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'
import { mensajeErrorEstandar } from '../utils/etiquetasUI'

const b64u = (o: object) =>
  btoa(String.fromCharCode(...new TextEncoder().encode(JSON.stringify(o))))
    .replace(/=/g, '')
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
const makeJwt = (sub: string, roles: string[], authorities: string[]) =>
  `${b64u({ alg: 'RS256', typ: 'JWT' })}.${b64u({ sub, username: sub, roles, authorities, exp: Math.floor(Date.now() / 1000) + 900 })}.sig`

type Deferred<T> = { promise: Promise<T>; resolve: (v: T) => void; reject: (e: unknown) => void }
const deferred = <T,>(): Deferred<T> => {
  let resolve!: (v: T) => void
  let reject!: (e: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
const pdfResponse = (filename: string) =>
  new Response(`%PDF-1.5 ${filename}\n%%EOF\n`, {
    status: 200,
    headers: { 'Content-Type': 'application/pdf', 'Content-Disposition': `attachment; filename="${filename}"` },
  })

const deposito = (id: number) => ({
  idDeposito: id,
  idExpediente: id + 1000,
  numeroExpediente: `EXP-${id}`,
  numeroDeposito: `DEP-${id}`,
  organoJurisdiccional: 'Juzgado',
  secretario: 'Secretario',
  depositante: 'Depositante',
  demandante: 'Demandante',
  demandado: 'Demandado',
  motivoDeposito: 'Consignación',
  moneda: 'PEN',
  monto: 100,
  estadoDeposito: 'PENDIENTE_PROVEIDO',
  fechaEmision: '2026-12-02T09:18:17Z',
  fechaRegistro: '2026-12-02T09:18:17Z',
  verificado: false,
  fechaUltimaVerificacion: null,
})

const AUTH_BENEFICIARIO = ['BENEFICIARIO_EXPEDIENTE_CONSULTAR', 'BENEFICIARIO_DEPOSITO_CONSULTAR']
const jwtA = makeJwt('beneficiario-a', ['BENEFICIARIO'], AUTH_BENEFICIARIO)
const jwtB = makeJwt('judicial-b', ['PERSONAL_JUDICIAL'], ['EXPEDIENTE_CONSULTAR'])

type PdfCall = { url: string; signal: AbortSignal | null | undefined; res: Deferred<Response> }
let pdfCalls: PdfCall[]
/** Si es false, la petición simulada ignora la cancelación (la respuesta llega igualmente). */
let honrarCancelacion: boolean
let guardados: string[]
let createObjectURL: ReturnType<typeof vi.fn>
const originalFetch = globalThis.fetch

beforeEach(() => {
  sessionStorage.clear()
  pdfCalls = []
  honrarCancelacion = true
  guardados = []
  createObjectURL = vi.fn().mockReturnValue('blob:prueba')
  Object.defineProperty(URL, 'createObjectURL', { writable: true, configurable: true, value: createObjectURL })
  Object.defineProperty(URL, 'revokeObjectURL', { writable: true, configurable: true, value: vi.fn() })
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
    guardados.push(this.download)
  })

  globalThis.fetch = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input)
    if (url.includes('reporte-pdf')) {
      const res = deferred<Response>()
      const signal = init?.signal
      if (signal && honrarCancelacion) {
        signal.addEventListener('abort', () => res.reject(new DOMException('aborted', 'AbortError')))
      }
      pdfCalls.push({ url, signal, res })
      return res.promise
    }
    if (url.includes('/auth/login')) {
      return Promise.resolve(json(200, { accessToken: jwtB, refreshToken: 'refresh-b', tokenType: 'Bearer', expiresIn: 900 }))
    }
    if (url.includes('/auth/logout')) return Promise.resolve(new Response(null, { status: 204 }))
    const detalle = /\/mis-depositos\/(\d+)$/.exec(url)
    if (detalle) return Promise.resolve(json(200, deposito(Number(detalle[1]))))
    if (/\/mis-depositos\/\d+\/historial$/.test(url)) return Promise.resolve(json(200, []))
    return Promise.resolve(json(200, { content: [], totalElements: 0, totalPages: 0, number: 0, size: 20 }))
  }) as typeof fetch
})

afterEach(() => {
  globalThis.fetch = originalFetch
  vi.restoreAllMocks()
  sessionStorage.clear()
})

const IrA: React.FC<{ id: number }> = ({ id }) => {
  const navigate = useNavigate()
  return (
    <button type="button" onClick={() => navigate(`/portal/depositos/${id}`)}>
      {`ir-a-${id}`}
    </button>
  )
}

const renderPagina = (opts: { strict?: boolean; authorities?: string[] } = {}) => {
  apiClient.storeTokens(makeJwt('beneficiario-a', ['BENEFICIARIO'], opts.authorities ?? AUTH_BENEFICIARIO), 'refresh-a')
  const tree = (
    <MemoryRouter initialEntries={['/portal/depositos/610']}>
      <AuthProvider>
        <IrA id={611} />
        <Routes>
          <Route path="/portal/depositos/:id" element={<MiDepositoDetailPage />} />
        </Routes>
      </AuthProvider>
    </MemoryRouter>
  )
  return render(opts.strict ? <React.StrictMode>{tree}</React.StrictMode> : tree)
}

const botonDescarga = () => screen.findByRole('button', { name: /Descargar PDF informativo/i })

const iniciarDescarga = async (indice: number) => {
  fireEvent.click(await botonDescarga())
  await waitFor(() => expect(pdfCalls.length).toBe(indice + 1))
  return pdfCalls[indice]
}

const irAlDeposito611 = async () => {
  fireEvent.click(screen.getByRole('button', { name: 'ir-a-611' }))
  await screen.findByRole('heading', { name: /Depósito DEP-611/ })
}

const resolverPdf = async (call: PdfCall, filename: string) => {
  await act(async () => {
    call.res.resolve(pdfResponse(filename))
  })
}

const alertaDeDescarga = () =>
  screen.queryAllByRole('alert').filter((el) => /descargar|reporte|PDF/i.test(el.textContent ?? ''))

describe('TASK-113-FIX: descarga PDF de MiDepositoDetailPage', () => {
  it('1. descarga normal: HTTP 200 guarda el Blob una sola vez con su nombre', async () => {
    renderPagina()
    const call = await iniciarDescarga(0)
    expect(call.url).toContain('/mis-expedientes/1610/reporte-pdf')
    await resolverPdf(call, 'reporte_1610.pdf')

    await screen.findByText(/Reporte informativo descargado \(reporte_1610\.pdf\)/)
    expect(createObjectURL).toHaveBeenCalledTimes(1)
    expect(guardados).toEqual(['reporte_1610.pdf'])
    expect(await botonDescarga()).not.toBeDisabled()
  })

  it('2 y 10. la señal llega hasta fetch y se aborta al desmontar la pantalla', async () => {
    const { unmount } = renderPagina()
    const call = await iniciarDescarga(0)
    expect(call.signal).toBeInstanceOf(AbortSignal)
    expect(call.signal?.aborted).toBe(false)

    unmount()
    expect(call.signal?.aborted).toBe(true)
    await act(async () => {
      await call.res.promise.catch(() => undefined)
    })
    expect(createObjectURL).not.toHaveBeenCalled()
    expect(guardados).toEqual([])
  })

  it('10. sin permiso de expedientes, el reporte de mis depósitos también recibe la señal', async () => {
    const { unmount } = renderPagina({ authorities: ['BENEFICIARIO_DEPOSITO_CONSULTAR'] })
    const call = await iniciarDescarga(0)
    expect(call.url).toContain('/mis-depositos/reporte-pdf')
    expect(call.signal).toBeInstanceOf(AbortSignal)
    unmount()
    expect(call.signal?.aborted).toBe(true)
  })

  it('3. respuesta tardía tras el desmontaje (aunque la red ignore la cancelación): no se guarda', async () => {
    honrarCancelacion = false
    const { unmount } = renderPagina()
    const call = await iniciarDescarga(0)
    unmount()
    await resolverPdf(call, 'reporte_tardio.pdf')
    // El cuerpo se lee y se procesa: se espera a que la operación termine por completo.
    await act(async () => {
      await new Promise((r) => setTimeout(r, 0))
    })
    expect(createObjectURL).not.toHaveBeenCalled()
    expect(guardados).toEqual([])
  })

  it('4. cancelación justo antes de guardar (respuesta recibida, cuerpo aún en lectura): no se guarda', async () => {
    renderPagina()
    const call = await iniciarDescarga(0)
    const cuerpo = deferred<Blob>()
    const respuesta = {
      ok: true,
      status: 200,
      statusText: 'OK',
      headers: new Headers({ 'Content-Type': 'application/pdf', 'Content-Disposition': 'attachment; filename="justo_antes.pdf"' }),
      blob: () => cuerpo.promise,
    } as unknown as Response
    await act(async () => {
      call.res.resolve(respuesta)
    })

    // La respuesta HTTP ya llegó; la pantalla se abandona antes de terminar de procesarla.
    fireEvent.click(screen.getByRole('button', { name: 'ir-a-611' }))
    expect(call.signal?.aborted).toBe(true)
    await act(async () => {
      cuerpo.resolve(new Blob(['%PDF-1.5'], { type: 'application/pdf' }))
    })
    await screen.findByRole('heading', { name: /Depósito DEP-611/ })

    expect(createObjectURL).not.toHaveBeenCalled()
    expect(guardados).toEqual([])
    expect(screen.queryByText(/Reporte informativo descargado/)).not.toBeInTheDocument()
  })

  it('5. cancelación intencional: sin alerta de error ni indicador de carga bloqueado', async () => {
    renderPagina()
    const call = await iniciarDescarga(0)
    expect(screen.getByRole('button', { name: /Descargando PDF/i })).toBeDisabled()

    await irAlDeposito611()
    expect(call.signal?.aborted).toBe(true)
    await act(async () => {
      await call.res.promise.catch(() => undefined)
    })

    expect(alertaDeDescarga()).toEqual([])
    expect(screen.queryByText(/sesión/i)).not.toBeInTheDocument()
    expect(await botonDescarga()).not.toBeDisabled()
    expect(guardados).toEqual([])
  })

  it('6. un error HTTP real conserva su aviso y libera el botón', async () => {
    renderPagina()
    const call = await iniciarDescarga(0)
    await act(async () => {
      call.res.resolve(json(500, { detail: 'fallo interno' }))
    })

    const esperado = mensajeErrorEstandar(500, { accion: 'descargar este reporte' })
    await waitFor(() =>
      expect(screen.getAllByRole('alert').some((el) => el.textContent?.includes(esperado))).toBe(true)
    )
    expect(await botonDescarga()).not.toBeDisabled()
    expect(guardados).toEqual([])
  })

  it('7 y 8. tras cancelar, una descarga nueva funciona y la antigua tardía no guarda (antigua llega primero)', async () => {
    honrarCancelacion = false
    renderPagina()
    const antigua = await iniciarDescarga(0)
    await irAlDeposito611()
    const nueva = await iniciarDescarga(1)
    expect(nueva.url).toContain('/mis-expedientes/1611/reporte-pdf')

    await resolverPdf(antigua, 'reporte_1610.pdf')
    expect(guardados).toEqual([])
    expect(screen.getByRole('button', { name: /Descargando PDF/i })).toBeDisabled()

    await resolverPdf(nueva, 'reporte_1611.pdf')
    await screen.findByText(/Reporte informativo descargado \(reporte_1611\.pdf\)/)
    expect(guardados).toEqual(['reporte_1611.pdf'])
    expect(alertaDeDescarga()).toEqual([])
  })

  it('8. dos descargas sucesivas: la antigua tardía no guarda aunque llegue después de la nueva', async () => {
    honrarCancelacion = false
    renderPagina()
    const antigua = await iniciarDescarga(0)
    await irAlDeposito611()
    const nueva = await iniciarDescarga(1)

    await resolverPdf(nueva, 'reporte_1611.pdf')
    await screen.findByText(/Reporte informativo descargado \(reporte_1611\.pdf\)/)
    await resolverPdf(antigua, 'reporte_1610.pdf')

    expect(guardados).toEqual(['reporte_1611.pdf'])
    expect(screen.getByText(/Reporte informativo descargado \(reporte_1611\.pdf\)/)).toBeInTheDocument()
    expect(screen.queryByText(/reporte_1610\.pdf/)).not.toBeInTheDocument()
  })

  it('8. descargas sucesivas en la misma sesión y depósito: cada una guarda su propio archivo', async () => {
    renderPagina()
    await resolverPdf(await iniciarDescarga(0), 'primera.pdf')
    await screen.findByText(/\(primera\.pdf\)/)
    await resolverPdf(await iniciarDescarga(1), 'segunda.pdf')
    await screen.findByText(/\(segunda\.pdf\)/)
    expect(guardados).toEqual(['primera.pdf', 'segunda.pdf'])
  })

  it('9. React StrictMode: la descarga no se cancela por el doble montaje y guarda una sola vez', async () => {
    renderPagina({ strict: true })
    const call = await iniciarDescarga(0)
    expect(call.signal?.aborted).toBe(false)
    await resolverPdf(call, 'strict.pdf')

    await screen.findByText(/\(strict\.pdf\)/)
    expect(pdfCalls).toHaveLength(1)
    expect(createObjectURL).toHaveBeenCalledTimes(1)
    expect(guardados).toEqual(['strict.pdf'])
    expect(alertaDeDescarga()).toEqual([])
  })
})

describe('TASK-113-FIX: escenario P2-01 de TASK-113-AUDIT con la aplicación completa', () => {
  const renderApp = () => {
    apiClient.storeTokens(jwtA, 'refresh-a')
    return render(
      <MemoryRouter initialEntries={['/portal/depositos/610']}>
        <AuthProvider>
          <Header />
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    )
  }

  const logoutYLoginB = async () => {
    fireEvent.click(screen.getByTitle('Cerrar sesión institucional'))
    fireEvent.change(await screen.findByLabelText(/Usuario o correo electrónico/i), { target: { value: 'judicial-b' } })
    fireEvent.change(screen.getByLabelText(/^Contraseña/i), { target: { value: 'clave-sintetica' } })
    fireEvent.click(screen.getByRole('button', { name: /Iniciar sesión/i }))
    await waitFor(() => expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBe(jwtB))
    await screen.findByText(/Ir al Área Judicial/)
  }

  it.each([
    ['la red respeta la cancelación', true],
    ['la respuesta llega pese a la cancelación', false],
  ])('A descarga → A cierra sesión → B inicia sesión → llega el 200 de A: no se guarda (%s)', async (_d, honrar) => {
    honrarCancelacion = honrar
    renderApp()
    const call = await iniciarDescarga(0)

    await logoutYLoginB()
    expect(call.signal?.aborted).toBe(true)

    await resolverPdf(call, 'reporte_de_A.pdf')
    await act(async () => {
      await new Promise((r) => setTimeout(r, 0))
    })

    expect(createObjectURL).not.toHaveBeenCalled()
    expect(guardados).toEqual([])
    expect(sessionStorage.getItem(AUTH_TOKEN_STORAGE_KEY)).toBe(jwtB)
    expect(screen.queryByText(/Reporte informativo descargado/)).not.toBeInTheDocument()
    expect(alertaDeDescarga()).toEqual([])
  })
})
