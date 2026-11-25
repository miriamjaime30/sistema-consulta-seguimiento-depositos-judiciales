import React, { useCallback, useEffect, useId, useMemo, useRef, useState } from 'react'
import { Alert } from '../common/Alert'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { Button } from '../common/Button'
import { Input } from '../common/Input'
import { ApiError, type PageResponse } from '../../types/api.types'
import { authService } from '../../services/auth.service'
import { judicialService } from '../../services/judicial.service'
import {
  extractSolicitudMotivo,
  type AsociacionBeneficiario,
  type SolicitudActuacion,
  type SolicitudCambio,
} from '../../types/expediente.types'
import { ConfirmActionDialog, type ConfirmSummaryItem } from './ConfirmActionDialog'
import './judicial-workflows.css'

export interface SolicitudesValidacionPanelProps {
  canValidate: boolean
  canConsultAsociaciones: boolean
  canValidateRevocations?: boolean
  currentUserId?: string
  pageSize?: number
}

type PendingDecisionType = 'aprobar' | 'observar' | 'rechazar'

const DEFAULT_PAGE_SIZE = 20

const isAbortError = (err: unknown): boolean =>
  err instanceof Error && err.name === 'AbortError'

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
 * Bandeja de validación cuatro ojos para PERSONAL_VALIDADOR (ASOCIACION_REVOCAR_VALIDAR).
 * Permite listar solicitudes pendientes, consultar detalle, historial por ID y ejecutar
 * aprobar, observar o rechazar con confirmación explícita.
 */
