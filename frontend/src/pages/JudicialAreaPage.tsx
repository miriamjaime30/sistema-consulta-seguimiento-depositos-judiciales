import React, { useEffect, useRef, useState } from 'react'
import { Shield, FilePlus, FilePlus2, Search, Users, CheckSquare, UserPlus, FileEdit } from 'lucide-react'
import { useAuth } from '../context/AuthContext'
import { Input } from '../components/common/Input'
import { EntradaIdentificador } from '../components/common/EntradaIdentificador'
import { Button } from '../components/common/Button'
import { Alert } from '../components/common/Alert'
import { judicialService } from '../services/judicial.service'
import { normalizarNumeroOficial, parsePositiveId } from '../utils/identificadores'
import { ExpedienteJudicial } from '../types/expediente.types'
import { DepositoJudicial } from '../types/deposito.types'
import { mensajeErrorJudicial, type OverridesErrorJudicial } from '../utils/erroresJudiciales'
import { etiquetaEstado } from '../utils/etiquetasUI'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  descomponerNumeroExpediente,
  errorNumeroExpediente,
  normalizarNumeroExpediente,
} from '../utils/numeroExpediente'
import { validarTextoInstitucional } from '../utils/validacionesFormulario'
import { Badge, mapEstadoToBadgeVariant } from '../components/common/Badge'
import { AltaDepositoPanel } from '../components/judicial/AltaDepositoPanel'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { ModificacionDepositoPanel } from '../components/judicial/ModificacionDepositoPanel'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'

/**
 * TASK-100B: textos funcionales por operación para `mensajeErrorJudicial`. Los redacta el frontend
 * (nunca provienen del backend) y no repiten el criterio ni identificadores: el campo de búsqueda
 * conserva el valor ingresado.
 */
const VALIDACION_CRITERIO = 'El criterio de búsqueda no es válido. Revíselo e inténtelo nuevamente.'

const OVERRIDES_CONSULTA_EXPEDIENTE_NUMERO: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un expediente con el número oficial indicado. Verifique el número e inténtelo nuevamente.',
  validacion: VALIDACION_CRITERIO,
}

const OVERRIDES_CONSULTA_EXPEDIENTE_ID: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un expediente con el código interno indicado. Verifique el código e inténtelo nuevamente.',
  validacion: VALIDACION_CRITERIO,
}

const OVERRIDES_CONSULTA_DEPOSITO_NUMERO: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un depósito con el número oficial indicado. Verifique el número e inténtelo nuevamente.',
  validacion: VALIDACION_CRITERIO,
}

const OVERRIDES_CONSULTA_DEPOSITO_ID: OverridesErrorJudicial = {
  inexistencia: 'No se encontró un depósito con el código interno indicado. Verifique el código e inténtelo nuevamente.',
  validacion: VALIDACION_CRITERIO,
}

const OVERRIDES_REGISTRO_EXPEDIENTE: OverridesErrorJudicial = {
  validacion: 'Los datos del expediente no son válidos. Revise los campos e inténtelo nuevamente.',
  conflicto:
    'No se pudo registrar el expediente porque ya existe uno con ese número o entra en conflicto con información registrada. Verifique el número de expediente.',
  'regla-negocio': 'Los datos del expediente no cumplen las reglas de registro. Revíselos e inténtelo nuevamente.',
}

type JudicialTab =
  | 'consultar'
  | 'nuevo-expediente'
  | 'alta-deposito'
  | 'modificar-deposito'
  | 'beneficiarios'
  | 'asociaciones'
  | 'bandeja'

/**
 * Área operativa de judicial-service.
 * Alineación estricta con RBAC granular del backend (TASK-RBAC-02):
 * - Consulta de expedientes (`GET /api/v1/expedientes/{id}`): permiso `EXPEDIENTE_CONSULTAR`.
 * - Consulta de depósitos (`GET /api/v1/depositos/{id}`): permisos `DEPOSITO_REGISTRAR` o `DEPOSITO_VALIDAR`.
 * - Registro de expedientes (`POST /api/v1/expedientes`): permiso granular `DEPOSITO_REGISTRAR`.
 * - `ADMINISTRADOR` queda estrictamente excluido de todas las operaciones judiciales.
 */
