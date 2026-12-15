import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { MemoryRouter } from 'react-router-dom'
import { EntradaIdentificador, type TipoIdentificador } from '../components/common/EntradaIdentificador'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import { AltaDepositoPanel } from '../components/judicial/AltaDepositoPanel'
import { AuthProvider } from '../context/AuthContext'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import { AUTH_TOKEN_STORAGE_KEY } from '../services/api.client'
import { MENSAJE_DNI_SOLO_DIGITOS, MENSAJE_ID_INTERNO_INVALIDO, editarDni, editarIdInterno } from '../utils/entradaFiltrada'
import { editarNumeroExpediente } from '../utils/numeroExpediente'
import { parsePositiveId } from '../utils/identificadores'

/**
 * TASK-UX-04E-FIX-01: regresiones de la auditoría de TASK-UX-04E (H1, H2, H4, H5, H7).
 *
 * Las ediciones se simulan en el orden del navegador: primero keydown o paste (con la selección todavía intacta),
 * después la mutación del valor y por último el evento `input` con su `inputType`. Así se ejercita la captura de la
 * selección real, que es la corrección de H4.
 */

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

/** Escritura carácter a carácter (una pulsación por carácter). */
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

const Campo: React.FC<{ tipo: TipoIdentificador; inicial?: string }> = ({ tipo, inicial = '' }) => {
  const [valor, setValor] = useState(inicial)
  return <EntradaIdentificador tipo={tipo} label="Campo" value={valor} onValorChange={setValor} />
}
const campo = () => screen.getByRole('textbox', { name: 'Campo' }) as HTMLInputElement
// TASK-UX-04E-FIX-02: el aviso ya no es una región `role="status"` (contradictoria con `aria-live="assertive"`);
// es un nodo `role="alert"` dentro del contenedor `#<id>-aviso`, que siempre está presente.
const aviso = () => document.getElementById(`${campo().id}-aviso`) as HTMLElement

const CampoExpediente: React.FC<{ inicial?: string }> = ({ inicial = '' }) => {
  const [valor, setValor] = useState(inicial)
  return <NumeroExpedienteInput label="Expediente" value={valor} onChange={setValor} />
}
const campoExp = () => screen.getByRole('textbox', { name: /^Expediente/ }) as HTMLInputElement

const COMPLETO = '00999-2026-0-0501-JR-CI-01'

describe('TASK-UX-04E-FIX-01 (H1): el ID interno nunca se convierte en otro ID', () => {
  it.each([
    ['-1', '-1'],
    ['1.5', '1.5'],
    ['1e3', '1e3'],
    ['1,5', '1,5'],
    ['+7', '+7'],
  ])('escribir «%s» tecla a tecla deja «%s» en el campo, marcado inválido, y no es un ID válido', (texto, esperado) => {
    render(<Campo tipo="id-interno" />)
    campo().focus()
    teclear(campo(), texto)
    expect(campo().value).toBe(esperado)
    expect(campo()).toHaveAttribute('aria-invalid', 'true')
    expect(aviso()).toHaveTextContent(MENSAJE_ID_INTERNO_INVALIDO)
    expect(parsePositiveId(campo().value)).toBeNull()
  })

  it('utilidad: tecla a tecla, «1» «.» «5» nunca produce «15»', () => {
    let v = ''
    for (const c of '1.5') v = editarIdInterno(v, v + c, v.length + 1).valor
    expect(v).toBe('1.5')
    v = ''
    for (const c of '-1') v = editarIdInterno(v, v + c, v.length + 1).valor
    expect(v).toBe('-1')
  })

  it('pegado, selección y reemplazo conservan lo pegado; corregirlo retira el error', () => {
    render(<Campo tipo="id-interno" inicial="123" />)
    seleccionar(campo(), 1, 2)
    pegar(campo(), 'x')
    expect(campo().value).toBe('1x3')
    expect(campo().selectionStart).toBe(2)
    expect(campo()).toHaveAttribute('aria-invalid', 'true')
    seleccionar(campo(), 0, 3)
    pegar(campo(), ' 45 ')
    expect(campo().value).toBe('45')
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
    expect(aviso()).toBeEmptyDOMElement()
    seleccionar(campo(), 1, 2)
    teclear(campo(), '9')
    expect(campo().value).toBe('49')
  })

  it('Retroceso y Suprimir eliminan el carácter inválido y el campo vuelve a ser válido', () => {
    render(<Campo tipo="id-interno" />)
    campo().focus()
    teclear(campo(), '1.5')
    campo().setSelectionRange(2, 2)
    borrar(campo(), 'Backspace')
    expect(campo().value).toBe('15')
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
    teclear(campo(), '-')
    expect(campo().value).toBe('1-5')
    campo().setSelectionRange(1, 1)
    borrar(campo(), 'Delete')
    expect(campo().value).toBe('15')
    expect(campo().selectionStart).toBe(1)
  })
})

