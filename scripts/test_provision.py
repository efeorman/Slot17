"""deploy/image/provision.py: the account, the Wi-Fi networks, the name and the Wi-Fi country from slot17.txt, in a
scratch copy of the image's own files (the placeholder user, NetworkManager's state, cmdline.txt, as in Raspberry
Pi OS Lite 64-bit of 2026-10-06), with Raspberry Pi OS's commands stood in for. scripts/check_image_first_start.sh
runs the real commands inside the built image."""
import importlib.util
import json
import os
import re
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parents[1] / "deploy" / "image"
sys.path.insert(0, str(HERE))
spec = importlib.util.spec_from_file_location("provision", HERE / "provision.py")
pv = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pv)
fc = pv.fc

PASSWD = """root:x:0:0:root:/root:/bin/bash
daemon:x:1:1:daemon:/usr/sbin:/usr/sbin/nologin
pi:x:1000:1000::/home/pi:/usr/sbin/nologin
"""
SHADOW = "root:*:20732:0:99999:7:::\npi:!:20732:0:99999:7:::\n"
GROUP = "root:x:0:\nsudo:x:27:pi\npi:x:1000:\n"
CMDLINE = "console=serial0,115200 console=tty1 root=PARTUUID=27b94958-02 rootfstype=ext4 fsck.repair=yes rootwait resize\n"
KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl test@example"


