import React from 'react'
import { Link } from 'react-router-dom'
import { AlertCircle, Home, ArrowLeft } from 'lucide-react'
import { Button } from '../components/common/Button'

export const NotFoundPage: React.FC = () => {
  return (
    <div style={{ textAlign: 'center', paddingBlock: '4rem 2rem', maxWidth: '540px', margin: '0 auto' }}>
      <div
        style={{
          width: '64px',
          height: '64px',
          borderRadius: 'var(--radius-sm)',
          backgroundColor: 'var(--pj-sand)',
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          color: 'var(--pj-crimson)',
          margin: '0 auto 1.5rem',
        }}
      >
        <AlertCircle size={32} />
      </div>

      <div style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)', textTransform: 'uppercase', letterSpacing: '0.04em' }}>
        Error HTTP 404
      </div>
      <h1 style={{ fontSize: '1.85rem', marginTop: '0.25rem', marginBottom: '0.75rem' }}>
        Página o Recurso No Encontrado
      </h1>
      <p style={{ fontSize: '0.95rem', color: 'var(--pj-slate-light)', marginBottom: '2rem', lineHeight: 1.5 }}>
        La ruta solicitada no corresponde a ningún servicio o vista habilitada en la plataforma de consulta de la Corte Superior de Justicia de Ayacucho.
      </p>

      <div style={{ display: 'flex', justifyContent: 'center', gap: '1rem' }}>
        <Link to="/" className="pj-btn pj-btn-primary">
          <Home size={16} />
          <span>Volver al Inicio</span>
        </Link>
      </div>
    </div>
  )
}
