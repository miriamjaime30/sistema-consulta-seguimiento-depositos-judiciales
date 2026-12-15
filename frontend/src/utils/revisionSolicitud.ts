import type { SolicitudCambio } from '../types/expediente.types'
import { etiquetaEstado } from './etiquetasUI'

/**
 * TASK-77G (P1-1): modelo de revisión de solicitudes de depósito para el validador.
 *
 * Todos los valores proceden de la respuesta del backend:
 * - `datosPropuestos`: payload validado y persistido por el servidor al registrar la solicitud.
 * - `datosAnteriores`: instantánea capturada por el servidor al registrar MODIFICACION/ANULACION (depurada,
 *   sin identificadores internos). Nunca se reconstruye a partir del estado actual del depósito.
 * - `numeroExpediente`, `numeroDeposito`, `versionBaseVigente`, `beneficiario*`: calculados por el servidor.
 *
 * El frontend solo presenta y advierte; el backend sigue siendo la autoridad sobre lo que se aprueba.
 */

export type TipoRevisable = 'ALTA_DEPOSITO' | 'MODIFICACION_DEPOSITO' | 'ANULACION_DEPOSITO'

/** Situación de un campo en la revisión. */
export type EstadoCampoRevision = 'nuevo' | 'cambia' | 'sin-cambio' | 'no-modificable'

export interface FilaRevision {
  campo: string
  etiqueta: string
  /** Valor vigente al registrar la solicitud (MODIFICACION/ANULACION). */
  actual?: string
  /** Valor que quedará registrado al aprobar. */
  propuesto: string
  estado: EstadoCampoRevision
}

export interface RevisionSolicitud {
  tipo: TipoRevisable
  filas: FilaRevision[]
  /** Datos esenciales ausentes o condiciones que impiden aprobar. Vacío si puede aprobarse. */
  impedimentos: string[]
}

export const SIN_VALOR = 'No registrado'

/**
 * TASK-77H (P1-2): la aprobación de ANULACION_DEPOSITO está temporalmente suspendida. El backend la rechaza (422)
 * porque todavía no aplica el cambio de estado del depósito; el frontend no ofrece la acción ni la invoca.
 */
export const TITULO_ANULACION_SUSPENDIDA = 'Aprobación de anulaciones temporalmente suspendida'
export const MENSAJE_ANULACION_SUSPENDIDA =
  'La aprobación de solicitudes de anulación de depósito está temporalmente suspendida: el sistema todavía no ' +
  'aplica de forma integral el cambio de estado del depósito. El depósito y la solicitud se mantienen sin cambios. ' +
  'Puede observar o rechazar la solicitud.'

/**
 * TASK-77J: el registro de solicitudes de anulación está temporalmente suspendido. El backend lo rechaza (422) en
 * `POST /solicitudes-cambio`; el frontend no ofrece un formulario de anulación y, además, no envía la petición.
 */
export const TITULO_REGISTRO_ANULACION_SUSPENDIDO = 'Registro de anulaciones temporalmente suspendido'
export const MENSAJE_REGISTRO_ANULACION_SUSPENDIDO =
  'El registro de solicitudes de anulación de depósito está temporalmente suspendido: el sistema todavía no ' +
  'aplica de forma integral el cambio de estado del depósito. No se registró ninguna solicitud.'

/** Indica si el registro del tipo de solicitud está suspendido (contención TASK-77J). */
export const registroSuspendido = (tipoCambio: string | null | undefined): boolean =>
  tipoCambio === 'ANULACION_DEPOSITO'

/**
 * TASK-77J: impedimento mostrado cuando el payload indica solo una parte del proveído. El backend
 * (DepositoSolicitudPayloadValidator) trata `proveidoArchivoUuid` y `proveidoHashSha256` como una unidad y rechaza
 * cualquier combinación parcial, también al aprobar; la interfaz no la presenta como una eliminación ni un reemplazo.
 */
export const IMPEDIMENTO_PROVEIDO_INCOMPLETO =
  'Proveído completo: el archivo del proveído y su hash deben indicarse, conservarse o eliminarse juntos.'

