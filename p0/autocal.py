#!/usr/bin/env python3
"""The receiver's frequency error, learned from the bursts the detector recognises (1.9.2).

Every receiver's clock is a little off, and a TETRA channel is 25 kHz wide. Until 1.9.2 the error was measured once,
by `setup.sh car --calibrate`, from the base stations' downlink (390-395 MHz). The ready-made image skipped that step.
It needed a second opening of the receiver, found nothing indoors or in countries with another downlink band, and for
an Airspy it measured at 3 MSPS while the detector runs at 6. On our Airspy it said +9.6 ppm, where the detector's own
matches fit +4.09 (Engineering Log, 3 November and 4 December 2026).

Now the detector learns it while it runs:
  * Each recognised burst carries its carrier offset from the frequency the detector tuned to: `carrier_hz`
    (phy.carrier_frequency), good to 1-2 Hz from 15 dB.
  * Radios hold their frequency to within about 100 Hz of their mast's, and the masts are GPS-disciplined. So the
    median over many radios on many channels is this receiver's own error, measured at exactly the settings the
    detector uses.
  * It is saved per receiver (its kind, serial numbers and sample rate), and the next start uses it. A running
    session never changes its correction.

What a burst must be to count: recognised by the standard rule, 15 dB or more, a carrier figure that agrees between
the burst's two halves to 2 Hz, and not on a band-edge channel. It must also not be on the aircraft channels 190-199,
where a helicopter's Doppler shows as 46-70 Hz (audit/doppler-check-20261117).

Guard rails:
  * Nothing is saved before 20 such bursts on 3 channels. On 7 of our drives (8 to 17 November 2026) this gave
    3.83 to 4.08 ppm, each from 38 to 135 bursts; detection needs it to within a few hundred Hz (1 ppm is 383 Hz).
  * Nothing is saved while the channels disagree by more than 200 Hz.
  * At most 1 ppm of change per session once a learned value exists, and never beyond 30 ppm.

The idle radios' pulses (pulse.py) can be looked for on less: hint(). A user's detector at a fixed place heard 85 strong
bursts a day on one channel and 4 on others, so it never learned and never looked for a pulse (28 December 2026). Any
number of channels will do when the last moments with bursts, each its own five minutes, agree to 200 Hz, and so do
the channels in them; the search allows 500. It takes as many moments as hold ten bursts, three at least. One radio's
call or a rush of wrong bursts is one moment, and there is no hint until it is out of that count. It is for this session's pulses only: never saved, never the correction, never a reason to refuse a match.

The receiver must already be within about ±3 kHz (±8 ppm at 382.5 MHz) for bursts to be recognised at all. An
Airspy, an SDRplay RSP and RTL-SDR sticks with a TCXO are; a stick without one may need `setup.sh car --calibrate`
first. The value saved here then refines it.

SLOT17_LEARN_CALIBRATION=0 switches it off: no learned value is used, and nothing is learned.

    python3 autocal.py            what has been learned, per receiver
"""
import datetime as dt
import json
import math
import os
import statistics
import threading
import time
from collections import deque
from pathlib import Path

HERE = Path(__file__).resolve().parent
# *.local.json: Git ignores it, the installer leaves it, and signed updates never replace it (update.py).
PATH = HERE / "calibration.learned.local.json"
HAND_PATH = HERE / "calibration.local.json"

MIN_SNR_DB = 15.0
MAX_NOISE_HZ = 2.0
AIR_CHANNELS = range(190, 200)
MIN_CHANNELS = 3
MIN_BURSTS = 20
HINT_BURSTS = 10            # the pulse hint: this many bursts in all, from at least the last
HINT_MOMENTS = 3            # this many moments that agree,
MOMENT_S = 300.0            # each with its own stretch of time,
MOMENT_BURSTS = 2           # and at least this many bursts (a lone one counts for nothing)
PER_CHANNEL = 40            # the newest bursts kept per channel, so a drive's drift is followed
MAX_SPREAD_HZ = 200.0
MAX_STEP_PPM = 1.0
LIMIT_PPM = 30.0
# carrier_hz is found modulo a quarter of the symbol rate (18 kHz / 4): its fourth-power start leaves the carrier
# ambiguous by pi/2 a symbol. The training word's own estimate (residual_offset_hz, unambiguous to ±9 kHz but tens
# of Hz noisy) chooses the branch; a burst whose two figures disagree by more than this is left out.
ALIAS_HZ = 4500.0
MAX_BRANCH_GAP_HZ = 400.0
SAVE_EVERY_S = 300
HISTORY = 10
MAX_RECEIVERS = 8


def enabled():
    return os.environ.get("SLOT17_LEARN_CALIBRATION", "1").strip() != "0"


def receiver_key(kind, info, fs):
    """What makes a learned value this receiver's: kind, serial number(s) and sample rate, and for the RTL-SDR pair
    the ppm each stick was set to (their hardware correction, which the learned value comes on top of)."""
    info = info if isinstance(info, dict) else {}
    key = {"kind": str(kind), "sample_rate_hz": int(fs)}
    if kind == "rtlsdr2":
        sticks = [s for s in info.get("sticks") or [] if isinstance(s, dict)]
        key["serials"] = [s.get("serial") for s in sticks]
        key["stick_ppm"] = [s.get("ppm") for s in sticks]
    else:
        key["serials"] = [info.get("serial")]
    return key


