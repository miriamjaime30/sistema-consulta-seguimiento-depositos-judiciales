import { describe, expect, it } from 'vitest'
import { construirLineaDeTiempo } from '../utils/lineaTiempoAsociacion'
import type { AsociacionBeneficiario, SolicitudCambio } from '../types/expediente.types'

/** TASK-UX-03C (D7, D8): la línea de tiempo muestra solo hechos registrados y separa lo que no se puede reconstruir. */

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`

const asociacion = (cambios: Partial<AsociacionBeneficiario>): AsociacionBeneficiario => ({
  idRelacion: 5,
  idBeneficiario: 30,
  idExpediente: 40,
  relacionExpediente: 'DEMANDANTE',
  fechaInicio: '2026-01-10T15:00:00Z',
  fechaFin: null,
  estadoAsociacion: 'ACTIVO',
  autorizado: true,
  creadoEn: '2026-01-10T15:00:00Z',
  idUsuarioRegistra: uuid(1),
  ...cambios,
})

const solicitud = (cambios: Partial<SolicitudCambio>): SolicitudCambio => ({
  idSolicitudCambio: 70,
  idRelacion: 5,
  idUsuarioRegistra: uuid(1),
  tipoCambio: 'REVOCACION_ASOCIACION',
  datosPropuestos: JSON.stringify({ motivo: 'Resolución N.° 12' }),
  estadoSolicitud: 'PENDIENTE',
  fechaRegistro: '2026-02-01T15:00:00Z',
  ...cambios,
})

const titulos = (a: AsociacionBeneficiario, s: SolicitudCambio[] = []) =>
  construirLineaDeTiempo(a, s).eventos.map((e) => e.titulo)

describe('TASK-UX-03C (D7): fin de la asociación solo cuando terminó efectivamente', () => {
  it('una asociación ACTIVA con fechaFin futura planificada no muestra un evento de fin', () => {
    const resultado = construirLineaDeTiempo(asociacion({ estadoAsociacion: 'ACTIVO', fechaFin: '2099-12-31T00:00:00Z' }), [])
    expect(resultado.eventos.map((e) => e.clave)).toEqual(['alta'])
    expect(resultado.historialIncompleto).toEqual([])
  })

  it('una asociación ACTIVA con fechaFin pasada tampoco se presenta como terminada', () => {
    expect(titulos(asociacion({ estadoAsociacion: 'ACTIVO', fechaFin: '2026-01-20T00:00:00Z' }))).not.toContainEqual(
      expect.stringMatching(/Fin de la asociación/)
    )
  })

  it('una asociación REVOCADA muestra el fin con su actor y motivo', () => {
    const { eventos } = construirLineaDeTiempo(
      asociacion({
        estadoAsociacion: 'REVOCADO',
        fechaFin: '2026-03-01T15:00:00Z',
        idUsuarioRevoca: uuid(2),
        motivoDesvinculacion: 'Resolución N.° 12',
      }),
      []
    )
    const fin = eventos.find((e) => e.clave === 'fin')
    expect(fin?.titulo).toMatch(/^Fin de la asociación \(estado: Revocad[oa]\)$/)
    expect(fin?.usuario).toBe(uuid(2))
    expect(fin?.detalle).toBe('Resolución N.° 12')
  })

  it('una asociación INACTIVA muestra el fin; sin actor registrado lo indica sin inferirlo', () => {
    const { eventos } = construirLineaDeTiempo(
      asociacion({ estadoAsociacion: 'INACTIVO', fechaFin: '2026-03-01T15:00:00Z', idUsuarioRevoca: null }),
      []
    )
    const fin = eventos.find((e) => e.clave === 'fin')
    expect(fin?.titulo).toMatch(/^Fin de la asociación \(estado: Inactiv[oa]\)$/)
    expect(fin?.usuario).toBeNull()
    expect(fin?.actorNoRegistrado).toBe(true)
  })

  it('una asociación terminada sin fecha de fin lo informa como historial incompleto, sin inventar la fecha', () => {
    const resultado = construirLineaDeTiempo(asociacion({ estadoAsociacion: 'REVOCADO', fechaFin: null }), [])
    expect(resultado.eventos.map((e) => e.clave)).toEqual(['alta'])
    expect(resultado.historialIncompleto).toEqual([expect.stringMatching(/no consta la fecha en que terminó/)])
  })
})

describe('TASK-UX-03C (D8): no se infieren actores ni se presenta la última ronda como historia completa', () => {
  it('la subsanación sin idUsuarioSubsana no se atribuye al registrador', () => {
    const { eventos, historialIncompleto } = construirLineaDeTiempo(asociacion({}), [
      solicitud({
        estadoSolicitud: 'PENDIENTE',
        fechaObservacion: '2026-02-05T15:00:00Z',
        idUsuarioObserva: uuid(2),
        motivoObservacion: 'Adjunte la resolución',
        fechaSubsanacion: '2026-02-10T15:00:00Z',
        respuestaSubsanacion: 'Se adjunta',
        idUsuarioSubsana: null,
        rondaRevision: 2,
      }),
    ])
    const subsanacion = eventos.find((e) => e.clave === 'sol-70-subsanacion')
    expect(subsanacion?.usuario).toBeNull()
    expect(subsanacion?.actorNoRegistrado).toBe(true)
    expect(subsanacion?.usuario).not.toBe(uuid(1))
    expect(historialIncompleto).toContainEqual(expect.stringMatching(/no registró qué usuario subsanó/))
  })

  it('la subsanación con idUsuarioSubsana se atribuye a ese usuario y no genera advertencia de actor', () => {
    const { eventos, historialIncompleto } = construirLineaDeTiempo(asociacion({}), [
      solicitud({ fechaSubsanacion: '2026-02-10T15:00:00Z', idUsuarioSubsana: uuid(3), rondaRevision: 1 }),
    ])
    expect(eventos.find((e) => e.clave === 'sol-70-subsanacion')?.usuario).toBe(uuid(3))
    expect(historialIncompleto).toEqual([])
  })

  it('con varias rondas, marca la última observación como tal y advierte que las anteriores no se reconstruyen', () => {
    const { eventos, historialIncompleto } = construirLineaDeTiempo(asociacion({}), [
      solicitud({
        fechaObservacion: '2026-02-05T15:00:00Z',
        idUsuarioObserva: uuid(2),
        fechaSubsanacion: '2026-02-10T15:00:00Z',
        idUsuarioSubsana: uuid(1),
        rondaRevision: 3,
      }),
    ])
    expect(eventos.map((e) => e.titulo)).toEqual([
      'Registro de la asociación (DEMANDANTE)',
      expect.stringMatching(/solicitud registrada$/),
      expect.stringMatching(/solicitud observada \(última observación registrada\)$/),
      expect.stringMatching(/observación subsanada \(última subsanación registrada\)$/),
    ])
    expect(historialIncompleto).toEqual([
      expect.stringMatching(/Solicitud #70: tuvo 3 rondas de revisión.*las 2 rondas anteriores no pueden reconstruirse/),
    ])
  })

  it('con una sola ronda no añade advertencias ni calificativos', () => {
    const { eventos, historialIncompleto } = construirLineaDeTiempo(asociacion({}), [
      solicitud({ fechaObservacion: '2026-02-05T15:00:00Z', idUsuarioObserva: uuid(2), rondaRevision: 1 }),
    ])
    expect(eventos.find((e) => e.clave === 'sol-70-observacion')?.titulo).toMatch(/solicitud observada$/)
    expect(historialIncompleto).toEqual([])
  })

  it('los eventos quedan en orden cronológico', () => {
    const { eventos } = construirLineaDeTiempo(
      asociacion({ estadoAsociacion: 'REVOCADO', fechaFin: '2026-03-01T15:00:00Z', idUsuarioRevoca: uuid(2) }),
      [
        solicitud({
          estadoSolicitud: 'APROBADA',
          fechaValidacion: '2026-02-20T15:00:00Z',
          idUsuarioValida: uuid(2),
        }),
      ]
    )
    expect(eventos.map((e) => e.clave)).toEqual(['alta', 'sol-70-registro', 'sol-70-resolucion', 'fin'])
  })
})
