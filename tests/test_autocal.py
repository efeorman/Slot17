"""The receiver's frequency error, learned from recognised bursts (p0/autocal.py, 1.9.2)."""
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import numpy as np
from scipy.signal import resample_poly

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "p0"))
import autocal  # noqa: E402
import channelize  # noqa: E402
import confirmation  # noqa: E402
import detect  # noqa: E402
import pipeline  # noqa: E402
import tetra_gen  # noqa: E402

AIRSPY = {"kind": "airspy", "sample_rate_hz": 6000000, "serials": ["0x637862DC2F6A30D7"]}


def hit(ch=104, hz=1564.0, residual=None, snr=25.0, rule="standard", noise=1.0, **kw):
    """A recognised burst as pipeline._finish_event hands it on."""
    h = {"confirmed": True, "tetra_channel": ch, "frequency_hz": 380.0125e6 + ch * 25000, "peak_snr_db": snr,
         "strength_reliable": True, "band_edge": False,
         "matched_burst": {"rule": rule, "carrier_hz": hz, "carrier_noise_hz": noise,
                           "residual_offset_hz": hz + 12 if residual is None else residual}}
    h.update(kw)
    return h


def learner(applied=0.0, source="none", key=AIRSPY, path=None, session="s1"):
    return autocal.Learner(autocal.Correction(applied, source, key), session=session, path=path)


def feed(lrn, ppm, channels=(20, 50, 80, 110, 140, 170), per=4, scatter_hz=0.0):
    for i in range(per):
        for ch in channels:
            f = 380.0125e6 + ch * 25000
            lrn.add(hit(ch, ppm * f * 1e-6 + scatter_hz * ((i % 4) - 1.5) / 1.5))


class Bursts(unittest.TestCase):
    def test_the_training_word_chooses_the_carrier_figures_branch(self):
        self.assertEqual(autocal.unwrap(1564.0, 1580.0), 1564.0)
        # 2500 Hz reads as -2000 in carrier_hz (it is found modulo 4500 Hz); the training word says which.
        self.assertEqual(autocal.unwrap(-2000.0, 2490.0), 2500.0)
        self.assertEqual(autocal.unwrap(2000.0, -2510.0), -2500.0)
        self.assertIsNone(autocal.unwrap(0.0, 1500.0))

    def test_only_clean_strong_standard_bursts_count(self):
        self.assertAlmostEqual(autocal.burst_offset(hit())[1], 1564.0 / (380.0125e6 + 104 * 25000) * 1e6)
        for why, h in (("not recognised", hit(confirmed=False)),
                       ("aircraft", hit(ch=192)),
                       ("band edge", hit(ch=1, band_edge=True)),
                       ("weak", hit(snr=14.9)),
                       ("strength unknown", hit(strength_reliable=False)),
                       ("weak rule", hit(rule="weak")),
                       ("coherent rule", hit(rule="coherent")),
                       ("noisy carrier", hit(noise=2.5)),
                       ("no training-word figure", hit(residual=float("nan"))),
                       ("disagreeing figures", hit(hz=100.0, residual=1000.0)),
                       ("no matched burst", hit(matched_burst=None))):
            self.assertIsNone(autocal.burst_offset(h)[0], why)


