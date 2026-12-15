import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_PEGADO_ALTERA_SEGMENTOS,
  MENSAJE_REEMPLAZO_UNE_SEGMENTOS,
  MENSAJE_SEGMENTO_YA_ESCRITO,
  MENSAJE_SEPARADOR_ALTERA_SEGMENTOS,
  MENSAJE_VALIDACION_SEPARADORES_SEGUIDOS,
  MENSAJE_VALIDACION_SEPARADOR_SOBRANTE,
  conSaltoSeparador,
  editarNumeroExpediente,
  errorNumeroExpediente,
  saltoSobreSeparador,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-07: hallazgos H-A … H-K de la auditoría independiente de TASK-UX-04E-FIX-06.
 *
 * Regla general: una edición aceptada no puede cambiar el contenido ni el índice de un segmento escrito que quede
 * fuera de la zona que el usuario edita (la selección, o el segmento donde está el cursor). Cada prueba comprueba el
 * valor, la selección y el mensaje, que los segmentos ajenos siguen intactos y que la edición deliberada sigue siendo
 * posible.
 *
 * Valores esperados literales. Las pruebas del campo simulan en jsdom el orden de eventos del navegador; no
 * sustituyen la verificación en un navegador real (Opera) ni en un dispositivo táctil, ni la de un IME real.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'
const SEPARADOR_FINAL = /^No se escribió el separador: el número de juzgado \(«01»\) es el último segmento/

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
/** Como `separarSegmento` del campo (sin el estado del salto: lo cubren las pruebas del campo). */
const separar = (st: Estado) => separarSegmentoExpediente(st.v, st.s, st.e)
/** El usuario sitúa el cursor (ratón, flechas, asa táctil): el campo descarta el salto. */
const situar = (st: Estado, s: number, e = s): Estado => ({ ...st, s, e, salto: null })

describe('TASK-UX-04E-FIX-07 (H-A): pegar un texto que termina en separador y seguir escribiendo', () => {
  it('«…-JR--01» + pegar «CI-» + «1»: el juzgado sigue siendo «01» y se avisa', () => {
    const pegado = insertar(en('00999-2026-0-0501-JR--01', 21), 'CI-')
    expect(pegado.r.rechazada).toBe(false)
    expect(pegado.st).toEqual(en(COMPLETO, 24, 24, 24))
    const { st, rechazos, avisos } = teclear(pegado.st, '1')
    expect(st).toEqual(en(COMPLETO, 24, 24, 24))
    expect(rechazos).toEqual(['1'])
    expect(avisos).toEqual([MENSAJE_SEGMENTO_YA_ESCRITO])
  })

  it('«…-0501--CI-01» + pegar «JR-» + «C»: la especialidad sigue siendo «CI»', () => {
    const { st, avisos } = teclear(insertar(en('00999-2026-0-0501--CI-01', 18), 'JR-').st, 'C')
    expect(st).toEqual(en(COMPLETO, 21, 21, 21))
    expect(avisos).toEqual([MENSAJE_SEGMENTO_YA_ESCRITO])
  })

  it('«…-0--JR-CI-01» + pegar «-0501-» + «C»: el órgano sigue siendo «JR»', () => {
    const { st, avisos } = teclear(insertar(en('00999-2026-0--JR-CI-01', 13), '-0501-').st, 'C')
    expect(st).toEqual(en(COMPLETO, 18, 18, 18))
    expect(avisos).toEqual([MENSAJE_SEGMENTO_YA_ESCRITO])
  })

  it('edición deliberada: con el cursor situado por el usuario, el juzgado se puede ampliar', () => {
    const pegado = insertar(en('00999-2026-0-0501-JR--01', 21), 'CI-').st
    const { st, rechazos } = teclear(situar(pegado, 24), '1')
    expect(st.v).toBe('00999-2026-0-0501-JR-CI-101')
    expect(rechazos).toEqual([])
  })

  it('pegar sin separador final no marca salto: «CI» deja el cursor al final de la especialidad', () => {
    const { st } = insertar(en('00999-2026-0-0501-JR--01', 21), 'CI')
    expect(st).toEqual(en(COMPLETO, 23))
  })
})

