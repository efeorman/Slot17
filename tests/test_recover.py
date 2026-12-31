"""p0/recover.py: its self-test must leave a connected Airspy alone."""
import contextlib
import io
import sys
import types
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "p0"))
import recover


class SelfTest(unittest.TestCase):
    def test_it_never_reaches_a_connected_receiver(self):
        opened, resets = [], []
        airspy = {"bus": 3, "device": 2, "path": "/dev/bus/usb/003/002", "sysfs": "3-1"}

        def fake_open(path, *a, **k):
            opened.append(str(path))
            if path == airspy["path"]:
                return io.BytesIO()
            raise FileNotFoundError(path)
        fcntl = types.SimpleNamespace(ioctl=lambda *a: resets.append(a))
        with patch.object(sys, "platform", "linux"), patch.dict(sys.modules, fcntl=fcntl), \
                patch.object(recover, "find_airspy", return_value=airspy), \
                patch.object(recover, "open", fake_open, create=True), \
                patch.object(recover.subprocess, "run", side_effect=AssertionError("no command may run")), \
                contextlib.redirect_stdout(io.StringIO()) as out:
            self.assertEqual(recover.selftest(), 0, out.getvalue())
        self.assertEqual(resets, [])
        self.assertNotIn(airspy["path"], opened)


if __name__ == "__main__":
    unittest.main()
