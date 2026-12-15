import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_HUECO_SEGMENTO,
  MENSAJE_PEGADO_INVADE_SEGMENTOS,
  MENSAJE_SEPARADORES_SEGUIDOS,
  MENSAJE_SEPARADOR_SOBRANTE,
  editarNumeroExpediente,
  normalizarNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-05: regresiones de la auditoría independiente de TASK-UX-04E-FIX-04.
 * - H-01 (medio): en números PARCIALES el separador obligatorio se podía borrar y unir segmentos.
 * - B-α (alto): un pegado en un hueco podía invadir segmentos existentes y crear otro expediente válido.
 * - B-β (bajo): «Sobra un separador» o «Falta …» en estados que no permiten afirmarlo.
 *
 * Todos los valores esperados son literales; ninguno se calcula con la función que se prueba. Las pruebas del campo
 * son simulaciones jsdom: no sustituyen la verificación en un navegador real (Opera).
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'

interface Estado {
  v: string
  s: number
  e: number
}
const en = (v: string, s: number, e = s): Estado => ({ v, s, e })

const tecla = (st: Estado, nombre: 'Backspace' | 'Delete'): Estado => {
  const suprimir = nombre === 'Delete'
  const inicio = suprimir ? st.s : st.s - 1
  const r = editarNumeroExpediente(st.v, st.v.slice(0, inicio) + st.v.slice(inicio + 1), inicio, {
    suprimir,
    seleccion: { inicio: st.s, fin: st.e },
  })
  return { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin }
}
const pulsar = (st: Estado, nombre: 'Backspace' | 'Delete', veces: number): Estado[] => {
  const pasos: Estado[] = []
  for (let i = 0; i < veces; i += 1) {
    st = tecla(st, nombre)
    pasos.push(st)
  }
  return pasos
}
const insertar = (st: Estado, texto: string) => {
  const r = editarNumeroExpediente(st.v, st.v.slice(0, st.s) + texto + st.v.slice(st.e), st.s + texto.length, {
    seleccion: { inicio: st.s, fin: st.e },
  })
  return { st: { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin }, r }
}
const teclear = (st: Estado, texto: string): { st: Estado; rechazos: string[] } => {
  const rechazos: string[] = []
  for (const c of texto) {
    const paso = insertar(st, c)
    if (paso.r.rechazada) rechazos.push(c)
    st = paso.st
  }
  return { st, rechazos }
}

