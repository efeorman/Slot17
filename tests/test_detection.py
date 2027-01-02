import hashlib
import json
from pathlib import Path
import sys
import time
import types
import unittest
from unittest.mock import patch

import numpy as np
from scipy.signal import resample_poly

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "p0"))
import channelize
import confirmation
import detect
import pipeline
import tetra_gen
import watch


def wideband(channels=(104,), snr=16, seed=9, seconds=.3):
    fs = 6_000_000
    n = int(fs * seconds)
    rng = np.random.default_rng(seed)
    iq = ((rng.standard_normal(n, dtype=np.float32) + 1j * rng.standard_normal(n, dtype=np.float32)) * 30).astype(np.complex64)
    cal = channelize.load_calibration()
    for ch in channels:
        tx = tetra_gen.make_transmission(seconds, 75000, kind="cub", frames=[0], seed=seed+ch,
                                         first_frame_offset_s=.1)
        tx = resample_poly(tx, 80, 1)[:n]
        target = 380.0125e6 + ch * 25000
        offset = target * (1 + cal * 1e-6) - 382.5e6
        tetra_gen.add_shifted(iq, tx, offset, fs, np.sqrt(1800 * 10 ** (snr / 10) * tetra_gen.snr_bandwidth_hz() / fs))
    return iq, fs