describe('TASK-UX-04E-FIX-07 (H-C): pegado o IME de varios caracteres tras un salto', () => {
  it('«…-0501--CI-01» + «JR-» + pegar «CI»: no amplía la especialidad', () => {
    const tras = teclear(en('00999-2026-0-0501--CI-01', 18), 'JR-').st
    expect(tras).toEqual(en(COMPLETO, 21, 21, 21))
    const { st, r } = insertar(tras, 'CI')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEGMENTO_YA_ESCRITO)
    expect(st).toEqual(en(COMPLETO, 21, 21, 21))
  })

  it('«00999-2026--0501-…» + «0-» + pegar «12»: no amplía el distrito', () => {
    const tras = teclear(en('00999-2026--0501-JR-CI-01', 11), '0-').st
    const { st, r } = insertar(tras, '12')
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe(COMPLETO)
    expect([st.s, st.e]).toEqual([13, 13])
  })

  it('«…-JR--01» + «CI-» + composición IME «01»: el juzgado sigue siendo «01»', () => {
    const tras = teclear(en('00999-2026-0-0501-JR--01', 21), 'CI-').st
    const { st, r } = insertar(tras, '01')
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe(COMPLETO)
  })

  it('un pegado que empieza por separador sigue avanzando: «0» en el hueco + pegar «-0501»', () => {
    const { st, r } = insertar(insertar(en('00999-2026--0501-JR-CI-01', 11), '0').st, '-0501')
    // Lo pegado amplía el distrito escrito: es una edición del segmento siguiente al cursor, no se trata como salto.
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe('00999-2026-0-0501-JR-CI-01')
  })
})

describe('TASK-UX-04E-FIX-07 (H-D): Supr sobre un separador obligatorio y seguir escribiendo', () => {
  it('Supr en 23 («CI|-01») pasa sobre el guion; «1» se rechaza y el juzgado no cambia', () => {
    const sup = tecla(en(COMPLETO, 23), 'Delete')
    expect(sup.st).toEqual(en(COMPLETO, 24, 24, 24))
    const { st, avisos } = teclear(sup.st, '1')
    expect(st).toEqual(en(COMPLETO, 24, 24, 24))
    expect(avisos).toEqual([MENSAJE_SEGMENTO_YA_ESCRITO])
  })

  it('Supr en 12 («0|-0501») + «9»: el distrito no cambia', () => {
    const { st, avisos } = teclear(tecla(en(COMPLETO, 12), 'Delete').st, '9')
    expect(st).toEqual(en(COMPLETO, 13, 13, 13))
    expect(avisos).toEqual([MENSAJE_SEGMENTO_YA_ESCRITO])
  })

  it('«…-JR--01» + «CI» + Supr + «1»: el juzgado no cambia', () => {
    const tras = teclear(en('00999-2026-0-0501-JR--01', 21), 'CI').st
    const { st } = teclear(tecla(tras, 'Delete').st, '1')
    expect(st.v).toBe(COMPLETO)
  })

  it('edición deliberada: tras Supr, situando el cursor, el juzgado se puede editar', () => {
    const sup = tecla(en(COMPLETO, 23), 'Delete').st
    const { st } = teclear(situar(sup, 24), '1')
    expect(st.v).toBe('00999-2026-0-0501-JR-CI-101')
  })

  it('Supr y Retroceso dentro de un segmento siguen borrando', () => {
    expect(tecla(en(COMPLETO, 24), 'Delete').st).toEqual(en('00999-2026-0-0501-JR-CI-1', 24))
    expect(tecla(en(COMPLETO, 26), 'Backspace').st).toEqual(en('00999-2026-0-0501-JR-CI-0', 25))
  })
})

