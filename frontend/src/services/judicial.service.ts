import { CrearDepositoRequest, DepositoJudicial } from '../types/deposito.types'
import {
  AsociacionBeneficiario,
  CrearExpedienteRequest,
  ExpedienteJudicial,
  SolicitarRevocacionAsociacionRequest,
  SolicitudCambio,
} from '../types/expediente.types'
import { apiClient } from './api.client'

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
   * Solicita revocación cuatro ojos de una asociación (requiere ASOCIACION_REVOCAR_SOLICITAR).
   */
  async solicitarRevocacionAsociacion(
    idRelacion: number,
    data: SolicitarRevocacionAsociacionRequest
  ): Promise<SolicitudCambio> {
    return apiClient.post<SolicitudCambio>(`/asociaciones/${idRelacion}/solicitudes-revocacion`, data)
  }

  /**
   * Lista solicitudes pendientes visibles según permisos del validador.
   */
  async listarSolicitudesPendientes(): Promise<SolicitudCambio[]> {
    return apiClient.get<SolicitudCambio[]>('/solicitudes-cambio/pendientes')
  }

  /**
   * Aprueba una solicitud de cambio en cuatro ojos (validador distinto al solicitante).
   */
  async aprobarSolicitudCambio(idSolicitud: number): Promise<SolicitudCambio> {
    return apiClient.post<SolicitudCambio>(`/solicitudes-cambio/${idSolicitud}/aprobar`, {})
  }

  /**
   * Rechaza una solicitud de cambio con motivo obligatorio.
   */
  async rechazarSolicitudCambio(idSolicitud: number, motivo: string): Promise<SolicitudCambio> {
    return apiClient.post<SolicitudCambio>(`/solicitudes-cambio/${idSolicitud}/rechazar`, { motivo })
  }
}

export const judicialService = new JudicialService()
