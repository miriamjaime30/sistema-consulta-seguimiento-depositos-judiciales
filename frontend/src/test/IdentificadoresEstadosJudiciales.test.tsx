import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { AltaDepositoPanel } from '../components/judicial/AltaDepositoPanel'
import { authService } from '../services/auth.service'
import { judicialService } from '../services/judicial.service'
import type { DepositoJudicial } from '../types/deposito.types'
import type { AsociacionBeneficiario, BeneficiarioJudicial, ExpedienteJudicial } from '../types/expediente.types'

/**
 * TASK-100E: identificadores y estados técnicos restantes en el área judicial.
 */

/** Códigos de permisos, nombres de servicios y códigos de estado que no deben verse. */
const PATRON_INTERNOS =
  /judicial-service|reports-service|identity-service|DEPOSITO_[A-Z]+|EXPEDIENTE_[A-Z]+|ASOCIACION_[A-Z]+|PENDIENTE_PROVEIDO|DISPONIBLE_COBRO|COBRADO_TOTAL|OBSERVADO\b|ANULADO\b|ACTIVA\b|ACTIVO\b|INACTIVO|REVOCADO/

const UUID = '11111111-1111-4111-8111-111111111111'

/** Texto visible: excluye el texto solo para lectores de pantalla y los atributos. */
const textoVisible = (raiz: HTMLElement = document.body) => {
  const copia = raiz.cloneNode(true) as HTMLElement
  copia.querySelectorAll('.visually-hidden').forEach((n) => n.remove())
  return copia.textContent ?? ''
}

const EXP: ExpedienteJudicial = {
  idExpediente: 2,
  numeroExpediente: '00998-2026-0-0501-JR-CI-01',
  anio: 2026,
  codigoDistritoJudicial: '0501',
  tipoOrgano: 'JR',
  especialidad: 'CI',
  numeroJuzgado: '01',
  estado: 'EN_TRAMITE',
}

const BEN = {
  idBeneficiario: 7,
  dni: '90000085',
  nombres: 'Beneficiario',
  apellidos: 'Prueba',
  creadoEn: '2026-12-02T12:00:00Z',
} as BeneficiarioJudicial

const asociacion = (over: Partial<AsociacionBeneficiario> = {}): AsociacionBeneficiario => ({
  idRelacion: 5,
  idBeneficiario: 7,
  idExpediente: 2,
  relacionExpediente: 'DEMANDANTE',
  fechaInicio: '2026-01-01T00:00:00Z',
  fechaFin: null,
  estadoAsociacion: 'ACTIVO',
  autorizado: true,
  creadoEn: '2026-01-01T00:00:00Z',
  ...over,
})

const deposito = (estadoDeposito: string): DepositoJudicial => ({
  idDeposito: 3,
  idExpediente: 2,
  idBeneficiario: 7,
  numeroDeposito: 'DEP-2026-0002',
  depositante: 'BANCO',
  moneda: 'PEN',
  monto: 100,
  estadoDeposito,
  fechaEmision: '2026-12-02T12:05:00Z',
  versionControl: 0,
  creadoEn: '2026-12-02T12:41:07Z',
  actualizadoEn: '2026-12-02T12:41:07Z',
})

const PANELES = [
  {
    nombre: 'AltaDepositoPanel',
    renderPanel: () =>
      render(
        <AltaDepositoPanel canRegister canConsultExpediente canConsultBeneficiario canConsultAsociaciones />
      ),
  },
]

afterEach(() => {
  vi.restoreAllMocks()
  sessionStorage.clear()
})

describe('TASK-100E: UUID del operador en JudicialAreaPage', () => {
  const renderPagina = () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: UUID,
      username: 'jperez',
      correo: 'jperez@example.test',
      roles: ['PERSONAL_JUDICIAL'],
      authorities: ['DEPOSITO_REGISTRAR', 'EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })
    return render(
      <MemoryRouter>
        <AuthProvider>
          <JudicialAreaPage />
        </AuthProvider>
      </MemoryRouter>
    )
  }

  it('TASK-UX-03 (H): identifica al operador por su usuario institucional, sin UUID', () => {
    renderPagina()

    const identificador = screen.getByTestId('operador-identificador')
    expect(textoVisible(identificador)).toBe('jperez')
    expect(document.body.innerHTML).not.toContain(UUID)
    expect(document.body.innerHTML).not.toContain('11111111…')
  })

  it('las consultas muestran el estado del expediente y del depósito con etiquetas legibles', async () => {
    vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue(EXP)
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(deposito('DISPONIBLE_COBRO'))
    renderPagina()

    fireEvent.change(screen.getByRole('textbox', { name: /^Número de Expediente$/i }), {
      target: { value: EXP.numeroExpediente },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar en Despacho/i }))
    expect(await screen.findByText('En trámite')).toBeInTheDocument()

    fireEvent.change(screen.getByRole('textbox', { name: /Número de Depósito Judicial/i }), {
      target: { value: 'DEP-2026-0002' },
    })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))
    expect(await screen.findByText('Disponible para cobro')).toBeInTheDocument()
    expect(textoVisible()).not.toMatch(/EN_TRAMITE|DISPONIBLE_COBRO/)
  })

  it('TASK-UX-03 (H): el UUID tampoco queda en title ni en texto oculto', () => {
    renderPagina()

    expect(screen.queryByTitle(UUID)).not.toBeInTheDocument()
    expect(screen.queryByText(/Identificador de usuario:/)).not.toBeInTheDocument()
  })
})

