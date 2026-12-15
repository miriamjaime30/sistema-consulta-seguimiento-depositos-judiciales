import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import React, { useState } from 'react'
import {
  editarNumeroExpediente,
  interpretarNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { AltaDepositoPanel } from '../components/judicial/AltaDepositoPanel'
import { AuthProvider } from '../context/AuthContext'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'
import type { ExpedienteJudicial } from '../types/expediente.types'

/**
 * TASK-UX-04E: regresión de la máscara del número de expediente (casos reproducidos en las pruebas manuales).
 * La gramática no cambia: secuencial 4–6 dígitos, año 4, incidente 1–2, distrito 2–6 alfanumérico, órgano 1–5
 * letras, especialidad 1–5 letras, juzgado 1–3 dígitos (ExpedienteValidator).
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'
const CONCATENADO = '00999202600501JRCI01'

/** Edición sobre `anterior` reemplazando [inicio, fin) por `texto` (escritura, pegado o reemplazo). */
const insertar = (anterior: string, texto: string, inicio: number, fin = inicio) =>
  editarNumeroExpediente(anterior, anterior.slice(0, inicio) + texto + anterior.slice(fin), inicio + texto.length)

describe('TASK-UX-04E: edición del número de expediente (utilidad)', () => {
  it('pegado de un número oficial correctamente formateado', () => {
    expect(insertar('', COMPLETO, 0)).toEqual({ valor: COMPLETO, seleccionInicio: 26, seleccionFin: 26, rechazada: false })
    expect(insertar('', '  00999 2026 0 0501 jr ci 01  ', 0).valor).toBe(COMPLETO)
  })

  it('pegado con caracteres inválidos al final: se rechaza entero y no conserva el sobrante', () => {
    const r = insertar('', `${COMPLETO}ABC`, 0)
    expect(r).toMatchObject({ valor: '', rechazada: true })
    expect(r.aviso).toMatch(/«A» no es válido en el número de juzgado/)
    // Sobre otro número completo seleccionado: se conserva ese número y la selección. (La selección se deduce
    // comparando valores: si ambos textos comparten un prefijo, la selección restaurada empieza tras ese prefijo.)
    const otro = '12347-2024-0-1501-JR-FA-01'
    expect(insertar(otro, `${COMPLETO}ABC`, 0, otro.length)).toMatchObject({
      valor: otro,
      seleccionInicio: 0,
      seleccionFin: otro.length,
      rechazada: true,
    })
    // Un segmento más tras el juzgado tampoco se conserva.
    expect(insertar(COMPLETO, '-9', 26)).toMatchObject({ valor: COMPLETO, rechazada: true })
  })

  it.each([
    ['009', 'A', /«A» no es válido en el número secuencial/],
    ['009', '@', /«@» no es válido en el número secuencial/],
    ['00999-2026-0-0501-J', '1', /«1» no es válido en el tipo de órgano/],
    ['00999-2026-0-0501-JR-CI-01', 'X', /«X» no es válido en el número de juzgado/],
  ])('letras y símbolos no admitidos se bloquean al escribir: «%s» + «%s»', (anterior, tecla, aviso) => {
    const r = insertar(anterior, tecla, anterior.length)
    expect(r).toMatchObject({ valor: anterior, rechazada: true, seleccionInicio: anterior.length })
    expect(r.aviso).toMatch(aviso)
  })

  it('segmento incompleto: un separador prematuro se rechaza con un mensaje útil', () => {
    const r = insertar('009', '-', 3)
    expect(r).toMatchObject({ valor: '009', rechazada: true })
    expect(r.aviso).toMatch(/número secuencial .* está incompleto/)
    expect(separarSegmentoExpediente('00999-20', 8)).toMatchObject({ valor: '00999-20', rechazada: true })
  })

  it('escritura progresiva carácter a carácter con inserción automática solo en límites inequívocos', () => {
    let valor = ''
    let cursor = 0
    for (const c of '00999-20260-0501-JR-CI01') {
      const r = insertar(valor, c, cursor)
      expect(r.rechazada).toBe(false)
      valor = r.valor
      cursor = r.seleccionInicio
    }
    expect(valor).toBe(COMPLETO)
    expect(cursor).toBe(COMPLETO.length)
    expect(interpretarNumeroExpediente(valor).estado).toBe('completo')
  })

  it('inserción intermedia en un segmento lleno: se rechaza sin desplazar los segmentos posteriores (00999-2026-5-0)', () => {
    const r = insertar(COMPLETO, '5', 10)
    expect(r).toMatchObject({ valor: COMPLETO, rechazada: true, seleccionInicio: 10, seleccionFin: 10 })
    expect(r.aviso).toMatch(/seleccione o borre/)
    // Igual en el secuencial (6 dígitos) y en el distrito (6 caracteres).
    expect(insertar('009999-2026-0-0501-JR-CI-01', '1', 3).rechazada).toBe(true)
    expect(insertar('00999-2026-0-0501AB-JR-CI-01', '1', 15).rechazada).toBe(true)
  })

  it('inserción intermedia válida: se aplica y el cursor queda tras lo insertado', () => {
    expect(insertar(COMPLETO, '5', 12)).toEqual({
      valor: '00999-2026-05-0501-JR-CI-01',
      seleccionInicio: 13,
      seleccionFin: 13,
      rechazada: false,
    })
    expect(insertar(COMPLETO, 'P', 20)).toMatchObject({ valor: '00999-2026-0-0501-JRP-CI-01', seleccionInicio: 21 })
  })

  it('selección y reemplazo: reescribir el año pasa por estados incompletos sin corromper el resto', () => {
    let r = insertar(COMPLETO, '2', 6, 10)
    expect(r).toMatchObject({ valor: '00999-2-0-0501-JR-CI-01', seleccionInicio: 7, rechazada: false })
    for (const c of '025') {
      r = insertar(r.valor, c, r.seleccionInicio)
      expect(r.rechazada).toBe(false)
    }
    expect(r).toMatchObject({ valor: '00999-2025-0-0501-JR-CI-01', seleccionInicio: 10 })
    expect(interpretarNumeroExpediente(r.valor).estado).toBe('completo')
  })

  it('selección y reemplazo con un carácter inválido: se conserva la selección', () => {
    expect(insertar(COMPLETO, 'Z', 6, 10)).toMatchObject({ valor: COMPLETO, seleccionInicio: 6, seleccionFin: 10, rechazada: true })
  })

  it('Retroceso y Suprimir sobre un guion obligatorio: el cursor lo salta sin borrar otros caracteres', () => {
    const sinGuion = COMPLETO.slice(0, 10) + COMPLETO.slice(11)
    expect(editarNumeroExpediente(COMPLETO, sinGuion, 10)).toEqual({ valor: COMPLETO, seleccionInicio: 10, seleccionFin: 10, rechazada: false })
    expect(editarNumeroExpediente(COMPLETO, sinGuion, 10, { suprimir: true })).toEqual({
      valor: COMPLETO,
      seleccionInicio: 11,
      seleccionFin: 11,
      rechazada: false,
    })
  })

  it('Retroceso sobre el último guion escrito conserva la estructura anterior', () => {
    expect(editarNumeroExpediente('00999-2026-', '00999-2026', 10)).toMatchObject({ valor: '00999-2026', seleccionInicio: 10 })
  })

  it('borrar un segmento intermedio deja el hueco y permite reescribirlo sin fusionar los vecinos', () => {
    // Retroceso tras el incidente «0».
    const r = editarNumeroExpediente(COMPLETO, '00999-2026--0501-JR-CI-01', 11)
    expect(r).toMatchObject({ valor: '00999-2026--0501-JR-CI-01', seleccionInicio: 11, rechazada: false })
    expect(interpretarNumeroExpediente(r.valor)).toMatchObject({ estado: 'invalido', indiceError: 2 })
    expect(interpretarNumeroExpediente(r.valor).motivo).toMatch(/Falta el incidente/)
    expect(insertar(r.valor, '7', 11)).toMatchObject({ valor: '00999-2026-7-0501-JR-CI-01', seleccionInicio: 12, rechazada: false })
  })

  it('Retroceso y Suprimir de un carácter normal en medio conservan el cursor', () => {
    expect(editarNumeroExpediente(COMPLETO, '0099-2026-0-0501-JR-CI-01', 3)).toMatchObject({ valor: '0099-2026-0-0501-JR-CI-01', seleccionInicio: 3 })
    expect(editarNumeroExpediente(COMPLETO, '00999-2026-0-0501-R-CI-01', 18, { suprimir: true })).toMatchObject({
      valor: '00999-2026-0-0501-R-CI-01',
      seleccionInicio: 18,
    })
  })

  it('cadena concatenada ambigua: se conserva sin inventar segmentos y se separa paso a paso en el cursor', () => {
    let r = insertar('', CONCATENADO, 0)
    expect(r).toMatchObject({ valor: CONCATENADO, rechazada: false })
    expect(interpretarNumeroExpediente(r.valor).motivo).toMatch(/varias interpretaciones/)

    // «Separar segmento» con el cursor al final ya no añade un guion arbitrario al final.
    const alFinal = separarSegmentoExpediente(CONCATENADO, CONCATENADO.length)
    expect(alFinal).toMatchObject({ valor: CONCATENADO, rechazada: true })
    expect(alFinal.aviso).toMatch(/Coloque el cursor donde termina el número secuencial/)

    // TASK-UX-04E-FIX-14 (H-1): el separador escrito dentro de una concatenación ya no materializa cortes automáticos
    // («2026|00…»): queda «202600501JRCI01» junto y el usuario separa el año (10). Ver TaskUx04eFix14.
    r = separarSegmentoExpediente(CONCATENADO, 5)
    expect(r).toMatchObject({ valor: '00999-202600501JRCI01', seleccionInicio: 6, rechazada: false })
    r = separarSegmentoExpediente(r.valor, 10)
    expect(r).toMatchObject({ valor: '00999-2026-00501JRCI01', seleccionInicio: 11, rechazada: false })
    r = separarSegmentoExpediente(r.valor, 12)
    expect(r).toMatchObject({ valor: '00999-2026-0-0501JRCI01', seleccionInicio: 13, rechazada: false })
    r = separarSegmentoExpediente(r.valor, 17)
    expect(r).toMatchObject({ valor: '00999-2026-0-0501-JRCI01', seleccionInicio: 18, rechazada: false })
    r = separarSegmentoExpediente(r.valor, 20)
    expect(r).toMatchObject({ valor: COMPLETO, seleccionInicio: 21, rechazada: false })
  })

  it('«Separar segmento» junto a un guion existente solo mueve el cursor; dentro de un segmento válido se rechaza', () => {
    expect(separarSegmentoExpediente(COMPLETO, 6)).toEqual({ valor: COMPLETO, seleccionInicio: 6, seleccionFin: 6, rechazada: false })
    expect(separarSegmentoExpediente(COMPLETO, 5)).toEqual({ valor: COMPLETO, seleccionInicio: 6, seleccionFin: 6, rechazada: false })
    const interno = separarSegmentoExpediente(COMPLETO, 15)
    expect(interno).toMatchObject({ valor: COMPLETO, rechazada: true, seleccionInicio: 15 })
    expect(interno.aviso).toMatch(/«0» no es válido en el tipo de órgano/)
  })

  it('una cadena concatenada con texto sobrante que no cabe en ningún orden se rechaza', () => {
    expect(insertar('', `${CONCATENADO}ABC`, 0)).toMatchObject({ valor: '', rechazada: true })
  })

  it('restauración: pegar el número completo sobre un valor inválido lo reemplaza', () => {
    expect(insertar(CONCATENADO, COMPLETO, 0, CONCATENADO.length)).toMatchObject({ valor: COMPLETO, rechazada: false })
  })

  it('un número sin separadores con segmentación única sigue aceptándose al pegarlo', () => {
    expect(insertar('', '000120260AY01JC1', 0)).toMatchObject({ valor: '0001-2026-0-AY01-J-C-1', rechazada: false })
  })
})

/** Simula la edición nativa con una posición de cursor concreta. */
const editar = (input: HTMLInputElement, valor: string, cursor: number, tecla?: string) => {
  if (tecla) fireEvent.keyDown(input, { key: tecla })
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!
  setter.call(input, valor)
  input.setSelectionRange(cursor, cursor)
  input.dispatchEvent(new Event('input', { bubbles: true }))
}

/** Pega o escribe `texto` sobre la selección [inicio, fin) del campo. */
const pegar = (input: HTMLInputElement, texto: string, inicio = input.value.length, fin = inicio) =>
  editar(input, input.value.slice(0, inicio) + texto + input.value.slice(fin), inicio + texto.length)

const Campo: React.FC<{ inicial?: string }> = ({ inicial = '' }) => {
  const [valor, setValor] = useState(inicial)
  return <NumeroExpedienteInput label="Número de Expediente" value={valor} onChange={setValor} />
}

const campo = () => screen.getByRole('textbox', { name: /Número de Expediente/i }) as HTMLInputElement
const separar = () => fireEvent.click(screen.getByRole('button', { name: 'Separar segmento' }))

describe('TASK-UX-04E: componente NumeroExpedienteInput', () => {
  it('no usa maxLength nativo (truncaría el texto pegado antes de interpretarlo)', () => {
    render(<Campo />)
    expect(campo()).not.toHaveAttribute('maxlength')
  })

  it('pegado con texto sobrante: el campo no cambia y explica el motivo', () => {
    render(<Campo />)
    campo().focus()
    pegar(campo(), `${COMPLETO}ABC`)
    expect(campo().value).toBe('')
    expect(screen.getByRole('alert')).toHaveTextContent(/«A» no es válido en el número de juzgado/)
    // La siguiente edición válida limpia el aviso.
    pegar(campo(), COMPLETO)
    expect(campo().value).toBe(COMPLETO)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('letra escrita en medio: se bloquea y el cursor permanece en su sitio', () => {
    render(<Campo inicial="00999-2026" />)
    campo().focus()
    editar(campo(), '00Q999-2026', 3)
    expect(campo().value).toBe('00999-2026')
    expect(campo().selectionStart).toBe(2)
    expect(screen.getByRole('alert')).toHaveTextContent(/«Q» no es válido en el número secuencial/)
  })

  it('inserción intermedia en el año lleno: no produce 00999-2026-5-0 y conserva el cursor', () => {
    render(<Campo inicial={COMPLETO} />)
    campo().focus()
    editar(campo(), '00999-20265-0-0501-JR-CI-01', 11)
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(10)
    expect(screen.getByRole('alert')).toHaveTextContent(/seleccione o borre/)
  })

  it('Suprimir sobre un guion obligatorio: el cursor avanza tras el guion', () => {
    render(<Campo inicial={COMPLETO} />)
    campo().focus()
    editar(campo(), COMPLETO.slice(0, 10) + COMPLETO.slice(11), 10, 'Delete')
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(11)
  })

  it('selección y reemplazo del año desde el componente', () => {
    render(<Campo inicial={COMPLETO} />)
    campo().focus()
    pegar(campo(), '2025', 6, 10)
    expect(campo().value).toBe('00999-2025-0-0501-JR-CI-01')
    expect(campo().selectionStart).toBe(10)
  })

  it('«Separar segmento» opera en el cursor y no añade un guion final a una cadena ambigua', () => {
    render(<Campo />)
    campo().focus()
    pegar(campo(), CONCATENADO)
    expect(screen.getByRole('alert')).toHaveTextContent(/varias interpretaciones/)
    separar()
    expect(campo().value).toBe(CONCATENADO)
    expect(screen.getByRole('alert')).toHaveTextContent(/Coloque el cursor donde termina el número secuencial/)

    // TASK-UX-04E-FIX-14 (H-1): el separador escrito dentro de una concatenación ya no materializa cortes automáticos
    // («2026|00…»): queda «202600501JRCI01» junto y el usuario separa el año (10). Ver TaskUx04eFix14.
    for (const posicion of [5, 10, 12, 17, 20]) {
      campo().setSelectionRange(posicion, posicion)
      separar()
      expect(campo().selectionStart).toBe(posicion + 1)
      expect(document.activeElement).toBe(campo())
    }
    expect(campo().value).toBe(COMPLETO)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('escritura progresiva con «Separar segmento» (comportamiento que ya funcionaba)', () => {
    render(<Campo />)
    campo().focus()
    for (const c of '00999') pegar(campo(), c)
    separar()
    for (const c of '20260') pegar(campo(), c)
    expect(campo().value).toBe('00999-2026-0')
    separar()
    for (const c of '0501') pegar(campo(), c)
    separar()
    for (const c of 'jr') pegar(campo(), c)
    separar()
    for (const c of 'ci01') pegar(campo(), c)
    expect(campo().value).toBe(COMPLETO)
    expect(campo().selectionStart).toBe(COMPLETO.length)
  })

  it('número incompleto: sin error al escribir, error al salir del campo', () => {
    render(<Campo />)
    campo().focus()
    pegar(campo(), '00999-2026')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    fireEvent.blur(campo())
    expect(screen.getByRole('alert')).toHaveTextContent(/incompleto: falta el incidente/)
  })
})

function makeJwt(payload: Record<string, unknown>): string {
  const b64 = (obj: Record<string, unknown>) =>
    btoa(JSON.stringify(obj)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '')
  return `${b64({ alg: 'HS256', typ: 'JWT' })}.${b64(payload)}.sig`
}

const makeExp = (id: number, numero: string): ExpedienteJudicial => ({
  idExpediente: id,
  numeroExpediente: numero,
  anio: 2026,
  codigoDistritoJudicial: '0501',
  tipoOrgano: 'JR',
  especialidad: 'CI',
  numeroJuzgado: '01',
  estado: 'EN_TRAMITE',
})

describe('TASK-UX-04E: consumidores del número de expediente', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('AsociacionesPanel: rechaza el sobrante pegado y consulta con el número completo', async () => {
    sessionStorage.setItem(
      AUTH_TOKEN_STORAGE_KEY,
      makeJwt({
        sub: '11111111-1111-4111-8111-111111111111',
        username: 'jperez',
        roles: ['PERSONAL_JUDICIAL'],
        authorities: ['ASOCIACION_CONSULTAR', 'EXPEDIENTE_CONSULTAR'],
        exp: Math.floor(Date.now() / 1000) + 900,
      })
    )
    const porNumero = vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(makeExp(20, COMPLETO))
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([])
    render(<AsociacionesPanel canConsult={true} canRequestRevocation={false} canConsultExpediente />)
    const input = screen.getByRole('textbox', { name: /Número de Expediente/i }) as HTMLInputElement
    input.focus()
    pegar(input, `${COMPLETO}ABC`)
    expect(input.value).toBe('')
    pegar(input, COMPLETO)
    expect(input.value).toBe(COMPLETO)
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    await vi.waitFor(() => expect(porNumero).toHaveBeenCalledWith(COMPLETO, expect.anything()))
  })

  it('JudicialAreaPage: la búsqueda por número usa el mismo control (inserción intermedia segura)', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '55555555-5555-4555-8555-555555555555',
      username: 'operador.judicial',
      correo: 'op@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    const porNumero = vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(makeExp(2, COMPLETO))
    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )
    const input = screen.getAllByRole('textbox', { name: /^Número de Expediente/i })[0] as HTMLInputElement
    input.focus()
    pegar(input, COMPLETO)
    editar(input, '00999-20265-0-0501-JR-CI-01', 11)
    expect(input.value).toBe(COMPLETO)
    expect(input.selectionStart).toBe(10)
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))
    await vi.waitFor(() => expect(porNumero).toHaveBeenCalledWith(COMPLETO, expect.anything()))
  })

  it('AltaDepositoPanel: el número de expediente bloquea letras en segmentos numéricos', () => {
    render(<AltaDepositoPanel canRegister={true} canConsultExpediente={true} canConsultBeneficiario={true} />)
    const input = screen.getByRole('textbox', { name: /^Número de Expediente/i }) as HTMLInputElement
    input.focus()
    pegar(input, '00999-2026')
    pegar(input, 'X')
    expect(input.value).toBe('00999-2026')
    expect(screen.getByText(/«X» no es válido en el incidente/)).toBeInTheDocument()
  })
})
