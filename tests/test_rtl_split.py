"""The RTL-SDR pair in the Raspberry Pi 4 mode (p0/rtl_split.py, 1.9.14): each stick analysed at its own rate.

Run: python -m unittest tests.test_rtl_split
"""
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from unittest.mock import patch

import numpy as np
from scipy.signal import resample_poly

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "p0"))
sys.path.insert(0, str(ROOT / "tests"))

import channelize as CZ  # noqa: E402
import confirmation  # noqa: E402
import detect  # noqa: E402
import examine  # noqa: E402
import receiver  # noqa: E402
import receiver_rtlsdr as R  # noqa: E402
import rtl_combine as C  # noqa: E402
import rtl_split as S  # noqa: E402
import rtlsdr_ctypes as L  # noqa: E402
import slowmode  # noqa: E402
import watch  # noqa: E402
from test_rtlsdr import FULL_ONLY, FakeRtl, Sink, pair_from_band, rx_with  # noqa: E402

PI4 = "Raspberry Pi 4 Model B Rev 1.4"
CHANNELS = (1, 49, 50, 99, 100, 149, 150, 198)   # the band's ends, beside each stick's DC spike, the handover


def layout(rate=2_560_000):
    return S.Layout(rate, C.CENTRES, C.OUT_CENTRE, R.OUT_GAIN)


def band_with_bursts(channels=CHANNELS, snr=12, seconds=0.35):
    """test_detection's synthetic band: TETRA bursts on these channels, at the calibration file's offset, which the
    grids below also read (channelize.load_calibration)."""
    import test_detection
    return test_detection.wideband(channels=channels, snr=snr, seconds=seconds)


def joined_and_split(band, rate=2_560_000):
    """The same two sticks' bytes, joined as a Raspberry Pi 5 does and kept apart as a Pi 4 does."""
    a, b = pair_from_band(band, rate=rate)
    st = C.Stitcher(rate, gain=R.OUT_GAIN)
    k = min(len(a), len(b)) // 2 // st.n_in * st.n_in
    a, b = a[:2 * k], b[:2 * k]
    iq = slowmode.iq_from_int16(slowmode.join_int16(st, a, b))
    return iq, S.Window(S.pack(a, b), layout(rate)), (a, b)


class Packing(unittest.TestCase):
    def test_the_ring_frames_hold_both_sticks_byte_for_byte(self):
        rng = np.random.default_rng(1)
        a, b = rng.integers(0, 256, 2000, dtype=np.uint8), rng.integers(0, 256, 2000, dtype=np.uint8)
        frames = S.pack(a, b)
        self.assertEqual(frames.dtype, np.int16)
        self.assertEqual(len(frames), 2000)                        # two int16 per position, as I/Q in the ring
        f = frames.view(np.uint8).reshape(-1, 4)
        self.assertTrue(np.array_equal(f[:, 0:2].reshape(-1), a))
        self.assertTrue(np.array_equal(f[:, 2:4].reshape(-1), b))
        back = S.unpack(frames)
        self.assertTrue(np.array_equal(back[0], a) and np.array_equal(back[1], b))

    def test_the_ring_keeps_them_across_its_wrap(self):
        rng = np.random.default_rng(2)
        ring = watch.Ring(1000)
        a, b = rng.integers(0, 256, 1600, dtype=np.uint8), rng.integers(0, 256, 1600, dtype=np.uint8)
        for i in range(0, 1600, 400):                               # 200 positions a time, past the wrap at 1000
            ring.push(S.pack(a[i:i + 400], b[i:i + 400]))
        got = S.unpack(ring.extract(300, 500))
        self.assertTrue(np.array_equal(got[0], a[600:1600]) and np.array_equal(got[1], b[600:1600]))

    def test_unequal_sticks_are_refused(self):
        with self.assertRaises(ValueError):
            S.pack(np.zeros(4, np.uint8), np.zeros(6, np.uint8))