describe.each(PANELES)('TASK-100E: $nombre — estado del depósito existente', ({ renderPanel }) => {
  const verificarNumero = (numero = 'DEP-2026-0002') => {
    fireEvent.change(screen.getByLabelText(/Número de Depósito/i), { target: { value: numero } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar N°/i }))
  }

  it.each([
    ['PENDIENTE_PROVEIDO', 'Pendiente de proveído'],
    ['DISPONIBLE_COBRO', 'Disponible para cobro'],
    ['COBRADO_TOTAL', 'Cobrado total'],
    ['OBSERVADO', 'Observado'],
    ['ANULADO', 'Anulado'],
  ])('estado %s se muestra como «%s»', async (codigo, etiqueta) => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(deposito(codigo))
    renderPanel()

    verificarNumero()

    const aviso = await screen.findByText(/Ya existe el depósito #3 \(DEP-2026-0002\)/)
    expect(aviso).toHaveTextContent(`Ya existe el depósito #3 (DEP-2026-0002) en estado «${etiqueta}».`)
    expect(aviso).not.toHaveTextContent(codigo)
    expect(textoVisible()).not.toMatch(PATRON_INTERNOS)
  })

  it.each(['ESTADO_NUEVO_INTERNO', '', '   '])(
    'un estado desconocido (%j) no muestra el código ni una etiqueta inventada',
    async (codigo) => {
      vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(deposito(codigo))
      renderPanel()

      verificarNumero()

      const aviso = await screen.findByText(/Ya existe el depósito #3 \(DEP-2026-0002\)/)
      expect(aviso).toHaveTextContent('Ya existe el depósito #3 (DEP-2026-0002) registrado en el sistema.')
      expect(aviso).not.toHaveTextContent(/en estado|ESTADO_NUEVO_INTERNO|Estado nuevo interno|No especificado/i)
      expect(textoVisible()).not.toMatch(PATRON_INTERNOS)
    }
  )

  it('el aviso de depósito existente conserva el código interno y el número oficial', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue({
      ...deposito('PENDIENTE_PROVEIDO'),
      idDeposito: 1234,
      numeroDeposito: 'DEP-OFICIAL-77',
    })
    renderPanel()

    verificarNumero('DEP-OFICIAL-77')

    expect(await screen.findByText(/Ya existe el depósito #1234 \(DEP-OFICIAL-77\)/)).toBeInTheDocument()
  })
})

describe.each(PANELES)('TASK-100E: $nombre — mensaje de asociación', ({ renderPanel }) => {
  const MENSAJE = 'El beneficiario #7 no tiene con el expediente #2 una asociación activa, autorizada y vigente a la fecha.'

  const verificarBeneficiario = async () => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP)
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BEN)
    renderPanel()
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])
    fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    await screen.findByText(/00998-2026-0-0501-JR-CI-01/)
    // La vista previa del expediente muestra su estado con etiqueta legible.
    expect(screen.getByText(/00998-2026-0-0501-JR-CI-01/)).toHaveTextContent('(En trámite)')
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[1])
    fireEvent.change(screen.getByLabelText(/ID de Beneficiario/i), { target: { value: '7' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario y Asociación/i }))
  }

  it.each([
    ['sin asociaciones', []],
    ['asociación revocada', [asociacion({ estadoAsociacion: 'REVOCADO' })]],
    ['asociación inactiva', [asociacion({ estadoAsociacion: 'INACTIVO' })]],
    ['asociación activa no autorizada', [asociacion({ autorizado: false })]],
    ['asociación activa vencida', [asociacion({ fechaFin: '2026-02-01T00:00:00Z' })]],
    ['asociación activa futura', [asociacion({ fechaInicio: '2999-01-01T00:00:00Z' })]],
  ])('%s: bloquea con un mensaje institucional sin códigos', async (_caso, historial) => {
    vi.spyOn(judicialService, 'getAsociacionHistorial').mockResolvedValue(historial)

    await verificarBeneficiario()

    const aviso = await screen.findByText(MENSAJE)
    expect(aviso.closest('[role="alert"]')).not.toBeNull()
    expect(textoVisible()).not.toMatch(PATRON_INTERNOS)
    expect(screen.queryByText(/está autorizada|asociación activa verificada/i)).not.toBeInTheDocument()
  })

  it('validación: exigir la asociación no muestra el código de estado', async () => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(EXP)
    renderPanel()
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[0])
    fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
    await screen.findByText(/00998-2026-0-0501-JR-CI-01/)
    fireEvent.click(screen.getAllByRole('radio', { name: /Código Interno \(ID\)/i })[1])
    fireEvent.change(screen.getByLabelText(/ID de Beneficiario/i), { target: { value: '7' } })

    fireEvent.click(screen.getByRole('button', { name: /Registrar Depósito Judicial|Enviar Solicitud de Alta/i }))

    expect(
      await screen.findByText(
        'Debe comprobar que el beneficiario existe y tiene una asociación activa, autorizada y vigente con el expediente.'
      )
    ).toBeInTheDocument()
    expect(textoVisible()).not.toMatch(PATRON_INTERNOS)
  })

  it('asociación activa, autorizada y vigente: no muestra el mensaje de bloqueo', async () => {
    vi.spyOn(judicialService, 'getAsociacionHistorial').mockResolvedValue([asociacion()])

    await verificarBeneficiario()

    expect(await screen.findByTestId('alta-deposito-asociacion-preview')).toHaveTextContent(/Asociación activ/i)
    expect(screen.queryByText(MENSAJE)).not.toBeInTheDocument()
    expect(textoVisible()).not.toMatch(PATRON_INTERNOS)
  })
})
