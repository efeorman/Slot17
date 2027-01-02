"""1.14.0: the lighter path gives the same numbers as before, and the recording switch leaves the matches alone."""
import json
from pathlib import Path
import sys
import tempfile
import time
import types
import unittest
import unittest.mock

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "p0"))
import channelize                    # noqa: E402
import detect                        # noqa: E402
import examine                       # noqa: E402
import iqwindow                      # noqa: E402
import marking                       # noqa: E402
import phy                           # noqa: E402
import pipeline                      # noqa: E402
import recording                     # noqa: E402
import slowmode                      # noqa: E402
import watch                         # noqa: E402

FS, CENTRE = 6e6, 382.5e6


def window(seed=1, seconds=0.314, tone=True):
    rng = np.random.default_rng(seed)
    n = int(seconds * FS)
    raw = np.clip(np.rint(rng.normal(0, 90, 2 * n)), -32768, 32767).astype(np.int16)
    if tone:
        a, b = int(.1 * FS), int(.113 * FS)
        z = 2500 * np.exp(2j * np.pi * .11 * np.arange(b - a))
        raw[2 * a:2 * b:2] += z.real.astype(np.int16)
        raw[2 * a + 1:2 * b:2] += z.imag.astype(np.int16)
    return raw




def made(seed, kind="cub"):
    """A burst at 75 kHz with some quiet and noise around it, so these tests need no recording of a drive."""
    import tetra_gen
    from scipy.signal import resample_poly
    rng = np.random.default_rng(seed)
    b = resample_poly(tetra_gen.burst(kind, 4, rng), 25, 24)
    x = np.concatenate((np.zeros(300), b / np.abs(b).max(), np.zeros(300)))
    return (x + .01 * (rng.normal(size=len(x)) + 1j * rng.normal(size=len(x)))).astype(np.complex64)


BURSTS = [made(s) for s in range(6)] + [np.fromfile(p, np.complex64)[:2100]
                                        for p in sorted((ROOT / "tests/fixtures/field").glob("*.c64"))]


