# SecondScreen Wired USB Sender (Windows -> Android)

Zero-dependency `.NET 10` Windows companion utility that captures your desktop with Windows Media Foundation (`CLSID_CMSH264EncoderMFT`), muxes Annex-B H.264 into 188-byte MPEG-TS streams over USB-C, and injects reverse UIBC touch/mouse input back into Windows (`SendInput`).

Supports **two zero-Wi-Fi USB modes**:
1. **USB Tethering Mode (No USB Debugging / No ADB):** Enable **Settings -> Connection & sharing -> USB tethering** on Android. Windows automatically detects the `Remote NDIS` / `CDC-NCM` adapter and streams directly over the USB network interface.
2. **ADB USB Mode:** Enable **USB Debugging** on Android. Uses `adb forward` (`:7236`, `:19001`) and `adb reverse` (`:50000`).

## Prerequisites
1. Windows 10/11 with [.NET 10 SDK](https://dotnet.microsoft.com/download/dotnet/10.0) installed.
2. Android tablet connected via USB-C data cable, open **SecondScreen**, and select **Wired USB**.
3. Either enable **USB Tethering** on the tablet (no USB Debugging needed) **or** enable **USB Debugging**.

## Quick Start
Run from the repository root (`auto` selects ADB if attached, or falls back to USB Tethering):

```powershell
dotnet run --project tools\usb-sender\SecondScreenUsbSender.csproj -- --width 1920 --height 1080 --fps 30
```

Force **No-ADB USB Tethering** explicitly:

```powershell
dotnet run --project tools\usb-sender\SecondScreenUsbSender.csproj -- --mode tether --width 1920 --height 1080 --fps 30
```

## CLI Options
- `--mode <auto|adb|tether>`: Transport mode (`auto` default).
- `--host <ip>`: Explicit tablet USB Tethering IPv4 address (implies `tether` without ADB).
- `--serial <id>`: Target a specific ADB device serial (when using `adb` mode).
- `--monitor <index>`: Zero-based display index to capture (default: primary screen).
- `--width <px>` / `--height <px>`: Output H.264 encode dimensions (rounded to 16px macroblock alignment; default `1920x1080`).
- `--fps <n>`: Target capture/encode frame rate (`15..60`, default `60`).
- `--bitrate <Mbps|bps>`: Target bitrate in Mbps (`<= 200`, default `16`) or bits/s (`> 200`).
- `--seconds <n>`: Optional auto-stop duration in seconds (default runs until `Ctrl+C`).
