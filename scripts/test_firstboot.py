"""deploy/image/firstboot_config.py: reading slot17.txt as people edit it, and removing the secrets."""
import importlib.util
import shlex
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("firstboot_config", Path(__file__).resolve().parents[1] / "deploy" / "image" / "firstboot_config.py")
fc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fc)
TEMPLATE = (Path(__file__).resolve().parents[1] / "deploy" / "image" / "slot17.txt").read_text(encoding="utf-8")


class Reading(unittest.TestCase):
    def test_the_shipped_template_is_empty(self):
        # Nothing of anyone's in it; only Bluetooth's defaults (1.4.0: on, under the name Slot17) and the name.
        self.assertEqual(fc.parse(TEMPLATE), {**{k: "" for k in fc.KEYS}, "bluetooth": "yes", "bluetooth_name": "Slot17",
                                              "hostname": "slot17"})
        self.assertEqual(fc.problems(fc.parse(TEMPLATE)), [])

    def test_ssh_keys_on_several_lines_are_all_kept(self):
        self.assertEqual(fc.parse("ssh_key=ssh-ed25519 AAAA a\nssh_key=\nssh_key=ssh-rsa BBBB b\n")["ssh_key"],
                         "ssh-ed25519 AAAA a\nssh-rsa BBBB b")

    def test_what_the_setup_page_writes_is_read_back_exactly(self):
        # The page puts every free text value between double quotes; only the outer pair goes.
        text = 'wifi_name="  my ""net"" "\nwifi_password=""quoted""\npassword="  spaces at both ends  "\n'
        self.assertEqual(fc.parse(text), {"wifi_name": '  my ""net"" ', "wifi_password": '"quoted"',
                                          "password": "  spaces at both ends  "})

    def test_problems_are_found_and_named(self):
        found = dict(fc.problems(fc.parse("username=Efe\nwifi_name=Home\ncountry=NLD\nbluetooth_code=ABCD\n"
                                          "car_key=short\nserver=https://x.slot17.cloud\n")))
        self.assertEqual(set(found), {"username", "wifi_password", "country", "bluetooth_code", "car_key", "password"})
        self.assertIn("go together", found["password"])

    def test_password_hashes(self):
        self.assertTrue(fc.is_password_hash("$6$saltstring$svn8UoSVapNtMuq1ukKS4tPQd8iKwSMHWjl/O817G3uBnIFNjnQJuesI68u4OTLiBFdcbYEdFCoEOfaS35inz1"))
        self.assertTrue(fc.is_password_hash("$5$rounds=5000$toolongsaltstrin$Un/5jzAHMgOGZ5.mWJpuVolil07guHPvOW8mGRcvxa5"))
        self.assertFalse(fc.is_password_hash("$1$md5$abc"))
        self.assertFalse(fc.is_password_hash("$6$salt$short"))
        self.assertIsNone(fc.problem("password", "$5$rounds=5000$toolongsaltstrin$Un/5jzAHMgOGZ5.mWJpuVolil07guHPvOW8mGRcvxa5"))
        # Each digest its own length (review, 4 December 2026): a SHA-512 hash cut to 43 characters is no hash.
        self.assertFalse(fc.is_password_hash("$6$saltstring$" + "a" * 43))
        self.assertFalse(fc.is_password_hash("$5$saltstring$" + "a" * 86))
        self.assertFalse(fc.is_password_hash("$6$saltstring$" + "a" * 85))

    def test_the_review_of_4_december_2026(self):
        key = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl a@b"
        self.assertIsNone(fc.problem("ssh_key", key))
        self.assertIsNone(fc.problem("ssh_key", key.replace(" a@b", "")))
        for bad in ("ssh-ed25519 AAAA", "ssh-rsa " + key.split()[1], "ssh-ed25519 " + key.split()[1][:-4],
                    "ssh-ed25519 " + key.split()[1] + "=="):
            self.assertIsNotNone(fc.problem("ssh_key", bad), bad)
        for name in ("sudo", "audio", "users", "root", "nogroup", "www-data", "systemd-journal"):
            self.assertIn("system's own", fc.problem("username", name) or "", name)
        self.assertIsNone(fc.problem("username", "pi"), "Raspberry Pi OS's own first user's name stays possible")
        self.assertIsNone(fc.problem("password", "x" * 100))
        self.assertIsNotNone(fc.problem("password", "x" * 101))
        for server in ("x.example:0", "x.example:65536", "http://x.example:99999/"):
            self.assertIsNotNone(fc.problem("server", server), server)
        for server in ("x.example:5732", "http://x.example:65535/", "https://k7f2q.slot17.cloud"):
            self.assertIsNone(fc.problem("server", server), server)

    def test_the_install_checks_its_own_values_only(self):
        # A server without its key is a mistake to correct, not a wish for no server.
        found = dict(fc.install_problems(fc.parse("server=https://x.slot17.cloud\nwifi_name=Home\n")))
        self.assertEqual(set(found), {"car_key"})
        self.assertEqual(fc.install_problems(fc.parse(TEMPLATE)), [])

    def test_the_pairing_code_is_checked_as_the_car_computer_checks_it(self):
        import sys
        sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "p0"))
        import bluetooth_frames
        for _ in range(50):
            code = bluetooth_frames.make_code()
            self.assertTrue(fc.bluetooth_code_ok(code))
            self.assertTrue(fc.bluetooth_code_ok("bluetooth_code=" + code.lower().replace("0", "o")))
            bad = code[:-1] + ("0" if code[-1] != "0" else "1")
            self.assertFalse(fc.bluetooth_code_ok(bad))

    def test_notepad_quirks(self):
        text = "﻿# note\r\nserver = https://k7f2q.slot17.cloud \r\ncar_key=\"abc=def\"\r\nHOTSPOT_NAME=iPhone van Efe\r\nhotspot_password='p@ss word'\r\n"
        self.assertEqual(fc.parse(text), {"server": "https://k7f2q.slot17.cloud", "car_key": "abc=def",
                                          "hotspot_name": "iPhone van Efe", "hotspot_password": "p@ss word"})

    def test_unknown_keys_and_comments_are_ignored(self):
        self.assertEqual(fc.parse("# server=x\nfoo=bar\nserver=y\n"), {"server": "y"})

    def test_shell_output_is_safe(self):
        import contextlib
        import io
        import tempfile
        with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False, encoding="utf-8") as f:
            f.write("hotspot_password=a'b; rm -rf / $(x)\n")
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            fc.main(["x", "read", f.name])
        line = [ln for ln in out.getvalue().splitlines() if ln.startswith("S17_HOTSPOT_PASSWORD=")][0]
        self.assertEqual(shlex.split(line.split("=", 1)[1]), ["a'b; rm -rf / $(x)"])
        Path(f.name).unlink()


