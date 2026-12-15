import React, { useId, useRef, useState } from 'react'
import { Input } from '../common/Input'
import {
  EJEMPLO_NUMERO_EXPEDIENTE,
  conSaltoSeparador,
  editarNumeroExpedienteConProcedencia,
  errorNumeroExpediente,
  procedenciaCoherente,
  procedenciaInicial,
  saltoSobreSeparador,
  separarSegmentoConProcedencia,
  type OpcionesProcedencia,
  type ProcedenciaExpediente,
  type ResultadoEdicionExpediente,
} from '../../utils/numeroExpediente'
import { aplicarResultadoEnCampo } from '../../utils/entradaFiltrada'
import { useSeleccionPrevia } from '../common/useSeleccionPrevia'

export interface NumeroExpedienteInputProps {
  id?: string
  label?: string
  name?: string
  value: string
  /** Recibe el valor interpretado (mayúsculas; segmentos separados por guiones). */
  onChange: (valorInterpretado: string) => void
  /**
   * Error externo (p. ej. del envío del formulario). Tiene prioridad sobre la validación local; solo el aviso
   * transitorio de una edición rechazada se muestra antes.
   */
  error?: string | null
  /** Fuerza la validación de completitud (tras intentar buscar o enviar). */
  exigirCompleto?: boolean
  required?: boolean
  disabled?: boolean
  readOnly?: boolean
  helperText?: string
}

/** TASK-UX-04E-FIX-06 (H-1): teclas que mueven el cursor sin editar. */
const TECLAS_DE_NAVEGACION = new Set(['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Home', 'End', 'PageUp', 'PageDown'])

const AYUDA_PREDETERMINADA =
  'Separe los segmentos con guion o Espacio (el guion se agrega solo cuando el límite es seguro). Ej. ' +
  EJEMPLO_NUMERO_EXPEDIENTE

/**
 * TASK-UX-04E-FIX-16: procedencia de los separadores (ver `utils/numeroExpediente.ts`) que el campo recuerda por CAMPO
 * LÓGICO y por valor. El campo conoce la procedencia de los valores que él mismo produjo; `value` es una cadena.
 *
 * - Clave del campo lógico: el `id` o, si no hay, el `name` que le da el padre. Son estables mientras el padre está
 *   montado aunque el campo se desmonte y se vuelva a montar: `AltaDepositoPanel` lo hace al cambiar entre «Número» e
 *   «ID» sin reiniciar el valor, y le pasa el mismo `id` (un `useId` del padre). Campos distintos tienen claves
 *   distintas: dos campos con el mismo texto nunca comparten procedencia. El texto nunca es la única clave.
 * - Por cada campo, un historial acotado valor → procedencia (la última que el campo registró para ese valor). Se
 *   consulta solo cuando `value` no es el valor que el campo acaba de producir: al volver a montarse, tras un cambio
 *   externo de `value` (si el campo ya produjo antes ese mismo valor) o con «deshacer» del navegador (P-1).
 * - Sin entrada coherente (valor que el campo no produjo, metadatos ausentes u obsoletos), el valor se trata como
 *   externo: `procedenciaInicial` (sus separadores cuentan como del usuario) y la validación pública de la cadena.
 * - Un campo sin `id` ni `name` guarda el historial solo mientras está montado. Todos los usos actuales pasan `id`
 *   o `name` (lo comprueba `TaskUx04eFix16.test.tsx`).
 */
type HistorialProcedencia = Map<string, ProcedenciaExpediente>
const MAXIMO_CAMPOS_REGISTRADOS = 32
const MAXIMO_VALORES_POR_CAMPO = 16
const REGISTRO_PROCEDENCIA = new Map<string, HistorialProcedencia>()

