#!/usr/bin/env bash
# Slot17 image, first start, the install: set the Pi up with what the person wrote in slot17.txt,
# using the normal installer and the release that is already on the card (no download needed). Runs as root
# from slot17-firstboot.service until it has worked once, after slot17-provision.service (provision.py) has
# set up the account, the Wi-Fi networks and the name, so SSH already works even if this install stops.
# Everything it prints also goes to slot17-setup.log on the boot partition, so it can be read on any computer.
#
# Exit codes: 0 done, 1 the setup stopped (tried again at the next start, after the person has fixed
# slot17.txt).
set -uo pipefail
BOOT=/boot/firmware
CONF="$BOOT/slot17.txt"
LOG="$BOOT/slot17-setup.log"
OPT=/opt/slot17
DONE=/var/lib/slot17/firstboot-done
INSTALLED=/var/lib/slot17/firstboot-installed
SUDOERS=/etc/sudoers.d/90-slot17-firstboot

exec > >(tee -a "$LOG") 2>&1
echo
echo "== Slot17 first start: the install (the clock may be wrong until the Pi is online)"

# The installer's sudo grant lives only while the installer runs. A power cut while it ran left it on the
# card (found in review, 24 November 2026), so it goes first, whatever happens next; the image's tmpfiles
# rule (slot17-firstboot.tmpfiles) also removes it early at every start, before anyone can log in.
rm -f "$SUDOERS"
trap 'rm -f "$SUDOERS"' EXIT

# The account: made by Raspberry Pi Imager, by provision.py from slot17.txt, or on a screen and keyboard by
# Raspberry Pi OS itself. Until then uid 1000 is Raspberry Pi OS's placeholder, which can't log in. (Until
# December 2026 this waited for uid 1000 to exist, which the placeholder always does.)
entry="$(getent passwd 1000)"
user="$(printf '%s' "$entry" | cut -d: -f1)"
home="$(printf '%s' "$entry" | cut -d: -f6)"
case "$(printf '%s' "$entry" | cut -d: -f7)" in
    ""|/usr/sbin/nologin|/sbin/nologin|/bin/false|/usr/bin/false)
        echo "== no user account yet, so Slot17 isn't installed. Write username= and password= in slot17.txt"
        echo "   (or set them in Raspberry Pi Imager) and start the Pi again; the lines above say more."
        exit 1 ;;
esac
host="$(hostname 2>/dev/null || echo raspberrypi)"
echo "user: $user"
addresses="$(hostname -I 2>/dev/null | xargs || true)"
if [ -n "$addresses" ]; then
    echo "network: connected ($addresses)"
else
    echo "network: not connected yet (no Wi-Fi in reach, or a wrong Wi-Fi password: see the lines above)."
    echo "         The install needs no internet (except for some receivers' drivers: an RSP1A or RSP1B, an RTL-SDR Blog V4 or V4L); the car"
    echo "         computer joins the network by itself later."
fi
if systemctl -q is-active ssh.service 2>/dev/null || systemctl -q is-active ssh.socket 2>/dev/null; then
    echo "SSH: on. From a computer on the same network: ssh $user@$host.local"
fi

if [ -f "$INSTALLED" ]; then
    echo "the install itself finished at an earlier start; removing the secrets from slot17.txt is all that is left"
