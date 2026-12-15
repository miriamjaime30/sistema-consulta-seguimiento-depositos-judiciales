/**
 * TASK-UX-04E: edición filtrada de campos de identificadores (DNI e IDs internos) con preservación del cursor.
 *
 * Causa raíz corregida: los campos de DNI combinaban `maxLength={8}` nativo con un filtro posterior
 * (`replace(/\D/g, '')`). El navegador truncaba el texto CRUDO a 8 caracteres antes de que el filtro quitara
 * los separadores, de modo que `1234 5678` (9 caracteres) llegaba como `1234 567` y se perdía un dígito.
 * Los IDs internos no filtraban nada al escribir y, al reemplazar el valor completo, el cursor saltaba al final.
 *
 * Aquí la edición se analiza como «lo que se insertó en la posición del cursor» (escritura, pegado, reemplazo de
 * una selección) o «lo que se borró», y la regla de cada campo decide sobre el texto insertado:
 * - DNI: se conservan los dígitos del texto insertado (separadores, letras y símbolos se descartan) y DESPUÉS se
 *   aplica el límite de 8 dígitos. Si no cabe ningún dígito, la edición se rechaza sin perder nada.
 * - ID interno: el texto insertado, sin espacios externos, debe ser solo dígitos; si no, se rechaza entero. Nunca
 *   se quita un signo o un separador decimal para convertir `-1` o `1.5` en `1`.
 * La validación de completitud y rango (8 dígitos exactos, entero positivo seguro) sigue en `identificadores.ts`
 * y en el backend: este filtro no la sustituye.
 *
 * TASK-UX-04E-FIX-01:
 * - ID interno (H1): rechazar tecla a tecla un signo o un separador decimal convertía en silencio lo escrito en
 *   otro identificador (`-1` → `1`, `1.5` → `15`, `1e3` → `13`). Ahora el campo conserva EXACTAMENTE lo escrito,
 *   lo marca como inválido con un aviso y la validación al enviar (`parsePositiveId`) impide consultar otro ID.
 * - DNI (H2): una inserción con más dígitos de los que caben ya no se trunca (`10456789012` → `10456789` parecía un
 *   DNI válido): se rechaza entera, con aviso, y el campo conserva su valor y la selección del usuario.
 * - Selección (H4): si el campo conoce la selección real previa a la edición, se usa en lugar de deducirla por
 *   prefijo y sufijo comunes (que la estrechaba cuando lo pegado empezaba igual que lo seleccionado).
 *
 * TASK-UX-04E-FIX-02 (H-03): en un DNI solo se retiran los separadores de presentación (espacio, punto, guion).
 * Antes se retiraba CUALQUIER carácter no numérico, de modo que `12345678ABC` se aceptaba en silencio como el DNI
 * `12345678` y `12a45678` como `1245678`. Ahora una inserción con letras u otros símbolos se rechaza entera, con aviso.
 */

/** Selección del campo inmediatamente antes de la edición (capturada en keydown, paste, cut o select). */
export interface SeleccionPrevia {
  inicio: number
  fin: number
}

export interface EdicionTexto {
  /** Posición donde empieza el cambio (igual en el texto anterior y en el nuevo). */
  inicio: number
  /** Texto del valor anterior que fue reemplazado o borrado. */
  eliminado: string
  /** Texto nuevo que ocupa su lugar (vacío si fue un borrado). */
  insertado: string
}

/**
 * Deduce la edición a partir del valor anterior, el nuevo y la posición del cursor tras la edición
 * (escritura, pegado y borrado dejan el cursor al final de lo insertado).
 */
export const detectarEdicion = (anterior: string, actual: string, cursor: number): EdicionTexto => {
  const cursorSeguro = Math.max(0, Math.min(cursor, actual.length))
  // Lo que queda a la derecha del cursor no cambió: es un sufijo común de ambos valores.
  let sufijo = actual.length - cursorSeguro
  if (sufijo > anterior.length || anterior.slice(anterior.length - sufijo) !== actual.slice(cursorSeguro)) {
    // Cursor no fiable (p. ej. cambio programático): se recurre al sufijo común más largo.
    sufijo = 0
    while (
      sufijo < anterior.length &&
      sufijo < actual.length &&
      anterior[anterior.length - 1 - sufijo] === actual[actual.length - 1 - sufijo]
    ) {
      sufijo += 1
    }
  }
  const limitePrefijo = Math.min(anterior.length - sufijo, actual.length - sufijo)
  let inicio = 0
  while (inicio < limitePrefijo && anterior[inicio] === actual[inicio]) inicio += 1
  return {
    inicio,
    eliminado: anterior.slice(inicio, anterior.length - sufijo),
    insertado: actual.slice(inicio, actual.length - sufijo),
  }
}

