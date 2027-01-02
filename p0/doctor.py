#!/usr/bin/env python3
"""`bash setup.sh doctor`: one plain verdict per part, for "why does it not work?".

Only looks: it never opens the receiver, never starts, stops or restarts a service and changes no file.
It reads the detector's heartbeat twice, two seconds apart, rather than trusting the clock: the car
computer has no clock of its own and boots with a wrong time.

Exit status 0 when nothing is a problem, 1 otherwise. Paste the output into a help request; it
contains no keys or passwords (the server address is shown, the keys are not).

It lives in p0/ (from 1.8.0; deploy/doctor.py starts it) so that signed updates keep it current: the apps'
setup check and support packages run `p0/doctor.py car --json` through the publisher.
"""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[1]


def user_home(env=None, euid=None, lookup=None):
    """The home of whoever ran the check, also under sudo (1.9.13). As root through sudo, Path.home() is /root,
    and the doctor said that the server, Bluetooth, Pushover, the updates and the receiver were not set up (a
    Raspberry Pi 4 user, 6 December 2026: "no Airspy" for an RTL-SDR pair). The settings are the sudo user's."""
    env = os.environ if env is None else env
    euid = getattr(os, "geteuid", lambda: -1)() if euid is None else euid
    user = env.get("SUDO_USER")
    if euid == 0 and user and user != "root":
        try:
            if lookup is None:
                import pwd
                lookup = pwd.getpwnam
            return Path(lookup(user).pw_dir)
        except (ImportError, KeyError, OSError):
            pass
    return Path.home()


HOME = user_home()
HEARTBEAT = Path("/run/tetra/watch.heartbeat")
BLUEZ_MAIN_CONF = Path("/etc/bluetooth/main.conf")
DISPLAY_CONFIG = HOME / ".config/slot17-display.json"
PUSHOVER_CONFIG = HOME / ".config/tetra-pushover.json"
PUSHOVER_SWITCH = HOME / ".config/slot17-notify.json"
BLUETOOTH_SETTINGS = HOME / ".config/slot17-bluetooth.json"
PUBLISHER_SERVICE = "tetra-display-publisher.service"     # runs the Bluetooth link, and starts with the detector
RELEASE_KEY = HOME / ".config/slot17-release-key.pub"
SERVICE_FILE = Path("/etc/systemd/system/tetra-detector.service")
BOOT_ID = Path("/proc/sys/kernel/random/boot_id")
SERVER_CONFIG = Path("/opt/slot17-display/config.json")
KIOSK_UNIT = Path("/etc/systemd/system/slot17-kiosk.service")       # the car computer's own screen
AIRSPY_USB = "1d50:60a1"
NXP_DFU_USB = "1fc9:000c"       # the update mode of the NXP chip in an Airspy, but also in others (a HackRF)
RECEIVER_SETTINGS = HOME / ".config/slot17-receiver.json"
# kind: the name people see, its USB ID (vendor:product); as in p0/receiver.py.
RECEIVERS = {"airspy": ("Airspy Mini", AIRSPY_USB), "rsp1b": ("SDRplay RSP1B", "1df7:3050"),
             "rsp1a": ("SDRplay RSP1A", "1df7:3000"), "rtlsdr2": ("RTL-SDR pair", "0bda:2838")}
SDRPLAY_LIBRARIES = (Path("/usr/local/lib/libsdrplay_api.so.3"), Path("/usr/lib/libsdrplay_api.so.3"))
RTLSDR_USB = ("0bda:2838", "0bda:2832")
RTLSDR_LIBRARIES = tuple(Path(d) / "librtlsdr.so.0" for d in ("/usr/lib/aarch64-linux-gnu", "/usr/lib/x86_64-linux-gnu",
                                                              "/usr/lib/arm-linux-gnueabihf", "/usr/local/lib", "/usr/lib"))
DVB_MODULE = Path("/sys/module/dvb_usb_rtl28xxu")       # Linux's DVB-T television driver for these sticks
# RTL-SDR Blog's own driver, built by deploy/install-rtlsdr.sh for a V4L, or a V4 on a librtlsdr older than 2.0.0.
RTLSDR_BLOG_MARK = Path("/usr/local/share/slot17/rtl-sdr-blog.commit")
USB_SYSFS = Path("/sys/bus/usb/devices")
PI_MODEL = Path("/proc/device-tree/model")
# Mobile-internet sticks by USB vendor: ZTE, Huawei, Quectel, Sierra Wireless, SIMCom.
MODEM_VENDORS = ("19d2", "12d1", "2c7c", "1199", "1e0e")

OK, NOTE, PROBLEM = "ok", "note", "PROBLEM"


