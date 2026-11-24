import React, { useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { LogIn, LogOut, Shield, FileText, Search, User, Menu, X, Landmark } from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { Badge } from '../common/Badge'

export const Header: React.FC = () => {
  const { user, isAuthenticated, logout, hasRole, hasAuthority } = useAuth()
  const navigate = useNavigate()
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false)
  const [imgError, setImgError] = useState(false)

  const handleLogout = () => {
    logout()
    navigate('/login')
  }

  const isJudicial = hasRole('PERSONAL_JUDICIAL') || hasRole('PERSONAL_VALIDADOR') || hasAuthority('REPORTE_CONSULTAR')
  const isAdmin = hasRole('ADMINISTRADOR')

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
          <Landmark size={14} style={{ color: '#d1cbc0' }} />
          <span style={{ fontWeight: 600, letterSpacing: '0.02em' }}>
            PODER JUDICIAL DEL PERÚ
          </span>
          <span style={{ color: '#88909c' }}>|</span>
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
          {/* Logo y Nombre del Sistema */}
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
            {/* Contenedor del logotipo oficial */}
            <div
              style={{
                width: '46px',
                height: '46px',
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
                    maxHeight: '46px',
                    maxWidth: '46px',
                    objectFit: 'contain',
                  }}
                  onError={() => setImgError(true)}
                />
              ) : (
                <div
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
                  <Landmark size={24} />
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
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: '1.25rem',
            }}
            aria-label="Navegación principal"
            className="desktop-nav"
          >
            <Link
              to="/"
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
              <Search size={16} />
              <span>Inicio / Consulta</span>
            </Link>

            <Link
              to="/seguimiento"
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
              <FileText size={16} />
              <span>Seguimiento Causal</span>
            </Link>

            {isJudicial && (
              <Link
                to="/judicial"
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
                <Shield size={16} />
                <span>Área Judicial</span>
              </Link>
            )}

            {isAdmin && (
              <Link
                to="/admin"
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
                <Shield size={16} />
                <span>Administración</span>
              </Link>
            )}

            {/* Separador vertical sutil */}
            <div style={{ width: '1px', height: '24px', backgroundColor: 'var(--pj-border)' }} />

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
                  <LogOut size={14} />
                  <span>Salir</span>
                </button>
              </div>
            ) : (
              <Link
                to="/login"
                className="pj-btn pj-btn-primary pj-btn-sm"
                style={{ display: 'inline-flex', alignItems: 'center', gap: '0.4rem' }}
              >
                <LogIn size={15} />
                <span>Acceso Institucional</span>
              </Link>
            )}
          </nav>

          {/* Botón de Menú Móvil */}
          <button
            type="button"
            className="mobile-menu-btn"
            onClick={() => setMobileMenuOpen(!mobileMenuOpen)}
            aria-label={mobileMenuOpen ? 'Cerrar menú' : 'Abrir menú'}
            style={{
              display: 'none',
              background: 'none',
              border: '1px solid var(--pj-border)',
              borderRadius: 'var(--radius-sm)',
              padding: '0.45rem',
              color: 'var(--pj-slate)',
              cursor: 'pointer',
            }}
          >
            {mobileMenuOpen ? <X size={22} /> : <Menu size={22} />}
          </button>
        </div>

        {/* Desplegable Menú Móvil */}
        {mobileMenuOpen && (
          <nav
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
              onClick={() => setMobileMenuOpen(false)}
              style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
            >
              Inicio / Consulta
            </Link>
            <Link
              to="/seguimiento"
              onClick={() => setMobileMenuOpen(false)}
              style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
            >
              Seguimiento Causal
            </Link>
            {isJudicial && (
              <Link
                to="/judicial"
                onClick={() => setMobileMenuOpen(false)}
                style={{ fontSize: '0.9rem', paddingBlock: '0.35rem', color: 'var(--pj-slate)' }}
              >
                Área Judicial
              </Link>
            )}
            {isAdmin && (
              <Link
                to="/admin"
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
        @media (max-width: 820px) {
          .desktop-nav {
            display: none !important;
          }
          .mobile-menu-btn {
            display: block !important;
          }
        }
      `}</style>
    </header>
  )
}
