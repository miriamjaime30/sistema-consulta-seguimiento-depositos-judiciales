import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_CONCATENACION_AMBIGUA,
  conSaltoSeparador,
  editarNumeroExpediente,
  errorNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-12: hallazgo D-2 de las auditorías independientes de TASK-UX-04E-FIX-09, FIX-10 y FIX-11.
 *
 * D-2: un texto escrito que reúne varios segmentos sin separar (más de 6 caracteres: «20260501», «4444202644ABAB44»,
 * «1050A2B») estaba exento de la protección de caracteres escritos. Cualquier edición dentro o delante de él (una
 * tecla, un pegado sin separadores, un reemplazo, Retroceso o Supr) hacía que la interpretación lo repartiera de
 * nuevo por su cuenta, a veces en otro expediente completo y válido sin aviso:
 * «00999-20260501-JR-CI-01» + «A» en 11 → «00999-2026-0-A501-JR-CI-01».
 *
 * FIX-12: una concatenación solo se reparte cuando el usuario escribe un separador DENTRO de ella, y aun entonces la
 * reparación no puede completar el número mediante cortes que el usuario no escribió.
 *
 * Tablas D2_INSERCIONES y D2_BORRADOS: muestra de ediciones de un paso que FIX-11 aceptaba repartiendo una
 * concatenación (generadas con un barrido de 202 valores y selecciones de 0 a 4 caracteres). El invariante del final
 * sigue la procedencia de los caracteres por tramos y no usa la lógica de producción.
 *
 * Las pruebas del campo simulan en jsdom el orden de eventos; no sustituyen la verificación en un navegador real
 * (Opera), en un dispositivo táctil ni con un IME real.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'
const SIN_INCIDENTE = '00999-2026-0501-JR-CI-01'
const ANIO_Y_DISTRITO = '00999-20260501-JR-CI-01'

/** [valor, inicio, fin, texto insertado de una vez, valor que FIX-11 aceptaba]. */
const D2_INSERCIONES: readonly [string, number, number, string, string][] = [
  [ANIO_Y_DISTRITO, 11, 11, 'A', '00999-2026-0-A501-JR-CI-01'], // D2-A
  ['4444202644ABAB44', 0, 2, '0', '0442-0264-4-AB-A-B-44'], // D2-B
  ['2024-1050A2B-SP-PE-005', 9, 9, '1', '2024-1050-1-A2B-SP-PE-005'], // D2-C, último paso
  ['123456-1999-12AB12CD-JRXYZ-CIABC-123', 9, 13, '12', '123456-1912-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12AB12CD-JRXYZ-CIABC-123', 9, 13, '20', '123456-1920-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12AB12CD-JRXYZ-CIABC-123', 9, 13, '05', '123456-1905-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12AB12CD-JRXYZ-CIABC-123', 10, 13, '0', '123456-1990-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12AB12CD-JRXYZ-CIABC-123', 10, 13, '1', '123456-1991-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC123', 25, 29, '-', '123456-1999-12-AB12CD-JRX-IABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC123', 26, 30, '-', '123456-1999-12-AB12CD-JRXY-ABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC123', 26, 30, ' ', '123456-1999-12-AB12CD-JRXY-ABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC123', 26, 30, 'R-CI', '123456-1999-12-AB12CD-JRXYR-CIABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC123', 27, 29, '-', '123456-1999-12-AB12CD-JRXYZ-IABC-123'],
  ['44442026-44-AB-AB-44', 3, 3, '0-', '4440-4202-6-44-AB-AB-44'],
  ['44442026-44-AB-AB-44', 3, 6, '0-0501', '4440-0501-26-44-AB-AB-44'],
  ['44442026-44-AB-AB-44', 5, 7, '0-0501', '444420-0501-6-44-AB-AB-44'],
  ['00999202600501JRCI01', 14, 16, '2026', '009992-0260-05-012026-C-I-01'],
  ['00999202600501JRCI01', 17, 17, '0A', '009992-0260-05-01JRC0-A-I-01'],
  ['00999202600501JRCI01', 17, 17, '1A', '009992-0260-05-01JRC1-A-I-01'],
  ['00999202600501JRCI01', 17, 17, '1J', '009992-0260-05-01JRC1-J-I-01'],
  ['4444202644ABAB44', 0, 1, ' ', '4442-0264-4-AB-A-B-44'],
  ['4444202644ABAB44', 0, 2, '1', '1442-0264-4-AB-A-B-44'],
  ['4444202644ABAB44', 0, 2, '6', '6442-0264-4-AB-A-B-44'],
  ['4444202644ABAB44', 0, 2, '9', '9442-0264-4-AB-A-B-44'],
  ['00999-20260501-JR-CI-01', 10, 10, '0A', '00999-2026-0-A0501-JR-CI-01'],
  ['00999-20260501-JR-CI-01', 10, 12, '0A', '00999-2026-0-A01-JR-CI-01'],
  ['00999-20260501-JR-CI-01', 10, 12, '1A', '00999-2026-1-A01-JR-CI-01'],
  ['00999-20260501-JR-CI-01', 10, 12, '1J', '00999-2026-1-J01-JR-CI-01'],
  ['00999-20260501-JR-CI-01', 11, 11, '0A', '00999-2026-00-A501-JR-CI-01'],
  ['2024-1050A2B-SP-PE-005', 3, 7, '0-0501', '2020-0501-50-A2B-SP-PE-005'],
  ['2024-1050A2B-SP-PE-005', 4, 8, '0-0501', '20240-0501-0-A2B-SP-PE-005'],
  ['2024-1050A2B-SP-PE-005', 5, 5, '12', '2024-1210-50-A2B-SP-PE-005'],
  ['2024-1050A2B-SP-PE-005', 5, 5, '20', '2024-2010-50-A2B-SP-PE-005'],
  ['2024-1050A2B-SP-PE-005', 5, 5, '05', '2024-0510-50-A2B-SP-PE-005'],
  ['123456199912AB12CDJRXYZCIABC123', 0, 0, ' ', '123456-1999-12-AB12CD-JRXYZ-CIABC-123'],
  ['123456199912AB12CDJRXYZCIABC123', 1, 3, '12', '112456-1999-12-AB12CD-JRXYZ-CIABC-123'],
  ['123456199912AB12CDJRXYZCIABC123', 1, 3, '20', '120456-1999-12-AB12CD-JRXYZ-CIABC-123'],
  ['123456199912AB12CDJRXYZCIABC123', 1, 3, '05', '105456-1999-12-AB12CD-JRXYZ-CIABC-123'],
  ['123456199912AB12CDJRXYZCIABC123', 2, 3, '0', '120456-1999-12-AB12CD-JRXYZ-CIABC-123'],
  ['0001202601AY01JC1', 0, 0, '2026', '202600-0120-26-01AY01-J-C-1'],
  ['0001202601AY01JC1', 0, 2, '0', '0012-0260-1-AY01-J-C-1'],
  ['0001202601AY01JC1', 0, 2, '1', '1012-0260-1-AY01-J-C-1'],
  ['0001202601AY01JC1', 0, 2, '6', '6012-0260-1-AY01-J-C-1'],
  ['0001202601AY01JC1', 0, 2, '9', '9012-0260-1-AY01-J-C-1'],
]

