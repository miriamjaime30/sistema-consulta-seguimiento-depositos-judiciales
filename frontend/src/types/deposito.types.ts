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
 * Versión de depósito judicial (DepositoVersionResponse.java).
 */
export interface DepositoVersion {
  idVersion: number
  idDeposito: number | null
  numeroDeposito: string
  depositante: string
  moneda: string
  monto: number
  organoJurisdiccional: string
  secretario: string
  demandante: string
  demandado: string
  motivoDeposito?: string | null
  proveidoArchivoUuid?: string | null
  esVigente: boolean
  creadoEn: string
}
