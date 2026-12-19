# CloudVault — Secure Distributed File Storage & Document Intelligence

CloudVault is a full-stack encrypted file storage and AI document intelligence platform built with **Java 25**, **Spring Boot 4**, **React 19 + TypeScript**, **PostgreSQL**, **S3-compatible object storage (MinIO / Backblaze B2)**, and **Spring AI (Groq)**.

## Live Deployment (Free Tier)

- **Frontend (Cloudflare Pages):** https://cloudvault-mrugesh.pages.dev
- **Backend (Render Docker Web Service):** https://cloudvault-backend-7yrd.onrender.com
- **Health Check:** https://cloudvault-backend-7yrd.onrender.com/api/health
- **Database:** Neon PostgreSQL
- **Object Storage:** Backblaze B2 (private bucket via S3-compatible API)
- **Document AI:** Groq (`openai/gpt-oss-20b` via Spring AI OpenAI-compatible client)

> **Free-Tier Notice:** Render's free tier spins down after 15 minutes of inactivity (~45–60s cold start) and enforces a 512 MiB RAM / 0.1 CPU limit. Public registration is protected by an invite code (`APP_AUTH_INVITE_CODE`) and per-IP rate limiting.

## Architecture & Engineering Highlights

- **Zero-Copy Bounded Streaming Downloads:** Replaced whole-file heap buffering (`byte[][]` + `ByteArrayOutputStream`) with `StreamingResponseBody` and a bounded 4-chunk (`8 MiB`) sliding window across dedicated `uploadExecutor` / `downloadExecutor` pools with `Semaphore` backpressure.
- **SQL Query Optimization:** Eliminated $2N+1$ chunk-lookup queries with a single ordered JOIN projection (`ChunkLocationProjection`), reducing SQL statements for a 50 MiB download from **51 to 2 (-96.1% locally)**.
- **Local Benchmark Improvements (Docker Desktop, Apple M5):**
  - **Peak JVM Heap (50 MiB download-only):** `352.83 MiB` → **`124.10 MiB`** (**-64.8%**)
  - **Isolated Download Throughput (50 MiB):** `54.86 MiB/s` → **`79.68 MiB/s`** (**+45.2%**)
  - **Resumable 10 MiB Download Mean (1u):** `85.64 MiB/s` → **`213.37 MiB/s`**
  - **512 MiB Container Survival:** Tuned JVM flags (`-Xmx160m -Xms64m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m`) + trimmed unused drivers/auto-configs (`-21.5%` idle Metaspace).
- **Cryptographic & Storage Correctness:**
  - **AES-256-GCM** per-chunk authenticated encryption with fresh 96-bit `SecureRandom` IVs.
  - **Content-Addressable SHA-256 Deduplication** using atomic PostgreSQL `INSERT ... ON CONFLICT DO UPDATE`, sorted-hash `PESSIMISTIC_WRITE` locking, and **generation-specific object keys** (`dedup/<sha256>/<uuid>`) to prevent `afterCommit` delete races.
  - **Resumable Chunked Uploads (2 MiB chunks)** with pessimistic session locking, SHA-256 conflict detection (`409 Conflict`), and `GET /status` recovery.
  - **Time-Limited, Revocable Share Links** with optional BCrypt passwords and transactional delete-after-share cleanup.
- **Document Intelligence (PostgreSQL FTS + Groq):**
  - **Privacy-First Controls:** New files default to **Private Mode** (`aiPrivateMode=true`). External AI processing requires explicit per-file, per-provider user consent (`ai_consents`) enforced on the backend.
  - **PII Redaction & Data Minimization:** Deterministic redaction masks emails, phone numbers, government IDs, and payment cards before sending bounded excerpts to Groq (`openai/gpt-oss-20b`). Automated redaction reduces exposure risk but does not guarantee complete anonymization.
  - **Trust Boundaries:** File payloads are transferred over **HTTPS** and encrypted **server-side** at rest with **AES-256-GCM**. Extracted text chunks and AI history are stored in PostgreSQL behind JWT ownership checks (not client-side or zero-knowledge encrypted) and are deleted when the parent file is deleted. Free-tier Groq requests may be subject to provider retention unless Zero Data Retention is configured on the provider account.
  - **Lexical Retrieval:** Extracts PDF text page-by-page via Apache PDFBox 3.0.6 into `cloudvault_text_chunks` with `page_number`, `section_title`, and a generated `TSVECTOR` + GIN index (`idx_cloudvault_chunks_search`), ranking Q&A evidence via `ts_rank_cd`, `websearch_to_tsquery`, `phraseto_tsquery`, and stopword-filtered `OR` fallback.

## Local Setup

1. Copy `.env.example` to `.env` and fill in local values.
2. Start PostgreSQL, MinIO, and the backend:
   ```bash
   docker compose up -d --build postgres minio backend
   ```
3. Run the frontend:
   ```bash
   cd frontend && npm ci && npm run dev
   ```
4. Run tests:
   ```bash
   cd backend && ./mvnw test
   cd ../frontend && npm run lint && npm run build
   ```