class Probe:
    """Everything the doctor learns from the machine, in one place, so tests can pretend."""

    def run(self, *cmd, timeout=5):
        """(exit status, output), or (None, "") when the command does not exist or hangs."""
        try:
            out = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
        except (OSError, subprocess.TimeoutExpired):
            return None, ""
        return out.returncode, (out.stdout or "").strip()

    def read(self, path):
        try:
            return Path(path).read_text(encoding="utf-8")
        except (OSError, UnicodeDecodeError):
            return None

    def exists(self, path):
        """Whether it is there. A folder on the way that this user may not enter means yes: the folder is there,
        and so, as far as can be seen, is what is in it (1.9.13). Before, Path.exists raised there and the whole
        check stopped: a Raspberry Pi 4 user's /opt/slot17-display, 6 December 2026. Other errors mean no."""
        try:
            return Path(path).exists()
        except PermissionError:
            return True
        except OSError:
            return False

    def listdir(self, path):
        try:
            return sorted(os.listdir(path))
        except OSError:
            return []

    def free_gb(self, path):
        try:
            return shutil.disk_usage(path).free / 1e9
        except OSError:
            return None

    def get(self, url, timeout=6):
        """(HTTP status, None) or (None, why)."""
        try:
            with urllib.request.urlopen(url, timeout=timeout) as resp:  # noqa: S310 - our own server
                return resp.status, None
        except urllib.error.HTTPError as exc:
            return exc.code, None
        except (urllib.error.URLError, OSError, ValueError) as exc:
            return None, str(getattr(exc, "reason", exc))

    def wait(self, seconds):
        time.sleep(seconds)


def _json(text):
    try:
        data = json.loads(text) if text else None
    except ValueError:
        return None
    return data if isinstance(data, dict) else None


def check_python(p):
    v = sys.version_info
    if v < (3, 10):
        return [("Python", PROBLEM, f"{v.major}.{v.minor}; Slot17 needs 3.10 or newer")]
    status, out = p.run(sys.executable, "-c", "import numpy, scipy; print(numpy.__version__, scipy.__version__)")
    if status != 0:
        return [("Python", PROBLEM, f"{v.major}.{v.minor}, but NumPy or SciPy is missing: run the setup again")]
    return [("Python", OK, f"{v.major}.{v.minor}, NumPy and SciPy {out}")]


UNREADABLE = "unreadable"


def receiver_kind(p):
    """The receiver setup chose (p0/receiver.py), the Airspy Mini when nothing is set; UNREADABLE for a file that
    exists but can't be read (the detector refuses it, so this mustn't pass it as the Airspy); None for a kind
    this doctor doesn't know."""
    if not p.exists(RECEIVER_SETTINGS):
        return "airspy"
    data = _json(p.read(RECEIVER_SETTINGS))
    if data is None or not isinstance(data.get("kind"), str):
        return UNREADABLE
    return data["kind"] if data["kind"] in RECEIVERS else None


def check_receiver(p):
    """The receiver, its driver, its bias-T when set, and on a Pi 5 its USB ports."""
    rows = receiver_rows(p)
    kind = receiver_kind(p)
    if kind in RECEIVERS:
        rows += bias_t_rows(p, kind)
        rows += check_usb(p, kind)
    return rows


def bias_t_rows(p, kind):
    """Bias-T, only when the settings file sets it (1.9.17; as p0/receiver.py's bias_t_for reads it): on is a note,
    because power then goes up the antenna cable; a value the detector refuses is a problem. Off says nothing."""
    data = _json(p.read(RECEIVER_SETTINGS)) if p.exists(RECEIVER_SETTINGS) else None
    value = data.get("bias_t", False) if isinstance(data, dict) else False
    pair = kind == "rtlsdr2"
    if value is False or (isinstance(value, dict) and pair and value and set(value) <= {"a", "b"}
                          and all(v is False for v in value.values())):
        return []
    if value is True:
        on = "both sticks" if pair else "the receiver"
    elif pair and isinstance(value, dict) and value and set(value) <= {"a", "b"} \
            and all(isinstance(v, bool) for v in value.values()):
        on = " and ".join(f"stick {k.upper()}" for k in ("a", "b") if value.get(k))
    else:
        return [("Bias-T", PROBLEM, f"\"bias_t\" in {RECEIVER_SETTINGS} is {json.dumps(value)}; the detector won't start "
                                    "with it. It takes true or false" + (', or {"a": true, "b": false} per stick' if pair else ""))]
    return [("Bias-T", NOTE, f"on for {on}: about 4.5 V goes up the antenna cable, for an LNA or active antenna fed "
                             "through it. An antenna or splitter that shorts DC must not be on that cable")]


