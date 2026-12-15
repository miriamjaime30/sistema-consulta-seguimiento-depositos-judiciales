import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_CONCATENACION_AMBIGUA,
  MENSAJE_SEGMENTACION_AMBIGUA,
  MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA,
  conSaltoSeparador,
  descomponerNumeroExpediente,
  editarNumeroExpediente,
  errorNumeroExpediente,
  interpretarNumeroExpediente,
  normalizarNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-14: hallazgos H-1, H-2 y H-3 de la auditoría independiente de TASK-UX-04E-FIX-13.
 *
 * H-1: un separador escrito dentro de una concatenación materializaba cortes automáticos en un estado parcial
 * («009992026-0501-JR-CI» + separar en 4 → «0099-9202-6-…»); como el valor es texto, en la edición siguiente esos
 * cortes ya parecían escritos por el usuario y «-01» al final completaba otro expediente sin aviso.
 * H-2: con separadores parciales, la interpretación voraz elegía una segmentación entre varias
 * («00999-2026-11A2B-JR-CI-01» → «11-A2B», aunque «1-1A2B» también es válida).
 * H-3: la excepción del segmento que faltaba (FIX-13) permitía partir un segmento escrito metiendo otro en medio
 * («00999-2026-JR-CI-01» + «-0501-» en 4 → «0099-0501-9-2026-…»).
 *
 * El oráculo del final es propio: sigue la PROCEDENCIA de cada separador a través de las operaciones (escrito por el
 * usuario, automático justificado o automático no justificado) y detecta segmentos válidos partidos con texto nuevo.
 * Se demuestra primero que marca como indebidas las transiciones que producía FIX-13 (registradas abajo) y que acepta
 * los flujos legítimos. Las pruebas del campo simulan en jsdom el orden de eventos; no sustituyen la verificación en
 * un navegador real, en un dispositivo táctil ni con un IME real.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'
const SIN_INCIDENTE = '00999-2026-0501-JR-CI-01'
const SIN_DISTRITO = '00999-2026-0-JR-CI-01'
const SIN_INCIDENTE_NI_DISTRITO = '00999-2026-JR-CI-01'

interface Estado {
  v: string
  s: number
  e: number
  salto: number | null
}
const en = (v: string, s: number, e = s, salto: number | null = null): Estado => ({ v, s, e, salto })
const editar = (st: Estado, crudo: string, cursor: number, suprimir = false) => {
  const opciones = { suprimir, seleccion: { inicio: st.s, fin: st.e }, saltoSeparador: st.salto }
  const r = conSaltoSeparador(st.v, crudo, cursor, opciones, editarNumeroExpediente(st.v, crudo, cursor, opciones))
  return { st: { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin, salto: r.saltoSeparador ?? null }, r }
}
const insertar = (st: Estado, texto: string) =>
  editar(st, st.v.slice(0, st.s) + texto + st.v.slice(st.e), st.s + texto.length)
const teclear = (st: Estado, texto: string) => {
  let actual = st
  for (const c of texto) actual = insertar(actual, c).st
  return actual
}
const tecla = (st: Estado, nombre: 'Backspace' | 'Delete') => {
  const suprimir = nombre === 'Delete'
  const colapsada = st.s === st.e
  const inicio = colapsada ? (suprimir ? st.s : st.s - 1) : st.s
  const fin = colapsada ? inicio + 1 : st.e
  return { ...editar(st, st.v.slice(0, inicio) + st.v.slice(fin), inicio, suprimir), inicio, fin }
}
const separar = (st: Estado) => {
  const r = separarSegmentoExpediente(st.v, st.s, st.e)
  return { st: { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin, salto: r.saltoSeparador ?? null }, r }
}
const completo = (v: string) => errorNumeroExpediente(v, { exigirCompleto: true }) === null

