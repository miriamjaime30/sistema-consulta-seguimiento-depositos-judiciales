import React from 'react'
import { Navigate, useLocation } from 'react-router-dom'
import { useAuth } from '../context/AuthContext'
import { Alert } from '../components/common/Alert'

export interface ProtectedRouteProps {
  children: React.ReactNode
  requiredRole?: string | string[]
  requiredAuthority?: string | string[]
}

/**
 * Guardia de ruta de interfaz basado en el payload decodificado de sesión.
 * Nota de seguridad: Este control únicamente ordena la navegación en cliente;
 * toda verificación criptográfica RS256 y autorización definitiva (@PreAuthorize)
 * se ejecuta obligatoriamente en API Gateway y cada microservicio backend.
 */
export const ProtectedRoute: React.FC<ProtectedRouteProps> = ({
  children,
  requiredRole,
  requiredAuthority,
}) => {
  const { user, isAuthenticated, loading, hasRole, hasAnyAuthority } = useAuth()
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

  if (requiredRole) {
    const roles = Array.isArray(requiredRole) ? requiredRole : [requiredRole]
    const matchesRole = roles.some((r) => hasRole(r))

    if (!matchesRole) {
      return (
        <div style={{ maxWidth: '600px', margin: '3rem auto' }}>
          <Alert variant="danger" title="Acceso Denegado (HTTP 403 Forbidden)">
            <p>
              Su cuenta (<strong>{user.username}</strong>) no cuenta con el rol requerido (
              {roles.join(' o ')}) para acceder a este módulo institucional.
            </p>
            <p style={{ marginTop: '0.5rem', fontSize: '0.85rem', color: 'var(--pj-slate-light)' }}>
              Por directivas de seguridad jurídica del Poder Judicial, las funciones jurisdiccionales,
              de validación y administrativas se encuentran estrictamente segregadas.
            </p>
          </Alert>
        </div>
      )
    }
  }

  if (requiredAuthority) {
    const authorities = Array.isArray(requiredAuthority) ? requiredAuthority : [requiredAuthority]
    if (!hasAnyAuthority(authorities)) {
      return (
        <div style={{ maxWidth: '600px', margin: '3rem auto' }}>
          <Alert variant="danger" title="Permiso Insuficiente (HTTP 403 Forbidden)">
            <p>
              Su cuenta (<strong>{user.username}</strong>) no posee el permiso específico{' '}
              <code>{authorities.join(' o ')}</code> requerido para acceder a esta vista.
            </p>
          </Alert>
        </div>
      )
    }
  }

  return <>{children}</>
}
