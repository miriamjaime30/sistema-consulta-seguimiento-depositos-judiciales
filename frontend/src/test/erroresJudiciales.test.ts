import { describe, it, expect } from 'vitest'
import { ApiError, type ProblemDetails } from '../types/api.types'
import {
  clasificarErrorJudicial,
  esCancelacion,
  mensajeErrorJudicial,
  MENSAJE_ERROR_NO_DETERMINADO,
  type OverridesErrorJudicial,
} from '../utils/erroresJudiciales'
import {
  mensajeErrorEstandar,
  MENSAJE_SESION_NO_VALIDADA,
  MENSAJE_SIN_CONEXION,
} from '../utils/etiquetasUI'

/** Términos técnicos que nunca deben llegar al usuario. */
const PATRON_TECNICO =
  /HTTP|\b\d{3}\b|Forbidden|Unauthorized|Bad Request|Conflict|Internal Server Error|Failed to fetch|NetworkError|-service|Gateway|JWT|token|endpoint|stack|Exception|[A-Z]{3,}_[A-Z_]{2,}/

/** Nombres técnicos de campos usados en los `invalidParams` de las pruebas. */
const CAMPOS_TECNICOS = /numeroDeposito|idExpediente|idBeneficiario|monto|must|debe ser positivo|null/

const problema = (status: number, extra: Partial<ProblemDetails> = {}): ProblemDetails => ({
  status,
  type: 'https://pj.ayacucho.gob.pe/errors/x',
  title: status === 403 ? 'Forbidden' : 'Internal Server Error',
  detail: 'Fallo en judicial-service: DEPOSITO_REGISTRAR requerido en /api/v1/depositos',
  ...extra,
})

/** Simula exactamente lo que construye api.client.ts: message ya contaminado con texto del backend. */
const apiError = (status: number, extra: Partial<ProblemDetails> = {}) =>
  new ApiError(
    status,
    `HTTP error ${status} Forbidden — judicial-service EXPEDIENTE_CONSULTAR reports-service`,
    problema(status, extra)
  )

const abortError = () => {
  const err = new Error('The operation was aborted.')
  err.name = 'AbortError'
  return err
}

const expectSeguro = (mensaje: string | null) => {
  expect(mensaje).toBeTypeOf('string')
  expect(mensaje).not.toMatch(PATRON_TECNICO)
  expect(mensaje).not.toMatch(CAMPOS_TECNICOS)
  expect(mensaje).not.toMatch(/judicial-service|reports-service|DEPOSITO_REGISTRAR|EXPEDIENTE_CONSULTAR/)
}

