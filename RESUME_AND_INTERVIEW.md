# CloudVault — Resume & Interview Evidence (PubMatic)

## Resume Bullets (Evidence-Backed)

- **Engineered a bounded-memory, AES-256-GCM encrypted distributed file storage engine in Java 25 / Spring Boot 4**, replacing whole-file heap buffering with `StreamingResponseBody` + a 4-chunk (`8 MiB`) sliding window and a single JOIN chunk projection—cutting 50 MiB download SQL queries by **96.1%** (`51 → 2`), peak JVM heap by **64.8%** (`352.83 → 124.10 MiB`), and boosting isolated local download throughput by **45.2%** (`54.86 → 79.68 MiB/s`; `213.37 MiB/s` for 10 MiB local resumable downloads), surviving strict 512 MiB container limits.
- **Built concurrent SHA-256 chunk deduplication, resumable uploads, and streaming Document AI** using atomic PostgreSQL `ON CONFLICT` upserts, generation-specific S3/Backblaze B2 object keys (`dedup/<sha256>/<uuid>`), pessimistic session locking, Apache PDFBox, PostgreSQL `TSVECTOR` GIN full-text search, and Spring AI (Groq) SSE streaming, verified by **14 passing unit and PostgreSQL/MinIO integration tests** and live deployment on Render, Neon, Backblaze B2, and Cloudflare Pages.

---

## Verified Tech Stack

- **Backend:** Java 25, Spring Boot 4.0.6, Spring Security (stateless JWT), Spring Data JPA / Hibernate 7, JDBC, Project Reactor (`Flux<String>` SSE), Apache PDFBox 3.0.6, MinIO Java SDK 8.5.7, Spring AI 2.0.1 (`spring-ai-starter-model-openai`).
- **Frontend:** React 19, TypeScript, Vite 8, Tailwind CSS 4, Axios.
- **Cloud Infrastructure ($0/mo Free Tier):** Cloudflare Pages (frontend), Render Docker Web Service (512 MiB RAM, 0.1 CPU), Neon PostgreSQL (1 GB), Backblaze B2 (10 GB private S3-compatible bucket), Groq API.

---

## Verified Performance & Deployment Status

*(All throughput and heap reductions below are **local** Docker Desktop measurements on Apple M5, 10 cores, 16 GiB RAM—clearly distinct from public internet cloud latency.)*

- **SQL Query Reduction (Local 50 MiB Download):** `51` → `2` queries (**-96.1%**)
- **Peak JVM Heap (Local 50 MiB Download-Only):** `352.83 MiB` → `124.10 MiB` (**-64.8%**)
- **Isolated Download Throughput (Local 50 MiB):** `54.86 MiB/s` → `79.68 MiB/s` (**+45.2%**)
- **Resumable 10 MiB Local Download Mean (1u):** `213.37 MiB/s`
- **Backend Test Suite (V3):** **14/14 passing** (unit + real PostgreSQL & MinIO concurrency/race tests)
- **Live Cloud Status:** Deployed at `https://cloudvault-mrugesh.pages.dev` and `https://cloudvault-backend-7yrd.onrender.com`. Cloud `1 MiB` (`0.918 MiB/s` DL) and `10 MiB` (`3.326 MiB/s` DL) transfers, PDF upload/download SHA-256, dedup, share, delete-after-share, cross-user `403`, and post-AI `/api/health` (`200 UP`) all verified live.

---

## 60-Second Project Explanation

> "CloudVault is a secure, deduplicated file storage and document intelligence platform I built with Java 25, Spring Boot 4, React, PostgreSQL, and S3-compatible object storage. When a user uploads a file, it's split into 2 MiB chunks, hashed with SHA-256 for content-addressable deduplication, encrypted with AES-256-GCM using a fresh 96-bit IV per chunk, and stored in Backblaze B2 or MinIO.
>
> During my performance audit, I found two major bottlenecks: downloads were materializing the entire file twice in JVM heap (`591 MiB` under 3 concurrent 50 MiB users) and executing $2N+1$ SQL queries (`51` queries for 50 MiB). I refactored downloads to `StreamingResponseBody` with a bounded 4-chunk sliding window and a single JOIN projection—cutting SQL queries by 96.1% and peak download heap by 64.8%, allowing the service to run reliably inside Render's 512 MiB container limit. I also fixed a subtle `afterCommit` object-deletion race using generation-specific S3 keys (`dedup/<hash>/<uuid>`) and atomic PostgreSQL `ON CONFLICT` upserts, and integrated Groq-powered SSE document Q&A backed by PostgreSQL `TSVECTOR` full-text search."

