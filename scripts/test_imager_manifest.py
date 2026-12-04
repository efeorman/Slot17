"""scripts/imager_manifest.py: Raspberry Pi Imager's repository file for a release's image, made only from an image
whose files agree, and in Imager's own format."""
import hashlib
import importlib.util
import json
import lzma
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("imager_manifest", ROOT / "scripts" / "imager_manifest.py")
im = importlib.util.module_from_spec(spec)
spec.loader.exec_module(im)
SCHEMA = ROOT / "scripts" / "imager" / "os-list-schema.json"
NAME = "slot17-v9.9.9-raspios-lite-arm64.img.xz"
URL = f"https://github.com/efeorman/Slot17/releases/download/v9.9.9/{NAME}"


class Manifest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.out = Path(self.tmp.name)
        raw = b"\0" * 4096 + b"slot17 image" + b"\xff" * 4096
        self.image = self.out / NAME
        self.image.write_bytes(lzma.compress(raw, format=lzma.FORMAT_XZ))
        self.raw_sha = hashlib.sha256(raw).hexdigest()
        self.raw_size = len(raw)
        sha = hashlib.sha256(self.image.read_bytes()).hexdigest()
        (self.out / (NAME + ".sha256")).write_text(f"{sha}  {NAME}\n")
        (self.out / (NAME + ".made-from.txt")).write_text(
            "slot17 v9.9.9\nslot17 commit abc\ntarball sha256 00\nbase image https://x\nbase image sha256 11\n"
            f"image extract size {self.raw_size}\nimage extract sha256 {self.raw_sha}\n")

    def tearDown(self):
        self.tmp.cleanup()

    def test_the_entry_describes_this_image_exactly(self):
        m = im.build(self.image, URL, "2026-12-03")
        e = m["os_list"][0]
        self.assertEqual(e["name"], "Slot17 9.9.9")
        self.assertEqual(e["url"], URL)
        self.assertEqual((e["extract_size"], e["extract_sha256"]), (self.raw_size, self.raw_sha))
        self.assertEqual(e["image_download_size"], self.image.stat().st_size)
        self.assertEqual(e["image_download_sha256"], hashlib.sha256(self.image.read_bytes()).hexdigest())
        self.assertEqual(e["init_format"], "cloudinit-rpi", "Imager offers its settings, applied by cloud-init")
        self.assertEqual(e["devices"], ["pi5-64bit"])
        self.assertEqual(m["imager"]["devices"][0]["name"], "Raspberry Pi 5")

    def test_imagers_own_schema_accepts_it(self):
        try:
            import jsonschema
        except ImportError:
            self.skipTest("jsonschema isn't installed")
        jsonschema.validate(im.build(self.image, URL, "2026-12-03"), json.loads(SCHEMA.read_text(encoding="utf-8")))

    def test_imager_accepts_the_address(self):
        # Imager 2.0.12, ImageWriter::isValidRepoUrl: http(s), and the path ends in .json or .rpi-imager-manifest.
        pattern = r"https?://[^ \t\r\n?#]+\.(json|rpi-imager-manifest)([?#][^ \t\r\n]*)?"
        for url in ("https://github.com/efeorman/Slot17/releases/latest/download/slot17.rpi-imager-manifest",
                    "https://slot17.cloud/imager.json"):
            self.assertRegex(url, "^" + pattern + "$")
        self.assertEqual(im.NAME, "slot17.rpi-imager-manifest")

    def test_files_that_disagree_make_nothing(self):
        (self.out / (NAME + ".sha256")).write_text("0" * 64 + f"  {NAME}\n")
        with self.assertRaises(SystemExit):
            im.build(self.image, URL)

    def test_an_image_without_its_unpacked_size_makes_nothing(self):
        p = self.out / (NAME + ".made-from.txt")
        p.write_text("slot17 v9.9.9\n")
        with self.assertRaises(SystemExit):
            im.build(self.image, URL)

    def test_a_missing_image_makes_nothing(self):
        self.image.unlink()
        with self.assertRaises(SystemExit):
            im.build(self.image, URL)

    def test_the_address_must_name_this_image(self):
        with self.assertRaises(SystemExit):
            im.build(self.image, URL.replace(NAME, "other.img.xz"))

    def test_validate_catches_what_imager_would_trip_on(self):
        good = im.build(self.image, URL, "2026-12-03")
        for change in ({"extract_sha256": "abc"}, {"image_download_size": "12"}, {"url": "http://x/y.img.xz"},
                       {"init_format": "firstrun"}, {"release_date": "3 Dec"}, {"devices": []},
                       {"devices": ["pi4-64bit"]}, {"extract_size": 1}):
            with self.subTest(change=change):
                bad = json.loads(json.dumps(good))
                bad["os_list"][0].update(change)
                with self.assertRaises(ValueError):
                    im.validate(bad)

    def test_written_through_a_temporary_file(self):
        out = self.out / "slot17.rpi-imager-manifest"
        self.assertEqual(im.main(["--image", str(self.image), "--url", URL, "--out", str(out), "--date", "2026-12-03"]), 0)
        self.assertEqual(im.main(["--validate", str(out)]), 0)
        self.assertFalse((self.out / "slot17.rpi-imager-manifest.tmp").exists())


if __name__ == "__main__":
    unittest.main()
