import { CrearDepositoRequest, DepositoJudicial } from '../types/deposito.types'
import { CrearExpedienteRequest, ExpedienteJudicial } from '../types/expediente.types'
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
}

export const judicialService = new JudicialService()
