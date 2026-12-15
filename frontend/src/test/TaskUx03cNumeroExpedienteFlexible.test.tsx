import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import {
  NUMERO_EXPEDIENTE_REGEX,
  aplicarMascaraExpediente,
  descomponerNumeroExpediente,
  errorNumeroExpediente,
  interpretarNumeroExpediente,
  normalizarNumeroExpediente,
  posicionCursorTrasMascara,
} from '../utils/numeroExpediente'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'

/**
 * TASK-UX-03C (D6): el número de expediente sigue las reglas reales de `ExpedienteValidator` (judicial-service):
 * secuencial 4–6 dígitos, año 4, incidente 1–2, distrito 2–6 alfanumérico, órgano 1–5 letras,
 * especialidad 1–5 letras y juzgado 1–3 dígitos.
 */

/** Copia literal de `ExpedienteValidator.EXPEDIENTE_PATTERN` (Java), aplicada tras `normalizar` (mayúsculas). */
const PATRON_BACKEND =
  /^([0-9]{4,6})-([0-9]{4})-([0-9]{1,2})-([0-9A-Za-z]{2,6})-([A-Za-z]{1,5})-([A-Za-z]{1,5})-([0-9]{1,3})$/

describe('TASK-UX-03C (D6): reglas de segmentos equivalentes al backend', () => {
  it.each([
    ['00999-2026-0-0501-JR-CI-01', 'formato canónico'],
    ['0347-2024-0-1501-JR-FA-01', 'secuencial de 4 dígitos'],
    ['003470-2024-0-1501-JR-FA-01', 'secuencial de 6 dígitos'],
    ['00347-2024-12-1501-JR-FA-01', 'incidente de 2 dígitos'],
    ['00347-2024-0-AYAC-JR-FA-01', 'distrito alfanumérico'],
    ['00347-2024-0-15-JR-FA-01', 'distrito de 2 caracteres'],
    ['00347-2024-0-1501-JPL-FA-01', 'órgano de 3 letras'],
    ['00347-2024-0-1501-J-F-01', 'órgano y especialidad de 1 letra'],
    ['00347-2024-0-1501-JR-FAMIL-01', 'especialidad de 5 letras'],
    ['00347-2024-0-1501-JR-FA-1', 'juzgado de 1 dígito'],
    ['00347-2024-0-1501-JR-FA-123', 'juzgado de 3 dígitos'],
  ])('acepta %s (%s), igual que el backend', (numero) => {
    const resultado = interpretarNumeroExpediente(numero)
    expect(resultado).toMatchObject({ valor: numero, estado: 'completo' })
    expect(PATRON_BACKEND.test(resultado.valor)).toBe(true)
    expect(normalizarNumeroExpediente(numero)).toBe(numero)
  })

  it.each([
    ['000-2024-0-1501-JR-FA-01', 0, /número secuencial .* está incompleto/],
    ['0000347-2024-0-1501-JR-FA-01', 0, /número secuencial .* admite como máximo 6/],
    ['00347-202-0-1501-JR-FA-01', 1, /año .* está incompleto/],
    ['00347-2024-123-1501-JR-FA-01', 2, /incidente .* admite como máximo 2/],
    ['00347-2024-0-1-JR-FA-01', 3, /distrito judicial .* está incompleto/],
    ['00347-2024-0-1501-JR1-FA-01', 4, /«1» no es válido en el tipo de órgano/],
    ['00347-2024-0-1501-JR-FAMILI-01', 5, /especialidad .* admite como máximo 5/],
    ['00347-2024-0-1501-JR-FA-1234', 6, /juzgado .* admite como máximo 3/],
    ['00347-2024-0-1501-JR-FA-01-9', 6, /más segmentos de los permitidos/],
    ['EXP-2026-0001', 0, /«E» no es válido en el número secuencial/],
  ])('rechaza %s señalando el segmento verdadero (%i)', (numero, indice, motivo) => {
    const resultado = interpretarNumeroExpediente(numero)
    expect(resultado.estado).toBe('invalido')
    expect(resultado.indiceError).toBe(indice)
    expect(resultado.motivo).toMatch(motivo)
    expect(PATRON_BACKEND.test(numero.toUpperCase())).toBe(false)
    expect(normalizarNumeroExpediente(numero)).toBeNull()
  })

  it('el patrón del frontend coincide con el del backend sobre valores en mayúsculas', () => {
    for (const n of ['00999-2026-0-0501-JR-CI-01', '0347-2024-12-AY01-JPL-FAMIL-123', '1234-2026-1-AB-J-C-1']) {
      expect(NUMERO_EXPEDIENTE_REGEX.test(n)).toBe(PATRON_BACKEND.test(n))
    }
    for (const n of ['123-2026-0-0501-JR-CI-01', '00999-26-0-0501-JR-CI-01', '00999-2026-0-0501-J1-CI-01']) {
      expect(NUMERO_EXPEDIENTE_REGEX.test(n)).toBe(false)
      expect(PATRON_BACKEND.test(n)).toBe(false)
    }
  })

  it('no elimina guiones ni redistribuye los caracteres entre segmentos', () => {
    // Antes, «0347-2024-…» se reagrupaba como «03472-0240-…». Ahora se conserva exactamente.
    expect(aplicarMascaraExpediente('0347-2024-0-1501-JR-FA-01').valor).toBe('0347-2024-0-1501-JR-FA-01')
    expect(aplicarMascaraExpediente('0347-20').valor).toBe('0347-20')
    // TASK-UX-04E: un separador final repetido no crea un segmento; pero dos guiones seguidos ENTRE segmentos
    // indican un segmento vacío (p. ej. tras borrar el incidente para reescribirlo) y se informan en vez de
    // fusionar en silencio los segmentos vecinos (antes «0001-2026-1--AB-CD-E-1» pasaba por un número válido).
    expect(aplicarMascaraExpediente('00999--').valor).toBe('00999-')
    expect(aplicarMascaraExpediente('00999 - 2026').valor).toBe('00999-2026')
    expect(aplicarMascaraExpediente('00999--2026')).toMatchObject({ valor: '00999--2026', estado: 'invalido', indiceError: 1 })
    expect(normalizarNumeroExpediente('0001-2026-1--AB-CD-E-1')).toBeNull()
    // Espacio, punto o barra equivalen a guion.
    expect(aplicarMascaraExpediente('00999 2026.0/0501').valor).toBe('00999-2026-0-0501')
  })

  it('permite valores parciales y no los considera completos', () => {
    for (const parcial of ['0', '0099', '00999-', '00999-2026', '00999-2026-0-0501-JR', '00999-2026-0-0501-JR-CI-']) {
      const r = aplicarMascaraExpediente(parcial)
      expect(r.estado).toBe('parcial')
      expect(normalizarNumeroExpediente(parcial)).toBeNull()
      expect(descomponerNumeroExpediente(parcial)).toBeNull()
    }
    expect(errorNumeroExpediente('00999-2026-0-0501-JR', { exigirCompleto: true })).toMatch(
      /falta la especialidad|falta completar/
    )
  })
})

