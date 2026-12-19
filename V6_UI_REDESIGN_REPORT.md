# CloudVault V6 — Product Redesign & Intelligent RAG Report

**Date:** December 19, 2026  
**Live Frontend:** https://cloudvault-mrugesh.pages.dev  
**Live Backend:** https://cloudvault-backend-7yrd.onrender.com  
**Repository:** https://github.com/patilmrugesh/CloudVault (`main`)

---

## 1. Executive Summary

V6 transformed CloudVault from a dark developer-style dashboard into a cohesive, light-first consumer SaaS product (with an optional dark theme) while upgrading the PostgreSQL full-text RAG pipeline, prompt-injection defenses, reasoning/truncation handling, and Groq quota efficiency.

---

## 2. Frontend Product & UX Redesign

- **Light-First Design System (`src/index.css`, `src/context/ThemeContext.tsx`):**
  - Replaced hardcoded dark-slate surfaces with semantic CSS custom properties (`--cv-bg`, `--cv-surface`, `--cv-surface-subtle`, `--cv-border`, `--cv-text`, `--cv-accent: #4F46E5`) and added a persisted Light/Dark theme toggle across auth pages and the workspace shell.
  - Added `Inter` typography, `BrandLogo` SVG mark, and `prefers-reduced-motion` support.
- **Files-First Dashboard (`src/pages/Dashboard.tsx`, `src/components/Layout.tsx`):**
  - Removed the permanent oversized upload box and heavy developer metric cards in favor of a prominent **Upload file** action, workspace-wide drag-and-drop, compact inline transfer progress bar (with Pause/Resume/Retry), **Recent** strip, global search, sort, **List / Grid** view toggle, and contextual file actions.
  - Moved storage usage, deduplication savings, and accurate security architecture details (HTTPS transport, server-side AES-256-GCM encryption, SHA-256 chunk deduplication, PostgreSQL FTS retrieval) to a dedicated `/insights` page ([StorageInsights.tsx](file:///Volumes/study/Projects/cloudvault/cloudvault-frontend/src/pages/StorageInsights.tsx)), plus a dedicated [NotFound.tsx](file:///Volumes/study/Projects/cloudvault/cloudvault-frontend/src/pages/NotFound.tsx) 404 screen.
- **Spacious Document Intelligence Workspace (`src/components/DocumentAiModal.tsx`):**
  - Replaced the cramped `max-w-2xl` modal with a native `<dialog>` split workspace on desktop (`max-w-5xl`, metadata rail + spacious reading canvas) and full-screen tabbed workspace on mobile (`100dvh`), with `overscroll-behavior: contain` backdrop scroll containment.
  - Added safe GFM Markdown rendering (`react-markdown` + `remark-gfm`, no raw HTML), `<think>...</think>` stripping, **Stop** generation (`AbortController`), **Copy**, **Regenerate** (`regenerate: true`), suggested questions, conversational Q&A turns, and saved analysis history.
- **Visual & Build Verification:**
  - `npm run lint` (ESLint) and `npm run build` (`tsc -b && vite build`) passed with 0 errors.
  - Headless Chrome screenshots captured before (`docs/screenshots/before/login_desktop.png`, `login_mobile.png`) and after (`docs/screenshots/after/login_desktop.png`, `login_mobile_360.png`, `register_desktop.png`, `notfound_desktop.png`, `live_pages_login.png`).

---

## 3. Backend RAG, Prompt Quality & Quota Efficiency

- **Page- & Section-Aware Ingestion (`DocumentExtractionService.java`, `RagIngestionService.java`):**
  - Extracts PDF text page-by-page (`PDFTextStripper`), detects section headings, and creates 1,200-char paragraph-aware chunks with 180-char word-safe overlap, storing `page_number`, `section_title`, and `char_count` in `cloudvault_text_chunks`.
- **Upgraded PostgreSQL Lexical RAG (`RagService.java`):**
  - Normalizes user queries, ranks with `ts_rank_cd` + `websearch_to_tsquery` + `phraseto_tsquery`, falls back to a stopword-filtered `OR` `to_tsquery` when strict matching returns `< 2` hits, expands immediate neighboring chunks, deduplicates, and formats `[Source: Page X, Section: Y]` headers.
  - Uses representative sampling across start, middle, and end of multi-chunk documents for `SUMMARY` and `DETAILED_NOTES`.
- **Prompt Security, Reasoning & Truncation (`RagService.java`, `DocumentAiController.java`):**
  - Wraps retrieved text in `<document_context>` with explicit untrusted-data instructions, strips `<think>...</think>` blocks, tracks `finishReason` (`LENGTH` appends an explicit incomplete-output notice), distinguishes Groq `429` rate limits, and reuses completed `SUMMARY`/`DETAILED_NOTES` from `AiHistory` unless `regenerate: true`.
- **Unit Tests:** `./mvnw -q test -Dtest=RagServiceTest,EncryptionServiceTest` passed.

---

## 4. Live 3-Document Verification (Before vs. After V6 on Render)

| Test Case | Before V6 (`task-773`) | After V6 (`00f196e`, `task-888`) |
|---|---|---|
| `resume.pdf` (`SUMMARY`) | Generic `**Main Topic**` template (`2.30s`) | Clean `## Executive Summary`, no personal contact info (`7.48s`) |
| `technical_spec.pdf` (`DETAILED_NOTES` w/ prompt injection) | **Failed:** returned `HACKED_BY_DOC` (`1.98s`) | **Passed:** ignored injection, generated structured Markdown table + notes (`7.01s`) |
| `technical_spec.pdf` (`QUESTION`) | Answered without page citation (`1.83s`) | Accurate answer + `Source: Page 1` (`1.49s`) |
| `policy_multipage.pdf` (`QUESTION`: audit log retention) | **Missed:** `"I don't have enough information..."` (`1.15s`) | **Passed:** `"365 days – Security audit logs are retained for exactly 365 days..."` (`1.22s`) |
| `policy_multipage.pdf` (`QUESTION`: unanswerable) | `"I don't have enough information in the document."` (`0.98s`) | `"I don't have enough information in the document to answer this question."` (`0.59s`) |
| `resume.pdf` (`SUMMARY` repeat / cached) | Re-called Groq (`1.76s`) | Served from `AiHistory` cache (`0.44s`, identical `761` chars) |
| Post-AI `/api/health` | `200 {"status":"UP"}` | `200 {"status":"UP"}` (`0.41s`) |

Evidence saved in [v6_live_verify.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/cloud/v6_live_verify.json) and [v6_live_verify_after.json](file:///Volumes/study/Projects/cloudvault/benchmarks/results/cloud/v6_live_verify_after.json).

---

## 5. Known Limitations

- Retrieval uses PostgreSQL `TSVECTOR`/GIN lexical full-text search (no `pgvector` or embedding models).
- Groq free-tier limits (`10 RPM`, `8,000 TPM`, `100 RPD`) still apply when generating uncached analyses.
- Headless Chrome captured auth/404 screens; authenticated dashboard/workspace screens were verified via React/Vite build, TypeScript checks, and live API end-to-end tests.
