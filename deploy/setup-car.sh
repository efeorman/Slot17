#!/usr/bin/env bash
# Set up the Pi: packages, checks, the detector service and, if you want,
# the link to the display server and phone notifications.
#
#     bash setup.sh car                  asks a few questions
#     bash setup.sh car --check          only report what is installed; changes nothing
#
# Options, mainly for automatic installs:
#     --yes                 accept the default answer to every question
#     --server ADDRESS      display server, for example 203.0.113.5 or http://203.0.113.5:5732
#     --pi-key KEY          the Pi's key, printed by the server setup; or in SLOT17_PI_KEY,
#                           which keeps it out of the process list
#     --hotspot NAME        your phone's hotspot; the password is asked, or read from
#                           SLOT17_HOTSPOT_PASSWORD (never put it on the command line)
#     --no-hotspot          don't ask about the phone's hotspot
#     --updates / --no-updates      install the Slot17 team's signed updates by themselves, or not
#     --recording / --no-recording  save recordings of the radio signals on every drive, or not (not, by itself)
#     --no-display          don't set up a display server (one set up before stays)
#     --bluetooth / --no-bluetooth  send alerts to the app over Bluetooth too, or not
#     --bluetooth-name NAME         the name phones show for this Pi (default Slot17)
#     --bluetooth-code CODE         the pairing code the app shows (Bluetooth without a server); or in
#                                   SLOT17_BLUETOOTH_CODE, which keeps it out of the process list
#     --notify / --no-notify        set up phone notifications through Pushover, or not
#     --receiver KIND       airspy (Airspy Mini), rsp1b or rsp1a (SDRplay), rtlsdr2 (two RTL-SDRs);
#                           without it: the one set up before, else the one found on USB
#     --accept-sdrplay-licence  install SDRplay's API without asking (for someone who has read its licence)
#     --screen / --no-screen        show the display page full screen on a screen attached to this computer,
#                                   at every power-up, or switch that off (deploy/install-screen.sh)
#     --calibrate / --no-calibrate  measure this receiver's frequency error from the downlink now, or not. Not
#                                   needed since 1.9.2: the detector learns it (p0/autocal.py); --calibrate is a
#                                   rough start for a receiver more than about 8 ppm off
#     --start / --no-start          start the detector at the end, or not
#     --autostart / --no-autostart  start the detector by itself at every power-up, or not (a setup run again
#                           keeps what it was; the first time: yes)
#     --no-services         install packages and run the checks only (for testing)
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT="$(cd "$HERE/.." && pwd)"
# shellcheck source=deploy/common.sh
. "$HERE/common.sh"

SERVER=""; PI_KEY="${SLOT17_PI_KEY:-}"; HOTSPOT=""; HOTSPOT_STEP=ask; UPDATES=ask; DISPLAY_LINK=ask; NOTIFY=ask; CALIBRATE=ask; START=ask
RECORDING=ask
BLUETOOTH=ask; BT_NAME=""; SCREEN=keep; BT_CODE="${SLOT17_BLUETOOTH_CODE:-}"
[ -z "$BT_CODE" ] || BLUETOOTH=yes
RECEIVER=""; ACCEPT_SDRPLAY=0
AUTOSTART=keep; NO_SERVICES=0; CHECK=0
while [ $# -gt 0 ]; do
    case "$1" in
        --server|--pi-key|--hotspot|--bluetooth-name|--bluetooth-code|--receiver) { [ $# -ge 2 ] && [[ "$2" != --* ]]; } || die "$1 needs a value after it" ;;
    esac
    case "$1" in
        --yes) YES=1 ;;
        --server) SERVER="$2"; shift ;;
        --pi-key) PI_KEY="$2"; shift ;;
        --hotspot) HOTSPOT="$2"; HOTSPOT_STEP=yes; shift ;;
        --no-hotspot) HOTSPOT_STEP=no ;;
        --updates) UPDATES=yes ;;
        --no-updates) UPDATES=no ;;
        --recording) RECORDING=yes ;;
        --no-recording) RECORDING=no ;;
        --no-display) DISPLAY_LINK=no ;;
        --bluetooth) BLUETOOTH=yes ;;
        --no-bluetooth) BLUETOOTH=no ;;
        --bluetooth-name) BT_NAME="$2"; [ "$BLUETOOTH" = no ] || BLUETOOTH=yes; shift ;;
        --bluetooth-code) BT_CODE="$2"; BLUETOOTH=yes; shift ;;
        --screen) SCREEN=yes ;;
        --no-screen) SCREEN=no ;;
        --notify) NOTIFY=yes ;;
        --no-notify) NOTIFY=no ;;
        --receiver) RECEIVER="$2"; shift ;;
        --accept-sdrplay-licence|--accept-sdrplay-license) ACCEPT_SDRPLAY=1 ;;
        --calibrate) CALIBRATE=yes ;;
        --no-calibrate) CALIBRATE=no ;;
        --start) START=yes ;;
        --no-start) START=no ;;
        --autostart) AUTOSTART=1 ;;
        --no-autostart) AUTOSTART=0 ;;
        --no-services) NO_SERVICES=1 ;;
        --check) CHECK=1 ;;
        -h|--help) own_help; exit 0 ;;
        *) die "unknown option: $1 (see bash setup.sh car --help)" ;;
    esac
    shift
done
RUN_USER="$(id -un)"
SERVICE=tetra-detector.service
DISPLAY_CONFIG="$HOME/.config/slot17-display.json"
BT_SETTINGS="$PROJECT/p0/bluetooth_config.py"

airspy_present() { command -v lsusb >/dev/null && lsusb -d 1d50:60a1 >/dev/null 2>&1; }
RECEIVER_PY="$PROJECT/p0/receiver.py"
configured_receiver() {
    python3 -B "$RECEIVER_PY" --show 2>/dev/null | python3 -c 'import json, sys; d = json.load(sys.stdin); print(d["kind"] if d["set"] else "")' 2>/dev/null || true
}
receiver_name() { python3 -B -c 'import sys; sys.path.insert(0, sys.argv[1]); import receiver; print(receiver.name(sys.argv[2]))' "$PROJECT/p0" "$1" 2>/dev/null || echo "$1"; }
# The set-up receiver is plugged in: the Airspy as always; any other kind by its USB ID, every device it needs.
receiver_present() {
    local kind="${RECEIVER:-$(configured_receiver)}"
    if [ -z "$kind" ] || [ "$kind" = airspy ]; then airspy_present; return; fi
    command -v lsusb >/dev/null && python3 -B "$RECEIVER_PY" --present "$kind" >/dev/null 2>&1
}

