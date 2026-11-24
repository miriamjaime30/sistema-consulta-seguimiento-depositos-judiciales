export interface ExpedienteVersion {
  aggregateVersion: number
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

export interface ExpedienteJudicial {
  id: number
  numeroExpediente: string
  anio: number
  codigoDistritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
  estado: string
  materia: string
  fechaRegistro: string
  fechaActualizacion: string
  versionAgregado: number
}

export interface CrearExpedienteRequest {
  numeroExpediente: string
  anio: number
  codigoDistritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
  materia: string
  estado: string
}
