export type MiExpedienteSortField =
  | 'fechaAsociacion'
  | 'numeroExpediente'
  | 'anio'
  | 'estado'

export type MiDepositoSortField =
  | 'creadoEn'
  | 'fechaEmision'
  | 'numeroDeposito'
  | 'monto'
  | 'estadoDeposito'

export type SortDirection = 'asc' | 'desc'

export interface MiExpedienteResponse {
  idExpediente: number
  numeroExpediente: string
  anio?: number
  codigoDistritoJudicial?: string
  tipoOrgano?: string
  especialidad?: string
  numeroJuzgado?: string
  estado?: string
  materia?: string
  juez?: string
  secretario?: string
  relacionExpediente?: string
  fechaAsociacion?: string
  fechaInicio?: string
  fechaFin?: string
}

export interface MiDepositoResumenResponse {
  idDeposito: number
  idExpediente: number
  numeroExpediente: string
  numeroDeposito: string
  depositante?: string
  moneda?: string
  monto: number
  estadoDeposito?: string
  fechaEmision?: string
  fechaRegistro?: string
  idVersionVigente?: number
  fechaPublicacionVersion?: string
  fechaUltimaAprobacion?: string
  verificado: boolean
  fechaUltimaVerificacion?: string | null
}

export interface MiDepositoDetalleResponse extends MiDepositoResumenResponse {
  organoJurisdiccional?: string
  secretario?: string
  demandante?: string
  demandado?: string
  motivoDeposito?: string
}

export interface MiHistorialDepositoResponse {
  idHistorial: number
  estadoAnterior?: string | null
  estadoNuevo: string
  fechaCambio: string
}

export interface MisExpedientesQueryParams {
  page?: number
  size?: number
  sort?: string
  signal?: AbortSignal
}

export interface MisDepositosQueryParams {
  idExpediente?: number
  estado?: string
  page?: number
  size?: number
  sort?: string
  signal?: AbortSignal
}