recording_now() {        # on, off, or unknown when it can't be read
    case "$(python3 -B "$PROJECT/p0/recording.py" status 2>/dev/null || true)" in
        *"is on"*) echo on ;; *"is off"*) echo off ;; *) echo unknown ;;
    esac
}
report() {
    step "What is installed"
    printf '  %-22s %s\n' "System" "$(. /etc/os-release 2>/dev/null; echo "${PRETTY_NAME:-unknown}") ($(uname -m))"
    printf '  %-22s %s\n' "Computer" "$(tr -d '\0' 2>/dev/null </proc/device-tree/model || echo unknown)"
    printf '  %-22s %s MB\n' "Memory" "$(awk '/MemTotal/ {print int($2/1024)}' /proc/meminfo)"
    printf '  %-22s %s GB free\n' "Storage" "$(df -Pk "$PROJECT" | awk 'NR==2 {print int($4/1048576)}')"
    printf '  %-22s %s\n' "Python" "$(python3 --version 2>&1 || echo missing)"
    printf '  %-22s %s\n' "NumPy and SciPy" "$(python3 -c 'import numpy, scipy; print(numpy.__version__, scipy.__version__)' 2>/dev/null || echo missing)"
    if [ -z "$(configured_receiver)" ] || [ "$(configured_receiver)" = airspy ]; then
        printf '  %-22s %s\n' "Airspy plugged in" "$(airspy_present && echo yes || echo 'no, or lsusb is missing')"
    else
        printf '  %-22s %s\n' "Receiver" "$(receiver_name "$(configured_receiver)"), $(receiver_present && echo 'plugged in' || echo 'not found on USB')"
    fi
    printf '  %-22s %s\n' "Detector service" "$(s="$(systemctl is-enabled $SERVICE 2>/dev/null || true)"; echo "${s:-not installed}"), $(systemctl is-active $SERVICE 2>/dev/null || true)"
    printf '  %-22s %s\n' "Display link" "$([ -f "$DISPLAY_CONFIG" ] && echo configured || echo 'not configured')"
    printf '  %-22s %s\n' "Bluetooth" "$(python3 -B "$BT_SETTINGS" --show 2>/dev/null | python3 -c '
import json, sys
s = json.load(sys.stdin)
print("on, shown as " + s["name"] if s["on"] else "off")' 2>/dev/null || echo unknown)"
    printf '  %-22s %s\n' "Updates by themselves" "$([ -f "$HOME/.config/slot17-release-key.pub" ] && echo on || echo off)"
    printf '  %-22s %s\n' "Recordings" "$(recording_now)"
    printf '  %-22s %s\n' "Notifications" "$([ -f "$HOME/.config/tetra-pushover.json" ] && echo configured || echo 'not configured')"
    printf '  %-22s %s\n' "Frequency" "$(if [ -f "$PROJECT/p0/calibration.learned.local.json" ]; then echo 'learned by the detector'; elif [ -f "$PROJECT/p0/calibration.local.json" ]; then echo 'measured by hand; the detector refines it'; else echo 'not learned yet: the detector learns it during a drive'; fi)"
}

# Whatever stops it, never in silence (a step that fails under set -e prints nothing itself).
trap 'rc=$?; [ "$rc" = 0 ] || [ "$rc" = 130 ] || printf "\n%s\n" "The setup is not finished. What it did so far stays; run it again, with the same options if you gave any: bash ~/Slot17/setup.sh car" >&2' EXIT

if [ "$CHECK" = 1 ]; then
    report
    exit 0
fi

need_debian
need_normal_user
refuse_if_busy

cat <<EOF

${BOLD}Setting up the Slot17 Pi${RESET} in $PROJECT, for user $RUN_USER.
This takes a few minutes. The receiver is only opened at the end, if you let the detector start (or asked for --calibrate).
EOF

# --- 1. packages ------------------------------------------------------------
# python3-dbus and python3-gi are for Bluetooth. Raspberry Pi OS with a desktop has them, Lite (the ready-made
# image's base) doesn't, and until 1.9.4 nothing installed them: there Bluetooth was skipped as "no adapter found".
# Since 1.9.5 also pi-bluetooth, on a Raspberry Pi (wants_pi_bluetooth in common.sh).
packages=(python3 python3-numpy python3-scipy python3-cryptography python3-dbus python3-gi usbutils)
if wants_pi_bluetooth; then packages+=(pi-bluetooth); fi
apt_install "${packages[@]}"
# Lets you type "python" instead of "python3". Optional: not every system has it.
apt_get install -y -qq python-is-python3 2>/dev/null \
    && ok "the 'python' command works" || note "'python' isn't available here; use 'python3' instead"
python_ok || die "Python 3.10 or newer is needed. This system has $(python3 --version 2>&1). Use a newer system, such as Raspberry Pi OS based on Debian 12 or 13."

# --- 1b. the receiver, and only its driver -------------------------------------
if [ "$NO_SERVICES" != 1 ]; then
    step "The receiver"
    if [ -z "$RECEIVER" ]; then
        RECEIVER="$(configured_receiver)"
        [ -z "$RECEIVER" ] || ok "set up before: $(receiver_name "$RECEIVER") (choose another with --receiver)"
    fi
    if [ -z "$RECEIVER" ]; then
        mapfile -t seen < <(python3 -B "$RECEIVER_PY" --usb "$(lsusb 2>/dev/null || true)" 2>/dev/null || true)
        if [ "${#seen[@]}" -eq 1 ]; then
            RECEIVER="${seen[0]}"
            ok "found on USB: $(receiver_name "$RECEIVER")"
        elif [ "${#seen[@]}" -eq 0 ]; then
            RECEIVER=airspy; RECEIVER_SEEN=no       # not saved as a choice, so the next run looks again
            note "no receiver found on USB, so this sets up for the Airspy Mini. Using another? Plug it in and run the setup again, or add --receiver KIND."
        elif [ "$YES" = 1 ] || [ ! -t 0 ]; then
            RECEIVER="${seen[0]}"
            note "more than one receiver is plugged in; using $(receiver_name "$RECEIVER"). Choose with --receiver KIND."
        else
            echo "  More than one receiver is plugged in. Which one should the detector use?"
            for k in "${seen[@]}"; do echo "    $k  ($(receiver_name "$k"))"; done
            until [[ " ${seen[*]} " = *" ${RECEIVER:-none} "* ]]; do RECEIVER="$(ask_text "Type one of: ${seen[*]}")"; done
        fi
    fi
    # The choice is saved only once its driver is in: a licence declined or an install that fails leaves the
    # receiver set up before (and its tuned gain) as it was (until 24 November 2026 it was saved first).
    case "$RECEIVER" in
        airspy|rsp1b|rsp1a|rtlsdr2) ;;
        *) die "unknown receiver '$RECEIVER': choose airspy, rsp1b, rsp1a or rtlsdr2" ;;
    esac
    case "$RECEIVER" in
        airspy)
            apt_install airspy libairspy0 ;;
        rsp1b|rsp1a)
            echo "  The $(receiver_name "$RECEIVER") needs SDRplay's own driver, the SDRplay API. It is SDRplay's software, under"
            echo "  SDRplay's licence, which the installer shows you; it runs a service of SDRplay's as root."
            if [ "$ACCEPT_SDRPLAY" = 1 ]; then
                bash "$HERE/install-sdrplay.sh" --accept-licence
            elif [ "$YES" = 1 ] || [ ! -t 0 ]; then
                die "the SDRplay API needs your agreement to SDRplay's licence: run this in a terminal, or add --accept-sdrplay-licence once you have read it"
            else
                bash "$HERE/install-sdrplay.sh"
            fi ;;
        rtlsdr2)
            bash "$HERE/install-rtlsdr.sh" ;;
    esac
    [ "${RECEIVER_SEEN:-yes}" = no ] || python3 -B "$RECEIVER_PY" --set "$RECEIVER" >/dev/null || die "the receiver choice could not be saved ($RECEIVER)"
    ok "the detector uses the $(receiver_name "$RECEIVER")"
