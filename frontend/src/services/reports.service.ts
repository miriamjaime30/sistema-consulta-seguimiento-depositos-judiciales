import { AnomalyMetricsResponse, EventStatusResponse } from '../types/reports.types'
import { ExpedienteResumen, ExpedienteTimeline } from '../types/expediente.types'
import { apiClient } from './api.client'

export class ReportsService {
  /**
   * Consulta el historial causal ordenado de versiones del expediente judicial.
   * Requiere permiso REPORTE_CONSULTAR.
   */
  async getTimeline(expedienteId: number, signal?: AbortSignal): Promise<ExpedienteTimeline> {
    return apiClient.get<ExpedienteTimeline>(`/reports/expedientes/${expedienteId}/timeline`, undefined, signal)
  }

  /**
   * Consulta el estado más reciente y los indicadores de integridad causal del expediente.
   * Requiere permiso REPORTE_CONSULTAR.
   */
  async getResumen(expedienteId: number, signal?: AbortSignal): Promise<ExpedienteResumen> {
    return apiClient.get<ExpedienteResumen>(`/reports/expedientes/${expedienteId}/resumen`, undefined, signal)
  }

  /**
   * Consulta el estado de ingestión de un evento AMQP por su UUID.
   * Exclusivo para rol ADMINISTRADOR.
   */
  async getEventStatus(eventId: string): Promise<EventStatusResponse> {
    return apiClient.get<EventStatusResponse>(`/reports/events/${eventId}/status`)
  }

  /**
   * Consulta métricas cuantitativas agregadas de anomalías operacionales.
   * Exclusivo para rol ADMINISTRADOR.
   */
  async getAnomalyMetrics(): Promise<AnomalyMetricsResponse> {
    return apiClient.get<AnomalyMetricsResponse>('/reports/anomalies/metrics')
  }
}

export const reportsService = new ReportsService()
