/**
 * Estado operacional de ingestión de un evento AMQP (EventStatusResponseDto.java).
 */
export interface EventStatusResponse {
  eventId: string
  estadoInbox: string
  aggregateType: string
  aggregateId: string
  aggregateVersion: number | null
  primerIntento: string | null
  ultimoIntento: string | null
  totalIntentos: number | null
  poseeAnomalia: boolean
  tipoAnomalia?: string | null
  severidadAnomalia?: string | null
}

/**
 * Métricas agregadas de anomalías operacionales (AnomalyMetricsResponseDto.java).
 */
export interface AnomalyMetricsResponse {
  totalAnomalias: number
  anomaliasAbiertas: number
  anomaliasEnAnalisis: number
  anomaliasResueltas: number
  anomaliasDescartadas: number
  anomaliasCriticas: number
  anomaliasAltas: number
  anomaliasMedias: number
  anomaliasBajas: number
}
