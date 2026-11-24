export interface EventStatusResponse {
  eventId: string
  aggregateType: string
  aggregateId: string
  eventType: string
  causalStatus: string
  retryCount: number
  errorMessage?: string
  createdAt: string
  updatedAt: string
}

export interface AnomalyMetricsResponse {
  totalAnomalias: number
  anomaliasPorSeveridad: Record<string, number>
  anomaliasPorCodigo: Record<string, number>
  anomaliasPorTipoAgregado: Record<string, number>
}
