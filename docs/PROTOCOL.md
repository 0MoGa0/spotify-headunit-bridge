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

Which one the Kenwood uses → check the SDP search in the M1 snoop log.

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

## Open (next)
- Exact ACK/retransmit/timeout rules in framing B.
- WelcomeDetails, PlayerState, TrackData, image request/response payloads (`AppProtocol.java`).
- Which calls/topics the Kenwood actually uses → M3 capture.
- Does the HU need the phone to start the service, or does it just connect to the SDP UUID?
