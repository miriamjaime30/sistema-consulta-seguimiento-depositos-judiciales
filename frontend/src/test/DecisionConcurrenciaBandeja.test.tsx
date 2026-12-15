import { afterEach, describe, expect, it, vi } from 'vitest'
import type React from 'react'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'
import { judicialService } from '../services/judicial.service'
import { ApiError, type PageResponse } from '../types/api.types'
import type { AsociacionBeneficiario, SolicitudActuacion, SolicitudCambio } from '../types/expediente.types'

/**
 * TASK-106-FIX (H9): concurrencia y consistencia de las recargas posteriores a una decisión
 * en la bandeja cuatro ojos. Todas las esperas se controlan con promesas diferidas.
 */

const diferida = <T,>() => {
  let resolve!: (v: T) => void
  let reject!: (e?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const RELACION: Record<number, number> = { 10: 50, 20: 60 }

const solicitud = (id: number, estadoSolicitud = 'PENDIENTE'): SolicitudCambio => ({
  idSolicitudCambio: id,
  idDeposito: null,
  idExpediente: 2,
  idRelacion: RELACION[id],
  idUsuarioRegistra: 'usuario-solicitante',
  idUsuarioValida: null,
  tipoCambio: 'REVOCACION_ASOCIACION',
  datosPropuestos: JSON.stringify({ motivo: `Motivo de la solicitud #${id}` }),
  estadoSolicitud,
  fechaRegistro: '2026-12-01T10:00:00Z',
})

const pagina = (items: SolicitudCambio[]): PageResponse<SolicitudCambio> => ({
  content: items,
  page: 0,
  size: 20,
  totalElements: items.length,
  totalPages: items.length ? 1 : 0,
  first: true,
  last: true,
})

/**
 * Actuación identificable en pantalla. El marcador viaja en `motivoObservacion`, que el historial
 * muestra tal cual; `accion` es un código real porque se presenta con su etiqueta institucional (TASK-108).
 */
const actuacion = (idSolicitud: number, marcador: string): SolicitudActuacion => ({
  idActuacion: idSolicitud * 100 + marcador.length,
  idSolicitudCambio: idSolicitud,
  idUsuario: 'usuario',
  accion: 'REGISTRO',
  tipoActuacion: 'REGISTRO',
  estadoAnterior: 'PENDIENTE',
  estadoNuevo: 'PENDIENTE',
  motivoObservacion: marcador,
})

const historialDe = (id: number) => [actuacion(id, `HISTORIAL_DE_${id}`)]

const asociacion = (idRelacion: number, estadoAsociacion: string): AsociacionBeneficiario => ({
  idRelacion,
  idBeneficiario: 7,
  idExpediente: 2,
  relacionExpediente: 'BENEFICIARIO_DIRECTO',
  fechaInicio: '2026-10-01T10:00:00Z',
  fechaFin: null,
  estadoAsociacion,
  autorizado: true,
  creadoEn: '2026-10-01T10:00:00Z',
})

const ASOC_ESTADO: Record<number, string> = { 50: 'REVOCADO', 60: 'ACTIVO' }

/** Mocks base: dos solicitudes pendientes, detalle e historial propios de cada una. */
const mocksBase = () => {
  const listar = vi.spyOn(judicialService, 'listarSolicitudesPendientes')
  listar.mockResolvedValueOnce(pagina([solicitud(10), solicitud(20)]))
  const detalle = vi
    .spyOn(judicialService, 'getSolicitudCambio')
    .mockImplementation(async (id) => solicitud(id))
  const asoc = vi
    .spyOn(judicialService, 'getAsociacion')
    .mockImplementation(async (idRelacion) => asociacion(idRelacion, ASOC_ESTADO[idRelacion]))
  const aprobar = vi
    .spyOn(judicialService, 'aprobarSolicitudCambio')
    .mockImplementation(async (id) => solicitud(id, 'APROBADA'))
  return { listar, detalle, asoc, aprobar }
}

const montar = (pageSize = 20) =>
  render(
    <SolicitudesValidacionPanel
      canValidate={true}
      canConsultAsociaciones={true}
      canValidateRevocations={true}
      currentUserId="usuario-validador"
      pageSize={pageSize}
    />
  )

/** Vuelve a renderizar con otro tamaño de página: provoca la reejecución del efecto de montaje. */
const reejecutarEfecto = (rerender: (ui: React.ReactElement) => void, pageSize: number) =>
  rerender(
    <SolicitudesValidacionPanel
      canValidate={true}
      canConsultAsociaciones={true}
      canValidateRevocations={true}
      currentUserId="usuario-validador"
      pageSize={pageSize}
    />
  )

const paginaEn = (
  items: SolicitudCambio[],
  page: number,
  size: number,
  totalElements: number
): PageResponse<SolicitudCambio> => {
  const totalPages = totalElements === 0 ? 0 : Math.ceil(totalElements / size)
  return { content: items, page, size, totalElements, totalPages, first: page === 0, last: page >= totalPages - 1 }
}

const abrirDetalle = async (id: number) => {
  fireEvent.click(await screen.findByRole('button', { name: new RegExp(`Revisar solicitud #${id}`) }))
  await screen.findByRole('heading', { name: new RegExp(`Detalle de Solicitud #${id}`) })
}

/** Abre una solicitud por su ID (ya no está en la bandeja si fue resuelta). */
const abrirPorId = async (id: number) => {
  const campo = screen.getByLabelText(/ID de Solicitud de Cambio/i)
  fireEvent.change(campo, { target: { value: String(id) } })
  fireEvent.submit(campo.closest('form') as HTMLFormElement)
  await screen.findByRole('heading', { name: new RegExp(`Detalle de Solicitud #${id}`) })
}

const abrirConfirmacionAprobar = async (id: number) => {
  await abrirDetalle(id)
  fireEvent.click(screen.getByRole('button', { name: new RegExp(`Aprobar solicitud #${id}`) }))
  return screen.getByRole('button', { name: /Confirmar aprobación/i })
}

const EXITO_10 = /Solicitud #10 .*aprobada/i
const AVISO_HISTORIAL = 'La decisión se registró, pero no se pudo actualizar el historial de actuaciones.'
const AVISO_ASOCIACION = /No se pudo actualizar el estado de la asociación vinculada #50 después de la decisión/

/** El detalle mostrado pertenece solo a #20: título, historial y asociación. */
const esperarDetalleExclusivoDe20 = () => {
  expect(screen.getByRole('heading', { name: /Detalle de Solicitud #20/ })).toBeInTheDocument()
  expect(screen.getByText(/HISTORIAL_DE_20/)).toBeInTheDocument()
  expect(screen.getByText(/Estado actual de la Asociación #60/)).toBeInTheDocument()
  expect(screen.queryByText(/HISTORIAL_DE_10/)).not.toBeInTheDocument()
  expect(screen.queryByText(/Asociación #50/)).not.toBeInTheDocument()
  expect(screen.queryByText(/no se pudo actualizar/i)).not.toBeInTheDocument()
  expect(screen.queryByText(EXITO_10)).not.toBeInTheDocument()
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('TASK-106-FIX (H9-1): las recargas posteriores a una decisión no mezclan solicitudes', () => {
  it.each([
    ['termina bien', (d: ReturnType<typeof diferida<SolicitudActuacion[]>>) => d.resolve(historialDe(10))],
    ['falla', (d: ReturnType<typeof diferida<SolicitudActuacion[]>>) => d.reject(new ApiError(503, 'detalle técnico'))],
  ])(
    'R1: abrir #20 mientras el historial posterior de #10 está pendiente; la respuesta tardía %s y no altera #20',
    async (_caso, terminar) => {
      const { listar, asoc } = mocksBase()
      listar.mockResolvedValueOnce(pagina([solicitud(20)]))
      const historialPosterior = diferida<SolicitudActuacion[]>()
      const senales: (AbortSignal | undefined)[] = []
      let llamadas10 = 0
      vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id, signal) => {
        if (id === 10 && ++llamadas10 === 2) {
          senales.push(signal)
          return historialPosterior.promise
        }
        return historialDe(id)
      })

      montar()
      fireEvent.click(await abrirConfirmacionAprobar(10))
      await screen.findByText(EXITO_10)
      await waitFor(() => expect(llamadas10).toBe(2))
      expect(senales[0]).toBeDefined()
      expect(senales[0]?.aborted).toBe(false)

      // Se abre #20 mientras la recarga de #10 sigue pendiente: la recarga queda cancelada.
      await abrirDetalle(20)
      await screen.findByText(/HISTORIAL_DE_20/)
      await screen.findByText(/Estado actual de la Asociación #60/)
      expect(senales[0]?.aborted).toBe(true)

      await act(async () => {
        terminar(historialPosterior)
        await historialPosterior.promise.catch(() => undefined)
      })

      esperarDetalleExclusivoDe20()
      // La asociación de #10 no se vuelve a consultar después de la decisión.
      expect(asoc.mock.calls.filter(([idRelacion]) => idRelacion === 50)).toHaveLength(1)

      // Recuperación: al volver a abrir #10 se muestran sus propios datos.
      await abrirPorId(10)
      await screen.findByText(/HISTORIAL_DE_10/)
      await screen.findByText(/Estado actual de la Asociación #50/)
      expect(screen.queryByText(/HISTORIAL_DE_20/)).not.toBeInTheDocument()
    }
  )

  it('R1: la consulta tardía de la asociación de #10 tampoco altera el detalle de #20', async () => {
    const { listar } = mocksBase()
    listar.mockResolvedValueOnce(pagina([solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    const asocPosterior = diferida<AsociacionBeneficiario>()
    let llamadas50 = 0
    let senal50: AbortSignal | undefined
    vi.spyOn(judicialService, 'getAsociacion').mockImplementation(async (idRelacion, signal) => {
      if (idRelacion === 50 && ++llamadas50 === 2) {
        senal50 = signal
        return asocPosterior.promise
      }
      return asociacion(idRelacion, ASOC_ESTADO[idRelacion])
    })

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await waitFor(() => expect(llamadas50).toBe(2))

    await abrirDetalle(20)
    await screen.findByText(/Estado actual de la Asociación #60/)
    expect(senal50?.aborted).toBe(true)

    await act(async () => {
      asocPosterior.resolve(asociacion(50, 'REVOCADO'))
      await asocPosterior.promise
    })
    esperarDetalleExclusivoDe20()
  })

  it('R1b: abrir #20 con la búsqueda por ID durante la recarga de la bandeja no aplica datos de #10', async () => {
    const { listar, asoc } = mocksBase()
    const recargaBandeja = diferida<PageResponse<SolicitudCambio>>()
    listar.mockReturnValueOnce(recargaBandeja.promise)
    const actuaciones = vi
      .spyOn(judicialService, 'getActuacionesSolicitud')
      .mockImplementation(async (id) => historialDe(id))

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await screen.findByText(/Cargando solicitudes pendientes/)

    const campo = screen.getByLabelText(/ID de Solicitud de Cambio/i)
    fireEvent.change(campo, { target: { value: '20' } })
    fireEvent.submit(campo.closest('form') as HTMLFormElement)
    await screen.findByRole('heading', { name: /Detalle de Solicitud #20/ })
    await screen.findByText(/HISTORIAL_DE_20/)
    await screen.findByText(/Estado actual de la Asociación #60/)

    await act(async () => {
      recargaBandeja.resolve(pagina([solicitud(20)]))
      await recargaBandeja.promise
    })
    await waitFor(() => expect(screen.queryByText(/Cargando solicitudes pendientes/)).not.toBeInTheDocument())

    esperarDetalleExclusivoDe20()
    // El detalle cambió antes de las recargas secundarias: no se consultan los datos de #10.
    expect(actuaciones.mock.calls.filter(([id]) => id === 10)).toHaveLength(1)
    expect(asoc.mock.calls.filter(([idRelacion]) => idRelacion === 50)).toHaveLength(1)
  })

  it('cerrar el detalle con recargas pendientes las cancela y no reabre datos de #10', async () => {
    mocksBase().listar.mockResolvedValueOnce(pagina([solicitud(20)]))
    const historialPosterior = diferida<SolicitudActuacion[]>()
    let senal: AbortSignal | undefined
    let llamadas10 = 0
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id, signal) => {
      if (id === 10 && ++llamadas10 === 2) {
        senal = signal
        return historialPosterior.promise
      }
      return historialDe(id)
    })

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await waitFor(() => expect(llamadas10).toBe(2))

    fireEvent.click(screen.getByRole('button', { name: 'Cerrar detalle' }))
    await waitFor(() =>
      expect(screen.queryByRole('heading', { name: /Detalle de Solicitud #10/ })).not.toBeInTheDocument()
    )
    expect(senal?.aborted).toBe(true)

    await act(async () => {
      historialPosterior.reject(new ApiError(503, 'detalle técnico'))
      await historialPosterior.promise.catch(() => undefined)
    })
    expect(screen.queryByRole('heading', { name: /Detalle de Solicitud/ })).not.toBeInTheDocument()
    expect(screen.queryByText(/no se pudo actualizar/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/HISTORIAL_DE_10/)).not.toBeInTheDocument()
  })

  it('desmontar durante las recargas cancela la consulta pendiente y no lanza otras', async () => {
    const { listar, asoc } = mocksBase()
    listar.mockResolvedValueOnce(pagina([solicitud(20)]))
    const historialPosterior = diferida<SolicitudActuacion[]>()
    let senal: AbortSignal | undefined
    let llamadas10 = 0
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id, signal) => {
      if (id === 10 && ++llamadas10 === 2) {
        senal = signal
        return historialPosterior.promise
      }
      return historialDe(id)
    })
    const errores = vi.spyOn(console, 'error').mockImplementation(() => undefined)

    const { unmount } = montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await waitFor(() => expect(llamadas10).toBe(2))
    const consultasAsociacion = asoc.mock.calls.length

    unmount()
    expect(senal?.aborted).toBe(true)
    await act(async () => {
      historialPosterior.resolve(historialDe(10))
      await historialPosterior.promise
    })
    expect(asoc.mock.calls.length).toBe(consultasAsociacion)
    expect(errores.mock.calls.filter(([m]) => !String(m).includes('<search>'))).toHaveLength(0)
  })
})

describe('TASK-106-FIX (H9-2): bloqueo síncrono de la confirmación', () => {
  it('R2: dos confirmaciones en el mismo lote envían una sola decisión y no muestran mensajes contradictorios', async () => {
    const { listar } = mocksBase()
    listar.mockResolvedValueOnce(pagina([solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    const pendiente = diferida<SolicitudCambio>()
    const aprobar = vi
      .spyOn(judicialService, 'aprobarSolicitudCambio')
      .mockReturnValueOnce(pendiente.promise)
      .mockRejectedValueOnce(new ApiError(409, 'detalle técnico', { status: 409, detail: 'detalle técnico' }))

    montar()
    const confirmar = await abrirConfirmacionAprobar(10)
    expect(confirmar).not.toBeDisabled()
    act(() => {
      confirmar.click()
      confirmar.click()
    })
    expect(aprobar).toHaveBeenCalledTimes(1)
    expect(aprobar).toHaveBeenNthCalledWith(1, 10)

    await act(async () => {
      pendiente.resolve(solicitud(10, 'APROBADA'))
      await pendiente.promise
    })
    await screen.findByText(EXITO_10)
    await waitFor(() => expect(screen.queryByText(/Cargando solicitudes pendientes/)).not.toBeInTheDocument())
    expect(aprobar).toHaveBeenCalledTimes(1)
    expect(screen.queryByText('No se pudo registrar la decisión')).not.toBeInTheDocument()
    expect(document.body).not.toHaveTextContent('detalle técnico')
  })

  it('el bloqueo se libera tras un error de la decisión y permite un nuevo intento legítimo', async () => {
    const { listar } = mocksBase()
    listar.mockResolvedValueOnce(pagina([solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    const primera = diferida<SolicitudCambio>()
    const aprobar = vi
      .spyOn(judicialService, 'aprobarSolicitudCambio')
      .mockReturnValueOnce(primera.promise)
      .mockResolvedValueOnce(solicitud(10, 'APROBADA'))

    montar()
    const confirmar = await abrirConfirmacionAprobar(10)
    act(() => {
      confirmar.click()
      confirmar.click()
    })
    expect(aprobar).toHaveBeenCalledTimes(1)

    await act(async () => {
      primera.reject(new ApiError(503, 'detalle técnico'))
      await primera.promise.catch(() => undefined)
    })
    expect(await screen.findByText('No se pudo registrar la decisión')).toBeInTheDocument()
    expect(screen.queryByText(EXITO_10)).not.toBeInTheDocument()
    // Si la decisión falla, la solicitud sigue en la bandeja y no se recarga.
    expect(screen.getByRole('button', { name: /Revisar solicitud #10/ })).toBeInTheDocument()
    expect(listar).toHaveBeenCalledTimes(1)

    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #10/ }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))
    await screen.findByText(EXITO_10)
    expect(aprobar).toHaveBeenCalledTimes(2)
    expect(aprobar).toHaveBeenNthCalledWith(2, 10)
    expect(screen.queryByText('No se pudo registrar la decisión')).not.toBeInTheDocument()
  })
})

describe('TASK-106-FIX (H9-3): fallos de las recargas secundarias', () => {
  it('R3: si fallan historial y asociación, se conserva el éxito y se muestra un aviso para cada uno', async () => {
    const { listar, asoc } = mocksBase()
    listar.mockResolvedValueOnce(pagina([solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud')
      .mockResolvedValueOnce(historialDe(10))
      .mockRejectedValueOnce(new ApiError(503, 'detalle técnico del historial'))
    asoc
      .mockResolvedValueOnce(asociacion(50, 'ACTIVO'))
      .mockRejectedValueOnce(new ApiError(500, 'detalle técnico de la asociación'))

    montar()
    await abrirDetalle(10)
    await screen.findByText(/Estado actual de la Asociación #50/)
    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #10/ }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))

    expect(await screen.findByText(EXITO_10)).toBeInTheDocument()
    expect(await screen.findByText(new RegExp(AVISO_HISTORIAL))).toBeInTheDocument()
    expect(await screen.findByText(AVISO_ASOCIACION)).toBeInTheDocument()

    // El historial anterior se conserva con su aviso; el estado previo de la asociación no se muestra.
    expect(screen.getByText(/HISTORIAL_DE_10/)).toBeInTheDocument()
    expect(screen.queryByText(/Estado actual de la Asociación #50/)).not.toBeInTheDocument()
    // El fallo de actualización no se presenta como fallo de la decisión ni expone detalles técnicos.
    expect(screen.queryByText('No se pudo registrar la decisión')).not.toBeInTheDocument()
    expect(document.body).not.toHaveTextContent(/detalle técnico/)
    expect(screen.getByText(EXITO_10)).toBeInTheDocument()

    // Volver a abrir la solicitud retira los avisos y muestra la información actualizada.
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([
      ...historialDe(10),
      actuacion(10, 'APROBACION'),
    ])
    asoc.mockResolvedValue(asociacion(50, 'REVOCADO'))
    await abrirPorId(10)
    await screen.findByText(/APROBACION/)
    await screen.findByText(/Estado actual de la Asociación #50/)
    expect(screen.queryByText(new RegExp(AVISO_HISTORIAL))).not.toBeInTheDocument()
    expect(screen.queryByText(AVISO_ASOCIACION)).not.toBeInTheDocument()
  })

  it('si solo falla el historial, la asociación se actualiza y solo aparece el aviso del historial', async () => {
    const { listar, asoc } = mocksBase()
    listar.mockResolvedValueOnce(pagina([solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud')
      .mockResolvedValueOnce(historialDe(10))
      .mockRejectedValueOnce(new ApiError(503, 'detalle técnico'))
    asoc.mockResolvedValueOnce(asociacion(50, 'ACTIVO')).mockResolvedValueOnce(asociacion(50, 'REVOCADO'))

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await screen.findByText(new RegExp(AVISO_HISTORIAL))
    await waitFor(() => expect(asoc).toHaveBeenCalledTimes(2))
    expect(await screen.findByText('Revocado')).toBeInTheDocument()
    expect(screen.queryByText(AVISO_ASOCIACION)).not.toBeInTheDocument()
  })
})

describe('TASK-106-FIX (H9-4): fallo de la recarga de la bandeja', () => {
  it('R4: la solicitud resuelta no sigue disponible como pendiente; se conservan el éxito y el aviso', async () => {
    const { listar } = mocksBase()
    listar.mockRejectedValueOnce(new ApiError(503, 'detalle técnico'))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    expect(await screen.findByText(EXITO_10)).toBeInTheDocument()

    expect(
      await screen.findByText(/La solicitud #10 ya fue resuelta y se retiró de esta lista, pero no se pudo actualizar la bandeja/)
    ).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Revisar solicitud #10/ })).not.toBeInTheDocument()
    // Las demás solicitudes pendientes se conservan y el total es coherente.
    expect(screen.getByRole('button', { name: /Revisar solicitud #20/ })).toBeInTheDocument()
    expect(screen.getByText(/Mostrando 1 de 1 pendientes/)).toBeInTheDocument()
    expect(screen.getByText(EXITO_10)).toBeInTheDocument()
    expect(document.body).not.toHaveTextContent('detalle técnico')

    // Una recarga correcta posterior retira el aviso y usa los datos del servidor.
    listar.mockResolvedValueOnce(pagina([solicitud(20)]))
    fireEvent.click(screen.getByRole('button', { name: /Actualizar bandeja/ }))
    await waitFor(() => expect(screen.queryByText(/ya fue resuelta y se retiró/)).not.toBeInTheDocument())
    expect(await screen.findByRole('button', { name: /Revisar solicitud #20/ })).toBeInTheDocument()
  })

  it('si la recarga de la bandeja termina bien, se usa la respuesta del servidor sin aviso', async () => {
    const { listar } = mocksBase()
    listar.mockResolvedValueOnce(pagina([solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await waitFor(() => expect(listar).toHaveBeenCalledTimes(2))
    await waitFor(() => expect(screen.queryByRole('button', { name: /Revisar solicitud #10/ })).not.toBeInTheDocument())
    expect(screen.queryByText(/ya fue resuelta y se retiró/)).not.toBeInTheDocument()
  })
})

describe('TASK-106-FIX2 (RV-1): la vigencia de la decisión no depende de la reejecución del efecto', () => {
  it('X1: un cambio de props durante una decisión exitosa no impide mostrar el resultado', async () => {
    const { listar, aprobar } = mocksBase()
    listar.mockResolvedValue(pagina([solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    const pendiente = diferida<SolicitudCambio>()
    aprobar.mockReset().mockReturnValueOnce(pendiente.promise)

    const { rerender } = montar(20)
    fireEvent.click(await abrirConfirmacionAprobar(10))
    expect(aprobar).toHaveBeenCalledTimes(1)

    reejecutarEfecto(rerender, 21)
    await act(async () => {
      pendiente.resolve(solicitud(10, 'APROBADA'))
      await pendiente.promise
    })

    expect(await screen.findByText(EXITO_10)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Confirmar aprobación/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Aprobar solicitud #10/ })).not.toBeInTheDocument()
    expect(screen.getByRole('heading', { name: /Detalle de Solicitud #10/ })).toBeInTheDocument()
    expect(screen.queryByText('No se pudo registrar la decisión')).not.toBeInTheDocument()
    expect(aprobar).toHaveBeenCalledTimes(1)
  })

  it('X2: un cambio de props durante una decisión fallida muestra el error y cierra la confirmación', async () => {
    const { listar, aprobar } = mocksBase()
    listar.mockResolvedValue(pagina([solicitud(10), solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    const pendiente = diferida<SolicitudCambio>()
    aprobar.mockReset().mockReturnValueOnce(pendiente.promise).mockResolvedValueOnce(solicitud(10, 'APROBADA'))

    const { rerender } = montar(20)
    fireEvent.click(await abrirConfirmacionAprobar(10))
    reejecutarEfecto(rerender, 21)
    await act(async () => {
      pendiente.reject(new ApiError(422, 'detalle técnico', { status: 422, detail: 'detalle técnico' }))
      await pendiente.promise.catch(() => undefined)
    })

    expect(await screen.findByText('No se pudo registrar la decisión')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Confirmar aprobación/i })).not.toBeInTheDocument()
    expect(screen.queryByText(EXITO_10)).not.toBeInTheDocument()
    expect(document.body).not.toHaveTextContent('detalle técnico')

    // El bloqueo se liberó: un nuevo intento legítimo se envía una sola vez.
    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #10/ }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))
    expect(await screen.findByText(EXITO_10)).toBeInTheDocument()
    expect(aprobar).toHaveBeenCalledTimes(2)
  })

  it('una reejecución del efecto que interrumpe las recargas secundarias se comunica con avisos', async () => {
    const { listar } = mocksBase()
    listar.mockResolvedValue(pagina([solicitud(20)]))
    const historialPosterior = diferida<SolicitudActuacion[]>()
    let llamadas10 = 0
    let senal: AbortSignal | undefined
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id, signal) => {
      if (id === 10 && ++llamadas10 === 2) {
        senal = signal
        return historialPosterior.promise
      }
      return historialDe(id)
    })

    const { rerender } = montar(20)
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await waitFor(() => expect(llamadas10).toBe(2))

    reejecutarEfecto(rerender, 21)
    expect(senal?.aborted).toBe(true)
    await act(async () => {
      historialPosterior.resolve([...historialDe(10), actuacion(10, 'NO_DEBE_APLICARSE')])
      await historialPosterior.promise
    })

    expect(await screen.findByText(new RegExp(AVISO_HISTORIAL))).toBeInTheDocument()
    expect(await screen.findByText(AVISO_ASOCIACION)).toBeInTheDocument()
    expect(screen.queryByText(/NO_DEBE_APLICARSE/)).not.toBeInTheDocument()
    expect(screen.getByText(EXITO_10)).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: /Detalle de Solicitud #10/ })).toBeInTheDocument()
  })
})

describe('TASK-106-FIX2 (RV-2/RV-3): reconciliación de la bandeja tras fallos de recarga', () => {
  it('X3: si la recarga posterior queda anulada y la siguiente carga falla, la solicitud resuelta no reaparece', async () => {
    const { listar } = mocksBase()
    const recargaPosterior = diferida<PageResponse<SolicitudCambio>>()
    listar.mockReturnValueOnce(recargaPosterior.promise).mockRejectedValueOnce(new ApiError(503, 'detalle técnico'))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))

    const { rerender } = montar(20)
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await waitFor(() => expect(listar).toHaveBeenCalledTimes(2))

    // La reejecución del efecto anula la recarga posterior y lanza otra carga, que falla.
    reejecutarEfecto(rerender, 21)
    await waitFor(() => expect(listar).toHaveBeenCalledTimes(3))
    await act(async () => {
      recargaPosterior.resolve(pagina([solicitud(10), solicitud(20)]))
      await recargaPosterior.promise
    })

    expect(
      await screen.findByText(/La solicitud #10 ya fue resuelta y se retiró de esta lista, pero no se pudo actualizar la bandeja/)
    ).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Revisar solicitud #10/ })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Revisar solicitud #20/ })).toBeInTheDocument()
    expect(screen.getByText(/Mostrando 1 de 1 pendientes/)).toBeInTheDocument()
  })

  it('X4: una decisión por ID sobre una solicitud fuera de la página no afirma que se retiró una fila', async () => {
    const listar = vi.spyOn(judicialService, 'listarSolicitudesPendientes')
    listar
      .mockResolvedValueOnce(paginaEn([solicitud(20)], 0, 20, 40))
      .mockRejectedValueOnce(new ApiError(503, 'detalle técnico'))
    vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation(async (id) => solicitud(id))
    vi.spyOn(judicialService, 'getAsociacion').mockImplementation(async (idRelacion) =>
      asociacion(idRelacion, ASOC_ESTADO[idRelacion])
    )
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    vi.spyOn(judicialService, 'aprobarSolicitudCambio').mockImplementation(async (id) => solicitud(id, 'APROBADA'))

    montar(20)
    await screen.findByRole('button', { name: /Revisar solicitud #20/ })
    await abrirPorId(10)
    fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #10/ }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))
    await screen.findByText(EXITO_10)

    expect(
      await screen.findByText(
        /La decisión sobre la solicitud #10 quedó registrada, pero no se pudo actualizar la bandeja; la lista mostrada puede no reflejarla/
      )
    ).toBeInTheDocument()
    expect(screen.queryByText(/se retiró de esta lista/)).not.toBeInTheDocument()
    expect(screen.getByText(/Mostrando 1 de 40 pendientes/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Revisar solicitud #20/ })).toBeInTheDocument()
    expect(document.body).not.toHaveTextContent('detalle técnico')
  })

  it('una fila se descuenta una sola vez y una recarga correcta reconcilia y limpia lo pendiente', async () => {
    const { listar } = mocksBase()
    listar
      .mockRejectedValueOnce(new ApiError(503, 'x')) // recarga posterior a la decisión
      .mockRejectedValueOnce(new ApiError(503, 'x')) // «Actualizar bandeja» falla de nuevo
      .mockResolvedValueOnce(pagina([solicitud(20)])) // recarga correcta: reconcilia
      .mockRejectedValueOnce(new ApiError(503, 'x')) // fallo posterior sin pendientes
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))

    montar(20)
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await screen.findByText(/#10 ya fue resuelta y se retiró de esta lista/)
    expect(screen.getByText(/Mostrando 1 de 1 pendientes/)).toBeInTheDocument()

    const actualizar = async () => {
      fireEvent.click(screen.getByRole('button', { name: /Actualizar bandeja/ }))
      await waitFor(() => expect(screen.queryByText(/Cargando solicitudes pendientes/)).not.toBeInTheDocument())
    }

    // Segundo fallo: el total no se vuelve a descontar y el aviso se mantiene exacto.
    await actualizar()
    expect(listar).toHaveBeenCalledTimes(3)
    expect(screen.getByText(/Mostrando 1 de 1 pendientes/)).toBeInTheDocument()
    expect(screen.getByText(/#10 ya fue resuelta y se retiró de esta lista/)).toBeInTheDocument()

    // Recarga correcta: se usan los datos del servidor y desaparece el aviso.
    await actualizar()
    expect(screen.queryByText(/ya fue resuelta/)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Revisar solicitud #20/ })).toBeInTheDocument()

    // Ya reconciliada: un fallo posterior no vuelve a mencionar la solicitud #10.
    await actualizar()
    expect(listar).toHaveBeenCalledTimes(5)
    expect(screen.queryByText(/ya fue resuelta|quedó registrada/)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Revisar solicitud #10/ })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Revisar solicitud #20/ })).toBeInTheDocument()
  })

  it('una página que queda vacía conserva una paginación coherente y permite recuperar resultados', async () => {
    const listar = vi.spyOn(judicialService, 'listarSolicitudesPendientes')
    listar
      .mockResolvedValueOnce(paginaEn([solicitud(10)], 0, 1, 2))
      .mockResolvedValueOnce(paginaEn([solicitud(30)], 1, 1, 2))
      .mockRejectedValueOnce(new ApiError(503, 'x')) // recarga posterior a la decisión sobre #30
      .mockResolvedValueOnce(paginaEn([], 1, 1, 1)) // página 2 ya no existe
      .mockResolvedValueOnce(paginaEn([solicitud(10)], 0, 1, 1)) // recuperación a la última página
    vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation(async (id) => solicitud(id))
    vi.spyOn(judicialService, 'getAsociacion').mockResolvedValue(asociacion(50, 'ACTIVO'))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    vi.spyOn(judicialService, 'aprobarSolicitudCambio').mockImplementation(async (id) => solicitud(id, 'APROBADA'))

    montar(1)
    await screen.findByText('Página 1 de 2')
    fireEvent.click(screen.getByRole('button', { name: /Siguiente/ }))
    await screen.findByText('Página 2 de 2')

    fireEvent.click(await abrirConfirmacionAprobar(30))
    await screen.findByText(/Solicitud #30 .*aprobada/i)
    await screen.findByText(/#30 ya fue resuelta y se retiró de esta lista/)

    // La página visible quedó vacía: el total se ajusta y no se ofrece una página inexistente.
    expect(screen.getByText(/Mostrando 0 de 1 pendientes/)).toBeInTheDocument()
    expect(screen.queryByText(/Página 2 de/)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Revisar solicitud #30/ })).not.toBeInTheDocument()

    // Recuperación: la recarga detecta la página vacía y vuelve a la última página válida.
    fireEvent.click(screen.getByRole('button', { name: /Actualizar bandeja/ }))
    expect(await screen.findByText('Página 1 de 1')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Revisar solicitud #10/ })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Siguiente/ })).toBeDisabled()
    expect(screen.queryByText(/ya fue resuelta/)).not.toBeInTheDocument()
    expect(listar).toHaveBeenNthCalledWith(4, expect.objectContaining({ page: 1, size: 1 }))
    expect(listar).toHaveBeenNthCalledWith(5, expect.objectContaining({ page: 0, size: 1 }))
  })
})

describe('TASK-106-FIX2 (RV-1): una decisión tardía no altera otro detalle', () => {
  // En el navegador el diálogo modal impide cambiar de detalle mientras se procesa la decisión;
  // estas pruebas verifican el invariante directamente (jsdom no aplica la inercia del modal).
  it.each([
    ['termina bien', (d: ReturnType<typeof diferida<SolicitudCambio>>) => d.resolve(solicitud(10, 'APROBADA'))],
    ['falla', (d: ReturnType<typeof diferida<SolicitudCambio>>) => d.reject(new ApiError(409, 'detalle técnico'))],
  ])('si se abre #20 mientras la decisión de #10 está pendiente y %s, #20 no recibe mensajes ni confirmación', async (_caso, terminar) => {
    const { listar, aprobar } = mocksBase()
    listar.mockResolvedValue(pagina([solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    const pendiente = diferida<SolicitudCambio>()
    aprobar.mockReset().mockReturnValueOnce(pendiente.promise)

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await abrirDetalle(20)
    await screen.findByText(/HISTORIAL_DE_20/)
    // El detalle recién abierto no hereda la confirmación de #10.
    expect(screen.queryByRole('button', { name: /Confirmar aprobación/i })).not.toBeInTheDocument()

    await act(async () => {
      terminar(pendiente)
      await pendiente.promise.catch(() => undefined)
    })

    expect(screen.getByRole('heading', { name: /Detalle de Solicitud #20/ })).toBeInTheDocument()
    expect(screen.queryByText(EXITO_10)).not.toBeInTheDocument()
    expect(screen.queryByText('No se pudo registrar la decisión')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Confirmar aprobación/i })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Aprobar solicitud #20/ })).not.toBeDisabled()
    expect(screen.getByText(/HISTORIAL_DE_20/)).toBeInTheDocument()
    expect(aprobar).toHaveBeenCalledTimes(1)
  })

  it('si se cierra el detalle mientras la decisión está pendiente, la respuesta no lo vuelve a abrir', async () => {
    const { listar, aprobar } = mocksBase()
    listar.mockResolvedValue(pagina([solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    const pendiente = diferida<SolicitudCambio>()
    aprobar.mockReset().mockReturnValueOnce(pendiente.promise)

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    fireEvent.click(screen.getByRole('button', { name: 'Cerrar detalle' }))
    await act(async () => {
      pendiente.resolve(solicitud(10, 'APROBADA'))
      await pendiente.promise
    })
    await waitFor(() => expect(screen.queryByText(/Cargando solicitudes pendientes/)).not.toBeInTheDocument())

    expect(screen.queryByRole('heading', { name: /Detalle de Solicitud/ })).not.toBeInTheDocument()
    expect(screen.queryByText(EXITO_10)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Confirmar aprobación/i })).not.toBeInTheDocument()
  })
})

describe('TASK-106-FIX2 (RV-2): coherencia de la paginación y decisiones no confirmadas', () => {
  it('al retirar una fila de una página con más resultados, total y páginas se recalculan', async () => {
    const listar = vi.spyOn(judicialService, 'listarSolicitudesPendientes')
    listar
      .mockResolvedValueOnce(paginaEn([solicitud(10), solicitud(20)], 0, 2, 3))
      .mockRejectedValueOnce(new ApiError(503, 'x'))
    vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation(async (id) => solicitud(id))
    vi.spyOn(judicialService, 'getAsociacion').mockImplementation(async (idRelacion) =>
      asociacion(idRelacion, ASOC_ESTADO[idRelacion])
    )
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    vi.spyOn(judicialService, 'aprobarSolicitudCambio').mockImplementation(async (id) => solicitud(id, 'APROBADA'))

    montar(2)
    await screen.findByText('Página 1 de 2')
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(/#10 ya fue resuelta y se retiró de esta lista/)

    expect(screen.getByText(/Mostrando 1 de 2 pendientes/)).toBeInTheDocument()
    expect(screen.getByText('Página 1 de 1')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Siguiente/ })).toBeDisabled()
  })

  it('si la respuesta de la decisión sigue en PENDIENTE, la fila no se retira aunque falle la recarga', async () => {
    const { listar, aprobar } = mocksBase()
    listar.mockRejectedValueOnce(new ApiError(503, 'x'))
    aprobar.mockReset().mockResolvedValueOnce(solicitud(10, 'PENDIENTE'))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await waitFor(() => expect(listar).toHaveBeenCalledTimes(2))
    await waitFor(() => expect(screen.queryByText(/Cargando solicitudes pendientes/)).not.toBeInTheDocument())

    expect(screen.getByRole('button', { name: /Revisar solicitud #10/ })).toBeInTheDocument()
    expect(screen.getByText(/Mostrando 2 de 2 pendientes/)).toBeInTheDocument()
    expect(screen.queryByText(/ya fue resuelta|quedó registrada/)).not.toBeInTheDocument()
  })
})

describe('TASK-106-FIX2-TESTS (F1): avisos de bandeja en plural y mixtos', () => {
  /** Mocks comunes: detalle por ID, historial vacío y decisiones confirmadas. */
  const mocksDecisiones = () => {
    vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation(async (id) => solicitud(id))
    vi.spyOn(judicialService, 'getAsociacion').mockImplementation(async (idRelacion) =>
      asociacion(idRelacion, ASOC_ESTADO[idRelacion])
    )
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])
    return vi.spyOn(judicialService, 'aprobarSolicitudCambio').mockImplementation(async (id) => solicitud(id, 'APROBADA'))
  }

  const esperarBandejaEstable = () =>
    waitFor(() => expect(screen.queryByText(/Cargando solicitudes pendientes/)).not.toBeInTheDocument())

  const aprobarDesdeFila = async (id: number) => {
    fireEvent.click(await abrirConfirmacionAprobar(id))
    await screen.findByText(new RegExp(`Solicitud #${id} .*aprobada`, 'i'))
    await esperarBandejaEstable()
  }

  const aprobarPorId = async (id: number) => {
    await abrirPorId(id)
    fireEvent.click(screen.getByRole('button', { name: new RegExp(`Aprobar solicitud #${id}`) }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))
    await screen.findByText(new RegExp(`Solicitud #${id} .*aprobada`, 'i'))
    await esperarBandejaEstable()
  }

  it('tres solicitudes visibles retiradas: el aviso las enumera todas en plural', async () => {
    const aprobar = mocksDecisiones()
    const listar = vi.spyOn(judicialService, 'listarSolicitudesPendientes')
    listar
      .mockResolvedValueOnce(pagina([solicitud(10), solicitud(20), solicitud(30), solicitud(40)]))
      .mockRejectedValue(new ApiError(503, 'detalle técnico'))

    montar()
    await aprobarDesdeFila(10)
    await aprobarDesdeFila(20)
    await aprobarDesdeFila(30)

    expect(
      screen.getByText(
        'Las solicitudes #10, #20 y #30 ya fueron resueltas y se retiraron de esta lista, pero no se pudo actualizar la bandeja. ' +
          'Use «Actualizar bandeja» para recargarla.'
      )
    ).toBeInTheDocument()
    expect(screen.queryByText(/quedó registrada|quedaron registradas/)).not.toBeInTheDocument()
    for (const id of [10, 20, 30]) {
      expect(screen.queryByRole('button', { name: new RegExp(`Revisar solicitud #${id}`) })).not.toBeInTheDocument()
    }
    expect(screen.getByRole('button', { name: /Revisar solicitud #40/ })).toBeInTheDocument()
    expect(screen.getByText(/Mostrando 1 de 1 pendientes/)).toBeInTheDocument()
    expect(aprobar).toHaveBeenCalledTimes(3)
    expect(document.body).not.toHaveTextContent('detalle técnico')
  })

  it('caso mixto: una retirada y una fuera de la página se clasifican en frases distintas', async () => {
    mocksDecisiones()
    vi.spyOn(judicialService, 'listarSolicitudesPendientes')
      .mockResolvedValueOnce(paginaEn([solicitud(10), solicitud(20)], 0, 20, 30))
      .mockRejectedValue(new ApiError(503, 'x'))

    montar()
    await aprobarDesdeFila(10)
    await aprobarPorId(77)

    expect(
      screen.getByText(
        'La solicitud #10 ya fue resuelta y se retiró de esta lista, pero no se pudo actualizar la bandeja. ' +
          'La decisión sobre la solicitud #77 quedó registrada, pero no se pudo actualizar la bandeja; la lista mostrada puede no reflejarla. ' +
          'Use «Actualizar bandeja» para recargarla.'
      )
    ).toBeInTheDocument()
    // Solo se descontó la fila que estaba visible.
    expect(screen.getByText(/Mostrando 1 de 29 pendientes/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Revisar solicitud #20/ })).toBeInTheDocument()
  })

  it('varias retiradas y varias fuera de la página: ambas frases en plural, sin omitir identificadores', async () => {
    mocksDecisiones()
    vi.spyOn(judicialService, 'listarSolicitudesPendientes')
      .mockResolvedValueOnce(paginaEn([solicitud(10), solicitud(20), solicitud(30)], 0, 20, 50))
      .mockRejectedValue(new ApiError(503, 'x'))

    montar()
    await aprobarDesdeFila(10)
    await aprobarPorId(77)
    await aprobarDesdeFila(20)
    await aprobarPorId(88)

    expect(
      screen.getByText(
        'Las solicitudes #10 y #20 ya fueron resueltas y se retiraron de esta lista, pero no se pudo actualizar la bandeja. ' +
          'Las decisiones sobre las solicitudes #77 y #88 quedaron registradas, pero no se pudo actualizar la bandeja; ' +
          'la lista mostrada puede no reflejarlas. Use «Actualizar bandeja» para recargarla.'
      )
    ).toBeInTheDocument()
    expect(screen.getByText(/Mostrando 1 de 48 pendientes/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Revisar solicitud #30/ })).toBeInTheDocument()
  })
})

describe('TASK-106-FIX2-TESTS (F2): reconciliación tras una carga correcta', () => {
  const actualizarBandeja = async () => {
    fireEvent.click(screen.getByRole('button', { name: /Actualizar bandeja/ }))
    await waitFor(() => expect(screen.queryByText(/Cargando solicitudes pendientes/)).not.toBeInTheDocument())
  }

  it('fallo, recarga correcta y nuevo fallo: el aviso ya no menciona la solicitud reconciliada', async () => {
    const { listar } = mocksBase()
    listar
      .mockRejectedValueOnce(new ApiError(503, 'x')) // recarga posterior a la decisión
      .mockResolvedValueOnce(pagina([solicitud(20)])) // recarga correcta
      .mockRejectedValueOnce(new ApiError(503, 'x')) // fallo adicional
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    expect(await screen.findByText(/La solicitud #10 ya fue resuelta y se retiró de esta lista/)).toBeInTheDocument()
    expect(screen.getByText(/Mostrando 1 de 1 pendientes/)).toBeInTheDocument()

    await actualizarBandeja()
    expect(screen.queryByText(/ya fue resuelta|quedó registrada/)).not.toBeInTheDocument()

    await actualizarBandeja()
    expect(listar).toHaveBeenCalledTimes(4)
    expect(screen.queryByText(/ya fue resuelta|quedó registrada/)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Revisar solicitud #20/ })).toBeInTheDocument()
    expect(screen.getByText(/Mostrando 1 de 1 pendientes/)).toBeInTheDocument()
  })

  it('si la propia recarga posterior a la decisión es correcta, un fallo posterior no presenta la decisión como pendiente', async () => {
    const { listar } = mocksBase()
    listar
      .mockResolvedValueOnce(pagina([solicitud(20)])) // recarga posterior correcta: reconcilia
      .mockRejectedValueOnce(new ApiError(503, 'x')) // fallo posterior
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await waitFor(() => expect(listar).toHaveBeenCalledTimes(2))
    await waitFor(() => expect(screen.queryByRole('button', { name: /Revisar solicitud #10/ })).not.toBeInTheDocument())

    await actualizarBandeja()
    expect(listar).toHaveBeenCalledTimes(3)
    // El fallo se comunica con el error de la bandeja, no con un aviso sobre la decisión ya reconciliada.
    expect(screen.getByText(/El sistema no está disponible en este momento/)).toBeInTheDocument()
    expect(screen.queryByText(/ya fue resuelta|quedó registrada/)).not.toBeInTheDocument()
    expect(screen.getByText(/Mostrando 1 de 1 pendientes/)).toBeInTheDocument()
  })
})

describe('TASK-106-FIX2-TESTS (F3): error tardío de la asociación tras cambiar de solicitud', () => {
  it('un error tardío de la asociación de #10 no borra la asociación de #20 ni muestra avisos de #10', async () => {
    const { listar, asoc } = mocksBase()
    listar.mockResolvedValueOnce(pagina([solicitud(20)]))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockImplementation(async (id) => historialDe(id))
    const asocPosterior = diferida<AsociacionBeneficiario>()
    let llamadas50 = 0
    let senal50: AbortSignal | undefined
    asoc.mockImplementation(async (idRelacion, signal) => {
      if (idRelacion === 50 && ++llamadas50 === 2) {
        senal50 = signal
        return asocPosterior.promise
      }
      return asociacion(idRelacion, ASOC_ESTADO[idRelacion])
    })

    montar()
    fireEvent.click(await abrirConfirmacionAprobar(10))
    await screen.findByText(EXITO_10)
    await waitFor(() => expect(llamadas50).toBe(2))

    await abrirDetalle(20)
    await screen.findByText(/HISTORIAL_DE_20/)
    await screen.findByText(/Estado actual de la Asociación #60/)
    expect(senal50?.aborted).toBe(true)

    await act(async () => {
      asocPosterior.reject(new ApiError(503, 'detalle técnico'))
      await asocPosterior.promise.catch(() => undefined)
    })

    esperarDetalleExclusivoDe20()
    expect(screen.getByText('Activo')).toBeInTheDocument()
    expect(screen.queryByText(AVISO_ASOCIACION)).not.toBeInTheDocument()
    expect(document.body).not.toHaveTextContent('detalle técnico')
  })
})
