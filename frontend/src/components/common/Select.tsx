import React, { useId } from 'react'

export interface SelectOption {
  value: string
  label: string
}

export interface SelectProps extends Omit<React.SelectHTMLAttributes<HTMLSelectElement>, 'children'> {
  label: string
  options: readonly SelectOption[]
  /** Texto de la opción vacía inicial (se omite si no se indica). */
  placeholder?: string
  error?: string
  helperText?: string
}

/**
 * TASK-UX-03: lista controlada accesible con la misma estructura que `Input` (etiqueta asociada,
 * aria-invalid y aria-describedby sincronizados con el mensaje de error o de ayuda).
 */
export const Select: React.FC<SelectProps> = ({
  label,
  options,
  placeholder,
  error,
  helperText,
  id: customId,
  required,
  ...props
}) => {
  const generatedId = useId()
  const selectId = customId || generatedId
  const errorId = `${selectId}-error`
  const helperId = `${selectId}-helper`
  const describedBy = [error ? errorId : null, helperText ? helperId : null].filter(Boolean).join(' ') || undefined

  return (
    <div style={{ marginBottom: '1.25rem' }}>
      <label htmlFor={selectId}>
        {label}
        {required && (
          <span style={{ color: 'var(--pj-crimson)', marginLeft: '4px' }} aria-hidden="true">
            *
          </span>
        )}
      </label>
      <select
        id={selectId}
        required={required}
        aria-invalid={error ? 'true' : 'false'}
        aria-describedby={describedBy}
        style={{ borderColor: error ? 'var(--pj-danger)' : undefined, width: '100%' }}
        {...props}
      >
        {placeholder !== undefined && <option value="">{placeholder}</option>}
        {options.map((o) => (
          <option key={o.value} value={o.value}>
            {o.label}
          </option>
        ))}
      </select>
      {error ? (
        <span
          id={errorId}
          role="alert"
          style={{ display: 'block', fontSize: '0.825rem', color: 'var(--pj-danger)', marginTop: '0.35rem', fontWeight: 500 }}
        >
          {error}
        </span>
      ) : helperText ? (
        <span id={helperId} style={{ display: 'block', fontSize: '0.825rem', color: 'var(--pj-slate-muted)', marginTop: '0.35rem' }}>
          {helperText}
        </span>
      ) : null}
    </div>
  )
}
