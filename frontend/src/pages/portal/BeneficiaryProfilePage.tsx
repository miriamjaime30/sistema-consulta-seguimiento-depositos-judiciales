import React from 'react'
import { PortalLayout } from '../../components/portal/PortalLayout'

export const BeneficiaryProfilePage: React.FC = () => {
  return (
    <PortalLayout
      title="Mi Perfil y Seguridad"
      subtitle="Información de su sesión actual y cambio de contraseña."
      breadcrumbs={[
        { label: 'Inicio', to: '/portal' },
        { label: 'Mi Perfil y Seguridad', to: '/portal/perfil' },
      ]}
    >
      <p>Perfil del beneficiario en preparación.</p>
    </PortalLayout>
  )
}
