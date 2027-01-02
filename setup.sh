#!/usr/bin/env bash
# Slot17 setup. Run it from the Slot17 folder as your normal user:
#
#     bash setup.sh              asks what this machine is
#     bash setup.sh car          the Pi: the computer in the car, with the receiver
#     bash setup.sh server       the display server the phone connects to
#     bash setup.sh car --check  only report what is installed; changes nothing
#     bash setup.sh modem        optional, on the Pi: a ZTE MF833N 4G stick
#     bash setup.sh doctor       one plain verdict per part: why does it not work? Changes nothing
#     bash setup.sh recording on|off   on the Pi: save recordings and measurements (off unless turned on)
#     bash setup.sh logs         a support package: one zip with what someone needs to review this Pi
#
# Add --help after car, server or modem to see every option.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

role="${1:-}"
case "$role" in
    car|server|modem) shift ;;
    doctor) shift; exec python3 "$HERE/deploy/doctor.py" "$@" ;;
    recording) shift; exec python3 -B "$HERE/p0/recording.py" "$@" ;;
    logs) shift; [ $# -gt 0 ] || set -- --ask; exec python3 -B "$HERE/p0/support.py" "$@" ;;
    -h|--help) awk 'NR > 1 { if (!/^#/) exit; sub(/^# ?/, ""); print }' "$0"; exit 0 ;;
    "")
        if [ ! -t 0 ]; then
            echo "Say which machine this is: bash $HERE/setup.sh car, or bash $HERE/setup.sh server" >&2
            exit 2
        fi
        cat <<'EOF'

Slot17 setup. What is this machine?

  1) The Pi: the computer in the car (a Raspberry Pi), with its radio receiver
  2) The display server: a Linux server the phone and the Pi can reach

EOF
        while [ -z "$role" ]; do
            read -r -p "Type 1 or 2 and press Enter: " choice || exit 2
            case "$choice" in
                1) role=car ;;
                2) role=server ;;
            esac
        done ;;
    *) echo "Unknown choice '$role'. Use: bash setup.sh car, bash setup.sh server, bash setup.sh modem, bash setup.sh doctor, bash setup.sh recording or bash setup.sh logs" >&2; exit 2 ;;
esac

exec bash "$HERE/deploy/setup-$role.sh" "$@"
