"""1.2.8: the start-of-drive check runs the full suite only for a tree that has not passed it."""
import json
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "p0"))
sys.path.insert(0, str(ROOT / "tests"))
import preflight


class FingerprintTests(unittest.TestCase):
    def tree(self, base):
        for folder in ("p0", "tests"):
            (base / folder / "__pycache__").mkdir(parents=True)
            (base / folder / "a.py").write_text("x = 1\n")
        return base

    def test_any_changed_byte_changes_it_and_caches_do_not(self):
        with tempfile.TemporaryDirectory() as d:
            root = self.tree(Path(d))
            first = preflight.fingerprint(root)
            self.assertEqual(first, preflight.fingerprint(root))
            (root / "p0" / "__pycache__" / "a.cpython.pyc").write_bytes(b"cache")
            self.assertEqual(first, preflight.fingerprint(root))
            (root / "tests" / "a.py").write_text("x = 2\n")
            second = preflight.fingerprint(root)
            self.assertNotEqual(first, second)
            (root / "p0" / "new.json").write_text("{}")
            self.assertNotEqual(second, preflight.fingerprint(root))

    def test_what_this_computer_measured_or_learned_does_not_change_it(self):
        """Until 1.10.1 the frequency value saved after a drive made the next start run the whole suite."""
        with tempfile.TemporaryDirectory() as d:
            root = self.tree(Path(d))
            first = preflight.fingerprint(root)
            for name, text in (("calibration.learned.local.json", '{"receivers": {}}'),
                               ("calibration.local.json", '{"median_ppm": 4.1}'),
                               ("downlink_channels.local.json", '{"channels": [1]}')):
                (root / "p0" / name).write_text(text)
                self.assertEqual(first, preflight.fingerprint(root), name)
            (root / "p0" / "calibration.learned.local.json").write_text('{"receivers": {"a": 1}}')
            self.assertEqual(first, preflight.fingerprint(root), "a new learned value")
            self.assertEqual(preflight.choose_run({"fingerprint": first, "smoke_starts": 0}, preflight.fingerprint(root)), "smoke")
            (root / "p0" / "calibration.json").write_text('{"median_ppm": 0}')
            self.assertNotEqual(first, preflight.fingerprint(root), "the shipped file is part of the release")


class StartCheckTheDoctorReads(unittest.TestCase):
    """1.9.10: the doctor says why the detector didn't start, from preflight's start-check.json."""

    def probe(self, record, boot="b1", active="failed"):
        import doctor

        class Fake(doctor.Probe):
            def read(self, path):
                if str(path) == str(doctor.BOOT_ID):
                    return boot + "\n"
                if str(path) == str(doctor.start_check_file()):
                    return json.dumps(record) if record is not None else None
                return None

            def run(self, *cmd, timeout=5):
                return 0, {"is-enabled": "enabled", "is-active": active}.get(cmd[1], "")
        return doctor, Fake()

    def service_row(self, record, **kw):
        doctor, p = self.probe(record, **kw)
        return [row for row in doctor.check_service(p) if row[0] == "Detector service"][0]

    def test_a_failed_check_at_this_power_up_is_named_with_its_reason(self):
        failed = {"boot": "b1", "passed": False, "fix": "staged",
                  "failed": [{"test": "test_update.SlowerComputers.test_the_service_budget",
                              "why": "AssertionError: 90.0 != 600.0"}]}
        row = self.service_row(failed)
        self.assertEqual(row[1], "PROBLEM")
        self.assertIn("test_the_service_budget: AssertionError: 90.0 != 600.0", row[2])
        self.assertIn("A fix: fetched, it installs at the next start", row[2])
        self.assertIn("looking for a network", self.service_row(failed, active="activating")[2])

    def test_otherwise_the_journal_as_before(self):
        for record in (None, {"boot": "b0", "passed": False, "failed": []}, {"boot": "b1", "passed": True}):
            self.assertIn("journalctl", self.service_row(record)[2])


