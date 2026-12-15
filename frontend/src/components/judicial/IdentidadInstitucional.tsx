import React from 'react'
import { USUARIO_NO_IDENTIFICADO } from '../../services/referenciasUsuario.service'
import { UsuarioLegible } from './UsuarioLegible'

/** Texto cuando la identidad no puede resolverse (sin permisos, usuario inexistente o error de red). */
export const IDENTIDAD_NO_DISPONIBLE = USUARIO_NO_IDENTIFICADO

export interface IdentidadInstitucionalProps {
  /** Identificador interno del usuario. Solo se usa para resolver su nombre; nunca se muestra. */
  id?: string | null
  currentUserId?: string | null
}

/**
 * Referencia a un usuario en la bandeja de validación sin exponer su UUID.
 *
 * TASK-UX-03 (H): se muestra el nombre y el usuario institucional resueltos por identity-service; para el
 * usuario autenticado se muestra «Usted», que es lo necesario para la regla de cuatro ojos.
 */
export const IdentidadInstitucional: React.FC<IdentidadInstitucionalProps> = ({ id, currentUserId }) => (
  <UsuarioLegible id={id} currentUserId={currentUserId} modoUsted="solo-usted" testId="identidad-institucional" />
)
