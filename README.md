# Slot17

Slot17 is a research tool that recognises TETRA radio bursts by the public training pattern that the ETSI standard (EN 300 392-2) puts inside every burst. A Raspberry Pi with a radio receiver, for example in a car, listens to the band (these guides call it **the Pi**), and a phone or web page shows what it hears, with signal bars and an optional sound.

TETRA is a digital radio standard. In many countries emergency services are among its users.

**Slot17 is not a police or emergency-vehicle detector, and it is not a product.** It shows that a radio transmitted and how strong the signal was; nothing more. See [LEGAL.md](LEGAL.md) before you build or use it.

> **What a match means:** a TETRA radio transmitted and the receiver heard it. A match does **not** identify police, an ambulance, a radio or a vehicle, and it does not measure distance. A vehicle whose radio is silent is invisible. Radios in buildings, parked cars or carried on foot look the same as one coming towards you. [TETRA-SIGNALS.md](docs/design/TETRA-SIGNALS.md) explains why.

It only listens to the TETRA band: it never transmits there, and it never decodes, decrypts or listens to what anyone says. The Pi sends its own results over Wi-Fi, 4G or Bluetooth.

**Status:** it runs in daily drives in the Netherlands, Belgium and Germany. How far away it hears a radio depends on the antenna, the car and the land in between, and it never tells you a distance. See [Limits](#limits).

**Questions?** The [FAQ](docs/FAQ.md) answers the common ones: range, false beeps, which receiver, which countries, hosted servers and the apps. For help or ideas, join the [Slot17 Discord](https://discord.gg/rSFPWSWNfh). The website is [slot17.cloud](https://slot17.cloud).

<table>
<tr>
<td align="center" width="33%"><img src="docs/images/app-live.png" alt="The app's Live screen in demo mode: one large signal bar, its level and the buttons for what you saw" width="230"><br>The app</td>
<td align="center" width="33%"><img src="docs/images/app-carplay.png" alt="A preview, in the iPhone app, of the Live Activity on CarPlay" width="230"><br>On CarPlay (preview)</td>
<td align="center" width="33%"><img src="docs/images/web-phone.png" alt="The web page on a phone: Live, with the strongest channel large and two more below" width="230"><br>The web page</td>
</tr>
</table>

These show demo data. More pictures are in [SCREENSHOTS.md](docs/SCREENSHOTS.md).

## Contents

1. [How it works](#how-it-works)
2. [Does it work in my country?](#does-it-work-in-my-country)
3. [What you need](#what-you-need)
4. [Step 1: Prepare the Pi](#step-1-prepare-the-pi)
5. [Step 2: Set up the display server](#step-2-set-up-the-display-server)
6. [Step 3: Set up the Pi](#step-3-set-up-the-pi)
7. [Step 4: Install the app](#step-4-install-the-app)
8. [Daily use](#daily-use)
9. [Updating](#updating)
10. [Troubleshooting](#troubleshooting)
11. [Reading a session](#reading-a-session)
12. [Tests](#tests)
13. [Security](#security)
14. [Limits](#limits)
15. [Repository layout](#repository-layout)
16. [Community](#community)
17. [License](#license)

## How it works

```mermaid
flowchart LR
    A[Antenna] --> B["Receiver<br/>(Airspy Mini, SDRplay<br/>or two RTL-SDRs)"]
    B --> C["Raspberry Pi"]
    C -- "over your phone's hotspot<br/>or a 4G stick" --> D["Display server<br/>(a small Linux server)"]
    D --> E["App<br/>(iPhone or Android)"]
    D --> F[Web page]
    C -.->|Bluetooth, optional| E
    C -.-> G["Screen on the Pi<br/>(optional)"]
```

1. The **antenna and receiver** pick up the radio band TETRA uses.
2. The **Pi** looks for the fixed training pattern in the middle of every TETRA burst, four times a second, on all 200 channels of 380–385 MHz. It runs by itself from the moment the car powers it.
3. It sends what it hears through your **phone's hotspot** (or a 4G stick) to a **display server** on the internet, and, if you want, straight to the app over **Bluetooth** as well. Over Bluetooth the app works with **no internet in the car at all** (since 1.6.0), and since 1.8.0 **without any server**: a pairing code sets it up.
4. The **app** (iPhone or Android), the **web page** or a **screen on the Pi** itself shows the signal bars and plays a sound for strong signals. From the app you can also mark what you saw, stop the detector, power off the Pi, run its setup check and make a support package.

Why a separate server? The Pi sits behind your phone's hotspot, so the phone can't reach it over the internet. Both can reach a server on the internet. That is also why the server can't run on the Pi itself: the Pi switches off with the car, and nothing on the internet can reach it. Nothing on the internet ever connects to the Pi itself; the only thing that can is your phone over Bluetooth, if you switch that on. Bluetooth needs no internet and, since 1.8.0, no server either: the app and the Pi share a key made from a pairing code (see [Without a server](#without-a-server)); [Bluetooth or the server?](#bluetooth-or-the-server) compares the two.

## Does it work in my country?

Slot17 recognises **TETRA**. It was built in the **Netherlands**, on the C2000 network, and runs in daily drives there and in **Belgium** and **Germany**. Out of the box it listens to **380–385 MHz**, the band where the radios in vehicles and on people transmit.

| Situation | What to expect |
|---|---|
| Your emergency services use TETRA in 380–385 MHz | This is the setup Slot17 is built for. In Europe this band is set aside for emergency services, and many countries use it. It runs in daily drives in the Netherlands, Belgium and Germany, and the same band is used in, for example, the United Kingdom, the Nordic countries and Austria |
| They use TETRAPOL, as in France and Switzerland | Slot17 won't recognise it. TETRAPOL is a different system |
| They use TETRA on other frequencies, which is common outside Europe | Not supported. The detector's channel grid is built for 380–385 MHz, and choosing another centre frequency doesn't add one. Don't buy hardware for another band |
| They use other digital radio, such as P25 in the US, DMR, or LTE-based systems | Not supported |

Check which system your country uses before buying anything. Also check the law: receiving this band, or using such equipment in a vehicle, may be restricted where you live.

## What you need

These are the parts we use. Equivalent parts should work too. **Where to buy them in your country, with prices and a total:** [slot17.cloud/parts/](https://slot17.cloud/parts/) (also in [Dutch](https://slot17.cloud/nl/parts/), [German](https://slot17.cloud/de/parts/) and the site's other languages). It picks your country by itself and shows only that country's shops.

| Part | What we use | Alternatives and advice |
|---|---|---|
| **Pi** | [Raspberry Pi 5](https://www.raspberrypi.com/products/raspberry-pi-5/), 8 GB | Any memory size from 2 GB up should do: the detector uses about 150 MB, and up to about 350 with recording on (measured on a Pi 5); the self-test at a start needs more for a moment. A Raspberry Pi 4 runs the same image and is offered in Imager too. It is slower: its checks take a few minutes, and when only the real-time ones don't keep up, the setup says so and installs anyway (since 1.9.3). On a Pi 4 the Raspberry Pi 4 mode (1.9.6, leaner in 1.9.7) analyses two RTL-SDRs each at its own rate instead of joining them (since 1.9.14), about half the work; when the detector still can't keep up with the receiver, it passes over a stretch and analyses the rest, and `bash ~/Slot17/setup.sh doctor` says how much of the time it analyses; a Raspberry Pi 5 analyses all of it. Give it its own 5.1 V 3 A supply: short of power, a Pi slows itself down |
| **Storage** | 512 GB NVMe SSD (a fast solid-state drive that fits in the case) | A good microSD card of 128 GB or more works too: since 1.5.1 the recordings are written in batches, so even a slow card keeps up with a busy band, and detection never waits for the storage. Recording is off unless you turn it on ([Recording](#recording)), and then a drive takes little room. With it on, ours collected about 155 GB in two months, and it pauses when less than 5 GB is free |
| **Case** | Argon case with NVMe slot | Any case with cooling. A car gets hot in summer |
| **Power in the car** | [UGREEN Nexode 60 W car charger, EC602](https://www.amazon.nl/dp/B0DSBSBSGW), Pi on its built-in USB-C cable | It gives 3 A at 5 V. That was enough for our Pi 5 with the Airspy, an NVMe SSD and a 4G stick: no undervoltage during a whole drive (19 November 2026). Bigger car chargers don't help: almost all give 3 A at 5 V, and their extra watts are at 9 to 20 V, which the Pi doesn't use. A car charger that offers the Pi 5's own 5 V 5 A profile is very rare. If `setup.sh doctor` reports undervoltage, your setup draws more: use a 12 V to 5 V converter rated for 5 A with a fused lighter plug or a fused connection, and tell the Pi it can draw 5 A with `sudo rpi-eeprom-config --edit`, adding `PSU_MAX_CURRENT=5000` (only with a supply that really gives 5 A) |
| **Receiver** | [Airspy Mini](https://itead.cc/product/airspy-mini/) | Its antenna socket is SMA (the common screw-on radio connector). Since 1.7.0 also the SDRplay RSP1B and RSP1A, and a pair of RTL-SDRs, each half of the band on one stick. Their code is checked against the receivers' own header files and stand-ins; [RECEIVERS.md](docs/design/RECEIVERS.md) explains each |
| **Antenna** | [Motorola GMAE4258B](https://www.firecom.nl/merken/motorola/motorola-gmae4258b/), a hidden TETRA antenna for 380–410 MHz, stuck inside the front windscreen | Any antenna made for 380–400 MHz works. **An antenna on the outside of the car, such as a magnetic roof antenna, receives better** than one inside. Some windscreens have a metal coating that blocks radio signals. You may need an adapter to the Airspy's SMA socket |
| **Internet in the car** | The iPhone's personal hotspot, or a ZTE MF833N 4G USB stick with its own SIM | Any hotspot or car Wi-Fi works and needs nothing extra. A 4G stick spares the phone's battery; ours needs one extra setup command on a Raspberry Pi 5, see [the optional step](#optional-a-4g-stick-instead-of-the-hotspot). A stick that Linux recognises by itself needs no setup at all. **With Bluetooth you can drive without it** (since 1.6.0); what you then miss is in [Bluetooth or the server?](#bluetooth-or-the-server) |
| **Display server** | A hosted server from us, your own, or none | Optional since 1.8.0: with Bluetooth, a pairing code takes its place (see [Without a server](#without-a-server)). Ours: one command in the Discord, nothing to rent; see [step 2](#step-2-set-up-the-display-server). Your own: any Debian or Ubuntu machine with a public address that the car and phone can reach, such as a cheap VPS (a small Linux computer you rent on the internet). A home computer works if you forward a port on your router. Not the Pi itself: it is off whenever the car is, and your phone can't reach it over the internet; for the Pi alone, use Bluetooth with a pairing code |
| **Phone** | iPhone with iOS 16.2 or newer | An Android phone with Android 8 or newer works too, with its own app. The iPhone's Live Activity, widget and Bluetooth need iOS 18, and showing the Live Activity on CarPlay needs iOS 26. Computers can use the web page |
| **Notifications (optional)** | [Pushover](https://pushover.net) | For messages when the app is closed: faults, such as "very little signal", each start of the Pi, and matches (`"rf_alerts": false` in `~/.config/tetra-pushover.json` stops those). The apps can show the same faults themselves (**Settings > Notifications and faults**) and switch Pushover off and on; their notifications work only while the app runs |

You also need a computer to set things up. Windows, macOS and Linux all work.

Not used to Linux? [SETUP-WITH-AI.md](docs/SETUP-WITH-AI.md) has a prompt for any AI chat assistant that then walks you through these steps one at a time and checks each one.

<a id="step-1-prepare-the-car-computer"></a>

## Step 1: Prepare the Pi

**Before you start:** do [step 2](#step-2-set-up-the-display-server) first. It takes two minutes in the Discord and gives you the server address and Pi key that the Pi needs. No server? Then the [setup page](https://slot17.cloud/setup/) makes a pairing code for you, or make one in the app; see [Without a server](#without-a-server).

**The easy way: the ready-made image.** Raspberry Pi OS Lite with Slot17 on it and SSH on: `slot17-VERSION-raspios-lite-arm64.img.xz` under **Assets** in the [latest release](https://github.com/efeorman/Slot17/releases/latest) (it appears about an hour after a new release). The [setup page](https://slot17.cloud/setup/) walks you through it and makes the one file the card needs, `slot17.txt`, in your browser: what you type there stays on your computer, and your Linux password goes in the file only as a hash.

1. **Write the image**, in one of two ways:
   - **Raspberry Pi Imager 2 with Slot17 in its list.** In Imager, **App Options**, **Content Repository**, use the address `https://github.com/efeorman/Slot17/releases/latest/download/slot17.rpi-imager-manifest` (the setup page's **Open in Imager** button does this for you). Then choose your Pi (**Raspberry Pi 5** or **Raspberry Pi 4**), **Slot17** and your card or SSD. Imager downloads the image, checks it, and offers its settings: set a username and password, your home Wi-Fi if you like, your country, and switch on SSH.
   - **Any other program**, such as [balenaEtcher](https://etcher.balena.io/) or Imager's **Use custom** with the downloaded file: these write the image as it is, without settings (Imager 2 offers none for a file of your own). Your username, password and Wi-Fi then go in `slot17.txt`.
2. **Fill in `slot17.txt`** on the card's **bootfs** drive (take the card out and put it back in if the drive doesn't show): your server address and Pi key from step 2 (without a server, only `bluetooth_code` with the [pairing code](#without-a-server) the setup page or the app makes) and your phone's hotspot. Each Wi-Fi network is entered once: one you set in Imager isn't needed here as well, and if it is there too, it isn't saved twice. Leave the hotspot empty if you'll use Bluetooth alone in the car; Bluetooth is on by default. Fill in the server address and key before the first start: the card reads them only once.
3. **Start the Pi** at home, with the receiver plugged in. Within a minute or two it has its account and its Wi-Fi networks, joins your Wi-Fi and answers SSH (`ssh yourname@slot17.local`), whether or not the rest goes well. Then it installs Slot17 in about 5 minutes, without internet (except the driver of an SDRplay, or of an RTL-SDR Blog V4 or V4L, which it may have to download), and removes the passwords, the key and the pairing code from `slot17.txt` once they are saved (the file is rewritten; that doesn't securely erase the card, so keep the card to yourself; Imager's own files there, `user-data` and `network-config`, keep what you gave Imager). What it did, or why it stopped, is in **slot17-setup.log** next to `slot17.txt`: correct what it says in `slot17.txt`, without writing the card again, then cut the Pi's power and plug it back in. Not `sudo reboot`: with the receiver plugged in, a restart without a power cut can leave the Airspy unresponsive.

**Who makes your login.** Imager, if you set a username and password there; otherwise the Pi, from `username` and `password` in `slot17.txt`. Either way it is the account you log in with over SSH, and an account that already exists is never changed: a password in `slot17.txt` is then ignored and removed. There is no default password. With neither, the card installs nothing and says so in `slot17-setup.log`; add the two lines, then cut the power and plug it back in.

**What the first start sets up.** Everything on the Pi that the setup in step 3 does with its recommended answers: the detector, which from then on starts by itself at every power-up (at once, if the receiver is plugged in); the link to your server, if `slot17.txt` has one; Bluetooth to the app (unless `bluetooth=no`; without a server it needs `bluetooth_code`); updates by themselves; the receiver's driver (an SDRplay's only with `sdrplay_licence=accepted`); and logs that survive power cuts. The display server is not on the Pi: that is [step 2](#step-2-set-up-the-display-server), or none with Bluetooth. Left for later, each with one command on the Pi: [a 4G stick](#optional-a-4g-stick-instead-of-the-hotspot), [a screen on the Pi](#optional-a-screen-on-the-pi), and Pushover notifications (`bash ~/Slot17/setup.sh car` asks).

<a id="calibrating-the-receiver"></a>
**The receiver's frequency.** Every receiver's frequency is a little off, and a TETRA channel is only 25 kHz wide. Since 1.9.2 the detector measures that by itself, so there is nothing to calibrate. It learns the error from the bursts it recognises during a drive: at least 20 strong ones, on 3 channels or more. Where you mostly hear one or two channels, it can show idle radios sooner: after 10 strong bursts spread over at least three separate five-minute stretches that agree, in that session only. It uses the result from the next start, and keeps refining it on every drive. `bash ~/Slot17/setup.sh doctor` shows what it learned, on its **Calibration** line. Only a receiver more than about 8 ppm off, such as an RTL-SDR stick without a TCXO, needs a rough start by hand first ([RECEIVERS.md](docs/design/RECEIVERS.md)).

Then go on to [step 4](#step-4-install-the-app); the optional parts of [step 3](#step-3-set-up-the-pi) apply to the image too. [BUILD.md](docs/BUILD.md) walks through the whole build, hardware included.

**Writing to an NVMe SSD or a card:** Imager writes to storage connected to your computer. Connect an NVMe SSD with a USB enclosure for NVMe drives before it goes into the Pi's case, and a microSD card with a card reader. Writing erases the drive, so check its name and size in Imager.

The steps below do the same by hand.

**1. Put an operating system on its storage.**
1. Install [Raspberry Pi Imager](https://www.raspberrypi.com/software/) on your computer and open it.
2. Choose your Raspberry Pi model (**Device**), then **Raspberry Pi OS (other) > Raspberry Pi OS Lite (64-bit)** (**OS**), then your microSD card or SSD (**Storage**).
3. In **Customisation**, fill in:
   - **Hostname:** for example `slot17`.
   - **Localisation:** your country and time zone.
   - **User:** a username and password. Remember these.
   - **Wi-Fi:** your **phone's hotspot name and password**, so it gets internet in the car. You can add your home Wi-Fi later. Using Bluetooth alone in the car? Then your home Wi-Fi is enough: the Pi needs internet to install and set up, and later for updates.
   - **Remote access:** turn on **Enable SSH** with password authentication.
4. Write the image (**Writing**), and let Imager verify it.

On an iPhone, the hotspot is under **Settings > Personal Hotspot**. Turn on **Maximise Compatibility** if the computer can't find it.

**2. Connect the hardware.**
1. Plug the antenna into the receiver. Two RTL-SDR sticks each need the antenna's signal: use a splitter for 380 to 400 MHz, or two antennas.
2. Plug the receiver into a blue **USB 3** port on the Raspberry Pi.
3. Insert the storage and connect the power.

**3. Log in to it from your computer.** SSH lets you type commands on the Pi from your own computer.
1. Turn on your phone's hotspot, and connect your computer to the same hotspot (or have both on your home Wi-Fi).
2. Wait about two minutes after power-up.
3. Open **PowerShell** on Windows or **Terminal** on a Mac, and type, using your username and hostname:

```bash
ssh yourname@slot17.local
```

The first time, type `yes` to trust it, then your password (nothing appears while you type it). You now control the Pi.

If `slot17.local` isn't found, use the Pi's address instead, such as `ssh yourname@192.168.1.42`. Your router's or hotspot's list of connected devices shows it, or type `hostname -I` on the Pi with a keyboard and screen attached.

**4. Optional: add your home Wi-Fi**, so you can work on it at home, and so it gets updates there when the car has no internet. Replace the name and password with yours:

```bash
sudo nmcli device wifi connect "Your home Wi-Fi" password "your-wifi-password"
```

## Step 2: Set up the display server

Do this first, because it gives you the address and key that the Pi needs. There are two ways: a server we host for you, or your own.

**Using Bluetooth? A server is optional** (since 1.8.0). Without one, the app and the Pi share a key made from a pairing code, and everything the app needs in the car goes over Bluetooth: see [Without a server](#without-a-server), and skip this step. A server adds the extras: the web page and watching from anywhere, drive reports, the Pi's log every ten minutes, support packages and the apps' notice of a new version. For that, the hosted server is the easy choice: it costs nothing and you don't have to keep it running. [Bluetooth or the server?](#bluetooth-or-the-server) compares the two.

### Option A: a hosted server from us

1. **Join the [Slot17 Discord](https://discord.gg/rSFPWSWNfh).**
2. **Type `/server create`** in any channel. The bot answers in a message only you can see, with:
   - your **private link**, for the app and the web page;
   - your **server address**, such as `https://k7f2q.slot17.cloud`, and your **Pi key**, for the next step.
3. **Copy them somewhere safe.** They aren't shown again. Anyone with the private link can see your car's data and stop the detector.

The server is linked to your Discord account. Other commands, again only visible to you:

| Command | What it does |
|---|---|
| `/server info` | Your server's address, whether it runs, when your Pi last sent something, the detector's state and what is stored |
| `/server new-keys` | New keys; the old link and Pi key stop working |
| `/server delete` | Deletes your server and everything on it. The address is never handed out again |

Each hosted server is a separate copy with its own address, keys and folder; other people's servers can't reach it. What it stores and who can see it: [slot17.cloud/privacy.html](https://slot17.cloud/privacy.html). Then go on to [step 3](#step-3-set-up-the-pi).

### Option B: your own server

1. **Log in to your server** with the details from your hosting provider, for example `ssh root@203.0.113.5`.
2. **Use a normal user, not root.** If the provider only gave you root, create a user first:

```bash
adduser yourname
usermod -aG sudo yourname
su - yourname
```

3. **Run the installer** and wait for it to finish. A server of your own uses plain HTTP: your private link and the car's data travel unencrypted (a hosted server uses HTTPS). See [Security](#security).

```bash
curl -fsSL https://github.com/efeorman/Slot17/releases/latest/download/install.sh | bash -s -- server
```

At the end it prints three things. **Copy them somewhere safe:**

| What it prints | What it's for |
|---|---|
| Your **private link** | Opens the web page and connects the app. Treat it like a password, because anyone with it can also stop the detector and power off the Pi |
| The **server address** and **Pi key** | For the next step |
| An **on/off link** | Optional, for a phone shortcut that tells you whether the Pi is running |

You can print them again at any time with `bash ~/Slot17/setup.sh server --show`.

The address it prints is the server's public internet address, which it looks up for you. If that's wrong, for example behind a router, give the right one: `bash ~/Slot17/setup.sh server --address 203.0.113.5`. It isn't remembered, so give it again with `--show`. Behind an HTTPS proxy: `bash ~/Slot17/setup.sh server --show --address https://your-server.example`.

**The server must be reachable from the internet on port 5732** (behind an HTTPS proxy, only the proxy's own port). The installer opens that port in `ufw` (Linux's firewall) if it's in use, but many hosting providers also have their own firewall in their web dashboard; allow incoming TCP on port 5732 there. To test, open the server address it printed with `/healthz` after it, for example `http://203.0.113.5:5732/healthz`, on your phone with Wi-Fi **off**: it should say `ok`.

<a id="step-3-set-up-the-car-computer"></a>

## Step 3: Set up the Pi

On the Pi (logged in as in step 1), run:

```bash
curl -fsSL https://github.com/efeorman/Slot17/releases/latest/download/install.sh | bash -s -- car
```

It installs everything and finds your receiver (with several plugged in, it asks which one). Then it runs the detector's own tests: one to two minutes on a Raspberry Pi 5, several on a Pi 4; they never open the receiver. After that it asks a few questions, and explains each one. **Enter takes the answer in capitals**, and a typing mistake gets another try:

| Question | Our advice |
|---|---|
| Save your phone's hotspot as a Wi-Fi network? | **Yes.** Type its name and password; the Pi then joins it by itself on every drive. Not asked when it is already saved. Using Bluetooth alone in the car? Then you can say no |
| Install updates by themselves? | **Yes.** It then installs new versions signed by the Slot17 team at a start; see [Updates by themselves](#updates-by-themselves) |
| Save recordings? | **No.** Alerts don't need them, and they take about 1 GB an hour, and up to 150 MB for every sighting you tap. Say yes to help find a fault; the app can turn it on and off later. See [Recording](#recording) |
| Do you have a display server to connect to? | **No** if you use Bluetooth alone: it then sets up with a [pairing code](#without-a-server). **Yes** if you have one from step 2: paste its address and the Pi key |
| Use Bluetooth to the app? | **Yes**: the app then gets everything straight from the Pi, also without internet. Say no if you'd rather the Pi weren't visible to Bluetooth scanners nearby, or what it sends readable by a phone nearby. It then asks for the name phones show (Enter keeps **Slot17**), and without a server for a pairing code (Enter: the Pi makes one and shows it, for you to type into the app). See [Bluetooth to the app](#optional-bluetooth-to-the-app) |
| Set up Pushover notifications? | Optional. You need a Pushover app token and user key |
| Start it now? | **Yes** |

It no longer asks to calibrate the receiver: the detector learns its frequency by itself ([The receiver's frequency](#calibrating-the-receiver)).

At the end it lists your choices as they are on the Pi. Updates keep them, and so does running the setup again: Enter keeps what you chose before. Recordings, Bluetooth and alerts also change in the app; for the rest see below.

From now on the detector **starts by itself every time the Pi gets power**. You don't need to log in again for normal use.

To see what is installed, without changing anything:

```bash
bash ~/Slot17/setup.sh car --check
```

**Changing a setting later.** `bash ~/Slot17/setup.sh car --help` lists every option. The detector runs as a background service (`tetra-detector.service`), which
`systemctl` starts and stops. The setup only runs with the detector stopped, and it asks again whether to start it.
Say no, or add `--no-start`: the receiver was already opened once in this power-up,
and a second opening can make it stop responding. The detector starts again at the next power-up. For example:

```bash
sudo systemctl stop tetra-detector.service
bash ~/Slot17/setup.sh car --bluetooth --no-calibrate --no-start
```

### Optional: a 4G stick instead of the hotspot

A 4G USB stick with its own SIM gives the Pi internet without your phone. The hotspot stays as the fallback: the Pi uses a wired network first, then the stick, then Wi-Fi. With Bluetooth you don't need either for the app; a stick then only adds what goes through the server, such as the web page and updates on the road.

We use a **ZTE MF833N**. A Raspberry Pi 5 can't use that stick as it comes, so it needs one more command, with the stick plugged in and the detector stopped:

```bash
bash ~/Slot17/setup.sh modem
```

It installs a USB fix made by someone else and a small check of ours that keeps the stick connected. That check switches the stick's data roaming on; to keep your own setting, see [MOBILE-MODEM.md](docs/operations/MOBILE-MODEM.md#what-the-setup-installs-part-2-keep-the-data-session-up-and-rank-the-route) before you run it. [MOBILE-MODEM.md](docs/operations/MOBILE-MODEM.md) explains both, what was tested, and what to know about other sticks.

- **Plug the stick into the other blue USB 3 port**, not next to the receiver on the same controller: each blue port of a Pi 5 has its own USB controller, and `lsusb -t` should show the receiver and the stick under different `Bus` lines. On the same controller, the receiver lost samples while the stick started, on three of four starts.
- **Leave the hotspot switched on for the first drives.** On our first drive the stick lost its mobile connection once for eight minutes, and with no hotspot the phone had nothing from the car for that time.

### Optional: Bluetooth to the app

Besides the display server, the Pi can talk to the app straight over Bluetooth. Since 1.6.0 (the recording switch since 1.14.0) that carries everything the app needs in the car: the alerts, the whole **Pi** tab with the Pi's health and setup check, and the app's buttons (sightings, stop, power off, the Pushover and recording switches, the Pi log and asking for a support package). So the app keeps working where **neither the phone nor the Pi has internet**. Setup asks about it (yes by default); `bash ~/Slot17/setup.sh car --bluetooth` or `--no-bluetooth` changes it later (see [Changing a setting later](#step-3-set-up-the-pi)), and so does the app.

- **In the app:** on a new install **Pair with Bluetooth** on the first page, otherwise **Pi > Connection > Bluetooth > Pair with Bluetooth**, with the Pi on and nearby, and its detector started: Bluetooth starts with it. Not in the phone's own Bluetooth settings: Slot17 asks for no pairing there. The first time, the app gets the Pi's key through the server (**Get the first key through your server**), so both need internet once (at home is fine), or from a [pairing code](#without-a-server); then the phone shows a list to pick it from. Pairing again later needs no server. The **Bluetooth** page also switches Bluetooth on and off on the Pi and renames it (with the phone connected, off and renaming go straight over Bluetooth; on goes through the server). **Pi > Connection > Network details** shows which route brought the matches first.
- **Needs:** Pi software 1.6.0 for almost everything; sending a support package straight to the team needs 1.12.0, and the recording switch 1.14.0 with app 1.16.0 (1.4.0 sends only the alerts and the detector's state), iPhone app 1.9.0 on iOS 18 or Android app 1.11.0, and a Pi with Bluetooth (every Raspberry Pi from the 3 on has it). Without a server: software 1.8.0, iPhone app 1.10.0 or Android app 1.12.0.
- **Measured** from a PC to our Pi: found in 0.2 s, connected in 0.9 s, 0 of 161 frames lost, round trip 79 ms. In another room, at −80 to −90 dBm, the PC saw it but could not connect: Bluetooth is for a phone in the car.

#### Without a server

Since 1.8.0 Slot17 needs no server at all. The app and the Pi share Bluetooth's key, made from a **pairing code** of 27 characters, such as `ABCD-EFGH-JKMN-PQRS-TVWX-YZ01-234`. The code never goes over the air. Whoever has it can set up a phone for this Pi, so keep it like a password.

1. **Make the code**, one of these:
   - **On the [setup page](https://slot17.cloud/setup/)**, with **Bluetooth only, no server**. It makes the code in your browser, puts it in `slot17.txt`, and shows it to type into the app: **Pair with Bluetooth**, **Code from the Pi**.
   - **In the app:** **Pair with Bluetooth**, **Make a code on this phone**. Copy or share it.
2. **On the Pi**, one of these:
   - With the ready-made image, write it in `slot17.txt` as `bluetooth_code=` before the first start, and leave `server` and `car_key` empty. The card removes the code once it is saved.
   - With the setup, say no to the display server. It then asks for the code. Press Enter instead to have it make one, and type that into the app under **Code from the Pi**.
   - Later, with the detector stopped (`sudo systemctl stop tetra-detector.service`), run `bash ~/Slot17/setup.sh car --bluetooth --no-calibrate --no-start` and type the code when it asks. Enter keeps the key the phones already use.
3. **In the app**, tap **Pair** with the Pi on and nearby, and pick it from the list. With a code made on this phone there is nothing to type: on an iPhone tap **Pair with the code on this phone**, on Android just **Pair**.

A second phone types in the same code: the app shows it again under **Pi > Connection > Bluetooth > Pairing code, or pair again**, and the Pi with `python3 ~/Slot17/p0/bluetooth_config.py --show-code`. A new code replaces the key, so every phone and the Pi then need the new one.

**What you have then:** the alerts, the Pi tab, sightings, stop, power off, the Pushover and recording switches, the setup check and the Pi log, in the car and without internet. Updates still install by themselves when the Pi starts with a network, such as your home Wi-Fi or a hotspot. They then come straight from the newest [release](https://github.com/efeorman/Slot17/releases), signed as always.

**What a server adds:** the web page and watching from elsewhere, drive reports, the Pi's log every ten minutes, support packages on your own server (one for the Slot17 team also goes without a server), and the apps' notice of a new version. Without a server, look at the [releases](https://github.com/efeorman/Slot17/releases) or the Discord for that. Without internet the Pi also can't set its clock, because a Raspberry Pi keeps no time without power (unless a Pi 5 has its clock battery). Detection works the same, but the times in its own recordings are then off. Sightings keep the phone's time.

#### Bluetooth or the server?

Use both when you have a server (Bluetooth is on by default): a match that comes both ways beeps once, and an action that gets no answer over Bluetooth within 8 s also goes through the server.

| | Bluetooth | Display server |
|---|---|---|
| **Internet** | Not needed | Needed by the Pi and the phone |
| **Speed** | Round trip 79 ms (measured from a PC) | 0.18 to 0.28 s per push usually, then up to 0.25 s until the phone picks it up; 2.8 s or more in 1 minute of 10; nothing for minutes when the car's mobile connection drops |
| **Range** | The car: the phone must be near the Pi | Anywhere with internet |
| **Who can watch** | Phones with the app, set up for this Pi | The app and the web page, on several phones and computers at once (8 live), also at home |
| **What it carries** | Alerts, the Pi tab, sightings, stop, power off, the Pushover and recording switches, the setup check, the Pi log, asking for a support package | All of that, plus switching Bluetooth on, the Bluetooth key, the web page, the drive report with the Pi's figures, the Pi's log every ten minutes, support packages, and the signed updates for the Pi |
| **Set-up** | A pairing code, or the server once, for the key; an iPhone needs iOS 18 | The private link |
| **Privacy** | Signed, not encrypted: a phone nearby that connects can read what the Pi sends; the Pi is visible to Bluetooth scanners nearby, under its name, whenever Bluetooth is on. See [Security](#security) | A hosted server uses HTTPS; a server of your own uses plain HTTP |

Without internet in the car you therefore miss the web page and anyone watching from elsewhere, the Pi's part of the drive report, and support packages (make those at home). Updates come when it starts with a network, such as your home Wi-Fi.

[BLUETOOTH.md](docs/design/BLUETOOTH.md) explains how it works, the frames, the key and what each phone does.

### Optional: a screen on the Pi

A screen attached to the Pi (for example an HDMI touchscreen in a Pi case) can show the display page full screen from the moment the car powers it. It is served by the Pi itself: no server, internet or phone in between, so it is faster than a phone and works without signal. It opens in drive mode at every power-up, with one bar for the strongest channel or three for the three strongest, whichever was last chosen on it.

It needs no display server (since 1.8.0): the part that feeds the screen is installed with it. With the detector stopped:

```bash
bash ~/Slot17/setup.sh car --screen --no-calibrate --no-start      # off again: --no-screen instead of --screen
```

How it works, and what to watch for if the receiver goes in the same case: [CAR-SCREEN.md](docs/design/CAR-SCREEN.md).

## Step 4: Install the app

There is an app for iPhone and one for Android. Without either, open your private link in any browser and tap **Start**.

### iPhone

Apple only allows App Store apps to be installed normally, and Slot17 isn't in the App Store, so you sign it yourself.

1. **Download the app file.** On the [latest release](https://github.com/efeorman/Slot17/releases/latest), download **Slot17.ipa**.
2. **Sign and install it** with one of these:

| Option | Cost | How long it keeps working | How |
|---|---|---|---|
| **[Signulous](https://www.signulous.com)** | $19.99 a year per iPhone | A year | Register your iPhone on [signulous.com/register](https://www.signulous.com/register), ideally by opening that page in Safari on the iPhone and choosing **Link this device**. Install the profile it gives you. Then upload **Slot17.ipa** with Signulous's own-app signing and install it, following their current instructions |
| **[Sideloadly](https://sideloadly.io)** | Free, with a normal Apple ID | 7 days; Sideloadly can sign it again by itself before then (its auto-refresh) | On Windows, first install the **web versions** of iTunes and iCloud that Sideloadly's page links to, not the Microsoft Store ones. Install Sideloadly on Windows or a Mac, connect the unlocked iPhone with a cable and trust the computer, drag **Slot17.ipa** onto Sideloadly, sign in with your Apple ID and press **Start**. Then allow your Apple ID under **Settings > General > VPN & Device Management** |

We used Sideloadly at first and use Signulous now (since app 1.5.1). With Signulous the sighting widget's App Group gets a name of Signulous's own; the app finds it by itself. Signing services like it depend on Apple's certificates, which Apple can revoke.

3. **On iOS 16 and newer, turn on Developer Mode** if the iPhone asks: **Settings > Privacy & Security > Developer Mode**, then restart.
4. **Open Slot17.** The first time it asks for your language. Then tap **Use a private link** and paste the link from step 2. It's stored in the iPhone's Keychain. No server? Tap **Pair with Bluetooth** instead: [Without a server](#without-a-server). **Try the demo** shows the app with sample signals.
5. **Set up Bluetooth** as well (optional, iOS 18): **Pi > Connection > Bluetooth > Pair with Bluetooth**, then **Get the first key through your server**, with the Pi on and nearby, and pick it from the list. From then on the app also works in the car without internet; see [Bluetooth to the app](#optional-bluetooth-to-the-app).

### Android

1. **Download the app file.** On the [latest release](https://github.com/efeorman/Slot17/releases/latest), open **Slot17.apk** on the phone.
2. **Install it.** Android asks once whether your browser or file manager may install apps; allow it for this one install. The app is signed with our own key, so later versions install over it and keep your settings.
3. **Open Slot17.** The first time it asks for your language. Then tap **Use a private link** and paste the link from step 2. No server? Tap **Pair with Bluetooth** instead: [Without a server](#without-a-server). **Try the demo** shows the app with sample signals.
4. **Allow notifications, then tap Settings > Screen and battery > Allow unrestricted use.** It keeps a notification while it listens, which lets it play the beeps with the screen off. Some phones (Samsung, Xiaomi, Huawei) also need battery optimisation turned off for Slot17 in the phone's own settings.
5. **Set up Bluetooth** as well (optional): **Pi > Connection > Bluetooth > Pair with Bluetooth**, then **Get the first key through your server**, with the Pi on and nearby. Allow **Nearby devices**, and keep Location on while the phone looks for it. From then on the app also works in the car without internet.

It does the same as the iPhone app; [android/README.md](android/README.md) lists where it differs (a notification instead of the Live Activity, Quick Settings tiles instead of Control Center controls).

**In Android Auto** an urgent beep also shows as a message from Slot17, which Android Auto reads out; say "police", "ambulance", "fire" or "nothing" to mark what you saw. Because the app isn't from Google Play, Android Auto only shows these with **Unknown sources** on: in the Android Auto settings on your phone, tap **Version** 10 times, open **Developer settings** from the menu and tick **Unknown sources**. You can answer in the app's language. To switch the messages off: **Settings > Notification and car > Urgent messages in the car**.

### Languages

Since 1.15.0 both apps come in 31 languages: English, Dutch, German, French, Italian, Spanish, Catalan, Portuguese, Danish, Swedish, Norwegian, Finnish, Icelandic, Estonian, Latvian, Lithuanian, Polish, Czech, Hungarian, Romanian, Bulgarian, Greek, Croatian, Slovenian, Serbian, Macedonian, Russian, Arabic, Hebrew, Traditional Chinese and Indonesian. The app follows the phone's language, and English where it doesn't have that one. A new install asks once, at the first start; later you change it under **Settings > Language**. The app's log stays in English, so whoever helps you can read it.

A wrong or odd word? Tell us in the Discord, or correct it yourself: [BUILD.md](docs/BUILD.md#the-apps-languages) says how.

## Daily use

1. **Start the car.** The Pi powers up, joins your phone's hotspot and starts listening by itself. Keep your hotspot on, unless you use Bluetooth alone; then the phone only needs to be in the car.
2. **Open the Slot17 app once, then lock the phone.** iOS doesn't let an app start sound from the background, so opening it is what arms the sound. On CarPlay you hear it through the car, and a Live Activity shows the status. On Android the app keeps a notification while it runs and the sound follows the phone's audio, over Bluetooth or Android Auto.
3. **Strong signals give a sound:** a chime at 35 dB above the background (dB here says how much stronger the burst is than that channel's usual noise), and an urgent beep at 50 dB. The apps and the web page take these levels from your display server; a level you change in an app (**Settings > Signal levels**) or in the web page's Settings stays yours. The Pi's own screen doesn't read the server's settings: it uses 35 and 50 dB, or what you set in its Settings. These are signal strengths, not distances.
   - **A radio in a call** (normal bursts on every TETRA frame, which is what speech or a data call looks like) gets a soft, lower two-note tone from 18 dB, below the chime level. It is traffic on that channel; it says nothing about who or how far.
   - The meters also say **Getting stronger** (on the web page **rising**) when a channel's newest match is at least 6 dB above the weakest of the last minute and the strongest so far. Louder is not nearer: a radio sets its power by its own mast.
   - **An aircraft** (1.8.0): a match on channels L190 to L199 is marked. The apps show a small aircraft and the words **Aircraft channel**; the iPhone's Live Activity, the web page and drive mode show a helicopter, in blue. Those channels are set aside across Europe for emergency services' aircraft (384.750–385.000 MHz), and above about 150 m a helicopter's radio uses only them, so a match there often comes from the air. The channel alone doesn't say who sent it or how far away, and a helicopter landing or low over the road uses the normal channels and looks like any other radio. **Settings > Sounds > Aircraft channels** in the apps, or **Sound for aircraft** in the web page's Settings, switches their sound off; they still show.
4. **If you have a passenger, mark what you see** with the buttons under **What I saw** on the app's Live tab, including vehicles that gave no alert. That is the only way to learn what Slot17 misses.
5. **Park and switch off.** Cutting the power is fine; [POWER-LOSS.md](docs/operations/POWER-LOSS.md) explains what that keeps.

**The app has four tabs** (since 1.15.0):

| Tab | What is there |
|---|---|
| **Live** | The strongest signal, the ones after it, the last sound, **Mute 30 s** and the buttons for what you saw. Turn the phone sideways for large bars |
| **History** | **Sounds**: every alert, with the sound it made or the reason it stayed silent. **What I saw**: your own notes, and how they compare with the sounds |
| **Pi** | What needs attention, with what to do about it; all checks, the connection, the Pi's health, a recording, the logs, **Get help**, stop and power off |
| **Settings** | Sounds, signal levels, notifications and faults, language, screen and battery, the lock screen or notification and the car, location, the demo, and updates |

The **i** button at the top of most pages explains what is on them.

**The web page** (your private link in any browser) has the app's sections: Live, Sightings, Pi, Logs and Settings. Tap **Start** once so it may play sounds. There, and on the Pi's own screen, the Pi is called **Car computer**. **Drive mode** (the steering-wheel button) is one glance for a car mount: the strongest channel in large figures with its bar, or with **3 bars** the three strongest channels, and large I saw buttons. That browser remembers the mode and the bars.

**Where you drove:** with location allowed and **Save where I was** on (the default), the app sends your route and sightings with the drive's data to your display server, for the drive report. Switch it off under **Settings > Location**; the alerts work the same. Places never go into the app's log.

The app's **Pi** tab can stop the detector, power off the Pi, run its setup check, collect its log and make a support package. With Bluetooth these work without internet too, also when the detector stopped by itself. Only a support package needs internet on the Pi, and one for the Slot17 team on the phone too, so make it at home. It can't start the detector again, on purpose: starting stays with the next power-up.

## Updating

With the ready-made image, or if you said yes to it in the setup, the Pi updates itself: see [Updates by themselves](#updates-by-themselves). By hand: run the same line as in step 2 or 3 again. It downloads the latest release and keeps your keys, settings, calibration and recordings. A hosted server from us is updated by us; you don't have to do anything for it.

On the Pi, stop the detector first:

```bash
sudo systemctl stop tetra-detector.service
curl -fsSL https://github.com/efeorman/Slot17/releases/latest/download/install.sh | bash -s -- car --no-calibrate --no-start
```

That keeps the receiver closed until the next power-up: it was already opened once in this one, and a second opening
can make it stop responding.

To update the iPhone app, download the new **Slot17.ipa** and install it the same way as before. The Android app updates itself: **Settings > About and updates > Download and install**, and Android asks you to confirm.

**You hear about updates by yourself.** Every 6 hours the display server asks GitHub which Slot17 release is the newest (only the public release page is asked for; nothing about your server or car is sent). The app then says so in **Settings > About and updates** for a new app, and under **Pi > Health** for new Pi software; the web page says it at the bottom. If you allowed the app's fault notifications, you also get one notification per new version. To turn the check off, set `"release_check": false` in the server's `config.json`; the server then also stops fetching signed updates for your Pi, so leave it on if the Pi updates itself through your server; a fork can point it at its own repository with `"release_repo": "owner/name"`.

### Updates by themselves

From 1.3.1 the Pi can install new versions by itself, at its next start, so you don't have to connect to it. The setup asks (say yes, the default) and then puts the Slot17 team's public key on the Pi (`deploy/slot17-release-key.pub` becomes `~/.config/slot17-release-key.pub`). The Pi then takes only software signed with the team's key.

- **Where it comes from:** each release on GitHub carries the signed update (`slot17-update.json` and `slot17-update.tar.gz`). A server set up with 1.3.1 or later copies it into its `release/` folder (`"release_updates": true` in its `config.json`; set it to `false` to stop that), and so does a hosted server. An older server you set up yourself needs that line added.
- **How it works:** the Pi asks the server for it (without a server, the newest release on GitHub) at each start (if it already has a network) and a few times during a drive. When the check at a start fails, it waits up to 90 seconds for a network and fetches the fix for its next start (from 1.9.9). It checks the signature, tests the new software in a copy (without the slowest tests, which ran before the release), and only then replaces the files, before the receiver is opened.
- **What it protects against:** the server holds no signing key, so neither the server nor anyone on the network can supply software. An older release is refused. A release that fails its tests is rejected and the installed software stays. A power cut during the replacement is finished at the next start.
- **What it replaces:** `p0/`, `tests/` and `display/display_publisher.py`. Never your calibration or channel files, and never the service files.
- **Where you see it:** the app shows the installed version under **Pi > Health**, and the Live Activity says "Updated to …" for a few minutes after an update, or that one failed.

Turn it off with `bash ~/Slot17/setup.sh car --no-updates --no-calibrate --no-start`, with the detector stopped. With your own fork, put your own public key there instead (64 hex characters, Ed25519) and sign your releases yourself; `p0/update.py` describes the format (`manifest.json` plus the files in a signed tar.gz, described by `release.json`).

### Slower and faster computers

The detector checks candidates on several threads at once and chooses how many from the computer it runs on, leaving one core free for the receiver:

| Cores | Checking threads |
|---|---|
| 1 or 2 | 1 |
| 3 | 2 |
| 4 (Raspberry Pi 4 and 5) | 3 |
| 5 or more | 4 |

It prints its choice at start, and `confirm_workers` in the heartbeat shows what the last window used. You don't have to set anything. To choose yourself, add `--check-threads N` to the end of the `ExecStart` line of `tetra-detector.service`, or set the environment variable `SLOT17_CHECK_THREADS`:

```bash
sudo systemctl edit tetra-detector.service
```

```ini
[Service]
Environment=SLOT17_CHECK_THREADS=2
```

- **Fewer threads cost nothing in correctness.** What doesn't fit in a window's time counts as unchecked. Fewer threads only mean more candidates unchecked when the band is busy or full of interference.
- **Checking is cheaper since 1.2.6.** Cutting one channel out of the band now takes two short filter stages instead of one long one, which halves the time of a check on a PC with exactly the same results; the recogniser tries 8 symbol timings instead of 4, which finds more weak bursts.
- **Interference bursts are checked last.** When one burst of interference lights up many channels at once, those candidates are checked after all the others, in whatever is left of the window's time. The ones not reached count as unchecked (each one is written down only with recording on).
- **A channel recognised in the last minute is checked first**, interference or not.
- **If the receiver drops samples**, checking goes back to one thread by itself. After five minutes with no further loss the threads come back. Lost again after that, the wait doubles, up to 40 minutes; after an hour without loss it is five minutes again.
- **"Degraded" is about now.** Lost samples show as degraded when they add up to a second within ten minutes, or happen at three moments in that time; smaller losses are only counted. It stops showing two minutes after the last loss that mattered. Other faults that only count (a skipped window) stop ten minutes after they last grew. Either stays up to an hour when it keeps coming back. `setup.sh doctor` and the session's summary still list it, and the summary's `losses` holds the computer's temperature, power state and load at each of the last 20 losses.
- **Except in the first minute.** Samples lost in the stream's first 60 s (while a 4G stick on the same USB controller starts, in our car) are counted as `startup_dropped`, don't mark the session degraded and leave the threads alone. Set `SLOT17_STARTUP_GRACE_S` to change the 60 s; 0 counts every loss from the first second.
- **Fewer idle radios on the screen** (optional): idle radios show silently from 10 dB. `SLOT17_STANDBY_SHOW_DB=25` as an `Environment=` line of `tetra-display-publisher.service` shows only strong ones (10 to 25). Sounds don't change with it.
- **Measured:** on a four-core Raspberry Pi 5, three threads check 2.2 times as much as one.

## Troubleshooting

| Problem | What to do |
|---|---|
| An LNA that takes its power up the antenna cable gives **no signal, or less than without it** | Slot17 switches the receiver's bias-T off at every start, also after `rtl_biast -b 1`. Since 1.9.17 `"bias_t": true` in `~/.config/slot17-receiver.json` switches it on; see [Getting more out of the antenna](#getting-more-out-of-the-antenna) |
| `ssh: Could not resolve hostname slot17.local` | Your computer and the Pi must be on the same network. Wait two minutes after power-up. Then use its address instead of `slot17.local`: your router's or hotspot's list of connected devices shows it, or `hostname -I` on the Pi with a keyboard and screen |
| After updating itself to 1.9.3 or 1.9.4 the Pi **no longer starts the detector** and the app hears nothing from it; `journalctl -u tetra-detector.service` shows `FAIL: test_the_service_budget` | A start-up check read `deploy/tetra-detector.service`, which updates never replace. 1.9.8 fixes it. On the Pi, run once: `sed -i 's/^TimeoutStartSec=.*/TimeoutStartSec=600/' ~/Slot17/deploy/tetra-detector.service`, then `sudo systemctl start tetra-detector.service` or switch the Pi off and on. With the detector running again, it updates as usual. From 1.9.9 on, a Pi whose start check fails fetches the fix by itself, and from 1.9.10 the app and the doctor say which check failed |
| On a Raspberry Pi 4, `slot17-setup.log` says **the checks failed** and names real-time checks such as `test_bursts_across_both_halves_are_recognised` | The images of 1.9.1 and 1.9.2 stopped when a real-time check didn't keep up, although nothing was wrong. Over SSH, run the install line: `curl -fsSL https://github.com/efeorman/Slot17/releases/latest/download/install.sh \| bash -s -- car`. It installs the newest release, which says so and goes on. Or write the newest image |
| The setup says **real-time check(s) didn't keep up** | The Pi is slower than those checks expect (they are set for a Raspberry Pi 5), or it slowed itself down: a note under **Checking this machine** says so if it lacked power or ran hot. Slot17 installs and runs anyway; in busy moments it may check fewer candidates in time. A Pi 4 wants its own 5.1 V 3 A supply, a Pi 5 5 V 5 A, and both some cooling |
| On a Raspberry Pi 4 with two RTL-SDRs the detector **stopped about a minute after every start** (`AnalysisFailure`) | Before 1.9.6 the Pi 4 couldn't keep up with joining the two sticks, lost a little of every stretch and so analysed nothing. Since 1.9.6 the Raspberry Pi 4 mode passes over what it can't keep up with and analyses the rest, since 1.9.7 it does the same work in about half the time, and since 1.9.14 it no longer joins the two sticks, which took a Pi 4 more than a whole core; the doctor's **Speed** line says how much of the time. A Raspberry Pi 5 analyses all of it. `"slow_computer": true` or `false` in `~/.config/slot17-receiver.json` turns the mode on or off on any computer |
| The setup stops with **another detector already owns this runtime lock** | The detector was starting, or the Pi's first start was still installing, while the setup ran its checks. Stop the detector with `sudo systemctl stop tetra-detector.service`; if `/boot/firmware/slot17-setup.log` doesn't end with a line starting `== done` yet, wait for the first start. Then run the setup again. Since 1.9.4 the setup and the install line say so before they begin |
| The ready-made image set nothing up | Read **slot17-setup.log** on the card's **bootfs** drive: it says what the first start did and why it stopped. The usual causes: no username and password (in Imager or in `slot17.txt`), a Wi-Fi password of the wrong length (8 to 63 characters), or an SDRplay receiver without `sdrplay_licence=accepted`. Correct `slot17.txt`, then cut the power and plug it back in (not a reboot); a Wi-Fi password written there later is saved again at the next start |
| A screen on the Pi says **My IP address is 127.0.1.1** | Raspberry Pi OS's login screen shows the Pi's own address until it joins a network, and 127.0.1.1 is that: it isn't on Wi-Fi or a cable yet. Lines like **Completed socket interaction for boot stage final** are Raspberry Pi OS's own setup finishing, nothing wrong. Check the Wi-Fi name and password, and that the network is in range; `slot17-setup.log` says which networks the card saved. A network cable to your router works meanwhile |
| Imager shows no settings (username, Wi-Fi) for the image | Imager 2 offers its settings only for an image from a list, not for a file you chose with **Use custom**. Add Slot17's list to Imager (step 1), or write the file as it is and put your username, password and Wi-Fi in `slot17.txt` |
| A browser can't open the Pi's address (`:5732`, `/healthz` or another port) | That is as it should be: the Pi serves no web page. From the network, only SSH answers. It sends to your server, and the app reaches it through the server or over Bluetooth. `http://ADDRESS:5732/healthz` checks **your own server** (option B), with that server's address. To check the Pi, log in with SSH and run `bash ~/Slot17/setup.sh doctor`; `cat /boot/firmware/slot17-setup.log` says what its first start did. Its own screen page (`--screen`) is on that computer only: from yours, `ssh -L 5733:127.0.0.1:5733 yourname@slot17.local`, then open `http://localhost:5733` |
| Someone helping you needs your logs | In the app: **Pi > Get help**. Choose a quick check, one drive or everything from a drive, and who gets it, then **Review and send**; the Pi makes one zip with a plain report, the setup check and the logs, without keys or passwords (under 1 MB for the quick check). Sent to the Slot17 team, you get a code to tell them, and it is deleted after 30 days. Sent to your own server, you can share it with anyone. Without the app, run `bash ~/Slot17/setup.sh logs` on the Pi. [SUPPORT.md](docs/operations/SUPPORT.md) explains the choices |
| You don't know where to start | On the Pi, run `bash ~/Slot17/setup.sh doctor`. It only looks, changes nothing, and gives one verdict per part: receiver, service, detector, network, clock, server, power, storage, settings. The first problem it lists is usually the cause of the others. On your own server, `sudo bash ~/Slot17/setup.sh doctor server` |
| The app says **Connection lost**, or the web page **No data from the car** | Is the hotspot on, and did the Pi join it? With your own server: is port 5732 open? With a hosted one, `/server info` in the Discord says when the Pi last sent something. On the Pi, `bash ~/Slot17/setup.sh car --check` shows what is set up. With Bluetooth set up and the phone in the car, the app stays live over Bluetooth even then |
| The phone can't open the private link | A hosted server: check `/server info` in the Discord. Your own server: its port 5732 isn't reachable from the internet. Open it in your hosting provider's firewall, and check the address with `bash ~/Slot17/setup.sh server --show` |
| **Receiver input very low**, or **Very little signal** in the app | The receiver hears almost nothing. Check that the antenna is screwed in. A quiet place can also cause it, and indoors this message is normal |
| The detector didn't start | Read why with `journalctl -u tetra-detector.service -n 40 --no-pager`. **Don't keep restarting it**: if the Airspy stopped responding, unplug it, plug it back in, and cut the Pi's power and plug it back in |
| The 4G stick's light is red, or the app has no data while the stick is in | The stick has no mobile connection. Slot17 asks it to reconnect every 30 seconds and says what the stick reported: `journalctl -u slot17-modem.service -b \| grep modem:`. If the light stays red for minutes with good coverage, pull the stick out and put it back; with a hotspot switched on, the Pi uses that meanwhile |
| The app feels slow, or you want to know which network the Pi is on | In the app, **Pi > Connection** shows which route it uses and how the Pi reaches the internet (4G stick, hotspot or cable). **Network details** there has the phone's round trip to the server, the Pi's upload times over the last minute, and for the stick its signal (from -90 dBm is good, under -105 weak) and whether data roaming is on; the iPhone app also shows the stick's signal quality and its own ping to the server |
| **Undervoltage** or **throttling** warnings | The power supply or cooling is too weak. Check on the Pi, with the engine running: `vcgencmd get_throttled` (`0x0` is fine; `0x1` is undervoltage now, `0x4` throttled now, `0x8` too hot now; the same with `0x10000`, `0x40000`, `0x80000` means since power-up), `vcgencmd measure_temp`, and on a Pi 5 `vcgencmd pmic_read_adc EXT5V_V` (about 5.1 V is good, under 4.8 V is too low). Put the Pi on the charger's main port with nothing else on that charger; if it still says undervoltage, use a 12 V to 5 V 5 A converter (see [What you need](#what-you-need)). For heat: a case with a fan, out of the sun |
| No sound on the iPhone | Open the app again, because iOS needs that to start the sound. Check the volume and **Settings > Sounds** in the app; **Hear a sound** there plays each one. **History > Sounds** says why each alert did or didn't make a sound |
| `setup.sh doctor` says the frequency is **not learned yet** | The detector learns it from strong matches during a drive: at least 20 bursts of 15 dB or more, on 3 channels. Until then it uses what it had (0 ppm on a new install), and detection works. A quiet road may need a longer drive. If it stays unlearned after several drives with matches, the receiver may be more than about 8 ppm off: see [RECEIVERS.md](docs/design/RECEIVERS.md). To forget what it learned, stop the detector and delete `~/Slot17/p0/calibration.learned.local.json`. A calibration made by hand and the RTL sticks' own corrections stay |
| The storage is full | Turn recording off: `python3 ~/Slot17/p0/recording.py off`. Old recordings are never deleted automatically. Below 5 GB free the Pi stops recording and writes much less to its log (from 1.8.2), so it keeps detecting, but delete old folders in `~/Slot17/captures/` |
| Bluetooth: **A different Pi answered**, or it never connects | In the app, **Pi > Connection > Bluetooth > Pairing code, or pair again**, then **Pair again**, with the Pi on and nearby. On the Pi, `bash ~/Slot17/setup.sh doctor` has a Bluetooth line. On Android, allow **Nearby devices** for Slot17, and switch Location on while setting up |
| Bluetooth: the setup or `slot17-setup.log` says **no Bluetooth adapter found**, on the ready-made image or Raspberry Pi OS Lite | Lite lacks packages Bluetooth needs; the image and the setup add `python3-dbus` and `python3-gi` since 1.9.4, and `pi-bluetooth` since 1.9.5. Over SSH: `sudo apt install python3-dbus python3-gi pi-bluetooth`, then `sudo systemctl stop tetra-detector.service` and `bash ~/Slot17/setup.sh car --bluetooth --no-calibrate --no-start`, and type the pairing code from the app (or press Enter for one to type into the app). Then delete the `bluetooth_code` line from `slot17.txt` if it is still there |
| Bluetooth: the phone asks to **pair**, or to confirm a code, at every connection | On the Pi, with the detector stopped (`sudo systemctl stop tetra-detector.service`), run `bash ~/Slot17/setup.sh car --bluetooth --no-calibrate --no-start` once (since 1.5.1 it stops the Pi from asking phones to pair), then forget the Pi in the phone's own Bluetooth settings. The app's Bluetooth page says when this is still needed |
| Bluetooth: you paired in the phone's Bluetooth settings or with `bluetoothctl`, and **no code comes from the Pi** | Slot17 asks for no Bluetooth pairing, so no code ever comes there. Forget the Pi in the phone's Bluetooth settings (on the Pi: `bluetoothctl remove` and the phone's address). The pairing code goes into the app and into the Pi's setup ([Without a server](#without-a-server)); then **Pair** in the app finds the Pi by itself. Phones find the Pi only once its detector runs: after its start-up checks, a minute or so, several minutes on a Raspberry Pi 4 after an update. The Bluetooth line of `bash ~/Slot17/setup.sh doctor` says when it isn't on the air yet |

## Recording

The Pi writes down the matches, idle radios, sightings and faults of every drive. Saving more than that is **off unless you turn it on**: the bursts themselves, every candidate that was refused and four measurements a second. You need it only to study signals or to help find a fault. It makes no difference to what is recognised or how you are alerted.

In the app (1.16.0 or newer): **Pi > Recording > Save recordings on the Pi**. With a display server of your own, update that server to 1.14.0 too, or the switch can stay grey, also over Bluetooth. Without the app, on the Pi:

```bash
python3 ~/Slot17/p0/recording.py on      # or off, or status
```

Run it as the user the detector runs as, without `sudo`. A running detector follows in about ten seconds and doesn't restart. `bash ~/Slot17/setup.sh recording on` does the same on an installation made with 1.14.0 or later: an update doesn't replace `setup.sh`.

With recording off everything in the app stays: the alerts, the **History** page and the buttons for what you saw. A tap on **Police** keeps its time and note, without the radio samples around it, and the app says so at the note. **Save a recording now** on the web page and on the Pi's screen then saves only a note too. With it on, the Pi saves up to 3 s before and after the tap (144 MB with an Airspy), at most once every 10 seconds, if the tap reaches it within 5 seconds; nothing from before you turned recording on is ever saved. Turn it on before a drive you want to study, or when someone who helps you asks for it.

## Reading a session

Each detector run gets a folder in `~/Slot17/captures/`. **The folder name uses the clock from before the Pi had internet, so it's often wrong.** A Raspberry Pi keeps no time without power (unless a Pi 5 has its clock battery), so use `corrected_start_utc` in `session-time.json` instead. That file is written once the clock was set from the network during the drive. Without it, for example on a drive with no internet, the exact start isn't known: order events by their seconds since the start.

| File | What it holds |
|---|---|
| `session.json` | Settings, software versions and file fingerprints |
| `session-time.json` | The corrected start time |
| `events.jsonl` | Matches, idle radios, your marks and failures. With recording on also every refused candidate and the signal and computer health |
| `recordings.jsonl` | Whether each recording was really saved |
| `w…-ch….c64` and `.json` | With recording on: short recordings of the bursts heard, which can be replayed |
| `summary.json` | Totals and errors, rewritten every 30 s. `"final": false` means the detector didn't finish cleanly, usually because the power was cut |

**What `confirmed` means in `events.jsonl`:**

| Value | Meaning |
|---|---|
| `true` | The TETRA training pattern was recognised |
| `false` | It wasn't found in the parts tested; see `confirmation_coverage` |
| `null` | Not checked, or an error |

Since 1.10.0 there are also `pulse` events: the 2-millisecond pulse that a radio sends every 4 seconds while it's switched on but not talking. It has no training pattern, so it's never `confirmed`. Since 1.11.0 a pulse event also says which radio it belongs to (`train`, `train_pulses`, `train_s`), how many such radios are on its channel (`radios`) and whether they are getting louder (`trend`), and `followed` when it was found by looking where that radio's next pulse was due. The apps show such a channel in violet as **Idle radio**, without a sound unless you choose one under **Settings > Sounds > Idle radios**; the web page calls it **standby**, with the choice under **Sound for radios on standby**.

A match also says which rule made it, in `matched_burst.rule`: `standard`, or `weak` for a burst too noisy for the standard modulation limit whose training pattern still fits (a stricter fit is asked of the noisiest ones), or since 1.2.7 `coherent` for a burst whose training pattern fits the word's own symbols though the step-by-step test refused it. Every inspected burst also records its `coherent_correlation` (those that didn't match only with recording on). How false matches are prevented and tested is in [FALSE-MATCHES.md](docs/design/FALSE-MATCHES.md). Weak matches are usually far below any beep level; they show on the meter and in the records.

Since 1.2.6 every match also says `band_edge`: true for channels 0–2 and 196–199, the three and four channels at the two ends of the receiver's 5 MHz, examined only since 1.2.6. A strong signal just outside 380–385 MHz could in principle fold onto them, so they can be counted apart.

Since 1.2.5 a match also carries `matched_burst.carrier_hz`: the burst's carrier offset measured over the whole burst, and `carrier_noise_hz`, its uncertainty. From about 15 dB it is good to 0.3 to 2 Hz, where the older `residual_offset_hz` (training pattern only) scatters by tens of Hz. It decides nothing about a match. Since 1.9.2 the strong ones teach the detector the receiver's frequency error ([The receiver's frequency](#calibrating-the-receiver)). Our receiver's own frequency drifts by 37 to 124 Hz over a drive, so compare values within minutes, not between drives.

Most unchecked candidates are one short burst of interference seen on every channel at once. `unchecked_own_burst` in the heartbeat and `summary.json` counts the ones that matter: candidates holding a burst at a moment of their own that was never looked at. It should stay at or near zero.

**The Pi's log.** It loses power with the ignition, so it can't send a log when a drive ends. The server asks it for one two minutes into a drive and every ten minutes after, and keeps them next to the app's logs (`pi-….log`).

To replay a recording on a computer that isn't capturing:

```bash
python -B p0/examine.py captures/SESSION_FOLDER/w00000001-ch104.c64
```

### The drive report

When the app sends a drive's data to the server (by itself, a few minutes after the car stops, or by hand), the server writes a report beside it: matches and sounds, the delay from burst to phone, your sightings with what was heard around them, speed, and from the Pi's logs the session's counters, the noise floor, how the uploads went and the 4G stick's signal. It is in the app under **Pi > Logs > Your server**, and in the server's `logs` folder as `report-…`.

### Did the beeps help? The scorecard

The app uploads each drive's matches, beeps, sightings and route to the server. The scorecard reads those uploads and shows how many of the emergency vehicles you marked had a beep before them, how many didn't, and how many beeps had no vehicle marked around them:

```bash
python scripts/scorecard.py path/to/the/servers/logs --out SCORECARD.md
```

It also shows how often an ordinary moment has a beep before it. If that number is close to the number for your sightings, the beeps aren't telling you anything. **Only sightings marked independently of the beeps count**, so have a passenger mark every emergency vehicle they see, beep or not. A mark made because a beep made you look proves nothing. Test taps can be left out with `--exclude 2026-11-11T19:54:04Z`.

### Getting more out of the antenna

Every dB the band's quiet level rises is a dB of reach lost, and in a car it is usually the car's own electronics that raise it. The app shows two figures for this under **Pi > Health**:

- **Noise floor:** the quiet level now, and how far it is above your receiver alone. To get the second part, read the floor once at home with the antenna hearing nothing, and put that number in the server's `app-config.json` as `"floor_quiet_db"` under `"display"`.
- **Interference, last minute:** the share of the detector's windows in which the whole band lit up at once.

Parked with the ignition on, change one thing, wait a minute and read the floor: move the antenna away from the Pi, the phone and the chargers; unplug a charger; add ferrites to the receiver's USB lead and the power lead. What lowers the number is worth keeping.

**An LNA (preamplifier)** helps most at the antenna, before the cable loses signal, and more with an RTL-SDR than with an Airspy or RSP. It amplifies strong signals outside the band as well, so turn the receiver's gain down by about as much as the LNA adds (for a pair of RTL-SDRs `"tuner_gain_db10"` in the `"gain"` of `~/.config/slot17-receiver.json`, in tenths of a dB), or choose one with a filter. An LNA with its own power works as it is. One that takes its power up the antenna cable needs the receiver's bias-T, which Slot17 switches off at every start unless that file says `"bias_t": true`, for example `{"kind": "rtlsdr2", "bias_t": true}` (since 1.9.17; for the pair also per stick, `"bias_t": {"a": true, "b": false}`). Restart the detector afterwards; `bash ~/Slot17/setup.sh doctor` shows a **Bias-T** line while it is on. Never switch it on with an antenna or splitter that shorts DC on that cable.

## Tests

The detector's tests run on any computer with Python 3.10 or newer, without a receiver; the table says where a check needs Linux or more. The tests use saved and generated signals and fake hardware. They never open a receiver or send a real message.

```bash
git clone https://github.com/efeorman/Slot17.git
cd Slot17
python -m venv .venv
source .venv/bin/activate      # on Windows: .venv\Scripts\activate
pip install -r requirements-dev.txt
python -B p0/preflight.py --offline --tests
```

You should see `OK` and `"offline_preflight_pass": true`. Tests that couldn't run are listed under `tests_skipped`; without the `cryptography` package, for example, the tests of signed updates skip. Set `SLOT17_REQUIRE_CRYPTOGRAPHY=1` to make that a failure instead.

The public repository runs these tests by itself, on every push to `main` and every pull request (the **Tests** workflow), and a release is published only after they pass.

| Command | What it covers |
|---|---|
| `python -B p0/preflight.py --offline --tests` | The detector: 593 tests, in three processes one after the other, which needs less memory. Before every detector start the Pi runs them only if its code changed since they last passed, and every 20th start (not on a computer that needs over 2 minutes for them, such as a Pi 4); otherwise a smoke test of a few seconds (`--tests-if-changed`). On the Pi, real-time checks that are the only failures are a note that the computer is slow; `--strict`, as in CI and before a release, makes them failures |
| `python -m unittest display/test_hardening.py` | Server and Pi limits |
| `python -m unittest display/test_app_backend.py` | What the app uses on the server |
| `python -m unittest display/test_display.py` | Display logic |
| `python -m unittest scripts/test_scorecard.py` | The scorecard |
| `python -m unittest scripts/test_modem_link.py` | The 4G stick check, with a pretend stick |
| `python -m unittest scripts/test_doctor.py` | `setup.sh doctor`, with a pretend machine |
| `python3 scripts/test_install_rtlsdr.py` | The RTL-SDR pair's installer, in a sandbox (Linux) |
| `python scripts/verify_rtlsdr.py --headers DIR`, `python scripts/verify_sdrplay.py --headers DIR` | The receivers' bindings against their own header files, which are not in this repository ([RECEIVERS.md](docs/design/RECEIVERS.md)) |
| `python scripts/rtlsdr_fake_test.py LIB --detector`, `python scripts/sdrplay_fake_test.py LIB --detector` | The receiver code against a stand-in library written in C, built from `scripts/*_fake.c` |
| `python -m unittest scripts/test_bluetooth_parity.py` | `shared/parity/ble-frames.json` is exactly what the Pi sends over Bluetooth |
| `python -m unittest display/test_drive_report.py` | The drive report |
| `python -m unittest display/test_display_browser.py` | The web page in a headless browser; needs `pip install playwright` and `playwright install chromium` |
| `python display/stress_server.py` | Attacks and load on a local copy of the server |
| `python scripts/bench_recorder.py --sync-ms 50` | The recorder under a busy band on slow storage, against 1.5.0's |
| `bash scripts/test_setup.sh full` | The whole installation, on a **throwaway** Linux machine, because it installs real services |
| `python -m unittest scripts/test_firstboot.py scripts/test_provision.py` | The ready-made image's first start: reading `slot17.txt`, the account, the Wi-Fi networks and the name, in a scratch copy of the image's files. The Wi-Fi profiles are also read back by NetworkManager's own reader where `nmcli` 1.44 or later is installed |
| `python -m unittest scripts/test_imager_manifest.py` | Raspberry Pi Imager's list for a release, against Imager's own schema (with `pip install jsonschema`) |
| `sudo bash scripts/check_image_first_start.sh ROOTFS BOOT` | The first start inside a built image, with Raspberry Pi OS's own commands, under ARM emulation (Linux with `qemu-user-static`); the image build runs it |
| `ruff check p0 display deploy tests scripts` | Code style and common mistakes |

The iPhone tests need a Mac, so they run in the cloud; see [ios/README.md](ios/README.md). More detail is in [TESTING.md](docs/operations/TESTING.md).

## Security

Read [SECURITY.md](SECURITY.md) before relying on this. The main points:

- **A server of your own has no encryption:** it uses plain HTTP, so someone who can watch your connection could read your private link and use it. A hosted server from us (`name.slot17.cloud`) uses HTTPS.
- **One key does everything:** your private link can view everything and send every request below, including stopping the detector and powering off the Pi. Keep it like a password. To replace it: `/server new-keys` for a hosted server; for your own, see [SECURITY.md](SECURITY.md#running-a-server) (running the installer again keeps the old keys).
- **The Pi accepts no incoming connections from the internet.** It collects the phone's requests from the server, and knows only these: stop the detector, power off, save a recording, send its log, run its setup check, switch its Pushover messages or its recordings off or on, switch Bluetooth off or on or rename it, and make a support package. None of them can start the receiver.
- **Bluetooth, if on: signed, not encrypted.** Everything the Pi sends is signed with a key only your phones get, through the server or from the pairing code, so nobody can feed your app false alerts. But no pairing is asked, so a phone nearby that connects can **read** what it sends: the alerts, and the Pi's state, which includes its health, its drives, its setup check, the network it uses and, with a 4G stick, the stick's provider and mobile cell, and a Pi log sent to your phone. It can't make the Pi do anything: the requests above go over Bluetooth too (except switching Bluetooth on and the key), only signed with that key, and each works once, so a recorded one can't be played back.
- **Support packages** leave out keys, passwords and your private link, and include places only if you choose so. A package made before 1.14.0 and app 1.16.0 can hold the places of your notes even with **Places and phone data** off: make a new one instead of sending it on. One goes to the Slot17 team only when you choose the team under **Get help** and agree; the team's inbox can't be read from the internet, and deletes it after 30 days, or sooner when you take it back.

## Limits

- **No identity or distance.** See the note at the top.
- **Range depends on the antenna, the car and the land in between.** A strong signal can come from far away, and Slot17 never tells you a distance. [FIELD-TEST.md](docs/operations/FIELD-TEST.md) describes how to judge it with independent sightings.
- **The receiver can hang.** An Airspy can stop responding after being started and stopped many times, and then only unplugging it helps. Slot17 therefore never restarts it automatically.
- **iOS decides when the app runs.** iOS sometimes pauses the app for 5–36 seconds in the background, and can end it, after which it stays silent until you open it again.
- **CarPlay shows a Live Activity, not an app.** A CarPlay app needs permission from Apple.
- **Bluetooth needs iOS 18 on an iPhone**, reaches about as far as the car, and the Pi is visible to Bluetooth scanners nearby under its name whenever Bluetooth is on, also while your phone is connected (it keeps advertising, more slowly, so a second phone can join). If iOS ended the app, it reconnects but beeps again only once the app is opened, as without Bluetooth. The first set-up needs the server or a pairing code.
- **Frequency drift.** A receiver's frequency changes with temperature and age (it is measured in ppm, parts per million: a tiny offset). Since 1.9.2 the detector learns it again on every drive, so it follows that by itself. On 7 of our drives it found 3.8 to 4.1 ppm for our Airspy.

## Repository layout

| Folder | What's in it |
|---|---|
| [install.sh](install.sh), [setup.sh](setup.sh) | The installer and the setup |
| [p0/](p0) | The detector: capture, channels, burst detection, training-pattern recognition, recording, health |
| [display/](display) | The Pi's link to the server, the server, the web page and their tests |
| [deploy/](deploy) | Setup scripts, service files, permission rules and `doctor.py`, which starts the setup check `p0/doctor.py` (`bash ~/Slot17/setup.sh doctor`) |
| [ios/](ios) | The iPhone app, with its Live Activity and widget |
| [android/](android) | The Android app, with its notification, widget and Quick Settings tiles |
| [shared/](shared) | Test cases both apps must pass in the same way, and the apps' languages (`i18n`) |
| [tests/](tests) | Detector tests and small saved signals |
| [scripts/](scripts) | Release, test and documentation tools |
| [docs/FAQ.md](docs/FAQ.md) | Questions we get a lot, with short answers |
| [docs/BUILD.md](docs/BUILD.md) | Building it into your car, from the parts to the first drive |
| [docs/CHANGELOG.md](docs/CHANGELOG.md) | What changed in each release, why, and what was tried and left out |
| [docs/](docs) | How it works ([design](docs/design)) and how to test and debug it ([operations](docs/operations)) |

To work on the code, read [CONTRIBUTING.md](CONTRIBUTING.md).

## Community

Read the [FAQ](docs/FAQ.md) first, then join the [Slot17 Discord](https://discord.gg/rSFPWSWNfh) to ask questions, get help with your setup, share how it works in your country, or suggest ideas. Bugs can also go in [GitHub issues](https://github.com/efeorman/Slot17/issues).

## License

Slot17 is released under the [PolyForm Noncommercial License 1.0.0](LICENSE). You may use, change and share it for any **noncommercial** purpose: personal use, research, study, hobby projects, and use by charities, schools and public bodies. Commercial use, such as selling it, building it into a paid product or service, or using it in a business, is not allowed under this licence. This is source-available software, not "open source" in the OSI sense.

The licence covers the author's own rights only. It says nothing about other people's rights, such as patents; read [LEGAL.md](LEGAL.md).