def receiver_rows(p):
    kind = receiver_kind(p)
    if kind == UNREADABLE:
        return [("Receiver", PROBLEM, f"{RECEIVER_SETTINGS} can't be read, and the detector won't start with it: "
                                      "run bash setup.sh car --receiver KIND")]
    if kind is None:
        return [("Receiver", PROBLEM, f"{RECEIVER_SETTINGS} names an unknown receiver: run bash setup.sh car")]
    if kind == "airspy":
        status, _ = p.run("lsusb", "-d", AIRSPY_USB)
        if status is None:
            return [("Receiver", NOTE, "cannot tell: lsusb is missing (sudo apt install usbutils)")]
        if status != 0 and any(ids == NXP_DFU_USB for _, (ids, _, _) in usb_devices(p)):
            # GitHub issue 5, 30 December 2026. The number doesn't prove it is the Airspy, and Airspy publishes no
            # drawing of the switch, so this names no position.
            return [("Receiver", PROBLEM, "no Airspy on USB, but a chip in firmware-update mode is. If that is your "
                                          "Airspy Mini, its small internal switch may have moved: with the computer "
                                          "off and the Airspy unplugged, put it in the other position. If that "
                                          "doesn't help, ask Airspy's support")]
        if status != 0:
            return [("Receiver", PROBLEM, "no Airspy on USB. Check the cable; if it was plugged in, unplug it, plug it "
                                          "back in and power the computer off and on")]
        return [("Receiver", OK, "Airspy found on USB (not opened)")]
    if kind == "rtlsdr2":
        return check_rtl_pair(p)
    name, usb = RECEIVERS[kind]
    out = []
    status, _ = p.run("lsusb", "-d", usb)
    if status is None:
        out.append(("Receiver", NOTE, "cannot tell: lsusb is missing (sudo apt install usbutils)"))
    elif status != 0:
        out.append(("Receiver", PROBLEM, f"no {name} on USB. Check the cable; if it was plugged in, unplug it and plug "
                                         "it back in"))
    else:
        out.append(("Receiver", OK, f"{name} found on USB (not opened)"))
    # The SDRplay API: SDRplay's installer puts the library in /usr/local/lib and runs its service as sdrplay.service.
    if not any(p.exists(path) for path in SDRPLAY_LIBRARIES):
        out.append(("SDRplay API", PROBLEM, f"not installed: run bash setup.sh car --receiver {kind}"))
    else:
        _, active = p.run("systemctl", "is-active", "sdrplay.service")
        if active == "active":
            out.append(("SDRplay API", OK, "installed; its service runs"))
        else:
            out.append(("SDRplay API", PROBLEM, f"installed, but its service is {active or 'not running'}: "
                                                "sudo systemctl enable --now sdrplay"))
    return out


def check_rtl_pair(p):
    """Both sticks on USB (counted, not opened), librtlsdr installed, and whether the television driver is loaded."""
    out = []
    status, listing = p.run("lsusb")
    if status is None:
        out.append(("Receiver", NOTE, "cannot tell: lsusb is missing (sudo apt install usbutils)"))
    else:
        n = sum(1 for line in (listing or "").lower().splitlines() if any(f"id {u}" in line for u in RTLSDR_USB))
        if n == 2:
            out.append(("Receiver", OK, "both RTL-SDRs of the pair found on USB (not opened)"))
        elif n < 2:
            out.append(("Receiver", PROBLEM, f"{n} of the pair's two RTL-SDRs on USB. Check both cables; two sticks "
                                             "are happier on a powered hub or on the computer's own ports"))
        else:
            out.append(("Receiver", PROBLEM, f"{n} RTL-SDRs on USB; Slot17 uses exactly two: unplug the others"))
    if any(p.exists(path) for path in RTLSDR_LIBRARIES):
        out.append(("librtlsdr", OK, "installed"))
    else:
        out.append(("librtlsdr", PROBLEM, "not installed: run bash setup.sh car --receiver rtlsdr2"))
    # An RTL-SDR Blog V4L, or a V4 on a librtlsdr older than 2.0.0, needs RTL-SDR Blog's own driver: an older one
    # takes the V4L for an R820T, and tunes the V4 with the wrong reference (found in review, 26 November 2026).
    _, version = p.run("dpkg-query", "-W", "-f=${Version}", "librtlsdr0")
    why = blog_driver_needed([m for _, m in usb_devices(p) if m[0] in RTLSDR_USB], version)
    if why and not p.exists(RTLSDR_BLOG_MARK):
        out.append(("RTL-SDR driver", PROBLEM, f"{why} needs RTL-SDR Blog's own driver: run bash ~/Slot17/setup.sh "
                                               "car --receiver rtlsdr2, which builds it"))
    elif why:
        out.append(("RTL-SDR driver", OK, "RTL-SDR Blog's own driver is built, for the V4 and V4L"))
    if p.exists(DVB_MODULE):
        out.append(("Television driver", NOTE, "loaded; librtlsdr detaches it when the detector opens the sticks, and "
                                               "bash deploy/install-rtlsdr.sh keeps it off after the next power-up"))
    return out


