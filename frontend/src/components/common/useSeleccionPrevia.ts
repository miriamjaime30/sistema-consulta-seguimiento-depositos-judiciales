import { useRef } from 'react'
import type React from 'react'
import type { SeleccionPrevia } from '../../utils/entradaFiltrada'

interface SeleccionRegistrada extends SeleccionPrevia {
  /** Valor del campo cuando se registró la selección: si ya no coincide, la selección no es fiable. */
  valor: string
}

type ManejadorEvento<E> = ((evento: E) => void) | undefined

/**
 * TASK-UX-04E-FIX-01 (H4): registra la selección REAL del campo inmediatamente antes de cada edición (keydown,
 * paste, cut, select), para que una edición rechazada restaure exactamente lo que el usuario tenía seleccionado en
 * lugar de deducirlo por prefijo y sufijo comunes. Tras aplicar un resultado, `fijar` registra la selección que el
 * propio campo dejó (el navegador no siempre emite `select` al llamar a `setSelectionRange`).
 */
export const useSeleccionPrevia = () => {
  const registrada = useRef<SeleccionRegistrada | null>(null)

  const registrar = (input: HTMLInputElement) => {
    const { selectionStart, selectionEnd } = input
    registrada.current =
      selectionStart === null || selectionEnd === null
        ? null
        : { valor: input.value, inicio: selectionStart, fin: selectionEnd }
  }

  /** Selección previa a la edición si corresponde al valor `anterior`; null si no se conoce. */
  const obtener = (anterior: string): SeleccionPrevia | null => {
    const s = registrada.current
    return s && s.valor === anterior ? { inicio: s.inicio, fin: s.fin } : null
  }

  const fijar = (valor: string, inicio: number, fin: number) => {
    registrada.current = { valor, inicio, fin }
  }

  /** Manejadores que registran la selección, encadenados con los que ya tuviera el campo. */
  const manejadores = (propios: {
    onKeyDown?: ManejadorEvento<React.KeyboardEvent<HTMLInputElement>>
    onPaste?: ManejadorEvento<React.ClipboardEvent<HTMLInputElement>>
    onCut?: ManejadorEvento<React.ClipboardEvent<HTMLInputElement>>
    onSelect?: ManejadorEvento<React.SyntheticEvent<HTMLInputElement>>
  }) => ({
    onKeyDown: (e: React.KeyboardEvent<HTMLInputElement>) => {
      registrar(e.currentTarget)
      propios.onKeyDown?.(e)
    },
    onPaste: (e: React.ClipboardEvent<HTMLInputElement>) => {
      registrar(e.currentTarget)
      propios.onPaste?.(e)
    },
    onCut: (e: React.ClipboardEvent<HTMLInputElement>) => {
      registrar(e.currentTarget)
      propios.onCut?.(e)
    },
    onSelect: (e: React.SyntheticEvent<HTMLInputElement>) => {
      registrar(e.currentTarget)
      propios.onSelect?.(e)
    },
  })

  return { registrar, obtener, fijar, manejadores }
}
