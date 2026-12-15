import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { judicialService } from '../services/judicial.service'
import { ApiError, type PageResponse } from '../types/api.types'
import type { DepositoJudicial } from '../types/deposito.types'
import type { AsociacionBeneficiario, SolicitudCambio } from '../types/expediente.types'
import { MENSAJE_ERROR_NO_DETERMINADO } from '../utils/erroresJudiciales'
import { MENSAJE_SESION_NO_VALIDADA, MENSAJE_SIN_CONEXION } from '../utils/etiquetasUI'

/** TASK-UX-03 (B): la búsqueda por N° de expediente es el modo inicial; el código interno se elige explícitamente. */
const elegirModoIdExpediente = () => {
  const radio = screen.queryByLabelText(/Por ID de Expediente/i) as HTMLInputElement | null
  if (radio && !radio.checked) fireEvent.click(radio)
}

/**
 * TASK-103: errores institucionales en la bandeja de solicitudes (H3) y en asociaciones (H4).
 */

/** Términos técnicos que nunca deben aparecer en una alerta. */
const PATRON_TECNICO =
  /HTTP|\b[1-5]\d{2}\b|Forbidden|Unauthorized|Internal Server Error|Failed to fetch|Network|-service|servicio judicial|servidor|backend|Exception|uk_|\b[A-Z]{3,}_[A-Z_]{3,}\b/

/** ApiError con el formato de api.client.ts y texto técnico en message, detail y title. */
const errorTecnico = (status: number) =>
  new ApiError(status, `HTTP error ${status} — judicial-service ASOCIACION_REVOCAR_VALIDAR SECRETO-BACKEND`, {
    status,
    title: 'Forbidden',
    detail: 'SolicitudDuplicadaException en judicial-service SECRETO-BACKEND',
  })

const abortError = () => new DOMException('The operation was aborted.', 'AbortError')

