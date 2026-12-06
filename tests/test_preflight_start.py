"""1.2.8: the start-of-drive check runs the full suite only for a tree that has not passed it."""
import json
import os
import sys
import tempfile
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

    def test_every_real_time_test_exists_and_the_image_build_leaves_out_the_same(self):
        import re
        import unittest as ut

        def flat(suite):
            for t in suite:
                yield from (flat(t) if isinstance(t, ut.TestSuite) else [t])
        have = {t.id() for t in flat(ut.defaultTestLoader.discover(str(ROOT / "tests")))}
        for name in preflight.REALTIME_TESTS:
            self.assertIn(name, have)
        script = ROOT / "scripts" / "build_image.sh"
        if script.exists():                 # not in the updater's copy
            block = script.read_text(encoding="utf-8").split("REALTIME = (", 1)[1].split("\n)", 1)[0]
            self.assertEqual(sorted(re.findall(r'"(test_[^"]+)"', block)), sorted(preflight.REALTIME_TESTS))

    def test_every_smoke_test_exists(self):
        """A renamed test must fail here, not silently shrink the start-of-drive check."""
        suite = unittest.defaultTestLoader.loadTestsFromNames(preflight.SMOKE_TESTS)
        self.assertEqual(suite.countTestCases(), len(preflight.SMOKE_TESTS))
        for test in suite:
            self.assertNotIn("FailedTest", type(test).__name__)


if __name__ == "__main__":
    unittest.main()
