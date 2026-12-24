// NFR-3: the 95th percentile of POST /transfers stays under 300 ms at 200 requests per second.
import http from 'k6/http';
import { check } from 'k6';
import exec from 'k6/execution';
import * as common from './common.js';

export const options = common.options(300);

export default function () {
  // Every customer in turn. Nobody reaches the limit of 10 transfers per minute, up to 300 requests per second.
  const n = exec.scenario.iterationInTest % common.CUSTOMERS_WITH_PIN;
  const body = { toPhone: common.phone(((n + 2500) % common.CUSTOMERS) + 1), amount: 1000, pin: '246810' };
  const answer = http.post(`${common.URL}/transfers`, JSON.stringify(body), {
    headers: { ...common.headers(n + 1), 'Idempotency-Key': crypto.randomUUID() },
  });
  check(answer, { 'status is 201': (r) => r.status === 201 });
}
