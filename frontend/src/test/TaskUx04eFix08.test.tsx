import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_REEMPLAZO_UNE_SEGMENTOS,
  conSaltoSeparador,
  editarNumeroExpediente,
  errorNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-08: hallazgo F-1 de la auditoría independiente de TASK-UX-04E-FIX-07.
 *
 * F-1: un único segmento inválido (p. ej. el órgano desbordado «JRJRCI») desactivaba la regla general de integridad
 * para TODO el número; desde ahí una edición local cambiaba en silencio otro segmento («0501» → «A0501») y se podía
 * acabar en otro expediente completo y válido («00999-2026-0-A0501-JR-CI-01»).
 *
 * Además del valor, el cursor y el mensaje, cada prueba comprueba segmento a segmento que los segmentos ajenos
 * siguen intactos. Las pruebas del campo simulan en jsdom el orden de eventos; no sustituyen la verificación en un
 * navegador real (Opera), en un dispositivo táctil ni con un IME real.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'
/** Estado inválido del auditor: el órgano desbordado. */
const DESBORDADO = '00999-2026-0-0501-JRJRCI'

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
const teclear = (st: Estado, texto: string) => {
  const rechazos: string[] = []
  for (const c of texto) {
    const paso = insertar(st, c)
    if (paso.r.rechazada) rechazos.push(c)
    st = paso.st
  }
  return { st, rechazos }
}
/** Segmentos tal como están escritos (cada separador es un límite). */
const segmentos = (v: string) => v.split(/[\s\-_./\\,]/)
const completo = (v: string) => errorNumeroExpediente(v, { exigirCompleto: true })

describe('TASK-UX-04E-FIX-08 (F-1): reproducción del auditor', () => {
  it('el estado inválido inicial se alcanza tecleando y el campo informa del órgano desbordado', () => {
    const { st, rechazos } = teclear(en('', 0), DESBORDADO)
    expect(rechazos).toEqual([])
    expect(st).toEqual(en(DESBORDADO, 24))
    expect(completo(DESBORDADO)).toBe(
      'El tipo de órgano (1 a 5 letras) admite como máximo 5 caracteres. Separe los segmentos con un guion, la tecla Espacio o la acción «Separar segmento».'
    )
  })

  it('[12,13) + «A» ya no convierte el distrito «0501» en «A0501»: se rechaza y todo queda intacto', () => {
    const { st, r } = insertar(en(DESBORDADO, 12, 13), 'A')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_REEMPLAZO_UNE_SEGMENTOS)
    expect(st).toEqual(en(DESBORDADO, 12, 13))
    expect(segmentos(st.v)).toEqual(['00999', '2026', '0', '0501', 'JRJRCI'])
  })

  it('la secuencia completa del auditor ya no alcanza «00999-2026-0-A0501-JR-CI-01»', () => {
    const paso2 = insertar(en(DESBORDADO, 12, 13), 'A').st
    // Paso 3 del auditor: reparar el órgano (la edición sí es legítima: es el segmento defectuoso).
    const { st } = teclear({ ...paso2, s: 18, e: 24 }, 'JR-CI-01')
    expect(st.v).toBe(COMPLETO)
    expect(st.v).not.toBe('00999-2026-0-A0501-JR-CI-01')
    expect(segmentos(st.v).slice(0, 4)).toEqual(['00999', '2026', '0', '0501'])
  })

  it('segundo caso del auditor: «00999-2026-0050» [1,6) + «0» no une el año con el secuencial', () => {
    const { st, r } = insertar(en('00999-2026-0050', 1, 6), '0')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_REEMPLAZO_UNE_SEGMENTOS)
    expect(st).toEqual(en('00999-2026-0050', 1, 6))
  })
})

