"""One analysis window: candidates, fair short-burst confirmation and telemetry."""
from collections import deque
import contextlib
from concurrent.futures import ThreadPoolExecutor, wait as wait_for
import datetime as dt
import os
import time

import numpy as np

import confirmation
import diagnostics
import pulse
import rfhealth
import slowmode
import standby
from detect import detect
import detect as detect_mod

MAX_CONFIRM_SECONDS = 2.0
# A window with this many candidates is a whole-band interference burst: real traffic never puts
# 60 of the 193 channels over the threshold at once. Counted so the phone can show how often it happens.
WHOLE_BAND_CANDIDATES = 60
# Candidates are examined on several threads at once, one candidate per thread. The numerical work
# releases Python's lock, so on the four-core Pi 5 three threads examine 2.2 times as much in the same
# time as one, and four 2.4 times (measured on saved field windows, 13 November 2026, with identical
# decisions). After dropped samples the work goes back to one thread: reception matters more than
# checking interference faster. See DROP_HOLD_S for how long.
#
# How many: 0 means choose from this computer's cores, leaving one free for the receiver's callback
# (1 core: 1 thread, 2 cores: 1, 4 cores: 3), and never more than MAX_AUTO_WORKERS, because the gain
# flattens and more has not been measured. Set it yourself with `--check-threads N` on watch.py or
# the environment variable SLOT17_CHECK_THREADS; that is not capped.
CONFIRM_WORKERS = 0
MAX_AUTO_WORKERS = 4
MAX_WORKERS = 32
_pools = {}


def cores():
    """Cores this process may use, which can be fewer than the computer has."""
    try:
        return max(1, len(os.sched_getaffinity(0)))
    except (AttributeError, OSError):       # not on Linux
        return max(1, os.cpu_count() or 1)


def default_workers():
    """The chosen number of checking threads: the environment's, else from the core count."""
    text = os.environ.get("SLOT17_CHECK_THREADS", "").strip()
    if text.isdigit() and 0 < int(text) <= MAX_WORKERS:
        return int(text)
    return max(1, min(MAX_AUTO_WORKERS, cores() - 1))


def _pool(workers):
    if workers not in _pools:
        _pools[workers] = ThreadPoolExecutor(max_workers=workers, thread_name_prefix="confirm")
    return _pools[workers]


def records(ctx):
    """False when this computer is set not to record (recording.wanted): what is only worked out for a recording is
    then left out. True without a recorder, for the offline tools."""
    return bool(getattr(getattr(ctx, "recorder", None), "recording", True))


HEALTH_EVERY = 4            # with recording off, the measurements once a second: the heartbeat isn't written more often


def _examine(iq, ctx, h, region, deadline):
    """One region of one candidate. None when the deadline came first; an exception is returned, not raised."""
    if time.monotonic() >= deadline:
        return None
    only = {} if records(ctx) else {"features": False}
    try:
        if getattr(iq, "is_stick_pair", False):
            # The RTL pair in the Raspberry Pi 4 mode (rtl_split.py): the stick that holds the channel.
            source, fs, centre_hz = iq.source(h)
            return confirmation.confirm(source, fs, centre_hz, h, selected_index=region, **only)
        return confirmation.confirm(iq, ctx.fs, ctx.centre * 1e6, h, selected_index=region, **only)
    except Exception as exc:                # noqa: BLE001 - one bad region must cost one candidate
        return exc


# How long checking stays on one thread after the receiver dropped samples (outside the start-up
# grace of watch.STARTUP_GRACE_S, since 1.2.5). Until 14 November 2026
# that was the rest of the session. The losses seen since then all came in a session's first three
# minutes, while a 4G stick on the receiver's USB controller was starting (4, 14 and 18 buffers, then
# none), and one such drive spent its remaining 50 minutes on one thread with 57 % of its candidates
# never reached. So: one thread until this long has passed without further loss, then the chosen
# number again. Loss after that return doubles the wait, up to DROP_HOLD_MAX_S, because the threads may
# then be the cause. Until 1.12.0 a second loss meant one thread for the rest of the session: on a detector left
# on all day, two lost blocks hours apart then left more candidates unchecked until the power went off. After
# DROP_FORGET_S without loss the wait starts at DROP_HOLD_S again.
DROP_HOLD_S = 300.0
DROP_HOLD_MAX_S = 2400.0
DROP_FORGET_S = 3600.0


def confirm_workers(ctx):
    st = ctx.stats
    wanted = int(getattr(ctx, "confirm_workers", CONFIRM_WORKERS) or 0)
    wanted = min(MAX_WORKERS, wanted) if wanted > 0 else default_workers()
    # Losses in the stream's first minute (watch.STARTUP_GRACE_S) leave the threads alone: they came
    # from a 4G stick starting on the receiver's USB controller, not from the checking threads. Nor do the
    # stretches the Raspberry Pi 4 mode passes over on purpose (slowmode.py): until 1.9.14 they counted, and a Pi 4
    # that caught up every few seconds checked its candidates on one thread all drive (found in review, 6 December
    # 2026). The same rule as watch.faulty_drops.
    dropped = max(0, int(getattr(st, "dropped", 0) or 0) - int(getattr(st, "startup_dropped", 0) or 0)
                  - int(getattr(st, "speed_skipped", 0) or 0))
    if not dropped:
        return wanted
    now = time.monotonic()
    hold = getattr(st, "drop_hold_s", None) or DROP_HOLD_S
    if dropped != getattr(st, "drop_noted", 0):
        before = getattr(st, "drop_noted_mono", None)
        if before is not None and now - before >= DROP_FORGET_S:
            hold = DROP_HOLD_S
        elif getattr(st, "threads_resumed", False):
            hold = min(DROP_HOLD_MAX_S, 2 * hold)
            if wanted > 1 and getattr(ctx, "verbose", False):
                print("  samples dropped again after the checking threads came back: "
                      f"one thread until {hold / 60:.0f} minutes pass without loss", flush=True)
        st.drop_noted, st.drop_noted_mono = dropped, now
        st.drop_hold_s, st.threads_resumed = hold, False
    noted = getattr(st, "drop_noted_mono", None)
    if noted is None or now - noted < hold:
        return 1
    if not getattr(st, "threads_resumed", False):
        st.threads_resumed = True
        if wanted > 1 and getattr(ctx, "verbose", False):
            print(f"  no samples dropped for {hold:.0f} s: checking candidates on {wanted} thread(s) again",
                  flush=True)
    return wanted
