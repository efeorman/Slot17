# Changelog

What changed, why, and what was tried and left out. Newest first. Figures come from our own car, receiver and drives; yours will differ.

## 1.14.0: the same detection for less work, and recording is off unless you turn it on (2 January 2027)

iPhone app 1.16.0, Android app 1.16.0.

**The detector needs much less processor time, with the same results.** The receiver's samples stay as they are and are converted a few
thousand at a time, where they are needed, instead of a whole window at once. The channel grid does the same, on one thread, the way the Raspberry Pi 4 mode
already did. A candidate check no longer looks for the same burst three times or designs the same filters again. On a Raspberry Pi 5 the
analysis of a quiet window went from about 120 to 70 ms and that of a busy one from 190 to 120 ms, without recordings on either side. The
decisions were identical to before in everything compared: 121 windows with 149 matches and 9 idle-radio pulses, and 709 saved signals
of a drive. Where a computer had too little time to check everything, it now gets further, so there it can find more.

**The buffer holds 10 seconds instead of 15**, which saves about 120 MB of memory. A sighting needs 8. With recording off the detector also gives
back what it has read, so most of the other 240 MB are free as well (on a Pi 5 it uses 146 MB in all instead of 352). When it falls behind, it can still hold the full 10 seconds. On Linux only; elsewhere the buffer keeps its memory.

**Less work in an empty channel.** A channel without four measurements in a row above the threshold can't hold a burst and is passed over at
once, and the search for idle radios only works out a channel's other tones where something is left to judge. The same hits and the same pulses.

**The map of every window's channel power is no longer written.** Nothing read it, and it took most of the 2 GB an hour of a recorded drive. `--save-power` is
still accepted, because services installed earlier pass it.

**The Pi checks itself less often.** The full setup check runs every hour instead of every 15 minutes, and sooner when the detector reports a new
fault (at least five minutes after the last check) or you tap **Check again**. The temperature is read once every 15 seconds and no longer a second time by the analysis.

**The self-test needs much less memory.** It runs in three processes, one after the other, and every test is kept.

**The setup is easier to get through.** It asks whether to save recordings (no, unless you say yes), says what the self-test is doing, and ends with a list
of your choices as they are on the Pi. Updates keep them, and running the setup again keeps what you chose before, also automatic updates or a start at power-up
you had switched off. A server that doesn't answer no longer replaces a working one without asking. Enter at every question now gives a working Pi with Bluetooth: until now it stopped at the display server, which asked for an address and a key.
A mistake in a pairing code, a server key or a choice gets another try. A private link pasted as the server's address works. `--no-screen` also works on a desktop.
On a new Pi that is still installing its own updates, the setup waits for them instead of stopping.
Updating a display server keeps its own port, and `--address https://…` gives a working link behind a proxy.
The 4G stick's setup asks about data roaming, and `--no-roaming` leaves the stick's own setting alone.

**A sighting right after recording is turned on** never holds anything from before that moment.

**The download for the Pi is four times smaller.** The apps' source, the simulator and the guides' pictures are left out. They stay on GitHub.

**Recording is off by default.** The recordings and measurements were for developing Slot17, and filled the storage. With recording off the Pi writes down the matches,
idle radios, sightings, faults and the drive's summary. `python3 ~/Slot17/p0/recording.py on` turns it on and `off` turns it off again; a running detector follows
in about ten seconds. On a new installation `bash ~/Slot17/setup.sh recording on` does the same. With recording off, a sighting keeps its time and note, without the radio samples around it,
and a support package holds less to look into.

**The apps have that switch too**, under **Pi > Recording**, over a server and over Bluetooth. When recording is off, **Save a recording now** is grey and a note says it
is saved without one. **History** says so too, above your notes. The questions before Stop and Power off no longer speak of a recording that ends. A server of your own needs this version too, or the switch can stay grey, also over Bluetooth.

**Places stay out of a support package unless you add them.** With **Save where I was** on, the apps put the place in the note they sent to the Pi with a
sighting, and a package of that drive included it, also with **Places and phone data** off. The apps no longer send it, the Pi no longer keeps one from an older app, and places in
older drives are removed when a package is made. They are still on the phone and in the drive's data on your own server.

**A sighting that goes by server after Bluetooth didn't answer has its right time.** It was sent with the age of the first try, so the recording could be of 8 s later.

**The app says so when its own Bluetooth switch is off**, instead of that it connects by itself.

**A support package of a few minutes holds only the sightings of those minutes.** Those of the whole drive went in. When the drive's
start time isn't known, none do.

## 1.13.4: fewer false antenna warnings, and alerts in one trip over 4G (31 December 2026)

iPhone app 1.15.0, Android app 1.15.0. (1.13.3 ran in our own car only.)

**A screen of its own in Android Auto, in the Google Play build.** A tile with ten rising bars, the channel, its level and the time it was
heard, beside it the connection and the sound, with buttons for a note and Mute 30 s. It is an app for a connected device, the Pi, so the map
stays with the navigation app. It shows a time of day and not an age, because Android Auto spaces out changes of a page while driving. So an urgent beep also comes
as a pop-up, over the map too, with Saw police and Saw nothing; a chime does while our own page is in front. It is gone after 12 s. Android Auto
only shows such a screen for an app from a trusted source, so the APK from GitHub keeps the urgent messages, which the Google Play build leaves out. The Google Play build has no updater of its own.

**"Receiver hears nothing" no longer comes while signals are being recognised.** The warning looked only at how strong the
whole input was. At a quiet place that is as little as without an antenna: a user got it seven times in half an hour, each time
within 9 seconds of a recognised radio. It now comes ten minutes after the last recognised signal at the earliest, or after a minute
when nothing has been recognised since the start. In that user's log and in 39 of our own sessions (20 hours) it would
have stayed away all 12 times. An antenna that comes loose on the way is reported up to ten minutes later. The text is now "Very little signal. If you receive
nothing, check the antenna."

**Clear bursts are checked first when it is very busy.** With hundreds of candidates in a quarter second, short clicks of interference came
before clear bursts. With time for only eight checks per window, 124 of the known matches in busy moments are now found instead of
113, none lost. The strongest six keep their places.

**A click of interference no longer makes a weak burst look strong.** In our recordings five of 538 matches were shown 6 to 17 dB
too strong. A peak now counts as a click when it is short and many other channels jump with it.

**Secrets are removed from a log in no time.** One unbroken word of 40,000 letters in a log kept that filter busy for almost two minutes.
What it removes is unchanged.

**Power off over Bluetooth works.** The apps sent the request without its age, and the Pi refused every one as too old. A power
off also expires 30 seconds after the tap wherever it had to wait, checked again just before it is carried out.

**An alert takes one trip over 4G instead of two.** The Pi asked the server for a ticket before every message, and only then sent
it. The next ticket now comes with the answer to the last message. With an imitated 4G link on a Raspberry Pi 5 (20 ms each way) a
message reached the server in 21 ms instead of 61. When an answer stays away for 0.4 s, the Pi also tries new connections, over the
4G stick and over a hotspot if that is on. That helps when one connection hangs; it can't when the whole 4G link is gone for a few
seconds, as happened in 23 of 50 minutes of our last motorway drive. Alerts over Bluetooth took 0.4 s in that same drive. Servers and Pis
from before this version keep working with the new ones.

**A second phone on Bluetooth** gets the matches of the last ten seconds and the whole screen soon after it connects.

**Apps: a new design, the same on both phones.** Four tabs instead of five: Live, History, Pi and Settings. History holds every alert, with its
sound or the reason for silence, and your own notes under **What I saw**. The Pi tab starts with what needs attention, each with one button that
helps; the connection, the logs and support packages (**Get help**) are there too. Settings has a page per subject, and an **i** button explains
most pages. The apps are dark; **Settings > Screen and battery > Dark mode** switches them to light. Some names changed: radios on standby are **idle radios**, Quiet mode is
**Fewer chimes**, and the levels are called Weak, Medium, Strong and Urgent. The sound rules and your settings stay as they were. The web page
keeps its own design and names.

**Apps: 31 languages.** The app follows the phone's language. A new install asks once, and **Settings > Language** changes it. Both apps read the
same tables, `shared/i18n/<code>.json`, and `python scripts/i18n.py` checks them; [BUILD.md](BUILD.md#the-apps-languages) says how to correct a
word. The app's log stays in English.

**Apps: faults fixed.**
- Signals and notes of the demo are kept apart from your own history, and disappear when you leave the demo.
- Places never go into the app's log, and are taken out of older lines when a log is sent.
- **Mute 30 s** and **Unmute** in the Android notification always do what the button says. Before, a press on a notification that was a moment behind
  could do the opposite.
- Bluetooth comes back by itself when you open the iPhone app after it slept.
- A certain combination of levels closed the settings page on Android.
- The buttons to stop the detector and power off the Pi can be used again when no answer comes.
- A second tap on the same button within three seconds adds no second note, and the app now says so.
- A spoken reply in Android Auto is understood in every language of the app.
- The iPhone app says that a phone is connected over Bluetooth as soon as it is. "Package sent" is noted once, not every two seconds.

**Tried and left out: channels with all four time slots in use.** Looking for them worked in simulation, but found nothing more on our
drives, and could turn a base station's own signal into a loud false match.

## 1.13.2: a clear signal next to a click of interference (31 December 2026)

**Clear bursts hidden by something stronger in the same quarter second can be found.** The detector measures how wide a channel's
signal is over the busiest tenth of each window, and leaves out what is too narrow to be TETRA. A click of interference,
stronger than a radio's burst, could be that tenth: the channel read as narrow, and a clear burst elsewhere in the same
quarter second went out with it. Such a burst is now measured by itself and gets a look: at most two per window, after the
ordinary bursts outside shared interference, and only a recognised training word makes it a match. On 118 recordings of our
drives that gave four more matches (392 instead of 388), and on 2,042 moments of heavy interference three more (147 instead
of 144). None was lost, also with the checking time cut short, and recordings played backwards gave nothing extra.

**Idle radios can be found in busy moments too.** Their pulses were looked for in the time the checks left of a window, and a
busy one has none left: most of its pulses were missed. The search now runs beside the checks, on the processor core that
was waiting for them. On a Raspberry Pi 5, in 76 runs of the busiest moments of our drives, it found 164 pulses where
17 were found before, with the same matches in the same time. An RTL-SDR pair and the Raspberry Pi 4 mode keep the old order.

**A saved recording now gives the same recognition as the live detector** (new recordings, same version). When a burst's edges are unclear, the detector also
looks at the place where it first saw the energy. The recording didn't keep that place, so examining it again could miss a
match that was made live. Alerts were never affected. Older recordings still lack it.

**An Airspy in firmware-update mode gets its own advice.** The setup check said "no Airspy on USB" and to plug it in
again, which can't help when the Mini's small internal switch has moved. It now says so when it sees a chip in that mode,
with an "if": other boards use the same USB number. Reported by Joostie155 (issue 5).

**The recovery self-test leaves a connected Airspy alone.** `python3 p0/recover.py --selftest` reset a real one on Linux,
also one that was receiving. Nothing in Slot17 ran it by itself.

**A hotspot name is counted in bytes.** Wi-Fi allows 32, and an accented letter takes two. A longer name was saved and
could never connect; the setup now refuses it and says why. It also takes only passwords of 8 to 63 plain
letters, digits and signs.

## Android app 1.14.1: Bluetooth set-up on Android 8 to 12L (28 December 2026)

Build 35.

**Android: "Set up" for Bluetooth crashed on Android 8 to 12L.** Those versions want the screen itself where the app gave
them the application. Found and fixed by desmondwright72-source (pull request 2). Setting up now also ends by itself when
no Pi is found, says what to check, and opens Android's list once when the server repeats its answer.

## 1.13.1: idle radios with one busy channel, and small losses that are no fault (28 December 2026)

**Idle radios also show where you mostly hear one channel.** The search for them needs the receiver's exact frequency, and
the detector learned that only from strong bursts on three channels. A user at a fixed place heard 85 a day on one
channel and 4 on others, so no idle radio ever showed. Now 10 bursts will do, on any number of channels, from three or
more separate five-minute stretches with at least two each, when those stretches and the channels in them agree to 200 Hz. That figure is used for idle radios only, in that session only: a
first version saved it, and a rush of wrong bursts could then have set the next start's frequency.

**One small loss is no longer "Detector degraded".** 0.07 seconds lost in seven hours showed as degraded for ten minutes.
Lost samples are now a fault from one second within ten minutes, or at three moments in that time, and it ends after two
quiet minutes, later when it keeps coming back. A gap whose size the receiver cannot tell is still a fault at once. Smaller losses stay in the counters, the
setup check and the session's summary.

## 1.13.0: weak idle radios on the screen, sounds that were lost, and "degraded" that means now (26 December 2026)

iPhone app 1.13.0 (build 34), Android app 1.14.0 (34).

**Idle radios show from 10 dB, silently.** 1.12.0 showed only those from 25 dB, to keep the screens calm, and so hid the
earliest sign of a radio that is not talking yet. Replayed on eight drives of 21 to 25 December (6.1 h, 30 channels that
later became loud): a row stood on the screen before the first match for 5 of 30 at 25 dB, 13 at 15 dB and 15 at 10 dB, a
median 21 s earlier; by chance it would be 1, 3 and 5 %. A standby row is on the screen 49 % of the time instead of 10 %.

- Under 25 dB an idle radio comes after every match and every strong idle radio, so it never takes a match's place.
- No sound changed: the pips keep their own levels.
- *iPhone tile:* a weak one changes it at most once a minute and is never sent at once, because iOS slows a tile down after
  many updates. Replayed: 150 updates an hour, 152 before, 199 without this rule.
- `SLOT17_STANDBY_SHOW_DB=25` gives 1.12.0's level back.

**Sounds that were asked for and never heard.**

- *iPhone:* in Voice prompt and Lower music the app re-activates its audio for each sound, and on CarPlay iOS may stop
  the audio engine just then. The sound was given up and only the log said so; it hit alerts within two seconds of
  opening the app, and a sound test takes the same path. The engine is now replaced and the sound started again for as
  long as iOS keeps changing things, up to 1.5 s after it was asked for, so nothing plays late. A sound iOS cuts off
  halfway can be heard starting twice.
- *iPhone and Android:* a beep that was not heard gives its pauses back (30 s for the channel), is taken off the alert
  list, and on the iPhone off the tile at once.
- *iPhone and Android:* a sound test is separate from alerts. A failed test could mark a real alert as failed.
- *Android:* a sound was logged as played before it had started, and a refusal was swallowed. The app now checks that the
  phone took the sound, reports it as played only once sound was drawn from it, and names the output it went to.
- *Web page:* a test waits for audio the browser had suspended, instead of playing into it.
- The test buttons say what happened, everywhere: sent to which output, or why not.

**The web page now follows the apps' rules.** It used one clock for all sounds, so a chime just before silenced a
50 dB urgent beep, and a call tone silenced the next chime. An urgent beep is also no longer held back by a red
threshold set above it.

**"Detector degraded" for the rest of the day after one lost block.** The counters behind it never go back. A counted
fault is now current for ten minutes after it last grew, and longer each time it comes back (up to an hour), so that a
loss every 20 minutes stays one fault instead of a "degraded" and a "normal again" on the phone all day. After that the
detector reads as running, and the summary and the doctor still list it. A state (a stopped recorder, a silent receiver, heat, low voltage) shows for as long as it
lasts. A second loss no longer leaves one checking thread for the whole session: the wait doubles, up to 40 minutes.
Each loss records the temperature, power state, load and window time, to find out why it happened. On a Raspberry Pi 4
"share of the time analysed" is judged over the last ten minutes: it was judged over the whole session and never went
away, so one slow start marked the day, and after six good hours a slowdown to half took 40 minutes to show.

**Bluetooth without internet: an alert that came just before the app opened.** The Pi sent each match once, to whoever
listened at that moment. A phone that begins to listen now gets the matches of the last ten seconds with their true
age, as the server already gave. In a simulation of the whole path with the real publisher, frames and app rules, an
urgent signal 1 to 6 s before the app opened, or during 6 s out of range, sounded 0 of 15 times and now 15 of 15.

**Two routes, one decision.** A match dropped without a decision, because the link was not live, no longer counts as
handled, so its copy by the other route can still sound; and a server copy that waits for a clock sample takes the age
of the Bluetooth copy. The limit of ten seconds and once per match stay.

**Android app:** a missing import kept 1.12.0's source from compiling.

Measured and left alone: on eight of our sessions (6.1 h, 30 channels that reached 35 dB) lowering the chime from 35 to
25 dB gives 21 sounds an hour instead of 11 and an earlier one for 12 of 30, 39 s in the middle. At 28 dB it is 16 an
hour and 7 of 30. No default changed: it is a setting. No detection threshold changed.

Tests: the whole Pi, browser and server suites, both apps' rules, their screens, and the sound code of both apps.

## Also in 1.13.0: no false "recording data errors", a wrong hand calibration no longer hides every match, and a double pip for a radio very close

Why: a user's 21-minute drive on 1.10.0 showed the detector "degraded: recording data errors" (9 of about 19,200
recordings) while detection was fine. One window can hold two candidates on one channel, the energy search's and a
burst the second look proposes (1.10.0), and both were named `wNNNNNNNN-chNN`. Written in one batch, the second
overwrote the first's `.tmp`, the first rename moved it into place and the second rename failed; in two batches
the second silently replaced the first. Either way one recording was lost and the index described the wrong file.

- The second candidate on a channel in a window gets its own event id and recording, `wNNNNNNNN-chNN-2`; the first
  keeps the plain one, and a match is finished first, so it keeps it.
- The recorder refuses a name already taken (`duplicate_name` in `recordings.jsonl`, counted with the skipped
  recordings and as `duplicate_names`), keeping the first file; it is no fault.

Tests: `tests/test_recording_names.py` (the whole window fails on 1.12.0 exactly as reported), the recorder's and the
window tests, 121 OK.

**A wrong hand calibration no longer hides every match.** The same user's package showed three days of 0 matches and
0 pulses on 1.10.0 (876 and 2,408 candidates) after 2 and 16 matches before. Their `calibration.local.json`, written by
the setup's calibration before 1.9.2 from three readings that disagreed (9.9, 18.7 and -11.2 ppm), was 2.2 kHz out. A
hand value counted as known at once, so the off-channel rule (1.10.0) refused every match more than 1.5 kHz from its
channel, and the learner, which only sees accepted matches, could never put it right. No fault said so.

- A hand value now counts for refusing a match only once the session's own matches agree with it (`known_residual_hz`);
  until then matches are kept, as on a receiver with no correction, and the learner corrects it within the drive. A
  value learned on an earlier drive still counts at once.
- The pulse search still looks where the hand value says until the matches tell, so a right one costs nothing.

**A radio on standby very close gets a double pip.** 1.12.0 pipped only when a strong radio first showed; one already
showing that grew to 60 dB stayed silent, and the same user saw police two or three times during such pulses. 50 dB
is also where police stood apart from noise on 17 December, and 35 did not.

- A pulse of 50 dB (`CLOSE_DB`) earns a mark, `close_age_s`, new radio or not: at most once a minute per channel and
  12 s apart, apart from the pips for a new radio. It sets `pulse_age_s` too, so an app of 1.12.0 pips for it.
- The apps and the web page: Sound for radios on standby is Off, **Very close** (only the double pip) or Strong new
  radio (the pip for a new radio and the double pip). Off stays the default. The double pip is the standby pip twice,
  the second higher, at the same soft level, below every alert.
- On our drives: 23 in 4.1 h on 19 December (2.7 an hour at 55 dB), none on 18 or 21 December.

Tests: the hand value, the learner and the pulse search (`tests/test_pulse.py`, `tests/test_autocal.py`); the marks
(`display/test_display.py`); the page's choice and sounds (`display/test_display_browser.py`); the apps' tickers
(`AlertEngineTests.swift`, `CoreTest.kt`).

## 1.12.0: standby shows only strong radios and pips only for a new one; support packages to the team up to 10 GB without a server (21 December 2026)

### Standby

Why: on the first drive with 1.11.0 (21 December, 12 minutes in a city) the operator heard standby pips "every second" and saw no police. The pulses were real radios (each on the network's slot clock to 0.28 ms; a clock fitted on the stronger ones predicted all 54 weak ones), and the phone did play 50 pips. But since 1.10.2 the finder hears about ten times more weak pulses, from radios down the street or kilometres off; "Every pulse" pipped on each (two of the network's slots are 1.006 s apart, so often twice a second), and a violet row stood in the top three for 715 of the 718 seconds, because one pulse kept its row for a minute.

- **A standby row only from 25 dB, from the ordinary search, gone 13 s after its last pulse.** Weaker pulses and pulses found by the follow look keep their radio's train going but change nothing on a screen. On a channel in use (a match in the last 15 s) a pulse never takes the row, and when the pulse is gone the row is the match's own again, with its own level. Replayed on 21 December: a violet row 115 s instead of 715.
- **The publisher decides the pip:** a channel newly in the pip list with a pulse of 35 dB, or 25 dB after 20 dB from the same radio within three cycles; once a minute per channel, 12 s apart. `pulse_age_s` is now the age of the channel's last pulse that earned one, 999 when none did, so an app of 1.11.0 sounds on these too and never on a row without one. 4 pips on 21 December ("Every pulse" about 150), 37 an hour on 19 December (350).
- **Sound for radios on standby: Off or Strong new radio** in both apps and the web page; a saved "New radio" or "Every pulse" reads as Strong new radio. Silent with a car computer older than 1.12.0, whose `pulse_age_s` marks every pulse. Over Bluetooth the mark comes with the whole state every 2 s, so a mark up to 3 s old still pips.
- **The apps log the pips:** a count once a minute at most, every change of the setting, and both in the log's header. 1.11.0 never logged a standby pip, which made the 21 December pips look like they never happened.

Left out: a quiet count of the weaker pulses on the screen; a level that depends on the area. Tests: publisher (rows, 13 s, in use, the pip rule, a drive shaped like 21 December), web page, both phones' tickers and settings.

### Support packages to the team

Why: a support package of one drive with everything in it was 76 MB on 21 December 2026, and the team's inbox took
50 MB in one request, through the person's own display server only. People without a server could not send one at
all, and the person had to send it through a file-transfer site instead.

- **The team's inbox** at support.slot17.cloud gets a second way in (v2): the app reserves a code with the
  person's consent and gets an upload token besides the delete token; the package then comes in pieces of 8 MB (16 MB
  at most, under Caddy's 60 MB and Cloudflare's 100 MB a request), up to 10 GB, and an interrupted upload resumes from
  the size the inbox answers. The last piece carries the package's SHA-256, checked in the background with the zip
  itself; `GET /v2/packages/CODE` with the upload token says how far it is and nothing else. The phone's log and drive
  data go beside it (`PUT .../phone/NAME`, 8 MB each) and go with it when it is taken back. Limits: 25 codes a day per
  sender and 300 in all as before, 30 GB a day per sender, 100 GB kept and promised together (`--store-gb`) and 5 GB
  of the disk always free; a code nothing arrived for goes after a day, a stopped upload after two. v1 stays for
  display servers up to 1.11.
