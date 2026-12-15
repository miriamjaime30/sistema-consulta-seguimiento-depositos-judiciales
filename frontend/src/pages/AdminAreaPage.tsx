import React, { useState, useEffect, useRef } from 'react'
import { Shield, Search, RefreshCw } from 'lucide-react'
import { reportsService } from '../services/reports.service'
import { AnomalyMetricsResponse, EventStatusResponse } from '../types/reports.types'
import { Input } from '../components/common/Input'
import { Button } from '../components/common/Button'
import { Alert } from '../components/common/Alert'
import { Badge } from '../components/common/Badge'
import { Skeleton } from '../components/common/Skeleton'
import { mensajeErrorJudicial, type OverridesErrorJudicial } from '../utils/erroresJudiciales'
import { abreviarIdentificador } from '../utils/etiquetasUI'
import {
  NO_DISPONIBLE,
  etiquetaEstadoRecepcion,
  etiquetaSeveridadAnomalia,
  etiquetaTipoAnomalia,
  etiquetaTipoRegistro,
} from '../utils/etiquetasDiagnostico'

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/**
 * TASK-104 (H5): mensajes institucionales. Contrato de GET /reports/anomalies/metrics:
 * 401, 403 y 500. Contrato de GET /reports/events/{eventId}/status: además 404 si el evento
 * no existe (EventoNoEncontradoException) y 400 si el identificador no es válido. Ninguno declara
 * 409 ni 422; si llegaran, se usan los textos generales del adaptador, que no afirman una causa.
 * 401 se presenta como sesión no validada (el adaptador no afirma que la sesión haya expirado).
 */
const OVERRIDES_METRICAS: OverridesErrorJudicial = {
  autorizacion: 'Su cuenta no tiene acceso a las métricas de diagnóstico operacional.',
  conexion:
    'No fue posible consultar las métricas porque no se pudo conectar con el sistema. Use «Actualizar Métricas» para intentarlo nuevamente.',
  otro: 'No fue posible consultar las métricas. Use «Actualizar Métricas» para intentarlo nuevamente.',
}

const OVERRIDES_EVENTO: OverridesErrorJudicial = {
  autorizacion: 'Su cuenta no tiene acceso a la consulta de eventos de diagnóstico.',
  inexistencia:
    'No se encontró información de seguimiento para el evento indicado. Verifique el identificador e inténtelo nuevamente.',
  validacion: 'El identificador del evento no es válido. Revíselo e inténtelo nuevamente.',
  conexion: 'No fue posible consultar el evento porque no se pudo conectar con el sistema. Inténtelo nuevamente.',
  otro: 'No fue posible consultar el evento. Inténtelo nuevamente.',
}

/** TASK-105: «Expediente #42»; sin número o sin tipo se indica lo que falta, sin códigos internos. */
const registroRelacionado = (tipo?: string | null, id?: string | null): string => {
  const tieneTipo = typeof tipo === 'string' && tipo.trim() !== ''
  const numero = id != null && String(id).trim() !== '' ? String(id).trim() : null
  if (!tieneTipo && !numero) return NO_DISPONIBLE
  const etiqueta = tieneTipo ? etiquetaTipoRegistro(tipo) : 'Registro'
  return numero ? `${etiqueta} #${numero}` : `${etiqueta} (número no disponible)`
}

const portapapelesDisponible = (): boolean =>
  typeof navigator !== 'undefined' && typeof navigator.clipboard?.writeText === 'function'

