import { describe, expect, it } from 'vitest'
import { act, fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { createHash } from 'node:crypto'
import { readFileSync, readdirSync, statSync } from 'node:fs'
import { join } from 'node:path'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_FALTA_SECUENCIAL,
  MENSAJE_GUION_AUTOMATICO_AMBIGUO,
  MENSAJE_SEGMENTACION_AMBIGUA,
  MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA,
  comprobarGuionesAutomaticos,
  comprobarUnicidadFinal,
  conSaltoSeparador,
  descomponerNumeroExpediente,
  editarNumeroExpediente,
  editarNumeroExpedienteConProcedencia,
  errorNumeroExpediente,
  esNumeroExpedienteValido,
  interpretarNumeroExpediente,
  normalizarNumeroExpediente,
  procedenciaCoherente,
  procedenciaInicial,
  propagarProcedencia,
  segmentacionesCompatibles,
  separarSegmentoConProcedencia,
  separarSegmentoExpediente,
  textoDelUsuario,
  validarProcedencia,
  type ProcedenciaExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-16: procedencia de los separadores (A-1 y M-1 de la auditoría independiente de FIX-15) y mensajes de
 * la validación pública (B-1 y B-2).
 *
 * A-1: un guion que añadió la máscara («00999-2026-1A» → «00999-2026-1-A», forzado) era indistinguible, en la edición
 * siguiente, de uno escrito: un «1» a cualquier lado del guion daba «…-11-A» o «…-1-1A» y el número se completaba
 * aunque lo escrito, «…-11A2B-…», tiene dos lecturas. M-1: un corte sin ninguna lectura compatible contaba como forzado.
 *
 * Oráculo independiente: las propiedades reconstruyen el TEXTO LITERAL del usuario (lo que tecleó o pegó, en su orden)
 * y lo leen con una gramática propia de esta prueba; no usan la procedencia del módulo.
 *
 * Las pruebas del campo simulan en jsdom el orden de eventos; no sustituyen la verificación en un navegador real, en
 * un dispositivo táctil, con un IME real ni con «deshacer» nativo.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'

// ---------------------------------------------------------------- oráculo propio (gramática de ExpedienteValidator)
const GRAMATICA: ReadonlyArray<readonly [number, number, 'd' | 'l' | 'a']> = [
  [4, 6, 'd'], [4, 4, 'd'], [1, 2, 'd'], [2, 6, 'a'], [1, 5, 'l'], [1, 5, 'l'], [1, 3, 'd'],
]
const tipoAdmite = (tipo: 'd' | 'l' | 'a', c: string) =>
  tipo === 'd' ? /[0-9]/.test(c) : tipo === 'l' ? /[A-Z]/.test(c) : /[0-9A-Z]/.test(c)
const esSep = (c: string) => /^[\s\-_./\\,]$/.test(c)
/** Tramos del texto; null si tiene un hueco (dos separadores visibles seguidos). */
const tramosDe = (texto: string): string[] | null => {
  const interior = texto.toUpperCase().replace(/^[\s\-_./\\,]+|[\s\-_./\\,]+$/g, '')
  if (!interior) return []
  for (const racha of interior.match(/[\s\-_./\\,]+/g) ?? []) if ((racha.match(/[-_./\\,]/g) ?? []).length >= 2) return null
  return interior.split(/[\s\-_./\\,]+/)
}
/** Lecturas completas del texto compatibles con sus separadores (cada tramo, uno o más segmentos). */
const lecturas = (texto: string): string[] => {
  const tramos = tramosDe(texto)
  if (!tramos || tramos.length === 0) return []
  const out: string[] = []
  const recorrer = (t: number, pos: number, i: number, acumulado: string[]) => {
    if (t === tramos.length) {
      if (i === 7) out.push(acumulado.join('-'))
      return
    }
    if (i === 7) return
    const [min, max, tipo] = GRAMATICA[i]
    for (let largo = min; largo <= max && pos + largo <= tramos[t].length; largo += 1) {
      const s = tramos[t].slice(pos, pos + largo)
      if (![...s].every((c) => tipoAdmite(tipo, c))) break
      if (pos + largo === tramos[t].length) recorrer(t + 1, 0, i + 1, [...acumulado, s])
      else recorrer(t, pos + largo, i + 1, [...acumulado, s])
    }
  }
  recorrer(0, 0, 0, [])
  return out
}
const significativos = (t: string) => [...t].filter((c) => !esSep(c)).length
/** Posición del texto literal que corresponde a la posición p del campo (mismo hueco; tras sus separadores si p lo está). */
const posicionLiteral = (literal: string, valor: string, p: number): number => {
  const hueco = significativos(valor.slice(0, p))
  const derecha = p > 0 && esSep(valor[p - 1])
  let i = 0
  for (let vistos = 0; i < literal.length && vistos < hueco; i += 1) if (!esSep(literal[i])) vistos += 1
  if (derecha) while (i < literal.length && esSep(literal[i])) i += 1
  return i
}

// ---------------------------------------------------------------- simulación pura del campo (con procedencia)
interface Estado {
  v: string
  s: number
  e: number
  salto: number | null
  p: ProcedenciaExpediente
  /** Texto literal del usuario (oráculo): lo que tecleó o pegó, sin lo que decidió la máscara. */
  literal: string
  /**
   * El texto literal deja de ser exacto: una edición borró separadores escritos (la máscara puede reponerlos en el
   * borde, FIX-02/FIX-06/FIX-11) o dejó dos separadores seguidos (la máscara los fusiona). Esos estados no se juzgan
   * con el texto literal; los cubren las pruebas unitarias de la herencia y el banco del informe.
   */
  dudoso: boolean
}
const externo = (v: string, s = v.length, e = s): Estado => ({ v, s, e, salto: null, p: procedenciaInicial(v), literal: v, dudoso: false })
const mover = (st: Estado, s: number, e = s): Estado => ({ ...st, s, e, salto: null })
const editar = (st: Estado, crudo: string, cursor: number, suprimir = false) => {
  const opciones = { suprimir, seleccion: { inicio: st.s, fin: st.e }, saltoSeparador: st.salto }
  const { resultado, procedencia } = editarNumeroExpedienteConProcedencia(st.v, crudo, cursor, opciones, st.p)
  const r = conSaltoSeparador(st.v, crudo, cursor, opciones, resultado)
  return { r, procedencia }
}
const insertar = (st: Estado, texto: string) => {
  const { r, procedencia } = editar(st, st.v.slice(0, st.s) + texto + st.v.slice(st.e), st.s + texto.length)
  const i0 = posicionLiteral(st.literal, st.v, st.s)
  const i1 = Math.max(i0, posicionLiteral(st.literal, st.v, st.e))
  let literal = st.literal
  let dudoso = st.dudoso
  if (!r.rechazada && r.valor === st.v) {
    // La máscara absorbió la edición (p. ej. un separador tecleado sobre uno existente): el usuario solo confirma un
    // separador si en su texto no había ninguno en ese hueco.
    const soloSeparadores = texto !== '' && [...texto].every(esSep)
    const junto = (i0 > 0 && esSep(literal[i0 - 1])) || (i0 < literal.length && esSep(literal[i0]))
    if (soloSeparadores && !junto && st.s === st.e) literal = literal.slice(0, i0) + texto + literal.slice(i0)
  } else if (!r.rechazada) {
    if ([...st.literal.slice(i0, i1)].some(esSep)) dudoso = true
    literal = st.literal.slice(0, i0) + texto + st.literal.slice(i1)
    if (tramosDe(literal) === null) dudoso = true
  }
  const siguiente: Estado = r.rechazada
    ? { ...st, s: r.seleccionInicio, e: r.seleccionFin, salto: r.saltoSeparador ?? null }
    : { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin, salto: r.saltoSeparador ?? null, p: procedencia, literal, dudoso }
  return { st: siguiente, r }
}
const teclear = (st: Estado, texto: string) => {
  let rechazos = 0
  for (const c of texto) {
    const paso = insertar(st, c)
    if (paso.r.rechazada) rechazos += 1
    st = paso.st
  }
  return { st, rechazos }
}
const separar = (st: Estado) => {
  const { resultado: r, procedencia } = separarSegmentoConProcedencia(st.v, st.s, st.e, st.p)
  return { st: { ...st, v: r.valor, s: r.seleccionInicio, e: r.seleccionFin, salto: r.saltoSeparador ?? null, p: r.rechazada ? st.p : procedencia }, r }
}
const desdeCero = (texto: string) => teclear(externo(''), texto).st
/**
 * Juicio del oráculo sobre un estado con valor completo: 'ok' (única lectura del texto literal, igual al valor),
 * 'ambiguo' (dos o más lecturas: la máscara eligió), 'distinto' (la única lectura no es el valor), 'sin-lectura'
 * (ninguna lectura en la gramática del oráculo) o 'dudoso' (texto literal no exacto; no se juzga).
 */
const juzgar = (st: Estado): 'ok' | 'ambiguo' | 'distinto' | 'sin-lectura' | 'dudoso' => {
  if (st.dudoso) return 'dudoso'
  const ls = lecturas(st.literal)
  return ls.length >= 2 ? 'ambiguo' : ls.length === 0 ? 'sin-lectura' : ls[0] === st.v ? 'ok' : 'distinto'
}
/** Etiquetas legibles: '.' en letras y dígitos, 'U' o 'A' en cada separador. */
const etiquetas = (st: { v: string; p: ProcedenciaExpediente }) => [...st.v].map((_, i) => st.p[i] ?? '.').join('')
/** Construye una procedencia desde una cadena de etiquetas legibles. */
const proc = (texto: string): ProcedenciaExpediente => [...texto].map((c) => (c === 'U' || c === 'A' ? c : null))

// ======================================================================================================================
// 1. Reproducciones de la auditoría (funciones puras)
// ======================================================================================================================
describe('TASK-UX-04E-FIX-16 · reproducciones con funciones puras', () => {
  it('A-1/V1: el guion forzado de «00999-2026-1A» es automático y el «1» a cualquier lado se rechaza en la operación 2', () => {
    const st = desdeCero('00999-2026-1A')
    expect(st.v).toBe('00999-2026-1-A')
    expect(etiquetas(st)).toBe('.....U....U.A.')
    for (const posicion of [12, 13]) {
      const { st: tras, r } = insertar(mover(st, posicion), '1')
      expect(r.rechazada).toBe(true)
      expect(r.aviso).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
      expect(tras.v).toBe('00999-2026-1-A')
      expect([tras.s, tras.e]).toEqual([posicion, posicion])
      expect(tras.p).toEqual(st.p)
      // Lo que se completa después es lo que hay en el campo, sin ambigüedad.
      const final = teclear(mover(tras, tras.v.length), '2B-JR-CI-01').st
      expect(final.v).toBe('00999-2026-1-A2B-JR-CI-01')
      expect(lecturas(final.literal)).toEqual([final.v])
    }
  })

  it('V1b (errata en «00999-2026-1A2»): el «1» se rechaza a ambos lados del guion', () => {
    const st = desdeCero('00999-2026-1A2')
    for (const posicion of [12, 13]) {
      const { r } = insertar(mover(st, posicion), '1')
      expect(r.rechazada).toBe(true)
      expect(r.aviso).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
    }
  })

  it('E-2/M-1: el corte vacuo del paso 1 se acepta pero sigue siendo automático; el paso 2 se rechaza', () => {
    const paso1 = insertar(mover(externo('00999-2026-JR-CI-01'), 6, 12), '2026-0')
    expect(paso1.r.rechazada).toBe(false)
    expect(paso1.st.v).toBe('00999-2026-0-R-CI-01')
    expect(etiquetas(paso1.st)).toBe('.....U....U.A.U..U..')
    // Caso vacuo: lo escrito no tiene ninguna lectura compatible; R-R no decide y el guion no queda confirmado.
    expect(segmentacionesCompatibles(textoDelUsuario(paso1.st.v, paso1.st.p), false)).toEqual([])
    expect(comprobarGuionesAutomaticos(paso1.st.v, paso1.st.p)).toBeNull()
    const paso2 = insertar(mover(paso1.st, 12), '-01')
    expect(paso2.r.rechazada).toBe(true)
    expect(paso2.r.aviso).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
    expect(paso2.st.v).toBe('00999-2026-0-R-CI-01')
    // La lectura que habría elegido la máscara es una de dos.
    expect(lecturas('00999-2026-0-01R-CI-01')).toHaveLength(2)
  })

  it('recuperación: «Separar segmento» junto al guion lo confirma y después se escribe cualquiera de las dos lecturas', () => {
    const st = desdeCero('00999-2026-1A')
    const confirmado = separar(mover(st, 12)).st
    expect(confirmado.v).toBe('00999-2026-1-A')
    expect(etiquetas(confirmado)).toBe('.....U....U.U.')
    const once = teclear(mover(teclear(mover(confirmado, 12), '1').st, 15), '2B-JR-CI-01').st
    expect(once.v).toBe('00999-2026-11-A2B-JR-CI-01')
    const uno = teclear(mover(teclear(mover(confirmado, 13), '1').st, 15), '2B-JR-CI-01').st
    expect(uno.v).toBe('00999-2026-1-1A2B-JR-CI-01')
    expect(esNumeroExpedienteValido(once.v) && esNumeroExpedienteValido(uno.v)).toBe(true)
  })

  it('recuperación: un separador tecleado junto al guion (antes o después) también lo confirma', () => {
    const st = desdeCero('00999-2026-1A')
    for (const posicion of [12, 13]) {
      const { st: tras, r } = insertar(mover(st, posicion), '-')
      expect(r.rechazada).toBe(false)
      expect(tras.v).toBe('00999-2026-1-A')
      expect(etiquetas(tras)).toBe('.....U....U.U.')
    }
  })

  it('escribir el separador desde el principio sigue funcionando (ambas lecturas)', () => {
    expect(desdeCero('00999-2026-1-1A2B-JR-CI-01').v).toBe('00999-2026-1-1A2B-JR-CI-01')
    expect(desdeCero('00999-2026-11-A2B-JR-CI-01').v).toBe('00999-2026-11-A2B-JR-CI-01')
  })

  it('A-1 por selección: borrar el guion del usuario y reescribir no traslada su procedencia al guion automático', () => {
    // «-1» (guion del usuario + incidente) reemplazado por «11»: el guion 'U' borrado era interior a lo borrado; el
    // único guion que queda, «11|A», lo decidió la máscara. Lo escrito, «00999-202611A», admite «11-A» y «1-1A».
    const st = desdeCero('00999-2026-1A')
    const { r } = insertar(mover(st, 10, 12), '11')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
  })
})

// ======================================================================================================================
// 2. Propagación de la procedencia (unitarias)
// ======================================================================================================================
describe('TASK-UX-04E-FIX-16 · propagación de la procedencia por identidad de letras, dígitos y huecos', () => {
  it('tecla al final: el separador escrito es U y el que añade la máscara es A', () => {
    expect(etiquetas(desdeCero('00999-2026'))).toBe('.....U....')
    expect(etiquetas(desdeCero('00999-20260'))).toBe('.....U....A.')
    expect(etiquetas(desdeCero('00999 2026 0'))).toBe('.....U....U.')
  })

  it('pegado con separadores (U) y sin separadores (A donde corta la máscara)', () => {
    expect(etiquetas(insertar(externo(''), COMPLETO).st)).toBe('.....U....U.U....U..U..U..')
    const sinSeparador = insertar(externo('00999-'), '20260')
    expect(sinSeparador.st.v).toBe('00999-2026-0')
    expect(etiquetas(sinSeparador.st)).toBe('.....U....A.')
  })

  it('insertar a un lado u otro de un guion automático conserva su etiqueta en su hueco (no en su posición)', () => {
    const st = { v: '00999-2026-1-A', p: proc('.....U....U.A.') }
    const izquierda = propagarProcedencia(st.v, st.p, { inicio: 12, eliminado: '', insertado: '7' }, '00999-2026-17-A', '00999-2026-17-A')
    expect(etiquetas({ v: '00999-2026-17-A', p: izquierda })).toBe('.....U....U..A.')
    const derecha = propagarProcedencia(st.v, st.p, { inicio: 13, eliminado: '', insertado: '7' }, '00999-2026-1-7A', '00999-2026-1-7A')
    expect(etiquetas({ v: '00999-2026-1-7A', p: derecha })).toBe('.....U....U.A..')
  })

  it('reemplazo de una selección sin separadores y Retroceso/Supr sobre letra o dígito no cambian las etiquetas ajenas', () => {
    const st = desdeCero('00999-2026-1A2B-JR-CI-01')
    expect(etiquetas(st)).toBe('.....U....U.A...U..U..U..')
    const reemplazo = insertar(mover(st, 17, 19), 'SP').st
    expect(reemplazo.v).toBe('00999-2026-1-A2B-SP-CI-01')
    expect(etiquetas(reemplazo)).toBe(etiquetas(st))
    const retroceso = editar(mover(st, 25), st.v.slice(0, 24), 24)
    expect(retroceso.r.valor).toBe('00999-2026-1-A2B-JR-CI-0')
    expect(etiquetas({ v: retroceso.r.valor, p: retroceso.procedencia })).toBe('.....U....U.A...U..U..U.')
    const supr = editar(mover(st, 0), st.v.slice(1), 0, true)
    expect(supr.r.valor).toBe('0999-2026-1-A2B-JR-CI-01')
    expect(etiquetas({ v: supr.r.valor, p: supr.procedencia })).toBe('....U....U.A...U..U..U..')
  })

  it('una selección que incluye el guion automático: el nuevo separador del usuario sustituye al automático', () => {
    const st = desdeCero('00999-2026-1A2B-JR-CI-01')
    const { st: tras, r } = insertar(mover(st, 11, 14), '1-A')
    expect(r.rechazada).toBe(false)
    expect(tras.v).toBe('00999-2026-1-A2B-JR-CI-01')
    expect(etiquetas(tras)).toBe('.....U....U.U...U..U..U..')
  })

  it('valor sin cambios (la máscara absorbe la edición): se conservan las etiquetas', () => {
    const st = desdeCero('00999-2026-1A')
    const p = propagarProcedencia(st.v, st.p, { inicio: 12, eliminado: '-', insertado: '' }, '00999-2026-1A', st.v)
    expect(p).toEqual(st.p)
  })

  it('defensivo: edición incoherente o letras y dígitos no conservados → ningún separador identificable (A)', () => {
    const st = { v: '00999-2026-1-A', p: proc('.....U....U.U.') }
    const incoherente = propagarProcedencia(st.v, st.p, { inicio: 3, eliminado: 'X', insertado: '' }, '00999-2026-1A', '00999-2026-1-A2')
    expect(incoherente.filter((x) => x === 'U')).toEqual([])
    const noConserva = propagarProcedencia(st.v, st.p, { inicio: 14, eliminado: '', insertado: '2' }, '00999-2026-1-A2', '00999-2026-1-A3')
    expect(noConserva.filter((x) => x === 'U')).toEqual([])
  })

  it('metadatos ausentes, obsoletos o incoherentes equivalen a un valor sin metadatos (procedenciaInicial)', () => {
    const v = '00999-2026-1-A'
    expect(procedenciaCoherente(v, proc('.....U....U.A.'))).toBe(true)
    for (const malo of [undefined, null, proc('.....U....U.A'), proc('.....U....UAA.'), proc('U....U....U.A.')]) {
      expect(procedenciaCoherente(v, malo)).toBe(false)
      const conMalo = editarNumeroExpedienteConProcedencia(v, '00999-2026-11-A', 12, {}, malo)
      const sinMetadatos = editarNumeroExpedienteConProcedencia(v, '00999-2026-11-A', 12, {}, procedenciaInicial(v))
      expect(conMalo).toEqual(sinMetadatos)
    }
  })
})

// ======================================================================================================================
// 3. Herencia: solo con justificación
// ======================================================================================================================
describe('TASK-UX-04E-FIX-16 · herencia de la procedencia (solo justificada)', () => {
  it('FIX-06 H-3: reemplazar el hueco «--» por el segmento deja sus dos separadores como del usuario', () => {
    const { st, r } = insertar(mover(externo('00999--0-0501-JR-CI-01'), 5, 7), '2026')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(COMPLETO)
    expect(etiquetas(st)).toBe('.....U....U.U....U..U..U..')
  })

  it('FIX-03 M-01: borrar el año y reescribirlo en el hueco (varios pasos)', () => {
    let st = editar(mover(externo(COMPLETO), 5, 10), COMPLETO.slice(0, 5) + COMPLETO.slice(10), 5)
    let estado: Estado = { ...externo(st.r.valor, st.r.seleccionInicio), p: st.procedencia }
    expect(estado.v).toBe('00999--0-0501-JR-CI-01')
    expect(etiquetas(estado)).toBe('.....UU.U....U..U..U..')
    estado = teclear(estado, '2026').st
    expect(estado.v).toBe(COMPLETO)
    expect(etiquetas(estado)).toBe('.....U....U.U....U..U..U..')
    st = editar(mover(estado, 6), estado.v.slice(0, 6) + '1' + estado.v.slice(7), 7)
    expect(st.r.rechazada).toBe(false)
  })

  it('huecos múltiples: rellenar dos huecos «--», uno tras otro', () => {
    // FIX-15 exige rellenar primero el hueco del año (reemplazando «--») y después el del distrito (tecleando entre
    // sus dos guiones); ambos rellenos conservan los cuatro guiones del usuario.
    let st = insertar(mover(externo('00999--0--JR-CI-01'), 5, 7), '2026').st
    expect(st.v).toBe('00999-2026-0--JR-CI-01')
    expect(etiquetas(st)).toBe('.....U....U.UU..U..U..')
    st = teclear(mover(st, 13), '0501').st
    expect(st.v).toBe(COMPLETO)
    expect(etiquetas(st)).toBe('.....U....U.U....U..U..U..')
  })

  it('FIX-11 «reponeSeparador»: seleccionar «2024-» y pegar «2026» repone el separador del usuario en su borde', () => {
    const { st, r } = insertar(mover(externo('00999-2024-1-0501-JR-CI-01'), 6, 11), '2026')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe('00999-2026-1-0501-JR-CI-01')
    expect(etiquetas(st)).toBe('.....U....U.U....U..U..U..')
  })

  it('un separador del usuario INTERIOR a lo borrado no se hereda cuando se inserta texto: el corte queda A', () => {
    const { st, r } = insertar(mover(externo(COMPLETO), 22, 25), '0')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe('00999-2026-0-0501-JR-C-01')
    // «C|0» lo decide la máscara (forzado: una letra y un dígito); no es el separador «I-0» que borró el usuario.
    expect(etiquetas(st)).toBe('.....U....U.U....U..U.A..')
  })

  it('sin separadores del usuario borrados no hay herencia; los escritos en lo insertado consumen el cupo', () => {
    const base = { v: '00999-2026-1-A', p: proc('.....U....U.A.') }
    // Reemplazar el incidente: no se borra ningún separador 'U'; el guion automático sigue siendo A.
    const sinBorrar = propagarProcedencia(base.v, base.p, { inicio: 11, eliminado: '1', insertado: '7' }, '00999-2026-7-A', '00999-2026-7-A')
    expect(etiquetas({ v: base.v, p: sinBorrar })).toBe('.....U....U.A.')
    // Se borra el separador del usuario de la izquierda, pero el usuario escribe otro: cupo 0, no hay herencia.
    const conEscrito = propagarProcedencia(
      '00999-2026-1-A', proc('.....U....U.A.'), { inicio: 10, eliminado: '-1', insertado: '-7' }, '00999-2026-7-A', '00999-2026-7-A'
    )
    expect(etiquetas({ v: '00999-2026-7-A', p: conEscrito })).toBe('.....U....U.A.')
  })

  it('una sustitución que no viene del usuario («deshacer», corrector) no hereda ni etiqueta U lo insertado', () => {
    const p = propagarProcedencia('00999--0', proc('.....UU.'), { inicio: 5, eliminado: '--', insertado: '-2026-' }, '00999-2026-0', '00999-2026-0', 'A')
    expect(etiquetas({ v: '00999-2026-0', p })).toBe('.....A....A.')
  })
})

// ======================================================================================================================
// 4. Reglas R-R, M-1 y R-F
// ======================================================================================================================
describe('TASK-UX-04E-FIX-16 · reglas R-R, M-1 y R-F', () => {
  it('R-R revisa también un guion automático ANTIGUO que deja de ser forzado', () => {
    // El guion «1|A» era forzado al crearse; con «11A» ya no lo es.
    expect(validarProcedencia('00999-2026-1-A', proc('.....U....U.A.'))).toBeNull()
    expect(comprobarGuionesAutomaticos('00999-2026-11-A', proc('.....U....U..A.'))).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
    expect(comprobarGuionesAutomaticos('00999-2026-11-A', proc('.....U....U..U.'))).toBeNull()
  })

  it('M-1: sin ninguna lectura compatible, R-R no rechaza ni confirma (el guion sigue siendo A)', () => {
    const v = '00999-2026-0-R-CI-01'
    const p = proc('.....U....U.A.U..U..')
    expect(segmentacionesCompatibles(textoDelUsuario(v, p), false)).toEqual([])
    expect(validarProcedencia(v, p)).toBeNull()
    const { st } = insertar({ ...externo(v, 15), p }, 'I')
    expect(st.p[12]).toBe('A')
  })

  it('huecos (inicial o «--»): las reglas no se aplican hasta rellenarlos', () => {
    expect(validarProcedencia('-2026-0-0501', proc('U....A.U....'))).toBeNull()
    expect(validarProcedencia('00999--0-1-A', proc('.....UU.U.A.'))).toBeNull()
  })

  it('R-F aislada: un valor completo con dos lecturas compatibles con los separadores del usuario se rechaza', () => {
    const v = '00999-2026-11-A2B-JR-CI-01'
    expect(comprobarUnicidadFinal(v, proc('.....U....U..A...U..U..U..'))).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
    expect(comprobarUnicidadFinal(v, procedenciaInicial(v))).toBeNull()
    // R-F no actúa sobre valores parciales (eso lo hace R-R).
    expect(comprobarUnicidadFinal('00999-2026-11-A', proc('.....U....U..A.'))).toBeNull()
  })

  it('R-F es redundante con R-R en valores completos: rechazan exactamente lo mismo (y nunca hay 0 lecturas)', () => {
    let casos = 0
    let rechazos = 0
    const objetivos = [
      COMPLETO, '00999-2026-11-A2B-JR-CI-01', '00999-2026-1-1A2B-JR-CI-01', '00123-2024-15-1A2B-SP-PE-005',
      '123456-2024-12-AY01-SP-PE-005', '0001-2020-1-05-J-C-1', '00999-2026-10-JR-C-I-01', '44444-2025-7-LIMA-SA-FA-3',
      '00999-2026-0-AY01-JR-CI-01', '00999-2026-5-0501-JR-CI-01', '00999-2026-0-01-JR-CI-01', '99999-2000-99-ABCDEF-A-B-999',
    ]
    for (const v of objetivos) {
      const posiciones = [...v].map((c, i) => (c === '-' ? i : -1)).filter((i) => i >= 0)
      for (let mascara = 0; mascara < 1 << posiciones.length; mascara += 1) {
        const p = [...v].map((c, i) => (c !== '-' ? null : mascara & (1 << posiciones.indexOf(i)) ? 'A' : 'U')) as ProcedenciaExpediente
        const rr = comprobarGuionesAutomaticos(v, p)
        const rf = comprobarUnicidadFinal(v, p)
        expect(rr === null).toBe(rf === null)
        expect(segmentacionesCompatibles(textoDelUsuario(v, p), true, 4096)!.length).toBeGreaterThanOrEqual(1)
        casos += 1
        if (rf) rechazos += 1
      }
    }
    expect(casos).toBe(12 * 64)
    expect(rechazos).toBeGreaterThan(50)
  })

  it('las reglas solo rechazan ediciones que el núcleo acepta: nunca aceptan una que FIX-15 rechace', () => {
    // Con la procedencia por defecto el resultado coincide con la función pública de siempre (misma forma).
    for (const [anterior, crudo, cursor] of [
      ['00999-2026-11', '00999-2026-11A', 14],
      ['00999-2026-0-0501-JR-CI-01', '00999-2026-0-0501-JR-CI-01X', 27],
      ['', '00999-2026-11A2B-JR-CI-01', 25],
    ] as const) {
      const r = editarNumeroExpediente(anterior, crudo, cursor)
      expect(r.rechazada).toBe(true)
      expect(editarNumeroExpedienteConProcedencia(anterior, crudo, cursor, {}, procedenciaInicial(anterior)).resultado).toEqual(r)
    }
  })
})

// ======================================================================================================================
// 5. API: compatibilidad y auditoría de las llamadas
// ======================================================================================================================
describe('TASK-UX-04E-FIX-16 · compatibilidad de la API y rutas de edición', () => {
  const CLAVES = new Set(['valor', 'seleccionInicio', 'seleccionFin', 'rechazada', 'aviso', 'saltoSeparador'])
  it('editarNumeroExpediente y separarSegmentoExpediente conservan firma y forma (sin campo de procedencia)', () => {
    const r = editarNumeroExpediente('00999-202', '00999-2026', 10)
    expect(r).toEqual({ valor: '00999-2026', seleccionInicio: 10, seleccionFin: 10, rechazada: false })
    expect(Object.keys(separarSegmentoExpediente('00999', 5)).every((k) => CLAVES.has(k))).toBe(true)
    for (const [a, c, k] of [['00999-2026-1', '00999-2026-1A', 13], ['', COMPLETO, 26], [COMPLETO, '00999-2026-0-0501-JR-I-01', 22]] as const) {
      expect(Object.keys(editarNumeroExpediente(a, c, k)).every((x) => CLAVES.has(x))).toBe(true)
    }
  })

  it('las funciones públicas equivalen a las «ConProcedencia» con la procedencia de un valor sin metadatos', () => {
    for (const b of [COMPLETO, '00999-2026-JR-CI-01', '00999--0-0501-JR-CI-01', '00999-2026-1', '']) {
      for (let a = 0; a <= b.length; a += 1) {
        for (const t of ['1', 'A', '-', '0501-', '11A']) {
          const crudo = b.slice(0, a) + t + b.slice(a)
          expect(editarNumeroExpediente(b, crudo, a + t.length)).toEqual(
            editarNumeroExpedienteConProcedencia(b, crudo, a + t.length, {}, procedenciaInicial(b)).resultado
          )
        }
        expect(separarSegmentoExpediente(b, a)).toEqual(separarSegmentoConProcedencia(b, a, a, procedenciaInicial(b)).resultado)
      }
    }
  })

  /** Archivos de código de producción (sin pruebas). */
  const fuentes = (dir: string): string[] =>
    readdirSync(dir).flatMap((nombre) => {
      const ruta = join(dir, nombre)
      if (statSync(ruta).isDirectory()) return nombre === 'test' ? [] : fuentes(ruta)
      return /\.(ts|tsx)$/.test(nombre) ? [ruta] : []
    })
  const SRC = join(__dirname, '..')

  it('auditoría: solo el campo edita el número, y lo hace siempre con las variantes «ConProcedencia»', () => {
    const llamadas: string[] = []
    for (const ruta of fuentes(SRC)) {
      if (ruta.endsWith(join('utils', 'numeroExpediente.ts'))) continue
      const codigo = readFileSync(ruta, 'utf8')
      for (const m of codigo.matchAll(/\b(editarNumeroExpediente\w*|separarSegmento\w*Expediente|separarSegmentoConProcedencia)\s*\(/g)) {
        llamadas.push(`${ruta.slice(SRC.length + 1).replace(/\\/g, '/')}: ${m[1]}`)
      }
    }
    expect(llamadas.sort()).toEqual([
      'components/judicial/NumeroExpedienteInput.tsx: editarNumeroExpedienteConProcedencia',
      'components/judicial/NumeroExpedienteInput.tsx: separarSegmentoConProcedencia',
    ])
  })

  it('auditoría: todos los usos del campo le dan un `id` o un `name` (clave estable del campo lógico)', () => {
    const usos: string[] = []
    for (const ruta of fuentes(SRC)) {
      const codigo = readFileSync(ruta, 'utf8')
      for (const m of codigo.matchAll(/<NumeroExpedienteInput\b([^>]*?)\/?>/gs)) {
        usos.push(`${ruta.slice(SRC.length + 1).replace(/\\/g, '/')}: ${/\b(id|name)=/.test(m[1]) ? 'con clave' : 'SIN CLAVE'}`)
      }
    }
    expect(usos.length).toBe(5)
    expect(usos.filter((u) => u.endsWith('SIN CLAVE'))).toEqual([])
  })
})

// ======================================================================================================================
// 6. Propiedades sobre secuencias (oráculo: texto literal del usuario)
// ======================================================================================================================
/** xorshift32 determinista. */
const azarDe = (semilla: number) => {
  let x = semilla >>> 0 || 1
  return () => {
    x ^= x << 13
    x >>>= 0
    x ^= x >>> 17
    x ^= x << 5
    x >>>= 0
    return x / 4294967296
  }
}

/** Acumula los veredictos del oráculo; solo 'ambiguo' y 'distinto' son fallos. */
const nuevoBalance = () => {
  const cuenta = { ok: 0, ambiguo: 0, distinto: 0, 'sin-lectura': 0, dudoso: 0 }
  const problemas: string[] = []
  const sinLectura: string[] = []
  return {
    cuenta,
    problemas,
    sinLectura,
    revisar(st: Estado, traza: string) {
      if (!esNumeroExpedienteValido(st.v)) return
      const veredicto = juzgar(st)
      cuenta[veredicto] += 1
      const linea = `${traza} → ${st.v}; literal «${st.literal}»: ${lecturas(st.literal).join(' | ')}`
      if (veredicto === 'ambiguo' || veredicto === 'distinto') problemas.push(linea)
      if (veredicto === 'sin-lectura') sinLectura.push(linea)
    },
    informar(nombre: string) {
      console.info(`[FIX-16 oráculo] ${nombre}: ${JSON.stringify(cuenta)}`)
    },
  }
}

describe('TASK-UX-04E-FIX-16 · propiedades sobre secuencias', () => {
  it('corrección de una errata (3 operaciones, ambos lados del guion): ningún completado con lectura ambigua', () => {
    const azar = azarDe(20261216)
    const de = (alfabeto: string, n: number) => Array.from({ length: n }, () => alfabeto[Math.floor(azar() * alfabeto.length)]).join('')
    const objetivos = [
      ['00999', '2026', '11', 'A2B', 'JR', 'CI', '01'], ['00999', '2026', '1', '1A2B', 'JR', 'CI', '01'],
      ['00999', '2026', '10', 'JR', 'C', 'I', '01'], ['00999', '2026', '0', '0501', 'JR', 'CI', '01'],
      ['00123', '2024', '15', '1A2B', 'SP', 'PE', '005'], ['123456', '2024', '12', 'AY01', 'SP', 'PE', '005'],
    ]
    for (let i = 0; i < 6; i += 1) {
      objetivos.push([de('0123456789', 4 + Math.floor(azar() * 3)), de('0123456789', 4), de('0123456789', 1 + Math.floor(azar() * 2)),
        de('0123456789ABJRZ', 1) + de('ABJRZ0123456789', 1 + Math.floor(azar() * 3)), de('ABCIJRSPZ', 1 + Math.floor(azar() * 3)),
        de('ABCIJRSPZ', 1 + Math.floor(azar() * 3)), de('0123456789', 1 + Math.floor(azar() * 3))])
    }
    let casos = 0
    const balance = nuevoBalance()
    for (const seg of objetivos) {
      for (const omitidos of [0, 1, 2, 4, 8, 16, 32, 6, 24, 63]) {
        const texto = seg.reduce((t, s, k) => (k === 0 ? s : t + ((omitidos >> (k - 1)) & 1 ? '' : '-') + s), '')
        const posicionesSig = [...texto].map((c, i) => (esSep(c) ? -1 : i)).filter((i) => i > 0)
        for (const q of posicionesSig) {
          // Hasta el carácter siguiente al omitido, sin él; insertarlo en su sitio (a la izquierda y a la derecha de un
          // guion, si lo hay); terminar de teclear.
          let corte = q + 1
          while (corte < texto.length && esSep(texto[corte])) corte += 1
          corte = Math.min(texto.length, corte + 1)
          const inicial = teclear(externo(''), texto.slice(0, q) + texto.slice(q + 1, corte)).st
          const g = significativos(texto.slice(0, q))
          const lados = new Set<number>()
          for (let p = 0, vistos = 0; p <= inicial.v.length; p += 1) {
            if (vistos === g) lados.add(p)
            if (p < inicial.v.length && !esSep(inicial.v[p])) vistos += 1
            if (vistos > g) break
          }
          for (const p of lados) {
            casos += 1
            const tras = teclear(mover(inicial, p), texto[q]).st
            balance.revisar(tras, `${texto} (omite ${q}, en ${p})`)
            const final = teclear(mover(tras, tras.v.length), texto.slice(corte)).st
            balance.revisar(final, `${texto} (omite ${q}, en ${p}) + resto`)
          }
        }
      }
    }
    balance.informar('errata')
    expect(casos).toBeGreaterThan(2000)
    expect(balance.cuenta.ok).toBeGreaterThan(300)
    expect(balance.problemas).toEqual([])
    expect(balance.sinLectura).toEqual([])
  }, 300000)

  it('guion automático + inserción contigua (2 y 3 operaciones): ningún completado con lectura ambigua', () => {
    const bases = ['00999-2026-1A', '00999-2026-1A2', '00999-2026-0-0501JR', '00999-20260', '00999-2026-0-0501-JRCI', '00123-2024-15-1A2B-SPPE',
      '00999-2026-1A2B-JR', '123456-2024-12-AY01SP', '00999-20261-A2B', '00999-2026-10JR']
    const textos = ['1', '0', 'A', 'J', '5', '11', '-', 'A2', '0-', '1A']
    const finales = ['', '2B-JR-CI-01', '-JR-CI-01', 'JR-CI-01', 'B-JR-CI-01', '-CI-01', 'CI-01', '01', '-01', '0501-JR-CI-01']
    let operaciones = 0
    const balance = nuevoBalance()
    const revisar = balance.revisar
    for (const b of bases) {
      const { st } = teclear(externo(''), b)
      for (let p = 0; p <= st.v.length; p += 1) {
        for (const t of textos) {
          const segunda = insertar(mover(st, p), t).st
          operaciones += 1
          revisar(segunda, `${b} + «${t}» en ${p}`)
          for (const f of finales) {
            if (!f) continue
            const tercera = teclear(mover(segunda, segunda.v.length), f).st
            operaciones += 1
            revisar(tercera, `${b} + «${t}» en ${p} + «${f}»`)
          }
        }
      }
    }
    balance.informar('contigua')
    expect(operaciones).toBeGreaterThan(10000)
    expect(balance.cuenta.ok).toBeGreaterThan(500)
    expect(balance.problemas).toEqual([])
    expect(balance.sinLectura).toEqual([])
  }, 300000)

  it('teclear frente a pegar en medio del texto: teclear nunca completa una lectura ambigua', () => {
    const bases = [COMPLETO, '00999-2026-JR-CI-01', '00999-2026-0501-JR-CI-01', '00999-2026-11-A2B-JR-CI-01', '00999-2026-1-1A2B-JR-CI-01',
      '00123-2024-15-1A2B-SP-PE-005', '00999-2026-0-AY01-JR-CI-01', '00999-2026-1-A2B-JR-CI-01']
    const textos = ['10', '11', '01', '1A', '0A', '11A', '10J', '1A2', '2026', '1-1', '11-', '-11', 'A2', '01A']
    let casos = 0
    const balance = nuevoBalance()
    for (const b of bases) {
      for (let a = 0; a <= b.length; a += 1) {
        for (let z = a; z <= Math.min(b.length, a + 6); z += 1) {
          for (const t of textos) {
            casos += 1
            const tecleado = teclear(mover(externo(b), a, z), t).st
            if (tecleado.v !== b) balance.revisar(tecleado, `${b} [${a},${z}) «${t}»`)
          }
        }
      }
    }
    balance.informar('teclear-pegar')
    expect(casos).toBeGreaterThan(10000)
    expect(balance.cuenta.ok).toBeGreaterThan(500)
    expect(balance.problemas).toEqual([])
    expect(balance.sinLectura).toEqual([])
  }, 300000)

  it('paseos aleatorios de 3 operaciones: ningún valor completo distinto de la única lectura del texto literal', () => {
    const azar = azarDe(161616)
    const iniciales = [externo(COMPLETO), externo('00999-2026-JR-CI-01'), desdeCero('00999-2026-1A'), desdeCero('00999-20260-0501-JR-CI01'),
      desdeCero('00999-2026-1A2B-JR-CI'), externo('00999--0-0501-JR-CI-01'), desdeCero('00123-2024-15-1A2B-SPPE')]
    const textos = ['0', '1', 'A', '-', '11', '1A', '-01', '0501-', 'JR', '2B-JR-CI-01', '']
    const balance = nuevoBalance()
    for (let n = 0; n < 4000; n += 1) {
      let st = iniciales[Math.floor(azar() * iniciales.length)]
      for (let k = 0; k < 3; k += 1) {
        const a = Math.floor(azar() * (st.v.length + 1))
        const z = Math.min(st.v.length, a + Math.floor(azar() * 3))
        const t = textos[Math.floor(azar() * textos.length)]
        if (t === '' && a === z) continue
        st = insertar(mover(st, a, z), t).st
        balance.revisar(st, `paseo ${n}, paso ${k + 1}`)
      }
    }
    balance.informar('paseos')
    expect(balance.cuenta.ok).toBeGreaterThan(300)
    expect(balance.problemas).toEqual([])
    expect(balance.sinLectura).toEqual([])
  }, 300000)
})

// ======================================================================================================================
// 7. Falsos rechazos: mismos resultados que FIX-15 en operaciones legítimas
// ======================================================================================================================
describe('TASK-UX-04E-FIX-16 · sin falsos rechazos nuevos', () => {
  /**
   * Referencia calculada con el código ANTERIOR a FIX-16 (copia exacta de FIX-15) y el mismo código de generación, fuera
   * del repositorio (`legitimas_referencia.mjs`, ver el informe de FIX-16). Se compara el resultado COMPLETO de cada
   * operación (valor, selección, rechazo, aviso y salto) mediante su resumen SHA-256.
   *
   * H-01 (diagnóstico forense de FIX-16): los resúmenes se recalcularon con la implementación H-01 (`motivoInsercion`),
   * con todos los campos, mensaje incluido. Respecto a FIX-15 (unPaso `e6ae68cc…29c64ccd`, escrituras
   * `0eb39839…722c2b925`) difieren SOLO en los 192 cambios de mensaje de `diferencias_referencia.txt` (12 en unPaso, 180
   * en los pegados de escrituras): «El carácter … no es válido…» pasa a `MENSAJE_SEGMENTACION_AMBIGUA` en textos que la
   * validación persistente ya declara ambiguos. Valor, selección, rechazo, salto, trazas y recuentos no cambian.
   */
  const REFERENCIA_FIX15 = {
    // H-01: 12 de las 27857 operaciones cambian solo el aviso (ver el comentario anterior).
    unPaso: { operaciones: 27857, aceptadas: 6848, sha256: '0870a8c23f3fa0385400d7959bbbefabf64b98a2f603bfd6c9c510f8a8d8ccb7' },
    // H-01: 180 de los 1024 pegados cambian solo el aviso; las trazas de escritura son idénticas.
    escrituras: { textos: 1024, completasEscritas: 72, completasPegadas: 74, sha256: 'cdce0ecdfe787eebb9b6af98a8f2e4a09b9abd46ddd3bc7671795d5fa57b88b9' },
  }

  // ---- inicio del código de generación (idéntico al de la referencia) ----
  const BASES_LEGITIMAS = ['00999-2026-0-0501-JR-CI-01', '00999-2026-JR-CI-01', '00999-2026-0-JR-CI-01', '00999-2026-0501-JR-CI-01', '00999-2026-11-A2B-JR-CI-01', '123456-2024-12-AY01-SP-PE-005', '0001-2020-1-05-J-C-1', '00999-2026', '00999-2026-1', '00999-2026-0-0501-JR', '', '00999', '009992026-0501-JR-CI', '00999-20260501-JR-CI-01', '00999--0-0501-JR-CI-01', '00999-2026-0--JR-CI-01', '-2026-0-0501-JR-CI-01', '00123-2024-15-1A2B-SP-PE-005', '00999-2026-0-0501-JR--01', '00999-2026-1-A2B-01']
  const TEXTOS_LEGITIMOS = ['0', '1', '9', 'A', 'J', '-', ' ', '2026', '-0501-', '0501-', '-01', '0-', 'JR-', '1A', 'A2B', '15']
  const OBJETIVOS_LEGITIMOS = [
    ['00999', '2026', '0', '0501', 'JR', 'CI', '01'], ['00999', '2026', '11', 'A2B', 'JR', 'CI', '01'], ['00999', '2026', '1', '1A2B', 'JR', 'CI', '01'],
    ['00123', '2024', '15', '1A2B', 'SP', 'PE', '005'], ['123456', '2024', '12', 'AY01', 'SP', 'PE', '005'], ['0001', '2020', '1', '05', 'J', 'C', '1'],
    ['00999', '2026', '10', 'JR', 'C', 'I', '01'], ['44444', '2025', '7', 'LIMA', 'SA', 'FA', '3'],
  ]
  const separadoresLegitimos = (seg: string[], mascara: number, sep: string) => seg.reduce((t, s, k) => (k === 0 ? s : t + ((mascara >> (k - 1)) & 1 ? '' : sep) + s), '')
  // ---- fin del código de generación ----

  type Forma = [string, number, number, boolean, string | null, number | null]
  const forma = (r: ReturnType<typeof editarNumeroExpediente>): Forma => [r.valor, r.seleccionInicio, r.seleccionFin, r.rechazada, r.aviso ?? null, r.saltoSeparador ?? null]
  const resumen = (x: unknown) => createHash('sha256').update(JSON.stringify(x)).digest('hex')
  const editarLegitimo = (v: string, p: ProcedenciaExpediente, crudo: string, cursor: number, sel: { inicio: number; fin: number } | null, suprimir: boolean, salto: number | null = null) => {
    const op = { seleccion: sel, saltoSeparador: salto, suprimir }
    const { resultado, procedencia } = editarNumeroExpedienteConProcedencia(v, crudo, cursor, op, p)
    return { r: conSaltoSeparador(v, crudo, cursor, op, resultado), p: procedencia }
  }

  it('barrido de una operación (teclas, pegados, reemplazos, Retroceso, Supr y «Separar»): resultados idénticos', () => {
    const unPaso: Forma[] = []
    let aceptadas = 0
    for (const b of BASES_LEGITIMAS) for (let a = 0; a <= b.length; a++) for (let z = a; z <= Math.min(b.length, a + 3); z++) {
      const sel = a === z ? null : { inicio: a, fin: z }
      const casos: [string, number, boolean][] = TEXTOS_LEGITIMOS.map((t) => [b.slice(0, a) + t + b.slice(z), a + t.length, false])
      if (a === z) {
        if (a > 0) casos.push([b.slice(0, a - 1) + b.slice(a), a - 1, false])
        if (a < b.length) casos.push([b.slice(0, a) + b.slice(a + 1), a, true])
      } else casos.push([b.slice(0, a) + b.slice(z), a, true])
      for (const [crudo, cursor, suprimir] of casos) {
        const { r } = editarLegitimo(b, procedenciaInicial(b), crudo, cursor, sel, suprimir)
        if (!r.rechazada) aceptadas++
        unPaso.push(forma(r))
      }
      const s = separarSegmentoConProcedencia(b, a, z, procedenciaInicial(b)).resultado
      if (!s.rechazada) aceptadas++
      unPaso.push(forma(s))
    }
    expect({ operaciones: unPaso.length, aceptadas, sha256: resumen(unPaso) }).toEqual(REFERENCIA_FIX15.unPaso)
  }, 300000)

  it('escritura de una pasada (con la procedencia encadenada) y pegado completo: resultados idénticos', () => {
    const escrituras: unknown[] = []
    let completasEscritas = 0
    let completasPegadas = 0
    for (const seg of OBJETIVOS_LEGITIMOS) for (let mascara = 0; mascara < 64; mascara++) for (const sep of ['-', ' ']) {
      const texto = separadoresLegitimos(seg, mascara, sep)
      let v = ''
      let p: ProcedenciaExpediente = []
      let salto: number | null = null
      const traza: string[] = []
      for (const c of texto) {
        const { r, p: p2 } = editarLegitimo(v, p, v + c, v.length + 1, null, false, salto)
        traza.push(r.rechazada ? '×' : r.valor)
        if (!r.rechazada) {
          v = r.valor
          p = p2
        }
        salto = r.saltoSeparador ?? null
      }
      if (esNumeroExpedienteValido(v)) completasEscritas++
      const { r: pegado } = editarLegitimo('', [], texto, texto.length, null, false)
      if (!pegado.rechazada && esNumeroExpedienteValido(pegado.valor)) completasPegadas++
      escrituras.push([texto, traza, forma(pegado)])
    }
    expect({ textos: escrituras.length, completasEscritas, completasPegadas, sha256: resumen(escrituras) }).toEqual(REFERENCIA_FIX15.escrituras)
  }, 300000)
})

// ======================================================================================================================
// 8. Validación pública: B-1 y B-2
// ======================================================================================================================
describe('TASK-UX-04E-FIX-16 · validación pública (B-1, B-2)', () => {
  it('B-1: «00999-2026-0-01R-CI-01» (dos lecturas) se indica como ambiguo, no como un carácter inválido', () => {
    const texto = '00999-2026-0-01R-CI-01'
    expect(lecturas(texto)).toEqual(['00999-2026-0-01-R-CI-01', '00999-2026-0-01R-C-I-01'])
    const r = interpretarNumeroExpediente(texto)
    expect(r.estado).toBe('invalido')
    expect(r.tipoError).toBe('ambiguo')
    expect(r.motivo).toBe(MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA)
    expect(texto[r.posicionError!]).toBe('1')
    expect(errorNumeroExpediente(texto)).toBe(MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA)
    expect(normalizarNumeroExpediente(texto)).toBeNull()
    expect(descomponerNumeroExpediente(texto)).toBeNull()
  })

  it('B-2: la validación persistente nunca usa el texto de una edición rechazada', () => {
    for (const texto of ['00999-2026-11A2B-JR-CI-01', '00999-2026-10JR-JR-CI-01', '00999-2026-0-01R-CI-01']) {
      const mensaje = errorNumeroExpediente(texto, { exigirCompleto: true })
      expect(mensaje).toBe(MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA)
      expect(mensaje).not.toMatch(/^No se modificó el campo/)
    }
    expect(MENSAJE_SEGMENTACION_AMBIGUA).toMatch(/^No se modificó el campo/)
    expect(MENSAJE_GUION_AUTOMATICO_AMBIGUO).toMatch(/^No se modificó el campo/)
  })

  it('corpus: solo `caracter` e `incompleto` con dos o más lecturas cambian de mensaje; `separar` lo conserva; la validez no cambia', () => {
    const azar = azarDe(161616)
    const de = (a: string, n: number) => Array.from({ length: n }, () => a[Math.floor(azar() * a.length)]).join('')
    const reclasificados: Record<string, number> = {}
    let conservadosSeparar = 0
    const problemas: string[] = []
    for (let i = 0; i < 8000; i += 1) {
      const s = [de('0123456789', 5), '2026', de('0123456789', 1 + Math.floor(azar() * 2)), de('0123456789ABJR', 2 + Math.floor(azar() * 3)), de('ABCIJR', 1 + Math.floor(azar() * 3)), de('ABCIJR', 1 + Math.floor(azar() * 3)), de('0123456789', 2)]
      let t = s[0]
      for (let k = 1; k < 7; k += 1) t += (azar() < 0.35 ? '' : '-') + s[k]
      const r = interpretarNumeroExpediente(t)
      const compatibles = segmentacionesCompatibles(t, true, 2) ?? []
      const mensaje = errorNumeroExpediente(t, { exigirCompleto: true })
      // La validez no cambia: completo ⇔ válido ⇔ exactamente una lectura compatible con los separadores.
      if (esNumeroExpedienteValido(t) !== (r.estado === 'completo')) problemas.push(`validez ${t}`)
      if (r.estado === 'completo' && compatibles.length !== 1) problemas.push(`completo con ${compatibles.length} lecturas ${t}`)
      // B-1: ningún `caracter` ni `incompleto` con dos o más lecturas completas compatibles.
      if (r.estado === 'invalido' && (r.tipoError === 'caracter' || r.tipoError === 'incompleto') && compatibles.length >= 2) problemas.push(`B-1 ${t}`)
      if (r.tipoError === 'ambiguo') {
        if (compatibles.length < 2) problemas.push(`ambiguo sin dos lecturas ${t}`)
        // B-2: con separadores escritos, el mensaje es el de validación (sin ninguno se conserva el mensaje propio).
        if (/[-s]/.test(t) && mensaje !== MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA) problemas.push(`mensaje ${t}: ${mensaje}`)
        reclasificados.ambiguo = (reclasificados.ambiguo ?? 0) + 1
      }
      if (r.estado === 'invalido' && r.tipoError === 'separar' && compatibles.length >= 2) conservadosSeparar += 1
      if (mensaje && mensaje.startsWith('No se modificó el campo')) problemas.push(`texto de rechazo ${t}`)
    }
    expect(problemas).toEqual([])
    expect(reclasificados.ambiguo).toBeGreaterThan(1000)
    expect(conservadosSeparar).toBeGreaterThan(2000)
  }, 120000)
})

// ======================================================================================================================
// 9. Campo (jsdom): reproducciones, rutas de edición y registro por campo lógico
// ======================================================================================================================
const fijarValorNativo = (input: HTMLInputElement, valor: string, cursor: number, inputType: string) => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, valor)
  input.setSelectionRange(cursor, cursor)
  input.dispatchEvent(new InputEvent('input', { bubbles: true, inputType }))
}

