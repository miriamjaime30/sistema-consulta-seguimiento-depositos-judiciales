/**
 * Adaptador común de errores del área judicial (TASK-100A, observación B5 de TASK-94).
 *
 * Convierte cualquier error capturado al llamar a los servicios judiciales en un mensaje
 * institucional seguro. Reglas:
 * - Nunca se muestra `error.message`, `detail`, `title`, `mensaje`, `errores` ni `invalidParams`
 *   del backend, ni el texto del navegador ante fallos de red (p. ej. «Failed to fetch»).
 * - Los textos por estado provienen de `mensajeErrorEstandar` (etiquetasUI.ts), que no se modifica.
 * - El componente consumidor puede sustituir el texto de una categoría mediante `overrides` para
 *   conservar instrucciones funcionales (p. ej. «ya existe un depósito con ese número»). Esos textos
 *   los redacta el frontend; el adaptador no interpreta el texto libre del backend.
 * - La cancelación (`AbortError`) no es un error visible: se devuelve `null`.
 */
import { ApiError } from '../types/api.types'
import { mensajeErrorEstandar, type ContextoMensajeError } from './etiquetasUI'

/**
 * Categoría funcional del error.
 * - `cancelacion`: la petición se canceló (AbortError); no debe mostrarse.
 * - `conexion`: no hubo respuesta del servidor (estado 0 o fallo de red).
 * - `autenticacion` (401), `autorizacion` (403), `validacion` (400), `inexistencia` (404),
 *   `conflicto` (409), `regla-negocio` (422).
 * - `temporal`: 429 o 5xx; el sistema no pudo atender la solicitud en este momento.
 * - `otro`: cualquier otro estado o un error sin estado conocido.
 */
export type CategoriaErrorJudicial =
  | 'cancelacion'
  | 'conexion'
  | 'autenticacion'
  | 'autorizacion'
  | 'validacion'
  | 'inexistencia'
  | 'conflicto'
  | 'regla-negocio'
  | 'temporal'
  | 'otro'

/**
 * Categorías cuyo texto puede sustituir el componente consumidor.
 * La autenticación se excluye a propósito: el mensaje de sesión debe ser uniforme en todo el sistema
 * (se ajusta con `contexto.autenticacion`). La cancelación nunca produce mensaje.
 */
export type CategoriaSustituible = Exclude<CategoriaErrorJudicial, 'cancelacion' | 'autenticacion'>

/** Textos funcionales redactados por el frontend para una operación concreta. */
export type OverridesErrorJudicial = Partial<Record<CategoriaSustituible, string>>

/**
 * Contexto del mensaje. Igual que el de `mensajeErrorEstandar`; en el área judicial, si no se indica
 * `autenticacion`, se asume `'sesion-activa'` porque el personal siempre opera con una sesión iniciada.
 */
export type ContextoErrorJudicial = ContextoMensajeError

/** Texto para errores sin estado reconocible: no se afirma que sea un fallo de conexión. */
export const MENSAJE_ERROR_NO_DETERMINADO = 'No se pudo completar la operación. Inténtelo nuevamente.'

/** Indica si el error corresponde a una petición cancelada (AbortController). */
export function esCancelacion(error: unknown): boolean {
  if (error instanceof Error && error.name === 'AbortError') return true
  // DOMException no hereda de Error en todos los entornos.
  return typeof DOMException !== 'undefined' && error instanceof DOMException && error.name === 'AbortError'
}

/** Clasifica un error capturado sin leer ningún texto libre del backend. */
export function clasificarErrorJudicial(error: unknown): CategoriaErrorJudicial {
  if (esCancelacion(error)) return 'cancelacion'

  if (error instanceof ApiError) {
    const status = error.status
    if (typeof status !== 'number' || !Number.isFinite(status) || status <= 0) return 'conexion'
    switch (status) {
      case 400:
        return 'validacion'
      case 401:
        return 'autenticacion'
      case 403:
        return 'autorizacion'
      case 404:
        return 'inexistencia'
      case 409:
        return 'conflicto'
      case 422:
        return 'regla-negocio'
      case 429:
        return 'temporal'
      default:
        return status >= 500 ? 'temporal' : 'otro'
    }
  }

  // `fetch` rechaza con TypeError cuando no hay respuesta de red.
  if (error instanceof TypeError) return 'conexion'

  return 'otro'
}

function textoOverride(overrides: OverridesErrorJudicial | undefined, categoria: CategoriaErrorJudicial): string | null {
  if (!overrides || categoria === 'cancelacion' || categoria === 'autenticacion') return null
  const valor = overrides[categoria]
  if (typeof valor !== 'string') return null
  const limpio = valor.trim()
  return limpio ? limpio : null
}

/**
 * Mensaje institucional para un error de los servicios judiciales.
 *
 * @param error     Valor capturado en el `catch` (normalmente `ApiError`).
 * @param contexto  `recurso` (404), `accion` (403) y `autenticacion` (401), como en `mensajeErrorEstandar`.
 * @param overrides Texto funcional por categoría, redactado por el componente consumidor.
 * @returns El mensaje a mostrar, o `null` si la petición fue cancelada y no debe mostrarse nada.
 *
 * Los 404 que significan «disponible» (verificación de unicidad) no son errores: el consumidor debe
 * detectarlos con `clasificarErrorJudicial(error) === 'inexistencia'` antes de llamar a esta función.
 */
export function mensajeErrorJudicial(
  error: unknown,
  contexto: ContextoErrorJudicial = {},
  overrides?: OverridesErrorJudicial
): string | null {
  const categoria = clasificarErrorJudicial(error)
  if (categoria === 'cancelacion') return null

  const sustituto = textoOverride(overrides, categoria)
  if (sustituto) return sustituto

  if (categoria === 'conexion') return mensajeErrorEstandar(0)

  if (error instanceof ApiError) {
    return mensajeErrorEstandar(error.status, {
      ...contexto,
      autenticacion: contexto.autenticacion ?? 'sesion-activa',
    })
  }

  return MENSAJE_ERROR_NO_DETERMINADO
}
