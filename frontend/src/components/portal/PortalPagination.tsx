import React from 'react'
import { ChevronLeft, ChevronRight } from 'lucide-react'
import { Button } from '../common/Button'

export interface PortalPaginationProps {
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
  loading?: boolean
  onPageChange: (nextPage: number) => void
  onSizeChange?: (nextSize: number) => void
  sizeSelectId?: string
}

export const PortalPagination: React.FC<PortalPaginationProps> = ({
  page,
  size,
  totalElements,
  totalPages,
  first,
  last,
  loading = false,
  onPageChange,
  onSizeChange,
  sizeSelectId = 'portal-page-size',
}) => {
  const displayTotalPages = Math.max(1, totalPages)
  const displayPage = Math.min(page + 1, displayTotalPages)

  return (
    <nav aria-label="Paginación de resultados" className="pj-portal-pagination">
      <div style={{ fontSize: '0.875rem', color: 'var(--pj-slate-light)' }}>
        Página <strong>{displayPage}</strong> de <strong>{displayTotalPages}</strong> •{' '}
        <strong>{totalElements}</strong> registro{totalElements === 1 ? '' : 's'}
      </div>

      <div className="pj-portal-pagination-controls">
        {onSizeChange && (
          <div style={{ display: 'inline-flex', alignItems: 'center', gap: '0.4rem', marginInlineEnd: '0.5rem' }}>
            <label htmlFor={sizeSelectId} style={{ fontSize: '0.825rem', color: 'var(--pj-slate)' }}>
              Por página:
            </label>
            <select
              id={sizeSelectId}
              className="pj-input"
              value={size}
              disabled={loading}
              onChange={(e) => onSizeChange(Number(e.target.value))}
              style={{ minHeight: '44px', padding: '0.35rem 0.65rem', width: 'auto' }}
            >
              <option value={10}>10</option>
              <option value={20}>20</option>
              <option value={50}>50</option>
            </select>
          </div>
        )}

        <Button
          type="button"
          size="sm"
          variant="secondary"
          disabled={loading || first || page <= 0}
          onClick={() => onPageChange(Math.max(0, page - 1))}
          style={{ minHeight: '44px', minWidth: '44px' }}
          aria-label="Página anterior"
        >
          <ChevronLeft size={16} aria-hidden="true" />
          <span>Anterior</span>
        </Button>

        <Button
          type="button"
          size="sm"
          variant="secondary"
          disabled={loading || last || page + 1 >= totalPages}
          onClick={() => onPageChange(page + 1)}
          style={{ minHeight: '44px', minWidth: '44px' }}
          aria-label="Página siguiente"
        >
          <span>Siguiente</span>
          <ChevronRight size={16} aria-hidden="true" />
        </Button>
      </div>
    </nav>
  )
}
