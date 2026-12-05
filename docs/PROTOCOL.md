# Spotify head-unit protocol (phone side)

Status: **M2 static analysis** of Spotify 8.6.98.900 (2026-12-05). Not yet verified with a capture (M3).
Class names below are jadx names from that build (obfuscated `p.*` names change between builds).

## Summary

- Phone = **RFCOMM server** and **WAMP router**. Head unit = client, sends HELLO first.
- Serialization: **MessagePack** (Jackson + msgpack-jackson), WAMP v2 message arrays.
- Authentication: `wampcra`, but for Bluetooth the phone sends a fixed challenge with
  `nonce = "dummy_nonce"` and only checks that the AUTHENTICATE signature is non-empty.
  **No secret, no crypto check on either side** (as far as the phone is concerned).
- The current Spotify (9.2.0) no longer calls `listenUsingRfcommWithServiceRecord`: the feature is removed, not just flagged off.

## Transport

Service: `com.spotify.mobile.android.spotlets.appprotocol.service.AppProtocolBluetoothService`.
Started on `ACL_CONNECTED` (`BluetoothAclReceiver`). It opens **two** RFCOMM servers, SDP service name `"Spotify"`:

| UUID | Framing | Class |
|---|---|---|
| `E3CCCCCD-33B7-457D-A03C-AA1C54BF617F` | A: length-prefixed | `p.csn` |
| `7FBE865E-518B-462A-B31B-90ACF6A472FC` | B: HDLC-like with CRC + ACKs | `p.uaa` / `p.daa` (rx) / `p.laa` (tx) / `p.y9a` |

**The Kenwood uses `7FBE…` (framing B)**, see capture section below.

### Framing A (`E3CC…`)
`int32 BE length` (0..120000) + payload. Nothing else.

### Framing B (`7FBE…`)
```
0x7E | type | seq | escaped( int32 BE len | payload | uint16 BE crc ) | 0x7C
```
- Escaping: bytes `0x7C`, `0x7D`, `0x7E` → `0x7D, (b - 0x20)`. Receiver: after `0x7D`, take next byte `+ 0x20`.
- CRC: CRC-16/CCITT-FALSE style (init `0xFFFF`, `p.uue.a()`), computed over
  `type, seq, len(4 bytes), payload` (unescaped).
  ```
  crc = ((crc << 8) | (crc >> 8)) & 0xFFFF
  crc ^= b
  crc ^= (crc & 0xFF) >> 4
  crc ^= (crc << 12) & 0xFFFF
  crc ^= (crc & 0xFF) << 5
  ```
- `type 0` = data, `type 1` = ACK for `seq`. After each data frame the receiver sends an ACK (`p.iaa`);
  the sender queues outgoing frames until the previous one is ACKed (`p.laa`, `p.haa`, `p.jaa`; details TBD).
- Rx buffer 10000 bytes, tx buffer 200000 bytes.

## WAMP layer (`p.sbq`, serializer `p.utc` with `p.xbf` = msgpack ObjectMapper)

Messages the phone handles: HELLO(1), AUTHENTICATE(5), GOODBYE(6), SUBSCRIBE(32), UNSUBSCRIBE(34), CALL(48).
Messages the phone sends: WELCOME(2), ABORT(3), CHALLENGE(4), GOODBYE(6), ERROR(8), SUBSCRIBED(33),
UNSUBSCRIBED(35), RESULT(50), EVENT(36: `[36, subId, pubId, {}, [], payload]`).

### Handshake
1. HU → `[1, realm, HelloDetails]`. HelloDetails (`HelloDetailsAppProtocol$HelloDetails`):
   `authid`, `authmethods[]`, `extras{}`, `info{ id, requiredFeatures[], … }`, `roles{}`.
   If `info.requiredFeatures` is not a subset of our features → ABORT `com.spotify.error.unsupported_version`.
2. If `authmethods` empty → WELCOME directly. Else method must be `wampcra` (Bluetooth), otherwise ABORT `wamp.error`.
3. Phone → `[4, "wampcra", { challenge: "<JSON string of {nonce:"dummy_nonce", timestamp, authid, authmethod}>" }]`
4. HU → `[5, signature, …]`; phone checks signature non-empty.
5. Phone → `[2, sessionId, WelcomeDetails]` (fields TBD: `AppProtocol.WelcomeDetails`).

Session wiring (`p.veg` case 3): connection type `"bluetooth"`, default handler (`com.spotify.*` core API),
plus namespaces `com.spotify.superbird` (Car Thing) and `com.spotify.volume`.

## API surface (strings in the old APK; to map to handlers)

