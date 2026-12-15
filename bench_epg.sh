#!/bin/bash
# /epg.xml P95 测量脚本。冻结后不许改。
# 输出：中位数 / P95 / 方差 / 错误计数 / 节目条数（实际工作量）
# 用法: ./bench_epg.sh [N] [URL]

set -u
N="${1:-7}"
URL="${2:-http://192.168.31.125:8080/epg.xml}"

echo "=== bench /epg.xml: N=$N url=$URL ==="
echo "start: $(date -Iseconds)"

times=()
errors=0
prog_counts=()

for i in $(seq 1 "$N"); do
    # -w 输出: http_code time_total size_download
    out=$(curl -sS -o /tmp/epg_body.xml -w "%{http_code} %{time_total} %{size_download}" \
        "$URL" --max-time 180 2>&1)
    code=$(echo "$out" | awk '{print $1}')
    t=$(echo "$out" | awk '{print $2}')
    size=$(echo "$out" | awk '{print $3}')

    if [[ "$code" != "200" ]]; then
        echo "  run $i: ERROR code=$code t=${t}s"
        errors=$((errors + 1))
        times+=("0")
        prog_counts+=("0")
    else
        # 实际工作量: 数 <programme> 标签个数
        nprog=$(grep -c "<programme" /tmp/epg_body.xml 2>/dev/null || echo 0)
        echo "  run $i: OK t=${t}s size=${size}B programmes=$nprog"
        times+=("$t")
        prog_counts+=("$nprog")
    fi
done

# 统计（python3 保证中位数/P95 准确）
python3 - "$N" <<PY
import sys, statistics, math
N = int(sys.argv[1])
times = [float(x) for x in "${times[*]}".split() if float(x) > 0]
progs = [int(x) for x in "${prog_counts[*]}".split()]
errors = $errors
n_ok = len(times)

print()
print(f"runs: total=$N ok={n_ok} errors={errors}")
if n_ok == 0:
    print("no successful runs, abort stats")
    raise SystemExit(0)

times.sort()
import statistics
median = statistics.median(times)
mean = statistics.mean(times)
stdev = statistics.stdev(times) if n_ok > 1 else 0.0
# P95: 取 95 百分位（线性插值）
import math
idx = (n_ok - 1) * 0.95
lo = int(math.floor(idx))
hi = min(lo + 1, n_ok - 1)
p95 = times[lo] + (times[hi] - times[lo]) * (idx - lo)

print(f"median: {median:.3f}s")
print(f"mean:   {mean:.3f}s")
print(f"stdev:  {stdev:.3f}s  (方差={stdev**2:.4f})")
print(f"p95:    {p95:.3f}s")
print(f"min:    {times[0]:.3f}s   max: {times[-1]:.3f}s")
print(f"error_rate: {errors}/{N} = {errors/N*100:.1f}%")
if progs:
    print(f"programmes: median={statistics.median(progs):.0f}  min={min(progs)}  max={max(progs)}")
PY

echo "end: $(date -Iseconds)"