/** Indica si la aprobación del tipo de solicitud está suspendida (contención TASK-77H). */
export const aprobacionSuspendida = (tipoCambio: string | null | undefined): boolean =>
  tipoCambio === 'ANULACION_DEPOSITO'

type Datos = Record<string, unknown>

const parseObjeto = (raw?: string | null): Datos | null => {
  if (typeof raw !== 'string' || !raw.trim()) return null
  try {
    const parsed: unknown = JSON.parse(raw)
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? (parsed as Datos) : null
  } catch {
    return null
  }
}

const texto = (valor: unknown): string | null => {
  if (typeof valor !== 'string') return null
  const limpio = valor.trim()
  return limpio ? limpio : null
}

const numero = (valor: unknown): number | null => {
  const n = typeof valor === 'number' ? valor : typeof valor === 'string' && valor.trim() ? Number(valor) : NaN
  return Number.isFinite(n) ? n : null
}

export const formatearMonto = (monto: number, moneda?: string | null): string => {
  const codigo = moneda && /^[A-Z]{3}$/.test(moneda) ? moneda : null
  if (codigo) {
    try {
      return new Intl.NumberFormat('es-PE', { style: 'currency', currency: codigo }).format(monto)
    } catch {
      // Código de moneda no reconocido por Intl: se usa el formato simple.
    }
  }
  return `${moneda ?? ''} ${monto.toFixed(2)}`.trim()
}

export const formatearFecha = (valor: unknown): string | null => {
  const raw = texto(valor)
  if (!raw) return null
  const fecha = new Date(raw)
  if (Number.isNaN(fecha.getTime())) return null
  return fecha.toLocaleString('es-PE', { dateStyle: 'short', timeStyle: 'short' })
}

/** Situación de un campo opcional del payload: omitido, vaciado (null o texto vacío), con valor o con tipo inválido. */
type SituacionCampo = 'omitido' | 'vacio' | 'valor' | 'invalido'

const situacionCampo = (datos: Datos, campo: string): SituacionCampo => {
  if (!Object.prototype.hasOwnProperty.call(datos, campo)) return 'omitido'
  const valor = datos[campo]
  if (valor === null) return 'vacio'
  if (typeof valor !== 'string') return 'invalido'
  return valor.trim() ? 'valor' : 'vacio'
}

/** Resultado del proveído en una solicitud, interpretado igual que en el backend (UUID y hash como unidad). */
export type CambioProveido = 'conserva' | 'elimina' | 'reemplaza' | 'incompleto'

/**
 * TASK-77J: interpreta el proveído del payload persistido. Solo hay eliminación cuando UUID y hash se vacían juntos y
 * reemplazo cuando ambos traen valor; ambos omitidos conservan el proveído vigente. Cualquier otra combinación es
 * incompleta: el backend la rechaza, de modo que nunca se anuncia una eliminación que dejaría el hash anterior.
 */
export const interpretarProveido = (datos: Datos): CambioProveido => {
  const uuid = situacionCampo(datos, 'proveidoArchivoUuid')
  const hash = situacionCampo(datos, 'proveidoHashSha256')
  if (uuid === 'omitido' && hash === 'omitido') return 'conserva'
  if (uuid === 'vacio' && hash === 'vacio') return 'elimina'
  if (uuid === 'valor' && hash === 'valor') return 'reemplaza'
  return 'incompleto'
}

const beneficiarioVisible = (sol: SolicitudCambio): string | null => {
  const nombre = texto(sol.beneficiarioNombre)
  const dni = texto(sol.beneficiarioDniEnmascarado)
  if (!nombre && !dni) return null
  return [nombre, dni ? `DNI ${dni}` : null].filter(Boolean).join(' · ')
}

const CAMPOS_ADMINISTRATIVOS: Array<{ campo: string; etiqueta: string }> = [
  { campo: 'organoJurisdiccional', etiqueta: 'Órgano jurisdiccional' },
  { campo: 'secretario', etiqueta: 'Secretario' },
  { campo: 'demandante', etiqueta: 'Demandante' },
  { campo: 'demandado', etiqueta: 'Demandado' },
]

