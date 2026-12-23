# ADR 0008: Rate limits in Redis, and allow requests without it

- Status: Accepted
- Date: 23/12/2026

## Context

BR-14 limits how often one client can log in, register, transfer money and look up phone numbers. This slows down password guessing, mass registration and collecting the names of users. The limits must also hold when several instances of the application run, and it must be clear what happens when Redis is down and who counts as "one client".

## Decision

- Bucket4j keeps one token bucket per limit and client in Redis, under the key `rate:{limit}:{client}`. A bucket starts full, and all its tokens come back one minute after the first request. Redis deletes it once it is full again.
- `@RateLimited` on a controller method names the limit. An interceptor checks it after authentication and before the body is read, so a refused request costs almost nothing. Invalid requests count too.
- A refused request gets 429 `RATE_LIMITED` with `Retry-After` in seconds.
- **Fail open:** if Redis cannot be reached within 1 second, the request is allowed, with a WARN in the log.
- Logged-in users are counted by user id, others by IP address. All IPv6 addresses of one /64 network count as one client, because a home connection usually has a whole /64.
- Tomcat finds the client IP (`server.forward-headers-strategy: native`, only in the `prod` profile). It uses `X-Forwarded-For` only if the request comes from a private address, where the reverse proxy is, and takes the last address that is not a proxy. Addresses that the client wrote into the header itself are ignored. In other profiles the header is ignored completely.

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| **Bucket4j in Redis, fail open** (chosen) | One limit for all instances. A Redis outage does not stop logins and transfers | No protection against password guessing while Redis is down |
| Bucket4j in Redis, fail closed | The limits always hold | A Redis outage stops all logins and transfers |
| Counters in the memory of each instance | No Redis needed, fastest | Every instance has its own limit; a restart resets them |
| Limits in the reverse proxy | Requests never reach the application | The proxy does not know the user id. Needs a plugin for Caddy |

Failing open is acceptable because the limits are not the only protection. The PIN lock after 5 wrong attempts (BR-06) is stored in PostgreSQL and works without Redis, and passwords are stored with BCrypt.

## Consequences

- The port of the application must only be reachable through the reverse proxy. Otherwise a client in a private network could send its own `X-Forwarded-For`.
- People behind one shared IP address (office, school, mobile network) share the limits for login and registration.
- An attacker with many IP addresses can still guess the password of one account. A limit per account would stop that, but it would also let anyone lock a user out.
- A client can use up two full buckets shortly after each other, at the end of one minute and the start of the next.
- Tests run with `app.rate-limit.enabled: false` (`src/test/resources/config/application.yaml`), because all their requests come from one address. The rate limit tests turn it on.
