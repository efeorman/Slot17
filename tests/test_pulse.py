"""Idle radios' pulses, the receiver's own clock line, and bursts the threshold alone misses."""
from pathlib import Path
import sys
import threading
import time
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "p0"))
import channelize    # noqa: E402
import confirmation  # noqa: E402
import detect        # noqa: E402
import phy           # noqa: E402
import pipeline      # noqa: E402
import pulse         # noqa: E402
import standby       # noqa: E402
import watch         # noqa: E402

FS, CENTRE = 6_000_000, 382.5e6


def noise(seconds=0.25, seed=3):
    rng = np.random.default_rng(seed)
    n = int(seconds * FS)
    return (rng.standard_normal(n) + 1j * rng.standard_normal(n)).astype(np.complex64) * 20


def add_tone(iq, channel, at_s, length_s, offset_hz, amplitude):
    f = 380e6 + channel * 25_000.0 + 12_500.0 + offset_hz - CENTRE
    a, n = int(at_s * FS), int(length_s * FS)
    t = np.arange(a, a + n) / FS
    edge = int(0.0003 * FS)
    shape = np.ones(n)
    shape[:edge] = np.sin(np.linspace(0, np.pi / 2, edge)) ** 2
    shape[-edge:] = shape[:edge][::-1]
    iq[a:a + n] += (amplitude * shape * np.exp(2j * np.pi * f * t)).astype(np.complex64)


def grid(iq):
    before = channelize._SESSION_PPM
    channelize.use_calibration(0.0)
    try:
        return channelize.channelise(iq, float(FS), CENTRE)
    finally:
        channelize._SESSION_PPM = before


