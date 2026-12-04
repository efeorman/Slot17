#!/usr/bin/env python3
"""slot17.txt on the image's boot partition: what the person filled in after flashing (by hand, or with the setup
page on slot17.cloud, which writes the same file).

    firstboot_config.py read FILE             the install's settings as shell-safe KEY=VALUE lines (firstboot.sh)
    firstboot_config.py forget FILE [KEY...]  rewrite the file without those secrets (all of them by default)
    firstboot_config.py check FILE            say what is wrong in the file; exit 1 if anything is
    firstboot_config.py check-install FILE    the same for what the install reads (server, key, Bluetooth, receiver)

The file is edited on Windows or a Mac, so it may have Windows line endings, a byte-order mark, spaces around
"=", quotes around values or a stray "https://" in front of the address. Unknown keys are kept and ignored, so an
older image reads a newer file. ssh_key may be given on several lines. Standard library only.
"""
from __future__ import annotations

import base64
import binascii
import hashlib
import os
import re
import shlex
import sys
from pathlib import Path

# The early stage (provision.py): the account, the networks, the name and the Wi-Fi country.
ACCOUNT_KEYS = ("hostname", "username", "password", "ssh_key", "country", "wifi_name", "wifi_password",
                "hotspot_name", "hotspot_password")
# The install (firstboot.sh and setup.sh car).
INSTALL_KEYS = ("server", "car_key", "hotspot_name", "hotspot_password", "bluetooth", "bluetooth_name",
                "bluetooth_code", "receiver", "sdrplay_licence")
KEYS = tuple(dict.fromkeys(ACCOUNT_KEYS + INSTALL_KEYS))
SECRETS = ("password", "wifi_password", "car_key", "hotspot_password", "bluetooth_code")
MULTI = ("ssh_key",)
RECEIVERS = ("airspy", "rsp1b", "rsp1a", "rtlsdr2")
SSH_KEY_TYPES = ("ssh-ed25519", "ssh-rsa", "ecdsa-sha2-nistp256", "ecdsa-sha2-nistp384", "ecdsa-sha2-nistp521",
                 "sk-ssh-ed25519@openssh.com", "sk-ecdsa-sha2-nistp256@openssh.com")
CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
# The users and groups Raspberry Pi OS Lite (Trixie, 64-bit) has before anyone's account (its /etc/passwd and
# /etc/group, but not the placeholder pi). Raspberry Pi's userconf renames the first user's group too, so a name
# one of these groups has would stop halfway (found in review, 4 December 2026). provision.py also checks the
# card's own lists; the setup page has this same list (website/src/lib/slot17txt.ts).
SYSTEM_NAMES = frozenset("""
adm audio avahi backup bin bluetooth cdrom clock crontab daemon dhcpcd dialout dip disk dnsmasq fax floppy games
gpio i2c input irc kmem kvm list lp mail man messagebus netdev news nobody nogroup operator plugdev polkitd proxy
render root sasl sgx shadow spi src sshd staff sudo sync sys systemd-journal systemd-network systemd-timesync tape
tty users utmp uucp video voice www-data
""".split())
PASSWORD_MAX = 100     # characters; libxcrypt takes at most 511 bytes, and a character is up to 4


def parse(text: str) -> dict[str, str]:
    out: dict[str, str] = {}
    for raw in text.lstrip("﻿").replace("\r\n", "\n").replace("\r", "\n").split("\n"):
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        key, value = key.strip().lower(), value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
            value = value[1:-1]
        if key in MULTI:
            out[key] = "\n".join(v for v in (out.get(key, ""), value) if v)
        elif key in KEYS:
            out[key] = value
    return out


def is_password_hash(value: str) -> bool:
    """A crypt(3) hash, as the setup page writes (SHA-512, $6$) or Raspberry Pi Imager uses ($5$); yescrypt too.
    Each with its own digest length (43 for SHA-256, 86 for SHA-512): a cut-off hash is no hash."""
    return re.fullmatch(r"\$5\$(rounds=\d{4,9}\$)?[./0-9A-Za-z]{1,16}\$[./0-9A-Za-z]{43}"
                        r"|\$6\$(rounds=\d{4,9}\$)?[./0-9A-Za-z]{1,16}\$[./0-9A-Za-z]{86}"
                        r"|\$y\$[./0-9A-Za-z]+\$[./0-9A-Za-z]{1,86}\$[./0-9A-Za-z]{43}", value) is not None


