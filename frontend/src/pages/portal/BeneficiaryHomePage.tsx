import React, { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { FolderOpen, Banknote, ShieldCheck, ArrowRight, UserCog } from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { portalBeneficiarioService } from '../../services/portalBeneficiario.service'
import { PageResponse, ApiError } from '../../types/api.types'
import { MiDepositoResumenResponse, MiExpedienteResponse } from '../../types/portalBeneficiario.types'
import { PortalLayout } from '../../components/portal/PortalLayout'
import { mensajeErrorEstandar } from '../../utils/etiquetasUI'
import { PortalErrorAlert } from '../../components/portal/PortalErrorAlert'
import { Badge, mapEstadoToBadgeVariant } from '../../components/common/Badge'
import { Skeleton } from '../../components/common/Skeleton'
import {
  formatEstadoLegible,
  formatFechaPortal,
  formatMonedaMonto,
  isDepositoVerificado,
} from '../../utils/portalBeneficiarioFormat'

/** Cantidad de depósitos recientes que se cargan en el resumen del inicio. */
const RESUMEN_DEPOSITOS_SIZE = 5

export const BeneficiaryHomePage: React.FC = () => {
  const { user, hasAuthority } = useAuth()
  const canExpedientes = hasAuthority('BENEFICIARIO_EXPEDIENTE_CONSULTAR')
  const canDepositos = hasAuthority('BENEFICIARIO_DEPOSITO_CONSULTAR')

  const [reloadKey, setReloadKey] = useState(0)
  const [loading, setLoading] = useState(() => canExpedientes || canDepositos)
  const [errorState, setErrorState] = useState<{ status?: number; message: string } | null>(null)
  const [expedientesPage, setExpedientesPage] = useState<PageResponse<MiExpedienteResponse> | null>(null)
  const [depositosPage, setDepositosPage] = useState<PageResponse<MiDepositoResumenResponse> | null>(null)

  useEffect(() => {
    if (!canExpedientes && !canDepositos) {
      return
    }
    const controller = new AbortController()
    let active = true

    const loadSummary = async () => {
      try {
        const [expRes, depRes] = await Promise.all([
          canExpedientes
            ? portalBeneficiarioService.listarMisExpedientes({
                page: 0,
                size: 5,
                sort: 'fechaAsociacion,desc',
                signal: controller.signal,
              })
            : Promise.resolve(null),
          canDepositos
            ? portalBeneficiarioService.listarMisDepositos({
                page: 0,
                size: RESUMEN_DEPOSITOS_SIZE,
                sort: 'fechaEmision,desc',
                signal: controller.signal,
              })
            : Promise.resolve(null),
        ])

        if (!active) return
        setExpedientesPage(expRes)
        setDepositosPage(depRes)
        setErrorState(null)
      } catch (err) {
        if (!active || (err instanceof Error && err.name === 'AbortError')) return
        if (err instanceof ApiError) {
          if (err.status === 401 || err.status === 403) {
            setExpedientesPage(null)
            setDepositosPage(null)
          }
          setErrorState({ status: err.status, message: mensajeErrorEstandar(err.status) })
        } else {
          setErrorState({ message: 'No fue posible cargar el resumen del portal.' })
        }
      } finally {
        if (active) {
          setLoading(false)
        }
      }
    }

    void loadSummary()
    return () => {
      active = false
      controller.abort()
    }
  }, [canExpedientes, canDepositos, reloadKey])

  const handleRetry = () => {
    setErrorState(null)
    setLoading(true)
    setReloadKey((k) => k + 1)
  }

  // El contador se calcula solo sobre los depósitos cargados en el resumen (los RESUMEN_DEPOSITOS_SIZE más
  // recientes por fecha de emisión), no sobre el total: la etiqueta indica siempre qué conjunto se cuenta.
  const depositosRecientes = depositosPage?.content ?? []
  const verifiedCount = depositosRecientes.filter((d) => isDepositoVerificado(d)).length
  const totalDepositos = depositosPage?.totalElements ?? 0
  const alcanceVerificados =
    depositosRecientes.length === 0
      ? 'Aún no tiene depósitos publicados para consultar.'
      : totalDepositos > depositosRecientes.length
        ? `Calculado sobre sus ${depositosRecientes.length} depósitos más recientes, no sobre el total de ${totalDepositos}.`
        : `Calculado sobre todos sus depósitos publicados (${depositosRecientes.length}).`

  return (
    <PortalLayout
      title={`Bienvenido, ${user?.username ?? 'Beneficiario'}`}
      subtitle="Consulta personal de sus expedientes y depósitos judiciales."
      breadcrumbs={[{ label: 'Inicio', to: '/portal' }]}
    >
      <div className="pj-card" style={{ backgroundColor: 'var(--pj-sand-light)' }}>
        <p style={{ margin: 0, fontSize: '0.9rem', lineHeight: 1.55, color: 'var(--pj-slate)' }}>
          Solo se muestran los expedientes en los que el juzgado lo registró como beneficiario y cuya{' '}
          <strong>vinculación está vigente</strong>.
        </p>
      </div>

      {errorState && (
        <PortalErrorAlert
          status={errorState.status}
          message={errorState.message}
          onRetry={handleRetry}
        />
      )}

      {loading ? (
        <div className="pj-portal-kpi-grid" aria-busy="true" aria-label="Cargando resumen del portal">
          <div className="pj-card"><Skeleton height="4.5rem" /></div>
          <div className="pj-card"><Skeleton height="4.5rem" /></div>
          <div className="pj-card"><Skeleton height="4.5rem" /></div>
        </div>
      ) : (
        <div className="pj-portal-kpi-grid">
          <div className="pj-card" style={{ display: 'flex', flexDirection: 'column', gap: '0.5rem' }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', color: 'var(--pj-crimson)' }}>
              <FolderOpen size={18} aria-hidden="true" />
              <span style={{ fontSize: '0.85rem', fontWeight: 600 }}>Expedientes Vinculados</span>
            </div>
            <div style={{ fontSize: '1.75rem', fontWeight: 700, color: 'var(--pj-slate-dark)' }}>
              {canExpedientes ? expedientesPage?.totalElements ?? 0 : 'No disponible'}
            </div>
            {canExpedientes && (
              <Link
                to="/portal/expedientes"
                style={{ fontSize: '0.85rem', fontWeight: 600, display: 'inline-flex', alignItems: 'center', gap: '0.3rem' }}
              >
                <span>Ver mis expedientes</span>
                <ArrowRight size={14} aria-hidden="true" />
              </Link>
            )}
          </div>

          <div className="pj-card" style={{ display: 'flex', flexDirection: 'column', gap: '0.5rem' }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', color: 'var(--pj-crimson)' }}>
              <Banknote size={18} aria-hidden="true" />
              <span style={{ fontSize: '0.85rem', fontWeight: 600 }}>Depósitos Publicados</span>
            </div>
            <div style={{ fontSize: '1.75rem', fontWeight: 700, color: 'var(--pj-slate-dark)' }}>
              {canDepositos ? depositosPage?.totalElements ?? 0 : 'No disponible'}
            </div>
            {canDepositos && (
              <Link
                to="/portal/depositos"
                style={{ fontSize: '0.85rem', fontWeight: 600, display: 'inline-flex', alignItems: 'center', gap: '0.3rem' }}
              >
                <span>Ver mis depósitos</span>
                <ArrowRight size={14} aria-hidden="true" />
              </Link>
            )}
          </div>

          <div className="pj-card" style={{ display: 'flex', flexDirection: 'column', gap: '0.5rem' }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', color: 'var(--pj-crimson)' }}>
              <ShieldCheck size={18} aria-hidden="true" />
              <span id="kpi-verificados-titulo" style={{ fontSize: '0.85rem', fontWeight: 600 }}>
                Verificados entre sus depósitos más recientes
              </span>
            </div>
            <div
              aria-describedby={canDepositos ? 'kpi-verificados-alcance' : undefined}
              style={{ fontSize: '1.75rem', fontWeight: 700, color: 'var(--pj-slate-dark)' }}
            >
              {!canDepositos
                ? 'No disponible'
                : depositosRecientes.length === 0
                  ? 'Sin depósitos'
                  : `${verifiedCount} de ${depositosRecientes.length}`}
            </div>
            {canDepositos && (
              <p id="kpi-verificados-alcance" style={{ margin: 0, fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
                {alcanceVerificados}
              </p>
            )}
            <Link
              to="/portal/perfil"
              style={{ fontSize: '0.85rem', fontWeight: 600, display: 'inline-flex', alignItems: 'center', gap: '0.3rem' }}
            >
              <UserCog size={14} aria-hidden="true" />
              <span>Mi perfil y seguridad</span>
            </Link>
          </div>
        </div>
      )}

      {!loading && canDepositos && (depositosPage?.content.length ?? 0) > 0 && (
        <section aria-labelledby="resumen-depositos-heading" className="pj-card">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '0.5rem', marginBottom: '1rem' }}>
            <h2 id="resumen-depositos-heading" style={{ fontSize: '1.15rem', margin: 0 }}>
              Depósitos Recientes
            </h2>
            <Link to="/portal/depositos" className="pj-btn pj-btn-outline pj-btn-sm">
              Ver todos
            </Link>
          </div>
          <ul style={{ listStyle: 'none', margin: 0, padding: 0, display: 'flex', flexDirection: 'column', gap: '0.75rem' }}>
            {depositosPage!.content.map((dep) => {
              const verificado = isDepositoVerificado(dep)
              return (
                <li
                  key={dep.idDeposito}
                  style={{
                    display: 'flex',
                    justifyContent: 'space-between',
                    alignItems: 'center',
                    flexWrap: 'wrap',
                    gap: '0.75rem',
                    padding: '0.75rem',
                    border: '1px solid var(--pj-border)',
                    borderRadius: 'var(--radius-sm)',
                  }}
                >
                  <div>
                    <div style={{ fontWeight: 600, color: 'var(--pj-slate-dark)' }}>
                      Depósito {dep.numeroDeposito}
                    </div>
                    <div style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)' }}>
                      Expediente: {dep.numeroExpediente} • Emisión: {formatFechaPortal(dep.fechaEmision)}
                    </div>
                  </div>
                  <div style={{ display: 'flex', alignItems: 'center', gap: '0.65rem', flexWrap: 'wrap' }}>
                    <strong>{formatMonedaMonto(dep.monto, dep.moneda)}</strong>
                    <Badge variant={mapEstadoToBadgeVariant(dep.estadoDeposito)}>
                      {formatEstadoLegible(dep.estadoDeposito)}
                    </Badge>
                    <Badge variant={verificado ? 'success' : 'warning'}>
                      {verificado ? 'Verificado' : 'Verificación pendiente'}
                    </Badge>
                    <Link to={`/portal/depositos/${dep.idDeposito}`} className="pj-btn pj-btn-secondary pj-btn-sm">
                      Ver detalle
                    </Link>
                  </div>
                </li>
              )
            })}
          </ul>
        </section>
      )}
    </PortalLayout>
  )
}
