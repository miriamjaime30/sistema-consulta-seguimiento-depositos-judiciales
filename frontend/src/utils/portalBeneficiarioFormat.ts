import type { MiDepositoResumenResponse } from '../types/portalBeneficiario.types'

const ESTADO_LABELS: Record<string, string> = {
  EN_TRAMITE: 'En trámite',
  TRAMITE: 'En trámite',
  EN_EJECUCION: 'En ejecución',
  CONCLUIDO: 'Concluido',
  SENTENCIA: 'Sentencia',
  ARCHIVADO: 'Archivado',
  PENDIENTE_PROVEIDO: 'Pendiente de proveído',
  DISPONIBLE_COBRO: 'Disponible para cobro',
  COBRADO_TOTAL: 'Cobrado total',
  OBSERVADO: 'Observado',
  ANULADO: 'Anulado',
  ACTIVO: 'Activo',
  REVOCADO: 'Revocado',
}

export const ESTADOS_DEPOSITO_FILTRO: ReadonlyArray<{ value: string; label: string }> = [
  { value: '', label: 'Todos los estados' },
  { value: 'PENDIENTE_PROVEIDO', label: 'Pendiente de proveído' },
  { value: 'DISPONIBLE_COBRO', label: 'Disponible para cobro' },
  { value: 'COBRADO_TOTAL', label: 'Cobrado total' },
  { value: 'OBSERVADO', label: 'Observado' },
  { value: 'ANULADO', label: 'Anulado' },
]

export function formatEstadoLegible(estado?: string | null): string {
  if (!estado || !estado.trim()) return 'No especificado'
  const normalized = estado.trim().toUpperCase()
  if (ESTADO_LABELS[normalized]) {
    return ESTADO_LABELS[normalized]
  }
  return normalized
    .toLowerCase()
    .split('_')
    .map((part) => (part ? part.charAt(0).toUpperCase() + part.slice(1) : ''))
    .join(' ')
}

export function formatMonedaMonto(monto?: number | null, moneda = 'PEN'): string {
  if (typeof monto !== 'number' || !Number.isFinite(monto)) {
    return '—'
  }
  const currency = moneda?.trim().toUpperCase() || 'PEN'
  try {
    return new Intl.NumberFormat('es-PE', {
      style: 'currency',
      currency,
      minimumFractionDigits: 2,
      maximumFractionDigits: 2,
    }).format(monto)
  } catch {
    return `${currency} ${monto.toFixed(2)}`
  }
}

export function formatFechaPortal(valor?: string | null, includeTime = false): string {
  if (!valor || !valor.trim()) return 'No registrado'
  const parsed = new Date(valor)
  if (Number.isNaN(parsed.getTime())) {
    return valor
  }
  try {
    return new Intl.DateTimeFormat('es-PE', {
      day: '2-digit',
      month: '2-digit',
      year: 'numeric',
      ...(includeTime ? { hour: '2-digit', minute: '2-digit' } : {}),
    }).format(parsed)
  } catch {
    return valor
  }
}

/**
 * Regla obligatoria de verificación honesta:
 * nunca inferir verificación desde fechaRegistro, fechaPublicacionVersion ni fechaUltimaAprobacion.
 * Si falta fechaUltimaVerificacion o es null, se considera NO verificado.
 */
export function isDepositoVerificado(
  deposito?: Pick<MiDepositoResumenResponse, 'verificado' | 'fechaUltimaVerificacion'> | null
): boolean {
  if (!deposito) return false
  return (
    deposito.verificado === true &&
    typeof deposito.fechaUltimaVerificacion === 'string' &&
    deposito.fechaUltimaVerificacion.trim().length > 0
  )
}
