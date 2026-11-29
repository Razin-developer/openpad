# OpenPad

**Turn Android phones into real game controllers for your Windows PC.** Up to four phones at once, over local Wi-Fi, using a small UDP protocol built for low latency.

<p align="center">
  <img src="docs/screenshots/pad-ps5.png" width="640" alt="PS5 layout on the phone">
</p>

## Features

| | |
|---|---|
| **Real controllers** | Each phone shows up in Windows as an **Xbox 360** or **DualShock 4** pad (via ViGEmBus), so any controller-aware game works |
| **Multiplayer** | Up to **4 phones** at once, each with its own pad. A reconnecting phone gets its slot back. Optional PIN |
| **Full controller** | Two analog sticks, A/B/X/Y, D-pad, LB/RB, LT/RT, Start/Back/Guide, L3/R3, all multitouch |
| **Lock bumpers** | Double-tap LB or RB to hold it (sprint without holding a finger). Tap again to release |
| **Analog triggers** | Touch near the top of LT/RT for a light pull, slide down for a hard pull |
| **Tilt steering** | Turn the phone like a wheel to steer (left stick X). Range and direction adjustable |
| **Rumble** | Game vibration comes back to the phone (Xbox pad). Haptic ticks and click sounds on press |
| **Game audio** | Optionally stream the PC's sound to each phone |
| **Layouts** | Built-in **Xbox**, **PS5** and **Symmetric** layouts. Drag, resize and hide any control and save your own named layouts, per phone |
| **Easy pairing** | QR code, auto-discovery, or type the address. No internet, accounts or cloud needed |
| **Server window** | `openpad-gui.exe` shows the QR code, address and live player list (ping, pad type) |

## Quick start (Windows)

1. Install [ViGEmBus](https://github.com/nefarius/ViGEmBus/releases) once and reboot.
2. Download `openpad-gui.exe` (or the console `openpad-server.exe`) and `openpad.apk` from [Releases](https://github.com/Razin-developer/openpad/releases/latest).
3. Run the server and allow it through the firewall. A QR code appears.
4. Install the APK on your phone (same Wi-Fi), open it and tap **Scan QR**.
5. Open `joy.cpl` to see the controller.

Step-by-step guide for a brand-new PC, with troubleshooting: **[docs/SETUP.md](docs/SETUP.md)**.

If phones cannot connect, allow inbound UDP 26760:

```powershell
netsh advfirewall firewall add rule name="OpenPad" dir=in action=allow protocol=UDP localport=26760
```

Internet is **not** needed. The PC and phones only have to be on the same local network (or use the PC's Mobile Hotspot). Use 5 GHz Wi-Fi, or Ethernet for the PC, for the lowest latency.

## Settings on the phone

Pad type (Xbox 360 or DualShock 4, applies on next connect), haptics, click sounds, game rumble, game audio, analog triggers, tilt steering, floating sticks, stick dead zone and curve, control opacity.

## Server options

```
openpad-server [--port N] [--pin 1234] [--name NAME] [--players 1-4] [--stats] [--no-qr] [--qr-invert] [--no-audio] [--dry-run]
openpad-gui    [--pin 1234] [--dry-run]
```

`--dry-run` runs without the driver. `openpad-testclient` is a fake phone for testing the PC side.

## How it works

```
phone (Kotlin/Compose) ──UDP, 22-byte full-state packets, ≥60/s──▶ openpad-server (Rust) ──ViGEm──▶ virtual pad ──▶ game
        ▲                                                                  │
        └──────── rumble packets, optional 48 kHz audio chunks ◀───────────┘
```

- Every input packet carries the **complete** state, so a lost packet never leaves a button stuck.
- Sequence numbers drop late packets. A silent phone is zeroed after 1 s and unplugged after 8 s.
- Plain `std` UDP on a dedicated thread, no async runtime in the input path.
- Audio is captured with WASAPI loopback and sent as raw 48 kHz stereo (about 1.5 Mbit/s per phone); the phone keeps a short buffer.

Protocol spec: [docs/PROTOCOL.md](docs/PROTOCOL.md).

## Build from source

```powershell
cargo build --release                      # target/release/openpad-server.exe, openpad-gui.exe
cd android; ./gradlew.bat assembleDebug    # android/app/build/outputs/apk/debug/
cargo test --workspace
```

Needs Rust, JDK 17+, and the Android SDK (platform 35).

## Known limits

- Windows PC only (needs ViGEmBus). Android only (iOS is not built).
- Four pads maximum (Windows XInput limit).
- DualShock 4 mode has no rumble yet (the driver crate lacks it), and no touchpad or gyro output.
- Game audio is raw PCM with a small delay; it is meant for convenience, not lip-sync critical play. Surround audio is downmixed to the front two channels.
- ViGEmBus is retired upstream. It still works; a maintained backend is on the roadmap.

## Roadmap

Linux (uinput) backend, a maintained virtual-pad driver, DualShock 4 rumble and gyro, Opus audio, iOS.

## Notes

OpenPad is an independent implementation with its own protocol. It was inspired by projects like PadConnect but shares no code with them. ViGEmBus is by Nefarius Software Solutions (BSD-3-Clause).

## License

[MIT](LICENSE)
