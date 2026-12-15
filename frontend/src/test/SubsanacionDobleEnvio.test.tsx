import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, act } from '@testing-library/react'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { judicialService } from '../services/judicial.service'
import { ApiError } from '../types/api.types'
import type { AsociacionBeneficiario, SolicitudCambio } from '../types/expediente.types'

/** TASK-UX-03 (B): la búsqueda por N° de expediente es el modo inicial; el código interno se elige explícitamente. */
const elegirModoIdExpediente = () => {
  const radio = screen.queryByLabelText(/Por ID de Expediente/i) as HTMLInputElement | null
  if (radio && !radio.checked) fireEvent.click(radio)
}

/**
 * TASK-103-CLEANUP: dos confirmaciones de subsanación disparadas antes del siguiente renderizado
 * (cuando el botón todavía no está deshabilitado por `submittingSub`) producen una sola llamada.
 */

const SOLICITANTE = '11111111-1111-4111-8111-111111111111'

const ASOCIACION: AsociacionBeneficiario = {
  idRelacion: 5,
  idBeneficiario: 12,
  idExpediente: 20,
  relacionExpediente: 'BENEFICIARIO_DIRECTO',
  fechaInicio: '2026-10-01T10:00:00Z',
  fechaFin: null,
  estadoAsociacion: 'ACTIVO',
  autorizado: true,
  creadoEn: '2026-10-01T10:00:00Z',
}

const observada = (idSolicitudCambio: number): SolicitudCambio => ({
  idSolicitudCambio,
  idDeposito: null,
  idExpediente: 20,
  idRelacion: 5,
  idUsuarioRegistra: SOLICITANTE,
  idUsuarioValida: null,
  tipoCambio: 'REVOCACION_ASOCIACION',
  datosPropuestos: '{"accion":"REVOCACION_ASOCIACION","motivo":"Mandato judicial"}',
  estadoSolicitud: 'OBSERVADA',
  fechaRegistro: '2026-11-25T10:30:00Z',
  fechaValidacion: null,
  motivoObservacion: 'Falta sustento',
})

/** Promesa controlable desde la prueba para mantener pendiente la primera operación. */
const diferida = <T,>() => {
  let resolve!: (v: T) => void
  let reject!: (e: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const abrirConfirmacion = async (idSolicitud: number) => {
  fireEvent.click(await screen.findByRole('button', { name: new RegExp(`Subsanar solicitud #${idSolicitud}`) }))
  fireEvent.change(screen.getByLabelText(/Respuesta a la observación/i), { target: { value: 'Se adjunta sustento' } })
  fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))
  return screen.getByRole('button', { name: /Confirmar subsanación/i })
}

/** Dos clics en el mismo lote de eventos: React no vuelve a renderizar entre ambos. */
const dobleClicSimultaneo = (boton: HTMLElement) => {
  act(() => {
    boton.click()
    boton.click()
  })
}