describe('TASK-UX-04E-FIX-05 (H-01): el separador obligatorio se conserva también en números parciales', () => {
  it.each([
    ['00999-2026', 5],
    ['00999-2026-', 5],
    ['00999-2026-0', 10],
    ['00999-2026-0-0501', 12],
    ['00999-2026-0-0501-JR', 17],
    ['00999-2026-0-0501-JR-', 17],
    ['00999-2026-0-0501-JR-CI', 20],
  ])('«%s»: Retroceso tras el guion de la posición %i y Supr antes de él no lo borran', (valor, guion) => {
    expect(tecla(en(valor, guion + 1), 'Backspace')).toEqual(en(valor, guion))
    expect(tecla(en(valor, guion), 'Delete')).toEqual(en(valor, guion + 1))
  })

  it('el caso de la auditoría: «00999-2026-», Retroceso ×6 desde 6, y se reescribe el secuencial', () => {
    expect(pulsar(en('00999-2026-', 6), 'Backspace', 6)).toEqual([
      en('00999-2026-', 5),
      en('0099-2026-', 4),
      en('009-2026-', 3),
      en('00-2026-', 2),
      en('0-2026-', 1),
      en('-2026-', 0),
    ])
    expect(teclear(en('-2026-', 0), '00999-')).toEqual({ st: en('00999-2026-', 6), rechazos: [] })
  })

  it('Supr ×5 desde 1 en «00999-2026»: el guion se salta y el secuencial se reescribe en su sitio', () => {
    expect(pulsar(en('00999-2026', 1), 'Delete', 5)).toEqual([
      en('0999-2026', 1),
      en('099-2026', 1),
      en('09-2026', 1),
      en('0-2026', 1),
      en('0-2026', 2),
    ])
    expect(teclear(en('0-2026', 1), '0999')).toEqual({ st: en('00999-2026', 5), rechazos: [] })
  })

  it('«…-0501-JR»: el distrito ya no absorbe el órgano y se puede seguir escribiendo', () => {
    expect(tecla(en('00999-2026-0-0501-JR', 18), 'Backspace')).toEqual(en('00999-2026-0-0501-JR', 17))
    expect(teclear(en('00999-2026-0-0501-JR', 20), '-CI-01')).toEqual({ st: en(COMPLETO, 26), rechazos: [] })
  })

  it('un segmento a medio borrar no se une al anterior («…-0-1-JR» no pasa a «…-01-JR»)', () => {
    expect(pulsar(en('00999-2026-0-0501-JR', 16), 'Backspace', 4)).toEqual([
      en('00999-2026-0-051-JR', 15),
      en('00999-2026-0-01-JR', 14),
      en('00999-2026-0-1-JR', 13),
      en('00999-2026-0-1-JR', 12),
    ])
    expect(teclear(en('00999-2026-0-1-JR', 13), '050')).toEqual({ st: en('00999-2026-0-0501-JR', 16), rechazos: [] })
  })

  it('la unión exacta de un segmento partido sigue permitida: «0099-9-2026-…» → «00999-2026-…»', () => {
    expect(tecla(en('0099-9-2026-0-0501-JR-CI-01', 5), 'Backspace')).toEqual(en(COMPLETO, 4))
    expect(tecla(en('0099-9-2026-0-0501-JR-CI-01', 4), 'Delete')).toEqual(en(COMPLETO, 4))
  })

  it.each([
    ['el trozo partido no es el de la derecha («9»+«026» formaría el año 9026)', '0099-9-026-0-0501-JR-CI-01', 7, 6],
    ['sin segmentos detrás no hay prueba de la partición («0099-9»)', '0099-9', 5, 4],
    ['el segmento de la derecha es válido («0-2026»: 2026 es un año)', '0-2026', 2, 1],
    ['la interpretación partiría la unión en otro lugar («202»+«12»)', '123456-202-12-AB12CD-JRXYZ-CIABC-123', 11, 10],
  ])('no se une cuando %s', (_n, valor, despuesDelGuion, guion) => {
    expect(tecla(en(valor, despuesDelGuion), 'Backspace')).toEqual(en(valor, guion))
  })
})

describe('TASK-UX-04E-FIX-05 (B-α): el pegado en un hueco solo ocupa segmentos vacíos', () => {
  it.each([
    ['00999-2026-0-0501-JR--01', 21, 'CI-1'],
    ['00999-2026-0-0501--CI-01', 18, 'JR-CI'],
    ['00999--0-0501-JR-CI-01', 6, '2026-0'],
    ['00999-2026--0501-JR-CI-01', 11, '0-05'],
    ['00999-2026-0--JR-CI-01', 13, '0501-JR'],
    ['00999-2026---R-CI-01', 11, '1-JR-C'],
    ['1234-2026-1-AB-J--1', 17, '-C-1'],
  ])('«%s», cursor %i, pegar «%s»: se rechaza entero sin modificar el campo', (valor, cursor, texto) => {
    const { st, r } = insertar(en(valor, cursor), texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_PEGADO_INVADE_SEGMENTOS)
    expect(st).toEqual(en(valor, cursor))
  })

  it('texto exacto del mensaje', () => {
    expect(MENSAJE_PEGADO_INVADE_SEGMENTOS).toBe(
      'No se pegó el texto: además del segmento que falta, invadiría o modificaría segmentos que ya están escritos. ' +
        'Pegue solo el segmento que falta.'
    )
  })

  it.each([
    ['00999--0-0501-JR-CI-01', 6, '-2026', COMPLETO, 10],
    ['00999--0-0501-JR-CI-01', 6, '2026', COMPLETO, 10],
    ['00999--0-0501-JR-CI-01', 6, '-2026-', COMPLETO, 11],
    ['00999-2026--0501-JR-CI-01', 11, '-0', COMPLETO, 12],
    ['00999-2026-0--JR-CI-01', 13, '-0501-', COMPLETO, 18],
    ['00999-2026-0-0501--CI-01', 18, '-JR', COMPLETO, 20],
    ['00999-2026-0-0501-JR--01', 21, '-CI-', COMPLETO, 24],
    ['00999---0501-JR-CI-01', 6, '-2026-0', COMPLETO, 12],
    ['-2026-0-0501-JR-CI-01', 0, '-00999', COMPLETO, 5],
    ['-2026-0-0501-JR-CI-01', 0, '00999-', COMPLETO, 6],
    ['00999--0-0501-JR-CI-01', 6, '-20', '00999-20-0-0501-JR-CI-01', 8],
  ])('«%s», cursor %i, pegar «%s»: se aplica', (valor, cursor, texto, esperado, cursorFinal) => {
    const { st, r } = insertar(en(valor, cursor), texto)
    expect(r.rechazada).toBe(false)
    expect(r.aviso).toBeUndefined()
    expect(st).toEqual(en(esperado, cursorFinal))
  })
})