// ---------------------------------------------------------------- H-1
describe('TASK-UX-04E-FIX-14 (H-1): la reparación parcial de una concatenación no materializa cortes automáticos', () => {
  it('reproducción B2: separar en 4 deja el resto junto, con error, y «-01» al final ya no completa el número', () => {
    const pegado = insertar(en('', 0), '009992026-0501-JR-CI').st
    expect(pegado.v).toBe('009992026-0501-JR-CI')
    const { st, r } = separar({ ...pegado, s: 4, e: 4 })
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe('0099-92026-0501-JR-CI')
    expect(st.s).toBe(5)
    expect(errorNumeroExpediente(st.v)).toMatch(/Falta separar segmentos: «92026» reúne más de un segmento/)
    const fin = en(st.v, st.v.length)
    for (const texto of ['-', '-01', '-0', ' 01']) {
      const paso = insertar(fin, texto)
      expect(paso.r.rechazada).toBe(true)
      expect(paso.st).toEqual(fin)
    }
    const tecleado = teclear(fin, '-01')
    expect(tecleado.v).toBe(st.v)
    expect(completo(tecleado.v)).toBe(false)
  })

  it('con la tecla «-» en 4 ocurre lo mismo que con «Separar segmento»', () => {
    const { st, r } = insertar(en('009992026-0501-JR-CI', 4), '-')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe('0099-92026-0501-JR-CI')
  })

  it('reproducción B5: tras separar en 4, ningún Supr o Retroceso completa el número con un corte de la máscara', () => {
    const { st } = separar(en('009992026-0-0501-JR-CI-01', 4))
    expect(st.v).toBe('0099-92026-0-0501-JR-CI-01')
    expect(completo(st.v)).toBe(false)
    // Supr en 11 (la reproducción) ya no da «0099-9202-60-0501-JR-CI-01».
    expect(tecla(en(st.v, 11), 'Delete').st.v).not.toBe('0099-9202-60-0501-JR-CI-01')
    for (let p = 0; p <= st.v.length; p += 1) {
      for (const nombre of ['Delete', 'Backspace'] as const) {
        const paso = tecla(en(st.v, p), nombre)
        // Borrar una cifra de «92026» deja un año de 4 cifras escrito por el usuario: si queda completo, debe ser
        // literalmente lo que quedó en el campo (todos los separadores, del usuario).
        const literal = st.v.slice(0, paso.inicio) + st.v.slice(paso.fin)
        if (!paso.r.rechazada && completo(paso.st.v)) expect(paso.st.v).toBe(literal)
      }
    }
  })

  it('reproducción semilla 3478: pegar «JR-» dentro de «1050A2B» y reemplazar después no completa el número', () => {
    const { st, r } = insertar(en('00999-2026-1050A2B-CI-01', 13), 'JR-')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe('00999-2026-10JR-50A2B-CI-01')
    const siguiente = insertar(en(st.v, 17, 22), 'R')
    expect(siguiente.r.rechazada).toBe(true)
    expect(siguiente.st.v).toBe(st.v)
  })

  it('si el texto literal ya quedaría completo con cortes pendientes, se rechaza con el aviso de concatenación', () => {
    const { st, r } = insertar(en('009992026-0501-JR-CI-01', 4), '-')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    expect(st).toEqual(en('009992026-0501-JR-CI-01', 4))
  })

  it('el estado literal es inválido mientras se escribe (aria-invalid) y no se normaliza', () => {
    for (const valor of ['0099-92026-0501-JR-CI', '00999-202600501JRCI01', '4444-202644ABAB44']) {
      expect(errorNumeroExpediente(valor)).not.toBeNull()
      expect(normalizarNumeroExpediente(valor)).toBeNull()
    }
  })

  it('la reparación paso a paso con separadores explícitos sigue completando el número', () => {
    let st = en('00999202600501JRCI01', 0)
    const esperados = [
      '00999-202600501JRCI01',
      '00999-2026-00501JRCI01',
      '00999-2026-0-0501JRCI01',
      '00999-2026-0-0501-JRCI01',
      COMPLETO,
    ]
    ;[5, 10, 12, 17, 20].forEach((p, i) => {
      const paso = separar({ ...st, s: p, e: p })
      expect(paso.r.rechazada).toBe(false)
      expect(paso.st.v).toBe(esperados[i])
      st = paso.st
    })
    expect(completo(st.v)).toBe(true)
  })

  it('la separación de una concatenación con el cursor al final de un segmento ya delimitado sigue igual', () => {
    expect(insertar(en('00999-2026-0-0501-JRCI01', 20), '-').st.v).toBe(COMPLETO)
    expect(insertar(en('00999-2026-0-0501-JR-CI01', 23), '-').st.v).toBe(COMPLETO)
    expect(insertar(en('00999-20260501-JR-CI-01', 10), '-').st.v).toBe(SIN_INCIDENTE)
  })
})

