import React, { useEffect, useId, useRef, useState } from 'react'
import { Alert } from '../common/Alert'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { Button } from '../common/Button'
import { Input } from '../common/Input'
import { EntradaIdentificador } from '../common/EntradaIdentificador'
import {
  clasificarErrorJudicial,
  mensajeErrorJudicial,
  type OverridesErrorJudicial,
} from '../../utils/erroresJudiciales'
import { judicialService } from '../../services/judicial.service'
import {
  extractSolicitudMotivo,
  SHA256_HEX_REGEX,
  type AsociacionBeneficiario,
  type SolicitudActuacion,
  type SolicitudCambio,
} from '../../types/expediente.types'
import {
  enmascararDni,
  esDniValido,
  normalizarDni,
  parsePositiveId,
} from '../../utils/identificadores'
import { ConfirmActionDialog } from './ConfirmActionDialog'
import { NumeroExpedienteInput } from './NumeroExpedienteInput'
import { normalizarNumeroExpediente } from '../../utils/numeroExpediente'
import { ReferenciaUsuario } from './ReferenciaUsuario'
import { construirLineaDeTiempo } from '../../utils/lineaTiempoAsociacion'
import {
  etiquetaAccion,
  etiquetaEstadoAsociacion,
  etiquetaEstadoSolicitud,
  etiquetaTipoSolicitud,
} from '../../utils/etiquetasUI'
import './judicial-workflows.css'

type QueryMode = 'expediente' | 'numero-expediente' | 'dni-expediente' | 'relacion' | 'historial'

/**
 * TASK-103: textos institucionales para `mensajeErrorJudicial`. Solo se nombra una causa concreta
 * cuando el contrato de judicial-service la confirma.
 */
const VALIDACION_BUSQUEDA = 'Los criterios de búsqueda no son válidos. Revíselos e inténtelo nuevamente.'

/** 404 según el criterio usado (el modo DNI + expediente se trata aparte, sin revelar qué dato falta). */
const INEXISTENCIA_POR_MODO: Record<QueryMode, string> = {
  expediente: 'No se encontró un expediente con el código interno indicado.',
  'numero-expediente': 'No se encontró un expediente con el número indicado.',
  'dni-expediente': 'No se encontraron asociaciones para el criterio indicado.',
  relacion: 'No se encontró una asociación con el código interno indicado.',
  historial: 'No se encontró el beneficiario o el expediente indicado.',
}

const OVERRIDES_HISTORIAL_SOLICITUDES: OverridesErrorJudicial = {
  inexistencia: 'No se encontró el historial de solicitudes de la asociación.',
}

const OVERRIDES_ACTUACIONES: OverridesErrorJudicial = {
  inexistencia: 'No se encontró el historial de actuaciones de la solicitud.',
}

/**
 * subsanarRevocacionAsociacion. Causas verificadas en SolicitudCambioService y GlobalExceptionHandler;
 * la lista no pretende ser exhaustiva:
 * - 403: quien subsana no tiene la autorización o no es el solicitante original.
 * - 404: no existe la solicitud o la asociación.
 * - 422: la solicitud no es de revocación de asociación, no está observada (está pendiente o en estado
 *   terminal), faltan datos obligatorios, la solicitud no corresponde a la asociación indicada, la
 *   asociación no está activa, o error de configuración del servicio (IllegalStateException).
 * - 409: concurrencia; no se identificaron otras causas.
 * Por eso 403 y 422 no afirman una causa única.
 */
const OVERRIDES_SUBSANACION: OverridesErrorJudicial = {
  validacion: 'Los datos de la subsanación no son válidos. Revise los campos e inténtelo nuevamente.',
  inexistencia: 'No se encontró la solicitud o la asociación seleccionada. Vuelva a consultarla.',
  conflicto:
    'No se pudo registrar la subsanación porque la solicitud cambió o entra en conflicto con información registrada. Revise su estado actual e inténtelo nuevamente.',
  // TASK-103-FIX (O2): el 403 puede deberse a la falta de autorización o a que el usuario
  // no registró la solicitud original; no se atribuye una causa única.
  autorizacion:
    'No se pudo registrar la subsanación porque su cuenta no cumple las condiciones para subsanar esta solicitud de revocación. Solo puede subsanarla el usuario que la registró y que cuente con la autorización correspondiente.',
  // TASK-103-FIX (O3): el 422 puede deberse al estado de la solicitud o de la asociación, a datos
  // obligatorios o a la correspondencia entre solicitud y asociación.
  'regla-negocio':
    'No se pudo completar la subsanación porque no se cumplen las condiciones requeridas. Revise el estado actual de la solicitud y de la asociación, y los datos ingresados.',
}

/**
 * solicitarRevocacionAsociacion: 404 si la asociación no existe; 409 si ya existe una solicitud
 * abierta (SolicitudDuplicadaException); 422 por asociación no activa o datos inválidos.
 */
const OVERRIDES_REVOCACION: OverridesErrorJudicial = {
  validacion: 'Los datos de la solicitud de revocación no son válidos. Revise los campos e inténtelo nuevamente.',
  inexistencia: 'No se encontró la asociación seleccionada. Vuelva a consultarla.',
  'regla-negocio':
    'La solicitud de revocación no cumple las reglas establecidas. Verifique que la asociación siga activa e inténtelo nuevamente.',
}