describe('TASK-UX-04E-FIX-05 (B-β): los mensajes solo afirman lo que el texto permite demostrar', () => {
  const NEUTRAL =
    'No se modificó el campo: lo ingresado deja dos separadores seguidos. Quite el separador repetido o escriba ' +
    'entre ellos el segmento que falta.'

  it('texto exacto del mensaje neutral', () => {
    expect(MENSAJE_SEPARADORES_SEGUIDOS).toBe(NEUTRAL)
  })

  it.each([
    ['parcial «00999--0» (¿sobra un separador o falta el año?)', '00999--0'],
    ['parcial «00999--26» (año incompleto)', '00999--26'],
    ['parcial «00999--2026»', '00999--2026'],
    ['separador sobrante y un hueco real después («…-JR--01»)', '00999--2026-0-0501-JR--01'],
  ])('%s: mensaje neutral, sin afirmar que sobre ni que falte', (_n, texto) => {
    const { st, r } = insertar(en('', 0), texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEPARADORES_SEGUIDOS)
    expect(r.aviso).not.toContain('Falta')
    expect(r.aviso).not.toContain('no falta')
    expect(st).toEqual(en('', 0))
  })

  it('número completo con un separador repetido: «Sobra un separador»', () => {
    expect(insertar(en('', 0), '00999--2026-0-0501-JR-CI-01').r.aviso).toBe(MENSAJE_SEPARADOR_SOBRANTE)
    expect(insertar(en('00999-', 6), '-2026-0-0501-JR-CI-01').r.aviso).toBe(MENSAJE_SEPARADOR_SOBRANTE)
  })

  it('hueco real: se nombra el segmento que falta', () => {
    expect(insertar(en('', 0), '00999--0-0501-JR-CI-01').r.aviso).toBe(
      `Falta el año (4 dígitos): hay dos separadores seguidos. ${MENSAJE_HUECO_SEGMENTO}`
    )
  })

  it('segmento incompleto sin separadores repetidos: se informa el segmento incompleto', () => {
    const { r } = insertar(en('', 0), '00999-202-0')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe('El año (4 dígitos) está incompleto.')
  })
})

