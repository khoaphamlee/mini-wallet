# Performance notes

Measurements behind design decisions, and the load tests for NFR-3 and NFR-4.

## Load tests (measured 2026-12-24)

| Requirement | Result |
| --- | --- |
| NFR-3: transfers, p95 under 300 ms at 200 requests/s | **Not met.** Met at 25 requests/s, and in 2 of 3 runs at 50. At 100 the CPU is full |
| NFR-4: history of a wallet with 100,000 transactions, p95 under 200 ms | **Met** at 50 requests/s. Not reliable at 100 |

**Setup:** the production stack from `deploy/` in Docker on a laptop (Apple M4, 10 cores, 8 GB for Docker), k6 on the same machine, 5,000 customers and 500,000 transactions. Requests go through Caddy. 30 seconds to warm up, then 30 seconds measured. k6 sends a fixed number of requests per second, even if the answers get slow. No request failed, and after every run all balances matched the ledger.

Run it with `load-test/run.sh`. It uses its own database, so it never touches other data:

```bash
cd load-test
./run.sh transfer 50
./run.sh history 50
./run.sh stop
```

### Transfers

| Requests/s | PIN hash | Median | p95 | CPU of the backend |
| --- | --- | --- | --- | --- |
| 25 | BCrypt cost 10 (today) | 105 ms | 238 ms | 3 cores |
| 50, three runs | cost 10 | 70–97 ms | 98, 122 and 401 ms | 4 cores |
| 100 | cost 10 | 1.2 s | 4.5 s | 8 cores, full |
| 200 | cost 10 | 8.2 s | 11.7 s | 8 cores, full |
| 200 | cost 8 | 25–29 ms | 54–117 ms | 4 cores |
| 200 | cost 6 | 10 ms | 22 ms | 1 core |

- **The PIN check is the limit, not the database.** Each transfer compares the PIN with BCrypt, which is slow on purpose: about 85 ms of CPU. 200 per second would need about 17 cores. PostgreSQL used less than one core.
- **More database connections do not help.** At 100 requests/s, 30 connections instead of 10 still gave a p95 of 1.5 s, because the CPU was full.
- The PIN is checked while a database connection is held (the lock on the user row stops parallel guesses). So when the CPU is full, all other requests wait for a connection too.
- One of the three runs at 50 requests/s missed the target, so 50 is close to what this laptop can do. A run right after an overloaded one was up to 70 times slower and was repeated.
- The customers take turns, so few transfers wait for the same wallet. A wallet that everybody pays into would be slower.

**Open decision:** cost 8 would meet NFR-3, but makes guessing PINs from a stolen database 4 times faster. Cost 10 protects them little as well: there are only 1,000,000 PINs, so trying all of them takes about 24 hours on one core. A secret key outside the database, mixed into the hash, would protect them at any cost factor.

### History

| Requests/s | Median | p95 | CPU of PostgreSQL |
| --- | --- | --- | --- |
| 20 | 39 ms | 46 ms | |
| 50 | 48 ms | 162 ms | 2 cores |
| 100, first run | 56 ms | 188 ms | 5 cores |
| 100, second run | 464 ms | 2.1 s | 9 cores, full |

All requests ask for the first page of the same wallet with 100,000 transactions, which is the worst case. Almost all of the time is counting the rows for `totalElements`; see "Known costs" below for a way to make it faster.

## Transaction history (#19, measured 2026-12-23)

**Setup:** PostgreSQL 17 in Docker on a developer laptop, 500,000 transactions between 200 wallets over one year. The measured wallet has 100,000 of them: 60,000 sent and 40,000 received. No other load.

### Which query for one page?

A wallet's history is every transaction where it is the sender or the recipient. There is one index for each side: `(from_wallet_id, created_at DESC)` and `(to_wallet_id, created_at DESC)`.

| `EXPLAIN ANALYZE`, 20 rows | `from = ? OR to = ?` | Two queries with `UNION ALL` |
| --- | --- | --- |
| First page | 15.3 ms | **0.1 ms** |
| Only `FAILED` (100 matching rows) | 15.4 ms | **9.8 ms** |
| Last page (`OFFSET 99980`) | 34.3 ms | 33.4 ms |

**Decision:** `UNION ALL`.

- With `OR`, PostgreSQL scans the whole table with three processes and sorts the 100,000 matching rows to return 20. The time grows with the table.
- With `UNION ALL`, each half reads about 20 rows from its own index, which is already sorted by time. `Merge Append` then merges the two sorted lists:

```text
Limit (actual rows=20)
  ->  Merge Append (actual rows=20)
        ->  Limit (actual rows=8)
              ->  Index Scan using idx_transactions_from_wallet (actual rows=21)
        ->  Limit (actual rows=13)
              ->  Index Scan using idx_transactions_to_wallet (actual rows=21)
Execution Time: 0.095 ms
```

The plan is the same for a prepared statement with a generic plan, which PostgreSQL may use for repeated queries.

### Response times of the API

50 requests one after another, from the same machine, after 10 requests to warm up. Times include JSON and the queries for balances and counterparties.

| Request | Median | p95 |
| --- | --- | --- |
| First page | 54 ms | 62 ms |
| `size=100` | 56 ms | 62 ms |
| `status=FAILED` | 52 ms | 62 ms |
| One month (`from`, `to`) | 6 ms | 7 ms |
| Last page (`page=4999`) | 93 ms | 96 ms |
| One transaction by id | 2 ms | 3 ms |

This is under the NFR-4 target (p95 under 200 ms), but it is not a load test: there was only one client.

### Known costs

- **Counting takes most of the time.** `totalElements` needs all 100,000 rows of the wallet (about 29 ms in PostgreSQL), while the page itself takes 0.1 ms. The load test meets the target only up to about 50 requests/s. To go further, first count without the `type` and `status` conditions when the client sends no such filter. PostgreSQL can then count from the index alone (3.6 ms).
- **Late pages are slower**, because `OFFSET` reads and throws away every row before the page. Keyset pagination ("older than this row") would fix that, but it cannot jump to a page number, which the API contract promises.
