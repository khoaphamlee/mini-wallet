import crypto from 'k6/crypto';
import encoding from 'k6/encoding';

export const URL = 'http://caddy/api/v1';
export const CUSTOMERS = 5000;
export const CUSTOMERS_WITH_PIN = 2000;

// Same ids as in seed.sql.
const userId = (n) => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`;

export const phone = (n) => `+849${String(n).padStart(8, '0')}`;

// The login allows 5 attempts per minute and IP address, so the test signs its own access tokens.
export function headers(n) {
  const now = Math.floor(Date.now() / 1000);
  const encode = (part) => encoding.b64encode(JSON.stringify(part), 'rawurl');
  const content = `${encode({ alg: 'HS256' })}.${encode({
    iss: 'mini-wallet', sub: userId(n), iat: now, exp: now + 900, role: 'CUSTOMER',
  })}`;
  const signature = crypto.hmac('sha256', __ENV.JWT_SECRET, content, 'base64rawurl');
  return { Authorization: `Bearer ${content}.${signature}`, 'Content-Type': 'application/json' };
}

// Always the same number of requests per second, even if the answers get slow. With a fixed number of
// users instead, a slow server would get fewer requests and look better than it is.
export function options(limit) {
  const rate = Number(__ENV.RATE);
  const scenario = (extra) => ({
    executor: 'constant-arrival-rate', rate, timeUnit: '1s', preAllocatedVUs: 300, maxVUs: 1000, ...extra,
  });
  return {
    scenarios: {
      // Java is slow until it has compiled the code that is used often. Not part of the result.
      warmup: scenario({ rate: Math.ceil(rate / 2), duration: '30s', gracefulStop: '5s' }),
      measured: scenario({ duration: __ENV.DURATION || '60s', startTime: '35s' }),
    },
    thresholds: {
      'http_req_duration{scenario:measured}': [`p(95)<${limit}`],
      'http_req_failed{scenario:measured}': ['rate<0.001'],
      'dropped_iterations{scenario:measured}': ['count<1'],
      'http_reqs{scenario:measured}': ['count>0'],
    },
    summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  };
}
