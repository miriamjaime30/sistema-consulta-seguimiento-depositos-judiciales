import React from 'react'
import { ExpedienteTimeline } from '../../types/expediente.types'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { Clock, CheckCircle2, AlertOctagon, GitCommit } from 'lucide-react'

export interface TimelineViewProps {
  timeline: ExpedienteTimeline
}

export const TimelineView: React.FC<TimelineViewProps> = ({ timeline }) => {
  const formatDate = (dateString?: string) => {
    if (!dateString) return 'Sin fecha'
    try {
      return new Intl.DateTimeFormat('es-PE', {
        dateStyle: 'medium',
        timeStyle: 'medium',
      }).format(new Date(dateString))
    } catch {
      return dateString
    }
  }

  return (
    <div className="pj-card">
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '1.5rem', borderBottom: '1px solid var(--pj-border)', paddingBottom: '1rem' }}>
        <div>
          <h3 style={{ fontSize: '1.2rem' }}>Línea de Tiempo Jurisdiccional</h3>
          <p style={{ fontSize: '0.85rem', marginTop: '0.2rem' }}>
            Secuencia causal estricta de versiones procesadas en orden monotónico ascendente.
          </p>
        </div>

        <div style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)' }}>
          {timeline.totalVersionesRegistradas} evento(s) registrado(s)
        </div>
      </div>

      {/* Alerta de versiones faltantes (gaps) */}
      {!timeline.historialCompleto && timeline.versionesFaltantes && timeline.versionesFaltantes.length > 0 && (
        <div
          role="alert"
          style={{
            backgroundColor: 'var(--pj-warning-bg)',
            border: '1px solid var(--pj-warning-border)',
            borderRadius: 'var(--radius-sm)',
            padding: '0.85rem 1rem',
            marginBottom: '1.5rem',
            display: 'flex',
            alignItems: 'center',
            gap: '0.65rem',
            color: 'var(--pj-warning)',
            fontSize: '0.875rem',
          }}
        >
          <AlertOctagon size={18} />
          <div>
            <strong>Discontinuidad causal detectada:</strong> Faltan las versiones{' '}
            {timeline.versionesFaltantes.join(', ')} del expediente en la proyección.
          </div>
        </div>
      )}

      {/* Listado cronológico vertical */}
      <div style={{ position: 'relative', paddingLeft: '2rem' }}>
        {/* Línea vertical conectora continua */}
        <div
          style={{
            position: 'absolute',
            left: '11px',
            top: '8px',
            bottom: '8px',
            width: '2px',
            backgroundColor: 'var(--pj-border-strong)',
          }}
          aria-hidden="true"
        />

        {timeline.versiones.map((v, index) => {
          const isLatest = index === timeline.versiones.length - 1
          return (
            <div
              key={v.aggregateVersion}
              style={{
                position: 'relative',
                marginBottom: isLatest ? 0 : '1.75rem',
              }}
            >
              {/* Nodo indicador en la línea */}
              <div
                style={{
                  position: 'absolute',
                  left: '-2rem',
                  top: '2px',
                  width: '24px',
                  height: '24px',
                  borderRadius: '50%',
                  backgroundColor: isLatest ? 'var(--pj-crimson)' : 'var(--pj-paper)',
                  border: `2px solid ${isLatest ? 'var(--pj-crimson)' : 'var(--pj-slate)'}`,
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                  color: isLatest ? '#ffffff' : 'var(--pj-slate)',
                  boxShadow: 'var(--shadow-subtle)',
                }}
                aria-hidden="true"
              >
                {isLatest ? <CheckCircle2 size={13} /> : <GitCommit size={13} />}
              </div>

              {/* Contenido del evento */}
              <div
                style={{
                  backgroundColor: isLatest ? 'var(--pj-sand-light)' : 'var(--pj-paper)',
                  border: `1px solid ${isLatest ? 'var(--pj-crimson-light)' : 'var(--pj-border)'}`,
                  borderRadius: 'var(--radius-sm)',
                  padding: '1rem',
                  boxShadow: 'var(--shadow-subtle)',
                }}
              >
                <div
                  style={{
                    display: 'flex',
                    justifyContent: 'space-between',
                    alignItems: 'flex-start',
                    flexWrap: 'wrap',
                    gap: '0.5rem',
                    marginBottom: '0.5rem',
                  }}
                >
                  <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
                    <span
                      style={{
                        fontFamily: 'var(--font-mono)',
                        fontSize: '0.85rem',
                        fontWeight: 700,
                        backgroundColor: 'var(--pj-sand)',
                        padding: '0.15rem 0.45rem',
                        borderRadius: 'var(--radius-xs)',
                        color: 'var(--pj-slate-dark)',
                      }}
                    >
                      v{v.aggregateVersion}
                    </span>
                    <span style={{ fontWeight: 600, fontSize: '0.95rem', color: 'var(--pj-slate-dark)' }}>
                      {v.estado || 'ACTUALIZACIÓN'}
                    </span>
                  </div>

                  <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
                    <Badge variant={mapEstadoToBadgeVariant(v.estado)}>
                      {v.estado}
                    </Badge>
                    <span
                      style={{
                        fontSize: '0.75rem',
                        color: 'var(--pj-slate-muted)',
                        backgroundColor: 'var(--pj-sand)',
                        padding: '0.15rem 0.4rem',
                        borderRadius: '2px',
                        textTransform: 'uppercase',
                      }}
                    >
                      {v.causalStatus}
                    </span>
                  </div>
                </div>

                <div
                  style={{
                    display: 'grid',
                    gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))',
                    gap: '0.75rem',
                    fontSize: '0.85rem',
                    marginTop: '0.75rem',
                    paddingTop: '0.75rem',
                    borderTop: '1px solid var(--pj-border)',
                  }}
                >
                  <div>
                    <span style={{ color: 'var(--pj-slate-muted)' }}>Materia: </span>
                    <span style={{ fontWeight: 500 }}>{v.materia || 'Civil'}</span>
                  </div>

                  <div>
                    <span style={{ color: 'var(--pj-slate-muted)' }}>Órgano: </span>
                    <span style={{ fontWeight: 500 }}>{v.tipoOrgano}</span>
                  </div>

                  <div style={{ display: 'flex', alignItems: 'center', gap: '0.35rem', color: 'var(--pj-slate-light)' }}>
                    <Clock size={14} style={{ color: 'var(--pj-slate-muted)' }} />
                    <span>{formatDate(v.fechaActualizacion || v.fechaRegistro)}</span>
                  </div>
                </div>
              </div>
            </div>
          )
        })}
      </div>
    </div>
  )
}