/** Historial de un campo lógico (el más reciente al final: se descartan primero los menos usados). */
const historialDelCampo = (clave: string): HistorialProcedencia => {
  const existente = REGISTRO_PROCEDENCIA.get(clave)
  const historial = existente ?? new Map<string, ProcedenciaExpediente>()
  REGISTRO_PROCEDENCIA.delete(clave)
  REGISTRO_PROCEDENCIA.set(clave, historial)
  if (REGISTRO_PROCEDENCIA.size > MAXIMO_CAMPOS_REGISTRADOS) {
    REGISTRO_PROCEDENCIA.delete(REGISTRO_PROCEDENCIA.keys().next().value as string)
  }
  return historial
}

const recordarProcedencia = (historial: HistorialProcedencia, valor: string, etiquetas: ProcedenciaExpediente) => {
  historial.delete(valor)
  historial.set(valor, etiquetas)
  if (historial.size > MAXIMO_VALORES_POR_CAMPO) historial.delete(historial.keys().next().value as string)
}

/**
 * Ediciones cuyo texto no escribe el usuario en ese momento (P-1, P-2): «deshacer»/«rehacer» del navegador devuelven un
 * valor anterior y el corrector sustituye palabras. Sus separadores no se toman como del usuario.
 */
const ENTRADAS_DEL_HISTORIAL = new Set(['historyUndo', 'historyRedo'])
const ENTRADAS_SIN_ESCRITURA = new Set([...ENTRADAS_DEL_HISTORIAL, 'insertReplacementText'])

/**
 * TASK-UX-03C (D6): campo del número de expediente con las reglas flexibles del backend.
 * - Conserva los separadores escritos; Espacio, punto o barra equivalen a un guion.
 * - Inserta el guion solo cuando el límite del segmento es inequívoco (ver utils/numeroExpediente.ts).
 * - «Separar segmento» inserta un separador en la posición del cursor (útil en teclados móviles).
 * - Conserva la posición del cursor al editar en medio del texto.
 * - No marca como error un número parcial mientras se escribe; sí al salir del campo o al enviar.
 *
 * TASK-UX-04E (reglas en `editarNumeroExpediente`):
 * - Rechaza (sin alterar el valor ni el cursor) los caracteres no válidos, el texto sobrante tras un número
 *   completo y las inserciones en un segmento lleno en medio del texto; muestra el motivo junto al campo.
 * - Borrar un guion obligatorio solo mueve el cursor sobre él: no borra otros caracteres.
 * - «Separar segmento» actúa en la posición del cursor; no añade un guion al final cuando falta una separación
 *   interna, sino que indica dónde colocar el cursor.
 * - Sin `maxLength` nativo: el navegador truncaría un texto pegado antes de interpretarlo.
 *
 * TASK-UX-04E-FIX-02 (H-05 y accesibilidad):
 * - El aviso de una edición rechazada se muestra en un nodo `role="alert"` propio que se crea de nuevo en cada
 *   rechazo: el mismo motivo repetido tras otra tecla vuelve a anunciarse. Antes se mostraba como `error` del
 *   `Input` compartido y, si el texto no cambiaba, no había cambio en el DOM ni anuncio.
 * - Mientras el aviso está visible prevalece sobre el error persistente (como antes): nunca hay dos mensajes a la vez.
 * - `aria-invalid` refleja la validez del VALOR (error externo o de validación), no el último intento rechazado.
 * - `aria-describedby` enlaza solo nodos presentes: el `Input` compartido enlazaba también la ayuda cuando no la
 *   mostraba (con error visible solo pinta el error).
 *
 * TASK-UX-04E-FIX-06 (H-1): si un separador tecleado (o «Separar segmento») lleva el cursor al inicio de un segmento
 * ya escrito, la tecla siguiente en esa posición se rechaza en lugar de ampliar el segmento (`saltoSeparador`). Al
 * mover el cursor con el ratón o las flechas, o al salir del campo, la protección se descarta.
 *
 * TASK-UX-04E-FIX-07: la garantía principal ya no depende de este estado: `editarNumeroExpediente` rechaza toda
 * edición que altere segmentos escritos ajenos a la zona editada. El salto solo resuelve el caso que el valor no
 * permite distinguir: escribir al principio de un segmento al que el cursor llegó por la máscara (separador
 * tecleado, Supr sobre un guion, pegado que termina en separador, «Separar segmento») o por el usuario. Además de
 * ratón, flechas y salida del campo, lo descarta cualquier cambio de selección (`onSelect`: asa táctil,
 * deslizamiento del cursor en teclados móviles).
 *
 * TASK-UX-04E-FIX-16 (A-1, M-1): el campo conserva la procedencia de cada separador del valor (del usuario o añadido
 * por la máscara) y la pasa en cada edición y en «Separar segmento» (`…ConProcedencia`). Una edición que deje un
 * guion automático sin forzar con lo que escribió el usuario se rechaza con aviso, sin `onChange`. La procedencia
 * sobrevive a un desmontaje (ver `REGISTRO_PROCEDENCIA`). Los padres siguen recibiendo y pasando una cadena.
 */
