# HU Bridge – Spotify for old car head units

Some head units had a built-in **"Spotify" source**: track info, cover art, playlists and your
library right on the radio screen, controlled with the radio's buttons. It worked together with
the Spotify app on the phone, until Spotify removed that feature from its app in 2022. The source
is still there in the radio, but it no longer finds anything.

**HU Bridge** brings it back. The app speaks the old head-unit protocol and passes everything on
to the current Spotify app. Audio still goes through normal Bluetooth audio (A2DP), as before.

Tested with a **Kenwood DMX5019DAB**. Other head units that had the same Spotify source (Kenwood,
JVC and others from roughly 2015–2021) may well work too. Reports are very welcome, see below.

> HU Bridge is an independent hobby project. It is not affiliated with or endorsed by Spotify.

<p align="center">
  <img src="docs/images/demo.jpg" alt="Kenwood DMX5019DAB showing the Spotify source with cover art, title and artist; HU Bridge running on the car's Android display above it" width="480">
</p>
<p align="center"><em>Kenwood DMX5019DAB with the Spotify source back in action, HU Bridge on the display above.</em></p>

<p align="center">
  <img src="docs/images/portrait.png" alt="HU Bridge home screen, portrait" height="520">
  &nbsp;
  <img src="docs/images/landscape.png" alt="HU Bridge home screen, landscape" height="520">
</p>

## What works

- Title, artist, album, cover art, playback time
- Play/pause, next/previous
- Shuffle, repeat, heart (save to library), start radio
- Browsing: Home, Recently played, Your Library (playlists, albums, …), Browse
- Starts automatically: with the phone, when the radio connects, and it opens Spotify by itself
  after a phone restart or if Spotify was closed
- English and German

Not tested yet: podcasts, ads (free accounts). Seeking isn't offered by the Kenwood.

## Requirements

- Android 8.0 or newer, the Spotify app installed and logged in
- A head unit with the old "Spotify" source, paired with the phone via Bluetooth

## Installation

1. Download the APK from the [releases](../../releases) and install it (allow installing from
   unknown sources when asked).
2. Open **HU Bridge**. A short assistant explains and asks for the permissions it needs:
   - **Bluetooth & notifications** – to show up as "Spotify" for the radio
   - **Access to Spotify** (notification access) – to see what Spotify plays and control it.
     Other notifications are neither read nor stored.
   - **Connect to Spotify** (optional) – for library browsing on the radio. See
     [Using your own Spotify developer app](docs/SPOTIFY_APP.md); you will most likely need that.
   - **Open Spotify automatically** (optional, "display over other apps") – Spotify must be opened
     once after a phone restart before it can play; HU Bridge does that for you.
   - **Keep running in the background** (optional, battery optimization exception)
3. In the car, select the **Spotify** source on the radio.

## Problems? Help testing?

Please open an [issue](../../issues) with your head unit model and what happened. A log helps a
lot: in the app, turn on **Advanced → Save log files**, reproduce the problem, then tap
**Share log**. Logs contain your Bluetooth device names and the titles you played; have
a look before posting.

Especially welcome: other head unit models, podcasts, and free (ad-supported) Spotify accounts.

## Privacy

HU Bridge has no server and no analytics. It talks only to the radio (Bluetooth) and to the
Spotify app on your phone. Log files are off by default and stay on the phone.

## Build

```sh
tools/fetch_spotify_sdk.sh            # Spotify App Remote + Auth SDK (Apache-2.0) into app/libs/
sdkmanager "platforms;android-37.2"   # compile SDK required by Jetpack Compose
./gradlew assembleDebug
```

Release builds are signed if a `keystore.properties` (gitignored) exists in the project root:

```properties
storeFile=/path/to/release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

How the protocol works: [docs/PROTOCOL.md](docs/PROTOCOL.md).
This repository contains no Spotify code, APKs or Bluetooth captures.

## Author

Made with ♥ by DerMogga – [dermogga.com](https://dermogga.com)

## License

GPL-3.0, see [LICENSE](LICENSE). The Spotify SDKs fetched at build time are Apache-2.0.