# What update.fetch_after_failed_check answered, in words (1.9.10).
FIX_WORDS = {"staged": "fetched, it installs at the next start",
             "a release is already waiting": "one is waiting, it installs at the next start",
             "nothing newer": "none yet: nothing newer than this software",
             "no network": "not fetched: no network in time",
             "off": "none: signed updates are off on this Pi"}


def start_check_file():
    """preflight's record of the check at each start (1.9.10)."""
    return Path(os.environ.get("SLOT17_STATE_DIR") or HOME / ".local" / "state" / "slot17") / "start-check.json"


def failed_start_check(p):
    """Why the detector didn't start at this power-up, when its start check says so (1.9.10), else None. Until then
    the doctor said only "its last start failed, read the journal"."""
    rec = _json(p.read(start_check_file()))
    if not rec or rec.get("passed") is not False or rec.get("boot") != (p.read(BOOT_ID) or "unknown").strip():
        return None
    failed = [f for f in (rec.get("failed") or []) if isinstance(f, dict)]
    what = "; ".join(f"{str(f.get('test', '')).rsplit('.', 1)[-1]}: {f.get('why', '')}" for f in failed[:2]) \
        or "; ".join(str(e) for e in (rec.get("errors") or [])[:2]) or "no reason recorded"
    words = f"its start check failed at this power-up: {what}. Until it passes, neither the detector nor the app's link runs"
    if rec.get("fix"):
        words += ". A fix: " + FIX_WORDS.get(str(rec["fix"]), str(rec["fix"]))
    return words


def check_service(p):
    _, enabled = p.run("systemctl", "is-enabled", "tetra-detector.service")
    _, active = p.run("systemctl", "is-active", "tetra-detector.service")
    out = []
    if enabled in ("", "not-found") or not enabled:
        return [("Detector service", PROBLEM, "not installed: run bash setup.sh car")]
    if enabled != "enabled":
        out.append(("Starts at power-up", NOTE, f"no ({enabled}); start it by hand with sudo systemctl start tetra-detector"))
    else:
        out.append(("Starts at power-up", OK, "yes"))
    if active == "active":
        out.append(("Detector service", OK, "running"))
    elif active == "activating":
        why = failed_start_check(p)
        out.append(("Detector service", PROBLEM, why + "; it is now looking for a network to fetch one") if why else
                   ("Detector service", NOTE, "starting: its checks take up to a minute, several minutes on a "
                                              "Raspberry Pi 4 after an update"))
    elif active == "failed":
        why = failed_start_check(p)
        out.append(("Detector service", PROBLEM, why) if why else
                   ("Detector service", PROBLEM, "its last start failed. Read why: journalctl -u tetra-detector -n 40 "
                                                 "--no-pager. Don't keep restarting it: if the Airspy hangs, remove "
                                                 "power"))
    else:
        out.append(("Detector service", NOTE, f"{active or 'unknown'}: it starts at the next power-up, or with "
                                              "sudo systemctl start tetra-detector"))
    unit = p.read(SERVICE_FILE)
    if unit and "--tests-if-changed" not in unit and "--tests" in unit:
        out.append(("Start-up checks", NOTE, "the full test suite runs at every start (about 30 s). Run the installer "
                                             "again to run it only when the code changed"))
    return out


def check_heartbeat(p):
    first = _json(p.read(HEARTBEAT))
    if first is None:
        return [("Detector", NOTE, "no heartbeat: the detector is not running")]
    p.wait(2.0)
    second = _json(p.read(HEARTBEAT)) or {}
    moved = any(second.get(k) != first.get(k) for k in ("windows", "samples_in", "windows_started"))
    if not moved:
        return [("Detector", PROBLEM, "its heartbeat did not change in 2 s: stuck, or just stopped. "
                                      "journalctl -u tetra-detector -n 40 --no-pager")]
    reasons = [str(r.get("fault")) for r in (second.get("degraded_reasons") or []) if isinstance(r, dict)]
    if second.get("degraded") or reasons:
        return [("Detector", NOTE, "running, degraded: " + (", ".join(reasons) or "see the app's Pi screen")
                 + ". Restarting does not help; see Troubleshooting in the README")]
    if not second.get("ready"):
        return [("Detector", NOTE, "running, not ready yet")]
    past = [f"{r.get('fault')} {r.get('total')}" for r in (second.get("past_faults") or []) if isinstance(r, dict)]
    earlier = f"; earlier this session or too small to matter: {', '.join(past)}" if past else ""
    return [("Detector", OK, f"running, {second.get('windows', '?')} windows analysed{earlier}")]


