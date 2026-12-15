import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import {
  detectarEdicion,
  editarDni,
  editarIdInterno,
  MENSAJE_DNI_SOLO_DIGITOS,
  MENSAJE_ID_INTERNO_INVALIDO,
} from '../utils/entradaFiltrada'
import { EntradaIdentificador, type TipoIdentificador } from '../components/common/EntradaIdentificador'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { judicialService } from '../services/judicial.service'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'
import { esDniValido, parsePositiveId } from '../utils/identificadores'
import type { AsociacionBeneficiario } from '../types/expediente.types'

/** Contenedor del aviso del campo (TASK-UX-04E-FIX-02: el aviso es un `role="alert"` dentro de `#<id>-aviso`). */
const avisoDe = (input: HTMLElement) => document.getElementById(`${input.id}-aviso`) as HTMLElement

/**
 * TASK-UX-04E: regresión de los campos de DNI e IDs internos.
 * Causa raíz del DNI: `maxLength={8}` nativo truncaba el texto crudo ANTES de quitar los separadores
 * (`1234 5678` → `1234 567` → `1234567`). Las pruebas simulan el texto que entrega el navegador sin ese límite.
 */

/** Simula una edición nativa: deja `valor` en el campo con el cursor en `cursor` y dispara el evento. */
const editar = (input: HTMLInputElement, valor: string, cursor = valor.length) => {
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!
  setter.call(input, valor)
  input.setSelectionRange(cursor, cursor)
  input.dispatchEvent(new Event('input', { bubbles: true }))
}

/** Simula pegar (o escribir) `texto` sobre la selección actual del campo. */
const pegar = (input: HTMLInputElement, texto: string, inicio?: number, fin?: number) => {
  const desde = inicio ?? input.selectionStart ?? input.value.length
  const hasta = fin ?? (inicio !== undefined ? inicio : (input.selectionEnd ?? desde))
  editar(input, input.value.slice(0, desde) + texto + input.value.slice(hasta), desde + texto.length)
}

describe('TASK-UX-04E: detección de la edición', () => {
  it('identifica inserción, reemplazo de selección y borrado', () => {
    expect(detectarEdicion('1234', '12a34', 3)).toEqual({ inicio: 2, eliminado: '', insertado: 'a' })
    expect(detectarEdicion('12345678', '129978', 4)).toEqual({ inicio: 2, eliminado: '3456', insertado: '99' })
    expect(detectarEdicion('1234', '134', 1)).toEqual({ inicio: 1, eliminado: '2', insertado: '' })
    // Caracteres repetidos: el cursor decide dónde se insertó.
    expect(detectarEdicion('11', '111', 1)).toEqual({ inicio: 0, eliminado: '', insertado: '1' })
  })
})

describe('TASK-UX-04E: DNI — normaliza primero y limita después', () => {
  it.each([
    ['12345678', '12345678'],
    ['1234 5678', '12345678'],
    ['12 345 678', '12345678'],
    ['12-345-678', '12345678'],
    ['1234.5678', '12345678'],
    [' 12.345.678 ', '12345678'],
  ])('pegar «%s» en el campo vacío deja «%s» sin perder dígitos válidos', (pegado, esperado) => {
    expect(editarDni('', pegado, pegado.length)).toMatchObject({ valor: esperado, rechazada: false })
  })

  // TASK-UX-04E-FIX-02 (H-03): estas filas antes esperaban que las letras y símbolos se retiraran en silencio
  // («12345678ABC» → «12345678», «1234@678» → «1234678»). La política nueva solo retira espacio, punto y guion.
  it.each(['12345678ABC', '1234@678'])('pegar «%s» (letras o símbolos) se rechaza entero, con aviso', (pegado) => {
    expect(editarDni('', pegado, pegado.length)).toMatchObject({ valor: '', rechazada: true, aviso: expect.any(String) })
  })

  it('una entrada incompleta no se convierte en un DNI válido', () => {
    const r = editarDni('', '1234.678', 8)
    expect(r.valor).toBe('1234678')
    expect(esDniValido(r.valor)).toBe(false)
  })

  // TASK-UX-04E-FIX-01 (H2): antes estas entradas se truncaban a «12345678», un DNI aparentemente válido.
  it.each(['123456789', '1234567890123', '10456789012'])('pegar «%s» (más de 8 dígitos) se rechaza entero', (pegado) => {
    expect(editarDni('', pegado, pegado.length)).toMatchObject({ valor: '', rechazada: true })
  })

  it('letras y símbolos se bloquean sin mover el cursor', () => {
    expect(editarDni('1234', '12a34', 3)).toEqual({
      valor: '1234',
      seleccionInicio: 2,
      seleccionFin: 2,
      rechazada: true,
      aviso: MENSAJE_DNI_SOLO_DIGITOS,
    })
    expect(editarDni('1234', '1234-', 5)).toMatchObject({ valor: '1234', rechazada: true })
  })

  it('edición intermedia: un noveno dígito en medio de un DNI completo se rechaza sin perder el último', () => {
    expect(editarDni('12345678', '123495678', 5)).toMatchObject({ valor: '12345678', rechazada: true, seleccionInicio: 4 })
  })

  it('edición intermedia con espacio disponible: inserta en el cursor', () => {
    expect(editarDni('1234567', '12394567', 4)).toEqual({ valor: '12394567', seleccionInicio: 4, seleccionFin: 4, rechazada: false })
  })

  it('reemplazo de una selección con texto pegado con separadores', () => {
    // «3456» seleccionado y reemplazado por «9-8 7.6».
    expect(editarDni('12345678', '129-8 7.678', 9)).toEqual({ valor: '12987678', seleccionInicio: 6, seleccionFin: 6, rechazada: false })
  })

  it('reemplazo de todo el valor con más de 8 dígitos se rechaza y conserva el valor anterior (FIX-01, H2)', () => {
    expect(editarDni('11111111', '123456789', 9, { inicio: 0, fin: 8 })).toMatchObject({
      valor: '11111111',
      rechazada: true,
      seleccionInicio: 0,
      seleccionFin: 8,
    })
  })

  it('borrado con Retroceso y Suprimir', () => {
    expect(editarDni('12345678', '1234678', 4)).toMatchObject({ valor: '1234678', seleccionInicio: 4 })
    expect(editarDni('12345678', '1235678', 3)).toMatchObject({ valor: '1235678', seleccionInicio: 3 })
  })
})

