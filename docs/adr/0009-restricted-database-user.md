# ADR 0009: The application is not the owner of its tables

- Status: Accepted
- Date: 23/12/2026

## Context

The application connected as the owner of all tables. Whoever could run SQL through it, for example by an SQL injection, could change the ledger, or switch off the trigger that protects `audit_logs` and then delete the traces. The ledger only stayed insert-only because our own code never changes it.

`audit_logs` also had no end. It contains IP addresses, which are personal data, so it must not be kept longer than needed.

## Decision

**Two database users in production**

| User | Used for | Rights |
| --- | --- | --- |
| Owner (`DB_OWNER_USERNAME`) | Flyway, when the application starts | Everything |
| `wallet_app` (`DB_USERNAME`) | Everything else | `SELECT` and `INSERT`; `UPDATE` only on tables whose rows change; no `DELETE` |

- `ledger_entries`, `audit_logs` and `processed_events` can only be read and added to.
- The server creates `wallet_app` with its password (`deploy/postgres/create-app-user.sh`). Migration `V7` gives it its rights, so rights are reviewed and tested like any other change.
- The tests use both users too. A migration that forgets a `GRANT` fails in CI and not in production.

**Audit entries are deleted after 12 months**

- 12 months is long enough to look into an old case. It is also the period that PCI DSS, the security standard for card payments, asks for.
- A trigger refuses to delete a newer entry, no matter which user asks. The application calls the function `delete_expired_audit_logs()` every night. The function has the rights of the owner (`SECURITY DEFINER`) and takes no parameters, so it cannot be used to delete anything else.

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| **Restricted user, function for the cleanup** (chosen) | An SQL injection cannot rewrite the past | Every new table needs a `GRANT`; two passwords |
| One user, protection in the code and by triggers | Simple | The owner can switch off every trigger |
| Give the application `DELETE` on `audit_logs` | No function needed | Only the trigger would protect the entries |
| Keep the entries, remove only the IP address | Longer history | Entries would have to be changed, and they are more useful with the address |

## Consequences

- The application still knows the password of the owner, because it runs the migrations. This protects against SQL injection, not against somebody who controls the whole container. A separate container for the migrations would help; that is not worth it for one server.
- The database user of the local profile is still the owner, so that existing local databases keep working. The tests show whether the rights are enough.
- A mistake in an audit entry cannot be corrected.