class SameNumbers(unittest.TestCase):
    def tearDown(self):
        channelize.use_calibration(None)

    def test_the_samples(self):
        raw = window()
        raw[:4] = (-32768, 32767, 0, -1)
        old, new = watch._iq_from_int16(raw), iqwindow.Int16Window(raw)
        self.assertEqual(len(new), len(old))
        for part in (slice(None), slice(None, None, 32), slice(1000, 2777), slice(5, 5), slice(len(old) - 9, len(old) + 9)):
            got = new[part]
            self.assertEqual(got.dtype, np.complex64)
            self.assertTrue(got.flags.c_contiguous)
            np.testing.assert_array_equal(got, old[part])
        np.testing.assert_array_equal(np.asarray(new), old)
        with self.assertRaises(TypeError):
            new[3]

    def test_the_grid_with_its_fine_bins(self):
        for ppm in (0.0, 3.7):
            channelize.use_calibration(ppm)
            raw = window(seed=3)
            keep = raw.copy()
            old = channelize.channelise(watch._iq_from_int16(raw), FS, CENTRE)
            new = slowmode.channelise(iqwindow.Int16Window(raw), FS, CENTRE, fine=True)
            np.testing.assert_array_equal(raw, keep)
            # The same bit for bit on a PC. A Raspberry Pi's processor rounds the last digit of a product differently
            # at the edges of a piece of work (242 of 98,000 powers, by 2.4e-7 of their value; a little more in the weakest fine bins).
            for name in ("power", "occupancy_hz"):
                np.testing.assert_allclose(getattr(new, name), getattr(old, name), rtol=1e-5, atol=0)
            for name in ("channel_hz", "tetra_ch"):
                np.testing.assert_array_equal(getattr(new, name), getattr(old, name))
            self.assertEqual((new.fine_count, new.fine_hz, new.frame_s), (old.fine_count, old.fine_hz, old.frame_s))
            for k in range(8):
                np.testing.assert_allclose(new.fine_bin(k), old.fine_bin(k), rtol=1e-5, atol=0)

    def test_the_slow_mode_still_has_no_fine_bins(self):
        self.assertEqual(slowmode.channelise(iqwindow.Int16Window(window()), FS, CENTRE).fine_count, 0)

    def test_the_quiet_level_is_kept_but_not_shared(self):
        ch = slowmode.channelise(iqwindow.Int16Window(window()), FS, CENTRE)
        first = ch.noise_floor()
        np.testing.assert_array_equal(first, np.percentile(ch.power, 25, axis=1))
        first[:] = 0
        self.assertGreater(ch.noise_floor().min(), 0)

    def test_the_filters_are_scipys_own(self):
        from scipy.signal import resample_poly
        rng = np.random.default_rng(5)
        for up, down, n in ((1, 10, 19500), (1, 10, 7), (48, 25, 1380), (48, 25, 31), (144, 75, 900), (1, 1, 50)):
            x = (rng.normal(size=n) + 1j * rng.normal(size=n)).astype(np.complex64)
            np.testing.assert_array_equal(phy.resample(x, up, down), resample_poly(x, up, down))
        x = rng.normal(size=300) + 1j * rng.normal(size=300)               # complex128 goes to scipy as it is
        np.testing.assert_array_equal(phy.resample(x, 48, 25), resample_poly(x, 48, 25))
        with unittest.mock.patch.object(phy, "_resample_taps", return_value=None):
            np.testing.assert_array_equal(phy.resample(x.astype(np.complex64), 48, 25),
                                          resample_poly(x.astype(np.complex64), 48, 25))

    def test_a_kept_oscillator_is_the_start_of_a_longer_one(self):
        examine._OSCILLATORS.clear()
        long = examine._oscillator(.0137, 900).copy()
        plain = np.exp(-2j * np.pi * np.mod(.0137 * np.arange(900, dtype=np.float64), 1.0)).astype(np.complex64)
        np.testing.assert_array_equal(long, plain)
        np.testing.assert_array_equal(examine._oscillator(.0137, 500), long[:500])
        examine._OSCILLATORS.clear()
        np.testing.assert_array_equal(examine._oscillator(.0137, 500), long[:500])
        for k in range(3 * examine.OSCILLATORS_MAX):
            examine._oscillator(k / 1000, 10)
        self.assertLessEqual(len(examine._OSCILLATORS), examine.OSCILLATORS_MAX)

    def test_the_decision_without_the_spectral_record(self):
        seen = 0
        for bb in BURSTS:
            full, short = examine.analyse(bb, 75e3), examine.analyse(bb, 75e3, features=False)
            self.assertEqual((short["accepted"], short["phy"]), (full["accepted"], full["phy"]))
            seen += full["accepted"]
        self.assertGreaterEqual(seen, 5)

    def test_the_ring_is_long_enough_for_a_sighting(self):
        # A tap may be 5 s old and the recording starts 3 s before it; the ring is read while it is being written.
        self.assertGreaterEqual(watch.RING_CAP_S, 5 + 3 + 1)


class EmptyChannels(unittest.TestCase):
    def test_passing_over_channels_without_a_long_enough_run_changes_no_hit(self):
        rng = np.random.default_rng(12)
        found = 0
        for trial in range(60):
            rows, cols = 60, int(rng.choice([1, 3, 4, 90, 400]))
            frame, shortest = ((0.00064, None), (0.0008, 0.00448), (0.0015, None))[trial % 3]
            power = rng.exponential(1.0, (rows, cols)).astype(np.float32)
            for row in rng.integers(0, rows, 25):                       # runs of 1 to 12 columns
                at, n = int(rng.integers(0, cols)), int(rng.integers(1, 13))
                power[row, at:at + n] += 300
            hits, kept = [], []
            for quick in (True, False):
                ch = types.SimpleNamespace(
                    power=power, channel_hz=380.0125e6 + 25e3 * np.arange(rows), frame_s=frame, duration_s=cols * frame,
                    occupancy_hz=None, noise_floor=lambda kind=np.float32 if quick else np.float64: np.ones(rows, kind),
                    tetra_ch=np.arange(rows))
                if shortest:
                    ch.min_burst_s = shortest
                history = detect.BurstHistory()
                hits.append(detect.detect(ch, 10.0, require_periodic=False, history=history, t_abs_s=5.0))
                kept.append({k: np.asarray(v).tolist() for k, v in history.by_channel.items()})
            self.assertEqual(*kept)
            # Levels apart: two kinds of floating point, so their last digits differ.
            a, b = (json.dumps([{k: v for k, v in h.items() if not k.endswith("_db")} for h in x], default=float) for x in hits)
            self.assertEqual(a, b)
            found += len(hits[0])
        self.assertGreater(found, 200)


