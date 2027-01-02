#!/usr/bin/env python3
"""The RTL-SDR pair in the Raspberry Pi 4 mode (1.9.14): each stick analysed at its own rate, without the join.

Why: on a Raspberry Pi 4, joining the two sticks into one 6 MSPS stream (rtl_combine.py) takes more than a whole
core: 1.09 s of CPU per second of signal with nothing else running, about 1.6 s beside the analysis. Spreading it
over cores gained nothing (1.06 s on two, 1.17 on four): the Pi 4's memory is the limit, not its cores. A Pi 4 user's
detector analysed 61 % of the time (Engineering Log, 6 December 2026). Here nothing is joined:

  * receiver_rtlsdr.py (`split`) puts both sticks' aligned bytes into the ring as they come, four bytes to a
    position: stick A's I and Q, then stick B's (FORMAT, `pack`). The ring's positions count at the sticks' rate.
  * A window (`Window`) keeps those bytes and converts only what is asked of it. The analysis reads a quarter of the
    bytes the joined int16 had, over 5.12 instead of 6 million samples a second:
      - the channel grid (`grid`), per stick at its own rate, straight from the bytes a few frames at a time:
        2.5 kHz bins, ten to a channel, frames of 0.4 ms averaged in pairs into 0.8 ms columns. Stick A gives
        channels 0 to 99, stick B 100 to 199: the join hands over between them, at 382.5 MHz. The joined grid at
        6 MSPS has 3.125 kHz bins, eight to a channel, and 0.64 ms columns. detect.py works in seconds and against
        each channel's own noise, so it takes either; the power is scaled to read as the joined grid's.
      - the recognition gets the stick that holds the candidate's channel (`source`): only the stretches it checks
        are converted, at the stick's rate and centre, and examine.tune_rational brings them to exactly 75 kHz.
      - the input level (`health`): both sticks' samples added together, which has the power the joined stream had.
  * The shortest candidate (`MIN_BURST_S`): what the joined grid lets through, 4.48 ms, not detect.MIN_BURST_S
    itself. detect.py counts whole columns: 4.0 ms is seven of the joined grid's 0.64 ms columns (4.48 ms) but five
    of these 0.8 ms ones (4.0 ms), so 1.9.14 also passed pulses of 3.2 to 4 ms that the join never had. On a Pi 4
    user's band edge that was 16,562 candidates in 100 minutes, none of them TETRA, with the checking busy and 1.1 GB
    of recordings (7 December 2026). From 1.9.16 a candidate here needs six columns, 4.8 ms.
  * Each stick's DC spike, at its own centre (12.5 kHz from channels 49/50 and 149/150), which the join left out:
    the window's own mean I and Q of each stick are taken off instead of 127.5, measured over DC_BLOCKS stretches
    of one FFT length each. Not over every nth sample: a steady carrier at a multiple of the rate / n folds onto
    0 Hz there, and one at 160 kHz put the mean of every 32nd sample 38 counts out (found in review, 6 December
    2026; every 61st, as first written, failed the same way at 125.9 kHz). A stretch of one FFT length has its
    zeros on every 2.5 kHz bin, so no carrier on the channel raster moves it (under 0.1 count in the same test).

Only with the RTL pair and only in the Raspberry Pi 4 mode (watch.py). A Raspberry Pi 5 and every other computer
keep the join; an Airspy or an RSP has nothing to join.
"""
import math

import numpy as np
from scipy import fft as sfft

import channelize as CZ
import detect
import examine

FORMAT = "rtl_pair_u8"
LAYOUT = "per position: stick A's I and Q, then stick B's I and Q; unsigned bytes, 127.5 is zero"
HALF_HZ = 1.25e6               # each stick's share of the band: its centre +- 1.25 MHz (rtl_combine.STICK_OFFSET)
BINS = 10                      # FFT bins per 25 kHz channel: 2.5 kHz bins at 2.56 and at 2.88 MS/s
PAIR = 2                       # FFT frames averaged into one column (0.8 ms)
CHUNK = 32                     # frames transformed at a time: in the cache (a multiple of four: slowmode.join_int16)
DC_BLOCKS = 16                 # the DC estimate: 16 stretches of one FFT length, spread over the window (2 %)
JOINED_FFT = 1920              # the joined grid's FFT at 6 MSPS (240 channels of 8 bins): the power's reference
JOINED_FRAME_S = PAIR * JOINED_FFT / 6e6   # the joined grid's column, 0.64 ms
# The shortest candidate the joined grid lets through: detect.MIN_BURST_S in whole 0.64 ms columns, 7 = 4.48 ms.
MIN_BURST_S = math.ceil(detect.MIN_BURST_S / JOINED_FRAME_S - 1e-9) * JOINED_FRAME_S


