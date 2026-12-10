#!/usr/bin/env python3
"""Offline installation checks. Never opens the SDR, starts a service or sends messages. When the check at the
start of a drive fails, it fetches a signed release for the next start (1.9.9, see update.fetch_after_failed_check)."""
import argparse
import ast
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys
import time
import unittest


REQUIRED_TESTS = ("test_detection.py", "test_local_config.py", "test_health.py", "test_notifications.py", "test_phy.py",
                  "test_reliability.py", "test_runtime.py", "test_review_fixes.py", "test_receivers.py",
                  "test_rtlsdr.py", "test_autocal.py", "test_rtl_split.py")
MIN_TESTS = 70

# --tests-if-changed, for the start of every drive. Until 1.2.8 each start ran the whole suite (32 to 34 s
# on the car computer) before the receiver opened, ready 44 s after power and 76 s after an update -
# re-testing files that had already passed. Now a full pass records a fingerprint of everything the
# tests depend on; a start whose tree has that fingerprint runs SMOKE_TESTS (about 3 s) and the cheap
# configuration checks, and every FULL_EVERY-th such start runs the full suite anyway. Any changed byte,
# library version or machine means the full suite. Counted in starts, not days: the car computer has
# no clock it can trust at boot.
SMOKE_TESTS = (
    "test_detection.DetectionTests.test_saved_field_decisions_replay_exactly",
    "test_phy.RecognitionTests.test_a_strong_burst_is_matched_by_the_standard_rule",
    "test_reach.FullBandTests.test_two_hundred_channels",
    "test_reach.TwoStageTuneTests.test_same_samples_as_the_direct_path",
    "test_coherent.CoherentRuleTests.test_limits_as_chosen",
    "test_coherent.CoherentRuleTests.test_normal_sequence_two_is_the_conjugate_of_sequence_one",
    "test_carrier.StartupGraceTests.test_startup_loss_is_not_a_fault_and_keeps_the_threads",
    "test_health.HealthTests.test_atomic_summary_preserves_previous_on_failed_replace",
)
FULL_EVERY = 20
# A computer whose full suite takes longer than this keeps to the smoke test at the start of a drive while its
# tree is unchanged. The 20th-start re-run would hold the start for minutes (a Raspberry Pi 4: 4 to 10 minutes,
# found 4 December 2026), and with a service from before 1.9.3 it ran past the 200 s start limit, so the detector
# never started again: the killed run recorded nothing, and the next start tried the same. Any change in the tree
# still means the full suite.
FULL_AT_START_MAX_S = 120
# The updater's copy leaves the slowest tests out (SLOT17_UPDATE_TEST): 0.36 of the full suite's time on the
# development PC (28.1 of 77.1 s, 4 December 2026). By 1.9.11 it had grown to 0.63 (50 of 80 s), because one test
# ran a whole copy check inside the copy; a Raspberry Pi 5 then ran past the 70 s limit. 1.9.12 leaves that test out
# of the copy, and audit/publish_release.py refuses a release whose copy takes more than half the full time.
UPDATE_SHARE = 0.4

# Tests that send samples through the live pipeline against the clock: besides the code, they check that this
# computer keeps up in real time. The detector gives each window's candidates at most 90 % of the window and leaves
# what it can't finish (pipeline.py), so on a slower computer these fail with the code right. A Raspberry Pi 4
# failed one to four of them on 4 December 2026 (243 s for the suite, against 77 s on the development PC), and
# its install stopped. On the Pi the code has passed every check before its release, so a failure among these
# only says the computer is slow: a note, not an error. --strict (the release checks and CI) keeps them errors.
# scripts/build_image.sh leaves the same tests out under emulation (tests/test_preflight_start.py compares).
REALTIME_TESTS = (
    "test_own_burst.GeneratedSignal.test_a_real_burst_beside_a_broadband_spike_is_inspected_first_and_matched",
    "test_overlap.OverlappingWindows.test_every_burst_is_recognised_exactly_once_at_its_time",
    "test_overlap.OverlappingWindows.test_the_old_windows_lost_the_burst_on_their_edge",
    "test_update.RealChecks.test_the_real_offline_checks_refuse_a_release_that_breaks_the_detector",
    "test_update.RealChecks.test_every_test_module_loads_in_the_copy_the_updater_tests",
    "test_receivers.WholeDetectorOnAnRsp1b.test_bursts_through_the_rsp1b_path_are_recognised",
    "test_rtlsdr.Threads.test_a_stream_and_a_clean_end",
    "test_rtlsdr.WholeDetectorOnAnRtlPair.test_bursts_across_both_halves_are_recognised",
    "test_rtl_split.WholeDetector.test_bursts_on_both_sticks_are_recognised_without_a_join",
    "test_rtl_split.WholeDetector.test_a_raspberry_pi_5_still_joins",
    "test_rtlsdr.BiasT.test_watch_passes_the_setting_on",
)


