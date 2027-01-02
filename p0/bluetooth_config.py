#!/usr/bin/env python3
"""The Bluetooth link's settings on this car computer: on or off, the name it shows, and its key.

    python3 bluetooth_config.py --show             what is set (never the key itself)
    python3 bluetooth_config.py --on [--name N]    switch it on, and make a key if there is none
    python3 bluetooth_config.py --off
    python3 bluetooth_config.py --code CODE        switch it on with the key made from the app's pairing code
    python3 bluetooth_config.py --new-code         make a pairing code here, for typing into the app
    python3 bluetooth_config.py --show-code        the pairing code again, for another phone

`setup.sh car` and the app's switch both write this file; the publisher reads it. It lives in
~/.config, only its owner can read it, and every write replaces it whole, so a power cut leaves the
old settings or the new ones. The key signs every frame (p0/bluetooth_frames.py). It reaches the app
in one of two ways, never over Bluetooth: through the display server once, or with no server at all
as a pairing code the user carries from one side to the other (since 27 November 2026, at the
operator's request: Slot17 without any server). Both sides make the key from the code the same way.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import secrets
import sys

from bluetooth_frames import KEY_BYTES, code_bytes, format_code, key_from_code, key_id, make_code

PATH = os.path.expanduser("~/.config/slot17-bluetooth.json")
DEFAULT_NAME = "Slot17"
NAME_MAX = 20
# Letters, digits, spaces, dots, dashes and underscores, starting with a letter or digit: what every phone
# shows the same way. Apple advises against ':' and ';' in a Bluetooth name.
NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9 ._-]*")


def valid_name(name) -> bool:
    return isinstance(name, str) and 0 < len(name) <= NAME_MAX and NAME.fullmatch(name) is not None \
        and name == name.strip()


def load(path: str | None = None) -> dict:
    """{"on": bool, "name": str, "key": bytes or None}. A missing or damaged file means off."""
    try:
        with open(path or PATH, encoding="utf-8") as fh:
            data = json.load(fh)
    except (OSError, ValueError):
        data = {}
    if not isinstance(data, dict):
        data = {}
    try:
        key = bytes.fromhex(data["key"]) if isinstance(data.get("key"), str) else None
    except ValueError:
        key = None
    if key is not None and len(key) != KEY_BYTES:
        key = None
    code = data.get("code") if isinstance(data.get("code"), str) else None
    try:
        if code is not None and key_from_code(code) != key:
            code = None                      # a code that doesn't make this key would set a phone up wrong
    except ValueError:
        code = None
    return {"on": data.get("on") is True and key is not None,
            "name": data["name"] if valid_name(data.get("name")) else DEFAULT_NAME, "key": key, "code": code}


def save(path: str | None = None, *, on: bool | None = None, name: str | None = None,
         new_key: bool = False, code: str | None = None) -> dict:
    """Change what is given, keep the rest, and make a key the first time (or a new one when asked: every phone
    then needs setting up again). With a pairing code, the key is the one made from it, and the code is kept for
    another phone. Returns the new settings."""
    path = path or PATH
    current = load(path)
    if name is not None and not valid_name(name):
        raise ValueError(f"not a usable name: 1 to {NAME_MAX} letters, digits, spaces, '.', '-' or '_'")
    if code is not None:
        key, code = key_from_code(code), format_code(code_bytes(code))
    elif new_key or not current["key"]:
        key, code = secrets.token_bytes(KEY_BYTES), None
    else:
        key, code = current["key"], current["code"]
    if on is False and not current["key"] and not new_key:
        key = None                           # a "no" before the first set-up: remembered, without a key no phone has
    data = {"on": current["on"] if on is None else bool(on), "name": current["name"] if name is None else name,
            "key": key.hex() if key else None}
    if code is not None:
        data["code"] = code
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    partial = f"{path}.{os.getpid()}.partial"
    fd = os.open(partial, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as fh:
        json.dump(data, fh)
        fh.flush()
        os.fsync(fh.fileno())
    os.replace(partial, path)
    return load(path)


MAIN_CONF = "/etc/bluetooth/main.conf"
GATT_CLIENT_NOTE = "# Slot17: the car computer is only a GATT server; as a client it made phones ask to pair."


def gatt_client(text: str) -> bool:
    """Whether BlueZ acts as a GATT client towards a phone that connects, from main.conf's text.

    It does unless [GATT] says Client = false. As a client it reads the phone's own services (an iPhone with
    iOS 18 has Device Information and LE Audio call and media control), the phone protects them with
    encryption, BlueZ raises the link's security and the phone asks to pair; with no agent here the pairing
    is not kept, so it asks again on every connection (found on 23 November 2026). Slot17 needs BlueZ only as
    a server.
    """
    section = None
    for line in text.splitlines():
        s = line.strip()
        if s.startswith("["):
            section = s
        elif section == "[GATT]" and re.match(r"Client\s*=", s):
            return s.split("=", 1)[1].strip().lower() != "false"
    return True


def gatt_client_off(text: str) -> tuple[str, bool]:
    """main.conf's text with [GATT] Client = false, and whether anything changed."""
    if not gatt_client(text):
        return text, False
    lines = text.splitlines(keepends=True)
    if lines and not lines[-1].endswith("\n"):
        lines[-1] += "\n"
    start = next((i for i, line in enumerate(lines) if line.strip() == "[GATT]"), None)
    if start is None:
        return "".join(lines) + f"\n[GATT]\n{GATT_CLIENT_NOTE}\nClient = false\n", True
    end = next((i for i in range(start + 1, len(lines)) if lines[i].lstrip().startswith("[")), len(lines))
    active = [i for i in range(start + 1, end) if re.match(r"\s*Client\s*=", lines[i])]
    if active:
        lines[active[0]] = "Client = false\n"
    else:
        commented = [i for i in range(start + 1, end) if re.match(r"\s*#\s*Client\s*=", lines[i])]
        at = commented[0] + 1 if commented else start + 1
        lines[at:at] = [GATT_CLIENT_NOTE + "\n", "Client = false\n"]
    return "".join(lines), True


