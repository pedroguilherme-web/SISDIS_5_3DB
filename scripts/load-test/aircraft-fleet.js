// A3 WP5 - load test of the Aircraft & Maintenance service (k6, https://k6.io).
//   TOKEN=$(./scripts/load-test/token.sh planner1) k6 run scripts/load-test/aircraft-fleet.js
// Checks the SLOs: p95 < 500 ms and less than 1 % errors on the read endpoints.
import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8081';
const TOKEN = __ENV.TOKEN;

export const options = {
  stages: [
    { duration: '1m', target: 20 },   // ramp up
    { duration: '3m', target: 60 },   // load that makes the HPA scale out
    { duration: '1m', target: 0 },    // ramp down
  ],
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<500'],
  },
};

const headers = { headers: { Authorization: `Bearer ${TOKEN}` } };
const aircraft = ['CS-TKA', 'CS-TKB', 'CS-TKC'];

export default function () {
  const reg = aircraft[Math.floor(Math.random() * aircraft.length)];
  const responses = http.batch([
    ['GET', `${BASE}/api/v2/fleet`, null, headers],
    ['GET', `${BASE}/api/v2/fleet/${reg}`, null, headers],
    ['GET', `${BASE}/api/v3/aircraft/${reg}/state`, null, headers],
  ]);
  responses.forEach((r) => check(r, { 'status is 200': (res) => res.status === 200 }));
  sleep(0.2);
}
