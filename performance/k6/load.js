import { sleep } from 'k6'
import { consultBeneficiaryData } from './lib/beneficiary-api.js'

export const options = {
  scenarios: {
    default: {
      executor: 'ramping-vus',
      stages: [
        { duration: '30s', target: 1 },
        { duration: '30s', target: 2 },
        { duration: '45s', target: 5 },
        { duration: '15s', target: 0 },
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
