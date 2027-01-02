"""Bounded asynchronous event and IQ recording.

The analysis thread never waits for disk. Events and recordings have their own
queues and, since 1.5.1, their own writer threads, so a slow card delays neither
a match reaching the phone nor the detector. Binary outcomes are recorded in
recordings.jsonl; an event referencing queued IQ is not a claim the file exists.
"""
import json
import os
from pathlib import Path
import queue
import shutil
import sys
import threading
import time

import numpy as np

from recording_switch import main, set_wanted, wanted  # noqa: F401 - python3 p0/recording.py on | off | status

MIN_FREE_BYTES = 5 * (1 << 30)
MAX_PENDING_BYTES = 256 * (1 << 20)
# With little space left (1.8.2). Below MIN_FREE_BYTES new recordings are refused at once and the per-window health
# line keeps its 200-channel table once in CHANNEL_TABLE_EVERY (every 30 s); below HEALTH_MIN_FREE_BYTES the health
# lines stop, and the heartbeat still carries the latest one. Matches, sightings and faults are always written. Each
# health line is about 38 KB, four a second: about 0.56 GB an hour, which went on after the recordings had paused and
# filled a user's SD card to 0.0 GB, so even the heartbeat could not be written (28 November 2026).
HEALTH_MIN_FREE_BYTES = 1 << 30
CHANNEL_TABLE_EVERY = 120
SPACE_CHECK_S = 10.0        # how often the events thread looks at the free space, and at the recording switch

# What off leaves out, by name: anything else is written, so a new kind of fault is never lost in silence (found in
# review, 1 January 2027: a list of what to keep had forgotten clock_step, which dates a drive's first minutes).
ONLY_WHEN_ON = {"rf_health", "host_health", "window_recording", "recording_refused"}


def kept_when_off(event):
    """Matches, idle radios, sightings and faults; not the candidates that were refused nor the measurements."""
    if not isinstance(event, dict):
        return True
    kind = event.get("event_type")
    return event.get("confirmed") is True if kind == "candidate" else kind not in ONLY_WHEN_ON


def atomic_json(path, value, durable=True):
    """Replace a complete JSON snapshot; failed writes retain the previous file."""
    path = Path(path)
    temp = path.with_name(path.name + '.tmp')
    with temp.open('w', encoding='utf-8') as fh:
        json.dump(value, fh, allow_nan=False)
        fh.flush()
        if durable:
            os.fsync(fh.fileno())
    os.replace(temp, path)
    if durable and os.name == 'posix':
        fd = os.open(path.parent, os.O_RDONLY)
        try:
            os.fsync(fd)
        finally:
            os.close(fd)


def _index_line(outcome):
    """One line of strict JSON. Metadata that JSON cannot carry is left out, never the outcome."""
    try:
        return json.dumps(outcome, allow_nan=False) + "\n"
    except (TypeError, ValueError):
        kept = {key: value for key, value in outcome.items() if key != "metadata"}
        return json.dumps({**kept, "metadata_error": "not valid JSON"}, allow_nan=False) + "\n"


SYNC_EVERY_S = 1.0          # events.jsonl, recordings.jsonl and new directory entries reach storage this often
DATA_CAPACITY = 4096        # recordings waiting to be written; MAX_PENDING_BYTES limits their size as well
BATCH_MAX_ITEMS = 512       # recordings made durable together by one sync
BATCH_MAX_BYTES = 64 << 20


def _filesystem_sync():
    """syncfs(2) on Linux, or None.

    One call makes everything written on that file system durable, with one journal commit. ext4 commits its
    journal on every fsync, and on an SD card each commit costs milliseconds to tenths of a second; two per
    recording (the file and its sidecar) is what made a busy band outrun a card (1.5.1). Elsewhere each file
    is fsynced as before.
    """
    if not sys.platform.startswith("linux"):
        return None
    try:
        import ctypes
        libc = ctypes.CDLL(None, use_errno=True)
        call = libc.syncfs
        call.argtypes, call.restype = [ctypes.c_int], ctypes.c_int
    except (OSError, AttributeError):
        return None

    def syncfs(directory):
        fd = os.open(directory, os.O_RDONLY)
        try:
            if call(fd) != 0:
                err = ctypes.get_errno()
                raise OSError(err, os.strerror(err))
        finally:
            os.close(fd)
    return syncfs