/** [valor, inicio, fin, tecla, valor que FIX-11 aceptaba]. */
const D2_BORRADOS: readonly [string, number, number, 'Backspace' | 'Delete', string][] = [
  ['123456-1999-12AB12CD-JRXYZ-CIABC-123', 11, 13, 'Backspace', '123456-1999-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12AB12CD-JRXYZ-CIABC-123', 11, 13, 'Delete', '123456-1999-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12AB12CD-JRXYZ-CIABC-123', 12, 12, 'Delete', '123456-1999-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12AB12CD-JRXYZ-CIABC-123', 12, 13, 'Backspace', '123456-1999-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC123', 25, 29, 'Backspace', '123456-1999-12-AB12CD-JRX-IABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC123', 25, 29, 'Delete', '123456-1999-12-AB12CD-JRX-IABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC123', 26, 29, 'Backspace', '123456-1999-12-AB12CD-JRXY-IABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC123', 26, 29, 'Delete', '123456-1999-12-AB12CD-JRXY-IABC-123'],
  ['4444202644ABAB44', 0, 0, 'Delete', '4442-0264-4-AB-A-B-44'],
  ['4444202644ABAB44', 0, 1, 'Backspace', '4442-0264-4-AB-A-B-44'],
  ['4444202644ABAB44', 0, 1, 'Delete', '4442-0264-4-AB-A-B-44'],
  ['4444202644ABAB44', 1, 1, 'Backspace', '4442-0264-4-AB-A-B-44'],
  ['00999-20260501-JR-CI-01', 4, 7, 'Backspace', '0099-0260-501-JR-CI-01'],
  ['2024-1050A2B-SP-PE-005', 9, 9, 'Delete', '2024-1050-2-B-SP-PE-005'],
  ['123456199912AB12CDJRXYZCIABC123', 0, 3, 'Backspace', '4561-9991-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456199912AB12CDJRXYZCIABC123', 0, 3, 'Delete', '4561-9991-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456199912AB12CDJRXYZCIABC123', 1, 4, 'Backspace', '1561-9991-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456199912AB12CDJRXYZCIABC123', 1, 4, 'Delete', '1561-9991-2-AB12CD-JRXYZ-CIABC-123'],
  ['00999-202600501JRCI01', 4, 7, 'Backspace', '0099-0260-0501JRCI01'],
  ['0001202601AY01JC1', 0, 0, 'Delete', '0012-0260-1-AY01-J-C-1'],
  ['0001202601AY01JC1', 0, 1, 'Backspace', '0012-0260-1-AY01-J-C-1'],
  ['0001202601AY01JC1', 0, 1, 'Delete', '0012-0260-1-AY01-J-C-1'],
  ['0001202601AY01JC1', 1, 1, 'Backspace', '0012-0260-1-AY01-J-C-1'],
]

