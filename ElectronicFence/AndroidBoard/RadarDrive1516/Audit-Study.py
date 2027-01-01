"""Verify that every shadow difference has a cause. No identity labels inferred."""
import csv
import math
import re
import sys
from collections import Counter
from itertools import groupby
from pathlib import Path

root = Path(sys.argv[1])
mode = sys.argv[2]
allowed = {"CONFLICT"} if mode == "conflict" else {"CONFLICT", "SHORT", "COMMON", "PENDING", "WEAK"}
line = re.compile(r"\(([0-9.]+)\)\s+\w+\s+6[1-4][AB]#[0-9a-fA-F]{16}")

def read(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        return list(csv.DictReader(stream))

def save(name, header, rows):
    with (root / name).open("x", encoding="utf-8-sig", newline="") as stream:
        writer = csv.writer(stream)
        writer.writerow(header.split())
        writer.writerows(rows)

def require(condition, detail):
    if not condition:
        raise ValueError(detail)

def decode(r):
    b = bytes.fromhex(r["raw"])
    x = ((b[2] & 7)*256 + b[3])/10 - 102.4
    y = (b[1]*32 + (b[2] >> 3))/10 - 500
    vx = ((b[5] & 63)*8 + (b[6] >> 5))*0.25 - 64
    vy = (b[4]*4 + (b[5] >> 6))*0.25 - 128
    return math.hypot(x, y), vx, vy

def evaluate(rows):
    last = {}
    result = []
    for (at, sid, _), scan in groupby(rows, lambda r: (int(r["ms"]), r["sid"], r["seq"])):
        scan = list(scan)
        inside = any(r["label"].startswith("疑似人") and decode(r)[0] <= 5.00000001 for r in scan)
        if inside:
            last[sid] = at
            result.append(at)
        for r in scan:
            require(int(r["live"]) == 2*inside, "5 m threshold")
            require(int(r["warning"]) == 2*(sid in last and at-last[sid] < 3000), "hold timing")
    return result

def spans(hits, stop):
    out = []
    for at in hits:
        if out and at <= out[-1][1]:
            out[-1][1] = min(stop, at+3000)
        else:
            out.append([at, min(stop, at+3000)])
    return out

decisions = Counter()
with (root/"new.log").open(encoding="utf-8-sig") as stream:
    for a in csv.reader(stream):
        if a and a[0] == "decision":
            _, ms, sid, seq, obj, why = a
            require(why in allowed, a)
            decisions[int(ms), sid, seq, obj, why] += 1

diffs, timing, segments = [], [], []
sources = (root/"logs.txt").read_text(encoding="utf-8-sig").splitlines()
for n, path in enumerate(sources, 1):
    old, new = (read(root/side/f"{n}.csv") for side in ("old", "new"))
    a, b = evaluate(old), evaluate(new)
    if old == new:
        continue
    with Path(path).open(encoding="utf-8-sig") as stream:
        start = next(math.floor(float(m[1])*1000+0.5) for s in stream if (m := line.fullmatch(s.strip())))
    stop = int(old[-1]["ms"])
    for ver, hits in (("baseline", a), (mode, b)):
        ranges = spans(hits, stop)
        timing.append([n, ver, len(hits), sum(end-at for at, end in ranges)])
        segments.extend([n, ver, at, end, end-at] for at, end in ranges)
    for p, q in zip(old, new):
        if p["label"] == q["label"]:
            continue
        at = int(p["ms"])
        key = (start+at, p["sid"], p["seq"], p["id"])
        reasons = [why for why in allowed if decisions[key + (why,)]]
        require(len(reasons) == 1, key)
        why = reasons[0]
        decisions[key + (why,)] -= 1
        d, vx, vy = decode(p)
        require(abs(vx)<0.25 and abs(vy)<1.0, "strong motion changed")
        diffs.append([n, at, p["sid"], p["seq"], p["id"], p["label"], q["label"],
                      round(d, 3), int(d<=5.00000001), vx, vy, why])
require(not any(decisions.values()), "unmatched shadow decision")
require(timing and diffs, "no comparison")
save("证据分解.csv", "序号 毫秒 方向 周期 目标 旧版 试算 距离米 五米内 横速 纵速 原因", diffs)
save("覆盖复算.csv", "序号 版本 即时周期 合计毫秒", timing)
save("区间.csv", "序号 版本 起始毫秒 结束毫秒 时长毫秒", segments)
require([int(r["新版人警覆盖毫秒"]) for r in read(root/"四路合并.csv")] ==
        [ms for _, ver, _, ms in timing if ver==mode], "merged duration")
print("Offline audit only", mode, timing, "changed in range", Counter(d[-1] for d in diffs if d[8]))
