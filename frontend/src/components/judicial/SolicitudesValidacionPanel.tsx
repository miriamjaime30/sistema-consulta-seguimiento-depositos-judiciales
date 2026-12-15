import React, { useCallback, useEffect, useId, useMemo, useRef, useState } from 'react'
import { Alert } from '../common/Alert'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { Button } from '../common/Button'
import { Input } from '../common/Input'
import type { PageResponse } from '../../types/api.types'
import {
  clasificarErrorJudicial,
  mensajeErrorJudicial,
  type OverridesErrorJudicial,
} from '../../utils/erroresJudiciales'
import { authService } from '../../services/auth.service'
import { judicialService } from '../../services/judicial.service'
import type { DepositoJudicial } from '../../types/deposito.types'
import {
  extractSolicitudMotivo,
  SIN_MOTIVO_ESPECIFICADO,
  type AsociacionBeneficiario,
  type SolicitudActuacion,
  type SolicitudCambio,
} from '../../types/expediente.types'
import {
  etiquetaAccion,
  etiquetaEstado,
  etiquetaEstadoAsociacion,
  etiquetaEstadoSolicitud,
  etiquetaTipoSolicitud,
} from '../../utils/etiquetasUI'
import { ConfirmActionDialog, type ConfirmSummaryItem } from './ConfirmActionDialog'
import { IdentidadInstitucional } from './IdentidadInstitucional'
import { RevisionSolicitudDatos } from './RevisionSolicitudDatos'
import {
  aprobacionSuspendida,
  construirRevision,
  MENSAJE_ANULACION_SUSPENDIDA,
  numeroDepositoVisible,
  TITULO_ANULACION_SUSPENDIDA,
} from '../../utils/revisionSolicitud'
import './judicial-workflows.css'

/**
 * TASK-102: textos de decisión según el tipo de solicitud. Los efectos descritos son los que aplica
 * SolicitudCambioService.aprobar en judicial-service:
 * - ALTA_DEPOSITO: registra el depósito propuesto con su primera versión, en estado Pendiente de proveído.
 * - MODIFICACION_DEPOSITO: registra una nueva versión vigente; las versiones anteriores se conservan.
 * - ANULACION_DEPOSITO: aprobación temporalmente suspendida (TASK-77H, P1-2): el backend la rechaza porque aún no
 *   aplica el cambio de estado del depósito. Solo se ofrecen observar y rechazar.
 * - REVOCACION_ASOCIACION: revoca la asociación vinculada (textos originales sin cambios).
 */
interface TextosDecision {
  botonAprobar: string
  descripcionAprobar: string
  consecuenciaAprobar: string
  exitoAprobada: string
  consecuenciaObservar: string
  exitoObservada: string
  descripcionRechazar: string
  consecuenciaRechazar: string
  exitoRechazada: string
  ayudaRechazoObservada: string
}

const TEXTOS_REVOCACION: TextosDecision = {
  botonAprobar: 'Aprobar revocación',
  descripcionAprobar:
    '¿Confirma la aprobación en segunda instancia (cuatro ojos) de esta revocación de asociación?',
  consecuenciaAprobar:
    'Acción atómica e irreversible: la solicitud quedará aprobada y la asociación vinculada quedará revocada.',
  exitoAprobada: 'aprobada; la asociación quedó revocada',
  consecuenciaObservar:
    'La solicitud quedará observada y la asociación permanecerá en su estado vigente sin revocarse.',
  exitoObservada: 'marcada como observada sin revocar la asociación',
  descripcionRechazar: '¿Confirma el rechazo definitivo de esta solicitud de revocación?',
  consecuenciaRechazar:
    'La solicitud quedará rechazada y la asociación continuará vigente sin revocarse.',
  exitoRechazada: 'rechazada definitivamente sin revocar la asociación',
  ayudaRechazoObservada:
    'Máximo 500 caracteres. Obligatorio para rechazar una solicitud observada sin revocar la asociación.',
}

const AYUDA_RECHAZO_OBSERVADA_GENERAL =
  'Máximo 500 caracteres. Obligatorio para rechazar definitivamente una solicitud observada.'

const TEXTOS_POR_TIPO: Record<string, TextosDecision> = {
  REVOCACION_ASOCIACION: TEXTOS_REVOCACION,
  ALTA_DEPOSITO: {
    botonAprobar: 'Aprobar alta de depósito',
    descripcionAprobar:
      '¿Confirma la aprobación en segunda instancia (cuatro ojos) de esta solicitud de alta de depósito?',
    consecuenciaAprobar:
      'Acción irreversible: la solicitud quedará aprobada y se registrará el depósito judicial propuesto, con su primera versión, en estado «Pendiente de proveído».',
    exitoAprobada: 'aprobada: se registró el depósito judicial propuesto',
    consecuenciaObservar:
      'La solicitud quedará observada para su subsanación; el depósito no se registrará mientras no sea aprobada.',
    exitoObservada: 'observada; el depósito propuesto aún no se registra',
    descripcionRechazar: '¿Confirma el rechazo definitivo de esta solicitud de alta de depósito?',
    consecuenciaRechazar: 'La solicitud quedará rechazada y el depósito propuesto no se registrará.',
    exitoRechazada: 'rechazada definitivamente; el depósito propuesto no se registró',
    ayudaRechazoObservada: AYUDA_RECHAZO_OBSERVADA_GENERAL,
  },
  MODIFICACION_DEPOSITO: {
    botonAprobar: 'Aprobar modificación de depósito',
    descripcionAprobar:
      '¿Confirma la aprobación en segunda instancia (cuatro ojos) de esta solicitud de modificación de depósito?',
    consecuenciaAprobar:
      'Acción irreversible: la solicitud quedará aprobada y se registrará una nueva versión vigente del depósito con los datos propuestos. Las versiones anteriores se conservan en el historial.',
    exitoAprobada: 'aprobada: se registró la nueva versión vigente del depósito',
    consecuenciaObservar:
      'La solicitud quedará observada para su subsanación; el depósito conservará su versión vigente sin cambios.',
    exitoObservada: 'observada; el depósito conserva su versión vigente',
    descripcionRechazar: '¿Confirma el rechazo definitivo de esta solicitud de modificación de depósito?',
    consecuenciaRechazar: 'La solicitud quedará rechazada y el depósito conservará su versión vigente sin cambios.',
    exitoRechazada: 'rechazada definitivamente; el depósito conserva su versión vigente',
    ayudaRechazoObservada: AYUDA_RECHAZO_OBSERVADA_GENERAL,
  },
  ANULACION_DEPOSITO: {
    botonAprobar: 'Aprobar solicitud de anulación',
    descripcionAprobar:
      '¿Confirma la aprobación en segunda instancia (cuatro ojos) de esta solicitud de anulación de depósito?',
    // TASK-77H: inalcanzables mientras la aprobación esté suspendida; no se describe un efecto inexistente.
    consecuenciaAprobar: MENSAJE_ANULACION_SUSPENDIDA,
    exitoAprobada: 'sin cambios: la aprobación de anulaciones está temporalmente suspendida',
    consecuenciaObservar: 'La solicitud quedará observada para su subsanación; el depósito no se modifica.',
    exitoObservada: 'observada; el depósito no se modifica',
    descripcionRechazar: '¿Confirma el rechazo definitivo de esta solicitud de anulación de depósito?',
    consecuenciaRechazar: 'La solicitud quedará rechazada y el depósito no se modifica.',
    exitoRechazada: 'rechazada definitivamente; el depósito no se modifica',
    ayudaRechazoObservada: AYUDA_RECHAZO_OBSERVADA_GENERAL,
  },
}

