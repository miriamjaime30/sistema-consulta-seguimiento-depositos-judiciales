import { describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import React, { useState } from 'react'
import { NumeroExpedienteInput } from '../components/judicial/NumeroExpedienteInput'
import {
  MENSAJE_PEGADO_ALTERA_SEGMENTOS,
  MENSAJE_REEMPLAZO_UNE_SEGMENTOS,
  MENSAJE_SEGMENTO_YA_ESCRITO,
  MENSAJE_SEPARACION_AUTOMATICA_ALTERA,
  MENSAJE_SEPARADOR_ALTERA_SEGMENTOS,
  conSaltoSeparador,
  editarNumeroExpediente,
  errorNumeroExpediente,
  separarSegmentoExpediente,
} from '../utils/numeroExpediente'

/**
 * TASK-UX-04E-FIX-10: hallazgo H-1 (severidad alta) de la auditoría independiente de TASK-UX-04E-FIX-09.
 *
 * H-1: con un segmento desplazado (en «00999-2026-0501-JR-CI-01» falta el incidente y «0501», el distrito, ocupa su
 * lugar), escribir dentro de él hacía que el separador automático repartiera sus caracteres: clic en 12 + «A» daba
 * «00999-2026-0-A501-JR-CI-01», otro expediente completo y válido, sin aviso. FIX-09 solo protegía los segmentos
 * válidos EN SU POSICIÓN.
 *
 * Los 183 casos de un paso que comunicó la auditoría se comprueban uno a uno, con la función y con el campo (jsdom).
 * La comprobación de invariante del final es independiente de la lógica de producción: sigue la procedencia de cada
 * carácter, sin usar la validez de los segmentos. Las pruebas del campo simulan en jsdom el orden de eventos; no
 * sustituyen la verificación en un navegador real (Opera), en un dispositivo táctil ni con un IME real.
 */

const COMPLETO = '00999-2026-0-0501-JR-CI-01'
/** Estado de R-1 y H-1: número sin incidente. */
const SIN_INCIDENTE = '00999-2026-0501-JR-CI-01'

/** Los 183 casos de un paso de H-1: [valor, inicio, fin, texto insertado, valor que FIX-09 aceptaba]. */
const H1: readonly [string, number, number, string, string][] = [
  // 00999-2026-0501-JR-CI-01
  ['00999-2026-0501-JR-CI-01', 12, 12, 'A', '00999-2026-0-A501-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 12, 'J', '00999-2026-0-J501-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 12, 'B', '00999-2026-0-B501-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 12, 'A1', '00999-2026-0-A1501-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 12, '1A', '00999-2026-01-A501-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 12, 'AB', '00999-2026-0-AB501-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 13, 'A', '00999-2026-0-A01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 13, 'J', '00999-2026-0-J01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 13, 'B', '00999-2026-0-B01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 13, 'A1', '00999-2026-0-A101-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 13, '1A', '00999-2026-01-A01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 13, 'AB', '00999-2026-0-AB01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 14, 'A', '00999-2026-0-A1-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 14, 'J', '00999-2026-0-J1-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 14, 'B', '00999-2026-0-B1-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 14, 'A1', '00999-2026-0-A11-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 14, '1A', '00999-2026-01-A1-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 12, 14, 'AB', '00999-2026-0-AB1-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 13, 13, 'A', '00999-2026-05-A01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 13, 13, 'J', '00999-2026-05-J01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 13, 13, 'B', '00999-2026-05-B01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 13, 13, 'A1', '00999-2026-05-A101-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 13, 13, 'AB', '00999-2026-05-AB01-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 13, 14, 'A', '00999-2026-05-A1-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 13, 14, 'J', '00999-2026-05-J1-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 13, 14, 'B', '00999-2026-05-B1-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 13, 14, 'A1', '00999-2026-05-A11-JR-CI-01'],
  ['00999-2026-0501-JR-CI-01', 13, 14, 'AB', '00999-2026-05-AB1-JR-CI-01'],
  // 00999-2026-00501-JR-CI-01
  ['00999-2026-00501-JR-CI-01', 12, 12, 'A', '00999-2026-0-A0501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 12, 'J', '00999-2026-0-J0501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 12, 'B', '00999-2026-0-B0501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 12, 'A1', '00999-2026-0-A10501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 12, '1A', '00999-2026-01-A0501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 12, 'AB', '00999-2026-0-AB0501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 13, 'A', '00999-2026-0-A501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 13, 'J', '00999-2026-0-J501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 13, 'B', '00999-2026-0-B501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 13, 'A1', '00999-2026-0-A1501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 13, '1A', '00999-2026-01-A501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 13, 'AB', '00999-2026-0-AB501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 14, 'A', '00999-2026-0-A01-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 14, 'J', '00999-2026-0-J01-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 14, 'B', '00999-2026-0-B01-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 14, 'A1', '00999-2026-0-A101-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 14, '1A', '00999-2026-01-A01-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 12, 14, 'AB', '00999-2026-0-AB01-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 13, 'A', '00999-2026-00-A501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 13, 'J', '00999-2026-00-J501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 13, 'B', '00999-2026-00-B501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 13, 'A1', '00999-2026-00-A1501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 13, 'AB', '00999-2026-00-AB501-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 14, 'A', '00999-2026-00-A01-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 14, 'J', '00999-2026-00-J01-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 14, 'B', '00999-2026-00-B01-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 14, 'A1', '00999-2026-00-A101-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 14, 'AB', '00999-2026-00-AB01-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 15, 'A', '00999-2026-00-A1-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 15, 'J', '00999-2026-00-J1-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 15, 'B', '00999-2026-00-B1-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 15, 'A1', '00999-2026-00-A11-JR-CI-01'],
  ['00999-2026-00501-JR-CI-01', 13, 15, 'AB', '00999-2026-00-AB1-JR-CI-01'],
  // 2026-2026-2026-J-J-2
  ['2026-2026-2026-J-J-2', 11, 11, 'A', '2026-2026-2-A026-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 11, 'J', '2026-2026-2-J026-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 11, 'B', '2026-2026-2-B026-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 11, 'A1', '2026-2026-2-A1026-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 11, '1A', '2026-2026-21-A026-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 11, 'AB', '2026-2026-2-AB026-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 12, 'A', '2026-2026-2-A26-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 12, 'J', '2026-2026-2-J26-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 12, 'B', '2026-2026-2-B26-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 12, 'A1', '2026-2026-2-A126-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 12, '1A', '2026-2026-21-A26-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 12, 'AB', '2026-2026-2-AB26-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 13, 'A', '2026-2026-2-A6-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 13, 'J', '2026-2026-2-J6-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 13, 'B', '2026-2026-2-B6-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 13, 'A1', '2026-2026-2-A16-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 13, '1A', '2026-2026-21-A6-J-J-2'],
  ['2026-2026-2026-J-J-2', 11, 13, 'AB', '2026-2026-2-AB6-J-J-2'],
  ['2026-2026-2026-J-J-2', 12, 12, 'A', '2026-2026-20-A26-J-J-2'],
  ['2026-2026-2026-J-J-2', 12, 12, 'J', '2026-2026-20-J26-J-J-2'],
  ['2026-2026-2026-J-J-2', 12, 12, 'B', '2026-2026-20-B26-J-J-2'],
  ['2026-2026-2026-J-J-2', 12, 12, 'A1', '2026-2026-20-A126-J-J-2'],
  ['2026-2026-2026-J-J-2', 12, 12, 'AB', '2026-2026-20-AB26-J-J-2'],
  ['2026-2026-2026-J-J-2', 12, 13, 'A', '2026-2026-20-A6-J-J-2'],
  ['2026-2026-2026-J-J-2', 12, 13, 'J', '2026-2026-20-J6-J-J-2'],
  ['2026-2026-2026-J-J-2', 12, 13, 'B', '2026-2026-20-B6-J-J-2'],
  ['2026-2026-2026-J-J-2', 12, 13, 'A1', '2026-2026-20-A16-J-J-2'],
  ['2026-2026-2026-J-J-2', 12, 13, 'AB', '2026-2026-20-AB6-J-J-2'],
  // 2026-2026-22026-J-J-2
  ['2026-2026-22026-J-J-2', 11, 11, 'A', '2026-2026-2-A2026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 11, 'J', '2026-2026-2-J2026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 11, 'B', '2026-2026-2-B2026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 11, 'A1', '2026-2026-2-A12026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 11, '1A', '2026-2026-21-A2026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 11, 'AB', '2026-2026-2-AB2026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 12, 'A', '2026-2026-2-A026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 12, 'J', '2026-2026-2-J026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 12, 'B', '2026-2026-2-B026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 12, 'A1', '2026-2026-2-A1026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 12, '1A', '2026-2026-21-A026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 12, 'AB', '2026-2026-2-AB026-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 13, 'A', '2026-2026-2-A26-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 13, 'J', '2026-2026-2-J26-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 13, 'B', '2026-2026-2-B26-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 13, 'A1', '2026-2026-2-A126-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 13, '1A', '2026-2026-21-A26-J-J-2'],
  ['2026-2026-22026-J-J-2', 11, 13, 'AB', '2026-2026-2-AB26-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 12, 'A', '2026-2026-22-A026-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 12, 'J', '2026-2026-22-J026-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 12, 'B', '2026-2026-22-B026-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 12, 'A1', '2026-2026-22-A1026-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 12, 'AB', '2026-2026-22-AB026-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 13, 'A', '2026-2026-22-A26-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 13, 'J', '2026-2026-22-J26-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 13, 'B', '2026-2026-22-B26-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 13, 'A1', '2026-2026-22-A126-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 13, 'AB', '2026-2026-22-AB26-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 14, 'A', '2026-2026-22-A6-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 14, 'J', '2026-2026-22-J6-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 14, 'B', '2026-2026-22-B6-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 14, 'A1', '2026-2026-22-A16-J-J-2'],
  ['2026-2026-22026-J-J-2', 12, 14, 'AB', '2026-2026-22-AB6-J-J-2'],
  // 2020-12-12AB-JR-CI-012
  ['2020-12-12AB-JR-CI-012', 7, 9, '12', '2020-1212-2-AB-JR-CI-012'],
  // 1234-12-12AB-JR-CI-012
  ['1234-12-12AB-JR-CI-012', 7, 9, '12', '1234-1212-2-AB-JR-CI-012'],
  // 1234-2020-1212AB-JR-CI-012
  ['1234-2020-1212AB-JR-CI-012', 11, 11, 'A', '1234-2020-1-A212AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 11, 'J', '1234-2020-1-J212AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 11, 'B', '1234-2020-1-B212AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 11, '1A', '1234-2020-11-A212AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 12, 'A', '1234-2020-1-A12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 12, 'J', '1234-2020-1-J12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 12, 'B', '1234-2020-1-B12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 12, 'A1', '1234-2020-1-A112AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 12, '1A', '1234-2020-11-A12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 12, 'AB', '1234-2020-1-AB12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 13, 'A', '1234-2020-1-A2AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 13, 'J', '1234-2020-1-J2AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 13, 'B', '1234-2020-1-B2AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 13, 'A1', '1234-2020-1-A12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 13, '1A', '1234-2020-11-A2AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 11, 13, 'AB', '1234-2020-1-AB2AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 12, 'A', '1234-2020-12-A12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 12, 'J', '1234-2020-12-J12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 12, 'B', '1234-2020-12-B12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 12, 'A1', '1234-2020-12-A112AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 12, 'AB', '1234-2020-12-AB12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 13, 'A', '1234-2020-12-A2AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 13, 'J', '1234-2020-12-J2AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 13, 'B', '1234-2020-12-B2AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 13, 'A1', '1234-2020-12-A12AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 13, 'AB', '1234-2020-12-AB2AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 14, 'A', '1234-2020-12-AAB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 14, 'J', '1234-2020-12-JAB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 14, 'B', '1234-2020-12-BAB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 14, 'A1', '1234-2020-12-A1AB-JR-CI-012'],
  ['1234-2020-1212AB-JR-CI-012', 12, 14, 'AB', '1234-2020-12-ABAB-JR-CI-012'],
  // 4444-2026-4444-AB-AB-44
  ['4444-2026-4444-AB-AB-44', 11, 11, 'A', '4444-2026-4-A444-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 11, 'J', '4444-2026-4-J444-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 11, 'B', '4444-2026-4-B444-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 11, 'A1', '4444-2026-4-A1444-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 11, '1A', '4444-2026-41-A444-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 11, 'AB', '4444-2026-4-AB444-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 12, 'A', '4444-2026-4-A44-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 12, 'J', '4444-2026-4-J44-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 12, 'B', '4444-2026-4-B44-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 12, 'A1', '4444-2026-4-A144-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 12, '1A', '4444-2026-41-A44-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 12, 'AB', '4444-2026-4-AB44-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 13, 'A', '4444-2026-4-A4-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 13, 'J', '4444-2026-4-J4-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 13, 'B', '4444-2026-4-B4-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 13, 'A1', '4444-2026-4-A14-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 13, '1A', '4444-2026-41-A4-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 11, 13, 'AB', '4444-2026-4-AB4-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 12, 12, 'A', '4444-2026-44-A44-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 12, 12, 'J', '4444-2026-44-J44-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 12, 12, 'B', '4444-2026-44-B44-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 12, 12, 'A1', '4444-2026-44-A144-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 12, 12, 'AB', '4444-2026-44-AB44-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 12, 13, 'A', '4444-2026-44-A4-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 12, 13, 'J', '4444-2026-44-J4-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 12, 13, 'B', '4444-2026-44-B4-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 12, 13, 'A1', '4444-2026-44-A14-AB-AB-44'],
  ['4444-2026-4444-AB-AB-44', 12, 13, 'AB', '4444-2026-44-AB4-AB-AB-44'],
]

interface Estado {
  v: string
  s: number
  e: number
  salto: number | null
}
const en = (v: string, s: number, e = s, salto: number | null = null): Estado => ({ v, s, e, salto })

/** Como el campo: selección real, salto vigente y `conSaltoSeparador` sobre el resultado. */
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
  const avisos: string[] = []
  for (const c of texto) {
    const paso = insertar(st, c)
    if (paso.r.rechazada) avisos.push(paso.r.aviso ?? '')
    st = paso.st
  }
  return { st, avisos }
}
const completo = (v: string) => errorNumeroExpediente(v, { exigirCompleto: true })

describe('TASK-UX-04E-FIX-10 (H-1): los 183 casos de la auditoría se rechazan', () => {
  it('la tabla tiene los 183 casos', () => {
    expect(H1).toHaveLength(183)
    expect(new Set(H1.map((c) => c.join('|'))).size).toBe(183)
  })

  it.each(H1)('«%s» [%i,%i) + «%s»: rechazado; no se forma «%s»', (valor, inicio, fin, texto, defectuoso) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEPARACION_AUTOMATICA_ALTERA)
    // Valor anterior conservado y selección restaurada.
    expect(st).toEqual(en(valor, inicio, fin))
    expect(st.v).not.toBe(defectuoso)
  })

  it.each(H1)('«%s» [%i,%i) + «%s» tecleado carácter a carácter: nunca se llega a «%s»', (valor, inicio, fin, texto, defectuoso) => {
    const { st, avisos } = teclear(en(valor, inicio, fin), texto)
    expect(st.v).not.toBe(defectuoso)
    expect(avisos.length).toBeGreaterThan(0)
  })

  it('reproducción principal: clic en 12 + «A» conserva el número sin incidente, inválido como estaba', () => {
    const { st, r } = insertar(en(SIN_INCIDENTE, 12), 'A')
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(SIN_INCIDENTE, 12))
    expect(st.v.split('-')).toEqual(['00999', '2026', '0501', 'JR', 'CI', '01'])
    expect(completo(st.v)).not.toBeNull()
  })
})