def state_file():
    """Where the record of the last full pass lives: outside the tree, so a tested copy and the installed
    tree share it (SLOT17_STATE_DIR, else ~/.local/state/slot17)."""
    base = os.environ.get("SLOT17_STATE_DIR") or str(Path.home() / ".local" / "state" / "slot17")
    return Path(base) / "preflight-tested.json"


def fingerprint(root):
    """SHA-256 over every file the tests read (p0/ and tests/, without caches) and the runtime they ran on."""
    import numpy
    import scipy
    h = hashlib.sha256()
    for folder in ("p0", "tests"):
        for path in sorted((root / folder).rglob("*")):
            if not path.is_file() or "__pycache__" in path.parts or path.suffix in (".pyc", ".updating"):
                continue
            h.update(path.relative_to(root).as_posix().encode() + b"\0")
            h.update(hashlib.sha256(path.read_bytes()).digest())
    h.update(f"python {platform.python_version()} numpy {numpy.__version__} scipy {scipy.__version__} "
             f"{platform.machine()}".encode())
    return h.hexdigest()


def read_record():
    try:
        record = json.loads(state_file().read_text(encoding="utf-8"))
        return record if isinstance(record, dict) else {}
    except (OSError, ValueError):
        return {}


def write_record(record):
    """Write atomically; a record that cannot be written only means the next start runs the full suite."""
    path = state_file()
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(record), encoding="utf-8")
        os.replace(tmp, path)
        return True
    except OSError:
        return False


def start_check_file():
    """This power-up's start check, for the doctor, the app and support packages (1.9.10): next to the record."""
    return state_file().with_name("start-check.json")


def boot_id():
    try:
        return Path("/proc/sys/kernel/random/boot_id").read_text(encoding="ascii").strip()
    except OSError:
        return "unknown"


def software_version():
    try:
        from version import SOFTWARE
        return SOFTWARE
    except Exception:                    # noqa: BLE001 - a damaged version.py is the checks' business
        return None


def failures(result):
    """[{test, why}] of a run: each failed test's id and the last line of its traceback (the assertion)."""
    out = []
    for test, trace in (result.failures + result.errors)[:10]:
        lines = [x.strip() for x in str(trace).splitlines() if x.strip()]
        out.append({"test": test.id(), "why": (lines[-1] if lines else "")[:160]})
    return out


def write_start_check(record):
    """Atomically, like the record; a file that can't be written never changes the verdict."""
    path = start_check_file()
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(record), encoding="utf-8")
        os.replace(tmp, path)
    except OSError:
        pass


def report_failure(root, timeout=15):
    """Push the state once to the display server, so the app shows why the detector didn't start (1.9.10): the
    publisher itself starts only with the detector. Its --once reads start-check.json for the reason."""
    publisher = Path(root) / "display" / "display_publisher.py"
    if not (Path.home() / ".config" / "slot17-display.json").exists() or not publisher.exists():
        return "no server set up"
    try:
        done = subprocess.run([sys.executable, "-B", str(publisher), "--once"], capture_output=True, text=True,
                              timeout=timeout)
    except (OSError, subprocess.SubprocessError) as exc:
        return f"not sent ({type(exc).__name__})"
    return "sent" if done.returncode == 0 else f"not sent (exit {done.returncode})"


def skipped(result):
    """{reason: count} of the tests a run skipped. Printed with the verdict, so a pass with skips says so: on
    25 November 2026 a development computer without the cryptography package passed with all 27 updater tests
    skipped, and only the runner's long output showed it."""
    counts = {}
    for _test, reason in result.skipped:
        counts[reason] = counts.get(reason, 0) + 1
    return counts


def full_seconds(record):
    """How long the full suite took on this computer, from the last pass's record (an updater copy's run scaled up),
    or 0 when the record doesn't say (before 1.9.3)."""
    try:
        seconds = float(record.get("seconds") or 0)
    except (TypeError, ValueError):
        return 0.0
    return seconds / UPDATE_SHARE if record.get("update_mode") else seconds


