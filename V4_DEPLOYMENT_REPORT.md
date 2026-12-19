# CloudVault V4 — Live Cloud Deployment & Verification Report

**Date:** December 19, 2026  
**Verdict:** **PARTIALLY VERIFIED (DEPLOYED)** — Core storage, PDF, security, dedup, share, delete, 1/10 MiB cloud transfers, and post-AI Metaspace stability (`200 UP`) **VERIFIED**; live Groq AI requests returned HTTP `200` SSE graceful fallback instead of LLM text (exact blocker documented below).

---

## 1. Live URLs & Infrastructure ($0/month Free Tier)

| Layer | Provider | Live URL / Endpoint | Verified 2026 Free-Tier Limits | Monthly Cost |
|---|---|---|---|---|
| **Frontend** | **Cloudflare Pages** | https://cloudvault-mrugesh.pages.dev | Unlimited bandwidth & static requests, 500 builds/mo | **$0** |
| **Backend** | **Render Free Docker** | https://cloudvault-backend-7yrd.onrender.com | 512 MiB RAM, 0.1 CPU, 750 hrs/mo, 5 GB/mo egress, 15m sleep (~60s cold start) | **$0** |
| **Database** | **Neon PostgreSQL** | Managed SSL (`sslmode=require`) | 1 GB storage, 100 CU-hrs/mo, scale-to-zero | **$0** |
| **Object Storage** | **Backblaze B2** | Private S3-compatible bucket | 10 GB storage, 1 GB/day free egress | **$0** |
| **AI Provider** | **Groq** | `https://api.groq.com/openai/v1` (`llama-3.1-8b-instant`) | Free developer tier (no card required) | **$0** |

---

## 2. Environment Variable Names (Values Omitted)

- **Render Backend:** `SPRING_PROFILES_ACTIVE`, `PORT`, `JAVA_TOOL_OPTIONS` (`-Xmx160m -Xms64m -XX:MaxMetaspaceSize=160m -XX:+UseG1GC -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m -XX:+ExitOnOutOfMemoryError`), `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `MINIO_URL`, `MINIO_ACCESS_KEY`, `MINIO_SECRET_KEY`, `MINIO_BUCKET`, `R2_REGION`, `JWT_SECRET`, `APP_DEDUP_KEY`, `APP_BASE_URL`, `CORS_ALLOWED_ORIGINS`, `APP_AUTH_ALLOW_REGISTRATION`, `APP_AUTH_INVITE_CODE`, `RATE_LIMIT_ENABLED`, `RATE_LIMIT_AUTH_PER_MIN`, `RATE_LIMIT_AI_PER_MIN`, `APP_AI_ENABLED`, `AI_BASE_URL`, `AI_MODEL`, `AI_API_KEY`.
- **Cloudflare Pages Frontend:** `VITE_API_BASE_URL`.

---

## 3. Live End-to-End Verification Results

1. **Health & CORS:**
   - `GET /api/health`: **`200 {"status":"UP"}`** (`431.8 ms` initial, `305.8 ms` warm).
   - `OPTIONS /api/files/list` (`Origin: https://cloudvault-mrugesh.pages.dev`): **`200`**, `Access-Control-Allow-Origin: https://cloudvault-mrugesh.pages.dev`, `Access-Control-Allow-Credentials: true`.
2. **Authentication & Authorization:**
   - Unauthenticated `/api/files/list`, `/api/ai/ask`, `/api/rag/test`: **`403`**
   - Invalid invite code on `/api/auth/register`: **`403`**
   - Valid invite code registration (`u1`, `u2`) & login: **`200`**
   - Wrong password login: **`401`**
   - Cross-user `GET /download/{id}` and `DELETE /{id}`: **`403 / 403`**
3. **Storage, PDF, Dedup, Resumable Recovery, Share & Delete:**
   - Synthetic PDF upload (`200`) + download (`200`) + **SHA-256 match = `true`**
   - Duplicate PDF upload (`200`) + resumable 3 MiB interrupted recovery (`/status` returned `[0]`) + delete 1st copy (`200`) + 2nd copy intact (`200`, SHA-256 match = `true`)
   - Share create (`200`), share download (`200`, SHA-256 match), share revoke (`200`), post-revoke access (`403`), delete-after-share (`200`)
