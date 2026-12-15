import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_PEGADO_INVADE_SEGMENTOS,
  MENSAJE_REEMPLAZO_UNE_SEGMENTOS,
  MENSAJE_SEGMENTO_YA_ESCRITO,
  MENSAJE_SEPARADORES_SEGUIDOS,
  MENSAJE_SEPARADOR_SOBRANTE,
  editarNumeroExpediente,
  saltoSobreSeparador,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-06: hallazgos H-1, H-3, H-4 y H-6 de la auditoría independiente de TASK-UX-04E-FIX-05.
 * - H-1 (medio): teclear en un hueco podía ampliar el segmento siguiente y crear otro expediente válido sin aviso
 *   («…-JR--01» + «CI-1» → «…-JR-CI-101»), mientras el pegado equivalente se rechazaba.
 * - H-3 (bajo): borrar o reemplazar una selección con los dos separadores de un hueco unía segmentos.
 * - H-4 (bajo): «Falta el año» con el año presente; H-6 (bajo): mensajes de un paso interno del pegado.
 *
 * Valores esperados literales. Las pruebas del campo simulan en jsdom el orden de eventos del navegador; no
 * sustituyen la verificación en un navegador real (Opera).
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'

interface Estado {
  v: string
  s: number
  e: number
  salto: number | null
}
const en = (v: string, s: number, e = s, salto: number | null = null): Estado => ({ v, s, e, salto })

/** Como el campo: pasa la selección real y el salto de separador del resultado anterior. */
const insertar = (st: Estado, texto: string) => {
  const r = editarNumeroExpediente(st.v, st.v.slice(0, st.s) + texto + st.v.slice(st.e), st.s + texto.length, {
    seleccion: { inicio: st.s, fin: st.e },
    saltoSeparador: st.salto,
  })
  return { st: { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin, salto: r.saltoSeparador ?? null }, r }
}
const tecla = (st: Estado, nombre: 'Backspace' | 'Delete'): Estado => {
  const suprimir = nombre === 'Delete'
  const colapsada = st.s === st.e
  const inicio = colapsada ? (suprimir ? st.s : st.s - 1) : st.s
  const fin = colapsada ? inicio + 1 : st.e
  const r = editarNumeroExpediente(st.v, st.v.slice(0, inicio) + st.v.slice(fin), inicio, {
    suprimir,
    seleccion: { inicio: st.s, fin: st.e },
    saltoSeparador: st.salto,
  })
  return { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin, salto: r.saltoSeparador ?? null }
}
const teclear = (st: Estado, texto: string) => {
  const rechazos: string[] = []
  const avisos: string[] = []
  for (const c of texto) {
    const paso = insertar(st, c)
    if (paso.r.rechazada) {
      rechazos.push(c)
      avisos.push(paso.r.aviso ?? '')
    }
    st = paso.st
  }
  return { st, rechazos, avisos }
}
const sinSalto = (st: Estado): Estado => ({ ...st, salto: null })

