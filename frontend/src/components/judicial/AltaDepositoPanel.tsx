import React, { useId, useRef, useState } from 'react'
import { FilePlus2, Search, RotateCcw, ShieldCheck } from 'lucide-react'
import { Alert } from '../common/Alert'
import { Badge, mapEstadoToBadgeVariant } from '../common/Badge'
import { Button } from '../common/Button'
import { Input } from '../common/Input'
import { EntradaIdentificador } from '../common/EntradaIdentificador'
import { Select } from '../common/Select'
import { NumeroExpedienteInput } from './NumeroExpedienteInput'
import { ConfirmActionDialog, type ConfirmSummaryItem } from './ConfirmActionDialog'
import { mensajeErrorJudicial, type OverridesErrorJudicial } from '../../utils/erroresJudiciales'
import { etiquetaEstado, etiquetaTipoSolicitud } from '../../utils/etiquetasUI'
import { judicialService } from '../../services/judicial.service'
import { type SolicitudCambio } from '../../types/expediente.types'
import { enmascararDni, esDniValido } from '../../utils/identificadores'
import {
  MONEDAS_DEPOSITO,
  convertirFechaLocalAIsoUtc,
  validarFechaEmision,
  validarMonto,
  validarNombrePersona,
  validarNumeroDeposito,
  validarSha256,
  validarTextoInstitucional,
  validarUuid,
} from '../../utils/validacionesFormulario'
import { useDepositoAltaVerificaciones } from './useDepositoAltaVerificaciones'
import './judicial-workflows.css'

export interface AltaDepositoPanelProps {
  canRegister: boolean
  canConsultExpediente: boolean
  canConsultBeneficiario: boolean
  canConsultAsociaciones: boolean
}

/**
 * TASK-100D: textos funcionales de la solicitud ALTA_DEPOSITO para `mensajeErrorJudicial`.
 * SolicitudCambioService.registrarAltaDepositoInterna: expediente o beneficiario inexistente (404) y
 * número de depósito ya registrado (SolicitudDuplicadaException → 409). El 422 tiene varias causas
 * (payload, asociación no activa) y usa el mensaje general.
 */
const OVERRIDES_SOLICITUD_ALTA: OverridesErrorJudicial = {
  validacion: 'Los datos de la solicitud de alta no son válidos. Revise los campos e inténtelo nuevamente.',
  inexistencia: 'No se encontró el expediente o el beneficiario indicado. Verifíquelos nuevamente antes de enviar.',
  conflicto:
    'Ya existe un depósito registrado o una solicitud de alta pendiente con el número indicado. Verifique el número de depósito.',
}

/**
 * TASK-UX-03 (E): la verificación previa solo consulta depósitos ya registrados (las solicitudes de alta
 * pendientes no son visibles para quien registra). Al enviar, el backend comprueba de forma transaccional que el
 * número no pertenezca a un depósito ni a otra solicitud de alta pendiente u observada.
 */
const mensajeNumeroSinDeposito = (numero: string): string =>
  `No existe un depósito registrado con el número "${numero}". Al enviar, el sistema comprobará además que no exista otra solicitud de alta pendiente con el mismo número.`

/** Etiquetas de los campos para el resumen de pendientes junto al botón de envío. */
const ETIQUETAS_CAMPOS: Record<string, string> = {
  idExpediente: 'expediente verificado',
  idBeneficiario: 'beneficiario y asociación verificados',
  numeroDeposito: 'número de depósito',
  depositante: 'depositante',
  moneda: 'moneda',
  monto: 'monto',
  fechaEmision: 'fecha de emisión',
  organoJurisdiccional: 'órgano jurisdiccional',
  secretario: 'secretario judicial',
  demandante: 'demandante',
  demandado: 'demandado',
  motivoDeposito: 'motivo',
  proveidoArchivoUuid: 'archivo del proveído',
  proveidoHashSha256: 'hash del proveído',
}

