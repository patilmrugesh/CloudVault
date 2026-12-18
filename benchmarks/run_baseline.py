#!/usr/bin/env python3
"""
CloudVault V1 Baseline Benchmark Suite
======================================
Lightweight, zero-external-dependency Python 3 benchmark harness for measuring:
- Smoke tests (Auth, Upload, Download, Share Link, Revoke, Delete)
- Direct multipart upload & download (1, 10, 50 MiB; 1 & 3 concurrent users)
- Resumable chunked upload (2 MiB chunks) & download (1, 10, 50 MiB; 1 & 3 concurrent users)
- Deduplication-hit vs unique-content workload
- Interrupted upload recovery & SHA-256 integrity verification
- Peak JVM heap (jstat) and container memory (docker stats)

Saves raw_trials.csv and summary.json to the specified output directory.
"""

import argparse
import concurrent.futures
import csv
import hashlib
import http.client
import json
import math
import os
import random
import statistics
import subprocess
import threading
import time
import urllib.parse
import uuid
from datetime import datetime, timezone

CHUNK_SIZE = 2 * 1024 * 1024  # 2 MiB (matches ResumableUploadController)


def gen_bytes(size_bytes: int, seed: int) -> bytes:
    rng = random.Random(seed)
    return rng.randbytes(size_bytes)


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def percentile(values, p: float):
    if not values:
        return None
    s = sorted(values)
    k = (len(s) - 1) * (p / 100.0)
    f = math.floor(k)
    c = math.ceil(k)
    if f == c:
        return round(s[int(k)], 3)
    return round(s[f] + (s[c] - s[f]) * (k - f), 3)


def http_json(base_url: str, method: str, path: str, body=None, token: str = None, timeout: int = 120):
    parsed = urllib.parse.urlparse(base_url)
    conn_cls = http.client.HTTPSConnection if parsed.scheme == "https" else http.client.HTTPConnection
    conn = conn_cls(parsed.hostname, parsed.port or (443 if parsed.scheme == "https" else 80), timeout=timeout)
    headers = {}
    payload = None
    if body is not None:
        payload = json.dumps(body).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    try:
        conn.request(method, path, body=payload, headers=headers)
        resp = conn.getresponse()
        raw = resp.read()
        return resp.status, raw.decode("utf-8", errors="replace")
    finally:
        conn.close()