describe('TASK-UX-04E-FIX-07 (H-E): texto con separadores en un número con hueco', () => {
  it('«…-0--JR» + «0» + pegar «501-CI»: se rechaza, «JR» no se desplaza', () => {
    const tras = insertar(en('00999-2026-0--JR', 13), '0').st
    expect(tras).toEqual(en('00999-2026-0-0-JR', 14))
    const { st, r } = insertar(tras, '501-CI')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_PEGADO_ALTERA_SEGMENTOS)
    expect(st).toEqual(en('00999-2026-0-0-JR', 14))
  })

  it('«00999--0-0501-JR» + «2» + pegar «026-0»: se rechaza, el incidente y el distrito no se desplazan', () => {
    const tras = insertar(en('00999--0-0501-JR', 6), '2').st
    const { st, r } = insertar(tras, '026-0')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_PEGADO_ALTERA_SEGMENTOS)
    expect(st).toEqual(en('00999-2-0-0501-JR', 7))
  })

  it('edición deliberada: lo que cabe en el segmento se pega («501» completa el distrito)', () => {
    const tras = insertar(en('00999-2026-0--JR', 13), '0').st
    const { st, r } = insertar(tras, '501')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe('00999-2026-0-0501-JR')
  })

  it('al final del número, sin segmentos detrás, se puede pegar con separadores', () => {
    const { st, r } = insertar(en('00999-2026-0-0501-JR', 20), '-CI-01')
    expect(r.rechazada).toBe(false)
    expect(st).toEqual(en(COMPLETO, 26))
  })
})

describe('TASK-UX-04E-FIX-07 (H-F): reemplazar un solo separador de un hueco', () => {
  it('«…-0--JR» [13,14) + «A»: no une el hueco con «JR»; se restaura la selección', () => {
    const { st, r } = insertar(en('00999-2026-0--JR', 13, 14), 'A')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_REEMPLAZO_UNE_SEGMENTOS)
    expect(st).toEqual(en('00999-2026-0--JR', 13, 14))
  })

  it('«…-0--JR» [13,14) + pegar «05»: rechazado', () => {
    const { st, r } = insertar(en('00999-2026-0--JR', 13, 14), '05')
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en('00999-2026-0--JR', 13, 14))
  })

  it('«…-0--JR-CI-01» [13,14) + «0»: el órgano, la especialidad y el juzgado no se mueven', () => {
    const { st, r } = insertar(en('00999-2026-0--JR-CI-01', 13, 14), '0')
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe('00999-2026-0--JR-CI-01')
  })

  it('«-2026-…» [0,1) + «0»: no une el secuencial con el año', () => {
    const { st, r } = insertar(en('-2026-0-0501-JR-CI-01', 0, 1), '0')
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en('-2026-0-0501-JR-CI-01', 0, 1))
  })

  it('edición deliberada: con el cursor en el hueco se escribe; seleccionando «JR» se reemplaza', () => {
    expect(teclear(en('00999-2026-0--JR', 13), '0501').st.v).toBe('00999-2026-0-0501-JR')
    expect(insertar(en(COMPLETO, 18, 20), 'X').st).toEqual(en('00999-2026-0-0501-X-CI-01', 19))
  })

  it('seleccionar un separador y lo que lo sigue sí edita ese segmento («2122-5» [4,6) + «9»)', () => {
    expect(insertar(en('2122-5', 4, 6), '9').st.v).toBe('21229')
  })
})

