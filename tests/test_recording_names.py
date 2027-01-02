"""Two candidates on one channel in one window keep a recording each (1.13.0).

A user's 21-minute drive on 1.10.0 reported 9 "recording data errors", so the detector called itself degraded although
the card was fine, and 11 recording names in recordings.jsonl came twice. The energy search's candidate and a burst the
second look proposed on the same channel both became wNNNNNNNN-chNN.c64. In one batch the second overwrote the first's
.tmp, the first rename moved it into place and the second rename failed; in two batches the second silently replaced
the first.
"""
import json
from pathlib import Path
import sys
import tempfile
import time
import unittest
from unittest.mock import patch

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "p0"))
import channelize    # noqa: E402
import confirmation  # noqa: E402
import pipeline      # noqa: E402
import recording     # noqa: E402
import watch         # noqa: E402


def lines(path):
    return [json.loads(line) for line in Path(path).read_text(encoding="utf-8").splitlines()] if Path(path).exists() else []


class EventIds(unittest.TestCase):
    def test_a_second_candidate_on_a_channel_gets_its_own_id(self):
        taken = set()
        self.assertEqual(pipeline.event_id_for("w00003508", 163, taken), "w00003508-ch163")
        self.assertEqual(pipeline.event_id_for("w00003508", 163, taken), "w00003508-ch163-2")
        self.assertEqual(pipeline.event_id_for("w00003508", 52, taken), "w00003508-ch52")
        self.assertEqual(pipeline.event_id_for("w00003508", 163, taken), "w00003508-ch163-3")
        self.assertEqual(pipeline.event_id_for("w00003508", 163), "w00003508-ch163", "without the window's list, as before")


class Recorder(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def recorder(self):
        return recording.Recorder(self.dir, min_free=0, sync=lambda directory: None)

    def test_a_name_given_twice_keeps_the_first_and_is_no_fault(self):
        r = self.recorder()
        r.samples("w3508-ch163.c64", np.full(10, 1, np.complex64), {"n": 1})
        r.samples("w3508-ch163.c64", np.full(20, 2, np.complex64), {"n": 2})
        r.start()
        self.assertTrue(r.stop())
        self.assertEqual([(o["name"], o["state"], o["bytes"]) for o in lines(self.dir / "recordings.jsonl")],
                         [("w3508-ch163.c64", "written", 80), ("w3508-ch163.c64", "duplicate_name", 160)])
        np.testing.assert_array_equal(np.fromfile(self.dir / "w3508-ch163.c64", np.complex64), np.full(10, 1, np.complex64))
        self.assertEqual(json.loads((self.dir / "w3508-ch163.c64.json").read_text())["n"], 1)
        self.assertEqual((r.data_errors, r.duplicate_names, r.skipped_data), (0, 1, 1))
        self.assertEqual(list(self.dir.glob("*.tmp")), [])
        self.assertEqual(r.snapshot()["duplicate_names"], 1)

        later = self.recorder()                          # in a later batch, or after the first has been written
        later.samples("w3508-ch163.c64", np.full(30, 3, np.complex64), {"n": 3})
        later.start()
        self.assertTrue(later.stop())
        self.assertEqual(lines(self.dir / "recordings.jsonl")[-1]["state"], "duplicate_name")
        np.testing.assert_array_equal(np.fromfile(self.dir / "w3508-ch163.c64", np.complex64), np.full(10, 1, np.complex64))
        self.assertEqual(later.data_errors, 0)

    def test_a_refused_duplicate_does_not_degrade_the_detector(self):
        class Stats:
            worker_alive = True
            quiet_windows = 0
        stats = Stats()
        for name in ("overflow", "callback_errors", "window_errors", "event_errors", "confirm_errors",
                     "telemetry_errors", "heartbeat_errors", "metadata_errors"):
            setattr(stats, name, 0)
        recorder = {"dropped_events": 0, "data_errors": 0, "event_errors": 0, "skipped_data": 1, "duplicate_names": 1,
                    "alive": True}
        self.assertEqual([r["fault"] for r in watch._recorded_faults(stats, recorder)], [])


class OneWindow(unittest.TestCase):
    """The whole path: the energy search and a proposal on channel 52 in one window, the proposal recognised."""

    def test_both_candidates_keep_their_own_event_and_recording(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        folder = Path(tmp.name)
        writer = recording.Recorder(folder, min_free=0, sync=lambda directory: None)
        ctx = watch.Ctx(stats=watch.Stats(), fs=1000, centre=382.5, dl=None, threshold_db=6,
                        trend=watch.TrendTracker(), t_start=time.time(), events=[], verbose=False, confirm=True,
                        save_snippets=True, hop_s=0.25, confirm_workers=1)
        ctx.recorder = writer
        energy = {"tetra_channel": 52, "frequency_hz": 381.3e6, "peak_snr_db": 20.0,
                  "burst_intervals_s": [[0.05, 0.064]], "first_s": 0.05, "last_s": 0.05, "coincident_channels": False}
        proposal = dict(energy, burst_intervals_s=[[0.15, 0.164]], first_s=0.15, last_s=0.15, proposed=True)

        def confirm(iq, fs, centre_hz, h, selected_index=None):
            recognised = bool(h.get("proposed"))
            h["confirmed"] = recognised
            if recognised:
                h["matched_burst"] = {"start_s": 0.15, "stop_s": 0.164}
            h["confirm"] = {"seconds": 0.01, "phy": []}
            size = 20 if recognised else 10
            return np.full(size, 1 + recognised, np.complex64), {"segments": [{"offset": 0, "count": size}]}

        p = np.ones((1, 250), np.float32)
        ch = channelize.Channelised(p, np.array([381.3e6]), np.array([52]), .001, 382.5e6, 1000)
        with patch.object(pipeline.slowmode, "channelise", return_value=ch), \
             patch.object(pipeline, "detect", return_value=[dict(energy), dict(proposal)]), \
             patch.object(confirmation, "confirm", confirm):
            writer.start()
            pipeline.process_window(np.ones(250, np.complex64), None, 250, 250, ctx, t_abs_s=0.0)
            self.assertTrue(writer.stop())
        candidates = [e for e in lines(folder / "events.jsonl") if e.get("event_type") == "candidate"]
        self.assertEqual(sorted((e["event_id"], bool(e["confirmed"])) for e in candidates),
                         [("w00000001-ch52", True), ("w00000001-ch52-2", False)], "the match keeps the plain id")
        written = {o["name"]: (o["state"], o["bytes"]) for o in lines(folder / "recordings.jsonl")}
        self.assertEqual(written, {"w00000001-ch52.c64": ("written", 160), "w00000001-ch52-2.c64": ("written", 80)})
        self.assertEqual({e["snippet"] for e in candidates}, set(written))
        self.assertEqual(writer.data_errors, 0)


if __name__ == "__main__":
    unittest.main()