class ChoiceTests(unittest.TestCase):
    def test_full_unless_this_tree_passed_and_not_yet_due(self):
        self.assertEqual(preflight.choose_run({}, "abc"), "full")
        self.assertEqual(preflight.choose_run({"fingerprint": "xyz", "smoke_starts": 0}, "abc"), "full")
        self.assertEqual(preflight.choose_run({"fingerprint": "abc", "smoke_starts": 0}, "abc"), "smoke")
        self.assertEqual(preflight.choose_run({"fingerprint": "abc", "smoke_starts": preflight.FULL_EVERY - 2}, "abc"), "smoke")
        self.assertEqual(preflight.choose_run({"fingerprint": "abc", "smoke_starts": preflight.FULL_EVERY - 1}, "abc"), "full")

    def test_a_slow_computer_keeps_to_the_smoke_test_while_its_tree_is_unchanged(self):
        """1.9.3: a Raspberry Pi 4's full suite (243 s) at every 20th start held the detector past its start limit."""
        due = preflight.FULL_EVERY - 1
        pi4 = {"fingerprint": "abc", "smoke_starts": due, "seconds": 243.0, "update_mode": False}
        self.assertEqual(preflight.choose_run(pi4, "abc"), "smoke")
        self.assertEqual(preflight.choose_run(pi4, "xyz"), "full", "a changed tree is still tested in full")
        pi5 = dict(pi4, seconds=90.0)
        self.assertEqual(preflight.choose_run(pi5, "abc"), "full")
        copy = dict(pi4, seconds=60.0, update_mode=True)            # an updater copy's run: 150 s for the whole
        self.assertEqual(preflight.full_seconds(copy), 150.0)
        self.assertEqual(preflight.choose_run(copy, "abc"), "smoke")
        self.assertEqual(preflight.full_seconds({"seconds": "?"}), 0.0)

    def test_only_real_time_failures_are_a_slow_computer(self):
        slow = list(preflight.REALTIME_TESTS[:2])
        self.assertEqual(preflight.only_slow(slow), slow)
        self.assertEqual(preflight.only_slow(slow, strict=True), [])
        self.assertEqual(preflight.only_slow(slow + ["test_phy.RecognitionTests.test_x"]), [])
        self.assertEqual(preflight.only_slow([]), [])
        note = preflight.slow_note(slow, "and it ran too hot")
        self.assertIn("2 real-time check(s)", note)
        self.assertIn("test_every_burst_is_recognised_exactly_once_at_its_time", note)
        self.assertIn("slower, and it ran too hot.", note)

    def test_record_round_trip_in_its_own_folder(self):
        saved = os.environ.get("SLOT17_STATE_DIR")
        with tempfile.TemporaryDirectory() as d:
            os.environ["SLOT17_STATE_DIR"] = d
            try:
                self.assertEqual(preflight.read_record(), {})
                self.assertTrue(preflight.write_record({"fingerprint": "abc", "smoke_starts": 3}))
                self.assertEqual(preflight.read_record(), {"fingerprint": "abc", "smoke_starts": 3})
                Path(d, "preflight-tested.json").write_text("not json")
                self.assertEqual(preflight.read_record(), {})
            finally:
                if saved is None:
                    os.environ.pop("SLOT17_STATE_DIR", None)
                else:
                    os.environ["SLOT17_STATE_DIR"] = saved

    def test_every_real_time_test_exists(self):
        import unittest as ut

        def flat(suite):
            for t in suite:
                yield from (flat(t) if isinstance(t, ut.TestSuite) else [t])
        have = {t.id() for t in flat(ut.defaultTestLoader.discover(str(ROOT / "tests")))}
        for name in preflight.REALTIME_TESTS:
            self.assertIn(name, have)

    def test_every_smoke_test_exists(self):
        """A renamed test must fail here, not silently shrink the start-of-drive check."""
        suite = unittest.defaultTestLoader.loadTestsFromNames(preflight.SMOKE_TESTS)
        self.assertEqual(suite.countTestCases(), len(preflight.SMOKE_TESTS))
        for test in suite:
            self.assertNotIn("FailedTest", type(test).__name__)



