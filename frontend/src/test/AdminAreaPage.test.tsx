import { describe, it, expect, vi, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react'
import { AdminAreaPage } from '../pages/AdminAreaPage'
import { reportsService } from '../services/reports.service'
import { ApiError } from '../types/api.types'
import type { AnomalyMetricsResponse, EventStatusResponse } from '../types/reports.types'
import { MENSAJE_SESION_NO_VALIDADA } from '../utils/etiquetasUI'

/**
 * TASK-104 (H5): mensajes institucionales en el área de administración, sin nombres de servicios,
 * funciones SQL, roles, códigos HTTP ni mensajes crudos del backend.
 */

/** Detalles técnicos que nunca deben verse en la página. */
const PATRON_TECNICO =
  /reports-service|reports\.fn_consultar_estado_evento|fn_consultar|HTTP|Forbidden|Unauthorized|ADMINISTRADOR|ROLE_|Exception|SECRETO-BACKEND|Failed to fetch|NullPointer/

/** ApiError con el formato de api.client.ts y texto técnico en message, title y detail. */
const errorTecnico = (status: number) =>
  new ApiError(
    status,
    `HTTP ${status} Forbidden — reports-service reports.fn_consultar_estado_evento ROLE_ADMINISTRADOR SECRETO-BACKEND`,
    {
      status,
      title: 'Forbidden',
      detail: 'EventoNoEncontradoException en reports-service (reports.fn_consultar_estado_evento) SECRETO-BACKEND',
    }
  )

const METRICAS: AnomalyMetricsResponse = {
  totalAnomalias: 7,
  anomaliasAbiertas: 2,
  anomaliasEnAnalisis: 1,
  anomaliasResueltas: 3,
  anomaliasDescartadas: 1,
  anomaliasCriticas: 1,
  anomaliasAltas: 2,
  anomaliasMedias: 3,
  anomaliasBajas: 1,
}

const EVENT_ID = 'a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11'

const EVENTO: EventStatusResponse = {
  eventId: EVENT_ID,
  estadoInbox: 'PROCESADO',
  // TASK-105: valor real del contrato (JudicialEventEnvelope exige «expediente»).
  aggregateType: 'expediente',
  aggregateId: '42',
  aggregateVersion: 3,
  primerIntento: '2026-11-25T10:30:00Z',
  ultimoIntento: '2026-11-25T10:31:00Z',
  totalIntentos: 2,
  poseeAnomalia: false,
}

const alertaMetricas = async () => {
  const titulo = await screen.findByText('Error al Consultar Métricas')
  const alerta = titulo.closest('[role="alert"]')
  expect(alerta).not.toBeNull()
  return alerta as HTMLElement
}

const expectSinDetallesTecnicos = () => {
  expect(document.body).not.toHaveTextContent(PATRON_TECNICO)
  expect(document.body).not.toHaveTextContent(/expir/i)
}

const buscarEvento = (id = EVENT_ID) => {
  fireEvent.change(screen.getByLabelText(/Identificador del evento/i), { target: { value: id } })
  fireEvent.click(screen.getByRole('button', { name: /Inspeccionar Evento/i }))
}

/** Alerta del buscador de eventos: la que no corresponde a las métricas. */
const alertaEvento = async (mensaje: string | RegExp) => {
  const nodo = await screen.findByText(mensaje)
  const alerta = nodo.closest('[role="alert"]')
  expect(alerta).not.toBeNull()
  expect(alerta).not.toHaveTextContent('Error al Consultar Métricas')
  return alerta as HTMLElement
}

const ESTADOS_COMUNES = [
  [401, MENSAJE_SESION_NO_VALIDADA],
  [409, /No se pudo completar la operación porque entra en conflicto con información ya registrada\./],
  [422, /La operación no cumple las reglas establecidas\./],
  [500, /Se produjo un error en el sistema\. Inténtelo nuevamente más tarde\./],
  [503, /El sistema no está disponible en este momento/],
] as const

afterEach(() => {
  vi.restoreAllMocks()
})

describe('TASK-104: AdminAreaPage — textos fijos sin detalles internos', () => {
  it('no menciona el microservicio ni la función SQL y conserva el contenido funcional', async () => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockResolvedValue(METRICAS)
    render(<AdminAreaPage />)

    expect(await screen.findByText('7')).toBeInTheDocument()
    expect(screen.getByText(/integridad causal del módulo de reportes/)).toBeInTheDocument()
    expect(screen.getByText(/Inspeccione la trazabilidad de recepción, reintentos y anomalías de un evento\./)).toBeInTheDocument()
    expectSinDetallesTecnicos()
  })
})