describe('TASK-UX-04E-FIX-06 (H-1): la escritura en un hueco no amplía ni desplaza segmentos escritos', () => {
  it('caso obligatorio: «…-JR--01» + C, I, -, 1 → el juzgado sigue siendo «01» y se avisa', () => {
    const { st, rechazos, avisos } = teclear(en('00999-2026-0-0501-JR--01', 21), 'CI-1')
    expect(st.v).toBe(COMPLETO)
    expect([st.s, st.e]).toEqual([24, 24])
    expect(rechazos).toEqual(['1'])
    expect(avisos).toEqual([MENSAJE_SEGMENTO_YA_ESCRITO])
  })

  it('paso a paso: «-» pasa sobre el guion e indica el salto; la tecla siguiente se rechaza sin tocar el valor', () => {
    const tras = teclear(en('00999-2026-0-0501-JR--01', 21), 'CI-').st
    expect(tras).toEqual(en(COMPLETO, 24, 24, 24))
    const { st, r } = insertar(tras, '1')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEGMENTO_YA_ESCRITO)
    expect(st).toEqual(en(COMPLETO, 24, 24, 24))
    // Otro separador tecleado en el mismo punto tampoco quita la protección.
    expect(insertar(tras, '-').st).toEqual(en(COMPLETO, 24, 24, 24))
  })

  it.each([
    ['año', '00999--0-0501-JR-CI-01', 6, '2026-0', ['0'], 11],
    ['incidente', '00999-2026--0501-JR-CI-01', 11, '0-0501', ['0', '5', '0', '1'], 13],
    ['distrito', '00999-2026-0--JR-CI-01', 13, '0501-JR', ['J', 'R'], 18],
    ['órgano', '00999-2026-0-0501--CI-01', 18, 'JR-CI', ['C', 'I'], 21],
    ['especialidad', '00999-2026-0-0501-JR--01', 21, 'CI-01', ['0', '1'], 24],
    ['secuencial', '-2026-0-0501-JR-CI-01', 0, '00999-2026', ['2', '0', '2', '6'], 6],
  ])('hueco del %s: «%s» + teclear «%s» completa el hueco y rechaza lo que invadiría el segmento siguiente', (_n, valor, cursor, texto, rechazos, cursorFinal) => {
    const r = teclear(en(valor, cursor), texto)
    expect(r.st.v).toBe(COMPLETO)
    expect(r.st.s).toBe(cursorFinal)
    expect(r.rechazos).toEqual(rechazos)
  })

  it('hueco del juzgado al final: «…-CI-» + «01» se escribe con normalidad', () => {
    expect(teclear(en('00999-2026-0-0501-JR-CI-', 24), '01')).toMatchObject({ st: en(COMPLETO, 26), rechazos: [] })
  })

  it('tecleo y pegado del mismo texto en un hueco acaban igual (protección coherente)', () => {
    for (const [valor, cursor, texto] of [
      ['00999-2026-0-0501-JR--01', 21, 'CI-1'],
      ['00999--0-0501-JR-CI-01', 6, '2026-0'],
      ['00999-2026-0--JR-CI-01', 13, '0501-JR'],
    ] as const) {
      const pegado = insertar(en(valor, cursor), texto)
      expect(pegado.r.rechazada).toBe(true)
      expect(pegado.r.aviso).toBe(MENSAJE_PEGADO_INVADE_SEGMENTOS)
      expect(teclear(en(valor, cursor), texto).rechazos.length).toBeGreaterThan(0)
    }
  })

  it('fuera de un hueco, en el número completo: tras «CI», teclear «-1» no crea el juzgado 101', () => {
    expect(teclear(en(COMPLETO, 23), '-1')).toMatchObject({ st: en(COMPLETO, 24, 24, 24), rechazos: ['1'] })
  })

  it('edición deliberada: con el cursor situado por el usuario (sin salto) el segmento se puede ampliar', () => {
    const tras = teclear(en('00999-2026-0-0501-JR--01', 21), 'CI-').st
    expect(insertar(sinSalto(tras), '1').st).toEqual(en('00999-2026-0-0501-JR-CI-101', 25))
    expect(insertar(en(COMPLETO, 24), '1').st).toEqual(en('00999-2026-0-0501-JR-CI-101', 25))
  })

  it('el salto solo se marca si el cursor llega al inicio de un segmento escrito', () => {
    expect(saltoSobreSeparador(COMPLETO, 23)).toBe(24)
    expect(saltoSobreSeparador('00999-2026-0-0501-JR-CI-', 23)).toBeUndefined()
    expect(saltoSobreSeparador('00999--0', 5)).toBeUndefined()
    expect(saltoSobreSeparador(COMPLETO, 22)).toBeUndefined()
    // El resultado de «Separar segmento» no cambia (el campo deduce el salto con saltoSobreSeparador).
    expect(separarSegmentoExpediente(COMPLETO, 23)).toEqual({ valor: COMPLETO, seleccionInicio: 24, seleccionFin: 24, rechazada: false })
  })

  it('un carácter que no cabe en su segmento no abre otro desplazando los escritos («…-0|-0501» + «X»)', () => {
    const { st, r } = insertar(en(COMPLETO, 12), 'X')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(
      'El carácter «X» no es válido en el incidente (1 o 2 dígitos) y no puede pasar al segmento siguiente, que ya ' +
        'está escrito.'
    )
    expect(st).toEqual(en(COMPLETO, 12))
    const hueco = teclear(en('00999-2026--0501-JR-CI-01', 11), '0X')
    expect(hueco).toMatchObject({ st: en(COMPLETO, 12), rechazos: ['X'] })
  })

  it('en medio de un segmento se nombra el carácter sin hablar del segmento siguiente', () => {
    const { r } = insertar(en('00999-2026-0-0501-JR-RCI-01', 22), '8')
    expect(r.aviso).toBe('El carácter «8» no es válido en la especialidad (1 a 5 letras).')
  })

  it('recuperación local tras borrar el secuencial: «00999-» y el cursor queda al inicio del año', () => {
    expect(teclear(en('-2026-0-0501-JR-CI-01', 0), '00999-')).toMatchObject({ st: en(COMPLETO, 6, 6, 6), rechazos: [] })
  })
})