/**
 * TASK-103: textos institucionales para `mensajeErrorJudicial`. Solo se nombra una causa concreta
 * cuando el contrato de SolicitudCambioService la confirma; si hay varias causas posibles se usa un
 * texto general con una indicación para continuar.
 */
const CONTEXTO_BANDEJA = { accion: 'validar solicitudes de cambio' }

/** TASK-106-FIX2 (RV-3): enumera identificadores de solicitud («#10», «#10 y #11», «#10, #11 y #12»). */
const enumerarSolicitudes = (ids: number[]): string => {
  const marcas = ids.map((id) => `#${id}`)
  return marcas.length <= 1 ? marcas.join('') : `${marcas.slice(0, -1).join(', ')} y ${marcas[marcas.length - 1]}`
}

/**
 * TASK-106-FIX2 (RV-3): aviso exacto cuando no se pudo actualizar la bandeja tras decisiones confirmadas.
 * Distingue las solicitudes retiradas de la página visible de las que no figuraban en ella.
 */
const avisoBandejaNoActualizada = (retiradas: number[], noVisibles: number[]): string => {
  const partes: string[] = []
  if (retiradas.length === 1) {
    partes.push(`La solicitud ${enumerarSolicitudes(retiradas)} ya fue resuelta y se retiró de esta lista, pero no se pudo actualizar la bandeja.`)
  } else if (retiradas.length > 1) {
    partes.push(`Las solicitudes ${enumerarSolicitudes(retiradas)} ya fueron resueltas y se retiraron de esta lista, pero no se pudo actualizar la bandeja.`)
  }
  if (noVisibles.length === 1) {
    partes.push(`La decisión sobre la solicitud ${enumerarSolicitudes(noVisibles)} quedó registrada, pero no se pudo actualizar la bandeja; la lista mostrada puede no reflejarla.`)
  } else if (noVisibles.length > 1) {
    partes.push(`Las decisiones sobre las solicitudes ${enumerarSolicitudes(noVisibles)} quedaron registradas, pero no se pudo actualizar la bandeja; la lista mostrada puede no reflejarlas.`)
  }
  partes.push('Use «Actualizar bandeja» para recargarla.')
  return partes.join(' ')
}

/** TASK-106-FIX (H9-4): resultado de una carga de la bandeja. */
type ResultadoCargaBandeja = 'aplicada' | 'error' | 'descartada'

/** TASK-106-FIX (H9-3): aviso cuando la decisión se registró pero el historial no pudo recargarse. */
const AVISO_HISTORIAL_NO_ACTUALIZADO =
  'La decisión se registró, pero no se pudo actualizar el historial de actuaciones. ' +
  'Vuelva a abrir la solicitud para consultarlo.'

const OVERRIDES_DETALLE_SOLICITUD: OverridesErrorJudicial = {
  inexistencia: 'No se encontró la solicitud seleccionada. Actualice la bandeja e inténtelo nuevamente.',
}

const OVERRIDES_DEPOSITO_NUMERO: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un depósito con el número oficial indicado. Verifique el número e inténtelo nuevamente.',
  validacion: 'El número de depósito indicado no es válido. Revíselo e inténtelo nuevamente.',
}

const OVERRIDES_HISTORIAL_DEPOSITO: OverridesErrorJudicial = {
  inexistencia: 'No se pudo obtener el historial de solicitudes del depósito.',
  validacion: 'No se pudo obtener el historial de solicitudes del depósito.',
}

/**
 * aprobar/observar/rechazar. Causas verificadas en SolicitudCambioService y GlobalExceptionHandler;
 * la lista no pretende ser exhaustiva:
 * - 404: no existe la solicitud o, al aprobar, falta algún dato relacionado (la asociación en una
 *   revocación o un alta, el expediente o el beneficiario en un alta, el depósito en una modificación).
 * - 409: concurrencia o número de depósito ya registrado al aprobar un alta.
 * - 422: la solicitud ya fue resuelta o no está pendiente, autoaprobación, validador que la observó
 *   previamente o asociación no activa; al aprobar una modificación, además, depósito en estado
 *   terminal, ausencia de versión vigente, versión vigente modificada desde el registro de la solicitud
 *   o inconsistencia financiera; y otras comprobaciones de integridad (IllegalStateException).
 * Por eso 404, 409 y 422 no afirman una causa única.
 */
const OVERRIDES_DECISION: OverridesErrorJudicial = {
  validacion: 'Los datos de la decisión no son válidos. Revise el motivo e inténtelo nuevamente.',
  // TASK-103-FIX (O1): el 404 puede deberse a la solicitud o a la asociación, el expediente,
  // el beneficiario o el depósito relacionados; no se atribuye una causa única.
  inexistencia:
    'No se pudo completar la decisión porque no se encontró la solicitud o alguno de los datos relacionados. Actualice la bandeja y revise la solicitud.',
  conflicto:
    'No se pudo registrar la decisión porque la solicitud o la información relacionada cambió o entra en conflicto con datos ya registrados. Actualice la bandeja y revise la solicitud.',
  // TASK-103-CLEANUP-FIX: el 422 también puede deberse a condiciones del depósito o de integridad.
  'regla-negocio':
    'No se pudo completar la decisión porque no se cumplen las condiciones necesarias para registrarla. Actualice la bandeja y revise la solicitud y la información relacionada.',
}