class Grid(unittest.TestCase):
    """The grid per stick against the grid of the joined stream, from the same bytes."""

    @classmethod
    def setUpClass(cls):
        CZ.use_calibration(None)
        cls.band, _ = band_with_bursts()
        cls.iq, cls.window, _ = joined_and_split(cls.band)
        cls.joined = slowmode.channelise(cls.iq, float(C.OUT_FS), C.OUT_CENTRE)
        cls.split = cls.window.grid()

    def test_the_same_200_channels_on_the_same_raster(self):
        self.assertEqual(self.split.power.shape[0], 200)
        self.assertTrue(np.array_equal(self.split.tetra_ch, np.arange(200)))
        self.assertTrue(np.array_equal(self.split.tetra_ch, self.joined.tetra_ch))
        self.assertTrue(np.allclose(self.split.channel_hz, self.joined.channel_hz))
        self.assertAlmostEqual(self.split.frame_s, 0.0008)
        self.assertEqual(self.split.fs, 2_560_000.0)
        self.assertEqual(self.split.centre_hz, C.OUT_CENTRE)

    def test_the_noise_reads_as_the_joined_grids(self):
        ratio = 10 * np.log10(np.median(self.split.power, axis=1) / np.median(self.joined.power, axis=1))
        self.assertLess(float(np.max(np.abs(ratio))), 1.0, ratio)
        self.assertLess(abs(float(np.median(ratio))), 0.3)

    def test_each_burst_stands_out_on_its_own_channel_as_much_as_joined(self):
        fj, fs = np.median(self.joined.power, axis=1), np.median(self.split.power, axis=1)
        for c in CHANNELS:
            rj, rs = self.joined.row_for(c), self.split.row_for(c)
            j = 10 * np.log10(self.joined.power[rj].max() / fj[rj])
            s = 10 * np.log10(self.split.power[rs].max() / fs[rs])
            self.assertGreater(s, 8.0, c)
            self.assertLess(abs(s - j), 1.5, (c, s, j))
            # ...and not on a channel two away (each stick's own leakage)
            for other in (c - 2, c + 2):
                if 0 <= other < 200 and other not in CHANNELS:
                    ro = self.split.row_for(other)
                    self.assertLess(10 * np.log10(self.split.power[ro].max() / fs[ro]), s - 6, (c, other))

    def test_the_same_candidates(self):
        hj = detect.detect(self.joined, threshold_db=6.0, downlink_channels=set(), require_periodic=False)
        hs = detect.detect(self.split, threshold_db=6.0, downlink_channels=set(), require_periodic=False)
        self.assertEqual(sorted(h["tetra_channel"] for h in hs), sorted(CHANNELS))
        self.assertEqual(sorted(h["tetra_channel"] for h in hs), sorted(h["tetra_channel"] for h in hj))
        by = {h["tetra_channel"]: h for h in hj}
        for h in hs:
            self.assertAlmostEqual(h["first_s"], by[h["tetra_channel"]]["first_s"], delta=0.002)

    def test_a_steady_carrier_does_not_move_the_dc_estimate(self):
        """A carrier at a multiple of rate / 32 or rate / 61 folds onto 0 Hz in every 32nd or 61st sample, and put
        such a mean 38 counts out (found in review, 6 December 2026). Stretches of one FFT length don't fold."""
        rate = 2_560_000
        n = int(0.314 * rate)
        t = np.arange(n) / rate
        rng = np.random.default_rng(11)
        for f in (80_000.0, 160_000.0, 3 * rate / 61, 162_500.0):
            x = 9 * (rng.standard_normal(n) + 1j * rng.standard_normal(n)) + 38 * np.exp(2j * np.pi * f * t) + (3.5 - 2.5j)
            u = np.empty(2 * n, np.uint8)
            u[0::2] = np.clip(np.round(127.5 + x.real), 0, 255)
            u[1::2] = np.clip(np.round(127.5 + x.imag), 0, 255)
            w = S.Window(S.pack(u, u), layout())
            true = np.array([u[0::2].mean(), u[1::2].mean()])
            self.assertLess(float(np.max(np.abs(w.dc(0) - true))), 0.5, f)

    def test_a_correction_gives_the_joined_grids_numbers_too(self):
        try:
            CZ.use_calibration(4.1)
            joined = slowmode.channelise(self.iq, float(C.OUT_FS), C.OUT_CENTRE)
            split = self.window.grid()
            self.assertEqual(split.cal_ppm, 4.1)
        finally:
            CZ.use_calibration(None)
        ratio = 10 * np.log10(np.median(split.power, axis=1) / np.median(joined.power, axis=1))
        self.assertLess(float(np.max(np.abs(ratio))), 1.0)
        fj, fs = np.median(joined.power, axis=1), np.median(split.power, axis=1)
        for c in CHANNELS:
            rj, rs = joined.row_for(c), split.row_for(c)
            j = 10 * np.log10(joined.power[rj].max() / fj[rj])
            s = 10 * np.log10(split.power[rs].max() / fs[rs])
            self.assertLess(abs(s - j), 1.5, (c, s, j))

    def test_a_dc_offset_leaves_no_trace(self):
        """An 8-bit converter's DC offset (the stick's spike at its centre) is taken off with the window's mean."""
        a, b = S.unpack(self.window.raw)
        shifted = S.Window(S.pack(np.clip(a.astype(int) + 9, 0, 255).astype(np.uint8),
                                  np.clip(b.astype(int) - 7, 0, 255).astype(np.uint8)), layout())
        g = shifted.grid(0.0)
        for c in (49, 50, 149, 150):
            r = g.row_for(c)
            self.assertLess(abs(10 * np.log10(np.median(g.power[r]) / np.median(self.split.power[r]))), 0.5, c)

    def test_a_correction_moves_each_stick_by_its_own_centre(self):
        lay = layout()
        osc = lay.oscillators(2.0)
        self.assertEqual(osc.shape, (lay.n_fft, 2))
        step = np.angle(osc[1] / osc[0])                            # radians per sample, each stick
        want = -2 * np.pi * np.array(C.CENTRES) * 2e-6 / lay.rate
        self.assertTrue(np.allclose(step, want, atol=1e-6))
        self.assertIsNone(lay.oscillators(0.0))

    def test_2880_ks_per_second_too(self):
        lay = layout(2_880_000)
        self.assertEqual(lay.n_fft, 1152)
        self.assertEqual([len(c) for c, _ in lay.sticks], [100, 100])
        _, window, _ = joined_and_split(self.band, rate=2_880_000)
        g = window.grid(0.0)
        f = np.median(g.power, axis=1)
        for c in CHANNELS:
            r = g.row_for(c)
            self.assertGreater(10 * np.log10(g.power[r].max() / f[r]), 8.0, c)

    def test_each_channel_belongs_to_one_stick(self):
        lay = layout()
        self.assertEqual([(int(c[0]), int(c[-1])) for c, _ in lay.sticks], [(0, 99), (100, 199)])
        self.assertEqual(lay.stick_of(99), 0)
        self.assertEqual(lay.stick_of(100), 1)
        self.assertEqual(lay.stick_of(None, 384e6), 1)
        with self.assertRaises(ValueError):
            lay.stick_of(None)


