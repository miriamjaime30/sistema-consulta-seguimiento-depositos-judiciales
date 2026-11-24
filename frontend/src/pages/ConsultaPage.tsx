import React, { useState, useEffect } from 'react'
import { useSearchParams } from 'react-router-dom'
import { ExpedienteSearch } from '../components/judicial/ExpedienteSearch'
import { ResumenCard } from '../components/judicial/ResumenCard'
import { TimelineView } from '../components/judicial/TimelineView'
import { Alert } from '../components/common/Alert'
import { Skeleton } from '../components/common/Skeleton'
import { reportsService } from '../services/reports.service'
import { ExpedienteResumen, ExpedienteTimeline } from '../types/expediente.types'
import { ApiError } from '../types/api.types'
import { useAuth } from '../context/AuthContext'
import { ShieldAlert, Info } from 'lucide-react'

export const ConsultaPage: React.FC = () => {
  const [searchParams, setSearchParams] = useSearchParams()
  const initialId = searchParams.get('expedienteId') ? parseInt(searchParams.get('expedienteId')!, 10) : undefined

  const { isAuthenticated, hasAuthority } = useAuth()
  const [expedienteId, setExpedienteId] = useState<number | undefined>(initialId)
  const [resumen, setResumen] = useState<ExpedienteResumen | null>(null)
  const [timeline, setTimeline] = useState<ExpedienteTimeline | null>(null)
  const [loading, setLoading] = useState<boolean>(false)
  const [error, setError] = useState<string | null>(null)
  const [errorDetails, setErrorDetails] = useState<string | null>(null)

  const fetchExpedienteData = async (id: number) => {
    setLoading(true)
    setError(null)
    setErrorDetails(null)

    try {
      // Peticiones concurrentes en paralelo a los endpoints de reports-service
      const [resumenData, timelineData] = await Promise.all([
        reportsService.getResumen(id),
        reportsService.getTimeline(id),
      ])

      setResumen(resumenData)
      setTimeline(timelineData)
      setSearchParams({ expedienteId: id.toString() })
    } catch (err) {
      setResumen(null)
      setTimeline(null)

      if (err instanceof ApiError) {
        if (err.status === 404) {
          setError(`Historial no disponible para el expediente #${id}.`)
          setErrorDetails('No se encontraron registros causales o el expediente aún no ha sido indexado en reports-service.')
        } else if (err.status === 403) {
          setError('Acceso denegado (HTTP 403 Forbidden).')
          setErrorDetails('Se requiere el permiso judicial REPORTE_CONSULTAR para consultar este historial. Inicie sesión con una cuenta autorizada.')
        } else if (err.status === 400) {
          setError('Identificador de expediente inválido (HTTP 400 Bad Request).')
          setErrorDetails('El número de expediente debe ser un entero positivo mayor a cero.')
        } else if (err.status === 401) {
          setError('Sesión requerida o expirada (HTTP 401 Unauthorized).')
          setErrorDetails('Por favor inicie sesión para acceder a las proyecciones de reportes.')
        } else {
          setError(err.message || 'Error al consultar el expediente.')
        }
      } else {
        setError('Error de conexión con el servicio de reportes del API Gateway.')
      }
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    if (initialId && !isNaN(initialId) && initialId > 0) {
      fetchExpedienteData(initialId)
    }
  }, [initialId])

  const handleSearch = (id: number) => {
    setExpedienteId(id)
    fetchExpedienteData(id)
  }

  return (
    <div>
      <div style={{ marginBottom: '2rem' }}>
        <h1 style={{ fontSize: '2rem', marginBottom: '0.5rem' }}>
          Consulta y Trazabilidad de Causas Judiciales
        </h1>
        <p style={{ fontSize: '0.95rem', color: 'var(--pj-slate-light)' }}>
          Consulte la ficha procesal consolidada y la secuencia temporal cronológica de versiones causales.
        </p>
      </div>

      {/* Buscador de expediente */}
      <div className="pj-card" style={{ marginBottom: '2rem' }}>
        <ExpedienteSearch
          onSearch={handleSearch}
          loading={loading}
          initialValue={expedienteId ? expedienteId.toString() : ''}
        />
      </div>

      {/* Mensaje de advertencia de autenticación si no tiene permiso */}
      {isAuthenticated && !hasAuthority('REPORTE_CONSULTAR') && (
        <Alert variant="warning" style={{ marginBottom: '1.5rem' }} title="Privilegio Jurisdiccional Requerido">
          Su cuenta autenticada no posee la autorización <code>REPORTE_CONSULTAR</code>. Conforme a las reglas de seguridad institucional, los usuarios con rol exclusivamente administrativo no pueden consultar expedientes jurisdiccionales.
        </Alert>
      )}

      {/* Estado de carga con Skeleton */}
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

      {/* Estado de Error */}
      {error && !loading && (
        <Alert variant="danger" title={error} style={{ marginBottom: '2rem' }}>
          {errorDetails && <p style={{ marginTop: '0.25rem' }}>{errorDetails}</p>}
        </Alert>
      )}

      {/* Resultados de la consulta */}
      {!loading && resumen && timeline && (
        <div>
          <ResumenCard resumen={resumen} />
          <TimelineView timeline={timeline} />
        </div>
      )}

      {/* Estado inicial sin búsqueda */}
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
          <Info size={36} style={{ color: 'var(--pj-slate-muted)', margin: '0 auto 0.75rem' }} />
          <h3 style={{ fontSize: '1.15rem', color: 'var(--pj-slate)' }}>
            Ningún expediente seleccionado
          </h3>
          <p style={{ fontSize: '0.875rem', color: 'var(--pj-slate-muted)', marginTop: '0.35rem' }}>
            Ingrese un número o identificador de causa en el buscador superior para recuperar su historial.
          </p>
        </div>
      )}
    </div>
  )
}
