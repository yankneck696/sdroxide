# SDRoxide for Android

A remote control for SDRoxide running on a computer, over its built-in TCI server. The desktop
window stays open and in use; phone and desktop show the same radio.

- Frequency (slide a digit, step, type, or tap the waterfall), mode, band, VFO A/B, split, drive.
- Receive audio on the phone, which plays on with the screen off. Muting the computer's speaker
  does not mute the phone.
- Waterfall and a signal level in dB below full scale, both worked out on the phone from the IQ
  stream. SDRoxide's TCI server reports no S-meter.
- Press-and-hold PTT with the phone's microphone, and power and SWR while transmitting.

## On the computer

Settings > Servers > TCI server: turn on **Enable**, set **Listen on** to `0.0.0.0`, press
**APPLY**, and allow it through the firewall. **Allow clients to transmit** decides whether PTT works.

TCI has no password and no encryption: anyone who can reach the port can tune and key the
transmitter. Use it on a home network, and away from home through a VPN such as Tailscale or
WireGuard. Never forward the port.

## Transmit safety

PTT is only ever press-and-hold. It lets go when the finger lifts, when anything takes the screen,
and when the link drops; SDRoxide itself unkeys when the phone's audio stops for 1.5 seconds. TUNE
has no such cutoff, so the app can stop a tune carrier but not start one.

Sound is about 3 Mbit/s, and the waterfall 3 to 12 more while it is on screen: made for Wi-Fi.
Needs Android 10 or later.

## Building

`gradle assembleRelease` in this directory (JDK 17, Gradle 8.10, Android SDK 35), or the **Android**
workflow. Set the repository secrets `ANDROID_KEYSTORE_B64` and `ANDROID_KEYSTORE_PASSWORD` (key
alias `remote`) to sign every build alike, so that a new version installs over the last.