fi

# --- 2. this machine ----------------------------------------------------------
step "Checking this machine"
mem_mb="$(awk '/MemTotal/ {print int($2/1024)}' /proc/meminfo)"
free_gb="$(df -Pk "$PROJECT" | awk 'NR==2 {print int($4/1048576)}')"
model="$(tr -d '\0' 2>/dev/null </proc/device-tree/model || echo "$(uname -m) computer")"
ok "$model, ${mem_mb} MB memory, ${free_gb} GB free"
case "$model" in
    *"Raspberry Pi 5"*) ;;
    *"Raspberry Pi 4"*) note "everything takes longer on a Raspberry Pi 4 than on the Pi 5 Slot17 is made on: after an update, the detector's start-up checks take several minutes, and Bluetooth, which starts with the detector, waits for them. The Raspberry Pi 4 mode does the detector's heaviest steps a few milliseconds at a time, and when it still can't keep up with the receiver, as may happen with two RTL-SDRs, it passes over a stretch and analyses the rest; bash ~/Slot17/setup.sh doctor says how much of the time." ;;
    *) note "Slot17 is made on the Raspberry Pi 5. Other computers may work if they keep up; the setup's checks and the first start will tell you." ;;
esac
[ "$mem_mb" -ge 1800 ] || note "under 2 GB of memory. The detector itself needs 150 to 350 MB, but the self-test and a screen on the Pi need more, so this may be tight."
[ "$free_gb" -ge 32 ] || note "only ${free_gb} GB free. Keep a few GB free. With recording turned on (it is off by itself) a drive takes about 1 GB an hour, and it pauses below 5 GB."
# A Pi short of power or too hot slows itself down, and the checks below then take two to three times as long
# (a Pi 4 on 4 December 2026: 243 s, then 597 s).
throttled="$(vcgencmd get_throttled 2>/dev/null | sed -n 's/^throttled=\(0x[0-9a-fA-F]*\)$/\1/p' || true)"
if [ -n "$throttled" ]; then
    case "$model" in *"Raspberry Pi 5"*) supply="5 V 5 A" ;; *) supply="5.1 V 3 A" ;; esac
    if (( throttled & 0x10001 )); then
        note "the Pi has had too little power since power-up (under-voltage), so it runs slower: use a $supply supply and a short, thick cable."
    elif (( throttled & 0xE000E )); then
        note "the Pi has run too hot since power-up and slowed itself down: a heatsink or a fan helps."
    fi
fi

# --- 3. offline checks --------------------------------------------------------
step "Running the offline checks"
echo "  Slot17 tests itself on this Pi, in 3 parts: one to two minutes on a Raspberry Pi 5, up to ten on a slower"
echo "  computer. This never opens the receiver."
log="$(mktemp)"
tests_run() { awk '/^Ran [0-9]+ tests? in/ { n += $2 } END { print "Ran " n " tests" }' "$1"; }    # in several parts
if run_checks "$log" python3 -B "$PROJECT/p0/preflight.py" --offline --tests; then
    if grep -q '^FAILED' "$log"; then
        ok "$(tests_run "$log"), passed apart from real-time checks:"
    else
        ok "$(tests_run "$log"), all passed"
    fi
    python3 "$HERE/show_failures.py" --notes "$log" 2>/dev/null | while IFS= read -r line; do note "$line"; done || true
elif grep -q -E 'already owns this runtime lock|receiver/supervisor is already running' "$log"; then
    die "the checks couldn't start: another Slot17 program holds the receiver (the detector starting or running, or the Pi's first start still installing). Stop the detector with: sudo systemctl stop $SERVICE, wait until the first start has finished, then run this again."
else
    echo "  What failed:"
    grep -E '^(ERROR|FAIL):|^FAILED|^Ran [0-9]' "$log" | head -20 | sed 's/^/    /' || true
    python3 "$HERE/show_failures.py" "$log" || true
    die "the checks failed (full output: $log). Nothing was installed as a service."
fi
rm -f "$log"

if [ "$NO_SERVICES" = 1 ]; then
    step "Done"
    echo "  Packages and checks only, as asked with --no-services."
    exit 0
fi

# --- 4. logs that survive power cuts -----------------------------------------
step "Keeping logs across power cuts"
sudo mkdir -p /etc/systemd/journald.conf.d
sudo install -m 0644 "$HERE/60-slot17-persistent.conf" /etc/systemd/journald.conf.d/60-slot17-persistent.conf
sudo systemctl restart systemd-journald
ok "system logs are kept, up to 256 MB"

# --- 5. detector service ------------------------------------------------------
step "Installing the detector service"
if [ "$AUTOSTART" = keep ]; then
    AUTOSTART=1
    if [ -f "/etc/systemd/system/$SERVICE" ] && [ "$(systemctl is-enabled "$SERVICE" 2>/dev/null || true)" = disabled ]; then
        AUTOSTART=0
        note "it doesn't start by itself at power-up, as you chose before. To change that: bash setup.sh car --autostart"
    fi
