#!/usr/bin/env python3
"""Raspberry Pi Imager's repository file for a release's image: with it, Imager lists Slot17 like one of its own
systems, downloads and checks the image, and offers its own settings (username, password, Wi-Fi, SSH), which the
image applies at its first start through cloud-init, as Raspberry Pi OS does.

    python3 scripts/imager_manifest.py --image out/slot17-vX.Y.Z-raspios-lite-arm64.img.xz --url URL --out FILE
    python3 scripts/imager_manifest.py --validate FILE

--image reads the packed image itself (its size and SHA-256), the .sha256 file next to it (which must agree) and
the .made-from.txt file build_image.sh writes (the unpacked size and SHA-256, measured before packing). --url is
where the release has the image (a versioned release address, so it never moves). Nothing is written unless all
of it agrees: a repository file never points at an image that isn't there, or isn't this one.

Imager accepts a repository address ending in .json or .rpi-imager-manifest (its isValidRepoUrl, 2.0.12) and
follows redirects, so the release's latest/download/slot17.rpi-imager-manifest address works as one. The format
is Imager's os_list (doc/json-schema/os-list-schema.json in raspberrypi/rpi-imager). Standard library only.
"""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import re
import sys
from pathlib import Path

NAME = "slot17.rpi-imager-manifest"
ICON = "https://slot17.cloud/img/icon-192.png"
WEBSITE = "https://slot17.cloud"
INIT_FORMATS = ("", "none", "systemd", "cloudinit", "cloudinit-rpi", "rpi-preseed")
# Raspberry Pi's own entries for the Pi 5 and the Pi 4 in Imager's list (os_list_imagingutility_v4.json, December
# 2026), so Imager's first step offers them. Slot17's Pi is a Raspberry Pi 5; a Pi 4 runs the same 64-bit image
# (Raspberry Pi OS Lite boots on both) and is slower, so its first start's full checks, the real-time ones among them,
# decide on the Pi itself whether it keeps up (deploy/setup-car.sh; since 1.9.1).
PI5 = {
    "name": "Raspberry Pi 5",
    "tags": ["pi5-64bit", "pi5-32bit"],
    "icon": "https://downloads.raspberrypi.com/imager/icons/RPi_5.png",
    "description": "Raspberry Pi 5, 500 / 500+, and Compute Module 5",
    "matching_type": "exclusive",
    "capabilities": [],
    "default": True,
}
PI4 = {
    "name": "Raspberry Pi 4",
    "tags": ["pi4-64bit", "pi4-32bit"],
    "default": False,
    "icon": "https://downloads.raspberrypi.com/imager/icons/RPi_4.png",
    "description": "Raspberry Pi 4 Model B, 400, and Compute Module 4 / 4S",
    "matching_type": "inclusive",
    "capabilities": [],
}
DEVICES = ["pi5-64bit", "pi4-64bit"]


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as fh:
        for block in iter(lambda: fh.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def read_made_from(path: Path) -> dict[str, str]:
    """build_image.sh's notes: 'slot17 VERSION', 'image extract size N', 'image extract sha256 HEX' and more."""
    out = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        for key in ("image extract size", "image extract sha256", "slot17 commit", "slot17"):
            if line.startswith(key + " "):
                out.setdefault(key, line[len(key) + 1:].strip())
                break
    return out


def build(image: Path, url: str, date: str | None = None) -> dict:
    sha_file = image.with_name(image.name + ".sha256")
    made_from = image.with_name(image.name + ".made-from.txt")
    for needed in (image, sha_file, made_from):
        if not needed.is_file():
            raise SystemExit(f"missing {needed}")
    download_sha = sha256_of(image)
    listed = sha_file.read_text(encoding="utf-8").split()
    if not listed or listed[0].lower() != download_sha:
        raise SystemExit(f"{sha_file.name} doesn't match the image ({download_sha})")
    notes = read_made_from(made_from)
    if "image extract size" not in notes or "image extract sha256" not in notes:
        raise SystemExit(f"{made_from.name} has no unpacked size and SHA-256 (an image built before Imager repository files)")
    version = notes.get("slot17", "").lstrip("v")
    if not url.endswith("/" + image.name):
        raise SystemExit(f"the address must end with the image's own name, {image.name}")
    manifest = {
        "imager": {"devices": [PI5, PI4]},
        "os_list": [{
            "name": f"Slot17 {version}",
            "description": "Raspberry Pi OS Lite (64-bit) with Slot17 ready to set up at its first start. "
                           "For a Raspberry Pi 5 or 4.",
            "icon": ICON,
            "url": url,
            "extract_size": int(notes["image extract size"]),
            "extract_sha256": notes["image extract sha256"].lower(),
            "image_download_size": image.stat().st_size,
            "image_download_sha256": download_sha,
            "release_date": date or dt.date.today().isoformat(),
            "init_format": "cloudinit-rpi",
            "devices": list(DEVICES),
            "website": WEBSITE,
        }],
    }
    validate(manifest)
    return manifest


def validate(manifest: dict) -> None:
    """The fields Imager needs to download, check and customise an image, with their types: what the schema
    requires of an entry with a url, and what Slot17's entry must be. ValueError when something is off."""
    def need(cond: bool, what: str) -> None:
        if not cond:
            raise ValueError(what)
    need(isinstance(manifest, dict) and isinstance(manifest.get("os_list"), list) and manifest["os_list"],
         "os_list is a list with the image in it")
    for device in manifest.get("imager", {}).get("devices", []):
        need(isinstance(device.get("name"), str) and isinstance(device.get("tags"), list), "a device has name and tags")
    tags = {t for d in manifest.get("imager", {}).get("devices", []) for t in d.get("tags", [])}
    for entry in manifest["os_list"]:
        for key in ("name", "description", "icon", "url", "release_date", "init_format", "website"):
            need(isinstance(entry.get(key), str), f"{key} is text")
        for key in ("extract_size", "image_download_size"):
            need(isinstance(entry.get(key), int) and not isinstance(entry.get(key), bool) and entry[key] > 0,
                 f"{key} is a size in bytes")
        for key in ("extract_sha256", "image_download_sha256"):
            need(re.fullmatch(r"[0-9a-f]{64}", str(entry.get(key, ""))) is not None, f"{key} is a SHA-256 in hex")
        need(entry["extract_size"] >= entry["image_download_size"], "the unpacked image is at least as large")
        need(re.fullmatch(r"https://\S+\.img\.xz", entry["url"]) is not None, "url is an https address of an .img.xz")
        need(re.fullmatch(r"\d{4}-\d{2}-\d{2}", entry["release_date"]) is not None, "release_date is YYYY-MM-DD")
        need(entry["init_format"] in INIT_FORMATS, "init_format is one Imager knows")
        need(isinstance(entry.get("devices"), list) and entry["devices"] and all(isinstance(d, str) for d in entry["devices"]),
             "devices lists the boards")
        need(not tags or set(entry["devices"]) <= tags, "every board the image names is in imager.devices")


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.strip().split("\n\n")[0])
    parser.add_argument("--image", type=Path)
    parser.add_argument("--url")
    parser.add_argument("--out", type=Path)
    parser.add_argument("--date", help="release date, YYYY-MM-DD (default: today)")
    parser.add_argument("--validate", type=Path, metavar="FILE", help="only check a repository file")
    args = parser.parse_args(argv)
    if args.validate:
        try:
            validate(json.loads(args.validate.read_text(encoding="utf-8")))
        except (ValueError, OSError) as exc:
            print(f"{args.validate}: {exc}", file=sys.stderr)
            return 1
        print(f"{args.validate}: fine")
        return 0
    if not (args.image and args.url and args.out):
        parser.error("--image, --url and --out go together")
    manifest = build(args.image, args.url, args.date)
    tmp = args.out.with_name(args.out.name + ".tmp")
    tmp.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8", newline="\n")
    tmp.replace(args.out)
    print(f"wrote {args.out}: {manifest['os_list'][0]['name']}, {args.url}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