type Modo = 'raton' | 'teclado'

/** Acciones sobre un campo concreto. */
const acciones = (campo: () => HTMLInputElement, boton: () => HTMLElement) => ({
  campo,
  teclear(texto: string, inputType = 'insertText') {
    for (const c of texto) {
      const input = campo()
      const inicio = input.selectionStart ?? 0
      const fin = input.selectionEnd ?? inicio
      fireEvent.keyDown(input, { key: c })
      const v = input.value
      fijarValorNativo(input, v.slice(0, inicio) + c + v.slice(fin), inicio + 1, inputType)
    }
  },
  pegar(texto: string, inputType = 'insertFromPaste') {
    const input = campo()
    const inicio = input.selectionStart ?? 0
    const fin = input.selectionEnd ?? inicio
    fireEvent.paste(input)
    const v = input.value
    fijarValorNativo(input, v.slice(0, inicio) + texto + v.slice(fin), inicio + texto.length, inputType)
  },
  /** Reemplaza el valor entero con un `inputType` dado (p. ej. «deshacer» del navegador). */
  reemplazarTodo(valor: string, inputType: string) {
    fijarValorNativo(campo(), valor, valor.length, inputType)
  },
  /** Sitúa el cursor (o selecciona) con el ratón o con el teclado (flechas). */
  situar(inicio: number, fin = inicio, modo: Modo = 'raton') {
    const input = campo()
    if (modo === 'raton') {
      fireEvent.mouseDown(input)
      input.setSelectionRange(inicio, fin)
      fireEvent.select(input)
      return
    }
    const actual = input.selectionStart ?? 0
    fireEvent.keyDown(input, { key: actual > inicio ? 'ArrowLeft' : 'ArrowRight' })
    input.setSelectionRange(inicio, fin)
    fireEvent.select(input)
    fireEvent.keyUp(input, { key: 'ArrowLeft' })
  },
  separar() {
    fireEvent.click(boton())
  },
})