- **The Pi** (`display/display_publisher.py`) announces `support_team`. A support request with `team` (the code and
  upload token, checked on the server and over Bluetooth alike) needs no display server: the Pi makes the package and
  sends it to the inbox itself, whose address is fixed on the Pi and never taken from the request. It keeps trying
  while pieces get through and gives up after an hour without one, saying it needs internet; it refuses a package over
  10 GB, and before making an "everything" package it checks the card has room for it plus 2 GB.
- **The display server** sends a package it keeps to the team in pieces too (v2), so up to its own 120 MB instead of
  50 MB, and passes a support request's `team` on to the Pi.
- **The apps** (iPhone and Android) choose **Slot17 team** or **My server** when there is a server, and always the
  team without one. After the person agrees they reserve the code, send this phone's files to the inbox, and ask the
  car computer over Bluetooth or the server. **Sent to the Slot17 team** lists each code with how far the package has
  come, read from the inbox itself every 5 seconds while one is on its way, and **Take back** deletes it there.
  The phone keeps the codes and tokens in its own files.
- The privacy page says 10 GB instead of 50 MB in all eight languages.

Tests: the inbox's v1 and v2 (its own tests, 16), the publisher's direct route, a wrong code on both
routes, no internet, no room and over 10 GB, and the server's send in pieces (`display/test_app_backend.py`
SupportPackages, 14; with test_display 196 in all), and the support words on both phones.

Versions: iPhone app 1.12.0. The Android app's part of both (the standby choice, the team without a server) is in the source and comes with its next version; Android app 1.13.0 works with 1.12.0, its standby bars and, over the internet, its standby sound following the new rules.

## 1.11.0: radios switched on and not talking, one by one; the closest radio keeps its place (20 December 2026)

Why: a radio switched on but not in use is often the first sign of TETRA nearby, and 1.10.x showed it badly. Read
back on the 19 December drive (3.6 hours, 1,156 pulses) through 1.10.3's publisher, 480 pulses changed nothing on any
screen: the bar of a channel with a match in the last minute kept the match, and a standby bar took a new pulse only
when it was 3 dB louder or 10 s newer. Measured on 119 raw recordings of our drives and on the phone logs of 18 and 19 December.

- **An idle radio is followed.** Pulses on one channel that come back on the 4.08 s rhythm (288 slots, 2.5 ms either
  way) are one radio (`p0/standby.py`): how many on a channel, since when, and whether they are getting louder (6 dB
  over 30 s, at least three pulses), never "closer". A radio counts once its rhythm has come back; a pulse that never
  repeats (480 of 1,156 on 19 December, 41 %) is shown but not counted as one more radio.
- **A known radio's next pulse is looked for at its moment** (`pulse.follow`): a 9 dB look in a 5 ms slice instead of
  the whole window's 15 dB search. On the 119 recordings with a second pulse put 4.08 s after one of 8 dB, it is found
  98 % of the time at 0 dB, 87 % at -2 dB and 66 % at -4 dB, where a pulse on its own is found 0.3 % of the time at
  0 dB and never below. On the recordings as they are, 27 pulses are found by following; with the rhythm shifted by
  whole slots, the control, 1 in 10 runs. It adds 0.04 ms to the median window on a PC (3.2 ms at the 99th
  percentile).
- **The publisher shows every pulse.** A channel counts as in use for 15 s after its last match (was 60 s); after that
  its idle radios take the bar. A standby bar takes every pulse, holding the loudest of the last 10 s, and a pulse
  sends the screens an update at once. On 19 December 829 of 1,156 pulses change a row (1.10.3: 676) and 524 reach
  the top bar (422). Rows carry `standby`, `radios`, `trend`, `since_s`, `pulses_60s` and `pulse_age_s`; the server
  passes them on, and Bluetooth's compact channel row says standby in bit 8 (the apps take the rest from the whole
  state by channel).
- **Standby looks like standby everywhere.** Violet bars and a STANDBY badge with the number of radios, how long and
  "rising", in both apps, on the web page, the cockpit, the car screen, the iPhone Live Activity, CarPlay and the
  Dynamic Island, and in Android's ongoing notification ("L184 · standby · 24.2 dB rising", "2 radios · for 3 min").
  A standby radio is never STRONG and never the bell.
- **A sound for standby radios, off unless chosen** (apps and web page): **New radio** ticks softly when a channel's
  idle radios first show, when more show or when they get louder; **Every pulse** on each new pulse. Replayed on the
  drives of 18 and 19 December (3.9 hours), New radio ticks 41 times an hour and Every pulse 224. The tick is a 60 ms
  sine at 880 Hz, under half the chime's level; it never ducks music, never counts as a match and follows the mute
  and sound switches. A new pulse is one whose
  age falls by a second to 2 s or less: with up to 1 s of mobile delay that gave 1,474 ticks for 1,470 pulses in a
  simulation, where any 0.3 s step gave 1,812.
- **The Live Activity and CarPlay show a new channel at once.** A channel not on the tile for a minute, and the step
  from listening to a signal, go out straight away; other changes wait 20 s (was 15) and go only when they read
  differently: another channel, tone or field, 3 dB or more, or a burst 15 s newer. Replayed on 19 December: 200
  updates an hour against 201, and a new top channel at once instead of after 2.8 s (median; 10.8 s at the 90th
  percentile). iOS slows a tile after about 240 updates a drive.
- **The closest radio keeps its place.** A strong burst's own copies across the band made the broadband-moment test
  flag it: 39 % of matches of 50 dB and more were. A burst 10 dB over everything else in its moment is taken out of
  it (`detect.release_dominant`); its copies stay flagged. The search sorts the bursts once: 2.3 ms with 200 flagged
  candidates, where comparing all pairs took 336 ms; identical results on 1,000 random windows.
- **A long drive's support package is made many times faster.** It took an hour and more on a Pi. The secret pattern
  tries a match at every character; it now runs only on lines with a word it needs (and the lines a value may follow
  on), with the same result as before on 120,000 random texts. On a PC: 0.6 ms for an event line of 29 KB instead of
  7.2, and 0.6 s for a 35 MB journal with one secret instead of 83 s.

Left out: a weaker search that links low candidates to recognised ones (+128 of 720 in injections, 5 more real events,
6.6 ms more per window); an "Unconfirmed" layer for energy alone; and a "persistent" label for a long train.

Versions: iPhone app 1.11.0, Android app 1.13.0.

## 1.10.3: no pulse lost between two windows, none while the frequency settles (20 December 2026)

Why: 1.10.2 read back on 130 raw recordings of our drives (118 different ones), in the detector's own windows, with
synthetic pulses swept across its edges.

- **A pulse starting 250.6 to 251.4 ms into a window was lost by both windows.** A window owns what starts in its first
  0.25 s from 1.5 ms on (`watch.py`), but the search can't see a pulse whose middle lies in a window's first 2.9 ms,
  and the window before stopped at 251.5 ms: one pulse in 250, every time (1.10.1 lost 250.2 to 251.6 ms). A pulse now
  belongs to a window by its middle as the check measures it, and the line lies 4 ms further on, where both windows
  see it whole (`pulse.OWN_LATER_S`). Swept across two lines in 0.1 ms steps: 1 position of 222 still falls between
  (the two windows measure the middle 0.08 ms apart), against 26 for 1.10.1. On the 32 recordings of 1.10.2's study
  282 pulses instead of 276: six radios of one site that pulsed together right at a line.
- **The tone is looked for where the session's leftover offset puts it.** 1.10.2 always looked in the bin -2,250 Hz
  falls in. Before a receiver has learned its frequency (an Airspy's own 4 ppm is 1.5 kHz) the tone sits a third of the
  way into the next bin: of 40 pulses of 5 dB, 7 were found, now 38; at 3 kHz none, now 38; a 40 dB pulse read 38.2 and
  32.0 dB, now 41.2 at every offset (`tone_candidates(residual_hz=)`, `bin_share`). With no offset nothing changes.
- **Two pulses on one channel in one window are two events.** Both had the ID "window-p<channel>"; the ID now ends
  with the pulse's time in tenths of a millisecond.
- **A busy window can't hold the search up.** It looks at the 48 strongest lone tones at most, and at none when the
  window's time is already over: on a grid made to have 3,963 candidates, 68 ms became 10, and 61 ms after the
  deadline became 0. Matches keep their priority as before.
- **The narrow look runs only on the grid it was measured on** (eight fine bins, columns of about 0.64 ms); any other
  keeps the 15 dB look, where 1.10.2 failed with an error on four bins. A window of zeros has no division by zero.

Measured: on the 98 recordings of 17 December, 563 pulses (1.10.2: 559); the mirror tone, which no radio sends, the
same 3 as 1.10.2, all under 7 dB. Unchanged: sounds, matches, and levels with no offset.

Still open: the rule against the receiver's own copies looks at levels only, not at where a copy can fall. Two unrelated
pulses of 41 dB at one moment hide a 10 dB pulse anywhere, and in 118 recordings it cost one real pulse (28.5 dB beside
a 53.5 dB one; that channel pulsed again 4.08 s later). Without it the mirror tone passes 15 times on the 32.

## 1.10.2: idle radios' pulses found nearly three times as often (20 December 2026)

Why: another detector's light showed a radio that Slot17's bars did not. Read back on 32 raw recordings of our own
drives (19, 15 and 12 December 2026, 184 s), two faults in the search for the pulse of a radio that is switched on but
not talking (1.10.0) let most of those pulses go, and neither was a question of sensitivity of the receiver.

- **A pulse had to stand 15 dB over the noise of a whole channel before anything looked at it.** All of a pulse's
  power sits in about 500 Hz, a fiftieth of the 25 kHz that a channel's power adds up. The channel filter already
  computed its 25 kHz in eight bins of 3,125 Hz and threw them away once added; the first look is now the one bin that
  holds the tone (`Channelised.fine_bin`, `pulse.tone_candidates`), and the check looks through pieces of 2 ms, 500 Hz
  wide (`pulse.look`). On the channel scale a pulse is now found nearly always from 5 dB, about four times in ten at
  3 dB (synthetic pulses in noise), and near that edge its level reads 2 to 3 dB high. Levels stay on that scale, so
  they compare with a match's: on the 147 pulses both rules found, 0.0 dB apart in the middle (-0.5 to +3.1 dB).
- **Several radios pulsing at one moment were all turned away.** A guard against interference refused a pulse when more
  than two channels elsewhere were within 12 dB of it. For a pulse of 20 dB that is 8 dB, which the ordinary activity
  of other channels reaches on four or five of 200 at a time in our recordings (white noise alone does not), and the
  radios of one site pulse at the same instant. With that guard taken out, the old rule found 62 pulses in ten of the
  recordings instead of 33, and all 18 between 15 and 20 dB had been lost to it; with it repaired as shipped, 53 and 14
  of the 18. Another channel now counts only when it is itself as strong as a pulse has to be.
- **The receiver's own copies of a very strong pulse are refused.** A pulse of 55 to 59 dB comes with clean 2 ms tones
  on other channels at that very moment, evenly spaced (73 channels apart on 15 December) with evenly stepping tones:
  all 30 such tones of 35 dB or more at another frequency in 26 recordings of 17 December were of this kind. A
  candidate weaker than the strongest channel at its moment, and under 3 A - 130 or 2 A + B - 113 dB (A and B the two
  strongest), is taken for one. The figures are this receiver's, and the rule looks at levels only (see 1.10.3).

Measured on the 32 recordings: 276 pulses, against 103 for 1.10.1 and 150 for its rule with the guard repaired; in the
20 of them from 19 December the Pi had shown 66 live and the new rule finds 213. These are pulses found, not radios.
Control: the same rule asked for the mirror tone (2,250 Hz above the centre), which no radio sends, found nothing in
these 184 s on 178 channels, and 3 in 494 s of 86 other recordings, all under 7 dB: about 20 an hour across the band,
under 1 % of what it finds. Pulses come back on their channel 4.08 s later, as an idle radio's do: 34 of the 107 that
could, against 0 of 428 at 3.70, 4.40 and 2.04 s. The strong tones at other frequencies that the analysis of
17 December took for other makes of radio are the receiver's copies above.

Unchanged: a pulse is a bar without a sound; nothing about matches, sounds or the frequency correction changes. The pulse
search looks at the window's time before each candidate (`until`). Receivers whose grid has no fine bins (the Raspberry Pi 4's
unjoined RTL-SDR pair, the slow mode) keep the 15 dB look, with the guard repaired. About 4 ms a window on the
development PC.

## 1.10.1: no more silence every five minutes, a quick start after a drive that learned (20 December 2026)

Why: the first long drive on 1.10.0 (19 December 2026, 2 h 26 min, 3,130 matches) was read back from the Pi's and the
phone's own records. Four faults came out of it; none is in the detection itself.

- **Nothing was sent for about 10 s every five minutes.** The publisher made the app's list of drives inside a push,
  and that list read every session folder whole: 9.5 s on our Pi with 78 sessions on its disk, twice measured. For
  that long nothing went out, by the server or over Bluetooth. On the drive the late matches arrived together every
  301 s (20:21:21, 20:26:20, 20:31:16, 20:36:18, 20:41:15 UTC), and all five matches that reached the phone more than
  10 s old, too old to sound, were among them. The list is now made on its own thread (`Publisher._refresh_drives`),
  and a folder that hasn't changed since it was counted isn't read again (`support.recordings`). The fault dates from
  1.5.0 and grew with the number of drives kept; a card with few drives hardly showed it.
- **The start after a drive that learned took 2 min 40 s.** The detector saves what it learned about the receiver's
  frequency in `p0/calibration.learned.local.json`. The start check took any changed file in `p0/` for changed
  software and ran all 482 tests before the receiver opened: 156.7, 157.3 and 161.1 s on 15, 16 and 20 December, against
  0.7 s for the six starts in between. Files named `*.local.json` are this computer's own measurements and no longer
  count (`preflight.fingerprint`). No test reads them, and their content is checked at every start as before.
- **A pulse with a flat top was reported twice.** 33 of the 1,185 pulses of the drive, each time in one window with one
  length: every highest column of a pulse led to it. One stretch is now one pulse (`pulse.candidates`); two radios in
  neighbouring time slots stay two.
- **The drive report called sightings silent that it could not see.** Both apps keep their newest 1,000 matches. The
  report of the drive's second half listed nine sightings of 19:59 to 20:20 UTC with "0 sounds, 0 matches", while
  the Pi had recognised bursts of 51 and 58 dB beside two of them: the phone had dropped that half hour. An upload
  with 1,000 matches now says from when it counts, and a sighting before that reads "no data"
  (`display/drive_report.py`).

Looked at and left as it is: whether there are more sounds than before, and whether the learned frequency plays a part.
On the same drive the app's rule plays 93 sounds; without what 1.10.0 added it plays 64. Of the 29 more, 22 are the
call tone, which plays for the first time since 1.10.0, 4 come from the extra looks at weak and cut bursts and 3 from
showing the strongest burst instead of the first. 29 of the 93 are on the aircraft channels (L190 to L199), which the
app's switch "Sound for aircraft" silences. The learned frequency is not part of it: it was 3.90 to 4.09 ppm on every
drive since 6 December against 4.09 from the calibration file on the 5th, and 99.5 to 100 % of the matches of each of eleven drives
since 24 November sit within 300 Hz of their channel. The levels stay as they are.

## 1.10.0, iPhone app 1.10.5, Android app 1.12.5: radios that are switched on but silent, and more of the bursts (17 December 2026)

Why: the detector only looked for bursts with a training word, of at least 4 ms. A TETRA radio that is switched on but
not talking still keeps its transmitter tuned: EN 300 392-2 (9.4.4.2.2, 23.4.5) has it send a short unmodulated burst,
which on our recordings comes back every 4.08 s. It has no training word and lasts about 2 ms, so it was thrown away
twice over. `docs/design/TETRA-SIGNALS.md` §6 said there was nothing every 4 seconds; that was wrong and is corrected.

Measured by replaying 98 of our recordings of 6 s each through the detector of 1.9.18 and this one, and the same
recordings backwards as a control, which can contain no real burst:

| | 1.9.18 | 1.10.0 |
|---|---|---|
| Recordings with anything shown | 60 | 84 |
| Channels shown, all recordings together | 97 | 196 |
| Matches (a channel in a window) | 257 | 280 |
| Matches lost, or counted twice | | 0 |
| Pulses | | 232 |
| Matches and pulses in the backward recordings | | 0 |

- **Pulses of silent radios** (`p0/pulse.py`). Each is judged alone on five things: level (15 dB), length (1.6 to
  2.7 ms at half amplitude), one clean tone, that tone 2,250 Hz below the channel's centre, and quiet channels beside
  it. A pulse is a **bar without a sound** on the phone, the web page and the car screen. It is not a match: it is not
  counted as one, and no alert, push message or frequency correction uses it. A channel's bar changes at most every
  10 s unless a pulse is 3 dB louder. `events.jsonl` has them as `event_type: pulse`, the heartbeat and `summary.json`
  as `pulses`. They need the receiver's frequency, so with a new receiver they start once the detector has learned it
  from a few strong matches.
- **Bursts cut short.** A strong burst that fades for a moment got too short an envelope, and its training word was
  looked for in the wrong place. A burst that stands out by 10 dB now gets a second look at the two lengths of the
  standard, and at the stretch the first stage saw. The rules for a match are the same.
- **Weak bursts that dip under the threshold.** The four channels whose power over a whole burst's length stands out
  most are examined as well, after the normal candidates. One that isn't recognised leaves no trace. Not on a
  Raspberry Pi 4, which needs the time for the windows themselves.
- **The strongest burst first.** A channel with several bursts in a window showed the level of the first one
  recognised, up to 16 dB below the strongest. The bursts are now examined strongest first; 46 of the 257 matches
  show at least 1 dB more, 21 at least 3 dB.
- **Channels 159 and 160 hear again.** The Airspy's own clock has a line at 384.000 MHz, exactly between them, which
  raised their quiet level by 14 and 11 dB. It is now taken out of both (`channelize.quiet_line`); they are within 2 dB
  of the other channels.