const revisarAlta = (sol: SolicitudCambio): RevisionSolicitud => {
  const impedimentos: string[] = []
  const p = parseObjeto(sol.datosPropuestos)
  if (!p) {
    return {
      tipo: 'ALTA_DEPOSITO',
      filas: [],
      impedimentos: ['Los datos propuestos de la solicitud no están disponibles o no son legibles.'],
    }
  }
  const exigir = (valor: string | null, descripcion: string): string => {
    if (!valor) impedimentos.push(descripcion)
    return valor ?? SIN_VALOR
  }

  const numeroExpediente = exigir(texto(sol.numeroExpediente), 'Número de expediente')
  const numeroDeposito = exigir(texto(p.numeroDeposito), 'Número de depósito')
  const depositante = exigir(texto(p.depositante), 'Depositante')
  const moneda = texto(p.moneda)
  exigir(moneda, 'Moneda')
  const montoNum = numero(p.monto)
  if (montoNum === null || montoNum <= 0) impedimentos.push('Monto válido')
  const fechaEmision = exigir(formatearFecha(p.fechaEmision), 'Fecha de emisión válida')

  const tieneBeneficiario = p.idBeneficiario !== undefined && p.idBeneficiario !== null
  const beneficiario = beneficiarioVisible(sol)
  if (tieneBeneficiario && !beneficiario) impedimentos.push('Datos del beneficiario asignado')
  // En un alta no hay proveído previo: omitido o vaciado equivale a "sin proveído".
  const proveidoAlta = interpretarProveido(p)
  if (proveidoAlta === 'incompleto') impedimentos.push(IMPEDIMENTO_PROVEIDO_INCOMPLETO)

  const filas: FilaRevision[] = [
    { campo: 'numeroDeposito', etiqueta: 'Número de depósito', propuesto: numeroDeposito, estado: 'nuevo' },
    { campo: 'numeroExpediente', etiqueta: 'Expediente', propuesto: numeroExpediente, estado: 'nuevo' },
    {
      campo: 'beneficiario',
      etiqueta: 'Beneficiario',
      propuesto: tieneBeneficiario ? beneficiario ?? SIN_VALOR : 'Sin beneficiario asignado',
      estado: 'nuevo',
    },
    { campo: 'depositante', etiqueta: 'Depositante', propuesto: depositante, estado: 'nuevo' },
    { campo: 'moneda', etiqueta: 'Moneda', propuesto: moneda ?? SIN_VALOR, estado: 'nuevo' },
    {
      campo: 'monto',
      etiqueta: 'Monto',
      propuesto: montoNum !== null && montoNum > 0 ? formatearMonto(montoNum, moneda) : SIN_VALOR,
      estado: 'nuevo',
    },
    { campo: 'fechaEmision', etiqueta: 'Fecha de emisión', propuesto: fechaEmision, estado: 'nuevo' },
    ...CAMPOS_ADMINISTRATIVOS.map(({ campo, etiqueta }) => ({
      campo,
      etiqueta,
      propuesto: exigir(texto(p[campo]), etiqueta),
      estado: 'nuevo' as const,
    })),
    {
      campo: 'motivoDeposito',
      etiqueta: 'Motivo del depósito',
      propuesto: texto(p.motivoDeposito) ?? 'No especificado',
      estado: 'nuevo',
    },
    {
      campo: 'proveido',
      etiqueta: 'Proveído adjunto',
      propuesto: proveidoAlta === 'reemplaza' ? 'Sí' : proveidoAlta === 'incompleto' ? 'Incompleto (no aprobable)' : 'No',
      estado: 'nuevo',
    },
  ]
  return { tipo: 'ALTA_DEPOSITO', filas, impedimentos }
}

/** Datos financieros del depósito según la instantánea del servidor (no modificables por estas solicitudes). */
const filasFinancieras = (a: Datos, propuestoFijo: string): FilaRevision[] => {
  const moneda = texto(a.moneda)
  const montoNum = numero(a.monto)
  return [
    { campo: 'depositante', etiqueta: 'Depositante', actual: texto(a.depositante) ?? SIN_VALOR },
    { campo: 'moneda', etiqueta: 'Moneda', actual: moneda ?? SIN_VALOR },
    { campo: 'monto', etiqueta: 'Monto', actual: montoNum !== null ? formatearMonto(montoNum, moneda) : SIN_VALOR },
  ].map((f) => ({ ...f, propuesto: propuestoFijo, estado: 'no-modificable' as const }))
}