describe('TASK-UX-04E-FIX-10: otros segmentos escritos desplazados o desbordados', () => {
  it.each([
    // Desplazado a la derecha (sobran segmentos antes): «0501» solo cabe en posiciones anteriores.
    ['0099-0-0-0-0501-JR-', 6, 12, '8', '0099-0850-1-JR-'],
    // Falta el año: «0», en su lugar, recibiría el «0» del distrito.
    ['00999-0-0501-JR', 7, 9, '0', '00999-0050-1-JR'],
    // Año desbordado («20260»): escribir dentro no reparte sus dígitos.
    ['00999-20260-0501-JR', 11, 11, 'A', '00999-2026-0-A-0501-JR'],
    ['00999-20260-0501-JR', 9, 10, '0', '00999-2020-0-0501-JR'],
    ['4444-2026-4444-AB-AB-4', 12, 13, 'B', '4444-2026-44-B4-AB-AB-4'],
  ] as const)('«%s» [%i,%i) + «%s»: rechazado; no se forma «%s»', (valor, inicio, fin, texto, defectuoso) => {
    const { st, r } = insertar(en(valor, inicio, fin), texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEPARACION_AUTOMATICA_ALTERA)
    expect(st).toEqual(en(valor, inicio, fin))
    expect(st.v).not.toBe(defectuoso)
  })

  it('el año desbordado se repara con un separador explícito', () => {
    expect(insertar(en('00999-20260-0501-JR', 10), '-').st).toEqual(en('00999-2026-0-0501-JR', 11))
    const r = separarSegmentoExpediente('00999-20260-0501-JR', 10, 10)
    expect(r).toMatchObject({ valor: '00999-2026-0-0501-JR', seleccionInicio: 11, rechazada: false })
  })
})

