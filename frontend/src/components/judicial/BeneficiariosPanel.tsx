import React, { useEffect, useId, useRef, useState } from 'react'
import { UserPlus, Link2, Search, RotateCcw } from 'lucide-react'
import { Alert } from '../common/Alert'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { Button } from '../common/Button'
import { Input } from '../common/Input'
import { EntradaIdentificador } from '../common/EntradaIdentificador'
import { mensajeErrorJudicial, type OverridesErrorJudicial } from '../../utils/erroresJudiciales'
import { etiquetaEstado } from '../../utils/etiquetasUI'
import { judicialService } from '../../services/judicial.service'
import type { DepositoJudicial } from '../../types/deposito.types'
import type {
  AsociacionBeneficiario,
  BeneficiarioJudicial,
  ExpedienteJudicial,
} from '../../types/expediente.types'
import {
  enmascararDni,
  esDniValido,
  normalizarDni,
  normalizarNumeroOficial,
  parsePositiveId,
} from '../../utils/identificadores'
import { NumeroExpedienteInput } from './NumeroExpedienteInput'
import { normalizarNumeroExpediente } from '../../utils/numeroExpediente'
import {
  validarCorreo,
  validarDni,
  validarNombrePersona,
  validarRelacionExpediente,
  validarTelefono,
  validarTextoInstitucional,
} from '../../utils/validacionesFormulario'
import './judicial-workflows.css'

export interface BeneficiariosPanelProps {
  canRegister: boolean
  canConsultBeneficiario: boolean
  canConsultExpediente: boolean
  canConsultDeposito?: boolean
}

/** TASK-UX-03 (C): la relación es un código en mayúsculas; los espacios se convierten en guion bajo. */
const normalizarRelacion = (valor: string): string => valor.toUpperCase().replace(/\s+/g, '_')

/**
 * Selección verificada de beneficiario: solo los datos necesarios para identificarlo.
 * No conserva correo, teléfono ni dirección aunque el servidor los devuelva.
 */
interface BeneficiarioSeleccionado {
  idBeneficiario: number
  nombres: string
  apellidos: string
  dni: string
  origen: 'dni' | 'id' | 'registro'
}

const aSeleccion = (
  data: { idBeneficiario: number; nombres: string; apellidos: string; dni: string },
  origen: BeneficiarioSeleccionado['origen']
): BeneficiarioSeleccionado => ({
  idBeneficiario: data.idBeneficiario,
  nombres: data.nombres,
  apellidos: data.apellidos,
  dni: data.dni,
  origen,
})

const esAbortError = (err: unknown): boolean => err instanceof Error && err.name === 'AbortError'

/**
 * TASK-100C: textos funcionales por operación para `mensajeErrorJudicial`. Los redacta el frontend
 * (nunca provienen del backend) y no repiten DNI ni identificadores: el campo conserva el valor ingresado.
 * Los conflictos (409) y reglas de negocio (422) solo se concretan cuando el contrato confirma su causa.
 */
/** BeneficiarioService.buscarPorDni rechaza un DNI mal formado con IllegalArgumentException (422). */
const DNI_NO_VALIDO = 'El DNI indicado no es válido. Verifique que tenga exactamente 8 dígitos.'

const OVERRIDES_REGISTRO_BENEFICIARIO: OverridesErrorJudicial = {
  validacion: 'Los datos del beneficiario no son válidos. Revise los campos e inténtelo nuevamente.',
  // BeneficiarioService.registrar: DNI ya registrado (DataIntegrityViolationException → 409).
  conflicto: 'Ya existe un beneficiario registrado con el DNI ingresado. Búsquelo por DNI para utilizarlo.',
}

const OVERRIDES_CONSULTA_BENEFICIARIO_DNI: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un beneficiario con el DNI indicado. Verifique el documento e inténtelo nuevamente.',
  validacion: DNI_NO_VALIDO,
  'regla-negocio': DNI_NO_VALIDO,
}

const OVERRIDES_CONSULTA_BENEFICIARIO_ID: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un beneficiario con el código interno indicado. Verifique el código e inténtelo nuevamente.',
  validacion: 'El código interno de beneficiario indicado no es válido. Revíselo e inténtelo nuevamente.',
}

const OVERRIDES_CONSULTA_EXPEDIENTE_NUMERO: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un expediente con el número oficial indicado. Verifique el número e inténtelo nuevamente.',
  validacion: 'El número de expediente indicado no es válido. Revíselo e inténtelo nuevamente.',
}

const OVERRIDES_CONSULTA_EXPEDIENTE_ID: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un expediente con el código interno indicado. Verifique el código e inténtelo nuevamente.',
  validacion: 'El código interno de expediente indicado no es válido. Revíselo e inténtelo nuevamente.',
}

const OVERRIDES_CONSULTA_DEPOSITO_NUMERO: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un depósito con el número oficial indicado. Verifique el número e inténtelo nuevamente.',
  validacion: 'El número de depósito indicado no es válido. Revíselo e inténtelo nuevamente.',
}