def http_multipart(base_url: str, method: str, path: str, field_name: str, filename: str, data: bytes,
                   content_type: str = "application/octet-stream", token: str = None, timeout: int = 180):
    parsed = urllib.parse.urlparse(base_url)
    conn_cls = http.client.HTTPSConnection if parsed.scheme == "https" else http.client.HTTPConnection
    conn = conn_cls(parsed.hostname, parsed.port or (443 if parsed.scheme == "https" else 80), timeout=timeout)
    boundary = f"----CloudVaultBench{uuid.uuid4().hex}"
    head = (
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="{field_name}"; filename="{filename}"\r\n'
        f"Content-Type: {content_type}\r\n\r\n"
    ).encode("utf-8")
    tail = f"\r\n--{boundary}--\r\n".encode("utf-8")
    body = head + data + tail
    headers = {
        "Content-Type": f"multipart/form-data; boundary={boundary}",
        "Content-Length": str(len(body)),
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    try:
        conn.request(method, path, body=body, headers=headers)
        resp = conn.getresponse()
        raw = resp.read()
        return resp.status, raw.decode("utf-8", errors="replace")
    finally:
        conn.close()


def http_download(base_url: str, path: str, token: str = None, timeout: int = 180):
    parsed = urllib.parse.urlparse(base_url)
    conn_cls = http.client.HTTPSConnection if parsed.scheme == "https" else http.client.HTTPConnection
    conn = conn_cls(parsed.hostname, parsed.port or (443 if parsed.scheme == "https" else 80), timeout=timeout)
    headers = {}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    try:
        conn.request("GET", path, headers=headers)
        resp = conn.getresponse()
        raw = resp.read()
        return resp.status, raw
    finally:
        conn.close()


class ResourceMonitor:
    """Polls docker stats & JVM jstat heap usage in background during a workload."""

    def __init__(self, container_name: str = "cloudvault-backend-1", interval: float = 0.5):
        self.container_name = container_name
        self.interval = interval
        self._stop = threading.Event()
        self._thread = None
        self.peak_container_mem_mib = 0.0
        self.peak_cpu_pct = 0.0
        self.peak_jvm_heap_mib = 0.0
        self.samples = 0

    @staticmethod
    def _parse_mem_mib(mem_str: str) -> float:
        # e.g. "312.5MiB / 7.65GiB"
        part = mem_str.split("/")[0].strip()
        if part.endswith("GiB"):
            return float(part[:-3]) * 1024.0
        if part.endswith("MiB"):
            return float(part[:-3])
        if part.endswith("KiB"):
            return float(part[:-3]) / 1024.0
        return 0.0

    def _poll_once(self):
        try:
            out = subprocess.check_output(
                ["docker", "stats", "--no-stream", "--format", "{{.MemUsage}}|{{.CPUPerc}}", self.container_name],
                stderr=subprocess.DEVNULL, text=True, timeout=3
            ).strip()
            if "|" in out:
                mem_part, cpu_part = out.split("|", 1)
                mem_mib = self._parse_mem_mib(mem_part)
                cpu_pct = float(cpu_part.strip().rstrip("%") or 0.0)
                self.peak_container_mem_mib = max(self.peak_container_mem_mib, mem_mib)
                self.peak_cpu_pct = max(self.peak_cpu_pct, cpu_pct)
        except Exception:
            pass

        try:
            jstat_out = subprocess.check_output(
                ["docker", "exec", self.container_name, "jstat", "-gc", "1"],
                stderr=subprocess.DEVNULL, text=True, timeout=3
            ).strip().splitlines()
            if len(jstat_out) >= 2:
                cols = jstat_out[0].split()
                vals = [float(x) for x in jstat_out[1].split()]
                m = dict(zip(cols, vals))
                # S0U + S1U + EU + OU in KB
                heap_kb = m.get("S0U", 0.0) + m.get("S1U", 0.0) + m.get("EU", 0.0) + m.get("OU", 0.0)
                self.peak_jvm_heap_mib = max(self.peak_jvm_heap_mib, heap_kb / 1024.0)
        except Exception:
            pass
        self.samples += 1

    def _run(self):
        while not self._stop.is_set():
            self._poll_once()
            self._stop.wait(self.interval)

    def start(self):
        self._stop.clear()
        self._thread = threading.Thread(target=self._run, daemon=True)
        self._thread.start()

    def stop(self):
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=5)
        return {
            "samples": self.samples,
            "peak_container_mem_mib": round(self.peak_container_mem_mib, 2),
            "peak_jvm_heap_mib": round(self.peak_jvm_heap_mib, 2),
            "peak_cpu_pct": round(self.peak_cpu_pct, 2),
        }


def register_and_login(base_url: str, username: str, password: str) -> str:
    http_json(base_url, "POST", "/api/auth/register", {"username": username, "password": password})
    status, body = http_json(base_url, "POST", "/api/auth/login", {"username": username, "password": password})
    if status != 200:
        raise RuntimeError(f"Login failed for {username}: status={status} body={body}")
    return json.loads(body)["token"]


