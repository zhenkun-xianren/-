import json
from pathlib import Path
import tempfile
import unittest
from prepare import (check_review, check_split, event_matches, tracks, windows,
                     sequence, CHANNELS, N, save_json, digest)


class DataChecks(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.d = Path(self.tmp.name)
        self.a = dict(role="训练", sha="one", group="day1", subject="A", begin_us=10, end_us=20)
        self.b = dict(role="独立验证", sha="two", group="day2", subject="B", begin_us=21, end_us=30)
        self.review = dict(原始SHA256="abc", 采集单SHA256="xyz", 用途="训练", 已核实静止=True,
                           对象代号="A", 类别="人")
        self.card = dict(来源="现场", 叉车状态="静止", 用途="调试", 方向="后", 雷达编号=2,
                         现场人数=1, 现场依据="同步确认", 事件=[])
        self.event = dict(开始毫秒=0, 结束毫秒=3000, 时间误差毫秒=50, 对应点号=5,
                          依据级别="现场确认", 对象代号="A", 实际类别="人")
        self.q = dict(原始SHA256="abc", 无法解析=0, 时间倒退=0, 无头目标帧=0)

    def test_reject_leakage(self):
        check_split([self.a,self.b])
        for field in ("group", "sha", "subject", "begin_us"):
            with self.subTest(field=field), self.assertRaises(ValueError):
                check_split([self.a, dict(self.b, **{field: self.a[field]})])

    def test_review_needs_rear_and_stationary(self):
        check_review(self.review, self.card, self.q, "xyz")
        for diff in (dict(叉车状态="移动"), dict(来源="模拟"), dict(雷达编号=4),
                     dict(现场人数=0), dict(用途="独立验证"), dict(现场依据="未知")):
            with self.assertRaises(ValueError):
                check_review(self.review, dict(self.card, **diff), self.q, "xyz")
        with self.assertRaises(ValueError):
            check_review(self.review, self.card, self.q, "altered")
        with self.assertRaises(ValueError):
            check_review(self.review, self.card, dict(self.q,时间倒退=1), "xyz")

    def test_no_guess_from_scene(self):
        self.assertFalse(event_matches(self.card, self.review, 5, 50, 2950))
        for diff in (dict(对应点号=None), dict(对象代号="B"), dict(时间误差毫秒=None),
                     dict(依据级别="现场描述对齐"), dict(实际类别="固定物")):
            self.card["事件"] = [dict(self.event, **diff)]
            self.assertFalse(event_matches(self.card, self.review, 5, 50, 2950))

    def test_time_uncertainty(self):
        self.card["事件"] = [self.event]
        self.assertTrue(event_matches(self.card, self.review, 5, 50, 2950))
        self.assertFalse(event_matches(self.card, self.review, 5, 49, 2950))
        self.assertFalse(event_matches(self.card, self.review, 5, 50, 2951))
        self.assertFalse(event_matches(self.card, self.review, 6, 50, 2950))
        self.assertFalse(event_matches(self.card, None, 5, 50, 2950))

    def fixture(self, mid=None, count=100):
        points, cycles = [], []
        for i in range(count):
            c = dict(header_line=i, us=i*40000, status="结构完整", gap_us=40000, sequence="连续")
            p = dict(header_line=i, ms=i*40, us=i*40000+100, x_m=1, y_m=3, id=3,
                     kind="target", rcs_dbsm=20, vx_mps=0, vy_mps=0, dyn=0)
            if i == 38 and mid:
                mid(c,p)
            points.append(p)
            cycles.append(c)
        for name, a in [("03_报文.jsonl", points), ("04_周期.jsonl", cycles)]:
            (self.d/name).write_text("".join(json.dumps(x)+"\n" for x in a),encoding="utf-8")
        return list(tracks(self.d))

    def test_nonoverlapping(self):
        tr = self.fixture(count=149)
        self.assertEqual(len(tr),1)
        a, b = list(windows(tr[0]))
        self.assertLess(a[-1]["ms"], b[0]["ms"])
        arr = sequence(a)
        self.assertEqual((len(arr),len(arr[0])), (N,len(CHANNELS)))
        self.assertEqual(arr[0], [0,0,0,0,0,20,0])
        self.assertEqual(arr[-1],arr[0])

    def test_bad_track_never_bridged(self):
        for change in (lambda c,p:c.update(status="完整空周期"),
                       lambda c,p:c.update(status="不完整或重复"),
                       lambda c,p:c.update(sequence="跳号"),
                       lambda c,p:c.update(gap_us=500000),
                       lambda c,p:p.update(rcs_dbsm=-64),
                       lambda c,p:p.update(id=90),
                       lambda c,p:p.update(x_m=2.0),
                       lambda c,p:p.update(us=c["us"]+70000)):
            tr = self.fixture(change, count=70)
            self.assertGreater(len(tr), 1)
            self.assertFalse([w for chain in tr for w in windows(chain)])

    def test_exact_wrap(self):
        self.assertEqual(len(self.fixture(lambda c,p:c.update(sequence="正常回卷"))),1)

    def test_empty_rejected_and_tampering(self):
        from experiment import data
        win = self.d/"windows.jsonl"
        win.write_text("", encoding="utf-8")
        save_json(self.d/"index.json",dict(windows_sha256=digest(win), status="WAIT_LABELS",
                                         missing=["训练-人"], unmatched=[], frames=N, channels=CHANNELS))
        self.assertIsNone(data(self.d))
        win.write_text("{}\n", encoding="utf-8")
        with self.assertRaises(ValueError):
            data(self.d)

    def test_causal_features(self):
        import torch
        from experiment import tcn_model
        torch.set_num_threads(2)
        aa = torch.randn(2,N,len(CHANNELS))
        net = tcn_model(aa).eval()
        def hidden(x):
            return net.stack(net.project(((x-net.mu)/net.scale).transpose(1,2)))
        bb = aa.clone()
        bb[:, 30:, :] += 25
        torch.testing.assert_close(hidden(aa)[:, :, :30], hidden(bb)[:, :, :30])

    def test_synthetic_comparison(self):
        # Private temporary fixture, never ingest synthetic observations as SR71-1 field logs.
        from experiment import compare
        dst = self.d/"test"
        win = self.d/"windows.jsonl"
        with win.open("x",encoding="utf-8") as f:
            for role in [self.a,self.b]:
                for k, label in enumerate(("固定物","人")):
                    meta = dict(role, subject=role["subject"]+str(k))
                    for i in range(8):
                        frame = [0., 0., 0., 0., 0., float(20+k), 0.]
                        w = dict(meta, radar=2, capture=meta["subject"], id=1, start_ms=i*2000,
                                 end_ms=i*2000+1960, label=label, signal=[frame]*N)
                        f.write(json.dumps(w)+"\n")
        save_json(self.d/"index.json",dict(windows_sha256=digest(win), status="OFFLINE_REVIEW",
                                         frames=N, channels=CHANNELS))
        self.assertEqual(compare(self.d, dst), 0)
        self.assertTrue((dst/"comparison.json").is_file())
        self.assertFalse(list(dst.glob("*.onnx")))


if __name__ == "__main__":
    unittest.main()
