# CloudVault — Interview Defense Guide

## 1. Deep Defense of Every Resume Metric

### Metric A: `221.56 MiB/s` Mean `50 MiB` Download Throughput (Local)
- **What it represents:** End-to-end client-observed HTTP download throughput (including AES-256-GCM decryption and MinIO retrieval) for `50 MiB` (`52,428,800` B) random payloads.
- **Why it matters:** Demonstrates non-blocking I/O + parallel chunk prefetching without whole-file heap buffering.
- **How measured & tool:** Python `urllib.request` wall-clock timing over `5` trials after `2` warm-ups; SHA-256 verified on full downloaded bytes (`benchmarks/run_final_suite.py`).
- **Conditions:** Local Docker Desktop (`Apple M5`, `10` CPUs, `MinIO`, `AI disabled`).
- **Implementation:** `FileController.downloadFile` + `FileService.streamChunks` (`StreamingResponseBody`, `downloadExecutor`, 4-chunk `CompletableFuture` sliding window, `DeduplicationService.retrieveDecryptedChunkByKey`).
- **Reproducible in interview:** Yes (`python3 benchmarks/run_final_suite.py`).
- **Limitations & hardware sensitivity:** Local loopback avoids WAN latency; live cloud over Render + Backblaze B2 is much slower (`0.617 s` for a small PDF). **Local**, not production.

### Metric B: `2 Core SQL Queries` per Download (`O(1)` across 1–50 chunks)
- **What it represents:** Number of non-auth SQL statements executed during `prepareDownload` + `streamChunks` (`1 MiB` = 1 chunk, `100 MiB` = 50 chunks).
- **Why it matters:** Prevents `N+1` query explosions as file sizes grow.
- **How measured & tool:** PostgreSQL `ALTER SYSTEM SET log_statement = 'all'` counting DML lines in `docker logs postgres` (`database_queries.csv`).
- **Implementation:** `FileService.prepareDownload` calls `fileRepository.findById` (1) and `fileChunkMapRepository.findOrderedChunkLocationsByFileId` (1 JOIN query with `ChunkLocationProjection` over `file_chunk_map` + `chunk_hashes`).
- **Limitations:** Excludes JWT `users` lookup if counted separately; uploads still execute per-chunk `PUT` metadata updates (`184` SQL for 25-chunk upload). **Local**, same query plan in Neon PostgreSQL.

### Metric C: `405.1 MiB` Peak Container RSS under `512 MiB` Limit (`3 Concurrent 50 MiB Users`)
- **What it represents:** Maximum Docker container memory RSS while 3 concurrent users upload and download `50 MiB` files (`148.67 MiB` peak JVM heap, `117.20 MiB` non-heap, `0` Full GCs, `0` OOMs).
- **Why it matters:** Directly validates stability on free-tier `512 MiB` cloud containers (Render).
- **How measured & tool:** `docker stats --no-stream` + `jstat -gc 1` polled every `0.35s` under `--memory=512m --cpus=0.5`.
- **Implementation:** `application-cloud.properties` (`download-window-size=2`, `upload-workers=2`, `download-workers=2`), `JAVA_TOOL_OPTIONS` (`-Xmx160m -XX:MaxMetaspaceSize=160m`), and `StreamingResponseBody` + `FileService.streamChunkRange`.
- **Limitations:** Local `0.5` CPU Docker container vs Render's shared `0.1` CPU; AI inference adds transient heap/Metaspace load not exercised in this storage run.

### Metric D: `0 Bytes Retransmitted` on Resumable Upload Recovery
- **What it represents:** Interrupting a `10 MiB` (`5`-chunk) upload after `2` chunks and resuming transmits only the `3` missing chunks (`0` retransmitted, `100%` SHA-256 match).
- **Implementation:** `ResumableUploadController` + `ResumableUploadService` (`upload_sessions` + `PESSIMISTIC_WRITE` lock, `GET /api/files/upload/{sessionId}/status`).

---

## 2. 25 Technical Interview Cross-Questions & Concise Answers