/** Tipo desconocido: textos neutrales que no describen efectos sobre depósitos ni asociaciones. */
const textosDecision = (tipoCambio?: string | null): TextosDecision => {
  const conocido = tipoCambio ? TEXTOS_POR_TIPO[tipoCambio] : undefined
  if (conocido) return conocido
  const etiqueta = etiquetaTipoSolicitud(tipoCambio).toLowerCase()
  return {
    botonAprobar: 'Aprobar solicitud',
    descripcionAprobar: `¿Confirma la aprobación en segunda instancia (cuatro ojos) de esta solicitud (${etiqueta})?`,
    consecuenciaAprobar: 'La solicitud quedará aprobada y registrada en la auditoría.',
    exitoAprobada: 'aprobada',
    consecuenciaObservar: 'La solicitud quedará observada para su subsanación.',
    exitoObservada: 'observada',
    descripcionRechazar: `¿Confirma el rechazo definitivo de esta solicitud (${etiqueta})?`,
    consecuenciaRechazar: 'La solicitud quedará rechazada definitivamente.',
    exitoRechazada: 'rechazada definitivamente',
    ayudaRechazoObservada: AYUDA_RECHAZO_OBSERVADA_GENERAL,
  }
}

/** Motivo legible para la bandeja, o un texto neutral si no hay uno explícito y válido. */
/** Tipos de solicitud que operan sobre un depósito (TASK-77G: identificación por número de depósito). */
const TIPOS_DEPOSITO = new Set<string>(['ALTA_DEPOSITO', 'MODIFICACION_DEPOSITO', 'ANULACION_DEPOSITO'])

const motivoVisible = (sol: Pick<SolicitudCambio, 'datosPropuestos' | 'tipoCambio'>): string =>
  extractSolicitudMotivo(sol.datosPropuestos, sol.tipoCambio) || SIN_MOTIVO_ESPECIFICADO