describe('TASK-UX-04E-FIX-10: R-1 (FIX-08) sigue rechazado', () => {
  it.each([
    [6, '0'],
    [7, '0'],
    [8, '0'],
    [9, '0'],
    [6, '20'],
  ] as const)('cursor en %i + «%s»', (posicion, texto) => {
    const { st, r } = insertar(en(SIN_INCIDENTE, posicion), texto)
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_SEPARACION_AUTOMATICA_ALTERA)
    expect(st).toEqual(en(SIN_INCIDENTE, posicion))
  })
})

describe('TASK-UX-04E-FIX-10: reparaciones legítimas (FIX-09) siguen permitidas', () => {
  it('escribir el incidente al final del año completa el número', () => {
    expect(insertar(en(SIN_INCIDENTE, 10), '0').st).toEqual(en(COMPLETO, 12))
    expect(insertar(en(SIN_INCIDENTE, 11), '0-').st).toEqual(en(COMPLETO, 13))
  })

  it('separar «0501» de forma explícita (guion o «Separar segmento») es una decisión del usuario', () => {
    expect(insertar(en(SIN_INCIDENTE, 12), '-').st).toEqual(en('00999-2026-0-501-JR-CI-01', 13))
    expect(separarSegmentoExpediente(SIN_INCIDENTE, 12, 12)).toMatchObject({
      valor: '00999-2026-0-501-JR-CI-01',
      rechazada: false,
    })
  })

  it('corregir un segmento seleccionándolo y pegando o escribiendo', () => {
    expect(insertar(en(SIN_INCIDENTE, 11, 15), '0-0501').st).toEqual(en(COMPLETO, 17))
    expect(insertar(en(SIN_INCIDENTE, 11, 15), '0').st).toEqual(en('00999-2026-0-JR-CI-01', 12))
  })

  it('seleccionar todo y pegar un número completo', () => {
    expect(insertar(en(SIN_INCIDENTE, 0, SIN_INCIDENTE.length), COMPLETO).st).toEqual(en(COMPLETO, 26))
  })

  it('modificar el año seleccionándolo, o borrándolo y escribiéndolo', () => {
    expect(insertar(en(SIN_INCIDENTE, 6, 10), '2025').st).toEqual(en('00999-2025-0501-JR-CI-01', 10))
    const borrado = tecla(en(SIN_INCIDENTE, 10), 'Backspace').st
    expect(insertar(borrado, '5').st).toEqual(en('00999-2025-0501-JR-CI-01', 10))
  })

  it('Supr y Retroceso dentro del segmento desplazado no reparten nada', () => {
    expect(tecla(en(SIN_INCIDENTE, 11), 'Delete').st).toEqual(en('00999-2026-501-JR-CI-01', 11))
    expect(tecla(en(SIN_INCIDENTE, 15), 'Backspace').st).toEqual(en('00999-2026-050-JR-CI-01', 14))
  })

  it('construir el número progresivamente con separadores', () => {
    const { st, avisos } = teclear(en('', 0), COMPLETO)
    expect(avisos).toEqual([])
    expect(st.v).toBe(COMPLETO)
  })

  it('reparar una concatenación paso a paso («Separar segmento»), como en las pruebas heredadas', () => {
    // TASK-UX-04E-FIX-14 (H-1): el separador escrito dentro de una concatenación ya no materializa cortes automáticos
    // («2026|00…»): queda «202600501JRCI01» junto y el usuario separa el año (10). Ver TaskUx04eFix14.
    let r = separarSegmentoExpediente('00999202600501JRCI01', 5, 5)
    expect(r).toMatchObject({ valor: '00999-202600501JRCI01', rechazada: false })
    r = separarSegmentoExpediente(r.valor, 10, 10)
    expect(r).toMatchObject({ valor: '00999-2026-00501JRCI01', rechazada: false })
    r = separarSegmentoExpediente(r.valor, 12, 12)
    expect(r).toMatchObject({ valor: '00999-2026-0-0501JRCI01', rechazada: false })
    r = separarSegmentoExpediente(r.valor, 17, 17)
    expect(r).toMatchObject({ valor: '00999-2026-0-0501-JRCI01', rechazada: false })
    // «JRCI01» no puede ser órgano ni ningún segmento posterior: separar «JR» deja «CI» y «01», partidos entre la
    // letra y el dígito.
    r = separarSegmentoExpediente(r.valor, 20, 20)
    expect(r).toMatchObject({ valor: COMPLETO, seleccionInicio: 21, rechazada: false })
  })

  it('el resto letras+dígitos de una concatenación se parte entre la letra y el dígito', () => {
    expect(insertar(en('00999-2026-0-0501-JRCI01', 20), '-').st.v).toBe(COMPLETO)
    expect(insertar(en('00999-2026-0-0501-JR-CI01', 23), '-').st.v).toBe(COMPLETO)
  })

  it('el pegado completo sin separadores sigue interpretándose', () => {
    expect(insertar(en('', 0), '000120260AY01JC1').st).toEqual(en('0001-2026-0-AY01-J-C-1', 22))
  })
})