# Confirmation may use at most this share of a window's own length, so the per-second budget
# does not grow when windows get shorter (3 s windows: 2.0 s, exactly as before).
CONFIRM_SHARE = 2.0 / 3.0

# A channel recognised this recently is checked first, flagged as a broadband impulse or not: a radio
# that just transmitted is the likeliest to transmit again, and its next burst is the one most worth
# not missing.
#
# Candidates flagged as a broadband impulse are otherwise checked last, within the window's own
# budget only. Letting them be checked after the budget ("catch-up", 1.2.2 and 1.2.3, 15 November
# 2026) was removed before it ran on a drive: on the ten interference windows saved that day,
# checking every candidate with no time limit recognised nothing more, and it delayed the windows
# after an impulse by up to 2 s.
RECENT_MATCH_S = 60.0


RTL_CLIPPING_SHARE = 1e-3         # an RTL stick with this share of its 8-bit samples at 0 or 255 is clipping


def receiver_overload(sig, receiver_status):
    """Add the receiver's own word on overload where the int16 stream can't show it (found in review, 26 November
    2026): an RTL stick's 8-bit converter clipping (the join scales both halves well below the int16 rails), or the
    RSP's overload event. Marks the window saturating, as a stream near its rails does."""
    if receiver_status is None or sig.get("saturating") or sig.get("glitch_block"):
        return
    try:
        st = receiver_status() or {}
    except Exception:                        # noqa: BLE001 - a status that can't be read changes nothing
        return
    clipping = max(float(st.get("saturation_a") or 0), float(st.get("saturation_b") or 0))
    if st.get("overload_now") or clipping >= RTL_CLIPPING_SHARE:
        sig["saturating"] = True
        sig["saturation_source"] = "receiver"


def emit(ctx, event):
    writer = getattr(ctx, "recorder", None)
    if writer is not None:
        if not writer.event(event):
            ctx.stats.event_errors += 1
    elif getattr(ctx, "ev_fh", None) is not None:  # offline compatibility only
        try:
            import json
            ctx.ev_fh.write(json.dumps(event, allow_nan=False) + "\n")
            ctx.ev_fh.flush()
        except Exception:
            ctx.stats.event_errors += 1
    if not isinstance(ctx.events, deque):
        ctx.events = deque(ctx.events, maxlen=256)
    ctx.events.append(event)


# In a crowded window the time runs out inside the first round, and the round went by each channel's highest point: a
# click a millisecond long came before a clear burst. So in a large round the bursts that have a burst's length and
# stand out over both neighbouring channels (the middle of the difference over the burst) go first. The round's first
# KEEP_FIRST keep their places: they are the strongest, or on a channel with a recent match (found in review).
CROWDED = 12
KEEP_FIRST = 6
STANDS_OUT_DB = 3.0


def stands_out(h, region, ch, floors):
    """True when this burst is over both neighbouring channels, each measured from its own quiet level."""
    row = ch.row_for(h["tetra_channel"])
    a, b = confirmation.burst_pairs(h)[region]
    if row is None or not 0.004 <= b - a <= 0.0165:
        return False
    first = max(0, int(round(a / ch.frame_s)))
    last = max(first + 1, int(round(b / ch.frame_s)))
    rows = [r for r in (row, row - 1, row + 1) if 0 <= r < len(floors)]
    own, *beside = (np.maximum(ch.power[r, first:last] / max(float(floors[r]), 1e-30), 1e-12) for r in rows)
    return own.size > 0 and float(np.median(own / np.maximum.reduce(beside))) > 10 ** (STANDS_OUT_DB / 10)


def hits_floor(ch):
    try:
        return ch.noise_floor()
    except Exception:                       # noqa: BLE001
        return None


def clear_first(batch, ch, floors):
    """The round with the clear bursts first; proposals keep their places."""
    try:
        places = [i for i, item in enumerate(batch) if not item[0].get("proposed")][KEEP_FIRST:]
        clear = {i: stands_out(batch[i][0], batch[i][3], ch, floors) for i in places}
        out = list(batch)
        for i, j in zip(places, sorted(places, key=lambda i: not clear[i])):
            out[i] = batch[j]
        return out
    except Exception:                       # noqa: BLE001 - an order is an extra, never worth a window
        return batch


