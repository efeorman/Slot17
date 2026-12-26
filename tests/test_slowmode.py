#!/usr/bin/env python3
"""The Raspberry Pi 4 mode (p0/slowmode.py): when it is on, what it changes, and that it changes nothing when off.

The join is driven by hand on a clock of the test's own (as test_rtlsdr.Timing does), so a join slower than the
sticks is exact and takes no real time: these tests are the same on a Pi 4, a Pi 5 and under emulation.
"""
import collections
import io
import json
import platform
import sys
import tempfile
import threading
import time
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "p0"))
sys.path.insert(0, str(ROOT / "tests"))
import receiver_rtlsdr as R  # noqa: E402
import rtl_combine as C  # noqa: E402
import slowmode  # noqa: E402
import watch  # noqa: E402
from test_rtlsdr import Clock, Sink, rx_with  # noqa: E402

PI4 = b"Raspberry Pi 4 Model B Rev 1.5\x00"
PI5 = b"Raspberry Pi 5 Model B Rev 1.0\x00"


class Wanted(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        self.settings = self.dir / "slot17-receiver.json"
        self.model = self.dir / "model"

    def tearDown(self):
        self.tmp.cleanup()

    def wanted(self, board=None, setting=None):
        if board is not None:
            self.model.write_bytes(board)
        if setting is not None:
            self.settings.write_text(json.dumps(setting))
        return slowmode.wanted(self.settings, self.model)

    def test_a_raspberry_pi_5_stays_as_it_was(self):
        self.assertIsNone(self.wanted(PI5, {"kind": "rtlsdr2"}))
        self.assertIsNone(self.wanted(b"Raspberry Pi Compute Module 5 Rev 1.0\x00"))

    def test_on_for_a_pi_4_a_pi_400_and_a_compute_module_4(self):
        for board in (PI4, b"Raspberry Pi 400 Rev 1.0\x00", b"Raspberry Pi Compute Module 4 Rev 1.1\x00"):
            self.assertEqual(self.wanted(board), board.rstrip(b"\0").decode())

    def test_off_without_a_device_tree(self):
        self.assertIsNone(self.wanted())                  # a PC: no model file, no setting

    def test_the_setting_decides_either_way(self):
        self.assertIsNone(self.wanted(PI4, {"kind": "rtlsdr2", "slow_computer": False}))
        self.assertIn("slow_computer", self.wanted(PI5, {"kind": "rtlsdr2", "slow_computer": True}))
        self.assertIn("slow_computer", self.wanted(None, {"slow_computer": True}))

    def test_an_unreadable_settings_file_leaves_it_to_the_board(self):
        self.settings.write_text("{not json")
        self.assertIsNone(self.wanted(PI5))
        self.assertIsNotNone(self.wanted(PI4))


class Conversion(unittest.TestCase):
    def test_the_same_values_bit_for_bit(self):
        rng = np.random.default_rng(4)
        seg = rng.integers(-32768, 32768, 2 * 50_000, dtype=np.int16)
        seg[:8] = [-32768, 32767, 0, -1, 1, 0, -32768, -32768]
        old, new = watch._iq_from_int16(seg), slowmode.iq_from_int16(seg)
        self.assertEqual(new.dtype, np.complex64)
        self.assertEqual(old.dtype, new.dtype)
        self.assertTrue(np.array_equal(old.view(np.uint32), new.view(np.uint32)))


class SlowSink(Sink):
    def __init__(self):
        super().__init__()
        self.skipped = 0

    def skip(self, count):
        self.calls.append(("skip", count))
        self.skipped += count


class CatchUp(unittest.TestCase):
    """A join that manages half the sticks' rate, on the test's clock."""

    T = R.BUF_LEN / 2 / 2_560_000                     # one transfer, 12.8 ms

    def setUp(self):
        self.clock = Clock()
        self.rx, _ = rx_with(clock=self.clock)
        self.rx.open()
        self.sink = SlowSink()
        self.rx.bind(self.sink)
        self.rx._t_start = self.clock.t
        self.joined = []

        def join(raw):
            self.rx._started = True
            self.joined.append(len(raw[0]) // 2)
        self.rx._join = join
        self.buf = np.full(R.BUF_LEN, 128, np.uint8)

    def run_for(self, seconds, join_every=16):
        """Both sticks' transfers in turn, a timing check each second, and a join only every `join_every`
        transfers: 8 per stick, 102 ms of samples, while one join takes at most a batch of 50 ms."""
        start = self.clock.t
        next_check = start + R.CHECK_S
        n = 0
        while self.clock.t - start < seconds:
            n += 1
            self.clock.t = start + (n // 2 + 1) * self.T
            while next_check <= self.clock.t:
                self.rx._check_timing(next_check)
                next_check += R.CHECK_S
            self.rx._on_transfer(self.rx.sticks[n % 2], self.buf.ctypes.data, R.BUF_LEN)
            if n % join_every == 0:
                self.rx.join_once()

    def test_a_slow_join_passes_over_the_backlog_of_both_sticks_at_once(self):
        self.rx.catch_up_s = 1.0
        R_MAX = R.MAX_BLOCKS
        R.MAX_BLOCKS = R.BATCH_BLOCKS                 # one batch per join: half the sticks' rate
        try:
            self.run_for(12.0)
        finally:
            R.MAX_BLOCKS = R_MAX
        a, b = self.rx.sticks
        counters = self.rx.status()
        self.assertGreaterEqual(counters["catch_ups"], 3)
        caught = counters["caught_up_s"]
        self.assertAlmostEqual(self.sink.skipped / 6_000_000, caught, places=2)
        # Each catch-up is one gap: as many skips as catch-ups, and nothing lost or overwritten.
        self.assertEqual(sum(1 for c in self.sink.calls if c[0] == "skip"), counters["catch_ups"])
        self.assertEqual(self.sink.dropped, 0)
        self.assertEqual(a.overflow_lost + b.overflow_lost, 0)
        # Both moved alike: the halves stay aligned, with no realignment after the start's.
        self.assertLessEqual(abs(counters["alignment_ms"]), R.ALIGN_TOL_S * 1000)
        self.assertEqual(counters["realignments"], 0)
        for st in (a, b):            # every sample joined, passed over, skipped at the start or still waiting
            self.assertEqual(sum(self.joined) + int(round(caught * 2_560_000)) + st.skipped
                             + (st.written - st.read) // 2, st.received)
        # The backlog never reaches the waiting room's 4 s.
        self.assertLess(max(counters["backlog_max_ms"], 0), 1000 * (self.rx.catch_up_s + 0.2))

    def test_off_the_waiting_rooms_overflow_as_before(self):
        """No catch_up_s (a Raspberry Pi 5, any other computer): the same slow join overflows each stick's
        waiting room a transfer at a time, as it did on the Pi 4 before 1.9.6."""
        R_MAX = R.MAX_BLOCKS
        R.MAX_BLOCKS = R.BATCH_BLOCKS
        try:
            self.run_for(12.0)
        finally:
            R.MAX_BLOCKS = R_MAX
        a, b = self.rx.sticks
        self.assertNotIn("catch_ups", self.rx.status())
        self.assertEqual(self.sink.skipped, 0)
        self.assertGreater(a.overflow_lost, 0)
        self.assertGreater(self.sink.dropped, 0)
        self.assertGreater(sum(1 for c in self.sink.calls if c[0] == "drop"), 10)   # many small gaps

    def test_no_catch_up_before_the_first_join(self):
        """The session's start is dated from the first joined block; passing over samples before it would move it."""
        self.rx.catch_up_s = 0.5
        self.rx.join_once = lambda wait=0.0: False
        self.run_for(1.5)
        del self.rx.join_once
        self.rx.join_once()
        self.assertEqual(self.sink.skipped, 0)
        self.assertEqual(self.joined[0], R.MAX_BLOCKS * self.rx.stitcher.n_in)


class Faults(unittest.TestCase):
    def stats(self):
        st = watch.Stats()
        st.fs = 6_000_000
        return st

    def test_passed_over_samples_are_a_gap_but_not_a_fault(self):
        st, ring = self.stats(), watch.Ring(6_000_000)
        ring.push(np.zeros(2 * 600_000, np.int16))
        watch.Sink(ring, st).skip(12_000_000)
        self.assertEqual(st.dropped, 12_000_000)
        self.assertEqual(list(st.discontinuities), [(600_000, 12_000_000)])
        self.assertEqual(watch.faulty_drops(st), 0)
        ring._write = int((watch.STARTUP_GRACE_S + 1) * st.fs)
        watch.Sink(ring, st).drop(500)                   # a real loss after the start-up grace still counts
        self.assertEqual(watch.faulty_drops(st), 500)

    def test_the_share_is_a_steady_fault_once_reported(self):
        st = self.stats()
        self.assertEqual(watch.degraded_reasons(st, None), [])       # as on any computer: nothing to say
        st.slow_share = 48
        self.assertEqual(watch.degraded_reasons(st, None),
                         [{"fault": slowmode.FAULT, "total": 48, "steady": True}])


class LossRecord(unittest.TestCase):
    """The real analysis loop: a lost block is written down with the computer's condition, a stretch passed over isn't."""

    def losses(self, slow):
        fs = 600_000
        st = watch.Stats()
        st.fs = fs
        ring = watch.Ring(4 * fs)
        sink = watch.Sink(ring, st)
        ctx = watch.Ctx(stats=st, fs=fs, want_samples=fs // 4, overlap_s=0.0, history=None, recorder=None, verbose=False,
                        slow=slow, t_start=0.0, events=collections.deque(maxlen=99))
        block = np.ones(fs // 2, np.int16)                      # a quarter of a second
        done = threading.Event()
        seen = []

        def window(*_a, **_k):
            seen.append(1)
            done.set()
        with patch.object(watch, "process_window", window), patch.object(watch, "STARTUP_GRACE_S", 0.0):
            worker = threading.Thread(target=watch._analysis_worker, args=(ring, ctx), daemon=True)
            watch._stop.clear()
            worker.start()
            try:
                time.sleep(0.05)
                for action in (None, "skip", None, "drop", None, "skip", None):
                    if action:
                        getattr(sink, action)(6000)
                    for _ in range(3):
                        done.clear()
                        sink.push(block)
                        done.wait(0.3)
            finally:
                watch._stop.set()
                worker.join(5)
                watch._stop.clear()
        self.assertGreater(len(seen), 5)
        return [entry["dropped_total"] for entry in st.losses], st

    def test_a_pi_4_records_a_real_loss_and_not_what_it_passed_over(self):
        noted, st = self.losses(slowmode.Session("Raspberry Pi 4 Model B", 0.25))
        self.assertEqual(noted, [12_000], "one record, at the one real loss")
        self.assertEqual((watch.faulty_drops(st), st.speed_skipped), (6000, 12_000))

    def test_another_computer_records_each_loss_once(self):
        noted, _ = self.losses(None)
        self.assertEqual(noted, [6000, 12_000, 18_000])


class Share(unittest.TestCase):
    def test_reported_below_the_threshold_after_the_first_minute(self):
        st = Faults().stats()
        s = slowmode.Session("Raspberry Pi 4 Model B", 0.25)
        s.update(0.0, 0, st)
        s.update(1.0, 1, st)                             # the first completed window
        for t in range(2, 60):
            s.update(float(t), 1 + 2 * (t - 1), st)     # 2 windows a second: half the time
        self.assertIsNone(getattr(st, "slow_share", None))             # the first minute isn't judged
        for t in range(60, 90):
            s.update(float(t), 1 + 2 * (t - 1), st)
        self.assertEqual(st.slow_share, 50)
        for t in range(90, 200):                         # keeping up again: the share rises, the note stays
            s.update(float(t), 177 + 4 * (t - 89), st)
        self.assertGreater(st.slow_share, 50)
        record = s.record(200.0, 177 + 4 * 111, st)
        self.assertAlmostEqual(record["share_last_minute"], 1.0, places=2)
        self.assertTrue(record["fell_behind_this_session"])

    def test_the_note_follows_the_last_ten_minutes_not_the_whole_session(self):
        def raised(shares):
            """(minute, raised) at each change, for [(minutes, share analysed), ...]."""
            st, s, t, w, out = Faults().stats(), slowmode.Session("Raspberry Pi 4 Model B", 0.25), 0, 0.0, []
            for minutes, share in shares:
                for _ in range(minutes * 60):
                    s.update(float(t), int(w), st)
                    now = getattr(st, "slow_share", None) is not None
                    if now != (out[-1][1] if out else False):
                        out.append((t / 60, now))
                    t, w = t + 1, w + 4 * share
            return out
        # Slow for its first 5 minutes, then keeping up: over within a quarter of an hour, not for the whole day.
        up, down = raised([(5, 0.5), (120, 1.0)])
        self.assertTrue(up[1] and up[0] <= 1.1 and not down[1] and down[0] < 15.5, (up, down))
        # Six good hours, then half: said within two minutes. Over the whole session it took forty.
        (minute, on), = raised([(360, 1.0), (30, 0.5)])
        self.assertTrue(on and 360 < minute < 362, minute)
        # Just enough at times: no flapping between the two limits.
        self.assertLessEqual(len(raised([(30, 0.90)] + [(1, 0.94), (1, 0.98)] * 60)), 1)

    def test_keeping_up_says_nothing(self):
        st = Faults().stats()
        s = slowmode.Session("x", 0.25)
        for t in range(0, 200):
            s.update(float(t), 4 * t, st)
        self.assertIsNone(getattr(st, "slow_share", None))


# Bit for bit where it was measured (the development PC); on another processor the FFT may group its rows for the
# vector unit otherwise and move the last bit (slowmode.join_int16), so there within the one count and the float
# rounding that tests/test_rtlsdr.py (Joining) already allows between batch sizes.
EXACT = platform.machine().lower() in ("amd64", "x86_64")


class SameNumbers(unittest.TestCase):
    """1.9.7: the join in portions and the grid in chunks give what the whole batch and the whole window give."""

    def assertSameInt16(self, got, want):
        self.assertEqual(got.shape, want.shape)
        if EXACT:
            self.assertTrue(np.array_equal(got, want))
            return
        diff = np.abs(got.astype(np.int32) - want.astype(np.int32))
        self.assertLessEqual(int(diff.max()), 1)
        self.assertLess(np.count_nonzero(diff) / diff.size, 1e-3)

    def test_the_join_views_only_whole_arrays(self):
        """1.9.11: numpy before 1.23 (Ubuntu 22.04's 1.21) refuses a view of another item size on a slice that isn't
        C-contiguous; newer numpy allows it, so only the release's Ubuntu 22.04 check showed 1.9.7's join failing.
        Here the join runs with every float32 view of a non-contiguous array refused, as that numpy does."""
        refuse = np.ndarray.view

        class Strict(np.ndarray):
            def view(self, *args, **kw):
                dtype = args[0] if args else kw.get("dtype")
                if dtype is not None and not self.flags.c_contiguous and np.dtype(dtype).itemsize != self.itemsize:
                    raise ValueError("To change to a dtype of a different size, the array must be C-contiguous")
                return refuse(self, *args, **kw)

        rng = np.random.default_rng(12)
        old, new = C.Stitcher(2_560_000, gain=R.OUT_GAIN), C.Stitcher(2_560_000, gain=R.OUT_GAIN)
        raw = [rng.integers(0, 256, 2 * old.n_in * 26, dtype=np.uint8) for _ in (0, 1)]
        y = old.process(C.from_u8(raw[0]), C.from_u8(raw[1])).view(np.float32)
        want = np.rint(np.clip(y, -32768, 32767)).astype(np.int16)
        real_ifft = slowmode.sfft.ifft
        with patch.object(slowmode.sfft, "ifft", lambda *a, **kw: real_ifft(*a, **kw).view(Strict)):
            got = slowmode.join_int16(new, raw[0], raw[1])
        self.assertSameInt16(got, want)

    def test_the_join_in_portions_is_the_whole_batch(self):
        rng = np.random.default_rng(11)
        old, new = C.Stitcher(2_560_000, gain=R.OUT_GAIN), C.Stitcher(2_560_000, gain=R.OUT_GAIN)
        n_in = old.n_in
        for blocks in (25, 37, 100, 26):                 # the batch sizes the join takes, odd ones too
            raw = [rng.integers(0, 256, 2 * n_in * blocks, dtype=np.uint8) for _ in (0, 1)]
            raw[0][:64] = 255                            # clipping on A
            y = old.process(C.from_u8(raw[0]), C.from_u8(raw[1])).view(np.float32)
            want = np.rint(np.clip(y, -32768, 32767)).astype(np.int16)
            got = slowmode.join_int16(new, raw[0], raw[1])
            self.assertEqual(got.dtype, np.int16)
            self.assertSameInt16(got, want)
            for s in (0, 1):                             # and the next batch starts from the same samples
                self.assertTrue(np.array_equal(old.prev[s], new.prev[s]))
        with self.assertRaises(ValueError):
            slowmode.join_int16(new, raw[0][:-2], raw[1][:-2])

    def test_the_receiver_joins_in_portions_only_when_told(self):
        for blocks in (None, slowmode.JOIN_BLOCKS):
            rx, _ = rx_with(clock=Clock())
            rx.open()
            self.assertIsNone(rx.join_blocks)            # off unless the Raspberry Pi 4 mode sets it
            rx.join_blocks = blocks
            sink = Sink()
            rx.bind(sink)
            rng = np.random.default_rng(3)
            n = R.BUF_LEN * 12
            data = [rng.integers(0, 256, n, dtype=np.uint8) for _ in (0, 1)]
            with patch.object(slowmode, "join_int16", wraps=slowmode.join_int16) as lean:
                for k in range(0, n, R.BUF_LEN):
                    for st, d in zip(rx.sticks, data):
                        chunk = np.ascontiguousarray(d[k:k + R.BUF_LEN])
                        rx._on_transfer(st, chunk.ctypes.data, len(chunk))
                    rx.join_once()
            self.assertEqual(lean.called, blocks is not None)
            got = np.concatenate(sink.blocks)
            ref = C.Stitcher(2_560_000, gain=R.OUT_GAIN)
            m = len(got) // 2 // ref.n_out * ref.n_in
            y = ref.process(C.from_u8(data[0][:2 * m]), C.from_u8(data[1][:2 * m])).view(np.float32)
            self.assertEqual(sink.calls[0], ("first", sink.calls[1][1] // 2))
            self.assertSameInt16(got, np.rint(np.clip(y, -32768, 32767)).astype(np.int16))

    def window(self, seconds=0.314):
        """Noise with two carriers and a burst-like one, as the ring hands a window to the analysis."""
        fs = 6_000_000
        n = int(seconds * fs)
        rng = np.random.default_rng(5)
        iq = (rng.standard_normal(n, dtype=np.float32) + 1j * rng.standard_normal(n, dtype=np.float32)) * 40
        t = np.arange(n) / fs
        for f, a in ((-1.2e6, 900), (2.3e6, 120)):     # two carriers: a strong one and one near the band's edge
            iq = iq + a * np.exp(2j * np.pi * f * t)
        if seconds > 0.1:                                # and two TETRA bursts, as test_overlap.py makes them
            import tetra_gen
            from scipy.signal import resample_poly
            for ch, start in ((60, 0.05), (130, 0.17)):
                tx = tetra_gen.make_transmission(seconds, 75000, kind="cub", frames=[0], seed=ch,
                                                 first_frame_offset_s=start)
                tx = resample_poly(tx, 80, 1)[:n]
                tx *= np.exp(2j * np.pi * (380.0125e6 + ch * 25000 - 382.5e6) * t[:len(tx)]).astype(np.complex64)
                iq[:len(tx)] += tx * 400
        return np.clip(np.rint(iq.astype(np.complex64).view(np.float32)), -32768, 32767).astype(np.int16)

    def test_the_grid_in_chunks_is_the_whole_window(self):
        import channelize
        import detect
        seg16 = self.window()
        iq = slowmode.iq_from_int16(seg16)
        before = iq.copy()
        kept = channelize._SESSION_PPM
        try:
            for ppm in (0.8, 0.0, -2.3):
                channelize.use_calibration(ppm)
                old = channelize.channelise(iq, 6e6, 382.5e6)
                new = slowmode.channelise(iq, 6e6, 382.5e6)
                self.assertTrue(np.array_equal(iq, before), "the window's samples stay as they were")
                for name in ("channel_hz", "tetra_ch"):
                    self.assertTrue(np.array_equal(getattr(old, name), getattr(new, name)), name)
                self.assertEqual((old.frame_s, old.cal_ppm, old.fs, old.centre_hz),
                                 (new.frame_s, new.cal_ppm, new.fs, new.centre_hz))
                self.assertEqual(new.power.dtype, old.power.dtype)
                if EXACT:
                    self.assertTrue(np.array_equal(old.power, new.power), ppm)
                    self.assertTrue(np.array_equal(old.occupancy_hz, new.occupancy_hz), ppm)
                else:
                    np.testing.assert_allclose(new.power, old.power, rtol=1e-5, atol=1e-3)
                hits = [[(h["tetra_channel"], round(h["peak_snr_db"], 2)) for h in detect.detect(c, require_periodic=False)]
                        for c in (old, new)]
                self.assertTrue(hits[0], "the window has candidates to compare")
                self.assertEqual(hits[0], hits[1])
        finally:
            channelize.use_calibration(kept)

    def test_another_grid_goes_to_channelise_unchanged(self):
        import channelize
        iq = slowmode.iq_from_int16(self.window(0.05))
        with patch.object(channelize, "channelise", wraps=channelize.channelise) as whole:
            slowmode.channelise(iq, 6e6, 382.5e6, frame_ms=1.0)          # three frames to a column
            slowmode.channelise(iq, 6e6, 382.5e6, chunk=6)               # not a multiple of four
            self.assertEqual(whole.call_count, 2)

    def test_the_analysis_uses_the_chunked_grid_only_in_this_mode(self):
        import pipeline
        iq = slowmode.iq_from_int16(self.window(0.06))
        for slow in (None, slowmode.Session("Raspberry Pi 4 Model B", 0.25)):
            ctx = watch.Ctx(stats=watch.Stats(), fs=6_000_000, centre=382.5, dl=None, threshold_db=6.0,
                            history=None, recorder=None, save_power=False, save_snippets=False, confirm=False,
                            trend=watch.TrendTracker(), notifier=None, events=collections.deque(maxlen=100),
                            verbose=False, t_start=0.0, window_start_utc=0.0, confirm_workers=1, slow=slow)
            with patch.object(slowmode, "channelise", wraps=slowmode.channelise) as lean:
                pipeline.process_window(iq, None, len(iq), len(iq), ctx)
            self.assertEqual(lean.called, slow is not None)


class Start(unittest.TestCase):
    def test_the_mode_sets_the_join_and_leaves_out_save_power(self):
        rx = type("RTLPair", (), {"catch_up_s": None, "join_blocks": None})()
        ctx = watch.Ctx(save_power=True)
        with redirect_stdout(io.StringIO()) as said:
            watch.start_slow_mode(ctx, rx, "Raspberry Pi 4 Model B Rev 1.5")
        self.assertEqual((rx.catch_up_s, rx.join_blocks), (slowmode.CATCH_UP_S, slowmode.JOIN_BLOCKS))
        self.assertFalse(ctx.save_power)
        self.assertIn("--save-power is left out", said.getvalue())

    def test_another_receiver_keeps_its_own_join(self):
        rx = type("Airspy", (), {})()
        ctx = watch.Ctx(save_power=False)
        with redirect_stdout(io.StringIO()):
            watch.start_slow_mode(ctx, rx, "Raspberry Pi 4 Model B Rev 1.5")
        self.assertFalse(hasattr(rx, "join_blocks") or hasattr(rx, "catch_up_s"))
        self.assertFalse(ctx.save_power)


if __name__ == "__main__":
    unittest.main()
