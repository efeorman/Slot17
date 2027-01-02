"""deploy/setup-car.sh's steps, run for real in bash with stand-ins for the receiver, sudo and Python: how often one
setup opens the receiver, which capture calibration measures, and when the receiver choice is saved.

Found in review on 24 November 2026:
  * accepting both default answers calibrated (one opening of the Airspy) and then started the detector (a second
    one) in the same power-up, which the project's rules forbid for a board that can stop responding at a second
    start;
  * the receiver choice was saved before its driver was in, and calibration measured the newest captures,
    whatever made them (tested here since the second review by running the steps, not by reading their text:
    those tests sat in tests/, where the updater's copy has no deploy/ folder, and made every release fail).
The steps are cut out of the real script by their headings and run with the script's own shell options. Needs
bash (Git Bash on Windows); skipped without it.
"""
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SETUP = ROOT / "deploy" / "setup-car.sh"


def find_bash():
    if os.name == "nt":                      # not System32's bash.exe, which is WSL's
        for candidate in (r"C:\Program Files\Git\bin\bash.exe", r"C:\Program Files (x86)\Git\bin\bash.exe"):
            if Path(candidate).is_file():
                return candidate
        return None
    return shutil.which("bash")


BASH = find_bash()
STAND_INS = r'''
BOLD=""; RESET=""                                # as common.sh sets them without a terminal
step() { :; }
ok() { echo "ok: $*"; }
note() { echo "note: $*"; }
die() { echo "stopped: $*"; exit 1; }
ask_yes() { [ "$2" = y ]; }                       # every question answered with its default
ask_text() { echo ""; }
airspy_present() { [ "$PLUGGED" = 1 ]; }
receiver_present() { [ "$PLUGGED" = 1 ]; }
receiver_name() { echo "the $1"; }
configured_receiver() { echo ""; }
apt_install() { echo "apt_install $*" >> "$LOG"; }
lsusb() { :; }
sudo() { echo "sudo $*" >> "$LOG"; return 0; }
journalctl() { case "$*" in *"-b -u"*) [ -n "${JOURNAL_THIS_BOOT:-}" ] && echo "$JOURNAL_THIS_BOOT" ;; esac; return 0; }
systemctl() { [ "$1" = show ] && echo "${ACTIVE_SINCE_BOOT:-0}"; [ "$1" = is-enabled ] && echo "${ENABLED_IS:-enabled}"; return 0; }   # the service's last start, this boot
bash() { echo "bash $*" >> "$LOG"; return "${DRIVER_RC:-0}"; }
recording_now() { echo "${RECORDING_IS:-off}"; }
curl() { [ "${ANSWERS:-0}" = 1 ]; }                         # no server answers in a test
python3() {
    echo "python3 $*" >> "$LOG"
    case "$*" in
        *SLOT17_URL*)                                                     # the display settings writer
            echo "url $SLOT17_URL" >> "$LOG"
            if [ -n "${REAL_PYTHON:-}" ]; then "$REAL_PYTHON" "$@"; fi; return ;;
        *"bluetooth_link.py adapter"*)
            if [ "${ADAPTER:-1}" = 1 ]; then echo '{"present": true}'; elif [ -n "${ADAPTER_JSON:-}" ]; then echo "$ADAPTER_JSON"; fi ;;
        *'get("error")'*) if [ -n "${REAL_PYTHON:-}" ]; then "$REAL_PYTHON" "$@"; fi; return ;;   # the reason, read from that
        *key_id*) [ "${KEY_HERE:-0}" = 1 ]; return ;;                    # a key already on this Pi?
        *"recording.py status"*) echo "recording is ${RECORDING_IS:-off}" ;;
        *"settings.py --show"*) echo "{\"on\": ${BLUETOOTH_IS:-false}}" ;;
        *--new-code*) echo "0000-0000-0000-0000-0000-0000-00W" ;;
        *"--code -"*) cat > /dev/null ;;                                  # the code, on stdin
        *"import paths"*) echo "$IQ" ;;                                   # where captures go
        *capture.py*)                                                     # a capture, named with its tag
            local tag="" prev=""
            for a in "$@"; do [ "$prev" = --tag ] && tag="$a"; prev="$a"; done
            : > "$IQ/20261124-120000_${tag}_392.5000MHz_6Msps.iq" ;;
    esac
    return 0
}
'''


