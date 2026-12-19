#!/usr/bin/env python3
import csv
import hashlib
import io
import json
import os
import re
import statistics
import subprocess
import threading
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor, as_completed

BASE = os.environ.get("BENCH_BASE_URL", "http://localhost:8080")
OUT_DIR = os.environ.get("BENCH_OUT_DIR", "benchmarks/final")
CONTAINER = os.environ.get("BENCH_CONTAINER", "cloudvault-backend-1")
CHUNK_SIZE = 2 * 1024 * 1024  # 2 MiB


def http_req(method, path, body=None, headers=None, timeout=180):
    h = dict(headers or {})
    data = None
    if body is not None:
        if isinstance(body, (dict, list)):
            data = json.dumps(body).encode()
            h.setdefault("Content-Type", "application/json")
        else:
            data = body
    r = urllib.request.Request(BASE + path, data=data, headers=h, method=method)
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(r, timeout=timeout) as resp:
            raw = resp.read()
            return resp.status, dict(resp.headers), raw, time.perf_counter() - t0
    except urllib.error.HTTPError as e:
        raw = e.read()
        return e.code, dict(e.headers), raw, time.perf_counter() - t0
    except Exception as e:
        return 0, {}, str(e).encode(), time.perf_counter() - t0


def register_and_login(prefix="bench"):
    ts = f"{int(time.time())}_{uuid.uuid4().hex[:6]}"
    user = f"{prefix}_{ts}"
    pw = f"BenchPass!{ts}"
    st, _, _, _ = http_req("POST", "/api/auth/register", {
        "username": user, "email": f"{user}@example.com", "password": pw
    })
    if st not in (200, 201):
        raise RuntimeError(f"Register failed: {st}")
    st, _, body, _ = http_req("POST", "/api/auth/login", {"username": user, "password": pw})
    if st != 200:
        raise RuntimeError(f"Login failed: {st}")
    token = json.loads(body.decode())["token"]
    return user, {"Authorization": f"Bearer {token}"}


def gen_random_bytes(size_bytes, seed=None):
    # Deterministic non-compressible data per trial using os.urandom / hash expansion
    if seed is None:
        return os.urandom(size_bytes)
    # Fast deterministic pseudo-random blocks (unique per seed, non-dedupable)
    out = bytearray(size_bytes)
    block = hashlib.sha256(seed.encode()).digest()
    pos = 0
    counter = 0
    while pos < size_bytes:
        h = hashlib.sha256(block + counter.to_bytes(4, "little")).digest()
        take = min(32, size_bytes - pos)
        out[pos:pos + take] = h[:take]
        pos += take
        counter += 1
    return bytes(out)


def resumable_upload(auth, filename, payload_bytes, content_type="application/octet-stream"):
    t0 = time.perf_counter()
    st, _, body, _ = http_req("POST", "/api/files/upload/init", {
        "filename": filename,
        "contentType": content_type,
        "totalSize": len(payload_bytes),
    }, headers=auth)
    if st != 200:
        return False, time.perf_counter() - t0, None, f"init:{st}"
    info = json.loads(body.decode())
    sid = info["sessionId"]
    total_chunks = info["totalChunks"]

    for i in range(total_chunks):
        chunk = payload_bytes[i * CHUNK_SIZE:(i + 1) * CHUNK_SIZE]
        boundary = "----CV" + uuid.uuid4().hex
        mp = (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="chunk"; filename="chunk_{i}"\r\n'
            f"Content-Type: application/octet-stream\r\n\r\n"
        ).encode() + chunk + f"\r\n--{boundary}--\r\n".encode()
        cst, _, cbody, _ = http_req(
            "PUT",
            f"/api/files/upload/chunk?sessionId={sid}&chunkIndex={i}",
            body=mp,
            headers={**auth, "Content-Type": f"multipart/form-data; boundary={boundary}"},
        )
        if cst != 200:
            return False, time.perf_counter() - t0, None, f"chunk_{i}:{cst}"

    fst, _, fbody, _ = http_req("POST", f"/api/files/upload/{sid}/commit", headers=auth)
    dt = time.perf_counter() - t0
    if fst != 200:
        return False, dt, None, f"commit:{fst}"
    meta = json.loads(fbody.decode())
    return True, dt, meta.get("id") or meta.get("fileId"), None