const MENSAJE_SOLICITUD_ABIERTA = 'Ya existe una solicitud de revocación abierta para esta asociación'

export interface AsociacionesPanelProps {
  canConsult: boolean
  canRequestRevocation: boolean
  currentUserId?: string
  /** EXPEDIENTE_CONSULTAR: necesario para resolver el número oficial de expediente. */
  canConsultExpediente?: boolean
  /** DEPOSITO_REGISTRAR o DEPOSITO_VALIDAR: necesario para buscar beneficiarios por DNI. */
  canConsultBeneficiario?: boolean
}

const esAbortError = (err: unknown): boolean => err instanceof Error && err.name === 'AbortError'

/** Mensaje común para la búsqueda sin resultados: no revela si falló el DNI o el expediente. */
const MENSAJE_SIN_RESULTADOS = 'No se encontraron asociaciones registradas para el criterio seleccionado.'

/** TASK-UX-03 (B): datos de negocio con que se identifica una fila (en lugar de códigos internos). */
interface ReferenciaNegocio {
  expedientes: Record<number, string>
  beneficiarios: Record<number, string>
}

const textoBeneficiario = (b: { nombres: string; apellidos: string; dni?: string | null }): string =>
  `${b.nombres} ${b.apellidos}`.trim() + (b.dni ? ` (DNI ${enmascararDni(b.dni)})` : '')

const formatDateTime = (value?: string | null): string => {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('es-PE', {
    dateStyle: 'short',
    timeStyle: 'short',
  })
}

/**
 * Panel de consulta de asociaciones beneficiario-expediente, trazabilidad
 * cuatro ojos y solicitud formal de revocación para personal judicial.
 */
