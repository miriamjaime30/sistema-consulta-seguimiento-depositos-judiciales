import React, { useState } from 'react'
import { Shield, FilePlus, DollarSign, Search, CheckCircle2 } from 'lucide-react'
import { useAuth } from '../context/AuthContext'
import { Input } from '../components/common/Input'
import { Button } from '../components/common/Button'
import { Alert } from '../components/common/Alert'
import { judicialService } from '../services/judicial.service'
import { ExpedienteJudicial } from '../types/expediente.types'
import { DepositoJudicial } from '../types/deposito.types'
import { ApiError } from '../types/api.types'
import { Badge, mapEstadoToBadgeVariant } from '../components/common/Badge'

export const JudicialAreaPage: React.FC = () => {
  const { user } = useAuth()
  const [activeTab, setActiveTab] = useState<'consultar' | 'nuevo-expediente' | 'nuevo-deposito'>('consultar')

  // Estado para consulta de expediente
  const [searchExpId, setSearchExpId] = useState('')
  const [expedienteResult, setExpedienteResult] = useState<ExpedienteJudicial | null>(null)
  const [searchLoading, setSearchLoading] = useState(false)
  const [searchError, setSearchError] = useState<string | null>(null)

  // Estado para creación de expediente
  const [nuevoExp, setNuevoExp] = useState({
    numeroExpediente: '',
    anio: 2026,
    codigoDistritoJudicial: '0501',
    tipoOrgano: 'JUZGADO ESPECIALIZADO',
    especialidad: 'CIVIL',
    numeroJuzgado: '01',
    materia: 'INDEMNIZACION POR DAÑOS',
    estado: 'EN_TRAMITE',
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
      if (err instanceof ApiError && err.status === 404) {
        setSearchError(`Expediente #${id} no encontrado en judicial-service.`)
      } else {
        setSearchError(err instanceof Error ? err.message : 'Error al consultar expediente.')
      }
    } finally {
      setSearchLoading(false)
    }
  }

  const handleCreateExpediente = async (e: React.FormEvent) => {
    e.preventDefault()
    setCreateExpError(null)
    setCreateExpSuccess(null)

    if (!nuevoExp.numeroExpediente.trim()) {
      setCreateExpError('El número de expediente es obligatorio.')
      return
    }

    setCreateExpLoading(true)
    try {
      const created = await judicialService.crearExpediente(nuevoExp)
      setCreateExpSuccess(`Expediente registrado exitosamente con ID #${created.id} (Número: ${created.numeroExpediente}).`)
      setNuevoExp({
        numeroExpediente: '',
        anio: 2026,
        codigoDistritoJudicial: '0501',
        tipoOrgano: 'JUZGADO ESPECIALIZADO',
        especialidad: 'CIVIL',
        numeroJuzgado: '01',
        materia: 'INDEMNIZACION POR DAÑOS',
        estado: 'EN_TRAMITE',
      })
    } catch (err) {
      setCreateExpError(err instanceof Error ? err.message : 'Error al registrar causa judicial.')
    } finally {
      setCreateExpLoading(false)
    }
  }

  const handleSearchDeposito = async (e: React.FormEvent) => {
    e.preventDefault()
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
      if (err instanceof ApiError && err.status === 404) {
        setDepError(`Depósito #${id} no encontrado en el sistema.`)
      } else {
        setDepError(err instanceof Error ? err.message : 'Error al consultar depósito.')
      }
    } finally {
      setDepLoading(false)
    }
  }

  return (
    <div>
      <div style={{ marginBottom: '2rem' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '0.4rem', color: 'var(--pj-crimson)' }}>
          <Shield size={20} />
          <span style={{ fontSize: '0.85rem', fontWeight: 600, textTransform: 'uppercase', letterSpacing: '0.04em' }}>
            Despacho Judicial • Personal Autorizado
          </span>
        </div>
        <h1 style={{ fontSize: '2rem' }}>Gestión Jurisdiccional y Depósitos</h1>
        <p style={{ fontSize: '0.925rem', color: 'var(--pj-slate-light)', marginTop: '0.25rem' }}>
          Operador autenticado: <strong>{user?.username}</strong> ({user?.id})
        </p>
      </div>

      {/* Pestañas de navegación de operaciones */}
      <div
        style={{
          display: 'flex',
          gap: '0.5rem',
          borderBottom: '1px solid var(--pj-border)',
          marginBottom: '2rem',
        }}
      >
        <button
          type="button"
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
          <Search size={15} />
          <span>Consultar Expediente / Depósito</span>
        </button>

        <button
          type="button"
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
          <FilePlus size={15} />
          <span>Registrar Nuevo Expediente</span>
        </button>
      </div>

      {/* Pestaña: Consultar */}
      {activeTab === 'consultar' && (
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(360px, 1fr))', gap: '2rem' }}>
          {/* Consulta de Expediente */}
          <div className="pj-card">
            <h2 style={{ fontSize: '1.25rem', marginBottom: '1rem' }}>Consultar Causa en judicial-service</h2>
            <form onSubmit={handleSearchExpediente} style={{ marginBottom: '1.5rem' }}>
              <Input
                label="Identificador Numérico de Causa (ID)"
                id="search-exp-id"
                value={searchExpId}
                onChange={(e) => setSearchExpId(e.target.value)}
                placeholder="Ejemplo: 1 ó 120501"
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
                  <div><strong>ID Causa:</strong> {expedienteResult.id}</div>
                  <div><strong>Materia:</strong> {expedienteResult.materia}</div>
                  <div><strong>Órgano:</strong> {expedienteResult.tipoOrgano} (Juzgado {expedienteResult.numeroJuzgado})</div>
                  <div><strong>Versión Agregado:</strong> v{expedienteResult.versionAgregado}</div>
                </div>
              </div>
            )}
          </div>

          {/* Consulta de Depósito */}
          <div className="pj-card">
            <h2 style={{ fontSize: '1.25rem', marginBottom: '1rem' }}>Consultar Depósito Judicial</h2>
            <form onSubmit={handleSearchDeposito} style={{ marginBottom: '1.5rem' }}>
              <Input
                label="Identificador de Depósito Judicial (ID)"
                id="search-dep-id"
                value={searchDepId}
                onChange={(e) => setSearchDepId(e.target.value)}
                placeholder="Ejemplo: 101"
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
                  <h3 style={{ fontSize: '1.05rem' }}>Certificado: {depositoResult.codigoDeposito}</h3>
                  <Badge variant="success">{depositoResult.estado}</Badge>
                </div>
                <div style={{ fontSize: '0.85rem', display: 'flex', flexDirection: 'column', gap: '0.35rem' }}>
                  <div><strong>Monto Consignado:</strong> {depositoResult.moneda} {depositoResult.monto}</div>
                  <div><strong>Beneficiario:</strong> {depositoResult.beneficiarioNombres} ({depositoResult.beneficiarioTipoDoc} {depositoResult.beneficiarioNumDoc})</div>
                  <div><strong>Expediente Vinculado:</strong> #{depositoResult.expedienteId}</div>
                </div>
              </div>
            )}
          </div>
        </div>
      )}

      {/* Pestaña: Registrar Nuevo Expediente */}
      {activeTab === 'nuevo-expediente' && (
        <div className="pj-card" style={{ maxWidth: '640px' }}>
          <h2 style={{ fontSize: '1.25rem', marginBottom: '0.5rem' }}>Apertura de Expediente Judicial</h2>
          <p style={{ fontSize: '0.85rem', color: 'var(--pj-slate-muted)', marginBottom: '1.5rem' }}>
            La creación del expediente generará una transacción de negocio en <code>judicial-service</code> con atribución jurídica directa a su UUID autenticado y emitirá un evento outbox.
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
              placeholder="00124-2026-0-0501-JR-CI-01"
              required
            />

            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '1rem' }}>
              <Input
                label="Año Judicial"
                id="new-exp-anio"
                type="number"
                value={nuevoExp.anio}
                onChange={(e) => setNuevoExp({ ...nuevoExp, anio: parseInt(e.target.value, 10) })}
                required
              />
              <Input
                label="Distrito Judicial"
                id="new-exp-distrito"
                value={nuevoExp.codigoDistritoJudicial}
                onChange={(e) => setNuevoExp({ ...nuevoExp, codigoDistritoJudicial: e.target.value })}
                required
              />
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '1rem' }}>
              <Input
                label="Especialidad"
                id="new-exp-especialidad"
                value={nuevoExp.especialidad}
                onChange={(e) => setNuevoExp({ ...nuevoExp, especialidad: e.target.value })}
                required
              />
              <Input
                label="Número de Juzgado"
                id="new-exp-juzgado"
                value={nuevoExp.numeroJuzgado}
                onChange={(e) => setNuevoExp({ ...nuevoExp, numeroJuzgado: e.target.value })}
                required
              />
            </div>

            <Input
              label="Materia Procesal"
              id="new-exp-materia"
              value={nuevoExp.materia}
              onChange={(e) => setNuevoExp({ ...nuevoExp, materia: e.target.value })}
              required
            />

            <Button type="submit" variant="primary" loading={createExpLoading} style={{ marginTop: '0.5rem' }}>
              Registrar en Sistema Judicial
            </Button>
          </form>
        </div>
      )}
    </div>
  )
}
