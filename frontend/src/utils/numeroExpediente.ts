/**
 * TASK-UX-03C (D6): entrada y validación del número de expediente judicial con las MISMAS reglas que
 * `ExpedienteValidator.EXPEDIENTE_PATTERN` (judicial-service), que admite un formato flexible:
 *
 * | Segmento      | Longitud | Tipo                 | Ejemplo |
 * |---------------|----------|----------------------|---------|
 * | secuencial    | 4–6      | dígitos              | 00999   |
 * | año           | 4        | dígitos              | 2026    |
 * | incidente     | 1–2      | dígitos              | 0       |
 * | distrito      | 2–6      | letras o dígitos     | 0501    |
 * | órgano        | 1–5      | letras               | JR      |
 * | especialidad  | 1–5      | letras               | CI      |
 * | juzgado       | 1–3      | dígitos              | 01      |
 *
 * Principios (TASK-UX-03B):
 * - Los separadores que escribe el usuario se conservan: nunca se quitan los guiones para redistribuir los
 *   caracteres. Espacio, punto, barra, guion bajo y coma cuentan como separador y se muestran como «-».
 * - Un separador se inserta automáticamente solo cuando el límite del segmento es inequívoco:
 *   a) el carácter siguiente no puede pertenecer al segmento en curso pero sí al siguiente (p. ej. una letra
 *      tras el incidente, o un dígito tras la especialidad), con el segmento en curso ya completo; o
 *   b) el segmento en curso tiene longitud fija y ya está lleno (el año).
 *   En los demás casos (p. ej. secuencial → año, ambos numéricos de longitud variable) no se inventa el límite:
 *   el usuario separa con guion, Espacio o la acción «Separar segmento».
 * - Un número sin separadores pegado de una vez se acepta solo si admite exactamente una segmentación válida.
 * - Los errores se atribuyen al segmento verdadero en el que se produjeron.
 *
 * TASK-UX-04E (edición en el campo, ver `editarNumeroExpediente`):
 * - Una inserción (tecla, pegado o reemplazo de selección) que deja el número inválido por un carácter no
 *   admitido, un segmento incompleto o texto sobrante se RECHAZA: el campo conserva su valor y su cursor, y se
 *   explica el motivo. Solo se conserva un número inválido cuando falta separar segmentos (escritura o pegado
 *   al final, p. ej. una cadena concatenada ambigua), porque el usuario puede resolverlo con «Separar segmento».
 * - En medio del texto no se insertan guiones automáticos: desplazarían los segmentos posteriores.
 * - Dos separadores fuertes seguidos (p. ej. «--») entre segmentos indican un segmento vacío (al borrar uno
 *   intermedio para reescribirlo): es un error, nunca se fusionan los segmentos vecinos en silencio.
 */

import { detectarEdicionConSeleccion, type SeleccionPrevia } from './entradaFiltrada'

export type TipoSegmento = 'digito' | 'letra' | 'alfanumerico'

export interface SegmentoExpediente {
  readonly nombre: 'secuencial' | 'anio' | 'incidente' | 'distrito' | 'organo' | 'especialidad' | 'juzgado'
  readonly min: number
  readonly max: number
  readonly tipo: TipoSegmento
  /** Descripción con artículo, para los mensajes («el año (4 dígitos)»). */
  readonly descripcion: string
}

export const SEGMENTOS_EXPEDIENTE: readonly SegmentoExpediente[] = [
  { nombre: 'secuencial', min: 4, max: 6, tipo: 'digito', descripcion: 'el número secuencial (4 a 6 dígitos)' },
  { nombre: 'anio', min: 4, max: 4, tipo: 'digito', descripcion: 'el año (4 dígitos)' },
  { nombre: 'incidente', min: 1, max: 2, tipo: 'digito', descripcion: 'el incidente (1 o 2 dígitos)' },
  {
    nombre: 'distrito',
    min: 2,
    max: 6,
    tipo: 'alfanumerico',
    descripcion: 'el código de distrito judicial (2 a 6 letras o dígitos)',
  },
  { nombre: 'organo', min: 1, max: 5, tipo: 'letra', descripcion: 'el tipo de órgano (1 a 5 letras)' },
  { nombre: 'especialidad', min: 1, max: 5, tipo: 'letra', descripcion: 'la especialidad (1 a 5 letras)' },
  { nombre: 'juzgado', min: 1, max: 3, tipo: 'digito', descripcion: 'el número de juzgado (1 a 3 dígitos)' },
] as const

/** Longitud máxima del número (31 caracteres significativos y 6 separadores); el backend admite hasta 40. */
export const LONGITUD_MAXIMA_NUMERO_EXPEDIENTE =
  SEGMENTOS_EXPEDIENTE.reduce((total, s) => total + s.max, 0) + SEGMENTOS_EXPEDIENTE.length - 1

export const EJEMPLO_NUMERO_EXPEDIENTE = '00999-2026-0-0501-JR-CI-01'

/** Equivale a `ExpedienteValidator.EXPEDIENTE_PATTERN` (ya en mayúsculas). */
export const NUMERO_EXPEDIENTE_REGEX =
  /^([0-9]{4,6})-([0-9]{4})-([0-9]{1,2})-([0-9A-Z]{2,6})-([A-Z]{1,5})-([A-Z]{1,5})-([0-9]{1,3})$/

export type EstadoNumeroExpediente = 'vacio' | 'parcial' | 'completo' | 'invalido'

/**
 * Clase de error (TASK-UX-04E):
 * - `caracter`: carácter no admitido en la posición.
 * - `incompleto`: un segmento termina (o falta) antes de su longitud mínima.
 * - `sobrante`: hay contenido después del último segmento.
 * - `separar`: un segmento variable se desborda y el límite no es inequívoco (falta un separador).
 * - `ambiguo`: texto sin separadores con varias segmentaciones completas posibles.
 */
export type TipoErrorExpediente = 'caracter' | 'incompleto' | 'sobrante' | 'separar' | 'ambiguo'

export interface ResultadoMascaraExpediente {
  /** Texto a mostrar en el campo (mayúsculas; separadores como «-»). */
  valor: string
  estado: EstadoNumeroExpediente
  /** Segmentos reconocidos hasta el momento (el último puede estar en curso). */
  segmentos: string[]
  /** Motivo legible cuando el estado es `invalido`. */
  motivo?: string
  /** Índice (0–6) del segmento al que corresponde el error. */
  indiceError?: number
  tipoError?: TipoErrorExpediente
  /** Posición (en el texto de entrada) del carácter donde se detectó el error. */
  posicionError?: number
  /**
   * Segmento (0–6) asignado a cada carácter del texto de entrada; -1 para separadores y para lo no interpretado
   * tras un error. Permite comprobar que una edición no desplaza los segmentos posteriores.
   */
  segmentoPorPosicion?: number[]
}

const ES_SEPARADOR = /^[\s\-_./\\,]$/
/** Separadores visibles: dos seguidos entre segmentos indican un segmento vacío. Los espacios son relleno. */
const ES_SEPARADOR_FUERTE = /^[-_./\\,]$/
const CONTIENE_SEPARADOR = /[\s\-_./\\,]/
const ES_DIGITO = /^[0-9]$/
const ES_LETRA = /^[A-Z]$/

const admite = (segmento: SegmentoExpediente, c: string): boolean => {
  if (segmento.tipo === 'digito') return ES_DIGITO.test(c)
  if (segmento.tipo === 'letra') return ES_LETRA.test(c)
  return ES_DIGITO.test(c) || ES_LETRA.test(c)
}

const capitalizar = (texto: string): string => texto.charAt(0).toUpperCase() + texto.slice(1)

const MENSAJE_SEPARAR = 'Separe los segmentos con un guion, la tecla Espacio o la acción «Separar segmento».'

/**
 * TASK-UX-04E-FIX-03 (B-01): acción que resuelve un hueco de segmento («--»). Antes se proponía «borre el separador
 * sobrante», pero borrar uno de los dos separadores de un hueco solo mueve el cursor (ver `editarNumeroExpediente`).
 */
export const MENSAJE_HUECO_SEGMENTO = 'Escriba el segmento que falta.'

/**
 * TASK-UX-04E-FIX-03 (M-01, B-02): el cursor está en un hueco de segmento: al principio de un texto que empieza por
 * separador (falta el secuencial) o entre dos separadores seguidos (falta un segmento intermedio).
 */
const enHuecoDeSegmento = (valor: string, posicion: number): boolean =>
  (posicion === 0 && valor[0] === '-' && valor.length > 1) ||
  (posicion > 0 && valor[posicion - 1] === '-' && valor[posicion] === '-')

/**
 * TASK-UX-04E-FIX-05: segmentos del texto tal como están en el campo. Cada separador es un límite, de modo que un
 * hueco («--») o el separador inicial producen un segmento vacío en su posición.
 */
const segmentosDelTexto = (texto: string): string[] => {
  const segmentos = ['']
  for (const c of texto) {
    if (ES_SEPARADOR.test(c)) segmentos.push('')
    else segmentos[segmentos.length - 1] += c.toUpperCase()
  }
  return segmentos
}

/** TASK-UX-04E-FIX-05: el texto es por sí solo un valor completo y válido para el segmento `indice`. */
const esSegmentoValido = (indice: number, texto: string): boolean => {
  const segmento = SEGMENTOS_EXPEDIENTE[indice]
  if (!segmento || texto.length < segmento.min || texto.length > segmento.max) return false
  const patron = segmento.tipo === 'digito' ? /^[0-9]+$/ : segmento.tipo === 'letra' ? /^[A-Z]+$/ : /^[0-9A-Z]+$/
  return patron.test(texto)
}

/**
 * TASK-UX-04E-FIX-06 (B-β): el texto puede ser el inicio de un valor válido para el segmento `indice` (el último
 * segmento de un texto parcial puede estar a medio escribir).
 */
const esPrefijoDeSegmento = (indice: number, texto: string): boolean => {
  const segmento = SEGMENTOS_EXPEDIENTE[indice]
  return !!segmento && texto.length <= segmento.max && texto.split('').every((c) => admite(segmento, c))
}

/** TASK-UX-04E-FIX-06: segmentos del texto con la posición [inicio, fin) de cada uno (los vacíos incluidos). */
const segmentosConPosicion = (texto: string): { texto: string; inicio: number; fin: number }[] => {
  const segmentos = [{ texto: '', inicio: 0, fin: 0 }]
  for (let i = 0; i < texto.length; i += 1) {
    if (ES_SEPARADOR.test(texto[i])) segmentos.push({ texto: '', inicio: i + 1, fin: i + 1 })
    else {
      const ultimo = segmentos[segmentos.length - 1]
      ultimo.texto += texto[i].toUpperCase()
      ultimo.fin = i + 1
    }
  }
  return segmentos
}

/**
 * TASK-UX-04E-FIX-06 (H-1): posición a la que llega el cursor al pasar (con un separador tecleado o «Separar
 * segmento») sobre el guion que está en `desde`, si esa posición es el inicio de un segmento ya escrito.
 */
export const saltoSobreSeparador = (valor: string, desde: number): number | undefined =>
  valor[desde] === '-' && desde + 1 < valor.length && !ES_SEPARADOR.test(valor[desde + 1]) ? desde + 1 : undefined

/**
 * TASK-UX-04E-FIX-06 (H-1): el separador tecleado pasó sobre el separador existente y el cursor quedó al inicio de un
 * segmento ya escrito; la siguiente tecla lo ampliaría (en «…-JR--01», teclear «CI-1» daba el juzgado «101»).
 * TASK-UX-04E-FIX-07 (H-H): el texto ya no remite solo a «ratón o flechas», que no existen en un móvil.
 */
export const MENSAJE_SEGMENTO_YA_ESCRITO =
  'No se escribió el carácter: el cursor pasó al segmento siguiente, que ya está escrito, y el carácter lo ' +
  'modificaría. Para cambiar ese segmento, selecciónelo o vuelva a situar el cursor en él.'

/**
 * TASK-UX-04E-FIX-06 (H-3): reemplazar una selección que contiene los dos separadores de un hueco uniría segmentos
 * o desplazaría los posteriores.
 */
export const MENSAJE_REEMPLAZO_UNE_SEGMENTOS =
  'No se modificó el campo: el reemplazo uniría segmentos o cambiaría segmentos que ya están escritos. ' +
  'Seleccione solo lo que desea cambiar y conserve los separadores entre segmentos.'

/** TASK-UX-04E-FIX-07: mensajes de la regla general de integridad estructural, según la operación rechazada. */
export const MENSAJE_ESCRITURA_ALTERA_SEGMENTOS =
  'No se escribió el carácter: cambiaría el contenido o la posición de segmentos que ya están escritos. Para ' +
  'cambiar un segmento, selecciónelo.'
export const MENSAJE_SEPARADOR_ALTERA_SEGMENTOS =
  'No se insertó el separador: partiría un segmento escrito y cambiaría la posición de los segmentos siguientes, ' +
  'que ya están escritos.'
export const MENSAJE_BORRADO_ALTERA_SEGMENTOS =
  'No se borró: uniría segmentos o cambiaría la posición de los segmentos que ya están escritos. Para cambiar un ' +
  'segmento, selecciónelo.'
export const MENSAJE_PEGADO_ALTERA_SEGMENTOS =
  'No se pegó el texto: no cabe en el segmento donde está el cursor y modificaría segmentos que ya están ' +
  'escritos. Seleccione lo que desea reemplazar antes de pegar.'
/**
 * TASK-UX-04E-FIX-09 (R-1): la máscara tendría que separar automáticamente caracteres que ya estaban escritos en
 * un mismo segmento («2026» + «0» delante daría «0202-6»).
 */
export const MENSAJE_SEPARACION_AUTOMATICA_ALTERA =
  'No se modificó el campo: para colocar lo escrito habría que partir un segmento que ya está escrito y ' +
  'repartir sus caracteres entre otros segmentos. Para cambiar un segmento, selecciónelo y escríbalo de nuevo.'

/**
 * TASK-UX-04E-FIX-11 (D-1): lo escrito queda pegado delante de un segmento ya escrito y la máscara tendría que
 * decidir por su cuenta dónde termina cada segmento («0A» delante de «0501» daría «0-A0501»).
 */
export const MENSAJE_SEPARACION_AUTOMATICA_DELANTE =
  'No se modificó el campo: lo escrito queda junto a un segmento que ya está escrito y habría que decidir sin ' +
  'usted dónde termina cada segmento. Escriba el separador (guion o espacio) donde corresponda, o seleccione el ' +
  'segmento completo para reemplazarlo.'

/**
 * TASK-UX-04E-FIX-12 (D-2): la edición obligaría a la máscara a repartir por su cuenta un texto que reúne varios
 * segmentos sin separar («20260501» + «A» daría «2026-0-A501»). Solo el usuario puede decidir dónde termina cada uno.
 */
export const MENSAJE_CONCATENACION_AMBIGUA =
  'No se modificó el campo: ese tramo reúne varios segmentos escritos sin separador y habría que decidir sin usted ' +
  'dónde termina cada uno. Escriba primero el separador (guion o espacio) o use «Separar segmento» donde termina ' +
  'cada segmento; después podrá corregir sus caracteres.'

/**
 * TASK-UX-04E-FIX-13 (O-4): lo escrito en medio del texto, sin separadores, obligaría a la máscara a repartirlo por su
 * cuenta junto con caracteres ya escritos («2» + «2026» daría «2202-6»; «15» + «0501» daría «1505-01»).
 */
export const MENSAJE_REDISTRIBUCION_AUTOMATICA =
  'No se modificó el campo: para colocar lo escrito habría que decidir sin usted dónde termina cada segmento y ' +
  'mezclar lo nuevo con lo que ya estaba escrito. Escriba los separadores (guion o espacio) entre los segmentos, o ' +
  'seleccione el segmento completo para reemplazarlo.'

/**
 * TASK-UX-04E-FIX-07 (H-I): separador escrito tras el número de juzgado, el último segmento. La interpretación lo
 * descartaba en silencio y lo que se escribía después se añadía al juzgado («…-CI-01» + «-5» → «…-CI-015»).
 */
const mensajeSeparadorFinal = (juzgado: string): string =>
  `No se escribió el separador: el número de juzgado («${juzgado}») es el último segmento y no admite otro detrás.`

/** TASK-UX-04E-FIX-05 (B-α): mensaje del pegado en un hueco que alcanzaría segmentos ya escritos. */
export const MENSAJE_PEGADO_INVADE_SEGMENTOS =
  'No se pegó el texto: además del segmento que falta, invadiría o modificaría segmentos que ya están escritos. ' +
  'Pegue solo el segmento que falta.'

/**
 * TASK-UX-04E-FIX-05 (B-β): hay separadores seguidos y lo ingresado no permite saber si sobra un separador o falta
 * un segmento (p. ej. un texto parcial como «00999--0»). No se afirma ninguna de las dos cosas.
 */
export const MENSAJE_SEPARADORES_SEGUIDOS =
  'No se modificó el campo: lo ingresado deja dos separadores seguidos. Quite el separador repetido o escriba ' +
  'entre ellos el segmento que falta.'

/**
 * TASK-UX-04E-FIX-04 (B-β): lo ingresado deja dos separadores seguidos, pero no falta ningún segmento (con un solo
 * separador el número es correcto). No se afirma que falte un segmento que sí está presente.
 * TASK-UX-04E-FIX-05: solo cuando, con un solo separador, el número queda COMPLETO y correctamente interpretado.
 */
export const MENSAJE_SEPARADOR_SOBRANTE =
  'Sobra un separador: lo ingresado deja dos separadores seguidos y no falta ningún segmento. ' +
  'No se modificó el campo: quite el separador repetido del texto y vuelva a ingresarlo.'

/** TASK-UX-04E-FIX-02 (H-01): el texto empieza por un separador, es decir, falta el secuencial. */
export const MENSAJE_FALTA_SECUENCIAL =
  'Falta el número secuencial (4 a 6 dígitos): escríbalo al principio, antes del primer guion.'

/**
 * Busca las segmentaciones completas y válidas de un texto sin separadores. Se detiene al encontrar dos
 * (basta para saber que es ambiguo).
 */
const segmentacionesCompletas = (texto: string): string[][] => {
  const resultados: string[][] = []
  const recorrer = (pos: number, indice: number, acumulado: string[]) => {
    if (resultados.length > 1) return
    if (indice === SEGMENTOS_EXPEDIENTE.length) {
      if (pos === texto.length) resultados.push([...acumulado])
      return
    }
    const segmento = SEGMENTOS_EXPEDIENTE[indice]
    for (let largo = 1; largo <= segmento.max && pos + largo <= texto.length; largo += 1) {
      if (!admite(segmento, texto[pos + largo - 1])) break
      if (largo < segmento.min) continue
      acumulado.push(texto.slice(pos, pos + largo))
      recorrer(pos + largo, indice + 1, acumulado)
      acumulado.pop()
    }
  }
  recorrer(0, 0, [])
  return resultados
}

