import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_SEPARACION_AUTOMATICA_ALTERA,
  conSaltoSeparador,
  editarNumeroExpediente,
  errorNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-09: hallazgo R-1 (severidad alta) de la auditoría independiente de TASK-UX-04E-FIX-08.
 *
 * R-1: con un segmento inválido en el número (aquí falta el incidente y «0501» ocupa su lugar), una tecla dentro
 * del año hacía que el separador automático repartiera sus caracteres: «00999-2026-0501-JR-CI-01» + «0» en la
 * posición 6 daba «00999-0202-6-0501-JR-CI-01», otro expediente completo y válido, sin aviso.
 *
 * Cada prueba comprueba el valor, la selección, el mensaje y, segmento a segmento, que nada ajeno cambió. Las
 * pruebas del campo simulan en jsdom el orden de eventos; no sustituyen la verificación en un navegador real
 * (Opera), en un dispositivo táctil ni con un IME real.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'
/** Estado inválido de R-1: número sin incidente. */
const SIN_INCIDENTE = '00999-2026-0501-JR-CI-01'

interface Estado {
  v: string
  s: number
  e: number
  salto: number | null
}
const en = (v: string, s: number, e = s, salto: number | null = null): Estado => ({ v, s, e, salto })

/** Como el campo: selección real, salto vigente y `conSaltoSeparador` sobre el resultado. */
const editar = (st: Estado, crudo: string, cursor: number, suprimir = false) => {
  const opciones = { suprimir, seleccion: { inicio: st.s, fin: st.e }, saltoSeparador: st.salto }
  const r = conSaltoSeparador(st.v, crudo, cursor, opciones, editarNumeroExpediente(st.v, crudo, cursor, opciones))
  return { st: { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin, salto: r.saltoSeparador ?? null }, r }
}
const insertar = (st: Estado, texto: string) =>
  editar(st, st.v.slice(0, st.s) + texto + st.v.slice(st.e), st.s + texto.length)
const tecla = (st: Estado, nombre: 'Backspace' | 'Delete') => {
  const suprimir = nombre === 'Delete'
  const colapsada = st.s === st.e
  const inicio = colapsada ? (suprimir ? st.s : st.s - 1) : st.s
  const fin = colapsada ? inicio + 1 : st.e
  return editar(st, st.v.slice(0, inicio) + st.v.slice(fin), inicio, suprimir)
}
const segmentos = (v: string) => v.split(/[\s\-_./\\,]/)
const completo = (v: string) => errorNumeroExpediente(v, { exigirCompleto: true })

describe('TASK-UX-04E-FIX-09 (R-1): el separador automático no reparte un segmento escrito', () => {
  it.each([
    [6, '0', '00999-0202-6-0501-JR-CI-01'],
    [7, '0', '00999-2002-6-0501-JR-CI-01'],
    [8, '0', '00999-2002-6-0501-JR-CI-01'],
    [9, '0', '00999-2020-6-0501-JR-CI-01'],
    [6, '20', '00999-2020-26-0501-JR-CI-01'],
    [7, '9', '00999-2902-6-0501-JR-CI-01'],
    [8, '55', '00999-2055-26-0501-JR-CI-01'],
    [9, '1', '00999-2021-6-0501-JR-CI-01'],
  ] as const)('cursor en %i + «%s»: rechazado; no se forma «%s»', (posicion, texto, defectuoso) => {
    const { st, r } = insertar(en(SIN_INCIDENTE, posicion), texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEPARACION_AUTOMATICA_ALTERA)
    expect(st).toEqual(en(SIN_INCIDENTE, posicion))
    expect(st.v).not.toBe(defectuoso)
    expect(segmentos(st.v)).toEqual(['00999', '2026', '0501', 'JR', 'CI', '01'])
    // El valor sigue siendo inválido (no se ha convertido en silencio en otro expediente válido).
    expect(completo(st.v)).not.toBeNull()
  })

  it('variantes con otros segmentos inválidos y sin incidente', () => {
    for (const [valor, posicion, texto] of [
      ['00999-2026-0050-0501-JR-CI-01', 6, '0'],
      ['00999-2026-0050', 8, '1'],
      ['0099-2026-0501-JR-CI-01', 5, '0'],
    ] as const) {
      const { st, r } = insertar(en(valor, posicion), texto)
      expect(r.rechazada).toBe(true)
      expect(r.aviso).toBe(MENSAJE_SEPARACION_AUTOMATICA_ALTERA)
      expect(st).toEqual(en(valor, posicion))
    }
  })

  it('un resto de un segmento seleccionado en parte tampoco se reparte («--AB» de «AB12CD» + «-»)', () => {
    const valor = '123456-1999--AB12CD-JRXYZ-CIABC-123'
    const { st, r } = insertar(en(valor, 11, 15), '-')
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(valor, 11, 15))
    // Antes daba «123456-1999-12-CD-…»: el «12» del distrito pasaba a ser el incidente.
    expect(st.v).not.toBe('123456-1999-12-CD-JRXYZ-CIABC-123')
  })

  it('en un número sano el mismo gesto ya se rechazaba (sin cambio de comportamiento)', () => {
    const { st, r } = insertar(en(COMPLETO, 6), '0')
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe(COMPLETO)
  })
})

