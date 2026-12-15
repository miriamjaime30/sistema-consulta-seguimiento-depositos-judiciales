/**
 * Glosario de etiquetas y mensajes de interfaz (TASK-90 / U0).
 *
 * Traduce códigos internos (estados, tipos de solicitud, acciones, roles y estados HTTP)
 * a textos comprensibles para el usuario final. Las etiquetas se limitan a los valores
 * comprobados en el código del sistema; cualquier valor desconocido se presenta de forma
 * legible sin romper la interfaz.
 */
import { formatEstadoLegible } from './portalBeneficiarioFormat'

const SIN_ESPECIFICAR = 'No especificado'

/** Convierte un código como `VALOR_DESCONOCIDO` en «Valor desconocido». */
function legibleGenerico(codigo: string): string {
  const texto = codigo.trim().replace(/_+/g, ' ').toLowerCase()
  return texto.charAt(0).toUpperCase() + texto.slice(1)
}

function normalizarCodigo(valor?: string | null): string | null {
  if (typeof valor !== 'string') return null
  const normalizado = valor.trim().toUpperCase()
  return normalizado ? normalizado : null
}

/**
 * Estado legible de expedientes, depósitos, asociaciones y solicitudes.
 * Reutiliza el formateador existente del portal del beneficiario.
 */
export function etiquetaEstado(estado?: string | null): string {
  return formatEstadoLegible(estado)
}

/** Etiqueta neutral para un estado que el sistema no reconoce: nunca se muestra el código interno. */
export const ESTADO_NO_RECONOCIDO = 'Estado no reconocido'

function etiquetaDeTabla(valor: string | null | undefined, tabla: Record<string, string>, desconocido: string): string {
  const codigo = normalizarCodigo(valor)
  if (!codigo) return SIN_ESPECIFICAR
  return tabla[codigo] ?? desconocido
}

// Valores de EstadoSolicitud.java (judicial-service).
const ESTADOS_SOLICITUD: Record<string, string> = {
  PENDIENTE: 'Pendiente',
  APROBADA: 'Aprobada',
  OBSERVADA: 'Observada',
  RECHAZADA: 'Rechazada',
}

/** Estado de una solicitud de cambio (TASK-108). Un estado desconocido se presenta de forma neutral. */
export function etiquetaEstadoSolicitud(estado?: string | null): string {
  return etiquetaDeTabla(estado, ESTADOS_SOLICITUD, ESTADO_NO_RECONOCIDO)
}

// Valores de EstadoAsociacion.java (judicial-service), con las etiquetas que ya usa el resto del sistema.
const ESTADOS_ASOCIACION: Record<string, string> = {
  ACTIVO: 'Activo',
  INACTIVO: 'Inactivo',
  REVOCADO: 'Revocado',
}

/** Estado de una asociación beneficiario-expediente (TASK-108). Un estado desconocido se presenta de forma neutral. */
export function etiquetaEstadoAsociacion(estado?: string | null): string {
  return etiquetaDeTabla(estado, ESTADOS_ASOCIACION, ESTADO_NO_RECONOCIDO)
}

// Valores de TipoCambio.java (judicial-service).
const TIPOS_SOLICITUD: Record<string, string> = {
  ALTA_DEPOSITO: 'Alta de depósito',
  MODIFICACION_DEPOSITO: 'Modificación de depósito',
  ANULACION_DEPOSITO: 'Anulación de depósito',
  REVOCACION_ASOCIACION: 'Revocación de asociación',
}

/** Tipo de solicitud de cambio. Un tipo desconocido se presenta de forma neutral (TASK-108 / D1). */
export function etiquetaTipoSolicitud(tipo?: string | null): string {
  return etiquetaDeTabla(tipo, TIPOS_SOLICITUD, 'Tipo de solicitud no reconocido')
}

// Acciones de auditoría y tipos de actuación registrados por SolicitudCambioService.java.
const ACCIONES: Record<string, string> = {
  SOLICITUD_REGISTRADA: 'Registro de la solicitud',
  SOLICITUD_OBSERVADA: 'Observación',
  SOLICITUD_SUBSANADA: 'Subsanación',
  SOLICITUD_APROBADA: 'Aprobación',
  SOLICITUD_RECHAZADA: 'Rechazo',
  REGISTRO: 'Registro de la solicitud',
  OBSERVACION: 'Observación',
  SUBSANACION: 'Subsanación',
  APROBACION: 'Aprobación',
  RECHAZO: 'Rechazo',
}

/** Acción o tipo de actuación. Una acción desconocida se presenta de forma neutral (TASK-108 / D1). */
export function etiquetaAccion(accion?: string | null): string {
  return etiquetaDeTabla(accion, ACCIONES, 'Actuación no reconocida')
}

