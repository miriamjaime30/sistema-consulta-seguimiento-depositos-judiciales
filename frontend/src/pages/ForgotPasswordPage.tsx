import React, { useState } from 'react'
import { Link } from 'react-router-dom'
import { ArrowLeft, MailCheck } from 'lucide-react'
import { authService } from '../services/auth.service'
import { ApiError } from '../types/api.types'
import { Input } from '../components/common/Input'
import { Button } from '../components/common/Button'
import { Alert } from '../components/common/Alert'
import { MENSAJE_SIN_CONEXION, mensajeErrorEstandar } from '../utils/etiquetasUI'

const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

/**
 * Respuesta única para cualquier correo: no revela si la cuenta existe.
 * No promete el envío por correo: hoy el backend no tiene un canal de entrega configurado.
 */
const MENSAJE_SOLICITUD_RECUPERACION =
  'Su solicitud fue registrada. Si el correo corresponde a una cuenta activa, se generará un código de recuperación. Por seguridad, no confirmamos si el correo está registrado.'

export const ForgotPasswordPage: React.FC = () => {
  const [correo, setCorreo] = useState('')
  const [touched, setTouched] = useState(false)
  const [fieldError, setFieldError] = useState<string | undefined>(undefined)
  const [submitting, setSubmitting] = useState(false)
  const [submitError, setSubmitError] = useState<string | null>(null)
  const [responseMessage, setResponseMessage] = useState<string | null>(null)

  const validateEmail = (value: string): string | undefined => {
    const trimmed = value.trim()
    if (!trimmed) return 'Ingrese su correo electrónico registrado.'
    if (trimmed.length > 150) return 'El correo no debe superar 150 caracteres.'
    if (!EMAIL_REGEX.test(trimmed)) return 'Ingrese un formato de correo electrónico válido.'
    return undefined
  }

  const handleBlur = () => {
    setTouched(true)
    setFieldError(validateEmail(correo))
  }

  const handleChange = (value: string) => {
    setCorreo(value)
    setSubmitError(null)
    if (fieldError) {
      setFieldError(undefined)
    }
  }

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    setSubmitError(null)
    setResponseMessage(null)

    const err = validateEmail(correo)
    setTouched(true)
    setFieldError(err)
    if (err) {
      document.getElementById('recovery-email')?.focus()
      return
    }

    setSubmitting(true)
    try {
      await authService.requestPasswordRecovery({ correo })
      setResponseMessage(MENSAJE_SOLICITUD_RECUPERACION)
    } catch (apiErr) {
      if (apiErr instanceof ApiError) {
        setSubmitError(mensajeErrorEstandar(apiErr.status))
      } else {
        setSubmitError(MENSAJE_SIN_CONEXION)
      }
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div style={{ maxWidth: '520px', margin: '2rem auto' }}>
      <div className="pj-card" style={{ padding: '2.25rem 2rem' }}>
        <div style={{ marginBottom: '1.25rem' }}>
          <Link
            to="/login"
            style={{
              display: 'inline-flex',
              alignItems: 'center',
              gap: '0.35rem',
              fontSize: '0.85rem',
              color: 'var(--pj-slate)',
              textDecoration: 'underline',
            }}
          >
            <ArrowLeft size={14} aria-hidden="true" />
            <span>Volver a Iniciar Sesión</span>
          </Link>
        </div>

        <h1 style={{ fontSize: '1.55rem', marginBottom: '0.5rem', color: 'var(--pj-slate-dark)' }}>
          Recuperar Contraseña
        </h1>
        <p style={{ fontSize: '0.92rem', color: 'var(--pj-slate-light)', lineHeight: 1.5, marginBottom: '1.5rem' }}>
          Ingrese el correo electrónico asociado a su cuenta para solicitar un código de recuperación.
        </p>

        {responseMessage && (
          <Alert variant="success" title="Solicitud registrada" style={{ marginBottom: '1.25rem' }}>
            <div style={{ display: 'flex', alignItems: 'flex-start', gap: '0.5rem' }}>
              <MailCheck size={18} style={{ flexShrink: 0, marginTop: '0.1rem' }} aria-hidden="true" />
              <p style={{ margin: 0, lineHeight: 1.5 }}>{responseMessage}</p>
            </div>
          </Alert>
        )}

        <Alert variant="info" title="Cómo obtener su código" style={{ marginBottom: '1.5rem' }}>
          Por seguridad, no confirmamos si un correo está registrado. En esta versión del sistema el código de
          recuperación no se envía automáticamente por correo: para obtenerlo, comuníquese con los canales de atención
          de la Corte.
        </Alert>

        {submitError && (
          <Alert variant="danger" title="No se pudo registrar la solicitud" style={{ marginBottom: '1.25rem' }}>
            {submitError}
          </Alert>
        )}

        <form
          onSubmit={handleSubmit}
          action="/api/v1/auth/password-recovery/request"
          method="POST"
          noValidate
        >
          <Input
            id="recovery-email"
            name="correo"
            label="Correo electrónico registrado"
            type="email"
            value={correo}
            onChange={(e) => handleChange(e.target.value)}
            onBlur={handleBlur}
            error={touched ? fieldError : undefined}
            placeholder="nombre@ejemplo.com"
            autoComplete="email"
            autoCorrect="off"
            autoCapitalize="none"
            spellCheck={false}
            maxLength={150}
            enterKeyHint="done"
            required
          />

          <Button
            type="submit"
            variant="primary"
            loading={submitting}
            style={{ width: '100%', minHeight: '48px' }}
          >
            Solicitar Recuperación
          </Button>
        </form>

        <div
          style={{
            marginTop: '1.5rem',
            paddingTop: '1rem',
            borderTop: '1px solid var(--pj-border)',
            fontSize: '0.875rem',
            textAlign: 'center',
          }}
        >
          <span>¿Ya tiene un código de recuperación? </span>
          <Link
            to="/restablecer-contrasena"
            style={{ color: 'var(--pj-crimson-dark)', fontWeight: 600, textDecoration: 'underline' }}
          >
            Restablecer contraseña
          </Link>
        </div>
      </div>
    </div>
  )
}
