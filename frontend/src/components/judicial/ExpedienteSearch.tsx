import React, { useState } from 'react'
import { Search } from 'lucide-react'
import { Button } from '../common/Button'

export interface ExpedienteSearchProps {
  onSearch: (expedienteId: number) => void
  loading?: boolean
  initialValue?: string
}

/**
 * Buscador de expedientes judicial según directriz modern-web-guidance:
 * - Envuelto semánticamente en <search> y <form>
 * - Campo accesible con label visible y enterkeyhint="search"
 * - Permite búsqueda rápida por identificador (ej. 120501)
 */
export const ExpedienteSearch: React.FC<ExpedienteSearchProps> = ({
  onSearch,
  loading = false,
  initialValue = '',
}) => {
  const [query, setQuery] = useState(initialValue)
  const [error, setError] = useState<string | null>(null)

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault()
    setError(null)

    const trimmed = query.trim()
    if (!trimmed) {
      setError('Por favor ingrese el número o identificador del expediente.')
      return
    }

    // Acepta número directo (ej. 120501) o extrae el ID numérico
    const parsedId = parseInt(trimmed.replace(/\D/g, ''), 10)
    if (isNaN(parsedId) || parsedId <= 0) {
      setError('El identificador de expediente debe contener un número válido mayor a cero.')
      return
    }

    onSearch(parsedId)
  }

  return (
    <search>
      <form onSubmit={handleSubmit} style={{ width: '100%' }}>
        <div style={{ display: 'flex', flexDirection: 'column', gap: '0.4rem' }}>
          <label htmlFor="expediente-search-input" style={{ fontSize: '0.9rem', fontWeight: 600 }}>
            Número o Código de Expediente Judicial
          </label>

          <div style={{ display: 'flex', gap: '0.5rem', flexWrap: 'wrap' }}>
            <div style={{ flex: '1 1 280px', position: 'relative' }}>
              <input
                id="expediente-search-input"
                name="q"
                type="search"
                value={query}
                onChange={(e) => {
                  setQuery(e.target.value)
                  if (error) setError(null)
                }}
                placeholder="Ejemplo: 120501 ó 00123-2024-0-0501-JR-CI-01"
                aria-invalid={error ? 'true' : 'false'}
                aria-describedby={error ? 'search-error' : 'search-help'}
                enterKeyHint="search"
                autoComplete="off"
                spellCheck="false"
                style={{
                  height: '48px',
                  paddingLeft: '1rem',
                  fontSize: '1rem',
                }}
              />
            </div>

            <Button
              type="submit"
              variant="primary"
              loading={loading}
              icon={<Search size={18} />}
              style={{ height: '48px', minWidth: '130px' }}
            >
              Consultar
            </Button>
          </div>

          <div id="search-help" style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
            Ingrese el identificador asignado por la Corte Superior de Justicia de Ayacucho.
          </div>

          {error && (
            <div id="search-error" role="alert" style={{ fontSize: '0.85rem', color: 'var(--pj-danger)', fontWeight: 500, marginTop: '0.2rem' }}>
              {error}
            </div>
          )}
        </div>
      </form>
    </search>
  )
}
