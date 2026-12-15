import { describe, it, expect } from 'vitest'
import {
  NO_DISPONIBLE,
  etiquetaEstadoRecepcion,
  etiquetaSeveridadAnomalia,
  etiquetaTipoAnomalia,
  etiquetaTipoRegistro,
} from '../utils/etiquetasDiagnostico'

/** TASK-105 (H7): etiquetas del diagnóstico de eventos. */

const vacios = [null, undefined, '', '   ']

describe('TASK-105: etiquetaEstadoRecepcion', () => {
  it.each([
    ['RESERVADO', 'Recibido'],
    ['VALIDADO', 'Validado'],
    ['EN_PROCESO', 'En procesamiento'],
    ['PROCESADO', 'Procesado'],
    ['ANOMALO', 'Con anomalía'],
    ['DESCARTADO', 'Descartado'],
    ['  procesado  ', 'Procesado'],
  ])('%j → %s', (codigo, etiqueta) => {
    expect(etiquetaEstadoRecepcion(codigo)).toBe(etiqueta)
  })

  it('un estado desconocido se presenta con una etiqueta neutral, sin el código', () => {
    expect(etiquetaEstadoRecepcion('EN_CUARENTENA')).toBe('Estado no reconocido')
  })

  it.each(vacios)('un estado vacío (%j) se presenta como «No disponible»', (valor) => {
    expect(etiquetaEstadoRecepcion(valor)).toBe(NO_DISPONIBLE)
  })
})

describe('TASK-105: etiquetaTipoAnomalia', () => {
  it.each([
    ['MALFORMED_PAYLOAD', 'Mensaje con formato no válido'],
    ['DESBORDAMIENTO_IEEE754', 'Valor numérico fuera de rango'],
    ['VIOLACION_SCHEMA_ECST', 'Estructura del evento no válida'],
    ['COLISION_IDENTIDAD', 'Identificador repetido con contenido distinto'],
    ['REINTENTOS_AGOTADOS', 'Reintentos de procesamiento agotados'],
    ['CONFLICTO_CAUSAL_VERSION', 'Conflicto de versión del registro'],
    ['malformed_payload', 'Mensaje con formato no válido'],
  ])('%j → %s', (codigo, etiqueta) => {
    expect(etiquetaTipoAnomalia(codigo)).toBe(etiqueta)
  })

  it('un tipo desconocido se presenta con una etiqueta neutral, sin el código', () => {
    expect(etiquetaTipoAnomalia('ANOMALIA_FUTURA')).toBe('Tipo de anomalía no reconocido')
  })

  it.each(vacios)('un tipo vacío (%j) se presenta como «No especificada»', (valor) => {
    expect(etiquetaTipoAnomalia(valor)).toBe('No especificada')
  })
})

describe('TASK-105: etiquetaSeveridadAnomalia', () => {
  it.each([
    ['CRITICA', 'Crítica'],
    ['ALTA', 'Alta'],
    ['MEDIA', 'Media'],
    ['BAJA', 'Baja'],
    [' baja ', 'Baja'],
  ])('%j → %s', (codigo, etiqueta) => {
    expect(etiquetaSeveridadAnomalia(codigo)).toBe(etiqueta)
  })

  it('una severidad desconocida se presenta con una etiqueta neutral', () => {
    expect(etiquetaSeveridadAnomalia('URGENTE')).toBe('Severidad no reconocida')
  })

  it.each(vacios)('una severidad vacía (%j) se presenta como «No disponible»', (valor) => {
    expect(etiquetaSeveridadAnomalia(valor)).toBe(NO_DISPONIBLE)
  })
})

describe('TASK-105: etiquetaTipoRegistro', () => {
  it.each([
    ['expediente', 'Expediente'],
    ['EXPEDIENTE', 'Expediente'],
    ['deposito_judicial', 'Depósito judicial'],
    ['solicitud_cambio', 'Solicitud de cambio'],
  ])('%j → %s', (codigo, etiqueta) => {
    expect(etiquetaTipoRegistro(codigo)).toBe(etiqueta)
  })

  it('un tipo desconocido se presenta con una etiqueta neutral', () => {
    expect(etiquetaTipoRegistro('beneficiario')).toBe('Tipo de registro no reconocido')
  })

  it.each(vacios)('un tipo vacío (%j) se presenta como «No disponible»', (valor) => {
    expect(etiquetaTipoRegistro(valor)).toBe(NO_DISPONIBLE)
  })
})
