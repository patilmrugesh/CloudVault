# CloudVault — Benchmark Environment

**Date:** December 19, 2026  
**Benchmarked Git Commit:** `f5f6202fbd395d1a23f2993735d22062b7382c09` (`main`)  

## 1. Local Docker Benchmark Host

- **Hardware:** Apple M5, 16 GiB physical RAM (`17,179,869,184` bytes)
- **Operating System:** macOS `27.2.1` (`BuildVersion 26B131`), `aarch64`
- **Docker Engine:** `29.4.3`, Docker Desktop VM allocated `10` CPUs, `7.75 GiB` RAM (`8,321,712,128` bytes)
- **Java / Spring Boot:** OpenJDK `25.0.2` (`eclipse-temurin:25-jdk`), Spring Boot `4.0.6`, Spring AI `2.0.1`
- **Database:** PostgreSQL `16.14` (`postgres:16`, Debian `aarch64`)
- **Object Storage:** MinIO `RELEASE.2025-09-07T16-13-09Z` (`minio/minio`, local S3-compatible endpoint `http://minio:9000`)
- **AI Mode (Local Storage Benchmarks):** `APP_AI_ENABLED=false` (external LLM disabled during storage/concurrency runs)
- **Backend Storage Tuning (Unconstrained):** `upload-workers=4`, `download-workers=4`, `queue-capacity=32`, `max-inflight-upload-chunks=8`, `download-window-size=4`, `max-file-size-bytes=104857600` (100 MiB), `max-user-storage-bytes=524288000` (500 MiB)
- **Backend Tuning (512 MiB Constrained Container):** `--memory=512m --memory-swap=512m --cpus=0.5`, `JAVA_TOOL_OPTIONS="-Xmx160m -Xms64m -XX:MaxMetaspaceSize=160m -XX:+UseG1GC -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m -XX:+ExitOnOutOfMemoryError"`, `STORAGE_UPLOAD_WORKERS=2`, `STORAGE_DOWNLOAD_WORKERS=2`, `STORAGE_DOWNLOAD_WINDOW_SIZE=2`

## 2. Live Cloud Deployment (Separate Verification Environment)

- **Frontend:** Cloudflare Pages (`https://cloudvault-mrugesh.pages.dev`)
- **Backend:** Render Free Docker Web Service (`https://cloudvault-backend-7yrd.onrender.com`, 512 MiB RAM limit, `cloud` profile)
- **Database:** Neon PostgreSQL (TLS)
- **Object Storage:** Backblaze B2 (private bucket via S3-compatible API)
- **AI Provider:** Groq (`openai/gpt-oss-20b` via `https://api.groq.com/openai/v1`, `APP_AI_ENABLED=true`)
