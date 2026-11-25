import React, { useId, useState } from 'react'
import { Alert } from '../common/Alert'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { Button } from '../common/Button'
import { Input } from '../common/Input'
import { ApiError } from '../../types/api.types'
import { judicialService } from '../../services/judicial.service'
import {
  extractSolicitudMotivo,
  SHA256_HEX_REGEX,
  type AsociacionBeneficiario,
  type SolicitudActuacion,
  type SolicitudCambio,
} from '../../types/expediente.types'
import { ConfirmActionDialog } from './ConfirmActionDialog'
import './judicial-workflows.css'

type QueryMode = 'expediente' | 'relacion' | 'historial'

export interface AsociacionesPanelProps {
  canConsult: boolean
  canRequestRevocation: boolean
  currentUserId?: string
}

const formatDateTime = (value?: string | null): string => {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('es-PE', {
    dateStyle: 'short',
    timeStyle: 'short',
  })
}

const parsePositiveInt = (raw: string): number | null => {
  const trimmed = raw.trim()
  if (!/^\d+$/.test(trimmed)) return null
  const num = Number(trimmed)
  return Number.isSafeInteger(num) && num > 0 ? num : null
}

/**
 * Panel de consulta de asociaciones beneficiario-expediente, trazabilidad
 * cuatro ojos y solicitud formal de revocación para personal judicial.
 */
