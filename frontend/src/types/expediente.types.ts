/**
 * Versión individual de expediente procesada en reports-service (ExpedienteVersionDto.java).
 */
export interface ExpedienteVersion {
  version: number
  numeroExpediente: string
  distritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
  estado: string
  materia: string
  fechaRegistro: string
  fechaActualizacion: string
  causalStatus: string
}

/**
 * Línea de tiempo causal de versiones del expediente (ExpedienteTimelineResponseDto.java).
 */
export interface ExpedienteTimeline {
  expedienteId: number
  numeroExpediente: string
  totalVersionesRegistradas: number
  primeraVersionRegistrada: number
  ultimaVersionRegistrada: number
  historialCompleto: boolean
  versionesFaltantes: number[]
  versionesFaltantesTruncadas: boolean
  totalVersionesFaltantes: number
  versiones: ExpedienteVersion[]
}

/**
 * Resumen consolidado del último estado conocido del expediente (ExpedienteResumenResponseDto.java).
 */
export interface ExpedienteResumen {
  expedienteId: number
  numeroExpediente: string
  distritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
  estadoActual: string
  materia: string
  fechaRegistro: string
  fechaUltimaActualizacion: string
  ultimaVersion: number
  totalVersiones: number
  primeraVersion: number
  esHistorialCompleto: boolean
  tieneAnomalias: boolean
}

/**
 * Expediente judicial en judicial-service (ExpedienteResponse.java).
 */
export interface ExpedienteJudicial {
  idExpediente: number
  numeroExpediente: string
  anio: number
  codigoDistritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
  estado: string
  materia?: string | null
  juez?: string | null
  secretario?: string | null
  creadoEn: string
  actualizadoEn: string
  versionAgregado?: number | null
}

/**
 * DTO de entrada para registrar expediente (RegistrarExpedienteRequest.java).
 */
export interface CrearExpedienteRequest {
  numeroExpediente: string
  anio: number
  codigoDistritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
  materia?: string
  juez?: string
  secretario?: string
}

/**
 * Estado de asociación beneficiario-expediente en judicial-service (EstadoAsociacion.java).
 */
export type EstadoAsociacion = 'ACTIVO' | 'INACTIVO' | 'REVOCADO'

/**
 * Respuesta de asociación beneficiario-expediente (AsociacionResponse.java).
 */
export interface AsociacionBeneficiario {
  idRelacion: number
  idBeneficiario: number
  idExpediente: number
  relacionExpediente: string
  fechaInicio: string
  fechaFin?: string | null
  estadoAsociacion: EstadoAsociacion
  autorizado: boolean
  motivoDesvinculacion?: string | null
  creadoEn: string
  idUsuarioRegistra?: string | null
  idUsuarioRevoca?: string | null
  idSolicitudRevocacion?: number | null
}

/**
 * Solicitud para revocar una asociación mediante flujo cuatro ojos (SolicitarRevocacionAsociacionRequest.java).
 */
export interface SolicitarRevocacionAsociacionRequest {
  motivo: string
  documentoHashSha256?: string | null
}

/**
 * Estado y respuesta de una solicitud de cambio cuatro ojos (SolicitudCambioResponse.java).
 */
export type EstadoSolicitudCambio = 'PENDIENTE' | 'APROBADA' | 'OBSERVADA' | 'RECHAZADA'

export type TipoCambioSolicitud =
  | 'ALTA_DEPOSITO'
  | 'MODIFICACION_DEPOSITO'
  | 'ANULACION_DEPOSITO'
  | 'REVOCACION_ASOCIACION'

export interface SolicitudCambio {
  idSolicitudCambio: number
  idDeposito?: number | null
  idExpediente?: number | null
  idRelacion?: number | null
  idUsuarioRegistra: string
  idUsuarioValida?: string | null
  tipoCambio: TipoCambioSolicitud
  datosPropuestos: string
  estadoSolicitud: EstadoSolicitudCambio
  fechaRegistro: string
  fechaValidacion?: string | null
  motivoObservacion?: string | null
  idUsuarioObserva?: string | null
  fechaObservacion?: string | null
  idUsuarioSubsana?: string | null
  fechaSubsanacion?: string | null
  respuestaSubsanacion?: string | null
  documentoSubsanacionHashSha256?: string | null
  motivoResolucion?: string | null
  rondaRevision?: number
  validadoresObservadores?: string[]
  /** TASK-77G: número de negocio del expediente vinculado. */
  numeroExpediente?: string | null
  /** TASK-77G: número de negocio del depósito vinculado (MODIFICACION/ANULACION). */
  numeroDeposito?: string | null
  /**
   * TASK-77G: instantánea JSON capturada por el servidor al registrar MODIFICACION/ANULACION, depurada (solo
   * campos de negocio y `tieneProveido`). Nunca la envía el solicitante.
   */
  datosAnteriores?: string | null
  /** TASK-77G: solo en la consulta de revisión de MODIFICACION; si la versión base sigue vigente. */
  versionBaseVigente?: boolean | null
  /** TASK-77G: nombre del beneficiario vinculado (solo en la consulta de revisión). */
  beneficiarioNombre?: string | null
  /** TASK-77G: DNI del beneficiario enmascarado por el servidor (solo en la consulta de revisión). */
  beneficiarioDniEnmascarado?: string | null
}

export interface SubsanarRevocacionRequest {
  respuesta: string
  presentaDocumento?: boolean
  documentoHashSha256?: string | null
}