def bluetooth_on(p):
    settings = _json(p.read(BLUETOOTH_SETTINGS))
    return bool(settings) and settings.get("on") is True


def check_display(p):
    cfg = _json(p.read(DISPLAY_CONFIG))
    if cfg is None:
        # Slot17 without any server (27 November 2026): Bluetooth carries everything in the car.
        if bluetooth_on(p):
            return [("Display server", OK, "none: the app gets everything over Bluetooth in the car")]
        if p.exists(KIOSK_UNIT):
            return [("Display server", OK, "none: the car computer's own screen shows the detector")]
        return [("Display server", PROBLEM, "none, and Bluetooth is off: the app can't reach this car computer. "
                                            "bash setup.sh car sets up a server or Bluetooth")]
    url = str(cfg.get("url", ""))
    base = url.split("/api/")[0].rstrip("/")
    if not base.startswith("http"):
        return [("Display server", PROBLEM, f"{DISPLAY_CONFIG} has no usable address")]
    status, why = p.get(base + "/healthz")
    if status == 200:
        return [("Display server", OK, f"{base} answers")]
    if status is None:
        return [("Display server", PROBLEM, f"{base} cannot be reached ({why}). Is there internet, and is the server's "
                                            "port open in the hosting provider's firewall?")]
    return [("Display server", PROBLEM, f"{base} answered {status}; is it the Slot17 server?")]


def check_network(p):
    status, out = p.run("ip", "route", "show", "default")
    if status is None:
        return []
    if not out:
        if _json(p.read(DISPLAY_CONFIG)) is None and (bluetooth_on(p) or p.exists(KIOSK_UNIT)):
            return [("Internet", NOTE, "no network: fine without a server (Bluetooth, the car's screen); updates wait "
                                       "for one")]
        return [("Internet", PROBLEM, "no network: is the phone's hotspot on, or the 4G stick connected?")]
    via = out.split(" dev ")[1].split()[0] if " dev " in out else "?"
    return [("Internet", OK, f"a network is up (through {via})")]


def check_clock(p):
    status, out = p.run("timedatectl", "show", "-p", "NTPSynchronized", "--value")
    if status is None:
        return []
    if out == "yes":
        return [("Clock", OK, "set from the internet")]
    return [("Clock", NOTE, "not set from the internet yet. Normal just after power-up (this computer has no clock "
                            "of its own); folder names of this session may be wrong")]


def check_bluetooth(p):
    """The Bluetooth link to the app: switched on here, and an adapter that is powered."""
    settings = _json(p.read(BLUETOOTH_SETTINGS))
    if not settings or settings.get("on") is not True:
        return [("Bluetooth", NOTE, "off (optional: alerts straight to the app, besides the server). "
                                    "bash setup.sh car --bluetooth, or the app's Pi screen, switches it on")]
    name = settings.get("name") if isinstance(settings.get("name"), str) else "Slot17"
    status, out = p.run(sys.executable, "-B", str(ROOT / "p0/bluetooth_link.py"), "adapter", timeout=10)
    adapter = _json(out.splitlines()[-1] if out else "")
    if adapter is None or adapter.get("present") is None:
        why = (adapter or {}).get("error") or "BlueZ did not answer"
        return [("Bluetooth", PROBLEM, f"on, but Bluetooth cannot be used: {why}. Is bluetooth.service running?")]
    if not adapter.get("present"):
        return [("Bluetooth", PROBLEM, "on, but this computer has no Bluetooth adapter that can advertise")]
    if not adapter.get("powered"):
        return [("Bluetooth", PROBLEM, "on, but the adapter is switched off (bluetoothctl power on)")]
    if phones_asked_to_pair(p):
        return [("Bluetooth", NOTE, f"on, shown as {name}, but phones are asked to pair at every connection: "
                                    "run bash setup.sh car --bluetooth once (it switches BlueZ's GATT client off)")]
    # The link runs in the publisher, which starts with the detector (Requisite=tetra-detector.service) and stays if
    # the detector stops by itself later. Before that phones find nothing: a Raspberry Pi 4 user on 5 December 2026
    # paired through bluetoothctl while the detector was still in its start-up checks.
    _, publisher = p.run("systemctl", "is-active", PUBLISHER_SERVICE)
    if publisher != "active":
        _, detector = p.run("systemctl", "is-active", "tetra-detector.service")
        when = ("once the detector's start-up checks are done" if detector == "activating"
                else "only while the detector runs: it starts with it")
        return [("Bluetooth", NOTE, f"on, shown as {name}, but not on the air yet: phones find it {when}. Set it up "
                                    "in the app, not in the phone's Bluetooth settings")]
    return [("Bluetooth", OK, f"on, shown as {name}")]