describe('TASK-104: AdminAreaPage — errores al consultar métricas', () => {
  it.each(ESTADOS_COMUNES)('estado %i muestra un mensaje institucional', async (status, mensaje) => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockRejectedValue(errorTecnico(status))
    render(<AdminAreaPage />)

    const alerta = await alertaMetricas()
    expect(alerta).toHaveTextContent(mensaje)
    expectSinDetallesTecnicos()
  })

  it('403 indica falta de acceso sin revelar el rol requerido', async () => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockRejectedValue(errorTecnico(403))
    render(<AdminAreaPage />)

    const alerta = await alertaMetricas()
    expect(alerta).toHaveTextContent('Su cuenta no tiene acceso a las métricas de diagnóstico operacional.')
    expectSinDetallesTecnicos()
  })

  it('404 informa que la información no está disponible', async () => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockRejectedValue(errorTecnico(404))
    render(<AdminAreaPage />)

    expect(await alertaMetricas()).toHaveTextContent('No se encontró la información solicitada.')
    expectSinDetallesTecnicos()
  })

  it.each([
    ['ApiError sin respuesta', new ApiError(0, 'Failed to fetch reports-service')],
    ['TypeError de red', new TypeError('Failed to fetch')],
  ])('un fallo de conexión (%s) invita a reintentar', async (_caso, error) => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockRejectedValue(error)
    render(<AdminAreaPage />)

    const alerta = await alertaMetricas()
    expect(alerta).toHaveTextContent('No fue posible consultar las métricas porque no se pudo conectar con el sistema')
    expect(alerta).toHaveTextContent('Use «Actualizar Métricas» para intentarlo nuevamente.')
    expectSinDetallesTecnicos()
  })

  it('un error inesperado con detalles internos en message no los muestra', async () => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockRejectedValue(
      new Error('NullPointerException en reports.fn_consultar_estado_evento (reports-service) SECRETO-BACKEND')
    )
    render(<AdminAreaPage />)

    expect(await alertaMetricas()).toHaveTextContent('No fue posible consultar las métricas.')
    expectSinDetallesTecnicos()
  })

  it('tras un error, «Actualizar Métricas» reintenta y muestra los datos', async () => {
    const spy = vi
      .spyOn(reportsService, 'getAnomalyMetrics')
      .mockRejectedValueOnce(errorTecnico(503))
      .mockResolvedValueOnce(METRICAS)
    render(<AdminAreaPage />)

    await alertaMetricas()
    fireEvent.click(screen.getByRole('button', { name: /Actualizar Métricas/i }))

    expect(await screen.findByText('7')).toBeInTheDocument()
    await waitFor(() => expect(screen.queryByText('Error al Consultar Métricas')).not.toBeInTheDocument())
    expect(spy).toHaveBeenCalledTimes(2)
  })
})

