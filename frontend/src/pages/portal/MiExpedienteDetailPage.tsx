import React, { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { Banknote, ArrowLeft } from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { portalBeneficiarioService } from '../../services/portalBeneficiario.service'
import { ApiError, PageResponse } from '../../types/api.types'
import { MiDepositoResumenResponse, MiExpedienteResponse } from '../../types/portalBeneficiario.types'
import { PortalLayout } from '../../components/portal/PortalLayout'
import { mensajeErrorEstandar } from '../../utils/etiquetasUI'
import { PortalErrorAlert } from '../../components/portal/PortalErrorAlert'
import { Badge, mapEstadoToBadgeVariant } from '../../components/common/Badge'
import { Alert } from '../../components/common/Alert'
import { Skeleton } from '../../components/common/Skeleton'
import {
  formatEstadoLegible,
  formatFechaPortal,
  formatMonedaMonto,
  isDepositoVerificado,
} from '../../utils/portalBeneficiarioFormat'

export const MiExpedienteDetailPage: React.FC = () => {
  const { id } = useParams<{ id: string }>()
  const parsedId = id && /^\d+$/.test(id) ? Number(id) : NaN
  const isValidId = Number.isInteger(parsedId) && parsedId > 0

  const { hasAuthority } = useAuth()
  const canDepositos = hasAuthority('BENEFICIARIO_DEPOSITO_CONSULTAR')

  const [reloadKey, setReloadKey] = useState(0)
  const [loading, setLoading] = useState(() => isValidId)
  const [expediente, setExpediente] = useState<MiExpedienteResponse | null>(null)
  const [errorState, setErrorState] = useState<{ status?: number; message: string } | null>(null)

  const [depositosPage, setDepositosPage] = useState<PageResponse<MiDepositoResumenResponse> | null>(null)
  const [depositosError, setDepositosError] = useState<string | null>(null)

  useEffect(() => {
    if (!isValidId) {
      return
    }
    const controller = new AbortController()
    let active = true

    const loadDetail = async () => {
      try {
        const expDetail = await portalBeneficiarioService.obtenerMiExpediente(parsedId, controller.signal)
        if (!active) return
        setExpediente(expDetail)
        setErrorState(null)

        if (canDepositos) {
          try {
            const deps = await portalBeneficiarioService.listarMisDepositos({
              idExpediente: parsedId,
              page: 0,
              size: 10,
              sort: 'fechaEmision,desc',
              signal: controller.signal,
            })
            if (!active) return
            setDepositosPage(deps)
            setDepositosError(null)
          } catch (depErr) {
            if (!active || (depErr instanceof Error && depErr.name === 'AbortError')) return
            setDepositosPage(null)
            setDepositosError(
              depErr instanceof ApiError
                ? mensajeErrorEstandar(depErr.status)
                : 'No se pudieron cargar los depósitos de este expediente.'
            )
          }
        }
      } catch (err) {
        if (!active || (err instanceof Error && err.name === 'AbortError')) return
        setExpediente(null)
        if (err instanceof ApiError) {
          setErrorState({
            status: err.status,
            message:
              err.status === 404
                ? 'No encontramos este expediente entre los que puede consultar. Puede que su vinculación con el expediente no esté vigente.'
                : mensajeErrorEstandar(err.status),
          })
        } else {
          setErrorState({ message: 'No se pudo consultar el detalle del expediente.' })
        }
      } finally {
        if (active) {
          setLoading(false)
        }
      }
    }

    void loadDetail()
    return () => {
      active = false
      controller.abort()
    }
  }, [parsedId, isValidId, canDepositos, reloadKey])

  const handleRetry = () => {
    setErrorState(null)
    setLoading(true)
    setReloadKey((k) => k + 1)
  }

  const displayTitle = expediente ? `Expediente ${expediente.numeroExpediente}` : 'Detalle de Expediente'

  return (
    <PortalLayout
      title={displayTitle}
      subtitle="Datos del expediente y vigencia de su acceso."
      breadcrumbs={[
        { label: 'Inicio', to: '/portal' },
        { label: 'Mis Expedientes', to: '/portal/expedientes' },
        { label: expediente?.numeroExpediente ?? 'Detalle', to: `/portal/expedientes/${id ?? ''}` },
      ]}
    >
      <div>
        <Link to="/portal/expedientes" className="pj-btn pj-btn-secondary pj-btn-sm">
          <ArrowLeft size={14} aria-hidden="true" />
          <span>Volver a Mis Expedientes</span>
        </Link>
      </div>

      {!isValidId && (
        <PortalErrorAlert
          status={404}
          message="El enlace que utilizó no es válido. Vuelva al listado e inténtelo nuevamente."
          notFoundBackTo="/portal/expedientes"
          notFoundBackLabel="Volver a Mis Expedientes"
        />
      )}

      {loading && (
        <div className="pj-card" aria-busy="true" aria-label="Cargando detalle de expediente">
          <Skeleton height="3rem" />
          <div style={{ marginTop: '1rem' }}><Skeleton height="5rem" /></div>
        </div>
      )}

      {!loading && errorState && (
        <PortalErrorAlert
          status={errorState.status}
          message={errorState.message}
          notFoundBackTo="/portal/expedientes"
          notFoundBackLabel="Volver a Mis Expedientes"
          onRetry={handleRetry}
        />
      )}

      {!loading && expediente && (
        <>
          <section className="pj-card" aria-labelledby="expediente-ficha-heading">
            <div
              style={{
                display: 'flex',
                justifyContent: 'space-between',
                alignItems: 'center',
                flexWrap: 'wrap',
                gap: '0.75rem',
                paddingBottom: '1rem',
                marginBottom: '1rem',
                borderBottom: '1px solid var(--pj-border)',
              }}
            >
              <h2 id="expediente-ficha-heading" style={{ fontSize: '1.2rem', margin: 0 }}>
                Ficha del Expediente
              </h2>
              <div style={{ display: 'flex', gap: '0.5rem', flexWrap: 'wrap' }}>
                <Badge variant={mapEstadoToBadgeVariant(expediente.estado)}>
                  {formatEstadoLegible(expediente.estado)}
                </Badge>
                <Badge variant={expediente.relacionExpediente ? mapEstadoToBadgeVariant(expediente.relacionExpediente) : 'neutral'}>
                  Relación: {expediente.relacionExpediente ? formatEstadoLegible(expediente.relacionExpediente) : 'No registrada'}
                </Badge>
              </div>
            </div>

            <dl className="pj-portal-detail-grid" style={{ margin: 0 }}>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Número Oficial</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{expediente.numeroExpediente}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Año</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{expediente.anio ?? 'No registrado'}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Materia</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{expediente.materia || 'No registrada'}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Órgano / Especialidad</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>
                  {[expediente.tipoOrgano, expediente.especialidad, expediente.numeroJuzgado].filter(Boolean).join(' • ') ||
                    'No registrado'}
                </dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Distrito Judicial</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{expediente.codigoDistritoJudicial || 'No registrado'}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Juez</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{expediente.juez || 'No registrado'}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Secretario Judicial</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{expediente.secretario || 'No registrado'}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Vigencia de su acceso</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>
                  Inicio: {formatFechaPortal(expediente.fechaInicio || expediente.fechaAsociacion)}
                  {expediente.fechaFin ? ` • Fin: ${formatFechaPortal(expediente.fechaFin)}` : ' • Vigente'}
                </dd>
              </div>
            </dl>
          </section>

          {canDepositos && (
            <section className="pj-card" aria-labelledby="expediente-depositos-heading">
              <div
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  alignItems: 'center',
                  flexWrap: 'wrap',
                  gap: '0.75rem',
                  marginBottom: '1rem',
                }}
              >
                <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
                  <Banknote size={18} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
                  <h2 id="expediente-depositos-heading" style={{ fontSize: '1.15rem', margin: 0 }}>
                    Depósitos Judiciales de este Expediente
                  </h2>
                </div>
                <Link
                  to={`/portal/depositos?idExpediente=${expediente.idExpediente}`}
                  className="pj-btn pj-btn-outline pj-btn-sm"
                >
                  Ver listado filtrado
                </Link>
              </div>

              {depositosError ? (
                <Alert variant="warning" title="No se pudieron cargar los depósitos">
                  {depositosError}
                </Alert>
              ) : (depositosPage?.content.length ?? 0) === 0 ? (
                <Alert variant="info">
                  Este expediente no registra depósitos judiciales publicados para su consulta por el momento.
                </Alert>
              ) : (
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
                          <div style={{ fontWeight: 600 }}>Depósito {dep.numeroDeposito}</div>
                          <div style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)' }}>
                            Emisión: {formatFechaPortal(dep.fechaEmision)}
                          </div>
                        </div>
                        <div style={{ display: 'flex', alignItems: 'center', gap: '0.6rem', flexWrap: 'wrap' }}>
                          <strong>{formatMonedaMonto(dep.monto, dep.moneda)}</strong>
                          <Badge variant={mapEstadoToBadgeVariant(dep.estadoDeposito)}>
                            {formatEstadoLegible(dep.estadoDeposito)}
                          </Badge>
                          <Badge variant={verificado ? 'success' : 'warning'}>
                            {verificado ? 'Verificado' : 'Verificación pendiente'}
                          </Badge>
                          <Link to={`/portal/depositos/${dep.idDeposito}`} className="pj-btn pj-btn-primary pj-btn-sm">
                            Ver depósito
                          </Link>
                        </div>
                      </li>
                    )
                  })}
                </ul>
              )}
            </section>
          )}
        </>
      )}
    </PortalLayout>
  )
}