class Learning(unittest.TestCase):
    def test_it_finds_the_receivers_error_from_its_own_matches(self):
        lrn = learner()
        feed(lrn, 4.09, scatter_hz=30)
        est = lrn.estimate()
        self.assertAlmostEqual(est["ppm"], 4.09, places=2)
        self.assertEqual((est["bursts"], est["channels"]), (24, 6))

    def test_on_top_of_the_correction_the_session_used(self):
        # Set to 9.61 by the downlink calibration; the matches sit 5.52 ppm low on that: the receiver is at 4.09.
        lrn = learner(applied=9.61, source="hand")
        feed(lrn, 4.09 - 9.61)
        self.assertAlmostEqual(lrn.estimate()["ppm"], 4.09, places=2)

    def test_a_wrong_hand_value_no_longer_refuses_the_matches_that_put_it_right(self):
        """A user, December 2026: 9.865 ppm by hand, the receiver at 4.09, every match 2.2 kHz out: 0 matches on 1.10.0."""
        lrn = learner(applied=9.865, source="hand")
        ctx = type("Ctx", (), {"autocal": lrn, "correction_source": "hand"})()
        first = hit(104, (4.09 - 9.865) * (380.0125e6 + 104 * 25000) * 1e-6)
        self.assertFalse(pipeline.off_channel(first, pipeline.known_residual_hz(ctx)))
        feed(lrn, 4.09 - 9.865)
        self.assertAlmostEqual(lrn.estimate()["ppm"], 4.09, places=2)
        self.assertFalse(pipeline.off_channel(first, pipeline.known_residual_hz(ctx)))

    def test_too_few_channels_or_bursts_say_nothing(self):
        lrn = learner()
        feed(lrn, 4.0, channels=(20, 50), per=12)
        self.assertIsNone(lrn.estimate())
        lrn = learner()
        feed(lrn, 4.0, per=3)
        self.assertIsNone(lrn.estimate())          # 18 bursts on 6 channels

    def heard(self, lrn, *moments):
        """Moments of (start in s, bursts, offset in Hz, channel), a burst a second."""
        for start, count, hz, ch in moments:
            for i in range(count):
                lrn.add(hit(ch, hz + (i % 3 - 1) * 20, burst_mono=1000.0 + start + i))
        return lrn.hint()

    def test_one_channel_is_enough_to_look_for_idle_radios(self):
        """A user at a fixed place, 28 December 2026: 85 strong bursts a day on L28, 4 on others, and never a pulse."""
        lrn = learner()
        self.assertAlmostEqual(self.heard(lrn, (0, 4, 1564, 28), (300, 3, 1500, 28), (900, 3, 1600, 28)), 1564, delta=15)
        ctx = type("Ctx", (), {"autocal": lrn, "correction_source": "none"})()
        self.assertAlmostEqual(pipeline.known_residual_hz(ctx, trust_hand=True), 1564, delta=15)
        # For the pulses only: it refuses no match, and nothing of it is saved for the next start or an older version.
        self.assertIsNone(pipeline.known_residual_hz(ctx))
        self.assertIsNone(lrn.estimate())
        self.assertIsNone(lrn.save())
        self.assertAlmostEqual(lrn.status()["learning"]["pulse_hint_hz"], 1564, delta=15)

    def test_the_hint_needs_three_moments_with_enough_bursts(self):
        for why, moments in (("one call", [(0, 60, 1500, 28)]),
                             ("two moments", [(0, 10, 1500, 28), (300, 10, 1500, 28)]),
                             ("a second too soon", [(0, 5, 1500, 28), (299, 1, 1500, 28), (600, 5, 1500, 28)]),
                             ("nine bursts", [(0, 3, 1500, 28), (300, 3, 1500, 28), (600, 3, 1500, 28)]),
                             ("lone bursts", [(300 * i, 1, 1500, 28) for i in range(12)]),
                             ("aircraft: Doppler", [(300 * i, 5, 1500, 195) for i in range(3)])):
            self.assertIsNone(self.heard(learner(), *moments), why)

    def test_a_rush_of_wrong_bursts_makes_no_hint_and_takes_a_good_one_back(self):
        """Found in review: two good bursts and eight wrong ones minutes later were enough, and so were forty in a rush."""
        self.assertIsNone(self.heard(learner(), (0, 1, 0, 104), (300, 1, 0, 104), (600, 8, 2000, 104)))
        lrn = learner()
        good = [(300 * i, 5, 0, 104) for i in range(4)]
        self.assertAlmostEqual(self.heard(lrn, *good), 0, delta=15)
        self.assertIsNone(self.heard(lrn, (1200, 40, 2000, 104)))
        self.assertIsNone(self.heard(lrn, (1500, 5, 0, 104), (1800, 5, 0, 104)))
        self.assertAlmostEqual(self.heard(lrn, (2100, 5, 0, 104)), 0, delta=15)

    def test_a_channel_outvoted_in_every_moment_still_counts(self):
        """Found in review: four bursts of one channel beside two of another, 2 kHz apart, three times over."""
        lrn = learner()
        self.assertIsNone(self.heard(lrn, *[(300 * i + 10 * k, n, hz, ch) for i in range(3)
                                           for k, (n, hz, ch) in enumerate([(4, 2000, 104), (2, 0, 60)])]))
        # One stray burst on another channel is no second opinion.
        lrn = learner()
        self.assertIsNotNone(self.heard(lrn, (0, 4, 1500, 28), (300, 4, 1500, 28), (310, 1, -500, 60), (600, 4, 1500, 28)))

    def test_more_of_the_same_never_ends_the_hint(self):
        """Found in review: 6, 2 and 2 bursts gave a hint, and a fourth moment of 2 took it away."""
        lrn = learner()
        self.assertIsNotNone(self.heard(lrn, (0, 6, 1500, 28), (300, 2, 1500, 28), (600, 2, 1500, 28)))
        self.assertIsNotNone(self.heard(lrn, (900, 2, 1500, 28)))
        lrn = learner()
        self.assertIsNotNone(self.heard(lrn, *[(100 * i, 1, 1500, 28) for i in range(36)]), "one every 100 s")

    def test_a_moment_that_disagrees_with_itself_is_no_support(self):
        lrn = learner()
        for m in range(3):
            for i in range(6):
                lrn.add(hit(28, 1000.0 * (i % 2), burst_mono=1000.0 + 300 * m + i))
        self.assertIsNone(lrn.hint())

    def test_a_third_channel_does_not_stop_the_search(self):
        lrn = learner()
        self.heard(lrn, *[(300 * i, 4, 1500, (28, 114)[i % 2]) for i in range(4)])
        ctx = type("Ctx", (), {"autocal": lrn, "correction_source": "none"})()
        for i in range(8):
            lrn.add(hit(60, 1500.0, burst_mono=2300.0 + i))
            self.assertAlmostEqual(pipeline.known_residual_hz(ctx, trust_hand=True), 1500, delta=20)

    def test_the_hint_against_what_was_known(self):
        lrn = learner(applied=4.0, source="learned")
        self.heard(lrn, *[(300 * i, 5, 900, 28) for i in range(3)])
        ctx = type("Ctx", (), {"autocal": lrn, "correction_source": "learned"})()
        self.assertEqual(pipeline.known_residual_hz(ctx, trust_hand=True), 0.0, "three channels go before one")
        ctx.correction_source = "hand"
        self.assertAlmostEqual(pipeline.known_residual_hz(ctx, trust_hand=True), 900, delta=20)
        ctx.autocal = learner(source="hand")
        self.assertEqual(pipeline.known_residual_hz(ctx, trust_hand=True), 0.0)

    def test_one_talkative_radio_does_not_decide(self):
        lrn = learner()
        feed(lrn, 4.0)
        for _ in range(200):
            lrn.add(hit(60, 900.0))
        self.assertAlmostEqual(lrn.estimate()["ppm"], 4.0, places=1)

    def test_channels_that_disagree_save_nothing(self):
        lrn = learner()
        for i, ch in enumerate((20, 50, 80, 110, 140, 170)):
            for _ in range(4):
                lrn.add(hit(ch, 1500.0 + (i % 2) * 800))
        self.assertIsNone(lrn.estimate())

    def test_a_learned_value_moves_at_most_1_ppm_a_session(self):
        lrn = learner(applied=4.0, source="learned")
        feed(lrn, 3.0)
        self.assertAlmostEqual(lrn.estimate()["ppm"], 5.0)
        lrn = learner(applied=0.0, source="none")
        feed(lrn, 3.0)
        self.assertAlmostEqual(lrn.estimate()["ppm"], 3.0, places=2)

    def test_beyond_30_ppm_is_refused(self):
        lrn = learner(applied=28.0, source="hand")
        feed(lrn, 5.0)
        self.assertIsNone(lrn.estimate())