/** Campo dentro de un padre que puede desmontarlo y volver a montarlo sin reiniciar el valor, o cambiar el valor. */
const montar = (inicial: string, props: { id?: string; name?: string } = { id: 'exp-fix16' }) => {
  const emitidos: string[] = []
  let alternar: (() => void) | null = null
  let fijarExterno: ((v: string) => void) | null = null
  const Padre: React.FC = () => {
    const [valor, setValor] = useState(inicial)
    const [visible, setVisible] = useState(true)
    alternar = () => setVisible((x) => !x)
    fijarExterno = setValor
    return visible ? (
      <NumeroExpedienteInput
        {...props}
        label="Expediente"
        value={valor}
        onChange={(v) => {
          emitidos.push(v)
          setValor(v)
        }}
      />
    ) : (
      <span>otro modo</span>
    )
  }
  render(<Padre />)
  const campo = () => screen.getByRole('textbox', { name: /^Expediente/ }) as HTMLInputElement
  campo().focus()
  return {
    ...acciones(campo, () => screen.getByRole('button', { name: /separar segmento/i })),
    emitidos,
    remontar() {
      act(() => alternar!())
      expect(screen.queryByRole('textbox', { name: /^Expediente/ })).toBeNull()
      act(() => alternar!())
      campo().focus()
    },
    fijarExterno(v: string) {
      act(() => fijarExterno!(v))
    },
    alerta: () => screen.queryByRole('alert')?.textContent ?? null,
  }
}

