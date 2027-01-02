"""Offline import and render tests. No inference libraries or footage required."""
import json
import tempfile
import unittest
from pathlib import Path

from prepare import capture_identity, render


class CaptureTests(unittest.TestCase):
    def test_isolated_imports(self):
        self.assertNotEqual(capture_identity({"clips": []})["poseId"],
                            capture_identity({"clips": []})["poseId"])
        binding = {"cameraId": "camera-a", "poseId": "rev-1"}
        identity = capture_identity({"clips": [{"poseUncertain": True}], "context": binding})
        self.assertEqual(identity, {**binding, "width": 768, "height": 432})

    def test_reject_ambiguous_batch(self):
        for config in [{"profile": {"a": 2}}, {"context": {"cameraId": "a"}},
                       {"context": {"cameraId": "a", "poseId": "?"}},
                       {"clips": [{"context": {}}]}, {"clips": [{"cameraId": "b"}]},
                       {"clips": [{"poseId": "rev-2"}]}, {"clips": [{"poseUncertain": "no"}]}]:
            with self.subTest(config=config), self.assertRaises(ValueError):
                capture_identity({"clips": [], **config})

    def test_render_without_detector(self):
        with tempfile.TemporaryDirectory(dir=".") as folder:
            out = Path(folder)
            source = out / "samples.json"
            sample = {"profile": {"a": 99}, "clips": [{"title": "</script>"}]}
            source.write_text(json.dumps(sample), encoding="utf-8")
            packet = {"format": "rear-range-v2", "points": []}
            for contents, expected in [(None, None), ("null", {}), ("{", {}),
                                       ("x" * 16001, {}), (json.dumps(packet), packet)]:
                with self.subTest(contents=str(contents)[:25]):
                    if contents is not None:
                        (out / "calibration.json").write_text(contents, encoding="utf-8")
                    render(out)
                    html = (out / "Replay.html").read_text(encoding="utf-8")
                    raw = html.split("const [dataset,calibrationFile]=", 1)[1].split(";</script>", 1)[0]
                    self.assertNotIn("<", raw)
                    self.assertEqual(json.loads(raw), [{"clips": sample["clips"]}, expected])
                    self.assertEqual(json.loads(source.read_text(encoding="utf-8")), sample)
                    for marker in ["%%CALIBRATION%%", "%%ENGINE%%", "%%NEAR%%",
                                   "%%PRESENCE%%", "%%UI%%", "%%SAMPLES%%"]:
                        self.assertNotIn(marker, html)


if __name__ == "__main__":
    unittest.main()