def section(first, until):
    """setup-car.sh's text from the heading `first` up to `until`, with the script's own `set` line before it, and
    its install_publisher, which several steps use."""
    text = SETUP.read_text(encoding="utf-8")
    options = re.search(r"^set -[a-z]+.*$", text, re.M).group(0)
    p = text.index("# The publisher feeds the server")
    publisher = text[p:text.index("# --- 8. display server", p)]
    start = text.index(first)
    return options + "\n" + STAND_INS + publisher + text[start:text.index(until, start)]


@unittest.skipUnless(BASH, "needs bash")
class Steps(unittest.TestCase):
    def run_section(self, first, until, **env):
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            (t / "p0").mkdir()
            (t / "iq").mkdir()
            old = t / "iq" / "20261101-010000_downlink-calibration_392.5000MHz_6Msps.iq"   # another receiver's
            old.write_bytes(b"")
            log = t / "calls.log"
            log.write_text("")
            script = t / "steps.sh"
            script.write_text(section(first, until), encoding="utf-8", newline="\n")
            full = dict(os.environ, HOME=t.as_posix(), LOG=log.as_posix(), IQ=(t / "iq").as_posix(), PROJECT=t.as_posix(),
                        HERE=(t / "deploy").as_posix(), SERVICE="tetra-detector.service", CALIBRATE="ask",
                        START="ask", AUTOSTART="1", RECEIVER="airspy", YES="1", PLUGGED="1", NO_SERVICES="0",
                        ACCEPT_SDRPLAY="0", RECEIVER_PY=(t / "p0" / "receiver.py").as_posix())
            full.update({k: str(v) for k, v in env.items()})
            done = subprocess.run([BASH, script.as_posix()], env=full, capture_output=True, text=True, timeout=60)
            calls = log.read_text().splitlines()
        return done.returncode, calls, done.stdout + done.stderr

    def calibrate_and_start(self, **env):
        rc, calls, out = self.run_section("# --- 11. calibration", 'step "Finished"', **env)
        captures = [c for c in calls if "capture.py" in c]
        starts = [c for c in calls if c.startswith("sudo systemctl start")]
        return captures, starts, calls, out


