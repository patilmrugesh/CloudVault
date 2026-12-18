# CloudVault V3 — Security, Reliability & Cloud Readiness Report

**Date:** December 19, 2026  
**Verdict:** **READY FOR CLOUD DEPLOYMENT** *(pending Render/Neon/R2/Cloudflare Pages provisioning & frontend GitHub remote setup)*

---

## 1. Storage Consistency Race Investigation (Task 1)

1. **`afterCommit` MinIO Deletion vs. Concurrent Upload Race:**
   - **Vulnerability Found in V2:** In V2, `DeduplicationService` used deterministic keys `dedup/<sha256hex>`. If Thread A committed a `deleteChunksForFile` transaction (releasing its DB lock) and Thread B concurrently uploaded the same hash (creating `ChunkHash(refCount=1)` at `dedup/<sha256hex>`) *before* Thread A's `afterCommit()` callback executed `minioService.deleteAtKey("dedup/<sha256hex>")`, Thread A would delete the newly uploaded object.
   - **Fix Implemented ([DeduplicationService.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/service/DeduplicationService.java)):** Switched new chunk keys to **generation-specific keys** (`dedup/<sha256hex>/<uuid>`, 107 chars <= `128` column limit). Deleting an old generation's `afterCommit` key can never touch a new generation's object.
   - **Verified:** `StorageRaceAndSecurityTest.uploadVsDeleteRacePreservesNewGenerationObjectKeyAndIntegrity` passed against real PostgreSQL + MinIO.
2. **Stale `chunk_hashes` Row Investigation:**
   - Confirmed `chunk_hashes.id=2` (`ecf64b...`, `reference_count=2`) from pre-V2 state pointed to a missing MinIO object.
   - **Fix Implemented:** `DeduplicationService.retrieveDecryptedChunkByKey` now explicitly throws `IllegalStateException("Missing encrypted chunk object in storage: ...")` on `NoSuchKey` (never silently skips). On a dedup hit during `storeChunk`, `minioService.existsAtKey` verifies physical presence and self-heals from the incoming plaintext if missing.

---

## 2. Security Hardening & Credential Rotation (Task 2)