// ---------------------------------------------------------------- H-2
describe('TASK-UX-04E-FIX-14 (H-2): una segmentación ambigua no se elige en silencio', () => {
  it.each([
    ['00999-2026-11A2B-JR-CI-01', '11-A2B / 1-1A2B'],
    ['00999-2026-10JR-JR-CI-01', '10-JR / 1-0JR'],
    ['00123-2024-05A2B-SP-PE-005', '05-A2B / 0-5A2B'],
    ['00999-2026-05JR-JR-CI-01', '05-JR / 0-5JR'],
  ])('pegar «%s» (%s) en el campo vacío se rechaza, conserva valor y selección y avisa', (texto) => {
    const { st, r } = insertar(en('', 0), texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEGMENTACION_AMBIGUA)
    expect(st).toEqual(en('', 0))
    const interpretado = interpretarNumeroExpediente(texto)
    expect(interpretado.estado).toBe('invalido')
    expect(interpretado.tipoError).toBe('ambiguo')
    expect(normalizarNumeroExpediente(texto)).toBeNull()
    expect(descomponerNumeroExpediente(texto)).toBeNull()
    // TASK-UX-04E-FIX-16 (B-2): la validación persistente usa su propio mensaje, sin «No se modificó el campo».
    expect(errorNumeroExpediente(texto)).toBe(MENSAJE_VALIDACION_SEGMENTACION_AMBIGUA)
  })

  it('el pegado ambiguo sobre un valor existente o una selección tampoco se aplica', () => {
    for (const [estado, texto] of [
      [en(SIN_INCIDENTE_NI_DISTRITO, 10), '-11A2B'],
      [en(SIN_INCIDENTE_NI_DISTRITO, 11), '11A2B-'],
      [en(COMPLETO, 0, COMPLETO.length), '00999-2026-11A2B-JR-CI-01'],
      [en('00999-2026', 10), '-11A'],
    ] as const) {
      const { st, r } = insertar(estado, texto)
      expect(r.rechazada).toBe(true)
      expect(r.aviso).toBe(MENSAJE_SEGMENTACION_AMBIGUA)
      expect(st).toEqual(estado)
    }
  })

  it('un reemplazo que deja una frontera ambigua se rechaza (antes quedaba completo con una lectura elegida)', () => {
    for (const [v, s, e, t] of [
      ['00123-2024-15-1A2B-SP-PE-005', 11, 15, '05'],
      ['00123-2024-15-1A2B-SP-PE-005', 13, 15, 'A'],
      [SIN_INCIDENTE, 13, 15, 'JR'],
    ] as const) {
      const { st, r } = insertar(en(v, s, e), t)
      expect(r.rechazada).toBe(true)
      expect(r.aviso).toBe(MENSAJE_SEGMENTACION_AMBIGUA)
      expect(st.v).toBe(v)
    }
  })

  it.each([
    [COMPLETO, COMPLETO],
    ['00999 2026 0 0501 JR CI 01', COMPLETO],
    ['000120260AY01JC1', '0001-2026-0-AY01-J-C-1'],
    ['00999-2026-0-0501-JR-CI01', COMPLETO],
    ['00999-2026-11-A2B-JR-CI-01', '00999-2026-11-A2B-JR-CI-01'],
    ['00999-2026-1-1A2B-JR-CI-01', '00999-2026-1-1A2B-JR-CI-01'],
    ['2024-1050-1-A2B-SP-PE-005', '2024-1050-1-A2B-SP-PE-005'],
  ])('un pegado completo y sin ambigüedad «%s» se sigue aceptando', (texto, esperado) => {
    const { st, r } = insertar(en('', 0), texto)
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(esperado)
    expect(completo(st.v)).toBe(true)
  })

  // TASK-UX-04E-FIX-15: esta prueba fijaba como esperado el bypass de la excepción «una tecla al final» (auditoría
  // independiente de FIX-14): teclear «00999-202611A» daba «00999-2026-11-A» aunque «1-1A» es otra lectura válida, y el
  // pegado del mismo texto se rechazaba. Ahora la tecla sigue la misma regla que el pegado. Ver TaskUx04eFix15.
  it('la escritura progresiva no elige una segmentación ambigua: la «A» tras «11» se rechaza como el pegado', () => {
    const st = teclear(en('', 0), '00999-202611')
    expect(st.v).toBe('00999-2026-11')
    const { st: tras, r } = insertar(st, 'A')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEGMENTACION_AMBIGUA)
    expect(tras).toEqual(st)
    // Con el separador escrito por el usuario, cada lectura se puede escribir.
    expect(teclear(en('', 0), '00999-202611-A').v).toBe('00999-2026-11-A')
    expect(teclear(en('', 0), '00999-20261-1A').v).toBe('00999-2026-1-1A')
    // La escritura progresiva con cortes forzados sigue igual.
    expect(teclear(en('', 0), COMPLETO).v).toBe(COMPLETO)
  })
})

