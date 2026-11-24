import React, { useState } from 'react'
import { useNavigate, useLocation, Link } from 'react-router-dom'
import { Landmark, Shield, KeyRound, AlertCircle, Sparkles } from 'lucide-react'
import { useAuth } from '../context/AuthContext'
import { Input } from '../components/common/Input'
import { Button } from '../components/common/Button'
import { Alert } from '../components/common/Alert'
import { ApiError } from '../types/api.types'

export const LoginPage: React.FC = () => {
  const { login, isAuthenticated } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const from = (location.state as { from?: { pathname: string } })?.from?.pathname || '/seguimiento'

  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)

  // Si ya está autenticado, redirigir
  React.useEffect(() => {
    if (isAuthenticated) {
      navigate(from, { replace: true })
    }
  }, [isAuthenticated, navigate, from])

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    setError(null)

    if (!username.trim() || !password) {
      setError('Por favor complete su usuario y contraseña institucional.')
      return
    }

    setLoading(true)
    try {
      await login({ username: username.trim(), password })
      navigate(from, { replace: true })
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 401) {
          setError('Credenciales incorrectas. Verifique su usuario y contraseña institucional.')
        } else if (err.status === 423) {
          setError('Cuenta temporalmente bloqueada por reiterados intentos fallidos. Intente más tarde.')
        } else {
          setError(err.message || 'Error al comunicarse con el servicio de identidad.')
        }
      } else {
        setError('No se pudo establecer conexión con el API Gateway de autenticación.')
      }
    } finally {
      setLoading(false)
    }
  }

  const fillSyntheticCredentials = (user: string, pass: string) => {
    setUsername(user)
    setPassword(pass)
    setError(null)
  }

  return (
    <div style={{ maxWidth: '480px', margin: '2rem auto' }}>
      <div className="pj-card" style={{ padding: '2.5rem 2rem' }}>
        {/* Membrete institucional */}
        <div style={{ textAlign: 'center', marginBottom: '2rem' }}>
          <div
            style={{
              width: '60px',
              height: '60px',
              margin: '0 auto 1rem',
              borderRadius: 'var(--radius-sm)',
              backgroundColor: 'var(--pj-crimson-tint)',
              border: '1px solid var(--pj-border)',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
              color: 'var(--pj-crimson)',
            }}
          >
            <Landmark size={32} />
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

        {error && (
          <Alert variant="danger" className="mb-4" style={{ marginBottom: '1.5rem' }}>
            {error}
          </Alert>
        )}

        <form onSubmit={handleSubmit} method="POST">
          <Input
            label="Usuario Institucional"
            id="login-username"
            name="username"
            type="text"
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            placeholder="ej. operador.judicial"
            autoComplete="username"
            spellCheck="false"
            autoCapitalize="none"
            autoCorrect="off"
            required
            helperText="Identificador oficial asignado para acceso a la sede judicial."
          />

          <Input
            label="Contraseña"
            id="login-password"
            name="password"
            type="password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            placeholder="••••••••••••"
            autoComplete="current-password"
            showPasswordToggle
            required
          />

          <Button
            type="submit"
            variant="primary"
            loading={loading}
            style={{ width: '100%', marginTop: '0.5rem', height: '48px' }}
          >
            Iniciar Sesión Segura
          </Button>
        </form>

        {/* Panel de asistencia académica para evaluación con credenciales sintéticas */}
        <div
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
            <Sparkles size={16} style={{ color: 'var(--pj-crimson)' }} />
            <span style={{ fontSize: '0.825rem', fontWeight: 600 }}>
              Credenciales Sintéticas de Evaluación
            </span>
          </div>

          <p style={{ fontSize: '0.785rem', color: 'var(--pj-slate-muted)', marginBottom: '0.85rem', lineHeight: 1.4 }}>
            Haga clic para autocompletar con usuarios de prueba sembrados en <code>identity-service</code>:
          </p>

          <div style={{ display: 'flex', flexDirection: 'column', gap: '0.5rem' }}>
            <button
              type="button"
              onClick={() => fillSyntheticCredentials('operador.judicial', 'Judicial#2026!')}
              className="pj-btn pj-btn-secondary pj-btn-sm"
              style={{ justifyContent: 'flex-start', textAlign: 'left', width: '100%' }}
            >
              <Shield size={14} style={{ color: 'var(--pj-success)' }} />
              <div style={{ flex: 1 }}>
                <strong>Personal Judicial:</strong> operador.judicial (REPORTE_CONSULTAR)
              </div>
            </button>

            <button
              type="button"
              onClick={() => fillSyntheticCredentials('admin.general', 'Admin#2026!')}
              className="pj-btn pj-btn-secondary pj-btn-sm"
              style={{ justifyContent: 'flex-start', textAlign: 'left', width: '100%' }}
            >
              <KeyRound size={14} style={{ color: 'var(--pj-crimson)' }} />
              <div style={{ flex: 1 }}>
                <strong>Administrador:</strong> admin.general (Métricas y Diagnóstico)
              </div>
            </button>
          </div>
        </div>
      </div>
    </div>
  )
}