def pack(raw_a, raw_b):
    """The two sticks' interleaved uint8 I/Q, the same length, as ring frames: A_I, A_Q, B_I, B_Q, viewed as the
    int16 pairs the ring holds (the bytes are only stored there, never read as numbers)."""
    a, b = np.ascontiguousarray(raw_a, np.uint8), np.ascontiguousarray(raw_b, np.uint8)
    if len(a) != len(b) or len(a) % 2:
        raise ValueError("both sticks need the same whole number of I/Q pairs")
    # Each I/Q pair moved as one 16-bit unit: the same bytes in the same order on any computer, and about 14 times
    # faster than two bytes at a time (found in review, 6 December 2026: this runs on the receiver's thread).
    out = np.empty((len(a) // 2, 2), np.uint16)
    out[:, 0] = a.view(np.uint16)
    out[:, 1] = b.view(np.uint16)
    return out.reshape(-1).view(np.int16)


def unpack(frames16):
    """Ring frames back to the two sticks' interleaved uint8 I/Q (for tools and tests)."""
    f = np.ascontiguousarray(frames16).view(np.uint8).reshape(-1, 4)
    return f[:, 0:2].reshape(-1).copy(), f[:, 2:4].reshape(-1).copy()


class Layout:
    """The session's pair: the sticks' rate and centres, the band's centre, and one stick's full scale in the
    joined stream's int16 (receiver_rtlsdr.OUT_GAIN), so levels read as they did with the join."""

    def __init__(self, rate, centres, centre_hz, gain):
        self.rate = int(rate)
        self.centres = tuple(float(c) for c in centres)
        self.centre_hz = float(centre_hz)
        self.scale = np.float32(float(gain) / 127.5)
        n = self.rate * BINS / CZ.CHANNEL_HZ
        if abs(n - round(n)) > 1e-9:
            raise ValueError(f"{self.rate} S/s doesn't give {BINS} whole FFT bins to a 25 kHz channel")
        self.n_fft = int(round(n))
        self.fine_hz = self.rate / self.n_fft
        self.frame_s = PAIR * self.n_fft / self.rate
        base = CZ.raster_base(self.centre_hz)
        self.sticks = []                              # per stick: (channel numbers, their first bin after the shift)
        for c in self.centres:
            chans = [j for j in range(CZ.CHANNELS) if abs(base + j * CZ.CHANNEL_HZ - c) < HALF_HZ]
            if not chans:
                raise ValueError(f"no channel within {HALF_HZ / 1e6:g} MHz of {c / 1e6:g} MHz")
            first = (base + chans[0] * CZ.CHANNEL_HZ - c) / self.fine_hz
            start = int(round(first)) - BINS // 2 + self.n_fft // 2
            if abs(first - round(first)) > 1e-6 or start < 0 or start + BINS * len(chans) > self.n_fft:
                raise ValueError(f"the channels around {c / 1e6:g} MHz don't fall on whole bins")
            if chans != list(range(chans[0], chans[-1] + 1)):
                raise ValueError("a stick's channels must be consecutive")
            self.sticks.append((np.array(chans), start))
        every = [int(j) for chans, _ in self.sticks for j in chans]
        if every != list(range(every[0], every[-1] + 1)):
            # A centre that puts a channel exactly on the boundary of both shares (382.5125 MHz) left it out
            # (found in review, 6 December 2026): watch.sticks_apart keeps the join for it.
            raise ValueError("the sticks' shares leave a channel out or hold one twice")
        # The window, with one stick's int16 scale and the joined grid's FFT length folded in: the power then reads
        # as channelize.channelise's of the joined stream (a tone's |FFT|^2 grows with the square of the length).
        # 1 / sqrt(PAIR) too, so that adding a pair of frames' powers gives their mean.
        hann = (np.hanning(self.n_fft).astype(np.float64) * float(self.scale) * (JOINED_FFT / self.n_fft)
                / np.sqrt(PAIR))
        self.window = hann.astype(np.float32)[:, None]   # (n_fft, 1): the same for I and Q
        # The same for A_I, A_Q, B_I, B_Q side by side: multiplied along contiguous memory, which a (n_fft, 1)
        # operand broadcast over four columns isn't (found in review: about 11 times faster on the development PC).
        self.window4 = np.ascontiguousarray(np.repeat(self.window, 4, axis=1))
        # Bins after the shift that puts 0 Hz in the middle: channel j's ten bins start at start + 10 (j - first).
        self.index = [(np.arange(start, start + BINS * len(chans)) - self.n_fft // 2) % self.n_fft
                      for chans, start in self.sticks]
        self._osc = {}

    def oscillators(self, cal_ppm):
        """One frame's correction of the receiver's frequency error, as channelise applies it: [n_fft, stick], each
        stick's at its own centre. None without a correction."""
        if not cal_ppm:
            return None
        key = float(cal_ppm)
        osc = self._osc.get(key)
        if osc is None:
            t = np.arange(self.n_fft)[:, None] / self.rate
            offsets = np.array(self.centres)[None, :] * key * 1e-6
            osc = np.exp(-2j * np.pi * offsets * t).astype(np.complex64)
            self._osc = {key: osc}                        # one session, one correction at a time; never grows
        return osc

    @property
    def chunk(self):
        """Frames transformed at a time (session.json's slow_computer.grid_frames)."""
        return CHUNK

    def stick_of(self, channel=None, frequency_hz=None):
        """0 for stick A, 1 for B: the one whose share holds this channel (or, failing that, the nearest centre)."""
        if channel is not None:
            for s, (chans, _) in enumerate(self.sticks):
                if chans[0] <= int(channel) <= chans[-1]:
                    return s
        if frequency_hz is not None:
            return int(np.argmin([abs(float(frequency_hz) - c) for c in self.centres]))
        raise ValueError(f"channel {channel!r} is in neither stick's share")

    def recording(self):
        """What a recording of ring frames says about them (pipeline.py, marking.py)."""
        return {"format": FORMAT, "layout": LAYOUT, "sample_rate_hz": self.rate, "centre_hz": self.centre_hz,
                "stick_centres_hz": list(self.centres)}


class Window:
    """One analysis window of the pair: the ring frames, converted only where asked."""

    is_stick_pair = True                              # pipeline.py tells this from a complex64 window by it

    def __init__(self, frames16, layout):
        self.raw = np.ascontiguousarray(frames16, np.int16)
        if len(self.raw) % 2:
            raise ValueError("ring frames come as pairs of int16")
        self.frames = self.raw.view(np.uint8).reshape(-1, 4)
        self.layout = layout
        self._dc = [None, None]

    def __len__(self):
        return len(self.frames)

    def dc(self, s):
        """Stick s's mean I and Q over this window: its DC, which is taken off in place of 127.5 (see the top)."""
        if self._dc[s] is None:
            n, total = self.layout.n_fft, len(self.frames)
            if total >= n:
                starts = np.linspace(0, total - n, DC_BLOCKS).astype(int)
                pick = np.concatenate([self.frames[i:i + n, 2 * s:2 * s + 2] for i in starts])
            else:
                pick = self.frames[:, 2 * s:2 * s + 2]
            self._dc[s] = (pick.mean(axis=0, dtype=np.float64).astype(np.float32) if len(pick)
                           else np.full(2, 127.5, np.float32))
        return self._dc[s]

    def _convert(self, s, block):
        out = np.empty(block.shape, np.float32)
        np.subtract(block, self.dc(s), out=out)
        out *= self.layout.scale
        return out.view(np.complex64).reshape(-1)

    def samples(self, s, lo, hi):
        """Stick s's samples lo to hi as complex64, on the joined stream's int16 scale."""
        return self._convert(s, self.frames[lo:hi, 2 * s:2 * s + 2])

    def health(self, step=32):
        """Every `step`th position of both sticks, added: for diagnostics.signal_health, which then sees the power
        of the whole band as it did in the joined stream (each stick's half of it, together)."""
        a = self._convert(0, self.frames[::step, 0:2])
        a += self._convert(1, self.frames[::step, 2:4])
        # Within int16, as the joined stream was: a stick at its rail with its DC far from 127.5 could add up past
        # 32767, which diagnostics.signal_health takes for a corrupt block and the window was dropped (found in
        # review, 6 December 2026). Clipped, it reads as saturating, as it would joined.
        f = a.view(np.float32)
        np.clip(f, -32768.0, 32767.0, out=f)
        return a

    def source(self, hit):
        """(samples, rate, centre) for recognising this candidate: the stick whose share holds its channel."""
        s = self.layout.stick_of(hit.get("tetra_channel"), hit.get("frequency_hz"))
        return StickView(self, s), float(self.layout.rate), self.layout.centres[s]

    def grid(self, cal_ppm=None):
        """The channel grid of both sticks as one channelize.Channelised: 200 rows, 0.8 ms columns."""
        lay = self.layout
        if cal_ppm is None:
            cal_ppm = CZ._SESSION_PPM if CZ._SESSION_PPM is not None else CZ.load_calibration()
        powers, occupancy, chans_all, hz_all = [], [], [], []
        base = CZ.raster_base(lay.centre_hz)
        both = self._powers(cal_ppm)
        for s, (chans, _) in enumerate(lay.sticks):
            p = both[s]                                                     # [columns, the share's bins]
            pf = p.reshape(p.shape[0], len(chans), BINS)
            pchan = pf.sum(axis=2)
            occupancy.append(CZ._occupancy_hz(pf, pchan, BINS))
            powers.append(pchan.T)
            chans_all.append(chans)
            hz_all.append(base + chans * CZ.CHANNEL_HZ)
        ch = CZ.Channelised(np.ascontiguousarray(np.concatenate(powers)), np.concatenate(hz_all).astype(float),
                            np.concatenate(chans_all).astype(int), lay.frame_s, lay.centre_hz, float(lay.rate),
                            occupancy_hz=np.concatenate(occupancy).astype(np.float32), cal_ppm=cal_ppm)
        ch.min_burst_s = MIN_BURST_S                    # six 0.8 ms columns, not five (1.9.16)
        ch.seam_row = len(lay.sticks[0][0])             # where the second stick's channels, with its own gain, begin
        return ch

    def _powers(self, cal_ppm):
        """Each stick's |FFT|^2 in its channels' bins, frames averaged in pairs: per stick [columns, bins], from the
        bytes CHUNK frames at a time. Both sticks together: the bytes are read in order and turned into numbers in
        one cast, half the time of one stick after the other on the development PC. Only the channels' bins leave
        the loop, while the chunk is still in the cache: the whole spectrum of a window is 3.2 MB, three times a
        Raspberry Pi 4's cache, and taking the bins out of it afterwards read it from memory twice (found in
        review, 6 December 2026)."""
        lay = self.layout
        n = lay.n_fft
        usable = (len(self.frames) // n // PAIR) * PAIR
        out = [np.empty((usable // PAIR, len(idx)), np.float32) for idx in lay.index]
        if usable == 0:
            return out
        src = self.frames[:usable * n].reshape(usable, n, 4)
        # Each stick's DC as a whole frame of it, so the subtraction runs along contiguous memory too.
        dc = np.ascontiguousarray(np.broadcast_to(np.concatenate((self.dc(0), self.dc(1))), (n, 4)))
        osc = lay.oscillators(cal_ppm)
        # With a correction, the window and the oscillator in one complex multiply (found in review: one pass less).
        shaped = None if osc is None else (lay.window * osc).astype(np.complex64)
        buf = np.empty((CHUNK, n, 4), np.float32)
        re2 = np.empty((CHUNK, n, 2), np.float32)
        im2 = np.empty((CHUNK, n, 2), np.float32)
        for f0 in range(0, usable, CHUNK):
            k = min(CHUNK, usable - f0)                                     # even: CHUNK and usable are
            b = buf[:k]
            b[...] = src[f0:f0 + k]                                         # bytes to numbers
            b -= dc                                                         # each stick's DC off
            xs = b.view(np.complex64)                                       # [k, n, stick]
            if shaped is None:
                b *= lay.window4                                            # window and scale, I and Q alike
            else:
                xs *= shaped                                                # ... and the correction
            spec = sfft.fft(xs, axis=1, workers=1, overwrite_x=True)
            pw, pi = re2[:k], im2[:k]
            np.square(spec.real, out=pw)
            np.square(spec.imag, out=pi)
            pw += pi
            pr = pw[0::2]
            pr += pw[1::2]                                                  # each pair of frames: their mean
            c0 = f0 // PAIR
            for s, idx in enumerate(lay.index):
                np.take(pr[:, :, s], idx, axis=1, out=out[s][c0:c0 + k // PAIR], mode="clip")
        return out


class StickView:
    """One stick of a window for confirmation.confirm: its length, and slices converted when they are taken."""

    tune = staticmethod(examine.tune_rational)        # the stick's rate isn't a whole multiple of 75 kHz

    def __init__(self, window, s):
        self.window, self.s = window, s

    def __len__(self):
        return len(self.window)

    def __getitem__(self, key):
        if not isinstance(key, slice) or key.step not in (None, 1):
            raise TypeError("a stick's samples are taken in plain slices")
        lo, hi, _ = key.indices(len(self))
        return self.window.samples(self.s, lo, max(lo, hi))