// ---------------------------------------------------------------- H-3
describe('TASK-UX-04E-FIX-14 (H-3): no se parte un segmento válido metiendo texto nuevo entre sus trozos', () => {
  it('reproducción: «00999-2026-JR-CI-01» + «-0501-» en 4 se rechaza; en 5 o en 11 se inserta el segmento', () => {
    const rechazo = insertar(en(SIN_INCIDENTE_NI_DISTRITO, 4), '-0501-')
    expect(rechazo.r.rechazada).toBe(true)
    expect(rechazo.st).toEqual(en(SIN_INCIDENTE_NI_DISTRITO, 4))
    expect(insertar(en(SIN_DISTRITO, 13), '0501-').st.v).toBe(COMPLETO)
    expect(insertar(en(SIN_INCIDENTE, 11), '0-').st.v).toBe(COMPLETO)
  })

  it.each([
    [SIN_INCIDENTE_NI_DISTRITO, 1, '-0501-'],
    [SIN_INCIDENTE_NI_DISTRITO, 2, '0-0501-'],
    [SIN_INCIDENTE_NI_DISTRITO, 8, '-0-0501-'],
    [SIN_DISTRITO, 17, 'JR-'],
    [SIN_DISTRITO, 3, '-0501-'],
    [SIN_INCIDENTE, 9, '0-'],
    [SIN_INCIDENTE, 9, '5-1'],
    [SIN_INCIDENTE, 9, '0 5'],
  ])('«%s» + pegar en %i «%s» se rechaza y conserva el valor', (valor, posicion, texto) => {
    const { st, r } = insertar(en(valor, posicion), texto)
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe(valor)
  })

  it('partir un segmento escrito solo con un separador sigue rigiéndose por las reglas anteriores', () => {
    expect(insertar(en('00999-2026-0-0501JR-CI-01', 17), '-').st.v).toBe(COMPLETO)
    expect(insertar(en(COMPLETO, 15), '-').r.rechazada).toBe(true)
  })
})

// ---------------------------------------------------------------- oráculo independiente
const SEP = /[\s\-_./\\,]/
const COMPLETO_REGEX = /^[0-9]{4,6}-[0-9]{4}-[0-9]{1,2}-[0-9A-Z]{2,6}-[A-Z]{1,5}-[A-Z]{1,5}-[0-9]{1,3}$/
const SEGMENTOS: readonly [number, number, RegExp][] = [
  [4, 6, /^[0-9]+$/],
  [4, 4, /^[0-9]+$/],
  [1, 2, /^[0-9]+$/],
  [2, 6, /^[0-9A-Z]+$/],
  [1, 5, /^[A-Z]+$/],
  [1, 5, /^[A-Z]+$/],
  [1, 3, /^[0-9]+$/],
]

/** Segmentaciones compatibles con los separadores del texto: cada una es la lista de cortes (índice entre letras y dígitos). */
const compatibles = (texto: string, completa: boolean): number[][] | null => {
  const tramos = texto.toUpperCase().split(SEP)
  while (tramos.length > 0 && tramos[0] === '') tramos.shift()
  while (tramos.length > 0 && tramos[tramos.length - 1] === '') tramos.pop()
  if (tramos.length === 0 || tramos.includes('')) return null
  const salida: number[][] = []
  const tramo = (t: number, base: number, indice: number, cortes: number[]) => {
    if (salida.length > 40) return
    if (t === tramos.length) {
      if (!completa || indice === 7) salida.push(cortes)
      return
    }
    const s = tramos[t]
    const repartir = (pos: number, i: number, cs: number[]) => {
      if (pos === s.length) return tramo(t + 1, base + s.length, i, cs)
      if (i >= 7) return
      const [min, max, re] = SEGMENTOS[i]
      for (let largo = 1; largo <= max && pos + largo <= s.length; largo += 1) {
        if (!re.test(s.slice(pos, pos + largo))) break
        const finDelTramo = pos + largo === s.length
        if (largo < min && !(!completa && finDelTramo && t === tramos.length - 1)) continue
        repartir(pos + largo, i + 1, finDelTramo ? cs : [...cs, base + pos + largo])
      }
    }
    repartir(0, indice, cortes)
  }
  tramo(0, 0, 0, [])
  return salida
}

type Procedencia = 'usuario' | 'justificado' | 'indebido'
interface Operacion {
  inicio: number
  fin: number
  insertado: string
}
/** Procedencia de cada posición del valor (null en letras y dígitos). */
type Mapa = (Procedencia | null)[]
const mapaInicial = (v: string): Mapa => [...v].map((c) => (SEP.test(c) ? 'usuario' : null))

/**
 * Transición del oráculo: dado el valor anterior con la procedencia de sus separadores, la operación y el valor que
 * produjo la máscara, devuelve la procedencia de los separadores del nuevo valor y si un segmento válido quedó partido
 * con texto nuevo entre sus trozos. No usa la lógica interna de producción.
 * - Un separador del texto editado conserva su procedencia (el escrito ahora es del usuario).
 * - Un separador añadido por la máscara está justificado si separa caracteres que ya estaban en segmentos distintos, o
 *   si es forzado (está en todas las segmentaciones compatibles con los separadores) y, cuando separa caracteres
 *   escritos juntos, la operación deja el número completo. Una tecla al final del texto (guion junto al cursor) no
 *   exige que sea forzado.
 */
