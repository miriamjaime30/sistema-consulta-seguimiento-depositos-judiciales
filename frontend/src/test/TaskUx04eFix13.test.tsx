import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_CONCATENACION_AMBIGUA,
  MENSAJE_PEGADO_ALTERA_SEGMENTOS,
  MENSAJE_REDISTRIBUCION_AUTOMATICA,
  MENSAJE_SEGMENTO_YA_ESCRITO,
  conSaltoSeparador,
  editarNumeroExpediente,
  errorNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-13: hallazgos O-1, O-3 y O-4 de la auditoría independiente de TASK-UX-04E-FIX-12.
 *
 * O-1: reescribir el carácter de frontera de una concatenación con un separador («00999-20260501-…», «0» [10,11)
 * reemplazado por «0-») daba «…-2026-0-501-…», completo y sin aviso: el corte «2026|0» lo decidía la máscara.
 * O-4: un texto pegado sin separadores en medio del número se repartía junto con lo ya escrito
 * («2» + «2026» → «2202-6»; «15» + «0501» → «1505-01»), también con un número completo como resultado.
 * Causa común: la comprobación de cortes automáticos de FIX-11/FIX-12 solo examinaba un corte si a su derecha, en el
 * mismo tramo, quedaba un carácter ya escrito; la regla de FIX-02 contra el desplazamiento solo se aplica si el valor
 * anterior era válido.
 * O-3: en «00999-2026-0-JR-CI-01» (falta el distrito) no se podía separar «0501JR» ni pegar «0501-»: la regla de
 * integridad trataba «JR» y «CI» como segmentos de posición cierta porque son válidos en su posición errónea.
 *
 * El invariante del final y los recorridos aleatorios usan un oráculo propio (procedencia de cada carácter) que no
 * llama a la lógica interna de producción. Las pruebas del campo simulan en jsdom el orden de eventos; no sustituyen
 * la verificación en un navegador real, en un dispositivo táctil ni con un IME real.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'
const SIN_INCIDENTE = '00999-2026-0501-JR-CI-01'
const ANIO_Y_DISTRITO = '00999-20260501-JR-CI-01'
const SIN_DISTRITO = '00999-2026-0-JR-CI-01'
const ANIO_CORTO = '2024-15-1A2B-SP-PE-005'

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

// ---------------------------------------------------------------- O-1
/** [inicio, fin, texto]: selecciones que contienen el carácter de frontera «0» (posición 10) de «20260501». */
const O1_VARIANTES: readonly [number, number, string][] = [
  [10, 11, '0-'],
  [10, 11, '0'],
  [10, 11, '0 5'],
  [10, 11, '0-5'],
  [10, 11, '6-0'],
  [10, 11, '1-'],
  [10, 12, '0'],
  [10, 12, '0 5'],
  [10, 12, '0-5'],
  [10, 12, '0-'],
  [10, 12, '6-0'],
  [10, 12, '1-'],
  [11, 12, '0-'],
  [11, 12, '0 5'],
  [9, 10, '0'],
  [9, 11, '0'],
]