export const NumeroExpedienteInput: React.FC<NumeroExpedienteInputProps> = ({
  id,
  label = 'Número de Expediente',
  name,
  value,
  onChange,
  error,
  exigirCompleto = false,
  required = true,
  disabled,
  readOnly,
  helperText,
}) => {
  const generatedId = useId()
  const inputId = id ?? generatedId
  const [salioDelCampo, setSalioDelCampo] = useState(false)
  /**
   * Motivo de la última edición rechazada; se borra con la siguiente edición aceptada. `numero` cambia en cada
   * rechazo para recrear el nodo del aviso y que vuelva a anunciarse aunque el texto se repita.
   */
  const [avisoEstado, setAvisoEstado] = useState<{ texto: string; numero: number } | null>(null)
  const aviso = avisoEstado?.texto ?? null
  const setAviso = (texto: string | null) =>
    setAvisoEstado((previo) => (texto ? { texto, numero: (previo?.numero ?? 0) + 1 } : null))
  const avisoId = `${inputId}-aviso`
  const ultimaTecla = useRef<string | null>(null)
  /** TASK-UX-04E-FIX-01 (H4): selección real previa a cada edición, para restaurarla exacta si se rechaza. */
  const seleccion = useSeleccionPrevia()
  /**
   * TASK-UX-04E-FIX-06 (H-1): posición a la que un separador tecleado llevó el cursor, al inicio de un segmento ya
   * escrito, y valor en ese momento. Se devuelve a `editarNumeroExpediente` en la edición siguiente para que la
   * tecla no amplíe ese segmento. Se descarta si el usuario mueve el cursor (ratón, flechas, Inicio/Fin) o sale del
   * campo: entonces la edición de ese segmento es deliberada.
   */
  const salto = useRef<{ valor: string; posicion: number } | null>(null)
  const saltoVigente = (anterior: string): number | null => {
    const s = salto.current
    const previa = seleccion.obtener(anterior)
    return s && s.valor === anterior && (!previa || (previa.inicio === s.posicion && previa.fin === s.posicion))
      ? s.posicion
      : null
  }

  /**
   * TASK-UX-04E-FIX-16: procedencia del valor que produjo este campo (la más reciente) y historial del campo lógico.
   */
  const procedencia = useRef<{ valor: string; etiquetas: ProcedenciaExpediente } | null>(null)
  const historialLocal = useRef<HistorialProcedencia>(new Map())
  const claveCampo = id !== undefined ? `id:${id}` : name !== undefined ? `name:${name}` : null
  const historial = (): HistorialProcedencia => (claveCampo ? historialDelCampo(claveCampo) : historialLocal.current)
  const procedenciaRegistrada = (v: string): ProcedenciaExpediente | null => {
    const etiquetas = historial().get(v)
    return procedenciaCoherente(v, etiquetas) ? etiquetas : null
  }
  const procedenciaDe = (v: string): ProcedenciaExpediente =>
    procedencia.current?.valor === v
      ? procedencia.current.etiquetas
      : (procedenciaRegistrada(v) ?? procedenciaInicial(v))

  /**
   * Escribe el resultado en el campo (valor y selección) antes de notificar al formulario: como el DOM ya
   * coincide con el nuevo valor, React no lo reescribe y el cursor no salta al final.
   * TASK-UX-04E-FIX-16: si la edición se aplicó, registra la procedencia del valor resultante.
   */
  const aplicar = (input: HTMLInputElement | null, resultado: ResultadoEdicionExpediente, etiquetas: ProcedenciaExpediente) => {
    if (input) aplicarResultadoEnCampo(input, resultado)
    seleccion.fijar(resultado.valor, resultado.seleccionInicio, resultado.seleccionFin)
    salto.current =
      resultado.saltoSeparador === undefined ? null : { valor: resultado.valor, posicion: resultado.saltoSeparador }
    if (!resultado.rechazada) {
      procedencia.current = { valor: resultado.valor, etiquetas }
      recordarProcedencia(historial(), resultado.valor, etiquetas)
    }
    setAviso(resultado.rechazada ? (resultado.aviso ?? null) : null)
    if (resultado.valor !== value) onChange(resultado.valor)
  }

  const handleChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const input = e.target
    const tipoEntrada = (e.nativeEvent as InputEvent | undefined)?.inputType
    const suprimir = tipoEntrada ? tipoEntrada === 'deleteContentForward' : ultimaTecla.current === 'Delete'
    const cursor = input.selectionStart ?? input.value.length
    const opciones = { suprimir, seleccion: seleccion.obtener(value), saltoSeparador: saltoVigente(value) }
    // TASK-UX-04E-FIX-16 (P-1, P-2): lo que inserta «deshacer»/«rehacer» o el corrector no lo escribe el usuario: sus
    // separadores son 'A' salvo que el campo ya conozca la procedencia de ese valor (deshacer vuelve a uno anterior).
    const opcionesProcedencia: OpcionesProcedencia =
      tipoEntrada && ENTRADAS_SIN_ESCRITURA.has(tipoEntrada)
        ? {
            separadoresInsertados: 'A',
            procedenciaConocida: ENTRADAS_DEL_HISTORIAL.has(tipoEntrada) ? procedenciaRegistrada : undefined,
          }
        : {}
    const { resultado, procedencia: etiquetas } = editarNumeroExpedienteConProcedencia(
      value,
      input.value,
      cursor,
      opciones,
      procedenciaDe(value),
      opcionesProcedencia
    )
    // TASK-UX-04E-FIX-07 (H-A, H-D): marca el salto también tras un pegado o Supr que deja el cursor al inicio de un
    // segmento escrito que la edición no tocó.
    aplicar(input, conSaltoSeparador(value, input.value, cursor, opciones, resultado), etiquetas)
  }

  const separarSegmento = () => {
    const input = document.getElementById(inputId) as HTMLInputElement | null
    input?.focus()
    const inicio = input?.selectionStart ?? value.length
    const fin = input?.selectionEnd ?? inicio
    const { resultado, procedencia: etiquetas } = separarSegmentoConProcedencia(value, inicio, fin, procedenciaDe(value))
    // TASK-UX-04E-FIX-06 (H-1): como un separador tecleado, si pasa sobre el guion existente hasta un segmento ya
    // escrito, la tecla siguiente no debe ampliarlo.
    // TASK-UX-04E-FIX-07 (H-B): si no mueve el cursor (ya estaba tras el guion, p. ej. después de un salto), la
    // protección vigente se conserva; antes se anulaba y la tecla siguiente ampliaba el segmento.
    const vigente = saltoVigente(value)
    const sinCambios = inicio === fin && !resultado.rechazada && resultado.valor === value
    const salto = !sinCambios
      ? undefined
      : resultado.seleccionInicio === inicio + 1
        ? saltoSobreSeparador(value, inicio)
        : resultado.seleccionInicio === inicio && vigente === inicio
          ? vigente
          : undefined
    aplicar(input, salto === undefined ? resultado : { ...resultado, saltoSeparador: salto }, etiquetas)
  }

  const errorLocal = readOnly
    ? null
    : errorNumeroExpediente(value, {
        exigirCompleto: exigirCompleto || (salioDelCampo && value.trim() !== ''),
        obligatorio: required,
      })

  const editable = !readOnly && !disabled
  const errorPersistente = error || errorLocal || undefined
  // El aviso transitorio prevalece mientras se muestra; el campo es inválido según su valor, no según el aviso.
  const errorVisible = aviso ? undefined : errorPersistente
  const ayuda = helperText ?? AYUDA_PREDETERMINADA
  const describedBy = [aviso ? avisoId : null, errorVisible ? `${inputId}-error` : `${inputId}-helper`]
    .filter(Boolean)
    .join(' ')

  return (
    <div style={{ display: 'flex', gap: '0.4rem', alignItems: 'flex-start', flexWrap: 'wrap' }}>
      <div style={{ flex: '1 1 14rem', minWidth: 0 }}>
        <Input
          id={inputId}
          label={label}
          name={name}
          value={value}
          onChange={handleChange}
          onKeyDown={(e) => {
            ultimaTecla.current = e.key
            if (TECLAS_DE_NAVEGACION.has(e.key)) salto.current = null
            seleccion.registrar(e.currentTarget)
          }}
          onMouseDown={() => {
            salto.current = null
          }}
          onPaste={(e) => seleccion.registrar(e.currentTarget)}
          onCut={(e) => seleccion.registrar(e.currentTarget)}
          onSelect={(e) => {
            // TASK-UX-04E-FIX-07 (H-H): cualquier cambio de selección que no deje el cursor donde lo dejó el salto
            // (asa táctil, deslizamiento del cursor en un teclado móvil, ratón, teclado) descarta la protección. React
            // emite `onSelect` también por `selectionchange`; las posiciones que fija el propio campo coinciden.
            const s = salto.current
            const input = e.currentTarget
            if (s && (input.value !== s.valor || input.selectionStart !== s.posicion || input.selectionEnd !== s.posicion)) {
              salto.current = null
            }
            seleccion.registrar(input)
          }}
          onBlur={() => {
            salto.current = null
            setSalioDelCampo(true)
            setAviso(null)
          }}
          onFocus={() => setSalioDelCampo(false)}
          placeholder={`Ej. ${EJEMPLO_NUMERO_EXPEDIENTE}`}
          autoComplete="off"
          autoCapitalize="characters"
          autoCorrect="off"
          spellCheck={false}
          inputMode="text"
          enterKeyHint="next"
          required={required}
          disabled={disabled}
          readOnly={readOnly}
          aria-readonly={readOnly || undefined}
          error={errorVisible}
          aria-invalid={errorPersistente ? 'true' : 'false'}
          aria-describedby={describedBy}
          helperText={ayuda}
        />
        {/* Aviso de la última edición rechazada (sin región viva propia: lo anuncia el nodo `role="alert"`). */}
        <p id={avisoId} style={{ margin: aviso ? '-0.9rem 0 1.25rem' : 0, fontSize: '0.825rem', fontWeight: 500 }}>
          {avisoEstado ? (
            <span key={avisoEstado.numero} role="alert" style={{ color: 'var(--pj-danger)' }}>
              {avisoEstado.texto}
            </span>
          ) : null}
        </p>
      </div>
      {editable && (
        <button
          type="button"
          className="pj-btn pj-btn-outline pj-btn-sm"
          title="Inserta un separador en la posición del cursor"
          // Conserva el foco y la posición del cursor del campo al pulsar.
          onMouseDown={(e) => e.preventDefault()}
          onClick={separarSegmento}
          style={{ marginTop: '1.75rem', whiteSpace: 'nowrap', minHeight: '2.5rem' }}
        >
          Separar segmento
        </button>
      )}
    </div>
  )
}