const transicion = (anterior: string, mapa: Mapa, op: Operacion, valor: string) => {
  const crudo = anterior.slice(0, op.inicio) + op.insertado + anterior.slice(op.fin)
  const caracteres: { origen: number; tramo: number }[] = []
  const separadores = new Map<number, number>()
  let tramo = 0
  for (let i = 0; i < crudo.length; i += 1) {
    const origen = i < op.inicio ? i : i < op.inicio + op.insertado.length ? -1 : i - op.inicio - op.insertado.length + op.fin
    if (SEP.test(crudo[i])) {
      if (!separadores.has(caracteres.length)) separadores.set(caracteres.length, origen)
      tramo += 1
    } else caracteres.push({ origen, tramo })
  }
  if (valor.replace(/-/g, '').length !== caracteres.length) return null
  const tramoAnterior: number[] = []
  {
    let t = 0
    for (const c of anterior) {
      if (SEP.test(c)) t += 1
      tramoAnterior.push(t)
    }
  }
  const segmento: number[] = []
  {
    let s = 0
    for (const c of valor) {
      if (c === '-') s += 1
      else segmento.push(s)
    }
  }
  const esCompleto = COMPLETO_REGEX.test(valor)
  const unaTeclaAlFinal = op.insertado.length === 1 && !/[^\s\-_./\\,]/.test(anterior.slice(op.fin))
  const opciones = compatibles(crudo, esCompleto)
  const nuevo: Mapa = []
  let k = 0
  for (const c of valor) {
    if (c !== '-') {
      nuevo.push(null)
      k += 1
      continue
    }
    const origen = separadores.get(k)
    if (origen !== undefined) {
      nuevo.push(origen < 0 ? 'usuario' : (mapa[origen] ?? 'usuario'))
      continue
    }
    const a = caracteres[k - 1]
    const b = caracteres[k]
    const juntos =
      !!a && !!b && a.origen >= 0 && b.origen >= 0 && tramoAnterior[a.origen] === tramoAnterior[b.origen]
    const heredada = !!a && !!b && a.origen >= 0 && b.origen >= 0 && !juntos
    const forzado =
      (unaTeclaAlFinal && !juntos) || (!!opciones && opciones.length > 0 && opciones.every((o) => o.includes(k)))
    nuevo.push(heredada || (forzado && (!juntos || esCompleto)) ? 'justificado' : 'indebido')
  }
  // Segmento válido en su posición, partido con caracteres nuevos entre sus trozos.
  const tramosAnteriores = anterior.toUpperCase().split(SEP)
  let partido = false
  const porTramo = new Map<number, number[]>()
  caracteres.forEach((c, i) => {
    if (c.origen < 0) return
    const t = tramoAnterior[c.origen]
    porTramo.set(t, [...(porTramo.get(t) ?? []), i])
  })
  for (const [t, indices] of porTramo) {
    const texto = tramosAnteriores[t] ?? ''
    const valido = t < 7 && texto.length <= SEGMENTOS[t][1] && SEGMENTOS[t][2].test(texto)
    if (!valido || new Set(indices.map((i) => segmento[i])).size < 2) continue
    for (let i = indices[0]; i <= indices[indices.length - 1]; i += 1) if (caracteres[i].origen < 0) partido = true
  }
  return { mapa: nuevo, partido, indebido: esCompleto && (nuevo.includes('indebido') || partido) }
}

/** Recorre una secuencia de transiciones [anterior, operación, resultado] y dice si el oráculo marca alguna. */
const secuenciaIndebida = (pasos: readonly [string, Operacion, string][]) => {
  let mapa: Mapa | null = null
  for (const [anterior, op, resultado] of pasos) {
    const t = transicion(anterior, mapa ?? mapaInicial(anterior), op, resultado)
    if (!t) return false
    if (t.indebido) return true
    mapa = t.mapa
  }
  return false
}
const op = (inicio: number, fin: number, insertado: string): Operacion => ({ inicio, fin, insertado })

/** Transiciones que producía FIX-13 (registradas de su ejecución) en los hallazgos de la auditoría. */
const TRANSICIONES_FIX13: Record<string, readonly [string, Operacion, string][]> = {
  'H-1 B2': [
    ['009992026-0501-JR-CI', op(4, 4, '-'), '0099-9202-6-0501-JR-CI'],
    ['0099-9202-6-0501-JR-CI', op(22, 22, '-'), '0099-9202-6-0501-JR-CI-'],
    ['0099-9202-6-0501-JR-CI-', op(23, 23, '0'), '0099-9202-6-0501-JR-CI-0'],
    ['0099-9202-6-0501-JR-CI-0', op(24, 24, '1'), '0099-9202-6-0501-JR-CI-01'],
  ],
  'H-1 B5': [
    ['009992026-0-0501-JR-CI-01', op(4, 4, '-'), '0099-9202-6-0-0501-JR-CI-01'],
    ['0099-9202-6-0-0501-JR-CI-01', op(11, 12, ''), '0099-9202-60-0501-JR-CI-01'],
  ],
  'H-1 semilla 3478': [
    ['00999-2026-1050A2B-CI-01', op(13, 13, 'JR-'), '00999-2026-10-JR-50A2B-CI-01'],
    ['00999-2026-10-JR-50A2B-CI-01', op(17, 22, 'R'), '00999-2026-10-JR-R-CI-01'],
  ],
  'H-2 11A2B': [['', op(0, 0, '00999-2026-11A2B-JR-CI-01'), '00999-2026-11-A2B-JR-CI-01']],
  'H-2 reemplazo': [['00123-2024-15-1A2B-SP-PE-005', op(11, 15, '05'), '00123-2024-05-A2B-SP-PE-005']],
  'H-3 -0501- en 4': [[SIN_INCIDENTE_NI_DISTRITO, op(4, 4, '-0501-'), '0099-0501-9-2026-JR-CI-01']],
  'H-3 JR- dentro de CI': [[SIN_DISTRITO, op(17, 17, 'JR-'), '00999-2026-0-JR-CJR-I-01']],
  'H-3 0- dentro del año': [[SIN_INCIDENTE, op(9, 9, '0-'), '00999-2020-6-0501-JR-CI-01']],
}

