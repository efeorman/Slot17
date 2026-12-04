#!/usr/bin/env python3
"""Slot17 image, the early part of every start: the account, the Wi-Fi networks, the name and the Wi-Fi country
from slot17.txt on the boot partition, before NetworkManager and Raspberry Pi OS's own account dialog start.

    provision.py            do what slot17.txt asks and nothing more (slot17-provision.service, as root)
    provision.py --check    only read slot17.txt and say what is wrong with it; changes nothing

It runs at every start, but writes to slot17-setup.log only when it does something or something needs the
person. It works whether or not Raspberry Pi Imager customised the card:

- The account. Raspberry Pi OS Lite ships a placeholder user (uid 1000, "pi", no password, no login shell) and
  renames it at the first start: from Imager's settings (cloud-init), from userconf.txt, or by asking on a screen
  and keyboard. This does what Raspberry Pi's own cloud-init does with Imager's settings: userconf-pi renames the
  placeholder, chpasswd sets the password (on its standard input, never on a command line), and the screen dialog
  is masked. It does so only while uid 1000 is still the placeholder: an account Imager or anyone made is never
  changed, and its password never overwritten. Only once, at the first setup.
- Wi-Fi. The home network and the phone's hotspot become NetworkManager profiles, written before NetworkManager
  starts, so the Pi goes online, with SSH, even if the Slot17 install itself fails later. A network
  Imager already saved with the same password isn't saved twice. Written again whenever slot17.txt holds a new
  password for one (to correct a wrong one without flashing again).
- The name (hostname) and the Wi-Fi country, unless Imager or the person already set them.

Each password is removed from slot17.txt once it is used. That only rewrites the file: it is not a secure erase
of the card. Standard library only; firstboot_config.py (next to this file) reads the file.
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import firstboot_config as fc  # noqa: E402

DEFAULT_HOSTNAME = "raspberrypi"     # what pi-gen names every Raspberry Pi OS image
PLACEHOLDER_SHELLS = ("/usr/sbin/nologin", "/sbin/nologin", "/bin/false", "/usr/bin/false")
WIFI = ("slot17-wifi", "wifi_name", "wifi_password", 5, "home Wi-Fi")
HOTSPOT = ("slot17-hotspot", "hotspot_name", "hotspot_password", 10, "phone's hotspot")   # deploy/hotspot.sh's id


class System:
    """Where the files are and how commands run. Tests give a scratch folder and stand-in commands."""

    def __init__(self, root: str | Path = "/", run=None, have=None):
        self.root = Path(root)
        self._run = run
        self._have = have

    def path(self, absolute: str) -> Path:
        return self.root / absolute.lstrip("/")

    def run(self, args: list[str], stdin: str | None = None) -> int:
        """The exit code; output goes to the log (journal). Secrets only ever go in on stdin."""
        if self._run is not None:
            return self._run(list(args), stdin)
        try:                     # its output goes to the journal (systemd), never to slot17-setup.log
            return subprocess.run(args, input=stdin, text=True, timeout=120,
                                  stdin=None if stdin is not None else subprocess.DEVNULL).returncode
        except (OSError, subprocess.SubprocessError):
            return 127

    def have(self, command: str) -> bool:
        return self._have(command) if self._have is not None else shutil.which(command) is not None


class Log:
    def __init__(self, path: Path | None):
        self.path, self.started = path, False

    def __call__(self, message: str) -> None:
        if not self.started:
            self.started = True
            self.write("\n== Slot17 early setup (account, Wi-Fi, name; the clock may be wrong until online)")
        self.write(message)

    def write(self, line: str) -> None:
        print(line, flush=True)
        if self.path is not None:
            try:
                with open(self.path, "a", encoding="utf-8") as fh:
                    fh.write(line + "\n")
            except OSError:
                pass


# --- reading the system's own files ---------------------------------------------------------------------------

def passwd_entries(system: System) -> list[list[str]]:
    try:
        text = system.path("/etc/passwd").read_text(encoding="utf-8", errors="replace")
    except OSError:
        return []
    return [line.split(":") for line in text.splitlines() if line.count(":") >= 6]


def first_user(system: System) -> dict | None:
    """uid 1000, the account Raspberry Pi OS renames at the first start, with whether it is still the placeholder:
    no login shell and, in /etc/shadow, no password. Without that evidence (no shadow entry, an unreadable file)
    it counts as someone's account, which is never changed (found in review, 4 December 2026)."""
    for fields in passwd_entries(system):
        if fields[2] == "1000":
            locked = False
            try:
                for line in system.path("/etc/shadow").read_text(encoding="utf-8", errors="replace").splitlines():
                    parts = line.split(":")
                    if parts[0] == fields[0] and len(parts) > 1:
                        locked = parts[1][:1] in ("!", "*") or parts[1] == ""
            except OSError:
                pass
            return {"name": fields[0], "gid": fields[3], "home": fields[5], "shell": fields[6], "locked": locked,
                    "placeholder": fields[6] in PLACEHOLDER_SHELLS and locked}
    return None


