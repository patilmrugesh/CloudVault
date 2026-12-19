# CloudVault — Verified Resume Metrics & Descriptions

## 1. Verified Engineering Metrics Table

| Metric | Measured Value | Test Conditions | Measurement Method | Evidence Path | Resume Suitability | Interview Defensibility | Limitations |
|---|---|---|---|---|---|---|---|
| Streaming Download Throughput (50 MiB, local) | **221.56 MiB/s mean** (`228.33 MiB/s` median) | Local Docker (Apple M5, 10 CPUs, MinIO, `n=5`, 2 warm-ups, SHA-256 verified) | End-to-end client wall time `GET /api/files/download/{id}` | [file_transfer.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/file_transfer.csv) | High | High — explain `StreamingResponseBody` + 4-chunk window | Local loopback/MinIO, not internet-facing cloud |
| Streaming Download Throughput (100 MiB, local) | **276.70 MiB/s mean** (`280.96 MiB/s` median) | Local Docker, `n=3`, 50 chunks, SHA-256 verified | End-to-end client wall time | [file_transfer.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/file_transfer.csv) | Medium-High | High | Small sample (`n=3`), local loopback |
| Database Queries per Download | **2 core SQL queries** (`O(1)` up to 100 MiB / 50 chunks) | Isolated `1 MiB` (1 chunk) & `100 MiB` (50 chunks) downloads + `50 MiB` Range | PostgreSQL `log_statement='all'` DML count | [database_queries.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/database_queries.csv) | **Very High** | **Very High** — `ChunkLocationProjection` JOIN | Auth `users` lookup not triggered in cached/stateless runs or counted separately |
| 512 MiB Container Survival (3 Concurrent Users @ 50 MiB) | **405.1 MiB peak container RSS**, `148.67 MiB` peak heap, `0` Full GCs, `0` OOMs | `--memory=512m --cpus=0.5`, `-Xmx160m -XX:MaxMetaspaceSize=160m`, `100%` success | `docker stats` + `jstat -gc` polled every `0.35s` | [memory_usage.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/memory_usage.csv) | **Very High** | **Very High** — bounded 2-chunk window + `CallerRunsPolicy` | Local CPU throttle (`0.5` CPU) vs Render shared CPU |
| Concurrent Download Aggregate Throughput (5 users @ 10 MiB) | **258.16 MiB/s** (`100%` success, `0` errors) | Local Docker, 5 separate authorized accounts, `threading.Barrier` | Concurrent client wall time | [concurrency.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/concurrency.csv) | High | High | Local Docker, 5-user ceiling tested |
| Chunk Deduplication Savings (Duplicate / Partial) | **100% / 51.53% physical savings** on exact / 52%-overlap `50 MiB` workloads | Local MinIO (`du -sk`) + PostgreSQL `chunk_hashes` | Physical disk bytes & `chunk_hashes` delta | [deduplication.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/deduplication.csv) | High (with workload caveat) | High — must state savings depend on workload duplication | Workload-dependent; concurrent identical uploads retain safe orphan |
| Resumable Upload Recovery | **100% SHA-256 integrity, 0 bytes retransmitted** | `10 MiB` (5 chunks) interrupted after 2 chunks + duplicate retry | `GET /status` + `PUT /chunk` + SHA-256 verify | [resumable_uploads.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/resumable_uploads.csv) | High | High | Single-trial deterministic fault test |
| PostgreSQL FTS Retrieval Latency | **0.067 ms** (`EXPLAIN ANALYZE`) | Local PostgreSQL 16 GIN index (`websearch_to_tsquery` + `ts_rank_cd`) | `psql EXPLAIN ANALYZE` | [ai_performance.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/final/ai_performance.csv) | Medium | High | Small local corpus; external Groq latency is `1.09–2.89 s` |

---

## 2. Three Resume Descriptions (3 Bullets Each)

### Option 1: Performance-Focused
- Engineered a **bounded-window AES-256-GCM streaming download pipeline** in Java 25 / Spring Boot (`StreamingResponseBody` + `CompletableFuture` sliding window), achieving **221.56 MiB/s** mean local `50 MiB` download throughput (`276.70 MiB/s` at `100 MiB`) with `100%` SHA-256 integrity.
- Tuned JVM memory and bounded worker pools (`-Xmx160m`, `download-window-size=2`) to sustain **3 concurrent 50 MiB uploads and downloads within a 512 MiB container** (`405.1 MiB` peak RSS, `148.67 MiB` peak heap, `0` Full GCs, `0` OOMs).
- Eliminated chunk-lookup query scaling via a single ordered SQL JOIN projection (`ChunkLocationProjection`), serving `1 MiB`–`100 MiB` (`50`-chunk) downloads and chunk-aligned HTTP `206` Range requests with **2 core SQL statements**.

### Option 2: Backend & Distributed-Systems-Focused
- Built a **content-addressable 2 MiB chunked storage engine** with SHA-256 deduplication (`INSERT ... ON CONFLICT`, `PESSIMISTIC_WRITE` ordering, and generation-scoped object keys) plus **resumable chunked uploads** recovering from mid-transfer interruptions with **0 retransmitted bytes**.
- Designed a **bounded concurrent execution pipeline** using `ThreadPoolExecutor` (`CallerRunsPolicy` backpressure) and sliding-window prefetching, scaling to **258.16 MiB/s** aggregate local download throughput across **5 concurrent users** with zero errors.
- Implemented **privacy-enforced Document Intelligence** (PostgreSQL `TSVECTOR`/GIN lexical RAG in `0.067 ms` local query time, per-file Private Mode, explicit user consent, and regex/Luhn PII redaction before Groq inference).

### Option 3: Balanced — Recommended for PubMatic
- Architected **CloudVault**, an encrypted distributed-storage and Document Intelligence platform (Java 25, Spring Boot 4, React 19, PostgreSQL, S3/Backblaze B2), achieving **221.56 MiB/s** mean local `50 MiB` streaming download throughput (`258.16 MiB/s` aggregate across `5` concurrent users) with **2 core SQL queries** per download via `ChunkLocationProjection`.
- Hardened concurrency and memory predictability using **2 MiB AES-256-GCM chunks**, bounded `CompletableFuture` sliding windows, atomic PostgreSQL deduplication, and resumable transfers (**0 bytes retransmitted** on recovery), sustaining **3 concurrent 50 MiB users inside a 512 MiB container** (`405.1 MiB` peak RSS, `0` OOMs).
- Implemented **privacy-first PostgreSQL FTS RAG** (`0.067 ms` local GIN retrieval, `1.09–2.89 s` live Groq inference) with per-file Private Mode, backend-enforced consent, deterministic PII redaction, and chunk-aware HTTP `206` Range previews.
