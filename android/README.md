# SDRoxide for Android

A remote control for SDRoxide running on a computer, over its built-in TCI server. The desktop
window stays open and in use; phone and desktop show the same radio.

- Frequency (slide a digit, step, type, or tap the waterfall), mode, band, VFO A/B, split, drive.
- Band list: ham, shortwave broadcast, LW/MW/FM, CB, aircraft and marine, after SDRoxide Brown's
  tables, plus your own frequencies. Each band reopens where you left it. TCI carries no band plan, so
  this list is the app's own; what may be transmitted is still up to SDRoxide.
- Receive audio on the phone, which plays on with the screen off. Muting the computer's speaker
  does not mute the phone.
- Waterfall and a signal level in dB below full scale, both worked out on the phone from the IQ
  stream. SDRoxide's TCI server reports no S-meter.
- Press-and-hold PTT with the phone's microphone, and power and SWR while transmitting.

## Install

On the phone, open the [download page](https://github.com/yankneck696/sdroxide/releases/tag/android)
and tap `SDRoxide-Remote.apk`.

## On the computer

Settings > Servers > TCI server: turn on **Enable**, set **Listen on** to `0.0.0.0`, press
**APPLY**, and allow it through the firewall. **Allow clients to transmit** decides whether PTT works.

SDRoxide Brown works too. It will not transmit until the radio's TX and RX band lists are confirmed
in Settings > Radio.

TCI has no password and no encryption: anyone who can reach the port can tune and key the
transmitter. Use it on a home network, and away from home through a VPN such as Tailscale or
WireGuard. Never forward the port.

## Transmit safety

PTT is only ever press-and-hold. It lets go when the finger lifts, when anything takes the screen,
and when the link drops; the phone is silent during an over, so that a full-duplex radio does not
howl; SDRoxide itself unkeys when the phone's audio stops for 1.5 seconds. TUNE
has no such cutoff, so the app can stop a tune carrier but not start one.

Sound is about 3 Mbit/s, and the waterfall 3 to 12 more while it is on screen: made for Wi-Fi.
Needs Android 10 or later.

## Building

`gradle assembleRelease` in this directory (JDK 17, Gradle 8.10, Android SDK 35), or the **Android**
workflow, which also runs the app on an emulator. `tools/make-key.ps1`, run once on Windows, makes the
signing key and stores it in the repository's secrets; from then on each build that passes is published
on the `android` release page and installs over the last.