describe('TASK-UX-04E-FIX-08 (R1): la excepción no se extiende a los segmentos válidos de posición cierta', () => {
  it('ninguno de los segmentos anteriores al defecto se puede alterar desde fuera', () => {
    // Sustituir el guion previo al año por «1» (uniría secuencial y año).
    expect(insertar(en(DESBORDADO, 5, 6), '1').r.rechazada).toBe(true)
    // Sustituir el guion previo al incidente por «1» («2026» + «1» + «0»).
    const incidente = insertar(en(DESBORDADO, 10, 11), '1')
    expect(incidente.r.rechazada).toBe(true)
    expect(incidente.st.v).toBe(DESBORDADO)
    // Partir el año desplazaría el incidente y el distrito.
    const partido = teclear(en(DESBORDADO, 8), '-')
    expect(partido.st.v).toBe(DESBORDADO)
    expect(separarSegmentoExpediente(DESBORDADO, 8, 8).valor).toBe(DESBORDADO)
  })

  it('con el defecto en el incidente, editar después de él no puede desplazar segmentos', () => {
    const conDefecto = '00999-2026-0050-0501-JR-CI-01'
    const { st } = teclear(en(conDefecto, 22), '-')
    expect(st.v).toBe(conDefecto)
    expect(segmentos(st.v)).toEqual(['00999', '2026', '0050', '0501', 'JR', 'CI', '01'])
  })

  it('varios segmentos inválidos: los segmentos de la parte incierta tampoco se unen con lo escrito', () => {
    const dos = '00999-2026-0050-0501-JRJRCI-CI-01'
    for (const [a, b] of [[27, 28], [15, 16], [20, 21]] as const) {
      const { st, r } = insertar(en(dos, a, b), 'A')
      expect(r.rechazada).toBe(true)
      expect(st.v).toBe(dos)
    }
  })

  it('identidad, no texto: un segmento igual dentro de lo pegado no hace pasar por intacto al original', () => {
    const r1 = insertar(en('009-260-0501', 1, 8), COMPLETO)
    expect(r1.r.rechazada).toBe(true)
    expect(r1.st.v).toBe('009-260-0501')
    const r2 = insertar(en('00--0--JRJRCI-I-1', 1, 3), COMPLETO)
    expect(r2.r.rechazada).toBe(true)
    expect(r2.st.v).toBe('00--0--JRJRCI-I-1')
  })
})

describe('TASK-UX-04E-FIX-08 (R3): la reparación del segmento defectuoso sigue siendo posible', () => {
  it('seleccionar el órgano desbordado y pegar o teclear el resto del número', () => {
    expect(insertar(en(DESBORDADO, 18, 24), 'JR-CI-01').st).toEqual(en(COMPLETO, 26))
    expect(teclear(en(DESBORDADO, 18, 24), 'JR-CI-01').st.v).toBe(COMPLETO)
    expect(teclear(en(DESBORDADO, 18, 24), 'JR').st).toEqual(en('00999-2026-0-0501-JR', 20))
  })

  it('separar el segmento desbordado con «-» o con «Separar segmento»', () => {
    const { st, rechazos } = teclear(en(DESBORDADO, 20), '-')
    expect(rechazos).toEqual([])
    expect(st).toEqual(en('00999-2026-0-0501-JR-JRCI', 21))
    const r = separarSegmentoExpediente(DESBORDADO, 20, 20)
    expect(r.rechazada).toBe(false)
    expect(r.valor).toBe('00999-2026-0-0501-JR-JRCI')
  })

  it('borrar dentro del segmento defectuoso, con Retroceso o con una selección', () => {
    expect(tecla(en(DESBORDADO, 24), 'Backspace').st).toEqual(en('00999-2026-0-0501-JRJRC', 23))
    expect(tecla(en(DESBORDADO, 18, 20), 'Delete').st).toEqual(en('00999-2026-0-0501-JRCI', 18))
  })

  it('el incidente desbordado se corrige seleccionándolo, borrando o separando', () => {
    expect(insertar(en('00999-2026-0050', 11, 15), '0').st).toEqual(en('00999-2026-0', 12))
    expect(tecla(en('00999-2026-0050', 15), 'Backspace').st).toEqual(en('00999-2026-005', 14))
    expect(teclear(en('00999-2026-0050', 13), '-').st).toEqual(en('00999-2026-00-50', 14))
  })

  it('con dos defectos, corregir el primero desplaza la parte incierta y deja el resto intacto', () => {
    const { st, r } = insertar(en('00999-2026-0050-0501-JRJRCI-CI-01', 11, 15), '0')
    expect(r.rechazada).toBe(false)
    expect(st).toEqual(en('00999-2026-0-0501-JRJRCI-CI-01', 12))
    expect(segmentos(st.v).slice(3)).toEqual(['0501', 'JRJRCI', 'CI', '01'])
    const reparado = insertar({ ...st, s: 18, e: 24 }, 'JR')
    expect(reparado.st.v).toBe(COMPLETO)
  })

  it('seleccionar todo y pegar un número completo', () => {
    expect(insertar(en(DESBORDADO, 0, DESBORDADO.length), COMPLETO).st).toEqual(en(COMPLETO, 26))
  })

  it('la unión legítima de un segmento partido (FIX-05) sigue permitida', () => {
    expect(tecla(en('0099-9-2026-0-0501-JR-CI-01', 5), 'Backspace').st).toEqual(en(COMPLETO, 4))
    expect(tecla(en('0099-9-2026-0-0501-JR-CI-01', 4), 'Delete').st).toEqual(en(COMPLETO, 4))
  })

  it('separar una concatenación mal colocada sigue permitido («…-JRCI-01»)', () => {
    expect(teclear(en('00999-2026-0-0501-JRCI-01', 20), '-').st).toEqual(en(COMPLETO, 21))
  })

  it('vaciar el último segmento de un número con un defecto no se confunde con quitar segmentos', () => {
    expect(tecla(en('2070001-2020-1-12-A-B-1', 23), 'Backspace').st).toEqual(en('2070001-2020-1-12-A-B-', 22))
    expect(tecla(en('9362026-0-0501-J', 16), 'Backspace').st).toEqual(en('9362026-0-0501-', 15))
  })
})