/** Reproducciones D-1 de la auditoría de FIX-10, aprobadas en FIX-11: [valor, inicio, fin, texto]. */
const D1_AUDITORIA: readonly [string, number, number, string][] = [
  [SIN_INCIDENTE, 6, 9, '2026'],
  [SIN_INCIDENTE, 6, 9, '2027'],
  [SIN_INCIDENTE, 6, 9, '1999'],
  [SIN_INCIDENTE, 11, 11, '0A'],
  [SIN_INCIDENTE, 11, 11, '1A'],
  [SIN_INCIDENTE, 11, 11, '1J'],
  [SIN_INCIDENTE, 11, 12, '1A'],
  [SIN_INCIDENTE, 10, 12, '1A'],
  [SIN_INCIDENTE, 11, 14, '1A'],
  [SIN_INCIDENTE, 9, 11, '1A'],
  ['00123-2024-151A2B-SP-PE-005', 11, 14, '0'],
  ['00999-2026-0-JR-CI-01', 19, 19, 'A'],
]

interface Estado {
  v: string
  s: number
  e: number
  salto: number | null
}
const en = (v: string, s: number, e = s, salto: number | null = null): Estado => ({ v, s, e, salto })
const editar = (st: Estado, crudo: string, cursor: number, suprimir = false) => {
  const opciones = { suprimir, seleccion: { inicio: st.s, fin: st.e }, saltoSeparador: st.salto }
  const r = conSaltoSeparador(st.v, crudo, cursor, opciones, editarNumeroExpediente(st.v, crudo, cursor, opciones))
  return { st: { v: r.valor, s: r.seleccionInicio, e: r.seleccionFin, salto: r.saltoSeparador ?? null }, r }
}
const insertar = (st: Estado, texto: string) =>
  editar(st, st.v.slice(0, st.s) + texto + st.v.slice(st.e), st.s + texto.length)
/** Retroceso o Supr: devuelve también el tramo [inicio, fin) que borra la tecla. */
const tecla = (st: Estado, nombre: 'Backspace' | 'Delete') => {
  const suprimir = nombre === 'Delete'
  const colapsada = st.s === st.e
  const inicio = colapsada ? (suprimir ? st.s : st.s - 1) : st.s
  const fin = colapsada ? inicio + 1 : st.e
  return { ...editar(st, st.v.slice(0, inicio) + st.v.slice(fin), inicio, suprimir), inicio, fin }
}
const completo = (v: string) => errorNumeroExpediente(v, { exigirCompleto: true }) === null