class Forgetting(unittest.TestCase):
    def test_secrets_go_the_rest_stays(self):
        text = TEMPLATE.replace("server=\n", "server=https://k7f2q.slot17.cloud\n").replace("car_key=\n", "car_key=SECRETKEY\n") \
            .replace("hotspot_password=\n", "hotspot_password=hunter22\n")
        after = fc.forget(text)
        self.assertNotIn("SECRETKEY", after)
        self.assertNotIn("hunter22", after)
        self.assertIn("server=https://k7f2q.slot17.cloud", after)
        self.assertEqual(fc.parse(after)["car_key"], "")
        self.assertIn("was saved on the Pi", after)

    def test_empty_secrets_are_left_alone(self):
        self.assertEqual(fc.forget(TEMPLATE), TEMPLATE)

    def test_only_the_secrets_named_go(self):
        text = "password=pw123456\nwifi_password=wifipass1\ncar_key=SECRETKEY\n"
        after = fc.forget(text, ("password", "wifi_password"))
        self.assertNotIn("pw123456", after)
        self.assertNotIn("wifipass1", after)
        self.assertIn("car_key=SECRETKEY", after)

    def test_the_new_secrets_go_with_the_old_ones(self):
        after = fc.forget("password=pw123456\nwifi_password=wifipass1\nhotspot_password=hot12345\n")
        for secret in ("pw123456", "wifipass1", "hot12345"):
            self.assertNotIn(secret, after)

    def test_old_mac_line_endings_lose_their_secrets_too(self):
        """parse() read them; forget() didn't (found in review, 24 November 2026)."""
        text = "server=https://x.slot17.cloud\rcar_key=SECRETKEY\rhotspot_password=hunter22\r"
        self.assertEqual(fc.parse(text)["car_key"], "SECRETKEY")
        after = fc.forget(text)
        self.assertNotIn("SECRETKEY", after)
        self.assertNotIn("hunter22", after)

    def test_the_file_is_checked_after_it_is_rewritten(self):
        import tempfile
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "slot17.txt"
            path.write_text("car_key=SECRETKEY\n", encoding="utf-8")
            self.assertEqual(fc.main(["x", "forget", str(path)]), 0)
            self.assertNotIn("SECRETKEY", path.read_text(encoding="utf-8"))
            path.write_text("car_key=SECRETKEY\n", encoding="utf-8")
            with patch.object(fc.os, "replace", side_effect=OSError("read-only file system")):
                self.assertEqual(fc.main(["x", "forget", str(path)]), 1)
            with patch.object(fc, "forget", side_effect=lambda text, keys=None: text):   # a rewrite that kept them
                self.assertEqual(fc.main(["x", "forget", str(path)]), 1)