/**
 * TASK-UX-04E-FIX-01 (H4): como `detectarEdicion`, pero si se conoce la selección real (no colapsada) previa a la
 * edición y es coherente con el nuevo valor, la edición es exactamente «lo seleccionado se reemplazó por lo
 * insertado». Con el cursor colapsado la deducción por cursor ya es exacta y se usa `detectarEdicion`.
 */
export const detectarEdicionConSeleccion = (
  anterior: string,
  actual: string,
  cursor: number,
  seleccion?: SeleccionPrevia | null
): EdicionTexto => {
  if (seleccion && seleccion.inicio >= 0 && seleccion.fin > seleccion.inicio && seleccion.fin <= anterior.length) {
    const antes = anterior.slice(0, seleccion.inicio)
    const despues = anterior.slice(seleccion.fin)
    if (
      actual.length >= antes.length + despues.length &&
      actual.startsWith(antes) &&
      actual.endsWith(despues)
    ) {
      return {
        inicio: seleccion.inicio,
        eliminado: anterior.slice(seleccion.inicio, seleccion.fin),
        insertado: actual.slice(seleccion.inicio, actual.length - despues.length),
      }
    }
  }
  return detectarEdicion(anterior, actual, cursor)
}

export interface ResultadoEdicion {
  valor: string
  /** Selección que debe quedar en el campo tras la edición. */
  seleccionInicio: number
  seleccionFin: number
  /** La edición se descartó y el valor quedó como estaba. */
  rechazada: boolean
  /**
   * Motivo que debe anunciarse (TASK-UX-04E-FIX-01): una edición rechazada, o una inserción que deja el valor con
   * caracteres no admitidos. Ausente cuando la edición es válida.
   */
  aviso?: string
}

const rechazar = (anterior: string, edicion: EdicionTexto, aviso?: string): ResultadoEdicion => ({
  valor: anterior,
  seleccionInicio: edicion.inicio,
  seleccionFin: edicion.inicio + edicion.eliminado.length,
  rechazada: true,
  aviso,
})

const componer = (anterior: string, edicion: EdicionTexto, insertar: string): ResultadoEdicion => {
  const antes = anterior.slice(0, edicion.inicio)
  const despues = anterior.slice(edicion.inicio + edicion.eliminado.length)
  const cursor = edicion.inicio + insertar.length
  return { valor: antes + insertar + despues, seleccionInicio: cursor, seleccionFin: cursor, rechazada: false }
}

export const LONGITUD_DNI = 8

const NO_DIGITO = /\D/g
/** Dígitos (se quitan para encontrar el primer carácter no admitido de un DNI). */
const DIGITO = /\d/g
const SOLO_DIGITOS = /^\d+$/

export const MENSAJE_DNI_SOLO_DIGITOS = 'El DNI solo admite dígitos: no se agregó el carácter ingresado.'

/** Separadores de presentación que se retiran de un DNI pegado (espacio, incluido el de no separación, punto y guion). */
const SEPARADOR_DNI = /[ \u00A0.-]/g

/**
 * TASK-UX-04E-FIX-02 (H-03): lo ingresado contiene un carácter que no es dígito ni separador. No se retira en
 * silencio: el DNI resultante podría ser otro (p. ej. `12a45678` → `1245678`).
 */
export const mensajeDniCaracterNoValido = (caracter: string): string =>
  `El DNI solo admite dígitos (con espacios, puntos o guiones como separadores) y lo ingresado contiene «${caracter}». ` +
  'No se modificó el campo: revise el texto ingresado.'

/** Mensaje para una inserción de DNI que dejaría más de 8 dígitos (no se trunca: se rechaza entera). */
export const mensajeDniExcedido = (total: number): string =>
  `El DNI tiene exactamente ${LONGITUD_DNI} dígitos y lo ingresado dejaría ${total}. ` +
  'No se modificó el campo: revise el número o seleccione los dígitos que desea reemplazar.'

/**
 * DNI: normaliza el texto insertado (se retiran espacios, guiones y puntos) y comprueba el límite de 8 dígitos sobre
 * el total que resultaría. Ej.: pegar `1234 5678`, `12-345-678` o `1234.5678` en el campo vacío produce `12345678`.
 * Si el total superaría 8 dígitos (`123456789`, un RUC de 11 dígitos, un noveno dígito escrito) la inserción se
 * rechaza ENTERA con aviso: nunca se trunca a un DNI aparentemente válido (TASK-UX-04E-FIX-01, H2).
 * Si lo insertado contiene letras u otros símbolos (`12345678ABC`, `12a45678`, `DNI 12345678`, `+51 …`) también se
 * rechaza entero con aviso (TASK-UX-04E-FIX-02, H-03): no hay decisión de producto que admita prefijos como «DNI».
 */