describe('TASK-UX-04E-FIX-13 (O-1): reescribir el carácter de frontera no elude la protección de FIX-12', () => {
  it('reproducción: «00999-20260501-JR-CI-01» [10,11) + «0-» se rechaza y conserva valor y selección', () => {
    const { st, r } = insertar(en(ANIO_Y_DISTRITO, 10, 11), '0-')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    expect(st).toEqual(en(ANIO_Y_DISTRITO, 10, 11))
    expect(st.v).not.toBe('00999-2026-0-501-JR-CI-01')
  })

  it.each(O1_VARIANTES)('[%i,%i) + «%s» (pegado): rechazado, valor y selección intactos', (inicio, fin, texto) => {
    const { st, r } = insertar(en(ANIO_Y_DISTRITO, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBeTruthy()
    expect(st).toEqual(en(ANIO_Y_DISTRITO, inicio, fin))
  })

  it.each(O1_VARIANTES.filter(([, , t]) => t.length > 1))(
    '[%i,%i) + «%s» tecleado carácter a carácter: no se forma ningún número completo',
    (inicio, fin, texto) => {
      let st = en(ANIO_Y_DISTRITO, inicio, fin)
      for (const c of texto) {
        const paso = insertar(st, c)
        if (paso.r.rechazada) expect(paso.st.v).toBe(st.v)
        expect(completo(paso.st.v)).toBe(false)
        st = paso.st
      }
    }
  )

  it('ningún reemplazo de 1 a 3 caracteres dentro de «20260501» con «0-», «0», «0 5» o «0-5» completa el número', () => {
    for (let i = 6; i < 14; i += 1) {
      for (let f = i + 1; f <= Math.min(14, i + 3); f += 1) {
        for (const x of ['0-', '0', '0 5', '0-5', '5-0', '6-0', '1-']) {
          const { st, r } = insertar(en(ANIO_Y_DISTRITO, i, f), x)
          if (r.rechazada) expect(st).toEqual(en(ANIO_Y_DISTRITO, i, f))
          else expect(completo(st.v)).toBe(false)
        }
      }
    }
  })

  it('sustituciones legítimas: el tramo completo con sus separadores, o las reparaciones explícitas de FIX-12', () => {
    expect(insertar(en(ANIO_Y_DISTRITO, 6, 14), '2026-0-0501').st.v).toBe(COMPLETO)
    expect(insertar(en(ANIO_Y_DISTRITO, 10), '-0-').st.v).toBe(COMPLETO)
    const separado = insertar(en(ANIO_Y_DISTRITO, 10), '-').st
    expect(separado.v).toBe(SIN_INCIDENTE)
    expect(insertar(en(SIN_INCIDENTE, 11), '0-').st.v).toBe(COMPLETO)
  })
})

// ---------------------------------------------------------------- O-3
describe('TASK-UX-04E-FIX-13 (O-3): insertar el distrito que falta', () => {
  it('teclear «0501» tras el incidente y luego «-» da el número completo; el cursor queda al inicio de «JR»', () => {
    const tecleado = teclear(en(SIN_DISTRITO, 13), '0501')
    expect(tecleado).toEqual(en('00999-2026-0-0501JR-CI-01', 17))
    const { st, r } = insertar(tecleado, '-')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(COMPLETO)
    expect([st.s, st.e]).toEqual([18, 18])
  })

  it('«Separar segmento» tras «0501» también da el número completo', () => {
    const { st, r } = separar(teclear(en(SIN_DISTRITO, 13), '0501'))
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(COMPLETO)
    expect([st.s, st.e]).toEqual([18, 18])
  })

  it.each([
    [13, 13, '0501-', 18],
    [13, 13, '0501 ', 18],
    [12, 12, '-0501', 17],
    [12, 13, '-0501-', 18],
  ] as const)('pegar en [%i,%i) «%s» da el número completo (cursor en %i)', (inicio, fin, texto, cursor) => {
    const { st, r } = insertar(en(SIN_DISTRITO, inicio, fin), texto)
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(COMPLETO)
    expect([st.s, st.e]).toEqual([cursor, cursor])
  })

  it('el segmento escrito «JR» queda protegido: la tecla siguiente al separador no lo amplía', () => {
    const tras = insertar(teclear(en(SIN_DISTRITO, 13), '0501'), '-').st
    expect(tras.salto).toBe(18)
    const { st, r } = insertar(tras, 'J')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEGMENTO_YA_ESCRITO)
    expect(st.v).toBe(COMPLETO)
    // Con «Separar segmento» y con el pegado que termina en separador, igual.
    expect(insertar(separar(teclear(en(SIN_DISTRITO, 13), '0501')).st, 'J').r.rechazada).toBe(true)
    expect(insertar(insertar(en(SIN_DISTRITO, 13), '0501-').st, '1').r.rechazada).toBe(true)
    // Si el usuario sitúa el cursor allí (sin salto), la edición de «JR» es deliberada.
    expect(insertar({ ...tras, salto: null }, 'J').st.v).toBe('00999-2026-0-0501-JJR-CI-01')
  })

  it('Retroceso y Supr después de la reparación: el guion obligatorio solo mueve el cursor', () => {
    const tras = insertar(teclear(en(SIN_DISTRITO, 13), '0501'), '-').st
    expect(tecla(tras, 'Backspace').st).toEqual(en(COMPLETO, 17))
    // Supr sobre el guion obligatorio deja el cursor al inicio de «JR» y lo protege (FIX-07, H-D).
    expect(tecla(en(COMPLETO, 17), 'Delete').st).toEqual(en(COMPLETO, 18, 18, 18))
    expect(tecla(en(COMPLETO, 17), 'Backspace').st).toEqual(en('00999-2026-0-050-JR-CI-01', 16))
  })

  it('Retroceso, Supr y selección mientras «0501JR» está junto', () => {
    const junto = teclear(en(SIN_DISTRITO, 13), '0501')
    expect(tecla(junto, 'Backspace').st).toEqual(en('00999-2026-0-050JR-CI-01', 16))
    expect(tecla(en(junto.v, 13), 'Delete').st).toEqual(en('00999-2026-0-501JR-CI-01', 13))
    expect(insertar(en(junto.v, 13, 17), '0502').st).toEqual(en('00999-2026-0-0502JR-CI-01', 17))
  })

  it('no se reabren redistribuciones: lo nuevo no se pega a un segmento escrito ni lo parte', () => {
    for (const [inicio, texto] of [
      [11, '0 5'],
      [12, '0-0501'],
      [13, '01-JR'],
      [14, '0-'],
      [14, '0501-'],
      [14, 'R-CI'],
      [15, '01-JR'],
      [15, 'R-CI'],
    ] as const) {
      const { st, r } = insertar(en(SIN_DISTRITO, inicio), texto)
      expect(r.rechazada).toBe(true)
      expect(st.v).toBe(SIN_DISTRITO)
    }
    // FIX-07 (H-E): «JR» estaba en su sitio (el órgano); insertar delante lo movería.
    const { st, r } = insertar(en('00999-2026-0-0-JR', 14), '501-CI')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_PEGADO_ALTERA_SEGMENTOS)
    expect(st.v).toBe('00999-2026-0-0-JR')
  })

  it('limitación: si todos los segmentos podían estar donde estaban, no se sabe qué falta y se rechaza', () => {
    const { st, r } = insertar(en('00999-2026-0-JR-CI', 13), '0501-')
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe('00999-2026-0-JR-CI')
  })
})

