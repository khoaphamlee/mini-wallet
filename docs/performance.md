# Performance notes

Measurements behind design decisions. The load tests for NFR-3 and NFR-4 (k6) follow in week 12.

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

- **Counting takes most of the time.** `totalElements` needs all 100,000 rows of the wallet (about 29 ms in PostgreSQL), while the page itself takes 0.1 ms. If the load test misses the target, first count without the `type` and `status` conditions when the client sends no such filter. PostgreSQL can then count from the index alone (3.6 ms).
- **Late pages are slower**, because `OFFSET` reads and throws away every row before the page. Keyset pagination ("older than this row") would fix that, but it cannot jump to a page number, which the API contract promises.
