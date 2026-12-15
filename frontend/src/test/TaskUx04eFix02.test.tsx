import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, within } from '@testing-library/react'
import React, { useState } from 'react'
import { EntradaIdentificador, type TipoIdentificador } from '../components/common/EntradaIdentificador'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { AltaDepositoPanel } from '../components/judicial/AltaDepositoPanel'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'
import { MENSAJE_ID_INTERNO_INVALIDO, editarDni } from '../utils/entradaFiltrada'
import {
  MENSAJE_FALTA_SECUENCIAL,
  MENSAJE_HUECO_SEGMENTO,
  aplicarMascaraExpediente,
  editarNumeroExpediente,
  normalizarNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'
import { esDniValido } from '../utils/identificadores'

/**
 * TASK-UX-04E-FIX-02: regresiones de la auditoría de TASK-UX-04E-FIX-01 (H-01 a H-05 y accesibilidad).
 *
 * Como en TaskUx04eFix01.test.tsx, las ediciones del DOM se simulan en el orden del navegador: keydown o paste
 * (con la selección intacta), mutación del valor y evento `input` con su `inputType`. Es una simulación jsdom: no
 * sustituye la comprobación en un navegador real ni con un lector de pantalla.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'

// ---------------------------------------------------------------------------------------------------------------
// Simulación pura (utilidad): estado del campo = valor + selección.
// ---------------------------------------------------------------------------------------------------------------
interface Estado {
  v: string
  s: number
  e: number
}

const borrarRango = (st: Estado, inicio: number, fin: number, suprimir: boolean): Estado => {
  const r = editarNumeroExpediente(st.v, st.v.slice(0, inicio) + st.v.slice(fin), inicio, {
    suprimir,
    seleccion: fin - inicio > 1 ? { inicio, fin } : null,
  })
  return { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin }
}

const escribir = (st: Estado, texto: string): { st: Estado; rechazos: string[] } => {
  const rechazos: string[] = []
  for (const c of texto) {
    const r = editarNumeroExpediente(st.v, st.v.slice(0, st.s) + c + st.v.slice(st.e), st.s + 1, {
      seleccion: st.e > st.s ? { inicio: st.s, fin: st.e } : null,
    })
    if (r.rechazada) rechazos.push(c)
    st = { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin }
  }
  return { st, rechazos }
}

describe('TASK-UX-04E-FIX-02 (H-01): borrar y reconstruir cualquier segmento del número de expediente', () => {
  // [descripción, inicio, fin, texto a escribir, valor esperado tras borrar, resultado final]
  const casos: [string, number, number, string, string, string][] = [
    ['secuencial (0–5)', 0, 5, '00347', '-2026-0-0501-JR-CI-01', '00347-2026-0-0501-JR-CI-01'],
    ['secuencial con su guion (0–6)', 0, 6, '00347', '-2026-0-0501-JR-CI-01', '00347-2026-0-0501-JR-CI-01'],
    ['secuencial con su guion, tecleando también el guion', 0, 6, '00347-', '-2026-0-0501-JR-CI-01', '00347-2026-0-0501-JR-CI-01'],
    ['año', 6, 10, '2027', '00999--0-0501-JR-CI-01', '00999-2027-0-0501-JR-CI-01'],
    ['año con su guion', 6, 11, '2027-', '00999--0-0501-JR-CI-01', '00999-2027-0-0501-JR-CI-01'],
    ['guion y año', 5, 10, '2027', '00999--0-0501-JR-CI-01', '00999-2027-0-0501-JR-CI-01'],
    ['incidente', 11, 12, '5', '00999-2026--0501-JR-CI-01', '00999-2026-5-0501-JR-CI-01'],
    ['incidente con su guion', 11, 13, '5-', '00999-2026--0501-JR-CI-01', '00999-2026-5-0501-JR-CI-01'],
    ['distrito', 13, 17, '0601', '00999-2026-0--JR-CI-01', '00999-2026-0-0601-JR-CI-01'],
    ['distrito con su guion', 13, 18, '0601-', '00999-2026-0--JR-CI-01', '00999-2026-0-0601-JR-CI-01'],
    ['órgano', 18, 20, 'JM', '00999-2026-0-0501--CI-01', '00999-2026-0-0501-JM-CI-01'],
    ['especialidad', 21, 23, 'FA', '00999-2026-0-0501-JR--01', '00999-2026-0-0501-JR-FA-01'],
    ['especialidad con su guion', 21, 24, 'FA-', '00999-2026-0-0501-JR--01', '00999-2026-0-0501-JR-FA-01'],
    ['juzgado', 24, 26, '02', '00999-2026-0-0501-JR-CI-', '00999-2026-0-0501-JR-CI-02'],
    ['año e incidente con sus guiones', 6, 13, '2027-5', '00999---0501-JR-CI-01', '00999-2027-5-0501-JR-CI-01'],
    ['selección parcial entre segmentos «999-20»', 2, 8, '999-20', '00-26-0-0501-JR-CI-01', COMPLETO],
  ]

  describe.each([
    ['Supr', true],
    ['Retroceso', false],
  ])('con %s', (_tecla, suprimir) => {
    it.each(casos)('%s', (_d, inicio, fin, texto, trasBorrar, esperado) => {
      const borrado = borrarRango({ v: COMPLETO, s: fin, e: fin }, inicio, fin, suprimir)
      // Los segmentos posteriores no cambian de posición: queda el hueco marcado y el cursor en él.
      expect(borrado.v).toBe(trasBorrar)
      expect(borrado.s).toBe(borrado.e)
      const { st, rechazos } = escribir(borrado, texto)
      expect(rechazos).toEqual([])
      // El resultado es EXACTAMENTE el número introducido, y es válido.
      expect(st.v).toBe(esperado)
      expect(normalizarNumeroExpediente(st.v)).toBe(esperado)
    })
  })

  it.each([
    ['Retroceso', false],
    ['Supr', true],
  ])('borrar el secuencial carácter a carácter con %s y reescribirlo', (tecla, suprimir) => {
    let st: Estado = tecla === 'Retroceso' ? { v: COMPLETO, s: 5, e: 5 } : { v: COMPLETO, s: 0, e: 0 }
    for (let k = 0; k < 5; k += 1) {
      st = suprimir ? borrarRango(st, st.s, st.s + 1, true) : borrarRango(st, st.s - 1, st.s, false)
    }
    expect(st.v).toBe('-2026-0-0501-JR-CI-01')
    expect(st.s).toBe(0)
    const { st: final, rechazos } = escribir(st, '00347')
    expect(rechazos).toEqual([])
    expect(final.v).toBe('00347-2026-0-0501-JR-CI-01')
  })

  it('el guion que marca el secuencial vacío no se borra con Supr ni Retroceso: solo se mueve el cursor', () => {
    const hueco = '-2026-0-0501-JR-CI-01'
    expect(borrarRango({ v: hueco, s: 0, e: 0 }, 0, 1, true)).toEqual({ v: hueco, s: 1, e: 1 })
    expect(borrarRango({ v: hueco, s: 1, e: 1 }, 0, 1, false)).toEqual({ v: hueco, s: 0, e: 0 })
    // Igual con un segmento intermedio vacío («--»): los segmentos posteriores no se desplazan.
    const intermedio = '00999-2026--0501-JR-CI-01'
    expect(borrarRango({ v: intermedio, s: 11, e: 11 }, 10, 11, false)).toEqual({ v: intermedio, s: 10, e: 10 })
  })

  it('el número con el secuencial vacío es inválido y explica qué falta (no se reinterpreta desplazado)', () => {
    const r = aplicarMascaraExpediente('-2026-0-0501-JR-CI-01')
    expect(r.estado).toBe('invalido')
    expect(r.valor).toBe('-2026-0-0501-JR-CI-01')
    expect(r.indiceError).toBe(0)
    expect(r.motivo).toBe(MENSAJE_FALTA_SECUENCIAL)
    expect(normalizarNumeroExpediente('-2026-0-0501-JR-CI-01')).toBeNull()
  })

  it('pegar el número completo, con y sin separadores, con espacios o con guion inicial', () => {
    const pegarEnVacio = (texto: string) => editarNumeroExpediente('', texto, texto.length)
    expect(pegarEnVacio(COMPLETO)).toMatchObject({ valor: COMPLETO, rechazada: false })
    expect(pegarEnVacio('00999 2026 0 0501 JR CI 01')).toMatchObject({ valor: COMPLETO, rechazada: false })
    expect(pegarEnVacio(`   ${COMPLETO}`)).toMatchObject({ valor: COMPLETO, rechazada: false })
    // Gramática: en un pegado que reemplaza el valor completo, los separadores iniciales son presentación (no hay
    // ningún segmento antes de ellos); no se pierde ningún dígito ni letra.
    expect(pegarEnVacio(`-${COMPLETO}`)).toMatchObject({ valor: COMPLETO, rechazada: false })
    expect(pegarEnVacio(` - ${COMPLETO}`)).toMatchObject({ valor: COMPLETO, rechazada: false })
    expect(editarNumeroExpediente(COMPLETO, '-00347-2026-0-0501-JR-CI-01', 27, { seleccion: { inicio: 0, fin: 26 } })).toMatchObject({
      valor: '00347-2026-0-0501-JR-CI-01',
      rechazada: false,
    })
    // Un guion inicial seguido de algo no válido se rechaza con su motivo, sin tocar el valor.
    const invalido = pegarEnVacio('-ABC')
    expect(invalido).toMatchObject({ valor: '', rechazada: true })
    expect(invalido.aviso).toMatch(/«A» no es válido en el número secuencial/)
    // En medio del texto, un guion pegado al inicio de lo insertado es un separador normal.
    expect(editarNumeroExpediente('00999', `00999-2026-0-0501-JR-CI-01`, 26)).toMatchObject({ valor: COMPLETO, rechazada: false })
  })

  it('insertar en medio de un número válido y rechazar caracteres no válidos sin corromper el valor', () => {
    // Inserción admitida: el segmento tiene espacio.
    expect(editarNumeroExpediente(COMPLETO, '00999-2026-05-0501-JR-CI-01', 13)).toMatchObject({
      valor: '00999-2026-05-0501-JR-CI-01',
      rechazada: false,
    })
    // Segmento lleno, letra en un segmento numérico, dígito en el órgano: se rechazan, valor y cursor intactos.
    for (const [pos, c] of [[8, '7'], [0, 'A'], [20, '7']] as [number, string][]) {
      const r = editarNumeroExpediente(COMPLETO, COMPLETO.slice(0, pos) + c + COMPLETO.slice(pos), pos + 1)
      expect(r).toMatchObject({ valor: COMPLETO, rechazada: true, seleccionInicio: pos, seleccionFin: pos })
      expect(r.aviso).toBeTruthy()
    }
  })

  it('«Separar segmento» sigue siendo predecible tras reconstruir el secuencial', () => {
    const { st } = escribir(borrarRango({ v: COMPLETO, s: 6, e: 6 }, 0, 6, false), '00347')
    expect(st).toEqual({ v: '00347-2026-0-0501-JR-CI-01', s: 5, e: 5 })
    // Con el cursor junto al guion existente solo lo salta: no inventa otro separador.
    expect(separarSegmentoExpediente(st.v, st.s)).toMatchObject({ valor: st.v, seleccionInicio: 6, rechazada: false })
    // TASK-UX-04E-FIX-03 (B-02): antes se esperaba `seleccionInicio: 1` (el cursor saltaba el guion del hueco
    // inicial y escribir el secuencial allí se rechazaba). En un hueco, el cursor ahora no se mueve.
    expect(separarSegmentoExpediente('-2026-0-0501-JR-CI-01', 0)).toMatchObject({
      valor: '-2026-0-0501-JR-CI-01',
      seleccionInicio: 0,
    })
  })
})

// ---------------------------------------------------------------------------------------------------------------
// Simulación de eventos del DOM (componentes).
// ---------------------------------------------------------------------------------------------------------------
const fijarValorNativo = (input: HTMLInputElement, valor: string, cursor: number, inputType: string) => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, valor)
  input.setSelectionRange(cursor, cursor)
  input.dispatchEvent(new InputEvent('input', { bubbles: true, inputType }))
}

const seleccionar = (input: HTMLInputElement, inicio: number, fin: number) => {
  input.focus()
  input.setSelectionRange(inicio, fin)
}

const insertar = (input: HTMLInputElement, texto: string, via: 'tecla' | 'pegado') => {
  const inicio = input.selectionStart ?? input.value.length
  const fin = input.selectionEnd ?? inicio
  if (via === 'tecla') fireEvent.keyDown(input, { key: texto })
  else fireEvent.paste(input)
  const v = input.value
  fijarValorNativo(input, v.slice(0, inicio) + texto + v.slice(fin), inicio + texto.length, via === 'tecla' ? 'insertText' : 'insertFromPaste')
}
const teclear = (input: HTMLInputElement, texto: string) => {
  for (const c of texto) insertar(input, c, 'tecla')
}
const pegar = (input: HTMLInputElement, texto: string) => insertar(input, texto, 'pegado')

const borrar = (input: HTMLInputElement, tecla: 'Backspace' | 'Delete') => {
  const inicio = input.selectionStart ?? 0
  const fin = input.selectionEnd ?? inicio
  fireEvent.keyDown(input, { key: tecla })
  const v = input.value
  const tipo = tecla === 'Backspace' ? 'deleteContentBackward' : 'deleteContentForward'
  if (inicio !== fin) fijarValorNativo(input, v.slice(0, inicio) + v.slice(fin), inicio, tipo)
  else if (tecla === 'Backspace' && inicio > 0) fijarValorNativo(input, v.slice(0, inicio - 1) + v.slice(inicio), inicio - 1, tipo)
  else if (tecla === 'Delete' && inicio < v.length) fijarValorNativo(input, v.slice(0, inicio) + v.slice(inicio + 1), inicio, tipo)
}

/** Todos los IDs de `aria-describedby` existen en el DOM. */
const describedByExistentes = (input: HTMLElement) => {
  const ids = (input.getAttribute('aria-describedby') ?? '').split(/\s+/).filter(Boolean)
  return ids.every((id) => document.getElementById(id) !== null)
}
const avisoDe = (input: HTMLElement) => document.getElementById(`${input.id}-aviso`) as HTMLElement

const CampoExpediente: React.FC<{ inicial?: string }> = ({ inicial = COMPLETO }) => {
  const [valor, setValor] = useState(inicial)
  return <NumeroExpedienteInput label="Expediente" value={valor} onChange={setValor} />
}
const campoExp = () => screen.getByRole('textbox', { name: /^Expediente/ }) as HTMLInputElement

const Campo: React.FC<{ tipo: TipoIdentificador; inicial?: string; error?: string; helperText?: string }> = ({
  tipo,
  inicial = '',
  error,
  helperText,
}) => {
  const [valor, setValor] = useState(inicial)
  return (
    <EntradaIdentificador tipo={tipo} label="Campo" value={valor} onValorChange={setValor} error={error} helperText={helperText} />
  )
}
const campo = () => screen.getByRole('textbox', { name: 'Campo' }) as HTMLInputElement

describe('TASK-UX-04E-FIX-02 (H-01): NumeroExpedienteInput en el DOM', () => {
  it.each([
    ['Delete', 0, 6],
    ['Backspace', 0, 6],
    ['Delete', 0, 5],
    ['Backspace', 0, 5],
  ] as const)('seleccionar y borrar con %s (%i–%i), reescribir el secuencial: número exacto, sin bloqueo', (tecla, inicio, fin) => {
    render(<CampoExpediente />)
    seleccionar(campoExp(), inicio, fin)
    borrar(campoExp(), tecla)
    expect(campoExp().value).toBe('-2026-0-0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(0)
    teclear(campoExp(), '00347')
    expect(campoExp().value).toBe('00347-2026-0-0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(5)
    expect(campoExp()).toHaveAttribute('aria-invalid', 'false')
  })

  it('Retroceso carácter a carácter sobre el secuencial y reescritura', () => {
    render(<CampoExpediente />)
    seleccionar(campoExp(), 5, 5)
    for (let k = 0; k < 5; k += 1) borrar(campoExp(), 'Backspace')
    expect(campoExp().value).toBe('-2026-0-0501-JR-CI-01')
    // Un Retroceso más no borra el guion que marca el hueco.
    borrar(campoExp(), 'Backspace')
    expect(campoExp().value).toBe('-2026-0-0501-JR-CI-01')
    teclear(campoExp(), '00347')
    expect(campoExp().value).toBe('00347-2026-0-0501-JR-CI-01')
  })

  it('incidente con su guion: Supr y reescritura (con y sin teclear el guion)', () => {
    render(<CampoExpediente />)
    seleccionar(campoExp(), 11, 13)
    borrar(campoExp(), 'Delete')
    expect(campoExp().value).toBe('00999-2026--0501-JR-CI-01')
    teclear(campoExp(), '5-')
    expect(campoExp().value).toBe('00999-2026-5-0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(13)
  })
})

describe('TASK-UX-04E-FIX-02 (H-05): avisos del número de expediente', () => {
  it('un rechazo se anuncia en un nodo role=alert nuevo cada vez, aunque el motivo se repita', () => {
    render(<CampoExpediente />)
    seleccionar(campoExp(), 0, 0)
    teclear(campoExp(), 'Q')
    const primero = within(avisoDe(campoExp())).getByRole('alert')
    expect(primero).toHaveTextContent(/«Q» no es válido en el número secuencial/)
    teclear(campoExp(), 'Q')
    const segundo = within(avisoDe(campoExp())).getByRole('alert')
    expect(segundo).toHaveTextContent(/«Q» no es válido en el número secuencial/)
    expect(segundo).not.toBe(primero)
    // Sin duplicados simultáneos: un único mensaje en el campo.
    expect(screen.getAllByRole('alert')).toHaveLength(1)
  })

  it('aria-invalid refleja el valor: un rechazo sobre un número válido no lo marca inválido', () => {
    render(<CampoExpediente />)
    seleccionar(campoExp(), 8, 8)
    teclear(campoExp(), '7')
    expect(campoExp().value).toBe(COMPLETO)
    expect(screen.getByRole('alert')).toHaveTextContent(/seleccione o borre/)
    expect(campoExp()).toHaveAttribute('aria-invalid', 'false')
    expect(campoExp().getAttribute('aria-describedby')).toContain(avisoDe(campoExp()).id)
    expect(describedByExistentes(campoExp())).toBe(true)
  })

  it('aria-describedby solo enlaza nodos presentes (con error de validación, sin la ayuda oculta)', () => {
    render(<CampoExpediente inicial="00999-2026" />)
    expect(describedByExistentes(campoExp())).toBe(true)
    fireEvent.blur(campoExp())
    expect(screen.getByRole('alert')).toHaveTextContent(/incompleto: falta el incidente/)
    expect(campoExp()).toHaveAttribute('aria-invalid', 'true')
    expect(describedByExistentes(campoExp())).toBe(true)
    expect(campoExp().getAttribute('aria-describedby')).toBe(`${campoExp().id}-error`)
  })
})

describe('TASK-UX-04E-FIX-02 (H-02): EntradaIdentificador tiene un único nodo raíz', () => {
  it('el campo y su aviso están en el mismo contenedor', () => {
    const { container } = render(<Campo tipo="dni" />)
    expect(container.childElementCount).toBe(1)
    const raiz = container.firstElementChild as HTMLElement
    campo().focus()
    teclear(campo(), 'a')
    expect(container.childElementCount).toBe(1)
    expect(raiz).toContainElement(campo())
    expect(raiz).toContainElement(screen.getByRole('alert'))
  })

  describe('AsociacionesPanel: cuadrícula de criterios', () => {
    beforeEach(() => {
      vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response('[]', { status: 200 }))
    })
    afterEach(() => vi.restoreAllMocks())

    const celdas = () => {
      const boton = screen.getByRole('button', { name: /Consultar asociaciones/i })
      const grid = boton.closest('div[style*="grid"]') as HTMLElement
      return { grid, boton, hijos: Array.from(grid.children) as HTMLElement[] }
    }

    it.each([
      ['Historial por códigos internos', ['ID de Expediente', 'ID de Beneficiario']],
      ['Historial por DNI y N° de Expediente', ['Número de Expediente', 'DNI del Beneficiario']],
      ['Por ID de Asociación', ['ID de Asociación']],
    ])('modo «%s»: una celda por campo y el botón en la última, también con un aviso visible', (modo, campos) => {
      render(<AsociacionesPanel canConsult={true} canRequestRevocation={false} canConsultExpediente canConsultBeneficiario />)
      fireEvent.click(screen.getByLabelText(new RegExp(modo, 'i')))
      const comprobar = () => {
        const { hijos, boton } = celdas()
        expect(hijos).toHaveLength(campos.length + 1)
        campos.forEach((nombre, i) => {
          const entrada = screen.getByRole('textbox', { name: new RegExp(`^${nombre}`, 'i') })
          expect(hijos[i]).toContainElement(entrada)
          expect(within(hijos[i]).getAllByRole('textbox')).toHaveLength(1)
        })
        expect(hijos[hijos.length - 1]).toContainElement(boton)
      }
      comprobar()
      // Un aviso en cada campo de identificador: sigue en la celda de su campo, sin crear celdas nuevas.
      for (const nombre of campos.filter((c) => c !== 'Número de Expediente')) {
        const entrada = screen.getByRole('textbox', { name: new RegExp(`^${nombre}`, 'i') }) as HTMLInputElement
        entrada.focus()
        teclear(entrada, nombre.startsWith('DNI') ? 'x' : '1.')
        const alerta = within(avisoDe(entrada)).getByRole('alert')
        expect(entrada.closest('div[style*="grid"] > *')).toContainElement(alerta)
      }
      comprobar()
    })
  })
})

describe('TASK-UX-04E-FIX-02 (H-03): DNI — letras y símbolos se rechazan, nunca se retiran en silencio', () => {
  it.each([
    ['12345678', '12345678'],
    ['1234 5678', '12345678'],
    ['1234-5678', '12345678'],
    ['1234.5678', '12345678'],
  ])('«%s» se acepta y se normaliza a «%s»', (pegado, esperado) => {
    expect(editarDni('', pegado, pegado.length)).toMatchObject({ valor: esperado, rechazada: false })
    expect(esDniValido(esperado)).toBe(true)
  })

  it.each([
    ['12345678ABC', /contiene «A»/],
    ['12a45678', /contiene «a»/],
    ['1234@678', /contiene «@»/],
    ['+51 12345678', /contiene «\+»/],
    ['DNI 12345678', /contiene «D»/],
    ['123456789', /dejaría 9/],
    ['12345678-9', /dejaría 9/],
  ])('«%s» se rechaza entero, con aviso y sin truncar', (pegado, motivo) => {
    const r = editarDni('', pegado, pegado.length)
    expect(r).toMatchObject({ valor: '', rechazada: true })
    expect(r.aviso).toMatch(motivo)
  })

  it('una selección parcial sigue calculando bien los dígitos restantes; un símbolo la rechaza y la conserva', () => {
    expect(editarDni('12345678', '12987678', 5, { inicio: 2, fin: 6 })).toMatchObject({ valor: '12987678', rechazada: false })
    expect(editarDni('12345678', '1298 7678', 7, { inicio: 2, fin: 6 })).toMatchObject({ valor: '12987678', rechazada: false })
    expect(editarDni('12345678', '12a78', 3, { inicio: 2, fin: 6 })).toEqual(
      expect.objectContaining({ valor: '12345678', rechazada: true, seleccionInicio: 2, seleccionFin: 6 })
    )
  })

  it('en el campo: pegar «12345678ABC» no cambia el valor, avisa y no marca inválido un valor válido', () => {
    render(<Campo tipo="dni" inicial="87654321" />)
    seleccionar(campo(), 0, 8)
    pegar(campo(), '12345678ABC')
    expect(campo().value).toBe('87654321')
    expect(campo().selectionStart).toBe(0)
    expect(campo().selectionEnd).toBe(8)
    expect(within(avisoDe(campo())).getByRole('alert')).toHaveTextContent(/contiene «A»/)
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
    seleccionar(campo(), 0, 8)
    pegar(campo(), '1234-5678')
    expect(campo().value).toBe('12345678')
    expect(avisoDe(campo())).toBeEmptyDOMElement()
  })
})

describe('TASK-UX-04E-FIX-02: accesibilidad de EntradaIdentificador', () => {
  it('un DNI válido sigue con aria-invalid=false tras rechazar un noveno dígito; el aviso se describe', () => {
    render(<Campo tipo="dni" inicial="12345678" />)
    seleccionar(campo(), 8, 8)
    teclear(campo(), '9')
    expect(campo().value).toBe('12345678')
    expect(within(avisoDe(campo())).getByRole('alert')).toHaveTextContent(/dejaría 9/)
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
    expect(campo().getAttribute('aria-describedby')).toContain(avisoDe(campo()).id)
    expect(describedByExistentes(campo())).toBe(true)
  })

  it('con error y ayuda, aria-describedby enlaza solo el nodo visible', () => {
    const { rerender } = render(<Campo tipo="dni" helperText="Ocho dígitos" />)
    expect(campo().getAttribute('aria-describedby')).toBe(`${campo().id}-helper`)
    expect(describedByExistentes(campo())).toBe(true)
    rerender(<Campo tipo="dni" helperText="Ocho dígitos" error="El DNI es obligatorio." />)
    expect(campo().getAttribute('aria-describedby')).toBe(`${campo().id}-error`)
    expect(campo()).toHaveAttribute('aria-invalid', 'true')
    expect(describedByExistentes(campo())).toBe(true)
  })

  it('el contenedor del aviso no es una región viva contradictoria; el aviso es role=alert', () => {
    render(<Campo tipo="id-interno" />)
    expect(avisoDe(campo())).not.toHaveAttribute('role')
    expect(avisoDe(campo())).not.toHaveAttribute('aria-live')
    campo().focus()
    teclear(campo(), 'x')
    expect(within(avisoDe(campo())).getByRole('alert')).toHaveTextContent(MENSAJE_ID_INTERNO_INVALIDO)
  })
})

const makeJwt = (payload: Record<string, unknown>) => {
  const b64 = (obj: Record<string, unknown>) =>
    btoa(JSON.stringify(obj)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '')
  return `${b64({ alg: 'HS256', typ: 'JWT' })}.${b64(payload)}.sig`
}

describe('TASK-UX-04E-FIX-02 (H-04): AltaDepositoPanel — un solo mensaje para el ID de beneficiario', () => {
  beforeEach(() => {
    sessionStorage.setItem(
      AUTH_TOKEN_STORAGE_KEY,
      makeJwt({
        sub: '11111111-1111-4111-8111-111111111111',
        username: 'jperez',
        roles: ['PERSONAL_JUDICIAL'],
        authorities: ['DEPOSITO_REGISTRAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })
    )
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response('[]', { status: 200 }))
  })
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  const montar = () => {
    render(
      <AltaDepositoPanel canRegister={true} canConsultExpediente={true} canConsultBeneficiario={true} canConsultAsociaciones={true} />
    )
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[1])
    return screen.getByRole('textbox', { name: /^ID de Beneficiario/i }) as HTMLInputElement
  }
  /** Mensajes (y anuncios) asociados al campo: los nodos role=alert dentro de su contenedor. */
  const alertasDelCampo = (input: HTMLInputElement) => within(input.closest('div[style*="flex: 1"]') as HTMLElement).queryAllByRole('alert')

  it('escribir «1.» muestra y anuncia un único mensaje; corregirlo lo retira; el envío sigue informando', () => {
    const id = montar()
    id.focus()
    teclear(id, '1.')
    expect(id).toHaveValue('1.')
    const alertas = alertasDelCampo(id)
    expect(alertas).toHaveLength(1)
    expect(alertas[0]).toHaveTextContent(MENSAJE_ID_INTERNO_INVALIDO)
    expect(document.getElementById(`${id.id}-error`)).toBeNull()
    expect(id).toHaveAttribute('aria-invalid', 'true')
    expect(describedByExistentes(id)).toBe(true)

    // Intento de envío: el campo sigue con un único mensaje; los demás campos muestran sus errores.
    fireEvent.submit(id.closest('form') as HTMLFormElement)
    expect(alertasDelCampo(id)).toHaveLength(1)
    expect(screen.getByText('El número de expediente es obligatorio.')).toBeInTheDocument()
    expect(screen.getByTestId('alta-deposito-pendientes')).toHaveTextContent(/beneficiario y asociación verificados/)

    // Corregido el formato, el aviso desaparece y queda el error del formulario, distinto y relevante.
    seleccionar(id, 1, 2)
    borrar(id, 'Delete')
    expect(id).toHaveValue('1')
    expect(avisoDe(id)).toBeEmptyDOMElement()
    const restantes = alertasDelCampo(id)
    expect(restantes).toHaveLength(1)
    expect(restantes[0]).toHaveTextContent(/Debe comprobar que el beneficiario existe/)
    expect(id).toHaveAttribute('aria-invalid', 'true')
    expect(describedByExistentes(id)).toBe(true)
  })
})

// ---------------------------------------------------------------------------------------------------------------
// TASK-UX-04E-FIX-03: M-01, B-01 y B-02 (auditoría de FIX-02).
// ---------------------------------------------------------------------------------------------------------------
describe('TASK-UX-04E-FIX-03 (M-01): reescribir «separador + segmento» borrado recupera el número', () => {
  it.each([
    ['-2026', 5, 10, '00999--0-0501-JR-CI-01'],
    ['-2026-0', 5, 12, '00999---0501-JR-CI-01'],
    ['-0501', 12, 17, '00999-2026-0--JR-CI-01'],
  ])('utilidad: borrar «%s» con Supr y con Retroceso y reescribirlo tal cual', (texto, inicio, fin, trasBorrar) => {
    expect(COMPLETO.slice(inicio, fin)).toBe(texto)
    for (const suprimir of [true, false]) {
      const borrado = borrarRango({ v: COMPLETO, s: fin, e: fin }, inicio, fin, suprimir)
      expect(borrado).toEqual({ v: trasBorrar, s: inicio + 1, e: inicio + 1 })
      const { st, rechazos } = escribir(borrado, texto)
      expect(rechazos).toEqual([])
      expect(st).toEqual({ v: COMPLETO, s: fin, e: fin })
    }
  })

  it('el separador tecleado en un hueco deja el cursor en el hueco (no salta al segmento siguiente)', () => {
    const r = editarNumeroExpediente('00999--0-0501-JR-CI-01', '00999---0-0501-JR-CI-01', 7)
    expect(r).toEqual({ valor: '00999--0-0501-JR-CI-01', seleccionInicio: 6, seleccionFin: 6, rechazada: false })
    // Fuera de un hueco se conserva el comportamiento previo: junto a un guion existente, el cursor lo salta.
    expect(editarNumeroExpediente(COMPLETO, '00999--2026-0-0501-JR-CI-01', 6)).toMatchObject({
      valor: COMPLETO,
      seleccionInicio: 6,
      rechazada: false,
    })
    expect(editarNumeroExpediente(COMPLETO, '00999--2026-0-0501-JR-CI-01', 7)).toMatchObject({
      valor: COMPLETO,
      seleccionInicio: 6,
      rechazada: false,
    })
  })

  it('exhaustivo: borrar cualquier rango (Supr o Retroceso) y reescribir lo borrado devuelve el número exacto', () => {
    const fallos: string[] = []
    for (let i = 0; i < COMPLETO.length; i += 1) {
      for (let j = i + 1; j <= COMPLETO.length; j += 1) {
        for (const suprimir of [true, false]) {
          const borrado = borrarRango({ v: COMPLETO, s: j, e: j }, i, j, suprimir)
          // Ningún estado intermedio es un número válido con contenido distinto del que quedó.
          const normalizado = normalizarNumeroExpediente(borrado.v)
          if (normalizado && normalizado.replace(/-/g, '') !== (COMPLETO.slice(0, i) + COMPLETO.slice(j)).replace(/-/g, '')) {
            fallos.push(`válido distinto tras borrar [${i},${j}): ${normalizado}`)
          }
          const { st } = escribir(borrado, COMPLETO.slice(i, j))
          if (st.v !== COMPLETO) fallos.push(`[${i},${j}) ${suprimir ? 'Supr' : 'Retroceso'} -> ${st.v}`)
        }
      }
    }
    expect(fallos).toEqual([])
  })

  it.each(['Delete', 'Backspace'] as const)('en el campo: seleccionar «-2026», %s y teclear «-2026»', (tecla) => {
    render(<CampoExpediente />)
    seleccionar(campoExp(), 5, 10)
    borrar(campoExp(), tecla)
    expect(campoExp().value).toBe('00999--0-0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(6)
    expect(campoExp().selectionEnd).toBe(6)
    teclear(campoExp(), '-')
    expect(campoExp().value).toBe('00999--0-0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(6)
    teclear(campoExp(), '2026')
    expect(campoExp().value).toBe(COMPLETO)
    expect(campoExp().selectionStart).toBe(10)
    expect(campoExp().selectionEnd).toBe(10)
    expect(screen.queryByRole('alert')).toBeNull()
    expect(campoExp()).toHaveAttribute('aria-invalid', 'false')
  })

  it('en el campo: seleccionar «-2026-0», Supr y teclear «-2026-0»', () => {
    render(<CampoExpediente />)
    seleccionar(campoExp(), 5, 12)
    borrar(campoExp(), 'Delete')
    expect(campoExp().value).toBe('00999---0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(6)
    teclear(campoExp(), '-2026-0')
    expect(campoExp().value).toBe(COMPLETO)
    expect(campoExp().selectionStart).toBe(12)
    expect(screen.queryByRole('alert')).toBeNull()
  })
})

describe('TASK-UX-04E-FIX-03 (B-01): el mensaje del hueco indica la acción que lo resuelve', () => {
  it('texto exacto en la máscara, sin proponer borrar un separador', () => {
    expect(MENSAJE_HUECO_SEGMENTO).toBe('Escriba el segmento que falta.')
    const motivo = aplicarMascaraExpediente('00999--0-0501-JR-CI-01').motivo
    expect(motivo).toBe('Falta el año (4 dígitos): hay dos separadores seguidos. Escriba el segmento que falta.')
    expect(motivo).not.toMatch(/borre/)
  })

  it('en el campo aparece en el estado de hueco y desaparece al completar el segmento', () => {
    render(<CampoExpediente />)
    seleccionar(campoExp(), 6, 10)
    borrar(campoExp(), 'Delete')
    expect(campoExp().value).toBe('00999--0-0501-JR-CI-01')
    expect(screen.getByRole('alert')).toHaveTextContent('Escriba el segmento que falta.')
    expect(campoExp()).toHaveAttribute('aria-invalid', 'true')
    teclear(campoExp(), '2026')
    expect(campoExp().value).toBe(COMPLETO)
    expect(screen.queryByRole('alert')).toBeNull()
    expect(screen.queryByText(/Escriba el segmento que falta/)).toBeNull()
  })
})

describe('TASK-UX-04E-FIX-03 (B-02): «Separar segmento» en un hueco no mueve el cursor', () => {
  const separar = () => fireEvent.click(screen.getByRole('button', { name: /Separar segmento/i }))

  it('hueco inicial: valor y cursor intactos; después se escribe el secuencial', () => {
    render(<CampoExpediente />)
    seleccionar(campoExp(), 0, 6)
    borrar(campoExp(), 'Delete')
    expect(campoExp().value).toBe('-2026-0-0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(0)
    separar()
    expect(campoExp().value).toBe('-2026-0-0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(0)
    expect(campoExp().selectionEnd).toBe(0)
    teclear(campoExp(), '00347')
    expect(campoExp().value).toBe('00347-2026-0-0501-JR-CI-01')
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('utilidad: huecos inicial e intermedio no cambian; fuera de un hueco el comportamiento es el previo', () => {
    expect(separarSegmentoExpediente('-2026-0-0501-JR-CI-01', 0)).toEqual({
      valor: '-2026-0-0501-JR-CI-01',
      seleccionInicio: 0,
      seleccionFin: 0,
      rechazada: false,
    })
    expect(separarSegmentoExpediente('00999--0-0501-JR-CI-01', 6)).toMatchObject({ valor: '00999--0-0501-JR-CI-01', seleccionInicio: 6 })
    // Fuera de un hueco: salta el guion junto al cursor, inserta uno al final de un segmento o indica dónde separar.
    expect(separarSegmentoExpediente(COMPLETO, 5)).toMatchObject({ valor: COMPLETO, seleccionInicio: 6, rechazada: false })
    expect(separarSegmentoExpediente('-2026-0-0501-JR-CI-01', 1)).toMatchObject({ seleccionInicio: 1, rechazada: false })
    expect(separarSegmentoExpediente('00347', 5)).toMatchObject({ valor: '00347-', seleccionInicio: 6, rechazada: false })
    expect(separarSegmentoExpediente('003472026', 5)).toMatchObject({ valor: '00347-2026', seleccionInicio: 6, rechazada: false })
    expect(separarSegmentoExpediente('003472026', 9)).toMatchObject({ valor: '003472026', rechazada: true })
  })

  it('en el campo, fuera de un hueco, el botón conserva su comportamiento', () => {
    render(<CampoExpediente inicial="00347" />)
    seleccionar(campoExp(), 5, 5)
    separar()
    expect(campoExp().value).toBe('00347-')
    expect(campoExp().selectionStart).toBe(6)
  })
})