class DetectionTests(unittest.TestCase):
    def test_confirmation_round_robin_and_replay_coverage(self):
        hits = [{"tetra_channel": ch, "frequency_hz": 381e6,
                 "burst_intervals_s": [[.1,.106],[.2,.206]]} for ch in (1, 2, 3)]
        ctx = watch.Ctx(stats=watch.Stats(), fs=1000, centre=382.5, confirm=True,
                        last_confirmed_attempt={})
        order = []
        def confirm(iq, fs, centre, h, selected_index=None):
            order.append((h['tetra_channel'], selected_index))
            h.update(confirmed=False, confirm={"seconds": .001, "phy": []})
            return np.zeros(3, np.complex64), {"sample_rate_hz": 75000,
                                             "segments": [{"offset": 0,"count": 3}]}
        with patch.object(confirmation, 'confirm', side_effect=confirm):
            result = pipeline.evaluate_candidates(np.zeros(1000), hits, ctx, time.monotonic()+10, 1)
        # Every candidate gets its first region before any gets a second. Within one round the
        # candidates are examined side by side, so only the order of the rounds is fixed.
        self.assertEqual(sorted(order[:3]), [(1,0),(2,0),(3,0)])
        self.assertEqual(sorted(order[3:]), [(1,1),(2,1),(3,1)])
        self.assertEqual(result[id(hits[0])][1]['segments'][1]['offset'], 3)
        self.assertTrue(hits[0]['confirmation_coverage']['complete'])

    def test_uninspectable_envelope_is_not_reported_as_complete(self):
        """An envelope longer than four slots yields no region to inspect.

        `null` with `complete: true` would read as a finished decision, which is
        exactly the misreading the evidence rule in CONTRIBUTING.md exists to prevent.
        """
        long_hit = {"tetra_channel": 7, "frequency_hz": 381e6,
                    "burst_intervals_s": [[.1, .3]]}          # 200 ms, continuous
        short_hit = {"tetra_channel": 8, "frequency_hz": 381e6,
                     "burst_intervals_s": [[.1, .114]]}       # one normal slot
        ctx = watch.Ctx(stats=watch.Stats(), fs=1000, centre=382.5, confirm=True,
                        last_confirmed_attempt={})
        self.assertEqual(confirmation.intervals(long_hit, ctx.fs, 1000), [])

        def confirm(iq, fs, centre, h, selected_index=None):
            h.update(confirmed=False, confirm={"seconds": .001, "phy": []})
            return np.zeros(3, np.complex64), {"sample_rate_hz": 75000,
                                               "segments": [{"offset": 0, "count": 3}]}

        with patch.object(confirmation, 'confirm', side_effect=confirm):
            pipeline.evaluate_candidates(np.zeros(1000), [long_hit, short_hit], ctx,
                                         time.monotonic() + 10, 1)

        coverage = long_hit['confirmation_coverage']
        self.assertIsNone(long_hit['confirmed'])
        self.assertEqual(coverage['regions_available'], 0)
        self.assertFalse(coverage['complete'], "zero of zero regions is not a decision")
        self.assertEqual(long_hit['confirm']['skipped'], "no burst region within four slots")
        self.assertEqual(ctx.stats.unconfirmable, 1)
        # The inspectable candidate beside it still completes normally.
        self.assertTrue(short_hit['confirmation_coverage']['complete'])
        self.assertIs(short_hit['confirmed'], False)
        self.assertEqual(ctx.stats.unchecked, 1)

    def test_saved_field_decisions_replay_exactly(self):
        root = Path(__file__).parent / "fixtures/field"
        if not (root / "manifest.json").exists():
            # Real recordings of a live network are kept out of the public repository; the
            # generated bursts in the other tests cover recognition there.
            self.skipTest("the field recordings are not part of this copy")
        rows = json.loads((root / "manifest.json").read_text())["fixtures"]
        self.assertEqual(len(rows), 21)
        for row in rows:
            path = root / (row["fixture_name"] + ".c64")
            self.assertEqual(hashlib.sha256(path.read_bytes()).hexdigest(), row["sha256"])
            metadata = json.loads(path.with_suffix(".json").read_text())
            self.assertEqual(confirmation.replay(np.fromfile(path, dtype="<c8"), metadata), row["accepted"], path.name)

    def test_a_saved_recording_repeats_the_live_decision(self):
        """A burst cut off at its end is recognised live from where the detector saw it. Until 1.13.2 the recording
        didn't say where that was, and a replay lost it. The noise beside it must stay refused in both."""
        fs, needed_the_look = 75000.0, 0
        for kind in ("cub", "nub", None):
            for seed in range(24):
                rng = np.random.default_rng(seed)
                x = (rng.normal(size=2600) + 1j * rng.normal(size=2600)) / np.sqrt(2)
                stop = 450 + 480
                if kind:
                    burst = resample_poly(tetra_gen.burst(kind, 10, rng), 5, 12)
                    burst *= np.sqrt(10 ** 1.4 * tetra_gen.snr_bandwidth_hz() / fs / np.mean(np.abs(burst) ** 2))
                    burst = burst[:-25]                         # before the transmitter's own fade-out
                    stop = 450 + len(burst)
                    x[450:stop] += burst
                x = x[:stop].astype(np.complex64)
                hit = {"frequency_hz": 382.5e6, "burst_intervals_s": [(.006, stop / fs)]}
                samples, meta = confirmation.confirm(x, fs, 382.5e6, hit)
                meta = json.loads(json.dumps(meta))             # as it is saved
                self.assertEqual(confirmation.replay(samples, meta), hit["confirmed"], (kind, seed))
                if kind is None:
                    self.assertFalse(hit["confirmed"])
                for segment in meta["segments"]:
                    segment.pop("looked_at", None)
                needed_the_look += hit["confirmed"] and not confirmation.replay(samples, meta)
        self.assertGreater(needed_the_look, 5, "no burst here needed the second look, so this proves nothing")

    def test_a_recording_says_its_own_sample_rate(self):
        x = np.zeros(int(2.56e6 * .03), np.complex64)
        hit = {"frequency_hz": 382.5e6, "burst_intervals_s": [(.008, .014)]}
        samples, meta = confirmation.confirm(x + 1e-3, 2.56e6, 382.5e6, hit)
        self.assertAlmostEqual(meta["sample_rate_hz"], 2.56e6 / 34, places=3)

    def test_single_cub_survives_first_stage_and_confirmation(self):
        for snr in (10, 16):
            iq, fs = wideband(snr=snr)
            channels = channelize.channelise(iq, fs, 382.5e6)
            hits = detect.detect(channels, threshold_db=6, require_periodic=False)
            target = next((h for h in hits if h["tetra_channel"] == 104), None)
            self.assertIsNotNone(target, (snr, hits))
            samples, meta = confirmation.confirm(iq, fs, 382.5e6, target)
            self.assertTrue(target["confirmed"], (snr, target["confirm"]))
            self.assertTrue(confirmation.replay(samples, meta))
            self.assertIsNone(target["approx_range_m"])

    def test_frequency_correction_moves_power_to_physical_channel(self):
        fs = 6_000_000
        n = 1920 * 30
        # A 12.5 kHz calibration shift makes the otherwise marginal effect clear.
        offset = 112500 + 12500
        iq = np.exp(2j * np.pi * offset * np.arange(n) / fs).astype(np.complex64)
        original = iq.copy()
        with patch.object(channelize, "load_calibration", return_value=12500 / 382.5):
            corrected = channelize.channelise(iq, fs, 382.5e6)
            raw = channelize.channelise(iq, fs, 382.5e6, apply_cal=False)
        index = corrected.row_for(104)
        self.assertGreater(corrected.power[index].mean(), raw.power[index].mean() * 1.4)
        np.testing.assert_array_equal(iq, original)

    def test_coincident_channels_are_not_hard_rejected(self):
        iq, fs = wideband(channels=(20, 40, 60, 80), snr=25)
        ch = channelize.channelise(iq, fs, 382.5e6)
        hits = detect.detect(ch, threshold_db=6, require_periodic=False)
        accepted = []
        for h in hits:
            if h['tetra_channel'] in (20, 40, 60, 80):
                confirmation.confirm(iq, fs, 382.5e6, h)
                if h['confirmed']:
                    accepted.append(h['tetra_channel'])
        self.assertEqual(sorted(accepted), [20, 40, 60, 80])

    def test_pipeline_completes_and_logs_unchecked_honestly(self):
        iq, fs = wideband()
        ctx = watch.Ctx(stats=watch.Stats(), fs=fs, centre=382.5, dl=None, threshold_db=6,
                        history=detect.BurstHistory(), trend=watch.TrendTracker(), t_start=time.time(),
                        events=[], verbose=False, confirm=True, save_snippets=False)
        with patch.object(pipeline, "MAX_CONFIRM_SECONDS", 0):
            pipeline.process_window(iq, None, len(iq), len(iq), ctx)
        self.assertEqual(ctx.stats.windows, 1)
        self.assertGreater(ctx.stats.unchecked, 0)
        self.assertIsNone(ctx.events[0]['confirmed'])
        self.assertIsNotNone(ctx.stats.last_success_utc)


