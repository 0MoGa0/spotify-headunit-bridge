# Spotify head-unit protocol (phone side)

How a head unit with the old "Spotify" source talks to the phone, as observed on the Bluetooth link
between a Kenwood DMX5019DAB and a phone running a Spotify version from early 2022 (8.6.98), and
as implemented by HU Bridge. Current Spotify versions no longer offer this service at all.

## Summary

- Phone = **RFCOMM server** and **WAMP router**. Head unit = client, sends HELLO first.
- Serialization: **MessagePack**, WAMP v2 message arrays.
- Authentication: `wampcra` with a fixed challenge (`nonce = "dummy_nonce"`). The phone does not
  verify the signature; there is no shared secret.
- The message set matches the public **Spotify App Remote SDK** protocol ("interapp"), which helps
  with payload shapes.

## Transport

SDP service name `"Spotify"`, UUID **`7FBE865E-518B-462A-B31B-90ACF6A472FC`**, RFCOMM.
(The old app also registered a second UUID, `E3CCCCCD-33B7-457D-A03C-AA1C54BF617F`, with a plain
length-prefixed framing; the Kenwood never asks for it.)

### Framing
```
0x7E | type | seq | escaped( int32 BE len | payload | uint16 BE crc ) | 0x7C
```
- Escaping: bytes `0x7C`, `0x7D`, `0x7E` → `0x7D, (b - 0x20)`. Receiver: after `0x7D`, take next byte `+ 0x20`.
- CRC-16 (init `0xFFFF`) over `type, seq, len(4 bytes), payload` (unescaped), per byte `b`:
  ```
  crc = ((crc << 8) | (crc >> 8)) & 0xFFFF
  crc ^= b
  crc ^= (crc & 0xFF) >> 4
  crc ^= (crc << 12) & 0xFFFF
  crc ^= (crc & 0xFF) << 5
  ```
- `type 0` = data, `type 1` = ACK. Data frame `seq` alternates 0/1 per direction (alternating-bit
  protocol); the receiver ACKs each data frame (`7E 01 <seq> 00000000 <crc> 7C`), and only one data frame
  per direction is in flight. Unacknowledged frames are retransmitted (HU Bridge: timeout
  `clamp(len / 35000 × 5000, 750, 5000)` ms, max 5 tries).

## WAMP layer

Messages the phone handles: HELLO(1), AUTHENTICATE(5), GOODBYE(6), SUBSCRIBE(32), UNSUBSCRIBE(34), CALL(48).
Messages the phone sends: WELCOME(2), ABORT(3), CHALLENGE(4), GOODBYE(6), ERROR(8), SUBSCRIBED(33),
UNSUBSCRIBED(35), RESULT(50), EVENT(36: `[36, subId, pubId, {}, [], payload]`).

## Observed session (Kenwood DMX5019DAB)

Decoder for Bluetooth HCI logs: `tools/decode_appprotocol.py <btsnoop.log> --channel 9`.

### Discovery
- The HU repeats an SDP ServiceSearchAttribute request **every 10 s** for
  `00000000-DECA-FADE-DECA-DEAFDECACAFE` (that is Apple's iAP2-over-BT UUID, not relevant), and once
  for **`7FBE865E-518B-462A-B31B-90ACF6A472FC`**.
- Phone answers with the record: ServiceClass `7FBE…`, L2CAP + RFCOMM channel 9, name `"Spotify"`.
- ~9 s after the SDP hit the HU opens RFCOMM and sends HELLO. So the HU is the RFCOMM client; we only need to
  register the SDP record and accept.

### Handshake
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

### Browsing and playing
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

## Open
- Payloads not yet seen: `alert`, `list:spotify` events.

## Mapping to the current Spotify app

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
| browse (`get_children_of_item`, `get_recommended_root_items`) | App Remote SDK `ContentApi` (Spotify's MediaBrowser is locked to allow-listed apps) |

Match custom actions by their action string, not the localized label.

## Head-unit quirks (Kenwood DMX5019DAB)
- `get_recommended_root_items` must return the four fixed entries (`com.spotify.inter-app.home`,
  `com.spotify.recently-played`, `com.spotify.your-library`, `com.spotify.browse`). With other items
  (e.g. App Remote's home sections) the HU re-requests the root ~3×/s and its UI hangs.
- `total` must match what can actually be delivered. If `offset + items` stays below `total`, the HU
  re-requests the missing offset forever (~15×/s).
- The HU polls `get_current_track`/`get_current_context`/`get_track_elapsed` several times per second and
  reloads the cover whenever `image_id` changes → keep image ids stable, coalesce events.
- The HU resyncs its clock only on a `current_track` event → send one after seeks/restarts.
- App Remote accepts the old HU ids (`com.spotify.recently-played`, …) for `get_children_of_item`.