export interface SolicitudesValidacionPanelProps {
  canValidate: boolean
  canConsultAsociaciones: boolean
  canValidateRevocations?: boolean
  canConsultDeposito?: boolean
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
  canConsultDeposito,
  currentUserId,
  pageSize,
}) => {
  const effectiveCanConsultDeposito = canConsultDeposito ?? canValidate
  const inboxHeadingId = useId()
  const lookupHeadingId = useId()
  const tableCaptionId = useId()
  const detailHeadingId = useId()
  const reasonId = useId()
  const reasonHintId = useId()
  const reasonErrId = useId()
  const impedimentosId = useId()
  const suspensionId = useId()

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

  // Consulta de solicitudes por Número de Depósito (GET /api/v1/depositos/buscar?numero=)
  const [depNumeroInput, setDepNumeroInput] = useState('')
  const [depLookupLoading, setDepLookupLoading] = useState(false)
  const [depLookupError, setDepLookupError] = useState<string | null>(null)
  const [depLookupDeposito, setDepLookupDeposito] = useState<DepositoJudicial | null>(null)
  const [depLookupSolicitudes, setDepLookupSolicitudes] = useState<SolicitudCambio[] | null>(null)
  const depLookupAbortRef = useRef<AbortController | null>(null)
  const depLookupSeqRef = useRef<number>(0)

  // Detalle seleccionado, historial de actuaciones y asociación vinculada
  const [selected, setSelected] = useState<SolicitudCambio | null>(null)
  const [loadingDetail, setLoadingDetail] = useState(false)
  const [detailError, setDetailError] = useState<string | null>(null)
  const [actuaciones, setActuaciones] = useState<SolicitudActuacion[]>([])
  const [linkedAsociacion, setLinkedAsociacion] = useState<AsociacionBeneficiario | null>(null)
  const [linkedAsociacionNote, setLinkedAsociacionNote] = useState<string | null>(null)
  const detailAbortRef = useRef<AbortController | null>(null)
  const detailSeqRef = useRef<number>(0)

  // Decisión de validación (Aprobar / Observar / Rechazar)
  const [decisionMotivo, setDecisionMotivo] = useState('')
  const [reasonTouched, setReasonTouched] = useState(false)
  const [confirmDecision, setConfirmDecision] = useState<PendingDecisionType | null>(null)
  const [submittingDecision, setSubmittingDecision] = useState(false)
  const [decisionError, setDecisionError] = useState<string | null>(null)
  const [decisionSuccess, setDecisionSuccess] = useState<string | null>(null)
  // TASK-106-FIX (H9-2/H9-3/H9-4)
  const decisionSubmittingRef = useRef<boolean>(false)
  const [actuacionesNote, setActuacionesNote] = useState<string | null>(null)
  const [bandejaAviso, setBandejaAviso] = useState<string | null>(null)
  // TASK-106-FIX2 (RV-1): identifica el detalle abierto. Solo cambia al abrir otra solicitud o cerrar
  // el detalle; la limpieza del efecto de montaje no lo altera (el desmontaje se cubre con mountedRef).
  const detalleTokenRef = useRef<number>(0)
  // TASK-106-FIX2 (RV-2): solicitudes cuya decisión confirmó el backend (ya no PENDIENTE) y que aún no
  // se reconciliaron con una carga correcta de la bandeja. `desdeCarga` es la última carga iniciada
  // antes de la confirmación: solo una carga posterior y correcta puede reconciliarla.
  const resueltasSinReconciliarRef = useRef<Map<number, { desdeCarga: number; retiradaLocal: boolean }>>(new Map())
  const pageDataRef = useRef<PageResponse<SolicitudCambio> | null>(null)
  useEffect(() => {
    pageDataRef.current = pageData
  }, [pageData])

  /**
   * TASK-106-FIX2 (RV-2/RV-3): tras una carga fallida, retira de la página visible las solicitudes ya
   * resueltas por el backend (una sola vez por fila) y explica con exactitud lo ocurrido.
   */
  const reconciliarTrasFallo = useCallback(() => {
    const pendientes = resueltasSinReconciliarRef.current
    if (pendientes.size === 0) return
    const actual = pageDataRef.current
    if (actual) {
      const quedan = actual.content.filter((s) => !pendientes.has(s.idSolicitudCambio))
      const retiradasAhora = actual.content.length - quedan.length
      if (retiradasAhora > 0) {
        for (const s of actual.content) {
          const registro = pendientes.get(s.idSolicitudCambio)
          if (registro) registro.retiradaLocal = true
        }
        const totalElements = Math.max(0, actual.totalElements - retiradasAhora)
        const totalPages = totalElements === 0 ? 0 : Math.ceil(totalElements / Math.max(1, actual.size))
        const siguiente: PageResponse<SolicitudCambio> = {
          ...actual,
          content: quedan,
          totalElements,
          totalPages,
          last: totalPages === 0 || actual.page >= totalPages - 1,
        }
        pageDataRef.current = siguiente
        setPageData(siguiente)
      }
    }
    const retiradas: number[] = []
    const noVisibles: number[] = []
    for (const [id, registro] of pendientes) {
      if (registro.retiradaLocal) retiradas.push(id)
      else noVisibles.push(id)
    }
    setBandejaAviso(avisoBandejaNoActualizada(retiradas, noVisibles))
  }, [])

  const loadInbox = useCallback(
    async (
      targetPage: number,
      targetOnlyRevocations: boolean,
      allowEmptyRecovery: boolean
    ): Promise<ResultadoCargaBandeja> => {
      if (!canValidate || !mountedRef.current) return 'descartada'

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
      setBandejaAviso(null)

      try {
        while (true) {
          const res = await judicialService.listarSolicitudesPendientes({
            page: currentTargetPage,
            size: effectiveSize,
            tipoCambio: useRevFilter ? 'REVOCACION_ASOCIACION' : undefined,
            signal: controller.signal,
          })

          if (!mountedRef.current || requestId !== requestSeqRef.current || controller.signal.aborted) {
            return 'descartada'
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
          // TASK-106-FIX2 (RV-2): la respuesta correcta del servidor reconcilia las decisiones confirmadas
          // antes de iniciar esta carga.
          for (const [id, registro] of resueltasSinReconciliarRef.current) {
            if (registro.desdeCarga < requestId) resueltasSinReconciliarRef.current.delete(id)
          }
          return 'aplicada'
        }
      } catch (err) {
        if (
          controller.signal.aborted ||
          isAbortError(err) ||
          !mountedRef.current ||
          requestId !== requestSeqRef.current
        ) {
          return 'descartada'
        }
        // TASK-103: mensaje institucional; una cancelación devuelve null y no se muestra.
        const mensaje = mensajeErrorJudicial(err, { accion: 'consultar la bandeja de solicitudes' })
        if (!mensaje) return 'descartada'
        setInboxError(mensaje)
        reconciliarTrasFallo()
        return 'error'
      } finally {
        if (mountedRef.current && requestId === requestSeqRef.current) {
          setLoadingInbox(false)
        }
      }
    },
    [canValidate, effectiveSize, hasRevocationValidateAuthority, reconciliarTrasFallo]
  )

  const refreshInbox = useCallback(
    (): Promise<ResultadoCargaBandeja> => loadInbox(pageRef.current, onlyRevocationsRef.current, true),
    [loadInbox]
  )

  useEffect(() => {
    mountedRef.current = true
    if (!canValidate) {
      return () => {
        mountedRef.current = false
        requestSeqRef.current += 1
        detailSeqRef.current += 1
        depLookupSeqRef.current += 1
        abortControllerRef.current?.abort()
        detailAbortRef.current?.abort()
        depLookupAbortRef.current?.abort()
      }
    }

    const initialOnlyRev = hasRevocationValidateAuthority
    onlyRevocationsRef.current = initialOnlyRev
    pageRef.current = 0
    void loadInbox(0, initialOnlyRev, true)

    return () => {
      mountedRef.current = false
      requestSeqRef.current += 1
      detailSeqRef.current += 1
      depLookupSeqRef.current += 1
      abortControllerRef.current?.abort()
      detailAbortRef.current?.abort()
      depLookupAbortRef.current?.abort()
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

  const cancelDetailLookup = useCallback(() => {
    detailAbortRef.current?.abort()
    detailAbortRef.current = null
    detailSeqRef.current += 1
    setLoadingDetail(false)
    setLoadingLookup(false)
  }, [])

  const handleCloseDetail = useCallback(() => {
    detalleTokenRef.current += 1
    cancelDetailLookup()
    setSelected(null)
    setDetailError(null)
    setActuaciones([])
    setLinkedAsociacion(null)
    setLinkedAsociacionNote(null)
    setActuacionesNote(null)
    setDecisionError(null)
    setDecisionSuccess(null)
    setDecisionMotivo('')
    setReasonTouched(false)
    setConfirmDecision(null)
  }, [cancelDetailLookup])

  const loadSolicitudDetail = async (idSolicitud: number) => {
    detalleTokenRef.current += 1
    detailAbortRef.current?.abort()
    const controller = new AbortController()
    detailAbortRef.current = controller
    detailSeqRef.current += 1
    const seq = detailSeqRef.current

    setLoadingDetail(true)
    setSelected(null)
    setDetailError(null)
    setDecisionError(null)
    setDecisionSuccess(null)
    setDecisionMotivo('')
    setReasonTouched(false)
    setActuaciones([])
    setActuacionesNote(null)
    setLinkedAsociacion(null)
    setLinkedAsociacionNote(null)
    // TASK-106-FIX2 (RV-1): una solicitud recién abierta nunca hereda la confirmación de otra.
    setConfirmDecision(null)

    try {
      const fresh = await judicialService.getSolicitudCambio(idSolicitud, controller.signal)
      if (!mountedRef.current || controller.signal.aborted || seq !== detailSeqRef.current) return
      setSelected(fresh)
      try {
        const historial = await judicialService.getActuacionesSolicitud(idSolicitud, controller.signal)
        if (!mountedRef.current || controller.signal.aborted || seq !== detailSeqRef.current) return
        setActuaciones(historial)
      } catch (actErr) {
        if (!mountedRef.current || controller.signal.aborted || seq !== detailSeqRef.current || isAbortError(actErr)) {
          return
        }
        setActuaciones([])
      }
      if (fresh.idRelacion != null && canConsultAsociaciones) {
        try {
          const asoc = await judicialService.getAsociacion(fresh.idRelacion, controller.signal)
          if (!mountedRef.current || controller.signal.aborted || seq !== detailSeqRef.current) return
          setLinkedAsociacion(asoc)
        } catch (asocErr) {
          if (!mountedRef.current || controller.signal.aborted || seq !== detailSeqRef.current || isAbortError(asocErr)) {
            return
          }
          const mensaje = mensajeErrorJudicial(asocErr, { accion: 'consultar asociaciones' })
          if (!mensaje) return
          setLinkedAsociacionNote(
            clasificarErrorJudicial(asocErr) === 'inexistencia'
              ? `No se encontró la asociación vinculada #${fresh.idRelacion}.`
              : `No se pudo cargar la asociación vinculada #${fresh.idRelacion}. ${mensaje}`
          )
        }
      }
    } catch (err) {
      if (!mountedRef.current || controller.signal.aborted || seq !== detailSeqRef.current || isAbortError(err)) {
        return
      }
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'consultar solicitudes de cambio' },
        OVERRIDES_DETALLE_SOLICITUD
      )
      if (!mensaje) return
      setSelected(null)
      setDetailError(mensaje)
    } finally {
      if (mountedRef.current && seq === detailSeqRef.current) {
        if (detailAbortRef.current === controller) {
          detailAbortRef.current = null
        }
        setLoadingDetail(false)
      }
    }
  }

  const invalidateDepLookup = useCallback(() => {
    depLookupAbortRef.current?.abort()
    depLookupAbortRef.current = null
    depLookupSeqRef.current += 1
    setDepLookupLoading(false)
    setDepLookupError(null)
    setDepLookupDeposito(null)
    setDepLookupSolicitudes(null)
  }, [])

  const handleDepositoNumeroLookup = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!effectiveCanConsultDeposito) return
    invalidateDepLookup()

    const numClean = depNumeroInput.trim()
    if (!numClean) {
      setDepLookupError('Ingrese el número oficial del depósito.')
      return
    }

    const controller = new AbortController()
    depLookupAbortRef.current = controller
    depLookupSeqRef.current += 1
    const seq = depLookupSeqRef.current

    setDepLookupLoading(true)
    // Un fallo del historial no significa que el depósito no exista.
    let fase: 'deposito' | 'historial' = 'deposito'
    try {
      const deposito = await judicialService.getDepositoByNumero(numClean, controller.signal)
      if (!mountedRef.current || controller.signal.aborted || seq !== depLookupSeqRef.current) return
      fase = 'historial'
      const historial = await judicialService.getSolicitudesByDeposito(deposito.idDeposito, controller.signal)
      if (!mountedRef.current || controller.signal.aborted || seq !== depLookupSeqRef.current) return
      setDepLookupDeposito(deposito)
      setDepLookupSolicitudes(historial)
    } catch (err) {
      if (!mountedRef.current || controller.signal.aborted || seq !== depLookupSeqRef.current || isAbortError(err)) {
        return
      }
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'consultar depósitos' },
        fase === 'historial' ? OVERRIDES_HISTORIAL_DEPOSITO : OVERRIDES_DEPOSITO_NUMERO
      )
      if (mensaje) setDepLookupError(mensaje)
    } finally {
      if (mountedRef.current && seq === depLookupSeqRef.current) {
        if (depLookupAbortRef.current === controller) {
          depLookupAbortRef.current = null
        }
        setDepLookupLoading(false)
      }
    }
  }

  const handleLookupSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    setLookupError(null)
    const parsedId = parsePositiveInt(lookupIdInput)
    if (!parsedId) {
      cancelDetailLookup()
      setLookupError('Ingrese un ID de solicitud entero positivo.')
      return
    }
    setLoadingLookup(true)
    const seqBefore = detailSeqRef.current
    try {
      await loadSolicitudDetail(parsedId)
    } finally {
      if (mountedRef.current && detailSeqRef.current === seqBefore + 1) {
        setLoadingLookup(false)
      }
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
    // TASK-77G: nunca se solicita aprobar una revisión incompleta (observar y rechazar no se bloquean).
    if (
      type === 'aprobar' &&
      (aprobacionSuspendida(selected?.tipoCambio) || (construirRevision(selected)?.impedimentos.length ?? 0) > 0)
    ) {
      return
    }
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
    // TASK-106-FIX (H9-2): bloqueo síncrono contra dos confirmaciones antes del siguiente renderizado.
    if (decisionSubmittingRef.current) return
    decisionSubmittingRef.current = true
    const solicitudDecidida = selected
    const tipoDecision = confirmDecision
    if (
      tipoDecision === 'aprobar' &&
      (aprobacionSuspendida(solicitudDecidida?.tipoCambio) ||
        (construirRevision(solicitudDecidida)?.impedimentos.length ?? 0) > 0)
    ) {
      // TASK-77G: no se envía al backend una aprobación con datos esenciales faltantes.
      decisionSubmittingRef.current = false
      setConfirmDecision(null)
      return
    }
    // TASK-106-FIX (H9-1) / TASK-106-FIX2 (RV-1): la decisión pertenece al detalle abierto cuando se
    // confirmó; sigue vigente mientras el panel esté montado y no se abra otra solicitud ni se cierre.
    const tokenDecision = detalleTokenRef.current
    const detalleVigente = () => mountedRef.current && tokenDecision === detalleTokenRef.current
    setSubmittingDecision(true)
    setDecisionError(null)
    setDecisionSuccess(null)
    setActuacionesNote(null)

    try {
      // La llamada de decisión no se cancela: una vez enviada, su resultado debe conocerse.
      let updated: SolicitudCambio
      try {
        if (tipoDecision === 'aprobar') {
          updated = await judicialService.aprobarSolicitudCambio(solicitudDecidida.idSolicitudCambio)
        } else if (tipoDecision === 'observar') {
          updated = await judicialService.observarSolicitudCambio(
            solicitudDecidida.idSolicitudCambio,
            decisionMotivo.trim()
          )
        } else {
          updated = await judicialService.rechazarSolicitudCambio(
            solicitudDecidida.idSolicitudCambio,
            decisionMotivo.trim()
          )
        }
      } catch (err) {
        if (!detalleVigente()) return
        setConfirmDecision(null)
        const mensaje = mensajeErrorJudicial(err, CONTEXTO_BANDEJA, OVERRIDES_DECISION)
        if (mensaje) setDecisionError(mensaje)
        return
      }

      // Decisión confirmada por el backend.
      if (detalleVigente()) {
        setConfirmDecision(null)
        setSelected(updated)
        setDecisionMotivo('')
        setReasonTouched(false)

        // TASK-102: el mensaje describe el efecto real según el tipo de la solicitud resuelta.
        const textos = textosDecision(updated.tipoCambio ?? solicitudDecidida.tipoCambio)
        const verb =
          updated.estadoSolicitud === 'APROBADA'
            ? textos.exitoAprobada
            : updated.estadoSolicitud === 'OBSERVADA'
              ? textos.exitoObservada
              : textos.exitoRechazada

        setDecisionSuccess(`Solicitud #${updated.idSolicitudCambio} ${verb}.`)
      }

      // TASK-106-FIX (H9-4) / TASK-106-FIX2 (RV-2): la bandeja solo lista solicitudes PENDIENTE. Una
      // decisión confirmada queda registrada hasta que una carga correcta la reconcilie; cualquier carga
      // fallida (esta u otra posterior) la retira localmente.
      if (updated.estadoSolicitud !== 'PENDIENTE') {
        resueltasSinReconciliarRef.current.set(updated.idSolicitudCambio, {
          desdeCarga: requestSeqRef.current,
          retiradaLocal: false,
        })
      }
      await refreshInbox()

      // TASK-106-FIX (H9-1): recargas secundarias ligadas a este detalle, cancelables al abrir otra
      // solicitud, cerrar el detalle o desmontar el panel.
      if (!detalleVigente()) return
      detailAbortRef.current?.abort()
      const controller = new AbortController()
      detailAbortRef.current = controller
      // Se aplica solo si el detalle sigue vigente y la consulta no fue cancelada. Si se canceló sin que
      // cambiara el detalle (p. ej., reejecución del efecto de montaje), se avisa que no se actualizó.
      const aplicable = () => detalleVigente() && !controller.signal.aborted
      const avisarAsociacion = (idRelacion: number) => {
        // TASK-106-FIX (H9-3): no se conserva un estado de la asociación anterior a la decisión.
        setLinkedAsociacion(null)
        setLinkedAsociacionNote(
          `No se pudo actualizar el estado de la asociación vinculada #${idRelacion} después de la decisión. ` +
            'Vuelva a abrir la solicitud para consultarlo.'
        )
      }
      try {
        try {
          const refreshedActs = await judicialService.getActuacionesSolicitud(
            updated.idSolicitudCambio,
            controller.signal
          )
          if (!detalleVigente()) return
          // TASK-106-FIX (H9-3): la decisión se mantiene; solo se avisa que el historial no se actualizó.
          if (aplicable()) setActuaciones(refreshedActs)
          else setActuacionesNote(AVISO_HISTORIAL_NO_ACTUALIZADO)
        } catch {
          if (!detalleVigente()) return
          setActuacionesNote(AVISO_HISTORIAL_NO_ACTUALIZADO)
        }
        if (updated.idRelacion != null && canConsultAsociaciones) {
          if (!aplicable()) {
            avisarAsociacion(updated.idRelacion)
            return
          }
          try {
            const freshAsoc = await judicialService.getAsociacion(updated.idRelacion, controller.signal)
            if (!detalleVigente()) return
            if (aplicable()) {
              setLinkedAsociacion(freshAsoc)
              setLinkedAsociacionNote(null)
            } else {
              avisarAsociacion(updated.idRelacion)
            }
          } catch {
            if (!detalleVigente()) return
            avisarAsociacion(updated.idRelacion)
          }
        }
      } finally {
        if (detailAbortRef.current === controller) {
          detailAbortRef.current = null
        }
      }
    } finally {
      decisionSubmittingRef.current = false
      setSubmittingDecision(false)
    }
  }

  if (!canValidate) {
    return (
      <Alert variant="danger">
        Su cuenta no tiene autorización para validar solicitudes de cambio, por lo que no puede operar
        la bandeja de validación cuatro ojos. Si la necesita, solicítela a la administración del sistema.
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
  // TASK-77G (P1-1): revisión con los datos del backend y datos esenciales que faltan para aprobar.
  const revision = construirRevision(selected)
  const impedimentosAprobacion = revision?.impedimentos ?? []
  const aprobacionBloqueadaPorDatos = impedimentosAprobacion.length > 0
  // TASK-77H (P1-2): contención de anulaciones; el backend también la rechaza.
  const aprobacionSuspendidaSeleccionada = aprobacionSuspendida(selected?.tipoCambio)
  const aprobacionNoDisponible = aprobacionBloqueadaPorDatos || aprobacionSuspendidaSeleccionada

  const confirmDialogConfig = (): {
    title: string
    description: string
    consequence: string
    confirmLabel: string
    tone: 'primary' | 'danger' | 'warning'
    summaryItems: ConfirmSummaryItem[]
  } | null => {
    if (!selected || !confirmDecision) return null
    const textos = textosDecision(selected.tipoCambio)
    const esRevocacion = selected.tipoCambio === 'REVOCACION_ASOCIACION'
    const baseItems: ConfirmSummaryItem[] = [
      { label: 'ID Solicitud', value: `#${selected.idSolicitudCambio}` },
      { label: 'Tipo de solicitud', value: etiquetaTipoSolicitud(selected.tipoCambio) },
      ...(esRevocacion
        ? [{ label: 'ID Asociación', value: selected.idRelacion != null ? `#${selected.idRelacion}` : '—' }]
        : []),
      ...(TIPOS_DEPOSITO.has(selected.tipoCambio)
        ? [{ label: 'N° de depósito', value: numeroDepositoVisible(selected) ?? 'No disponible' }]
        : []),
      { label: 'N° de expediente', value: selected.numeroExpediente ?? 'No disponible' },
      { label: 'Motivo original', value: motivoVisible(selected) },
    ]
    if (confirmDecision === 'aprobar') {
      return {
        title: `Confirmar aprobación — Solicitud #${selected.idSolicitudCambio}`,
        description: textos.descripcionAprobar,
        consequence: textos.consecuenciaAprobar,
        confirmLabel: 'Confirmar aprobación',
        tone: 'primary',
        summaryItems: baseItems,
      }
    }
    if (confirmDecision === 'observar') {
      return {
        title: `Confirmar observación — Solicitud #${selected.idSolicitudCambio}`,
        description: '¿Confirma observar esta solicitud para corrección o sustento adicional?',
        consequence: textos.consecuenciaObservar,
        confirmLabel: 'Confirmar observación',
        tone: 'warning',
        summaryItems: [...baseItems, { label: 'Motivo de observación', value: decisionMotivo.trim() }],
      }
    }
    return {
      title: `Confirmar rechazo — Solicitud #${selected.idSolicitudCambio}`,
      description: textos.descripcionRechazar,
      consequence: textos.consecuenciaRechazar,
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
              Mostrar solo revocaciones de asociación
            </label>
          </div>
          <span style={{ fontSize: '0.82rem', color: 'var(--pj-slate)' }}>
            Mostrando {visibleRows.length} de {totalElements} pendientes
          </span>
        </div>

        {loadingInbox && <p role="status">Cargando solicitudes pendientes…</p>}
        {inboxError && <Alert variant="danger">{inboxError}</Alert>}
        {bandejaAviso && <Alert variant="warning">{bandejaAviso}</Alert>}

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
                    <th scope="col">Solicitante</th>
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
                            <div style={{ fontWeight: 600 }}>{etiquetaTipoSolicitud(sol.tipoCambio)}</div>
                            {aprobacionSuspendida(sol.tipoCambio) && sol.estadoSolicitud === 'PENDIENTE' && (
                              <div className="pj-revision-marca" data-testid="marca-aprobacion-suspendida">
                                Aprobación suspendida
                              </div>
                            )}
                            <div>
                              {sol.tipoCambio === 'REVOCACION_ASOCIACION'
                                ? `${sol.idRelacion != null ? `Asoc. #${sol.idRelacion}` : 'Sin asociación'} · `
                                : ''}
                              {sol.numeroExpediente ? `Exp. ${sol.numeroExpediente}` : 'Exp. no disponible'}
                              {numeroDepositoVisible(sol) ? ` · Dep. ${numeroDepositoVisible(sol)}` : ''}
                            </div>
                          </div>
                        </td>
                        <td data-label="Motivo Propuesto">
                          {motivoVisible(sol)}
                        </td>
                        <td data-label="Solicitante">
                          <div style={{ display: 'flex', flexDirection: 'column', gap: '0.25rem' }}>
                            <span>
                              <IdentidadInstitucional id={sol.idUsuarioRegistra} currentUserId={currentUserId} />
                            </span>
                            {ownRequest && (
                              <Badge variant="warning">Propia (no autoaprobable)</Badge>
                            )}
                          </div>
                        </td>
                        <td data-label="Registro">{formatDateTime(sol.fechaRegistro)}</td>
                        <td data-label="Estado">
                          <Badge variant={mapEstadoToBadgeVariant(sol.estadoSolicitud)}>
                            {etiquetaEstadoSolicitud(sol.estadoSolicitud)}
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

        {effectiveCanConsultDeposito && (
          <>
            <hr style={{ margin: '1rem 0', border: 0, borderTop: '1px solid var(--pj-border)' }} />

            <form onSubmit={handleDepositoNumeroLookup} noValidate>
              <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.75rem', alignItems: 'flex-end' }}>
                <div style={{ flex: '1 1 220px', maxWidth: '300px' }}>
                  <Input
                    label="Número de Depósito (Historial de Solicitudes)"
                    name="lookupDepositoNumero"
                    type="text"
                    maxLength={50}
                    placeholder="Ej. DEP-2026-0001"
                    required
                    value={depNumeroInput}
                    onChange={(e) => {
                      setDepNumeroInput(e.target.value)
                      invalidateDepLookup()
                    }}
                  />
                </div>
                <div style={{ marginBottom: '1.25rem' }}>
                  <Button type="submit" variant="outline" loading={depLookupLoading}>
                    Buscar por N° Depósito
                  </Button>
                </div>
              </div>
            </form>
            {depLookupError && <Alert variant="warning">{depLookupError}</Alert>}
            {depLookupDeposito && depLookupSolicitudes !== null && (
              <div style={{ marginTop: '0.75rem' }} data-testid="bandeja-deposito-lookup-result">
                <div style={{ fontSize: '0.85rem', marginBottom: '0.5rem' }}>
                  <strong>Depósito {depLookupDeposito.numeroDeposito}</strong> •{' '}
                  <Badge variant={mapEstadoToBadgeVariant(depLookupDeposito.estadoDeposito)}>
                    {etiquetaEstado(depLookupDeposito.estadoDeposito)}
                  </Badge>
                </div>
                {depLookupSolicitudes.length === 0 ? (
                  <Alert variant="info">No existen solicitudes de cambio registradas para este depósito.</Alert>
                ) : (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '0.4rem' }}>
                    {depLookupSolicitudes.map((sol) => (
                      <div
                        key={sol.idSolicitudCambio}
                        style={{
                          display: 'flex',
                          justifyContent: 'space-between',
                          alignItems: 'center',
                          gap: '0.5rem',
                          padding: '0.5rem 0.75rem',
                          border: '1px solid var(--pj-border)',
                          borderRadius: 'var(--radius-sm)',
                          fontSize: '0.85rem',
                        }}
                      >
                        <span>
                          <strong>Solicitud #{sol.idSolicitudCambio}</strong> • {etiquetaTipoSolicitud(sol.tipoCambio)} •{' '}
                          <Badge variant={mapEstadoToBadgeVariant(sol.estadoSolicitud)}>
                            {etiquetaEstadoSolicitud(sol.estadoSolicitud)}
                          </Badge>
                        </span>
                        <Button
                          type="button"
                          variant="primary"
                          size="sm"
                          onClick={() => void loadSolicitudDetail(sol.idSolicitudCambio)}
                        >
                          Revisar solicitud #{sol.idSolicitudCambio}
                        </Button>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            )}
          </>
        )}
      </section>

      {loadingDetail && (
        <section className="pj-card">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '0.75rem', flexWrap: 'wrap' }}>
            <p role="status" style={{ margin: 0 }}>Cargando detalle actualizado de la solicitud…</p>
            <Button type="button" variant="outline" size="sm" onClick={handleCloseDetail}>
              Cerrar detalle
            </Button>
          </div>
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
            <div style={{ display: 'inline-flex', alignItems: 'center', gap: '0.5rem', flexWrap: 'wrap' }}>
              <Badge variant={mapEstadoToBadgeVariant(selected.estadoSolicitud)}>
                {etiquetaEstadoSolicitud(selected.estadoSolicitud)}
              </Badge>
              <Button type="button" variant="outline" size="sm" onClick={handleCloseDetail}>
                Cerrar detalle
              </Button>
            </div>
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
              <Alert variant="danger" title="No se pudo registrar la decisión">
                {decisionError}
              </Alert>
            </div>
          )}

          {(isSelfRequested || isSelfSubsanated) && (isSelectedPending || isSelectedObserved) && (
            <div style={{ marginBottom: '1rem' }}>
              <Alert variant="warning" title="Restricción cuatro ojos">
                Usted registró o subsanó esta solicitud. No puede aprobarla ni validarla; el sistema
                rechazará la decisión.
              </Alert>
            </div>
          )}

          {isPreviousObserver && isSelectedPending && !isSelfRequested && (
            <div style={{ marginBottom: '1rem' }}>
              <Alert variant="warning" title="Separación de validadores — observador previo">
                Su sesión participó previamente observando esta solicitud. Tras la subsanación, un
                validador distinto debe aprobarla (el sistema rechazará su aprobación).
              </Alert>
            </div>
          )}

          <dl className="pj-summary-dl" style={{ marginBottom: '1rem' }}>
            <dt>Tipo de solicitud</dt>
            <dd>
              {etiquetaTipoSolicitud(selected.tipoCambio)}
              {selected.rondaRevision != null ? ` (Ronda #${selected.rondaRevision})` : ''}
            </dd>
            {selected.tipoCambio === 'REVOCACION_ASOCIACION' && (
              <>
                <dt>ID Relación</dt>
                <dd>{selected.idRelacion != null ? `#${selected.idRelacion}` : '—'}</dd>
              </>
            )}
            <dt>N° de expediente</dt>
            <dd>{selected.numeroExpediente ?? 'No disponible'}</dd>
            {TIPOS_DEPOSITO.has(selected.tipoCambio) && (
              <>
                <dt>N° de depósito</dt>
                <dd>{numeroDepositoVisible(selected) ?? 'No disponible'}</dd>
              </>
            )}
            <dt>Motivo propuesto</dt>
            <dd>{motivoVisible(selected)}</dd>
            <dt>Solicitante</dt>
            <dd>
              <IdentidadInstitucional id={selected.idUsuarioRegistra} currentUserId={currentUserId} />
            </dd>
            <dt>Fecha de registro</dt>
            <dd>{formatDateTime(selected.fechaRegistro)}</dd>
            {(selected.validadoresObservadores?.length || selected.idUsuarioObserva) && (
              <>
                <dt>Observadores previos</dt>
                <dd>
                  {(selected.validadoresObservadores?.length
                    ? selected.validadoresObservadores
                    : [selected.idUsuarioObserva]
                  ).map((idObservador, indice) => (
                    <React.Fragment key={`${idObservador ?? 'sin-id'}-${indice}`}>
                      {indice > 0 && ', '}
                      <IdentidadInstitucional id={idObservador} currentUserId={currentUserId} />
                    </React.Fragment>
                  ))}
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
                <dt>Subsanado por</dt>
                <dd>
                  <IdentidadInstitucional id={selected.idUsuarioSubsana} currentUserId={currentUserId} />
                </dd>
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
                    ? 'Validador final'
                    : 'Última actuación validadora'}
                </dt>
                <dd>
                  <IdentidadInstitucional id={selected.idUsuarioValida} currentUserId={currentUserId} />
                </dd>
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

          {revision && <RevisionSolicitudDatos revision={revision} />}

          {actuacionesNote && (
            <p style={{ fontSize: '0.82rem', color: 'var(--pj-slate)', marginBottom: '1rem' }}>
              {actuacionesNote}
            </p>
          )}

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
                    <strong>{etiquetaAccion(act.accion)}</strong> (
                    {act.estadoAnterior ? etiquetaEstadoSolicitud(act.estadoAnterior) : '—'} →{' '}
                    {act.estadoNuevo ? etiquetaEstadoSolicitud(act.estadoNuevo) : '—'}) ·{' '}
                    Usuario: <IdentidadInstitucional id={act.idUsuario} currentUserId={currentUserId} /> ·{' '}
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
                  {etiquetaEstadoAsociacion(linkedAsociacion.estadoAsociacion)}
                </Badge>
              </div>
              <div>
                {/* TASK-UX-03 (I): datos de negocio de la solicitud en revisión, no códigos internos. */}
                Beneficiario:{' '}
                {selected?.beneficiarioNombre
                  ? `${selected.beneficiarioNombre}${selected.beneficiarioDniEnmascarado ? ` (DNI ${selected.beneficiarioDniEnmascarado})` : ''}`
                  : 'no disponible'}{' '}
                · Expediente: {selected?.numeroExpediente ?? 'no disponible'} ·{' '}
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
                  Esta solicitud se encuentra en estado <strong>{etiquetaEstadoSolicitud('OBSERVADA')}</strong> (sin resolución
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
                    ? textosDecision(selected.tipoCambio).ayudaRechazoObservada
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

              {isSelectedPending && aprobacionSuspendidaSeleccionada && (
                <div id={suspensionId} data-testid="aprobacion-suspendida">
                  <Alert variant="warning" title={TITULO_ANULACION_SUSPENDIDA}>
                    {MENSAJE_ANULACION_SUSPENDIDA}
                  </Alert>
                </div>
              )}

              {isSelectedPending && aprobacionBloqueadaPorDatos && (
                <div id={impedimentosId} data-testid="impedimentos-aprobacion">
                  <Alert variant="warning" title="No se puede aprobar: la revisión está incompleta">
                    <p style={{ margin: '0 0 0.35rem' }}>
                      Falta información esencial para comprender el cambio solicitado. Puede observar o rechazar la
                      solicitud.
                    </p>
                    <ul style={{ margin: 0, paddingLeft: '1.15rem' }}>
                      {impedimentosAprobacion.map((item) => (
                        <li key={item}>{item}</li>
                      ))}
                    </ul>
                  </Alert>
                </div>
              )}

              <div className="pj-action-row">
                {isSelectedPending && (
                  <>
                    <Button
                      type="button"
                      variant="primary"
                      disabled={cannotApproveFourEyes || aprobacionNoDisponible}
                      aria-describedby={
                        aprobacionNoDisponible
                          ? [
                              aprobacionSuspendidaSeleccionada ? suspensionId : null,
                              aprobacionBloqueadaPorDatos ? impedimentosId : null,
                            ]
                              .filter(Boolean)
                              .join(' ')
                          : undefined
                      }
                      aria-label={`Aprobar solicitud #${selected.idSolicitudCambio}`}
                      onClick={() => requestConfirm('aprobar')}
                    >
                      {textosDecision(selected.tipoCambio).botonAprobar}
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
              Esta solicitud se encuentra en estado <strong>{etiquetaEstadoSolicitud(selected.estadoSolicitud)}</strong> y no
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