const identificacionDeposito = (
  sol: SolicitudCambio,
  impedimentos: string[]
): { numeroDeposito: string; numeroExpediente: string } => {
  const numeroDeposito = texto(sol.numeroDeposito)
  const numeroExpediente = texto(sol.numeroExpediente)
  if (!numeroDeposito) impedimentos.push('Número de depósito')
  if (!numeroExpediente) impedimentos.push('Número de expediente')
  return { numeroDeposito: numeroDeposito ?? SIN_VALOR, numeroExpediente: numeroExpediente ?? SIN_VALOR }
}

const IMPEDIMENTO_SIN_DATOS_ACTUALES =
  'Datos vigentes del depósito al registrar la solicitud (no se pueden comparar los valores actuales).'

const revisarModificacion = (sol: SolicitudCambio): RevisionSolicitud => {
  const impedimentos: string[] = []
  const { numeroDeposito, numeroExpediente } = identificacionDeposito(sol, impedimentos)
  const a = parseObjeto(sol.datosAnteriores)
  const p = parseObjeto(sol.datosPropuestos)
  const anterioresCompletos = Boolean(a && CAMPOS_ADMINISTRATIVOS.every(({ campo }) => a[campo] !== undefined))
  if (!anterioresCompletos) impedimentos.push(IMPEDIMENTO_SIN_DATOS_ACTUALES)
  if (!p) impedimentos.push('Los datos propuestos de la solicitud no están disponibles o no son legibles.')
  else if (!texto(p.motivoCambio)) impedimentos.push('Motivo de la modificación')
  if (sol.versionBaseVigente === false) {
    impedimentos.push(
      'La versión del depósito cambió después de registrarse la solicitud: los valores actuales ya no corresponden.'
    )
  } else if (sol.versionBaseVigente !== true) {
    impedimentos.push('Confirmación de que la versión del depósito sigue vigente.')
  }

  const filas: FilaRevision[] = [
    {
      campo: 'numeroDeposito',
      etiqueta: 'Número de depósito',
      actual: numeroDeposito,
      propuesto: 'Sin cambios (no modificable)',
      estado: 'no-modificable',
    },
    {
      campo: 'numeroExpediente',
      etiqueta: 'Expediente',
      actual: numeroExpediente,
      propuesto: 'Sin cambios (no modificable)',
      estado: 'no-modificable',
    },
  ]
  if (a) filas.push(...filasFinancieras(a, 'Sin cambios (no modificable)'))

  for (const { campo, etiqueta } of CAMPOS_ADMINISTRATIVOS) {
    const actual = a ? texto(a[campo]) : null
    const propuesto = p ? texto(p[campo]) : null
    if (p && !propuesto) impedimentos.push(`${etiqueta} propuesto`)
    filas.push({
      campo,
      etiqueta,
      actual: actual ?? SIN_VALOR,
      propuesto: propuesto ?? SIN_VALOR,
      estado: propuesto !== null && propuesto === actual ? 'sin-cambio' : 'cambia',
    })
  }

  // motivoDeposito y proveído: ausente = se conserva; null = se elimina; valor = se reemplaza.
  const motivoActual = a ? texto(a.motivoDeposito) : null
  if (p && Object.prototype.hasOwnProperty.call(p, 'motivoDeposito')) {
    const nuevo = texto(p.motivoDeposito)
    filas.push({
      campo: 'motivoDeposito',
      etiqueta: 'Motivo del depósito',
      actual: motivoActual ?? SIN_VALOR,
      propuesto: nuevo ?? 'Se elimina',
      estado: nuevo === motivoActual ? 'sin-cambio' : 'cambia',
    })
  } else {
    filas.push({
      campo: 'motivoDeposito',
      etiqueta: 'Motivo del depósito',
      actual: motivoActual ?? SIN_VALOR,
      propuesto: 'Se conserva',
      estado: 'sin-cambio',
    })
  }

  const proveidoActual = a && a.tieneProveido === true ? 'Adjunto' : a && a.tieneProveido === false ? 'Sin proveído' : SIN_VALOR
  // TASK-77J: UUID y hash se interpretan como una unidad; una combinación parcial no se presenta como eliminación.
  const cambioProveido: CambioProveido = p ? interpretarProveido(p) : 'conserva'
  if (cambioProveido === 'incompleto') impedimentos.push(IMPEDIMENTO_PROVEIDO_INCOMPLETO)
  const PROPUESTO_PROVEIDO: Record<CambioProveido, string> = {
    conserva: 'Se conserva',
    elimina: 'Se elimina',
    reemplaza: 'Se adjunta un nuevo proveído',
    incompleto: 'Incompleto: archivo y hash no coinciden (no aprobable)',
  }
  filas.push({
    campo: 'proveido',
    etiqueta: 'Proveído',
    actual: proveidoActual,
    propuesto: PROPUESTO_PROVEIDO[cambioProveido],
    estado: cambioProveido === 'conserva' ? 'sin-cambio' : 'cambia',
  })

  return { tipo: 'MODIFICACION_DEPOSITO', filas, impedimentos }
}