export const AsociacionesPanel: React.FC<AsociacionesPanelProps> = ({
  canConsult,
  canRequestRevocation,
  currentUserId,
}) => {
  const searchFormHeadingId = useId()
  const modeExpId = useId()
  const modeRelId = useId()
  const modeHistId = useId()
  const tableCaptionId = useId()
  const revFormHeadingId = useId()
  const motivoId = useId()
  const motivoHintId = useId()
  const motivoErrId = useId()
  const subFormHeadingId = useId()
  const subRespId = useId()
  const subRespHintId = useId()
  const subRespErrId = useId()
  const subPresentaDocId = useId()

  const [mode, setMode] = useState<QueryMode>('expediente')
  const [expedienteIdInput, setExpedienteIdInput] = useState('')
  const [relacionIdInput, setRelacionIdInput] = useState('')
  const [beneficiarioIdInput, setBeneficiarioIdInput] = useState('')

  const [queryFieldError, setQueryFieldError] = useState<string | null>(null)
  const [loadingSearch, setLoadingSearch] = useState(false)
  const [hasSearched, setHasSearched] = useState(false)
  const [searchError, setSearchError] = useState<string | null>(null)
  const [asociaciones, setAsociaciones] = useState<AsociacionBeneficiario[]>([])

  // Trazabilidad por relación
  const [traceRelacionId, setTraceRelacionId] = useState<number | null>(null)
  const [traceSolicitudes, setTraceSolicitudes] = useState<SolicitudCambio[]>([])
  const [loadingTrace, setLoadingTrace] = useState(false)
  const [traceError, setTraceError] = useState<string | null>(null)

  // Solicitud de revocación cuatro ojos
  const [revTarget, setRevTarget] = useState<AsociacionBeneficiario | null>(null)
  const [revMotivo, setRevMotivo] = useState('')
  const [revMotivoTouched, setRevMotivoTouched] = useState(false)
  const [revHash, setRevHash] = useState('')
  const [revHashTouched, setRevHashTouched] = useState(false)
  const [confirmOpen, setConfirmOpen] = useState(false)
  const [submittingRev, setSubmittingRev] = useState(false)
  const [revError, setRevError] = useState<string | null>(null)
  const [revCreated, setRevCreated] = useState<SolicitudCambio | null>(null)
  // D1: solicitud bloqueante detectada al abrir formulario de revocación
  const [revBlockingSolicitud, setRevBlockingSolicitud] = useState<SolicitudCambio | null>(null)
  const [revBlockingLoading, setRevBlockingLoading] = useState(false)
  const [revBlockingError, setRevBlockingError] = useState<string | null>(null)

  // TASK-RBAC-07: Subsanación explícita de solicitud OBSERVADA (solo solicitante original)
  const [subTarget, setSubTarget] = useState<SolicitudCambio | null>(null)
  const [subRespuesta, setSubRespuesta] = useState('')
  const [subRespuestaTouched, setSubRespuestaTouched] = useState(false)
  const [subPresentaDoc, setSubPresentaDoc] = useState(false)
  const [subHash, setSubHash] = useState('')
  const [subHashTouched, setSubHashTouched] = useState(false)
  const [subConfirmOpen, setSubConfirmOpen] = useState(false)
  const [submittingSub, setSubmittingSub] = useState(false)
  const [subError, setSubError] = useState<string | null>(null)
  const [subSuccess, setSubSuccess] = useState<SolicitudCambio | null>(null)

  // Historial de actuaciones inmutable por solicitud
  const [actuacionesBySol, setActuacionesBySol] = useState<Record<number, SolicitudActuacion[]>>({})
  const [actuacionesLoadingId, setActuacionesLoadingId] = useState<number | null>(null)
  const [actuacionesErrorBySol, setActuacionesErrorBySol] = useState<Record<number, string>>({})

  const validateQueryInputs = (): { ok: true } | { ok: false; message: string } => {
    if (mode === 'expediente') {
      if (!parsePositiveInt(expedienteIdInput)) {
        return { ok: false, message: 'Ingrese un ID de expediente entero positivo.' }
      }
      return { ok: true }
    }
    if (mode === 'relacion') {
      if (!parsePositiveInt(relacionIdInput)) {
        return { ok: false, message: 'Ingrese un ID de asociación entero positivo.' }
      }
      return { ok: true }
    }
    if (!parsePositiveInt(beneficiarioIdInput) || !parsePositiveInt(expedienteIdInput)) {
      return {
        ok: false,
        message: 'Ingrese ID de beneficiario e ID de expediente enteros positivos.',
      }
    }
    return { ok: true }
  }

  const executeCurrentSearch = async () => {
    setLoadingSearch(true)
    setSearchError(null)
    try {
      let rows: AsociacionBeneficiario[] = []
      if (mode === 'expediente') {
        const expId = parsePositiveInt(expedienteIdInput)!
        rows = await judicialService.getAsociacionesByExpediente(expId)
      } else if (mode === 'relacion') {
        const relId = parsePositiveInt(relacionIdInput)!
        const one = await judicialService.getAsociacion(relId)
        rows = [one]
      } else {
        const benId = parsePositiveInt(beneficiarioIdInput)!
        const expId = parsePositiveInt(expedienteIdInput)!
        rows = await judicialService.getAsociacionHistorial(benId, expId)
      }
      setAsociaciones(rows)
      setHasSearched(true)
    } catch (err) {
      setAsociaciones([])
      setHasSearched(true)
      if (err instanceof ApiError) {
        if (err.status === 404) {
          setSearchError(err.message || 'No se encontraron asociaciones para el criterio indicado.')
        } else if (err.status === 403) {
          setSearchError(`Acceso denegado (403): ${err.message}`)
        } else {
          setSearchError(err.message)
        }
      } else {
        setSearchError('Error de conexión al consultar asociaciones en el servicio judicial.')
      }
    } finally {
      setLoadingSearch(false)
    }
  }

  const handleSearchSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    setQueryFieldError(null)
    const validation = validateQueryInputs()
    if (!validation.ok) {
      setQueryFieldError(validation.message)
      return
    }
    await executeCurrentSearch()
  }

  const loadTraceability = async (idRelacion: number) => {
    setTraceRelacionId(idRelacion)
    setLoadingTrace(true)
    setTraceError(null)
    try {
      const list = await judicialService.getSolicitudesByAsociacion(idRelacion)
      setTraceSolicitudes(list)
    } catch (err) {
      setTraceSolicitudes([])
      setTraceError(
        err instanceof ApiError
          ? err.message
          : 'No se pudo cargar el historial de solicitudes de la asociación.'
      )
    } finally {
      setLoadingTrace(false)
    }
  }

  const getMotivoError = (value: string): string | null => {
    const trimmed = value.trim()
    if (!trimmed) {
      return 'El motivo de revocación es obligatorio.'
    }
    if (trimmed.length > 500) {
      return 'El motivo no puede exceder los 500 caracteres.'
    }
    return null
  }

  const getHashError = (value: string, required = false): string | null => {
    const trimmed = value.trim()
    if (!trimmed) {
      return required
        ? 'El hash SHA-256 es obligatorio cuando se presenta un documento de sustento.'
        : null
    }
    if (!SHA256_HEX_REGEX.test(trimmed)) {
      return 'El hash SHA-256 debe tener exactamente 64 caracteres hexadecimales (0-9, a-f).'
    }
    return null
  }

  const getSubRespuestaError = (value: string): string | null => {
    const trimmed = value.trim()
    if (!trimmed) {
      return 'La respuesta a la observación es obligatoria.'
    }
    if (trimmed.length > 500) {
      return 'La respuesta a la observación no puede exceder los 500 caracteres.'
    }
    return null
  }

  const motivoValidationError = revMotivoTouched ? getMotivoError(revMotivo) : null
  const hashValidationError = revHashTouched ? getHashError(revHash) : null
  const subRespuestaError = subRespuestaTouched ? getSubRespuestaError(subRespuesta) : null
  const subHashError = subHashTouched ? getHashError(subHash, subPresentaDoc) : null

  const openSubsanacionForm = (sol: SolicitudCambio) => {
    setSubTarget(sol)
    setSubRespuesta('')
    setSubRespuestaTouched(false)
    setSubPresentaDoc(false)
    setSubHash('')
    setSubHashTouched(false)
    setSubError(null)
    setSubSuccess(null)
  }

  const handleSubsanacionFormSubmit = (e: React.FormEvent) => {
    e.preventDefault()
    setSubRespuestaTouched(true)
    setSubHashTouched(true)
    setSubError(null)

    const rErr = getSubRespuestaError(subRespuesta)
    const hErr = getHashError(subHash, subPresentaDoc)
    if (rErr || hErr) {
      return
    }
    setSubConfirmOpen(true)
  }

  const handleConfirmSubsanacion = async () => {
    if (!subTarget || subTarget.idRelacion == null) return
    setSubmittingSub(true)
    setSubError(null)
    try {
      const trimmedHash = subHash.trim()
      const updated = await judicialService.subsanarRevocacionAsociacion(
        subTarget.idRelacion,
        subTarget.idSolicitudCambio,
        {
          respuesta: subRespuesta.trim(),
          presentaDocumento: subPresentaDoc,
          ...(trimmedHash ? { documentoHashSha256: trimmedHash } : {}),
        }
      )
      setSubConfirmOpen(false)
      setSubSuccess(updated)
      setSubTarget(null)
      setSubRespuesta('')
      setSubPresentaDoc(false)
      setSubHash('')
      setSubRespuestaTouched(false)
      setSubHashTouched(false)
      setRevBlockingSolicitud(updated)

      await loadTraceability(updated.idRelacion ?? subTarget.idRelacion)
      if (hasSearched && validateQueryInputs().ok) {
        await executeCurrentSearch()
      }
    } catch (err) {
      setSubConfirmOpen(false)
      if (err instanceof ApiError && err.status === 409 && subTarget?.idRelacion != null) {
        try {
          await loadTraceability(subTarget.idRelacion)
        } catch {
          // Si falla la consulta secundaria de trazabilidad, se mantiene el mensaje principal de conflicto
        }
      }
      setSubError(
        err instanceof ApiError
          ? (err.problemDetails?.detail || err.message)
          : 'No se pudo subsanar la solicitud de revocación en el servicio judicial.'
      )
    } finally {
      setSubmittingSub(false)
    }
  }

  const loadActuacionesForSolicitud = async (idSolicitud: number) => {
    setActuacionesLoadingId(idSolicitud)
    setActuacionesErrorBySol((prev) => {
      const next = { ...prev }
      delete next[idSolicitud]
      return next
    })
    try {
      const items = await judicialService.getActuacionesSolicitud(idSolicitud)
      setActuacionesBySol((prev) => ({ ...prev, [idSolicitud]: items }))
    } catch (err) {
      setActuacionesErrorBySol((prev) => ({
        ...prev,
        [idSolicitud]:
          err instanceof ApiError
            ? err.message
            : 'No se pudo cargar el historial de actuaciones de la solicitud.',
      }))
    } finally {
      setActuacionesLoadingId(null)
    }
  }

  /**
   * D1: Al abrir el formulario de revocación, consultar el historial de solicitudes de la
   * asociación para detectar si ya existe una solicitud PENDIENTE u OBSERVADA que bloquearía
   * la creación de una nueva. Muestra advertencia sin ocultar el formulario.
   */
  const openRevocationForm = async (asoc: AsociacionBeneficiario) => {
    setRevTarget(asoc)
    setRevMotivo('')
    setRevMotivoTouched(false)
    setRevHash('')
    setRevHashTouched(false)
    setRevError(null)
    setRevCreated(null)
    setRevBlockingSolicitud(null)
    setRevBlockingError(null)
    setRevBlockingLoading(true)
    try {
      const solicitudes = await judicialService.getSolicitudesByAsociacion(asoc.idRelacion)
      const bloqueante = solicitudes.find(
        (s) => s.estadoSolicitud === 'OBSERVADA' || s.estadoSolicitud === 'PENDIENTE'
      )
      setRevBlockingSolicitud(bloqueante ?? null)
      setTraceError(null)
      setTraceRelacionId(asoc.idRelacion)
      setTraceSolicitudes(solicitudes)
    } catch (err) {
      setRevBlockingSolicitud(null)
      setRevBlockingError(
        err instanceof ApiError
          ? `No se pudo verificar el historial de solicitudes (${err.message}). Si existe una solicitud abierta, el servidor rechazará duplicados (HTTP 409).`
          : 'No se pudo verificar el historial de solicitudes de la asociación. Si existe una solicitud abierta, el servidor rechazará duplicados (HTTP 409).'
      )
    } finally {
      setRevBlockingLoading(false)
    }
  }

  const handleRevocationFormSubmit = (e: React.FormEvent) => {
    e.preventDefault()
    setRevMotivoTouched(true)
    setRevHashTouched(true)
    setRevError(null)

    const mErr = getMotivoError(revMotivo)
    const hErr = getHashError(revHash)
    if (mErr || hErr) {
      return
    }
    setConfirmOpen(true)
  }

  const handleConfirmRevocation = async () => {
    if (!revTarget) return
    setSubmittingRev(true)
    setRevError(null)
    try {
      const trimmedHash = revHash.trim()
      const created = await judicialService.solicitarRevocacionAsociacion(revTarget.idRelacion, {
        motivo: revMotivo.trim(),
        ...(trimmedHash ? { documentoHashSha256: trimmedHash } : {}),
      })
      setConfirmOpen(false)
      setRevCreated(created)
      setRevTarget(null)
      setRevMotivo('')
      setRevHash('')
      setRevMotivoTouched(false)
      setRevHashTouched(false)

      // Refrescar trazabilidad y consulta real manteniendo estado backend sin mutar manualmente a REVOCADO
      await loadTraceability(created.idRelacion ?? revTarget.idRelacion)
      if (hasSearched && validateQueryInputs().ok) {
        await executeCurrentSearch()
      }
    } catch (err) {
      setConfirmOpen(false)
      if (err instanceof ApiError && err.status === 409) {
        // D1: 409 puede provenir de solicitud PENDIENTE u OBSERVADA ya existente; refrescar trazabilidad
        let bloqueanteDetectada: SolicitudCambio | null = revBlockingSolicitud
        try {
          const solicitudes = await judicialService.getSolicitudesByAsociacion(revTarget.idRelacion)
          const bloqueante = solicitudes.find(
            (s) => s.estadoSolicitud === 'OBSERVADA' || s.estadoSolicitud === 'PENDIENTE'
          )
          bloqueanteDetectada = bloqueante ?? null
          setRevBlockingSolicitud(bloqueanteDetectada)
          setRevBlockingError(null)
          setTraceError(null)
          setTraceSolicitudes(solicitudes)
          setTraceRelacionId(revTarget.idRelacion)
        } catch {
          // Si falla el refresco secundario, el mensaje de error principal se muestra igualmente
        }
        const serverDetail = (err.message || 'Conflicto de solicitud abierta (HTTP 409)').replace(/\.+$/, '')
        const bloqueDetails = bloqueanteDetectada
          ? ` Se encontró la solicitud #${bloqueanteDetectada.idSolicitudCambio} en estado ${bloqueanteDetectada.estadoSolicitud}.`
          : ''
        const nextStep =
          bloqueanteDetectada?.estadoSolicitud === 'OBSERVADA'
            ? ' Debe atenderse o resolverse la observación existente antes de iniciar otra solicitud de revocación.'
            : ' Debe esperarse a que el validador resuelva la solicitud existente antes de iniciar otra.'
        setRevError(`${serverDetail}.${bloqueDetails}${nextStep}`)
      } else {
        setRevError(
          err instanceof ApiError
            ? err.message
            : 'No se pudo registrar la solicitud de revocación en el servicio judicial.'
        )
      }
    } finally {
      setSubmittingRev(false)
    }
  }

  if (!canConsult) {
    return (
      <Alert variant="danger">
        No cuenta con la autoridad <strong>ASOCIACION_CONSULTAR</strong> requerida para consultar asociaciones
        beneficiario-expediente.
      </Alert>
    )
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '1.25rem' }}>
      <section className="pj-card" aria-labelledby={searchFormHeadingId}>
        <h2
          id={searchFormHeadingId}
          style={{ margin: '0 0 0.5rem 0', fontSize: '1.1rem', color: 'var(--pj-crimson)' }}
        >
          Consulta de Asociaciones Beneficiario-Expediente
        </h2>
        <p style={{ margin: '0 0 1rem 0', fontSize: '0.86rem', color: 'var(--pj-slate)', lineHeight: 1.5 }}>
          El backend exige filtrar por ID de expediente, ID de relación o dupla beneficiario + expediente (no
          existe listado global sin filtros).
          {!canRequestRevocation && ' Modo de solo lectura según sus autoridades vigentes.'}
        </p>

        <search>
          <form onSubmit={handleSearchSubmit} noValidate aria-labelledby={searchFormHeadingId}>
            <fieldset className="pj-fieldset-modes">
              <legend>Criterio de consulta</legend>
              <div className="pj-radio-group">
                <div className="pj-radio-option">
                  <input
                    id={modeExpId}
                    type="radio"
                    name="asocQueryMode"
                    value="expediente"
                    checked={mode === 'expediente'}
                    onChange={() => {
                      setMode('expediente')
                      setQueryFieldError(null)
                    }}
                  />
                  <label htmlFor={modeExpId}>Por ID de Expediente</label>
                </div>
                <div className="pj-radio-option">
                  <input
                    id={modeRelId}
                    type="radio"
                    name="asocQueryMode"
                    value="relacion"
                    checked={mode === 'relacion'}
                    onChange={() => {
                      setMode('relacion')
                      setQueryFieldError(null)
                    }}
                  />
                  <label htmlFor={modeRelId}>Por ID de Asociación</label>
                </div>
                <div className="pj-radio-option">
                  <input
                    id={modeHistId}
                    type="radio"
                    name="asocQueryMode"
                    value="historial"
                    checked={mode === 'historial'}
                    onChange={() => {
                      setMode('historial')
                      setQueryFieldError(null)
                    }}
                  />
                  <label htmlFor={modeHistId}>Historial (Beneficiario + Expediente)</label>
                </div>
              </div>
            </fieldset>

            <div
              style={{
                display: 'grid',
                gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))',
                gap: '0.875rem',
                alignItems: 'end',
              }}
            >
              {(mode === 'expediente' || mode === 'historial') && (
                <Input
                  label="ID de Expediente"
                  name="idExpedienteQuery"
                  type="text"
                  inputMode="numeric"
                  placeholder="Ej. 20"
                  required
                  value={expedienteIdInput}
                  onChange={(e) => {
                    setExpedienteIdInput(e.target.value)
                    if (queryFieldError) setQueryFieldError(null)
                  }}
                />
              )}

              {mode === 'relacion' && (
                <Input
                  label="ID de Asociación (Relación)"
                  name="idRelacionQuery"
                  type="text"
                  inputMode="numeric"
                  placeholder="Ej. 5"
                  required
                  value={relacionIdInput}
                  onChange={(e) => {
                    setRelacionIdInput(e.target.value)
                    if (queryFieldError) setQueryFieldError(null)
                  }}
                />
              )}

              {mode === 'historial' && (
                <Input
                  label="ID de Beneficiario"
                  name="idBeneficiarioQuery"
                  type="text"
                  inputMode="numeric"
                  placeholder="Ej. 2"
                  required
                  value={beneficiarioIdInput}
                  onChange={(e) => {
                    setBeneficiarioIdInput(e.target.value)
                    if (queryFieldError) setQueryFieldError(null)
                  }}
                />
              )}

              <div style={{ marginBottom: '1.25rem' }}>
                <Button type="submit" variant="primary" loading={loadingSearch}>
                  Consultar asociaciones
                </Button>
              </div>
            </div>
          </form>
        </search>

        {queryFieldError && (
          <div style={{ marginTop: '0.85rem' }}>
            <Alert variant="warning">{queryFieldError}</Alert>
          </div>
        )}

        {searchError && (
          <div style={{ marginTop: '0.85rem' }}>
            <Alert variant="danger">{searchError}</Alert>
          </div>
        )}
      </section>

      {revCreated && (
        <Alert variant="success" title={`Solicitud cuatro ojos #${revCreated.idSolicitudCambio} registrada`}>
          La solicitud de revocación para la asociación <strong>#{revCreated.idRelacion}</strong> quedó en
          estado <strong>{revCreated.estadoSolicitud}</strong> ({formatDateTime(revCreated.fechaRegistro)}). La
          asociación permanece <strong>ACTIVO</strong> hasta que un validador distinto la apruebe.
        </Alert>
      )}

      {revError && (
        <Alert variant="danger" title="No se pudo registrar la solicitud de revocación">
          {revError}
        </Alert>
      )}

      {subSuccess && (
        <Alert variant="success" title={`Subsanación enviada — Solicitud #${subSuccess.idSolicitudCambio}`}>
          La solicitud <strong>#{subSuccess.idSolicitudCambio}</strong> regresó a estado{' '}
          <strong>{subSuccess.estadoSolicitud}</strong> (ronda #{subSuccess.rondaRevision ?? 2}). La
          asociación permanece <strong>ACTIVO</strong> hasta que un validador distinto al observador la
          apruebe.
        </Alert>
      )}

      {subError && (
        <Alert variant="danger" title="No se pudo subsanar la solicitud">
          {subError}
        </Alert>
      )}

      {hasSearched && !loadingSearch && !searchError && asociaciones.length === 0 && (
        <section className="pj-card">
          <Alert variant="info">
            No se encontraron asociaciones registradas para el criterio seleccionado.
          </Alert>
        </section>
      )}

      {asociaciones.length > 0 && (
        <section className="pj-card" style={{ padding: 0, overflow: 'hidden' }}>
          <div
            tabIndex={0}
            role="region"
            aria-labelledby={tableCaptionId}
            className="pj-responsive-table-wrap"
          >
            <table className="pj-responsive-table">
              <caption id={tableCaptionId}>
                Asociaciones encontradas ({asociaciones.length})
              </caption>
              <thead>
                <tr>
                  <th scope="col">ID Relación</th>
                  <th scope="col">Expediente / Beneficiario</th>
                  <th scope="col">Relación</th>
                  <th scope="col">Estado</th>
                  <th scope="col">Vigencia y Motivo</th>
                  <th scope="col">Trazabilidad</th>
                  <th scope="col">Acciones</th>
                </tr>
              </thead>
              <tbody>
                {asociaciones.map((item) => {
                  const canRequestItem = canRequestRevocation && item.estadoAsociacion === 'ACTIVO'
                  return (
                    <tr key={item.idRelacion}>
                      <th scope="row">#{item.idRelacion}</th>
                      <td data-label="Expediente / Beneficiario">
                        <div>
                          <div>Exp. #{item.idExpediente}</div>
                          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate)' }}>
                            Benef. #{item.idBeneficiario}
                          </div>
                        </div>
                      </td>
                      <td data-label="Relación">{item.relacionExpediente || '—'}</td>
                      <td data-label="Estado">
                        <div style={{ display: 'flex', flexDirection: 'column', gap: '0.25rem', alignItems: 'flex-start' }}>
                          <Badge variant={mapEstadoToBadgeVariant(item.estadoAsociacion)}>
                            {item.estadoAsociacion}
                          </Badge>
                          <span style={{ fontSize: '0.78rem', color: 'var(--pj-slate)' }}>
                            {item.autorizado ? 'Autorizado: Sí' : 'Autorizado: No'}
                          </span>
                        </div>
                      </td>
                      <td data-label="Vigencia y Motivo">
                        <div style={{ fontSize: '0.8rem', lineHeight: 1.45 }}>
                          <div>Inicio: {formatDateTime(item.fechaInicio)}</div>
                          {item.fechaFin && <div>Fin: {formatDateTime(item.fechaFin)}</div>}
                          {item.motivoDesvinculacion && (
                            <div style={{ marginTop: '0.25rem', color: 'var(--pj-slate-dark)' }}>
                              Motivo: {item.motivoDesvinculacion}
                            </div>
                          )}
                        </div>
                      </td>
                      <td data-label="Trazabilidad">
                        <div style={{ fontSize: '0.78rem', lineHeight: 1.4 }}>
                          <div>
                            Registra:{' '}
                            <span className="pj-mono-id">{item.idUsuarioRegistra || '—'}</span>
                          </div>
                          {item.idUsuarioRevoca && (
                            <div>
                              Revoca:{' '}
                              <span className="pj-mono-id">{item.idUsuarioRevoca}</span>
                            </div>
                          )}
                          {item.idSolicitudRevocacion != null && (
                            <div>Solicitud #{item.idSolicitudRevocacion}</div>
                          )}
                        </div>
                      </td>
                      <td data-label="Acciones">
                        <div className="pj-action-row">
                          <Button
                            type="button"
                            variant="outline"
                            size="sm"
                            aria-label={`Ver trazabilidad cuatro ojos de asociación #${item.idRelacion}`}
                            onClick={() => void loadTraceability(item.idRelacion)}
                          >
                            Ver trazabilidad
                          </Button>
                          {canRequestItem && (
                            <Button
                              type="button"
                              variant="primary"
                              size="sm"
                              aria-label={`Solicitar revocación de asociación #${item.idRelacion}`}
                              onClick={() => void openRevocationForm(item)}
                            >
                              Solicitar revocación
                            </Button>
                          )}
                        </div>
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        </section>
      )}

      {revTarget && canRequestRevocation && (
        <section className="pj-card" aria-labelledby={revFormHeadingId}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '1rem', marginBottom: '0.75rem' }}>
            <h3
              id={revFormHeadingId}
              style={{ margin: 0, fontSize: '1rem', color: 'var(--pj-crimson)' }}
            >
              Solicitar revocación cuatro ojos — Asociación #{revTarget.idRelacion}
            </h3>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => setRevTarget(null)}
            >
              Cerrar formulario
            </Button>
          </div>

          <p style={{ margin: '0 0 1rem 0', fontSize: '0.85rem', color: 'var(--pj-slate)', lineHeight: 1.5 }}>
            Expediente #{revTarget.idExpediente} · Beneficiario #{revTarget.idBeneficiario} · Estado actual:{' '}
            <strong>{revTarget.estadoAsociacion}</strong>. La revocación requiere aprobación posterior de un
            validador distinto (principio de cuatro ojos).
          </p>

          {/* D1: Advertencia de solicitud bloqueante (PENDIENTE u OBSERVADA) */}
          {revBlockingLoading && (
            <p role="status" style={{ fontSize: '0.85rem', color: 'var(--pj-slate)', marginBottom: '0.75rem' }}>
              Verificando solicitudes existentes…
            </p>
          )}
          {!revBlockingLoading && revBlockingError && (
            <div style={{ marginBottom: '1rem' }}>
              <Alert variant="warning" title="No se pudo verificar el historial de solicitudes">
                {revBlockingError}
              </Alert>
            </div>
          )}
          {!revBlockingLoading && revBlockingSolicitud && (
            <div style={{ marginBottom: '1rem' }}>
              <Alert
                variant="warning"
                title={`Solicitud ${revBlockingSolicitud.estadoSolicitud} existente — Asociación #${revTarget.idRelacion}`}
              >
                Ya existe la solicitud{' '}
                <strong>#{revBlockingSolicitud.idSolicitudCambio}</strong> en estado{' '}
                <strong>{revBlockingSolicitud.estadoSolicitud}</strong>.{' '}
                {revBlockingSolicitud.estadoSolicitud === 'OBSERVADA' ? (
                  <>
                    {revBlockingSolicitud.motivoObservacion && (
                      <>
                        Observación del validador:{' '}
                        <strong>{revBlockingSolicitud.motivoObservacion}</strong>.{' '}
                      </>
                    )}
                    Debe atenderse o resolverse esta observación antes de iniciar otra solicitud de
                    revocación. Mientras permanezca en estado <strong>OBSERVADA</strong>, el sistema
                    impide crear una nueva solicitud (HTTP 409).
                  </>
                ) : (
                  <>
                    Esta solicitud está pendiente de validación cuatro ojos. No es posible registrar
                    otra solicitud hasta que sea resuelta (HTTP 409).
                  </>
                )}
              </Alert>
            </div>
          )}

          <form onSubmit={handleRevocationFormSubmit} noValidate aria-labelledby={revFormHeadingId}>
            <div style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
              <div className="pj-field-stack">
                <label htmlFor={motivoId} className="pj-field-label">
                  Motivo de la revocación <span aria-hidden="true">*</span>
                </label>
                <p id={motivoHintId} className="pj-field-hint">
                  Obligatorio (máximo 500 caracteres). Explique la resolución o sustento judicial.
                </p>
                <textarea
                  id={motivoId}
                  name="motivo"
                  className={`pj-textarea ${motivoValidationError ? 'pj-control-invalid' : ''}`}
                  required
                  maxLength={500}
                  value={revMotivo}
                  aria-invalid={motivoValidationError ? 'true' : 'false'}
                  aria-describedby={
                    motivoValidationError ? `${motivoHintId} ${motivoErrId}` : motivoHintId
                  }
                  onChange={(e) => {
                    setRevMotivo(e.target.value)
                  }}
                  onBlur={() => setRevMotivoTouched(true)}
                />
                <div style={{ display: 'flex', justifyContent: 'space-between', gap: '0.5rem' }}>
                  {motivoValidationError ? (
                    <p id={motivoErrId} className="pj-field-error">
                      {motivoValidationError}
                    </p>
                  ) : (
                    <span />
                  )}
                  <span style={{ fontSize: '0.78rem', color: 'var(--pj-slate)' }}>
                    {revMotivo.trim().length}/500
                  </span>
                </div>
              </div>

              <Input
                label="Hash SHA-256 del documento sustento (opcional)"
                name="documentoHashSha256"
                type="text"
                placeholder="64 caracteres hexadecimales (ej. a3b2...)"
                helperText="Opcional. Si adjunta referencia documental, debe contener exactamente 64 dígitos hexadecimales."
                error={hashValidationError ?? undefined}
                value={revHash}
                onChange={(e) => setRevHash(e.target.value)}
                onBlur={() => setRevHashTouched(true)}
              />

              <div className="pj-action-row">
                <Button type="submit" variant="primary">
                  Revisar y enviar solicitud
                </Button>
                <Button type="button" variant="outline" onClick={() => setRevTarget(null)}>
                  Descartar formulario
                </Button>
              </div>
            </div>
          </form>
        </section>
      )}

      {subTarget && canRequestRevocation && (
        <section className="pj-card" aria-labelledby={subFormHeadingId}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '1rem', marginBottom: '0.75rem' }}>
            <h3
              id={subFormHeadingId}
              style={{ margin: 0, fontSize: '1rem', color: 'var(--pj-crimson)' }}
            >
              Subsanar y reenviar — Solicitud #{subTarget.idSolicitudCambio}
            </h3>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => setSubTarget(null)}
            >
              Cerrar subsanación
            </Button>
          </div>

          <div style={{ marginBottom: '0.9rem', fontSize: '0.85rem', color: 'var(--pj-slate-dark)', lineHeight: 1.5 }}>
            <div>
              <strong>Estado actual:</strong> {subTarget.estadoSolicitud} ·{' '}
              <strong>Ronda:</strong> #{subTarget.rondaRevision ?? 1}
            </div>
            {subTarget.motivoObservacion && (
              <div style={{ marginTop: '0.25rem' }}>
                <strong>Motivo de observación:</strong> {subTarget.motivoObservacion}
              </div>
            )}
          </div>

          <form onSubmit={handleSubsanacionFormSubmit} noValidate aria-labelledby={subFormHeadingId}>
            <div style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
              <div className="pj-field-stack">
                <label htmlFor={subRespId} className="pj-field-label">
                  Respuesta a la observación <span aria-hidden="true">*</span>
                </label>
                <p id={subRespHintId} className="pj-field-hint">
                  Obligatorio (máximo 500 caracteres). Explique cómo atiende lo observado para devolver la solicitud a validación.
                </p>
                <textarea
                  id={subRespId}
                  name="respuestaSubsanacion"
                  className={`pj-textarea ${subRespuestaError ? 'pj-control-invalid' : ''}`}
                  required
                  maxLength={500}
                  value={subRespuesta}
                  aria-invalid={subRespuestaError ? 'true' : 'false'}
                  aria-describedby={subRespuestaError ? `${subRespHintId} ${subRespErrId}` : subRespHintId}
                  onChange={(e) => setSubRespuesta(e.target.value)}
                  onBlur={() => setSubRespuestaTouched(true)}
                />
                <div style={{ display: 'flex', justifyContent: 'space-between', gap: '0.5rem' }}>
                  {subRespuestaError ? (
                    <p id={subRespErrId} className="pj-field-error">
                      {subRespuestaError}
                    </p>
                  ) : (
                    <span />
                  )}
                  <span style={{ fontSize: '0.78rem', color: 'var(--pj-slate)' }}>
                    {subRespuesta.trim().length}/500
                  </span>
                </div>
              </div>

              <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
                <input
                  id={subPresentaDocId}
                  type="checkbox"
                  checked={subPresentaDoc}
                  onChange={(e) => setSubPresentaDoc(e.target.checked)}
                  style={{ width: '1rem', height: '1rem', accentColor: 'var(--pj-crimson, #8b1d24)' }}
                />
                <label htmlFor={subPresentaDocId} style={{ fontSize: '0.875rem', fontWeight: 500 }}>
                  Presenta nuevo documento de sustento (exige hash SHA-256)
                </label>
              </div>

              <Input
                label={
                  subPresentaDoc
                    ? 'Hash SHA-256 del documento sustento *'
                    : 'Hash SHA-256 del documento sustento (opcional)'
                }
                name="subsanacionDocumentoHashSha256"
                type="text"
                placeholder="64 caracteres hexadecimales (ej. a3b2...)"
                helperText={
                  subPresentaDoc
                    ? 'Obligatorio cuando presenta documento de sustento: exactamente 64 dígitos hexadecimales.'
                    : 'Opcional si no adjunta nuevo documento. Si lo ingresa, debe tener 64 dígitos hexadecimales.'
                }
                error={subHashError ?? undefined}
                required={subPresentaDoc}
                value={subHash}
                onChange={(e) => setSubHash(e.target.value)}
                onBlur={() => setSubHashTouched(true)}
              />

              <div className="pj-action-row">
                <Button type="submit" variant="primary">
                  Revisar y reenviar subsanación
                </Button>
                <Button type="button" variant="outline" onClick={() => setSubTarget(null)}>
                  Cancelar subsanación
                </Button>
              </div>
            </div>
          </form>
        </section>
      )}

      {traceRelacionId !== null && (
        <section className="pj-card" aria-label={`Historial de solicitudes de la asociación ${traceRelacionId}`}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '1rem', marginBottom: '0.75rem' }}>
            <h3 style={{ margin: 0, fontSize: '1rem', color: 'var(--pj-slate-dark)' }}>
              Trazabilidad de Solicitudes — Asociación #{traceRelacionId}
            </h3>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => setTraceRelacionId(null)}
            >
              Ocultar trazabilidad
            </Button>
          </div>

          {loadingTrace && <p role="status">Cargando solicitudes de la asociación…</p>}
          {traceError && <Alert variant="danger">{traceError}</Alert>}
          {!loadingTrace && !traceError && traceSolicitudes.length === 0 && (
            <Alert variant="info">
              Esta asociación aún no registra solicitudes cuatro ojos de revocación.
            </Alert>
          )}
          {!loadingTrace && !traceError && traceSolicitudes.length > 0 && (
            <div style={{ display: 'flex', flexDirection: 'column', gap: '0.75rem' }}>
              {traceSolicitudes.map((sol) => {
                const isOriginalRequester = Boolean(
                  currentUserId && sol.idUsuarioRegistra && sol.idUsuarioRegistra === currentUserId
                )
                const canSubsanarSol =
                  canRequestRevocation &&
                  sol.tipoCambio === 'REVOCACION_ASOCIACION' &&
                  sol.estadoSolicitud === 'OBSERVADA' &&
                  isOriginalRequester
                const acts = actuacionesBySol[sol.idSolicitudCambio]
                const actsErr = actuacionesErrorBySol[sol.idSolicitudCambio]
                const rechazoTexto =
                  sol.motivoResolucion ??
                  (sol.estadoSolicitud === 'RECHAZADA' ? sol.motivoObservacion : null)
                return (
                  <div
                    key={sol.idSolicitudCambio}
                    style={{
                      padding: '0.85rem 1rem',
                      border: '1px solid var(--pj-border)',
                      borderRadius: '6px',
                      background: 'var(--pj-ivory)',
                    }}
                  >
                    <div style={{ display: 'flex', justifyContent: 'space-between', flexWrap: 'wrap', gap: '0.5rem', marginBottom: '0.45rem' }}>
                      <strong>
                        Solicitud #{sol.idSolicitudCambio} · {sol.tipoCambio}
                        {sol.rondaRevision != null ? ` · Ronda #${sol.rondaRevision}` : ''}
                      </strong>
                      <Badge variant={mapEstadoToBadgeVariant(sol.estadoSolicitud)}>
                        {sol.estadoSolicitud}
                      </Badge>
                    </div>
                    <div style={{ fontSize: '0.84rem', lineHeight: 1.5, color: 'var(--pj-slate-dark)' }}>
                      <div>
                        <strong>Motivo propuesto:</strong> {extractSolicitudMotivo(sol.datosPropuestos) || '—'}
                      </div>
                      {sol.motivoObservacion &&
                        (sol.estadoSolicitud !== 'RECHAZADA' || Boolean(sol.motivoResolucion) || Boolean(sol.idUsuarioObserva)) && (
                        <div>
                          <strong>Observación del validador:</strong> {sol.motivoObservacion}
                        </div>
                      )}
                      {sol.respuestaSubsanacion && (
                        <div>
                          <strong>Respuesta de subsanación:</strong> {sol.respuestaSubsanacion}
                          {sol.fechaSubsanacion ? ` (${formatDateTime(sol.fechaSubsanacion)})` : ''}
                        </div>
                      )}
                      {sol.documentoSubsanacionHashSha256 && (
                        <div style={{ fontSize: '0.78rem' }}>
                          <strong>Hash SHA-256 subsanación:</strong>{' '}
                          <span className="pj-mono-id">{sol.documentoSubsanacionHashSha256}</span>
                        </div>
                      )}
                      {rechazoTexto && sol.estadoSolicitud === 'RECHAZADA' && (
                        <div>
                          <strong>Motivo de rechazo del validador:</strong> {rechazoTexto}
                        </div>
                      )}
                      <div style={{ marginTop: '0.3rem', fontSize: '0.8rem', color: 'var(--pj-slate)' }}>
                        Solicitante (UUID): <span className="pj-mono-id">{sol.idUsuarioRegistra}</span> ·{' '}
                        Registro: {formatDateTime(sol.fechaRegistro)}
                        {sol.idUsuarioObserva && (
                          <>
                            {' '}
                            · Observado por (UUID): <span className="pj-mono-id">{sol.idUsuarioObserva}</span>
                            {sol.fechaObservacion ? ` (${formatDateTime(sol.fechaObservacion)})` : ''}
                          </>
                        )}
                        {sol.idUsuarioValida && (
                          <>
                            {' '}
                            ·{' '}
                            {sol.estadoSolicitud === 'APROBADA' || sol.estadoSolicitud === 'RECHAZADA'
                              ? 'Validador final (UUID): '
                              : 'Última actuación validadora (UUID): '}
                            <span className="pj-mono-id">{sol.idUsuarioValida}</span>
                            {' '}·{' '}
                            {sol.estadoSolicitud === 'APROBADA' || sol.estadoSolicitud === 'RECHAZADA'
                              ? 'Resolución final: '
                              : 'Fecha última actuación: '}
                            {formatDateTime(sol.fechaValidacion)}
                          </>
                        )}
                      </div>

                      {canRequestRevocation &&
                        sol.estadoSolicitud === 'OBSERVADA' &&
                        sol.tipoCambio === 'REVOCACION_ASOCIACION' &&
                        !isOriginalRequester && (
                          <p style={{ margin: '0.45rem 0 0 0', fontSize: '0.8rem', color: 'var(--pj-warning)' }}>
                            Únicamente el solicitante original (<span className="pj-mono-id">{sol.idUsuarioRegistra}</span>) puede subsanar esta observación.
                          </p>
                        )}

                      <div className="pj-action-row" style={{ marginTop: '0.6rem' }}>
                        {canSubsanarSol && (
                          <Button
                            type="button"
                            variant="primary"
                            size="sm"
                            aria-label={`Subsanar solicitud #${sol.idSolicitudCambio}`}
                            onClick={() => openSubsanacionForm(sol)}
                          >
                            Subsanar y reenviar
                          </Button>
                        )}
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          loading={actuacionesLoadingId === sol.idSolicitudCambio}
                          aria-label={`Ver actuaciones de solicitud #${sol.idSolicitudCambio}`}
                          onClick={() => void loadActuacionesForSolicitud(sol.idSolicitudCambio)}
                        >
                          Ver historial de actuaciones
                        </Button>
                      </div>

                      {actsErr && (
                        <p style={{ margin: '0.4rem 0 0 0', fontSize: '0.8rem', color: 'var(--pj-danger)' }}>
                          {actsErr}
                        </p>
                      )}
                      {acts && (
                        <div style={{ marginTop: '0.6rem', paddingTop: '0.5rem', borderTop: '1px dashed var(--pj-border)' }}>
                          <strong style={{ fontSize: '0.8rem' }}>Historial inmutable de actuaciones ({acts.length})</strong>
                          {acts.length === 0 ? (
                            <p style={{ margin: '0.25rem 0 0 0', fontSize: '0.78rem', color: 'var(--pj-slate)' }}>
                              Sin actuaciones registradas en auditoría.
                            </p>
                          ) : (
                            <ul style={{ margin: '0.35rem 0 0 0', paddingLeft: '1.1rem', fontSize: '0.78rem' }}>
                              {acts.map((act) => (
                                <li key={act.idActuacion}>
                                  <strong>{act.accion}</strong> ({act.estadoAnterior ?? '—'} → {act.estadoNuevo ?? '—'}) ·{' '}
                                  Usuario: <span className="pj-mono-id">{act.idUsuario}</span> ·{' '}
                                  {formatDateTime(act.fechaActuacion)}
                                  {act.motivoObservacion ? ` · Obs: ${act.motivoObservacion}` : ''}
                                  {act.respuestaSubsanacion ? ` · Subsanación: ${act.respuestaSubsanacion}` : ''}
                                  {act.motivoResolucion ? ` · Resolución: ${act.motivoResolucion}` : ''}
                                </li>
                              ))}
                            </ul>
                          )}
                        </div>
                      )}
                    </div>
                  </div>
                )
              })}
            </div>
          )}
        </section>
      )}

      <ConfirmActionDialog
        open={confirmOpen && revTarget !== null}
        title="Confirmar solicitud de revocación cuatro ojos"
        description="¿Confirma el envío de esta solicitud de revocación para revisión por un validador independiente?"
        summaryItems={
          revTarget
            ? [
              { label: 'ID Relación', value: `#${revTarget.idRelacion}` },
              { label: 'ID Expediente', value: `#${revTarget.idExpediente}` },
              { label: 'ID Beneficiario', value: `#${revTarget.idBeneficiario}` },
              { label: 'Motivo', value: revMotivo.trim() },
              ...(revHash.trim() ? [{ label: 'Hash SHA-256', value: revHash.trim() }] : []),
            ]
            : []
        }
        consequenceNotice="Importante: La asociación seguirá en estado ACTIVO mientras la solicitud figure como PENDIENTE. Un usuario distinto con facultad de validación deberá aprobarla."
        confirmLabel="Confirmar solicitud"
        tone="primary"
        loading={submittingRev}
        onConfirm={() => void handleConfirmRevocation()}
        onCancel={() => setConfirmOpen(false)}
      />

      <ConfirmActionDialog
        open={subConfirmOpen && subTarget !== null}
        title={`Confirmar subsanación — Solicitud #${subTarget?.idSolicitudCambio ?? ''}`}
        description="¿Confirma el envío de la subsanación para reingresar la solicitud a validación cuatro ojos (PENDIENTE)?"
        summaryItems={
          subTarget
            ? [
                { label: 'ID Solicitud', value: `#${subTarget.idSolicitudCambio}` },
                { label: 'ID Relación', value: subTarget.idRelacion != null ? `#${subTarget.idRelacion}` : '—' },
                { label: 'Observación previa', value: subTarget.motivoObservacion || '—' },
                { label: 'Respuesta de subsanación', value: subRespuesta.trim() },
                ...(subHash.trim() ? [{ label: 'Hash SHA-256 sustento', value: subHash.trim() }] : []),
              ]
            : []
        }
        consequenceNotice="Importante: La solicitud volverá a PENDIENTE conservando su historial. Ni usted ni el validador que observó previamente podrán aprobarla."
        confirmLabel="Confirmar subsanación"
        tone="primary"
        loading={submittingSub}
        onConfirm={() => void handleConfirmSubsanacion()}
        onCancel={() => setSubConfirmOpen(false)}
      />
    </div>
  )
}