else
    if ! python3 "$OPT/firstboot_config.py" check-install "$CONF"; then
        echo "== slot17.txt has the problems above, so Slot17 isn't installed yet. Correct them on the card and start"
        echo "   the Pi again."
        exit 1
    fi
    eval "$(python3 "$OPT/firstboot_config.py" read "$CONF")"
    args=(car --yes --no-calibrate)
    if [ -n "$S17_SERVER" ] && [ -n "$S17_CAR_KEY" ]; then
        args+=(--server "$S17_SERVER")       # the key goes in SLOT17_PI_KEY, below
    elif [ -n "$S17_BLUETOOTH_CODE" ]; then
        echo "no display server: the app reaches the Pi over Bluetooth, with the pairing code from slot17.txt"
        args+=(--no-display)
    else
        echo "note: slot17.txt has no server address and car key, and no Bluetooth pairing code. Slot17 runs, but the"
        echo "      app can't reach it until it has one of them. This setup runs only once, so writing them in"
        echo "      slot17.txt later changes nothing. Log in over SSH instead and run:"
        echo "      sudo systemctl stop tetra-detector.service"
        echo "      then: bash ~/Slot17/setup.sh car --no-calibrate --no-start"
        args+=(--no-display)
    fi
    # The Wi-Fi networks, the hotspot included, are saved already (provision.py), before the network started.
    args+=(--no-hotspot)
    # Bluetooth is on unless slot17.txt says no; setup skips it by itself where there is no adapter.
    case "$(printf '%s' "$S17_BLUETOOTH" | tr '[:upper:]' '[:lower:]')" in
        no|off|false|0) args+=(--no-bluetooth) ;;
        *) args+=(--bluetooth) ;;
    esac
    if [ -n "$S17_BLUETOOTH_NAME" ]; then args+=(--bluetooth-name "$S17_BLUETOOTH_NAME"); fi
    # The receiver: the one slot17.txt names, else setup finds it on USB.
    case "$(printf '%s' "$S17_RECEIVER" | tr '[:upper:]' '[:lower:]')" in
        "") ;;
        airspy|rsp1b|rsp1a|rtlsdr2) args+=(--receiver "$(printf '%s' "$S17_RECEIVER" | tr '[:upper:]' '[:lower:]')") ;;
        *) echo "note: slot17.txt names an unknown receiver ($S17_RECEIVER); setup looks for one on USB instead." ;;
    esac
    # SDRplay's driver only when the person wrote that they accept SDRplay's licence.
    case "$(printf '%s' "$S17_SDRPLAY_LICENCE" | tr '[:upper:]' '[:lower:]')" in
        accepted|accept|yes) args+=(--accept-sdrplay-licence) ;;
    esac
    # An earlier start that stopped after the detector service was installed left it on for power-up, so it starts
    # beside this install, and the two collide on the receiver lock (a Raspberry Pi 4, 5 December 2026). Stop it for
    # the install. If it had opened the receiver already, the install doesn't start it again (one opening per
    # power-up); it starts by itself at the next one.
    opened=no
    case "$(systemctl is-active tetra-detector.service 2>/dev/null || true)" in
        active|activating|deactivating|reloading)
            case "$(systemctl show -p ExecMainPID --value tetra-detector.service 2>/dev/null || true)" in
                ""|0) ;;
                *) opened=yes ;;
            esac
            echo "the detector started by itself at this power-up; stopping it for the install"
            systemctl stop tetra-detector.service || true ;;
    esac
    # Start the detector now only if a receiver is plugged in; it starts at every power-up anyway.
    if [ "$opened" = no ] && lsusb 2>/dev/null | grep -q -i -E "ID (1d50:60a1|1df7:3050|1df7:3000|0bda:2838|0bda:2832)"; then
        args+=(--start)
    else
        args+=(--no-start)
    fi

    echo "installing Slot17 (about 5 minutes; no internet needed, except for an SDRplay's or RTL-SDR Blog V4's driver)"
    # The installer runs as the normal user and uses sudo for a few steps: allow that for this run only.
    printf '%s ALL=(ALL) NOPASSWD: ALL\n' "$user" > "$SUDOERS"
    chmod 440 "$SUDOERS"
    # The key and the pairing code go in the environment (runuser keeps it), not on a command line, where the
    # process list would show them for the whole install (the pairing code: found in review, 27 November 2026;
    # the key went on install.sh's command line until December 2026).
    export SLOT17_PI_KEY="$S17_CAR_KEY" SLOT17_BLUETOOTH_CODE="$S17_BLUETOOTH_CODE"
    # SLOT17_FIRST_START: the installer refuses to run beside this first start, except as this first start.
    runuser -u "$user" -- env HOME="$home" SLOT17_FIRST_START=1 SLOT17_TARBALL="$OPT/slot17.tar.gz" bash "$OPT/install.sh" "${args[@]}"
    rc=$?
    rm -f "$SUDOERS"
    unset S17_CAR_KEY S17_HOTSPOT_PASSWORD S17_BLUETOOTH_CODE SLOT17_PI_KEY SLOT17_BLUETOOTH_CODE

    if [ "$rc" != 0 ]; then
        echo "== the install stopped (code $rc). Fix what it says above, then start the Pi again."
        echo "   SSH and the Wi-Fi networks work regardless; you can also run the setup over SSH (README, step 3)."
        exit 1
    fi
    if ! { mkdir -p "$(dirname "$INSTALLED")" && touch "$INSTALLED" && sync; }; then
        echo "== Slot17 is installed, but the Pi couldn't note that (is its storage full or read-only?)."
        echo "   slot17.txt keeps the key, and the install runs again at the next start."
        exit 1
    fi
    echo "installation complete"
