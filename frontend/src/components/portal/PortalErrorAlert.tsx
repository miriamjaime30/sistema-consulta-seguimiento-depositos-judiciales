import React from 'react'
import { Link } from 'react-router-dom'
import { Alert } from '../common/Alert'
import { Button } from '../common/Button'

export interface PortalErrorAlertProps {
  status?: number
  message: string
  hasStaleData?: boolean
  notFoundBackTo?: string
  notFoundBackLabel?: string
  onRetry?: () => void
}

export const PortalErrorAlert: React.FC<PortalErrorAlertProps> = ({
  status,
  message,
  hasStaleData = false,
  notFoundBackTo,
  notFoundBackLabel = 'Volver al listado',
  onRetry,
}) => {
  const title =
    status === 403
      ? 'Acceso Denegado (HTTP 403)'
      : status === 404
        ? 'Registro No Disponible (HTTP 404)'
        : 'No se pudo completar la consulta'

  return (
    <Alert variant={status === 404 ? 'warning' : 'danger'} title={title}>
      <p style={{ margin: 0, lineHeight: 1.5 }}>{message}</p>
      {hasStaleData && status !== 401 && status !== 403 && (
        <p style={{ margin: '0.55rem 0 0', fontSize: '0.85rem', fontWeight: 600, lineHeight: 1.45 }}>
          Aviso: los registros visibles debajo corresponden a la última consulta exitosa previa y no reflejan la solicitud actual.
        </p>
      )}
      <div style={{ marginTop: '0.85rem', display: 'flex', flexWrap: 'wrap', gap: '0.65rem' }}>
        {onRetry && status !== 403 && status !== 404 && (
          <Button type="button" size="sm" variant="secondary" onClick={onRetry}>
            Reintentar consulta
          </Button>
        )}
        {notFoundBackTo && (
          <Link to={notFoundBackTo} className="pj-btn pj-btn-outline pj-btn-sm">
            {notFoundBackLabel}
          </Link>
        )}
      </div>
    </Alert>
  )
}
