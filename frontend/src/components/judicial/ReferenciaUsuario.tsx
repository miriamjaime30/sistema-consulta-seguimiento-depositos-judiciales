import React from 'react'
import { UsuarioLegible } from './UsuarioLegible'

export interface ReferenciaUsuarioProps {
  /** Identificador interno del usuario. Solo se usa para resolver su nombre; nunca se muestra. */
  id?: string | null
  /** Usuario autenticado: si coincide, se añade «(usted)». */
  currentUserId?: string | null
}

/**
 * Referencia a un usuario en la trazabilidad de solicitudes y asociaciones.
 *
 * TASK-UX-03 (H): muestra «Nombre Apellidos (usuario)» resuelto por identity-service, sin el UUID (ni abreviado,
 * ni en `title`, ni en texto oculto).
 */
export const ReferenciaUsuario: React.FC<ReferenciaUsuarioProps> = ({ id, currentUserId }) => (
  <UsuarioLegible id={id} currentUserId={currentUserId} />
)
