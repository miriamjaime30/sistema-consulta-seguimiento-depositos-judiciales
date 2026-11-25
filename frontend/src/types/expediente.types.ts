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
}
