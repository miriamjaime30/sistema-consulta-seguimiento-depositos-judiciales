import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_SEGMENTACION_AMBIGUA,
  conSaltoSeparador,
  editarNumeroExpediente,
  errorNumeroExpediente,
  esNumeroExpedienteValido,
  normalizarNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-15: la excepción «una sola tecla al final» de FIX-14 (`cortesNoForzados`) permitía que la máscara
 * eligiera una segmentación ambigua al escribir carácter a carácter: «00999-2026-11» + «A» daba «00999-2026-11-A»
 * (incidente «11», distrito «A…») aunque «00999-2026-1-1A…» también es válida, y al seguir escribiendo el número
 * quedaba completo y válido sin aviso. El mismo texto pegado se rechazaba. Ahora la tecla sigue la misma regla que el
 * pegado: un guion automático solo se inserta si el corte está en todas las segmentaciones compatibles con lo escrito.
 *
 * Las pruebas del campo simulan en jsdom el orden de eventos; no sustituyen la verificación en un navegador real, en
 * un dispositivo táctil ni con un IME real.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'

interface Estado {
  v: string
  s: number
  e: number
  salto: number | null
}
const en = (v: string, s: number = v.length, e = s, salto: number | null = null): Estado => ({ v, s, e, salto })
const editar = (st: Estado, crudo: string, cursor: number) => {
  const opciones = { seleccion: { inicio: st.s, fin: st.e }, saltoSeparador: st.salto }
  const r = conSaltoSeparador(st.v, crudo, cursor, opciones, editarNumeroExpediente(st.v, crudo, cursor, opciones))
  return { st: { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin, salto: r.saltoSeparador ?? null }, r }
}
const insertar = (st: Estado, texto: string) =>
  editar(st, st.v.slice(0, st.s) + texto + st.v.slice(st.e), st.s + texto.length)
/** Escribe carácter a carácter; devuelve el estado final y los avisos de las teclas rechazadas. */
const teclear = (st: Estado, texto: string) => {
  let actual = st
  const avisos: string[] = []
  const valores: string[] = []
  for (const c of texto) {
    const { st: nuevo, r } = insertar(actual, c)
    if (r.rechazada) avisos.push(r.aviso ?? '')
    actual = nuevo
    valores.push(actual.v)
  }
  return { st: actual, avisos, valores }
}
const pegar = (st: Estado, texto: string) => insertar(st, texto)

// Enumerador propio (independiente de la máscara) de las lecturas completas compatibles con los separadores escritos.
const SEGMENTOS: [number, number, RegExp][] = [
  [4, 6, /^[0-9]+$/],
  [4, 4, /^[0-9]+$/],
  [1, 2, /^[0-9]+$/],
  [2, 6, /^[0-9A-Z]+$/],
  [1, 5, /^[A-Z]+$/],
  [1, 5, /^[A-Z]+$/],
  [1, 3, /^[0-9]+$/],
]
const lecturas = (texto: string): string[] => {
  const tramos = texto.toUpperCase().split(/[\s\-_./\\,]/)
  if (tramos.some((t) => t === '')) return []
  const out: string[] = []
  const rec = (t: number, pos: number, idx: number, acc: string[]) => {
    if (t === tramos.length) {
      if (idx === 7) out.push(acc.join('-'))
      return
    }
    if (idx === 7) return
    const [min, max, re] = SEGMENTOS[idx]
    for (let l = min; l <= max && pos + l <= tramos[t].length; l += 1) {
      const s = tramos[t].slice(pos, pos + l)
      if (!re.test(s)) continue
      if (pos + l === tramos[t].length) rec(t + 1, 0, idx + 1, [...acc, s])
      else rec(t, pos + l, idx + 1, [...acc, s])
    }
  }
  rec(0, 0, 0, [])
  return out
}