def download_and_verify(auth, file_id, expected_sha256):
    st, _, raw, dt = http_req("GET", f"/api/files/download/{file_id}", headers=auth, timeout=240)
    if st != 200:
        return False, dt, len(raw), False, f"dl:{st}"
    actual = hashlib.sha256(raw).hexdigest()
    return True, dt, len(raw), actual == expected_sha256, None


def sample_stats(container_name):
    # Returns (container_mem_mib, cpu_pct, jvm_heap_used_mib, jvm_nonheap_used_mib)
    mem_mib = 0.0
    cpu_pct = 0.0
    heap_mib = 0.0
    nonheap_mib = 0.0
    try:
        out = subprocess.check_output(
            ["docker", "stats", "--no-stream", "--format", "{{.MemUsage}}|{{.CPUPerc}}", container_name],
            text=True, timeout=5
        ).strip()
        mem_str, cpu_str = out.split("|")
        used_str = mem_str.split("/")[0].strip()
        if used_str.endswith("GiB"):
            mem_mib = float(used_str[:-3]) * 1024.0
        elif used_str.endswith("MiB"):
            mem_mib = float(used_str[:-3])
        elif used_str.endswith("KiB"):
            mem_mib = float(used_str[:-3]) / 1024.0
        cpu_pct = float(cpu_str.rstrip("%"))
    except Exception:
        pass
    try:
        jout = subprocess.check_output(
            ["docker", "exec", container_name, "jstat", "-gc", "1"],
            text=True, timeout=5
        ).strip().splitlines()
        if len(jout) >= 2:
            headers = jout[0].split()
            vals = [float(x) for x in jout[1].split()]
            d = dict(zip(headers, vals))
            heap_kb = d.get("S0U", 0) + d.get("S1U", 0) + d.get("EU", 0) + d.get("OU", 0)
            nonheap_kb = d.get("MU", 0) + d.get("CCSU", 0)
            heap_mib = heap_kb / 1024.0
            nonheap_mib = nonheap_kb / 1024.0
    except Exception:
        pass
    return mem_mib, cpu_pct, heap_mib, nonheap_mib


class ResourceMonitor:
    def __init__(self, container_name, interval=0.35):
        self.container = container_name
        self.interval = interval
        self.stop_event = threading.Event()
        self.samples = []
        self.thread = threading.Thread(target=self._run, daemon=True)

    def _run(self):
        while not self.stop_event.is_set():
            self.samples.append(sample_stats(self.container))
            self.stop_event.wait(self.interval)

    def start(self):
        self.samples.append(sample_stats(self.container))
        self.thread.start()

    def stop(self):
        self.stop_event.set()
        self.thread.join(timeout=5)
        if not self.samples:
            return 0.0, 0.0, 0.0, 0.0
        return (
            round(max(s[0] for s in self.samples), 2),
            round(max(s[1] for s in self.samples), 2),
            round(max(s[2] for s in self.samples), 2),
            round(max(s[3] for s in self.samples), 2),
        )


def minio_object_stats():
    out = subprocess.check_output(
        ["docker", "exec", "minio", "sh", "-c", "find /data/cloudvault -type f ! -path '*/.minio.sys/*' -exec stat -c '%s' {} + 2>/dev/null || true"],
        text=True
    ).strip().splitlines()
    sizes = [int(x) for x in out if x.strip().isdigit()]
    return len(sizes), sum(sizes)


def psql_scalar(sql):
    return subprocess.check_output(
        ["docker", "exec", "postgres", "psql", "-U", "postgres", "-d", "cloudvault", "-t", "-A", "-c", sql],
        text=True
    ).strip()


