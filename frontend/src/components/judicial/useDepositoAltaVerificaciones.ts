import { useCallback, useEffect, useRef, useState } from 'react'
import { judicialService } from '../../services/judicial.service'
import {
  clasificarErrorJudicial,
  mensajeErrorJudicial,
  type OverridesErrorJudicial,
} from '../../utils/erroresJudiciales'
import type {
  AsociacionBeneficiario,
  BeneficiarioBusqueda,
  BeneficiarioJudicial,
  ExpedienteJudicial,
} from '../../types/expediente.types'
import { esDniValido, normalizarDni, normalizarNumeroOficial, parsePositiveId } from '../../utils/identificadores'
import { etiquetaEstado } from '../../utils/etiquetasUI'
import { normalizarNumeroExpediente } from '../../utils/numeroExpediente'

/**
 * TASK-100E: estados de EstadoDeposito.java (judicial-service). Solo estos se muestran con su etiqueta;
 * un estado desconocido no se presenta para no mostrar códigos internos ni inventar equivalencias.
 */
const ESTADOS_DEPOSITO_CONOCIDOS: ReadonlySet<string> = new Set([
  'PENDIENTE_PROVEIDO',
  'DISPONIBLE_COBRO',
  'COBRADO_TOTAL',
  'OBSERVADO',
  'ANULADO',
])

const mensajeDepositoExistente = (deposito: {
  idDeposito: number
  numeroDeposito: string
  estadoDeposito?: string | null
}): string => {
  const codigo = typeof deposito.estadoDeposito === 'string' ? deposito.estadoDeposito.trim().toUpperCase() : ''
  const base = `Ya existe el depósito #${deposito.idDeposito} (${deposito.numeroDeposito})`
  return ESTADOS_DEPOSITO_CONOCIDOS.has(codigo)
    ? `${base} en estado «${etiquetaEstado(codigo)}».`
    : `${base} registrado en el sistema.`
}

export type ExpSearchMode = 'numero' | 'id'
export type BenSearchMode = 'dni' | 'id'

export interface DepNumCheckMessage {
  variant: 'info' | 'warning' | 'danger'
  text: string
}

const findActiveValidAssociation = (
  historial: AsociacionBeneficiario[],
  nowMs: number = Date.now()
): AsociacionBeneficiario | null => {
  return (
    historial.find((a) => {
      if (a.estadoAsociacion !== 'ACTIVO' || !a.autorizado) return false
      const startMs = Date.parse(a.fechaInicio)
      if (Number.isFinite(startMs) && startMs > nowMs) return false
      if (a.fechaFin) {
        const endMs = Date.parse(a.fechaFin)
        if (Number.isFinite(endMs) && endMs < nowMs) return false
      }
      return true
    }) ?? null
  )
}

/**
 * TASK-100C: textos funcionales por verificación para `mensajeErrorJudicial`. Los redacta el frontend
 * (nunca provienen del backend) y no repiten DNI ni identificadores: el campo conserva el valor ingresado.
 */
const OVERRIDES_VERIFICAR_EXPEDIENTE_NUMERO: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un expediente con el número oficial indicado. Verifique el número e inténtelo nuevamente.',
  validacion: 'El número de expediente indicado no es válido. Revíselo e inténtelo nuevamente.',
}

const OVERRIDES_VERIFICAR_EXPEDIENTE_ID: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un expediente con el código interno indicado. Verifique el código e inténtelo nuevamente.',
  validacion: 'El código interno de expediente indicado no es válido. Revíselo e inténtelo nuevamente.',
}

/** BeneficiarioService.buscarPorDni rechaza un DNI mal formado con IllegalArgumentException (422). */
const DNI_NO_VALIDO = 'El DNI indicado no es válido. Verifique que tenga exactamente 8 dígitos.'

const OVERRIDES_VERIFICAR_BENEFICIARIO_DNI: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un beneficiario con el DNI indicado. Verifique el documento e inténtelo nuevamente.',
  validacion: DNI_NO_VALIDO,
  'regla-negocio': DNI_NO_VALIDO,
}

const OVERRIDES_VERIFICAR_BENEFICIARIO_ID: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un beneficiario con el código interno indicado. Verifique el código e inténtelo nuevamente.',
  validacion: 'El código interno de beneficiario indicado no es válido. Revíselo e inténtelo nuevamente.',
}