class PulseTests(unittest.TestCase):
    def find(self, *tones, residual=0.0):
        iq = noise()
        for tone in tones:
            add_tone(iq, *tone)
        return pulse.find(iq, grid(iq), FS, CENTRE, residual)

    def row(self):
        iq = noise(0.05)
        return int(grid(iq).tetra_ch[100])

    def test_a_pulse_is_found_on_its_channel(self):
        ch = self.row()
        found = self.find((ch, 0.1, 0.0022, -2250.0, 12.0))
        self.assertEqual([p["tetra_channel"] for p in found], [ch])
        self.assertAlmostEqual(found[0]["start_s"], 0.1, delta=0.003)

    def test_the_wrong_length_or_place_is_refused(self):
        ch = self.row()
        self.assertEqual(self.find((ch, 0.1, 0.0060, -2250.0, 12.0)), [])
        self.assertEqual(self.find((ch, 0.1, 0.0022, 2250.0, 12.0)), [])
        self.assertEqual(self.find((ch, 0.1, 0.0022, 6000.0, 12.0)), [])

    def test_a_weak_pulse_is_found(self):
        """Until 1.10.2 a pulse had to stand 15 dB over its whole channel's noise. All its power is in about 500 Hz:
        on ten recordings of 19 December 2026 the old rule showed 33 pulses, the narrow look 100."""
        ch = self.row()
        for amplitude, low, high in ((5.7, 7.0, 13.0), (3.6, 3.0, 9.0)):      # 10 and 6 dB over the channel's noise
            found = self.find((ch, 0.1, 0.0022, -2250.0, amplitude))
            self.assertEqual([p["tetra_channel"] for p in found], [ch], amplitude)
            self.assertTrue(low <= found[0]["level_db"] <= high, found[0])
            self.assertAlmostEqual(found[0]["tone_hz"], -2250.0, delta=150.0)
        self.assertEqual(self.find((ch, 0.1, 0.0022, 2250.0, 3.6)), [])
        self.assertEqual(self.find(), [], "noise alone")

    def test_the_level_is_the_one_the_old_rule_gave(self):
        ch = self.row()
        iq = noise()
        add_tone(iq, ch, 0.1, 0.0022, -2250.0, 40.0)
        g = grid(iq)
        new = pulse.find(iq, g, FS, CENTRE)[0]["level_db"]
        g._fine, g.fine_count = None, 0
        old = pulse.find(iq, g, FS, CENTRE)[0]["level_db"]
        self.assertAlmostEqual(new, old, delta=1.0)

    def test_several_radios_at_one_moment_are_each_found(self):
        """Radios of one site pulse at the same instant on its channels (three or four at once in the recordings of
        19 December 2026). The old guard, at most two other channels, turned all of them away."""
        ch = self.row()
        found = self.find(*[(ch + k, 0.1, 0.0022, -2250.0, 12.0) for k in range(-40, 41, 8)])
        self.assertEqual(len({p["tetra_channel"] for p in found}), pulse.MAX_CHECKS)
        self.assertLessEqual({p["tetra_channel"] for p in found}, {ch + k for k in range(-40, 41, 8)})

    def test_a_click_across_the_band_is_no_pulse(self):
        iq = noise()
        a, n = int(0.1 * FS), int(0.002 * FS)
        iq[a:a + n] *= 12.0                                                    # 21 dB on every channel for 2 ms
        self.assertEqual(pulse.find(iq, grid(iq), FS, CENTRE), [])

    def test_the_receiver_s_own_products_are_refused(self):
        """A receiver driven hard makes tones of its own beside a very strong pulse; a faint tone at that very
        moment is taken for one. The same faint tone alone, or beside a pulse of ordinary strength, is a pulse."""
        ch = self.row()
        faint, strong, ordinary = (ch + 30, 0.1, 0.0022, -2250.0, 12.0), (ch, 0.1, 0.0022, -2250.0, 1500.0), \
            (ch, 0.1, 0.0022, -2250.0, 100.0)
        self.assertEqual([p["tetra_channel"] for p in self.find(strong, faint)], [ch])
        self.assertEqual(sorted(p["tetra_channel"] for p in self.find(ordinary, faint)), [ch, ch + 30])
        self.assertEqual([p["tetra_channel"] for p in self.find(faint)], [ch + 30])

    def test_no_candidate_is_examined_after_the_window_s_time(self):
        ch = self.row()
        iq = noise()
        add_tone(iq, ch, 0.1, 0.0022, -2250.0, 12.0)
        self.assertEqual(pulse.find(iq, grid(iq), FS, CENTRE, until=0.0), [])
        self.assertEqual(len(pulse.find(iq, grid(iq), FS, CENTRE, until=float("inf"))), 1)

    def test_a_grid_without_fine_bins_keeps_the_old_rule(self):
        ch = self.row()
        iq = noise()
        add_tone(iq, ch, 0.1, 0.0022, -2250.0, 12.0)
        g = grid(iq)
        g._fine, g.fine_count = None, 0
        self.assertIsNone(pulse.tone_candidates(g))
        found = pulse.find(iq, g, FS, CENTRE)
        self.assertEqual([p["tetra_channel"] for p in found], [ch])
        self.assertNotIn("tone_db", found[0])

    def test_noise_elsewhere_does_not_turn_a_pulse_away(self):
        """The old guard counted channels "within 12 dB" of the pulse: for a pulse of 20 dB that is 8 dB, which plain
        noise reaches. 29 of 62 pulses were lost to it in the recordings of 19 December 2026, all 18 under 20 dB."""
        power = np.ones((60, 80))
        power[30, 20:23] = 100.0                                   # 20 dB
        power[[5, 12, 44, 51], 21] = 8.0                           # 9 dB of noise on four channels at that moment
        ch = SimpleNamespace(power=power, frame_s=0.00064, noise_floor=lambda: np.ones(60))
        self.assertEqual([c[0] for c in pulse.candidates(ch)], [30])
        power[[5, 12, 44, 51], 20:23] = 60.0                       # four real signals at once: interference
        self.assertNotIn(30, [c[0] for c in pulse.candidates(ch)])

    def test_the_fine_bin_that_holds_the_tone(self):
        ch = self.row()
        iq = noise()
        add_tone(iq, ch, 0.1, 0.0022, -2250.0, 40.0)
        g = grid(iq)
        row = g.row_for(ch)
        self.assertEqual((g.fine_count, g.fine_hz), (8, 3125.0))
        self.assertEqual(g.fine_bin(3).shape, g.power.shape)
        tops = [float(g.fine_bin(k)[row].max()) for k in range(8)]
        self.assertEqual(int(np.argmax(tops)), 3)
        np.testing.assert_allclose(sum(g.fine_bin(k) for k in range(8)), g.power, rtol=1e-4)

    def test_the_session_s_own_offset_is_allowed_for(self):
        ch = self.row()
        self.assertEqual(self.find((ch, 0.1, 0.0022, -3250.0, 12.0)), [])
        self.assertEqual(len(self.find((ch, 0.1, 0.0022, -3250.0, 12.0), residual=-1000.0)), 1)

    def test_the_tone_is_looked_for_where_the_offset_puts_it(self):
        """1.10.2 always looked in the bin -2,250 Hz falls in. An Airspy's own 4 ppm (1.5 kHz) before it has learned
        it moved the tone a third of the way into the next bin: levels read 3 dB low and a 5 dB pulse was found one
        time in six; at 3 kHz weak pulses were never found."""
        ch = self.row()
        level = self.find((ch, 0.1, 0.0022, -2250.0, 5.7))[0]["level_db"]
        for residual in (1558.0, 3000.0, -3000.0):
            found = self.find((ch, 0.1, 0.0022, -2250.0 + residual, 5.7), residual=residual)
            self.assertEqual([p["tetra_channel"] for p in found], [ch], residual)
            self.assertAlmostEqual(found[0]["level_db"], level, delta=1.5)
        self.assertAlmostEqual(pulse.bin_share(0.0), 1.5, places=2)
        self.assertAlmostEqual(pulse.bin_share(0.5), pulse.bin_share(-0.5), places=6)

    def test_only_the_grid_it_was_measured_on_gets_the_narrow_look(self):
        iq = noise()
        g = grid(iq)
        self.assertIsNotNone(pulse.tone_candidates(g))
        g.fine_count = 4
        self.assertIsNone(pulse.tone_candidates(g))
        self.assertIsNone(pulse.tone_candidates(grid(iq), residual_hz=20_000.0))   # not in this channel at all

    def test_a_window_of_zeros_is_quiet(self):
        iq = np.zeros(int(0.25 * FS), np.complex64)
        with np.errstate(all="raise"):
            self.assertEqual(pulse.find(iq, grid(iq), FS, CENTRE), [])

    def test_nothing_is_reported_before_the_frequency_is_known(self):
        self.assertIsNone(pipeline.known_residual_hz(SimpleNamespace()))
        self.assertIsNone(pipeline.known_residual_hz(SimpleNamespace(correction_source="none")))
        self.assertEqual(pipeline.known_residual_hz(SimpleNamespace(correction_source="learned")), 0.0)
        learner = SimpleNamespace(estimate=lambda: {"residual_hz": -420.0}, hint=lambda: None)
        self.assertEqual(pipeline.known_residual_hz(SimpleNamespace(autocal=learner)), -420.0)

    def test_a_hand_measured_correction_counts_only_once_the_matches_agree(self):
        """A user, December 2026: a hand value 2.2 kHz out refused every match on 1.10.0 and the learner never saw one."""
        nothing_yet = SimpleNamespace(estimate=lambda: None, hint=lambda: None)
        ctx = SimpleNamespace(correction_source="hand", autocal=nothing_yet)
        self.assertIsNone(pipeline.known_residual_hz(ctx))
        self.assertEqual(pipeline.known_residual_hz(ctx, trust_hand=True), 0.0, "pulses look where it says")
        match = {"confirmed": True, "matched_burst": {"residual_offset_hz": -2197.0}}
        self.assertFalse(pipeline.off_channel(match, pipeline.known_residual_hz(ctx)), "the match is kept")
        ctx.autocal = SimpleNamespace(estimate=lambda: {"residual_hz": -2197.0})
        self.assertEqual(pipeline.known_residual_hz(ctx), -2197.0)
        self.assertFalse(pipeline.off_channel(match, pipeline.known_residual_hz(ctx)), "and after the session learned")
        self.assertTrue(pipeline.off_channel({"matched_burst": {"residual_offset_hz": 1100.0}}, -2197.0),
                        "a burst 3.3 kHz from where the others sit is still refused")

    def test_a_pulse_with_two_highest_columns_is_one_pulse(self):
        """19 December 2026: 33 of 1,185 pulses were reported twice in one window, one for each top column."""
        power = np.ones((60, 80))
        power[30, 20:23] = (1000.0, 900.0, 1000.0)
        ch = SimpleNamespace(power=power, frame_s=0.00064, noise_floor=lambda: np.ones(60))
        self.assertEqual([(c[0], round(c[1] / 0.00064)) for c in pulse.candidates(ch)], [(30, 20)])
        power[30, 42:45] = (500.0, 520.0, 500.0)                  # another radio, one time slot (14 ms) later
        self.assertEqual([(c[0], round(c[1] / 0.00064)) for c in pulse.candidates(ch)], [(30, 20), (30, 42)])

    def test_a_pulse_at_the_line_between_two_windows_is_found_once(self):
        """Windows are 0.314 s long and move on by 0.25 s; each owns what starts in its first 0.25 s from 1.5 ms
        (watch.py). 1.10.2 lost every pulse starting 250.6 to 251.4 ms into a window, in both windows: the search
        can't see a pulse whose middle is in a window's first 2.9 ms, and the window before stopped at 251.5 ms."""
        ch = self.row()
        hop, span = int(0.25 * FS), int(0.314 * FS)
        for at_ms in (249.8, 250.6, 251.0, 251.4, 252.0, 255.0, 256.0, 258.0):
            iq = noise(0.6, seed=int(at_ms * 10))
            add_tone(iq, ch, at_ms / 1000, 0.0022, -2250.0, 12.0)
            seen = []
            for i, a in enumerate((0, hop)):
                part = iq[a:a + span]
                own = (0.0 if i == 0 else 0.0015, 0.2515)
                seen += [a / FS + p["start_s"] for p in pulse.find(part, grid(part), FS, CENTRE, own=own)]
            self.assertEqual(len(seen), 1, at_ms)
            self.assertAlmostEqual(seen[0], at_ms / 1000, delta=0.0005)

    def test_two_pulses_on_one_channel_in_one_window_are_two_events(self):
        """Two radios on one channel, in different time slots, pulse in the same 0.25 s. Until 1.10.3 both events
        had the ID "window-p<channel>", and a phone may take the second for the first again."""
        ch = self.row()
        iq = noise(0.314)
        add_tone(iq, ch, 0.05, 0.0022, -2250.0, 12.0)
        add_tone(iq, ch, 0.15, 0.0022, -2250.0, 12.0)
        events = []
        stats = SimpleNamespace(capture_start_mono=None)
        ctx = SimpleNamespace(stats=stats, fs=FS, centre=CENTRE / 1e6, own_s=(0.0015, 0.2515), t_start=0.0,
                              window_start_utc=0.0)
        g = grid(iq)
        before = pipeline.emit
        pipeline.emit = lambda c, e: events.append(e)
        try:
            pipeline.find_pulses(iq, g, [], ctx, 0.0, 7, 0.0)
        finally:
            pipeline.emit = before
        self.assertEqual(len(events), 2)
        self.assertEqual(len({e["event_id"] for e in events}), 2)

    def test_a_match_far_off_its_channel_is_refused(self):
        hit = {"matched_burst": {"residual_offset_hz": 3800.0}}
        self.assertTrue(pipeline.off_channel(hit, 0.0))
        self.assertFalse(pipeline.off_channel(hit, None))
        self.assertFalse(pipeline.off_channel({"matched_burst": {"residual_offset_hz": -300.0}}, 0.0))


