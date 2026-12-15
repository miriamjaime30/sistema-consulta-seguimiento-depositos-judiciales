import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  enmascararDni,
  esDniValido,
  normalizarDni,
  normalizarNumeroOficial,
  parsePositiveId,
} from '../utils/identificadores'
import { judicialService } from '../services/judicial.service'
import { apiClient } from '../services/api.client'

/**
 * TASK-94 · Bloque 0: utilidades compartidas de identificadores y soporte de cancelación.
 */
describe('TASK-94 B0: parsePositiveId', () => {
  it.each([
    ['1', 1],
    ['42', 42],
    ['  7  ', 7],
    ['0001', 1],
    [String(Number.MAX_SAFE_INTEGER), Number.MAX_SAFE_INTEGER],
  ])('acepta el entero positivo seguro %j', (entrada, esperado) => {
    expect(parsePositiveId(entrada)).toBe(esperado)
  })

  it.each([
    '',
    '   ',
    '12abc',
    'abc',
    '0',
    '000',
    '-1',
    '+5',
    '1.5',
    '1,5',
    '1e3',
    '0x10',
    '1 2',
    '９', // dígito de ancho completo
    '9007199254740992', // MAX_SAFE_INTEGER + 1
    '99999999999999999999',
  ])('rechaza la entrada inválida %j', (entrada) => {
    expect(parsePositiveId(entrada)).toBeNull()
  })

  it('valida también entradas numéricas', () => {
    expect(parsePositiveId(3)).toBe(3)
    expect(parsePositiveId(0)).toBeNull()
    expect(parsePositiveId(-2)).toBeNull()
    expect(parsePositiveId(1.5)).toBeNull()
    expect(parsePositiveId(Number.NaN)).toBeNull()
    expect(parsePositiveId(Number.POSITIVE_INFINITY)).toBeNull()
    expect(parsePositiveId(Number.MAX_SAFE_INTEGER + 1)).toBeNull()
    expect(parsePositiveId(null)).toBeNull()
    expect(parsePositiveId(undefined)).toBeNull()
  })
})

describe('TASK-94 B0: DNI', () => {
  it('normaliza recortando solo los extremos', () => {
    expect(normalizarDni('  12345678 ')).toBe('12345678')
    expect(normalizarDni('1234 5678')).toBe('1234 5678')
  })

  it.each(['12345678', ' 12345678 '])('acepta el DNI %j', (dni) => {
    expect(esDniValido(dni)).toBe(true)
  })

  it.each(['', '1234567', '123456789', '1234 5678', '1234567a', '-1234567'])('rechaza el DNI %j', (dni) => {
    expect(esDniValido(dni)).toBe(false)
  })

  it('enmascara mostrando únicamente los últimos cuatro dígitos', () => {
    expect(enmascararDni('12345678')).toBe('****5678')
    expect(enmascararDni(' 87654321 ')).toBe('****4321')
    expect(enmascararDni('1234')).toBe('****')
    expect(enmascararDni('')).toBe('****')
    expect(enmascararDni(null)).toBe('****')
    expect(enmascararDni('12345678')).not.toContain('1234')
  })
})

describe('TASK-94 B0: números oficiales', () => {
  it('recorta espacios sin alterar el formato ni las mayúsculas', () => {
    expect(normalizarNumeroOficial('  DEP 2026/01 ')).toBe('DEP 2026/01')
    expect(normalizarNumeroOficial('exp-2026-0001')).toBe('exp-2026-0001')
  })
})

describe('TASK-94 B0: AbortSignal opcional en judicial.service', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('propaga la señal a las consultas GET sin cambiar las rutas', async () => {
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValue([] as never)
    const signal = new AbortController().signal

    await judicialService.getVersionVigenteDeposito(1, signal)
    await judicialService.getBeneficiario(2, signal)
    await judicialService.getAsociacion(3, signal)
    await judicialService.getAsociacionesByExpediente(4, signal)
    await judicialService.getAsociacionHistorial(5, 6, signal)
    await judicialService.getSolicitudesByAsociacion(7, signal)
    await judicialService.getActuacionesSolicitud(8, signal)

    expect(getSpy.mock.calls).toEqual([
      ['/depositos/1/version-vigente', undefined, signal],
      ['/beneficiarios/2', undefined, signal],
      ['/asociaciones/3', undefined, signal],
      ['/asociaciones/expediente/4', undefined, signal],
      ['/asociaciones/historial?idBeneficiario=5&idExpediente=6', undefined, signal],
      ['/solicitudes-cambio/asociacion/7', undefined, signal],
      ['/solicitudes-cambio/8/actuaciones', undefined, signal],
    ])
  })

  it('mantiene la compatibilidad cuando no se pasa señal', async () => {
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValue({} as never)
    await judicialService.getBeneficiario(2)
    await judicialService.getAsociacionHistorial(5, 6)
    expect(getSpy).toHaveBeenNthCalledWith(1, '/beneficiarios/2', undefined, undefined)
    expect(getSpy).toHaveBeenNthCalledWith(
      2,
      '/asociaciones/historial?idBeneficiario=5&idExpediente=6',
      undefined,
      undefined
    )
  })
})
