#!/usr/bin/env python3
"""The Raspberry Pi 4 mode (1.9.6): a computer too slow for the whole band keeps detecting on what it can analyse.

Why: a Raspberry Pi 4 with the RTL-SDR pair stopped about a minute after every start (6 December 2026). Joining the
two sticks into one 6 MSPS stream costs about 38 % of a Pi 5 core (docs/design/RECEIVERS.md), so about a whole core
of a Pi 4, two to three times slower: the join ran at about half the speed of the sticks. Each stick's waiting room
then overflowed by one USB transfer (12.8 ms) at a time, every analysis window crossed one of those gaps and was
skipped, and after a minute without a window the watchdog stopped the detector (AnalysisFailure).

Off on a Raspberry Pi 5 and every other computer, unless the setting below turns it on: there nothing in this module
runs beyond `wanted()`, and the detector does exactly what it did before 1.9.6. On, it changes these things:

  * Samples go from the ring's int16 to complex64 in one step (`iq_from_int16`): the same values bit for bit as
    watch._iq_from_int16, which makes three temporary arrays, and about four times faster on the development PC.
    Every receiver passes through it.
  * 1.9.7: the RTL pair is joined in portions of JOIN_BLOCKS (`join_int16`) and the channel grid is made
    GRID_FRAMES at a time (`channelise`). The same sums in the same order, so the same numbers bit for bit
    (tests/test_slowmode.py), with far less memory traffic. Where the time went (Engineering Log, 6 December 2026,
    each stage alone on one core of the development PC): half of the join and most of the grid were copying
    arrays too large for the processor's cache, not arithmetic. A batch of 25 blocks makes a 3.6 MB spectrum, and a
    computer that has fallen behind joins up to 100 at once, 14 MB; a Raspberry Pi 4 has 1 MB of cache for its four
    cores. A portion of 4 blocks fits. On the development PC the join took 45 % less time and the grid 50 %.
  * 1.9.14: the RTL pair isn't joined at all (rtl_split.py). On a user's Raspberry Pi 4 the join alone took 1.09 s
    of one core per second of signal, and two to four threads were no faster (1.06 to 1.17 s): the work waits on
    memory, not on the cores. Each stick is now analysed at its own rate: the channel grid from each stick's own
    FFT, and recognition on the stick that holds the channel. JOIN_BLOCKS and `join_int16` stay for a computer
    that turns this mode on with the join (watch.sticks_apart: a centre off the channel raster).
  * The RTL pair's join, once both sticks are CATCH_UP_S behind, passes over that backlog of both at once, keeping
    one batch of the join, 50 ms (receiver_rtlsdr.py, `catch_up_s`). Gaps come seconds apart instead of every few
    milliseconds, and the windows between them are analysed as on any computer.
  * Samples passed over that way, and windows the analysis skips because it fell behind, aren't faults: they are
    what this mode is for. The share of the time analysed is reported instead: in the heartbeat
    (`slow_computer`), in the doctor and, once per episode, as a steady fault while it is below REPORT_BELOW over the
    last JUDGE_S, not counting the first GRACE_S. What isn't analysed is missed: a burst that falls in a gap, such as one registration, isn't
    seen; a radio in a call sends one every 57 ms and is.

Setting: "slow_computer": true or false in ~/.config/slot17-receiver.json (receiver.SETTINGS). Without it the mode
is on for a Raspberry Pi 4, a Pi 400 and a Compute Module 4, read from /proc/device-tree/model.
"""
import collections
import json
from pathlib import Path

import numpy as np
from scipy import fft as sfft

MODEL_PATH = Path("/proc/device-tree/model")
MODELS = ("Raspberry Pi 4", "Raspberry Pi Compute Module 4")     # "Raspberry Pi 4" also starts "Raspberry Pi 400"
SETTING = "slow_computer"
CATCH_UP_S = 2.0            # the pair's backlog at which the join passes over it (each stick's room holds 4 s)
GRACE_S = 60.0              # the first minute isn't judged: start-up takes the computer's time too
REPORT_BELOW = 0.95         # less than this share of the last JUDGE_S analysed: said so, once per episode
CLEAR_ABOVE = 0.97          # and over once this share of it is analysed again
JUDGE_S = 600.0             # until 1.12.0 the whole session was judged and the note never went away: six good hours hid
                            # the first forty minutes of a slowdown to half, and one slow start marked the whole day