const OVERRIDES_VERIFICAR_ASOCIACION: OverridesErrorJudicial = {
  inexistencia: 'No se encontró información de asociación entre el beneficiario y el expediente verificados.',
  validacion: 'No se pudo comprobar la asociación con los datos indicados. Revíselos e inténtelo nuevamente.',
}

const OVERRIDES_VERIFICAR_NUMERO_DEPOSITO: OverridesErrorJudicial = {
  validacion: 'El número de depósito indicado no tiene un formato válido. Revíselo e inténtelo nuevamente.',
}

interface UseDepositoAltaVerificacionesParams {
  canConsultExpediente: boolean
  canConsultBeneficiario: boolean
  canConsultAsociaciones: boolean
}

/**
 * Hook compartido para la verificación segura por identificadores de negocio
 * (número de expediente, DNI de beneficiario, ID explícito y duplicidad de número de depósito)
 * con cancelación mediante AbortController y control de secuencia ante concurrencia.
 */
export const useDepositoAltaVerificaciones = ({
  canConsultExpediente,
  canConsultBeneficiario,
  canConsultAsociaciones,
}: UseDepositoAltaVerificacionesParams) => {
  // Expediente
  const [expSearchMode, setExpSearchMode] = useState<ExpSearchMode>('numero')
  const [expedienteInput, setExpedienteInput] = useState('')
  const [verifiedExp, setVerifiedExp] = useState<ExpedienteJudicial | null>(null)
  const [verifiedExpKey, setVerifiedExpKey] = useState<{ mode: ExpSearchMode; value: string } | null>(null)
  const [verifyingExp, setVerifyingExp] = useState(false)
  const [verifyExpError, setVerifyExpError] = useState<string | null>(null)

  // Beneficiario y asociación
  const [benSearchMode, setBenSearchMode] = useState<BenSearchMode>('dni')
  const [beneficiarioInput, setBeneficiarioInput] = useState('')
  const [verifiedBen, setVerifiedBen] = useState<BeneficiarioJudicial | BeneficiarioBusqueda | null>(null)
  const [verifiedBenKey, setVerifiedBenKey] = useState<{ mode: BenSearchMode; value: string } | null>(null)
  const [verifiedAssoc, setVerifiedAssoc] = useState<AsociacionBeneficiario | null>(null)
  const [verifyingBen, setVerifyingBen] = useState(false)
  const [verifyBenError, setVerifyBenError] = useState<string | null>(null)

  // Duplicidad de número de depósito
  const [numeroDeposito, setNumeroDeposito] = useState('')
  const [checkingDepNum, setCheckingDepNum] = useState(false)
  const [depNumCheckMsg, setDepNumCheckMsg] = useState<DepNumCheckMessage | null>(null)

  // Refs de ciclo de vida, cancelación y secuencia
  const mountedRef = useRef(true)
  const expAbortRef = useRef<AbortController | null>(null)
  const expSeqRef = useRef(0)
  const benAbortRef = useRef<AbortController | null>(null)
  const benSeqRef = useRef(0)
  const depNumAbortRef = useRef<AbortController | null>(null)
  const depNumSeqRef = useRef(0)

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
      expAbortRef.current?.abort()
      benAbortRef.current?.abort()
      depNumAbortRef.current?.abort()
    }
  }, [])

  const invalidateBeneficiarioSearch = useCallback(() => {
    benAbortRef.current?.abort()
    benAbortRef.current = null
    benSeqRef.current += 1
    setVerifyingBen(false)
    setVerifiedBen(null)
    setVerifiedBenKey(null)
    setVerifiedAssoc(null)
    setVerifyBenError(null)
  }, [])

  const invalidateExpedienteSearch = useCallback(() => {
    expAbortRef.current?.abort()
    expAbortRef.current = null
    expSeqRef.current += 1
    setVerifyingExp(false)
    setVerifiedExp(null)
    setVerifiedExpKey(null)
    setVerifyExpError(null)
    // Si cambia el expediente o se reinicia su búsqueda, cualquier asociación previa deja de ser válida.
    benAbortRef.current?.abort()
    benAbortRef.current = null
    benSeqRef.current += 1
    setVerifyingBen(false)
    setVerifiedAssoc(null)
  }, [])

  const invalidateDepNumCheck = useCallback(() => {
    depNumAbortRef.current?.abort()
    depNumAbortRef.current = null
    depNumSeqRef.current += 1
    setCheckingDepNum(false)
    setDepNumCheckMsg(null)
  }, [])

  const parsedExpId = expSearchMode === 'id' ? parsePositiveId(expedienteInput) : null
  // TASK-UX-03 (A): por número solo cuenta un número oficial completo (la máscara inserta los guiones).
  const normalizedExpNumber = expSearchMode === 'numero' ? normalizarNumeroExpediente(expedienteInput) ?? '' : ''
  const currentExpKeyValue = expSearchMode === 'id' ? (parsedExpId !== null ? String(parsedExpId) : '') : normalizedExpNumber

  const isExpVerified =
    verifiedExp !== null &&
    verifiedExpKey !== null &&
    verifiedExpKey.mode === expSearchMode &&
    verifiedExpKey.value !== '' &&
    verifiedExpKey.value === currentExpKeyValue &&
    (expSearchMode === 'id'
      ? parsedExpId === verifiedExp.idExpediente
      : normalizedExpNumber === verifiedExp.numeroExpediente)

  const hasBeneficiarioInput = beneficiarioInput.trim().length > 0
  const parsedBenId = benSearchMode === 'id' ? parsePositiveId(beneficiarioInput) : null
  const normalizedBenDni = benSearchMode === 'dni' ? normalizarDni(beneficiarioInput) : ''
  const currentBenKeyValue =
    benSearchMode === 'id' ? (parsedBenId !== null ? String(parsedBenId) : '') : normalizedBenDni

  const isBenAndAssocVerified =
    !hasBeneficiarioInput ||
    (isExpVerified &&
      verifiedExp !== null &&
      verifiedBen !== null &&
      verifiedBenKey !== null &&
      verifiedBenKey.mode === benSearchMode &&
      verifiedBenKey.value !== '' &&
      verifiedBenKey.value === currentBenKeyValue &&
      verifiedAssoc !== null &&
      verifiedAssoc.idExpediente === verifiedExp.idExpediente &&
      verifiedAssoc.idBeneficiario === verifiedBen.idBeneficiario)

  const handleExpedienteChange = useCallback(
    (value: string) => {
      setExpedienteInput(value)
      invalidateExpedienteSearch()
    },
    [invalidateExpedienteSearch]
  )

  const handleExpSearchModeChange = useCallback(
    (mode: ExpSearchMode) => {
      if (mode === expSearchMode) return
      setExpSearchMode(mode)
      invalidateExpedienteSearch()
    },
    [expSearchMode, invalidateExpedienteSearch]
  )

  const handleBeneficiarioChange = useCallback(
    (value: string) => {
      setBeneficiarioInput(value)
      invalidateBeneficiarioSearch()
    },
    [invalidateBeneficiarioSearch]
  )

  const handleBenSearchModeChange = useCallback(
    (mode: BenSearchMode) => {
      if (mode === benSearchMode) return
      setBenSearchMode(mode)
      // TASK-UX-04E-FIX-01 (H7): DNI e ID interno son criterios incompatibles; el valor del criterio anterior no se
      // reutiliza (un DNI no es un ID de beneficiario, ni al revés).
      setBeneficiarioInput('')
      invalidateBeneficiarioSearch()
    },
    [benSearchMode, invalidateBeneficiarioSearch]
  )

  const handleNumeroDepositoChange = useCallback(
    (value: string) => {
      setNumeroDeposito(value)
      invalidateDepNumCheck()
    },
    [invalidateDepNumCheck]
  )

  const handleVerifyExpediente = useCallback(async () => {
    invalidateExpedienteSearch()

    if (expSearchMode === 'id') {
      if (!parsedExpId) {
        setVerifyExpError('Ingrese un ID de expediente numérico positivo.')
        return
      }
    } else if (!normalizedExpNumber) {
      setVerifyExpError(
        expedienteInput.trim()
          ? 'Complete el número oficial del expediente (ej. 00999-2026-0-0501-JR-CI-01).'
          : 'Ingrese el número oficial del expediente.'
      )
      return
    }

    if (!canConsultExpediente) {
      setVerifyExpError('Su cuenta no tiene autorización para consultar expedientes, por lo que no puede verificar el expediente.')
      return
    }

    const controller = new AbortController()
    expAbortRef.current = controller
    const seq = ++expSeqRef.current
    setVerifyingExp(true)

    try {
      const exp =
        expSearchMode === 'id' && parsedExpId !== null
          ? await judicialService.getExpediente(parsedExpId, controller.signal)
          : await judicialService.getExpedienteByNumero(normalizedExpNumber, controller.signal)

      if (!mountedRef.current || controller.signal.aborted || seq !== expSeqRef.current) return
      setVerifiedExp(exp)
      setVerifiedExpKey({ mode: expSearchMode, value: currentExpKeyValue })
    } catch (err) {
      if (!mountedRef.current || controller.signal.aborted || seq !== expSeqRef.current) return
      // TASK-100C: mensaje institucional; una cancelación devuelve null y no se muestra.
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'consultar expedientes' },
        expSearchMode === 'id' ? OVERRIDES_VERIFICAR_EXPEDIENTE_ID : OVERRIDES_VERIFICAR_EXPEDIENTE_NUMERO
      )
      if (mensaje) setVerifyExpError(mensaje)
    } finally {
      if (mountedRef.current && seq === expSeqRef.current) {
        if (expAbortRef.current === controller) {
          expAbortRef.current = null
        }
        setVerifyingExp(false)
      }
    }
  }, [
    canConsultExpediente,
    currentExpKeyValue,
    expSearchMode,
    invalidateExpedienteSearch,
    expedienteInput,
    normalizedExpNumber,
    parsedExpId,
  ])

  const handleVerifyBeneficiarioYAsociacion = useCallback(async () => {
    invalidateBeneficiarioSearch()

    if (!isExpVerified || !verifiedExp) {
      setVerifyBenError('Primero verifique el expediente antes de comprobar la asociación del beneficiario.')
      return
    }

    if (benSearchMode === 'id') {
      if (!parsedBenId) {
        setVerifyBenError('Ingrese un ID de beneficiario numérico positivo.')
        return
      }
    } else if (!esDniValido(normalizedBenDni)) {
      setVerifyBenError('Ingrese un DNI válido de 8 dígitos.')
      return
    }

    if (!canConsultBeneficiario || !canConsultAsociaciones) {
      setVerifyBenError(
        'Su cuenta no tiene autorización para consultar beneficiarios y asociaciones, por lo que no puede demostrar la asociación activa.'
      )
      return
    }

    const controller = new AbortController()
    benAbortRef.current = controller
    const seq = ++benSeqRef.current
    setVerifyingBen(true)

    // Fase en curso: el 404 del beneficiario y el de su historial de asociación tienen significados distintos.
    let fase: 'beneficiario' | 'asociacion' = 'beneficiario'
    try {
      const ben =
        benSearchMode === 'id' && parsedBenId !== null
          ? await judicialService.getBeneficiario(parsedBenId, controller.signal)
          : await judicialService.buscarBeneficiarioPorDni(normalizedBenDni, controller.signal)

      if (!mountedRef.current || controller.signal.aborted || seq !== benSeqRef.current) return

      fase = 'asociacion'
      const historial = await judicialService.getAsociacionHistorial(
        ben.idBeneficiario,
        verifiedExp.idExpediente,
        controller.signal
      )

      if (!mountedRef.current || controller.signal.aborted || seq !== benSeqRef.current) return

      const activeAssoc = findActiveValidAssociation(historial)
      if (!activeAssoc) {
        setVerifyBenError(
          `El beneficiario #${ben.idBeneficiario} no tiene con el expediente #${verifiedExp.idExpediente} una asociación activa, autorizada y vigente a la fecha.`
        )
        return
      }

      setVerifiedBen(ben)
      setVerifiedBenKey({ mode: benSearchMode, value: currentBenKeyValue })
      setVerifiedAssoc(activeAssoc)
    } catch (err) {
      if (!mountedRef.current || controller.signal.aborted || seq !== benSeqRef.current) return
      // TASK-100C: mensaje institucional; una cancelación devuelve null y no se muestra.
      const overrides =
        fase === 'asociacion'
          ? OVERRIDES_VERIFICAR_ASOCIACION
          : benSearchMode === 'id'
            ? OVERRIDES_VERIFICAR_BENEFICIARIO_ID
            : OVERRIDES_VERIFICAR_BENEFICIARIO_DNI
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar beneficiarios y sus asociaciones' }, overrides)
      if (mensaje) setVerifyBenError(mensaje)
    } finally {
      if (mountedRef.current && seq === benSeqRef.current) {
        if (benAbortRef.current === controller) {
          benAbortRef.current = null
        }
        setVerifyingBen(false)
      }
    }
  }, [
    benSearchMode,
    canConsultAsociaciones,
    canConsultBeneficiario,
    currentBenKeyValue,
    invalidateBeneficiarioSearch,
    isExpVerified,
    normalizedBenDni,
    parsedBenId,
    verifiedExp,
  ])

  const handleCheckNumeroDeposito = useCallback(async () => {
    invalidateDepNumCheck()
    const numClean = normalizarNumeroOficial(numeroDeposito)
    if (!numClean) {
      setDepNumCheckMsg({ variant: 'warning', text: 'Ingrese el número oficial de depósito para verificar.' })
      return
    }

    const controller = new AbortController()
    depNumAbortRef.current = controller
    const seq = ++depNumSeqRef.current
    setCheckingDepNum(true)

    try {
      const existing = await judicialService.getDepositoByNumero(numClean, controller.signal)
      if (!mountedRef.current || controller.signal.aborted || seq !== depNumSeqRef.current) return
      setDepNumCheckMsg({
        variant: 'warning',
        text: mensajeDepositoExistente(existing),
      })
    } catch (err) {
      if (!mountedRef.current || controller.signal.aborted || seq !== depNumSeqRef.current) return
      // Verificación de unicidad: solo un 404 (ApiError) significa «número disponible». Cualquier otro
      // error, incluidos los de red o sin estado, es un fallo real y nunca se presenta como disponibilidad.
      if (clasificarErrorJudicial(err) === 'inexistencia') {
        setDepNumCheckMsg({
          variant: 'info',
          text: `Número "${numClean}" disponible (no existe un depósito previo registrado).`,
        })
        return
      }
      // TASK-100C: mensaje institucional; una cancelación devuelve null y no se muestra.
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar depósitos' }, OVERRIDES_VERIFICAR_NUMERO_DEPOSITO)
      if (mensaje) setDepNumCheckMsg({ variant: 'danger', text: mensaje })
    } finally {
      if (mountedRef.current && seq === depNumSeqRef.current) {
        if (depNumAbortRef.current === controller) {
          depNumAbortRef.current = null
        }
        setCheckingDepNum(false)
      }
    }
  }, [invalidateDepNumCheck, numeroDeposito])

  const resetVerificaciones = useCallback(() => {
    setExpedienteInput('')
    setBeneficiarioInput('')
    setNumeroDeposito('')
    invalidateExpedienteSearch()
    invalidateBeneficiarioSearch()
    invalidateDepNumCheck()
  }, [invalidateBeneficiarioSearch, invalidateDepNumCheck, invalidateExpedienteSearch])

  return {
    expSearchMode,
    expedienteInput,
    parsedExpId,
    normalizedExpNumber,
    verifiedExp,
    verifyingExp,
    verifyExpError,
    isExpVerified,
    benSearchMode,
    beneficiarioInput,
    hasBeneficiarioInput,
    parsedBenId,
    normalizedBenDni,
    verifiedBen,
    verifiedAssoc,
    verifyingBen,
    verifyBenError,
    isBenAndAssocVerified,
    numeroDeposito,
    checkingDepNum,
    depNumCheckMsg,
    handleExpedienteChange,
    handleExpSearchModeChange,
    handleVerifyExpediente,
    handleBeneficiarioChange,
    handleBenSearchModeChange,
    handleVerifyBeneficiarioYAsociacion,
    handleNumeroDepositoChange,
    handleCheckNumeroDeposito,
    resetVerificaciones,
  }
}
