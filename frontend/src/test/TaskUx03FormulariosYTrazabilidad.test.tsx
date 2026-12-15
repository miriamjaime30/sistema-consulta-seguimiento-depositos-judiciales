import { afterEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import {
  aplicarMascaraExpediente,
  descomponerNumeroExpediente,
  errorNumeroExpediente,
  normalizarNumeroExpediente,
} from '../utils/numeroExpediente'
import {
  validarCorreo,
  validarDni,
  validarFechaEmision,
  validarMonto,
  validarNombrePersona,
  validarNumeroDeposito,
  validarRelacionExpediente,
  validarTelefono,
  validarTextoInstitucional,
} from '../utils/validacionesFormulario'
import {
  limpiarCacheReferenciasUsuario,
  MAX_IDS_POR_CONSULTA,
  resolverReferenciaUsuario,
  textoReferenciaUsuario,
  USUARIO_NO_IDENTIFICADO,
} from '../services/referenciasUsuario.service'
import { apiClient } from '../services/api.client'
import { judicialService } from '../services/judicial.service'
import { Select } from '../components/common/Select'
import { AsociacionesPanel } from '../components/judicial/AsociacionesPanel'
import type { AsociacionBeneficiario, SolicitudCambio } from '../types/expediente.types'

/**
 * TASK-UX-03: reglas compartidas de los formularios (máscara del expediente y validaciones reactivas),
 * resolución de identidades legibles y trazabilidad cronológica de asociaciones.
 */

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`

describe('TASK-UX-03 (A): máscara del número de expediente', () => {
  it('conserva los separadores escritos, convierte a mayúsculas y acepta Espacio como separador', () => {
    expect(aplicarMascaraExpediente('00999-2026-0').valor).toBe('00999-2026-0')
    expect(aplicarMascaraExpediente('00999-2026-0-0501-jr-ci-01')).toMatchObject({
      valor: '00999-2026-0-0501-JR-CI-01',
      estado: 'completo',
    })
    expect(normalizarNumeroExpediente(' 00999 2026 0 0501 jr ci 01 ')).toBe('00999-2026-0-0501-JR-CI-01')
  })

  it('distingue vacío, parcial e inválido sin descartar caracteres en silencio', () => {
    expect(aplicarMascaraExpediente('').estado).toBe('vacio')
    expect(aplicarMascaraExpediente('00999-20').estado).toBe('parcial')
    const invalido = aplicarMascaraExpediente('EXP-2026-0001')
    expect(invalido.estado).toBe('invalido')
    expect(invalido.valor).toBe('EXP-2026-0001')
    expect(invalido.motivo).toMatch(/«E» no es válido en el número secuencial/)
    expect(invalido.indiceError).toBe(0)
    expect(aplicarMascaraExpediente('00999-2026-0-0501-JR-CI-0123').estado).toBe('invalido')
  })

  it('solo exige el número completo al intentar buscar o enviar', () => {
    expect(errorNumeroExpediente('00999-20')).toBeNull()
    expect(errorNumeroExpediente('00999-20', { exigirCompleto: true })).toMatch(/incompleto: falta completar el año/)
    expect(errorNumeroExpediente('', { exigirCompleto: true })).toMatch(/Ingrese el número oficial/)
    expect(errorNumeroExpediente('', { exigirCompleto: true, obligatorio: false })).toBeNull()
  })

  it('descompone el número en los atributos coherentes del expediente', () => {
    expect(descomponerNumeroExpediente('00999-2026-0-0501-JR-CI-01')).toEqual({
      secuencial: '00999',
      anio: 2026,
      incidente: '0',
      codigoDistritoJudicial: '0501',
      tipoOrgano: 'JR',
      especialidad: 'CI',
      numeroJuzgado: '01',
    })
    expect(descomponerNumeroExpediente('00999-2026')).toBeNull()
  })
})

describe('TASK-UX-03 (D, E, F): validaciones reactivas compartidas', () => {
  it('nombres de personas: admite tildes, ñ, apóstrofos, guiones y partículas; rechaza dígitos y símbolos', () => {
    const opciones = { max: 100, etiqueta: 'Los nombres', plural: true }
    expect(validarNombrePersona("María-José De la Cruz O'Higgins Ñahui", opciones)).toBeNull()
    expect(validarNombrePersona('Juan2', opciones)).toBe(
      'Los nombres solo pueden contener letras, espacios, apóstrofos, guiones y puntos.'
    )
    expect(validarNombrePersona('', opciones)).toBe('Los nombres son obligatorios.')
    expect(validarNombrePersona('', { max: 10, etiqueta: 'El secretario' })).toBe('El secretario es obligatorio.')
  })

  it('textos institucionales: admiten dígitos y puntuación habitual, exigen una letra y concuerdan en género', () => {
    const opciones = { max: 150, etiqueta: 'El depositante' }
    expect(validarTextoInstitucional('Inversiones 2000 S.A.C.', opciones)).toBeNull()
    expect(validarTextoInstitucional('1.er Juzgado Civil de Huamanga', opciones)).toBeNull()
    expect(validarTextoInstitucional('12345', opciones)).toMatch(/caracteres no permitidos/)
    expect(validarTextoInstitucional('Empresa <script>', opciones)).toMatch(/caracteres no permitidos/)
    expect(validarTextoInstitucional('', { max: 100, etiqueta: 'La materia procesal', femenino: true })).toBe(
      'La materia procesal es obligatoria.'
    )
    expect(validarTextoInstitucional('', { max: 100, etiqueta: 'La observación', obligatorio: false })).toBeNull()
  })

  it('DNI, teléfono y correo', () => {
    expect(validarDni('45128934')).toBeNull()
    expect(validarDni('4512893')).toMatch(/exactamente 8 dígitos/)
    expect(validarDni('4512893A')).toMatch(/solo puede contener dígitos/)
    expect(validarTelefono('')).toBeNull()
    expect(validarTelefono('+51 966 123 456')).toBeNull()
    expect(validarTelefono('PHONE-TEST-001')).toMatch(/entre 6 y 15 dígitos/)
    expect(validarCorreo('maria@dominio.pe')).toBeNull()
    expect(validarCorreo('a@b')).toMatch(/correo electrónico válido/)
    expect(validarCorreo('con espacio@dominio.pe')).toMatch(/correo electrónico válido/)
  })

  it('monto, número de depósito y relación con el expediente', () => {
    expect(validarMonto('1500.50')).toBeNull()
    expect(validarMonto('0')).toMatch(/mayor o igual a 0.01/)
    expect(validarMonto('1500.505')).toMatch(/hasta 2 decimales/)
    expect(validarMonto('-5')).toMatch(/hasta 2 decimales/)
    expect(validarNumeroDeposito('dep-2026-00999')).toBeNull()
    expect(validarNumeroDeposito('DEP 2026')).toMatch(/solo puede contener/)
    expect(validarRelacionExpediente('DEMANDANTE')).toBeNull()
    expect(validarRelacionExpediente('TERCERO_LEGITIMADO')).toBeNull()
    expect(validarRelacionExpediente('Demandante 1')).toMatch(/código en mayúsculas/)
  })

  it('fecha de emisión: no futura ni anterior al año del expediente', () => {
    const ahora = new Date(2026, 5, 15, 12, 0).getTime()
    expect(validarFechaEmision('2026-06-15T10:00', { anioExpediente: 2026, ahora })).toBeNull()
    expect(validarFechaEmision('2026-06-16T10:00', { anioExpediente: 2026, ahora })).toMatch(/posterior/)
    expect(validarFechaEmision('2025-12-31T10:00', { anioExpediente: 2026, ahora })).toMatch(/anterior al año/)
    expect(validarFechaEmision('2026-02-31T10:00', { ahora })).toMatch(/no es una fecha/)
  })
})

describe('TASK-UX-03: lista controlada accesible', () => {
  it('asocia la etiqueta, ofrece solo las opciones indicadas y anuncia el error', () => {
    render(
      <Select
        label="Moneda"
        options={[
          { value: 'PEN', label: 'PEN — Soles' },
          { value: 'USD', label: 'USD — Dólares estadounidenses' },
        ]}
        value="PEN"
        onChange={() => undefined}
        error="Seleccione una moneda admitida."
      />
    )
    const select = screen.getByLabelText('Moneda')
    expect(within(select).getAllByRole('option').map((o) => o.getAttribute('value'))).toEqual(['PEN', 'USD'])
    expect(select).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByRole('alert')).toHaveTextContent('Seleccione una moneda admitida.')
  })
})

describe('TASK-UX-03 (H): referencias legibles de usuarios', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    limpiarCacheReferenciasUsuario()
  })

  it('agrupa las consultas del mismo ciclo en una sola petición y guarda el resultado en caché', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue([
      { idUsuario: uuid(1), nombreCompleto: 'Rosa Quispe' },
    ])
    const [a, b] = await Promise.all([resolverReferenciaUsuario(uuid(1)), resolverReferenciaUsuario(uuid(2))])
    expect(get).toHaveBeenCalledTimes(1)
    expect(get.mock.calls[0][0]).toContain('/users/referencias?ids=')
    expect(a && textoReferenciaUsuario(a)).toBe('Rosa Quispe')
    expect(b).toBeNull()

    await resolverReferenciaUsuario(uuid(1))
    expect(get).toHaveBeenCalledTimes(1)
  })

  it(`divide los lotes en grupos de ${MAX_IDS_POR_CONSULTA} identificadores`, async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue([])
    await Promise.all(Array.from({ length: MAX_IDS_POR_CONSULTA + 1 }, (_, i) => resolverReferenciaUsuario(uuid(i + 1))))
    expect(get).toHaveBeenCalledTimes(2)
  })

  it('no consulta valores que no son UUID y libera la caché si la consulta falla', async () => {
    const get = vi.spyOn(apiClient, 'get').mockRejectedValueOnce(new TypeError('Network failure'))
    expect(await resolverReferenciaUsuario('no-es-un-uuid')).toBeNull()
    expect(get).not.toHaveBeenCalled()

    expect(await resolverReferenciaUsuario(uuid(3))).toBeNull()
    get.mockResolvedValueOnce([{ idUsuario: uuid(3), nombreCompleto: 'Luis Pérez' }])
    const reintento = await resolverReferenciaUsuario(uuid(3))
    expect(reintento?.nombreCompleto).toBe('Luis Pérez')
    expect(get).toHaveBeenCalledTimes(2)
  })

  it('el texto neutral no contiene el identificador', () => {
    expect(textoReferenciaUsuario({ idUsuario: uuid(4), nombreCompleto: '' })).toBe(USUARIO_NO_IDENTIFICADO)
    expect(textoReferenciaUsuario({ idUsuario: uuid(4), nombreCompleto: null })).toBe(USUARIO_NO_IDENTIFICADO)
  })

  it('TASK-UX-03C (D3): muestra solo el nombre, nunca el nombre de usuario aunque un servidor antiguo lo envíe', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValue([
      { idUsuario: uuid(5), username: 'rquispe', nombreCompleto: 'Rosa Quispe' },
      { idUsuario: uuid(6), username: 'sin.nombre', nombreCompleto: null },
    ])
    const [conNombre, sinNombre] = await Promise.all([resolverReferenciaUsuario(uuid(5)), resolverReferenciaUsuario(uuid(6))])
    expect(conNombre && textoReferenciaUsuario(conNombre)).toBe('Rosa Quispe')
    expect(sinNombre && textoReferenciaUsuario(sinNombre)).toBe(USUARIO_NO_IDENTIFICADO)
    expect(USUARIO_NO_IDENTIFICADO).not.toMatch(/[0-9a-f]{8}-/)
  })
})

describe('TASK-UX-03 (B, H): asociaciones con identificadores de negocio y línea de tiempo', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    limpiarCacheReferenciasUsuario()
  })

  const asociacion: AsociacionBeneficiario = {
    idRelacion: 5,
    idBeneficiario: 30,
    idExpediente: 40,
    relacionExpediente: 'DEMANDANTE',
    fechaInicio: '2026-01-10T15:00:00Z',
    fechaFin: '2026-03-01T15:00:00Z',
    estadoAsociacion: 'REVOCADO',
    autorizado: false,
    motivoDesvinculacion: 'Resolución N.° 12',
    creadoEn: '2026-01-10T15:00:00Z',
    idUsuarioRegistra: uuid(1),
    idUsuarioRevoca: uuid(2),
    idSolicitudRevocacion: 70,
  }

  const solicitud: SolicitudCambio = {
    idSolicitudCambio: 70,
    idRelacion: 5,
    idUsuarioRegistra: uuid(1),
    idUsuarioValida: uuid(2),
    tipoCambio: 'REVOCACION_ASOCIACION',
    datosPropuestos: JSON.stringify({ motivo: 'Resolución N.° 12' }),
    estadoSolicitud: 'APROBADA',
    fechaRegistro: '2026-02-01T15:00:00Z',
    fechaObservacion: '2026-02-05T15:00:00Z',
    idUsuarioObserva: uuid(2),
    motivoObservacion: 'Adjunte la resolución',
    fechaSubsanacion: '2026-02-10T15:00:00Z',
    respuestaSubsanacion: 'Se adjunta la resolución',
    fechaValidacion: '2026-03-01T15:00:00Z',
    rondaRevision: 2,
  }

  it('busca por número oficial, identifica la fila con datos de negocio y ordena la trazabilidad', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValue([
      { idUsuario: uuid(1), nombreCompleto: 'Rosa Quispe' },
      { idUsuario: uuid(2), nombreCompleto: 'Luis Pérez' },
    ])
    const porNumero = vi.spyOn(judicialService, 'getExpedienteByNumero').mockResolvedValue({
      idExpediente: 40,
      numeroExpediente: '00040-2026-0-0501-JR-CI-01',
      anio: 2026,
      codigoDistritoJudicial: '0501',
      tipoOrgano: 'JR',
      especialidad: 'CI',
      numeroJuzgado: '01',
      estado: 'EN_TRAMITE',
    })
    vi.spyOn(judicialService, 'getAsociacionesByExpediente').mockResolvedValue([asociacion])
    vi.spyOn(judicialService, 'getBeneficiario').mockResolvedValue({
      idBeneficiario: 30,
      dni: '30303030',
      nombres: 'Carmen',
      apellidos: 'Sintetico',
      creadoEn: '2026-01-01T00:00:00Z',
    })
    const getExpediente = vi.spyOn(judicialService, 'getExpediente')
    vi.spyOn(judicialService, 'getSolicitudesByAsociacion').mockResolvedValue([solicitud])

    render(
      <AsociacionesPanel
        canConsult={true}
        canRequestRevocation={false}
        canConsultExpediente={true}
        canConsultBeneficiario={true}
      />
    )

    // El modo inicial es el número oficial, con máscara.
    expect(screen.getByLabelText(/Por N° de Expediente/i)).toBeChecked()
    fireEvent.change(screen.getByRole('textbox', { name: /Número de Expediente/i }), {
      target: { value: '00040 2026 0 0501 jr ci 01' },
    })
    expect(screen.getByRole('textbox', { name: /Número de Expediente/i })).toHaveValue('00040-2026-0-0501-JR-CI-01')
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))

    await waitFor(() => expect(porNumero).toHaveBeenCalledWith('00040-2026-0-0501-JR-CI-01', expect.any(AbortSignal)))
    const identificacion = await screen.findByTestId('asociacion-identificacion')
    expect(identificacion).toHaveTextContent('00040-2026-0-0501-JR-CI-01')
    await waitFor(() => expect(identificacion).toHaveTextContent('Carmen Sintetico (DNI ****3030)'))
    expect(identificacion).not.toHaveTextContent(/#\d/)
    // El número ya se conocía por la búsqueda: no se vuelve a consultar el expediente.
    expect(getExpediente).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: /Ver trazabilidad/i }))
    const linea = await screen.findByRole('list', { name: /Línea de tiempo de la asociación/i })
    const eventos = within(linea).getAllByRole('listitem')
    expect(eventos.map((e) => e.textContent ?? '')).toEqual([
      expect.stringMatching(/Registro de la asociación \(DEMANDANTE\)/),
      expect.stringMatching(/Revocación de asociación: solicitud registrada/),
      expect.stringMatching(/solicitud observada \(última observación registrada\).*Adjunte la resolución/),
      // TASK-UX-03C (D8): sin idUsuarioSubsana no se atribuye la subsanación al registrador.
      expect.stringMatching(/observación subsanada \(última subsanación registrada\) · usuario no registrado · Se adjunta la resolución/),
      expect.stringMatching(/solicitud aprobada/),
      expect.stringMatching(/Fin de la asociación \(estado: Revocad[oa]\).*Resolución N.° 12/),
    ])
    await waitFor(() => expect(eventos[0]).toHaveTextContent('Rosa Quispe'))
    expect(eventos[2]).toHaveTextContent('Luis Pérez')
    expect(linea.textContent).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-/)
    expect(eventos[3]).not.toHaveTextContent('Rosa Quispe')
    // TASK-UX-03C (D8): lo que no puede reconstruirse se separa de los hechos registrados.
    const incompleto = screen.getByRole('list', { name: /Partes de la historia que no pueden reconstruirse/i })
    expect(incompleto).toHaveTextContent(/Solicitud #70: tuvo 2 rondas de revisión.*la ronda anterior no puede reconstruirse/)
    expect(incompleto).toHaveTextContent(/Solicitud #70: el servidor no registró qué usuario subsanó/)
  })

  it('un número de expediente incompleto no se consulta', () => {
    const porNumero = vi.spyOn(judicialService, 'getExpedienteByNumero')
    render(<AsociacionesPanel canConsult={true} canRequestRevocation={false} canConsultExpediente={true} />)
    fireEvent.change(screen.getByRole('textbox', { name: /Número de Expediente/i }), { target: { value: '00040-2026' } })
    fireEvent.click(screen.getByRole('button', { name: /Consultar asociaciones/i }))
    expect(screen.getByText(/Complete el número oficial del expediente/)).toBeInTheDocument()
    expect(porNumero).not.toHaveBeenCalled()
  })
})
