import React from 'react'

export interface BadgeProps {
  children: React.ReactNode
  variant?: 'success' | 'warning' | 'danger' | 'info' | 'neutral'
  className?: string
}

export const Badge: React.FC<BadgeProps> = ({
  children,
  variant = 'neutral',
  className = '',
}) => {
  return (
    <span className={`pj-badge pj-badge-${variant} ${className}`}>
      {children}
    </span>
  )
}

export const mapEstadoToBadgeVariant = (estado?: string): 'success' | 'warning' | 'danger' | 'info' | 'neutral' => {
  if (!estado) return 'neutral'
  const e = estado.toUpperCase()
  if (
    [
      'EN_TRAMITE',
      'TRAMITE',
      'ACTIVO',
      'PROCESADO',
      'REGISTRADO',
      'APROBADA',
      'APROBADO',
      'DISPONIBLE_COBRO',
    ].includes(e)
  ) {
    return 'success'
  }
  if (['EN_EJECUCION', 'AUDIENCIA', 'PENDIENTE', 'PENDIENTE_PROVEIDO', 'EN_PROCESO', 'OBSERVADA'].includes(e)) {
    return 'warning'
  }
  if (['SENTENCIA', 'CONCLUIDO', 'FINAL', 'COBRADO_TOTAL'].includes(e)) {
    return 'info'
  }
  if (['ANOMALIA', 'RECHAZADO', 'RECHAZADA', 'FALLIDO', 'OBSERVADO', 'REVOCADO', 'ANULADO'].includes(e)) {
    return 'danger'
  }
  return 'neutral'
}
