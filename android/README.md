# Slot17 for Android

The Android version of the iPhone app in `ios/`: the same functions, built the Android way (Kotlin,
Jetpack Compose, Material 3) instead of copied screen by screen.

## Layout

| Folder | What |
|---|---|
| `core/` | The rules, without Android: server messages, link timing, sound decisions, status words, sightings, update and fault notices. A port of `ios/Slot17/Core`, tested against `../shared/parity` (the iOS tests read its Bluetooth frames). |
| `app/` | The Android app: screens (`ui/`), sound, background service, notifications, widgets and tiles. |
| `../shared/i18n` | The words of both apps in every language ([BUILD.md](../docs/BUILD.md#the-apps-languages)). |
| `scripts/gradle-bootstrap.sh` | Fetches the pinned Gradle with its checksum and makes `./gradlew`, if the wrapper isn't there yet. |

## Building

On Codemagic, workflow **android** (`codemagic.yaml`): the core tests, a debug APK and a release APK in one build.
Locally, with JDK 17 or newer and the Android SDK: `bash scripts/gradle-bootstrap.sh`, then
`./gradlew :core:test :app:assembleDebug`.

Versions (in `gradle/libs.versions.toml`) are chosen for working together, not for being newest:
Android Gradle Plugin 8.13, Kotlin 2.2, Gradle 8.14.

**For Google Play:** `./gradlew :app:bundlePlay` (or `:app:assemblePlay`). That build type adds what is in `app/src/play`: the page on Android
Auto's screen (`CarScreen.kt`, its picture in `CarPicture.kt`, its pop-ups in `CarPopup.kt`; category IOT, no surface and no map permission), and takes out the app's own updater,
which Google Play doesn't allow. `CarScreenTest` runs the page through Google's test kit and draws the pictures (`build/screenshots/car-*`).

## iPhone to Android

| iPhone | Android |
|---|---|
| Sound with the screen locked | A foreground service that keeps the link and plays the sounds |
| Live Activity | An ongoing notification (Live Updates on Android 16) |
| Lock Screen and Home Screen widgets | Home screen widgets |
| Control Center controls | Quick Settings tiles |
| Live Activity on CarPlay | Urgent beeps as messages on the Android Auto screen, read out by Android Auto; a spoken reply ("police", "nothing", in the app's language) is a sighting. Settings, Notification and car. The sounds follow the phone's audio to the car either way |
| Settings, Lock Screen and car | Settings, Notification and car |
| Apple's own controls, light or dark with the phone | Material 3, light or dark with the phone |

## Status

1.7.0: every screen, the live link, sound with the screen off (foreground service), the ongoing notice,
the home screen widget and two Quick Settings tiles. The build draws every screen as a picture
(`app/build/screenshots`). The release is signed with the key in Codemagic's `android_signing` group.
1.8.0: urgent beeps on Android Auto (`AutoMessages.kt`, rules in `core/CarMessages.kt`).
Published with release 1.3.0 as `Slot17.apk` (1.7.0). The iPhone tests read `shared/parity/ble-frames.json` too;
the other two shared files are only read here.
1.9.0: Bluetooth to the car computer (`BluetoothLink.kt`, `BluetoothRoute.kt`; the frames in `core/Bluetooth.kt`,
tested against `shared/parity/ble-frames.json`): companion device pairing, a GATT link that reconnects by itself,
and the Settings card. Not yet: starting the app when the Pi appears.
1.10.0: support packages from the Pi screen. 1.10.1: Bluetooth reconnects after a failed read instead of staying
silent. 1.11.0 (Pi 1.6.0): everything over Bluetooth, so the app works where neither the phone nor the
Pi has internet: the whole state, the Pi screen's actions and the Pi log; an action with no answer over
Bluetooth within 8 s also goes through the server, and setting up again needs no server once the phone has the key.
1.12.0: Bluetooth without a server, with a pairing code. 1.12.1: a long value beside a label no longer squeezes the
label (a user's Samsung showed "On the car computer" one letter wide, drawn through its value), and the system's
navigation bar stays hidden until a swipe up from the bottom edge. 1.12.2: the Bluetooth feed applies immediate
channel and status frames on top of the 2-second car state instead of holding meters and detector state behind the
older snapshot. 1.12.3: after a beep its
channel and strength stay first for 10 s, and a repeated tap in the notice is answered once. 1.12.4: after a gap in coverage it
asks the server over a new connection after 2.5 s, and a slow request no longer makes ages too high. 1.12.5: the tone for a
signal in a call also plays over Bluetooth. 1.13.0: radios switched on but not talking in violet with a STANDBY badge,
their number, how long and "rising", also in the notification; an optional soft tick for them (Settings, Sound for
radios on standby), off unless chosen. 1.14.0: idle radios from 10 dB, the weak ones after every match; a double pip for
one very close; support packages straight to the team; a sound counts as played only once the phone took it. 1.15.0: the new
design with four tabs (Live, History, Pi, Settings) and 31 languages, the same as the iPhone app 1.15.0. Radios on
standby are now called idle radios, and their sound is under Settings, Sounds, Idle radios; Bluetooth is under Pi,
Connection; support packages are under Pi, Get help.