---

## 10 Technical Interview Questions & Answers

1. **Why did you switch downloads from `byte[]` to `StreamingResponseBody` with a sliding window?**
   Whole-file `byte[][]` + `ByteArrayOutputStream` held ~2× file size in JVM heap (`352.83 MiB` for one 50 MiB download), causing OOMs in 512 MiB containers. A 4-chunk (`8 MiB`) sliding window bounds heap regardless of file size while preserving parallel prefetching and strict chunk order.
2. **What happens if an AES-GCM decryption or storage error happens mid-stream after HTTP 200 headers are sent?**
   Each chunk is AES-GCM authenticated *before* `outputStream.write()`. On failure, `StreamingResponseBody` throws `IOException`, causing Tomcat to abort/reset the connection so the client never receives unauthenticated plaintext or a silent corrupt file.
3. **How did you fix the `afterCommit` MinIO/B2 deletion race?**
   In V2, `deleteChunksForFile` released DB locks on commit before `afterCommit` deleted `dedup/<hash>`, allowing a concurrent upload of the same hash to have its newly written object deleted. Using generation-specific keys (`dedup/<hash>/<uuid>`) guarantees an old generation's deletion can never touch a new generation's object.
4. **How do you handle concurrent duplicate chunk uploads without a distributed lock or Redis?**
   PostgreSQL's `UNIQUE` constraint on `chunk_hashes.chunk_hash` paired with `UPDATE ... SET reference_count = reference_count + 1` and `INSERT ... ON CONFLICT (chunk_hash) DO UPDATE SET reference_count = chunk_hashes.reference_count + 1`. It's atomic across threads and instances.
5. **How do you prevent deadlocks during concurrent file deletions?**
   `deleteChunksForFile` aggregates per-hash decrements in a `TreeMap` (sorted lexicographical `chunkHash` order) before acquiring `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) locks, enforcing a global lock acquisition order.
6. **Why did `StreamingResponseBody` initially return `403` under Spring Security?**
   With `SessionCreationPolicy.STATELESS`, `StreamingResponseBody` triggers a Servlet `DispatcherType.ASYNC` dispatch where `OncePerRequestFilter` doesn't re-run. Permitting `DispatcherType.ASYNC` and `ERROR` in `SecurityConfig` (after `REQUEST` dispatch already authenticated and authorized) and registering `CorsFilter` for all `DispatcherType`s resolved it.
7. **How does your resumable upload detect corrupted or conflicting chunk retries?**
   `ResumableUploadService` locks the `UploadSession` row with `PESSIMISTIC_WRITE`, validates exact expected byte size for `chunkIndex`, and on a retry compares the incoming SHA-256 against `FileChunkMap.chunkHash`—returning `200` idempotently on match (without bumping `referenceCount`) or `409 Conflict` on mismatch.
8. **Why did you use PostgreSQL `TSVECTOR` + GIN instead of `pgvector`?**
   To keep free-tier storage and memory lean (no local Ollama/embedding model or extra vector index overhead on a 512 MiB container), while fixing `SUMMARY`/`DETAILED_NOTES` to fetch ordered chunks (`ORDER BY chunk_index ASC LIMIT 6`) instead of `plainto_tsquery` AND-matching an instruction sentence.
9. **What caused `OutOfMemoryError: Metaspace` on Render's 512 MiB container?**
   Setting `-XX:MaxMetaspaceSize=112m` was too tight once Spring AI OpenAI + Reactor Netty + PDFBox classes lazy-loaded on the first AI request. Removing unused dependencies (`mysql-connector-j`, macOS Netty native), disabling unused Spring AI auto-configs (embedding/image/audio/moderation) cut idle Metaspace by 21.5% (`58.14 → 45.62 MB`), and tuning `-Xmx160m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m` gave safe headroom.
10. **What are the main trade-offs and limitations of the current design?**
    Convergent deduplication (hashing plaintext with a global `app.dedup-key`) trades cross-user dedup efficiency for leakage of whether two users hold identical chunks; Render's 0.1 CPU free tier limits sustained throughput (~1–3 MiB/s) and has ~45–60s cold starts; and failed `afterCommit` object deletions retain safe orphans in B2 rather than risking deletion of referenced data.
