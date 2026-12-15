/**
 * Etiquetas institucionales del diagnóstico de eventos del área de administración (TASK-105 / H7).
 *
 * Traducen los valores que devuelve GET /reports/events/{eventId}/status
 * (reports.fn_consultar_estado_evento). Solo se incluyen valores comprobados en el backend;
 * un valor desconocido se presenta con una etiqueta neutral, sin mostrar el código técnico.
 * Los valores originales no se modifican: se transforman únicamente al mostrarlos.
 */

export const NO_DISPONIBLE = 'No disponible'

function normalizar(valor?: string | null): string | null {
  if (typeof valor !== 'string') return null
  const limpio = valor.trim().toUpperCase()
  return limpio ? limpio : null
}

function etiquetar(
  valor: string | null | undefined,
  tabla: Record<string, string>,
  desconocido: string,
  vacio: string
): string {
  const codigo = normalizar(valor)
  if (!codigo) return vacio
  return tabla[codigo] ?? desconocido
}

// CHECK de reports.inbox_deduplicacion.estado_inbox (V2) y transiciones de V5.
const ESTADOS_RECEPCION: Record<string, string> = {
  RESERVADO: 'Recibido',
  VALIDADO: 'Validado',
  EN_PROCESO: 'En procesamiento',
  PROCESADO: 'Procesado',
  ANOMALO: 'Con anomalía',
  DESCARTADO: 'Descartado',
}

// Literales registrados por InboxEventProcessor y EventIngestionService (reports-service).
const TIPOS_ANOMALIA: Record<string, string> = {
  MALFORMED_PAYLOAD: 'Mensaje con formato no válido',
  DESBORDAMIENTO_IEEE754: 'Valor numérico fuera de rango',
  VIOLACION_SCHEMA_ECST: 'Estructura del evento no válida',
  COLISION_IDENTIDAD: 'Identificador repetido con contenido distinto',
  REINTENTOS_AGOTADOS: 'Reintentos de procesamiento agotados',
  CONFLICTO_CAUSAL_VERSION: 'Conflicto de versión del registro',
}

// CHECK chk_anomalia_severidad de reports.anomalia_evento (V3).
const SEVERIDADES: Record<string, string> = {
  CRITICA: 'Crítica',
  ALTA: 'Alta',
  MEDIA: 'Media',
  BAJA: 'Baja',
}

// Tipos de agregado publicados por judicial-service (expediente, deposito_judicial, solicitud_cambio)
// y el valor «EXPEDIENTE» con que reports registra los mensajes mal formados.
const TIPOS_REGISTRO: Record<string, string> = {
  EXPEDIENTE: 'Expediente',
  DEPOSITO_JUDICIAL: 'Depósito judicial',
  SOLICITUD_CAMBIO: 'Solicitud de cambio',
}

/** Estado de recepción del evento (`estadoInbox`). */
export function etiquetaEstadoRecepcion(estado?: string | null): string {
  return etiquetar(estado, ESTADOS_RECEPCION, 'Estado no reconocido', NO_DISPONIBLE)
}

/** Tipo de anomalía (`tipoAnomalia`). Sin valor se presenta como «No especificada». */
export function etiquetaTipoAnomalia(tipo?: string | null): string {
  return etiquetar(tipo, TIPOS_ANOMALIA, 'Tipo de anomalía no reconocido', 'No especificada')
}

/** Severidad de la anomalía (`severidadAnomalia`). */
export function etiquetaSeveridadAnomalia(severidad?: string | null): string {
  return etiquetar(severidad, SEVERIDADES, 'Severidad no reconocida', NO_DISPONIBLE)
}

/** Tipo del registro relacionado con el evento (`aggregateType`). */
export function etiquetaTipoRegistro(tipo?: string | null): string {
  return etiquetar(tipo, TIPOS_REGISTRO, 'Tipo de registro no reconocido', NO_DISPONIBLE)
}
