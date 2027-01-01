"""Offline SR71-1 inventory, temporal windows and explicit, reviewed labels."""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
from collections import Counter, defaultdict
from pathlib import Path
import statistics
import subprocess

N = 50
CHANNELS = ("dx_m", "dy_m", "vx_mps", "vy_mps", "dyn_nonzero", "rcs_dbsm", "delta_rcs")
UNKNOWN = {"未知", "未记录", "待填", "待核实", ""}
ROLES = ("训练", "独立验证")
CLASSES = ("固定物", "人")


def require(ok, why):
    if not ok:
        raise ValueError(why)


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def load(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def lines(path):
    with path.open(encoding="utf-8-sig") as stream:
        for line in stream:
            yield json.loads(line)


def save_json(path, data):
    with path.open("x", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2, allow_nan=False)


def table(path, columns, rows):
    with path.open("x", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(columns.split())
        for row in rows:
            w.writerow(["'"+s if isinstance(s, str) and s.startswith(("=", "+", "-", "@")) else s
                        for s in row])


def inventory(library, verifier):
    """Verify all archive copies before grouping. One unique stream per raw file/lane."""
    archives = {}
    groups = defaultdict(list)
    folder = library / "07_规范化记录"
    for card in sorted(folder.rglob("01_采集单.json")):
        d = card.parent
        subprocess.run(["node", str(verifier), "verify", str(d)], stdout=subprocess.DEVNULL,
                       check=True, timeout=90)
        c, q = load(card), load(d/"05_质量.json")
        name = c["采集编号"]
        sha = digest(d/"02_原始.log")
        require(name not in archives and sha == q["原始SHA256"].lower(), f"编号或摘要冲突 {name}")
        archives[name] = (d, c, q, sha)
        groups[(sha, c["CAN接口"], c["雷达编号"])].append(name)
    require(archives, "缺少 SR71-1 归档")
    hashes = {k[0] for k in groups}
    for raw in (library/"08_现场采集中").rglob("*.log"):
        require(digest(raw) in hashes, "未纳入归档的原始日志，请先核查 "+raw.name)
    manifest = load(library/"manifest.json")
    for case in manifest["cases"]:
        require(case["raw"]["sha256"].lower() in hashes, "参考日志不完整")
    return archives, groups


def check_review(entry, card, q, card_sha):
    require(entry["原始SHA256"].lower() == q["原始SHA256"].lower() and
            entry["采集单SHA256"].lower() == card_sha, "审批后归档有变动")
    require(entry["已核实静止"] is True and entry["对象代号"].strip() not in UNKNOWN and
            entry["类别"] in CLASSES and entry["用途"] in ROLES, "需明确静止对象、类别和用途")
    require(card["方向"] == "后" and card["雷达编号"] == 2 and card["来源"] == "现场"
            and card["叉车状态"] == "静止", "仅接受静车后雷达现场数据")
    require((entry["用途"] == "独立验证" and card["用途"] == "独立验证") or
            (entry["用途"] == "训练" and card["用途"] in ("调试", "历史回归")), "用途不一致")
    require(card["现场人数"] == int(entry["类别"] == "人"), "只接收单人或已确认无人时的指定固定物")
    require(not any(q[k] for k in ("无法解析", "时间倒退", "无头目标帧")), "需复核日志质量")
    require(card["现场依据"].strip() not in UNKNOWN, "缺少确认依据")


def event_matches(card, entry, obj, start, stop):
    # Never infer truth from an ID, distance, detection switch, file name or scene count.
    if not entry:
        return False
    for ev in card["事件"]:
        err = ev["时间误差毫秒"]
        if (ev["依据级别"] == "现场确认" and ev["实际类别"] == entry["类别"]
                and ev["对应点号"] == obj and ev["对象代号"] == entry["对象代号"]
                and err is not None and ev["开始毫秒"]+err <= start <= stop <= ev["结束毫秒"]-err):
            return True
    return False


def check_split(parts):
    """Independent means disjoint sessions, raw captures, identities and time intervals."""
    seen = {}
    periods = []
    for p in parts:
        role = p["role"]
        for field in ("sha", "group", "subject"):
            key = field, p[field]
            require(seen.setdefault(key, role) == role, "训练与验证重复使用 "+field)
        lo, hi = p["begin_us"], p["end_us"]
        require(lo <= hi, "无效时段")
        for a, b, other in periods:
            require(hi < a or lo > b or role == other, "训练与验证时段重合")
        periods.append((lo, hi, role))


def tracks(folder):
    # A track must be continuous. A missed return, restart or recycled ID starts a new one.
    by_line = defaultdict(list)
    for row in lines(folder/"03_报文.jsonl"):
        if row["kind"] == "target" and row["header_line"] is not None:
            by_line[row["header_line"]].append(row)
    active = {}
    for c in lines(folder/"04_周期.jsonl"):
        if c["sequence"] not in ("连续", "正常回卷") or not 20000 <= (c["gap_us"] or 0) <= 65000:
            yield from active.values()
            active.clear()
        points = {}
        if c["status"] == "结构完整" and c["sequence"] not in ("重复", "倒退"):
            for t in by_line[c["header_line"]]:
                if t["rcs_dbsm"] > -64 and t["dyn"] in (0, 1, 2, 3) and 0 <= t["us"]-c["us"] <= 65000:
                    points[t["id"]] = t
        for obj in list(active):
            prev = active[obj][-1]
            p = points.get(obj)
            if (not p or not 0 < p["us"]-prev["us"] <= 80000 or
                    math.hypot(p["x_m"]-prev["x_m"], p["y_m"]-prev["y_m"]) > 0.55):
                yield active.pop(obj)
        for obj, p in points.items():
            active.setdefault(obj, []).append(p)
    yield from active.values()


def windows(track):
    # Disjoint 50-cycle blocks at the measured ~25 Hz. Never interpolate missing frames.
    for i in range(0, len(track)-N+1, N):
        block = track[i:i+N]
        if 1750000 <= block[-1]["us"]-block[0]["us"] <= 2200000:
            yield block


def sequence(block):
    start = block[0]
    prev = start["rcs_dbsm"]
    seq = []
    for r in block:
        seq.append([round(r["x_m"]-start["x_m"], 4), round(r["y_m"]-start["y_m"], 4),
                    r["vx_mps"], r["vy_mps"], int(r["dyn"] != 0), r["rcs_dbsm"],
                    r["rcs_dbsm"]-prev])
        prev = r["rcs_dbsm"]
    return seq


def window_description(block):
    def col(k):
        return [p[k] for p in block]
    rcs, x, y = col("rcs_dbsm"), col("x_m"), col("y_m")
    return [round(statistics.mean(rcs), 3), round(statistics.pstdev(rcs), 3),
            round(max(rcs)-min(rcs), 3), round(statistics.pstdev(x), 4),
            round(statistics.pstdev(y), 4), round(statistics.mean(col("range_m")), 3)]


def run(library, verifier, out, reviews):
    archives, grouped = inventory(library, verifier)
    require(set(reviews) <= set(archives), "审批编号不存在")
    out.mkdir(parents=True, exist_ok=False)
    summary, segments, parts, profiles, events = [], [], [], [], []
    total = Counter()
    labels = Counter()
    candidates = {}
    withheld = []
    with (out/"windows.jsonl").open("x", encoding="utf-8") as wf:
        for (sha, interface, sid), names in grouped.items():
            endorsed = [n for n in names if n in reviews]
            require(len(endorsed) <= 1, "同一原始通道重复审批")
            name = (endorsed or names)[-1]
            d, c, q, _ = archives[name]
            entry = reviews.get(name)
            card_sha = digest(d/"01_采集单.json")
            if entry:
                check_review(entry, c, q, card_sha)
                parts.append(dict(group=c["同组编号"], sha=sha, role=entry["用途"],
                                  subject=entry["对象代号"], begin_us=q["文件首帧微秒"],
                                  end_us=q["文件末帧微秒"]))
            total["cycles"] += q["列表头"]
            total["returns"] += q["目标报文"]
            n_windows = n_tracks = n_labels = 0
            if sid == 2:
                total["rear_files"] += 1
                total["rear_cycles"] += q["列表头"]
                total["rear_points"] += q["目标报文"]
                total["rear_empty"] += q["完整空周期"]
                total["rear_invalid"] += q["不完整或重复周期"]
                candidates[name] = {"原始SHA256": sha, "采集单SHA256": card_sha, "用途": "",
                                    "对象代号": "", "类别": "", "已核实静止": False}
                for e in c["事件"]:
                    if e["实际类别"] == "人" and e["对应点号"] is None:
                        events.append([name, e["开始毫秒"], e["结束毫秒"], e["依据级别"],
                                       "仅有人在场信息，未绑定回波，单独复核无点或对应关系"])
                for tr in tracks(d):
                    n_tracks += 1
                    first, last = tr[0], tr[-1]
                    obj = first["id"]
                    rcs = [p["rcs_dbsm"] for p in tr]
                    count = 0
                    for block in windows(tr):
                        count += 1
                        start, stop = block[0]["ms"], block[-1]["ms"]
                        confirmed = event_matches(c, entry, obj, start, stop)
                        if confirmed:
                            n_labels += 1
                            labels[entry["用途"]+"-"+entry["类别"]] += 1
                        if not entry or entry["用途"] != "独立验证":
                            profiles.append([name, obj, start, stop,
                                             entry["类别"] if confirmed else "未标注",
                                             *window_description(block)])
                        data = dict(capture=name, group=c["同组编号"], sha=sha, radar=sid, id=obj,
                                    start_ms=start, end_ms=stop, seq=block[0]["seq"],
                                    source_line=block[0]["line"], signal=sequence(block),
                                    label=entry["类别"] if confirmed else None,
                                    role=entry["用途"] if confirmed else None,
                                    subject=entry["对象代号"] if confirmed else None,
                                    begin_us=q["文件首帧微秒"], end_us=q["文件末帧微秒"])
                        wf.write(json.dumps(data, ensure_ascii=False, allow_nan=False)+"\n")
                    n_windows += count
                    segments.append([name, obj, first["ms"], last["ms"], len(tr), count,
                                     first["x_m"], first["y_m"], last["x_m"], last["y_m"],
                                     min(rcs), max(rcs), round(statistics.pstdev(rcs), 3)])
                if entry and not n_labels:
                    withheld.append(name)
            total["windows"] += n_windows
            summary.append([name, c["同组编号"], c["方向"], c["叉车状态"], c["场景"], len(names),
                            q["列表头"], q["目标报文"], q["完整空周期"], q["不完整或重复周期"],
                            n_tracks, n_windows, n_labels, sha])
    check_split(parts)
    table(out/"档案清单.csv", "采集编号 同组编号 方向 车况 场景 同源份数 列表头 目标报文 空周期 异常周期 后路轨迹 后路窗口 已标注窗口 SHA256", summary)
    table(out/"后雷达轨迹复核.csv", "采集编号 点号 起始毫秒 结束毫秒 帧数 窗口数 起点横米 起点纵米 终点横米 终点纵米 RCS最小 RCS最大 RCS标准差", segments)
    save_json(out/"候选索引.json", candidates)
    table(out/"窗口特征.csv", "采集编号 点号 开始毫秒 结束毫秒 复核类别 RCS均值 RCS标准差 RCS极差 横向标准差米 纵向标准差米 平均直距米", profiles)
    table(out/"人员未绑定回波.csv", "采集编号 开始毫秒 结束毫秒 依据级别 说明", events)
    missing = [r+"-"+k for r in ROLES for k in CLASSES if labels[r+"-"+k] == 0]
    report = dict(status="WAIT_LABELS" if missing or withheld else "OFFLINE_REVIEW",
                  archives=len(archives), raw_files=len({i[0] for i in grouped}), streams=len(grouped),
                  counts=dict(total), labels=dict(labels), missing=missing, unmatched=withheld,
                  channels=CHANNELS, frames=N, windows_sha256=digest(out/"windows.jsonl"),
                  review_sha256=hashlib.sha256(json.dumps(reviews, sort_keys=True).encode()).hexdigest())
    save_json(out/"index.json", report)
    print(json.dumps(report, ensure_ascii=False))
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="SR71-1 归档检查及后雷达离线切片")
    parser.add_argument("library", type=Path)
    parser.add_argument("verifier", type=Path, help="RadarRegression/Capture/record.mjs")
    parser.add_argument("out", type=Path)
    parser.add_argument("--review", type=Path, help="仅列入已复核的档案，默认不授权任何训练")
    a = parser.parse_args()
    run(a.library, a.verifier, a.out, load(a.review) if a.review else {})