describe('TASK-UX-04E-FIX-15 (A–C): «00999-2026-11A» no se acepta con una segmentación elegida por la máscara', () => {
  it('A: escribir carácter a carácter rechaza la «A» tras «11», conserva el valor y explica el motivo', () => {
    const { st, avisos, valores } = teclear(en(''), '00999-2026-11A')
    expect(st).toEqual(en('00999-2026-11'))
    expect(avisos).toEqual([MENSAJE_SEGMENTACION_AMBIGUA])
    expect(valores).not.toContain('00999-2026-11-A')
  })

  it('B: pegar el mismo contenido (entero, por partes o la «A» sola) se rechaza con el mismo motivo', () => {
    for (const [estado, texto] of [
      [en(''), '00999-2026-11A'],
      [en('00999-2026'), '-11A'],
      [en('00999-2026-'), '11A'],
      [en('00999-2026-11'), 'A'],
    ] as const) {
      const { st, r } = pegar(estado, texto)
      expect(r.rechazada).toBe(true)
      expect(r.aviso).toBe(MENSAJE_SEGMENTACION_AMBIGUA)
      expect(st).toEqual(estado)
    }
  })

  it('C: escribir el número completo sin el separador ambiguo nunca deja un valor válido', () => {
    for (const texto of ['00999-2026-11A2B-JR-CI-01', '00999-202611A2B-JR-CI-01', '00999-2026-10JR-JR-CI-01', '00123-2024-05A2B-SP-PE-005']) {
      const { valores } = teclear(en(''), texto)
      for (const v of valores) {
        expect(esNumeroExpedienteValido(v)).toBe(false)
        expect(normalizarNumeroExpediente(v)).toBeNull()
      }
      const pegado = pegar(en(''), texto)
      expect(pegado.r.rechazada).toBe(true)
    }
  })
})

describe('TASK-UX-04E-FIX-15 (D): con el separador explícito se escribe la lectura pretendida', () => {
  it.each([
    ['00999-2026-11-A2B-JR-CI-01', '00999-2026-11-A2B-JR-CI-01'],
    ['00999-2026-1-1A2B-JR-CI-01', '00999-2026-1-1A2B-JR-CI-01'],
    ['00999 2026 11 A2B JR CI 01', '00999-2026-11-A2B-JR-CI-01'],
    ['00999-202611-A2B-JR-CI-01', '00999-2026-11-A2B-JR-CI-01'],
    ['00999-2026-10-JR-JR-CI-01', '00999-2026-10-JR-JR-CI-01'],
    ['00999-2026-1-0JR-JR-CI-01', '00999-2026-1-0JR-JR-CI-01'],
  ])('teclear «%s» → «%s», sin avisos', (texto, esperado) => {
    const { st, avisos } = teclear(en(''), texto)
    expect(avisos).toEqual([])
    expect(st.v).toBe(esperado)
    expect(esNumeroExpedienteValido(st.v)).toBe(true)
  })

  it('«Separar segmento» tras «11» y después «A» da el incidente «11»; tras el primer «1», el incidente «1»', () => {
    const r = separarSegmentoExpediente('00999-2026-11', 13)
    expect(r).toMatchObject({ valor: '00999-2026-11-', rechazada: false })
    expect(insertar(en(r.valor), 'A').st.v).toBe('00999-2026-11-A')
    const r1 = separarSegmentoExpediente('00999-2026-1', 12)
    expect(r1.valor).toBe('00999-2026-1-')
    expect(teclear(en(r1.valor), '1A2B').st.v).toBe('00999-2026-1-1A2B')
  })
})

describe('TASK-UX-04E-FIX-15 (E): incidentes de uno y dos dígitos seguidos de letras', () => {
  it.each([
    ['00999-2026-1', 'A', '00999-2026-1-A'],
    ['00999-2026-0', 'J', '00999-2026-0-J'],
    ['00999-2026-9', 'Z', '00999-2026-9-Z'],
  ])('un dígito: «%s» + «%s» → «%s» (el corte es el único posible)', (valor, c, esperado) => {
    const { st, r } = insertar(en(valor), c)
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(esperado)
  })

  it.each([
    ['00999-2026-11', 'A'],
    ['00999-2026-10', 'J'],
    ['00999-2026-05', 'A'],
    ['00999-2026-99', 'Z'],
    ['123456-2024-12', 'A'],
  ])('dos dígitos: «%s» + «%s» se rechaza (también podría ser incidente de un dígito)', (valor, c) => {
    const { st, r } = insertar(en(valor), c)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEGMENTACION_AMBIGUA)
    expect(st.v).toBe(valor)
  })

  it('un incidente de dos dígitos seguido de un dígito no inventa ningún corte', () => {
    expect(teclear(en(''), '00999-2026-10501').st.v).not.toMatch(/-10-501|-1-0501/)
  })
})