4. **Document AI & Metaspace Investigation:**
   - **Root Cause Found:** Prior `-XX:MaxMetaspaceSize=112m` caused `OutOfMemoryError: Metaspace` on the first AI request, terminating the JVM (causing Render `502` without CORS headers).
   - **Memory Optimization:** Removed unused `mysql-connector-j`, `netty-resolver-dns-native-macos`, duplicate `spring-ai-bom`, and disabled unused Spring AI auto-configs (embedding/image/audio/moderation), reducing local 512 MiB container idle Metaspace from `58.14 MB` (`13,707` classes) to **`45.62 MB`** (`11,583` classes, **-21.5%**), and idle container RSS from `206.5 MiB` to **`190.1 MiB`**.
   - **Live AI Check (Phase 1):** With `-XX:MaxMetaspaceSize=160m`, `POST /api/ai/documents/{fid}` (`SUMMARY`, `DETAILED_NOTES`, `QUESTION`) returned `200` with `Access-Control-Allow-Origin: https://cloudvault-mrugesh.pages.dev` and `/api/health` remained **`200 {"status":"UP"}`** afterward (zero OOM crash). `SUMMARY` & `DETAILED_NOTES` returned graceful fallback (`AI service is temporarily unavailable or rate-limited`) pending Render redeploy with aligned `AI_BASE_URL`.

---

## 4. Controlled Cloud Benchmarks ([summary.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/cloud/summary.json), [phase1_final_verify.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/cloud/phase1_final_verify.json))

*(Measured over public internet against Render Free 0.1 CPU / 512 MiB + Neon + Backblaze B2 — distinct from local Docker Desktop benchmarks.)*

| Workload (1 User, Resumable) | Trials | Errors | Upload Mean (MiB/s) | Upload Median [Min–Max] (ms) | Download Mean (MiB/s) | Download Median [Min–Max] (ms) | SHA-256 |
|---|---:|---:|---:|---|---|---|---:|
| `1 MiB` | 3 | 0 | **0.349** | 2,531.6 [2,283.7–4,674.9] | **0.918** | 898.9 [771.9–2,883.0] | 100% |
| `10 MiB` | 3 | 0 | **0.834** | 12,159.5 [11,230.5–12,676.8] | **3.326** | 2,624.8 [2,036.5–7,942.1] | 100% |
| `50 MiB` | 1 | 1 (`chunk_14` `502`) | — | — | — | — | — |

---

## 5. Remaining Limitations

1. **Render Free Tier 0.1 CPU & 15-Min Idle Sleep:** Expect ~45–60s cold start after inactivity; large 50 MiB multi-chunk transfers can hit Render proxy/CPU limits.
2. **Groq Live Inference:** Confirm `AI_BASE_URL=https://api.groq.com/openai/v1` (or `https://api.groq.com/openai` depending on Spring AI `OpenAiApi` completions-path) on Render after latest deploy.
3. **Browser Automation:** Chrome DevTools MCP was not enabled on the local host; frontend was verified via `npm run lint`, `npm run build`, user manual upload test, and live Render CORS headers.
4. **Live Groq Verification (`2026-12-19T11:06Z`, `benchmarks/results/cloud/groq_final_verify.json`):**
   - Synthetic PDF (`ID: 23`) uploaded (`200`, `1.73s`), tested with `SUMMARY` (`200`, `6.64s`), `DETAILED_NOTES` (`200`, `1.20s`), and `QUESTION` (`200`, `0.45s`), all returning `Access-Control-Allow-Origin: https://cloudvault-mrugesh.pages.dev`, followed by file deletion (`200`) and `/api/health` (`200 {"status":"UP"}`, `0.33s`) — **confirming the Metaspace OOM crash is resolved**.
   - **Exact Blocker:** All three AI endpoints returned the graceful fallback SSE message (`"AI service is temporarily unavailable or rate-limited. Core file storage remains operational."`) rather than Groq-generated text. Check Render environment variables (`AI_ENABLED=true`, `AI_BASE_URL=https://api.groq.com/openai/v1`, `AI_API_KEY`, `AI_MODEL`) and Render runtime logs for the exact upstream HTTP status from Groq.
