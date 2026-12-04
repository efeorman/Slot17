"""The setup page on slot17.cloud (website/src/lib/slot17txt.ts) against the Pi's own reading of slot17.txt
(deploy/image/firstboot_config.py): a file the page makes is read back exactly and has no problem there; what the
page refuses, the Pi would refuse too; its password hash is SHA-512 crypt as glibc makes it. Runs the
page's own code in Node (23.6 or later runs TypeScript as it is). Skipped where website/ or Node isn't there (the
public repository has no website/)."""
import importlib.util
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LIB = ROOT / "website" / "src" / "lib" / "slot17txt.ts"
spec = importlib.util.spec_from_file_location("firstboot_config", ROOT / "deploy" / "image" / "firstboot_config.py")
fc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fc)


def node_args():
    node = shutil.which("node")
    if not node or not LIB.exists():
        return None
    try:
        version = subprocess.run([node, "--version"], capture_output=True, text=True, timeout=20).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return None
    m = re.match(r"v(\d+)\.(\d+)", version)
    if not m:
        return None
    v = (int(m.group(1)), int(m.group(2)))
    if v >= (23, 6):
        return [node]
    if v >= (22, 6):
        return [node, "--experimental-strip-types"]
    return None


NODE = node_args()
DRIVER = r"""
const m = await import(process.argv[2]);
const jobs = JSON.parse(await new Promise((ok) => { let s = ""; process.stdin.on("data", (d) => s += d); process.stdin.on("end", () => ok(s)); }));
const out = [];
for (const job of jobs) {
  if (job.kind === "file") {
    const s = { ...m.EMPTY, ...job.settings };
    out.push({ problems: await m.problems(s), text: await m.makeFile(s, job.hash ?? "", "test") });
  } else if (job.kind === "crypt") {
    out.push(await m.sha512crypt(job.password, job.salt));
  } else if (job.kind === "code") {
    out.push(await m.pairingCode(job.code));
  } else if (job.kind === "format") {
    out.push(await m.formatCode(Uint8Array.from(job.hex.match(/../g), (h) => parseInt(h, 16))));
  } else if (job.kind === "newcode") {
    out.push(await m.newPairingCode());
  } else if (job.kind === "check") {
    out.push({ wpa: m.wpaOk(job.value), username: m.usernameOk(job.value), hostname: m.hostnameOk(job.value),
               server: m.serverOk(job.value), ssh: m.sshKeyOk(job.value) });
  } else if (job.kind === "salt") {
    out.push(m.newSalt());
  }
}
process.stdout.write(JSON.stringify(out));
"""


