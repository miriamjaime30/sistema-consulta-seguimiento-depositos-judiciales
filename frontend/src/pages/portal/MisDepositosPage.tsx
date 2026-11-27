import React from 'react'
import { PortalLayout } from '../../components/portal/PortalLayout'

export const MisDepositosPage: React.FC = () => {
  return (
    <PortalLayout
      title="Mis Depósitos"
      subtitle="Consulta paginada de depósitos judiciales vinculados a sus expedientes vigentes."
      breadcrumbs={[
        { label: 'Inicio', to: '/portal' },
        { label: 'Mis Depósitos', to: '/portal/depositos' },
      ]}
    >
      <p>Listado de depósitos en preparación.</p>
    </PortalLayout>
  )
}