class OneOpeningPerSetup(Steps):
    def test_the_default_answers_open_the_receiver_once(self):
        """Since 1.9.2 the detector learns the frequency (p0/autocal.py): the defaults no longer calibrate, so the
        one opening is the detector's."""
        captures, starts, _, out = self.calibrate_and_start()
        self.assertEqual((len(captures), len(starts)), (0, 1), out)
        self.assertIn("the detector learns it by itself", out)

    def test_calibrating_and_an_explicit_start_still_open_it_once(self):
        captures, starts, _, out = self.calibrate_and_start(CALIBRATE="yes", START="yes")
        self.assertEqual((len(captures), len(starts)), (1, 0), out)

    def test_without_calibration_it_is_started(self):
        captures, starts, _, out = self.calibrate_and_start(CALIBRATE="no")
        self.assertEqual((len(captures), len(starts)), (0, 1), out)

    def test_without_autostart_the_note_says_how_to_start_it(self):
        captures, starts, _, out = self.calibrate_and_start(AUTOSTART="0", CALIBRATE="yes")
        self.assertEqual(len(starts), 0, out)
        self.assertIn("sudo systemctl start tetra-detector.service", out)

    def test_no_receiver_plugged_in_opens_nothing(self):
        captures, starts, _, out = self.calibrate_and_start(PLUGGED="0")
        self.assertEqual((len(captures), len(starts)), (0, 0), out)

    # Found in review on 26 November 2026: the setup runs only with the detector stopped, so a re-run in the same
    # power-up (an update, Bluetooth or the screen switched later) came after an opening, and its defaults calibrated
    # or started the receiver again.
    def test_after_the_detector_ran_this_power_up_the_defaults_open_nothing(self):
        captures, starts, _, out = self.calibrate_and_start(ACTIVE_SINCE_BOOT="81234567")
        self.assertEqual((len(captures), len(starts)), (0, 0), out)
        self.assertIn("already used the receiver in this power-up", out)
        self.assertIn("starts by itself at the next power-up", out)

    def test_a_detector_without_autostart_is_seen_in_this_boots_journal(self):
        """systemd forgets a stopped unit nothing wants, so its activation time reads 0 again."""
        captures, starts, _, out = self.calibrate_and_start(JOURNAL_THIS_BOOT="READY: first analysis window completed")
        self.assertEqual((len(captures), len(starts)), (0, 0), out)

    def test_after_it_ran_an_explicit_calibration_is_done_and_nothing_more(self):
        captures, starts, _, out = self.calibrate_and_start(ACTIVE_SINCE_BOOT="81234567", CALIBRATE="yes", START="yes")
        self.assertEqual((len(captures), len(starts)), (1, 0), out)
        self.assertIn("if it stops responding", out)

    def test_after_it_ran_an_explicit_start_waits_for_the_next_power_up(self):
        captures, starts, _, out = self.calibrate_and_start(ACTIVE_SINCE_BOOT="81234567", CALIBRATE="no", START="yes")
        self.assertEqual((len(captures), len(starts)), (0, 0), out)

    @unittest.skipUnless(Path("/proc/sys/kernel/random/boot_id").exists(), "needs Linux")
    def test_a_calibration_in_an_earlier_run_counts_until_the_next_power_up(self):
        boot = Path("/proc/sys/kernel/random/boot_id").read_text().strip()
        for noted, opened in ((boot, 0), ("another-boot", 1)):
            with self.subTest(noted=noted), tempfile.TemporaryDirectory() as home:
                (Path(home) / ".config").mkdir()
                (Path(home) / ".config" / "slot17-calibrated-boot").write_text(noted + "\n")
                captures, starts, _, out = self.calibrate_and_start(CALIBRATE="yes", START="yes", HOME=home)
                self.assertEqual((len(captures), len(starts)), (opened, 0), out)

    def test_a_start_asked_for_still_needs_the_whole_receiver(self):
        """First boot asks to start when any known receiver is on USB; one stick of a pair isn't the receiver."""
        captures, starts, _, out = self.calibrate_and_start(CALIBRATE="no", START="yes", PLUGGED="0",
                                                            RECEIVER="rtlsdr2")
        self.assertEqual(len(starts), 0, out)
        self.assertIn("isn't all plugged in", out)


class TheScreenWithoutAServer(Steps):
    """Found in review on 26 November 2026: a screen set up without a display server showed no data, with no word why.
    Since 27 November the publisher, which feeds the screen, runs without a server too, so the screen installs it."""
    def test_a_screen_without_a_server_gets_its_data(self):
        rc, calls, out = self.run_section("# --- 10b. the Pi's own screen", "# --- 11. calibration",
                                          SCREEN="yes", DISPLAY_LINK="no", DISPLAY_CONFIG="/nonexistent/slot17-display.json", RUN_USER="pi")
        self.assertEqual(rc, 0, out)
        self.assertTrue(any("install-publisher.sh" in c for c in calls), calls)
        self.assertTrue(any("install-screen.sh" in c for c in calls), calls)

    def test_the_publisher_is_installed_once(self):
        rc, calls, out = self.run_section("# --- 9. Bluetooth", "# --- 11. calibration", BLUETOOTH="yes", BT_NAME="Slot17",
                                          BT_CODE="0000-0000-0000-0000-0000-0000-00W", SCREEN="yes", DISPLAY_LINK="no",
                                          NOTIFY="no", BT_SETTINGS="/x/bluetooth_config.py", RUN_USER="pi", HOME="/nonexistent")
        self.assertEqual(rc, 0, out)
        self.assertEqual(sum("install-publisher.sh" in c for c in calls), 1, calls)


