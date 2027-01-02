#!/usr/bin/env python3
"""The apps' languages: shared/i18n/<code>.json, one table for both apps, with the English text as the key.

    python scripts/i18n.py            check everything; exit 1 on a fault
    python scripts/i18n.py --keys     every English text the apps show, as JSON
    python scripts/i18n.py --missing nl   the texts nl.json does not have yet, as JSON
    python scripts/i18n.py --write    sort the tables, drop unused keys, write the iPhone's InfoPlist.strings and
                                      Android's strings.xml
    python scripts/i18n.py --write-android   only Android's strings.xml; everything else stays as it is

The texts are found in the source: tr("...") where a text is shown and k("...") where it is only stored.
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TABLES = ROOT / "shared" / "i18n"
SOURCES = [("ios", "*.swift", ("Slot17Tests", "Slot17UITests")), ("android", "*.kt", ("test",))]
CALL = re.compile(r'(?<![\w.])(tr|k)\(\s*(?:"((?:[^"\\\n]|\\.)*)"|([^"\s)]))')
PLACE = re.compile(r"\{(\w+)\}")
# iOS asks for these permissions itself, in the words of InfoPlist.strings.
INFO_PLIST = {
    "NSBluetoothAlwaysUsageDescription": "Slot17 uses Bluetooth to get signal readings straight from the Pi in your car, also without internet.",
    "NSLocationWhenInUseUsageDescription": "Slot17 saves where you were at an alert or a note, so you can look back at a drive. It never changes when a sound plays.",
}
# Android shows these outside the app, before the app runs: the widget and the tiles in its own lists.
STRINGS_XML = {
    "widget_label": ("{}", "What I saw"),
    "widget_description": ("{}", "Mark what you saw with one tap, without opening the app."),
    "saw_police": ("{}", "Saw police"),
    "saw_nothing": ("{}", "Saw nothing"),
    "tile_police": ("Slot17: {}", "Saw police"),
    "tile_nothing": ("Slot17: {}", "Saw nothing"),
}
# Android's own names for these languages, where they differ.
QUALIFIERS = {"he": "iw", "id": "in", "pt-PT": "pt-rPT", "sr-Latn": "b+sr+Latn", "zh-Hant": "b+zh+Hant"}


def unescape(text: str) -> str:
    text = re.sub(r"\\u\{([0-9A-Fa-f]+)\}", lambda m: chr(int(m[1], 16)), text)
    text = re.sub(r"\\u([0-9A-Fa-f]{4})", lambda m: chr(int(m[1], 16)), text)
    return re.sub(r"\\(.)", lambda m: {"n": "\n", "t": "\t"}.get(m[1], m[1]), text)


def source_keys() -> tuple[dict[str, set[str]], list[str]]:
    keys: dict[str, set[str]] = {}
    faults = []
    for folder, pattern, skip in SOURCES:
        for path in sorted((ROOT / folder).rglob(pattern)):
            parts = path.relative_to(ROOT).parts
            if path.stem == "I18n" or "build" in parts or any(s in parts for s in skip):
                continue
            text = path.read_text(encoding="utf-8")
            for m in CALL.finditer(text):
                where = f"{path.relative_to(ROOT).as_posix()}:{text.count(chr(10), 0, m.start()) + 1}"
                if m[3]:
                    faults.append(f"{where}: {m[1]}() needs a plain text, not a variable (use trText for a stored one)")
                    continue
                raw = m[2]
                if "\\(" in raw or re.search(r"(?<!\\)\$[A-Za-z{]", raw):
                    faults.append(f"{where}: a value inside the text; use a {{name}} place")
                    continue
                keys.setdefault(unescape(raw), set()).add(folder)
    for text in INFO_PLIST.values():
        keys.setdefault(text, set()).add("ios")
    for _, text in STRINGS_XML.values():
        keys.setdefault(text, set()).add("android")
    return keys, faults


def languages() -> list[dict]:
    return json.loads((TABLES / "languages.json").read_text(encoding="utf-8"))


def table(code: str) -> dict[str, str]:
    path = TABLES / f"{code}.json"
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}


def strings_file(code: str) -> str:
    words = table(code)
    quote = lambda s: s.replace("\\", "\\\\").replace('"', '\\"')  # noqa: E731
    return "".join(f'"{key}" = "{quote(words.get(text) or text)}";\n' for key, text in INFO_PLIST.items())


def strings_path(code: str) -> Path:
    return ROOT / "ios" / "Slot17" / "Languages" / f"{code}.lproj" / "InfoPlist.strings"


def strings_xml(code: str) -> str:
    words = table(code)

    def quote(text: str) -> str:
        text = text.replace("\\", "\\\\").replace("'", "\\'").replace('"', '\\"')
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    rows = "".join(f'    <string name="{key}">{quote(form.format(words.get(text) or text))}</string>\n' for key, (form, text) in STRINGS_XML.items())
    return f'<?xml version="1.0" encoding="utf-8"?>\n<!-- Written by scripts/i18n.py. -->\n<resources>\n{rows}</resources>\n'


def strings_xml_path(code: str) -> Path:
    folder = "values" if code == "en" else "values-" + QUALIFIERS.get(code, code)
    return ROOT / "android" / "app" / "src" / "main" / "res" / folder / "strings.xml"


def check(keys: dict[str, set[str]], faults: list[str]) -> list[str]:
    out = list(faults)
    codes = [x["code"] for x in languages()]
    for path in TABLES.glob("*.json"):
        if path.stem != "languages" and path.stem not in codes:
            out.append(f"{path.name}: not in languages.json")
    for code in codes:
        if not strings_path(code).exists() or strings_path(code).read_text(encoding="utf-8") != strings_file(code):
            out.append(f"{code}: InfoPlist.strings is not current; run scripts/i18n.py --write")
        if not strings_xml_path(code).exists() or strings_xml_path(code).read_text(encoding="utf-8") != strings_xml(code):
            out.append(f"{code}: Android's strings.xml is not current; run scripts/i18n.py --write")
        if code == "en":
            continue
        words = table(code)
        missing = [x for x in keys if not words.get(x)]
        if missing:
            out.append(f"{code}: {len(missing)} texts without a translation, for example {missing[0]!r}")
        for english, text in words.items():
            if english not in keys:
                out.append(f"{code}: unused text {english!r}")
            elif sorted(PLACE.findall(english)) != sorted(PLACE.findall(text)):
                out.append(f"{code}: other {{places}} in {english!r} -> {text!r}")
            elif text != text.strip() and english == english.strip():
                out.append(f"{code}: space around {text!r}")
    return out


def write(keys: dict[str, set[str]]) -> None:
    for code in (x["code"] for x in languages()):
        if code != "en":
            words = {k: v for k, v in sorted(table(code).items()) if k in keys}
            (TABLES / f"{code}.json").write_text(json.dumps(words, ensure_ascii=False, indent=0) + "\n", encoding="utf-8", newline="\n")
        strings_path(code).parent.mkdir(parents=True, exist_ok=True)
        strings_path(code).write_text(strings_file(code), encoding="utf-8", newline="\n")


def write_android() -> None:
    for code in (x["code"] for x in languages()):
        strings_xml_path(code).parent.mkdir(parents=True, exist_ok=True)
        strings_xml_path(code).write_text(strings_xml(code), encoding="utf-8", newline="\n")


def main(args: list[str]) -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    keys, faults = source_keys()
    if args[:1] == ["--keys"]:
        print(json.dumps(sorted(keys), ensure_ascii=False, indent=0))
        return 0
    if args[:1] == ["--missing"] and len(args) == 2:
        words = table(args[1])
        print(json.dumps([x for x in sorted(keys) if not words.get(x)], ensure_ascii=False, indent=0))
        return 0
    if args[:1] == ["--write"]:
        write(keys)
        write_android()
    elif args[:1] == ["--write-android"]:
        write_android()
    elif args:
        print(__doc__)
        return 2
    problems = check(keys, faults)
    print("\n".join(problems) or f"{len(keys)} texts in {len(languages())} languages: all there")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