describe('TASK-UX-04E-FIX-12 (D-2): reproducciones obligatorias', () => {
  it('D2-A: «00999-20260501-JR-CI-01» + «A» en 11 se rechaza con un mensaje que explica cómo separar', () => {
    const { st, r } = insertar(en(ANIO_Y_DISTRITO, 11), 'A')
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(ANIO_Y_DISTRITO, 11))
    expect(r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    expect(st.v).not.toBe('00999-2026-0-A501-JR-CI-01')
  })

  it('D2-A: tampoco pegando «A» ni tecleando otras letras o dígitos dentro de «20260501»', () => {
    for (let p = 7; p <= 13; p += 1) {
      for (const x of ['A', 'J', '1', 'A1', '0A']) {
        const { st, r } = insertar(en(ANIO_Y_DISTRITO, p), x)
        if (r.rechazada) expect(st).toEqual(en(ANIO_Y_DISTRITO, p))
        else expect(completo(st.v)).toBe(false)
      }
    }
  })

  it('D2-B: «4444202644ABAB44» [0,2) + «0» se rechaza y conserva valor y selección', () => {
    const { st, r } = insertar(en('4444202644ABAB44', 0, 2), '0')
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en('4444202644ABAB44', 0, 2))
    expect(r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
  })

  it('D2-C: «2024-15-1A2B-SP-PE-005» [6,9) + «0», «5», «0», «1», paso a paso', () => {
    let st = en('2024-15-1A2B-SP-PE-005', 6, 9)
    // 1. El «0» reemplaza «5-1»: la selección incluía el separador, así que el usuario unió el año y el distrito.
    let paso = insertar(st, '0')
    expect(paso.r.rechazada).toBe(false)
    expect(paso.st).toEqual(en('2024-10A2B-SP-PE-005', 7, 7))
    expect(completo(paso.st.v)).toBe(false)
    st = paso.st
    // 2 y 3. Los dígitos amplían ese tramo, que sigue siendo inválido y no se reparte.
    paso = insertar(st, '5')
    expect(paso.st).toEqual(en('2024-105A2B-SP-PE-005', 8, 8))
    expect(completo(paso.st.v)).toBe(false)
    st = paso.st
    paso = insertar(st, '0')
    expect(paso.st).toEqual(en('2024-1050A2B-SP-PE-005', 9, 9))
    expect(completo(paso.st.v)).toBe(false)
    st = paso.st
    // 4. El «1» obligaría a repartir «1050A2B» en «1050-1-A2B»: se rechaza.
    paso = insertar(st, '1')
    expect(paso.r.rechazada).toBe(true)
    expect(paso.r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    expect(paso.st).toEqual(en('2024-1050A2B-SP-PE-005', 9, 9))
    expect(paso.st.v).not.toBe('2024-1050-1-A2B-SP-PE-005')
  })

  it('D2-C pegando «0501» de una vez sobre [6,9) tampoco forma un número completo', () => {
    const { st } = insertar(en('2024-15-1A2B-SP-PE-005', 6, 9), '0501')
    expect(completo(st.v)).toBe(false)
  })
})

describe('TASK-UX-04E-FIX-12 (D-2): ediciones que FIX-11 aceptaba repartiendo una concatenación', () => {
  it('las tablas no tienen filas repetidas y FIX-11 cambiaba el valor en todas', () => {
    const claves = [...D2_INSERCIONES, ...D2_BORRADOS].map((f) => f.slice(0, 4).join('|'))
    expect(new Set(claves).size).toBe(claves.length)
    for (const f of [...D2_INSERCIONES, ...D2_BORRADOS]) expect(f[4]).not.toBe(f[0])
  })

  it.each(D2_INSERCIONES)('«%s» [%i,%i) + «%s»: rechazado; no se forma «%s»', (valor, inicio, fin, texto, fix11) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(valor, inicio, fin))
    expect(r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    expect(st.v).not.toBe(fix11)
  })

  it.each(D2_BORRADOS)('«%s» [%i,%i) %s: rechazado; no se forma «%s»', (valor, inicio, fin, nombre, fix11) => {
    const { st, r } = tecla(en(valor, inicio, fin), nombre)
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe(valor)
    expect(st.v).not.toBe(fix11)
    expect(r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
  })

  it('la tabla de inserciones, tecleada carácter a carácter, tampoco llega al valor de FIX-11', () => {
    for (const [valor, inicio, fin, texto, fix11] of D2_INSERCIONES) {
      let st = en(valor, inicio, fin)
      for (const c of texto) st = insertar(st, c).st
      expect(st.v).not.toBe(fix11)
    }
  })
})

describe('TASK-UX-04E-FIX-12: la reparación con separadores explícitos sigue permitida', () => {
  it('separadores tecleados de izquierda a derecha en «00999202600501JRCI01»', () => {
    let st = en('00999202600501JRCI01', 5)
    // TASK-UX-04E-FIX-14 (H-1): el separador escrito dentro de una concatenación ya no materializa cortes automáticos
    // («2026|00…»): queda «202600501JRCI01» junto y el usuario separa el año (10). Ver TaskUx04eFix14.
    const esperados = [
      '00999-202600501JRCI01',
      '00999-2026-00501JRCI01',
      '00999-2026-0-0501JRCI01',
      '00999-2026-0-0501-JRCI01',
      COMPLETO,
    ]
    const posiciones = [5, 10, 12, 17, 20]
    for (let i = 0; i < posiciones.length; i += 1) {
      const { st: nuevo, r } = insertar(en(st.v, posiciones[i]), '-')
      expect(r.rechazada).toBe(false)
      expect(nuevo.v).toBe(esperados[i])
      st = nuevo
    }
    expect(completo(st.v)).toBe(true)
  })

  it('«Separar segmento» en 5, 12, 17 y 20', () => {
    // TASK-UX-04E-FIX-14 (H-1): el separador escrito dentro de una concatenación ya no materializa cortes automáticos
    // («2026|00…»): queda «202600501JRCI01» junto y el usuario separa el año (10). Ver TaskUx04eFix14.
    let valor = '00999202600501JRCI01'
    for (const p of [5, 10, 12, 17, 20]) {
      const r = separarSegmentoExpediente(valor, p, p)
      expect(r.rechazada).toBe(false)
      valor = r.valor
    }
    expect(valor).toBe(COMPLETO)
  })

  it.each([
    [ANIO_Y_DISTRITO, 10, 10, '-', SIN_INCIDENTE],
    [ANIO_Y_DISTRITO, 10, 10, '-0-', COMPLETO],
    [ANIO_Y_DISTRITO, 10, 10, ' 0 ', COMPLETO],
    [ANIO_Y_DISTRITO, 6, 14, '2026-0-0501', COMPLETO],
    [SIN_INCIDENTE, 11, 11, '0-', COMPLETO],
    // TASK-UX-04E-FIX-14 (H-1): sin cortes automáticos materializados; el año se separa con otro guion (ver abajo).
    ['4444202644ABAB44', 4, 4, '-', '4444-202644ABAB44'],
    ['4444-202644ABAB44', 9, 9, '-', '4444-2026-44ABAB44'],
    ['4444-2026-44ABAB44', 12, 12, '-', '4444-2026-44-ABAB44'],
    ['2024-1050A2B-SP-PE-005', 9, 9, '-1-', '2024-1050-1-A2B-SP-PE-005'],
    ['2024-1050A2B-SP-PE-005', 9, 9, '-', '2024-1050-A2B-SP-PE-005'],
    ['2024-1050-A2B-SP-PE-005', 10, 10, '1-', '2024-1050-1-A2B-SP-PE-005'],
    ['00999-2026-0-0501-JRCI01', 20, 20, '-', COMPLETO],
    ['00999-2026-0-0501-JR-CI01', 23, 23, '-', COMPLETO],
  ] as const)('«%s» [%i,%i) + «%s» → «%s»', (valor, inicio, fin, texto, esperado) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(esperado)
  })

  it('«Separar segmento» detrás del año de «00999-20260501-…» deja el distrito entero', () => {
    const r = separarSegmentoExpediente(ANIO_Y_DISTRITO, 10, 10)
    expect(r.rechazada).toBe(false)
    expect(r.valor).toBe(SIN_INCIDENTE)
  })

  it('Retroceso al final de una concatenación pegada borra el último carácter', () => {
    expect(tecla(en('4444202644ABAB44', 16), 'Backspace').st.v).toBe('4444202644ABAB4')
    expect(tecla(en('00999202600501JRCI01', 20), 'Backspace').st.v).toBe('00999202600501JRCI0')
  })
})