def run_smoke_test(base_url: str, token: str) -> dict:
    payload = b"CloudVault V1 smoke test payload - deterministic verification."
    expected_hash = sha256_hex(payload)

    st, up_body = http_multipart(base_url, "POST", "/api/files/upload", "file", "smoke.txt", payload, "text/plain", token)
    if st != 200 or "ID:" not in up_body:
        return {"passed": False, "step": "upload", "status": st, "body": up_body}
    file_id = int(up_body.split("ID:")[-1].strip())

    st_list, list_body = http_json(base_url, "GET", "/api/files/list", token=token)
    if st_list != 200:
        return {"passed": False, "step": "list", "status": st_list, "body": list_body}

    st_dl, dl_bytes = http_download(base_url, f"/api/files/download/{file_id}", token=token)
    if st_dl != 200 or sha256_hex(dl_bytes) != expected_hash:
        return {"passed": False, "step": "download", "status": st_dl, "hash_match": sha256_hex(dl_bytes) == expected_hash}

    st_share, share_body = http_json(base_url, "POST", "/api/share/create", {"fileId": file_id, "ttlMinutes": 5}, token=token)
    if st_share != 200:
        return {"passed": False, "step": "share_create", "status": st_share, "body": share_body}
    share_url = json.loads(share_body)["shareUrl"]
    share_token = share_url.rstrip("/").split("/")[-1]

    st_sdl, sdl_bytes = http_download(base_url, f"/api/share/{share_token}")
    if st_sdl != 200 or sha256_hex(sdl_bytes) != expected_hash:
        return {"passed": False, "step": "share_download", "status": st_sdl}

    st_rev, _ = http_json(base_url, "DELETE", f"/api/share/{share_token}", token=token)
    st_after_rev, _ = http_download(base_url, f"/api/share/{share_token}")
    st_del, _ = http_json(base_url, "DELETE", f"/api/files/{file_id}", token=token)

    return {
        "passed": st_rev == 200 and st_after_rev == 403 and st_del == 200,
        "upload_status": st,
        "list_status": st_list,
        "download_status": st_dl,
        "share_download_status": st_sdl,
        "share_revoke_status": st_rev,
        "share_after_revoke_status": st_after_rev,
        "delete_status": st_del,
        "sha256_verified": True,
    }


def single_direct_trial(base_url: str, token: str, size_mib: int, seed: int, phase: str, trial_num: int,
                        concurrency: int, cleanup: bool = True) -> dict:
    size_bytes = size_mib * 1024 * 1024
    data = gen_bytes(size_bytes, seed)
    expected_hash = sha256_hex(data)
    row = {
        "workload": "direct_multipart",
        "size_mib": size_mib,
        "concurrency": concurrency,
        "phase": phase,
        "trial": trial_num,
        "upload_status": None,
        "download_status": None,
        "upload_ms": None,
        "upload_mib_s": None,
        "download_ms": None,
        "download_mib_s": None,
        "sha256_match": False,
        "error": "",
    }
    file_id = None
    try:
        t0 = time.perf_counter()
        st, body = http_multipart(base_url, "POST", "/api/files/upload", "file", f"bench_{size_mib}m_{seed}.bin",
                                  data, "application/octet-stream", token)
        t1 = time.perf_counter()
        row["upload_status"] = st
        row["upload_ms"] = round((t1 - t0) * 1000.0, 3)
        if st != 200 or "ID:" not in body:
            row["error"] = f"upload_failed status={st} body={body[:200]}"
            return row
        row["upload_mib_s"] = round(size_mib / (t1 - t0), 3)
        file_id = int(body.split("ID:")[-1].strip())

        t2 = time.perf_counter()
        dl_st, dl_bytes = http_download(base_url, f"/api/files/download/{file_id}", token=token)
        t3 = time.perf_counter()
        row["download_status"] = dl_st
        row["download_ms"] = round((t3 - t2) * 1000.0, 3)
        if dl_st != 200:
            row["error"] = f"download_failed status={dl_st}"
            return row
        row["download_mib_s"] = round(size_mib / (t3 - t2), 3)
        row["sha256_match"] = (sha256_hex(dl_bytes) == expected_hash)
        if not row["sha256_match"]:
            row["error"] = "sha256_mismatch"
    except Exception as e:
        row["error"] = f"exception: {type(e).__name__}: {e}"
    finally:
        if cleanup and file_id is not None:
            try:
                http_json(base_url, "DELETE", f"/api/files/{file_id}", token=token)
            except Exception:
                pass
    return row