describe('TASK-UX-04E-FIX-10: regresiones anteriores', () => {
  it('F-1 (FIX-07): reemplazar el «0» del incidente por «A» en «…-0501-JRJRCI» se rechaza', () => {
    const { st, r } = insertar(en('00999-2026-0-0501-JRJRCI', 12, 13), 'A')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_REEMPLAZO_UNE_SEGMENTOS)
    expect(st).toEqual(en('00999-2026-0-0501-JRJRCI', 12, 13))
  })

  it('H-A: pegar «CI-» en el hueco y teclear «1» no cambia el juzgado', () => {
    const pegado = insertar(en('00999-2026-0-0501-JR--01', 21), 'CI-').st
    expect(pegado).toEqual(en(COMPLETO, 24, 24, 24))
    const { st, avisos } = teclear(pegado, '1')
    expect(st).toEqual(en(COMPLETO, 24, 24, 24))
    expect(avisos).toEqual([MENSAJE_SEGMENTO_YA_ESCRITO])
  })

  it('H-D: Supr sobre el guion obligatorio y «1» no cambia el juzgado', () => {
    const { st, avisos } = teclear(tecla(en(COMPLETO, 23), 'Delete').st, '1')
    expect(st).toEqual(en(COMPLETO, 24, 24, 24))
    expect(avisos).toEqual([MENSAJE_SEGMENTO_YA_ESCRITO])
  })

  it('H-G: un separador dentro de un segmento con segmentos escritos detrás se rechaza', () => {
    const { st, r } = insertar(en('00999-2026-0-0501-JR--01', 19), '-')
    expect(r.aviso).toBe(MENSAJE_SEPARADOR_ALTERA_SEGMENTOS)
    expect(st).toEqual(en('00999-2026-0-0501-JR--01', 19))
  })

  it('H-I: un separador detrás del último segmento se rechaza', () => {
    const { st, r } = insertar(en(COMPLETO, 26), '-')
    expect(r.rechazada).toBe(true)
    expect(st).toEqual(en(COMPLETO, 26))
  })

  it('H-K, escenario original de FIX-07: «…-0501--CI-01» + «J» + pegar «R-CI» se rechaza (modificaría «CI-01»)', () => {
    const tras = insertar(en('00999-2026-0-0501--CI-01', 18), 'J').st
    expect(tras).toEqual(en('00999-2026-0-0501-J-CI-01', 19))
    const { st, r } = insertar(tras, 'R-CI')
    expect(r.rechazada).toBe(true)
    expect(r.aviso).toBe(MENSAJE_PEGADO_ALTERA_SEGMENTOS)
    expect(st).toEqual(en('00999-2026-0-0501-J-CI-01', 19))
  })

  it('H-K, escenario reconstruido por la auditoría de FIX-09: «…-0501-J» + pegar «R-CI» se acepta (nada escrito detrás)', () => {
    const { st, r } = insertar(en('00999-2026-0-0501-J', 19), 'R-CI')
    expect(r.rechazada).toBe(false)
    expect(st.v).toBe('00999-2026-0-0501-JR-CI')
  })
})