class Saving(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = Path(tmp.name) / "calibration.learned.local.json"
        self.hand = Path(tmp.name) / "calibration.local.json"
        for name, value in (("PATH", self.path), ("HAND_PATH", self.hand)):
            p = patch.object(autocal, name, value)
            p.start()
            self.addCleanup(p.stop)

    def test_saved_per_receiver_and_used_at_the_next_start(self):
        other = dict(AIRSPY, serials=["0x1"])
        lrn = learner(key=other, path=self.path)
        feed(lrn, -2.0)
        lrn.save(now=1_700_000_000)
        lrn = learner(path=self.path)
        feed(lrn, 4.09)
        self.assertAlmostEqual(lrn.save(now=1_700_000_100)["ppm"], 4.09, places=2)
        with patch("analyze.load_calibration", return_value=9.61):
            c = autocal.session_correction("airspy", {"serial": "0x637862DC2F6A30D7"}, 6_000_000)
            self.assertEqual((c.source, round(c.ppm, 2)), ("learned", 4.09))
            self.assertIn("learned by the detector", c.describe())
            self.assertAlmostEqual(autocal.session_correction("airspy", {"serial": "0x1"}, 6_000_000).ppm, -2.0, 2)
            # Another receiver, or the same one at another sample rate, starts from what it had.
            self.assertEqual(autocal.session_correction("airspy", {"serial": "0x2"}, 6_000_000).ppm, 9.61)
            self.assertEqual(autocal.session_correction("airspy", {"serial": "0x637862DC2F6A30D7"}, 3_000_000).ppm,
                             9.61)
            with patch.dict(os.environ, {"SLOT17_LEARN_CALIBRATION": "0"}):
                self.assertEqual(autocal.session_correction("airspy", {"serial": "0x1"}, 6_000_000).source, "file")
            self.hand.write_text("{}")
            self.assertEqual(autocal.session_correction("rsp1b", {"serial": "x"}, 6_000_000).source, "hand")
        with patch("analyze.load_calibration", return_value=0.0):
            self.hand.unlink()
            self.assertEqual(autocal.session_correction("rsp1b", {"serial": "x"}, 6_000_000).source, "none")

    def test_one_history_line_per_session(self):
        for session, at in (("s1", 0), ("s1", 300), ("s2", 900)):
            lrn = learner(path=self.path, session=session)
            feed(lrn, 4.0)
            lrn.save(now=1_700_000_000 + at)
        entry = autocal.learned(AIRSPY, self.path)
        self.assertEqual([h["session"] for h in entry["history"]], ["s1", "s2"])

    def test_a_damaged_file_is_ignored_and_replaced(self):
        self.path.write_text("not json")
        self.assertIsNone(autocal.learned(AIRSPY, self.path))
        lrn = learner(path=self.path)
        feed(lrn, 1.0)
        lrn.save()
        self.assertAlmostEqual(autocal.learned(AIRSPY, self.path)["median_ppm"], 1.0, places=2)
        data = json.loads(self.path.read_text())
        data["receivers"][autocal.key_text(AIRSPY)]["median_ppm"] = 99.0
        self.path.write_text(json.dumps(data))
        self.assertIsNone(autocal.learned(AIRSPY, self.path))

    def test_the_rtlsdr_pairs_value_belongs_to_its_sticks_settings(self):
        info = {"sticks": [{"serial": "00000001", "ppm": 1}, {"serial": "00000002", "ppm": 0}]}
        key = autocal.receiver_key("rtlsdr2", info, 6_000_000)
        self.assertEqual((key["serials"], key["stick_ppm"]), (["00000001", "00000002"], [1, 0]))
        info["sticks"][0]["ppm"] = 2
        self.assertNotEqual(autocal.key_text(key), autocal.key_text(autocal.receiver_key("rtlsdr2", info, 6_000_000)))


class ThroughTheDetector(unittest.TestCase):
    """Bursts from a receiver that is off, through the real channeliser, detector, recogniser and learner."""

    def learn(self, true_ppm, applied):
        fs, centre, n = 6_000_000, 382.5e6, 1_800_000
        rng = np.random.default_rng(3)
        iq = ((rng.standard_normal(n, dtype=np.float32) + 1j * rng.standard_normal(n, dtype=np.float32)) * 30
              ).astype(np.complex64)
        channels = (20, 50, 80, 110, 140, 170)
        for ch in channels:
            tx = tetra_gen.make_transmission(.3, 75000, kind="cub", frames=[0], seed=ch, first_frame_offset_s=.1)
            tx = resample_poly(tx, 80, 1)[:n]
            offset = (380.0125e6 + ch * 25000) * (1 + true_ppm * 1e-6) - centre
            tx *= np.exp(2j * np.pi * offset * np.arange(n) / fs).astype(np.complex64)
            iq += tx * np.sqrt(1800 * 10 ** 2.5 * tetra_gen.snr_bandwidth_hz() / fs)
        lrn = learner(applied=applied, source="hand")
        channelize.use_calibration(applied)
        try:
            ch_ = channelize.channelise(iq, fs, centre)
            for h in detect.detect(ch_, threshold_db=6, require_periodic=False):
                if h["tetra_channel"] in channels:
                    confirmation.confirm(iq, fs, centre, h)
                    pipeline.attribute_match(h, ch_, ch_.noise_floor())
                    lrn.add(h)
        finally:
            channelize.use_calibration(None)
        with patch.object(autocal, "MIN_BURSTS", 5):
            return lrn.estimate()

    def test_an_uncorrected_receiver_is_learned_also_past_the_carrier_figures_range(self):
        # 6.5 ppm is 2.5 kHz: past carrier_hz's +-2.25 kHz, so the training word's figure must choose the branch.
        self.assertAlmostEqual(self.learn(6.5, 0.0)["ppm"], 6.5, places=1)

    @unittest.skipIf(os.environ.get("SLOT17_UPDATE_TEST"), "a second or more: in the full checks only")
    def test_an_over_corrected_receiver_comes_back(self):
        # Our Airspy: the downlink said 9.61 ppm, its matches say 4.09.
        self.assertAlmostEqual(self.learn(4.09, 9.61)["ppm"], 4.09, places=1)

    def test_the_session_correction_replaces_the_file(self):
        with patch.object(channelize, "load_calibration", return_value=0.0):
            channelize.use_calibration(5.0)
            try:
                self.assertEqual(channelize.channelise(np.zeros(240_000, np.complex64), 6_000_000, 382.5e6).cal_ppm,
                                 5.0)
            finally:
                channelize.use_calibration(None)
            self.assertEqual(channelize.channelise(np.zeros(240_000, np.complex64), 6_000_000, 382.5e6).cal_ppm, 0.0)


if __name__ == "__main__":
    unittest.main()