describe('TASK-UX-04E-FIX-06 (H-3): selección con los dos separadores de un hueco', () => {
  it.each([
    ['00999--0-0501-JR-CI-01', 5, 7, 6],
    ['00999---0501-JR-CI-01', 5, 8, 6],
    ['00999-2026-0-0501-JR--01', 20, 22, 21],
    ['00999--0-0501', 5, 7, 6],
    ['00999--0', 5, 7, 6],
  ])('«%s» [%i,%i): Retroceso y Supr no unen segmentos; el cursor queda en el hueco (%i)', (valor, a, b, hueco) => {
    expect(tecla(en(valor, a, b), 'Backspace')).toEqual(en(valor, hueco))
    expect(tecla(en(valor, a, b), 'Delete')).toEqual(en(valor, hueco))
  })

  it.each([
    ['00999--0-0501-JR-CI-01', 5, 7, '2026', COMPLETO, 10],
    ['00999--0-0501-JR-CI-01', 5, 7, '-2026-', COMPLETO, 11],
    ['00999--0-0501-JR-CI-01', 5, 7, '2', '00999-2-0-0501-JR-CI-01', 7],
    ['00999--0-0501-JR-CI-01', 5, 7, '-', '00999--0-0501-JR-CI-01', 6],
    ['00999---0501-JR-CI-01', 5, 8, '2026', '00999-2026--0501-JR-CI-01', 10],
    ['00999-2026-0-0501-JR--01', 20, 22, 'CI', COMPLETO, 23],
    ['00999--0-0501-JR-CI-01', 4, 7, '9-2026-', COMPLETO, 11],
    ['00999--0-0501-JR-CI-01', 5, 8, '-2026-1', '00999-2026-1-0501-JR-CI-01', 12],
  ])('«%s» [%i,%i) reemplazar por «%s»: se escribe en el hueco sin unir segmentos', (valor, a, b, texto, esperado, cursor) => {
    const { st, r } = insertar(en(valor, a, b), texto)
    expect(r.rechazada).toBe(false)
    expect(st).toEqual(en(esperado, cursor))
  })

  it('reemplazar escribiendo carácter a carácter: [5,7) + «2026» completa el año', () => {
    const primero = insertar(en('00999--0-0501-JR-CI-01', 5, 7), '2').st
    expect(teclear(primero, '026')).toMatchObject({ st: en(COMPLETO, 10), rechazos: [] })
  })

  it.each([
    ['00999--0-0501-JR-CI-01', 5, 7, 'CI', 'El carácter «C» no es válido en el año (4 dígitos).'],
    ['00999-2026-0-0501-JR--01', 20, 22, '2026', 'El carácter «2» no es válido en la especialidad (1 a 5 letras).'],
    ['00999--0-0501-JR-CI-01', 4, 7, '9', MENSAJE_REEMPLAZO_UNE_SEGMENTOS],
    ['00999--0-0501-JR-CI-01', 5, 8, '2', MENSAJE_REEMPLAZO_UNE_SEGMENTOS],
  ])('«%s» [%i,%i) reemplazar por «%s»: se rechaza, el valor no cambia y se restaura la selección', (valor, a, b, texto, aviso) => {
    const { st, r } = insertar(en(valor, a, b), texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(aviso)
    expect(st).toEqual(en(valor, a, b))
  })

  it('selección que incluye un carácter junto al hueco: Retroceso/Supr borran el carácter y conservan los separadores', () => {
    expect(tecla(en('00999--0-0501-JR-CI-01', 4, 7), 'Backspace')).toEqual(en('0099--0-0501-JR-CI-01', 4))
    expect(tecla(en('00999--0-0501-JR-CI-01', 4, 7), 'Delete')).toEqual(en('0099--0-0501-JR-CI-01', 4))
  })
})

describe('TASK-UX-04E-FIX-06 (H-4, H-6): mensajes veraces', () => {
  const pegarEnVacio = (texto: string) => insertar(en('', 0), texto).r

  it('«00999--2026-0-0501-JR-C1-01»: no dice que falte el año; nombra el error real', () => {
    expect(pegarEnVacio('00999--2026-0-0501-JR-C1-01').aviso).toBe(
      `${MENSAJE_SEPARADORES_SEGUIDOS} Además: El carácter «1» no es válido en la especialidad (1 a 5 letras).`
    )
  })

  it('«00999-2026-0-0501-JR-C1-01»: el carácter que no corresponde, no «más segmentos de los permitidos»', () => {
    const r = pegarEnVacio('00999-2026-0-0501-JR-C1-01')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe('El carácter «1» no es válido en la especialidad (1 a 5 letras).')
  })

  it.each([
    ['00999--2026-0-0501-JR--01', MENSAJE_SEPARADORES_SEGUIDOS],
    ['00999--202-0-0501-JR-CI-01', MENSAJE_SEPARADORES_SEGUIDOS],
    ['0099--9-2026-0-0501-JR-CI-01', MENSAJE_SEPARADORES_SEGUIDOS],
    ['00999--0', MENSAJE_SEPARADORES_SEGUIDOS],
    ['00999--2026-0-0501-JR-CI-01', MENSAJE_SEPARADOR_SOBRANTE],
    ['00999--0-0501-JR-CI-01', 'Falta el año (4 dígitos): hay dos separadores seguidos. Escriba el segmento que falta.'],
    ['00999-2026-0-0501--CI-01', 'Falta el tipo de órgano (1 a 5 letras): hay dos separadores seguidos. Escriba el segmento que falta.'],
  ])('«%s» → mensaje veraz', (texto, aviso) => {
    expect(pegarEnVacio(texto).aviso).toBe(aviso)
  })

  it('error ANTES de los separadores seguidos: se informa ese error («26--10»)', () => {
    const { st, r } = insertar(en('2664-10', 2, 4), '-')
    expect(r.aviso).toBe('El número secuencial (4 a 6 dígitos) está incompleto.')
    expect(st).toEqual(en('2664-10', 2, 4))
  })

  it.each([
    ['00999-2026-0-0501-JR--01', 21, 'CI-1'],
    ['00999-2026-0-0501-JR--01', 21, 'CI-01'],
    ['00999-2026-0-0501--CI-01', 18, 'JR-CI'],
    ['00999--0-0501-JR-CI-01', 6, '2026-0'],
    ['00999-2026--0501-JR-CI-01', 11, '0-05'],
    ['00999-2026--0501-JR-CI-01', 11, '0-0501'],
    ['00999-2026-0--JR-CI-01', 13, '0501-JR'],
  ])('H-6: pegado invasivo «%s»@%i + «%s»: mensaje de la operación completa, valor y cursor intactos', (valor, cursor, texto) => {
    const { st, r } = insertar(en(valor, cursor), texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_PEGADO_INVADE_SEGMENTOS)
    expect(st).toEqual(en(valor, cursor))
  })

  it('H-6: si lo pegado falla dentro del propio hueco, se informa ese error real', () => {
    expect(insertar(en('00999--0-0501-JR-CI-01', 6), '20A6').r.aviso).toBe('El carácter «A» no es válido en el año (4 dígitos).')
  })
})

// ---------------------------------------------------------------------------------------------------------------
// En el campo (simulación jsdom del orden de eventos del navegador).
// ---------------------------------------------------------------------------------------------------------------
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
const CampoExpediente: React.FC<{ inicial: string }> = ({ inicial }) => {
  const [valor, setValor] = useState(inicial)
  return <NumeroExpedienteInput label="Expediente" value={valor} onChange={setValor} />
}
const campo = () => screen.getByRole('textbox', { name: /^Expediente/ }) as HTMLInputElement
const situar = (input: HTMLInputElement, posicion: number) => {
  input.focus()
  input.setSelectionRange(posicion, posicion)
  fireEvent.select(input)
}

describe('TASK-UX-04E-FIX-06 en el campo del número de expediente', () => {
  it('teclear «CI-1» en el hueco de la especialidad: el juzgado no cambia y se anuncia el motivo', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    situar(campo(), 21)
    escribirEnCampo(campo(), 'CI-1')
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(24)
    expect(campo().selectionEnd).toBe(24)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTO_YA_ESCRITO)
  })

  it('con el ratón el usuario sitúa el cursor deliberadamente: el segmento se puede ampliar', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    situar(campo(), 21)
    escribirEnCampo(campo(), 'CI-')
    fireEvent.mouseDown(campo())
    situar(campo(), 24)
    escribirEnCampo(campo(), '1')
    expect(campo().value).toBe('00999-2026-0-0501-JR-CI-101')
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('con las flechas también se descarta la protección', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    situar(campo(), 21)
    escribirEnCampo(campo(), 'CI-')
    fireEvent.keyDown(campo(), { key: 'ArrowLeft' })
    situar(campo(), 23)
    fireEvent.keyDown(campo(), { key: 'ArrowRight' })
    situar(campo(), 24)
    escribirEnCampo(campo(), '1')
    expect(campo().value).toBe('00999-2026-0-0501-JR-CI-101')
  })

  it('«Separar segmento» tras «CI» se comporta como el guion tecleado', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    situar(campo(), 21)
    escribirEnCampo(campo(), 'CI')
    fireEvent.click(screen.getByRole('button', { name: 'Separar segmento' }))
    expect(campo().selectionStart).toBe(24)
    escribirEnCampo(campo(), '1')
    expect(campo().value).toBe(COMPLETO)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTO_YA_ESCRITO)
  })

  it('Retroceso con la selección de los dos separadores de un hueco: no une segmentos', () => {
    render(<CampoExpediente inicial="00999--0-0501-JR-CI-01" />)
    campo().focus()
    campo().setSelectionRange(5, 7)
    fireEvent.select(campo())
    fireEvent.keyDown(campo(), { key: 'Backspace' })
    fijarValorNativo(campo(), '009990-0501-JR-CI-01', 5, 'deleteContentBackward')
    expect(campo().value).toBe('00999--0-0501-JR-CI-01')
    expect(campo().selectionStart).toBe(6)
    // No es un rechazo (no hay aviso de edición): solo el error propio del valor, que ya tenía el hueco.
    expect(document.getElementById(`${campo().id}-aviso`)).toBeEmptyDOMElement()
  })
})
