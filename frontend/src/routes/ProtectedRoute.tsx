import React from 'react'
import { Link, Navigate, useLocation } from 'react-router-dom'
import { useAuth } from '../context/AuthContext'
import { Alert } from '../components/common/Alert'

export interface ProtectedRouteProps {
  children: React.ReactNode
  requiredRole?: string | string[]
  requiredAuthority?: string | string[]
}

/**
 * Aviso único de acceso no autorizado. No revela roles, permisos internos ni códigos de respuesta,
 * para no exponer cómo está organizado el control de acceso.
 */
const AccesoNoAutorizado: React.FC = () => (
  <div style={{ maxWidth: '600px', margin: '3rem auto' }}>
    <Alert variant="danger" title="Acceso no autorizado">
      <p>Su cuenta no tiene autorización para acceder a esta sección.</p>
      <p style={{ marginTop: '0.5rem', fontSize: '0.85rem', color: 'var(--pj-slate-light)' }}>
        Si considera que debería tener acceso, comuníquese con la administración del sistema.
      </p>
      <div style={{ marginTop: '0.85rem' }}>
        <Link to="/" className="pj-btn pj-btn-outline pj-btn-sm">
          Volver al inicio
        </Link>
      </div>
    </Alert>
  </div>
)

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
  const { user, isAuthenticated, loading, isManualLogout, hasRole, hasAnyAuthority } = useAuth()
  const location = useLocation()

  if (loading) {
    return (
      <div style={{ padding: '3rem', textAlign: 'center', color: 'var(--pj-slate-muted)' }}>
        Verificando su sesión...
      </div>
    )
  }

  if (!isAuthenticated || !user) {
    return <Navigate to="/login" state={isManualLogout ? undefined : { from: location }} replace />
  }

  if (requiredRole) {
    const roles = Array.isArray(requiredRole) ? requiredRole : [requiredRole]
    const matchesRole = roles.some((r) => hasRole(r))

    if (!matchesRole) {
      return <AccesoNoAutorizado />
    }
  }

  if (requiredAuthority) {
    const authorities = Array.isArray(requiredAuthority) ? requiredAuthority : [requiredAuthority]
    if (!hasAnyAuthority(authorities)) {
      return <AccesoNoAutorizado />
    }
  }

  return <>{children}</>
}
