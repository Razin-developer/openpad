# OpenPad

**Turn any Android phone into a real Xbox controller for your PC.** Up to four phones at once, over local Wi-Fi, with a tiny UDP protocol built for low latency.

- Windows sees each phone as a genuine **Xbox 360 controller** (via ViGEmBus), so any XInput game works: local co-op, FIFA, Rocket League, Overcooked, and more.
- **Multiplayer:** each phone gets its own virtual pad, 4 slots (the XInput limit). Reconnecting phones get their slot back.
- **Both directions:** inputs go to the PC, and **game rumble comes back as phone vibration**.
- **Full controller:** two analog sticks, A/B/X/Y, D-pad, LB/RB, LT/RT, Start/Back/Guide, L3/R3, all multitouch.
- **Double-tap LB or RB to lock it** (hold sprint without holding your finger). Tap again to release.
- **Custom layouts:** drag and resize every control, save named layouts, switch mid-game. Built-in presets: Xbox, **PS5** (✕○□△, L1/R1/L2/R2, Create/Options) and Symmetric.
- **Feel:** haptic ticks, click sounds, adjustable dead zone and stick curve, optional floating sticks.
- **Zero setup on the network:** auto-discovery, QR code pairing, optional PIN. No internet, accounts or cloud.

## Quick start

1. **PC (Windows):** install [ViGEmBus](https://github.com/nefarius/ViGEmBus/releases) once and reboot.
2. Download `openpad-server.exe` and `openpad.apk` from [Releases](https://github.com/Razin-developer/openpad/releases/latest) (or build them below). Full walkthrough: [docs/SETUP.md](docs/SETUP.md).
3. Run `openpad-server.exe`. Allow it through the Windows firewall (private network). It prints a QR code.
4. Install the APK on your phone (same Wi-Fi as the PC). Tap **Scan QR**, or pick your PC from the list.
5. Open `joy.cpl` (Game Controllers) on the PC to see your phone as an Xbox 360 controller.

If the phone cannot find the PC, allow inbound UDP on port 26760:

```powershell
netsh advfirewall firewall add rule name="OpenPad" dir=in action=allow protocol=UDP localport=26760
```

Tip: use 5 GHz Wi-Fi, or put the PC on Ethernet, for the lowest latency.

## Server options

```
openpad-server [--port N] [--pin 1234] [--name NAME] [--players 1-4] [--stats] [--no-qr] [--qr-invert] [--dry-run]
```

`--stats` prints each player's round-trip time. `--dry-run` runs without the driver (for testing). `--qr-invert` if the QR doesn't scan on your terminal theme.

`openpad-testclient` is a fake phone that sweeps a stick and holds A, so you can test the PC side without a device.

## How it works

```
 phone (Kotlin/Compose) ──UDP, 22-byte full-state packets, ≥60/s──▶ openpad-server (Rust) ──ViGEm──▶ virtual Xbox 360 pad ──▶ game
        ▲                                                                   │
        └───────────────── rumble packets (game vibration) ◀────────────────┘
```

- Every input packet carries the **complete** state, so a lost packet never leaves a button stuck.
- Sequence numbers drop late packets. A silent phone is zeroed after 1 s and unplugged after 8 s.
- Plain `std` UDP on a dedicated thread: no async runtime in the input path.

Spec: [docs/PROTOCOL.md](docs/PROTOCOL.md).

## Build

```powershell
cargo build --release                      # server: target/release/openpad-server.exe
cd android; ./gradlew.bat assembleDebug    # APK: android/app/build/outputs/apk/debug/
```

Needs Rust, JDK 17+, and the Android SDK (platform 35).

## Roadmap

Analog trigger pressure, gyro steering, DualShock 4 emulation, Linux (uinput) backend, system tray UI for the server, streaming game audio to the phone, iOS.

## Notes

OpenPad is an independent implementation with its own protocol. It was inspired by projects like PadConnect but shares no code with them. ViGEmBus is by Nefarius Software Solutions (BSD-3-Clause) and has been retired upstream; it still works, and a maintained backend is on the roadmap.

## License

[MIT](LICENSE)