def band_with_pulses(pulses, snr=16, seconds=0.35, seed=11):
    """A band with TETRA bursts cut short: (channel, start in s, length in s), as from the Pi 4 user's band edge."""
    import tetra_gen
    fs = 6_000_000
    n = int(fs * seconds)
    rng = np.random.default_rng(seed)
    iq = ((rng.standard_normal(n, dtype=np.float32) + 1j * rng.standard_normal(n, dtype=np.float32)) * 30
          ).astype(np.complex64)
    cal, t = CZ.load_calibration(), np.arange(n) / fs
    for k, (ch, start, length) in enumerate(pulses):
        tx = tetra_gen.make_transmission(seconds, 75000, kind="cub", frames=[0], seed=seed + 7 * k + ch,
                                         first_frame_offset_s=start)
        tx = resample_poly(tx, 80, 1)[:n].astype(np.complex64)
        t0 = np.flatnonzero(np.abs(tx) > 0.05 * np.abs(tx).max())[0] / fs
        tx[(t < t0) | (t >= t0 + length)] = 0
        offset = (380.0125e6 + ch * 25000) * (1 + cal * 1e-6) - C.OUT_CENTRE
        tx *= np.exp(2j * np.pi * offset * np.arange(n) / fs).astype(np.complex64)
        iq += tx * np.sqrt(1800 * 10 ** (snr / 10) * tetra_gen.snr_bandwidth_hz() / fs)
    return iq