SPAN_S = 60.0               # the heartbeat's "last minute" share
FAULT = "share of the time analysed on this slower computer, percent"
JOIN_BLOCKS = 4             # 1.9.7: the RTL pair joined 8 ms at a time (4 blocks of 2 ms), see join_int16
GRID_FRAMES = 32            # 1.9.7: the channel grid made 32 FFT frames (10 ms) at a time, see channelise
_GRID = {}                  # channelise's window, oscillator and channels for the session's one (fs, centre, ppm)


def model(path=None):
    """The board's name from the device tree, or '' when there is none (not a Raspberry Pi, or not Linux)."""
    try:
        return Path(path or MODEL_PATH).read_bytes().rstrip(b"\0").decode("utf-8", "replace").strip()
    except OSError:
        return ""


def wanted(settings=None, model_path=None):
    """Why the mode is on, as a few words for the log, or None when it is off."""
    if settings is None:
        import receiver
        settings = receiver.SETTINGS
    try:
        value = json.loads(Path(settings).read_text(encoding="utf-8")).get(SETTING)
    except (OSError, ValueError, AttributeError):
        value = None
    if value is True:
        return f'"{SETTING}": true in {Path(settings).name}'
    if value is False:
        return None
    name = model(model_path)
    if name.startswith(MODELS):
        return name
    return None


def iq_from_int16(seg16):
    """Interleaved int16 I/Q as complex64: one conversion, viewed as pairs. Equal bit for bit to
    watch._iq_from_int16 (tests/test_slowmode.py)."""
    return np.asarray(seg16, np.int16).astype(np.float32).view(np.complex64)


def join_int16(stitcher, raw_a, raw_b, blocks=JOIN_BLOCKS):
    """The two sticks' interleaved uint8 I/Q joined into the ring's interleaved int16, `blocks` at a time.

    The same as what receiver_rtlsdr._join makes of the whole batch (rtl_combine.from_u8, Stitcher.process, clip,
    rint, int16), and stitcher.prev moves on alike: each portion goes through the same transforms, the bins are
    weighted and added in the same order, and the inverse FFT's scale is applied to the same float32 values. So the
    numbers are the same bit for bit (tests/test_slowmode.py), provided the FFT groups the blocks alike: it
    transforms four rows at a time with 128-bit vectors (SSE on a PC, NEON on a Raspberry Pi) and any left over
    one by one, which can round the last bit differently (seen with the 1920-point grid on the development PC, and
    with the join on the Pi 5: tests/test_rtlsdr.py, Joining). Portions of a multiple of four keep the grouping of
    the whole batch, leftovers at its end included; another size could differ by one count, as today's batches of
    25 and 100 blocks already can. What differs is only where the numbers live: a portion's arrays fit in the
    cache, and the result is written straight into the int16 output instead of through two more full-size copies."""
    import rtl_combine as C
    st = stitcher
    n_in, n_out, l_out = st.n_in, st.n_out, st.l_out
    hops = len(raw_a) // (2 * n_in)
    if len(raw_a) != len(raw_b) or len(raw_a) != 2 * n_in * hops:
        raise ValueError(f"both sticks need the same whole number of {n_in}-sample blocks")
    out = np.empty(2 * n_out * hops, np.int16)
    keep = (l_out - n_out) // 2
    tail = st.l_in - n_in
    for h0 in range(0, hops, max(1, int(blocks))):
        h1 = min(hops, h0 + max(1, int(blocks)))
        k = h1 - h0
        spectrum = np.zeros((k, l_out), np.complex64)
        for s, raw in enumerate((raw_a, raw_b)):
            x = C.from_u8(raw[2 * n_in * h0: 2 * n_in * h1])
            joined = np.concatenate((st.prev[s], x))
            st.prev[s] = joined[-tail:].copy()
            segments = np.lib.stride_tricks.sliding_window_view(joined, st.l_in)[::n_in][:k]
            bins = sfft.fft(segments, axis=1)
            for i0, i1, o0, o1, w in st.chunks[s]:
                dst = spectrum[:, o0:o1]
                if w is None:
                    if s == 0:
                        dst[...] = bins[:, i0:i1]
                    else:
                        dst += bins[:, i0:i1]
                elif s == 0:
                    np.multiply(bins[:, i0:i1], w, out=dst)
                else:
                    dst += bins[:, i0:i1] * w
        full = np.ascontiguousarray(sfft.ifft(spectrum, axis=1, overwrite_x=True))     # it is: no copy
        # I, Q interleaved, as Stitcher.process returns them. The float32 view is taken of the whole array and then
        # cut (1.9.11): numpy before 1.23 (Ubuntu 22.04 has 1.21) refuses a view of another item size on a slice
        # that isn't C-contiguous, and the Raspberry Pi 4 mode failed there. The same memory and the same numbers.
        f = full.view(np.float32)[:, 2 * keep:2 * (keep + n_out)]
        f *= st.scale                                           # complex x real scale: each part times the scale
        np.clip(f, -32768.0, 32767.0, out=f)
        np.rint(f, out=f)
        np.copyto(out[2 * n_out * h0: 2 * n_out * h1].reshape(k, 2 * n_out), f, casting="unsafe")
    return out