def find_bash():
    import os
    import shutil
    if os.name == "nt":                      # not System32's bash.exe, which is WSL's
        for candidate in (r"C:\Program Files\Git\bin\bash.exe", r"C:\Program Files (x86)\Git\bin\bash.exe"):
            if Path(candidate).is_file():
                return candidate
        return None
    return shutil.which("bash")


BASH = find_bash()
FIRSTBOOT = Path(__file__).resolve().parents[1] / "deploy" / "image" / "firstboot.sh"
STAND_INS = r'''
getent() { [ "$1" = passwd ] && echo "${T_USER:-pi}:x:1000:1000::$T_HOME:${T_SHELL:-/bin/bash}"; }
runuser() {
    echo "runuser $*" >> "$T_CALLS"
    case "$*" in *bluetooth_config.py*) echo "{\"key_id\": ${T_BT_KEY_ID:-\"k1\"}}"; return 0 ;; esac
    env | grep -E '^SLOT17_(PI_KEY|BLUETOOTH_CODE|HOTSPOT_PASSWORD)=' | sed 's/^/env /' >> "$T_CALLS"; return "${T_INSTALL_RC:-0}"; }
lsusb() { [ -n "${T_LSUSB:-}" ] || return 1; echo "$T_LSUSB"; }
hostname() { if [ "${1:-}" = -I ]; then echo "${T_IP:-}"; else echo carpi; fi; }
systemctl() {
    case "$1" in
        is-active) echo "${T_DETECTOR:-inactive}"; [ "${T_DETECTOR:-inactive}" = active ] ;;
        show) echo "${T_MAINPID:-0}" ;;
        stop) echo "systemctl $*" >> "$T_CALLS" ;;
        *) return 0 ;;
    esac
}
sync() { return 0; }
touch() { if [ "${T_TOUCH_FAILS:-0}" = 1 ]; then return 1; fi; command touch "$@"; }
python3() {
    if [ "$2" = forget ] && [ "${T_FORGET_FAILS:-0}" = 1 ]; then echo "couldn't rewrite" >&2; return 1; fi
    "$T_PYTHON" "$@"
}
'''