def ssh_key_ok(line: str) -> bool:
    """One public key line: its type, then base64 of what OpenSSH packs (length-prefixed fields, the first being the
    same type), then an optional comment. A cut-off key fails here rather than at the first login."""
    parts = line.split(" ")
    parts = [p for p in parts if p]
    if len(parts) < 2 or parts[0] not in SSH_KEY_TYPES or len(parts[1]) % 4 or \
            not re.fullmatch(r"[A-Za-z0-9+/]+={0,2}", parts[1]):
        return False
    try:
        blob = base64.b64decode(parts[1], validate=True)
    except (ValueError, binascii.Error):
        return False
    fields, pos = [], 0
    while pos < len(blob):
        if pos + 4 > len(blob):
            return False
        size = int.from_bytes(blob[pos:pos + 4], "big")
        pos += 4
        if pos + size > len(blob):
            return False
        fields.append(blob[pos:pos + size])
        pos += size
    return len(fields) >= 2 and fields[0] == parts[0].encode()


def bluetooth_code_ok(value: str) -> bool:
    """The app's pairing code, read as p0/bluetooth_frames.py's code_bytes reads it: 16 bytes in Crockford's base32
    (26 characters) and a check character, any case, dashes and spaces left out, O read as 0 and I or L as 1."""
    text = re.sub(r"(?i)^\s*bluetooth_code\s*[=:]", "", value)
    clean = re.sub(r"[\s-]", "", text).upper().translate(str.maketrans("OIL", "011"))
    if len(clean) != 27 or any(c not in CROCKFORD for c in clean):
        return False
    number = 0
    for c in clean[:26]:
        number = (number << 5) | CROCKFORD.index(c)
    if number & 3:
        return False
    raw = (number >> 2).to_bytes(16, "big")
    return CROCKFORD[hashlib.sha256(b"slot17-bluetooth-code-check-v1" + raw).digest()[0] >> 3] == clean[26]


def problem(key: str, value: str) -> str | None:
    """What is wrong with one value, in words for the person, or None. Empty values are never wrong here."""
    if not value:
        return None
    if any(ord(c) < 32 or ord(c) == 127 for c in value.replace("\n", "") if key in MULTI) or \
            (key not in MULTI and any(ord(c) < 32 or ord(c) == 127 for c in value)):
        return "it holds a control character (like a tab); type it again."
    if "�" in value:
        return "it holds a character that didn't survive: save slot17.txt as UTF-8 (Notepad: Save as, Encoding)."
    if key == "hostname":
        if not re.fullmatch(r"[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?", value.lower()) or value.lower() == "localhost":
            return "a name has 1 to 63 letters (a-z), digits and dashes, and no dash at either end."
    elif key == "username":
        if len(value) > 32 or not re.fullmatch(r"[a-z][a-z0-9-]*", value):
            return ("a username starts with a small letter and has only small letters (a-z), digits and dashes, "
                    "at most 32.")
        if value in SYSTEM_NAMES:
            return "that name is one of the system's own (like root, sudo, audio or users): choose another username."
    elif key == "password":
        if value.startswith("$") and not is_password_hash(value):
            return "it starts with $ but isn't a password hash the setup page or Imager would write."
        if not value.startswith("$") and not 8 <= len(value) <= PASSWORD_MAX:
            return f"a password has 8 to {PASSWORD_MAX} characters."
    elif key == "ssh_key":
        for line in value.split("\n"):
            if not ssh_key_ok(line.strip()):
                return "an SSH key is one line like ssh-ed25519 AAAA... (the .pub file's whole contents)."
    elif key == "country":
        if not re.fullmatch(r"[A-Za-z]{2}", value):
            return "the Wi-Fi country is a two-letter code, like NL, DE or GB."
    elif key in ("wifi_name", "hotspot_name"):
        if len(value.encode("utf-8")) > 32:
            return "a Wi-Fi name has at most 32 bytes (letters outside A-Z count as two or more)."
    elif key in ("wifi_password", "hotspot_password"):
        if re.fullmatch(r"[0-9a-fA-F]{64}", value):
            return None
        if not 8 <= len(value) <= 63:
            return "a Wi-Fi password has 8 to 63 characters."
        if any(not 32 <= ord(c) <= 126 for c in value):
            return "a Wi-Fi password has only the letters A-Z, digits, spaces and signs found on a US keyboard."
    elif key == "server":
        m = re.fullmatch(r"(https?://)?[A-Za-z0-9.-]+(?::(\d{1,5}))?/?", value)
        if not m or (m.group(2) is not None and not 1 <= int(m.group(2)) <= 65535):
            return "the server address is like https://k7f2q.slot17.cloud."
    elif key == "car_key":
        if len(value) < 32 or any(c.isspace() for c in value):
            return "the Pi key has at least 32 characters, with no spaces: copy it whole."
    elif key == "bluetooth":
        if value.lower() not in ("yes", "no", "on", "off", "true", "false", "1", "0"):
            return "bluetooth is yes or no."
    elif key == "bluetooth_name":
        if len(value) > 20 or not re.fullmatch(r"[A-Za-z0-9 ._-]+", value):
            return "the Bluetooth name has up to 20 letters, digits, spaces and . - _"
    elif key == "bluetooth_code":
        if not bluetooth_code_ok(value):
            return "the pairing code is 27 characters, like ABCD-EFGH-JKMN-PQRS-TVWX-YZ01-234: copy it whole from the app."
    elif key == "receiver":
        if value.lower() not in RECEIVERS:
            return "the receiver is airspy, rsp1b, rsp1a or rtlsdr2, or empty for the one plugged in."
    elif key == "sdrplay_licence":
        if value.lower() not in ("accepted", "accept", "yes", "no"):
            return "write accepted only if you have read SDRplay's licence and accept it."
    return None


