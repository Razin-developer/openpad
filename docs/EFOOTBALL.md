# Playing eFootball (PC) with OpenPad

A from-scratch guide: a Windows PC, eFootball on Steam, and two real Android phones as controllers.

> **Status:** OpenPad's virtual pads are tested with the real ViGEmBus driver and Windows XInput. eFootball itself has **not** been tested with OpenPad. Menu names below follow public eFootball information and may differ in your version. Use offline modes (Match Mode); virtual controllers may not be allowed in online or ranked play.

## What you need

- Windows 10/11, 64-bit, on home Wi-Fi or Ethernet
- Two Android 8+ phones on the **same Wi-Fi** as the PC (internet is not required for OpenPad)
- Steam account (eFootball is free to play)

## 1. Install on the PC

1. Install Steam from https://store.steampowered.com, then install **eFootball** (Steam app 1665460). It is a large download; let it finish.
2. Install the virtual controller driver **ViGEmBus**: open https://github.com/nefarius/ViGEmBus/releases, download the newest `ViGEmBus_*_x64_x86_arm64.exe`, run it, then **reboot**.
3. Download OpenPad from https://github.com/Razin-developer/openpad/releases/latest: `openpad-gui.exe` (PC) and `openpad.apk` (phones). Put the exe in a folder such as `C:\OpenPad`.
4. Run `openpad-gui.exe`. In the Windows firewall prompt tick **Private** and **Public**, then **Allow access**. A window with a QR code appears. Keep it open.

## 2. Install on both phones

1. Connect both phones to the same Wi-Fi as the PC.
2. Copy `openpad.apk` to each phone (or download it from the releases page on the phone) and open it. Allow "Install unknown apps" when asked.
3. Open **OpenPad**. Leave Settings → **Pad type** on **Xbox 360** (best for eFootball).
4. Phone 1: tap **Scan QR from the PC** and scan the code in the server window (the scan needs Google Play services). If scanning fails, type the PC address shown in the window into **PC address** and tap **Connect**.
5. Phone 2: repeat. The server window now lists P1 and P2 with their ping.

Check: press **Win+R**, type `joy.cpl`, Enter. Two controllers should appear and react when you touch the phones.

## 3. Set up eFootball

1. Start eFootball from Steam.
2. If controllers appear twice or in the wrong order: Steam → Settings → Controller → turn off Steam Input for Xbox controllers, then restart eFootball.
3. In eFootball's controller settings, check both pads are detected and **read the button list** (pass, shoot, through pass, sprint, etc.). The defaults can differ by version.

## 4. Start a 2-player match

1. Choose the offline match mode for local play. It is named **Match Mode** (with **Local Match** or **Exhibition**) depending on the version.
2. Pick the teams.
3. On the controller assignment screen put Controller 1 (phone 1) and Controller 2 (phone 2) on opposite sides. If a pad is missing, press a button on that phone. If it still does not show, check it is connected in the server window.
4. Start the match.

## 5. Tips

- **Sprint:** find sprint in eFootball's control list. If it is a bumper (LB/RB), **double-tap** it on the phone to lock it on; tap once to release.
- **Layouts:** the pill at the top of the pad opens the layout menu: **Xbox**, **PS5** (shape glyphs, L1/R1/L2/R2) or your own. Each phone keeps its own layout.
- **Triggers and steering:** Settings has analog triggers and tilt steering, both off by default.
- **Delay:** PC on Ethernet and phones on 5 GHz Wi-Fi gives the best response. Keep the phones' screens on.
- **Sound** stays on the PC. OpenPad does not send game audio to the phones. Controller-speaker effects (for example the PS5 DualSense speaker) are not available through virtual controllers; only rumble is.

## Troubleshooting

| Problem | Fix |
|---|---|
| Phone cannot find the PC | Admin PowerShell: `netsh advfirewall firewall add rule name="OpenPad" dir=in action=allow protocol=UDP localport=26760`. Set the PC's Wi-Fi network to **Private**. |
| Same Wi-Fi but still no connection | Phone and PC addresses should start the same (for example `192.168.20.x`). Turn off client or AP isolation in the router, or use the PC's Mobile Hotspot. |
| Only one controller works in eFootball | Connect both phones first, then restart eFootball. |
| Controllers doubled or reordered | Turn off Steam Input for Xbox controllers (step 3.2). |
| "Is ViGEmBus installed?" | Reinstall the driver and reboot. |
| Still stuck | Open an issue at https://github.com/Razin-developer/openpad/issues with what the server window and the phone show. |
