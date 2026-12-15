import { useEffect } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation, useNavigate, type NavigateFunction } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { ConsultaPage } from '../pages/ConsultaPage'
import { authService } from '../services/auth.service'
import { reportsService } from '../services/reports.service'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'
import type { ExpedienteJudicial, ExpedienteResumen, ExpedienteTimeline } from '../types/expediente.types'

/**
 * TASK-111 (C1 de TASK-109): concurrencia y consultas duplicadas en ConsultaPage.
 * La URL es la única fuente de verdad; un único efecto carga resumen e historial y solo la operación
 * vigente puede modificar datos, errores, carga o URL. Las respuestas se controlan con promesas
 * diferidas (sin temporizadores) y los servicios simulados ignoran la señal a propósito (peor caso).
 */

interface Deferred<T> {
  promise: Promise<T>
  resolve: (value: T) => void
  reject: (reason: unknown) => void
}

const deferred = <T,>(): Deferred<T> => {
  let resolve!: (value: T) => void
  let reject!: (reason: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const numero = (id: number) => `0${id}-2026-0-0501-JR-CI-01`

const resumen = (id: number): ExpedienteResumen => ({
  expedienteId: id,
  numeroExpediente: numero(id),
  distritoJudicial: 'Ayacucho',
  tipoOrgano: 'JUZGADO ESPECIALIZADO',
  especialidad: 'CIVIL',
  numeroJuzgado: '01',
  estadoActual: 'EN_TRAMITE',
  materia: 'INDEMNIZACION',
  fechaRegistro: '2026-11-20T10:00:00Z',
  fechaUltimaActualizacion: '2026-11-21T10:00:00Z',
  ultimaVersion: 1,
  totalVersiones: 1,
  primeraVersion: 1,
  esHistorialCompleto: true,
  tieneAnomalias: false,
})

const timeline = (id: number): ExpedienteTimeline => ({
  expedienteId: id,
  numeroExpediente: numero(id),
  totalVersionesRegistradas: 0,
  primeraVersionRegistrada: 1,
  ultimaVersionRegistrada: 1,
  historialCompleto: true,
  versionesFaltantes: [],
  versionesFaltantesTruncadas: false,
  totalVersionesFaltantes: 0,
  versiones: [],
})

const expedienteJudicial = (id: number): ExpedienteJudicial =>
  ({ idExpediente: id, numeroExpediente: numero(id), estado: 'EN_TRAMITE' }) as ExpedienteJudicial

const mockPersonalConsulta = (conBusquedaPorNumero = true) =>
  vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
    id: '88888888-8888-4888-8888-888888888888',
    username: 'consulta.concurrencia',
    correo: 'consulta.concurrencia@example.invalid',
    roles: ['PERSONAL_JUDICIAL'],
    authorities: conBusquedaPorNumero ? ['REPORTE_CONSULTAR', 'EXPEDIENTE_CONSULTAR'] : ['REPORTE_CONSULTAR'],
    exp: Math.floor(Date.now() / 1000) + 900,
  })

/** Acceso a la navegación del enrutador de prueba (atrás, adelante y cambio de ruta). */
const enrutador: { navegar: NavigateFunction | null } = { navegar: null }
const navegar = (destino: string | number) => {
  if (!enrutador.navegar) throw new Error('Enrutador no montado')
  if (typeof destino === 'number') {
    void enrutador.navegar(destino)
  } else {
    void enrutador.navegar(destino)
  }
}
const Sonda = () => {
  const location = useLocation()
  const navigate = useNavigate()
  useEffect(() => {
    enrutador.navegar = navigate
  }, [navigate])
  return <output data-testid="url">{location.pathname + location.search}</output>
}

const renderConsulta = (ruta = '/seguimiento') =>
  render(
    <MemoryRouter initialEntries={[ruta]}>
      <AuthProvider>
        <Sonda />
        <Routes>
          <Route path="/seguimiento" element={<ConsultaPage />} />
          <Route path="/otra" element={<p>Otra página</p>} />
        </Routes>
      </AuthProvider>
    </MemoryRouter>
  )

