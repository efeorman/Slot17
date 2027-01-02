"""The recording switch: whether this computer saves recordings and measurements. Small on purpose: the display
publisher reads it every few seconds and needs nothing else of recording.py."""
import json
import os
from pathlib import Path

# The recording switch (1.14.0). Off unless someone turns it on: the recordings and per-window measurements were for
# developing Slot17, and cost processor time and about 1 GB an hour on the card (0.8 on a Pi 5, 1 January 2027; 1.9 with
# the power maps of until 1.13.4). Off still writes what the phone is told from events.jsonl and what a fault report
# needs, a few lines a minute. The events thread looks at it every ten seconds or so, without touching the receiver:
#     python3 p0/recording.py on | off | status
SETTINGS = Path(os.environ.get("SLOT17_RECORDING_SETTINGS", Path.home() / ".config" / "slot17-recording.json"))
FOLLOWS_S = 10              # a running detector looks about this often (recording.SPACE_CHECK_S)


def wanted(path=None):
    """Whether this computer is set to record. No file, or one that can't be read, means no."""
    try:
        data = json.loads(Path(path or SETTINGS).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return False
    return isinstance(data, dict) and data.get("recording") is True


def _sync_folder(folder):
    """So that the change is still there when the car cuts the power right after it."""
    if os.name != "posix" or not Path(folder).is_dir():
        return
    fd = os.open(folder, os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def set_wanted(on, path=None):
    path = Path(path or SETTINGS)
    if not on:                              # no file means off, and removing one works on a full disk too
        path.unlink(missing_ok=True)
        _sync_folder(path.parent)
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_name(f"{path.name}.{os.getpid()}.tmp")
    try:
        with temp.open("w", encoding="utf-8") as fh:
            json.dump({"recording": True}, fh)
            fh.flush()
            os.fsync(fh.fileno())
        os.replace(temp, path)
    finally:
        temp.unlink(missing_ok=True)
    _sync_folder(path.parent)


def main(argv=None):
    import argparse
    ap = argparse.ArgumentParser(description="Turn saving recordings and measurements on this computer on or off.")
    ap.add_argument("what", choices=("on", "off", "status"), nargs="?", default="status")
    what = ap.parse_args(argv).what
    if what != "status":
        if os.environ.get("SUDO_USER") and os.geteuid() == 0:
            raise SystemExit("Run this without sudo: the setting belongs to the user the detector runs as.")
        try:
            set_wanted(what == "on")
        except OSError as exc:
            if (not wanted()) if what == "on" else SETTINGS.exists():     # an unreadable file isn't a proven "off"
                raise SystemExit(f"Not changed: {exc}") from exc
            print(f"Changed, but a power cut right now could undo it ({exc}).")
    on = wanted()
    print("Recording is " + ("on: every candidate, the measurements and short radio samples are saved in captures/."
                             if on else "off: only matches, idle radios, sightings and faults are written down."))
    if what != "status":
        print(f"A running detector follows in about {FOLLOWS_S} seconds; it doesn't have to restart.")


if __name__ == "__main__":
    main()
