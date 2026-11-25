import React, { useEffect, useId, useRef } from 'react'
import { Button } from '../common/Button'
import './judicial-workflows.css'

export interface ConfirmSummaryItem {
  label: string
  value: string
}

export interface ConfirmActionDialogProps {
  open: boolean
  title: string
  description: string
  consequenceNotice?: string
  summaryItems?: ConfirmSummaryItem[]
  confirmLabel: string
  cancelLabel?: string
  tone?: 'primary' | 'danger' | 'warning'
  loading?: boolean
  onConfirm: () => void
  onCancel: () => void
}

/**
 * Diálogo modal nativo (<dialog>) accesible para confirmar acciones críticas
 * de solicitud, aprobación, observación o rechazo en el flujo cuatro ojos.
 */
export const ConfirmActionDialog: React.FC<ConfirmActionDialogProps> = ({
  open,
  title,
  description,
  consequenceNotice,
  summaryItems = [],
  confirmLabel,
  cancelLabel = 'Cancelar',
  tone = 'primary',
  loading = false,
  onConfirm,
  onCancel,
}) => {
  const dialogRef = useRef<HTMLDialogElement | null>(null)
  const titleId = useId()
  const descId = useId()

  useEffect(() => {
    const dialog = dialogRef.current
    if (!dialog) return

    if (open) {
      if (!dialog.open) {
        if (typeof dialog.showModal === 'function') {
          dialog.showModal()
        } else {
          dialog.setAttribute('open', '')
        }
      }
    } else if (dialog.open || dialog.hasAttribute('open')) {
      if (typeof dialog.close === 'function') {
        dialog.close()
      } else {
        dialog.removeAttribute('open')
      }
      dialog.returnValue = ''
    }
  }, [open])

  useEffect(() => {
    const dialog = dialogRef.current
    if (!dialog) return

    const handleCancel = (event: Event) => {
      if (loading) {
        event.preventDefault()
        return
      }
      event.preventDefault()
      dialog.returnValue = ''
      onCancel()
    }

    const handleClose = () => {
      dialog.returnValue = ''
    }

    dialog.addEventListener('cancel', handleCancel)
    dialog.addEventListener('close', handleClose)
    return () => {
      dialog.removeEventListener('cancel', handleCancel)
      dialog.removeEventListener('close', handleClose)
    }
  }, [loading, onCancel])

  if (!open) {
    return null
  }

  const confirmStyle: React.CSSProperties | undefined =
    tone === 'danger'
      ? { background: '#991b1b', borderColor: '#7f1d1d', color: '#ffffff' }
      : tone === 'warning'
        ? { background: '#b45309', borderColor: '#92400e', color: '#ffffff' }
        : undefined

  return (
    <dialog
      ref={dialogRef}
      className="pj-modal-dialog"
      aria-labelledby={titleId}
      aria-describedby={descId}
      {...({ closedby: loading ? 'none' : 'closerequest' } as Record<string, unknown>)}
    >
      <div className="pj-modal-header">
        <h1 id={titleId} className="pj-modal-title">
          {title}
        </h1>
      </div>

      <div className="pj-modal-body">
        <p id={descId} style={{ margin: 0, lineHeight: 1.5, fontSize: '0.93rem' }}>
          {description}
        </p>

        {summaryItems.length > 0 && (
          <dl className="pj-summary-dl">
            {summaryItems.map((item) => (
              <React.Fragment key={`${item.label}-${item.value}`}>
                <dt>{item.label}</dt>
                <dd>{item.value}</dd>
              </React.Fragment>
            ))}
          </dl>
        )}

        {consequenceNotice && (
          <p
            style={{
              margin: 0,
              padding: '0.65rem 0.85rem',
              background: '#fffbeb',
              border: '1px solid #f59e0b',
              borderRadius: '4px',
              fontSize: '0.84rem',
              color: '#78350f',
              lineHeight: 1.45,
            }}
          >
            {consequenceNotice}
          </p>
        )}

        {loading && (
          <p role="status" style={{ margin: 0, fontSize: '0.82rem', color: 'var(--pj-slate, #475569)' }}>
            Procesando operación en el servicio judicial… Espere un momento.
          </p>
        )}
      </div>

      <div className="pj-modal-footer">
        <Button
          type="button"
          variant="outline"
          autoFocus
          disabled={loading}
          onClick={onCancel}
        >
          {cancelLabel}
        </Button>
        <Button
          type="button"
          variant="primary"
          loading={loading}
          style={confirmStyle}
          onClick={onConfirm}
        >
          {confirmLabel}
        </Button>
      </div>
    </dialog>
  )
}