def key_text(key):
    return json.dumps(key, sort_keys=True, separators=(",", ":"))


def _read(path):
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}
    return data if isinstance(data, dict) else {}


def _usable_ppm(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value) \
        and abs(value) <= LIMIT_PPM


def learned(key, path=None):
    """The learned entry for this receiver, or None."""
    entry = (_read(path or PATH).get("receivers") or {}).get(key_text(key))
    if isinstance(entry, dict) and _usable_ppm(entry.get("median_ppm")):
        return entry
    return None


class Correction:
    """The correction one session uses, fixed at its start, and where it came from."""

    def __init__(self, ppm, source, key, entry=None):
        self.ppm, self.source, self.key, self.entry = float(ppm), source, key, entry

    def describe(self):
        if self.source == "learned":
            e = self.entry or {}
            return (f"learned by the detector from {e.get('bursts')} bursts on {e.get('channels')} channels, "
                    f"{str(e.get('measured_utc', ''))[:10]}")
        return {"hand": "measured by setup.sh car --calibrate (calibration.local.json); the detector refines it",
                "file": "from calibration.json; the detector refines it",
                "none": "none yet; the detector learns it from strong matches"}.get(self.source, self.source)

    def record(self):
        return {"ppm": round(self.ppm, 3), "source": self.source, "receiver": self.key}


def session_correction(kind, info, fs):
    """The learned value for this receiver if there is one, else the one measured by hand (or the file's), else 0."""
    key = receiver_key(kind, info, fs)
    if enabled():
        entry = learned(key)
        if entry is not None:
            return Correction(entry["median_ppm"], "learned", key, entry)
    from analyze import load_calibration
    ppm = load_calibration()
    source = "hand" if HAND_PATH.exists() else "file" if ppm else "none"
    return Correction(ppm, source, key)


def unwrap(carrier_hz, residual_hz):
    """carrier_hz on the branch the training word's estimate points to, or None if the two don't agree."""
    k = round((residual_hz - carrier_hz) / ALIAS_HZ)
    hz = carrier_hz + k * ALIAS_HZ
    return hz if abs(hz - residual_hz) <= MAX_BRANCH_GAP_HZ else None


def _finite(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)


def burst_offset(hit):
    """(channel, this burst's offset from where it was tuned, in ppm), or (None, why it doesn't count)."""
    if hit.get("confirmed") is not True:
        return None, "not recognised"
    ch = hit.get("tetra_channel")
    if not isinstance(ch, int) or ch in AIR_CHANNELS or hit.get("band_edge"):
        return None, "aircraft or band-edge channel"
    snr = hit.get("peak_snr_db")
    if not hit.get("strength_reliable", False) or not _finite(snr) or snr < MIN_SNR_DB:
        return None, "weaker than 15 dB"
    mb = hit.get("matched_burst")
    if not isinstance(mb, dict) or mb.get("rule") != "standard":
        return None, "not the standard rule"
    c, noise, r = mb.get("carrier_hz"), mb.get("carrier_noise_hz"), mb.get("residual_offset_hz")
    if not (_finite(c) and _finite(noise) and _finite(r)) or noise > MAX_NOISE_HZ:
        return None, "carrier figure too noisy"
    f = hit.get("frequency_hz")
    if not _finite(f) or f <= 0:
        return None, "no frequency"
    hz = unwrap(float(c), float(r))
    if hz is None:
        return None, "carrier and training word disagree"
    return ch, hz / float(f) * 1e6