def single_resumable_trial(base_url: str, token: str, size_mib: int, seed: int, phase: str, trial_num: int,
                           concurrency: int, workload_name: str = "resumable_unique", cleanup: bool = True) -> dict:
    size_bytes = size_mib * 1024 * 1024
    data = gen_bytes(size_bytes, seed)
    expected_hash = sha256_hex(data)
    row = {
        "workload": workload_name,
        "size_mib": size_mib,
        "concurrency": concurrency,
        "phase": phase,
        "trial": trial_num,
        "upload_status": None,
        "download_status": None,
        "upload_ms": None,
        "upload_mib_s": None,
        "download_ms": None,
        "download_mib_s": None,
        "sha256_match": False,
        "error": "",
    }
    file_id = None
    try:
        t0 = time.perf_counter()
        st_init, init_body = http_json(base_url, "POST", "/api/files/upload/init", {
            "filename": f"resumable_{size_mib}m_{seed}.bin",
            "contentType": "application/octet-stream",
            "totalSize": size_bytes,
        }, token=token)
        if st_init != 200:
            row["upload_status"] = st_init
            row["error"] = f"init_failed status={st_init} body={init_body[:200]}"
            return row
        init_json = json.loads(init_body)
        session_id = init_json["sessionId"]
        total_chunks = init_json["totalChunks"]

        for idx in range(total_chunks):
            chunk = data[idx * CHUNK_SIZE:(idx + 1) * CHUNK_SIZE]
            st_c, c_body = http_multipart(
                base_url, "PUT", f"/api/files/upload/chunk?sessionId={session_id}&chunkIndex={idx}",
                "chunk", f"chunk_{idx}.bin", chunk, "application/octet-stream", token
            )
            if st_c != 200:
                row["upload_status"] = st_c
                row["error"] = f"chunk_{idx}_failed status={st_c} body={c_body[:200]}"
                return row

        st_commit, commit_body = http_json(base_url, "POST", f"/api/files/upload/{session_id}/commit", {}, token=token)
        t1 = time.perf_counter()
        row["upload_status"] = st_commit
        row["upload_ms"] = round((t1 - t0) * 1000.0, 3)
        if st_commit != 200:
            row["error"] = f"commit_failed status={st_commit} body={commit_body[:200]}"
            return row
        row["upload_mib_s"] = round(size_mib / (t1 - t0), 3)
        file_id = json.loads(commit_body)["fileId"]

        t2 = time.perf_counter()
        dl_st, dl_bytes = http_download(base_url, f"/api/files/download/{file_id}", token=token)
        t3 = time.perf_counter()
        row["download_status"] = dl_st
        row["download_ms"] = round((t3 - t2) * 1000.0, 3)
        if dl_st != 200:
            row["error"] = f"download_failed status={dl_st}"
            return row
        row["download_mib_s"] = round(size_mib / (t3 - t2), 3)
        row["sha256_match"] = (sha256_hex(dl_bytes) == expected_hash)
        if not row["sha256_match"]:
            row["error"] = "sha256_mismatch"
    except Exception as e:
        row["error"] = f"exception: {type(e).__name__}: {e}"
    finally:
        if cleanup and file_id is not None:
            try:
                http_json(base_url, "DELETE", f"/api/files/{file_id}", token=token)
            except Exception:
                pass
    return row


