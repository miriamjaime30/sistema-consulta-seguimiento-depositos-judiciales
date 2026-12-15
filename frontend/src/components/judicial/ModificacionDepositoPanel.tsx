import React, { useEffect, useId, useRef, useState } from 'react'
import { FileEdit, Search, Lock, RotateCcw } from 'lucide-react'
import { Alert } from '../common/Alert'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { Button } from '../common/Button'
import { Input } from '../common/Input'
import { EntradaIdentificador } from '../common/EntradaIdentificador'
import { ConfirmActionDialog, type ConfirmSummaryItem } from './ConfirmActionDialog'
import { mensajeErrorJudicial, type OverridesErrorJudicial } from '../../utils/erroresJudiciales'
import { etiquetaEstado } from '../../utils/etiquetasUI'
import { judicialService } from '../../services/judicial.service'
import { normalizarNumeroOficial, parsePositiveId } from '../../utils/identificadores'
import type { DepositoJudicial, DepositoVersion } from '../../types/deposito.types'
import type { SolicitudCambio } from '../../types/expediente.types'
import { validarNombrePersona, validarTextoInstitucional } from '../../utils/validacionesFormulario'
import './judicial-workflows.css'

/**
 * TASK-100D: textos funcionales para `mensajeErrorJudicial`. Los redacta el frontend.
 * La carga tiene dos fases: el depósito y su versión vigente. DepositoService.obtenerVersionVigente
 * responde 404 cuando no hay versión vigente, lo que no significa que el depósito no exista.
 */
const OVERRIDES_CARGA_DEPOSITO_NUMERO: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un depósito con el número oficial indicado. Verifique el número e inténtelo nuevamente.',
  validacion: 'El número de depósito indicado no es válido. Revíselo e inténtelo nuevamente.',
}

const OVERRIDES_CARGA_DEPOSITO_ID: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un depósito con el código interno indicado. Verifique el código e inténtelo nuevamente.',
  validacion: 'El código interno de depósito indicado no es válido. Revíselo e inténtelo nuevamente.',
}

const OVERRIDES_CARGA_VERSION_VIGENTE: OverridesErrorJudicial = {
  inexistencia:
    'No se pudo obtener la versión vigente del depósito, por lo que no es posible solicitar su modificación.',
  validacion: 'No se pudo consultar la versión vigente del depósito con los datos indicados.',
}

/**
 * SolicitudCambioService.registrarMutacionDepositoInterna: 404 si el depósito ya no existe. El 409 puede
 * deberse a una solicitud abierta o a un conflicto de concurrencia, y el 422 a varias reglas (estado
 * terminal, versión vigente ausente, datos); por eso no se afirma una causa concreta.
 */
const OVERRIDES_SOLICITUD_MODIFICACION: OverridesErrorJudicial = {
  validacion: 'Los datos de la solicitud de modificación no son válidos. Revise los campos e inténtelo nuevamente.',
  inexistencia: 'No se encontró el depósito seleccionado. Vuelva a consultarlo antes de solicitar la modificación.',
  conflicto:
    'No se pudo registrar la solicitud porque entra en conflicto con información registrada (por ejemplo, otra solicitud abierta para este depósito). Vuelva a consultar el depósito e inténtelo nuevamente.',
}

/** Longitud mínima del motivo de la modificación (debe justificar el cambio, no un texto de relleno). */
export const MOTIVO_CAMBIO_MIN = 10

const validarMotivoCambio = (valor: string): string | null => {
  const limpio = valor.trim()
  if (!limpio) return 'El motivo de la modificación es obligatorio.'
  if (limpio.length > 500) return 'El motivo de la modificación no puede superar 500 caracteres.'
  if (!/\p{L}/u.test(limpio)) return 'El motivo de la modificación debe contener texto.'
  if (limpio.length < MOTIVO_CAMBIO_MIN) {
    return `Describa el motivo de la modificación con al menos ${MOTIVO_CAMBIO_MIN} caracteres.`
  }
  return null
}

export interface ModificacionDepositoPanelProps {
  canRegister: boolean
}

