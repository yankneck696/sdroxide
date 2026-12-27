# SDRoxide for Android

A remote control for a station running `sdroxide --server`. It shows the station's own web client
full screen, so it always matches the server's version, and adds what a phone's browser lacks:

- **Sound and microphone over plain HTTP.** A browser allows neither from `http://<lan address>`
  (user manual, 9.3). The app relays the station to a loopback address on the phone, private to the
  app, where both are allowed.
- **Leaving the app disconnects**, and the station then drops PTT, TUNE and the CW key.
- A list of stations, exports saved to Downloads, and no address bar.

It does not drive a radio plugged into the phone, and does not play in the background.

On the station, set a password (Settings > General > Remote access) and `server_bind = "0.0.0.0"` in
`config.toml`; without both, a current server answers only its own machine.

Plain HTTP is not encrypted. Away from home use a VPN such as Tailscale or WireGuard rather than
forwarding the port.

Needs Android 10 or later and an up-to-date Android System WebView. The server must include the web
client, as the release downloads do.

## Building

`gradle assembleRelease` in this directory (JDK 17, Gradle 8.10, Android SDK 35), or the **Android**
workflow. Set the repository secrets `ANDROID_KEYSTORE_B64` and `ANDROID_KEYSTORE_PASSWORD` (key
alias `remote`) to sign every build alike, so that a new version installs over the last.
