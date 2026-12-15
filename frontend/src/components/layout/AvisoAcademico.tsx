import React from 'react'
import { TriangleAlert } from 'lucide-react'
import { AVISO_ACADEMICO } from '../../utils/avisoAcademico'

/**
 * Franja fija con el aviso de demostración académica. MainLayout la monta antes del encabezado en todas
 * las rutas (inicio, acceso, recuperación, portal, áreas internas y 404), por lo que no depende de la sesión.
 */
export const AvisoAcademico: React.FC = () => {
  return (
    <div
      role="note"
      aria-label="Aviso de demostración académica"
      data-testid="aviso-academico"
      style={{
        backgroundColor: '#fff4d6',
        color: 'var(--pj-slate-dark)',
        borderBottom: '1px solid var(--pj-border)',
        padding: '0.5rem 1.5rem',
        fontSize: '0.85rem',
        fontWeight: 600,
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        gap: '0.5rem',
        textAlign: 'center',
      }}
    >
      <TriangleAlert size={16} aria-hidden="true" style={{ flexShrink: 0 }} />
      <span>{AVISO_ACADEMICO}</span>
    </div>
  )
}
