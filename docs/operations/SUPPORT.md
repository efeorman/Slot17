# A support package: everything someone needs to help you

When something goes wrong (the detector is degraded, nothing reaches the phone, the connection keeps dropping),
the person helping you needs more than a screenshot. A support package is one zip with all of it. Make it in the
app, or with one command on the Pi.

## From the app (1.5.0)

Tap **Pi**, then **Get help**. Since 1.12 a package can go **straight to the Slot17 team**, with or
without a server of your own and over Bluetooth too (see [Straight to the team](#straight-to-the-team-112) below);
with a server you choose under **Send to**: **The Slot17 team** or **My own server**. The steps for your own server:

1. Under **Package**, choose **Quick check**, **One drive** or **Everything** (see the choices below). For a drive, pick it from the list:
   the Pi sends its newest drives with their real start times. You can keep only part of it, in
   minutes after the start. Without the drive's corrected start time, sightings and recordings are left out then, and other
   events can cover the whole drive.
2. **This phone's log** is on; **Places and phone data** is off, and asks before it goes on:
   it adds every place this phone recorded in the last day. **Exactly what is in it** lists the rest.
3. Tap **Review and send**, and confirm. The Pi makes it at the lowest priority and uploads it to your display
   server in pieces (a lost piece is sent again), and the app shows how far it is. Your server adds the phone's
   files to it and keeps the newest three. It takes the newest files a phone sent it in the last hour, so if more
   phones use your server they can be another phone's. A long route is shortened.
4. Then tap a package under **On your server**:
   - **Share or save** (Android: **Save or share**): the phone's share sheet, to save it or send it with any app.
   - **Forward to the Slot17 team**, after you agree. You get a code such as `S17-7K3Q9X` to tell them in
     the Discord. It goes to the team's inbox at support.slot17.cloud, which nobody can read from the internet,
     and deletes it after 30 days. **Take back the team's copy** deletes it there sooner. A server older than 1.12 sends at most
     50 MB this way; a newer one sends anything it keeps (up to 120 MB).
   - **Delete**: from your server, and from the team's inbox too if you sent it. To be sure, take back the team's copy
     first: when the inbox can't be reached, or your server has already dropped an older package, that copy stays until
     its 30 days are over.

On the web page, **Logs**, then **Support packages**, lists them with a **Download** link. It needs Pi software 1.5.0 and
the app 1.8.0 (iPhone) or 1.10.0 (Android). Signed updates bring it to the Pi by themselves.

## Straight to the team (1.12)

For everyone, also without a server: choose what to include as above, keep **The Slot17 team**, and tap **Review and
send**. After you agree:

1. The phone asks the team's inbox at support.slot17.cloud for a code such as `S17-7K3Q9X`, and sends its own log
   there (and the drive data with places, only when you switched that on). This needs internet on the phone.
2. It hands the code to the Pi, over Bluetooth or through your server. The Pi makes the package and sends it itself,
   **up to 10 GB**, in pieces of 8 MB over its own internet (Wi-Fi, a hotspot or a 4G stick). After a dropped
   connection it goes on where it stopped; an hour without any piece getting through, and it gives up and says so.
3. The inbox checks that the whole package arrived and is a real support package. The list **At the
   Slot17 team** shows each code and how far it is ("Arriving: 2.50 GB of 7.00 GB"), also when you are out of the
   Pi's reach. Tell us the code in the Discord. **Take it back** deletes it from the inbox at once; otherwise it goes after
   30 days.

A package of a whole drive with its recordings can be gigabytes: make it at home on Wi-Fi, after the drive. The Pi
first checks there is room on its card for it, and keeps 2 GB free for the detector.

## On the Pi

```bash
bash ~/Slot17/setup.sh logs
```

It asks what to include, makes `~/slot17-support-<date and time>.zip` and prints where it is. Copy it to your
computer with, on that computer:

```bash
scp 'pi@raspberrypi.local:slot17-support-*.zip' .      # your own user name and the Pi's name or address
```

## The three choices

| Choice | What is in it | Size | When |
|---|---|---|---|
| **Quick check** (recommended) | The report, the setup check, versions, power, USB and network, the settings, the last 3,000 lines of the two newest boots' logs, and the summaries of the last 5 drives | under 1 MB | "Why is it degraded / not connecting / not working?" Usually enough |
| **One drive** | All of that, plus one drive's events (every match and health reading, without the detector's per-candidate lines), its sightings, and the logs of up to six boots | 1 to 15 MB | One drive that went wrong |
| **Everything** (from one drive) | Everything that was saved of the drive: with recording on also every candidate line and channel table, and on request its recordings of busy moments (up to 7.5 MB each; not those of your sightings) | 100 MB and more | Deep analysis, at home |

For a drive you can keep only part of it, in minutes after its start: `--window 30-50`.

Without questions, for scripts or other tools:

```bash
python3 -B ~/Slot17/p0/support.py                       # quick check
python3 -B ~/Slot17/p0/support.py --list                # the drives, with their real start times
python3 -B ~/Slot17/p0/support.py --drive SESSION --window 30-50
python3 -B ~/Slot17/p0/support.py --drive SESSION --everything --recordings --out /tmp/package.zip
```

## What a reviewer finds in it

| File | |
|---|---|
| `REPORT.txt` | First in the zip: the setup check's verdicts, then per drive its start (corrected; folder names can be wrong because the Pi has no clock), length, matches, faults, samples dropped after the start and interference |
| `doctor.json` | `bash ~/Slot17/setup.sh doctor`, all verdicts |
| `system.txt` | The version that runs, the computer, power (`get_throttled`, supply voltage), temperature, USB, network and routes, disk, memory, clock, the boots, the services, Bluetooth |
| `start-check.json` | The check at the last start (from 1.9.10): passed or not, which tests failed and why, and after a failure whether the app was told and a fix fetched |
| `update-status.json` | The signed updates: installed, waiting, rejected or failed, with the reason |
| `settings.json` | Calibration, Bluetooth (on or off and the name), the Pushover switch, whether a display server and signed updates are set up, the service files' start lines |
| `journal/` | The system log per boot, without the detector's per-candidate lines (their number is noted) |
| `drives/<session>/` | `summary.json`, `session-time.json`, `session.json`, and with a drive chosen its `events.jsonl` and sightings |
| `manifest.json` | What is in it and what never is, and the detector's dropped samples before and after the package was made |

## What never goes in

The display server's key, Pushover's tokens, the Bluetooth key, the signing key, Wi-Fi passwords and SSH keys.
The logs, events, sightings and state files also pass a filter that removes what looks like a password, token or key.
A filter can miss something, so look before you share. The Pi
keeps no places, and those an app before 1.16.0 put in a note are removed; a package has places only when you add the phone's drive data in the app. A package made before 1.14.0 and app 1.16.0 can hold the places of your notes even with **Places and phone data** off: make a new one instead of sending it on. What is in it is still yours: drive times, network names and the base stations it
heard tell someone roughly when and where you drove, so send it only to people you trust.

## Safe while the detector runs

It only reads, at the lowest priority, and pauses briefly every 256 KB, so a capture keeps its share. The
manifest records the dropped samples before and after, so the cost is measured, not assumed. "Everything" reads
hundreds of megabytes: do it with the car parked at home.

The system log keeps about a day on a busy Pi, so make the package soon after the drive that went
wrong.