/** Flujos legítimos: el oráculo no debe marcarlos. */
const FLUJOS_LEGITIMOS: Record<string, readonly [string, Operacion, string][]> = {
  'reparación paso a paso': [
    ['00999202600501JRCI01', op(5, 5, '-'), '00999-202600501JRCI01'],
    ['00999-202600501JRCI01', op(10, 10, '-'), '00999-2026-00501JRCI01'],
    ['00999-2026-00501JRCI01', op(12, 12, '-'), '00999-2026-0-0501JRCI01'],
    ['00999-2026-0-0501JRCI01', op(17, 17, '-'), '00999-2026-0-0501-JRCI01'],
    ['00999-2026-0-0501-JRCI01', op(20, 20, '-'), COMPLETO],
  ],
  'incidente que faltaba': [[SIN_INCIDENTE, op(11, 11, '0-'), COMPLETO]],
  'distrito que faltaba': [[SIN_DISTRITO, op(13, 13, '0501-'), COMPLETO]],
  'pegado completo con corte forzado': [['', op(0, 0, '00999-2026-0-0501-JR-CI01'), COMPLETO]],
  'escritura progresiva': [
    ['00999-2026-0-0501-JR-CI', op(23, 23, '0'), '00999-2026-0-0501-JR-CI-0'],
    ['00999-2026-0-0501-JR-CI-0', op(25, 25, '1'), COMPLETO],
  ],
  'cambiar el año': [[COMPLETO, op(6, 10, '2025'), '00999-2025-0-0501-JR-CI-01']],
}

describe('TASK-UX-04E-FIX-14: oráculo de procedencia de los separadores', () => {
  it.each(Object.keys(TRANSICIONES_FIX13))('detecta lo que producía FIX-13: %s', (nombre) => {
    expect(secuenciaIndebida(TRANSICIONES_FIX13[nombre])).toBe(true)
  })

  it.each(Object.keys(FLUJOS_LEGITIMOS))('no marca el flujo legítimo: %s', (nombre) => {
    expect(secuenciaIndebida(FLUJOS_LEGITIMOS[nombre])).toBe(false)
  })

  it('la máscara actual rechaza o corrige cada primer paso de las transiciones de FIX-13 sin producir su resultado', () => {
    for (const pasos of Object.values(TRANSICIONES_FIX13)) {
      let st = en(pasos[0][0], pasos[0][1].inicio, pasos[0][1].fin)
      let indebida = false
      let mapa = mapaInicial(st.v)
      for (const [, operacion] of pasos) {
        const previo = en(st.v, operacion.inicio, Math.min(st.v.length, operacion.fin))
        const crudo = previo.v.slice(0, previo.s) + operacion.insertado + previo.v.slice(previo.e)
        const { st: nuevo, r } = editar(previo, crudo, previo.s + operacion.insertado.length, operacion.insertado === '')
        if (r.rechazada || nuevo.v === previo.v) break
        const t = transicion(previo.v, mapa, op(previo.s, previo.e, operacion.insertado), nuevo.v)
        if (!t) break
        if (t.indebido) indebida = true
        mapa = t.mapa
        st = nuevo
      }
      expect(indebida).toBe(false)
    }
  })
})

// ---------------------------------------------------------------- barridos y recorridos
const BASES = [
  '009992026-0501-JR-CI',
  '009992026-0-0501-JR-CI-01',
  '00999202600501JRCI01',
  '00999-20260501-JR-CI-01',
  '00999-2026-1050A2B-CI-01',
  '4444202644ABAB44',
  '00999-2026-0-0501JRCI01',
  SIN_INCIDENTE_NI_DISTRITO,
  SIN_DISTRITO,
  SIN_INCIDENTE,
  '00999-2026',
  '',
]
const TEXTOS = ['-', '0', '1', 'A', 'R', '01', '-01', '0-', '-0501-', '0501-', '11A2B', 'JR-', '2026']