describe('TASK-104: AdminAreaPage — errores al consultar un evento', () => {
  const montar = (error: unknown) => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockResolvedValue(METRICAS)
    const spy = vi.spyOn(reportsService, 'getEventStatus').mockRejectedValue(error)
    render(<AdminAreaPage />)
    return spy
  }

  it.each(ESTADOS_COMUNES)('estado %i muestra un mensaje institucional', async (status, mensaje) => {
    montar(errorTecnico(status))
    buscarEvento()

    await alertaEvento(mensaje)
    expectSinDetallesTecnicos()
  })

  it('403 indica falta de acceso sin revelar el rol requerido', async () => {
    montar(errorTecnico(403))
    buscarEvento()

    await alertaEvento('Su cuenta no tiene acceso a la consulta de eventos de diagnóstico.')
    expectSinDetallesTecnicos()
  })

  it('404 informa que no hay información de seguimiento, sin repetir el identificador ni el servicio', async () => {
    const spy = montar(errorTecnico(404))
    buscarEvento()

    const alerta = await alertaEvento(/No se encontró información de seguimiento para el evento indicado\./)
    expect(alerta).not.toHaveTextContent(EVENT_ID)
    expect(alerta).not.toHaveTextContent(/inbox/i)
    expect(spy).toHaveBeenCalledWith(EVENT_ID)
    expectSinDetallesTecnicos()
  })

  it('400 indica que el identificador no es válido', async () => {
    montar(errorTecnico(400))
    buscarEvento()

    await alertaEvento('El identificador del evento no es válido. Revíselo e inténtelo nuevamente.')
    expectSinDetallesTecnicos()
  })

  it.each([
    ['ApiError sin respuesta', new ApiError(0, 'Failed to fetch reports-service')],
    ['TypeError de red', new TypeError('Failed to fetch')],
  ])('un fallo de conexión (%s) invita a reintentar', async (_caso, error) => {
    montar(error)
    buscarEvento()

    await alertaEvento(
      'No fue posible consultar el evento porque no se pudo conectar con el sistema. Inténtelo nuevamente.'
    )
    expectSinDetallesTecnicos()
  })

  it('un error inesperado con detalles internos en message no los muestra', async () => {
    montar(new Error('reports.fn_consultar_estado_evento lanzó SQLException en reports-service SECRETO-BACKEND'))
    buscarEvento()

    await alertaEvento('No fue posible consultar el evento. Inténtelo nuevamente.')
    expectSinDetallesTecnicos()
    expect(document.body).not.toHaveTextContent(/SQLException/)
  })

  it('tras un error, un nuevo intento muestra el estado del evento y retira el mensaje', async () => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockResolvedValue(METRICAS)
    const spy = vi
      .spyOn(reportsService, 'getEventStatus')
      .mockRejectedValueOnce(new TypeError('Failed to fetch'))
      .mockResolvedValueOnce(EVENTO)
    render(<AdminAreaPage />)

    buscarEvento()
    await alertaEvento(/no se pudo conectar con el sistema/)
    fireEvent.click(screen.getByRole('button', { name: /Inspeccionar Evento/i }))

    expect(await screen.findByRole('heading', { name: 'Evento a0eebc99…' })).toBeInTheDocument()
    expect(screen.getByText(/Expediente #42/)).toBeInTheDocument()
    expect(screen.queryByText(/no se pudo conectar con el sistema/)).not.toBeInTheDocument()
    expect(spy).toHaveBeenCalledTimes(2)
    expect(spy).toHaveBeenNthCalledWith(2, EVENT_ID)
  })

  it('las validaciones locales del identificador se conservan y no llaman al servicio', async () => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockResolvedValue(METRICAS)
    const spy = vi.spyOn(reportsService, 'getEventStatus')
    render(<AdminAreaPage />)

    buscarEvento('no-es-un-uuid')
    expect(
      await screen.findByText(
        'El identificador ingresado no tiene un formato válido. Debe tener 36 caracteres, como en el ejemplo.'
      )
    ).toBeInTheDocument()
    expect(spy).not.toHaveBeenCalled()
  })
})

// ─────────────────────────── TASK-105 (H7) ───────────────────────────

