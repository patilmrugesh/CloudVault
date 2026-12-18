# CloudVault — V1 Reproducible Local Baseline Report

**Date:** December 19, 2026  
**Scope:** V1 Baseline Only (pre-optimization). Architecture, APIs, and stack preserved. No V2 optimizations applied.

---

## 1. Environment & Version Baseline

| Item | Value |
|---|---|
| **Root Workspace** | `/Volumes/study/Projects/cloudvault` (not a Git repo; subprojects are independent Git repos) |
| **Backend Git** | Branch `master`, commit `2c2bd6c7bc4d4d7117a42912e7a7146d1cfcd6a5` (preserved pre-existing modifications in `pom.xml`, `AiService.java`, `RagIngestionService.java`, `RagService.java`) |
| **Frontend Git** | Branch `master`, commit `dfb1132a8736a7c81882d5cf523005547405e459` |
| **Host Java** | OpenJDK `25.0.2` (2026-01-20, Homebrew 64-Bit Server VM) |
| **Container Java** | Eclipse Temurin `25-jdk-alpine` (`25.0.5.1`) |
| **Docker / Compose** | Docker `29.4.3` (build `055a478`), Docker Compose `v5.1.3` |
| **Hardware** | `Darwin Mrugeshs-MacBook-Air.local` `arm64`, **Apple M5**, **10 cores**, **16 GiB RAM** (`17179869184` bytes) |
| **Benchmark Client** | Python 3 stdlib (`benchmarks/run_baseline.py`; `k6` not installed) |

---

## 2. Audit Verification Against Source

