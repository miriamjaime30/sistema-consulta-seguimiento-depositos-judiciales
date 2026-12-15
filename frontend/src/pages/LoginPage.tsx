import React, { useState, useEffect } from 'react'
import { Link, useNavigate, useLocation } from 'react-router-dom'
import { Sparkles, Shield, KeyRound } from 'lucide-react'
import { useAuth } from '../context/AuthContext'
import { authService } from '../services/auth.service'
import { Input } from '../components/common/Input'
import { Button } from '../components/common/Button'
import { Alert } from '../components/common/Alert'
import { ApiError } from '../types/api.types'
import { UserPrincipal } from '../types/auth.types'
import { MENSAJE_SESION_EXPIRADA, MENSAJE_SESION_NO_VALIDADA, mensajeErrorEstandar } from '../utils/etiquetasUI'

const isAuthorizedRedirectPath = (targetUser: UserPrincipal | null, pathname?: string): boolean => {
  if (!targetUser || !pathname || pathname === '/' || pathname === '/login') {
    return false
  }
  if (pathname === '/portal' || pathname.startsWith('/portal/')) {
    return authService.hasRole(targetUser, 'BENEFICIARIO')
  }
  if (pathname === '/judicial' || pathname.startsWith('/judicial/')) {
    return (
      authService.hasRole(targetUser, 'PERSONAL_JUDICIAL') ||
      authService.hasRole(targetUser, 'PERSONAL_VALIDADOR')
    )
  }
  if (pathname === '/admin' || pathname.startsWith('/admin/')) {
    return authService.hasRole(targetUser, 'ADMINISTRADOR')
  }
  if (pathname === '/seguimiento') {
    return authService.hasAuthority(targetUser, 'REPORTE_CONSULTAR')
  }
  return false
}

/**
 * Página de acceso institucional respaldada por identity-service (`POST /api/v1/auth/login`).
 *
 * Seguridad:
 * - No contiene contraseñas ni credenciales reales codificadas en código fuente.
 * - Cualquier asistencia de evaluación sintética en desarrollo queda estrictamente aislada
 *   bajo `import.meta.env.DEV && !import.meta.env.PROD` y activación explícita por variable local,
 *   eliminándose por dead-code elimination en el build de producción.
 */