- **The call tone plays.** The apps and the web page have had a soft tone for a signal in a call pattern since 1.2.0,
  but the Pi's publisher left that mark out of each match, so it never sounded. It now goes along, over the server and
  over Bluetooth (the high bit of a match's rule byte; older apps show no rule for such a match over Bluetooth).
- **Off-channel matches are refused.** Once the receiver's frequency is known, a match more than 1.5 kHz from its
  channel is a mirror image or chance: 2 of 18,891 matches on our drives, both about 3.2 kHz off.
- **Mobile-network blocks are examined last.** 4G near the receiver lights up 180 to 360 kHz at once; a candidate made
  only of that no longer goes before others.

Tried and left out: filling every one-column gap (twice the candidates for one more match); looser limits for the extra
stretches, or eight instead of four (no more matches); a sound for pulses (from 55 dB
it would raise the moments that beep with nothing in sight from 3 to 31%); watching half the band at a time (loses about a quarter).

## 1.9.18, iPhone app 1.10.4, Android app 1.12.4: back sooner after a gap in mobile coverage (16 December 2026)

Why: on two drives on 15 December 99 of 1,201 matches reached the phone over 2 s late, at 28 moments, up to 7.3 s. The
detector took at most 0.80 s of it. Against the car computer's own push times about half of the moments were on its 4G
side; at the others every push that minute took under half a second, and the phone's own mobile data was late. None of
the matches was lost. A cell change of the 4G stick explains nothing: 16 of 21 late moments had one within 35 s, and so
did 78% of random moments.

Measured with the real server and publisher, each in its own network namespace on the car computer, 20 ms each way, and
everything dropped for 1.5, 3 or 5 s on one side, four times each. The phone is a model of the apps' link rules:

| Gap on | Back after, before | Back after, now | Matches that never arrived, before | Now |
|---|---|---|---|---|
| the car computer's side | 0.3 to 0.9 s | 0.2 to 0.9 s | 0 | 0 |
| the phone's side | 0.3 to 1.2 s | 0.1 to 0.6 s | 76 of 705 | 0 |
| the phone's side, with a new address after it | 0.3 to 6.8 s | 0.1 to 2.7 s | 405 of 706 | 0 |

The old code's losses differ from run to run: a repeat of its 1.5 s case on the phone's side lost none. The gap itself
stays: with one network, nothing arrives while there is no coverage.

- **Nothing is lost after a gap.** A reopened stream, and the apps' own request for the time, used to carry only the
  newest push; matches in the pushes between were gone, and messages still underway were refused as older. The server
  now keeps the last 12 s of matches (at most 120; the busiest 12 s of those drives had 63) and gives each stream what
  came after its last message.
- **TCP tries again sooner** (`recover_quickly` in the server and the publisher). It doubles its wait after every
  unanswered resend; with little data underway the first waits now stay equal, and on Linux 6.15 or later no wait is
  over 1 s. The server drops a connection whose data goes unacknowledged for about 15 s instead of 15 minutes, so a
  phone that changed networks no longer holds one of the eight streams for long.
- **Both apps and the web page ask around** when nothing has come for 2.5 s (the server sends at least every 2 s): the
  state over a new connection, and if that answers, a new stream. They waited 9 s before. Streams that bring nothing
  are opened less and less, up to every 20 s. With an older server, which passes on only its newest push, they wait as
  before.
- **A match that arrives first after a gap of over 30 s** waits for the new clock check instead of being thrown away.
- **Ages are no longer too high after a slow request.** The newest clock check always won, so one that took 3 s made
  every signal look up to 3 s older for the next 10 s. The tighter bound now stays for up to 30 s, with 1 ms/s for
  drift, unless the new check proves it impossible.
- Also since 1.9.17: two RTL-SDRs that both have serial 00000002 are told to give one 00000003, and the detector's log
  says "not on USB" when the wait for the receiver runs out.
- Detection, and when a beep sounds, are unchanged.

## iPhone app 1.10.3, Android app 1.12.3 and the web page: the screen shows what beeped (16 December 2026)

Why: on the CarPlay tile a beep came with red that turned yellow within seconds, red came with a bell and no sound, and
on long drives the tile ran behind the beeps. Found in the app's logs of 24 November to 15 December and 1,201 matches
of two drives:

- A channel carries only its newest burst. A beep at 55 dB followed 2 s later by a burst of 14.8 dB on the same channel
  showed 14.8 dB.
- The tile's bell followed the strength, not the sound: of 66 matches at the red level on 15 December, 31 beeped.
- On every long drive iOS reported every tile update back until about 240, 20 to 36 minutes in, and then about 4 a
  minute of the 6 to 21 sent. Not time or temperature, and not a strict rule: on 27 November it eased again. Apple
  documents a budget for push updates only. The 1.5.0 entry's "not expected to be throttled" was wrong for long drives.
- CarPlay reported one tap on **Saw police** two to six times within a second. It was counted once, but the short sound
  played twice, and finished 1.7 s after the tap.

Changed:

- **Both apps and the web page (with drive mode):** after a chime or an urgent beep, that channel stays first for 10 s
  at the strength that beeped. A louder burst on it shows at once. `Meters.holdBeep`, and `holdBeep` in page.html.
- **iPhone tile:** the bell means that a sound played for this signal; red without a sound gets the crossed-out speaker.
  The small tile's last line names the channel that beeped.
- **iPhone tile, fewer updates:** beeps, a step up to red or STRONG, sightings and problems still go at once. Other
  changes go every 15 s (`tile_gap_s` can make that longer, not shorter) and the keep-alive every 60 s. In a replay of
  180 logged beeps that is 2.6 updates a minute instead of 5.6, 2 beeps instead of 22 shown over 2 s late, and no drive
  past 240. The replay is a model and sends about a fifth fewer updates than the app does.
  **The cost:** "Not updating" appears after 130 s instead of 45 s if iOS stops the app.
- **iPhone and Android:** one answer per tap. On iPhone with **Voice prompt** it takes the same fast route as the beeps;
  an alert during it plays right after it.
- **iPhone:** taps saved while the app was closed are counted once too; a beep waiting behind a tile update that never
  returned goes out after 5 s; a beep found by the link's own check updates the tile at once.
- Not changed: the detector, when a beep sounds, and the car computer's software.
- Tests: `HoldBeepTests`, `LiveTilePolicyTests`, `MetersTest`,
  `test_the_meter_keeps_the_beeps_reading_for_ten_seconds`.

## 1.9.17: bias-T can be switched on, for an LNA fed through the antenna cable (10 December 2026)

Why: users with an LNA that takes its power up the antenna cable asked whether Slot17 switches the bias-T on. It
switched it off at every start, on every receiver, also after `rtl_biast -b 1`, so such an LNA had no power.

- `"bias_t": true` in `~/.config/slot17-receiver.json` switches it on: for the Airspy Mini, the RSP1B or RSP1A, or
  both RTL-SDRs of the pair; for the pair also per stick, `"bias_t": {"a": true, "b": false}`. Off stays the
  default. Any other value stops the start with a message instead of a guess: about 4.5 V on an antenna or splitter
  that shorts DC can do damage. It applies to the receiver the file names, like its gain.
- Two sticks with one serial can swap A and B between starts, so one on and the other off is refused, as two ppm
  corrections too far apart already were; both on works. A librtlsdr without `rtlsdr_set_bias_tee` can't switch it,
  and with bias-T on the start says so.
- The Airspy gets the same calls in the same order; only `airspy_set_rf_bias` takes 1 instead of 0.
- The doctor shows a **Bias-T** line when it is on (a note) or set to a value the detector refuses (a problem).
  session.json records it, per stick for the pair, and the detector's log says so at the start.
- Fixed with it: a calibration (`calibrate.py`) and a setup run wrote the settings file anew with only the receiver
  and its gain, which dropped a `"slow_computer"` set by hand and would have dropped `"bias_t"`. Both are kept now;
  choosing another receiver drops the old one's gain and bias-T and keeps `"slow_computer"`.
- Tests: `test_receivers.BiasT`, `test_rtlsdr.BiasT` (one through the whole detector), `scripts/test_doctor.BiasT`.

## 1.9.16: the Raspberry Pi 4 mode makes no candidates of pulses shorter than a TETRA burst (9 December 2026)

Why: after 1.9.14 a Raspberry Pi 4 user's detector found over 16,000 candidates in one session of about 100
minutes and recognised none; the sessions of 1.9.13 before it had 2 to 84. Of 16,581 candidates, 16,562 lasted
exactly 4.0 ms, and over 90 % were on channels 195 to 199 (384.875 to 385.0 MHz) and on channel 100, the two ends of
stick B's share. They wrote 1.1 GB of recordings and kept the checking busy. The best of the others matched a
training word at 0.65 to 0.72, each at another frequency offset (up to 8 kHz): not radios.

- The cause was 1.9.14's grid, not the receiver. detect.py counts a burst's length in whole columns and needs 4.0 ms.
  The joined grid's columns are 0.64 ms, so 4.0 ms takes seven of them (4.48 ms); the Pi 4 mode's are 0.8 ms, and
  five of them are exactly 4.0 ms. Pulses of 3.2 to 4 ms that the joined grid never passed came through. The 1.9.14
  entry's "the same thresholds" was true of the level and not of the length.
- From 1.9.16 a candidate in the Raspberry Pi 4 mode needs the joined grid's 4.48 ms, which is six of its columns
  (`rtl_split.MIN_BURST_S`). Every other receiver and computer keeps detect.MIN_BURST_S as it was.
- Measured on synthetic bands (8 channels, 5 start positions, 16 dB): bursts cut to 3.0, 3.2, 3.4 and 3.6 ms became
  candidates 10, 22, 32 and 40 times of 40 with five columns, 0 times with six, and 0, 0, 0 and 5 times joined. At
  4.4 ms and longer all three agree (40 of 40). Whole control bursts at 5, 6 and 7 dB became candidates 26, 43 and
  48 times of 48 with six columns, against 22, 40 and 48 joined; at 4 dB 2 against 8, below what can be recognised.
- Tests: `test_rtl_split.ShortPulses` (3.4 ms pulses beside two whole bursts: candidates only for the whole bursts,
  split and joined, and most pulses with 1.9.14's five columns, so the test reaches the case).

## 1.9.15: immediate Bluetooth channel and status updates, and Live Activity refresh on Bluetooth (7 December 2026)

Why: over Bluetooth, the Pi's publisher already pushed compact `CHANNELS` and `STATUS` frames immediately whenever the
detector updated, while full `carState` snapshots go out every 2 seconds. In both apps, once any `carState` had been
received, `BluetoothFeed.piState()` returned that snapshot verbatim, so the meters and detector status waited up to 2 s
behind the immediate frames. On iPhone, `bluetooth.changed` also did not call `updateLiveTile`, leaving the Live
Activity (Lock Screen, Dynamic Island and CarPlay) waiting for the next poll, and without a display server the built-in
Live Activity minimum interval defaulted to 10 s instead of the server's 3 s.

- **iPhone app 1.10.2 & Android app 1.12.2 (`Bluetooth.swift`, `Bluetooth.kt`):** `BluetoothFeed.piState()` and
  `currentDetector()` overlay newer immediate `CHANNELS` (`channelsAt > carStateAt`) and `STATUS`
  (`statusAt > carStateAt`, preserving `carState.detector.reasons` while the detector state is unchanged) onto the last
  `carState` snapshot.
- **Publisher (`display/display_publisher.py`):** `_feed_bluetooth()` pushes fresh `status` and `channels` before
  `matches` when new matches arrive, so the app's Bluetooth feed already holds the latest channel strengths when the
  match notification is handled.
- **iPhone app 1.10.2 (`AppModel.swift`, `LiveTileBuilder.swift`, `BluetoothLink.swift`):** `bluetooth.changed` triggers
  `updateLiveTile(Mono.now())` while listening (still gated by `LiveTilePolicy`), the offline `LiveTilePolicy`
  `minInterval` default is aligned from 10 s to 3 s (matching `display/app-config.json`'s `tile_gap_s`), and the
  Bluetooth link re-reads the negotiated ATT MTU after notification enablement so logs report the real negotiated size
  instead of the pre-exchange 23 bytes.
- **Not changed:** the detector, its thresholds and window size, the Live Activity's strict urgency rules, and the
  server's clock-offset check (`GET /api/clock`). Signed updates bring the publisher change to the Pi; install the new
  apps on the phones.

## 1.9.14: a Raspberry Pi 4 analyses its two RTL-SDRs without joining them (6 December 2026)

Why: a Raspberry Pi 4 user with two RTL-SDRs saw the doctor's **Speed** line at 60 to 61 %: the detector analysed
about three fifths of the time. Measured on that Pi (the detector stopped), joining the two sticks into one 6 MSPS
stream took 1.09 s of one core per second of signal, more than the Pi has on one core, and spreading it over 2, 3 or
4 threads took 1.06, 1.12 and 1.17 s: the join waits on memory, not on arithmetic (from_u8 0.18, FFT 0.26,
bins 0.11, inverse FFT 0.44, to_int16 0.11 s).

- In the Raspberry Pi 4 mode, with the RTL-SDR pair only, the two sticks are no longer joined (`p0/rtl_split.py`).
  The receiver puts both sticks' bytes side by side in the ring as they come (4 bytes a sample); each analysis
  window makes the channel grid from each stick's own FFT (1024 points at 2.56 MS/s, 1152 at 2.88 MS/s: ten 2.5 kHz
  bins per channel, 0.8 ms columns) and recognises a burst on the stick that holds its channel, tuned straight to
  75 kHz. Channels 0 to 99 come from stick A, 100 to 199 from stick B, as before.
- On the development PC the whole analysis of a busy band takes 0.09 s per second of signal, against 0.21 s for the
  join and the analysis of 1.9.13 (`pi4_split_bench.py`, 8 bursts every third of a second, all recognised both
  ways). The join's thread is gone: packing the bytes takes under 0.01 s. The grid takes only each channel's bins out of
  each few milliseconds' spectrum while it is still in the processor's cache: a window's whole spectrum is 3.2 MB,
  three times a Raspberry Pi 4's cache.
- The same 200 channels, the same raster, the same frequency correction and the same thresholds: in the tests, noise
  levels agree with the joined grid within 1 dB and bursts within 1.5 dB on the band's ends, beside each stick's
  centre and on both sides of the handover, the same candidates are found, and recognition gives the same carrier
  frequency within 10 Hz.
- Each stick's DC is taken off with the window's own mean, measured over 16 stretches of one FFT length. Not over
  every nth sample: a steady carrier at a multiple of the rate over n folds onto 0 Hz there, and put such a mean
  38 counts out in a test (found in review before release).
- Recordings of a window and sighting snapshots keep the sticks' bytes as they are, described as `rtl_pair_u8` with
  both sticks' centres; `analyze.py`, `examine.py` and `impulse.py` say so instead of reading them as int16.
  Support packages now include each recording's description.
- The input level adds both sticks and stays within int16, as the joined stream did: a strong pulse in two
  overloaded sticks reads as saturating, not as a corrupt block that drops the window (found in review).
- The learned frequency correction keeps its key (the nominal 6 MSPS), so it carries over between a Pi 4 and a Pi 5.
- Confirmation threads: samples the Raspberry Pi 4 mode passes over on purpose no longer count as lost samples, which
  put checking on one thread for five minutes, or for the rest of the drive at the second time.
- A Raspberry Pi 5, a PC, the Airspy and the RSP receivers work as before; so does the Pi 4 mode with a centre off the
  25 kHz raster (`watch.py --freq`), or one that puts a channel exactly on the boundary of both sticks' shares
  (382.5125 MHz), which keeps the join and says so.
- Tried and left out: the join on several threads (no faster on the Pi 4, above); tuning a burst in one rational
  step from 2.56 MS/s (2.7 ms a region against 1.8 ms at 6 MSPS; the two steps used take 1.2 ms); a first step that
  decimates by 8 (0.8 dB lower at a channel's edge and 15 dB less rejection where it folds).
- Found in review: in the window overlap a burst that starts within about 0.4 ms of where one window hands over to
  the next can be counted by both windows in this mode (2 of 36 start times in a sweep across the boundary, 0.2 ms
  apart). The 60 s alert cooldown keeps it to one message.

## 1.9.13: the doctor on a Pi with a folder closed to its user (6 December 2026)

Why: on a Raspberry Pi 4 user's Pi, `bash ~/Slot17/setup.sh doctor` stopped with `PermissionError` on
`/opt/slot17-display/config.json`. To tell a car from a display server, the doctor looks whether that file is there;
the folder exists on that Pi and its user may not enter it, and Python's `Path.exists` raises then instead of
answering. The apps' setup check names the role (`car`) and was not affected.

- A folder on the way that the user may not enter now counts as there, and other errors as not there; the check
  goes on. On that Pi the doctor takes it for a car, as the detector's folder is there.
- Under sudo the doctor reads the settings of the user who ran sudo. Before, it looked in `/root/.config` and said
  that the server, Bluetooth, Pushover, signed updates and the receiver were not set up (on that Pi: "no Airspy"
  for an RTL-SDR pair).

## 1.9.12: updates install within their time again (6 December 2026)

Why: our Raspberry Pi 5 put release 1.9.11 off at its start: "checks took longer than 70 s; tried again at the
next start (1 of 3)". A Pi tests each release in a copy before installing it, and the updater that is installed
sets the time: 70 s, or one and a half times 0.4 of the last full check. The copy's share had grown from 0.36
(4 December) to 0.63: one test (`test_update.RealChecks`, the release that breaks the detector) runs a whole copy
check inside the copy, so the copy did its work about twice, and the Pi 4 mode's tests made that work longer. After
three starts like that a Pi rejects the release for good, so 1.9.10 and 1.9.11 went to no Pi but ours.

- That test is left out of the updater's copy. The release checks, CI and the Pi's full check at the first start
  after an install still run it. On the development PC the copy takes 0.37 of the full time again.
- Before publishing, the release script times the copy against the full checks on the same export and refuses a
  release whose copy takes more than half.

## 1.9.11: the Raspberry Pi 4 mode on older numpy (6 December 2026)

Why: the release check of v1.9.10 failed on Ubuntu 22.04. Its numpy (1.21) refuses a float32 view of a slice that
isn't C-contiguous, and 1.9.7's join in portions took one; numpy from 1.23 on allows it, so Raspberry Pi OS,
Debian 12 and 13, Ubuntu 24.04 and the tests on every push passed. On such a computer the Raspberry Pi 4 mode's
join failed as soon as it was used.

- `slowmode.join_int16` takes the float32 view of the whole inverse transform and then cuts the samples it keeps:
  the same memory and the same numbers, on every numpy.
- A test runs the join with such views refused, as that numpy does, so the tests on every push catch it too.

## 1.9.10: a failed start check says why, in the app, the doctor and support packages (6 December 2026)

Why: the question after 1.9.9 was whether the doctor and the logs now always show what went wrong and how. For a
start check that fails they didn't: on 5 and 6 December the app showed nothing at all (the publisher starts only
with the detector, and Bluetooth runs in it), the doctor said only "its last start failed, read the journal", and a
support package needs the publisher too. Only the journal over SSH named the test.

- Every check at the start of a drive is kept in `start-check.json` (next to the start check's record in
  `~/.local/state/slot17/`): passed or not, which tests failed with the last line of each traceback, the errors,
  the software, and after a failure whether the app was told and a fix fetched.
- After a failure, once there is a network, the Pi sends its state to the server once (`display_publisher.py
  --once`) before fetching a fix. The app then shows **Detector stopped by itself: start check failed:** and the
  test, with the apps as they are. Without a server (Bluetooth only) the app still hears nothing: Bluetooth runs in
  the publisher, which starts only with the detector.
- The doctor's **Detector service** line names the failed tests and why, and whether a fix was fetched, instead of
  pointing at the journal; while the Pi looks for a network after a failure, it says so.
- Support packages carry `start-check.json` and the signed updates' state (`update-status.json`).
- The server takes 16 doctor lines; past 16 the publisher now leaves out the last fine ones instead of whatever came
  last, so no problem or note is cut off (a Raspberry Pi with two RTL-SDRs can have more lines).

## 1.9.9: a Pi whose start check fails fetches the fix by itself (6 December 2026)

Why: with 1.9.8 ready, our car's Pi still couldn't fetch it on its own. At a start it fetches only if it has a
network within its first seconds (the 4G stick takes 30 to 45 s, the iPhone's hotspot up to about 140 s), and
otherwise the publisher fetches during the drive, but the publisher starts only with the detector. A Pi whose start
check fails at every start could therefore wait for a fix forever; ours got it over a cable at home.

- When the check at the start of a drive fails, that start fails anyway, so the time the service still allows goes
  to the fix: the Pi waits up to 90 s for a network and fetches the newest signed release. The next start tests and
  installs it before the receiver opens, as every update.
- It never waits past the service's start limit (less 30 s for the fetch itself): `p0/update.py` notes when the
  start began. Run by hand, in the updater's own copy, on GitHub or in the release checks, the check fetches nothing.
- A start check that passes changes nothing, and nothing waits on a start that works.

## 1.9.8: a Pi that updated itself to 1.9.3 or 1.9.4 starts its detector again (6 December 2026)

Why: our car's Pi went silent after it updated itself from 1.8.2 to 1.9.4 on 5 December: the app heard nothing from
it on the next drives, over the iPhone's hotspot or the 4G stick. Both networks worked (the Pi set its clock over
them, and the stick reached the server in 59 ms). The detector didn't start: its start check failed one test, and
the publisher, which talks to the server and the app, starts only with the detector.

- `test_update.SlowerComputers.test_the_service_budget` (1.9.3) also checked `deploy/tetra-detector.service` for
  the 600 s start limit. Signed updates never replace `deploy/`, so a Pi installed before 1.9.3 keeps a 90 or 200 s
  file there, and it failed this check at every start that ran the full suite (a Raspberry Pi 5 does when its tree
  changed, and at least every 20th start; ours at the very next one). The updater tests a release in a copy without
  `deploy/`, where the check skips, so the release passed there and was installed.
- Now the check runs only where `deploy/` is as new as the code: this repository, GitHub's tests, and a Pi that
  never took a signed update. The Bluetooth examples in `shared/` have kept to that rule since 1.8.0; 1.9.3 didn't.
- Before it is signed, each release is now also tested in a tree shaped like a Pi that has updated itself: the new
  `p0/` and `tests/`, with `deploy/` and `shared/` as the first signed release had them and an install record.
  That run fails on 1.9.3 to 1.9.7.
- A Pi stuck this way fetches 1.9.8 at a start only if it has a network within the first few seconds, because the
  publisher, which fetches during the drive, doesn't run. Otherwise, run once on the Pi:
  `sed -i 's/^TimeoutStartSec=.*/TimeoutStartSec=600/' ~/Slot17/deploy/tetra-detector.service`, then `sudo systemctl start tetra-detector.service` or switch the Pi off and on.

## 1.9.7: the Raspberry Pi 4 mode does the same work with far less memory traffic (6 December 2026)

Why: after 1.9.6 the question was whether the code itself had been looked at for the Raspberry Pi 4: a phone app
watches TETRA channels, so a Pi should manage. 1.9.6 passed over what a Pi 4 couldn't keep up with; it didn't look at
how each stage spends its time. Now each stage was measured alone, on one core of the development PC, with variants
taken in turn: half of the join and most of the channel grid were copying arrays too large for the processor's cache,
not arithmetic.

- **The RTL pair's join in portions of 4 blocks of 2 ms** (`slowmode.join_int16`). A batch of 25 blocks makes a
  3.6 MB spectrum, and a computer that has fallen behind joins up to 100 blocks at once, 14 MB; a Raspberry Pi 4 has
  1 MB of cache for its four cores. Each portion goes through the same transforms, weights and additions in the same
  order, and the result goes straight into the ring's int16 instead of through two more full-size copies. About
  130 against 75 ms of CPU per second of signal on the development PC.
- **The channel grid 32 FFT frames at a time** (`slowmode.channelise`): windowed, transformed, squared and averaged
  while a chunk is in the cache, instead of each step over the whole 15 MB window; the window, the correction's
  oscillator and the channel bookkeeping are kept from one window to the next; one FFT thread, leaving the other
  cores to the join and the recognition. About 70 against 30 to 36 ms per second of signal.
- **The same numbers bit for bit**: the joined stream, the channel power, the occupancy, the channels and the
  candidates (`tests/test_slowmode.py`). Why four and thirty-two: the FFT transforms four rows at a time with the
  processor's 128-bit vectors and any left over one by one, which rounds the last bit differently (measured: rows
  done one to three at a time differ from the same rows in a batch). Multiples of four keep the whole batch's
  grouping. On another processor the tests allow the one count `test_rtlsdr` already allows between batch sizes.
- **`--save-power` is left out** in the mode. The service passes it everywhere: a research record of every window's
  channel power, which nothing in the detector or the apps reads, about 1 GB an hour to the card.
- **Where a second of signal goes now** in the mode, on one core of the development PC: the join 75 ms plus 13 for
  the sticks' bytes, on its own thread; the analysis about 30 for the grid, 18 for the samples' conversion (1.9.6),
  9 each for the candidates and the channel telemetry, 3 for the signal check, on another; recognition 3.5 ms per
  candidate region, on the worker threads. So about 90 ms for the join's thread and 70 for the analysis's, where
  1.9.5 needed 140 to 160 for each (1.9.6 took 40 off the analysis). A Raspberry Pi 4 core is several times slower
  than this one; the doctor's **Speed** line shows how much of the time a Pi 4 analyses.
- **Not changed:** detection (the 200 channels, the 0.64 ms frames, the grid eight times finer than a channel, the
  thresholds, the 64 ms look-back, the recognition); a Raspberry Pi 5 and every other computer without the setting;
  the apps.

## 1.9.6: the Raspberry Pi 4 mode; the start-up checks no longer teach the receiver a frequency correction (6 December 2026)

Why: the same Raspberry Pi 4 user, with two RTL-SDRs. The detector stopped about a minute after every start
(`AnalysisFailure: no analysis window completed within watchdog deadline`). Its journal: 20 windows in the first
9 s, where keeping up takes 36, then "host began dropping samples", and no window after that. Joining the two
sticks into one 6 MSPS stream costs about 38 % of a Raspberry Pi 5 core (`docs/design/RECEIVERS.md`), so about a
whole core of a Pi 4, which is two to three times slower. Each stick's waiting room then overflowed one USB
transfer (12.8 ms) at a time, every analysis window crossed one of those gaps and was skipped, and after a minute
without a window the watchdog stopped the detector. Recording is not where the time goes (about 3 % of a core).

- **The Raspberry Pi 4 mode** (`p0/slowmode.py`). On for a Raspberry Pi 4, a Pi 400 and a Compute Module 4;
  `"slow_computer": true` or `false` in `~/.config/slot17-receiver.json` decides on any computer. Off, as on a
  Raspberry Pi 5, the detector does exactly what it did: the whole-detector tests check that nothing of the mode
  reaches the session, the heartbeat or the summary. On:
  - **The RTL pair's join, once 2 s behind both sticks, passes over that backlog of both at once**, keeping one
    batch (`receiver_rtlsdr.py`, `catch_up_s`). The stream gets one gap every few seconds instead of one every few
    milliseconds, the halves stay aligned, and the windows between the gaps are analysed as on any computer.
  - **Samples passed over that way, and windows the analysis skips because it fell behind, aren't faults.** The
    share of the time analysed is reported instead: in the heartbeat (`slow_computer`), in the doctor's new
    **Speed** line and, once a session, as the steady fault "share of the time analysed on this slower computer,
    percent" when it is below 95 % after the first minute. A burst in a stretch passed over is missed, such as a
    single registration; a radio in a call sends one every 57 ms and is still heard.
  - **Recognition keeps to one thread while the computer falls behind**, as after any loss of samples
    (`pipeline.confirm_workers`): each pass counts as one, which leaves the other cores to the join.
  - **int16 to complex64 in one step**: the same values bit for bit, about four times faster (a
    0.25 s window: 9.3 ms against 2.2 ms on a PC).
  - **The start-up checks' note** for real-time checks that didn't keep up says what the mode does.
  - **Measured** with the real detector, two paced stand-in sticks and the join slowed to half their rate: without
    the mode it stopped after 33 s with `AnalysisFailure`, as on the user's Pi; with it, it ran the whole minute,
    analysed 39 % of the time, lost no samples and recognised all six test channels.
- **The start-up checks taught the receiver a frequency correction.** Tests that run the whole detector on
  stand-in receivers saved what they had learned from their own test signals in
  `p0/calibration.learned.local.json`, at every update's full checks. They did so under the key of an RTL-SDR pair
  with serials 00000001 and 00000002, the very serials the setup suggests for two sticks that share one: such a
  pair got a session of test signals added to its correction at each update. The tests and the stand-in scripts
  now keep it in their temporary folder, and a test checks that the real file stays as it was. What earlier
  updates wrote stays in the file.
- **The doctor's Calibration line** shows the value learned for the receiver in use, which the heartbeat names,
  instead of the newest of any receiver: on the Pi 4 it showed a stand-in's -0.00 ppm while the detector said
  "none yet".
- **A test of the receiver wait** failed whenever `test_rtlsdr` ran before it, which left the detector's stop flag
  set; it clears the flag first.
- **Not changed:** detection, thresholds and recognition; a Raspberry Pi 5 and every other computer without the
  setting; the apps.

## 1.9.5: Bluetooth on a Raspberry Pi 4 from Lite; the doctor says when phones can find the Pi; iPhone app 1.10.1 (6 December 2026)

Why: the same Raspberry Pi 4 user, on 1.9.4. Bluetooth worked only after they installed `pi-bluetooth` by hand. Then
they paired through `bluetoothctl` and waited for a code from the Pi, while the doctor said "Bluetooth: on, shown as
…" and nothing was on the air yet: the detector was still in its start-up checks. And on CarPlay our own Live
Activity kept coming back with "Updated to 770e8e3".

- **pi-bluetooth.** It sets up a Raspberry Pi's own Bluetooth (`bthelper`) and comes with Raspberry Pi OS with a
  desktop; Lite lacks it. 1.9.4's setup had installed `python3-dbus` and `python3-gi` on the user's Pi 4, and
  Bluetooth worked only once `pi-bluetooth` was installed as well. The image now has it, and the setup installs it on
  a Raspberry Pi with Raspberry Pi OS's own archive, the only place the package exists. The user also reinstalled
  `bluez` and `firmware-brcm80211`, which Lite has; `pi-bluetooth` was the one that was missing.
- **The doctor's Bluetooth line** said "on, shown as …" whenever the adapter worked. But the link runs in the
  publisher, which starts with the detector, after its start-up checks, so phones find nothing before then. Now the
  line says "not on the air yet", when it will be, and that the app sets it up, not the phone's Bluetooth settings. A
  detector that stops by itself later keeps the publisher and the link, and the line stays ok.
- **The setup** ends its Bluetooth step the same way. The code it makes is to be typed under "Code from the car
  computer", the app's own label; it said "Code from the Pi", which the app doesn't show. On a Raspberry Pi 4 it says
  that the start-up checks take several minutes after an update, and Bluetooth waits for them.
- **The doctor's start-up line** said the checks take up to a minute; on a Raspberry Pi 4 after an update they take
  several.
- **README:** a troubleshooting row for "no code comes from the Pi" after pairing in the phone's settings or with
  `bluetoothctl`: Slot17 asks for no Bluetooth pairing at all.
- **iPhone app 1.10.1:** the Live Activity's "Updated to …" is shown for its five minutes once per update. The Pi
  reports an update as installed for its whole power-up, and the app kept "already shown" only in memory, so each time
  iOS started the app anew the line came back for five minutes. Now the app keeps it.
- **Not changed:** the detector, its thresholds and its tests; the Android app (1.12.1). Signed updates bring the
  doctor. The setup's changes need the install line again; for Bluetooth alone, `sudo apt install pi-bluetooth`.

## 1.9.4: Bluetooth from the ready-made image; no install beside a starting detector (5 December 2026)

Why: the same user's Raspberry Pi 4, now on the 1.9.3 image. Its first start finished "except Bluetooth": "the install
found no Bluetooth adapter (or BlueZ wasn't running)". The install line, run afterwards, stopped at the checks with
"another detector already owns this runtime lock", and the doctor said the detector's last start had failed.

- **Bluetooth never came up from the image.** Slot17's Bluetooth needs `python3-dbus` and `python3-gi`. Raspberry Pi
  OS with a desktop has them; Lite, the image's base, doesn't (its package list of 4 December 2026), and nothing
  installed them. The adapter check then stopped at the missing module and said "no adapter found". The same on any
  Lite system set up with the install line. The Pi we develop on had them already, so it never showed. Now the setup
  installs both, the image has them, and the image build checks that they import. When the adapter check can't look,
  the setup's note says why (for example "missing dbus").
- **The setup and the install line ran beside a starting detector.** They asked `systemctl is-active --quiet`, which
  is true only once the detector runs. While it starts, the state is "activating": the updater's check and the
  detector's own checks run then, before the receiver opens, and on a slower Pi they take minutes. The setup's checks
  and the detector's then collide on the receiver lock, and whichever comes second stops. Now "activating" and
  "deactivating" count too, and so does the image's first start while it installs (its own install excepted, which it
  marks with `SLOT17_FIRST_START`). If the setup's checks still meet the lock, it says what holds it.
- **The first start could install beside the detector.** An install that stops after the detector service is in
  place is tried again at the next power-up, where the detector also starts by itself; one of the two then fails on
  the lock, which would explain the doctor's failed start. The first start now stops the detector before it installs.
  If the detector had opened the receiver already, the install doesn't start it again in that power-up (one opening
  per power-up); it starts by itself at the next.
