import React, { useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import {
  LogIn,
  LogOut,
  Shield,
  FileText,
  Search,
  Menu,
  X,
  Landmark,
  FolderOpen,
  Banknote,
  UserCheck,
  UserCog,
} from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { Badge } from '../common/Badge'

export const Header: React.FC = () => {
  const { user, isAuthenticated, logout, hasRole, hasAuthority, hasAnyAuthority } = useAuth()
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false)
  const [imgError, setImgError] = useState(false)

  const handleLogout = () => {
    logout()
    setMobileMenuOpen(false)
    navigate('/login')
  }

  // Coherencia estricta con AppRoutes.tsx y @PreAuthorize del backend
  const isJudicial =
    (hasRole('PERSONAL_JUDICIAL') || hasRole('PERSONAL_VALIDADOR')) &&
    hasAnyAuthority([
      'EXPEDIENTE_CONSULTAR',
      'DEPOSITO_REGISTRAR',
      'DEPOSITO_VALIDAR',
      'ASOCIACION_CONSULTAR',
      'ASOCIACION_REVOCAR_SOLICITAR',
      'ASOCIACION_REVOCAR_VALIDAR',
    ])
  const isAdmin = hasRole('ADMINISTRADOR')
  const isBeneficiary = isAuthenticated && hasRole('BENEFICIARIO')
  const canViewBeneficiaryExpedientes = isBeneficiary && hasAuthority('BENEFICIARIO_EXPEDIENTE_CONSULTAR')
  const canViewBeneficiaryDepositos = isBeneficiary && hasAuthority('BENEFICIARIO_DEPOSITO_CONSULTAR')
  const canViewSeguimientoNav = !isAuthenticated || hasAuthority('REPORTE_CONSULTAR')

  return (
    <header style={{ borderBottom: '1px solid var(--pj-border)', backgroundColor: 'var(--pj-paper)' }}>
      {/* Barra superior de advertencia académica e identidad institucional */}
      <div
        style={{
          backgroundColor: 'var(--pj-slate-dark)',
          color: '#ffffff',
          padding: '0.35rem 1.5rem',
          fontSize: '0.785rem',
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          flexWrap: 'wrap',
          gap: '0.5rem',
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
          <Landmark size={14} style={{ color: '#d1cbc0' }} aria-hidden="true" />
          <span style={{ fontWeight: 600, letterSpacing: '0.02em' }}>
            PODER JUDICIAL DEL PERÚ
          </span>
          <span style={{ color: '#88909c' }} aria-hidden="true">|</span>
          <span style={{ color: '#d1cbc0' }}>Corte Superior de Justicia de Ayacucho</span>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: '0.65rem' }}>
          <span
            style={{
              display: 'inline-block',
              backgroundColor: 'rgba(255, 255, 255, 0.12)',
              border: '1px solid rgba(255, 255, 255, 0.25)',
              borderRadius: '2px',
              padding: '0.1rem 0.5rem',
              fontSize: '0.725rem',
              letterSpacing: '0.04em',
              textTransform: 'uppercase',
              color: '#f5f2eb',
              fontWeight: 500,
            }}
          >
            Prototipo académico no oficial
          </span>
        </div>
      </div>

      {/* Cabecera Principal */}
      <div className="container" style={{ paddingBlock: '0.9rem' }}>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: '1rem' }}>
          {/* Contenedor institucional (logotipo oficial cuando esté disponible, sin distorsión ni filtros) */}
          <Link
            to="/"
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: '0.85rem',
              textDecoration: 'none',
              color: 'inherit',
            }}
          >
            <div
              data-testid="institutional-logo-slot"
              style={{
                minWidth: '60px',
                height: '48px',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                flexShrink: 0,
              }}
            >
              {!imgError ? (
                <img
                  src="/assets/logo-pj.png"
                  alt="Escudo Oficial del Poder Judicial del Perú"
                  style={{
                    maxHeight: '48px',
                    maxWidth: '72px',
                    width: 'auto',
                    height: 'auto',
                    objectFit: 'contain',
                    display: 'block',
                  }}
                  onError={() => setImgError(true)}
                />
              ) : (
                <div
                  data-testid="institutional-logo-fallback"
                  title="Logotipo oficial pendiente (frontend/public/assets/logo-pj.png)"
                  style={{
                    width: '42px',
                    height: '42px',
                    borderRadius: 'var(--radius-sm)',
                    backgroundColor: 'var(--pj-crimson-tint)',
                    border: '1px solid var(--pj-border)',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    color: 'var(--pj-crimson)',
                  }}
                >
                  <Landmark size={24} aria-hidden="true" />
                </div>
              )}
            </div>

            <div>
              <div
                style={{
                  fontFamily: 'var(--font-editorial)',
                  fontSize: '1.18rem',
                  fontWeight: 700,
                  color: 'var(--pj-slate-dark)',
                  lineHeight: 1.15,
                }}
              >
                Consulta y Seguimiento de Depósitos Judiciales
              </div>
              <div
                style={{
                  fontSize: '0.775rem',
                  color: 'var(--pj-slate-muted)',
                  marginTop: '0.15rem',
                  letterSpacing: '0.02em',
                }}
              >
                Distrito Judicial de Ayacucho • Plataforma Digital
              </div>
            </div>
          </Link>

          {/* Navegación para Escritorio */}
          <nav
            aria-label="Navegación principal"
            className="desktop-nav"
          >
            <Link
              to="/"
              aria-current={pathname === '/' ? 'page' : undefined}
              style={{
                display: 'inline-flex',
                alignItems: 'center',
                gap: '0.4rem',
                fontSize: '0.875rem',
                fontWeight: 600,
                color: 'var(--pj-slate)',
                textDecoration: 'none',
              }}
            >
              <Search size={16} aria-hidden="true" />
              <span>Inicio</span>
            </Link>

            {isBeneficiary && (
              <Link
                to="/portal"
                aria-current={pathname === '/portal' ? 'page' : undefined}
                style={{
                  display: 'inline-flex',
                  alignItems: 'center',
                  gap: '0.4rem',
                  fontSize: '0.875rem',
                  fontWeight: 600,
                  color: 'var(--pj-slate)',
                  textDecoration: 'none',
                }}
              >
                <UserCheck size={16} aria-hidden="true" />
                <span>Mi Portal</span>
              </Link>
            )}

            {canViewBeneficiaryExpedientes && (
              <Link
                to="/portal/expedientes"
                aria-current={pathname.startsWith('/portal/expedientes') ? 'page' : undefined}
                style={{
                  display: 'inline-flex',
                  alignItems: 'center',
                  gap: '0.4rem',
                  fontSize: '0.875rem',
                  fontWeight: 600,
                  color: 'var(--pj-slate)',
                  textDecoration: 'none',
                }}
              >
                <FolderOpen size={16} aria-hidden="true" />
                <span>Mis Expedientes</span>
              </Link>
            )}

            {canViewBeneficiaryDepositos && (
              <Link
                to="/portal/depositos"
                aria-current={pathname.startsWith('/portal/depositos') ? 'page' : undefined}
                style={{
                  display: 'inline-flex',
                  alignItems: 'center',
                  gap: '0.4rem',
                  fontSize: '0.875rem',
                  fontWeight: 600,
                  color: 'var(--pj-slate)',
                  textDecoration: 'none',
                }}
              >
                <Banknote size={16} aria-hidden="true" />
                <span>Mis Depósitos</span>
              </Link>
            )}

            {isBeneficiary && (
              <Link
                to="/portal/perfil"
                aria-current={pathname.startsWith('/portal/perfil') ? 'page' : undefined}
                style={{
                  display: 'inline-flex',
                  alignItems: 'center',
                  gap: '0.4rem',
                  fontSize: '0.875rem',
                  fontWeight: 600,
                  color: 'var(--pj-slate)',
                  textDecoration: 'none',
                }}
              >
                <UserCog size={16} aria-hidden="true" />
                <span>Mi Perfil y Seguridad</span>
              </Link>
            )}

            {canViewSeguimientoNav && (
              <Link
                to="/seguimiento"
                aria-current={pathname.startsWith('/seguimiento') ? 'page' : undefined}
                style={{
                  display: 'inline-flex',
                  alignItems: 'center',
                  gap: '0.4rem',
                  fontSize: '0.875rem',
                  fontWeight: 600,
                  color: 'var(--pj-slate)',
                  textDecoration: 'none',
                }}
              >
                <FileText size={16} aria-hidden="true" />
                <span>{isAuthenticated ? 'Trazabilidad de Reportes' : 'Consulta Ciudadana'}</span>
              </Link>
            )}

            {isJudicial && (
              <Link
                to="/judicial"
                aria-current={pathname.startsWith('/judicial') ? 'page' : undefined}
                style={{
                  display: 'inline-flex',
                  alignItems: 'center',
                  gap: '0.4rem',
                  fontSize: '0.875rem',
                  fontWeight: 600,
                  color: 'var(--pj-slate)',
                  textDecoration: 'none',
                }}
              >
                <Shield size={16} aria-hidden="true" />
                <span>Área Judicial</span>
              </Link>
            )}

            {isAdmin && (
              <Link
                to="/admin"
                aria-current={pathname.startsWith('/admin') ? 'page' : undefined}
                style={{
                  display: 'inline-flex',
                  alignItems: 'center',
                  gap: '0.4rem',
                  fontSize: '0.875rem',
                  fontWeight: 600,
                  color: 'var(--pj-slate)',
                  textDecoration: 'none',
                }}
              >
                <Shield size={16} aria-hidden="true" />
                <span>Administración</span>
              </Link>
            )}

            <div style={{ width: '1px', height: '24px', backgroundColor: 'var(--pj-border)' }} aria-hidden="true" />

            {/* Estado de Autenticación */}
            {isAuthenticated && user ? (
              <div style={{ display: 'flex', alignItems: 'center', gap: '0.75rem' }}>
                <div style={{ textAlign: 'right', lineHeight: 1.2 }}>
                  <div style={{ fontSize: '0.85rem', fontWeight: 600, color: 'var(--pj-slate-dark)' }}>
                    {user.username}
                  </div>
                  <div style={{ marginTop: '0.15rem' }}>
                    <Badge variant={isAdmin ? 'danger' : 'info'}>
                      {user.roles[0]?.replace('ROLE_', '') || 'USUARIO'}
                    </Badge>
                  </div>
                </div>

                <button
                  type="button"
                  onClick={handleLogout}
                  className="pj-btn pj-btn-secondary pj-btn-sm"
                  title="Cerrar sesión institucional"
                  style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem' }}
                >
                  <LogOut size={14} aria-hidden="true" />
                  <span>Salir</span>
                </button>
              </div>
            ) : (
              <Link
                to="/login"
                className="pj-btn pj-btn-primary pj-btn-sm"
                style={{ display: 'inline-flex', alignItems: 'center', gap: '0.4rem' }}
              >
                <LogIn size={15} aria-hidden="true" />
                <span>Acceso Institucional</span>
              </Link>
            )}
          </nav>

          {/* Botón de Menú Móvil con estado ARIA accesible */}
          <button
            type="button"
            className="mobile-menu-btn"
            onClick={() => setMobileMenuOpen(!mobileMenuOpen)}
            aria-expanded={mobileMenuOpen}
            aria-controls="mobile-nav-menu"
            aria-label={mobileMenuOpen ? 'Cerrar menú de navegación' : 'Abrir menú de navegación'}
            style={{
              background: 'none',
              border: '1px solid var(--pj-border)',
              borderRadius: 'var(--radius-sm)',
              padding: '0.45rem',
              minWidth: '44px',
              minHeight: '44px',
              color: 'var(--pj-slate)',
              cursor: 'pointer',
            }}
          >
            {mobileMenuOpen ? <X size={22} aria-hidden="true" /> : <Menu size={22} aria-hidden="true" />}
          </button>
        </div>

        {/* Desplegable Menú Móvil */}
        {mobileMenuOpen && (
          <nav
            id="mobile-nav-menu"
            style={{
              marginTop: '1rem',
              paddingTop: '1rem',
              borderTop: '1px solid var(--pj-border)',
              display: 'flex',
              flexDirection: 'column',
              gap: '0.75rem',
            }}
            aria-label="Menú móvil"
          >
            <Link
              to="/"
              aria-current={pathname === '/' ? 'page' : undefined}
              onClick={() => setMobileMenuOpen(false)}
              style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
            >
              Inicio
            </Link>
            {isBeneficiary && (
              <Link
                to="/portal"
                aria-current={pathname === '/portal' ? 'page' : undefined}
                onClick={() => setMobileMenuOpen(false)}
                style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
              >
                Mi Portal
              </Link>
            )}
            {canViewBeneficiaryExpedientes && (
              <Link
                to="/portal/expedientes"
                aria-current={pathname.startsWith('/portal/expedientes') ? 'page' : undefined}
                onClick={() => setMobileMenuOpen(false)}
                style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
              >
                Mis Expedientes
              </Link>
            )}
            {canViewBeneficiaryDepositos && (
              <Link
                to="/portal/depositos"
                aria-current={pathname.startsWith('/portal/depositos') ? 'page' : undefined}
                onClick={() => setMobileMenuOpen(false)}
                style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
              >
                Mis Depósitos
              </Link>
            )}
            {isBeneficiary && (
              <Link
                to="/portal/perfil"
                aria-current={pathname.startsWith('/portal/perfil') ? 'page' : undefined}
                onClick={() => setMobileMenuOpen(false)}
                style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
              >
                Mi Perfil y Seguridad
              </Link>
            )}
            {canViewSeguimientoNav && (
              <Link
                to="/seguimiento"
                aria-current={pathname.startsWith('/seguimiento') ? 'page' : undefined}
                onClick={() => setMobileMenuOpen(false)}
                style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
              >
                {isAuthenticated ? 'Trazabilidad de Reportes' : 'Consulta Ciudadana'}
              </Link>
            )}
            {isJudicial && (
              <Link
                to="/judicial"
                aria-current={pathname.startsWith('/judicial') ? 'page' : undefined}
                onClick={() => setMobileMenuOpen(false)}
                style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
              >
                Área Judicial
              </Link>
            )}
            {isAdmin && (
              <Link
                to="/admin"
                aria-current={pathname.startsWith('/admin') ? 'page' : undefined}
                onClick={() => setMobileMenuOpen(false)}
                style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
              >
                Administración
              </Link>
            )}
            <div style={{ marginTop: '0.5rem', paddingTop: '0.5rem', borderTop: '1px solid var(--pj-border)' }}>
              {isAuthenticated && user ? (
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                  <span style={{ fontSize: '0.85rem', fontWeight: 600 }}>{user.username}</span>
                  <button type="button" onClick={handleLogout} className="pj-btn pj-btn-secondary pj-btn-sm">
                    Salir
                  </button>
                </div>
              ) : (
                <Link
                  to="/login"
                  onClick={() => setMobileMenuOpen(false)}
                  className="pj-btn pj-btn-primary pj-btn-sm"
                  style={{ width: '100%', textAlign: 'center' }}
                >
                  Acceso Institucional
                </Link>
              )}
            </div>
          </nav>
        )}
      </div>

      <style>{`
        .desktop-nav {
          display: flex;
          align-items: center;
          gap: 1.25rem;
        }
        .mobile-menu-btn {
          display: none;
        }
        @media (max-width: 820px) {
          .desktop-nav {
            display: none;
          }
          .mobile-menu-btn {
            display: inline-flex;
            align-items: center;
            justify-content: center;
          }
        }
      `}</style>
    </header>
  )
}
