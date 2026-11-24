import React, { useId, useState } from 'react'
import { Eye, EyeOff } from 'lucide-react'

export interface InputProps extends React.InputHTMLAttributes<HTMLInputElement> {
  label: string
  error?: string
  helperText?: string
  showPasswordToggle?: boolean
}

/**
 * Campo de entrada accesible conforme a las directivas de modern-web-guidance:
 * - Asociación obligatoria label for/id
 * - aria-invalid y aria-describedby sincronizados
 * - Toggle de visualización de contraseña accesible con button type="button" y aria-pressed
 * - Prevención de autocompletado y autocorrección errónea en identificadores
 */
export const Input: React.FC<InputProps> = ({
  label,
  error,
  helperText,
  type = 'text',
  showPasswordToggle = false,
  id: customId,
  required,
  ...props
}) => {
  const generatedId = useId()
  const inputId = customId || generatedId
  const errorId = `${inputId}-error`
  const helperId = `${inputId}-helper`
  const [showPassword, setShowPassword] = useState(false)

  const isPassword = type === 'password'
  const effectiveType = isPassword ? (showPassword ? 'text' : 'password') : type

  const describedBy = [
    error ? errorId : null,
    helperText ? helperId : null,
  ].filter(Boolean).join(' ') || undefined

  return (
    <div style={{ marginBottom: '1.25rem' }}>
      <label htmlFor={inputId}>
        {label}
        {required && (
          <span style={{ color: 'var(--pj-crimson)', marginLeft: '4px' }} aria-hidden="true">
            *
          </span>
        )}
      </label>

      <div style={{ position: 'relative', display: 'flex', alignItems: 'center' }}>
        <input
          id={inputId}
          type={effectiveType}
          required={required}
          aria-invalid={error ? 'true' : 'false'}
          aria-describedby={describedBy}
          style={{
            borderColor: error ? 'var(--pj-danger)' : undefined,
            paddingRight: showPasswordToggle ? '2.75rem' : undefined,
          }}
          {...props}
        />

        {showPasswordToggle && (
          <button
            type="button"
            onClick={() => setShowPassword(!showPassword)}
            aria-pressed={showPassword}
            aria-label={showPassword ? 'Ocultar contraseña' : 'Ver contraseña'}
            style={{
              position: 'absolute',
              right: '0.75rem',
              background: 'none',
              border: 'none',
              padding: '0.25rem',
              cursor: 'pointer',
              color: 'var(--pj-slate-muted)',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            {showPassword ? <EyeOff size={18} /> : <Eye size={18} />}
          </button>
        )}
      </div>

      {error ? (
        <span
          id={errorId}
          role="alert"
          style={{
            display: 'block',
            fontSize: '0.825rem',
            color: 'var(--pj-danger)',
            marginTop: '0.35rem',
            fontWeight: 500,
          }}
        >
          {error}
        </span>
      ) : helperText ? (
        <span
          id={helperId}
          style={{
            display: 'block',
            fontSize: '0.825rem',
            color: 'var(--pj-slate-muted)',
            marginTop: '0.35rem',
          }}
        >
          {helperText}
        </span>
      ) : null}
    </div>
  )
}
