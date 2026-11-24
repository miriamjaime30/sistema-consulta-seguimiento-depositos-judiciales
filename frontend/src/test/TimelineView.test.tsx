import { describe, it, expect } from 'vitest'
import { render, screen } from '@testing-library/react'
import { TimelineView } from '../components/judicial/TimelineView'
import { ExpedienteTimeline } from '../types/expediente.types'

describe('TimelineView', () => {
  const mockTimeline: ExpedienteTimeline = {
    expedienteId: 120501,
    numeroExpediente: '00123-2024-0-0501-JR-CI-01',
    totalVersionesRegistradas: 2,
    primeraVersionRegistrada: 1,
    ultimaVersionRegistrada: 2,
    historialCompleto: true,
    versionesFaltantes: [],
    versionesFaltantesTruncadas: false,
    totalVersionesFaltantes: 0,
    versiones: [
      {
        aggregateVersion: 1,
        numeroExpediente: '00123-2024-0-0501-JR-CI-01',
        distritoJudicial: '0501',
        tipoOrgano: 'JUZGADO ESPECIALIZADO',
        especialidad: 'CIVIL',
        numeroJuzgado: '01',
        estado: 'EN_TRAMITE',
        materia: 'INDEMNIZACION',
        fechaRegistro: '2026-11-20T10:00:00Z',
        fechaActualizacion: '2026-11-20T10:00:00Z',
        causalStatus: 'PROCESADO',
      },
      {
        aggregateVersion: 2,
        numeroExpediente: '00123-2024-0-0501-JR-CI-01',
        distritoJudicial: '0501',
        tipoOrgano: 'JUZGADO ESPECIALIZADO',
        especialidad: 'CIVIL',
        numeroJuzgado: '01',
        estado: 'EN_EJECUCION',
        materia: 'INDEMNIZACION',
        fechaRegistro: '2026-11-20T10:00:00Z',
        fechaActualizacion: '2026-11-21T10:00:00Z',
        causalStatus: 'PROCESADO',
      },
    ],
  }

  it('debe renderizar el historial de versiones en orden ascendente con sus estados', () => {
    render(<TimelineView timeline={mockTimeline} />)

    expect(screen.getByText('Línea de Tiempo Jurisdiccional')).toBeInTheDocument()
    expect(screen.getByText('2 evento(s) registrado(s)')).toBeInTheDocument()
    expect(screen.getByText('v1')).toBeInTheDocument()
    expect(screen.getByText('v2')).toBeInTheDocument()
    expect(screen.getAllByText('EN_TRAMITE').length).toBeGreaterThan(0)
    expect(screen.getAllByText('EN_EJECUCION').length).toBeGreaterThan(0)
  })

  it('debe alertar ante discontinuidad causal (gaps en versiones)', () => {
    const gapTimeline: ExpedienteTimeline = {
      ...mockTimeline,
      historialCompleto: false,
      versionesFaltantes: [3, 4],
    }

    render(<TimelineView timeline={gapTimeline} />)

    expect(screen.getByRole('alert')).toBeInTheDocument()
    expect(screen.getByText(/Discontinuidad causal detectada/i)).toBeInTheDocument()
    expect(screen.getByText(/Faltan las versiones 3, 4/i)).toBeInTheDocument()
  })
})