describe('TASK-UX-04E-FIX-05: regresión de M-01, B-02, escritura y pegado', () => {
  it.each([
    [5, 10, '-2026', 10],
    [5, 12, '-2026-0', 12],
  ])('M-01: seleccionar [%i,%i), Supr y Retroceso, y reescribir «%s»', (inicio, fin, texto, cursorFinal) => {
    for (const nombre of ['Delete', 'Backspace'] as const) {
      const r = editarNumeroExpediente(COMPLETO, COMPLETO.slice(0, inicio) + COMPLETO.slice(fin), inicio, {
        suprimir: nombre === 'Delete',
        seleccion: { inicio, fin },
      })
      expect(teclear(en(r.valor, r.seleccionInicio), texto)).toEqual({ st: en(COMPLETO, cursorFinal), rechazos: [] })
    }
  })

  it('B-02: «Separar segmento» en los huecos no mueve el cursor', () => {
    expect(separarSegmentoExpediente('-2026-0-0501-JR-CI-01', 0)).toMatchObject({ valor: '-2026-0-0501-JR-CI-01', seleccionInicio: 0 })
    expect(separarSegmentoExpediente('00999--0-0501-JR-CI-01', 6)).toMatchObject({ valor: '00999--0-0501-JR-CI-01', seleccionInicio: 6 })
  })

  it.each([COMPLETO, '00999 2026 0 0501 JR CI 01', '00999/2026/0/0501/jr/ci/01', '00999_2026.0,0501-JR-CI-01'])(
    'escritura carácter a carácter de «%s»',
    (texto) => {
      expect(teclear(en('', 0), texto)).toEqual({ st: en(COMPLETO, 26), rechazos: [] })
    }
  )

  it('pegado completo con y sin separadores iniciales, en vacío y sobre la selección total o parcial', () => {
    expect(insertar(en('', 0), COMPLETO).st).toEqual(en(COMPLETO, 26))
    expect(insertar(en('', 0), ` -${COMPLETO}`).st).toEqual(en(COMPLETO, 26))
    expect(insertar(en(COMPLETO, 0, 26), '00347-2026-0-0501-JR-CI-01').st).toEqual(en('00347-2026-0-0501-JR-CI-01', 26))
    expect(insertar(en(COMPLETO, 6, 10), '2027').st).toEqual(en('00999-2027-0-0501-JR-CI-01', 10))
    expect(normalizarNumeroExpediente('00999-2027-0-0501-JR-CI-01')).toBe('00999-2027-0-0501-JR-CI-01')
  })
})

// ---------------------------------------------------------------------------------------------------------------
// En el campo (simulación jsdom del orden de eventos del navegador, como en TaskUx04eFix04.test.tsx).
// ---------------------------------------------------------------------------------------------------------------
const fijarValorNativo = (input: HTMLInputElement, valor: string, cursor: number, inputType: string) => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, valor)
  input.setSelectionRange(cursor, cursor)
  input.dispatchEvent(new InputEvent('input', { bubbles: true, inputType }))
}
const situar = (input: HTMLInputElement, posicion: number) => {
  input.focus()
  input.setSelectionRange(posicion, posicion)
}
const pegarEnCampo = (input: HTMLInputElement, texto: string) => {
  const inicio = input.selectionStart ?? 0
  input.dispatchEvent(new Event('paste', { bubbles: true }))
  const v = input.value
  fijarValorNativo(input, v.slice(0, inicio) + texto + v.slice(inicio), inicio + texto.length, 'insertFromPaste')
}
const retrocesoEnCampo = (input: HTMLInputElement) => {
  const inicio = input.selectionStart ?? 0
  input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Backspace', bubbles: true }))
  const v = input.value
  fijarValorNativo(input, v.slice(0, inicio - 1) + v.slice(inicio), inicio - 1, 'deleteContentBackward')
}
const CampoExpediente: React.FC<{ inicial: string }> = ({ inicial }) => {
  const [valor, setValor] = useState(inicial)
  return <NumeroExpedienteInput label="Expediente" value={valor} onChange={setValor} />
}
const campo = () => screen.getByRole('textbox', { name: /^Expediente/ }) as HTMLInputElement

describe('TASK-UX-04E-FIX-05 en el campo del número de expediente', () => {
  it('pegar «CI-1» en el hueco de la especialidad: aviso y campo sin cambios (no se crea el juzgado 101)', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    situar(campo(), 21)
    pegarEnCampo(campo(), 'CI-1')
    expect(campo().value).toBe('00999-2026-0-0501-JR--01')
    expect(campo().selectionStart).toBe(21)
    expect(campo().selectionEnd).toBe(21)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_PEGADO_INVADE_SEGMENTOS)
  })

  it('Retroceso sobre el guion de «00999-2026-» no une el año con el secuencial', () => {
    render(<CampoExpediente inicial="00999-2026-" />)
    situar(campo(), 6)
    retrocesoEnCampo(campo())
    expect(campo().value).toBe('00999-2026-')
    expect(campo().selectionStart).toBe(5)
    expect(screen.queryByRole('alert')).toBeNull()
  })
})