export const editarDni = (
  anterior: string,
  actual: string,
  cursor: number,
  seleccion?: SeleccionPrevia | null
): ResultadoEdicion => {
  const edicion = detectarEdicionConSeleccion(anterior, actual, cursor, seleccion)
  if (!edicion.insertado) return componer(anterior, edicion, '')
  const restantes =
    (anterior.slice(0, edicion.inicio) + anterior.slice(edicion.inicio + edicion.eliminado.length)).replace(
      NO_DIGITO,
      ''
    ).length
  const digitos = edicion.insertado.replace(NO_DIGITO, '')
  if (!digitos) return rechazar(anterior, edicion, MENSAJE_DNI_SOLO_DIGITOS)
  const noAdmitido = edicion.insertado.replace(SEPARADOR_DNI, '').replace(DIGITO, '').charAt(0)
  if (noAdmitido) return rechazar(anterior, edicion, mensajeDniCaracterNoValido(noAdmitido))
  if (restantes + digitos.length > LONGITUD_DNI) {
    return rechazar(anterior, edicion, mensajeDniExcedido(restantes + digitos.length))
  }
  return componer(anterior, edicion, digitos)
}

export const MENSAJE_ID_INTERNO_INVALIDO =
  'El ID interno solo admite dígitos (un número entero positivo, sin signos, decimales, letras ni espacios intermedios).'

/** Error de formato de un ID interno tal como está escrito, o null si son solo dígitos (o está vacío). */
export const errorFormatoIdInterno = (valor: string): string | null => {
  const recortado = valor.trim()
  return recortado === '' || SOLO_DIGITOS.test(recortado) ? null : MENSAJE_ID_INTERNO_INVALIDO
}

/**
 * ID interno (TASK-UX-04E-FIX-01, H1): nunca se quita un carácter de lo escrito o pegado, porque hacerlo tecla a
 * tecla convertía `-1` en `1`, `1.5` en `15` y `1e3` en `13`. La edición se aplica tal cual y, si inserta algo
 * distinto de dígitos, devuelve un aviso: el campo queda marcado como inválido y `parsePositiveId` lo rechaza al
 * enviar, de modo que nunca se consulta un ID distinto del escrito. Única normalización: los espacios externos de
 * un texto pegado que reemplaza el valor completo (` 42 ` → `42`), que no cambian el número.
 */
export const editarIdInterno = (
  anterior: string,
  actual: string,
  cursor: number,
  seleccion?: SeleccionPrevia | null
): ResultadoEdicion => {
  const edicion = detectarEdicionConSeleccion(anterior, actual, cursor, seleccion)
  if (!edicion.insertado) return componer(anterior, edicion, '')
  const reemplazaTodo = edicion.inicio === 0 && edicion.eliminado.length === anterior.length
  const insertar = reemplazaTodo && edicion.insertado.length > 1 ? edicion.insertado.trim() : edicion.insertado
  const resultado = componer(anterior, edicion, insertar)
  // Se avisa solo si lo insertado no son dígitos Y el valor resultante es inválido (un espacio externo no lo es).
  const insertoNoDigitos = insertar !== '' && !SOLO_DIGITOS.test(insertar)
  return insertoNoDigitos && errorFormatoIdInterno(resultado.valor)
    ? { ...resultado, aviso: MENSAJE_ID_INTERNO_INVALIDO }
    : resultado
}

export type ReglaEdicion = (
  anterior: string,
  actual: string,
  cursor: number,
  seleccion?: SeleccionPrevia | null
) => ResultadoEdicion

/**
 * Aplica el resultado directamente al campo (valor y selección) antes de que React lo vuelva a pintar: al
 * coincidir el DOM con el nuevo estado, React no reescribe el valor y el cursor no salta al final.
 */
export const aplicarResultadoEnCampo = (input: HTMLInputElement, resultado: ResultadoEdicion): void => {
  if (input.value !== resultado.valor) input.value = resultado.valor
  if (document.activeElement === input) {
    try {
      input.setSelectionRange(resultado.seleccionInicio, resultado.seleccionFin)
    } catch {
      // Tipos de campo sin selección (p. ej. number): no hay cursor que conservar.
    }
  }
}
