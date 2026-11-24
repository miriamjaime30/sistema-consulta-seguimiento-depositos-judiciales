export interface DepositoJudicial {
  id: number
  expedienteId: number
  codigoDeposito: string
  monto: number
  moneda: string
  beneficiarioTipoDoc: string
  beneficiarioNumDoc: string
  beneficiarioNombres: string
  estado: string
  fechaEmision: string
  fechaEstado?: string
}

export interface CrearDepositoRequest {
  expedienteId: number
  codigoDeposito: string
  monto: number
  moneda: string
  beneficiarioTipoDoc: string
  beneficiarioNumDoc: string
  beneficiarioNombres: string
}
