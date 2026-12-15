import { PageResponse } from '../types/api.types'
import {
  MiDepositoDetalleResponse,
  MiDepositoResumenResponse,
  MiExpedienteResponse,
  MiHistorialDepositoResponse,
  MisDepositosQueryParams,
  MisExpedientesQueryParams,
} from '../types/portalBeneficiario.types'
import { apiClient } from './api.client'

const clampPage = (page?: number): number => {
  if (typeof page !== 'number' || !Number.isFinite(page) || page < 0) return 0
  return Math.floor(page)
}

const clampSize = (size?: number): number => {
  if (typeof size !== 'number' || !Number.isFinite(size)) return 20
  return Math.min(50, Math.max(1, Math.floor(size)))
}

export class PortalBeneficiarioService {
  async listarMisExpedientes(
    params: MisExpedientesQueryParams = {}
  ): Promise<PageResponse<MiExpedienteResponse>> {
    const query = new URLSearchParams()
    query.set('page', String(clampPage(params.page)))
    query.set('size', String(clampSize(params.size)))
    if (params.sort?.trim()) {
      query.set('sort', params.sort.trim())
    }
    return apiClient.get<PageResponse<MiExpedienteResponse>>(
      `/mis-expedientes?${query.toString()}`,
      undefined,
      params.signal
    )
  }

  async obtenerMiExpediente(
    idExpediente: number,
    signal?: AbortSignal
  ): Promise<MiExpedienteResponse> {
    return apiClient.get<MiExpedienteResponse>(
      `/mis-expedientes/${idExpediente}`,
      undefined,
      signal
    )
  }

  async listarMisDepositos(
    params: MisDepositosQueryParams = {}
  ): Promise<PageResponse<MiDepositoResumenResponse>> {
    const query = new URLSearchParams()
    query.set('page', String(clampPage(params.page)))
    query.set('size', String(clampSize(params.size)))
    if (typeof params.idExpediente === 'number' && Number.isFinite(params.idExpediente) && params.idExpediente > 0) {
      query.set('idExpediente', String(Math.floor(params.idExpediente)))
    }
    if (params.estado?.trim()) {
      query.set('estado', params.estado.trim())
    }
    if (params.sort?.trim()) {
      query.set('sort', params.sort.trim())
    }
    return apiClient.get<PageResponse<MiDepositoResumenResponse>>(
      `/mis-depositos?${query.toString()}`,
      undefined,
      params.signal
    )
  }

  async obtenerMiDeposito(
    idDeposito: number,
    signal?: AbortSignal
  ): Promise<MiDepositoDetalleResponse> {
    return apiClient.get<MiDepositoDetalleResponse>(
      `/mis-depositos/${idDeposito}`,
      undefined,
      signal
    )
  }

  async obtenerHistorialMiDeposito(
    idDeposito: number,
    signal?: AbortSignal
  ): Promise<MiHistorialDepositoResponse[]> {
    return apiClient.get<MiHistorialDepositoResponse[]>(
      `/mis-depositos/${idDeposito}/historial`,
      undefined,
      signal
    )
  }

  async descargarReporteMisDepositosPdf(
    signal?: AbortSignal
  ): Promise<{ blob: Blob; filename: string | null; contentType: string | null; sha256: string | null }> {
    return apiClient.getBlob('/mis-depositos/reporte-pdf', undefined, signal)
  }

  async descargarReporteMiExpedientePdf(
    idExpediente: number,
    signal?: AbortSignal
  ): Promise<{ blob: Blob; filename: string | null; contentType: string | null; sha256: string | null }> {
    return apiClient.getBlob(`/mis-expedientes/${idExpediente}/reporte-pdf`, undefined, signal)
  }
}

export const portalBeneficiarioService = new PortalBeneficiarioService()