export const LoginPage: React.FC = () => {
  const { login, user, isAuthenticated, hasRole, sessionExpiredNotice, sessionErrorNotice, clearSessionExpiredNotice } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const fromPath = (location.state as { from?: { pathname: string } })?.from?.pathname

  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (isAuthenticated && user) {
      if (fromPath && isAuthorizedRedirectPath(user, fromPath)) {
        navigate(fromPath, { replace: true })
        return
      }
      navigate(hasRole('BENEFICIARIO') ? '/portal' : '/', { replace: true })
    }
  }, [isAuthenticated, user, hasRole, navigate, fromPath])

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    setError(null)
    clearSessionExpiredNotice()

    if (!username.trim() || !password) {
      setError('Ingrese su usuario y su contraseña.')
      return
    }

    setLoading(true)
    try {
      await login({ username: username.trim(), password })
      const loggedUser = authService.getCurrentUser()
      if (fromPath && isAuthorizedRedirectPath(loggedUser, fromPath)) {
        navigate(fromPath, { replace: true })
      } else {
        navigate(authService.hasRole(loggedUser, 'BENEFICIARIO') ? '/portal' : '/', { replace: true })
      }
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 423) {
          setError('Su cuenta está bloqueada temporalmente por varios intentos fallidos. Inténtelo nuevamente más tarde.')
        } else if (err.status === 403) {
          // El backend responde 403 a una cuenta inactiva, pero un 403 también puede deberse a otras causas
          // (p. ej., una solicitud rechazada por el control de origen del sistema): no se afirma la causa.
          setError('No es posible iniciar sesión en este momento. Si el problema continúa, comuníquese con la administración del sistema.')
        } else {
          // 401 en el inicio de sesión significa datos de acceso incorrectos, no sesión expirada.
          setError(mensajeErrorEstandar(err.status, { autenticacion: 'inicio-sesion' }))
        }
      } else {
        // Solo AuthContext.login lanza un Error no-API: la sesión recibida no pudo validarse.
        setError(MENSAJE_SESION_NO_VALIDADA)
      }
    } finally {
      setLoading(false)
    }
  }

  // Solo habilitado en desarrollo local cuando se activa explícitamente via .env.local;
  // Vite sustituye import.meta.env.DEV por false en builds de producción y elimina este bloque.
  const showSyntheticDevShortcuts =
    import.meta.env.DEV &&
    !import.meta.env.PROD &&
    import.meta.env.VITE_ENABLE_SYNTHETIC_ACCESS === 'true'

  const devJudicialUser = import.meta.env.DEV ? import.meta.env.VITE_EVAL_JUDICIAL_USER || '' : ''
  const devAdminUser = import.meta.env.DEV ? import.meta.env.VITE_EVAL_ADMIN_USER || '' : ''

  return (
    <div style={{ maxWidth: '480px', margin: '2rem auto' }}>
      <div className="pj-card" style={{ padding: '2.5rem 2rem' }}>
        <div style={{ textAlign: 'center', marginBottom: '2rem' }}>
          <div
            data-testid="login-logo-slot"
            style={{
              margin: '0 auto 1.25rem',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            <img
              src="/assets/logo-pj.png"
              alt="Escudo Oficial del Poder Judicial del Perú"
              style={{
                maxHeight: '88px',
                maxWidth: '140px',
                width: 'auto',
                height: 'auto',
                objectFit: 'contain',
                display: 'block',
              }}
            />
          </div>

          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', textTransform: 'uppercase', letterSpacing: '0.04em' }}>
            Poder Judicial del Perú
          </div>
          <h1 style={{ fontSize: '1.45rem', marginTop: '0.25rem' }}>
            Acceso Institucional
          </h1>
          <p style={{ fontSize: '0.875rem', marginTop: '0.35rem' }}>
            Corte Superior de Justicia de Ayacucho
          </p>
        </div>

        {sessionExpiredNotice && !error && (
          <Alert variant="warning" title="Sesión expirada" style={{ marginBottom: '1.5rem' }}>
            {MENSAJE_SESION_EXPIRADA}
          </Alert>
        )}

        {!sessionExpiredNotice && sessionErrorNotice && !error && (
          <Alert variant="danger" title="Sesión no validada" style={{ marginBottom: '1.5rem' }}>
            {sessionErrorNotice}
          </Alert>
        )}

        {error && (
          <Alert variant="danger" style={{ marginBottom: '1.5rem' }}>
            {error}
          </Alert>
        )}

        <form onSubmit={handleSubmit} action="/api/v1/auth/login" method="POST">
          <Input
            label="Usuario o correo electrónico"
            id="login-username"
            name="username"
            type="text"
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            placeholder="Ingrese su usuario o correo electrónico"
            autoComplete="username"
            spellCheck={false}
            autoCapitalize="none"
            autoCorrect="off"
            enterKeyHint="next"
            required
            helperText="Use el usuario o el correo electrónico con el que fue registrado en el sistema."
          />

          <Input
            label="Contraseña"
            id="login-password"
            name="password"
            type="password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            placeholder="Ingrese su contraseña"
            autoComplete="current-password"
            enterKeyHint="done"
            showPasswordToggle
            required
          />

          <div style={{ display: 'flex', justifyContent: 'flex-end', marginBottom: '0.75rem' }}>
            <Link
              to="/recuperar-contrasena"
              style={{
                fontSize: '0.85rem',
                color: 'var(--pj-crimson-dark)',
                textDecoration: 'underline',
                textUnderlineOffset: '3px',
              }}
            >
              ¿Olvidaste tu contraseña?
            </Link>
          </div>

          <Button
            type="submit"
            variant="primary"
            loading={loading}
            style={{ width: '100%', marginTop: '0.5rem', height: '48px' }}
          >
            Iniciar sesión
          </Button>
        </form>

        {showSyntheticDevShortcuts && (devJudicialUser || devAdminUser) && (
          <div
            data-testid="dev-eval-access-panel"
            style={{
              marginTop: '2rem',
              paddingTop: '1.5rem',
              borderTop: '1px solid var(--pj-border)',
              backgroundColor: 'var(--pj-sand-light)',
              marginInline: '-2rem',
              marginBottom: '-2.5rem',
              paddingInline: '2rem',
              paddingBottom: '2rem',
              borderRadius: '0 0 var(--radius-md) var(--radius-md)',
            }}
          >
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.4rem', marginBottom: '0.75rem', color: 'var(--pj-slate)' }}>
              <Sparkles size={16} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
              <span style={{ fontSize: '0.825rem', fontWeight: 600 }}>
                Asistencia de Evaluación Local (Solo Desarrollo)
              </span>
            </div>

            <p style={{ fontSize: '0.785rem', color: 'var(--pj-slate-muted)', marginBottom: '0.85rem', lineHeight: 1.4 }}>
              Autocompleta el identificador configurado en variables locales de entorno sin almacenar contraseñas en código:
            </p>

            <div style={{ display: 'flex', flexDirection: 'column', gap: '0.5rem' }}>
              {devJudicialUser && (
                <button
                  type="button"
                  onClick={() => {
                    setUsername(devJudicialUser)
                    setError(null)
                  }}
                  className="pj-btn pj-btn-secondary pj-btn-sm"
                  style={{ justifyContent: 'flex-start', textAlign: 'left', width: '100%' }}
                >
                  <Shield size={14} style={{ color: 'var(--pj-success)' }} aria-hidden="true" />
                  <span>Usar usuario judicial: {devJudicialUser}</span>
                </button>
              )}

              {devAdminUser && (
                <button
                  type="button"
                  onClick={() => {
                    setUsername(devAdminUser)
                    setError(null)
                  }}
                  className="pj-btn pj-btn-secondary pj-btn-sm"
                  style={{ justifyContent: 'flex-start', textAlign: 'left', width: '100%' }}
                >
                  <KeyRound size={14} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
                  <span>Usar usuario administrador: {devAdminUser}</span>
                </button>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  )
}
