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
