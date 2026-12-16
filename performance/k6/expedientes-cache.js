// Carga de lectura sobre la consulta de expedientes (objetivo de la caché Cache-Aside en Redis).
// Compara la misma carga antes y después de activar la caché. Solo hace GET: no crea ni cambia datos.
//
// Variables: K6_BASE_URL (origen del sitio), K6_TOKEN (token temporal de personal judicial o
// validador, con EXPEDIENTE_CONSULTAR), K6_EXPEDIENTES ("id:numero,id:numero"), K6_ALLOW_NON_LOCAL=1
// solo para un entorno de demostración autorizado. K6_VUS y K6_DURATION ajustan la meseta.
import http from 'k6/http'
import { check, sleep } from 'k6'
import { Rate, Trend } from 'k6/metrics'

const baseUrl = (__ENV.K6_BASE_URL || '').replace(/\/+$/, '')
const token = __ENV.K6_TOKEN || ''
const vus = Number(__ENV.K6_VUS || '10')
const duration = __ENV.K6_DURATION || '90s'
const expedientes = (__ENV.K6_EXPEDIENTES || '').split(',').filter(Boolean).map((par) => {
  const [id, numero] = par.split(':')
  return { id, numero }
})

if (!/^https?:\/\/[^/?#]+$/i.test(baseUrl)) throw new Error('Defina K6_BASE_URL (origen, sin ruta)')
const host = baseUrl.replace(/^https?:\/\//, '').split(':')[0]
if (!['localhost', '127.0.0.1'].includes(host) && __ENV.K6_ALLOW_NON_LOCAL !== '1') {
  throw new Error('Defina K6_ALLOW_NON_LOCAL=1 solo para un entorno autorizado')
}
if (!token) throw new Error('Defina K6_TOKEN')
if (expedientes.length === 0) throw new Error('Defina K6_EXPEDIENTES="id:numero,..."')

export const functionalChecks = new Rate('functional_checks')
const porId = new Trend('expediente_por_id_ms', true)
const porNumero = new Trend('expediente_por_numero_ms', true)

export const options = {
  scenarios: {
    lectura: {
      executor: 'ramping-vus',
      stages: [
        { duration: '20s', target: vus },
        { duration, target: vus },
        { duration: '10s', target: 0 },
      ],
      gracefulRampDown: '5s',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<1500'],
    functional_checks: ['rate>0.99'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
}

const headers = { Authorization: `Bearer ${token}`, Accept: 'application/json' }

export default function () {
  const e = expedientes[Math.floor(Math.random() * expedientes.length)]

  const r1 = http.get(`${baseUrl}/api/v1/expedientes/${e.id}`, { headers, tags: { name: 'GET /expedientes/{id}' } })
  porId.add(r1.timings.duration)
  functionalChecks.add(check(r1, { 'por id: 200 y mismo número': (r) => r.status === 200 && r.json('numeroExpediente') === e.numero }))

  const r2 = http.get(`${baseUrl}/api/v1/expedientes/numero/${encodeURIComponent(e.numero)}`,
    { headers, tags: { name: 'GET /expedientes/numero/{n}' } })
  porNumero.add(r2.timings.duration)
  functionalChecks.add(check(r2, { 'por número: 200 y mismo id': (r) => r.status === 200 && String(r.json('idExpediente')) === e.id }))

  sleep(0.5)
}