@FULL_ONLY                                   # the updater's copy keeps its time; the full checks run it
class ShortPulses(unittest.TestCase):
    """1.9.16: 0.8 ms columns would pass 4.0 ms as five of them, where the joined grid needs seven of 0.64 ms (4.48
    ms). On a Pi 4 user's band edge 1.9.14 made 16,562 candidates in 100 minutes of pulses that 1.9.13 never had."""

    @classmethod
    def setUpClass(cls):
        CZ.use_calibration(None)
        cls.pulsed = (20, 60, 99, 100, 150, 170, 197, 198)
        cls.whole = (40, 130)                         # whole bursts beside them still count
        pulses = [(ch, 0.05 + 0.033 * i + 0.00029 * (i % 3), 3.4e-3) for i, ch in enumerate(cls.pulsed)]
        pulses += [(ch, 0.075 + 0.033 * i, 1.0) for i, ch in enumerate(cls.whole)]
        iq, window, _ = joined_and_split(band_with_pulses(pulses))
        cls.joined = slowmode.channelise(iq, float(C.OUT_FS), C.OUT_CENTRE)
        cls.split = window.grid()

    def found(self, grid):
        return sorted(h["tetra_channel"] for h in
                      detect.detect(grid, threshold_db=6.0, downlink_channels=set(), require_periodic=False))

    def test_the_joined_grids_shortest_candidate(self):
        self.assertAlmostEqual(S.MIN_BURST_S, 7 * 0.00064)
        self.assertAlmostEqual(self.split.min_burst_s, S.MIN_BURST_S)
        self.assertFalse(hasattr(self.joined, "min_burst_s"), "every other grid keeps detect.MIN_BURST_S")

    def test_pulses_of_3_4_ms_are_no_candidates_split_or_joined(self):
        self.assertEqual(self.found(self.joined), sorted(self.whole))
        self.assertEqual(self.found(self.split), sorted(self.whole))

    def test_five_columns_would_have_let_them_through(self):
        self.split.min_burst_s = detect.MIN_BURST_S          # 1.9.14's rule, to show the test reaches the case
        try:
            found = self.found(self.split)
            self.assertTrue(set(self.whole) <= set(found))
            # a 3.4 ms pulse covers four or five columns, depending on where it starts
            self.assertGreaterEqual(len(set(found) & set(self.pulsed)), 6, found)
        finally:
            self.split.min_burst_s = S.MIN_BURST_S


