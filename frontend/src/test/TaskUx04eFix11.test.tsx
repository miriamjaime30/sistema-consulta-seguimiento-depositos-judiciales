import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_CONCATENACION_AMBIGUA,
  MENSAJE_SEPARACION_AUTOMATICA_ALTERA,
  MENSAJE_SEPARACION_AUTOMATICA_DELANTE,
  conSaltoSeparador,
  editarNumeroExpediente,
  errorNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-11: hallazgo D-1 (severidad alta) de la auditoría independiente de TASK-UX-04E-FIX-10.
 *
 * D-1: la protección de FIX-09/FIX-10 solo comparaba pares de caracteres ya escritos. Cuando lo nuevo (un pegado, el
 * reemplazo de una selección o una tecla) quedaba delante de caracteres ya escritos sin separador entre ellos, el
 * separador automático cortaba dentro de ese tramo y producía otro expediente completo y válido, sin aviso:
 * «00999-2026-0501-JR-CI-01» + pegar «0A» en 11 → «00999-2026-0-A0501-JR-CI-01»; seleccionar «202» y pegar «2026» →
 * «00999-2026-6-0501-JR-CI-01».
 *
 * Tabla D1: las reproducciones de la auditoría y una muestra de casos adversariales que FIX-10 aceptaba con un
 * resultado completo y válido (selecciones de 0 a 5 caracteres, reemplazos, pegados parciales, inserciones, y bases
 * con segmentos que faltan, sobran o están concatenados). El invariante del final sigue la procedencia de los
 * caracteres por TRAMOS del texto editado, no por pares, y no usa la lógica de producción.
 *
 * D-2 (concatenaciones de más de 6 caracteres) queda fuera del alcance: se comprueba que FIX-11 no lo cambia.
 * Las pruebas del campo simulan en jsdom el orden de eventos; no sustituyen la verificación en un navegador real
 * (Opera), en un dispositivo táctil ni con un IME real.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'
const SIN_INCIDENTE = '00999-2026-0501-JR-CI-01'
const SEPARACION = [MENSAJE_SEPARACION_AUTOMATICA_ALTERA, MENSAJE_SEPARACION_AUTOMATICA_DELANTE]

