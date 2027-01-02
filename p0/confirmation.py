"""Bounded per-burst confirmation with replayable narrowband evidence.

Only small regions around candidate bursts are mixed from wideband IQ. Silence
between events costs neither full-rate mixing nor training search. Offsets and
sample rates are recorded so re-examination uses the identical data and policy.
"""
import time

import numpy as np

import examine
import phy

PAD_S = 0.006
MAX_BURSTS = 6
SLOT_S = 255 / 18000


def burst_pairs(hit):
    """The (start, stop) times that may be inspected, in the order `intervals` returns them."""
    pairs = hit.get("burst_intervals_s")
    if not pairs:
        first = float(hit.get("first_s", 0))
        duration = float(hit.get("median_burst_ms", 14)) / 1000
        pairs = [(first, first + duration)]
        last = float(hit.get("last_s", first))
        if last > first + duration:
            pairs.append((last, last + duration))
    expanded = []
    for a, b in pairs:
        if np.isfinite(a) and np.isfinite(b) and 0 < b - a <= 4 * SLOT_S + .004:
            expanded.append((a, b))
    if len(expanded) > MAX_BURSTS:
        # Bursts away from a broadband moment are kept before the ones inside it.
        shared = set(hit.get("coincident_burst_starts_s") or ())
        strongest = _strongest(hit, expanded)
        clean = [p for p in expanded if p[0] not in shared]
        if shared and 0 < len(clean) < len(expanded):
            rest = [p for p in expanded if p[0] in shared]
            expanded = sorted(_spread(clean, MAX_BURSTS) + _spread(rest, MAX_BURSTS - min(len(clean), MAX_BURSTS)))
        else:
            # Even coverage in time.
            expanded = _spread(expanded, MAX_BURSTS)
        if strongest is not None and strongest not in expanded:
            expanded = sorted(expanded[:-1] + [strongest])
    return expanded


def peaks(hit):
    """{burst start: its peak in dB}, for hits that carry them (detect.py, since 1.10.0)."""
    levels = hit.get("burst_peaks_db") or []
    pairs = hit.get("burst_intervals_s") or []
    return {a: p for (a, _), p in zip(pairs, levels)} if len(levels) == len(pairs) else {}


def _strongest(hit, pairs):
    """The strongest burst that isn't in a broadband moment, or None when no levels are known."""
    level, shared = peaks(hit), set(hit.get("coincident_burst_starts_s") or ())
    own = [p for p in pairs if p[0] in level and p[0] not in shared]
    return max(own, key=lambda p: level[p[0]]) if own else None


def _spread(items, count):
    if count <= 0:
        return []
    if len(items) <= count:
        return list(items)
    return [items[k] for k in np.unique(np.linspace(0, len(items) - 1, count, dtype=int))]


def intervals(hit, fs, size):
    return [(max(0, int((a - PAD_S) * fs)), min(size, int((b + PAD_S) * fs)))
            for a, b in burst_pairs(hit)]


