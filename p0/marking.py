"""Human observations and bounded pre/post IQ snapshots, independent of detections."""
import json
import math
from pathlib import Path
import time

from pipeline import emit


def boot_id():
    try:
        return Path("/proc/sys/kernel/random/boot_id").read_text().strip() or None
    except OSError:
        return None


BOOT_ID = boot_id()


def age_of(mark, utc):
    """How long ago the sighting was. On the monotonic clock when the writer put its reading there on this same
    boot: a UTC step between writing and reading (the Pi boots on a stale clock) made a fresh sighting look old
    and lose its recording (found in review, 24 November 2026). Else from UTC, as before."""
    mono = mark.get("mono")
    if (BOOT_ID is not None and mark.get("boot") == BOOT_ID and isinstance(mono, (int, float))
            and math.isfinite(mono)):
        return time.monotonic() - float(mono)
    return time.time() - utc


class Marks:
    def __init__(self, ctx, ring):
        self.ctx, self.ring = ctx, ring
        self.inbox = Path(ctx.outdir) / "marks"
        self.inbox.mkdir(exist_ok=True)
        self.pending = []
        self.last_poll = self.last_capture = -1e30
        self.noticed, self.on_from = self.recording_since(), 0      # the recording switch, and the first sample since
        self.unrenamed = set()      # handled, but the disk would not let them be marked as handled

    def recording_since(self):
        """When recording was last turned on (time.monotonic(); 0: on since the start), or None while it is off."""
        if not getattr(self.ctx.recorder, "recording", True):
            return None
        return getattr(self.ctx.recorder, "recording_since", 0.0)

    def poll(self):
        now = time.monotonic()
        if now - self.last_poll < .5:
            return
        self.last_poll = now
        since = self.recording_since()
        if since != self.noticed:       # nothing from before this moment is ever saved (but a start with it on)
            self.noticed, self.on_from = since, (getattr(self.ring, "reserved", self.ring.write) if since else 0)
        waiting = [p for p in sorted(self.inbox.glob("*.request.json")) if p.name not in self.unrenamed]
        for path in waiting[:16]:
            try:
                if path.stat().st_size > 8192:
                    raise ValueError("mark request exceeds 8 KiB")
                mark = json.loads(path.read_text(encoding="utf-8"))
                utc = float(mark["utc"])
                if not math.isfinite(utc):
                    raise ValueError("mark time is not a finite number")
                age = age_of(mark, utc)
                event = {"schema_version": 2, "event_type": "human_observation", "mark_id": path.stem,
                         "utc": utc, "label": str(mark.get("label", "unknown"))[:80],
                         "note": str(mark.get("note", ""))[:2000], "source": "human; not inferred from RF"}
                emit(self.ctx, event)
                tapped = time.monotonic() - age
                if since is None or tapped < since:      # decided at the tap, not 3 s later
                    emit(self.ctx, {"schema_version": 2, "event_type": "mark_recording",
                                    "mark_id": event["mark_id"], "name": None, "state": "recording_off"})
                elif 0 <= age <= 5 and now - self.last_capture >= 10 and len(self.pending) < 2:
                    pos = max(0, self.ring.write - int(age * self.ctx.fs))
                    self.pending.append((pos, now + 5, event, self.on_from, since))
                    self.last_capture = now
                else:
                    emit(self.ctx, {"event_type": "mark_recording", "mark_id": event["mark_id"],
                                    "state": "observation_only", "reason": "stale mark or capture rate limit"})
            except Exception as exc:
                emit(self.ctx, {"event_type": "mark_error", "request": path.name, "error": type(exc).__name__})
            try:
                path.replace(path.with_suffix(".processed"))
            except OSError as exc:
                self.unrenamed.add(path.name)
                emit(self.ctx, {"event_type": "mark_error", "request": path.name, "error": type(exc).__name__})
        for item in list(self.pending):
            pos, deadline, event, oldest, since = item
            if self.ring.write < pos + 3 * self.ctx.fs and now < deadline:
                continue
            self.pending.remove(item)
            if self.recording_since() != since:             # turned off since; before copying 144 MB
                emit(self.ctx, {"schema_version": 2, "event_type": "mark_recording",
                                "mark_id": event["mark_id"], "name": None, "state": "recording_off"})
                continue
            kept = max(oldest, getattr(self.ring, "kept_from", 0))
            if pos + 3 * self.ctx.fs <= kept:
                emit(self.ctx, {"schema_version": 2, "event_type": "mark_recording",
                                "mark_id": event["mark_id"], "name": None, "state": "recording_off"})
                continue
            # Fewer than 3 s before it when recording was turned on just then; `sample_start` says so.
            start, stop = max(kept, pos - 3 * self.ctx.fs), min(self.ring.write, pos + 3 * self.ctx.fs)
            try:
                samples = self.ring.extract(start, stop - start)
                name = event["mark_id"] + ".iq"
                # The ring's own samples: int16 I/Q, or the RTL pair's bytes in the Raspberry Pi 4 mode (rtl_split.py).
                described = dict(getattr(self.ctx, "ring_format", None) or
                                 {"format": "int16_iq_le", "sample_rate_hz": self.ctx.fs,
                                  "centre_hz": self.ctx.centre * 1e6})
                described.update({"sample_start": start, "sample_stop": stop,
                                  "mark": event, "dropped_sample_boundaries": list(self.ctx.stats.discontinuities),
                                  "timestamp_basis": "host request time aligned approximately to sample clock"})
                state = self.ctx.recorder.samples(name, samples, described)
            except BufferError:
                state, name = "overwritten", None
            emit(self.ctx, {"schema_version": 2, "event_type": "mark_recording",
                            "mark_id": event["mark_id"], "name": name, "state": state})

    def finish(self):
        for _, _, event, *_ in self.pending:
            emit(self.ctx, {"event_type": "mark_recording", "mark_id": event["mark_id"],
                            "state": "stopped_before_postroll"})
        self.pending.clear()