describe('TASK-UX-04E: ID interno — nunca se transforma en otro ID', () => {
  // TASK-UX-04E-FIX-01 (H1): quitar caracteres tecla a tecla convertía «1.5» en «15»; ahora lo escrito se conserva
  // tal cual, con aviso, y la validación al enviar lo rechaza.
  it.each(['abc', '-1', '1.5', '1,5', '1e3', '+1', '1 2'])(
    'conserva «%s» tal cual, avisa y no es un ID válido',
    (entrada) => {
      const r = editarIdInterno('', entrada, entrada.length)
      expect(r).toMatchObject({ valor: entrada.trim(), rechazada: false, aviso: MENSAJE_ID_INTERNO_INVALIDO })
      expect(parsePositiveId(r.valor)).toBeNull()
    }
  )

  it('no convierte -1 ni 1.5 en 1 aunque el campo ya tenga dígitos', () => {
    expect(editarIdInterno('1', '-1', 1)).toMatchObject({ valor: '-1', aviso: MENSAJE_ID_INTERNO_INVALIDO })
    expect(editarIdInterno('1', '1.5', 3)).toMatchObject({ valor: '1.5', aviso: MENSAJE_ID_INTERNO_INVALIDO })
    expect(parsePositiveId('-1')).toBeNull()
    expect(parsePositiveId('1.5')).toBeNull()
  })

  it('normaliza los espacios externos del texto pegado', () => {
    expect(editarIdInterno('', ' 1', 2)).toMatchObject({ valor: '1', rechazada: false })
    expect(editarIdInterno('', '  42  ', 6)).toMatchObject({ valor: '42', rechazada: false, seleccionInicio: 2 })
  })

  it('acepta dígitos al escribir y en medio, con el cursor tras lo insertado', () => {
    expect(editarIdInterno('15', '125', 2)).toEqual({ valor: '125', seleccionInicio: 2, seleccionFin: 2, rechazada: false })
  })

  it('cero y valores excesivamente grandes son dígitos: se admiten al escribir y se rechazan al validar', () => {
    expect(editarIdInterno('', '0', 1).valor).toBe('0')
    expect(parsePositiveId('0')).toBeNull()
    const grande = '9007199254740992'
    expect(editarIdInterno('', grande, grande.length).valor).toBe(grande)
    expect(parsePositiveId(grande)).toBeNull()
    expect(parsePositiveId(editarIdInterno('', ' 1', 2).valor)).toBe(1)
  })
})

const Campo: React.FC<{ tipo: TipoIdentificador; inicial?: string }> = ({ tipo, inicial = '' }) => {
  const [valor, setValor] = useState(inicial)
  return <EntradaIdentificador tipo={tipo} label="Campo" value={valor} onValorChange={setValor} />
}

