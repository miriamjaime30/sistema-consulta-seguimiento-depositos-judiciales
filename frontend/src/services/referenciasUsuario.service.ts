import { apiClient } from './api.client'

/**
 * TASK-UX-03 (H): referencias legibles de los usuarios que actúan en la trazabilidad judicial.
 *
 * Las respuestas de judicial-service identifican a los actores solo por su UUID. identity-service expone
 * `GET /users/referencias?ids=…` (personal interno con permisos judiciales; hasta 50 ids por consulta), que
 * devuelve únicamente el nombre para mostrar (TASK-UX-03C (D3): no el nombre de usuario). Este módulo:
 * - agrupa en una sola petición los ids que piden los componentes montados en el mismo ciclo de render;
 * - guarda en caché cada resultado (incluido «no encontrado») durante la sesión del navegador;
 * - nunca expone el UUID en pantalla: si la referencia no puede resolverse, el componente muestra un texto neutral.
 */
export interface ReferenciaUsuarioApi {
  idUsuario: string
  /** Nombres y apellidos registrados; null si el usuario no tiene nombre registrado. */
  nombreCompleto: string | null
}

export const MAX_IDS_POR_CONSULTA = 50

type Resultado = ReferenciaUsuarioApi | null

const cache = new Map<string, Promise<Resultado>>()
let pendientes = new Map<string, { resolve: (r: Resultado) => void }>()
let programado = false

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const consultarLote = async (ids: string[]): Promise<Map<string, ReferenciaUsuarioApi>> => {
  const params = new URLSearchParams({ ids: ids.join(',') })
  const respuesta = await apiClient.get<ReferenciaUsuarioApi[]>(`/users/referencias?${params.toString()}`)
  const mapa = new Map<string, ReferenciaUsuarioApi>()
  if (Array.isArray(respuesta)) {
    for (const r of respuesta) {
      if (r && typeof r.idUsuario === 'string') mapa.set(r.idUsuario.toLowerCase(), r)
    }
  }
  return mapa
}

const vaciarPendientes = async () => {
  programado = false
  const lote = pendientes
  pendientes = new Map()
  const ids = [...lote.keys()]
  for (let i = 0; i < ids.length; i += MAX_IDS_POR_CONSULTA) {
    const parte = ids.slice(i, i + MAX_IDS_POR_CONSULTA)
    try {
      const mapa = await consultarLote(parte)
      for (const id of parte) lote.get(id)?.resolve(mapa.get(id) ?? null)
    } catch {
      // Error de red o de permisos: se libera la caché para reintentar en un próximo montaje.
      for (const id of parte) {
        cache.delete(id)
        lote.get(id)?.resolve(null)
      }
    }
  }
}

/** Resuelve la referencia legible de un usuario (agrupada y en caché). Devuelve null si no está disponible. */
export const resolverReferenciaUsuario = (id: string): Promise<Resultado> => {
  const clave = id.trim().toLowerCase()
  if (!UUID_REGEX.test(clave)) return Promise.resolve(null)
  const existente = cache.get(clave)
  if (existente) return existente
  const promesa = new Promise<Resultado>((resolve) => {
    pendientes.set(clave, { resolve })
  })
  cache.set(clave, promesa)
  if (!programado) {
    programado = true
    void Promise.resolve().then(vaciarPendientes)
  }
  return promesa
}

/** Valor ya resuelto en caché (sin consultar), para pintar sin parpadeo. */
const resueltos = new Map<string, Resultado>()
export const referenciaEnCache = (id: string): Resultado | undefined => resueltos.get(id.trim().toLowerCase())
export const recordarReferencia = (id: string, valor: Resultado) => {
  resueltos.set(id.trim().toLowerCase(), valor)
}

/** Solo para pruebas y cambio de sesión: olvida todas las referencias resueltas. */
export const limpiarCacheReferenciasUsuario = () => {
  cache.clear()
  resueltos.clear()
  pendientes = new Map()
  programado = false
}

/** Texto visible de una referencia: «Nombre Apellidos» o un texto neutral si no hay nombre registrado. */
export const textoReferenciaUsuario = (ref: ReferenciaUsuarioApi): string =>
  ref.nombreCompleto?.trim() || USUARIO_NO_IDENTIFICADO

export const USUARIO_NO_IDENTIFICADO = 'Usuario interno (nombre no disponible)'