describe('TASK-UX-04E-FIX-16 · reproducciones de la auditoría en el campo', () => {
  for (const modo of ['raton', 'teclado'] as const) {
    for (const posicion of [12, 13]) {
      it(`A-1/V1 (${modo}): «1» en ${posicion}, junto al guion automático, se rechaza en la operación 2`, () => {
        const c = montar('')
        c.teclear('00999-2026-1A')
        expect(c.campo().value).toBe('00999-2026-1-A')
        const emitidosAntes = c.emitidos.length
        c.situar(posicion, posicion, modo)
        c.teclear('1')
        // Operación 2 rechazada: valor y cursor intactos, alerta y sin onChange.
        expect(c.campo().value).toBe('00999-2026-1-A')
        expect(c.campo().selectionStart).toBe(posicion)
        expect(c.campo().selectionEnd).toBe(posicion)
        expect(c.alerta()).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
        expect(c.emitidos.length).toBe(emitidosAntes)
        // Operación 3: lo que se completa es lo que hay en el campo (incidente «1», distrito «A2B»), sin ambigüedad.
        c.situar(c.campo().value.length, c.campo().value.length, modo)
        c.teclear('2B-JR-CI-01')
        expect(c.campo().value).toBe('00999-2026-1-A2B-JR-CI-01')
        expect(c.emitidos).not.toContain('00999-2026-11-A2B-JR-CI-01')
        expect(c.emitidos).not.toContain('00999-2026-1-1A2B-JR-CI-01')
        expect(c.campo()).toHaveAttribute('aria-invalid', 'false')
      })
    }
  }

  for (const posicion of [12, 13]) {
    it(`V1b (errata): «00999-2026-1A2» + «1» en ${posicion} se rechaza y nunca se completa una lectura ambigua`, () => {
      const c = montar('')
      c.teclear('00999-2026-1A2')
      c.situar(posicion)
      c.teclear('1')
      expect(c.campo().value).toBe('00999-2026-1-A2')
      expect(c.alerta()).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
      c.situar(c.campo().value.length)
      c.teclear('B-JR-CI-01')
      expect(c.emitidos).not.toContain('00999-2026-11-A2B-JR-CI-01')
      expect(c.emitidos).not.toContain('00999-2026-1-1A2B-JR-CI-01')
    })
  }

  it('E-2/M-1: el guion vacuo del paso 1 no queda confirmado; «-01» en 12 se rechaza', () => {
    const c = montar('00999-2026-JR-CI-01')
    c.situar(6, 12)
    c.pegar('2026-0')
    const intermedio = c.campo().value
    expect(intermedio).toBe('00999-2026-0-R-CI-01')
    const emitidosAntes = c.emitidos.length
    c.situar(12)
    c.pegar('-01')
    expect(c.campo().value).toBe(intermedio)
    expect(c.alerta()).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
    expect(c.emitidos.length).toBe(emitidosAntes)
    expect(c.emitidos.some((v) => esNumeroExpedienteValido(v))).toBe(false)
  })

  it('recuperación en el campo: «Separar segmento» junto al guion y después cualquiera de las dos lecturas', () => {
    for (const [posicion, esperado] of [[12, '00999-2026-11-A2B-JR-CI-01'], [13, '00999-2026-1-1A2B-JR-CI-01']] as const) {
      const c = montar('', { id: `recuperacion-${posicion}` })
      c.teclear('00999-2026-1A')
      c.situar(12)
      c.separar()
      c.situar(posicion)
      c.teclear('1')
      c.situar(15)
      c.teclear('2B-JR-CI-01')
      expect(c.campo().value).toBe(esperado)
      expect(c.emitidos[c.emitidos.length - 1]).toBe(esperado)
      expect(c.campo()).toHaveAttribute('aria-invalid', 'false')
      document.body.innerHTML = ''
    }
  })

  it('desmontaje y montaje (cambio de modo de AltaDepositoPanel): V1 sigue rechazado', () => {
    const c = montar('')
    c.teclear('00999-2026-1A')
    c.remontar()
    expect(c.campo().value).toBe('00999-2026-1-A')
    for (const posicion of [12, 13]) {
      c.situar(posicion)
      c.teclear('1')
      expect(c.campo().value).toBe('00999-2026-1-A')
      expect(c.alerta()).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
    }
  })

  it('desmontaje y montaje con un campo identificado por `name` (AsociacionesPanel)', () => {
    const c = montar('', { name: 'numeroExpedienteQuery' })
    c.teclear('00999-2026-1A')
    c.remontar()
    c.situar(13)
    c.teclear('1')
    expect(c.campo().value).toBe('00999-2026-1-A')
    expect(c.alerta()).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
  })

  it('el número habitual se escribe igual que antes', () => {
    const c = montar('')
    c.teclear(COMPLETO)
    expect(c.campo().value).toBe(COMPLETO)
    expect(c.emitidos[c.emitidos.length - 1]).toBe(COMPLETO)
    expect(c.alerta()).toBeNull()
  })
})

