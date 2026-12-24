# ADR 0010: PIN hashes need a secret key that is not in the database

- Status: Accepted
- Date: 24/12/2026

## Context

PINs were hashed with BCrypt, cost 10, like passwords. The load test (`docs/performance.md`) showed two problems:

- **Too slow.** Every transfer checks the PIN, which takes about 85 ms of CPU. A computer with 10 cores was full below 100 transfers per second. NFR-3 asks for 200.
- **Not safe anyway.** A PIN has 6 digits, so there are only 1,000,000 of them. Whoever has a copy of the database can try all of them against one hash in about a day on one core.

In the running application, a PIN is protected by the lock after 5 wrong attempts (BR-06). The hash only matters when the database is stolen, for example a backup.

## Decision

`PinHasher` stores `<key id>:BCrypt(HMAC-SHA256(key, user id and PIN))`, with cost 8.

- **The key** comes from the environment variable `PIN_KEY` and is never in the database. Without it, no guess can be checked, no matter how fast the computer is.
- **BCrypt stays**, as a second barrier if the key is stolen too (NFR-5). Because it is not the only one any more, cost 8 is enough. That is 4 times faster.
- **The user id** is part of the hash. A hash that is copied to another user does not match.
- **The key id** is made from the key, but does not reveal it. If the application runs with another key, it answers 500 and does not count a wrong PIN. Otherwise a wrong setting would lock all users.
- **Existing hashes** stay valid. They are replaced when the user enters the correct PIN the next time, because only then is the PIN known.

Passwords do not change: they are longer, and a login is much rarer than a transfer.

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| **Secret key and BCrypt cost 8** (chosen) | Safe if only the database is stolen; meets NFR-3 | One more secret, which must never be lost |
| BCrypt cost 8 without a key | One line | Guessing gets 4 times faster |
| Keep cost 10 and lower the target | No work | Slow, and still not safe |
| Only HMAC, without BCrypt | Fastest | If the key is stolen too, all PINs are known within seconds |
| Ask for the PIN only for large amounts | Fewer checks | Changes what F6 promises: every transfer needs the PIN |

## Consequences

- **If `PIN_KEY` is lost, no PIN works any more.** All users have to set a new one (`deploy/README.md`). Keep a copy outside the server, and not together with the database backups.
- The key cannot be changed yet. That would need a second key for the time of the change; the key id in every hash makes this possible.
- Users who never enter their PIN keep the old hash, which is as weak as before. While old hashes are accepted, somebody who can write to the database can also still replace a PIN with a known one.
- This does not protect against somebody who controls the server, because the key is there.
