import React from 'react'
import { PortalLayout } from '../../components/portal/PortalLayout'

export const BeneficiaryHomePage: React.FC = () => {
  return (
    <PortalLayout
      title="Portal del Beneficiario"
      subtitle="Consulta personal de expedientes asociados y depósitos judiciales."
      breadcrumbs={[{ label: 'Inicio', to: '/portal' }]}
    >
      <p>Cargando resumen del portal...</p>
    </PortalLayout>
  )
}