@unittest.skipUnless(BASH, "needs bash")
class FirstStart(unittest.TestCase):
    """deploy/image/firstboot.sh run in bash, its fixed paths moved into a scratch folder and the system's commands
    stood in for. Found in review on 24 November 2026: a power cut while the installer ran left its all-commands
    sudo grant on the card, and a failed removal of the secrets was reported as done."""

    def setUp(self):
        import shutil
        import sys
        import tempfile
        self.tmp = tempfile.TemporaryDirectory()
        t = Path(self.tmp.name)
        for d in ("boot", "opt", "var", "sudoers", "home"):
            (t / d).mkdir()
        shutil.copyfile(Path(spec.origin), t / "opt" / "firstboot_config.py")
        (t / "boot" / "slot17.txt").write_text("server=https://x.slot17.cloud\ncar_key=SECRETKEY-0123456789abcdefghijklmnop\n", encoding="utf-8")
        self.t = t
        text = FIRSTBOOT.read_text(encoding="utf-8")
        for name, value in (("BOOT", "boot"), ("OPT", "opt"), ("DONE", "var/firstboot-done"),
                            ("INSTALLED", "var/firstboot-installed"), ("SUDOERS", "sudoers/90-slot17-firstboot")):
            head = f"\n{name}="
            if head not in text:            # an older firstboot.sh, run to show what it did
                continue
            start = text.index(head) + 1
            text = text[:start] + f'{name}="$T_ROOT/{value}"' + text[text.index("\n", start):]
        text = text.replace("set -uo pipefail\n", "set -uo pipefail\n" + STAND_INS, 1)
        self.script = t / "firstboot.sh"
        self.script.write_text(text, encoding="utf-8", newline="\n")
        self.env = {"T_ROOT": t.as_posix(), "T_USER": "person", "T_HOME": "/home/person",   # only passed on (a drive letter would add a ":")
                    "T_CALLS": (t / "calls.log").as_posix(), "T_PYTHON": Path(sys.executable).as_posix()}

    def tearDown(self):
        self.tmp.cleanup()

    def run_it(self, **env):
        import os
        import subprocess
        done = subprocess.run([BASH, self.script.as_posix()], env={**os.environ, **self.env, **env},
                              capture_output=True, text=True, timeout=60)
        calls = (self.t / "calls.log").read_text() if (self.t / "calls.log").exists() else ""
        return done.returncode, calls

    def test_a_grant_a_power_cut_left_is_gone_before_anything_else(self):
        (self.t / "sudoers" / "90-slot17-firstboot").write_text("person ALL=(ALL) NOPASSWD: ALL\n")
        rc, _ = self.run_it(T_USER="pi", T_SHELL="/usr/sbin/nologin")   # even when there is no account yet
        self.assertEqual(rc, 1)
        self.assertFalse((self.t / "sudoers" / "90-slot17-firstboot").exists())

    def test_raspberry_pi_os_placeholder_user_is_not_taken_for_an_account(self):
        """Until December 2026 this waited for uid 1000 to exist, which the image's placeholder "pi" always does."""
        rc, calls = self.run_it(T_USER="pi", T_SHELL="/usr/sbin/nologin")
        self.assertEqual(rc, 1)
        self.assertNotIn("install.sh", calls)
        self.assertIn("no user account yet", (self.t / "boot" / "slot17-setup.log").read_text())

    def test_no_secret_on_a_command_line_and_the_hotspot_left_to_the_early_stage(self):
        (self.t / "boot" / "slot17.txt").write_text(
            "server=https://x.slot17.cloud\ncar_key=SECRETKEY-0123456789abcdefghijklmnop\nhotspot_name=Phone\nhotspot_password=hunter2hunter2\n"
            "bluetooth_code=Q77Z-EP56-AARS-APES-WRT4-66FV-7GZ\n", encoding="utf-8")
        rc, calls = self.run_it()
        self.assertEqual(rc, 0)
        install = [ln for ln in calls.splitlines() if "install.sh" in ln][0]
        for secret in ("SECRETKEY", "hunter2hunter2", "Q77Z-EP56"):
            self.assertNotIn(secret, install)
        self.assertIn("--no-hotspot", install)
        self.assertIn("--server https://x.slot17.cloud", install)
        self.assertIn("env SLOT17_PI_KEY=SECRETKEY", calls)
        self.assertNotIn("SLOT17_HOTSPOT_PASSWORD", calls)
        log = (self.t / "boot" / "slot17-setup.log").read_text()
        for secret in ("SECRETKEY", "hunter2hunter2"):
            self.assertNotIn(secret, log)

    def test_the_log_says_where_to_reach_the_car_computer(self):
        rc, _ = self.run_it(T_IP="192.168.1.80")
        self.assertEqual(rc, 0)
        log = (self.t / "boot" / "slot17-setup.log").read_text()
        self.assertIn("network: connected (192.168.1.80)", log)
        self.assertIn("ssh person@carpi.local", log)
        self.assertIn("installation complete", log)

    def test_a_failed_removal_of_the_secrets_is_not_called_done_and_is_retried_alone(self):
        rc, calls = self.run_it(T_FORGET_FAILS="1")
        self.assertEqual(rc, 1)
        self.assertFalse((self.t / "var" / "firstboot-done").exists())
        self.assertIn("SECRETKEY", (self.t / "boot" / "slot17.txt").read_text())
        self.assertEqual(calls.count("install.sh"), 1)
        rc, calls = self.run_it()
        self.assertEqual(rc, 0)
        self.assertTrue((self.t / "var" / "firstboot-done").exists())
        self.assertNotIn("SECRETKEY", (self.t / "boot" / "slot17.txt").read_text())
        self.assertEqual(calls.count("install.sh"), 1, "the setup itself isn't run again")
        self.assertFalse((self.t / "sudoers" / "90-slot17-firstboot").exists())

    def test_only_the_installs_secrets_go_a_wifi_password_the_early_stage_kept_stays(self):
        # provision.py keeps a password it couldn't save, to be corrected; the install used to remove it as well and
        # call it saved (review, 4 December 2026).
        (self.t / "boot" / "slot17.txt").write_text(
            "server=https://x.slot17.cloud\ncar_key=SECRETKEY-0123456789abcdefghijklmnop\nwifi_name=Home\nwifi_password=typo\n"
            "bluetooth_code=Q77Z-EP56-AARS-APES-WRT4-66FV-7GZ\n", encoding="utf-8")
        rc, _ = self.run_it()
        self.assertEqual(rc, 0)
        text = (self.t / "boot" / "slot17.txt").read_text()
        self.assertNotIn("SECRETKEY", text)
        self.assertNotIn("Q77Z-EP56", text)
        self.assertIn("wifi_password=typo", text)
        self.assertNotIn("passwords", (self.t / "boot" / "slot17-setup.log").read_text().split("== done")[-1])

    def test_a_pairing_code_bluetooth_didnt_take_stays_on_the_card(self):
        # No adapter found during the install: the code wasn't used, so it isn't removed (review, 4 December 2026).
        (self.t / "boot" / "slot17.txt").write_text("bluetooth_code=Q77Z-EP56-AARS-APES-WRT4-66FV-7GZ\n", encoding="utf-8")
        rc, calls = self.run_it(T_BT_KEY_ID="null")
        self.assertEqual(rc, 0)
        self.assertIn("Q77Z-EP56", (self.t / "boot" / "slot17.txt").read_text())
        log = (self.t / "boot" / "slot17-setup.log").read_text()
        self.assertIn("Bluetooth isn't set up", log)
        self.assertNotIn("Q77Z-EP56", log)
        # Switched off by choice: the code isn't wanted, so it goes.
        (self.t / "var" / "firstboot-done").unlink()
        (self.t / "boot" / "slot17.txt").write_text("bluetooth=no\nbluetooth_code=Q77Z-EP56-AARS-APES-WRT4-66FV-7GZ\n", encoding="utf-8")
        self.run_it(T_BT_KEY_ID="null")
        self.assertNotIn("Q77Z-EP56", (self.t / "boot" / "slot17.txt").read_text())

    def test_a_server_without_its_key_installs_nothing(self):
        (self.t / "boot" / "slot17.txt").write_text("server=https://x.slot17.cloud\n", encoding="utf-8")
        rc, calls = self.run_it()
        self.assertEqual(rc, 1)
        self.assertNotIn("install.sh", calls)
        log = (self.t / "boot" / "slot17-setup.log").read_text()
        self.assertIn("car_key", log)
        self.assertFalse((self.t / "sudoers" / "90-slot17-firstboot").exists())

    def test_an_install_it_couldnt_note_keeps_the_key_on_the_card(self):
        rc, calls = self.run_it(T_TOUCH_FAILS="1")
        self.assertEqual(rc, 1)
        self.assertEqual(calls.count("install.sh"), 1)
        self.assertIn("SECRETKEY", (self.t / "boot" / "slot17.txt").read_text())
        self.assertFalse((self.t / "var" / "firstboot-done").exists())

    def test_a_detector_that_started_beside_the_install_is_stopped_first(self):
        """A Raspberry Pi 4, 5 December 2026: an install run again at a later start, beside the detector the earlier
        run had already set to start at power-up; the two collided on the receiver lock."""
        stick = "Bus 001 Device 004: ID 0bda:2838 Realtek Semiconductor Corp. RTL2838 DVB-T"
        rc, calls = self.run_it(T_LSUSB=stick)
        self.assertEqual(rc, 0)
        self.assertNotIn("systemctl stop", calls)
        install = [ln for ln in calls.splitlines() if "install.sh" in ln][0]
        self.assertIn("SLOT17_FIRST_START=1", install)
        self.assertIn("--start", install.split())
        for state, pid, start in (("activating", "0", "--start"), ("activating", "812", "--no-start"),
                                  ("active", "812", "--no-start")):
            with self.subTest(state=state, pid=pid):
                (self.t / "calls.log").write_text("")
                for done in ("firstboot-done", "firstboot-installed"):
                    (self.t / "var" / done).unlink(missing_ok=True)
                (self.t / "boot" / "slot17.txt").write_text(
                    "server=https://x.slot17.cloud\ncar_key=SECRETKEY-0123456789abcdefghijklmnop\n", encoding="utf-8")
                rc, calls = self.run_it(T_LSUSB=stick, T_DETECTOR=state, T_MAINPID=pid)
                self.assertEqual(rc, 0)
                lines = calls.splitlines()
                stop = lines.index("systemctl stop tetra-detector.service")
                install = next(i for i, ln in enumerate(lines) if "install.sh" in ln)
                self.assertLess(stop, install)
                self.assertIn(start, lines[install].split())
                self.assertIn("stopping it for the install", (self.t / "boot" / "slot17-setup.log").read_text())

    def test_a_setup_that_stops_leaves_no_grant_and_no_done(self):
        rc, _ = self.run_it(T_INSTALL_RC="3")
        self.assertEqual(rc, 1)
        self.assertFalse((self.t / "sudoers" / "90-slot17-firstboot").exists())
        self.assertFalse((self.t / "var" / "firstboot-done").exists())
        self.assertFalse((self.t / "var" / "firstboot-installed").exists())


if __name__ == "__main__":
    unittest.main()