describe('TASK-UX-04E-FIX-15 (F): números completos habituales', () => {
  it.each([
    [COMPLETO, COMPLETO],
    ['00999 2026 0 0501 JR CI 01', COMPLETO],
    ['00999-20260-0501-JR-CI01', COMPLETO],
    ['123456-2024-12-AY01-SP-PE-005', '123456-2024-12-AY01-SP-PE-005'],
    ['0001-2020-1-05-J-C-1', '0001-2020-1-05-J-C-1'],
    ['00123-2024-15-1A2B-SP-PE-005', '00123-2024-15-1A2B-SP-PE-005'],
  ])('teclear «%s» → «%s» sin avisos; pegarlo da lo mismo', (texto, esperado) => {
    const { st, avisos } = teclear(en(''), texto)
    expect(avisos).toEqual([])
    expect(st.v).toBe(esperado)
    expect(pegar(en(''), texto).st.v).toBe(esperado)
    expect(errorNumeroExpediente(esperado, { exigirCompleto: true })).toBeNull()
  })

  it('las ediciones habituales sobre el número completo siguen funcionando', () => {
    expect(teclear(en(COMPLETO, 6, 10), '2025').st.v).toBe('00999-2025-0-0501-JR-CI-01')
    expect(teclear(en(COMPLETO, 11, 12), '12').st.v).toBe('00999-2026-12-0501-JR-CI-01')
    expect(pegar(en(COMPLETO, 13, 17), 'AY01').st.v).toBe('00999-2026-0-AY01-JR-CI-01')
    expect(teclear(en(COMPLETO, 24, 26), '7').st.v).toBe('00999-2026-0-0501-JR-CI-7')
  })
})

describe('TASK-UX-04E-FIX-15 (G): reproducciones H-1, H-2 y H-3 de FIX-13', () => {
  it('H-1: pegar, separar en 4 y «-01» al final no completa el número', () => {
    let st = pegar(en(''), '009992026-0501-JR-CI').st
    const r = separarSegmentoExpediente(st.v, 4)
    expect(r.valor).toBe('0099-92026-0501-JR-CI')
    st = en(r.valor)
    for (const texto of ['-01', '-', '0']) {
      const p = pegar(st, texto)
      expect(p.r.rechazada).toBe(true)
    }
    const { st: final } = teclear(st, '-01')
    expect(final.v).not.toBe('0099-9202-6-0501-JR-CI-01')
    expect(esNumeroExpedienteValido(final.v)).toBe(false)
  })

  it('H-2: el pegado ambiguo se rechaza', () => {
    const { st, r } = pegar(en(''), '00999-2026-11A2B-JR-CI-01')
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe('')
  })

  it('H-3: «-0501-» en 4 se rechaza; el segmento que falta se inserta en su sitio', () => {
    expect(pegar(en('00999-2026-JR-CI-01', 4), '-0501-').r.rechazada).toBe(true)
    expect(pegar(en('00999-2026-JR-CI-01', 11), '0-0501-').st.v).toBe(COMPLETO)
    expect(pegar(en('00999-2026-0-JR-CI-01', 13), '0501-').st.v).toBe(COMPLETO)
  })
})

