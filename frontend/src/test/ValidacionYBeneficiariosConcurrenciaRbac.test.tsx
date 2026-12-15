import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen } from '@testing-library/react'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { judicialService } from '../services/judicial.service'
import { ApiError, type PageResponse } from '../types/api.types'
import type { DepositoJudicial } from '../types/deposito.types'
import type { SolicitudCambio } from '../types/expediente.types'

interface Deferred<T> {
  promise: Promise<T>
  resolve: (value: T) => void
  reject: (reason?: unknown) => void
}

const deferred = <T,>(): Deferred<T> => {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const terminar = async <T,>(
  d: Deferred<T>,
  outcome: { valor: T } | { error: unknown }
) => {
  await act(async () => {
    if ('valor' in outcome) {
      d.resolve(outcome.valor)
    } else {
      d.reject(outcome.error)
    }
    await Promise.resolve()
    await Promise.resolve()
  })
}

const makeSolicitud = (
  id: number,
  idUsuarioRegistra: string = 'user-solicitante'
): SolicitudCambio => ({
  idSolicitudCambio: id,
  idDeposito: null,
  idExpediente: 2,
  idRelacion: 50,
  idUsuarioRegistra,
  tipoCambio: 'REVOCACION_ASOCIACION',
  datosPropuestos: JSON.stringify({ motivo: `Motivo solicitud #${id}` }),
  estadoSolicitud: 'PENDIENTE',
  fechaRegistro: '2026-12-01T10:00:00Z',
})

const makePage = (items: SolicitudCambio[]): PageResponse<SolicitudCambio> => ({
  content: items,
  page: 0,
  size: 20,
  totalElements: items.length,
  totalPages: 1,
  first: true,
  last: true,
})

const makeDeposito = (id: number, numero: string): DepositoJudicial => ({
  idDeposito: id,
  idExpediente: 2,
  idBeneficiario: 7,
  numeroDeposito: numero,
  depositante: 'BANCO',
  moneda: 'PEN',
  monto: 300,
  estadoDeposito: 'PENDIENTE_PROVEIDO',
  fechaEmision: '2026-12-01T10:00:00Z',
  versionControl: 0,
  creadoEn: '2026-12-01T10:00:00Z',
  actualizadoEn: '2026-12-01T10:00:00Z',
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('TASK-98 (Bloque 6): SolicitudesValidacionPanel — Concurrencia y RBAC', () => {
  it('1-3. dos consultas de detalle consecutivas: respuesta o error tardío de la anterior no sobrescribe la actual', async () => {
    vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(
      makePage([makeSolicitud(10), makeSolicitud(20)])
    )
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])

    const d10 = deferred<SolicitudCambio>()
    const d20 = deferred<SolicitudCambio>()
    const signals: (AbortSignal | undefined)[] = []

    vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation((id, signal) => {
      signals.push(signal)
      return id === 10 ? d10.promise : d20.promise
    })

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        canValidateRevocations={true}
        canConsultDeposito={true}
      />
    )

    fireEvent.click(await screen.findByRole('button', { name: /Revisar solicitud #10/i }))
    expect(signals[0]?.aborted).toBe(false)

    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #20/i }))
    expect(signals[0]?.aborted).toBe(true)
    expect(signals[1]?.aborted).toBe(false)

    // #20 termina con éxito
    await terminar(d20, { valor: makeSolicitud(20) })
    expect(await screen.findByText(/Detalle de Solicitud #20/i)).toBeInTheDocument()

    // #10 termina tardíamente con éxito: no debe sobrescribir #20
    await terminar(d10, { valor: makeSolicitud(10) })
    expect(screen.getByText(/Detalle de Solicitud #20/i)).toBeInTheDocument()
    expect(screen.queryByText(/Detalle de Solicitud #10/i)).not.toBeInTheDocument()

    // Ahora probar error tardío de una solicitud anterior (#10) frente a #20
    const d10Err = deferred<SolicitudCambio>()
    const d20Ok = deferred<SolicitudCambio>()
    vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation((id) =>
      id === 10 ? d10Err.promise : d20Ok.promise
    )

    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #10/i }))
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #20/i }))
    await terminar(d20Ok, { valor: makeSolicitud(20) })
    await terminar(d10Err, { error: new ApiError(404, 'No encontrada') })

    expect(screen.getByText(/Detalle de Solicitud #20/i)).toBeInTheDocument()
    expect(screen.queryByText(/No encontrada/i)).not.toBeInTheDocument()
  })

  it('4-5. cancela la consulta de detalle al cerrar el detalle y al desmontar', async () => {
    vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(makePage([makeSolicitud(10)]))
    const signals: (AbortSignal | undefined)[] = []
    vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation((_id, signal) => {
      signals.push(signal)
      return new Promise<SolicitudCambio>(() => {})
    })

    const view = render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        canValidateRevocations={true}
        canConsultDeposito={true}
      />
    )

    fireEvent.click(await screen.findByRole('button', { name: /Revisar solicitud #10/i }))
    expect(signals[0]?.aborted).toBe(false)

    fireEvent.click(screen.getByRole('button', { name: /Cerrar detalle/i }))
    expect(signals[0]?.aborted).toBe(true)
    expect(screen.queryByText(/Cargando detalle actualizado/i)).not.toBeInTheDocument()

    // Iniciar de nuevo y desmontar
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #10/i }))
    expect(signals[1]?.aborted).toBe(false)
    view.unmount()
    expect(signals[1]?.aborted).toBe(true)
  })

  it('6. búsqueda de historial por número de depósito cancela e invalida al editar y ante respuestas fuera de orden', async () => {
    vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(makePage([]))
    const depA = deferred<DepositoJudicial>()
    const depB = deferred<DepositoJudicial>()
    const signals: (AbortSignal | undefined)[] = []

    vi.spyOn(judicialService, 'getDepositoByNumero').mockImplementation((num, signal) => {
      signals.push(signal)
      return num === 'DEP-A' ? depA.promise : depB.promise
    })
    vi.spyOn(judicialService, 'getSolicitudesByDeposito').mockResolvedValue([makeSolicitud(88)])

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        canValidateRevocations={true}
        canConsultDeposito={true}
      />
    )

    const input = await screen.findByLabelText(/Número de Depósito \(Historial de Solicitudes\)/i)
    fireEvent.change(input, { target: { value: 'DEP-A' } })
    fireEvent.click(screen.getByRole('button', { name: /Buscar por N° Depósito/i }))
    expect(signals[0]?.aborted).toBe(false)

    // Editar criterio mientras DEP-A está en curso aborta DEP-A
    fireEvent.change(input, { target: { value: 'DEP-B' } })
    expect(signals[0]?.aborted).toBe(true)

    fireEvent.click(screen.getByRole('button', { name: /Buscar por N° Depósito/i }))
    await terminar(depB, { valor: makeDeposito(2, 'DEP-B') })
    expect(await screen.findByTestId('bandeja-deposito-lookup-result')).toHaveTextContent('DEP-B')

    // Respuesta tardía de DEP-A no sobrescribe DEP-B
    await terminar(depA, { valor: makeDeposito(1, 'DEP-A') })
    expect(screen.getByTestId('bandeja-deposito-lookup-result')).toHaveTextContent('DEP-B')
    expect(screen.queryByText('DEP-A')).not.toBeInTheDocument()

    // Editar criterio limpia resultado previo
    fireEvent.change(input, { target: { value: 'DEP-C' } })
    expect(screen.queryByTestId('bandeja-deposito-lookup-result')).not.toBeInTheDocument()
  })

  it('7. RBAC y cuatro ojos: oculta acciones sin permisos y bloquea autoaprobación', async () => {
    // Sin permiso de validación
    const { unmount } = render(
      <SolicitudesValidacionPanel
        canValidate={false}
        canConsultAsociaciones={false}
        canConsultDeposito={false}
      />
    )
    expect(screen.getByText(/Su cuenta no tiene autorización para validar solicitudes de cambio/i)).toBeInTheDocument()
    expect(screen.queryByText(/ASOCIACION_REVOCAR_VALIDAR/)).not.toBeInTheDocument()
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
    unmount()

    // Con canValidate pero sin canConsultDeposito: oculta búsqueda por depósito; mantiene cuatro ojos
    vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(
      makePage([makeSolicitud(15, 'uuid-validador')])
    )
    vi.spyOn(judicialService, 'getSolicitudCambio').mockResolvedValue(makeSolicitud(15, 'uuid-validador'))
    vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])

    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canConsultAsociaciones={false}
        canValidateRevocations={true}
        canConsultDeposito={false}
        currentUserId="uuid-validador"
      />
    )

    expect(screen.queryByLabelText(/Número de Depósito \(Historial de Solicitudes\)/i)).not.toBeInTheDocument()
    fireEvent.click(await screen.findByRole('button', { name: /Revisar solicitud #15/i }))
    expect(await screen.findByText(/Detalle de Solicitud #15/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Aprobar solicitud #15/i })).toBeDisabled()
  })
})

describe('TASK-98 (Bloque 6): BeneficiariosPanel — Búsqueda de depósito, invalidación y RBAC', () => {
  it('8-10. cancela búsqueda de depósito al editar o desmontar y descarta respuestas fuera de orden', async () => {
    const depA = deferred<DepositoJudicial>()
    const depB = deferred<DepositoJudicial>()
    const signals: (AbortSignal | undefined)[] = []

    vi.spyOn(judicialService, 'getDepositoByNumero').mockImplementation((num, signal) => {
      signals.push(signal)
      return num === 'DEP-A' ? depA.promise : depB.promise
    })

    const view = render(
      <BeneficiariosPanel
        canRegister={true}
        canConsultBeneficiario={true}
        canConsultExpediente={true}
        canConsultDeposito={true}
      />
    )

    const input = screen.getByLabelText(/^Número de Depósito/i)
    fireEvent.change(input, { target: { value: 'DEP-A' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))
    expect(signals[0]?.aborted).toBe(false)

    // Editar cancela DEP-A
    fireEvent.change(input, { target: { value: 'DEP-B' } })
    expect(signals[0]?.aborted).toBe(true)

    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))
    await terminar(depB, { valor: makeDeposito(202, 'DEP-B') })
    expect(await screen.findByTestId('beneficiarios-deposito-preview')).toHaveTextContent('DEP-B')

    // Respuesta tardía de DEP-A no sobrescribe DEP-B
    await terminar(depA, { valor: makeDeposito(101, 'DEP-A') })
    expect(screen.getByTestId('beneficiarios-deposito-preview')).toHaveTextContent('DEP-B')
    expect(screen.queryByText('DEP-A')).not.toBeInTheDocument()

    // Editar limpia vista previa previa e inicia otra consulta que se aborta al desmontar
    fireEvent.change(input, { target: { value: 'DEP-C' } })
    expect(screen.queryByTestId('beneficiarios-deposito-preview')).not.toBeInTheDocument()

    vi.spyOn(judicialService, 'getDepositoByNumero').mockImplementationOnce((_n, s) => {
      signals.push(s)
      return new Promise<DepositoJudicial>(() => {})
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))
    expect(signals[2]?.aborted).toBe(false)
    view.unmount()
    expect(signals[2]?.aborted).toBe(true)
  })

  it('11. RBAC en BeneficiariosPanel: oculta secciones según permisos y protege DNI', () => {
    const { unmount } = render(
      <BeneficiariosPanel
        canRegister={false}
        canConsultBeneficiario={false}
        canConsultExpediente={false}
        canConsultDeposito={false}
      />
    )
    expect(screen.queryByRole('button', { name: /Registrar Beneficiario/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Crear Asociación/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Consultar Depósito/i })).not.toBeInTheDocument()
    unmount()

    render(
      <BeneficiariosPanel
        canRegister={true}
        canConsultBeneficiario={true}
        canConsultExpediente={true}
        canConsultDeposito={true}
      />
    )
    // TASK-UX-03 (F): visible, pero deshabilitado hasta que el formulario sea válido.
    expect(screen.getByRole('button', { name: /Registrar Beneficiario/i })).toBeDisabled()
    expect(screen.getByRole('button', { name: /Crear Asociación/i })).toBeEnabled()
    expect(screen.getByRole('button', { name: /Consultar Depósito/i })).toBeEnabled()
  })
})