describe('TASK-UX-04E-FIX-07 (H-G): separar un segmento cuando hay segmentos escritos detrás', () => {
  it('«…-JR--01» + «-» entre J y R: se rechaza; «01» no pasa a la especialidad', () => {
    const { st, r } = insertar(en('00999-2026-0-0501-JR--01', 19), '-')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEPARADOR_ALTERA_SEGMENTOS)
    expect(st).toEqual(en('00999-2026-0-0501-JR--01', 19))
  })

  it('«Separar segmento» entre J y R con el mismo hueco: se rechaza con el mismo motivo', () => {
    const r = separar(en('00999-2026-0-0501-JR--01', 19))
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEPARADOR_ALTERA_SEGMENTOS)
    expect(r.valor).toBe('00999-2026-0-0501-JR--01')
    expect([r.seleccionInicio, r.seleccionFin]).toEqual([19, 19])
  })

  it('edición deliberada: separar al final de un segmento sin segmentos escritos detrás', () => {
    expect(insertar(en('00999-2026-0-0501-JR', 20), '-').st).toEqual(en('00999-2026-0-0501-JR-', 21))
    const r = separar(en('00999-2026-0-0501-JR', 20))
    expect(r.rechazada).toBe(false)
    expect(r.valor).toBe('00999-2026-0-0501-JR-')
  })

  it('edición deliberada: separar una concatenación mal colocada («…-JRCI-01») sigue permitido', () => {
    const { st, r } = insertar(en('00999-2026-0-0501-JRCI-01', 20), '-')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(COMPLETO)
  })
})

describe('TASK-UX-04E-FIX-07 (H-I): separador detrás del último segmento', () => {
  it('Fin + «-»: se rechaza y se explica; no se descarta en silencio', () => {
    const { st, r } = insertar(en(COMPLETO, 26), '-')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toMatch(SEPARADOR_FINAL)
    expect(st).toEqual(en(COMPLETO, 26))
  })

  it('Fin + «-5»: el guion se explica; el «5» amplía el juzgado donde está el cursor (edición deliberada)', () => {
    const { st, rechazos, avisos } = teclear(en(COMPLETO, 26), '-5')
    expect(rechazos).toEqual(['-'])
    expect(avisos[0]).toMatch(SEPARADOR_FINAL)
    expect(st.v).toBe('00999-2026-0-0501-JR-CI-015')
  })

  it('«Separar segmento» al final: mismo aviso', () => {
    const r = separar(en(COMPLETO, 26))
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toMatch(SEPARADOR_FINAL)
    expect(r.valor).toBe(COMPLETO)
  })

  it('un separador final sin juzgado escrito se sigue aceptando («…-CI» + «-»)', () => {
    expect(insertar(en('00999-2026-0-0501-JR-CI', 23), '-').st.v).toBe('00999-2026-0-0501-JR-CI-')
  })
})

describe('TASK-UX-04E-FIX-07 (H-J): el error persistente nombra el segmento que falta o falla', () => {
  const error = (v: string) => errorNumeroExpediente(v, { exigirCompleto: true })
  it('«00999--2026-0-0501-JR-C1-01»: no dice «falta el año»; señala el separador repetido y el carácter inválido', () => {
    const e = error('00999--2026-0-0501-JR-C1-01')
    expect(e).not.toMatch(/año/)
    expect(e).toBe(
      `${MENSAJE_VALIDACION_SEPARADORES_SEGUIDOS} Además: El carácter «1» no es válido en la especialidad (1 a 5 letras).`
    )
  })
  it('«00999--2026-0-0501-JR-CI-01»: sobra un separador', () => {
    expect(error('00999--2026-0-0501-JR-CI-01')).toBe(MENSAJE_VALIDACION_SEPARADOR_SOBRANTE)
  })
  it('«00999-2026-0-0501-JR-C1-01»: el carácter que no corresponde', () => {
    expect(error('00999-2026-0-0501-JR-C1-01')).toBe('El carácter «1» no es válido en la especialidad (1 a 5 letras).')
  })
  it('«00999--0-0501-JR-CI-01»: aquí sí falta el año', () => {
    expect(error('00999--0-0501-JR-CI-01')).toBe('Falta el año (4 dígitos): hay dos separadores seguidos. Escriba el segmento que falta.')
  })
  it('«00999--2026-0-0501-JR--01»: separadores seguidos, sin afirmar qué segmento falta', () => {
    expect(error('00999--2026-0-0501-JR--01')).toBe(MENSAJE_VALIDACION_SEPARADORES_SEGUIDOS)
  })
})