/**
 * Indica si un texto sin separadores, empezando en el segmento `desde`, puede ser el inicio de un número
 * válido (el último segmento puede quedar a medias). Distingue «falta un separador» de «texto sobrante».
 */
const admitePrefijo = (texto: string, desde: number): boolean => {
  const recorrer = (pos: number, indice: number): boolean => {
    if (pos === texto.length) return true
    if (indice === SEGMENTOS_EXPEDIENTE.length) return false
    const segmento = SEGMENTOS_EXPEDIENTE[indice]
    for (let largo = 1; largo <= segmento.max && pos + largo <= texto.length; largo += 1) {
      if (!admite(segmento, texto[pos + largo - 1])) break
      if (pos + largo === texto.length) return true
      if (largo >= segmento.min && recorrer(pos + largo, indice + 1)) return true
    }
    return false
  }
  return recorrer(0, desde)
}

/** El texto puede ser (o empezar a ser) algún segmento, en cualquier posición. */
const puedeSerAlgunSegmento = (texto: string): boolean =>
  SEGMENTOS_EXPEDIENTE.some((_, posicion) => esPrefijoDeSegmento(posicion, texto))

/**
 * TASK-UX-04E-FIX-14 (H-2): segmentaciones del texto COMPATIBLES con sus separadores: cada tramo entre separadores se
 * reparte en uno o más segmentos consecutivos válidos. Con `completa`, deben ser los 7 segmentos; si no, el último
 * segmento del texto puede estar a medio escribir. Cada segmentación se describe por sus cortes dentro de un tramo
 * (índice, entre las letras y dígitos, del carácter con el que empieza el segmento). Devuelve null si el texto tiene
 * huecos (separadores seguidos en medio). Se detiene al llegar a `limite` resultados.
 */
export const segmentacionesCompatibles = (texto: string, completa: boolean, limite = 64): number[][] | null => {
  const tramos = (texto ?? '').toUpperCase().split(/[\s\-_./\\,]/)
  while (tramos.length > 0 && tramos[0] === '') tramos.shift()
  while (tramos.length > 0 && tramos[tramos.length - 1] === '') tramos.pop()
  if (tramos.length === 0 || tramos.some((t) => t === '')) return null
  const resultados: number[][] = []
  const cortes: number[] = []
  const recorrer = (t: number, pos: number, base: number, indice: number) => {
    if (resultados.length >= limite) return
    if (t === tramos.length) {
      if (!completa || indice === SEGMENTOS_EXPEDIENTE.length) resultados.push([...cortes])
      return
    }
    if (indice === SEGMENTOS_EXPEDIENTE.length) return
    const tramo = tramos[t]
    const segmento = SEGMENTOS_EXPEDIENTE[indice]
    for (let largo = 1; largo <= segmento.max && pos + largo <= tramo.length; largo += 1) {
      if (!admite(segmento, tramo[pos + largo - 1])) break
      const finDelTramo = pos + largo === tramo.length
      const aMedioEscribir = !completa && finDelTramo && t === tramos.length - 1
      if (largo < segmento.min && !aMedioEscribir) continue
      if (finDelTramo) recorrer(t + 1, 0, base + tramo.length, indice + 1)
      else {
        cortes.push(base + pos + largo)
        recorrer(t, pos + largo, base, indice + 1)
        cortes.pop()
      }
    }
  }
  recorrer(0, 0, 0, 0)
  return resultados
}

/**
 * TASK-UX-04E-FIX-14 (H-2): los separadores escritos no determinan una única segmentación completa
 * («00999-2026-11A2B-JR-CI-01» admite «11-A2B» y «1-1A2B»).
 */
export const MENSAJE_SEGMENTACION_AMBIGUA =
  'No se modificó el campo: con los separadores escritos, el número admite más de una división en segmentos y no ' +
  'se puede elegir una sin usted. Escriba el separador (guion o espacio) entre cada segmento.'

/**
 * TASK-UX-04E-FIX-16 (B-2): el mismo hallazgo en la validación persistente (`interpretarNumeroExpediente`,
 * `errorNumeroExpediente`). No hay edición rechazada que anunciar: «No se modificó el campo» queda solo para los rechazos.
 */
export const MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA =
  'Con los separadores escritos, el número admite más de una división en segmentos. Escriba el separador (guion o ' +
  'espacio) entre cada segmento.'

/**
 * TASK-UX-04E-FIX-14 (H-1): el valor tiene un tramo que reúne varios segmentos sin separar (queda así tras escribir un
 * separador dentro de una concatenación: la máscara no decide por su cuenta dónde termina el resto).
 */
const mensajeFaltaSeparar = (tramo: string): string =>
  `Falta separar segmentos: «${tramo}» reúne más de un segmento. ${MENSAJE_SEPARAR}`

/**
 * Interpreta lo escrito o pegado. Nunca descarta caracteres en silencio: ante un error devuelve el texto
 * reconocido seguido del resto tal como se escribió, marcado como inválido.
 */
export const aplicarMascaraExpediente = (raw: string): ResultadoMascaraExpediente => {
  // Carácter a carácter (unidades UTF-16) para que las posiciones coincidan con las del campo de texto.
  const original = (raw ?? '').split('')
  const caracteres = original.map((c) => {
    if (ES_SEPARADOR.test(c)) return '-'
    const mayuscula = c.toUpperCase()
    return mayuscula.length === 1 ? mayuscula : c
  })
  // Los separadores iniciales no forman segmentos: se ignoran.
  if (!caracteres.some((c) => c !== '-')) return { valor: '', estado: 'vacio', segmentos: [] }

  const segmentos: string[] = ['']
  const segmentoPorPosicion: number[] = caracteres.map(() => -1)
  let indice = 0

  const fallar = (
    posicion: number,
    indiceError: number,
    tipoError: TipoErrorExpediente,
    motivo: string
  ): ResultadoMascaraExpediente => {
    const reconocido = segmentos.join('-')
    const resto = caracteres.slice(posicion).join('')
    return {
      valor: reconocido + resto,
      estado: 'invalido',
      segmentos,
      motivo,
      indiceError,
      tipoError,
      posicionError: posicion,
      segmentoPorPosicion,
    }
  }

  for (let i = 0; i < caracteres.length; i += 1) {
    const c = caracteres[i]
    const segmento = SEGMENTOS_EXPEDIENTE[indice]
    const actual = segmentos[indice]
    const siguiente = SEGMENTOS_EXPEDIENTE[indice + 1]

    if (c === '-') {
      // Un grupo de separadores seguidos se trata de una vez.
      let fin = i
      while (fin < caracteres.length && caracteres[fin] === '-') fin += 1
      const alFinal = fin === caracteres.length
      if (actual === '') {
        // Solo ocurre al principio del texto. Los espacios iniciales son relleno (p. ej. de un texto pegado) y se
        // ignoran. TASK-UX-04E-FIX-02 (H-01): un separador VISIBLE inicial seguido de contenido marca el secuencial
        // vacío (queda al borrar el primer segmento). Antes se descartaba y el resto se reinterpretaba desde el
        // secuencial («2026-0-…»), desplazando todos los segmentos y bloqueando la reescritura del secuencial.
        const grupo = original.slice(i, fin)
        const primerFuerte = grupo.findIndex((x) => ES_SEPARADOR_FUERTE.test(x))
        if (primerFuerte >= 0 && !alFinal) {
          return fallar(i + primerFuerte, 0, 'incompleto', MENSAJE_FALTA_SECUENCIAL)
        }
        i = fin - 1
        continue
      }
      if (actual.length < segmento.min) {
        return fallar(i, indice, 'incompleto', `${capitalizar(segmento.descripcion)} está incompleto.`)
      }
      if (!siguiente) {
        // Separadores finales (p. ej. espacios de un texto pegado) tras el último segmento: no forman otro.
        if (alFinal) break
        return fallar(i, indice, 'sobrante', 'El número de expediente tiene más segmentos de los permitidos (7).')
      }
      const fuertes = original.slice(i, fin).filter((x) => ES_SEPARADOR_FUERTE.test(x)).length
      if (!alFinal && fuertes >= 2) {
        return fallar(
          i,
          indice + 1,
          'incompleto',
          `Falta ${siguiente.descripcion}: hay dos separadores seguidos. ${MENSAJE_HUECO_SEGMENTO}`
        )
      }
      indice += 1
      segmentos.push('')
      i = fin - 1
      continue
    }

    if (admite(segmento, c) && actual.length < segmento.max) {
      segmentos[indice] = actual + c
      segmentoPorPosicion[i] = indice
      continue
    }

    const completo = actual.length >= segmento.min
    const limiteInequivoco = Boolean(
      completo && siguiente && admite(siguiente, c) && (!admite(segmento, c) || segmento.min === segmento.max)
    )
    if (limiteInequivoco) {
      indice += 1
      segmentos.push(c)
      segmentoPorPosicion[i] = indice
      continue
    }

    if (siguiente && actual.length === segmento.max && segmento.min === segmento.max) {
      // El segmento de longitud fija está lleno: el carácter pertenece con certeza al siguiente.
      return fallar(i, indice + 1, 'caracter', `El carácter «${c}» no es válido en ${siguiente.descripcion}.`)
    }
    if (!admite(segmento, c)) {
      return fallar(i, indice, 'caracter', `El carácter «${c}» no es válido en ${segmento.descripcion}.`)
    }
    const maximo = `${capitalizar(segmento.descripcion)} admite como máximo ${segmento.max} caracteres.`
    if (!siguiente) return fallar(i, indice, 'sobrante', maximo)
    // Desborde de un segmento variable: solo «falta separar» si el tramo sin separadores aún puede repartirse en
    // los segmentos siguientes; si no, es texto que no cabe en ningún orden válido.
    let finTramo = i
    while (finTramo < caracteres.length && caracteres[finTramo] !== '-') finTramo += 1
    const tramo = actual + caracteres.slice(i, finTramo).join('')
    if (!admitePrefijo(tramo, indice)) return fallar(i, indice, 'caracter', maximo)
    return fallar(i, indice, 'separar', `${maximo} ${MENSAJE_SEPARAR}`)
  }

  const valor = segmentos.join('-')
  const estado: EstadoNumeroExpediente = NUMERO_EXPEDIENTE_REGEX.test(valor) ? 'completo' : 'parcial'
  return { valor, estado, segmentos, segmentoPorPosicion }
}

/**
 * Como `aplicarMascaraExpediente`, pero un número pegado sin ningún separador se segmenta si (y solo si)
 * admite una única interpretación válida y completa.
 * TASK-UX-04E-FIX-14: además, un texto con separadores parciales solo es completo si esos separadores determinan una
 * única segmentación completa (H-2: «00999-2026-11A2B-JR-CI-01» admite «11-A2B» y «1-1A2B»). Esta es la
 * interpretación pública (validación, normalización, descomposición); las reglas internas de edición usan la lectura
 * voraz (`interpretarVoraz`) para conservar sus diagnósticos, y `editarNumeroExpediente` aplica la misma comprobación
 * de unicidad al final (ver `cortesNoForzados`).
 *
 * TASK-UX-04E-FIX-16:
 * - B-1: la unicidad solo se comprobaba si la lectura voraz era completa. Si la voraz fallaba por un carácter o un
 *   segmento incompleto («00999-2026-0-01R-CI-01»: «El carácter «0» no es válido en la especialidad»), se mostraba ese
 *   error aunque el texto tuviera dos o más lecturas completas («…-0-01-R-CI-01» y «…-0-01R-C-I-01»). Ahora se indica
 *   la ambigüedad. No se extiende a `separar`: su mensaje («admite como máximo… Separe los segmentos…») ya es correcto.
 *   Solo cambia el motivo de textos ya inválidos: la validez no cambia.
 * - B-2: el motivo es `MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA` (antes, el de una edición rechazada).
 */
export const interpretarNumeroExpediente = (raw: string): ResultadoMascaraExpediente => {
  const resultado = interpretarVoraz(raw)
  if (resultado.estado === 'invalido' && (resultado.tipoError === 'caracter' || resultado.tipoError === 'incompleto')) {
    const opciones = segmentacionesCompatibles(raw, true, 2)
    return opciones && opciones.length >= 2 ? comoSegmentacionAmbigua(raw, resultado, opciones) : resultado
  }
  if (resultado.estado !== 'completo' || !CONTIENE_SEPARADOR.test((raw ?? '').trim())) return resultado
  const opciones = segmentacionesCompatibles(raw, true, 2)
  if (!opciones || opciones.length < 2) return resultado
  return comoSegmentacionAmbigua(raw, resultado, opciones)
}

/** Resultado inválido por segmentación ambigua, con el error en el primer corte en el que difieren dos lecturas. */
const comoSegmentacionAmbigua = (
  raw: string,
  resultado: ResultadoMascaraExpediente,
  opciones: number[][]
): ResultadoMascaraExpediente => {
  const [a, b] = opciones
  const corte = Math.min(...a.filter((x) => !b.includes(x)), ...b.filter((x) => !a.includes(x)))
  const texto = raw ?? ''
  let posicionError = 0
  for (let i = 0, vistos = 0; i < texto.length; i += 1) {
    if (ES_SEPARADOR.test(texto[i])) continue
    if (vistos === corte - 1) posicionError = i
    vistos += 1
  }
  // En una lectura voraz inválida, lo que sigue al error no tiene segmento (-1): se conserva el índice del error voraz.
  const indice = resultado.segmentoPorPosicion?.[posicionError]
  return {
    ...resultado,
    estado: 'invalido',
    tipoError: 'ambiguo',
    motivo: MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA,
    posicionError,
    indiceError: indice !== undefined && indice >= 0 ? indice : resultado.indiceError,
  }
}

/** Interpretación voraz (la de FIX-13 y anteriores): no comprueba la unicidad con separadores parciales. */
const interpretarVoraz = (raw: string): ResultadoMascaraExpediente => {
  const resultado = aplicarMascaraExpediente(raw)
  if (resultado.estado === 'completo' || resultado.estado === 'vacio') return resultado
  const compacto = (raw ?? '').toUpperCase().trim()
  if (!compacto || CONTIENE_SEPARADOR.test(compacto)) return resultado
  const opciones = segmentacionesCompletas(compacto)
  if (opciones.length === 1) {
    const texto = raw ?? ''
    const inicio = texto.length - texto.trimStart().length
    const segmentoPorPosicion: number[] = texto.split('').map(() => -1)
    let posicion = inicio
    opciones[0].forEach((segmento, indice) => {
      for (let k = 0; k < segmento.length; k += 1) segmentoPorPosicion[posicion + k] = indice
      posicion += segmento.length
    })
    return { valor: opciones[0].join('-'), estado: 'completo', segmentos: opciones[0], segmentoPorPosicion }
  }
  if (opciones.length > 1 && resultado.estado === 'invalido') {
    return {
      ...resultado,
      tipoError: 'ambiguo',
      motivo: `No es posible determinar los segmentos sin separadores: el número admite varias interpretaciones. ${MENSAJE_SEPARAR}`,
    }
  }
  return resultado
}

/** Indica si el texto es un número de expediente completo y válido. */
export const esNumeroExpedienteValido = (raw: string): boolean => interpretarNumeroExpediente(raw).estado === 'completo'

/** Devuelve el valor canónico (mayúsculas, separado por guiones) o null si no está completo o no es válido. */
export const normalizarNumeroExpediente = (raw: string): string | null => {
  const resultado = interpretarNumeroExpediente(raw)
  return resultado.estado === 'completo' ? resultado.valor : null
}

/**
 * TASK-UX-04E-FIX-06 (H-4): «más segmentos de los permitidos» cuando lo escrito tiene como mucho 7 segmentos
 * significa que la interpretación partió automáticamente un segmento escrito que mezcla letras y dígitos (en
 * «…-JR-C1-01», «C1» se lee como especialidad «C» y juzgado «1»). Se nombra el carácter que no corresponde.
 * TASK-UX-04E-FIX-07: a nivel de módulo, para usarlo también en la validación persistente.
 */
const motivoVeraz = (texto: string, interpretado: ResultadoMascaraExpediente): string | undefined => {
  if (interpretado.tipoError === 'sobrante') {
    const escritos = segmentosDelTexto(texto)
    if (escritos.length <= SEGMENTOS_EXPEDIENTE.length) {
      for (let i = 0; i < escritos.length; i += 1) {
        const segmento = SEGMENTOS_EXPEDIENTE[i]
        const caracter = escritos[i].split('').find((c) => !admite(segmento, c))
        if (caracter) return `El carácter «${caracter}» no es válido en ${segmento.descripcion}.`
      }
    }
  }
  return interpretado.motivo
}

/**
 * TASK-UX-04E-FIX-07: si el error de la interpretación son dos o más separadores visibles seguidos, posición
 * [posicion, fin) de ese grupo en el texto.
 */
const grupoDeSeparadoresSeguidos = (
  texto: string,
  interpretado: ResultadoMascaraExpediente
): { posicion: number; fin: number } | null => {
  const posicion = interpretado.posicionError
  if (interpretado.tipoError !== 'incompleto' || posicion === undefined || !ES_SEPARADOR.test(texto[posicion] ?? '')) {
    return null
  }
  let fin = posicion
  while (fin < texto.length && ES_SEPARADOR.test(texto[fin])) fin += 1
  const fuertes = texto.slice(posicion, fin).split('').filter((c) => ES_SEPARADOR_FUERTE.test(c)).length
  return fuertes >= 2 ? { posicion, fin } : null
}

type DiagnosticoSeparadores = { tipo: 'sobra' } | { tipo: 'neutral'; ademas?: string } | { tipo: 'motivo'; motivo?: string }

/**
 * TASK-UX-04E-FIX-04/05/06 (B-β veraz); FIX-07: compartido por el rechazo de ediciones y la validación persistente.
 * Para un grupo de separadores seguidos en [posicion, finGrupo):
 * - «sobra» solo si, con un solo separador, el número queda COMPLETO y correctamente interpretado;
 * - si queda parcial («00999--0», «00999--26») no se puede saber si sobra un separador o falta un segmento: neutral;
 * - si queda inválido por OTROS separadores seguidos («00999--2026-0-0501-JR--01»): neutral;
 * - si, con un solo separador, el primer error está ANTES del grupo, ese error («26--10»: el secuencial);
 * - el motivo original («Falta el año…») SOLO si, dejando el hueco, todos los segmentos escritos son válidos en su
 *   posición (el último puede estar a medio escribir): «00999--0-0501-JR-CI-01» es un hueco real;
 * - si no, neutral y, si con un solo separador el primer error está más allá del segmento que sigue al grupo (no
 *   depende de cómo se lea el grupo), se añade ese error real («C1» en «00999--2026-0-0501-JR-C1-01»).
 */