// ---------------------------------------------------------------- O-4
describe('TASK-UX-04E-FIX-13 (O-4): pegar sin separadores no reparte lo escrito', () => {
  it('reproducción A: «00999-2026-0501-JR-CI-01» [7,10) + «2026» se rechaza', () => {
    const { st, r } = insertar(en(SIN_INCIDENTE, 7, 10), '2026')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_REDISTRIBUCION_AUTOMATICA)
    expect(st).toEqual(en(SIN_INCIDENTE, 7, 10))
    expect(st.v).not.toBe('00999-2202-6-0501-JR-CI-01')
  })

  it('reproducción B: «2024-15-1A2B-SP-PE-005» + «0501» en 7 se rechaza', () => {
    const { st, r } = insertar(en(ANIO_CORTO, 7), '0501')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_REDISTRIBUCION_AUTOMATICA)
    expect(st).toEqual(en(ANIO_CORTO, 7))
  })

  it.each([
    // [valor, inicio, fin, texto, valor que FIX-12 aceptaba]
    [SIN_INCIDENTE, 7, 10, '2027', '00999-2202-7-0501-JR-CI-01'],
    [SIN_INCIDENTE, 9, 12, '05', '00999-2020-5501-JR-CI-01'],
    [ANIO_CORTO, 7, 10, '0501', '2024-1505-012B-SP-PE-005'],
    [ANIO_CORTO, 6, 6, '2026-0', '2024-1202-6-05-1A2B-SP-PE-005'],
    [ANIO_CORTO, 6, 6, '0501-', '2024-1050-1-5-1A2B-SP-PE-005'],
    [COMPLETO, 8, 12, '2026', '00999-2020-26-0501-JR-CI-01'],
    [COMPLETO, 9, 12, '05', '00999-2020-5-0501-JR-CI-01'],
    [COMPLETO, 10, 14, '1A', '00999-2026-1-A501-JR-CI-01'],
    [COMPLETO, 12, 15, '0A', '00999-2026-00-A01-JR-CI-01'],
    ['00999-202-0501-JR-CI-01', 9, 9, '60', COMPLETO],
    ['00999-202-0501-JR-CI-01', 7, 7, '2026-0', '00999-2202-6-002-0501-JR-CI-01'],
    ['0001-2020-1-12-A-B-1', 7, 11, '2026', '0001-2020-26-12-A-B-1'],
    ['00999-2026-0-0501-JR-CI', 8, 12, '0501', '00999-2005-01-0501-JR-CI'],
  ] as const)('«%s» [%i,%i) + «%s»: rechazado; no se forma «%s»', (valor, inicio, fin, texto, defectuoso) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(valor, inicio, fin))
    expect(st.v).not.toBe(defectuoso)
  })

  it('alternativas: separadores explícitos o el segmento completo seleccionado', () => {
    expect(insertar(en(SIN_INCIDENTE, 6, 10), '2026-0').st.v).toBe(COMPLETO)
    expect(insertar(en(SIN_INCIDENTE, 6, 11), '2026-0-').st.v).toBe(COMPLETO)
    expect(insertar(en(SIN_INCIDENTE, 10), '-0').st.v).toBe(COMPLETO)
    expect(insertar(en(SIN_INCIDENTE, 6, 10), '20260').st.v).toBe(COMPLETO)
    // Tecla a tecla cada paso es visible: «202» + «6» y después «0» tras el año completo.
    const anio = insertar(en('00999-202-0501-JR-CI-01', 9), '6').st
    expect(anio.v).toBe(SIN_INCIDENTE)
    expect(insertar(anio, '0').st.v).toBe(COMPLETO)
  })

  it('el pegado de un número completo inequívoco, con o sin separadores, se acepta', () => {
    expect(insertar(en(ANIO_CORTO, 0, ANIO_CORTO.length), COMPLETO).st.v).toBe(COMPLETO)
    expect(insertar(en(ANIO_CORTO, 0, ANIO_CORTO.length), '000120260AY01JC1').st.v).toBe('0001-2026-0-AY01-J-C-1')
    expect(insertar(en('', 0), '000120260AY01JC1').st.v).toBe('0001-2026-0-AY01-J-C-1')
    expect(insertar(en(SIN_INCIDENTE, 0, SIN_INCIDENTE.length), ' 00999 2026 0 0501 JR CI 01 ').st.v).toBe(COMPLETO)
  })

  it('pegados parciales legítimos siguen aceptándose', () => {
    expect(insertar(en('00999-2026', 10), '-0').st.v).toBe('00999-2026-0')
    expect(insertar(en('00999-2026-0-05', 15), '01-JR').st.v).toBe('00999-2026-0-0501-JR')
    expect(insertar(en('00123-2024-15-1A2B-SP-PE-005', 6, 12), '2026').st.v).toBe('00123-2026-5-1A2B-SP-PE-005')
    expect(insertar(en(COMPLETO, 9, 11), '7').st.v).toBe('00999-2027-0-0501-JR-CI-01')
    expect(insertar(en(COMPLETO, 13, 17), '1801').st.v).toBe('00999-2026-0-1801-JR-CI-01')
  })
})