describe('TASK-100A: mensajeErrorJudicial', () => {
  describe('estados HTTP: reutiliza mensajeErrorEstandar sin filtrar texto del backend', () => {
    it.each([
      [400, 'validacion'],
      [403, 'autorizacion'],
      [404, 'inexistencia'],
      [409, 'conflicto'],
      [422, 'regla-negocio'],
      [500, 'temporal'],
      [503, 'temporal'],
    ] as const)('estado %i → categoría %s y mensaje estándar', (status, categoria) => {
      const err = apiError(status)
      expect(clasificarErrorJudicial(err)).toBe(categoria)
      const mensaje = mensajeErrorJudicial(err)
      expect(mensaje).toBe(mensajeErrorEstandar(status))
      expectSeguro(mensaje)
    })

    it('401 en el área judicial se presenta como sesión no validada (sesión activa por defecto)', () => {
      const err = apiError(401, { title: 'Unauthorized' })
      expect(clasificarErrorJudicial(err)).toBe('autenticacion')
      expect(mensajeErrorJudicial(err)).toBe(MENSAJE_SESION_NO_VALIDADA)
      expectSeguro(mensajeErrorJudicial(err))
    })

    it('401 respeta el contexto de autenticación indicado por el consumidor', () => {
      expect(mensajeErrorJudicial(apiError(401), { autenticacion: 'sin-sesion' })).toBe(
        'Debe iniciar sesión para continuar.'
      )
    })

    it('403 con acción indica la autorización requerida sin el nombre técnico del permiso', () => {
      const mensaje = mensajeErrorJudicial(apiError(403), { accion: 'registrar depósitos' })
      expect(mensaje).toBe(
        'Su cuenta no tiene autorización para registrar depósitos. Si la necesita, solicítela a la administración del sistema.'
      )
      expectSeguro(mensaje)
    })

    it('404 con recurso indica qué registro no se encontró', () => {
      const mensaje = mensajeErrorJudicial(apiError(404), { recurso: 'el depósito' })
      expect(mensaje).toBe('No se encontró el depósito.')
      expectSeguro(mensaje)
    })

    it('500 y 503 recomiendan reintentar más tarde', () => {
      expect(mensajeErrorJudicial(apiError(500))).toMatch(/más tarde/)
      expect(mensajeErrorJudicial(apiError(503))).toMatch(/más tarde/)
      expect(mensajeErrorJudicial(apiError(502))).toMatch(/más tarde/)
    })

    it('429 se clasifica como fallo temporal', () => {
      expect(clasificarErrorJudicial(apiError(429))).toBe('temporal')
      expect(mensajeErrorJudicial(apiError(429))).toBe(mensajeErrorEstandar(429))
    })

    it('un estado 4xx no contemplado usa el mensaje general sin código', () => {
      expect(clasificarErrorJudicial(apiError(418))).toBe('otro')
      expectSeguro(mensajeErrorJudicial(apiError(418)))
    })
  })

  describe('conexión, errores sin estado y cancelación', () => {
    it('estado 0 (sin respuesta del servidor) es un problema de conexión', () => {
      const err = new ApiError(0, 'Failed to fetch')
      expect(clasificarErrorJudicial(err)).toBe('conexion')
      expect(mensajeErrorJudicial(err)).toBe(MENSAJE_SIN_CONEXION)
      expectSeguro(mensajeErrorJudicial(err))
    })

    it('estado no numérico o no finito se trata como conexión', () => {
      const err = new ApiError(Number.NaN, 'HTTP error NaN')
      expect(clasificarErrorJudicial(err)).toBe('conexion')
      expect(mensajeErrorJudicial(err)).toBe(MENSAJE_SIN_CONEXION)
    })

    it('TypeError de fetch (error de red) es un problema de conexión', () => {
      const err = new TypeError('Failed to fetch')
      expect(clasificarErrorJudicial(err)).toBe('conexion')
      expect(mensajeErrorJudicial(err)).toBe(MENSAJE_SIN_CONEXION)
    })

    it.each([
      ['Error genérico', new Error('NullPointerException at DepositoService.java:42')],
      ['cadena', 'HTTP 500 judicial-service'],
      ['objeto con status', { status: 500, message: 'Internal Server Error' }],
      ['null', null],
      ['undefined', undefined],
    ])('error sin estado reconocible (%s) usa un mensaje general seguro', (_caso, err) => {
      expect(clasificarErrorJudicial(err)).toBe('otro')
      expect(mensajeErrorJudicial(err)).toBe(MENSAJE_ERROR_NO_DETERMINADO)
      expectSeguro(mensajeErrorJudicial(err))
    })

    it('AbortError es una cancelación y no produce mensaje', () => {
      const err = abortError()
      expect(esCancelacion(err)).toBe(true)
      expect(clasificarErrorJudicial(err)).toBe('cancelacion')
      expect(mensajeErrorJudicial(err, {}, { otro: 'No debe mostrarse' })).toBeNull()
    })

    it('DOMException AbortError también es cancelación', () => {
      const err = new DOMException('Aborted', 'AbortError')
      expect(esCancelacion(err)).toBe(true)
      expect(mensajeErrorJudicial(err)).toBeNull()
    })

    it('un error con otro nombre no se confunde con cancelación', () => {
      expect(esCancelacion(new Error('AbortError'))).toBe(false)
      expect(esCancelacion(apiError(500))).toBe(false)
    })
  })

  describe('overrides contextuales', () => {
    const overrides: OverridesErrorJudicial = {
      conflicto: 'Ya existe un depósito registrado con ese número.',
      'regla-negocio': 'La aprobación debe realizarla un validador distinto de quien registró la solicitud.',
      inexistencia: 'No se encontró el expediente indicado.',
      autorizacion: 'Su cuenta no tiene autorización para registrar depósitos.',
      validacion: 'Revise el número de depósito ingresado.',
      temporal: 'El registro no está disponible en este momento. Inténtelo más tarde.',
      conexion: 'No se pudo conectar para verificar el depósito.',
    }

    it.each([
      [409, overrides.conflicto],
      [422, overrides['regla-negocio']],
      [404, overrides.inexistencia],
      [403, overrides.autorizacion],
      [400, overrides.validacion],
      [500, overrides.temporal],
      [503, overrides.temporal],
      [0, overrides.conexion],
    ])('estado %i conserva el mensaje funcional autorizado', (status, esperado) => {
      expect(mensajeErrorJudicial(apiError(status), {}, overrides)).toBe(esperado)
    })

    it('el override de una categoría no afecta a otras', () => {
      const soloConflicto: OverridesErrorJudicial = { conflicto: 'Ya existe una asociación activa.' }
      expect(mensajeErrorJudicial(apiError(409), {}, soloConflicto)).toBe('Ya existe una asociación activa.')
      expect(mensajeErrorJudicial(apiError(422), {}, soloConflicto)).toBe(mensajeErrorEstandar(422))
    })

    it('sin overrides o con overrides vacíos se usa el mensaje estándar', () => {
      expect(mensajeErrorJudicial(apiError(409))).toBe(mensajeErrorEstandar(409))
      expect(mensajeErrorJudicial(apiError(409), {}, {})).toBe(mensajeErrorEstandar(409))
      expect(mensajeErrorJudicial(apiError(409), {}, { conflicto: '   ' })).toBe(mensajeErrorEstandar(409))
    })

    it('el override se recorta y tiene prioridad sobre el contexto', () => {
      expect(
        mensajeErrorJudicial(apiError(404), { recurso: 'el depósito' }, { inexistencia: '  No existe la causa.  ' })
      ).toBe('No existe la causa.')
    })

    it('la autenticación no admite override: el mensaje de sesión es uniforme', () => {
      const conAutenticacion = { autenticacion: 'Texto libre' } as unknown as OverridesErrorJudicial
      expect(mensajeErrorJudicial(apiError(401), {}, conAutenticacion)).toBe(MENSAJE_SESION_NO_VALIDADA)
    })

    it('un 404 de verificación de unicidad se reconoce sin convertirlo en mensaje de error', () => {
      // El consumidor decide «número disponible» a partir de la categoría, sin leer texto del backend.
      expect(clasificarErrorJudicial(apiError(404))).toBe('inexistencia')
    })
  })

  describe('nunca expone texto libre del backend', () => {
    it.each([
      ['detail', { detail: 'Constraint uk_deposito_numero violated in judicial-service' }],
      ['title', { detail: undefined, title: 'Forbidden: DEPOSITO_REGISTRAR' }],
      ['mensaje y errores', { detail: undefined, mensaje: 'Error de validación', errores: ['idExpediente: must not be null'] }],
      ['error', { detail: undefined, title: undefined, error: 'Unauthorized' }],
    ])('ignora %s del ProblemDetails', (_campo, extra) => {
      for (const status of [400, 401, 403, 404, 409, 422, 500, 503]) {
        const err = apiError(status, extra as Partial<ProblemDetails>)
        const mensaje = mensajeErrorJudicial(err)
        expectSeguro(mensaje)
        expect(mensaje).not.toContain(err.message)
      }
    })

    it('invalidParams en formato lista no filtra nombres ni razones técnicas', () => {
      const err = new ApiError(400, 'Datos inválidos (numeroDeposito: must not be blank; monto: debe ser positivo)', {
        status: 400,
        detail: 'Datos inválidos',
        invalidParams: [
          { name: 'numeroDeposito', reason: 'must not be blank' },
          { name: 'monto', reason: 'debe ser positivo' },
        ],
      })
      const mensaje = mensajeErrorJudicial(err)
      expect(mensaje).toBe(mensajeErrorEstandar(400))
      expectSeguro(mensaje)
    })

    it('invalidParams en formato mapa no filtra nombres ni razones técnicas', () => {
      const err = new ApiError(400, 'Validation failed: idBeneficiario: null', {
        status: 400,
        title: 'Bad Request',
        invalidParams: { idBeneficiario: 'null', idExpediente: 'must be positive' },
      })
      expectSeguro(mensajeErrorJudicial(err))
    })

    it('el mensaje de la ApiError (fallback «HTTP error …») nunca se muestra', () => {
      const err = new ApiError(500, 'HTTP error 500 Internal Server Error')
      expect(mensajeErrorJudicial(err)).toBe(mensajeErrorEstandar(500))
      expectSeguro(mensajeErrorJudicial(err))
    })
  })

  it('no altera el comportamiento de mensajeErrorEstandar para los usos existentes', () => {
    expect(mensajeErrorEstandar(401, { autenticacion: 'inicio-sesion' })).toBe(
      'Usuario o contraseña incorrectos. Verifique sus datos e inténtelo nuevamente.'
    )
    expect(mensajeErrorEstandar(401)).toBe('Debe iniciar sesión para continuar.')
    expect(mensajeErrorEstandar(undefined)).toBe(MENSAJE_SIN_CONEXION)
  })
})
