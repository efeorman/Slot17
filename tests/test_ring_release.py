"""The ring gives back what the analysis has read while recording is off (watch.Ring.release, 1.14.0): every sample a
window or a sighting gets is still the right one, or is refused; never the zeros of memory that was given back."""
import json
import mmap
import os
from pathlib import Path
import sys
import tempfile
import threading
import time
import types
import unittest
from unittest.mock import Mock, patch

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "p0"))
import detect    # noqa: E402
import marking   # noqa: E402
import watch     # noqa: E402

PAGE = mmap.PAGESIZE // watch.BYTES_PER_SAMPLE


class Memory:
    """A system that gives memory back, on any computer: what is released reads as -1, which no sample here is."""
    def __init__(self, buf):
        self.buf, self.calls = buf, []

    def madvise(self, option, start, length):
        assert start % mmap.PAGESIZE == 0 and length % mmap.PAGESIZE == 0 and length > 0
        self.buf[start // 2:(start + length) // 2] = -1
        self.calls.append((start, length))


def ring_of(pages, extra=0):
    ring = watch.Ring(pages * PAGE + extra)
    ring.buf = np.zeros(ring.cap * 2, np.int16)
    ring._memory = Memory(ring.buf)
    return ring


def give_back(test):
    """The constant a computer without this call (Windows) doesn't have."""
    p = patch.object(mmap, "MADV_DONTNEED", getattr(mmap, "MADV_DONTNEED", 4), create=True)
    p.start()
    test.addCleanup(p.stop)


def numbered(start, count):
    """Each sample is its own absolute index, modulo a prime."""
    return np.repeat((np.arange(start, start + count) % 32749).astype(np.int16), 2)


class Release(unittest.TestCase):
    def setUp(self):
        give_back(self)

    def test_right_samples_or_a_refusal_over_many_rounds(self):
        ring = ring_of(40, extra=37)                            # not a whole number of pages
        rng = np.random.default_rng(3)
        write = read = refused = 0
        while write < 9 * ring.cap:
            n = int(rng.integers(1, 3 * PAGE))
            ring.push(numbered(write, n))
            write += n
            if rng.random() < .8:                               # the analysis now and then falls behind
                read = max(read, write - ring.cap + 4 * PAGE, write - int(rng.integers(0, 8 * PAGE)))
                ring.release(read)
            self.assertLessEqual(ring.kept_from, max(read, 0))
            at = int(rng.integers(max(0, write - ring.cap), write))
            count = int(rng.integers(0, write - at + 1))
            try:
                got = ring.extract(at, count)
            except BufferError:
                refused += 1
                self.assertLess(at, ring.kept_from)
                continue
            np.testing.assert_array_equal(got, numbered(at, count))
        self.assertGreater(refused, 20)
        self.assertGreater(len(ring._memory.calls), 50)

    def test_a_steady_analysis_gives_nearly_all_of_it_back(self):
        ring = ring_of(200)
        ring.buf[:] = 1
        for k in range(600):
            ring.push(numbered(k * PAGE, PAGE) | 1)
            ring.release((k - 3) * PAGE)
        self.assertLess(np.count_nonzero(ring.buf[::2 * PAGE] != -1), 10)

    def test_turning_recording_off_gives_it_back_in_portions(self):
        ring = ring_of(200)
        ring.push(numbered(0, 200 * PAGE))
        ring.release(200 * PAGE)
        self.assertLessEqual(sum(n for _, n in ring._memory.calls), ring.cap * watch.BYTES_PER_SAMPLE // 10)

    def test_never_near_where_the_receiver_writes(self):
        ring = ring_of(100)
        ring.push(numbered(0, 100 * PAGE))
        ring.push(numbered(100 * PAGE, 30 * PAGE))              # writes at page 30 next; 30 to 79 are left alone
        ring.release(70 * PAGE)
        self.assertEqual((ring._memory.calls, ring.kept_from), ([], 0))
        ring.release(85 * PAGE)
        self.assertEqual(ring._memory.calls, [(80 * mmap.PAGESIZE, 5 * mmap.PAGESIZE)])

    def test_released_while_a_sighting_is_copied_is_refused(self):
        ring = ring_of(40)
        ring.push(numbered(0, 20 * PAGE))
        whole = ring.buf

        class Slow:
            def __getitem__(self, part):
                out = whole[part]
                ring.buf = whole
                ring.release(4 * PAGE)
                return out
        ring.buf = Slow()
        with self.assertRaises(BufferError):
            ring.extract(0, 10 * PAGE)

    def test_the_receiver_wrote_on_while_the_analysis_waited(self):
        """The analysis had decided what to give back and then got no processor time for six seconds, in which the
        receiver filled that part again: those are new samples, and stay."""
        ring = ring_of(40)
        ring.push(numbered(0, 20 * PAGE))
        real = ring._lock

        class Late:
            def __enter__(self):
                ring._lock = real
                ring.push(numbered(20 * PAGE, 24 * PAGE))
                return real.__enter__()

            def __exit__(self, *a):
                return real.__exit__(*a)
        ring._lock = Late()
        ring.release(4 * PAGE)
        np.testing.assert_array_equal(ring.extract(40 * PAGE, 4 * PAGE), numbered(40 * PAGE, 4 * PAGE))
        self.assertEqual(ring._memory.calls, [])

    def test_a_system_that_refuses_keeps_the_ring_as_it_was(self):
        ring = ring_of(40)
        ring.push(numbered(0, 20 * PAGE))
        ring._memory = types.SimpleNamespace(madvise=Mock(side_effect=OSError("no")))
        ring.release(4 * PAGE)
        self.assertIsNone(ring._memory)
        ring.release(8 * PAGE)
        np.testing.assert_array_equal(ring.extract(10 * PAGE, PAGE), numbered(10 * PAGE, PAGE))

    # Not at the start of a drive: a system that keeps the memory works as well.
    @unittest.skipUnless(sys.platform == "linux" and os.environ.get("CI"), "the release checks on Linux only")
    def test_linux_really_gets_it_back(self):
        def used():
            with open("/proc/self/statm") as fh:
                return int(fh.read().split()[1]) * mmap.PAGESIZE / 1e6
        ring = watch.Ring(10_000_000)                           # 40 MB
        self.assertIsNotNone(ring._memory)
        before = used()
        block = numbered(0, 250_000)
        for _ in range(200):
            ring.push(block)
            ring.release(ring.write - 500_000)
        self.assertLess(used() - before, 12)
        np.testing.assert_array_equal(ring.extract(ring.write - 250_000, 250_000), block)


class Worker(unittest.TestCase):
    def setUp(self):
        give_back(self)

    def run_worker(self, recording):
        fs = 4 * 10 * PAGE
        ring = ring_of(10 * 4 * 10)
        rec = types.SimpleNamespace(recording=recording, event=lambda e: True)
        stats = watch.Stats()
        stats.fs = fs
        ctx = watch.Ctx(fs=fs, want_samples=10 * PAGE, overlap_s=2 * PAGE / fs, stats=stats, recorder=rec, verbose=False,
                        history=detect.BurstHistory(), t_start=0.0, t_start_mono=time.monotonic(), events=[])
        seen = []

        def window(iq, _ring, end, *_a, **_k):
            seen.append((end, iq))
            stats.windows += 1
        with patch.object(watch, "process_window", window), patch.object(watch, "window_maker", lambda c: lambda raw: raw), \
                patch.object(watch, "_stop", threading.Event()) as stop:
            t = threading.Thread(target=watch._analysis_worker, args=(ring, ctx), daemon=True)
            t.start()
            time.sleep(.1)
            write = 0
            for k in range(160):
                ring.push(numbered(write, 5 * PAGE))
                write += 5 * PAGE
                until = time.monotonic() + 5
                while write - (seen[-1][0] if seen else 0) > 40 * PAGE and time.monotonic() < until:
                    time.sleep(.001)
            time.sleep(.2)
            stop.set()
            t.join(5)
        self.assertEqual(stats.window_errors, 0)
        for end, raw in seen:
            np.testing.assert_array_equal(raw, numbered(end - 12 * PAGE, 12 * PAGE))
        return ring, seen

    def test_every_window_is_right_and_only_with_recording_off_it_is_given_back(self):
        ring, off = self.run_worker(False)
        self.assertGreater(ring.kept_from, 700 * PAGE)
        ring, on = self.run_worker(True)
        self.assertEqual((ring.kept_from, ring._memory.calls), (0, []))
        self.assertEqual([e for e, _ in off], [e for e, _ in on])
        self.assertGreater(len(on), 70)


class Sightings(unittest.TestCase):
    def mark(self, kept, tap):
        fs, saved = PAGE, []
        ring = ring_of(100)
        ring.push(numbered(0, 50 * PAGE))
        ring.kept_from = kept
        with tempfile.TemporaryDirectory() as tmp:
            rec = types.SimpleNamespace(recording=True, event=lambda e: True,
                                        samples=lambda name, x, meta: saved.append((x, meta)) or "queued")
            ctx = types.SimpleNamespace(recorder=rec, outdir=tmp, fs=fs, centre=382.5, events=[],
                                        stats=types.SimpleNamespace(event_errors=0, discontinuities=[]))
            marks = marking.Marks(ctx, ring)
            marks.pending = [(tap, time.monotonic() - 1, {"mark_id": "m1"}, 0, 0.0)]
            marks.poll()
        json.dumps(ctx.events[-1])
        return ctx.events[-1]["state"], saved

    def test_right_after_recording_was_turned_on(self):
        state, saved = self.mark(kept=39 * PAGE, tap=40 * PAGE)
        self.assertEqual(state, "queued")
        self.assertEqual((saved[0][1]["sample_start"], saved[0][1]["sample_stop"]), (39 * PAGE, 43 * PAGE))
        np.testing.assert_array_equal(saved[0][0], numbered(39 * PAGE, 4 * PAGE))

    def test_a_write_under_way_when_recording_goes_on_is_left_out(self):
        """Its samples came from the receiver before that moment (found in review, 1 January 2027)."""
        ring = ring_of(100)
        ring.push(numbered(0, 50 * PAGE))
        rec = types.SimpleNamespace(recording=False, recording_since=0.0, event=lambda e: True)
        with tempfile.TemporaryDirectory() as tmp:
            marks = marking.Marks(types.SimpleNamespace(recorder=rec, outdir=tmp, fs=PAGE, centre=382.5, events=[],
                                                        stats=types.SimpleNamespace(event_errors=0, discontinuities=[])), ring)
            ring._reserved_write = 51 * PAGE                    # as push leaves it while it copies
            rec.recording, rec.recording_since = True, time.monotonic()
            marks.poll()
        self.assertEqual(marks.on_from, 51 * PAGE)

    def tap(self, turned_on_s_ago, tapped_s_ago, again=False):
        """A tap through the inbox, with 50 s of samples and recording turned on some time ago, or from the start
        (None). Returns the outcome and how many seconds before the tap were saved."""
        fs, saved = PAGE, []
        ring = ring_of(100)
        with tempfile.TemporaryDirectory() as tmp:
            rec = types.SimpleNamespace(recording=turned_on_s_ago is None, recording_since=0.0,
                                        event=lambda e: True, samples=lambda name, x, meta: saved.append(meta) or "queued")
            ctx = types.SimpleNamespace(recorder=rec, outdir=tmp, fs=fs, centre=382.5, events=[],
                                        stats=types.SimpleNamespace(event_errors=0, discontinuities=[]))
            marks = marking.Marks(ctx, ring)
            at = 50 * PAGE if turned_on_s_ago is None else int((50 - turned_on_s_ago) * PAGE)
            ring.push(numbered(0, at))
            if turned_on_s_ago is not None:
                rec.recording_since, rec.recording = time.monotonic() - turned_on_s_ago, True
                marks.poll()
                marks.last_poll = 0
                ring.push(numbered(at, 50 * PAGE - at))
            Path(tmp, "marks/m1.request.json").write_text(json.dumps({"utc": time.time() - tapped_s_ago, "label": "police"}))
            marks.poll()
            ring.push(numbered(50 * PAGE, 6 * PAGE))
            if again:                                           # off and on again while it waited
                rec.recording_since = time.monotonic()
            marks.last_poll = 0
            marks.poll()
        return ctx.events[-1]["state"], [50 - tapped_s_ago - m["sample_start"] / fs for m in saved]

    def test_a_tap_before_recording_was_turned_on_saves_nothing(self):
        self.assertEqual(self.tap(turned_on_s_ago=.1, tapped_s_ago=.6), ("recording_off", []))
        self.assertEqual(self.tap(turned_on_s_ago=5, tapped_s_ago=.2, again=True), ("recording_off", []))

    def test_a_tap_just_after_saves_nothing_from_before(self):
        state, before = self.tap(turned_on_s_ago=1.5, tapped_s_ago=.2)
        self.assertEqual(state, "queued")
        self.assertAlmostEqual(before[0], 1.3, delta=.01)       # exactly from where it was turned on
        self.assertAlmostEqual(self.tap(turned_on_s_ago=30, tapped_s_ago=.2)[1][0], 3, delta=.2)
        self.assertAlmostEqual(self.tap(turned_on_s_ago=None, tapped_s_ago=.2)[1][0], 3, delta=.2)

    def test_as_before_with_recording_on(self):
        state, saved = self.mark(kept=0, tap=40 * PAGE)
        self.assertEqual((state, len(saved[0][0]) // 2), ("queued", 6 * PAGE))


if __name__ == "__main__":
    unittest.main()
