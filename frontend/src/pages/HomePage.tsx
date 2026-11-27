import React from 'react'
import { Link } from 'react-router-dom'
import { Landmark, ShieldCheck, Lock, FileCheck2, ArrowRight, LogIn } from 'lucide-react'
import { useAuth } from '../context/AuthContext'
import { Alert } from '../components/common/Alert'

export const HomePage: React.FC = () => {
  const { isAuthenticated, hasRole, hasAuthority, hasAnyAuthority } = useAuth()

  const canConsultReports = isAuthenticated && hasAuthority('REPORTE_CONSULTAR')
  const isJudicialStaff =
    isAuthenticated &&
    (hasRole('PERSONAL_JUDICIAL') || hasRole('PERSONAL_VALIDADOR')) &&
    hasAnyAuthority([
      'EXPEDIENTE_CONSULTAR',
      'DEPOSITO_REGISTRAR',
      'DEPOSITO_VALIDAR',
      'ASOCIACION_CONSULTAR',
      'ASOCIACION_REVOCAR_SOLICITAR',
      'ASOCIACION_REVOCAR_VALIDAR',
    ])
  const isAdmin = isAuthenticated && hasRole('ADMINISTRADOR')
  const isBeneficiary = isAuthenticated && hasRole('BENEFICIARIO')

  return (
    <div>
      {/* Sección Hero Editorial Institucional */}
      <section
        style={{
          borderBottom: '1px solid var(--pj-border)',
          paddingBottom: '2.5rem',
          marginBottom: '2.5rem',
        }}
      >
        <div style={{ maxWidth: '860px' }}>
          <div
            style={{
              display: 'inline-flex',
              alignItems: 'center',
              gap: '0.4rem',
              backgroundColor: 'var(--pj-sand)',
              padding: '0.25rem 0.65rem',
              borderRadius: 'var(--radius-xs)',
              fontSize: '0.8rem',
              fontWeight: 600,
              color: 'var(--pj-slate)',
              marginBottom: '1rem',
            }}
          >
            <Landmark size={14} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
            <span>Corte Superior de Justicia de Ayacucho • Seguridad y Trazabilidad Jurisdiccional</span>
          </div>

          <h1 style={{ fontSize: '2.35rem', marginBottom: '1rem', color: 'var(--pj-slate-dark)' }}>
            Sistema de Consulta y Seguimiento de Depósitos Judiciales
          </h1>

          <p style={{ fontSize: '1.08rem', lineHeight: 1.6, color: 'var(--pj-slate-light)', marginBottom: '1.75rem' }}>
            Plataforma arquitectónica orientada al registro controlado, validación de cuatro ojos y seguimiento cronológico inmutable de expedientes y consignaciones judiciales en el Distrito Judicial de Ayacucho.
          </p>

          {/* Aviso transparente sobre consulta ciudadana autenticada y protección de datos judiciales */}
          <Alert variant="info" title="Portal del Beneficiario con Acceso Autenticado y Vinculado">
            <p style={{ lineHeight: 1.55 }}>
              Por estrictas reglas de confidencialidad y protección de datos judiciales,{' '}
              <strong>no se permiten búsquedas públicas ni anónimas mediante el solo número de expediente o DNI</strong>.
              El portal del beneficiario opera exclusivamente previa autenticación individual y vinculación activa{' '}
              <code>beneficiario_expediente</code> registrada en despacho judicial.
            </p>
            <div style={{ marginTop: '1rem', display: 'flex', flexWrap: 'wrap', gap: '0.75rem' }}>
              {!isAuthenticated && (
                <>
                  <Link to="/login" className="pj-btn pj-btn-primary pj-btn-sm">
                    <LogIn size={15} aria-hidden="true" />
                    <span>Iniciar Sesión (Beneficiario o Personal)</span>
                  </Link>
                  <Link to="/recuperar-contrasena" className="pj-btn pj-btn-outline pj-btn-sm">
                    <span>¿Olvidaste tu contraseña?</span>
                  </Link>
                </>
              )}
              {isBeneficiary && (
                <Link to="/portal" className="pj-btn pj-btn-primary pj-btn-sm">
                  <span>Ir a Mi Portal del Beneficiario</span>
                  <ArrowRight size={15} aria-hidden="true" />
                </Link>
              )}
              {canConsultReports && (
                <Link to="/seguimiento" className="pj-btn pj-btn-primary pj-btn-sm">
                  <span>Ir a Trazabilidad de Reportes</span>
                  <ArrowRight size={15} aria-hidden="true" />
                </Link>
              )}
              {isJudicialStaff && (
                <Link to="/judicial" className="pj-btn pj-btn-outline pj-btn-sm">
                  <span>Ir al Área Judicial</span>
                  <ArrowRight size={15} aria-hidden="true" />
                </Link>
              )}
              {isAdmin && (
                <Link to="/admin" className="pj-btn pj-btn-outline pj-btn-sm">
                  <span>Ir a Administración y Métricas</span>
                  <ArrowRight size={15} aria-hidden="true" />
                </Link>
              )}
            </div>
          </Alert>
        </div>
      </section>

      {/* Guía en 3 Pasos del Modelo Autorizado de Consulta */}
      <section style={{ marginBottom: '2.5rem' }}>
        <h2 style={{ fontSize: '1.35rem', marginBottom: '1.5rem', color: 'var(--pj-slate-dark)' }}>
          ¿Cómo opera el acceso autorizado y la custodia de información?
        </h2>

        <div
          style={{
            display: 'grid',
            gridTemplateColumns: 'repeat(auto-fit, minmax(280px, 1fr))',
            gap: '1.5rem',
          }}
        >
          <div className="pj-card" style={{ height: '100%', display: 'flex', flexDirection: 'column' }}>
            <div
              style={{
                width: '40px',
                height: '40px',
                borderRadius: 'var(--radius-sm)',
                backgroundColor: 'var(--pj-sand)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                color: 'var(--pj-crimson)',
                marginBottom: '1rem',
              }}
            >
              <ShieldCheck size={20} aria-hidden="true" />
            </div>
            <h3 style={{ fontSize: '1.1rem', marginBottom: '0.5rem' }}>1. Vinculación Formal en Despacho</h3>
            <p style={{ fontSize: '0.875rem', lineHeight: 1.5, color: 'var(--pj-slate-light)', flex: 1 }}>
              El personal judicial empadrona al beneficiario y registra la asociación temporal autorizada respecto a sus expedientes judiciales mediante control estricto de vigencia.
            </p>
          </div>

          <div className="pj-card" style={{ height: '100%', display: 'flex', flexDirection: 'column' }}>
            <div
              style={{
                width: '40px',
                height: '40px',
                borderRadius: 'var(--radius-sm)',
                backgroundColor: 'var(--pj-sand)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                color: 'var(--pj-crimson)',
                marginBottom: '1rem',
              }}
            >
              <Lock size={20} aria-hidden="true" />
            </div>
            <h3 style={{ fontSize: '1.1rem', marginBottom: '0.5rem' }}>2. Autenticación y Autorización Perimetral</h3>
            <p style={{ fontSize: '0.875rem', lineHeight: 1.5, color: 'var(--pj-slate-light)', flex: 1 }}>
              Toda consulta hacia los microservicios pasa por el API Gateway con verificación criptográfica JWT RS256 y comprobación de privilegios por endpoint.
            </p>
          </div>

          <div className="pj-card" style={{ height: '100%', display: 'flex', flexDirection: 'column' }}>
            <div
              style={{
                width: '40px',
                height: '40px',
                borderRadius: 'var(--radius-sm)',
                backgroundColor: 'var(--pj-sand)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                color: 'var(--pj-crimson)',
                marginBottom: '1rem',
              }}
            >
              <FileCheck2 size={20} aria-hidden="true" />
            </div>
            <h3 style={{ fontSize: '1.1rem', marginBottom: '0.5rem' }}>3. Trazabilidad Causal Inmutable</h3>
            <p style={{ fontSize: '0.875rem', lineHeight: 1.5, color: 'var(--pj-slate-light)', flex: 1 }}>
              Cada modificación aprobada mediante principio de cuatro ojos genera versiones inmutables y eventos auditables hacia el módulo de reportes.
            </p>
          </div>
        </div>
      </section>
    </div>
  )
}