def choose_run(record, tree):
    """'smoke' when this exact tree passed the full suite and fewer than FULL_EVERY - 1 smoke starts followed, or
    always for that tree on a computer whose full suite takes longer than FULL_AT_START_MAX_S."""
    if record.get("fingerprint") == tree and (int(record.get("smoke_starts", 0)) < FULL_EVERY - 1
                                               or full_seconds(record) > FULL_AT_START_MAX_S):
        return "smoke"
    return "full"


def only_slow(failed, strict=False):
    """The failed tests to take as this computer being slow: all of them when every one is a real-time check,
    else none (and none with --strict)."""
    if strict or not failed or any(t not in REALTIME_TESTS for t in failed):
        return []
    return list(failed)


def slowed_down():
    """Why this Raspberry Pi ran slower than it can since power-up (vcgencmd get_throttled), or ''."""
    try:
        out = subprocess.run(["vcgencmd", "get_throttled"], capture_output=True, text=True, timeout=2).stdout
        bits = int(out.strip().split("=")[1], 16)
    except Exception:                    # noqa: BLE001 - not a Raspberry Pi, or no answer
        return ""
    if bits & 0x10001:
        return "and it had too little power since power-up (under-voltage), which slows it down: give it its own supply"
    if bits & 0xE000E:
        return "and it ran too hot since power-up and slowed itself down: a heatsink or a fan helps"
    return ""