def evaluate_candidates(iq, hits, ctx, deadline, window, on_final=None, ch=None, floors=None):
    """Give each candidate one region before spending more time on any one.

    A sampled rejection is not evidence that unexamined regions contain no TETRA.
    Record coverage explicitly. Confirmed candidates need no further regions.

    `on_final(hit, recording)` is called the moment a candidate is recognised, so its event can be
    written before the window's other candidates are checked (14 November 2026: in a busy window a
    match waited up to the whole checking time for unrelated candidates). Every other candidate is
    finished at the end, as before.
    """
    state = {}
    st = ctx.stats
    matched = set()                 # a proposal on a channel that has its match already adds nothing
    for h in hits:
        regions = confirmation.intervals(h, ctx.fs, len(iq))
        # Regions away from a broadband moment come first within a flagged candidate.
        shared = set(h.get("coincident_burst_starts_s") or ()) if h.get("coincident_channels") else set()
        starts = [a for a, _ in confirmation.burst_pairs(h)]
        level = confirmation.peaks(h)
        order = sorted(range(len(regions)), key=lambda i: (starts[i] in shared, -level.get(starts[i], 0.0)))
        clean = sum(starts[i] not in shared for i in order)
        state[id(h)] = {"parts": [], "available": len(regions), "reports": [], "order": order, "clean": clean}
        # An envelope longer than four slots yields no region at all. That is a
        # different fact from "the deadline arrived first", and neither one is a
        # completed inspection; say which, so `null` is never read as a rejection.
        reason = ("no burst region within four slots" if not regions
                  else "broadband impulse: deprioritised; window processing deadline"
                  if h.get("coincident_channels")
                  else "window processing deadline")
        h.update(confirmed=None, confirm={"skipped": reason})
    if getattr(ctx, "confirm", True):
        # Three passes. A hit flagged as a broadband impulse gets budget only after
        # every other candidate has had its regions. impulse.py says this budget
        # must not be spent on interference first, and detect.py's comment says
        # watch.py can refuse it - but nothing acted on the flag, so during an
        # in-car noise storm the 2 s was spread over ~180 noise channels and
        # genuine bursts went unexamined (2026-09-09: coverage fell to 33 %, and
        # 70 % of candidates carried the flag).
        #
        # Within the flagged hits, bursts at a moment of their own go before the
        # bursts inside the broadband moment (11 November 2026): on 3 and 4 November
        # 680 of 2002 and 362 of 4636 unchecked candidates held such a burst, and it
        # waited behind about 180 channels' worth of the impulse itself.
        #
        # Deliberately a priority and NOT a rejection. Uplink bursts are
        # slot-synchronised to the network, so several real radios on separated
        # channels can legitimately key up in the same instant and trip the
        # coincidence test - test_coincident_channels_are_not_hard_rejected
        # exists for exactly that case. Leftover budget still inspects them.
        workers = confirm_workers(ctx)
        st.confirm_workers = workers
        # 1.13.2: what lay behind a click (detect.behind_a_click) is looked at only after every ordinary burst that has a
        # moment of its own, and its own shared moments after everything: with a short time limit, extra looks in between
        # pushed out bursts that were found before (found in review).
        for behind, tier in ((False, 0), (False, 1), (True, 0), (False, 2), (True, 2)):
            for step in range(confirmation.MAX_BURSTS):
                # One round: at most one region of each candidate that is due. The candidates of a
                # round are independent of each other, so they can be examined at the same time; the
                # order of the rounds, which is the priority, stays exactly as it was.
                batch = []
                for h in hits:
                    if bool(h.get("behind_click")) is not behind:
                        continue
                    row = state[id(h)]
                    flagged = bool(h.get("coincident_channels"))
                    if flagged is not (tier > 0):
                        continue
                    position = step + (row['clean'] if tier == 2 else 0)
                    limit = row['clean'] if tier == 1 else row['available']
                    if h.get("confirmed") or row.get("error") or position >= limit:
                        continue
                    if h.get("proposed") and h["tetra_channel"] in matched:
                        continue
                    batch.append((h, row, position, row['order'][position]))
                if not batch or time.monotonic() >= deadline:
                    continue
                if tier == 0 and not behind and len(batch) > CROWDED and ch is not None and floors is not None:
                    batch = clear_first(batch, ch, floors)
                if workers == 1 or len(batch) == 1:
                    results = [_examine(iq, ctx, h, region, deadline) for h, _, _, region in batch]
                else:
                    results = list(_pool(workers).map(lambda item: _examine(iq, ctx, item[0], item[3], deadline), batch))
                for (h, row, position, _), result in zip(batch, results):
                    if result is None:
                        continue                # the deadline came before this one was started
                    if not behind:
                        ctx.last_confirmed_attempt[h['tetra_channel']] = window
                    st.confirm_attempts += 1
                    if isinstance(result, Exception):
                        h.update(confirmed=None, confirm={"error": f"{type(result).__name__}: {result}"[:200]})
                        row['error'] = True
                        st.confirm_errors += 1
                        continue
                    if h.get("confirmed"):
                        if h["tetra_channel"] in matched:
                            h["confirmed"] = False
                        matched.add(h["tetra_channel"])
                    row['parts'].append(result)
                    row['reports'].append(h['confirm'])
                    row['clean_tested'] = row.get('clean_tested', 0) + (position < row['clean'])
                    for report in h['confirm'].get('phy', []):
                        st.nub_training_matches += report.get('nub_training_matches', 0)
                        st.nub_tail_rejections += report.get('nub_tail_rejections', 0)
                    if h.get('confirmed') and on_final is not None and not row.get('final'):
                        row['final'] = True
                        on_final(h, _finish_candidate(h, row, ctx))
    recordings = {}
    for h in hits:
        row = state[id(h)]
        if row.get('final'):
            continue
        recording = _finish_candidate(h, row, ctx)
        if recording is not None:
            recordings[id(h)] = recording
    return recordings


def _finish_candidate(h, row, ctx):
    """Coverage, counters and the narrowband recording of one candidate. Returns (samples, metadata) or None."""
    st = ctx.stats
    parts = row['parts']
    tested = len(parts)
    # `complete` claims the decision was finished. Zero regions tested out of
    # zero available is not a finished decision, so it must not satisfy it.
    h['confirmation_coverage'] = {"regions_tested": tested, "regions_available": row['available'],
                                  "complete": bool(h.get('confirmed'))
                                  or (row['available'] > 0 and tested == row['available'])}
    # The count that matters: a burst at a moment of its own that nobody looked at. The
    # rest of `unchecked` is the broadband moment itself, seen on about 180 channels.
    if h.get('proposed') and not h.get('confirmed'):
        return None
    if (row['clean'] and not row.get('clean_tested') and not h.get('confirmed')
            and not row.get('error') and getattr(ctx, 'confirm', True)):
        st.unchecked_own_burst = getattr(st, 'unchecked_own_burst', 0) + 1
        h['confirmation_coverage']['own_burst_unchecked'] = True
    if not parts:
        st.unchecked += 1
        if not row['available']:
            st.unconfirmable += 1
        if not getattr(ctx, 'confirm', True):
            h['confirm'] = {"skipped": "confirmation disabled"}
        return None
    if not h['confirmation_coverage']['complete']:
        st.partial_confirmations += 1
    metadata = dict(parts[0][1])
    metadata['segments'] = []
    offset = 0
    for samples, meta in parts:
        metadata['segments'].extend({**seg, 'offset': seg['offset'] + offset} for seg in meta['segments'])
        offset += len(samples)
    metadata['confirmation_coverage'] = h['confirmation_coverage']
    if not row.get('error'):
        h['confirm'] = {"method": "short-burst-phy-v2", "accepted": bool(h.get('confirmed')),
                        "seconds": round(sum(r['seconds'] for r in row['reports']), 4),
                        "segments": len(metadata['segments']),
                        "phy": [e for r in row['reports'] for e in r['phy']]}
    return (parts[0][0] if len(parts) == 1 else np.concatenate([part[0] for part in parts])), metadata