def phones_asked_to_pair(p):
    """BlueZ still acts as a GATT client (p0/bluetooth_config.py gatt_client). False when it cannot tell."""
    text = p.read(BLUEZ_MAIN_CONF)
    if text is None:
        return False
    sys.path.insert(0, str(ROOT / "p0"))
    try:
        from bluetooth_config import gatt_client
    except Exception:                       # noqa: BLE001 - an older p0: say nothing rather than guess
        return False
    return gatt_client(text)


def usb_devices(p):
    """(bus, (vendor:product, manufacturer, product)) of every device on USB, read from sysfs (nothing opened)."""
    out = []
    for name in p.listdir(USB_SYSFS):
        d = USB_SYSFS / name
        vid, pid = ((p.read(d / f) or "").strip().lower() for f in ("idVendor", "idProduct"))
        if not vid or ":" in name or not name.split("-")[0].isdigit():
            continue                                 # interfaces and root hubs
        out.append((int(name.split("-")[0]), (f"{vid}:{pid}", (p.read(d / "manufacturer") or "").strip(),
                                              (p.read(d / "product") or "").strip())))
    return out


def blog_driver_needed(models, version):
    """Why these RTL-SDRs need RTL-SDR Blog's own driver, or None. models: (vendor:product, manufacturer, product)."""
    blog = [prod for _, maker, prod in models if maker == "RTLSDRBlog"]
    if any(prod.startswith("Blog V4L") for prod in blog):
        return "an RTL-SDR Blog V4L"
    if any(prod.startswith("Blog V4") for prod in blog):
        numbers = tuple(int(x) for x in re.findall(r"\d+", (version or "").split("-")[0])[:3]) or (0,)
        if numbers < (2, 0, 0):
            return f"an RTL-SDR Blog V4 on librtlsdr {version or '(unknown)'}"
    return None


