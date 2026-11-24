import React, { useState, useEffect } from 'react'
import { Shield, Search, RefreshCw } from 'lucide-react'
import { reportsService } from '../services/reports.service'
import { AnomalyMetricsResponse, EventStatusResponse } from '../types/reports.types'
import { Input } from '../components/common/Input'
import { Button } from '../components/common/Button'
import { Alert } from '../components/common/Alert'
import { Badge } from '../components/common/Badge'
import { Skeleton } from '../components/common/Skeleton'
import { ApiError } from '../types/api.types'

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export const AdminAreaPage: React.FC = () => {
  const [metrics, setMetrics] = useState<AnomalyMetricsResponse | null>(null)
  const [loadingMetrics, setLoadingMetrics] = useState<boolean>(true)
  const [metricsError, setMetricsError] = useState<string | null>(null)

  const [eventIdInput, setEventIdInput] = useState<string>('')
  const [eventStatus, setEventStatus] = useState<EventStatusResponse | null>(null)
  const [eventLoading, setEventLoading] = useState<boolean>(false)
  const [eventError, setEventError] = useState<string | null>(null)

  const fetchMetrics = async () => {
    setLoadingMetrics(true)
    setMetricsError(null)
    try {
      const data = await reportsService.getAnomalyMetrics()
      setMetrics(data)
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 403) {
          setMetricsError('Acceso denegado (HTTP 403 Forbidden). Requiere rol ADMINISTRADOR.')
        } else if (err.status === 401) {
          setMetricsError('Sesión inválida o expirada (HTTP 401 Unauthorized).')
        } else {
          setMetricsError(err.message || 'Error al obtener métricas de anomalías.')
        }
      } else {
        setMetricsError('Error de conexión con reports-service.')
      }
    } finally {
      setLoadingMetrics(false)
    }
  }

  useEffect(() => {
    void fetchMetrics()
  }, [])

  const handleSearchEvent = async (e: React.FormEvent) => {
    e.preventDefault()
    setEventError(null)
    setEventStatus(null)

    const trimmed = eventIdInput.trim()
    if (!trimmed) {
      setEventError('Por favor ingrese el UUID del evento AMQP.')
      return
    }
    if (!UUID_REGEX.test(trimmed)) {
      setEventError('El identificador ingresado no tiene formato UUID válido.')
      return
    }

    setEventLoading(true)
    try {
      const data = await reportsService.getEventStatus(trimmed)
      setEventStatus(data)
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 404) {
          setEventError(`Evento con UUID '${trimmed}' no encontrado en el inbox de reports-service.`)
        } else if (err.status === 403) {
          setEventError('Acceso denegado (HTTP 403 Forbidden). Exclusivo para administradores.')
        } else if (err.status === 401) {
          setEventError('Sesión expirada o no autenticada (HTTP 401 Unauthorized).')
        } else {
          setEventError(err.message || 'Error al consultar estado del evento.')
        }
      } else {
        setEventError('Error de conexión con reports-service.')
      }
    } finally {
      setEventLoading(false)
    }
  }

  const formatTimestamp = (ts: string | null) => {
    if (!ts) return 'No registrado'
    try {
      return new Date(ts).toLocaleString('es-PE')
    } catch {
      return ts
    }
  }

  return (
    <div>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', flexWrap: 'wrap', gap: '1rem', marginBottom: '2rem' }}>
        <div>
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.45rem', color: 'var(--pj-crimson)', marginBottom: '0.35rem' }}>
            <Shield size={20} aria-hidden="true" />
            <span style={{ fontSize: '0.85rem', fontWeight: 600, textTransform: 'uppercase', letterSpacing: '0.04em' }}>
              Mando de Infraestructura y Soporte
            </span>
          </div>
          <h1 style={{ fontSize: '2rem' }}>Diagnóstico Operacional y Métricas</h1>
          <p style={{ fontSize: '0.925rem', color: 'var(--pj-slate-light)', marginTop: '0.25rem' }}>
            Supervisión técnica de ingestión AMQP e integridad causal en <code>reports-service</code>.
          </p>
        </div>

        <Button
          variant="secondary"
          size="sm"
          onClick={() => void fetchMetrics()}
          loading={loadingMetrics}
          icon={<RefreshCw size={14} aria-hidden="true" />}
        >
          Actualizar Métricas
        </Button>
      </div>

      {metricsError && (
        <Alert variant="danger" title="Error al Consultar Métricas" style={{ marginBottom: '2rem' }}>
          {metricsError}
        </Alert>
      )}

      {/* Tarjetas de métricas alineadas con AnomalyMetricsResponseDto.java */}
      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(210px, 1fr))',
          gap: '1.25rem',
          marginBottom: '2rem',
        }}
      >
        <div className="pj-card">
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', textTransform: 'uppercase' }}>
            Total Anomalías
          </div>
          <div style={{ fontSize: '2.2rem', fontWeight: 700, color: 'var(--pj-slate-dark)', marginBlock: '0.25rem' }}>
            {loadingMetrics ? <Skeleton height="38px" width="60px" /> : metrics?.totalAnomalias ?? 0}
          </div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
            Eventos y saltos causales observados
          </div>
        </div>

        <div className="pj-card">
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', textTransform: 'uppercase' }}>
            Anomalías Abiertas / En Análisis
          </div>
          <div style={{ fontSize: '2.2rem', fontWeight: 700, color: 'var(--pj-warning)', marginBlock: '0.25rem' }}>
            {loadingMetrics ? (
              <Skeleton height="38px" width="60px" />
            ) : (
              (metrics?.anomaliasAbiertas ?? 0) + (metrics?.anomaliasEnAnalisis ?? 0)
            )}
          </div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
            Abiertas: {metrics?.anomaliasAbiertas ?? 0} • En análisis: {metrics?.anomaliasEnAnalisis ?? 0}
          </div>
        </div>

        <div className="pj-card">
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', textTransform: 'uppercase' }}>
            Severidad Crítica / Alta
          </div>
          <div style={{ fontSize: '2.2rem', fontWeight: 700, color: 'var(--pj-danger)', marginBlock: '0.25rem' }}>
            {loadingMetrics ? (
              <Skeleton height="38px" width="60px" />
            ) : (
              (metrics?.anomaliasCriticas ?? 0) + (metrics?.anomaliasAltas ?? 0)
            )}
          </div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
            Críticas: {metrics?.anomaliasCriticas ?? 0} • Altas: {metrics?.anomaliasAltas ?? 0}
          </div>
        </div>

        <div className="pj-card">
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', textTransform: 'uppercase' }}>
            Resueltas / Descartadas
          </div>
          <div style={{ fontSize: '2.2rem', fontWeight: 700, color: 'var(--pj-success)', marginBlock: '0.25rem' }}>
            {loadingMetrics ? (
              <Skeleton height="38px" width="60px" />
            ) : (
              (metrics?.anomaliasResueltas ?? 0) + (metrics?.anomaliasDescartadas ?? 0)
            )}
          </div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
            Resueltas: {metrics?.anomaliasResueltas ?? 0} • Medias/Bajas: {(metrics?.anomaliasMedias ?? 0) + (metrics?.anomaliasBajas ?? 0)}
          </div>
        </div>
      </div>

      {/* Buscador de Evento Individual por UUID (EventStatusResponseDto.java) */}
      <div className="pj-card" style={{ marginBottom: '2rem' }}>
        <h2 style={{ fontSize: '1.25rem', marginBottom: '0.5rem' }}>Diagnóstico de Evento AMQP por UUID</h2>
        <p style={{ fontSize: '0.875rem', color: 'var(--pj-slate-muted)', marginBottom: '1.25rem' }}>
          Inspeccione la trazabilidad de recepción, reintentos y anomalías mediante <code>reports.fn_consultar_estado_evento</code>.
        </p>

        <form onSubmit={handleSearchEvent} style={{ display: 'flex', gap: '0.75rem', flexWrap: 'wrap', alignItems: 'flex-start' }}>
          <div style={{ flex: '1 1 320px' }}>
            <Input
              label="UUID de Evento AMQP"
              id="event-uuid-input"
              value={eventIdInput}
              onChange={(e) => setEventIdInput(e.target.value)}
              placeholder="ej. a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11"
              spellCheck={false}
              autoComplete="off"
              required
            />
          </div>
          <div style={{ marginTop: '1.75rem' }}>
            <Button type="submit" variant="primary" loading={eventLoading} icon={<Search size={16} aria-hidden="true" />}>
              Inspeccionar Evento
            </Button>
          </div>
        </form>

        {eventError && (
          <Alert variant="danger" style={{ marginTop: '1rem' }}>
            {eventError}
          </Alert>
        )}

        {eventStatus && (
          <div
            style={{
              marginTop: '1.5rem',
              borderTop: '1px solid var(--pj-border)',
              backgroundColor: 'var(--pj-sand-light)',
              padding: '1.25rem',
              borderRadius: 'var(--radius-sm)',
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '1rem', flexWrap: 'wrap', gap: '0.5rem' }}>
              <h3 style={{ fontSize: '1.05rem', fontFamily: 'var(--font-mono)' }}>
                {eventStatus.eventId}
              </h3>
              <Badge variant={eventStatus.estadoInbox === 'PROCESADO' && !eventStatus.poseeAnomalia ? 'success' : 'warning'}>
                {eventStatus.estadoInbox}
              </Badge>
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '0.75rem', fontSize: '0.875rem' }}>
              <div><strong>Agregado:</strong> {eventStatus.aggregateType} #{eventStatus.aggregateId}</div>
              <div><strong>Versión Agregado:</strong> {eventStatus.aggregateVersion != null ? `v${eventStatus.aggregateVersion}` : 'N/D'}</div>
              <div><strong>Total Intentos:</strong> {eventStatus.totalIntentos ?? 0}</div>
              <div><strong>Primer Intento:</strong> {formatTimestamp(eventStatus.primerIntento)}</div>
              <div><strong>Último Intento:</strong> {formatTimestamp(eventStatus.ultimoIntento)}</div>
              <div><strong>Posee Anomalía:</strong> {eventStatus.poseeAnomalia ? 'Sí' : 'No'}</div>
            </div>

            {eventStatus.poseeAnomalia && (
              <div style={{ marginTop: '0.75rem', padding: '0.6rem 0.75rem', backgroundColor: 'var(--pj-danger-bg)', borderRadius: 'var(--radius-xs)', color: 'var(--pj-danger)', fontSize: '0.825rem' }}>
                <strong>Anomalía detectada:</strong> {eventStatus.tipoAnomalia || 'No especificada'} (Severidad: {eventStatus.severidadAnomalia || 'N/D'})
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  )
}
