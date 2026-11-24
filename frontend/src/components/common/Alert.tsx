import React from 'react'
import { AlertCircle, CheckCircle2, Info, AlertTriangle } from 'lucide-react'

export interface AlertProps {
  title?: string
  children: React.ReactNode
  variant?: 'danger' | 'warning' | 'info' | 'success'
  className?: string
  style?: React.CSSProperties
}

export const Alert: React.FC<AlertProps> = ({
  title,
  children,
  variant = 'info',
  className = '',
  style,
}) => {
  const getIcon = () => {
    switch (variant) {
      case 'danger':
        return <AlertCircle size={20} className="alert-icon" aria-hidden="true" />
      case 'warning':
        return <AlertTriangle size={20} className="alert-icon" aria-hidden="true" />
      case 'success':
        return <CheckCircle2 size={20} className="alert-icon" aria-hidden="true" />
      case 'info':
      default:
        return <Info size={20} className="alert-icon" aria-hidden="true" />
    }
  }

  return (
    <div
      role="alert"
      className={`pj-card pj-badge-${variant} ${className}`}
      style={{
        display: 'flex',
        alignItems: 'flex-start',
        gap: '0.75rem',
        padding: '1rem',
        borderLeftWidth: '4px',
        borderLeftStyle: 'solid',
        borderLeftColor: `var(--pj-${variant})`,
        ...style,
      }}
    >
      <div style={{ flexShrink: 0, marginTop: '2px', color: `var(--pj-${variant})` }}>
        {getIcon()}
      </div>
      <div style={{ flex: 1, fontSize: '0.9rem' }}>
        {title && (
          <h4
            style={{
              fontWeight: 600,
              marginBottom: '0.25rem',
              color: `var(--pj-${variant})`,
              fontSize: '0.95rem',
            }}
          >
            {title}
          </h4>
        )}
        <div style={{ color: 'var(--pj-slate-dark)' }}>{children}</div>
      </div>
    </div>
  )
}