const revisarAnulacion = (sol: SolicitudCambio): RevisionSolicitud => {
  const impedimentos: string[] = []
  const { numeroDeposito, numeroExpediente } = identificacionDeposito(sol, impedimentos)
  const a = parseObjeto(sol.datosAnteriores)
  const estadoActual = a ? texto(a.estadoDeposito) : null
  if (!a || !estadoActual) impedimentos.push(IMPEDIMENTO_SIN_DATOS_ACTUALES)
  if (!texto(parseObjeto(sol.datosPropuestos)?.motivo)) impedimentos.push('Motivo de la anulación')

  const filas: FilaRevision[] = [
    { campo: 'numeroDeposito', etiqueta: 'Número de depósito', actual: numeroDeposito, propuesto: numeroDeposito, estado: 'no-modificable' },
    { campo: 'numeroExpediente', etiqueta: 'Expediente', actual: numeroExpediente, propuesto: numeroExpediente, estado: 'no-modificable' },
  ]
  const beneficiario = beneficiarioVisible(sol)
  if (beneficiario) {
    filas.push({ campo: 'beneficiario', etiqueta: 'Beneficiario', actual: beneficiario, propuesto: beneficiario, estado: 'no-modificable' })
  }
  if (a) filas.push(...filasFinancieras(a, 'Sin cambios'))
  // TASK-77H: la anulación no se aplica todavía; no se presenta el depósito como anulado.
  filas.push({
    campo: 'estadoDeposito',
    etiqueta: 'Estado del depósito',
    actual: estadoActual ? etiquetaEstado(estadoActual) : SIN_VALOR,
    propuesto: 'Sin cambios (aprobación suspendida)',
    estado: 'no-modificable',
  })
  return { tipo: 'ANULACION_DEPOSITO', filas, impedimentos }
}

/**
 * Construye la revisión de una solicitud de depósito. Devuelve `null` para tipos no revisables aquí
 * (p. ej. REVOCACION_ASOCIACION, que conserva su presentación propia).
 */
export const construirRevision = (sol: SolicitudCambio | null | undefined): RevisionSolicitud | null => {
  if (!sol) return null
  switch (sol.tipoCambio) {
    case 'ALTA_DEPOSITO':
      return revisarAlta(sol)
    case 'MODIFICACION_DEPOSITO':
      return revisarModificacion(sol)
    case 'ANULACION_DEPOSITO':
      return revisarAnulacion(sol)
    default:
      return null
  }
}

/** Número de depósito visible: el del depósito vinculado o, en un alta, el propuesto. */
export const numeroDepositoVisible = (sol: SolicitudCambio): string | null => {
  const vinculado = texto(sol.numeroDeposito)
  if (vinculado) return vinculado
  if (sol.tipoCambio === 'ALTA_DEPOSITO') {
    const propuesto = texto(parseObjeto(sol.datosPropuestos)?.numeroDeposito)
    return propuesto ? `${propuesto} (propuesto)` : null
  }
  return null
}