class StandbyTests(unittest.TestCase):
    """1.11.0: an idle radio's pulses come back on the 4.08 s rhythm (288 slots); a run of them is one radio."""

    def test_pulses_on_the_rhythm_are_one_radio_and_another_place_is_another(self):
        t = standby.Tracker()
        a = t.add(60, 10.0, 20.0, -2250.0)
        self.assertIs(t.add(60, 14.0805, 22.0, -2230.0), a)
        self.assertIs(t.add(60, 22.2405, 23.0, -2240.0), a, "two periods on: one pulse skipped")
        self.assertEqual(a.pulses, 3)
        b = t.add(60, 22.2405 + 4.08 + 0.0142, 15.0, -2250.0)       # one slot off the rhythm: a second radio
        self.assertIsNot(b, a)
        self.assertEqual(t.radios(60), 1, "a single pulse off the rhythm is not yet a radio")
        self.assertIs(t.add(60, 22.2405 + 2 * 4.08 + 0.0142, 16.0, -2250.0), b)
        self.assertEqual(t.radios(60), 2, "its own rhythm heard twice: a second radio")
        self.assertIsNot(t.add(61, 26.3205, 15.0, -2250.0), a, "another channel")
        self.assertIs(t.add(60, 22.2405 + 0.001, 23.0, -2240.0), a, "the same pulse twice")
        self.assertEqual(a.pulses, 3)
        self.assertIsNot(t.add(60, 26.3205, 20.0, -1700.0), a, "a tone far from the radio's own")

    def test_a_radio_is_forgotten_after_three_missed_pulses(self):
        t = standby.Tracker()
        t.add(60, 10.0, 20.0, -2250.0)
        self.assertEqual([round(at, 2) for _, at in t.due(14.0, 14.25)], [14.08])
        t.forget(10.0 + standby.FORGET_S + 0.1)
        self.assertEqual(t.radios(60), 0)
        self.assertEqual(t.due(14.0, 30.0), [])

    def test_getting_louder_or_quieter(self):
        t = standby.Tracker()
        rows = {"rising": (10.0, 12.0, 17.0), "falling": (20.0, 16.0, 13.0), "steady": (20.0, 24.0, 21.0)}
        for i, (want, levels) in enumerate(rows.items()):
            for k, db in enumerate(levels):
                train = t.add(10 + i, 4.08 * k, db, -2250.0)
            self.assertEqual(train.trend(), want)
            self.assertEqual(t.describe(train, 8.16)["trend"], want)
        self.assertIsNone(t.add(20, 0.0, 30.0, -2250.0).trend(), "one pulse says nothing")

    def window(self, t_abs, tones, ctx=None, seed=5):
        iq = noise(0.314, seed=seed)
        for tone in tones:
            add_tone(iq, *tone)
        events = []
        ctx = ctx or SimpleNamespace(stats=SimpleNamespace(capture_start_mono=None), fs=FS, centre=CENTRE / 1e6,
                                     own_s=(0.0015, 0.2515), t_start=0.0, window_start_utc=0.0)
        before = pipeline.emit
        pipeline.emit = lambda c, e: events.append(e)
        try:
            pipeline.find_pulses(iq, grid(iq), [], ctx, 0.0, f"w{t_abs}", t_abs)
        finally:
            pipeline.emit = before
        return ctx, events

    def test_a_known_radio_is_followed_where_a_pulse_alone_is_not_found(self):
        """Once found, its next pulse is looked for at that one moment: on 119 real recordings 98 % at 0 dB and 66 %
        at -4 dB, where the search for a pulse alone finds none; at the rhythm shifted by whole slots, 1 in 10 runs."""
        ch = int(grid(noise(0.05)).tetra_ch[100])
        weak = 1.8                                                  # about 0 dB over the channel's noise
        ctx, first = self.window(0.0, [(ch, 0.1, 0.0022, -2250.0, 12.0)])
        self.assertEqual([(e["tetra_channel"], e["followed"], e["train_pulses"]) for e in first], [(ch, False, 1)])
        iq = noise(0.314, seed=7)
        add_tone(iq, ch, 0.18, 0.0022, -2250.0, weak)
        self.assertEqual(pulse.find(iq, grid(iq), FS, CENTRE), [], "too weak to be found alone")
        _, second = self.window(4.0, [(ch, 0.18, 0.0022, -2250.0, weak)], ctx, seed=7)
        self.assertEqual([(e["tetra_channel"], e["followed"], e["train"], e["train_pulses"], e["radios"])
                          for e in second], [(ch, True, first[0]["train"], 2, 1)])
        self.assertAlmostEqual(second[0]["train_s"], 4.08, delta=0.002)
        ctx, _ = self.window(0.0, [(ch, 0.1, 0.0022, -2250.0, 12.0)])
        _, off = self.window(4.0, [(ch, 0.18 + 0.0142, 0.0022, -2250.0, weak)], ctx, seed=7)
        self.assertEqual(off, [], "one slot away from the rhythm: not this radio")
        ctx, _ = self.window(0.0, [(ch, 0.1, 0.0022, -2250.0, 12.0)])
        _, nothing = self.window(4.0, [], ctx, seed=7)
        self.assertEqual(nothing, [], "nothing sent: nothing followed")

    def test_searched_beside_the_checks_the_pulses_are_the_same(self):
        """1.13.2: the search runs while the candidates are checked, so a busy window no longer leaves it without
        time. Pulses found alone and radios followed come out as they did one after the other."""
        ch = int(grid(noise(0.05)).tetra_ch[100])
        other = int(grid(noise(0.05)).tetra_ch[60])
        came = []
        for ahead in (False, True):
            ctx, _ = self.window(0.0, [(ch, 0.1, 0.0022, -2250.0, 12.0)])
            ctx.confirm_workers = 2
            ctx.correction_source = "learned"
            iq = noise(0.314, seed=7)
            add_tone(iq, ch, 0.18, 0.0022, -2250.0, 1.8)
            add_tone(iq, other, 0.05, 0.0022, -2250.0, 12.0)
            g, events = grid(iq), []
            with patch.object(pipeline, "emit", lambda c, e, events=events: events.append(e)), \
                    patch.object(pipeline, "cores", return_value=4):
                started = pipeline.pulses_ahead(iq, g, [], ctx, 4.0, time.monotonic() + 30) if ahead else None
                self.assertEqual(started is not None, ahead)
                # Found ahead, they are reported although the window's time is over by now.
                pipeline.find_pulses(iq, g, [], ctx, 0.0, "w4", 4.0, until=time.monotonic() - 1 if ahead else None,
                                     ahead=started)
            came.append([(e["tetra_channel"], e["event_id"], e["followed"], e["peak_snr_db"], e["train_pulses"])
                         for e in events])
        self.assertEqual({c for c, *_ in came[0]}, {ch, other})
        self.assertEqual(came[0], came[1])

    def test_a_small_step_of_the_learned_frequency_keeps_what_was_found(self):
        iq = noise(0.314)
        ch = int(grid(iq).tetra_ch[60])
        add_tone(iq, ch, 0.05, 0.0022, -2250.0, 12.0)
        g = grid(iq)
        for step, kept in ((20.0, True), (400.0, False)):
            ctx = SimpleNamespace(stats=SimpleNamespace(capture_start_mono=None), fs=FS, centre=CENTRE / 1e6,
                                  own_s=(0.0015, 0.2515), t_start=0.0, window_start_utc=0.0, confirm_workers=2,
                                  correction_source="learned")
            events = []
            with patch.object(pipeline, "emit", lambda c, e, events=events: events.append(e)), \
                    patch.object(pipeline, "cores", return_value=4):
                ahead = pipeline.pulses_ahead(iq, g, [], ctx, 0.0, time.monotonic() + 30)
                pipeline.find_pulses(iq, g, [], ctx, step, "w0", 0.0, until=time.monotonic() - 1, ahead=ahead)
            self.assertEqual(len(events), int(kept), step)

    def test_a_failed_look_ahead_keeps_the_other_pulses(self):
        ch, other = (int(grid(noise(0.05)).tetra_ch[r]) for r in (100, 60))
        ctx, _ = self.window(0.0, [(ch, 0.1, 0.0022, -2250.0, 12.0)])
        ctx.confirm_workers, ctx.correction_source = 2, "learned"
        iq = noise(0.314, seed=7)
        add_tone(iq, other, 0.05, 0.0022, -2250.0, 12.0)
        g, events = grid(iq), []
        with patch.object(pipeline, "emit", lambda c, e: events.append(e)), \
                patch.object(pipeline, "cores", return_value=4), \
                patch.object(pulse, "follow", side_effect=RuntimeError("a bad look")):
            ahead = pipeline.pulses_ahead(iq, g, [], ctx, 4.0, time.monotonic() + 30)
            pipeline.find_pulses(iq, g, [], ctx, 0.0, "w4", 4.0, until=time.monotonic() - 1, ahead=ahead)
        self.assertEqual([e["tetra_channel"] for e in events], [other])

    def test_a_failed_window_leaves_no_search_running(self):
        """The next window's search has to start at once, not behind the failed window's."""
        iq = noise(0.314)
        ended, started = [], threading.Event()

        def bad(*args, **kwargs):
            started.wait(10)
            raise RuntimeError("a bad window")

        def slow(*args, **kwargs):
            started.set()
            time.sleep(0.15)
            ended.append(True)
            return []
        ctx = watch.Ctx(fs=FS, centre=CENTRE / 1e6, dl=None, threshold_db=6.0, want_samples=len(iq), hop_s=0.25,
                        overlap_s=0.064, stats=watch.Stats(), events=[], confirm=True, confirm_workers=2, t_start=0.0,
                        own_s=(0.0015, 0.2515), correction_source="learned", recorder=None, notifier=None)
        with patch.object(pipeline, "cores", return_value=4), patch.object(pulse, "find", side_effect=slow), \
                patch.object(pipeline, "evaluate_candidates", side_effect=bad):
            with self.assertRaisesRegex(RuntimeError, "a bad window"):
                pipeline.process_window(iq, None, len(iq), len(iq), ctx)
        self.assertEqual(ended, [True])

    def test_the_search_beside_the_checks_needs_a_core_to_spare(self):
        iq = noise(0.314)
        g = grid(iq)

        def starts(workers=3, cores=4, hits=(), source="learned", **more):
            ctx = SimpleNamespace(stats=SimpleNamespace(), fs=FS, centre=CENTRE / 1e6, own_s=(0.0015, 0.2515),
                                  confirm_workers=workers, correction_source=source, **more)
            with patch.object(pipeline, "cores", return_value=cores):
                got = pipeline.pulses_ahead(iq, g, list(hits), ctx, 0.0, time.monotonic() - 1)
            if got is not None:
                got[1].result()
            return got is not None
        self.assertTrue(starts())
        self.assertFalse(starts(workers=1), "one thread after dropped samples: as before")
        self.assertFalse(starts(workers=4), "every core is checking candidates")
        self.assertFalse(starts(hits=[{}] * pipeline.WHOLE_BAND_CANDIDATES))
        self.assertTrue(starts(hits=[{"proposed": True}] * pipeline.WHOLE_BAND_CANDIDATES))
        self.assertFalse(starts(receiver_kind="rtlsdr2"), "the pair's own threads need the core")
        self.assertTrue(starts(receiver_kind="airspy"))
        self.assertFalse(starts(slow=object()), "the Raspberry Pi 4 mode")
        self.assertFalse(starts(source=None), "the receiver's frequency isn't known")