describe('TASK-UX-04E-FIX-16 · ninguna ruta del campo pierde la procedencia', () => {
  /** Tras cada operación que no toca el guion automático, el «1» junto a él debe seguir rechazándose. */
  const comprobarV1 = (c: ReturnType<typeof montar>) => {
    for (const posicion of [12, 13]) {
      c.situar(posicion)
      c.teclear('1')
      expect(c.campo().value.slice(0, 14)).toBe('00999-2026-1-A')
      expect(c.alerta()).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
    }
  }
  const rutas: [string, (c: ReturnType<typeof montar>) => void][] = [
    ['mover el cursor con ratón y teclado, salir y volver al campo', (c) => {
      c.situar(3)
      c.situar(14, 14, 'teclado')
      fireEvent.blur(c.campo())
      fireEvent.focus(c.campo())
    }],
    ['edición rechazada (carácter no válido) y pegado rechazado', (c) => {
      c.situar(14)
      c.teclear('#')
      c.pegar('11A2B-JR-CI-01-99')
    }],
    ['escribir al final (tecla, pegado, IME, soltar)', (c) => {
      c.situar(14)
      c.teclear('2')
      c.pegar('B-JR')
      c.teclear('-C', 'insertCompositionText')
      c.pegar('I', 'insertFromDrop')
    }],
    ['Retroceso y Supr lejos del guion', (c) => {
      c.situar(14)
      c.teclear('2B')
      c.situar(16)
      fireEvent.keyDown(c.campo(), { key: 'Backspace' })
      fijarValorNativo(c.campo(), c.campo().value.slice(0, 15), 15, 'deleteContentBackward')
      c.situar(0)
      fireEvent.keyDown(c.campo(), { key: 'Delete' })
      fijarValorNativo(c.campo(), c.campo().value, 0, 'deleteContentForward')
    }],
    ['«Separar segmento» en otro lugar', (c) => {
      c.situar(14)
      c.separar()
    }],
    ['«Separar segmento» junto a otro guion (confirma ese guion, no el automático)', (c) => {
      c.situar(11)
      c.separar()
      expect(c.campo().value).toBe('00999-2026-1-A')
    }],
    ['valor que el padre vuelve a pasar igual', (c) => {
      c.fijarExterno(c.campo().value)
    }],
  ]
  for (const [nombre, operar] of rutas) {
    it(nombre, () => {
      const c = montar('', { id: `ruta-${nombre}` })
      c.teclear('00999-2026-1A')
      operar(c)
      comprobarV1(c)
    })
  }

  it('el «1» llega por IME o por soltar junto al guion: también se rechaza', () => {
    const c = montar('', { id: 'ruta-ime' })
    c.teclear('00999-2026-1A')
    c.situar(12)
    c.teclear('1', 'insertCompositionText')
    expect(c.campo().value).toBe('00999-2026-1-A')
    c.situar(13)
    c.pegar('1', 'insertFromDrop')
    expect(c.campo().value).toBe('00999-2026-1-A')
  })
})