const diagnosticarSeparadoresSeguidos = (
  texto: string,
  posicion: number,
  finGrupo: number,
  motivoOriginal: string | undefined
): DiagnosticoSeparadores => {
  const textoConUnSeparador = `${texto.slice(0, posicion)}-${texto.slice(finGrupo)}`
  const conUnSeparador = interpretarVoraz(textoConUnSeparador)
  if (conUnSeparador.estado === 'completo') return { tipo: 'sobra' }
  if (conUnSeparador.estado !== 'invalido') return { tipo: 'neutral' }
  let hayOtroGrupo = false
  for (let i = 0, fuertesSeguidos = 0; i < textoConUnSeparador.length && !hayOtroGrupo; i += 1) {
    const c = textoConUnSeparador[i]
    if (!ES_SEPARADOR.test(c)) fuertesSeguidos = 0
    else if (ES_SEPARADOR_FUERTE.test(c)) {
      fuertesSeguidos += 1
      hayOtroGrupo = fuertesSeguidos >= 2 && i > 1
    }
  }
  if (hayOtroGrupo) return { tipo: 'neutral' }
  // Índice del segmento vacío si el grupo fuera un hueco (con un solo separador, el del segmento que lo sigue).
  const indiceHueco = segmentosDelTexto(texto.slice(0, posicion) + '-').length - 1
  if (conUnSeparador.indiceError !== undefined && conUnSeparador.indiceError < indiceHueco) {
    return { tipo: 'motivo', motivo: motivoVeraz(textoConUnSeparador, conUnSeparador) }
  }
  const segmentosConHueco = segmentosDelTexto(texto.slice(0, posicion) + '--' + texto.slice(finGrupo))
  const ultimo = segmentosConHueco.length - 1
  const huecoReal =
    segmentosConHueco.length <= SEGMENTOS_EXPEDIENTE.length &&
    segmentosConHueco.every(
      (s, i) => i === indiceHueco || (i === ultimo ? s !== '' && esPrefijoDeSegmento(i, s) : esSegmentoValido(i, s))
    )
  if (huecoReal) return { tipo: 'motivo', motivo: motivoOriginal }
  const ademas =
    conUnSeparador.indiceError !== undefined && conUnSeparador.indiceError > indiceHueco
      ? motivoVeraz(textoConUnSeparador, conUnSeparador)
      : undefined
  return { tipo: 'neutral', ademas }
}

/** TASK-UX-04E-FIX-07 (H-J): textos de la validación persistente (no hay edición rechazada que anunciar). */
export const MENSAJE_VALIDACION_SEPARADOR_SOBRANTE =
  'Sobra un separador: hay dos separadores seguidos y no falta ningún segmento. Quite el separador repetido.'
export const MENSAJE_VALIDACION_SEPARADORES_SEGUIDOS =
  'Hay dos separadores seguidos: quite el separador repetido o escriba entre ellos el segmento que falta.'

/**
 * Mensaje de error para mostrar junto al campo, o null si no hay error.
 * `exigirCompleto` se activa al salir del campo o al intentar buscar/enviar: un número parcial no se
 * marca como error mientras el usuario escribe.
 * TASK-UX-04E-FIX-07 (H-J): usa la misma atribución veraz que el rechazo de ediciones; antes devolvía el motivo
 * literal de la interpretación («Falta el año» con el año presente, «más segmentos de los permitidos» por «C1»).
 */
export const errorNumeroExpediente = (
  raw: string,
  { exigirCompleto = false, obligatorio = true }: { exigirCompleto?: boolean; obligatorio?: boolean } = {}
): string | null => {
  const resultado = interpretarNumeroExpediente(raw)
  if (resultado.estado === 'invalido') {
    const texto = raw ?? ''
    const grupo = grupoDeSeparadoresSeguidos(texto, resultado)
    if (grupo) {
      const diagnostico = diagnosticarSeparadoresSeguidos(texto, grupo.posicion, grupo.fin, resultado.motivo)
      if (diagnostico.tipo === 'sobra') return MENSAJE_VALIDACION_SEPARADOR_SOBRANTE
      if (diagnostico.tipo === 'motivo') return diagnostico.motivo ?? 'El número de expediente no es válido.'
      return diagnostico.ademas
        ? `${MENSAJE_VALIDACION_SEPARADORES_SEGUIDOS} Además: ${diagnostico.ademas}`
        : MENSAJE_VALIDACION_SEPARADORES_SEGUIDOS
    }
    return motivoVeraz(texto, resultado) ?? 'El número de expediente no es válido.'
  }
  // TASK-UX-04E-FIX-14 (H-1): un valor con separadores que la interpretación solo puede leer partiendo por su cuenta un
  // tramo escrito junto («0099-92026-0501-…», tras un separador dentro de una concatenación) no está bien separado,
  // aunque la lectura parcial no tenga error: se indica mientras se escribe, no solo al salir del campo.
  if (resultado.estado === 'parcial' && CONTIENE_SEPARADOR.test((raw ?? '').trim())) {
    const texto = raw ?? ''
    const porPosicion = resultado.segmentoPorPosicion ?? []
    for (let i = 1; i < texto.length; i += 1) {
      if (ES_SEPARADOR.test(texto[i]) || ES_SEPARADOR.test(texto[i - 1])) continue
      if ((porPosicion[i] ?? -1) >= 0 && (porPosicion[i - 1] ?? -1) >= 0 && porPosicion[i] !== porPosicion[i - 1]) {
        let inicio = i - 1
        while (inicio > 0 && !ES_SEPARADOR.test(texto[inicio - 1])) inicio -= 1
        let fin = i
        while (fin < texto.length && !ES_SEPARADOR.test(texto[fin])) fin += 1
        return mensajeFaltaSeparar(texto.slice(inicio, fin).toUpperCase())
      }
    }
  }
  if (!exigirCompleto) return null
  if (resultado.estado === 'vacio') return obligatorio ? 'Ingrese el número oficial del expediente.' : null
  if (resultado.estado === 'parcial') {
    const indice = resultado.segmentos.length - 1
    const segmento = SEGMENTOS_EXPEDIENTE[indice]
    const enCurso = resultado.segmentos[indice] ?? ''
    if (enCurso.length < segmento.min) {
      return `El número de expediente está incompleto: falta completar ${segmento.descripcion}. Ej. ${EJEMPLO_NUMERO_EXPEDIENTE}.`
    }
    const siguiente = SEGMENTOS_EXPEDIENTE[indice + 1]
    return `El número de expediente está incompleto: falta ${siguiente?.descripcion ?? 'algún segmento'}. Ej. ${EJEMPLO_NUMERO_EXPEDIENTE}.`
  }
  return null
}

export interface ComponentesExpediente {
  secuencial: string
  anio: number
  incidente: string
  codigoDistritoJudicial: string
  tipoOrgano: string
  especialidad: string
  numeroJuzgado: string
}

/**
 * Descompone un número completo en los atributos que el registro de expediente exige
 * (RegistrarExpedienteRequest), conservando los ceros a la izquierda. Devuelve null si no es válido.
 */
export const descomponerNumeroExpediente = (raw: string): ComponentesExpediente | null => {
  const valor = normalizarNumeroExpediente(raw)
  if (!valor) return null
  const [secuencial, anio, incidente, distrito, organo, especialidad, juzgado] = valor.split('-')
  return {
    secuencial,
    anio: Number(anio),
    incidente,
    codigoDistritoJudicial: distrito,
    tipoOrgano: organo,
    especialidad,
    numeroJuzgado: juzgado,
  }
}

/**
 * Posición del cursor tras reinterpretar el texto: se conserva el número de caracteres significativos
 * (no separadores) que había a la izquierda del cursor. Si lo último a la izquierda era un separador, el
 * cursor queda después del separador correspondiente.
 */
export const posicionCursorTrasMascara = (crudo: string, cursorCrudo: number, valor: string): number => {
  const izquierda = [...crudo.slice(0, cursorCrudo)]
  const significativos = izquierda.filter((c) => !ES_SEPARADOR.test(c)).length
  const terminaEnSeparador = izquierda.length > 0 && ES_SEPARADOR.test(izquierda[izquierda.length - 1])
  let vistos = 0
  for (let i = 0; i < valor.length; i += 1) {
    if (vistos === significativos) {
      if (terminaEnSeparador && valor[i] === '-') return i + 1
      return i
    }
    if (valor[i] !== '-') vistos += 1
  }
  return valor.length
}

/** Caracteres significativos (sin separadores) que admite el número completo: 31. */
export const MAXIMO_SIGNIFICATIVOS_EXPEDIENTE = SEGMENTOS_EXPEDIENTE.reduce((total, s) => total + s.max, 0)

const contarSignificativos = (texto: string): number => texto.split('').filter((c) => !ES_SEPARADOR.test(c)).length

export interface ResultadoEdicionExpediente {
  /** Valor que debe quedar en el campo. */
  valor: string
  seleccionInicio: number
  seleccionFin: number
  /** La edición no se aplicó: el campo conserva su valor anterior. */
  rechazada: boolean
  /** Motivo del rechazo, para mostrarlo junto al campo. */
  aviso?: string
  /**
   * TASK-UX-04E-FIX-06 (H-1): posición a la que llegó el cursor cuando un separador tecleado pasó sobre el separador
   * existente hasta el inicio de un segmento ya escrito. El campo la devuelve en la siguiente edición (opción
   * `saltoSeparador`) mientras el valor y el cursor no cambien; deja de hacerlo si el usuario mueve el cursor.
   */
  saltoSeparador?: number
}

export interface OpcionesEdicionExpediente {
  suprimir?: boolean
  seleccion?: SeleccionPrevia | null
  /** TASK-UX-04E-FIX-06 (H-1): `saltoSeparador` del resultado anterior, si el cursor no se ha movido desde entonces. */
  saltoSeparador?: number | null
}

const MENSAJE_SIN_ESPACIO =
  'El segmento ya está completo: para cambiarlo, seleccione o borre antes los caracteres que desea reemplazar.'

/**
 * TASK-UX-04E: decide el resultado de una edición del campo (escritura, pegado, reemplazo de selección,
 * Retroceso o Suprimir) a partir del valor anterior, el texto que quedó en el campo y la posición del cursor.
 *
 * Causa raíz de los defectos corregidos: el campo reinterpretaba el texto completo tras cada cambio y la
 * inserción automática de guiones (pensada para escribir al final) se aplicaba también en medio del texto, de
 * modo que un carácter insertado en un segmento lleno «desbordaba» al siguiente y desplazaba todos los
 * posteriores (`00999-2026-5-0…`). Además, cualquier carácter inválido se conservaba en el campo.
 *
 * TASK-UX-04E-FIX-16: este es el NÚCLEO (reglas de FIX-01…15), sin la procedencia de los separadores. La función
 * pública `editarNumeroExpediente` y `editarNumeroExpedienteConProcedencia` lo envuelven y aplican después R-R y R-F
 * (ver «Procedencia de los separadores» al final del módulo). Las simulaciones internas (relleno de un hueco, pegado
 * en un hueco carácter a carácter y «Separar segmento») llaman al núcleo: sus textos intermedios son sintéticos y la
 * procedencia se calcula una sola vez, sobre la edición real.
 */
const editarNumeroExpedienteNucleo = (
  anterior: string,
  crudoCampo: string,
  cursor: number,
  opciones: OpcionesEdicionExpediente = {}
): ResultadoEdicionExpediente => {
  let base = editarNumeroExpedienteBase(anterior, crudoCampo, cursor, opciones)
  const edicion = detectarEdicionConSeleccion(anterior, crudoCampo, cursor, opciones.seleccion ?? null)

  // TASK-UX-04E-FIX-14 (H-1): la reparación de una concatenación solo materializa los separadores del usuario.
  if (!base.rechazada && base.valor !== anterior) {
    const literal = reparacionLiteral(anterior, crudoCampo, edicion, base.valor)
    if (literal === 'completaria') {
      const fin = edicion.inicio + edicion.eliminado.length
      return { valor: anterior, seleccionInicio: edicion.inicio, seleccionFin: fin, rechazada: true, aviso: MENSAJE_CONCATENACION_AMBIGUA }
    }
    if (literal) base = literal
  }
  const zona: ZonaEdicion = {
    inicio: edicion.inicio,
    fin: edicion.inicio + edicion.eliminado.length,
    vacia: !edicion.eliminado,
    uneSegmentos:
      !edicion.insertado &&
      edicion.eliminado.length === 1 &&
      ES_SEPARADOR.test(edicion.eliminado) &&
      edicion.inicio > 0 &&
      !ES_SEPARADOR.test(anterior[edicion.inicio - 1]) &&
      edicion.inicio + 1 < anterior.length &&
      !ES_SEPARADOR.test(anterior[edicion.inicio + 1]),
  }

  // TASK-UX-04E-FIX-07: regla general de integridad estructural (ver `segmentosAjenosAlterados`). Se aplica a toda
  // edición aceptada, venga de una tecla, un pegado, un reemplazo, Retroceso, Supr, un separador, «Separar
  // segmento» o un IME, después de las reglas específicas: es la garantía común, no un caso más.
  const segmentoFaltante =
    !base.rechazada && base.valor !== anterior && insertaSegmentoFaltante(anterior, crudoCampo, edicion, base.valor)
  // TASK-UX-04E-FIX-13 (O-3): la inserción solo se acepta gracias a la excepción del segmento que faltaba.
  const porSegmentoFaltante = segmentoFaltante && segmentosAjenosAlterados(anterior, zona, base.valor)
  if (!base.rechazada && base.valor !== anterior && segmentosAjenosAlterados(anterior, zona, base.valor, segmentoFaltante)) {
    return {
      valor: anterior,
      seleccionInicio: zona.inicio,
      seleccionFin: zona.fin,
      rechazada: true,
      aviso: mensajeDeIntegridad(anterior, edicion.insertado, edicion.eliminado, zona.inicio),
    }
  }

  // TASK-UX-04E-FIX-09 (R-1): misma garantía carácter a carácter, también dentro del segmento editado y con
  // segmentos inválidos (ver `caracteresRedistribuidos`).
  if (!base.rechazada && base.valor !== anterior) {
    const redistribucion = caracteresRedistribuidos(anterior, crudoCampo, edicion, base.valor)
    if (redistribucion) {
      return {
        valor: anterior,
        seleccionInicio: zona.inicio,
        seleccionFin: zona.fin,
        rechazada: true,
        aviso:
          redistribucion === 'parte'
            ? MENSAJE_SEPARACION_AUTOMATICA_ALTERA
            : redistribucion === 'delante'
              ? MENSAJE_SEPARACION_AUTOMATICA_DELANTE
              : redistribucion === 'concatenacion'
                ? MENSAJE_CONCATENACION_AMBIGUA
                : redistribucion === 'redistribucion'
                  ? MENSAJE_REDISTRIBUCION_AUTOMATICA
                  : mensajeDeIntegridad(anterior, edicion.insertado, edicion.eliminado, zona.inicio),
      }
    }
  }

  // TASK-UX-04E-FIX-07 (H-K): un pegado rechazado con el error literal de la interpretación, cuando ese error está en
  // un segmento ya escrito, válido y ajeno a la zona editada, nombraba ese segmento («El carácter «C» no es válido
  // en el número de juzgado» al pegar «R-CI» tras «J»). El problema real es que el texto no cabe donde se pega.
  if (base.rechazada && edicion.insertado.length > 1 && base.aviso !== undefined) {
    const interpretado = interpretarVoraz(crudoCampo)
    const indiceError = interpretado.indiceError
    const segmentos = segmentosConPosicion(anterior)
    const ajeno = indiceError !== undefined ? segmentos[indiceError] : undefined
    if (
      ajeno &&
      ajeno.texto !== '' &&
      esSegmentoValido(indiceError!, ajeno.texto) &&
      !segmentoTocado(ajeno, zona) &&
      (base.aviso === interpretado.motivo || base.aviso === motivoVeraz(crudoCampo, interpretado))
    ) {
      return { ...base, aviso: MENSAJE_PEGADO_ALTERA_SEGMENTOS }
    }
  }

  // TASK-UX-04E-FIX-14 (H-3): ningún segmento escrito y válido en su posición puede quedar partido con texto nuevo
  // entre sus trozos, venga la edición por la excepción del segmento que faltaba o por la parte incierta (FIX-08).
  if (!base.rechazada && base.valor !== anterior && parteSegmentoValido(anterior, crudoCampo, edicion, base.valor)) {
    return {
      valor: anterior,
      seleccionInicio: zona.inicio,
      seleccionFin: zona.fin,
      rechazada: true,
      aviso: mensajeDeIntegridad(anterior, edicion.insertado, edicion.eliminado, zona.inicio),
    }
  }

  // TASK-UX-04E-FIX-14 (H-2): en una inserción, cada corte automático de un tramo con texto nuevo debe ser FORZADO
  // (estar en todas las segmentaciones compatibles con los separadores). Si no, la máscara elegiría una de varias
  // lecturas («…-2026-11A» → «11-A» o «1-1A») y una edición posterior completaría el número sin aviso.
  if (!base.rechazada && base.valor !== anterior && cortesNoForzados(anterior, crudoCampo, edicion, base.valor)) {
    return {
      valor: anterior,
      seleccionInicio: zona.inicio,
      seleccionFin: zona.fin,
      rechazada: true,
      aviso: MENSAJE_SEGMENTACION_AMBIGUA,
    }
  }

  // TASK-UX-04E-FIX-13 (O-3): el separador que termina la inserción del segmento que faltaba («0501JR» + «-», o pegar
  // «0501-» delante de «JR») deja el cursor al inicio de un segmento ya escrito («JR»), que cambió de posición y por eso
  // `conSaltoSeparador` no lo reconoce. La tecla siguiente lo ampliaría («JJR», otro número completo): se protege.
  // Solo en las inserciones que antes de FIX-13 se rechazaban: las demás conservan exactamente su resultado.
  const posicionFinal = base.seleccionInicio
  if (
    porSegmentoFaltante &&
    !base.rechazada &&
    base.seleccionFin === posicionFinal &&
    ES_SEPARADOR.test(edicion.insertado[edicion.insertado.length - 1] ?? '') &&
    posicionFinal > 0 &&
    ES_SEPARADOR.test(base.valor[posicionFinal - 1]) &&
    !ES_SEPARADOR.test(base.valor[posicionFinal] ?? '-')
  ) {
    return { ...base, saltoSeparador: posicionFinal }
  }

  // TASK-UX-04E-FIX-06 (H-1): mientras el valor y el cursor sigan donde los dejó el salto (p. ej. tras rechazar una
  // tecla o tras otro separador tecleado), el segmento siguiente sigue protegido.
  const salto = opciones.saltoSeparador
  if (
    base.saltoSeparador === undefined &&
    salto !== undefined &&
    salto !== null &&
    base.valor === anterior &&
    base.seleccionInicio === salto &&
    base.seleccionFin === salto
  ) {
    return { ...base, saltoSeparador: salto }
  }
  return base
}