const expectAlertaSegura = async (esperado: string | RegExp) => {
  const nodo = await screen.findByText(esperado)
  const alerta = nodo.closest('[role="alert"]')
  expect(alerta).not.toBeNull()
  expect(alerta).not.toHaveTextContent(PATRON_TECNICO)
  expect(document.body).not.toHaveTextContent('SECRETO-BACKEND')
  expect(document.body).not.toHaveTextContent(/HTTP \d{3}|judicial-service|Acceso denegado \(/)
  return alerta as HTMLElement
}

const VALIDADOR = '22222222-2222-4222-8222-222222222222'
const SOLICITANTE = '11111111-1111-4111-8111-111111111111'

const SOLICITUD: SolicitudCambio = {
  idSolicitudCambio: 91,
  idDeposito: null,
  idExpediente: 20,
  idRelacion: 5,
  idUsuarioRegistra: SOLICITANTE,
  idUsuarioValida: null,
  tipoCambio: 'REVOCACION_ASOCIACION',
  datosPropuestos: '{"accion":"REVOCACION_ASOCIACION","motivo":"Mandato judicial"}',
  estadoSolicitud: 'PENDIENTE',
  fechaRegistro: '2026-11-25T10:30:00Z',
  fechaValidacion: null,
  motivoObservacion: null,
}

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

const DEPOSITO = { idDeposito: 101, numeroDeposito: 'DEP-2026-0001', estadoDeposito: 'PENDIENTE_PROVEIDO' } as DepositoJudicial

const pagina = (content: SolicitudCambio[]): PageResponse<SolicitudCambio> => ({
  content,
  page: 0,
  size: 20,
  totalElements: content.length,
  totalPages: 1,
  first: true,
  last: true,
})

const ESTADOS = [
  [400, 'validacion'],
  [401, 'sesion'],
  [403, 'autorizacion'],
  [404, 'inexistencia'],
  [409, 'conflicto'],
  [422, 'regla'],
  [500, /Se produjo un error en el sistema\. Inténtelo nuevamente más tarde\./],
  [503, /El sistema no está disponible en este momento/],
] as const

const esperado = (tabla: Record<string, string | RegExp>, clave: string | RegExp) =>
  typeof clave === 'string' ? tabla[clave] : clave

afterEach(() => {
  vi.restoreAllMocks()
})

// ─────────────────────────── Bandeja de solicitudes ───────────────────────────

describe('TASK-103 H3: SolicitudesValidacionPanel', () => {
  const renderBandeja = (props: Partial<React.ComponentProps<typeof SolicitudesValidacionPanel>> = {}) =>
    render(
      <SolicitudesValidacionPanel
        canValidate={true}
        canValidateRevocations={false}
        canConsultAsociaciones={false}
        canConsultDeposito={false}
        currentUserId={VALIDADOR}
        {...props}
      />
    )

  const abrirDetalle = async () => {
    await screen.findByText('#91')
    fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #91/i }))
    await screen.findByRole('heading', { name: /Detalle de Solicitud #91/i })
  }

  describe('carga de la bandeja', () => {
    const tabla = {
      validacion: /Los datos ingresados no son válidos/,
      sesion: MENSAJE_SESION_NO_VALIDADA,
      autorizacion: /Su cuenta no tiene autorización para consultar la bandeja de solicitudes\./,
      inexistencia: /No se encontró/,
      conflicto: /entra en conflicto con información ya registrada/,
      regla: /no cumple las reglas establecidas/,
    }

    it.each(ESTADOS)('estado %i muestra un mensaje institucional', async (status, clave) => {
      vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockRejectedValue(errorTecnico(status))
      renderBandeja()
      await expectAlertaSegura(esperado(tabla, clave))
    })

    it.each([
      ['estado 0', new ApiError(0, 'Failed to fetch'), MENSAJE_SIN_CONEXION],
      ['TypeError de red', new TypeError('Failed to fetch'), MENSAJE_SIN_CONEXION],
      ['error sin estado', new Error('NullPointerException'), MENSAJE_ERROR_NO_DETERMINADO],
    ])('%s no muestra el texto técnico', async (_c, error, msg) => {
      vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockRejectedValue(error)
      renderBandeja()
      await expectAlertaSegura(msg)
    })

    it('una cancelación es silenciosa', async () => {
      const spy = vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockRejectedValue(abortError())
      renderBandeja()
      await waitFor(() => expect(spy).toHaveBeenCalled())
      await waitFor(() => expect(screen.queryByText(/Cargando solicitudes pendientes/i)).not.toBeInTheDocument())
      expect(screen.queryByRole('alert', { name: /error/i })).not.toBeInTheDocument()
      expect(document.body).not.toHaveTextContent(/No se pudo|aborted/i)
    })
  })

  describe('detalle de la solicitud', () => {
    it.each([
      [404, /No se encontró la solicitud seleccionada\. Actualice la bandeja/],
      [403, /Su cuenta no tiene autorización para consultar solicitudes de cambio\./],
      [500, /Se produjo un error en el sistema/],
    ] as const)('estado %i del detalle muestra un mensaje institucional', async (status, msg) => {
      vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina([SOLICITUD]))
      vi.spyOn(judicialService, 'getSolicitudCambio').mockRejectedValue(errorTecnico(status))
      renderBandeja()
      await screen.findByText('#91')
      fireEvent.click(screen.getByRole('button', { name: /Revisar solicitud #91/i }))
      await expectAlertaSegura(msg)
    })

    it.each([
      [404, 'No se encontró la asociación vinculada #5.'],
      [503, /No se pudo cargar la asociación vinculada #5\. El sistema no está disponible/],
    ] as const)('estado %i de la asociación vinculada muestra una nota institucional', async (status, msg) => {
      vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina([SOLICITUD]))
      vi.spyOn(judicialService, 'getSolicitudCambio').mockResolvedValue(SOLICITUD)
      vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])
      vi.spyOn(judicialService, 'getAsociacion').mockRejectedValue(errorTecnico(status))
      renderBandeja({ canConsultAsociaciones: true })
      await abrirDetalle()
      const nodo = await screen.findByText(msg)
      expect(nodo).not.toHaveTextContent(PATRON_TECNICO)
      expect(document.body).not.toHaveTextContent('SECRETO-BACKEND')
    })
  })

  describe('decisión cuatro ojos', () => {
    const tabla = {
      validacion: /Los datos de la decisión no son válidos\./,
      sesion: MENSAJE_SESION_NO_VALIDADA,
      autorizacion: /Su cuenta no tiene autorización para validar solicitudes de cambio\./,
      inexistencia: /no se encontró la solicitud o alguno de los datos relacionados\./,
      conflicto: /la solicitud o la información relacionada cambió o entra en conflicto/,
      regla: /No se pudo completar la decisión porque no se cumplen las condiciones necesarias para registrarla\./,
    }

    const prepararYAprobar = async (error: unknown) => {
      vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina([SOLICITUD]))
      vi.spyOn(judicialService, 'getSolicitudCambio').mockResolvedValue(SOLICITUD)
      vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])
      const aprobar = vi.spyOn(judicialService, 'aprobarSolicitudCambio').mockRejectedValue(error)
      renderBandeja()
      await abrirDetalle()
      fireEvent.click(screen.getByRole('button', { name: /Aprobar solicitud #91/i }))
      fireEvent.click(screen.getByRole('button', { name: /Confirmar aprobación/i }))
      return aprobar
    }

    it.each(ESTADOS)('estado %i al aprobar muestra un mensaje institucional', async (status, clave) => {
      const aprobar = await prepararYAprobar(errorTecnico(status))
      const alerta = await expectAlertaSegura(esperado(tabla, clave))
      expect(alerta).toHaveTextContent('No se pudo registrar la decisión')
      expect(aprobar).toHaveBeenCalledTimes(1)
      expect(screen.queryByText(/aprobada y aplicada/i)).not.toBeInTheDocument()
      // Cuatro ojos: la solicitud sigue disponible para decidir.
      expect(screen.getByRole('button', { name: /Aprobar solicitud #91/i })).toBeInTheDocument()
    })

    it('TASK-103-FIX (O1): el 404 al decidir no se atribuye solo a la solicitud', async () => {
      await prepararYAprobar(errorTecnico(404))
      const alerta = await expectAlertaSegura(
        /No se pudo completar la decisión porque no se encontró la solicitud o alguno de los datos relacionados\./
      )
      expect(alerta).not.toHaveTextContent(/No se encontró la solicitud seleccionada/)
      expect(alerta).not.toHaveTextContent(/No se encontró (la asociación|el expediente|el beneficiario|el depósito)/)
      // La solicitud sigue disponible para una nueva decisión.
      expect(screen.getByRole('button', { name: /Aprobar solicitud #91/i })).toBeInTheDocument()
    })

    it('TASK-103-CLEANUP-FIX: el 422 al decidir no se atribuye a cuatro ojos, al estado ni al depósito', async () => {
      await prepararYAprobar(errorTecnico(422))
      const alerta = await expectAlertaSegura(/no se cumplen las condiciones necesarias para registrarla/)
      expect(alerta).not.toHaveTextContent(
        /cuatro ojos|estado actual de la solicitud|depósito|versión|financier|terminal|autoaprobación/i
      )
      expect(screen.getByRole('button', { name: /Aprobar solicitud #91/i })).toBeInTheDocument()
    })

    it('un fallo de red al rechazar muestra el mensaje de conexión', async () => {
      vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina([SOLICITUD]))
      vi.spyOn(judicialService, 'getSolicitudCambio').mockResolvedValue(SOLICITUD)
      vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])
      vi.spyOn(judicialService, 'rechazarSolicitudCambio').mockRejectedValue(new TypeError('Failed to fetch'))
      renderBandeja()
      await abrirDetalle()
      fireEvent.change(screen.getByLabelText(/Motivo de observación o rechazo/i), { target: { value: 'No procede' } })
      fireEvent.click(screen.getByRole('button', { name: /Rechazar solicitud #91/i }))
      fireEvent.click(screen.getByRole('button', { name: /Confirmar rechazo/i }))
      await expectAlertaSegura(MENSAJE_SIN_CONEXION)
    })

    it('la autoaprobación sigue bloqueada en la interfaz sin códigos HTTP', async () => {
      vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina([SOLICITUD]))
      vi.spyOn(judicialService, 'getSolicitudCambio').mockResolvedValue(SOLICITUD)
      vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])
      const aprobar = vi.spyOn(judicialService, 'aprobarSolicitudCambio')
      renderBandeja({ currentUserId: SOLICITANTE })
      await abrirDetalle()

      expect(screen.getByRole('button', { name: /Aprobar solicitud #91/i })).toBeDisabled()
      expect(screen.getByText(/Usted registró o subsanó esta solicitud/)).toBeInTheDocument()
      expect(document.body).not.toHaveTextContent(/HTTP 422|El UUID del solicitante/)
      expect(aprobar).not.toHaveBeenCalled()
    })
  })

  describe('consulta por número de depósito', () => {
    const buscar = () => {
      fireEvent.change(screen.getByLabelText(/Número de Depósito/i), { target: { value: 'DEP-2026-0001' } })
      fireEvent.click(screen.getByRole('button', { name: /Buscar por N° Depósito/i }))
    }

    it.each([
      [404, /No se encontró un depósito con el número oficial indicado\./],
      [400, /El número de depósito indicado no es válido\./],
      [401, MENSAJE_SESION_NO_VALIDADA],
      [403, /Su cuenta no tiene autorización para consultar depósitos\./],
      [503, /El sistema no está disponible/],
    ] as const)('estado %i del depósito muestra un mensaje institucional', async (status, msg) => {
      vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina([]))
      vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(errorTecnico(status))
      renderBandeja({ canConsultDeposito: true })
      buscar()
      const alerta = await expectAlertaSegura(msg)
      expect(alerta).not.toHaveTextContent('DEP-2026-0001')
    })

    it('un 404 del historial no se presenta como depósito inexistente', async () => {
      vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina([]))
      vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(DEPOSITO)
      vi.spyOn(judicialService, 'getSolicitudesByDeposito').mockRejectedValue(errorTecnico(404))
      renderBandeja({ canConsultDeposito: true })
      buscar()
      await expectAlertaSegura(/No se pudo obtener el historial de solicitudes del depósito\./)
      expect(screen.queryByText(/No se encontró un depósito/)).not.toBeInTheDocument()
    })

    it('una cancelación es silenciosa', async () => {
      vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina([]))
      const spy = vi.spyOn(judicialService, 'getDepositoByNumero').mockRejectedValue(abortError())
      renderBandeja({ canConsultDeposito: true })
      buscar()
      await waitFor(() => expect(spy).toHaveBeenCalled())
      await new Promise((r) => setTimeout(r, 0))
      expect(document.body).not.toHaveTextContent(/No se pudo|aborted|No se encontró un depósito/i)
    })
  })
})

// ─────────────────────────── Asociaciones ───────────────────────────

describe('TASK-103 H4: AsociacionesPanel', () => {
  const renderAsoc = (props: Partial<React.ComponentProps<typeof AsociacionesPanel>> = {}) =>
    render(
      <AsociacionesPanel
        canConsult={true}
        canRequestRevocation={true}
        currentUserId={SOLICITANTE}
        canConsultExpediente={true}
        canConsultBeneficiario={true}
        {...props}
      />
    )

  const buscarPorIdExpediente = () => {
    elegirModoIdExpediente()
    fireEvent.change(screen.getByRole('textbox', { name: /ID de Expediente/i }), { target: { value: '20' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
  }

  describe('búsqueda', () => {
    const tabla = {
      validacion: /Los criterios de búsqueda no son válidos\./,
      sesion: MENSAJE_SESION_NO_VALIDADA,
      autorizacion: /Su cuenta no tiene autorización para consultar asociaciones\./,
      inexistencia: /No se encontró un expediente con el código interno indicado\./,
      conflicto: /entra en conflicto con información ya registrada/,
      regla: /no cumple las reglas establecidas/,
    }

    it.each(ESTADOS)('estado %i muestra un mensaje institucional', async (status, clave) => {
      vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockRejectedValue(errorTecnico(status))
      renderAsoc()
      buscarPorIdExpediente()
      await expectAlertaSegura(esperado(tabla, clave))
    })

    it('un fallo de red muestra el mensaje de conexión', async () => {
      vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockRejectedValue(new TypeError('Failed to fetch'))
      renderAsoc()
      buscarPorIdExpediente()
      await expectAlertaSegura(MENSAJE_SIN_CONEXION)
    })

    it('por código de asociación, un 404 indica asociación inexistente', async () => {
      vi.spyOn(judicialService, 'getAsociacion').mockRejectedValue(errorTecnico(404))
      renderAsoc()
      fireEvent.click(screen.getByLabelText(/Por ID de Asociación/i))
      fireEvent.change(screen.getByRole('textbox', { name: /ID de Asociación/i }), { target: { value: '5' } })
      fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
      await expectAlertaSegura(/No se encontró una asociación con el código interno indicado\./)
    })

    it('por DNI y expediente, un 404 se presenta como «sin resultados» (B6)', async () => {
      vi.spyOn(judicialService, 'buscarBeneficiarioPorDni').mockRejectedValue(errorTecnico(404))
      vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue({ idExpediente: 20 } as never)
      renderAsoc()
      fireEvent.click(screen.getByLabelText(/Historial por DNI y N° de Expediente/i))
      fireEvent.change(screen.getByRole('textbox', { name: /DNI del Beneficiario/i }), { target: { value: '12345678' } })
      fireEvent.change(screen.getByRole('textbox', { name: /Número de Expediente/i }), {
        target: { value: '00998-2026-0-0501-JR-CI-01' },
      })
      fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
      expect(await screen.findByText(/No se encontraron asociaciones registradas para el criterio seleccionado/)).toBeInTheDocument()
      expect(document.body).not.toHaveTextContent('SECRETO-BACKEND')
    })

    it('una cancelación es silenciosa', async () => {
      const spy = vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockRejectedValue(abortError())
      renderAsoc()
      buscarPorIdExpediente()
      await waitFor(() => expect(spy).toHaveBeenCalled())
      await new Promise((r) => setTimeout(r, 0))
      expect(document.body).not.toHaveTextContent(/No se pudo|aborted|No se encontró/i)
    })
  })

  const conAsociacion = () => {
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([ASOCIACION])
  }

  describe('trazabilidad y actuaciones', () => {
    it.each([
      [404, /No se encontró el historial de solicitudes de la asociación\./],
      [403, /Su cuenta no tiene autorización para consultar asociaciones\./],
      [500, /Se produjo un error en el sistema/],
    ] as const)('estado %i del historial muestra un mensaje institucional', async (status, msg) => {
      conAsociacion()
      vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockRejectedValue(errorTecnico(status))
      renderAsoc()
      buscarPorIdExpediente()
      await screen.findByText('#5')
      fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
      await expectAlertaSegura(msg)
    })

    it.each([
      [404, /No se encontró el historial de actuaciones de la solicitud\./],
      [503, /El sistema no está disponible/],
    ] as const)('estado %i de las actuaciones muestra un mensaje institucional', async (status, msg) => {
      conAsociacion()
      vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([SOLICITUD])
      vi.spyOn(judicialService, 'getActuacionesSolicitud').mockRejectedValue(errorTecnico(status))
      renderAsoc()
      buscarPorIdExpediente()
      await screen.findByText('#5')
      fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
      fireEvent.click(await screen.findByRole('button', { name: /Ver actuaciones de solicitud #91/i }))
      const nodo = await screen.findByText(msg)
      expect(nodo).not.toHaveTextContent(PATRON_TECNICO)
      expect(document.body).not.toHaveTextContent('SECRETO-BACKEND')
    })
  })

  describe('solicitud de revocación', () => {
    const tabla = {
      validacion: /Los datos de la solicitud de revocación no son válidos\./,
      sesion: MENSAJE_SESION_NO_VALIDADA,
      autorizacion: /Su cuenta no tiene autorización para solicitar revocaciones de asociaciones\./,
      inexistencia: /No se encontró la asociación seleccionada\./,
      conflicto: /Ya existe una solicitud de revocación abierta para esta asociación/,
      regla: /La solicitud de revocación no cumple las reglas establecidas/,
    }

    const enviarRevocacion = async () => {
      buscarPorIdExpediente()
      await screen.findByText('#5')
      fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))
      fireEvent.change(await screen.findByLabelText(/Motivo de la revocación/i), {
        target: { value: 'Mandato judicial de revocación' },
      })
      fireEvent.click(screen.getByRole('button', { name: /Revisar y enviar solicitud/i }))
      fireEvent.click(screen.getByRole('button', { name: /Confirmar solicitud/i }))
    }

    it.each(ESTADOS)('estado %i muestra un mensaje institucional', async (status, clave) => {
      conAsociacion()
      vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([])
      const spy = vi.spyOn(judicialService, 'solicitarRevocacionAsociacion').mockRejectedValue(errorTecnico(status))
      renderAsoc()
      await enviarRevocacion()
      await expectAlertaSegura(esperado(tabla, clave))
      expect(spy).toHaveBeenCalledTimes(1)
      expect(screen.queryByText(/Solicitud de revocación registrada/i)).not.toBeInTheDocument()
    })

    it('el 409 informa la solicitud abierta encontrada al refrescar el historial', async () => {
      conAsociacion()
      vi.spyOn(judicialService, 'getSolicitudesByAsociacion')
        .mockResolvedValueOnce([])
        .mockResolvedValue([{ ...SOLICITUD, idSolicitudCambio: 99, estadoSolicitud: 'PENDIENTE' }])
      vi.spyOn(judicialService, 'solicitarRevocacionAsociacion').mockRejectedValue(errorTecnico(409))
      renderAsoc()
      await enviarRevocacion()
      const alerta = await expectAlertaSegura(/Ya existe una solicitud de revocación abierta para esta asociación/)
      expect(alerta).toHaveTextContent('Se encontró la solicitud #99')
    })

    it('un fallo al verificar solicitudes abiertas se informa sin detalles técnicos', async () => {
      conAsociacion()
      vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockRejectedValue(errorTecnico(500))
      renderAsoc()
      buscarPorIdExpediente()
      await screen.findByText('#5')
      fireEvent.click(screen.getByRole('button', { name: /Solicitar revocación de asociación #5/i }))
      const alerta = await expectAlertaSegura(/No se pudo verificar si la asociación tiene solicitudes abiertas/)
      expect(alerta).toHaveTextContent('el sistema no permitirá registrar otra')
    })
  })

  describe('subsanación', () => {
    const tabla = {
      validacion: /Los datos de la subsanación no son válidos\./,
      sesion: MENSAJE_SESION_NO_VALIDADA,
      autorizacion: /su cuenta no cumple las condiciones para subsanar esta solicitud de revocación\./,
      inexistencia: /No se encontró la solicitud o la asociación seleccionada\./,
      conflicto: /No se pudo registrar la subsanación porque la solicitud cambió/,
      regla: /No se pudo completar la subsanación porque no se cumplen las condiciones requeridas\./,
    }

    const enviarSubsanacion = async (error: unknown) => {
      conAsociacion()
      vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([
        { ...SOLICITUD, idSolicitudCambio: 110, estadoSolicitud: 'OBSERVADA', motivoObservacion: 'Falta sustento' },
      ])
      const spy = vi.spyOn(judicialService, 'subsanarRevocacionAsociacion').mockRejectedValue(error)
      renderAsoc()
      buscarPorIdExpediente()
      await screen.findByText('#5')
      fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad cuatro ojos de asociación #5/i }))
      fireEvent.click(await screen.findByRole('button', { name: /Subsanar solicitud #110/i }))
      fireEvent.change(screen.getByLabelText(/Respuesta a la observación/i), { target: { value: 'Se adjunta sustento' } })
      fireEvent.click(screen.getByRole('button', { name: /Revisar y reenviar subsanación/i }))
      fireEvent.click(screen.getByRole('button', { name: /Confirmar subsanación/i }))
      return spy
    }

    it('TASK-103-FIX (O2): el 403 menciona ambas condiciones y no remite solo a la administración', async () => {
      await enviarSubsanacion(errorTecnico(403))
      const alerta = await expectAlertaSegura(/su cuenta no cumple las condiciones para subsanar/)
      expect(alerta).toHaveTextContent('el usuario que la registró')
      expect(alerta).toHaveTextContent('la autorización correspondiente')
      expect(alerta).not.toHaveTextContent(/Su cuenta no tiene autorización|solicítela a la administración/)
      // La solicitud sigue observada y subsanable.
      expect(screen.getByText('Observada')).toBeInTheDocument()
    })

    it('TASK-103-FIX (O3): el 422 no afirma una regla concreta', async () => {
      await enviarSubsanacion(errorTecnico(422))
      const alerta = await expectAlertaSegura(/no se cumplen las condiciones requeridas/)
      expect(alerta).not.toHaveTextContent(/debe estar observada|asociación activa|no corresponde|obligatori/)
      expect(screen.getByText('Observada')).toBeInTheDocument()
    })

    it.each(ESTADOS)('estado %i muestra un mensaje institucional', async (status, clave) => {
      const spy = await enviarSubsanacion(errorTecnico(status))
      await expectAlertaSegura(esperado(tabla, clave))
      expect(spy).toHaveBeenCalledTimes(1)
      expect(screen.queryByText(/Subsanación enviada/i)).not.toBeInTheDocument()
    })
  })

  it('sin autorización de consulta no muestra el nombre del permiso', () => {
    renderAsoc({ canConsult: false })
    expect(screen.getByText(/Su cuenta no tiene autorización para consultar asociaciones/)).toBeInTheDocument()
    expect(document.body).not.toHaveTextContent(/ASOCIACION_CONSULTAR|backend/)
  })
})
