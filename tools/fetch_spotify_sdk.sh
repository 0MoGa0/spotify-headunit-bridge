#!/bin/sh
# Downloads Spotify's App Remote SDK (not redistributed in this repo) into app/libs/.
set -e
cd "$(dirname "$0")/../app/libs"
curl -sSLO https://github.com/spotify/android-sdk/releases/download/v0.8.0-appremote_v2.1.0-auth/spotify-app-remote-release-0.8.0.aar
curl -sSLO https://github.com/spotify/android-sdk/releases/download/v0.8.0-appremote_v2.1.0-auth/spotify-auth-release-2.1.0.aar
ls -la *.aar