/**
 * TASK-UX-04E-FIX-07 (H-A, H-D): `resultado` de `editarNumeroExpediente` con `saltoSeparador` marcado siempre que
 * una edición aceptada deje el cursor al inicio de un segmento escrito que la edición no tocó: lo llevó allí la
 * máscara (un separador tecleado, Supr sobre un guion obligatorio, un pegado que termina en separador), no el
 * usuario. Antes solo lo marcaba el separador tecleado. Lo aplica el campo después de cada edición; se mantiene
 * aparte para que el resultado de `editarNumeroExpediente` no cambie para sus demás usos.
 */
export const conSaltoSeparador = (
  anterior: string,
  crudoCampo: string,
  cursor: number,
  opciones: OpcionesEdicionExpediente,
  resultado: ResultadoEdicionExpediente
): ResultadoEdicionExpediente => {
  if (resultado.rechazada || resultado.saltoSeparador !== undefined || resultado.seleccionInicio !== resultado.seleccionFin) {
    return resultado
  }
  const posicion = resultado.seleccionInicio
  if (posicion === 0 || !ES_SEPARADOR.test(resultado.valor[posicion - 1]) || ES_SEPARADOR.test(resultado.valor[posicion] ?? '-')) {
    return resultado
  }
  const edicion = detectarEdicionConSeleccion(anterior, crudoCampo, cursor, opciones.seleccion ?? null)
  const zona = { inicio: edicion.inicio, fin: edicion.inicio + edicion.eliminado.length, vacia: !edicion.eliminado }
  const indice = segmentosDelTexto(resultado.valor.slice(0, posicion)).length - 1
  const segmentoAnterior = segmentosConPosicion(anterior)[indice]
  const intacto =
    segmentoAnterior !== undefined &&
    segmentoAnterior.texto !== '' &&
    segmentoAnterior.texto === segmentosDelTexto(resultado.valor)[indice] &&
    !segmentoTocado(segmentoAnterior, zona)
  return intacto ? { ...resultado, saltoSeparador: posicion } : resultado
}

interface ZonaEdicion {
  /** Inicio de lo seleccionado o reemplazado (o punto de inserción) en el valor anterior. */
  inicio: number
  fin: number
  /** No se eliminó nada: inserción en el punto `inicio`. */
  vacia: boolean
  /** TASK-UX-04E-FIX-08: solo se borró el separador único entre dos segmentos escritos (unirlos). */
  uneSegmentos?: boolean
}

/**
 * TASK-UX-04E-FIX-07: el segmento es uno de los que el usuario está modificando. Con una inserción sin selección,
 * el segmento que contiene el punto de inserción (también en su borde: escribir al final o al principio de un
 * segmento es editarlo). Con una selección o un borrado, los segmentos que tienen caracteres seleccionados: un
 * segmento del que solo se seleccionó el separador que lo PRECEDE no se está editando (H-F: seleccionar el segundo
 * guion de «…-0--JR» y teclear «A» daría «AJR»). Sí se edita el que termina justo donde empieza la selección: lo
 * que se escribe queda pegado a él (seleccionar «-5» en «2122-5» y teclear «9» da «21229»).
 */
const segmentoTocado = (segmento: { inicio: number; fin: number }, zona: ZonaEdicion): boolean =>
  zona.vacia
    ? segmento.inicio <= zona.inicio && zona.inicio <= segmento.fin
    : (segmento.inicio < zona.fin && segmento.fin > zona.inicio) ||
      (segmento.fin === zona.inicio && segmento.inicio < zona.inicio) ||
      // TASK-UX-04E-FIX-08: borrar el único separador entre dos segmentos escritos es unirlos a propósito (la unión
      // exacta «0099-9-2026-…» → «00999-2026-…»): el de la derecha también se está editando.
      (zona.uneSegmentos === true && segmento.inicio === zona.fin && segmento.fin > segmento.inicio)

/**
 * TASK-UX-04E-FIX-07: regla general de integridad estructural. Una edición no puede alterar el contenido ni la
 * posición (índice) de los segmentos ESCRITOS que quedan fuera de la zona editada. Distingue:
 * 1. segmentos que el usuario modifica (`segmentoTocado`): pueden cambiar;
 * 2. segmentos escritos ajenos a la edición: deben quedar idénticos y en la misma posición;
 * 3. huecos (segmentos vacíos): se pueden rellenar.
 * No basta con que el resultado sea válido: «…-CI-101» o «…-0501-CI-JR» son válidos o parciales sin error y, sin
 * embargo, son otro expediente.
 *
 * La identidad de cada segmento ajeno no se deduce de su texto (lo insertado puede contener uno igual: «7----A» +
 * pegar «…-A-…»), sino de su lugar: los que están a la IZQUIERDA de la edición se cuentan desde el principio y los
 * de la DERECHA desde el final (lo insertado queda a su izquierda y no cambia esa cuenta). Contar desde el final
 * conserva a la vez su contenido, su separación y los huecos entre ellos; su índice desde el principio solo se
 * conserva si el número de segmentos no cambia.
 *
 * TASK-UX-04E-FIX-08 (F-1): antes, un solo segmento inválido (desbordado, «…-JRJRCI»; un texto sin separar;
 * «0099-9-2026-…» con un separador en mitad del secuencial; más de 7 segmentos) desactivaba la regla para TODO el
 * número. Ahora la excepción se limita a la parte incierta, desde el PRIMER segmento escrito inválido (`k`):
 * - un segmento ajeno anterior a `k` tiene posición cierta: conserva contenido e índice (como en una estructura sana);
 * - desde `k`, el índice de cada segmento depende de cómo se corrija el defecto (separar «JRCI» desplaza «01»; unir
 *   «0099-9» desplaza «2026» y lo que sigue). La edición puede cambiar el número de segmentos (desplazarlos todos
 *   por igual) solo si TODOS los segmentos ajenos a su derecha están en esa parte incierta y ninguno a su izquierda
 *   lo está: es decir, si es la reparación del defecto o algo anterior a él, nunca una edición posterior que mueva
 *   segmentos de posición cierta.
 * Así reparar el segmento defectuoso sigue siendo posible y nunca cambia en silencio un segmento ajeno (antes, con
 * «…-0501-JRJRCI», sustituir el guion previo al distrito por «A» daba «…-A0501-JRJRCI»).
 */
const segmentosAjenosAlterados = (
  anterior: string,
  zona: ZonaEdicion,
  valorNuevo: string,
  segmentoFaltanteInsertado = false
): boolean => {
  const antes = segmentosConPosicion(anterior)
  const despues = segmentosDelTexto(valorNuevo)
  // Los separadores finales no cuentan (la interpretación normaliza «2001--» al final).
  const sinFinalesVacios = (lista: string[]) => {
    let n = lista.length
    while (n > 0 && lista[n - 1] === '') n -= 1
    return n
  }
  const desplazamiento = sinFinalesVacios(despues) - sinFinalesVacios(antes.map((s) => s.texto))
  const invalido = antes.findIndex((s, i) => s.texto !== '' && !esPrefijoDeSegmento(i, s.texto))
  const primerInvalido = invalido === -1 ? Infinity : invalido
  const ajeno = (s: { texto: string; inicio: number; fin: number }) => s.texto !== '' && !segmentoTocado(s, zona)
  // El desplazamiento solo importa si hay segmentos ajenos a la derecha que desplazar (vaciar el último segmento,
  // «…-B-1» → «…-B-», acorta la cuenta sin mover nada).
  const ajenosDerecha = antes.some((s) => ajeno(s) && s.inicio >= zona.inicio)
  // TASK-UX-04E-FIX-13 (O-3): solo hay segmento faltante si alguno de los segmentos escritos de la derecha no podía
  // estar en su posición anterior («01» como especialidad): estaban desplazados. Si todos podían estar donde estaban
  // («…-0-0-JR»: «JR» es el órgano), insertar delante los movería de su sitio correcto.
  const faltante =
    segmentoFaltanteInsertado &&
    antes.some((s, i) => ajeno(s) && s.inicio >= zona.inicio && !esPrefijoDeSegmento(i, s.texto))
  return antes.some((s, i) => {
    if (!ajeno(s)) return false
    if (faltante) {
      // TASK-UX-04E-FIX-13 (O-3): al insertar un segmento que faltaba (ver `insertaSegmentoFaltante`), los segmentos
      // posteriores estaban todos desplazados aunque alguno pareciera válido en su posición errónea («JR» como
      // distrito, «CI» como órgano). Se exige que conserven su contenido: los de la izquierda, su índice; los de la
      // derecha, su lugar contado desde el final (se desplazan en bloque).
      return s.inicio < zona.inicio ? despues[i] !== s.texto : despues[i + desplazamiento] !== s.texto
    }
    if (s.inicio < zona.inicio) {
      // A la izquierda: mismo índice desde el principio; en la parte incierta, sin desplazar lo de la derecha.
      return despues[i] !== s.texto || (i >= primerInvalido && desplazamiento !== 0 && ajenosDerecha)
    }
    // A la derecha: mismo lugar contado desde el final; con posición cierta, además el mismo índice.
    return despues[i + desplazamiento] !== s.texto || (i < primerInvalido && desplazamiento !== 0)
  })
}

interface CaracterEditado {
  /** Posición en el valor anterior, o -1 si es nuevo. */
  origen: number
  /** Tramo (entre separadores) del texto editado. */
  tramo: number
  /** Segmento del valor resultante. */
  segmento: number
}

/**
 * TASK-UX-04E-FIX-14: procedencia de cada letra o dígito del texto editado, su tramo en ese texto y su segmento en el
 * valor resultante. Null si el texto editado no corresponde a la edición o la máscara no conservó los caracteres.
 */
const caracteresEditados = (
  anterior: string,
  crudo: string,
  edicion: { inicio: number; eliminado: string; insertado: string },
  valorNuevo: string
): CaracterEditado[] | null => {
  const finEliminado = edicion.inicio + edicion.eliminado.length
  const finInsertado = edicion.inicio + edicion.insertado.length
  if (
    crudo.slice(0, edicion.inicio) !== anterior.slice(0, edicion.inicio) ||
    crudo.slice(finInsertado) !== anterior.slice(finEliminado)
  ) {
    return null
  }
  const caracteres: CaracterEditado[] = []
  let tramo = 0
  for (let i = 0; i < crudo.length; i += 1) {
    if (ES_SEPARADOR.test(crudo[i])) {
      tramo += 1
      continue
    }
    const origen = i < edicion.inicio ? i : i < finInsertado ? -1 : i - finInsertado + finEliminado
    caracteres.push({ origen, tramo, segmento: -1 })
  }
  let segmento = 0
  let k = 0
  for (const c of valorNuevo) {
    if (ES_SEPARADOR.test(c)) segmento += 1
    else if (k < caracteres.length) caracteres[k++].segmento = segmento
    else return null
  }
  return k === caracteres.length ? caracteres : null
}

/**
 * TASK-UX-04E-FIX-14 (H-3): causa raíz. Las excepciones que permiten desplazar segmentos (la del segmento que faltaba,
 * FIX-13, y la parte incierta, FIX-08) valoraban si los segmentos AJENOS conservaban su contenido, pero no el segmento
 * tocado: una inserción dentro de un segmento escrito podía partirlo y meter texto nuevo entre sus trozos
 * («00999» + «-0501-» en 4 → «0099-0501-9-…»; «CI» + «JR-» en 1 → «CJR-I-…»), con lo que ese segmento y todos los
 * siguientes cambiaban de papel. Ahora, si el segmento era válido en su posición, sus caracteres no pueden acabar en
 * segmentos distintos con caracteres nuevos entre ellos. Un segmento inválido en su posición (el defecto que se
 * repara, FIX-08) o una concatenación (reparación literal, H-1) sí se pueden partir con lo que el usuario escribe.
 */
const parteSegmentoValido = (
  anterior: string,
  crudo: string,
  edicion: { inicio: number; eliminado: string; insertado: string },
  valorNuevo: string
): boolean => {
  if (!/[^\s\-_./\\,]/.test(edicion.insertado)) return false
  const finEliminado = edicion.inicio + edicion.eliminado.length
  const caracteres = caracteresEditados(anterior, crudo, edicion, valorNuevo)
  if (!caracteres) return false
  return segmentosConPosicion(anterior).some((s, i) => {
    if (s.texto === '' || !esPrefijoDeSegmento(i, s.texto)) return false
    if (!(edicion.inicio > s.inicio && finEliminado < s.fin)) return false
    const propios = caracteres.map((c, k) => k).filter((k) => caracteres[k].origen >= s.inicio && caracteres[k].origen < s.fin)
    if (propios.length < 2) return false
    const primero = propios[0]
    const ultimo = propios[propios.length - 1]
    if (caracteres[primero].segmento === caracteres[ultimo].segmento) return false
    return caracteres.slice(primero, ultimo + 1).some((c) => c.origen < 0)
  })
}

/**
 * TASK-UX-04E-FIX-14 (H-1): causa raíz. El valor del campo es solo texto: un separador que la máscara añade por su
 * cuenta es, en la edición siguiente, indistinguible de uno escrito por el usuario. FIX-12 permitía que la reparación
 * parcial de una concatenación materializara cortes automáticos entre sus caracteres («009992026-…» + «-» en 4 →
 * «0099-9202-6-…») mientras el número no quedara completo; después, una edición que no tocaba ese tramo («-01» al
 * final) completaba otro expediente sin aviso.
 * Solución: la procedencia se conserva en el propio texto. Cuando el usuario escribe un separador dentro de una
 * concatenación, solo se materializa lo que escribió: el resto del tramo queda junto, tal como estaba
 * («0099-92026-…»), y la validación indica que falta separar. Como las letras y dígitos de un tramo sin separar siguen
 * siendo «escritos juntos», la comprobación de caracteres escritos (FIX-09/FIX-12), que se aplica en TODA edición, impide
 * que una edición posterior los reparta. Si incluso así el número quedara completo, se rechaza.
 * Devuelve el resultado literal, 'completaria' o null (la edición no repara una concatenación con cortes automáticos).
 */
const reparacionLiteral = (
  anterior: string,
  crudo: string,
  edicion: { inicio: number; eliminado: string; insertado: string },
  valorNuevo: string
): ResultadoEdicionExpediente | 'completaria' | null => {
  if (!CONTIENE_SEPARADOR.test(edicion.insertado)) return null
  const finEliminado = edicion.inicio + edicion.eliminado.length
  const concatenacion = segmentosConPosicion(anterior).find(
    (s) => s.texto !== '' && !puedeSerAlgunSegmento(s.texto) && edicion.inicio > s.inicio && finEliminado < s.fin
  )
  if (!concatenacion) return null
  const caracteres = caracteresEditados(anterior, crudo, edicion, valorNuevo)
  if (!caracteres) return null
  const deLaConcatenacion = (c: CaracterEditado) => c.origen >= concatenacion.inicio && c.origen < concatenacion.fin
  const tramos = new Set(caracteres.filter(deLaConcatenacion).map((c) => c.tramo))
  const hayCorteAutomatico = caracteres.some(
    (c, k) => k > 0 && tramos.has(c.tramo) && caracteres[k - 1].tramo === c.tramo && caracteres[k - 1].segmento !== c.segmento
  )
  if (!hayCorteAutomatico) return null
  const literal = crudo
    .split('')
    .map((c) => {
      if (ES_SEPARADOR.test(c)) return '-'
      const mayuscula = c.toUpperCase()
      return mayuscula.length === 1 ? mayuscula : c
    })
    .join('')
  if (interpretarVoraz(literal).estado === 'completo') return 'completaria'
  const posicion = edicion.inicio + edicion.insertado.length
  return { valor: literal, seleccionInicio: posicion, seleccionFin: posicion, rechazada: false }
}

/**
 * TASK-UX-04E-FIX-14 (H-2): una inserción deja un corte automático no forzado en un tramo con texto nuevo: hay otra
 * segmentación compatible con los separadores escritos sin ese corte. Si el resultado es inválido se examina lo
 * interpretado hasta el error.
 * TASK-UX-04E-FIX-15: se aplica a TODA inserción, también a una sola tecla al final del texto. FIX-14 la eximía
 * («el guion automático aparece junto al cursor»), pero ese guion queda en el valor y, desde ese momento, es
 * indistinguible de uno escrito por el usuario: teclear «00999-2026-11A» daba «00999-2026-11-A» (y, al seguir,
 * «…-11-A2B-JR-CI-01» completo y válido) aunque «1-1A» es otra lectura válida, mientras que pegar el mismo texto se
 * rechazaba. Ahora la tecla y el pegado siguen la misma regla: el guion automático solo se inserta si el corte está en
 * todas las segmentaciones compatibles («2026» + «0», «…-1» + «A», «CI» + «0»); si no, se pide el separador.
 */
const cortesNoForzados = (
  anterior: string,
  crudo: string,
  edicion: { inicio: number; eliminado: string; insertado: string },
  valorNuevo: string
): boolean => {
  if (!edicion.insertado) return false
  // El reemplazo de una selección formada solo por separadores (FIX-06, H-3) se aplica como una inserción en el hueco
  // mediante una llamada interna al núcleo (`editarNumeroExpedienteNucleo`), que ya hizo esta comprobación sobre ese texto.
  if (edicion.eliminado.length >= 2 && edicion.eliminado.split('').every((c) => ES_SEPARADOR.test(c))) return false
  const caracteres = caracteresEditados(anterior, crudo, edicion, valorNuevo)
  if (!caracteres) return false
  const tramosNuevos = new Set(caracteres.filter((c) => c.origen < 0).map((c) => c.tramo))
  const interpretado = interpretarVoraz(valorNuevo)
  const completo = interpretado.estado === 'completo'
  // Letras y dígitos interpretados (sin error) del valor nuevo, y el mismo prefijo del texto editado.
  let analizados = caracteres.length
  if (interpretado.estado === 'invalido') {
    analizados = valorNuevo.slice(0, interpretado.posicionError ?? 0).split('').filter((c) => !ES_SEPARADOR.test(c)).length
  }
  const cortes = caracteres
    .map((c, k) => k)
    .filter(
      (k) =>
        k > 0 &&
        k < analizados &&
        tramosNuevos.has(caracteres[k].tramo) &&
        caracteres[k - 1].tramo === caracteres[k].tramo &&
        caracteres[k - 1].segmento !== caracteres[k].segmento
    )
  if (cortes.length === 0) return false
  let texto = ''
  let vistos = 0
  for (const c of crudo) {
    if (!ES_SEPARADOR.test(c)) {
      if (vistos === analizados) break
      vistos += 1
    }
    texto += c
  }
  const opciones = segmentacionesCompatibles(texto, completo)
  // TASK-UX-04E-FIX-16 (M-1): sin ninguna lectura compatible (o con huecos) esta regla NO DECIDE: no rechaza, pero
  // eso no significa que el corte sea forzado. El guion queda como automático (procedencia «A») y R-R y R-F lo vuelven
  // a comprobar, sobre el texto entero, en cada edición posterior (ver «Procedencia de los separadores»).
  if (!opciones || opciones.length === 0) return false
  return cortes.some((k) => opciones.some((o) => !o.includes(k)))
}

