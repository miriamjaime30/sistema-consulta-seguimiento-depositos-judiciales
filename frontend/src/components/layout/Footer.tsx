import React from 'react'
import { ShieldAlert } from 'lucide-react'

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
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.75rem', marginBottom: '0.75rem' }}>
              <img
                src="/assets/logo-pj.png"
                alt="Escudo Oficial del Poder Judicial del Perú"
                data-testid="footer-logo-img"
                style={{
                  maxHeight: '42px',
                  maxWidth: '64px',
                  width: 'auto',
                  height: 'auto',
                  objectFit: 'contain',
                  display: 'block',
                  flexShrink: 0,
                }}
              />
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
            <h2 style={{ fontFamily: 'var(--font-sans)', fontSize: '0.9rem', fontWeight: 600, color: 'var(--pj-slate-dark)', marginBottom: '0.75rem' }}>
              Garantías de Seguridad y Trazabilidad
            </h2>
            <p style={{ fontSize: '0.85rem', lineHeight: 1.6, color: 'var(--pj-slate-light)' }}>
              El acceso a expedientes y depósitos requiere autenticación y autorización explícita vigente. La plataforma preserva el historial cronológico estricto de eventos mediante arquitectura causal inmutable.
            </p>
          </div>

          {/* Advertencia académica */}
          <div>
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.4rem', marginBottom: '0.75rem' }}>
              <ShieldAlert size={18} style={{ color: 'var(--pj-warning)' }} aria-hidden="true" />
              <h2 style={{ fontFamily: 'var(--font-sans)', fontSize: '0.9rem', fontWeight: 600, color: 'var(--pj-slate-dark)' }}>
                Aviso Importante
              </h2>
            </div>
            <p style={{ fontSize: '0.825rem', lineHeight: 1.5, color: 'var(--pj-slate-light)' }}>
              <strong>«Prototipo académico no oficial»</strong> desarrollado con fines de validación técnica de arquitectura de software. No constituye una plataforma institucional oficial ni autoriza cobros bancarios.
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
            © 2026 Corte Superior de Justicia de Ayacucho • Prototipo académico no oficial
          </div>
          <div style={{ display: 'flex', gap: '1.25rem' }}>
            <span>Versión 1.0.1 (TASK-FE-01-VERIFY-01)</span>
            <span>JWT RS256 • RFC 7807</span>
          </div>
        </div>
      </div>
    </footer>
  )
}
