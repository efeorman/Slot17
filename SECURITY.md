# Security

Slot17 is a receive-only project. It has no transmit path and does not decrypt or listen to any content.

## Reporting a problem

Don't open a public issue for a security problem. Use **Report a vulnerability** on the repository's Security tab, if it's enabled, or contact the owner privately through GitHub.

## How it is protected

| Layer | Protection |
|---|---|
| Keys | The server creates random keys, stores them with owner-only access outside Git, and checks them in constant time |
| Requests | Size limits, deadlines for headers and bodies, and limits per connection and address |
| Input | Every value is rebuilt from known, typed, bounded fields; wrong types and invalid numbers are refused |
| Browser | A strict content security policy, an HttpOnly cookie, and same-origin checks on commands |
| Commands | Each one is single use, and stop and power off expire so they can't fire on a later drive. A sighting, a Pushover or recording switch and a Bluetooth switch or name wait up to a day, so they reach the Pi on its next drive; none of them can start or stop the detector. The Pi knows only these requests: stop, power off, save a recording, send its log, run its setup check, the Pushover, recording and Bluetooth switches, the Bluetooth name, and a support package |
| The Pi | Accepts no incoming connections from the internet; with Bluetooth on, phones nearby can connect over Bluetooth (next row). Its two permissions allow one exact command each (stop the detector, power off), and there is no start or reboot command |
| Bluetooth | Optional. Everything the Pi sends over Bluetooth is signed with a key that reaches the phones only through the server or as a pairing code you type; a phone without it sees nothing it can trust. Since 1.6.0 the Pi also takes the requests above over Bluetooth, except switching Bluetooth on and the key: each piece must be signed with the same key and name one of the Pi's last 300 frames, and each request is carried out once by its id, whichever route brings it, so a recorded one can't be played back |
| Support packages | Made on the Pi without keys, passwords or the private link; places only when the person chooses them (one made before 1.14.0 and app 1.16.0 can hold the places of notes: make a new one instead of sending it on). Kept on the person's own server (the newest three, 150 MB together). Sent to the Slot17 team only with the person's consent, to an inbox that can't be read from the internet and deletes each package after 30 days; the phone, or the person's server for a forwarded one, keeps the token that takes it back sooner |
| Credentials | Pushover keys are kept in `~/.config/tetra-pushover.json` on the Pi, readable by its user only, and never in the queue of messages on disk |
| Logs | Uploaded logs get names chosen by the server, with limits on count and size |

## Known weaknesses

These are accepted for the current private use. **Fix the first two before anyone else relies on this.**

- **Plain HTTP on a server of your own:** keys, locations and commands travel unencrypted. Anyone who can watch the connection can read the keys and use them. Hosted servers (`name.slot17.cloud`) use HTTPS.
- **One viewer key does everything:** the same key views data, sends every request above, stops the detector and powers off the Pi.
- **Bluetooth is signed, not encrypted:** no pairing is asked, so a phone nearby that connects can read what the Pi sends: the alerts, and its state, which includes its health, its drives, its setup check, the network it uses and, with a 4G stick, the stick's provider and mobile cell, and a Pi log sent to a phone over Bluetooth. It can't change anything. The Pi is also visible to Bluetooth scanners under its name whenever Bluetooth is on. Switch Bluetooth off (in the app, or with the detector stopped `bash ~/Slot17/setup.sh car --no-bluetooth --no-start`) if that matters to you.
- **Distributed attacks:** the limits hold against one attacking machine in local tests, but a large distributed attack would still overwhelm the server.
- **Sighting rate:** there's no separate rate limit on sightings for someone who holds the key.
- **App transport:** the apps allow plain HTTP (`NSAllowsArbitraryLoads` on iPhone, `cleartextTrafficPermitted` on Android) because a server of your own uses it.

## Running a server

- Run it as an ordinary user, never as root.
- Keep `config.json` at mode `0600`.
- If your link has been shared, make new keys: `sudo rm /opt/slot17-display/config.json`, then `bash ~/Slot17/setup.sh server` again, with `--port` if yours isn't 5732 (running it with the old file there keeps the old keys). On the Pi, with the detector stopped, run `bash ~/Slot17/setup.sh car --server ADDRESS --no-calibrate --no-start` and paste the new Pi key when it asks (so it stays out of the command history), and paste the new link into the app. On a hosted server, `/server new-keys` in the Discord does this.
- Open only this service's port (5732, unless you chose another).
- If you set up Bluetooth on 1.6.0 where strangers could have been in range, make a new Bluetooth key once you have 1.6.1: `python3 -B ~/Slot17/p0/bluetooth_config.py --new-key` on the Pi, then set each phone up again. In 1.6.0 the key also went out in the Pi's Bluetooth state for 5 minutes after a phone set up Bluetooth.
