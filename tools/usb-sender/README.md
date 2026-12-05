# SecondScreen Wired USB Sender (Windows -> Android)

Zero-dependency `.NET 10` Windows companion utility that captures your desktop with Windows Media Foundation (`CLSID_CMSH264EncoderMFT`), muxes Annex-B H.264 into 188-byte MPEG-TS streams over USB-C, and injects reverse UIBC touch/mouse input back into Windows (`SendInput`).

Supports **three zero-Wi-Fi USB modes** plus a **System Tray Auto-Connector**:
1. **Driverless AOA 2.0 + WinUSB (`--mode aoa`)**: Multiplexes RTSP, raw MPEG-TS media, UIBC reverse touch, and control over a single `SSU2` framed WinUSB bulk pipe (`VID_18D1&PID_2D00..2D05`). Zero ADB and zero USB Tethering toggle required once WinUSB binds to the switched AOA accessory (optional INF template in `drivers/secondscreen-aoa.inf`).
2. **USB Tethering Mode (`--mode tether`, Zero ADB)**: Enable **Settings -> Connection & sharing -> USB tethering** on Android. Windows automatically detects the `Remote NDIS` / `CDC-NCM` adapter and streams directly over the USB network interface.
3. **ADB USB Mode (`--mode adb`)**: Enable **USB Debugging** on Android. Uses `adb forward` (`:7236`, `:19001`) and `adb reverse` (`:50000`).
4. **System Tray Watcher (`--tray`)**: Runs quietly in the Windows notification area, watches USB every 2s (`AOA -> Tether -> ADB`), auto-starts mirroring on cable plug-in, and supports **Run at Windows Sign-In**.

## Prerequisites
1. Windows 10/11 with [.NET 10 SDK](https://dotnet.microsoft.com/download/dotnet/10.0) installed.
2. Android tablet connected via USB-C data cable with **SecondScreen** installed.

## Quick Start

### Option A: Background System Tray (Zero Commands After Launch)
```powershell
dotnet run --project tools\usb-sender\SecondScreenUsbSender.csproj -- --tray --width 1920 --height 1080 --fps 60
```
Right-click the green display icon in the Windows notification tray to switch modes, pick resolution (`1080p` / `3K` / `1200p`), disconnect, or enable **Run at Windows Sign-In**.

### Option B: Direct One-Shot CLI
Auto-select transport (`Existing AOA -> USB Tethering -> ADB -> AOA Switch`):
```powershell
dotnet run --project tools\usb-sender\SecondScreenUsbSender.csproj -- --width 1920 --height 1080 --fps 60
```

Force a specific transport:
```powershell
dotnet run --project tools\usb-sender\SecondScreenUsbSender.csproj -- --mode aoa --width 1920 --height 1080 --fps 60
dotnet run --project tools\usb-sender\SecondScreenUsbSender.csproj -- --mode tether --width 1920 --height 1080 --fps 30
dotnet run --project tools\usb-sender\SecondScreenUsbSender.csproj -- --mode adb --width 1920 --height 1080 --fps 60
```

## CLI Options
- `--tray`: Run as a persistent Windows System Tray auto-connector (single-instance locked).
- `--mode <auto|aoa|tether|adb>`: Transport mode (`auto` default).
- `--host <ip>`: Explicit tablet USB Tethering IPv4 address (implies `tether` without ADB).
- `--serial <id>`: Target a specific ADB device serial (when using `adb` mode).
- `--monitor <index>`: Zero-based display index to capture (default: primary screen).
- `--width <px>` / `--height <px>`: Output H.264 encode dimensions (default `1920x1080`; OnePlus Pad 2 3K = `3000x2120`).
- `--fps <n>`: Target capture/encode frame rate (`15..60`, default `60`).
- `--bitrate <Mbps|bps>`: Target bitrate in Mbps (`<= 200`, default `16`) or bits/s (`> 200`).
- `--seconds <n>`: Optional auto-stop duration in seconds (works for both CLI and `--tray` smoke test).

## Driver Binding Note (AOA Mode on Windows 10/11)
When an Android tablet switches to AOA (`VID_18D1&PID_2D00` or `PID_2D01`), Windows needs `WinUSB` bound to the AOA interface (`MI_00`). If Device Manager shows an unbound `Android Accessory` device, bind WinUSB once via `tools/usb-sender/drivers/secondscreen-aoa.inf` (or Zadig -> WinUSB). USB Tethering (`--mode tether`) works completely driverless using Windows' built-in `usbrndis6` / `NCM` driver.