const OVERRIDES_CREAR_ASOCIACION: OverridesErrorJudicial = {
  validacion: 'Los datos de la asociación no son válidos. Revise los campos e inténtelo nuevamente.',
  // AsociacionService.crear: beneficiario o expediente inexistente (404) y asociación activa previa (409).
  inexistencia: 'No se encontró el beneficiario o el expediente seleccionado. Verifíquelos nuevamente antes de asociarlos.',
  conflicto: 'Ya existe una asociación activa entre el beneficiario y el expediente seleccionados.',
}

/**
 * Panel modular de gestión de beneficiarios y creación de asociaciones
 * con expedientes (POST /api/v1/beneficiarios y POST /api/v1/asociaciones).
 * No duplica consulta/revocación de AsociacionesPanel.tsx ni registra PII en logs.
 */
export const BeneficiariosPanel: React.FC<BeneficiariosPanelProps> = ({
  canRegister,
  canConsultBeneficiario,
  canConsultExpediente,
  canConsultDeposito,
}) => {
  const effectiveCanConsultDeposito = canConsultDeposito ?? canConsultBeneficiario
  const regHeadingId = useId()
  const asocHeadingId = useId()
  const dniId = useId()
  const nombresId = useId()
  const apellidosId = useId()
  const telefonoId = useId()
  const correoId = useId()
  const direccionId = useId()
  const asocBenefId = useId()
  const asocExpId = useId()
  const asocRelId = useId()
  const asocObsId = useId()

  // Estado formulario de beneficiario
  const [dni, setDni] = useState('')
  const [nombres, setNombres] = useState('')
  const [apellidos, setApellidos] = useState('')
  const [telefono, setTelefono] = useState('')
  const [correo, setCorreo] = useState('')
  const [direccion, setDireccion] = useState('')
  const [benefTocados, setBenefTocados] = useState<Record<string, boolean>>({})
  const [submittingBenef, setSubmittingBenef] = useState(false)
  const submittingBenefRef = useRef(false)
  const [benefError, setBenefError] = useState<string | null>(null)
  const [benefCreated, setBenefCreated] = useState<BeneficiarioJudicial | null>(null)

  // Estado formulario de asociación y vistas previas de verificación
  const [asocBenefDniInput, setAsocBenefDniInput] = useState('')
  const [asocExpNumInput, setAsocExpNumInput] = useState('')
  const [asocBenefInput, setAsocBenefInput] = useState('')
  const [asocExpInput, setAsocExpInput] = useState('')
  const [relacionExpediente, setRelacionExpediente] = useState('DEMANDANTE')
  const [observacion, setObservacion] = useState('')
  const [asocTocados, setAsocTocados] = useState<Record<string, boolean>>({})
  const [asocIntentado, setAsocIntentado] = useState(false)

  const [previewBenef, setPreviewBenef] = useState<BeneficiarioSeleccionado | null>(null)
  const [loadingPreviewBenef, setLoadingPreviewBenef] = useState(false)
  const [previewBenefError, setPreviewBenefError] = useState<string | null>(null)

  const [previewExp, setPreviewExp] = useState<ExpedienteJudicial | null>(null)
  const [loadingPreviewExp, setLoadingPreviewExp] = useState(false)
  const [previewExpError, setPreviewExpError] = useState<string | null>(null)
  /**
   * TASK-110 (C2): indica que el ID de expediente del formulario lo completó la búsqueda por número.
   * Si se edita el número buscado, ese ID deja de corresponder a la búsqueda vigente y se borra.
   */
  const expIdDesdeNumeroRef = useRef(false)

  const mountedRef = useRef(true)
  const lookupBenefAbortRef = useRef<AbortController | null>(null)
  const lookupExpAbortRef = useRef<AbortController | null>(null)
  const lookupDepAbortRef = useRef<AbortController | null>(null)
  const depLookupSeqRef = useRef(0)

  const [depNumeroLookup, setDepNumeroLookup] = useState('')
  const [loadingDepLookup, setLoadingDepLookup] = useState(false)
  const [depLookupError, setDepLookupError] = useState<string | null>(null)
  const [depLookupResult, setDepLookupResult] = useState<DepositoJudicial | null>(null)

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
      depLookupSeqRef.current += 1
      lookupBenefAbortRef.current?.abort()
      lookupExpAbortRef.current?.abort()
      lookupDepAbortRef.current?.abort()
    }
  }, [])

  const [submittingAsoc, setSubmittingAsoc] = useState(false)
  const submittingAsocRef = useRef(false)
  const [asocError, setAsocError] = useState<string | null>(null)
  const [asocCreated, setAsocCreated] = useState<AsociacionBeneficiario | null>(null)
  const [asocCreadaResumen, setAsocCreadaResumen] = useState<{
    beneficiario: string
    expediente: string
    relacion: string
  } | null>(null)

  /**
   * Las búsquedas por DNI y por ID compiten por el mismo campo (ID de beneficiario) y la misma
   * vista previa: comparten un único controlador para que solo la última consulta pueda escribir.
   */
  const cancelarConsultaBeneficiario = () => {
    lookupBenefAbortRef.current?.abort()
    lookupBenefAbortRef.current = null
    setLoadingPreviewBenef(false)
  }

  const iniciarConsultaBeneficiario = (): AbortController => {
    lookupBenefAbortRef.current?.abort()
    const controller = new AbortController()
    lookupBenefAbortRef.current = controller
    setLoadingPreviewBenef(true)
    return controller
  }

  const finalizarConsultaBeneficiario = (controller: AbortController) => {
    if (lookupBenefAbortRef.current === controller) {
      lookupBenefAbortRef.current = null
      setLoadingPreviewBenef(false)
    }
  }

  /** Igual que en beneficiarios: número oficial e ID de expediente comparten controlador. */
  const cancelarConsultaExpediente = () => {
    lookupExpAbortRef.current?.abort()
    lookupExpAbortRef.current = null
    setLoadingPreviewExp(false)
  }

  const iniciarConsultaExpediente = (): AbortController => {
    lookupExpAbortRef.current?.abort()
    const controller = new AbortController()
    lookupExpAbortRef.current = controller
    setLoadingPreviewExp(true)
    return controller
  }

  const finalizarConsultaExpediente = (controller: AbortController) => {
    if (lookupExpAbortRef.current === controller) {
      lookupExpAbortRef.current = null
      setLoadingPreviewExp(false)
    }
  }

  /** Editar el DNI invalida de inmediato la selección y la vista previa obtenidas con otro valor. */
  const handleAsocBenefDniChange = (value: string) => {
    setAsocBenefDniInput(value)
    cancelarConsultaBeneficiario()
    setPreviewBenefError(null)
    if (previewBenef) {
      setPreviewBenef(null)
      if (previewBenef.origen === 'dni') {
        setAsocBenefInput('')
      }
    }
  }

  /** Editar el ID invalida la vista previa si deja de corresponder al beneficiario verificado. */
  const handleAsocBenefIdChange = (value: string) => {
    setAsocBenefInput(value)
    cancelarConsultaBeneficiario()
    setPreviewBenefError(null)
    if (previewBenef && parsePositiveId(value) !== previewBenef.idBeneficiario) {
      setPreviewBenef(null)
    }
  }

  /** Editar el número buscado invalida de inmediato la selección del expediente obtenida con otro valor. */
  const handleAsocExpNumChange = (value: string) => {
    setAsocExpNumInput(value)
    cancelarConsultaExpediente()
    setPreviewExpError(null)
    setPreviewExp(null)
    if (expIdDesdeNumeroRef.current) {
      expIdDesdeNumeroRef.current = false
      setAsocExpInput('')
    }
  }

  const handleAsocExpIdChange = (value: string) => {
    expIdDesdeNumeroRef.current = false
    setAsocExpInput(value)
    cancelarConsultaExpediente()
    setPreviewExpError(null)
    if (previewExp && parsePositiveId(value) !== previewExp.idExpediente) {
      setPreviewExp(null)
    }
  }

  /** El envío solo procede si el ID del campo coincide con la selección verificada en pantalla. */
  const selectedBenefId = parsePositiveId(asocBenefInput)
  const benefSeleccionVerificada =
    previewBenef !== null && !loadingPreviewBenef && selectedBenefId === previewBenef.idBeneficiario

  /** TASK-110 (C2): el expediente sigue la misma regla que el beneficiario. */
  const selectedExpId = parsePositiveId(asocExpInput)
  const expSeleccionVerificada =
    previewExp !== null && !loadingPreviewExp && selectedExpId === previewExp.idExpediente

  /** TASK-UX-03 (F): validación reactiva; las reglas equivalen a RegistrarBeneficiarioRequest (backend). */
  const validateBeneficiarioForm = (): Record<string, string> => {
    const errors: Record<string, string> = {}
    const poner = (campo: string, error: string | null) => {
      if (error) errors[campo] = error
    }
    poner('dni', validarDni(dni))
    poner('nombres', validarNombrePersona(nombres, { max: 100, etiqueta: 'Los nombres', plural: true }))
    poner('apellidos', validarNombrePersona(apellidos, { max: 100, etiqueta: 'Los apellidos', plural: true }))
    poner('telefono', validarTelefono(telefono))
    poner('correo', validarCorreo(correo))
    poner('direccion', validarTextoInstitucional(direccion, { obligatorio: false, max: 255, etiqueta: 'La dirección', femenino: true }))
    return errors
  }

  const benefErrores = validateBeneficiarioForm()
  const benefValido = Object.keys(benefErrores).length === 0
  const benefErrorVisible = (campo: string): string | undefined => (benefTocados[campo] ? benefErrores[campo] : undefined)
  const tocarBenef = (campo: string) => setBenefTocados((t) => (t[campo] ? t : { ...t, [campo]: true }))

  const handleCreateBeneficiario = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!canRegister || submittingBenefRef.current) return

    setBenefError(null)
    setBenefCreated(null)

    if (!benefValido) {
      setBenefTocados({ dni: true, nombres: true, apellidos: true, telefono: true, correo: true, direccion: true })
      return
    }

    submittingBenefRef.current = true
    setSubmittingBenef(true)
    try {
      const created = await judicialService.crearBeneficiario({
        dni: dni.trim(),
        nombres: nombres.trim().replace(/\s+/g, ' '),
        apellidos: apellidos.trim().replace(/\s+/g, ' '),
        telefono: telefono.trim() || undefined,
        correo: correo.trim() || undefined,
        direccion: direccion.trim() || undefined,
      })
      setBenefCreated(created)
      cancelarConsultaBeneficiario()
      setPreviewBenef(aSeleccion(created, 'registro'))
      setPreviewBenefError(null)
      setAsocBenefInput(String(created.idBeneficiario))
      setDni('')
      setNombres('')
      setApellidos('')
      setTelefono('')
      setCorreo('')
      setDireccion('')
      setBenefTocados({})
    } catch (err) {
      const mensaje = mensajeErrorJudicial(err, { accion: 'registrar beneficiarios' }, OVERRIDES_REGISTRO_BENEFICIARIO)
      if (mensaje) setBenefError(mensaje)
    } finally {
      submittingBenefRef.current = false
      setSubmittingBenef(false)
    }
  }

  const handleLookupBeneficiarioPorDni = async () => {
    setPreviewBenefError(null)
    setPreviewBenef(null)
    const dniClean = normalizarDni(asocBenefDniInput)
    if (!esDniValido(dniClean)) {
      cancelarConsultaBeneficiario()
      setPreviewBenefError('Ingrese un DNI válido de exactamente 8 dígitos numéricos para buscar.')
      return
    }
    const controller = iniciarConsultaBeneficiario()
    try {
      const data = await judicialService.buscarBeneficiarioPorDni(dniClean, controller.signal)
      if (controller.signal.aborted) return
      setPreviewBenef(aSeleccion(data, 'dni'))
      setAsocBenefInput(String(data.idBeneficiario))
    } catch (err) {
      if (controller.signal.aborted || esAbortError(err)) return
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar beneficiarios' }, OVERRIDES_CONSULTA_BENEFICIARIO_DNI)
      if (mensaje) setPreviewBenefError(mensaje)
    } finally {
      finalizarConsultaBeneficiario(controller)
    }
  }

  const handleLookupExpedientePorNumero = async () => {
    setPreviewExpError(null)
    setPreviewExp(null)
    // TASK-UX-03 (A): solo se busca un número oficial completo (la máscara inserta los guiones).
    const numClean = normalizarNumeroExpediente(asocExpNumInput)
    if (!numClean) {
      cancelarConsultaExpediente()
      setPreviewExpError(
        asocExpNumInput.trim()
          ? 'Complete el número oficial del expediente (ej. 00999-2026-0-0501-JR-CI-01).'
          : 'Ingrese el número oficial del expediente para buscar.'
      )
      return
    }
    const controller = iniciarConsultaExpediente()
    try {
      const data = await judicialService.getExpedienteByNumero(numClean, controller.signal)
      if (controller.signal.aborted) return
      setPreviewExp(data)
      expIdDesdeNumeroRef.current = true
      setAsocExpInput(String(data.idExpediente))
    } catch (err) {
      if (controller.signal.aborted || esAbortError(err)) return
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar expedientes' }, OVERRIDES_CONSULTA_EXPEDIENTE_NUMERO)
      if (mensaje) setPreviewExpError(mensaje)
    } finally {
      finalizarConsultaExpediente(controller)
    }
  }

  const invalidateDepositoLookup = () => {
    lookupDepAbortRef.current?.abort()
    lookupDepAbortRef.current = null
    depLookupSeqRef.current += 1
    setLoadingDepLookup(false)
    setDepLookupError(null)
    setDepLookupResult(null)
  }

  const handleLookupDepositoPorNumero = async () => {
    if (!effectiveCanConsultDeposito) return
    invalidateDepositoLookup()
    const numClean = normalizarNumeroOficial(depNumeroLookup)
    if (!numClean) {
      setDepLookupError('Ingrese el número oficial del depósito para consultar.')
      return
    }
    const controller = new AbortController()
    lookupDepAbortRef.current = controller
    depLookupSeqRef.current += 1
    const seq = depLookupSeqRef.current

    setLoadingDepLookup(true)
    try {
      const dep = await judicialService.getDepositoByNumero(numClean, controller.signal)
      if (!mountedRef.current || controller.signal.aborted || seq !== depLookupSeqRef.current) return
      setDepLookupResult(dep)
    } catch (err) {
      if (!mountedRef.current || controller.signal.aborted || seq !== depLookupSeqRef.current || esAbortError(err)) {
        return
      }
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar depósitos' }, OVERRIDES_CONSULTA_DEPOSITO_NUMERO)
      if (mensaje) setDepLookupError(mensaje)
    } finally {
      if (mountedRef.current && seq === depLookupSeqRef.current) {
        if (lookupDepAbortRef.current === controller) {
          lookupDepAbortRef.current = null
        }
        setLoadingDepLookup(false)
      }
    }
  }

  const handleLookupBeneficiario = async () => {
    setPreviewBenefError(null)
    setPreviewBenef(null)
    const id = parsePositiveId(asocBenefInput)
    if (!id) {
      cancelarConsultaBeneficiario()
      setPreviewBenefError('Ingrese un ID de beneficiario numérico positivo para verificar sus datos.')
      return
    }
    const controller = iniciarConsultaBeneficiario()
    try {
      const data = await judicialService.getBeneficiario(id, controller.signal)
      if (controller.signal.aborted) return
      if (data.idBeneficiario !== id) {
        setPreviewBenefError('La respuesta del servidor no corresponde al beneficiario solicitado.')
        return
      }
      setPreviewBenef(aSeleccion(data, 'id'))
    } catch (err) {
      if (controller.signal.aborted || esAbortError(err)) return
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar beneficiarios' }, OVERRIDES_CONSULTA_BENEFICIARIO_ID)
      if (mensaje) setPreviewBenefError(mensaje)
    } finally {
      finalizarConsultaBeneficiario(controller)
    }
  }

  const handleLookupExpediente = async () => {
    setPreviewExpError(null)
    setPreviewExp(null)
    const id = parsePositiveId(asocExpInput)
    if (!id) {
      cancelarConsultaExpediente()
      setPreviewExpError('Ingrese un ID de expediente numérico positivo para verificar la causa.')
      return
    }
    const controller = iniciarConsultaExpediente()
    try {
      const data = await judicialService.getExpediente(id, controller.signal)
      if (controller.signal.aborted) return
      if (data.idExpediente !== id) {
        setPreviewExpError('La respuesta del servidor no corresponde al expediente solicitado.')
        return
      }
      setPreviewExp(data)
    } catch (err) {
      if (controller.signal.aborted || esAbortError(err)) return
      const mensaje = mensajeErrorJudicial(err, { accion: 'consultar expedientes' }, OVERRIDES_CONSULTA_EXPEDIENTE_ID)
      if (mensaje) setPreviewExpError(mensaje)
    } finally {
      finalizarConsultaExpediente(controller)
    }
  }

  const validateAsociacionForm = (): Record<string, string> => {
    const errors: Record<string, string> = {}
    if (!selectedBenefId) {
      errors.idBeneficiario = 'El ID del beneficiario debe ser un entero positivo.'
    } else if (!benefSeleccionVerificada) {
      errors.idBeneficiario =
        'Verifique el beneficiario (por DNI o por ID) y confirme sus datos antes de crear la asociación.'
    }
    if (loadingPreviewExp) {
      errors.idExpediente = 'Espere a que termine la búsqueda del expediente antes de crear la asociación.'
    } else if (!selectedExpId) {
      errors.idExpediente = 'El ID del expediente debe ser un entero positivo.'
    } else if (!expSeleccionVerificada) {
      errors.idExpediente = canConsultExpediente
        ? 'Verifique el expediente (por número o por ID) y confirme sus datos antes de crear la asociación.'
        : 'Su cuenta no puede verificar expedientes, por lo que no es posible crear la asociación.'
    }
    const errorRelacion = validarRelacionExpediente(relacionExpediente)
    if (errorRelacion) errors.relacionExpediente = errorRelacion
    const errorObservacion = validarTextoInstitucional(observacion, {
      obligatorio: false,
      max: 255,
      etiqueta: 'La observación',
      femenino: true,
    })
    if (errorObservacion) errors.observacion = errorObservacion
    return errors
  }

  const asocErrores = validateAsociacionForm()
  const asocValida = Object.keys(asocErrores).length === 0
  const asocErrorVisible = (campo: string): string | undefined =>
    asocTocados[campo] || asocIntentado ? asocErrores[campo] : undefined
  const tocarAsoc = (campo: string) => setAsocTocados((t) => (t[campo] ? t : { ...t, [campo]: true }))

  /** TASK-UX-03 (C): libera la selección verificada para elegir otro beneficiario o expediente. */
  const handleCambiarBeneficiario = () => {
    cancelarConsultaBeneficiario()
    setPreviewBenef(null)
    setPreviewBenefError(null)
    setAsocBenefInput('')
    setAsocBenefDniInput('')
  }

  const handleCambiarExpediente = () => {
    cancelarConsultaExpediente()
    expIdDesdeNumeroRef.current = false
    setPreviewExp(null)
    setPreviewExpError(null)
    setAsocExpInput('')
    setAsocExpNumInput('')
  }

  const handleCreateAsociacion = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!canRegister || submittingAsocRef.current) return

    setAsocError(null)
    setAsocCreated(null)

    setAsocIntentado(true)
    if (!asocValida) return

    if (!previewBenef || !benefSeleccionVerificada || !previewExp || !expSeleccionVerificada) return
    // Se envían los IDs de las selecciones verificadas que se muestran en pantalla, no el texto libre de los campos.
    const idBeneficiario = previewBenef.idBeneficiario
    const idExpediente = previewExp.idExpediente

    submittingAsocRef.current = true
    setSubmittingAsoc(true)
    try {
      const created = await judicialService.crearAsociacion({
        idBeneficiario,
        idExpediente,
        relacionExpediente: relacionExpediente.trim().toUpperCase(),
        observacion: observacion.trim() || undefined,
        // TASK-UX-03 (C): el backend comprueba que los IDs correspondan a los registros verificados.
        numeroExpedienteVerificado: previewExp.numeroExpediente,
        dniBeneficiarioVerificado: previewBenef.dni,
      })
      setAsocCreated(created)
      setAsocCreadaResumen({
        beneficiario: `${previewBenef.nombres} ${previewBenef.apellidos} (DNI ${enmascararDni(previewBenef.dni)})`,
        expediente: previewExp.numeroExpediente,
        relacion: created.relacionExpediente ?? relacionExpediente.trim().toUpperCase(),
      })
      setObservacion('')
      setAsocTocados({})
      setAsocIntentado(false)
    } catch (err) {
      const mensaje = mensajeErrorJudicial(err, { accion: 'crear asociaciones' }, OVERRIDES_CREAR_ASOCIACION)
      if (mensaje) setAsocError(mensaje)
    } finally {
      submittingAsocRef.current = false
      setSubmittingAsoc(false)
    }
  }

  return (
    <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))', gap: '2rem' }}>
      {/* Bloque 1: Registro de Beneficiario (solo DEPOSITO_REGISTRAR) */}
      {canRegister && (
        <section className="pj-card" aria-labelledby={regHeadingId}>
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '0.5rem' }}>
            <UserPlus size={18} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
            <h2 id={regHeadingId} style={{ fontSize: '1.25rem', margin: 0 }}>
              Registrar Beneficiario
            </h2>
          </div>
          <p style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)', marginBottom: '1.25rem' }}>
            Registra un beneficiario en el sistema judicial con DNI único de 8 dígitos.
          </p>

          {benefCreated && (
            <Alert variant="success" title="Beneficiario registrado" style={{ marginBottom: '1rem' }}>
              <strong>
                {benefCreated.nombres} {benefCreated.apellidos}
              </strong>{' '}
              (DNI {enmascararDni(benefCreated.dni)}) quedó registrado y seleccionado para la asociación.
            </Alert>
          )}

          {benefError && (
            <Alert variant="danger" style={{ marginBottom: '1rem' }}>
              {benefError}
            </Alert>
          )}

          <form onSubmit={handleCreateBeneficiario} noValidate>
            <EntradaIdentificador
              tipo="dni"
              id={dniId}
              label="DNI (8 dígitos)"
              value={dni}
              onValorChange={(valor) => {
                tocarBenef('dni')
                setDni(valor)
              }}
              placeholder="Ej. 45128934"
              error={benefErrorVisible('dni')}
              required
            />

            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: '0.75rem' }}>
              <Input
                id={nombresId}
                label="Nombres"
                value={nombres}
                onChange={(e) => {
                tocarBenef('nombres')
                setNombres(e.target.value)
              }}
                maxLength={100}
                error={benefErrorVisible('nombres')}
                required
              />
              <Input
                id={apellidosId}
                label="Apellidos"
                value={apellidos}
                onChange={(e) => {
                tocarBenef('apellidos')
                setApellidos(e.target.value)
              }}
                maxLength={100}
                error={benefErrorVisible('apellidos')}
                required
              />
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: '0.75rem' }}>
              <Input
                id={telefonoId}
                label="Teléfono (opcional)"
                value={telefono}
                onChange={(e) => {
                tocarBenef('telefono')
                setTelefono(e.target.value)
              }}
                maxLength={20}
                error={benefErrorVisible('telefono')}
              />
              <Input
                id={correoId}
                label="Correo electrónico (opcional)"
                type="email"
                value={correo}
                onChange={(e) => {
                tocarBenef('correo')
                setCorreo(e.target.value)
              }}
                maxLength={150}
                error={benefErrorVisible('correo')}
              />
            </div>

            <Input
              id={direccionId}
              label="Dirección (opcional)"
              value={direccion}
              onChange={(e) => {
                tocarBenef('direccion')
                setDireccion(e.target.value)
              }}
              maxLength={255}
              error={benefErrorVisible('direccion')}
            />

            <Button type="submit" variant="primary" loading={submittingBenef} disabled={submittingBenef || !benefValido}>
              Registrar Beneficiario
            </Button>
          </form>
        </section>
      )}

      {/* Bloque 2: Consulta de Beneficiario + Creación de Asociación */}
      <section className="pj-card" aria-labelledby={asocHeadingId}>
        <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '0.5rem' }}>
          <Link2 size={18} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
          <h2 id={asocHeadingId} style={{ fontSize: '1.25rem', margin: 0 }}>
            {canRegister ? 'Asociar Beneficiario a Expediente' : 'Consultar Beneficiario'}
          </h2>
        </div>
        <p style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)', marginBottom: '1.25rem' }}>
          Verifique los datos identificativos del beneficiario y del expediente antes de confirmar la vinculación.
        </p>

        {asocCreated && (
          <Alert variant="success" title="Asociación confirmada por el servidor" style={{ marginBottom: '1rem' }}>
            <div>
              {asocCreadaResumen ? (
                <>
                  <strong>{asocCreadaResumen.beneficiario}</strong> quedó asociado al expediente{' '}
                  <strong>{asocCreadaResumen.expediente}</strong> como {asocCreadaResumen.relacion}.
                </>
              ) : (
                'Asociación creada.'
              )}
            </div>
            <div style={{ marginTop: '0.35rem', display: 'flex', gap: '0.5rem', alignItems: 'center', flexWrap: 'wrap' }}>
              <Badge variant={mapEstadoToBadgeVariant(asocCreated.estadoAsociacion)}>
                {etiquetaEstado(asocCreated.estadoAsociacion)}
              </Badge>
              <span>Autorizado para consulta: {asocCreated.autorizado ? 'Sí' : 'No'}</span>
            </div>
          </Alert>
        )}

        {asocError && (
          <Alert variant="danger" style={{ marginBottom: '1rem' }}>
            {asocError}
          </Alert>
        )}

        <form onSubmit={handleCreateAsociacion} noValidate>
          {canConsultBeneficiario && (
            <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'flex-end' }}>
              <div style={{ flex: 1 }}>
                <EntradaIdentificador
                  tipo="dni"
                  id={`${asocBenefId}-dni`}
                  label="Buscar Beneficiario por DNI"
                  value={asocBenefDniInput}
                  onValorChange={handleAsocBenefDniChange}
                  placeholder="Ej. 12345678 (8 dígitos)"
                  readOnly={benefSeleccionVerificada}
                  aria-readonly={benefSeleccionVerificada || undefined}
                />
              </div>
              {benefSeleccionVerificada ? (
                <Button type="button" variant="secondary" size="sm" onClick={handleCambiarBeneficiario} style={{ marginBottom: '1rem' }}>
                  <RotateCcw size={14} aria-hidden="true" />
                  <span>Cambiar beneficiario</span>
                </Button>
              ) : (
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  loading={loadingPreviewBenef}
                  onClick={() => void handleLookupBeneficiarioPorDni()}
                  style={{ marginBottom: '1rem' }}
                >
                  <Search size={14} aria-hidden="true" />
                  <span>Buscar por DNI</span>
                </Button>
              )}
            </div>
          )}

          <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'flex-end' }}>
            <div style={{ flex: 1 }}>
              <EntradaIdentificador
                tipo="id-interno"
                id={asocBenefId}
                label="ID de Beneficiario"
                value={asocBenefInput}
                onValorChange={(valor) => {
                  tocarAsoc('idBeneficiario')
                  handleAsocBenefIdChange(valor)
                }}
                placeholder="Ej. 2"
                readOnly={benefSeleccionVerificada}
                aria-readonly={benefSeleccionVerificada || undefined}
                error={canRegister ? asocErrorVisible('idBeneficiario') : undefined}
                required
              />
            </div>
            {canConsultBeneficiario && !benefSeleccionVerificada && (
              <Button
                type="button"
                variant="secondary"
                size="sm"
                loading={loadingPreviewBenef}
                onClick={() => void handleLookupBeneficiario()}
                style={{ marginBottom: '1rem' }}
              >
                <Search size={14} aria-hidden="true" />
                <span>Verificar Beneficiario</span>
              </Button>
            )}
          </div>

          {previewBenefError && (
            <Alert variant="warning" style={{ marginBottom: '1rem' }}>
              {previewBenefError}
            </Alert>
          )}

          {previewBenef && (
            <div
              data-testid="beneficiario-preview"
              style={{
                padding: '0.75rem 1rem',
                marginBottom: '1rem',
                backgroundColor: 'var(--pj-bg)',
                border: '1px solid var(--pj-border)',
                borderRadius: 'var(--radius-sm)',
                fontSize: '0.85rem',
              }}
            >
              <div>
                <strong>Beneficiario:</strong> {previewBenef.nombres} {previewBenef.apellidos}
              </div>
              <div>
                <strong>DNI:</strong> {enmascararDni(previewBenef.dni)}
              </div>
            </div>
          )}

          {canRegister && (
            <>
              {canConsultExpediente && (
                <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'flex-end' }}>
                  <div style={{ flex: 1 }}>
                    <NumeroExpedienteInput
                      id={`${asocExpId}-numero`}
                      label="Buscar Expediente por Número"
                      value={asocExpNumInput}
                      onChange={handleAsocExpNumChange}
                      required={false}
                      readOnly={expSeleccionVerificada}
                    />
                  </div>
                  {expSeleccionVerificada ? (
                    <Button type="button" variant="secondary" size="sm" onClick={handleCambiarExpediente} style={{ marginBottom: '1rem' }}>
                      <RotateCcw size={14} aria-hidden="true" />
                      <span>Cambiar expediente</span>
                    </Button>
                  ) : (
                    <Button
                      type="button"
                      variant="secondary"
                      size="sm"
                      loading={loadingPreviewExp}
                      onClick={() => void handleLookupExpedientePorNumero()}
                      style={{ marginBottom: '1rem' }}
                    >
                      <Search size={14} aria-hidden="true" />
                      <span>Buscar por N°</span>
                    </Button>
                  )}
                </div>
              )}

              <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'flex-end' }}>
                <div style={{ flex: 1 }}>
                  <EntradaIdentificador
                    tipo="id-interno"
                    id={asocExpId}
                    label="ID de Expediente"
                    value={asocExpInput}
                    onValorChange={(valor) => {
                      tocarAsoc('idExpediente')
                      handleAsocExpIdChange(valor)
                    }}
                    placeholder="Ej. 2"
                    readOnly={expSeleccionVerificada}
                    aria-readonly={expSeleccionVerificada || undefined}
                    error={asocErrorVisible('idExpediente')}
                    required
                  />
                </div>
                {canConsultExpediente && !expSeleccionVerificada && (
                  <Button
                    type="button"
                    variant="secondary"
                    size="sm"
                    loading={loadingPreviewExp}
                    onClick={() => void handleLookupExpediente()}
                    style={{ marginBottom: '1rem' }}
                  >
                    <Search size={14} aria-hidden="true" />
                    <span>Verificar Expediente</span>
                  </Button>
                )}
              </div>

              {previewExpError && (
                <Alert variant="warning" style={{ marginBottom: '1rem' }}>
                  {previewExpError}
                </Alert>
              )}

              {previewExp && (
                <div
                  data-testid="expediente-preview"
                  style={{
                    padding: '0.75rem 1rem',
                    marginBottom: '1rem',
                    backgroundColor: 'var(--pj-bg)',
                    border: '1px solid var(--pj-border)',
                    borderRadius: 'var(--radius-sm)',
                    fontSize: '0.85rem',
                  }}
                >
                  <div>
                    <strong>Expediente:</strong> {previewExp.numeroExpediente}
                  </div>
                  <div>
                    <strong>Estado:</strong> {etiquetaEstado(previewExp.estado)}
                    {previewExp.materia ? ` • ${previewExp.materia}` : ''}
                  </div>
                </div>
              )}

              <Input
                id={asocRelId}
                label="Relación con el Expediente"
                value={relacionExpediente}
                onChange={(e) => {
                  tocarAsoc('relacionExpediente')
                  setRelacionExpediente(normalizarRelacion(e.target.value))
                }}
                placeholder="Ej. DEMANDANTE"
                maxLength={50}
                autoCapitalize="characters"
                spellCheck={false}
                helperText="Código en mayúsculas (letras y guion bajo), por ejemplo DEMANDANTE."
                error={asocErrorVisible('relacionExpediente')}
                required
              />

              <Input
                id={asocObsId}
                label="Observación (opcional)"
                value={observacion}
                onChange={(e) => {
                  tocarAsoc('observacion')
                  setObservacion(e.target.value)
                }}
                maxLength={255}
                error={asocErrorVisible('observacion')}
              />

              {/* Al pulsar con datos incompletos se muestran todos los errores pendientes (no se envía nada). */}
              <Button type="submit" variant="primary" loading={submittingAsoc} disabled={submittingAsoc}>
                Crear Asociación
              </Button>
            </>
          )}
        </form>
      </section>

      {effectiveCanConsultDeposito && (
        <section className="pj-card">
          <h2 style={{ fontSize: '1.15rem', marginBottom: '0.5rem' }}>Consultar Depósito por Número</h2>
          <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'flex-end', flexWrap: 'wrap' }}>
            <div style={{ flex: 1, minWidth: '220px' }}>
              <Input
                id={`${asocBenefId}-dep-numero`}
                label="Número de Depósito"
                value={depNumeroLookup}
                onChange={(e) => {
                  setDepNumeroLookup(e.target.value)
                  invalidateDepositoLookup()
                }}
                maxLength={50}
                placeholder="Ej. DEP-2026-0001"
              />
            </div>
            <Button
              type="button"
              variant="secondary"
              size="sm"
              loading={loadingDepLookup}
              onClick={() => void handleLookupDepositoPorNumero()}
              style={{ marginBottom: '1rem' }}
            >
              <Search size={14} aria-hidden="true" />
              <span>Consultar Depósito</span>
            </Button>
          </div>
          {depLookupError && (
            <Alert variant="warning" style={{ marginBottom: '0.75rem' }}>
              {depLookupError}
            </Alert>
          )}
          {depLookupResult && (
            <div
              data-testid="beneficiarios-deposito-preview"
              style={{
                padding: '0.75rem 1rem',
                backgroundColor: 'var(--pj-bg)',
                border: '1px solid var(--pj-border)',
                borderRadius: 'var(--radius-sm)',
                fontSize: '0.85rem',
              }}
            >
              <strong>Depósito:</strong> {depLookupResult.numeroDeposito} •{' '}
              <Badge variant={mapEstadoToBadgeVariant(depLookupResult.estadoDeposito)}>
                {etiquetaEstado(depLookupResult.estadoDeposito)}
              </Badge>{' '}
              • {depLookupResult.moneda} {depLookupResult.monto}
            </div>
          )}
        </section>
      )}
    </div>
  )
}
