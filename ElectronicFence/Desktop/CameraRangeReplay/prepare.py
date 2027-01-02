"""Generate an offline review page from a local video or a list of time windows."""
import argparse
import hashlib
import json
import math
import os
import sys
from pathlib import Path

import cv2
import numpy as np
import onnxruntime as ort

HERE = Path(__file__).resolve().parent
W, H = 768, 432
THRESHOLD = 0.35


class Detector:
    """YOLOv8n-416, RGB, top-left letterbox, raw COCO output without NMS."""

    def __init__(self, file):
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = min(os.cpu_count() or 1, 4)
        opts.inter_op_num_threads = 1
        opts.add_session_config_entry("session.intra_op.allow_spinning", "0")
        self.model = ort.InferenceSession(str(file), opts, providers=["CPUExecutionProvider"])
        self.key = self.model.get_inputs()[0].name

    def __call__(self, image):
        small = cv2.resize(image, (640, 360))
        square = np.full((416, 416, 3), 114, np.uint8)
        square[:234] = cv2.resize(small, (416, 234))[:, :, ::-1]
        inp = square.transpose(2, 0, 1)[None].astype("float32") / 255.
        z = self.model.run(None, {self.key: inp})[0].squeeze().T
        if z.ndim != 2 or z.shape[1] != 84:
            raise ValueError("Expected YOLO [1,84,N] output")
        label = z[:, 4:].argmax(axis=1)
        conf = z[np.arange(len(z)), 4 + label]
        idx = np.flatnonzero(conf >= THRESHOLD)
        if not len(idx):
            return []
        order = idx[np.argsort(-conf[idx])]
        b = z[order, :4] * W / 416
        xy = np.maximum(b[:, :2] - b[:, 2:] / 2, 0)
        wh = np.maximum(0, np.minimum(b[:, :2] + b[:, 2:] / 2, [W, H]) - xy)
        kept = cv2.dnn.NMSBoxes(np.column_stack((xy, wh)).tolist(),
                                conf[order].tolist(), THRESHOLD - 1e-6, .45)
        people = []
        for j in np.asarray(kept).flatten()[:30]:
            if label[order[j]] != 0 or min(wh[j]) <= 0:
                continue
            box = np.rint(np.r_[xy[j], xy[j] + wh[j]]).astype(int).tolist()
            people.append(box + [round(float(conf[order[j]]), 4)])
        return people


def read_clip(item, base, out, detector, fps):
    src = (base / item["path"]).resolve()
    start = float(item.get("start", 0))
    seconds = float(item.get("seconds", 30))
    if not (0 <= start and 0 < seconds <= 600):
        raise ValueError("Invalid time window")
    clip = {"title": item.get("title", src.stem), "note": item.get("note", ""),
            "zone": item.get("zone"), "ref": item.get("ref"), "frames": []}
    cap = cv2.VideoCapture(str(src))
    if not cap.isOpened():
        raise ValueError("Video cannot be opened: " + src.name)
    try:
        cap.set(cv2.CAP_PROP_POS_MSEC, max(0, start - .5) * 1000)
        n = 0
        while n < round(seconds * fps):
            ok, image = cap.read()
            if not ok:
                break
            t = cap.get(cv2.CAP_PROP_POS_MSEC) / 1000
            if not math.isfinite(t) or t + .008 < start + n / fps:
                continue
            h, w = image.shape[:2]
            if abs(w / h - W / H) > .015:
                raise ValueError("Only landscape 16:9 camera video is supported")
            if (w, h) != (W, H):
                image = cv2.resize(image, (W, H))
            boxes = detector(image)
            success, buf = cv2.imencode(".jpg", image, [cv2.IMWRITE_JPEG_QUALITY, 88])
            if not success:
                raise ValueError("JPEG encoding failed")
            (out / f"{n}.jpg").write_bytes(buf.tobytes())
            clip["frames"].append([round(t, 3), boxes])
            n += 1
    finally:
        cap.release()
    if not clip["frames"]:
        raise ValueError("No frames in selected time window")
    print(src.name, len(clip["frames"]), "frames", flush=True)
    return clip


def render(out):
    raw = (out / "samples.json").read_text(encoding="utf-8")
    html = (HERE / "view.html").read_text(encoding="utf-8")
    for token, filename in [("%%CSS%%", "view.css"), ("%%ENGINE%%", "engine.js"),
                            ("%%UI%%", "view.js")]:
        html = html.replace(token, (HERE / filename).read_text(encoding="utf-8"))
    html = html.replace("%%SAMPLES%%", raw.replace("<", r"\u003c"))
    (out / "Replay.html").write_text(html, encoding="utf-8")


def main():
    ap = argparse.ArgumentParser()
    src = ap.add_mutually_exclusive_group(required=True)
    src.add_argument("--manifest", type=Path)
    src.add_argument("--video", type=Path)
    src.add_argument("--render-only", action="store_true")
    ap.add_argument("--model", type=Path)
    ap.add_argument("--out", required=True, type=Path)
    ap.add_argument("--fps", default=5, type=int, choices=range(1, 11))
    ap.add_argument("--start", type=float, default=0)
    ap.add_argument("--seconds", type=float, default=30)
    ap.add_argument("--samples-only", action="store_true")
    args = ap.parse_args()
    out = args.out.resolve()
    if args.render_only:
        render(out)
        return
    if not args.model or not args.model.is_file():
        ap.error("Provide --model path to an existing detector")
    if args.manifest:
        cfg = json.loads(args.manifest.read_text(encoding="utf-8-sig"))
        base = args.manifest.parent
    else:
        cfg = {"clips": [{"path": str(args.video.resolve()), "start": args.start,
                          "seconds": args.seconds}]}
        base = Path.cwd()
    cv2.setNumThreads(1)
    detector = Detector(args.model)
    data = {"fps": args.fps, "profile": cfg.get("profile"), "clips": [],
            "threshold": THRESHOLD, "model": hashlib.sha256(args.model.read_bytes()).hexdigest()}
    for i, item in enumerate(cfg["clips"]):
        folder = out / "frames" / str(i)
        folder.mkdir(exist_ok=True, parents=True)
        data["clips"].append(read_clip(item, base, folder, detector, args.fps))
    if not data["clips"]:
        ap.error("No input clips")
    (out / "samples.json").write_text(json.dumps(data, ensure_ascii=False,
                                     separators=(",", ":"), allow_nan=False), encoding="utf-8")
    if not args.samples_only:
        render(out)


if __name__ == "__main__":
    main()