class DominantBurstTests(unittest.TestCase):
    """1.11.0: the closest radio's burst was flagged as a broadband moment by its own receiver copies and checked last."""

    @staticmethod
    def hit(ch, at, db, shared=True):
        return {"tetra_channel": ch, "burst_intervals_s": [(at, at + 0.014)], "burst_peaks_db": [db],
                "coincident_channels": shared, "impulsive": shared, "coincident_burst_starts_s": [at] if shared else []}

    def test_a_burst_far_over_its_copies_is_released_and_the_copies_are_not(self):
        hits = [self.hit(33, 0.100, 57.0), self.hit(80, 0.1004, 30.0), self.hit(120, 0.1008, 25.0),
                self.hit(150, 0.0999, 20.0), self.hit(34, 0.1001, 50.0)]
        detect.release_dominant(hits)
        # Neighbours are never compared with each other (impulse.ADJACENT_GUARD_CH): L34 too stands far over the rest.
        self.assertEqual([(h["tetra_channel"], h["coincident_channels"]) for h in hits],
                         [(33, False), (80, True), (120, True), (150, True), (34, False)])
        self.assertEqual((hits[0]["coincident_burst_starts_s"], hits[0]["dominant_bursts"]), ([], 1))

    def test_a_real_broadband_moment_stays_one(self):
        hits = [self.hit(33, 0.100, 38.0), self.hit(80, 0.1004, 30.0), self.hit(120, 0.1008, 32.0),
                self.hit(150, 0.0999, 29.0)]
        detect.release_dominant(hits)
        self.assertTrue(all(h["coincident_channels"] for h in hits), "under 10 dB over the rest")
        lone = [self.hit(33, 0.100, 57.0)]
        detect.release_dominant(lone)
        self.assertTrue(lone[0]["coincident_channels"], "nothing else to compare with: left as it was")


