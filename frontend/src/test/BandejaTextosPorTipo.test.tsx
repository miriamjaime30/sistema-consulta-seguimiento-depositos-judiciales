import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react'
import { SolicitudesValidacionPanel } from '../components/judicial/SolicitudesValidacionPanel'
import { judicialService } from '../services/judicial.service'
import type { PageResponse } from '../types/api.types'
import {
  extractSolicitudMotivo,
  SIN_MOTIVO_ESPECIFICADO,
  type SolicitudCambio,
} from '../types/expediente.types'

/**
 * TASK-102: textos de la bandeja según el tipo de solicitud (H1) y motivos sin JSON crudo (H2).
 */

const SOLICITANTE = '11111111-1111-4111-8111-111111111111'
const VALIDADOR = '22222222-2222-4222-8222-222222222222'
const PROVEIDO_UUID = '9b2c4e1a-3f5d-4a7b-8c9d-0e1f2a3b4c5d'
const HASH = 'a'.repeat(64)

/** Payload real de AltaDepositoPanel (con proveído, hash e identificadores). */
const PAYLOAD_ALTA = JSON.stringify({
  accion: 'ALTA_DEPOSITO',
  idExpediente: 20,
  idBeneficiario: 7,
  numeroDeposito: 'DEP-2026-0101',
  depositante: 'BANCO DE LA NACION',
  moneda: 'PEN',
  monto: 1250.5,
  fechaEmision: '2026-12-02T15:30:00.000Z',
  organoJurisdiccional: '1ER JUZGADO CIVIL',
  secretario: 'SEC. PRUEBA',
  demandante: 'MARIA QUISPE',
  demandado: 'JUAN PEREZ',
  motivoDeposito: 'Consignación alimentaria',
  proveidoArchivoUuid: PROVEIDO_UUID,
  proveidoHashSha256: HASH,
})

/** Payload real de ModificacionDepositoPanel. */
const PAYLOAD_MODIFICACION = JSON.stringify({
  accion: 'MODIFICACION_DEPOSITO',
  organoJurisdiccional: '2DO JUZGADO CIVIL',
  secretario: 'SEC. NUEVO',
  demandante: 'DEMANDANTE',
  demandado: 'DEMANDADO',
  motivoCambio: 'Corrección del juzgado asignado',
  motivoDeposito: 'Consignación alimentaria',
})

/** Campos admitidos por DepositoSolicitudPayloadValidator para ANULACION_DEPOSITO. */
const PAYLOAD_ANULACION = JSON.stringify({
  accion: 'ANULACION_DEPOSITO',
  estadoDeposito: 'ANULADO',
  motivo: 'Duplicidad de registro',
})

/** Propuesta que arma SolicitudCambioService para REVOCACION_ASOCIACION. */
const PAYLOAD_REVOCACION = JSON.stringify({
  accion: 'REVOCACION_ASOCIACION',
  estadoAsociacion: 'REVOCADO',
  autorizado: false,
  motivo: 'Mandato judicial N° 08',
})

/**
 * TASK-77G: datos de revisión que el backend entrega en GET /solicitudes-cambio/{id} (números de negocio,
 * instantánea anterior capturada por el servidor y beneficiario con DNI enmascarado).
 */
const DATOS_ANTERIORES = JSON.stringify({
  numeroDeposito: 'DEP-2026-0090',
  depositante: 'BANCO DE LA NACION',
  moneda: 'PEN',
  monto: 900,
  estadoDeposito: 'PENDIENTE_PROVEIDO',
  organoJurisdiccional: '1ER JUZGADO CIVIL',
  secretario: 'SEC. ANTERIOR',
  demandante: 'DEMANDANTE',
  demandado: 'DEMANDADO',
  motivoDeposito: 'Consignación alimentaria',
  tieneProveido: false,
})

const REVISION_ALTA: Partial<SolicitudCambio> = {
  numeroExpediente: '00020-2026-0-0501-JR-CI-01',
  beneficiarioNombre: 'Lucia Ramos',
  beneficiarioDniEnmascarado: '****6677',
}

const REVISION_DEPOSITO: Partial<SolicitudCambio> = {
  numeroExpediente: '00020-2026-0-0501-JR-CI-01',
  numeroDeposito: 'DEP-2026-0090',
  datosAnteriores: DATOS_ANTERIORES,
}