export const SolicitudesValidacionPanel: React.FC<SolicitudesValidacionPanelProps> = ({
  canValidate,
  canConsultAsociaciones,
  canValidateRevocations,
  currentUserId,
  pageSize,
}) => {
  const inboxHeadingId = useId()
  const lookupHeadingId = useId()
  const tableCaptionId = useId()
  const detailHeadingId = useId()
  const reasonId = useId()
  const reasonHintId = useId()
  const reasonErrId = useId()

  const effectiveSize =
    typeof pageSize === 'number' && Number.isInteger(pageSize) && pageSize >= 1 && pageSize <= 100
      ? pageSize
      : DEFAULT_PAGE_SIZE

  const hasRevocationValidateAuthority = useMemo(() => {
    if (canValidateRevocations !== undefined) {
      return canValidateRevocations
    }
    const sessionUser = authService.getCurrentUser()
    return sessionUser ? authService.hasAuthority(sessionUser, 'ASOCIACION_REVOCAR_VALIDAR') : false
  }, [canValidateRevocations])

  const [pageData, setPageData] = useState<PageResponse<SolicitudCambio> | null>(null)
  const [page, setPage] = useState<number>(0)
  const [loadingInbox, setLoadingInbox] = useState<boolean>(canValidate)
  const [inboxError, setInboxError] = useState<string | null>(null)
  const [onlyRevocations, setOnlyRevocations] = useState<boolean>(() => hasRevocationValidateAuthority)
  const effectiveOnlyRevocations = hasRevocationValidateAuthority ? onlyRevocations : false

  const mountedRef = useRef<boolean>(true)
  const requestSeqRef = useRef<number>(0)
  const abortControllerRef = useRef<AbortController | null>(null)
  const pageRef = useRef<number>(0)
  const onlyRevocationsRef = useRef<boolean>(effectiveOnlyRevocations)

  // Consulta directa por ID (útil para historial APROBADA/OBSERVADA/RECHAZADA)
  const [lookupIdInput, setLookupIdInput] = useState('')
  const [lookupError, setLookupError] = useState<string | null>(null)
  const [loadingLookup, setLoadingLookup] = useState(false)

  // Detalle seleccionado, historial de actuaciones y asociación vinculada
  const [selected, setSelected] = useState<SolicitudCambio | null>(null)
  const [loadingDetail, setLoadingDetail] = useState(false)
  const [detailError, setDetailError] = useState<string | null>(null)
  const [actuaciones, setActuaciones] = useState<SolicitudActuacion[]>([])
  const [linkedAsociacion, setLinkedAsociacion] = useState<AsociacionBeneficiario | null>(null)
  const [linkedAsociacionNote, setLinkedAsociacionNote] = useState<string | null>(null)

  // Decisión de validación (Aprobar / Observar / Rechazar)
  const [decisionMotivo, setDecisionMotivo] = useState('')
  const [reasonTouched, setReasonTouched] = useState(false)
  const [confirmDecision, setConfirmDecision] = useState<PendingDecisionType | null>(null)
  const [submittingDecision, setSubmittingDecision] = useState(false)
  const [decisionError, setDecisionError] = useState<string | null>(null)
  const [decisionSuccess, setDecisionSuccess] = useState<string | null>(null)

  const loadInbox = useCallback(
    async (targetPage: number, targetOnlyRevocations: boolean, allowEmptyRecovery: boolean): Promise<void> => {
      if (!canValidate || !mountedRef.current) return

      const useRevFilter = Boolean(targetOnlyRevocations && hasRevocationValidateAuthority)
      let currentTargetPage = Number.isInteger(targetPage) && targetPage >= 0 ? targetPage : 0
      let canRecover = allowEmptyRecovery

      abortControllerRef.current?.abort()
      const controller = new AbortController()
      abortControllerRef.current = controller

      requestSeqRef.current += 1
      const requestId = requestSeqRef.current

      setLoadingInbox(true)
      setInboxError(null)

      try {
        while (true) {
          const res = await judicialService.listarSolicitudesPendientes({
            page: currentTargetPage,
            size: effectiveSize,
            tipoCambio: useRevFilter ? 'REVOCACION_ASOCIACION' : undefined,
            signal: controller.signal,
          })

          if (!mountedRef.current || requestId !== requestSeqRef.current || controller.signal.aborted) {
            return
          }

          if (canRecover && res.content.length === 0 && res.totalElements > 0 && currentTargetPage > 0) {
            const fallbackPage = res.totalPages > 0 ? Math.max(0, res.totalPages - 1) : 0
            if (fallbackPage !== currentTargetPage) {
              canRecover = false
              currentTargetPage = fallbackPage
              pageRef.current = fallbackPage
              setPage(fallbackPage)
              continue
            }
          }

          pageRef.current = res.page
          setPage(res.page)
          setPageData(res)
          setInboxError(null)
          return
        }
      } catch (err) {
        if (
          controller.signal.aborted ||
          isAbortError(err) ||
          !mountedRef.current ||
          requestId !== requestSeqRef.current
        ) {
          return
        }
        setInboxError(
          err instanceof ApiError
            ? err.message
            : 'No se pudo cargar la bandeja de solicitudes pendientes.'
        )
      } finally {
        if (mountedRef.current && requestId === requestSeqRef.current) {
          setLoadingInbox(false)
        }
      }
    },
    [canValidate, effectiveSize, hasRevocationValidateAuthority]
  )

  const refreshInbox = useCallback(async () => {
    await loadInbox(pageRef.current, onlyRevocationsRef.current, true)
  }, [loadInbox])

  useEffect(() => {
    mountedRef.current = true
    if (!canValidate) {
      return () => {
        mountedRef.current = false
        abortControllerRef.current?.abort()
      }
    }

    const initialOnlyRev = hasRevocationValidateAuthority
    onlyRevocationsRef.current = initialOnlyRev
    pageRef.current = 0
    void loadInbox(0, initialOnlyRev, true)

    return () => {
      mountedRef.current = false
      abortControllerRef.current?.abort()
    }
  }, [canValidate, hasRevocationValidateAuthority, loadInbox])

  const handleOnlyRevocationsChange = (checked: boolean) => {
    if (!hasRevocationValidateAuthority) return
    onlyRevocationsRef.current = checked
    pageRef.current = 0
    setOnlyRevocations(checked)
    setPage(0)
    setPageData(null)
    void loadInbox(0, checked, true)
  }

  const handlePageChange = (targetPage: number) => {
    if (loadingInbox) return
    const safeTarget = Number.isFinite(targetPage) ? Math.max(0, Math.trunc(targetPage)) : 0
    if (safeTarget === pageRef.current && pageData !== null) return
    if (pageData && pageData.totalPages > 0 && safeTarget >= pageData.totalPages) return
    pageRef.current = safeTarget
    setPage(safeTarget)
    void loadInbox(safeTarget, onlyRevocationsRef.current, true)
  }

  const loadSolicitudDetail = async (idSolicitud: number) => {
    setLoadingDetail(true)
    setDetailError(null)
    setDecisionError(null)
    setDecisionSuccess(null)
    setDecisionMotivo('')
    setReasonTouched(false)
    setActuaciones([])
    setLinkedAsociacion(null)
    setLinkedAsociacionNote(null)

    try {
      const fresh = await judicialService.getSolicitudCambio(idSolicitud)
      setSelected(fresh)
      try {
        const historial = await judicialService.getActuacionesSolicitud(idSolicitud)
        setActuaciones(historial)
      } catch {
        setActuaciones([])
      }
      if (fresh.idRelacion != null && canConsultAsociaciones) {
        try {
          const asoc = await judicialService.getAsociacion(fresh.idRelacion)
          setLinkedAsociacion(asoc)
        } catch (asocErr) {
          setLinkedAsociacionNote(
            asocErr instanceof ApiError
              ? `No se pudo cargar la asociación vinculada #${fresh.idRelacion}: ${asocErr.message}`
              : `No se pudo cargar la asociación vinculada #${fresh.idRelacion}.`
          )
        }
      }
    } catch (err) {
      setSelected(null)
      setDetailError(
        err instanceof ApiError
          ? err.message
          : `No se pudo obtener el detalle de la solicitud #${idSolicitud}.`
      )
    } finally {
      setLoadingDetail(false)
    }
  }

  const handleLookupSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    setLookupError(null)
    const parsedId = parsePositiveInt(lookupIdInput)
    if (!parsedId) {
      setLookupError('Ingrese un ID de solicitud entero positivo.')
      return
    }
    setLoadingLookup(true)
    try {
      await loadSolicitudDetail(parsedId)
    } finally {
      setLoadingLookup(false)
    }
  }

  const getDecisionReasonError = (value: string): string | null => {
    const trimmed = value.trim()
    if (!trimmed) {
      return 'Debe ingresar el motivo de la observación o rechazo.'
    }
    if (trimmed.length > 500) {
      return 'El motivo no puede superar los 500 caracteres.'
    }
    return null
  }

  const requestConfirm = (type: PendingDecisionType) => {
    setDecisionError(null)
    setDecisionSuccess(null)
    if (type !== 'aprobar') {
      setReasonTouched(true)
      if (getDecisionReasonError(decisionMotivo)) {
        return
      }
    }
    setConfirmDecision(type)
  }

  const handleExecuteDecision = async () => {
    if (!selected || !confirmDecision) return
    setSubmittingDecision(true)
    setDecisionError(null)
    setDecisionSuccess(null)

    try {
      let updated: SolicitudCambio
      if (confirmDecision === 'aprobar') {
        updated = await judicialService.aprobarSolicitudCambio(selected.idSolicitudCambio)
      } else if (confirmDecision === 'observar') {
        updated = await judicialService.observarSolicitudCambio(
          selected.idSolicitudCambio,
          decisionMotivo.trim()
        )
      } else {
        updated = await judicialService.rechazarSolicitudCambio(
          selected.idSolicitudCambio,
          decisionMotivo.trim()
        )
      }

      setConfirmDecision(null)
      setSelected(updated)
      setDecisionMotivo('')
      setReasonTouched(false)

      const verb =
        updated.estadoSolicitud === 'APROBADA'
          ? 'aprobada y aplicada atómicamente'
          : updated.estadoSolicitud === 'OBSERVADA'
            ? 'marcada como OBSERVADA sin revocar la asociación'
            : 'rechazada definitivamente sin revocar la asociación'

      setDecisionSuccess(`Solicitud #${updated.idSolicitudCambio} ${verb}.`)

      // Recargar bandeja, actuaciones y estado actualizado de la asociación vinculada
      await refreshInbox()
      try {
        const refreshedActs = await judicialService.getActuacionesSolicitud(updated.idSolicitudCambio)
        setActuaciones(refreshedActs)
      } catch {
        // Mantener éxito de la decisión aunque no haya endpoint de actuaciones en mock
      }
      if (updated.idRelacion != null && canConsultAsociaciones) {
        try {
          const freshAsoc = await judicialService.getAsociacion(updated.idRelacion)
          setLinkedAsociacion(freshAsoc)
        } catch {
          // Si falla el refresco secundario de asociación no ocultar éxito de la decisión
        }
      }
    } catch (err) {
      setConfirmDecision(null)
      if (err instanceof ApiError) {
        if (err.status === 422 || err.status === 409) {
          setDecisionError(err.message)
        } else if (err.status === 403) {
          setDecisionError(`Acceso denegado (403): ${err.message}`)
        } else {
          setDecisionError(err.message)
        }
      } else {
        setDecisionError('Error de conexión al procesar la validación cuatro ojos.')
      }
    } finally {
      setSubmittingDecision(false)
    }
  }

  if (!canValidate) {
    return (
      <Alert variant="danger">
        No cuenta con la autoridad <strong>ASOCIACION_REVOCAR_VALIDAR</strong> requerida para operar
        la bandeja de validación cuatro ojos.
      </Alert>
    )
  }

  const visibleRows = pageData?.content ?? []
  const totalElements = pageData?.totalElements ?? 0
  const totalPages = pageData?.totalPages ?? 0
  const currentPage = pageData?.page ?? page
  const isFirstPage = pageData ? pageData.first || currentPage <= 0 : currentPage <= 0
  const isLastPage = pageData ? pageData.last || totalPages <= 0 || currentPage >= totalPages - 1 : true

  const reasonValidationError = reasonTouched ? getDecisionReasonError(decisionMotivo) : null
  const isSelectedPending = selected?.estadoSolicitud === 'PENDIENTE'
  const isSelectedObserved = selected?.estadoSolicitud === 'OBSERVADA'
  const isSelfRequested =
    Boolean(currentUserId && selected?.idUsuarioRegistra && selected.idUsuarioRegistra === currentUserId)
  const isSelfSubsanated =
    Boolean(currentUserId && selected?.idUsuarioSubsana && selected.idUsuarioSubsana === currentUserId)
  const isPreviousObserver = Boolean(
    currentUserId &&
      (selected?.idUsuarioObserva === currentUserId ||
        selected?.validadoresObservadores?.includes(currentUserId))
  )
  const cannotApproveFourEyes = isSelfRequested || isSelfSubsanated || isPreviousObserver

  const confirmDialogConfig = (): {
    title: string
    description: string
    consequence: string
    confirmLabel: string
    tone: 'primary' | 'danger' | 'warning'
    summaryItems: ConfirmSummaryItem[]
  } | null => {
    if (!selected || !confirmDecision) return null
    const baseItems: ConfirmSummaryItem[] = [
      { label: 'ID Solicitud', value: `#${selected.idSolicitudCambio}` },
      { label: 'ID Asociación', value: selected.idRelacion != null ? `#${selected.idRelacion}` : '—' },
      { label: 'ID Expediente', value: selected.idExpediente != null ? `#${selected.idExpediente}` : '—' },
      { label: 'Motivo original', value: extractSolicitudMotivo(selected.datosPropuestos) || '—' },
    ]
    if (confirmDecision === 'aprobar') {
      return {
        title: `Confirmar aprobación — Solicitud #${selected.idSolicitudCambio}`,
        description:
          '¿Confirma la aprobación en segunda instancia (cuatro ojos) de esta revocación de asociación?',
        consequence:
          'Acción atómica e irreversible: la solicitud pasará a APROBADA y la asociación vinculada cambiará a estado REVOCADO.',
        confirmLabel: 'Confirmar aprobación',
        tone: 'primary',
        summaryItems: baseItems,
      }
    }
    if (confirmDecision === 'observar') {
      return {
        title: `Confirmar observación — Solicitud #${selected.idSolicitudCambio}`,
        description: '¿Confirma observar esta solicitud para corrección o sustento adicional?',
        consequence:
          'La solicitud pasará a estado OBSERVADA y la asociación permanecerá en su estado vigente sin revocarse.',
        confirmLabel: 'Confirmar observación',
        tone: 'warning',
        summaryItems: [...baseItems, { label: 'Motivo de observación', value: decisionMotivo.trim() }],
      }
    }
    return {
      title: `Confirmar rechazo — Solicitud #${selected.idSolicitudCambio}`,
      description: '¿Confirma el rechazo definitivo de esta solicitud de revocación?',
      consequence:
        'La solicitud pasará a estado RECHAZADA y la asociación continuará vigente sin revocarse.',
      confirmLabel: 'Confirmar rechazo',
      tone: 'danger',
      summaryItems: [...baseItems, { label: 'Motivo de rechazo', value: decisionMotivo.trim() }],
    }
  }

  const dialogCfg = confirmDialogConfig()

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '1.25rem' }}>
      <section className="pj-card" aria-labelledby={inboxHeadingId}>
        <div
          style={{
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            flexWrap: 'wrap',
            gap: '0.75rem',
            marginBottom: '0.75rem',
          }}
        >
          <div>
            <h2
              id={inboxHeadingId}
              style={{ margin: '0 0 0.25rem 0', fontSize: '1.1rem', color: 'var(--pj-crimson)' }}
            >
              Bandeja de Validación Cuatro Ojos
            </h2>
            <p style={{ margin: 0, fontSize: '0.85rem', color: 'var(--pj-slate)' }}>
              Solicitudes pendientes en espera de segundo control por un validador distinto al solicitante.
            </p>
          </div>
          <Button type="button" variant="outline" size="sm" loading={loadingInbox} onClick={() => void refreshInbox()}>
            Actualizar bandeja
          </Button>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap', gap: '0.75rem', marginBottom: '1rem' }}>
          <div style={{ display: 'inline-flex', alignItems: 'center', gap: '0.5rem' }}>
            <input
              id={`${inboxHeadingId}-filter`}
              type="checkbox"
              checked={effectiveOnlyRevocations}
              disabled={!hasRevocationValidateAuthority || loadingInbox}
              onChange={(e) => handleOnlyRevocationsChange(e.target.checked)}
              style={{ width: '1rem', height: '1rem', accentColor: 'var(--pj-crimson, #8b1d24)' }}
            />
            <label htmlFor={`${inboxHeadingId}-filter`} style={{ fontSize: '0.875rem', fontWeight: 500 }}>
              Mostrar solo revocaciones de asociación (REVOCACION_ASOCIACION)
            </label>
          </div>
          <span style={{ fontSize: '0.82rem', color: 'var(--pj-slate)' }}>
            Mostrando {visibleRows.length} de {totalElements} pendientes
          </span>
        </div>

        {loadingInbox && <p role="status">Cargando solicitudes pendientes…</p>}
        {inboxError && <Alert variant="danger">{inboxError}</Alert>}

        {!loadingInbox && !inboxError && visibleRows.length === 0 && (
          <Alert variant="info">
            No hay solicitudes pendientes que coincidan con el filtro seleccionado.
          </Alert>
        )}

        {!loadingInbox && visibleRows.length > 0 && (
          <>
            <div
              tabIndex={0}
              role="region"
              aria-labelledby={tableCaptionId}
              className="pj-responsive-table-wrap"
            >
              <table className="pj-responsive-table">
                <caption id={tableCaptionId}>
                  Solicitudes pendientes de validación ({visibleRows.length} en esta página de {totalElements})
                </caption>
                <thead>
                  <tr>
                    <th scope="col">ID Solicitud</th>
                    <th scope="col">Tipo / Vínculo</th>
                    <th scope="col">Motivo Propuesto</th>
                    <th scope="col">Solicitante (UUID)</th>
                    <th scope="col">Registro</th>
                    <th scope="col">Estado</th>
                    <th scope="col">Acciones</th>
                  </tr>
                </thead>
                <tbody>
                  {visibleRows.map((sol) => {
                    const ownRequest = Boolean(currentUserId && sol.idUsuarioRegistra === currentUserId)
                    return (
                      <tr key={sol.idSolicitudCambio}>
                        <th scope="row">#{sol.idSolicitudCambio}</th>
                        <td data-label="Tipo / Vínculo">
                          <div style={{ fontSize: '0.82rem' }}>
                            <div style={{ fontWeight: 600 }}>{sol.tipoCambio}</div>
                            <div>
                              {sol.idRelacion != null ? `Asoc. #${sol.idRelacion}` : 'Sin asociación'} ·{' '}
                              {sol.idExpediente != null ? `Exp. #${sol.idExpediente}` : '—'}
                            </div>
                          </div>
                        </td>
                        <td data-label="Motivo Propuesto">
                          {extractSolicitudMotivo(sol.datosPropuestos) || '—'}
                        </td>
                        <td data-label="Solicitante (UUID)">
                          <div style={{ display: 'flex', flexDirection: 'column', gap: '0.25rem' }}>
                            <span className="pj-mono-id">{sol.idUsuarioRegistra}</span>
                            {ownRequest && (
                              <Badge variant="warning">Propia (no autoaprobable)</Badge>
                            )}
                          </div>
                        </td>
                        <td data-label="Registro">{formatDateTime(sol.fechaRegistro)}</td>
                        <td data-label="Estado">
                          <Badge variant={mapEstadoToBadgeVariant(sol.estadoSolicitud)}>
                            {sol.estadoSolicitud}
                          </Badge>
                        </td>
                        <td data-label="Acciones">
                          <Button
                            type="button"
                            variant="primary"
                            size="sm"
                            aria-label={`Revisar solicitud #${sol.idSolicitudCambio}`}
                            onClick={() => void loadSolicitudDetail(sol.idSolicitudCambio)}
                          >
                            Revisar detalle
                          </Button>
                        </td>
                      </tr>
                    )
                  })}
                </tbody>
              </table>
            </div>

            {totalPages > 0 && (
              <nav
                aria-label="Paginación de solicitudes pendientes"
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  alignItems: 'center',
                  flexWrap: 'wrap',
                  gap: '0.75rem',
                  marginTop: '1rem',
                  paddingTop: '0.75rem',
                  borderTop: '1px solid var(--pj-border)',
                }}
              >
                <span aria-live="polite" style={{ fontSize: '0.85rem', color: 'var(--pj-slate)' }}>
                  Página {currentPage + 1} de {totalPages}
                </span>
                <div style={{ display: 'inline-flex', gap: '0.5rem' }}>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    disabled={loadingInbox || isFirstPage}
                    onClick={() => handlePageChange(currentPage - 1)}
                  >
                    Anterior
                  </Button>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    disabled={loadingInbox || isLastPage}
                    onClick={() => handlePageChange(currentPage + 1)}
                  >
                    Siguiente
                  </Button>
                </div>
              </nav>
            )}
          </>
        )}
      </section>

      <section className="pj-card" aria-labelledby={lookupHeadingId}>
        <h3
          id={lookupHeadingId}
          style={{ margin: '0 0 0.65rem 0', fontSize: '0.98rem', color: 'var(--pj-slate-dark)' }}
        >
          Consultar Solicitud por ID (Detalle / Historial Resuelto)
        </h3>
        <search>
          <form onSubmit={handleLookupSubmit} noValidate aria-labelledby={lookupHeadingId}>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.75rem', alignItems: 'flex-end' }}>
              <div style={{ flex: '1 1 220px', maxWidth: '300px' }}>
                <Input
                  label="ID de Solicitud de Cambio"
                  name="lookupSolicitudId"
                  type="text"
                  inputMode="numeric"
                  placeholder="Ej. 91"
                  required
                  value={lookupIdInput}
                  onChange={(e) => {
                    setLookupIdInput(e.target.value)
                    if (lookupError) setLookupError(null)
                  }}
                />
              </div>
              <div style={{ marginBottom: '1.25rem' }}>
                <Button type="submit" variant="outline" loading={loadingLookup}>
                  Consultar detalle
                </Button>
              </div>
            </div>
          </form>
        </search>
        {lookupError && <Alert variant="warning">{lookupError}</Alert>}
      </section>

      {loadingDetail && (
        <section className="pj-card">
          <p role="status">Cargando detalle actualizado de la solicitud…</p>
        </section>
      )}

      {detailError && <Alert variant="danger">{detailError}</Alert>}

      {selected && !loadingDetail && (
        <section className="pj-card" aria-labelledby={detailHeadingId}>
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
            <h3 id={detailHeadingId} style={{ margin: 0, fontSize: '1.05rem', color: 'var(--pj-crimson)' }}>
              Detalle de Solicitud #{selected.idSolicitudCambio}
            </h3>
            <Badge variant={mapEstadoToBadgeVariant(selected.estadoSolicitud)}>
              {selected.estadoSolicitud}
            </Badge>
          </div>

          {decisionSuccess && (
            <div style={{ marginBottom: '1rem' }}>
              <Alert variant="success" title="Decisión registrada">
                {decisionSuccess}
              </Alert>
            </div>
          )}

          {decisionError && (
            <div style={{ marginBottom: '1rem' }}>
              <Alert variant="danger" title="Operación rechazada por el servidor">
                {decisionError}
              </Alert>
            </div>
          )}

          {(isSelfRequested || isSelfSubsanated) && (isSelectedPending || isSelectedObserved) && (
            <div style={{ marginBottom: '1rem' }}>
              <Alert variant="warning" title="Restricción cuatro ojos">
                El UUID del solicitante coincide con su sesión actual. No puede aprobar ni validar su
                propia solicitud (el servidor rechazará con HTTP 422).
              </Alert>
            </div>
          )}

          {isPreviousObserver && isSelectedPending && !isSelfRequested && (
            <div style={{ marginBottom: '1rem' }}>
              <Alert variant="warning" title="Separación de validadores — observador previo">
                Su sesión participó previamente observando esta solicitud. Tras la subsanación, un
                validador distinto debe aprobarla (el servidor rechazará su aprobación con HTTP 422).
              </Alert>
            </div>
          )}

          <dl className="pj-summary-dl" style={{ marginBottom: '1rem' }}>
            <dt>Tipo de cambio</dt>
            <dd>
              {selected.tipoCambio}
              {selected.rondaRevision != null ? ` (Ronda #${selected.rondaRevision})` : ''}
            </dd>
            <dt>ID Relación</dt>
            <dd>{selected.idRelacion != null ? `#${selected.idRelacion}` : '—'}</dd>
            <dt>ID Expediente</dt>
            <dd>{selected.idExpediente != null ? `#${selected.idExpediente}` : '—'}</dd>
            <dt>Motivo propuesto</dt>
            <dd>{extractSolicitudMotivo(selected.datosPropuestos) || '—'}</dd>
            <dt>Solicitante (UUID)</dt>
            <dd className="pj-mono-id">{selected.idUsuarioRegistra}</dd>
            <dt>Fecha de registro</dt>
            <dd>{formatDateTime(selected.fechaRegistro)}</dd>
            {(selected.validadoresObservadores?.length || selected.idUsuarioObserva) && (
              <>
                <dt>Observadores previos (UUID)</dt>
                <dd className="pj-mono-id">
                  {selected.validadoresObservadores?.length
                    ? selected.validadoresObservadores.join(', ')
                    : selected.idUsuarioObserva}
                </dd>
              </>
            )}
            {selected.fechaObservacion && (
              <>
                <dt>Fecha de última observación</dt>
                <dd>{formatDateTime(selected.fechaObservacion)}</dd>
              </>
            )}
            {selected.motivoObservacion &&
              (selected.estadoSolicitud !== 'RECHAZADA' ||
                Boolean(selected.motivoResolucion) ||
                Boolean(selected.idUsuarioObserva)) && (
                <>
                  <dt>Motivo de observación</dt>
                  <dd>{selected.motivoObservacion}</dd>
                </>
              )}
            {selected.idUsuarioSubsana && (
              <>
                <dt>Subsanado por (UUID)</dt>
                <dd className="pj-mono-id">{selected.idUsuarioSubsana}</dd>
              </>
            )}
            {selected.fechaSubsanacion && (
              <>
                <dt>Fecha de subsanación</dt>
                <dd>{formatDateTime(selected.fechaSubsanacion)}</dd>
              </>
            )}
            {selected.respuestaSubsanacion && (
              <>
                <dt>Respuesta de subsanación</dt>
                <dd>{selected.respuestaSubsanacion}</dd>
              </>
            )}
            {selected.documentoSubsanacionHashSha256 && (
              <>
                <dt>Hash SHA-256 subsanación</dt>
                <dd className="pj-mono-id">{selected.documentoSubsanacionHashSha256}</dd>
              </>
            )}
            {selected.idUsuarioValida && (
              <>
                {/* D2: Etiquetar según estado — solo "Validador final" en estados terminales */}
                <dt>
                  {selected.estadoSolicitud === 'APROBADA' || selected.estadoSolicitud === 'RECHAZADA'
                    ? 'Validador final (UUID)'
                    : 'Última actuación validadora (UUID)'}
                </dt>
                <dd className="pj-mono-id">{selected.idUsuarioValida}</dd>
              </>
            )}
            {selected.fechaValidacion && (
              <>
                <dt>
                  {selected.estadoSolicitud === 'APROBADA' || selected.estadoSolicitud === 'RECHAZADA'
                    ? 'Fecha de resolución final'
                    : 'Fecha de última actuación'}
                </dt>
                <dd>{formatDateTime(selected.fechaValidacion)}</dd>
              </>
            )}
            {(selected.motivoResolucion ||
              (selected.estadoSolicitud === 'RECHAZADA' && selected.motivoObservacion)) && (
              <>
                <dt>Motivo de rechazo</dt>
                <dd>{selected.motivoResolucion ?? selected.motivoObservacion}</dd>
              </>
            )}
          </dl>

          {actuaciones.length > 0 && (
            <div
              style={{
                padding: '0.85rem 1rem',
                border: '1px solid var(--pj-border)',
                borderRadius: '6px',
                background: 'var(--pj-ivory)',
                marginBottom: '1rem',
                fontSize: '0.82rem',
              }}
            >
              <strong style={{ display: 'block', marginBottom: '0.45rem' }}>
                Historial de observaciones, subsanaciones y actuaciones ({actuaciones.length})
              </strong>
              <ul style={{ margin: 0, paddingLeft: '1.15rem', display: 'flex', flexDirection: 'column', gap: '0.3rem' }}>
                {actuaciones.map((act) => (
                  <li key={act.idActuacion}>
                    <strong>{act.accion}</strong> ({act.estadoAnterior ?? '—'} → {act.estadoNuevo ?? '—'}) ·{' '}
                    Actor (UUID): <span className="pj-mono-id">{act.idUsuario}</span> ·{' '}
                    {formatDateTime(act.fechaActuacion)}
                    {act.motivoObservacion ? ` · Observación: ${act.motivoObservacion}` : ''}
                    {act.respuestaSubsanacion ? ` · Subsanación: ${act.respuestaSubsanacion}` : ''}
                    {act.motivoResolucion ? ` · Rechazo: ${act.motivoResolucion}` : ''}
                  </li>
                ))}
              </ul>
            </div>
          )}

          {linkedAsociacion && (
            <div
              style={{
                padding: '0.85rem 1rem',
                border: '1px solid var(--pj-border)',
                borderRadius: '6px',
                background: 'var(--pj-ivory)',
                marginBottom: '1rem',
                fontSize: '0.86rem',
              }}
            >
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '0.4rem' }}>
                <strong>Estado actual de la Asociación #{linkedAsociacion.idRelacion}</strong>
                <Badge variant={mapEstadoToBadgeVariant(linkedAsociacion.estadoAsociacion)}>
                  {linkedAsociacion.estadoAsociacion}
                </Badge>
              </div>
              <div>
                Beneficiario #{linkedAsociacion.idBeneficiario} · Expediente #{linkedAsociacion.idExpediente} ·{' '}
                Relación: {linkedAsociacion.relacionExpediente} ·{' '}
                {linkedAsociacion.autorizado ? 'Autorizado: Sí' : 'Autorizado: No'}
              </div>
            </div>
          )}

          {linkedAsociacionNote && (
            <p style={{ fontSize: '0.82rem', color: 'var(--pj-slate)', marginBottom: '1rem' }}>
              {linkedAsociacionNote}
            </p>
          )}

          {isSelectedPending || isSelectedObserved ? (
            <div
              style={{
                paddingTop: '0.75rem',
                borderTop: '1px solid var(--pj-border)',
                display: 'flex',
                flexDirection: 'column',
                gap: '1rem',
              }}
            >
              {isSelectedObserved && (
                <Alert variant="info">
                  Esta solicitud se encuentra en estado <strong>OBSERVADA</strong> (sin resolución
                  definitiva) esperando subsanación del solicitante original. Desde esta bandeja no
                  puede aprobarse ni observarse nuevamente, pero puede rechazarse definitivamente con
                  motivo obligatorio.
                </Alert>
              )}

              <div className="pj-field-stack">
                <label htmlFor={reasonId} className="pj-field-label">
                  {isSelectedObserved
                    ? 'Motivo de rechazo definitivo (requerido)'
                    : 'Motivo de observación o rechazo (requerido para Observar / Rechazar)'}
                </label>
                <p id={reasonHintId} className="pj-field-hint">
                  {isSelectedObserved
                    ? 'Máximo 500 caracteres. Obligatorio para rechazar una solicitud observada sin revocar la asociación.'
                    : 'Máximo 500 caracteres. Obligatorio si decide observar o rechazar la solicitud.'}
                </p>
                <textarea
                  id={reasonId}
                  name="decisionMotivo"
                  className={`pj-textarea ${reasonValidationError ? 'pj-control-invalid' : ''}`}
                  maxLength={500}
                  value={decisionMotivo}
                  aria-invalid={reasonValidationError ? 'true' : 'false'}
                  aria-describedby={reasonValidationError ? `${reasonHintId} ${reasonErrId}` : reasonHintId}
                  onChange={(e) => setDecisionMotivo(e.target.value)}
                  onBlur={() => setReasonTouched(true)}
                />
                {reasonValidationError && (
                  <p id={reasonErrId} className="pj-field-error">
                    {reasonValidationError}
                  </p>
                )}
              </div>

              <div className="pj-action-row">
                {isSelectedPending && (
                  <>
                    <Button
                      type="button"
                      variant="primary"
                      disabled={cannotApproveFourEyes}
                      aria-label={`Aprobar solicitud #${selected.idSolicitudCambio}`}
                      onClick={() => requestConfirm('aprobar')}
                    >
                      Aprobar revocación
                    </Button>
                    <Button
                      type="button"
                      variant="outline"
                      disabled={isSelfRequested || isSelfSubsanated}
                      className="pj-btn-warning-outline"
                      aria-label={`Observar solicitud #${selected.idSolicitudCambio}`}
                      onClick={() => requestConfirm('observar')}
                    >
                      Observar solicitud
                    </Button>
                  </>
                )}
                <Button
                  type="button"
                  variant="outline"
                  disabled={isSelfRequested || isSelfSubsanated}
                  className="pj-btn-danger-solid"
                  aria-label={`Rechazar solicitud #${selected.idSolicitudCambio}`}
                  onClick={() => requestConfirm('rechazar')}
                >
                  Rechazar solicitud
                </Button>
              </div>
            </div>
          ) : (
            <Alert variant="info">
              Esta solicitud se encuentra en estado <strong>{selected.estadoSolicitud}</strong> y no
              admite nuevas decisiones de aprobación, observación o rechazo.
            </Alert>
          )}
        </section>
      )}

      {dialogCfg && (
        <ConfirmActionDialog
          open={confirmDecision !== null && selected !== null}
          title={dialogCfg.title}
          description={dialogCfg.description}
          consequenceNotice={dialogCfg.consequence}
          summaryItems={dialogCfg.summaryItems}
          confirmLabel={dialogCfg.confirmLabel}
          tone={dialogCfg.tone}
          loading={submittingDecision}
          onConfirm={() => void handleExecuteDecision()}
          onCancel={() => setConfirmDecision(null)}
        />
      )}
    </div>
  )
}
