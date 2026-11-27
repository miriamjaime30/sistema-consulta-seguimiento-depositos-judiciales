import React from 'react'
import { useParams } from 'react-router-dom'
import { PortalLayout } from '../../components/portal/PortalLayout'

export const MiExpedienteDetailPage: React.FC = () => {
  const { id } = useParams<{ id: string }>()
  return (
    <PortalLayout
      title="Detalle de Expediente"
      breadcrumbs={[
        { label: 'Inicio', to: '/portal' },
        { label: 'Mis Expedientes', to: '/portal/expedientes' },
        { label: `Expediente #${id ?? ''}`, to: `/portal/expedientes/${id ?? ''}` },
      ]}
    >
      <p>Detalle del expediente #{id}.</p>
    </PortalLayout>
  )
}
