import { sleep } from 'k6'
import { consultBeneficiaryData } from './lib/beneficiary-api.js'

export const options = {
  vus: 1,
  iterations: 1,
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