def confirm(iq, fs, centre_hz, hit, selected_index=None, features=True):
    """Mutate a hit with the decision; return its small narrowband recording.

    The decision requires physical-layer evidence. The legacy spectral score is
    retained as diagnostic metadata, never sufficient to trigger an alert; without `features` it isn't measured.
    """
    began = time.monotonic()
    hit.pop('matched_burst', None)
    chunks, segments, reports = [], [], []
    target = float(hit.get("tuning_hz") or hit["frequency_hz"])
    cursor, rate = 0, examine.CHANNEL_FS
    regions = intervals(hit, fs, len(iq))
    if selected_index is not None:
        regions = regions[selected_index:selected_index + 1]
    # One RTL-SDR stick in the Raspberry Pi 4 mode (rtl_split.StickView) brings its own: its rate isn't a whole
    # multiple of the 75 kHz the recognition works at. Every other source is an array and uses examine.tune.
    tune = getattr(iq, "tune", None) or examine.tune
    for lo, hi in regions:
        if hi <= lo:
            continue
        bb, rate = tune(iq[lo:hi], fs, centre_hz, target)
        r = examine.analyse(bb, rate, features=features)
        spans = _own_spans(hit, lo / fs, rate, len(bb)) if HINT and not r["accepted"] else []
        _look_at_spans(r, bb, rate, spans)
        matched = [b for b in r['phy']['bursts'] if b['accepted']]
        if matched and 'matched_burst' not in hit:
            # The strongest matched envelope, never an unrelated energy burst that happens to be near.
            for burst in [max(matched, key=lambda b: _power(bb, b))]:
                hit['matched_burst'] = {
                    'start_s': lo / fs + burst['start_sample'] / rate,
                    'stop_s': lo / fs + burst['stop_sample'] / rate,
                    'training': burst['training'],
                    'rule': burst.get('rule'),
                    'residual_offset_hz': burst.get('residual_offset_hz'),
                    # Whole-burst carrier offset and its noise (phy.carrier_frequency); a record, not evidence.
                    'carrier_hz': burst.get('carrier_hz'),
                    'carrier_noise_hz': burst.get('carrier_noise_hz'),
                    'timing_basis': 'matched narrowband envelope',
                }
        reports.append(r)
        chunks.append(bb)
        segments.append({"offset": cursor, "count": len(bb),
                         "window_start_sample": lo, "window_stop_sample": hi})
        if spans:
            segments[-1]["looked_at"] = spans       # so that `replay` can take the same second look
        cursor += len(bb)
    accepted = any(r["accepted"] for r in reports)
    best = max(reports, key=lambda r: (r["accepted"],
               max((b["correlation"] * b["modulation_coherence"] for b in r["phy"]["bursts"]), default=0)), default=None)
    hit["confirmed"] = accepted
    hit["classification"] = "tetra_training_match" if accepted else "unconfirmed_rf_candidate"
    hit["confirm"] = {"method": "short-burst-phy-v2", "accepted": accepted,
                      "segments": len(segments), "seconds": round(time.monotonic() - began, 4),
                      "phy": [r["phy"] for r in reports]}
    if best and features:
        hit["confirm"].update({"signatures": best["signatures_present"],
                              "occ_bw_khz": best["occ_bw_khz"],
                              "spectral_peak_excess_db": best["peak_snr_db"]})
    samples = np.concatenate(chunks).astype(np.complex64, copy=False) if chunks else np.empty(0, np.complex64)
    return samples, {"format": "complex64_le", "sample_rate_hz": rate,
                     "tuning_hz": target, "segments": segments,
                     "original_sample_rate_hz": fs, "centre_hz": centre_hz}


HINT = True


def _own_spans(hit, began_s, rate, size):
    """[start, stop] in the narrowband samples of the candidate's own intervals, as the power grid saw them."""
    spans = []
    for a, b in burst_pairs(hit):
        start, stop = int((a - began_s) * rate), int((b - began_s) * rate)
        if start >= 0 and stop <= size and abs(a - began_s - PAD_S) < 1e-3 and 0.004 <= b - a <= 0.016:
            spans.append([start, stop])
    return spans


def _look_at_spans(report, bb, rate, spans):
    """Those intervals, when the envelopes found in `bb` gave no match."""
    for start, stop in spans:
        e = phy.inspect_burst(bb, rate, start, stop)
        if e["accepted"]:
            e["second_look"] = True
            report["phy"]["bursts"].append(e)
            report["phy"].update(accepted=True, matched_bursts=1)
            report["accepted"] = True


def _power(bb, burst):
    return float(np.mean(np.abs(bb[burst['start_sample']:burst['stop_sample']]) ** 2))


def replay(samples, metadata):
    """Re-evaluate each saved segment separately (no artificial join edges), with the same second look as live.

    Recordings from before 1.13.2 don't say where that look was, so a match that needed it isn't found again there.
    """
    decisions, rate = [], metadata["sample_rate_hz"]
    for segment in metadata["segments"]:
        lo, n = segment["offset"], segment["count"]
        r = examine.analyse(samples[lo:lo + n], rate)
        if not r["accepted"]:
            _look_at_spans(r, samples[lo:lo + n], rate, segment.get("looked_at") or [])
        decisions.append(r["accepted"])
    return any(decisions)