def run_interrupted_recovery_test(base_url: str, token: str, size_mib: int = 10) -> dict:
    size_bytes = size_mib * 1024 * 1024
    data = gen_bytes(size_bytes, seed=999001)
    expected_hash = sha256_hex(data)
    st_init, init_body = http_json(base_url, "POST", "/api/files/upload/init", {
        "filename": f"recovery_{size_mib}m.bin",
        "contentType": "application/octet-stream",
        "totalSize": size_bytes,
    }, token=token)
    if st_init != 200:
        return {"passed": False, "error": f"init failed {st_init}"}
    session_id = json.loads(init_body)["sessionId"]
    total_chunks = json.loads(init_body)["totalChunks"]
    split_at = total_chunks // 2

    # Phase 1: upload first half
    for idx in range(split_at):
        chunk = data[idx * CHUNK_SIZE:(idx + 1) * CHUNK_SIZE]
        st_c, _ = http_multipart(base_url, "PUT", f"/api/files/upload/chunk?sessionId={session_id}&chunkIndex={idx}",
                                 "chunk", f"chunk_{idx}.bin", chunk, "application/octet-stream", token)
        if st_c != 200:
            return {"passed": False, "error": f"phase1 chunk {idx} failed {st_c}"}

    # Query status after simulated disconnect
    st_stat, stat_body = http_json(base_url, "GET", f"/api/files/upload/{session_id}/status", token=token)
    if st_stat != 200:
        return {"passed": False, "error": f"status failed {st_stat}"}
    uploaded = sorted(json.loads(stat_body)["uploadedChunks"])
    missing = [i for i in range(total_chunks) if i not in uploaded]

    # Phase 2: resume remaining chunks
    t0 = time.perf_counter()
    for idx in missing:
        chunk = data[idx * CHUNK_SIZE:(idx + 1) * CHUNK_SIZE]
        st_c, _ = http_multipart(base_url, "PUT", f"/api/files/upload/chunk?sessionId={session_id}&chunkIndex={idx}",
                                 "chunk", f"chunk_{idx}.bin", chunk, "application/octet-stream", token)
        if st_c != 200:
            return {"passed": False, "error": f"phase2 chunk {idx} failed {st_c}"}

    st_commit, commit_body = http_json(base_url, "POST", f"/api/files/upload/{session_id}/commit", {}, token=token)
    resume_ms = round((time.perf_counter() - t0) * 1000.0, 3)
    if st_commit != 200:
        return {"passed": False, "error": f"commit failed {st_commit} {commit_body}"}
    file_id = json.loads(commit_body)["fileId"]

    dl_st, dl_bytes = http_download(base_url, f"/api/files/download/{file_id}", token=token)
    hash_ok = (dl_st == 200 and sha256_hex(dl_bytes) == expected_hash)
    http_json(base_url, "DELETE", f"/api/files/{file_id}", token=token)
    return {
        "passed": hash_ok and uploaded == list(range(split_at)),
        "total_chunks": total_chunks,
        "uploaded_before_interrupt": uploaded,
        "resumed_chunks": missing,
        "resume_commit_ms": resume_ms,
        "sha256_verified": hash_ok,
    }


def query_chunk_count() -> int:
    try:
        out = subprocess.check_output(
            ["docker", "exec", "postgres", "psql", "-U", "postgres", "-d", "cloudvault", "-t", "-A",
             "-c", "SELECT COUNT(*) FROM chunk_hashes;"],
            stderr=subprocess.DEVNULL, text=True, timeout=5
        ).strip()
        return int(out)
    except Exception:
        return -1


def run_dedup_test(base_url: str, token: str, size_mib: int = 10) -> dict:
    size_bytes = size_mib * 1024 * 1024
    data = gen_bytes(size_bytes, seed=777001)
    before_chunks = query_chunk_count()

    # Upload 1 (unique)
    t0 = time.perf_counter()
    st1, b1 = http_json(base_url, "POST", "/api/files/upload/init", {
        "filename": "dedup_1.bin", "contentType": "application/octet-stream", "totalSize": size_bytes
    }, token=token)
    sid1 = json.loads(b1)["sessionId"]
    n_chunks = json.loads(b1)["totalChunks"]
    for i in range(n_chunks):
        http_multipart(base_url, "PUT", f"/api/files/upload/chunk?sessionId={sid1}&chunkIndex={i}",
                       "chunk", f"c{i}", data[i * CHUNK_SIZE:(i + 1) * CHUNK_SIZE], "application/octet-stream", token)
    _, c1 = http_json(base_url, "POST", f"/api/files/upload/{sid1}/commit", {}, token=token)
    unique_ms = round((time.perf_counter() - t0) * 1000.0, 3)
    fid1 = json.loads(c1)["fileId"]
    after_first_chunks = query_chunk_count()

    # Upload 2 (100% dedup hit)
    t1 = time.perf_counter()
    st2, b2 = http_json(base_url, "POST", "/api/files/upload/init", {
        "filename": "dedup_2.bin", "contentType": "application/octet-stream", "totalSize": size_bytes
    }, token=token)
    sid2 = json.loads(b2)["sessionId"]
    for i in range(n_chunks):
        http_multipart(base_url, "PUT", f"/api/files/upload/chunk?sessionId={sid2}&chunkIndex={i}",
                       "chunk", f"c{i}", data[i * CHUNK_SIZE:(i + 1) * CHUNK_SIZE], "application/octet-stream", token)
    _, c2 = http_json(base_url, "POST", f"/api/files/upload/{sid2}/commit", {}, token=token)
    dedup_ms = round((time.perf_counter() - t1) * 1000.0, 3)
    fid2 = json.loads(c2)["fileId"]
    after_second_chunks = query_chunk_count()

    # Cleanup
    http_json(base_url, "DELETE", f"/api/files/{fid1}", token=token)
    http_json(base_url, "DELETE", f"/api/files/{fid2}", token=token)
    after_cleanup_chunks = query_chunk_count()

    new_chunks_1 = after_first_chunks - before_chunks
    new_chunks_2 = after_second_chunks - after_first_chunks
    return {
        "size_mib": size_mib,
        "chunks_per_file": n_chunks,
        "unique_upload_ms": unique_ms,
        "unique_upload_mib_s": round(size_mib / (unique_ms / 1000.0), 3),
        "dedup_hit_upload_ms": dedup_ms,
        "dedup_hit_upload_mib_s": round(size_mib / (dedup_ms / 1000.0), 3),
        "chunk_hashes_before": before_chunks,
        "chunk_hashes_after_first": after_first_chunks,
        "chunk_hashes_after_second": after_second_chunks,
        "chunk_hashes_after_cleanup": after_cleanup_chunks,
        "new_objects_on_first": new_chunks_1,
        "new_objects_on_duplicate": new_chunks_2,
        "storage_saved_pct_on_duplicate": 100.0 if new_chunks_2 == 0 and new_chunks_1 > 0 else 0.0,
    }


