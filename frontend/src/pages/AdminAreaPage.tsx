import React, { useState, useEffect } from 'react'
import { Shield, Activity, AlertTriangle, Search, CheckCircle2, RefreshCw } from 'lucide-react'
import { reportsService } from '../services/reports.service'
import { AnomalyMetricsResponse, EventStatusResponse } from '../types/reports.types'
import { Input } from '../components/common/Input'
import { Button } from '../components/common/Button'
import { Alert } from '../components/common/Alert'
import { Badge } from '../components/common/Badge'
import { Skeleton } from '../components/common/Skeleton'
import { ApiError } from '../types/api.types'

export const AdminAreaPage: React.FC = () => {
  const [metrics, setMetrics] = useState<AnomalyMetricsResponse | null>(null)
  const [loadingMetrics, setLoadingMetrics] = useState<boolean>(true)
  const [metricsError, setMetricsError] = useState<string | null>(null)

  // Consulta de evento individual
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
      if (err instanceof ApiError && err.status === 403) {
        setMetricsError('Acceso denegado (HTTP 403 Forbidden). Requiere rol ADMINISTRADOR.')
      } else {
        setMetricsError(err instanceof Error ? err.message : 'Error al obtener métricas de anomalías.')
      }
    } finally {
      setLoadingMetrics(false)
    }
  }

  useEffect(() => {
    fetchMetrics()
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

    setEventLoading(true)
    try {
      const data = await reportsService.getEventStatus(trimmed)
      setEventStatus(data)
    } catch (err) {
      if (err instanceof ApiError && err.status === 404) {
        setEventError(`Evento con UUID '${trimmed}' no encontrado en el inbox de reports-service.`)
      } else if (err instanceof ApiError && err.status === 403) {
        setEventError('Acceso denegado. Exclusivo para administradores.')
      } else {
        setEventError(err instanceof Error ? err.message : 'Error al consultar estado del evento.')
      }
    } finally {
      setEventLoading(false)
    }
  }

  return (
    <div>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', flexWrap: 'wrap', gap: '1rem', marginBottom: '2rem' }}>
        <div>
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.45rem', color: 'var(--pj-crimson)', marginBottom: '0.35rem' }}>
            <Shield size={20} />
            <span style={{ fontSize: '0.85rem', fontWeight: 600, textTransform: 'uppercase', letterSpacing: '0.04em' }}>
              Mando de Infraestructura y Soporte
            </span>
          </div>
          <h1 style={{ fontSize: '2rem' }}>Diagnóstico Operacional y Métricas</h1>
          <p style={{ fontSize: '0.925rem', color: 'var(--pj-slate-light)', marginTop: '0.25rem' }}>
            Supervisión técnica de ingestión AMQP, deduplicación e integridad causal de reports-service.
          </p>
        </div>

        <Button
          variant="secondary"
          size="sm"
          onClick={fetchMetrics}
          loading={loadingMetrics}
          icon={<RefreshCw size={14} />}
        >
          Actualizar Métricas
        </Button>
      </div>

      {metricsError && (
        <Alert variant="danger" title="Error de Métricas" style={{ marginBottom: '2rem' }}>
          {metricsError}
        </Alert>
      )}

      {/* Tarjetas Métricas Superiores */}
      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))',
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
            Gaps, divergencias y saltos causales
          </div>
        </div>

        <div className="pj-card">
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', textTransform: 'uppercase' }}>
            Severidad Crítica
          </div>
          <div style={{ fontSize: '2.2rem', fontWeight: 700, color: 'var(--pj-danger)', marginBlock: '0.25rem' }}>
            {loadingMetrics ? <Skeleton height="38px" width="60px" /> : (metrics?.anomaliasPorSeveridad?.CRITICA ?? 0)}
          </div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
            Bloqueos inmediatos de proyección
          </div>
        </div>

        <div className="pj-card">
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', textTransform: 'uppercase' }}>
            Advertencias (Gaps)
          </div>
          <div style={{ fontSize: '2.2rem', fontWeight: 700, color: 'var(--pj-warning)', marginBlock: '0.25rem' }}>
            {loadingMetrics ? <Skeleton height="38px" width="60px" /> : (metrics?.anomaliasPorSeveridad?.ADVERTENCIA ?? 0)}
          </div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
            Versiones intermedias faltantes
          </div>
        </div>

        <div className="pj-card">
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', textTransform: 'uppercase' }}>
            Estado del Broker
          </div>
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.4rem', marginBlock: '0.75rem' }}>
            <CheckCircle2 size={20} style={{ color: 'var(--pj-success)' }} />
            <span style={{ fontWeight: 600, color: 'var(--pj-success)', fontSize: '1.1rem' }}>Sincronizado</span>
          </div>
          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
            RabbitMQ Cluster Activo
          </div>
        </div>
      </div>

      {/* Buscador de Evento Individual por UUID */}
      <div className="pj-card" style={{ marginBottom: '2rem' }}>
        <h2 style={{ fontSize: '1.25rem', marginBottom: '0.5rem' }}>Diagnóstico de Evento AMQP por UUID</h2>
        <p style={{ fontSize: '0.875rem', color: 'var(--pj-slate-muted)', marginBottom: '1.25rem' }}>
          Inspeccione la trazabilidad de recepción, deduplicación e integridad causal de un mensaje físico mediante <code>reports.fn_consultar_estado_evento</code>.
        </p>

        <form onSubmit={handleSearchEvent} style={{ display: 'flex', gap: '0.75rem', flexWrap: 'wrap', alignItems: 'flex-start' }}>
          <div style={{ flex: '1 1 320px' }}>
            <Input
              label="UUID de Evento AMQP"
              id="event-uuid-input"
              value={eventIdInput}
              onChange={(e) => setEventIdInput(e.target.value)}
              placeholder="ej. a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11"
              required
            />
          </div>
          <div style={{ marginTop: '1.75rem' }}>
            <Button type="submit" variant="primary" loading={eventLoading} icon={<Search size={16} />}>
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
              paddingTop: '1.5rem',
              borderTop: '1px solid var(--pj-border)',
              backgroundColor: 'var(--pj-sand-light)',
              padding: '1.25rem',
              borderRadius: 'var(--radius-sm)',
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '1rem' }}>
              <h3 style={{ fontSize: '1.05rem', fontFamily: 'var(--font-mono)' }}>
                {eventStatus.eventId}
              </h3>
              <Badge variant={eventStatus.causalStatus === 'PROCESADO' ? 'success' : 'warning'}>
                {eventStatus.causalStatus}
              </Badge>
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(200px, 1fr))', gap: '0.75rem', fontSize: '0.875rem' }}>
              <div><strong>Tipo de Evento:</strong> {eventStatus.eventType}</div>
              <div><strong>Agregado:</strong> {eventStatus.aggregateType} #{eventStatus.aggregateId}</div>
              <div><strong>Reintentos:</strong> {eventStatus.retryCount}</div>
              <div><strong>Registrado en:</strong> {new Date(eventStatus.createdAt).toLocaleString('es-PE')}</div>
            </div>

            {eventStatus.errorMessage && (
              <div style={{ marginTop: '0.75rem', padding: '0.5rem', backgroundColor: 'var(--pj-danger-bg)', borderRadius: 'var(--radius-xs)', color: 'var(--pj-danger)', fontSize: '0.825rem' }}>
                <strong>Error registrado:</strong> {eventStatus.errorMessage}
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  )
}