class ShownLevelTests(unittest.TestCase):
    """The level of a burst with a click of broadband interference in it (found in review)."""
    FRAME = .00064

    def grid(self, channels=200):
        power = np.ones((channels, 22))
        power[100] = 10.0
        return power, np.ones(channels)

    def test_a_click_is_left_out_with_its_edges(self):
        power, floors = self.grid()
        power[::3, 8] *= 1000
        power[100, 7:10] = 200.0, 6000.0, 200.0
        self.assertEqual(pipeline.burst_peak(power, floors, 100, self.FRAME), (10.0, True))

    def test_a_radios_own_rise_stays(self):
        power, floors = self.grid()
        power[::3, 6:14] *= 1000                                # other radios at the same moment
        power[100, 6:14] = 100, 400, 900, 1700, 1700, 900, 400, 100
        self.assertEqual(pipeline.burst_peak(power, floors, 100, self.FRAME), (1700.0, False))
        power, floors = self.grid()
        power[100, 8] = 6000.0                                  # nothing else jumps: no reason to doubt it
        self.assertEqual(pipeline.burst_peak(power, floors, 100, self.FRAME), (6000.0, False))

    def test_interference_on_the_other_stick_says_nothing(self):
        power, floors = self.grid()
        power[120:, 8] *= 1000
        power[100, 8] = 6000.0
        self.assertEqual(pipeline.burst_peak(power, floors, 100, self.FRAME, seam=110), (6000.0, False))


class ClearFirstTests(unittest.TestCase):
    def batch(self, clear, count=20):
        ch = types.SimpleNamespace(frame_s=.00064, power=np.ones((200, 100)), row_for=lambda c: c)
        items = []
        for i in range(count):
            row = 5 + 8 * i
            ch.power[row, 10:32] = 100.0
            if i not in clear:
                ch.power[row + 1, 10:32] = 90.0
            h = dict(tetra_channel=row, burst_intervals_s=[(10 * .00064, 32 * .00064)], proposed=i == 9)
            items.append((h, {}, 0, 0))
        return items, ch, np.ones(200)

    def test_clear_bursts_move_up_but_not_past_the_first_few(self):
        items, ch, floors = self.batch(clear={15, 17})
        order = [items.index(x) for x in pipeline.clear_first(items, ch, floors)]
        self.assertEqual(order, [0, 1, 2, 3, 4, 5, 15, 17, 6, 9, 7, 8, 10, 11, 12, 13, 14, 16, 18, 19])

    def test_an_error_leaves_the_order_alone(self):
        items, ch, _ = self.batch(clear={15})
        self.assertIs(pipeline.clear_first(items, ch, None), items)