class FakePi:
    """A scratch root with the image's files and the commands provision.py runs, which change those files as the
    real ones do."""

    def __init__(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.calls: list[tuple[list[str], str | None]] = []
        self.fail: set[str] = set()
        self.silent: set[str] = set()                     # commands that say yes and do nothing
        for name, text in (("etc/passwd", PASSWD), ("etc/shadow", SHADOW), ("etc/group", GROUP),
                           ("etc/hostname", "raspberrypi\n"), ("etc/hosts", "127.0.0.1\tlocalhost\n\n127.0.1.1\t\traspberrypi\n"),
                           ("etc/subuid", "pi:100000:65536\n"), ("etc/subgid", "pi:100000:65536\n"),
                           ("boot/firmware/cmdline.txt", CMDLINE),
                           ("var/lib/NetworkManager/NetworkManager.state", "[main]\nWirelessEnabled=false\n"),
                           ("var/lib/systemd/rfkill/platform-1001100000.mmc:wlan", "1\n")):
            self.write(name, text)
        (self.root / "home/pi").mkdir(parents=True)
        self.system = pv.System(self.root, run=self.run, have=lambda cmd: True)

    def write(self, name, text):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def read(self, name):
        path = self.root / name
        return path.read_text(encoding="utf-8") if path.exists() else ""

    def edit(self, name, fn):
        self.write(name, fn(self.read(name)))

    def run(self, args, stdin):
        self.calls.append((args, stdin))
        if args[0] in self.fail:
            return 1
        if args[0] in self.silent:
            return 0
        if args[0] == "/usr/lib/userconf-pi/userconf":
            self.userconf(args[1])
        elif args[0] == "chpasswd":
            name, pw = stdin.rstrip("\n").split(":", 1)
            hashed = pw if "-e" in args else "$y$j9T$fakesalt$" + "x" * 43
            self.edit("etc/shadow", lambda t: re.sub(rf"(?m)^{name}:[^:]*:", f"{name}:{hashed}:", t))
        elif args[:2] == ["systemctl", "mask"]:
            self.write("etc/systemd/system/userconfig.service", "-> /dev/null")
        elif args[:2] == ["systemctl", "-q"]:
            return 3                                   # NetworkManager isn't running yet
        elif args[:3] == ["raspi-config", "nonint", "do_wifi_country"]:
            if not re.fullmatch(r"[A-Z]{2}", args[3]) or args[3] == "XX":
                return 1
            self.edit("boot/firmware/cmdline.txt", lambda t: t.rstrip("\n") + f" cfg80211.ieee80211_regdom={args[3]}\n")
            self.edit("var/lib/NetworkManager/NetworkManager.state", lambda t: t.replace("=false", "=true"))
        elif args[0] == "usermod" and args[1] == "-m":
            home, name = args[3], args[4]
            old = [ln for ln in self.read("etc/passwd").splitlines() if ln.startswith(name + ":")][0].split(":")[5]
            (self.root / old.lstrip("/")).rename(self.root / home.lstrip("/"))
            self.edit("etc/passwd", lambda t: t.replace(f":{old}:", f":{home}:"))
        elif args[0] == "groupmod":
            self.edit("etc/group", lambda t: re.sub(rf"(?m)^{args[3]}:", f"{args[2]}:", t))
        return 0

    def userconf(self, new, steps=4):
        """Raspberry Pi's userconf: rename uid 1000, move its home, rename its group, then the login shell."""
        passwd = self.read("etc/passwd")
        old = [ln for ln in passwd.splitlines() if ln.split(":")[2] == "1000"][0].split(":")[0]
        if old != new:
            self.edit("etc/passwd", lambda t: re.sub(rf"(?m)^{old}:", f"{new}:", t))
            self.edit("etc/shadow", lambda t: re.sub(rf"(?m)^{old}:", f"{new}:", t))
            if steps >= 2:
                (self.root / f"home/{old}").rename(self.root / f"home/{new}")
                self.edit("etc/passwd", lambda t: t.replace(f":/home/{old}:", f":/home/{new}:"))
            if steps >= 3:
                self.edit("etc/group", lambda t: re.sub(rf"(?m)^{old}:", f"{new}:", t).replace(f":{old}\n", f":{new}\n"))
                for f in ("etc/subuid", "etc/subgid"):
                    self.edit(f, lambda t: re.sub(rf"(?m)^{old}:", f"{new}:", t))
        if steps >= 4:
            self.edit("etc/passwd", lambda t: re.sub(rf"(?m)^({new}:.*):/usr/sbin/nologin$", r"\1:/bin/bash", t))

    def provision(self, text=None):
        if text is not None:
            self.write("boot/firmware/slot17.txt", text)
        return pv.run(self.system)

    def first(self):
        return pv.first_user(self.system)

    def log(self):
        return self.read("boot/firmware/slot17-setup.log")

    def commands(self):
        return [c[0][0] for c in self.calls]

    def close(self):
        self.tmp.cleanup()


class Case(unittest.TestCase):
    def setUp(self):
        self.pi = FakePi()

    def tearDown(self):
        self.pi.close()


class Account(Case):
    def test_a_card_nobody_customised_gets_its_account_from_slot17_txt(self):
        rc = self.pi.provision(f'username=efe\npassword="correct horse 9"\nssh_key={KEY}\n')
        self.assertEqual(rc, 0, self.pi.log())
        user = self.pi.first()
        self.assertEqual((user["name"], user["home"], user["shell"], user["placeholder"]), ("efe", "/home/efe", "/bin/bash", False))
        self.assertIn("efe:x:1000:", self.pi.read("etc/group"))
        self.assertIn("efe:100000:65536", self.pi.read("etc/subuid"))
        self.assertTrue(self.pi.read("etc/shadow").startswith("root:*") and "efe:$y$" in self.pi.read("etc/shadow"))
        self.assertIn(KEY, self.pi.read("home/efe/.ssh/authorized_keys"))
        self.assertTrue((self.pi.root / "etc/systemd/system/userconfig.service").exists(), "the screen dialog is masked")
        self.assertNotIn("correct horse 9", self.pi.read("boot/firmware/slot17.txt"))
        self.assertNotIn("correct horse 9", self.pi.log())
        self.assertIn('Account: created "efe"', self.pi.log())

    def test_the_password_goes_in_on_stdin_never_on_a_command_line(self):
        self.pi.provision("username=efe\npassword=hunter2hunter2\n")
        for args, stdin in self.pi.calls:
            self.assertFalse(any("hunter2" in a for a in args), args)
        self.assertIn((["chpasswd"], "efe:hunter2hunter2\n"), self.pi.calls)

    def test_a_hash_from_the_setup_page_is_set_as_a_hash(self):
        h = "$6$saltstring$svn8UoSVapNtMuq1ukKS4tPQd8iKwSMHWjl/O817G3uBnIFNjnQJuesI68u4OTLiBFdcbYEdFCoEOfaS35inz1"
        self.assertEqual(self.pi.provision(f"username=efe\npassword={h}\n"), 0, self.pi.log())
        self.assertIn((["chpasswd", "-e"], f"efe:{h}\n"), self.pi.calls)
        self.assertIn(f"efe:{h}:", self.pi.read("etc/shadow"))

    def test_an_account_imager_made_is_never_changed(self):
        self.pi.userconf("imgr")
        self.pi.edit("etc/shadow", lambda t: t.replace("imgr:!:", "imgr:$5$imager$hash:"))
        shadow = self.pi.read("etc/shadow")
        rc = self.pi.provision("username=other\npassword=otherpass1\n")
        self.assertEqual(rc, 0)
        self.assertEqual(self.pi.read("etc/shadow"), shadow)
        self.assertNotIn("userconf", " ".join(self.pi.commands()))
        self.assertNotIn("chpasswd", self.pi.commands())
        self.assertIn('"imgr" already exists', self.pi.log())
        self.assertNotIn("otherpass1", self.pi.read("boot/firmware/slot17.txt"), "the unused password leaves the card too")

    def test_imager_user_named_pi_is_a_real_account_not_the_placeholder(self):
        self.pi.userconf("pi")
        self.pi.edit("etc/shadow", lambda t: t.replace("pi:!:", "pi:$5$x$y:"))
        self.assertFalse(self.pi.first()["placeholder"])
        self.pi.provision("username=other\npassword=otherpass1\n")
        self.assertNotIn("chpasswd", self.pi.commands())

    def test_the_account_is_made_once_and_never_again_from_the_card(self):
        self.pi.provision("username=efe\npassword=hunter2hunter2\n")
        self.pi.calls.clear()
        self.assertEqual(self.pi.provision("username=efe\npassword=newpassword1\nssh_key=" + KEY + "\n"), 0)
        self.assertEqual(self.pi.calls, [])
        self.assertIn("is ignored", self.pi.log())
        self.assertFalse((self.pi.root / "home/efe/.ssh").exists(), "a key added to the card later isn't taken")

    def test_userconf_txt_on_the_card_is_left_to_raspberry_pi_os(self):
        self.pi.write("boot/firmware/userconf.txt", "efe:$6$x$y\n")
        self.pi.provision("username=other\npassword=otherpass1\n")
        self.assertNotIn("chpasswd", self.pi.commands())
        self.assertIn("userconf.txt", self.pi.log())
        # Kept until Raspberry Pi OS has made the account: if userconf.txt is empty or wrong, the next start can
        # still use it (review, 4 December 2026).
        self.assertIn("otherpass1", self.pi.read("boot/firmware/slot17.txt"))
        (self.pi.root / "boot/firmware/userconf.txt").unlink()      # Raspberry Pi OS found it unusable
        self.assertEqual(self.pi.provision(), 0, self.pi.log())
        self.assertEqual(self.pi.first()["name"], "other")

    def test_a_userconf_txt_raspberry_pi_os_would_refuse_doesnt_stop_the_account(self):
        # Refused, Raspberry Pi OS asks on the console, and the install waits behind that (review, 4 December 2026).
        for seed in ("", "\n", "Efe:$6$x$y\n", "efe:\n", "root:$6$x$y\n"):
            with self.subTest(seed=seed):
                pi = FakePi()
                try:
                    pi.write("boot/firmware/userconf.txt", seed)
                    self.assertEqual(pi.provision("username=efe\npassword=hunter2hunter2\n"), 0, pi.log())
                    self.assertEqual(pi.first()["name"], "efe")
                    self.assertTrue((pi.root / "etc/systemd/system/userconfig.service").exists(), "no console dialog")
                    self.assertIn("can't be used", pi.log())
                finally:
                    pi.close()

    def test_a_dialog_that_couldnt_be_switched_off_is_explained(self):
        self.pi.fail.add("systemctl")
        self.assertEqual(self.pi.provision("username=efe\npassword=hunter2hunter2\n"), 0, self.pi.log())
        self.assertEqual(self.pi.first()["name"], "efe")
        self.assertIn("cut the power and plug it back in", self.pi.log())

    def test_a_username_that_is_a_group_on_the_card_makes_no_account(self):
        self.pi.edit("etc/group", lambda t: t + "carusers:x:1500:\n")
        self.assertEqual(self.pi.provision("username=carusers\npassword=hunter2hunter2\n"), 1)
        self.assertTrue(self.pi.first()["placeholder"], "nothing renamed halfway")
        self.assertIn("system's own groups", self.pi.log())

    def test_without_its_shadow_entry_uid_1000_counts_as_someones_account(self):
        self.pi.edit("etc/shadow", lambda t: "\n".join(ln for ln in t.splitlines() if not ln.startswith("pi:")) + "\n")
        self.assertFalse(self.pi.first()["placeholder"])
        self.pi.provision("username=efe\npassword=hunter2hunter2\n")
        self.assertNotIn("chpasswd", self.pi.commands())

    def test_an_interrupted_account_that_got_a_password_meanwhile_isnt_touched(self):
        self.pi.write("var/lib/slot17/provision.json", json.dumps({"account": {"state": "started", "name": "efe", "from": "pi"}}))
        self.pi.userconf("efe")
        self.pi.edit("etc/shadow", lambda t: t.replace("efe:!:", "efe:$y$j9T$set$byhand:"))
        shadow = self.pi.read("etc/shadow")
        self.assertEqual(self.pi.provision("username=efe\npassword=hunter2hunter2\n"), 0)
        self.assertEqual(self.pi.read("etc/shadow"), shadow)
        self.assertNotIn("chpasswd", self.pi.commands())

    def test_imagers_settings_on_the_card_without_an_account_are_named_in_the_log(self):
        self.pi.write("boot/firmware/user-data", "#cloud-config\n")
        self.pi.provision("hostname=slot17\n")
        self.assertIn("user-data", self.pi.log())

    def test_imagers_older_first_start_script_is_left_alone(self):
        self.pi.edit("boot/firmware/cmdline.txt", lambda t: t.rstrip() + " systemd.run=/boot/firstrun.sh\n")
        self.pi.provision("username=other\npassword=otherpass1\n")
        self.assertNotIn("chpasswd", self.pi.commands())

    def test_no_account_given_leaves_the_screen_dialog_and_says_so(self):
        self.assertEqual(self.pi.provision("hostname=slot17\n"), 0)
        self.assertTrue(self.pi.first()["placeholder"])
        self.assertFalse((self.pi.root / "etc/systemd/system/userconfig.service").exists())
        self.assertIn("no user account is set up yet", self.pi.log())

    def test_bad_values_make_no_account(self):
        cut_hash = "$6$saltstring$" + "x" * 43            # SHA-512's digest is 86 characters, not 43
        for text, word in (("username=Efe\npassword=hunter2hunter2\n", "username"),
                           ("username=root\npassword=hunter2hunter2\n", "username"),
                           ("username=daemon\npassword=hunter2hunter2\n", "system's own"),
                           ("username=audio\npassword=hunter2hunter2\n", "system's own"),
                           ("username=efe\npassword=short\n", "8 to 100"),
                           ("username=efe\npassword=" + "x" * 101 + "\n", "8 to 100"),
                           ("username=efe\npassword=$1$md5$weak\n", "hash"),
                           (f"username=efe\npassword={cut_hash}\n", "hash"),
                           ("username=efe\npassword=hunter2hunter2\nssh_key=not a key\n", "SSH key"),
                           ("username=efe\npassword=hunter2hunter2\nssh_key=ssh-ed25519 AAAA\n", "SSH key"),
                           ("username=efe\npassword=hunter2hunter2\nssh_key=ssh-rsa " + KEY.split()[1] + "\n", "SSH key"),
                           ("username=efe\npassword=hunter2hunter2\nssh_key=" + KEY.replace(" ", "\t", 1) + "\n", "control")):
            with self.subTest(text=text):
                pi = FakePi()
                try:
                    self.assertEqual(pi.provision(text), 1)
                    self.assertTrue(pi.first()["placeholder"], "nothing changed")
                    self.assertIn(word, pi.log())
                    self.assertNotIn("chpasswd", pi.commands())
                    self.assertNotIn("hunter2hunter2", pi.log())
                finally:
                    pi.close()

    def test_a_power_cut_halfway_through_the_rename_is_finished_at_the_next_start(self):
        self.pi.write("var/lib/slot17/provision.json", json.dumps({"account": {"state": "started", "name": "efe", "from": "pi"}}))
        self.pi.userconf("efe", steps=1)              # renamed, then the power went
        self.assertEqual(self.pi.provision("username=efe\npassword=hunter2hunter2\n"), 0, self.pi.log())
        user = self.pi.first()
        self.assertEqual((user["name"], user["home"], user["shell"]), ("efe", "/home/efe", "/bin/bash"))
        self.assertIn("efe:x:1000:", self.pi.read("etc/group"))
        self.assertIn("efe:100000", self.pi.read("etc/subgid"))
        self.assertIn("efe:$y$", self.pi.read("etc/shadow"))

    def test_a_power_cut_after_the_shell_before_the_password_is_finished_too(self):
        self.pi.write("var/lib/slot17/provision.json", json.dumps({"account": {"state": "started", "name": "efe", "from": "pi"}}))
        self.pi.userconf("efe")                        # all four steps; the password wasn't set yet
        self.assertFalse(self.pi.first()["placeholder"], "a bash shell: looks like someone's account")
        self.assertEqual(self.pi.provision("username=efe\npassword=hunter2hunter2\n"), 0)
        self.assertIn("efe:$y$", self.pi.read("etc/shadow"))

    def test_a_failed_userconf_is_tried_again_and_keeps_the_password_on_the_card(self):
        self.pi.fail.add("/usr/lib/userconf-pi/userconf")
        self.assertEqual(self.pi.provision("username=efe\npassword=hunter2hunter2\n"), 1)
        self.assertIn("hunter2hunter2", self.pi.read("boot/firmware/slot17.txt"))
        self.pi.fail.clear()
        self.assertEqual(self.pi.provision(), 0)
        self.assertEqual(self.pi.first()["name"], "efe")


class WiFi(Case):
    conn = "etc/NetworkManager/system-connections"

    def saved(self, name):
        return pv.read_keyfile(self.pi.read(f"{self.conn}/{name}.nmconnection"))

    def test_home_wifi_and_hotspot_are_saved_before_networkmanager_starts(self):
        rc = self.pi.provision('country=NL\nwifi_name=Home\nwifi_password="pass word "\nhotspot_name=iPhone van Efe\nhotspot_password=hunter2hunter2\n')
        self.assertEqual(rc, 0, self.pi.log())
        home, hot = self.saved("slot17-wifi"), self.saved("slot17-hotspot")
        self.assertEqual((home["wifi"]["ssid"], home["wifi-security"]["psk"], home["connection"]["autoconnect-priority"]),
                         ("Home", "pass word ", "5"))
        self.assertEqual((hot["wifi"]["ssid"], hot["wifi-security"]["psk"], hot["connection"]["autoconnect-priority"]),
                         ("iPhone van Efe", "hunter2hunter2", "10"))
        self.assertEqual(hot["connection"]["id"], "slot17-hotspot", "the id setup.sh's hotspot.sh uses")
        if os.name != "nt":
            self.assertEqual((self.pi.root / self.conn / "slot17-wifi.nmconnection").stat().st_mode & 0o777, 0o600)
        text = self.pi.read("boot/firmware/slot17.txt")
        self.assertNotIn("pass word", text)
        self.assertNotIn("hunter2hunter2", text)
        self.assertIn("wifi_name=Home", text, "the names stay")
        self.assertNotIn("hunter2hunter2", self.pi.log())
        self.assertIn("cfg80211.ieee80211_regdom=NL", self.pi.read("boot/firmware/cmdline.txt"))

    def test_names_with_any_character_are_written_so_networkmanager_reads_them_exactly(self):
        for ssid in ("Café", "a;b", "back\\slash", " lead", "trail ", "12345", "🚗 car", "x" * 32, "#hash", "[x]=y"):
            with self.subTest(ssid=ssid):
                written = pv.ssid_for_keyfile(ssid.encode())
                self.assertEqual(pv.ssid_from_keyfile(pv.gkeyfile_unescape(written)), ssid.encode())
                self.assertNotIn("\n", written)
        self.assertEqual(pv.ssid_for_keyfile(b"Home Net"), "Home Net")
        self.assertEqual(pv.ssid_for_keyfile("Café".encode()), "67;97;102;195;169;")

    def test_networkmanagers_own_ways_of_writing_a_name_are_read(self):
        # nm-keyfile.c ssid_writer: printable ASCII as text with ';' escaped (then GKeyFile doubles the backslash),
        # anything else as a list of byte values.
        self.assertEqual(pv.ssid_from_keyfile(pv.gkeyfile_unescape("a\\\\;b")), b"a;b")
        self.assertEqual(pv.ssid_from_keyfile("72;105;"), b"Hi")
        self.assertEqual(pv.ssid_from_keyfile("12"), b"12")

    def test_passwords_with_spaces_and_backslashes_survive(self):
        for pw in (" lead", "trail ", "a\\b", "a\\sb", "  two  ", 'quo"te', "#;=[]"):
            with self.subTest(pw=pw):
                self.assertEqual(pv.gkeyfile_unescape(pv.psk_for_keyfile(pw)), pw)

    def test_a_network_imager_saved_with_the_same_password_isnt_saved_twice(self):
        self.pi.write("run/NetworkManager/system-connections/netplan-wlan0-Home.nmconnection",
                      "[connection]\nid=netplan-wlan0-Home\n[wifi]\nssid=Home\n[wifi-security]\npsk=homepass123\n")
        self.assertEqual(self.pi.provision("wifi_name=Home\nwifi_password=homepass123\n"), 0)
        self.assertFalse((self.pi.root / self.conn / "slot17-wifi.nmconnection").exists())
        self.assertIn("not saved twice", self.pi.log())
        self.assertNotIn("homepass123", self.pi.read("boot/firmware/slot17.txt"))

    def test_imagers_raw_key_counts_as_the_same_password(self):
        import hashlib
        raw = hashlib.pbkdf2_hmac("sha1", b"homepass123", b"Home", 4096, 32).hex()
        self.pi.write(f"{self.conn}/preconfigured.nmconnection", f"[connection]\nid=preconfigured\n[wifi]\nssid=Home\n[wifi-security]\npsk={raw}\n")
        self.pi.provision("wifi_name=Home\nwifi_password=homepass123\n")
        self.assertFalse((self.pi.root / self.conn / "slot17-wifi.nmconnection").exists())

    def test_another_password_for_the_same_network_is_saved_and_tried_first(self):
        self.pi.write(f"{self.conn}/preconfigured.nmconnection", "[connection]\nid=preconfigured\n[wifi]\nssid=Home\n[wifi-security]\npsk=oldpass123\n")
        self.pi.provision("wifi_name=Home\nwifi_password=newpass123\n")
        self.assertEqual(self.saved("slot17-wifi")["wifi-security"]["psk"], "newpass123")
        self.assertIn("another password", self.pi.log())

    def test_correcting_to_imagers_password_removes_slot17s_wrong_entry(self):
        self.pi.write(f"{self.conn}/preconfigured.nmconnection", "[connection]\nid=preconfigured\n[wifi]\nssid=Home\n[wifi-security]\npsk=rightpass1\n")
        self.pi.provision("wifi_name=Home\nwifi_password=typopass1\n")
        self.assertTrue((self.pi.root / self.conn / "slot17-wifi.nmconnection").exists())
        self.pi.provision("wifi_name=Home\nwifi_password=rightpass1\n")
        self.assertFalse((self.pi.root / self.conn / "slot17-wifi.nmconnection").exists(), "the wrong one is no longer tried first")
        self.assertIn("earlier entry", self.pi.log())

    def test_a_network_name_too_long_saves_nothing(self):
        self.assertEqual(self.pi.provision("wifi_name=" + "é" * 17 + "\nwifi_password=homepass123\n"), 1)
        self.assertFalse((self.pi.root / self.conn / "slot17-wifi.nmconnection").exists())
        self.assertIn("32 bytes", self.pi.log())
        self.assertIn("homepass123", self.pi.read("boot/firmware/slot17.txt"), "kept, to fix and start again")

    def test_a_country_imager_set_still_gets_wifi_switched_on_for_a_saved_network(self):
        # Imager's own switching-on comes in cloud-init's last stage, after the install (review, 4 December 2026).
        self.pi.edit("boot/firmware/cmdline.txt", lambda t: t.rstrip() + " cfg80211.ieee80211_regdom=NL\n")
        self.pi.provision("hotspot_name=Phone\nhotspot_password=phonepass1\n")
        self.assertIn("WirelessEnabled=true", self.pi.read("var/lib/NetworkManager/NetworkManager.state"))
        self.assertIn(["rfkill", "unblock", "wifi"], [c[0] for c in self.pi.calls])
        self.assertNotIn("worldwide", self.pi.log())

    def test_the_same_network_as_wifi_and_hotspot_is_saved_once(self):
        self.pi.provision("wifi_name=Phone\nwifi_password=phonepass1\nhotspot_name=Phone\nhotspot_password=phonepass1\n")
        self.assertFalse((self.pi.root / self.conn / "slot17-wifi.nmconnection").exists())
        self.assertEqual(self.saved("slot17-hotspot")["wifi-security"]["psk"], "phonepass1")
        self.assertNotIn("phonepass1", self.pi.read("boot/firmware/slot17.txt"))

    def test_a_wrong_password_is_corrected_by_writing_it_on_the_card_again(self):
        self.pi.provision("wifi_name=Home\nwifi_password=wrongpass1\n")
        self.pi.provision("wifi_name=Home\nwifi_password=rightpass1\n")
        self.assertEqual(self.saved("slot17-wifi")["wifi-security"]["psk"], "rightpass1")

    def test_quiet_at_later_starts(self):
        self.pi.provision("username=efe\npassword=hunter2hunter2\nwifi_name=Home\nwifi_password=homepass123\n"
                          "country=NL\nhostname=slot17\n")
        log = self.pi.log()
        self.pi.calls.clear()
        self.assertEqual(self.pi.provision(), 0)
        self.assertEqual(self.pi.log(), log, "nothing to do, nothing written")
        self.assertEqual(self.pi.calls, [])

    def test_without_a_country_wifi_is_switched_on_under_the_worldwide_rules(self):
        self.pi.provision("hotspot_name=Phone\nhotspot_password=phonepass1\n")
        self.assertIn("WirelessEnabled=true", self.pi.read("var/lib/NetworkManager/NetworkManager.state"))
        if os.name != "nt":                 # a ":" in a file name is a Windows data stream
            self.assertEqual(self.pi.read("var/lib/systemd/rfkill/platform-1001100000.mmc:wlan").strip(), "0")
        self.assertIn(["rfkill", "unblock", "wifi"], [c[0] for c in self.pi.calls])
        self.assertIn("worldwide", self.pi.log())

    def test_bad_wifi_values_save_nothing_and_say_why(self):
        for text, word in (("wifi_name=Home\nwifi_password=short\n", "8 to 63"),
                           ("wifi_name=Home\nwifi_password=" + "x" * 64 + "\n", "8 to 63"),
                           ("wifi_name=Home\nwifi_password=pässword1\n", "US keyboard"),
                           ("wifi_name=Home\n", "has no wifi_password")):
            with self.subTest(text=text):
                pi = FakePi()
                try:
                    self.assertEqual(pi.provision(text), 1)
                    self.assertFalse((pi.root / self.conn / "slot17-wifi.nmconnection").exists())
                    self.assertIn(word, pi.log())
                finally:
                    pi.close()

    def test_a_raw_64_hex_key_is_accepted(self):
        raw = "ab" * 32
        self.assertEqual(self.pi.provision(f"wifi_name=Home\nwifi_password={raw}\n"), 0)
        self.assertEqual(self.saved("slot17-wifi")["wifi-security"]["psk"], raw)


class NameAndCountry(Case):
    def test_the_name_is_set_when_nobody_else_set_one(self):
        self.assertEqual(self.pi.provision("hostname=Slot17\n"), 0)
        self.assertEqual(self.pi.read("etc/hostname"), "slot17\n")
        self.assertIn("127.0.1.1\t\tslot17", self.pi.read("etc/hosts"))
        self.assertNotIn("raspberrypi", self.pi.read("etc/hosts"))
        self.assertIn(["hostname", "slot17"], [c[0] for c in self.pi.calls])

    def test_imagers_name_is_kept(self):
        self.pi.write("etc/hostname", "mycar\n")
        self.pi.provision("hostname=slot17\n")
        self.assertEqual(self.pi.read("etc/hostname"), "mycar\n")
        self.assertIn("already mycar", self.pi.log())

    def test_a_name_slot17_set_can_be_changed_on_the_card_later(self):
        self.pi.provision("hostname=slot17\n")
        self.pi.provision("hostname=car2\n")
        self.assertEqual(self.pi.read("etc/hostname"), "car2\n")

    def test_a_bad_name_or_country_changes_nothing(self):
        self.assertEqual(self.pi.provision("hostname=-bad-\ncountry=Netherlands\n"), 1)
        self.assertEqual(self.pi.read("etc/hostname"), "raspberrypi\n")
        self.assertNotIn("regdom", self.pi.read("boot/firmware/cmdline.txt"))

    def test_a_country_imager_set_is_kept(self):
        self.pi.edit("boot/firmware/cmdline.txt", lambda t: t.rstrip() + " cfg80211.ieee80211_regdom=GB\n")
        self.pi.provision("country=NL\n")
        self.assertNotIn("do_wifi_country", str(self.pi.calls))
        self.assertIn("already GB", self.pi.log())

    def test_a_country_raspberry_pi_os_says_it_set_but_didnt_is_reported(self):
        # As in a chroot without /boot/firmware/config.txt: raspi-config's sed fails, its exit code is still 0.
        self.pi.silent.add("raspi-config")
        self.assertEqual(self.pi.provision("country=NL\n"), 1)
        self.assertIn("NL couldn't be saved", self.pi.log())
        self.assertNotIn("Wi-Fi country: NL.", self.pi.log())
        self.pi.silent.clear()
        self.assertEqual(self.pi.provision("country=NL\n"), 0, self.pi.log())
        self.assertIn("cfg80211.ieee80211_regdom=NL", self.pi.read("boot/firmware/cmdline.txt"))

    def test_a_country_raspberry_pi_os_refuses_is_reported(self):
        self.assertEqual(self.pi.provision("country=XX\n"), 1)
        self.assertIn("refused XX", self.pi.log())


class Robustness(Case):
    def test_no_slot17_txt_does_nothing_quietly(self):
        self.assertEqual(pv.run(self.pi.system), 0)
        self.assertEqual(self.pi.calls, [])
        self.assertEqual(self.pi.log(), "")

    def test_the_shipped_template_needs_nothing_but_names_the_car_computer(self):
        template = (HERE / "slot17.txt").read_text(encoding="utf-8")
        self.assertEqual(self.pi.provision(template), 0, self.pi.log())
        self.assertEqual(self.pi.read("etc/hostname"), "slot17\n")
        self.assertIn("no user account is set up yet", self.pi.log())

    def test_one_failing_step_doesnt_stop_the_others(self):
        self.pi.fail.add("/usr/lib/userconf-pi/userconf")
        self.assertEqual(self.pi.provision("username=efe\npassword=hunter2hunter2\nwifi_name=Home\nwifi_password=homepass123\n"), 1)
        self.assertTrue((self.pi.root / "etc/NetworkManager/system-connections/slot17-wifi.nmconnection").exists())
        text = self.pi.read("boot/firmware/slot17.txt")
        self.assertNotIn("homepass123", text, "the saved Wi-Fi password leaves the card")
        self.assertIn("hunter2hunter2", text, "the account's doesn't, until the account is made")

    def test_check_mode_changes_nothing(self):
        self.pi.write("boot/firmware/slot17.txt", "username=Bad Name\nwifi_name=Home\n")
        self.assertEqual(pv.run(self.pi.system, check_only=True), 1)
        self.assertEqual(self.pi.calls, [])
        self.assertEqual(self.pi.read("etc/hostname"), "raspberrypi\n")


def nmcli_offline():
    """NetworkManager's own command line, if it can read a profile from standard input (1.44 and later)."""
    import shutil
    import subprocess
    if not shutil.which("nmcli"):
        return False
    try:
        version = subprocess.run(["nmcli", "--version"], capture_output=True, text=True, timeout=10).stdout
    except (OSError, subprocess.SubprocessError):
        return False
    m = re.search(r"(\d+)\.(\d+)", version)
    return bool(m) and (int(m.group(1)), int(m.group(2))) >= (1, 44)


@unittest.skipUnless(nmcli_offline(), "needs NetworkManager's nmcli 1.44 or later (CI: Debian trixie's, as in the image)")
class NetworkManagerReads(unittest.TestCase):
    """The profiles go through NetworkManager's real reader and writer (nmcli --offline): what it reads is what
    slot17.txt said, and what it writes back, provision.py reads the same (as it does Imager's and the person's)."""

    CASES = [("Home", "homepass123"), ("Café;Wi-Fi \\ test", " pass word with \\ and \"quotes\" "),
             ("🚗 car", "x" * 63), (" lead", "#;=[]{}"), ("trail ", "  two  "), ("12345", "ab" * 32),
             ("[x]=y", "back\\slash\\s"), ("x" * 32, "12345678")]

    def round_trip(self, ssid, psk):
        import subprocess
        text = pv.keyfile("slot17-wifi", ssid.encode(), psk, 5, "home Wi-Fi")
        done = subprocess.run(["nmcli", "--offline", "connection", "modify", "connection.autoconnect", "yes"],
                              input=text.encode(), capture_output=True, timeout=30)
        self.assertEqual(done.returncode, 0, done.stderr.decode(errors="replace"))
        return pv.read_keyfile(done.stdout.decode("utf-8", errors="surrogateescape"))

    def test_every_name_and_password_comes_back_exactly(self):
        for ssid, psk in self.CASES:
            with self.subTest(ssid=ssid, psk=psk):
                back = self.round_trip(ssid, psk)
                self.assertEqual(pv.ssid_from_keyfile(back["wifi"]["ssid"]), ssid.encode())
                self.assertEqual(back["wifi-security"]["psk"], psk)
                self.assertEqual(back["connection"]["id"], "slot17-wifi")
                self.assertEqual(back["connection"]["autoconnect-priority"], "5")


class Units(unittest.TestCase):
    """The order at boot, read from the unit files: after cloud-init (Imager's settings), before NetworkManager
    and the account dialog; the install after both."""

    def unit(self, name):
        out = {}
        for line in (HERE / name).read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.startswith("#"):
                k, v = line.split("=", 1)
                out.setdefault(k, []).extend(v.split())
        return out

    def test_provision_runs_after_cloud_init_and_before_the_network_and_the_dialog(self):
        u = self.unit("slot17-provision.service")
        self.assertTrue({"cloud-init-local.service", "cloud-init-network.service"} <= set(u["After"]))
        self.assertTrue({"NetworkManager.service", "userconfig.service", "avahi-daemon.service",
                         "slot17-firstboot.service"} <= set(u["Before"]))
        self.assertNotIn("DefaultDependencies", u, "after sysinit.target, where both cloud-init stages have finished")
        self.assertEqual(u["Type"], ["oneshot"])
        self.assertNotIn("Restart", u)
        self.assertIn("-I", u["ExecStart"])

    def test_the_install_waits_for_the_account_and_the_network(self):
        u = self.unit("slot17-firstboot.service")
        self.assertTrue({"slot17-provision.service", "userconfig.service", "cloud-config.service",
                         "network-online.target", "bluetooth.service"} <= set(u["After"]))

    def test_no_sleep_anywhere(self):
        for name in ("slot17-provision.service", "slot17-firstboot.service", "firstboot.sh", "provision.py"):
            self.assertNotRegex((HERE / name).read_text(encoding="utf-8"), r"\bsleep\b|time\.sleep", name)

    def test_the_login_screen_line_is_plain_text_that_fits(self):
        # agetty reads /etc/issue.d/*.issue under "My IP address is \4 \6" and turns a backslash into an escape.
        raw = (HERE / "slot17.issue").read_bytes()
        self.assertNotIn(b"\\", raw)
        self.assertNotIn(b"\r", raw)
        text = raw.decode("ascii")
        self.assertIn("127.0.1.1", text)
        self.assertIn("/boot/firmware/slot17-setup.log", text)
        for line in text.splitlines():
            self.assertLessEqual(len(line), 80, line)
        build = (HERE.parents[1] / "scripts" / "build_image.sh").read_text(encoding="utf-8")
        self.assertIn('"$mnt/etc/issue.d/slot17.issue"', build)


if __name__ == "__main__":
    unittest.main()