def group_name(system: System, gid: str) -> str | None:
    try:
        for line in system.path("/etc/group").read_text(encoding="utf-8", errors="replace").splitlines():
            parts = line.split(":")
            if len(parts) >= 3 and parts[2] == gid:
                return parts[0]
    except OSError:
        pass
    return None


def group_exists(system: System, name: str, own_gid: str) -> bool:
    """A group of that name other than the first user's own."""
    try:
        for line in system.path("/etc/group").read_text(encoding="utf-8", errors="replace").splitlines():
            parts = line.split(":")
            if len(parts) >= 3 and parts[0] == name and parts[2] != own_gid:
                return True
    except OSError:
        pass
    return False


def sync_dir(path: Path) -> None:
    """A rename is on the card only once its folder is synced (fsync(2)); before the secret leaves slot17.txt, what
    replaces it must be there (found in review, 4 December 2026)."""
    try:
        fd = os.open(str(path), os.O_RDONLY | getattr(os, "O_DIRECTORY", 0))
    except OSError:
        return                                        # Windows, in the tests
    try:
        os.fsync(fd)
    except OSError:
        pass
    finally:
        os.close(fd)


def load_state(system: System) -> dict:
    try:
        return json.loads(system.path("/var/lib/slot17/provision.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def save_state(system: System, state: dict) -> None:
    """Written and synced before the step it describes, so a power cut in the middle is picked up again."""
    path = system.path("/var/lib/slot17/provision.json")
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + ".new")
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump(state, fh, indent=1, sort_keys=True)
        fh.flush()
        os.fsync(fh.fileno())
    os.replace(tmp, path)
    sync_dir(path.parent)


# --- NetworkManager keyfiles ----------------------------------------------------------------------------------

def gkeyfile_unescape(value: str) -> str:
    out, i = [], 0
    while i < len(value):
        c = value[i]
        if c == "\\" and i + 1 < len(value):
            out.append({"s": " ", "n": "\n", "t": "\t", "r": "\r", "\\": "\\"}.get(value[i + 1], "\\" + value[i + 1]))
            i += 2
        else:
            out.append(c)
            i += 1
    return "".join(out)


def read_keyfile(text: str) -> dict[str, dict[str, str]]:
    sections: dict[str, dict[str, str]] = {}
    current = None
    for line in text.splitlines():
        line = line.lstrip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("[") and line.rstrip().endswith("]"):
            current = sections.setdefault(line.rstrip()[1:-1], {})
        elif current is not None and "=" in line:
            key, value = line.split("=", 1)
            current[key.strip()] = gkeyfile_unescape(value.lstrip())
    return sections


def ssid_from_keyfile(value: str) -> bytes:
    """As NetworkManager reads [wifi] ssid= (nm-keyfile.c, get_bytes): a list of byte values like 72;105; or a string
    in which a ';' was written as '\\;'."""
    if value and all(c.isspace() or c.isdigit() or c == ";" for c in value):
        numbers = [part.strip() for part in value.split(";")]
        if numbers and numbers[-1] == "" and all(n.isdigit() and len(n) <= 3 and int(n) <= 255 for n in numbers[:-1]) \
                and len(numbers) > 1:
            return bytes(int(n) for n in numbers[:-1])
    return value.replace("\\;", ";").encode("utf-8", errors="surrogateescape")


def ssid_for_keyfile(ssid: bytes) -> str:
    """NetworkManager's own choice (nm-keyfile.c, ssid_writer), kept stricter: plain text only for printable ASCII
    with no ';', no backslash and no space at either end; anything else as its byte values, which NetworkManager
    always reads back exactly (UTF-8 names, emoji, a ';')."""
    text = ssid.decode("ascii", errors="replace")
    if ssid and all(0x20 <= b <= 0x7E for b in ssid) and b";" not in ssid and b"\\" not in ssid \
            and text == text.strip(" ") and not text.isdigit():
        return text
    return "".join(f"{b};" for b in ssid)


def psk_for_keyfile(psk: str) -> str:
    """A key file value: a backslash starts an escape, and every space is written as \\s, so none at either end is
    lost. A WPA passphrase is printable ASCII only (checked before)."""
    return psk.replace("\\", "\\\\").replace(" ", "\\s")


def keyfile(connection_id: str, ssid: bytes, psk: str, priority: int, what: str) -> str:
    return (f"# Written by Slot17 at the first start (from slot17.txt): your {what}.\n"
            "[connection]\n"
            f"id={connection_id}\n"
            f"uuid={uuid.uuid5(uuid.NAMESPACE_URL, 'https://slot17.cloud/nm/' + connection_id)}\n"
            "type=wifi\n"
            "autoconnect=true\n"
            f"autoconnect-priority={priority}\n"
            "[wifi]\n"
            "mode=infrastructure\n"
            f"ssid={ssid_for_keyfile(ssid)}\n"
            "[wifi-security]\n"
            "key-mgmt=wpa-psk\n"
            f"psk={psk_for_keyfile(psk)}\n"
            "[ipv4]\n"
            "method=auto\n"
            "[ipv6]\n"
            "method=auto\n")


def same_secret(ours: str, theirs: str | None, ssid: bytes) -> bool:
    """A saved password may be the passphrase itself or its 64-hex-digit key (PBKDF2 of passphrase and name)."""
    if theirs is None:
        return False
    if theirs == ours:
        return True
    def as_key(value: str) -> str:
        if re.fullmatch(r"[0-9a-fA-F]{64}", value):
            return value.lower()
        return hashlib.pbkdf2_hmac("sha1", value.encode("utf-8"), ssid, 4096, 32).hex()
    return as_key(ours) == as_key(theirs)


def saved_networks(system: System) -> list[dict]:
    """Every Wi-Fi network already saved, by Imager (cloud-init and netplan write these), by hand or by Slot17."""
    found = []
    for folder in ("/etc/NetworkManager/system-connections", "/run/NetworkManager/system-connections"):
        directory = system.path(folder)
        if not directory.is_dir():
            continue
        for path in sorted(directory.glob("*.nmconnection")):
            try:
                sections = read_keyfile(path.read_text(encoding="utf-8", errors="surrogateescape"))
            except OSError:
                continue
            if "ssid" not in sections.get("wifi", {}):
                continue
            found.append({"id": sections.get("connection", {}).get("id", path.stem), "path": path,
                          "ssid": ssid_from_keyfile(sections["wifi"]["ssid"]),
                          "psk": sections.get("wifi-security", {}).get("psk")})
    try:                                          # netplan's own files, when PyYAML is there (cloud-init brings it)
        import yaml
        for path in sorted(system.path("/etc/netplan").glob("*.yaml")):
            try:
                doc = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
            except (OSError, ValueError, yaml.YAMLError):
                continue
            for device in ((doc.get("network") or {}).get("wifis") or {}).values():
                for name, ap in ((device or {}).get("access-points") or {}).items():
                    ap = ap or {}
                    psk = ap.get("password") or (ap.get("auth") or {}).get("password")
                    found.append({"id": f"netplan {path.name}", "path": path, "ssid": str(name).encode("utf-8"),
                                  "psk": None if psk is None else str(psk)})
    except ImportError:
        pass
    return found


# --- the steps ------------------------------------------------------------------------------------------------

def step_networks(system: System, settings: dict, log: Log, state: dict) -> tuple[list[str], bool]:
    """(secrets now used and to be removed from the card, everything fine)."""
    used, ok = [], True
    folder = system.path("/etc/NetworkManager/system-connections")
    entries = [e for e in (WIFI, HOTSPOT) if settings.get(e[1])]
    if len(entries) == 2 and settings["wifi_name"] == settings["hotspot_name"]:
        log(f"Wi-Fi: \"{settings['wifi_name']}\" is given both as home Wi-Fi and as hotspot: saved once.")
        if not settings.get("hotspot_password") and settings.get("wifi_password"):
            settings["hotspot_password"] = settings["wifi_password"]
        used.append("wifi_password")
        entries = [HOTSPOT]
    changed = False
    for conn_id, name_key, pw_key, priority, what in entries:
        name, password = settings[name_key], settings.get(pw_key, "")
        ssid = name.encode("utf-8")
        ours = folder / f"{conn_id}.nmconnection"
        others = [n for n in saved_networks(system) if n["ssid"] == ssid and n["id"] != conn_id]
        if not password:
            if not ours.exists() and not others:
                log(f"Wi-Fi: {name_key}=\"{name}\" has no {pw_key}: not saved. Write its password in slot17.txt.")
                ok = False
            continue
        bad = [(k, p) for k, v in ((name_key, name), (pw_key, password)) if (p := fc.problem(k, v))]
        if bad:
            log(f"Wi-Fi: {bad[0][0]}: {bad[0][1]} Nothing was saved for \"{name}\"; fix it in slot17.txt and start again.")
            ok = False
            continue
        used.append(pw_key)
        if any(same_secret(password, n["psk"], ssid) for n in others):
            log(f"Wi-Fi: \"{name}\" is already saved with this password (by Raspberry Pi Imager or by hand): "
                "not saved twice.")
            if ours.exists():                 # Slot17's own, with an older password, would be tried first
                ours.unlink()
                sync_dir(folder)
                changed = True
                log(f"Wi-Fi: Slot17's own earlier entry for \"{name}\" is removed.")
            continue
        if ours.exists():
            mine = read_keyfile(ours.read_text(encoding="utf-8", errors="surrogateescape"))
            if ssid_from_keyfile(mine.get("wifi", {}).get("ssid", "")) == ssid and \
                    same_secret(password, mine.get("wifi-security", {}).get("psk"), ssid):
                continue
        folder.mkdir(parents=True, exist_ok=True)
        tmp = folder / f".{conn_id}.new"          # NetworkManager skips names starting with a dot
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            fh.write(keyfile(conn_id, ssid, password, priority, what))
            fh.flush()
            os.fsync(fh.fileno())
        os.chmod(tmp, 0o600)
        os.replace(tmp, ours)
        sync_dir(folder)
        changed = True
        note = " (a network with this name was already saved with another password; Slot17's is tried first)" \
            if others else ""
        log(f"Wi-Fi: saved your {what} \"{name}\"{note}.")
    if changed:
        enable_wifi_radio(system, settings, log, state)
    if changed and system.run(["systemctl", "-q", "is-active", "NetworkManager"]) == 0:
        system.run(["nmcli", "connection", "reload"])        # only when run by hand, later; at boot NM isn't up yet
    return used, ok


def regdom_set(system: System) -> str | None:
    try:
        cmdline = system.path("/boot/firmware/cmdline.txt").read_text(encoding="utf-8", errors="replace")
    except OSError:
        return None
    match = re.search(r"cfg80211\.ieee80211_regdom=(\S+)", cmdline)
    return match.group(1) if match else None


def step_country(system: System, settings: dict, log: Log, state: dict) -> bool:
    country = settings.get("country", "").upper()
    if not country:
        return True
    problem = fc.problem("country", country)
    if problem:
        log(f"Wi-Fi country: {problem}")
        return False
    current = regdom_set(system)
    if current == country:
        state["country"] = country
        return True
    if current and current != state.get("country"):
        log(f"Wi-Fi country: already {current} (set by Raspberry Pi Imager or by hand); country={country} not used.")
        return True
    if system.run(["raspi-config", "nonint", "do_wifi_country", country]) != 0:
        log(f"Wi-Fi country: Raspberry Pi OS refused {country}. Use the two-letter code, like NL, DE or GB.")
        return False
    # raspi-config's exit code is its last command's, so it can say yes without having written cmdline.txt
    # (it looks for /boot/firmware/config.txt to know where that is).
    if regdom_set(system) != country:
        log(f"Wi-Fi country: {country} couldn't be saved in cmdline.txt on the card; tried again at the next start.")
        return False
    state["country"] = country
    log(f"Wi-Fi country: {country}.")
    return True


def enable_wifi_radio(system: System, settings: dict, log: Log, state: dict) -> None:
    """Raspberry Pi OS keeps Wi-Fi off until a country is set; raspi-config turns it on when it sets one. A country
    Raspberry Pi Imager set (on cmdline.txt) leaves it off until cloud-init's last stage, which comes only after the
    install, so it is turned on here as raspi-config does, whenever a network was saved (found in review, 4 December
    2026). Without any country, that is under the worldwide default rules (the kernel's "00")."""
    nm_state = system.path("/var/lib/NetworkManager/NetworkManager.state")
    try:
        text = nm_state.read_text(encoding="utf-8")
    except OSError:
        text = ""
    if "WirelessEnabled=false" in text:
        nm_state.write_text(text.replace("WirelessEnabled=false", "WirelessEnabled=true"), encoding="utf-8")
    rfkill = system.path("/var/lib/systemd/rfkill")
    for path in (sorted(rfkill.iterdir()) if rfkill.is_dir() else []):   # systemd-rfkill's saved state per device
        if path.name.endswith(":wlan"):
            try:
                path.write_text("0\n", encoding="utf-8")
            except OSError:
                pass
    if system.have("rfkill"):
        system.run(["rfkill", "unblock", "wifi"])
    if regdom_set(system) or state.get("country"):
        return
    if not state.get("radio_note"):
        state["radio_note"] = True
        log("Wi-Fi country: not set (country= in slot17.txt), so Wi-Fi works under the worldwide rules, which may "
            "leave out some channels. Set country=, like NL, for all of your country's channels.")


def step_hostname(system: System, settings: dict, log: Log, state: dict) -> bool:
    wanted = settings.get("hostname", "").lower()
    if not wanted:
        return True
    problem = fc.problem("hostname", wanted)
    if problem:
        log(f"Name: {problem}")
        return False
    path = system.path("/etc/hostname")
    try:
        current = path.read_text(encoding="utf-8").strip()
    except OSError:
        current = DEFAULT_HOSTNAME
    if current == wanted:
        state["hostname"] = wanted
        return True
    if current not in (DEFAULT_HOSTNAME, state.get("hostname")):
        log(f"Name: already {current} (set by Raspberry Pi Imager or by hand); hostname={wanted} not used.")
        return True
    path.write_text(wanted + "\n", encoding="utf-8")
    hosts = system.path("/etc/hosts")
    try:
        lines = hosts.read_text(encoding="utf-8").splitlines()
    except OSError:
        lines = ["127.0.0.1\tlocalhost"]
    lines = [ln for ln in lines if not re.match(r"\s*127\.0\.1\.1\s", ln)] + [f"127.0.1.1\t\t{wanted}"]
    hosts.write_text("\n".join(lines) + "\n", encoding="utf-8")
    system.run(["hostname", wanted])
    state["hostname"] = wanted
    log(f"Name: {wanted} (on your network: {wanted}.local).")
    return True


def os_seed_problem(path: Path) -> str | None:
    """What Raspberry Pi OS's userconf-service would refuse in its account file, checked as it checks: the first line,
    the username before the first ":", the password after it. A file it refuses is renamed failed_..., and on Lite it
    then asks on the console, where nobody answers in a car (found in review, 4 December 2026)."""
    try:
        text = path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return "it can't be read"
    line = text.splitlines()[0] if text.strip() else ""
    fields = line.split(":")
    user, password = (fields[0], fields[1]) if len(fields) > 1 else (line, line)    # as cut -f1/-f2 -d: read it
    if not user or len(user) > 32 or not re.fullmatch(r"[a-z][a-z0-9-]*", user) or user == "root":
        return "its username isn't one Raspberry Pi OS takes"
    if not password:
        return "its password is empty"
    return None


def imager_sets_the_account(system: System, log: Log | None = None) -> str | None:
    """Another of Raspberry Pi OS's own ways is about to create the account at this start: leave it to that. Not to
    an account file Raspberry Pi OS would refuse: then Slot17 makes the account, which also keeps the console dialog
    from starting."""
    for name in ("userconf.txt", "userconf"):
        path = system.path(f"/boot/firmware/{name}")
        if path.exists():
            problem = os_seed_problem(path)
            if problem is None:
                return f"{name} on the boot partition"
            if log:
                log(f"Account: {name} on the card can't be used ({problem}), so Raspberry Pi OS would ask on a screen "
                    f"instead. The account comes from slot17.txt if it has username= and password=; delete {name}.")
    try:
        if "systemd.run=" in system.path("/boot/firmware/cmdline.txt").read_text(encoding="utf-8", errors="replace"):
            return "Raspberry Pi Imager's first-start script (firstrun.sh)"
    except OSError:
        pass
    return None


def step_account(system: System, settings: dict, log: Log, state: dict) -> tuple[list[str], bool]:
    """(secrets used, fine). Never touches an account that isn't the placeholder: no password is overwritten."""
    account = state.get("account") or {}
    username, password = settings.get("username", "").strip(), settings.get("password", "")
    user = first_user(system)
    if account.get("state") == "done":
        if password:
            log("Account: password= in slot17.txt is ignored: the account was set up at the first start, and its "
                "password is changed only on the Pi itself (passwd).")
            return ["password"], True
        return [], True
    # Finishing its own interrupted run: only the account it was making (by name), and only while that account still
    # has no password, so nobody else has set it up since (found in review, 4 December 2026).
    resuming = account.get("state") == "started" and user is not None and user["locked"] and \
        user["name"] in (account.get("name"), account.get("from"), "pi")
    if user is None:
        log("Account: there is no uid 1000 on this system; nothing was changed.")
        return [], False
    if not user["placeholder"] and not resuming:
        state["account"] = {"state": "done", "name": user["name"], "by": "other"}
        if username or password:
            log(f"Account: \"{user['name']}\" already exists (set up by Raspberry Pi Imager or by hand). username= and "
                "password= in slot17.txt are ignored, and its password is not changed.")
        return (["password"] if password else []), True
    other = imager_sets_the_account(system, None if resuming else log)
    if other and not resuming:
        # Raspberry Pi OS makes the account later in this start. The password stays on the card until that has
        # worked: if that file is empty or wrong, Raspberry Pi OS falls back to asking on a screen, and the next
        # start can still use slot17.txt (found in review, 4 December 2026).
        if username or password:
            log(f"Account: Raspberry Pi OS sets the account up from {other}; username= and password= in slot17.txt "
                "are used only if that doesn't work.")
        return [], True
    if not username or not password:
        if username or password:
            log("Account: slot17.txt needs both username= and password= to create the account.")
        if system.path("/boot/firmware/user-data").exists():
            log("Account: Raspberry Pi Imager's settings (user-data) are on the card, but Raspberry Pi OS hasn't made "
                "an account from them yet.")
        log("Account: no user account is set up yet. Write username= and password= in slot17.txt (or set them "
            "in Raspberry Pi Imager) and start again; otherwise Raspberry Pi OS asks for them on a screen and "
            "keyboard connected to the Pi.")
        return [], True
    for key, value in (("username", username), ("password", password)):
        problem = fc.problem(key, value)
        if problem:
            log(f"Account: {key}: {problem} No account was made; fix it in slot17.txt and start again.")
            return [], False
    if any(f[0] == username and f[2] != "1000" for f in passwd_entries(system)):
        log(f"Account: \"{username}\" is already one of the system's own accounts; choose another username.")
        return [], False
    # userconf renames the first user's group as well; a group of that name already (sudo, audio...) would stop it
    # halfway, at every start (found in review, 4 December 2026).
    if group_exists(system, username, user["gid"]):
        log(f"Account: \"{username}\" is already one of the system's own groups; choose another username.")
        return [], False
    keys = [k for k in settings.get("ssh_key", "").split("\n") if k.strip()]
    for k in keys:
        problem = fc.problem("ssh_key", k)
        if problem:
            log(f"Account: ssh_key: {problem} No account was made; fix it in slot17.txt and start again.")
            return [], False
    old_name = account.get("from") if resuming or account.get("state") == "started" else None
    old_name = old_name or (user["name"] if user["name"] != username else "pi")
    state["account"] = {"state": "started", "name": username, "from": old_name}
    save_state(system, state)                          # a power cut from here on is picked up at the next start
    if not repair_rename(system, username, old_name, log):
        return [], False
    if system.run(["/usr/lib/userconf-pi/userconf", username]) != 0:
        log("Account: Raspberry Pi OS's userconf couldn't rename the first user; it is tried again at the next start.")
        return [], False
    if not repair_rename(system, username, old_name, log):
        return [], False
    # The keys before the password: until the password is set the account counts as unfinished, so a failure here
    # is really tried again at the next start.
    if keys and not add_ssh_keys(system, username, keys, log):
        return [], False
    hashed = fc.is_password_hash(password)
    if system.run(["chpasswd", "-e"] if hashed else ["chpasswd"], stdin=f"{username}:{password}\n") != 0:
        log("Account: setting the password failed; it is tried again at the next start.")
        return [], False
    # As Raspberry Pi's cloud-init does. userconf's cancel-rename only disables the account dialog, which counts from
    # the next start; masking it --now also cancels its start in this one, which the install waits for.
    if system.run(["systemctl", "mask", "--now", "userconfig.service"]) != 0:
        log("Account: Raspberry Pi OS's account dialog couldn't be switched off for this start (it is for the next). "
            "If a screen on the Pi asks for a new user, don't answer: cut the power and plug it back in. "
            "The account is made.")
    state["account"] = {"state": "done", "name": username, "by": "slot17"}
    log(f"Account: created \"{username}\"" + (f", with {len(keys)} SSH key(s)" if keys else "") +
        ". Log in with this username and your password.")
    return ["password"], True


def repair_rename(system: System, username: str, old_name: str, log: Log) -> bool:
    """userconf renames in four steps (name, home folder, group, /etc/subuid and subgid); a power cut between them
    leaves the rest undone, and userconf, run again, sees the new name and renames nothing. Finish them here."""
    user = first_user(system)
    if user is None or user["name"] != username:
        return True                                   # not renamed yet: userconf does it all
    home = f"/home/{username}"
    if user["home"] != home and system.run(["usermod", "-m", "-d", home, username]) != 0:
        log(f"Account: couldn't move the home folder to {home}.")
        return False
    group = group_name(system, user["gid"])
    if group not in (None, username) and system.run(["groupmod", "-n", username, group]) != 0:
        log(f"Account: couldn't rename the group {group}.")
        return False
    if old_name and old_name != username:
        for name in ("/etc/subuid", "/etc/subgid"):
            path = system.path(name)
            try:
                lines = path.read_text(encoding="utf-8").splitlines(keepends=True)
            except OSError:
                continue
            if any(ln.startswith(f"{old_name}:") for ln in lines) and not any(ln.startswith(f"{username}:") for ln in lines):
                path.write_text("".join(f"{username}:{ln[len(old_name) + 1:]}" if ln.startswith(f"{old_name}:") else ln
                                        for ln in lines), encoding="utf-8")
    return True


def add_ssh_keys(system: System, username: str, keys: list[str], log: Log) -> bool:
    """The keys in ~/.ssh/authorized_keys. Written as root in the new account's home, so a link there (a home put
    back from elsewhere) is refused rather than followed (found in review, 4 December 2026)."""
    user = first_user(system)
    home = system.path(user["home"] if user else f"/home/{username}")
    ssh = home / ".ssh"
    path = ssh / "authorized_keys"
    if home.is_symlink() or ssh.is_symlink() or path.is_symlink() or (path.exists() and not path.is_file()):
        log(f"Account: {ssh} or its authorized_keys is a link or not a plain file; no SSH key was added.")
        return False
    try:
        ssh.mkdir(mode=0o700, parents=True, exist_ok=True)
        have = path.read_text(encoding="utf-8").splitlines() if path.exists() else []
        flags = os.O_WRONLY | os.O_APPEND | os.O_CREAT | getattr(os, "O_NOFOLLOW", 0)
        with os.fdopen(os.open(path, flags, 0o600), "a", encoding="utf-8") as fh:
            for k in keys:
                if k.strip() not in have:
                    fh.write(k.strip() + "\n")
        os.chmod(ssh, 0o700)
        os.chmod(path, 0o600)
        # The account's own, as sshd reads the file with its rights. Only root can give it away: at the first
        # start that is always so; the tests run as a normal user and skip it.
        if user and hasattr(os, "geteuid") and os.geteuid() == 0:
            for p in (ssh, path):
                os.chown(p, 1000, int(user["gid"]), follow_symlinks=False)
    except OSError as exc:
        log(f"Account: the SSH key couldn't be added ({type(exc).__name__}); tried again at the next start.")
        return False
    return True


# --- the whole run --------------------------------------------------------------------------------------------

def run(system: System, check_only: bool = False) -> int:
    conf = system.path("/boot/firmware/slot17.txt")
    log = Log(None if check_only else system.path("/boot/firmware/slot17-setup.log"))
    if not conf.exists():
        return 0
    text = conf.read_text(encoding="utf-8", errors="replace")
    settings = fc.parse(text)
    if check_only:
        problems = fc.problems(settings)
        for key, message in problems:
            log.write(f"{key}: {message}")
        if not problems:
            log.write("slot17.txt: nothing wrong found.")
        return 1 if problems else 0
    state = load_state(system)
    before = json.dumps(state, sort_keys=True)
    ok, used = True, []
    for step in (step_hostname, step_country):
        try:
            ok = step(system, settings, log, state) and ok
        except Exception as exc:                       # one step's failure doesn't stop the others
            log(f"{step.__name__}: {type(exc).__name__}: {exc}")
            ok = False
    for step in (step_networks, step_account):
        try:
            secrets, fine = step(system, settings, log, state)
            used += secrets
            ok = fine and ok
        except Exception as exc:
            log(f"{step.__name__}: {type(exc).__name__}: {exc}")
            ok = False
    if json.dumps(state, sort_keys=True) != before:
        save_state(system, state)
    used = [k for k in dict.fromkeys(used) if settings.get(k)]
    if used:
        if fc.forget_file(conf, text, used) == 0:
            log("Removed from slot17.txt now that they are saved: " + ", ".join(used) +
                " (the file is rewritten; that is not a secure erase of the card).")
        else:
            log("Couldn't remove " + ", ".join(used) + " from slot17.txt; tried again at the next start.")
            ok = False
    return 0 if ok else 1


def main(argv: list[str]) -> int:
    if len(argv) > 2 or (len(argv) == 2 and argv[1] != "--check"):
        print(__doc__.strip().split("\n\n")[1], file=sys.stderr)
        return 2
    root = os.environ.get("SLOT17_PROVISION_ROOT", "/")   # tests only
    return run(System(root), check_only=len(argv) == 2)


if __name__ == "__main__":
    sys.exit(main(sys.argv))
