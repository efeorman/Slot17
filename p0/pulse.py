"""One linearisation pulse of a TETRA radio, recognised by its own shape.

A radio that is switched on but not talking keeps its transmitter tuned with a short unmodulated burst (ETSI
EN 300 392-2, 9.4.4.2.2 and 23.4.5). It carries no training word, so phy.py cannot recognise it, and at about 2 ms it is
shorter than anything detect.py proposes. On air it is one pure tone, an eighth of the symbol rate (2,250 Hz) below the
channel's centre, about 1.9 ms long at half amplitude, on one channel at a time.

Every pulse is judged alone: level, length, one clean tone, the right place in the channel. That place is only known
once the receiver's frequency is (autocal.py), so without a correction no pulse is reported. A pulse says that a TETRA
transmitter is switched on nearby. It says nothing about who, how far or whether it moves, and it is kept apart from a
recognised training word: a bar on the meters, never a sound.

Since 1.10.2 the pulse is looked for where it is. Its power sits in about 500 Hz, and the power grid adds up the
noise of a whole 25 kHz channel. Until then a pulse had to stand 15 dB over the whole channel's noise before anything
looked at it, and a guard against interference (no more than two channels elsewhere within 12 dB) turned away almost
every pulse under 25 dB, because plain noise reaches "20 dB less 12" on a few of 200 channels at any moment. On ten
raw recordings of the drive of 19 December 2026 that rule showed 33 pulses, the narrow look 100. Now the first look is
the one fine bin of the channel filter that holds the tone (3 kHz wide, already computed and until now thrown away),
and the check looks through 2 ms pieces 500 Hz wide. Levels are still stated as before, the pulse over the whole
channel's quiet level, so they compare with a match's. On that scale a pulse is found nearly always from 5 dB, about
one in three at 3 dB, and near that edge its level reads 2 to 3 dB high (only pulses that noise lifted get through).
"""
import functools
import time

import numpy as np

import examine

TONE_HZ = -2250.0               # constant phase step of -45 degrees per symbol at 18,000 symbols/s
TONE_TOL_HZ = 500.0             # 1.3 ppm at 382.5 MHz: the correction's error, the radio's own and Doppler
MIN_DB = 15.0                   # over the channel's quiet level
WIDTH_MS = (1.6, 2.7)           # at half amplitude
MIN_PURITY = 0.80               # share of the burst's energy in the one tone
COLUMNS_S = (0.0012, 0.0040)    # length on the power grid, 6 dB under the peak
SIDE_DB = 10.0                  # it must fall this far just before and just after
MAX_OTHERS = 2                  # channels elsewhere within 12 dB at the same moment; interference lights up many
MAX_CHECKS = 6                  # per window, strongest first
PAD_S = 0.003

# The narrow look (grids that keep their fine bins: every receiver but the Raspberry Pi 4's unjoined RTL-SDR pair).
GATE_DB = 10.0                  # three columns of the tone's own fine bin together, over that bin's quiet level
REST_SHARE = 4.0                # the rest of the channel, and the bin just before and after, stay this far under it...
REST_QUIET = 2.5                # ...or within this of their own quiet level, whichever is more
LOOK_S = 0.002                  # the check: pieces this long, so 500 Hz wide
LOOK_DB = 13.0                  # the tone in such a piece, over the quiet level around the pulse
LOOK_MS = (1.0, 2.6)            # how long such a piece stays within 3 dB of its best (1.2 to 1.7 for real pulses)
LOOK_PURITY = 0.70              # share of what stands over the quiet level, across 18 kHz, that is in the one tone
LOOK_REACH_HZ = 9_000.0
LOOK_PAD_S = 0.005
LOOK_QUIET = 6                  # pieces clear of the pulse needed to know the quiet level
# Which window a pulse belongs to. A window owns what starts in its first 0.25 s, from 1.5 ms on (watch.py), but a
# pulse whose middle lies before about 2.9 ms of a window can't be found there (the search needs three columns before
# it), and the window before stopped at 251.5 ms: a pulse starting 250.6 to 251.4 ms into a window was lost by both,
# one in 250 (1.10.1 lost 250.2 to 251.6). Pulses therefore go by their middle, as the check measures it, and the
# line between two windows lies this much further on, where both see a pulse whole.
OWN_LATER_S = 0.004
SAME_PULSE_S = 0.003            # one channel, middles closer than this: one pulse, however many peaks led to it
LOOKS_MAX = 48                  # lone tones looked at a window, strongest first: a busy window can't run long
FINE_BINS = 8                   # the narrow look as measured: 3,125 Hz bins, columns of about 0.64 ms
# A receiver driven hard makes tones of its own: two strong pulses at once, on channels A and B, give a third on
# channel 2A - B, and one strong pulse gives fainter copies elsewhere, some mirrored. Measured on the Airspy Mini in
# the recordings of 19 December 2026, levels in dB: the third is 2A + B - 116 (38.8 beside 53.2 and 50.4; 29.1 beside
# 44.7 and 54.8), and the nine copies of one pulse of S dB, mirrored, were at most 3 S - 135 (38.0 beside 57.6, 24.2
# beside 53.2). A candidate weaker than the strongest other channel at its moment, and under either figure with a few
# dB to spare, is taken for the receiver's own. The rule looks at levels only, not at where such a product can fall:
# two unrelated pulses of 41 dB at once hide a 10 dB pulse anywhere, and in 118 recordings it cost one real pulse
# (28 dB, its channel's next pulse 4.08 s later beside a weaker 43 dB one). The figures are this receiver's.
PAIR_PRODUCT_DB = 113.0         # under 2 A + B less this, A and B the two strongest other channels at that moment
OWN_COPY_DB = 130.0             # under 3 A less this


