import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { BeneficiariosPanel } from '../components/judicial/BeneficiariosPanel'
import { judicialService } from '../services/judicial.service'
import type { DepositoJudicial } from '../types/deposito.types'
import type { AsociacionBeneficiario, BeneficiarioJudicial, ExpedienteJudicial } from '../types/expediente.types'

/**
 * TASK-100F: estados del expediente, la asociación y el depósito en BeneficiariosPanel
 * con etiquetas institucionales, sin códigos internos.
 */

/** Un código interno en mayúsculas con guion bajo (p. ej. EN_TRAMITE) o un estado en mayúsculas. */
const PATRON_CODIGOS =
  /\b[A-Z]{2,}_[A-Z_]{2,}\b|\bACTIVO\b|\bREVOCADO\b|\bINACTIVO\b|\bOBSERVADO\b|\bANULADO\b|\bARCHIVADO\b|\bCONCLUIDO\b/

const expediente = (estado: string, over: Partial<ExpedienteJudicial> = {}): ExpedienteJudicial => ({
  idExpediente: 2,
  numeroExpediente: '00998-2026-0-0501-JR-CI-01',
  anio: 2026,
  codigoDistritoJudicial: '0501',
  tipoOrgano: 'JR',
  especialidad: 'CI',
  numeroJuzgado: '01',
  estado,
  ...over,
})

const BEN = {
  idBeneficiario: 2,
  dni: '90000085',
  nombres: 'Beneficiario Sintetico',
  apellidos: 'Prueba',
  creadoEn: '2026-12-02T12:00:00Z',
} as BeneficiarioJudicial

const asociacion = (estadoAsociacion: string): AsociacionBeneficiario =>
  ({
    idRelacion: 7,
    idBeneficiario: 2,
    idExpediente: 2,
    relacionExpediente: 'DEMANDANTE',
    fechaInicio: '2026-12-02T15:00:00Z',
    estadoAsociacion,
    autorizado: true,
    creadoEn: '2026-12-02T15:00:00Z',
  }) as AsociacionBeneficiario

const deposito = (estadoDeposito: string): DepositoJudicial => ({
  idDeposito: 3,
  idExpediente: 2,
  idBeneficiario: 2,
  numeroDeposito: 'DEP-2026-0002',
  depositante: 'BANCO',
  moneda: 'PEN',
  monto: 750,
  estadoDeposito,
  fechaEmision: '2026-12-02T12:05:00Z',
  versionControl: 0,
  creadoEn: '2026-12-02T12:41:07Z',
  actualizadoEn: '2026-12-02T12:41:07Z',
})

const renderPanel = () =>
  render(
    <BeneficiariosPanel canRegister canConsultBeneficiario canConsultExpediente canConsultDeposito />
  )

const verificarExpediente = async () => {
  fireEvent.change(screen.getByLabelText(/ID de Expediente/i), { target: { value: '2' } })
  fireEvent.click(screen.getByRole('button', { name: /Verificar Expediente/i }))
  return screen.findByTestId('expediente-preview')
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('TASK-100F: BeneficiariosPanel — estado del expediente en la vista previa', () => {
  it.each([
    ['EN_TRAMITE', 'En trámite'],
    ['EN_EJECUCION', 'En ejecución'],
    ['CONCLUIDO', 'Concluido'],
    ['ARCHIVADO', 'Archivado'],
    ['SENTENCIA', 'Sentencia'],
    ['en_tramite', 'En trámite'],
    ['  EN_TRAMITE  ', 'En trámite'],
  ])('estado %j se muestra como «%s»', async (codigo, etiqueta) => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(expediente(codigo))
    renderPanel()

    const preview = await verificarExpediente()

    expect(preview).toHaveTextContent(`Estado: ${etiqueta}`)
    expect(preview).not.toHaveTextContent(PATRON_CODIGOS)
  })

  it('conserva los datos funcionales de la vista previa: código, número y materia', async () => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(
      expediente('EN_TRAMITE', { materia: 'Alimentos' } as Partial<ExpedienteJudicial>)
    )
    renderPanel()

    const preview = await verificarExpediente()

    expect(preview).toHaveTextContent('Expediente: 00998-2026-0-0501-JR-CI-01')
    expect(preview).toHaveTextContent('Estado: En trámite • Alimentos')
  })

  it.each(['', '   '])('un estado vacío (%j) se muestra como «No especificado»', async (codigo) => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(expediente(codigo))
    renderPanel()

    const preview = await verificarExpediente()

    expect(preview).toHaveTextContent('Estado: No especificado')
    expect(preview).toHaveTextContent('00998-2026-0-0501-JR-CI-01')
  })

  it.each([
    ['EN_REVISION_INTERNA', 'En Revision Interna'],
    ['SUSPENDIDO', 'Suspendido'],
  ])('un estado desconocido (%s) se muestra legible, sin el código interno', async (codigo, legible) => {
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(expediente(codigo))
    renderPanel()

    const preview = await verificarExpediente()

    expect(preview).toHaveTextContent(`Estado: ${legible}`)
    expect(preview).not.toHaveTextContent(codigo)
    expect(preview).not.toHaveTextContent(PATRON_CODIGOS)
  })
})