fi

# Finished only when the card no longer holds the install's secrets: firstboot_config.py reads the file back to
# check. Only the key and the pairing code: the account's and the Wi-Fi passwords belong to the early stage
# (provision.py), which removes each once it is saved and keeps one it couldn't save, to be corrected (until
# December 2026 this removed them all, and labelled a refused Wi-Fi password "saved").
# The pairing code goes only once Bluetooth has the key made from it: the installer skips Bluetooth when it finds
# no adapter, and the code would then be lost unused (found in review, 4 December 2026).
eval "$(python3 "$OPT/firstboot_config.py" read "$CONF")"
forget_keys=(car_key)
bt_pending=no
case "$(printf '%s' "$S17_BLUETOOTH" | tr '[:upper:]' '[:lower:]')" in
    no|off|false|0) forget_keys+=(bluetooth_code) ;;          # Bluetooth off by choice: the code isn't wanted
    *)
        if [ -n "$S17_BLUETOOTH_CODE" ]; then
            key_id="$(runuser -u "$user" -- env HOME="$home" python3 -B "$home/Slot17/p0/bluetooth_config.py" --show 2>/dev/null \
                | python3 -c 'import json, sys; print(json.load(sys.stdin).get("key_id") or "")' 2>/dev/null || true)"
            if [ -n "$key_id" ]; then forget_keys+=(bluetooth_code); else bt_pending=yes; fi
        fi ;;
esac
unset S17_CAR_KEY S17_HOTSPOT_PASSWORD S17_BLUETOOTH_CODE S17_PASSWORD S17_WIFI_PASSWORD
if ! python3 "$OPT/firstboot_config.py" forget "$CONF" "${forget_keys[@]}"; then
    echo "== what the install used is saved on the Pi, but couldn't be removed from slot17.txt on this"
    echo "   card. This is tried again at the next start; or delete the car_key and bluetooth_code lines yourself."
    exit 1
fi
if ! { mkdir -p "$(dirname "$DONE")" && touch "$DONE"; }; then
    echo "note: the Pi couldn't note that the first start is finished; it checks again at the next start."
fi
if [ "$bt_pending" = yes ]; then
    echo "note: Bluetooth isn't set up (the install's Bluetooth step above says why), so the pairing code stays"
    echo "      in slot17.txt. To finish it over SSH: sudo systemctl stop tetra-detector.service,"
    echo "      then bash ~/Slot17/setup.sh car --bluetooth --no-calibrate --no-start and type the code. Then delete"
    echo "      the bluetooth_code line from slot17.txt."
    echo "== done, except Bluetooth. What the install used is saved on the Pi, and the car key is removed"
    echo "   from this card (the file is rewritten; that is not a secure erase of the card's free space)."
else
    echo "== done. What the install used is saved on the Pi, and the key and the pairing code are removed"
    echo "   from this card (the file is rewritten; that is not a secure erase of the card's free space)."
fi
runuser -u "$user" -- python3 "$home/Slot17/deploy/doctor.py" 2>&1 | head -40 || true
exit 0
