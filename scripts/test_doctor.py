"""`setup.sh doctor` with a pretend machine: the right verdict per part, and it never changes anything."""
import contextlib
import io
import json
import os
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "p0"))       # p0/doctor.py from 1.8.0
import doctor  # noqa: E402

GOOD_HB = {"windows": 100, "samples_in": 6000000, "windows_started": 101, "ready": True, "degraded": False}


class Machine(doctor.Probe):
    """A healthy Pi unless a test changes it. Records every command, to prove it only looks."""

    def __init__(self, **change):
        self.commands = []
        self.files = {
            str(doctor.HEARTBEAT): [json.dumps(GOOD_HB), json.dumps(dict(GOOD_HB, windows=104, samples_in=6600000))],
            str(doctor.DISPLAY_CONFIG): json.dumps({"url": "http://203.0.113.5:5732/api/push", "token": "x" * 40}),
            str(doctor.PUSHOVER_CONFIG): "{}",
            str(doctor.RELEASE_KEY): "key",
            str(doctor.ROOT / "p0/calibration.local.json"): "{}",
            str(doctor.SERVICE_FILE): "ExecStartPre=python preflight.py --offline --tests-if-changed",
            str(doctor.ROOT / "VERSION"): "1.2.9\n",
        }
        self.answers = {
            "lsusb": (0, "Bus 003 Device 002: ID 1d50:60a1 Airspy"),
            "systemctl is-enabled": (0, "enabled"),
            "systemctl is-active": (0, "active"),
            "ip": (0, "default via 172.20.10.1 dev wlan0 proto dhcp"),
            "timedatectl": (0, "yes"),
            "vcgencmd": (0, "throttled=0x0"),
        }
        self.http = (200, None)
        self.free = 300.0
        for key, value in change.items():
            setattr(self, key, value)

    def run(self, *cmd, timeout=5):
        self.commands.append(cmd)
        key = " ".join(cmd[:2]) if cmd[0] == "systemctl" else cmd[0]
        if cmd[0] == sys.executable:
            return 0, "2.2.0 1.14.0"
        return self.answers.get(" ".join(cmd[:2]), self.answers.get(key, (None, "")))

    def listdir(self, path):
        prefix = str(path).rstrip("/\\") + os.sep
        return sorted({k[len(prefix):].split(os.sep)[0] for k in self.files if k.startswith(prefix)})

    def usb(self, name, ids, maker="", product=""):
        d = doctor.USB_SYSFS / name
        self.files[str(d / "idVendor")], self.files[str(d / "idProduct")] = ids.split(":")
        self.files[str(d / "manufacturer")], self.files[str(d / "product")] = maker, product

    def read(self, path):
        value = self.files.get(str(path))
        if isinstance(value, list):
            return value.pop(0) if len(value) > 1 else value[0]
        return value

    def exists(self, path):
        return str(path) in self.files

    def free_gb(self, path):
        return self.free

    def get(self, url, timeout=6):
        return self.http

    def wait(self, seconds):
        pass


def verdicts(machine, role="car"):
    """One run: exit status, {part: level}, and the printed text."""
    seen = []
    real = doctor.diagnose

    def capture(p, r):
        seen.extend(real(p, r))
        return seen
    doctor.diagnose = capture
    try:
        with contextlib.redirect_stdout(io.StringIO()) as out:
            status = doctor.main([role], probe=machine)
    finally:
        doctor.diagnose = real
    return status, {name: level for name, level, _ in seen}, out.getvalue()