def slow_note(failed, why=""):
    names = ", ".join(t.rsplit(".", 1)[-1] for t in failed)
    try:
        import slowmode
        mode = slowmode.wanted()
    except Exception:                    # noqa: BLE001 - a note must not fail the checks
        mode = None
    # The Raspberry Pi 4 mode (1.9.6): on a Pi 4 with the RTL-SDR pair the detector stopped within minutes of every
    # start, so "may check fewer candidates" understated it (6 December 2026). Without the mode the note is as it was.
    after = ("In the Raspberry Pi 4 mode the detector keeps running when it falls behind: it passes over a stretch, "
             "analyses the rest and says how much of the time it analyses (bash setup.sh doctor)." if mode else
             "The detector runs, but in busy moments it may check fewer candidates in time.")
    return (f"{len(failed)} real-time check(s) didn't keep up on this computer ({names}). Every other check passed. "
            f"These need the computer to keep up with the receiver, and they are set for a Raspberry Pi 5; this one is "
            f"slower{', ' + why if why else ''}. {after}")


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--offline", action="store_true", help="explicit no-hardware mode (also the default)")
    ap.add_argument("--tests", action="store_true", help="run the full offline regression suite")
    ap.add_argument("--tests-if-changed", action="store_true",
                    help="run the full suite only if this tree has not passed it (else a short smoke test); "
                         "used at every start of the detector")
    ap.add_argument('--require-idle', action='store_true', help='reject an active receiver before checks; automatic with --tests')
    ap.add_argument("--strict", action="store_true",
                    help="real-time checks that fail are errors (the release checks and CI); otherwise a note that "
                         "this computer is slow, when they are the only failures")
    args = ap.parse_args()
    testing = args.tests or args.tests_if_changed
    root = Path(__file__).resolve().parents[1]
    errors, notes = [], []
    owner = None
    if testing or args.require_idle:
        from instance import acquire_idle
        try:
            owner = acquire_idle(root)
        except RuntimeError as exc:
            print(json.dumps({'offline_preflight_pass': False, 'errors': [str(exc)],
                              'tests_started': False, 'hardware_tested': False}))
            return 1
    try:
        from version import provenance
        version = provenance()
        for path in (root / "p0").glob("*.py"):
            ast.parse(path.read_text(encoding="utf-8"), filename=str(path))
        import math
        sys.path.insert(0, str(root / 'p0'))
        from analyze import config_file
        calibration = json.loads(Path(config_file('calibration.json')).read_text(encoding='utf-8'))
        ppm = float(calibration['median_ppm'])
        if not math.isfinite(ppm) or abs(ppm) > 100:
            errors.append("frequency calibration is non-finite or outside +/-100 ppm")
        downlink = json.loads(Path(config_file('downlink_channels.json')).read_text(encoding='utf-8'))['channels']
        if not isinstance(downlink, list) or any(not isinstance(ch, int) for ch in downlink):
            errors.append("downlink channel inventory is malformed")
        from phy import TRAINING_BITS
        if len(TRAINING_BITS["cub"]) != 30:
            errors.append("CUB training template is damaged")
        free = shutil.disk_usage(root).free
        if free < 5 * (1 << 30):
            notes.append("less than 5 GiB free: binary recordings will be skipped")
        try:
            import cryptography  # noqa: F401
        except ImportError:
            notes.append("the cryptography package is missing: signed updates are off here and their tests are skipped")
    except Exception as exc:
        errors.append(f"{type(exc).__name__}: {exc}")
        version = None
    run = None
    skips = {}
    slow = []
    detail = []
    if testing:
        tree = None
        record = {}
        try:
            tree = fingerprint(root)
            record = read_record()
        except Exception as exc:          # noqa: BLE001 - an unreadable tree is tested in full
            notes.append(f"could not fingerprint the tree ({type(exc).__name__}): full suite")
        run = "full" if args.tests or tree is None else choose_run(record, tree)
        if run == "smoke":
            sys.path.insert(0, str(root / "tests"))
            suite = unittest.defaultTestLoader.loadTestsFromNames(SMOKE_TESTS)
            result = unittest.TextTestRunner(verbosity=2).run(suite)
            skips = skipped(result)
            detail = failures(result)
            if not result.wasSuccessful():
                errors.append("smoke tests failed")
            elif not errors:
                write_record(dict(record, smoke_starts=int(record.get("smoke_starts", 0)) + 1))
        else:
            suite = unittest.defaultTestLoader.discover(str(root / "tests"))
            have = {p.name for p in (root / "tests").glob("test_*.py")}
            missing = sorted(set(REQUIRED_TESTS) - have)
            if missing or suite.countTestCases() < MIN_TESTS:
                errors.append(f"regression suite is incomplete: {suite.countTestCases()} tests; missing {missing or 'none'}")
            else:
                began = time.monotonic()
                result = unittest.TextTestRunner(verbosity=2).run(suite)
                seconds = time.monotonic() - began
                skips = skipped(result)
                detail = failures(result)
                failed = [test.id() for test, _ in result.failures + result.errors]
                slow = only_slow(failed, args.strict)
                if slow:
                    notes.append(slow_note(slow, slowed_down()))
                if failed and not slow:
                    errors.append("regression tests failed")
                elif not errors and tree is not None:
                    # How long it took tells the next starts and the updater how slow this computer is.
                    write_record({"fingerprint": tree, "smoke_starts": 0, "tests": suite.countTestCases(),
                                  "seconds": round(seconds, 1), "update_mode": bool(os.environ.get("SLOT17_UPDATE_TEST")),
                                  **({"realtime_failed": slow} if slow else {})})
    check = None
    if args.tests_if_changed:
        # This power-up's verdict, for the doctor, the app (through the publisher) and support packages (1.9.10).
        # Before, a failed start check showed only in the journal: on 5 and 6 December 2026 our car went silent
        # over every network, and only SSH showed why.
        check = {"boot": boot_id(), "passed": not errors, "run": run, "errors": errors[:5],
                 "failed": detail[:10] if errors else [], "software": software_version()}
        write_start_check(check)
    if errors and args.tests_if_changed and not os.environ.get("SLOT17_UPDATE_TEST"):
        # This start fails anyway: the time it still has goes to telling the app why and fetching a fix for the
        # next start (1.9.9, 1.9.10). Only at the start of a drive (--tests-if-changed), never in the updater's
        # own copy, CI or the release checks.
        print("update: the start check failed; looking for a network to tell the app and fetch a fix", flush=True)
        told = []

        def tell_the_app():
            told.append(report_failure(root))
            print("update: the app was told:", told[-1], flush=True)
        try:
            import update
            got = update.fetch_after_failed_check(before_fetch=tell_the_app)
        except Exception as exc:          # noqa: BLE001 - the check's own verdict is what counts
            got = f"failed ({type(exc).__name__})"
        print("update: after the failed check:", got, flush=True)
        notes.append(f"after the failed start check, a fix for the next start: {got}")
        write_start_check(dict(check, fix=got, app=told[-1] if told else "no network"))
    print(json.dumps({"offline_preflight_pass": not errors, "errors": errors, "notes": notes, "tests_run": run,
                      "tests_skipped": skips, "realtime_failed": slow, "software": version, "hardware_tested": False,
                      "field_range_tested": False}, indent=2))
    if owner:
        owner.close()
    return 1 if errors else 0


if __name__ == "__main__":
    raise SystemExit(main())
