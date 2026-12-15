import { describe, it, expect } from 'vitest'
import {
  abreviarIdentificador,
  etiquetaAccion,
  etiquetaEstado,
  etiquetaEstadoAsociacion,
  etiquetaEstadoSolicitud,
  ESTADO_NO_RECONOCIDO,
  etiquetaRol,
  etiquetaTipoSolicitud,
  mensajeErrorEstandar,
  MENSAJE_SIN_CONEXION,
  MENSAJE_SESION_EXPIRADA,
  MENSAJE_SESION_NO_VALIDADA,
} from '../utils/etiquetasUI'
import { formatEstadoLegible } from '../utils/portalBeneficiarioFormat'

const PATRON_TECNICO =
  /HTTP|\b\d{3}\b|Forbidden|Unauthorized|Bad Request|Conflict|-service|Gateway|JWT|token|endpoint|[A-Z]{3,}_[A-Z_]{2,}/

describe('TASK-90 U0: etiquetasUI', () => {
  describe('etiquetaEstado', () => {
    it.each([
      ['PENDIENTE_PROVEIDO', 'Pendiente de proveído'],
      ['DISPONIBLE_COBRO', 'Disponible para cobro'],
      ['COBRADO_TOTAL', 'Cobrado total'],
      ['OBSERVADO', 'Observado'],
      ['ANULADO', 'Anulado'],
      ['ACTIVO', 'Activo'],
      ['REVOCADO', 'Revocado'],
      ['EN_TRAMITE', 'En trámite'],
      // Estados de solicitud y asociación resueltos por el formateador genérico existente.
      ['PENDIENTE', 'Pendiente'],
      ['APROBADA', 'Aprobada'],
      ['OBSERVADA', 'Observada'],
      ['RECHAZADA', 'Rechazada'],
      ['INACTIVO', 'Inactivo'],
    ])('traduce %s como «%s»', (codigo, esperado) => {
      expect(etiquetaEstado(codigo)).toBe(esperado)
    })

    it('reutiliza formatEstadoLegible sin alterar su resultado', () => {
      for (const valor of ['PENDIENTE_PROVEIDO', 'algo_nuevo', '', null, undefined, '  activo  ']) {
        expect(etiquetaEstado(valor)).toBe(formatEstadoLegible(valor))
      }
    })

    it('tolera valores vacíos o ausentes', () => {
      expect(etiquetaEstado(null)).toBe('No especificado')
      expect(etiquetaEstado(undefined)).toBe('No especificado')
      expect(etiquetaEstado('   ')).toBe('No especificado')
    })
  })

  describe('etiquetaTipoSolicitud', () => {
    it.each([
      ['ALTA_DEPOSITO', 'Alta de depósito'],
      ['MODIFICACION_DEPOSITO', 'Modificación de depósito'],
      ['ANULACION_DEPOSITO', 'Anulación de depósito'],
      ['REVOCACION_ASOCIACION', 'Revocación de asociación'],
    ])('traduce %s como «%s»', (codigo, esperado) => {
      expect(etiquetaTipoSolicitud(codigo)).toBe(esperado)
    })

    it('normaliza mayúsculas y espacios', () => {
      expect(etiquetaTipoSolicitud('  alta_deposito ')).toBe('Alta de depósito')
    })

    it('presenta un tipo desconocido con una etiqueta neutral, sin el código (TASK-108 / D1)', () => {
      expect(etiquetaTipoSolicitud('TIPO_FUTURO_NUEVO')).toBe('Tipo de solicitud no reconocido')
      expect(etiquetaTipoSolicitud('tipo_futuro_nuevo')).toBe('Tipo de solicitud no reconocido')
    })

    it('tolera valores vacíos o ausentes', () => {
      expect(etiquetaTipoSolicitud(null)).toBe('No especificado')
      expect(etiquetaTipoSolicitud(undefined)).toBe('No especificado')
      expect(etiquetaTipoSolicitud('')).toBe('No especificado')
    })
  })

  describe('etiquetaAccion', () => {
    it.each([
      ['SOLICITUD_REGISTRADA', 'Registro de la solicitud'],
      ['SOLICITUD_OBSERVADA', 'Observación'],
      ['SOLICITUD_SUBSANADA', 'Subsanación'],
      ['SOLICITUD_APROBADA', 'Aprobación'],
      ['SOLICITUD_RECHAZADA', 'Rechazo'],
      ['REGISTRO', 'Registro de la solicitud'],
      ['OBSERVACION', 'Observación'],
      ['SUBSANACION', 'Subsanación'],
      ['APROBACION', 'Aprobación'],
      ['RECHAZO', 'Rechazo'],
    ])('traduce %s como «%s»', (codigo, esperado) => {
      expect(etiquetaAccion(codigo)).toBe(esperado)
    })

    it('presenta una acción desconocida con una etiqueta neutral, sin el código (TASK-108 / D1)', () => {
      expect(etiquetaAccion('ACCION_NO_PREVISTA')).toBe('Actuación no reconocida')
    })

    it('tolera valores vacíos o ausentes', () => {
      expect(etiquetaAccion(null)).toBe('No especificado')
      expect(etiquetaAccion('  ')).toBe('No especificado')
    })
  })

  describe('etiquetaRol', () => {
    it.each([
      ['BENEFICIARIO', 'Beneficiario'],
      ['PERSONAL_JUDICIAL', 'Personal judicial'],
      ['PERSONAL_VALIDADOR', 'Personal validador'],
      ['ADMINISTRADOR', 'Administrador'],
    ])('traduce %s como «%s»', (codigo, esperado) => {
      expect(etiquetaRol(codigo)).toBe(esperado)
    })

    it('acepta el prefijo ROLE_ y minúsculas', () => {
      expect(etiquetaRol('ROLE_PERSONAL_VALIDADOR')).toBe('Personal validador')
      expect(etiquetaRol('beneficiario')).toBe('Beneficiario')
    })

    it('presenta un rol desconocido de forma legible', () => {
      expect(etiquetaRol('AUDITOR_EXTERNO')).toBe('Auditor externo')
    })

    it('tolera valores vacíos, ausentes o solo con prefijo', () => {
      expect(etiquetaRol(null)).toBe('No especificado')
      expect(etiquetaRol(undefined)).toBe('No especificado')
      expect(etiquetaRol('ROLE_')).toBe('No especificado')
    })
  })

  describe('mensajeErrorEstandar', () => {
    it('trata la ausencia de respuesta como fallo de conexión sin culpar a la red del usuario', () => {
      for (const status of [undefined, null, 0, -1, Number.NaN]) {
        expect(mensajeErrorEstandar(status)).toBe(MENSAJE_SIN_CONEXION)
      }
      expect(MENSAJE_SIN_CONEXION).toBe('No se pudo conectar con el sistema. Inténtelo nuevamente.')
      expect(MENSAJE_SIN_CONEXION).not.toMatch(/internet/i)
    })

    it('distingue el 401 según el contexto de autenticación', () => {
      expect(mensajeErrorEstandar(401, { autenticacion: 'inicio-sesion' })).toMatch(/Usuario o contraseña incorrectos/)
      expect(mensajeErrorEstandar(401, { autenticacion: 'sesion-activa' })).toBe('No se pudo validar su sesión. Inicie sesión nuevamente.')
      expect(mensajeErrorEstandar(401, { autenticacion: 'sesion-activa' })).not.toMatch(/expirado/i)
      expect(mensajeErrorEstandar(401, { autenticacion: 'sin-sesion' })).toBe('Debe iniciar sesión para continuar.')
    })

    it('expone los mensajes de sesión expirada y de sesión no validada sin detalles técnicos', () => {
      expect(MENSAJE_SESION_EXPIRADA).toBe('Su sesión ha expirado. Inicie sesión nuevamente.')
      expect(MENSAJE_SESION_NO_VALIDADA).toBe('No se pudo validar su sesión. Inicie sesión nuevamente.')
      expect(MENSAJE_SESION_EXPIRADA).not.toBe(MENSAJE_SESION_NO_VALIDADA)
    })

    it('no asume sesión expirada en un 401 sin contexto', () => {
      const mensaje = mensajeErrorEstandar(401)
      expect(mensaje).toBe('Debe iniciar sesión para continuar.')
      expect(mensaje).not.toMatch(/expirad/)
    })

    it('incluye la acción en el 403 cuando se indica', () => {
      expect(mensajeErrorEstandar(403, { accion: 'registrar depósitos' })).toBe(
        'Su cuenta no tiene autorización para registrar depósitos. Si la necesita, solicítela a la administración del sistema.'
      )
      expect(mensajeErrorEstandar(403)).toMatch(/no tiene autorización para realizar esta operación/)
      expect(mensajeErrorEstandar(403, { accion: '   ' })).toMatch(/realizar esta operación/)
    })

    it('incluye el recurso en el 404 cuando se indica', () => {
      expect(mensajeErrorEstandar(404, { recurso: 'el expediente' })).toBe('No se encontró el expediente.')
      expect(mensajeErrorEstandar(404)).toBe('No se encontró la información solicitada.')
    })

    it.each([400, 409, 413, 422, 429, 503])('ofrece un mensaje específico para %i', (status) => {
      const mensaje = mensajeErrorEstandar(status)
      expect(mensaje).not.toBe(mensajeErrorEstandar(418))
      expect(mensaje.length).toBeGreaterThan(20)
    })

    it('usa mensajes genéricos para otros 4xx y 5xx', () => {
      expect(mensajeErrorEstandar(418)).toBe('No se pudo completar la operación. Inténtelo nuevamente.')
      expect(mensajeErrorEstandar(500)).toBe('Se produjo un error en el sistema. Inténtelo nuevamente más tarde.')
      expect(mensajeErrorEstandar(502)).toBe(mensajeErrorEstandar(500))
    })

    it('nunca expone códigos HTTP, términos técnicos ni nombres de servicios', () => {
      const estados = [0, 400, 401, 403, 404, 409, 413, 418, 422, 429, 500, 502, 503, 504]
      const contextos = [
        {},
        { autenticacion: 'inicio-sesion' as const },
        { autenticacion: 'sesion-activa' as const },
        { recurso: 'el depósito', accion: 'consultar depósitos' },
      ]
      for (const status of estados) {
        for (const contexto of contextos) {
          expect(mensajeErrorEstandar(status, contexto)).not.toMatch(PATRON_TECNICO)
        }
      }
    })
  })

  describe('abreviarIdentificador', () => {
    const uuid = '3f1c2b9a-7d4e-4c1a-9b2f-0a1b2c3d4e5f'

    it('abrevia un UUID a 8 caracteres por defecto', () => {
      expect(abreviarIdentificador(uuid)).toBe('3f1c2b9a…')
    })

    it('respeta una longitud personalizada válida', () => {
      expect(abreviarIdentificador(uuid, 4)).toBe('3f1c…')
    })

    it('usa la longitud por defecto ante valores inválidos', () => {
      expect(abreviarIdentificador(uuid, 0)).toBe('3f1c2b9a…')
      expect(abreviarIdentificador(uuid, -3)).toBe('3f1c2b9a…')
      expect(abreviarIdentificador(uuid, 2.5)).toBe('3f1c2b9a…')
    })

    it('no abrevia identificadores cortos y recorta espacios', () => {
      expect(abreviarIdentificador('  abc123  ')).toBe('abc123')
      expect(abreviarIdentificador('12345678')).toBe('12345678')
    })

    it('tolera valores vacíos o ausentes', () => {
      expect(abreviarIdentificador(null)).toBe('—')
      expect(abreviarIdentificador(undefined)).toBe('—')
      expect(abreviarIdentificador('   ')).toBe('—')
    })
  })
})