/**
 * TASK-UX-04E-FIX-13 (O-3): la edición inserta, con separadores escritos por el usuario, un segmento que faltaba
 * («00999-2026-0-JR-CI-01» + «0501-» en 13, o «0501» y después «-» o «Separar segmento»). Solo si:
 * - lo insertado contiene un separador y no se borra ninguna letra ni dígito;
 * - el valor anterior era inválido (hay un defecto que reparar);
 * - la interpretación no añade ni quita ningún separador: cada límite del resultado es uno que escribió el usuario
 *   (no hay ningún corte automático, de modo que nada se redistribuye);
 * - el resultado tiene más segmentos que antes, como mucho 7, sin huecos, y cada uno es válido en su posición (el
 *   último puede estar a medio escribir): la inserción deja una estructura sana;
 * - cada segmento del resultado es solo texto nuevo o solo caracteres de UN segmento escrito: lo nuevo no se pega a
 *   un segmento escrito («J» + «0-» + «R» daría «J0-R») y un segmento escrito solo se parte en el punto de inserción
 *   («0501JR» + «-» → «0501-JR»).
 * Además, `segmentosAjenosAlterados` exige que algún segmento escrito de la derecha no pudiera estar en su posición.
 */
const insertaSegmentoFaltante = (
  anterior: string,
  crudo: string,
  edicion: { inicio: number; eliminado: string; insertado: string },
  valorNuevo: string
): boolean => {
  if (!CONTIENE_SEPARADOR.test(edicion.insertado) || /[^\s\-_./\\,]/.test(edicion.eliminado)) return false
  if (interpretarVoraz(anterior).estado !== 'invalido') return false
  const finEliminado = edicion.inicio + edicion.eliminado.length
  // TASK-UX-04E-FIX-14 (H-3): dentro de un segmento escrito solo se puede insertar un separador (partirlo donde está el
  // cursor, «0501JR» + «-»). Meter un segmento nuevo entre dos trozos de un segmento escrito («00999» + «-0501-» en 4 →
  // «0099-0501-9-…») cambia ese segmento y el papel de todos los siguientes: no es insertar el que faltaba.
  const dentroDeUnSegmento =
    edicion.eliminado === '' &&
    edicion.inicio > 0 &&
    !ES_SEPARADOR.test(anterior[edicion.inicio - 1]) &&
    edicion.inicio < anterior.length &&
    !ES_SEPARADOR.test(anterior[edicion.inicio])
  if (dentroDeUnSegmento && /[^\s\-_./\\,]/.test(edicion.insertado)) return false
  const finInsertado = edicion.inicio + edicion.insertado.length
  if (
    crudo.slice(0, edicion.inicio) !== anterior.slice(0, edicion.inicio) ||
    crudo.slice(finInsertado) !== anterior.slice(finEliminado)
  ) {
    return false
  }
  // Origen de los caracteres de cada segmento del texto editado: «n» (nuevo) o el índice del segmento anterior.
  const segmentoAnteriorEn = (posicion: number) => segmentosDelTexto(anterior.slice(0, posicion)).length - 1
  const origenes: Set<string>[] = [new Set()]
  for (let i = 0; i < crudo.length; i += 1) {
    if (ES_SEPARADOR.test(crudo[i])) origenes.push(new Set())
    else {
      const origen =
        i < edicion.inicio ? `${segmentoAnteriorEn(i)}` : i < finInsertado ? 'n' : `${segmentoAnteriorEn(i - finInsertado + finEliminado)}`
      origenes[origenes.length - 1].add(origen)
    }
  }
  if (origenes.some((o) => o.size > 1)) return false
  const sinFinalesVacios = (lista: string[]) => {
    const copia = [...lista]
    while (copia.length > 0 && copia[copia.length - 1] === '') copia.pop()
    return copia
  }
  const escritos = sinFinalesVacios(segmentosDelTexto(crudo))
  const resultado = sinFinalesVacios(segmentosDelTexto(valorNuevo))
  if (escritos.join('-') !== resultado.join('-')) return false
  if (resultado.length > SEGMENTOS_EXPEDIENTE.length) return false
  if (resultado.length <= sinFinalesVacios(segmentosDelTexto(anterior)).length) return false
  const ultimo = resultado.length - 1
  return resultado.every((s, i) => (i === ultimo ? s !== '' && esPrefijoDeSegmento(i, s) : esSegmentoValido(i, s)))
}

/**
 * TASK-UX-04E-FIX-09 (R-1): comprobación por IDENTIDAD de los caracteres ya escritos, válida tenga o no el número
 * segmentos inválidos. La máscara conserva el orden de los caracteres que no son separadores (solo añade, quita o
 * cambia separadores y pasa a mayúsculas), de modo que cada uno del valor nuevo se corresponde con uno del texto
 * editado y, por tanto, con su origen: un carácter que ya estaba escrito o uno nuevo.
 * Para cada par de caracteres ya escritos que siguen siendo consecutivos entre los conservados:
 * - 'parte': estaban en el mismo segmento, que es una unidad escrita (ver `esUnidadEscrita`), y acaban en segmentos
 *   distintos sin que el usuario haya escrito un separador entre ellos. Es el separador automático que reparte un
 *   segmento escrito («2026» con «0» delante → «0202-6»: el «6» deja de estar con «202»). Partir así una
 *   concatenación es su reparación y se permite.
 * - 'une': estaban en segmentos distintos y acaban en el mismo sin que el usuario haya borrado todos los
 *   separadores que había entre ellos.
 * Lo que el usuario escribe o pega con separadores, o los separadores que borra, son ediciones deliberadas y se
 * respetan. Si la correspondencia de caracteres no es exacta, no se puede afirmar nada y no se rechaza (la regla
 * general por segmentos sigue aplicándose).
 */
const caracteresRedistribuidos = (
  anterior: string,
  crudo: string,
  edicion: { inicio: number; eliminado: string; insertado: string },
  valorNuevo: string
): 'parte' | 'delante' | 'une' | 'concatenacion' | 'redistribucion' | null => {
  const finEliminado = edicion.inicio + edicion.eliminado.length
  const finInsertado = edicion.inicio + edicion.insertado.length
  if (
    crudo.slice(0, edicion.inicio) !== anterior.slice(0, edicion.inicio) ||
    crudo.slice(finInsertado) !== anterior.slice(finEliminado)
  ) {
    return null
  }
  // Origen de cada carácter no separador del texto editado: índice en `anterior`, o -1 si es nuevo.
  const origenes: number[] = []
  for (let i = 0; i < crudo.length; i += 1) {
    if (ES_SEPARADOR.test(crudo[i])) continue
    if (i < edicion.inicio) origenes.push(i)
    else if (i < finInsertado) origenes.push(-1)
    else origenes.push(i - finInsertado + finEliminado)
  }
  // Segmento de cada carácter no separador del valor nuevo.
  const segmentoNuevo: number[] = []
  let segmento = 0
  for (const c of valorNuevo) {
    if (ES_SEPARADOR.test(c)) segmento += 1
    else segmentoNuevo.push(segmento)
  }
  if (segmentoNuevo.length !== origenes.length) return null
  // Segmento de cada posición de `anterior`.
  const segmentoAnterior: number[] = []
  segmento = 0
  for (const c of anterior) {
    if (ES_SEPARADOR.test(c)) segmento += 1
    segmentoAnterior.push(segmento)
  }
  const insertaSeparador = CONTIENE_SEPARADOR.test(edicion.insertado)
  // TASK-UX-04E-FIX-10 (H-1): ¿pueden separarse automáticamente dos caracteres contiguos, `x` e `y`, de un mismo
  // segmento escrito? FIX-09 lo permitía en todo segmento inválido EN SU POSICIÓN, también en uno desplazado, que se
  // repartía en silencio («00999-2026-0501-…» + «A» en 12 → «…-0-A501-…»: «0501», en el lugar del incidente, es el
  // distrito). La posición que ocupa un segmento no decide si sus caracteres se escribieron juntos. Por eso:
  // - Un texto que puede ser un segmento en alguna posición es una unidad escrita: no se reparte. Esto vale también
  //   si está desplazado a la izquierda (falta un segmento antes) o a la derecha (sobra uno antes).
  // - Solo se exime al texto que no puede ser ningún segmento: una concatenación o un desborde, como
  //   «00999202600501JRCI01». Partirlo es precisamente su reparación paso a paso.
  // - También se exime al texto que no puede ser ningún segmento desde su posición en adelante, pero solo en el
  //   corte entre una letra y un dígito, que el tipo de cada carácter impone, y si el texto son letras seguidas de
  //   dígitos. Ejemplo: «JRCI01» en el lugar del órgano, al separar «JR», deja «CI» y «01».
  const textosAnteriores = segmentosDelTexto(anterior)
  const puedeSerSegmento = (texto: string, desde: number) =>
    SEGMENTOS_EXPEDIENTE.some((_, posicion) => posicion >= desde && esPrefijoDeSegmento(posicion, texto))
  const tipo = (c: string) => (ES_DIGITO.test(c) ? 'digito' : ES_LETRA.test(c.toUpperCase()) ? 'letra' : 'otro')
  const esUnidadEscrita = (indice: number, x: string, y: string) => {
    const texto = textosAnteriores[indice]
    if (texto === '' || !puedeSerSegmento(texto, 0)) return false
    if (puedeSerSegmento(texto, indice)) return true
    // TASK-UX-04E-FIX-11: solo un resto formado por letras seguidas de dígitos («CI01», «JRCI01»: órgano o
    // especialidad pegados al juzgado) es una concatenación. Cualquier otro texto que no cabe desde su posición es un
    // segmento desplazado a la derecha («0501» o «1A2B» en el lugar del órgano): es una unidad escrita, también
    // frente al corte entre letra y dígito.
    if (!/^[A-Z]+[0-9]+$/.test(texto)) return true
    return tipo(x) === tipo(y)
  }
  // TASK-UX-04E-FIX-12 (D-2): la exención anterior para el texto que no puede ser ningún segmento (concatenación o
  // desborde, «20260501», «4444202644ABAB44», «1050A2B») permitía que CUALQUIER edición lo repartiera de nuevo en
  // silencio: una letra o un dígito escrito, un pegado sin separadores o un borrado hacían que la interpretación
  // decidiera por su cuenta dónde termina cada segmento («00999-20260501-…» + «A» en 11 → «…-2026-0-A501-…»,
  // completo y válido). Repartir una concatenación solo es su reparación cuando el usuario escribe un separador
  // DENTRO de ella (tecla, pegado con separador o «Separar segmento»): ese separador expresa dónde termina un
  // segmento. Con cualquier otra edición, sus caracteres escritos no pueden quedar en segmentos distintos.
  // Aun así, ese separador solo fija UNA frontera: si la interpretación añadiera otras dentro de la concatenación y
  // con ello completara el número, la máscara habría decidido el resto en silencio («44442026-…» + «0-» en 3 →
  // «4440-4202-6-…», completo). Por eso la reparación no puede terminar en un número completo mediante cortes que el
  // usuario no escribió: el paso que lo completa debe llevar sus propios separadores.
  const segmentosAnteriores = segmentosConPosicion(anterior)
  const esConcatenacion = (indice: number) => {
    const texto = textosAnteriores[indice]
    return texto !== '' && !puedeSerSegmento(texto, 0)
  }
  const reparaConcatenacion = (indice: number) => {
    const concatenacion = segmentosAnteriores[indice]
    return (
      insertaSeparador &&
      !!concatenacion &&
      edicion.inicio > concatenacion.inicio &&
      finEliminado < concatenacion.fin &&
      !NUMERO_EXPEDIENTE_REGEX.test(valorNuevo)
    )
  }
  const concatenacionSinReparar = (indice: number) => esConcatenacion(indice) && !reparaConcatenacion(indice)
  let previo = -1
  for (let k = 0; k < origenes.length; k += 1) {
    if (origenes[k] < 0) continue
    if (previo >= 0) {
      const a = origenes[previo]
      const b = origenes[k]
      const juntosAntes = segmentoAnterior[a] === segmentoAnterior[b]
      const juntosDespues = segmentoNuevo[previo] === segmentoNuevo[k]
      // Entre a y b solo puede haber texto del usuario si la edición está entre ellos.
      const edicionEntre = a < edicion.inicio && b >= finEliminado
      if (juntosAntes && !juntosDespues && !(edicionEntre && insertaSeparador)) {
        if (concatenacionSinReparar(segmentoAnterior[a])) return 'concatenacion'
        if (esUnidadEscrita(segmentoAnterior[a], anterior[a], anterior[b])) return 'parte'
      }
      if (!juntosAntes && juntosDespues) {
        const separadoresEntre = [...anterior.slice(a + 1, b)].filter((c) => ES_SEPARADOR.test(c)).length
        const separadoresBorrados = [...anterior.slice(Math.max(a + 1, edicion.inicio), Math.min(b, finEliminado))].filter(
          (c) => ES_SEPARADOR.test(c)
        ).length
        if (separadoresBorrados < separadoresEntre) return 'une'
      }
    }
    previo = k
  }

  // TASK-UX-04E-FIX-11 (D-1): la comprobación anterior solo compara pares de caracteres ya escritos. Cuando lo nuevo
  // (un pegado, el reemplazo de una selección o una tecla) queda delante de caracteres ya escritos, sin separador
  // entre ellos, el separador automático podía cortar dentro de ese tramo y repartir lo escrito: «00999-2026-0501-…»
  // + pegar «0A» en 11 → «…-0-A0501-…»; seleccionar «202» y pegar «2026» → «…-2026-6-0501-…».
  // Se examina cada corte automático: dos caracteres seguidos del texto editado, sin separador entre ellos, que
  // acaban en segmentos distintos. Si en ese mismo tramo quedan caracteres ya escritos a la derecha del corte, la
  // máscara está decidiendo dónde termina un segmento dentro de lo escrito. Solo se admite en tres casos:
  // - A la izquierda del corte, en el mismo tramo, hay un carácter ya escrito de OTRO segmento, y entre ambos
  //   caracteres escritos no hay más cortes que fronteras había entre sus segmentos. El corte devuelve una frontera
  //   que ya existía; un corte de más crearía un segmento nuevo entre dos escritos («2026» + «1A» + «501» →
  //   «2026-1-A501»).
  // - El corte repone, delante de lo que queda de un segmento escrito, el separador que esta misma edición borró.
  // - El segmento escrito no es una unidad (concatenación o desborde, ver `esUnidadEscrita`). Desde FIX-12, una
  //   concatenación solo se exime si la edición escribe un separador dentro de ella (ver `concatenacionSinReparar`).
  const grupo: number[] = []
  const caracter: string[] = []
  let tramo = 0
  for (const c of crudo) {
    if (ES_SEPARADOR.test(c)) tramo += 1
    else {
      grupo.push(tramo)
      caracter.push(c)
    }
  }
  const esCorte = (k: number) => grupo[k] === grupo[k - 1] && segmentoNuevo[k] !== segmentoNuevo[k - 1]
  for (let k = 1; k < origenes.length; k += 1) {
    if (!esCorte(k)) continue
    let derecha = k
    while (derecha < origenes.length && grupo[derecha] === grupo[k] && origenes[derecha] < 0) derecha += 1
    if (derecha === origenes.length || grupo[derecha] !== grupo[k]) continue
    let izquierda = k - 1
    while (izquierda >= 0 && grupo[izquierda] === grupo[k] && origenes[izquierda] < 0) izquierda -= 1
    const b = origenes[derecha]
    const escritoIzquierda = izquierda >= 0 && grupo[izquierda] === grupo[k]
    if (escritoIzquierda) {
      const fronteras = segmentoAnterior[b] - segmentoAnterior[origenes[izquierda]]
      let cortes = 0
      for (let j = izquierda + 1; j <= derecha; j += 1) if (esCorte(j)) cortes += 1
      if (fronteras > 0 && cortes <= fronteras) continue
    }
    // El corte queda justo delante del primer carácter que sobrevive de un segmento escrito, y esta misma edición
    // borró el separador que abría ese segmento (seleccionar «2024-» o «2024-1» y pegar «2026»): la máscara repone
    // esa frontera y cada carácter escrito sigue en su segmento.
    let separadorPrevio = b - 1
    while (separadorPrevio >= 0 && !ES_SEPARADOR.test(anterior[separadorPrevio])) separadorPrevio -= 1
    const reponeSeparador = derecha === k && b === finEliminado && separadorPrevio >= edicion.inicio
    if (reponeSeparador) continue
    if (concatenacionSinReparar(segmentoAnterior[b])) return 'concatenacion'
    if (esUnidadEscrita(segmentoAnterior[b], caracter[k - 1], caracter[k])) {
      return escritoIzquierda && segmentoAnterior[origenes[izquierda]] === segmentoAnterior[b] ? 'parte' : 'delante'
    }
  }

  // TASK-UX-04E-FIX-13 (O-1, O-4): el bucle anterior solo examina un corte automático si a su DERECHA, en el mismo
  // tramo, queda un carácter ya escrito. Un corte cuyo lado derecho es solo texto nuevo (seguido de un separador o del
  // final del tramo) no se examinaba y, como la regla de FIX-02 contra el desplazamiento solo se aplica cuando el valor
  // anterior era válido, la máscara repartía en silencio lo escrito y lo nuevo en medio del texto:
  // - O-1: «00999-20260501-…» con «0» [10,11) reemplazado por «0-» → «…-2026-0-501-…» (el usuario escribió un solo
  //   separador; el corte «2026|0» lo decidió la máscara dentro de la concatenación);
  // - O-4: «00999-2026-0501-…» [7,10) + «2026» → «…-2202-6-0501-…»; «2024-15-1A2B-…» + «0501» en 7 → «…-1505-01-…».
  // Regla: en una inserción en medio del texto (quedan caracteres escritos detrás) que no reemplaza el valor completo,
  // cada corte automático de un tramo que contiene texto nuevo debe separar segmentos que sean, cada uno, solo texto
  // nuevo o solo lo que queda de UN segmento escrito (entero: ninguno de sus caracteres supervivientes acaba en otro
  // segmento). Un segmento que mezcla lo escrito con lo nuevo, o que se lleva solo una parte de un segmento escrito,
  // significa que la máscara decidió por su cuenta dónde termina cada uno. Siguen permitidos, p. ej., escribir el
  // incidente tras el año completo («2026» + «0» → «2026-0») o reemplazar «2024-1» por «2026» delante de «5».
  // La única excepción es la de FIX-12: la reparación parcial (sin completar el número) de una concatenación en la
  // que el usuario escribe un separador dentro de ella; el paso que completa el número debe llevar sus separadores.
  if (!edicion.insertado || (edicion.inicio === 0 && finEliminado === anterior.length)) return null
  if (!origenes.some((o) => o >= finEliminado)) return null
  const tramosConNuevos = new Set(grupo.filter((_, k) => origenes[k] < 0))
  /** Segmentos nuevos en los que acaban los caracteres supervivientes de cada segmento anterior. */
  const destinos = new Map<number, Set<number>>()
  origenes.forEach((o, k) => {
    if (o < 0) return
    const j = segmentoAnterior[o]
    if (!destinos.has(j)) destinos.set(j, new Set())
    destinos.get(j)!.add(segmentoNuevo[k])
  })
  /**
   * Clase de un segmento nuevo: 'nuevo' (solo texto nuevo), 'escrito' (solo lo que queda de un segmento escrito, entero)
   * o 'mixto', con los segmentos anteriores de sus caracteres escritos.
   */
  const clase = (s: number): { tipo: 'nuevo' | 'escrito' | 'mixto'; anteriores: number[] } => {
    const ks = segmentoNuevo.map((x, k) => (x === s ? k : -1)).filter((k) => k >= 0)
    const escritos = ks.filter((k) => origenes[k] >= 0).map((k) => segmentoAnterior[origenes[k]])
    if (escritos.length === 0) return { tipo: 'nuevo', anteriores: [] }
    const unico = escritos.every((j) => j === escritos[0])
    const entero = escritos.length === ks.length && unico && destinos.get(escritos[0])!.size === 1
    return { tipo: entero ? 'escrito' : 'mixto', anteriores: [...new Set(escritos)] }
  }
  // Un lado mixto solo es un reparto de la máscara si el otro lado no es un segmento escrito entero: si lo es, el corte
  // repone la frontera que ya existía delante o detrás de él (seleccionar «6-» en «2026-0» y escribir «7» da «2027-0»).
  const involucrados = new Set<number>()
  for (let k = 1; k < origenes.length; k += 1) {
    if (!esCorte(k) || !tramosConNuevos.has(grupo[k])) continue
    const izquierda = clase(segmentoNuevo[k - 1])
    const derecha = clase(segmentoNuevo[k])
    if (izquierda.tipo === 'mixto' && derecha.tipo !== 'escrito') izquierda.anteriores.forEach((j) => involucrados.add(j))
    if (derecha.tipo === 'mixto' && izquierda.tipo !== 'escrito') derecha.anteriores.forEach((j) => involucrados.add(j))
  }
  if (involucrados.size === 0) return null
  const lista = [...involucrados]
  if (lista.every((j) => esConcatenacion(j) && reparaConcatenacion(j))) return null
  return lista.some(esConcatenacion) ? 'concatenacion' : 'redistribucion'
}

