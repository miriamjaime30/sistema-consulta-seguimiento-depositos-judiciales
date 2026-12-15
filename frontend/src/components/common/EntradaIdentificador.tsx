import React, { useId, useState } from 'react'
import { Input, type InputProps } from './Input'
import {
  aplicarResultadoEnCampo,
  editarDni,
  editarIdInterno,
  errorFormatoIdInterno,
  type ReglaEdicion,
} from '../../utils/entradaFiltrada'
import { useSeleccionPrevia } from './useSeleccionPrevia'

export type TipoIdentificador = 'dni' | 'id-interno'

export interface EntradaIdentificadorProps
  extends Omit<InputProps, 'onChange' | 'value' | 'maxLength' | 'type' | 'inputMode'> {
  tipo: TipoIdentificador
  value: string
  /** Recibe el valor ya filtrado. No se invoca si la edición se rechazó (el valor no cambia). */
  onValorChange: (valor: string) => void
}

const REGLAS: Record<TipoIdentificador, ReglaEdicion> = {
  dni: editarDni,
  'id-interno': editarIdInterno,
}

/**
 * TASK-UX-04E: campo de DNI o de ID interno con filtrado al escribir y al pegar (ver utils/entradaFiltrada.ts).
 * No usa `maxLength` nativo: el navegador truncaría el texto pegado antes de normalizarlo y se perderían dígitos.
 * El límite del DNI se aplica después de quitar los separadores.
 *
 * TASK-UX-04E-FIX-01:
 * - H1: en un ID interno lo escrito nunca se altera; si contiene algo distinto de dígitos el campo se marca como
 *   inválido (aria-invalid + mensaje) hasta que se corrija, y la validación al enviar impide la consulta.
 * - H2: una inserción de DNI que dejaría más de 8 dígitos se rechaza entera con aviso.
 * - H4: las ediciones se interpretan con la selección real previa (ver `useSeleccionPrevia`).
 * - H5: cada rechazo o inserción inválida se muestra junto al campo en una región `aria-live`; el nodo del mensaje
 *   se recrea en cada aviso, de modo que un mismo mensaje repetido vuelve a anunciarse. Una edición válida retira
 *   el aviso (no se anuncian errores inexistentes).
 *
 * TASK-UX-04E-FIX-02:
 * - H-02: un único contenedor raíz agrupa el campo y su aviso. Antes se devolvían dos nodos hermanos y, dentro de
 *   un CSS grid (AsociacionesPanel), el aviso ocupaba una celda propia y desplazaba el botón de consulta.
 * - H-04: mientras un ID tiene error de formato, ese mensaje es el ÚNICO del campo: el error que el formulario
 *   calcula para el mismo valor («debe ser un entero positivo») no se muestra a la vez ni se anuncia dos veces.
 *   Cuando el formato es correcto, el error del formulario (p. ej. «sin verificar») se muestra como siempre.
 * - Accesibilidad: el aviso es un `role="alert"` que se crea de nuevo en cada aviso (un mismo mensaje repetido
 *   vuelve a anunciarse) dentro de un contenedor sin región viva propia, para no anunciarlo dos veces ni mezclar
 *   `role="status"` con `aria-live="assertive"`. `aria-invalid` refleja la validez del VALOR (formato de un ID o
 *   error del formulario), no un intento rechazado: un DNI válido sigue válido aunque se rechace un noveno dígito.
 *   `aria-describedby` solo enlaza nodos presentes en el DOM.
 */
export const EntradaIdentificador: React.FC<EntradaIdentificadorProps> = ({
  tipo,
  value,
  onValorChange,
  id,
  onBlur,
  onKeyDown,
  onPaste,
  onCut,
  onSelect,
  ...props
}) => {
  const generatedId = useId()
  const inputId = id ?? generatedId
  const avisoId = `${inputId}-aviso`
  /** Aviso de la última edición rechazada o inválida; `numero` cambia en cada aviso para volver a anunciarlo. */
  const [avisoEstado, setAviso] = useState<{ texto: string; numero: number; tipo: TipoIdentificador } | null>(null)
  // Un aviso emitido con otro tipo de campo (p. ej. antes de cambiar de DNI a ID) no se muestra.
  const aviso = avisoEstado?.tipo === tipo ? avisoEstado : null
  const seleccion = useSeleccionPrevia()

  // ID interno: mientras el valor contenga algo distinto de dígitos, el error de formato se mantiene visible.
  const errorFormato = tipo === 'id-interno' ? errorFormatoIdInterno(value) : null
  // En un ID el mensaje solo existe mientras el valor es inválido (si el formulario lo vacía, no queda un aviso
  // obsoleto); en un DNI es el aviso transitorio del último rechazo.
  const mensaje = tipo === 'id-interno' ? (errorFormato ? (aviso?.texto ?? errorFormato) : null) : (aviso?.texto ?? null)
  // H-04: el error de formato sustituye al del formulario mientras el valor no son solo dígitos.
  const errorExterno = errorFormato ? undefined : props.error
  // `Input` muestra el error o, si no hay error, la ayuda: solo se enlaza el que está en el DOM.
  const describedBy =
    [mensaje ? avisoId : null, errorExterno ? `${inputId}-error` : props.helperText ? `${inputId}-helper` : null]
      .filter(Boolean)
      .join(' ') || undefined

  return (
    <div>
      <Input
        autoComplete="off"
        {...props}
        {...seleccion.manejadores({ onKeyDown, onPaste, onCut, onSelect })}
        id={inputId}
        type="text"
        inputMode="numeric"
        value={value}
        error={errorExterno}
        aria-invalid={errorFormato || errorExterno ? 'true' : 'false'}
        aria-describedby={describedBy}
        onBlur={(e) => {
          // El aviso transitorio de un rechazo se retira; el de formato de un ID inválido se mantiene sin recrearse
          // (recrear el nodo volvería a anunciar el mismo mensaje).
          if (!errorFormato) setAviso(null)
          onBlur?.(e)
        }}
        onChange={(e) => {
          const input = e.target
          const resultado = REGLAS[tipo](
            value,
            input.value,
            input.selectionStart ?? input.value.length,
            seleccion.obtener(value)
          )
          aplicarResultadoEnCampo(input, resultado)
          seleccion.fijar(resultado.valor, resultado.seleccionInicio, resultado.seleccionFin)
          setAviso((previo) => {
            if (resultado.aviso) return { texto: resultado.aviso, numero: (previo?.numero ?? 0) + 1, tipo }
            // Una edición válida que deja el ID aún inválido (p. ej. un dígito tras «1.») no repite el anuncio.
            if (tipo === 'id-interno' && errorFormatoIdInterno(resultado.valor)) return previo
            return null
          })
          if (resultado.valor !== value) onValorChange(resultado.valor)
        }}
      />
      {/* El aviso se inserta como un nodo `role="alert"` nuevo en cada aviso: así se anuncia también al repetirse. */}
      <p
        id={avisoId}
        style={{
          margin: mensaje ? '-0.9rem 0 1.25rem' : 0,
          fontSize: '0.825rem',
          color: 'var(--pj-danger)',
          fontWeight: 500,
        }}
      >
        {mensaje ? (
          <span key={aviso?.numero ?? 'formato'} role="alert">
            {mensaje}
          </span>
        ) : null}
      </p>
    </div>
  )
}
