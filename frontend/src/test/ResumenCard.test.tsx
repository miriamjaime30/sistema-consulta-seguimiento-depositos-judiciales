import { describe, it, expect } from 'vitest'
import { render, screen } from '@testing-library/react'
import { ResumenCard } from '../components/judicial/ResumenCard'
import { ExpedienteResumen } from '../types/expediente.types'

describe('ResumenCard', () => {
  const mockResumen: ExpedienteResumen = {
    expedienteId: 120501,
    numeroExpediente: '00123-2024-0-0501-JR-CI-01',
    distritoJudicial: 'Distrito Judicial de Ayacucho',
    tipoOrgano: 'JUZGADO ESPECIALIZADO',
    especialidad: 'CIVIL',
    numeroJuzgado: '01',
    estadoActual: 'EN_TRAMITE',
    materia: 'INDEMNIZACION POR DAÑOS',
    fechaRegistro: '2026-11-20T10:00:00Z',
    fechaUltimaActualizacion: '2026-11-21T10:00:00Z',
    ultimaVersion: 2,
    totalVersiones: 2,
    primeraVersion: 1,
    esHistorialCompleto: true,
    tieneAnomalias: false,
  }

  it('debe mostrar los datos consolidados y el badge de estado', () => {
    render(<ResumenCard resumen={mockResumen} />)

    expect(screen.getByText('Datos del expediente')).toBeInTheDocument()
    expect(screen.getByText('Código interno: 120501')).toBeInTheDocument()
    expect(screen.getByText('00123-2024-0-0501-JR-CI-01')).toBeInTheDocument()
    expect(screen.getByText('En trámite')).toBeInTheDocument()
    expect(screen.getByText('INDEMNIZACION POR DAÑOS')).toBeInTheDocument()
    expect(screen.getByText('No se detectan actualizaciones faltantes en el historial registrado')).toBeInTheDocument()
    expect(screen.queryByText(/Expediente Judicial #|EN_TRAMITE|Íntegro|Sin Gaps|Versión Actual/i)).not.toBeInTheDocument()
  })

  it('debe alertar cuando se detecten anomalías en el expediente', () => {
    const resumenConAnomalia: ExpedienteResumen = {
      ...mockResumen,
      tieneAnomalias: true,
      esHistorialCompleto: false,
    }

    render(<ResumenCard resumen={resumenConAnomalia} />)

    expect(screen.getByText('Se registraron observaciones en el procesamiento de este historial')).toBeInTheDocument()
    expect(screen.getByText('Faltan actualizaciones en el historial registrado')).toBeInTheDocument()
    expect(screen.queryByText(/Causalmente|Anomalías Detectadas/i)).not.toBeInTheDocument()
  })

  it('TASK-90 C16: muestra los datos institucionales reales recibidos del API', () => {
    render(<ResumenCard resumen={mockResumen} />)

    expect(screen.getByText('Distrito Judicial de Ayacucho')).toBeInTheDocument()
    expect(screen.getByText('JUZGADO ESPECIALIZADO')).toBeInTheDocument()
    expect(screen.getByText('CIVIL')).toBeInTheDocument()
    expect(screen.getByText('Juzgado N° 01')).toBeInTheDocument()
    expect(screen.queryByText('No registrado')).not.toBeInTheDocument()
  })

  it.each([
    ['vacíos', ''],
    ['solo con espacios', '   '],
  ])('TASK-90 C16: muestra «No registrado» y nunca valores ficticios cuando los datos institucionales están %s', (_caso, valor) => {
    const resumenSinDatos: ExpedienteResumen = {
      ...mockResumen,
      distritoJudicial: valor,
      tipoOrgano: valor,
      especialidad: valor,
      numeroJuzgado: valor,
    }

    const { container } = render(<ResumenCard resumen={resumenSinDatos} />)

    // Distrito, tipo de órgano, especialidad y órgano jurisdiccional.
    expect(screen.getAllByText('No registrado')).toHaveLength(4)
    const texto = container.textContent ?? ''
    expect(texto).not.toMatch(/Juzgado Especializado/i)
    expect(texto).not.toMatch(/Civil/i)
    expect(texto).not.toMatch(/Sede Central/i)
    expect(texto).not.toMatch(/Distrito Judicial de Ayacucho/i)
    expect(texto).not.toMatch(/Juzgado N°/)
  })

  it('TASK-90 C16: tolera datos institucionales nulos sin inventar valores', () => {
    const resumenNulo = {
      ...mockResumen,
      distritoJudicial: null,
      tipoOrgano: undefined,
      especialidad: null,
      numeroJuzgado: undefined,
    } as unknown as ExpedienteResumen

    const { container } = render(<ResumenCard resumen={resumenNulo} />)

    expect(screen.getAllByText('No registrado')).toHaveLength(4)
    expect(container.textContent ?? '').not.toMatch(/Juzgado Especializado|Civil|Sede Central/i)
  })
})