class BehindAClickTests(unittest.TestCase):
    """1.13.2: a click of interference in the same window made the channel read narrow, and a clear burst went with it."""

    @staticmethod
    def window(burst=True, clicks=(104,), level=60.0):
        iq, fs = wideband((104,) if burst else ())
        cal = channelize.load_calibration()
        n = np.arange(int(.002 * fs))
        for ch in clicks:
            f = (380.0125e6 + ch * 25000) * (1 + cal * 1e-6) - 382.5e6
            iq[int(.22 * fs):int(.22 * fs) + len(n)] += (level * np.exp(2j * np.pi * f * n / fs)).astype(np.complex64)
        return iq, fs

    def run_window(self, iq, fs):
        ctx = watch.Ctx(stats=watch.Stats(), fs=fs, centre=382.5, dl=None, threshold_db=6.0, confirm=True, t_start=0.0,
                        trend=watch.TrendTracker(), events=[], verbose=False, notifier=None, last_confirmed_attempt={},
                        confirm_workers=1, save_snippets=False)
        ctx.hop_s = 600.0             # time enough on any computer: the image's own checks run under emulation
        with patch.object(pipeline, 'MAX_CONFIRM_SECONDS', 600.0):
            pipeline.process_window(iq, None, len(iq), len(iq), ctx)
        return [e for e in ctx.events if e.get("tetra_channel") == 104 and "confirmed" in e]

    def test_the_burst_is_found_and_its_own_level_is_shown(self):
        iq, fs = self.window()
        grid = channelize.channelise(iq, fs, 382.5e6)
        self.assertLess(grid.occupancy_hz[grid.row_for(104)], detect.MIN_OCCUPANCY_HZ, "the click must set the width")
        ordinary = [h for h in detect.detect(grid, 6.0, require_periodic=False) if h["tetra_channel"] == 104]
        self.assertEqual(ordinary, [], "still no ordinary candidate")
        extra = [h for h in detect.detect(grid, 6.0, require_periodic=False, propose=True) if h.get("behind_click")]
        self.assertEqual([h["tetra_channel"] for h in extra], [104])
        self.assertTrue(extra[0]["proposed"])
        self.assertLess(extra[0]["peak_snr_db"], 25.0)
        with patch.object(detect, "BEHIND_CLICK", 0):
            self.assertFalse(any(e["confirmed"] for e in self.run_window(iq, fs)))
        found = [e for e in self.run_window(iq, fs) if e["confirmed"]]
        self.assertEqual(len(found), 1)
        self.assertLess(found[0]["peak_snr_db"], 25.0)

    def test_a_click_alone_gives_nothing_and_isnt_counted(self):
        iq, fs = self.window(burst=False)
        self.assertEqual(self.run_window(iq, fs), [])

    def test_every_ordinary_burst_with_its_own_moment_goes_first(self):
        def hit(ch, starts, **more):
            return {"tetra_channel": ch, "frequency_hz": 381e6, "burst_intervals_s": [[a, a + .006] for a in starts], **more}
        shared = {"coincident_channels": True, "coincident_burst_starts_s": [.2]}
        behind = {"proposed": True, "behind_click": True}
        hits = [hit(1, [.1], **behind), hit(2, [.2], **behind, **shared), hit(3, [.2], **shared), hit(4, [.1, .2], **shared),
                hit(5, [.1, .2]), hit(6, [.1])]
        order = []

        def confirm(iq, fs, centre, h, selected_index=None):
            order.append((h["tetra_channel"], selected_index))
            h.update(confirmed=False, confirm={"seconds": .001, "phy": []})
            return np.zeros(3, np.complex64), {"sample_rate_hz": 75000, "segments": [{"offset": 0, "count": 3}]}
        ctx = watch.Ctx(stats=watch.Stats(), fs=1000, centre=382.5, confirm=True, last_confirmed_attempt={}, confirm_workers=1)
        with patch.object(confirmation, 'confirm', side_effect=confirm):
            pipeline.evaluate_candidates(np.zeros(1000), hits, ctx, time.monotonic() + 10, 1)
        self.assertEqual(order, [(5, 0), (6, 0), (5, 1), (4, 0), (1, 0), (3, 0), (4, 1), (2, 0)])
        self.assertEqual(sorted(ctx.last_confirmed_attempt), [3, 4, 5, 6], "an extra look doesn't count as the channel's turn")

    def test_there_are_few_and_a_burst_of_another_window_is_left_to_it(self):
        rng = np.random.default_rng(3)
        fine = rng.random((400, 40, 8)).astype(np.float32) * .1 + 1
        fine[100:120] += 9                                    # a wide stretch in every channel ...
        fine[300:303, :, 4] += 5000                           # ... and a much stronger narrow click
        power = fine.sum(axis=2)
        grid = channelize.Channelised(power.T, 380.0125e6 + np.arange(40) * 25e3, np.arange(40), .00064, 382.5e6, 6e6,
                                      occupancy_hz=channelize._occupancy_hz(fine, power, 8), fine=(fine, np.arange(40)))
        floor = grid.noise_floor()
        look = lambda own=None: detect.behind_a_click(grid, floor, floor * 4, own=own)      # noqa: E731
        self.assertEqual(len(look()), detect.BEHIND_CLICK)
        self.assertEqual(look(own=(.1, .25)), [])
        self.assertFalse(any(alone for *_, alone in look()), "forty channels at once is no moment of its own")
        # A quieter burst with the moment to itself goes before all of them.
        fine[200:220, 7] += 6
        power = fine.sum(axis=2)
        grid.power = power.T
        self.assertEqual([(r[0], r[1], r[4]) for r in look()][0], (7, 200, True))
        ordinary = [{k: v for k, v in h.items()} for h in detect.detect(grid, 6.0, require_periodic=False)]
        every = detect.detect(grid, 6.0, require_periodic=False, propose=True)
        self.assertEqual([h for h in every if not h.get("proposed")], ordinary, "the ordinary candidates stay the same")
        self.assertEqual(sorted(h["coincident_channels"] for h in every if h.get("behind_click")), [False, True])
        grid._fine, grid.fine_count = None, 0
        self.assertEqual(look(), [], "a grid without fine bins changes nothing")


if __name__ == "__main__":
    unittest.main()