describe('TASK-UX-04E-FIX-09: reparaciones legítimas del segmento inválido', () => {
  it('escribir el incidente al final del año completa el número', () => {
    const { st, r } = insertar(en(SIN_INCIDENTE, 10), '0')
    expect(r.rechazada).toBe(false)
    expect(st).toEqual(en(COMPLETO, 12))
    expect(completo(st.v)).toBeNull()
  })

  it('seleccionar «0501» y pegar «0-0501»', () => {
    const { st } = insertar(en(SIN_INCIDENTE, 11, 15), '0-0501')
    expect(st).toEqual(en(COMPLETO, 17))
  })

  it('seleccionar todo y pegar un número completo', () => {
    expect(insertar(en(SIN_INCIDENTE, 0, SIN_INCIDENTE.length), COMPLETO).st).toEqual(en(COMPLETO, 26))
  })

  it('cambiar el año seleccionándolo y pegando, o borrando y escribiendo', () => {
    expect(insertar(en(SIN_INCIDENTE, 6, 10), '2025').st).toEqual(en('00999-2025-0501-JR-CI-01', 10))
    const borrado = tecla(en(SIN_INCIDENTE, 10), 'Backspace').st
    expect(borrado).toEqual(en('00999-202-0501-JR-CI-01', 9))
    expect(insertar(borrado, '5').st).toEqual(en('00999-2025-0501-JR-CI-01', 10))
  })

  it('editar el segmento activo sin repartir nada sigue permitido (secuencial de 5 a 6 dígitos)', () => {
    expect(insertar(en(SIN_INCIDENTE, 0), '1').st).toEqual(en('100999-2026-0501-JR-CI-01', 1))
  })

  it('partir paso a paso una concatenación (segmento inválido) sigue permitido', () => {
    // TASK-UX-04E-FIX-14 (H-1): el separador escrito dentro de una concatenación ya no materializa cortes automáticos
    // («2026|00…»): queda «202600501JRCI01» junto y el usuario separa el año (10). Ver TaskUx04eFix14.
    const r = separarSegmentoExpediente('00999202600501JRCI01', 5, 5)
    expect(r.rechazada).toBe(false)
    expect(r.valor).toBe('00999-202600501JRCI01')
    expect(separarSegmentoExpediente(r.valor, 10, 10)).toMatchObject({ valor: '00999-2026-00501JRCI01', rechazada: false })
  })

  it('el pegado completo sin separadores sigue interpretándose', () => {
    expect(insertar(en('', 0), '000120260AY01JC1').st).toEqual(en('0001-2026-0-AY01-J-C-1', 22))
  })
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
const clic = (input: HTMLInputElement, inicio: number, fin = inicio) => {
  input.focus()
  fireEvent.mouseDown(input)
  input.setSelectionRange(inicio, fin)
  fireEvent.select(input)
}

describe('TASK-UX-04E-FIX-09 en el campo del número de expediente', () => {
  it('R-1 en el campo: pegar el número sin incidente, clic en 6 y teclear «0»', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="" />)
    clic(campo(), 0)
    pegarEnCampo(campo(), SIN_INCIDENTE)
    expect(campo().value).toBe(SIN_INCIDENTE)
    clic(campo(), 6)
    escribirEnCampo(campo(), '0')
    expect(campo().value).toBe(SIN_INCIDENTE)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([6, 6])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEPARACION_AUTOMATICA_ALTERA)
    expect(emitidos).not.toContain('00999-0202-6-0501-JR-CI-01')
  })

  it('R-1 en el campo: pegar «20» en la posición 6 también se rechaza', () => {
    render(<CampoExpediente inicial={SIN_INCIDENTE} />)
    clic(campo(), 6)
    pegarEnCampo(campo(), '20')
    expect(campo().value).toBe(SIN_INCIDENTE)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEPARACION_AUTOMATICA_ALTERA)
  })

  it('reparación deliberada en el campo: clic al final del año y teclear el incidente', () => {
    render(<CampoExpediente inicial={SIN_INCIDENTE} />)
    clic(campo(), 10)
    escribirEnCampo(campo(), '0')
    expect(campo().value).toBe(COMPLETO)
    expect(screen.queryByRole('alert')).toBeNull()
  })
})