describe('TASK-UX-04E-FIX-16 · registro de procedencia por campo lógico', () => {
  /** Dos campos montados a la vez, cada uno con su `id`, que se desmontan y vuelven a montar juntos. */
  const montarDos = () => {
    let alternar: (() => void) | null = null
    const Padre: React.FC = () => {
      const [x, setX] = useState('')
      const [y, setY] = useState('')
      const [visible, setVisible] = useState(true)
      alternar = () => setVisible((v) => !v)
      return visible ? (
        <>
          <NumeroExpedienteInput id="campo-x" label="Expediente X" value={x} onChange={setX} />
          <NumeroExpedienteInput id="campo-y" label="Expediente Y" value={y} onChange={setY} />
        </>
      ) : (
        <span>otro modo</span>
      )
    }
    render(<Padre />)
    const boton = (indice: number) => () => screen.getAllByRole('button', { name: /separar segmento/i })[indice]
    const x = acciones(() => screen.getByRole('textbox', { name: /^Expediente X/ }) as HTMLInputElement, boton(0))
    const y = acciones(() => screen.getByRole('textbox', { name: /^Expediente Y/ }) as HTMLInputElement, boton(1))
    return {
      x,
      y,
      remontar() {
        act(() => alternar!())
        act(() => alternar!())
      },
    }
  }

  it('dos campos con el mismo valor y procedencias distintas no se mezclan (ni antes ni después de remontar)', () => {
    const { x, y, remontar } = montarDos()
    x.campo().focus()
    x.teclear('00999-2026-1A') // guion automático
    y.campo().focus()
    y.teclear('00999-2026-1-A') // guion del usuario
    expect(x.campo().value).toBe(y.campo().value)
    remontar()
    x.campo().focus()
    x.situar(12)
    x.teclear('1')
    expect(x.campo().value).toBe('00999-2026-1-A')
    y.campo().focus()
    y.situar(12)
    y.teclear('1')
    expect(y.campo().value).toBe('00999-2026-11-A')
  })

  it('cambio externo a un valor que el campo no produjo: se trata como valor externo (sin metadatos)', () => {
    const c = montar('', { id: 'externo-nuevo' })
    c.teclear('00999-2026-1A')
    c.fijarExterno('00999-2026-1-B')
    c.situar(12)
    c.teclear('1')
    // «00999-2026-1-B» llega como cadena: su guion cuenta como del usuario y la validación pública se aplica después.
    expect(c.campo().value).toBe('00999-2026-11-B')
  })

  it('recuperación de un valor anterior (el padre lo reinicia y lo restaura): conserva su procedencia', () => {
    const c = montar('', { id: 'externo-restaurado' })
    c.teclear('00999-2026-1A')
    c.fijarExterno('')
    c.fijarExterno('00999-2026-1-A')
    c.situar(12)
    c.teclear('1')
    expect(c.campo().value).toBe('00999-2026-1-A')
    expect(c.alerta()).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
  })

  it('ausencia de metadatos: un valor inicial se valida como cadena (sus separadores cuentan como del usuario)', () => {
    const c = montar('00999-2026-1-A', { id: 'sin-metadatos' })
    c.situar(12)
    c.teclear('1')
    expect(c.campo().value).toBe('00999-2026-11-A')
  })

  it('metadatos de otro campo u obsoletos no se usan: el mismo texto en otro campo lógico es un valor externo', () => {
    const a = montar('', { id: 'origen' })
    a.teclear('00999-2026-1A')
    document.body.innerHTML = ''
    const b = montar('00999-2026-1-A', { id: 'destino' })
    b.situar(12)
    b.teclear('1')
    expect(b.campo().value).toBe('00999-2026-11-A')
  })

  it('un campo sin `id` ni `name` conserva la procedencia mientras está montado (límite documentado al remontar)', () => {
    const c = montar('', {})
    c.teclear('00999-2026-1A')
    c.situar(12)
    c.teclear('1')
    expect(c.campo().value).toBe('00999-2026-1-A')
    c.remontar()
    c.situar(12)
    c.teclear('1')
    // Sin clave estable no hay forma segura de reconocer el campo lógico: el valor se trata como externo.
    expect(c.campo().value).toBe('00999-2026-11-A')
  })

  it('P-1: «deshacer» del navegador vuelve a un valor anterior con su procedencia registrada', () => {
    const c = montar('', { id: 'deshacer' })
    c.teclear('00999-2026-1A')
    c.teclear('2')
    expect(c.campo().value).toBe('00999-2026-1-A2')
    c.reemplazarTodo('00999-2026-1-A', 'historyUndo')
    expect(c.campo().value).toBe('00999-2026-1-A')
    c.situar(12)
    c.teclear('1')
    expect(c.campo().value).toBe('00999-2026-1-A')
    expect(c.alerta()).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
  })

  it('P-1: «rehacer» hacia un valor desconocido no toma sus separadores como del usuario', () => {
    const c = montar('', { id: 'rehacer' })
    c.teclear('00999-2026')
    c.reemplazarTodo('00999-2026-11-A', 'historyRedo')
    expect(c.campo().value).toBe('00999-2026')
    expect(c.alerta()).toBe(MENSAJE_GUION_AUTOMATICO_AMBIGUO)
    // El mismo texto pegado por el usuario sí se acepta: sus separadores son suyos.
    c.situar(10)
    c.pegar('-11-A')
    expect(c.campo().value).toBe('00999-2026-11-A')
  })
})