# After a recognised burst or pulse the receiver is not deaf, however low its input: at a place without interference the
# input of a good antenna is as low as that of an open socket. A user parked indoors got "receiver hears nothing" seven
# times in half an hour, each within 9 s of a recognised radio (31 December 2026). With the minute of
# watch.QUIET_INPUT_SECONDS the warning comes ten minutes after the last one at the earliest.
HEARD_S = 540.0


def count_quiet(st, suspect, now_s):
    """Count the run of windows with an input as low as without an antenna.

    None means the check could not be made (unknown gain, corrupt block): neither a fault nor an all-clear.
    getattr(): offline callers and tests hand in their own stats objects.
    """
    heard = getattr(st, "heard_s", None)
    if suspect is False or (suspect is True and heard is not None and now_s - heard <= HEARD_S):
        st.quiet_windows = 0
    elif suspect is True:
        st.quiet_windows = getattr(st, "quiet_windows", 0) + 1
        st.quiet_windows_max = max(getattr(st, "quiet_windows_max", 0), st.quiet_windows)


def process_window(iq, ring, read_end, w_now, ctx, t_abs_s=0.0):
    began = time.monotonic()
    fs = ctx.fs
    st = ctx.stats
    st.windows_started += 1
    window = st.windows_started
    sample_start = read_end - len(iq)
    utc_start = getattr(ctx, "window_start_utc", ctx.t_start + t_abs_s)
    window_id = f"w{window:08d}"
    st.stage = "channelisation"
    pair = getattr(iq, "is_stick_pair", False)     # the RTL pair in the Raspberry Pi 4 mode: rtl_split.Window
    sig = diagnostics.signal_health(iq.health(32) if pair else iq[::32], fs / 32, gain=getattr(ctx, "gain", None))
    receiver_overload(sig, getattr(ctx, "receiver_status", None))
    if sig["glitch_block"]:
        st.glitches += 1
        raise ValueError("corrupt IQ block")
    count_quiet(st, sig.get("antenna_suspect"), t_abs_s)
    if pair:
        # 1.9.14: each stick's own grid, straight from its bytes, as one grid of the band (rtl_split.py).
        ch = iq.grid()
    elif getattr(ctx, "slow", None):
        # The Raspberry Pi 4 mode (slowmode.py, 1.9.7): the same grid bit for bit, a few frames at a time.
        ch = slowmode.channelise(iq, float(fs), ctx.centre * 1e6)
    else:
        ch = slowmode.channelise(iq, float(fs), ctx.centre * 1e6, fine=True)     # 1.14.0: here too
    # Energy candidates may contain ONE burst. Only physical-layer recognition
    # can promote these to an alert; frame repetition is supporting metadata.
    hits = detect(ch, threshold_db=ctx.threshold_db, downlink_channels=ctx.dl,
                  require_periodic=False, history=getattr(ctx, "history", None), t_abs_s=t_abs_s,
                  own=getattr(ctx, "own_s", None),
                  propose=not (pair or getattr(ctx, "slow", None)))    # a Raspberry Pi 4 needs the time itself
    if getattr(ctx, "history", None) is not None:
        ctx.history.prune(t_abs_s + ch.duration_s)
    if sum(not h.get("proposed") for h in hits) >= WHOLE_BAND_CANDIDATES:
        st.whole_band_windows = getattr(st, "whole_band_windows", 0) + 1
    channel_seconds = time.monotonic() - began
    writer = getattr(ctx, "recorder", None)
    if not hasattr(ctx, "last_confirmed_attempt"):
        ctx.last_confirmed_attempt = {}
    if not hasattr(ctx, "last_match_s"):
        ctx.last_match_s = {}

    def recent(h):
        return t_abs_s - ctx.last_match_s.get(h["tetra_channel"], -1e30) <= RECENT_MATCH_S
    hits.sort(key=lambda h: (not recent(h), bool(h.get("proposed")) + 2 * bool(h.get("in_wide_blocks")),
                            ctx.last_confirmed_attempt.get(h["tetra_channel"], -1),
                            bool(h.get("coincident_channels")), -h["peak_snr_db"]))
    # Real time is set by how far each window moves on, not by its length: overlapping windows
    # hold more samples than they add.
    span = getattr(ctx, "hop_s", None) or len(iq) / fs
    deadline = min(began + span * 0.9,
                   time.monotonic() + min(MAX_CONFIRM_SECONDS, CONFIRM_SHARE * span))
    st.stage = "confirmation"
    floors_cache = []

    def floors():
        if not floors_cache:
            try:
                floors_cache.append(ch.noise_floor())
            except Exception:
                # Optional attribution must not discard an already-confirmed window.
                floors_cache.append(None)
        return floors_cache[0]

    residual_hz = known_residual_hz(ctx)

    # A window can hold two candidates on one channel: the energy search's and a burst the second look proposes
    # (1.10.0). Each gets its own event id, and so its own recording; the first keeps the plain one. Until 1.13.0
    # both were wNNNNNNNN-chNN: the second recording overwrote the first, or failed its rename and counted as a
    # recording data error, which made the detector report itself degraded.
    taken = set()

    def finish(h, recording):
        if h.get('confirmed') and off_channel(h, residual_hz):
            h['confirmed'], h['off_channel'] = False, True
        if h.get('confirmed') and not owned_match(h, ctx, t_abs_s):
            h['confirmed'] = False
        if h.get('proposed') and not h.get('confirmed'):
            return
        if h.get('confirmed'):
            ctx.last_match_s[h['tetra_channel']] = t_abs_s
        _finish_event(h, recording, ch, floors() if h.get('confirmed') else None, ctx, writer,
                      window_id, sample_start, utc_start, t_abs_s, taken)

    early = set()

    def on_final(h, recording):
        early.add(id(h))
        finish(h, recording)

    try:
        ahead = pulses_ahead(iq, ch, hits, ctx, t_abs_s, until=began + span * 0.9)
    except Exception as exc:                  # noqa: BLE001 - an extra must never cost a window its matches
        ahead = None
        st.telemetry_errors += 1
        st.last_telemetry_error = f'pulse: {type(exc).__name__}: {exc}'[:240]
    try:
        recordings = evaluate_candidates(iq, hits, ctx, deadline, window, on_final=on_final, ch=ch,
                                         floors=hits_floor(ch) if len(hits) > CROWDED else None)
        # A proposal that wasn't recognised is no candidate: it isn't counted, recorded or kept.
        hits = [h for h in hits if h.get("confirmed") or not h.get("proposed")]
        for h in hits:
            if id(h) not in early:
                finish(h, recordings.get(id(h)))
    except BaseException:
        # The window is lost, but its pulse search may still run: the next window must not wait behind it.
        if ahead is not None and not ahead[1].cancel():
            wait_for([ahead[1]])
        raise

    try:
        find_pulses(iq, ch, hits, ctx, known_residual_hz(ctx, trust_hand=True), window_id, t_abs_s,
                    until=began + span * 0.9, ahead=ahead)
    except Exception as exc:                  # noqa: BLE001 - an extra must never cost a window its matches
        st.telemetry_errors += 1
        st.last_telemetry_error = f'pulse: {type(exc).__name__}: {exc}'[:240]

    # One shared full-band window for every candidate not reached in time. This
    # closes the old late-hit snippet loss without repeating a 144 MB write.
    if writer and records(ctx) and getattr(ctx, "save_snippets", False) and any(h.get("confirmed") is None or not h["confirmation_coverage"]["complete"] for h in hits):
        raw_allowed = time.monotonic() - getattr(ctx, "last_backlog_recording", -1e30) >= 30
        if not raw_allowed:
            emit(ctx, {"schema_version": 2, "event_type": "window_recording", "window_id": window_id,
                       "state": "rate_limited", "reason": "backlog IQ capped at one window per 30 seconds"})
        else:
            ctx.last_backlog_recording = time.monotonic()
        wide = None
        if raw_allowed and pair:
            wide = iq.raw                       # the window's ring frames as they are (rtl_split.FORMAT)
        elif raw_allowed and getattr(iq, "raw", None) is not None:
            wide = iq.raw                       # the window's own int16 samples (iqwindow.py)
        elif raw_allowed:
            wide = np.empty(len(iq) * 2, dtype="<i2")
            wide[0::2] = np.clip(iq.real, -32768, 32767).astype(np.int16)
            wide[1::2] = np.clip(iq.imag, -32768, 32767).astype(np.int16)
        if raw_allowed:
            name = window_id + ".iq"
            emit(ctx, {"schema_version": 2, "event_type": "window_recording", "window_id": window_id,
                       "name": name, "state": "requested"})
            described = dict(getattr(ctx, "ring_format", None) or
                             (iq.layout.recording() if pair else
                              {"format": "int16_iq_le", "sample_rate_hz": fs, "centre_hz": ctx.centre * 1e6}))
            described.update(window_id=window_id, sample_start=sample_start, utc_start=utc_start)
            state = writer.samples(name, wide, described)
            emit(ctx, {"schema_version": 2, "event_type": "window_recording", "window_id": window_id,
                       "name": name, "state": state})

    # Reuse the existing channelisation AFTER confirmation, so diagnostics
    # cannot consume its deadline. A telemetry error must not discard RF work.
    telemetry_start = time.monotonic()
    try:
        if not hasattr(ctx, 'rf_monitor'):
            ctx.rf_monitor = rfhealth.Monitor()
        if records(ctx) or window % HEALTH_EVERY == 1 or any(h.get('confirmed') for h in hits):
            reading = ctx.rf_monitor.update(ch, sig, hits, window_id=window_id, utc_start=utc_start,
                                            gain=getattr(ctx, 'gain', None), threshold_db=ctx.threshold_db,
                                            processing_seconds=telemetry_start-began,
                                            channel_seconds=channel_seconds)
            emit(ctx, reading)
            ctx.rf_health = rfhealth.compact(reading)
        st.last_telemetry_error = None
    except Exception as exc:
        st.telemetry_errors += 1
        st.last_telemetry_error = f'{type(exc).__name__}: {exc}'[:240]
        emit(ctx, {'schema_version': 1, 'event_type': 'telemetry_error',
                   'window_id': window_id, 'error': st.last_telemetry_error})
    st.last_telemetry_seconds = time.monotonic()-telemetry_start
    st.windows += 1  # completion, including confirmation and event submission
    st.last_success_utc = time.time()
    st.last_success_mono = time.monotonic()
    st.last_window_seconds = st.last_success_mono - began
    st.max_window_seconds = max(st.max_window_seconds, st.last_window_seconds)
    st.last_channel_seconds = channel_seconds
    st.last_sample_end = read_end
    st.stage = "waiting"