- **Not changed:** the detector, its thresholds and its tests. Signed updates never replace `deploy/`, so a Pi set up
  before gets the new setup by running the install line again. For Bluetooth alone, `sudo apt install python3-dbus
  python3-gi` is enough, then the Bluetooth setup (README, troubleshooting).

## 1.9.3: a Raspberry Pi 4 installs, starts and updates; Android app 1.12.1 (4 December 2026)

Why: a user wrote the 1.9.1 image for a Raspberry Pi 4 (4 GB). Its first start stopped five times with "regression
tests failed". The suite took 243 s the first time (77 s on the development PC) and 597 s after that, and one to
four tests failed each time. All of them send samples through the live pipeline against the clock:
`test_bursts_across_both_halves_are_recognised` (the RTL-SDR pair, through a stand-in),
`test_a_stream_and_a_clean_end`, `test_every_burst_is_recognised_exactly_once_at_its_time` and
`test_a_real_burst_beside_a_broadband_spike_is_inspected_first_and_matched`. The detector gives each window's
candidates at most 90 % of the window and leaves what it can't finish, so on a slower computer these fail with the
code right. The image build already left the same eight out under emulation, for that reason.

Two more problems for a slower computer, found while looking:
- **Every 20th start ran the full suite before the receiver opened.** On a Pi 4 that is 4 to 10 minutes, past
  the service's 200 s start limit. The killed run recorded nothing, so the next start tried again: from the 20th
  start on, the detector would never have started.
- **The updater tests a release in a copy within 70 s.** The copy runs 0.36 of the suite's time (28.1 of 77.1 s
  here), so about 90 s on that Pi 4. After three starts that ran out of time, a release is refused for good.

What changed:
- **Real-time checks that are the only failures are a note on the Pi, not an error** (`REALTIME_TESTS` in
  `p0/preflight.py`). The setup shows it, and the test record is written as for a pass. The code has passed
  them before its release; `--strict`, used by CI and `audit/publish_release.py`, still counts them. Any other
  failure stops the install as before. Tried end to end on a copy: a failing real-time test passes with the note
  and writes the record, the same with `--strict` fails, an ordinary failure fails.
- **The record says how long the suite took.** A computer that needs over 2 minutes keeps to the smoke test at
  starts while its code is unchanged; a change still means the full suite.
- **The updater's copy gets one and a half times what this computer's own last check suggests**, from 70 s up
  to 300 s, within the service's start limit less 60 s. That limit is now 600 s for new installs (200 s until
  now); a normal start still takes seconds.
- **The setup says when the Pi lacked power or ran hot** since power-up (`vcgencmd get_throttled`): a Pi slows
  itself down then, which would explain the 597 s runs above, two and a half times the first. The doctor's power line names
  the right supply for a Pi 4 (5.1 V 3 A) and a Pi 5 (5 V 5 A).
- **Not changed:** the detector, its thresholds and the tests themselves.
- **Figures:** from the user's log and this PC.

Android app 1.12.1, from the same user's Samsung:
- **A long value squeezed its label.** In Settings, Bluetooth to the car computer, "On the car computer" stood
  one letter wide, drawn through "The car computer has not reported its Bluetooth yet". `LabelledRow` was a
  `Row` that measured the value first at the full width. Now the label gets what it needs, up to 45 % of the row
  when the value is long, and the value the rest, on the right.
- **The system's navigation bar stays hidden** under the app's own tabs; a swipe up from the bottom edge shows it
  for a moment.

## 1.9.2: the detector learns the receiver's frequency by itself (4 December 2026)

Why: every receiver's frequency is a little off, and a TETRA channel is 25 kHz wide. Until now the error was
measured once, by `setup.sh car --calibrate`, from the base stations' downlink (390-395 MHz). That had four
problems:
- **The image skipped it**, and so did anyone who answered no.
- **It needed a second opening of the receiver**, at the start of a power-up.
- **It found nothing** indoors, behind concrete, or in countries with another downlink band.
- **For an Airspy it measured another set-up than the detector's**: 3 MSPS against the detector's 6. On our
  Airspy it said +9.6 ppm, while the detector's own matches fit +4.09. The cause is not shown. If it holds for
  other Airspys, that calibration left them about 2.1 kHz off, against 1.6 kHz without it.

- **Learned from its own matches.** Every recognised burst already carried its carrier offset (`carrier_hz`,
  good to 1-2 Hz from 15 dB). Radios hold their frequency to within about 100 Hz of their mast's, so the median
  over many radios is the receiver's own error, measured at exactly the settings the detector uses.
  `p0/autocal.py` takes bursts recognised by the standard rule at 15 dB or more, not on the aircraft channels
  (helicopters' Doppler) or the band edges. It takes the median per channel, then across channels, from at
  least 20 bursts on 3 channels. Every 5 minutes, and at the end of a session, it saves the result in
  `p0/calibration.learned.local.json`, per receiver (kind, serial numbers, sample rate). The next start uses
  it; a running session never changes its correction.
- **Safeguards:**
  - Channels that disagree by more than 200 Hz save nothing.
  - A learned value moves at most 1 ppm a session, and never past 30 ppm.
  - `carrier_hz` repeats every 4.5 kHz, so the training word's own estimate chooses the right one.
  - `SLOT17_LEARN_CALIBRATION=0` switches it off.
- **Measured:**
  - Synthetic bursts from a receiver 4.09, -3, 6.5, 8 or 11 ppm off, through the real channeliser,
    detector and recogniser, are learned to within 0.01 ppm.
  - So is our Airspy set to the downlink's 9.61 ppm.
  - On 7 of our drives (8 to 17 November) it gives 3.83 to 4.08 ppm, from 38 to 135 bursts each.
- **The setup no longer asks to calibrate.** `--calibrate` stays as a rough start for a receiver more than about
  8 ppm off (an RTL-SDR stick without a TCXO); the detector then refines it. The doctor and `setup.sh car
  --check` say what was learned. The heartbeat and `summary.json` carry `frequency_correction`, and each
  session's `events.jsonl` says which correction it used.
- Detection itself, its thresholds and the apps are unchanged.

## 1.9.1: the setup page makes the pairing code, and the image is for a Raspberry Pi 4 too (4 December 2026)

Why: without a server, the setup page asked for a pairing code from the app, so the app had to be installed and
opened before the card could be written. And Raspberry Pi Imager listed Slot17 for a Raspberry Pi 5 only, while a
user asked for a Pi 4: the guides and the parts page already allowed one, and `setup.sh car` already ran on it.

- **The setup page makes the pairing code.** With **Bluetooth only, no server**, it makes the code at once in the
  browser, from 16 bytes of the browser's own random source (`crypto.getRandomValues`), exactly as the apps and the
  Pi's setup make one: the same 27 characters with a check character, in groups of four. It goes into
  `slot17.txt`, and the page shows it, with **Copy**, where it is made and again on the last step, with where it goes
  in the app: **Code from the car computer**, then **Use the code**. A code from the app can still be typed in
  instead. Like everything on that page, the code is never sent or stored. `scripts/test_setup_page.py` checks that
  the page writes the same code as `p0/bluetooth_frames.py` for the same bytes (the shared examples the apps' tests
  use included), and that each new code is one the Pi accepts.
- **A Raspberry Pi 4 in Imager's list.** The image is Raspberry Pi OS Lite (64-bit), which starts on a Pi 4 as on
  a Pi 5, and nothing in it is particular to the Pi 5. `slot17.rpi-imager-manifest` now names the Raspberry Pi 4
  too, with Raspberry Pi's own entry for it, so Imager offers Slot17 when you choose a Pi 4. The Pi 4 is slower:
  its first start runs the full checks on the Pi itself, the real-time ones included, before it opens the receiver,
  and installs Slot17 only if they pass. The setup page, the README, BUILD and the FAQ say Pi 5 or 4.
- **Quoted as the apps show it.** 1.9.0's rename had also changed two of the apps' own words in the README: the
  field **Code from the car computer** and the message **A different car computer answered**. Both are back as the
  apps show them.
- Detection, the receivers, the apps and updates are unchanged.

## 1.9.0: the ready-made image sets itself up, Raspberry Pi Imager lists Slot17, and a setup page makes slot17.txt (4 December 2026)

Why: the ready-made image could wait forever without a word. Raspberry Pi Imager 2 offers its settings (username,
Wi-Fi) only for an image from a list, never for a file chosen with **Use custom**, so a card written that way had no
user. Raspberry Pi OS then asks for one on a screen and keyboard (its `userconfig` dialog, on the eighth console),
and Slot17's first start was ordered after that dialog, so it never ran and wrote nothing to `slot17-setup.log`. Its
wait for "the user with uid 1000" could not have helped: Raspberry Pi OS's placeholder account is uid 1000 itself.
The phone's hotspot was also asked for twice, in Imager and in `slot17.txt`, and the Wi-Fi was set up only by the
installer, minutes in. The README's Imager note of 3 December (make a local list with Raspberry Pi's helper rather
than downgrade to Imager 1.9.6, and look for the wait for uid 1000 in the log) is replaced: none of it is needed now,
the helper does not handle this image's file, and that wait is gone.

- **The first start in two stages.** A new early stage (`slot17-provision.service`, `deploy/image/provision.py`) runs
  after Raspberry Pi OS has applied Imager's settings and before the network starts. From `slot17.txt` it makes the
  account the way Raspberry Pi OS does for Imager (its own `userconf` and `chpasswd`), saves each Wi-Fi network as a
  NetworkManager profile, and sets the name and the Wi-Fi country. Then Slot17 installs as before, only once a real
  account exists. SSH and the Wi-Fi networks therefore work even when the install stops.
- **The account.** Made by Imager, or from `username` and `password` (or a SHA-512 hash of it) in `slot17.txt`, with
  optional `ssh_key` lines. An account that exists is never changed, and a password for it in `slot17.txt` is ignored
  and removed. A username one of the system's own users or groups has (such as sudo or audio) is refused. No default
  password, no automatic login, and the installer's sudo rights without a password last only
  while it runs, as before. A power cut in the middle of making the account is finished at the next start.
