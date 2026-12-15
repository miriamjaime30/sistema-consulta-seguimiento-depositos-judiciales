import { describe, it, expect } from 'vitest'
import { render, screen } from '@testing-library/react'
import { TimelineView } from '../components/judicial/TimelineView'
import { ExpedienteTimeline } from '../types/expediente.types'

describe('TimelineView (Alineado con ExpedienteVersionDto.java)', () => {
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
        version: 1,
        numeroExpediente: '00123-2024-0-0501-JR-CI-01',
        distritoJudicial: 'AYAC',
        tipoOrgano: 'JE',
        especialidad: 'CIVIL',
        numeroJuzgado: '01',
        estado: 'EN_TRAMITE',
        materia: 'INDEMNIZACION',
        fechaRegistro: '2026-11-20T10:00:00Z',
        fechaActualizacion: '2026-11-20T10:00:00Z',
        causalStatus: 'PROCESADO',
      },
      {
        version: 2,
        numeroExpediente: '00123-2024-0-0501-JR-CI-01',
        distritoJudicial: 'AYAC',
        tipoOrgano: 'JE',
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

  it('debe renderizar el historial de versiones usando el campo real version del DTO', () => {
    render(<TimelineView timeline={mockTimeline} />)

    expect(screen.getByText('Historial del expediente')).toBeInTheDocument()
    expect(screen.getByText('2 actualizaciones registradas')).toBeInTheDocument()
    expect(screen.getByText('Actualización N.º 1')).toBeInTheDocument()
    expect(screen.getByText('Actualización N.º 2')).toBeInTheDocument()
    expect(screen.getByText('En trámite')).toBeInTheDocument()
    expect(screen.getByText('En ejecución')).toBeInTheDocument()
    // Códigos crudos y estado interno de procesamiento no visibles.
    expect(screen.queryByText(/EN_TRAMITE|EN_EJECUCION|PROCESADO/)).not.toBeInTheDocument()
    expect(screen.queryByText(/^v[0-9]+$/)).not.toBeInTheDocument()
  })

  it('debe alertar ante discontinuidad causal (gaps en versiones)', () => {
    const gapTimeline: ExpedienteTimeline = {
      ...mockTimeline,
      historialCompleto: false,
      versionesFaltantes: [3, 4],
    }

    render(<TimelineView timeline={gapTimeline} />)

    expect(screen.getByRole('alert')).toBeInTheDocument()
    expect(screen.getByRole('alert')).toHaveTextContent('Historial incompleto: faltan 2 actualizaciones del expediente en el historial registrado.')
    expect(screen.queryByText(/causal|proyección|versiones/i)).not.toBeInTheDocument()
  })
})