/** Las primeras filas de la tabla son las reproducciones de la auditoría de FIX-10. */
const AUDITORIA = 12
/** [valor, inicio, fin, texto insertado de una vez, valor que FIX-10 aceptaba ('' si ya lo rechazaba)]. */
const D1: readonly [string, number, number, string, string][] = [
  ['00999-2026-0501-JR-CI-01', 6, 9, '2026', '00999-2026-6-0501-JR-CI-01'], // auditoría
  ['00999-2026-0501-JR-CI-01', 6, 9, '2027', '00999-2027-6-0501-JR-CI-01'], // auditoría
  ['00999-2026-0501-JR-CI-01', 6, 9, '1999', '00999-1999-6-0501-JR-CI-01'], // auditoría
  ['00999-2026-0501-JR-CI-01', 11, 11, '0A', '00999-2026-0-A0501-JR-CI-01'], // auditoría
  ['00999-2026-0501-JR-CI-01', 11, 11, '1A', '00999-2026-1-A0501-JR-CI-01'], // auditoría
  ['00999-2026-0501-JR-CI-01', 11, 11, '1J', '00999-2026-1-J0501-JR-CI-01'], // auditoría
  ['00999-2026-0501-JR-CI-01', 11, 12, '1A', '00999-2026-1-A501-JR-CI-01'], // auditoría
  ['00999-2026-0501-JR-CI-01', 10, 12, '1A', '00999-2026-1-A501-JR-CI-01'], // auditoría
  ['00999-2026-0501-JR-CI-01', 11, 14, '1A', '00999-2026-1-A1-JR-CI-01'], // auditoría
  ['00999-2026-0501-JR-CI-01', 9, 11, '1A', ''], // auditoría
  ['00123-2024-151A2B-SP-PE-005', 11, 14, '0', '00123-2024-0-A2B-SP-PE-005'], // auditoría
  ['00999-2026-0-JR-CI-01', 19, 19, 'A', '00999-2026-0-JR-CI-A-01'], // auditoría
  ['00999-2026-0-0501-JR-CI-01', 11, 15, '0A', '00999-2026-0-A01-JR-CI-01'],
  ['00999-2026-0-0501-JR-CI-01', 11, 14, '1J', '00999-2026-1-J501-JR-CI-01'],
  ['00999-2026-0-0501-JR-CI-01', 21, 25, 'A1', '00999-2026-0-0501-JR-A-11'],
  ['00999-2026-0-0501-JR-CI-01', 11, 14, '1A', '00999-2026-1-A501-JR-CI-01'],
  ['2026-0-0501-JR-CI-01', 5, 5, '1999', '2026-1999-0-0501-JR-CI-01'],
  ['2026-0-0501-JR-CI-01', 5, 5, '2026', '2026-2026-0-0501-JR-CI-01'],
  ['00999-0-0501-JR-CI-01', 6, 6, '0501', '00999-0501-0-0501-JR-CI-01'],
  ['00999-0-0501-JR-CI-01', 6, 6, '1999', '00999-1999-0-0501-JR-CI-01'],
  ['00999-20260-0501-JR-CI-01', 10, 15, '1A', '00999-2026-1-A1-JR-CI-01'],
  ['00999-20260-0501-JR-CI-01', 10, 13, '1A', '00999-2026-1-A501-JR-CI-01'],
  ['00999-20260-0501-JR-CI-01', 10, 13, '1J', '00999-2026-1-J501-JR-CI-01'],
  ['00999-20260-0501-JR-CI-01', 10, 14, '1J', '00999-2026-1-J01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 10, 13, '0A', '00999-2026-0-A01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 6, 8, '0501', '00999-0501-26-0501-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 11, 13, '1A', '00999-2026-1-A01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 10, 13, '1A', '00999-2026-1-A01-JR-CI-01'],
  ['00999-2026-0-0-0501-JR-CI-01', 11, 16, '0A', '00999-2026-0-A501-JR-CI-01'],
  ['00999-2026-0-0-0501-JR-CI-01', 11, 16, '1A', '00999-2026-1-A501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 6, 8, '0501', '00999-0501-26-00501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 6, 8, '2026', '00999-2026-26-00501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 10, 13, '1J', '00999-2026-1-J501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 11, 13, '0A', '00999-2026-0-A501-JR-CI-01'],
  ['00999-2026-0-JR-CI-01', 19, 19, 'J', '00999-2026-0-JR-CI-J-01'],
  ['00999-2026-0-JR-CI-01', 19, 20, 'A1', '00999-2026-0-JR-CI-A-11'],
  ['00999-2026-0-0501JR-CI-01', 23, 24, 'A', '00999-2026-0-0501JR-CI-A-1'],
  ['00999-2026-0-0501JR-CI-01', 23, 23, 'A1', '00999-2026-0-0501JR-CI-A-101'],
  ['00999-2026-0-0501JR-CI-01', 23, 24, 'A1', '00999-2026-0-0501JR-CI-A-11'],
  ['00999-2026-0-0501-CI-01', 21, 21, 'A1', '00999-2026-0-0501-CI-A-101'],
  ['00999-2026-0-0501-CI-01', 21, 22, 'A', '00999-2026-0-0501-CI-A-1'],
  ['00999-2026-0-0501-CI-01', 21, 21, 'A', '00999-2026-0-0501-CI-A-01'],
  ['00999-2026-0-0501-JRCI-01', 23, 23, 'A1', '00999-2026-0-0501-JRCI-A-101'],
  ['00999-2026-0-0501-JRCI-01', 23, 24, 'A1', '00999-2026-0-0501-JRCI-A-11'],
  ['00999-2026-0-0501-JRCI-01', 23, 23, 'J', '00999-2026-0-0501-JRCI-J-01'],
  ['00999-2026-0-0501-JR-01', 21, 22, 'J', '00999-2026-0-0501-JR-J-1'],
  ['00999-2026-0-0501-JR-01', 21, 21, 'A1', '00999-2026-0-0501-JR-A-101'],
  ['00999-2026-0-0501-JR-01', 21, 21, 'A', '00999-2026-0-0501-JR-A-01'],
  ['00123-2024-15-1A2B-SP-PE-005', 11, 15, '0A', '00123-2024-0-AA2B-SP-PE-005'],
  ['00123-2024-15-1A2B-SP-PE-005', 22, 26, 'A1', '00123-2024-15-1A2B-SP-A-105'],
  ['00123-2024-15-1A2B-SP-PE-005', 11, 16, '0A', '00123-2024-0-A2B-SP-PE-005'],
  ['00123-2024-15-1A2B-SP-PE-005', 11, 16, '1J', '00123-2024-1-J2B-SP-PE-005'],
  ['2024-15-1A2B-SP-PE-005', 6, 9, '0501', '2024-1050-1-A2B-SP-PE-005'],
  ['2024-15-1A2B-SP-PE-005', 5, 5, '0501', '2024-0501-15-1A2B-SP-PE-005'],
  ['2024-15-1A2B-SP-PE-005', 6, 9, '2026', '2024-1202-6-A2B-SP-PE-005'],
  ['2024-15-1A2B-SP-PE-005', 7, 9, '1999', '2024-1519-99-A2B-SP-PE-005'],
  ['00123-15-1A2B-SP-PE-005', 6, 7, '1999', '00123-1999-5-1A2B-SP-PE-005'],
  ['00123-15-1A2B-SP-PE-005', 7, 10, '2026', '00123-1202-6-A2B-SP-PE-005'],
  ['00123-15-1A2B-SP-PE-005', 6, 6, '2026', '00123-2026-15-1A2B-SP-PE-005'],
  ['00123-15-1A2B-SP-PE-005', 6, 6, '0501', '00123-0501-15-1A2B-SP-PE-005'],
  ['00123-202415-1A2B-SP-PE-005', 10, 14, '9', '00123-2024-9-A2B-SP-PE-005'],
  ['00123-202415-1A2B-SP-PE-005', 10, 14, '12', '00123-2024-12-A2B-SP-PE-005'],
  ['00123-202415-1A2B-SP-PE-005', 10, 14, '0A', '00123-2024-0-AA2B-SP-PE-005'],
  ['00123-202415-1A2B-SP-PE-005', 9, 14, '12', '00123-2021-2-A2B-SP-PE-005'],
  ['00123-2024-1A2B-SP-PE-005', 11, 12, '0A', '00123-2024-0-AA2B-SP-PE-005'],
  ['00123-2024-1A2B-SP-PE-005', 8, 12, '1999', '00123-2019-99-A2B-SP-PE-005'],
  ['00123-2024-1A2B-SP-PE-005', 11, 14, '1J', '00123-2024-1-JB-SP-PE-005'],
  ['00123-2024-1A2B-SP-PE-005', 11, 12, '0', '00123-2024-0-A2B-SP-PE-005'],
  ['00123-2024-151A2B-SP-PE-005', 11, 16, '1A', '00123-2024-1-AB-SP-PE-005'],
  ['00123-2024-151A2B-SP-PE-005', 11, 14, '12', '00123-2024-12-A2B-SP-PE-005'],
  ['00123-2024-151A2B-SP-PE-005', 11, 14, '1', '00123-2024-1-A2B-SP-PE-005'],
  ['00123-2024-151A2B-SP-PE-005', 6, 9, '2026', '00123-2026-4-151A2B-SP-PE-005'],
  ['00123-2024-15-SP-PE-005', 20, 22, 'A', '00123-2024-15-SP-PE-A-5'],
  ['00123-2024-15-SP-PE-005', 20, 20, 'J', '00123-2024-15-SP-PE-J-005'],
  ['00123-2024-15-SP-PE-005', 20, 22, 'A1', '00123-2024-15-SP-PE-A-15'],
  ['00123-2024-15-SP-PE-005', 20, 21, 'J', '00123-2024-15-SP-PE-J-05'],
  ['00123-2024-15-1A2BSP-PE-005', 24, 25, 'A', '00123-2024-15-1A2BSP-PE-A-05'],
  ['00123-2024-15-1A2BSP-PE-005', 24, 26, 'A', '00123-2024-15-1A2BSP-PE-A-5'],
  ['00123-2024-15-1A2BSP-PE-005', 24, 26, 'J', '00123-2024-15-1A2BSP-PE-J-5'],
  ['00123-2024-15-1A2BSP-PE-005', 24, 26, 'A1', '00123-2024-15-1A2BSP-PE-A-15'],
  ['00123-2024-15-1A2B-PE-005', 22, 22, 'A', '00123-2024-15-1A2B-PE-A-005'],
  ['00123-2024-15-1A2B-PE-005', 22, 23, 'A1', '00123-2024-15-1A2B-PE-A-105'],
  ['00123-2024-15-1A2B-PE-005', 22, 24, 'J', '00123-2024-15-1A2B-PE-J-5'],
  ['00123-2024-15-1A2B-PE-005', 22, 24, 'A', '00123-2024-15-1A2B-PE-A-5'],
  ['00123-2024-15-1A2B-SPPE-005', 24, 26, 'A', '00123-2024-15-1A2B-SPPE-A-5'],
  ['00123-2024-15-1A2B-SPPE-005', 24, 26, 'A1', '00123-2024-15-1A2B-SPPE-A-15'],
  ['00123-2024-15-1A2B-SPPE-005', 24, 25, 'A1', '00123-2024-15-1A2B-SPPE-A-105'],
  ['00123-2024-15-1A2B-SPPE-005', 24, 24, 'J', '00123-2024-15-1A2B-SPPE-J-005'],
  ['00123-2024-15-1A2B-SP-005', 22, 24, 'A1', '00123-2024-15-1A2B-SP-A-15'],
  ['00123-2024-15-1A2B-SP-005', 22, 23, 'A', '00123-2024-15-1A2B-SP-A-05'],
  ['00123-2024-15-1A2B-SP-005', 22, 24, 'A', '00123-2024-15-1A2B-SP-A-5'],
  ['00123-2024-15-1A2B-SP-005', 22, 22, 'A', '00123-2024-15-1A2B-SP-A-005'],
  ['0001-2020-1-12-A-B-1', 10, 13, '0A', '0001-2020-0-A2-A-B-1'],
  ['0001-2020-1-12-A-B-1', 10, 13, '1J', '0001-2020-1-J2-A-B-1'],
  ['0001-20201-12-A-B-1', 9, 12, '0A', '0001-2020-0-A2-A-B-1'],
  ['0001-20201-12-A-B-1', 9, 12, '1A', '0001-2020-1-A2-A-B-1'],
  ['0001-20201-12-A-B-1', 9, 12, '1J', '0001-2020-1-J2-A-B-1'],
  ['0001-2020-1-1-12-A-B-1', 10, 15, '0A', '0001-2020-0-A2-A-B-1'],
  ['0001-2020-1-1-12-A-B-1', 10, 15, '1J', '0001-2020-1-J2-A-B-1'],
  ['0001-2020-112-A-B-1', 9, 12, '1A', '0001-2020-1-A2-A-B-1'],
  ['0001-2020-112-A-B-1', 5, 7, '1999', '0001-1999-20-112-A-B-1'],
  ['0001-2020-112-A-B-1', 5, 7, '2026', '0001-2026-20-112-A-B-1'],
  ['0001-2020-112-A-B-1', 10, 11, '1J', '0001-2020-1-J12-A-B-1'],
  ['0001-2020-1-12A-B-1', 18, 18, 'A', '0001-2020-1-12A-B-A-1'],
  ['0001-2020-1-12A-B-1', 18, 18, 'A1', '0001-2020-1-12A-B-A-11'],
  ['0001-2020-1-12-B-1', 17, 17, 'J', '0001-2020-1-12-B-J-1'],
  ['0001-2020-1-12-B-1', 17, 17, 'A', '0001-2020-1-12-B-A-1'],
  ['0001-2020-1-12-AB-1', 18, 18, 'J', '0001-2020-1-12-AB-J-1'],
  ['0001-2020-1-12-AB-1', 18, 18, 'A1', '0001-2020-1-12-AB-A-11'],
  ['0001-2020-1-12-A-1', 17, 17, 'J', '0001-2020-1-12-A-J-1'],
  ['0001-2020-1-12-A-1', 17, 17, 'A1', '0001-2020-1-12-A-A-11'],
  ['04512-2023-25-1801-JP-FC-7', 11, 15, '1J', '04512-2023-1-J801-JP-FC-7'],
  ['04512-2023-25-1801-JP-FC-7', 11, 15, '1A', '04512-2023-1-A801-JP-FC-7'],
  ['04512-2023-25-1801-JP-FC-7', 11, 16, '1A', '04512-2023-1-A01-JP-FC-7'],
  ['2023-25-1801-JP-FC-7', 5, 6, '2026', '2023-2026-5-1801-JP-FC-7'],
  ['2023-25-1801-JP-FC-7', 5, 5, '0501', '2023-0501-25-1801-JP-FC-7'],
  ['2023-25-1801-JP-FC-7', 5, 6, '1999', '2023-1999-5-1801-JP-FC-7'],
  ['04512-25-1801-JP-FC-7', 6, 6, '1999', '04512-1999-25-1801-JP-FC-7'],
  ['04512-25-1801-JP-FC-7', 6, 7, '1999', '04512-1999-5-1801-JP-FC-7'],
  ['04512-25-1801-JP-FC-7', 6, 6, '0501', '04512-0501-25-1801-JP-FC-7'],
  ['04512-202325-1801-JP-FC-7', 10, 15, '0A', '04512-2023-0-A01-JP-FC-7'],
  ['04512-202325-1801-JP-FC-7', 10, 15, '1J', '04512-2023-1-J01-JP-FC-7'],
  ['04512-202325-1801-JP-FC-7', 6, 10, '1999', '04512-1999-25-1801-JP-FC-7'],
  ['04512-202325-1801-JP-FC-7', 6, 10, '2026', '04512-2026-25-1801-JP-FC-7'],
  ['04512-2023-1801-JP-FC-7', 11, 11, '0A', '04512-2023-0-A1801-JP-FC-7'],
  ['04512-2023-1801-JP-FC-7', 6, 9, '2026', '04512-2026-3-1801-JP-FC-7'],
  ['04512-2023-1801-JP-FC-7', 11, 11, '1J', '04512-2023-1-J1801-JP-FC-7'],
  ['04512-2023-1801-JP-FC-7', 11, 13, '1J', '04512-2023-1-J01-JP-FC-7'],
  ['04512-2023-251801-JP-FC-7', 6, 8, '1999', '04512-1999-23-251801-JP-FC-7'],
  ['04512-2023-251801-JP-FC-7', 6, 8, '0501', '04512-0501-23-251801-JP-FC-7'],
  ['04512-2023-251801-JP-FC-7', 11, 14, '0A', '04512-2023-0-A801-JP-FC-7'],
  ['04512-2023-251801-JP-FC-7', 10, 13, '0A', '04512-2023-0-A1801-JP-FC-7'],
  ['04512-2023-25-JP-FC-7', 20, 20, 'J', '04512-2023-25-JP-FC-J-7'],
  ['04512-2023-25-JP-FC-7', 20, 20, 'A1', '04512-2023-25-JP-FC-A-17'],
  ['04512-2023-25-1801JP-FC-7', 24, 24, 'A', '04512-2023-25-1801JP-FC-A-7'],
  ['04512-2023-25-1801JP-FC-7', 24, 24, 'A1', '04512-2023-25-1801JP-FC-A-17'],
  ['04512-2023-25-1801-FC-7', 22, 22, 'A1', '04512-2023-25-1801-FC-A-17'],
  ['04512-2023-25-1801-FC-7', 22, 22, 'J', '04512-2023-25-1801-FC-J-7'],
  ['04512-2023-25-1801-JPFC-7', 24, 24, 'J', '04512-2023-25-1801-JPFC-J-7'],
  ['04512-2023-25-1801-JPFC-7', 24, 24, 'A1', '04512-2023-25-1801-JPFC-A-17'],
  ['04512-2023-25-1801-JP-7', 22, 22, 'A', '04512-2023-25-1801-JP-A-7'],
  ['04512-2023-25-1801-JP-7', 22, 22, 'J', '04512-2023-25-1801-JP-J-7'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC-123', 12, 17, '0A', '123456-1999-0-A12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC-123', 12, 17, '1A', '123456-1999-1-A12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12-AB12CD-JRXYZ-CIABC-123', 12, 16, '1A', '123456-1999-1-AB12CD-JRXYZ-CIABC-123'],
  ['1999-12-AB12CD-JRXYZ-CIABC-123', 6, 8, '2026', '1999-1202-6-AB12CD-JRXYZ-CIABC-123'],
  ['1999-12-AB12CD-JRXYZ-CIABC-123', 5, 5, '1999', '1999-1999-12-AB12CD-JRXYZ-CIABC-123'],
  ['1999-12-AB12CD-JRXYZ-CIABC-123', 5, 6, '1999', '1999-1999-2-AB12CD-JRXYZ-CIABC-123'],
  ['1999-12-AB12CD-JRXYZ-CIABC-123', 7, 8, '0501', '1999-1205-01-AB12CD-JRXYZ-CIABC-123'],
  ['123456-12-AB12CD-JRXYZ-CIABC-123', 9, 11, '1999', '123456-1219-99-B12CD-JRXYZ-CIABC-123'],
  ['123456-12-AB12CD-JRXYZ-CIABC-123', 7, 7, '0501', '123456-0501-12-AB12CD-JRXYZ-CIABC-123'],
  ['123456-12-AB12CD-JRXYZ-CIABC-123', 7, 8, '0501', '123456-0501-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-12-AB12CD-JRXYZ-CIABC-123', 7, 8, '2026', '123456-2026-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-199912-AB12CD-JRXYZ-CIABC-123', 11, 15, '9', '123456-1999-9-B12CD-JRXYZ-CIABC-123'],
  ['123456-199912-AB12CD-JRXYZ-CIABC-123', 7, 12, '1999', '123456-1999-2-AB12CD-JRXYZ-CIABC-123'],
  ['123456-199912-AB12CD-JRXYZ-CIABC-123', 7, 11, '2026', '123456-2026-12-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-AB12CD-JRXYZ-CIABC-123', 11, 16, '9', '123456-1999-9-CD-JRXYZ-CIABC-123'],
  ['123456-1999-AB12CD-JRXYZ-CIABC-123', 8, 12, '1999', '123456-1199-9-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-AB12CD-JRXYZ-CIABC-123', 12, 14, '0A', '123456-1999-0-A12CD-JRXYZ-CIABC-123'],
  ['123456-1999-AB12CD-JRXYZ-CIABC-123', 12, 13, '0A', '123456-1999-0-AB12CD-JRXYZ-CIABC-123'],
  ['123456-1999-12-JRXYZ-CIABC-123', 27, 29, 'A', '123456-1999-12-JRXYZ-CIABC-A-3'],
  ['123456-1999-12-JRXYZ-CIABC-123', 27, 27, 'J', '123456-1999-12-JRXYZ-CIABC-J-123'],
  ['123456-1999-12-JRXYZ-CIABC-123', 27, 28, 'J', '123456-1999-12-JRXYZ-CIABC-J-23'],
  ['123456-1999-12-JRXYZ-CIABC-123', 27, 27, 'A', '123456-1999-12-JRXYZ-CIABC-A-123'],
  ['123456-1999-12-AB12CD-CIABC-123', 28, 30, 'J', '123456-1999-12-AB12CD-CIABC-J-3'],
  ['123456-1999-12-AB12CD-CIABC-123', 28, 30, 'A1', '123456-1999-12-AB12CD-CIABC-A-13'],
  ['123456-1999-12-AB12CD-CIABC-123', 28, 29, 'J', '123456-1999-12-AB12CD-CIABC-J-23'],
  ['123456-1999-12-AB12CD-CIABC-123', 28, 29, 'A', '123456-1999-12-AB12CD-CIABC-A-23'],
  ['123456-1999-12-AB12CD-JRXYZ-123', 28, 29, 'A', '123456-1999-12-AB12CD-JRXYZ-A-23'],
  ['123456-1999-12-AB12CD-JRXYZ-123', 28, 30, 'A1', '123456-1999-12-AB12CD-JRXYZ-A-13'],
  ['123456-1999-12-AB12CD-JRXYZ-123', 28, 29, 'J', '123456-1999-12-AB12CD-JRXYZ-J-23'],
  ['123456-1999-12-AB12CD-JRXYZ-123', 28, 28, 'J', '123456-1999-12-AB12CD-JRXYZ-J-123'],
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
const tecla = (st: Estado, nombre: 'Backspace' | 'Delete') => {
  const suprimir = nombre === 'Delete'
  const colapsada = st.s === st.e
  const inicio = colapsada ? (suprimir ? st.s : st.s - 1) : st.s
  const fin = colapsada ? inicio + 1 : st.e
  return editar(st, st.v.slice(0, inicio) + st.v.slice(fin), inicio, suprimir)
}
const teclear = (st: Estado, texto: string) => {
  for (const c of texto) st = insertar(st, c).st
  return st
}
const completo = (v: string) => errorNumeroExpediente(v, { exigirCompleto: true }) === null

describe('TASK-UX-04E-FIX-11 (D-1): lo nuevo delante de caracteres escritos no los reparte', () => {
  it('la tabla no tiene filas repetidas y FIX-10 aceptaba con un número completo todas menos una', () => {
    expect(new Set(D1.map((f) => f.slice(0, 4).join('|'))).size).toBe(D1.length)
    expect(D1.filter(([, , , , antes]) => antes === '')).toHaveLength(1)
    expect(D1.filter(([, , , , antes]) => antes !== '').every(([, , , , antes]) => completo(antes))).toBe(true)
  })

  it.each(D1)('«%s» [%i,%i) + «%s»: rechazado; no se forma «%s»', (valor, inicio, fin, texto, defectuoso) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    if (defectuoso !== '') expect(SEPARACION).toContain(r.aviso)
    expect(st).toEqual(en(valor, inicio, fin))
  })

  it('reproducción principal: pegar «0A» en 11 explica que habría que decidir dónde termina cada segmento', () => {
    const { st, r } = insertar(en(SIN_INCIDENTE, 11), '0A')
    expect(r.aviso).toBe(MENSAJE_SEPARACION_AUTOMATICA_DELANTE)
    expect(st).toEqual(en(SIN_INCIDENTE, 11))
    expect(completo(st.v)).toBe(false)
  })

  it('variante de R-1 por selección: seleccionar «202» y pegar «2026», «2027» o «1999»', () => {
    for (const texto of ['2026', '2027', '1999']) {
      const { st, r } = insertar(en(SIN_INCIDENTE, 6, 9), texto)
      expect(r.rechazada).toBe(true)
      expect(st).toEqual(en(SIN_INCIDENTE, 6, 9))
    }
  })

  it('un corte de más entre dos segmentos escritos crea un segmento nuevo: [10,12) + «1A» se rechaza', () => {
    const { st, r } = insertar(en(SIN_INCIDENTE, 10, 12), '1A')
    expect(r.rechazada).toBe(true)
    expect(st.v).toBe(SIN_INCIDENTE)
  })

  it('segmentos desplazados a la derecha (duplicados): pegar delante no los separa', () => {
    expect(insertar(en('00999-2026-0-0501-0501-JR-CI-01', 18), 'R-CI').r.aviso).toBe(MENSAJE_SEPARACION_AUTOMATICA_DELANTE)
    expect(insertar(en('00999-2026-0-0501-JR-CI-CI-01', 21, 25), 'A1').r.rechazada).toBe(true)
    expect(insertar(en('0099-0-0-0-0501-JR-', 6, 12), '8').r.aviso).toBe(MENSAJE_SEPARACION_AUTOMATICA_ALTERA)
  })

  it('las reproducciones de la auditoría tampoco producen el número de FIX-10 tecleadas carácter a carácter', () => {
    for (const [valor, inicio, fin, texto, defectuoso] of D1.slice(0, AUDITORIA)) {
      if (defectuoso === '') continue
      expect(teclear(en(valor, inicio, fin), texto).v).not.toBe(defectuoso)
    }
  })
})

describe('TASK-UX-04E-FIX-11: R-1 y H-1 siguen rechazados', () => {
  it.each([
    [6, 6, '0'],
    [7, 7, '0'],
    [8, 8, '0'],
    [9, 9, '0'],
    [6, 6, '20'],
    [12, 12, 'A'],
    [13, 13, 'A'],
    [12, 13, 'A'],
    [12, 12, '1A'],
    [12, 12, 'AB'],
  ] as const)('[%i,%i) + «%s»', (inicio, fin, texto) => {
    const { st, r } = insertar(en(SIN_INCIDENTE, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(SIN_INCIDENTE, inicio, fin))
  })
})

describe('TASK-UX-04E-FIX-11: ediciones legítimas siguen permitidas', () => {
  it.each([
    // Reparación del número sin incidente
    [SIN_INCIDENTE, 10, 10, '0', COMPLETO],
    [SIN_INCIDENTE, 10, 10, '-0', COMPLETO],
    [SIN_INCIDENTE, 11, 11, '0-', COMPLETO],
    [SIN_INCIDENTE, 11, 15, '0-0501', COMPLETO],
    [SIN_INCIDENTE, 0, SIN_INCIDENTE.length, COMPLETO, COMPLETO],
    // Reemplazos en un número completo
    [COMPLETO, 6, 10, '2025', '00999-2025-0-0501-JR-CI-01'],
    [COMPLETO, 9, 11, '7', '00999-2027-0-0501-JR-CI-01'],
    [COMPLETO, 9, 12, '5-1', '00999-2025-1-0501-JR-CI-01'],
    [COMPLETO, 10, 13, '-12-', '00999-2026-12-0501-JR-CI-01'],
    [COMPLETO, 11, 12, '3', '00999-2026-3-0501-JR-CI-01'],
    [COMPLETO, 13, 17, '1801', '00999-2026-0-1801-JR-CI-01'],
    [COMPLETO, 24, 26, '02', '00999-2026-0-0501-JR-CI-02'],
    // La selección incluye el separador: la máscara lo repone delante de lo que queda del segmento siguiente
    ['00123-2024-15-1A2B-SP-PE-005', 6, 11, '2026', '00123-2026-15-1A2B-SP-PE-005'],
    ['00123-2024-15-1A2B-SP-PE-005', 6, 12, '2026', '00123-2026-5-1A2B-SP-PE-005'],
    ['0001-2020-1-12-A-B-1', 17, 19, 'A', '0001-2020-1-12-A-A-1'],
    // Construcción progresiva y pegados en un número incompleto
    ['00999-2026', 10, 10, '-0', '00999-2026-0'],
    ['00999-2026-0-05', 15, 15, '01-JR', '00999-2026-0-0501-JR'],
    ['', 0, 0, '000120260AY01JC1', '0001-2026-0-AY01-J-C-1'],
    // Reparación de concatenaciones y desbordes con un separador explícito
    ['00999-2026-0-0501-JRCI01', 20, 20, '-', COMPLETO],
    ['00999-2026-0-0501-JR-CI01', 23, 23, '-', COMPLETO],
    ['00999-2026-0-0501-JR-CI01', 21, 23, 'A', '00999-2026-0-0501-JR-A-01'],
    ['00999-20260-0501-JR', 10, 10, '-', '00999-2026-0-0501-JR'],
  ] as const)('«%s» [%i,%i) + «%s» → «%s»', (valor, inicio, fin, texto, esperado) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe(esperado)
  })

  it('teclear el número completo con separadores', () => {
    expect(teclear(en('', 0), COMPLETO).v).toBe(COMPLETO)
  })

  it('Retroceso y Supr', () => {
    expect(tecla(en(COMPLETO, 26), 'Backspace').st.v).toBe('00999-2026-0-0501-JR-CI-0')
    expect(tecla(en(SIN_INCIDENTE, 11), 'Delete').st.v).toBe('00999-2026-501-JR-CI-01')
    expect(tecla(en(SIN_INCIDENTE, 15), 'Backspace').st.v).toBe('00999-2026-050-JR-CI-01')
  })

  it('separación guiada de una concatenación («Separar segmento» en 5, 12, 17 y 20)', () => {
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
})

describe('TASK-UX-04E-FIX-11: D-2 (registrado en FIX-11, corregido en FIX-12)', () => {
  // TASK-UX-04E-FIX-12: estas pruebas fijaban el resultado defectuoso de D-2 (pendiente en FIX-11). FIX-12 lo corrige:
  // una concatenación de más de 6 caracteres ya no se reparte en silencio. Se comprueba el comportamiento nuevo en la
  // función y en el campo: valor y selección intactos, mensaje y ningún `onChange`.
  const rechazoEnCampo = (inicial: string, inicio: number, fin: number, teclas: string) => {
    emitidos.length = 0
    render(<CampoExpediente inicial={inicial} />)
    clic(campo(), inicio, fin)
    for (const c of teclas) escribirEnCampo(campo(), c)
  }
  it('«00999-20260501-JR-CI-01» + «A» en 11', () => {
    const { st, r } = insertar(en('00999-20260501-JR-CI-01', 11), 'A')
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en('00999-20260501-JR-CI-01', 11))
    expect(r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    rechazoEnCampo('00999-20260501-JR-CI-01', 11, 11, 'A')
    expect(campo().value).toBe('00999-20260501-JR-CI-01')
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([11, 11])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_CONCATENACION_AMBIGUA)
    expect(emitidos).toEqual([])
  })
  it('«4444202644ABAB44» [0,2) + «0»', () => {
    const { st, r } = insertar(en('4444202644ABAB44', 0, 2), '0')
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en('4444202644ABAB44', 0, 2))
    expect(r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    rechazoEnCampo('4444202644ABAB44', 0, 2, '0')
    expect(campo().value).toBe('4444202644ABAB44')
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([0, 2])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_CONCATENACION_AMBIGUA)
    expect(emitidos).toEqual([])
  })
  it('variante tecleada: «2024-15-1A2B-…» [6,9) + «0», «5», «0», «1» forma la concatenación «1050A2B» y no la parte', () => {
    // El primer «0» reemplaza «5-1» (el usuario borra el separador al seleccionarlo) y une el incidente con el resto
    // del distrito; lo tecleado después hace crecer ese resto hasta 7 caracteres. Desde FIX-12, el «1» que obligaría a
    // repartirlo en «1050-1-A2B» se rechaza.
    let st = en('2024-15-1A2B-SP-PE-005', 6, 9)
    for (const c of '050') st = insertar(st, c).st
    expect(st).toEqual(en('2024-1050A2B-SP-PE-005', 9, 9))
    const { st: final, r } = insertar(st, '1')
    expect(r.rechazada).toBe(true)
    expect(final).toEqual(en('2024-1050A2B-SP-PE-005', 9, 9))
    expect(r.aviso).toBe(MENSAJE_CONCATENACION_AMBIGUA)
    rechazoEnCampo('2024-15-1A2B-SP-PE-005', 6, 9, '0501')
    expect(campo().value).toBe('2024-1050A2B-SP-PE-005')
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([9, 9])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_CONCATENACION_AMBIGUA)
    expect(emitidos).toEqual(['2024-10A2B-SP-PE-005', '2024-105A2B-SP-PE-005', '2024-1050A2B-SP-PE-005'])
  })
})