- **Wi-Fi, entered once.** `wifi_name`/`wifi_password` (home) and `hotspot_name`/`hotspot_password` (the phone) are
  saved before NetworkManager starts, the hotspot first in line. A network name takes any character, letters with
  accents included, and a password any character on a US keyboard (spaces, quotes, `;`, `\`), as WPA allows;
  NetworkManager's own reader checks that each profile reads back exactly
  (`scripts/test_provision.py`, in a Debian container on GitHub). A network Imager already saved, with the same
  password, is not saved a second time. A Wi-Fi password written later is saved again at the next start, to correct a
  wrong one; one that can't be saved stays in `slot17.txt` until it is corrected. Passwords stay off the command line and out of the log.
- **Raspberry Pi Imager's list.** Each release now has `slot17.rpi-imager-manifest`, Imager's own format for a list of
  images, with the image's address and its sizes and SHA-256 sums (Imager checks the unpacked image against its sum),
  made only after the image is uploaded and its upload matches the build. A new one goes up under another name first
  and then takes the old one's place, and a release whose file already names its image is never built over. In Imager, **App Options**, **Content Repository**:
  `https://github.com/efeorman/Slot17/releases/latest/download/slot17.rpi-imager-manifest`. A release whose image
  comes later keeps the previous list until its own image is there.
- **The setup page**, [slot17.cloud/setup/](https://slot17.cloud/setup/), in the site's eight languages: receiver,
  how to write the card, login and Wi-Fi when Imager doesn't set them, server or Bluetooth pairing code, then
  `slot17.txt` to save or copy. It runs in the browser only: it makes no request at all (its security policy forbids
  any), stores nothing, and puts the Linux password in the file only as a SHA-512 hash. The page and the Pi
  check every value the same way (`scripts/test_setup_page.py` runs both).
- **A screen on the Pi** shows a line under Raspberry Pi OS's **My IP address is ...**: 127.0.1.1 there
  means no network yet (it is the Pi's own name), and where the setup log is. A user with a TV asked what that meant.
- **The image build** now checks the base image's own first-start parts, records the unpacked image's size and
  SHA-256, and runs the first start in a throwaway copy of the image (an overlay, under ARM emulation) for five cases:
  a card without Imager's settings, one with them, a power cut while the account is made, no account given, and the
  template itself. A failure stops the image from being published.
- `setup.sh car` takes the Pi key also from `SLOT17_PI_KEY`, which keeps it out of the process list. A server
  address ending in `/` now gets port 5732 as it should (it went to port 80), a slot17.cloud address always gets
  HTTPS, and the display settings file is written anew, readable only by the user, even where an older one was not.
- **The guides call it the Pi.** The README, the other guides, the website, the setup and the first start's messages
  said "car computer" for the Raspberry Pi in the car; they now say "the Pi". The README's old headings keep their
  links. The apps' own labels, such as **Bluetooth to the car computer**, are quoted as the apps show them.
- **Can the server run on the Pi itself?** No: the FAQ, the README and the setup page now say why (it is off with the
  car, and your phone can't reach it over the internet) and what to use instead: Bluetooth with a pairing code.
- Detection, the receivers, the apps and updates are unchanged.

## 1.8.2: the car computer's screen opens the new page after an update, a pen's drag scrolls, and a full card no longer stops the status (28 November 2026)

From the same user's 3.5-inch screen after the update to 1.8.1: the cockpit said 1.8.1, but the screen still showed the
old drive mode and scrolled only by its scrollbar. And their SD card was full (0.0 GB), with the detector degraded.

- **The new page after an update.** The car computer's screen opens its page at power-up, and an update is installed a
  little later in the same start, once its tests pass. The screen then kept the old page for the whole drive, while
  the cockpit already showed the new version. Now the page carries its fingerprint, and the screen opens the new page
  by itself within about 10 seconds of an update, in drive mode as at every start (not while a note is being typed).
  The screen's own server (`p0/screen.py`) starts again by itself when an update replaces it. This works from the
  update after 1.8.2 on: the start that installs 1.8.2 itself still shows the old page until the next start.
- **A pen's drag scrolls.** Some touchscreens report themselves as a pen (a stylus) rather than as a mouse or as touch,
  and Chrome scrolls nothing on a pen's drag. On the car computer's own screen a pen's drag now scrolls like a mouse's
  (1.8.1), a drag that starts on a button presses nothing, and a tap presses as before. A screen that reports touch
  scrolls by itself, as before.
- **No scrollbar on the car computer's own screen,** since a drag scrolls there. Phones and browsers keep theirs.
- **With little space left, the log no longer fills the card.** Recording pauses below 5 GB free, but the detector's
  log went on with a health line for every quarter second, each with a table of all 200 channels: about 0.56 GB an
  hour. On a user's SD card that went on until the card was full, so the detector could no longer write its status
  and showed as degraded. Now, below 5 GB free, those lines keep the channel table only every 30 seconds (about
  0.05 GB an hour), and below 1 GB they stop; the car computer's screen and the apps still show the latest health,
  and matches, sightings and faults are always written. New recordings are refused at once below 5 GB, as before.
  A full card still needs old drive folders deleted (`~/Slot17/captures/`): recordings are never deleted by
  themselves.
- Detection, the apps and the setup are unchanged.

Tests: browser 64, two new: a pen's and a finger's drag on the car computer's screen, and the screen opening the new
page through the real `p0/screen.py` after the page is replaced. Screen server 14, two new: the page's fingerprint, and
the server ending when an update replaces it. Detector, three new: with little space, with almost none, and with
enough, each with the health lines and a match or a sighting.

## 1.8.1: drive mode on small screens, and scrolling on a touchscreen that acts as a mouse (28 November 2026)

From a user's car computer with a 3.5-inch 480 x 320 resistive touchscreen in a case on a Raspberry Pi 5:

- **Drive mode on a small screen.** Drive mode is drawn at 844 x 390 and scaled as a whole. A screen smaller than that
  and taller in proportion (480 x 320, 800 x 480) was scaled by its width, so the one bar was a thin strip of 12 small
  segments with empty space under it. Now:
  - a narrow bar has fewer, wider segments: 9 on a 3.5-inch screen on its side, 11 standing up, and 12 wherever each
    can be 24 px wide;
  - the last segment fills in quarters, so the bar shows the same share of its scale (6 to 36 dB, as before) on every
    screen; 14 dB fills 3 1/4 of 12 segments, where it was rounded up to 4;
  - on a screen smaller than the design and taller in proportion, the bars and the number take part of the spare
    height. Larger screens keep the design's proportions exactly, and long screens (1920 x 440, 1920 x 480,
    1280 x 400) look as before.
- **Scrolling by dragging on the car computer's own screen.** Some touchscreens report themselves as a mouse, and a
  finger's drag then scrolled nothing in the cockpit; only the thin scrollbar did. On the car computer's own screen a
  drag now scrolls what is under it, a drag that starts on a button doesn't press it, and a tap presses as before.
  Anywhere else a mouse stays a mouse.
- Detection, the apps and the setup are unchanged.

Tests: browser 62. Two are new: the small screen's segments and quarters, and drag-scrolling on the car computer's
screen. The three-bar fit test now also runs at 480 x 320, 320 x 480, 1920 x 440 and 1280 x 400.

## 1.8.0: helicopters marked, without any server, and the new receivers ready for their first drive (27 November 2026)

**Aircraft.** A match on channels 190–199 is now marked as an aircraft, with a helicopter and the word Aircraft in
blue: on the meters, in the alerts, in the iPhone's Live Activity and Dynamic Island, in Android's ongoing
notification, on the web page and in drive mode, and on the car computer's own screen.
- **Why those channels:** ECC/DEC/(06)05 sets 384.750–385.000 MHz aside for emergency services' aircraft, and above
  about 150 m an aircraft's radio uses only them (ETSI TR 102 300-6).
- **Checked against our drives:** 24 % of all matches were on those channels. Against the public flight tracks of 18
  Dutch police and trauma helicopters, in minutes with such a match one was flying within 20 km half the time,
  against 4 % in other minutes of the same drives (TETRA-SIGNALS.md §12).
- **Sound for aircraft** in each app's and the web page's Settings switches their sound off (on by default). Both apps
  and the page decide it the same way; shared scenarios check it.
- **Nothing changes in detection:** the detector's events carry `air_channel`, a lookup on a match already recognised.
- **Limits:** a helicopter low over the road uses the normal channels; the mark says aircraft, not who.
- The demos' third channel is an aircraft's, so the mark shows there too.

**Without a server.** Slot17 no longer needs a server, ours or anyone's: with Bluetooth, the app and the car
computer work on their own.

- **A pairing code instead of the server, for Bluetooth's key.** The app makes a code of 27 characters: 16 random
  bytes in Crockford's base32 and a check character, in groups of four. Both sides make the key from it, and it
  never goes over the air. It reaches the car computer in `slot17.txt` (`bluetooth_code=`, removed from the card
  once saved), at the setup's new question, or with `setup.sh car --bluetooth-code CODE`; or the setup makes one to
  type into the app. On the car computer, `bluetooth_config.py` takes `--code` (from standard input with `-`),
  `--new-code` and `--show-code`. A typing error fails the check character at least 31 times in 32. Examples in
  `shared/parity/ble-frames.json` are checked by the car computer and both apps.
- **The publisher runs without a server.** It feeds Bluetooth and the car computer's own screen, and was installed
  only with a server connection, so Bluetooth and the screen without one showed nothing. The setup installs it
  for any of the three, once.
- **Updates without a server** come straight from the newest GitHub release: the same signed files a server passes
  on, checked the same way before anything is installed.
- **The apps** (iPhone 1.10.0, Android 1.12.0): Settings, Bluetooth to the car computer, **Without a server**: make
  a pairing code, copy or share it, or type one in. With Bluetooth set up and no private link, the start card,
  the status line, the setup check, the Live Activity and the Pushover switch no longer ask for a link. On the
  iPhone a request with no server and no Bluetooth said "Sending…" for good; it now says why it can't go. The
  iPhone's Settings no longer says the server uses plain HTTP when there is no link or an https one.
- **The apps' own defaults are the server's,** which counts once there is no server: the chime from 35 dB (it was
  22) and the receiver warning after 240 quiet windows of 0.25 s, 60 s (it was 40, counted for the 1.5 s windows
  of before). The shared alert scenarios follow; the one for Quiet mode keeps 22 to test the raise it was written
  for.
- `setup.sh doctor` takes no server with Bluetooth on as fine.
- **What a server still adds:** the web page and watching from elsewhere, drive reports, the car computer's log
  every ten minutes, support packages, and the apps' notice of a new version.
- **A second review before release** found these, each checked and fixed with a test where one can run:
  - after **Make a new pairing code**, an app could stay on "a different car computer answered" with no way back
    without a server; with a code, Set up again now reconnects with it, and a new code asks first;
  - the setup run again made a new key at Enter, and cut off every phone set up before; it now keeps the key, also
    unattended;
  - **Share** sent `bluetooth_code=…`, which the app's own field refused; it shares the code alone, and all three
    take a line copied from `slot17.txt`, and on Android spaces that aren't plain ones;
  - the iPhone's Info.plist still said 1.9.0 (24); a test now keeps it with the version;
  - a pairing code on its own, or named, is removed from logs and support packages;
  - the image's first start no longer lists the hotspot password and the code on a command line;
  - without a server, the support card and the server's log list no longer show errors (the iPhone's was new in
    this release), the support card says where packages go instead, the iPhone's Live Activity ends after
    parking, and Android's connection card reads the car computer's report over Bluetooth;
  - the updater reads at most 64 KB for a release's description, and refuses a download that lands anywhere but
    https (a Wi-Fi's login page).
- **Found before release** by running the updater's own check on the release: the pairing-code test read
  `shared/`, which a signed update never brings, so every car computer would have refused 1.8.0; and a car
  computer installed from 1.7.x keeps that version's `shared/`, without pairing codes. The test now runs where
  `shared/` is as new as the code and skips elsewhere.
- **Not done, written down:** the phone setting the car computer's clock over Bluetooth. Without internet a
  Raspberry Pi keeps no time; detection works the same, but the times in its recordings are off (sightings keep
  the phone's). Setting the clock would need root for the publisher, which is a decision of its own.

**From the drive of 27 November.**
- **The car computer's own setup check works again where it never answered.** The apps' Pi screen (Check the
  car computer again) and support packages run the check through the publisher, which ran `deploy/doctor.py
  car --json`. Signed updates never replace `deploy/`, and a car computer set up before 1.3.1 kept a doctor
  without `--json`: each check stopped at once, over Bluetooth and through the server alike. The check is now
  `p0/doctor.py`, which updates bring (`deploy/doctor.py` starts it, for `setup.sh doctor`). Asked while the
  publisher's own 15-minute check runs, the app now gets that check's answer, not "the check is already
  running"; a check that gives no verdicts says why (its exit status and last line).
- **Bluetooth first.** The apps' meters and the iPhone's Live Activity take Bluetooth's data while it is at
  most 4 s old: it comes straight from the car computer, so the server's copy can only be later. The server's
  went first while it was under 8 s old, so a slow server route showed "Car data late" on the Live Activity
  with Bluetooth connected. The server's is used when Bluetooth is off or has stalled.

**The new receivers at their first drive.** The SDRplay and RTL-SDR code was checked against what the Airspy
taught in the car, by a second review with every finding reproduced first, and fixed where a first drive would
have failed:

- **Power-up:** the detector waits up to 30 s for the receiver to appear on USB (reading the USB list opens
  nothing), and for SDRplay's service to answer and list the RSP (up to 45 s). The detector's service starts after
  `sdrplay.service`, which carries the RSP's USB traffic and now runs at a higher priority than the detector.
  Until now the first answer counted, and the whole drive went without detection.
- **Two RTL sticks with one serial** (most leave the factory as 00000001) share one correction, the mean, when theirs
  are at most 3 ppm apart, and calibration saves one setting for both. Two good sticks measured at 0.4 and 0.6 ppm
  were saved as 0 and 1, and every start refused.
- **No phantom losses:** the pair's skips that only drop what one stick has in excess (its first milliseconds, a
  faster crystal's drift) no longer count as lost samples. A start skew on one stick and drift on the other were
  reported as dropped samples, which degraded the session and cut checking to one thread.
- **The RTL-SDR Blog V4L** (R828S tuner, the V4's successor), and a V4 on a librtlsdr older than 2.0.0, get RTL-SDR
  Blog's own driver built from source at a fixed commit (V1.4.0, checked after the download), which the detector
  loads from `/usr/local`. An older driver takes the V4L for an R820T and may hear nothing.
- **Overload:** an RTL stick's 8-bit clipping and the RSP's overload event now mark the window as saturating, which
  the 16-bit stream never could show for them.
- **The doctor** names a V4 or V4L without its driver, notes the Pi 5's shared 600 mA of USB current with an RTL
  pair, and a 4G stick on the receiver's USB controller.
- **Calibration:** the shipped `calibration.json` no longer holds our own Airspy's +4.09 ppm; a receiver runs at 0
  until it is measured.
- **A first start without internet:** the Pi image carries `librtlsdr0`, `rtl-sdr` and `file`, and package installs
  skip apt when everything is there.
- Smaller: an RSP held by another program says so; the check for other programs knows the RTL-SDR tools; the
  setup's calibration capture gets the plugdev group at once; the installer's note on sticks with one serial says
  when they share a correction.

**Tests:** each fix has one that fails without it. 366 detector tests, 24 setup steps (9 new for Bluetooth and the
screen without a server), 31 doctor, 80 publisher, 12 of 12 for the RTL installer in a sandbox on the Pi, 46 tests
of the Android app's core (pairing codes, the defaults, Bluetooth only); the iPhone's are built with the app.

## 1.7.2: the guides read as a newcomer, and three fixes they found (26 November 2026)

Every guide was read as someone setting Slot17 up for the first time, and checked against the code, by three
reviewers independently, then each finding was checked again before anything changed.

- **The setup no longer opens the receiver twice in one power-up.** It runs only with the detector stopped, so a
  re-run (an update, Bluetooth or the screen switched later) came after the detector had opened the receiver, and
  its default answers then calibrated or started it again: the second opening this project avoids, because an
  Airspy can stop responding. The setup now asks systemd whether the detector ran in this power-up (its last start
  time, or this boot's journal for a detector without autostart). If so it neither calibrates nor starts by default;
  an explicit `--calibrate` still works, with a warning. 4 new setup tests; each fails on the old script.
- **The web page takes the server's sound levels**, as the apps do: the chime from 35 dB and the urgent beep and
  call tone where `app-config.json` puts them, unless you set a level by hand in that browser. It chimed from its
  own 22 dB. The car computer's own screen has no server settings, so the page's own levels are now the ones
  `app-config.json` ships with (35 and 50 dB); a saved 22 that wasn't set by hand moves to 35 once.
- **The phone's status row** says "Car", on one line like its neighbours; it took two lines for "Car computer".
- **The guides:** the server key before the image; Imager's current screens and what to do when it offers no
  Customisation for the image; writing an NVMe SSD; `slot17.txt` is read only once (the first start's own note said
  otherwise); `--no-calibrate --no-start` when changing a setting later; SSH for a beginner; Sideloadly on Windows;
  the receivers of 1.7.0 in the FAQ; new keys on your own server; `sudo` for the server's own check; the car screen
  needs the server once; where the app sends your route; data roaming with the 4G stick; other bands aren't
  supported. New pictures of the web page and drive mode, and the build drawings with our 3 A charger.
- **A third read:** full paths (`~/Slot17/setup.sh`) for every setup command in the guides, and the detector stopped
  first where a setting changes later; `slot17.txt` says the first start stops without the SDRplay licence line,
  as it does; checking a session after a power cut starts from the drive list and doesn't claim that `final:
  false` proves a power cut; the 4G stick goes in the other blue port, on its own USB controller (`lsusb -t`);
  BUILD.md in the order you do it, software first; the RTL-SDR pair needs a splitter or two antennas; short
  explanations of ufw, ppm, SMA and dB; HTTPS on hosted servers in the iPhone guide; the FAQ's range answer.
- **A screen without a server:** the setup now says, when it sets up the car computer's screen without a display
  server connection, that the screen's data comes with that connection. 2 new setup tests.
- **Not changed, written down:** the image's first start waits for the user Imager makes, so an Imager that offers
  no Customisation for the file leaves the card waiting; the guides now say to use the manual steps then. A screen
  on a car computer with no display server at all still shows no data, because the part that feeds it comes with
  the server connection; the setup now says so.

## 1.7.1: the ready-made Raspberry Pi image again (26 November 2026)

1.7.0's software, with its Raspberry Pi image. 1.7.0's image was not built: inside the image, under ARM emulation
(about ten times slower than a Pi 5), three of 1.7.0's new checks failed. They send samples through the RSP1B and
RTL-SDR stand-ins at the real sample rate. Like five earlier checks, they are now left out there by name, and the Pi
runs them at its first start, before it opens the receiver. Detection and the apps are unchanged.

## 1.7.0: the cockpit web page, drive mode and the car computer's own screen; the SDRplay RSP1B and RSP1A, and a pair of RTL-SDRs (26 November 2026)

Detection is unchanged for the Airspy Mini, and so are the apps (iPhone app 1.9.0, Android app 1.11.0). Signed updates
bring the detector, the receiver code and the page for the car computer's own screen. The screen itself
(`setup.sh car --screen`) and a new receiver need the installer again, and so does a server of your own for the new web
page.

### The cockpit web page, drive mode and the car computer's own screen (25 and 26 November 2026)

- **The web page is now a cockpit with the app's five sections:** Live, Sightings, Car computer, Logs and Settings. Until now it was three meters and a settings sheet.
  - **Live:** the four status lights (server, car computer, detector, receiver), the meters with a STRONG mark, the last sound played, the I saw buttons, the matches recognised since the page opened, and the car computer at a glance.
  - **Car computer:** health, connection and Bluetooth, the setup check with where to start, software, and the actions the app has: save a recording, collect the log, a support package, the Pushover and Bluetooth switches, stop, and power off (two taps).
  - **Sightings and Logs:** the sightings made on this device with the car computer's answer, the car computer's logs and the support packages on the server.
  - The page's sound, timing and safety rules are unchanged, line for line; its 36 browser tests pass unchanged except where a control moved (switches instead of labelled buttons, stop under Car computer).
- **Drive mode:** one glance on a car mount. The strongest channel in very large figures, its bar, the other channels, and four large I saw buttons; red, with the urgent beep's line, during a strong burst. Landscape and portrait. Remembered on the device. **One bar or three:** the strongest channel's bar (the default), or the three strongest channels, each with its figure, its line and its own bar in its own colour; the button is at the foot of the left side.
- **Every screen size:** a sidebar on a computer, a tab bar on a phone, an icon rail on a short landscape screen (800 x 480, 1024 x 600), drive mode on any of them. Checked from 320 px wide to 1440 px.
- **The car computer's own screen** (`p0/screen.py`, `deploy/install-screen.sh`, `setup.sh car --screen`): the same page, full screen at every power-up, served by the car computer itself on 127.0.0.1. The publisher writes its whole state to a file in memory, so a match is on the screen within its 50 ms loop, with no server or internet. Requests from the screen are carried out like the app's, by id. It opens in drive mode at every power-up, whatever it was left on; one bar or three is kept on the car computer through power cuts. Chromium in kiosk mode, under cage on Raspberry Pi OS Lite or started with the desktop where there is one, at a low priority. [CAR-SCREEN.md](design/CAR-SCREEN.md).
- **Second pass, after the first look on the car computer (26 November 2026).** On its own screen the page looked like another app, and drive mode was out of proportion. Found by comparing the screen with the design files, not by the tests:
  - **The type.** The design uses Inter and Bricolage Grotesque; the car computer has neither and no internet, so Chromium fell back to DejaVu Sans. Both fonts are now inside the page (Latin, the weights it uses, 92 KB; SIL Open Font License, `display/fonts/`). Both pages' security policy allows `font-src data:` and nothing else new.
  - **Drawn to the design files' measurements:** the channel cards (name and STRONG on top, ten full-width bars, the strength, frequency, then chips for rising, a call and the rule), the header (the state as the title, the mute button with its words), the car computer's cards in columns that fill from the top (they left large holes with little data), and on a phone the newest channel large and the others as one line each.
  - **Drive mode is drawn at 844 x 390 and scaled as a whole**, so it keeps its proportions from a 7-inch screen to 1920 x 1080; standing up it stacks. With nothing to show it says why in words where the number goes; it showed a grey bar.
  - **Play again** on the last sound. **This drive** in the summary.
  - **The car computer's screen opens on Live** (or drive mode), not on whichever section a browser was left on.
  - **The screen's own message when the detector runs but no data reaches it** said the publisher was not running; an older publisher was running that did not feed the screen yet. It now says either may be the case, and the state is "no data" instead of "stopped".
  - Checked at 1920 x 1080, 1440 x 900, 1280 x 800, 1024 x 600, 800 x 480, 844 x 390 and 390 x 844, with a strong burst, a quiet channel and no data: no sideways scrolling, nothing of drive mode off screen, both fonts loaded, no script errors. 4 new browser tests (46).
- **Third pass, with the car computer's own data (26 November 2026):** with no channel heard, Live showed three dashed placeholder cards that read as "still loading"; one panel now says "No TETRA heard", or the detector's state and its reason. The icon rail and the tab bar cut "Car computer" to "Car compu…"; they say "Car". Drive mode showed an empty bar under its words; it is hidden.
- **Fourth pass, at the operator's request (26 November 2026):** the car computer's screen opens in drive mode at every start (it opened in the last mode); drive mode shows one bar or three. Drawing them found the alert line cut at its longest: "Urgent beep · 10 s ago" ended in "ag" in landscape, and standing up "Urgent beep · 2 s ag". The design's top line has only Mute; this one also has Cockpit. Where it must, the line now breaks after the dot, within the buttons' height. 4 new browser tests and one rewritten (53); each fails on the earlier page.
- **Tried and left out:** a separate Python program for the screen. It would be a fourth interface to keep in step with the apps, for a saving in memory (about 300 MB) the Pi 5 doesn't need.

### The SDRplay RSP1B and RSP1A, and a pair of RTL-SDRs (24 and 25 November 2026)

Nothing changes for an Airspy Mini: its code moved into `p0/receiver_airspy.py` without changing a call, and a test
replays 1.6.0's exact sequence of library calls. On our own car the new receiver layer has run its Airspy Mini since 26
November: ready within a minute of power-up, and no samples lost in four hours.
[RECEIVERS.md](design/RECEIVERS.md) describes all three receivers and the checks to run with each.

- **The receiver is chosen once**, by `setup.sh car` from the USB IDs (or `--receiver airspy|rsp1b|rsp1a|rtlsdr2`;
  `receiver=` in `slot17.txt` for a prepared card), and kept in `~/.config/slot17-receiver.json`. It is never
  guessed at a start. Only that receiver's code is loaded. The doctor, the status, the supervisor's messages and
  the boot message name the receiver; for the Airspy their words are unchanged.
- **SDRplay RSP1B and RSP1A**, through SDRplay's API 3.15 at 6 MSPS: zero IF, 5 MHz, fixed gain, AGC and bias-T
  off. `deploy/install-sdrplay.sh` downloads SDRplay's installer, checks its SHA-256 and runs it. It shows
  SDRplay's licence, which forbids passing the API on and allows it to send receiver details to SDRplay; the API
  runs a root service. Lost samples are found from the API's sample numbers, and overloads are counted.
- **A pair of RTL-SDRs**, at 381.25 and 383.75 MHz, joined into the 6 MSPS band by FFT (`p0/rtl_combine.py`),
  handing over at 382.5 MHz, between two channels. A realignment of the two sticks' clocks is counted, not a
  fault. Lost samples are found from the timing of the USB transfers, from 20 ms up. `calibrate.py` gives each
  stick its own ppm. `deploy/install-rtlsdr.sh` installs Debian's librtlsdr and keeps the DVB-T driver off the
  sticks.
- **Tests: 311** (235 before), plus checks against each receiver's own header files, its real library where it
  could be loaded without installing, and a stand-in library written in C. On the Pi 5, the RTL pair's joining
  costs 38 % of a core, and the whole detector on the pair 95 % with six busy channels.
- **Tried and left out:**
  - 2.4 MS/s per stick: six channels out of reach, and bursts beyond a stick's reach recognised on the wrong
    channels.
  - Longer FFT blocks: no cheaper (28 to 38 % of a core for every shape tried).
  - A table look-up for the sticks' bytes: five times the cost of arithmetic on the Pi, for the same values.
  - Reporting realignments as lost samples: that would have marked every long drive degraded.
- **Fixed after a second engineer's review** (24 November 2026). Each finding was reproduced or traced
  before fixing, and each fix has a test that fails without it. 322 detector tests (311 before them).
  - **The RTL join's block edges.**
    - **The fault:** the overlap was discarded at the start of each block only. The zero-phase weighting wraps
      round both ends, so the last 16 samples of every 2 ms block had an error larger than the signal.
    - **How it was measured:** against many tones off the FFT's bins, evaluated exactly.
    - **Now:** 0.5 ms is discarded at each end. The error is the same everywhere (−47 dB), at the same cost,
      and the stream is 0.5 ms behind the sticks.
    - **Why it was missed:** the earlier tests compared the stitcher with itself.
  - **The RTL pair's overflow:** when both sticks' waiting rooms overflowed, the two losses were added, twice
    the time. The larger total was reported next. That was wrong too (second round, below).
    `backlog_max_ms` shows one stick's reader running behind.
  - **Calibration's choice of captures:**
    - **The fault:** any pair capture among the files made the newest pair capture win, so an older pair
      capture overrode the Airspy just captured. A pair's captures also replaced another receiver's calibration.
    - **Now:** only captures made like this receiver is set up (kind; for the pair also its sticks' serials and
      ppm settings) are measured together. Setup measures exactly the capture it made.
    - **Writes:** calibration files are written whole and synced.
  - **Setup:**
    - The receiver choice is saved only after its driver is in.
    - A start asked for at first boot waits until the whole receiver chosen is plugged in.
  - **The installers:** the DVB-T blacklist check reads only the `*.conf` files modprobe reads. SDRplay's
    service must be enabled for power-up, not merely running.
  - **The doctor:** an unreadable receiver settings file is a problem, as it is to the detector, not a working
    Airspy.
  - **SDRplay:**
    - A batch the ring refused is counted whole (8 lost had been reported as 4).
    - Failed API calls are kept in the status.
    - After a failed Uninit, nothing is handed on from the closing thread.
    - A free receiver is preferred over one in use.
  - **The verifiers:**
    - A compiler other than zig checks only its own target.
    - A missing pycparser makes the check incomplete rather than passing.
    - Results are compared for signedness.
  - **Left as a limit, written down in RECEIVERS.md:** on the pair, a loss is marked where it is found, up to
    5 s after it happened. One stick queueing for over 5 s can't be told from a loss.
- **The review's second round** (the same session, 24 November 2026, evening). 344 detector tests, plus 94 in
  `scripts/`.
  - **A test the updater's copy couldn't load (F13):**
    - **The fault:** setup's order was tested in `tests/`, by reading `deploy/setup-car.sh` when the module
      loaded. The updater tests a release in a copy of `p0/` and `tests/` only, so that module failed to load
      there, and every release of this branch would have been rejected. The full checks on the PC and on the
      Pi both have `deploy/`, so neither saw it.
    - **Now:** those tests run setup's own steps in bash (`scripts/test_setup_steps.py`). The released code
      gains a test that every test module loads in the updater's copy.
  - **The updater's time:**
    - With that fixed, the copy took 138 s on the development PC, against the 70 s it has on the car computer.
    - The tests that run the whole detector on stand-in receivers, and the pair's calibration on synthetic
      captures, now run in the full checks only. The branch then costs about 1.23 times the released code.
    - It still needs measuring on the Pi before a release.
  - **One loss rule for the pair (F17):** the joined stream's loss is the smaller of what each stick has
    passed over: overwritten, skipped to realign, owed, and lost on USB. The larger of the two overflow
    totals had lost a later overflow of the other stick.
    - The same rule now reports the stretch a realignment there and back passes over. A reader late by
      15 ms for 7 s used to shift every later timestamp by 15 ms, unreported.
    - Checked against the test's own count of what was delivered and joined.
  - **The join's 0.5 ms delay** now dates the session's start (F15).
  - **SDRplay's end of session (F16):** a closing gate in both callbacks; a last batch that can't be handed
    on is counted; after a failed Uninit the receiver is kept alive to the end of the process; a second
    close does nothing.
  - **Calibration:** pair captures are grouped by their handover frequency too (F14).
  - **Smaller ones:**
    - The pair needs exactly two sticks for setup's check (three passed).
    - Receiver settings writes sync their folder.
    - A same-named file in an earlier modprobe folder hides a later one.
    - SDRplay's already-installed path needs the service enabled.
    - The verifiers compare a compiler's system as well as its processor.
    - The receiver capture's levels count the negative rail (as F27 on released code).

## 1.6.1: the Bluetooth key stays off the Bluetooth link, the second review's fixes, and tests on every change (25 November 2026)

Detection is unchanged, and so are the apps (iPhone app 1.9.0, Android app 1.11.0). Signed updates bring the
detector, the publisher and the updater's own fixes; the setup's and the image's fixes come with the installer or a
new image.

### Tests on every change

- **A Tests workflow** (`.github/workflows/tests.yml`) runs the detector's tests on the car computer's Python and
  libraries, the server's and publisher's on Python 3.10 (the display host's) and 3.13, the scripts' tests and the
  code checks. It runs on every push to `main` and every pull request in the public repository, where it costs
  nothing. Until now no workflow ran them.
- **A release waits for it.** The release's installer test passes whether the detector's own checks pass or not,
  since a detector without a receiver fails either way; now the release is published only after both.
- **A skipped test is no longer silent.** The offline checks list skipped tests by reason (`tests_skipped`), and
  note when the `cryptography` package is missing. Without it, all 27 of the updater's tests used to skip and the
  checks still said "pass". With `SLOT17_REQUIRE_CRYPTOGRAPHY=1`, as the Tests workflow and the release signing
  set it, a missing package fails instead. A car computer never sets it: without the package its updates are off,
  and its detector still starts.
- **Tools that act on a machine refuse arguments they don't know.** `deploy/modem_link.py`, which runs as root on
  the car computer, used to act whatever it was given, `--help` included. Now `--help` only prints its description
  and anything else is refused.
- **`SHA256SUMS` lists the apps too**, from this release on, as CONTRIBUTING.md says.

### Fixes from the second review of the released code (24 November 2026)

A second engineer reviewed the whole repository on 24 November 2026. These are its findings about code
that is already released (F18 to F30), each reproduced first and each fixed with a test that fails on 1.6.0.
The record of the review and of every check is kept with the project's own records.

- **Signed updates (`p0/update.py`):**
  - The signed checksums now stay with a waiting release. The files are checked against them again before they
    are tested, and as each one is installed. A file damaged on the card is fetched again; it isn't installed.
    Until now only the file names were kept after the download.
  - An install that can't be finished puts the old files back, and removes the files the release added. The
    old release is then whole again, and the new one is fetched again.
    - **After a power cut too** (the review's third round): a file the release had already added is no longer
      backed up on resume as if it were the old release's, so putting back removes it.
    - **A cut after the new install record** only finishes the cleanup at the next start. Before, it replaced
      everything again, and a failure there put the old files back under the new release's record.
    - **A backup folder lost in a power cut** (fourth round): new folders are now made durable in their parents.
      The journal keeps each original's checksum, and only a file that still holds it is backed up or put
      back. When an original can't be restored, the updater says so and keeps the journal for the next start,
      instead of reporting "put back" with new contents under the old release's number.
  - Backups are written through a temporary name. A power cut during a backup used to leave a short file that
    counted as the backup.
  - Every rename is made durable, the folder too, before the next step relies on it.
  - A release older than the installed software, going by `p0/version.py`, is refused. This also holds on a
    car computer with no record of a release yet (a fresh install from the tarball or the image). The number
    alone let an older signed release in there.
  - Checks that ran out of time, or couldn't run at all, are tried again at the next start, up to three starts.
    Until now a slow card rejected a good release for good.
  - A new test loads every test module in the copy the updater actually tests (`p0/`, `tests/` and the
    publisher only). The test of a broken release now also checks why it was rejected: a release can be
    rejected because a test module couldn't load at all, and that test would still have passed.
- **One opening of the receiver per power-up (`deploy/setup-car.sh`):** accepting both default answers used to
  calibrate (one start of the Airspy) and then start the detector (a second one), which the project's rules
  forbid for this board. Now a calibration leaves the start to the next power-up, even when `--start` was
  given. The test runs setup's own calibration and start steps in bash, with stand-ins, and counts the
  openings.
- **The image's first start (`deploy/image/`):**
  - The installer's sudo grant for everything used to stay on the card after a power cut during the setup. It
    now goes first thing at every first-start run, and a tmpfiles rule removes it early at every boot.
  - A failed removal of the key and hotspot password from `slot17.txt` was still reported as done. Now the
    file is read back, and the setup counts as finished only when no secret is left in it. That removal is
    tried again at the next start without running the setup again.
  - `slot17.txt` with old Mac line endings kept its secrets.
- **Clocks:**
  - The supervisor's READY check, the heartbeat's `ready` flag and a sighting's age (which decides whether it
    keeps its recording) now use the monotonic clock. Before, a UTC step between two readings could hold back
    READY or cost a fresh sighting its recording.
  - `antenna.py`, `drop_probe.py` and `stream.py` measure durations on the monotonic clock, as the project's rules
    require.
- **READY is sent again** when it couldn't be sent. Before, it counted as sent, and systemd stopped a working
  detector at its start limit (with `Restart=no`, for the rest of the drive).
- **Support packages:**
  - With a time window, only the recordings made in that window go in. Until now every recording went in.
  - Recordings are copied in paced pieces, like everything else in a package.
  - A window on a drive with no corrected start time (an interrupted first minute) can't be applied, so no
    recording goes in, and the manifest says why. Before, every recording did.
- **Capture metadata:** a capture clipped on the negative rail used to report no peak and no clipping. In
  int16, abs(-32768) is -32768 again; the samples are now widened first.
- **The Pi image workflow (CI):**
  - A run started by hand now builds the tag's own scripts and first-start files, not the branch it was started
    from.
  - The image records what it was made from: the Slot17 commit, the tarball and the base image with its
    SHA-256.
- **Not changed here:** the `SHA256SUMS` of 1.6.0 and earlier list the tarball and the installer only, not
  `Slot17.ipa` or `Slot17.apk`. Those published files stay as they are.

### The Bluetooth key stays off the Bluetooth link (24 November 2026)

Found in a code review (24 November 2026), and confirmed by running the publisher.

- **The fault in 1.6.0:**
  - When a phone set up Bluetooth, the car computer's answer, `key:` followed by the link key, also went into
    the answers it sends in its Bluetooth state, for 5 minutes.
  - That state is signed, not encrypted. SECURITY.md says so: a phone nearby can read it without pairing.
  - So a phone listening nearby during those 5 minutes could have taken the key, and with it signed the
    requests the link accepts: stop, power off, the Pi log, sightings and the Pushover switch.
  - 1.6.0's own notes say the key goes "only through the server". It did go there, but not only there.
  - The answer was also kept in `~/.cache/slot17-ops-seen.json`.
- **Now:**
  - A pairing answer goes only into the answers for the server, which hands it to the phone that asked. It
    leaves the Bluetooth state's answers, and nothing remembers it on disk.
  - A pairing asked again with the same id runs again, which gives the same key.
  - 1.6.0's file is cleaned when it is read: rows with a key are dropped, and the file is written again
    without them.
  - The apps need no change. Both read the key from the server's answer (and they also apply the Bluetooth
    state's answers, which is why the pairing answer is left out there rather than blanked).
- **A new key:** `python3 -B p0/bluetooth_config.py --new-key` replaces the key, keeping on/off and the name.
  - The link uses the new key once the publisher restarts: at the next power-up, or with
    `sudo systemctl restart tetra-display-publisher`. That restart doesn't touch the receiver.
  - Every phone then needs setting up again.
  - There was no way to replace the key before.
- **Tests:**
  - Two new ones in `display/test_app_backend.py`, both of which fail on 1.6.0:
    - the key is in neither the Bluetooth state nor the line handed to the link, decoded;
    - the file on disk holds no key, and an old one is cleaned.
  - One for `--new-key` in `tests/test_bluetooth.py`.
- **What to do after installing it:** if a phone was set up on 1.6.0 where strangers could have been in
  Bluetooth range, run `--new-key` and set the phone up again.

## 1.6.0, iPhone app 1.9.0 and Android app 1.11.0: everything over Bluetooth (23 November 2026)

The operator's first drive with 1.5.1, with an iPhone and a car computer that had no internet. The detector's recognition is unchanged. [BLUETOOTH.md](design/BLUETOOTH.md) describes the link.

- **What they saw:**
  - "Live over Bluetooth", with Pi and Detector red.
  - Actions that said they could not work.
  - "A phone is connected" for the car computer, and "Not set up on this phone" for the phone.
  - They expect Bluetooth to carry everything the internet carries.
- **Read from the car computer's journal and the display host's:**
  - **The detector stopped by itself after 80 s.** The car computer had undervoltage, and the Airspy dropped off USB at 60 s. With one stream attempt it stayed stopped, as designed.
  - **The publisher ended 30 s later, and Bluetooth with it.** After that the phone heard nothing, not even "stopped".
  - **Two set-ups pressed in the car waited on the server.** They only reached the car computer when it was home on a cable.
- **Causes in the apps, both of them:**
  1. The status chain read only the server.
  2. The actions checked the detector through the server only.
  3. "On the car computer" was the server's last report, however old.
  4. **iPhone: "Not set up" while frames came in.** Forgetting Slot17 under iOS Settings (the 1.5.1 instructions) removes the AccessorySetupKit accessory. The app set its accessory to nil but never cancelled its connection request, so iOS still connected.
  5. Setting up always asked the server for the key, even when the phone had it.
  6. **The link-lost tone listened only to the server.** In a car without internet it would have played while Bluetooth was live.
- **The link now carries everything** (frame kinds 5 and 6, control action 3; old apps ignore them):
  - **State:** every 2 s the whole state the server gets, raw DEFLATE in signed pieces, with the answers to operations. Measured on our car computer: 2669 bytes, 961 packed, about six frames.
  - **Operations from the phone:** sightings, recording requests, stop, power off, the Pushover switch, the setup check, the Pi log and support packages. Each is the same JSON as for the server, in signed control frames. The car computer carries an id out once, whichever route brings it, and remembers its answers across a restart (`~/.cache/slot17-ops-seen.json`).
  - **Fallback:** an operation with no word over Bluetooth within 8 s also goes through the server.
  - **The Pi log** comes straight to the phone over Bluetooth, at about 14 KB/s so a match never waits behind it. It shows under Logs, On server, and is kept on the phone.
  - **Still only through the server:** switching Bluetooth on, and the link key.
- **The car computer:**
  - **The publisher no longer ends with a detector that stopped by itself.** It reports "stopped" with the reason from the session's summary (for example `StreamStall`), so the phone can still read the Pi, get its log or power it off. `systemctl stop` still ends both.
  - **Its state over Bluetooth keeps its own 2 s rhythm,** so a server that hangs cannot hold it up.
  - **A stopped detector's reason** reaches the server as well.
- **The apps:**
  - **Lights, line and receiver warning** follow Bluetooth when the server has nothing fresh. The Pi is "Over Bluetooth", and a detector that stopped by itself is red: "Stopped by itself".
  - **The link-lost tone** counts Bluetooth too. It plays when the detector stopped by itself, not only when the link is lost.
  - **The Pi screen and its actions** work over Bluetooth. Only a sighting needs a running detector.
  - **Set up again needs no server** when the phone has the key: on the iPhone the picker, on Android the chooser. The server is asked only for a first key or a different car computer.
  - **iPhone:**
    - A removed accessory's connection is cancelled.
    - A connection without an accessory is dropped, so the app never shows data from a link it says is not set up.
    - The pairing hint says to tap Set up after forgetting Slot17 under iOS Settings.
  - **Old reports are labelled:** "On the car computer" says "As the car computer last reported, … ago" when it is the server's old report.
  - **A saved sighting stays saved,** even when the server's copy expires later.
- The link is tested with unit tests on all three sides, the car computer and both apps, against the same shared fixture.
- **Tests:**
  - Detector: 235 (10 new: pieces, files, operations, the link).
  - Publisher and server: 9 new.
  - Android core: 5 new; iPhone: 5 new (built on Codemagic).
  - `shared/parity/ble-frames.json` has messages and operations. Its compressed state is a constant, because zlib and zlib-ng compress the same input differently.

## 1.5.1, iPhone app 1.8.1 and Android app 1.10.1: Bluetooth without pairing, and storage that keeps up (23 November 2026)

Two problems from the field, one from the operator's iPhone and one from a user's SD card. The detector's recognition is unchanged.

- **Bluetooth asked to pair at every connection.** On the operator's iPhone a pairing code came up at every connection and after every restart of the app; without confirming it the app had no data from Bluetooth, and setting up said "Application is not in the foreground".
  - **Cause, on the car computer:** BlueZ acts as a GATT client towards a phone that connects. It found the iPhone's own services: Device Information and iOS 18's LE Audio media and call control, cached in `/var/lib/bluetooth`. They are protected, so BlueZ raised the link's security and the phone asked to pair. With no agent on the car computer the pairing was never kept (`bluetoothctl devices Paired` was empty).
  - **Fix:** the setup writes `[GATT] Client = false` into `/etc/bluetooth/main.conf`, with a dated copy, and restarts Bluetooth: Slot17 needs BlueZ only as a server. Signed updates cannot change system files, so the doctor and the app's Bluetooth card say when the setup is still needed. Applied on our car computer on 23 November.
  - **The apps:**
    - The iPhone picker waits until the app is on screen instead of failing.
    - "Set up again" with a car computer already chosen only refreshes the key.
    - Both apps connect again 4 s after a failed read, a missing service or refused notifications, instead of staying connected and silent.
    - Android took a failed read for a different car computer; it no longer does.
- **An SD card could not keep up with a busy band.** A user's drive had 42 candidates a second: 161 of 16,652 snippets were skipped, with 12.5 % iowait, and the detector reported itself degraded for it.
  - **Cause:** every recording (a candidate's snippet, each window's power table) cost two `fsync` calls, its file and its sidecar. ext4 commits its journal on each, which is slow on flash. `events.jsonl`, which the publisher reads for matches, was written by the same thread, so a match could wait behind a recording.
  - **Fix:** events have their own thread and never wait for a sync. Recordings go in batches: everything queued is written to `.tmp`, made durable with one `syncfs` on Linux (one `fsync` per file elsewhere), then renamed. The queue holds 4096 recordings instead of 256, within the same 256 MB.
  - The power-loss promise is unchanged: nothing is renamed before its data is on storage, and about one second is at risk.
  - **Measured** with `scripts/bench_recorder.py` (each sync made as slow as a card's, on a PC):

    | Sync time | Old recorder | New recorder |
    |---|---|---|
    | 15 ms | matches up to 89 ms late | matches at most 12 ms late |
    | 50 ms | 126 of 461 recordings skipped; matches up to 241 ms late | none skipped; matches at most 8 ms late |
    | 150 ms, at 80 candidates a second | 558 of 841 skipped | none skipped; matches at most 18 ms late |

  - **Real `syncfs`** tested on our car computer's ext4.
  - **Skipped recordings** no longer mark the detector degraded: detection, matches and events are untouched. They are still counted, and the doctor's Storage line says what the storage is (SD card, NVMe SSD, USB drive) and how many recordings it could not keep up with.
  - **Candidates** are no longer printed one line each to the system log, at dozens a second; matches still are, and every candidate is in `events.jsonl` (`--log-candidates` brings the lines back).
  - **Sources:**
    - Raspberry Pi Ltd, *Making a more resilient file system* (2026): write to a temporary file, `fsync`, rename; fewer and larger writes on flash.
    - The ext4 and JBD2 notes behind it: a journal commit on every `fsync`; batching small syncs.
- **Tests:**
  - Detector: 225 (10 new: 7 in `tests/test_recorder.py`, 3 for the BlueZ setting).
  - Doctor: 2 new; publisher and server: 1.
  - Android and iPhone: the new state field.

## 1.5.0, iPhone app 1.8.0 and Android app 1.10.0: support packages from the app (22 November 2026)

The support package of 1.4.0 (`setup.sh logs`) can now be made from the app, shared from the phone, and sent to the Slot17 team. The detector's recognition is unchanged. [SUPPORT.md](operations/SUPPORT.md) describes it.

- **Why:** someone whose car computer misbehaves, far away, should not need SSH and `scp` to give us what we need. Asked for when a user's drives had to be reviewed.
- **The app's Support package card** on the Pi screen: Quick, One drive or Everything; for a drive, a list of the newest 12 with their corrected start, length, matches and faults, and optionally only minutes A to B; recordings with Everything on request. **Include this phone's log** is on; **Include drive data with places** is off and asks first.
- **The car computer** makes the package with `p0/support.py` in its own process at the lowest priority (`nice 19`, at most an hour), then uploads it to the display server in pieces of 768 KB. The server answers with what it has, so a lost piece is sent again from there, and the whole is checked against its SHA-256 before it is kept. The push says how far it is, and the app shows it.
- **The server** keeps the newest three packages (150 MB at most, 120 MB each), adds the phone's newest log and, only when asked, its drive data, and lets the app list, download, delete and send them. A request for a package may take two hours to answer instead of three minutes; found while checking the README.
- **Share** downloads the package to the phone and opens the share sheet. The web page's settings list the packages with a Download link.
- **Send to team:** the server sends it (at most 50 MB) to the Slot17 team's inbox at support.slot17.cloud, only with the person's consent, and gets back a code to tell us and a token it keeps. **Take back** and **Delete** remove it there too. The inbox takes only zips made by `support.py`, at most 25 a day per sender and 300 in all, can't be read from the internet and deletes each package after 30 days. The privacy page on slot17.cloud says this in all eight languages.
- **Also:** the README and SECURITY.md said the car computer accepts no incoming connections and listed fewer requests than it knows; both now describe Bluetooth, every request and the support packages, and that a hosted server uses HTTPS. The README's doubled sentence under Updates by themselves is gone.
- **Tests:**
  - Server and publisher: 8 new (a package from the app's request to its download, pieces resumed, a wrong checksum, the limit of three, the phone's files, places only when asked, consent, take back, who may ask, the longer answer time).
  - The inbox: 7, against a real server on a free port.
  - Android core: 3 new; iPhone: the same 3.

## 1.4.0, iPhone app 1.7.0 and Android app 1.9.0: Bluetooth to the app (22 November 2026)

Alerts and the detector's state now also go straight from the car computer to the apps over Bluetooth Low Energy, besides the display server: faster, and they keep coming where there is no internet. The detector's recognition is unchanged. [BLUETOOTH.md](design/BLUETOOTH.md) describes it.

- **Why:** pushes to the server took 0.18 to 0.28 s in a typical minute, 2.8 s or more in 1 minute of 10 and up to 6.7 s; with the 4G stick out of service nothing reached the phone for minutes (3.5 at the Elten border, 8 on the first drive with the stick).
- **Measured before building**, a PC against our car computer, at −54 to −65 dBm:
  - Found in 0.20 s, connected in 0.92 s, MTU 517.
  - 0 of 161 frames lost; 180-byte frames arrived whole.
  - Round trip median 79 ms. Advertising again 0.05 s after a disconnect.
  - At −84 to −90 dBm (another room) the PC saw the car computer but could not connect.
- **The real code on the car computer**, from a scratch folder, checked from the PC with the real decoder:
  - 82 frames in 35 s, none refused for its signature or as a replay, every match key right.
  - Renamed and switched off from the settings while running.
  - The detector's drop counter stayed at its start-up value.
- **Car computer.**
  - `p0/bluetooth_frames.py` (signed frames), `bluetooth_config.py` (the switch, the name and the key), `bluetooth_bluez.py` (BlueZ over D-Bus) and `bluetooth_link.py` (the link's own process).
  - The publisher runs that process while Bluetooth is on, feeds it through a pipe that never blocks, and starts it again ever more slowly if it ends. No new packages: `python3-dbus` and `python3-gi` come with Raspberry Pi OS and Debian 13, and BlueZ lets the normal user register.
  - BlueZ takes a new adapter name a moment after the call returns; `adapter --name` now waits for it (found on the car computer).
- **Pushes on their own thread** (`Pusher`). A server that doesn't answer could take one push several seconds (2.5 s for each network the publisher tries), and the publisher read no new matches meanwhile. Harmless before, but it would have held up Bluetooth in exactly the outages it is for. Now the main loop keeps reading and feeding Bluetooth; a push that comes due meanwhile goes out the moment the stuck one is back; power off and stop still wait for theirs. Found when asked whether the retries slow anything down.
- **Setup.** `setup.sh car` asks "Send alerts over Bluetooth too?", yes by default, and for the name, `Slot17` by default. `--bluetooth`, `--no-bluetooth`, `--bluetooth-name`; `bluetooth=` and `bluetooth_name=` in the image's `slot17.txt`. Skipped without an adapter or a display server. The doctor has a Bluetooth line.
- **The app's switches**, through the server like the Pushover switch: Bluetooth on the car computer, Rename, and the pairing request that gives a linked app the key. The key never travels over Bluetooth or in a state; a state names it by `key_id`.
- **Off and Rename over Bluetooth too**, with the phone connected: a signed control frame written to the car computer, which answers with a reply frame. It names a frame the car computer sent in its last 300, and each works once, so a recorded command cannot be played back. Switching on still goes through the server, because a link that is off hears nothing.
- **One match, one sound.** Both apps remember matches by an 8-byte key, the start of SHA-256 of the match id, which the car computer also sends. A match that comes both ways plays once, and an alert first heard over Bluetooth takes the server's id when it arrives. A match over Bluetooth carries the same fields as through the server.
- **iPhone (iOS 18):** AccessorySetupKit and Core Bluetooth with state restoration; from iOS 26 that is what lets iOS relaunch the app for Bluetooth (Apple TN3115). **Android:** companion device pairing, `autoConnect` GATT, the `connectedDevice` service type.
- **Left out, for now:** Bluetooth without a server for the first set-up, other controls over Bluetooth (stop, power off, sightings), Android starting the app when the car computer appears.
- **A support package**, `bash setup.sh logs` (`p0/support.py`, [SUPPORT.md](operations/SUPPORT.md)): one zip for someone who helps, starting with a plain `REPORT.txt` (the setup check, then per drive its corrected start, length, matches, faults, samples dropped after the start, interference). Three choices:
  - **Quick check:** under 1 MB.
  - **One drive:** without the per-candidate lines, optionally only minutes A to B after its start.
  - **Everything from a drive:** recordings on request.

  Keys, tokens and passwords never go in. It runs at the lowest priority in small steps, and records the dropped samples before and after. The app card and sending it to the team come in the next release.
- **Tests:**
  - Detector: 215 (40 new, `tests/test_bluetooth.py` and `tests/test_support.py`).
  - Server and publisher: 22 new.
  - Setup: 4 new in `scripts/test_doctor.py`, 2 in `scripts/test_bluetooth_parity.py`.
  - Android core: 11 new, run here with the real Kotlin compiler.
  - iPhone: 11 new, run in the cloud build.

## Unreleased: where to buy, and the car charger advice (19 November 2026)

Documents and website only; the software is unchanged.

- **Where to buy** (`slot17.cloud/parts/`, in all 8 languages, in the menu and the footer): a page of the site itself, in its own look. It shows **one country**: the one this browser's time zone or language points to (worked out in the browser; nothing is sent anywhere for it), or the one chosen, which is kept and goes in the address (`#de`). Per part (Raspberry Pi 5, Airspy Mini, antenna, car charger, case, SSD, optional 4G stick) the shops for that country with **price**, stock, delivery time, where they send from, and which are an approved Raspberry Pi reseller, an official Airspy dealer or what we use. The cheapest priced offer from the country itself is ticked first; tick another and the **total** follows. Parts without a price there, and prices in another currency, are named and left out of the total. Outside the EU (United Kingdom, Norway) it warns about import VAT and customs. Prices and links are a snapshot of 19 November 2026 (`website/src/parts/data.ts`, from a web check of each product page; we could not open the shops' pages ourselves). No affiliate links. The first version of that evening, a separate `parts.html` in plain HTML listing every country at once without prices, forwards to the new address.
- **Car charger advice corrected.** The documents said a car charger must give 5 V at 5 A. Our own car runs on a UGREEN Nexode 60 W (EC602), which gives 3 A at 5 V, and showed no undervoltage once during the drive of 19 November (`throttled=0x0` in all 13 uploads). The README, BUILD.md, the FAQ and the website now name that charger, explain that bigger car chargers don't give the Pi more (their extra watts are at 9 to 20 V), and give the fix for a setup that does draw more: a 12 V to 5 V 5 A converter with `PSU_MAX_CURRENT=5000`. The README's troubleshooting row now says how to read `vcgencmd get_throttled`, the temperature and the Pi 5's input voltage.

## 1.3.1, iPhone app 1.6.2 and Android app 1.8.0 (19 November 2026)

The detector's recognition is unchanged. This release is about getting started without knowing Linux.

- **A ready-made image for the Raspberry Pi** (`slot17-VERSION-raspios-lite-arm64.img.xz` on each release, built by `.github/workflows/image.yml`): Raspberry Pi OS Lite (64-bit, checked against its published SHA-256) with Slot17's packages and this release on it, SSH on. On the first start `slot17-firstboot.service` waits for the user Raspberry Pi Imager creates, reads `slot17.txt` from the boot partition (server address, car computer key, hotspot; Windows line endings and the like are fine), runs the normal installer with the release already on the card, then removes the key and the hotspot password from the card and stops running. Everything it prints also goes to `slot17-setup.log` on the card. Before the image is packed, Slot17's own offline checks run inside it under ARM emulation.
- **The phone's hotspot in the setup.** `setup.sh car` asks for it and saves it as a NetworkManager Wi-Fi network (`deploy/hotspot.sh`): the password comes on standard input, never on a command line, into a file only root can read. `--hotspot NAME`, with the password from `SLOT17_HOTSPOT_PASSWORD`, for scripted installs. 4 tests.
- **Updates by themselves for everyone.** Each release now carries a car computer update signed with the Slot17 team's key (`audit/publish_release.py --public`, on the team's computer; without the field recordings). Servers set up from now on copy it from GitHub into their `release/` folder (`relay_update`: only that release's own assets, size and SHA-256 checked, swapped in whole; the server holds no key), hosted servers get it directly, and `setup.sh car` offers to trust the team's public key (`deploy/slot17-release-key.pub`, on by default; `--no-updates`). The car computer installs only what that key signed, after testing it. The setup now installs `python3-cryptography`, which checking the signature needs. 5 server tests.
- **One line for the car computer from Discord.** `/server create` shows the whole car computer setup as one line to paste, with the address and key filled in.
- **The setup check in the apps.** The Pi screen starts with **Setup check**: every link from the phone to the receiver (private link, server, car computer, detector, receiver, sound, and on Android notifications and running in the background), with what to do about each problem and the first one to fix on top. Below it the car computer's own `setup.sh doctor` verdicts: the publisher runs `doctor --json` 90 s after it starts, every 15 minutes and when the app asks (**Check the car computer again**, a new operation `doctor`); they go out with a push only when new and every 5 minutes, and the server keeps the last ones between pushes. 7 server and publisher tests, 1 doctor test, 5 Android and 5 iPhone tests.
- **Android updates itself.** Settings, About: **Download and install** fetches `Slot17.apk` from the release and hands it to Android's installer, which asks to confirm; Android accepts it only if it is signed with the same key as the installed app. The update notice now compares with the Android app's own version (`android` in `versions.json`, which the server passes on); before, it compared with the iPhone app's.
- **Docs:** [BUILD.md](BUILD.md), from the parts to the first drive, with spots for photos; the README's step 1 starts with the image; the FAQ says so.

## Android app 1.8.0 (19 November 2026)

- **Urgent beeps on the Android Auto screen.** Android Auto has no place for a status like CarPlay's Live Activity: an app with its own car screen (Android for Cars App Library) must come from Google Play, and Android Auto's "unknown sources" option does not cover such apps (developer.android.com/training/cars/testing). It does cover messaging notifications, so an urgent beep is now a message from "Slot17" (MessagingStyle, `developer.android.com/training/cars/messaging`) that Android Auto shows and reads out: "Strong burst on L154, 55 dB". At most one every 30 s, and only while Android Auto is connected (the state `androidx.car.app`'s CarConnection reads), so the phone itself never gets them. Chimes stay sound only.
- **Mark what you saw by voice.** Android Auto requires a reply action on messages; a reply here is a sighting: police, ambulance, fire, nothing or other, in English, Dutch or German, whole words only. The app answers "Marked: Police", or that it didn't understand. The reply's words are not logged.
- On by default; **Settings > Android Auto** switches it off. Needs "Unknown sources" in Android Auto's developer settings, since the app isn't from Google Play.

## 1.3.0 and Android app 1.7.0 (19 November 2026)

The detector, the server and the iPhone app are unchanged; only the version number of the car computer software moves, so it matches the release.

- **Android app 1.7.0.** The functions of the iPhone app, built the Android way (Kotlin, Jetpack Compose, Material 3): the live meters and sounds, the Pi screen with its controls, sightings, logs, settings, update and fault notices. With the screen off a foreground service keeps the link and plays the sounds, with an ongoing notification (Live Updates on Android 16); a home screen widget and two Quick Settings tiles take the place of the Lock Screen widgets and Control Center controls. The rules that decide sounds, link timing and status words are a port of `ios/Slot17/Core` without Android in them (`android/core`), tested against the same cases as the iPhone app (`shared/parity`: 20 alert scenarios and a server message). Signed with our own key. Built and tested on Codemagic; every screen is drawn as a picture in the build. *Not yet done:* a drive with a real Android phone, and running `shared/parity` in the iPhone tests too.
- **Hosted display servers.** `/server create` in the Discord makes a server for you on `name.slot17.cloud`: its own system user, folder (closed to others), keys and port on 127.0.0.1, behind Cloudflare with HTTPS; `/server info` shows whether it runs, when the car computer last sent something and what is stored; `/server new-keys` and `/server delete` do what they say, and a deleted address is never reused. Running your own server stays as it was.
- **The car computer's setup accepts a hosted address**: `name.slot17.cloud` becomes `https://name.slot17.cloud` on the normal port, where an address of your own still gets `http://` and port 5732.
- *Known limit:* the update notice compares the app with the iPhone app's version in `versions.json`, so the Android app does not yet hear about a newer Android app.

## App 1.6.1 (18 November 2026)

- **Update notices.** The display server asks GitHub every 6 hours for the newest release (`releases/latest`, then `versions.json` at that tag, which states the software and app versions; a test keeps it equal to `VERSION` and the app's version). It opens only GitHub's own https addresses, sends nothing about the server or car, keeps the last good answer when a check fails, and can be turned off (`"release_check": false`) or pointed at a fork (`"release_repo"`). The app shows a newer app in Settings > About with a link to the release, newer car computer software on the Pi screen, and one notification per new version where fault notifications are already allowed (it never asks for permission just for this). The web page says it in its footer. While the repository is private GitHub answers 404, and nothing is shown. 6 server tests, 4 app tests.
- **Buttons answer again.** On the operator's iPhone the buttons of app 1.6.0 did nothing when tapped (first seen on *See how it looks*). 1.6.0 put Liquid Glass on each button as interactive glass; that glass either took the touch itself or, replacing the solid background, left only the icon and words tappable. Our simulator test tapped the exact centre of each button, where the words are, and passed. The glass is now only a picture behind the button that never takes a touch, and the whole rounded shape is the tap area. A new UI test taps buttons near their edge, as a finger lands: I SAW, mute, and two Settings buttons that open sheets. Which of the two causes it was has not been told apart; the change removes both.

## 1.2.9 and app 1.6.0 (18 November 2026)

Detector tests: 175 (4 new, `tests/test_notify_switch.py`). Server and page tests: 173 (9 new); the iPhone app's own tests gain 7, run in the cloud. Setup tests: 10 new (`scripts/test_doctor.py`). The detector's recognition is exactly that of 1.2.7.

- **Pushover can be switched off and on from the app.** The car computer keeps the setting in `~/.config/slot17-notify.json`; anything but `{"pushover": false}` means on, so a missing or damaged file never silences it. Off stops every Pushover message, from the detector and from the display publisher. The switch is a new operation, `notify`, which the server hands only to a car computer that lists it among its features, so an older one is never sent something it cannot do; a switch made while the car is off waits on the server up to a day. The tests point the switch at an empty temporary folder, so a real "off" on the car computer cannot make them fail there.
- **The app can show the faults itself** (Settings, Fault messages): detector degraded with its reason, receiver hears nothing, detector stopped (not when stopped from the app), and once when all is well again. One notification per fault per episode and at most one a minute, as Pushover does. *Limit:* only while iOS keeps the app running, as it does with sound armed. A closed app sends nothing, which Pushover does not suffer from, so the screen says to switch the app's notifications on before switching Pushover off.
- **Each match says which rule recognised it** (standard, weak or coherent), on the app's Logs screen, and the Pi screen shows the car computer's software version (`p0/version.py`, kept equal to `VERSION` by a test). A rule says how the training word was found, not how close or who.
- **`bash setup.sh doctor`**: one plain verdict per part (receiver on USB, service, detector heartbeat, network, clock, display server, power, storage, calibration, Pushover, updates), the first problem usually being the cause of the rest. It only looks: it never opens the receiver or touches a service, and it reads the heartbeat twice rather than trusting a clock this computer does not have. `setup.sh doctor server` checks the server.
- **The server setup prints the private link as a QR code** (`qrencode`).
- **The web page installs as a home-screen app**: a manifest and icons, so it opens full screen with its own icon. A home-screen app on iPhone keeps its own cookies, so it started on "open the private link"; that page now takes the pasted link. *Not done:* an offline page shell and web push, because browsers allow service workers only over HTTPS and this server is plain HTTP by choice.
- **App 1.6.0:** Liquid Glass on buttons when built with the iOS 26 SDK and running on iOS 26 (the meters, cards and tab bar stay solid, for reading at a glance in a car; older iOS and older Xcode get the previous look); Control Center controls and Lock Screen widgets for I SAW; VoiceOver reads the meters in words; the screens are split into one file each (a pure move).
- **For people and AI assistants:** `AGENTS.md` (the hard rules and commands), `docs/SETUP-WITH-AI.md` (a prompt that walks someone through the README step by step), and issue templates that ask for the doctor's output.
- **Corrections:** `ios/README.md` said Signulous was untried and Sideloadly in use; it is the other way round since app 1.5.1. The README and SECURITY said the phone can send two commands; it can send five, none of which can start the receiver.
- **Checked and left as it was:** the Live Activity already sends state changes at once and other changes at most every 10 s, so no update-budget change was needed. `AppModel.swift` was not split: its parts share about 60 private properties, which a split would expose to the whole app.

## 1.2.8 (18 November 2026)

Detector tests: 171 (4 new, `tests/test_preflight_start.py`). App and server unchanged. The detector's recognition is exactly that of 1.2.7.

- **The detector is ready about 30 seconds sooner after power-up.** Every start ran the whole test suite before the receiver opened: 32 to 34 s on the car computer, ready 44 s after power, and 76 s after an update, when the suite ran twice. The checks re-tested files that had already passed. `preflight.py --tests-if-changed` now runs the full suite only when a SHA-256 fingerprint of everything the tests depend on (all of `p0/` and `tests/`, the Python, NumPy and SciPy versions and the machine) differs from the last full pass, and in any case every 20th start (counted in starts: the car computer has no clock to trust at boot). Otherwise it runs 8 representative tests in about 3 s, among them the exact replay of saved field decisions; the configuration checks still run every time. A tested update copy records its fingerprint, so the first start after an update is quick too. `--tests` still always runs the full suite.
- **To use it, the service file changes** (`deploy/tetra-detector.service`: `--tests-if-changed` instead of `--tests`). Signed updates never replace service files, so an existing car computer keeps running the full suite at every start until the new service file is installed, which must happen only after 1.2.8 is installed (the old `preflight.py` does not know the option). Running the installer again does both.
- **Tried and left out (not released):** a second way in for control bursts at a coherent score of 0.82 when their three tail symbols fit (ETSI Table 19). On field data it added 11 matches (about 1 %) with no false one, but the final validation accepted 1 of 12,000 generated TETRA-shaped bursts without the word: such bursts keep real tails, so only the lower limit protected. Not worth it.

## 1.2.7 (18 November 2026)

Detector tests: 167 (7 new, `tests/test_coherent.py`). App and server unchanged.

- **A third recognition rule, `coherent`, finds weaker bursts.** The standard and weak rules test the training word on differential symbols (each symbol times the previous one), which multiplies two noisy samples and costs about 2 dB at low SNR. The new rule correlates the matched-filter symbols with the word's own symbols over a grid of carrier offsets (±1.5 kHz in 150 Hz steps), as the sync search of the Osmocom GMR/TETRA receivers does. It only adds: a burst the existing rules accept keeps their decision and rule. Normal bursts must still fit their tail symbols.
  - *Measured:* generated control bursts at 6 dB recognised 112 of 150 (36 before), at 7 dB 144 (95); normal bursts at 6 dB 50 (35), at 7 dB 128 (100). On 142,219 field snippets of three drives: 1,061 matches against 910, the existing rules' 910 unchanged.
  - *Limits chosen on two drives, checked on the third:* 0.899 for the control-burst word, 0.88 for the normal-burst words: the highest control that could otherwise pass was 0.869 and 0.753, plus 0.03, and at least the standard rule's limits. The held-out drive: 36 more matches, 0 false.
  - *False matches:* 0 in 338,438 examinations: 284,438 field controls (all snippets time-reversed, and conjugated control bursts) and 54,000 generated signals of seven kinds (TETRA modulation without the word, noise, tones, plain QPSK, DMR-like 4FSK, 2FSK, LTE-like noise bursts). The 151 added field matches look like real radios as often as the weak-rule matches do: frequency within 300 Hz of the drive's typical value 89 % (weak rules 96 %, chance 20 %), right length 95 % (98 %), another match on the same channel within two minutes 91 % (91 %). Details: [FALSE-MATCHES.md](design/FALSE-MATCHES.md).
  - *Found on the way:* normal training sequence 2 is the conjugate of sequence 1, so a conjugated normal burst is a real normal burst. The control method of 12 November (reversed and conjugated snippets) tested the normal-burst tail check, not its word, with conjugated controls; the code was never affected, because the tail check refused them all.
  - *Tried and left out:* testing both kinds of word when the envelope length is ambiguous (7 to 11 ms). At 6 dB 57 of 150 weak normal bursts measure under 9 ms, but none of them is recognised either way: their tail symbols are lost too.
- A candidate check takes 2.5 ms on a PC, against 10.5 ms in 1.2.5.

## 1.2.6 (18 November 2026)

Detector tests: 160 (8 new, `tests/test_reach.py`). App and server unchanged. From a signal and software audit of 17 November (in the private archive, `audit/signal-audit-20261117/`).

- **Cutting a channel out of the band is twice as fast.** A candidate check took 10.5 ms on a PC, and 6.2 ms of that was `examine.tune`: an oscillator evaluated at every one of 6 million samples a second, then a 1,601-tap filter designed afresh on each call. The recogniser itself took 0.3 ms. `tune` now shifts the frequency through the taps of a 31-tap first stage that also divides the rate by 8, and runs the same final filter as before at 750 kHz. Same samples to within -43 dB; identical decisions on 785 real checks and on 240 bursts injected into real car recordings (204 recognised by both, 0 differences); 2.2 times faster per check. Other sample rates keep the old path (`tune_direct`). More of each window's time is left for candidates that today go unchecked (11 to 36 % on recent drives).
- **The recogniser tries 8 symbol timings instead of 4.** With a quarter-symbol grid, even a perfect generated burst came out with a vector error of 0.14; a 12 dB burst lost 1 dB at the median and 4.6 dB in the worst tenth. On generated bursts at 7 dB, 46 and 52 of 80 are now recognised (control and normal bursts), against 35 and 45. On 142,219 saved field snippets from three drives: 859 matches against 844, none lost, and **0 false matches in 284,438 reversed or conjugated control examinations with either grid**. The rules and limits are unchanged. The recogniser's own time per burst roughly doubles (0.9 to 1.7 ms on a PC), paid for by the item above.
- **All 200 channels are examined.** Channels 0-2 and 196-199 (380.0125-380.0625 and 384.9125-384.9875 MHz) fell outside the 4.8 MHz used. Measured on our receiver, its noise floor stays within about 2 dB to ±2.45 MHz and falls 1 to 2.7 dB by ±2.5 MHz (a review gives the Airspy Mini 5 MHz alias-free; the maker's page states no figure), and in the car those channels sat 0.2 to 3.4 dB below the middle, like the outer channels already used. Their candidates and matches carry `band_edge: true`, because a strong signal just outside 380-385 MHz could fold onto them; no real TETRA match there has been seen yet.
- **Corrections:** `examine.py` gave a control burst 111 symbols (the standard's Table 7 says 103; 1,128 field bursts measured 103.9); TETRA-SIGNALS.md said no normal burst had ever been recognised (281 of 1,409 recent matches are) and gave 615 masts (a suppliers' note to parliament, March 2025: 620).

## 1.2.5 (17 November 2026)

Detector tests: 152 (9 new, `tests/test_carrier.py`). Server: the drive report names start-up losses. App unchanged; its position log is now taken every 2 s instead of every 10 s, a server setting (`track_every_s`).

- **Samples lost in the stream's first minute no longer mark the drive degraded or cut checking to one thread.** On 17 November two power-ups showed "degraded" and were restarted: each had lost 0.1 s once or a few times, 0.3 to 19 s after the stream opened, while the 4G stick on the receiver's USB controller was starting; the restart that followed lost 0.1 s too, 16 s in. Every loss since the stick arrived (14 November) came in the first 25 s but one (105 s). The degraded mark lasted the whole session, and the five minutes on one thread left 36 % of candidates unchecked against 11 % on the next drive. Such losses are now counted as `startup_dropped` (heartbeat) and `startup_dropped_samples` (summary), shown by `status.py` and the drive report, and are no fault. A loss after the first minute is a fault exactly as before. `SLOT17_STARTUP_GRACE_S` sets the time (default 60, at most 600, 0 for the old behaviour).
- *What it does not do:* stop the loss. Plugging the stick into the other USB controller should; see [MOBILE-MODEM.md](operations/MOBILE-MODEM.md). A restart does not help and reopens the receiver.
- **Each match records its carrier offset measured over the whole burst**, `matched_burst.carrier_hz`, with `carrier_noise_hz` (the first half's figure minus the second half's, divided by four). The older `residual_offset_hz` uses the training pattern only (11 to 15 symbols).
  - *Measured:* on generated bursts with a known offset, from 15 dB up the error is 0.3 Hz for normal and 1.2 to 1.7 Hz for control bursts, against 16 to 49 Hz for `residual_offset_hz`; at 10 to 12 dB it is 7 to 41 Hz with occasional outliers. Replaying 1,409 saved field matches of 8 to 17 November: all accepted again with the same training pattern, so no decision changes; 0.2 ms per burst on a PC.
  - *Why record it:* it is what any study of Doppler or of telling radios apart needs. Such a study on those 1,409 matches found nothing yet: our receiver's frequency drifts by 37 to 124 Hz over a drive, more than the Doppler of a 100 km/h pass (at most ±35 Hz), and once that drift and a straight drift in time are allowed for, no pass fitted a transmitter standing still better than chance. [TETRA-SIGNALS.md](design/TETRA-SIGNALS.md) §7 has the details.
- **Documents corrected:** the README said the training pattern is at the start of a burst (it is in the middle), counted 140 tests and said Signulous was untried; [TETRA-SIGNALS.md](design/TETRA-SIGNALS.md) §7 blamed Doppler's failure partly on a ±40 Hz precision that came from the estimator; [FIELD-TEST.md](operations/FIELD-TEST.md) and [APP-OVERVIEW.md](design/APP-OVERVIEW.md) still gave 0.5 s windows; [MOBILE-MODEM.md](operations/MOBILE-MODEM.md) still called the stick's interference unmeasured.

## 1.2.4 (15 November 2026)

Detector tests: 143.

- **The interference catch-up of 1.2.2 is removed, with its counters of 1.2.3.** Candidates flagged as one broadband burst of interference are again checked last and only within their window's own time, as in 1.2.1. `--impulse-catchup`, `SLOT17_IMPULSE_CATCHUP_S`, `catchup_checks`, `catchup_matches`, `catchup_seconds`, `max_backlog_s` and `found_in_catchup` no longer exist.
- *Why:* the ten interference windows saved on 15 November, replayed with every candidate checked and no time limit, recognised nothing the live budget had missed, and the 34 dB burst that prompted the change failed the check too. The catch-up's cost was certain: matches up to 2 s late after interference, which comes in 7 % of windows while driving. It never ran on a drive.
- **Kept from 1.2.2:** a channel recognised in the last minute is checked first, interference or not.
- **What to do about the interference instead:** it is an LTE transmitter close to the receiver. Move a 4G stick away from the receiver on a USB lead; see [MOBILE-MODEM.md](operations/MOBILE-MODEM.md).

## 1.2.3 (15 November 2026, superseded by 1.2.4 before the car computer installed it)

Detector tests: 149. Server: the drive report shows the catch-up.

- **Whether the interference catch-up of 1.2.2 is worth its delay is now measured.** `catchup_matches` counts candidates recognised as TETRA only because of the catch-up; such an event carries `found_in_catchup: true`. Beside it: `catchup_checks`, `catchup_seconds` (time spent past windows' own budgets) and `max_backlog_s` (the furthest analysis was behind the receiver, the delay a match could have had). In the heartbeat, `summary.json`, `status.py` and the drive report on the server.
- *Why:* 1.2.2 was made at the operator's request although the ten saved interference windows of 15 November gave no extra match when everything was checked. Its cost (up to 2 s later matches after interference) is certain and its gain is not, so it stays at 2 s as a trial and is judged on these figures after a few drives: if `catchup_matches` stays 0, lower it or turn it off (`SLOT17_IMPULSE_CATCHUP_S=0`).

## 1.2.2 (15 November 2026, release 10, superseded before the Pi installed it)

Detector tests: 148 (8 new).

- **Interference bursts are now checked too, with catch-up time.** Candidates flagged as one broadband burst of interference (about 180 channels at once) are still checked last, but no longer only in whatever is left of the window's 0.17 s. They may go on being checked while the analysis stays at most 2 s behind the receiver; the receiver's 15 s buffer holds the rest, and ordinary windows (about 0.06 s of work in each 0.25 s) catch up. *Why:* on the drive of 15 November 1042 of 4745 candidates were never checked, among them a 34 dB burst on L119 one second after an L119 match.
- **The cost:** after an interference burst, the next windows, and so any match in them, are up to 2 s late until analysis has caught up. Candidates that are not flagged are never held back by the catch-up inside their own window.
- **A channel recognised in the last minute is checked first**, interference or not.
- Settable with `--impulse-catchup S` or `SLOT17_IMPULSE_CATCHUP_S`; 0 is the behaviour of 1.2.1. Off after dropped samples, like the extra checking threads. The heartbeat and summary count `catchup_checks`.
- **What it found when tried:** the ten interference windows saved on 15 November, replayed on the PC with everything checked, gave no recognition that the live budget had missed. The 34 dB L119 burst failed too (correlation 0.49, 8 symbol errors). On the PC, checking all of the worst window took 1.1 s; on the Pi 5 it is expected to take about twice that, so at 2 s most but not quite all of the worst windows are covered.

## App 1.5.1 (15 November 2026, not yet in a release)

- **The sighting widget shows that a tap was taken**: the tapped button carries a tick for a minute, and a line under the buttons says what you marked and counts up from it for half an hour ("✓ Police 0:42"). The widget redraws at once after a tap and by itself when the tick and the line expire, so it uses no background budget.
- This needs an **App Group** (`group.nl.slot17.app`), shared storage for the app and its widget. The build now gives the app and the widget an ad-hoc signature that carries it, so a re-signing service such as Signulous or Sideloadly can see which group to keep. A service that renames the group to its own team is handled: the app also reads the group granted in the installed provisioning profile.
- If the signing keeps no App Group, the widget stays plain buttons and nothing else changes. The app's log says which it is at every start: "widget sharing on (App Group …)" or "widget sharing off …".

## App 1.5.0 (15 November 2026, not yet in a release)

The car computer and server are unchanged; this is the iPhone app only.

### The CarPlay and Lock Screen tile

- **A call pattern and rising strength are on the tile**: a phone-and-waveform icon (*In a call* on the Lock Screen) and an arrow (*Rising*) beside the strength.
- **"+2" after the channel** when other channels were heard in the last minute, so the tile tells you that more is going on than the one channel it shows.
- **While nothing is heard, the tile says which channel it heard last and counts up from then** ("Last L60 2:13"), for up to 30 minutes, instead of only "Listening". The clock counts on the phone by itself, so this costs no updates.
- **"Car data late"** in amber when the car's newest data is more than 5 s old but not yet lost (the car pushes at least every 2 s). It clears below 3.5 s, so it does not flicker. It shows that what the tile shows may be behind, before the tile changes to *No link*.
- **Sent sooner**: a step up in colour (for example from silent to chime level), a call starting and data turning late now go to the tile at once, instead of waiting up to `tile_gap_s` (3 s). Stepping down still waits. *Why this is safe:* in 3,481 logged drive minutes iOS took on every update the app sent except in 12 minutes, at up to 12 a minute, so sending a few more urgent ones is not expected to be throttled. (Wrong for long drives: see iPhone app 1.10.3.)
- **A widget tap answers with context**: "You marked: Police · L60 12 s before" names the channel heard nearest the tap (within 2 minutes). The text stays fixed once shown, even if a later burst arrives.

### The app's own screen

- The channels beyond the three meters are now chips under them (channel, dB, age, call or rising, fading with age), instead of "+N more channels".

## 1.2.1 (15 November 2026)

Detector tests: 140 (unchanged; the detector itself is the same as 1.2.0). App 1.4.9.

### Connection details in the app

- **The Pi screen's Connection card now shows what the reports travel over**, under the chain of lights: the phone's own round trip to the server in ms; the network the car computer uses (4G stick, Wi-Fi hotspot or cable, with its device name) and which others it can fall back to; its uploads over the last minute (median and slowest ms, sent and failed, how many went over another network); the Wi-Fi signal in dBm when the hotspot is used; and whether its clock has been set from the network.
- **For the 4G stick**: the network type and provider, signal (RSRP in dBm with a plain word, and bars), quality (RSRQ and SNR), the stick's own ping to the server (average, worst, lost), whether data roaming is on, the cell, and how long it has been without a data session when it is down.
- The stick check (`deploy/modem_link.py`) keeps its latest reading in `/run/slot17-modem.json`, now readable by the publisher; the publisher reads it without running programs and leaves out a reading older than two minutes. The server rebuilds the block from known fields only and drops a malformed one without refusing the push.
- *Signal words* are the usual LTE ranges (RSRP from -90 dBm good, -105 fair, -115 weak), not a measurement of this car.
- A Pi with release 8 or older sends no such block; the card then says the details come with release 9.

## 1.2.0 (15 November 2026)

Detector tests: 140. App 1.4.8.

### Faster, and no burst cut in two

- **A new analysis window every 0.25 s instead of every 0.5 s**, each also looking 64 ms back, longer than the longest burst the detector keeps (58.7 ms). A burst belongs to the one window it starts in, so every burst is seen whole and counted once. With 0.5 s windows about 3 % of normal bursts were cut at a window edge.
- **A recognised match is written the moment it is recognised**, instead of after every other candidate in its window has been checked, which in a busy window could take most of the window's checking time.
- **The car computer's publisher checks for new matches every 0.05 s** instead of 0.1 s.
- *Expected gain:* about 0.1 to 0.35 s from burst to phone; most in busy windows. Not yet measured on a drive.
- *Checked on* the 46 six-second full-band recordings on the car computer (276 s of real drives), through each version's own pipeline with its live time limit: the same radios found (64 radio-half-seconds each, 63 in common, one only in each), no burst counted twice. On the ten busiest, the average window took 0.104 s of its 0.25 s, against 0.204 s of 0.5 s before: the same share of the computer. 90 % of windows took under 0.244 s, the slowest 0.25 s.
- *Cost:* more candidates are left unchecked in whole-band interference (950 against 687 on those recordings), because each window's fixed work now comes twice as often. As before, these were interference, not missed radios.
- A generated recording with a burst on every window edge is a test now: each burst found once at its time, and the old windows shown to lose the one on their edge.

### A radio in a call, and rising strength

- **Call pattern** (`call_like` and `call_bursts` on each event, `call_matches` in the heartbeat and summary): a recognised match on a channel with three or more normal-length bursts (11–16 ms) one to three frames apart. That is what a radio in a call sends; a radio signing on sends single short control bursts. On the November drives 224 of about 250 recognised normal bursts sat in such a run and almost none of 943 control bursts did. It is traffic on the channel, not identity or distance.
- **A soft call tone** in the app (1.4.8) and on the web page: two low sine notes at under half the chime's level, for a call-pattern match from 18 dB up to the chime level, at most once a minute per channel and once per 15 s. It never holds back a chime or an urgent beep. Server settings `call_db` (99 switches it off), `call_gap_channel_s`, `call_gap_any_s`.
- **Rising**: a channel whose newest match is at least 6 dB above the weakest of the last minute and the strongest so far, with three matches or more. Shown on the meters as *Rising*; no sound. Louder is not nearer.
- The meters say *In a call* for 10 s after a call-pattern match.

### Drive reports

- **The server writes a report for each drive** when the app's drive data arrives (`display/drive_report.py`): matches, sounds, burst-to-phone delay, sightings with what was heard around them, speed, and from the car computer's logs the session's counters, noise floor, link and 4G figures. The app lists it under Logs as `report-…`. The report picks the car computer session that overlaps the drive, so a session started at home afterwards is not mistaken for it.

## 1.1.3 (14 November 2026)

Detector tests: 136. App unchanged (1.4.7). The first release that contains `bash setup.sh modem`.

### After the first drives with the 4G stick

- **Dropped samples no longer cost the whole session its checking threads.** Until now any dropped sample put candidate checking on one thread until the detector stopped. Now it is one thread for five minutes after the last loss, then the chosen number again, once; samples lost after that return keep one thread for the rest of the session, because the threads may then be the cause.
  - *Why:* with the stick on the receiver's own USB controller, 4, 14 and 18 buffers were dropped in the first three minutes of three sessions and none afterwards. One of those drives then spent its remaining 50 minutes on one thread, and 57% of its candidates were never reached (22 to 23% on three threads).
  - *Not yet shown:* that the threads coming back causes no new loss on a drive. If it does, the rule above ends them for that session. The 13 November replay still stands: unreached candidates have not yet been shown to hide a recognisable burst.
- **The stick check says what the stick reports about its reception** (`deploy/modem_link.py`): network type, signal bars and RSRP when a connection is made and when it is not. On the first drive the stick had no mobile connection for eight minutes while the car stood still, and the log could not say whether it had coverage. Run `bash setup.sh modem` again to get the new check.
- **What that drive showed** is in [MOBILE-MODEM.md](operations/MOBILE-MODEM.md): internet 93 seconds after power-up, four single uploads timed out at motorway speed and recovered, one eight-minute loss that ended only when the stick was replugged by hand, and the advice that follows: the other pair of USB sockets, and the hotspot left on at first.
- **The stick recovers without hands, and data roaming stays on.** The check now redials after 2 minutes without a session and asks the stick to restart itself after 5 (once per 15 minutes), which does what the replug did. It switches data roaming on whenever it finds it off: with roaming off, our Lycamobile SIM's home network counts as "Internal" roaming, the likeliest reason it would not connect. `SLOT17_MODEM_ROAMING=leave` turns that off for other SIMs.
- **A stalled push goes out over the other network at once.** A push that fails is now tried again straight away on a new connection, then over every other network with a default route, each pinned to its interface so the kernel cannot send it back over the one that stalled. With the hotspot on, a stall on the stick costs a fraction of a second. After a failure the next push comes within 0.5 s, not 2 s. Without a second network, a stretch with no mobile coverage still cannot be bridged; nothing is lost, as matches wait and are sent with their age, but a match more than 10 s old when it reaches the phone does not beep.
- **Much more about the link in the logs:** every five minutes (and at once on any change) the stick's network, band, cell, RSRP, RSRQ, SNR and the round trip to the server in milliseconds; every minute the publisher's pushes, failures and milliseconds and the network used; when the clock gets its network time. The Pi log the server collects now carries these lines, the network addresses and the routes.

### Corrections

- **The quiet-receiver warning stays at one minute whatever the window length.** The car computer's publisher and the web page each had a fallback count for a detector that does not state its own limit: 20 and 40 windows, from the days of 3 s and 1.5 s windows, which would have meant 10 and 20 seconds with 0.5 s windows. Both now take one minute of windows of the length the detector reports. The detector has always stated its limit, so nothing changes in normal use.
- **`summary.json` carries `window_s` and `confirm_workers`.** The check in [POWER-LOSS.md](operations/POWER-LOSS.md) multiplied windows by 3 s; it now reads the window length from the session.
- **`p0/stress_test.py` used 1.5 s windows** under a comment saying it must match the detector's, which has used 0.5 s since 1.1.0. It now uses 0.5 s, and a test fails if the two ever differ again. All 32 of its quick checks give the same verdicts at both lengths.
- Comments and guides that still described 3 s or 1.5 s windows, a 180 s cooldown and 36 tests are corrected; the README says which iOS versions the Live Activity and CarPlay need, and what to check on a USB-C car charger.
- `ruff` reports no findings again (three in `p0/update.py` since 1.1.0, each a deliberate exception now marked with its reason).

## Setup: a 4G stick instead of the hotspot (14 November 2026)

No change to the detector or the app, and nothing to do if you use a hotspot.

- **`bash setup.sh modem`** sets up a ZTE MF833N 4G USB stick on the car computer, so the phone's hotspot is only the fallback. The order becomes wired network, stick, Wi-Fi. See [MOBILE-MODEM.md](operations/MOBILE-MODEM.md).
  - *Why it needs a setup:* on a Raspberry Pi 5 this stick activates when asked but never confirms it, so Linux loads no driver. The setup installs a USB fix made by someone else ([zte-mf79n-pi5-fix](https://github.com/hamacherengineering/zte-mf79n-pi5-fix), pinned to the version we read and tested) and a check of ours, `deploy/modem_link.py`, that asks the stick to connect when its data session is down and ranks its route.
  - *Checked on* our Pi at home: internet over the stick with no transfer errors; a data session cut by hand came back on the next check; and after a restart the stick was up by itself in about 95 seconds.
  - *Seen once, with the stick on the receiver's own USB controller:* the receiver dropped 18 buffers (about a third of a second) in the first half minute of the session, while the stick was starting up, against none or one in the sessions before. None followed in the next eleven minutes. Any dropped sample puts candidate checking back on one thread for that session, so put the stick on the other controller; the guide says how to tell.
  - *Not yet shown:* a drive; that the other controller avoids those dropped buffers; whether a 4G transmitter this close raises the interference figure; and whether the stick reconnects by itself after losing coverage.
  - *Tried and left out:* making the Pi look like Windows to the stick, waiting before activating it, retrying 120 times, and the kernel's timing options. None changed anything.

## 1.1.2 (13 November 2026)

Detector tests: 131. App unchanged (1.4.7).

- **The number of checking threads follows the computer.** 1.1.1 always used three, which suits a four-core Raspberry Pi and nothing else. Now it is chosen from the cores available, leaving one free for the receiver: one thread on one or two cores, two on three, three on four, and four from five cores up. The detector prints its choice at start.
- **You can set it yourself** with `--check-threads N` or the environment variable `SLOT17_CHECK_THREADS`; see "Slower and faster computers" in the README. Your own number is not limited to four.
- *Not measured:* more than four threads, and computers with one or two cores. On those the detector behaves as it did before 1.1.1.

## 1.1.1 (13 November 2026)

Detector tests: 126. App unchanged (1.4.7).

- **Candidates are checked on three threads at once.** With 0.5 s windows each window has a third of the time to check its candidates, and on the first drives 23% of candidates were never reached. The numerical work releases Python's lock, so three threads examine 2.2 times as much as one on a four-core Raspberry Pi 5, with identical decisions. The order of priority is unchanged: only candidates of the same round run side by side.
  - *Checked on* the 74 full-band windows saved from those drives, replayed through the real pipeline with its live time limit: candidates never reached fell from 38% to 22%, candidates with a burst of their own left unchecked from 9 to 0, partly checked from 396 to 54, and no window took longer than real time (longest 0.44 s of 0.5 s).
  - *Safety:* if the receiver has dropped any samples in a session, checking goes back to one thread for the rest of it. `confirm_workers` in the heartbeat shows which.
  - *Not yet shown:* that reception stays free of dropped samples on a drive with three threads busy. One core is left free for the receiver for that reason.
  - *What it does not change:* with no time limit at all, those 74 windows held no recognisable burst, so this closes a gap that had not yet cost a match.

## 1.1.0 (13 November 2026)

App 1.4.7. Detector tests: 123.

### Recognition

- **Weaker bursts are recognised.** Weak bursts were mostly refused because the whole burst no longer looked enough like TETRA's modulation, while the training pattern in its middle still fitted. Three extra rules accept a lower modulation figure, two of them only with a stricter fit of the pattern. A match says which rule made it (`matched_burst.rule`: `standard` or `weak`), and the heartbeat counts them (`weak_matches`).
  - *Checked on* 380,277 saved field bursts, each also examined time-reversed and mirrored, where no training pattern can exist: 222 more matches on top of 2,594 (8.6%), and no false match in 760,554 control examinations. The limits were chosen on 243,867 of those bursts and scored on the other 136,410.
  - *Found on the way:* the standard rule accepted 1 of those 760,554 controls. It is unchanged.
  - *What it does not do:* these bursts are far below any sensible beep level, so beeps barely change. Nothing is recognised below about 6 dB by any rule.
- **A real burst is no longer left unchecked behind interference.** When a short burst of interference lights up the whole band, about 180 channels become candidates at once and the checking time runs out. Candidates that also hold a burst at a moment of their own are now checked first. `unchecked_own_burst` counts the ones still missed; it should stay near zero.
  - *Why:* on two drives, 680 of 2,002 and 362 of 4,636 unchecked candidates held such a burst.

### Delay

- **Analysis windows are 0.5 s instead of 1.5 s.** A burst waited on average 0.75 s for its window to end; now 0.25 s. Measured before: the phone decided 2.0 s after the burst (median), and a beep started 2.5 to 3.3 s after it. Measured on the first drives after: the phone decides 1.0 s after the burst (median of 112 matches, longest 1.25 s).
  - *Checked on* 458 s of real full-band recordings: every radio found with 1.5 s windows is found with 0.5 s windows. An active radio is now reported up to three times as often.
  - *Cost:* a burst lying across the end of a window is cut, and each window has a third of the time to check candidates. On the first drives the count of candidates left unchecked rose, so the 74 full-band windows saved from them were replayed with no time limit: nothing more was recognised in any of them. Overlapping windows were tried on the same recordings and found one radio more in 60, so they were left out.
- **The app starts a sound sooner.** The wait for the music to dip is 0.05 s for the urgent beep and 0.15 s for others, instead of 0.4 s.
- **The Live Activity changes sooner.** Ordinary changes wait at most 3 s instead of 10 s (`tile_gap_s` in the server's settings). Beeps and warnings were always sent at once.
- **It cannot be instant:** a match travels car computer, phone hotspot, server, phone.

### Updates and logs

- **Signed updates for the car computer** (`p0/update.py`, off until you install a public key). You sign a release on your own computer and put it on your server; the car computer fetches it, checks the signature, tests the complete new software in a copy, and installs it at its next start, before the receiver is opened. A failed release is rejected and the old software stays; a power cut during the install is finished at the next start. It never replaces your calibration, channel list or service files. See the README.
- **The car computer's log arrives by itself.** It loses power with the ignition and cannot send a log at the end of a drive, so the server asks for one two minutes into a drive and every ten minutes after.
- **The app shows the car computer's software version**, and the Live Activity says "Updated to …" for a few minutes after an update, or that one failed.

### Measuring whether the alerts are useful

- **Encounter scorecard** (`scripts/scorecard.py`): from the app's uploads, how many marked emergency vehicles had a beep before them, how many did not, and how often an ordinary moment has a beep before it. Only sightings marked independently of the beeps mean anything.
- **A double tap is one sighting**: the same button within 3 s.

### Getting more out of the antenna

- **Noise floor and interference, live in the app.** The Pi screen shows the band's quiet level against the receiver's own, and the share of windows with whole-band interference in the last minute. Set `floor_quiet_db` in the server's settings to your receiver's floor with nothing to hear.
  - *Why:* on our recordings a lower detection threshold found nothing more, while the floor in the car sat 3 to 6.5 dB above the receiver alone. Every dB of floor is a dB of reach, and the cause can only be found by moving the antenna or unplugging things and watching the figure.
- **Counters** `whole_band_windows` and `weak_matches` in the heartbeat and `summary.json`.

### The app, lighter

- The log file is written off the main thread with the file kept open. It was opened, written and closed on the main thread for every match.
- The log list is only redrawn while the Logs screen is open.
- Location updates every 30 m instead of 10 m.

### Tried and left out

| Idea | Result | Decision |
|---|---|---|
| Lower detection threshold (5, 4, 3 dB instead of 6) | At most 1 more radio in 60 on real recordings, for 22 to 83% more work | Left at 6 dB |
| Shorter minimum burst (3 ms instead of 4) | Nothing more, 25% more work | Left at 4 ms |
| Overlapping analysis windows | 1 more radio in 60 | Left out for now |
| Lower gain against overload | Signals from about 56 dB up overload the receiver and put copies on 9 to 27 other channels, but none of 220 copies was recognised as TETRA. Lower gain would cost the weak bursts | Gain unchanged |
| A second band ("H") | 390 to 395 MHz is the masts, which transmit whether or not a vehicle is near; 410 to 430 MHz is not the emergency services. The receiver sees 5 MHz at a time | Not added |
| The car computer pulling from GitHub directly | It would need a GitHub login on the car computer | Signed releases from your own server instead |
| A distance or "police probability" from signal strength | The evidence cannot support it | Not built |

### What is still not shown

- That a beep means a vehicle is near. One ambulance was marked 45 s after an urgent beep with one channel rising for two minutes before; one case proves nothing.
- The delay from the phone's decision to the sound, with the shorter wait of app 1.4.7.
- Where the raised noise floor in the car comes from. Whole-band interference grows with speed and not with acceleration, and the case fan shows no effect on the floor.

## 1.0.0 (9 November 2026)

First release: detector, display server, iPhone app, setup scripts.