def floors(power, own):
    """Quiet level per channel, at most twice the middle of its neighbours': a busy channel has no quiet of its own."""
    wide = np.pad(own, 12, mode="reflect")
    near = np.lib.stride_tricks.sliding_window_view(wide, 25)
    return np.minimum(own, 2.0 * np.median(np.delete(near, 12, axis=1), axis=1))


def candidates(ch, own=None, min_db=MIN_DB):
    """(row, start_s, stop_s, level_db) of short, lone peaks on the power grid, strongest first."""
    p = ch.power
    rows, cols = p.shape
    if cols < 12 or rows < 30:
        return []
    level = p / floors(p, ch.noise_floor())[:, None]
    found = {}                      # (row, first column, last column) -> the pulse there, once
    side, near_top = 10 ** (-SIDE_DB / 10), 10 ** (-12 / 10)
    at_r, at_k = np.nonzero(level[:, 4:-4] >= 10 ** (min_db / 10))
    at_k = at_k + 4
    top = level[at_r, at_k]
    # A lone peak: higher than the columns beside it and than both neighbouring channels at that moment.
    lone = ((top >= level[at_r, at_k - 1]) & (top > level[at_r, at_k + 1])
            & (top >= level[np.maximum(at_r - 1, 0), at_k]) & (top >= level[np.minimum(at_r + 1, rows - 1), at_k]))
    for r, k in zip(at_r[lone], at_k[lone]):
        t = k * ch.frame_s
        if own is not None and not own[0] <= t < own[1]:
            continue
        top = level[r, k]
        a = b = int(k)
        while a > 0 and level[r, a - 1] >= top / 4:
            a -= 1
        while b < cols - 1 and level[r, b + 1] >= top / 4:
            b += 1
        if not COLUMNS_S[0] <= (b - a + 1) * ch.frame_s <= COLUMNS_S[1] or a < 3 or b > cols - 4:
            continue
        if max(level[r, a - 3], level[r, b + 3]) > top * side:
            continue
        column = level[:, max(0, k - 1):k + 2].max(axis=1)
        lo, hi = max(0, r - 2), min(rows, r + 3)
        if column[lo:hi].max() > top:
            continue
        # "Within 12 dB" of a pulse under 27 dB is a level plain noise reaches on a few channels at any moment: that
        # turned away 29 of 62 pulses in the recordings of 19 December 2026, all 18 between 15 and 20 dB. Another
        # channel counts only when it is itself as strong as a pulse has to be.
        lit = max(top * near_top, 10 ** (MIN_DB / 10))
        if np.count_nonzero(column > lit) - np.count_nonzero(column[lo:hi] > lit) > MAX_OTHERS:
            continue
        # A flat top has two highest columns as often as not, and each led here: 33 of 1,185 pulses on the drive of
        # 19 December 2026 were reported twice, in one window, with one length. Two radios in neighbouring time slots
        # (14 ms apart) are two stretches and stay two pulses.
        level_db = float(10 * np.log10(top))
        if level_db > found.get((int(r), a, b), (0, 0, 0, -np.inf))[3]:
            found[(int(r), a, b)] = (int(r), a * ch.frame_s, (b + 1) * ch.frame_s, level_db)
    return sorted(found.values(), key=lambda c: -c[3])


