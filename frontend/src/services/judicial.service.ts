import { ApiError, PageResponse } from '../types/api.types'
import { DepositoJudicial, DepositoVersion } from '../types/deposito.types'
import {
  AsociacionBeneficiario,
  BeneficiarioBusqueda,
  BeneficiarioJudicial,
  CrearAsociacionRequest,
  CrearExpedienteRequest,
  ExpedienteJudicial,
  RegistrarBeneficiarioRequest,
  RegistrarSolicitudCambioRequest,
  SolicitarRevocacionAsociacionRequest,
  SolicitudActuacion,
  SolicitudCambio,
  SubsanarRevocacionRequest,
  TipoCambioSolicitud,
} from '../types/expediente.types'
import { MENSAJE_REGISTRO_ANULACION_SUSPENDIDO, registroSuspendido } from '../utils/revisionSolicitud'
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
  async getExpediente(id: number, signal?: AbortSignal): Promise<ExpedienteJudicial> {
    return apiClient.get<ExpedienteJudicial>(`/expedientes/${id}`, undefined, signal)
  }

  /**
   * Consulta los datos de un expediente judicial por su número oficial.
   * Requiere rol PERSONAL_JUDICIAL, ADMINISTRADOR o PERSONAL_VALIDADOR.
   */
  async getExpedienteByNumero(numero: string, signal?: AbortSignal): Promise<ExpedienteJudicial> {
    return apiClient.get<ExpedienteJudicial>(
      `/expedientes/numero/${encodeURIComponent(numero.trim())}`,
      undefined,
      signal
    )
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
  async getDeposito(id: number, signal?: AbortSignal): Promise<DepositoJudicial> {
    return apiClient.get<DepositoJudicial>(`/depositos/${id}`, undefined, signal)
  }

  /**
   * Consulta un depósito judicial por su número oficial (GET /api/v1/depositos/buscar?numero=...).
   */
  async getDepositoByNumero(numero: string, signal?: AbortSignal): Promise<DepositoJudicial> {
    return apiClient.get<DepositoJudicial>(
      `/depositos/buscar?numero=${encodeURIComponent(numero.trim())}`,
      undefined,
      signal
    )
  }

  /**
   * Consulta la versión vigente de un depósito judicial.
   */
  async getVersionVigenteDeposito(id: number, signal?: AbortSignal): Promise<DepositoVersion> {
    return apiClient.get<DepositoVersion>(`/depositos/${id}/version-vigente`, undefined, signal)
  }

  /**
   * Registra una solicitud de cambio cuatro ojos (POST /api/v1/solicitudes-cambio).
   *
   * TASK-77J: el registro de ANULACION_DEPOSITO está suspendido. El backend lo rechaza con 422; aquí tampoco se
   * envía, y se devuelve el mismo error institucional para que la interfaz lo muestre igual que la respuesta real.
   */
  async crearSolicitudCambio(data: RegistrarSolicitudCambioRequest): Promise<SolicitudCambio> {
    if (registroSuspendido(data?.tipoCambio)) {
      throw new ApiError(422, MENSAJE_REGISTRO_ANULACION_SUSPENDIDO)
    }
    return apiClient.post<SolicitudCambio>('/solicitudes-cambio', data)
  }

  /**
   * Registra un nuevo beneficiario judicial (requiere DEPOSITO_REGISTRAR).
   */
  async crearBeneficiario(data: RegistrarBeneficiarioRequest): Promise<BeneficiarioJudicial> {
    return apiClient.post<BeneficiarioJudicial>('/beneficiarios', data)
  }

  /**
   * Consulta un beneficiario judicial por ID (requiere DEPOSITO_REGISTRAR o DEPOSITO_VALIDAR).
   */
  async getBeneficiario(idBeneficiario: number, signal?: AbortSignal): Promise<BeneficiarioJudicial> {
    return apiClient.get<BeneficiarioJudicial>(`/beneficiarios/${idBeneficiario}`, undefined, signal)
  }

  /**
   * Busca un beneficiario por DNI (8 dígitos) vía POST sin exponer PII en URL ni query string.
   * Requiere DEPOSITO_REGISTRAR o DEPOSITO_VALIDAR.
   */
  async buscarBeneficiarioPorDni(dni: string, signal?: AbortSignal): Promise<BeneficiarioBusqueda> {
    return apiClient.post<BeneficiarioBusqueda>(
      '/beneficiarios/buscar',
      { dni: dni.trim() },
      undefined,
      signal
    )
  }

  /**
   * Crea una asociación beneficiario-expediente (requiere DEPOSITO_REGISTRAR).
   */
  async crearAsociacion(data: CrearAsociacionRequest): Promise<AsociacionBeneficiario> {
    return apiClient.post<AsociacionBeneficiario>('/asociaciones', data)
  }

  /**
   * Consulta una asociación beneficiario-expediente por su ID (requiere ASOCIACION_CONSULTAR).
   */
  async getAsociacion(idRelacion: number, signal?: AbortSignal): Promise<AsociacionBeneficiario> {
    return apiClient.get<AsociacionBeneficiario>(`/asociaciones/${idRelacion}`, undefined, signal)
  }

  /**
   * Lista las asociaciones vinculadas a un expediente (requiere ASOCIACION_CONSULTAR).
   */
  async getAsociacionesByExpediente(
    idExpediente: number,
    signal?: AbortSignal
  ): Promise<AsociacionBeneficiario[]> {
    return apiClient.get<AsociacionBeneficiario[]>(`/asociaciones/expediente/${idExpediente}`, undefined, signal)
  }

  /**
   * Consulta el historial de asociaciones de un beneficiario en un expediente (requiere ASOCIACION_CONSULTAR).
   */
  async getAsociacionHistorial(
    idBeneficiario: number,
    idExpediente: number,
    signal?: AbortSignal
  ): Promise<AsociacionBeneficiario[]> {
    return apiClient.get<AsociacionBeneficiario[]>(
      `/asociaciones/historial?idBeneficiario=${encodeURIComponent(String(idBeneficiario))}&idExpediente=${encodeURIComponent(String(idExpediente))}`,
      undefined,
      signal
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
  async getActuacionesSolicitud(idSolicitud: number, signal?: AbortSignal): Promise<SolicitudActuacion[]> {
    return apiClient.get<SolicitudActuacion[]>(`/solicitudes-cambio/${idSolicitud}/actuaciones`, undefined, signal)
  }

  /**
   * Lista el historial de solicitudes cuatro ojos asociadas a una relación (requiere ASOCIACION_CONSULTAR o ASOCIACION_REVOCAR_VALIDAR).
   */
  async getSolicitudesByAsociacion(idRelacion: number, signal?: AbortSignal): Promise<SolicitudCambio[]> {
    return apiClient.get<SolicitudCambio[]>(`/solicitudes-cambio/asociacion/${idRelacion}`, undefined, signal)
  }

  /**
   * Lista el historial de solicitudes de cambio asociadas a un depósito (requiere DEPOSITO_REGISTRAR o DEPOSITO_VALIDAR).
   */
  async getSolicitudesByDeposito(idDeposito: number, signal?: AbortSignal): Promise<SolicitudCambio[]> {
    return apiClient.get<SolicitudCambio[]>(`/solicitudes-cambio/deposito/${idDeposito}`, undefined, signal)
  }

  /**
   * Consulta una solicitud de cambio por ID.
   */
  async getSolicitudCambio(idSolicitud: number, signal?: AbortSignal): Promise<SolicitudCambio> {
    return apiClient.get<SolicitudCambio>(`/solicitudes-cambio/${idSolicitud}`, undefined, signal)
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