1. **Why 2 MiB chunks?** Balances S3/HTTP request overhead against bounded JVM memory (`4` in-flight chunks = `8 MiB` max heap window) and resumable granularity.
2. **How do you prevent heap OOM during 100 MiB downloads?** `StreamingResponseBody` writes each decrypted `2 MiB` chunk directly to the servlet `OutputStream` and nulls the `CompletableFuture` reference immediately (`FileService.streamChunks`).
3. **Why `CallerRunsPolicy` on executors?** Applies natural backpressure to Tomcat request threads instead of silently dropping tasks or growing unbounded queues.
4. **How do you prevent deadlocks in `CompletableFuture`?** `uploadExecutor` and `downloadExecutor` are separate pools, and chunk tasks never submit nested tasks back to the same pool.
5. **How does AES-256-GCM work per chunk?** Each chunk gets a fresh 96-bit `SecureRandom` IV (`EncryptionService`) and a 128-bit authentication tag; any bit flip fails GCM tag verification before plaintext is emitted.
6. **How do you handle concurrent identical chunk uploads?** PostgreSQL `INSERT ... ON CONFLICT DO NOTHING` + sorted-hash `PESSIMISTIC_WRITE` locking in `DeduplicationService` guarantees atomic `ref_count` updates across instances.
7. **What happens if two users upload the same chunk at the exact same millisecond?** Both may upload to unique generation keys (`dedup/<sha256>/<uuid>`), the DB `ON CONFLICT` picks one winner, and the loser leaves an orphan rather than ever deleting live referenced data.
8. **Why generation-specific S3 keys (`dedup/<sha256>/<uuid>`)?** Eliminates the `afterCommit` delete race where a new upload of hash `H` could be deleted by a concurrent `DELETE` transaction finishing after DB locks release.
9. **How does `delete-after-share` avoid foreign-key errors?** `FileService.deleteFile` deletes `share_tokens`, `cloudvault_text_chunks`, `ai_history`, and `ai_consents` inside the same `@Transactional` boundary before deleting `file_metadata`.
10. **How do you support HTTP `Range` on encrypted files?** `FileService.streamChunkRange` maps plaintext `[start, end]` to `firstChunk = start / 2MiB` .. `lastChunk = end / 2MiB`, decrypting only those chunks and slicing exact bytes.
11. **Why not advertise `Accept-Ranges` without implementing chunk slicing?** AES-GCM auth tags and IVs shift ciphertext offsets relative to plaintext offsets; naive S3 range forwarding would corrupt decryption.
12. **How do you prevent stored XSS in file previews?** `FileController.previewFile` serves allowlisted MIME types only, forces `.html`/`.svg` to `text/plain; charset=utf-8`, and sets `X-Content-Type-Options: nosniff` + `Content-Security-Policy: sandbox`.
13. **Why not pass JWT in preview query parameters (`?token=...`)?** URL query strings leak into browser history, proxy logs, and `Referer` headers; the frontend fetches authenticated `Blob`s via `Authorization: Bearer`.
14. **Why PostgreSQL `TSVECTOR`/GIN instead of `pgvector`?** Zero extra infrastructure/memory cost on 512 MiB Render/Neon free tiers while achieving `0.067 ms` indexed lexical retrieval (`ts_rank_cd` + `OR` fallback).
15. **What if a user asks a natural question where one stopword or synonym misses `plainto_tsquery`?** `RagService.retrieveContext` falls back to a stopword-filtered `OR` `to_tsquery` when strict `websearch_to_tsquery` returns `< 2` chunks, then expands neighboring chunks.
16. **How do you prevent prompt injection from uploaded PDFs?** Retrieved chunks are wrapped in `<document_context>` with explicit system instructions to treat document text as untrusted data only.
17. **How do you handle reasoning tokens (`<think>`) and truncation from GPT-OSS 20B?** `ThinkTagFilter` strips `<think>...</think>` across streamed SSE chunks, and `finishReason == "LENGTH"` appends an explicit incomplete-output notice.
18. **Why did Spring AI 2.0.1 try to call `gpt-5-mini`?** `OpenAiChatOptions.DEFAULT_CHAT_MODEL` in Spring AI 2.0.1 is `gpt-5-mini`; building per-request `OpenAiChatOptions` without `.model(modelName)` overrode `application.properties`.
19. **How is user privacy enforced before Groq inference?** New files default to `aiPrivateMode=true`; `AiConsentService.requireAiAuthorized` blocks `403` on backend unless `aiPrivateMode=false` AND per-file/per-provider consent is granted.
20. **How does PII redaction work without a second LLM call?** `PiiRedactionService` runs deterministic regex + Luhn checks (emails, phones, SSN/PAN/Aadhaar, cards, tokens) before sending context to Groq.
21. **Is CloudVault end-to-end encrypted?** No — transport is HTTPS and storage encryption is server-side AES-256-GCM; extracted text/AI history in PostgreSQL is protected by JWT + ownership checks, not client-side keys.
22. **What happens if Groq returns `429` or is down?** `RagService.streamWithGuards` catches upstream errors/timeouts (`45s`) and returns a graceful fallback message while keeping all storage operations 100% operational.
23. **How do you keep Metaspace under 160 MiB on Render?** Removed unused Spring AI/database drivers (`21.5%` idle Metaspace reduction) and tuned `-Xmx160m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m`.
24. **What happens on a `50 MiB` upload if the client disconnects halfway?** Uploaded `2 MiB` chunks remain tracked in `upload_sessions`; `GET /status` returns `uploadedChunks` so the client resumes only missing chunks.
25. **What is your biggest bottleneck in production vs local?** Render Free (`0.1` shared CPU, 15-min cold start) + WAN round-trips to Neon/Backblaze B2, plus Groq free-tier `10 RPM / 8,000 TPM` limits.

---

## 3. Five-Minute Live Interview Demo Sequence

1. **0:00–1:00 — Auth & Files-First Workspace (`https://cloudvault-mrugesh.pages.dev`):** Log in, toggle Light/Dark theme, highlight clean file list/grid and `/insights` security disclosures.
2. **1:00–2:00 — Resumable Upload & Preview:** Upload a `sample.png` and a multi-page PDF; click `sample.png` to open `FilePreviewModal` (zoom/fit), show that `Analyze` is hidden for images (and backend enforces `415`).
3. **2:00–3:30 — Privacy-First Document Intelligence:** Open the PDF -> show **Private Mode** gate + **PII Redaction** toggle + Groq retention notice -> click **Allow AI for this file** -> stream `Executive Overview` & ask a `Q&A` citing `[Source: Page 1]`, then click **Set Private** to revoke consent.
4. **3:30–4:30 — Share & Delete:** Create a time-limited share link, then delete the file to show transactional cleanup of shares + derived chunks/history/consents.
5. **4:30–5:00 — Local Benchmark Proof:** Show `benchmarks/final/FINAL_BENCHMARK_REPORT.md` (`221.56 MiB/s` local download, `2` SQL queries, `405.1 MiB` peak RSS in `512 MiB` container).
