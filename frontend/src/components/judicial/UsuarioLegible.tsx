import React, { useEffect, useState } from 'react'
import {
  USUARIO_NO_IDENTIFICADO,
  recordarReferencia,
  referenciaEnCache,
  resolverReferenciaUsuario,
  textoReferenciaUsuario,
  type ReferenciaUsuarioApi,
} from '../../services/referenciasUsuario.service'

export interface UsuarioLegibleProps {
  /** Identificador interno del usuario. Se usa para resolver su nombre; nunca se muestra. */
  id?: string | null
  /** Usuario autenticado, para señalar «(usted)». */
  currentUserId?: string | null
  /** «sufijo»: «Nombre (usuario) (usted)»; «solo-usted»: muestra únicamente «Usted» para el usuario actual. */
  modoUsted?: 'sufijo' | 'solo-usted'
  testId?: string
}

/**
 * TASK-UX-03 (H): muestra al actor de un evento con su nombre y usuario institucional, resueltos por
 * identity-service. No muestra el UUID ni en pantalla ni en atributos (`title`) ni en texto oculto.
 */
export const UsuarioLegible: React.FC<UsuarioLegibleProps> = ({
  id,
  currentUserId,
  modoUsted = 'sufijo',
  testId = 'referencia-usuario',
}) => {
  const limpio = typeof id === 'string' ? id.trim() : ''
  const esUsted = Boolean(currentUserId && limpio && limpio === currentUserId)
  // El resultado se guarda junto con el id consultado: si el id cambia, la referencia anterior deja de valer
  // sin necesidad de reiniciar el estado dentro del efecto.
  const [resuelto, setResuelto] = useState<{ id: string; ref: ReferenciaUsuarioApi | null } | null>(null)
  const enCache = limpio ? referenciaEnCache(limpio) : undefined
  const ref: ReferenciaUsuarioApi | null | undefined =
    enCache !== undefined ? enCache : resuelto?.id === limpio ? resuelto.ref : undefined

  useEffect(() => {
    if (!limpio || (esUsted && modoUsted === 'solo-usted')) return
    if (referenciaEnCache(limpio) !== undefined) return
    let vigente = true
    void resolverReferenciaUsuario(limpio).then((r) => {
      recordarReferencia(limpio, r)
      if (vigente) setResuelto({ id: limpio, ref: r })
    })
    return () => {
      vigente = false
    }
  }, [limpio, esUsted, modoUsted])

  if (!limpio) return <>—</>
  if (esUsted && modoUsted === 'solo-usted') return <span data-testid={testId}>Usted</span>

  const texto =
    ref === undefined ? 'Consultando usuario…' : ref === null ? USUARIO_NO_IDENTIFICADO : textoReferenciaUsuario(ref)
  return (
    <span data-testid={testId} aria-busy={ref === undefined || undefined}>
      {texto}
      {esUsted && ' (usted)'}
    </span>
  )
}