### Confirmed Findings
- **No Redis, Ollama, or PGVector active:** Confirmed in [pom.xml](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/pom.xml#L105-L125) and [application.properties](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/resources/application.properties#L34-L82). Active AI/RAG uses DeepSeek + PostgreSQL `TSVECTOR` GIN FTS.
- **2× Heap Buffering on Download:** Confirmed in [FileService.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/service/FileService.java#L181-L220). Empirically validated during V1 benchmarks: 50 MiB × 3 concurrent users pushed container memory to **1,037.31 MiB** and JVM heap to **591.55 MiB** (would OOM on Render's 512 MiB container).
- **Direct Multipart 50 MiB Rejection:** Confirmed `spring.servlet.multipart.max-file-size=50MB` (`50,000,000` bytes) rejects `50 MiB` (`52,428,800` bytes) with connection reset/broken pipe (20/20 failures across 1u and 3u).
- **Hardcoded Secrets & Broken Compose Networking:** Confirmed and fixed in V1 (`JwtUtils.java`, `application.properties`, `docker-compose.yml`, `.env`, `.env.example`).

### Incorrect / Clarified Findings
- **Git Repo Structure:** Earlier root-level `git status` failed because `/Volumes/study/Projects/cloudvault` is not a Git repository; instead, `cloudvault-backend` and `cloudvault-frontend` each contain their own `.git` repositories.

### Additional Issues Discovered During V1 Execution
1. **`DELETE /api/files/{id}` Returns HTTP 500 After Share Link Creation (Confirmed in Smoke Test):**
   - Creating a share link inserts a row in `share_tokens` with FK `file_id -> file_metadata(id)`. `FileService.deleteFile` deletes `fileRepository.delete(metadata)` without purging `share_tokens` first, triggering a PostgreSQL FK constraint violation (`500`).
2. **Existing `file_metadata` Schema Migration Failure Under `ddl-auto=update`:**
   - Existing `cloudvault_postgres_data` volume had rows in `file_metadata` without `ai_index_status`. Hibernate's `ALTER TABLE file_metadata ADD COLUMN ai_index_status VARCHAR(255) NOT NULL` failed at startup (`contains null values`), causing all uploads to fail with `500` until resolved non-destructively with `ALTER TABLE file_metadata ADD COLUMN IF NOT EXISTS ai_index_status VARCHAR(255) NOT NULL DEFAULT 'NOT_INDEXED'`.

---

## 3. Test, Lint & Build Results

| Check | Command | Result |
|---|---|---|
| **Backend Tests** | `cd cloudvault-backend && ./mvnw test` | **PASS** (`Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`) — `CloudvaultApplicationTests` (mocked `deepSeekChatModel` & `MinioService`), `EncryptionServiceTest` (2 tests), `RagServiceTest` (1 test, mocked `ChatModel`) |
| **Frontend Lint** | `cd cloudvault-frontend && npm run lint` | **PASS** (0 errors, 0 warnings) |
| **Frontend Build** | `cd cloudvault-frontend && npm run build` | **PASS** (`tsc -b && vite build` in 594ms; 645.55 kB bundle warning) |
| **Docker Compose** | `docker compose up -d --build backend` | **PASS** (`postgres` healthy, `minio` running, `cloudvault-backend-1` started in 4.1s, `MinioService initialised`) |
| **API Smoke Test** | `benchmarks/run_baseline.py` | **PARTIAL** — Upload (`200`), List (`200`), Download + SHA-256 (`200`), Share Create (`200`), Share Download (`200`), Share Revoke (`200`), Post-Revoke Access (`403`) all **PASS**; `DELETE /api/files/{id}` after share returned **`500`** (FK constraint bug above). |

---

## 4. V1 Baseline Benchmark Results (Local Docker Compose)

Raw artifacts saved at:
- [raw_trials.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/results/baseline/raw_trials.csv)
- [summary.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/baseline/summary.json)

### 4.1 Direct Multipart Upload (`POST /api/files/upload`) & Download (`GET /api/files/download/{id}`)

| Workload | Trials (Measured) | Errors | Upload Mean (MiB/s) | Upload P50 / P95 / P99 (ms) | Download Mean (MiB/s) | Download P50 / P95 / P99 (ms) | Peak Heap (MiB) | Peak Container Mem (MiB) | SHA-256 Match |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `1 MiB` (1 user) | 10 | 0 | 16.432 | 54.5 / 95.1 / 100.7 | 25.960 | 36.0 / 55.0 / 57.5 | 63.96 | 387.60 | 100% |
| `1 MiB` (3 users) | 30 | 0 | 17.000 | 56.6 / 82.3 / 84.1 | 23.184 | 43.9 / 72.2 / 78.3 | 57.40 | 505.50 | 100% |
| `10 MiB` (1 user) | 10 | 0 | 41.364 | 251.8 / 599.6 / 788.1 | 61.650 | 159.5 / 243.6 / 262.8 | 222.69 | 551.70 | 100% |
| `10 MiB` (3 users) | 30 | 0 | 29.569 | 358.9 / 670.3 / 886.4 | 53.854 | 203.8 / 316.9 / 327.5 | 202.93 | 613.20 | 100% |
| `50 MiB` (1 user) | 5 | **5** | — | — | — | — | 157.99 | 625.20 | N/A (`BrokenPipeError`) |
| `50 MiB` (3 users) | 15 | **15** | — | — | — | — | 180.99 | 642.40 | N/A (`BrokenPipeError` / `ConnectionResetError`) |

### 4.2 Resumable Chunked Upload (2 MiB Chunks) & Download

| Workload | Trials (Measured) | Errors | Upload Mean (MiB/s) | Upload P50 / P95 / P99 (ms) | Download Mean (MiB/s) | Download P50 / P95 / P99 (ms) | Peak Heap (MiB) | Peak Container Mem (MiB) | SHA-256 Match |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `1 MiB` (1 user) | 10 | 0 | 22.839 | 44.4 / 64.9 / 75.1 | 60.528 | 16.8 / 21.3 / 21.5 | 199.15 | 661.00 | 100% |
| `1 MiB` (3 users) | 30 | 0 | 17.009 | 57.6 / 107.6 / 112.8 | 45.176 | 23.4 / 29.7 / 31.1 | 240.36 | 665.30 | 100% |
| `10 MiB` (1 user) | 10 | 0 | 32.950 | 290.0 / 414.4 / 430.6 | 85.641 | 106.2 / 207.5 / 227.0 | 247.76 | 690.70 | 100% |
| `10 MiB` (3 users) | 30 | 0 | 20.121 | 492.2 / 661.6 / 1118.7 | 59.961 | 162.2 / 364.9 / 763.7 | 462.72 | 732.70 | 100% |
| `50 MiB` (1 user) | 5 | 0 | **50.297** | 965.9 / 1259.4 / 1312.7 | **106.484** | 525.1 / 587.7 / 598.3 | **468.66** | **868.00** | 100% |
| `50 MiB` (3 users) | 15 | 0 | 22.426 | 2182.7 / 3943.4 / 4039.4 | 55.230 | 1006.2 / 1457.9 / 1535.8 | **591.55** | **1037.31** | 100% |

### 4.3 Deduplication-Hit & Interrupted Upload Recovery (10 MiB, 5 × 2 MiB Chunks)

- **Unique Upload (1st copy):** `439.147 ms` (`22.771 MiB/s`), created `5` new `chunk_hashes` rows (`2 -> 7`).
- **Duplicate Upload (2nd copy, 100% dedup hit):** `252.616 ms` (`39.586 MiB/s`, **1.74× faster**), created **`0` new `chunk_hashes` rows** (**100.0% storage saved on duplicate**).
- **Cleanup GC:** Deleting both files returned `chunk_hashes` count from `7` back to `2`.
- **Interrupted Upload Recovery:** Uploaded chunks `[0, 1]`, queried `/status` (returned `[0, 1]`), resumed chunks `[2, 3, 4]` + `/commit` in `290.448 ms`, downloaded and verified **SHA-256 match = `true`**.

---

## 5. Changed & Added Files

- **Modified:**
  - [docker-compose.yml](file:///Volumes/study/Projects/cloudvault/docker-compose.yml) (internal `postgres:5432` & `http://minio:9000` networking, `healthcheck`, `env_file`, volumes preserved)
  - [application.properties](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/resources/application.properties) (externalized DB, MinIO, JWT, dedup key via `.env`/env vars)
  - [JwtUtils.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/security/JwtUtils.java) (injected `${app.jwt.secret}`)
  - [CloudvaultApplicationTests.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/test/java/com/cloudvault/CloudvaultApplicationTests.java) (`@ActiveProfiles("test")` + `@MockitoBean` for `deepSeekChatModel` & `MinioService`)
  - [DocumentAiModal.tsx](file:///Volumes/study/Projects/cloudvault/cloudvault-frontend/src/components/DocumentAiModal.tsx) (minimal `setTimeout` wrapper for ESLint `set-state-in-effect`)
  - [cloudvault-backend/.gitignore](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/.gitignore) & [cloudvault-frontend/.gitignore](file:///Volumes/study/Projects/cloudvault/cloudvault-frontend/.gitignore)
- **Added:**
  - [.gitignore](file:///Volumes/study/Projects/cloudvault/.gitignore), [.env.example](file:///Volumes/study/Projects/cloudvault/.env.example), [.env](file:///Volumes/study/Projects/cloudvault/.env) *(gitignored)*
  - [application-test.properties](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/test/resources/application-test.properties)
  - [EncryptionServiceTest.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/test/java/com/cloudvault/service/EncryptionServiceTest.java), [RagServiceTest.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/test/java/com/cloudvault/service/RagServiceTest.java)
  - [benchmarks/run_baseline.py](file:///Volumes/study/Projects/cloudvault/benchmarks/run_baseline.py), [benchmarks/README.md](file:///Volumes/study/Projects/cloudvault/benchmarks/README.md)
  - `benchmarks/results/baseline/raw_trials.csv` & `benchmarks/results/baseline/summary.json` *(gitignored)*

---

## 6. Exact Reproduction Commands

```bash
# 1. Start local stack (preserving existing volumes)
docker compose up -d --build postgres minio backend

# 2. Run backend tests (LLM-independent)
cd cloudvault-backend && ./mvnw test

# 3. Run frontend lint & build
cd ../cloudvault-frontend && npm run lint && npm run build

# 4. Run V1 baseline benchmarks
cd .. && python3 benchmarks/run_baseline.py \
  --base-url http://localhost:8080 \
  --out-dir benchmarks/results/baseline \
  --warmups 3 --trials 10 --trials-50m 5 \
  --container cloudvault-backend-1
```

---

## 7. Blockers & Recommendations for V2

1. **Memory OOM Blocker for Render (512 MiB):** 50 MiB × 3 concurrent downloads used **1,037.31 MiB** container memory / **591.55 MiB** JVM heap. V2 must stream downloads (`StreamingResponseBody` + sequential/bounded chunk assembly) instead of `byte[][]` + `ByteArrayOutputStream`.
2. **Delete-After-Share Bug (`500`):** `FileService.deleteFile` must delete `ShareToken` rows before deleting `FileMetadata`.
3. **50 MiB Multipart Limit:** `50MB` (`50,000,000` B) rejects `50 MiB` (`52,428,800` B); either raise to `55MB`/`64MB` or route >10 MiB uploads exclusively through resumable upload.
4. **RAG Summary/Notes Bug & Security Hardening:** Fix `RagService` `plainto_tsquery` AND-semantics, lock down `/api/ai/**` and `/api/rag/test`, add `@EnableScheduling`, and add `application-cloud.properties` + `VITE_API_BASE_URL`.
