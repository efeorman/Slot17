#!/usr/bin/env bash
# The image's early first-start stage (deploy/image/provision.py), run for real inside throwaway copies of the
# finished image, under ARM emulation: Raspberry Pi OS's own userconf, chpasswd, raspi-config and NetworkManager's
# own keyfile reader, not stand-ins. build_image.sh runs this before packing; a failure stops the build, so no
# image is published whose first start this didn't pass.
#
#     sudo bash scripts/check_image_first_start.sh ROOTFS BOOT
#
# ROOTFS is the image's mounted root file system, BOOT its boot partition. Neither is changed: each case runs in
# an overlay of ROOTFS (changes go to a scratch folder) with a copy of BOOT's cmdline.txt, in its own mount and
# hostname namespaces (so setting the name doesn't rename the build machine), with a minimal /dev.
#
# What it can't show: the real start's ordering (systemd isn't running in a chroot), Wi-Fi actually joining a
# network, and the Pi's hardware. Those need a Raspberry Pi.
set -euo pipefail
ROOT="$(realpath "$1")"; BOOT="$(realpath "$2")"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
work="$(mktemp -d)"
mounts=()
cleanup() {
    set +e
    for ((i=${#mounts[@]}-1; i>=0; i--)); do umount -l "${mounts[$i]}" 2>/dev/null; done
    rm -rf "$work"
}
trap cleanup EXIT
fail() { echo "FIRST-START CHECK FAILED: $*" >&2; exit 1; }

# A writable copy of the image in $R, with slot17.txt from $1.
fresh() {
    local text="$1" d="$work/$2" n
    mkdir -p "$d/upper" "$d/work" "$d/root"
    mount -t overlay overlay -o "lowerdir=$ROOT,upperdir=$d/upper,workdir=$d/work" "$d/root"; mounts+=("$d/root")
    R="$d/root"
    mount -t proc proc "$R/proc"; mounts+=("$R/proc")
    mount -t tmpfs -o mode=755,size=4m devtmp "$R/dev"; mounts+=("$R/dev")
    for n in "null 1 3" "zero 1 5" "random 1 8" "urandom 1 9"; do
        set -- $n; mknod -m 666 "$R/dev/$1" c "$2" "$3"
    done
    mount -t tmpfs -o mode=755,size=4m runtmp "$R/run"; mounts+=("$R/run")
    mkdir -p "$R/boot/firmware" "$R/run/NetworkManager/system-connections"
    # raspi-config finds the boot partition by its config.txt, so both, as on a card.
    cp "$BOOT/cmdline.txt" "$BOOT/config.txt" "$R/boot/firmware/"
    printf '%s' "$text" > "$R/boot/firmware/slot17.txt"
}
in_image() { unshare --uts --mount chroot "$R" "$@"; }
provision() { in_image /usr/bin/python3 -I /opt/slot17/provision.py; }
log() { cat "$R/boot/firmware/slot17-setup.log" 2>/dev/null || true; }

# NetworkManager's own reader and writer (nmcli --offline, 1.44 and later): the profile goes in on standard input,
# NetworkManager reads it as it would at boot and writes it out again. Prints "SSID-bytes-hex PSK".
nm_reads() {
    in_image nmcli --offline connection modify connection.autoconnect yes < "$1" > "$work/nm-out" \
        || fail "NetworkManager couldn't read $(basename "$1")"
    python3 - "$HERE/deploy/image" "$work/nm-out" <<'PY'
import sys
sys.path.insert(0, sys.argv[1])
import provision
sections = provision.read_keyfile(open(sys.argv[2], encoding="utf-8", errors="surrogateescape").read())
print(provision.ssid_from_keyfile(sections["wifi"]["ssid"]).hex(), sections["wifi-security"]["psk"])
PY
}

WIFI_NAME='Café;Wi-Fi \ test'
WIFI_PW=' pass word with \ and "quotes" '
HOTSPOT_PW='hunter2hunter2'
USER_PW='correct horse 9'
KEY='ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl test@example'

echo "-- 1. A card nobody customised (balenaEtcher, or Imager with a downloaded file): everything from slot17.txt"
fresh "username=tester
password=\"$USER_PW\"
ssh_key=$KEY
hostname=slot17test
country=NL
wifi_name=\"$WIFI_NAME\"
wifi_password=\"$WIFI_PW\"
hotspot_name=iPhone van Test
hotspot_password=$HOTSPOT_PW
bluetooth=yes
" one
provision || { log; fail "provision.py stopped"; }
IFS=: read -r name _ uid gid _ home shell < <(in_image getent passwd 1000)
[ "$uid:$name:$home:$shell" = "1000:tester:/home/tester:/bin/bash" ] || fail "uid 1000 is $name:$home:$shell"
[ "$(in_image getent group 1000 | cut -d: -f1)" = tester ] || fail "group 1000 wasn't renamed"
[ -d "$R/home/tester" ] && [ "$(stat -c %u "$R/home/tester")" = 1000 ] || fail "no home folder of tester's own"
case "$(in_image getent shadow tester | cut -d: -f2)" in '$'*) ;; *) fail "tester has no password" ;; esac
grep -qxF "$KEY" "$R/home/tester/.ssh/authorized_keys" || fail "the SSH key wasn't added"
# sshd reads the file with the account's own rights, so it must be the account's (uid 1000), not root's.
[ "$(stat -c '%u %a' "$R/home/tester/.ssh/authorized_keys")" = "1000 600" ] || fail "authorized_keys isn't the account's own, 0600"
[ "$(stat -c '%u %a' "$R/home/tester/.ssh")" = "1000 700" ] || fail ".ssh isn't the account's own, 0700"
[ "$(stat -c '%a %u' "$R/home/tester/.ssh/authorized_keys")" = "600 1000" ] || fail "authorized_keys mode or owner"
[ "$(readlink "$R/etc/systemd/system/userconfig.service")" = /dev/null ] || fail "the screen dialog wasn't masked"
[ "$(cat "$R/etc/hostname")" = slot17test ] || fail "hostname is $(cat "$R/etc/hostname")"
grep -qE '^127\.0\.1\.1\s+slot17test$' "$R/etc/hosts" || fail "/etc/hosts has no 127.0.1.1 slot17test"
grep -q 'cfg80211.ieee80211_regdom=NL' "$R/boot/firmware/cmdline.txt" || fail "the Wi-Fi country isn't in cmdline.txt"
for f in slot17-wifi slot17-hotspot; do
    p="$R/etc/NetworkManager/system-connections/$f.nmconnection"
    [ "$(stat -c '%a %u' "$p")" = "600 0" ] || fail "$f: mode or owner"
done
want_wifi="$(printf '%s' "$WIFI_NAME" | od -An -tx1 | tr -d ' \n') $WIFI_PW"
got_wifi="$(nm_reads "$R/etc/NetworkManager/system-connections/slot17-wifi.nmconnection")"
[ "$got_wifi" = "$want_wifi" ] || fail "NetworkManager reads the home Wi-Fi as [$got_wifi], not [$want_wifi]"
want_hot="$(printf '%s' 'iPhone van Test' | od -An -tx1 | tr -d ' \n') $HOTSPOT_PW"
[ "$(nm_reads "$R/etc/NetworkManager/system-connections/slot17-hotspot.nmconnection")" = "$want_hot" ] || fail "hotspot"
for secret in "$USER_PW" "$WIFI_PW" "$HOTSPOT_PW"; do
    if grep -qF -- "$secret" "$R/boot/firmware/slot17.txt"; then fail "a password is still in slot17.txt"; fi
    if grep -qF -- "$secret" "$R/boot/firmware/slot17-setup.log"; then fail "a password is in slot17-setup.log"; fi
done
grep -q 'Account: created "tester"' "$R/boot/firmware/slot17-setup.log" || { log; fail "the log doesn't say so"; }
before="$(sha256sum "$R/boot/firmware/slot17-setup.log" "$R/etc/NetworkManager/system-connections/"*)"
provision || fail "the second start's provision.py stopped"
[ "$(sha256sum "$R/boot/firmware/slot17-setup.log" "$R/etc/NetworkManager/system-connections/"*)" = "$before" ] || \
    { log; fail "the second start changed something or wrote to the log"; }
echo "   ok: account, SSH key, name, country and both networks; NetworkManager reads them back exactly"

echo "-- 2. Raspberry Pi Imager made the account and the Wi-Fi (as cloud-init does): nothing of theirs changes"
fresh "username=other
password=otherpass1
hostname=slot17
wifi_name=HomeNet
wifi_password=homepass123
hotspot_name=Phone
hotspot_password=phonepass1
" two
in_image /usr/lib/userconf-pi/userconf imgr >/dev/null 2>&1 || fail "userconf (as cloud-init runs it)"
printf 'imgr:imagerpass1\n' | in_image chpasswd
echo imgrpi > "$R/etc/hostname"
printf '[connection]\nid=netplan-wlan0-HomeNet\ntype=wifi\n[wifi]\nssid=HomeNet\n[wifi-security]\nkey-mgmt=wpa-psk\npsk=homepass123\n' \
    > "$R/run/NetworkManager/system-connections/netplan-wlan0-HomeNet.nmconnection"
shadow_before="$(in_image getent shadow imgr)"
provision || { log; fail "provision.py stopped"; }
[ "$(in_image getent shadow imgr)" = "$shadow_before" ] || fail "Imager's account was changed"
if in_image getent passwd other >/dev/null; then fail "a second account was made"; fi
if [ -e "$R/etc/NetworkManager/system-connections/slot17-wifi.nmconnection" ]; then fail "HomeNet was saved twice"; fi
[ -e "$R/etc/NetworkManager/system-connections/slot17-hotspot.nmconnection" ] || fail "the hotspot wasn't saved"
[ "$(cat "$R/etc/hostname")" = imgrpi ] || fail "Imager's name was changed"
grep -q '"imgr" already exists' "$R/boot/firmware/slot17-setup.log" || { log; fail "the log doesn't say why"; }
if grep -qF otherpass1 "$R/boot/firmware/slot17.txt"; then fail "the unused password stayed on the card"; fi
echo "   ok: Imager's account, password, name and Wi-Fi kept; only the hotspot added"

echo "-- 3. A power cut in the middle of the rename: picked up at the next start"
fresh "username=tester
password=$USER_PW
" three
mkdir -p "$R/var/lib/slot17"
echo '{"account": {"name": "tester", "state": "started"}}' > "$R/var/lib/slot17/provision.json"
in_image usermod -l tester pi                              # the first of userconf's four steps, then the cut
provision || { log; fail "provision.py stopped"; }
IFS=: read -r name _ _ _ _ home shell < <(in_image getent passwd 1000)
[ "$name:$home:$shell" = "tester:/home/tester:/bin/bash" ] || fail "after the cut, uid 1000 is $name:$home:$shell"
[ "$(in_image getent group 1000 | cut -d: -f1)" = tester ] || fail "after the cut, the group wasn't renamed"
case "$(in_image getent shadow tester | cut -d: -f2)" in '$'*) ;; *) fail "after the cut, no password" ;; esac
echo "   ok"

echo "-- 4. Nothing in slot17.txt for the account: Raspberry Pi OS's own dialog is left to ask, and the log says so"
fresh "hostname=slot17
" four
provision || { log; fail "provision.py stopped"; }
if [ -L "$R/etc/systemd/system/userconfig.service" ]; then fail "the dialog was masked with no account made"; fi
grep -q 'no user account is set up yet' "$R/boot/firmware/slot17-setup.log" || { log; fail "no hint in the log"; }
echo "   ok"

echo "-- 5. The shipped slot17.txt reads without a problem"
cp "$BOOT/slot17.txt" "$R/boot/firmware/slot17.txt"
in_image /usr/bin/python3 -I /opt/slot17/provision.py --check || fail "the shipped slot17.txt has a problem"
echo "first-start checks passed"
