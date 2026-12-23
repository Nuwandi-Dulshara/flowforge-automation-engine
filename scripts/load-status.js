import http from 'k6/http'
import { check } from 'k6'

const origin = __ENV.FLOWFORGE_LOAD_ORIGIN || 'http://127.0.0.1:8080'
if (!/^http:\/\/(127\.0\.0\.1|localhost):[0-9]+$/.test(origin)) {
  throw new Error('Use a local disposable FlowForge instance on an explicit port.')
}

export const options = {
  scenarios: {
    status: {
      executor: 'constant-arrival-rate',
      rate: 10,
      timeUnit: '1s',
      duration: '30s',
      preAllocatedVUs: 5,
      maxVUs: 10,
    },
  },
  thresholds: {
    checks: ['rate>0.99'],
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<500'],
    dropped_iterations: ['count==0'],
  },
}

export default function () {
  const response = http.get(`${origin}/api/v1/public/status`, { redirects: 0, timeout: '2s' })
  check(response, {
    'status endpoint is healthy': (result) => result.status === 200 && result.json('status') === 'UP',
  })
}