describe('TASK-UX-03C (D6): inserción automática solo con límites inequívocos', () => {
  it('inserta el guion tras el año (longitud fija) al escribir el dígito siguiente', () => {
    expect(aplicarMascaraExpediente('00999-20260').valor).toBe('00999-2026-0')
  })

  it('inserta el guion en un cambio de tipo: letra tras el incidente y dígito tras la especialidad', () => {
    expect(aplicarMascaraExpediente('00999-2026-0A').valor).toBe('00999-2026-0-A')
    expect(aplicarMascaraExpediente('00999-2026-0-0501-JR-CI0').valor).toBe('00999-2026-0-0501-JR-CI-0')
  })

  it('no inventa el límite entre segmentos variables del mismo tipo', () => {
    // Secuencial (4–6 dígitos) → año: tras 6 dígitos no se sabe dónde termina el secuencial.
    const r = aplicarMascaraExpediente('0099920')
    expect(r.estado).toBe('invalido')
    expect(r.valor).toBe('0099920')
    expect(r.indiceError).toBe(0)
    expect(r.motivo).toMatch(/Separe los segmentos/)
    // Órgano → especialidad (ambos letras): sin separador quedan en el órgano.
    expect(aplicarMascaraExpediente('00999-2026-0-0501-JRCI').segmentos).toEqual(['00999', '2026', '0', '0501', 'JRCI'])
    // Distrito (alfanumérico) → órgano: una letra puede seguir siendo del distrito.
    expect(aplicarMascaraExpediente('00999-2026-0-0501J').segmentos).toEqual(['00999', '2026', '0', '0501J'])
  })

  it('un número pegado sin separadores solo se acepta si su segmentación es única', () => {
    expect(interpretarNumeroExpediente('000120260AY01JC1')).toMatchObject({
      valor: '0001-2026-0-AY01-J-C-1',
      estado: 'completo',
    })
    const ambiguo = interpretarNumeroExpediente('00999202600501JRCI01')
    expect(ambiguo.estado).toBe('invalido')
    expect(ambiguo.motivo).toMatch(/varias interpretaciones/)
    expect(normalizarNumeroExpediente('00999202600501JRCI01')).toBeNull()
  })
})

describe('TASK-UX-03C (D6): posición del cursor', () => {
  it('conserva los caracteres significativos a la izquierda del cursor', () => {
    // Edición intermedia: se borró un dígito del secuencial con el cursor en la posición 3.
    expect(posicionCursorTrasMascara('0099-2026', 3, '0099-2026')).toBe(3)
    // Un guion insertado automáticamente desplaza el cursor tras él.
    expect(posicionCursorTrasMascara('00999-2026-0A', 13, '00999-2026-0-A')).toBe(14)
    // Tras escribir un separador, el cursor queda después del guion.
    expect(posicionCursorTrasMascara('00999 ', 6, '00999-')).toBe(6)
  })
})