class Recordings(Steps):
    """1.14.0: the setup asks, off unless someone says yes, and a setup run again keeps what was chosen."""
    def choose(self, **env):
        rc, calls, out = self.run_section("# --- 7b. recordings", "# The publisher feeds the server", RECORDING="ask", **env)
        self.assertEqual(rc, 0, out)
        return [c.split("recording.py ")[1] for c in calls if "recording.py " in c][-1]

    def test_off_by_itself_and_on_when_asked_for(self):
        self.assertEqual(self.choose(), "off")
        rc, calls, out = self.run_section("# --- 7b. recordings", "# The publisher feeds the server", RECORDING="yes")
        self.assertTrue(calls[-1].endswith("recording.py on"), calls)

    def test_the_choices_are_listed_at_the_end(self):
        with tempfile.TemporaryDirectory() as tmp:
            key = Path(tmp) / "key"
            key.write_text("x")
            rc, calls, out = self.run_section('step "Finished"', "cat <<EOF", KEY_FILE=key.as_posix(), RECORDER="recording.py",
                                              BT_SETTINGS="settings.py", DISPLAY_CONFIG=(Path(tmp) / "none").as_posix(),
                                              RECORDING_IS="on", BLUETOOTH_IS="true",
                                              # What was asked for and didn't happen isn't what the list says:
                                              RECORDING="no", DISPLAY_LINK="yes", BLUETOOTH="no")
        self.assertEqual(rc, 0, out)
        rows = [x.split("  ") for x in out.splitlines()]
        got = {r[1].strip(): r[-1].strip() for r in rows if len(r) > 2}
        self.assertEqual(got, {"Receiver": "the airspy", "Updates by themselves": "on", "Starts at power-up": "on", "Recordings": "on",
                               "Display server": "off", "Bluetooth": "on"}, out)


