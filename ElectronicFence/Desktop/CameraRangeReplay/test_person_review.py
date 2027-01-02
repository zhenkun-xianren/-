"""Synthetic feature, overlap and isolation tests. Does not load a detection model."""
import json
import tempfile
import unittest
from pathlib import Path

import numpy as np

from person_review import PersonReview, load_samples, save_review


class ReviewTests(unittest.TestCase):
    def setUp(self):
        self.review = PersonReview()
        self.scene = np.full((432, 768, 3), 160, np.uint8)

    def test_static_person_and_companion(self):
        a = [130, 80, 225, 390, .65]
        b = [195, 85, 280, 392, .71]
        for i in range(30):
            self.assertEqual(self.review.step(self.scene, i/5, [a, b]), {})

    def test_dark_shape_requires_bright_surround_and_companion(self):
        person = [70, 60, 165, 400, .64]
        shape = [180, 150, 240, 380, .69]
        self.scene[150:380, 180:240] = 65
        self.assertEqual(self.review.step(self.scene, 0, [person, shape]), {})
        self.review.reset()
        self.scene[:] = 252
        self.scene[160:380, 180:240] = 65
        self.assertEqual(self.review.step(self.scene, 1, [shape]), {})
        self.assertEqual(self.review.step(self.scene, 1.2, [person, shape]), {"1": "projection"})
        self.assertEqual(self.review.step(self.scene, 1.4, [shape]), {"0": "projection"})
        self.assertEqual(self.review.step(self.scene, 1.6, [shape]), {})
        self.assertEqual(self.review.step(self.scene, 2.0, [person, shape]), {"1": "projection"})
        self.review.step(self.scene, 2.05, [])
        self.assertEqual(self.review.step(self.scene, 2.1, [shape]), {})

    def test_weak_nested_fragment_preserves_independent_track(self):
        main = [100, 80, 250, 420, .88]
        part = [160, 230, 210, 419, .42]
        self.assertEqual(self.review.step(self.scene, 0, [part, main]), {"0": "duplicate"})
        self.review.reset()
        self.review.step(self.scene, 1, [part])
        self.assertEqual(self.review.step(self.scene, 1.2, [main, part]), {})
        self.assertEqual(self.review.step(self.scene, 3, [main, part]), {"1": "duplicate"})

    def test_side_and_overexposure(self):
        self.scene[:] = 50
        self.assertEqual(self.review.step(self.scene, 0, [[0, 145, 36, 305, .40]]), {})
        self.assertEqual(self.review.step(self.scene, 1, [[700, 115, 768, 295, .48]]), {"0": "partial"})
        self.scene[:] = 246
        a, b = [300, 120, 420, 340, .81], [395, 120, 450, 220, .45]
        self.assertEqual(self.review.step(self.scene, 2, [a, b]), {"1": "glare"})
        self.assertEqual(self.review.step(self.scene, 2.1, [b]), {})

    def test_isolation(self):
        with tempfile.TemporaryDirectory(dir=".") as tmp:
            out = Path(tmp)
            source = out / "samples.json"
            raw = {"clips": [{"frames": [[0, [[9, 8, 100, 90, .45]]]]}]}
            source.write_text(json.dumps(raw), encoding="utf-8")
            self.assertEqual(load_samples(out), raw)
            save_review(out, [{"0": {"0": "projection"}}])
            self.assertIn("personReview", load_samples(out)["clips"][0])
            self.assertEqual(json.loads(source.read_text(encoding="utf-8")), raw)
            source.write_text(json.dumps(raw, indent=2), encoding="utf-8")
            with self.assertRaises(ValueError):
                load_samples(out)


if __name__ == "__main__":
    unittest.main()