// Roles definidos en identity-service.
const ROLES: Record<string, string> = {
  BENEFICIARIO: 'Beneficiario',
  PERSONAL_JUDICIAL: 'Personal judicial',
  PERSONAL_VALIDADOR: 'Personal validador',
  ADMINISTRADOR: 'Administrador',
}

export function etiquetaRol(rol?: string | null): string {
  const codigo = normalizarCodigo(rol)
  if (!codigo) return SIN_ESPECIFICAR
  const sinPrefijo = codigo.replace(/^ROLE_/, '')
  if (!sinPrefijo) return SIN_ESPECIFICAR
  return ROLES[sinPrefijo] ?? legibleGenerico(sinPrefijo)
}

/**
 * Contexto funcional para redactar un mensaje de error.
 * - `recurso`: lo que no se encontró, con artículo (p. ej. «el expediente»).
 * - `accion`: lo que el usuario intentó hacer, en infinitivo (p. ej. «registrar depósitos»).
 * - `autenticacion`: situación de la sesión cuando se produjo el error. Un 401 con
 *   `'sesion-activa'` se presenta como sesión no validada: un 401 por sí solo no demuestra
 *   que la sesión haya expirado.
 */
export interface ContextoMensajeError {
  recurso?: string
  accion?: string
  autenticacion?: 'inicio-sesion' | 'sesion-activa' | 'sin-sesion'
}

export const MENSAJE_SIN_CONEXION = 'No se pudo conectar con el sistema. Inténtelo nuevamente.'
/** Solo con evidencia de vencimiento: el token de acceso venció según su `exp` y no puede renovarse. */
export const MENSAJE_SESION_EXPIRADA = 'Su sesión ha expirado. Inicie sesión nuevamente.'
/** La sesión no pudo comprobarse o fue rechazada sin que conste un vencimiento. */
export const MENSAJE_SESION_NO_VALIDADA = 'No se pudo validar su sesión. Inicie sesión nuevamente.'

function textoContexto(valor?: string): string | null {
  if (typeof valor !== 'string') return null
  const limpio = valor.trim()
  return limpio ? limpio : null
}

/**
 * Mensaje comprensible para un estado HTTP. Nunca incluye el código numérico,
 * expresiones como «Forbidden» o «Unauthorized», ni nombres de servicios internos.
 * Un estado ausente o 0 (sin respuesta del servidor) se trata como fallo de conexión.
 */
export function mensajeErrorEstandar(status?: number | null, contexto: ContextoMensajeError = {}): string {
  if (typeof status !== 'number' || !Number.isFinite(status) || status <= 0) {
    return MENSAJE_SIN_CONEXION
  }

  const recurso = textoContexto(contexto.recurso)
  const accion = textoContexto(contexto.accion)

  switch (status) {
    case 400:
      return 'Los datos ingresados no son válidos. Revíselos e inténtelo nuevamente.'
    case 401:
      if (contexto.autenticacion === 'inicio-sesion') {
        return 'Usuario o contraseña incorrectos. Verifique sus datos e inténtelo nuevamente.'
      }
      if (contexto.autenticacion === 'sesion-activa') {
        return MENSAJE_SESION_NO_VALIDADA
      }
      return 'Debe iniciar sesión para continuar.'
    case 403:
      return accion
        ? `Su cuenta no tiene autorización para ${accion}. Si la necesita, solicítela a la administración del sistema.`
        : 'Su cuenta no tiene autorización para realizar esta operación. Si la necesita, solicítela a la administración del sistema.'
    case 404:
      return recurso ? `No se encontró ${recurso}.` : 'No se encontró la información solicitada.'
    case 409:
      return 'No se pudo completar la operación porque entra en conflicto con información ya registrada.'
    case 413:
      return 'La información solicitada es demasiado extensa. Reduzca el alcance de la consulta.'
    case 422:
      return 'La operación no cumple las reglas establecidas. Revise los datos e inténtelo nuevamente.'
    case 429:
      return 'Hay demasiadas solicitudes en curso. Espere un momento e inténtelo nuevamente.'
    case 503:
      return 'El sistema no está disponible en este momento. Inténtelo más tarde.'
    default:
      if (status >= 500) {
        return 'Se produjo un error en el sistema. Inténtelo nuevamente más tarde.'
      }
      return 'No se pudo completar la operación. Inténtelo nuevamente.'
  }
}

/**
 * Abrevia un identificador largo (p. ej. un UUID) para mostrarlo como referencia
 * secundaria. El valor completo debe conservarse en otro lugar (p. ej. atributo `title`)
 * cuando sea necesario para la trazabilidad.
 */
export function abreviarIdentificador(identificador?: string | null, longitud = 8): string {
  if (typeof identificador !== 'string') return '—'
  const limpio = identificador.trim()
  if (!limpio) return '—'
  const largo = Number.isInteger(longitud) && longitud > 0 ? longitud : 8
  return limpio.length <= largo ? limpio : `${limpio.slice(0, largo)}…`
}
