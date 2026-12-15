import React, { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { Banknote, History } from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { portalBeneficiarioService } from '../../services/portalBeneficiario.service'
import { ApiError, PageResponse } from '../../types/api.types'
import { MiDepositoResumenResponse, MiExpedienteResponse } from '../../types/portalBeneficiario.types'
import { PortalLayout } from '../../components/portal/PortalLayout'
import { mensajeErrorEstandar } from '../../utils/etiquetasUI'
import { PortalErrorAlert } from '../../components/portal/PortalErrorAlert'
import { PortalPagination } from '../../components/portal/PortalPagination'
import { Badge, mapEstadoToBadgeVariant } from '../../components/common/Badge'
import { Alert } from '../../components/common/Alert'
import { Button } from '../../components/common/Button'
import { Skeleton } from '../../components/common/Skeleton'
import {
  ESTADOS_DEPOSITO_FILTRO,
  formatEstadoLegible,
  formatFechaPortal,
  formatMonedaMonto,
  isDepositoVerificado,
} from '../../utils/portalBeneficiarioFormat'

export const MisDepositosPage: React.FC = () => {
  const [searchParams, setSearchParams] = useSearchParams()
  const { hasAuthority } = useAuth()
  const canExpedientes = hasAuthority('BENEFICIARIO_EXPEDIENTE_CONSULTAR')

  const rawExpParam = searchParams.get('idExpediente')
  const idExpediente =
    rawExpParam && /^\d+$/.test(rawExpParam) && Number(rawExpParam) > 0
      ? Number(rawExpParam)
      : undefined

  const [prevUrlExp, setPrevUrlExp] = useState<number | undefined>(idExpediente)
  const [estado, setEstado] = useState('')
  const [page, setPage] = useState(0)
  const [size, setSize] = useState(20)
  const [sort, setSort] = useState('creadoEn,desc')
  const [reloadKey, setReloadKey] = useState(0)

  const [loading, setLoading] = useState(true)
  const [data, setData] = useState<PageResponse<MiDepositoResumenResponse> | null>(null)
  const [isStaleData, setIsStaleData] = useState(false)
  const [errorState, setErrorState] = useState<{ status?: number; message: string } | null>(null)
  const [expedientesFiltro, setExpedientesFiltro] = useState<MiExpedienteResponse[]>([])

  // Sincronizar cambios externos de URL (?idExpediente=...) en navegación SPA antes de efectos
  if (prevUrlExp !== idExpediente) {
    setPrevUrlExp(idExpediente)
    setPage(0)
    setErrorState(null)
    setLoading(true)
  }

  useEffect(() => {
    if (!canExpedientes) return
    const controller = new AbortController()
    let active = true

    const loadExpedientesOptions = async () => {
      try {
        const res = await portalBeneficiarioService.listarMisExpedientes({
          page: 0,
          size: 50,
          sort: 'numeroExpediente,asc',
          signal: controller.signal,
        })
        if (active) {
          setExpedientesFiltro(res.content)
        }
      } catch {
        // El filtro por expediente es opcional; si falla no bloquea la consulta de depósitos.
      }
    }

    void loadExpedientesOptions()
    return () => {
      active = false
      controller.abort()
    }
  }, [canExpedientes])

  useEffect(() => {
    const controller = new AbortController()
    let active = true

    const fetchDepositos = async () => {
      try {
        const res = await portalBeneficiarioService.listarMisDepositos({
          idExpediente,
          estado: estado || undefined,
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
          setErrorState({ message: 'No fue posible consultar sus depósitos judiciales.' })
        }
      } finally {
        if (active) {
          setLoading(false)
        }
      }
    }

    void fetchDepositos()
    return () => {
      active = false
      controller.abort()
    }
  }, [idExpediente, estado, page, size, sort, reloadKey])

  const updateExpedienteFilter = (nextId?: number) => {
    setErrorState(null)
    setLoading(true)
    setPage(0)
    setPrevUrlExp(nextId)
    const nextParams = new URLSearchParams(searchParams)
    if (nextId) {
      nextParams.set('idExpediente', String(nextId))
    } else {
      nextParams.delete('idExpediente')
    }
    setSearchParams(nextParams)
  }

  const handleEstadoChange = (nextEstado: string) => {
    setErrorState(null)
    setLoading(true)
    setPage(0)
    setEstado(nextEstado)
  }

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

  const handleClearFilters = () => {
    setErrorState(null)
    setLoading(true)
    setPage(0)
    setEstado('')
    setSort('creadoEn,desc')
    setPrevUrlExp(undefined)
    if (searchParams.has('idExpediente')) {
      const nextParams = new URLSearchParams(searchParams)
      nextParams.delete('idExpediente')
      setSearchParams(nextParams)
    }
  }

  const handleRetry = () => {
    setErrorState(null)
    setLoading(true)
    setReloadKey((k) => k + 1)
  }

  const items = data?.content ?? []

  return (
    <PortalLayout
      title="Mis Depósitos Judiciales"
      subtitle="Depósitos judiciales de los expedientes en los que usted es beneficiario."
      breadcrumbs={[
        { label: 'Inicio', to: '/portal' },
        { label: 'Mis Depósitos', to: '/portal/depositos' },
      ]}
    >
      <section role="search" aria-label="Filtros de depósitos judiciales" className="pj-card">
        <div
          style={{
            display: 'grid',
            gridTemplateColumns: 'repeat(auto-fit, minmax(210px, 1fr))',
            gap: '1rem',
            alignItems: 'end',
          }}
        >
          <div>
            <label htmlFor="depositos-estado-filter" style={{ display: 'block', fontSize: '0.85rem', fontWeight: 600, marginBottom: '0.35rem' }}>
              Estado del depósito
            </label>
            <select
              id="depositos-estado-filter"
              className="pj-input"
              value={estado}
              disabled={loading}
              onChange={(e) => handleEstadoChange(e.target.value)}
              style={{ minHeight: '44px' }}
            >
              {ESTADOS_DEPOSITO_FILTRO.map((opt) => (
                <option key={opt.value || 'ALL'} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </select>
          </div>

          {canExpedientes && (
            <div>
              <label htmlFor="depositos-expediente-filter" style={{ display: 'block', fontSize: '0.85rem', fontWeight: 600, marginBottom: '0.35rem' }}>
                Expediente
              </label>
              <select
                id="depositos-expediente-filter"
                className="pj-input"
                value={idExpediente ? String(idExpediente) : ''}
                disabled={loading}
                onChange={(e) => updateExpedienteFilter(e.target.value ? Number(e.target.value) : undefined)}
                style={{ minHeight: '44px' }}
              >
                <option value="">Todos los expedientes</option>
                {expedientesFiltro.map((exp) => (
                  <option key={exp.idExpediente} value={String(exp.idExpediente)}>
                    {exp.numeroExpediente}
                  </option>
                ))}
                {idExpediente &&
                  !expedientesFiltro.some((e) => e.idExpediente === idExpediente) && (
                    <option value={String(idExpediente)}>Expediente seleccionado</option>
                  )}
              </select>
            </div>
          )}

          <div>
            <label htmlFor="depositos-sort" style={{ display: 'block', fontSize: '0.85rem', fontWeight: 600, marginBottom: '0.35rem' }}>
              Ordenar por
            </label>
            <select
              id="depositos-sort"
              className="pj-input"
              value={sort}
              disabled={loading}
              onChange={(e) => handleSortChange(e.target.value)}
              style={{ minHeight: '44px' }}
            >
              <option value="creadoEn,desc">Registro más reciente</option>
              <option value="fechaEmision,desc">Emisión más reciente</option>
              <option value="monto,desc">Monto (mayor a menor)</option>
              <option value="numeroDeposito,asc">Número de depósito (A-Z)</option>
              <option value="estadoDeposito,asc">Estado</option>
            </select>
          </div>

          {(idExpediente || estado) && (
            <div>
              <Button
                type="button"
                variant="secondary"
                size="sm"
                onClick={handleClearFilters}
                style={{ minHeight: '44px', width: '100%' }}
              >
                Limpiar filtros
              </Button>
            </div>
          )}
        </div>
      </section>

      {errorState && (
        <PortalErrorAlert
          status={errorState.status}
          message={errorState.message}
          hasStaleData={isStaleData && items.length > 0}
          onRetry={handleRetry}
        />
      )}

      {loading ? (
        <div className="pj-card" aria-busy="true" aria-label="Cargando depósitos">
          <Skeleton height="2.75rem" />
          <div style={{ marginTop: '0.75rem' }}><Skeleton height="2.75rem" /></div>
          <div style={{ marginTop: '0.75rem' }}><Skeleton height="2.75rem" /></div>
        </div>
      ) : items.length === 0 && !errorState ? (
        <Alert variant="info" title="Sin depósitos registrados">
          No se encontraron depósitos judiciales publicados que coincidan con los filtros seleccionados.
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
            aria-labelledby="tabla-depositos-caption"
            className="pj-portal-table-wrapper"
            style={isStaleData ? { opacity: 0.78, borderColor: 'var(--pj-warning)' } : undefined}
          >
            <table className="pj-portal-table pj-portal-table--depositos">
              <caption id="tabla-depositos-caption">
                <span style={{ display: 'inline-flex', alignItems: 'center', gap: '0.4rem' }}>
                  <Banknote size={16} aria-hidden="true" />
                  <span>
                    {isStaleData
                      ? `Mostrando la última información disponible (${data?.totalElements ?? items.length}). No se pudo actualizar; inténtelo nuevamente.`
                      : `Sus depósitos judiciales (${data?.totalElements ?? items.length})`}
                  </span>
                </span>
              </caption>
              <thead>
                <tr>
                  <th scope="col">N° Depósito</th>
                  <th scope="col">Expediente</th>
                  <th scope="col">Monto</th>
                  <th scope="col">Estado</th>
                  <th scope="col">Verificación</th>
                  <th scope="col">Acciones</th>
                </tr>
              </thead>
              <tbody>
                {items.map((dep) => {
                  const verificado = isDepositoVerificado(dep)
                  return (
                    <tr key={dep.idDeposito}>
                      <th scope="row">
                        <div style={{ fontWeight: 700, color: 'var(--pj-slate-dark)' }}>{dep.numeroDeposito}</div>
                        <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', fontWeight: 400 }}>
                          Emisión: {formatFechaPortal(dep.fechaEmision)}
                        </div>
                      </th>
                      <td data-label="Expediente">
                        <div>
                          <div style={{ fontWeight: 600 }}>{dep.numeroExpediente}</div>
                          {dep.depositante && (
                            <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
                              {dep.depositante}
                            </div>
                          )}
                        </div>
                      </td>
                      <td data-label="Monto">
                        <strong>{formatMonedaMonto(dep.monto, dep.moneda)}</strong>
                      </td>
                      <td data-label="Estado">
                        <Badge variant={mapEstadoToBadgeVariant(dep.estadoDeposito)}>
                          {formatEstadoLegible(dep.estadoDeposito)}
                        </Badge>
                      </td>
                      <td data-label="Verificación">
                        <div>
                          <Badge variant={verificado ? 'success' : 'warning'}>
                            {verificado ? 'Verificado' : 'Sin verificación registrada'}
                          </Badge>
                          {verificado && (
                            <div style={{ fontSize: '0.78rem', color: 'var(--pj-slate-muted)', marginTop: '0.2rem' }}>
                              {formatFechaPortal(dep.fechaUltimaVerificacion)}
                            </div>
                          )}
                        </div>
                      </td>
                      <td data-label="Acciones">
                        <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.45rem', justifyContent: 'flex-end' }}>
                          <Link
                            to={`/portal/depositos/${dep.idDeposito}`}
                            className="pj-btn pj-btn-primary pj-btn-sm"
                          >
                            Ver detalle
                          </Link>
                          <Link
                            to={`/portal/depositos/${dep.idDeposito}/historial`}
                            className="pj-btn pj-btn-outline pj-btn-sm"
                          >
                            <History size={14} aria-hidden="true" />
                            <span>Historial</span>
                          </Link>
                        </div>
                      </td>
                    </tr>
                  )
                })}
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
              sizeSelectId="depositos-page-size"
            />
          )}
        </div>
      ) : null}
    </PortalLayout>
  )
}