describe('TASK-UX-04E-FIX-08: entradas incompletas y completas', () => {
  it('teclear y pegar números completos y parciales sigue funcionando', () => {
    expect(teclear(en('', 0), COMPLETO).st).toEqual(en(COMPLETO, 26))
    expect(teclear(en('', 0), '00999-2026-0-0501-JR').st).toEqual(en('00999-2026-0-0501-JR', 20))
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
const CampoExpediente: React.FC<{ inicial: string }> = ({ inicial }) => {
  const [valor, setValor] = useState(inicial)
  return <NumeroExpedienteInput label="Expediente" value={valor} onChange={setValor} />
}
const campo = () => screen.getByRole('textbox', { name: /^Expediente/ }) as HTMLInputElement
const seleccionar = (input: HTMLInputElement, inicio: number, fin = inicio) => {
  input.focus()
  fireEvent.mouseDown(input)
  input.setSelectionRange(inicio, fin)
  fireEvent.select(input)
}

describe('TASK-UX-04E-FIX-08 en el campo del número de expediente', () => {
  it('F-1 en el campo: tecleado el órgano desbordado, [12,13) + «A» se rechaza con aviso', () => {
    render(<CampoExpediente inicial="" />)
    seleccionar(campo(), 0)
    escribirEnCampo(campo(), DESBORDADO)
    expect(campo().value).toBe(DESBORDADO)
    seleccionar(campo(), 12, 13)
    escribirEnCampo(campo(), 'A')
    expect(campo().value).toBe(DESBORDADO)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([12, 13])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_REEMPLAZO_UNE_SEGMENTOS)
  })

  it('reparación deliberada en el campo: seleccionar «JRJRCI» y pegar «JR-CI-01»', () => {
    render(<CampoExpediente inicial={DESBORDADO} />)
    seleccionar(campo(), 18, 24)
    pegarEnCampo(campo(), 'JR-CI-01')
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(26)
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('reparación deliberada en el campo: «Separar segmento» dentro del órgano desbordado', () => {
    render(<CampoExpediente inicial={DESBORDADO} />)
    seleccionar(campo(), 20)
    fireEvent.click(screen.getByRole('button', { name: 'Separar segmento' }))
    expect(campo().value).toBe('00999-2026-0-0501-JR-JRCI')
    expect(campo().selectionStart).toBe(21)
  })
})
