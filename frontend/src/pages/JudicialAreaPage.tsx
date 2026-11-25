import React, { useState } from 'react'
import { Shield, FilePlus, Search, Users, CheckSquare } from 'lucide-react'
import { useAuth } from '../context/AuthContext'
import { Input } from '../components/common/Input'
import { Button } from '../components/common/Button'
import { Alert } from '../components/common/Alert'
import { judicialService } from '../services/judicial.service'
import { ExpedienteJudicial } from '../types/expediente.types'
import { DepositoJudicial } from '../types/deposito.types'
import { ApiError } from '../types/api.types'
import { Badge, mapEstadoToBadgeVariant } from '../components/common/Badge'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'

type JudicialTab = 'consultar' | 'nuevo-expediente' | 'asociaciones' | 'bandeja'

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
  const canViewConsultTab = canConsultExpediente || canConsultDeposito

  const visibleTabs: JudicialTab[] = [
    ...(canViewConsultTab ? (['consultar'] as const) : []),
    ...(canRegisterExpediente ? (['nuevo-expediente'] as const) : []),
    ...(canConsultAsociaciones ? (['asociaciones'] as const) : []),
    ...(canValidateRevocations ? (['bandeja'] as const) : []),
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
  const [searchExpId, setSearchExpId] = useState('')
  const [expedienteResult, setExpedienteResult] = useState<ExpedienteJudicial | null>(null)
  const [searchLoading, setSearchLoading] = useState(false)
  const [searchError, setSearchError] = useState<string | null>(null)

  // Estado para creación de expediente (campos y límites alineados a RegistrarExpedienteRequest.java)
  const [nuevoExp, setNuevoExp] = useState({
    numeroExpediente: '',
    anio: 2026,
    codigoDistritoJudicial: 'AYAC', // Placeholder configurable DT-01
    tipoOrgano: 'JE', // @Size(max = 5)
    especialidad: 'CIVIL', // @Size(max = 10)
    numeroJuzgado: '01', // @Size(max = 5)
    materia: '',
    juez: '',
    secretario: '',
  })
  const [createExpLoading, setCreateExpLoading] = useState(false)
  const [createExpSuccess, setCreateExpSuccess] = useState<string | null>(null)
  const [createExpError, setCreateExpError] = useState<string | null>(null)

  // Estado para consulta de depósito
  const [searchDepId, setSearchDepId] = useState('')
  const [depositoResult, setDepositoResult] = useState<DepositoJudicial | null>(null)
  const [depLoading, setDepLoading] = useState(false)
  const [depError, setDepError] = useState<string | null>(null)

  const handleSearchExpediente = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!canConsultExpediente) return
    setSearchError(null)
    setExpedienteResult(null)

    const id = parseInt(searchExpId.trim(), 10)
    if (isNaN(id) || id <= 0) {
      setSearchError('Por favor ingrese un ID numérico válido de causa judicial.')
      return
    }

    setSearchLoading(true)
    try {
      const data = await judicialService.getExpediente(id)
      setExpedienteResult(data)
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 404) {
          setSearchError(`Expediente #${id} no encontrado en judicial-service.`)
        } else if (err.status === 403) {
          setSearchError('Acceso denegado (HTTP 403 Forbidden). No cuenta con permisos suficientes.')
        } else if (err.status === 401) {
          setSearchError('Sesión inválida o expirada (HTTP 401 Unauthorized).')
        } else {
          setSearchError(err.message || 'Error al consultar expediente.')
        }
      } else {
        setSearchError('Error de conexión con judicial-service.')
      }
    } finally {
      setSearchLoading(false)
    }
  }

  const handleCreateExpediente = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!canRegisterExpediente) return

    setCreateExpError(null)
    setCreateExpSuccess(null)

    if (!nuevoExp.numeroExpediente.trim()) {
      setCreateExpError('El número de expediente es obligatorio.')
      return
    }

    setCreateExpLoading(true)
    try {
      const created = await judicialService.crearExpediente({
        numeroExpediente: nuevoExp.numeroExpediente.trim(),
        anio: nuevoExp.anio,
        codigoDistritoJudicial: nuevoExp.codigoDistritoJudicial.trim(),
        tipoOrgano: nuevoExp.tipoOrgano.trim(),
        especialidad: nuevoExp.especialidad.trim(),
        numeroJuzgado: nuevoExp.numeroJuzgado.trim(),
        materia: nuevoExp.materia.trim() || undefined,
        juez: nuevoExp.juez.trim() || undefined,
        secretario: nuevoExp.secretario.trim() || undefined,
      })
      setCreateExpSuccess(
        `Expediente registrado exitosamente con ID #${created.idExpediente} (Número: ${created.numeroExpediente}).`
      )
      setNuevoExp({
        numeroExpediente: '',
        anio: 2026,
        codigoDistritoJudicial: 'AYAC',
        tipoOrgano: 'JE',
        especialidad: 'CIVIL',
        numeroJuzgado: '01',
        materia: '',
        juez: '',
        secretario: '',
      })
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 403) {
          setCreateExpError('Acceso denegado (HTTP 403 Forbidden). Su rol no está autorizado para registrar expedientes.')
        } else if (err.status === 401) {
          setCreateExpError('Sesión inválida o expirada (HTTP 401 Unauthorized).')
        } else {
          setCreateExpError(err.message || 'Error al registrar causa judicial.')
        }
      } else {
        setCreateExpError('Error de conexión al registrar causa judicial.')
      }
    } finally {
      setCreateExpLoading(false)
    }
  }

  const handleSearchDeposito = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!canConsultDeposito) return
    setDepError(null)
    setDepositoResult(null)

    const id = parseInt(searchDepId.trim(), 10)
    if (isNaN(id) || id <= 0) {
      setDepError('Por favor ingrese un ID numérico válido de depósito.')
      return
    }

    setDepLoading(true)
    try {
      const data = await judicialService.getDeposito(id)
      setDepositoResult(data)
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 404) {
          setDepError(`Depósito #${id} no encontrado en el sistema.`)
        } else if (err.status === 403) {
          setDepError('Acceso denegado (HTTP 403 Forbidden).')
        } else if (err.status === 401) {
          setDepError('Sesión inválida o expirada (HTTP 401 Unauthorized).')
        } else {
          setDepError(err.message || 'Error al consultar depósito.')
        }
      } else {
        setDepError('Error de conexión al consultar depósito.')
      }
    } finally {
      setDepLoading(false)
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
          Operador autenticado: <strong>{user?.username}</strong> ({user?.id})
        </p>
        {!canRegisterExpediente && (
          <div style={{ marginTop: '0.75rem' }}>
            <Badge variant="info">
              Perfil de Validación / Consulta únicamente (sin permiso DEPOSITO_REGISTRAR)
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

        {canValidateRevocations && (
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
              <h2 style={{ fontSize: '1.25rem', marginBottom: '1rem' }}>Consultar Causa en judicial-service</h2>
              <form onSubmit={handleSearchExpediente} style={{ marginBottom: '1.5rem' }}>
                <Input
                  label="Identificador Numérico de Causa (ID)"
                  id="search-exp-id"
                  value={searchExpId}
                  onChange={(e) => setSearchExpId(e.target.value)}
                  placeholder="Ingrese ID numérico de causa"
                  inputMode="numeric"
                  required
                />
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
                      {expedienteResult.estado}
                    </Badge>
                  </div>
                  <div style={{ fontSize: '0.85rem', display: 'flex', flexDirection: 'column', gap: '0.35rem' }}>
                    <div><strong>ID Causa:</strong> {expedienteResult.idExpediente}</div>
                    <div><strong>Año / Distrito:</strong> {expedienteResult.anio} • {expedienteResult.codigoDistritoJudicial}</div>
                    <div><strong>Materia:</strong> {expedienteResult.materia || 'No especificada'}</div>
                    <div><strong>Órgano:</strong> {expedienteResult.tipoOrgano} • {expedienteResult.especialidad} (Juzgado {expedienteResult.numeroJuzgado})</div>
                    {expedienteResult.versionAgregado != null && (
                      <div><strong>Versión Agregado:</strong> v{expedienteResult.versionAgregado}</div>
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
              <form onSubmit={handleSearchDeposito} style={{ marginBottom: '1.5rem' }}>
                <Input
                  label="Identificador de Depósito Judicial (ID)"
                  id="search-dep-id"
                  value={searchDepId}
                  onChange={(e) => setSearchDepId(e.target.value)}
                  placeholder="Ingrese ID numérico de depósito"
                  inputMode="numeric"
                  required
                />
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
                      {depositoResult.estadoDeposito}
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
            El registro atribuirá la autoría al UUID autenticado de su sesión y generará un evento outbox hacia <code>reports-service</code>.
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

          <form onSubmit={handleCreateExpediente}>
            <Input
              label="Número de Expediente Único (PJ)"
              id="new-exp-numero"
              value={nuevoExp.numeroExpediente}
              onChange={(e) => setNuevoExp({ ...nuevoExp, numeroExpediente: e.target.value })}
              placeholder="Ej. 00124-2026-0-0501-JR-CI-01"
              maxLength={40}
              required
            />

            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '1rem' }}>
              <Input
                label="Año Judicial"
                id="new-exp-anio"
                type="number"
                min={2000}
                max={2100}
                value={nuevoExp.anio}
                onChange={(e) => setNuevoExp({ ...nuevoExp, anio: parseInt(e.target.value, 10) || 2026 })}
                required
              />
              <Input
                label="Código Distrito Judicial (DT-01)"
                id="new-exp-distrito"
                value={nuevoExp.codigoDistritoJudicial}
                onChange={(e) => setNuevoExp({ ...nuevoExp, codigoDistritoJudicial: e.target.value })}
                maxLength={10}
                helperText="Placeholder académico configurable"
                required
              />
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: '1rem' }}>
              <Input
                label="Tipo Órgano (máx. 5)"
                id="new-exp-organo"
                value={nuevoExp.tipoOrgano}
                onChange={(e) => setNuevoExp({ ...nuevoExp, tipoOrgano: e.target.value })}
                maxLength={5}
                required
              />
              <Input
                label="Especialidad"
                id="new-exp-especialidad"
                value={nuevoExp.especialidad}
                onChange={(e) => setNuevoExp({ ...nuevoExp, especialidad: e.target.value })}
                maxLength={10}
                required
              />
              <Input
                label="N° Juzgado"
                id="new-exp-juzgado"
                value={nuevoExp.numeroJuzgado}
                onChange={(e) => setNuevoExp({ ...nuevoExp, numeroJuzgado: e.target.value })}
                maxLength={5}
                required
              />
            </div>

            <Input
              label="Materia Procesal"
              id="new-exp-materia"
              value={nuevoExp.materia}
              onChange={(e) => setNuevoExp({ ...nuevoExp, materia: e.target.value })}
              maxLength={150}
              placeholder="Ej. Alimentos / Obligación de dar suma de dinero"
            />

            <Button type="submit" variant="primary" loading={createExpLoading} style={{ marginTop: '0.5rem' }}>
              Registrar en Sistema Judicial
            </Button>
          </form>
        </div>
      )}

      {activeTab === 'asociaciones' && canConsultAsociaciones && (
        <div id="panel-asociaciones" role="tabpanel" aria-labelledby="tab-asociaciones">
          <AsociacionesPanel
            canConsult={canConsultAsociaciones}
            canRequestRevocation={canRequestRevocation}
            currentUserId={user?.id}
          />
        </div>
      )}

      {activeTab === 'bandeja' && canValidateRevocations && (
        <div id="panel-bandeja" role="tabpanel" aria-labelledby="tab-bandeja">
          <SolicitudesValidacionPanel
            canValidate={canValidateRevocations}
            canConsultAsociaciones={canConsultAsociaciones}
            canValidateRevocations={canValidateRevocations}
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
