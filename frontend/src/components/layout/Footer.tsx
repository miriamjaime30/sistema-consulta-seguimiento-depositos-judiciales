import React from 'react'
import { ShieldAlert } from 'lucide-react'

export const Footer: React.FC = () => {
  return (
    <footer
      className="pj-footer"
      style={{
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
              <span className="pj-footer__logo-plaque">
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
              </span>
              <span style={{ fontFamily: 'var(--font-editorial)', fontWeight: 700, fontSize: '1rem', color: 'var(--pj-on-ink)' }}>
                Poder Judicial del Perú
              </span>
            </div>
            <p style={{ fontSize: '0.85rem', lineHeight: 1.6, color: 'var(--pj-on-ink-muted)' }}>
              Corte Superior de Justicia de Ayacucho<br />
              Portal de Consulta y Seguimiento de Depósitos Judiciales en Materia Civil y Laboral.
            </p>
          </div>

          {/* Información procesal */}
          <div>
            <h2 style={{ fontFamily: 'var(--font-sans)', fontSize: '0.9rem', fontWeight: 600, color: 'var(--pj-on-ink)', marginBottom: '0.75rem' }}>
              Protección de la información
            </h2>
            <p style={{ fontSize: '0.85rem', lineHeight: 1.6, color: 'var(--pj-on-ink-muted)' }}>
              El acceso a expedientes y depósitos requiere iniciar sesión y una autorización vigente. Cada cambio queda registrado en un historial.
            </p>
          </div>

          {/* Advertencia académica */}
          <div>
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.4rem', marginBottom: '0.75rem' }}>
              <ShieldAlert size={18} style={{ color: 'var(--pj-gold)' }} aria-hidden="true" />
              <h2 style={{ fontFamily: 'var(--font-sans)', fontSize: '0.9rem', fontWeight: 600, color: 'var(--pj-on-ink)' }}>
                Aviso Importante
              </h2>
            </div>
            <p style={{ fontSize: '0.825rem', lineHeight: 1.5, color: 'var(--pj-on-ink-muted)' }}>
              Esta plataforma no autoriza cobros bancarios.
            </p>
          </div>
        </div>

        {/* Línea divisoria y pie legal */}
        <div
          style={{
            borderTop: '1px solid rgba(255, 255, 255, 0.14)',
            paddingTop: '1.25rem',
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            flexWrap: 'wrap',
            gap: '0.75rem',
            fontSize: '0.8rem',
            color: 'var(--pj-on-ink-subtle)',
          }}
        >
          <div>
            © 2026 Corte Superior de Justicia de Ayacucho
          </div>
          <div style={{ display: 'flex', gap: '1.25rem' }}>
            <span>Versión 1.0.1</span>
          </div>
        </div>
      </div>
    </footer>
  )
}