/**
 * Panel modular para registrar solicitudes cuatro ojos de modificación administrativa
 * de depósitos (POST /api/v1/solicitudes-cambio, tipoCambio=MODIFICACION_DEPOSITO).
 * Solo accesible con permiso granular DEPOSITO_REGISTRAR.
 */
export const ModificacionDepositoPanel: React.FC<ModificacionDepositoPanelProps> = ({
  canRegister,
}) => {
  const headingId = useId()
  const searchDepId = useId()
  const searchNumDepId = useId()
  const organoId = useId()
  const secretarioId = useId()
  const demandanteId = useId()
  const demandadoId = useId()
  const motivoDepId = useId()
  const motivoCambioId = useId()

  const [depIdInput, setDepIdInput] = useState('')
  const [depNumInput, setDepNumInput] = useState('')
  const [loadingDep, setLoadingDep] = useState(false)
  const lookupAbortRef = useRef<AbortController | null>(null)
  const requestSeqRef = useRef(0)
  const mountedRef = useRef(true)

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
      lookupAbortRef.current?.abort()
      lookupAbortRef.current = null
    }
  }, [])
  const [loadError, setLoadError] = useState<string | null>(null)
  const [loadedDeposito, setLoadedDeposito] = useState<DepositoJudicial | null>(null)
  const [loadedVersion, setLoadedVersion] = useState<DepositoVersion | null>(null)

  // Campos editables permitidos por DepositoSolicitudPayloadValidator
  const [organoJurisdiccional, setOrganoJurisdiccional] = useState('')
  const [secretario, setSecretario] = useState('')
  const [demandante, setDemandante] = useState('')
  const [demandado, setDemandado] = useState('')
  const [motivoDeposito, setMotivoDeposito] = useState('')
  const [motivoCambio, setMotivoCambio] = useState('')

  const [tocados, setTocados] = useState<Record<string, boolean>>({})
  const [intentado, setIntentado] = useState(false)
  const [expedienteDeposito, setExpedienteDeposito] = useState<{ id: number; numero: string } | null>(null)
  const [confirmOpen, setConfirmOpen] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const submittingRef = useRef(false)
  const [submitError, setSubmitError] = useState<string | null>(null)
  const [createdSolicitud, setCreatedSolicitud] = useState<SolicitudCambio | null>(null)

  // TASK-UX-03 (B): el expediente del depósito se identifica por su número oficial, no por el ID interno.
  const idExpedienteDeposito = loadedDeposito?.idExpediente ?? null
  // Solo vale el número del expediente del depósito cargado actualmente.
  const numeroExpedienteDeposito =
    expedienteDeposito && expedienteDeposito.id === idExpedienteDeposito ? expedienteDeposito.numero : null
  useEffect(() => {
    if (!idExpedienteDeposito) return
    const controller = new AbortController()
    judicialService
      .getExpediente(idExpedienteDeposito, controller.signal)
      .then((exp) => {
        if (!controller.signal.aborted && mountedRef.current) {
          setExpedienteDeposito({ id: idExpedienteDeposito, numero: exp.numeroExpediente })
        }
      })
      .catch(() => {
        // Sin permiso o sin respuesta: se muestra «—» (no se expone el ID interno).
      })
    return () => controller.abort()
  }, [idExpedienteDeposito])

  if (!canRegister) {
    return null
  }

  const hasValidTarget =
    loadedDeposito !== null &&
    loadedVersion !== null &&
    loadedDeposito.idDeposito === loadedVersion.idDeposito &&
    loadedVersion.esVigente &&
    Number.isInteger(loadedVersion.idVersion) &&
    loadedVersion.idVersion > 0

  const invalidateLoadedState = (clearErrors = true) => {
    lookupAbortRef.current?.abort()
    lookupAbortRef.current = null
    requestSeqRef.current += 1
    setLoadingDep(false)
    setLoadedDeposito(null)
    setLoadedVersion(null)
    setOrganoJurisdiccional('')
    setSecretario('')
    setDemandante('')
    setDemandado('')
    setMotivoDeposito('')
    setMotivoCambio('')
    setTocados({})
    setIntentado(false)
    setConfirmOpen(false)
    setCreatedSolicitud(null)
    if (clearErrors) {
      setLoadError(null)
      setSubmitError(null)
    }
  }

  const handleDepNumChange = (value: string) => {
    setDepNumInput(value)
    invalidateLoadedState()
  }

  const handleDepIdChange = (value: string) => {
    setDepIdInput(value)
    invalidateLoadedState()
  }

  /** TASK-UX-03 (D): libera el depósito verificado para consultar otro. */
  const handleLimpiarBusqueda = () => {
    setDepNumInput('')
    setDepIdInput('')
    invalidateLoadedState()
  }

  const applyLoadedDeposito = (deposito: DepositoJudicial, version: DepositoVersion): boolean => {
    if (version.idDeposito !== deposito.idDeposito) {
      setLoadError(
        `Inconsistencia detectada: la versión vigente recibida (depósito #${version.idDeposito ?? '—'}) no corresponde al depósito #${deposito.idDeposito}. Operación bloqueada.`
      )
      return false
    }
    if (!version.esVigente || !Number.isInteger(version.idVersion) || version.idVersion <= 0) {
      setLoadError(
        `El depósito ${deposito.numeroDeposito} (#${deposito.idDeposito}) no cuenta con una versión vigente verificable para solicitar modificación.`
      )
      return false
    }
    // TASK-UX-03 (D): número e ID quedan sincronizados con el depósito verificado y bloqueados.
    setDepIdInput(String(deposito.idDeposito))
    setDepNumInput(deposito.numeroDeposito)
    setLoadedDeposito(deposito)
    setLoadedVersion(version)
    setOrganoJurisdiccional(version.organoJurisdiccional)
    setSecretario(version.secretario)
    setDemandante(version.demandante)
    setDemandado(version.demandado)
    setMotivoDeposito(version.motivoDeposito ?? '')
    setMotivoCambio('')
    return true
  }

  const handleLoadDepositoPorNumero = async (e: React.FormEvent) => {
    e.preventDefault()
    invalidateLoadedState()

    const numClean = normalizarNumeroOficial(depNumInput)
    if (!numClean) {
      setLoadError('Ingrese el número oficial del depósito.')
      return
    }

    const controller = new AbortController()
    lookupAbortRef.current = controller
    const seq = ++requestSeqRef.current

    setLoadingDep(true)
    // Fase en curso: un 404 de la versión vigente no significa que el depósito no exista.
    let fase: 'deposito' | 'version' = 'deposito'
    try {
      const deposito = await judicialService.getDepositoByNumero(numClean, controller.signal)
      if (!mountedRef.current || controller.signal.aborted || seq !== requestSeqRef.current) return

      fase = 'version'
      const version = await judicialService.getVersionVigenteDeposito(deposito.idDeposito, controller.signal)
      if (!mountedRef.current || controller.signal.aborted || seq !== requestSeqRef.current) return

      if (!version) {
        setLoadError(
          `El depósito ${deposito.numeroDeposito} (#${deposito.idDeposito}) no cuenta con una versión vigente verificable para solicitar modificación.`
        )
        return
      }
      applyLoadedDeposito(deposito, version)
    } catch (err) {
      if (!mountedRef.current || controller.signal.aborted || seq !== requestSeqRef.current) return
      // TASK-100D: mensaje institucional según la fase; una cancelación devuelve null y no se muestra.
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'consultar depósitos' },
        fase === 'version' ? OVERRIDES_CARGA_VERSION_VIGENTE : OVERRIDES_CARGA_DEPOSITO_NUMERO
      )
      if (mensaje) setLoadError(mensaje)
    } finally {
      if (mountedRef.current && seq === requestSeqRef.current) {
        setLoadingDep(false)
        if (lookupAbortRef.current === controller) {
          lookupAbortRef.current = null
        }
      }
    }
  }

  const handleLoadDeposito = async (e: React.FormEvent) => {
    e.preventDefault()
    invalidateLoadedState()

    const id = parsePositiveId(depIdInput)
    if (!id) {
      setLoadError('Ingrese un ID de depósito numérico positivo.')
      return
    }

    const controller = new AbortController()
    lookupAbortRef.current = controller
    const seq = ++requestSeqRef.current

    setLoadingDep(true)
    // Las dos consultas corren en paralelo: se conserva el error de la versión para reconocerlo por
    // identidad, porque su 404 no significa que el depósito no exista.
    const fallo: { version?: unknown } = {}
    try {
      const [deposito, version] = await Promise.all([
        judicialService.getDeposito(id, controller.signal),
        judicialService.getVersionVigenteDeposito(id, controller.signal).catch((errVersion: unknown) => {
          fallo.version = errVersion
          throw errVersion
        }),
      ])
      if (!mountedRef.current || controller.signal.aborted || seq !== requestSeqRef.current) return

      if (!version) {
        setLoadError(
          `El depósito #${id} no cuenta con una versión vigente verificable para solicitar modificación.`
        )
        return
      }
      if (deposito.idDeposito !== id) {
        setLoadError(
          `Inconsistencia detectada: el depósito devuelto (#${deposito.idDeposito}) no coincide con el ID consultado (#${id}).`
        )
        return
      }
      applyLoadedDeposito(deposito, version)
    } catch (err) {
      if (!mountedRef.current || controller.signal.aborted || seq !== requestSeqRef.current) return
      // TASK-100D: mensaje institucional según la consulta que falló; una cancelación no se muestra.
      const esFalloVersion = 'version' in fallo && err === fallo.version
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'consultar depósitos' },
        esFalloVersion ? OVERRIDES_CARGA_VERSION_VIGENTE : OVERRIDES_CARGA_DEPOSITO_ID
      )
      if (mensaje) setLoadError(mensaje)
    } finally {
      if (mountedRef.current && seq === requestSeqRef.current) {
        setLoadingDep(false)
        if (lookupAbortRef.current === controller) {
          lookupAbortRef.current = null
        }
      }
    }
  }

  const tocar = (campo: string) => setTocados((t) => (t[campo] ? t : { ...t, [campo]: true }))

  const validateForm = (): Record<string, string> => {
    const errors: Record<string, string> = {}
    const poner = (campo: string, error: string | null) => {
      if (error) errors[campo] = error
    }
    poner(
      'organoJurisdiccional',
      validarTextoInstitucional(organoJurisdiccional, { max: 150, etiqueta: 'El órgano jurisdiccional' })
    )
    poner('secretario', validarNombrePersona(secretario, { max: 100, etiqueta: 'El secretario' }))
    poner('demandante', validarTextoInstitucional(demandante, { max: 150, etiqueta: 'El demandante' }))
    poner('demandado', validarTextoInstitucional(demandado, { max: 150, etiqueta: 'El demandado' }))
    poner(
      'motivoDeposito',
      validarTextoInstitucional(motivoDeposito, { obligatorio: false, max: 200, etiqueta: 'El motivo del depósito' })
    )
    poner('motivoCambio', validarMotivoCambio(motivoCambio))
    return errors
  }

  const errores = validateForm()
  const errorVisible = (campo: string): string | undefined =>
    tocados[campo] || intentado ? errores[campo] : undefined

  /**
   * TASK-UX-03 (D): una solicitud que no cambia ningún dato de la versión vigente no se envía
   * (el backend también la rechaza).
   */
  const sinCambios =
    loadedVersion !== null &&
    organoJurisdiccional.trim() === loadedVersion.organoJurisdiccional.trim() &&
    secretario.trim() === loadedVersion.secretario.trim() &&
    demandante.trim() === loadedVersion.demandante.trim() &&
    demandado.trim() === loadedVersion.demandado.trim() &&
    motivoDeposito.trim() === (loadedVersion.motivoDeposito ?? '').trim()
  const puedeEnviar = hasValidTarget && Object.keys(errores).length === 0 && !sinCambios && !submitting

  const handleOpenConfirm = (e: React.FormEvent) => {
    e.preventDefault()
    if (!hasValidTarget || submittingRef.current) return
    setSubmitError(null)
    setIntentado(true)
    if (!puedeEnviar) return
    setConfirmOpen(true)
  }

  const handleConfirmedSubmit = async () => {
    if (!hasValidTarget || !loadedDeposito || !loadedVersion || submittingRef.current || !puedeEnviar) return

    const datosAnterioresObj = {
      idVersionVigente: loadedVersion.idVersion,
      organoJurisdiccional: loadedVersion.organoJurisdiccional,
      secretario: loadedVersion.secretario,
      demandante: loadedVersion.demandante,
      demandado: loadedVersion.demandado,
      motivoDeposito: loadedVersion.motivoDeposito ?? null,
    }

    const datosPropuestosObj: Record<string, string> = {
      accion: 'MODIFICACION_DEPOSITO',
      organoJurisdiccional: organoJurisdiccional.trim(),
      secretario: secretario.trim(),
      demandante: demandante.trim(),
      demandado: demandado.trim(),
      motivoCambio: motivoCambio.trim(),
      // TASK-UX-03 (D): el backend comprueba que el ID corresponda al número verificado en pantalla.
      numeroDepositoVerificado: loadedDeposito.numeroDeposito,
    }
    if (motivoDeposito.trim()) {
      datosPropuestosObj.motivoDeposito = motivoDeposito.trim()
    }

    submittingRef.current = true
    setSubmitting(true)
    setSubmitError(null)
    try {
      const created = await judicialService.crearSolicitudCambio({
        idDeposito: loadedDeposito.idDeposito,
        idExpediente: null,
        idRelacion: null,
        tipoCambio: 'MODIFICACION_DEPOSITO',
        datosAnteriores: JSON.stringify(datosAnterioresObj),
        datosPropuestos: JSON.stringify(datosPropuestosObj),
      })
      setCreatedSolicitud(created)
      setConfirmOpen(false)
    } catch (err) {
      setConfirmOpen(false)
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'solicitar modificaciones de depósitos' },
        OVERRIDES_SOLICITUD_MODIFICACION
      )
      if (mensaje) setSubmitError(mensaje)
    } finally {
      submittingRef.current = false
      setSubmitting(false)
    }
  }

  const summaryItems: ConfirmSummaryItem[] =
    loadedDeposito && loadedVersion
      ? [
          { label: 'Depósito', value: loadedDeposito.numeroDeposito },
          { label: 'Expediente', value: numeroExpedienteDeposito ?? '—' },
          {
            label: 'Órgano Jurisdiccional',
            value: `${loadedVersion.organoJurisdiccional} -> ${organoJurisdiccional.trim()}`,
          },
          {
            label: 'Secretario',
            value: `${loadedVersion.secretario} -> ${secretario.trim()}`,
          },
          { label: 'Demandante', value: `${loadedVersion.demandante} -> ${demandante.trim()}` },
          { label: 'Demandado', value: `${loadedVersion.demandado} -> ${demandado.trim()}` },
          { label: 'Motivo del Cambio', value: motivoCambio.trim() },
        ]
      : []

  return (
    <section className="pj-card" style={{ maxWidth: '780px' }} aria-labelledby={headingId}>
      <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '0.5rem' }}>
        <FileEdit size={20} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
        <h2 id={headingId} style={{ fontSize: '1.25rem', margin: 0 }}>
          Solicitar Modificación de Depósito (Cuatro Ojos)
        </h2>
      </div>
      <p style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)', marginBottom: '1.25rem' }}>
        Propone cambios administrativos sobre la versión vigente de un depósito. Ningún cambio se aplica hasta
        su aprobación independiente por un validador autorizado.
      </p>

      {/* Paso 1: Consulta por número oficial de depósito o por ID */}
      <form onSubmit={handleLoadDepositoPorNumero} style={{ display: 'flex', gap: '0.5rem', alignItems: 'flex-end', flexWrap: 'wrap', marginBottom: '0.5rem' }} noValidate>
        <div style={{ flex: 1, minWidth: '220px' }}>
          <Input
            id={searchNumDepId}
            label="Número de Depósito a Modificar"
            value={depNumInput}
            onChange={(e) => handleDepNumChange(e.target.value.toUpperCase())}
            maxLength={50}
            placeholder="Ej. DEP-2026-0001"
            readOnly={hasValidTarget}
            aria-readonly={hasValidTarget || undefined}
            disabled={loadingDep || submitting}
            helperText={hasValidTarget ? 'Depósito verificado. Use «Limpiar y buscar otro» para cambiarlo.' : undefined}
            required
          />
        </div>
        {hasValidTarget ? (
          <Button type="button" variant="secondary" size="sm" disabled={submitting} onClick={handleLimpiarBusqueda} style={{ marginBottom: '1rem' }}>
            <RotateCcw size={14} aria-hidden="true" />
            <span>Limpiar y buscar otro</span>
          </Button>
        ) : (
          <Button type="submit" variant="secondary" size="sm" loading={loadingDep} disabled={loadingDep || submitting} style={{ marginBottom: '1rem' }}>
            <Search size={14} aria-hidden="true" />
            <span>Buscar por N° de Depósito</span>
          </Button>
        )}
      </form>

      <form onSubmit={handleLoadDeposito} style={{ display: 'flex', gap: '0.5rem', alignItems: 'flex-end', flexWrap: 'wrap', marginBottom: '1.25rem' }} noValidate>
        <div style={{ flex: 1, minWidth: '220px' }}>
          <EntradaIdentificador
            tipo="id-interno"
            id={searchDepId}
            label="ID de Depósito a Modificar"
            value={depIdInput}
            onValorChange={handleDepIdChange}
            placeholder="Ej. 2"
            readOnly={hasValidTarget}
            aria-readonly={hasValidTarget || undefined}
            disabled={loadingDep || submitting}
            required
          />
        </div>
        {!hasValidTarget && (
          <Button type="submit" variant="secondary" size="sm" loading={loadingDep} disabled={loadingDep || submitting} style={{ marginBottom: '1rem' }}>
            <Search size={14} aria-hidden="true" />
            <span>Consultar Depósito y Versión Vigente</span>
          </Button>
        )}
      </form>

      {loadError && (
        <Alert variant="danger" style={{ marginBottom: '1.25rem' }}>
          {loadError}
        </Alert>
      )}

      {createdSolicitud && (
        <Alert variant="success" title="Solicitud de modificación registrada" style={{ marginBottom: '1.25rem' }}>
          <div>
            Solicitud <strong>#{createdSolicitud.idSolicitudCambio}</strong> registrada en estado{' '}
            <Badge variant={mapEstadoToBadgeVariant(createdSolicitud.estadoSolicitud)}>
              {etiquetaEstado(createdSolicitud.estadoSolicitud)}
            </Badge>
            .
          </div>
          <p style={{ marginTop: '0.4rem', fontSize: '0.85rem', marginBottom: 0 }}>
            La solicitud queda pendiente de validación independiente (cuatro ojos). El depósito{' '}
            <strong>no ha cambiado</strong> ni se modificará hasta su aprobación.
          </p>
        </Alert>
      )}

      {submitError && (
        <Alert variant="danger" style={{ marginBottom: '1.25rem' }}>
          {submitError}
        </Alert>
      )}

      {/* Paso 2: Datos inmutables + formulario editable */}
      {hasValidTarget && loadedDeposito && loadedVersion && (
        <>
          <div
            data-testid="modificacion-deposito-resumen"
            style={{
              padding: '1rem',
              marginBottom: '1.25rem',
              backgroundColor: 'var(--pj-bg)',
              border: '1px solid var(--pj-border)',
              borderRadius: 'var(--radius-sm)',
              fontSize: '0.875rem',
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '0.5rem', marginBottom: '0.5rem' }}>
              <strong>Depósito {loadedDeposito.numeroDeposito}</strong>
              <div style={{ display: 'flex', gap: '0.4rem', alignItems: 'center' }}>
                <Badge variant="info">Versión vigente</Badge>
                <Badge variant={mapEstadoToBadgeVariant(loadedDeposito.estadoDeposito)}>
                  {etiquetaEstado(loadedDeposito.estadoDeposito)}
                </Badge>
              </div>
            </div>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: '0.5rem' }}>
              <div><strong>Expediente:</strong> {numeroExpedienteDeposito ?? '—'}</div>
              <div>
                <Lock size={12} aria-hidden="true" /> <strong>Número (inmutable):</strong>{' '}
                {loadedVersion.numeroDeposito}
              </div>
              <div>
                <Lock size={12} aria-hidden="true" /> <strong>Depositante (inmutable):</strong>{' '}
                {loadedVersion.depositante}
              </div>
              <div>
                <Lock size={12} aria-hidden="true" /> <strong>Monto (inmutable):</strong>{' '}
                {loadedVersion.moneda} {loadedVersion.monto}
              </div>
            </div>
          </div>

          <form onSubmit={handleOpenConfirm} noValidate>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '0.75rem' }}>
              <Input
                id={organoId}
                label="Órgano Jurisdiccional"
                value={organoJurisdiccional}
                onChange={(e) => {
                  tocar('organoJurisdiccional')
                  setOrganoJurisdiccional(e.target.value)
                }}
                maxLength={150}
                disabled={submitting}
                error={errorVisible('organoJurisdiccional')}
                required
              />
              <Input
                id={secretarioId}
                label="Secretario"
                value={secretario}
                onChange={(e) => {
                  tocar('secretario')
                  setSecretario(e.target.value)
                }}
                maxLength={100}
                disabled={submitting}
                error={errorVisible('secretario')}
                required
              />
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '0.75rem' }}>
              <Input
                id={demandanteId}
                label="Demandante"
                value={demandante}
                onChange={(e) => {
                  tocar('demandante')
                  setDemandante(e.target.value)
                }}
                maxLength={150}
                disabled={submitting}
                error={errorVisible('demandante')}
                required
              />
              <Input
                id={demandadoId}
                label="Demandado"
                value={demandado}
                onChange={(e) => {
                  tocar('demandado')
                  setDemandado(e.target.value)
                }}
                maxLength={150}
                disabled={submitting}
                error={errorVisible('demandado')}
                required
              />
            </div>

            <Input
              id={motivoDepId}
              label="Motivo del Depósito (opcional)"
              value={motivoDeposito}
              onChange={(e) => {
                  tocar('motivoDeposito')
                  setMotivoDeposito(e.target.value)
                }}
              maxLength={200}
              disabled={submitting}
              error={errorVisible('motivoDeposito')}
            />

            <Input
              id={motivoCambioId}
              label="Motivo de la Modificación"
              value={motivoCambio}
              onChange={(e) => {
                  tocar('motivoCambio')
                  setMotivoCambio(e.target.value)
                }}
              maxLength={500}
              placeholder="Justifique el cambio administrativo solicitado"
              disabled={submitting}
              error={errorVisible('motivoCambio')}
              required
            />

            {sinCambios && (
              <p data-testid="modificacion-sin-cambios" style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', margin: '0 0 0.5rem' }}>
                No hay cambios respecto de la versión vigente: modifique al menos un dato para solicitar la modificación.
              </p>
            )}
            <Button type="submit" variant="primary" loading={submitting} disabled={!puedeEnviar}>
              Solicitar Modificación de Depósito
            </Button>
          </form>
        </>
      )}

      <ConfirmActionDialog
        open={confirmOpen}
        title="Confirmar Solicitud de Modificación"
        description="Se enviará una solicitud cuatro ojos para revisión de un validador independiente."
        consequenceNotice="La solicitud quedará en estado PENDIENTE. El depósito conservará su versión vigente actual hasta ser aprobado."
        summaryItems={summaryItems}
        confirmLabel="Confirmar y Enviar Solicitud"
        loading={submitting}
        onConfirm={() => void handleConfirmedSubmit()}
        onCancel={() => {
          if (!submitting) setConfirmOpen(false)
        }}
      />
    </section>
  )
}