class Switch(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.dir = Path(folder.name)
        self.file = self.dir / "config" / "recording.json"

    def test_off_unless_turned_on(self):
        self.assertFalse(recording.wanted(self.file))
        recording.set_wanted(True, self.file)
        self.assertTrue(recording.wanted(self.file))
        recording.set_wanted(False, self.file)
        self.assertFalse(recording.wanted(self.file))
        self.assertFalse(self.file.exists())                    # so it can be turned off on a full disk
        self.assertEqual(list(self.file.parent.iterdir()), [])
        for bad in ("", "[]", '{"recording": "yes"}', '{"recording": 1}'):
            self.file.write_text(bad)
            self.assertFalse(recording.wanted(self.file))

    def write(self, switch):
        r = recording.Recorder(self.dir / "s", min_free=0, health_min_free=0, switch=switch).start()
        for event in ({"event_type": "rf_health"}, {"event_type": "candidate", "confirmed": False},
                      {"event_type": "candidate", "confirmed": None}, {"event_type": "candidate", "confirmed": True},
                      {"event_type": "pulse"}, {"event_type": "host_health"}, {"event_type": "runtime_failure"},
                      {"event_type": "mark_recording"}, {"event_type": "human_observation"},
                      {"event_type": "clock_step"}, {"event_type": "telemetry_error"}):
            self.assertTrue(r.event(event))
        state = r.samples("a.c64", np.zeros(8, np.complex64), {})
        self.assertTrue(r.stop())
        lines = [json.loads(x) for x in (self.dir / "s/events.jsonl").read_text().splitlines()]
        return state, lines, r.snapshot()

    def test_off_keeps_what_the_phone_needs(self):
        state, lines, snap = self.write(lambda: False)
        self.assertEqual(state, "recording_off")
        self.assertEqual([e["event_type"] for e in lines], ["candidate", "pulse", "runtime_failure", "mark_recording",
                                                            "human_observation", "clock_step", "telemetry_error"])
        self.assertTrue(lines[0]["confirmed"])
        self.assertFalse((self.dir / "s/a.c64").exists())
        self.assertEqual((snap["recording"], snap["skipped_data"], snap["dropped_events"]), (False, 0, 0))

    def test_on_keeps_everything(self):
        state, lines, snap = self.write(lambda: True)
        self.assertEqual((state, len(lines), snap["recording"]), ("queued", 11, True))
        self.assertTrue((self.dir / "s/a.c64").exists())

    def test_it_changes_while_running(self):
        on = [False]
        every, recording.SPACE_CHECK_S = recording.SPACE_CHECK_S, 0.05
        self.addCleanup(setattr, recording, "SPACE_CHECK_S", every)
        r = recording.Recorder(self.dir / "s", switch=lambda: on[0]).start()
        self.addCleanup(r.stop)
        on[0] = True
        until = time.monotonic() + 5
        while not r.recording and time.monotonic() < until:
            time.sleep(.01)
        self.assertTrue(r.recording)

    def test_the_detector_asks_the_switch(self):
        self.assertIn("recording.Recorder(outdir, switch=recording.wanted)", (ROOT / "p0/watch.py").read_text(encoding="utf-8"))

    def test_a_sighting_made_while_off_stays_without_samples(self):
        # Found in review: turned on within the 3 s after the tap, its six seconds were saved after all.
        r = types.SimpleNamespace(recording=False, samples=lambda *a: self.fail("samples were saved"), event=lambda e: True)
        ring = types.SimpleNamespace(write=20000, extract=lambda *a: self.fail("samples were copied"))
        ctx = types.SimpleNamespace(recorder=r, outdir=str(self.dir), fs=1000, centre=382.5, events=[],
                                    stats=types.SimpleNamespace(event_errors=0, discontinuities=[]))
        marks = marking.Marks(ctx, ring)
        (self.dir / "marks/m1.request.json").write_text(json.dumps({"utc": time.time(), "label": "police"}))
        marks.poll()
        self.assertEqual([e["event_type"] for e in ctx.events], ["human_observation", "mark_recording"])
        self.assertEqual(ctx.events[-1]["state"], "recording_off")
        r.recording, ring.write, marks.last_poll = True, 30000, -1e30
        marks.poll()
        self.assertEqual(len(ctx.events), 2)

    def test_a_package_of_some_minutes_dates_early_lines_and_holds_only_its_sightings(self):
        import support
        path = self.dir / "events.jsonl"
        path.write_text("".join(json.dumps(e) + "\n" for e in (
            {"event_type": "candidate", "confirmed": True, "classification": "tetra_training_match", "utc": 1010},
            {"event_type": "clock_step", "delta_s": 3600, "utc": 4620},
            {"event_type": "human_observation", "mark_id": "in", "utc": 4630},
            {"event_type": "mark_recording", "mark_id": "in", "state": "recording_off"},
            {"event_type": "human_observation", "mark_id": "out", "utc": 5000},
            {"event_type": "mark_recording", "mark_id": "out", "state": "recording_off"})))
        marked = set()
        kept = [json.loads(x) for x in support.events(path, 4600, (0, 1), marked=marked)]
        self.assertEqual([e["event_type"] for e in kept], ["candidate", "clock_step", "human_observation", "mark_recording"])
        self.assertEqual(marked, {"in"})
        undated = [json.loads(x)["event_type"] for x in support.events(path, None, (0, 1))]
        self.assertEqual(undated, ["candidate", "clock_step"])

    def test_a_sighting_is_written_down_without_samples(self):
        r = recording.Recorder(self.dir / "s", switch=lambda: False).start()

        def extract(*_):
            raise AssertionError("the samples were copied for nothing")
        ctx = types.SimpleNamespace(recorder=r, outdir=str(self.dir / "s"), fs=1000, centre=382.5, events=[],
                                    stats=types.SimpleNamespace(event_errors=0, discontinuities=[]))
        marks = marking.Marks(ctx, types.SimpleNamespace(write=20000, extract=extract))
        marks.pending = [(5000, time.monotonic() - 1, {"mark_id": "m1"}, 0, 0.0)]
        marks.poll()
        self.assertTrue(r.stop())
        self.assertEqual(ctx.events[-1]["state"], "recording_off")

    def test_the_same_matches_with_recording_on_and_off(self):
        channelize.use_calibration(0.0)
        self.addCleanup(channelize.use_calibration, None)
        from scipy.signal import resample_poly
        raw = window(seed=8, tone=False)
        for k, bb in enumerate(BURSTS[:3] + BURSTS[-3:]):
            u = resample_poly(bb[:1380], 80, 1)
            a, channel = int((.02 + .035 * k) * FS), 20 + 25 * k
            u = 900 * u / np.abs(u).max() * np.exp(2j * np.pi * (channelize.BASE_UL_HZ + 25e3 * channel - CENTRE) / FS
                                                   * np.arange(len(u)))
            raw[2 * a:2 * (a + len(u)):2] += np.rint(u.real).astype(np.int16)
            raw[2 * a + 1:2 * (a + len(u)):2] += np.rint(u.imag).astype(np.int16)
        got = {}
        for on in (True, False):
            r = recording.Recorder(self.dir / str(on), min_free=0, health_min_free=0, switch=lambda: on).start()
            stats = watch.Stats()
            stats.fs = FS
            ctx = watch.Ctx(fs=FS, centre=382.5, dl=set(), threshold_db=6.0, overlap_s=0.064, outdir=str(self.dir),
                            save_snippets=True, log_candidates=False, recorder=r,
                            trend=detect.TrendTracker() if hasattr(detect, "TrendTracker") else watch.TrendTracker(),
                            history=detect.BurstHistory(), gain=(12, 12, 12), stats=stats, events=[], verbose=False,
                            confirm=True, t_start=0.0, t_start_mono=0.0, notifier=None, confirm_workers=1, own_s=None,
                            hop_s=30.0)
            pipeline.process_window(iqwindow.Int16Window(raw), None, len(raw) // 2, 0, ctx)
            self.assertTrue(r.stop())
            lines = [json.loads(x) for x in (self.dir / str(on) / "events.jsonl").read_text().splitlines()]
            got[on] = [(e["tetra_channel"], e["matched_burst"], e["peak_snr_db"]) for e in lines
                       if e["event_type"] == "candidate" and e["confirmed"]]
            self.assertIsNotNone(ctx.rf_health)
            files = {p.suffix for p in (self.dir / str(on)).iterdir()}
            self.assertEqual((".c64" in files, ".power" in files), (on, False))
        self.assertGreaterEqual(len(got[True]), 3)
        self.assertEqual(got[True], got[False])


if __name__ == "__main__":
    unittest.main()
