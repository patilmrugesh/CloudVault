# CloudVault Benchmarks

Lightweight, zero-dependency Python 3 benchmark suite for reproducible local and cloud performance measurements.

## Prerequisites
- Python 3.9+ (`random.Random.randbytes`)
- Running CloudVault backend (e.g. `docker compose up -d --build`)

## Run V1 Baseline
```bash
python3 benchmarks/run_baseline.py \
  --base-url http://localhost:8080 \
  --out-dir benchmarks/results/baseline \
  --warmups 3 \
  --trials 10 \
  --trials-50m 5 \
  --container cloudvault-backend-1
```

## Outputs
- `benchmarks/results/baseline/raw_trials.csv`: Per-trial upload/download latency, throughput (MiB/s), HTTP status, SHA-256 verification, and errors.
- `benchmarks/results/baseline/summary.json`: Aggregated P50/P95/P99 latencies, mean throughput, peak JVM heap (`jstat`), peak container memory (`docker stats`), dedup savings, and interrupted-upload recovery results.
