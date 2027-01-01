"""Offline comparison harness. No actuator output, no deployment and no weight persistence."""
from __future__ import annotations

import argparse
from collections import Counter
from io import BytesIO
from pathlib import Path
import sys
import numpy as np

from prepare import CHANNELS, CLASSES, N, ROLES, check_split, digest, lines, load, require, save_json, table


def data(folder):
    index = load(folder/"index.json")
    require(index["frames"] == N and index["channels"] == list(CHANNELS), "特征版本不匹配")
    require(index["windows_sha256"] == digest(folder/"windows.jsonl"), "窗口文件发生变化")
    if index["status"] != "OFFLINE_REVIEW":
        print("未开始训练，缺少复核样本或标签范围不匹配", index["missing"], index["unmatched"])
        return None
    rows = [x for x in lines(folder/"windows.jsonl") if x["role"] is not None]
    seen, captures = {}, {}
    for r in rows:
        require(r["radar"] == 2 and r["role"] in ROLES and r["label"] in CLASSES, "无效角色")
        meta = {k: r[k] for k in ("sha", "group", "subject", "begin_us", "end_us", "role")}
        require(captures.setdefault(r["capture"], meta) == meta, "单次采集归属冲突")
        require(seen.setdefault(r["subject"], r["label"]) == r["label"], "对象代号跨类别复用")
    check_split(captures.values())
    for role in ROLES:
        require({r["label"] for r in rows if r["role"] == role} == set(CLASSES), "缺少对照类别")
    return rows


def features(x):
    # Sequence metadata, IDs, session order and distances to marked stations stay out of the model.
    dif = np.diff(x, axis=1)
    return np.hstack([x.mean(1), x.std(1), np.ptp(x, axis=1), np.abs(dif).mean(1),
                      x[:, -1]-x[:, 0], np.max(np.abs(dif), axis=1)])


def tcn_model(train):
    import torch
    from torch import nn

    class Block(nn.Module):
        def __init__(self, dilation):
            super().__init__()
            self.conv = nn.Conv1d(12, 12, 3, padding=2*dilation, dilation=dilation)

        def forward(self, h):
            # Discard the right-hand pad. No future samples feed a time step.
            return torch.relu(h + self.conv(h)[:, :, :N])

    class Net(nn.Module):
        def __init__(self):
            super().__init__()
            self.register_buffer("mu", train.mean((0, 1)))
            self.register_buffer("scale", train.std((0, 1), unbiased=False).clamp_min(0.1))
            self.project = nn.Conv1d(len(CHANNELS), 12, 1)
            self.stack = nn.Sequential(*(Block(d) for d in (1, 2, 4, 8, 16)))
            self.out = nn.Linear(12, 1)

        def forward(self, x):
            h = self.project(((x-self.mu)/self.scale).transpose(1, 2))
            return self.out(self.stack(h)[:, :, -1]).squeeze(1)
    return Net()


def onnx_check(model, x):
    import torch
    import onnx
    import onnxruntime as ort
    model.eval()
    memory = BytesIO()
    torch.onnx.export(model, torch.from_numpy(x[:1]), memory, input_names=["history"],
                      output_names=["logit"], opset_version=17,
                      dynamic_axes={"history": {0: "batch"}, "logit": {0: "batch"}})
    blob = memory.getvalue()
    onnx.checker.check_model(onnx.load_model_from_string(blob))
    opt = ort.SessionOptions()
    opt.intra_op_num_threads = 1
    opt.inter_op_num_threads = 1
    runner = ort.InferenceSession(blob, sess_options=opt, providers=["CPUExecutionProvider"])
    with torch.no_grad():
        a = model(torch.from_numpy(x)).numpy()
    b = runner.run(None, {"history": x})[0]
    require(np.isfinite(a).all() and np.isfinite(b).all(), "非有限输出")
    np.testing.assert_allclose(a, b, rtol=1e-4, atol=1e-5)
    return dict(onnx_bytes=len(blob), ort_version=ort.__version__,
                max_abs_error=float(np.max(np.abs(a-b))))