| Control | Implementation | Source |
|---|---|---|
| **Protect Public/Test Endpoints** | Locked `/api/ai/**` and `/api/rag/**` (including `/api/rag/test`) behind JWT `.authenticated()` | [SecurityConfig.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/config/SecurityConfig.java) |
| **AI & RAG Ownership Checks** | Enforced `fileService.verifyOwnership(fileId, username)` before `analyzeDocument`, `getHistory`, `ensureIndexed`, `askStream`, `summarizeStream`, `generateDetailedNotesStream` | [DocumentAiController.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/controller/DocumentAiController.java), [RagIngestionService.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/service/RagIngestionService.java), [RagService.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/service/RagService.java) |
| **Configurable CORS** | `@Value("${app.cors.allowed-origins}")` | [SecurityConfig.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/config/SecurityConfig.java) |
| **Rate Limiting** | In-memory per-IP sliding-window `RateLimitFilter` (`429` on `/api/auth/**` and `/api/ai/**`, `/api/rag/**`) | [RateLimitFilter.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/security/RateLimitFilter.java) |
| **Registration & Auth Hardening** | Username regex `[a-zA-Z0-9._-]{3,50}`, password 8–128 chars, optional `APP_AUTH_ALLOW_REGISTRATION` / `APP_AUTH_INVITE_CODE`, `401` on unknown user | [AuthController.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/controller/AuthController.java) |
| **Input Validation & Quotas** | Rejects `..`, `/`, `\`, control chars in filenames; enforces `MAX_FILE_SIZE_BYTES` (100 MiB default / 50 MiB cloud) and `MAX_USER_STORAGE_BYTES` (500 MiB default / 250 MiB cloud) | [FileService.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/service/FileService.java), [FileRepository.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/repository/FileRepository.java) |
| **Minimal Health Endpoint** | `GET /api/health` -> `{"status":"UP"}` (no config/secrets exposed) | [HealthController.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/controller/HealthController.java) |

### Required Credential Rotation (Previously Committed in Git History)
Because prior commits (`<= 2c2bd6c`) contained hardcoded values in `JwtUtils.java` and `application.properties`, **do not reuse them in cloud**:
1. Generate a **fresh 64-char `JWT_SECRET`** for Render.
2. Generate a **fresh 32-byte Base64 `APP_DEDUP_KEY`** (`openssl rand -base64 32`) for Render + empty R2 bucket.
3. Keep the local `APP_DEDUP_KEY` only in your gitignored local `.env` to preserve local encrypted MinIO data.

---

## 3. AI Optionality & Scheduled Cleanup (Task 4)

- **AI Optional (`APP_AI_ENABLED=false`):** `AiService` and `RagService` inject `@Autowired(required = false) ChatModel`; `spring.ai.deepseek.api-key=${DEEPSEEK_API_KEY:disabled}` allows full startup and storage operation with zero DeepSeek key.
- **RAG Summary/Notes Bug Fixed:** `summarizeStream` and `generateDetailedNotesStream` now fetch ordered chunks (`ORDER BY chunk_index ASC LIMIT 6`) instead of `plainto_tsquery` on the instruction prompt.
- **Scheduling Enabled:** Added `@EnableScheduling` to [CloudvaultApplication.java](file:///Volumes/study/Projects/cloudvault/cloudvault-backend/src/main/java/com/cloudvault/CloudvaultApplication.java). Verified `ResumableUploadService.expireOldSessions()` only transitions `IN_PROGRESS` sessions past `expiresAt` to `EXPIRED` and never touches `COMMITTED` files or `ChunkHash` rows.

---

## 4. Verification Results (Task 5 & Task 7)

### 4.1 Unit & Integration Tests (`./mvnw test`) & Frontend (`npm run lint && npm run build`)
- **Backend:** **14/14 passed** (`0` failures, `0` errors, `0` skipped) including `StorageRaceAndSecurityTest` (upload-vs-delete generation race, physical MinIO object count/bytes `payload + 12 + 16`, invalid filename rejection).
- **Frontend:** `npm run lint` (0 errors) and `npm run build` (`vite build` 0 errors) passed.

### 4.2 Constrained 512 MiB / 0.5 CPU Container Verification ([verification.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/v3_512m/verification.json))
Container: `--memory=512m --memory-swap=512m --cpus=0.5`, `APP_AI_ENABLED=false` (no DeepSeek key), `JAVA_TOOL_OPTIONS="-Xmx192m -Xms128m -XX:MaxMetaspaceSize=112m -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError"`.

- **Startup & Health:** `GET /api/health` -> `200 {"status":"UP"}`.
- **Auth & Authz:** Unauthenticated `/api/files/list`, `/api/ai/ask`, `/api/rag/test` -> **`403`**; bad register -> **`400`**; bad login -> **`401`**; cross-user download/delete/AI-history -> **`403`**; authenticated AI when disabled -> **`200 "AI features are disabled on this server."`**.
- **Physical MinIO Dedup Check:** `12` objects before duplicate upload, **`12`** objects after (`0` new physical objects added).
- **Share & Delete-After-Share:** Share download OK (`SHA-256` match), `DELETE /api/files/{id}` -> **`200`**, second shared file intact (`SHA-256` match). *(Minor note: accessing a deleted share token returns `500` instead of `404`/`403` because `ShareService.resolveToken` throws `RuntimeException`.)*
- **Client Disconnect Recovery:** Aborted 10 MiB download after 64 KiB -> server remained healthy (`OOMKilled=false`, `Running=true`) and subsequent full download passed SHA-256.
- **Constrained Throughput (0 errors, 100% SHA-256):**
  - `10 MiB` (1u, n=5): Upload `10.26 MiB/s`, Download `27.84 MiB/s`
  - `10 MiB` (3u, n=15): Upload `3.30 MiB/s`, Download `10.60 MiB/s`
  - `50 MiB` (1u, n=3): Upload `9.73 MiB/s`, Download `42.65 MiB/s`
  - **Peak Container Memory:** **`465.6 MiB`** (< 512 MiB), **Peak JVM Heap:** **`184.4 MiB`** (< 192 MiB), **Peak CPU:** `54.94%`, **`OOMKilled=false`**.

---

## 5. Cloud Configuration, Verified Provider Limits & Deployment Instructions (Task 3)

| Service | Provider | 2026 Free-Tier Limits (Verified) | Estimated Cost |
|---|---|---|---|
| **Backend** | **Render Free Web Service** | 512 MiB RAM, 0.1 CPU, 750 hrs/mo, 5 GB/mo egress, sleeps after 15m idle (~60s cold start) | **$0/mo** |
| **Database** | **Neon PostgreSQL Free** | 1 GB storage, 100 CU-hours/mo, scale-to-zero after 5m idle, 5 GB egress | **$0/mo** |
| **Object Storage** | **Cloudflare R2 Free** | 10 GB-mo storage, 1M Class A writes, 10M Class B reads, **$0 egress** | **$0/mo** |
| **Frontend** | **Cloudflare Pages Free** | Unlimited bandwidth & static requests, 500 builds/mo, 25 MiB max asset | **$0/mo** |

### Exact Deployment Instructions (When Approved)
1. **Neon:** Create project -> copy pooled/direct JDBC URL (`jdbc:postgresql://<host>/<db>?sslmode=require`), username, password.
2. **Cloudflare R2:** Create private bucket `cloudvault-prod` -> create scoped API token (Object Read & Write for `cloudvault-prod` only) -> note `https://<account_id>.r2.cloudflarestorage.com`, Access Key ID, Secret Access Key.
3. **Render (Docker Web Service):** Connect `https://github.com/patilmrugesh/CloudVault.git` (`master`), Root Directory `.`, Dockerfile `./Dockerfile`, Health Check Path `/api/health`, set env vars from [.env.cloud.example](file:///Volumes/study/Projects/cloudvault/.env.cloud.example) (`SPRING_PROFILES_ACTIVE=cloud`, `JAVA_TOOL_OPTIONS=-Xmx192m -Xms128m -XX:MaxMetaspaceSize=112m -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError`, fresh `JWT_SECRET` & `APP_DEDUP_KEY`, `CORS_ALLOWED_ORIGINS=https://<your-site>.pages.dev`).
4. **Cloudflare Pages:** Connect frontend repo, build command `npm run build`, output directory `dist`, set `VITE_API_BASE_URL=https://<your-render-service>.onrender.com`.

---

## 6. GitHub Commits & Push Status (Task 6)

- **Author:** `Mrugesh Patil <129309683+patilmrugesh@users.noreply.github.com>` (verified matching GitHub noreply email).
- **Backend (`cloudvault-backend` → `https://github.com/patilmrugesh/CloudVault.git`, `master`):** **PUSHED & SYNCED**
  - V2: `bb877f4`, `d251327`, `f5505c6`, `4fa7520`
  - V3:
    - `b9024d4` — `fix(storage): use generation-specific chunk keys and self-heal missing objects`
    - `6a69ffe` — `secure document AI endpoints, quotas, validation, and rate limits`
    - `e8cd051` — `configure cloud deployment profile and health endpoint`
    - `578c3ca` — `test(storage): add upload-vs-delete race and physical dedup tests`
- **Frontend (`cloudvault-frontend`, `master`):**
  - Committed locally: `774378b` (`fix(ai-modal): defer modal state reset out of synchronous effect`), `5bb9383` (`configure cloud API base URL and SPA routing`).
  - **Push Blocked:** `https://github.com/patilmrugesh/cloudvault-frontend.git` returned `remote: Repository not found`. Create/verify the frontend GitHub repo and run `git -C cloudvault-frontend push origin master`.

---

## 7. Remaining Risks & Blockers

1. **Frontend GitHub Remote Missing:** Needs repository creation or remote URL update before Cloudflare Pages Git integration.
2. **Render Cold Starts & 0.1 CPU:** Free tier sleeps after 15 min idle (~60s wake-up) and throttles CPU more tightly than local 0.5 CPU; keep `APP_AI_ENABLED=false` unless a funded `DEEPSEEK_API_KEY` is provided.
3. **Deleted Share Token HTTP Status:** Accessing a share link after file deletion returns `500` instead of `404`/`403` (cosmetic; no data leak).

**Verdict: READY FOR CLOUD DEPLOYMENT** once the frontend GitHub remote is linked and cloud environment variables are populated.
