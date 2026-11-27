import React from 'react'
import { PortalLayout } from '../../components/portal/PortalLayout'

export const MisExpedientesPage: React.FC = () => {
  return (
    <PortalLayout
      title="Mis Expedientes"
      subtitle="Listado paginado de expedientes con asociación vigente."
      breadcrumbs={[
        { label: 'Inicio', to: '/portal' },
        { label: 'Mis Expedientes', to: '/portal/expedientes' },
      ]}
    >
      <p>Listado de expedientes en preparación.</p>
    </PortalLayout>
  )
}