export const JudicialAreaPage: React.FC = () => {
  const { user, hasAuthority, hasAnyAuthority } = useAuth()
  const canConsultExpediente = hasAuthority('EXPEDIENTE_CONSULTAR')
  const canConsultDeposito = hasAnyAuthority(['DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR'])
  const canRegisterExpediente = hasAuthority('DEPOSITO_REGISTRAR')
  const canConsultAsociaciones = hasAuthority('ASOCIACION_CONSULTAR')
  const canRequestRevocation = hasAuthority('ASOCIACION_REVOCAR_SOLICITAR')
  const canValidateRevocations = hasAuthority('ASOCIACION_REVOCAR_VALIDAR')
  const canValidateBandeja = hasAnyAuthority(['DEPOSITO_VALIDAR', 'ASOCIACION_REVOCAR_VALIDAR'])
  const canConsultBeneficiario = hasAnyAuthority(['DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR'])
  const canViewBeneficiariosTab = canRegisterExpediente || canConsultBeneficiario
  const canViewConsultTab = canConsultExpediente || canConsultDeposito
  // TASK-77F (P0-1): el alta directa de depósitos está retirada; el único camino es la solicitud
  // ALTA_DEPOSITO (cuatro ojos), ofrecida en la pestaña 'alta-deposito'.
  // TASK-94 (B3): solicitar el alta de un depósito exige verificar antes el expediente
  // (GET /expedientes/{id}, EXPEDIENTE_CONSULTAR). Sin ese permiso el flujo no puede completarse,
  // así que no se ofrece. No amplía ni reduce permisos: el backend sigue siendo la autoridad.
  const canOperateDepositoConExpediente = canRegisterExpediente && canConsultExpediente

  const visibleTabs: JudicialTab[] = [
    ...(canViewConsultTab ? (['consultar'] as const) : []),
    ...(canRegisterExpediente ? (['nuevo-expediente'] as const) : []),
    ...(canOperateDepositoConExpediente ? (['alta-deposito'] as const) : []),
    ...(canRegisterExpediente ? (['modificar-deposito'] as const) : []),
    ...(canViewBeneficiariosTab ? (['beneficiarios'] as const) : []),
    ...(canConsultAsociaciones ? (['asociaciones'] as const) : []),
    ...(canValidateBandeja ? (['bandeja'] as const) : []),
  ]

  const initialTab: JudicialTab = visibleTabs[0] ?? 'consultar'

  const [activeTab, setActiveTab] = useState<JudicialTab>(initialTab)

  const handleTabKeyDown = (e: React.KeyboardEvent<HTMLDivElement>) => {
    if (visibleTabs.length < 2) return
    const currentIndex = visibleTabs.indexOf(activeTab)
    if (currentIndex === -1) return
    let nextIndex: number | null = null
    if (e.key === 'ArrowRight') nextIndex = (currentIndex + 1) % visibleTabs.length
    else if (e.key === 'ArrowLeft') nextIndex = (currentIndex - 1 + visibleTabs.length) % visibleTabs.length
    else if (e.key === 'Home') nextIndex = 0
    else if (e.key === 'End') nextIndex = visibleTabs.length - 1
    if (nextIndex !== null) {
      e.preventDefault()
      const nextTab = visibleTabs[nextIndex]
      setActiveTab(nextTab)
      const btn = document.getElementById(`tab-${nextTab}`)
      btn?.focus()
    }
  }

  // Estado para consulta de expediente
  const [expSearchMode, setExpSearchMode] = useState<'numero' | 'id'>('numero')
  const [searchExpId, setSearchExpId] = useState('')
  const [expedienteResult, setExpedienteResult] = useState<ExpedienteJudicial | null>(null)
  const [searchLoading, setSearchLoading] = useState(false)
  const [searchError, setSearchError] = useState<string | null>(null)
  const [searchExpIntentado, setSearchExpIntentado] = useState(false)
  const searchExpAbortRef = useRef<AbortController | null>(null)
  const searchDepAbortRef = useRef<AbortController | null>(null)
  const expRequestSeqRef = useRef(0)
  const depRequestSeqRef = useRef(0)
  const mountedRef = useRef(true)

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
      expRequestSeqRef.current += 1
      depRequestSeqRef.current += 1
      searchExpAbortRef.current?.abort()
      searchExpAbortRef.current = null
      searchDepAbortRef.current?.abort()
      searchDepAbortRef.current = null
    }
  }, [])

  // TASK-UX-03 (G): el año, el distrito, el órgano, la especialidad y el juzgado se derivan del número oficial
  // (no se capturan por separado), de modo que no pueden contradecirlo. El backend vuelve a comprobar la coherencia.
  const NUEVO_EXPEDIENTE_VACIO = { numeroExpediente: '', materia: '' }
  const [nuevoExp, setNuevoExp] = useState(NUEVO_EXPEDIENTE_VACIO)
  const [nuevoExpIntentado, setNuevoExpIntentado] = useState(false)
  const componentesNuevoExp = descomponerNumeroExpediente(nuevoExp.numeroExpediente)
  const errorNumeroNuevoExp = errorNumeroExpediente(nuevoExp.numeroExpediente, { exigirCompleto: true })
  const errorMateriaNuevoExp = validarTextoInstitucional(nuevoExp.materia, {
    obligatorio: false,
    max: 150,
    etiqueta: 'La materia procesal',
    femenino: true,
  })
  const nuevoExpValido = !errorNumeroNuevoExp && !errorMateriaNuevoExp && componentesNuevoExp !== null
  const [createExpLoading, setCreateExpLoading] = useState(false)
  const [createExpSuccess, setCreateExpSuccess] = useState<string | null>(null)
  const [createExpError, setCreateExpError] = useState<string | null>(null)

  // Estado para consulta de depósito
  const [depSearchMode, setDepSearchMode] = useState<'numero' | 'id'>('numero')
  const [searchDepId, setSearchDepId] = useState('')
  const [depositoResult, setDepositoResult] = useState<DepositoJudicial | null>(null)
  const [depLoading, setDepLoading] = useState(false)
  const [depError, setDepError] = useState<string | null>(null)

  const invalidateExpSearch = () => {
    searchExpAbortRef.current?.abort()
    searchExpAbortRef.current = null
    expRequestSeqRef.current += 1
    setSearchLoading(false)
    setSearchError(null)
    setExpedienteResult(null)
  }

  const invalidateDepSearch = () => {
    searchDepAbortRef.current?.abort()
    searchDepAbortRef.current = null
    depRequestSeqRef.current += 1
    setDepLoading(false)
    setDepError(null)
    setDepositoResult(null)
  }

  const handleSearchExpediente = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!canConsultExpediente) return
    invalidateExpSearch()
    setSearchExpIntentado(true)

    // TASK-UX-03 (A): por número solo se consulta un número oficial completo (con la máscara aplicada).
    const query = expSearchMode === 'numero' ? normalizarNumeroExpediente(searchExpId) ?? '' : normalizarNumeroOficial(searchExpId)
    if (expSearchMode === 'numero' && searchExpId.trim() && !query) {
      setSearchError('Complete el número oficial del expediente (ej. 00999-2026-0-0501-JR-CI-01).')
      return
    }
    if (!query) {
      setSearchError(
        expSearchMode === 'numero'
          ? 'Por favor ingrese el número oficial del expediente.'
          : 'Por favor ingrese el código interno (ID) del expediente.'
      )
      return
    }

    let parsedId: number | null = null
    if (expSearchMode === 'id') {
      parsedId = parsePositiveId(query)
      if (!parsedId) {
        setSearchError('El código interno de expediente debe ser un entero positivo válido.')
        return
      }
    }

    const controller = new AbortController()
    searchExpAbortRef.current = controller
    const seq = ++expRequestSeqRef.current

    setSearchLoading(true)
    try {
      const data =
        expSearchMode === 'id' && parsedId !== null
          ? await judicialService.getExpediente(parsedId, controller.signal)
          : await judicialService.getExpedienteByNumero(query, controller.signal)
      if (!mountedRef.current || controller.signal.aborted || seq !== expRequestSeqRef.current) return
      setExpedienteResult(data)
    } catch (err) {
      if (!mountedRef.current || controller.signal.aborted || seq !== expRequestSeqRef.current) return
      // TASK-100B: mensaje institucional; una cancelación devuelve null y no se muestra.
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'consultar expedientes' },
        expSearchMode === 'id' ? OVERRIDES_CONSULTA_EXPEDIENTE_ID : OVERRIDES_CONSULTA_EXPEDIENTE_NUMERO
      )
      if (mensaje) setSearchError(mensaje)
    } finally {
      if (mountedRef.current && seq === expRequestSeqRef.current) {
        if (searchExpAbortRef.current === controller) {
          searchExpAbortRef.current = null
        }
        setSearchLoading(false)
      }
    }
  }

  const handleCreateExpediente = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!canRegisterExpediente) return

    setCreateExpError(null)
    setCreateExpSuccess(null)
    setNuevoExpIntentado(true)

    const numero = normalizarNumeroExpediente(nuevoExp.numeroExpediente)
    const componentes = descomponerNumeroExpediente(nuevoExp.numeroExpediente)
    if (!numero || !componentes || errorMateriaNuevoExp || createExpLoading) {
      setCreateExpError(errorNumeroNuevoExp ?? errorMateriaNuevoExp ?? 'Revise los datos del expediente.')
      return
    }

    setCreateExpLoading(true)
    try {
      const created = await judicialService.crearExpediente({
        numeroExpediente: numero,
        anio: Number(componentes.anio),
        codigoDistritoJudicial: componentes.codigoDistritoJudicial,
        tipoOrgano: componentes.tipoOrgano,
        especialidad: componentes.especialidad,
        numeroJuzgado: componentes.numeroJuzgado,
        materia: nuevoExp.materia.trim() || undefined,
      })
      setCreateExpSuccess(`Expediente ${created.numeroExpediente} registrado correctamente.`)
      setNuevoExp(NUEVO_EXPEDIENTE_VACIO)
      setNuevoExpIntentado(false)
    } catch (err) {
      const mensaje = mensajeErrorJudicial(err, { accion: 'registrar expedientes' }, OVERRIDES_REGISTRO_EXPEDIENTE)
      if (mensaje) setCreateExpError(mensaje)
    } finally {
      setCreateExpLoading(false)
    }
  }

  const handleSearchDeposito = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!canConsultDeposito) return
    invalidateDepSearch()

    const query = normalizarNumeroOficial(searchDepId)
    if (!query) {
      setDepError(
        depSearchMode === 'numero'
          ? 'Por favor ingrese el número oficial del depósito.'
          : 'Por favor ingrese el código interno (ID) del depósito.'
      )
      return
    }

    let parsedId: number | null = null
    if (depSearchMode === 'id') {
      parsedId = parsePositiveId(query)
      if (!parsedId) {
        setDepError('El código interno de depósito debe ser un entero positivo válido.')
        return
      }
    }

    const controller = new AbortController()
    searchDepAbortRef.current = controller
    const seq = ++depRequestSeqRef.current

    setDepLoading(true)
    try {
      const data =
        depSearchMode === 'id' && parsedId !== null
          ? await judicialService.getDeposito(parsedId, controller.signal)
          : await judicialService.getDepositoByNumero(query, controller.signal)
      if (!mountedRef.current || controller.signal.aborted || seq !== depRequestSeqRef.current) return
      setDepositoResult(data)
    } catch (err) {
      if (!mountedRef.current || controller.signal.aborted || seq !== depRequestSeqRef.current) return
      // TASK-100B: mensaje institucional; una cancelación devuelve null y no se muestra.
      const mensaje = mensajeErrorJudicial(
        err,
        { accion: 'consultar depósitos' },
        depSearchMode === 'id' ? OVERRIDES_CONSULTA_DEPOSITO_ID : OVERRIDES_CONSULTA_DEPOSITO_NUMERO
      )
      if (mensaje) setDepError(mensaje)
    } finally {
      if (mountedRef.current && seq === depRequestSeqRef.current) {
        if (searchDepAbortRef.current === controller) {
          searchDepAbortRef.current = null
        }
        setDepLoading(false)
      }
    }
  }

  return (
    <div>
      <div style={{ marginBottom: '2rem' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '0.4rem', color: 'var(--pj-crimson)' }}>
          <Shield size={20} aria-hidden="true" />
          <span style={{ fontSize: '0.85rem', fontWeight: 600, textTransform: 'uppercase', letterSpacing: '0.04em' }}>
            Despacho Judicial • Personal Autorizado
          </span>
        </div>
        <h1 style={{ fontSize: '2rem' }}>Gestión Jurisdiccional y Depósitos</h1>
        <p style={{ fontSize: '0.925rem', color: 'var(--pj-slate-light)', marginTop: '0.25rem' }}>
          {/* TASK-UX-03 (H): se identifica al operador por su usuario institucional; el UUID no se muestra. */}
          Operador autenticado: <strong data-testid="operador-identificador">{user?.username}</strong>
        </p>
        {!canRegisterExpediente && (
          <div style={{ marginTop: '0.75rem' }}>
            <Badge variant="info">
              Perfil de Validación / Consulta únicamente (sin autorización para registrar)
            </Badge>
          </div>
        )}
      </div>

      {/* Pestañas visibles según permisos reales */}
      <div
        role="tablist"
        aria-label="Operaciones judiciales"
        onKeyDown={handleTabKeyDown}
        style={{
          display: 'flex',
          flexWrap: 'wrap',
          gap: '0.5rem',
          borderBottom: '1px solid var(--pj-border)',
          marginBottom: '2rem',
        }}
      >
        {canViewConsultTab && (
          <button
            id="tab-consultar"
            type="button"
            role="tab"
            aria-selected={activeTab === 'consultar'}
            onClick={() => setActiveTab('consultar')}
            className="pj-btn pj-btn-sm"
            style={{
              borderRadius: 'var(--radius-sm) var(--radius-sm) 0 0',
              borderBottom: activeTab === 'consultar' ? '2px solid var(--pj-crimson)' : '2px solid transparent',
              backgroundColor: activeTab === 'consultar' ? 'var(--pj-paper)' : 'transparent',
              color: activeTab === 'consultar' ? 'var(--pj-crimson)' : 'var(--pj-slate)',
              fontWeight: 600,
            }}
          >
            <Search size={15} aria-hidden="true" />
            <span>Consultar Expediente / Depósito</span>
          </button>
        )}

        {canRegisterExpediente && (
          <button
            id="tab-nuevo-expediente"
            type="button"
            role="tab"
            aria-selected={activeTab === 'nuevo-expediente'}
            onClick={() => setActiveTab('nuevo-expediente')}
            className="pj-btn pj-btn-sm"
            style={{
              borderRadius: 'var(--radius-sm) var(--radius-sm) 0 0',
              borderBottom: activeTab === 'nuevo-expediente' ? '2px solid var(--pj-crimson)' : '2px solid transparent',
              backgroundColor: activeTab === 'nuevo-expediente' ? 'var(--pj-paper)' : 'transparent',
              color: activeTab === 'nuevo-expediente' ? 'var(--pj-crimson)' : 'var(--pj-slate)',
              fontWeight: 600,
            }}
          >
            <FilePlus size={15} aria-hidden="true" />
            <span>Registrar Nuevo Expediente</span>
          </button>
        )}

        {canOperateDepositoConExpediente && (
          <button
            id="tab-alta-deposito"
            type="button"
            role="tab"
            aria-controls="panel-alta-deposito"
            aria-selected={activeTab === 'alta-deposito'}
            onClick={() => setActiveTab('alta-deposito')}
            className="pj-btn pj-btn-sm"
            style={{
              borderRadius: 'var(--radius-sm) var(--radius-sm) 0 0',
              borderBottom: activeTab === 'alta-deposito' ? '2px solid var(--pj-crimson)' : '2px solid transparent',
              backgroundColor: activeTab === 'alta-deposito' ? 'var(--pj-paper)' : 'transparent',
              color: activeTab === 'alta-deposito' ? 'var(--pj-crimson)' : 'var(--pj-slate)',
              fontWeight: 600,
            }}
          >
            <FilePlus2 size={15} aria-hidden="true" />
            <span>Solicitar Alta Depósito</span>
          </button>
        )}

        {canRegisterExpediente && (
          <button
            id="tab-modificar-deposito"
            type="button"
            role="tab"
            aria-controls="panel-modificar-deposito"
            aria-selected={activeTab === 'modificar-deposito'}
            onClick={() => setActiveTab('modificar-deposito')}
            className="pj-btn pj-btn-sm"
            style={{
              borderRadius: 'var(--radius-sm) var(--radius-sm) 0 0',
              borderBottom: activeTab === 'modificar-deposito' ? '2px solid var(--pj-crimson)' : '2px solid transparent',
              backgroundColor: activeTab === 'modificar-deposito' ? 'var(--pj-paper)' : 'transparent',
              color: activeTab === 'modificar-deposito' ? 'var(--pj-crimson)' : 'var(--pj-slate)',
              fontWeight: 600,
            }}
          >
            <FileEdit size={15} aria-hidden="true" />
            <span>Solicitar Modificación</span>
          </button>
        )}

        {canViewBeneficiariosTab && (
          <button
            id="tab-beneficiarios"
            type="button"
            role="tab"
            aria-controls="panel-beneficiarios"
            aria-selected={activeTab === 'beneficiarios'}
            onClick={() => setActiveTab('beneficiarios')}
            className="pj-btn pj-btn-sm"
            style={{
              borderRadius: 'var(--radius-sm) var(--radius-sm) 0 0',
              borderBottom: activeTab === 'beneficiarios' ? '2px solid var(--pj-crimson)' : '2px solid transparent',
              backgroundColor: activeTab === 'beneficiarios' ? 'var(--pj-paper)' : 'transparent',
              color: activeTab === 'beneficiarios' ? 'var(--pj-crimson)' : 'var(--pj-slate)',
              fontWeight: 600,
            }}
          >
            <UserPlus size={15} aria-hidden="true" />
            <span>{canRegisterExpediente ? 'Beneficiarios y Asociar' : 'Beneficiarios'}</span>
          </button>
        )}

        {canConsultAsociaciones && (
          <button
            id="tab-asociaciones"
            type="button"
            role="tab"
            aria-controls="panel-asociaciones"
            aria-selected={activeTab === 'asociaciones'}
            onClick={() => setActiveTab('asociaciones')}
            className="pj-btn pj-btn-sm"
            style={{
              borderRadius: 'var(--radius-sm) var(--radius-sm) 0 0',
              borderBottom: activeTab === 'asociaciones' ? '2px solid var(--pj-crimson)' : '2px solid transparent',
              backgroundColor: activeTab === 'asociaciones' ? 'var(--pj-paper)' : 'transparent',
              color: activeTab === 'asociaciones' ? 'var(--pj-crimson)' : 'var(--pj-slate)',
              fontWeight: 600,
            }}
          >
            <Users size={15} aria-hidden="true" />
            <span>Asociaciones</span>
          </button>
        )}

        {canValidateBandeja && (
          <button
            id="tab-bandeja"
            type="button"
            role="tab"
            aria-controls="panel-bandeja"
            aria-selected={activeTab === 'bandeja'}
            onClick={() => setActiveTab('bandeja')}
            className="pj-btn pj-btn-sm"
            style={{
              borderRadius: 'var(--radius-sm) var(--radius-sm) 0 0',
              borderBottom: activeTab === 'bandeja' ? '2px solid var(--pj-crimson)' : '2px solid transparent',
              backgroundColor: activeTab === 'bandeja' ? 'var(--pj-paper)' : 'transparent',
              color: activeTab === 'bandeja' ? 'var(--pj-crimson)' : 'var(--pj-slate)',
              fontWeight: 600,
            }}
          >
            <CheckSquare size={15} aria-hidden="true" />
            <span>Bandeja Cuatro Ojos</span>
          </button>
        )}
      </div>

      {/* Pestaña: Consultar */}
      {activeTab === 'consultar' && canViewConsultTab && (
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(320px, 1fr))', gap: '2rem' }}>
          {/* Consulta de Expediente */}
          {canConsultExpediente && (
            <div className="pj-card">
              <h2 style={{ fontSize: '1.25rem', marginBottom: '1rem' }}>Consultar Causa Judicial</h2>
              <form onSubmit={handleSearchExpediente} style={{ marginBottom: '1.5rem' }} noValidate>
                <fieldset style={{ border: 0, padding: 0, margin: '0 0 0.75rem 0' }}>
                  <legend style={{ fontSize: '0.8rem', fontWeight: 600, marginBottom: '0.35rem', color: 'var(--pj-slate)' }}>
                    Criterio de búsqueda de expediente
                  </legend>
                  <div style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap' }}>
                    <label style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem', fontSize: '0.85rem', cursor: 'pointer' }}>
                      <input
                        type="radio"
                        name="expSearchMode"
                        value="numero"
                        checked={expSearchMode === 'numero'}
                        onChange={() => {
                          setExpSearchMode('numero')
                          setSearchExpId('')
                          setSearchExpIntentado(false)
                          invalidateExpSearch()
                        }}
                      />
                      <span>Número de Expediente</span>
                    </label>
                    <label style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem', fontSize: '0.85rem', cursor: 'pointer' }}>
                      <input
                        type="radio"
                        name="expSearchMode"
                        value="id"
                        checked={expSearchMode === 'id'}
                        onChange={() => {
                          setExpSearchMode('id')
                          setSearchExpId('')
                          setSearchExpIntentado(false)
                          invalidateExpSearch()
                        }}
                      />
                      <span>Código Interno (ID)</span>
                    </label>
                  </div>
                </fieldset>
                {expSearchMode === 'numero' ? (
                  <NumeroExpedienteInput
                    label="Número de Expediente"
                    id="search-exp-id"
                    value={searchExpId}
                    exigirCompleto={searchExpIntentado}
                    onChange={(valor) => {
                      setSearchExpId(valor)
                      setSearchExpIntentado(false)
                      invalidateExpSearch()
                    }}
                  />
                ) : (
                  <EntradaIdentificador
                    tipo="id-interno"
                    label="Código Interno de Expediente (ID)"
                    id="search-exp-id"
                    value={searchExpId}
                    onValorChange={(valor) => {
                      setSearchExpId(valor)
                      invalidateExpSearch()
                    }}
                    placeholder="Ej. 2"
                    required
                  />
                )}
                <Button type="submit" variant="primary" loading={searchLoading}>
                  Consultar en Despacho
                </Button>
              </form>

              {searchError && <Alert variant="danger">{searchError}</Alert>}

              {expedienteResult && (
                <div style={{ borderTop: '1px solid var(--pj-border)', paddingTop: '1rem' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '0.75rem' }}>
                    <h3 style={{ fontSize: '1.05rem' }}>{expedienteResult.numeroExpediente}</h3>
                    <Badge variant={mapEstadoToBadgeVariant(expedienteResult.estado)}>
                      {etiquetaEstado(expedienteResult.estado)}
                    </Badge>
                  </div>
                  <div style={{ fontSize: '0.85rem', display: 'flex', flexDirection: 'column', gap: '0.35rem' }}>
                    <div><strong>ID Causa:</strong> {expedienteResult.idExpediente}</div>
                    <div><strong>Año / Distrito:</strong> {expedienteResult.anio} • {expedienteResult.codigoDistritoJudicial}</div>
                    <div><strong>Materia:</strong> {expedienteResult.materia || 'No especificada'}</div>
                    <div><strong>Órgano:</strong> {expedienteResult.tipoOrgano} • {expedienteResult.especialidad} (Juzgado {expedienteResult.numeroJuzgado})</div>
                    {expedienteResult.versionAgregado != null && (
                      <div><strong>Versión del registro:</strong> v{expedienteResult.versionAgregado}</div>
                    )}
                  </div>
                </div>
              )}
            </div>
          )}

          {/* Consulta de Depósito */}
          {canConsultDeposito && (
            <div className="pj-card">
              <h2 style={{ fontSize: '1.25rem', marginBottom: '1rem' }}>Consultar Depósito Judicial</h2>
              <form onSubmit={handleSearchDeposito} style={{ marginBottom: '1.5rem' }} noValidate>
                <fieldset style={{ border: 0, padding: 0, margin: '0 0 0.75rem 0' }}>
                  <legend style={{ fontSize: '0.8rem', fontWeight: 600, marginBottom: '0.35rem', color: 'var(--pj-slate)' }}>
                    Criterio de búsqueda de depósito
                  </legend>
                  <div style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap' }}>
                    <label style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem', fontSize: '0.85rem', cursor: 'pointer' }}>
                      <input
                        type="radio"
                        name="depSearchMode"
                        value="numero"
                        checked={depSearchMode === 'numero'}
                        onChange={() => {
                          // TASK-UX-04E-FIX-01 (H7): un ID interno no es un número de depósito: no se conserva.
                          setDepSearchMode('numero')
                          setSearchDepId('')
                          invalidateDepSearch()
                        }}
                      />
                      <span>Número de Depósito</span>
                    </label>
                    <label style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem', fontSize: '0.85rem', cursor: 'pointer' }}>
                      <input
                        type="radio"
                        name="depSearchMode"
                        value="id"
                        checked={depSearchMode === 'id'}
                        onChange={() => {
                          // TASK-UX-04E-FIX-01 (H7): un número de depósito no es un ID interno: no se conserva.
                          setDepSearchMode('id')
                          setSearchDepId('')
                          invalidateDepSearch()
                        }}
                      />
                      <span>Código Interno (ID)</span>
                    </label>
                  </div>
                </fieldset>
                {depSearchMode === 'id' ? (
                  <EntradaIdentificador
                    tipo="id-interno"
                    label="Código Interno de Depósito (ID)"
                    id="search-dep-id"
                    value={searchDepId}
                    onValorChange={(valor) => {
                      setSearchDepId(valor)
                      invalidateDepSearch()
                    }}
                    placeholder="Ej. 2"
                    required
                  />
                ) : (
                  <Input
                    label="Número de Depósito Judicial"
                    id="search-dep-id"
                    value={searchDepId}
                    onChange={(e) => {
                      setSearchDepId(e.target.value)
                      invalidateDepSearch()
                    }}
                    placeholder="Ej. DEP-2026-0001"
                    required
                  />
                )}
                <Button type="submit" variant="secondary" loading={depLoading}>
                  Consultar Depósito
                </Button>
              </form>

              {depError && <Alert variant="danger">{depError}</Alert>}

              {depositoResult && (
                <div style={{ borderTop: '1px solid var(--pj-border)', paddingTop: '1rem' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '0.75rem' }}>
                    <h3 style={{ fontSize: '1.05rem' }}>N° Depósito: {depositoResult.numeroDeposito}</h3>
                    <Badge variant={mapEstadoToBadgeVariant(depositoResult.estadoDeposito)}>
                      {etiquetaEstado(depositoResult.estadoDeposito)}
                    </Badge>
                  </div>
                  <div style={{ fontSize: '0.85rem', display: 'flex', flexDirection: 'column', gap: '0.35rem' }}>
                    <div><strong>ID Depósito:</strong> {depositoResult.idDeposito}</div>
                    <div><strong>Monto Consignado:</strong> {depositoResult.moneda} {depositoResult.monto}</div>
                    <div><strong>Depositante:</strong> {depositoResult.depositante}</div>
                    <div><strong>Expediente Vinculado:</strong> #{depositoResult.idExpediente}</div>
                    {depositoResult.idBeneficiario != null && (
                      <div><strong>ID Beneficiario Asociado:</strong> #{depositoResult.idBeneficiario}</div>
                    )}
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      )}

      {/* Pestaña: Registrar Nuevo Expediente (únicamente permiso granular DEPOSITO_REGISTRAR) */}
      {activeTab === 'nuevo-expediente' && canRegisterExpediente && (
        <div className="pj-card" style={{ maxWidth: '640px' }}>
          <h2 style={{ fontSize: '1.25rem', marginBottom: '0.5rem' }}>Apertura de Expediente Judicial</h2>
          <p style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)', marginBottom: '1.5rem' }}>
            El registro quedará atribuido a su usuario y se incorporará a los reportes del sistema.
          </p>

          {createExpSuccess && (
            <Alert variant="success" style={{ marginBottom: '1.5rem' }}>
              {createExpSuccess}
            </Alert>
          )}

          {createExpError && (
            <Alert variant="danger" style={{ marginBottom: '1.5rem' }}>
              {createExpError}
            </Alert>
          )}

          <form onSubmit={handleCreateExpediente} noValidate>
            <NumeroExpedienteInput
              label="Número de Expediente Único (PJ)"
              id="new-exp-numero"
              value={nuevoExp.numeroExpediente}
              exigirCompleto={nuevoExpIntentado}
              onChange={(valor) => {
                setNuevoExp({ ...nuevoExp, numeroExpediente: valor })
                setCreateExpError(null)
                setCreateExpSuccess(null)
              }}
              helperText="Los guiones se completan automáticamente. El año, el distrito, el órgano, la especialidad y el juzgado se toman del número."
            />

            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(150px, 1fr))', gap: '1rem' }}>
              <Input label="Año Judicial" id="new-exp-anio" value={componentesNuevoExp?.anio ?? ''} placeholder="—" readOnly aria-readonly />
              <Input
                label="Código Distrito Judicial"
                id="new-exp-distrito"
                value={componentesNuevoExp?.codigoDistritoJudicial ?? ''}
                placeholder="—"
                readOnly
                aria-readonly
              />
              <Input label="Tipo Órgano" id="new-exp-organo" value={componentesNuevoExp?.tipoOrgano ?? ''} placeholder="—" readOnly aria-readonly />
              <Input
                label="Especialidad"
                id="new-exp-especialidad"
                value={componentesNuevoExp?.especialidad ?? ''}
                placeholder="—"
                readOnly
                aria-readonly
              />
              <Input
                label="N° Juzgado"
                id="new-exp-juzgado"
                value={componentesNuevoExp?.numeroJuzgado ?? ''}
                placeholder="—"
                readOnly
                aria-readonly
              />
            </div>

            <Input
              label="Materia Procesal"
              id="new-exp-materia"
              value={nuevoExp.materia}
              onChange={(e) => setNuevoExp({ ...nuevoExp, materia: e.target.value })}
              maxLength={150}
              placeholder="Ej. Alimentos / Obligación de dar suma de dinero"
              error={errorMateriaNuevoExp ?? undefined}
            />

            <Button
              type="submit"
              variant="primary"
              loading={createExpLoading}
              disabled={!nuevoExpValido || createExpLoading}
              style={{ marginTop: '0.5rem' }}
            >
              Registrar en Sistema Judicial
            </Button>
          </form>
        </div>
      )}

      {activeTab === 'alta-deposito' && canOperateDepositoConExpediente && (
        <div id="panel-alta-deposito" role="tabpanel" aria-labelledby="tab-alta-deposito">
          <AltaDepositoPanel
            canRegister={canRegisterExpediente}
            canConsultExpediente={canConsultExpediente}
            canConsultBeneficiario={canConsultBeneficiario}
            canConsultAsociaciones={canConsultAsociaciones}
          />
        </div>
      )}

      {activeTab === 'modificar-deposito' && canRegisterExpediente && (
        <div id="panel-modificar-deposito" role="tabpanel" aria-labelledby="tab-modificar-deposito">
          <ModificacionDepositoPanel canRegister={canRegisterExpediente} />
        </div>
      )}

      {activeTab === 'beneficiarios' && canViewBeneficiariosTab && (
        <div id="panel-beneficiarios" role="tabpanel" aria-labelledby="tab-beneficiarios">
          <BeneficiariosPanel
            canRegister={canRegisterExpediente}
            canConsultBeneficiario={canConsultBeneficiario}
            canConsultExpediente={canConsultExpediente}
            canConsultDeposito={canConsultDeposito}
          />
        </div>
      )}

      {activeTab === 'asociaciones' && canConsultAsociaciones && (
        <div id="panel-asociaciones" role="tabpanel" aria-labelledby="tab-asociaciones">
          <AsociacionesPanel
            canConsult={canConsultAsociaciones}
            canRequestRevocation={canRequestRevocation}
            currentUserId={user?.id}
            canConsultExpediente={canConsultExpediente}
            canConsultBeneficiario={canConsultBeneficiario}
          />
        </div>
      )}

      {activeTab === 'bandeja' && canValidateBandeja && (
        <div id="panel-bandeja" role="tabpanel" aria-labelledby="tab-bandeja">
          <SolicitudesValidacionPanel
            canValidate={canValidateBandeja}
            canConsultAsociaciones={canConsultAsociaciones}
            canValidateRevocations={canValidateRevocations}
            canConsultDeposito={canConsultDeposito}
            currentUserId={user?.id}
          />
        </div>
      )}

      {visibleTabs.length === 0 && (
        <Alert variant="warning">
          Su cuenta autenticada no dispone de permisos operativos habilitados para este módulo judicial.
        </Alert>
      )}
    </div>
  )
}