fi
# Updates never asked about yet: marked until they are, so an earlier "no" (older setups wrote nothing down) is
# told apart from a setup that stopped before the question.
UNASKED="$HOME/.config/slot17-updates-unasked"
if [ ! -f "/etc/systemd/system/$SERVICE" ]; then mkdir -p "$(dirname "$UNASKED")"; : > "$UNASKED"; fi
if [ "$AUTOSTART" = 1 ]; then
    echo "  It starts by itself every time the Pi gets power, which is what you want in a car."
    sudo bash "$HERE/install-service.sh" --user "$RUN_USER" --enable >/dev/null
else
    sudo bash "$HERE/install-service.sh" --user "$RUN_USER" >/dev/null
    sudo systemctl disable --quiet "$SERVICE" || die "its start at power-up couldn't be switched off; the line above says why."
fi
ok "$SERVICE installed$([ "$AUTOSTART" = 1 ] && echo ', starts at power-up')"

# --- 6. the phone's hotspot ---------------------------------------------------
step "Your phone's hotspot"
if [ "$HOTSPOT_STEP" = ask ]; then
    if [ -f /etc/NetworkManager/system-connections/slot17-hotspot.nmconnection ]; then
        HOTSPOT_STEP=no; ok "already saved; run the setup with --hotspot NAME to change it"
    elif [ "$YES" = 1 ] || ! command -v nmcli >/dev/null; then
        HOTSPOT_STEP=no
        command -v nmcli >/dev/null || note "NetworkManager isn't here; add the hotspot with this system's own Wi-Fi settings."
    else
        echo "  In the car, this computer goes online through your phone's hotspot. Save it now and it joins"
        echo "  by itself every drive. Without it the app still works in the car, over Bluetooth. On an iPhone: Settings > Personal Hotspot, with Maximise Compatibility on."
        ask_yes "Save your phone's hotspot as a Wi-Fi network?" y && HOTSPOT_STEP=yes || HOTSPOT_STEP=no
    fi
fi
if [ "$HOTSPOT_STEP" = yes ]; then
    [ -n "$HOTSPOT" ] || HOTSPOT="$(ask_text "Hotspot name (on an iPhone: Settings > General > About > Name):")"
    password="${SLOT17_HOTSPOT_PASSWORD:-}"
    if [ -z "$password" ] && [ -t 0 ] && [ "$YES" != 1 ]; then
        read -r -s -p "  Hotspot password (not shown): " password; echo
    fi
    if [ -n "$HOTSPOT" ] && [ -n "$password" ]; then
        if printf '%s' "$password" | sudo bash "$HERE/hotspot.sh" "$HOTSPOT" >/dev/null; then
            ok "saved \"$HOTSPOT\"; the Pi joins it whenever it's on and in range. Not working? Check the name and password: run the setup again with --hotspot NAME"
        else
            note "not saved (see the reason above). Add it later with: sudo nmtui"
        fi
    else
        note "skipped: both the name and the password are needed. Run the setup again to add it."
    fi
    unset password
fi

# --- 7. updates by themselves --------------------------------------------------
step "Updates by themselves"
KEY_FILE="$HOME/.config/slot17-release-key.pub"
UPDATES_OFF="$HOME/.config/slot17-updates-off"      # said no before: a setup run again keeps that
TEAM_KEY="$(tr -d '[:space:]' <"$HERE/slot17-release-key.pub")"
if [ -f "$KEY_FILE" ] && [ "$(tr -d '[:space:]' <"$KEY_FILE")" != "$TEAM_KEY" ]; then
    ok "this Pi trusts its own release key; leaving it as it is"
elif [ "$UPDATES" = no ]; then
    rm -f "$KEY_FILE"
    mkdir -p "$(dirname "$UPDATES_OFF")"; : > "$UPDATES_OFF"
    note "off. Update by running the install line again when the app says there's a new version."
else
    if [ "$UPDATES" = ask ] && [ ! -f "$KEY_FILE" ]; then
        echo "  The Pi can install new Slot17 versions by itself, at a start: from your server, or"
        echo "  from Slot17's GitHub releases without one, whenever it has internet."
        echo "  It only takes a version signed by the Slot17 team, and tests it before it replaces anything."
        before=y
        if [ -f "$UPDATES_OFF" ] || [ ! -f "$UNASKED" ]; then before=n; echo "  They are off now, as you chose before."; fi
        ask_yes "Install updates by themselves (recommended)?" "$before" && UPDATES=yes || UPDATES=no
    fi
    if [ "$UPDATES" = no ]; then
        mkdir -p "$(dirname "$UPDATES_OFF")"; : > "$UPDATES_OFF"
        note "off. Update by running the install line again when the app says there's a new version."
    else
        mkdir -p "$(dirname "$KEY_FILE")"
        printf '%s\n' "$TEAM_KEY" > "$KEY_FILE"
        rm -f "$UPDATES_OFF"
        ok "on: signed updates install at the next start (from your server, or from GitHub without one)"
    fi
fi

rm -f "$UNASKED"

# --- 7b. recordings -------------------------------------------------------------
step "Recordings"
RECORDER="$PROJECT/p0/recording.py"
if [ "$RECORDING" = ask ]; then
    [ "$(recording_now)" = on ] && now=y || now=n
    echo "  Not needed for alerts. Recordings of the radio signals help find a fault, or help improve Slot17."
    echo "  They take about 1 GB for every hour of driving, and up to 150 MB for every sighting you tap. You can change this in the app at any time."
    ask_yes "Save recordings?" "$now" && RECORDING=yes || RECORDING=no
fi
if [ "$RECORDING" = yes ]; then
    python3 -B "$RECORDER" on >/dev/null && ok "on: about 1 GB an hour; it pauses when less than 5 GB is free" \
        || note "couldn't turn it on; the app can do it later, under Pi > Recording"
else
    python3 -B "$RECORDER" off >/dev/null && ok "off: alerts and sightings are still written down" \
        || note "couldn't turn it off: it stays as it was. Try again in the app, under Pi > Recording"
    if [ "$(recording_now)" != off ]; then
        START=no
        note "recording may still be ON, so the detector won't be started now.$([ "$AUTOSTART" = 0 ] || echo " It does start at the next power-up.")"
    fi
fi

# The publisher feeds the server, Bluetooth and the Pi's own screen; any of them installs it, once.
PUBLISHER_DONE=0
install_publisher() {
    [ "$PUBLISHER_DONE" = 0 ] || return 0
    sudo bash "$HERE/install-publisher.sh" --user "$RUN_USER" >/dev/null || die "the part that talks to the app couldn't be installed; the line above says why."
    ok "publisher installed; it runs whenever the detector runs. The phone can change settings, stop the detector and power off this Pi; it can't start the detector."
    PUBLISHER_DONE=1
}

