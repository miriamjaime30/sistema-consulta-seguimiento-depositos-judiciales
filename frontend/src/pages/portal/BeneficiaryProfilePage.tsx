import React, { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { LogOut, KeyRound, ShieldCheck } from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { authService } from '../../services/auth.service'
import { ApiError } from '../../types/api.types'
import { PortalLayout } from '../../components/portal/PortalLayout'
import { Input } from '../../components/common/Input'
import { Button } from '../../components/common/Button'
import { Alert } from '../../components/common/Alert'
import { Badge } from '../../components/common/Badge'
import { MENSAJE_SIN_CONEXION, etiquetaRol, mensajeErrorEstandar } from '../../utils/etiquetasUI'

/** Tipo RFC 7807 de identity-service para una contraseña actual incorrecta en el cambio de contraseña. */
const TIPO_CONTRASENA_ACTUAL_INCORRECTA = 'urn:pj-ayacucho:problem:invalid-credentials'

interface ChangePasswordErrors {
  currentPassword?: string
  newPassword?: string
  confirmPassword?: string
}

export const BeneficiaryProfilePage: React.FC = () => {
  const { user, logout } = useAuth()
  const navigate = useNavigate()

  const [currentPassword, setCurrentPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [confirmPassword, setConfirmPassword] = useState('')

  const [fieldErrors, setFieldErrors] = useState<ChangePasswordErrors>({})
  const [touched, setTouched] = useState<Record<keyof ChangePasswordErrors, boolean>>({
    currentPassword: false,
    newPassword: false,
    confirmPassword: false,
  })
  const [submitting, setSubmitting] = useState(false)
  const [submitError, setSubmitError] = useState<string | null>(null)
  const [submitSuccess, setSubmitSuccess] = useState<string | null>(null)

  const validateField = (
    field: keyof ChangePasswordErrors,
    values: { currentPassword: string; newPassword: string; confirmPassword: string }
  ): string | undefined => {
    if (field === 'currentPassword') {
      if (!values.currentPassword) return 'Ingrese su contraseña actual.'
      return undefined
    }
    if (field === 'newPassword') {
      if (!values.newPassword) return 'Ingrese la nueva contraseña.'
      if (values.newPassword.length < 8 || values.newPassword.length > 128) {
        return 'La nueva contraseña debe tener entre 8 y 128 caracteres.'
      }
      if (values.currentPassword && values.newPassword === values.currentPassword) {
        return 'La nueva contraseña debe ser diferente a la contraseña actual.'
      }
      return undefined
    }
    if (field === 'confirmPassword') {
      if (!values.confirmPassword) return 'Confirme la nueva contraseña.'
      if (values.confirmPassword !== values.newPassword) {
        return 'Las contraseñas nuevas no coinciden.'
      }
      return undefined
    }
    return undefined
  }

  const handleBlur = (field: keyof ChangePasswordErrors) => {
    setTouched((prev) => ({ ...prev, [field]: true }))
    const msg = validateField(field, { currentPassword, newPassword, confirmPassword })
    setFieldErrors((prev) => ({ ...prev, [field]: msg }))
  }

  const handleChangeField = (
    field: keyof ChangePasswordErrors,
    value: string,
    setter: React.Dispatch<React.SetStateAction<string>>
  ) => {
    setter(value)
    setSubmitError(null)
    setSubmitSuccess(null)
    if (fieldErrors[field]) {
      setFieldErrors((prev) => ({ ...prev, [field]: undefined }))
    }
  }

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    setSubmitError(null)
    setSubmitSuccess(null)

    const values = { currentPassword, newPassword, confirmPassword }
    const nextErrors: ChangePasswordErrors = {
      currentPassword: validateField('currentPassword', values),
      newPassword: validateField('newPassword', values),
      confirmPassword: validateField('confirmPassword', values),
    }
    setTouched({ currentPassword: true, newPassword: true, confirmPassword: true })
    setFieldErrors(nextErrors)

    const firstInvalidId = nextErrors.currentPassword
      ? 'change-current-password'
      : nextErrors.newPassword
        ? 'change-new-password'
        : nextErrors.confirmPassword
          ? 'change-confirm-password'
          : null

    if (firstInvalidId) {
      document.getElementById(firstInvalidId)?.focus()
      return
    }

    setSubmitting(true)
    try {
      await authService.changePassword({
        currentPassword,
        newPassword,
      })
      setCurrentPassword('')
      setNewPassword('')
      setConfirmPassword('')
      setTouched({ currentPassword: false, newPassword: false, confirmPassword: false })
      setFieldErrors({})
      setSubmitSuccess('Su contraseña se actualizó correctamente.')
    } catch (err) {
      if (err instanceof ApiError) {
        // El detalle del servidor puede ser técnico: se muestra un mensaje comprensible según el caso.
        setSubmitError(
          err.status === 401 && err.problemDetails?.type === TIPO_CONTRASENA_ACTUAL_INCORRECTA
            ? 'La contraseña actual no es correcta. Verifíquela e inténtelo nuevamente.'
            : err.status === 400 || err.status === 422
              ? 'No se pudo cambiar la contraseña. Verifique que la nueva contraseña sea distinta de la actual y tenga entre 8 y 128 caracteres.'
              : mensajeErrorEstandar(err.status, { accion: 'cambiar la contraseña' })
        )
      } else {
        setSubmitError(MENSAJE_SIN_CONEXION)
      }
    } finally {
      setSubmitting(false)
    }
  }

  const handleLogout = () => {
    logout()
    navigate('/login', { replace: true, state: null })
  }

  return (
    <PortalLayout
      title="Mi Perfil y Seguridad"
      subtitle="Datos de su cuenta, cierre de sesión y cambio de contraseña."
      breadcrumbs={[
        { label: 'Inicio', to: '/portal' },
        { label: 'Mi Perfil y Seguridad', to: '/portal/perfil' },
      ]}
    >
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(300px, 1fr))', gap: '1.5rem' }}>
        <section className="pj-card" aria-labelledby="perfil-sesion-heading">
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '1rem' }}>
            <ShieldCheck size={18} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
            <h2 id="perfil-sesion-heading" style={{ fontSize: '1.15rem', margin: 0 }}>
              Datos de su cuenta
            </h2>
          </div>

          <dl style={{ display: 'flex', flexDirection: 'column', gap: '0.85rem', margin: 0 }}>
            <div className="pj-portal-kv">
              <dt className="pj-portal-kv-label">Usuario</dt>
              <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{user?.username || 'No disponible'}</dd>
            </div>
            <div className="pj-portal-kv">
              <dt className="pj-portal-kv-label">Correo Registrado</dt>
              <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{user?.correo || 'No registrado'}</dd>
            </div>
            <div className="pj-portal-kv">
              <dt className="pj-portal-kv-label">Rol</dt>
              <dd style={{ margin: '0.15rem 0 0', display: 'flex', gap: '0.4rem', flexWrap: 'wrap' }}>
                {(user?.roles ?? []).map((r) => (
                  <Badge key={r} variant="info">
                    {etiquetaRol(r)}
                  </Badge>
                ))}
              </dd>
            </div>
          </dl>

          <p style={{ fontSize: '0.84rem', color: 'var(--pj-slate-muted)', lineHeight: 1.5, marginTop: '1.1rem' }}>
            La actualización de datos personales o vinculaciones a expedientes debe solicitarse presencialmente ante el
            despacho judicial correspondiente.
          </p>

          <div style={{ marginTop: '1.25rem', paddingTop: '1rem', borderTop: '1px solid var(--pj-border)' }}>
            <Button
              type="button"
              variant="secondary"
              onClick={handleLogout}
              style={{ minHeight: '44px' }}
            >
              <LogOut size={16} aria-hidden="true" />
              <span>Cerrar sesión</span>
            </Button>
          </div>
        </section>

        <section className="pj-card" aria-labelledby="cambiar-contrasena-heading">
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '1rem' }}>
            <KeyRound size={18} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
            <h2 id="cambiar-contrasena-heading" style={{ fontSize: '1.15rem', margin: 0 }}>
              Cambiar Contraseña
            </h2>
          </div>

          {submitSuccess && (
            <Alert variant="success" title="Contraseña Actualizada" style={{ marginBottom: '1rem' }}>
              {submitSuccess}
            </Alert>
          )}

          {submitError && (
            <Alert variant="danger" title="No se pudo cambiar la contraseña" style={{ marginBottom: '1rem' }}>
              {submitError}
            </Alert>
          )}

          <form
            onSubmit={handleSubmit}
            action="/api/v1/auth/change-password"
            method="POST"
            aria-labelledby="cambiar-contrasena-heading"
            noValidate
          >
            <Input
              id="change-current-password"
              name="currentPassword"
              label="Contraseña actual"
              type="password"
              value={currentPassword}
              onChange={(e) => handleChangeField('currentPassword', e.target.value, setCurrentPassword)}
              onBlur={() => handleBlur('currentPassword')}
              error={touched.currentPassword ? fieldErrors.currentPassword : undefined}
              autoComplete="current-password"
              enterKeyHint="next"
              showPasswordToggle
              required
            />

            <Input
              id="change-new-password"
              name="newPassword"
              label="Nueva contraseña"
              type="password"
              value={newPassword}
              onChange={(e) => handleChangeField('newPassword', e.target.value, setNewPassword)}
              onBlur={() => handleBlur('newPassword')}
              error={touched.newPassword ? fieldErrors.newPassword : undefined}
              helperText="Entre 8 y 128 caracteres, diferente a la contraseña actual."
              autoComplete="new-password"
              minLength={8}
              maxLength={128}
              enterKeyHint="next"
              showPasswordToggle
              required
            />

            <Input
              id="change-confirm-password"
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
              Actualizar Contraseña
            </Button>
          </form>
        </section>
      </div>
    </PortalLayout>
  )
}
