import React from 'react'
import { Link, useLocation } from 'react-router-dom'
import { Home, FolderOpen, Banknote, UserCog } from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { PortalBreadcrumbs, BreadcrumbItem } from './PortalBreadcrumbs'
import './portal-beneficiario.css'

export interface PortalLayoutProps {
  title: string
  subtitle?: string
  breadcrumbs: BreadcrumbItem[]
  children: React.ReactNode
}

export const PortalLayout: React.FC<PortalLayoutProps> = ({
  title,
  subtitle,
  breadcrumbs,
  children,
}) => {
  const { pathname } = useLocation()
  const { hasAuthority } = useAuth()

  const canConsultExpedientes = hasAuthority('BENEFICIARIO_EXPEDIENTE_CONSULTAR')
  const canConsultDepositos = hasAuthority('BENEFICIARIO_DEPOSITO_CONSULTAR')

  const isExactPortal = pathname === '/portal'
  const isExpedientes = pathname.startsWith('/portal/expedientes')
  const isDepositos = pathname.startsWith('/portal/depositos')
  const isPerfil = pathname.startsWith('/portal/perfil')

  return (
    <div className="pj-portal-shell">
      <PortalBreadcrumbs items={breadcrumbs} />

      <div style={{ display: 'flex', flexDirection: 'column', gap: '0.35rem' }}>
        <h1 style={{ fontSize: '1.85rem', color: 'var(--pj-slate-dark)', margin: 0 }}>{title}</h1>
        {subtitle && (
          <p style={{ fontSize: '0.95rem', color: 'var(--pj-slate-light)', margin: 0 }}>
            {subtitle}
          </p>
        )}
      </div>

      <nav aria-label="Navegación del portal del beneficiario" className="pj-portal-subnav">
        <Link
          to="/portal"
          className="pj-portal-subnav-link"
          aria-current={isExactPortal ? 'page' : undefined}
        >
          <Home size={16} aria-hidden="true" />
          <span>Inicio</span>
        </Link>

        {canConsultExpedientes && (
          <Link
            to="/portal/expedientes"
            className="pj-portal-subnav-link"
            aria-current={isExpedientes ? 'page' : undefined}
          >
            <FolderOpen size={16} aria-hidden="true" />
            <span>Mis Expedientes</span>
          </Link>
        )}

        {canConsultDepositos && (
          <Link
            to="/portal/depositos"
            className="pj-portal-subnav-link"
            aria-current={isDepositos ? 'page' : undefined}
          >
            <Banknote size={16} aria-hidden="true" />
            <span>Mis Depósitos</span>
          </Link>
        )}

        <Link
          to="/portal/perfil"
          className="pj-portal-subnav-link"
          aria-current={isPerfil ? 'page' : undefined}
        >
          <UserCog size={16} aria-hidden="true" />
          <span>Mi Perfil y Seguridad</span>
        </Link>
      </nav>

      {children}
    </div>
  )
}
