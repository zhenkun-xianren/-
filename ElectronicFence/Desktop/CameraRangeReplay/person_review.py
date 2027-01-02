"""Conservative person-box review for offline replay. No second model inference."""
import hashlib
import json

VERSION = "person-review-v1"


def _overlap(a, b):
    return (max(0, min(a[2], b[2])-max(a[0], b[0])) *
            max(0, min(a[3], b[3])-max(a[1], b[1])))


def _area(b):
    return (b[2]-b[0])*(b[3]-b[1])


def _same(a, b):
    cross = _overlap(a, b)
    return cross > .5*(_area(a)+_area(b)-cross)


def _appearance(image, gray, box):
    import cv2
    import numpy as np

    x, y, r, b, _ = box
    w, h = r-x, b-y
    yi = slice(y+int(.08*h), y+int(.53*h))
    xi = slice(x+int(.25*w), r-int(.25*w))
    core = gray[yi, xi]
    color = image[yi, xi]
    thumb = cv2.resize(core, (24, 36), interpolation=cv2.INTER_AREA)
    texture = cv2.absdiff(thumb, cv2.GaussianBlur(thumb, (5, 5), 1.1)).mean()
    surround = gray[max(0, y-h//5):y+h//2, max(0, x-w//2):r+w//2]
    # Only a small, relatively neutral and smooth silhouette in strong light
    # can supply shadow evidence. Darkness or lack of motion alone is insufficient.
    return (core.mean(), np.ptp(color, axis=2).mean(), texture,
            (surround > 220).mean(), (core > 230).mean(), (gray[y:b, x:r] > 235).mean())


def _reason(image, gray, box, peers, history):
    x, y, r, b, score = box
    w, h = r-x, b-y
    if score >= .75 or w < 12 or h < 28:
        return None
    supported = any(_same(box, prev) for prev in history)
    strong = [p for p in peers if p[4] >= .7 and p[4] >= score+.2]
    if score < .55 and not supported:
        for p in strong:
            # Require both containment and aligned lower edges. An independently
            # supported person or two overlapping full bodies must remain separate.
            if (_overlap(box, p) >= .75*w*h and w <= .6*(p[2]-p[0])
                    and abs(b-p[3]) <= .10*(p[3]-p[1]) and y > p[1]+.10*(p[3]-p[1])):
                return "duplicate"

    lum, chroma, texture, bright, white, clipped = _appearance(image, gray, box)
    if (score < .55 and white > .45 and clipped > .25
            and not any(p[4] >= .55 and _same(box, p) for p in history)
            and any(_overlap(box, p) > .25*w*h for p in strong)):
        return "glare"
    side = x <= 1 or r >= gray.shape[1]-1
    # Very narrow fragments lack enough area to assess surface detail reliably.
    # A partial, low-detail shape by the side is not a positive vehicle ID.
    if (side and not supported and score < .5 and w >= max(.30*h, gray.shape[1]/16)
            and h >= gray.shape[0]/3 and lum < 90
            and chroma < 8 and texture < 4 and not peers):
        return "partial"
    if side or bright < .10 or lum > 160 or texture > 4.25:
        return None

    def companion(p):
        dx = abs(x+r-p[0]-p[2])*.5
        ph = p[3]-p[1]
        return (p[4] >= .50 and ph >= 1.05*h and .5*max(w, p[2]-p[0]) <= dx <= ph
                and abs(b-p[3]) <= .3*ph and p[1] < y and not _same(box, p))

    if not any(companion(p) for p in peers+history):
        return None
    if (b < gray.shape[0]-8 and h >= gray.shape[0]*.27 and chroma < 10
            and clipped > .025):
        return "projection"
    if (b >= gray.shape[0]-8 and score < .55 and w >= .65*h and texture < 3
            and chroma < 18 and clipped > .04):
        return "projection"
    return None


class PersonReview:
    """One causal instance per video. Empty frames break temporal support."""

    def __init__(self):
        self.previous = []

    def reset(self):
        self.previous = []

    def step(self, image, time, boxes):
        import cv2

        if image.shape != (432, 768, 3):
            raise ValueError("Expected a 768 x 432 BGR image")
        if not boxes:
            self.reset()
            return {}
        if self.previous and time <= self.previous[-1][0]:
            self.reset()
        self.previous = [(t, bs) for t, bs in self.previous if time-t <= .32]
        history = [b for _, bs in self.previous for b in bs]
        gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        reasons = {}
        for k, box in enumerate(boxes):
            reason = _reason(image, gray, box, boxes[:k]+boxes[k+1:], history)
            if reason:
                reasons[str(k)] = reason
        # A repeated uncertain box can establish support for itself. Do not use
        # past decisions to permanently suppress a static person.
        self.previous.append((time, boxes))
        return reasons


def save_review(out, decisions):
    raw = (out / "samples.json").read_bytes()
    data = {"format": VERSION, "samplesSha256": hashlib.sha256(raw).hexdigest(),
            "clips": decisions}
    (out / "person-review.json").write_text(json.dumps(data, indent=2), encoding="utf-8")


def load_samples(out):
    raw = (out / "samples.json").read_bytes()
    samples = json.loads(raw.decode("utf-8-sig"))
    path = out / "person-review.json"
    if path.exists():
        review = json.loads(path.read_text(encoding="utf-8"))
        if (review["format"] != VERSION or review["samplesSha256"] != hashlib.sha256(raw).hexdigest()
                or len(review["clips"]) != len(samples["clips"])):
            raise ValueError("Review belongs to different samples. Rebuild with --review-only")
        for clip, decisions in zip(samples["clips"], review["clips"]):
            clip["personReview"] = decisions
    return samples


def review_existing(out):
    import cv2
    import numpy as np

    samples = json.loads((out / "samples.json").read_text(encoding="utf-8-sig"))
    decisions = []
    for i, c in enumerate(samples["clips"]):
        reviewer = PersonReview()
        events = {}
        for j, (t, boxes) in enumerate(c["frames"]):
            if not boxes:
                reviewer.reset()
                continue
            path = out / "frames" / str(i) / f"{j}.jpg"
            image = cv2.imdecode(np.frombuffer(path.read_bytes(), np.uint8), cv2.IMREAD_COLOR)
            if image is None:
                raise ValueError(f"Unreadable frame {path}")
            reasons = reviewer.step(image, t, boxes)
            if reasons:
                events[str(j)] = reasons
        decisions.append(events)
    save_review(out, decisions)