describe('TASK-UX-04E-FIX-12: un separador no autoriza a completar el número con cortes que el usuario no escribió', () => {
  it.each([
    // [valor, inicio, fin, texto, lo que FIX-11 aceptaba]
    [ANIO_Y_DISTRITO, 11, 11, '-', '00999-2026-0-501-JR-CI-01'],
    [ANIO_Y_DISTRITO, 11, 11, ' ', '00999-2026-0-501-JR-CI-01'],
    [ANIO_Y_DISTRITO, 12, 12, '-', '00999-2026-05-01-JR-CI-01'],
    [ANIO_Y_DISTRITO, 11, 11, '-0', '00999-2026-0-0501-JR-CI-01'],
    ['44442026-44-AB-AB-44', 3, 3, '0-', '4440-4202-6-44-AB-AB-44'],
    ['2024-1050A2B-SP-PE-005', 9, 9, '-0', '2024-1050-0-A2B-SP-PE-005'],
    ['2024-1050A2B-SP-PE-005', 8, 8, '0-', '2024-1050-0-A2B-SP-PE-005'],
    ['123456199912AB12CDJRXYZCIABC123', 0, 0, ' ', '123456-1999-12-AB12CD-JRXYZ-CIABC-123'],
    ['123456199912AB12CDJRXYZCIABC123', 31, 31, ' ', '123456-1999-12-AB12CD-JRXYZ-CIABC-123'],
  ] as const)('«%s» [%i,%i) + «%s»: rechazado; no se forma «%s»', (valor, inicio, fin, texto, fix11) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(valor, inicio, fin))
    expect(r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    expect(st.v).not.toBe(fix11)
  })

  it('«Separar segmento» dentro de «20260501» que dejaría el número completo se rechaza', () => {
    const r = separarSegmentoExpediente(ANIO_Y_DISTRITO, 11, 11)
    expect(r.rechazada).toBe(true)
    expect(r.valor).toBe(ANIO_Y_DISTRITO)
  })
})

describe('TASK-UX-04E-FIX-12: D-1 sigue protegido (reproducciones de la auditoría de FIX-10)', () => {
  it.each(D1_AUDITORIA)('«%s» [%i,%i) + «%s»: rechazado de una vez, valor y selección intactos', (valor, inicio, fin, texto) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(valor, inicio, fin))
  })

  it.each(D1_AUDITORIA)('«%s» [%i,%i) + «%s» tecleado: nunca un número completo distinto', (valor, inicio, fin, texto) => {
    let st = en(valor, inicio, fin)
    for (const c of texto) {
      st = insertar(st, c).st
      expect(completo(st.v) && st.v !== valor).toBe(false)
    }
  })
})

describe('TASK-UX-04E-FIX-12: R-1 y H-1 (FIX-09, FIX-10) siguen rechazados', () => {
  it.each([
    [6, 6, '0'],
    [9, 9, '0'],
    [6, 6, '20'],
    [12, 12, 'A'],
    [13, 13, 'A'],
    [12, 13, 'A'],
    [12, 12, '1A'],
  ] as const)('«00999-2026-0501-JR-CI-01» [%i,%i) + «%s»', (inicio, fin, texto) => {
    const { st, r } = insertar(en(SIN_INCIDENTE, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(SIN_INCIDENTE, inicio, fin))
  })
})

describe('TASK-UX-04E-FIX-12: ediciones legítimas de FIX-01 a FIX-11 siguen permitidas', () => {
  it.each([
    [SIN_INCIDENTE, 10, 10, '0', COMPLETO],
    [SIN_INCIDENTE, 10, 10, '-0', COMPLETO],
    [SIN_INCIDENTE, 11, 15, '0-0501', COMPLETO],
    [SIN_INCIDENTE, 0, SIN_INCIDENTE.length, COMPLETO, COMPLETO],
    [COMPLETO, 6, 10, '2025', '00999-2025-0-0501-JR-CI-01'],
    [COMPLETO, 9, 12, '5-1', '00999-2025-1-0501-JR-CI-01'],
    [COMPLETO, 10, 13, '-12-', '00999-2026-12-0501-JR-CI-01'],
    [COMPLETO, 13, 17, '1801', '00999-2026-0-1801-JR-CI-01'],
    [COMPLETO, 24, 26, '02', '00999-2026-0-0501-JR-CI-02'],
    ['00123-2024-15-1A2B-SP-PE-005', 6, 11, '2026', '00123-2026-15-1A2B-SP-PE-005'],
    ['0001-2020-1-12-A-B-1', 17, 19, 'A', '0001-2020-1-12-A-A-1'],
    ['00999-2026', 10, 10, '-0', '00999-2026-0'],
    ['00999-2026-0-05', 15, 15, '01-JR', '00999-2026-0-0501-JR'],
    ['', 0, 0, '000120260AY01JC1', '0001-2026-0-AY01-J-C-1'],
    ['', 0, 0, '123456199912AB12CDJRXYZCIABC123', '123456-1999-12-AB12CD-JRXYZ-CIABC-123'],
    ['00999-2026-0-0501-JR-CI01', 21, 23, 'A', '00999-2026-0-0501-JR-A-01'],
    ['00999-20260-0501-JR', 10, 10, '-', '00999-2026-0-0501-JR'],
  ] as const)('«%s» [%i,%i) + «%s» → «%s»', (valor, inicio, fin, texto, esperado) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(esperado)
  })

  it('teclear el número completo con separadores, con espacios y en minúsculas', () => {
    let st = en('', 0)
    for (const c of COMPLETO) st = insertar(st, c).st
    expect(st.v).toBe(COMPLETO)
    st = en('', 0)
    for (const c of '00999 2026 0 0501 jr ci 01') st = insertar(st, c).st
    expect(st.v).toBe(COMPLETO)
  })

  it('Retroceso y Supr en segmentos que no son concatenaciones', () => {
    expect(tecla(en(COMPLETO, 26), 'Backspace').st.v).toBe('00999-2026-0-0501-JR-CI-0')
    expect(tecla(en(SIN_INCIDENTE, 11), 'Delete').st.v).toBe('00999-2026-501-JR-CI-01')
    expect(tecla(en(SIN_INCIDENTE, 15), 'Backspace').st.v).toBe('00999-2026-050-JR-CI-01')
    expect(tecla(en(COMPLETO, 13, 17), 'Delete').st.v).toBe('00999-2026-0--JR-CI-01')
  })
})

