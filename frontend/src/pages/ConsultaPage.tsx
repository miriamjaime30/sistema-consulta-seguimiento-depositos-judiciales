import React, { useState, useEffect, useRef } from 'react'
import { useSearchParams, Link } from 'react-router-dom'
import { ExpedienteSearch } from '../components/judicial/ExpedienteSearch'
import { ResumenCard } from '../components/judicial/ResumenCard'
import { TimelineView } from '../components/judicial/TimelineView'
import { Alert } from '../components/common/Alert'
import { Skeleton } from '../components/common/Skeleton'
import { reportsService } from '../services/reports.service'
import { judicialService } from '../services/judicial.service'
import { ExpedienteResumen, ExpedienteTimeline } from '../types/expediente.types'
import { ApiError } from '../types/api.types'
import { useAuth } from '../context/AuthContext'
import { Info, Lock, LogIn } from 'lucide-react'
import { MENSAJE_SESION_NO_VALIDADA, MENSAJE_SIN_CONEXION } from '../utils/etiquetasUI'

// Mensajes visibles de la consulta: sin códigos HTTP, permisos ni nombres de servicios.
const MENSAJE_SIN_AUTORIZACION = 'Su cuenta no tiene autorización para consultar esta información.'
const MENSAJE_NO_ENCONTRADO = 'No se encontró la información solicitada.'
const MENSAJE_ERROR_INESPERADO = 'No fue posible completar la consulta. Inténtelo nuevamente.'
const MENSAJE_DATO_INVALIDO = 'El número o código ingresado no es válido. Revíselo e inténtelo nuevamente.'

/**
 * Vista de consulta y trazabilidad causal respaldada por reports-service:
 * - GET /api/v1/reports/expedientes/{expedienteId}/resumen
 * - GET /api/v1/reports/expedientes/{expedienteId}/timeline
 *
 * Restricciones de seguridad verificadas contra ExpedienteReportController:
 * - Ambos endpoints requieren JWT RS256 válido y permiso `REPORTE_CONSULTAR`.
 * - No existe aún un flujo público ni rol `BENEFICIARIO` en el backend; el conocimiento
 *   del número de expediente no constituye autorización de consulta.
 * - Cuando no existe sesión autenticada se presenta una vista informativa sin buscador ni datos sintéticos.
 * - Cuando existe sesión sin `REPORTE_CONSULTAR` (ej. ADMINISTRADOR) se deniega explícitamente sin consultar al servidor.
 */