// ---------------------------------------------------------------- invariante independiente
// Procedencia de los caracteres, sin usar la validez de los segmentos ni la del resultado: cada carácter del valor
// anterior lleva su índice; los nuevos, -1. La máscara conserva el orden de los caracteres que no son separadores,
// así que se emparejan en orden. Dos caracteres ya escritos, consecutivos entre los conservados y del mismo segmento
// anterior, no pueden acabar en segmentos distintos si el usuario no escribió un separador entre ellos.
// Solo se admite (y no se cuenta) el corte de un texto de más de 6 caracteres, que no cabe en ningún segmento, y el
// corte entre una letra y un dígito, que el tipo de cada carácter impone. Cualquier otro reparto es una violación.
const SEP = /[\s\-_./\\,]/
const repartosAutomaticos = (antes: string, inicio: number, fin: number, insertado: string, despues: string) => {
  const crudo = antes.slice(0, inicio) + insertado + antes.slice(fin)
  const origen: number[] = []
  for (let i = 0; i < crudo.length; i += 1) {
    if (SEP.test(crudo[i])) continue
    origen.push(i < inicio ? i : i < inicio + insertado.length ? -1 : i - insertado.length + (fin - inicio))
  }
  const segDespues: number[] = []
  let s = 0
  for (const c of despues) {
    if (SEP.test(c)) s += 1
    else segDespues.push(s)
  }
  if (segDespues.length !== origen.length) return { desconocido: true, mismoTipo: [] as string[] }
  const segAntes: number[] = []
  s = 0
  for (const c of antes) {
    if (SEP.test(c)) s += 1
    segAntes.push(s)
  }
  const textoSegmento = (i: number) => antes.split(SEP)[segAntes[i]]
  const separadorDelUsuario = SEP.test(insertado)
  const mismoTipo: string[] = []
  let previo = -1
  for (let k = 0; k < origen.length; k += 1) {
    if (origen[k] < 0) continue
    if (previo >= 0) {
      const a = origen[previo]
      const b = origen[k]
      const cortadoPorUsuario = separadorDelUsuario && a < inicio && b >= fin
      if (segAntes[a] === segAntes[b] && segDespues[previo] !== segDespues[k] && !cortadoPorUsuario) {
        const t = textoSegmento(a)
        const tipos = /[0-9]/.test(antes[a]) === /[0-9]/.test(antes[b])
        if (tipos && t.length <= 6) mismoTipo.push(`${antes}[${inicio},${fin})+«${insertado}» → ${despues}`)
      }
    }
    previo = k
  }
  return { desconocido: false, mismoTipo }
}