# --- 8. display server --------------------------------------------------------
step "Display server (optional)"
# server_url "what was typed" -> the server's URL, or nothing when it isn't an address. Someone may paste the private
# link: the address is the part before the first / or ?. A hosted server (name.slot17.cloud) is HTTPS on the normal
# port, and never gets the key as plain HTTP; your own server is plain HTTP on 5732 unless you give a scheme or a port.
server_url() {
    local host="$1" scheme=""
    host="$(printf '%s' "$host" | tr -d '[:space:]' | tr '[:upper:]' '[:lower:]')"
    while [[ "$host" =~ ^(https?)://(.*)$ ]]; do [ "$scheme" = https ] || scheme="${BASH_REMATCH[1]}"; host="${BASH_REMATCH[2]}"; done
    host="${host%%[/?#]*}"
    case "$host" in *.slot17.cloud|*.slot17.cloud:*) scheme=https; host="${host%:*}" ;; esac
    [[ "$host" =~ ^([a-z0-9]([a-z0-9.-]*[a-z0-9])?|\[[0-9a-f:]+\])(:[0-9]{1,5})?$ ]] || return 0
    [[ "$host" =~ :[0-9]+$ ]] || [ "$scheme" = https ] || host="$host:5732"
    printf '%s://%s' "${scheme:-http}" "$host"
}
if [ "$DISPLAY_LINK" = ask ]; then
    if [ -n "$SERVER" ] || [ -f "$DISPLAY_CONFIG" ]; then
        DISPLAY_LINK=yes
    elif [ "$YES" = 1 ]; then
        DISPLAY_LINK=no
    else
        echo "  Optional. In the car the app works over Bluetooth, without a server: that is the next step."
        echo "  With a display server the app and the web page reach this Pi from anywhere, over the internet."
        echo "  You get one with /server create in the Discord, or make your own with: bash setup.sh server"
        ask_yes "Do you have a display server to connect to?" n && DISPLAY_LINK=yes || DISPLAY_LINK=no
    fi
    if [ "$DISPLAY_LINK" = yes ] && [ "$YES" != 1 ] && [ -t 0 ] && { [ -n "$SERVER" ] || [ ! -f "$DISPLAY_CONFIG" ]; }; then
        # Typed by hand, so a mistake gets another try, and nothing typed goes on without a server.
        [ -n "$SERVER" ] || SERVER="$(ask_text "Server address (for example 203.0.113.5; Enter to go on without):")"
        while [ -n "$SERVER" ] && [ -z "$(server_url "$SERVER")" ]; do
            note "that isn't an address. It looks like 203.0.113.5, or name.slot17.cloud."
            SERVER="$(ask_text "Server address (Enter to go on without):")"
        done
        while [ -n "$SERVER" ] && ! [[ "$PI_KEY" =~ ^[^[:space:]]{32,}$ ]]; do
            [ -z "$PI_KEY" ] || note "that isn't the whole key. Copy the pi_token the server setup printed, without spaces."
            PI_KEY="$(ask_text "The Pi's key (pi_token; Enter to go on without):")"
            [ -n "$PI_KEY" ] || SERVER=""
        done
        [ -n "$SERVER" ] || DISPLAY_LINK=no
    fi
fi
if [ "$DISPLAY_LINK" = yes ]; then
    if [ -z "$SERVER" ] && [ -f "$DISPLAY_CONFIG" ] && [ -z "$PI_KEY" ]; then
        ok "already connected; keeping $DISPLAY_CONFIG"
    else
        [ -n "$SERVER" ] || SERVER="$(ask_text "Server address (for example 203.0.113.5):")"
        [ -n "$PI_KEY" ] || PI_KEY="$(ask_text "Pi key (pi_token):")"
        [ -n "$SERVER" ] && [ -n "$PI_KEY" ] || die "both the server address and the key are needed. Run the setup again when you have them."
        SERVER="$(server_url "$SERVER")"        # what was typed is never printed: it can be the private link, with its key
        [ -n "$SERVER" ] || die "that isn't a server address. It looks like 203.0.113.5, or name.slot17.cloud. Nothing was changed."
        [[ "$PI_KEY" =~ ^[^[:space:]]{32,}$ ]] || die "that isn't the whole key. Copy the pi_token the server setup printed, without spaces. Nothing was changed."
        # A working connection isn't replaced by one that doesn't answer, unless the person says so.
        answers=no; if command -v curl >/dev/null && curl -fs -m 5 -o /dev/null "$SERVER/healthz"; then answers=yes; fi
        keep=no
        if [ "$answers" = no ] && [ -f "$DISPLAY_CONFIG" ]; then
            note "nothing answers at $SERVER right now."
            ask_yes "Use it anyway, in place of the server this Pi has now?" n || keep=yes       # unattended: no
        fi
        if [ "$keep" = yes ]; then
            note "the server this Pi had is kept. Run this again when the new one answers."
        else
        mkdir -p "$(dirname "$DISPLAY_CONFIG")"
        # Written to a new private file, then put in place: an older file's permissions (a restored home) don't
        # carry over, and a failed write leaves the old settings whole (found in review, 4 December 2026).
        ( umask 077; SLOT17_URL="$SERVER" SLOT17_TOKEN="$PI_KEY" python3 -c '
import json, os, sys
path = sys.argv[1]
tmp = path + ".new"
with os.fdopen(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as fh:
    json.dump({"url": os.environ["SLOT17_URL"], "token": os.environ["SLOT17_TOKEN"]}, fh)
    fh.flush()
    os.fsync(fh.fileno())
os.chmod(tmp, 0o600)
os.replace(tmp, path)
' "$DISPLAY_CONFIG" ) || die "couldn't save $DISPLAY_CONFIG"
        ok "saved $DISPLAY_CONFIG (only you can read it)"
        if [ "$answers" = yes ]; then
            ok "the server answers at $SERVER. It checks the Pi's key when the Pi connects."
        else
            note "the server didn't answer at $SERVER right now. Check the address and its firewall; the Pi keeps trying while it runs."
        fi
        fi
    fi
    install_publisher
else
    if [ -f "$DISPLAY_CONFIG" ]; then
        note "not changed: this Pi stays connected to the server in $DISPLAY_CONFIG. Remove that file to stop that."
    else
        note "skipped: no display server. The app can still use Bluetooth in the car. You can connect one later by running the setup again."
    fi
fi

# --- 9. Bluetooth -------------------------------------------------------------
step "Bluetooth to your phone"
if [ "$BLUETOOTH" != no ]; then
    adapter="$(python3 -B "$PROJECT/p0/bluetooth_link.py" adapter 2>/dev/null || true)"
    if ! printf '%s' "$adapter" | grep -q '"present": true'; then
        # Why, when the check itself couldn't look: a missing package, or BlueZ refusing.
        why="$(printf '%s' "$adapter" | python3 -c 'import json, sys; print(json.load(sys.stdin).get("error") or "")' 2>/dev/null || true)"
        note "no Bluetooth adapter found (or BlueZ isn't running)${why:+: $why}, so this is skipped."
        BLUETOOTH=none
    fi
fi
# Without a display server, the app gets the link's key as a pairing code the person carries over (since 27
# November 2026; before, Bluetooth needed a server to set up). Unattended with neither, there is no way to set a
# phone up, so it is skipped with a word on how.
# A key already here (a setup run again) is kept: phones set up with it go on working (found in review, 27 November).
HAS_KEY=no
if [ "$BLUETOOTH" != none ] && python3 -B "$BT_SETTINGS" --show 2>/dev/null \
        | python3 -c 'import json, sys; sys.exit(0 if json.load(sys.stdin).get("key_id") else 1)' 2>/dev/null; then
    HAS_KEY=yes
fi
# Switched off before, by the setup or the app: a setup run again keeps that.
BT_BEFORE=y
if [ -f "$HOME/.config/slot17-bluetooth.json" ] && python3 -B "$BT_SETTINGS" --show 2>/dev/null | grep -q '"on": false'; then
    BT_BEFORE=n
fi
if { [ "$BLUETOOTH" = yes ] || { [ "$BLUETOOTH" = ask ] && [ "$BT_BEFORE" = y ]; }; } \
        && [ "$DISPLAY_LINK" != yes ] && [ -z "$BT_CODE" ] && [ "$YES" = 1 ] && [ "$HAS_KEY" = no ]; then
    note "skipped: without a display server, Bluetooth needs a pairing code (in the app: Pair with Bluetooth, Make a code on this phone). Run the setup again with --bluetooth and type it in."
    BLUETOOTH=none
fi
if [ "$BLUETOOTH" = ask ]; then
    if [ "$DISPLAY_LINK" = yes ]; then
        echo "  Besides the display server, the Pi can talk to the Slot17 app straight over"
        echo "  Bluetooth: faster, and the app then works in the car without internet."
    else
        echo "  Without a display server, Bluetooth is how the Slot17 app gets everything from this Pi,"
        echo "  in the car, without internet."
    fi
    echo "  It is visible to Bluetooth scanners nearby, and a phone nearby can read what it sends (signed, not"
    echo "  encrypted); only a phone with its key can change anything."
    ask_yes "Use Bluetooth to the app?" "$BT_BEFORE" && BLUETOOTH=yes || BLUETOOTH=no
fi
if [ "$BLUETOOTH" = yes ]; then
    current="$(python3 -B "$BT_SETTINGS" --show | python3 -c 'import json, sys; print(json.load(sys.stdin)["name"])')"
    if [ -z "$BT_NAME" ]; then
        echo "  Phones show this Pi under a name: up to 20 letters, digits, spaces, '.', '-' or '_'."
        BT_NAME="$(ask_text "Name (Enter for $current):")"
        BT_NAME="${BT_NAME:-$current}"
    fi
    # Checked here and saved below, with the key: saving it alone made a key no phone has (found in review,
    # 1 January 2027).
    if ! [[ "$BT_NAME" =~ ^[A-Za-z0-9]([A-Za-z0-9\ ._-]{0,18}[A-Za-z0-9._-])?$ ]]; then
        note "\"$BT_NAME\" can't be used as a name; using $current. Rename it in the app or with --bluetooth-name."
        BT_NAME="$current"
    fi
    MADE_CODE=""
    USED_CODE=no
    if [ "$DISPLAY_LINK" != yes ] && [ -z "$BT_CODE" ] && [ "$YES" != 1 ]; then
        echo "  The app and this Pi share a pairing code. Easiest: press Enter, and the Pi makes one for you to type"
        echo "  into the app. Or make it in the app (Pair with Bluetooth, Make a code on this phone) and type it here."
        if [ "$HAS_KEY" = yes ]; then
            BT_CODE="$(ask_text "Pairing code from the app (Enter keeps the key the phones already use):")"
        else
            BT_CODE="$(ask_text "Pairing code from the app (Enter: the Pi makes one):")"
        fi
    fi
    if [ -n "$BT_CODE" ]; then
        # Typed by hand, so a mistake gets another try.
        until printf '%s\n' "$BT_CODE" | python3 -B "$BT_SETTINGS" --code - --name "$BT_NAME" >/dev/null 2>&1; do
            if [ "$YES" != 1 ] && [ -t 0 ]; then
                note "that code has a typing error. Check it against the one the app shows."
                BT_CODE="$(ask_text "Pairing code from the app (Enter stops):")"
                [ -z "$BT_CODE" ] || continue
            fi
            die "that pairing code has a typing error: check it against the one the app shows, then run the setup again."
        done
        ok "the key is the one made from the app's pairing code"
        USED_CODE=yes
    elif [ "$DISPLAY_LINK" != yes ] && [ "$HAS_KEY" = no ]; then
        MADE_CODE="$(python3 -B "$BT_SETTINGS" --new-code --name "$BT_NAME")" || die "couldn't make a pairing code"
    else
        python3 -B "$BT_SETTINGS" --on --name "$BT_NAME" >/dev/null
    fi
    unset BT_CODE SLOT17_BLUETOOTH_CODE
    # BlueZ as a GATT client made phones ask to pair on every connection; Slot17 needs it only as a server.
    if [ -f /etc/bluetooth/main.conf ]; then
        if said="$(sudo python3 -B "$BT_SETTINGS" --gatt-client-off)"; then
            case "$said" in
                already*) ;;
                *) sudo systemctl restart bluetooth.service && ok "phones connect without being asked to pair: BlueZ's GATT client $said" ;;
            esac
        else
            note "could not change /etc/bluetooth/main.conf, so phones may be asked to pair at every connection"
        fi
    fi
    python3 -B "$PROJECT/p0/bluetooth_link.py" adapter --name "$BT_NAME" >/dev/null 2>&1 \
        || note "the adapter keeps its old name until the detector starts; then it takes \"$BT_NAME\"."
    if [ -n "$MADE_CODE" ]; then
        ok "on, shown as \"$BT_NAME\". In the app: Pair with Bluetooth, type this code under Code from the Pi, then tap"
        echo "  Pair. To see it again: python3 $BT_SETTINGS --show-code"
        echo
        echo "      ${BOLD}$MADE_CODE${RESET}"
        echo
    elif [ "$USED_CODE" = yes ]; then
        ok "on, shown as \"$BT_NAME\", with the code from the app. In the app: Pair with Bluetooth, Pair with the code on this phone."
    elif [ "$DISPLAY_LINK" = yes ]; then
        ok "on, shown as \"$BT_NAME\". In the app: Pi > Connection > Bluetooth, Pair with Bluetooth (Android: Pair), Get the first key through your server."
    else
        ok "on, shown as \"$BT_NAME\", with the key the phones already use."
    fi
    # A Raspberry Pi 4 user, 5 December 2026: paired through bluetoothctl, waited for a code from the Pi, and the
    # detector was still in its start-up checks, so nothing was on the air yet.
    echo "  Phones find it once the detector runs, after its start-up checks. Set it up in the app only: there is"
    echo "  no pairing in the phone's Bluetooth settings or bluetoothctl, and no code comes from this Pi there."
    [ "$DISPLAY_LINK" = yes ] || install_publisher
elif [ "$BLUETOOTH" = no ]; then
    if [ -f "$HOME/.config/slot17-bluetooth.json" ]; then
        python3 -B "$BT_SETTINGS" --off >/dev/null && ok "switched off"
    else
        python3 -B "$BT_SETTINGS" --off >/dev/null || true       # a setup run again keeps this "no"
        note "skipped. You can switch it on later with: bash setup.sh car --bluetooth"
    fi
fi

# --- 10. notifications --------------------------------------------------------
step "Phone notifications (optional)"
if [ "$NOTIFY" = ask ]; then
    if [ "$YES" = 1 ]; then NOTIFY=no
    else
        echo "  Pushover (pushover.net, a small one-off fee) can send messages to your phone: faults, such as"
        echo "  'receiver hears nothing', each start, and matches. You need its app token and your user key."
        ask_yes "Set up Pushover notifications now?" n && NOTIFY=yes || NOTIFY=no
    fi
fi
if [ "$NOTIFY" = yes ]; then
    if [ "$YES" = 1 ] || [ ! -t 0 ]; then
        note "skipped: Pushover's two keys are typed in, so run this in a terminal: bash setup.sh car --notify"
    else
        sudo bash "$HERE/install-notify.sh" --user-account "$RUN_USER" --ask || note "Pushover's settings weren't changed (the line above says why). The rest goes on."
    fi
else
    note "skipped; notifications set up before stay as they are"
fi

# --- 10b. the Pi's own screen (only when asked) ----------------------
if [ "$SCREEN" = yes ]; then
    step "The Pi's own screen"
    # The screen's data comes from the publisher; since 27 November 2026 it runs without a display server too
    # (until then a screen set up without one showed no data).
    install_publisher
    if [ "$(awk '/^MemTotal/ {print $2}' /proc/meminfo)" -lt 3000000 ]; then
        note "the screen's browser takes several hundred MB of memory. If this Pi gets slow, switch it off: bash setup.sh car --no-screen"
    fi
    sudo bash "$HERE/install-screen.sh" --user "$RUN_USER"
elif [ "$SCREEN" = no ] && [ -f /etc/systemd/system/slot17-screen.service ]; then     # with and without a desktop
    step "The Pi's own screen"
    sudo bash "$HERE/install-screen.sh" --user "$RUN_USER" --off
fi

# --- 11. calibration ----------------------------------------------------------
step "The receiver's frequency"
# Since 1.9.2 the detector learns the receiver's frequency error from the bursts it recognises (p0/autocal.py),
# so the setup no longer asks. The downlink capture stays for --calibrate: a rough start for a receiver too far off
# for any burst to be recognised (more than about 8 ppm, such as an RTL-SDR stick without a TCXO).
if [ "$CALIBRATE" = ask ]; then
    CALIBRATE=no
    ok "nothing to do: the detector learns it by itself from the signals it recognises while you drive"
    [ "${RECEIVER:-airspy}" != rtlsdr2 ] || note "sticks without a TCXO (more than about 8 ppm off) need a start: bash setup.sh car --calibrate --no-start, with the detector stopped."
fi
# Did the detector already use the receiver in this power-up? systemd keeps the monotonic time the service last
# became active, 0 until it has run once since boot. The setup only runs with the detector stopped, so a re-run
# (an update, Bluetooth or the screen switched later) came after an opening; until 26 November 2026 its default
# answers calibrated or started it, a second opening (found in review).
# systemd forgets the time of a stopped unit that nothing wants (a detector without autostart), so this boot's
# journal of the service counts too.
RAN_THIS_BOOT=0
case "$(systemctl show "$SERVICE" -p ActiveEnterTimestampMonotonic --value 2>/dev/null || true)" in
    ""|0) ;;
    *) RAN_THIS_BOOT=1 ;;