Calls: `get_player_state`, `get_current_track`, `get_current_context`, `get_track_elapsed`, `get_image`,
`get_thumbnail_image`, `get_children_of_item`, `get_recommended_root_items`, `play_item`, `play_uri`,
`play_spotify_uri`, `queue_spotify_uri`, `skip_next`, `skip_previous`, `skip_to_index`,
`set_playback_position`, `seek_to_relative_position`, `set_shuffle`, `toggle_shuffle`, `set_repeat`,
`toggle_repeat`, `get_saved`, `set_saved`, `get_rating`, `set_rating`, `get_capabilities`,
`get_session_state`, `start_radio`, `log_message`, `com.spotify.volume.*` (all prefixed `com.spotify.`).

Topics: `player_state`, `current_track`, `current_context`, `track_elapsed`, `shuffle`, `repeat`,
`saved`, `rating`, `capabilities`, `session_state`, `status`, `com.spotify.volume.volume_state`.

This matches the public **Spotify App Remote SDK** protocol, which helps with payload shapes.

## Verified by capture (M1 log, 2026-12-05, Kenwood DMX5019DAB ↔ Galaxy A14 with Spotify 8.6.98)

Decoder: `tools/decode_appprotocol.py <btsnoop.log> --channel 9`. 0 CRC errors over ~290 messages.