const campo = () => screen.getByRole('textbox', { name: 'Campo' }) as HTMLInputElement

describe('TASK-UX-04E: componente EntradaIdentificador', () => {
  it('DNI: no usa maxLength nativo (causa raíz) y conserva todos los dígitos pegados', () => {
    render(<Campo tipo="dni" />)
    expect(campo()).not.toHaveAttribute('maxlength')
    expect(campo()).toHaveAttribute('inputmode', 'numeric')
    campo().focus()
    pegar(campo(), '12-345-678')
    expect(campo().value).toBe('12345678')
    expect(campo().selectionStart).toBe(8)
  })

  it('DNI: letra en medio se bloquea y el cursor no salta al final', () => {
    render(<Campo tipo="dni" inicial="1234" />)
    campo().focus()
    editar(campo(), '12a34', 3)
    expect(campo().value).toBe('1234')
    expect(campo().selectionStart).toBe(2)
    // La siguiente pulsación se inserta donde estaba el cursor, sin pérdidas.
    pegar(campo(), '9')
    expect(campo().value).toBe('12934')
    expect(campo().selectionStart).toBe(3)
  })

  it('DNI: eventos sucesivos de escritura con separadores no pierden dígitos', () => {
    render(<Campo tipo="dni" />)
    campo().focus()
    for (const c of '12 345 678') pegar(campo(), c)
    expect(campo().value).toBe('12345678')
    pegar(campo(), '9')
    expect(campo().value).toBe('12345678')
  })

  it('DNI: selección y reemplazo', () => {
    render(<Campo tipo="dni" inicial="12345678" />)
    campo().focus()
    pegar(campo(), '00', 2, 6)
    expect(campo().value).toBe('120078')
    expect(campo().selectionStart).toBe(4)
  })

  it('ID interno: lo pegado se conserva y se marca inválido; dígitos con espacios externos son válidos (FIX-01)', () => {
    render(<Campo tipo="id-interno" />)
    campo().focus()
    pegar(campo(), 'abc')
    expect(campo().value).toBe('abc')
    expect(campo()).toHaveAttribute('aria-invalid', 'true')
    expect(avisoDe(campo())).toHaveTextContent(MENSAJE_ID_INTERNO_INVALIDO)
    pegar(campo(), '-1', 0, 3)
    expect(campo().value).toBe('-1')
    pegar(campo(), ' 12 ', 0, 2)
    expect(campo().value).toBe('12')
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
    expect(avisoDe(campo())).toBeEmptyDOMElement()
    pegar(campo(), '.')
    expect(campo().value).toBe('12.')
    expect(campo().selectionStart).toBe(3)
  })
})

function makeJwt(payload: Record<string, unknown>): string {
  const b64 = (obj: Record<string, unknown>) =>
    btoa(JSON.stringify(obj)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '')
  return `${b64({ alg: 'HS256', typ: 'JWT' })}.${b64(payload)}.sig`
}

const asociacion1: AsociacionBeneficiario = {
  idRelacion: 1,
  idBeneficiario: 12,
  idExpediente: 20,
  relacionExpediente: 'BENEFICIARIO_DIRECTO',
  fechaInicio: '2026-10-01T10:00:00Z',
  fechaFin: null,
  estadoAsociacion: 'ACTIVO',
  autorizado: true,
  motivoDesvinculacion: null,
  creadoEn: '2026-10-01T10:00:00Z',
  idUsuarioRegistra: '11111111-1111-4111-8111-111111111111',
  idUsuarioRevoca: null,
  idSolicitudRevocacion: null,
}

