/**
 * TASK-UX-03C (D7, D8): línea de tiempo de una asociación beneficiario-expediente.
 *
 * Solo muestra hechos REGISTRADOS por el servidor y los separa de lo que no puede reconstruirse:
 * - El fin de la asociación aparece solo si terminó efectivamente (estado REVOCADO o INACTIVO); una `fechaFin`
 *   planificada en una asociación ACTIVA no es un evento ocurrido (D7).
 * - No se atribuye una actuación a un usuario que el servidor no registró (p. ej. la subsanación sin
 *   `idUsuarioSubsana` no se atribuye al registrador) ni se infieren identidades (D8).
 * - La solicitud conserva solo la ÚLTIMA observación y la ÚLTIMA subsanación; si hubo varias rondas, se indica
 *   que las anteriores no se reconstruyen aquí en lugar de presentar la última como la historia completa (D8).
 */
import { extractSolicitudMotivo, type AsociacionBeneficiario, type SolicitudCambio } from '../types/expediente.types'
import { etiquetaEstadoAsociacion, etiquetaEstadoSolicitud, etiquetaTipoSolicitud } from './etiquetasUI'

export interface EventoTrazabilidad {
  clave: string
  fecha: string
  titulo: string
  /** Usuario registrado por el servidor para este hecho. */
  usuario?: string | null
  /** El servidor no registró quién realizó este hecho: se indica explícitamente, sin inferirlo. */
  actorNoRegistrado?: boolean
  detalle?: string | null
}

export interface LineaDeTiempoAsociacion {
  /** Hechos registrados, en orden cronológico. */
  eventos: EventoTrazabilidad[]
  /** Advertencias sobre partes de la historia que no pueden reconstruirse con los datos registrados. */
  historialIncompleto: string[]
}

const ESTADOS_FINALIZADOS = new Set(['REVOCADO', 'INACTIVO'])

const ordenFecha = (iso: string): number => {
  const ms = Date.parse(iso)
  return Number.isNaN(ms) ? Number.MAX_SAFE_INTEGER : ms
}

export const construirLineaDeTiempo = (
  asociacion: AsociacionBeneficiario | undefined,
  solicitudes: SolicitudCambio[]
): LineaDeTiempoAsociacion => {
  const eventos: EventoTrazabilidad[] = []
  const historialIncompleto: string[] = []

  if (asociacion) {
    eventos.push({
      clave: 'alta',
      fecha: asociacion.creadoEn || asociacion.fechaInicio,
      titulo: `Registro de la asociación (${asociacion.relacionExpediente || 'sin relación'})`,
      usuario: asociacion.idUsuarioRegistra,
      actorNoRegistrado: !asociacion.idUsuarioRegistra,
    })
  }

  for (const sol of solicitudes) {
    const tipo = etiquetaTipoSolicitud(sol.tipoCambio)
    const ronda = sol.rondaRevision ?? 1
    eventos.push({
      clave: `sol-${sol.idSolicitudCambio}-registro`,
      fecha: sol.fechaRegistro,
      titulo: `${tipo}: solicitud registrada`,
      usuario: sol.idUsuarioRegistra,
      actorNoRegistrado: !sol.idUsuarioRegistra,
      detalle: extractSolicitudMotivo(sol.datosPropuestos) || null,
    })
    if (sol.fechaObservacion) {
      eventos.push({
        clave: `sol-${sol.idSolicitudCambio}-observacion`,
        fecha: sol.fechaObservacion,
        titulo: `${tipo}: solicitud observada${ronda > 1 ? ' (última observación registrada)' : ''}`,
        usuario: sol.idUsuarioObserva,
        actorNoRegistrado: !sol.idUsuarioObserva,
        detalle: sol.motivoObservacion,
      })
    }
    if (sol.fechaSubsanacion) {
      eventos.push({
        clave: `sol-${sol.idSolicitudCambio}-subsanacion`,
        fecha: sol.fechaSubsanacion,
        titulo: `${tipo}: observación subsanada${ronda > 1 ? ' (última subsanación registrada)' : ''}`,
        // Solo el usuario registrado por el servidor; nunca se supone que fue quien registró la solicitud.
        usuario: sol.idUsuarioSubsana,
        actorNoRegistrado: !sol.idUsuarioSubsana,
        detalle: sol.respuestaSubsanacion,
      })
    }
    if (sol.fechaValidacion && (sol.estadoSolicitud === 'APROBADA' || sol.estadoSolicitud === 'RECHAZADA')) {
      eventos.push({
        clave: `sol-${sol.idSolicitudCambio}-resolucion`,
        fecha: sol.fechaValidacion,
        titulo: `${tipo}: solicitud ${etiquetaEstadoSolicitud(sol.estadoSolicitud).toLowerCase()}`,
        usuario: sol.idUsuarioValida,
        actorNoRegistrado: !sol.idUsuarioValida,
        detalle: sol.motivoResolucion,
      })
    }
    if (ronda > 1) {
      const anteriores = ronda - 1
      historialIncompleto.push(
        `Solicitud #${sol.idSolicitudCambio}: tuvo ${ronda} rondas de revisión. Esta línea de tiempo solo conserva la ` +
          `última observación y la última subsanación; ${anteriores === 1 ? 'la ronda anterior no puede' : `las ${anteriores} rondas anteriores no pueden`} ` +
          'reconstruirse aquí. Consulte el historial de actuaciones de la solicitud.'
      )
    }
    if (sol.fechaSubsanacion && !sol.idUsuarioSubsana) {
      historialIncompleto.push(
        `Solicitud #${sol.idSolicitudCambio}: el servidor no registró qué usuario subsanó la observación.`
      )
    }
  }

  if (asociacion && ESTADOS_FINALIZADOS.has(asociacion.estadoAsociacion)) {
    const estado = etiquetaEstadoAsociacion(asociacion.estadoAsociacion)
    if (asociacion.fechaFin) {
      eventos.push({
        clave: 'fin',
        fecha: asociacion.fechaFin,
        titulo: `Fin de la asociación (estado: ${estado})`,
        usuario: asociacion.idUsuarioRevoca,
        actorNoRegistrado: !asociacion.idUsuarioRevoca,
        detalle: asociacion.motivoDesvinculacion,
      })
    } else {
      historialIncompleto.push(
        `La asociación figura en estado ${estado}, pero no consta la fecha en que terminó.`
      )
    }
  }

  return {
    eventos: eventos
      .map((e, i) => ({ e, i }))
      .sort((a, b) => ordenFecha(a.e.fecha) - ordenFecha(b.e.fecha) || a.i - b.i)
      .map(({ e }) => e),
    historialIncompleto,
  }
}