def problems(settings: dict[str, str], keys=KEYS,
             pairs=(("username", "password"), ("wifi_name", "wifi_password"), ("hotspot_name", "hotspot_password"),
                    ("server", "car_key"))) -> list[tuple[str, str]]:
    found = [(k, p) for k in keys if (p := problem(k, settings.get(k, "")))]
    for a, b in pairs:
        if bool(settings.get(a)) != bool(settings.get(b)):
            found.append((b if settings.get(a) else a, f"{a} and {b} go together: fill in both or neither."))
    return found


# What the install itself reads (firstboot.sh), checked before it starts: a server without its key is a mistake to
# fix, not a wish for no server (found in review, 4 December 2026). The Wi-Fi networks and the account are the
# early stage's, whose passwords are gone from the card once saved, so they aren't checked here.
INSTALL_CHECK = ("server", "car_key", "bluetooth", "bluetooth_name", "bluetooth_code", "receiver", "sdrplay_licence")


def install_problems(settings: dict[str, str]) -> list[tuple[str, str]]:
    return problems(settings, INSTALL_CHECK, (("server", "car_key"),))


def forget(text: str, keys=SECRETS) -> str:
    """The same file with those secrets emptied and a note that they are used. Lines end the way parse() reads
    them (until 24 November 2026 a file with old Mac line endings kept its secrets here)."""
    lines = []
    for raw in text.lstrip("﻿").replace("\r\n", "\n").replace("\r", "\n").split("\n"):
        key = raw.split("=", 1)[0].strip().lower() if "=" in raw and not raw.strip().startswith("#") else ""
        if key in keys and raw.split("=", 1)[1].strip():
            lines.append(f"{key}=")
            lines.append(f"# ({key} was saved on the Pi and removed from this card)")
        else:
            lines.append(raw)
    return "\n".join(lines)


def main(argv: list[str]) -> int:
    if len(argv) < 3 or argv[1] not in ("read", "forget", "check", "check-install") or \
            (argv[1] != "forget" and len(argv) != 3):
        print(__doc__.strip().split("\n\n")[1], file=sys.stderr)
        return 2
    path = Path(argv[2])
    text = path.read_text(encoding="utf-8", errors="replace") if path.exists() else ""
    if argv[1] == "read":
        settings = parse(text)
        for key in INSTALL_KEYS:
            print(f"S17_{key.upper()}={shlex.quote(settings.get(key, ''))}")
    elif argv[1] in ("check", "check-install"):
        found = (problems if argv[1] == "check" else install_problems)(parse(text))
        for key, message in found:
            print(f"{key}: {message}")
        return 1 if found else 0
    else:
        keys = tuple(k.lower() for k in argv[3:]) or SECRETS
        unknown = [k for k in keys if k not in SECRETS]
        if unknown:
            print(f"not a secret in slot17.txt: {', '.join(unknown)}", file=sys.stderr)
            return 2
        return forget_file(path, text, keys)
    return 0


def forget_file(path: Path, text: str, keys=SECRETS) -> int:
    """Rewrite the file without those secrets, on the card before it replaces the old one, and read it back: 0 only
    when none of them is left in it. firstboot.sh marks the setup finished only then (found in review, 24 November
    2026: a failed rewrite was reported as done, and the card kept the key). Rewriting the file is not a secure
    erase: the old text may remain in the card's free space."""
    tmp = path.with_name(path.name + ".new")
    try:
        with open(tmp, "w", encoding="utf-8", newline="") as fh:
            fh.write(forget(text, keys))
            fh.flush()
            os.fsync(fh.fileno())
        os.replace(tmp, path)
        try:                         # the rename itself, on the card (fourth review round, 24 November 2026)
            fd = os.open(str(path.parent), os.O_RDONLY | getattr(os, "O_DIRECTORY", 0))
            try:
                os.fsync(fd)
            finally:
                os.close(fd)
        except OSError:
            pass                     # a folder this system can't sync (Windows): the read-back still decides
        left = [k for k in keys if parse(path.read_text(encoding="utf-8", errors="replace")).get(k)]
    except OSError as exc:
        print(f"couldn't rewrite {path}: {exc}", file=sys.stderr)
        return 1
    if left:
        print(f"{path} still holds: {', '.join(left)}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