class DisplayServerAddress(Steps):
    """Found in review on 4 December 2026: "203.0.113.5/" lost its port 5732 (the slash went after the port was
    chosen), a hosted name written with http:// would have sent the key over plain HTTP, and an older settings file
    kept its own permissions when it was written again."""
    def connect(self, server, folder, **env):
        return self.run_section("# --- 8. display server", "# --- 9. Bluetooth", DISPLAY_LINK="yes", SERVER=server,
                                PI_KEY="k" * 40, DISPLAY_CONFIG=(folder / "slot17-display.json").as_posix(),
                                RUN_USER="pi", PUBLISHER_DONE="0", **env)

    def test_the_address_as_people_write_it(self):
        cases = {"203.0.113.5": "http://203.0.113.5:5732", "203.0.113.5/": "http://203.0.113.5:5732",
                 "http://203.0.113.5:8080/": "http://203.0.113.5:8080", "k7f2q.slot17.cloud/": "https://k7f2q.slot17.cloud",
                 "http://k7f2q.slot17.cloud": "https://k7f2q.slot17.cloud", "https://example.org/": "https://example.org",
                 # A private link pasted whole, capitals, and a port a hosted server doesn't have:
                 "http://203.0.113.5:5732/?key=abc": "http://203.0.113.5:5732", "K7F2Q.Slot17.cloud": "https://k7f2q.slot17.cloud",
                 "http://k7f2q.slot17.cloud:443": "https://k7f2q.slot17.cloud",
                 "https://https://example.org:8443": "https://example.org:8443",
                 "https://http://example.org": "https://example.org"}
        for given, used in cases.items():
            with self.subTest(given=given), tempfile.TemporaryDirectory() as tmp:
                rc, calls, out = self.connect(given, Path(tmp))
                self.assertEqual(rc, 0, out)
                self.assertIn(f"url {used}", calls)

    def test_what_is_no_address_changes_nothing(self):
        for given in ("my server", "http://", "203.0.113.5:port", "-x", "a;b"):
            with self.subTest(given=given), tempfile.TemporaryDirectory() as tmp:
                rc, calls, out = self.connect(given.replace(" ", "_"), Path(tmp))
                self.assertEqual(rc, 1, out)
                self.assertIn("Nothing was changed", out)
                self.assertEqual([c for c in calls if c.startswith("url ")], [])

    def test_a_pasted_link_is_never_printed(self):
        with tempfile.TemporaryDirectory() as tmp:
            rc, calls, out = self.connect("http://bad_host/?key=SECRETKEY", Path(tmp))
        self.assertEqual(rc, 1, out)
        self.assertNotIn("SECRETKEY", out)

    def test_a_server_that_does_not_answer_replaces_none(self):
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / "slot17-display.json").write_text("{}")
            rc, calls, out = self.connect("203.0.113.5", Path(tmp))
        self.assertEqual(rc, 0, out)
        self.assertIn("is kept", out)
        self.assertEqual([c for c in calls if c.startswith("url ")], [])

    def test_an_older_settings_file_is_replaced_privately(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "slot17-display.json"
            path.write_text("old")
            os.chmod(path, 0o644)
            rc, calls, out = self.connect("203.0.113.5", Path(tmp), REAL_PYTHON=Path(sys.executable).as_posix(), ANSWERS="1")
            self.assertEqual(rc, 0, out)
            import json
            self.assertEqual(json.loads(path.read_text()), {"url": "http://203.0.113.5:5732", "token": "k" * 40})
            if os.name != "nt":
                self.assertEqual(path.stat().st_mode & 0o777, 0o600)
            self.assertFalse((Path(tmp) / "slot17-display.json.new").exists())


class BluetoothWithoutAServer(Steps):
    """Since 27 November 2026 Bluetooth is set up with a pairing code where there is no display server."""
    def bluetooth(self, **env):
        base = dict(BLUETOOTH="yes", BT_NAME="Slot17", BT_CODE="", DISPLAY_LINK="no", YES="0",
                    BT_SETTINGS="/x/bluetooth_config.py", RUN_USER="pi", HOME="/nonexistent")
        base.update(env)
        return self.run_section("# --- 9. Bluetooth", "# --- 10. notifications", **base)

    def test_a_code_from_the_app_goes_in_on_stdin_never_the_command_line(self):
        code = "000G-40R4-0M30-E209-185G-R38E-1W1"
        rc, calls, out = self.bluetooth(BT_CODE=code)
        self.assertEqual(rc, 0, out)
        self.assertTrue(any("--code -" in c for c in calls), calls)
        self.assertFalse(any(code in c for c in calls), calls)
        self.assertTrue(any("install-publisher.sh" in c for c in calls), calls)
        self.assertIn("pairing code", out)

    def test_without_a_code_it_makes_one_and_shows_it(self):
        rc, calls, out = self.bluetooth()
        self.assertEqual(rc, 0, out)
        self.assertTrue(any("--new-code" in c for c in calls), calls)
        self.assertIn("0000-0000-0000-0000-0000-0000-00W", out)

    def test_unattended_without_a_code_skips_with_a_word_on_how(self):
        rc, calls, out = self.bluetooth(YES="1")
        self.assertEqual(rc, 0, out)
        self.assertIn("--bluetooth and type it in", out)
        self.assertFalse(any("--new-code" in c or "--on" in c for c in calls), calls)

    def test_with_a_server_the_key_comes_the_old_way(self):
        rc, calls, out = self.bluetooth(DISPLAY_LINK="yes")
        self.assertEqual(rc, 0, out)
        self.assertTrue(any("--on" in c for c in calls), calls)
        self.assertFalse(any("--new-code" in c or "--code" in c for c in calls), calls)

    def test_a_setup_run_again_keeps_the_key_phones_use(self):
        """Found in review, 27 November 2026: Enter made a new code, and every phone set up before stopped working."""
        rc, calls, out = self.bluetooth(KEY_HERE="1")
        self.assertEqual(rc, 0, out)
        self.assertFalse(any("--new-code" in c for c in calls), calls)
        self.assertTrue(any("--on" in c for c in calls), calls)
        self.assertIn("the key the phones already use", out)

    def test_unattended_with_a_key_already_here_keeps_it(self):
        rc, calls, out = self.bluetooth(KEY_HERE="1", YES="1")
        self.assertEqual(rc, 0, out)
        self.assertNotIn("skipped", out)
        self.assertTrue(any("--on" in c for c in calls), calls)

    def test_no_adapter_skips(self):
        rc, calls, out = self.bluetooth(ADAPTER="0")
        self.assertEqual(rc, 0, out)
        self.assertIn("no Bluetooth adapter", out)

    def test_why_it_couldnt_look_is_said(self):
        """1.9.4: on Raspberry Pi OS Lite python3-dbus was missing, and the note said only "no adapter found"."""
        rc, calls, out = self.bluetooth(ADAPTER="0", ADAPTER_JSON='{"present": null, "error": "missing dbus"}',
                                        REAL_PYTHON=Path(sys.executable).as_posix())
        self.assertEqual(rc, 0, out)
        self.assertIn("isn't running): missing dbus, so this is skipped", out)


class Packages(unittest.TestCase):
    def test_bluetooths_python_packages_are_installed_by_the_setup_and_in_the_image(self):
        """Raspberry Pi OS Lite, the image's base, has neither (its package list of 4 December 2026)."""
        setup = SETUP.read_text(encoding="utf-8")
        packages = re.search(r"^packages=\((.*)\)$", setup, re.M).group(1).split()
        image = (ROOT / "scripts" / "build_image.sh").read_text(encoding="utf-8")
        line = next(ln for ln in image.splitlines() if ln.startswith("apt-get install"))
        for name in ("python3-dbus", "python3-gi"):
            self.assertIn(name, packages)
            self.assertIn(f" {name} ", line)

    def test_pi_bluetooth_is_in_the_image_and_on_a_raspberry_pi(self):
        """A Raspberry Pi 4 on 1.9.4 had Bluetooth only after `pi-bluetooth` was installed by hand (5 December 2026).
        It exists only in Raspberry Pi OS's own archive, so the setup adds it only there; the image always has it."""
        image = (ROOT / "scripts" / "build_image.sh").read_text(encoding="utf-8")
        line = next(ln for ln in image.splitlines() if ln.startswith("apt-get install"))
        self.assertIn(" pi-bluetooth ", line)
        self.assertIn("if wants_pi_bluetooth; then packages+=(pi-bluetooth); fi", SETUP.read_text(encoding="utf-8"))

    @unittest.skipUnless(BASH, "needs bash")
    def test_wants_pi_bluetooth(self):
        common = (ROOT / "deploy" / "common.sh").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            (tmp / "pi").write_bytes(b"Raspberry Pi 4 Model B Rev 1.5\0")
            (tmp / "pc").write_bytes(b"QEMU Virtual Machine\0")
            for name, line in (("rpios", "URIs: http://archive.raspberrypi.com/debian/"),
                               ("bullseye", "deb http://archive.raspberrypi.org/debian/ bullseye main"),
                               ("debian", "URIs: http://deb.debian.org/debian")):
                (tmp / name / "sources.list.d").mkdir(parents=True)
                (tmp / name / "sources.list.d" / "a.sources").write_text(line + "\n", encoding="utf-8")
            script = tmp / "t.sh"
            script.write_text("set -euo pipefail\n" + common + 'wants_pi_bluetooth "$1" "$2" && echo yes || echo no\n',
                              encoding="utf-8", newline="\n")
            for model, apt, want in (("pi", "rpios", "yes"), ("pi", "bullseye", "yes"), ("pi", "debian", "no"),
                                     ("pc", "rpios", "no"), ("missing", "rpios", "no"), ("pi", "missing", "no")):
                with self.subTest(model=model, apt=apt):
                    done = subprocess.run([BASH, script.as_posix(), (tmp / model).as_posix(), (tmp / apt).as_posix()],
                                          capture_output=True, text=True, timeout=30)
                    self.assertEqual(done.stdout.strip(), want, done.stderr)


BUSY_STAND_INS = r'''
systemctl() {
    case "$2" in
        tetra-detector.service) echo "${DETECTOR:-inactive}" ;;
        slot17-firstboot.service) echo "${FIRSTBOOT:-inactive}" ;;
    esac
    return 3                                     # what is-active returns for anything but active
}
id() { echo 1000; }
apt-get() { :; }
tar() { :; }
'''


@unittest.skipUnless(BASH, "needs bash")
class NotBesideTheDetector(unittest.TestCase):
    """A Raspberry Pi 4, 5 December 2026: the install line ran while the detector was starting (`systemctl is-active`
    says "activating", and `is-active --quiet` is false then), and the setup's checks stopped with "another detector
    already owns this runtime lock". install.sh's guard and common.sh's refuse_if_busy, run in bash."""
    def scripts(self):
        common = (ROOT / "deploy" / "common.sh").read_text(encoding="utf-8")
        install = (ROOT / "install.sh").read_text(encoding="utf-8")
        head = install[:install.index('say "Downloading Slot17"')]
        head = head.replace("set -euo pipefail\n", "set -euo pipefail\n" + BUSY_STAND_INS, 1)
        return {"common.sh": "set -euo pipefail\n" + common + BUSY_STAND_INS + "refuse_if_busy\necho passed\n",
                "install.sh": head + "echo passed\n"}

    def run_all(self, **env):
        out = {}
        with tempfile.TemporaryDirectory() as tmp:
            for name, text in self.scripts().items():
                script = Path(tmp) / name
                script.write_text(text, encoding="utf-8", newline="\n")
                full = {k: v for k, v in os.environ.items() if k != "SLOT17_FIRST_START"}
                full.update(env)
                done = subprocess.run([BASH, script.as_posix()], env=full, capture_output=True, text=True, timeout=60)
                out[name] = (done.returncode, done.stdout + done.stderr)
        return out

    def test_states(self):
        for env, said in (({}, "passed"),
                          ({"DETECTOR": "active"}, "the detector is running"),
                          ({"DETECTOR": "activating"}, "the detector is starting"),
                          ({"DETECTOR": "deactivating"}, "the detector is stopping"),
                          ({"DETECTOR": "failed"}, "passed"),
                          ({"FIRSTBOOT": "activating"}, "still doing its first start"),
                          ({"FIRSTBOOT": "activating", "SLOT17_FIRST_START": "1"}, "passed")):
            for name, (rc, out) in self.run_all(**env).items():
                with self.subTest(name, **env):
                    self.assertIn(said, out)
                    self.assertEqual(rc, 0 if said == "passed" else 1, out)


class CalibrationOfItsOwnCapture(Steps):
    def test_calibration_measures_the_capture_it_just_made_and_no_other(self):
        captures, starts, calls, out = self.calibrate_and_start(CALIBRATE="yes", START="no", RECEIVER="rsp1b")
        self.assertEqual(len(captures), 1, out)
        self.assertIn("--receiver rsp1b", captures[0])
        tag = captures[0].split("--tag ")[1].split()[0]
        self.assertTrue(tag.startswith("downlink-calibration-"), tag)
        measured = [c for c in calls if "calibrate.py" in c]
        self.assertEqual(len(measured), 1, out)
        files = measured[0].split("calibrate.py", 1)[1].split()
        self.assertEqual(len(files), 1, measured[0])
        self.assertIn(f"_{tag}_", files[0])
        self.assertNotIn("20261101-010000", measured[0])


class ReceiverChoice(Steps):
    def choose(self, receiver, **env):
        return self.run_section("# --- 1b. the receiver", "# --- 2. this machine", RECEIVER=receiver, **env)

    def test_the_choice_is_saved_only_after_its_driver_is_in(self):
        for receiver, driver in (("rtlsdr2", "install-rtlsdr.sh"), ("rsp1b", "install-sdrplay.sh --accept-licence")):
            with self.subTest(receiver=receiver):
                rc, calls, out = self.choose(receiver, ACCEPT_SDRPLAY="1")
                self.assertEqual(rc, 0, out)
                saved = [i for i, c in enumerate(calls) if f"--set {receiver}" in c]
                installed = [i for i, c in enumerate(calls) if driver in c]
                self.assertEqual((len(saved), len(installed)), (1, 1), calls)
                self.assertLess(installed[0], saved[0])

    def test_a_driver_that_fails_leaves_the_choice_as_it_was(self):
        for receiver in ("rtlsdr2", "rsp1b"):
            with self.subTest(receiver=receiver):
                rc, calls, out = self.choose(receiver, ACCEPT_SDRPLAY="1", DRIVER_RC="1")
                self.assertNotEqual(rc, 0, out)
                self.assertFalse([c for c in calls if "--set" in c], calls)

    def test_the_sdrplay_licence_is_never_accepted_for_you(self):
        rc, calls, out = self.choose("rsp1b")                   # unattended, licence not accepted
        self.assertNotEqual(rc, 0, out)
        self.assertIn("needs your agreement to SDRplay's licence", out)
        self.assertFalse([c for c in calls if "install-sdrplay" in c or "--set" in c], calls)

    def test_an_unknown_receiver_is_refused_before_anything_is_installed(self):
        rc, calls, out = self.choose("hackrf")
        self.assertNotEqual(rc, 0, out)
        self.assertEqual([c for c in calls if c.startswith(("bash", "apt_install")) or "--set" in c], [])


if __name__ == "__main__":
    sys.exit(unittest.main())