class Learner:
    """Collects one session's usable bursts and saves what they say. add() is called from the analysis threads,
    save() and status() from the main loop."""

    def __init__(self, correction, session=None, path=None):
        self.correction = correction
        self.session = session
        self.path = Path(path) if path else PATH
        self.per_channel = {}
        self.bursts = 0
        self.moments = deque(maxlen=8)      # [start, its (channel, offset in ppm), how many], for hint()
        self.last = None            # the last estimate, saved or not, for the heartbeat
        self.saved = None
        self._lock = threading.Lock()

    def add(self, hit):
        ch, ppm = burst_offset(hit)
        if ch is None:
            return False
        at = hit.get("burst_mono")          # when it was on the air, not when it was analysed
        at = float(at) if _finite(at) else time.monotonic()
        with self._lock:
            if self.moments and at - self.moments[-1][0] < MOMENT_S:
                self.moments[-1][1].append((ch, ppm))
                self.moments[-1][2] += 1
            else:
                # A lone burst makes no moment: the next one may start where it ended.
                if self.moments and self.moments[-1][2] < MOMENT_BURSTS:
                    self.moments.pop()
                self.moments.append([at, deque([(ch, ppm)], maxlen=PER_CHANNEL), 1])
            self.per_channel.setdefault(ch, deque(maxlen=PER_CHANNEL)).append(ppm)
            self.bursts += 1
        return True

    def estimate(self):
        """What this session's bursts say, or None while there aren't enough or they disagree."""
        with self._lock:
            medians = [statistics.median(v) for v in self.per_channel.values() if v]
            bursts = self.bursts
        if len(medians) < MIN_CHANNELS or bursts < MIN_BURSTS:
            return None
        residual = statistics.median(medians)
        spread_hz = 1.4826 * statistics.median(abs(m - residual) for m in medians) * 382.5
        if spread_hz > MAX_SPREAD_HZ:
            return None
        applied = self.correction.ppm
        new = applied + residual
        if self.correction.source == "learned":
            new = min(applied + MAX_STEP_PPM, max(applied - MAX_STEP_PPM, new))
        if abs(new) > LIMIT_PPM:
            return None
        self.last = {"ppm": round(new, 3), "residual_hz": round(residual * 382.5, 1), "bursts": bursts,
                     "channels": len(medians), "spread_hz": round(spread_hz, 1)}
        return self.last

    def hint(self):
        """Where the idle radios' pulses should be, in Hz from the session's correction, or None. See the top of this file."""
        with self._lock:
            supported = [(list(m[1]), m[2]) for m in self.moments if m[2] >= MOMENT_BURSTS]
        last = supported[-HINT_MOMENTS:]
        while sum(n for _, n in last) < HINT_BURSTS and len(last) < len(supported):
            last = supported[-len(last) - 1:]
        if len(last) < HINT_MOMENTS or sum(n for _, n in last) < HINT_BURSTS:
            return None
        middles, channels = [], {}
        for bursts, _ in last:
            offsets = [ppm for _, ppm in bursts]
            for ch, ppm in bursts:
                channels.setdefault(ch, []).append(ppm)
            middle = statistics.median(offsets)
            if 1.4826 * statistics.median(abs(o - middle) for o in offsets) * 382.5 > MAX_SPREAD_HZ:
                return None
            middles.append(middle)
        # A channel that says otherwise in every moment is outvoted in each, and unseen in their middles.
        heard = [statistics.median(v) for v in channels.values() if len(v) >= MOMENT_BURSTS]
        if any((max(m) - min(m)) * 382.5 > MAX_SPREAD_HZ for m in (middles, heard) if m):
            return None
        return round(statistics.median(middles) * 382.5, 1)

    def save(self, now=None):
        """Write the estimate for this receiver, keeping other receivers' entries. Returns what was written."""
        est = self.estimate()
        if est is None:
            return None
        utc = dt.datetime.fromtimestamp(now if now is not None else dt.datetime.now(dt.timezone.utc).timestamp(),
                                        dt.timezone.utc).isoformat(timespec="seconds")
        data = _read(self.path)
        receivers = data.get("receivers") if isinstance(data.get("receivers"), dict) else {}
        k = key_text(self.correction.key)
        before = receivers.get(k) if isinstance(receivers.get(k), dict) else {}
        history = [h for h in before.get("history") or [] if isinstance(h, dict)]
        if history and self.session is not None and history[-1].get("session") == self.session:
            history.pop()                        # one line per session: a later save in it replaces its own
        history.append({"session": self.session, "utc": utc, "ppm": est["ppm"], "bursts": est["bursts"],
                        "channels": est["channels"]})
        receivers[k] = {"receiver": self.correction.key, "median_ppm": est["ppm"], "measured_utc": utc,
                        "bursts": est["bursts"], "channels": est["channels"], "spread_hz": est["spread_hz"],
                        "residual_hz": est["residual_hz"], "started_from_ppm": round(self.correction.ppm, 3),
                        "started_from": self.correction.source, "history": history[-HISTORY:]}
        if len(receivers) > MAX_RECEIVERS:
            newest = sorted(receivers, key=lambda r: str(receivers[r].get("measured_utc", "")))[-MAX_RECEIVERS:]
            receivers = {r: receivers[r] for r in newest}
        import recording
        recording.atomic_json(self.path, {
            "schema_version": 1, "receivers": receivers,
            "note": "Each receiver's frequency error, learned by the detector from the bursts it recognised "
                    "(autocal.py). Used from the next start. Delete this file to start again from 0."})
        self.saved = est
        return est

    def status(self):
        with self._lock:
            bursts, channels = self.bursts, len(self.per_channel)
        hint = self.hint()
        return {**self.correction.record(), "learning": {"bursts": bursts, "channels": channels,
                                                          "estimate": self.last, "saved": self.saved,
                                                         "pulse_hint_hz": hint}}


def main():
    data = _read(PATH)
    receivers = data.get("receivers") or {}
    if not receivers:
        print("Nothing learned yet: the detector learns the receiver's frequency from strong matches during a drive.")
        return 0
    for entry in receivers.values():
        r = entry.get("receiver") or {}
        print(f"{r.get('kind')} {', '.join(str(s) for s in r.get('serials') or [])} at "
              f"{(r.get('sample_rate_hz') or 0) / 1e6:g} MSPS: {entry.get('median_ppm'):+.3f} ppm, "
              f"from {entry.get('bursts')} bursts on {entry.get('channels')} channels, {entry.get('measured_utc')}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
