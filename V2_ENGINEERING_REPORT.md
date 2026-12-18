# CloudVault V2 — Storage Correctness & Performance Engineering Report

**Date:** December 19, 2026  
**Scope:** V2 Storage Correctness, Bounded Memory, Streaming Downloads, Concurrency & Regression Testing (no V3 public deployment).

---

## 1. Source Identifiers

- **Backend Git (`cloudvault-backend/`):** Branch `master`, base commit `2c2bd6c7bc4d4d7117a42912e7a7146d1cfcd6a5` (pre-existing uncommitted changes in `pom.xml`, `AiService.java`, `RagIngestionService.java`, `RagService.java` preserved untouched).
- **Frontend Git (`cloudvault-frontend/`):** Branch `master`, base commit `dfb1132a8736a7c81882d5cf523005547405e459`.
- **JVM / Docker Baseline:** Eclipse Temurin `25-jdk-alpine` (`25.0.5.1`), Docker `29.4.3`, Docker Compose `v5.1.3`. Default unconstrained container flags: `UseContainerSupport=true`, `UseG1GC=true`, `InitialHeapSize=126 MiB`, `MaxHeapSize=1986 MiB`.

---

## 2. Task 0 — Baseline Validation & Clarifications

1. **Multipart 50 MiB Rejection Cause (Verified in Logs):**
   - Spring Boot `DataSize` parses `50MB` as binary (`50 * 1024 * 1024 = 52,428,800` bytes = 50 MiB).
   - A `50 MiB` (`52,428,800` B) file + `~150` B `multipart/form-data` boundary/headers exceeds `spring.servlet.multipart.max-request-size=50MB`, causing `MaxUploadSizeExceededException: Maximum upload size exceeded` and connection reset. Resumable upload (2 MiB chunks) is the intended path for ≥50 MiB files.
2. **Corrected Isolated Download-Only & SQL Baseline ([download_only_and_sql.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/baseline_corrected/download_only_and_sql.json)):**
   - Original V1 `summary.json` mixed upload + download container memory in the same `ResourceMonitor` window.
   - Restarting the container to idle (`~339–354 MiB`) and measuring **download-only** on unmodified V1 showed:
     - **10 MiB (5 chunks):** `11` Hibernate SQL statements, `237.6 ms` (`42.091 MiB/s`), peak heap `139.14 MiB`, peak container memory `369.3 MiB`.
     - **50 MiB (25 chunks):** `51` Hibernate SQL statements (`1 + 25×2`), `911.4 ms` (`54.861 MiB/s`), peak heap **`352.83 MiB`**, peak container memory **`585.0 MiB`**.
3. **V2 Unconstrained Smoke Test Note:**
   - During the `benchmarks/run_baseline.py` V2 run, the fixed-string `"CloudVault V1 smoke test payload..."` hit a pre-existing stale `chunk_hashes` row whose MinIO object was absent from an earlier pre-V2 state (`NoSuchKey`). Timestamped smoke payloads in the subsequent `v2_512m` run passed 100% (`200` on upload, list, download, share download, share revoke, `403` post-revoke, `200` on delete-after-share).

---

## 3. Before / After Performance Comparison (Unconstrained Docker)

