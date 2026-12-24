// NFR-4: the 95th percentile of the history stays under 200 ms for a wallet with 100,000 transactions.
import http from 'k6/http';
import { check } from 'k6';
import * as common from './common.js';

export const options = common.options(200);

export default function () {
  const answer = http.get(`${common.URL}/transactions?size=20`, { headers: common.headers(1) });
  check(answer, { 'has 100,000 transactions': (r) => r.status === 200 && r.json('totalElements') >= 100000 });
}
