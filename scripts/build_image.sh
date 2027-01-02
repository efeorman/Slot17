#!/usr/bin/env bash
# Build the ready-made Slot17 image: Raspberry Pi OS Lite (64-bit) with Slot17's packages and this
# release on it, SSH on, and a first-start service that finishes the setup from slot17.txt.
#
#     sudo bash scripts/build_image.sh dist/slot17.tar.gz dist/install.sh VERSION OUTDIR
#
# Runs on an x86 Linux machine (GitHub Actions) with qemu-user-static, parted, e2fsprogs, xz-utils and
# curl. The base image comes from raspberrypi.com and is checked against its published SHA-256. Before
# packing, Slot17's own offline checks run inside the image, under ARM emulation.
set -euo pipefail
TARBALL="$(realpath "$1")"; INSTALLER="$(realpath "$2")"; VERSION="$3"; OUT="$(realpath -m "$4")"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BASE_URL="${SLOT17_BASE_IMAGE:-https://downloads.raspberrypi.com/raspios_lite_arm64_latest}"
GROW_MB=1536
work="$(mktemp -d)"; mnt="$work/root"
loop=""
cleanup() {
    set +e
    for m in "$mnt/boot/firmware" "$mnt/dev/pts" "$mnt/dev" "$mnt/proc" "$mnt/sys" "$mnt"; do mountpoint -q "$m" && umount -l "$m"; done
    [ -n "$loop" ] && losetup -d "$loop"
    rm -rf "$work"
}
trap cleanup EXIT
[ "$(id -u)" = 0 ] || { echo "run this with sudo" >&2; exit 1; }

echo "== Fetching Raspberry Pi OS Lite (64-bit)"
real="$(curl -fsSIL -o /dev/null -w '%{url_effective}' "$BASE_URL")"
echo "   $real"
curl -fsSL "$real" -o "$work/os.img.xz"
want="$(curl -fsSL "$real.sha256" | awk '{print $1}')"
got="$(sha256sum "$work/os.img.xz" | awk '{print $1}')"
[ -n "$want" ] && [ "$want" = "$got" ] || { echo "checksum does not match ($got, expected $want)" >&2; exit 1; }
echo "   checksum ok"
BASE_SHA="$got"
xz -d "$work/os.img.xz"
img="$work/os.img"

echo "== Making room for Slot17"
truncate -s "+${GROW_MB}M" "$img"
parted -s "$img" resizepart 2 100%
loop="$(losetup -Pf --show "$img")"
# e2fsck: 0 clean, 1 or 2 errors it corrected. 4 and up are errors left or no check at all, and no image is built on
# that (found in review, 4 December 2026; until then any result went on).
fsck_rc=0
e2fsck -fy "${loop}p2" >/dev/null || fsck_rc=$?
[ "$fsck_rc" -le 2 ] || { echo "the base image's filesystem check failed (e2fsck code $fsck_rc)" >&2; exit 1; }
resize2fs "${loop}p2" >/dev/null
mkdir -p "$mnt"
mount "${loop}p2" "$mnt"
mount "${loop}p1" "$mnt/boot/firmware"
mount -t proc proc "$mnt/proc"; mount -t sysfs sys "$mnt/sys"
mount --bind /dev "$mnt/dev"; mount --bind /dev/pts "$mnt/dev/pts"
cp /etc/resolv.conf "$mnt/etc/resolv.conf.slot17"
mount --bind "$mnt/etc/resolv.conf.slot17" "$mnt/etc/resolv.conf" 2>/dev/null || cp /etc/resolv.conf "$mnt/etc/resolv.conf"

echo "== Installing Slot17's packages (under ARM emulation, a few minutes)"
chroot "$mnt" /usr/bin/env DEBIAN_FRONTEND=noninteractive bash -euo pipefail -c '
apt-get update -qq
apt-get install -y -qq --no-install-recommends python3 python3-numpy python3-scipy python3-cryptography python3-dbus python3-gi pi-bluetooth usbutils airspy libairspy0 librtlsdr0 rtl-sdr file python-is-python3 curl >/dev/null
apt-get clean
# Bluetooth to the app: Raspberry Pi OS Lite lacks these, and until 1.9.4 the image did too, so the first start
# skipped Bluetooth as "no adapter found" (a Raspberry Pi 4, 5 December 2026). pi-bluetooth since 1.9.5: the same
# Pi 4 had Bluetooth only after it was installed by hand.
python3 -c "import dbus, dbus.service, dbus.mainloop.glib; from gi.repository import GLib" \
    || { echo "Bluetooth needs python3-dbus and python3-gi in the image" >&2; exit 1; }
'