const solicitud = (over: Partial<SolicitudCambio>): SolicitudCambio => ({
  idSolicitudCambio: 90,
  idDeposito: null,
  idExpediente: 20,
  idRelacion: null,
  idUsuarioRegistra: SOLICITANTE,
  idUsuarioValida: null,
  tipoCambio: 'ALTA_DEPOSITO',
  datosPropuestos: PAYLOAD_ALTA,
  estadoSolicitud: 'PENDIENTE',
  fechaRegistro: '2026-11-25T10:30:00Z',
  fechaValidacion: null,
  motivoObservacion: null,
  ...over,
})

const pagina = (content: SolicitudCambio[]): PageResponse<SolicitudCambio> => ({
  content,
  page: 0,
  size: 20,
  totalElements: content.length,
  totalPages: 1,
  first: true,
  last: true,
})

const CASOS = [
  {
    tipo: 'ALTA_DEPOSITO',
    sol: solicitud({ idSolicitudCambio: 301, tipoCambio: 'ALTA_DEPOSITO', datosPropuestos: PAYLOAD_ALTA, ...REVISION_ALTA }),
    motivo: 'Consignación alimentaria',
    boton: 'Aprobar alta de depósito',
    descripcion: /esta solicitud de alta de depósito\?/,
    consecuencia: /se registrará el depósito judicial propuesto, con su primera versión, en estado «Pendiente de proveído»/,
    exitoAprobada: /Solicitud #301 aprobada: se registró el depósito judicial propuesto\./,
    exitoRechazada: /Solicitud #301 rechazada definitivamente; el depósito propuesto no se registró\./,
    consecuenciaRechazo: /el depósito propuesto no se registrará/,
  },
  {
    tipo: 'MODIFICACION_DEPOSITO',
    sol: solicitud({
      idSolicitudCambio: 302,
      idDeposito: 101,
      tipoCambio: 'MODIFICACION_DEPOSITO',
      datosPropuestos: PAYLOAD_MODIFICACION,
      ...REVISION_DEPOSITO,
      versionBaseVigente: true,
    }),
    motivo: 'Corrección del juzgado asignado',
    boton: 'Aprobar modificación de depósito',
    descripcion: /esta solicitud de modificación de depósito\?/,
    consecuencia: /se registrará una nueva versión vigente del depósito con los datos propuestos/,
    exitoAprobada: /Solicitud #302 aprobada: se registró la nueva versión vigente del depósito\./,
    exitoRechazada: /Solicitud #302 rechazada definitivamente; el depósito conserva su versión vigente\./,
    consecuenciaRechazo: /el depósito conservará su versión vigente sin cambios/,
  },
  {
    tipo: 'ANULACION_DEPOSITO',
    sol: solicitud({
      idSolicitudCambio: 303,
      idDeposito: 101,
      tipoCambio: 'ANULACION_DEPOSITO',
      datosPropuestos: PAYLOAD_ANULACION,
      ...REVISION_DEPOSITO,
    }),
    motivo: 'Duplicidad de registro',
    boton: 'Aprobar solicitud de anulación',
    descripcion: /esta solicitud de anulación de depósito\?/,
    // TASK-77H: la aprobación de anulaciones está suspendida; estos textos ya no son alcanzables (ver prueba específica).
    consecuencia: /temporalmente suspendida/,
    exitoAprobada: /temporalmente suspendida/,
    exitoRechazada: /Solicitud #303 rechazada definitivamente; el depósito no se modifica\./,
    consecuenciaRechazo: /el depósito no se modifica/,
  },
] as const

afterEach(() => {
  vi.restoreAllMocks()
})

