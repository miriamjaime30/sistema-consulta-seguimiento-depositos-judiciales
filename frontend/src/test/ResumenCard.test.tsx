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

    expect(screen.getByText('Expediente Judicial #120501')).toBeInTheDocument()
    expect(screen.getByText('00123-2024-0-0501-JR-CI-01')).toBeInTheDocument()
    expect(screen.getByText('EN_TRAMITE')).toBeInTheDocument()
    expect(screen.getByText('INDEMNIZACION POR DAÑOS')).toBeInTheDocument()
    expect(screen.getByText('Historial Causal Íntegro (Sin Gaps)')).toBeInTheDocument()
  })

  it('debe alertar cuando se detecten anomalías en el expediente', () => {
    const resumenConAnomalia: ExpedienteResumen = {
      ...mockResumen,
      tieneAnomalias: true,
      esHistorialCompleto: false,
    }

    render(<ResumenCard resumen={resumenConAnomalia} />)

    expect(screen.getByText('Anomalías Detectadas')).toBeInTheDocument()
    expect(screen.getByText('Historial con Saltos Causalmente Observados')).toBeInTheDocument()
  })
})
