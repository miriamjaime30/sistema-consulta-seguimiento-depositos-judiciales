import React from 'react'
import { History, ArrowRight } from 'lucide-react'
import { MiHistorialDepositoResponse } from '../../types/portalBeneficiario.types'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { Alert } from '../common/Alert'
import { formatEstadoLegible, formatFechaPortal } from '../../utils/portalBeneficiarioFormat'

export interface DepositoHistorialTimelineProps {
  historial: MiHistorialDepositoResponse[]
  highlighted?: boolean
}

export const DepositoHistorialTimeline: React.FC<DepositoHistorialTimelineProps> = ({
  historial,
  highlighted = false,
}) => {
  return (
    <section
      id="historial-deposito"
      aria-labelledby="historial-deposito-heading"
      className="pj-card"
      style={highlighted ? { borderColor: 'var(--pj-crimson)' } : undefined}
    >
      <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '1rem' }}>
        <History size={18} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
        <h2 id="historial-deposito-heading" style={{ fontSize: '1.15rem', margin: 0 }}>
          Historial Cronológico de Cambios de Estado
        </h2>
      </div>

      {historial.length === 0 ? (
        <Alert variant="info">
          Este depósito aún no registra transiciones históricas adicionales.
        </Alert>
      ) : (
        <ol className="pj-portal-timeline">
          {historial.map((item) => (
            <li key={item.idHistorial} className="pj-portal-timeline-item">
              <div
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  alignItems: 'center',
                  flexWrap: 'wrap',
                  gap: '0.5rem',
                }}
              >
                <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', flexWrap: 'wrap' }}>
                  {item.estadoAnterior ? (
                    <>
                      <Badge variant={mapEstadoToBadgeVariant(item.estadoAnterior)}>
                        {formatEstadoLegible(item.estadoAnterior)}
                      </Badge>
                      <ArrowRight size={14} aria-hidden="true" />
                    </>
                  ) : (
                    <span style={{ fontSize: '0.82rem', fontWeight: 600, color: 'var(--pj-slate-muted)' }}>
                      Registro inicial →
                    </span>
                  )}
                  <Badge variant={mapEstadoToBadgeVariant(item.estadoNuevo)}>
                    {formatEstadoLegible(item.estadoNuevo)}
                  </Badge>
                </div>

                <time dateTime={item.fechaCambio} style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)' }}>
                  {formatFechaPortal(item.fechaCambio, true)}
                </time>
              </div>
            </li>
          ))}
        </ol>
      )}
    </section>
  )
}