const montar = (sols: SolicitudCambio[], decision?: Partial<Record<'aprobar' | 'rechazar' | 'observar', SolicitudCambio>>) => {
  vi.spyOn(judicialService, 'listarSolicitudesPendientes').mockResolvedValue(pagina(sols))
  vi.spyOn(judicialService, 'getSolicitudCambio').mockImplementation(async (id) => {
    const sol = sols.find((s) => s.idSolicitudCambio === id)
    if (!sol) throw new Error('no encontrada')
    return sol
  })
  vi.spyOn(judicialService, 'getActuacionesSolicitud').mockResolvedValue([])
  vi.spyOn(judicialService, 'getAsociacion').mockRejectedValue(new Error('no usada'))
  const aprobar = vi.spyOn(judicialService, 'aprobarSolicitudCambio')
  const rechazar = vi.spyOn(judicialService, 'rechazarSolicitudCambio')
  const observar = vi.spyOn(judicialService, 'observarSolicitudCambio')
  if (decision?.aprobar) aprobar.mockResolvedValue(decision.aprobar)
  if (decision?.rechazar) rechazar.mockResolvedValue(decision.rechazar)
  if (decision?.observar) observar.mockResolvedValue(decision.observar)
  render(
    <SolicitudesValidacionPanel
      canValidate={true}
      canValidateRevocations={false}
      canConsultAsociaciones={false}
      canConsultDeposito={false}
      currentUserId={VALIDADOR}
    />
  )
  return { aprobar, rechazar, observar }
}

const abrirDetalle = async (id: number) => {
  await screen.findByText(`#${id}`)
  fireEvent.click(screen.getByRole('button', { name: new RegExp(`Revisar solicitud #${id}`, 'i') }))
  return screen.findByRole('heading', { name: new RegExp(`Detalle de Solicitud #${id}`, 'i') })
}

const dialogoDe = (titulo: RegExp) => {
  const encabezado = screen.getByRole('heading', { name: titulo })
  const dialogo = encabezado.closest('dialog') ?? encabezado.parentElement?.parentElement
  expect(dialogo).not.toBeNull()
  return dialogo as HTMLElement
}

/** Texto que nunca debe aparecer en un motivo: JSON, claves internas, UUID del proveído o hash. */
const expectSinDatosInternos = (nodo: HTMLElement) => {
  expect(nodo).not.toHaveTextContent(/[{}]|"accion"|proveidoArchivoUuid|proveidoHashSha256|idExpediente|idBeneficiario/)
  expect(nodo).not.toHaveTextContent(PROVEIDO_UUID)
  expect(nodo).not.toHaveTextContent(HASH)
}

// TASK-77H (P1-2): la aprobación de ANULACION_DEPOSITO está suspendida; su flujo de aprobación se prueba aparte.
const CASOS_APROBABLES = CASOS.filter((c) => c.tipo !== 'ANULACION_DEPOSITO')