/** TASK-UX-04E-FIX-07: motivo del rechazo por la regla general, según la operación. */
const mensajeDeIntegridad = (anterior: string, insertado: string, eliminado: string, inicio: number): string => {
  if (!insertado) return MENSAJE_BORRADO_ALTERA_SEGMENTOS
  if (eliminado) return MENSAJE_REEMPLAZO_UNE_SEGMENTOS
  if (insertado.length === 1 && ES_SEPARADOR.test(insertado)) return MENSAJE_SEPARADOR_ALTERA_SEGMENTOS
  if (insertado.length === 1) return MENSAJE_ESCRITURA_ALTERA_SEGMENTOS
  return enHuecoDeSegmento(anterior, inicio) ? MENSAJE_PEGADO_INVADE_SEGMENTOS : MENSAJE_PEGADO_ALTERA_SEGMENTOS
}

const editarNumeroExpedienteBase = (
  anterior: string,
  crudoCampo: string,
  cursor: number,
  { suprimir = false, seleccion = null, saltoSeparador = null }: OpcionesEdicionExpediente
): ResultadoEdicionExpediente => {
  // TASK-UX-04E-FIX-01 (H4): con la selección real previa, un rechazo restaura exactamente lo seleccionado.
  let crudo = crudoCampo
  let edicion = detectarEdicionConSeleccion(anterior, crudo, cursor, seleccion)
  const finEliminadoPrevio = edicion.inicio + edicion.eliminado.length
  const hayContenidoDespues = anterior
    .slice(finEliminadoPrevio)
    .split('')
    .some((c) => !ES_SEPARADOR.test(c))
  const quedarse = (posicion: number): ResultadoEdicionExpediente => ({
    valor: anterior,
    seleccionInicio: posicion,
    seleccionFin: posicion,
    rechazada: false,
  })

  // TASK-UX-04E-FIX-06 (H-1): tras un separador tecleado que pasó sobre el existente hasta un segmento ya escrito
  // (`saltoSeparador`), un carácter escrito en esa posición ampliaría ese segmento: en «…-JR--01», teclear «CI-1»
  // convertía el juzgado «01» en «101», otro expediente completo, sin aviso; el pegado equivalente se rechaza desde
  // FIX-05. Se rechaza también la tecla. Si el usuario sitúa el cursor allí deliberadamente (ratón, flechas), el
  // campo deja de enviar `saltoSeparador` y la edición del segmento se trata como siempre.
  // TASK-UX-04E-FIX-07 (H-C): también un pegado o una confirmación de IME de varios caracteres que empiece por una
  // letra o un dígito (antes solo una tecla: pegar «CI» tras «JR-» daba «…-JR-CICI-01»).
  if (
    saltoSeparador !== null &&
    !edicion.eliminado &&
    edicion.insertado.length >= 1 &&
    !ES_SEPARADOR.test(edicion.insertado[0]) &&
    edicion.inicio === saltoSeparador &&
    edicion.inicio > 0 &&
    ES_SEPARADOR.test(anterior[edicion.inicio - 1]) &&
    !ES_SEPARADOR.test(anterior[edicion.inicio] ?? '-')
  ) {
    return {
      valor: anterior,
      seleccionInicio: edicion.inicio,
      seleccionFin: edicion.inicio,
      rechazada: true,
      aviso: MENSAJE_SEGMENTO_YA_ESCRITO,
    }
  }

  // TASK-UX-04E-FIX-06 (H-3): una selección formada solo por separadores (dos o más: contiene un hueco) con
  // contenido detrás. Borrarla unía los segmentos de ambos lados y desplazaba todos los posteriores («00999--0-…» →
  // «009990-…»). Se trata como los guiones obligatorios: el borrado deja el valor y sitúa el cursor en el hueco; un
  // reemplazo se escribe en el hueco (como si se tecleara o pegara allí, con las mismas protecciones) y los
  // separadores se conservan. Si eso se rechaza, se restaura la selección.
  if (
    edicion.eliminado.length >= 2 &&
    hayContenidoDespues &&
    edicion.eliminado.split('').every((c) => ES_SEPARADOR.test(c))
  ) {
    let hueco = edicion.inicio + 1
    for (let q = edicion.inicio; q <= finEliminadoPrevio; q += 1) {
      if (enHuecoDeSegmento(anterior, q)) {
        hueco = q
        break
      }
    }
    if (!edicion.insertado) return quedarse(hueco)
    const enHueco = editarNumeroExpedienteNucleo(
      anterior,
      anterior.slice(0, hueco) + edicion.insertado + anterior.slice(hueco),
      hueco + edicion.insertado.length
    )
    if (!enHueco.rechazada) return enHueco
    return { ...enHueco, seleccionInicio: edicion.inicio, seleccionFin: finEliminadoPrevio }
  }

  // TASK-UX-04E-FIX-02 (H-01): reglas que conservan la estructura de segmentos al editar en medio del texto.
  if (!edicion.insertado && edicion.eliminado && hayContenidoDespues) {
    const significativos = edicion.eliminado.split('').filter((c) => !ES_SEPARADOR.test(c)).length
    if (significativos > 0 && significativos < edicion.eliminado.length) {
      // Borrado de uno o varios segmentos junto con sus separadores (p. ej. «00999-» o «0-»): se borran sus letras
      // y dígitos pero se conservan los separadores, de modo que el hueco queda marcado («-2026-…», «2026--0501»)
      // y los segmentos posteriores no cambian de posición. Sin esto, «2026» pasaba a leerse como secuencial y ya
      // no se podía reescribir el secuencial. El cursor queda donde estaba el primer carácter borrado.
      const conservados = edicion.eliminado.replace(/[^\s\-_./\\,]/g, '').replace(/./g, '-')
      const separadoresAntes = edicion.eliminado.search(/[^\s\-_./\\,]/)
      const texto = anterior.slice(0, edicion.inicio) + conservados + anterior.slice(finEliminadoPrevio)
      const valor = interpretarVoraz(texto).valor
      const posicion = posicionCursorTrasMascara(texto, edicion.inicio + separadoresAntes, valor)
      return { valor, seleccionInicio: posicion, seleccionFin: posicion, rechazada: false }
    }
    // Un único separador que marca un segmento vacío (el inicial, o uno junto a otro separador en «--»): borrarlo
    // haría que los segmentos posteriores se leyeran como el segmento vacío. Como con un guion obligatorio, solo se
    // mueve el cursor sobre él en la dirección del borrado.
    if (
      edicion.eliminado.length === 1 &&
      significativos === 0 &&
      (edicion.inicio === 0 ||
        ES_SEPARADOR.test(anterior[edicion.inicio - 1] ?? '') ||
        ES_SEPARADOR.test(anterior[edicion.inicio + 1] ?? ''))
    ) {
      return quedarse(suprimir ? edicion.inicio + 1 : edicion.inicio)
    }
    // Un único separador entre dos segmentos con contenido (TASK-UX-04E-FIX-04 y FIX-05, H-01). Borrarlo une los
    // dos segmentos y desplaza los posteriores: en «00999-2026-0-…», Retroceso tras el primer guion dejaba
    // «009992026-0-…» y, al seguir borrando, «2026-0-…» pasaba a leerse como secuencial. Por eso el separador se
    // trata como un guion obligatorio (el valor no cambia y el cursor pasa sobre él), tanto en números completos
    // como parciales: la antigua excepción de TASK-UX-03C (borrar el guion de «00999-2026» y unir el año al
    // secuencial) se eliminó en FIX-05. Solo se borra cuando se cumplen TODAS estas condiciones, pensadas para
    // corregir un segmento partido por un separador sobrante («0099-9-2026-…» → «00999-2026-…»):
    // - el segmento de la derecha NO es por sí solo un valor válido en su posición («2026» es un año, «JR» un
    //   órgano: entonces el separador es obligatorio);
    // - la unión es exacta (la interpretación no vuelve a partir el texto en otro lugar: «202»+«12» no se lee como
    //   «2021»-«2») y el resultado no es inválido;
    // - el primer error del número está en el segmento de la derecha, y
    // - el segmento siguiente es inválido en su posición y válido una posición antes («2026» no es un incidente
    //   pero sí un año), es decir, parece desplazado por el separador sobrante.
    // Son indicios, no una demostración. Limitación conocida (auditoría de FIX-05, H-2, pendiente): si el trozo
    // partido está a la IZQUIERDA y el de la derecha es inválido por otro motivo («…-J-R-CI-01»: la «R» es válida
    // como especialidad y la unión deja «…-J-RCI-01»), la unión puede formar otro número válido. El campo no deja
    // escribir ni pegar esos valores; solo podrían llegar desde fuera. Por la misma regla, un separador sobrante
    // dentro de un segmento casi nunca se puede borrar (H-5, pendiente): se corrige seleccionando el tramo y
    // escribiéndolo de nuevo.
    if (edicion.eliminado.length === 1 && significativos === 0 && edicion.inicio > 0) {
      const segmentosAntes = segmentosDelTexto(anterior)
      const indiceDerecho = segmentosDelTexto(anterior.slice(0, edicion.inicio + 1)).length - 1
      const derechoEsSegmentoValido = esSegmentoValido(indiceDerecho, segmentosAntes[indiceDerecho] ?? '')
      const trasBorrado = interpretarVoraz(crudo)
      const unionExacta =
        trasBorrado.valor === segmentosDelTexto(crudo).join('-') && trasBorrado.estado !== 'invalido'
      // El primer error en el segmento de la derecha descarta, p. ej., «0099-9-026-…» (el error es el año «9», a la
      // izquierda; unir «9»+«026» formaría el año «9026»). El segmento siguiente desplazado descarta los segmentos
      // a medio escribir o borrar («…-0-1-JR» tras borrar «050» del distrito, donde «JR» ya es un órgano válido) y
      // los que no tienen nada detrás: en esos casos el separador se conserva.
      const previo = interpretarVoraz(anterior)
      const indiceSiguiente = segmentosAntes.findIndex((s, i) => i > indiceDerecho && s !== '')
      const siguienteDesplazado =
        indiceSiguiente > 0 &&
        !esSegmentoValido(indiceSiguiente, segmentosAntes[indiceSiguiente]) &&
        esSegmentoValido(indiceSiguiente - 1, segmentosAntes[indiceSiguiente])
      const derechoEsElTrozoPartido =
        previo.estado === 'invalido' && previo.indiceError === indiceDerecho && siguienteDesplazado
      if (derechoEsSegmentoValido || !unionExacta || !derechoEsElTrozoPartido) {
        return quedarse(suprimir ? edicion.inicio + 1 : edicion.inicio)
      }
    }
  }
  if (!edicion.eliminado && edicion.insertado.length > 1 && enHuecoDeSegmento(anterior, edicion.inicio)) {
    // TASK-UX-04E-FIX-04 (B-α): un pegado en un hueco se aplica como si se tecleara carácter a carácter: el
    // separador inicial del texto (p. ej. «-2026») coincide con el que ya marca el hueco y el cursor se queda en él,
    // y uno final avanza sobre el separador siguiente. Si algún carácter no se admite, el pegado se rechaza entero.
    // Solo en un hueco: el resto de los pegados se interpretan como antes.
    const segmentosAntes = segmentosDelTexto(anterior)
    let valor = anterior
    let cursor = edicion.inicio
    // TASK-UX-04E-FIX-06 (H-1): el salto de un separador se propaga entre los caracteres, como al teclear.
    let salto: number | null = null
    for (const caracter of edicion.insertado) {
      const paso = editarNumeroExpedienteNucleo(valor, valor.slice(0, cursor) + caracter + valor.slice(cursor), cursor + 1, {
        saltoSeparador: salto,
      })
      if (paso.rechazada) {
        // TASK-UX-04E-FIX-06 (H-6): el mensaje describe la operación completa, no un paso interno de la simulación.
        // Si el carácter rechazado ya caía en un segmento que estaba escrito, el pegado invade segmentos (antes se
        // mostraba, p. ej., «El número de juzgado admite como máximo 3 caracteres» al pegar «CI-01»). Si cae aún en
        // el segmento vacío, el motivo del paso es el error real de lo pegado (p. ej. un año de 5 dígitos).
        const indiceCursor = segmentosDelTexto(valor.slice(0, cursor)).length - 1
        const enSegmentoEscrito = (segmentosAntes[indiceCursor] ?? '') !== ''
        return {
          valor: anterior,
          seleccionInicio: edicion.inicio,
          seleccionFin: edicion.inicio,
          rechazada: true,
          aviso:
            enSegmentoEscrito || paso.aviso === MENSAJE_SEGMENTO_YA_ESCRITO ? MENSAJE_PEGADO_INVADE_SEGMENTOS : paso.aviso,
        }
      }
      valor = paso.valor
      cursor = paso.seleccionInicio
      salto = paso.saltoSeparador ?? null
    }
    // TASK-UX-04E-FIX-05 (B-α seguro): el pegado solo puede ocupar segmentos que estaban vacíos. Los segmentos que
    // ya tenían contenido deben quedar idénticos y en la misma posición; si no (p. ej. «CI-1» en el hueco de la
    // especialidad de «…-JR--01» daba el juzgado «101»), se rechaza entero: de lo contrario el campo se
    // convertiría, sin aviso, en otro expediente.
    const segmentosDespues = segmentosDelTexto(valor)
    const invade =
      segmentosDespues.length !== segmentosAntes.length ||
      segmentosAntes.some((segmento, i) => segmento !== '' && segmentosDespues[i] !== segmento)
    if (invade) {
      return {
        valor: anterior,
        seleccionInicio: edicion.inicio,
        seleccionFin: edicion.inicio,
        rechazada: true,
        aviso: MENSAJE_PEGADO_INVADE_SEGMENTOS,
      }
    }
    return { valor, seleccionInicio: cursor, seleccionFin: cursor, rechazada: false }
  }
  if (!edicion.eliminado && edicion.insertado.length === 1 && ES_SEPARADOR.test(edicion.insertado)) {
    // Escribir un separador junto a uno existente no crea un segmento vacío: el cursor pasa sobre el existente
    // (p. ej. tras reescribir el secuencial en «-2026-…», el guion tecleado avanza al año).
    // TASK-UX-04E-FIX-03 (M-01): en un hueco («00999-|-0…» tras borrar «-2026») el separador tecleado es el que
    // precede al segmento borrado y ya está presente: el cursor se queda en el hueco para reescribir el segmento.
    // Antes saltaba al segmento siguiente y la reescritura de «-2026» se rechazaba.
    if (enHuecoDeSegmento(anterior, edicion.inicio)) return quedarse(edicion.inicio)
    // TASK-UX-04E-FIX-07 (H-I): tras el último segmento escrito no cabe otro separador; se rechaza con aviso.
    const escritos = segmentosDelTexto(anterior)
    if (
      edicion.inicio === anterior.length &&
      escritos.length === SEGMENTOS_EXPEDIENTE.length &&
      escritos[escritos.length - 1] !== ''
    ) {
      return {
        valor: anterior,
        seleccionInicio: edicion.inicio,
        seleccionFin: edicion.inicio,
        rechazada: true,
        aviso: mensajeSeparadorFinal(escritos[escritos.length - 1]),
      }
    }
    if (anterior[edicion.inicio] === '-') {
      // TASK-UX-04E-FIX-06 (H-1): si el cursor llega al inicio de un segmento ya escrito, se indica el salto para
      // que la tecla siguiente no lo amplíe.
      const salto = saltoSobreSeparador(anterior, edicion.inicio)
      return salto === undefined ? quedarse(edicion.inicio + 1) : { ...quedarse(salto), saltoSeparador: salto }
    }
    if (edicion.inicio > 0 && anterior[edicion.inicio - 1] === '-') return quedarse(edicion.inicio)
  }
  if (edicion.insertado && edicion.inicio === 0 && edicion.eliminado.length === anterior.length) {
    // Pegado (o escritura) que reemplaza el valor completo: los separadores y espacios iniciales son presentación
    // y no forman ningún segmento (« -00999-2026-…» se interpreta como «00999-2026-…»); no se pierde ningún
    // carácter significativo. En una edición parcial, en cambio, un separador inicial marca el secuencial vacío.
    const sinSeparadoresIniciales = edicion.insertado.replace(/^[\s\-_./\\,]+/, '')
    if (sinSeparadoresIniciales !== edicion.insertado) {
      crudo = sinSeparadoresIniciales
      edicion = { ...edicion, insertado: sinSeparadoresIniciales }
    }
  }
  const finInsercion = edicion.inicio + edicion.insertado.length
  const resultado = interpretarVoraz(crudo)
  const cursorTrasMascara = posicionCursorTrasMascara(crudo, finInsercion, resultado.valor)
  const rechazar = (aviso?: string): ResultadoEdicionExpediente => ({
    valor: anterior,
    seleccionInicio: edicion.inicio,
    seleccionFin: edicion.inicio + edicion.eliminado.length,
    rechazada: true,
    aviso,
  })
  /**
   * TASK-UX-04E-FIX-06 (H-3): un reemplazo de una selección que contiene los dos separadores de un hueco y además
   * otros caracteres (p. ej. «9--» en «00999--0-…») no puede unir ni desplazar los segmentos que quedan fuera de la
   * selección. Con un hueco el número ya es inválido y la comprobación de desplazamiento por segmentos interpretados
   * no se aplica, de modo que se comparan los segmentos del texto: cada segmento con contenido que termina antes de
   * la selección o empieza después de ella debe quedar con el mismo contenido y en la misma posición (índice).
   */
  const reemplazoAlteraSegmentosFuera = (valorNuevo: string): boolean => {
    if (!edicion.insertado || !/[-_./\\,][-_./\\,]/.test(edicion.eliminado)) return false
    const finSeleccion = edicion.inicio + edicion.eliminado.length
    const despues = segmentosDelTexto(valorNuevo)
    return segmentosConPosicion(anterior).some(
      (s, i) =>
        s.texto !== '' && (s.fin <= edicion.inicio || s.inicio >= finSeleccion) && despues[i] !== s.texto
    )
  }
  const aceptar = (): ResultadoEdicionExpediente =>
    reemplazoAlteraSegmentosFuera(resultado.valor)
      ? rechazar(MENSAJE_REEMPLAZO_UNE_SEGMENTOS)
      : {
          valor: resultado.valor,
          seleccionInicio: cursorTrasMascara,
          seleccionFin: cursorTrasMascara,
          rechazada: false,
        }
  /**
   * TASK-UX-04E-FIX-04 (B-β): motivo del rechazo de una inserción. Si el error son dos separadores seguidos que
   * provienen (al menos en parte) de lo insertado y, dejando uno solo, el número no tiene error, el problema es un
   * separador sobrante, no un segmento que falte.
   */
  const motivoInsercion = (): string | undefined => {
    const grupo = grupoDeSeparadoresSeguidos(crudo, resultado)
    if (!grupo) {
      // H-01: misma regla que la validación persistente (FIX-16 B-1, `interpretarNumeroExpediente`): si el error voraz es
      // un carácter no admitido pero el texto admite dos o más lecturas completas, falta un separador.
      if (resultado.tipoError === 'caracter') {
        const opciones = segmentacionesCompatibles(crudo, true, 2)
        if (opciones && opciones.length >= 2) return MENSAJE_SEGMENTACION_AMBIGUA
      }
      return motivoVeraz(crudo, resultado)
    }
    const tocaInsercion = grupo.posicion < finInsercion && grupo.fin > edicion.inicio
    if (!tocaInsercion) return resultado.motivo
    const diagnostico = diagnosticarSeparadoresSeguidos(crudo, grupo.posicion, grupo.fin, resultado.motivo)
    if (diagnostico.tipo === 'sobra') return MENSAJE_SEPARADOR_SOBRANTE
    if (diagnostico.tipo === 'motivo') return diagnostico.motivo
    return diagnostico.ademas ? `${MENSAJE_SEPARADORES_SEGUIDOS} Además: ${diagnostico.ademas}` : MENSAJE_SEPARADORES_SEGUIDOS
  }

  if (!edicion.insertado) {
    if (!edicion.eliminado) return aceptar()
    // Borrado de un único guion que la interpretación volvería a insertar (el límite es inequívoco): no se borra
    // ningún otro carácter; el cursor salta el guion en la dirección del borrado.
    if (ES_SEPARADOR.test(edicion.eliminado) && edicion.eliminado.length === 1 && resultado.valor === anterior) {
      const posicion = suprimir ? edicion.inicio + 1 : edicion.inicio
      return { valor: anterior, seleccionInicio: posicion, seleccionFin: posicion, rechazada: false }
    }
    // Los demás borrados se aplican siempre: un estado intermedio incompleto se informa, no se bloquea.
    return aceptar()
  }

  if (contarSignificativos(resultado.valor) > MAXIMO_SIGNIFICATIVOS_EXPEDIENTE) {
    return rechazar(
      `El número de expediente admite como máximo ${MAXIMO_SIGNIFICATIVOS_EXPEDIENTE} letras o dígitos. Ej. ${EJEMPLO_NUMERO_EXPEDIENTE}.`
    )
  }
  const enMedio = crudo
    .slice(finInsercion)
    .split('')
    .some((c) => !ES_SEPARADOR.test(c))
  const previo = interpretarVoraz(anterior)
  if (enMedio && previo.estado !== 'invalido') {
    // Ningún carácter posterior a la inserción puede cambiar de segmento (p. ej. un dígito insertado en el año
    // lleno pasaría al incidente y el incidente al distrito: «00999-2026-5-0…»).
    const desplazamiento = edicion.insertado.length - edicion.eliminado.length
    const antes = previo.segmentoPorPosicion ?? []
    const despues = resultado.segmentoPorPosicion ?? []
    for (let j = finInsercion; j < crudo.length; j += 1) {
      const segmentoAntes = antes[j - desplazamiento] ?? -1
      const segmentoDespues = despues[j] ?? -1
      if (segmentoAntes >= 0 && segmentoDespues >= 0 && segmentoAntes !== segmentoDespues) {
        return rechazar(MENSAJE_SIN_ESPACIO)
      }
    }
  }
  // TASK-UX-04E-FIX-06 (H-1): la comprobación anterior no ve los caracteres que quedan tras el primer error. Un
  // carácter que no cabe en su segmento, escrito justo antes de un segmento ya escrito, hacía que la interpretación
  // abriera un segmento nuevo y desplazara todos los posteriores («…-0|-0501-…» + «X» → «…-0-X-0501-…»). Si lo
  // escrito tenía una estructura sana (cada segmento escrito puede serlo en su posición; los huecos se admiten), los
  // segmentos escritos que empiezan después de la edición deben conservar contenido y posición. No se aplica a la
  // escritura de separadores ni a reemplazos que quitan separadores: separar o unir segmentos es deliberado.
  if (enMedio && !CONTIENE_SEPARADOR.test(edicion.insertado) && !CONTIENE_SEPARADOR.test(edicion.eliminado)) {
    const antes = segmentosConPosicion(anterior)
    const estructuraSana = antes.every((s, i) => s.texto === '' || esPrefijoDeSegmento(i, s.texto))
    const despues = segmentosDelTexto(resultado.valor)
    const finSeleccion = edicion.inicio + edicion.eliminado.length
    if (estructuraSana && antes.some((s, i) => s.texto !== '' && s.inicio > finSeleccion && despues[i] !== s.texto)) {
      const indice = segmentosDelTexto(anterior.slice(0, edicion.inicio)).length - 1
      const segmento = SEGMENTOS_EXPEDIENTE[indice]
      const ajeno = segmento ? edicion.insertado.toUpperCase().split('').find((c) => !admite(segmento, c)) : undefined
      const alFinalDelSegmento = ES_SEPARADOR.test(anterior[finSeleccion] ?? '-')
      return rechazar(
        segmento && ajeno
          ? `El carácter «${ajeno}» no es válido en ${segmento.descripcion}` +
              (alFinalDelSegmento ? ' y no puede pasar al segmento siguiente, que ya está escrito.' : '.')
          : MENSAJE_SIN_ESPACIO
      )
    }
  }
  if (resultado.estado !== 'invalido') return aceptar()

  const fallo = resultado.posicionError ?? 0
  if (previo.estado === 'invalido') {
    // El número ya era inválido: se acepta la edición si no introduce errores y el primer error queda más
    // adelante que antes (p. ej. separar paso a paso una cadena concatenada).
    const falloPrevio = previo.posicionError ?? 0
    const finEliminado = edicion.inicio + edicion.eliminado.length
    const desplazamiento = edicion.insertado.length - edicion.eliminado.length
    const falloPrevioTrasEdicion =
      falloPrevio < edicion.inicio ? falloPrevio : falloPrevio >= finEliminado ? falloPrevio + desplazamiento : edicion.inicio
    if (fallo >= finInsercion && fallo >= falloPrevioTrasEdicion) return aceptar()
    if (fallo < edicion.inicio && previo.indiceError !== undefined) {
      return rechazar(`Corrija primero ${SEGMENTOS_EXPEDIENTE[previo.indiceError].descripcion}: ${previo.motivo ?? ''}`.trim())
    }
    return rechazar(motivoInsercion())
  }

  // Al final del texto se conserva lo que solo necesita separadores (el usuario puede separarlo después).
  if (!enMedio && (resultado.tipoError === 'separar' || resultado.tipoError === 'ambiguo')) return aceptar()
  // En medio del texto, reescribir un segmento pasa por un estado incompleto (p. ej. al reemplazar el año).
  if (enMedio && resultado.tipoError === 'incompleto' && fallo >= finInsercion) return aceptar()
  return rechazar(motivoInsercion())
}