# With the receiver's frequency known, a real burst sits within a few hundred Hz of its channel; a "match" further out
# than this is a mirror image or chance (2 of 18,891 on our drives, both about 3.2 kHz out).
OFF_CHANNEL_HZ = 1500.0


def owned_match(h, ctx, t_abs_s):
    """False for a proposal whose burst belongs to a neighbouring window, or was counted already: the windows
    overlap, and a proposal's own interval says too little about where its burst really starts."""
    channel, at = h["tetra_channel"], (h.get("matched_burst") or {}).get("start_s")
    if at is None:
        return not h.get("proposed")
    seen = ctx.__dict__.setdefault("last_match_start_s", {})
    if h.get("proposed"):
        own = getattr(ctx, "own_s", None)
        if own is not None and not own[0] <= at < own[1]:
            return False
        if abs(t_abs_s + at - seen.get(channel, -1e30)) < 0.005:
            return False
    seen[channel] = t_abs_s + at
    return True


def known_residual_hz(ctx, trust_hand=False):
    """How far signals still sit from where the session's correction puts them, or None while the receiver's
    frequency isn't known: no correction learned yet, and too few matches this session to tell.

    Only a correction this receiver's own matches taught an earlier session counts as known from the start. One
    measured by hand (calibration.local.json, written by the setup before 1.9.2) counts for refusing a match only
    once this session's matches agree with it; the pulse search may look where it says (`trust_hand`), since a wrong
    place there costs only pulses until the matches tell. Until 1.13.0 a hand value counted at once: a user's
    measurement 2.2 kHz out (three readings of 9.9, 18.7 and -11.2 ppm) made the off-channel rule refuse every match
    for three days on 1.10.0, with 0 pulses, and the learner, which only sees accepted matches, could never put it
    right."""
    learner = getattr(ctx, "autocal", None)
    estimate = learner.estimate() if learner is not None else None
    if estimate is not None:
        return float(estimate["residual_hz"])
    source = getattr(ctx, "correction_source", None)
    if source == "learned":
        return 0.0
    if not trust_hand:
        return None
    # For the pulses only: what the last three moments with bursts agree on, else a hand measurement (autocal.hint).
    hint = learner.hint() if learner is not None else None
    return float(hint) if hint is not None else 0.0 if source == "hand" else None