describe('TASK-UX-04E-FIX-10: invariante de procedencia (independiente de la lógica de producción)', () => {
  it('la comprobación detecta H-1 (control positivo sobre el valor que aceptaba FIX-09)', () => {
    expect(repartosAutomaticos(SIN_INCIDENTE, 12, 12, 'A', '00999-2026-0-A501-JR-CI-01').mismoTipo).toHaveLength(1)
    expect(repartosAutomaticos(SIN_INCIDENTE, 6, 6, '0', '00999-0202-6-0501-JR-CI-01').mismoTipo).toHaveLength(1)
    expect(repartosAutomaticos(SIN_INCIDENTE, 10, 10, '0', COMPLETO).mismoTipo).toHaveLength(0)
  })

  it('ninguna edición aceptada de un paso reparte en silencio dos caracteres contiguos del mismo tipo', () => {
    const bases = [
      COMPLETO,
      SIN_INCIDENTE,
      '00999-2026-00501-JR-CI-01',
      '2026-2026-2026-J-J-2',
      '2026-2026-22026-J-J-2',
      '4444-2026-4444-AB-AB-44',
      '1234-2020-1212AB-JR-CI-012',
      '1234-12-12AB-JR-CI-012',
      '00999-0-0501-JR-CI-01',
      '00999-2026-0-JR-CI-01',
      '0099-0-0-0-0501-JR-',
      '00999-2026-0-0-0501-JR-CI-01',
      '00999-2026-0050-0501-JR-CI-01',
      '00999-20260-0501-JR',
      '00999202600501JRCI01',
      '00999-2026-0-0501-JRCI01',
      '00999-2026-0-0501-JR-CI01',
    ]
    const textos = ['0', '1', '9', 'A', 'J', '-', 'AB', '1A', 'A1', '20', '05', 'JR']
    let aceptadas = 0
    const violaciones: string[] = []
    for (const v of bases) {
      for (let i = 0; i <= v.length; i += 1) {
        for (let f = i; f <= Math.min(v.length, i + 2); f += 1) {
          for (const x of textos) {
            const { st, r } = insertar(en(v, i, f), x)
            if (r.rechazada || st.v === v) continue
            aceptadas += 1
            violaciones.push(...repartosAutomaticos(v, i, f, x, st.v).mismoTipo)
          }
        }
      }
    }
    expect(aceptadas).toBeGreaterThan(1000)
    expect(violaciones).toEqual([])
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

describe('TASK-UX-04E-FIX-10 en el campo del número de expediente', () => {
  it('H-1 en el campo: clic en 12 + «A»; valor, cursor y aviso; nada emitido por onChange', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial={SIN_INCIDENTE} />)
    clic(campo(), 12)
    escribirEnCampo(campo(), 'A')
    expect(campo().value).toBe(SIN_INCIDENTE)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([12, 12])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEPARACION_AUTOMATICA_ALTERA)
    expect(emitidos).toEqual([])
  })

  it.each(H1)('«%s» [%i,%i) + «%s» en el campo: valor, selección y aviso; onChange no emite nada', (valor, inicio, fin, texto) => {
    emitidos.length = 0
    render(<CampoExpediente inicial={valor} />)
    clic(campo(), inicio, fin)
    // Un carácter se teclea; varios llegan de una vez (pegado, autocompletado o IME).
    if (texto.length === 1) escribirEnCampo(campo(), texto)
    else pegarEnCampo(campo(), texto)
    expect(campo().value).toBe(valor)
    expect([campo().selectionStart, campo().selectionEnd]).toEqual([inicio, fin])
    expect(screen.getByRole('alert')).toHaveTextContent(MENSAJE_SEPARACION_AUTOMATICA_ALTERA)
    expect(emitidos).toEqual([])
  })

  it('reparación deliberada en el campo: clic al final del año y teclear el incidente', () => {
    emitidos.length = 0
    render(<CampoExpediente inicial={SIN_INCIDENTE} />)
    clic(campo(), 10)
    escribirEnCampo(campo(), '0')
    expect(campo().value).toBe(COMPLETO)
    expect(emitidos).toEqual([COMPLETO])
    expect(screen.queryByRole('alert')).toBeNull()
  })
})
