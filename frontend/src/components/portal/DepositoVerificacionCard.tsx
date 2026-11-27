import React from 'react'
import { ShieldCheck, ShieldAlert } from 'lucide-react'
import { MiDepositoResumenResponse } from '../../types/portalBeneficiario.types'
import { Badge } from '../common/Badge'
import { formatFechaPortal, isDepositoVerificado } from '../../utils/portalBeneficiarioFormat'

export interface DepositoVerificacionCardProps {
  deposito: MiDepositoResumenResponse
}

export const DepositoVerificacionCard: React.FC<DepositoVerificacionCardProps> = ({ deposito }) => {
  const verificado = isDepositoVerificado(deposito)

  return (
    <section
      aria-labelledby="deposito-verificacion-heading"
      className="pj-card"
      style={{
        borderInlineStart: `4px solid ${verificado ? 'var(--pj-success)' : 'var(--pj-warning)'}`,
        backgroundColor: 'var(--pj-sand-light)',
      }}
    >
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
        <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
          {verificado ? (
            <ShieldCheck size={20} style={{ color: 'var(--pj-success)' }} aria-hidden="true" />
          ) : (
            <ShieldAlert size={20} style={{ color: 'var(--pj-warning)' }} aria-hidden="true" />
          )}
          <h2 id="deposito-verificacion-heading" style={{ fontSize: '1.1rem', margin: 0 }}>
            Estado de Verificación Documental
          </h2>
        </div>

        <Badge variant={verificado ? 'success' : 'warning'}>
          {verificado ? 'Verificado' : 'Sin verificación registrada'}
        </Badge>
      </div>

      {verificado ? (
        <p style={{ margin: '0 0 0.85rem', fontSize: '0.9rem', lineHeight: 1.5, color: 'var(--pj-slate)' }}>
          La versión vigente de este depósito registra última verificación el{' '}
          <strong>{formatFechaPortal(deposito.fechaUltimaVerificacion, true)}</strong>.
        </p>
      ) : (
        <p style={{ margin: '0 0 0.85rem', fontSize: '0.9rem', lineHeight: 1.5, color: 'var(--pj-slate)' }}>
          <strong>No existe una verificación registrada</strong> para este depósito (<code>fechaUltimaVerificacion</code>{' '}
          ausente). Las fechas de registro, publicación de versión o aprobación administrativa se muestran únicamente con
          fines informativos y no acreditan verificación presencial o validación externa.
        </p>
      )}

      <dl className="pj-portal-detail-grid" style={{ margin: 0 }}>
        <div className="pj-portal-kv">
          <dt className="pj-portal-kv-label">Última Verificación</dt>
          <dd className="pj-portal-kv-value" style={{ margin: 0 }}>
            {verificado ? formatFechaPortal(deposito.fechaUltimaVerificacion, true) : 'No verificada'}
          </dd>
        </div>
        <div className="pj-portal-kv">
          <dt className="pj-portal-kv-label">Versión Vigente</dt>
          <dd className="pj-portal-kv-value" style={{ margin: 0 }}>
            {deposito.idVersionVigente ? `#${deposito.idVersionVigente}` : 'No registrada'}
          </dd>
        </div>
        <div className="pj-portal-kv">
          <dt className="pj-portal-kv-label">Publicación de Versión</dt>
          <dd className="pj-portal-kv-value" style={{ margin: 0 }}>
            {formatFechaPortal(deposito.fechaPublicacionVersion, true)}
          </dd>
        </div>
        <div className="pj-portal-kv">
          <dt className="pj-portal-kv-label">Última Aprobación</dt>
          <dd className="pj-portal-kv-value" style={{ margin: 0 }}>
            {formatFechaPortal(deposito.fechaUltimaAprobacion, true)}
          </dd>
        </div>
      </dl>
    </section>
  )
}
