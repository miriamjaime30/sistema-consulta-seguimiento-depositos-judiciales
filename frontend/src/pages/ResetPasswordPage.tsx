import React, { useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { ArrowLeft, KeyRound } from 'lucide-react'
import { authService } from '../services/auth.service'
import { ApiError } from '../types/api.types'
import { Input } from '../components/common/Input'
import { Button } from '../components/common/Button'
import { Alert } from '../components/common/Alert'
import { MENSAJE_SIN_CONEXION, mensajeErrorEstandar } from '../utils/etiquetasUI'

interface ResetFormErrors {
  token?: string
  newPassword?: string
  confirmPassword?: string
}

export const ResetPasswordPage: React.FC = () => {
  const [searchParams] = useSearchParams()
  const initialToken = searchParams.get('token') ?? ''

  const [token, setToken] = useState(initialToken)
  const [newPassword, setNewPassword] = useState('')
  const [confirmPassword, setConfirmPassword] = useState('')

  const [touched, setTouched] = useState<Record<keyof ResetFormErrors, boolean>>({
    token: false,
    newPassword: false,
    confirmPassword: false,
  })
  const [fieldErrors, setFieldErrors] = useState<ResetFormErrors>({})
  const [submitting, setSubmitting] = useState(false)
  const [submitError, setSubmitError] = useState<string | null>(null)
  const [completed, setCompleted] = useState(false)

  const validateField = (
    field: keyof ResetFormErrors,
    values: { token: string; newPassword: string; confirmPassword: string }
  ): string | undefined => {
    if (field === 'token') {
      const trimmed = values.token.trim()
      if (!trimmed) return 'Ingrese el código de recuperación.'
      if (trimmed.length < 16 || trimmed.length > 128) {
        return 'El código de recuperación debe tener entre 16 y 128 caracteres.'
      }
      return undefined
    }
    if (field === 'newPassword') {
      if (!values.newPassword) return 'Ingrese su nueva contraseña.'
      if (values.newPassword.length < 8 || values.newPassword.length > 128) {
        return 'La nueva contraseña debe tener entre 8 y 128 caracteres.'
      }
      return undefined
    }
    if (field === 'confirmPassword') {
      if (!values.confirmPassword) return 'Confirme su nueva contraseña.'
      if (values.confirmPassword !== values.newPassword) {
        return 'Las contraseñas ingresadas no coinciden.'
      }
      return undefined
    }
    return undefined
  }

  const handleBlur = (field: keyof ResetFormErrors) => {
    setTouched((prev) => ({ ...prev, [field]: true }))
    setFieldErrors((prev) => ({
      ...prev,
      [field]: validateField(field, { token, newPassword, confirmPassword }),
    }))
  }

  const handleChangeField = (
    field: keyof ResetFormErrors,
    value: string,
    setter: React.Dispatch<React.SetStateAction<string>>
  ) => {
    setter(value)
    setSubmitError(null)
    if (fieldErrors[field]) {
      setFieldErrors((prev) => ({ ...prev, [field]: undefined }))
    }
  }

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    setSubmitError(null)

    const values = { token, newPassword, confirmPassword }
    const nextErrors: ResetFormErrors = {
      token: validateField('token', values),
      newPassword: validateField('newPassword', values),
      confirmPassword: validateField('confirmPassword', values),
    }
    setTouched({ token: true, newPassword: true, confirmPassword: true })
    setFieldErrors(nextErrors)

    const firstInvalidId = nextErrors.token
      ? 'reset-token'
      : nextErrors.newPassword
        ? 'reset-new-password'
        : nextErrors.confirmPassword
          ? 'reset-confirm-password'
          : null

    if (firstInvalidId) {
      document.getElementById(firstInvalidId)?.focus()
      return
    }

    setSubmitting(true)
    try {
      await authService.confirmPasswordRecovery({ token, newPassword })
      setCompleted(true)
      setToken('')
      setNewPassword('')
      setConfirmPassword('')
      setFieldErrors({})
    } catch (err) {
      if (err instanceof ApiError) {
        // El backend responde 400 si el código no es válido, ya se usó o venció (la longitud ya se valida aquí);
        // 422 se trata igual por ser también un rechazo de los datos enviados.
        setSubmitError(
          err.status === 400 || err.status === 422
            ? 'El código de recuperación no es válido, ya fue utilizado o ha expirado. Solicite uno nuevo e inténtelo nuevamente.'
            : mensajeErrorEstandar(err.status)
        )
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

        <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '0.5rem' }}>
          <KeyRound size={20} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
          <h1 style={{ fontSize: '1.55rem', margin: 0, color: 'var(--pj-slate-dark)' }}>
            Restablecer Contraseña
          </h1>
        </div>

        <p style={{ fontSize: '0.92rem', color: 'var(--pj-slate-light)', lineHeight: 1.5, marginBottom: '1.5rem' }}>
          Ingrese el código de recuperación que recibió y defina su nueva contraseña.
        </p>

        {completed ? (
          <Alert variant="success" title="Contraseña Restablecida">
            <p style={{ margin: '0 0 1rem', lineHeight: 1.5 }}>
              Su contraseña se actualizó correctamente. Ya puede iniciar sesión con su nueva contraseña.
            </p>
            <Link to="/login" className="pj-btn pj-btn-primary pj-btn-sm">
              Ir a Iniciar Sesión
            </Link>
          </Alert>
        ) : (
          <>
            {submitError && (
              <Alert variant="danger" title="No se pudo restablecer la contraseña" style={{ marginBottom: '1.25rem' }}>
                {submitError}
              </Alert>
            )}

            <form
              onSubmit={handleSubmit}
              action="/api/v1/auth/password-recovery/confirm"
              method="POST"
              noValidate
            >
              <Input
                id="reset-token"
                name="token"
                label="Código de recuperación"
                type="text"
                value={token}
                onChange={(e) => handleChangeField('token', e.target.value, setToken)}
                onBlur={() => handleBlur('token')}
                error={touched.token ? fieldErrors.token : undefined}
                helperText="Código de un solo uso, de 16 a 128 caracteres."
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                minLength={16}
                maxLength={128}
                enterKeyHint="next"
                required
              />

              <Input
                id="reset-new-password"
                name="newPassword"
                label="Nueva contraseña"
                type="password"
                value={newPassword}
                onChange={(e) => handleChangeField('newPassword', e.target.value, setNewPassword)}
                onBlur={() => handleBlur('newPassword')}
                error={touched.newPassword ? fieldErrors.newPassword : undefined}
                helperText="Mínimo 8 caracteres y máximo 128."
                autoComplete="new-password"
                minLength={8}
                maxLength={128}
                enterKeyHint="next"
                showPasswordToggle
                required
              />

              <Input
                id="reset-confirm-password"
                name="confirmPassword"
                label="Confirmar nueva contraseña"
                type="password"
                value={confirmPassword}
                onChange={(e) => handleChangeField('confirmPassword', e.target.value, setConfirmPassword)}
                onBlur={() => handleBlur('confirmPassword')}
                error={touched.confirmPassword ? fieldErrors.confirmPassword : undefined}
                autoComplete="new-password"
                minLength={8}
                maxLength={128}
                enterKeyHint="done"
                showPasswordToggle
                required
              />

              <Button
                type="submit"
                variant="primary"
                loading={submitting}
                style={{ width: '100%', minHeight: '48px' }}
              >
                Confirmar Nueva Contraseña
              </Button>
            </form>
          </>
        )}
      </div>
    </div>
  )
}