// ------------------------------------------------- invariante independiente (no usa la lógica de producción)
const SEP = /[\s\-_./\\,]/
const COMPLETO_REGEX = /^[0-9]{4,6}-[0-9]{4}-[0-9]{1,2}-[0-9A-Z]{2,6}-[A-Z]{1,5}-[A-Z]{1,5}-[0-9]{1,3}$/
/**
 * Cortes automáticos indebidos: dos caracteres seguidos de un tramo sin separadores del texto editado que acaban en
 * segmentos distintos, con caracteres ya escritos a la derecha en ese tramo, salvo que el corte devuelva una frontera
 * que ya existía o reponga el separador que la edición borró (FIX-11). Para un segmento escrito de más de 6
 * caracteres (concatenación) el corte solo se admite si la edición escribió un separador DENTRO de él y el resultado
 * no es un número completo (FIX-12). Se mantiene la exención de FIX-10 para «letras seguidas de dígitos» («CI01»).
 */
const cortesIndebidos = (anterior: string, inicio: number, fin: number, insertado: string, resultado: string) => {
  const editado = anterior.slice(0, inicio) + insertado + anterior.slice(fin)
  const origen: number[] = []
  const tramo: number[] = []
  const ch: string[] = []
  let t = 0
  for (let i = 0; i < editado.length; i += 1) {
    if (SEP.test(editado[i])) {
      t += 1
      continue
    }
    origen.push(i < inicio ? i : i < inicio + insertado.length ? -1 : i - insertado.length + (fin - inicio))
    tramo.push(t)
    ch.push(editado[i])
  }
  const segRes: number[] = []
  let s = 0
  for (const c of resultado) {
    if (SEP.test(c)) s += 1
    else segRes.push(s)
  }
  if (segRes.length !== origen.length) return ['desconocido']
  const segAnt: number[] = []
  const inicioSeg = [0]
  s = 0
  for (let i = 0; i < anterior.length; i += 1) {
    if (SEP.test(anterior[i])) {
      s += 1
      inicioSeg.push(i + 1)
    }
    segAnt.push(s)
  }
  const textos = anterior.split(SEP)
  const out: string[] = []
  for (let k = 1; k < origen.length; k += 1) {
    if (tramo[k] !== tramo[k - 1] || segRes[k] === segRes[k - 1]) continue
    let derecha = -1
    for (let j = k; j < origen.length && tramo[j] === tramo[k]; j += 1) {
      if (origen[j] >= 0) {
        derecha = j
        break
      }
    }
    if (derecha < 0) continue
    const sd = segAnt[origen[derecha]]
    let izq = -1
    for (let j = k - 1; j >= 0 && tramo[j] === tramo[k]; j -= 1) {
      if (origen[j] >= 0) {
        izq = j
        break
      }
    }
    if (izq >= 0 && segAnt[origen[izq]] !== sd) {
      let cortes = 0
      for (let j = izq + 1; j <= derecha; j += 1) if (segRes[j] !== segRes[j - 1]) cortes += 1
      if (cortes <= sd - segAnt[origen[izq]]) continue
    }
    const ob = origen[derecha]
    let sepAntes = ob - 1
    while (sepAntes >= 0 && !SEP.test(anterior[sepAntes])) sepAntes -= 1
    if (derecha === k && ob === fin && sepAntes >= inicio) continue
    const texto = textos[sd]
    if (texto.length > 6) {
      const reparada =
        SEP.test(insertado) &&
        inicio > inicioSeg[sd] &&
        fin < inicioSeg[sd] + texto.length &&
        !COMPLETO_REGEX.test(resultado)
      if (reparada) continue
    } else {
      const digito = (c: string) => /[0-9]/.test(c)
      if (/^[A-Za-z]+[0-9]+$/.test(texto) && digito(ch[k - 1]) !== digito(ch[k])) continue
    }
    out.push(`${anterior} [${inicio},${fin}) + «${insertado}» → ${resultado}`)
  }
  return out
}