SYNCFS = _filesystem_sync()


class Recorder:
    """Two writers, so the alert path never waits for the recordings.

    events.jsonl, which the display publisher reads for matches, has its own thread: written and flushed per
    line, fsynced once a second. Recordings have the other: everything queued is written as `.tmp` files,
    made durable together (one syncfs on Linux, one fsync per file elsewhere), then renamed into place and
    recorded in recordings.jsonl. A recording is never renamed before its data is on storage, so a power cut
    leaves either the complete file or a `.tmp` that no index line names.
    """

    def __init__(self, directory, max_bytes=MAX_PENDING_BYTES, min_free=MIN_FREE_BYTES,
                 event_capacity=4096, sync=SYNCFS, health_min_free=HEALTH_MIN_FREE_BYTES, switch=None):
        self.directory = Path(directory)
        self.directory.mkdir(parents=True, exist_ok=True)
        self.events = queue.Queue(maxsize=event_capacity)
        self.data = queue.Queue(maxsize=DATA_CAPACITY)
        self.max_bytes = max_bytes
        self.min_free = min_free
        self.health_min_free = health_min_free
        self.switch = switch        # asked now and then whether to record; None: always
        self.recording = True if switch is None else bool(switch())
        self.recording_since = 0.0  # time.monotonic() when it was last turned on; 0: on since the start
        self.space = "ok"           # "ok", "low" (below min_free) or "very_low" (below health_min_free)
        self.thinned_events = 0     # health lines written without their channel table, or left out: never a fault
        self._health_lines = 0
        self.sync = sync
        self.pending_bytes = 0
        self.event_errors = self.data_errors = self.dropped_events = self.skipped_data = 0
        self.duplicate_names = 0
        self.written_events = self.written_data = 0
        self.batches = self.largest_batch = self.syncs = 0
        self.slowest_batch_s = 0.0
        self._events_unsynced = False
        self.last_error = None
        self._lock = threading.Lock()
        self._stop = threading.Event()
        self._threads = []

    def start(self):
        self._threads = [threading.Thread(target=self._events_loop, name="recording-events", daemon=True),
                         threading.Thread(target=self._data_loop, name="recording-data", daemon=True)]
        for thread in self._threads:
            thread.start()
        return self

    def event(self, event):
        # Serialize before queueing to freeze metadata against later mutation.
        try:
            if self._stop.is_set():
                self.dropped_events += 1
                return False
            if not self.recording and not kept_when_off(event):
                return True
            if self.space != "ok" and isinstance(event, dict) and event.get("event_type") == "rf_health":
                event = self._thin_health(event)
                if event is None:
                    return True
            self.events.put_nowait(json.dumps(event, allow_nan=False) + "\n")
            return True
        except (queue.Full, TypeError, ValueError):
            self.dropped_events += 1
            return False

    def _thin_health(self, event):
        """Little space left: the health line without its channel table (one in CHANNEL_TABLE_EVERY keeps it), or
        none at all when almost none is left."""
        if self.space == "very_low":
            self.thinned_events += 1
            return None
        self._health_lines += 1
        if self._health_lines % CHANNEL_TABLE_EVERY == 1:
            return event
        self.thinned_events += 1
        thin = {key: value for key, value in event.items() if key != "channels"}
        thin["channels_left_out"] = "low_disk"
        return thin

    def samples(self, name, samples, metadata):
        if Path(name).name != name or not name or name in {".", ".."}:
            raise ValueError("recording name must be a plain filename")
        if not self.recording:
            return "recording_off"
        samples = np.ascontiguousarray(samples)
        size = samples.nbytes
        if self.space != "ok":                    # the batch writer checks again before each file
            self.skipped_data += 1
            return "low_disk"
        with self._lock:
            if size > self.max_bytes - self.pending_bytes or self._stop.is_set():
                self.skipped_data += 1
                return "queue_full"
            self.pending_bytes += size
        try:
            self.data.put_nowait((name, samples, dict(metadata)))
            return "queued"
        except queue.Full:
            with self._lock:
                self.pending_bytes -= size
            self.skipped_data += 1
            return "queue_full"

    def alive(self):
        return bool(self._threads) and all(t.is_alive() for t in self._threads)

    def snapshot(self):
        return {"recording": self.recording, "pending_bytes": self.pending_bytes, "pending_events": self.events.qsize(),
                "pending_recordings": self.data.qsize(),
                "event_errors": self.event_errors, "data_errors": self.data_errors,
                "dropped_events": self.dropped_events, "skipped_data": self.skipped_data,
                "duplicate_names": self.duplicate_names,
                "written_events": self.written_events, "written_data": self.written_data,
                "batches": self.batches, "largest_batch": self.largest_batch, "syncs": self.syncs,
                "slowest_batch_s": round(self.slowest_batch_s, 3),
                "space": self.space, "thinned_events": self.thinned_events,
                "durable": "syncfs" if self.sync is not None else "fsync",
                "alive": self.alive(), "last_error": self.last_error}

    def stop(self, timeout=10):
        self._stop.set()
        deadline = time.monotonic() + timeout
        for thread in self._threads:
            thread.join(max(0.0, deadline - time.monotonic()))
        finished = not any(t.is_alive() for t in self._threads)
        return finished and self.events.empty() and self.data.empty()

    def _error(self, error, event=False):
        if event:
            self.event_errors += 1
        else:
            self.data_errors += 1
        self.last_error = f"{type(error).__name__}: {error}"[:240]

    # events.jsonl

    def _events_loop(self):
        try:
            with (self.directory / "events.jsonl").open("a", encoding="utf-8") as events:
                last_sync, last_space = time.monotonic(), None
                while not self._stop.is_set() or not self.events.empty():
                    if last_space is None or time.monotonic() - last_space >= SPACE_CHECK_S:
                        self._check_space()
                        self._check_switch()
                        last_space = time.monotonic()
                    try:
                        line = self.events.get(timeout=0.05)
                    except queue.Empty:
                        line = None
                    if line is not None:
                        self._write_event(events, line)
                        for _ in range(255):
                            try:
                                self._write_event(events, self.events.get_nowait())
                            except queue.Empty:
                                break
                        self._events_unsynced = True
                    # With syncfs the recordings thread makes events.jsonl durable too, once a second, so this
                    # thread never waits for a sync; a slow card's commit cannot hold up the next match.
                    if self.sync is None and time.monotonic() - last_sync >= SYNC_EVERY_S:
                        self._fsync(events, event=True)
                        last_sync = time.monotonic()
                self._fsync(events, event=True)
        except Exception as exc:
            self._error(exc, event=True)

    def _check_space(self):
        try:
            free = shutil.disk_usage(self.directory).free
        except OSError:
            return                                 # unknown is not full: as it was
        self.space = ("ok" if free >= self.min_free else
                      "low" if free >= self.health_min_free else "very_low")

    def _check_switch(self):
        if self.switch is None:
            return
        on = bool(self.switch())
        if on != self.recording:
            if on:
                self.recording_since = time.monotonic()     # before `recording`: marking.py reads that first
            self.recording = on
            self.event({"event_type": "recording_switch", "recording": on, "utc": time.time()})
            print(f"  recording is now {'on' if on else 'off'}", flush=True)

    def _write_event(self, events, line):
        try:
            events.write(line)
            events.flush()
            self.written_events += 1
        except OSError as exc:
            self._error(exc, event=True)
        finally:
            self.events.task_done()

    def _fsync(self, fh, event=False):
        try:
            os.fsync(fh.fileno())
        except OSError as exc:
            self._error(exc, event=event)

    # recordings

    def _data_loop(self):
        try:
            with (self.directory / "recordings.jsonl").open("a", encoding="utf-8") as index:
                last_sync, dirty = time.monotonic(), False
                while not self._stop.is_set() or not self.data.empty():
                    batch = self._take_batch()
                    if batch:
                        dirty = self._write_batch(batch, index) or dirty
                    unsynced_events = self.sync is not None and self._events_unsynced
                    if (dirty or unsynced_events) and time.monotonic() - last_sync >= SYNC_EVERY_S:
                        self._settle(index)
                        last_sync, dirty = time.monotonic(), False
                if dirty or (self.sync is not None and self._events_unsynced):
                    self._settle(index)
        except Exception as exc:
            self._error(exc, event=True)

    def _take_batch(self):
        try:
            first = self.data.get(timeout=0.05)
        except queue.Empty:
            return []
        batch, size = [first], first[1].nbytes
        while len(batch) < BATCH_MAX_ITEMS and size < BATCH_MAX_BYTES:
            try:
                item = self.data.get_nowait()
            except queue.Empty:
                break
            batch.append(item)
            size += item[1].nbytes
        return batch

    def _write_batch(self, batch, index):
        """Write a batch, make it durable, rename it into place. True when anything new needs settling."""
        started = time.monotonic()
        outcomes, staged = [], []
        try:
            try:
                free = shutil.disk_usage(self.directory).free
            except OSError as exc:
                free, problem = None, exc
            names = set()
            for name, samples, metadata in batch:
                outcome = {"name": name, "bytes": samples.nbytes, "metadata": metadata}
                outcomes.append(outcome)
                # A name given twice: the second would overwrite the first's .tmp and then fail its rename, a data
                # error that degrades the detector though the card is fine. The first recording is kept, the second
                # is refused and counted with the skipped ones (no fault), and the index says so.
                if name in names or (self.directory / name).exists():
                    outcome["state"] = "duplicate_name"
                    self.duplicate_names += 1
                    self.skipped_data += 1
                    continue
                names.add(name)
                if free is None:
                    self._fail(outcome, problem)
                    continue
                if free - samples.nbytes < self.min_free:
                    outcome["state"] = "low_disk"
                    self.skipped_data += 1
                    continue
                try:
                    self._write_tmp(name, samples, metadata, fsync=self.sync is None)
                    free -= samples.nbytes
                    staged.append(outcome)
                except Exception as exc:
                    self._fail(outcome, exc)
            if staged and self.sync is not None:
                try:
                    self.sync(self.directory)
                    self.syncs += 1
                except Exception as exc:
                    for outcome in staged:
                        self._fail(outcome, exc)
                    staged = []
            for outcome in staged:
                name = outcome["name"]
                try:
                    os.replace(self.directory / (name + ".tmp"), self.directory / name)
                    os.replace(self.directory / (name + ".json.tmp"), self.directory / (name + ".json"))
                    outcome["state"] = "written"
                    self.written_data += 1
                except Exception as exc:
                    self._fail(outcome, exc)
        finally:
            with self._lock:
                self.pending_bytes -= sum(samples.nbytes for _, samples, _ in batch)
            for _ in batch:
                self.data.task_done()
        try:
            for outcome in outcomes:
                index.write(_index_line(outcome))
            index.flush()
        except OSError as exc:
            self._error(exc, event=True)
        self.batches += 1
        self.largest_batch = max(self.largest_batch, len(batch))
        self.slowest_batch_s = max(self.slowest_batch_s, time.monotonic() - started)
        return True

    def _write_tmp(self, name, samples, metadata, fsync):
        with (self.directory / (name + ".tmp")).open("wb") as fh:
            fh.write(memoryview(samples).cast("B"))
            if fsync:
                fh.flush()
                os.fsync(fh.fileno())
        with (self.directory / (name + ".json.tmp")).open("w", encoding="utf-8") as fh:
            json.dump(metadata, fh, allow_nan=False)
            if fsync:
                fh.flush()
                os.fsync(fh.fileno())

    def _fail(self, outcome, exc):
        self._error(exc)
        outcome.update(state="error", error=self.last_error)
        for leftover in (outcome["name"] + ".tmp", outcome["name"] + ".json.tmp"):
            try:
                (self.directory / leftover).unlink(missing_ok=True)
            except OSError:
                pass

    def _settle(self, index):
        """recordings.jsonl, the renamed directory entries and, with syncfs, events.jsonl to storage. This rig
        loses power at the ignition, not through a clean shutdown: without it a recording can survive as zero
        bytes or not at all."""
        if self.sync is not None:
            try:
                self._events_unsynced = False      # cleared first: a line written during the sync waits for the next
                self.sync(self.directory)
                self.syncs += 1
                return
            except Exception as exc:
                self._events_unsynced = True       # tried again in a second
                self._error(exc)
        self._fsync(index, event=True)
        if os.name == "posix":
            try:
                fd = os.open(self.directory, os.O_RDONLY)
                try:
                    os.fsync(fd)
                finally:
                    os.close(fd)
            except OSError as exc:
                self._error(exc)


if __name__ == "__main__":
    main()
