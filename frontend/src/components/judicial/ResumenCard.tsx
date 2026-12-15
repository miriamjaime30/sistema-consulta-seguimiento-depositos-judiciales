import React from 'react'
import { ExpedienteResumen } from '../../types/expediente.types'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { CheckCircle2, AlertTriangle, Layers, Landmark } from 'lucide-react'
import { etiquetaEstado } from '../../utils/etiquetasUI'

const NO_REGISTRADO = 'No registrado'

/** Muestra el dato recibido del API o «No registrado»; nunca sustituye por valores supuestos. */
const valorRegistrado = (valor?: string | null): string => {
  if (typeof valor !== 'string') return NO_REGISTRADO
  const limpio = valor.trim()
  return limpio ? limpio : NO_REGISTRADO
}

export interface ResumenCardProps {
  resumen: ExpedienteResumen
}

export const ResumenCard: React.FC<ResumenCardProps> = ({ resumen }) => {
  const numeroJuzgado = valorRegistrado(resumen.numeroJuzgado)

  const formatDate = (dateString?: string) => {
    if (!dateString) return 'No registrada'
    const fecha = new Date(dateString)
    if (Number.isNaN(fecha.getTime())) return 'No registrada'
    return new Intl.DateTimeFormat('es-PE', {
      dateStyle: 'medium',
      timeStyle: 'short',
    }).format(fecha)
  }

  return (
    <div className="pj-card" style={{ marginBottom: '1.5rem' }}>
      {/* Encabezado con número de expediente y estado */}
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
            Datos del expediente
          </div>
          <h2 style={{ fontSize: '1.5rem', marginTop: '0.2rem' }}>
            {valorRegistrado(resumen.numeroExpediente) === NO_REGISTRADO
              ? 'Número de expediente no registrado'
              : valorRegistrado(resumen.numeroExpediente)}
          </h2>
          {/* El código interno es útil: permite volver a consultar el mismo expediente en el buscador. */}
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', marginTop: '0.2rem' }}>
            Código interno: {resumen.expedienteId}
          </div>
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginTop: '0.4rem', color: 'var(--pj-slate-light)', fontSize: '0.875rem' }}>
            <Landmark size={15} aria-hidden="true" />
            <span>{valorRegistrado(resumen.distritoJudicial)}</span>
            <span>•</span>
            <span>{valorRegistrado(resumen.tipoOrgano)}</span>
            <span>•</span>
            <span>{valorRegistrado(resumen.especialidad)}</span>
          </div>
        </div>

        <div>
          <Badge variant={mapEstadoToBadgeVariant(resumen.estadoActual)}>
            {valorRegistrado(resumen.estadoActual) === NO_REGISTRADO
              ? 'Estado no registrado'
              : etiquetaEstado(resumen.estadoActual)}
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
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>Materia</div>
          <div style={{ fontWeight: 600, color: 'var(--pj-slate-dark)', marginTop: '0.15rem' }}>
            {valorRegistrado(resumen.materia)}
          </div>
        </div>

        <div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>Juzgado</div>
          <div style={{ fontWeight: 600, color: 'var(--pj-slate-dark)', marginTop: '0.15rem' }}>
            {numeroJuzgado === NO_REGISTRADO ? NO_REGISTRADO : `Juzgado N° ${numeroJuzgado}`}
          </div>
        </div>

        <div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>Fecha de registro</div>
          <div style={{ fontWeight: 600, color: 'var(--pj-slate-dark)', marginTop: '0.15rem' }}>
            {formatDate(resumen.fechaRegistro)}
          </div>
        </div>

        <div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>Última actualización</div>
          <div style={{ fontWeight: 600, color: 'var(--pj-slate-dark)', marginTop: '0.15rem' }}>
            {formatDate(resumen.fechaUltimaActualizacion)}
          </div>
        </div>
      </div>

      {/* Indicadores del historial calculados por el sistema (continuidad de actualizaciones registradas) */}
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
            <Layers size={16} style={{ color: 'var(--pj-slate)' }} aria-hidden="true" />
            <span style={{ color: 'var(--pj-slate-muted)' }}>Actualizaciones registradas:</span>
            <span style={{ fontWeight: 700, color: 'var(--pj-slate-dark)' }}>{resumen.totalVersiones}</span>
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
              <CheckCircle2 size={16} aria-hidden="true" />
              No se detectan actualizaciones faltantes en el historial registrado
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
              <AlertTriangle size={16} aria-hidden="true" />
              Faltan actualizaciones en el historial registrado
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
              <AlertTriangle size={16} aria-hidden="true" />
              Se registraron observaciones en el procesamiento de este historial
            </span>
          )}
        </div>
      </div>
    </div>
  )
}
