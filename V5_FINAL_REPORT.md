# CloudVault V5 — Final Release Report

**Date:** December 19, 2026  
**Final Status:** **PARTIALLY VERIFIED** *(Storage, security, PDF, deduplication, sharing, 1/10 MiB cloud transfers, post-AI Metaspace stability, and local V1–V3 benchmarks/tests **VERIFIED**; live Groq LLM text blocked — returned graceful fallback)*

### Live Groq Final Verification (`2026-12-19T11:06Z`)
- **Stability & CORS:** `SUMMARY` (`200`, `6.64s`), `DETAILED_NOTES` (`200`, `1.20s`), and `QUESTION` (`200`, `0.45s`) all returned `Access-Control-Allow-Origin: https://cloudvault-mrugesh.pages.dev` without crashing the JVM, and `GET /api/health` returned `200 {"status":"UP"}` (`0.33s`) afterward.
- **Exact Blocker:** Groq returned the graceful fallback (`"AI service is temporarily unavailable or rate-limited. Core file storage remains operational."`) for all three actions (`benchmarks/results/cloud/groq_final_verify.json`). Release tag `v1.0.0` was **not** created; verify Render `AI_ENABLED`, `AI_BASE_URL=https://api.groq.com/openai/v1`, `AI_API_KEY`, `AI_MODEL`, and Render logs for the upstream Groq status code.

---

## 1. End-to-End Engineering Summary (V0–V5)

- **V0–V1 (Audit & Reproducible Baseline):** Audited repository, fixed Docker Compose networking, externalized secrets, fixed frontend ESLint error, and captured pre-optimization baseline (`51` SQL queries and `352.83 MiB` peak JVM heap for 50 MiB local download).
- **V2 (Storage Correctness & Performance):** Implemented `StreamingResponseBody` + bounded 4-chunk (`8 MiB`) sliding window, single JOIN chunk projection (`51 → 2` SQL queries, **-96.1%**), atomic PostgreSQL `ON CONFLICT` deduplication, pessimistic resumable upload locking, and delete-after-share FK fix. Local 50 MiB download heap dropped **64.8%** (`352.83 → 124.10 MiB`) and isolated throughput improved **45.2%** (`54.86 → 79.68 MiB/s`; `213.37 MiB/s` for 10 MiB resumable downloads).
- **V3 (Security & Cloud Readiness):** Added generation-specific S3 keys (`dedup/<sha256>/<uuid>`) to eliminate `afterCommit` delete races, locked `/api/ai/**` and `/api/rag/**` behind JWT + ownership checks, added `RateLimitFilter`, filename validation, account quotas, `application-cloud.properties`, and 14 passing unit/integration tests.
- **V4–V5 (Cloud Deployment, Memory Trim & Final Docs):** Deployed across Cloudflare Pages (`https://cloudvault-mrugesh.pages.dev`), Render Free (`https://cloudvault-backend-7yrd.onrender.com`), Neon PostgreSQL, Backblaze B2, and Groq. Fixed `Register.tsx` invite code field, `CorsFilter` async/error `DispatcherType`s, and trimmed unused Maven dependencies / Spring AI auto-configs (**-21.5%** idle Metaspace: `58.14 → 45.62 MB`). Updated [README.md](file:///Volumes/study/Projects/cloudvault/README.md), [.env.cloud.example](file:///Volumes/study/Projects/cloudvault/.env.cloud.example), [RESUME_AND_INTERVIEW.md](file:///Volumes/study/Projects/cloudvault/RESUME_AND_INTERVIEW.md), and [V4_DEPLOYMENT_REPORT.md](file:///Volumes/study/Projects/cloudvault/V4_DEPLOYMENT_REPORT.md).

---

## 2. Repository & Branch Status

- **Repository:** `https://github.com/patilmrugesh/CloudVault.git`
- **Default Branch:** `main` (all V1–V5 changes consolidated and synced)
- **Backup Branch:** `master` (preserved intact as requested)