export const AsociacionesPanel: React.FC<AsociacionesPanelProps> = ({
  canConsult,
  canRequestRevocation,
  currentUserId,
  canConsultExpediente = false,
  canConsultBeneficiario = false,
}) => {
  // Solo se ofrecen los criterios que el usuario puede completar; el backend sigue siendo la autoridad.
  const modosPermitidos: Record<QueryMode, boolean> = {
    expediente: true,
    'numero-expediente': canConsultExpediente,
    'dni-expediente': canConsultExpediente && canConsultBeneficiario,
    relacion: true,
    historial: true,
  }

  const searchFormHeadingId = useId()
  const modeExpId = useId()
  const modeNumExpId = useId()
  const modeDniExpId = useId()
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

  // TASK-UX-03 (B): se ofrece primero la búsqueda por identificadores de negocio cuando el usuario puede usarla.
  const [mode, setMode] = useState<QueryMode>(canConsultExpediente ? 'numero-expediente' : 'expediente')
  const [referencias, setReferencias] = useState<ReferenciaNegocio>({ expedientes: {}, beneficiarios: {} })
  const referenciasAbortRef = useRef<AbortController | null>(null)
  const [expedienteIdInput, setExpedienteIdInput] = useState('')
  const [expedienteNumeroInput, setExpedienteNumeroInput] = useState('')
  const [beneficiarioDniInput, setBeneficiarioDniInput] = useState('')
  const [relacionIdInput, setRelacionIdInput] = useState('')
  const [beneficiarioIdInput, setBeneficiarioIdInput] = useState('')
  // Controladores independientes: búsqueda, trazabilidad, verificación de bloqueo y actuaciones.
  const searchAbortRef = useRef<AbortController | null>(null)
  const traceAbortRef = useRef<AbortController | null>(null)
  const blockingAbortRef = useRef<AbortController | null>(null)
  const actuacionesAbortRef = useRef<AbortController | null>(null)
  // La trazabilidad puede escribirse desde varias operaciones: solo la más reciente puede hacerlo.
  const traceTokenRef = useRef(0)
  // Igual para el estado de bloqueo del formulario de revocación (apertura del formulario y refresco tras 409).
  const blockingTokenRef = useRef(0)

  useEffect(() => {
    return () => {
      searchAbortRef.current?.abort()
      traceAbortRef.current?.abort()
      blockingAbortRef.current?.abort()
      actuacionesAbortRef.current?.abort()
      referenciasAbortRef.current?.abort()
    }
  }, [])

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
  // Bloqueo síncrono: `submittingSub` solo deshabilita el botón tras el siguiente renderizado, así que
  // dos confirmaciones en el mismo lote de eventos podrían enviar dos subsanaciones.
  const subSubmittingRef = useRef(false)
  const [subError, setSubError] = useState<string | null>(null)
  const [subSuccess, setSubSuccess] = useState<SolicitudCambio | null>(null)

  // Historial de actuaciones inmutable por solicitud
  const [actuacionesBySol, setActuacionesBySol] = useState<Record<number, SolicitudActuacion[]>>({})
  const [actuacionesLoadingId, setActuacionesLoadingId] = useState<number | null>(null)
  const [actuacionesErrorBySol, setActuacionesErrorBySol] = useState<Record<number, string>>({})

  const recordarExpediente = (id: number, numero: string) =>
    setReferencias((r) => (r.expedientes[id] === numero ? r : { ...r, expedientes: { ...r.expedientes, [id]: numero } }))
  const recordarBeneficiario = (id: number, texto: string) =>
    setReferencias((r) =>
      r.beneficiarios[id] === texto ? r : { ...r, beneficiarios: { ...r.beneficiarios, [id]: texto } }
    )

  /**
   * TASK-UX-03 (B): resuelve el número oficial del expediente y el nombre del beneficiario de cada fila. Solo se
   * consulta lo que el usuario puede consultar; si no puede o la consulta falla, la fila indica que el dato no
   * está disponible en lugar de mostrar el código interno como identificador principal.
   */
  useEffect(() => {
    const expPendientes = canConsultExpediente
      ? [...new Set(asociaciones.map((a) => a.idExpediente))].filter((id) => !(id in referencias.expedientes))
      : []
    const benPendientes = canConsultBeneficiario
      ? [...new Set(asociaciones.map((a) => a.idBeneficiario))].filter((id) => !(id in referencias.beneficiarios))
      : []
    if (expPendientes.length === 0 && benPendientes.length === 0) return
    referenciasAbortRef.current?.abort()
    const controller = new AbortController()
    referenciasAbortRef.current = controller
    const { signal } = controller
    for (const id of expPendientes) {
      judicialService
        .getExpediente(id, signal)
        .then((exp) => {
          if (!signal.aborted && exp?.idExpediente === id) recordarExpediente(id, exp.numeroExpediente)
        })
        .catch(() => undefined)
    }
    for (const id of benPendientes) {
      judicialService
        .getBeneficiario(id, signal)
        .then((ben) => {
          if (!signal.aborted && ben?.idBeneficiario === id) recordarBeneficiario(id, textoBeneficiario(ben))
        })
        .catch(() => undefined)
    }
    // Solo cuando cambian las filas: las referencias ya resueltas no repiten consultas.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [asociaciones, canConsultExpediente, canConsultBeneficiario])

  const validateQueryInputs = (): { ok: true } | { ok: false; message: string } => {
    if (!modosPermitidos[mode]) {
      return { ok: false, message: 'No cuenta con los permisos necesarios para este criterio de consulta.' }
    }
    if (mode === 'expediente') {
      if (!parsePositiveId(expedienteIdInput)) {
        return { ok: false, message: 'Ingrese un ID de expediente entero positivo.' }
      }
      return { ok: true }
    }
    if (mode === 'numero-expediente') {
      if (!normalizarNumeroExpediente(expedienteNumeroInput)) {
        return {
          ok: false,
          message: expedienteNumeroInput.trim()
            ? 'Complete el número oficial del expediente (ej. 00999-2026-0-0501-JR-CI-01).'
            : 'Ingrese un número oficial de expediente.',
        }
      }
      return { ok: true }
    }
    if (mode === 'dni-expediente') {
      if (!esDniValido(beneficiarioDniInput)) {
        return { ok: false, message: 'Ingrese un DNI válido de 8 dígitos numéricos.' }
      }
      if (!normalizarNumeroExpediente(expedienteNumeroInput)) {
        return { ok: false, message: 'Ingrese el número oficial completo del expediente.' }
      }
      return { ok: true }
    }
    if (mode === 'relacion') {
      if (!parsePositiveId(relacionIdInput)) {
        return { ok: false, message: 'Ingrese un ID de asociación entero positivo.' }
      }
      return { ok: true }
    }
    if (!parsePositiveId(beneficiarioIdInput) || !parsePositiveId(expedienteIdInput)) {
      return {
        ok: false,
        message: 'Ingrese ID de beneficiario e ID de expediente enteros positivos.',
      }
    }
    return { ok: true }
  }

  /** Cancela la búsqueda en curso y descarta las filas de una búsqueda anterior. */
  const invalidarBusqueda = () => {
    searchAbortRef.current?.abort()
    searchAbortRef.current = null
    setLoadingSearch(false)
    setAsociaciones([])
    setHasSearched(false)
    setSearchError(null)
  }

  /** Cancela trazabilidad, verificación de bloqueo y actuaciones (nunca mutaciones POST). */
  const cancelarConsultasAuxiliares = () => {
    traceTokenRef.current += 1
    blockingTokenRef.current += 1
    traceAbortRef.current?.abort()
    traceAbortRef.current = null
    blockingAbortRef.current?.abort()
    blockingAbortRef.current = null
    actuacionesAbortRef.current?.abort()
    actuacionesAbortRef.current = null
    setLoadingTrace(false)
    setRevBlockingLoading(false)
    setActuacionesLoadingId(null)
  }

  /** Cierra la trazabilidad y los formularios abiertos a partir de filas de una búsqueda anterior. */
  const cerrarSeleccionesPrevias = () => {
    cancelarConsultasAuxiliares()
    setTraceRelacionId(null)
    setTraceSolicitudes([])
    setTraceError(null)
    if (!submittingRev) {
      setRevTarget(null)
      setConfirmOpen(false)
    }
    if (!submittingSub) {
      setSubTarget(null)
      setSubConfirmOpen(false)
    }
  }

  const cambiarModo = (nuevoModo: QueryMode) => {
    if (nuevoModo === mode || !modosPermitidos[nuevoModo]) return
    setMode(nuevoModo)
    setQueryFieldError(null)
    invalidarBusqueda()
    cerrarSeleccionesPrevias()
  }

  /** Cualquier cambio de criterio cancela la búsqueda en vuelo y retira las filas obsoletas. */
  const cambiarCriterio = (setter: (value: string) => void, value: string) => {
    setter(value)
    if (queryFieldError) setQueryFieldError(null)
    invalidarBusqueda()
  }

  const executeCurrentSearch = async () => {
    searchAbortRef.current?.abort()
    const controller = new AbortController()
    searchAbortRef.current = controller
    const { signal } = controller
    const modoConsulta = mode

    setLoadingSearch(true)
    setSearchError(null)
    setAsociaciones([])
    setHasSearched(false)
    try {
      let rows: AsociacionBeneficiario[] = []
      if (modoConsulta === 'expediente') {
        const expId = parsePositiveId(expedienteIdInput)!
        rows = await judicialService.getAsociacionesByExpediente(expId, signal)
      } else if (modoConsulta === 'numero-expediente') {
        const exp = await judicialService.getExpedienteByNumero(
          normalizarNumeroExpediente(expedienteNumeroInput)!,
          signal
        )
        if (signal.aborted) return
        recordarExpediente(exp.idExpediente, exp.numeroExpediente)
        rows = await judicialService.getAsociacionesByExpediente(exp.idExpediente, signal)
      } else if (modoConsulta === 'dni-expediente') {
        const [ben, exp] = await Promise.all([
          judicialService.buscarBeneficiarioPorDni(normalizarDni(beneficiarioDniInput), signal),
          judicialService.getExpedienteByNumero(normalizarNumeroExpediente(expedienteNumeroInput)!, signal),
        ])
        if (signal.aborted) return
        recordarExpediente(exp.idExpediente, exp.numeroExpediente)
        recordarBeneficiario(ben.idBeneficiario, textoBeneficiario(ben))
        rows = await judicialService.getAsociacionHistorial(ben.idBeneficiario, exp.idExpediente, signal)
      } else if (modoConsulta === 'relacion') {
        const relId = parsePositiveId(relacionIdInput)!
        const one = await judicialService.getAsociacion(relId, signal)
        rows = [one]
      } else {
        const benId = parsePositiveId(beneficiarioIdInput)!
        const expId = parsePositiveId(expedienteIdInput)!
        rows = await judicialService.getAsociacionHistorial(benId, expId, signal)
      }
      if (signal.aborted) return
      setAsociaciones(rows)
      setHasSearched(true)
    } catch (err) {
      if (signal.aborted || esAbortError(err)) return
      setAsociaciones([])
      setHasSearched(true)
      const categoria = clasificarErrorJudicial(err)
      if (modoConsulta === 'dni-expediente' && categoria === 'inexistencia') {
        // B6: el 404 puede provenir del DNI o del expediente; se presenta igual que «sin resultados»
        // para no revelar cuál de los dos datos no existe.
        return
      }
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'consultar asociaciones' },
        { inexistencia: INEXISTENCIA_POR_MODO[modoConsulta], validacion: VALIDACION_BUSQUEDA }
      )
      if (mensaje) setSearchError(mensaje)
    } finally {
      if (searchAbortRef.current === controller) {
        searchAbortRef.current = null
        setLoadingSearch(false)
      }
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
    // Una búsqueda nueva retira la trazabilidad y los formularios de la búsqueda anterior.
    cerrarSeleccionesPrevias()
    await executeCurrentSearch()
  }

  const loadTraceability = async (idRelacion: number) => {
    traceAbortRef.current?.abort()
    actuacionesAbortRef.current?.abort()
    actuacionesAbortRef.current = null
    setActuacionesLoadingId(null)

    const controller = new AbortController()
    traceAbortRef.current = controller
    traceTokenRef.current += 1
    const token = traceTokenRef.current
    const esVigente = () => !controller.signal.aborted && traceTokenRef.current === token

    setTraceRelacionId(idRelacion)
    setTraceSolicitudes([])
    setLoadingTrace(true)
    setTraceError(null)
    try {
      const list = await judicialService.getSolicitudesByAsociacion(idRelacion, controller.signal)
      if (!esVigente()) return
      setTraceSolicitudes(list)
    } catch (err) {
      if (!esVigente() || esAbortError(err)) return
      setTraceSolicitudes([])
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'consultar asociaciones' },
        OVERRIDES_HISTORIAL_SOLICITUDES
      )
      if (mensaje) setTraceError(mensaje)
    } finally {
      if (traceAbortRef.current === controller) {
        traceAbortRef.current = null
        setLoadingTrace(false)
      }
    }
  }

  const ocultarTrazabilidad = () => {
    traceTokenRef.current += 1
    traceAbortRef.current?.abort()
    traceAbortRef.current = null
    actuacionesAbortRef.current?.abort()
    actuacionesAbortRef.current = null
    setLoadingTrace(false)
    setActuacionesLoadingId(null)
    setTraceRelacionId(null)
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
    // No se reabre la confirmación mientras hay una subsanación en curso.
    if (subSubmittingRef.current) return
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
    if (subSubmittingRef.current) return
    if (!subTarget || subTarget.idRelacion == null) return
    subSubmittingRef.current = true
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
      if (clasificarErrorJudicial(err) === 'conflicto' && subTarget?.idRelacion != null) {
        try {
          await loadTraceability(subTarget.idRelacion)
        } catch {
          // Si falla la consulta secundaria de trazabilidad, se mantiene el mensaje principal de conflicto
        }
      }
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'subsanar esta solicitud de revocación' },
        OVERRIDES_SUBSANACION
      )
      if (mensaje) setSubError(mensaje)
    } finally {
      subSubmittingRef.current = false
      setSubmittingSub(false)
    }
  }

  const loadActuacionesForSolicitud = async (idSolicitud: number) => {
    // Al cambiar de solicitud se cancela la consulta de actuaciones anterior.
    actuacionesAbortRef.current?.abort()
    const controller = new AbortController()
    actuacionesAbortRef.current = controller

    setActuacionesLoadingId(idSolicitud)
    setActuacionesErrorBySol((prev) => {
      const next = { ...prev }
      delete next[idSolicitud]
      return next
    })
    try {
      const items = await judicialService.getActuacionesSolicitud(idSolicitud, controller.signal)
      if (controller.signal.aborted) return
      setActuacionesBySol((prev) => ({ ...prev, [idSolicitud]: items }))
    } catch (err) {
      if (controller.signal.aborted || esAbortError(err)) return
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar solicitudes de cambio' }, OVERRIDES_ACTUACIONES)
      if (!mensaje) return
      setActuacionesErrorBySol((prev) => ({ ...prev, [idSolicitud]: mensaje }))
    } finally {
      if (actuacionesAbortRef.current === controller) {
        actuacionesAbortRef.current = null
        setActuacionesLoadingId(null)
      }
    }
  }

  /**
   * D1: Al abrir el formulario de revocación, consultar el historial de solicitudes de la
   * asociación para detectar si ya existe una solicitud PENDIENTE u OBSERVADA que bloquearía
   * la creación de una nueva. Muestra advertencia sin ocultar el formulario.
   */
  const openRevocationForm = async (asoc: AsociacionBeneficiario) => {
    // La verificación de bloqueo tiene su propio controlador; además sustituye a cualquier
    // trazabilidad en curso porque escribe el historial de esta asociación.
    blockingAbortRef.current?.abort()
    const controller = new AbortController()
    blockingAbortRef.current = controller
    blockingTokenRef.current += 1
    traceAbortRef.current?.abort()
    traceAbortRef.current = null
    actuacionesAbortRef.current?.abort()
    actuacionesAbortRef.current = null
    setLoadingTrace(false)
    setActuacionesLoadingId(null)
    traceTokenRef.current += 1
    const traceToken = traceTokenRef.current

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
      const solicitudes = await judicialService.getSolicitudesByAsociacion(asoc.idRelacion, controller.signal)
      if (controller.signal.aborted) return
      const bloqueante = solicitudes.find(
        (s) => s.estadoSolicitud === 'OBSERVADA' || s.estadoSolicitud === 'PENDIENTE'
      )
      setRevBlockingSolicitud(bloqueante ?? null)
      if (traceTokenRef.current === traceToken) {
        setTraceError(null)
        setTraceRelacionId(asoc.idRelacion)
        setTraceSolicitudes(solicitudes)
      }
    } catch (err) {
      if (controller.signal.aborted || esAbortError(err)) return
      setRevBlockingSolicitud(null)
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar asociaciones' })
      if (!mensaje) return
      setRevBlockingError(
        `No se pudo verificar si la asociación tiene solicitudes abiertas. ${mensaje} Si existe una solicitud abierta, el sistema no permitirá registrar otra.`
      )
    } finally {
      if (blockingAbortRef.current === controller) {
        blockingAbortRef.current = null
        setRevBlockingLoading(false)
      }
    }
  }

  const cerrarFormularioRevocacion = () => {
    blockingTokenRef.current += 1
    blockingAbortRef.current?.abort()
    blockingAbortRef.current = null
    setRevBlockingLoading(false)
    setRevTarget(null)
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
      if (clasificarErrorJudicial(err) === 'conflicto') {
        // D1: 409 puede provenir de solicitud PENDIENTE u OBSERVADA ya existente; refrescar trazabilidad
        let bloqueanteDetectada: SolicitudCambio | null = revBlockingSolicitud
        // La consulta secundaria (GET) usa el controlador de trazabilidad; el POST ya respondió.
        traceAbortRef.current?.abort()
        const refresh = new AbortController()
        traceAbortRef.current = refresh
        traceTokenRef.current += 1
        const traceToken = traceTokenRef.current
        // Si mientras tanto se abre el formulario de otra asociación, este refresco ya no es dueño
        // del estado de bloqueo y no debe sobrescribirlo.
        const blockingToken = blockingTokenRef.current
        try {
          const solicitudes = await judicialService.getSolicitudesByAsociacion(revTarget.idRelacion, refresh.signal)
          if (!refresh.signal.aborted) {
            const bloqueante = solicitudes.find(
              (s) => s.estadoSolicitud === 'OBSERVADA' || s.estadoSolicitud === 'PENDIENTE'
            )
            bloqueanteDetectada = bloqueante ?? null
            if (blockingTokenRef.current === blockingToken) {
              setRevBlockingSolicitud(bloqueanteDetectada)
              setRevBlockingError(null)
            }
            if (traceTokenRef.current === traceToken) {
              setTraceError(null)
              setTraceSolicitudes(solicitudes)
              setTraceRelacionId(revTarget.idRelacion)
            }
          }
        } catch {
          // Si falla o se cancela el refresco secundario, el mensaje de error principal se muestra igualmente
        } finally {
          // El refresco tomó la propiedad de la trazabilidad (y canceló cualquier carga previa):
          // si sigue siendo el dueño, es quien debe apagar el indicador de carga.
          if (traceAbortRef.current === refresh) {
            traceAbortRef.current = null
            setLoadingTrace(false)
          }
        }
        // TASK-103: el 409 confirma una solicitud abierta (SolicitudDuplicadaException); no se muestra el texto del backend.
        const serverDetail = MENSAJE_SOLICITUD_ABIERTA
        const bloqueDetails = bloqueanteDetectada
          ? ` Se encontró la solicitud #${bloqueanteDetectada.idSolicitudCambio} en estado «${etiquetaEstadoSolicitud(bloqueanteDetectada.estadoSolicitud)}».`
          : ''
        const nextStep =
          bloqueanteDetectada?.estadoSolicitud === 'OBSERVADA'
            ? ' Debe atenderse o resolverse la observación existente antes de iniciar otra solicitud de revocación.'
            : ' Debe esperarse a que el validador resuelva la solicitud existente antes de iniciar otra.'
        setRevError(`${serverDetail}.${bloqueDetails}${nextStep}`)
      } else {
        const mensaje = mensajeErrorJudicial(
          err,
          { accion: 'solicitar revocaciones de asociaciones' },
          OVERRIDES_REVOCACION
        )
        if (mensaje) setRevError(mensaje)
      }
    } finally {
      setSubmittingRev(false)
    }
  }

  if (!canConsult) {
    return (
      <Alert variant="danger">
        Su cuenta no tiene autorización para consultar asociaciones beneficiario-expediente. Si la
        necesita, solicítela a la administración del sistema.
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
          La consulta requiere filtrar por expediente, asociación o beneficiario y expediente (no existe
          un listado general sin filtros).
          {!canRequestRevocation && ' Modo de solo lectura según sus autoridades vigentes.'}
        </p>

        <search>
          <form onSubmit={handleSearchSubmit} noValidate aria-labelledby={searchFormHeadingId}>
            <fieldset className="pj-fieldset-modes">
              <legend>Criterio de consulta</legend>
              <div className="pj-radio-group">
                {modosPermitidos['numero-expediente'] && (
                <div className="pj-radio-option">
                  <input
                    id={modeNumExpId}
                    type="radio"
                    name="asocQueryMode"
                    value="numero-expediente"
                    checked={mode === 'numero-expediente'}
                    onChange={() => cambiarModo('numero-expediente')}
                  />
                  <label htmlFor={modeNumExpId}>Por N° de Expediente</label>
                </div>
                )}
                {modosPermitidos['dni-expediente'] && (
                <div className="pj-radio-option">
                  <input
                    id={modeDniExpId}
                    type="radio"
                    name="asocQueryMode"
                    value="dni-expediente"
                    checked={mode === 'dni-expediente'}
                    onChange={() => cambiarModo('dni-expediente')}
                  />
                  <label htmlFor={modeDniExpId}>Historial por DNI y N° de Expediente</label>
                </div>
                )}
                <div className="pj-radio-option">
                  <input
                    id={modeExpId}
                    type="radio"
                    name="asocQueryMode"
                    value="expediente"
                    checked={mode === 'expediente'}
                    onChange={() => cambiarModo('expediente')}
                  />
                  <label htmlFor={modeExpId}>Por ID de Expediente (código interno)</label>
                </div>
                <div className="pj-radio-option">
                  <input
                    id={modeRelId}
                    type="radio"
                    name="asocQueryMode"
                    value="relacion"
                    checked={mode === 'relacion'}
                    onChange={() => cambiarModo('relacion')}
                  />
                  <label htmlFor={modeRelId}>Por ID de Asociación (código interno)</label>
                </div>
                <div className="pj-radio-option">
                  <input
                    id={modeHistId}
                    type="radio"
                    name="asocQueryMode"
                    value="historial"
                    checked={mode === 'historial'}
                    onChange={() => cambiarModo('historial')}
                  />
                  <label htmlFor={modeHistId}>Historial por códigos internos (Beneficiario + Expediente)</label>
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
              {(mode === 'numero-expediente' || mode === 'dni-expediente') && (
                <NumeroExpedienteInput
                  label="Número de Expediente"
                  name="numeroExpedienteQuery"
                  value={expedienteNumeroInput}
                  onChange={(valor) => cambiarCriterio(setExpedienteNumeroInput, valor)}
                />
              )}

              {mode === 'dni-expediente' && (
                <EntradaIdentificador
                  tipo="dni"
                  label="DNI del Beneficiario"
                  name="dniBeneficiarioQuery"
                  placeholder="Ej. 12345678"
                  required
                  value={beneficiarioDniInput}
                  onValorChange={(valor) => cambiarCriterio(setBeneficiarioDniInput, valor)}
                />
              )}

              {(mode === 'expediente' || mode === 'historial') && (
                <EntradaIdentificador
                  tipo="id-interno"
                  label="ID de Expediente"
                  name="idExpedienteQuery"
                  placeholder="Ej. 20"
                  required
                  value={expedienteIdInput}
                  onValorChange={(valor) => cambiarCriterio(setExpedienteIdInput, valor)}
                />
              )}

              {mode === 'relacion' && (
                <EntradaIdentificador
                  tipo="id-interno"
                  label="ID de Asociación (Relación)"
                  name="idRelacionQuery"
                  placeholder="Ej. 5"
                  required
                  value={relacionIdInput}
                  onValorChange={(valor) => cambiarCriterio(setRelacionIdInput, valor)}
                />
              )}

              {mode === 'historial' && (
                <EntradaIdentificador
                  tipo="id-interno"
                  label="ID de Beneficiario"
                  name="idBeneficiarioQuery"
                  placeholder="Ej. 2"
                  required
                  value={beneficiarioIdInput}
                  onValorChange={(valor) => cambiarCriterio(setBeneficiarioIdInput, valor)}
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
          estado <strong>{etiquetaEstadoSolicitud(revCreated.estadoSolicitud)}</strong> ({formatDateTime(revCreated.fechaRegistro)}). La
          asociación permanece <strong>activa</strong> hasta que un validador distinto la apruebe.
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
          <strong>{etiquetaEstadoSolicitud(subSuccess.estadoSolicitud)}</strong> (ronda #{subSuccess.rondaRevision ?? 2}). La
          asociación permanece <strong>activa</strong> hasta que un validador distinto al observador la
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
          <Alert variant="info">{MENSAJE_SIN_RESULTADOS}</Alert>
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
                  <th scope="col">Código</th>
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
                        <div data-testid="asociacion-identificacion">
                          <div>{referencias.expedientes[item.idExpediente] ?? 'N° de expediente no disponible'}</div>
                          <div style={{ fontSize: '0.8rem', color: 'var(--pj-slate)' }}>
                            {referencias.beneficiarios[item.idBeneficiario] ?? 'Beneficiario no disponible'}
                          </div>
                        </div>
                      </td>
                      <td data-label="Relación">{item.relacionExpediente || '—'}</td>
                      <td data-label="Estado">
                        <div style={{ display: 'flex', flexDirection: 'column', gap: '0.25rem', alignItems: 'flex-start' }}>
                          <Badge variant={mapEstadoToBadgeVariant(item.estadoAsociacion)}>
                            {etiquetaEstadoAsociacion(item.estadoAsociacion)}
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
                            <ReferenciaUsuario id={item.idUsuarioRegistra} currentUserId={currentUserId} />
                          </div>
                          {item.idUsuarioRevoca && (
                            <div>
                              Revoca:{' '}
                              <ReferenciaUsuario id={item.idUsuarioRevoca} currentUserId={currentUserId} />
                            </div>
                          )}
                          {item.idSolicitudRevocacion != null && <div>Con solicitud de revocación</div>}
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
              onClick={cerrarFormularioRevocacion}
            >
              Cerrar formulario
            </Button>
          </div>

          <p style={{ margin: '0 0 1rem 0', fontSize: '0.85rem', color: 'var(--pj-slate)', lineHeight: 1.5 }}>
            Expediente {referencias.expedientes[revTarget.idExpediente] ?? 'no disponible'} · Beneficiario{' '}
            {referencias.beneficiarios[revTarget.idBeneficiario] ?? 'no disponible'} · Estado actual:{' '}
            <strong>{etiquetaEstadoAsociacion(revTarget.estadoAsociacion)}</strong>. La revocación requiere aprobación posterior de un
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
                title={`Solicitud ${etiquetaEstadoSolicitud(revBlockingSolicitud.estadoSolicitud).toLowerCase()} existente — Asociación #${revTarget.idRelacion}`}
              >
                Ya existe la solicitud{' '}
                <strong>#{revBlockingSolicitud.idSolicitudCambio}</strong> en estado{' '}
                <strong>{etiquetaEstadoSolicitud(revBlockingSolicitud.estadoSolicitud)}</strong>.{' '}
                {revBlockingSolicitud.estadoSolicitud === 'OBSERVADA' ? (
                  <>
                    {revBlockingSolicitud.motivoObservacion && (
                      <>
                        Observación del validador:{' '}
                        <strong>{revBlockingSolicitud.motivoObservacion}</strong>.{' '}
                      </>
                    )}
                    Debe atenderse o resolverse esta observación antes de iniciar otra solicitud de
                    revocación. Mientras permanezca en estado <strong>{etiquetaEstadoSolicitud('OBSERVADA')}</strong>, el sistema
                    impide crear una nueva solicitud.
                  </>
                ) : (
                  <>
                    Esta solicitud está pendiente de validación cuatro ojos. No es posible registrar
                    otra solicitud hasta que sea resuelta.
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
                <Button type="button" variant="outline" onClick={cerrarFormularioRevocacion}>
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
              <strong>Estado actual:</strong> {etiquetaEstadoSolicitud(subTarget.estadoSolicitud)} ·{' '}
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
              onClick={ocultarTrazabilidad}
            >
              Ocultar trazabilidad
            </Button>
          </div>

          {loadingTrace && <p role="status">Cargando solicitudes de la asociación…</p>}
          {traceError && <Alert variant="danger">{traceError}</Alert>}
          {!loadingTrace && !traceError && (() => {
            const { eventos, historialIncompleto } = construirLineaDeTiempo(
              asociaciones.find((a) => a.idRelacion === traceRelacionId),
              traceSolicitudes
            )
            if (eventos.length === 0 && historialIncompleto.length === 0) return null
            return (
              <div data-testid="asociacion-linea-tiempo" style={{ marginBottom: '1rem' }}>
                <h4 style={{ margin: '0 0 0.4rem 0', fontSize: '0.9rem' }}>Línea de tiempo (orden cronológico)</h4>
                <ol aria-label="Línea de tiempo de la asociación" style={{ margin: 0, paddingLeft: '1.2rem', fontSize: '0.82rem', lineHeight: 1.5 }}>
                  {eventos.map((ev) => (
                    <li key={ev.clave}>
                      <strong>{formatDateTime(ev.fecha)}</strong> · {ev.titulo}
                      {ev.usuario ? (
                        <>
                          {' '}· <ReferenciaUsuario id={ev.usuario} currentUserId={currentUserId} />
                        </>
                      ) : ev.actorNoRegistrado ? (
                        <em> · usuario no registrado</em>
                      ) : null}
                      {ev.detalle ? ` · ${ev.detalle}` : ''}
                    </li>
                  ))}
                </ol>
                {historialIncompleto.length > 0 && (
                  <div data-testid="asociacion-historial-incompleto" style={{ marginTop: '0.5rem' }}>
                    <h5 style={{ margin: '0 0 0.25rem 0', fontSize: '0.82rem' }}>Historial incompleto</h5>
                    <ul
                      aria-label="Partes de la historia que no pueden reconstruirse"
                      style={{ margin: 0, paddingLeft: '1.2rem', fontSize: '0.78rem', color: 'var(--pj-slate)' }}
                    >
                      {historialIncompleto.map((nota) => (
                        <li key={nota}>{nota}</li>
                      ))}
                    </ul>
                  </div>
                )}
                <p style={{ margin: '0.35rem 0 0 0', fontSize: '0.76rem', color: 'var(--pj-slate)' }}>
                  La línea de tiempo muestra solo hechos registrados. Para ver cada ronda de observación y subsanación,
                  consulte el historial de actuaciones de la solicitud.
                </p>
              </div>
            )
          })()}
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
                        Solicitud #{sol.idSolicitudCambio} · {etiquetaTipoSolicitud(sol.tipoCambio)}
                        {sol.rondaRevision != null ? ` · Ronda #${sol.rondaRevision}` : ''}
                      </strong>
                      <Badge variant={mapEstadoToBadgeVariant(sol.estadoSolicitud)}>
                        {etiquetaEstadoSolicitud(sol.estadoSolicitud)}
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
                        Solicitante: <ReferenciaUsuario id={sol.idUsuarioRegistra} currentUserId={currentUserId} /> ·{' '}
                        Registro: {formatDateTime(sol.fechaRegistro)}
                        {sol.idUsuarioObserva && (
                          <>
                            {' '}
                            · Observado por: <ReferenciaUsuario id={sol.idUsuarioObserva} currentUserId={currentUserId} />
                            {sol.fechaObservacion ? ` (${formatDateTime(sol.fechaObservacion)})` : ''}
                          </>
                        )}
                        {sol.idUsuarioValida && (
                          <>
                            {' '}
                            ·{' '}
                            {sol.estadoSolicitud === 'APROBADA' || sol.estadoSolicitud === 'RECHAZADA'
                              ? 'Validador final: '
                              : 'Última actuación validadora: '}
                            <ReferenciaUsuario id={sol.idUsuarioValida} currentUserId={currentUserId} />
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
                            Únicamente el solicitante original (<ReferenciaUsuario id={sol.idUsuarioRegistra} />) puede subsanar esta observación.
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
                            <ul
                              aria-label={`Actuaciones de la solicitud ${sol.idSolicitudCambio}`}
                              style={{ margin: '0.35rem 0 0 0', paddingLeft: '1.1rem', fontSize: '0.78rem' }}
                            >
                              {acts.map((act) => (
                                <li key={act.idActuacion}>
                                  <strong>{etiquetaAccion(act.accion)}</strong> (
                                  {act.estadoAnterior ? etiquetaEstadoSolicitud(act.estadoAnterior) : '—'} →{' '}
                                  {act.estadoNuevo ? etiquetaEstadoSolicitud(act.estadoNuevo) : '—'}) ·{' '}
                                  Usuario: <ReferenciaUsuario id={act.idUsuario} currentUserId={currentUserId} /> ·{' '}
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
              { label: 'Expediente', value: referencias.expedientes[revTarget.idExpediente] ?? 'No disponible' },
              { label: 'Beneficiario', value: referencias.beneficiarios[revTarget.idBeneficiario] ?? 'No disponible' },
              { label: 'Motivo', value: revMotivo.trim() },
              ...(revHash.trim() ? [{ label: 'Hash SHA-256', value: revHash.trim() }] : []),
            ]
            : []
        }
        consequenceNotice="Importante: La asociación seguirá activa mientras la solicitud esté pendiente de validación. Un usuario distinto con facultad de validación deberá aprobarla."
        confirmLabel="Confirmar solicitud"
        tone="primary"
        loading={submittingRev}
        onConfirm={() => void handleConfirmRevocation()}
        onCancel={() => setConfirmOpen(false)}
      />

      <ConfirmActionDialog
        open={subConfirmOpen && subTarget !== null}
        title={`Confirmar subsanación — Solicitud #${subTarget?.idSolicitudCambio ?? ''}`}
        description="¿Confirma el envío de la subsanación para que la solicitud vuelva a quedar pendiente de validación (cuatro ojos)?"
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
        consequenceNotice="Importante: La solicitud volverá a quedar pendiente de validación conservando su historial. Ni usted ni el validador que observó previamente podrán aprobarla."
        confirmLabel="Confirmar subsanación"
        tone="primary"
        loading={submittingSub}
        onConfirm={() => void handleConfirmSubsanacion()}
        onCancel={() => setSubConfirmOpen(false)}
      />
    </div>
  )
}