class DoctorTests(unittest.TestCase):
    def test_a_healthy_car_computer(self):
        status, rows, text = verdicts(Machine())
        self.assertEqual(status, 0, text)
        self.assertIn("No problems found", text)
        self.assertNotIn(doctor.PROBLEM, rows.values())

    def test_it_only_looks(self):
        m = Machine()
        verdicts(m)
        allowed = {("systemctl", "is-enabled"), ("systemctl", "is-active")}
        for cmd in m.commands:
            if cmd[0] == "systemctl":
                self.assertIn(cmd[:2], allowed)
            self.assertNotIn(cmd[0], ("airspy_info", "airspy_rx", "sudo", "reboot", "kill"))

    def test_an_airspy_in_firmware_update_mode(self):
        def said(*usb):
            m = Machine()
            m.answers["lsusb"] = (1, "")
            for n, ids in enumerate(usb):
                m.usb(f"3-{n + 1}", ids)
            rows = doctor.receiver_rows(m)
            self.assertEqual([r[1] for r in rows], [doctor.PROBLEM])
            return rows[0][2]
        self.assertIn("firmware-update mode", said("1d6b:0002", "1fc9:000c"))
        self.assertIn("If that is your", said("1fc9:000c"), "other devices use that number too")
        self.assertIn("Check the cable", said("1d6b:0002"))
        m = Machine()                                  # a working Airspy beside another board in that mode
        m.usb("3-2", "1fc9:000c")
        self.assertEqual([r[1] for r in doctor.receiver_rows(m)], [doctor.OK])

    def test_no_receiver_is_a_problem(self):
        m = Machine()
        m.answers["lsusb"] = (1, "")
        self.assertEqual(verdicts(m)[1]["Receiver"], doctor.PROBLEM)

    def test_a_stuck_heartbeat_is_a_problem(self):
        m = Machine()
        m.files[str(doctor.HEARTBEAT)] = json.dumps(GOOD_HB)
        self.assertEqual(verdicts(m)[1]["Detector"], doctor.PROBLEM)

    def test_degraded_is_named_and_not_a_restart(self):
        m = Machine()
        bad = dict(GOOD_HB, degraded=True, degraded_reasons=[{"fault": "receiver input very low"}])
        m.files[str(doctor.HEARTBEAT)] = [json.dumps(bad), json.dumps(dict(bad, windows=104))]
        status, rows, text = verdicts(m)
        self.assertEqual(rows["Detector"], doctor.NOTE)
        self.assertIn("receiver input very low", text)
        self.assertIn("Restarting does not help", text)

    def test_no_server_with_bluetooth_is_fine(self):
        """Slot17 without any server (27 November 2026): Bluetooth carries everything in the car."""
        m = Machine()
        m.files.pop(str(doctor.DISPLAY_CONFIG), None)
        m.files[str(doctor.BLUETOOTH_SETTINGS)] = json.dumps({"on": True, "name": "Slot17", "key": "00" * 32})
        m.answers["ip"] = (0, "")
        rows = {name: level for name, level, _ in doctor.check_display(m) + doctor.check_network(m)}
        self.assertEqual(rows, {"Display server": doctor.OK, "Internet": doctor.NOTE})
        m.files[str(doctor.BLUETOOTH_SETTINGS)] = json.dumps({"on": False})
        rows = {name: level for name, level, _ in doctor.check_display(m) + doctor.check_network(m)}
        self.assertEqual(rows, {"Display server": doctor.PROBLEM, "Internet": doctor.PROBLEM})

    def test_unreachable_server_and_no_network(self):
        m = Machine(http=(None, "timed out"))
        m.answers["ip"] = (0, "")
        status, rows, text = verdicts(m)
        self.assertEqual(status, 1)
        self.assertEqual(rows["Display server"], doctor.PROBLEM)
        self.assertEqual(rows["Internet"], doctor.PROBLEM)
        self.assertIn("firewall", text)

    def test_power_disk_and_old_service_file(self):
        m = Machine(free=3.0)
        m.answers["vcgencmd"] = (0, "throttled=0x50005")
        m.files[str(doctor.SERVICE_FILE)] = "ExecStartPre=python preflight.py --offline --tests --require-idle"
        status, rows, text = verdicts(m)
        self.assertEqual(rows["Power"], doctor.PROBLEM)
        self.assertEqual(rows["Storage"], doctor.PROBLEM)
        self.assertEqual(rows["Start-up checks"], doctor.NOTE)

    def test_pushover_switched_off_is_reported(self):
        m = Machine()
        m.files[str(doctor.PUSHOVER_SWITCH)] = json.dumps({"pushover": False})
        self.assertIn("switched off in the app", verdicts(m)[2])

    def bluetooth(self, adapter, on=True, main_conf="[General]\n[GATT]\nClient = false\n", units=None):
        """A Pi with Bluetooth switched on, whose adapter check answers `adapter`; `units` gives
        `systemctl is-active` per unit (active otherwise)."""
        m = Machine()
        m.files[str(doctor.BLUETOOTH_SETTINGS)] = json.dumps({"on": on, "name": "Car 2", "key": "ab" * 32})
        m.files[str(doctor.BLUEZ_MAIN_CONF)] = main_conf
        plain = m.run

        def run(*cmd, timeout=5):
            if any(str(c).endswith("bluetooth_link.py") for c in cmd):
                m.commands.append(cmd)
                return (0 if adapter.get("present") else 1), json.dumps(adapter)
            if cmd[:2] == ("systemctl", "is-active") and units and cmd[2] in units:
                m.commands.append(cmd)
                return 3, units[cmd[2]]
            return plain(*cmd, timeout=timeout)
        m.run = run
        return verdicts(m)

    def test_bluetooth_off_is_only_a_note(self):
        status, rows, text = verdicts(Machine())
        self.assertEqual(rows["Bluetooth"], doctor.NOTE)
        self.assertEqual(status, 0, text)

    def test_bluetooth_on_with_a_working_adapter(self):
        status, rows, text = self.bluetooth({"present": True, "powered": True, "alias": "Car 2"})
        self.assertEqual(rows["Bluetooth"], doctor.OK)
        self.assertIn("shown as Car 2", text)
        self.assertNotIn("ab" * 32, text)                       # the key never shows

    def test_bluetooth_on_without_an_adapter_or_bluez(self):
        self.assertEqual(self.bluetooth({"present": False})[1]["Bluetooth"], doctor.PROBLEM)
        self.assertEqual(self.bluetooth({"present": True, "powered": False})[1]["Bluetooth"], doctor.PROBLEM)
        status, rows, text = self.bluetooth({"present": None, "error": "missing dbus"})
        self.assertEqual(rows["Bluetooth"], doctor.PROBLEM)
        self.assertIn("missing dbus", text)

    def test_phones_asked_to_pair_until_the_gatt_client_is_off(self):
        working = {"present": True, "powered": True, "alias": "Car 2"}
        status, rows, text = self.bluetooth(working, main_conf="[General]\n[GATT]\n#Client = true\n")
        self.assertEqual(rows["Bluetooth"], doctor.NOTE)
        self.assertIn("bash setup.sh car --bluetooth", text)
        self.assertEqual(self.bluetooth(working)[1]["Bluetooth"], doctor.OK)
        self.assertEqual(self.bluetooth(working, main_conf=None)[1]["Bluetooth"], doctor.OK)   # unreadable: no guess

    def test_not_on_the_air_until_the_detector_runs(self):
        """A Raspberry Pi 4, 5 December 2026: paired through bluetoothctl while the detector was still in its
        start-up checks; the link runs in the publisher, which starts with the detector."""
        working = {"present": True, "powered": True, "alias": "Car 2"}
        starting = {"tetra-display-publisher.service": "inactive", "tetra-detector.service": "activating"}
        status, rows, text = self.bluetooth(working, units=starting)
        self.assertEqual(rows["Bluetooth"], doctor.NOTE)
        self.assertIn("not on the air yet", text)
        self.assertIn("once the detector's start-up checks are done", text)
        self.assertIn("not in the phone's Bluetooth settings", text)
        stopped = {"tetra-display-publisher.service": "inactive", "tetra-detector.service": "failed"}
        status, rows, text = self.bluetooth(working, units=stopped)
        self.assertEqual(rows["Bluetooth"], doctor.NOTE)
        self.assertIn("only while the detector runs", text)
        # a detector that stopped by itself later: the publisher, and so the link, stay
        later = {"tetra-detector.service": "failed"}
        self.assertEqual(self.bluetooth(working, units=later)[1]["Bluetooth"], doctor.OK)

    def test_a_starting_detector_says_a_pi_4_takes_minutes(self):
        m = Machine()
        m.answers["systemctl is-active"] = (3, "activating")
        status, rows, text = verdicts(m)
        self.assertEqual(rows["Detector service"], doctor.NOTE)
        self.assertIn("several minutes on a Raspberry Pi 4 after an update", text)

    def test_bluetooth_switched_off_needs_no_adapter_check(self):
        self.assertEqual(self.bluetooth({"present": False}, on=False)[1]["Bluetooth"], doctor.NOTE)

    def test_storage_says_what_it_is_and_whether_it_kept_up(self):
        m = Machine()
        m.answers["findmnt"] = (0, "/dev/mmcblk0p2")
        rows, text = verdicts(m)[1:]
        self.assertEqual(rows["Storage"], doctor.OK)
        self.assertIn("on the SD card", text)
        m = Machine()
        m.answers["findmnt"] = (0, "/dev/mmcblk0p2")
        beat = {"windows": 1, "ready": True, "recorder": {"skipped_data": 161, "written_data": 16652}}
        m.files[str(doctor.HEARTBEAT)] = json.dumps(beat)
        rows, text = verdicts(m)[1:]
        self.assertEqual(rows["Storage"], doctor.NOTE)
        self.assertIn("161 of 16813 recordings", text)
        self.assertIn("Detection is not affected", text)
        m = Machine()
        m.answers["findmnt"] = (0, "/dev/nvme0n1p2")
        self.assertIn("on the NVMe SSD", verdicts(m)[2])

    def test_no_keys_in_the_output(self):
        text = verdicts(Machine())[2]
        self.assertNotIn("x" * 40, text)

    def test_server_role(self):
        m = Machine()
        m.files[str(doctor.SERVER_CONFIG)] = json.dumps({"port": 5732, "viewer_key": "v" * 30, "pi_token": "p" * 40})
        status, rows, text = verdicts(m, "server")
        self.assertEqual(status, 0, text)
        self.assertNotIn("v" * 30, text)
        self.assertNotIn("p" * 40, text)

    def test_the_version_is_what_runs_not_the_stale_version_file(self):
        """Found on the Pi, 18 Nov: signed updates never bring VERSION, so it said "unknown"."""
        m = Machine()
        del m.files[str(doctor.ROOT / "VERSION")]
        self.assertIn("software unknown", verdicts(m)[2])
        m = Machine()
        m.files[str(doctor.ROOT / "VERSION")] = "1.2.1\n"
        m.files[str(doctor.ROOT / "p0/version.py")] = 'RELEASE = "x"\nSOFTWARE = "1.2.9"\n'
        self.assertIn("software 1.2.9", verdicts(m)[2])

    def test_calibration_says_what_the_file_says(self):
        """Found on the Pi: its own measurement is in calibration.json, so "shipped example" was wrong."""
        m = Machine()
        del m.files[str(doctor.ROOT / "p0/calibration.local.json")]
        m.files[str(doctor.ROOT / "p0/calibration.json")] = json.dumps(
            {"measured_utc": "2026-11-03T23:30:00+00:00", "median_ppm": 4.09})
        text = verdicts(m)[2]
        self.assertIn("+4.09 ppm, measured 2026-11-03", text)
        self.assertNotIn("shipped example", text)
        self.assertIn("not learned yet", text)

    def test_calibration_learned_by_the_detector(self):
        """From 1.9.2 the detector learns it (p0/autocal.py); the newest receiver's value is shown."""
        m = Machine()
        m.files[str(doctor.ROOT / "p0/calibration.learned.local.json")] = json.dumps({"receivers": {
            "a": {"median_ppm": -1.0, "bursts": 30, "channels": 4, "measured_utc": "2026-12-01T10:00:00+00:00"},
            "b": {"median_ppm": 3.84, "bursts": 99, "channels": 6, "measured_utc": "2026-12-05T10:00:00+00:00"}}})
        text = verdicts(m)[2]
        self.assertIn("learned by the detector: +3.84 ppm from 99 bursts on 6 channels, 2026-12-05", text)

    def test_calibration_of_the_receiver_in_use(self):
        """A Pi 4, 6 December 2026: the doctor said "learned -0.00 ppm" (a stand-in's entry from the start-up
        checks) while the detector, on two sticks with one serial, said "none yet". The heartbeat names the
        receiver in use; its own entry is shown, or none."""
        pair = {"kind": "rtlsdr2", "sample_rate_hz": 6000000, "serials": ["00000001", "00000001"], "stick_ppm": [0, 0]}
        stand_in = dict(pair, serials=["00000001", "00000002"])
        learned = {"receivers": {
            "mine": {"receiver": pair, "median_ppm": 1.5, "bursts": 40, "channels": 3,
                     "measured_utc": "2026-12-01T10:00:00+00:00"},
            "test": {"receiver": stand_in, "median_ppm": -0.0, "bursts": 146, "channels": 3,
                     "measured_utc": "2026-12-06T10:00:00+00:00"}}}
        m = Machine()
        m.files[str(doctor.ROOT / "p0/calibration.learned.local.json")] = json.dumps(learned)
        m.files[str(doctor.HEARTBEAT)] = json.dumps(dict(GOOD_HB, frequency_correction={
            "ppm": 1.5, "source": "learned", "receiver": pair}))
        self.assertIn("learned by the detector: +1.50 ppm from 40 bursts on 3 channels, 2026-12-01", verdicts(m)[2])
        del learned["receivers"]["mine"]
        m = Machine()
        del m.files[str(doctor.ROOT / "p0/calibration.local.json")]
        m.files[str(doctor.ROOT / "p0/calibration.learned.local.json")] = json.dumps(learned)
        m.files[str(doctor.HEARTBEAT)] = json.dumps(dict(GOOD_HB, frequency_correction={
            "ppm": 0.0, "source": "none", "receiver": pair}))
        text = verdicts(m)[2]
        self.assertIn("not learned yet", text)
        self.assertNotIn("-0.00", text)

    def test_the_raspberry_pi_4_mode_says_how_much_is_analysed(self):
        """1.9.6 (slowmode.py): a Pi 4 with the RTL-SDR pair passes over what it can't keep up with."""
        self.assertNotIn("Speed", verdicts(Machine())[2])                 # mode off, as on a Pi 5: no line
        for slow, words in (({"why": "Raspberry Pi 4 Model B Rev 1.5", "share": None}, "once it has run a minute"),
                            ({"why": "x", "share": 0.39}, "the detector analyses 39% of the time"),
                            ({"why": "x", "share": 0.99}, "keeps up (99% of the time analysed)")):
            m = Machine()
            m.files[str(doctor.HEARTBEAT)] = json.dumps(dict(GOOD_HB, slow_computer=slow))
            self.assertIn(words, verdicts(m)[2])

    def test_json_for_the_apps(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            status = doctor.main(["car", "--json"], probe=Machine(answers=dict(Machine().answers, lsusb=(1, ""))))
        found = json.loads(out.getvalue())
        self.assertEqual(status, 1)
        self.assertEqual(found["software"], "1.2.9")
        self.assertTrue(all(len(row) == 3 and row[1] in ("ok", "note", "PROBLEM") for row in found["items"]))
        self.assertIn("PROBLEM", [row[1] for row in found["items"]])
        self.assertNotIn("x" * 40, out.getvalue(), "no key in what goes to the apps")


class ClosedFolders(unittest.TestCase):
    """1.9.13: a Raspberry Pi 4 user's /opt/slot17-display was closed to their user, Path.exists raised
    PermissionError, and `setup.sh doctor` stopped with a traceback before saying anything."""

    def test_a_folder_this_user_may_not_enter_counts_as_there(self):
        from unittest import mock
        with mock.patch.object(doctor.Path, "exists", side_effect=PermissionError(13, "Permission denied")):
            self.assertTrue(doctor.Probe().exists(doctor.SERVER_CONFIG))
        with mock.patch.object(doctor.Path, "exists", side_effect=OSError(5, "Input/output error")):
            self.assertFalse(doctor.Probe().exists("/somewhere"))

    def test_under_sudo_the_settings_are_the_users_own(self):
        """1.9.13: under sudo the doctor looked in /root/.config and called a set-up Pi unconfigured."""
        from types import SimpleNamespace
        users = {"afterburner27": SimpleNamespace(pw_dir="/home/afterburner27")}.__getitem__
        self.assertEqual(doctor.user_home({"SUDO_USER": "afterburner27"}, 0, users), Path("/home/afterburner27"))
        self.assertEqual(doctor.user_home({"SUDO_USER": "afterburner27"}, 1000, users), Path.home(), "not root")
        self.assertEqual(doctor.user_home({}, 0, users), Path.home(), "root itself")
        self.assertEqual(doctor.user_home({"SUDO_USER": "gone"}, 0, users), Path.home(), "an unknown user")

    def test_that_pi_is_still_taken_for_a_car(self):
        from unittest import mock

        def exists(path, *args, **kw):
            if str(path) == str(doctor.SERVER_CONFIG):
                raise PermissionError(13, "Permission denied")
            return str(path) == str(doctor.HEARTBEAT.parent)
        with mock.patch.object(doctor.Path, "exists", exists):
            self.assertEqual(doctor.guess_role(doctor.Probe()), "car")


class BiasT(unittest.TestCase):
    """1.9.17: a Bias-T line only when the settings file sets it; on is a note, a refused value a problem."""

    def rows(self, data, kind="rtlsdr2"):
        m = Machine()
        m.files[str(doctor.RECEIVER_SETTINGS)] = json.dumps(dict(data, kind=kind))
        m.files[str(doctor.RTLSDR_LIBRARIES[0])] = "lib"
        m.answers["lsusb"] = (0, "Bus 001 Device 003: ID 0bda:2838 Realtek\nBus 001 Device 004: ID 0bda:2838 Realtek")
        return {name: (level, text) for name, level, text in doctor.check_receiver(m)}

    def test_off_says_nothing(self):
        for data in ({}, {"bias_t": False}, {"bias_t": {"a": False, "b": False}}):
            self.assertNotIn("Bias-T", self.rows(data), data)

    def test_on_is_a_note(self):
        level, text = self.rows({"bias_t": {"b": True}})["Bias-T"]
        self.assertEqual(level, doctor.NOTE)
        self.assertIn("on for stick B:", text)
        self.assertIn("on for both sticks", self.rows({"bias_t": True})["Bias-T"][1])
        self.assertIn("on for the receiver", self.rows({"bias_t": True}, kind="airspy")["Bias-T"][1])

    def test_a_value_the_detector_refuses_is_a_problem(self):
        for data, kind in (({"bias_t": "on"}, "rtlsdr2"), ({"bias_t": {"a": True}}, "airspy"),
                           ({"bias_t": {"c": True}}, "rtlsdr2")):
            level, text = self.rows(data, kind)["Bias-T"]
            self.assertEqual(level, doctor.PROBLEM, data)
            self.assertIn("won't start", text)


class ReceiverKinds(unittest.TestCase):
    """The receiver line follows the receiver setup chose (p0/receiver.py); the Airspy's is unchanged."""

    def rsp(self, **change):
        m = Machine(**change)
        m.files[str(doctor.RECEIVER_SETTINGS)] = json.dumps({"kind": "rsp1b"})
        m.files[str(doctor.SDRPLAY_LIBRARIES[0])] = "lib"
        m.answers["lsusb"] = (0, "Bus 001 Device 004: ID 1df7:3050 SDRplay RSP1B")
        return m

    def rows(self, m):
        return {name: (level, text) for name, level, text in doctor.check_receiver(m)}

    def test_no_settings_file_is_the_airspy_as_before(self):
        self.assertEqual(self.rows(Machine()), {"Receiver": (doctor.OK, "Airspy found on USB (not opened)")})

    def test_a_settings_file_that_cannot_be_read_is_a_problem(self):
        """The detector refuses such a file (receiver.configured), so the doctor mustn't call it a working
        Airspy. Until 24 November 2026 it did (found in review)."""
        for text in ("", "{", "[1]", json.dumps({"gain": {}}), json.dumps({"kind": 7}), None):
            m = Machine()
            m.files[str(doctor.RECEIVER_SETTINGS)] = text
            level, message = self.rows(m)["Receiver"]
            self.assertEqual(level, doctor.PROBLEM, text)
            self.assertIn("can't be read", message)

    def test_a_working_rsp1b(self):
        rows = self.rows(self.rsp())
        self.assertEqual(rows["Receiver"], (doctor.OK, "SDRplay RSP1B found on USB (not opened)"))
        self.assertEqual(rows["SDRplay API"][0], doctor.OK)
        status, verdict, text = verdicts(self.rsp())
        self.assertEqual(status, 0, text)

    def test_an_rsp1b_without_its_api_or_service(self):
        m = self.rsp()
        del m.files[str(doctor.SDRPLAY_LIBRARIES[0])]
        self.assertIn("setup.sh car --receiver rsp1b", self.rows(m)["SDRplay API"][1])
        m = self.rsp()
        m.answers["systemctl is-active"] = (3, "inactive")
        self.assertEqual(self.rows(m)["SDRplay API"][0], doctor.PROBLEM)

    def test_an_rsp1b_not_plugged_in(self):
        m = self.rsp()
        m.answers["lsusb"] = (1, "")
        self.assertEqual(self.rows(m)["Receiver"][0], doctor.PROBLEM)

    def rtl(self, sticks=2):
        m = Machine()
        m.files[str(doctor.RECEIVER_SETTINGS)] = json.dumps({"kind": "rtlsdr2"})
        m.files[str(doctor.RTLSDR_LIBRARIES[0])] = "lib"
        lines = ["Bus 003 Device 002: ID 1d50:60a1 Airspy", "Bus 001 Device 001: ID 1d6b:0002 Linux Foundation"]
        lines += [f"Bus 001 Device 00{k + 3}: ID 0bda:{'2838' if k % 2 == 0 else '2832'} Realtek RTL2838UHIDIR"
                  for k in range(sticks)]
        m.answers["lsusb"] = (0, "\n".join(lines))
        return m

    def test_a_working_rtl_pair(self):
        rows = self.rows(self.rtl())
        self.assertEqual(rows["Receiver"], (doctor.OK, "both RTL-SDRs of the pair found on USB (not opened)"))
        self.assertEqual(rows["librtlsdr"][0], doctor.OK)
        self.assertNotIn("Television driver", rows)
        status, verdict, text = verdicts(self.rtl())
        self.assertEqual(status, 0, text)

    def test_an_rtl_pair_short_of_a_stick_or_with_one_too_many(self):
        self.assertIn("1 of the pair's two", self.rows(self.rtl(sticks=1))["Receiver"][1])
        self.assertEqual(self.rows(self.rtl(sticks=0))["Receiver"][0], doctor.PROBLEM)
        self.assertIn("exactly two", self.rows(self.rtl(sticks=3))["Receiver"][1])

    def test_an_rtl_pair_without_librtlsdr_or_with_the_tv_driver(self):
        m = self.rtl()
        del m.files[str(doctor.RTLSDR_LIBRARIES[0])]
        self.assertIn("setup.sh car --receiver rtlsdr2", self.rows(m)["librtlsdr"][1])
        m = self.rtl()
        m.files[str(doctor.DVB_MODULE)] = ""
        self.assertEqual(self.rows(m)["Television driver"][0], doctor.NOTE)

    def test_an_rtl_sdr_blog_v4l_or_old_v4_needs_its_own_driver(self):
        """Found in review, 26 November 2026: an older driver takes the V4L for an R820T, and tunes the V4 with the
        wrong reference below librtlsdr 2.0.0."""
        m = self.rtl()
        m.usb("1-1", "0bda:2838", "RTLSDRBlog", "Blog V4L")
        m.usb("1-2", "0bda:2838", "RTLSDRBlog", "Blog V4L")
        m.answers["dpkg-query -W"] = (0, "2.0.2-2+b1")
        self.assertEqual(self.rows(m)["RTL-SDR driver"][0], doctor.PROBLEM)
        m.files[str(doctor.RTLSDR_BLOG_MARK)] = "aed0ea19f3a273370a13c9009b96313c75d54c7b"
        self.assertEqual(self.rows(m)["RTL-SDR driver"][0], doctor.OK)
        m = self.rtl()
        m.usb("1-1", "0bda:2838", "RTLSDRBlog", "Blog V4")
        m.answers["dpkg-query -W"] = (0, "0.6.0-4")
        self.assertIn("V4 on librtlsdr 0.6.0-4", self.rows(m)["RTL-SDR driver"][1])
        m.answers["dpkg-query -W"] = (0, "2.0.2-2+b1")
        self.assertNotIn("RTL-SDR driver", self.rows(m))
        m = self.rtl()
        m.usb("1-1", "0bda:2838", "Realtek", "RTL2838UHIDIR")
        self.assertNotIn("RTL-SDR driver", self.rows(m))

    def test_a_pi_5s_usb_ports(self):
        m = self.rtl()
        m.files[str(doctor.PI_MODEL)] = "Raspberry Pi 5 Model B Rev 1.0"
        m.usb("1-1", "0bda:2838")
        m.usb("3-1", "0bda:2838")
        m.usb("3-2", "19d2:1405", "ZTE", "MF833N")
        m.answers["vcgencmd get_config"] = (0, "usb_max_current_enable=0")
        rows = self.rows(m)
        self.assertIn("shares a USB controller", rows["USB ports"][1])
        self.assertIn("600 mA", rows["USB power"][1])
        self.assertIn("before the 4G stick", rows["USB power"][1])
        m.answers["vcgencmd get_config"] = (0, "usb_max_current_enable=1")
        del m.files[str(doctor.USB_SYSFS / "3-2" / "idVendor")]
        rows = self.rows(m)
        self.assertNotIn("USB ports", rows)
        self.assertNotIn("USB power", rows)

    def test_an_unknown_receiver_in_the_settings(self):
        m = Machine()
        m.files[str(doctor.RECEIVER_SETTINGS)] = json.dumps({"kind": "hackrf"})
        self.assertEqual(self.rows(m)["Receiver"][0], doctor.PROBLEM)


if __name__ == "__main__":
    unittest.main()