type Paso = { tipo: 'insertar'; texto: string } | { tipo: 'Backspace' | 'Delete' } | { tipo: 'separar' }
const aplicar = (st: Estado, paso: Paso) => {
  if (paso.tipo === 'insertar') return { ...insertar(st, paso.texto), operacion: op(st.s, st.e, paso.texto) }
  if (paso.tipo === 'separar') return { ...separar(st), operacion: op(st.s, st.e, '-') }
  const r = tecla(st, paso.tipo)
  return { st: r.st, r: r.r, operacion: op(r.inicio, r.fin, '') }
}

describe('TASK-UX-04E-FIX-14: barridos de dos pasos y recorridos aleatorios con el oráculo', () => {
  it('barrido de dos operaciones sobre las bases de los hallazgos: ningún número completo indebido', () => {
    const indebidos: string[] = []
    let examinadas = 0
    let siguientes: { v: string; mapa: Mapa }[] = BASES.map((v) => ({ v, mapa: mapaInicial(v) }))
    const vistos = new Set(BASES)
    for (let profundidad = 0; profundidad < 2; profundidad += 1) {
      const nivel = siguientes
      siguientes = []
      for (const { v, mapa } of nivel) {
        for (let s = 0; s <= v.length; s += 1) {
          const pasos: [Estado, Paso][] = [
            ...TEXTOS.map((texto): [Estado, Paso] => [en(v, s), { tipo: 'insertar', texto }]),
            [en(v, s), { tipo: 'separar' }],
            [en(v, s), { tipo: 'Backspace' }],
            [en(v, s), { tipo: 'Delete' }],
            [en(v, s, Math.min(v.length, s + 2)), { tipo: 'insertar', texto: '0-' }],
            [en(v, s, Math.min(v.length, s + 3)), { tipo: 'insertar', texto: 'R' }],
          ]
          for (const [estado, paso] of pasos) {
            if (paso.tipo === 'Backspace' && estado.s === 0) continue
            if (paso.tipo === 'Delete' && estado.s === v.length) continue
            const { st, r, operacion } = aplicar(estado, paso)
            examinadas += 1
            if (r.rechazada || st.v === v) continue
            const t = transicion(v, mapa, operacion, st.v)
            if (!t) continue
            if (t.indebido) indebidos.push(`${v} ${JSON.stringify(paso)}@${estado.s} → ${st.v}`)
            if (profundidad === 0 && !vistos.has(st.v) && siguientes.length < 120) {
              vistos.add(st.v)
              siguientes.push({ v: st.v, mapa: t.mapa })
            }
          }
        }
      }
    }
    expect(examinadas).toBeGreaterThan(20000)
    expect(indebidos).toEqual([])
  }, 120000)

  it('recorridos aleatorios reproducibles (semillas 1 a 60, 40 pasos) siguiendo la procedencia', () => {
    const generador = (semilla: number) => () => {
      semilla = (semilla + 0x6d2b79f5) | 0
      let t = Math.imul(semilla ^ (semilla >>> 15), 1 | semilla)
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296
    }
    const TEXTOS_AZAR = [...TEXTOS, ' ', '5', 'J', 'CI-01', '05', '0-0501', 'A2B']
    const indebidos: string[] = []
    let aceptados = 0
    for (let semilla = 1; semilla <= 60; semilla += 1) {
      const azar = generador(semilla)
      const elegir = <T,>(lista: readonly T[]) => lista[Math.floor(azar() * lista.length)]
      let st = en(elegir(BASES), 0)
      let mapa = mapaInicial(st.v)
      for (let n = 0; n < 40; n += 1) {
        const inicio = Math.floor(azar() * (st.v.length + 1))
        const fin = Math.min(st.v.length, inicio + (azar() < 0.65 ? 0 : Math.floor(azar() * 5)))
        const previo = { ...st, s: inicio, e: fin }
        const tirada = azar()
        const paso: Paso =
          tirada < 0.65
            ? { tipo: 'insertar', texto: elegir(TEXTOS_AZAR) }
            : tirada < 0.85
              ? { tipo: azar() < 0.5 ? 'Backspace' : 'Delete' }
              : { tipo: 'separar' }
        if (paso.tipo === 'Backspace' && previo.s === 0 && previo.e === 0) continue
        if (paso.tipo === 'Delete' && previo.s === previo.v.length && previo.e === previo.s) continue
        const { st: nuevo, r, operacion } = aplicar(previo, paso)
        if (r.rechazada) {
          expect(nuevo.v).toBe(previo.v)
          continue
        }
        if (nuevo.v !== previo.v) {
          const t = transicion(previo.v, mapa, operacion, nuevo.v)
          if (t) {
            aceptados += 1
            if (t.indebido) indebidos.push(`semilla ${semilla}: ${previo.v} ${JSON.stringify(paso)} → ${nuevo.v}`)
            mapa = t.mapa
          } else mapa = mapaInicial(nuevo.v)
        }
        st = nuevo
        if (st.v === '') {
          st = en(elegir(BASES), 0)
          mapa = mapaInicial(st.v)
        }
      }
    }
    expect(aceptados).toBeGreaterThan(300)
    expect(indebidos).toEqual([])
  }, 120000)
})