@unittest.skipUnless(NODE, "needs website/ and Node 22.6 or later")
class SetupPage(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.driver = Path(cls.tmp.name) / "driver.mjs"
        cls.driver.write_text(DRIVER, encoding="utf-8")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def page(self, jobs):
        done = subprocess.run([*NODE, str(self.driver), LIB.as_uri()], input=json.dumps(jobs), capture_output=True,
                              text=True, encoding="utf-8", timeout=120)
        self.assertEqual(done.returncode, 0, done.stderr[-2000:])
        return json.loads(done.stdout)

    def test_a_full_file_is_read_back_exactly_and_has_no_problem(self):
        h = "$6$saltstring$svn8UoSVapNtMuq1ukKS4tPQd8iKwSMHWjl/O817G3uBnIFNjnQJuesI68u4OTLiBFdcbYEdFCoEOfaS35inz1"
        settings = {"method": "file", "username": "efe", "password": "correct horse 9", "password2": "correct horse 9",
                    "hostname": "Slot17", "country": "nl", "wifiName": ' Café "thuis" ; # ', "wifiPassword": ' p@ss "word" \\ ',
                    "sshKey": "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl a@b\n\n"
                              "ssh-rsa\tAAAAB3NzaC1yc2EAAAADAQABAAABAQALMFV6n8TpDjNYfaLH7BE2W4Clyu8UOV6DqM3yFzxhhqvQ9Ro/ZImu0/gdQmeMsdb7IEVqj7TZ/iNIbZK33AEmS3CVut8EKU5zmL3iByxRdpvA5QovVHmew+gNMld8ocbrEDVaf6TJ7hM4XYKnzPEWO2CFqs/0GT5jiK3S9xxBZouw1fofRGmOs9j9IkdskbbbACVKb5S53gMoTXKXvOEGK1B1mr/kCS5TeJ3C5wwxVnugxeoPNFl+o8jtEjdcgabL8BU6X4SpzvMYPWKHrNH2G0Bliq/U+R5DaI2y1/whRmuQtdr/JEluk7jdAidMcZa74AUqT3SZvuMILVJ3nMHm  c@d",
                    "connection": "hosted", "server": " https://k7f2q.slot17.cloud ", "carKey": "K" * 43,
                    "hotspotName": "iPhone van Efe", "hotspotPassword": "hunter2hunter2", "bluetoothName": "My car",
                    "receiver": "rsp1b", "sdrplayLicence": True}
        [made] = self.page([{"kind": "file", "settings": settings, "hash": h}])
        self.assertEqual(made["problems"], {})
        got = fc.parse(made["text"])
        self.assertEqual(got, {
            "username": "efe", "password": h, "hostname": "slot17", "country": "NL",
            "ssh_key": "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl a@b\n"
                       "ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQALMFV6n8TpDjNYfaLH7BE2W4Clyu8UOV6DqM3yFzxhhqvQ9Ro/ZImu0/gdQmeMsdb7IEVqj7TZ/iNIbZK33AEmS3CVut8EKU5zmL3iByxRdpvA5QovVHmew+gNMld8ocbrEDVaf6TJ7hM4XYKnzPEWO2CFqs/0GT5jiK3S9xxBZouw1fofRGmOs9j9IkdskbbbACVKb5S53gMoTXKXvOEGK1B1mr/kCS5TeJ3C5wwxVnugxeoPNFl+o8jtEjdcgabL8BU6X4SpzvMYPWKHrNH2G0Bliq/U+R5DaI2y1/whRmuQtdr/JEluk7jdAidMcZa74AUqT3SZvuMILVJ3nMHm c@d",
            "wifi_name": ' Café "thuis" ; # ', "wifi_password": ' p@ss "word" \\ ',
            "hotspot_name": "iPhone van Efe", "hotspot_password": "hunter2hunter2",
            "server": "https://k7f2q.slot17.cloud", "car_key": "K" * 43, "bluetooth": "yes", "bluetooth_name": "My car",
            "receiver": "rsp1b", "sdrplay_licence": "accepted"})
        self.assertEqual(fc.problems(got), [])
        self.assertNotIn("correct horse 9", made["text"], "the Linux password goes in as a hash only")
        self.assertNotIn("\r", made["text"])

    def test_with_imager_only_what_imager_cant_set_goes_in(self):
        settings = {"method": "imager", "username": "ignored", "password": "ignored1", "wifiName": "Home",
                    "wifiPassword": "homepass1", "connection": "bluetooth"}
        import sys as _sys
        _sys.path.insert(0, str(ROOT / "p0"))
        import bluetooth_frames
        code = bluetooth_frames.make_code()
        settings["bluetoothCode"] = code.lower().replace("-", " ")
        [made] = self.page([{"kind": "file", "settings": settings}])
        self.assertEqual(made["problems"], {})
        got = fc.parse(made["text"])
        self.assertEqual(got, {"bluetooth_code": code, "bluetooth": "yes", "bluetooth_name": "Slot17"})
        self.assertEqual(fc.problems(got), [])

    def test_what_the_page_refuses_the_car_computer_refuses(self):
        values = [" lead", "short", "x" * 63, "x" * 64, "ab" * 32, "pässword1", "tab\there", "Efe", "efe", "e" * 33,
                  "root", "-bad", "slot17", "a" * 64, "https://x.slot17.cloud", "203.0.113.5:5732", "http://x/y",
                  "ssh-ed25519 AAAA", "ssh-dss AAAA x", "ssh-ed25519 AA@A x",
                  # The review of 4 December 2026: system names, the port's range, keys cut off or of another type.
                  "sudo", "audio", "users", "pi", "x.example:0", "x.example:65536", "http://x.example:65535/",
                  "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl",
                  "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9",
                  "ssh-rsa AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl x",
                  "ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQALMFV6n8TpDjNYfaLH7BE2W4Clyu8UOV6DqM3yFzxhhqvQ9Ro/ZImu0/gdQmeMsdb7IEVqj7TZ/iNIbZK33AEmS3CVut8EKU5zmL3iByxRdpvA5QovVHmew+gNMld8ocbrEDVaf6TJ7hM4XYKnzPEWO2CFqs/0GT5jiK3S9xxBZouw1fofRGmOs9j9IkdskbbbACVKb5S53gMoTXKXvOEGK1B1mr/kCS5TeJ3C5wwxVnugxeoPNFl+o8jtEjdcgabL8BU6X4SpzvMYPWKHrNH2G0Bliq/U+R5DaI2y1/whRmuQtdr/JEluk7jdAidMcZa74AUqT3SZvuMILVJ3nMHm c@d", "ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQALMFV6n8TpDjNYfaLH7BE2W4Clyu8UOV6DqM3yFzxhhqvQ9Ro/ZImu0/gdQmeMsdb7IEVqj7TZ/iNIbZK33AEmS3CVut8EKU5zmL3iByxRdpvA5QovVHmew+gNMld8ocbrEDVaf6TJ7hM4XYKnzPEWO2CFqs/0GT5jiK3S9xxBZouw1fofRGmOs9j9IkdskbbbACVKb5S53gMoTXKXvOEGK1B1mr/kCS5TeJ3C5wwxVnugxeoPNFl+o8jtEjdcgabL8BU6X4SpzvMYPWKHrNH2G0Bliq/U+R5DaI2y1/whRmuQtdr/JEluk7jdAidMcZa74AUqT3SZvuMILVJ3nMHm=="]
        answers = self.page([{"kind": "check", "value": v} for v in values])
        for v, a in zip(values, answers):
            with self.subTest(value=v):
                self.assertEqual(a["wpa"], fc.problem("wifi_password", v) is None)
                self.assertEqual(a["username"], fc.problem("username", v) is None)
                self.assertEqual(a["hostname"], fc.problem("hostname", v) is None)
                self.assertEqual(a["server"], fc.problem("server", v) is None)
                self.assertEqual(a["ssh"], fc.problem("ssh_key", v) is None)

    def test_passwords_of_8_to_100_characters(self):
        # Characters as Python counts them (code points): four emoji are four, though JavaScript's length says 8.
        PASSWORDS = ("x" * 7, "x" * 8, "x" * 100, "x" * 101, "🚗" * 4, "🚗" * 8, "🚗" * 100)
        jobs = [{"kind": "file", "settings": {"method": "file", "username": "efe", "password": pw, "password2": pw,
                                              "country": "NL", "connection": "bluetooth"}}
                for pw in PASSWORDS]
        got = [made["problems"].get("password") for made in self.page(jobs)]
        self.assertEqual(got, ["passwordLength", None, None, "passwordLength", "passwordLength", None, None])
        for pw, problem in zip(PASSWORDS, got):
            self.assertEqual(fc.problem("password", pw) is None, problem is None)

    def test_pairing_codes_as_the_car_computer_reads_them(self):
        sys.path.insert(0, str(ROOT / "p0"))
        import bluetooth_frames
        codes = [bluetooth_frames.make_code() for _ in range(20)]
        bad = [c[:-1] + ("0" if c[-1] != "0" else "1") for c in codes[:10]] + ["ABCD", "", "bluetooth_code=" + "U" * 27]
        jobs = [{"kind": "code", "code": c.lower()} for c in codes] + [{"kind": "code", "code": c} for c in bad]
        got = self.page(jobs)
        self.assertEqual(got[:20], codes)
        self.assertEqual(got[20:], [None] * len(bad))
        for c in codes:
            self.assertTrue(fc.bluetooth_code_ok(c))
        for c in bad:
            self.assertFalse(fc.bluetooth_code_ok(c))

    def test_a_code_the_page_makes_is_the_one_the_pi_makes_from_the_same_bytes(self):
        # The page makes the pairing code itself since 1.9.1: the same text as format_code, and so as the apps
        # (shared/parity/ble-frames.json, which their tests check too), for any 16 bytes, the edges included.
        sys.path.insert(0, str(ROOT / "p0"))
        import bluetooth_frames
        raws = [bytes(16), b"\xff" * 16, bytes(range(16)), bytes(range(16, 0, -1))] + [os.urandom(16) for _ in range(40)]
        got = self.page([{"kind": "format", "hex": r.hex()} for r in raws])
        self.assertEqual(got, [bluetooth_frames.format_code(r) for r in raws])
        parity = json.loads((ROOT / "shared" / "parity" / "ble-frames.json").read_text(encoding="utf-8"))
        made = self.page([{"kind": "format", "hex": c["bytes"]} for c in parity["pairing_codes"]])
        self.assertEqual(made, [c["code"] for c in parity["pairing_codes"]])

    def test_new_codes_are_random_and_taken_by_the_pi_and_the_file(self):
        sys.path.insert(0, str(ROOT / "p0"))
        import bluetooth_frames
        codes = self.page([{"kind": "newcode"}] * 30)
        self.assertEqual(len(set(codes)), 30)
        for c in codes:
            self.assertRegex(c, r"^[0-9A-HJKMNP-TV-Z]{4}(-[0-9A-HJKMNP-TV-Z]{4}){5}-[0-9A-HJKMNP-TV-Z]{3}$")
            self.assertEqual(bluetooth_frames.format_code(bluetooth_frames.code_bytes(c)), c)
            self.assertTrue(fc.bluetooth_code_ok(c))
        # Over 30 codes, each of the 128 bits takes both values: nothing fixed (a chance of 1 in 4 million to fail).
        every = (1 << 128) - 1
        ones = zeros = 0
        for value in (int.from_bytes(bluetooth_frames.code_bytes(c), "big") for c in codes):
            ones |= value
            zeros |= ~value & every
        self.assertEqual((ones, zeros), (every, every))
        # A made code goes into the file as it is, and the Pi reads it back.
        done = self.page([{"kind": "file", "settings": {"connection": "bluetooth", "bluetoothCode": codes[0], "codeMade": True}}])[0]
        self.assertEqual(done["problems"], {})
        self.assertIn(f"\nbluetooth_code={codes[0]}\n", done["text"])
        self.assertEqual(fc.parse(done["text"]).get("bluetooth_code"), codes[0])
        self.assertEqual(fc.problems(fc.parse(done["text"])), [])

    def test_the_password_hash_is_glibcs_sha512_crypt(self):
        # Made with OpenSSL 3.5.5 (openssl passwd -6); the first is the example in Ulrich Drepper's specification.
        vectors = [
            ("Hello world!", "saltstring",
             "$6$saltstring$svn8UoSVapNtMuq1ukKS4tPQd8iKwSMHWjl/O817G3uBnIFNjnQJuesI68u4OTLiBFdcbYEdFCoEOfaS35inz1"),
            ("Hello world!", "saltstringsaltstring",
             "$6$saltstringsaltst$e.3mR68CqZEpesEX1HlFZT6sEanSOjM/b5UoDyDo00a8syek2cJldMjrbtKP86.FJvzluVR7nc3DNzelAwTxj."),
            ("x" * 100, "longsalt",
             "$6$longsalt$WmkbvfXE10UwkO1OCsVMaekfajp33K4qmUMgXoLWkDQR.vHHhsyjQcRZO1Rm/gGCy01nKlRwVID28zlEBZ8Xq/"),
            ('pässwörd 🚗 "x"', "Ab./9zYx",
             "$6$Ab./9zYx$d5RtrFGYI6JQMfZDfQGvxis/C5AUI0uXRrB3ih5er/F8TugzMJU4DOXY3oy0u.V1QXY1II.viQmc4QY7aZyje0"),
        ]
        got = self.page([{"kind": "crypt", "password": p, "salt": s} for p, s, _ in vectors])
        self.assertEqual(got, [want for _, _, want in vectors])
        for h in got:
            self.assertTrue(fc.is_password_hash(h))

    def test_salts_are_random_and_of_the_right_alphabet(self):
        salts = self.page([{"kind": "salt"}] * 20)
        self.assertEqual(len(set(salts)), 20)
        for s in salts:
            self.assertRegex(s, r"^[./0-9A-Za-z]{16}$")


if __name__ == "__main__":
    unittest.main()