describe('TASK-UX-04E-FIX-01 (H2): el DNI nunca se trunca a otro DNI', () => {
  it.each([
    ['10456789012', 11],
    ['123456789', 9],
  ])('pegar «%s» en el campo vacío se rechaza entero e indica %i dígitos', (pegado, total) => {
    render(<Campo tipo="dni" />)
    campo().focus()
    pegar(campo(), pegado)
    expect(campo().value).toBe('')
    expect(aviso()).toHaveTextContent(`exactamente 8 dígitos y lo ingresado dejaría ${total}`)
  })

  it.each(['12345678', '1234 5678', '12 345 678'])('pegar «%s» deja el DNI de 8 dígitos sin aviso', (pegado) => {
    render(<Campo tipo="dni" />)
    campo().focus()
    pegar(campo(), pegado)
    expect(campo().value).toBe('12345678')
    expect(aviso()).toBeEmptyDOMElement()
  })

  it('pegado sobre una selección parcial: cabe → se reemplaza; no cabe → se rechaza y conserva la selección exacta', () => {
    render(<Campo tipo="dni" inicial="12345678" />)
    seleccionar(campo(), 2, 6)
    pegar(campo(), '9 8 7 6')
    expect(campo().value).toBe('12987678')
    expect(campo().selectionStart).toBe(6)
    // «98765» (5 dígitos) no cabe en los 4 seleccionados: no se pierde ni un dígito seleccionado.
    seleccionar(campo(), 2, 6)
    pegar(campo(), '98765')
    expect(campo().value).toBe('12987678')
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([2, 6])
    expect(aviso()).toHaveTextContent('dejaría 9')
  })

  it('utilidad: con la selección real, un pegado rechazado que empieza igual que lo seleccionado la restaura completa', () => {
    // Selección «3456»; lo pegado empieza por «3» (antes la selección restaurada se estrechaba a «456»).
    const r = editarDni('12345678', '12345678978', 11, { inicio: 2, fin: 6 })
    expect(r).toMatchObject({ valor: '12345678', rechazada: true, seleccionInicio: 2, seleccionFin: 6 })
  })

  it('escritura carácter a carácter: 8 dígitos se aceptan; el noveno se rechaza con aviso', () => {
    render(<Campo tipo="dni" />)
    campo().focus()
    teclear(campo(), '12345678')
    expect(campo().value).toBe('12345678')
    expect(aviso()).toBeEmptyDOMElement()
    teclear(campo(), '9')
    expect(campo().value).toBe('12345678')
    expect(aviso()).toHaveTextContent('dejaría 9')
  })
})

describe('TASK-UX-04E-FIX-01 (H5): avisos accesibles de EntradaIdentificador', () => {
  it('contenedor del aviso presente desde el inicio, vacío y sin aria-invalid mientras la entrada es válida', () => {
    render(<Campo tipo="dni" />)
    // FIX-02: sin región viva propia (el anuncio lo hace el nodo `role="alert"`), para no anunciar dos veces.
    expect(aviso()).not.toHaveAttribute('aria-live')
    expect(aviso()).not.toHaveAttribute('role')
    expect(aviso()).toBeEmptyDOMElement()
    campo().focus()
    teclear(campo(), '123')
    expect(aviso()).toBeEmptyDOMElement()
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
  })

  it('un rechazo se muestra, se asocia al campo y se vuelve a anunciar (nodo nuevo) si se repite', () => {
    render(<Campo tipo="dni" inicial="12" />)
    campo().focus()
    teclear(campo(), 'a')
    expect(aviso()).toHaveTextContent(MENSAJE_DNI_SOLO_DIGITOS)
    expect(campo().getAttribute('aria-describedby')).toContain(aviso().id)
    const primero = aviso().firstElementChild
    teclear(campo(), 'b')
    expect(aviso()).toHaveTextContent(MENSAJE_DNI_SOLO_DIGITOS)
    expect(aviso().firstElementChild).not.toBe(primero)
    // Una edición válida retira el aviso: no se anuncian errores inexistentes.
    teclear(campo(), '3')
    expect(campo().value).toBe('123')
    expect(aviso()).toBeEmptyDOMElement()
  })

  it('ID: un dígito escrito tras un carácter inválido no repite el anuncio; otro carácter inválido sí', () => {
    render(<Campo tipo="id-interno" />)
    campo().focus()
    teclear(campo(), '1.')
    const primero = aviso().firstElementChild
    teclear(campo(), '5')
    expect(aviso().firstElementChild).toBe(primero)
    teclear(campo(), 'x')
    expect(aviso().firstElementChild).not.toBe(primero)
  })
})

