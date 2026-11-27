import React from 'react'
import { useParams } from 'react-router-dom'
import { PortalLayout } from '../../components/portal/PortalLayout'

export interface MiDepositoDetailPageProps {
  initialSection?: 'detalle' | 'historial'
}

export const MiDepositoDetailPage: React.FC<MiDepositoDetailPageProps> = ({ initialSection = 'detalle' }) => {
  const { id } = useParams<{ id: string }>()
  return (
    <PortalLayout
      title={initialSection === 'historial' ? 'Historial del Depósito' : 'Detalle de Depósito'}
      breadcrumbs={[
        { label: 'Inicio', to: '/portal' },
        { label: 'Mis Depósitos', to: '/portal/depositos' },
        { label: `Depósito #${id ?? ''}`, to: `/portal/depositos/${id ?? ''}` },
      ]}
    >
      <p>Detalle del depósito #{id}.</p>
    </PortalLayout>
  )
}
