import React from 'react'
import { ExpedienteTimeline } from '../../types/expediente.types'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { Clock, CheckCircle2, AlertOctagon, GitCommit } from 'lucide-react'
import { etiquetaEstado } from '../../utils/etiquetasUI'

const NO_REGISTRADO = 'No registrado'

/** Muestra el dato recibido o «No registrado»; nunca sustituye por valores supuestos. */
const valorRegistrado = (valor?: string | null): string => {
  if (typeof valor !== 'string') return NO_REGISTRADO
  const limpio = valor.trim()
  return limpio ? limpio : NO_REGISTRADO
}

export interface TimelineViewProps {
  timeline: ExpedienteTimeline
}

export const TimelineView: React.FC<TimelineViewProps> = ({ timeline }) => {
  const formatDate = (dateString?: string) => {
    if (!dateString) return 'Fecha no registrada'
    const fecha = new Date(dateString)
    if (Number.isNaN(fecha.getTime())) return 'Fecha no registrada'
    return new Intl.DateTimeFormat('es-PE', {
      dateStyle: 'medium',
      timeStyle: 'medium',
    }).format(fecha)
  }

  const total = timeline.totalVersionesRegistradas
  const totalFaltantes =
    typeof timeline.totalVersionesFaltantes === 'number' && timeline.totalVersionesFaltantes > 0
      ? timeline.totalVersionesFaltantes
      : timeline.versionesFaltantes?.length ?? 0

  return (
    <div className="pj-card">
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '1.5rem', borderBottom: '1px solid var(--pj-border)', paddingBottom: '1rem' }}>
        <div>
          <h3 style={{ fontSize: '1.2rem' }}>Historial del expediente</h3>
          <p style={{ fontSize: '0.85rem', marginTop: '0.2rem' }}>
            Actualizaciones registradas del expediente, de la más antigua a la más reciente.
          </p>
        </div>

        <div style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)' }}>
          {total === 1 ? '1 actualización registrada' : `${total} actualizaciones registradas`}
        </div>
      </div>

      {/* Aviso de actualizaciones faltantes en el historial registrado */}
      {!timeline.historialCompleto && totalFaltantes > 0 && (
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
          <AlertOctagon size={18} aria-hidden="true" />
          <div>
            <strong>Historial incompleto:</strong>{' '}
            {totalFaltantes === 1
              ? 'falta 1 actualización del expediente en el historial registrado.'
              : `faltan ${totalFaltantes} actualizaciones del expediente en el historial registrado.`}
          </div>
        </div>
      )}

      {timeline.versiones.length === 0 && (
        <p style={{ fontSize: '0.9rem', color: 'var(--pj-slate-muted)' }}>
          No hay actualizaciones registradas para este expediente.
        </p>
      )}

      {/* Listado cronológico vertical */}
      <div style={{ position: 'relative', paddingLeft: '2rem' }} hidden={timeline.versiones.length === 0}>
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
              key={`${v.version}-${index}`}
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
                  <span style={{ fontWeight: 600, fontSize: '0.95rem', color: 'var(--pj-slate-dark)' }}>
                    Actualización N.º {v.version}
                  </span>

                  {/* El estado interno de procesamiento (causalStatus) no se muestra al usuario. */}
                  <Badge variant={mapEstadoToBadgeVariant(v.estado)}>
                    {valorRegistrado(v.estado) === NO_REGISTRADO ? 'Estado no registrado' : etiquetaEstado(v.estado)}
                  </Badge>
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
                    <span style={{ fontWeight: 500 }}>{valorRegistrado(v.materia)}</span>
                  </div>

                  <div>
                    <span style={{ color: 'var(--pj-slate-muted)' }}>Órgano: </span>
                    <span style={{ fontWeight: 500 }}>{valorRegistrado(v.tipoOrgano)}</span>
                  </div>

                  <div style={{ display: 'flex', alignItems: 'center', gap: '0.35rem', color: 'var(--pj-slate-light)' }}>
                    <Clock size={14} style={{ color: 'var(--pj-slate-muted)' }} aria-hidden="true" />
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