export const ConsultaPage: React.FC = () => {
  const [searchParams, setSearchParams] = useSearchParams()
  const rawUrlId = searchParams.get('expedienteId')
  const parsedUrlId = rawUrlId ? parseInt(rawUrlId, 10) : undefined
  /** Única fuente de verdad del expediente consultado: el parámetro `expedienteId` de la URL. */
  const urlExpedienteId = parsedUrlId && !isNaN(parsedUrlId) && parsedUrlId > 0 ? parsedUrlId : undefined

  const { user, isAuthenticated, loading: authLoading, hasAuthority, hasRole } = useAuth()
  const isBeneficiario = isAuthenticated && hasRole('BENEFICIARIO')
  const canQueryReports = isAuthenticated && hasAuthority('REPORTE_CONSULTAR')
  const canLookupByNumero = isAuthenticated && hasAuthority('EXPEDIENTE_CONSULTAR')

  const [resumen, setResumen] = useState<ExpedienteResumen | null>(null)
  const [timeline, setTimeline] = useState<ExpedienteTimeline | null>(null)
  const [loading, setLoading] = useState<boolean>(false)
  const [error, setError] = useState<string | null>(null)
  const [errorDetails, setErrorDetails] = useState<string | null>(null)
  /** Repetir la consulta del expediente que ya figura en la URL (la URL no cambia, así que se fuerza la carga). */
  const [recarga, setRecarga] = useState(0)

  /**
   * TASK-111 (C1): control de concurrencia de la consulta. Cada operación (resolver un número o cargar
   * resumen e historial) invalida a la anterior: aborta su controlador e incrementa la secuencia. Solo la
   * operación vigente puede modificar datos, errores, carga o URL.
   */
  const consultaSeqRef = useRef(0)
  const consultaAbortRef = useRef<AbortController | null>(null)

  const iniciarOperacion = (): { controller: AbortController; seq: number } => {
    consultaAbortRef.current?.abort()
    const controller = new AbortController()
    consultaAbortRef.current = controller
    consultaSeqRef.current += 1
    return { controller, seq: consultaSeqRef.current }
  }

  const invalidarOperacion = () => {
    consultaAbortRef.current?.abort()
    consultaAbortRef.current = null
    consultaSeqRef.current += 1
  }

  const esVigente = (controller: AbortController, seq: number) =>
    !controller.signal.aborted && seq === consultaSeqRef.current

  // Al salir de la página se invalida también la resolución de un número en curso: su respuesta tardía no
  // puede actualizar la URL ni devolver al usuario a la consulta.
  useEffect(() => {
    return () => {
      consultaAbortRef.current?.abort()
      consultaAbortRef.current = null
      consultaSeqRef.current += 1
    }
  }, [])

  const aplicarError = (err: unknown) => {
    setResumen(null)
    setTimeline(null)

    // Nunca se muestra el texto del servidor, el código HTTP ni el dato buscado: un 403 o un 404 no
    // confirman ni describen el expediente. Un 401 no se presenta como sesión expirada (TASK-92-FIX-01).
    if (err instanceof ApiError) {
      if (err.status === 401) {
        setError(MENSAJE_SESION_NO_VALIDADA)
      } else if (err.status === 403) {
        setError(MENSAJE_SIN_AUTORIZACION)
      } else if (err.status === 404) {
        setError(MENSAJE_NO_ENCONTRADO)
        setErrorDetails('Verifique el número o código ingresado. Si el expediente se registró recientemente, su historial puede no estar disponible todavía.')
      } else if (err.status === 400) {
        setError(MENSAJE_DATO_INVALIDO)
      } else if (err.status <= 0) {
        setError(MENSAJE_SIN_CONEXION)
      } else {
        setError(MENSAJE_ERROR_INESPERADO)
      }
    } else {
      setError(MENSAJE_SIN_CONEXION)
    }
  }

  // Único mecanismo de carga de resumen e historial: observa el `expedienteId` de la URL. Lo activan por
  // igual la búsqueda del usuario, los enlaces directos y la navegación atrás/adelante del navegador.
  useEffect(() => {
    if (authLoading || !canQueryReports) {
      return
    }

    if (!urlExpedienteId) {
      // La URL ya no identifica un expediente: se descarta cualquier operación en curso y el resultado anterior.
      invalidarOperacion()
      setResumen(null)
      setTimeline(null)
      setError(null)
      setErrorDetails(null)
      setLoading(false)
      return
    }

    const { controller, seq } = iniciarOperacion()
    setLoading(true)
    setError(null)
    setErrorDetails(null)

    const cargar = async () => {
      try {
        const [resumenData, timelineData] = await Promise.all([
          reportsService.getResumen(urlExpedienteId, controller.signal),
          reportsService.getTimeline(urlExpedienteId, controller.signal),
        ])
        if (!esVigente(controller, seq)) return
        setResumen(resumenData)
        setTimeline(timelineData)
      } catch (err) {
        // Una carga cancelada o reemplazada no muestra errores.
        if (!esVigente(controller, seq)) return
        aplicarError(err)
      } finally {
        if (esVigente(controller, seq)) {
          setLoading(false)
        }
      }
    }
    void cargar()

    return () => {
      controller.abort()
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [authLoading, canQueryReports, urlExpedienteId, recarga])

  /** La búsqueda solo fija el expediente en la URL; la carga la realiza el efecto anterior. */
  const mostrarExpediente = (id: number) => {
    if (id === urlExpedienteId) {
      setRecarga((n) => n + 1)
    } else {
      setSearchParams({ expedienteId: id.toString() })
    }
  }

  const resolverNumero = async (numero: string) => {
    const { controller, seq } = iniciarOperacion()
    setLoading(true)
    setError(null)
    setErrorDetails(null)
    try {
      const expediente = await judicialService.getExpedienteByNumero(numero, controller.signal)
      if (!esVigente(controller, seq)) return
      const resolvedId = expediente.idExpediente
      if (!Number.isSafeInteger(resolvedId) || resolvedId <= 0) {
        setResumen(null)
        setTimeline(null)
        setError(MENSAJE_ERROR_INESPERADO)
        setLoading(false)
        return
      }
      // Se mantiene la carga activa: el efecto continúa con el resumen y el historial.
      mostrarExpediente(resolvedId)
    } catch (err) {
      if (!esVigente(controller, seq)) return
      aplicarError(err)
      setLoading(false)
    }
  }

  const handleSearch = (idOrNumero: number | string) => {
    if (!canQueryReports) {
      return
    }

    if (typeof idOrNumero === 'string' && !canLookupByNumero) {
      invalidarOperacion()
      setLoading(false)
      setResumen(null)
      setTimeline(null)
      setError(MENSAJE_SIN_AUTORIZACION)
      setErrorDetails('Puede realizar la consulta con el código interno del expediente.')
      return
    }

    if (typeof idOrNumero === 'string') {
      void resolverNumero(idOrNumero)
      return
    }

    // Una búsqueda nueva invalida de inmediato cualquier operación anterior, incluso antes de que el efecto
    // reaccione al cambio de URL.
    invalidarOperacion()
    setLoading(true)
    setError(null)
    setErrorDetails(null)
    mostrarExpediente(idOrNumero)
  }

  if (authLoading) {
    return (
      <div style={{ padding: '3rem', textAlign: 'center', color: 'var(--pj-slate-muted)' }}>
        Verificando su sesión...
      </div>
    )
  }

  // Caso 1: Usuario no autenticado (ciudadano / visitante) -> experiencia informativa SIN buscador público
  if (!isAuthenticated || !user) {
    return (
      <div style={{ maxWidth: '760px', margin: '1rem auto' }}>
        <div className="pj-card" style={{ padding: '2rem' }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', color: 'var(--pj-crimson)', marginBottom: '0.75rem' }}>
            <Lock size={20} aria-hidden="true" />
            <span style={{ fontSize: '0.825rem', fontWeight: 700, textTransform: 'uppercase', letterSpacing: '0.04em' }}>
              Consulta protegida
            </span>
          </div>

          <h1 style={{ fontSize: '1.75rem', marginBottom: '0.85rem' }}>
            Consultar expedientes
          </h1>

          <Alert variant="warning" title="Debe iniciar sesión para consultar" style={{ marginBottom: '1.25rem' }}>
            <p style={{ lineHeight: 1.55 }}>
              La información de los expedientes está protegida. Para consultarla debe iniciar sesión con una cuenta
              autorizada. No es posible consultar expedientes de forma pública ni sin iniciar sesión.
            </p>
          </Alert>

          <p style={{ fontSize: '0.925rem', lineHeight: 1.6, color: 'var(--pj-slate-light)', marginBottom: '1.5rem' }}>
            Si usted es beneficiario, al iniciar sesión podrá revisar en «Mis Expedientes» los expedientes en los que el
            juzgado lo registró como beneficiario.
          </p>

          <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.75rem' }}>
            <Link to="/login" className="pj-btn pj-btn-primary">
              <LogIn size={16} aria-hidden="true" />
              <span>Iniciar sesión</span>
            </Link>
            <Link to="/" className="pj-btn pj-btn-secondary">
              Volver al inicio
            </Link>
          </div>
        </div>
      </div>
    )
  }

  // Caso 2: Usuario autenticado sin permiso REPORTE_CONSULTAR (ej. ADMINISTRADOR) -> 403 sin formulario
  if (!canQueryReports) {
    return (
      <div style={{ maxWidth: '680px', margin: '2rem auto' }}>
        <Alert variant="danger" title="Acceso no autorizado">
          <p>{MENSAJE_SIN_AUTORIZACION}</p>
          {isBeneficiario && (
            <p style={{ marginTop: '0.5rem', fontSize: '0.875rem', color: 'var(--pj-slate-light)' }}>
              Puede revisar los expedientes en los que es beneficiario desde «Mis Expedientes».
            </p>
          )}
        </Alert>
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.75rem', marginTop: '1rem' }}>
          {isBeneficiario && (
            <Link to="/portal/expedientes" className="pj-btn pj-btn-primary">
              Ir a Mis Expedientes
            </Link>
          )}
          <Link to="/" className="pj-btn pj-btn-secondary">
            Volver al inicio
          </Link>
        </div>
      </div>
    )
  }

  // Caso 3: Personal autorizado con REPORTE_CONSULTAR
  return (
    <div>
      <div style={{ marginBottom: '2rem' }}>
        <h1 style={{ fontSize: '2rem', marginBottom: '0.5rem' }}>
          Consultar expedientes
        </h1>
        <p style={{ fontSize: '0.95rem', color: 'var(--pj-slate-light)' }}>
          Consulte los datos y el historial de un expediente judicial.
        </p>
      </div>

      {/* Buscador de expediente exclusivo para personal con REPORTE_CONSULTAR */}
      <div className="pj-card" style={{ marginBottom: '2rem' }}>
        <ExpedienteSearch
          onSearch={handleSearch}
          loading={loading}
          initialValue={urlExpedienteId ? urlExpedienteId.toString() : ''}
          allowNumeroSearch={canLookupByNumero}
        />
      </div>

      {loading && (
        <div>
          <div className="pj-card" style={{ marginBottom: '1.5rem' }}>
            <Skeleton height="32px" width="50%" style={{ marginBottom: '1rem' }} />
            <Skeleton height="20px" width="70%" style={{ marginBottom: '1.5rem' }} />
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(4, 1fr)', gap: '1rem' }}>
              <Skeleton height="40px" />
              <Skeleton height="40px" />
              <Skeleton height="40px" />
              <Skeleton height="40px" />
            </div>
          </div>
          <div className="pj-card">
            <Skeleton height="28px" width="40%" style={{ marginBottom: '1.5rem' }} />
            <Skeleton height="60px" style={{ marginBottom: '1rem' }} />
            <Skeleton height="60px" />
          </div>
        </div>
      )}

      {loading && (
        <p role="status" style={{ position: 'absolute', width: 1, height: 1, overflow: 'hidden', clip: 'rect(0 0 0 0)' }}>
          Consultando expediente...
        </p>
      )}

      {error && !loading && (
        <Alert variant="danger" title={error} style={{ marginBottom: '2rem' }}>
          {errorDetails && <p style={{ marginTop: '0.25rem' }}>{errorDetails}</p>}
        </Alert>
      )}

      {!loading && resumen && timeline && (
        <div>
          <ResumenCard resumen={resumen} />
          <TimelineView timeline={timeline} />
        </div>
      )}

      {!loading && !resumen && !error && (
        <div
          style={{
            textAlign: 'center',
            padding: '3rem 2rem',
            backgroundColor: 'var(--pj-sand-light)',
            border: '1px dashed var(--pj-border-strong)',
            borderRadius: 'var(--radius-md)',
          }}
        >
          <Info size={36} style={{ color: 'var(--pj-slate-muted)', margin: '0 auto 0.75rem' }} aria-hidden="true" />
          <h2 style={{ fontSize: '1.15rem', color: 'var(--pj-slate)' }}>
            Aún no ha consultado un expediente
          </h2>
          <p style={{ fontSize: '0.875rem', color: 'var(--pj-slate-muted)', marginTop: '0.35rem' }}>
            {canLookupByNumero
              ? 'Ingrese el número de expediente o su código interno en el buscador para ver sus datos y su historial.'
              : 'Ingrese el código interno del expediente en el buscador para ver sus datos y su historial.'}
          </p>
        </div>
      )}
    </div>
  )
}