export interface SolicitudActuacion {
  idActuacion: number
  idSolicitudCambio: number
  idUsuario: string
  accion: string
  tipoActuacion: string
  estadoAnterior?: string | null
  estadoNuevo?: string | null
  rondaRevision?: number | null
  motivoObservacion?: string | null
  respuestaSubsanacion?: string | null
  motivoResolucion?: string | null
  documentoHashSha256?: string | null
  fechaActuacion: string
}

export interface DecisionSolicitudRequest {
  motivo: string
}

export interface SolicitudCambioDatosRevocacion {
  accion?: string
  estadoAsociacion?: string
  autorizado?: boolean
  motivo?: string
}

export const SHA256_HEX_REGEX = /^[a-fA-F0-9]{64}$/

/**
 * Parsea de forma segura el payload JSON de datosPropuestos de una solicitud.
 */
export const parseDatosPropuestosRevocacion = (
  datosPropuestos?: string | null
): SolicitudCambioDatosRevocacion | null => {
  if (!datosPropuestos) return null
  const trimmed = datosPropuestos.trim()
  if (!trimmed || !trimmed.startsWith('{')) return null
  try {
    const parsed = JSON.parse(trimmed) as SolicitudCambioDatosRevocacion
    return typeof parsed === 'object' && parsed !== null ? parsed : null
  } catch {
    return null
  }
}

/** Texto neutral cuando una solicitud no tiene un motivo explícito y válido. */
export const SIN_MOTIVO_ESPECIFICADO = 'Sin motivo especificado'

/**
 * TASK-102: campo de datosPropuestos que contiene el motivo legible de cada tipo de solicitud,
 * según los payloads reales:
 * - REVOCACION_ASOCIACION: `motivo` (SolicitudCambioService, propuesta de revocación).
 * - ANULACION_DEPOSITO: `motivo` (DepositoSolicitudPayloadValidator, CAMPOS_ANULACION).
 * - MODIFICACION_DEPOSITO: `motivoCambio` (obligatorio en el validador del backend).
 * - ALTA_DEPOSITO: `motivoDeposito` (opcional; el alta no tiene un motivo de cambio propio).
 * Sin tipo conocido solo se acepta `motivo`.
 */
const CAMPO_MOTIVO_POR_TIPO: Record<TipoCambioSolicitud, string> = {
  REVOCACION_ASOCIACION: 'motivo',
  ANULACION_DEPOSITO: 'motivo',
  MODIFICACION_DEPOSITO: 'motivoCambio',
  ALTA_DEPOSITO: 'motivoDeposito',
}

const UUID_COMPLETO_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/**
 * Extrae el motivo legible de datosPropuestos según el tipo de solicitud.
 * Nunca devuelve el contenido completo de datosPropuestos: si no hay un motivo explícito y válido
 * (texto no vacío que no sea JSON, un UUID ni un hash), devuelve una cadena vacía.
 */
export const extractSolicitudMotivo = (
  datosPropuestos?: string | null,
  tipoCambio?: TipoCambioSolicitud | string | null
): string => {
  if (!datosPropuestos) return ''
  const parsed = parseDatosPropuestosRevocacion(datosPropuestos) as Record<string, unknown> | null
  if (!parsed || Array.isArray(parsed)) return ''
  const campo =
    (tipoCambio && CAMPO_MOTIVO_POR_TIPO[tipoCambio as TipoCambioSolicitud]) || 'motivo'
  const valor = parsed[campo]
  if (typeof valor !== 'string') return ''
  const motivo = valor.trim()
  if (!motivo) return ''
  if (motivo.startsWith('{') || motivo.startsWith('[')) return ''
  if (UUID_COMPLETO_REGEX.test(motivo) || SHA256_HEX_REGEX.test(motivo)) return ''
  return motivo
}

/**
 * Respuesta de beneficiario judicial (BeneficiarioResponse.java).
 */
export interface BeneficiarioJudicial {
  idBeneficiario: number
  idUsuario?: string | null
  dni: string
  nombres: string
  apellidos: string
  telefono?: string | null
  correo?: string | null
  direccion?: string | null
  creadoEn: string
}

/**
 * Respuesta mínima de búsqueda de beneficiario por DNI (BeneficiarioBusquedaResponse.java).
 */
export interface BeneficiarioBusqueda {
  idBeneficiario: number
  dni: string
  nombres: string
  apellidos: string
}

/**
 * DTO de entrada para registrar beneficiario (RegistrarBeneficiarioRequest.java).
 */
export interface RegistrarBeneficiarioRequest {
  dni: string
  nombres: string
  apellidos: string
  telefono?: string
  correo?: string
  direccion?: string
}

/**
 * DTO de entrada para crear asociación beneficiario-expediente (CrearAsociacionRequest.java).
 */
export interface CrearAsociacionRequest {
  idBeneficiario: number
  idExpediente: number
  relacionExpediente: string
  fechaInicio?: string
  fechaFin?: string
  observacion?: string
  /**
   * TASK-UX-03C (D5): número oficial verificado en pantalla (obligatorio); el backend comprueba siempre que
   * corresponda a idExpediente.
   */
  numeroExpedienteVerificado: string
  /** TASK-UX-03C (D5): DNI verificado en pantalla (obligatorio); el backend comprueba que corresponda a idBeneficiario. */
  dniBeneficiarioVerificado: string
}

/**
 * DTO de entrada para registrar solicitud de cambio cuatro ojos (RegistrarSolicitudCambioRequest.java).
 */
export interface RegistrarSolicitudCambioRequest {
  idDeposito: number | null
  idExpediente: number | null
  idRelacion: number | null
  tipoCambio: TipoCambioSolicitud
  datosAnteriores: string | null
  datosPropuestos: string
  documentoHashSha256?: string | null
}
