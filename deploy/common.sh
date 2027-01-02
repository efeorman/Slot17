# Shared helpers for the setup scripts. Sourced, not run.

YES="${YES:-0}"
BOLD=$'\033[1m'; GREEN=$'\033[32m'; YELLOW=$'\033[33m'; RED=$'\033[31m'; RESET=$'\033[0m'
if [ ! -t 1 ]; then BOLD=""; GREEN=""; YELLOW=""; RED=""; RESET=""; fi

step() { printf '\n%s== %s ==%s\n' "$BOLD" "$*" "$RESET"; }
ok()   { printf '%s  ok:%s %s\n' "$GREEN" "$RESET" "$*"; }
note() { printf '%s  note:%s %s\n' "$YELLOW" "$RESET" "$*"; }
die()  { printf '\n%sStopped:%s %s\n' "$RED" "$RESET" "$*" >&2; exit 1; }

# ask_yes "Question" default(y|n) -> returns 0 for yes. With --yes, takes the default.
ask_yes() {
    local question="$1" default="$2" answer hint
    if [ "$default" = y ]; then hint="Y/n"; else hint="y/N"; fi
    if [ "$YES" = 1 ] || [ ! -t 0 ]; then
        [ "$default" = y ]
        return
    fi
    while true; do
        read -r -p "  $question [$hint] " answer || { echo; die "no answer came in, so the setup stops here. Run it again to go on."; }
        case "${answer:-$default}" in
            [Yy]|[Yy][Ee][Ss]) return 0 ;;
            [Nn]|[Nn][Oo]) return 1 ;;
            *) echo "  Type y for yes or n for no; Enter takes the one in capitals." ;;
        esac
    done
}

# ask_text "Question" -> prints the answer. Empty when not interactive.
ask_text() {
    local answer=""
    if [ "$YES" != 1 ] && [ -t 0 ]; then
        read -r -p "  $1 " answer || die "no answer came in, so the setup stops here. Run it again to go on."
    fi
    printf '%s' "$answer"
}

# run_checks LOG command...: runs it with its output in LOG, and says which part of the self-test is done meanwhile.
run_checks() {
    local log="$1" pid done=0 now; shift
    "$@" >"$log" 2>&1 &
    pid=$!
    trap 'kill "$pid" 2>/dev/null; exit 130' INT        # a command in the background doesn't get Ctrl+C by itself
    while kill -0 "$pid" 2>/dev/null; do
        sleep 1
        now="$(grep -c '^Ran ' "$log" || true)"
        if [ "$now" -gt "$done" ] && [ "$now" -lt 3 ]; then done="$now"; echo "  part $done of 3 done"; fi
    done
    wait "$pid" && now=0 || now=$?
    trap - INT
    return "$now"
}

# The comment at the top of the script that is running, as its --help.
own_help() { awk 'NR > 1 { if (!/^#/) exit; sub(/^# ?/, ""); print }' "$0"; }

need_debian() {
    command -v apt-get >/dev/null || die "this needs a Debian-based system (Raspberry Pi OS, Debian or Ubuntu)."
    command -v systemctl >/dev/null || [ "${NO_SERVICES:-0}" = 1 ] || die "this needs systemd."
}

# Nothing installs or runs the checks beside the detector, or beside the image's first start, which installs Slot17
# by itself: both hold the receiver lock. "activating" counts too: `systemctl is-active --quiet` is true only once the
# detector runs, and its checks before the receiver opens take minutes on a slower Pi (a Raspberry Pi 4,
# 5 December 2026: the setup stopped with "another detector already owns this runtime lock").
# install.sh has its own copy.
refuse_if_busy() {
    case "$(systemctl is-active tetra-detector.service 2>/dev/null || true)" in
        active|reloading) die "the detector is running. Stop it first with: sudo systemctl stop tetra-detector.service" ;;
        activating) die "the detector is starting. Stop it first with: sudo systemctl stop tetra-detector.service" ;;
        deactivating) die "the detector is stopping. Wait a moment, then run this again." ;;
    esac
    if [ -z "${SLOT17_FIRST_START:-}" ] && [ "$(systemctl is-active slot17-firstboot.service 2>/dev/null || true)" = activating ]; then
        die "the Pi is still doing its first start, which installs Slot17 from slot17.txt by itself. Wait until it has finished (tail -f /boot/firmware/slot17-setup.log shows how far it is), then run this again if you still need to."
    fi
}

# pi-bluetooth (bthelper) sets up a Raspberry Pi's own Bluetooth. Raspberry Pi OS with a desktop has it, Lite
# doesn't, and a Raspberry Pi 4 on 1.9.4 had Bluetooth only after it was installed by hand (5 December 2026). It
# exists only in Raspberry Pi OS's own archive: so on a Raspberry Pi with that archive. Arguments for the tests.
wants_pi_bluetooth() {
    local model="${1:-/proc/device-tree/model}" apt="${2:-/etc/apt}"
    grep -q -a "Raspberry Pi" "$model" 2>/dev/null || return 1
    grep -r -q -s -E "archive\.raspberrypi\.(com|org)" "$apt/sources.list" "$apt/sources.list.d"
}

need_normal_user() {
    [ "$(id -u)" != 0 ] || die "run this as your normal user, not as root or with sudo. It asks for your password when it needs it."
    if ! sudo -n true 2>/dev/null; then
        echo "  Some steps need administrator rights, so sudo may ask for your password."
        sudo -v || die "this user can't use sudo."
    fi
}

# apt-get as root. A Pi that was just set up often installs Debian's own updates first, in the background, and apt-get
# refuses to work beside that: wait for it, up to 10 minutes.
apt_get() {
    local err tries=0 status
    err="$(mktemp)"
    while :; do
        status=0
        sudo env DEBIAN_FRONTEND=noninteractive LC_ALL=C apt-get "$@" >/dev/null 2>"$err" || status=$?
        if [ "$status" = 0 ] || [ "$tries" -ge 120 ] || ! grep -qE 'Could not get lock|Unable to (acquire|lock)' "$err"; then break; fi
        [ "$tries" -gt 0 ] || echo "  This computer is installing its own updates at the moment; waiting for it (up to 10 minutes)."
        tries=$((tries + 1)); sleep "${APT_WAIT_S:-5}"
    done
    [ "$status" = 0 ] || cat "$err" >&2
    rm -f "$err"
    return "$status"
}
apt_install() {
    step "Installing packages"
    echo "  $*"
    # Everything already there (the Pi image has these): nothing to fetch, so a first start without internet goes on
    # (found in review, 26 November 2026: apt-get update ran, and failed, even then).
    local p missing=0
    for p in "$@"; do
        [ "$(dpkg-query -W -f='${Status}' "$p" 2>/dev/null)" = "install ok installed" ] || missing=1
    done
    if [ "$missing" = 0 ]; then ok "already installed"; return 0; fi
    apt_get update -qq || die "apt-get update failed. Is the internet connection working?"
    apt_get install -y -qq "$@" || die "installing packages failed."
    ok "packages installed"
}

python_ok() {
    python3 - <<'EOF' 2>/dev/null
import sys
raise SystemExit(0 if sys.version_info >= (3, 10) else 1)
EOF
}
