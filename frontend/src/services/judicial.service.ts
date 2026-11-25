import { PageResponse } from '../types/api.types'
import { CrearDepositoRequest, DepositoJudicial } from '../types/deposito.types'
import {
  AsociacionBeneficiario,
  CrearExpedienteRequest,
  ExpedienteJudicial,
  SolicitarRevocacionAsociacionRequest,
  SolicitudActuacion,
  SolicitudCambio,
  SubsanarRevocacionRequest,
  TipoCambioSolicitud,
} from '../types/expediente.types'
import { apiClient } from './api.client'

export interface ListarSolicitudesPendientesParams {
  page?: number
  size?: number
  tipoCambio?: TipoCambioSolicitud
  signal?: AbortSignal
}

export class JudicialService {
  /**
   * Consulta los datos de un expediente judicial por su ID numérico.
   * Requiere rol PERSONAL_JUDICIAL, ADMINISTRADOR o PERSONAL_VALIDADOR.
   */
  async getExpediente(id: number): Promise<ExpedienteJudicial> {
    return apiClient.get<ExpedienteJudicial>(`/expedientes/${id}`)
  }

  /**
   * Consulta los datos de un expediente judicial por su número oficial.
   * Requiere rol PERSONAL_JUDICIAL, ADMINISTRADOR o PERSONAL_VALIDADOR.
   */
  async getExpedienteByNumero(numero: string): Promise<ExpedienteJudicial> {
    return apiClient.get<ExpedienteJudicial>(`/expedientes/numero/${encodeURIComponent(numero.trim())}`)
  }

  /**
   * Registra un nuevo expediente judicial.
   * Atribuye la autoría al UUID del usuario autenticado en el token.
   */
  async crearExpediente(data: CrearExpedienteRequest): Promise<ExpedienteJudicial> {
    return apiClient.post<ExpedienteJudicial>('/expedientes', data)
  }

  /**
   * Consulta un depósito judicial por su ID.
   */
  async getDeposito(id: number): Promise<DepositoJudicial> {
    return apiClient.get<DepositoJudicial>(`/depositos/${id}`)
  }

  /**
   * Registra un nuevo depósito judicial.
   */
  async crearDeposito(data: CrearDepositoRequest): Promise<DepositoJudicial> {
    return apiClient.post<DepositoJudicial>('/depositos', data)
  }

  /**
   * Consulta una asociación beneficiario-expediente por su ID (requiere ASOCIACION_CONSULTAR).
   */
  async getAsociacion(idRelacion: number): Promise<AsociacionBeneficiario> {
    return apiClient.get<AsociacionBeneficiario>(`/asociaciones/${idRelacion}`)
  }

  /**
   * Lista las asociaciones vinculadas a un expediente (requiere ASOCIACION_CONSULTAR).
   */
  async getAsociacionesByExpediente(idExpediente: number): Promise<AsociacionBeneficiario[]> {
    return apiClient.get<AsociacionBeneficiario[]>(`/asociaciones/expediente/${idExpediente}`)
  }

  /**
   * Consulta el historial de asociaciones de un beneficiario en un expediente (requiere ASOCIACION_CONSULTAR).
   */
  async getAsociacionHistorial(
    idBeneficiario: number,
    idExpediente: number
  ): Promise<AsociacionBeneficiario[]> {
    return apiClient.get<AsociacionBeneficiario[]>(
      `/asociaciones/historial?idBeneficiario=${encodeURIComponent(String(idBeneficiario))}&idExpediente=${encodeURIComponent(String(idExpediente))}`
    )
  }

  /**
   * Solicita revocación cuatro ojos de una asociación (requiere ASOCIACION_REVOCAR_SOLICITAR).
   */
  async solicitarRevocacionAsociacion(
    idRelacion: number,
    data: SolicitarRevocacionAsociacionRequest
  ): Promise<SolicitudCambio> {
    return apiClient.post<SolicitudCambio>(`/asociaciones/${idRelacion}/solicitudes-revocacion`, data)
  }

  /**
   * Subsana y reenvía a PENDIENTE una solicitud de revocación OBSERVADA (solo solicitante original).
   */
  async subsanarRevocacionAsociacion(
    idRelacion: number,
    idSolicitud: number,
    data: SubsanarRevocacionRequest
  ): Promise<SolicitudCambio> {
    return apiClient.post<SolicitudCambio>(
      `/asociaciones/${idRelacion}/solicitudes-revocacion/${idSolicitud}/subsanar`,
      data
    )
  }

  /**
   * Consulta el historial cronológico inmutable de actuaciones de una solicitud.
   */
  async getActuacionesSolicitud(idSolicitud: number): Promise<SolicitudActuacion[]> {
    return apiClient.get<SolicitudActuacion[]>(`/solicitudes-cambio/${idSolicitud}/actuaciones`)
  }

  /**
   * Lista el historial de solicitudes cuatro ojos asociadas a una relación (requiere ASOCIACION_CONSULTAR o ASOCIACION_REVOCAR_VALIDAR).
   */
  async getSolicitudesByAsociacion(idRelacion: number): Promise<SolicitudCambio[]> {
    return apiClient.get<SolicitudCambio[]>(`/solicitudes-cambio/asociacion/${idRelacion}`)
  }

  /**
   * Consulta una solicitud de cambio por ID.
   */
  async getSolicitudCambio(idSolicitud: number): Promise<SolicitudCambio> {
    return apiClient.get<SolicitudCambio>(`/solicitudes-cambio/${idSolicitud}`)
  }

  /**
   * Lista solicitudes pendientes paginadas visibles según permisos del validador.
   */
  async listarSolicitudesPendientes(
    params: ListarSolicitudesPendientesParams = {}
  ): Promise<PageResponse<SolicitudCambio>> {
    const searchParams = new URLSearchParams()
    const safePage =
      typeof params.page === 'number' && Number.isInteger(params.page) && params.page >= 0
        ? params.page
        : 0
    const safeSize =
      typeof params.size === 'number' &&
      Number.isInteger(params.size) &&
      params.size >= 1 &&
      params.size <= 100
        ? params.size
        : 20

    searchParams.set('page', String(safePage))
    searchParams.set('size', String(safeSize))

    if (params.tipoCambio) {
      searchParams.set('tipoCambio', params.tipoCambio)
    }

    return apiClient.get<PageResponse<SolicitudCambio>>(
      `/solicitudes-cambio/pendientes?${searchParams.toString()}`,
      undefined,
      params.signal
    )
  }

  /**
   * Aprueba una solicitud de cambio en cuatro ojos (validador distinto al solicitante).
   */
  async aprobarSolicitudCambio(idSolicitud: number): Promise<SolicitudCambio> {
    return apiClient.post<SolicitudCambio>(`/solicitudes-cambio/${idSolicitud}/aprobar`, {})
  }

  /**
   * Observa una solicitud de cambio con motivo obligatorio (la retorna para corrección sin aprobar).
   */
  async observarSolicitudCambio(idSolicitud: number, motivo: string): Promise<SolicitudCambio> {
    return apiClient.post<SolicitudCambio>(`/solicitudes-cambio/${idSolicitud}/observar`, { motivo })
  }

  /**
   * Rechaza una solicitud de cambio con motivo obligatorio.
   */
  async rechazarSolicitudCambio(idSolicitud: number, motivo: string): Promise<SolicitudCambio> {
    return apiClient.post<SolicitudCambio>(`/solicitudes-cambio/${idSolicitud}/rechazar`, { motivo })
  }
}

export const judicialService = new JudicialService()
