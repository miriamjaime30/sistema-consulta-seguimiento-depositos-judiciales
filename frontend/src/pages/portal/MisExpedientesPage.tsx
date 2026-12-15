import React, { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { FolderOpen, Banknote } from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { portalBeneficiarioService } from '../../services/portalBeneficiario.service'
import { ApiError, PageResponse } from '../../types/api.types'
import { MiExpedienteResponse } from '../../types/portalBeneficiario.types'
import { PortalLayout } from '../../components/portal/PortalLayout'
import { mensajeErrorEstandar } from '../../utils/etiquetasUI'
import { PortalErrorAlert } from '../../components/portal/PortalErrorAlert'
import { PortalPagination } from '../../components/portal/PortalPagination'
import { Badge, mapEstadoToBadgeVariant } from '../../components/common/Badge'
import { Alert } from '../../components/common/Alert'
import { Skeleton } from '../../components/common/Skeleton'
import { formatEstadoLegible, formatFechaPortal } from '../../utils/portalBeneficiarioFormat'

export const MisExpedientesPage: React.FC = () => {
  const { hasAuthority } = useAuth()
  const canDepositos = hasAuthority('BENEFICIARIO_DEPOSITO_CONSULTAR')

  const [page, setPage] = useState(0)
  const [size, setSize] = useState(20)
  const [sort, setSort] = useState('fechaAsociacion,desc')
  const [reloadKey, setReloadKey] = useState(0)

  const [loading, setLoading] = useState(true)
  const [data, setData] = useState<PageResponse<MiExpedienteResponse> | null>(null)
  const [isStaleData, setIsStaleData] = useState(false)
  const [errorState, setErrorState] = useState<{ status?: number; message: string } | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    let active = true

    const fetchExpedientes = async () => {
      try {
        const res = await portalBeneficiarioService.listarMisExpedientes({
          page,
          size,
          sort,
          signal: controller.signal,
        })
        if (!active) return
        setData(res)
        setIsStaleData(false)
        setErrorState(null)
      } catch (err) {
        if (!active || (err instanceof Error && err.name === 'AbortError')) return
        if (err instanceof ApiError) {
          if (err.status === 401 || err.status === 403) {
            setData(null)
            setIsStaleData(false)
          } else {
            setIsStaleData(true)
          }
          setErrorState({ status: err.status, message: mensajeErrorEstandar(err.status) })
        } else {
          setIsStaleData(true)
          setErrorState({ message: 'No fue posible consultar sus expedientes.' })
        }
      } finally {
        if (active) {
          setLoading(false)
        }
      }
    }

    void fetchExpedientes()
    return () => {
      active = false
      controller.abort()
    }
  }, [page, size, sort, reloadKey])

  const handleSortChange = (nextSort: string) => {
    setErrorState(null)
    setLoading(true)
    setPage(0)
    setSort(nextSort)
  }

  const handlePageChange = (nextPage: number) => {
    setErrorState(null)
    setLoading(true)
    setPage(nextPage)
  }

  const handleSizeChange = (nextSize: number) => {
    setErrorState(null)
    setLoading(true)
    setPage(0)
    setSize(nextSize)
  }

  const handleRetry = () => {
    setErrorState(null)
    setLoading(true)
    setReloadKey((k) => k + 1)
  }

  const items = data?.content ?? []

  return (
    <PortalLayout
      title="Mis Expedientes"
      subtitle="Expedientes judiciales en los que usted es beneficiario."
      breadcrumbs={[
        { label: 'Inicio', to: '/portal' },
        { label: 'Mis Expedientes', to: '/portal/expedientes' },
      ]}
    >
      <div
        className="pj-card"
        style={{
          display: 'flex',
          flexWrap: 'wrap',
          justifyContent: 'space-between',
          alignItems: 'center',
          gap: '1rem',
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', color: 'var(--pj-slate)' }}>
          <FolderOpen size={18} aria-hidden="true" />
          <span style={{ fontSize: '0.9rem', fontWeight: 600 }}>
            Ordenar expedientes
          </span>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: '0.6rem', flexWrap: 'wrap' }}>
          <label htmlFor="expedientes-sort" style={{ fontSize: '0.85rem', fontWeight: 600, color: 'var(--pj-slate)' }}>
            Ordenar por:
          </label>
          <select
            id="expedientes-sort"
            className="pj-input"
            value={sort}
            disabled={loading}
            onChange={(e) => handleSortChange(e.target.value)}
            style={{ minHeight: '44px', padding: '0.4rem 0.75rem', width: 'auto' }}
          >
            <option value="fechaAsociacion,desc">Vinculación más reciente</option>
            <option value="fechaAsociacion,asc">Vinculación más antigua</option>
            <option value="numeroExpediente,asc">Número de expediente (A-Z)</option>
            <option value="anio,desc">Año (más reciente)</option>
            <option value="estado,asc">Estado</option>
          </select>
        </div>
      </div>

      {errorState && (
        <PortalErrorAlert
          status={errorState.status}
          message={errorState.message}
          hasStaleData={isStaleData && items.length > 0}
          onRetry={handleRetry}
        />
      )}

      {loading ? (
        <div className="pj-card" aria-busy="true" aria-label="Cargando expedientes">
          <Skeleton height="2.75rem" />
          <div style={{ marginTop: '0.75rem' }}><Skeleton height="2.75rem" /></div>
          <div style={{ marginTop: '0.75rem' }}><Skeleton height="2.75rem" /></div>
        </div>
      ) : items.length === 0 && !errorState ? (
        <Alert variant="info" title="Sin expedientes vinculados">
          Por el momento no tiene expedientes judiciales con una vinculación vigente.
        </Alert>
      ) : items.length > 0 ? (
        <div data-stale={isStaleData ? 'true' : undefined}>
          {isStaleData && (
            <div style={{ marginBottom: '0.6rem', display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
              <Badge variant="warning">Datos previos — No corresponden a la consulta actual</Badge>
            </div>
          )}
          <div
            tabIndex={0}
            role="region"
            aria-labelledby="tabla-expedientes-caption"
            className="pj-portal-table-wrapper"
            style={isStaleData ? { opacity: 0.78, borderColor: 'var(--pj-warning)' } : undefined}
          >
            <table className="pj-portal-table pj-portal-table--expedientes">
              <caption id="tabla-expedientes-caption">
                {isStaleData
                  ? `Mostrando la última información disponible (${data?.totalElements ?? items.length}). No se pudo actualizar; inténtelo nuevamente.`
                  : `Sus expedientes (${data?.totalElements ?? items.length})`}
              </caption>
              <thead>
                <tr>
                  <th scope="col">Expediente</th>
                  <th scope="col">Materia y Órgano</th>
                  <th scope="col">Estado</th>
                  <th scope="col">Vinculación</th>
                  <th scope="col">Acciones</th>
                </tr>
              </thead>
              <tbody>
                {items.map((exp) => (
                  <tr key={exp.idExpediente}>
                    <th scope="row">
                      <div style={{ fontWeight: 700, color: 'var(--pj-slate-dark)' }}>
                        {exp.numeroExpediente}
                      </div>
                      {exp.anio && (
                        <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', fontWeight: 400 }}>
                          Año {exp.anio}
                        </div>
                      )}
                    </th>
                    <td data-label="Materia y Órgano">
                      <div>
                        <div style={{ fontWeight: 600 }}>{exp.materia || 'Materia no registrada'}</div>
                        <div style={{ fontSize: '0.82rem', color: 'var(--pj-slate-muted)' }}>
                          {[exp.tipoOrgano, exp.especialidad, exp.numeroJuzgado].filter(Boolean).join(' • ') ||
                            'Órgano no registrado'}
                        </div>
                      </div>
                    </td>
                    <td data-label="Estado">
                      <Badge variant={mapEstadoToBadgeVariant(exp.estado)}>
                        {formatEstadoLegible(exp.estado)}
                      </Badge>
                    </td>
                    <td data-label="Vinculación">
                      <div>
                        <div>{exp.relacionExpediente ? formatEstadoLegible(exp.relacionExpediente) : 'Relación no registrada'}</div>
                        <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
                          Desde {formatFechaPortal(exp.fechaInicio || exp.fechaAsociacion)}
                        </div>
                      </div>
                    </td>
                    <td data-label="Acciones">
                      <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.45rem', justifyContent: 'flex-end' }}>
                        <Link
                          to={`/portal/expedientes/${exp.idExpediente}`}
                          className="pj-btn pj-btn-primary pj-btn-sm"
                        >
                          Ver expediente
                        </Link>
                        {canDepositos && (
                          <Link
                            to={`/portal/depositos?idExpediente=${exp.idExpediente}`}
                            className="pj-btn pj-btn-outline pj-btn-sm"
                          >
                            <Banknote size={14} aria-hidden="true" />
                            <span>Depósitos</span>
                          </Link>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {data && (
            <PortalPagination
              page={data.page}
              size={data.size}
              totalElements={data.totalElements}
              totalPages={data.totalPages}
              first={data.first}
              last={data.last}
              loading={loading}
              onPageChange={handlePageChange}
              onSizeChange={handleSizeChange}
              sizeSelectId="expedientes-page-size"
            />
          )}
        </div>
      ) : null}
    </PortalLayout>
  )
}
