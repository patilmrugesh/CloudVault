# CloudVault V6 — Privacy-Aware AI & Model Fix Report

**Date:** December 19, 2026  
**Live Frontend:** https://cloudvault-mrugesh.pages.dev  
**Live Backend:** https://cloudvault-backend-7yrd.onrender.com  
**Repository:** https://github.com/patilmrugesh/CloudVault (`main`)

---

## 1. Root Cause of the `gpt-5-mini` Model Regression

- **Cause:** CloudVault uses Spring AI `2.0.1` (`pom.xml`), where `OpenAiChatOptions.DEFAULT_CHAT_MODEL` defaults to `gpt-5-mini`. When `RagService.streamWithGuards()` constructed `new Prompt(promptText, OpenAiChatOptions.builder().maxTokens(...).temperature(...).build())` without explicitly setting `.model(...)` (commit `89b0c5e`), Spring AI overrode `spring.ai.openai.chat.options.model` and sent `model: "gpt-5-mini"` to Groq, triggering `404: The model gpt-5-mini does not exist`. Additionally, `application.properties` and `.env.cloud.example` still had `llama-3.1-8b-instant` as a fallback default.
- **Fix (`a2f08ef`):**
  - Bound `AI_MODEL` as the single source of truth via `app.ai.model=${AI_MODEL:openai/gpt-oss-20b}` and `spring.ai.openai.chat.options.model=${AI_MODEL:openai/gpt-oss-20b}`.
  - Explicitly passed `.model(modelName)` in both `RagService.streamWithGuards()` and `AiService.ask()`.
  - Added safe `@PostConstruct` startup logging of `aiEnabled`, `baseUrl`, `modelName`, and `chatModelPresent` without logging credentials or document content.

---

## 2. Implemented Privacy Safeguards

1. **Per-File Private Mode (`FileMetadata.aiPrivateMode`, default `true`):**
   - Every newly uploaded file defaults to **Private Mode**, prohibiting external AI calls even if backend `/api/ai/documents/{fileId}` endpoints are invoked directly.
2. **Explicit Per-File, Per-Provider Consent (`AiConsent`, `AiConsentService`):**
   - Consent is persisted in `ai_consents` keyed by `(file_id, username, provider="groq", purpose="document_intelligence_v1")`.
   - Enforced on the backend in both `DocumentAiController` and `RagService` before indexing, cache lookup, or Groq API calls.
   - Users can grant or revoke consent at any time via `PUT /api/ai/documents/{fileId}/privacy` or the Document Intelligence workspace.
3. **Configurable PII Redaction (`PiiRedactionService`, default `true`):**
   - Deterministic regex + Luhn-checked redaction masks emails (`[REDACTED_EMAIL]`), phone numbers (`[REDACTED_PHONE]`), government IDs such as SSN/PAN/Aadhaar/passport labels (`[REDACTED_GOV_ID]`), payment cards (`[REDACTED_CARD]`), and bearer/API tokens (`[REDACTED_SECRET]`) before sending retrieved context or Q&A queries to Groq.
4. **Data Minimization & Derived-Data Cleanup (`FileService.deleteFile`):**
   - Q&A sends only top-ranked + neighboring chunks (`<= 7,000` chars); summaries/notes send representative sampled chunks (`<= 8,000` / `<= 9,500` chars) without filenames or account metadata.
   - Deleting a file now transactionally deletes `cloudvault_text_chunks`, `ai_history`, and `ai_consents` in addition to `share_tokens`, `file_chunk_map`, `file_metadata`, and unreferenced object-storage chunks.

---

## 3. Data Flow & Trust Boundaries

1. **In Transit:** Client ↔ Cloudflare Pages / Render Backend uses **HTTPS**; Backend ↔ Groq uses **HTTPS**.
2. **At Rest (File Payloads):** Backend encrypts 2 MiB chunks server-side with **AES-256-GCM** (per-chunk 96-bit IVs) before storing in Backblaze B2 / MinIO.
3. **Derived Data (Plaintext in PostgreSQL):** When AI indexing/analysis is authorized, extracted text chunks (`cloudvault_text_chunks`), `ai_history`, and `ai_consents` are stored in PostgreSQL protected by JWT authentication, per-user ownership checks, and Neon TLS/storage controls — **not** application-level AES-256-GCM encryption.
4. **External Inference (Groq):** Decrypted, PII-redacted excerpts leave CloudVault over HTTPS to Groq (`openai/gpt-oss-20b`). Free-tier Groq API calls may be subject to Groq retention policies unless Zero Data Retention is explicitly enabled on the Groq account.

---

## 4. Remaining Privacy Limitations

- Automated regex/Luhn PII redaction reduces exposure risk but **cannot guarantee complete anonymization** (e.g., unstructured person names or context-specific identifiers).
- Existing files uploaded prior to this migration receive `ai_private_mode = true` via column default, while any previously created `cloudvault_text_chunks` or `ai_history` rows remain in PostgreSQL until the file is deleted.
- CloudVault does **not** provide client-side encryption or zero-knowledge storage (encryption keys are managed server-side).

---

## 5. Verification Results

- **Backend Unit Tests:** `./mvnw -q test -Dtest=RagServiceTest,EncryptionServiceTest,PrivacyAndCleanupTest` — **passed** (0 failures).
- **Frontend Build & Lint:** `npm run lint && npm run build` — **passed** (0 errors).
- **Live Render Verification (`3a02cf9`, [v6_privacy_live_verify.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/cloud/v6_privacy_live_verify.json)):**
  - Default file privacy (`GET /privacy`): `200`, `aiPrivateMode=true`, `piiRedactionEnabled=true`, `consentGranted=false`, `model="openai/gpt-oss-20b"`.
  - Private-mode AI call (`POST /api/ai/documents/{id}`): `403 AI_PRIVATE_MODE`.
  - Missing-consent AI call: `403 AI_CONSENT_REQUIRED`.
  - Cross-user privacy access: `403 Access denied`.
  - Consented `SUMMARY` (`200`, `36.13s`) & `QUESTION` (`200`, `4.95s`): live Groq response returned `[REDACTED_EMAIL]` and `[REDACTED_GOV_ID]` — fictional PII was masked before Groq inference.
  - Revoked consent AI call: `403 AI_CONSENT_REQUIRED`.
  - Post-delete check (`DELETE` -> `GET /privacy`): `200` -> `404`; post-AI `/api/health`: `200 {"status":"UP"}` (`1.23s`).

---

## 6. Commits & Manual Configuration

- `a2f08ef` — `fix Groq model configuration`
- `3a02cf9` (4 commits) — `enforce document AI consent and private mode`, `redact sensitive context before AI requests`, `clean up derived document data`, `add privacy controls to document workspace`
- **Render Environment:** Ensure `APP_AI_ENABLED=true`, `AI_BASE_URL=https://api.groq.com/openai/v1`, and `AI_MODEL=openai/gpt-oss-20b` remain set on Render.