def off_channel(h, residual_hz):
    """True for a match whose carrier is too far from its channel to be a radio on it."""
    at = (h.get("matched_burst") or {}).get("residual_offset_hz")
    return (residual_hz is not None and isinstance(at, (int, float)) and not isinstance(at, bool)
            and abs(at - residual_hz) > OFF_CHANNEL_HZ)


SAME_RESIDUAL_HZ = 50.0         # a tenth or less of what a pulse's tone may be off (pulse.TONE_TOL_HZ)


def _tracker(ctx):
    if getattr(ctx, "standby", None) is None:
        ctx.standby = standby.Tracker()
    return ctx.standby


def _pulse_stretch(iq, ctx):
    """The part of the window whose pulses are this window's, in seconds from its start."""
    own = getattr(ctx, "own_s", None)
    if own is None:
        return 0.0, len(iq) / ctx.fs
    return own[0] + pulse.OWN_LATER_S if own[0] > 0 else own[0], own[1] + pulse.OWN_LATER_S


def pulses_ahead(iq, ch, hits, ctx, t_abs_s, until):
    """Start the measuring for find_pulses beside the candidate checks (1.13.2), or return None.

    Pulses used to be looked for in what the checks left of a window, and in a busy one that is nothing: most of its
    pulses were missed. While the checking threads work, the window's own thread only waits, so a processor core is
    free (the threads are one fewer than the cores). The search runs there, within the window's own time, and
    only reads the window. On a Raspberry Pi 5, in busy windows of our drives, it found 164 pulses where 17 were
    found before, with the same matches in the same time. What it found is reported after the matches, as before, by
    find_pulses. Not without a core over, on one checking thread (samples were dropped), in the
    Raspberry Pi 4 mode, nor for an RTL-SDR pair, joined or not: its reading and joining take threads of their own."""
    workers = confirm_workers(ctx)
    residual_hz = known_residual_hz(ctx, trust_hand=True)
    if (not getattr(ctx, "confirm", True) or workers < 2 or workers >= cores() or getattr(ctx, "slow", None)
            or getattr(iq, "is_stick_pair", False) or getattr(ctx, "receiver_kind", None) == "rtlsdr2" or residual_hz is None or sum(not h.get("proposed") for h in hits) >= WHOLE_BAND_CANDIDATES):
        return None
    tracker = _tracker(ctx)
    tracker.forget(t_abs_s)
    owned, reach = _pulse_stretch(iq, ctx), pulse.FOLLOW_TIME_S
    due = [(t.channel, at, t.tone_hz) for t, at in tracker.due(t_abs_s + owned[0] - reach, t_abs_s + owned[1] + reach)]

    fs, centre_hz, own = ctx.fs, ctx.centre * 1e6, getattr(ctx, "own_s", None)      # this window's, not a later one's

    def search():
        found = pulse.find(iq, ch, fs, centre_hz, residual_hz, own=own, until=until)
        followed = {}
        for channel, at, tone_hz in due:
            if time.monotonic() >= until:
                break
            # A look that fails is left to find_pulses, which looks again and reports it; the pulses found stay.
            with contextlib.suppress(Exception):
                followed[channel, at, tone_hz] = pulse.follow(iq, ch, fs, centre_hz, channel, at - t_abs_s, tone_hz,
                                                              residual_hz)
        return found, followed
    if "pulses" not in _pools:
        _pools["pulses"] = ThreadPoolExecutor(max_workers=1, thread_name_prefix="pulses")
    return residual_hz, _pools["pulses"].submit(search)