def set_gatt_client_off(path: str = MAIN_CONF) -> str:
    """Write Client = false into main.conf (as root), keeping a dated copy. Says what it did."""
    with open(path, encoding="utf-8") as fh:
        text = fh.read()
    new, changed = gatt_client_off(text)
    if not changed:
        return "already off"
    import shutil
    import time
    backup = path + time.strftime(".slot17-backup-%Y%m%d-%H%M%S")
    shutil.copy2(path, backup)
    with open(path + ".tmp", "w", encoding="utf-8") as fh:
        fh.write(new)
        fh.flush()
        os.fsync(fh.fileno())
    shutil.copymode(path, path + ".tmp")
    os.replace(path + ".tmp", path)
    return f"switched off (copy of the old file: {backup})"


def public(settings: dict) -> dict:
    """What may be shown or sent anywhere: everything but the key, which is named by its key id."""
    return {"on": settings["on"], "name": settings["name"],
            "key_id": key_id(settings["key"]) if settings["key"] else None}


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="The Bluetooth link's settings on this car computer.")
    group = ap.add_mutually_exclusive_group()
    group.add_argument("--on", action="store_true", help="switch the link on (makes a key if there is none)")
    group.add_argument("--off", action="store_true", help="switch the link off")
    ap.add_argument("--name", help=f"the name phones show, 1 to {NAME_MAX} characters (default {DEFAULT_NAME})")
    ap.add_argument("--show", action="store_true", help="print the settings as JSON, without the key")
    ap.add_argument("--new-key", action="store_true",
                    help="replace the key: every phone needs setting up again; the link uses it once the publisher "
                         "restarts (the next power-up, or: sudo systemctl restart tetra-display-publisher)")
    group.add_argument("--code", metavar="CODE", help="switch the link on with the key made from this pairing code "
                                                      "(the app makes it: Bluetooth to the car computer, Without a "
                                                      "server); - reads it from standard input. The link uses it "
                                                      "from the detector's next start")
    group.add_argument("--new-code", action="store_true",
                       help="make a pairing code here and switch the link on with it: type the code into the app. "
                            "The link uses it from the detector's next start")
    ap.add_argument("--show-code", action="store_true", help="print the pairing code, if the key was made from one")
    ap.add_argument("--path", default=PATH, help=argparse.SUPPRESS)
    ap.add_argument("--gatt-client-off", action="store_true",
                    help=f"as root: [GATT] Client = false in {MAIN_CONF}, so phones are not asked to pair")
    ap.add_argument("--conf", default=MAIN_CONF, help=argparse.SUPPRESS)
    args = ap.parse_args(argv)
    if args.gatt_client_off:
        try:
            print(set_gatt_client_off(args.conf))
        except OSError as exc:
            print(f"cannot change {args.conf}: {exc}", file=sys.stderr)
            return 1
        return 0
    try:
        if args.code is not None or args.new_code:
            # "-": the code on standard input, so it never shows in the process list (setup passes it so).
            code = sys.stdin.readline().strip() if args.code == "-" else args.code
            settings = save(args.path, on=True, name=args.name, code=code if code is not None else make_code())
        elif args.on or args.off or args.name is not None or args.new_key:
            settings = save(args.path, on=True if args.on else False if args.off else None, name=args.name,
                            new_key=args.new_key)
        else:
            settings = load(args.path)
    except ValueError as exc:
        print(exc, file=sys.stderr)
        return 2
    if args.new_code or args.show_code:
        if not settings["code"]:
            print("this key wasn't made from a pairing code; make one with --new-code (every phone then needs "
                  "setting up again)", file=sys.stderr)
            return 1
        print(settings["code"])
        return 0
    print(json.dumps(public(settings)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
