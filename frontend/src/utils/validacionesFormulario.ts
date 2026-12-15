/**
 * TASK-UX-03 (D, E, F): reglas de validación reactiva compartidas por los formularios judiciales.
 *
 * Cada regla replica la que aplica el backend (que vuelve a validar todo): el navegador solo
 * adelanta el error para que el usuario lo vea mientras escribe.
 * Todas las funciones devuelven el mensaje de error o null si el valor es válido.
 */

/**
 * Nombres y apellidos de personas: letras (con tildes, diéresis y ñ), espacios, apóstrofos, guiones y
 * puntos. Admite nombres compuestos y partículas («De la Cruz», «O'Higgins», «María-José»). No admite
 * dígitos ni otros símbolos. Debe empezar por una letra.
 * Equivale a `PATRON_NOMBRE_PERSONA` en judicial-service (ValidacionTextoJudicial.java).
 */
export const NOMBRE_PERSONA_REGEX = /^\p{L}[\p{L}\p{M} '’.-]*$/u

/**
 * Textos institucionales y de partes procesales (órgano jurisdiccional, demandante, demandado,
 * depositante): pueden ser personas o entidades («Inversiones 2000 S.A.C.», «1.er Juzgado Civil»), por lo
 * que se admiten dígitos y la puntuación habitual, pero no otros símbolos ni caracteres de control.
 * Debe contener al menos una letra.
 * Equivale a `PATRON_TEXTO_INSTITUCIONAL` en judicial-service.
 */
export const TEXTO_INSTITUCIONAL_REGEX = /^(?=.*\p{L})[\p{L}\p{M}\p{N} '’.,&()/°º°ª#-]+$/u

/** Teléfono: 6 a 15 dígitos, con «+» inicial opcional y espacios o guiones como separadores. */
export const TELEFONO_REGEX = /^\+?\d(?:[\s-]?\d){5,14}$/

/** Correo: estructura usuario@dominio.tld sin espacios, con dominio de al menos dos etiquetas. */
export const CORREO_REGEX = /^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$/

export const DNI_REGEX = /^\d{8}$/

export const SHA256_REGEX = /^[a-fA-F0-9]{64}$/

export const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/**
 * Relación con el expediente: código en mayúsculas (letras y guion bajo), como los registrados
 * (p. ej. DEMANDANTE). No existe un catálogo institucional disponible en el sistema; se valida el
 * formato del código y el backend aplica la misma regla.
 */
export const RELACION_EXPEDIENTE_REGEX = /^[A-ZÁÉÍÓÚÑ]+(?:_[A-ZÁÉÍÓÚÑ]+)*$/

/**
 * Monedas admitidas al registrar depósitos judiciales (código ISO 4217).
 * TASK-UX-03C: solo soles (PEN); el sistema no tiene soporte de extremo a extremo para otras monedas. El backend
 * aplica la misma lista (MONEDAS_PERMITIDAS en ValidacionTextoJudicial) solo al registrar: los depósitos existentes
 * conservan su moneda.
 */
export const MONEDAS_DEPOSITO = [{ codigo: 'PEN', etiqueta: 'PEN — Soles' }] as const

export type CodigoMoneda = (typeof MONEDAS_DEPOSITO)[number]['codigo']

export const esMonedaValida = (valor: string): valor is CodigoMoneda =>
  MONEDAS_DEPOSITO.some((m) => m.codigo === valor)

export const MONTO_MINIMO = 0.01
export const MONTO_MAXIMO = 9999999999.99
const MONTO_REGEX = /^\d{1,10}(?:\.\d{1,2})?$/

interface OpcionesTexto {
  obligatorio?: boolean
  max: number
  /** Sujeto del mensaje, con artículo (p. ej. «El depositante», «Los nombres»). */
  etiqueta: string
  /** Concordancia del mensaje: plural («Los nombres son obligatorios») y género femenino («La materia …»). */
  plural?: boolean
  femenino?: boolean
}

const concordar = ({ plural = false, femenino = false }: Pick<OpcionesTexto, 'plural' | 'femenino'>) => ({
  ser: plural ? 'son' : 'es',
  poder: plural ? 'pueden' : 'puede',
  contener: plural ? 'contienen' : 'contiene',
  obligatorio: `obligatori${femenino ? 'a' : 'o'}${plural ? 's' : ''}`,
})

const validarLongitud = (limpio: string, opciones: OpcionesTexto): string | null => {
  const { obligatorio = true, max, etiqueta } = opciones
  const c = concordar(opciones)
  if (!limpio) return obligatorio ? `${etiqueta} ${c.ser} ${c.obligatorio}.` : null
  if (limpio.length > max) return `${etiqueta} no ${c.poder} superar ${max} caracteres.`
  return null
}

export const validarNombrePersona = (valor: string, opciones: OpcionesTexto): string | null => {
  const limpio = valor.trim()
  const error = validarLongitud(limpio, opciones)
  if (error || !limpio) return error
  if (!NOMBRE_PERSONA_REGEX.test(limpio)) {
    return `${opciones.etiqueta} solo ${concordar(opciones).poder} contener letras, espacios, apóstrofos, guiones y puntos.`
  }
  return null
}

export const validarTextoInstitucional = (valor: string, opciones: OpcionesTexto): string | null => {
  const limpio = valor.trim()
  const error = validarLongitud(limpio, opciones)
  if (error || !limpio) return error
  if (!TEXTO_INSTITUCIONAL_REGEX.test(limpio)) {
    return `${opciones.etiqueta} ${concordar(opciones).contener} caracteres no permitidos. Use letras, números y puntuación habitual.`
  }
  return null
}

export const validarDni = (valor: string): string | null => {
  const limpio = valor.trim()
  if (!limpio) return 'El DNI es obligatorio.'
  if (!/^\d*$/.test(limpio)) return 'El DNI solo puede contener dígitos.'
  if (!DNI_REGEX.test(limpio)) return 'El DNI debe tener exactamente 8 dígitos.'
  return null
}

export const validarTelefono = (valor: string): string | null => {
  const limpio = valor.trim()
  if (!limpio) return null
  if (limpio.length > 20) return 'El teléfono no puede superar 20 caracteres.'
  if (!TELEFONO_REGEX.test(limpio)) {
    return 'El teléfono debe tener entre 6 y 15 dígitos (puede iniciar con «+» y usar espacios o guiones).'
  }
  return null
}

export const validarCorreo = (valor: string): string | null => {
  const limpio = valor.trim()
  if (!limpio) return null
  if (limpio.length > 150) return 'El correo no puede superar 150 caracteres.'
  if (!CORREO_REGEX.test(limpio)) return 'Ingrese un correo electrónico válido (ej. nombre@dominio.pe).'
  return null
}

export const validarMonto = (valor: string): string | null => {
  const limpio = valor.trim()
  if (!limpio) return 'El monto es obligatorio.'
  if (!MONTO_REGEX.test(limpio)) {
    return 'Ingrese un monto numérico con hasta 2 decimales, usando punto como separador (ej. 1500.50).'
  }
  const numero = Number(limpio)
  if (!Number.isFinite(numero) || numero < MONTO_MINIMO) return 'El monto debe ser mayor o igual a 0.01.'
  if (numero > MONTO_MAXIMO) return 'El monto excede el límite máximo permitido (9 999 999 999.99).'
  return null
}

export const validarSha256 = (valor: string, { obligatorio = false } = {}): string | null => {
  const limpio = valor.trim()
  if (!limpio) return obligatorio ? 'El hash SHA-256 es obligatorio.' : null
  if (!SHA256_REGEX.test(limpio)) return 'El hash SHA-256 debe tener exactamente 64 caracteres hexadecimales (0-9, a-f).'
  return null
}

export const validarUuid = (valor: string, { obligatorio = false, etiqueta = 'El identificador' } = {}): string | null => {
  const limpio = valor.trim()
  if (!limpio) return obligatorio ? `${etiqueta} es obligatorio.` : null
  if (!UUID_REGEX.test(limpio)) {
    return `${etiqueta} no tiene un formato válido (ej. 550e8400-e29b-41d4-a716-446655440000).`
  }
  return null
}

export const validarRelacionExpediente = (valor: string): string | null => {
  const limpio = valor.trim().toUpperCase()
  if (!limpio) return 'La relación con el expediente es obligatoria.'
  if (limpio.length > 50) return 'La relación no puede superar 50 caracteres.'
  if (!RELACION_EXPEDIENTE_REGEX.test(limpio)) {
    return 'La relación debe ser un código en mayúsculas, con letras y guion bajo (ej. DEMANDANTE).'
  }
  return null
}

/**
 * Número de depósito: mayúsculas, dígitos y separadores habituales (guion, punto, barra). El formulario lo
 * convierte a mayúsculas al escribir. Equivale a `PATRON_NUMERO_DEPOSITO` en judicial-service.
 */
export const NUMERO_DEPOSITO_REGEX = /^[A-Z0-9][A-Z0-9./-]*$/

export const normalizarNumeroDeposito = (valor: string): string => valor.trim().toUpperCase()

export const validarNumeroDeposito = (valor: string): string | null => {
  const limpio = normalizarNumeroDeposito(valor)
  if (!limpio) return 'El número de depósito es obligatorio.'
  if (limpio.length > 50) return 'El número de depósito no puede superar 50 caracteres.'
  if (!NUMERO_DEPOSITO_REGEX.test(limpio)) {
    return 'El número de depósito solo puede contener letras, dígitos, guiones, puntos o barras (ej. DEP-2026-00999).'
  }
  return null
}

/** Margen de desfase de reloj admitido para fechas «no futuras» (igual que el backend). */
export const MARGEN_RELOJ_MS = 5 * 60 * 1000

/**
 * Convierte un valor de `<input type="datetime-local">` (hora local) a ISO-8601 UTC.
 * Devuelve null si el valor no es una fecha-hora real (p. ej. 31 de febrero).
 */
export const convertirFechaLocalAIsoUtc = (raw: string): string | null => {
  const match = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?$/.exec(raw.trim())
  if (!match) return null
  const [anio, mes, dia, hora, minuto] = match.slice(1, 6).map(Number)
  const segundo = match[6] ? Number(match[6]) : 0
  const fecha = new Date(anio, mes - 1, dia, hora, minuto, segundo, 0)
  if (
    !Number.isFinite(fecha.getTime()) ||
    fecha.getFullYear() !== anio ||
    fecha.getMonth() !== mes - 1 ||
    fecha.getDate() !== dia ||
    fecha.getHours() !== hora ||
    fecha.getMinutes() !== minuto
  ) {
    return null
  }
  return fecha.toISOString()
}

/**
 * Fecha de emisión del depósito: obligatoria, válida, no futura y no anterior al 1 de enero del año del
 * expediente (un depósito no puede emitirse antes de que exista la causa). El backend aplica la misma regla.
 */
export const validarFechaEmision = (
  raw: string,
  { anioExpediente, ahora = Date.now() }: { anioExpediente?: number | null; ahora?: number } = {}
): string | null => {
  if (!raw.trim()) return 'La fecha de emisión es obligatoria.'
  const iso = convertirFechaLocalAIsoUtc(raw)
  if (!iso) return 'La fecha de emisión no es una fecha y hora válidas.'
  const ms = Date.parse(iso)
  if (ms > ahora + MARGEN_RELOJ_MS) return 'La fecha de emisión no puede ser posterior a la fecha y hora actuales.'
  if (anioExpediente && new Date(ms).getUTCFullYear() < anioExpediente) {
    return `La fecha de emisión no puede ser anterior al año del expediente (${anioExpediente}).`
  }
  return null
}

/** Quita las entradas sin error de un mapa de errores. */
export const compactarErrores = (errores: Record<string, string | null | undefined>): Record<string, string> =>
  Object.fromEntries(Object.entries(errores).filter((e): e is [string, string] => Boolean(e[1])))