describe('TASK-UX-04E-FIX-01 (H4): selección y cursor del número de expediente', () => {
  it('caso de la auditoría: pegar «20X7» sobre el año seleccionado se rechaza, conserva «2026» seleccionado y «2027» da el número correcto', () => {
    render(<CampoExpediente inicial={COMPLETO} />)
    seleccionar(campoExp(), 6, 10)
    pegar(campoExp(), '20X7')
    expect(campoExp().value).toBe(COMPLETO)
    expect([campoExp().selectionStart, campoExp().selectionEnd]).toEqual([6, 10])
    expect(screen.getByRole('alert')).toHaveTextContent(/«X» no es válido en el año/)
    teclear(campoExp(), '2027')
    expect(campoExp().value).toBe('00999-2027-0-0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(10)
  })

  it('utilidad: sin selección real se conserva la deducción anterior; con ella, la selección exacta', () => {
    const crudo = `00999-20X7${COMPLETO.slice(10)}`
    expect(editarNumeroExpediente(COMPLETO, crudo, 10)).toMatchObject({ rechazada: true, seleccionInicio: 8 })
    expect(editarNumeroExpediente(COMPLETO, crudo, 10, { seleccion: { inicio: 6, fin: 10 } })).toMatchObject({
      rechazada: true,
      seleccionInicio: 6,
      seleccionFin: 10,
    })
  })

  it('selección parcial con pegado inválido: se rechaza y conserva exactamente la selección parcial', () => {
    render(<CampoExpediente inicial={COMPLETO} />)
    seleccionar(campoExp(), 8, 10)
    pegar(campoExp(), '2X')
    expect(campoExp().value).toBe(COMPLETO)
    expect([campoExp().selectionStart, campoExp().selectionEnd]).toEqual([8, 10])
  })

  it('pegado inválido que empieza igual que lo seleccionado («J1» sobre «JR»): conserva «JR» seleccionado', () => {
    render(<CampoExpediente inicial={COMPLETO} />)
    seleccionar(campoExp(), 18, 20)
    pegar(campoExp(), 'J1')
    expect(campoExp().value).toBe(COMPLETO)
    expect([campoExp().selectionStart, campoExp().selectionEnd]).toEqual([18, 20])
  })

  it('reemplazo válido por tecla y pegado válido sobre una selección', () => {
    render(<CampoExpediente inicial={COMPLETO} />)
    seleccionar(campoExp(), 11, 12)
    teclear(campoExp(), '5')
    expect(campoExp().value).toBe('00999-2026-5-0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(12)
    seleccionar(campoExp(), 13, 17)
    pegar(campoExp(), '0601')
    expect(campoExp().value).toBe('00999-2026-5-0601-JR-CI-01')
    expect(campoExp().selectionStart).toBe(17)
  })

  it('Retroceso y Suprimir sobre una selección borran solo lo seleccionado y permiten reescribirlo', () => {
    render(<CampoExpediente inicial={COMPLETO} />)
    seleccionar(campoExp(), 21, 23)
    borrar(campoExp(), 'Backspace')
    expect(campoExp().value).toBe('00999-2026-0-0501-JR--01')
    expect(campoExp().selectionStart).toBe(21)
    teclear(campoExp(), 'FA')
    expect(campoExp().value).toBe('00999-2026-0-0501-JR-FA-01')
    seleccionar(campoExp(), 13, 17)
    borrar(campoExp(), 'Delete')
    expect(campoExp().value).toBe('00999-2026-0--JR-FA-01')
    expect(campoExp().selectionStart).toBe(13)
    teclear(campoExp(), '0601')
    expect(campoExp().value).toBe('00999-2026-0-0601-JR-FA-01')
    expect(campoExp().selectionStart).toBe(17)
  })

  it('Retroceso y Suprimir de un carácter con el cursor colapsado conservan el cursor', () => {
    render(<CampoExpediente inicial={COMPLETO} />)
    seleccionar(campoExp(), 9, 9)
    borrar(campoExp(), 'Backspace')
    expect(campoExp().value).toBe('00999-206-0-0501-JR-CI-01')
    expect(campoExp().selectionStart).toBe(8)
    teclear(campoExp(), '2')
    expect(campoExp().value).toBe(COMPLETO)
    seleccionar(campoExp(), 10, 10)
    borrar(campoExp(), 'Delete')
    expect(campoExp().value).toBe(COMPLETO)
    expect(campoExp().selectionStart).toBe(11)
  })
})

function makeJwt(payload: Record<string, unknown>): string {
  const b64 = (obj: Record<string, unknown>) =>
    btoa(JSON.stringify(obj)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '')
  return `${b64({ alg: 'HS256', typ: 'JWT' })}.${b64(payload)}.sig`
}

describe('TASK-UX-04E-FIX-01 (H1 y H7): consumidores', () => {
  beforeEach(() => {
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
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('AsociacionesPanel: escribir «1.5» o «-1» no consulta las asociaciones 15 ni 1', () => {
    const spy = vi.spyOn(judicialService, 'getAsociacion')
    render(<AsociacionesPanel canConsult={true} canRequestRevocation={false} />)
    fireEvent.click(screen.getByLabelText(/Por ID de Asociación/i))
    const input = screen.getByRole('textbox', { name: /ID de Asociación/i }) as HTMLInputElement
    for (const texto of ['1.5', '-1']) {
      seleccionar(input, 0, input.value.length)
      teclear(input, texto)
      expect(input.value).toBe(texto)
      fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
      expect(screen.getByText(/Ingrese un ID de asociación entero positivo/i)).toBeInTheDocument()
    }
    expect(spy).not.toHaveBeenCalled()
  })

  it('AsociacionesPanel: el cambio compatible «ID de Expediente» → «Historial» conserva el ID de expediente', () => {
    render(<AsociacionesPanel canConsult={true} canRequestRevocation={false} />)
    const exp = screen.getByRole('textbox', { name: /ID de Expediente/i }) as HTMLInputElement
    exp.focus()
    teclear(exp, '20')
    fireEvent.click(screen.getByLabelText(/Historial por códigos internos/i))
    expect(screen.getByRole('textbox', { name: /ID de Expediente/i })).toHaveValue('20')
  })

  it('AltaDepositoPanel: ID interno → DNI y DNI → ID interno no conservan el valor del criterio anterior', () => {
    render(
      <AltaDepositoPanel canRegister={true} canConsultExpediente={true} canConsultBeneficiario={true} canConsultAsociaciones={true} />
    )
    const dni = screen.getByRole('textbox', { name: /^DNI de Beneficiario/i }) as HTMLInputElement
    dni.focus()
    teclear(dni, '12345678')
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[1])
    const id = screen.getByRole('textbox', { name: /^ID de Beneficiario/i }) as HTMLInputElement
    expect(id).toHaveValue('')
    id.focus()
    teclear(id, '123456789012')
    fireEvent.click(screen.getAllByRole('radio', { name: /^DNI de Beneficiario/i })[0])
    const dniDeNuevo = screen.getByRole('textbox', { name: /^DNI de Beneficiario/i }) as HTMLInputElement
    expect(dniDeNuevo).toHaveValue('')
    // El aviso emitido con el otro tipo de campo no se arrastra.
    expect(dniDeNuevo).toHaveAttribute('aria-invalid', 'false')
  })
})

describe('TASK-UX-04E-FIX-01 (H7): JudicialAreaPage — número de depósito ↔ ID interno', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    sessionStorage.clear()
  })

  it('cambiar de criterio no conserva el valor del criterio anterior; el de expediente sigue igual', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '55555555-5555-4555-8555-555555555555',
      username: 'operador.judicial',
      correo: 'op@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['EXPEDIENTE_CONSULTAR', 'DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )
    const numero = screen.getByRole('textbox', { name: /Número de Depósito Judicial/i }) as HTMLInputElement
    fireEvent.change(numero, { target: { value: 'DEP-2026-0001' } })
    expect(numero).toHaveValue('DEP-2026-0001')
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[1])
    const id = screen.getByRole('textbox', { name: /Código Interno de Depósito/i }) as HTMLInputElement
    expect(id).toHaveValue('')
    expect(id).toHaveAttribute('aria-invalid', 'false')
    id.focus()
    teclear(id, '42')
    fireEvent.click(screen.getAllByRole('radio', { name: /Número de Depósito/i })[0])
    expect(screen.getByRole('textbox', { name: /Número de Depósito Judicial/i })).toHaveValue('')
  })
})
