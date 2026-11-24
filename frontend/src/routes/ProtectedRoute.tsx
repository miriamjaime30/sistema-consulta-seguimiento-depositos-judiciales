import React from 'react'
import { Navigate, useLocation } from 'react-router-dom'
import { useAuth } from '../context/AuthContext'
import { Alert } from '../components/common/Alert'
import { ShieldAlert } from 'lucide-react'

export interface ProtectedRouteProps {
  children: React.ReactNode
  requiredRole?: string | string[]
  requiredAuthority?: string
}

export const ProtectedRoute: React.FC<ProtectedRouteProps> = ({
  children,
  requiredRole,
  requiredAuthority,
}) => {
  const { user, isAuthenticated, loading, hasRole, hasAuthority } = useAuth()
  const location = useLocation()

  if (loading) {
    return (
      <div style={{ padding: '3rem', textAlign: 'center', color: 'var(--pj-slate-muted)' }}>
        Cargando contexto de autorización...
      </div>
    )
  }

  if (!isAuthenticated || !user) {
    return <Navigate to="/login" state={{ from: location }} replace />
  }

  // Comprobar roles requeridos
  if (requiredRole) {
    const roles = Array.isArray(requiredRole) ? requiredRole : [requiredRole]
    const matchesRole = roles.some((r) => hasRole(r))

    if (!matchesRole) {
      return (
        <div style={{ maxWidth: '600px', margin: '3rem auto' }}>
          <Alert variant="danger" title="Acceso Denegado (HTTP 403 Forbidden)">
            <p>
              Su cuenta (<strong>{user.username}</strong>) no cuenta con el perfil requerido (
              {roles.join(' o ')}) para acceder a este módulo institucional.
            </p>
            <p style={{ marginTop: '0.5rem', fontSize: '0.85rem', color: 'var(--pj-slate-light)' }}>
              Por estrictas directivas de seguridad jurídica del Poder Judicial, las operaciones están aisladas por rol funcional.
            </p>
          </Alert>
        </div>
      )
    }
  }

  // Comprobar permisos requeridos
  if (requiredAuthority && !hasAuthority(requiredAuthority)) {
    return (
      <div style={{ maxWidth: '600px', margin: '3rem auto' }}>
        <Alert variant="danger" title="Permiso Insuficiente (HTTP 403 Forbidden)">
          <p>
            Su cuenta requiere el permiso específico <code>{requiredAuthority}</code> para ejecutar esta operación.
          </p>
        </Alert>
      </div>
    )
  }

  return <>{children}</>
}
