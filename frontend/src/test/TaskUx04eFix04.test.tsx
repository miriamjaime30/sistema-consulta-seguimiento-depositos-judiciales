import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_HUECO_SEGMENTO,
  MENSAJE_SEPARADOR_SOBRANTE,
  editarNumeroExpediente,
  errorNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-04: regresiones de la auditoría de TASK-UX-04E-FIX-03.
 * - H-01: Retroceso o Supr carácter a carácter sobre un separador obligatorio no une dos segmentos.
 * - B-α: pegar un segmento con su separador inicial (p. ej. «-2026») en un hueco.
 * - B-β: un separador sobrante en lo pegado no se informa como un segmento que falta.
 *
 * Todos los valores esperados son literales o se obtienen recortando la constante COMPLETO; ninguno se calcula con
 * la función que se prueba. Las pruebas del campo son simulaciones jsdom: no sustituyen la comprobación en un
 * navegador real.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'

interface Estado {
  v: string
  s: number
  e: number
}

const en = (v: string, s: number, e = s): Estado => ({ v, s, e })

/** Una pulsación de Retroceso o Supr con el cursor (sin selección), como la emite el navegador. */
const tecla = (st: Estado, nombre: 'Backspace' | 'Delete'): Estado => {
  const suprimir = nombre === 'Delete'
  const inicio = suprimir ? st.s : st.s - 1
  const r = editarNumeroExpediente(st.v, st.v.slice(0, inicio) + st.v.slice(inicio + 1), inicio, { suprimir, seleccion: null })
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

/** Inserción (tecla o pegado) sobre la selección actual. */
const insertar = (st: Estado, texto: string) => {
  const r = editarNumeroExpediente(st.v, st.v.slice(0, st.s) + texto + st.v.slice(st.e), st.s + texto.length, {
    seleccion: st.e > st.s ? { inicio: st.s, fin: st.e } : null,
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

// Separadores de COMPLETO y los segmentos a cada lado: [posición del guion, inicio del anterior, fin del siguiente].
const SEPARADORES: [string, number, number, number][] = [
  ['secuencial | año', 5, 0, 10],
  ['año | incidente', 10, 6, 12],
  ['incidente | distrito', 12, 11, 17],
  ['distrito | órgano', 17, 13, 20],
  ['órgano | especialidad', 20, 18, 23],
  ['especialidad | juzgado', 23, 21, 26],
]

describe('TASK-UX-04E-FIX-04 (H-01): el borrado carácter a carácter no une segmentos', () => {
  it('Retroceso repetido desde la posición 6: el guion se conserva y el secuencial se reescribe', () => {
    const pasos = pulsar(en(COMPLETO, 6), 'Backspace', 6)
    expect(pasos).toEqual([
      en('00999-2026-0-0501-JR-CI-01', 5),
      en('0099-2026-0-0501-JR-CI-01', 4),
      en('009-2026-0-0501-JR-CI-01', 3),
      en('00-2026-0-0501-JR-CI-01', 2),
      en('0-2026-0-0501-JR-CI-01', 1),
      en('-2026-0-0501-JR-CI-01', 0),
    ])
    const { st, rechazos } = teclear(pasos[5], '00999-')
    expect(rechazos).toEqual([])
    expect(st).toEqual(en(COMPLETO, 6))
  })

  it.each(SEPARADORES)('separador %s: Retroceso tras él y Supr antes de él no lo borran', (_n, guion) => {
    expect(tecla(en(COMPLETO, guion + 1), 'Backspace')).toEqual(en(COMPLETO, guion))
    expect(tecla(en(COMPLETO, guion), 'Delete')).toEqual(en(COMPLETO, guion + 1))
  })

  it.each(SEPARADORES)(
    'separador %s: Retroceso desde detrás del guion borra el segmento anterior y se reescribe',
    (_n, guion, inicioAnterior) => {
      const segmento = COMPLETO.slice(inicioAnterior, guion)
      const pasos = pulsar(en(COMPLETO, guion + 1), 'Backspace', segmento.length + 1)
      expect(pasos[pasos.length - 1]).toEqual(en(COMPLETO.slice(0, inicioAnterior) + COMPLETO.slice(guion), inicioAnterior))
      const { st, rechazos } = teclear(pasos[pasos.length - 1], segmento)
      expect(rechazos).toEqual([])
      expect(st).toEqual(en(COMPLETO, guion))
    }
  )

  it.each(SEPARADORES)(
    'separador %s: Supr desde delante del guion borra el segmento siguiente y se reescribe',
    (_n, guion, _a, finSiguiente) => {
      const segmento = COMPLETO.slice(guion + 1, finSiguiente)
      const pasos = pulsar(en(COMPLETO, guion), 'Delete', segmento.length + 1)
      expect(pasos[pasos.length - 1]).toEqual(en(COMPLETO.slice(0, guion + 1) + COMPLETO.slice(finSiguiente), guion + 1))
      const { st, rechazos } = teclear(pasos[pasos.length - 1], segmento)
      expect(rechazos).toEqual([])
      expect(st).toEqual(en(COMPLETO, finSiguiente))
    }
  )

  it('la selección de un único separador obligatorio tampoco une los segmentos', () => {
    const r = editarNumeroExpediente(COMPLETO, '00999-20260-0501-JR-CI-01', 10, { seleccion: { inicio: 10, fin: 11 } })
    expect(r).toEqual({ valor: COMPLETO, seleccionInicio: 10, seleccionFin: 10, rechazada: false })
  })

  it('un número incompleto tampoco se une en un valor inválido («0-2026-…», Supr sobre el guion)', () => {
    expect(tecla(en('0-2026-0-0501-JR-CI-01', 1), 'Delete')).toEqual(en('0-2026-0-0501-JR-CI-01', 2))
  })

  it('no se acepta una unión que la interpretación vuelve a partir en otro lugar (otro número válido)', () => {
    // «202» + «12» se leía como año «2021» e incidente «2»: 123456-2021-2-… en lugar de corregir el año.
    const v = '123456-202-12-AB12CD-JRXYZ-CIABC-123'
    expect(tecla(en(v, 10), 'Delete')).toEqual(en(v, 11))
    expect(tecla(en(v, 11), 'Backspace')).toEqual(en(v, 10))
  })

  // TASK-UX-04E-FIX-05: esta prueba exigía la unión «00999-2026» → «009992026» (excepción UX-03C), que la auditoría
  // de FIX-04 demostró incompatible con la integridad de los segmentos (H-01 en números parciales). Ahora el guion
  // obligatorio se conserva también al final de un número parcial.
  it('al final de un número parcial el guion obligatorio también se conserva (FIX-05)', () => {
    expect(tecla(en('00999-2026', 6), 'Backspace')).toEqual(en('00999-2026', 5))
  })

  it('un separador que parte un segmento sí se puede borrar cuando la unión corrige el número', () => {
    expect(tecla(en('0099-9-2026-0-0501-JR-CI-01', 5), 'Backspace')).toEqual(en(COMPLETO, 4))
    expect(tecla(en('0099-9-2026-0-0501-JR-CI-01', 4), 'Delete')).toEqual(en(COMPLETO, 4))
  })

  it('la corrección normal de dígitos no cambia: Retroceso y reescritura de un dígito del año', () => {
    expect(tecla(en(COMPLETO, 8), 'Backspace')).toEqual(en('00999-226-0-0501-JR-CI-01', 7))
    expect(teclear(en('00999-226-0-0501-JR-CI-01', 7), '0').st).toEqual(en(COMPLETO, 8))
  })
})

describe('TASK-UX-04E-FIX-04 (B-α): pegar un segmento con su separador inicial en un hueco', () => {
  it.each([
    ['«-2026» en el hueco del año', '00999--0-0501-JR-CI-01', 6, '-2026', 10],
    ['«2026» (sin separador) en el hueco del año', '00999--0-0501-JR-CI-01', 6, '2026', 10],
    ['«-2026-» en el hueco del año', '00999--0-0501-JR-CI-01', 6, '-2026-', 11],
    ['«-0» en el hueco del incidente', '00999-2026--0501-JR-CI-01', 11, '-0', 12],
    ['«-0501-» en el hueco del distrito', '00999-2026-0--JR-CI-01', 13, '-0501-', 18],
    ['«-2026-0» en el hueco doble', '00999---0501-JR-CI-01', 6, '-2026-0', 12],
    ['«-00999» en el hueco inicial', '-2026-0-0501-JR-CI-01', 0, '-00999', 5],
  ])('%s', (_n, valor, cursor, texto, cursorFinal) => {
    const { st, r } = insertar(en(valor, cursor), texto)
    expect(r.rechazada).toBe(false)
    expect(r.aviso).toBeUndefined()
    expect(st).toEqual(en(COMPLETO, cursorFinal))
    expect(errorNumeroExpediente(st.v, { exigirCompleto: true })).toBeNull()
  })

  it('un pegado con un carácter no válido en el hueco se rechaza entero, sin modificar el campo', () => {
    const { st, r } = insertar(en('00999--0-0501-JR-CI-01', 6), '-20X6')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe('El carácter «X» no es válido en el año (4 dígitos).')
    expect(st).toEqual(en('00999--0-0501-JR-CI-01', 6))
  })

  it('el pegado completo sigue funcionando, con y sin guion inicial, en vacío y sobre la selección total', () => {
    expect(insertar(en('', 0), COMPLETO).st).toEqual(en(COMPLETO, 26))
    expect(insertar(en('', 0), `-${COMPLETO}`).st).toEqual(en(COMPLETO, 26))
    expect(insertar(en(COMPLETO, 0, 26), '00347-2026-0-0501-JR-CI-01').st).toEqual(en('00347-2026-0-0501-JR-CI-01', 26))
  })

  it('M-01 y B-02 se conservan: teclear «-2026» en el hueco y «Separar segmento» en el hueco', () => {
    expect(teclear(en('00999--0-0501-JR-CI-01', 6), '-2026')).toEqual({ st: en(COMPLETO, 10), rechazos: [] })
    expect(separarSegmentoExpediente('00999--0-0501-JR-CI-01', 6)).toEqual({
      valor: '00999--0-0501-JR-CI-01',
      seleccionInicio: 6,
      seleccionFin: 6,
      rechazada: false,
    })
  })
})

describe('TASK-UX-04E-FIX-04 (B-β): hueco real frente a separador sobrante', () => {
  it('texto exacto del mensaje del separador sobrante', () => {
    expect(MENSAJE_SEPARADOR_SOBRANTE).toBe(
      'Sobra un separador: lo ingresado deja dos separadores seguidos y no falta ningún segmento. ' +
        'No se modificó el campo: quite el separador repetido del texto y vuelva a ingresarlo.'
    )
  })

  it.each([
    ['número con «--» pegado en el campo vacío', en('', 0), '00999--2026-0-0501-JR-CI-01'],
    ['número con «--» al final pegado en el campo vacío', en('', 0), '00999-2026-0-0501-JR--CI-01'],
    ['«-2026-…» pegado tras «00999-»', en('00999-', 6), '-2026-0-0501-JR-CI-01'],
  ])('%s: se rechaza con el mensaje del separador sobrante', (_n, inicial, texto) => {
    const { st, r } = insertar(inicial, texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEPARADOR_SOBRANTE)
    expect(r.aviso).not.toContain('Falta')
    expect(st).toEqual(inicial)
  })

  it('si lo pegado sí omite un segmento, se mantiene el mensaje del hueco', () => {
    const { r } = insertar(en('', 0), '00999--0-0501-JR-CI-01')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(`Falta el año (4 dígitos): hay dos separadores seguidos. ${MENSAJE_HUECO_SEGMENTO}`)
  })

  it('el hueco que existe en el campo conserva el mensaje de B-01', () => {
    expect(errorNumeroExpediente('00999--0-0501-JR-CI-01')).toBe(
      `Falta el año (4 dígitos): hay dos separadores seguidos. ${MENSAJE_HUECO_SEGMENTO}`
    )
  })
})

// ---------------------------------------------------------------------------------------------------------------
// En el campo (simulación del orden de eventos del navegador, como en TaskUx04eFix02.test.tsx).
// ---------------------------------------------------------------------------------------------------------------
const fijarValorNativo = (input: HTMLInputElement, valor: string, cursor: number, inputType: string) => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, valor)
  input.setSelectionRange(cursor, cursor)
  input.dispatchEvent(new InputEvent('input', { bubbles: true, inputType }))
}
const situar = (input: HTMLInputElement, inicio: number, fin = inicio) => {
  input.focus()
  input.setSelectionRange(inicio, fin)
}
const insertarEnCampo = (input: HTMLInputElement, texto: string, via: 'tecla' | 'pegado') => {
  const inicio = input.selectionStart ?? input.value.length
  const fin = input.selectionEnd ?? inicio
  if (via === 'tecla') input.dispatchEvent(new KeyboardEvent('keydown', { key: texto, bubbles: true }))
  else input.dispatchEvent(new Event('paste', { bubbles: true }))
  const v = input.value
  fijarValorNativo(input, v.slice(0, inicio) + texto + v.slice(fin), inicio + texto.length, via === 'tecla' ? 'insertText' : 'insertFromPaste')
}
const borrarEnCampo = (input: HTMLInputElement, nombre: 'Backspace' | 'Delete') => {
  const inicio = input.selectionStart ?? 0
  input.dispatchEvent(new KeyboardEvent('keydown', { key: nombre, bubbles: true }))
  const v = input.value
  if (nombre === 'Backspace') fijarValorNativo(input, v.slice(0, inicio - 1) + v.slice(inicio), inicio - 1, 'deleteContentBackward')
  else fijarValorNativo(input, v.slice(0, inicio) + v.slice(inicio + 1), inicio, 'deleteContentForward')
}

const CampoExpediente: React.FC<{ inicial?: string }> = ({ inicial = COMPLETO }) => {
  const [valor, setValor] = useState(inicial)
  return <NumeroExpedienteInput label="Expediente" value={valor} onChange={setValor} />
}
const campo = () => screen.getByRole('textbox', { name: /^Expediente/ }) as HTMLInputElement

describe('TASK-UX-04E-FIX-04 en el campo del número de expediente', () => {
  it('Retroceso ×6 desde la posición 6 y reescritura del secuencial', () => {
    render(<CampoExpediente />)
    situar(campo(), 6)
    const cursores: number[] = []
    for (let i = 0; i < 6; i += 1) {
      borrarEnCampo(campo(), 'Backspace')
      cursores.push(campo().selectionStart ?? -1)
    }
    expect(cursores).toEqual([5, 4, 3, 2, 1, 0])
    expect(campo().value).toBe('-2026-0-0501-JR-CI-01')
    for (const c of '00999-') insertarEnCampo(campo(), c, 'tecla')
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(6)
    expect(campo().selectionEnd).toBe(6)
    expect(screen.queryByRole('alert')).toBeNull()
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
  })

  it('pegar «-2026» en el hueco del año completa el número sin avisos', () => {
    render(<CampoExpediente inicial="00999--0-0501-JR-CI-01" />)
    situar(campo(), 6)
    insertarEnCampo(campo(), '-2026', 'pegado')
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(10)
    expect(campo().selectionEnd).toBe(10)
    expect(screen.queryByRole('alert')).toBeNull()
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
  })

  it('pegar un número con un separador repetido muestra el aviso del separador sobrante y no cambia el campo', () => {
    render(<CampoExpediente inicial="" />)
    situar(campo(), 0)
    insertarEnCampo(campo(), '00999--2026-0-0501-JR-CI-01', 'pegado')
    expect(campo().value).toBe('')
    expect(campo().selectionStart).toBe(0)
    expect(campo().selectionEnd).toBe(0)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEPARADOR_SOBRANTE)
  })
})