describe('TASK-UX-04E: consumidor AsociacionesPanel (identificadores)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
    sessionStorage.setItem(
      AUTH_TOKEN_STORAGE_KEY,
      makeJwt({
        sub: '11111111-1111-4111-8111-111111111111',
        username: 'jperez',
        roles: ['PERSONAL_JUDICIAL'],
        authorities: ['ASOCIACION_CONSULTAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })
    )
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response('[]', { status: 200 }))
  })
  afterEach(() => vi.restoreAllMocks())

  it('ID de Asociación: abc, -1 y 1.5 se conservan y no se consultan; « 1» recupera la asociación #1', async () => {
    const spy = vi.spyOn(judicialService, 'getAsociacion').mockResolvedValue(asociacion1)
    render(<AsociacionesPanel canConsult={true} canRequestRevocation={false} />)
    fireEvent.click(screen.getByLabelText(/Por ID de Asociación/i))
    const input = screen.getByRole('textbox', { name: /ID de Asociación/i }) as HTMLInputElement
    input.focus()
    for (const invalido of ['abc', '-1', '1.5']) {
      pegar(input, invalido, 0, input.value.length)
      expect(input.value).toBe(invalido)
      fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
      expect(screen.getByText(/Ingrese un ID de asociación entero positivo/i)).toBeInTheDocument()
    }
    expect(spy).not.toHaveBeenCalled()
    pegar(input, ' 1', 0, input.value.length)
    expect(input.value).toBe('1')
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    expect(await screen.findByRole('rowheader', { name: '#1' })).toBeInTheDocument()
    expect(spy).toHaveBeenCalledWith(1, expect.anything())
  })

  it('ID de Expediente: cero y valores fuera de rango siguen rechazándose al consultar', () => {
    const spy = vi.spyOn(judicialService, 'getAsociacionesByExpediente')
    render(<AsociacionesPanel canConsult={true} canRequestRevocation={false} />)
    const input = screen.getByRole('textbox', { name: /ID de Expediente/i }) as HTMLInputElement
    for (const invalido of ['0', '9007199254740992']) {
      fireEvent.change(input, { target: { value: invalido } })
      expect(input.value).toBe(invalido)
      fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
      expect(screen.getByText(/Ingrese un ID de expediente entero positivo/i)).toBeInTheDocument()
    }
    expect(spy).not.toHaveBeenCalled()
  })

  it('Historial: ID de Beneficiario e ID de Expediente marcan letras y símbolos sin alterarlos', () => {
    render(<AsociacionesPanel canConsult={true} canRequestRevocation={false} />)
    fireEvent.click(screen.getByLabelText(/Historial por códigos internos/i))
    for (const nombre of [/ID de Beneficiario/i, /ID de Expediente/i]) {
      const input = screen.getByRole('textbox', { name: nombre }) as HTMLInputElement
      input.focus()
      pegar(input, '2x')
      expect(input.value).toBe('2x')
      expect(input).toHaveAttribute('aria-invalid', 'true')
      pegar(input, '2', 0, input.value.length)
      expect(input.value).toBe('2')
      expect(input).toHaveAttribute('aria-invalid', 'false')
    }
  })

  it('DNI del Beneficiario: pegar con espacios, guiones o puntos conserva los 8 dígitos', () => {
    render(
      <AsociacionesPanel canConsult={true} canRequestRevocation={false} canConsultExpediente canConsultBeneficiario />
    )
    fireEvent.click(screen.getByLabelText(/Historial por DNI y N° de Expediente/i))
    const input = screen.getByRole('textbox', { name: /DNI del Beneficiario/i }) as HTMLInputElement
    expect(input).not.toHaveAttribute('maxlength')
    input.focus()
    for (const pegado of ['1234 5678', '12 345 678', '12-345-678', '1234.5678']) {
      pegar(input, pegado, 0, input.value.length)
      expect(input.value).toBe('12345678')
    }
    // FIX-01 (H2): nueve dígitos no se truncan; el campo conserva el DNI anterior y lo explica.
    pegar(input, '123456789', 0, input.value.length)
    expect(input.value).toBe('12345678')
    expect(avisoDe(input)).toHaveTextContent(/exactamente 8 dígitos y lo ingresado dejaría 9/)
  })
})

describe('TASK-UX-04E: consumidor BeneficiariosPanel (DNI e IDs)', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('registro y búsqueda por DNI conservan los dígitos de un texto pegado con separadores', () => {
    render(<BeneficiariosPanel canRegister={true} canConsultBeneficiario={true} canConsultExpediente={true} />)
    const registro = screen.getByLabelText(/DNI \(8 dígitos\)/i) as HTMLInputElement
    const busqueda = screen.getByRole('textbox', { name: /Buscar Beneficiario por DNI/i }) as HTMLInputElement
    for (const input of [registro, busqueda]) {
      expect(input).not.toHaveAttribute('maxlength')
      input.focus()
      pegar(input, '12-345-678')
      expect(input.value).toBe('12345678')
    }
  })

  it('ID de Beneficiario para asociar conserva negativos y decimales como inválidos (FIX-01)', () => {
    render(<BeneficiariosPanel canRegister={true} canConsultBeneficiario={true} canConsultExpediente={true} />)
    const ben = screen.getByRole('textbox', { name: /^ID de Beneficiario/i }) as HTMLInputElement
    ben.focus()
    pegar(ben, '-3')
    expect(ben.value).toBe('-3')
    expect(ben).toHaveAttribute('aria-invalid', 'true')
    pegar(ben, '3', 0, ben.value.length)
    expect(ben.value).toBe('3')
  })
})
