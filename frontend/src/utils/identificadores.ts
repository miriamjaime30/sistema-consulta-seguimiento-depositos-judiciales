/**
 * Utilidades compartidas para identificadores del área judicial (TASK-94, bloque 0).
 *
 * Solo se normaliza cuando la regla es inequívoca y coincide con el contrato del backend:
 * - IDs internos: enteros positivos seguros (Long en el backend, Number.isSafeInteger en el cliente).
 * - DNI: exactamente 8 dígitos tras recortar espacios en los extremos (BeneficiarioService.buscarPorDni).
 * - Números oficiales (expediente o depósito): solo se recortan espacios. No se aplica una regex
 *   restrictiva porque el contrato de registro admite formatos más amplios que el de búsqueda.
 */

const DIGITOS_REGEX = /^\d+$/
const DNI_REGEX = /^\d{8}$/

/**
 * Convierte una entrada en un ID interno válido (entero positivo seguro) o devuelve null.
 * Rechaza cadenas vacías, `12abc`, `0`, negativos, decimales, notación exponencial,
 * signos explícitos y valores fuera de Number.MAX_SAFE_INTEGER.
 */
export const parsePositiveId = (raw: string | number | null | undefined): number | null => {
  if (typeof raw === 'number') {
    return Number.isSafeInteger(raw) && raw > 0 ? raw : null
  }
  if (typeof raw !== 'string') return null
  const trimmed = raw.trim()
  if (!DIGITOS_REGEX.test(trimmed)) return null
  const num = Number(trimmed)
  return Number.isSafeInteger(num) && num > 0 ? num : null
}

/** Normaliza un DNI recortando espacios en los extremos (misma regla que el backend). */
export const normalizarDni = (raw: string): string => raw.trim()

/** Indica si la entrada, una vez normalizada, es un DNI de exactamente 8 dígitos. */
export const esDniValido = (raw: string): boolean => DNI_REGEX.test(normalizarDni(raw))

/**
 * Enmascara un documento de identidad mostrando solo los últimos cuatro caracteres.
 * Nunca devuelve el valor completo: entradas de 4 caracteres o menos se ocultan por completo.
 */
export const enmascararDni = (raw: string | null | undefined): string => {
  const limpio = (raw ?? '').trim()
  if (limpio.length <= 4) return '****'
  return `****${limpio.slice(-4)}`
}

/**
 * Normaliza un número oficial (expediente o depósito) recortando espacios en los extremos.
 * No cambia mayúsculas ni filtra caracteres: el backend compara el valor exacto.
 */
export const normalizarNumeroOficial = (raw: string): string => raw.trim()