// ======================================================================================================================
// H-01 (diagnóstico forense de FIX-16): el rechazo de una edición usaba el motivo de la lectura voraz («El carácter «0»
// no es válido en el tipo de órgano») aunque el texto resultante tuviera dos o más lecturas completas, mientras que la
// validación persistente (B-1) ya indicaba la ambigüedad. Solo cambia el MENSAJE: la decisión, el valor, la selección
// y la procedencia de cada edición son los mismos. Se documentan además los casos manuales B, C y G, que no cambian.
const CASO_F = '00999-2026-0-0501-JRCI01'
const CASO_G = '00999-2026-0-00501-JR-CI-01'

describe('TASK-UX-04E-FIX-16 · H-01: el rechazo indica la falta de separador como la validación (caso F)', () => {
  it('F: el «0» tras «…-JRCI» se rechaza con el mensaje de ambigüedad, coherente con la validación persistente', () => {
    const antes = externo('00999-2026-0-0501-JRCI')
    const { st, r } = insertar(antes, '0')
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe(antes.v)
    expect([st.s, st.e]).toEqual([22, 22])
    expect(etiquetas(st)).toBe(etiquetas(antes))
    expect(r.aviso).toBe(MENSAJE_SEGMENTACION_AMBIGUA)
    expect(errorNumeroExpediente('00999-2026-0-0501-JRCI0')).toBe(MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA)
    // Lo tecleado de una pasada se detiene en el mismo punto: «0» y «1» se rechazan y queda «…-JRCI».
    const tecleado = teclear(externo(''), CASO_F)
    expect(tecleado.st.v).toBe('00999-2026-0-0501-JRCI')
    expect(tecleado.rechazos).toBe(2)
  })

  it('F: pegar el número entero en un campo vacío se rechaza con el mensaje de ambigüedad', () => {
    const { st, r } = insertar(externo(''), CASO_F)
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe('')
    expect(r.aviso).toBe(MENSAJE_SEGMENTACION_AMBIGUA)
    expect(errorNumeroExpediente(CASO_F)).toBe(MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA)
  })

  it('contraste: un carácter realmente inválido (sin lecturas completas) conserva su mensaje', () => {
    expect(insertar(externo('00999-2026-0-0501-J'), '1').r.aviso).toBe(
      'El carácter «1» no es válido en el tipo de órgano (1 a 5 letras).'
    )
    expect(insertar(externo(''), '00999-2026-0-0501-JR-C1-01').r.aviso).toBe(
      'El carácter «1» no es válido en la especialidad (1 a 5 letras).'
    )
    expect(insertar(externo('00999-2026-0-0501-JR-RCI-01', 22), '8').r.aviso).toBe(
      'El carácter «8» no es válido en la especialidad (1 a 5 letras).'
    )
  })

  it('un segmento incompleto conserva su mensaje: «-» delante de «…-JRCI01» sigue indicando que falta el secuencial', () => {
    const { st, r } = insertar(externo(CASO_F, 0), '-')
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe(CASO_F)
    expect(r.aviso).toBe(MENSAJE_FALTA_SECUENCIAL)
  })

  it('corpus: un rechazo indica la ambigüedad exactamente cuando la validación persistente del texto la indica', () => {
    const BASES = [
      '00999-2026-0-0501-J',
      '00999-2026-0-0501-JR',
      '00999-2026-0-0501-JRC',
      '00999-2026-0-0501-JRCI',
      '00999-2026-0-0501-JRCIV',
      '00999-2026-0-0501-JR-C',
      '00999-2026-0-0501-JR-CI',
      '00999-2026-0-0501-JR-CI-0',
    ]
    const problemas: string[] = []
    let ambiguos = 0
    let invalidos = 0
    for (const base of BASES) {
      for (const c of '0123456789ABCIJRVX') {
        const { r } = insertar(externo(base), c)
        if (!r.rechazada) continue
        const persistente = errorNumeroExpediente(base + c) === MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA
        const rechazoAmbiguo = r.aviso === MENSAJE_SEGMENTACION_AMBIGUA
        if (persistente !== rechazoAmbiguo) problemas.push(`${base}+${c}: «${r.aviso}»`)
        if (rechazoAmbiguo) ambiguos += 1
        else invalidos += 1
      }
    }
    expect(problemas).toEqual([])
    // El corpus contiene casos de ambos tipos (no es vacuo).
    expect(ambiguos).toBeGreaterThan(0)
    expect(invalidos).toBeGreaterThan(0)
  })
})