esac
# A calibration on its own leaves no trace there, so it notes the boot it was done in.
CALIBRATED_IN="$HOME/.config/slot17-calibrated-boot"
BOOT_ID="$(cat /proc/sys/kernel/random/boot_id 2>/dev/null || true)"
CALIBRATED_NOW=0
if [ -n "$BOOT_ID" ] && [ "$(cat "$CALIBRATED_IN" 2>/dev/null || true)" = "$BOOT_ID" ]; then CALIBRATED_NOW=1; fi
if [ "$RAN_THIS_BOOT" = 0 ] && [ -n "$(journalctl -b -u "$SERVICE" -q -n 1 --no-pager 2>/dev/null || true)" ]; then
    RAN_THIS_BOOT=1
fi
if [ "$CALIBRATE" = yes ] && ! receiver_present; then
    note "no $(receiver_name "${RECEIVER:-airspy}") found on USB, so this is skipped. Plug it in and run: bash setup.sh car --calibrate --no-display --no-notify"
    CALIBRATE=no
fi
RECEIVER_OPENED=0
OPENED_BY="the detector has already used the receiver in this power-up"
[ "$RAN_THIS_BOOT" = 1 ] && RECEIVER_OPENED=1
if [ "$CALIBRATED_NOW" = 1 ]; then
    RECEIVER_OPENED=1; OPENED_BY="a calibration has already used the receiver in this power-up"
    if [ "$CALIBRATE" = yes ]; then
        CALIBRATE=no
        note "not calibrated again: once per power-up, because a receiver can stop responding. Cut the power first."
    fi