// ---------------------------------------------------------------- regresiones mínimas
describe('TASK-UX-04E-FIX-13: D-1 y D-2 siguen protegidos', () => {
  it.each([
    [SIN_INCIDENTE, 6, 9, '2026'],
    [SIN_INCIDENTE, 6, 9, '2027'],
    [SIN_INCIDENTE, 6, 9, '1999'],
    [SIN_INCIDENTE, 11, 11, '0A'],
    [SIN_INCIDENTE, 11, 11, '1A'],
    [SIN_INCIDENTE, 11, 11, '1J'],
    [SIN_INCIDENTE, 11, 12, '1A'],
    [SIN_INCIDENTE, 10, 12, '1A'],
    [SIN_INCIDENTE, 11, 14, '1A'],
    [SIN_INCIDENTE, 9, 11, '1A'],
    ['00123-2024-151A2B-SP-PE-005', 11, 14, '0'],
    ['00999-2026-0-JR-CI-01', 19, 19, 'A'],
  ] as const)('D-1 «%s» [%i,%i) + «%s»: rechazado', (valor, inicio, fin, texto) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(valor, inicio, fin))
  })

  it('D-2 A, B y C', () => {
    expect(insertar(en(ANIO_Y_DISTRITO, 11), 'A').r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    expect(insertar(en('4444202644ABAB44', 0, 2), '0').r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    const c = teclear(en(ANIO_CORTO, 6, 9), '050')
    expect(c.v).toBe('2024-1050A2B-SP-PE-005')
    expect(insertar(c, '1').r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
  })

  it('la reparación paso a paso de una concatenación pegada sigue funcionando', () => {
    let st = en('00999202600501JRCI01', 0)
    // TASK-UX-04E-FIX-14 (H-1): el separador escrito dentro de una concatenación ya no materializa cortes automáticos
    // («2026|00…»): queda «202600501JRCI01» junto y el usuario separa el año (10). Ver TaskUx04eFix14.
    for (const p of [5, 10, 12, 17, 20]) st = separar({ ...st, s: p, e: p, salto: null }).st
    expect(st.v).toBe(COMPLETO)
  })
})

// ---------------------------------------------------------------- oráculo independiente
const SEP = /[\s\-_./\\,]/
const COMPLETO_REGEX = /^[0-9]{4,6}-[0-9]{4}-[0-9]{1,2}-[0-9A-Z]{2,6}-[A-Z]{1,5}-[A-Z]{1,5}-[0-9]{1,3}$/
/** Texto que no puede ser ningún segmento (concatenación o desborde): FIX-12 admite su reparación parcial. */
const hayConcatenacion = (valor: string) => valor.split(SEP).some((s) => s !== '' && !/^[0-9A-Z]{1,6}$/.test(s))

/**
 * Cortes automáticos indebidos de una edición aceptada [inicio, fin) + texto → resultado. Se etiqueta cada letra o
 * dígito del texto editado con su procedencia (nuevo, o el segmento escrito del que viene) y se recorren los límites
 * de segmento del resultado que no corresponden a un separador del texto editado (cortes de la máscara) en tramos que
 * contienen texto nuevo. Un corte es indebido si a un lado queda un segmento «mixto» (mezcla lo nuevo con lo escrito,
 * o se lleva solo parte de un segmento escrito) y el otro lado no es un segmento escrito entero.
 */
const cortesIndebidos = (anterior: string, inicio: number, fin: number, texto: string, resultado: string): string[] => {
  const crudo = anterior.slice(0, inicio) + texto + anterior.slice(fin)
  const segmentoDe: number[] = []
  let n = 0
  for (const c of anterior) {
    if (SEP.test(c)) n += 1
    segmentoDe.push(n)
  }
  const etiquetas: number[] = []
  const tramos: number[] = []
  let tramo = 0
  for (let i = 0; i < crudo.length; i += 1) {
    if (SEP.test(crudo[i])) {
      tramo += 1
      continue
    }
    const finTexto = inicio + texto.length
    etiquetas.push(i < inicio ? segmentoDe[i] : i < finTexto ? -1 : segmentoDe[i - finTexto + fin])
    tramos.push(tramo)
  }
  const destino: number[] = []
  let s = 0
  for (const c of resultado) {
    if (c === '-') s += 1
    else destino.push(s)
  }
  if (destino.length !== etiquetas.length) return [`${anterior} [${inicio},${fin}) + ${texto}: caracteres perdidos`]
  const tipo = (segmento: number): 'nuevo' | 'entero' | 'mixto' => {
    const propias = etiquetas.filter((_, k) => destino[k] === segmento)
    if (propias.every((e) => e === -1)) return 'nuevo'
    const origen = propias[0]
    if (propias.some((e) => e !== origen)) return 'mixto'
    return etiquetas.every((e, k) => e !== origen || destino[k] === segmento) ? 'entero' : 'mixto'
  }
  const indebidos: string[] = []
  for (let k = 1; k < etiquetas.length; k += 1) {
    if (tramos[k] !== tramos[k - 1] || destino[k] === destino[k - 1]) continue
    if (!etiquetas.some((e, j) => e === -1 && tramos[j] === tramos[k])) continue
    const a = tipo(destino[k - 1])
    const b = tipo(destino[k])
    if ((a === 'mixto' && b !== 'entero') || (b === 'mixto' && a !== 'entero')) {
      indebidos.push(`${anterior} [${inicio},${fin}) + «${texto}» → ${resultado}`)
    }
  }
  return indebidos
}

/** Se examina el invariante cuando la edición inserta algo en medio del texto sin reemplazar el valor completo. */
const sujetaAlInvariante = (anterior: string, inicio: number, fin: number, texto: string, resultado: string) =>
  texto !== '' &&
  !(inicio === 0 && fin === anterior.length) &&
  /[^\s\-_./\\,]/.test(anterior.slice(fin)) &&
  (COMPLETO_REGEX.test(resultado) || !hayConcatenacion(anterior))

const BASES_INVARIANTE = [
  COMPLETO,
  SIN_INCIDENTE,
  ANIO_Y_DISTRITO,
  SIN_DISTRITO,
  ANIO_CORTO,
  '00999-202-0501-JR-CI-01',
  '00123-2024-15-1A2B-SP-PE-005',
  '0001-2020-1-12-A-B-1',
  '00999-2026-0-0501-JR-CI',
  '00999-2026-0-05',
  '00999-2026-0-0-JR',
  '00999-2026-0-0501-JR-CI01',
]
const TEXTOS_INVARIANTE = ['0', '6', 'A', '-', '0-', '0 5', '0-5', '05', '60', '1A', '2026', '0501', '0501-', '-0501', '-0-', '2026-0', '20260']

describe('TASK-UX-04E-FIX-13: invariante con oráculo independiente', () => {
  it.each(BASES_INVARIANTE)('«%s»: ninguna edición aceptada de un paso reparte lo escrito con lo nuevo', (base) => {
    const indebidos: string[] = []
    let examinadas = 0
    for (let i = 0; i <= base.length; i += 1) {
      for (let f = i; f <= Math.min(base.length, i + 4); f += 1) {
        for (const x of TEXTOS_INVARIANTE) {
          const { st, r } = insertar(en(base, i, f), x)
          if (r.rechazada) {
            expect(st.v).toBe(base)
            continue
          }
          if (st.v === base || !sujetaAlInvariante(base, i, f, x, st.v)) continue
          examinadas += 1
          indebidos.push(...cortesIndebidos(base, i, f, x, st.v))
        }
      }
    }
    expect(examinadas).toBeGreaterThan(0)
    expect(indebidos).toEqual([])
  })

  it('recorridos aleatorios reproducibles (semillas 1 a 40, 30 pasos): ningún paso aceptado reparte lo escrito', () => {
    const generador = (semilla: number) => () => {
      semilla = (semilla + 0x6d2b79f5) | 0
      let t = Math.imul(semilla ^ (semilla >>> 15), 1 | semilla)
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296
    }
    const TEXTOS = ['0', '1', '5', '6', 'A', 'J', 'R', '-', ' ', '0-', '05', '60', '2026', '0501', '0501-', '-0501', '1A', 'CI-01']
    const indebidos: string[] = []
    let aceptados = 0
    for (let semilla = 1; semilla <= 40; semilla += 1) {
      const azar = generador(semilla)
      const elegir = <T,>(lista: readonly T[]) => lista[Math.floor(azar() * lista.length)]
      let st = en(elegir(BASES_INVARIANTE), 0)
      for (let paso = 0; paso < 30; paso += 1) {
        const inicio = Math.floor(azar() * (st.v.length + 1))
        const fin = Math.min(st.v.length, inicio + (azar() < 0.6 ? 0 : Math.floor(azar() * 5)))
        const previo = { ...st, s: inicio, e: fin }
        const operacion = azar()
        if (operacion < 0.7) {
          const texto = elegir(TEXTOS)
          const { st: nuevo, r } = insertar(previo, texto)
          if (r.rechazada) expect(nuevo.v).toBe(previo.v)
          else if (nuevo.v !== previo.v) {
            aceptados += 1
            if (sujetaAlInvariante(previo.v, inicio, fin, texto, nuevo.v)) {
              indebidos.push(...cortesIndebidos(previo.v, inicio, fin, texto, nuevo.v))
            }
          }
          st = nuevo
        } else if (operacion < 0.9) {
          if (previo.v === '') continue
          const { st: nuevo } = tecla(previo, azar() < 0.5 ? 'Backspace' : 'Delete')
          st = nuevo
        } else {
          st = separar(previo).st
        }
        if (st.v === '') st = en(elegir(BASES_INVARIANTE), 0)
      }
    }
    expect(aceptados).toBeGreaterThan(100)
    expect(indebidos).toEqual([])
  })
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
const borrarEnCampo = (input: HTMLInputElement, nombre: 'Backspace' | 'Delete') => {
  const s = input.selectionStart ?? 0
  const e = input.selectionEnd ?? s
  const colapsada = s === e
  const inicio = colapsada ? (nombre === 'Delete' ? s : s - 1) : s
  const fin = colapsada ? inicio + 1 : e
  fireEvent.keyDown(input, { key: nombre })
  const v = input.value
  fijarValorNativo(
    input,
    v.slice(0, inicio) + v.slice(fin),
    inicio,
    nombre === 'Delete' ? 'deleteContentForward' : 'deleteContentBackward'
  )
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

describe('TASK-UX-04E-FIX-13 en el campo del número de expediente', () => {
  it('O-1: [10,11) + pegar «0-» deja valor y selección intactos, muestra la alerta y no emite nada', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial={ANIO_Y_DISTRITO} />)
    clic(campo(), 10, 11)
    pegarEnCampo(campo(), '0-')
    expect(campo().value).toBe(ANIO_Y_DISTRITO)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([10, 11])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_CONCATENACION_AMBIGUA)
    expect(emitidos).toEqual([])
  })

  it('O-4 A y B en el campo: rechazados con la alternativa explicada y nada emitido', () => {
    emitidos.length = 0
    const { unmount } = render(<CampoExpediente inicial={SIN_INCIDENTE} />)
    clic(campo(), 7, 10)
    pegarEnCampo(campo(), '2026')
    expect(campo().value).toBe(SIN_INCIDENTE)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([7, 10])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_REDISTRIBUCION_AUTOMATICA)
    unmount()
    render(<CampoExpediente inicial={ANIO_CORTO} />)
    clic(campo(), 7)
    pegarEnCampo(campo(), '0501')
    expect(campo().value).toBe(ANIO_CORTO)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([7, 7])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_REDISTRIBUCION_AUTOMATICA)
    expect(emitidos).toEqual([])
  })

  it('O-3: teclear «0501» y pulsar «Separar segmento» completa el número; la tecla siguiente no amplía «JR»', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial={SIN_DISTRITO} />)
    clic(campo(), 13)
    for (const c of '0501') escribirEnCampo(campo(), c)
    expect(campo().value).toBe('00999-2026-0-0501JR-CI-01')
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([17, 17])
    separarEnCampo()
    expect(campo().value).toBe(COMPLETO)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([18, 18])
    escribirEnCampo(campo(), 'J')
    expect(campo().value).toBe(COMPLETO)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTO_YA_ESCRITO)
    expect(emitidos[emitidos.length - 1]).toBe(COMPLETO)
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
  })

  it('O-3: teclear «0501-» en el campo; Retroceso y Supr sobre el guion nuevo solo mueven el cursor', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial={SIN_DISTRITO} />)
    clic(campo(), 13)
    for (const c of '0501-') escribirEnCampo(campo(), c)
    expect(campo().value).toBe(COMPLETO)
    borrarEnCampo(campo(), 'Backspace')
    expect(campo().value).toBe(COMPLETO)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([17, 17])
    borrarEnCampo(campo(), 'Delete')
    expect(campo().value).toBe(COMPLETO)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([18, 18])
    expect(emitidos).toEqual([
      '00999-2026-0-0JR-CI-01',
      '00999-2026-0-05JR-CI-01',
      '00999-2026-0-050JR-CI-01',
      '00999-2026-0-0501JR-CI-01',
      COMPLETO,
    ])
  })

  it('O-3: pegar «-0501» tras el incidente en el campo completa el número', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial={SIN_DISTRITO} />)
    clic(campo(), 12)
    pegarEnCampo(campo(), '-0501')
    expect(campo().value).toBe(COMPLETO)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([17, 17])
    expect(emitidos).toEqual([COMPLETO])
  })
})