def measure(bb, fs):
    """(length in ms at half amplitude, tone in Hz, share of energy in the tone) of the strongest burst in bb."""
    taps = max(1, int(round(0.0002 * fs)))
    power = np.convolve(np.abs(bb) ** 2, np.ones(taps) / taps, "same")
    on = np.flatnonzero(power >= power.max() / 4)
    n = int(on[-1] - on[0] + 1)
    z = bb[on[0] + n // 8:on[-1] + 1 - n // 8]
    if len(z) < 40:
        return None
    size = 4096
    spectrum = np.abs(np.fft.fft(z * np.hanning(len(z)), size)) ** 2
    k, half = int(spectrum.argmax()), max(2, int(size * 2.2 / len(z)))
    total = float(spectrum.sum())
    if not np.isfinite(total) or total <= 0:
        return None
    share = float(spectrum[np.arange(k - half, k + half + 1) % size].sum()) / total
    return n / fs * 1e3, float(np.fft.fftfreq(size, 1 / fs)[k]), share


@functools.lru_cache(maxsize=64, typed=True)
def bin_share(offset):
    """A tone's power over all fine bins against what the one it is in holds, `offset` bins from that bin's centre
    (the channel filter's Hann window): 1.5 at the centre, 2.0 half way to the next."""
    n = np.arange(1024)
    w = np.hanning(1024)
    return 1024 * float((w * w).sum()) / abs(complex((w * np.exp(2j * np.pi * offset * n / 1024)).sum())) ** 2


def tone_candidates(ch, own=None, gate_db=GATE_DB, residual_hz=0.0):
    """(row, start_s, stop_s, level_db) of short lone tones in the fine bin where a pulse sits, strongest first, or
    None when the grid has no fine bins, or not the ones this was measured on. The level is the pulse over the whole
    channel's quiet level, as a match's. `residual_hz` is where signals still sit from where the correction puts them:
    1.5 kHz (an Airspy's own 4 ppm before it has learned it) moves the tone a third of the way into the next bin."""
    count = getattr(ch, "fine_count", 0)
    if count != FINE_BINS or not 0.0005 <= ch.frame_s <= 0.0008:
        return None
    place = count // 2 + (TONE_HZ + residual_hz) / ch.fine_hz    # the tone, in fine bins from the channel's lowest
    at = int(round(place))
    if not 0 <= at < count:
        return None
    nominal = count // 2 + TONE_HZ / ch.fine_hz
    share = TONE_SHARE * bin_share(place - at) / bin_share(nominal - round(nominal))
    tone = np.ascontiguousarray(ch.fine_bin(at))
    rows, cols = tone.shape
    if cols < 12 or rows < 30:
        return []
    with np.errstate(divide="ignore", invalid="ignore"):     # a window of zeros (a dropped stretch) has no quiet
        return _tones(ch, tone, place, count, own, gate_db, share)


def _tones(ch, tone, place, count, own, gate_db, share):
    rows, cols = tone.shape
    looks = max(1, int(round(ch.frame_s * ch.fine_hz)))      # transforms averaged into one column
    middle = (3 * looks - 0.8) / (3 * looks + 0.2)           # a quiet column's median over its mean
    # Every third column is enough for the quiet level (160 of them a window), and a third of the work.
    quiet = floors(None, np.median(tone[:, ::3], axis=1) / middle)
    level = (tone[:, :-2] + tone[:, 1:-1] + tone[:, 2:]) / (3 * quiet[:, None])
    at_r, at_k = np.nonzero(level[:, 3:-3] >= 10 ** (gate_db / 10))
    at_k = at_k + 3
    top = level[at_r, at_k]
    allowed = np.maximum(REST_QUIET, top / REST_SHARE)
    # A short tone alone: the top in time, over both neighbouring channels, with the rest of its channel quiet and
    # nothing three columns (1.9 ms) before or after. A burst, a carrier or a broadband click fails one of these.
    lone = ((top >= level[at_r, at_k - 1]) & (top > level[at_r, at_k + 1])
            & (top >= level[np.maximum(at_r - 1, 0), at_k]) & (top >= level[np.minimum(at_r + 1, rows - 1), at_k])
            & (level[at_r, at_k - 3] <= allowed) & (level[at_r, at_k + 3] <= allowed))
    if own is not None:
        centres = (at_k + 1.5) * ch.frame_s
        lone &= (own[0] <= centres) & (centres < own[1])
    if not lone.any():
        return []
    # Bins the tone does not reach (a Hann window's main lobe is two bins either way): the rest of the channel, quiet
    # at that moment. Looked at last (1.14.0), because most windows have nothing left by now: the same pulses.
    rest = np.mean([ch.fine_bin(k) for k in range(count) if abs(k - place) > 2.0], axis=0)
    rest_quiet = floors(None, np.median(rest[:, ::3], axis=1) / middle)
    beside = (rest[:, :-2] + rest[:, 1:-1] + rest[:, 2:]) / (3 * rest_quiet[:, None])
    lone &= beside[at_r, at_k] <= allowed
    if not lone.any():
        return []
    pick = np.flatnonzero(lone)
    pick = pick[np.argsort(-top[pick], kind="stable")][:LOOKS_MAX]
    channel_quiet = floors(ch.power, np.percentile(ch.power[:, ::3], 25, axis=1))
    found = []
    for r, k in zip(at_r[pick], at_k[pick]):
        # A tone's power over all bins is 1.5 times what the bin it sits on holds at the bin's centre, more beside
        # it: at the nominal place (0.28 bins off) 1.68 gave the old rule's level, 0.0 dB in the middle of 147 real
        # pulses (-0.5 to +3.1 at most).
        power = share * max(float(tone[r, k:k + 3].max() - quiet[r]), 1e-12)
        level_db = float(10 * np.log10(power / channel_quiet[r]))
        others = (ch.power[:, k:k + 3] / channel_quiet[:, None]).max(axis=1)
        others[max(0, r - 2):r + 3] = 1.0
        second, first = 10 * np.log10(np.maximum(np.partition(others, -2)[-2:], 1.0))
        if level_db < first and level_db < max(2 * first + second - PAIR_PRODUCT_DB, 3 * first - OWN_COPY_DB):
            continue                                         # the receiver's own product of something far stronger
        found.append((int(r), k * ch.frame_s, (k + 3) * ch.frame_s, level_db, float(level[r, k])))
    found.sort(key=lambda c: -c[4])
    return [c[:4] for c in found]


TONE_SHARE = 1.68


def look(bb, fs, start_s, stop_s):
    """(length in ms, tone in Hz, purity, level in dB) of the strongest short tone between `start_s` and `stop_s` of
    `bb`, seen through LOOK_S pieces; None when too little of `bb` is clear of that stretch to know the quiet level.

    Length is how long a piece stays within 3 dB of its best. Purity is the tone's share of everything that stands
    over the quiet level within LOOK_REACH_HZ of the centre. The level is over the quiet level of one such piece.
    Also, last, the middle of that stretch in seconds from the start of `bb`."""
    win = int(round(LOOK_S * fs))
    hop = max(1, win // 8)
    frames = (len(bb) - win) // hop + 1
    if frames < 8:
        return None
    index = np.arange(win)[None, :] + hop * np.arange(frames)[:, None]
    spectrum = np.abs(np.fft.fft(bb[index] * np.hanning(win), axis=1)) ** 2
    freq = np.fft.fftfreq(win, 1 / fs)
    keep = np.abs(freq) <= LOOK_REACH_HZ
    spectrum, freq = spectrum[:, keep], freq[keep]
    first = hop * np.arange(frames) / fs                       # where each piece begins
    clear = (first + LOOK_S <= start_s - 0.0005) | (first >= stop_s + 0.0005)
    inside = (first + LOOK_S > start_s) & (first < stop_s)
    if np.count_nonzero(clear) < LOOK_QUIET or not inside.any():
        return None
    quiet = float(np.median(spectrum[clear])) / np.log(2)      # one transform a cell: its median is ln 2 of its mean
    if not np.isfinite(quiet) or quiet <= 0:
        return None
    rows = np.flatnonzero(inside)
    k, j = np.unravel_index(int(np.argmax(spectrum[rows])), (len(rows), spectrum.shape[1]))
    k = int(rows[k])
    trace = spectrum[:, j]
    lo = hi = k
    while lo > 0 and trace[lo - 1] >= trace[k] / 2:
        lo -= 1
    while hi < frames - 1 and trace[hi + 1] >= trace[k] / 2:
        hi += 1
    over = np.maximum(spectrum[k] - quiet, 0.0)
    near = np.abs(freq - freq[j]) <= 1.01 * fs / win
    purity = float(over[near].sum() / max(float(over.sum()), 1e-12))
    # The tone's frequency from the piece itself, finer than its bins, and only around the bin it was found in:
    # the baseband still holds the neighbouring channels.
    piece = bb[k * hop:k * hop + win]
    fine = np.abs(np.fft.fft(piece * np.hanning(len(piece)), 4096)) ** 2
    fine_hz = np.fft.fftfreq(4096, 1 / fs)
    around = np.flatnonzero(np.abs(fine_hz - freq[j]) <= 0.6 * fs / win)
    tone = float(fine_hz[around[int(fine[around].argmax())]])
    middle = ((lo + hi) * hop / 2 + win / 2) / fs
    return (hi - lo + 1) * hop / fs * 1e3, tone, purity, float(10 * np.log10(trace[k] / quiet)), middle


def find(iq, ch, fs, centre_hz, residual_hz=0.0, own=None, max_checks=MAX_CHECKS, until=None):
    """The pulses in one window: a list of dicts with channel, time, level and the measured shape.

    `residual_hz` is how far signals sit from where the session's correction puts them (autocal's own estimate).
    `until` is the moment (time.monotonic) after which no further candidate is examined. `own` is the window's
    own stretch (watch.py); a pulse belongs to the window by its middle, OWN_LATER_S further on."""
    found = []
    pair = getattr(iq, "is_stick_pair", False)
    owned = None if own is None else (own[0] + OWN_LATER_S if own[0] > 0 else own[0], own[1] + OWN_LATER_S)
    # The columns only place a pulse to within one: look a little beyond the line, then decide by the measured middle.
    if until is not None and time.monotonic() >= until:
        return found
    reach = None if owned is None else (owned[0] - 2 * ch.frame_s, owned[1] + 2 * ch.frame_s)
    narrow = tone_candidates(ch, reach, residual_hz=residual_hz)
    pad = PAD_S if narrow is None else LOOK_PAD_S
    for row, start, stop, level in (candidates(ch, owned) if narrow is None else narrow)[:max_checks]:
        if until is not None and time.monotonic() >= until:
            break
        f_hz = float(ch.channel_hz[row])
        target = f_hz + ch.cal_offset_hz(f_hz)
        channel = int(ch.tetra_ch[row])
        source, rate, centre = (iq.source({"tetra_channel": channel, "frequency_hz": f_hz, "tuning_hz": target}) if pair
                                else (iq, fs, centre_hz))
        lo, hi = max(0, int((start - pad) * rate)), min(len(source), int((stop + pad) * rate))
        tune = getattr(source, "tune", None) or examine.tune
        bb, out = tune(source[lo:hi], rate, centre, target)
        wanted = TONE_HZ + residual_hz
        if narrow is None:
            shape = measure(bb, out)
            if shape is None:
                continue
            width, tone, purity = shape
            if not (WIDTH_MS[0] <= width <= WIDTH_MS[1] and purity >= MIN_PURITY and abs(tone - wanted) <= TONE_TOL_HZ):
                continue
            extra = {}
        else:
            shape = look(bb, out, start - lo / rate, stop - lo / rate)
            if shape is None:
                continue
            width, tone, purity, tone_db, middle = shape
            if not (LOOK_MS[0] <= width <= LOOK_MS[1] and purity >= LOOK_PURITY and tone_db >= LOOK_DB
                    and abs(tone - wanted) <= TONE_TOL_HZ):
                continue
            middle += lo / rate
            if owned is not None and not owned[0] <= middle < owned[1]:
                continue
            if any(p["tetra_channel"] == channel and abs(p["middle_s"] - middle) < SAME_PULSE_S for p in found):
                continue
            start, stop = middle - width / 2e3, middle + width / 2e3
            extra = {"tone_db": round(tone_db, 1), "middle_s": middle}
        found.append({"tetra_channel": channel, "frequency_hz": f_hz, "start_s": float(start), "stop_s": float(stop),
                      "level_db": round(level, 1), "width_ms": round(width, 3), "tone_hz": round(tone, 1),
                      "purity": round(purity, 3), **extra})
    return found


# Following a radio already found (standby.py). Its next pulse is due at a known moment, on a known channel, with a
# known tone: one look there, not a search, so the check can be milder than for a pulse alone. Noise has to put a clean
# tone of the radio's own frequency within a millisecond and a half of that moment, in a 2 ms piece.
FOLLOW_DB = 9.0                 # the tone in a 2 ms piece over the quiet level around it (LOOK_DB 13 for a pulse alone)
FOLLOW_PURITY = 0.55
FOLLOW_MS = (0.8, 2.8)
FOLLOW_TONE_HZ = 250.0          # from the radio's tone at its last pulse
FOLLOW_TIME_S = 0.0015          # from where the rhythm puts it
FOLLOW_REACH_S = 0.0025         # the stretch looked at either side of that moment


def grid_level(ch, row, middle_s, residual_hz=0.0):
    """A tone's level at `middle_s` on `row`, as tone_candidates states it (over the whole channel's quiet level), and
    whether the receiver could have made it from something far stronger at that moment; None without fine bins."""
    count = getattr(ch, "fine_count", 0)
    if count != FINE_BINS:
        return None
    place = count // 2 + (TONE_HZ + residual_hz) / ch.fine_hz
    at = int(round(place))
    if not 0 <= at < count:
        return None
    nominal = count // 2 + TONE_HZ / ch.fine_hz
    share = TONE_SHARE * bin_share(place - at) / bin_share(nominal - round(nominal))
    tone = ch.fine_bin(at)
    looks = max(1, int(round(ch.frame_s * ch.fine_hz)))
    middle = (3 * looks - 0.8) / (3 * looks + 0.2)
    with np.errstate(divide="ignore", invalid="ignore"):
        quiet = floors(None, np.median(tone[:, ::3], axis=1) / middle)
        channel_quiet = floors(ch.power, np.percentile(ch.power[:, ::3], 25, axis=1))
    cols = tone.shape[1]
    k0 = max(0, int((middle_s - 0.0015) / ch.frame_s))
    k1 = min(cols, int((middle_s + 0.0015) / ch.frame_s) + 1)
    if k1 <= k0 or not np.isfinite(quiet[row]) or not channel_quiet[row] > 0:
        return None
    power = share * max(float(tone[row, k0:k1].max() - quiet[row]), 1e-12)
    level_db = float(10 * np.log10(power / channel_quiet[row]))
    others = (ch.power[:, k0:k1] / channel_quiet[:, None]).max(axis=1)
    others[max(0, row - 2):row + 3] = 1.0
    second, first = 10 * np.log10(np.maximum(np.partition(others, -2)[-2:], 1.0))
    copy = level_db < first and level_db < max(2 * first + second - PAIR_PRODUCT_DB, 3 * first - OWN_COPY_DB)
    return level_db, copy


def follow(iq, ch, fs, centre_hz, channel, middle_s, tone_hz, residual_hz=0.0):
    """The pulse a known idle radio is due to send on `channel` at `middle_s` (seconds from the window's start), as
    find() reports one (with "followed": True), or None. Only on grids with fine bins: the level is read there."""
    rows = np.flatnonzero(ch.tetra_ch == channel)
    if not len(rows) or getattr(ch, "fine_count", 0) != FINE_BINS:
        return None
    row = int(rows[0])
    f_hz = float(ch.channel_hz[row])
    target = f_hz + ch.cal_offset_hz(f_hz)
    pair = getattr(iq, "is_stick_pair", False)
    source, rate, centre = (iq.source({"tetra_channel": channel, "frequency_hz": f_hz, "tuning_hz": target}) if pair
                            else (iq, fs, centre_hz))
    start, stop = middle_s - FOLLOW_REACH_S, middle_s + FOLLOW_REACH_S
    lo, hi = max(0, int((start - LOOK_PAD_S) * rate)), min(len(source), int((stop + LOOK_PAD_S) * rate))
    if hi - lo < int(0.012 * rate):                    # the window's edge: too little to know the quiet level
        return None
    tune = getattr(source, "tune", None) or examine.tune
    bb, out = tune(source[lo:hi], rate, centre, target)
    shape = look(bb, out, start - lo / rate, stop - lo / rate)
    if shape is None:
        return None
    width, tone, purity, tone_db, middle = shape
    middle += lo / rate
    if not (FOLLOW_MS[0] <= width <= FOLLOW_MS[1] and purity >= FOLLOW_PURITY and tone_db >= FOLLOW_DB
            and abs(tone - tone_hz) <= FOLLOW_TONE_HZ and abs(middle - middle_s) <= FOLLOW_TIME_S):
        return None
    level = grid_level(ch, row, middle, residual_hz)
    if level is None or level[1]:
        return None
    return {"tetra_channel": channel, "frequency_hz": f_hz, "start_s": middle - width / 2e3,
            "stop_s": middle + width / 2e3, "level_db": round(level[0], 1), "width_ms": round(width, 3),
            "tone_hz": round(tone, 1), "purity": round(purity, 3), "tone_db": round(tone_db, 1), "middle_s": middle,
            "followed": True}