const montar = async (historial: () => SolicitudCambio[]) => {
  vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([ASOCIACION])
  vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockImplementation(async () => historial())
  render(<AsociacionesPanel canConsult={true} canRequestRevocation={true} currentUserId={SOLICITANTE} />)
  elegirModoIdExpediente()
  fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), { target: { value: '20' } })
  fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
  await screen.findByText('#5')
  fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('TASK-103-CLEANUP: protección contra doble subsanación', () => {
  it('dos confirmaciones simultáneas envían una sola subsanación; tras un error se puede reintentar', async () => {
    await montar(() => [observada(110)])
    const primera = diferida<SolicitudCambio>()
    const subsanar = vi
      .spyOn(judicialService, 'subsanarRevocacionAsociacion')
      .mockReturnValueOnce(primera.promise)
      .mockResolvedValueOnce({ ...observada(110), estadoSolicitud: 'PENDIENTE' })

    const confirmar = await abrirConfirmacion(110)
    // El botón aún no está deshabilitado: la protección no depende del renderizado.
    expect(confirmar).not.toBeDisabled()
    dobleClicSimultaneo(confirmar)

    expect(subsanar).toHaveBeenCalledTimes(1)
    expect(subsanar).toHaveBeenNthCalledWith(1, 5, 110, { respuesta: 'Se adjunta sustento', presentaDocumento: false })
    // Mientras la primera sigue pendiente, el estado visual de carga se mantiene (mismo nodo del botón).
    expect(confirmar).toBeDisabled()
    expect(screen.queryByRole('button', { name: /Confirmar subsanación/i })).not.toBeInTheDocument()
    fireEvent.click(confirmar)
    expect(subsanar).toHaveBeenCalledTimes(1)

    // La primera termina con error: el bloqueo se libera y el mensaje se conserva.
    await act(async () => {
      primera.reject(new ApiError(422, 'detalle técnico', { status: 422, detail: 'detalle técnico' }))
    })
    expect(
      await screen.findByText(/No se pudo completar la subsanación porque no se cumplen las condiciones requeridas/)
    ).toBeInTheDocument()
    expect(subsanar).toHaveBeenCalledTimes(1)

    // Nuevo intento legítimo: se envía y se completa.
    fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))
    fireEvent.click(screen.getByRole('button', { name: /Confirmar subsanación/i }))
    expect(await screen.findByText(/Subsanación enviada — Solicitud #110/i)).toBeInTheDocument()
    expect(subsanar).toHaveBeenCalledTimes(2)
    expect(subsanar).toHaveBeenNthCalledWith(2, 5, 110, { respuesta: 'Se adjunta sustento', presentaDocumento: false })
  })

  it('mientras hay una subsanación pendiente, reenviar el formulario no abre otra confirmación ni llama al servicio', async () => {
    await montar(() => [observada(110)])
    const primera = diferida<SolicitudCambio>()
    const subsanar = vi.spyOn(judicialService, 'subsanarRevocacionAsociacion').mockReturnValueOnce(primera.promise)

    const confirmar = await abrirConfirmacion(110)
    fireEvent.click(confirmar)
    expect(subsanar).toHaveBeenCalledTimes(1)
    expect(confirmar).toBeDisabled()

    // Reenvío del formulario mientras la primera petición sigue pendiente.
    const formulario = screen.getByLabelText(/Respuesta a la observación/i).closest('form')
    expect(formulario).not.toBeNull()
    fireEvent.submit(formulario as HTMLFormElement)
    fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))

    // Sigue habiendo una sola confirmación, en carga, y una sola llamada.
    expect(document.querySelectorAll('dialog')).toHaveLength(1)
    expect(screen.getAllByText(/Confirmar subsanación — Solicitud #110/)).toHaveLength(1)
    expect(confirmar).toBeDisabled()
    expect(subsanar).toHaveBeenCalledTimes(1)
    expect(screen.queryByText(/es obligatori/i)).not.toBeInTheDocument()

    // La primera termina con éxito y el flujo se cierra correctamente.
    await act(async () => {
      primera.resolve({ ...observada(110), estadoSolicitud: 'PENDIENTE' })
    })
    expect(await screen.findByText(/Subsanación enviada — Solicitud #110/i)).toBeInTheDocument()
    expect(screen.queryByText(/Confirmar subsanación — Solicitud #110/)).not.toBeInTheDocument()
    expect(document.querySelectorAll('dialog')).toHaveLength(0)
    expect(subsanar).toHaveBeenCalledTimes(1)
    expect(subsanar).toHaveBeenNthCalledWith(1, 5, 110, { respuesta: 'Se adjunta sustento', presentaDocumento: false })
  })

  it('tras una subsanación exitosa el bloqueo se libera para otra solicitud observada', async () => {
    let historial = [observada(110), observada(111)]
    await montar(() => historial)
    const primera = diferida<SolicitudCambio>()
    const subsanar = vi
      .spyOn(judicialService, 'subsanarRevocacionAsociacion')
      .mockReturnValueOnce(primera.promise)
      .mockResolvedValueOnce({ ...observada(111), estadoSolicitud: 'PENDIENTE' })

    dobleClicSimultaneo(await abrirConfirmacion(110))
    expect(subsanar).toHaveBeenCalledTimes(1)

    historial = [{ ...observada(110), estadoSolicitud: 'PENDIENTE' }, observada(111)]
    await act(async () => {
      primera.resolve({ ...observada(110), estadoSolicitud: 'PENDIENTE' })
    })
    expect(await screen.findByText(/Subsanación enviada — Solicitud #110/i)).toBeInTheDocument()

    fireEvent.click(await abrirConfirmacion(111))
    expect(await screen.findByText(/Subsanación enviada — Solicitud #111/i)).toBeInTheDocument()
    expect(subsanar).toHaveBeenCalledTimes(2)
    expect(subsanar).toHaveBeenNthCalledWith(2, 5, 111, expect.objectContaining({ respuesta: 'Se adjunta sustento' }))
  })
})