def check_usb(p, kind):
    """A Pi 5's USB ports: their shared current, and a 4G stick on the receiver's controller (each controller has
    one blue and one black port: buses 1 and 2, and 3 and 4). Found in review, 26 November 2026."""
    if "Raspberry Pi 5" not in (p.read(PI_MODEL) or ""):
        return []
    out = []
    devices = usb_devices(p)
    receiver_ids = {"airspy": (AIRSPY_USB,), "rtlsdr2": RTLSDR_USB}.get(kind, (RECEIVERS.get(kind, ("", ""))[1],))
    receivers = {(bus + 1) // 2 for bus, (usb, _, _) in devices if usb in receiver_ids}
    modems = {(bus + 1) // 2 for bus, (usb, _, _) in devices if usb.split(":")[0] in MODEM_VENDORS}
    if receivers & modems:
        out.append(("USB ports", NOTE, "the 4G stick shares a USB controller with the receiver. At power-up that has "
                                       "cost samples; put it on the other side's ports, on a 1 to 2 m lead"
                                       + (" (both RTL-SDRs on one side, the stick on the other)" if kind == "rtlsdr2"
                                          else "")))
    status, out_text = p.run("vcgencmd", "get_config", "usb_max_current_enable")
    if kind == "rtlsdr2" and status == 0 and out_text.strip().endswith("=0"):
        out.append(("USB power", NOTE, "without a 5 V 5 A supply the USB ports share 600 mA, and two RTL-SDRs take "
                                       "about that" + (" before the 4G stick" if modems else "")
                                       + ". If a stick drops out, give the sticks a powered USB hub"))
    return out


def check_power(p):
    status, out = p.run("vcgencmd", "get_throttled")
    if status != 0 or "=" not in out:
        return []
    try:
        bits = int(out.split("=")[1], 16)
    except ValueError:
        return []
    if bits & 0x1:
        supply = "5 V 5 A" if "Raspberry Pi 5" in (p.read(PI_MODEL) or "") else "5.1 V 3 A"
        return [("Power", PROBLEM, f"undervoltage right now: use a {supply} charger and a short, thick cable")]
    if bits & 0x4:
        return [("Power", PROBLEM, "throttled right now: too hot or too little power")]
    if bits & 0x50000:
        return [("Power", NOTE, "undervoltage or throttling happened since power-up; fine now")]
    return [("Power", OK, "no undervoltage or throttling since power-up")]


def storage_kind(p):
    """What the captures are written to, from the device under the project folder: SD card, SSD or USB drive."""
    status, out = p.run("findmnt", "-n", "-o", "SOURCE", "--target", str(ROOT))
    source = out.strip() if status == 0 else ""
    if "mmcblk" in source:
        return "SD card"
    if "nvme" in source:
        return "NVMe SSD"
    if source.startswith("/dev/sd"):
        return "USB drive"
    return None


def check_disk(p):
    free = p.free_gb(ROOT)
    if free is None:
        return []
    kind = storage_kind(p)
    on = f" on the {kind}" if kind else ""
    if free < 0.5:
        return [("Storage", PROBLEM, f"{free:.1f} GB free{on}: full, so the detector cannot keep its status. Delete old "
                                     "folders in captures/")]
    recorder = (_json(p.read(HEARTBEAT)) or {}).get("recorder") or {}
    if recorder.get("recording") is False and not recorder.get("skipped_data"):
        return [("Storage", NOTE if free < 2 else OK, f"{free:.0f} GB free{on}; recording is off, so a drive takes little room")]
    if free < 5:
        return [("Storage", PROBLEM, f"{free:.1f} GB free{on}: recording has paused. Delete old folders in captures/")]
    # Recordings the storage could not write in time this session (1.5.1 writes them in batches, one sync each).
    skipped = recorder.get("skipped_data") if isinstance(recorder.get("skipped_data"), int) else 0
    if skipped:
        written = recorder.get("written_data") if isinstance(recorder.get("written_data"), int) else 0
        return [("Storage", NOTE, f"{free:.0f} GB free{on}; {skipped} of {skipped + written} recordings this session "
                                  "were skipped because it could not keep up. Detection is not affected; only those "
                                  "snippets for later study are missing. A faster card (A2, U3) or an SSD keeps them all")]
    if free < 32:
        return [("Storage", NOTE, f"{free:.0f} GB free{on}; recordings grow by about 1 GB per hour of driving")]
    return [("Storage", OK, f"{free:.0f} GB free{on}")]


def receiver_in_use(beat):
    """The receiver the detector opened last, as the learned calibration keys it (kind, serials, rate): from its
    heartbeat's frequency correction. None before the detector has opened one since the computer started."""
    correction = beat.get("frequency_correction") if isinstance(beat, dict) else None
    key = correction.get("receiver") if isinstance(correction, dict) else None
    return key if isinstance(key, dict) else None


def slow_computer(beat):
    """The Raspberry Pi 4 mode (slowmode.py, 1.9.6), from the heartbeat: how much of the time the detector analyses.
    Nothing when the mode is off, as on a Raspberry Pi 5."""
    slow = beat.get("slow_computer") if isinstance(beat, dict) else None
    if not isinstance(slow, dict):
        return []
    share = slow.get("share")
    if not isinstance(share, (int, float)):
        return [("Speed", NOTE, f"Raspberry Pi 4 mode ({slow.get('why')}): the detector says how much of the time "
                                "it analyses once it has run a minute")]
    if share >= 0.95:
        return [("Speed", OK, f"Raspberry Pi 4 mode: the detector keeps up ({share:.0%} of the time analysed)")]
    return [("Speed", NOTE, f"Raspberry Pi 4 mode: the detector analyses {share:.0%} of the time with this receiver. "
                            "When it falls behind it passes over a stretch, and a burst in it is missed; a radio in a "
                            "call sends one every 57 ms and is still heard. A Raspberry Pi 5 analyses all of it")]


def check_settings(p):
    out = []
    # Since 1.9.2 the detector learns the receiver's frequency from the bursts it recognises (autocal.py).
    learned = (_json(p.read(ROOT / "p0/calibration.learned.local.json")) or {}).get("receivers")
    entries = [e for e in (learned.values() if isinstance(learned, dict) else [])
               if isinstance(e, dict) and isinstance(e.get("median_ppm"), (int, float))]
    # The receiver in use, when the detector has said which (1.9.5): until then the newest entry of any receiver
    # was shown, and on a Pi 4 that was a value the start-up checks' stand-in sticks had written (6 December 2026).
    beat = _json(p.read(HEARTBEAT))
    in_use = receiver_in_use(beat)
    if in_use is not None:
        entries = [e for e in entries if e.get("receiver") == in_use]
    if entries:
        e = max(entries, key=lambda x: str(x.get("measured_utc", "")))
        out.append(("Calibration", OK, f"learned by the detector: {e['median_ppm']:+.2f} ppm from "
                                       f"{e.get('bursts')} bursts on {e.get('channels')} channels, "
                                       f"{str(e.get('measured_utc', ''))[:10]}"))
    elif p.exists(ROOT / "p0/calibration.local.json"):
        out.append(("Calibration", OK, "measured by hand (calibration.local.json); the detector refines it from "
                                       "strong matches during a drive"))
    else:
        # calibration.json may be the shipped example or, on an older install, this receiver's own
        # measurement: the doctor cannot tell, so it says what the file says.
        cal = _json(p.read(ROOT / "p0/calibration.json")) or {}
        ppm, when = cal.get("median_ppm"), str(cal.get("measured_utc", ""))[:10]
        said = f"{ppm:+.2f} ppm, measured {when}" if isinstance(ppm, (int, float)) and when else "no measurement in it"
        out.append(("Calibration", NOTE, f"not learned yet: the detector learns the receiver's frequency by itself "
                                         f"from strong matches during a drive. Until then calibration.json ({said})"))
    out.extend(slow_computer(beat))
    if not p.exists(PUSHOVER_CONFIG):
        out.append(("Pushover", NOTE, "not set up (optional; the app can show faults itself)"))
    else:
        switch = _json(p.read(PUSHOVER_SWITCH)) or {}
        off = switch.get("pushover") is False
        out.append(("Pushover", OK, "set up, switched off in the app" if off else "set up and on"))
    out.append(("Signed updates", OK, "on") if p.exists(RELEASE_KEY)
               else ("Signed updates", NOTE, "off: no release key installed"))
    return out


def check_server(p):
    cfg = _json(p.read(SERVER_CONFIG))
    if cfg is None:
        return [("Display server", PROBLEM, f"{SERVER_CONFIG} cannot be read: run bash setup.sh server (or use sudo)")]
    _, active = p.run("systemctl", "is-active", "slot17-display.service")
    out = [("Server service", OK, "running") if active == "active"
           else ("Server service", PROBLEM, f"{active or 'unknown'}: sudo journalctl -u slot17-display -n 40 --no-pager")]
    port = cfg.get("port", 5732)
    status, why = p.get(f"http://127.0.0.1:{port}/healthz")
    if status == 200:
        out.append(("Server answers", OK, f"on port {port} here. If the phone cannot reach it, open port {port} in "
                                          "the hosting provider's firewall"))
    else:
        out.append(("Server answers", PROBLEM, f"not on port {port} here ({why or status})"))
    return out


def diagnose(p, role):
    if role == "server":
        return check_server(p)
    out = []
    for check in (check_python, check_receiver, check_service, check_heartbeat, check_network, check_clock,
                  check_display, check_bluetooth, check_power, check_disk, check_settings):
        try:
            out += check(p)
        except Exception as exc:              # noqa: BLE001 - one broken check must not hide the others
            out.append((check.__name__.replace("check_", ""), NOTE, f"could not check: {type(exc).__name__}"))
    return out


def software_version(p):
    """What runs: p0/version.py (1.2.9 and later). VERSION comes second: signed updates replace p0/ but
    never VERSION, so on a car computer that updates itself VERSION is out of date."""
    found = re.search(r'^SOFTWARE = "([0-9.]+)"', p.read(ROOT / "p0/version.py") or "", re.M)
    if found:
        return found.group(1)
    return (p.read(ROOT / "VERSION") or "").strip() or "unknown"


def guess_role(p):
    return "server" if p.exists(SERVER_CONFIG) and not p.exists(HEARTBEAT.parent) and not p.exists(DISPLAY_CONFIG) else "car"


def main(argv=None, probe=None):
    ap = argparse.ArgumentParser(description="Plain verdicts on this Slot17 machine. Changes nothing.")
    ap.add_argument("role", nargs="?", choices=("car", "server"), help="which machine this is (guessed when left out)")
    ap.add_argument("--json", action="store_true", help="the verdicts as JSON, for the apps (display_publisher.py)")
    args = ap.parse_args(argv)
    p = probe or Probe()
    role = args.role or guess_role(p)
    version = software_version(p)
    if args.json:
        results = diagnose(p, role)
        print(json.dumps({"software": version, "items": [[name, level, text] for name, level, text in results]}))
        return 1 if any(level == PROBLEM for _, level, _ in results) else 0
    print(f"Slot17 doctor, {role}, software {version}. Only looks; changes nothing.\n")
    results = diagnose(p, role)
    width = max((len(name) for name, _, _ in results), default=10)
    for name, level, text in results:
        mark = {OK: "ok     ", NOTE: "note   ", PROBLEM: "PROBLEM"}[level]
        print(f"  {mark}  {name:<{width}}  {text}")
    problems = sum(1 for _, level, _ in results if level == PROBLEM)
    print()
    print(f"{problems} problem(s). The first one is usually the cause of the others." if problems
          else "No problems found.")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