describe('TASK-105: AdminAreaPage — etiquetas institucionales del diagnóstico de eventos', () => {
  const mostrarEvento = async (evento: Partial<EventStatusResponse>) => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockResolvedValue(METRICAS)
    vi.spyOn(reportsService, 'getEventStatus').mockResolvedValue({ ...EVENTO, ...evento })
    render(<AdminAreaPage />)
    buscarEvento()
    await screen.findByRole('heading', { name: 'Evento a0eebc99…' })
  }

  /** Códigos técnicos que no deben verse en el resultado. */
  const CODIGOS =
    /\b(RESERVADO|VALIDADO|EN_PROCESO|PROCESADO|ANOMALO|DESCARTADO|MALFORMED_PAYLOAD|DESBORDAMIENTO_IEEE754|VIOLACION_SCHEMA_ECST|COLISION_IDENTIDAD|REINTENTOS_AGOTADOS|CONFLICTO_CAUSAL_VERSION|CRITICA|deposito_judicial|solicitud_cambio)\b|N\/D|Agregado/

  it.each([
    ['RESERVADO', 'Recibido'],
    ['VALIDADO', 'Validado'],
    ['EN_PROCESO', 'En procesamiento'],
    ['PROCESADO', 'Procesado'],
    ['ANOMALO', 'Con anomalía'],
    ['DESCARTADO', 'Descartado'],
    ['FUTURO_ESTADO', 'Estado no reconocido'],
  ])('estado de recepción %s se muestra como «%s»', async (codigo, etiqueta) => {
    await mostrarEvento({ estadoInbox: codigo })

    expect(screen.getByText(`Estado de recepción: ${etiqueta}`)).toBeInTheDocument()
    expect(document.body).not.toHaveTextContent(CODIGOS)
    expect(document.body).not.toHaveTextContent(codigo)
  })

  it.each([
    ['MALFORMED_PAYLOAD', 'ALTA', 'Mensaje con formato no válido (Severidad: Alta)'],
    ['DESBORDAMIENTO_IEEE754', 'CRITICA', 'Valor numérico fuera de rango (Severidad: Crítica)'],
    ['VIOLACION_SCHEMA_ECST', 'ALTA', 'Estructura del evento no válida (Severidad: Alta)'],
    ['COLISION_IDENTIDAD', 'CRITICA', 'Identificador repetido con contenido distinto (Severidad: Crítica)'],
    ['REINTENTOS_AGOTADOS', 'ALTA', 'Reintentos de procesamiento agotados (Severidad: Alta)'],
    ['CONFLICTO_CAUSAL_VERSION', 'CRITICA', 'Conflicto de versión del registro (Severidad: Crítica)'],
    ['TIPO_NUEVO', 'EXTREMA', 'Tipo de anomalía no reconocido (Severidad: Severidad no reconocida)'],
    [null, null, 'No especificada (Severidad: No disponible)'],
  ])('anomalía %s con severidad %s se muestra como «%s»', async (tipo, severidad, texto) => {
    await mostrarEvento({ estadoInbox: 'ANOMALO', poseeAnomalia: true, tipoAnomalia: tipo, severidadAnomalia: severidad })

    expect(screen.getByText(/Anomalía detectada:/).closest('div')).toHaveTextContent(`Anomalía detectada: ${texto}`)
    expect(document.body).not.toHaveTextContent(CODIGOS)
    expect(document.body).not.toHaveTextContent(/TIPO_NUEVO|EXTREMA/)
  })

  it.each([
    ['expediente', '42', 'Expediente #42'],
    ['EXPEDIENTE', '42', 'Expediente #42'],
    ['deposito_judicial', '7', 'Depósito judicial #7'],
    ['solicitud_cambio', '9', 'Solicitud de cambio #9'],
    ['otro_agregado', '3', 'Tipo de registro no reconocido #3'],
    ['expediente', null, 'Expediente (número no disponible)'],
    // TASK-105-FIX (H7-R2): sin tipo y con número.
    [null, '42', 'Registro #42'],
    [null, null, 'No disponible'],
  ])('registro relacionado %s / %s se muestra como «%s»', async (tipo, id, texto) => {
    await mostrarEvento({
      aggregateType: tipo as string,
      aggregateId: id as string,
      aggregateVersion: null,
    })

    expect(screen.getByText(/Registro relacionado:/).closest('div')).toHaveTextContent(`Registro relacionado: ${texto}`)
    expect(screen.getByText(/Versión del registro:/).closest('div')).toHaveTextContent('Versión del registro: No disponible')
    expect(document.body).not.toHaveTextContent(CODIGOS)
    expect(document.body).not.toHaveTextContent(/otro_agregado|#null|#undefined/)
  })

  it('los textos del buscador no usan AMQP ni UUID y conservan la validación', async () => {
    vi.spyOn(reportsService, 'getAnomalyMetrics').mockResolvedValue(METRICAS)
    const spy = vi.spyOn(reportsService, 'getEventStatus')
    render(<AdminAreaPage />)

    expect(screen.getByRole('heading', { name: 'Diagnóstico de un evento por su identificador' })).toBeInTheDocument()
    expect(document.body).not.toHaveTextContent(/AMQP|UUID/)

    // Solo espacios: supera el atributo `required` y llega a la validación de la página.
    buscarEvento('   ')
    expect(await screen.findByText('Ingrese el identificador del evento.')).toBeInTheDocument()
    expect(document.body).not.toHaveTextContent(/AMQP|UUID/)
    expect(spy).not.toHaveBeenCalled()
  })

  describe('identificador completo para soporte', () => {
    const original = Object.getOwnPropertyDescriptor(navigator, 'clipboard')

    const definirPortapapeles = (valor: unknown) => {
      Object.defineProperty(navigator, 'clipboard', { value: valor, configurable: true })
    }

    afterEach(() => {
      if (original) Object.defineProperty(navigator, 'clipboard', original)
      else delete (navigator as { clipboard?: unknown }).clipboard
    })

    it('el título muestra el identificador abreviado y el completo queda en el bloque de soporte', async () => {
      definirPortapapeles(undefined)
      await mostrarEvento({})

      const titulo = screen.getByRole('heading', { name: 'Evento a0eebc99…' })
      expect(titulo).not.toHaveTextContent(EVENT_ID)
      const completo = screen.getByTestId('evento-identificador-completo')
      expect(completo).toHaveTextContent(EVENT_ID)
      expect(completo.closest('details')).not.toBeNull()
      expect(completo.closest('details')).not.toHaveAttribute('open')
      expect(screen.getByText('Identificador completo (para soporte)').tagName).toBe('SUMMARY')
      // Sin portapapeles disponible no se ofrece el botón; el texto sigue siendo seleccionable.
      expect(screen.queryByRole('button', { name: 'Copiar identificador' })).not.toBeInTheDocument()
    })

    it('«Copiar identificador» copia el valor completo y lo confirma', async () => {
      const writeText = vi.fn().mockResolvedValue(undefined)
      definirPortapapeles({ writeText })
      await mostrarEvento({})

      fireEvent.click(screen.getByRole('button', { name: 'Copiar identificador' }))

      const estado = screen.getByRole('status')
      await waitFor(() => expect(estado).toHaveTextContent('Identificador copiado.'))
      expect(writeText).toHaveBeenCalledTimes(1)
      expect(writeText).toHaveBeenCalledWith(EVENT_ID)
    })

    it('si la copia falla, indica cómo copiarlo manualmente', async () => {
      const writeText = vi.fn().mockRejectedValue(new Error('NotAllowedError'))
      definirPortapapeles({ writeText })
      await mostrarEvento({})

      fireEvent.click(screen.getByRole('button', { name: 'Copiar identificador' }))

      const estado = screen.getByRole('status')
      await waitFor(() =>
        expect(estado).toHaveTextContent('No se pudo copiar el identificador. Selecciónelo y cópielo manualmente.')
      )
      expect(estado).not.toHaveTextContent('Identificador copiado.')
      expect(document.body).not.toHaveTextContent('NotAllowedError')
      expect(writeText).toHaveBeenCalledWith(EVENT_ID)
    })

    it('una nueva búsqueda retira la confirmación de copia anterior', async () => {
      const writeText = vi.fn().mockResolvedValue(undefined)
      definirPortapapeles({ writeText })
      await mostrarEvento({})
      fireEvent.click(screen.getByRole('button', { name: 'Copiar identificador' }))
      await screen.findByText('Identificador copiado.')

      fireEvent.click(screen.getByRole('button', { name: /Inspeccionar Evento/i }))

      await screen.findByRole('heading', { name: 'Evento a0eebc99…' })
      expect(screen.queryByText('Identificador copiado.')).not.toBeInTheDocument()
    })

    /** Promesa controlable para mantener pendiente una copia. */
    const diferida = () => {
      let resolve!: () => void
      let reject!: (e: unknown) => void
      const promise = new Promise<void>((res, rej) => {
        resolve = res
        reject = rej
      })
      return { promise, resolve, reject }
    }

    it.each([
      ['termina bien', (d: ReturnType<typeof diferida>) => d.resolve()],
      ['falla', (d: ReturnType<typeof diferida>) => d.reject(new Error('NotAllowedError'))],
    ])(
      'TASK-105-FIX (H7-R3): una copia anterior que %s después de una nueva búsqueda no muestra ningún mensaje',
      async (_caso, terminar) => {
        const anterior = diferida()
        const writeText = vi.fn().mockReturnValueOnce(anterior.promise).mockResolvedValueOnce(undefined)
        definirPortapapeles({ writeText })
        await mostrarEvento({})
        const estado = screen.getByRole('status')

        // 1. Copia pendiente sobre el primer resultado.
        fireEvent.click(screen.getByRole('button', { name: 'Copiar identificador' }))
        expect(writeText).toHaveBeenNthCalledWith(1, EVENT_ID)

        // 2. Nueva búsqueda y nuevo resultado mientras la copia sigue pendiente.
        fireEvent.click(screen.getByRole('button', { name: /Inspeccionar Evento/i }))
        await screen.findByRole('heading', { name: 'Evento a0eebc99…' })
        expect(reportsService.getEventStatus).toHaveBeenCalledTimes(2)

        // 3. La copia anterior termina: no debe mostrarse confirmación ni error junto al resultado nuevo.
        await act(async () => {
          terminar(anterior)
          await anterior.promise.catch(() => undefined)
        })
        expect(estado).toBeEmptyDOMElement()
        expect(document.body).not.toHaveTextContent(/Identificador copiado|No se pudo copiar|NotAllowedError/)

        // 4. Una copia sobre el resultado vigente sí muestra su confirmación.
        fireEvent.click(screen.getByRole('button', { name: 'Copiar identificador' }))
        await waitFor(() => expect(estado).toHaveTextContent('Identificador copiado.'))
        expect(writeText).toHaveBeenCalledTimes(2)
        expect(writeText).toHaveBeenNthCalledWith(2, EVENT_ID)
      }
    )

    it.each([
      ['vacía', '   ', 'Ingrese el identificador del evento.'],
      [
        'con formato inválido',
        'no-es-un-identificador',
        'El identificador ingresado no tiene un formato válido. Debe tener 36 caracteres, como en el ejemplo.',
      ],
    ])(
      'TASK-105-FIX2 (F1): una búsqueda %s rechazada por validación invalida la copia pendiente',
      async (_caso, entrada, mensajeValidacion) => {
        const anterior = diferida()
        const writeText = vi.fn().mockReturnValueOnce(anterior.promise)
        definirPortapapeles({ writeText })
        await mostrarEvento({})
        const estado = screen.getByRole('status')

        // 1. Copia pendiente sobre el resultado mostrado.
        fireEvent.click(screen.getByRole('button', { name: 'Copiar identificador' }))
        expect(writeText).toHaveBeenNthCalledWith(1, EVENT_ID)

        // 2. Nueva búsqueda rechazada por validación: no llega al servicio.
        buscarEvento(entrada)
        const alerta = await alertaEvento(mensajeValidacion)
        expect(reportsService.getEventStatus).toHaveBeenCalledTimes(1)
        expect(screen.queryByRole('heading', { name: 'Evento a0eebc99…' })).not.toBeInTheDocument()

        // 3. La copia anterior termina después: no debe aparecer una confirmación obsoleta.
        await act(async () => {
          anterior.resolve()
          await anterior.promise
        })
        expect(estado).toBeEmptyDOMElement()
        expect(document.body).not.toHaveTextContent('Identificador copiado.')
        expect(alerta).toBeInTheDocument()
        expect(alerta).toHaveTextContent(mensajeValidacion)
        expect(writeText).toHaveBeenCalledTimes(1)
      }
    )

    it('TASK-105-FIX (H7-R4): la región de estado está siempre montada y solo cambia su contenido', async () => {
      const writeText = vi.fn().mockRejectedValueOnce(new Error('NotAllowedError')).mockResolvedValueOnce(undefined)
      definirPortapapeles({ writeText })
      vi.spyOn(reportsService, 'getAnomalyMetrics').mockResolvedValue(METRICAS)
      vi.spyOn(reportsService, 'getEventStatus').mockResolvedValue(EVENTO)
      render(<AdminAreaPage />)

      // Antes de cualquier búsqueda o copia.
      const estado = screen.getByTestId('copia-identificador-estado')
      expect(estado).toHaveAttribute('role', 'status')
      expect(estado).toHaveAttribute('aria-live', 'polite')
      expect(estado).toHaveAttribute('aria-atomic', 'true')
      expect(estado).toBeEmptyDOMElement()
      expect(screen.getAllByRole('status')).toHaveLength(1)

      buscarEvento()
      await screen.findByRole('heading', { name: 'Evento a0eebc99…' })
      expect(screen.getByTestId('copia-identificador-estado')).toBe(estado)
      expect(estado).toBeEmptyDOMElement()

      // Copia fallida: mismo nodo, mensaje institucional.
      fireEvent.click(screen.getByRole('button', { name: 'Copiar identificador' }))
      await waitFor(() =>
        expect(estado).toHaveTextContent('No se pudo copiar el identificador. Selecciónelo y cópielo manualmente.')
      )
      expect(screen.getByTestId('copia-identificador-estado')).toBe(estado)
      expect(estado).not.toHaveTextContent('NotAllowedError')

      // Copia correcta: mismo nodo, el contenido se reemplaza.
      fireEvent.click(screen.getByRole('button', { name: 'Copiar identificador' }))
      await waitFor(() => expect(estado).toHaveTextContent('Identificador copiado.'))
      expect(estado).not.toHaveTextContent('No se pudo copiar')
      expect(screen.getByTestId('copia-identificador-estado')).toBe(estado)

      // Nueva búsqueda: el contenedor sigue montado y se vacía.
      fireEvent.click(screen.getByRole('button', { name: /Inspeccionar Evento/i }))
      await screen.findByRole('heading', { name: 'Evento a0eebc99…' })
      expect(screen.getByTestId('copia-identificador-estado')).toBe(estado)
      expect(estado).toBeEmptyDOMElement()
    })
  })

  // TASK-105-FIX (H7-R1): el color se decide con el valor original del backend, no con la etiqueta.
  it.each([
    ['PROCESADO', false, 'success'],
    ['PROCESADO', true, 'warning'],
    ['ANOMALO', true, 'warning'],
    ['RESERVADO', false, 'warning'],
    ['VALIDADO', false, 'warning'],
    ['EN_PROCESO', false, 'warning'],
    ['DESCARTADO', false, 'warning'],
    ['FUTURO_ESTADO', false, 'warning'],
    // Misma etiqueta («Procesado») pero distinto valor original: la regla actual compara el valor exacto.
    ['procesado', false, 'warning'],
  ])('insignia de %s con anomalía=%s usa la variante %s', async (estadoInbox, poseeAnomalia, variante) => {
    await mostrarEvento({ estadoInbox, poseeAnomalia })

    const insignia = screen.getByText(/^Estado de recepción:/).closest('.pj-badge')
    expect(insignia).not.toBeNull()
    expect(insignia).toHaveClass(`pj-badge-${variante}`)
    expect(insignia).not.toHaveClass(`pj-badge-${variante === 'success' ? 'warning' : 'success'}`)
  })
})