describe('TASK-UX-04E-FIX-16 · casos manuales B, C y G (comportamiento vigente, sin cambios)', () => {
  it('B: el guion tras el año se añade al escribir el dígito siguiente (automático); «Separar segmento» lo pone el usuario', () => {
    const anio = desdeCero('00999-2026')
    expect(anio.v).toBe('00999-2026')
    const siguiente = teclear(anio, '0').st
    expect(siguiente.v).toBe('00999-2026-0')
    expect(etiquetas(siguiente)).toBe('.....U....A.')
    const separado = separar(anio)
    expect(separado.r.rechazada).toBe(false)
    expect(separado.st.v).toBe('00999-2026-')
    expect(etiquetas(separado.st)).toBe('.....U....U')
  })

  it('C: tras el incidente «05», un dígito queda como «falta separar»; otro se rechaza; una letra es ambigua', () => {
    const incidente = desdeCero('00999-2026-05')
    const { st, r } = insertar(incidente, '0')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe('00999-2026-050')
    expect(interpretarNumeroExpediente(st.v).tipoError).toBe('separar')
    expect(errorNumeroExpediente(st.v)).toMatch(/^El incidente \(1 o 2 dígitos\) admite como máximo 2 caracteres\./)
    expect(normalizarNumeroExpediente(st.v)).toBeNull()
    const otro = insertar(st, '0')
    expect(otro.r.rechazada).toBe(true)
    expect(otro.st.v).toBe('00999-2026-050')
    const letra = insertar(incidente, 'A')
    expect(letra.r.rechazada).toBe(true)
    expect(letra.st.v).toBe('00999-2026-05')
    expect(letra.r.aviso).toBe(MENSAJE_SEGMENTACION_AMBIGUA)
  })

  it('G: un «0» insertado en el distrito «0501» da otro número válido («00501»): sin error y se consulta tal cual', () => {
    const { st, r } = insertar(externo(COMPLETO, 13), '0')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(CASO_G)
    expect(errorNumeroExpediente(CASO_G)).toBeNull()
    expect(errorNumeroExpediente(CASO_G, { exigirCompleto: true })).toBeNull()
    expect(esNumeroExpedienteValido(CASO_G)).toBe(true)
    expect(normalizarNumeroExpediente(CASO_G)).toBe(CASO_G)
    expect(CASO_G).not.toBe(COMPLETO)
  })
})

describe('TASK-UX-04E-FIX-16 · H-01 y casos B y G en el campo', () => {
  it('F: teclear «…-JRCI0» muestra el aviso de ambigüedad y conserva «…-JRCI»', () => {
    const c = montar('')
    c.teclear('00999-2026-0-0501-JRCI0')
    expect(c.campo().value).toBe('00999-2026-0-0501-JRCI')
    expect(c.alerta()).toBe(MENSAJE_SEGMENTACION_AMBIGUA)
  })

  it('B: «00999-2026» queda sin guion hasta el dígito siguiente', () => {
    const c = montar('')
    c.teclear('00999-2026')
    expect(c.campo().value).toBe('00999-2026')
    c.teclear('0')
    expect(c.campo().value).toBe('00999-2026-0')
  })

  it('G: el «0» en el distrito se acepta y el campo no marca error ni al salir', () => {
    const c = montar(COMPLETO)
    c.situar(13)
    c.teclear('0')
    expect(c.campo().value).toBe(CASO_G)
    expect(c.alerta()).toBeNull()
    fireEvent.blur(c.campo())
    expect(c.campo()).toHaveAttribute('aria-invalid', 'false')
    expect(c.emitidos.at(-1)).toBe(CASO_G)
  })
})
