"""Generate an offline review page from a local video or a list of time windows."""
import argparse
import hashlib
import json
import math
import os
import re
import uuid
from pathlib import Path
from person_review import PersonReview, load_samples, review_existing, save_review

HERE = Path(__file__).resolve().parent
W, H = 768, 432
THRESHOLD = 0.35


class Detector:
    """YOLOv8n-416, RGB, top-left letterbox, raw COCO output without NMS."""

    def __init__(self, file):
        import onnxruntime as ort

        opts = ort.SessionOptions()
        opts.intra_op_num_threads = min(os.cpu_count() or 1, 4)
        opts.inter_op_num_threads = 1
        opts.add_session_config_entry("session.intra_op.allow_spinning", "0")
        self.model = ort.InferenceSession(str(file), opts, providers=["CPUExecutionProvider"])
        self.key = self.model.get_inputs()[0].name

    def __call__(self, image):
        import cv2
        import numpy as np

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


def capture_identity(cfg):
    if cfg.get("profile") is not None:
        raise ValueError("Legacy profile has no pose binding. Keep it with its original recordings.")
    context = cfg.get("context", {"cameraId": "local", "poseId": uuid.uuid4().hex})
    if not isinstance(context, dict) or set(context) != {"cameraId", "poseId"} or not all(
            isinstance(v, str) and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,63}", v)
            for v in context.values()):
        raise ValueError("Specify cameraId and poseId together using simple identifiers")
    for item in cfg["clips"]:
        if any(k in item for k in ("context", "cameraId", "poseId", "profile")):
            raise ValueError("Use one camera and mounting revision per manifest, at the top level only")
        if not isinstance(item.get("poseUncertain", False), bool):
            raise ValueError("poseUncertain must be a boolean")
    return {**context, "width": W, "height": H}


def read_clip(item, base, out, detector, fps, context):
    reviewer = PersonReview()
    decisions = {}
    import cv2

    src = (base / item["path"]).resolve()
    start = float(item.get("start", 0))
    seconds = float(item.get("seconds", 30))
    if not (0 <= start and 0 < seconds <= 600):
        raise ValueError("Invalid time window")
    clip = {"title": item.get("title", src.stem), "note": item.get("note", ""),
            "zone": item.get("zone"), "ref": item.get("ref"), "frames": []}
    if item.get("poseUncertain"):
        clip["poseUncertain"] = True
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
            if "sourceWidth" not in context:
                context.update(sourceWidth=w, sourceHeight=h)
            elif (context["sourceWidth"], context["sourceHeight"]) != (w, h):
                raise ValueError("Different source dimensions require separate capture batches")
            if (w, h) != (W, H):
                image = cv2.resize(image, (W, H))
            boxes = detector(image)
            reasons = reviewer.step(image, round(t, 3), boxes)
            if reasons:
                decisions[str(n)] = reasons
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
    return clip, decisions


def render(out):
    samples = load_samples(out)
    samples.pop("profile", None)  # never reactivate legacy, unscoped coefficients
    calibration = out / "calibration.json"
    packet = None
    if calibration.exists():
        try:
            if calibration.stat().st_size > 16000:
                raise ValueError("File too large")
            packet = json.loads(calibration.read_text(encoding="utf-8-sig"))
            json.dumps(packet, allow_nan=False)
            if packet is None:
                raise ValueError("Empty calibration")
        except ValueError:
            packet = {}  # render the detections, report invalid calibration in the viewer
    raw = json.dumps([samples, packet], ensure_ascii=False, separators=(",", ":"),
                     sort_keys=True, allow_nan=False)
    html = (HERE / "view.html").read_text(encoding="utf-8")
    for token, filename in [("%%CSS%%", "view.css"), ("%%ENGINE%%", "engine.js"),
                            ("%%NEAR%%", "near-zone.js"), ("%%PRESENCE%%", "presence.js"),
                            ("%%CALIBRATION%%", "calibration.js"), ("%%UI%%", "view.js")]:
        html = html.replace(token, (HERE / filename).read_text(encoding="utf-8"))
    html = html.replace("%%SAMPLES%%", raw.replace("<", r"\u003c"))
    (out / "Replay.html").write_text(html, encoding="utf-8")


def main():
    ap = argparse.ArgumentParser()
    src = ap.add_mutually_exclusive_group(required=True)
    src.add_argument("--manifest", type=Path)
    src.add_argument("--video", type=Path)
    src.add_argument("--render-only", action="store_true")
    src.add_argument("--review-only", action="store_true",
                     help="Recheck the saved images and existing person boxes without running YOLO")
    ap.add_argument("--model", type=Path)
    ap.add_argument("--camera-id")
    ap.add_argument("--pose-id")
    ap.add_argument("--out", required=True, type=Path)
    ap.add_argument("--fps", default=5, type=int, choices=range(1, 11))
    ap.add_argument("--start", type=float, default=0)
    ap.add_argument("--seconds", type=float, default=30)
    ap.add_argument("--samples-only", action="store_true")
    args = ap.parse_args()
    if (args.camera_id is not None or args.pose_id is not None) and not (
            args.video and args.camera_id and args.pose_id):
        ap.error("Use both --camera-id and --pose-id with --video only")
    out = args.out.resolve()
    if args.review_only:
        review_existing(out)
    if args.render_only or args.review_only:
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
        if args.camera_id:
            cfg["context"] = {"cameraId": args.camera_id, "poseId": args.pose_id}
        base = Path.cwd()
    context = capture_identity(cfg)
    if (out / "samples.json").exists() or (out / "frames").exists():
        ap.error("Use a fresh capture directory, or --render-only for existing samples")
    import cv2

    cv2.setNumThreads(1)
    detector = Detector(args.model)
    data = {"fps": args.fps, "context": context, "clips": [],
            "threshold": THRESHOLD, "model": hashlib.sha256(args.model.read_bytes()).hexdigest()}
    decisions = []
    for i, item in enumerate(cfg["clips"]):
        folder = out / "frames" / str(i)
        folder.mkdir(exist_ok=True, parents=True)
        clip, events = read_clip(item, base, folder, detector, args.fps, context)
        data["clips"].append(clip)
        decisions.append(events)
    if not data["clips"]:
        ap.error("No input clips")
    (out / "samples.json").write_text(json.dumps(data, ensure_ascii=False,
                                     separators=(",", ":"), allow_nan=False), encoding="utf-8")
    save_review(out, decisions)
    if not args.samples_only:
        render(out)


if __name__ == "__main__":
    main()
