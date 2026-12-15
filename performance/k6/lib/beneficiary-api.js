import http from 'k6/http'
import { check } from 'k6'
import { Rate } from 'k6/metrics'

export const functionalChecks = new Rate('functional_checks')

const baseUrl = (__ENV.K6_BASE_URL || '').replace(/\/+$/, '')
const token = __ENV.K6_TOKEN || ''
const page = Number(__ENV.K6_PAGE || '0')
const size = Number(__ENV.K6_SIZE || '20')
const expedienteId = __ENV.K6_EXPEDIENTE_ID || ''
const depositoId = __ENV.K6_DEPOSITO_ID || ''

if (!/^https?:\/\/[^/?#]+$/i.test(baseUrl)) {
  throw new Error('Set K6_BASE_URL to the authorized API origin, without query or fragment')
}
const hostname = baseUrl.match(/^https?:\/\/(\[[^\]]+\]|[^/:?#]+)/i)?.[1]?.toLowerCase()
const isLoopback = ['localhost', '127.0.0.1', '[::1]'].includes(hostname)
if (!isLoopback && __ENV.K6_ALLOW_NON_LOCAL !== '1') {
  throw new Error('Set K6_ALLOW_NON_LOCAL=1 only for an explicitly authorized isolated test environment')
}
if (!token) {
  throw new Error('Set K6_TOKEN to an authorized beneficiary test token')
}
if (!Number.isInteger(page) || page < 0) {
  throw new Error('K6_PAGE must be an integer greater than or equal to 0')
}
if (!Number.isInteger(size) || size < 1 || size > 50) {
  throw new Error('K6_SIZE must be an integer between 1 and 50')
}
if (expedienteId && !/^[1-9]\d*$/.test(expedienteId)) {
  throw new Error('K6_EXPEDIENTE_ID must be a positive ID supplied by the test environment')
}
if (depositoId && !/^[1-9]\d*$/.test(depositoId)) {
  throw new Error('K6_DEPOSITO_ID must be a positive ID supplied by the test environment')
}

const headers = {
  Authorization: `Bearer ${token}`,
  Accept: 'application/json',
}

function query(values) {
  return Object.entries(values)
    .filter(([, value]) => value !== undefined && value !== '')
    .map(([key, value]) => `${encodeURIComponent(key)}=${encodeURIComponent(String(value))}`)
    .join('&')
}

function parseJson(response) {
  try {
    return response.json()
  } catch {
    return null
  }
}

function isPageResponse(value) {
  return value !== null &&
    typeof value === 'object' &&
    Array.isArray(value.content) &&
    Number.isInteger(value.page) &&
    Number.isInteger(value.size) &&
    Number.isInteger(value.totalElements) &&
    Number.isInteger(value.totalPages) &&
    typeof value.first === 'boolean' &&
    typeof value.last === 'boolean'
}

function verify(response, operation, bodyIsValid) {
  const body = parseJson(response)
  const passed = check(response, {
    [`${operation}: HTTP 200`]: (r) => r.status === 200,
    [`${operation}: JSON válido`]: () => body !== null,
    [`${operation}: estructura esperada`]: () => bodyIsValid(body),
  })
  functionalChecks.add(passed, { operation })
}

function request(path, operation, bodyIsValid) {
  const response = http.get(`${baseUrl}${path}`, {
    headers,
    tags: { operation },
  })
  verify(response, operation, bodyIsValid)
  return response
}

function pagePath(resource, extra = {}) {
  const params = query({ page, size, ...extra })
  return `/api/v1/${resource}?${params}`
}

export function consultBeneficiaryData() {
  request(
    pagePath('mis-expedientes'),
    'expedientes_list',
    (body) => isPageResponse(body) && body.content.every((item) =>
      item !== null && typeof item === 'object' &&
      Number.isInteger(item.idExpediente) && typeof item.numeroExpediente === 'string'
    )
  )

  request(
    pagePath('mis-depositos', expedienteId ? { idExpediente: expedienteId } : {}),
    'depositos_list',
    (body) => isPageResponse(body) && body.content.every((item) =>
      item !== null && typeof item === 'object' &&
      Number.isInteger(item.idDeposito) && Number.isInteger(item.idExpediente) &&
      typeof item.numeroDeposito === 'string' && typeof item.estadoDeposito === 'string'
    )
  )

  if (depositoId) {
    request(
      `/api/v1/mis-depositos/${encodeURIComponent(depositoId)}`,
      'deposito_detail',
      (body) => body !== null && typeof body === 'object' &&
        Number(body.idDeposito) === Number(depositoId) &&
        Number.isInteger(body.idExpediente) && typeof body.estadoDeposito === 'string'
    )

    request(
      `/api/v1/mis-depositos/${encodeURIComponent(depositoId)}/historial`,
      'deposito_history',
      (body) => Array.isArray(body) && body.every((item) =>
        item !== null && typeof item === 'object' &&
        Number.isInteger(item.idHistorial) && typeof item.estadoNuevo === 'string' &&
        typeof item.fechaCambio === 'string'
      )
    )
  }
}
