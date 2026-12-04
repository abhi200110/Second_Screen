# SecondScreen Wired USB Sender (Windows -> Android)

Zero-dependency `.NET 10` Windows companion utility that captures your desktop with Windows Media Foundation (`CLSID_CMSH264EncoderMFT`), muxes Annex-B H.264 into 188-byte MPEG-TS streams over ADB TCP, and injects reverse UIBC touch/mouse input back into Windows (`SendInput`).

## Prerequisites
1. Windows 10/11 with [.NET 10 SDK](https://dotnet.microsoft.com/download/dotnet/10.0) installed.
2. Android tablet connected via USB-C with **USB Debugging** enabled.
3. Open **SecondScreen** on the tablet and select **Wired USB** mode on the Home screen.

## Quick Start
Run from the repository root:

```powershell
dotnet run --project tools\usb-sender\SecondScreenUsbSender.csproj -- --width 1920 --height 1080 --fps 30
```

Press `Ctrl+C` (or pass `--seconds N` for timed runs) to tear down the RTSP session and clean up ADB port tunnels cleanly.

## CLI Options
- `--serial <id>`: Target a specific ADB device serial (optional when only one device is attached).
- `--monitor <index>`: Zero-based display index to capture (default: primary screen).
- `--width <px>` / `--height <px>`: Output H.264 encode dimensions (rounded to 16px macroblock alignment; default matches monitor bounds).
- `--fps <n>`: Target capture/encode frame rate (`15..60`, default `30`).
- `--bitrate <bps>`: Target average bitrate in bits/s (default `16000000`).
- `--seconds <n>`: Optional auto-stop duration in seconds (default runs until `Ctrl+C`).

## ADB Tunnel Layout
- `adb forward tcp:7236 tcp:7236` — RTSP M1–M7 negotiation + M16 keep-alive + `wfd_idr_request`.
- `adb forward tcp:19001 tcp:19001` — 4-byte big-endian length-framed MPEG-TS stream (`TcpMediaReceiver`, loopback `127.0.0.1`).
- `adb reverse tcp:50000 tcp:50000` — Reverse UIBC touch/mouse channel (`UibcInputServer` -> `SendInput`).