/** Simula la edición nativa con una posición de cursor concreta (fireEvent.change la deja al final). */
const editar = (input: HTMLInputElement, valor: string, cursor: number, tecla?: string) => {
  if (tecla) fireEvent.keyDown(input, { key: tecla })
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!
  setter.call(input, valor)
  input.setSelectionRange(cursor, cursor)
  input.dispatchEvent(new Event('input', { bubbles: true }))
}

const Campo: React.FC<{ inicial?: string }> = ({ inicial = '' }) => {
  const [valor, setValor] = useState(inicial)
  return <NumeroExpedienteInput label="Número de Expediente" value={valor} onChange={setValor} />
}

const campo = () => screen.getByRole('textbox', { name: /Número de Expediente/i }) as HTMLInputElement

describe('TASK-UX-03C (D6): componente NumeroExpedienteInput', () => {
  it('pegado completo con guiones y en minúsculas', () => {
    render(<Campo />)
    fireEvent.change(campo(), { target: { value: '0347-2024-0-1501-jr-fa-01' } })
    expect(campo().value).toBe('0347-2024-0-1501-JR-FA-01')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('pegado sin separadores ambiguo: conserva el texto y explica cómo separarlo', () => {
    render(<Campo />)
    fireEvent.change(campo(), { target: { value: '00999202600501jrci01' } })
    expect(campo().value).toBe('00999202600501JRCI01')
    expect(screen.getByRole('alert')).toHaveTextContent(/varias interpretaciones/)
  })

  it('navegación entre segmentos con Espacio y con la acción «Separar segmento»', () => {
    render(<Campo />)
    fireEvent.change(campo(), { target: { value: '00999 ' } })
    expect(campo().value).toBe('00999-')
    fireEvent.change(campo(), { target: { value: '00999-2026' } })
    campo().focus()
    campo().setSelectionRange(10, 10)
    fireEvent.click(screen.getByRole('button', { name: 'Separar segmento' }))
    expect(campo().value).toBe('00999-2026-')
    expect(campo().selectionStart).toBe(11)
    expect(document.activeElement).toBe(campo())
  })

  it('edición intermedia: conserva la posición del cursor', () => {
    render(<Campo inicial="00999-2026-0-0501-JR-CI-01" />)
    campo().focus()
    // Se borra el segundo «9» del secuencial.
    editar(campo(), '0099-2026-0-0501-JR-CI-01', 3, 'Backspace')
    expect(campo().value).toBe('0099-2026-0-0501-JR-CI-01')
    expect(campo().selectionStart).toBe(3)
  })

  it('eliminación de un guion obligatorio: solo mueve el cursor, no borra otros caracteres (TASK-UX-04E)', () => {
    // Antes se borraba también el carácter anterior («00999-2026-A»), lo que perdía el incidente y dejaba la
    // «A» en un segmento inválido. El guion es obligatorio (el límite es inequívoco): el cursor lo salta.
    render(<Campo inicial="00999-2026-0-A" />)
    campo().focus()
    editar(campo(), '00999-2026-0A', 12, 'Backspace')
    expect(campo().value).toBe('00999-2026-0-A')
    expect(campo().selectionStart).toBe(12)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  // TASK-UX-04E-FIX-05 (autorizado): antes se esperaba que el guion se borrara («009992026») y se informara el
  // segmento verdadero. Esa unión fusionaba el año con el secuencial y, al seguir borrando, «2026» pasaba a leerse
  // como secuencial sin poder reconstruir el número (auditoría de FIX-04, H-01 en números parciales). La integridad
  // de los segmentos prevalece: el guion entre dos segmentos válidos es obligatorio y Retroceso solo mueve el cursor.
  it('eliminación de un guion obligatorio entre dos segmentos: se conserva y el cursor pasa sobre él', () => {
    render(<Campo inicial="00999-2026" />)
    campo().focus()
    campo().setSelectionRange(6, 6)
    editar(campo(), '009992026', 5, 'Backspace')
    expect(campo().value).toBe('00999-2026')
    expect(campo().selectionStart).toBe(5)
    expect(campo().selectionEnd).toBe(5)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('móvil: teclado de texto en mayúsculas sin autocorrección y acción visible para separar', () => {
    render(<Campo />)
    expect(campo()).toHaveAttribute('inputmode', 'text')
    expect(campo()).toHaveAttribute('autocapitalize', 'characters')
    expect(campo()).toHaveAttribute('autocorrect', 'off')
    expect(campo()).toHaveAttribute('spellcheck', 'false')
    expect(screen.getByRole('button', { name: 'Separar segmento' })).toBeVisible()
  })

  it('solo lectura: sin acción de separar y sin validación local', () => {
    render(
      <NumeroExpedienteInput label="Número de Expediente" value="00999-2026-0-0501-JR-CI-01" onChange={() => undefined} readOnly />
    )
    expect(screen.queryByRole('button', { name: 'Separar segmento' })).not.toBeInTheDocument()
  })
})