describe('TASK-UX-04E-FIX-15: propiedad — escribir y pegar siguen la misma regla de ambigüedad', () => {
  it('ningún número tecleado carácter a carácter queda completo con una lectura ambigua o distinta de la del pegado', () => {
    // Generador determinista (semilla fija) de números válidos; se omiten combinaciones de separadores.
    let x = 20261210
    const azar = () => {
      x ^= x << 13
      x >>>= 0
      x ^= x >>> 17
      x ^= x << 5
      x >>>= 0
      return x / 4294967296
    }
    const de = (alfabeto: string, n: number) => Array.from({ length: n }, () => alfabeto[Math.floor(azar() * alfabeto.length)]).join('')
    const objetivos: string[][] = [
      ['00999', '2026', '1', '1A2B', 'JR', 'CI', '01'],
      ['00999', '2026', '11', 'A2B', 'JR', 'CI', '01'],
      ['00999', '2026', '10', 'JR', 'C', 'I', '01'],
      ['00999', '2026', '0', '0501', 'JR', 'CI', '01'],
    ]
    for (let i = 0; i < 60; i += 1) {
      objetivos.push([
        de('0123456789', 4 + Math.floor(azar() * 3)),
        de('0123456789', 4),
        de('0123456789', 1 + Math.floor(azar() * 2)),
        de('0123456789ABJRZ', 2 + Math.floor(azar() * 5)),
        de('ABCIJRSPZ', 1 + Math.floor(azar() * 5)),
        de('ABCIJRSPZ', 1 + Math.floor(azar() * 5)),
        de('0123456789', 1 + Math.floor(azar() * 3)),
      ])
    }
    const problemas: string[] = []
    let completos = 0
    for (const seg of objetivos) {
      for (let omitidos = 0; omitidos < 64; omitidos += 1) {
        let texto = seg[0]
        for (let k = 1; k < 7; k += 1) texto += ((omitidos >> (k - 1)) & 1 ? '' : '-') + seg[k]
        const tecleado = teclear(en(''), texto).st.v
        if (!esNumeroExpedienteValido(tecleado)) continue
        completos += 1
        // Lo escrito por el usuario (sus separadores) debe admitir una única lectura, que es la aceptada.
        const posibles = lecturas(texto)
        if (posibles.length !== 1 || posibles[0] !== tecleado) problemas.push(`${texto} → ${tecleado} (${posibles.join(' | ')})`)
        const pegado = pegar(en(''), texto).st.v
        if (pegado !== tecleado) problemas.push(`${texto}: tecleado ${tecleado}, pegado ${pegado}`)
      }
    }
    expect(completos).toBeGreaterThan(300)
    expect(problemas).toEqual([])
  }, 120000)
})

// ---------------------------------------------------------------- campo (jsdom)
const fijarValorNativo = (input: HTMLInputElement, valor: string, cursor: number, inputType: string) => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, valor)
  input.setSelectionRange(cursor, cursor)
  input.dispatchEvent(new InputEvent('input', { bubbles: true, inputType }))
}
const escribirEnCampo = (input: HTMLInputElement, texto: string) => {
  for (const c of texto) {
    const inicio = input.selectionStart ?? 0
    const fin = input.selectionEnd ?? inicio
    fireEvent.keyDown(input, { key: c })
    const v = input.value
    fijarValorNativo(input, v.slice(0, inicio) + c + v.slice(fin), inicio + 1, 'insertText')
  }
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

describe('TASK-UX-04E-FIX-15 en el campo del número de expediente', () => {
  it('escribir «00999-2026-11A2B-JR-CI-01» nunca emite un valor válido; la «A» se rechaza con aviso', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="" />)
    campo().focus()
    escribirEnCampo(campo(), '00999-2026-11A')
    expect(campo().value).toBe('00999-2026-11')
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTACION_AMBIGUA)
    escribirEnCampo(campo(), '2B-JR-CI-01')
    expect(emitidos.some((v) => esNumeroExpedienteValido(v))).toBe(false)
    expect(emitidos).not.toContain('00999-2026-11-A')
    expect(esNumeroExpedienteValido(campo().value)).toBe(false)
  })

  it('pegar el mismo contenido tampoco cambia el campo', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="" />)
    campo().focus()
    pegarEnCampo(campo(), '00999-2026-11A')
    expect(campo().value).toBe('')
    expect(emitidos).toEqual([])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTACION_AMBIGUA)
  })

  it('con el guion o «Separar segmento» escrito por el usuario se acepta y queda válido', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="" />)
    campo().focus()
    escribirEnCampo(campo(), '00999-2026-11')
    fireEvent.click(screen.getByRole('button', { name: /separar segmento/i }))
    escribirEnCampo(campo(), 'A2B-JR-CI-01')
    expect(campo().value).toBe('00999-2026-11-A2B-JR-CI-01')
    expect(emitidos[emitidos.length - 1]).toBe('00999-2026-11-A2B-JR-CI-01')
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
  })

  it('el número habitual se escribe igual que antes', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="" />)
    campo().focus()
    escribirEnCampo(campo(), COMPLETO)
    expect(campo().value).toBe(COMPLETO)
    expect(emitidos[emitidos.length - 1]).toBe(COMPLETO)
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