/** Envía el formulario (equivale a pulsar Enter): permite una búsqueda nueva mientras otra está en curso. */
const buscar = (valor: string) => {
  const campo = screen.getByRole('searchbox')
  fireEvent.change(campo, { target: { value: valor } })
  fireEvent.submit(campo.closest('form')!)
}

const url = () => screen.getByTestId('url').textContent
const muestra = (id: number) => screen.queryAllByText(numero(id)).length > 0
const estadoCarga = () => screen.queryByText('Consultando expediente...')
/** Vacía las microtareas pendientes (respuestas ya resueltas) sin temporizadores. */
const asentar = () => act(async () => {})

/** Servicios de reportes controlados por expediente: cada llamada crea una promesa diferida. */
const controlarReportes = () => {
  const resumenes = new Map<number, Deferred<ExpedienteResumen>[]>()
  const historiales = new Map<number, Deferred<ExpedienteTimeline>[]>()
  const resumenSpy = vi.spyOn(reportsService, 'getResumen').mockImplementation((id) => {
    const d = deferred<ExpedienteResumen>()
    resumenes.set(id, [...(resumenes.get(id) ?? []), d])
    return d.promise
  })
  const timelineSpy = vi.spyOn(reportsService, 'getTimeline').mockImplementation((id) => {
    const d = deferred<ExpedienteTimeline>()
    historiales.set(id, [...(historiales.get(id) ?? []), d])
    return d.promise
  })
  const ultima = <T,>(mapa: Map<number, Deferred<T>[]>, id: number) => {
    const lista = mapa.get(id)
    if (!lista?.length) throw new Error(`No hay consulta pendiente para ${id}`)
    return lista[lista.length - 1]
  }
  const responder = async (id: number) => {
    await act(async () => {
      ultima(resumenes, id).resolve(resumen(id))
      ultima(historiales, id).resolve(timeline(id))
    })
  }
  const fallar = async (id: number, err: unknown) => {
    await act(async () => {
      ultima(resumenes, id).reject(err)
      ultima(historiales, id).resolve(timeline(id))
    })
  }
  return { resumenSpy, timelineSpy, responder, fallar }
}

const idsLlamados = (spy: { mock: { calls: unknown[][] } }) => spy.mock.calls.map((c) => c[0])