echo "== Checking the base image's own first-start parts, which Slot17's first start builds on"
# provision.py does what Raspberry Pi's cloud-init does with Imager's settings, with the same tools, and keeps
# what cloud-init already did. If a newer Raspberry Pi OS changes any of this, stop here rather than ship an
# image whose first start no longer works.
base_has() { [ -e "$mnt$1" ] || { echo "the base image has no $1: its first start changed; check deploy/image/provision.py" >&2; exit 1; }; }
for f in /usr/lib/userconf-pi/userconf /usr/lib/systemd/system/userconfig.service /usr/bin/raspi-config \
         /usr/bin/nmcli /usr/sbin/chpasswd /usr/bin/cloud-init /boot/firmware/user-data /boot/firmware/meta-data; do
    base_has "$f"
done
grep -qE '^pi:x:1000:1000:[^:]*:/home/pi:/usr/sbin/nologin$' "$mnt/etc/passwd" \
    || { echo "uid 1000 isn't Raspberry Pi OS's placeholder user any more; check deploy/image/provision.py" >&2; exit 1; }
grep -qE '^plugins=.*keyfile' "$mnt/etc/NetworkManager/NetworkManager.conf" \
    || { echo "NetworkManager doesn't read keyfiles in this base image" >&2; exit 1; }
[ "$(cat "$mnt/etc/hostname")" = raspberrypi ] || { echo "the base image isn't named raspberrypi" >&2; exit 1; }
grep -q '^do_wifi_country()' "$mnt/usr/bin/raspi-config" || { echo "raspi-config has no do_wifi_country" >&2; exit 1; }
# The login screen's "My IP address is \4" (/etc/issue.d/IP.issue) falls back to the Pi's own name, 127.0.1.1,
# while no network is up; Slot17's line under it says so (people with a screen asked what that meant, 3 Dec 2026).
# agetty reads /etc/issue.d only when /etc/issue exists.
base_has /etc/issue
echo "   ok"

echo "== Adding this release and the first-start setup"
install -d -m 755 "$mnt/opt/slot17"
install -m 644 "$TARBALL" "$mnt/opt/slot17/slot17.tar.gz"
install -m 755 "$INSTALLER" "$mnt/opt/slot17/install.sh"
install -m 755 "$HERE/deploy/image/firstboot.sh" "$mnt/opt/slot17/firstboot.sh"
install -m 755 "$HERE/deploy/image/firstboot_config.py" "$mnt/opt/slot17/firstboot_config.py"
install -m 755 "$HERE/deploy/image/provision.py" "$mnt/opt/slot17/provision.py"
install -m 644 "$HERE/deploy/image/slot17-provision.service" "$mnt/etc/systemd/system/slot17-provision.service"
install -m 644 "$HERE/deploy/image/slot17-firstboot.service" "$mnt/etc/systemd/system/slot17-firstboot.service"
install -D -m 644 "$HERE/deploy/image/slot17-firstboot.tmpfiles" "$mnt/etc/tmpfiles.d/slot17-firstboot.conf"
install -D -m 644 "$HERE/deploy/image/slot17.issue" "$mnt/etc/issue.d/slot17.issue"
echo "$VERSION" > "$mnt/opt/slot17/VERSION"
install -m 644 "$HERE/deploy/image/slot17.txt" "$mnt/boot/firmware/slot17.txt"
chroot "$mnt" systemctl enable slot17-provision.service slot17-firstboot.service ssh >/dev/null 2>&1
[ -L "$mnt/etc/systemd/system/multi-user.target.wants/slot17-provision.service" ] || { echo "slot17-provision.service isn't enabled" >&2; exit 1; }
touch "$mnt/boot/firmware/ssh"   # SSH on from the first start, on top of Imager's own setting