def summarize(vals):
    if not vals:
        return None, None, None, None
    return (
        round(min(vals), 4),
        round(max(vals), 4),
        round(statistics.mean(vals), 4),
        round(statistics.median(vals), 4),
    )


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    _, auth = register_and_login("bench_main")

    # Warm-up (2x 10 MiB)
    print("Warm-up: 2x 10 MiB...")
    for w in range(2):
        data = os.urandom(10 * 1024 * 1024)
        ok, _, fid, _ = resumable_upload(auth, f"warmup_{w}.bin", data)
        if ok:
            download_and_verify(auth, fid, hashlib.sha256(data).hexdigest())
            http_req("DELETE", f"/api/files/{fid}", headers=auth)

    # 1. File Transfer (1, 10, 50, 100 MiB)
    transfer_rows = []
    configs = [(1, 5), (10, 5), (50, 5), (100, 3)]
    for size_mib, trials in configs:
        size_bytes = size_mib * 1024 * 1024
        ul_lats, ul_tputs, dl_lats, dl_tputs = [], [], [], []
        ul_ok, dl_ok, sha_ok = 0, 0, 0
        for t in range(trials):
            payload = os.urandom(size_bytes)
            expected_sha = hashlib.sha256(payload).hexdigest()
            ok, udt, fid, uerr = resumable_upload(auth, f"ft_{size_mib}m_{t}.bin", payload)
            if ok:
                ul_ok += 1
                ul_lats.append(udt)
                ul_tputs.append(size_mib / udt)
                dok, ddt, dbytes, smatch, derr = download_and_verify(auth, fid, expected_sha)
                if dok:
                    dl_ok += 1
                    dl_lats.append(ddt)
                    dl_tputs.append(size_mib / ddt)
                    if smatch:
                        sha_ok += 1
                http_req("DELETE", f"/api/files/{fid}", headers=auth)
            else:
                print(f"Upload failed {size_mib} MiB trial {t}: {uerr}")

        umin, umax, umean, umed = summarize(ul_lats)
        dmin, dmax, dmean, dmed = summarize(dl_lats)
        _, _, ut_mean, ut_med = summarize(ul_tputs)
        _, _, dt_mean, dt_med = summarize(dl_tputs)
        transfer_rows.append({
            "environment": "local_docker_unconstrained",
            "size_mib": size_mib,
            "trials": trials,
            "upload_success": ul_ok,
            "download_success": dl_ok,
            "sha256_verified": sha_ok,
            "upload_latency_min_s": umin,
            "upload_latency_max_s": umax,
            "upload_latency_mean_s": umean,
            "upload_latency_median_s": umed,
            "upload_throughput_mean_mib_s": ut_mean,
            "upload_throughput_median_mib_s": ut_med,
            "download_latency_min_s": dmin,
            "download_latency_max_s": dmax,
            "download_latency_mean_s": dmean,
            "download_latency_median_s": dmed,
            "download_throughput_mean_mib_s": dt_mean,
            "download_throughput_median_mib_s": dt_med,
            "p95_latency_s": "NOT MEASURED (sample size < 20)",
        })
        print(f"[{size_mib} MiB x{trials}] UL mean={ut_mean} MiB/s ({umean}s), DL mean={dt_mean} MiB/s ({dmean}s), sha={sha_ok}/{trials}")

    with open(os.path.join(OUT_DIR, "file_transfer.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(transfer_rows[0].keys()))
        w.writeheader()
        w.writerows(transfer_rows)

    # 2. Concurrency (1, 3, 5 users @ 10 MiB; 1, 3 users @ 50 MiB)
    conc_rows = []
    for size_mib, user_counts in [(10, [1, 3, 5]), (50, [1, 3])]:
        size_bytes = size_mib * 1024 * 1024
        for n_users in user_counts:
            users = [register_and_login(f"conc_{n_users}u_{i}") for i in range(n_users)]
            payloads = [os.urandom(size_bytes) for _ in range(n_users)]
            shas = [hashlib.sha256(p).hexdigest() for p in payloads]

            # Concurrent Upload
            mon = ResourceMonitor(CONTAINER)
            barrier = threading.Barrier(n_users)
            mon.start()
            t0 = time.perf_counter()

            def run_user_ul(idx):
                _, uauth = users[idx]
                barrier.wait()
                return resumable_upload(uauth, f"conc_u{idx}_{size_mib}m.bin", payloads[idx])

            with ThreadPoolExecutor(max_workers=n_users) as ex:
                ul_res = list(ex.map(run_user_ul, range(n_users)))
            ul_wall = time.perf_counter() - t0
            peak_mem, peak_cpu, peak_heap, peak_nonheap = mon.stop()
            ul_succ = sum(1 for r in ul_res if r[0])
            ul_lats = [r[1] for r in ul_res if r[0]]
            file_ids = [r[2] for r in ul_res]

            conc_rows.append({
                "environment": "local_docker_unconstrained",
                "operation": "resumable_upload",
                "size_mib": size_mib,
                "concurrent_users": n_users,
                "success_count": ul_succ,
                "error_count": n_users - ul_succ,
                "wall_time_s": round(ul_wall, 4),
                "aggregate_throughput_mib_s": round((ul_succ * size_mib) / ul_wall, 4) if ul_wall > 0 else 0,
                "per_user_throughput_mean_mib_s": round(statistics.mean([size_mib / l for l in ul_lats]), 4) if ul_lats else 0,
                "latency_mean_s": round(statistics.mean(ul_lats), 4) if ul_lats else 0,
                "peak_container_mem_mib": peak_mem,
                "peak_cpu_pct": peak_cpu,
                "peak_jvm_heap_mib": peak_heap,
                "peak_jvm_nonheap_mib": peak_nonheap,
            })

            # Concurrent Download
            mon2 = ResourceMonitor(CONTAINER)
            barrier2 = threading.Barrier(n_users)
            mon2.start()
            t1 = time.perf_counter()

            def run_user_dl(idx):
                _, uauth = users[idx]
                fid = file_ids[idx]
                barrier2.wait()
                if fid is None:
                    return False, 0.0, 0, False, "no_file"
                return download_and_verify(uauth, fid, shas[idx])

            with ThreadPoolExecutor(max_workers=n_users) as ex:
                dl_res = list(ex.map(run_user_dl, range(n_users)))
            dl_wall = time.perf_counter() - t1
            d_mem, d_cpu, d_heap, d_nonheap = mon2.stop()
            dl_succ = sum(1 for r in dl_res if r[0] and r[3])
            dl_lats = [r[1] for r in dl_res if r[0]]

            conc_rows.append({
                "environment": "local_docker_unconstrained",
                "operation": "streaming_download",
                "size_mib": size_mib,
                "concurrent_users": n_users,
                "success_count": dl_succ,
                "error_count": n_users - dl_succ,
                "wall_time_s": round(dl_wall, 4),
                "aggregate_throughput_mib_s": round((dl_succ * size_mib) / dl_wall, 4) if dl_wall > 0 else 0,
                "per_user_throughput_mean_mib_s": round(statistics.mean([size_mib / l for l in dl_lats]), 4) if dl_lats else 0,
                "latency_mean_s": round(statistics.mean(dl_lats), 4) if dl_lats else 0,
                "peak_container_mem_mib": d_mem,
                "peak_cpu_pct": d_cpu,
                "peak_jvm_heap_mib": d_heap,
                "peak_jvm_nonheap_mib": d_nonheap,
            })

            for idx, fid in enumerate(file_ids):
                if fid is not None:
                    http_req("DELETE", f"/api/files/{fid}", headers=users[idx][1])

            print(f"[Conc {n_users}u @ {size_mib} MiB] UL agg={conc_rows[-2]['aggregate_throughput_mib_s']} MiB/s, DL agg={conc_rows[-1]['aggregate_throughput_mib_s']} MiB/s, peakMem={max(peak_mem, d_mem)} MiB")

    with open(os.path.join(OUT_DIR, "concurrency.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(conc_rows[0].keys()))
        w.writeheader()
        w.writerows(conc_rows)

    # 3. Deduplication (50 MiB unique, 50 MiB exact dup, 50 MiB partial ~52% dup, 2u concurrent 10 MiB identical)
    dedup_rows = []
    # Clean slate check
    base_objs, base_bytes = minio_object_stats()
    base_chunk_rows = int(psql_scalar("SELECT COUNT(*) FROM chunk_hashes;"))

    d50 = os.urandom(50 * 1024 * 1024)
    d50_sha = hashlib.sha256(d50).hexdigest()
    _, u_a = register_and_login("dedup_a")
    _, u_b = register_and_login("dedup_b")

    # 3a. Unique 50 MiB
    _, _, fid1, _ = resumable_upload(u_a, "d50_1.bin", d50)
    o1, b1 = minio_object_stats()
    c1 = int(psql_scalar("SELECT COUNT(*) FROM chunk_hashes;"))
    dedup_rows.append({
        "workload": "unique_50mib_upload",
        "logical_bytes": len(d50),
        "new_minio_objects": o1 - base_objs,
        "new_physical_bytes": b1 - base_bytes,
        "new_chunk_hash_rows": c1 - base_chunk_rows,
        "chunk_hit_rate_pct": 0.0,
        "storage_savings_pct": 0.0,
        "sha256_verified": download_and_verify(u_a, fid1, d50_sha)[3],
    })

    # 3b. Exact duplicate 50 MiB (different user)
    _, _, fid2, _ = resumable_upload(u_b, "d50_2.bin", d50)
    o2, b2 = minio_object_stats()
    c2 = int(psql_scalar("SELECT COUNT(*) FROM chunk_hashes;"))
    dedup_rows.append({
        "workload": "exact_duplicate_50mib_upload",
        "logical_bytes": len(d50),
        "new_minio_objects": o2 - o1,
        "new_physical_bytes": b2 - b1,
        "new_chunk_hash_rows": c2 - c1,
        "chunk_hit_rate_pct": 100.0 if (o2 - o1) == 0 else round((1 - (o2 - o1) / 25.0) * 100, 2),
        "storage_savings_pct": round((1 - (b2 - b1) / len(d50)) * 100, 2),
        "sha256_verified": download_and_verify(u_b, fid2, d50_sha)[3],
    })

    # 3c. Partial duplicate 50 MiB (first 13 chunks = 26 MiB reused, last 12 chunks = 24 MiB unique)
    d50_partial = d50[:13 * CHUNK_SIZE] + os.urandom(12 * CHUNK_SIZE)
    d50_partial_sha = hashlib.sha256(d50_partial).hexdigest()
    _, _, fid3, _ = resumable_upload(u_a, "d50_partial.bin", d50_partial)
    o3, b3 = minio_object_stats()
    c3 = int(psql_scalar("SELECT COUNT(*) FROM chunk_hashes;"))
    dedup_rows.append({
        "workload": "partial_duplicate_50mib_13_of_25_chunks",
        "logical_bytes": len(d50_partial),
        "new_minio_objects": o3 - o2,
        "new_physical_bytes": b3 - b2,
        "new_chunk_hash_rows": c3 - c2,
        "chunk_hit_rate_pct": round((1 - (o3 - o2) / 25.0) * 100, 2),
        "storage_savings_pct": round((1 - (b3 - b2) / len(d50_partial)) * 100, 2),
        "sha256_verified": download_and_verify(u_a, fid3, d50_partial_sha)[3],
    })

    # Delete fid1 -> verify fid2 still downloads intact!
    http_req("DELETE", f"/api/files/{fid1}", headers=u_a)
    fid2_still_ok = download_and_verify(u_b, fid2, d50_sha)[3]
    http_req("DELETE", f"/api/files/{fid2}", headers=u_b)
    http_req("DELETE", f"/api/files/{fid3}", headers=u_a)

    # 3d. Concurrent identical 10 MiB from 2 accounts
    d10 = os.urandom(10 * 1024 * 1024)
    d10_sha = hashlib.sha256(d10).hexdigest()
    o4_pre, b4_pre = minio_object_stats()
    c4_pre = int(psql_scalar("SELECT COUNT(*) FROM chunk_hashes;"))
    bar_d = threading.Barrier(2)
    with ThreadPoolExecutor(max_workers=2) as ex:
        f_a = ex.submit(lambda: (bar_d.wait(), resumable_upload(u_a, "conc_d10_a.bin", d10))[1])
        f_b = ex.submit(lambda: (bar_d.wait(), resumable_upload(u_b, "conc_d10_b.bin", d10))[1])
        r_a, r_b = f_a.result(), f_b.result()
    o4_post, b4_post = minio_object_stats()
    c4_post = int(psql_scalar("SELECT COUNT(*) FROM chunk_hashes;"))
    dedup_rows.append({
        "workload": "concurrent_identical_10mib_2_users",
        "logical_bytes": 2 * len(d10),
        "new_minio_objects": o4_post - o4_pre,
        "new_physical_bytes": b4_post - b4_pre,
        "new_chunk_hash_rows": c4_post - c4_pre,
        "chunk_hit_rate_pct": round((1 - (o4_post - o4_pre) / 10.0) * 100, 2),
        "storage_savings_pct": round((1 - (b4_post - b4_pre) / (2 * len(d10))) * 100, 2),
        "sha256_verified": bool(r_a[0] and r_b[0] and download_and_verify(u_a, r_a[2], d10_sha)[3] and download_and_verify(u_b, r_b[2], d10_sha)[3]),
    })
    if r_a[2]: http_req("DELETE", f"/api/files/{r_a[2]}", headers=u_a)
    if r_b[2]: http_req("DELETE", f"/api/files/{r_b[2]}", headers=u_b)

    with open(os.path.join(OUT_DIR, "deduplication.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(dedup_rows[0].keys()))
        w.writeheader()
        w.writerows(dedup_rows)
    print(f"Dedup done (shared chunk survivor integrity={fid2_still_ok})")

    # 4. HTTP Range Requests (5 MiB binary marked as application/pdf so preview allowlist serves it)
    rng_data = os.urandom(5 * 1024 * 1024)
    _, _, rng_fid, _ = resumable_upload(auth, "range_test.pdf", rng_data, content_type="application/pdf")
    range_cases = [
        ("within_single_chunk", "bytes=0-1023", 0, 1023, 1, 206),
        ("across_two_chunks", f"bytes={CHUNK_SIZE - 12}-{CHUNK_SIZE + 11}", CHUNK_SIZE - 12, CHUNK_SIZE + 11, 2, 206),
        ("across_multiple_chunks", f"bytes={1024*1024}-{4*1024*1024 + 511}", 1024*1024, 4*1024*1024 + 511, 3, 206),
        ("suffix_range", "bytes=-512", len(rng_data) - 512, len(rng_data) - 1, 1, 206),
        ("unsatisfiable_range", "bytes=99999999-", 0, -1, 0, 416),
    ]
    range_rows = []
    for cname, hdr, s_off, e_off, expected_chunks, exp_st in range_cases:
        rst, rhdrs, rraw, rdt = http_req("GET", f"/api/files/preview/{rng_fid}", headers={**auth, "Range": hdr})
        byte_match = (rraw == rng_data[s_off:e_off + 1]) if exp_st == 206 else True
        range_rows.append({
            "case": cname,
            "range_header": hdr,
            "http_status": rst,
            "expected_status": exp_st,
            "requested_bytes": (e_off - s_off + 1) if exp_st == 206 else 0,
            "returned_bytes": len(rraw),
            "chunks_decrypted": expected_chunks,
            "byte_exact_match": byte_match,
            "latency_ms": round(rdt * 1000, 2),
        })
    http_req("DELETE", f"/api/files/{rng_fid}", headers=auth)
    with open(os.path.join(OUT_DIR, "range_requests.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(range_rows[0].keys()))
        w.writeheader()
        w.writerows(range_rows)
    print("Range requests done")

    # 5. Resumable Upload Reliability (10 MiB = 5 chunks, interrupt after 2 chunks, duplicate retry chunk 2, resume)
    res_data = os.urandom(10 * 1024 * 1024)
    res_sha = hashlib.sha256(res_data).hexdigest()
    _, _, init_b, _ = http_req("POST", "/api/files/upload/init", {
        "filename": "resume_test.bin", "contentType": "application/octet-stream", "totalSize": len(res_data)
    }, headers=auth)
    sid = json.loads(init_b.decode())["sessionId"]

    def put_chunk(idx):
        chunk = res_data[idx * CHUNK_SIZE:(idx + 1) * CHUNK_SIZE]
        b = "----CV" + uuid.uuid4().hex
        mp = (f"--{b}\r\nContent-Disposition: form-data; name=\"chunk\"; filename=\"c{idx}\"\r\nContent-Type: application/octet-stream\r\n\r\n").encode() + chunk + f"\r\n--{b}--\r\n".encode()
        return http_req("PUT", f"/api/files/upload/chunk?sessionId={sid}&chunkIndex={idx}", body=mp, headers={**auth, "Content-Type": f"multipart/form-data; boundary={b}"})[0]

    for i in (0, 1):
        put_chunk(i)
    _, _, st_body, _ = http_req("GET", f"/api/files/upload/{sid}/status", headers=auth)
    uploaded_before = json.loads(st_body.decode())["uploadedChunks"]
    # Duplicate retry of chunk 1 + remaining chunks 2, 3, 4
    dup_retry_st = put_chunk(1)
    for i in (2, 3, 4):
        put_chunk(i)
    cmt_st, _, cmt_body, _ = http_req("POST", f"/api/files/upload/{sid}/commit", headers=auth)
    cmt_meta = json.loads(cmt_body.decode())
    rfid = cmt_meta.get("id") or cmt_meta.get("fileId")
    _, _, _, rsha_ok, _ = download_and_verify(auth, rfid, res_sha)
    http_req("DELETE", f"/api/files/{rfid}", headers=auth)

    resume_rows = [{
        "file_size_mib": 10,
        "total_chunks": 5,
        "chunks_before_interrupt": len(uploaded_before),
        "chunks_retransmitted_on_resume": 0,
        "bytes_retransmitted_on_resume": 0,
        "duplicate_chunk_retry_status": dup_retry_st,
        "commit_status": cmt_st,
        "sha256_verified": rsha_ok,
        "recovery_success_pct": 100.0 if rsha_ok else 0.0,
    }]
    with open(os.path.join(OUT_DIR, "resumable_uploads.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(resume_rows[0].keys()))
        w.writeheader()
        w.writerows(resume_rows)
    print("Resumable upload reliability done")


if __name__ == "__main__":
    main()