def fit(x, y, valid, weights, *, smoke=False):
    import lightgbm as lgb
    import torch
    torch.manual_seed(71)
    torch.set_num_threads(2)
    tree = lgb.train(dict(objective="binary", num_leaves=7, max_depth=3,
                          min_data_in_leaf=4, learning_rate=0.05, seed=71,
                          verbosity=-1, num_threads=2, deterministic=True, force_col_wise=True),
                     lgb.Dataset(features(x), label=y, weight=weights),
                     num_boost_round=4 if smoke else 50)
    train = torch.from_numpy(x)
    labels = torch.from_numpy(y)
    importance = torch.from_numpy(weights)
    net = tcn_model(train)
    optimizer = torch.optim.AdamW(net.parameters(), lr=0.002)
    for _ in range(2 if smoke else 18):
        for j in torch.randperm(len(train)).split(64):
            optimizer.zero_grad()
            loss = torch.nn.functional.binary_cross_entropy_with_logits(
                net(train[j]), labels[j], weight=importance[j])
            require(torch.isfinite(loss).item(), "非有限训练损失")
            loss.backward()
            optimizer.step()
    audit = onnx_check(net, valid[:64])
    audit["parameters"] = sum(p.numel() for p in net.parameters())
    with torch.no_grad():
        tcn = torch.sigmoid(net(torch.from_numpy(valid))).numpy()
    scores = {"LightGBM": tree.predict(features(valid), num_threads=2), "TCN": tcn}
    require(all(np.isfinite(v).all() for v in scores.values()), "评分无效")
    return scores, audit


def smoke_test(folder):
    # Synthetic numbers test only the software path, never accuracy.
    rng = np.random.default_rng(71)
    x = rng.normal(size=(80, N, len(CHANNELS))).astype("float32")
    y = np.arange(64, dtype=np.float32) % 2
    scores, result = fit(x[:64], y, x[64:], np.ones_like(y), smoke=True)
    require(all(v.shape == (16,) for v in scores.values()), "shape mismatch")
    result.update(status="SELFTEST_ONLY", source="synthetic", models=list(scores))
    folder.mkdir(parents=True, exist_ok=False)
    save_json(folder/"selftest.json", result)
    print(result)


def array(records):
    x = np.array([r["signal"] for r in records], dtype=np.float32)
    require(x.shape == (len(records), N, len(CHANNELS)) and np.isfinite(x).all(), "无效输入")
    y = np.array([r["label"] == "人" for r in records], dtype=np.float32)
    return x, y


def compare(source, out):
    rows = data(source)
    if not rows:
        return 2
    train, valid = ([r for r in rows if r["role"] == role] for role in ROLES)
    x, y = array(train)
    z, truth = array(valid)
    require(len(train) >= 8, "训练窗口太少，无法进行基线比较")
    # Weight sessions equally within class instead of rewarding long uninterrupted tracks.
    counts = Counter((r["label"], r["capture"]) for r in train)
    captures = Counter(label for label, _ in counts)
    weights = np.asarray([len(train)/(2*captures[r["label"]]*counts[r["label"],r["capture"]])
                          for r in train], dtype=np.float32)
    scores, audit = fit(x, y, z, weights)
    out.mkdir(parents=True, exist_ok=False)
    result = dict(status="EXPLORATORY_ONLY", note="仅已标注连续窗口，不含无点、短轨和未复核目标",
                  audit=audit, train_windows=len(train), held_out_windows=len(valid),
                  input_index=digest(source/"index.json"), metrics={})
    records = []
    for name, s in scores.items():
        # Fixed analysis bins. Not a calibrated probability or real-world threshold.
        pred = np.where(s >= 0.65, "人", np.where(s <= 0.35, "固定物", "待确认"))
        result["metrics"][name] = {label: dict(Counter(pred[truth == i]))
                                    for i, label in enumerate(CLASSES)}
        for r, score, p in zip(valid, s, pred):
            records.append([name, r["capture"], r["id"], r["start_ms"], r["end_ms"],
                            r["label"], float(score), p])
    table(out/"验证窗口.csv", "模型 记录 点号 开始毫秒 结束毫秒 现场依据类别 试验分值 试验分组", records)
    save_json(out/"comparison.json", result)
    print(result)
    return 0


if __name__ == "__main__":
    p = argparse.ArgumentParser(description="只做离线研究，无模型下发或现场接口")
    sub = p.add_subparsers(dest="action", required=True)
    sub.add_parser("smoke").add_argument("out", type=Path)
    trial = sub.add_parser("compare")
    trial.add_argument("source", type=Path)
    trial.add_argument("out", type=Path)
    a = p.parse_args()
    if a.action == "smoke":
        smoke_test(a.out)
    else:
        sys.exit(compare(a.source, a.out))
