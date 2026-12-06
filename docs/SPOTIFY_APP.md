# Using your own Spotify developer app

HU Bridge works without any Spotify developer account for the basics: track info, cover art,
play/pause, next/previous, shuffle, repeat, heart and radio. These come from the Spotify app's
media session.

**Browsing the library on the radio** (and the most reliable cover art and heart status) uses
Spotify's official *App Remote* SDK. App Remote needs a registered Spotify developer app (a
"client ID"). The client ID built into HU Bridge is in Spotify's *development mode*, which only
works for a handful of accounts the author has added by hand. So if "Connect to Spotify" fails
for you, create your own developer app. It's free and takes about five minutes.

You can do this on a computer or a second phone. In HU Bridge open
**Settings → Own Spotify app → Change**. The screen shows all values you need, each with a copy
button, and **Send values to another device** shares them (e-mail, messenger, …).

## Steps

1. Open <https://developer.spotify.com/dashboard> and log in with **the same Spotify account
   you use on the phone**. Accept the developer terms if asked.
2. Click **Create app**.
   - *App name* / *App description*: anything, e.g. `HU Bridge` / `Head unit bridge for my car`.
   - *Redirect URI*: `hubridge://callback` (click **Add**).
   - *Which API/SDKs are you planning to use?*: tick **Android**.
3. In the Android section (*Android packages*) add:
   - *Package name*: `de.dermogga.hubridge`
   - *SHA-1 fingerprint*: shown in HU Bridge (it depends on how the APK was signed, so always
     copy it from the app).

   Accept the terms and **Save**.
4. Open the new app in the dashboard and copy its **Client ID** (32 characters, 0–9 and a–f).
   Enter it in HU Bridge (step 4 on the same screen) and tap **Save**.
5. Tap **Connect to Spotify** and confirm in the Spotify app.

You only need the Client ID. HU Bridge never asks for the *Client secret*, so don't share that.

## Troubleshooting

- **"Explicit user authorization is required" / "user not registered"**: you are logged in to
  Spotify on the phone with a different account than the one that owns the developer app. In
  development mode only the owner (and accounts added under *User Management*) can use it.
- **"INVALID_APP_ID" / fingerprint errors**: the package name or SHA-1 in the dashboard doesn't
  match. Copy both again from HU Bridge. If you reinstalled HU Bridge from a different source
  (e.g. a self-built APK), the SHA-1 changes.
- Spotify changes the dashboard now and then. If a field is named differently, look for the
  equivalent.