class OwnershipTests(unittest.TestCase):
    def test_a_proposal_counts_once_and_only_in_the_window_its_burst_starts_in(self):
        ctx = SimpleNamespace(own_s=(0.0015, 0.2515))

        def hit(start, proposed=True):
            return {"tetra_channel": 7, "proposed": proposed, "matched_burst": {"start_s": start}}
        self.assertFalse(pipeline.owned_match(hit(0.253), ctx, 0.0))     # the next window's
        self.assertTrue(pipeline.owned_match(hit(0.251, False), ctx, 0.0))
        self.assertFalse(pipeline.owned_match(hit(0.002), ctx, 0.25))    # that same burst again
        self.assertTrue(pipeline.owned_match(hit(0.060), ctx, 0.25))


class ClockLineTests(unittest.TestCase):
    def test_the_line_leaves_its_two_channels_as_quiet_as_the_rest(self):
        iq = noise()
        clean = grid(iq).noise_floor()
        t = np.arange(len(iq)) / FS
        ch = grid(iq + (3.0 * np.exp(2j * np.pi * (channelize.SPUR_LINE_HZ - CENTRE) * t)).astype(np.complex64))
        self.assertLess(10 * np.log10((ch.noise_floor() / clean).max()), 3.0)


class SecondLookTests(unittest.TestCase):
    def test_lengths_tried_for_a_burst_cut_short(self):
        fs, bb = 72_000, np.ones(2_000, np.complex64) * 0.01
        bb[800:1100] = 1.0
        tried = phy.second_look(bb, fs, [(800, 1100)])
        self.assertIn((800, 800 + int(5.8e-3 * fs)), tried)
        self.assertLessEqual(len(tried), phy.RETRY_MAX)
        self.assertEqual(phy.second_look(bb, fs, [(100, 400)]), [])

    def test_proposals_find_a_long_weak_stretch_and_stay_few(self):
        rng = np.random.default_rng(1)
        power = rng.gamma(10, 0.1, (60, 250))
        power[30, 100:106] += np.array([3.0, 3.0, 0.2, 3.0, 3.0, 3.0])
        ch = SimpleNamespace(power=power, frame_s=0.001, noise_floor=lambda: np.percentile(power, 25, axis=1))
        found = detect.proposals(ch)
        self.assertEqual(found[0][0], 30)
        self.assertLessEqual(len(found), detect.PROPOSE)

    def test_the_strongest_burst_is_always_examined(self):
        starts = [0.01 * k for k in range(1, 20)]
        hit = {"burst_intervals_s": [[s, s + 0.006] for s in starts],
               "burst_peaks_db": [30.0 if k == 10 else 10.0 for k in range(19)]}
        self.assertEqual(max(confirmation.peaks(hit).items(), key=lambda x: x[1])[0], starts[10])
        pairs = confirmation.burst_pairs(hit)
        self.assertIn(starts[10], [a for a, _ in pairs])


if __name__ == "__main__":
    unittest.main()