Raw data:
- V1 Original: [benchmarks/results/baseline/raw_trials.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/results/baseline/raw_trials.csv) & [summary.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/baseline/summary.json)
- V2 Optimized: [benchmarks/results/v2/raw_trials.csv](file:///Volumes/study/Projects/cloudvault/benchmarks/results/v2/raw_trials.csv) & [summary.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/v2/summary.json)

### 3.1 Isolated Download-Only & SQL Query Count

| Metric | V1 (10 MiB) | V2 (10 MiB) | V1 (50 MiB) | V2 (50 MiB) | Delta (50 MiB) |
|---|---:|---:|---:|---:|---|
| **Hibernate SQL Statements** | 11 | **2** | 51 | **2** | **-96.1%** |
| **Download Latency (ms)** | 237.6 | **183.5** | 911.4 | **627.5** | **-31.1%** |
| **Download Throughput (MiB/s)** | 42.09 | **54.50** | 54.86 | **79.68** | **+45.2%** |
| **Peak JVM Heap (MiB)** | 139.14 | **99.22** | 352.83 | **124.10** | **-64.8%** |
| **Peak Container Mem (MiB)** | 369.3 | **365.5** | 585.0 | **416.9** | **-168.1 MiB** |
| **SHA-256 Integrity** | 100% | 100% | 100% | 100% | Preserved |

### 3.2 Full Workload Comparison (Median / Mean / Min–Max)

*(Note: P99 is omitted for 5- and 10-trial samples; min, median, mean, and max are reported.)*

| Workload (Resumable Unique) | V1 DL Mean (MiB/s) | V2 DL Mean (MiB/s) | V1 DL Median [Min–Max] (ms) | V2 DL Median [Min–Max] (ms) | V1 Peak Heap / Cont (MiB) | V2 Peak Heap / Cont (MiB) |
|---|---:|---:|---|---|---|---:|
| `1 MiB` (1u, n=10) | 60.53 | **108.21** (+78.8%) | 16.8 [13.3–21.5] | **9.1** [8.1–10.9] | 199.15 / 661.0 | 194.49 / 614.2 |
| `1 MiB` (3u, n=30) | 45.18 | **76.67** (+69.7%) | 23.4 [14.2–31.6] | **13.7** [8.5–18.2] | 240.36 / 665.3 | 143.68 / 508.8 |
| `10 MiB` (1u, n=10) | 85.64 | **213.37** (+149.2%) | 106.2 [89.1–231.9] | **42.4** [40.3–91.5] | 247.76 / 690.7 | 211.35 / 523.3 |
| `10 MiB` (3u, n=30) | 59.96 | **92.95** (+55.0%) | 162.2 [102.1–898.9] | **107.5** [76.9–200.1] | 462.72 / 732.7 | 226.27 / 629.5 |
| `50 MiB` (1u, n=5) | 106.48 | **180.81** (+69.8%) | 525.1 [365.6–601.0] | **272.8** [245.1–317.3] | 468.66 / 868.0 | **246.25 / 557.8** |
| `50 MiB` (3u, n=15) | 55.23 | **98.61** (+78.5%) | 1006.2 [519.0–1555.3] | **482.5** [345.8–1246.0] | 591.55 / 1037.31 | **411.40 / 757.5** |

- **Dedup 10 MiB (V2):** Unique upload `179.1 ms` (`55.85 MiB/s`), duplicate upload `92.8 ms` (`107.81 MiB/s`), `0` new `chunk_hashes` rows on duplicate (**100% storage saved**), `chunk_hashes` returned `2 -> 7 -> 7 -> 2` after cleanup.
- **Interrupted Recovery 10 MiB (V2):** Resumed from `[0, 1]` -> `[2, 3, 4]` + commit in `103.9 ms`, SHA-256 verified.

---

## 4. Docker 512 MiB Container Memory-Limit Test ([results_512m.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/v2_512m/results_512m.json))

1. **Attempt 1 (`-XX:MaxRAMPercentage=65.0`, ~332 MiB heap):** **FAILED (OOMKilled)** during `10 MiB` 1u (`489.5 MiB` container RSS). Spring Boot 4 + Hibernate + Spring AI + Metaspace + native buffers (~340 MiB base RSS) + >130 MiB heap exceeded `512 MiB`.
2. **Attempt 2 (`-Xmx192m -Xms128m -XX:MaxMetaspaceSize=112m -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError`):** **PASSED 100% (`OOMKilled=false`, `Running=true`, 0 errors across all workloads):**

| 512 MiB Workload | Trials | Errors | Upload Mean (MiB/s) | Download Mean (MiB/s) | Peak Heap (MiB) | Peak Container Mem (MiB) | SHA-256 |
|---|---:|---:|---:|---:|---:|---:|---|
| Smoke Test (incl. delete-after-share) | 1 | 0 | — | — | — | — | 100% |
| `10 MiB` (1u) | 10 | 0 | 26.12 | 89.26 | 172.34 | 434.9 | 100% |
| `10 MiB` (3u) | 30 | 0 | 16.72 | 60.12 | 178.50 | 460.6 | 100% |
| `50 MiB` (1u) | 5 | 0 | 37.13 | **128.95** | 160.08 | 473.6 | 100% |
| `50 MiB` (3u) | 15 | 0 | 15.12 | **89.88** | **188.39** | **470.0** | 100% |

---

## 5. Regression Test Results (`./mvnw test`)

All **10 tests** passed (`Failures: 0, Errors: 0, Skipped: 0`) against real PostgreSQL 16 and real MinIO (with `deepSeekChatModel` mocked):
- [CloudvaultApplicationTests.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/test/java/com/cloudvault/CloudvaultApplicationTests.java): Context loads (`1/1`).
- [EncryptionServiceTest.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/test/java/com/cloudvault/service/EncryptionServiceTest.java): Round-trip unique IV, wrong-key rejection, **AES-GCM ciphertext/tag corruption rejection (`AEADBadTagException`)** (`3/3`).
- [RagServiceTest.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/test/java/com/cloudvault/service/RagServiceTest.java): Mocked `ChatModel` streaming (`1/1`).
- [DeduplicationRollbackTest.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/test/java/com/cloudvault/service/DeduplicationRollbackTest.java): Simulated MinIO failure rolls back `ChunkHash` & `FileChunkMap` cleanly (`1/1`).
- [StorageIntegrationTest.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/test/java/com/cloudvault/service/StorageIntegrationTest.java) *(real Postgres + real MinIO)*: Repeated identical chunks, 4-thread concurrent duplicate uploads, concurrent resumable chunks + idempotent retry + conflicting chunk `ChunkConflictException` + invalid index/size + recovery + incomplete visibility, delete-one-of-two shared files, delete-after-share, and unauthorized access (`4/4`).

Frontend: `npm run lint` (0 errors) and `npm run build` (`vite build` 0 errors) both passed.

---

## 6. Changed Files & Architectural Justification

- **Streaming Downloads & Bounded Concurrency:** [FileService.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/service/FileService.java), [FileController.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/controller/FileController.java), [ShareController.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/controller/ShareController.java), [SecurityConfig.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/config/SecurityConfig.java).
  - Replaced `byte[][]` + `ByteArrayOutputStream` with `StreamingResponseBody` + a 4-chunk (`8 MiB`) bounded sliding window on separate `uploadExecutor` / `downloadExecutor` pools (`CallerRunsPolicy` + `Semaphore` upload backpressure).
  - DB metadata + `ChunkLocationProjection` JOIN query execute *before* streaming begins; no DB connection is held open during network streaming.
  - **Error-after-headers-committed behavior:** Each chunk is AES-GCM authenticated *before* `outputStream.write`. If a storage or decryption error occurs mid-stream after HTTP 200 headers are sent, `StreamingResponseBody` throws `IOException`, causing Tomcat to abort/reset the stream so the client receives a truncated/failed transfer rather than silent corrupt plaintext.
- **SQL & Deduplication Correctness:** [FileChunkMapRepository.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/repository/FileChunkMapRepository.java), [ChunkHashRepository.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/repository/ChunkHashRepository.java), [DeduplicationService.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/service/DeduplicationService.java).
  - Single JOIN projection (`findOrderedChunkLocations`) eliminates $2N+1$ queries.
  - PostgreSQL atomic `UPDATE` + `INSERT ... ON CONFLICT DO UPDATE` handles concurrent duplicate chunks across threads/instances.
  - Sorted-hash `PESSIMISTIC_WRITE` locking + `TransactionSynchronization.afterCommit()` MinIO deletion prevents deleting still-referenced objects (preferring safe orphan retention on storage delete failure).
- **Resumable Upload & Functional Fixes:** [UploadSessionRepository.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/repository/UploadSessionRepository.java), [UploadSession.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/model/UploadSession.java), [ResumableUploadService.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/service/ResumableUploadService.java), [ResumableUploadController.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/controller/ResumableUploadController.java), [ShareTokenRepository.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/repository/ShareTokenRepository.java), [FileRepository.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/repository/FileRepository.java), [FileMetadata.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/model/FileMetadata.java).

---

## 7. Remaining Risks & Blockers (Before V3 Cloud Deployment)

1. **512 MiB Container JVM Tuning Required in Cloud:** Cloud deployment (e.g., Render Free 512 MiB) **must** set `JAVA_TOOL_OPTIONS="-Xmx192m -Xms128m -XX:MaxMetaspaceSize=112m -XX:+UseG1GC"` (default ergonomic heap sizing OOMKills at 512 MiB).
2. **Pre-V3 Security & Cloud Config Still Pending (Deferred to V3):** `/api/ai/**` and `/api/rag/test` remain `permitAll()` in `SecurityConfig`; `@EnableScheduling` is not yet added; `RagService` `plainto_tsquery` summary bug, `application-cloud.properties` (Neon + R2), and `VITE_API_BASE_URL` are not yet applied.

---

## 8. Exact Reproduction Commands & Proposed Git Commits

```bash
# Tests & Lint
cd cloudvault-backend && ./mvnw test
cd ../cloudvault-frontend && npm run lint && npm run build

# Unconstrained V2 Benchmark
docker compose up -d --build postgres minio backend
python3 benchmarks/run_baseline.py --base-url http://localhost:8080 --out-dir benchmarks/results/v2 --warmups 3 --trials 10 --trials-50m 5 --container cloudvault-backend-1
```

**Proposed Git Commits (in `cloudvault-backend`):**
1. `perf(storage): add streaming downloads, bounded executors, and JOIN chunk projection`
2. `fix(dedup,upload): atomic Postgres dedup upsert, pessimistic resumable locking, and delete-after-share FK fix`
3. `test(storage): add AES-GCM corruption, rollback, and real Postgres/MinIO concurrency integration tests`