describe('TASK-108: estados de solicitudes y asociaciones', () => {
  const vacios = [null, undefined, '', '   ']

  describe('etiquetaEstadoSolicitud', () => {
    it.each([
      ['PENDIENTE', 'Pendiente'],
      ['APROBADA', 'Aprobada'],
      ['OBSERVADA', 'Observada'],
      ['RECHAZADA', 'Rechazada'],
      ['  observada ', 'Observada'],
    ])('traduce %j como «%s»', (codigo, esperado) => {
      expect(etiquetaEstadoSolicitud(codigo)).toBe(esperado)
    })

    it('un estado desconocido se presenta de forma neutral, sin el código', () => {
      expect(ESTADO_NO_RECONOCIDO).toBe('Estado no reconocido')
      expect(etiquetaEstadoSolicitud('EN_REVISION_FUTURA')).toBe('Estado no reconocido')
      // Estados de otros dominios no se confunden con los de una solicitud.
      expect(etiquetaEstadoSolicitud('PENDIENTE_PROVEIDO')).toBe('Estado no reconocido')
      expect(etiquetaEstadoSolicitud('REVOCADO')).toBe('Estado no reconocido')
    })

    it.each(vacios)('un estado vacío (%j) se presenta como «No especificado»', (valor) => {
      expect(etiquetaEstadoSolicitud(valor)).toBe('No especificado')
    })
  })

  describe('etiquetaEstadoAsociacion', () => {
    it.each([
      ['ACTIVO', 'Activo'],
      ['INACTIVO', 'Inactivo'],
      ['REVOCADO', 'Revocado'],
      [' activo ', 'Activo'],
    ])('traduce %j como «%s»', (codigo, esperado) => {
      expect(etiquetaEstadoAsociacion(codigo)).toBe(esperado)
    })

    it('coincide con la etiqueta general que usan los demás paneles', () => {
      for (const codigo of ['ACTIVO', 'INACTIVO', 'REVOCADO']) {
        expect(etiquetaEstadoAsociacion(codigo)).toBe(etiquetaEstado(codigo))
      }
    })

    it('un estado desconocido se presenta de forma neutral, sin el código', () => {
      expect(etiquetaEstadoAsociacion('SUSPENDIDO_TEMPORAL')).toBe('Estado no reconocido')
      expect(etiquetaEstadoAsociacion('PENDIENTE')).toBe('Estado no reconocido')
    })

    it.each(vacios)('un estado vacío (%j) se presenta como «No especificado»', (valor) => {
      expect(etiquetaEstadoAsociacion(valor)).toBe('No especificado')
    })
  })
})