def summarize_group(rows: list) -> dict:
    measured = [r for r in rows if r["phase"] == "measured"]
    ok_up = [r for r in measured if r["upload_mib_s"] is not None]
    ok_dl = [r for r in measured if r["download_mib_s"] is not None]
    errors = [r["error"] for r in measured if r["error"]]
    return {
        "total_measured_trials": len(measured),
        "upload_success_count": len(ok_up),
        "download_success_count": len(ok_dl),
        "error_count": len(errors),
        "unique_errors": sorted(set(errors)),
        "upload_p50_ms": percentile([r["upload_ms"] for r in ok_up], 50),
        "upload_p95_ms": percentile([r["upload_ms"] for r in ok_up], 95),
        "upload_p99_ms": percentile([r["upload_ms"] for r in ok_up], 99),
        "upload_mean_mib_s": round(statistics.mean([r["upload_mib_s"] for r in ok_up]), 3) if ok_up else None,
        "download_p50_ms": percentile([r["download_ms"] for r in ok_dl], 50),
        "download_p95_ms": percentile([r["download_ms"] for r in ok_dl], 95),
        "download_p99_ms": percentile([r["download_ms"] for r in ok_dl], 99),
        "download_mean_mib_s": round(statistics.mean([r["download_mib_s"] for r in ok_dl]), 3) if ok_dl else None,
        "sha256_all_matched": all(r["sha256_match"] for r in ok_dl) if ok_dl else False,
    }


