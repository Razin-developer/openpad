# OpenPad protocol v1

UDP, little-endian. Default server port **26760**. Max packet 1024 bytes.

Header (4 bytes): `'O' 'P'`, version (`1`), kind.

| Kind | Name | Direction | Body |
|---|---|---|---|
| 1 | Hello | phone → server | `client_id u32, pin u32 (0 = none), name (u8 len + utf8, ≤32), pad u8` (0 = Xbox 360, 1 = DualShock 4; the byte is optional and defaults to 0) |
| 2 | Welcome | server → phone | `status u8, slot u8, session u32, server_name` |
| 3 | State | phone → server | `session u32, seq u16, buttons u16, lt u8, rt u8, lx i16, ly i16, rx i16, ry i16` (22 bytes total) |
| 4 | Rumble | server → phone | `large u8, small u8` (both 0 = stop) |
| 5 | Ping | phone → server | `session u32, timestamp u32, rtt_ms u16` |
| 6 | Pong | server → phone | `timestamp u32` (echo) |
| 7 | Bye | phone → server | `session u32` |
| 8 | Discover | phone → broadcast | (none) |
| 10 | AudioReq | phone → server | `session u32, enable u8` (repeat about every 500 ms while wanted) |
| 11 | Audio | server → phone | `seq u16, 960 bytes` = 240 frames of 48 kHz s16le stereo (5 ms) |
| 9 | Announce | server → phone | `port u16, players u8, max u8, pin_required u8, server_name` |

Welcome `status`: 0 ok, 1 bad PIN, 2 full, 3 version mismatch, 4 driver error.

Buttons use the XInput bit layout: Up 0x1, Down 0x2, Left 0x4, Right 0x8, Start 0x10, Back 0x20, L3 0x40, R3 0x80, LB 0x100, RB 0x200, Guide 0x400, A 0x1000, B 0x2000, X 0x4000, Y 0x8000. Sticks are −32768..32767 with +Y up.

## Behaviour

- **Join:** the phone repeats Hello until Welcome arrives. `client_id` is random and persisted, so a repeated Hello from the same phone returns the same slot and session.
- **Streaming:** the phone sends State on every change and at least every 16 ms. State is always complete. The server drops a State whose `seq` is not newer (wrapping compare) than the last accepted.
- **Auth:** the random `session` token identifies the phone. The server follows the phone's source address if it changes.
- **Timeouts:** no packet for 1 s → inputs zeroed. 8 s → slot freed. The phone treats 2.5 s without any packet as stale and re-sends Hello.
- **Rumble:** sent on change, and repeated every 250 ms while non-zero. The phone vibrates for 700 ms per packet, so a lost stop packet self-heals.
- **Pad type:** a Hello with a different `pad` than the phone's existing slot replaces that pad.
- **Audio:** the server captures the default output device (WASAPI loopback) and sends Audio to every phone with audio enabled. The phone keeps about 60 ms buffered and drops older audio.
- **Discovery:** the phone broadcasts Discover to the subnet broadcast address on the server port; the server answers with a unicast Announce.
- **QR / link format:** `openpad://<ip>:<port>[?pin=<n>]`.