/** Cursor y selección de «Separar segmento», acotados al valor. */
const limitesSeparar = (valor: string, inicio: number, fin: number): { desde: number; hasta: number } => {
  const desde = Math.max(0, Math.min(inicio, valor.length))
  return { desde, hasta: Math.max(desde, Math.min(fin, valor.length)) }
}

/**
 * TASK-UX-04E: acción «Separar segmento» sobre la selección o el cursor. No añade guiones arbitrarios: si ya
 * hay un separador junto al cursor solo lo salta, y si el número requiere una separación interna en otro
 * punto, indica dónde colocar el cursor en lugar de añadir un guion al final.
 * TASK-UX-04E-FIX-16: núcleo de la acción, sin procedencia (ver `separarSegmentoConProcedencia`).
 */
const separarSegmentoNucleo = (valor: string, inicio: number, fin: number = inicio): ResultadoEdicionExpediente => {
  const { desde, hasta } = limitesSeparar(valor, inicio, fin)
  if (desde === hasta) {
    // TASK-UX-04E-FIX-03 (B-02): en un hueco de segmento (también el inicial, «|-2026-…») no se mueve el cursor:
    // es donde se escribe el segmento que falta. Antes, en el hueco inicial, saltaba detrás del guion.
    if (enHuecoDeSegmento(valor, desde)) return { valor, seleccionInicio: desde, seleccionFin: desde, rechazada: false }
    if (desde > 0 && valor[desde - 1] === '-') {
      return { valor, seleccionInicio: desde, seleccionFin: desde, rechazada: false }
    }
    if (valor[desde] === '-') return { valor, seleccionInicio: desde + 1, seleccionFin: desde + 1, rechazada: false }
  }
  const crudo = `${valor.slice(0, desde)}-${valor.slice(hasta)}`
  const resultado = editarNumeroExpedienteNucleo(valor, crudo, desde + 1, {
    seleccion: hasta > desde ? { inicio: desde, fin: hasta } : null,
  })
  if (!resultado.rechazada) return resultado
  const actual = interpretarVoraz(valor)
  if (
    actual.estado === 'invalido' &&
    actual.indiceError !== undefined &&
    (actual.posicionError ?? 0) < desde &&
    (actual.tipoError === 'separar' || actual.tipoError === 'ambiguo')
  ) {
    return {
      ...resultado,
      aviso: `Coloque el cursor donde termina ${SEGMENTOS_EXPEDIENTE[actual.indiceError].descripcion} y pulse «Separar segmento».`,
    }
  }
  return resultado
}

// =====================================================================================================================
// TASK-UX-04E-FIX-16: procedencia de los separadores (A-1 y M-1 de la auditoría de FIX-15)
// =====================================================================================================================
//
// Causa común: el valor es texto plano y un guion añadido por la máscara era, en la edición siguiente, indistinguible
// de uno escrito por el usuario. `cortesNoForzados` (FIX-15) solo comprueba un corte al crearlo y nadie lo revisaba:
// - A-1: «00999-2026-1A» da «00999-2026-1-A» (corte forzado: el incidente «1» no admite la «A»). Un «1» a cualquier
//   lado del guion daba «…-11-A» o «…-1-1A» y el número se completaba aunque lo escrito («…-11A2B-…») tiene dos
//   lecturas. Pegado de una vez, el mismo texto se rechaza.
// - M-1: un corte se daba por «forzado» cuando el texto entero no tenía NINGUNA lectura compatible (caso vacuo).
//
// Modelo: cada separador del valor lleva una etiqueta, en una `ProcedenciaExpediente` alineada con el valor:
// - 'U': lo escribió o pegó el usuario; lo confirmó (separador tecleado junto a un guion, «Separar segmento» junto a
//   él); lo heredó al reponerlo la máscara donde el usuario lo tenía (ver `propagarProcedencia`); o el valor llegó
//   sin metadatos (valor inicial o externo, que se valida como cadena con la unicidad pública);
// - 'A': lo insertó la máscara.
// La procedencia se propaga por IDENTIDAD de las letras y los dígitos: la máscara conserva su orden y solo añade,
// quita o cambia separadores (invariante de `caracteresRedistribuidos`). Las etiquetas pertenecen a los HUECOS entre
// letras y dígitos consecutivos, no a posiciones absolutas, así que inserciones, borrados, selecciones, pegados,
// Retroceso y Supr no las desordenan.
//
// Reglas, tras el núcleo y solo si la edición aceptada cambia el valor (también «Separar segmento»):
// - R-R (`comprobarGuionesAutomaticos`): todo guion 'A' debe estar en TODAS las lecturas compatibles con SOLO los
//   separadores 'U', sobre el texto entero y sin truncar. Se revisan todos los guiones 'A', no solo los nuevos: uno
//   antiguo deja de ser forzado si se escribe junto a él (A-1), se borra o se sustituye algo.
// - M-1: si no hay ninguna lectura compatible, la regla no decide. El guion no se rechaza, pero tampoco se da por
//   forzado: sigue siendo 'A' y R-R/R-F lo vuelven a comprobar en cada edición posterior.
// - R-F (`comprobarUnicidadFinal`): un valor completo exige exactamente UNA lectura compatible con los separadores
//   'U'. Es redundante con R-R (demostración junto a la función): se mantiene como invariante defensivo.
// - Huecos (hueco inicial o dos separadores seguidos): no se aplican; los gestionan las reglas de FIX-02 a FIX-06. Los
//   guiones 'A' siguen siendo 'A' y se comprueban al rellenar el hueco (un valor completo nunca tiene huecos).
// Las reglas solo pueden RECHAZAR ediciones que el núcleo acepta: nunca aceptan una que el núcleo rechace.

export type EtiquetaSeparador = 'U' | 'A'

/** Alineada con el valor: null en las letras y los dígitos; 'U' o 'A' en cada separador. */
export type ProcedenciaExpediente = ReadonlyArray<EtiquetaSeparador | null>

export interface EdicionConProcedencia {
  resultado: ResultadoEdicionExpediente
  /** Procedencia del valor que queda en el campo: la anterior si la edición se rechazó. */
  procedencia: ProcedenciaExpediente
}

/** TASK-UX-04E-FIX-16 (P-1, P-2): origen de lo insertado cuando no lo escribió el usuario en esta edición. */
export interface OpcionesProcedencia {
  /**
   * Etiqueta de los separadores que inserta la edición. 'U' (por defecto) para lo que el usuario teclea, pega o compone
   * con un IME. 'A' cuando el texto no lo escribe el usuario en esta edición: «deshacer» y «rehacer» del navegador o una
   * sustitución del corrector (`insertReplacementText`). Con 'A' no hay herencia.
   */
  separadoresInsertados?: EtiquetaSeparador
  /**
   * Procedencia que el campo ya registró para el valor resultante (p. ej. «deshacer» devuelve un valor anterior). Solo
   * se usa si es coherente con ese valor y supera R-R y R-F; si no, se usa la procedencia propagada.
   */
  procedenciaConocida?: (valor: string) => ProcedenciaExpediente | null | undefined
}

/** Edición rechazada por la procedencia: un guion automático ya no es forzado con lo que escribió el usuario. */
export const MENSAJE_GUION_AUTOMATICO_AMBIGUO =
  'No se modificó el campo: el guion junto a lo que escribió lo añadió el campo y ya no indica con certeza dónde ' +
  'termina cada segmento. Escriba usted el separador (guion o espacio) o use «Separar segmento» en el límite.'

/**
 * Cota de las lecturas compatibles de un texto: Σ_m Π_{i<m}(max_i − min_i + 1) · max_m = 6 + 12 + 6 + 36 + 150 + 750 +
 * 2250 = 3210, la que se obtiene sin separadores; los separadores solo la reducen. Con este límite la enumeración nunca
 * se trunca; si se alcanzara, las reglas no darían el corte por demostrado (rechazo defensivo).
 */
const LIMITE_LECTURAS_PROCEDENCIA = 4096

const significativosDe = (texto: string): string =>
  texto
    .split('')
    .filter((c) => !ES_SEPARADOR.test(c))
    .join('')
    .toUpperCase()

/** Procedencia de un valor que llega sin metadatos (valor inicial o externo): todos sus separadores son 'U'. */
export const procedenciaInicial = (valor: string): ProcedenciaExpediente =>
  (valor ?? '').split('').map((c) => (ES_SEPARADOR.test(c) ? 'U' : null))

/** Los metadatos corresponden a ese valor: misma longitud, null en letras y dígitos y una etiqueta en cada separador. */
export const procedenciaCoherente = (
  valor: string,
  procedencia: ProcedenciaExpediente | null | undefined
): procedencia is ProcedenciaExpediente => {
  const texto = valor ?? ''
  if (!procedencia || procedencia.length !== texto.length) return false
  for (let i = 0; i < texto.length; i += 1) {
    const etiqueta = procedencia[i]
    if (ES_SEPARADOR.test(texto[i]) ? etiqueta !== 'U' && etiqueta !== 'A' : etiqueta !== null) return false
  }
  return true
}

/** Metadatos ausentes, obsoletos o incoherentes equivalen a un valor sin metadatos. */
const procedenciaDelValor = (valor: string, procedencia: ProcedenciaExpediente | null | undefined): ProcedenciaExpediente =>
  procedenciaCoherente(valor, procedencia) ? procedencia : procedenciaInicial(valor)