const BASES_INVARIANTE = [
  COMPLETO,
  SIN_INCIDENTE,
  ANIO_Y_DISTRITO,
  '00999202600501JRCI01',
  '00999-202600501JRCI01',
  '00999-2026-00501JRCI01',
  '4444202644ABAB44',
  '44442026-44-AB-AB-44',
  '2024-1050A2B-SP-PE-005',
  '2024-15-1A2B-SP-PE-005',
  '0099920260',
  '0001202601AY01JC1',
  '123456-1999-12AB12CD-JRXYZ-CIABC-123',
  '123456199912AB12CDJRXYZCIABC123',
]
const TEXTOS_INVARIANTE = ['0', '1', 'A', 'J', '-', ' ', '0A', '1A', '12', '2026', '0-', '-0', '-1-', '0501', 'CI-01']

describe('TASK-UX-04E-FIX-12: invariante por tramos con concatenaciones', () => {
  it('control positivo: marca todos los valores que FIX-11 aceptaba en las tablas y no marca las reparaciones', () => {
    for (const [valor, inicio, fin, texto, fix11] of D2_INSERCIONES) {
      expect(cortesIndebidos(valor, inicio, fin, texto, fix11).length).toBeGreaterThan(0)
    }
    for (const [valor, inicio, fin, nombre] of D2_BORRADOS) {
      const st = en(valor, inicio, fin)
      const colapsada = inicio === fin
      const i = colapsada ? (nombre === 'Delete' ? inicio : inicio - 1) : inicio
      const f = colapsada ? i + 1 : fin
      const fix11 = D2_BORRADOS.find((b) => b[0] === st.v && b[1] === inicio && b[2] === fin && b[3] === nombre)![4]
      expect(cortesIndebidos(valor, i, f, '', fix11).length).toBeGreaterThan(0)
    }
    expect(cortesIndebidos('44442026-44-AB-AB-44', 3, 3, '0-', '4440-4202-6-44-AB-AB-44').length).toBeGreaterThan(0)
    expect(cortesIndebidos('00999202600501JRCI01', 5, 5, '-', '00999-2026-00501JRCI01')).toEqual([])
    expect(cortesIndebidos(ANIO_Y_DISTRITO, 10, 10, '-0-', COMPLETO)).toEqual([])
  })

  it.each(BASES_INVARIANTE)('«%s»: ninguna edición aceptada de un paso corta lo escrito', (base) => {
    const indebidos: string[] = []
    let aceptadas = 0
    for (let i = 0; i <= base.length; i += 1) {
      for (let f = i; f <= Math.min(base.length, i + 4); f += 1) {
        for (const x of TEXTOS_INVARIANTE) {
          const { st, r } = insertar(en(base, i, f), x)
          if (r.rechazada || st.v === base) continue
          aceptadas += 1
          indebidos.push(...cortesIndebidos(base, i, f, x, st.v))
        }
        for (const nombre of ['Backspace', 'Delete'] as const) {
          if ((nombre === 'Backspace' && i === f && i === 0) || (nombre === 'Delete' && i === f && f === base.length)) continue
          const { st, r, inicio, fin } = tecla(en(base, i, f), nombre)
          if (r.rechazada || st.v === base) continue
          aceptadas += 1
          indebidos.push(...cortesIndebidos(base, inicio, fin, '', st.v))
        }
      }
    }
    expect(aceptadas).toBeGreaterThan(0)
    expect(indebidos).toEqual([])
  })
})

// ---------------------------------------------------------------- campo (jsdom)
const fijarValorNativo = (input: HTMLInputElement, valor: string, cursor: number, inputType: string) => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, valor)
  input.setSelectionRange(cursor, cursor)
  input.dispatchEvent(new InputEvent('input', { bubbles: true, inputType }))
}
const escribirEnCampo = (input: HTMLInputElement, c: string) => {
  const inicio = input.selectionStart ?? 0
  const fin = input.selectionEnd ?? inicio
  fireEvent.keyDown(input, { key: c })
  const v = input.value
  fijarValorNativo(input, v.slice(0, inicio) + c + v.slice(fin), inicio + 1, 'insertText')
}
const pegarEnCampo = (input: HTMLInputElement, texto: string) => {
  const inicio = input.selectionStart ?? 0
  const fin = input.selectionEnd ?? inicio
  fireEvent.paste(input)
  const v = input.value
  fijarValorNativo(input, v.slice(0, inicio) + texto + v.slice(fin), inicio + texto.length, 'insertFromPaste')
}
const borrarEnCampo = (input: HTMLInputElement, nombre: 'Backspace' | 'Delete') => {
  const s = input.selectionStart ?? 0
  const e = input.selectionEnd ?? s
  const colapsada = s === e
  const inicio = colapsada ? (nombre === 'Delete' ? s : s - 1) : s
  const fin = colapsada ? inicio + 1 : e
  fireEvent.keyDown(input, { key: nombre })
  const v = input.value
  fijarValorNativo(
    input,
    v.slice(0, inicio) + v.slice(fin),
    inicio,
    nombre === 'Delete' ? 'deleteContentForward' : 'deleteContentBackward'
  )
}
const emitidos: string[] = []
const CampoExpediente: React.FC<{ inicial: string }> = ({ inicial }) => {
  const [valor, setValor] = useState(inicial)
  return (
    <NumeroExpedienteInput
      label="Expediente"
      value={valor}
      onChange={(v) => {
        emitidos.push(v)
        setValor(v)
      }}
    />
  )
}
const campo = () => screen.getByRole('textbox', { name: /^Expediente/ }) as HTMLInputElement
const clic = (input: HTMLInputElement, inicio: number, fin = inicio) => {
  input.focus()
  fireEvent.mouseDown(input)
  input.setSelectionRange(inicio, fin)
  fireEvent.select(input)
}