describe('TASK-UX-04E-FIX-07 (H-K): mensajes al pegar fuera de un hueco', () => {
  it('«…-0501--CI-01» + «J» + pegar «R-CI»: se explica que modificaría segmentos escritos', () => {
    const tras = insertar(en('00999-2026-0-0501--CI-01', 18), 'J').st
    expect(tras).toEqual(en('00999-2026-0-0501-J-CI-01', 19))
    const { st, r } = insertar(tras, 'R-CI')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_PEGADO_ALTERA_SEGMENTOS)
    expect(st).toEqual(en('00999-2026-0-0501-J-CI-01', 19))
  })

  it('edición deliberada: pegar «R» completa el órgano', () => {
    const tras = insertar(en('00999-2026-0-0501--CI-01', 18), 'J').st
    expect(insertar(tras, 'R').st).toEqual(en(COMPLETO, 20))
  })
})

describe('TASK-UX-04E-FIX-07: flujos que deben seguir funcionando', () => {
  it('pegado completo con y sin guiones en el campo vacío', () => {
    expect(insertar(en('', 0), COMPLETO).st).toEqual(en(COMPLETO, 26))
    expect(insertar(en('', 0), '00999 2026 0 0501 JR CI 01').st.v).toBe(COMPLETO)
  })
  it('tecleo progresivo desde cero, con guiones y con espacios', () => {
    expect(teclear(en('', 0), COMPLETO).st.v).toBe(COMPLETO)
    expect(teclear(en('', 0), '00999 2026 0 0501 JR CI 01').st.v).toBe(COMPLETO)
  })
  it('seleccionar todo y reemplazar', () => {
    expect(insertar(en(COMPLETO, 0, 26), '04512-2023-25-1801-JP-FC-7').st.v).toBe('04512-2023-25-1801-JP-FC-7')
  })
  it('corregir un segmento seleccionándolo', () => {
    expect(insertar(en(COMPLETO, 21, 23), 'FC').st).toEqual(en('00999-2026-0-0501-JR-FC-01', 23))
  })
  it('saltoSobreSeparador no cambia su contrato', () => {
    expect(saltoSobreSeparador(COMPLETO, 23)).toBe(24)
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
/** Composición IME sin keydown útil (Android/IME): el navegador inserta varios caracteres de una vez. */
const componerEnCampo = (input: HTMLInputElement, texto: string) => {
  const inicio = input.selectionStart ?? 0
  const fin = input.selectionEnd ?? inicio
  fireEvent.compositionStart(input)
  const v = input.value
  fijarValorNativo(input, v.slice(0, inicio) + texto + v.slice(fin), inicio + texto.length, 'insertCompositionText')
  fireEvent.compositionEnd(input, { data: texto })
}
const CampoExpediente: React.FC<{ inicial: string }> = ({ inicial }) => {
  const [valor, setValor] = useState(inicial)
  return <NumeroExpedienteInput label="Expediente" value={valor} onChange={setValor} />
}
const campo = () => screen.getByRole('textbox', { name: /^Expediente/ }) as HTMLInputElement
/** Selección fijada sin teclado ni ratón (asa táctil, deslizamiento del cursor): solo llega `select`. */
const seleccionarSinTeclado = (input: HTMLInputElement, inicio: number, fin = inicio) => {
  input.focus()
  input.setSelectionRange(inicio, fin)
  fireEvent.select(input)
}
const separarConBoton = () => fireEvent.click(screen.getByRole('button', { name: 'Separar segmento' }))

describe('TASK-UX-04E-FIX-07 en el campo del número de expediente', () => {
  it('H-A: pegar «CI-» y teclear «1»', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    seleccionarSinTeclado(campo(), 21)
    pegarEnCampo(campo(), 'CI-')
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(24)
    escribirEnCampo(campo(), '1')
    expect(campo().value).toBe(COMPLETO)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([24, 24])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTO_YA_ESCRITO)
  })

  it('H-B: «CI-» + «Separar segmento» + «1» no cancela la protección', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    seleccionarSinTeclado(campo(), 21)
    escribirEnCampo(campo(), 'CI-')
    separarConBoton()
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([24, 24])
    escribirEnCampo(campo(), '1')
    expect(campo().value).toBe(COMPLETO)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTO_YA_ESCRITO)
  })

  it('H-B: «CI» + «Separar segmento» dos veces + «1»', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    seleccionarSinTeclado(campo(), 21)
    escribirEnCampo(campo(), 'CI')
    separarConBoton()
    separarConBoton()
    escribirEnCampo(campo(), '1')
    expect(campo().value).toBe(COMPLETO)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTO_YA_ESCRITO)
  })

  it('H-C: «CI-» + composición IME «01» no amplía el juzgado', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    seleccionarSinTeclado(campo(), 21)
    escribirEnCampo(campo(), 'CI-')
    componerEnCampo(campo(), '01')
    expect(campo().value).toBe(COMPLETO)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTO_YA_ESCRITO)
  })

  it('H-C: «JR-» + pegar «CI» no amplía la especialidad', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501--CI-01" />)
    seleccionarSinTeclado(campo(), 18)
    escribirEnCampo(campo(), 'JR-')
    pegarEnCampo(campo(), 'CI')
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(21)
  })

  it('H-D: Supr sobre el guion y teclear «1»', () => {
    render(<CampoExpediente inicial={COMPLETO} />)
    seleccionarSinTeclado(campo(), 23)
    fireEvent.keyDown(campo(), { key: 'Delete' })
    fijarValorNativo(campo(), '00999-2026-0-0501-JR-CI01', 23, 'deleteContentForward')
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(24)
    escribirEnCampo(campo(), '1')
    expect(campo().value).toBe(COMPLETO)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTO_YA_ESCRITO)
  })

  it('H-F: seleccionar el segundo guion del hueco y teclear «A»: valor y selección se conservan', () => {
    render(<CampoExpediente inicial="00999-2026-0--JR" />)
    seleccionarSinTeclado(campo(), 13, 14)
    escribirEnCampo(campo(), 'A')
    expect(campo().value).toBe('00999-2026-0--JR')
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([13, 14])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_REEMPLAZO_UNE_SEGMENTOS)
  })

  it('H-G: «Separar segmento» entre J y R con un hueco detrás se rechaza', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    seleccionarSinTeclado(campo(), 19)
    separarConBoton()
    expect(campo().value).toBe('00999-2026-0-0501-JR--01')
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEPARADOR_ALTERA_SEGMENTOS)
  })

  it('H-H: mover el cursor sin teclado ni ratón (asa táctil) descarta la protección: edición deliberada', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    seleccionarSinTeclado(campo(), 21)
    escribirEnCampo(campo(), 'CI-')
    seleccionarSinTeclado(campo(), 22)
    seleccionarSinTeclado(campo(), 24)
    escribirEnCampo(campo(), '1')
    expect(campo().value).toBe('00999-2026-0-0501-JR-CI-101')
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('H-H: un evento `select` en la misma posición del salto (el propio campo) no la descarta', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501-JR--01" />)
    seleccionarSinTeclado(campo(), 21)
    escribirEnCampo(campo(), 'CI-')
    fireEvent.select(campo())
    escribirEnCampo(campo(), '1')
    expect(campo().value).toBe(COMPLETO)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEGMENTO_YA_ESCRITO)
  })

  it('H-I: Fin + «-»: aviso visible, valor intacto', () => {
    render(<CampoExpediente inicial={COMPLETO} />)
    seleccionarSinTeclado(campo(), 26)
    escribirEnCampo(campo(), '-')
    expect(campo().value).toBe(COMPLETO)
    expect(screen.getByRole('alert').textContent).toMatch(SEPARADOR_FINAL)
  })

  it('H-K: «J» + pegar «R-CI»: mensaje coherente', () => {
    render(<CampoExpediente inicial="00999-2026-0-0501--CI-01" />)
    seleccionarSinTeclado(campo(), 18)
    escribirEnCampo(campo(), 'J')
    pegarEnCampo(campo(), 'R-CI')
    expect(campo().value).toBe('00999-2026-0-0501-J-CI-01')
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_PEGADO_ALTERA_SEGMENTOS)
  })
})
