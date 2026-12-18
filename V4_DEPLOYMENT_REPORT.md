# CloudVault V4 — Live Cloud Deployment & Verification Report

**Date:** December 19, 2026  
**Verdict:** **BLOCKED** *(awaiting user authentication and payment-method decision for object storage)*

---

## 1. Blockers Identified (Task 1)

1. **Cloudflare R2 Requires a Payment Method:**
   - Verified via official Cloudflare documentation: activating **Cloudflare R2** (even for the $0/mo 10 GB free tier) **requires a credit card / payment method on file** in the Cloudflare dashboard for KYC and usage-based overage billing.
   - **No-Card Alternatives (100% compatible with CloudVault's existing `MinioClient` + `application-cloud.properties`, zero code changes):**
     - **Backblaze B2:** 10 GB free storage, 1 GB/day free egress, S3-compatible API (`https://s3.<region>.backblazeb2.com`), **no credit card required**.
     - **Supabase Storage (S3 Protocol):** 1 GB free storage, **no credit card required**.
2. **No Authenticated Cloud CLIs or Sessions Present:**
   - Checked local environment: `wrangler`, `render`, `neonctl`, `gh`, and `aws` are not installed/authenticated.
   - Provisioning **Neon PostgreSQL**, **Object Storage (R2 or Backblaze B2)**, **Render**, and **Cloudflare Pages** requires manual browser login / GitHub OAuth authorization by the account owner.

---

## 2. Verified 2026 Provider Limits & Billing Requirements

| Layer | Provider | 2026 Free-Tier Limits | Credit Card Required? | Monthly Cost |
|---|---|---|---|---|
| **Frontend** | **Cloudflare Pages** | Unlimited bandwidth & static requests, 500 builds/mo, 25 MiB max asset | No | **$0** |
| **Backend** | **Render Free Web Service** | 512 MiB RAM, 0.1 CPU, 750 hrs/mo, 5 GB/mo egress, sleeps after 15m idle (~60s cold start) | No | **$0** |
| **Database** | **Neon PostgreSQL Free** | 1 GB storage, 100 CU-hours/mo, scale-to-zero after 5m idle, 5 GB egress | No | **$0** |
| **Object Storage** | **Cloudflare R2** *(or Backblaze B2)* | R2: 10 GB-mo, 1M Class A, 10M Class B, $0 egress. B2: 10 GB, 1 GB/day egress | **R2: Yes** / **B2: No** | **$0** |

---

## 3. Manual Actions Required from You to Unblock V4

1. **Choose Object Storage & Provision:**
   - Either add a payment method to activate **Cloudflare R2** (create private bucket `cloudvault-prod` + scoped Object Read & Write API token), **or** create a free **Backblaze B2** private bucket (`cloudvault-prod`) + S3-compatible Application Key (no card required).
2. **Provision Neon PostgreSQL:**
   - Log in to Neon -> create project `cloudvault` -> copy JDBC URL (`jdbc:postgresql://<host>/<db>?sslmode=require`), username, and password.
3. **Deploy Backend on Render:**
   - Connect GitHub repo `patilmrugesh/CloudVault` (`main` branch, Root Directory `backend`, Runtime `Docker`, Dockerfile `./Dockerfile`, Health Check Path `/api/health`).
   - Set environment variables (names only):
     - `SPRING_PROFILES_ACTIVE=cloud`
     - `PORT=8080`
     - `JAVA_TOOL_OPTIONS=-Xmx192m -Xms128m -XX:MaxMetaspaceSize=112m -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError`
     - `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`
     - `MINIO_URL`, `MINIO_ACCESS_KEY`, `MINIO_SECRET_KEY`, `MINIO_BUCKET`, `R2_REGION` (`auto` for R2, or B2 region e.g. `us-west-004`)
     - `JWT_SECRET` *(fresh 64-char random)*, `APP_DEDUP_KEY` *(fresh `openssl rand -base64 32`)*
     - `APP_BASE_URL`, `CORS_ALLOWED_ORIGINS`
     - `APP_AUTH_ALLOW_REGISTRATION`, `APP_AUTH_INVITE_CODE` *(optional)*
     - `RATE_LIMIT_ENABLED=true`, `RATE_LIMIT_AUTH_PER_MIN=20`, `RATE_LIMIT_AI_PER_MIN=10`
     - `APP_AI_ENABLED=true`, `AI_BASE_URL=https://api.groq.com/openai`, `AI_MODEL=llama-3.1-8b-instant`, `AI_API_KEY=<your-free-groq-api-key>`
4. **Generate Free Groq API Key (No Credit Card Required):**
   - Sign in at `https://console.groq.com/keys` -> create a free API key -> set it as `AI_API_KEY` on Render (never expose it in frontend `VITE_*` variables).
   - *(Alternative: Google Gemini free tier via `AI_BASE_URL=https://generativelanguage.googleapis.com/v1beta/openai`, `AI_MODEL=gemini-2.5-flash`.)*
5. **Deploy Frontend on Cloudflare Pages:**
   - Connect `patilmrugesh/CloudVault` (`main` branch, Root Directory `frontend`, Build Command `npm ci && npm run build`, Output Directory `dist`).
   - Set `VITE_API_BASE_URL` to your Render backend URL, then update `CORS_ALLOWED_ORIGINS` on Render to your `https://<project>.pages.dev` URL.
5. **Share the Live URLs:**
   - Once deployed, share the Render backend URL and Cloudflare Pages frontend URL so I can run **Tasks 5 & 6** (live E2E verification, cold-start & warm cloud benchmarks, and final `V4_DEPLOYMENT_REPORT.md` update).

---

## 4. Deployed Commit & Sync Status

- **Monorepo (`https://github.com/patilmrugesh/CloudVault.git`, `main`):** Synced with `spring-ai-starter-model-openai` (Groq/Gemini free-tier compatible, 8,000-char context bound, 45s timeout, graceful error fallback). AI-enabled 512 MiB container (`-Xmx192m`) measured `195.4 MiB / 512 MiB` at startup. All 14 backend tests & frontend lint/build verified.
- **Backup Branch (`master`):** Preserved at `578c3ca` until V4 deployment is verified and you approve deletion.
