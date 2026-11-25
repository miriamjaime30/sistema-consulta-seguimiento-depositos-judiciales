/**
 * Versión individual de expediente procesada en reports-service (ExpedienteVersionDto.java).
 */
export interface ExpedienteVersion {
  version: number
  numeroExpediente: string
  distritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
  estado: string
  materia: string
  fechaRegistro: string
  fechaActualizacion: string
  causalStatus: string
}

/**
 * Línea de tiempo causal de versiones del expediente (ExpedienteTimelineResponseDto.java).
 */
export interface ExpedienteTimeline {
  expedienteId: number
  numeroExpediente: string
  totalVersionesRegistradas: number
  primeraVersionRegistrada: number
  ultimaVersionRegistrada: number
  historialCompleto: boolean
  versionesFaltantes: number[]
  versionesFaltantesTruncadas: boolean
  totalVersionesFaltantes: number
  versiones: ExpedienteVersion[]
}

/**
 * Resumen consolidado del último estado conocido del expediente (ExpedienteResumenResponseDto.java).
 */
export interface ExpedienteResumen {
  expedienteId: number
  numeroExpediente: string
  distritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
  estadoActual: string
  materia: string
  fechaRegistro: string
  fechaUltimaActualizacion: string
  ultimaVersion: number
  totalVersiones: number
  primeraVersion: number
  esHistorialCompleto: boolean
  tieneAnomalias: boolean
}

/**
 * Expediente judicial en judicial-service (ExpedienteResponse.java).
 */
export interface ExpedienteJudicial {
  idExpediente: number
  numeroExpediente: string
  anio: number
  codigoDistritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
  estado: string
  materia?: string | null
  juez?: string | null
  secretario?: string | null
  creadoEn: string
  actualizadoEn: string
  versionAgregado?: number | null
}

/**
 * DTO de entrada para registrar expediente (RegistrarExpedienteRequest.java).
 */
export interface CrearExpedienteRequest {
  numeroExpediente: string
  anio: number
  codigoDistritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
  materia?: string
  juez?: string
  secretario?: string
}

/**
 * Estado de asociación beneficiario-expediente en judicial-service (EstadoAsociacion.java).
 */
export type EstadoAsociacion = 'ACTIVO' | 'INACTIVO' | 'REVOCADO'

/**
 * Respuesta de asociación beneficiario-expediente (AsociacionResponse.java).
 */
export interface AsociacionBeneficiario {
  idRelacion: number
  idBeneficiario: number
  idExpediente: number
  relacionExpediente: string
  fechaInicio: string
  fechaFin?: string | null
  estadoAsociacion: EstadoAsociacion
  autorizado: boolean
  motivoDesvinculacion?: string | null
  creadoEn: string
  idUsuarioRegistra?: string | null
  idUsuarioRevoca?: string | null
  idSolicitudRevocacion?: number | null
}

/**
 * Solicitud para revocar una asociación mediante flujo cuatro ojos (SolicitarRevocacionAsociacionRequest.java).
 */
export interface SolicitarRevocacionAsociacionRequest {
  motivo: string
  documentoHashSha256?: string | null
}

/**
 * Estado y respuesta de una solicitud de cambio cuatro ojos (SolicitudCambioResponse.java).
 */
export type EstadoSolicitudCambio = 'PENDIENTE' | 'APROBADA' | 'OBSERVADA' | 'RECHAZADA'

export type TipoCambioSolicitud =
  | 'ALTA_DEPOSITO'
  | 'MODIFICACION_DEPOSITO'
  | 'ANULACION_DEPOSITO'
  | 'REVOCACION_ASOCIACION'

export interface SolicitudCambio {
  idSolicitudCambio: number
  idDeposito?: number | null
  idExpediente?: number | null
  idRelacion?: number | null
  idUsuarioRegistra: string
  idUsuarioValida?: string | null
  tipoCambio: TipoCambioSolicitud
  datosPropuestos: string
  estadoSolicitud: EstadoSolicitudCambio
  fechaRegistro: string
  fechaValidacion?: string | null
  motivoObservacion?: string | null
  idUsuarioObserva?: string | null
  fechaObservacion?: string | null
  idUsuarioSubsana?: string | null
  fechaSubsanacion?: string | null
  respuestaSubsanacion?: string | null
  documentoSubsanacionHashSha256?: string | null
  motivoResolucion?: string | null
  rondaRevision?: number
  validadoresObservadores?: string[]
}

export interface SubsanarRevocacionRequest {
  respuesta: string
  presentaDocumento?: boolean
  documentoHashSha256?: string | null
}

export interface SolicitudActuacion {
  idActuacion: number
  idSolicitudCambio: number
  idUsuario: string
  accion: string
  tipoActuacion: string
  estadoAnterior?: string | null
  estadoNuevo?: string | null
  rondaRevision?: number | null
  motivoObservacion?: string | null
  respuestaSubsanacion?: string | null
  motivoResolucion?: string | null
  documentoHashSha256?: string | null
  fechaActuacion: string
}

export interface DecisionSolicitudRequest {
  motivo: string
}

export interface SolicitudCambioDatosRevocacion {
  accion?: string
  estadoAsociacion?: string
  autorizado?: boolean
  motivo?: string
}

export const SHA256_HEX_REGEX = /^[a-fA-F0-9]{64}$/

/**
 * Parsea de forma segura el payload JSON de datosPropuestos de una solicitud.
 */
export const parseDatosPropuestosRevocacion = (
  datosPropuestos?: string | null
): SolicitudCambioDatosRevocacion | null => {
  if (!datosPropuestos) return null
  const trimmed = datosPropuestos.trim()
  if (!trimmed || !trimmed.startsWith('{')) return null
  try {
    const parsed = JSON.parse(trimmed) as SolicitudCambioDatosRevocacion
    return typeof parsed === 'object' && parsed !== null ? parsed : null
  } catch {
    return null
  }
}

/**
 * Extrae el motivo legible desde datosPropuestos (JSON o texto plano).
 */
export const extractSolicitudMotivo = (datosPropuestos?: string | null): string => {
  if (!datosPropuestos) return ''
  const parsed = parseDatosPropuestosRevocacion(datosPropuestos)
  if (typeof parsed?.motivo === 'string' && parsed.motivo.trim()) {
    return parsed.motivo.trim()
  }
  return datosPropuestos.trim()
}