describe('TASK-77H: la aprobación de una anulación está suspendida', () => {
  it('el botón está deshabilitado, se explica la suspensión y nunca se llama a la API de aprobación', async () => {
    const anulacion = CASOS.find((c) => c.tipo === 'ANULACION_DEPOSITO')!
    const { aprobar } = montar([anulacion.sol])
    await abrirDetalle(303)

    const boton = screen.getByRole('button', { name: /Aprobar solicitud #303/ })
    expect(boton).toBeDisabled()
    fireEvent.click(boton)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(aprobar).not.toHaveBeenCalled()
    expect(screen.getByTestId('aprobacion-suspendida')).toHaveTextContent(/temporalmente suspendida/)
    // No se presenta la solicitud como aprobada ni el depósito como anulado.
    expect(screen.queryByText(/Solicitud #303 aprobada/)).not.toBeInTheDocument()
    expect(screen.getByTestId('revision-solicitud')).not.toHaveTextContent('Anulado')
  })
})

describe.each(CASOS_APROBABLES)('TASK-102 H1/H2: aprobación de solicitud $tipo', (caso) => {
  it('botón, diálogo y mensaje de éxito de aprobación describen la operación real', async () => {
    const { aprobar } = montar([caso.sol], {
      aprobar: { ...caso.sol, estadoSolicitud: 'APROBADA', idUsuarioValida: VALIDADOR },
    })
    await abrirDetalle(caso.sol.idSolicitudCambio)

    const boton = screen.getByRole('button', { name: new RegExp(`Aprobar solicitud #${caso.sol.idSolicitudCambio}`) })
    expect(boton).toHaveTextContent(caso.boton)
    expect(boton).not.toHaveTextContent(/revoc/i)

    fireEvent.click(boton)
    const dialogo = dialogoDe(new RegExp(`Confirmar aprobación — Solicitud #${caso.sol.idSolicitudCambio}`))
    expect(dialogo).toHaveTextContent(caso.descripcion)
    expect(dialogo).toHaveTextContent(caso.consecuencia)
    expect(dialogo).not.toHaveTextContent(/revoc|asociación vinculada|REVOCADO/i)
    expect(dialogo).toHaveTextContent(caso.motivo)
    expectSinDatosInternos(dialogo)

    fireEvent.click(within(dialogo).getByRole('button', { name: /Confirmar aprobación/i }))

    expect(await screen.findByText(caso.exitoAprobada)).toBeInTheDocument()
    expect(aprobar).toHaveBeenCalledWith(caso.sol.idSolicitudCambio)
    expect(screen.queryByText(/la asociación quedó revocada|sin revocar la asociación/i)).not.toBeInTheDocument()
  })
})

describe.each(CASOS)('TASK-102 H1/H2: bandeja con solicitud $tipo', (caso) => {
  it('el rechazo describe el efecto real y no menciona la asociación', async () => {
    const { rechazar } = montar([caso.sol], {
      rechazar: { ...caso.sol, estadoSolicitud: 'RECHAZADA', idUsuarioValida: VALIDADOR },
    })
    await abrirDetalle(caso.sol.idSolicitudCambio)
    fireEvent.change(screen.getByLabelText(/Motivo de observación o rechazo/i), {
      target: { value: 'Sustento insuficiente' },
    })

    fireEvent.click(screen.getByRole('button', { name: new RegExp(`Rechazar solicitud #${caso.sol.idSolicitudCambio}`) }))
    const dialogo = dialogoDe(new RegExp(`Confirmar rechazo — Solicitud #${caso.sol.idSolicitudCambio}`))
    expect(dialogo).toHaveTextContent(caso.consecuenciaRechazo)
    expect(dialogo).not.toHaveTextContent(/revoc|asociación/i)
    fireEvent.click(within(dialogo).getByRole('button', { name: /Confirmar rechazo/i }))

    expect(await screen.findByText(caso.exitoRechazada)).toBeInTheDocument()
    expect(rechazar).toHaveBeenCalledWith(caso.sol.idSolicitudCambio, 'Sustento insuficiente')
  })

  it('la observación no menciona la asociación', async () => {
    montar([caso.sol], { observar: { ...caso.sol, estadoSolicitud: 'OBSERVADA' } })
    await abrirDetalle(caso.sol.idSolicitudCambio)
    fireEvent.change(screen.getByLabelText(/Motivo de observación o rechazo/i), {
      target: { value: 'Adjunte el proveído' },
    })

    fireEvent.click(screen.getByRole('button', { name: new RegExp(`Observar solicitud #${caso.sol.idSolicitudCambio}`) }))
    const dialogo = dialogoDe(new RegExp(`Confirmar observación — Solicitud #${caso.sol.idSolicitudCambio}`))
    expect(dialogo).not.toHaveTextContent(/revoc|asociación/i)
    fireEvent.click(within(dialogo).getByRole('button', { name: /Confirmar observación/i }))

    expect(await screen.findByText(new RegExp(`Solicitud #${caso.sol.idSolicitudCambio} observada`))).toBeInTheDocument()
    expect(screen.queryByText(/sin revocar la asociación/i)).not.toBeInTheDocument()
  })

  it('el motivo válido se muestra en la tabla y el detalle, sin JSON ni datos internos', async () => {
    montar([caso.sol])
    const fila = (await screen.findByText(`#${caso.sol.idSolicitudCambio}`)).closest('tr') as HTMLElement
    expect(fila).toHaveTextContent(caso.motivo)
    expectSinDatosInternos(fila)

    await abrirDetalle(caso.sol.idSolicitudCambio)
    const detalle = screen.getByText('Motivo propuesto').nextElementSibling as HTMLElement
    expect(detalle).toHaveTextContent(caso.motivo)
    expectSinDatosInternos(detalle)
    expect(document.body).not.toHaveTextContent(/"accion"|proveidoHashSha256|proveidoArchivoUuid/)
    expect(document.body).not.toHaveTextContent(HASH)
  })
})

describe('TASK-102 H1: la revocación conserva sus textos y efecto', () => {
  const revocacion = solicitud({
    idSolicitudCambio: 304,
    idRelacion: 5,
    tipoCambio: 'REVOCACION_ASOCIACION',
    datosPropuestos: PAYLOAD_REVOCACION,
  })

  it('aprobación: botón, diálogo y éxito originales', async () => {
    montar([revocacion], { aprobar: { ...revocacion, estadoSolicitud: 'APROBADA' } })
    await abrirDetalle(304)

    const boton = screen.getByRole('button', { name: /Aprobar solicitud #304/ })
    expect(boton).toHaveTextContent('Aprobar revocación')
    fireEvent.click(boton)
    const dialogo = dialogoDe(/Confirmar aprobación — Solicitud #304/)
    expect(dialogo).toHaveTextContent('esta revocación de asociación?')
    expect(dialogo).toHaveTextContent('la solicitud quedará aprobada y la asociación vinculada quedará revocada')
    expect(dialogo).not.toHaveTextContent(/APROBADA|REVOCADO/)
    expect(dialogo).toHaveTextContent('Mandato judicial N° 08')
    fireEvent.click(within(dialogo).getByRole('button', { name: /Confirmar aprobación/i }))

    expect(await screen.findByText(/Solicitud #304 aprobada; la asociación quedó revocada\./)).toBeInTheDocument()
  })

  it('rechazo: conserva «sin revocar la asociación»', async () => {
    montar([revocacion], { rechazar: { ...revocacion, estadoSolicitud: 'RECHAZADA' } })
    await abrirDetalle(304)
    fireEvent.change(screen.getByLabelText(/Motivo de observación o rechazo/i), { target: { value: 'No procede' } })
    fireEvent.click(screen.getByRole('button', { name: /Rechazar solicitud #304/ }))
    const dialogo = dialogoDe(/Confirmar rechazo — Solicitud #304/)
    expect(dialogo).toHaveTextContent('esta solicitud de revocación?')
    fireEvent.click(within(dialogo).getByRole('button', { name: /Confirmar rechazo/i }))

    expect(await screen.findByText(/Solicitud #304 rechazada definitivamente sin revocar la asociación\./)).toBeInTheDocument()
  })
})

describe('TASK-102: datos incompletos o desconocidos', () => {
  it('un alta sin motivo muestra «Sin motivo especificado» y nunca el JSON', async () => {
    const sinMotivo = JSON.stringify({ ...JSON.parse(PAYLOAD_ALTA), motivoDeposito: undefined })
    const sol = solicitud({ idSolicitudCambio: 305, datosPropuestos: sinMotivo })
    montar([sol])

    const fila = (await screen.findByText('#305')).closest('tr') as HTMLElement
    expect(fila).toHaveTextContent(SIN_MOTIVO_ESPECIFICADO)
    expectSinDatosInternos(fila)
    await abrirDetalle(305)
    expect(screen.getByText('Motivo propuesto').nextElementSibling).toHaveTextContent(SIN_MOTIVO_ESPECIFICADO)
    // Nunca el JSON ni identificadores técnicos. TASK-77G: el número de depósito propuesto SÍ debe mostrarse,
    // porque el validador necesita conocer el depósito que se registrará al aprobar.
    expect(document.body).not.toHaveTextContent(/"accion"|proveidoArchivoUuid|proveidoHashSha256|[{}]/)
    expect(document.body).not.toHaveTextContent(PROVEIDO_UUID)
    expect(document.body).not.toHaveTextContent(HASH)
    expect(screen.getByTestId('revision-solicitud')).toHaveTextContent('DEP-2026-0101')
  })

  it.each([
    ['texto plano', 'Motivo en texto plano heredado'],
    ['JSON inválido', '{"motivo": "sin cerrar"'],
    ['JSON con otra clave', '{"accion":"MODIFICACION_DEPOSITO","motivo":"clave incorrecta para el tipo"}'],
    ['motivo con UUID', JSON.stringify({ motivoCambio: PROVEIDO_UUID })],
    ['motivo con hash', JSON.stringify({ motivoCambio: HASH })],
    ['motivo con JSON anidado', JSON.stringify({ motivoCambio: '{"interno":true}' })],
    ['motivo vacío', JSON.stringify({ motivoCambio: '   ' })],
    ['datos nulos', null],
  ])('modificación con %s muestra el texto neutral', async (_caso, datos) => {
    const sol = solicitud({
      idSolicitudCambio: 306,
      idDeposito: 101,
      tipoCambio: 'MODIFICACION_DEPOSITO',
      datosPropuestos: datos,
    })
    montar([sol])

    const fila = (await screen.findByText('#306')).closest('tr') as HTMLElement
    expect(fila).toHaveTextContent(SIN_MOTIVO_ESPECIFICADO)
    expectSinDatosInternos(fila)
    if (datos) expect(fila).not.toHaveTextContent(datos)
  })

  it('un tipo desconocido usa textos neutrales sin efectos inventados', async () => {
    const sol = solicitud({
      idSolicitudCambio: 307,
      tipoCambio: 'CAMBIO_FUTURO' as SolicitudCambio['tipoCambio'],
      datosPropuestos: JSON.stringify({ motivo: 'Motivo genérico' }),
    })
    montar([sol], { aprobar: { ...sol, estadoSolicitud: 'APROBADA' } })
    await abrirDetalle(307)

    const boton = screen.getByRole('button', { name: /Aprobar solicitud #307/ })
    expect(boton).toHaveTextContent(/^Aprobar solicitud$/)
    fireEvent.click(boton)
    const dialogo = dialogoDe(/Confirmar aprobación — Solicitud #307/)
    expect(dialogo).toHaveTextContent('La solicitud quedará aprobada y registrada en la auditoría.')
    expect(dialogo).not.toHaveTextContent(/revoc|asociación vinculada|depósito/i)
    expect(dialogo).toHaveTextContent('Motivo genérico')
    fireEvent.click(within(dialogo).getByRole('button', { name: /Confirmar aprobación/i }))

    await waitFor(() => expect(screen.getByText(/Solicitud #307 aprobada\./)).toBeInTheDocument())
  })
})

describe('TASK-102 H2: extractSolicitudMotivo', () => {
  it.each([
    ['REVOCACION_ASOCIACION', PAYLOAD_REVOCACION, 'Mandato judicial N° 08'],
    ['ANULACION_DEPOSITO', PAYLOAD_ANULACION, 'Duplicidad de registro'],
    ['MODIFICACION_DEPOSITO', PAYLOAD_MODIFICACION, 'Corrección del juzgado asignado'],
    ['ALTA_DEPOSITO', PAYLOAD_ALTA, 'Consignación alimentaria'],
  ])('%s: extrae el motivo explícito', (tipo, datos, esperado) => {
    expect(extractSolicitudMotivo(datos, tipo)).toBe(esperado)
  })

  it('conserva el comportamiento sin tipo para payloads con `motivo`', () => {
    expect(extractSolicitudMotivo(PAYLOAD_REVOCACION)).toBe('Mandato judicial N° 08')
    expect(extractSolicitudMotivo('{"motivo":"  Con espacios  "}')).toBe('Con espacios')
  })

  it.each([
    ['texto plano', 'Texto plano directo', undefined],
    ['JSON sin motivo', PAYLOAD_ALTA, undefined],
    ['alta sin motivoDeposito', JSON.stringify({ accion: 'ALTA_DEPOSITO', proveidoHashSha256: HASH }), 'ALTA_DEPOSITO'],
    ['modificación con clave `motivo`', '{"motivo":"x"}', 'MODIFICACION_DEPOSITO'],
    ['arreglo', '[{"motivo":"x"}]', undefined],
    ['JSON inválido', '{"motivo":', undefined],
    ['motivo no textual', '{"motivo":123}', undefined],
    ['motivo UUID', JSON.stringify({ motivo: PROVEIDO_UUID }), 'REVOCACION_ASOCIACION'],
    ['motivo hash', JSON.stringify({ motivo: HASH.toUpperCase() }), 'ANULACION_DEPOSITO'],
    ['motivo JSON', JSON.stringify({ motivo: '[1,2]' }), undefined],
    ['vacío', '', undefined],
    ['nulo', null, undefined],
  ])('%s: devuelve vacío y nunca el contenido completo', (_caso, datos, tipo) => {
    const resultado = extractSolicitudMotivo(datos, tipo)
    expect(resultado).toBe('')
  })

  it('no altera datosPropuestos', () => {
    const original = PAYLOAD_ALTA
    extractSolicitudMotivo(original, 'ALTA_DEPOSITO')
    expect(original).toBe(PAYLOAD_ALTA)
    expect(JSON.parse(original).proveidoHashSha256).toBe(HASH)
  })
})