describe('TASK-100F: BeneficiariosPanel — otros estados del panel', () => {
  it.each([
    ['ACTIVO', 'Activo'],
    ['REVOCADO', 'Revocado'],
    ['INACTIVO', 'Inactivo'],
  ])('asociación creada con estado %s se muestra como «%s»', async (codigo, etiqueta) => {
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue(BEN)
    vi.spyOn(judicialService, 'getExpediente').mockResolvedValue(expediente('EN_TRAMITE'))
    vi.spyOn(judicialService, 'crearAsociacion').mockResolvedValue(asociacion(codigo))
    renderPanel()

    fireEvent.change(screen.getByLabelText(/ID de Beneficiario/i), { target: { value: '2' } })
    fireEvent.click(screen.getByRole('button', { name: /Verificar Beneficiario/i }))
    await screen.findByTestId('beneficiario-preview')
    await verificarExpediente()
    fireEvent.click(screen.getByRole('button', { name: /Crear Asociación/i }))

    expect(await screen.findByText(/Asociación confirmada por el servidor/i)).toBeInTheDocument()
    expect(screen.getByText(etiqueta)).toBeInTheDocument()
    expect(screen.queryByText(codigo)).not.toBeInTheDocument()
    // Datos funcionales conservados.
    expect(screen.getByText(/Autorizado para consulta: Sí/i)).toBeInTheDocument()
    // TASK-UX-03 (B): sin identificadores internos; se muestran los datos de negocio.
    expect(screen.getByText('00998-2026-0-0501-JR-CI-01', { selector: 'strong' })).toBeInTheDocument()
    expect(screen.queryByText('#7')).not.toBeInTheDocument()
  })

  it.each([
    ['PENDIENTE_PROVEIDO', 'Pendiente de proveído'],
    ['DISPONIBLE_COBRO', 'Disponible para cobro'],
    ['COBRADO_TOTAL', 'Cobrado total'],
    ['OBSERVADO', 'Observado'],
    ['ANULADO', 'Anulado'],
  ])('depósito consultado con estado %s se muestra como «%s»', async (codigo, etiqueta) => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(deposito(codigo))
    renderPanel()

    fireEvent.change(screen.getByLabelText(/^Número de Depósito$/i), { target: { value: 'DEP-2026-0002' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))

    const preview = await screen.findByTestId('beneficiarios-deposito-preview')
    expect(preview).toHaveTextContent(etiqueta)
    expect(preview).not.toHaveTextContent(PATRON_CODIGOS)
    // Datos funcionales conservados.
    expect(preview).toHaveTextContent('Depósito: DEP-2026-0002')
    expect(preview).toHaveTextContent('PEN 750')
    expect(preview).not.toHaveTextContent(/#\d/)
  })

  it('depósito con estado desconocido no muestra el código interno', async () => {
    vi.spyOn(judicialService, 'getDepositoByNumero').mockResolvedValue(deposito('BLOQUEADO_TEMPORAL'))
    renderPanel()

    fireEvent.change(screen.getByLabelText(/^Número de Depósito$/i), { target: { value: 'DEP-2026-0002' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar Depósito/i }))

    const preview = await screen.findByTestId('beneficiarios-deposito-preview')
    expect(preview).toHaveTextContent('Bloqueado Temporal')
    expect(preview).not.toHaveTextContent(PATRON_CODIGOS)
  })
})