def main():
    parser = argparse.ArgumentParser(description="CloudVault V1 Baseline Benchmark")
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--out-dir", default="benchmarks/results/baseline")
    parser.add_argument("--warmups", type=int, default=3)
    parser.add_argument("--trials", type=int, default=10)
    parser.add_argument("--trials-50m", type=int, default=5)
    parser.add_argument("--container", default="cloudvault-backend-1")
    args = parser.parse_args()

    os.makedirs(args.out_dir, exist_ok=True)
    run_id = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    tokens = [register_and_login(args.base_url, f"bench_{run_id}_{i}", "BenchPass123!") for i in range(3)]

    smoke = run_smoke_test(args.base_url, tokens[0])
    print("Smoke test:", json.dumps(smoke))

    all_rows = []
    summaries = {}
    seed_counter = 1000

    # 1. Direct Multipart (1, 10, 50 MiB; 1 & 3 concurrent)
    for size_mib in [1, 10, 50]:
        n_trials = args.trials_50m if size_mib == 50 else args.trials
        for conc in [1, 3]:
            key = f"direct_multipart_{size_mib}mib_{conc}u"
            print(f"Running {key} (warmups={args.warmups}, trials={n_trials})...")
            mon = ResourceMonitor(args.container)
            mon.start()
            group_rows = []

            for phase, count in [("warmup", args.warmups), ("measured", n_trials)]:
                if conc == 1:
                    for t in range(1, count + 1):
                        seed_counter += 1
                        group_rows.append(single_direct_trial(args.base_url, tokens[0], size_mib, seed_counter, phase, t, conc))
                else:
                    with concurrent.futures.ThreadPoolExecutor(max_workers=conc) as pool:
                        futs = []
                        for t in range(1, count + 1):
                            for u in range(conc):
                                seed_counter += 1
                                futs.append(pool.submit(
                                    single_direct_trial, args.base_url, tokens[u], size_mib, seed_counter, phase, f"{t}_u{u}", conc
                                ))
                        for f in concurrent.futures.as_completed(futs):
                            group_rows.append(f.result())

            res = mon.stop()
            all_rows.extend(group_rows)
            s = summarize_group(group_rows)
            s["resources"] = res
            summaries[key] = s
            print(f"  -> {key}: {json.dumps(s)}")

    # 2. Resumable Unique-Content (1, 10, 50 MiB; 1 & 3 concurrent)
    for size_mib in [1, 10, 50]:
        n_trials = args.trials_50m if size_mib == 50 else args.trials
        for conc in [1, 3]:
            key = f"resumable_unique_{size_mib}mib_{conc}u"
            print(f"Running {key} (warmups={args.warmups}, trials={n_trials})...")
            mon = ResourceMonitor(args.container)
            mon.start()
            group_rows = []

            for phase, count in [("warmup", args.warmups), ("measured", n_trials)]:
                if conc == 1:
                    for t in range(1, count + 1):
                        seed_counter += 1
                        group_rows.append(single_resumable_trial(args.base_url, tokens[0], size_mib, seed_counter, phase, t, conc))
                else:
                    with concurrent.futures.ThreadPoolExecutor(max_workers=conc) as pool:
                        futs = []
                        for t in range(1, count + 1):
                            for u in range(conc):
                                seed_counter += 1
                                futs.append(pool.submit(
                                    single_resumable_trial, args.base_url, tokens[u], size_mib, seed_counter, phase, f"{t}_u{u}", conc
                                ))
                        for f in concurrent.futures.as_completed(futs):
                            group_rows.append(f.result())

            res = mon.stop()
            all_rows.extend(group_rows)
            s = summarize_group(group_rows)
            s["resources"] = res
            summaries[key] = s
            print(f"  -> {key}: {json.dumps(s)}")

    # 3. Dedup-Hit & Interrupted Recovery
    dedup_10 = run_dedup_test(args.base_url, tokens[0], size_mib=10)
    print("Dedup 10 MiB:", json.dumps(dedup_10))
    recovery_10 = run_interrupted_recovery_test(args.base_url, tokens[0], size_mib=10)
    print("Recovery 10 MiB:", json.dumps(recovery_10))

    # Save CSV
    csv_path = os.path.join(args.out_dir, "raw_trials.csv")
    fieldnames = ["workload", "size_mib", "concurrency", "phase", "trial", "upload_status", "download_status",
                  "upload_ms", "upload_mib_s", "download_ms", "download_mib_s", "sha256_match", "error"]
    with open(csv_path, "w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=fieldnames)
        writer.writeheader()
        writer.writerows(all_rows)

    # Save JSON
    json_path = os.path.join(args.out_dir, "summary.json")
    with open(json_path, "w") as f:
        json.dump({
            "run_id": run_id,
            "base_url": args.base_url,
            "args": vars(args),
            "smoke_test": smoke,
            "workloads": summaries,
            "dedup_10mib": dedup_10,
            "interrupted_recovery_10mib": recovery_10,
        }, f, indent=2)

    print(f"Saved results to {csv_path} and {json_path}")


if __name__ == "__main__":
    main()