// ---------------------------------------------------------------- invariante independiente (por tramos)
// No usa la máscara ni la validez de los segmentos. Texto editado = valor anterior con la edición aplicada; tramo =
// racha sin separadores del texto editado; corte automático = dos caracteres seguidos de un tramo que acaban en
// segmentos distintos. Es violación si a la derecha del corte, en el tramo, queda un carácter ya escrito, salvo que:
// - el carácter escrito más cercano a la izquierda sea de otro segmento y entre ambos no haya más cortes que
//   fronteras había (se devuelve una frontera que existía);
// - el corte reponga, delante de lo que queda de un segmento escrito, el separador que abría ese segmento y que la
//   edición borró;
// - el segmento escrito tenga más de 6 caracteres (no cabe en ningún segmento: D-2, fuera del alcance), o tenga la
//   forma «letras seguidas de dígitos» y el corte separe la letra del dígito (resto de una concatenación como
//   «CI01»; un distrito como «1A2B» no tiene esa forma).
const SEP = /[\s\-_./\\,]/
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
  s = 0
  for (const c of anterior) {
    if (SEP.test(c)) s += 1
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
    const digito = (c: string) => /[0-9]/.test(c)
    const mixto = /^[A-Za-z]+[0-9]+$/.test(texto)
    if (texto.length > 6 || (mixto && digito(ch[k - 1]) !== digito(ch[k]))) continue
    out.push(`${anterior} [${inicio},${fin}) + «${insertado}» → ${resultado}`)
  }
  return out
}

