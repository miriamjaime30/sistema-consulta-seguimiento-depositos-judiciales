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
      setError(
        allowNumeroSearch
          ? 'Ingrese el número de expediente o su código interno.'
          : 'Ingrese el código interno del expediente.'
      )
      return
    }

    if (/^\d+$/.test(trimmed)) {
      const parsedId = Number.parseInt(trimmed, 10)
      if (!Number.isSafeInteger(parsedId) || parsedId <= 0) {
        setError('El código interno debe ser un número entero mayor que cero.')
        return
      }
      onSearch(parsedId)
      return
    }

    if (/^[0-9A-Za-z-]+$/.test(trimmed) && trimmed.includes('-') && trimmed.length >= 6) {
      onSearch(trimmed)
      return
    }

    setError(
      allowNumeroSearch
        ? 'Ingrese un número de expediente válido (por ejemplo, 00123-2024-0-0501-JR-CI-01) o un código interno (por ejemplo, 120501).'
        : 'Ingrese un código interno válido (por ejemplo, 120501).'
    )
  }

  return (
    <search>
      <form onSubmit={handleSubmit} style={{ width: '100%' }}>
        <div style={{ display: 'flex', flexDirection: 'column', gap: '0.4rem' }}>
          <label htmlFor="expediente-search-input" style={{ fontSize: '0.9rem', fontWeight: 600 }}>
            {allowNumeroSearch ? 'Número de expediente o código interno' : 'Código interno del expediente'}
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
                placeholder={allowNumeroSearch ? 'Ejemplo: 00123-2024-0-0501-JR-CI-01 o 120501' : 'Ejemplo: 120501'}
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
              ? 'Ingrese el número de expediente asignado por la Corte Superior de Justicia de Ayacucho o su código interno.'
              : 'Ingrese el código interno del expediente. Su cuenta no permite buscar por número de expediente.'}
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
