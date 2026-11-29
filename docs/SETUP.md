# Setup guide (brand-new Windows PC)

You need: a Windows 10/11 PC, an Android 8+ phone (Play services needed for QR scanning), and both on the **same Wi-Fi**. No internet is required once everything is downloaded.

## 1. Install the virtual controller driver (once)

1. Open https://github.com/nefarius/ViGEmBus/releases and download the newest `ViGEmBus_*_x64_x86_arm64.exe` installer.
2. Run it, accept the prompts, **reboot** the PC.

## 2. Get OpenPad

Open https://github.com/Razin-developer/openpad/releases/latest and download:

- `openpad-gui.exe` (PC, window with QR code and player list), or `openpad-server.exe` (PC, console version)
- `openpad.apk` (phone)

No other runtime is needed on the PC.

## 3. Start the server on the PC

1. Put `openpad-gui.exe` in a folder and double-click it. (Console fans: `openpad-server.exe` does the same in a terminal.)
2. Windows asks about the firewall: tick **Private networks** (and Public if your Wi-Fi is set to Public) and press **Allow access**.
3. A QR code and your PC address appear. Keep it open while you play.

If you missed the prompt, run once in an **admin** PowerShell:

```powershell
netsh advfirewall firewall add rule name="OpenPad" dir=in action=allow protocol=UDP localport=26760
```

## 4. Install the app on the phone

1. Send `openpad.apk` to the phone (or download it from the Releases page on the phone).
2. Open it and allow **Install unknown apps** for that browser or file app when asked.
3. Open **OpenPad**, tap **Scan QR from the PC**. Or pick your PC from the "On this network" list, or type its address.

The status pill at the top of the pad shows `P1 · 3 ms`. Open `joy.cpl` on the PC (Win+R) to see the controller.

## 5. Optional features (on the phone: Settings)

- **Pad type:** Xbox 360 or DualShock 4 (reconnect after changing).
- **Analog triggers**, **Tilt steering**, **Game audio on phone**, haptics, rumble, dead zone.
- **Layouts:** menu pill at the top of the pad, or Layouts on the connect screen. Xbox, PS5, Symmetric, or build your own.

## 6. More players

Each friend repeats step 4 with their own phone. Up to 4 players. Optional: start the server with `--pin 1234` and enter the PIN in the app.

## Troubleshooting

| Problem | Fix |
|---|---|
| Phone can't find the PC | Firewall rule above. Set the PC's Wi-Fi network to **Private** (Settings → Network → Wi-Fi → your network). |
| Phone and PC on the same router but no connection | The phone's Wi-Fi IP must start like the PC's (e.g. both `192.168.20.x`). Different prefix = different network (guest network or second router). Run `ping <phone-ip>` from the PC; if the phone is on the same network and still unreachable, the router has client isolation on. |
| Still nothing on router Wi-Fi | Turn off **AP / client isolation** in the router (common on guest networks). |
| No router, or router blocks it | Use Windows **Mobile Hotspot** on the PC and join the phones to it, or use one phone's hotspot. Internet is not needed. Your router can have internet; OpenPad only needs the PC and phones on the same local network. |
| "Is ViGEmBus installed?" | Reinstall the driver (step 1) and reboot. |
| QR scan does nothing | Type the address shown in the server window instead. |
| Laggy | Use 5 GHz Wi-Fi, PC on Ethernet. |

## Build from source

See the README. Needs Rust, JDK 17+, Android SDK 35.