const segmentos = COMPLETO.split('-')
const BASES_INVARIANTE = [
  COMPLETO,
  SIN_INCIDENTE,
  ...segmentos.map((_, i) => segmentos.filter((__, j) => j !== i).join('-')).filter((b) => b !== SIN_INCIDENTE),
  ...segmentos.map((s, i) => [...segmentos.slice(0, i + 1), s, ...segmentos.slice(i + 1)].join('-')),
  '00123-2024-151A2B-SP-PE-005',
  '00123-2024-15-1A2B-SP-PE-005',
  '0099-0-0-0-0501-JR-',
  '00999-20260-0501-JR',
  '00999-2026-0-0501-JRCI01',
]
const TEXTOS_INVARIANTE = ['0', '1', 'A', 'J', '-', '0A', '1A', '1J', 'A1', '12', '2026', '0501', 'R-CI']

describe('TASK-UX-04E-FIX-11: invariante por tramos (independiente de la lógica de producción)', () => {
  it('control positivo: detecta D-1 sobre los valores que aceptaba FIX-10, y no marca reparaciones legítimas', () => {
    expect(cortesIndebidos(SIN_INCIDENTE, 11, 11, '0A', '00999-2026-0-A0501-JR-CI-01').length).toBeGreaterThan(0)
    expect(cortesIndebidos(SIN_INCIDENTE, 6, 9, '2026', '00999-2026-6-0501-JR-CI-01').length).toBeGreaterThan(0)
    expect(cortesIndebidos(SIN_INCIDENTE, 10, 12, '1A', '00999-2026-1-A501-JR-CI-01').length).toBeGreaterThan(0)
    expect(cortesIndebidos('00999-2026-0-JR-CI-01', 19, 19, 'A', '00999-2026-0-JR-CI-A-01').length).toBeGreaterThan(0)
    expect(cortesIndebidos(SIN_INCIDENTE, 10, 10, '0', COMPLETO)).toEqual([])
    expect(cortesIndebidos('00123-2024-15-1A2B-SP-PE-005', 6, 12, '2026', '00123-2026-5-1A2B-SP-PE-005')).toEqual([])
    for (const [valor, inicio, fin, texto, defectuoso] of D1) {
      if (defectuoso !== '') expect(cortesIndebidos(valor, inicio, fin, texto, defectuoso).length).toBeGreaterThan(0)
    }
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

describe('TASK-UX-04E-FIX-11 en el campo del número de expediente', () => {
  it.each(D1)('«%s» [%i,%i) + «%s» en el campo: valor y selección intactos, alerta y nada emitido', (valor, inicio, fin, texto) => {
    emitidos.length = 0
    render(<CampoExpediente inicial={valor} />)
    clic(campo(), inicio, fin)
    // Un carácter se teclea; varios llegan de una vez (pegado, autocompletado o IME).
    if (texto.length === 1) escribirEnCampo(campo(), texto)
    else pegarEnCampo(campo(), texto)
    expect(campo().value).toBe(valor)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([inicio, fin])
    expect(screen.getByRole('alert')).toBeInTheDocument()
    expect(campo()).toHaveAttribute('aria-invalid')
    expect(emitidos).toEqual([])
  })

  it('reparación deliberada en el campo: pegar «0-» delante de «0501» completa el número', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial={SIN_INCIDENTE} />)
    clic(campo(), 11)
    pegarEnCampo(campo(), '0-')
    expect(campo().value).toBe(COMPLETO)
    expect(emitidos).toEqual([COMPLETO])
  })
})