/**
 * Panel modular para registrar solicitudes cuatro ojos de alta de depósitos judiciales
 * (POST /api/v1/solicitudes-cambio, tipoCambio=ALTA_DEPOSITO).
 * Solo accesible con permiso granular DEPOSITO_REGISTRAR.
 */
const MENSAJE_EXPEDIENTE_SIN_VERIFICAR = 'Debe verificar la existencia del expediente antes de solicitar el alta.'
const MENSAJE_BENEFICIARIO_SIN_VERIFICAR =
  'Debe comprobar que el beneficiario existe y tiene una asociación activa, autorizada y vigente con el expediente.'

export const AltaDepositoPanel: React.FC<AltaDepositoPanelProps> = ({
  canRegister,
  canConsultExpediente,
  canConsultBeneficiario,
  canConsultAsociaciones,
}) => {
  const headingId = useId()
  const expInputId = useId()
  const benInputId = useId()
  const numDepId = useId()
  const depositanteId = useId()
  const monedaId = useId()
  const montoId = useId()
  const fechaId = useId()
  const organoId = useId()
  const secretarioId = useId()
  const demandanteId = useId()
  const demandadoId = useId()
  const motivoId = useId()
  const proveidoUuidId = useId()
  const proveidoHashId = useId()

  const expModeName = useId()
  const benModeName = useId()

  // Campos del formulario
  const [depositante, setDepositante] = useState('')
  const [moneda, setMoneda] = useState<string>('PEN')
  const [montoInput, setMontoInput] = useState('')
  const [fechaEmisionInput, setFechaEmisionInput] = useState('')
  const [organoJurisdiccional, setOrganoJurisdiccional] = useState('')
  const [secretario, setSecretario] = useState('')
  const [demandante, setDemandante] = useState('')
  const [demandado, setDemandado] = useState('')
  const [motivoDeposito, setMotivoDeposito] = useState('')
  const [proveidoArchivoUuid, setProveidoArchivoUuid] = useState('')
  const [proveidoHashSha256, setProveidoHashSha256] = useState('')

  // Verificación segura de expediente, beneficiario/asociación y número de depósito
  const {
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
  } = useDepositoAltaVerificaciones({
    canConsultExpediente,
    canConsultBeneficiario,
    canConsultAsociaciones,
  })

  // Validación reactiva, confirmación y envío (TASK-UX-03 E)
  const [tocados, setTocados] = useState<Record<string, boolean>>({})
  const [intentado, setIntentado] = useState(false)
  const [confirmOpen, setConfirmOpen] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const submittingRef = useRef(false)
  const [submitError, setSubmitError] = useState<string | null>(null)
  const [createdSolicitud, setCreatedSolicitud] = useState<SolicitudCambio | null>(null)

  if (!canRegister) {
    return null
  }

  const tocar = (campo: string) => setTocados((t) => (t[campo] ? t : { ...t, [campo]: true }))

  const validateForm = (): Record<string, string> => {
    const errors: Record<string, string> = {}
    const poner = (campo: string, error: string | null) => {
      if (error) errors[campo] = error
    }

    if (expSearchMode === 'id') {
      if (!parsedExpId) {
        errors.idExpediente = 'El ID del expediente es obligatorio y debe ser un entero positivo.'
      } else if (!isExpVerified) {
        errors.idExpediente = MENSAJE_EXPEDIENTE_SIN_VERIFICAR
      }
    } else if (!normalizedExpNumber) {
      errors.idExpediente = expedienteInput.trim()
        ? 'Complete el número oficial del expediente.'
        : 'El número de expediente es obligatorio.'
    } else if (!isExpVerified) {
      errors.idExpediente = MENSAJE_EXPEDIENTE_SIN_VERIFICAR
    }

    if (hasBeneficiarioInput) {
      if (benSearchMode === 'id' && !parsedBenId) {
        errors.idBeneficiario = 'El ID del beneficiario debe ser un entero positivo.'
      } else if (benSearchMode === 'dni' && !esDniValido(normalizedBenDni)) {
        errors.idBeneficiario = 'El DNI del beneficiario debe tener exactamente 8 dígitos.'
      } else if (!isBenAndAssocVerified) {
        errors.idBeneficiario = MENSAJE_BENEFICIARIO_SIN_VERIFICAR
      }
    }

    poner('numeroDeposito', validarNumeroDeposito(numeroDeposito))
    poner('depositante', validarTextoInstitucional(depositante, { max: 150, etiqueta: 'El depositante' }))
    if (!MONEDAS_DEPOSITO.some((m) => m.codigo === moneda)) errors.moneda = 'Seleccione una moneda admitida.'
    poner('monto', validarMonto(montoInput))
    poner(
      'fechaEmision',
      validarFechaEmision(fechaEmisionInput, { anioExpediente: isExpVerified ? verifiedExp?.anio : null })
    )
    poner(
      'organoJurisdiccional',
      validarTextoInstitucional(organoJurisdiccional, { max: 150, etiqueta: 'El órgano jurisdiccional' })
    )
    poner('secretario', validarNombrePersona(secretario, { max: 100, etiqueta: 'El secretario judicial' }))
    poner('demandante', validarTextoInstitucional(demandante, { max: 150, etiqueta: 'El demandante' }))
    poner('demandado', validarTextoInstitucional(demandado, { max: 150, etiqueta: 'El demandado' }))
    poner(
      'motivoDeposito',
      validarTextoInstitucional(motivoDeposito, { obligatorio: false, max: 200, etiqueta: 'El motivo' })
    )
    poner(
      'proveidoArchivoUuid',
      validarUuid(proveidoArchivoUuid, { etiqueta: 'El identificador del archivo del proveído' })
    )
    poner('proveidoHashSha256', validarSha256(proveidoHashSha256))

    // TASK-77J: el backend exige el archivo del proveído y su hash juntos (o ninguno de los dos).
    const uuidClean = proveidoArchivoUuid.trim()
    const hashClean = proveidoHashSha256.trim()
    if (uuidClean && !hashClean) {
      errors.proveidoHashSha256 =
        'Indique el hash SHA-256 del proveído: el archivo y su hash se registran siempre juntos.'
    } else if (hashClean && !uuidClean) {
      errors.proveidoArchivoUuid =
        'Indique el identificador del archivo del proveído: el archivo y su hash se registran siempre juntos.'
    }

    return errors
  }

  const benVerificado = hasBeneficiarioInput && isBenAndAssocVerified && verifiedBen !== null && verifiedAssoc !== null
  const errores = validateForm()
  const formularioValido = Object.keys(errores).length === 0
  /** Un error se muestra cuando el campo ya se editó o tras intentar enviar; nunca de entrada. */
  const errorVisible = (campo: string): string | undefined => {
    // El archivo del proveído y su hash forman una unidad: editar uno muestra también el error del otro.
    const proveido = campo === 'proveidoArchivoUuid' || campo === 'proveidoHashSha256'
    const tocado = tocados[campo] || (proveido && (tocados.proveidoArchivoUuid || tocados.proveidoHashSha256))
    return tocado || intentado ? errores[campo] : undefined
  }
  const pendientes = Object.keys(errores).map((c) => ETIQUETAS_CAMPOS[c] ?? c)

  const handleOpenConfirm = (e: React.FormEvent) => {
    e.preventDefault()
    if (submittingRef.current) return
    setSubmitError(null)
    setIntentado(true)
    if (!formularioValido) return
    setConfirmOpen(true)
  }

  const handleConfirmedSubmit = async () => {
    if (submittingRef.current || !isExpVerified || !verifiedExp || !formularioValido) return
    if (hasBeneficiarioInput && (!isBenAndAssocVerified || !verifiedBen || !verifiedAssoc)) return
    const fechaIso = convertirFechaLocalAIsoUtc(fechaEmisionInput)
    if (!fechaIso) return

    submittingRef.current = true
    setSubmitting(true)
    setSubmitError(null)

    const datosPropuestosPayload: Record<string, unknown> = {
      accion: 'ALTA_DEPOSITO',
      idExpediente: verifiedExp.idExpediente,
      ...(hasBeneficiarioInput && isBenAndAssocVerified && verifiedBen
        ? { idBeneficiario: verifiedBen.idBeneficiario }
        : {}),
      numeroDeposito: numeroDeposito.trim().toUpperCase(),
      depositante: depositante.trim(),
      moneda,
      monto: Number(montoInput.trim()),
      fechaEmision: fechaIso,
      organoJurisdiccional: organoJurisdiccional.trim(),
      secretario: secretario.trim(),
      demandante: demandante.trim(),
      demandado: demandado.trim(),
      ...(motivoDeposito.trim() ? { motivoDeposito: motivoDeposito.trim() } : {}),
      ...(proveidoArchivoUuid.trim() ? { proveidoArchivoUuid: proveidoArchivoUuid.trim() } : {}),
      ...(proveidoHashSha256.trim() ? { proveidoHashSha256: proveidoHashSha256.trim().toLowerCase() } : {}),
    }

    try {
      const created = await judicialService.crearSolicitudCambio({
        idDeposito: null,
        idExpediente: verifiedExp.idExpediente,
        idRelacion: null,
        tipoCambio: 'ALTA_DEPOSITO',
        datosAnteriores: null,
        datosPropuestos: JSON.stringify(datosPropuestosPayload),
      })
      setCreatedSolicitud(created)
      setConfirmOpen(false)
    } catch (err) {
      setConfirmOpen(false)
      const mensaje = mensajeErrorJudicial(err, { accion: 'solicitar altas de depósito' }, OVERRIDES_SOLICITUD_ALTA)
      if (mensaje) setSubmitError(mensaje)
    } finally {
      submittingRef.current = false
      setSubmitting(false)
    }
  }

  const handleReset = () => {
    resetVerificaciones()
    setDepositante('')
    setMoneda('PEN')
    setMontoInput('')
    setFechaEmisionInput('')
    setOrganoJurisdiccional('')
    setSecretario('')
    setDemandante('')
    setDemandado('')
    setMotivoDeposito('')
    setProveidoArchivoUuid('')
    setProveidoHashSha256('')
    setTocados({})
    setIntentado(false)
    setSubmitError(null)
    setCreatedSolicitud(null)
  }

  const summaryItems: ConfirmSummaryItem[] = [
    { label: 'Tipo de solicitud', value: `${etiquetaTipoSolicitud('ALTA_DEPOSITO')} (validación cuatro ojos)` },
    {
      label: 'Expediente',
      value: verifiedExp ? verifiedExp.numeroExpediente : expedienteInput,
    },
    {
      label: 'Beneficiario vinculado',
      value:
        hasBeneficiarioInput && verifiedBen && verifiedAssoc
          ? `${verifiedBen.nombres} ${verifiedBen.apellidos} (DNI ${enmascararDni(verifiedBen.dni)}) • ${verifiedAssoc.relacionExpediente}`
          : 'Sin beneficiario vinculado',
    },
    { label: 'Número de Depósito', value: numeroDeposito.trim().toUpperCase() },
    { label: 'Monto', value: `${moneda} ${montoInput.trim()}` },
    { label: 'Depositante', value: depositante.trim() },
    { label: 'Órgano Jurisdiccional', value: organoJurisdiccional.trim() },
  ]

  return (
    <section className="pj-card" style={{ maxWidth: '760px' }} aria-labelledby={headingId}>
      <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '0.5rem' }}>
        <FilePlus2 size={20} style={{ color: 'var(--pj-crimson)' }} aria-hidden="true" />
        <h2 id={headingId} style={{ fontSize: '1.25rem', margin: 0 }}>
          Solicitar Alta de Depósito (Cuatro Ojos)
        </h2>
      </div>
      <p style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)', marginBottom: '1.25rem' }}>
        Registra una solicitud de alta de depósito en el sistema judicial. El depósito no se creará
        hasta que un validador independiente apruebe la solicitud.
      </p>

      {createdSolicitud && (
        <Alert
          variant="success"
          title="Solicitud de alta registrada (pendiente de aprobación)"
          style={{ marginBottom: '1.25rem' }}
        >
          <div>
            Solicitud <strong>#{createdSolicitud.idSolicitudCambio}</strong> ({etiquetaTipoSolicitud(createdSolicitud.tipoCambio)})
            registrada correctamente.
          </div>
          <div style={{ marginTop: '0.4rem', display: 'flex', gap: '0.5rem', alignItems: 'center', flexWrap: 'wrap' }}>
            <span>Estado devuelto por servidor:</span>
            <Badge variant={mapEstadoToBadgeVariant(createdSolicitud.estadoSolicitud)}>
              {etiquetaEstado(createdSolicitud.estadoSolicitud)}
            </Badge>
          </div>
          <p style={{ marginTop: '0.45rem', fontSize: '0.85rem', marginBottom: '0.5rem' }}>
            <ShieldCheck size={14} style={{ verticalAlign: 'text-bottom', marginRight: '0.25rem' }} aria-hidden="true" />
            <strong>El depósito todavía no existe en el sistema.</strong> Su creación se ejecutará únicamente cuando un
            validador independiente autorizado (distinto al solicitante) apruebe esta
            solicitud.
          </p>
          <Button type="button" variant="secondary" size="sm" onClick={handleReset}>
            <RotateCcw size={14} aria-hidden="true" />
            <span>Limpiar para nueva solicitud</span>
          </Button>
        </Alert>
      )}

      {submitError && (
        <Alert variant="danger" style={{ marginBottom: '1.25rem' }}>
          {submitError}
        </Alert>
      )}

      <form onSubmit={handleOpenConfirm} noValidate>
        {/* 1. Verificación obligatoria de expediente */}
        <fieldset style={{ border: 0, padding: 0, margin: '0 0 0.5rem' }}>
          <legend style={{ fontSize: '0.8rem', fontWeight: 600, marginBottom: '0.35rem', color: 'var(--pj-slate)' }}>
            Criterio de búsqueda de expediente
          </legend>
          <div style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap' }}>
            <label style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem', fontSize: '0.85rem', cursor: 'pointer' }}>
              <input
                type="radio"
                name={expModeName}
                value="numero"
                checked={expSearchMode === 'numero'}
                onChange={() => handleExpSearchModeChange('numero')}
                disabled={submitting || isExpVerified}
              />
              <span>Número de Expediente</span>
            </label>
            <label style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem', fontSize: '0.85rem', cursor: 'pointer' }}>
              <input
                type="radio"
                name={expModeName}
                value="id"
                checked={expSearchMode === 'id'}
                onChange={() => handleExpSearchModeChange('id')}
                disabled={submitting || isExpVerified}
              />
              <span>Código Interno (ID)</span>
            </label>
          </div>
        </fieldset>
        <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'flex-end', flexWrap: 'wrap' }}>
          <div style={{ flex: 1, minWidth: '220px' }}>
            {expSearchMode === 'numero' ? (
              <NumeroExpedienteInput
                id={expInputId}
                label="Número de Expediente"
                value={expedienteInput}
                onChange={(v) => {
                  tocar('idExpediente')
                  handleExpedienteChange(v)
                }}
                readOnly={isExpVerified}
                disabled={submitting}
                error={errorVisible('idExpediente')}
                helperText={isExpVerified ? 'Expediente verificado. Use «Cambiar expediente» para elegir otro.' : undefined}
              />
            ) : (
              <EntradaIdentificador
                tipo="id-interno"
                id={expInputId}
                label="ID de Expediente"
                value={expedienteInput}
                onValorChange={(valor) => {
                  tocar('idExpediente')
                  handleExpedienteChange(valor)
                }}
                placeholder="Ej. 2"
                readOnly={isExpVerified}
                aria-readonly={isExpVerified || undefined}
                disabled={submitting}
                error={errorVisible('idExpediente')}
                required
              />
            )}
          </div>
          {isExpVerified ? (
            <Button
              type="button"
              variant="secondary"
              size="sm"
              disabled={submitting}
              onClick={() => handleExpedienteChange('')}
              style={{ marginBottom: '1rem' }}
            >
              <RotateCcw size={14} aria-hidden="true" />
              <span>Cambiar expediente</span>
            </Button>
          ) : (
            <Button
              type="button"
              variant="secondary"
              size="sm"
              loading={verifyingExp}
              disabled={submitting || verifyingExp}
              onClick={() => void handleVerifyExpediente()}
              style={{ marginBottom: '1rem' }}
            >
              <Search size={14} aria-hidden="true" />
              <span>Verificar Expediente</span>
            </Button>
          )}
        </div>

        {verifyExpError && (
          <Alert variant="warning" style={{ marginBottom: '1rem' }}>
            {verifyExpError}
          </Alert>
        )}

        {isExpVerified && verifiedExp && (
          <div
            data-testid="alta-deposito-expediente-preview"
            style={{
              padding: '0.75rem 1rem',
              marginBottom: '1rem',
              backgroundColor: 'var(--pj-bg)',
              border: '1px solid var(--pj-border)',
              borderRadius: 'var(--radius-sm)',
              fontSize: '0.85rem',
            }}
          >
            <strong>Expediente verificado:</strong> {verifiedExp.numeroExpediente} ({etiquetaEstado(verifiedExp.estado)})
          </div>
        )}

        {/* 2. Verificación opcional de beneficiario y asociación ACTIVA */}
        <fieldset style={{ border: 0, padding: 0, margin: '0 0 0.5rem' }}>
          <legend style={{ fontSize: '0.8rem', fontWeight: 600, marginBottom: '0.35rem', color: 'var(--pj-slate)' }}>
            Criterio de búsqueda de beneficiario
          </legend>
          <div style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap' }}>
            <label style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem', fontSize: '0.85rem', cursor: 'pointer' }}>
              <input
                type="radio"
                name={benModeName}
                value="dni"
                checked={benSearchMode === 'dni'}
                onChange={() => handleBenSearchModeChange('dni')}
                disabled={submitting || benVerificado}
              />
              <span>DNI de Beneficiario</span>
            </label>
            <label style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem', fontSize: '0.85rem', cursor: 'pointer' }}>
              <input
                type="radio"
                name={benModeName}
                value="id"
                checked={benSearchMode === 'id'}
                onChange={() => handleBenSearchModeChange('id')}
                disabled={submitting || benVerificado}
              />
              <span>Código Interno (ID)</span>
            </label>
          </div>
        </fieldset>
        <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'flex-end', flexWrap: 'wrap' }}>
          <div style={{ flex: 1, minWidth: '220px' }}>
            <EntradaIdentificador
              tipo={benSearchMode === 'dni' ? 'dni' : 'id-interno'}
              id={benInputId}
              label={benSearchMode === 'dni' ? 'DNI de Beneficiario (Opcional)' : 'ID de Beneficiario (Opcional)'}
              value={beneficiarioInput}
              onValorChange={(valor) => {
                tocar('idBeneficiario')
                handleBeneficiarioChange(valor)
              }}
              placeholder={benSearchMode === 'dni' ? '8 dígitos (dejar vacío si no vincula beneficiario)' : 'Dejar vacío si no vincula beneficiario'}
              readOnly={benVerificado}
              aria-readonly={benVerificado || undefined}
              disabled={submitting}
              error={errorVisible('idBeneficiario')}
            />
          </div>
          {benVerificado ? (
            <Button
              type="button"
              variant="secondary"
              size="sm"
              disabled={submitting}
              onClick={() => handleBeneficiarioChange('')}
              style={{ marginBottom: '1rem' }}
            >
              <RotateCcw size={14} aria-hidden="true" />
              <span>Cambiar beneficiario</span>
            </Button>
          ) : (
            <Button
              type="button"
              variant="secondary"
              size="sm"
              loading={verifyingBen}
              disabled={submitting || verifyingBen || !hasBeneficiarioInput}
              onClick={() => void handleVerifyBeneficiarioYAsociacion()}
              style={{ marginBottom: '1rem' }}
            >
              <Search size={14} aria-hidden="true" />
              <span>Verificar Beneficiario y Asociación</span>
            </Button>
          )}
        </div>

        {verifyBenError && (
          <Alert variant="warning" style={{ marginBottom: '1rem' }}>
            {verifyBenError}
          </Alert>
        )}

        {hasBeneficiarioInput && isBenAndAssocVerified && verifiedBen && verifiedAssoc && (
          <div
            data-testid="alta-deposito-asociacion-preview"
            style={{
              padding: '0.75rem 1rem',
              marginBottom: '1rem',
              backgroundColor: 'var(--pj-bg)',
              border: '1px solid var(--pj-border)',
              borderRadius: 'var(--radius-sm)',
              fontSize: '0.85rem',
            }}
          >
            <strong>Beneficiario verificado:</strong> {verifiedBen.nombres} {verifiedBen.apellidos} (DNI{' '}
            {enmascararDni(verifiedBen.dni)}) •{' '}
            <Badge variant="success">
              Asociación {etiquetaEstado(verifiedAssoc.estadoAsociacion)} ({verifiedAssoc.relacionExpediente})
            </Badge>
          </div>
        )}

        {/* 3. Datos propuestos del nuevo depósito */}
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '0 1rem' }}>
          <div>
            <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'flex-end' }}>
              <div style={{ flex: 1 }}>
                <Input
                  id={numDepId}
                  label="Número de Depósito"
                  value={numeroDeposito}
                  onChange={(e) => {
                    tocar('numeroDeposito')
                    handleNumeroDepositoChange(e.target.value.toUpperCase())
                  }}
                  autoCapitalize="characters"
                  spellCheck={false}
                  maxLength={50}
                  placeholder="Ej. DEP-2026-00999"
                  disabled={submitting}
                  error={errorVisible('numeroDeposito')}
                  required
                />
              </div>
              <Button
                type="button"
                variant="secondary"
                size="sm"
                loading={checkingDepNum}
                disabled={submitting || checkingDepNum || validarNumeroDeposito(numeroDeposito) !== null}
                onClick={() => void handleCheckNumeroDeposito()}
                style={{ marginBottom: '1rem' }}
              >
                <Search size={14} aria-hidden="true" />
                <span>Verificar N°</span>
              </Button>
            </div>
            {depNumCheckMsg && (
              <Alert variant={depNumCheckMsg.variant} style={{ marginBottom: '0.75rem' }}>
                {depNumCheckMsg.variant === 'info'
                  ? mensajeNumeroSinDeposito(numeroDeposito.trim().toUpperCase())
                  : depNumCheckMsg.text}
              </Alert>
            )}
          </div>
          <Input
            id={depositanteId}
            label="Depositante"
            value={depositante}
            onChange={(e) => {
              tocar('depositante')
              setDepositante(e.target.value)
            }}
            maxLength={150}
            placeholder="Nombre o razón social"
            disabled={submitting}
            error={errorVisible('depositante')}
            required
          />
        </div>

        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(170px, 1fr))', gap: '0 1rem' }}>
          <Select
            id={monedaId}
            label="Moneda"
            value={moneda}
            onChange={(e) => setMoneda(e.target.value)}
            options={MONEDAS_DEPOSITO.map((m) => ({ value: m.codigo, label: m.etiqueta }))}
            disabled={submitting}
            error={errorVisible('moneda')}
            helperText="Los depósitos se registran en soles (PEN)."
            required
          />
          <Input
            id={montoId}
            label="Monto"
            inputMode="decimal"
            value={montoInput}
            onChange={(e) => {
              tocar('monto')
              setMontoInput(e.target.value.replace(',', '.'))
            }}
            placeholder="1500.00"
            disabled={submitting}
            error={errorVisible('monto')}
            required
          />
          <Input
            id={fechaId}
            label="Fecha de Emisión"
            type="datetime-local"
            value={fechaEmisionInput}
            onChange={(e) => {
              tocar('fechaEmision')
              setFechaEmisionInput(e.target.value)
            }}
            disabled={submitting}
            error={errorVisible('fechaEmision')}
            required
          />
        </div>

        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '0 1rem' }}>
          <Input
            id={organoId}
            label="Órgano Jurisdiccional"
            value={organoJurisdiccional}
            onChange={(e) => {
              tocar('organoJurisdiccional')
              setOrganoJurisdiccional(e.target.value)
            }}
            maxLength={150}
            placeholder="Ej. 1er Juzgado Civil de Huamanga"
            disabled={submitting}
            error={errorVisible('organoJurisdiccional')}
            required
          />
          <Input
            id={secretarioId}
            label="Secretario Judicial"
            value={secretario}
            onChange={(e) => {
              tocar('secretario')
              setSecretario(e.target.value)
            }}
            maxLength={100}
            placeholder="Nombre del secretario"
            disabled={submitting}
            error={errorVisible('secretario')}
            required
          />
        </div>

        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '0 1rem' }}>
          <Input
            id={demandanteId}
            label="Demandante"
            value={demandante}
            onChange={(e) => {
              tocar('demandante')
              setDemandante(e.target.value)
            }}
            maxLength={150}
            placeholder="Nombre completo del demandante"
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
            placeholder="Nombre completo del demandado"
            disabled={submitting}
            error={errorVisible('demandado')}
            required
          />
        </div>

        <Input
          id={motivoId}
          label="Motivo del Depósito (Opcional)"
          value={motivoDeposito}
          onChange={(e) => {
              tocar('motivoDeposito')
              setMotivoDeposito(e.target.value)
            }}
          maxLength={200}
          placeholder="Ej. Consignación judicial por pensión alimenticia"
          disabled={submitting}
          error={errorVisible('motivoDeposito')}
        />

        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '0 1rem' }}>
          <Input
            id={proveidoUuidId}
            label="Identificador del archivo del proveído (opcional)"
            value={proveidoArchivoUuid}
            onChange={(e) => {
              tocar('proveidoArchivoUuid')
              setProveidoArchivoUuid(e.target.value)
            }}
            placeholder="Ej. 550e8400-e29b-41d4-a716-446655440000"
            disabled={submitting}
            error={errorVisible('proveidoArchivoUuid')}
          />
          <Input
            id={proveidoHashId}
            label="Hash SHA-256 de Proveído (Opcional)"
            value={proveidoHashSha256}
            onChange={(e) => {
              tocar('proveidoHashSha256')
              setProveidoHashSha256(e.target.value)
            }}
            maxLength={64}
            placeholder="64 caracteres hexadecimales"
            disabled={submitting}
            error={errorVisible('proveidoHashSha256')}
          />
        </div>

        <div style={{ display: 'flex', gap: '0.75rem', marginTop: '0.5rem', flexWrap: 'wrap' }}>
          <Button type="submit" variant="primary" loading={submitting} disabled={submitting || !formularioValido}>
            Enviar Solicitud de Alta
          </Button>
          <Button type="button" variant="secondary" disabled={submitting} onClick={handleReset}>
            Limpiar
          </Button>
        </div>
        {!formularioValido && (
          <p data-testid="alta-deposito-pendientes" style={{ fontSize: '0.8rem', color: 'var(--pj-slate-muted)', marginTop: '0.5rem' }}>
            Para enviar la solicitud falta completar o corregir: {pendientes.join(', ')}.
          </p>
        )}
      </form>

      <ConfirmActionDialog
        open={confirmOpen}
        title="Confirmar Solicitud de Alta de Depósito"
        description="Se registrará una solicitud de alta de depósito pendiente de validación. El depósito no existirá hasta que un validador independiente la apruebe."
        confirmLabel="Confirmar y Enviar Solicitud"
        tone="primary"
        loading={submitting}
        summaryItems={summaryItems}
        onConfirm={() => void handleConfirmedSubmit()}
        onCancel={() => {
          if (!submitting) setConfirmOpen(false)
        }}
      />
    </section>
  )
}
