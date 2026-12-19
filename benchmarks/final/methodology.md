# CloudVault — Benchmark Methodology

1. **Synthetic Data:** File transfer, concurrency, constrained-container, Range, and resumable tests use `os.urandom(...)` non-compressible payloads so encryption/chunking cannot benefit from compression or accidental deduplication.
2. **Warm-Up & Sample Sizes:** Local file transfer tests run 2 warm-up `10 MiB` upload+download cycles before measured runs (`n=5` for `1, 10, 50 MiB`; `n=3` for `100 MiB`). P95 latency is marked `NOT MEASURED (sample size < 20)` for small samples.
3. **Timing Boundaries:**
   - **Resumable Upload:** End-to-end client wall time from `POST /api/files/upload/init`, all `2 MiB` chunk `PUT`s, through `POST /api/files/upload/{sessionId}/commit`.
   - **Streaming Download:** End-to-end client wall time for `GET /api/files/download/{id}` until full response body consumption and SHA-256 verification.
4. **Concurrency:** Separate authorized user accounts per concurrent worker synchronized via `threading.Barrier(n_users)`. Distinguishes concurrent users/requests from requests/sec.
5. **Memory & CPU Instrumentation:**
   - Container RSS & CPU%: `docker stats --no-stream` polled every `0.35s`.
   - JVM Heap & Non-Heap (`Metaspace + CompressedClassSpace`) & GC: `docker exec <container> jstat -gc 1` polled every `0.35s`.
   - Container memory limit (`512 MiB`) is strictly distinguished from `-Xmx160m` heap and `-XX:MaxMetaspaceSize=160m` non-heap limits.
6. **Database SQL Counting:** `ALTER SYSTEM SET log_statement = 'all'` on `postgres:16` during isolated single-request runs, counting DML statements in `docker logs --since` and separating `users` auth queries from core storage queries.
7. **Deduplication:** Physical storage measured directly via `du -sk /data/cloudvault/dedup` inside the `minio` container and `SELECT COUNT(*) FROM chunk_hashes` in PostgreSQL.
8. **AI / RAG:** Local `EXPLAIN ANALYZE` on PostgreSQL `TSVECTOR`/GIN query; live cloud verification limited to 1 small PNG + 1 small PDF (`SUMMARY` + `QUESTION`) to respect Groq free-tier quotas.