def channelise(iq, fs, centre_hz, frame_ms=None, chunk=GRID_FRAMES, fine=False):
    """channelize.channelise for the detector's own windows, `chunk` FFT frames at a time: the same power, channels
    and occupancy bit for bit (tests/test_slowmode.py), in about half the time.

    Today's channelise copies the whole window, windows it, transforms it, squares it and averages pairs of frames,
    each over the whole 15 MB window. Here a chunk of frames goes through all of that while it is in the cache, and
    the window, the correction's oscillator and the channel bookkeeping are kept from one window to the next. One
    FFT thread: the other cores are the join's and the recognition's. `chunk` is a multiple of four, for the reason
    join_int16 gives: chunks of 2 round the last bit of most frames differently. Anything but the detector's own
    grid (two frames to a column, eight bins to a channel) goes to channelize.channelise unchanged.

    Since 1.14.0 every computer uses this, with `fine`: the grid then keeps the fine bins the pulse search looks in,
    as channelize.channelise does. The Raspberry Pi 4 mode stays without them. `iq` may be an iqwindow.Int16Window."""
    import channelize as CZ
    frame_ms = CZ.DEFAULT_FRAME_MS if frame_ms is None else frame_ms
    oversample = CZ.OVERSAMPLE
    base_bins = int(round(fs / CZ.CHANNEL_HZ))
    n_fft = base_bins * oversample
    group = max(1, int(round(frame_ms * 1e-3 * fs / n_fft)))
    if group != 2 or abs(base_bins * CZ.CHANNEL_HZ - fs) > 1.0 or chunk < 4 or chunk % 4:
        return CZ.channelise(iq, fs, centre_hz, frame_ms=frame_ms)
    cal_ppm = CZ._SESSION_PPM if CZ._SESSION_PPM is not None else CZ.load_calibration()
    key = (float(fs), float(centre_hz), cal_ppm)
    if key not in _GRID:
        fine_hz = fs / n_fft
        shift_hz = CZ.alignment_shift_hz(centre_hz)
        align_bins = int(round(shift_hz / fine_hz))
        if abs(align_bins * fine_hz - shift_hz) > 1.0:
            return CZ.channelise(iq, fs, centre_hz, frame_ms=frame_ms)
        win = np.hanning(n_fft).astype(np.float32)
        osc = None
        if cal_ppm:
            offset = centre_hz * cal_ppm * 1e-6
            osc = np.exp(-2j * np.pi * offset * np.arange(n_fft) / fs).astype(np.complex64)
        bins = np.fft.fftfreq(base_bins, 1 / fs)
        true_hz = centre_hz + bins - align_bins * fine_hz
        ch_num = np.round((true_hz - CZ.raster_base(centre_hz)) / CZ.CHANNEL_HZ)
        keep = (np.abs(bins) <= CZ.USABLE_HZ / 2) & (ch_num >= 0) & (ch_num < CZ.CHANNELS)
        order = np.argsort(true_hz[keep])
        _GRID.clear()                                           # one session, one key; never grows
        _GRID[key] = (align_bins, win, osc, keep, order, true_hz[keep][order], ch_num[keep][order].astype(int))
    align_bins, win, osc, keep, order, channel_hz, tetra_ch = _GRID[key]
    n_frames = len(iq) // n_fft
    usable = (n_frames // 2) * 2
    into = getattr(iq, "into", None)                       # int16 samples, converted a chunk at a time
    frames = None if into else np.asarray(iq)[:usable * n_fft].reshape(usable, n_fft)
    p = np.empty((usable // 2, n_fft), np.float32)
    turn = (oversample // 2 + align_bins) % n_fft           # written rolled by this many bins, instead of rolled after
    x = np.empty((chunk, n_fft), np.complex64)
    sq = np.empty((chunk, n_fft), np.float32)
    for f0 in range(0, usable, chunk):
        k = min(chunk, usable - f0)
        xs = x[:k]
        if into:
            into(xs, f0 * n_fft)
            xs *= win
        else:
            np.multiply(frames[f0:f0 + k], win, out=xs)        # copy and window in one pass; iq stays as it was
        if osc is not None:
            xs *= osc
        spec = sfft.fft(xs, axis=1, workers=1, overwrite_x=True)
        pw = sq[:k]
        np.square(spec.real, out=pw)
        pw += np.square(spec.imag)
        dst = p[f0 // 2:(f0 + k) // 2]
        # The mean of each pair of frames, as .mean(axis=1).
        np.add(pw[0::2, :n_fft - turn], pw[1::2, :n_fft - turn], out=dst[:, turn:])
        np.add(pw[0::2, n_fft - turn:], pw[1::2, n_fft - turn:], out=dst[:, :turn])
        dst /= np.float32(2)
    pf = p.reshape(p.shape[0], base_bins, oversample)
    CZ.quiet_line(pf, centre_hz, align_bins * fs / n_fft, cal_ppm, oversample)
    pchan = pf.sum(axis=2)
    occ = CZ._occupancy_hz(pf, pchan, oversample)
    p = np.ascontiguousarray(pchan.T)
    return CZ.Channelised(p[keep][order], channel_hz.copy(), tetra_ch.copy(), 2 * n_fft / fs, centre_hz, fs,
                          occupancy_hz=occ[keep][order], cal_ppm=cal_ppm,
                          fine=(pf, np.flatnonzero(keep)[order]) if fine else None)


class Session:
    """The share of the time this session analyses, from windows completed against the clock."""

    def __init__(self, why, window_s, sticks_apart=False):
        self.why = why
        self.window_s = float(window_s)
        self.sticks_apart = bool(sticks_apart)  # 1.9.14: the RTL pair analysed stick by stick (rtl_split.py)
        self.first = None                     # (monotonic time, windows) at the first completed window
        self.recent = collections.deque()     # (monotonic time, windows), the last SPAN_S
        self.judged = collections.deque()     # (monotonic time, windows) every few seconds, the last JUDGE_S
        self.overflow = 0                     # windows the analysis skipped because it fell behind
        self.reported = False                 # the steady fault is raised now
        self.ever_reported = False            # it was, at some time in this session

    def update(self, now, windows, stats):
        """Called about once a second from the main loop. Sets stats.slow_share once the session is judged."""
        if self.first is None:
            if windows > 0:
                self.first = (now, windows)
            return
        self.recent.append((now, windows))
        while len(self.recent) > 2 and self.recent[0][0] < now - SPAN_S:
            self.recent.popleft()
        if not self.judged or now - self.judged[-1][0] >= 5:
            self.judged.append((now, windows))
        while len(self.judged) > 2 and self.judged[1][0] <= now - JUDGE_S:
            self.judged.popleft()
        share = self.share(now, windows, self.judged[0] if now - self.first[0] > JUDGE_S else None)
        if share is None or now - self.first[0] < GRACE_S:
            return
        if share < REPORT_BELOW:
            self.reported = self.ever_reported = True
        elif share >= CLEAR_ABOVE:
            self.reported = False
        stats.slow_share = int(round(share * 100)) if self.reported else None

    def share(self, now, windows, since=None):
        t0, w0 = since or self.first or (None, None)
        if t0 is None or now - t0 < 5:
            return None
        return max(0.0, min(1.0, (windows - w0) * self.window_s / (now - t0)))

    def record(self, now, windows, stats, receiver_status=None):
        """For the heartbeat and the summary."""
        out = {"why": self.why, "share": self.share(now, windows),
               "share_last_minute": self.share(now, windows, self.recent[0] if self.recent else None),
               "passed_over_s": round(getattr(stats, "speed_skipped", 0) / float(getattr(stats, "fs", 6e6)), 1),
               "overflow_windows": self.overflow, "fell_behind_this_session": self.ever_reported}
        if self.sticks_apart:
            out["sticks_apart"] = True
        status = receiver_status or {}
        for key in ("catch_ups", "caught_up_s"):
            if key in status:
                out[key] = status[key]
        return {k: (round(v, 3) if isinstance(v, float) else v) for k, v in out.items()}
