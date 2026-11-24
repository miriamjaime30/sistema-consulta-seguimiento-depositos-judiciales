import React from 'react'
import { Landmark, ShieldAlert, ExternalLink } from 'lucide-react'

export const Footer: React.FC = () => {
  return (
    <footer
      style={{
        backgroundColor: 'var(--pj-sand-light)',
        borderTop: '1px solid var(--pj-border)',
        paddingBlock: '2.5rem 1.5rem',
        marginTop: 'auto',
      }}
    >
      <div className="container">
        <div
          style={{
            display: 'grid',
            gridTemplateColumns: 'repeat(auto-fit, minmax(260px, 1fr))',
            gap: '2rem',
            marginBottom: '2rem',
          }}
        >
          {/* Identificación institucional */}
          <div>
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '0.75rem' }}>
              <Landmark size={20} style={{ color: 'var(--pj-crimson)' }} />
              <span style={{ fontFamily: 'var(--font-editorial)', fontWeight: 700, fontSize: '1rem', color: 'var(--pj-slate-dark)' }}>
                Poder Judicial del Perú
              </span>
            </div>
            <p style={{ fontSize: '0.85rem', lineHeight: 1.6, color: 'var(--pj-slate-light)' }}>
              Corte Superior de Justicia de Ayacucho<br />
              Portal de Consulta y Seguimiento de Depósitos Judiciales en Materia Civil y Laboral.
            </p>
          </div>

          {/* Información procesal */}
          <div>
            <h4 style={{ fontSize: '0.9rem', fontWeight: 600, color: 'var(--pj-slate-dark)', marginBottom: '0.75rem' }}>
              Garantías de Transparencia
            </h4>
            <p style={{ fontSize: '0.85rem', lineHeight: 1.6, color: 'var(--pj-slate-light)' }}>
              La plataforma preserva el historial cronológico estricto de eventos jurisdiccionales mediante arquitectura de eventos causalmente inmutable.
            </p>
          </div>

          {/* Advertencia académica */}
          <div>
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.4rem', marginBottom: '0.75rem' }}>
              <ShieldAlert size={18} style={{ color: 'var(--pj-warning)' }} />
              <h4 style={{ fontSize: '0.9rem', fontWeight: 600, color: 'var(--pj-slate-dark)' }}>
                Aviso Importante
              </h4>
            </div>
            <p style={{ fontSize: '0.825rem', lineHeight: 1.5, color: 'var(--pj-slate-light)' }}>
              <strong>«Prototipo académico no oficial»</strong> desarrollado con fines de validación técnica de arquitectura de software. No constituye una implementación oficial ni procesa fondos bancarios reales.
            </p>
          </div>
        </div>

        {/* Línea divisoria y pie legal */}
        <div
          style={{
            borderTop: '1px solid var(--pj-border)',
            paddingTop: '1.25rem',
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            flexWrap: 'wrap',
            gap: '0.75rem',
            fontSize: '0.8rem',
            color: 'var(--pj-slate-muted)',
          }}
        >
          <div>
            © 2026 Corte Superior de Justicia de Ayacucho • Todos los derechos reservados.
          </div>
          <div style={{ display: 'flex', gap: '1.25rem' }}>
            <span>Versión 1.0.0 (TASK-FE-01)</span>
            <span>Seguridad RS256 • RFC 7807</span>
          </div>
        </div>
      </div>
    </footer>
  )
}