echo "== Slot17's offline checks inside the image (ARM emulation, slow)"
# Emulation runs about ten times slower than a Pi 5. The detector has a real-time deadline (90 % of each
# window) and skips what it can't finish in time, so under emulation the checks that send bursts through
# the live pipeline find nothing, and the update check's 120 s limit runs out. Those few are left out here
# only: the Pi runs the full suite, them included, on its first start, before it opens the receiver
# (no test record yet, so --tests-if-changed runs everything). Every other check runs here.
cat >"$mnt/tmp/slot17-image-checks.py" <<'PY'
import json, subprocess, sys, unittest
REALTIME = (
    "test_own_burst.GeneratedSignal.test_a_real_burst_beside_a_broadband_spike_is_inspected_first_and_matched",
    "test_overlap.OverlappingWindows.test_every_burst_is_recognised_exactly_once_at_its_time",
    "test_overlap.OverlappingWindows.test_the_old_windows_lost_the_burst_on_their_edge",
    "test_update.RealChecks.test_the_real_offline_checks_refuse_a_release_that_breaks_the_detector",
    "test_update.RealChecks.test_every_test_module_loads_in_the_copy_the_updater_tests",
    # 1.7.0's receivers, through their stand-ins at the real sample rate (the v1.7.0 image failed on these three)
    "test_receivers.WholeDetectorOnAnRsp1b.test_bursts_through_the_rsp1b_path_are_recognised",
    "test_rtlsdr.Threads.test_a_stream_and_a_clean_end",
    "test_rtlsdr.WholeDetectorOnAnRtlPair.test_bursts_across_both_halves_are_recognised",
    # 1.9.14: the RTL pair kept apart in the Raspberry Pi 4 mode, and joined on a Pi 5
    "test_rtl_split.WholeDetector.test_bursts_on_both_sticks_are_recognised_without_a_join",
    "test_rtl_split.WholeDetector.test_a_raspberry_pi_5_still_joins",
    # 1.9.17: the bias-T setting through the whole detector
    "test_rtlsdr.BiasT.test_watch_passes_the_setting_on",
    # 1.11.0: support packages' redaction, timed against real-time limits (0.02 and 0.09 s on a PC; limits 0.5 and 2 s)
    "test_support.SupportTests.test_a_long_line_is_quick_and_redacted_as_before",
    "test_support.SupportTests.test_a_journal_is_redacted_line_by_line_and_a_value_on_the_next_line_still_goes",
)
pre = subprocess.run([sys.executable, "-B", "p0/preflight.py", "--offline"], capture_output=True, text=True)
out = pre.stdout
result = json.loads(out[out.index("{"):])
if not result["offline_preflight_pass"]:
    print(out, pre.stderr[-3000:]); sys.exit("offline checks failed: %s" % result["errors"])
sys.path.insert(0, "tests")
def flat(suite):
    for t in suite:
        yield from (flat(t) if isinstance(t, unittest.TestSuite) else [t])
tests = list(flat(unittest.defaultTestLoader.discover("tests")))
kept = unittest.TestSuite(t for t in tests if t.id() not in REALTIME)
left_out = len(tests) - kept.countTestCases()
print(f"{len(tests)} tests, {left_out} left out here (real-time speed; the Pi runs them at first start)")
if left_out != len(REALTIME):
    sys.exit("the list of real-time checks no longer matches the tests: update build_image.sh")
ok = unittest.TextTestRunner(verbosity=1).run(kept).wasSuccessful()
sys.exit(0 if ok else "regression tests failed")
PY
chroot "$mnt" bash -euo pipefail -c '
d="$(mktemp -d)"; tar -xzf /opt/slot17/slot17.tar.gz -C "$d"
cd "$d/slot17" && python3 -B /tmp/slot17-image-checks.py >"$d/checks.log" 2>&1 || {
    grep -E "^(FAIL|ERROR):|^Traceback|Error|^Ran [0-9]|failed|no longer matches" -A 4 "$d/checks.log" | head -120
    exit 1; }
grep -E "left out here|^Ran [0-9]+ tests" "$d/checks.log"; rm -rf "$d"
'
rm -f "$mnt/tmp/slot17-image-checks.py"

echo "== The first start's early stage, run in throwaway copies of this image (ARM emulation)"
bash "$HERE/scripts/check_image_first_start.sh" "$mnt" "$mnt/boot/firmware"

echo "== Packing"
umount -l "$mnt/etc/resolv.conf" 2>/dev/null || true
rm -f "$mnt/etc/resolv.conf.slot17"
for m in "$mnt/boot/firmware" "$mnt/dev/pts" "$mnt/dev" "$mnt/proc" "$mnt/sys" "$mnt"; do umount -l "$m"; done
losetup -d "$loop"; loop=""
mkdir -p "$OUT"
name="slot17-$VERSION-raspios-lite-arm64.img"
mv "$img" "$OUT/$name"
# Raspberry Pi Imager checks the unpacked image too (scripts/imager_manifest.py puts these in its repository file).
extract_size="$(stat -c %s "$OUT/$name")"
extract_sha="$(sha256sum "$OUT/$name" | awk '{print $1}')"
xz -T0 -6 "$OUT/$name"
(cd "$OUT" && sha256sum "$name.xz" > "$name.xz.sha256")
# What it was made from, so an image can be made again the same way (the base URL moves to each new
# Raspberry Pi OS release).
{
    echo "slot17 $VERSION"
    echo "slot17 commit $(git -C "$HERE" rev-parse HEAD 2>/dev/null || echo unknown)"
    echo "tarball sha256 $(sha256sum "$TARBALL" | awk '{print $1}')"
    echo "base image $real"
    echo "base image sha256 $BASE_SHA"
    echo "image extract size $extract_size"
    echo "image extract sha256 $extract_sha"
} > "$OUT/$name.xz.made-from.txt"
ls -l "$OUT"
