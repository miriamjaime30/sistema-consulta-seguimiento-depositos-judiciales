import React from 'react'
import { ExpedienteResumen } from '../../types/expediente.types'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { CheckCircle2, AlertTriangle, Calendar, Layers, Scale, Landmark } from 'lucide-react'

export interface ResumenCardProps {
  resumen: ExpedienteResumen
}

export const ResumenCard: React.FC<ResumenCardProps> = ({ resumen }) => {
  const formatDate = (dateString?: string) => {
    if (!dateString) return 'No registrada'
    try {
      return new Intl.DateTimeFormat('es-PE', {
        dateStyle: 'medium',
        timeStyle: 'short',
      }).format(new Date(dateString))
    } catch {
      return dateString
    }
  }

  return (
    <div className="pj-card" style={{ marginBottom: '1.5rem' }}>
      {/* Encabezado con número de causa y estado */}
      <div
        style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'flex-start',
          flexWrap: 'wrap',
          gap: '1rem',
          borderBottom: '1px solid var(--pj-border)',
          paddingBottom: '1.25rem',
          marginBottom: '1.25rem',
        }}
      >
        <div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', textTransform: 'uppercase', letterSpacing: '0.04em' }}>
            Expediente Judicial #{resumen.expedienteId}
          </div>
          <h2 style={{ fontSize: '1.5rem', marginTop: '0.2rem' }}>
            {resumen.numeroExpediente || `Expediente ${resumen.expedienteId}`}
          </h2>
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginTop: '0.4rem', color: 'var(--pj-slate-light)', fontSize: '0.875rem' }}>
            <Landmark size={15} />
            <span>{resumen.distritoJudicial || 'Distrito Judicial de Ayacucho'}</span>
            <span>•</span>
            <span>{resumen.tipoOrgano || 'Juzgado Especializado'}</span>
            <span>•</span>
            <span>{resumen.especialidad || 'Civil'}</span>
          </div>
        </div>

        <div>
          <Badge variant={mapEstadoToBadgeVariant(resumen.estadoActual)}>
            {resumen.estadoActual || 'DESCONOCIDO'}
          </Badge>
        </div>
      </div>

      {/* Grilla de atributos judiciales */}
      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))',
          gap: '1.25rem',
          marginBottom: '1.5rem',
        }}
      >
        <div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>Materia Procesal</div>
          <div style={{ fontWeight: 600, color: 'var(--pj-slate-dark)', marginTop: '0.15rem' }}>
            {resumen.materia || 'No especificada'}
          </div>
        </div>

        <div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>Órgano Jurisdiccional</div>
          <div style={{ fontWeight: 600, color: 'var(--pj-slate-dark)', marginTop: '0.15rem' }}>
            {resumen.numeroJuzgado ? `Juzgado N° ${resumen.numeroJuzgado}` : 'Sede Central Ayacucho'}
          </div>
        </div>

        <div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>Fecha de Radicación / Registro</div>
          <div style={{ fontWeight: 600, color: 'var(--pj-slate-dark)', marginTop: '0.15rem' }}>
            {formatDate(resumen.fechaRegistro)}
          </div>
        </div>

        <div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>Última Actualización Procesal</div>
          <div style={{ fontWeight: 600, color: 'var(--pj-slate-dark)', marginTop: '0.15rem' }}>
            {formatDate(resumen.fechaUltimaActualizacion)}
          </div>
        </div>
      </div>

      {/* Franja de Indicadores de Integridad Causal (V8) */}
      <div
        style={{
          backgroundColor: 'var(--pj-sand-light)',
          border: '1px solid var(--pj-border)',
          borderRadius: 'var(--radius-sm)',
          padding: '1rem 1.25rem',
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          flexWrap: 'wrap',
          gap: '1rem',
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: '1.5rem', flexWrap: 'wrap' }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.45rem', fontSize: '0.85rem' }}>
            <Layers size={16} style={{ color: 'var(--pj-slate)' }} />
            <span style={{ color: 'var(--pj-slate-muted)' }}>Total Versiones:</span>
            <span style={{ fontWeight: 700, color: 'var(--pj-slate-dark)' }}>{resumen.totalVersiones}</span>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: '0.45rem', fontSize: '0.85rem' }}>
            <Scale size={16} style={{ color: 'var(--pj-slate)' }} />
            <span style={{ color: 'var(--pj-slate-muted)' }}>Versión Actual:</span>
            <span style={{ fontWeight: 700, color: 'var(--pj-slate-dark)' }}>v{resumen.ultimaVersion}</span>
          </div>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: '0.75rem' }}>
          {resumen.esHistorialCompleto ? (
            <span
              style={{
                display: 'inline-flex',
                alignItems: 'center',
                gap: '0.35rem',
                fontSize: '0.825rem',
                color: 'var(--pj-success)',
                fontWeight: 600,
              }}
            >
              <CheckCircle2 size={16} />
              Historial Causal Íntegro (Sin Gaps)
            </span>
          ) : (
            <span
              style={{
                display: 'inline-flex',
                alignItems: 'center',
                gap: '0.35rem',
                fontSize: '0.825rem',
                color: 'var(--pj-warning)',
                fontWeight: 600,
              }}
            >
              <AlertTriangle size={16} />
              Historial con Saltos Causalmente Observados
            </span>
          )}

          {resumen.tieneAnomalias && (
            <span
              style={{
                display: 'inline-flex',
                alignItems: 'center',
                gap: '0.35rem',
                fontSize: '0.825rem',
                color: 'var(--pj-danger)',
                fontWeight: 600,
              }}
            >
              <AlertTriangle size={16} />
              Anomalías Detectadas
            </span>
          )}
        </div>
      </div>
    </div>
  )
}