fi
if [ "$CALIBRATE" = yes ]; then
    [ "$RAN_THIS_BOOT" = 1 ] && note "the detector has already used the receiver in this power-up: if it stops responding, unplug it, plug it back in and power-cycle the computer."
    RECEIVER_OPENED=1       # whether the capture worked or not, the receiver has been opened once this power-up
    OPENED_BY="the calibration has just used the receiver"
    mkdir -p "$(dirname "$CALIBRATED_IN")"; printf '%s\n' "$BOOT_ID" > "$CALIBRATED_IN"
    # A tag of its own, so calibration measures exactly this capture, never an older one from another receiver
    # (until 24 November 2026 it measured the newest files, whatever made them).
    CAL_TAG="downlink-calibration-$(date +%s)-$$"
    CAL_DIR="$(python3 -B -c 'import sys; sys.path.insert(0, sys.argv[1]); import paths; print(paths.IQ_DIR)' "$PROJECT/p0")"
    CAPTURE=(python3 -B "$PROJECT/p0/capture.py" --freq 392.5 --secs 4 --rate 3 --lna 12 --mixer 12 --vga 12
             --receiver "${RECEIVER:-airspy}" --tag "$CAL_TAG")
    # Just added to plugdev by install-rtlsdr.sh, this shell doesn't have the group yet, so the sticks wouldn't
    # open; sg gives it now (found in review, 26 November 2026).
    if [ "${RECEIVER:-airspy}" = rtlsdr2 ] && ! id -nG | grep -qw plugdev \
            && getent group plugdev 2>/dev/null | grep -qw "$RUN_USER"; then
        run_capture() { sg plugdev -c "$(printf '%q ' "${CAPTURE[@]}")"; }
    else
        run_capture() { "${CAPTURE[@]}"; }
    fi
    if run_capture >/dev/null 2>&1 \
       && CAL_FILES=("$CAL_DIR"/*_"$CAL_TAG"_*.iq) && [ -f "${CAL_FILES[0]}" ] \
       && (cd "$PROJECT/p0" && python3 -B calibrate.py "${CAL_FILES[@]}" 2>&1 | tail -4); then
        ok "calibrated; saved in p0/calibration.local.json. The detector refines it from the bursts it recognises."
    else
        note "calibration didn't work. Common reasons: no TETRA base stations in 390-395 MHz where you are, or the antenna isn't connected. The detector still runs, without a frequency correction. If the receiver stops responding, unplug it and plug it back in."
    fi
fi

# --- 12. start ----------------------------------------------------------------
step "Starting the detector"
next_start() { [ "$AUTOSTART" = 0 ] && echo "After the next power-up, start it with: sudo systemctl start $SERVICE" || echo "It starts by itself at the next power-up."; }
# One opening of the receiver per power-up: an Airspy can stop responding when it is started a second time
# (README, Limits). Until 24 November 2026 the two default answers calibrated and then started it (found in
# review); now a calibration leaves the start to the next power-up, even when --start was given.
if [ "$RECEIVER_OPENED" = 1 ] && [ "$START" != no ]; then
    START=no
    note "not started now: $OPENED_BY, and a second start in the same power-up can make it stop responding. $(next_start)"
fi
if [ "$START" = ask ]; then
    if receiver_present; then
        ask_yes "Start it now?" y && START=yes || START=no
    else
        START=no
        note "not started, because no $(receiver_name "${RECEIVER:-airspy}") is plugged in. $(next_start)"
    fi
elif [ "$START" = yes ] && ! receiver_present; then
    # First boot asks to start when any known receiver is on USB; one stick of a pair isn't the receiver chosen.
    START=no
    note "not started: the $(receiver_name "${RECEIVER:-airspy}") isn't all plugged in (both sticks, for the RTL-SDR pair). $(next_start)"
fi
if [ "$START" = yes ]; then
    echo "  This waits until it has analysed its first signals: about a minute, longer on a slower computer."
    if sudo systemctl start "$SERVICE"; then
        ok "the detector is running"
        python3 -B "$PROJECT/p0/status.py" --heartbeat /run/tetra/watch.heartbeat 2>/dev/null | head -6 || true
    else
        journalctl -u "$SERVICE" -n 15 --no-pager 2>/dev/null | tail -15 || true
        die "the detector didn't start; the lines above say why. Don't keep retrying: if the receiver stopped responding, unplug it, plug it back in, and run: sudo systemctl start $SERVICE"
    fi
fi

step "Finished"
choice() { case "$2" in yes|on) printf '  %-24s%s\n' "$1" on ;; no|off) printf '  %-24s%s\n' "$1" off ;; *) printf '  %-24s%s\n' "$1" "$2" ;; esac; }
echo "  Your choices. Updates keep them. To change one, run this setup again (bash setup.sh car --help lists"
echo "  every option); recordings, Bluetooth and alerts also change in the app."
printf '  %-24s%s\n' "Receiver" "$(receiver_name "${RECEIVER:-airspy}")"
[ -f "$KEY_FILE" ] && choice "Updates by themselves" yes || choice "Updates by themselves" no
# As they are now on this Pi, not as they were asked for: a step can be skipped or fail.
[ "$(systemctl is-enabled "$SERVICE" 2>/dev/null || true)" = enabled ] && choice "Starts at power-up" yes || choice "Starts at power-up" no
choice "Recordings" "$(recording_now)"
[ -f "$DISPLAY_CONFIG" ] && choice "Display server" yes || choice "Display server" no
python3 -B "$BT_SETTINGS" --show 2>/dev/null | grep -q '"on": true' && choice "Bluetooth" yes || choice "Bluetooth" no
echo
if [ ! -f "$DISPLAY_CONFIG" ] && ! python3 -B "$BT_SETTINGS" --show 2>/dev/null | grep -q '"on": true'; then
    note "no phone can reach this Pi yet: it has neither Bluetooth nor a display server. Run this setup again in a terminal to add one."
    echo
fi
if [ -n "${MADE_CODE:-}" ]; then
    echo "  Next: open the Slot17 app, tap Pair with Bluetooth and type this code under Code from the Pi:"
    echo
    echo "      ${BOLD}$MADE_CODE${RESET}"
    echo
fi
cat <<EOF
  Check it any time:     python3 $PROJECT/p0/status.py --heartbeat /run/tetra/watch.heartbeat
  Follow its log:        journalctl -u $SERVICE -f
  Stop it:               sudo systemctl stop $SERVICE
  See this setup again:  bash $PROJECT/setup.sh car --check
EOF