/** Etiquetas de los separadores de cada hueco: el hueco k precede a la letra o dígito k (0…n). */
const huecosEtiquetados = (texto: string, etiquetas: ProcedenciaExpediente): EtiquetaSeparador[][] => {
  const huecos: EtiquetaSeparador[][] = [[]]
  for (let i = 0; i < texto.length; i += 1) {
    if (ES_SEPARADOR.test(texto[i])) huecos[huecos.length - 1].push(etiquetas[i] === 'A' ? 'A' : 'U')
    else huecos.push([])
  }
  return huecos
}

/** Posiciones de los separadores de cada hueco del texto. */
const posicionesPorHueco = (texto: string): number[][] => {
  const huecos: number[][] = [[]]
  for (let i = 0; i < texto.length; i += 1) {
    if (ES_SEPARADOR.test(texto[i])) huecos[huecos.length - 1].push(i)
    else huecos.push([])
  }
  return huecos
}

/** Edición en el texto anterior (la de `detectarEdicionConSeleccion`). */
export interface EdicionProcedencia {
  inicio: number
  eliminado: string
  insertado: string
}

/**
 * Propaga la procedencia del valor anterior, a través de la edición real, al valor que devuelve la máscara.
 *
 * 1. Texto editado: las etiquetas de `anterior` fuera de la zona editada y, en lo insertado, cada separador con la
 *    etiqueta `separadoresInsertados` ('U' por defecto).
 * 2. Identidad: el hueco k del valor corresponde al hueco k del texto editado (mismas letras y dígitos, en el mismo
 *    orden). Si el valor tiene en un hueco tantos separadores como el texto editado, conservan sus etiquetas; si tiene
 *    más, los que sobran los puso la máscara ('A'); si tiene menos (la máscara fundió separadores), el hueco es 'U' si
 *    alguno lo era: un separador tecleado junto a un guion lo confirma.
 * 3. Herencia, la única vía por la que un guion de la máscara pasa a 'U', con tres condiciones a la vez:
 *    - cupo: tantos como separadores 'U' borró la edición menos los que el usuario escribió en lo insertado (el número
 *      de separadores del usuario nunca crece por herencia);
 *    - lugar: cada separador 'U' borrado solo reaparece en el borde que ocupaba respecto del texto que no cambió: el
 *      del borde izquierdo de lo borrado, delante de lo insertado; el del borde derecho, detrás. Si solo se borraron
 *      separadores (hueco «--»), en cualquiera de los dos bordes. Si no se inserta ninguna letra ni dígito, ambos
 *      bordes son un mismo hueco y todo lo borrado se colapsa en él (FIX-02 conserva ahí los separadores). Un
 *      separador interior a lo borrado (entre letras o dígitos borrados) no se hereda cuando se inserta texto;
 *    - solo guiones que la máscara repone (etiqueta 'A' tras el paso 2) y solo con `separadoresInsertados` = 'U'.
 *    Cubre el reemplazo de un hueco «--» (FIX-02 H-01, FIX-06 H-3) y la frontera que repone FIX-11
 *    («reponeSeparador»: seleccionar «2024-» o «2024-1» y pegar «2026»). La máscara solo repone un separador si el
 *    núcleo acepta la edición, y `cortesNoForzados` comprobó ese corte contra el texto editado.
 * 4. Valor sin cambios (la máscara absorbió la edición): se conservan las etiquetas anteriores, salvo los huecos que
 *    pasan a 'U' por el paso 2 (confirmación).
 *
 * Defensivo: si la edición no es coherente con el texto editado, o el valor no conserva las letras y los dígitos (la
 * máscara nunca lo hace), no se puede identificar ningún separador y todos se etiquetan 'A' (más revisión, nunca menos).
 */
export const propagarProcedencia = (
  anterior: string,
  procedenciaAnterior: ProcedenciaExpediente | null | undefined,
  edicion: EdicionProcedencia,
  crudo: string,
  valor: string,
  separadoresInsertados: EtiquetaSeparador = 'U'
): ProcedenciaExpediente => {
  const etiquetasAnteriores = procedenciaDelValor(anterior, procedenciaAnterior)
  const fin = edicion.inicio + edicion.eliminado.length
  const coherente =
    edicion.inicio >= 0 &&
    fin <= anterior.length &&
    anterior.slice(edicion.inicio, fin) === edicion.eliminado &&
    crudo === anterior.slice(0, edicion.inicio) + edicion.insertado + anterior.slice(fin)
  if (!coherente || significativosDe(crudo) !== significativosDe(valor)) {
    const sinIdentificar = valor.split('').map((c) => (ES_SEPARADOR.test(c) ? ('A' as const) : null))
    return valor === anterior ? etiquetasAnteriores : sinIdentificar
  }

  // 1. Etiquetas del texto editado.
  const etiquetasCrudo: (EtiquetaSeparador | null)[] = [
    ...etiquetasAnteriores.slice(0, edicion.inicio),
    ...edicion.insertado.split('').map((c) => (ES_SEPARADOR.test(c) ? separadoresInsertados : null)),
    ...etiquetasAnteriores.slice(fin),
  ]
  const huecosCrudo = huecosEtiquetados(crudo, etiquetasCrudo)

  // 2. Identidad de los huecos.
  const posiciones = posicionesPorHueco(valor)
  const resultado: (EtiquetaSeparador | null)[] = valor.split('').map(() => null)
  posiciones.forEach((enHueco, k) => {
    const previas = huecosCrudo[k] ?? []
    enHueco.forEach((i, j) => {
      if (enHueco.length === previas.length) resultado[i] = previas[j]
      else if (enHueco.length > previas.length) resultado[i] = previas[j] ?? 'A'
      else resultado[i] = previas.includes('U') ? 'U' : 'A'
    })
  })

  // 3. Herencia en los bordes de la zona editada.
  if (separadoresInsertados === 'U') {
    const escritos = edicion.insertado.split('').filter((c) => ES_SEPARADOR.test(c)).length
    const antes = significativosDe(anterior.slice(0, edicion.inicio)).length
    const borrados = significativosDe(edicion.eliminado).length
    const nuevos = significativosDe(edicion.insertado).length
    // Presupuesto por borde: cada separador 'U' borrado solo puede reaparecer en el borde que ocupaba respecto del texto
    // que no cambió. Uno interior a lo borrado (entre letras o dígitos borrados) no se hereda, salvo que no se inserte
    // ninguna letra ni dígito: entonces ambos bordes son el mismo hueco.
    let izquierdo = 0
    let derecho = 0
    let cualquiera = 0
    let cupo = -escritos
    for (let i = edicion.inicio, hueco = antes; i < fin; i += 1) {
      if (!ES_SEPARADOR.test(anterior[i])) {
        hueco += 1
        continue
      }
      if (etiquetasAnteriores[i] !== 'U') continue
      cupo += 1
      if (nuevos === 0 || (hueco === antes && hueco === antes + borrados)) cualquiera += 1
      else if (hueco === antes) izquierdo += 1
      else if (hueco === antes + borrados) derecho += 1
    }
    const heredar = (k: number, propio: () => boolean) => {
      for (const i of posiciones[k] ?? []) {
        if (cupo > 0 && resultado[i] === 'A' && propio()) {
          resultado[i] = 'U'
          cupo -= 1
        }
      }
    }
    const usar = (lado: 'izquierdo' | 'derecho') => (): boolean => {
      if (lado === 'izquierdo' && izquierdo > 0) {
        izquierdo -= 1
        return true
      }
      if (lado === 'derecho' && derecho > 0) {
        derecho -= 1
        return true
      }
      if (cualquiera > 0) {
        cualquiera -= 1
        return true
      }
      return false
    }
    if (cupo > 0) {
      if (nuevos > 0) heredar(antes + nuevos, usar('derecho'))
      heredar(antes, usar('izquierdo'))
    }
  }

  // 4. Valor sin cambios.
  if (valor === anterior) {
    return resultado.map((x, i) => (x === null ? null : etiquetasAnteriores[i] === 'U' || x === 'U' ? 'U' : 'A'))
  }
  return resultado
}

/**
 * Texto con SOLO los separadores del usuario: letras y dígitos con un «-» en cada hueco que tiene algún separador 'U'
 * («--» si tiene dos o más). Es lo que el usuario escribió, sin lo que decidió la máscara.
 */
export const textoDelUsuario = (valor: string, procedencia: ProcedenciaExpediente | null | undefined): string => {
  const huecos = huecosEtiquetados(valor, procedenciaDelValor(valor, procedencia))
  let texto = ''
  let k = 0
  for (const c of valor) {
    if (ES_SEPARADOR.test(c)) continue
    if (k > 0) texto += '-'.repeat(Math.min(2, huecos[k].filter((x) => x === 'U').length))
    texto += c.toUpperCase()
    k += 1
  }
  return texto
}

interface AnalisisProcedencia {
  completo: boolean
  /** Huecos interiores cuyos separadores son todos automáticos ('A'). */
  automaticos: number[]
  /** Lecturas compatibles con los separadores del usuario (completas si el valor es completo), por sus cortes. */
  opciones: number[][]
}

/** null si el valor tiene huecos (hueco inicial o separadores seguidos): las reglas no se aplican. */
const analizarProcedencia = (valor: string, procedencia: ProcedenciaExpediente | null | undefined): AnalisisProcedencia | null => {
  const huecos = huecosEtiquetados(valor, procedenciaDelValor(valor, procedencia))
  const ultimo = huecos.length - 1
  if (huecos[0].length > 0) return null
  if (huecos.some((h, k) => k > 0 && k < ultimo && h.length >= 2)) return null
  const completo = NUMERO_EXPEDIENTE_REGEX.test(valor)
  const opciones = segmentacionesCompatibles(textoDelUsuario(valor, procedencia), completo, LIMITE_LECTURAS_PROCEDENCIA)
  if (opciones === null) return null
  const automaticos: number[] = []
  huecos.forEach((h, k) => {
    if (k > 0 && k < ultimo && h.length > 0 && !h.includes('U')) automaticos.push(k)
  })
  return { completo, automaticos, opciones }
}

const reglaGuionesAutomaticos = (analisis: AnalisisProcedencia | null): string | null => {
  if (!analisis || analisis.automaticos.length === 0) return null
  const { automaticos, opciones } = analisis
  // M-1: sin ninguna lectura compatible el corte no está demostrado, pero la regla no decide: el guion sigue siendo 'A'.
  if (opciones.length === 0) return null
  if (opciones.length >= LIMITE_LECTURAS_PROCEDENCIA) return MENSAJE_GUION_AUTOMATICO_AMBIGUO
  return automaticos.every((k) => opciones.every((o) => o.includes(k))) ? null : MENSAJE_GUION_AUTOMATICO_AMBIGUO
}

const reglaUnicidadFinal = (analisis: AnalisisProcedencia | null): string | null => {
  if (!analisis || !analisis.completo) return null
  return analisis.opciones.length === 1 ? null : MENSAJE_GUION_AUTOMATICO_AMBIGUO
}

/**
 * R-R: todo guion automático debe estar en todas las lecturas compatibles con los separadores del usuario. Devuelve el
 * motivo del rechazo o null. Con cero lecturas no decide (M-1).
 */
export const comprobarGuionesAutomaticos = (valor: string, procedencia: ProcedenciaExpediente | null | undefined): string | null =>
  reglaGuionesAutomaticos(analizarProcedencia(valor, procedencia))

/**
 * R-F: un valor completo admite exactamente una lectura compatible con los separadores del usuario.
 *
 * Es REDUNDANTE con R-R. Sea v un valor completo (sin huecos: 6 separadores, uno en cada límite) y L sus lecturas
 * completas compatibles con los separadores 'U' (enumeración exhaustiva, ver `LIMITE_LECTURAS_PROCEDENCIA`):
 * 1. La lectura de v está en L: sus segmentos son válidos y cada separador 'U' es uno de sus límites. Así, |L| ≥ 1 y el
 *    caso vacuo de M-1 no existe en un valor completo.
 * 2. Cada lectura de L corta en los 6 límites de v: en un límite con separador 'U' porque una lectura nunca une
 *    tramos, y en uno con guion 'A' porque R-R exige que todas las lecturas corten ahí.
 * 3. Una lectura completa tiene exactamente 6 cortes: si contiene los 6 de v, es la de v. Por tanto |L| = 1.
 * Recíprocamente, si R-R falla en un valor completo, alguna lectura no corta en un guion 'A' y es distinta de la de v,
 * que está en L: |L| ≥ 2 y R-F también falla. En un valor completo R-R y R-F rechazan exactamente lo mismo; R-R además
 * actúa sobre valores parciales (rechaza en la operación que aprovecha el guion, no al completar).
 * No existe un mutante «sin R-F» con efecto observable: R-F se mantiene como invariante defensivo frente a cambios
 * futuros de R-R o de la enumeración, y se prueba de forma aislada.
 */
export const comprobarUnicidadFinal = (valor: string, procedencia: ProcedenciaExpediente | null | undefined): string | null =>
  reglaUnicidadFinal(analizarProcedencia(valor, procedencia))

/** R-R y R-F sobre un valor y su procedencia. Devuelve el motivo del rechazo o null. */
export const validarProcedencia = (valor: string, procedencia: ProcedenciaExpediente | null | undefined): string | null => {
  const analisis = analizarProcedencia(valor, procedencia)
  return reglaGuionesAutomaticos(analisis) ?? reglaUnicidadFinal(analisis)
}

const rechazoPorProcedencia = (anterior: string, inicio: number, fin: number, aviso: string): ResultadoEdicionExpediente => ({
  valor: anterior,
  seleccionInicio: inicio,
  seleccionFin: fin,
  rechazada: true,
  aviso,
})

/** Procedencia final: la ya conocida del valor (P-1) si es coherente y válida; si no, la propagada. */
const elegirProcedencia = (
  valor: string,
  propagada: ProcedenciaExpediente,
  opcionesProcedencia: OpcionesProcedencia
): ProcedenciaExpediente => {
  const conocida = opcionesProcedencia.procedenciaConocida?.(valor)
  return procedenciaCoherente(valor, conocida) && validarProcedencia(valor, conocida) === null ? conocida : propagada
}

/**
 * TASK-UX-04E-FIX-16: `editarNumeroExpediente` con la procedencia de los separadores. Recibe la procedencia del valor
 * anterior (si falta o no corresponde a ese valor, se usa `procedenciaInicial`) y devuelve, junto al resultado de
 * siempre, la procedencia del valor que queda en el campo. Aplica R-R y R-F a toda edición aceptada que cambie el valor.
 */
export const editarNumeroExpedienteConProcedencia = (
  anterior: string,
  crudoCampo: string,
  cursor: number,
  opciones: OpcionesEdicionExpediente = {},
  procedenciaAnterior?: ProcedenciaExpediente | null,
  opcionesProcedencia: OpcionesProcedencia = {}
): EdicionConProcedencia => {
  const etiquetasAnteriores = procedenciaDelValor(anterior, procedenciaAnterior)
  const resultado = editarNumeroExpedienteNucleo(anterior, crudoCampo, cursor, opciones)
  if (resultado.rechazada) return { resultado, procedencia: etiquetasAnteriores }
  const edicion = detectarEdicionConSeleccion(anterior, crudoCampo, cursor, opciones.seleccion ?? null)
  const propagada = propagarProcedencia(
    anterior,
    etiquetasAnteriores,
    edicion,
    crudoCampo,
    resultado.valor,
    opcionesProcedencia.separadoresInsertados ?? 'U'
  )
  const procedencia = elegirProcedencia(resultado.valor, propagada, opcionesProcedencia)
  if (resultado.valor !== anterior) {
    const motivo = validarProcedencia(resultado.valor, procedencia)
    if (motivo) {
      return {
        resultado: rechazoPorProcedencia(anterior, edicion.inicio, edicion.inicio + edicion.eliminado.length, motivo),
        procedencia: etiquetasAnteriores,
      }
    }
  }
  return { resultado, procedencia }
}

/**
 * TASK-UX-04E-FIX-16: «Separar segmento» con la procedencia. El separador de la acción es del usuario ('U'): si la
 * acción no cambia el valor porque el cursor está junto a un guion (o en un hueco), ese guion queda confirmado.
 */
export const separarSegmentoConProcedencia = (
  valor: string,
  inicio: number,
  fin: number = inicio,
  procedenciaAnterior?: ProcedenciaExpediente | null
): EdicionConProcedencia => {
  const etiquetasAnteriores = procedenciaDelValor(valor, procedenciaAnterior)
  const resultado = separarSegmentoNucleo(valor, inicio, fin)
  if (resultado.rechazada) return { resultado, procedencia: etiquetasAnteriores }
  const { desde, hasta } = limitesSeparar(valor, inicio, fin)
  const edicion = { inicio: desde, eliminado: valor.slice(desde, hasta), insertado: '-' }
  const crudo = `${valor.slice(0, desde)}-${valor.slice(hasta)}`
  const procedencia = propagarProcedencia(valor, etiquetasAnteriores, edicion, crudo, resultado.valor)
  if (resultado.valor !== valor) {
    const motivo = validarProcedencia(resultado.valor, procedencia)
    if (motivo) return { resultado: rechazoPorProcedencia(valor, desde, hasta, motivo), procedencia: etiquetasAnteriores }
  }
  return { resultado, procedencia }
}

/**
 * TASK-UX-04E: decide el resultado de una edición del campo (escritura, pegado, reemplazo de selección,
 * Retroceso o Suprimir) a partir del valor anterior, el texto que quedó en el campo y la posición del cursor.
 * Reglas: ver `editarNumeroExpedienteNucleo`.
 *
 * TASK-UX-04E-FIX-16: misma firma y misma forma del resultado. Equivale a `editarNumeroExpedienteConProcedencia` con la
 * procedencia de un valor sin metadatos (todos sus separadores 'U'): R-R revisa los guiones que crea esta misma
 * edición. Un campo que conserve el valor entre ediciones debe usar `editarNumeroExpedienteConProcedencia`.
 */
export const editarNumeroExpediente = (
  anterior: string,
  crudoCampo: string,
  cursor: number,
  opciones: OpcionesEdicionExpediente = {}
): ResultadoEdicionExpediente => editarNumeroExpedienteConProcedencia(anterior, crudoCampo, cursor, opciones).resultado

/**
 * TASK-UX-04E: acción «Separar segmento» sobre la selección o el cursor (ver `separarSegmentoNucleo`).
 * TASK-UX-04E-FIX-16: misma firma y misma forma del resultado; equivale a `separarSegmentoConProcedencia` con la
 * procedencia de un valor sin metadatos.
 */
export const separarSegmentoExpediente = (valor: string, inicio: number, fin: number = inicio): ResultadoEdicionExpediente =>
  separarSegmentoConProcedencia(valor, inicio, fin).resultado