// ---------------------------------------------------------------- campo (jsdom)
const fijarValorNativo = (input: HTMLInputElement, valor: string, cursor: number, inputType: string) => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, valor)
  input.setSelectionRange(cursor, cursor)
  input.dispatchEvent(new InputEvent('input', { bubbles: true, inputType }))
}
const escribirEnCampo = (input: HTMLInputElement, c: string) => {
  const inicio = input.selectionStart ?? 0
  const fin = input.selectionEnd ?? inicio
  fireEvent.keyDown(input, { key: c })
  const v = input.value
  fijarValorNativo(input, v.slice(0, inicio) + c + v.slice(fin), inicio + 1, 'insertText')
}
const pegarEnCampo = (input: HTMLInputElement, texto: string) => {
  const inicio = input.selectionStart ?? 0
  const fin = input.selectionEnd ?? inicio
  fireEvent.paste(input)
  const v = input.value
  fijarValorNativo(input, v.slice(0, inicio) + texto + v.slice(fin), inicio + texto.length, 'insertFromPaste')
}
const emitidos: string[] = []
const CampoExpediente: React.FC<{ inicial: string }> = ({ inicial }) => {
  const [valor, setValor] = useState(inicial)
  return (
    <NumeroExpedienteInput
      label="Expediente"
      value={valor}
      onChange={(v) => {
        emitidos.push(v)
        setValor(v)
      }}
    />
  )
}
const campo = () => screen.getByRole('textbox', { name: /^Expediente/ }) as HTMLInputElement
const clic = (input: HTMLInputElement, inicio: number, fin = inicio) => {
  input.focus()
  fireEvent.mouseDown(input)
  input.setSelectionRange(inicio, fin)
  fireEvent.select(input)
}
const separarEnCampo = () => fireEvent.click(screen.getByRole('button', { name: /separar segmento/i }))

describe('TASK-UX-04E-FIX-14 en el campo del número de expediente', () => {
  it('H-1: pegar, «Separar segmento» en 4 y escribir «-01» no completa el número; el campo queda inválido', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="" />)
    clic(campo(), 0)
    pegarEnCampo(campo(), '009992026-0501-JR-CI')
    clic(campo(), 4)
    separarEnCampo()
    expect(campo().value).toBe('0099-92026-0501-JR-CI')
    expect(campo()).toHaveAttribute('aria-invalid', 'true')
    clic(campo(), campo().value.length)
    for (const c of '-01') escribirEnCampo(campo(), c)
    expect(campo().value).toBe('0099-92026-0501-JR-CI')
    expect(emitidos).toEqual(['009992026-0501-JR-CI', '0099-92026-0501-JR-CI'])
    expect(campo()).toHaveAttribute('aria-invalid', 'true')
  })

  it('H-2: pegar un número ambiguo no cambia el campo ni la selección y muestra el aviso', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="" />)
    clic(campo(), 0)
    pegarEnCampo(campo(), '00999-2026-11A2B-JR-CI-01')
    expect(campo().value).toBe('')
    expect(campo().selectionStart).toBe(0)
    expect(campo().selectionEnd).toBe(0)
    expect(emitidos).toEqual([])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTACION_AMBIGUA)
  })

  it('H-2: sustituir todo un número válido por uno ambiguo conserva el valor y la selección', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial={COMPLETO} />)
    clic(campo(), 0, COMPLETO.length)
    pegarEnCampo(campo(), '00999-2026-10JR-JR-CI-01')
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(0)
    expect(campo().selectionEnd).toBe(COMPLETO.length)
    expect(emitidos).toEqual([])
  })

  it('H-3: pegar «-0501-» dentro del secuencial se rechaza; en su sitio se inserta el segmento', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial={SIN_DISTRITO} />)
    clic(campo(), 3)
    pegarEnCampo(campo(), '-0501-')
    expect(campo().value).toBe(SIN_DISTRITO)
    expect(emitidos).toEqual([])
    clic(campo(), 13)
    pegarEnCampo(campo(), '0501-')
    expect(campo().value).toBe(COMPLETO)
    expect(emitidos).toEqual([COMPLETO])
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
  })

  it('un número completo sin ambigüedad pegado se sigue aceptando en el campo', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="" />)
    clic(campo(), 0)
    pegarEnCampo(campo(), '00999 2026 0 0501 JR CI 01')
    expect(campo().value).toBe(COMPLETO)
    expect(emitidos).toEqual([COMPLETO])
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
  })
})
