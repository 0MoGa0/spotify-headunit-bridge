# spotify-headunit-bridge

Android companion app that revives the "Spotify" source on head units that
supported Spotify's old head-unit integration (target: Kenwood DMX5019DAB).

The app acts as the phone-side endpoint of the old head-unit protocol and gets its
data from the current Spotify app (MediaSession) and, optionally, the Spotify Web API:
metadata, cover art, controls and (later) browsing. Audio stays on normal A2DP.

Status: research / reverse engineering. See [PLAN.md](PLAN.md).

This repository contains no Spotify code, APKs or Bluetooth captures.

License: GPL-3.0, see [LICENSE](LICENSE).

## Build

```sh
tools/fetch_spotify_sdk.sh   # Spotify App Remote + Auth SDK (Apache-2.0) into app/libs/
sdkmanager "platforms;android-37.2"   # compile SDK required by Jetpack Compose
./gradlew assembleDebug
```