class Parts(unittest.TestCase):
    """1.14.0: the full suite in several processes, every test in one of them."""

    def run_parts(self, parts=2, **files):
        with tempfile.TemporaryDirectory() as d:
            for name, body in files.items():
                Path(d, f"test_{name}.py").write_text(
                    "import os, unittest\nclass T(unittest.TestCase):\n    def test_it(self):\n        " + body + "\n")
            return preflight.run_parts(d, parts, subprocess.DEVNULL)

    def test_all_modules_once_and_their_verdicts_together(self):
        got = self.run_parts(a="pass", b="self.skipTest('no key')", c="self.skipTest('no key')", d="pass", e="pass")
        self.assertEqual(got, {"tests": 5, "skips": {"no key": 2}, "detail": [], "failed": [], "passed": True, "broken": []})

    def test_a_failure_is_named(self):
        got = self.run_parts(a="pass", b="self.fail('wrong')", c="pass")
        self.assertEqual((got["tests"], got["failed"], got["passed"]), (3, ["test_b.T.test_it"], False))
        self.assertEqual(got["detail"], [{"test": "test_b.T.test_it", "why": "AssertionError: wrong"}])

    def test_a_module_that_does_not_load_is_a_failure(self):
        with tempfile.TemporaryDirectory() as d:
            Path(d, "test_a.py").write_text("import nothing_of_this_name\n")
            got = preflight.run_parts(d, stderr=subprocess.DEVNULL)
        self.assertEqual((len(got["failed"]), got["passed"], got["broken"]), (1, False, []))

    def test_a_part_that_dies_is_an_error_and_the_rest_still_runs(self):
        got = self.run_parts(a="os._exit(3)", b="pass")
        self.assertEqual((got["tests"], got["passed"]), (1, False))
        self.assertEqual(got["broken"], ["part 1 of the tests stopped early (exit 3)"])

    def test_a_part_that_dies_after_its_verdict_is_an_error_too(self):
        got = self.run_parts(a="import atexit; atexit.register(os._exit, 9)", b="pass")
        self.assertEqual((got["tests"], got["passed"], len(got["broken"])), (2, False, 1))

    @unittest.skipIf(os.environ.get("SLOT17_UPDATE_TEST"), "starts the checks once more: in the full checks only")
    def test_tests_that_start_the_tests_are_stopped(self):
        """Found on 1 January 2027: a test that started the whole suite by accident did so without end."""
        done = subprocess.run([sys.executable, "-B", preflight.__file__, "--offline", "--tests"], capture_output=True, text=True,
                              env=dict(os.environ, SLOT17_TEST_DEPTH="2"), timeout=60)
        self.assertEqual(done.returncode, 1)
        # Or refused before that, where a detector is running.
        self.assertTrue("the tests started the tests" in done.stdout or '"tests_started": false' in done.stdout, done.stdout)

    # Not at the start of a drive: it depends on how soon the system clears a stopped process away.
    @unittest.skipUnless(sys.platform == "linux" and os.environ.get("CI"), "the release checks on Linux only")
    def test_a_part_ends_with_the_preflight_that_started_it(self):
        with tempfile.TemporaryDirectory() as d:
            pid = Path(d, "pid")
            Path(d, "test_a.py").write_text(
                f"import os, time, pathlib\npathlib.Path({str(pid)!r}).write_text(str(os.getpid()))\ntime.sleep(60)\n")
            code = f"import sys; sys.path.insert(0, {str(Path(preflight.__file__).parent)!r}); import preflight; preflight.run_parts({d!r})"
            parent = subprocess.Popen([sys.executable, "-B", "-c", code], stderr=subprocess.DEVNULL)
            until = time.monotonic() + 20
            while not (pid.exists() and pid.read_text()) and time.monotonic() < until:
                time.sleep(.05)
            parent.kill()
            parent.wait()
            self.assertTrue(pid.exists(), "the part never started")

            def runs():
                try:
                    return bool(Path("/proc", pid.read_text(), "cmdline").read_bytes())
                except OSError:
                    return False
            while runs() and time.monotonic() < until:
                time.sleep(.05)
            self.assertFalse(runs())


if __name__ == "__main__":
    unittest.main()