describe('TASK-111 (C1): consulta de expedientes sin duplicados ni respuestas obsoletas', () => {
  beforeEach(() => {
    sessionStorage.clear()
  })

  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('1. una búsqueda por ID genera exactamente una llamada a resumen y una a historial', async () => {
    mockPersonalConsulta()
    const { resumenSpy, timelineSpy, responder } = controlarReportes()

    renderConsulta()
    buscar('11')
    await asentar()
    expect(url()).toBe('/seguimiento?expedienteId=11')
    await responder(11)
    await asentar()

    expect(muestra(11)).toBe(true)
    expect(idsLlamados(resumenSpy)).toEqual([11])
    expect(idsLlamados(timelineSpy)).toEqual([11])
    // Se propaga la señal de cancelación a los servicios.
    expect(resumenSpy.mock.calls[0][1]).toBeInstanceOf(AbortSignal)
    expect(timelineSpy.mock.calls[0][1]).toBeInstanceOf(AbortSignal)
    expect(estadoCarga()).not.toBeInTheDocument()
  })

  it('2. una búsqueda por número resuelve el expediente una vez y no duplica resumen ni historial', async () => {
    mockPersonalConsulta()
    const { resumenSpy, timelineSpy, responder } = controlarReportes()
    const numeroSpy = vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(expedienteJudicial(33))

    renderConsulta()
    buscar(numero(33))
    await asentar()
    expect(url()).toBe('/seguimiento?expedienteId=33')
    await responder(33)
    await asentar()

    expect(muestra(33)).toBe(true)
    expect(numeroSpy).toHaveBeenCalledTimes(1)
    expect(numeroSpy.mock.calls[0][0]).toBe(numero(33))
    expect(numeroSpy.mock.calls[0][1]).toBeInstanceOf(AbortSignal)
    expect(idsLlamados(resumenSpy)).toEqual([33])
    expect(idsLlamados(timelineSpy)).toEqual([33])
  })

  it('3-5. 11 lento y luego 22: se muestra 22 y la respuesta tardía de 11 no cambia datos ni URL', async () => {
    mockPersonalConsulta()
    const { resumenSpy, timelineSpy, responder } = controlarReportes()

    renderConsulta()
    buscar('11')
    await asentar()
    const senal11 = resumenSpy.mock.calls[0][1] as AbortSignal
    buscar('22')
    await asentar()
    expect(senal11.aborted).toBe(true)

    await responder(22)
    expect(muestra(22)).toBe(true)
    expect(url()).toBe('/seguimiento?expedienteId=22')

    await responder(11)
    await asentar()
    expect(muestra(22)).toBe(true)
    expect(muestra(11)).toBe(false)
    expect(url()).toBe('/seguimiento?expedienteId=22')
    expect(estadoCarga()).not.toBeInTheDocument()
    expect(idsLlamados(resumenSpy)).toEqual([11, 22])
    expect(idsLlamados(timelineSpy)).toEqual([11, 22])
  })

  it('6. la carga sigue activa para 22 aunque la petición anterior de 11 termine antes', async () => {
    mockPersonalConsulta()
    const { responder } = controlarReportes()

    renderConsulta()
    buscar('11')
    await asentar()
    buscar('22')
    await asentar()

    await responder(11)
    await asentar()
    expect(estadoCarga()).toBeInTheDocument()
    expect(muestra(11)).toBe(false)
    // El botón del buscador sigue en estado de carga (deshabilitado) mientras 22 no responde.
    expect(screen.getByRole('searchbox').closest('form')!.querySelector('button[type="submit"]')).toBeDisabled()

    await responder(22)
    expect(estadoCarga()).not.toBeInTheDocument()
    expect(muestra(22)).toBe(true)
  })

  it('7. atrás y adelante cargan el expediente que indica la URL', async () => {
    mockPersonalConsulta()
    const { resumenSpy, responder } = controlarReportes()

    renderConsulta()
    buscar('11')
    await asentar()
    await responder(11)
    buscar('22')
    await asentar()
    await responder(22)
    expect(muestra(22)).toBe(true)

    await act(async () => {
      navegar(-1)
    })
    expect(url()).toBe('/seguimiento?expedienteId=11')
    expect(estadoCarga()).toBeInTheDocument()
    expect(muestra(22)).toBe(false)
    await responder(11)
    expect(muestra(11)).toBe(true)

    await act(async () => {
      navegar(1)
    })
    expect(url()).toBe('/seguimiento?expedienteId=22')
    await responder(22)
    expect(muestra(22)).toBe(true)
    expect(muestra(11)).toBe(false)
    expect(idsLlamados(resumenSpy)).toEqual([11, 22, 11, 22])
  })

  it('8. navegar a una URL sin expedienteId limpia el resultado anterior y descarta cargas en curso', async () => {
    mockPersonalConsulta()
    const { responder } = controlarReportes()

    renderConsulta()
    buscar('11')
    await asentar()
    await responder(11)
    expect(muestra(11)).toBe(true)

    // Resultado ya mostrado: se limpia.
    await act(async () => {
      navegar('/seguimiento')
    })
    expect(muestra(11)).toBe(false)
    expect(screen.getByText('Aún no ha consultado un expediente')).toBeInTheDocument()

    // Carga en curso: su respuesta tardía no aparece.
    buscar('22')
    await asentar()
    await act(async () => {
      navegar('/seguimiento')
    })
    await responder(22)
    await asentar()
    expect(muestra(22)).toBe(false)
    expect(estadoCarga()).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getByText('Aún no ha consultado un expediente')).toBeInTheDocument()
    expect(url()).toBe('/seguimiento')
  })

  it('9. el error de una petición reemplazada no genera alertas visibles', async () => {
    mockPersonalConsulta()
    const { fallar, responder } = controlarReportes()

    renderConsulta()
    buscar('11')
    await asentar()
    buscar('22')
    await asentar()
    await responder(22)

    await fallar(11, new ApiError(500, 'Error interno'))
    await asentar()
    await fallar(11, new DOMException('La solicitud fue cancelada.', 'AbortError'))
    await asentar()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(muestra(22)).toBe(true)
  })

  it('10. el error real de la búsqueda vigente se sigue mostrando', async () => {
    mockPersonalConsulta()
    const { fallar, responder } = controlarReportes()

    renderConsulta()
    buscar('11')
    await asentar()
    await responder(11)
    buscar('22')
    await asentar()
    await fallar(22, new ApiError(404, 'Not Found'))

    expect(screen.getByRole('alert')).toHaveTextContent('No se encontró la información solicitada.')
    expect(muestra(11)).toBe(false)
    expect(muestra(22)).toBe(false)
    expect(estadoCarga()).not.toBeInTheDocument()
    expect(url()).toBe('/seguimiento?expedienteId=22')
  })

  it('11. búsqueda por número: número inexistente muestra el error sin consultar reportes ni cambiar la URL', async () => {
    mockPersonalConsulta()
    const { resumenSpy, timelineSpy } = controlarReportes()
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockRejectedValue(new ApiError(404, 'Not Found'))

    renderConsulta()
    buscar(numero(99))
    await asentar()

    expect(screen.getByRole('alert')).toHaveTextContent('No se encontró la información solicitada.')
    expect(screen.getByRole('alert')).not.toHaveTextContent(numero(99))
    expect(resumenSpy).not.toHaveBeenCalled()
    expect(timelineSpy).not.toHaveBeenCalled()
    expect(url()).toBe('/seguimiento')
  })

  it('11b. un número resuelto tarde no reemplaza una búsqueda por ID posterior', async () => {
    mockPersonalConsulta()
    const { resumenSpy, responder } = controlarReportes()
    const numeroLento = deferred<ExpedienteJudicial>()
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockReturnValue(numeroLento.promise)

    renderConsulta()
    buscar(numero(33))
    await asentar()
    buscar('22')
    await asentar()
    await responder(22)

    await act(async () => {
      numeroLento.resolve(expedienteJudicial(33))
    })
    await asentar()
    expect(url()).toBe('/seguimiento?expedienteId=22')
    expect(muestra(22)).toBe(true)
    expect(idsLlamados(resumenSpy)).toEqual([22])
  })

  it('11c. un número resuelto después de salir de la página no devuelve al usuario a la consulta', async () => {
    mockPersonalConsulta()
    const { resumenSpy } = controlarReportes()
    const numeroLento = deferred<ExpedienteJudicial>()
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockReturnValue(numeroLento.promise)

    renderConsulta()
    buscar(numero(33))
    await asentar()
    await act(async () => {
      navegar('/otra')
    })
    await act(async () => {
      numeroLento.resolve(expedienteJudicial(33))
    })
    await asentar()

    expect(url()).toBe('/otra')
    expect(screen.getByText('Otra página')).toBeInTheDocument()
    expect(resumenSpy).not.toHaveBeenCalled()
  })

  it('repetir la búsqueda del expediente mostrado vuelve a consultarlo una sola vez', async () => {
    mockPersonalConsulta()
    const { resumenSpy, timelineSpy, responder } = controlarReportes()

    renderConsulta('/seguimiento?expedienteId=11')
    await asentar()
    await responder(11)
    expect(muestra(11)).toBe(true)

    buscar('11')
    await asentar()
    expect(estadoCarga()).toBeInTheDocument()
    await responder(11)
    await asentar()

    expect(muestra(11)).toBe(true)
    expect(idsLlamados(resumenSpy)).toEqual([11, 11])
    expect(idsLlamados(timelineSpy)).toEqual([11, 11])
    expect(url()).toBe('/seguimiento?expedienteId=11')
  })

  it('un enlace directo carga el expediente una sola vez', async () => {
    mockPersonalConsulta(false)
    const { resumenSpy, timelineSpy, responder } = controlarReportes()

    renderConsulta('/seguimiento?expedienteId=44')
    await asentar()
    await responder(44)
    await asentar()

    await waitFor(() => expect(muestra(44)).toBe(true))
    expect(idsLlamados(resumenSpy)).toEqual([44])
    expect(idsLlamados(timelineSpy)).toEqual([44])
  })
})