def find_pulses(iq, ch, hits, ctx, residual_hz, window_id, t_abs_s, until=None, ahead=None):
    """The window's linearisation pulses (pulse.py), each as its own event. Never a match: not counted as one,
    not alerted on, not used for the frequency correction. No candidate is examined after `until`: the window's
    own time is over then, and a pulse comes again four seconds later. `ahead` is what pulses_ahead started."""
    found, followed = None, {}
    if ahead is not None:
        measured_at, search = ahead
        result = search.result()                    # always waited for: it reads this window's samples
        # Each match moves the learned frequency a little: only a real step makes the search start again.
        if residual_hz is not None and abs(measured_at - residual_hz) <= SAME_RESIDUAL_HZ:
            found, followed = result
    if residual_hz is None or len(hits) >= WHOLE_BAND_CANDIDATES:
        return
    st = ctx.stats
    matched = {h["tetra_channel"] for h in hits if h.get("confirmed")}
    anchor = getattr(st, "capture_start_mono", None)
    utc_start = getattr(ctx, "window_start_utc", ctx.t_start + t_abs_s)
    tracker = _tracker(ctx)
    tracker.forget(t_abs_s)
    own = getattr(ctx, "own_s", None)

    def report(p):
        st.pulses = getattr(st, "pulses", 0) + 1
        st.heard_s = t_abs_s
        if p.get("followed"):
            st.pulses_followed = getattr(st, "pulses_followed", 0) + 1
        stamp = utc_start + p["start_s"]
        middle = p.get("middle_s", (p["start_s"] + p["stop_s"]) / 2)
        train = tracker.add(p["tetra_channel"], t_abs_s + middle, p["level_db"], p["tone_hz"], p.get("followed"))
        emit(ctx, {"schema_version": 1, "event_type": "pulse", "window_id": window_id,
                   "event_id": f"{window_id}-p{p['tetra_channel']}-{round(p['start_s'] * 1e4)}",
                   "tetra_channel": p["tetra_channel"],
                   "frequency_hz": p["frequency_hz"], "peak_snr_db": p["level_db"], "strength_reliable": True,
                   "width_ms": p["width_ms"], "tone_hz": p["tone_hz"], "purity": p["purity"],
                   "tone_db": p.get("tone_db"), "followed": bool(p.get("followed")),
                   **tracker.describe(train, t_abs_s + middle),
                   "utc": dt.datetime.fromtimestamp(stamp, dt.timezone.utc).isoformat(timespec="milliseconds"),
                   "elapsed_s": round(t_abs_s + p["start_s"], 4),
                   "burst_mono": anchor + t_abs_s + p["start_s"] if anchor is not None else None})

    if found is None:
        found = pulse.find(iq, ch, ctx.fs, ctx.centre * 1e6, residual_hz, own=own, until=until)
    for p in found:
        if p["tetra_channel"] not in matched:
            report(p)
    # The radios already known: each one's next pulse, where the rhythm puts it, if this window owns that moment.
    # Looked for on both sides of the line between two windows; the measured middle decides which one reports it.
    owned = _pulse_stretch(iq, ctx)
    reach = pulse.FOLLOW_TIME_S
    for train, at in tracker.due(t_abs_s + owned[0] - reach, t_abs_s + owned[1] + reach):
        if train.channel in matched:
            continue
        looked = (train.channel, at, train.tone_hz)
        if looked in followed:
            p = followed[looked]
        elif until is not None and time.monotonic() >= until:
            break
        else:
            p = pulse.follow(iq, ch, ctx.fs, ctx.centre * 1e6, train.channel, at - t_abs_s, train.tone_hz, residual_hz)
        if p is not None and owned[0] <= p["middle_s"] < owned[1]:
            report(p)


def event_id_for(window_id, channel, taken=None):
    """wNNNNNNNN-chNN, or wNNNNNNNN-chNN-2, -3 ... when the window has given that one out already."""
    base = f"{window_id}-ch{channel}"
    event_id, n = base, 1
    while taken is not None and event_id in taken:
        n += 1
        event_id = f"{base}-{n}"
    if taken is not None:
        taken.add(event_id)
    return event_id


def _finish_event(h, recording, ch, floors, ctx, writer, window_id, sample_start, utc_start, t_abs_s, taken=None):
    """Strength, time, notification and snippet for one candidate, then its event line."""
    st = ctx.stats
    fs = ctx.fs
    st.hits += 1
    event_s = attribute_match(h, ch, floors)
    if h.get('refinement_warning'):
        st.refinement_failures += 1
    stamp = utc_start + event_s
    h.update(schema_version=2, event_type="candidate", window_id=window_id,
             event_id=event_id_for(window_id, h["tetra_channel"], taken),
             window_start_sample=sample_start, window_start_utc=utc_start,
             utc=dt.datetime.fromtimestamp(stamp, dt.timezone.utc).isoformat(timespec="milliseconds"),
             local_time=dt.datetime.fromtimestamp(stamp).strftime("%H:%M:%S"),
             elapsed_s=round(t_abs_s + event_s, 4), centre_hz=ctx.centre * 1e6,
             burst_mono=((ctx.stats.capture_start_mono + t_abs_s + event_s)
                         if getattr(ctx.stats, "capture_start_mono", None) is not None else None),
             sample_rate_hz=fs, timestamp_basis="sample clock anchored to first host callback",
             processed_utc=time.time())
    h["trend"] = (ctx.trend.update(h["tetra_channel"], h["elapsed_s"], h["peak_snr_db"])
                  if h.get('strength_reliable', True) else 'unknown')
    samples, metadata = recording if recording is not None else (None, None)
    run = detect_mod.call_run(h.get("burst_intervals_s") or [])
    h["call_bursts"] = run
    h["call_like"] = bool(h.get("confirmed") and run >= detect_mod.CALL_MIN_RUN)
    if h.get("confirmed"):
        st.confirmed += 1
        st.heard_s = t_abs_s
        learner = getattr(ctx, "autocal", None)
        if learner is not None:
            try:
                learner.add(h)
            except Exception:                 # noqa: BLE001 - learning the frequency must never cost a match
                st.telemetry_errors = getattr(st, "telemetry_errors", 0) + 1
        if h["call_like"]:
            st.call_matches = getattr(st, "call_matches", 0) + 1
        if (h.get("matched_burst") or {}).get("rule") == "weak":
            st.weak_matches = getattr(st, "weak_matches", 0) + 1
        n = getattr(ctx, "notifier", None)
        if n is not None:
            try:
                suppressed = getattr(n, 'rf_alerts_suppressed_cooldown', 0)
                queued = n.alert_hit(h)
                h['notification_state'] = ('queued' if queued else 'channel_cooldown'
                                           if getattr(n, 'rf_alerts_suppressed_cooldown', 0) > suppressed
                                           else 'not_queued')
            except Exception as exc:
                st.notify_errors += 1
                h['notification_state'] = 'producer_error'
                h['notification_error'] = type(exc).__name__
        else:
            h['notification_state'] = 'disabled_or_unconfigured'
    else:
        h['notification_state'] = 'not_confirmed'
    if h.get("coincident_channels"):
        st.impulsive += 1
    if getattr(ctx, "save_snippets", False) and writer and samples is not None and records(ctx):
        name = h["event_id"] + ".c64"
        h.update(snippet=name, snippet_format="complex64_le", recording_state="requested")
        metadata.update(window_id=window_id, event_id=h["event_id"], utc_start=utc_start,
                        window_start_sample=sample_start)
    emit(ctx, h)
    if h.get("recording_state") == "requested":
        state = writer.samples(name, samples, metadata)
        if state != "queued":
            st.snippets_skipped += 1
            emit(ctx, {"schema_version": 2, "event_type": "recording_unavailable",
                       "event_id": h["event_id"], "state": state})
    # A busy band has dozens of candidates a second; one log line each was a steady small write on an SD
    # card and most of a support package's journal (1.5.1). Every candidate is in events.jsonl.
    if ctx.verbose and (h.get("confirmed") or getattr(ctx, "log_candidates", False)):
        label = "ALERT" if h.get("confirmed") else "candidate"
        strength = (f"{h['peak_snr_db']:.1f} dB" if h.get('strength_reliable', True)
                    else 'matched strength unavailable')
        print(f"  {h['local_time']} {label} ch {h['tetra_channel']} "
              f"{h['frequency_hz']/1e6:.4f} MHz, {strength}, "
              f"{h['proximity_label']} / {h['trend']}", flush=True)


