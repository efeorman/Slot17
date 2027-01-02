# Building it into your car

From a box of parts to a Pi that beeps on the first drive. It takes an evening. The software side is in the [README](../README.md); this page is about the hardware and where it goes in the car.

<!-- The pictures are drawings, made from docs/images/build/src/illustrations.html. Photos of real builds are welcome in the Discord. -->

## 1. What you need on the table

- Raspberry Pi 5 (we use 8 GB), in a case with cooling. A Raspberry Pi 4 runs the same image; it is slower (its checks take a few minutes, and in busy moments it checks fewer candidates), and wants its own 5.1 V 3 A supply. We use an Argon case with an NVMe slot.
- Storage: an NVMe SSD in that case, or a good microSD card of 128 GB or more.
- A receiver and its USB cable: we use an Airspy Mini. An SDRplay RSP1B or RSP1A, or two RTL-SDR sticks, work too.
- An antenna for 380 to 400 MHz, plus an adapter to SMA (the receiver's screw-on socket) if its plug is different.
- A good USB-C car charger. We use the [UGREEN Nexode 60 W (EC602)](https://www.amazon.nl/dp/B0DSBSBSGW), with the Pi on its built-in cable; see [Power](#5-power).

- Optional: a 4G USB stick with its own SIM, and a few clip-on ferrites (the "noise caps" for cables).

Where to buy each part in your country, with prices and a total: [slot17.cloud/parts/](https://slot17.cloud/parts/).

![The parts laid out](images/build/01-parts.png)

## 2. The software first

First get your server address and Pi key: type `/server create` in the [Discord](https://discord.gg/rSFPWSWNfh) ([README step 2](../README.md#step-2-set-up-the-display-server)). Or use no server: the setup page makes a pairing code for you, or the app does ([README: Without a server](../README.md#without-a-server)). Then write the ready-made image from the [latest release](https://github.com/efeorman/Slot17/releases/latest) (`slot17-…-raspios-lite-arm64.img.xz`, under **Assets**) to the storage, while it's still connected to your computer: an NVMe SSD through a USB enclosure for NVMe drives, a microSD card through a card reader.

The [setup page](https://slot17.cloud/setup/) takes you through these steps and makes `slot17.txt` for you, in your browser.

1. **Write the image.** In [Raspberry Pi Imager](https://www.raspberrypi.com/software/) 2, add Slot17 to its list: **App Options**, **Content Repository**, the address `https://github.com/efeorman/Slot17/releases/latest/download/slot17.rpi-imager-manifest` (or the setup page's **Open in Imager** button). Choose your Pi (**Raspberry Pi 5** or **Raspberry Pi 4**), then **Slot17**, then your card or SSD; writing erases it, so check its name and size. When Imager offers its settings, set a **username and password**, your **Wi-Fi** (home Wi-Fi is fine for now), your country, and switch on SSH. Or write the downloaded file with any other program, such as balenaEtcher or Imager's **Use custom**: that writes it without settings, and your username, password and Wi-Fi go in `slot17.txt` in the next step instead.
2. **Fill in `slot17.txt`** on the card's **bootfs** drive (take the card out and back in if it doesn't show), or replace it with the one the setup page made: your server address and Pi key (or, without a server, only `bluetooth_code` with the pairing code the setup page or the app made), and your phone's hotspot name and password. Each Wi-Fi network is entered once, in Imager or here. Fill in both the address and the key now: the card reads them only at its first start. Using Bluetooth alone in the car? Leave the hotspot empty: Bluetooth is on by default there. With an SDRplay RSP1B or RSP1A, read the note about SDRplay's licence in that file. Save it as plain text and eject the drive.
3. **The first start** comes in section 3: within a minute or two the card has its account and joins your Wi-Fi, so SSH works, and then it installs Slot17 in about 5 minutes (without internet, except the driver of an SDRplay or an RTL-SDR Blog V4 or V4L): the detector, Bluetooth, updates by themselves and the link to your server. The [README](../README.md#step-1-prepare-the-pi) says what it leaves for later, such as a 4G stick or a screen. The receiver's frequency needs nothing: the detector learns it during the first drive (only a receiver more than about 8 ppm off needs a start, see the README). If anything stops it, `slot17-setup.log` next to `slot17.txt` says why; correct `slot17.txt`, then cut the power and plug it back in (not a reboot, with the receiver attached).

Prefer to do it by hand? The [README](../README.md#step-1-prepare-the-pi) has every step.

## 3. Put it together on the table

1. Fit the SSD in the case (or put the card in), and close the case.
2. Plug the antenna into the receiver, then the receiver into a **blue USB 3 port** on the Pi. Two RTL-SDR sticks each need the antenna's signal: a splitter for 380 to 400 MHz, or two antennas.
3. With a 4G stick: put it in the **other blue port** (a Raspberry Pi 5 with one receiver; two RTL-SDRs take both). Each blue port has its own USB controller; a stick starting up on the same one as the receiver can cost a few samples in the first minute.
4. Install the app ([README step 4](../README.md#step-4-install-the-app)), then power the Pi from a normal USB-C supply at home, and give it about 5 minutes. If it doesn't show up in the next step, open **slot17-setup.log** on the card; it says what went wrong.
5. In the app, set up Bluetooth, with the Pi nearby: **Pair with Bluetooth** on the first page, or **Pi > Connection > Bluetooth > Pair with Bluetooth** when the app already has a private link. Without a server, type the pairing code under **Code from the Pi**, then tap **Pair**. With one, tap **Get the first key through your server**. The app then also works in the car without internet ([README](../README.md#optional-bluetooth-to-the-app)).
6. Check that the detector is running, in the app under **Pi > See all checks**, before anything goes into the car.

![Pi, Airspy and antenna connected](images/build/02-on-the-table.png)

## 4. Where the antenna goes

- **On the roof hears the most.** A magnetic roof antenna for 380 to 400 MHz is the easy option; run its cable in through a door seal.
- **Behind the windscreen works too**, which is what we use (a Motorola GMAE4258B stuck to the glass). Keep it high and away from the mirror's electronics. Some windscreens have a metal coating that blocks radio; then the roof is the only good place.
- Keep the antenna and its cable away from the Pi, the phone and the chargers: they make noise in the band.
- More range also means more beeps for radios you can't see. That's normal for TETRA; see the [FAQ](FAQ.md).

![The antenna behind the windscreen](images/build/03-antenna.png)

## 5. Power

- Use a socket that **switches off with the ignition**. Slot17 is made for its power being cut: it starts by itself every time it gets power, and cutting it is safe ([POWER-LOSS.md](operations/POWER-LOSS.md)).
- A socket that stays on drains the car battery: the Pi keeps running.
- Our charger, the UGREEN Nexode 60 W, gives 3 A at 5 V. That was enough for our Pi with the Airspy, an SSD and a 4G stick. Put the Pi on its built-in cable and nothing else on the same charger.
- A weak charger or a thin cable gives undervoltage; the app's Pi tab and `setup.sh doctor` report it. If yours does, your setup needs more than 3 A: use a 12 V to 5 V converter rated for 5 A and add `PSU_MAX_CURRENT=5000` with `sudo rpi-eeprom-config --edit` ([README](../README.md#what-you-need)).

![The charger and the cable route](images/build/04-power.png)

## 6. Mounting and cables

- Put the Pi where it gets some air and no direct sun, for example under a seat or in the glovebox. Cars get hot in summer; the case's fan helps.
- Fix the Airspy so its USB plug can't work loose on bumpy roads. A loose plug is the most common cause of "very little signal".
- Clip a ferrite on the Airspy's USB cable and on the charger cable, close to the Pi. It lowers the noise the Pi itself puts into the antenna. The [README](../README.md#getting-more-out-of-the-antenna) explains how to compare before and after.

![Everything in place](images/build/05-installed.png)

## 7. The first drive

1. Turn on your phone's hotspot (not needed with Bluetooth), start the car, open the app once and lock the phone. Do that on Android too: an app that went to sleep after a drive doesn't wake by itself when the car starts.
2. While parked, open the app's **Pi** tab and **See all checks**. Wait until the detector is running and **Pieces analysed** under **Pi > Health** goes up, then fix the first problem the Pi tab names on the route you use; optional parts may show a note. You don't need a beep for this: on a quiet road there may be none.
3. Post your setup in the [Discord](https://discord.gg/rSFPWSWNfh); photos help other people a lot.

## The apps' languages

For whoever builds the apps, or wants to correct a word. Both apps read the same tables, one per language: `shared/i18n/<code>.json`, for example `nl.json`. The key is the English text as it stands in the code, the value its translation. `shared/i18n/languages.json` lists the languages, each with its own name and greeting.

**To correct a translation:**

1. Change the text after the colon in `shared/i18n/<code>.json`. Leave the English key as it is, and keep what is between braces, such as `{n}`: the app puts a value there.
2. Run `python scripts/i18n.py --write`. It sorts the tables and writes the few texts iOS and Android show themselves (the iPhone's permission questions, Android's widget and tiles).
3. Run `python scripts/i18n.py`. It checks every language: no text missing, none unused, and the same braces as in the English.
4. Open a pull request, or post the correction in the Discord.

**New texts in the code** go through `tr("…")`, or `k("…")` where a text is only stored. `python scripts/i18n.py --missing nl` lists what a language doesn't have yet; such a text shows in English. `--write` also removes texts the apps no longer use.

**A new language** needs a line in `languages.json`, its own table, and its code in `CFBundleLocalizations` in `ios/project.yml`.