class Tuning(unittest.TestCase):
    def test_exactly_75_khz_from_a_sticks_rate(self):
        x = np.zeros(70000, np.complex64)
        for rate, ratio in ((2_560_000, (15, 128)), (2_880_000, (5, 48))):
            bb, out = examine.tune_rational(x, rate, 381.25e6, 381.2625e6)
            self.assertEqual(out, 75_000.0)
            self.assertEqual(examine._ratio(rate / examine.STICK_STAGE1_DOWN, 75_000.0), ratio)
            self.assertAlmostEqual(len(bb), len(x) * 75_000 / rate, delta=2)
        self.assertEqual(examine.tune_rational(x[:0], 2_560_000, 381.25e6, 381.2625e6)[1], 75_000.0)

    def test_the_channel_comes_through_and_its_neighbours_dont(self):
        """Band-limited noise on the channel, as a burst is, comes out as one rational step would give it (within
        -40 dB); a strong carrier 300 kHz away, which the first stage could fold onto the channel, doesn't."""
        rate, n = 2_560_000, 2_560_000 // 20
        rng = np.random.default_rng(4)
        t = np.arange(n) / rate
        lo = (rng.standard_normal(n // 64) + 1j * rng.standard_normal(n // 64)).astype(np.complex64)
        wanted = resample_poly(lo, 64, 1)[:n] * np.exp(2j * np.pi * 12_500 * t)        # +-20 kHz around channel 50
        far = 30 * np.exp(2j * np.pi * (12_500 + 300_000) * t)
        target = 381.25e6 + 12_500
        clean, _ = examine.tune_rational(wanted.astype(np.complex64), rate, 381.25e6, target)
        mixed = (wanted * np.exp(-2j * np.pi * 12_500 * t)).astype(np.complex64)
        one = resample_poly(mixed, 15, 512).astype(np.complex64)
        k = min(len(one), len(clean))
        inner = slice(200, k - 200)
        err = np.linalg.norm(clean[inner] - one[inner]) / np.linalg.norm(one[inner])
        self.assertLess(20 * np.log10(err), -40)
        dirty, _ = examine.tune_rational((wanted + far).astype(np.complex64), rate, 381.25e6, target)
        leak = np.linalg.norm(dirty[inner] - clean[inner]) / np.linalg.norm(30 * np.ones(k)[inner])
        self.assertLess(20 * np.log10(leak), -70)

    def test_a_tone_lands_where_it_should(self):
        rate, n = 2_560_000, 25600
        t = np.arange(n) / rate
        x = np.exp(2j * np.pi * (12_500 + 3_000) * t).astype(np.complex64)       # 3 kHz above channel 50's centre
        bb, out = examine.tune_rational(x, rate, 381.25e6, 381.25e6 + 12_500)
        spec = np.abs(np.fft.fft(bb[200:-200]))
        f = np.fft.fftfreq(len(spec), 1 / out)[np.argmax(spec)]
        self.assertAlmostEqual(f, 3000, delta=out / len(spec))
        self.assertAlmostEqual(float(np.median(np.abs(bb[200:-200]))), 1.0, delta=0.01)

    def test_the_6_msps_tuning_is_what_it_was(self):
        """tune's first stage moved into _first_stage for tune_rational to share: the same samples bit for bit."""
        rng = np.random.default_rng(5)
        x = (rng.standard_normal(60000) + 1j * rng.standard_normal(60000)).astype(np.complex64)
        fs, centre, target = 6e6, 382.5e6, 382.5125e6
        got, out = examine.tune(x, fs, centre, target)
        # tune as it was in 1.9.13, inline
        df = (target - centre) / fs
        h = examine._stage1_taps(fs)
        half = (examine.STAGE1_TAPS - 1) // 2
        k = np.arange(examine.STAGE1_TAPS, dtype=np.float64)
        taps = (h * np.exp(2j * np.pi * df * (k - half))).astype(np.complex64)
        shifted = np.concatenate([x[half:], np.zeros(half, np.complex64)])
        from scipy.signal import upfirdn
        y = upfirdn(taps, shifted, 1, examine.STAGE1_DOWN)[: (len(x) + examine.STAGE1_DOWN - 1) // examine.STAGE1_DOWN]
        m = np.arange(len(y), dtype=np.float64)
        y *= np.exp(-2j * np.pi * np.mod(df * examine.STAGE1_DOWN * m, 1.0)).astype(np.complex64)
        want = resample_poly(y, 1, 80 // examine.STAGE1_DOWN).astype(np.complex64)
        self.assertEqual(out, 75_000.0)
        self.assertTrue(np.array_equal(got, want))


@FULL_ONLY                                   # seconds each: the updater's copy has its time limit
class Recognition(unittest.TestCase):
    def test_every_burst_is_recognised_on_its_own_stick_as_joined(self):
        CZ.use_calibration(None)
        band, _ = band_with_bursts()
        iq, window, _ = joined_and_split(band)
        hs = detect.detect(window.grid(), threshold_db=6.0, downlink_channels=set(), require_periodic=False)
        self.assertEqual(sorted(h["tetra_channel"] for h in hs), sorted(CHANNELS))
        for h in hs:
            source, fs, centre = window.source(h)
            self.assertEqual(fs, 2_560_000.0)
            self.assertEqual(centre, C.CENTRES[0 if h["tetra_channel"] < 100 else 1])
            samples, meta = confirmation.confirm(source, fs, centre, h)
            self.assertTrue(h["confirmed"], (h["tetra_channel"], h.get("confirm")))
            self.assertEqual(meta["sample_rate_hz"], examine.CHANNEL_FS)
            self.assertEqual(meta["original_sample_rate_hz"], 2_560_000.0)
            self.assertEqual(meta["centre_hz"], centre)
            self.assertLess(abs(h["matched_burst"]["start_s"] - h["first_s"]), 0.003)

    def test_the_carrier_is_found_as_the_joined_stream_finds_it(self):
        """What self-calibration learns from (autocal.py). At 20 dB both paths find each burst's carrier within a
        few hertz of each other; at 12 dB, on the handover channel, both are tens of hertz out, in their own ways
        (measured: +66 +- 8 and -41 +- 29 Hz), so this is checked where the carrier is clear."""
        CZ.use_calibration(None)
        band, _ = band_with_bursts(snr=20)
        iq, window, _ = joined_and_split(band)
        hs = detect.detect(window.grid(), threshold_db=6.0, downlink_channels=set(), require_periodic=False)
        self.assertEqual(sorted(h["tetra_channel"] for h in hs), sorted(CHANNELS))
        for h in hs:
            source, fs, centre = window.source(h)
            confirmation.confirm(source, fs, centre, h)
            joined = dict(h, confirmed=None)
            joined.pop("matched_burst", None)
            confirmation.confirm(iq, float(C.OUT_FS), C.OUT_CENTRE, joined)
            self.assertTrue(h["confirmed"] and joined["confirmed"], h["tetra_channel"])
            self.assertLess(abs(h["matched_burst"]["carrier_hz"] - joined["matched_burst"]["carrier_hz"]), 10,
                            h["tetra_channel"])

    def test_the_band_ends_and_the_faster_rate(self):
        """Channels 0 and 199, 42.5 kHz inside each stick's edge, and the handover, at both of the pair's rates."""
        CZ.use_calibration(None)
        band, _ = band_with_bursts(channels=(0, 100, 199), snr=14)
        for rate in (2_560_000, 2_880_000):
            _, window, _ = joined_and_split(band, rate=rate)
            found = set()
            for h in detect.detect(window.grid(), threshold_db=6.0, downlink_channels=set(), require_periodic=False):
                source, fs, centre = window.source(h)
                self.assertEqual(fs, float(rate))
                confirmation.confirm(source, fs, centre, h)
                if h["confirmed"]:
                    found.add(h["tetra_channel"])
            self.assertEqual(found, {0, 100, 199}, rate)

    def test_a_stick_is_only_read_in_plain_slices(self):
        _, window, _ = joined_and_split(band_with_bursts(seconds=0.1)[0])
        view, _, _ = window.source({"tetra_channel": 120})
        self.assertEqual(view.s, 1)
        self.assertEqual(len(view[100:300]), 200)
        self.assertEqual(view[100:300].dtype, np.complex64)
        with self.assertRaises(TypeError):
            view[::2]


class Receiving(unittest.TestCase):
    """receiver_rtlsdr.py with `split`: the sticks' bytes into the ring, every count in the sticks' samples."""

    def test_the_bytes_go_to_the_ring_unjoined_and_undelayed(self):
        rx, lib = rx_with()
        sink = Sink()
        rx.bind(sink)
        rx.split = True
        rx.open()
        rng = np.random.default_rng(6)
        n = R.BATCH_BLOCKS * rx.stitcher.n_in
        a, b = rng.integers(0, 256, 2 * n, dtype=np.uint8), rng.integers(0, 256, 2 * n, dtype=np.uint8)
        for st, data in zip(rx.sticks, (a, b)):
            st.room[:2 * n] = data
            st.written = 2 * n
        self.assertTrue(rx.join_once())
        self.assertEqual(sink.calls[0], ("first", n))
        self.assertEqual(sink.delay_s, 0.0)
        got = S.unpack(sink.blocks[0])
        self.assertTrue(np.array_equal(got[0], a) and np.array_equal(got[1], b))
        rx.close()

    def test_losses_and_catch_ups_count_in_the_sticks_samples(self):
        rx, lib = rx_with()
        rx.split = True
        self.assertEqual(rx._out(2560), 2560)
        rx.split = False
        self.assertEqual(rx._out(2560), 6000)


@FULL_ONLY
class WholeDetector(unittest.TestCase):
    """watch.py on a Raspberry Pi 4 with the RTL pair: two paced stand-in sticks with synthetic TETRA bursts."""

    def run_watch(self, minutes, lib, board=PI4):
        with tempfile.TemporaryDirectory() as tmp, \
                patch.object(L, "load", return_value=lib), \
                patch.object(receiver, "SETTINGS", Path(tmp) / "none.json"), \
                patch.object(watch.autocal, "PATH", Path(tmp) / "learned.json"), \
                patch.object(watch.slowmode, "wanted", return_value=board), \
                patch.object(watch.paths, "ROOT", tmp), patch.object(watch.paths, "CAPTURES", str(Path(tmp) / "captures")), \
                patch.object(watch.diagnostics, "host_health", return_value={}), \
                patch.object(watch.signal, "signal"), \
                patch.object(sys, "argv", ["watch.py", "--minutes", str(minutes), "--no-notify", "--receiver", "rtlsdr2",
                                           "--heartbeat", str(Path(tmp) / "hb.json")]), \
                redirect_stdout(StringIO()) as out:
            code = watch.main()
            session = next((Path(tmp) / "captures").glob("*"))
            events = [json.loads(line) for line in (session / "events.jsonl").read_text().splitlines()]
            return (code, json.loads((session / "session.json").read_text()),
                    json.loads((session / "summary.json").read_text()), events,
                    json.loads((Path(tmp) / "hb.json").read_text()), out.getvalue())

    def test_bursts_on_both_sticks_are_recognised_without_a_join(self):
        band, _ = band_with_bursts(channels=(1, 49, 99, 100, 150, 198), snr=20, seconds=0.6)
        lib = FakeRtl()
        a, b = pair_from_band(band)
        lib.sticks[1]["data"], lib.sticks[0]["data"] = a, b        # device 1 is A (the lower serial)
        code, session, summary, events, beat, out = self.run_watch(0.12, lib)
        self.assertEqual(code, 0, out[-2000:])
        self.assertIn("each is analysed at its own rate", out)
        self.assertEqual(session["sample_rate_hz"], 2_560_000)
        self.assertTrue(session["sticks_apart"])
        self.assertEqual(session["slow_computer"]["sticks_apart"]["format"], S.FORMAT)
        self.assertIsNone(session["slow_computer"]["join_blocks"])
        self.assertTrue(beat["slow_computer"]["sticks_apart"])
        self.assertEqual(beat["dropped"], 0)
        confirmed = {e.get("tetra_channel") for e in events if e.get("confirmed") is True}
        self.assertTrue({1, 49, 99, 100, 150, 198} <= confirmed, (sorted(confirmed), out[-1500:]))
        self.assertLessEqual(confirmed, {1, 49, 99, 100, 150, 198}, "a burst recognised on a channel it wasn't on")
        for e in events:
            if e.get("confirmed") is True:
                self.assertEqual(e["sample_rate_hz"], 2_560_000)
                self.assertEqual(e["centre_hz"], C.OUT_CENTRE)
                self.assertLess(abs(e["frequency_hz"] - CZ.BASE_UL_HZ - e["tetra_channel"] * CZ.CHANNEL_HZ), 1)

    def test_a_raspberry_pi_5_still_joins(self):
        band, _ = band_with_bursts(channels=(49, 150), snr=20, seconds=0.4)
        lib = FakeRtl()
        a, b = pair_from_band(band)
        lib.sticks[1]["data"], lib.sticks[0]["data"] = a, b
        code, session, summary, events, beat, out = self.run_watch(0.08, lib, board=None)
        self.assertEqual(code, 0, out[-2000:])
        self.assertEqual(session["sample_rate_hz"], 6_000_000)
        self.assertNotIn("sticks_apart", session)
        self.assertNotIn("each is analysed at its own rate", out)


class Deciding(unittest.TestCase):
    """watch.sticks_apart: only the RTL pair, only in the Raspberry Pi 4 mode, only on the channel raster."""

    def test_only_the_rtl_pair_on_a_pi_4(self):
        rx, _ = rx_with()
        with redirect_stdout(StringIO()):
            self.assertIsNone(watch.sticks_apart(None, "rtlsdr2", rx, 382.5))         # a Pi 5, any other computer
            self.assertFalse(rx.split)
            self.assertIsNone(watch.sticks_apart(PI4, "airspy", rx, 382.5))           # nothing to join
            self.assertIsNone(watch.sticks_apart(PI4, "rsp1b", rx, 382.5))
            pair = watch.sticks_apart(PI4, "rtlsdr2", rx, 382.5)
        self.assertIsNotNone(pair)
        self.assertTrue(rx.split)
        self.assertEqual((pair.rate, pair.centres), (2_560_000, tuple(C.CENTRES)))

    def test_a_channel_on_both_shares_boundary_keeps_the_join(self):
        """382.5125 MHz puts channel 100 exactly 1.25 MHz from both sticks: neither share held it (found in review)."""
        with self.assertRaises(ValueError):
            S.Layout(2_560_000, (381.2625e6, 383.7625e6), 382.5125e6, R.OUT_GAIN)
        rx, _ = rx_with()
        rx.stitcher = C.Stitcher(rx.rate, centre=382.5125e6, gain=R.OUT_GAIN)
        with redirect_stdout(StringIO()) as out:
            self.assertIsNone(watch.sticks_apart(PI4, "rtlsdr2", rx, 382.5125))
        self.assertFalse(rx.split)
        self.assertIn("stay joined", out.getvalue())

    def test_off_the_raster_it_stays_joined_and_says_so(self):
        rx, _ = rx_with()
        rx.centre_hz = 382.501e6
        rx.stitcher = C.Stitcher(rx.rate, centre=382.501e6, gain=R.OUT_GAIN)
        with redirect_stdout(StringIO()) as out:
            self.assertIsNone(watch.sticks_apart(PI4, "rtlsdr2", rx, 382.501))
        self.assertFalse(rx.split)
        self.assertIn("stay joined", out.getvalue())

    def test_passing_over_on_purpose_keeps_the_checking_threads(self):
        """The Raspberry Pi 4 mode's catch-ups aren't losses: until 1.9.14 they put checking on one thread."""
        import pipeline
        st = watch.Stats()
        st.dropped = st.speed_skipped = 5_000_000
        ctx = watch.Ctx(stats=st, confirm_workers=3)
        self.assertEqual(pipeline.confirm_workers(ctx), 3)
        st.dropped += 1000                                           # a real loss still counts
        self.assertEqual(pipeline.confirm_workers(ctx), 1)


class Levels(unittest.TestCase):
    def test_a_pulse_in_both_overloaded_sticks_reads_as_saturating_not_as_a_corrupt_block(self):
        """Both sticks overloaded, their DC far from 127.5, and one strong pulse (an ignition spark) at 255 in both
        at once: added, the input level passed 32767, which diagnostics takes for a corrupt block, and the window
        was dropped (found in review, 6 December 2026)."""
        import diagnostics
        n = 200_000
        rng = np.random.default_rng(5)
        a = np.clip(np.round(75 + 6 * rng.standard_normal(2 * n)), 0, 255).astype(np.uint8)
        b = np.clip(np.round(75 + 6 * rng.standard_normal(2 * n)), 0, 255).astype(np.uint8)
        a[0::2 * 224] = 255                          # the same positions' I in both sticks
        b[0::2 * 224] = 255
        w = S.Window(S.pack(a, b), layout())
        unclipped = w._convert(0, w.frames[::32, 0:2]) + w._convert(1, w.frames[::32, 2:4])
        self.assertGreater(float(np.max(unclipped.real)), 32767.0)       # the case: past int16 unclipped
        level = diagnostics.signal_health(w.health(32), 2_560_000 / 32)
        self.assertFalse(level["glitch_block"])
        self.assertTrue(level["saturating"])


class CatchingUp(unittest.TestCase):
    def test_what_a_slow_pi_passes_over_is_counted_in_stick_samples(self):
        """slowmode's catch-up with the sticks apart: the ring and the stats run at the stick rate, so a second
        passed over is 2.56 million positions, not 6 million (receiver_rtlsdr._out)."""
        import test_slowmode
        case = test_slowmode.CatchUp("test_no_catch_up_before_the_first_join")
        case.setUp()
        case.rx.split = True
        case.rx.catch_up_s = 1.0
        keep = R.MAX_BLOCKS
        R.MAX_BLOCKS = R.BATCH_BLOCKS                 # one batch per round: half the sticks' rate
        try:
            case.run_for(12.0)
        finally:
            R.MAX_BLOCKS = keep
        counters = case.rx.status()
        self.assertGreaterEqual(counters["catch_ups"], 3)
        self.assertAlmostEqual(case.sink.skipped / 2_560_000, counters["caught_up_s"], places=2)
        self.assertEqual(case.sink.dropped, 0)


class Recordings(unittest.TestCase):
    def test_analyze_s_whole_file_reading_refuses_the_pairs_bytes_too(self):
        import analyze
        with tempfile.TemporaryDirectory() as tmp:
            iq = Path(tmp) / "w00000002.iq"
            iq.write_bytes(bytes(400))
            (Path(tmp) / "w00000002.iq.json").write_text(json.dumps(layout().recording()), encoding="utf-8")
            with self.assertRaises(SystemExit):
                analyze.stream_psd(str(iq), 256)

    def test_tools_that_read_int16_refuse_the_pairs_bytes(self):
        import analyze
        with tempfile.TemporaryDirectory() as tmp:
            iq = Path(tmp) / "w00000001.iq"
            iq.write_bytes(bytes(400))
            (Path(tmp) / "w00000001.iq.json").write_text(json.dumps(layout().recording()), encoding="utf-8")
            with self.assertRaises(SystemExit) as caught:
                analyze.load(str(iq))
            self.assertIn(S.FORMAT, str(caught.exception))
            with self.assertRaises(SystemExit):
                examine.load_iq(str(iq))
            (Path(tmp) / "w00000001.iq.json").write_text(json.dumps({"format": "int16_iq_le"}), encoding="utf-8")
            self.assertEqual(len(examine.load_iq(str(iq))), 100)

    def test_a_sighting_snapshot_says_what_the_bytes_are(self):
        import marking
        lay = layout()
        written = []

        class Recorder:
            def samples(self, name, samples, meta):
                written.append((name, samples, meta))
                return "queued"

        ring = watch.Ring(lay.rate * 8)
        a = np.random.default_rng(7).integers(0, 256, 2 * lay.rate * 7, dtype=np.uint8)
        ring.push(S.pack(a, a[::-1].copy()))
        with tempfile.TemporaryDirectory() as tmp:
            ctx = watch.Ctx(fs=lay.rate, centre=382.5, recorder=Recorder(), stats=watch.Stats(),
                            ring_format=lay.recording(), outdir=tmp)
            marks = marking.Marks(ctx, ring)
            marks.pending.append((ring.write - 3 * lay.rate, 0, {"mark_id": "m1"}, 0, 0.0))
            with patch.object(marking, "emit", lambda *args, **kw: None):
                marks.poll()
        self.assertEqual(len(written), 1)
        name, samples, meta = written[0]
        self.assertEqual(meta["format"], S.FORMAT)
        self.assertEqual(meta["stick_centres_hz"], list(C.CENTRES))
        self.assertEqual(meta["sample_rate_hz"], lay.rate)
        self.assertEqual((meta["sample_start"], meta["sample_stop"]), (lay.rate, 7 * lay.rate))
        got = S.unpack(samples)
        self.assertTrue(np.array_equal(got[0], a[2 * lay.rate:]))


if __name__ == "__main__":
    unittest.main()