describe('TASK-UX-04E-FIX-12 en el campo del número de expediente', () => {
  it.each(D2_INSERCIONES)('«%s» [%i,%i) + «%s» en el campo: valor y selección intactos, alerta y nada emitido', (valor, inicio, fin, texto) => {
    emitidos.length = 0
    render(<CampoExpediente inicial={valor} />)
    clic(campo(), inicio, fin)
    const invalidoAntes = campo().getAttribute('aria-invalid')
    if (texto.length === 1) escribirEnCampo(campo(), texto)
    else pegarEnCampo(campo(), texto)
    expect(campo().value).toBe(valor)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([inicio, fin])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_CONCATENACION_AMBIGUA)
    // `aria-invalid` refleja la validez del valor, que no cambia (algunas concatenaciones admiten una sola lectura).
    expect(campo().getAttribute('aria-invalid')).toBe(invalidoAntes)
    expect(campo().getAttribute('aria-invalid')).toBe(errorNumeroExpediente(valor) ? 'true' : 'false')
    expect(emitidos).toEqual([])
  })

  it.each(D2_BORRADOS)('«%s» [%i,%i) %s en el campo: valor intacto, alerta y nada emitido', (valor, inicio, fin, nombre) => {
    emitidos.length = 0
    render(<CampoExpediente inicial={valor} />)
    clic(campo(), inicio, fin)
    const invalidoAntes = campo().getAttribute('aria-invalid')
    borrarEnCampo(campo(), nombre)
    expect(campo().value).toBe(valor)
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_CONCATENACION_AMBIGUA)
    expect(campo().getAttribute('aria-invalid')).toBe(invalidoAntes)
    expect(campo().getAttribute('aria-invalid')).toBe(errorNumeroExpediente(valor) ? 'true' : 'false')
    expect(emitidos).toEqual([])
  })

  it('D2-C tecleado en el campo: emite los tres pasos inválidos y rechaza el «1» sin emitir un número completo', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="2024-15-1A2B-SP-PE-005" />)
    clic(campo(), 6, 9)
    for (const c of '0501') escribirEnCampo(campo(), c)
    expect(emitidos).toEqual(['2024-10A2B-SP-PE-005', '2024-105A2B-SP-PE-005', '2024-1050A2B-SP-PE-005'])
    expect(campo().value).toBe('2024-1050A2B-SP-PE-005')
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([9, 9])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_CONCATENACION_AMBIGUA)
    expect(campo()).toHaveAttribute('aria-invalid', 'true')
    expect(emitidos.some(completo)).toBe(false)
  })

  it.each(D1_AUDITORIA)('D-1 «%s» [%i,%i) + «%s» en el campo: valor y selección intactos y nada emitido', (valor, inicio, fin, texto) => {
    emitidos.length = 0
    render(<CampoExpediente inicial={valor} />)
    clic(campo(), inicio, fin)
    if (texto.length === 1) escribirEnCampo(campo(), texto)
    else pegarEnCampo(campo(), texto)
    expect(campo().value).toBe(valor)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([inicio, fin])
    expect(screen.getByRole('alert')).toBeInTheDocument()
    expect(campo()).toHaveAttribute('aria-invalid', 'true')
    expect(emitidos).toEqual([])
  })

  it('reparación en el campo: guion detrás del año y «0-» delante de «0501» completan el número', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial={ANIO_Y_DISTRITO} />)
    clic(campo(), 10)
    escribirEnCampo(campo(), '-')
    expect(campo().value).toBe(SIN_INCIDENTE)
    clic(campo(), 11)
    pegarEnCampo(campo(), '0-')
    expect(campo().value).toBe(COMPLETO)
    expect(emitidos).toEqual([SIN_INCIDENTE, COMPLETO])
    expect(campo()).toHaveAttribute('aria-invalid', 'false')
  })

  it('reparación en el campo con «Separar segmento» en una concatenación pegada', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="00999202600501JRCI01" />)
    // TASK-UX-04E-FIX-14 (H-1): el separador escrito dentro de una concatenación ya no materializa cortes automáticos
    // («2026|00…»): queda «202600501JRCI01» junto y el usuario separa el año (10). Ver TaskUx04eFix14.
    for (const p of [5, 10, 12, 17, 20]) {
      clic(campo(), p)
      fireEvent.click(screen.getByRole('button', { name: /separar segmento/i }))
    }
    expect(campo().value).toBe(COMPLETO)
    expect(emitidos[emitidos.length - 1]).toBe(COMPLETO)
  })

  it('Retroceso al final de una concatenación pegada sigue funcionando en el campo', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial="4444202644ABAB44" />)
    clic(campo(), 16)
    borrarEnCampo(campo(), 'Backspace')
    expect(campo().value).toBe('4444202644ABAB4')
    expect(emitidos).toEqual(['4444202644ABAB4'])
  })
})
