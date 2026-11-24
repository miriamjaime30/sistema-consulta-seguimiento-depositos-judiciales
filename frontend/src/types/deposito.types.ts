/**
 * Depósito judicial en judicial-service (DepositoResponse.java).
 */
export interface DepositoJudicial {
  idDeposito: number
  idExpediente: number | null
  idBeneficiario: number | null
  numeroDeposito: string
  depositante: string
  moneda: string
  monto: number
  estadoDeposito: string
  fechaEmision: string
  versionControl: number
  creadoEn: string
  actualizadoEn: string
}

/**
 * DTO de entrada para registrar depósito judicial (RegistrarDepositoRequest.java).
 */
export interface CrearDepositoRequest {
  idExpediente: number
  idBeneficiario?: number | null
  numeroDeposito: string
  depositante: string
  moneda?: string
  monto: number
  fechaEmision: string
  organoJurisdiccional: string
  secretario: string
  demandante: string
  demandado: string
  motivoDeposito?: string
}
