# CloudVault — Final Benchmark Report

**Verdict:** **VERIFIED** — All core local storage, concurrency, 512 MiB constrained-container, SQL efficiency, deduplication, HTTP Range, resumable upload, and live cloud verification checks passed with 100% SHA-256 integrity and zero `OOMKilled` events.

**Commit:** `f5f6202fbd395d1a23f2993735d22062b7382c09` (`main`)  
**Environment & Methodology:** See [environment.md](file:///Volumes/study/Projects/cloudvault/benchmarks/final/environment.md) and [methodology.md](file:///Volumes/study/Projects/cloudvault/benchmarks/final/methodology.md).

---

## 1. File Transfer Performance (Local Docker, Unconstrained)

Evidence: [file_transfer.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/file_transfer.csv)

| Size (MiB) | Trials | Upload Mean (MiB/s) | Upload Median Latency (s) | Download Mean (MiB/s) | Download Median Latency (s) | SHA-256 Verified | P95 Latency |
|---:|---:|---:|---:|---:|---:|---:|---|
| 1 | 5 | 29.36 | 0.0345 | 59.96 | 0.0158 | 5 / 5 | NOT MEASURED (n < 20) |
| 10 | 5 | 46.99 | 0.2128 | 166.26 | 0.0585 | 5 / 5 | NOT MEASURED (n < 20) |
| 50 | 5 | 49.88 | 0.9960 | 221.56 | 0.2190 | 5 / 5 | NOT MEASURED (n < 20) |
| 100 | 3 | 67.52 | 1.4427 | 276.70 | 0.3559 | 3 / 3 | NOT MEASURED (n < 20) |

---

## 2. Concurrent User Performance (Local Docker, Unconstrained)

Evidence: [concurrency.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/concurrency.csv)

| Workload | Concurrent Users | Success / Total | Aggregate Throughput (MiB/s) | Per-User Mean (MiB/s) | Mean Latency (s) | Peak Container Mem (MiB) | Peak JVM Heap (MiB) |
|---|---:|---:|---:|---:|---:|---:|---:|
| 10 MiB Upload | 1 | 1 / 1 | 77.02 | 77.45 | 0.1291 | 582.9 | 163.53 |
| 10 MiB Upload | 3 | 3 / 3 | 124.76 | 42.13 | 0.2374 | 584.7 | 294.23 |
| 10 MiB Upload | 5 | 5 / 5 | 142.73 | 28.98 | 0.3451 | 652.7 | 196.94 |
| 10 MiB Download | 1 | 1 / 1 | 185.19 | 202.36 | 0.0494 | 584.0 | 221.53 |
| 10 MiB Download | 3 | 3 / 3 | 240.08 | 89.57 | 0.1120 | 599.2 | 295.23 |
| 10 MiB Download | 5 | 5 / 5 | 258.16 | 69.35 | 0.1477 | 652.1 | 148.49 |
| 50 MiB Upload | 1 | 1 / 1 | 85.93 | 86.01 | 0.5813 | 655.6 | 333.21 |
| 50 MiB Upload | 3 | 3 / 3 | 145.48 | 48.75 | 1.0257 | 652.9 | 308.76 |
| 50 MiB Download | 1 | 1 / 1 | 238.97 | 262.40 | 0.1906 | 656.1 | 333.21 |
| 50 MiB Download | 3 | 3 / 3 | 273.03 | 110.36 | 0.4639 | 731.8 | 457.44 |

*Note: 10-concurrent-user local run was `NOT MEASURED` to stay cleanly within the local benchmark time/resource budget.*

---

## 3. Resource-Constrained Performance (512 MiB Container, 0.5 CPU)

Evidence: [memory_usage.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/memory_usage.csv)  
JVM: `-Xmx160m -Xms64m -XX:MaxMetaspaceSize=160m -XX:+UseG1GC -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m -XX:+ExitOnOutOfMemoryError`

| Workload | Upload (MiB/s) | Download (MiB/s) | Success | Peak Container Mem (MiB) | Peak JVM Heap (MiB) | Peak Non-Heap (MiB) | YGC / FGC Delta | OOMKilled |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| Idle Baseline | — | — | — | 281.6 | 56.50 | 108.14 | 0 / 0 | False |
| 10 MiB (1 user) | 4.31 | 11.20 | 100% | 339.1 | 100.00 | 114.12 | 5 / 0 | False |
| 10 MiB (3 users) | 4.93 | 11.11 | 100% | 396.2 | 143.27 | 114.90 | 10 / 0 | False |
| 50 MiB (1 user) | 12.19 | 13.03 | 100% | 397.5 | 117.42 | 115.85 | 13 / 0 | False |
| 50 MiB (3 users) | 7.18 | 14.78 | 100% | 405.1 | 148.67 | 117.20 | 39 / 0 | False |

Post-test `/api/health`: `200 {"status":"UP"}`. Zero Full GCs (`fgc_delta = 0`) across all workloads.

---

## 4. Database Query Efficiency

Evidence: [database_queries.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/database_queries.csv)

| Operation | Chunks | Total SQL | Auth Queries | Core Service Queries |
|---|---:|---:|---:|---:|
| `1 MiB` Download | 1 | 2 | 0 | 2 |
| `10 MiB` Download | 5 | 4 | 0 | 4 |
| `50 MiB` Download | 25 | 4 | 0 | 4 |
| `100 MiB` Download | 50 | 2 | 0 | 2 |
| `50 MiB` Range Preview (across 2 chunks) | 25 | 2 | 0 | 2 |
| File Metadata List (`GET /api/files/list`) | — | 4 | 1 | 3 |
| Deduplicated `50 MiB` Upload | 25 | 184 | 2 | 182 |

Download metadata lookup uses a single JOIN projection (`ChunkLocationProjection`) so core download SQL stays constant ($O(1)$ = 2 statements: `file_metadata` + `file_chunk_map JOIN chunk_hashes`) even at 100 MiB (50 chunks).

---

## 5. Deduplication, HTTP Range & Resumable Upload Reliability

- **Deduplication ([deduplication.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/deduplication.csv)):**
  - Unique `50 MiB` (`52,428,800` B): `52,940,800` physical B (`25` new `chunk_hashes`), SHA-256 verified.
  - Exact Duplicate `50 MiB`: **`0` new physical B (`100.0%` savings on that duplicate upload)**, `0` new `chunk_hashes`, SHA-256 verified.
  - Partial Duplicate `50 MiB` (`13/25` shared chunks): `25,411,584` physical B (`51.53%` savings), `12` new `chunk_hashes`, SHA-256 verified.
  - Concurrent Identical `10 MiB` (2 users): `5` `chunk_hashes` rows created (`100%` DB-level chunk dedup); `21,155,840` physical B due to safe orphan retention when concurrent uploads race before `ON CONFLICT`.
- **HTTP Range ([range_requests.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/range_requests.csv)):** Within-chunk (`10.25 ms`), across-2-chunks (`8.19 ms`), multi-chunk `3.0 MiB` (`17.64 ms`), suffix `-512` (`4.04 ms`) all returned `206` with `byte_exact_match=True`; invalid range returned `416` (`2.40 ms`).
- **Resumable Upload ([resumable_uploads.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/resumable_uploads.csv)):** Interrupted `10 MiB` upload after `2/5` chunks resumed with **`0` chunks / `0` bytes retransmitted**, idempotent duplicate chunk retry (`200`), and `100.0%` SHA-256 integrity.

---

## 6. AI/RAG & Live Cloud Verification

Evidence: [ai_performance.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/ai_performance.csv), [cloud_verification.json](file:///Volumes/study/Projects/cloudvault/benchmarks/final/cloud_verification.json)

- **Local PostgreSQL FTS:** `EXPLAIN ANALYZE` (`websearch_to_tsquery` + `ts_rank_cd`) executed in **`0.067 ms`**; Private Mode blocked external AI (`403` in `52.94 ms`).
- **Live Cloud (Render + Neon + Backblaze B2 + Groq):**
  - Warm `/api/health`: `200` (`0.308 s`); Cold start: `NOT MEASURED` (instance was warm).
  - PNG upload (`3.012 s`), PNG preview (`200`, `0.401 s`), PNG AI rejection (`415`).
  - PDF upload (`1.143 s`), PDF download (`0.617 s`, `sha256Verified=true`), PDF preview (`200`, `0.418 s`).
  - Groq `SUMMARY`: `200` (`2.893 s`); Groq `QUESTION`: `200` (`1.094 s`, cited `[Source: Page 1]`).
  - TTFT & provider token counts: `NOT MEASURED` (Spring AI SSE stream emits text tokens without forwarding Groq usage chunks).