### Discovery
- The HU repeats an SDP ServiceSearchAttribute request **every 10 s** for
  `00000000-DECA-FADE-DECA-DEAFDECACAFE` (that is Apple's iAP2-over-BT UUID, not relevant), and once
  for **`7FBE865E-518B-462A-B31B-90ACF6A472FC`** (framing B). The other Spotify UUID (`E3CC…`) is never asked for.
- Phone answers with the record: ServiceClass `7FBE…`, L2CAP + RFCOMM channel 9, name `"Spotify"`.
- ~9 s after the SDP hit the HU opens RFCOMM and sends HELLO. So the HU is the RFCOMM client; we only need to
  register the SDP record and accept.

### Framing B details
- Data frame seq alternates 0/1 per direction (alternating-bit protocol). ACK frame = `7E 01 <seq> 00000000 <crc> 7C`.
- A frame that isn't ACKed in time is retransmitted (seen: a 16 kB `get_image` RESULT sent twice ~3 s apart).

### Handshake (as seen)
```
HU  → [1, "spotify", {roles:{subscriber:{},caller:{}}, authmethods:["wampcra"], authid:<32 hex>,
        info:{name:"CDU-520P", model:"XXX", id:<32 hex>, protocol_version:1,
              image_type:"jpeg", default_image_width/height:200, default_thumbnail_image_width/height:50,
              lockscreen:true, dismissible_lockscreen:false}}]
PH  → [4, "wampcra", {challenge: "{\"authid\":…,\"authmethod\":\"wampcra\",\"authprovider\":\"spotify\",
        \"authrole\":\"app\",\"nonce\":\"dummy_nonce\",\"session\":0,\"timestamp\":\"<ISO local>\"}"}]
HU  → [5, "<base64 32-byte signature>", {}]           # HMAC-SHA256 presumably; phone does not check it
PH  → [2, 1, {app_version:"8.6.98.900", date_time:"<ISO>", roles:{broker:{},dealer:{}}}]
```
(The phone sent the CHALLENGE a second time ~0.7 s later; the HU ignored it.)

### What the Kenwood uses
Subscriptions (in this order): `playback_speed`, `current_context`, `current_track`, `shuffle`, `repeat`,
`saved`, `rating`, `list:spotify`, `alert`, `status` (all `com.spotify.`). Each SUBSCRIBE is followed by an
immediate EVENT with the current value.

Calls: `get_current_track` (35×), `get_current_context`, `get_track_elapsed` (polled), `get_shuffle`,
`get_repeat`, `get_rating`, `get_playback_speed`, `set_playback_speed` (**play/pause = speed 1/0**),
`skip_next`, `skip_previous`, `set_shuffle {uri, shuffle}`, `set_repeat {uri, repeat}` (0 off, 1 track, 2 context),
`set_saved {uri, saved}`, `start_radio {id}`, `get_image {id}` → `{width:200,height:200,image_data:<jpeg bytes>}`,
`get_recommended_root_items` → items, `get_children_of_item {parent_id, limit:30, offset}` → items.
No seek (track has `can_seek:false`), no play_uri seen in this session yet.

Payload shapes (examples):
- `current_track`: `{album{name,type,uri}, artist{name,type,uri}, name?, uri, duration_ms, image_id:"spotify:image:…",
  can_pause, can_resume, can_skip_next, can_skip_prev, can_save, can_seek, can_rate, can_start_radio, …}`
- `current_context`: `{id, uri, title, subtitle, type, shuffle, repeat_context, repeat_track, can_shuffle, can_repeat_*}`
- `track_elapsed`: `{duration_ms, elapsed_time, percentage}`
- `saved`: `{uri, saved, can_save}`; `shuffle`: `{shuffle}`; `repeat`: `{repeat}`; `rating`: `{rating}`;
  `status`: `{code, short_text, long_text}`; `playback_speed`: `{playback_speed}`
- list item: `{id, uri, title, subtitle, image_id, playable, has_children, available_offline, metadata{}}`.
  Root items: `com.spotify.inter-app.home`, `com.spotify.recently-played`, `com.spotify.your-library`, …
  `image_id` may be a `spotify:image:…`, an `https://` URL or an `android.resource://` URI → `get_image` must handle all.

### Browsing and playing (capture 2: `btsnoop_hci_playback.log`)
```
HU → get_children_of_item {parent_id:"com.spotify.your-library", limit:30, offset:0}
PH → {limit:30, offset:0, total:4, items:[your-playlists, your-albums, your-artists, your-podcasts]}
HU → get_children_of_item {parent_id:"com.spotify.your-playlists", limit:30, offset:0|24|48|72|96}
PH → {limit, offset, total:103, items:[…]}      # HU pages in steps of 24 regardless of limit 30
HU → play_item {id:"spotify:playlist:…"}          # playlists are leaves: has_children:false, playable:true
PH → RESULT {}  then EVENTs current_track / current_context / saved
```
- List results carry `limit`, `offset`, `total` next to `items`.
- Liked Songs appear as a playlist item `spotify:user:<user>:collection`.
- `image_id` can be empty `""` (playlists without own cover).
- The HU re-requests the same cover several times (`get_image` 4× for the same id) → cache in our app.

## Open (next)
- Exact ACK/retransmit/timeout rules in framing B.
- Payloads not yet seen: `alert`, `list:spotify` events.
- ACK timeout value and retransmit limit (read `p.laa`/`p.haa`).

## Mapping to the current Spotify app (MediaSession, S23 Ultra, Android 16, 2026-12-05)

`dumpsys media_session`: session `spotify-media-session`, rating type 2 (`RATING_HEART`), queue of 50 items.
Supported actions: STOP, PAUSE, PLAY_PAUSE, SKIP_PREV, SKIP_NEXT, SEEK_TO, SET_RATING, PLAY_FROM_SEARCH,
PLAY_FROM_URI, PREPARE_FROM_URI, SET_REPEAT_MODE, SET_SHUFFLE_MODE.
Custom actions (labels depend on state/locale): toggle shuffle, add/remove from collection (= Liked Songs),
start radio, cycle repeat.

| Head unit call | MediaController |
|---|---|
| `set_playback_speed 1/0` | `play()` / `pause()` |
| `skip_next` / `skip_previous` | `skipToNext()` / `skipToPrevious()` |
| `set_playback_position` / `seek_to_relative_position` | `seekTo()` |
| `set_shuffle` | `setShuffleMode()` |
| `set_repeat` (0/1/2) | `setRepeatMode(NONE/ONE/ALL)` |
| `set_saved` | `setRating(Rating.newHeartRating())`, fallback: custom action "collection" |
| `start_radio` | custom action "radio" |
| `play_uri` / `play_item` (spotify: URI) | `playFromUri()` |
| browse (`get_children_of_item`) | Spotify MediaBrowser (may be locked to allow-listed apps) or Web API (M6) |

Match custom actions by their action string, not the localized label (log the action ids in M5).

## Head-unit quirks found in car tests (Kenwood DMX5019DAB, 2026-12-05)
- `get_recommended_root_items` must return the four fixed entries (`com.spotify.inter-app.home`,
  `com.spotify.recently-played`, `com.spotify.your-library`, `com.spotify.browse`). With other items
  (e.g. App Remote's home sections) the HU re-requests the root ~3×/s and its UI hangs.
- `total` must match what can actually be delivered. If `offset + items` stays below `total`, the HU
  re-requests the missing offset forever (~15×/s).
- The HU polls `get_current_track`/`get_current_context`/`get_track_elapsed` several times per second and
  reloads the cover whenever `image_id` changes → keep image ids stable, coalesce events.
- The HU resyncs its clock only on a `current_track` event → send one after seeks/restarts.
- App Remote accepts the old HU ids (`com.spotify.recently-played`, …) for `get_children_of_item`.