export const AdminAreaPage: React.FC = () => {
  const [metrics, setMetrics] = useState<AnomalyMetricsResponse | null>(null)
  const [loadingMetrics, setLoadingMetrics] = useState<boolean>(true)
  const [metricsError, setMetricsError] = useState<string | null>(null)

  const [eventIdInput, setEventIdInput] = useState<string>('')
  const [eventStatus, setEventStatus] = useState<EventStatusResponse | null>(null)
  const [eventLoading, setEventLoading] = useState<boolean>(false)
  const [eventError, setEventError] = useState<string | null>(null)
  const [copiaEstado, setCopiaEstado] = useState<'copiado' | 'error' | null>(null)
  // TASK-105-FIX (H7-R3): cada búsqueda invalida las copias iniciadas sobre un resultado anterior.
  const busquedaSeqRef = useRef(0)

  const fetchMetrics = async () => {
    setLoadingMetrics(true)
    setMetricsError(null)
    try {
      const data = await reportsService.getAnomalyMetrics()
      setMetrics(data)
    } catch (err) {
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar las métricas' }, OVERRIDES_METRICAS)
      if (mensaje) setMetricsError(mensaje)
    } finally {
      setLoadingMetrics(false)
    }
  }

  useEffect(() => {
    void fetchMetrics()
  }, [])

  const handleSearchEvent = async (e: React.FormEvent) => {
    e.preventDefault()
    busquedaSeqRef.current += 1
    setEventError(null)
    setEventStatus(null)
    setCopiaEstado(null)

    const trimmed = eventIdInput.trim()
    if (!trimmed) {
      setEventError('Ingrese el identificador del evento.')
      return
    }
    if (!UUID_REGEX.test(trimmed)) {
      setEventError('El identificador ingresado no tiene un formato válido. Debe tener 36 caracteres, como en el ejemplo.')
      return
    }

    setEventLoading(true)
    try {
      const data = await reportsService.getEventStatus(trimmed)
      setEventStatus(data)
    } catch (err) {
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar eventos' }, OVERRIDES_EVENTO)
      if (mensaje) setEventError(mensaje)
    } finally {
      setEventLoading(false)
    }
  }

  const copiarIdentificador = async (identificador: string) => {
    // Se capturan el identificador (argumento) y la búsqueda vigente al iniciar la copia.
    const busqueda = busquedaSeqRef.current
    const sigueVigente = () => busqueda === busquedaSeqRef.current
    try {
      await navigator.clipboard.writeText(identificador)
      if (sigueVigente()) setCopiaEstado('copiado')
    } catch {
      if (sigueVigente()) setCopiaEstado('error')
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
            Supervisión técnica de la recepción de eventos y de la integridad causal del módulo de reportes.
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

      {/* Buscador de un evento por su identificador (EventStatusResponseDto.java) */}
      <div className="pj-card" style={{ marginBottom: '2rem' }}>
        <h2 style={{ fontSize: '1.25rem', marginBottom: '0.5rem' }}>Diagnóstico de un evento por su identificador</h2>
        <p style={{ fontSize: '0.875rem', color: 'var(--pj-slate-muted)', marginBottom: '1.25rem' }}>
          Inspeccione la trazabilidad de recepción, reintentos y anomalías de un evento.
        </p>

        <form onSubmit={handleSearchEvent} style={{ display: 'flex', gap: '0.75rem', flexWrap: 'wrap', alignItems: 'flex-start' }}>
          <div style={{ flex: '1 1 320px' }}>
            <Input
              label="Identificador del evento"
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
              <h3 style={{ fontSize: '1.05rem' }}>
                Evento <span style={{ fontFamily: 'var(--font-mono)' }}>{abreviarIdentificador(eventStatus.eventId)}</span>
              </h3>
              <Badge variant={eventStatus.estadoInbox === 'PROCESADO' && !eventStatus.poseeAnomalia ? 'success' : 'warning'}>
                Estado de recepción: {etiquetaEstadoRecepcion(eventStatus.estadoInbox)}
              </Badge>
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '0.75rem', fontSize: '0.875rem' }}>
              <div><strong>Registro relacionado:</strong> {registroRelacionado(eventStatus.aggregateType, eventStatus.aggregateId)}</div>
              <div><strong>Versión del registro:</strong> {eventStatus.aggregateVersion != null ? `v${eventStatus.aggregateVersion}` : NO_DISPONIBLE}</div>
              <div><strong>Total Intentos:</strong> {eventStatus.totalIntentos ?? 0}</div>
              <div><strong>Primer Intento:</strong> {formatTimestamp(eventStatus.primerIntento)}</div>
              <div><strong>Último Intento:</strong> {formatTimestamp(eventStatus.ultimoIntento)}</div>
              <div><strong>Posee Anomalía:</strong> {eventStatus.poseeAnomalia ? 'Sí' : 'No'}</div>
            </div>

            {eventStatus.poseeAnomalia && (
              <div style={{ marginTop: '0.75rem', padding: '0.6rem 0.75rem', backgroundColor: 'var(--pj-danger-bg)', borderRadius: 'var(--radius-xs)', color: 'var(--pj-danger)', fontSize: '0.825rem' }}>
                <strong>Anomalía detectada:</strong> {etiquetaTipoAnomalia(eventStatus.tipoAnomalia)} (Severidad:{' '}
                {etiquetaSeveridadAnomalia(eventStatus.severidadAnomalia)})
              </div>
            )}

            {/* Identificador completo para soporte: disponible y copiable, sin destacarlo. */}
            <details style={{ marginTop: '0.75rem', fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}>
              <summary style={{ cursor: 'pointer' }}>Identificador completo (para soporte)</summary>
              <div style={{ display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: '0.5rem', marginTop: '0.5rem' }}>
                <code data-testid="evento-identificador-completo" style={{ userSelect: 'all', wordBreak: 'break-all' }}>
                  {eventStatus.eventId}
                </code>
                {portapapelesDisponible() && (
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    onClick={() => void copiarIdentificador(eventStatus.eventId)}
                  >
                    Copiar identificador
                  </Button>
                )}
              </div>
            </details>
          </div>
        )}

        {/* TASK-105-FIX (H7-R4): región de estado siempre montada; solo cambia su contenido. */}
        <p
          role="status"
          aria-live="polite"
          aria-atomic="true"
          data-testid="copia-identificador-estado"
          style={{ margin: copiaEstado ? '0.75rem 0 0' : 0, fontSize: '0.8rem', color: 'var(--pj-slate-muted)' }}
        >
          {copiaEstado === 'copiado' && 'Identificador copiado.'}
          {copiaEstado === 'error' && 'No se pudo copiar el identificador. Selecciónelo y cópielo manualmente.'}
        </p>
      </div>
    </div>
  )
}
