import React, { useState } from 'react'
import { Search } from 'lucide-react'
import { Button } from '../common/Button'

export interface ExpedienteSearchProps {
  onSearch: (expedienteIdOrNumero: number | string) => void
  loading?: boolean
  initialValue?: string
  allowNumeroSearch?: boolean
}

/**
 * Buscador de expedientes judicial según directriz modern-web-guidance:
 * - Envuelto semánticamente en <search> y <form>
 * - Campo accesible con label visible y enterkeyhint="search"
 * - Permite búsqueda por ID numérico directo (ej. 120501) o por número oficial (ej. 00123-2024-0-0501-JR-CI-01)
 */
export const ExpedienteSearch: React.FC<ExpedienteSearchProps> = ({
  onSearch,
  loading = false,
  initialValue = '',
  allowNumeroSearch = true,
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

    if (/^\d+$/.test(trimmed)) {
      const parsedId = Number.parseInt(trimmed, 10)
      if (!Number.isSafeInteger(parsedId) || parsedId <= 0) {
        setError('El identificador numérico del expediente debe ser un entero positivo válido.')
        return
      }
      onSearch(parsedId)
      return
    }

    if (/^[0-9A-Za-z-]+$/.test(trimmed) && trimmed.includes('-') && trimmed.length >= 6) {
      onSearch(trimmed)
      return
    }

    setError('Ingrese un ID numérico válido (ej. 120501) o un número oficial de expediente (ej. 00123-2024-0-0501-JR-CI-01).')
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
            {allowNumeroSearch
              ? 'Ingrese el identificador asignado por la Corte Superior de Justicia de Ayacucho.'
              : 'Ingrese el identificador numérico de la causa (la búsqueda por número oficial requiere el permiso EXPEDIENTE_CONSULTAR).'}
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
