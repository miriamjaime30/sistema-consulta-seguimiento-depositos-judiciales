import React, { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { ArrowLeft, FolderOpen } from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { portalBeneficiarioService } from '../../services/portalBeneficiario.service'
import { ApiError } from '../../types/api.types'
import {
  MiDepositoDetalleResponse,
  MiHistorialDepositoResponse,
} from '../../types/portalBeneficiario.types'
import { PortalLayout } from '../../components/portal/PortalLayout'
import { PortalErrorAlert } from '../../components/portal/PortalErrorAlert'
import { DepositoVerificacionCard } from '../../components/portal/DepositoVerificacionCard'
import { DepositoHistorialTimeline } from '../../components/portal/DepositoHistorialTimeline'
import { Badge, mapEstadoToBadgeVariant } from '../../components/common/Badge'
import { Skeleton } from '../../components/common/Skeleton'
import {
  formatEstadoLegible,
  formatFechaPortal,
  formatMonedaMonto,
} from '../../utils/portalBeneficiarioFormat'

export interface MiDepositoDetailPageProps {
  initialSection?: 'detalle' | 'historial'
}

export const MiDepositoDetailPage: React.FC<MiDepositoDetailPageProps> = ({
  initialSection = 'detalle',
}) => {
  const { id } = useParams<{ id: string }>()
  const parsedId = id && /^\d+$/.test(id) ? Number(id) : NaN
  const isValidId = Number.isInteger(parsedId) && parsedId > 0

  const { hasAuthority } = useAuth()
  const canExpedientes = hasAuthority('BENEFICIARIO_EXPEDIENTE_CONSULTAR')

  const [reloadKey, setReloadKey] = useState(0)
  const [loading, setLoading] = useState(() => isValidId)
  const [deposito, setDeposito] = useState<MiDepositoDetalleResponse | null>(null)
  const [historial, setHistorial] = useState<MiHistorialDepositoResponse[]>([])
  const [historialError, setHistorialError] = useState<string | null>(null)
  const [errorState, setErrorState] = useState<{ status?: number; message: string } | null>(null)

  useEffect(() => {
    if (!isValidId) {
      return
    }
    const controller = new AbortController()
    let active = true

    const loadDeposito = async () => {
      try {
        const [detalleRes, historialRes] = await Promise.allSettled([
          portalBeneficiarioService.obtenerMiDeposito(parsedId, controller.signal),
          portalBeneficiarioService.obtenerHistorialMiDeposito(parsedId, controller.signal),
        ])
        if (!active) return

        if (detalleRes.status === 'rejected') {
          const err = detalleRes.reason
          if (err instanceof Error && err.name === 'AbortError') return
          setDeposito(null)
          setHistorial([])
          setHistorialError(null)
          if (err instanceof ApiError) {
            setErrorState({
              status: err.status,
              message:
                err.status === 404
                  ? 'El depósito solicitado no existe, no ha sido publicado o no pertenece a un expediente con asociación activa.'
                  : err.message,
            })
          } else {
            setErrorState({ message: 'No fue posible consultar el detalle del depósito.' })
          }
          return
        }

        if (historialRes.status === 'rejected') {
          const histErr = historialRes.reason
          if (histErr instanceof Error && histErr.name === 'AbortError') return
          if (histErr instanceof ApiError && (histErr.status === 401 || histErr.status === 403)) {
            setDeposito(null)
            setHistorial([])
            setHistorialError(null)
            setErrorState({ status: histErr.status, message: histErr.message })
            return
          }
          setDeposito(detalleRes.value)
          setErrorState(null)
          setHistorial([])
          setHistorialError(
            histErr instanceof ApiError
              ? histErr.message
              : 'No se pudo cargar el historial cronológico del depósito.'
          )
          return
        }

        setDeposito(detalleRes.value)
        setHistorial(historialRes.value)
        setHistorialError(null)
        setErrorState(null)
      } finally {
        if (active) {
          setLoading(false)
        }
      }
    }

    void loadDeposito()
    return () => {
      active = false
      controller.abort()
    }
  }, [parsedId, isValidId, reloadKey])

  const handleRetry = () => {
    setErrorState(null)
    setHistorialError(null)
    setLoading(true)
    setReloadKey((k) => k + 1)
  }

  const pageTitle =
    initialSection === 'historial'
      ? `Historial — ${deposito ? `Depósito ${deposito.numeroDeposito}` : 'Depósito'}`
      : deposito
        ? `Depósito ${deposito.numeroDeposito}`
        : 'Detalle de Depósito'

  const breadcrumbs = [
    { label: 'Inicio', to: '/portal' },
    { label: 'Mis Depósitos', to: '/portal/depositos' },
    {
      label: deposito?.numeroDeposito ?? `#${id ?? ''}`,
      to: `/portal/depositos/${id ?? ''}`,
    },
    ...(initialSection === 'historial'
      ? [{ label: 'Historial', to: `/portal/depositos/${id ?? ''}/historial` }]
      : []),
  ]

  return (
    <PortalLayout
      title={pageTitle}
      subtitle="Detalle vigente, estado de verificación documental y línea de tiempo de cambios."
      breadcrumbs={breadcrumbs}
    >
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.65rem' }}>
        <Link to="/portal/depositos" className="pj-btn pj-btn-secondary pj-btn-sm">
          <ArrowLeft size={14} aria-hidden="true" />
          <span>Volver a Mis Depósitos</span>
        </Link>
        {deposito && canExpedientes && (
          <Link
            to={`/portal/expedientes/${deposito.idExpediente}`}
            className="pj-btn pj-btn-outline pj-btn-sm"
          >
            <FolderOpen size={14} aria-hidden="true" />
            <span>Ver expediente {deposito.numeroExpediente}</span>
          </Link>
        )}
      </div>

      {!isValidId && (
        <PortalErrorAlert
          status={404}
          message="El identificador de depósito en la URL no es válido."
          notFoundBackTo="/portal/depositos"
          notFoundBackLabel="Volver a Mis Depósitos"
        />
      )}

      {loading && (
        <div className="pj-card" aria-busy="true" aria-label="Cargando detalle del depósito">
          <Skeleton height="3rem" />
          <div style={{ marginTop: '1rem' }}><Skeleton height="5rem" /></div>
        </div>
      )}

      {!loading && errorState && (
        <PortalErrorAlert
          status={errorState.status}
          message={errorState.message}
          notFoundBackTo="/portal/depositos"
          notFoundBackLabel="Volver a Mis Depósitos"
          onRetry={handleRetry}
        />
      )}

      {!loading && deposito && (
        <>
          <section className="pj-card" aria-labelledby="deposito-detalle-heading">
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
              <div>
                <h2 id="deposito-detalle-heading" style={{ fontSize: '1.2rem', margin: 0 }}>
                  Información del Depósito Judicial
                </h2>
                <div style={{ fontSize: '1.35rem', fontWeight: 700, color: 'var(--pj-crimson-dark)', marginTop: '0.25rem' }}>
                  {formatMonedaMonto(deposito.monto, deposito.moneda)}
                </div>
              </div>

              <Badge variant={mapEstadoToBadgeVariant(deposito.estadoDeposito)}>
                {formatEstadoLegible(deposito.estadoDeposito)}
              </Badge>
            </div>

            <dl className="pj-portal-detail-grid" style={{ margin: 0 }}>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">N° Depósito</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{deposito.numeroDeposito}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Expediente</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{deposito.numeroExpediente}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Órgano Jurisdiccional</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>
                  {deposito.organoJurisdiccional || 'No registrado'}
                </dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Secretario</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{deposito.secretario || 'No registrado'}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Depositante</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{deposito.depositante || 'No registrado'}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Demandante</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{deposito.demandante || 'No registrado'}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Demandado</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{deposito.demandado || 'No registrado'}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Motivo del Depósito</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{deposito.motivoDeposito || 'No registrado'}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Fecha de Emisión</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>{formatFechaPortal(deposito.fechaEmision)}</dd>
              </div>
              <div className="pj-portal-kv">
                <dt className="pj-portal-kv-label">Fecha de Registro</dt>
                <dd className="pj-portal-kv-value" style={{ margin: 0 }}>
                  {formatFechaPortal(deposito.fechaRegistro, true)}
                </dd>
              </div>
            </dl>
          </section>

          <DepositoVerificacionCard deposito={deposito} />

          <DepositoHistorialTimeline
            historial={historial}
            highlighted={initialSection === 'historial'}
            error={historialError}
            onRetry={handleRetry}
          />
        </>
      )}
    </PortalLayout>
  )
}
