import { sleep } from 'k6'
import { consultBeneficiaryData } from './lib/beneficiary-api.js'

if (__ENV.K6_ALLOW_STRESS !== '1') {
  throw new Error('Set K6_ALLOW_STRESS=1 only after confirming an isolated, supervised test environment')
}

export const options = {
  scenarios: {
    default: {
      executor: 'ramping-vus',
      stages: [
        { duration: '20s', target: 2 },
        { duration: '20s', target: 5 },
        { duration: '30s', target: 10 },
        { duration: '30s', target: 20 },
        { duration: '20s', target: 0 },
      ],
      gracefulRampDown: '10s',
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<3000'],
    http_req_failed: ['rate<0.01'],
    functional_checks: ['rate==1'],
  },
}

export default function () {
  consultBeneficiaryData()
  sleep(1)
}