# A click of broadband interference inside a burst was shown as the burst's level: 38 dB for one of 10 dB, loud enough
# for a chime (six of 538 matches in our recordings, found in review). A peak is taken for a click only when it is
# short, as no radio's own rise and fall is, and many channels of the same receiver jump with it. Its edges go too.
SPIKE_DB = 6.0
SPIKE_LONG_S = 0.002        # a burst's own rise and fall takes longer
SPIKE_BUSY = 8              # channels over their quiet level in that column,
SPIKE_FAR = 4               # and as many of them, more than two channels away, over their own level in this burst


def burst_peak(power, floors, row, frame_s, seam=None):
    """(the burst's highest power, whether a broadband click was left out of it); `power` has the burst's columns.
    `seam`: the first row of a second receiver, whose interference says nothing about the first."""
    own, over = power[row], 10 ** (SPIKE_DB / 10)
    top, peak = int(own.argmax()), float(own.max())
    high_own = own > over * float(np.median(own))
    if not high_own[top]:
        return peak, False
    first = last = top
    while first > 0 and high_own[first - 1]:
        first -= 1
    while last + 1 < len(own) and high_own[last + 1]:
        last += 1
    if (last - first + 1) * frame_s > SPIKE_LONG_S:
        return peak, False
    side = np.ones(len(power), bool) if not seam else (np.arange(len(power)) >= seam) == (row >= seam)
    high = (power > over * np.asarray(floors)[:, None]) & side[:, None]
    far = np.abs(np.arange(len(power)) - row) > 2
    jumps = (high & (power > over * np.median(power, axis=1)[:, None]))[far].sum(axis=0)
    click = (high.sum(axis=0) >= SPIKE_BUSY) & (jumps >= SPIKE_FAR)
    clean = ~(click | np.r_[click[1:], False] | np.r_[False, click[:-1]])
    if not click[top] or clean.sum() * 2 < len(clean):
        return peak, False
    return float(own[clean].max()), True


def attribute_match(hit, channels, floors):
    """Attribute a confirmed alert to its matched envelope at channel-power resolution.

    Peak power / quiet floor is a relative strength indicator, not calibrated
    SNR or distance. Preserve the whole-window candidate maximum separately.
    """
    hit.setdefault('candidate_peak_snr_db', hit['peak_snr_db'])
    if not hit.get('confirmed'):
        return hit['first_s']
    event_s = hit['first_s']
    hit.update(strength_reliable=False, matched_timing_refined=False,
               strength_basis='candidate window maximum; matched strength unavailable')
    hit.pop('refinement_warning', None)
    try:
        match = hit['matched_burst']
        start, stop = float(match['start_s']), float(match['stop_s'])
        if not (np.isfinite(start) and np.isfinite(stop) and 0 <= start < stop <= channels.duration_s + channels.frame_s):
            raise ValueError('invalid matched envelope timing')
        event_s = start
        hit['matched_timing_refined'] = True
        row = channels.row_for(hit['tetra_channel'])
        times = (np.arange(channels.power.shape[1]) + .5) * channels.frame_s
        mask = (times >= start) & (times < stop)
        if (row is None or not mask.any() or floors is None
                or not np.isfinite(floors[row]) or floors[row] <= 0):
            raise ValueError('matched burst has no valid channel-power floor')
        peak, spiked = burst_peak(channels.power[:, mask], floors, row, channels.frame_s,
                                  getattr(channels, "seam_row", None))
        if not np.isfinite(peak) or peak <= 0:
            raise ValueError('matched burst has no valid channel power')
        strength = float(10 * np.log10(peak / floors[row]))
        if not np.isfinite(strength):
            raise ValueError('non-finite matched strength')
        hit.update(peak_snr_db=round(strength, 1), strength_reliable=True,
                   strength_basis='matched envelope peak / window channel 25th-percentile floor',
                   strength_resolution_s=channels.frame_s)
        if spiked:
            hit['strength_without_spike'] = True
    except Exception as exc:
        hit['refinement_warning'] = f'{type(exc).__name__}: {exc}'[:200]
        if not hit['matched_timing_refined']:
            # Invalid numeric metadata (NaN/Inf) must not make the JSON recorder
            # reject the preserved event. Retain a bounded textual diagnostic.
            hit['invalid_matched_burst'] = repr(hit.get('matched_burst'))[:300]
            hit['matched_burst'] = None
        # Keep the candidate maximum for diagnostics; it must not trigger an
        # escalation or be described as the matched signal's strength.
        hit['peak_snr_db'] = hit['candidate_peak_snr_db']
    # Legacy proximity fields have never measured distance; avoid retaining the
    # unrelated candidate's colour alongside the corrected strength.
    hit['proximity_label'] = 'distance unknown'
    hit['proximity'] = None
    hit['model_scenario_m'] = None
    hit['approx_range_m'] = None
    hit['range_span_m'] = None
    return event_s
