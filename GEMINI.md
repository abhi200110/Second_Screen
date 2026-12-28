# Screen Mirror (Windows `Win + K` → Android Miracast / WFD Sink)

## Project Overview
This project implements a Wi-Fi Display (WFD / Miracast) Sink receiver on Android capable of receiving wireless screen projection from Windows (`Win + K` / Cast / Project to a wireless display).

Rather than relying on unverified assumptions, every protocol parameter, RTSP exchange, port allocation, capability string, and packet structure is grounded in official technical specifications and mature open-source implementations.

---

## Mandatory Git Branching & Release Workflow
Governed by the 19-section [**Mandatory Git Development & Release Criteria**](.agents/rules/git-workflow.md):
- **`main` Branch**: Reserved strictly for official, fully-tested, signed production releases (e.g. `v1.0.0`, `v1.1.0`). Direct development commits on `main` are strictly prohibited.
- **`dev` Branch**: Active integration and staging branch. Code from feature branches merges here only after all unit tests and builds pass.
- **`feature/*` Branches**: All active feature development, protocol experiments, and bug fixes must be conducted on dedicated feature branches (e.g., `feature/m9-foreground-service-recovery`, `feature/m10-uibc-touch`).
- **Release Cadence**:
  1. Develop and verify on `feature/<name>` (`./gradlew.bat test`, `./gradlew.bat assembleDebug`).
  2. Merge feature branch into `dev`.
  3. Validate release build on `dev` (`./gradlew.bat assembleRelease`).
  4. Merge `dev` into `main`, tag the new release version (`git tag -a vX.Y.Z`), and publish release APK.
- **Repo Privacy & Hygiene**: Never commit secrets, keystores, `.env` files, personal OS user paths (`C:\Users\<name>`), real device ADB serials, Wi-Fi SSIDs/BSSIDs, real MAC addresses, personal LAN IPs, stray screenshots, packet captures, heap dumps, or build artifacts. Always use placeholders (`%LOCALAPPDATA%`, `<device-serial>`, `<p2p-mac>`, `<tablet-lan-ip>`, `<pc-lan-ip>`) in docs and scripts.
- **Golden Rule**: *Feature branches are for development. `dev` is for integration. `main` is for production. No feature is complete until it is implemented, tested, verified, documented, and safely integrated.*

---

## Authoritative Protocol Specifications & References
1. **Wi-Fi Display (WFD) Technical Specification v1.1.0** (Wi-Fi Alliance)
2. **Microsoft Open Specifications**:
   - `[MS-WFDPE]`: Wi-Fi Display Protocol Extension
   - `[MS-MICE]`: Miracast over Infrastructure Connection Establishment Protocol
3. **Android Open Source Project (AOSP)**:
   - `frameworks/av/media/libstagefright/wifi-display/source/WifiDisplaySource.cpp`
   - `frameworks/av/media/libstagefright/wifi-display/VideoFormats.cpp` & `VideoFormats.h`
   - `frameworks/base/wifi/java/android/net/wifi/p2p/WifiP2pWfdInfo.java`
   - `frameworks/opt/net/wifi/service/java/com/android/server/wifi/p2p/WifiP2pServiceImpl.java`
4. **Mature Open-Source Implementations**:
   - `albfan/miraclecast` (`src/ctl/ctl-sink.c`)
   - `5ingwings/MirrorCast-SinkApp` (`WiFiDirectMgr.java`, `RtspClient.java`, `RTPServer.java`)

---

## 9-Stage Connection Lifecycle

```mermaid
sequenceDiagram
    autonumber
    actor User as User (Windows)
    participant Win as Windows Source (Win + K)
    participant WFD as Android Wi-Fi Direct
    participant RTSP as Android RTSP Server (:7236)
    participant RTP as Android RTP / MediaCodec

    Note over Win, WFD: Stage 1: P2P Discovery & WFD IE
    Win->>WFD: 802.11 Probe Request
    WFD-->>Win: 802.11 Probe Response with WFD IE (Primary Sink, Port 7236)

    Note over User, WFD: Stage 2: Group Formation & IP Lease
    User->>Win: Clicks Sink in "Cast" flyout
    Win->>WFD: P2P Provisioning & WPS PBC Handshake
    WFD-->>Win: IP Address assigned (192.168.49.x)

    Note over Win, RTSP: Stage 3 & 4: TCP Connect & M1/M2 OPTIONS
    Win->>RTSP: TCP Connect to :7236
    Win->>RTSP: M1: OPTIONS * (Require: org.wfa.wfd1.0)
    RTSP-->>Win: 200 OK (Public: org.wfa.wfd1.0, GET_PARAMETER, SET_PARAMETER)
    RTSP->>Win: M2: OPTIONS * (Require: org.wfa.wfd1.0)
    Win-->>RTSP: 200 OK (Public: org.wfa.wfd1.0, SETUP, PLAY, ...)

    Note over Win, RTSP: Stage 5: M3 Capabilities Exchange
    Win->>RTSP: M3: GET_PARAMETER (wfd_video_formats, wfd_audio_codecs, ...)
    RTSP-->>Win: 200 OK (wfd_video_formats, wfd_audio_codecs, wfd_client_rtp_ports)

    Note over Win, RTSP: Stage 6: M4 & M5 Setup & Trigger
    Win->>RTSP: M4: SET_PARAMETER (Selected format, wfd_presentation_URL)
    RTSP-->>Win: 200 OK
    Win->>RTSP: M5: SET_PARAMETER (wfd_trigger_method: SETUP)
    RTSP-->>Win: 200 OK

    Note over Win, RTSP: Stage 7: M6 (SETUP) & M7 (PLAY)
    RTSP->>Win: M6: SETUP (client_port=<rtp_port>)
    Win-->>RTSP: 200 OK (Session ID, server_port)
    RTSP->>Win: M7: PLAY (Session ID)
    Win-->>RTSP: 200 OK (Range: npt=now-)

    Note over Win, RTP: Stage 8: Media Transport
    Win->>RTP: UDP Streaming (RTP PT=33 / MPEG-TS / H.264 + AAC)
    RTP->>RTP: Demux TS, decode NALs via MediaCodec, render to Surface

    Note over Win, RTSP: Stage 9: Keep-Alive & Teardown
    Win->>RTSP: M16: GET_PARAMETER (Keep-Alive)
    RTSP-->>Win: 200 OK
    Win->>RTSP: TEARDOWN (or wfd_trigger_method: TEARDOWN)
    RTSP-->>Win: 200 OK
```

---

## Critical Android Platform Discoveries

1. **`android.permission.CONFIGURE_WIFI_DISPLAY`**:
   - `setWfdInfo` on Android 8.0+ checks `android.permission.CONFIGURE_WIFI_DISPLAY`.
   - In `frameworks/base/core/res/AndroidManifest.xml`, this is a `signature` permission, meaning standard third-party apps cannot hold it.
   - However, in `packages/Shell/AndroidManifest.xml`, **it is explicitly granted to the Android Shell (`com.android.shell`, UID 2000)** for CTS testing.
   - Therefore, any helper running via `app_process` / ADB Shell (or Shizuku / root) can configure WFD capabilities without encountering a `SecurityException`.
2. **`wfd_client_rtp_ports` Syntax Rule**:
   - The syntax is `RTP/AVP/UDP;unicast <port0> 0 mode=play`.
   - The second port (`port1`) **MUST be 0**; AOSP `WifiDisplaySource.cpp:800` explicitly rejects any response where `port1 != 0` as malformed!
3. **`wfd_video_formats` Exact Formatting**:
   - As implemented in AOSP `VideoFormats.cpp`, the format string is:
     `%02x 00 02 02 %08x %08x %08x 00 0000 0000 00 none none`
     where byte 0 is `(nativeIndex << 3) | nativeType`, followed by profile `02` (Constrained High Profile), level `02` (Level 3.2), and the CEA/VESA/HH resolution bitmasks.

---

## Project Documentation
* Comprehensive protocol decision log: [`docs/PROTOCOL_DECISIONS.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/docs/PROTOCOL_DECISIONS.md)
* Project README & Build Guide: [`README.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/README.md)
* Historical reference implementations downloaded:
  - [`research/VideoFormats.cpp`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/research/VideoFormats.cpp)
  - [`research/VideoFormats.h`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/research/VideoFormats.h)
  - [`research/WifiDisplaySource.cpp`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/research/WifiDisplaySource.cpp)
  - [`research/WiFiDirectMgr.java`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/research/WiFiDirectMgr.java)
  - [`research/RtspClient.java`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/research/RtspClient.java)

---

## Milestone Status

### Milestone 0: Environment & Project Setup (Completed)
- Android Studio Project: `Pad2WirelessDisplay` created at workspace root.
- Tooling: Kotlin 2.0.20, AGP 8.5.2, Gradle 8.9, Java 17, Target SDK 34 (Android 14), Min SDK 26.
- Version Catalog: `gradle/libs.versions.toml`.
- Jetpack Compose with Material 3 integration.

### Milestone 1: Device & Protocol Feasibility Diagnostics (Completed)
- Implementation package: `com.example.pad2display`
  - [`MainActivity.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/MainActivity.kt): Jetpack Compose diagnostic UI with live status banner, actions, cards, and event stream.
  - [`diagnostic/DeviceInfo.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/diagnostic/DeviceInfo.kt): OxygenOS/ColorOS detection, display resolution/refresh rate metrics (144Hz support), and `MediaCodec` AVC/HEVC hardware decoder enumeration.
  - [`diagnostic/WifiDiagnostics.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/diagnostic/WifiDiagnostics.kt): Wi-Fi status, link speed, frequency band, network capabilities, and interface enumeration (`wlan0`, multicast support, MTU).
  - [`diagnostic/P2pDiagnostics.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/diagnostic/P2pDiagnostics.kt): `WifiP2pManager` channel initialization, broadcast receivers, peer discovery control, peer listing, and safe WFD reflection inspection/permission probing.
  - [`diagnostic/DiagnosticExporter.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/diagnostic/DiagnosticExporter.kt): Text/JSON report generation, clipboard copying, and system share.
  - [`AndroidManifest.xml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/AndroidManifest.xml): Granular permissions (`NEARBY_WIFI_DEVICES` with `neverForLocation` for Android 13/14, `ACCESS_FINE_LOCATION` for <= 32).
- Build & Artifact Verification:
  - Local Android SDK configured at `%LOCALAPPDATA%\Android\Sdk`.
  - Android SDK Platform 34 and Build-Tools 34.0.0 installed, all licenses accepted.
  - Successfully built debug APK: [`app-debug.apk`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/build/outputs/apk/debug/app-debug.apk) (16.4 MB).

### Milestone 2 & Milestone 3: Dual Connection Modes & Complete Media Pipeline (Completed)
- **Dual Mode UI Selector**:
  - Implemented 1-tap connection mode switching in [`MainActivity.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/MainActivity.kt):
    1. **Mode 1: Wi-Fi Router Mode (`[MS-MICE]` - Miracast over Infrastructure)**:
       - Uses local Wi-Fi router / LAN. Tablet internet stays 100% active, zero WPS prompts, full Wi-Fi 6/7 bandwidth.
       - Discovered natively by Windows 10/11 via DNS-SD / mDNS (`_display._tcp.local` and `_miracast._tcp.local` on port 7250).
       - Advertises `container_id` UUID TXT record.
       - Implemented in [`mice/MiceDiscoveryService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/mice/MiceDiscoveryService.kt) using Android's native `NsdManager` and `MulticastLock`.
       - Listens on TCP port 7250 in [`mice/MiceServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/mice/MiceServer.kt), parses binary `SOURCE_READY` frames (`0x01`), extracts Windows PC Friendly Name and RTSP Port (7236), and connects RTSP client back to Windows.
    2. **Mode 2: Direct P2P Mode (Wi-Fi Direct)**:
       - Pure peer-to-peer 802.11 connection for offline use without any Wi-Fi router.
       - Advertises WFD Sink (Primary Sink `0x01`, Port 7236) and manages Autonomous Group Owner (AGO) formation.
       - Listens on TCP port 7236 for incoming Windows RTSP connections.
- **RTSP Protocol Engine (`rtsp/RtspServer.kt`)**:
  - Full duplex coroutine-based RTSP state machine supporting both Server mode (P2P) and Client mode (MS-MICE).
  - Handles Stage 3/4 (M1/M2 OPTIONS), Stage 5 (M3 GET_PARAMETER capabilities), Stage 6 (M4 format & M5 `wfd_trigger_method: SETUP`), Stage 7 (M6 SETUP with `client_port=19000` and M7 PLAY with session ID), and Stage 9 (Keep-alive and TEARDOWN).
- **RTP UDP Media Receiver (`media/RtpReceiver.kt`)**:
  - High-performance UDP socket on port 19000 with 4 MB receive buffer.
  - Receives MPEG-TS packets (RTP payload type 33).
  - Computes real-time packet counts, byte throughput, and live bitrate (Mbps).
- **Live Device Verification**:
  - Deployed to physical OnePlus Pad 2 (Snapdragon 8 Gen 3, Android 16 / OxygenOS 16).
  - Verified mDNS service discovery on Windows PC via Python `zeroconf` (`OnePlus Pad 2._display._tcp.local` on `<tablet-lan-ip>:7250`).
  - Verified TCP 7250 handshake from Windows PC to OnePlus Pad 2.
  - Verified 1-tap UI toggle between Mode 1 (MS-MICE, port 7250) and Mode 2 (Wi-Fi Direct, port 7236).

### Protocol Bug Fixes & Diagnostics Refinement (Completed)
- **Root-Cause Fix for WFD Connection Timeout (Stage 4 / M2 OPTIONS)**:
  - In Wi-Fi Direct mode, Windows Source connects to port 7236 and sends `M1: OPTIONS`.
  - Previously, the RTSP engine responded with 200 OK but did not proactively send its own `M2: OPTIONS` request to Windows. Per the Wi-Fi Display specification (and validated in AOSP `WifiDisplaySource.cpp:1118` and MirrorCast `RtspClient.java:269`), Windows waits for the Sink's `OPTIONS *` request before initiating `M3: GET_PARAMETER`.
  - Added immediate dispatch of `M2 OPTIONS * RTSP/1.0` with `Require: org.wfa.wfd1.0` upon receiving M1, resolving the 60-second connection timeout.
- **WFD Permission (`CONFIGURE_WIFI_DISPLAY`) Graceful Handling**:
  - Android 8.0+ restricts `WifiP2pManager.setWfdInfo` to UID 2000 (Shell) via signature permission.
  - Handled the expected `SecurityException` inside `P2pDiagnosticsController` cleanly without displaying spurious red error messages on the UI, documenting that WFD IE beacons are managed via the active `WfdShellHelper` running under UID 2000.
- **mDNS Port Reporting**:
  - Resolved `(port 0)` display in `MiceDiscoveryService` callback logging, ensuring registered port `7250` is correctly logged and verified over the network.
- **Graceful Disconnect Logging**:
  - Updated `MiceServer.kt` to catch `EOFException` and `SocketException` on client teardown cleanly as informative events rather than logging them as errors.
- **Background Task Cleanup & Single Instance Enforcement**:
  - Audited background ADB shell helpers. Terminated 4 duplicate instances of `WfdShellHelper` that were causing Binder death warnings and Wi-Fi P2P state machine contention.
  - Enforced a single, clean `WfdShellHelper` instance running under UID 2000.
- **`EADDRINUSE` Port 7236 Race Condition Fix (`rtsp/RtspServer.kt`)**:
  - Separated `serverJob` and `clientJob` so connecting as a client never forcibly cancels the listening ServerSocket.
  - Implemented synchronous cleanup and pre-bind checks so rapid UI mode switching or reconnects do not throw `bind failed: EADDRINUSE`.
- **Wi-Fi Direct P2P Interface Local IP Binding & Kernel Routing**:
  - Identified that on Android 16 / OxygenOS 16 (`isP2pGcNetworkAgentEnabled false`), `ConnectivityManager` does not create a `Network` for P2P Group Clients.
  - Unbound sockets to `192.168.137.1` were being routed by Linux `ip rule` table 1019 out of `wlan0` to the home router, resulting in connection timeouts.
  - Implemented dynamic local P2P interface address discovery (`findLocalAddressForDestination`) and explicit socket binding (`s.bind(InetSocketAddress(localP2pAddr, 0))`) prior to `connect()`, guaranteeing kernel routing directly over `p2p0`.
  - Extended connection retry window to 45 seconds (45 attempts x 1000ms) to allow complete Wi-Fi Direct Layer 2 and DHCP lease assignment before timing out.
- **WFD Protocol / Windows Compatibility Refinements**:
  - **M16 Keep-Alive**: Handled empty-body `GET_PARAMETER` keep-alive probes by returning empty `200 OK` (previously returned capabilities, which Windows considers malformed for keep-alive).
  - **M3 Capabilities**: Updated `wfd_video_formats` to Constrained Baseline Profile (CBP) Level 3.1 with comprehensive CEA resolution masks (including 1080p60, 1080p30, 720p60, 720p30, 480p60) and added `wfd_uibc_capability`, `wfd_connector_type`, and `microsoft_format_change_capability`.
  - **URL Resolution**: Fallback stream URL dynamically resolves to `rtsp://$remoteIp/wfd1.0/streamid=0` instead of `localhost`.
  - **M7 PLAY Infinite Loop Resolution (`rtsp/RtspServer.kt`)**: Fixed response parser in `handleRtspResponse()` to distinguish M6 SETUP response (which contains both `Session:` and `Transport:`) from M7 PLAY response (which contains `Session:` but lacks `Transport:`), preventing an infinite loop of re-dispatching M7 PLAY requests.

### Milestone 4: Hardware Video Decoding & Fullscreen Rendering Pipeline (Completed)
- **MPEG-TS Zero-Copy Demuxer (`media/TsDemuxer.kt`)**:
  - High-throughput parser for 188-byte MPEG-TS packets (sync byte `0x47`) over RTP PT=33.
  - Dynamically detects Video Elementary Stream PID via PES start codes (`00 00 01 E0`..`EF`).
  - Reassembles PES packets, extracts PTS timestamps, and feeds Annex-B H.264 Access Units directly to the decoder.
- **Hardware Low-Latency H.264 Decoder (`media/VideoDecoder.kt`)**:
  - Leverages Snapdragon 8 Gen 3 hardware decoder (`c2.qti.avc.decoder`).
  - Configures `MediaFormat.KEY_LOW_LATENCY = 1` for instantaneous frame presentation.
  - Dynamically configures decoder on initial SPS/PPS parameter sets and renders output buffers directly to the provided `Surface`.
- **Fullscreen Wireless Display UI (`MainActivity.kt`)**:
  - Implemented `FullscreenPlayerScreen` embedding an Android `SurfaceView`.
  - Automatically transitions from `DiagnosticScreen` to `FullscreenPlayerScreen` upon `rtspState.isStreaming == true`.
  - Includes tap-to-reveal floating diagnostic overlay showing real-time bitrate (Mbps), packet count, and quick return to diagnostics.
- **Live Stream Device Verification**:
  - Successfully connected to Windows Miracast Source (`192.168.137.1:7236`) on physical OnePlus Pad 2.
  - Full handshake Stage 1 through Stage 8 executed seamlessly with Session ID `1707142695`.
  - MPEG-TS demuxer locked onto video stream PID `0x1011` (4113).
  - Qualcomm `c2.qti.avc.decoder` verified actively presenting 3,000+ frames with `discardFps=0` (~45–55 FPS) directly to the `SurfaceView`.
  - M16 keep-alive probes exchanged smoothly every 10 seconds.

### Milestone 5: Resolution Selection & Dynamic Display Scaling (Completed)
- **Resolution Control (`media/ResolutionPreference.kt`)**:
  - Implemented 4 resolution presets grounded in Wi-Fi Display Specification v1.1.0 and AOSP `VideoFormats.cpp`:
    1. **1080p 60fps (Full HD - 1920x1080)**: Native CEA Index 8 (`0x40`), CEA mask `00000180` (1080p60 & 1080p30), VESA mask `00000000`. Prevents Windows from defaulting down to 1024x768.
    2. **1200p 60fps (16:10 WUXGA - 1920x1200)**: Native VESA Index 29 (`0xe9`), VESA mask `30000000`. Closely matches the OnePlus Pad 2 7:5 aspect ratio with reduced letterbox borders.
    3. **720p 60fps (HD Low Latency - 1280x720)**: Native CEA Index 6 (`0x30`), CEA mask `00000060`. Optimal for weak Wi-Fi or fast-paced gaming.
    4. **Auto / Multi-Resolution**: Advertises all standard CEA and VESA modes for selection inside Windows Settings.
- **Dynamic Display Scaling Modes (`DisplayScaleMode`)**:
  - Added 1-tap scaling toggle in `FullscreenPlayerScreen`:
    - **Fit (Letterbox)**: Mathematically computes bounding constraints preserving exact 16:9/16:10 aspect ratio without clipping.
    - **Fill (Zero Bars)**: Crops slight horizontal borders to fill the tablet's 7:5 (3000x2120) panel edge-to-edge.
    - **Stretch**: Direct full-screen stretch.
- **Live Output Format Detection (`media/VideoDecoder.kt`)**:
  - Tracks `INFO_OUTPUT_FORMAT_CHANGED` and emits live decoded dimensions via `activeFormat: StateFlow<VideoFormatInfo?>`.
  - Displays dynamic resolution pill in overlay (e.g., `1920x1088 (16:9)`).
- **In-Stream Resolution Switcher**:
  - Added resolution dropdown menu directly to the floating player overlay and a `ResolutionSelectorCard` on the diagnostics home screen.
- **Live 1080p60 Verification**:
  - Verified Qualcomm `c2.qti.avc.decoder` locking onto `1920x1088 @ 60 FPS` with `inputFps=60 outputFps=58 renderFps=57, discardFps=0`.

### Milestone 6: Native 3K (3000x2120 @ 7:5) Support & EDID Synthesis (Completed)
- **3K 7:5 Native Preset (`ResolutionPreference.PAD2_3K_NATIVE`)**:
  - Implemented 1-tap preset specifically tailored to the physical 3000x2120 display of the OnePlus Pad 2.
  - Generates a fully verified 128-byte EDID 1.4 binary block (`wfd_display_edid: 0001 <hex_edid>`) with:
    - Manufacturer ID: `OPL` ("OnePlus Pad 2")
    - Preferred Detailed Timing Descriptor (DTD 1): `3000x2120 @ 60Hz` (pixel clock 408.58 MHz)
    - Fallback Detailed Timings: `1920x1200` (16:10) and `1920x1080` (16:9)
    - Valid checksum byte verified (`sum % 256 == 0`).
  - Configures `wfd_video_formats` with H.264 Constrained High Profile Level 5.2 (`02 07`) supporting video streams up to 4K / 3K+ resolutions.
  - Advertises `microsoft_video_formats: 0000001fffff` and `microsoft_max_bitrate: 50000` (50 Mbps) per `[MS-WFDPE]`.
- **Pixel-for-Pixel 7:5 Mapping**:
  - Enhanced `VideoFormatInfo` with dynamic 7:5 detection (`ratioLabel = "7:5 (3K)"`).
  - When combined with `DisplayScaleMode.FILL_CROP` or native 7:5 video, video completely fills the tablet screen edge-to-edge with zero letterboxing bars.
- **Live 3K Stream Device Verification**:
  - Verified Windows transmitting 3K video stream (**2736x1824**).
  - Qualcomm `c2.qti.avc.decoder` actively decoded over 5,700 frames at ~40–44 FPS with `discardFps = 0` (zero dropped frames).

### Milestone 7: Code Quality, Concurrency & Security Hardening (Completed)
- **RTSP Protocol Engine Hardening (`rtsp/RtspServer.kt`)**:
  - **CRLF Injection & Response Splitting Prevention**: Sanitized incoming `CSeq` tokens by stripping newline/control characters (`\r`, `\n`) and bounding token length.
  - **Heap Exhaustion Protection (DoS)**: Clamped `Content-Length` header values to `0..65536` bytes, preventing malicious or corrupted packets from causing out-of-memory crashes (`OutOfMemoryError`).
  - **Inactivity & Dead Connection Reclamation**: Configured `socket.soTimeout = 30000` (30 seconds) on active sessions to automatically harvest abandoned/dead RTSP TCP sockets.
- **MS-MICE Control Channel Hardening (`mice/MiceServer.kt`)**:
  - **Connection Starvation Prevention**: Enforced `socket.soTimeout = 15000` (15 seconds) on incoming TCP 7250 client connections to prevent unauthenticated/hung clients from locking I/O threads.
  - **Frame Boundary & Size Enforcement**: Bounded MICE message lengths to `4..8192` bytes, rejecting malformed length fields.
- **RTP Media Transport & Packet Integrity (`media/RtpReceiver.kt`)**:
  - **Java `DatagramPacket` Length Truncation Fix**: Explicitly reset `packet.length = buffer.size` prior to every `socket.receive()` call, eliminating a silent packet truncation bug inherent in Java `DatagramSocket`.
  - **UDP Buffer Expansion**: Increased datagram receive buffer from 2048 to 4096 bytes to reliably accommodate wireless jumbo frames.
  - **Source IP Verification**: Added `expectedSenderIp` validation to drop unauthorized UDP packets originating from third-party hosts on shared local Wi-Fi networks.
- **Video Decoding & Pipeline Concurrency (`media/VideoDecoder.kt` & `media/TsDemuxer.kt`)**:
  - **3K Keyframe Buffer Overflow Guard**: Increased `MediaFormat.KEY_MAX_INPUT_SIZE` to 2 MB (`2 * 1024 * 1024`) and added pre-queue buffer capacity checks in `decodeAccessUnit` to prevent `BufferOverflowException` on massive 3K I-frames.
  - **Thread-Safe Demuxing**: Added `@Synchronized` annotations to `TsDemuxer.processRtpPayload` and `TsDemuxer.reset` to eliminate race conditions between incoming RTP packet processing and stream lifecycle state transitions.
- **Build & Device Verification**:
  - Successfully compiled debug APK with 0 errors via `./gradlew.bat assembleDebug`.
  - Installed and verified live on physical OnePlus Pad 2 (Snapdragon 8 Gen 3, Android 16 / OxygenOS 16). All services initialized cleanly.

### Milestone 8: Release Build Fix, Automated Test Suite & Repo Readiness (Completed)
- **Release Build Blocker Resolved (`app/src/main/res/xml/data_extraction_rules.xml`)**:
  - Added required `domain="root"` attributes to `<exclude path="." />` tags, eliminating fatal `lintVitalRelease` errors.
  - Verified `./gradlew.bat assembleRelease` finishes with exit code 0.
- **Location Permission Pairing (`app/src/main/AndroidManifest.xml`)**:
  - Added paired `ACCESS_COARSE_LOCATION` alongside `ACCESS_FINE_LOCATION` to satisfy Android 12+ location privacy rules.
- **Automated Protocol & Pipeline Unit Test Suite (`app/src/test/java/com/example/pad2display/ProtocolTest.kt`)**:
  - Configured JUnit 4 test runner and `testOptions { unitTests.isReturnDefaultValues = true }`.
  - Implemented automated tests for:
    - RTSP `CSeq` sanitization and CRLF injection attack resistance.
    - `Content-Length` bounds checking and OOM prevention.
    - 3K EDID 1.4 checksum and 128-byte layout validation.
    - MPEG-TS packet sync detection (`0x47`), PES video stream ID extraction (`0xE0`), and NAL unit reassembly.
  - Verified `./gradlew.bat test` passes 100% of unit tests across both debug and release variants.
- **Version Control & Repository Initialization**:
  - Created standard Android `.gitignore` excluding build artifacts, Gradle caches, local SDK properties, and APK binaries.
  - Initialized Git repository on `master` branch with clean initial commit (`nothing to commit, working tree clean`).
- **Project Rename to SecondScreen & GitHub Publication**:
  - Renamed root project in `settings.gradle.kts` to `SecondScreen`.
  - Updated application title in `strings.xml` to `Second Screen`.
  - Updated UI TopAppBar title and documentation headers to `Second Screen (`SecondScreen`)`.
  - Linked and published to GitHub remote: [`https://github.com/abhi200110/Second_Screen.git`](https://github.com/abhi200110/Second_Screen.git).
- **GitHub Release Publication (v1.0.0)**:
  - Created official release on GitHub: [`https://github.com/abhi200110/Second_Screen/releases/tag/v1.0.0`](https://github.com/abhi200110/Second_Screen/releases/tag/v1.0.0).
  - Attached production-ready signed APK: [`SecondScreen-v1.0.0.apk`](https://github.com/abhi200110/Second_Screen/releases/download/v1.0.0/SecondScreen-v1.0.0.apk) (10.8 MB).

### Milestone 9 & 9.5: Foreground Service Architecture & Connection Stability (Completed)
- **Git Branching Strategy Enforced**:
  - `main`: Production release branch. Only tagged release versions (`v1.0.0`, `v1.1.0`, etc.) live here.
  - `dev`: Staging and integration branch.
  - `feature/*`: Specific feature branches for ongoing development (`feature/m9-foreground-service-recovery`).
- **Product & Engineering Roadmap ([`docs/ROADMAP.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/docs/ROADMAP.md))**:
  - Outlined phased evolution from basic receiver to a complete interactive wireless second monitor (`v1.0.0` through `v2.0.0`).
- **Foreground Service Architecture ([`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt))**:
  - Moved entire media and networking pipeline (`RtspServer`, `RtpReceiver`, `MiceServer`, `MiceDiscoveryService`, `TsDemuxer`, `VideoDecoder`) into `SecondScreenService`.
  - Declared `foregroundServiceType="connectedDevice|mediaPlayback"` in `AndroidManifest.xml` with all necessary permissions (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `POST_NOTIFICATIONS`).
  - Persistent ongoing system notification with live status, bitrate, resolution, packet count, and a direct Disconnect action.
  - Lifecycle independence: Streaming continues uninterrupted during activity recreation, screen rotation, or app backgrounding.
- **Dynamic Surface Binding ([`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt))**:
  - Upgraded `VideoDecoder.setSurface()` to dynamically bind new surfaces via `MediaCodec.setOutputSurface(surface)` when available.
  - When the activity is backgrounded or rotated, the decoder continues processing frames (or maintains sequence parameters / reference frames) without destroying the codec, allowing instant re-rendering without dropping connection.
- **Connection Lifecycle State Machine ([`ConnectionState.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/ConnectionState.kt))**:
  - Formalized explicit states: `DISCONNECTED`, `DISCOVERING`, `CONNECTING`, `NEGOTIATING`, `STREAMING`, `INTERRUPTED`, `RECONNECTING`.
  - Implemented watchdog for stream stalls and auto-recovery/re-arming of discovery listeners on unexpected drops.
- **Automated Test Suite Expansion ([`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt))**:
  - Added unit tests for `ConnectionState` lifecycle properties and transitions.
  - Added unit tests for `MirrorConnectionMode` title and badge consistency.
  - Verified `./gradlew.bat test` passes 100% across both debug and release variants.

### Stream Freeze Root-Cause Resolution & Real-Time Pipeline Optimization (Completed)
- **Root-Cause Analysis of Video Freeze**:
  - When Windows connected, the hardware decoder `c2.qti.avc.decoder` decoded the initial 122 frames and then froze because:
    1. Initial SPS/PPS parameter sets and IDR keyframe arrived during the ~250ms Compose `SurfaceView` layout phase before `surfaceCreated` was invoked. Without caching, the decoder received subsequent P-frames without reference frames.
    2. Lack of `wfd_idr_request` meant Windows only sent delta P-frames, leaving newly attached or recovered surfaces blank.
    3. `VideoDecoder.decodeAccessUnit` ran synchronously on the UDP socket thread; blocking on `dequeueInputBuffer(10000)` caused kernel socket buffer overflow and packet loss during high-bitrate bursts.
    4. M16 keep-alive responses omitted the active `Session:` header, causing Windows session watchdog to pause the stream.
- **SPS & PPS Parameter Set Caching & MediaCodec Pre-Configuration ([`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt))**:
  - Implemented Annex B zero-allocation NAL unit parser extracting and caching SPS (`0x67`) and PPS (`0x68`) byte buffers.
  - Injected cached SPS (`csd-0`) and PPS (`csd-1`) directly into `MediaFormat` on decoder configuration, ensuring the Qualcomm decoder initializes with exact stream geometry before receiving video data.
  - Pre-buffered pending IDR keyframes so that attaching a new `Surface` renders the latest image instantaneously.
- **Decoupled Asynchronous Input Queue**:
  - Introduced a 60-slot concurrent `LinkedBlockingQueue` with a dedicated feeder worker coroutine in `VideoDecoder`.
  - `RtpReceiver` and `TsDemuxer` now process UDP packets without being blocked by MediaCodec input buffer availability, eliminating UDP socket drops.
  - Automatically drops oldest non-keyframes when backpressure exceeds 45 frames to prevent latency spikes while prioritizing IDR keyframes.
- **RTSP IDR Keyframe Request (`wfd_idr_request`) ([`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt))**:
  - Implemented `RtspServer.requestIdrFrame()` dispatching RTSP `SET_PARAMETER` with `wfd_idr_request\r\n` and active `Session:` header.
  - Automatically triggered on initial stream startup (250ms delay), on surface re-attachment, and upon decoder stall detection.
- **Proactive Keep-Alive & Session Header Compliance**:
  - Enhanced M16 `GET_PARAMETER` keep-alive handler to include the mandatory `Session: $currentSessionId` header in 200 OK responses.
  - Implemented a proactive background coroutine sending periodic RTSP `GET_PARAMETER` probes every 10 seconds while streaming.
- **Dynamic Surface Lifecycle & Self-Healing Watchdog ([`MainActivity.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/MainActivity.kt) & [`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt))**:
  - Attached surface on both `surfaceCreated` and `surfaceChanged` callbacks in `FullscreenPlayerScreen`.
  - Upgraded service watchdog to detect video decoder stalls (bitrate > 0.5 Mbps but zero rendered frames for 2s) and automatically trigger `requestIdrFrame()`.
  - Transitioned logging to `Log.w` to bypass OxygenOS `persist.sys.assert.panic=false` suppression.
- **Automated Unit Testing & Build Validation**:
  - Added unit tests in [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt) for `wfd_idr_request` formatting, M16 Session header validation, and NAL extraction.
  - Passed `./gradlew.bat test` (100% success), `./gradlew.bat assembleDebug` (exit code 0), and `./gradlew.bat assembleRelease` (exit code 0).
  - Deployed updated debug APK directly to OnePlus Pad 2 (`<device-serial>`).
  - Hardware verified: 35,000+ continuous frames rendered at 60 FPS without freezing.

### Production Release v1.1.0 (Completed)
- **Version**: `1.1.0` (versionCode 2)
- **Release Branch**: `main` (commit `a4071ff`)
- **Git Tag**: [`v1.1.0`](https://github.com/abhi200110/Second_Screen/releases/tag/v1.1.0)
- **Artifact**: `SecondScreen-v1.1.0.apk` (10.8 MB)
- **Included Features & Fixes**:
  - Dedicated Foreground Service (`SecondScreenService`) decoupling media & RTSP pipeline from Activity lifecycle.
  - Complete stream freeze fix via SPS/PPS caching, `csd-0`/`csd-1` pre-configuration, and RTSP `wfd_idr_request`.
  - Asynchronous decoupled input queue eliminating UDP receive thread stalls and packet loss.
  - Bidirectional M16 keep-alive exchanges every 10 seconds.
  - Comprehensive unit test suite with 100% pass rate.

### Milestone 10: User Input Back Channel (UIBC) — Touch & Stylus Control (Completed)
- **UIBC Capability Advertisement (`rtsp/RtspServer.kt`)**:
  - In RTSP M3 capabilities exchange, advertises `wfd_uibc_capability: input_category_list=GENERIC, HIDC; generic_cap_list=Mouse, SingleTouch, MultiTouch; hidc_cap_list=none; port=none`.
  - In M4 or M14 `SET_PARAMETER`, parses Windows Source response containing `port=<port>` and `wfd_uibc_setting: enable`/`disable`.
  - Signals UIBC lifecycle transitions via `onUibcNegotiated(remoteIp, port)` and `onUibcDisabled()`.
- **WFD Section 4.11 UIBC Binary Protocol Engine (`uibc/UibcProtocol.kt`)**:
  - Formats Common Packet Header: Version `0`, Timestamp flag `0`, InputCategory `0` (Generic), 16-bit big-endian payload length.
  - Builds Generic Input Format: SingleTouch (`0x01`), MultiTouch (`0x02`), and Mouse (`0x00`).
  - Implements 16-bit word alignment padding for odd-length input payloads per WFD Spec Section 4.11.1.
- **Coordinate Transformation & Scaling Correction (`uibc/UibcCoordinateTransformer.kt`)**:
  - Normalizes tablet screen touch pixels into Windows video stream resolution coordinate space `[0..videoWidth-1, 0..videoHeight-1]`.
  - Supports `FIT` (letterbox border clamping), `FILL_CROP` (viewport offset compensation), and `STRETCH` (linear scaling).
- **Asynchronous UIBC Network Client (`uibc/UibcManager.kt`)**:
  - Connects to Windows Source TCP port with `socket.tcpNoDelay = true` (disabling Nagle's algorithm) for sub-frame response.
  - Employs a non-blocking coroutine worker channel (`Channel<ByteArray>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)`) to eliminate touch backpressure and drag latency.
  - Exposes reactive state flows: `isUibcNegotiated`, `isUibcConnected`, `isTouchEnabled`, `packetsSent`, and `lastEventInfo`.
- **Interactive UI Integration & Controls Accessibility (`MainActivity.kt`)**:
  - Captures raw touch and stylus events on `SurfaceView.setOnTouchListener` detecting `TOOL_TYPE_STYLUS` and `TOOL_TYPE_FINGER`.
  - Multi-touch gesture protection: 3-finger tap or floating overlay button toggles controls without conflicting with 1-finger or 2-finger desktop interactions.
  - Added 1-tap "Touch: ON / OFF" button in the overlay to freeze or resume back-channel input.
- **Automated Unit Testing & Release Verification (`app/src/test/java/com/example/pad2display/UibcTest.kt`)**:
  - Tested SingleTouch Down/Move/Up binary packet generation and padding alignment.
  - Tested coordinate transforms across Fit/Fill/Stretch modes.
  - Tested RTSP M4/M14 port extraction regex.
  - Unit tests passed (`./gradlew.bat test`), debug build passed, release build passed (`./gradlew.bat assembleRelease`).

### Production Release v1.2.0: UIBC Touch & Stylus Control (Completed)
- **Version**: `1.2.0` (versionCode 3)
- **Release Branch**: `main` (commit `b302b73`)
- **Git Tag**: [`v1.2.0`](https://github.com/abhi200110/Second_Screen/releases/tag/v1.2.0)
- **Artifact**: `SecondScreen-v1.2.0.apk` (10.8 MB, signed with APK Signature Scheme v2 & v3)
- **Included Features**:
  - **User Input Back Channel (UIBC)**: WFD Specification Section 4.11 binary protocol engine supporting SingleTouch, MultiTouch, and Pen/Stylus input from OnePlus Pad 2 to Windows desktop.
  - **Zero-Latency Network Client**: UIBC TCP transport with `TCP_NODELAY` and non-blocking backpressure channel (`DROP_OLDEST`).
  - **Coordinate Transformation**: Sub-pixel normalization mapping touch input to video resolution across `FIT`, `FILL_CROP`, and `STRETCH` scaling modes.
  - **Gesture Protection & Accessibility**: 3-finger tap and floating overlay buttons ensuring host controls remain accessible while full-screen touch control is active.
  - **Antigravity Companion UI Extension**: Side-pane extension for real-time tablet telemetry, 1-click ADB commands, live tablet screen snapshot, and filtered logcat terminal.
  - **Comprehensive Automated Tests**: 100% test pass rate on `ProtocolTest` and `UibcTest`.

### Windows Discovery & MS-MICE TXT Fix (Completed)
- **MS-MICE DNS-SD / mDNS Compliance (`MiceDiscoveryService.kt`)**:
  - Enclosed `container_id` in `{...}` curly braces (`{$containerUuid}`) as strictly required by `[MS-MICE]` Section 2.2.1 for Windows 10/11 GUID parsers.
  - Added explicit `wfd_ctrl_port` (`7236`) TXT attribute so Windows resolves the RTSP endpoint directly from DNS-SD.
- **P2P Discovery De-Confliction (`MainActivity.kt`)**:
  - Removed competing discovery loops and restricted `p2pController.startDiscovery` strictly to `DIRECT_P2P` mode.
  - Eliminated repetitive `Discovery failed: Internal Framework Error (code 0)` during Wi-Fi Router mode.

### Continuous P2P Discovery, Windows Unpairing & RTSP Hardening (Completed)
- **`system_server` WorkSource Crash Resolution (`WfdShellHelper.kt`)**:
  - Identified that calling `discoverPeers` from UID 2000 on Android 14/16 (`com.android.server.wifi.p2p.WifiP2pServiceImpl`) triggered a fatal `createMergedRequestorWs` exception because UID 2000 has `packageName=null`.
  - The exception severed the Binder channel, wiping `mWfdInfo` in `system_server` and killing WFD beaconing.
  - Resolved by having `WfdShellHelper` solely maintain `setWfdInfo(PrimarySink, Port 7236)` under UID 2000, while the application process (`com.example.pad2display`, UID 10185) manages `discoverPeers()` safely with its valid package context.
- **Continuous 40-Second P2P Discovery Re-arming (`MainActivity.kt`)**:
  - Android Wi-Fi Direct scans inherently time out after 120 seconds. Previously, `LaunchedEffect(Unit)` only called `startDiscovery` once and stopped because `isDiscoveryActive` was marked `true`.
  - Implemented continuous 40-second periodic re-arming loop; gracefully handles `BUSY (code 2)` without UI noise while ensuring the 802.11 P2P radio remains permanently active and discoverable over the air.
- **RTSP Server `EADDRINUSE` Race Condition Elimination (`rtsp/RtspServer.kt`)**:
  - Added a 5-attempt retry loop with exponential backoff and `SO_REUSEADDR` around `ServerSocket.bind("0.0.0.0", 7236)` to gracefully handle rapid session restarts or socket teardown without throwing `BindException`.
- **Stale Windows Miracast Device Clearing (`scratch/unpair.ps1`)**:
  - Discovered that Windows had cached a stale paired Association Endpoint (`SWD\WIFIDIRECT\<p2p-mac>#MIRACAST`, `IsPaired=True`) from a previous test run with old WPS credentials.
  - Cleared stale pairing cleanly via WinRT `DeviceInformationPairing.UnpairAsync()`, allowing Windows to perform a fresh discovery and handshake.
- **P2P Disconnect False-Alarm Loop Elimination (`P2pDiagnostics.kt` & `SecondScreenService.kt`)**:
  - Identified that whenever `requestConnectionInfo()` ran while no P2P group was active (such as on activity resume or network events), it was unconditionally triggering `onP2pDisconnected()`.
  - This caused `disconnectSession()` to continuously tear down the RTSP server and attempt to re-bind port 7236 while the socket was still in kernel teardown, causing the red `RTSP Server error: bind failed: EADDRINUSE` message.
  - Resolved by tracking `wasGroupFormed` in `P2pDiagnosticsController` and only firing `onP2pDisconnected()` on actual group teardown transitions, and guarding `disconnectSession()` against redundant restarts when already in discovery standby.

### UIBC Touch Support & Connection Reliability Fix (Completed)
- **Wi-Fi Display Spec v1.1.0 & ABNF Compliance (`rtsp/RtspServer.kt`)**:
  - Grounded in official WFD Specification Section 4.11 and Microsoft `[MS-WFDPE]`:
    - Updated `wfd_uibc_capability` to eliminate illegal whitespace after semicolons and advertise required HIDC support:
      `wfd_uibc_capability: input_category_list=GENERIC, HIDC;generic_cap_list=Keyboard, Mouse, SingleTouch, MultiTouch;hidc_cap_list=Keyboard/USB, Mouse/USB, MultiTouch/USB, Gesture/USB, RemoteControl/USB;port=none\r\n`
    - Advertising HIDC support is required by Windows Miracast to enable the "Allow mouse, keyboard, touch, and pen input from this device" checkbox in the `Win + K` Cast flyout.
- **RTSP Negotiation & Port Persistence Across M4 / M14 (`rtsp/RtspServer.kt`)**:
  - Re-ordered `SET_PARAMETER` parsing to evaluate UIBC settings prior to responding to `wfd_trigger_method: SETUP`, preventing UIBC negotiation from being silently skipped during combined M5 trigger messages.
  - Persisted `negotiatedUibcPort` across separate M4 and M14 messages to accommodate Windows variations where the port is communicated in M4 and activated in M14 without repeating the port.
  - Re-verified and triggered UIBC connection immediately post-PLAY upon receiving 200 OK for M7 PLAY.
- **UIBC Asynchronous Connection Worker & Retry Loop (`uibc/UibcManager.kt`)**:
  - Resolved immediate failure race condition: Windows frequently takes 1–3 seconds after M4 to open its incoming UIBC TCP server. Previously, `connect()` failed immediately upon receiving `Connection refused` without retrying.
  - Implemented a 30-attempt background retry loop (1-second intervals) ensuring the UIBC channel automatically locks onto the Windows input port as soon as the media stream starts.
  - Added connection state guard (`_isUibcConnected.value && activeSocket?.isConnected == true`) to prevent tearing down active sessions.
- **Android 16 Kernel Socket Routing over P2P Interface (`uibc/UibcManager.kt`)**:
  - Resolved issue where unbound sockets to Windows (`192.168.137.1`) were routed by the Linux kernel out of `wlan0` to the default gateway.
  - Dynamically detects the local network interface IP matching the destination subnet or P2P interface (`p2p0`) and binds the socket locally prior to calling `connect()`.
- **UI Overlay Feedback & Status Distinctions (`MainActivity.kt`)**:
  - Enhanced overlay badge and telemetry to distinguish:
    - `Touch/Pen Active` (Green: connected and streaming events)
    - `Touch Paused` (Orange: user toggled off)
    - `UIBC Connecting...` (Blue: port negotiated, connection worker actively retrying)
    - `UIBC Inactive (Win+K: Allow Input)` (Grey: hints user to ensure the input checkbox is checked in Windows Cast flyout).
- **Automated Test Suite Expansion & Release Validation**:
  - Added unit tests in `UibcTest.kt` verifying ABNF capability syntax, port persistence across M4/M14, and combined M5 trigger/UIBC handling.
  - Passed `./gradlew.bat test` (100% pass across all variants), `./gradlew.bat assembleDebug`, and `./gradlew.bat assembleRelease`.
  - Installed and verified live on physical OnePlus Pad 2 (`<device-serial>`).

### UIBC Touch Click Precision & Auto-Dismiss Overlay Fix (Completed)
- **Cursor Positioning Before Mouse Down (`MainActivity.kt`)**:
  - Identified that Windows User-Mode Driver Framework (`WUDFHost.exe` / `Miracast display port driver V3`) updates mouse cursor positioning and hover states upon receiving `MOUSE_MOVE_TOUCH_MOVE`.
  - During stationary taps on the Android touchscreen, Android only emits `ACTION_DOWN` followed by `ACTION_UP` without any intermediate move events.
  - Without a prior move event, Windows processed button down events at whatever location the mouse was previously parked (or at default `(0, 0)`), preventing single or double taps from clicking the intended app icon or UI button.
  - Resolved by dispatching `GenericInputType.MOUSE_MOVE_TOUCH_MOVE` immediately before `GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN`, ensuring the Windows cursor snaps to the exact target coordinates prior to the left button down event.
- **Controls Overlay Auto-Dismissal (`MainActivity.kt`)**:
  - Added a `LaunchedEffect(showControls)` timer that automatically hides the top control banner after 4 seconds of inactivity.
  - Prevents the large overlay card from permanently obstructing apps, browser tabs, or window titlebars in the upper half of the Windows desktop.
  - Full controls can be recalled instantly via the top-right floating mini-button or a 3-finger tap gesture.

### Milestone 11: Modern Visily UI Architecture & User/Developer Mode Decoupling (Completed)
- **UI Architecture & Presentation Decoupling**:
  - Completely redesigned the application presentation layer adhering to the 8 design mockups in `docs/visily-multiscreens.pdf`.
  - Refactored `MainActivity.kt` from a monolithic 1,561-line file down to ~130 lines, delegating presentation to `MainAppScaffold` and state lifecycle to the active Foreground Service (`SecondScreenService`).
- **5-Tab Bottom Navigation (`ui/NavTab.kt` & `ui/MainAppScaffold.kt`)**:
  - Implemented 5 primary tabs: `Home`, `Display`, `Audio`, `Input`, `Settings`.
  - Styled with the Visily dark theme palette (`#0F121A` background, `#161C27` surface, `#1D2433` cards, `#2563EB` electric blue, `#10B981` emerald green).
- **User Mode vs. Developer Mode Separation**:
  - **User Mode**: Minimal, clean, non-intrusive UI for standard users. Focuses on 1-tap connection, display scaling, audio routing, and input toggles.
  - **Developer Diagnostics (`ui/DeveloperScreen.kt`)**: Accessible via the top bar analytics icon or Settings. Exposes deep real-time protocol telemetry (RTSP states, session IDs, CSeq, MPEG-TS/UDP metrics, Snapdragon hardware decoder status, MS-MICE discovery, and scrolling live event stream).
- **Minimal Session Overlay in Fullscreen (`ui/FullscreenPlayerScreen.kt`)**:
  - During streaming, video occupies the full display via `SurfaceView` with `DisplayScaleMode` (Fit, Fill/Crop, Stretch).
  - An unobtrusive floating status pill (`● Connected • 2736×1824 • 60 FPS`) auto-hides after 3.5 seconds to leave the mirrored Windows desktop 100% unobstructed.
  - Tapping reveals a sleek translucent action bar: `[ Back ] [ Fit / Fill / Stretch ] [ Touchback (On/Off) ] [ Resolution Dropdown ] [ Refresh Keyframe ] [ Disconnect ]`.
- **Android Studio Compose Previews**:
  - Added dedicated `@Preview` definitions with tablet screen dimensions (`1000dp x 700dp`) across all screens (`HomeScreen`, `SessionScreen`, `DisplayScreen`, `AudioScreen`, `InputScreen`, `SettingsScreen`, `DeveloperScreen`).
  - Enables live UI design, split preview, and interactive mode directly inside Android Studio without requiring a physical device or emulator.
- **Automated Verification & Release Quality**:
  - Passed `./gradlew.bat test` (100% pass across all unit test tasks).
  - Passed `./gradlew.bat assembleDebug` and `./gradlew.bat assembleRelease` with 0 errors.

### Production Release v1.3.0: Modern Visily UI Architecture (Completed)
- **Version**: `1.3.0` (versionCode 4)
- **Release Branch**: `main`
- **Git Tag**: [`v1.3.0`](https://github.com/abhi200110/Second_Screen/releases/tag/v1.3.0)
- **Artifact**: `SecondScreen-v1.3.0.apk`
- **Included Features**:
  - **Modern Visily Design**: Complete redesign of presentation layer with dark theme palette, responsive tablet cards, and 5-tab bottom navigation (`Home`, `Display`, `Audio`, `Input`, `Settings`).
  - **User Mode vs. Developer Mode**: Clean, simple, non-intrusive UI for normal users; comprehensive technical telemetry console (`ui/DeveloperScreen.kt`) accessible on demand.
  - **Decoupled Architecture**: Decoupled UI presentation from streaming and protocol lifecycles; `MainActivity.kt` reduced from 1,561 to 130 lines.
  - **Minimal Session Overlay**: Auto-hiding floating status badge (`● Connected • 2736×1824 • 60 FPS`) and tap-to-reveal action toolbar during fullscreen streaming.
  - **Android Studio Compose Previews**: Full `@Preview` support for all screens in tablet dimensions (`1000dp × 700dp`) with interactive mode.
  - **Quality Assurance**: 100% test pass rate across all unit tests; debug and release builds verified.

### Milestone 10.5: UIBC Touch Click Precision & Smart App Launching (Completed)
- **Root-Cause Analysis of Windows App Launch Failure**:
  - **Desktop Double-Click Semantics**: On Windows desktops and Explorer file lists, a single click only selects or focuses the target icon; opening or launching requires a double-click (`WM_LBUTTONDBLCLK`).
  - **Touchscreen Finger Drift vs. Windows `SM_CXDOUBLECLK`**: On high-resolution touchscreens (OnePlus Pad 2's 3000x2120 panel), successive human finger taps naturally jitter/drift by 10–30 pixels. The Windows User-Mode Driver Framework (WUDF) enforces a strict 4-pixel spatial bounding box (`SM_CXDOUBLECLK`). When two rapid taps fall outside this 4px box, Windows registers them as separate single clicks, failing to trigger app launch.
  - **Debounce Hold Duration**: Instantaneous (0ms) down-to-up transitions were filtered by Windows driver debouncing.
- **WFD UIBC Protocol Alignment (`uibc/UibcProtocol.kt`)**:
  - Aligned Common Packet Header octets strictly with WFD Specification Table 12:
    - Octet 0: Version (3 bits = 0), Timestamp flag `T` (1 bit), Reserved (4 bits = 0).
    - Octet 1: Reserved (4 bits = 0), Input Category (4 bits = 0 Generic).
  - Implemented `buildGenericKeyEvent(isDown, keyCode1, keyCode2)` (12 bytes, 16-bit aligned) to dispatch generic keyboard events (e.g., Windows context menu key `VK_APPS = 0x5D`).
- **High-Precision Click Engine & Synthesizer (`uibc/UibcManager.kt`)**:
  - `sendClick(x, y, isDouble)`:
    - Sends `MOUSE_MOVE` to lock cursor position and hover focus.
    - Emits `LEFT_MOUSE_DOWN` with 40ms press hold to satisfy Windows message queue debouncing.
    - For double clicks: holds 50ms inter-click interval and fires second click at the **EXACT SAME coordinate (0.0px drift)**, guaranteeing 100% compliance with Windows `SM_CXDOUBLECLK` (4px tolerance).
  - `sendRightClick(x, y)`: Positions cursor and emits Windows Context Menu (`VK_APPS = 0x5D`).
  - Added reactive controls: `isSmartDoubleClickEnabled` (default true), `isDoubleTapStabilizerEnabled` (default true), and `isLongPressRightClickEnabled` (default true).
- **Multi-Gesture Touch & UI Integration (`ui/FullscreenPlayerScreen.kt` & `ui/InputScreen.kt`)**:
  - **Smart Double-Click (Tap to Open)**: Single stationary tap on screen synthesizes high-precision double-click, launching Windows apps immediately on the first tap.
  - **Double-Tap Coordinate Stabilization**: Successive taps within 450ms and 65px snap to the initial tap coordinate, eliminating finger jitter.
  - **Drag & Select**: Motion exceeding 18px threshold transitions to mouse drag (`LEFT_MOUSE_DOWN` + continuous `MOUSE_MOVE`).
  - **Long-Press Context Menu**: 550ms stationary hold triggers haptic feedback and sends Windows right-click.
  - **Floating Player Overlay Toggle**: 1-tap `[Tap: Open Apps ⚡]` / `[Tap: 1x Click 🖱️]` toggle button.
  - **Fill-Crop Scaling Fix**: Applied `wrapContentWidth(unbounded = true)` preventing Compose `maxWidth` clamping.
- **Automated Unit Testing & Build Quality**:
  - Added unit tests in `UibcTest.kt` verifying generic key packet framing, coordinate stabilization math, and default precision settings.
  - Verified `./gradlew.bat test`, `./gradlew.bat assembleDebug`, and `./gradlew.bat assembleRelease` pass with 0 errors.

### Milestone 10.6: Windows Virtual HID Framework (HIDC) Touchscreen Support (Completed)
- **Windows Virtual HID Framework (HIDC / `vhf.sys`) Touchscreen Protocol Integration**:
  - In addition to UIBC Category 0 (GENERIC), the Windows 10/11 Miracast stack employs the Virtual HID Framework (`vhf.sys` / `WUDFHost.exe`) for native OS-level touch and pointer injection.
  - Implemented UIBC Category 1 (`HIDC`):
    - `WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR`: Microsoft official sample 82-byte HID report descriptor with 15-bit subpixel X/Y coordinate range (`0..32767`), Tip Switch, In Range, Contact ID, and Contact Count.
    - `buildHidcReportDescriptorPacket`: Common header (4 bytes, Category = 1 HIDC) + HIDC message header (Path = 1 USB, Type = 3 MultiTouch, Usage = 1 Report Descriptor, Length = 82) + 82-byte descriptor payload + 1-byte 16-bit alignment padding (total 92 bytes).
    - `buildHidcTouchReportPacket`: 8-byte Touch Report mapping normalized video coordinates to 15-bit Little-Endian USB HID coordinates (`Tip Switch`, `In Range`, `Contact ID`, `X`, `Y`, `Contact Count`).
    - `buildHidcMouseReportPacket`: Standard 4-byte USB Mouse Boot Report (`buttons`, `dx`, `dy`, `wheel`).
    - `buildHidcKeyboardReportPacket`: Standard 8-byte USB Keyboard Boot Report with USB HID key code mapping (e.g. `0x65` for Application Menu key).
- **Driver Initialization & Device Registration**:
  - Transmits `WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR` immediately upon TCP connect to Windows port 50000, signaling `WUDFHost.exe` to invoke `VhfCreate` and instantiate the virtual "HID-compliant touch screen" device in Windows Device Manager.
- **Triple-Stack Parallel Input Dispatch**:
  - `sendTouchEvent`: Dispatches HIDC Touch Report, HIDC Mouse Report (relative deltas), and Generic Touch Report simultaneously for universal Windows Miracast compatibility.
  - `sendClick`: High-precision click engine sending synchronized HIDC touch contact, HIDC mouse button, and generic click events.
  - `sendKeyEvent`: Sends HIDC keyboard reports and generic VK codes.
- **Video Dimension Synchronization**:
  - Updated `FullscreenPlayerScreen.kt` to feed active decoded video dimensions (`videoW`, `videoH`) directly to `UibcManager.setVideoDimensions`.
- **Comprehensive Unit Test Suite & Build Verification**:
  - Added unit tests in `UibcTest.kt`: `testHidcReportDescriptorPacketFraming`, `testHidcTouchReportPacketFraming`, `testHidcMouseReportPacketFraming`, and `testHidcKeyboardReportPacketFraming`.
  - 100% test pass rate across all 25 unit tests (`./gradlew.bat test`).
  - Verified `./gradlew.bat clean test assembleDebug assembleRelease` on `dev` branch with 0 errors.
- **Lift-Off Contact Count & Stream Cleansing Fix**:
  - **Lift-off Contact Count Fix**: Set contactCount = 1 in uildHidcTouchReportPacket for both touch down and lift-off reports per Microsoft Touchscreen specification. Previously, contactCount = 0 on lift-off caused Windows\'s HID parser to completely ignore the lift-off event, leaving the touch contact permanently stuck down in Windows memory and preventing subsequent clicks.
  - **Interference Elimination**: Removed interleaved unregistered Mouse reports and Generic Category 0 reports on the UIBC socket. When Windows negotiates HIDC with generic_cap_list=none, all touch events are delivered cleanly over the virtual Touchscreen device.
  - **Initial Touch State Cleansing**: Removed preliminary move event on ACTION_DOWN in FullscreenPlayerScreen.kt to allow stationary taps to execute clean Down -> Up transitions.




### Milestone 11: Lovable UI Design System Redesign (Completed)
- **Design System Adaptation (`pixel-perfect-session-bridge`)**:
  - Implemented the Lovable modern workspace design system with day and night palettes in `ui/Theme.kt`.
  - **Color Tokens**:
    - Night Mode: Deep calm slate (`#161822`), panel (`#1F2230`), panel2 (`#282C3D`), line border (`#373C50`), foreground (`#F1F2F6`), muted (`#969AB0`), primary violet (`#7C6EF7`), accent mint (`#34D399`), warn amber (`#FBBF24`), danger coral (`#F87171`).
    - Day Mode: Clean airy workspace (`#F8F9FA`), panel (`#FFFFFF`), panel2 (`#F1F3F5`), line border (`#E2E5E9`), foreground (`#1E2028`), muted (`#6C7280`), primary indigo (`#5B4DE6`), accent emerald (`#059669`).
    - Dynamic Day/Night theme toggling with `ThemeState.themeMode` (`LIGHT`, `DARK`, `SYSTEM`).
- **5-Tab Navigation Architecture (`ui/NavTab.kt` & `ui/MainAppScaffold.kt`)**:
  1. **Overview (`ui/HomeScreen.kt`)**:
     - Top breadcrumb (`Your workspace / Overview`) + link frequency badge.
     - Rich Hero showcase banner with tablet visual (`workspace_display`), "SecondScreen." bold title, "More room for what's next — your PC, full size, on your tablet", "Connect to PC" action button, and 3K resolution pill tag.
     - Live receiver status card with pulsing status dot + 1-tap connection mode toggle (Wi-Fi Router MS-MICE vs Direct P2P).
     - 4-Stage Stepper: `01 Discovering` → `02 Connecting` → `03 Negotiating` → `04 Streaming` with completed checkmarks.
     - Recent connections section with 3 PC cards (Studio Desktop, Workstation 04, Lab Notebook) and online status.
     - "On the horizon" roadmap grid (Audio passthrough, Touch & stylus, Auto-reconnect, Background streaming).
  2. **Session (`ui/SessionScreen.kt`)**:
     - Live connection controls with connected device header and status badge.
     - Dual metric cards for active Resolution (e.g. `2736 × 1824`) and Frame rate (`60 FPS`).
     - Display scaling segmented buttons (`Fit`, `Fill`, `Stretch`).
     - Audio routing segmented buttons (`Passthrough`, `Mute`, `Local`).
     - Input mode segmented buttons (`Touch`, `Stylus`, `Keyboard`).
     - Background streaming toggle & auto-reconnect signal drop test button.
     - Session uptime & throughput telemetry readout.
     - Primary action buttons: "Enter Fullscreen" and "Disconnect".
  3. **Mirror (`ui/MirrorScreen.kt`)**:
     - Dedicated Mirror tab view with preview video feed embedded via `SurfaceView`.
     - Top persistent telemetry banner: `● MIRRORING` + resolution and FPS.
     - Tap-to-reveal floating toolbar: Scale mode pill, Controls, Diagnostics, Fullscreen, and Disconnect.
  4. **Diagnostics (`ui/DeveloperScreen.kt`)**:
     - Full developer telemetry groups: Connection, RTSP, RTP, MediaCodec Decoder, and Performance bars (CPU %, GPU %, Thermal °C, Memory MB, Hardware).
     - Interactive actions: "Request IDR Keyframe" & "Clear Event Logs".
     - Auto-scrolling live terminal event logs with color-coded log levels.
  5. **Settings (`ui/SettingsScreen.kt`)**:
     - Appearance panel: Day / Night / System theme switcher.
     - Device profile panel: OnePlus Pad 2 specifications.
     - Preferred resolution: 3K Native (7:5), 1080p (16:9), 1200p (16:10), 720p.
     - Default scaling and audio routing selectors.
     - Behaviour & touch ergonomics toggles: screen keep-awake, smart double-click, coordinate stabilization, and long-press right click.
- **Responsive Tablet Shell (`ui/components/TopBar.kt` & `ui/MainAppScaffold.kt`)**:
  - Tablet Landscape (`width >= 600.dp`): Integrated capsule navigation pill bar inside top header, optimized for the OnePlus Pad 2 7:5 landscape display.
  - Phone / Portrait: Compact bottom navigation bar with responsive layout.
  - Top header features Signal gradient brand logo, "SecondScreen" title, "RECEIVER" pill badge, live status dot, and 1-tap Day/Night theme toggle.
- **Build Quality & Test Verification**:
  - 100% unit tests passing (`./gradlew.bat test`, 25/25 test cases).
  - Clean debug and release builds verified (`./gradlew.bat assembleDebug assembleRelease`).
  - Generated debug APK (`app-debug.apk`, 17.0 MB) and release APK (`app-release.apk`, 11.1 MB).


### Milestone 11.1: 100% Real Live Protocol & System Telemetry (Mock Data Elimination) (Completed)
- **Zero Mock Data Policy**:
  - Completely purged all synthetic, hardcoded, or simulated placeholder data from the Lovable UI.
  - All metrics, readouts, device names, and graphs are strictly backed by live Kotlin `StateFlow` primitives from `SecondScreenService`, `RtspEngineState`, `RtpReceiverStats`, `UibcState`, and Android runtime statistics.
- **Overview Screen Dynamic Source & Setup Guide (`ui/HomeScreen.kt`)**:
  - Removed fictitious `Studio Desktop`, `Workstation 04`, and `Lab Notebook` mock device cards.
  - When streaming: Displays the real connected Windows PC hostname/IP, active resolution, live FPS, and connection mode with 1-tap "Open Fullscreen" and "Disconnect" actions.
  - When idle: Displays an intuitive 3-step Windows Cast quick-start guide:
    1. `Win + K`: Press `Windows + K` on PC to open the wireless display flyout.
    2. `Select OnePlus Pad 2`: Click the tablet in the wireless display list.
    3. `Enable Input`: Tick "Allow mouse, keyboard, touch, and pen" for native touchscreen control.
  - Replaced dummy future roadmap with real built-in engine capabilities (Hardware H.264 Qualcomm `c2.qti.avc.decoder`, Windows Virtual Digitizer KMDF HIDC, Native 3K 7:5 EDID Synthesis, Dual Mode Engine MS-MICE & P2P).
- **100% Live Protocol & Performance Telemetry (`ui/DeveloperScreen.kt`)**:
  - **Connection Subsystem**: Real connection lifecycle state (`DISCOVERING`, `CONNECTING`, `NEGOTIATING`, `STREAMING`), active mode (`MS-MICE` vs `DIRECT_P2P`), remote source IP, mDNS discovery status on port 7250, and WFD beacon status.
  - **RTSP Control Channel**: Live RTSP server engine state, active RTSP Session ID, bound local port (`TCP/7236`), client connection status, and keep-alive probe counter.
  - **RTP Media Transport**: UDP port 19000, real packet count from `rtpStats.packetsReceived`, cumulative data ingest in megabytes, live calculated bitrate (Mbps), and payload type (`PT=33 MPEG-TS`).
  - **Hardware Decoder**: Qualcomm Snapdragon 8 Gen 3 decoder (`c2.qti.avc.decoder`), real decoded video dimensions (e.g., `2736x1824`), dynamic aspect ratio detection, real rendering FPS, and `SurfaceView (Zero Copy)` presentation.
  - **UIBC Virtual Touchscreen**: Active touch stack status, driver model (`Windows KMDF VhfCreate`), live packet counter (`uibcState.packetsSent`), smart double-click status (`Active 0.0px drift`), and last touch event descriptor.
  - **Process Memory & Hardware**: Real JVM heap utilization (used, allocated, maximum limit in MB via `Runtime.getRuntime()`) with live proportional progress bar and Snapdragon 8 Gen 3 chipset identification.
  - **Protocol Event Logs**: Live event stream with timestamps and color-coded severity levels (`INFO`, `WARN`, `ERROR`), with interactive "Request IDR Keyframe" and "Clear Event Logs" controls.
- **Session Screen Streamlining (`ui/SessionScreen.kt`)**:
  - Removed dummy "Simulate signal drop" button; integrated real UIBC multi-touch input toggle and background streaming service controls.
- **Verification & Deployment**:
  - 100% unit tests passing (`./gradlew.bat test`, 25/25 test cases).
  - Both debug and release builds verified clean (`./gradlew.bat assembleDebug assembleRelease`).
  - Successfully deployed to physical OnePlus Pad 2 (`<device-serial>`) via ADB and verified live via on-device screenshots across both light and dark themes.
  - Merged into `dev` branch per Git workflow rules.


### Milestone 11.2: PC Audio Streaming & Low-Latency Playback (Completed)
- **MPEG-TS Elementary Audio Demuxing (`media/TsDemuxer.kt`)**:
  - Dual stream PID detection: Auto-discovers both video (`streamId in 0xE0..0xEF`) and audio (`streamId in 0xC0..0xDF` or `0xBD`) PIDs.
  - Program Association Table (PAT, PID `0x0000`) and Program Map Table (PMT) parsing: Directly inspects elementary stream descriptors:
    - Stream type `0x0F` / `0x11`: AAC Audio (ADTS / LATM)
    - Stream type `0x83`: LPCM Audio
    - Stream type `0x1B` / `0x24`: AVC / HEVC Video
  - Independent audio frame reassembly buffer and monotonic PTS timestamp synchronization (`onAudioAccessUnit(data, length, ptsUs, isAac)`).
- **Low-Latency PC Audio Engine (`media/AudioPlayer.kt`)**:
  - **ADTS Frame Parser (`AdtsHeader`)**:
    - High-precision bitstream parsing for MPEG-4 AAC-LC ADTS headers (12-bit syncword `0xFFF`, sampling rates 7.35 kHz–96 kHz, mono/stereo/surround channel configurations, frame length bounding).
    - AudioSpecificConfig (`csd-0`) binary generator for immediate MediaCodec initialization without waiting for decoder discovery delays.
  - **Hardware AAC Decoding**:
    - Leverages Android `MediaCodec` (`audio/mp4a-latm` / Qualcomm Hexagon audio DSP) with `KEY_LOW_LATENCY = 1`.
  - **Wi-Fi Display LPCM Decoding**:
    - Supports uncompressed 16-bit 48kHz stereo PCM (Wi-Fi Display Spec Section 5.2.2.1) with Big-Endian to Little-Endian sample conversion.
  - **Low-Latency Rendering (`AudioTrack`)**:
    - Configured with `PERFORMANCE_MODE_LOW_LATENCY`, `USAGE_MEDIA`, `CONTENT_TYPE_MOVIE`.
    - Buffer underrun / jitter protection with non-blocking queue (`LinkedBlockingQueue`).
    - Dynamic volume scaling (`setVolume(0.0f..1.0f)`) and instant mute control (`setMuted(Boolean)`).
- **Service & UI Integration**:
  - `SecondScreenService.kt`: Managed audio lifecycle with automatic start on RTSP PLAY, pause on teardown, and release on service destroy.
  - `SessionScreen.kt`: Audio routing selector (`Speaker`, `Mute`, `Passthrough`) and live audio codec badge.
  - `FullscreenPlayerScreen.kt`: Floating toolbar quick toggle for `[Audio On]` / `[Muted]` with volume icons.
  - `DeveloperScreen.kt`: Dedicated **AUDIO SUBSYSTEM (MPEG-TS)** and **AUDIO PIPELINE ARCHITECTURE** diagnostic cards.
- **Automated Verification & Quality**:
  - 100% unit tests passing (`./gradlew.bat test`), including new comprehensive audio test suite in [`AudioTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/AudioTest.kt).
  - Clean debug and release builds verified (`./gradlew.bat assembleDebug assembleRelease`).


### Milestone 12: HEVC / H.265 Hardware Video Decoding (Completed)
- **HEVC Parameter Set Caching & Aggregation (`media/VideoDecoder.kt`)**:
  - High-efficiency 2-byte NAL unit parsing: `(headerByte ushr 1) and 0x3F` extracting standard ITU-T H.265 / ISO/IEC 23008-2 NAL types:
    - VPS (`32`, `0x20`): Video Parameter Set
    - SPS (`33`, `0x21`): Sequence Parameter Set
    - PPS (`34`, `0x22`): Picture Parameter Set
    - IDR Keyframes: `19` (IDR_W_RADL), `20` (IDR_N_LP), `21` (CRA_NUT)
  - Parameter set aggregation (`buildHevcCsd0`): Constructs concatenated Annex-B 4-byte start-coded VPS + SPS + PPS buffer in `csd-0` required by Android `MediaCodec` for `video/hevc`.
  - Dynamic hardware decoder switching: Seamlessly switches between `MediaFormat.MIMETYPE_VIDEO_AVC` (`c2.qti.avc.decoder`) and `MediaFormat.MIMETYPE_VIDEO_HEVC` (`c2.qti.hevc.decoder`) on Snapdragon 8 Gen 3 with `KEY_LOW_LATENCY = 1` and expanded 3 MB input buffers.
  - Automatic stream codec mismatch detection: Self-heals and auto-reconfigures decoder standard upon inspecting incoming elementary stream NAL units.
- **MPEG-TS PMT Stream Type Detection (`media/TsDemuxer.kt`)**:
  - Parses Program Map Table (PMT) elementary stream descriptors:
    - Stream Type `0x24`: H.265 / HEVC video (`isVideoHevc = true`)
    - Stream Type `0x1B`: H.264 / AVC video (`isVideoHevc = false`)
  - Dynamic `onVideoCodecChanged` callback triggers instantaneous decoder reconfiguration upon stream standard transitions.
- **RTSP MS-WFDPE HEVC Signaling (`rtsp/RtspServer.kt`)**:
  - Advertises `microsoft_video_codecs: 01 00000003` in M3 capabilities response per `[MS-WFDPE]` Section 2.2.2.1, indicating HEVC Main and Main 10 profile support to Windows 10/11.
  - Inspects `SET_PARAMETER` requests for `microsoft_video_codecs` and pre-configures decoder pipeline via `onVideoCodecSelected`.
- **UI & Telemetry Integration**:
  - `DeveloperScreen.kt`: Dynamic hardware decoder readout displaying live active component (`c2.qti.hevc.decoder` / `c2.qti.avc.decoder`) and active video standard (`H.265 / HEVC` / `H.264 / AVC`).
  - `MainAppScaffold.kt`: Connected service state flows `activeVideoCodec` and `activeDecoderName` to UI.
  - `SettingsScreen.kt`: Updated hardware profile to reflect dual Qualcomm AVC/HEVC hardware decoders.
- **Automated Verification**:
  - Created [`HevcTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/HevcTest.kt) covering 2-byte NAL parsing, multi-NAL Annex-B stream extraction, `csd-0` construction, and PMT 0x24/0x1B stream type switching.
  - 100% unit tests passing (`./gradlew.bat test`, 32/32 test cases).
  - Verified clean debug and release builds (`assembleDebug`, `assembleRelease`).


### Milestone 13: Active Stylus Pressure & Tilt Support (Completed)
- **Microsoft Windows Pen Digitizer HID Report Descriptor (`uibc/UibcProtocol.kt`)**:
  - Grounded in official Microsoft Hardware Dev Center pen specifications.
  - 92-byte HID Report Descriptor (`WINDOWS_PEN_REPORT_DESCRIPTOR`, Report ID 2) declaring:
    - Usage Page `0x0D` (Digitizers), Usage `0x02` (Pen), Usage `0x20` (Stylus).
    - Tip Switch, Barrel Switch (stylus side button), Eraser, Invert, and In-Range hover proximity.
    - 15-bit high-resolution absolute coordinates (0..32767) mapped to display dimensions.
    - 12-bit Tip Pressure (0..4095) for ultra-fine Windows Ink stroke variation.
    - Signed 8-bit X and Y tilt angles (-90° to +90°).
- **HIDC Pen Report Packet Construction (`buildHidcPenReportPacket`)**:
  - Encapsulates 10-byte Pen Report into standard WFD UIBC binary packet:
    - Byte 0: Report ID (`0x02`)
    - Byte 1: Status Byte (`Tip Switch | Barrel Switch | Eraser | Invert | In Range`)
    - Bytes 2-5: 16-bit X & Y coordinates (Little Endian)
    - Bytes 6-7: 16-bit Tip Pressure (0..4095)
    - Bytes 8-9: Signed 8-bit X & Y tilt angles (-90°..+90°)
- **Zero-Latency Stylus Pipeline & Hover Support (`FullscreenPlayerScreen.kt` & `UibcManager.kt`)**:
  - Dedicated stylus routing: Bypasses drag-slop (18px) and synthetic double-click logic when `toolType == TOOL_TYPE_STYLUS` / `TOOL_TYPE_ERASER` for instantaneous stroke start at exact contact coordinates.
  - Active hover tracking: Implemented `setOnHoverListener` on the player `SurfaceView` to track in-range stylus hover without touch contact, delivering real-time cursor positioning on Windows before pen-down.
  - Real-time trigonometric tilt computation from Android `AXIS_TILT` and `AXIS_ORIENTATION`.
- **UI Telemetry**:
  - `DeveloperScreen.kt`: Shows live stylus status (`ACTIVE`, pressure percentage, tilt angles).
- **Automated Verification**:
  - Created [`StylusTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/StylusTest.kt) with tests for descriptor integrity, hover reporting, 12-bit pressure scaling, signed tilt angles, barrel/eraser buttons, and liftoff.
  - 100% unit tests passing (`./gradlew.bat test`, 38/38 test cases).
  - Verified clean debug and release builds (`assembleDebug`, `assembleRelease`).


### Milestone 14: Network Drop & Auto-Reconnect Recovery (Completed)
- **Network Interface & Wi-Fi Monitor (`service/NetworkMonitor.kt`)**:
  - Leverages Android `ConnectivityManager.NetworkCallback` with Wi-Fi transport requests to detect instantaneous network loss, restore, and IP address roaming.
  - Resolves local Wi-Fi interface IPv4 addresses dynamically, ensuring mDNS advertisement (`MiceDiscoveryService`) and RTSP server sockets re-bind cleanly when the tablet changes subnets or associates with a new Wi-Fi access point.
- **Graceful Exponential Backoff Engine**:
  - Implemented paced retry progression: `1s` -> `2s` -> `4s` -> `8s` -> `15s` (max cap) to prevent socket starvation and network flooding during intermittent signal dropouts.
  - Exposes live retry attempt counter (`reconnectAttempts`) and auto-resets attempt count upon successful RTSP PLAY stream initiation.
- **Session Disconnect & Recovery State Machine (`service/SecondScreenService.kt`)**:
  - Automatically transitions state `STREAMING` -> `INTERRUPTED` on Wi-Fi loss, cleanly stopping media pipelines (`AudioPlayer`, `VideoDecoder`, `RtpReceiver`, `UibcManager`) without crashing the foreground service.
  - Restores standby listeners (`MiceDiscoveryService`, `MiceServer`, `RtspServer`) immediately when Wi-Fi is restored, enabling Windows `Win + K` to re-discover and reconnect in seconds.
- **UI & Telemetry Integration**:
  - `DeveloperScreen.kt`: Added **NETWORK RESILIENCE & RECOVERY** and **M16 KEEP-ALIVE & WATCHDOG** telemetry cards displaying live interface IP, link speed, backoff pacing strategy, and retry attempt counters.
- **Automated Verification**:
  - Created [`NetworkRecoveryTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/NetworkRecoveryTest.kt) testing backoff progression, network status transitions, and state machine lifecycle.
  - 100% unit tests passing (`./gradlew.bat test`, 42/42 test cases).
  - Verified clean debug and release builds (`assembleDebug`, `assembleRelease`).


### Protocol Bug Fix: UIBC Common Packet Header Bit Alignment & Pen Descriptor Registration (Completed)
- **Root-Cause Analysis (Wi-Fi Display Specification v1.1.0 Section 4.11.1 Figure 4-9)**:
  - Discovered that all 7 UIBC packet builders in `UibcProtocol.kt` (`buildGenericTouchEvent`, `buildGenericKeyEvent`, `buildHidcReportDescriptorPacket`, `buildHidcTouchReportPacket`, `buildHidcMouseReportPacket`, `buildHidcKeyboardReportPacket`, `buildHidcPenReportPacket`) were misinterpreting the 32-bit Common Packet Header layout.
  - Per WFD Spec Figure 4-9:
    - **Bits 0–2 (3 bits)**: Version (`0b000`)
    - **Bit 3 (1 bit)**: Timestamp flag `T` (`0`)
    - **Bits 4–7 (4 bits)**: **Input Category** (`0x00` = Generic, `0x01` = HIDC)
    - **Bits 8–15 (8 bits)**: **Reserved** (`0x00`)
    - **Bits 16–31 (16 bits)**: Total Length
  - Previously, `Input Category` was placed into Octet 1 (the Reserved byte), while Octet 0 (Bits 4–7) was hardcoded to `0x00`.
  - Because Windows specifically negotiated `input_category_list=HIDC; generic_cap_list=none`, Windows rejected every single incoming packet:
    1. Input Category was read as `0` (Generic, which Windows disabled).
    2. Octet 1 was read as non-zero (`0x01`), violating the all-zeros rule for the Reserved field.
    3. The payload was formatted as HIDC, causing the parser to fail and discard all Report Descriptors and Touch Reports.
- **Protocol & Engine Refactoring (`uibc/UibcProtocol.kt` & `uibc/UibcManager.kt`)**:
  - Restructured all 7 constructors to pack `Input Category` into Octet 0 (`((0 and 0x07) shl 5) or ((tBit and 0x01) shl 4) or (category.value and 0x0F)`), with Octet 1 strictly set to `0x00` (`Reserved`).
  - Added dual HID Report Descriptor dispatch upon UIBC socket connection: Transmits both the 82-byte Microsoft Touchscreen Descriptor (Report ID 1, `MultiTouch = 3`) and the 92-byte Microsoft Pen Digitizer Descriptor (Report ID 2, `SingleTouch = 2`) to Windows Virtual HID Framework (VHF).
  - Streamlined `FullscreenPlayerScreen.kt` to check atomic `uibcManager.isUibcConnected.value` directly, ensuring zero-latency touch capture without waiting on Compose recomposition passes.
- **Verification & Deployment**:
  - 100% unit tests passing (`./gradlew.bat test`, 49/49 test cases).
  - Both debug and release builds verified clean (`./gradlew.bat assembleDebug assembleRelease`).
  - Installed and verified live on physical OnePlus Pad 2 (`<device-serial>`) with confirmed UIBC touch event delivery over TCP port 50000.


### Protocol Bug Fix: UIBC Touch Lift-Off Contact Count & Driver Sanitization (Completed)
- **Root-Cause Analysis (Windows HID Class Driver & USB HID Digitizer Specification)**:
  - **Stuck Touch Contact Bug**: In `UibcProtocol.kt:buildHidcTouchReportPacket`, Byte 7 (`Contact count`) was hardcoded to `1` regardless of whether the finger was down (`isDown = true`) or lifted (`isDown = false`).
  - Per the USB HID Digitizer specification and Microsoft Learn Windows Touchscreen driver requirements, `Contact count` specifies the total number of contacts actively touching the screen surface.
  - When a lift-off packet was transmitted with `Tip Switch = 0`, `In Range = 0`, but `Contact count = 1`, Windows interpreted the report as inconsistent (declaring 1 contact active while finger 0 is lifted), dropping the lift-off event.
  - Consequently, Contact 0 remained permanently stuck in the `DOWN` state on Windows. All subsequent touches and taps were discarded by Windows as redundant inputs on an already-down contact, preventing single clicks and double-clicks from opening apps or folders.
  - **Unnegotiated Descriptor Cleanup**: In M4 `SET_PARAMETER`, Windows negotiated `hidc_cap_list=Keyboard/USB, Mouse/USB, MultiTouch/USB, Gesture/USB, RemoteControl/USB;port=50000`. `SingleTouch` (Pen) was not negotiated. Transmitting an unnegotiated HID Type 2 (`SingleTouch`) descriptor immediately after `MultiTouch` risked session reset by `WUDFHost.exe`.
- **Implementation & Bug Resolution**:
  - In [`UibcProtocol.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcProtocol.kt), updated `contactCount` to dynamic evaluation: `val contactCount = if (isDown) 1 else 0`. Lift-off reports now transmit `Tip Switch = 0`, `In Range = 0`, and `Contact count = 0`, allowing Windows to immediately emit `WM_POINTERUP` / `WM_LBUTTONUP` and complete click and double-click actions cleanly.
  - In [`UibcManager.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcManager.kt), cleansed `connect()` to dispatch strictly the negotiated `MultiTouch` Touchscreen Report Descriptor (82 bytes) to Windows VHF, avoiding unnegotiated device type conflicts.
  - In [`UibcTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/UibcTest.kt), added unit test assertions validating that `upCount == 0` on lift-off.
- **Verification**:
  - 100% unit tests passing (`./gradlew.bat test --no-daemon`, 49/49 test cases).
  - Clean debug and release builds verified (`./gradlew.bat assembleDebug --no-daemon`, `./gradlew.bat assembleRelease --no-daemon`).
  - Changes safely merged into `dev` integration branch (commits `4db2f56` and `2488ece`).


### Workspace Audit Skill Added (`secondscreen-audit`)
- **Skill Location**: [`.agents/skills/secondscreen-audit/SKILL.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/.agents/skills/secondscreen-audit/SKILL.md)
- **SCA Reference**: [`.agents/skills/secondscreen-audit/references/sca-audit.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/.agents/skills/secondscreen-audit/references/sca-audit.md)
- **Scope**: Standardized 15-section read-only engineering audit covering OWASP MASVS v2 security, API/protocol compliance (WFD v1.1.0, `[MS-WFDPE]`, `[MS-MICE]`, RTSP, RTP/MPEG-TS, ADTS/AAC, UIBC/HIDC), zero sensitive data leakage, no unnecessary storage/code, concurrency/race conditions, Android platform compatibility, full Software Composition Analysis (SCA) & dependency/supply-chain security, real-time streaming performance, regression impact analysis, and strict evidence classification (`CONFIRMED`, `POTENTIAL`, `NEEDS INVESTIGATION`, `NOT APPLICABLE`, `REQUIRES DEVICE TEST`, `REQUIRES WINDOWS TEST`).


### Security, Protocol & Concurrency Hardening (`fix/audit-security-concurrency`)
- **`AudioPlayer` AAC Output Worker & Allocation Fix (`media/AudioPlayer.kt`)**:
  - Fixed critical bug where `outputJob` exited immediately on `start()` because `audioCodec` is lazily initialized on the first ADTS frame; `outputJob` now waits with non-blocking `delay(10)` until `audioCodec != null && isCodecConfigured`.
  - Added `@Volatile` visibility for cross-thread codec/track flags, `SupervisorJob()`, `CancellationException` rethrowing, `AtomicLong` packet counter, and reusable LPCM byte-swap buffer.
- **`RtspServer` Protocol Framing & Lifecycle Races (`rtsp/RtspServer.kt`)**:
  - Switched RTSP session input from `BufferedReader` (`CharArray`) to `BufferedInputStream` with bounded header lines (max 64 lines, 2048 B/line) and exact UTF-8 octet `Content-Length` reading.
  - Synchronized all RTSP socket writes via a shared `sendMessage` helper, closed stale prior server sockets on `accept()`, cleared `currentSessionId` / `currentPresentationUrl` / `negotiatedUibcPort` cleanly on active-session `finally`, and validated `wfd_presentation_URL` host matching `remoteIp` plus UIBC port bounds (`1..65535`).
- **`SecondScreenService`, `MiceServer` & `RtpReceiver` Hardening**:
  - Fixed `disconnectSession()` ordering so `_connectionState` transitions to `DISCOVERING` before `rtspServer.stop()`, preventing intentional user disconnects from triggering `INTERRUPTED` -> `RECONNECTING`.
  - Guarded `MiceServer` (`rtspPort in 1..65535`, max 8 concurrent clients) and `SecondScreenService` peer IP ownership (`activePeerIp`) against unsolicited LAN session hijack / `STOP_PROJECTION` spoofing.
  - Tightened `RtpReceiver` source IP check (`senderIp != authorizedIp`), switched `SecondScreenService.addLog` to thread-safe `_eventLogs.update` with `DateTimeFormatter`, prevented redundant `NetworkMonitor.onAvailable` restarts during active/discovery states, and released all component coroutine scopes in `onDestroy()`.
- **`TsDemuxer` Bounds & Buffer Caps (`media/TsDemuxer.kt`)**:
  - Added `offset`/`length` validation on `processRtpPayload`, PES start-code prefix checks before reading `pesHeaderDataLen`, and bounded accumulation caps (`MAX_VIDEO_FRAME_BYTES = 4 MB`, `MAX_AUDIO_FRAME_BYTES = 64 KB`).
- **Release Logging Hygiene (`app/build.gradle.kts` & Components)**:
  - Enabled `buildConfig = true` and gated `Log.*` / `println` protocol/peer telemetry on `BuildConfig.DEBUG`.
- **Regression Unit Tests (`AudioTest.kt` & `ProtocolTest.kt`)**:
  - Added real tests for `TsDemuxer` bounds/buffer caps, `AudioPlayer` start/stop lifecycle, `RtspServer` UTF-8 octet framing + host/port validation + reconnect without `stop()`, and `MiceServer` port validation (`54/54` unit tests passing across debug and release).


### Discovery Refresh Fix & "Discoverable" Toggle Switch (`feature/discoverable-button`)
- **Forced Discovery Refresh & Toggle State (`MiceDiscoveryService.kt`, `P2pDiagnostics.kt`, `SecondScreenService.kt`)**:
  - Added `MiceDiscoveryService.restartAdvertising()` to cleanly unregister and re-publish `_display._tcp` and `_miracast._tcp` mDNS records instead of returning early when already advertising.
  - Added `P2pDiagnosticsController.forceRestartDiscovery()` (`stopPeerDiscovery` -> `discoverPeers`) and `isWfdBeaconActive` inspection via `WifiP2pManager.requestDeviceInfo()` / `WIFI_P2P_THIS_DEVICE_CHANGED_ACTION`.
  - Added `SecondScreenService.isDiscoverable` (`StateFlow<Boolean>`) and `setDiscoverable(enabled: Boolean)`: toggling **OFF** stops mDNS/MICE/RTSP/RTP/Audio/Video/UIBC and removes any active P2P group (`ConnectionState.DISCONNECTED`) without triggering auto-reconnect; toggling **ON** restarts active mode listeners.
  - Scoped `MainActivity`'s 40s P2P discovery loop strictly to `isDiscoverable && MirrorConnectionMode.DIRECT_P2P`.
- **Discoverable Toggle Switch UI (`HomeScreen.kt`, `MainAppScaffold.kt`, `TopBar.kt`)**:
  - Replaced the static button with an interactive **Discoverable** `Switch` card + quick-refresh icon inside the Live Receiver Status panel, plus updated `SecondScreenTopBar` to display `"Receiver offline"` when discoverability is OFF.
- **Audit Hardening & Cleanup (`feature/discoverable-button`)**:
  - Cancelled pending `restartJob` inside `MiceDiscoveryService.stopAdvertising()` and added KTX `prefs.edit`, preventing rapid Discoverable ON->OFF toggles from re-arming mDNS.
  - Fixed `RtspServer` non-200 error response handling (`RTSP/` routing & 454 session close without bogus `200 OK`), scoped `microsoft_video_codecs:` regex to avoid `"01"` false positives, reset session fields on `handleSession` entry, rejected truncated TCP bodies, and deduplicated `NetworkMonitor.findLocalAddressForDestination`.
  - Guarded `AudioPlayer` worker against concurrent `stop()` `IllegalStateException`, added `VideoDecoder.resetSession()`, gated `KEY_LOW_LATENCY` on API 30 (`R`), and sanitized release in-memory `_eventLogs`.
  - Added `BackHandler` to `FullscreenPlayerScreen`, wired `SettingsScreen` controls + `FLAG_KEEP_SCREEN_ON` + developer tab visibility in `MainAppScaffold`, enabled release R8 shrinking/obfuscation (`proguard-rules.pro`) without debug keystore signing, set `allowBackup="false"`, and removed dead legacy UI/diagnostic files and unused image assets.
  - Added regression unit tests in `ProtocolTest.kt` for non-200 RTSP, `microsoft_video_codecs`, truncated body EOF, `RtpReceiver` sender IP filtering, and `VideoDecoder.resetSession()`.

### P2P Connection Stability & Blank Screen Fixes (`feature/discoverable-button`)
- **P2P Duplicate Group Notification & RTSP Socket Drop Fix (`P2pDiagnostics.kt`, `SecondScreenService.kt`, `RtspServer.kt`)**:
  - Tracked `lastConnectedGroupKey` (`isGroupOwner to goAddress`) in `P2pDiagnosticsController.requestConnectionInfo()` so redundant `WIFI_P2P_CONNECTION_CHANGED_ACTION` broadcasts and 40s periodic `refreshDiagnostics()` polls no longer re-fire `onP2pConnected` for an already-established group.
  - Added an active-peer session guard in `SecondScreenService.onP2pConnected()` so duplicate P2P notifications never clobber `ConnectionState.STREAMING` back to `CONNECTING` (which tore down `FullscreenPlayerScreen`'s `SurfaceView`) or restart `rtspServer.connectAsClient()`.
  - Fixed `RtspServer.handleSession()` `remoteAddress` formatting (`"$remoteIp:${socket.port}"`, eliminating Java `SocketAddress.toString()`'s leading `/`) and added `RtspServer.isSameEndpoint()` plus an in-progress `clientJob?.isActive` guard in `connectAsClient()`.
- **Blank Screen / Surface & Codec Bootstrap Hardening (`VideoDecoder.kt`, `SecondScreenService.kt`, `RtspServer.kt`)**:
  - Made `VideoDecoder.setSurface()` and `SecondScreenService.attachSurface()` idempotent when re-called with the already-active valid `Surface` (`isSurfaceAttached`), eliminating duplicate `setOutputSurface()` calls and IDR flood bursts on `surfaceChanged`.
  - Added 350ms debouncing to `RtspServer.requestIdrFrame()`.
  - Added initial stream CSD (`sps`/`pps`/`vps`) bootstrap reconfiguration (`reconfigureWithCsdIfNeeded`) when `MediaCodec` was pre-started on `Surface` before incoming stream headers arrived, `BUFFER_FLAG_KEY_FRAME` flagging on IDR access units, and rate-limited error logging in `VideoDecoder`'s input/output worker loops.
- **Regression Unit Tests (`ProtocolTest.kt`)**:
  - Added `testRtspClientEndpointNormalizationAndDuplicateConnectGuard` verifying normalized `remoteAddress` matching and confirming duplicate `connectAsClient()` calls do not disconnect an active client socket.
- **UIBC HIDC Common Header Alignment Fix (`UibcProtocol.kt`, `UibcManager.kt`, `UibcTest.kt`, `StylusTest.kt`)**:
  - Fixed all 5 HIDC packet builders (`buildHidcReportDescriptorPacket`, `buildHidcTouchReportPacket`, `buildHidcMouseReportPacket`, `buildHidcKeyboardReportPacket`, `buildHidcPenReportPacket`) to place `UibcInputCategory.HIDC` (`0x01`) in Octet 1 bits 3..0 (`Octet 0 = 0x00` when `T=0`) per WFD Spec Section 4.11.1 instead of Octet 0, plus fixed `_lastEventInfo.value` string interpolation in `UibcManager`.
- **Telemetry & Session Control Cleanups (`VideoDecoder.kt`, `DeveloperScreen.kt`, `SessionScreen.kt`, `MainAppScaffold.kt`)**:
  - Deduplicated `VideoDecoder` SPS/PPS/VPS extraction logs so parameter sets only log when new or changed rather than on every keyframe.
  - Wired real `isWfdBeaconActive` and `Build.MANUFACTURER`/`Build.MODEL` into `DeveloperScreen.kt`, and replaced dead local toggles in `SessionScreen.kt` with live `keepScreenAwake`, `isAudioMuted`, `isTouchEnabled`, and `resolutionPreference.title` state.

### `.mockup` (`f1eacb1`) UI & Sky-Blue Design Sync (`feature/ui-mockup-sync`)
- **Theme & Geometry Overhaul (`Theme.kt`, `CommonComponents.kt`, `NavTab.kt`, `TopBar.kt`, `MainAppScaffold.kt`)**:
  - Updated day/night primary accent from indigo/violet (`#5B4DE6`) to `.mockup` sky-blue (`#1496DB` / `#56BDF2`, secondary `#47BFE6` / `#83D4ED`), tightened panel/control corner radii (`8–12.dp`), and aligned `TopBar` (`Cast` icon badge + flat primary-tinted active nav highlights) and `NavTab` icons (`Dashboard`, `Cable`, `Tv`, `Speed`, `Settings`).
- **Overview, Session, Mirror & Settings Polish (`HomeScreen.kt`, `SessionScreen.kt`, `MirrorScreen.kt`, `SettingsScreen.kt`)**:
  - Added directional `hero-scrim` gradient and sharper corners on `HomeScreen.kt`.
  - Refactored `SettingsScreen.kt` into a responsive 2-column grid on wide tablet layouts (`maxWidth >= 700.dp`) with live `Build` device info rows.
- **Diagnostics KPI Redesign & JSON Export (`DeveloperScreen.kt`)**:
  - Added Session Health Summary banner, 4 top KPI metric cards (`Bitrate`, `Render FPS`, `RTP Packets`, `Data Ingest`), and an `Export JSON` action copying/sharing real session & telemetry JSON.


### Wired USB Mirroring Over ADB (`feature/wired-usb-mirroring`)
- **Loopback MPEG-TS TCP Receiver (`media/TcpMediaReceiver.kt`)**:
  - Listens strictly on loopback `127.0.0.1:19001` (`DEFAULT_USB_TCP_PORT`), reads `[4B big-endian length (188..262144)][MPEG-TS bytes]`, and feeds packets straight into `TsDemuxer.processRtpPayload(...)`.
  - Guards startup against concurrent `start()` races with `@Volatile` socket state, `receiveJob?.isActive` checks, and `previousJob?.join()` before rebinding.
- **Service, RTSP & UI Integration (`MirrorConnectionMode.kt`, `RtspServer.kt`, `SecondScreenService.kt`, `HomeScreen.kt`, `DeveloperScreen.kt`, `MainAppScaffold.kt`)**:
  - Added `MirrorConnectionMode.WIRED_USB` (`"Wired USB Mode (ADB)"`, badge `"WIRED"`).
  - Updated `RtspServer` (`isWiredUsbMode`) to advertise `wfd_client_rtp_ports: RTP/AVP/TCP;unicast 19001 0 mode=play` and eliminated an `EADDRINUSE` bind race during rapid `onCreate`/`onStartCommand`/mode switches via `previousJob?.join()` and active-port checks.
  - Updated `SecondScreenService` with unified `_activeStreamStats`, Wi-Fi disconnect immunity (`networkMonitor.onNetworkLost` ignored in `WIRED_USB`), and notification/watchdog/UI telemetry for TCP `:19001`.
- **Windows `.NET 10` USB Companion Sender (`tools/usb-sender/`)**:
  - Created zero-NuGet `SecondScreenUsbSender.csproj` (`net10.0-windows`) with `AdbBridge.cs` (`forward tcp:7236`, `forward tcp:19001`, `reverse tcp:50000`), `MfH264Encoder.cs` (`CLSID_CMSH264EncoderMFT` NV12 low-latency encoder + secure-desktop `Win32Exception` fallback), `MpegTsMuxer.cs` (PAT/PMT/`0x1011` PES + 4B USB TCP framing), `UibcInputServer.cs` (reverse HIDC MultiTouch & Mouse -> Win32 `SendInput`), `Program.cs`, and [`tools/usb-sender/README.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/README.md).
- **Testing & Hardware Verification (`OnePlus Pad 2 / <device-serial>`)**:
  - Added `ProtocolTest` regression coverage for `MirrorConnectionMode.WIRED_USB` and `TcpMediaReceiver` loopback framing & bounds validation.
  - Verified live 12-second `1920x1080 @ 30 FPS` USB stream on physical OnePlus Pad 2 (`<device-serial>`): `RtspServer` + `TcpMediaReceiver` bound cleanly (`:7236`, `:19001`), Qualcomm `c2.qti.avc.decoder` decoded/rendered live `1920x1088` frames (`discardFps=0`), and 15 injected UIBC touch/swipe events arrived cleanly over `adb reverse tcp:50000`.


### Wired USB Without USB Debugging — USB Tethering / RNDIS-NCM (`feature/usb-tethering-rndis`)
- **Android Network & Peer Admission Hardening (`NetworkMonitor.kt`, `TcpMediaReceiver.kt`, `RtspServer.kt`, `SecondScreenService.kt`)**:
  - Added `NetworkMonitor.isUsbTetherInterfaceName`, `resolveUsbTetherIp`, `isUsbTetherPeer`, and `isLocalUsbTetherAddress` supporting `rndis*`, `ncm*`, and `usb*` interfaces while excluding `rmnet*`, `tun*`, `tap*`, `veth*`, `dummy*`, `wlan*`, and `p2p*`.
  - Fixed `NetworkMonitor.findLocalAddressForDestination` to return `null` immediately for loopback (`127.0.0.1` / `::1`) so ADB UIBC sockets never bind to `p2p0`, and replaced hardcoded `/24` checks with CIDR `networkPrefixLength` matching (`isInSameIpv4Subnet`).
  - Updated [`TcpMediaReceiver.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/TcpMediaReceiver.kt) to listen on `0.0.0.0:19001` while enforcing strict peer + local-interface admission (`isAllowedPeerAddress`), preserving `expectedSenderIp` across `start()` restarts, guarding coroutine `finally` cleanup (`serverSocket === ss`), and adding `resetClient()` for instant reconnects.
  - Updated [`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt) (`isAllowedWiredUsbPeer`, `closeActiveSession`, `onPeerSetupCompleted` pre-M7 arming, DNS-free `isLoopbackHost`, and loopback-scoped `isAllowedPresentationUrl` / `resolveStreamUrl`).
  - Wired `SecondScreenService` (`usbTetherIp: StateFlow<String?>`, 2s watchdog polling while `WIRED_USB`, mode-switch session cleanup, and race-free M6/M7 handoff) plus UI integration across `MainActivity`, `MainAppScaffold`, `HomeScreen` (overview + guide modal), `DeveloperScreen`, and `MirrorConnectionMode`.
- **Windows `.NET 10` Companion Updates (`tools/usb-sender/`)**:
  - Created [`UsbTetherDiscovery.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/UsbTetherDiscovery.cs) to auto-detect active Windows `Remote NDIS` / `UsbNcm` / `CDC NCM` / `Android` adapters, DHCP tablet gateway IPs, and route-probed local USB IPs (filtering link-local and `0.0.0.0` masks).
  - Updated [`UibcInputServer.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/UibcInputServer.cs) with interface-scoped binding (`localPcIp:50000`), strict remote peer verification, serialized client lock (`_inputLock`), `HasConnectedClient` tracking, exception-safe client loop, and `MOUSEEVENTF_LEFTUP` cleanup on disconnect.
  - Updated [`Program.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/Program.cs) and [`README.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/README.md) with `--mode auto|adb|tether`, `--host <tablet-ip>`, bounded `:19001` connect retries, `SliceAfterOrThrow` RTSP parsing, and Windows Defender Firewall Public-profile UIBC diagnostics.
- **Verification**:
  - Plan & Code reviewed via subagents (`fbdb7f4c`, `68727f1f`); all findings fixed and covered by new `ProtocolTest` assertions (`testTcpMediaReceiverPeerAdmissionAndFastReconnect`, `testNetworkMonitorUsbTetherHelpers`, `testRtspWiredUsbPeerGuardAndPresentationUrlScope`).
  - `dotnet build tools\usb-sender\SecondScreenUsbSender.csproj` passed (0 warnings, 0 errors); `.\gradlew.bat test assembleDebug assembleRelease --no-daemon` passed (`BUILD SUCCESSFUL`).
  - Verified live on OnePlus Pad 2 (`<device-serial>`): unauthorized Wi-Fi connections on `<tablet-lan-ip>:7236` and `:19001` rejected during `WIRED_USB` mode; live `1920x1080 @ 30 FPS` stream regression passed (`154 frames`); `dumpsys tethering` confirmed `mUsbTetheringFunction: RNDIS` matching `NetworkMonitor`. (Live `--mode tether` over active RNDIS switch awaits toggling **USB tethering** on the tablet UI without interrupting ADB.)


### USB & Log Pipeline Cleanup (`fix/usb-logs-teardown-perf`)
- **Clean RTSP `TEARDOWN` Distinction (`RtspServer.kt`, `SecondScreenService.kt`)**:
  - Added `teardownReceived` flag + `onCleanTeardown` callback so `TEARDOWN` / `wfd_trigger_method: TEARDOWN` breaks `handleSession` cleanly after `200 OK` and returns straight to `DISCOVERING` standby (`_reconnectAttempts = 0`) instead of triggering `Stream interrupted unexpectedly` auto-recovery twice.
  - Extracted shared `resetActiveMediaPipeline(stopRtspServer)` helper in `SecondScreenService.kt`.
  - Updated `RtspServer` to negotiate `RTP/AVP/TCP;unicast;client_port=19001` in `M6 SETUP` and report `USB TCP port 19001` in `M7 PLAY` when `isWiredUsbMode` is true.
- **Single-Emit Logging & `LOG_FLOWCTRL` Quota Fix (`RtspServer.kt`, `TcpMediaReceiver.kt`, `VideoDecoder.kt`, `UibcManager.kt`)**:
  - Removed redundant `Log.*` and `println` duplicates in child components so `SecondScreenService.addLog` is the single logger, preventing Android `logd` 300 rows/s quota drops.
- **Single-Init `VideoDecoder`, Lazy USB `AudioPlayer` & 1 MB Frame Headroom (`VideoDecoder.kt`, `TcpMediaReceiver.kt`, `SecondScreenService.kt`, `Program.cs`)**:
  - Deferred `MediaCodec` creation in `VideoDecoder.initCodec` until initial SPS/PPS arrives, and cleared `isConfigured = false` before `codec.stop()`, eliminating startup double-create/release flicker.
  - Raised `TcpMediaReceiver.MAX_FRAME_BYTES` to `1024 * 1024` (1 MB) for dense 1080p/3K desktop keyframes, and made USB `AudioPlayer.start()` lazy on the first `onAudioAccessUnit` frame.
  - Fixed `tools/usb-sender/Program.cs` so `Ctrl+C` / `--seconds` cancellation always dispatches RTSP `TEARDOWN` before closing the socket, and added an M3 UDP-mode warning if the tablet is not in `Wired USB`.
- **Verification**:
  - Added `testRtspCleanTeardownAndUsbSetupTransportAndLargeTcpFrame` in [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt).
  - Verified live on `OnePlus Pad 2 / <device-serial>` (`pid 12058`, 10s RNDIS tether run, `200 frames`): zero `LOG_FLOWCTRL`, single `c2.qti.avc.decoder` init (`1920x1088`, `discardFps=0`), zero `AudioTrack` waste, and clean `TEARDOWN` -> standby transition.


### Driverless AOA 2.0 WinUSB & Windows System Tray Watcher (`feature/usb-aoa-winusb-tray`)
- **Android AOA 2.0 Accessory Engine ([`AoaMultiplexer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/AoaMultiplexer.kt), [`AoaAccessoryTransport.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/AoaAccessoryTransport.kt))**:
  - Defined `SSU2` bulk-endpoint framing multiplexer (`CH_RTSP=0x01 <=64KB`, `CH_MEDIA=0x02 <=1MB`, `CH_UIBC=0x03 <=16KB`, `CH_CONTROL=0x04 <=4KB`) with strict header magic validation, ZLP (`read()==0`) non-EOF tolerance, and overflow-safe slice checks.
  - Added [`accessory_filter.xml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/res/xml/accessory_filter.xml) and `USB_ACCESSORY_ATTACHED` manifest intent/feature wiring (`launchMode="singleTop"`), forwarding cold-start and `onNewIntent` `UsbAccessory` extras cleanly to `SecondScreenService.startWithAccessory`.
  - Reads `ParcelFileDescriptor` via `16384`-byte `BufferedInputStream`, engages `WIRED_USB` mode synchronously before launching `readerThread`, bridges `CH_RTSP` <-> `127.0.0.1:7236` and a pre-bound `127.0.0.1:<aoaUibcPort>` UIBC loopback server, and keeps the USB accessory fd alive across RTSP teardowns while signaling `CH_CONTROL` `"TEARDOWN"` on Android-initiated disconnects so sessions can reconnect without cable replug.
  - Configured Android 14+ compliant `PendingIntent.FLAG_MUTABLE` (`setPackage`) with permission-pending & denied cooldown tracking, separated system attach/detach (`RECEIVER_EXPORTED`) vs app permission (`RECEIVER_NOT_EXPORTED`) receivers, and deadlock-free `writeLock`/`lifecycleLock`/`rtspBridgeLock`/`uibcLock` separation.
- **Windows `.NET 10` WinUSB & System Tray Auto-Connector (`tools/usb-sender/`)**:
  - Created [`AoaMultiplexer.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/AoaMultiplexer.cs) and [`AoaUsbDevice.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/AoaUsbDevice.cs): x64-accurate `SetupAPI` + `WinUSB` (`FILE_FLAG_OVERLAPPED`), composite `PID_2D00..2D05` interface class verification (`FF/FF/00`), OEM VID allowlist for AOA switch (`51/52/53`), `64 KB` buffered Bulk IN with `500ms` timeout & `ERROR_SEM_TIMEOUT` idle handling, `<=256 KB` chunked Bulk OUT writes, and IO-refcounted `WinUsb_AbortPipe` + `WinUsb_Free` disposal. Added [`drivers/secondscreen-aoa.inf`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/drivers/secondscreen-aoa.inf).
  - Created [`TrayWatchRunner.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/TrayWatchRunner.cs): single-instance `Mutex`, dedicated `ApartmentState.STA` `NotifyIcon` + context menu (Connect/Disconnect/Pause/Mode/Resolution/`Run at Windows Sign-In`), and 2s auto-connect watcher polling `OpenExistingAoa -> Tether -> ADB -> TrySwitchAndOpenAoa`.
  - Updated [`Program.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/Program.cs), [`UibcInputServer.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/UibcInputServer.cs), and [`README.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/README.md) with unified `RunMiracastSessionCoreAsync`, `Content-Length`-framed `TryPopRtspMessage`, raw `CH_MEDIA` (`188*N` TS) transfer, and direct AOA `InjectFullPacket` HIDC injection without binding TCP `:50000`.
- **Verification Status**:
  - **VERIFIED**: Reviewed via subagent (`32be9023`); all 4 HIGH, 4 MEDIUM, and 5 LOW findings resolved. `ProtocolTest.testAoaMultiplexerRoundTripZlpAndValidation`, full Gradle `test assembleDebug assembleRelease`, and `dotnet build tools\usb-sender\SecondScreenUsbSender.csproj` (`0` warnings, `0` errors) passed. Deployed `app-debug.apk` to physical `OnePlus Pad 2 / <device-serial>` (clean cold startup, zero crashes) and verified live `--tray --mode auto --seconds 3` STA watcher + `Ethernet 2` RNDIS (`10.250.80.186 -> 10.250.80.40`) auto-detection & clean exit.
  - **PARTIALLY VERIFIED**: Full live AOA (`VID_18D1&PID_2D00`) bulk streaming awaits installing a signed/Zadig WinUSB binding on the switched `VID_18D1` accessory interface (not swapped during automated run to avoid interrupting active ADB).


### Full Code, Protocol, Security & SCA Audit Remediation (`fix/audit-remediation`)
- **Critical Protocol, Concurrency & ABI Fixes**:
  - [`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt): Removed faulty `peekFirstNalType` byte-heuristic that misidentified H.264 `0x41` P-frames as HEVC VPS (`32`), removed redundant `data.copyOf(length)` on queue insert, added IDR recovery trigger on P-frame queue drops, and joined `inputJob`/`outputJob` outside lock before releasing `MediaCodec`.
  - [`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt): Wrapped M6 `SETUP` async dispatch in `try/catch` (plus `CoroutineExceptionHandler`), added LAN session-preemption & `expectedPeerIp` admission checks, serialized `sinkCSeq` generation via `allocateAndSend`, isolated `serverJob`/`clientJob`/`sessionJob`, returned `501 Not Implemented` on unknown methods, enforced `CSeq` correlation on M6/M7 `200 OK`, and required explicit `wfd_uibc_setting: enable`.
  - [`UibcInputServer.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/UibcInputServer.cs): Removed extra `_pad` field in Win32 `INPUT` struct (`48` → native `40` bytes on x64 / `28` on x86) fixing `SendInput`, added `HidType == 2` SingleTouch/Pen injection, and fixed `MOUSEEVENTF_RIGHTUP` tracking.
- **High/Medium Media, Networking, UI, Privacy & Build Hardening**:
  - [`AudioPlayer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/AudioPlayer.kt): Multi-ADTS frame loop with 7/9-byte ADTS header stripping (`protectionAbsent`), WFD 4-byte LPCM sub-header stripping + sample-rate detection, redundant `AudioTrack` recreation guard, and clean worker join in `stop()`.
  - [`RtpReceiver.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/RtpReceiver.kt) & [`TsDemuxer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/TsDemuxer.kt): Full RFC 3550 header validation (`V=2`, `PT=33`, CSRC, extension, padding, duplicate seq drop), instance-guarded `finally` cleanup, continuity counter checking, real PES PTS parsing, PMT PID locking, and oversized-frame tail discard (`discardingOversizedVideo`).
  - [`MiceServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/mice/MiceServer.kt), [`MiceDiscoveryService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/mice/MiceDiscoveryService.kt), [`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt), [`NetworkMonitor.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/NetworkMonitor.kt): `version == 0x01` validation, `serverJob?.isActive` bind guard, `onServiceUnregistered` chaining, Wi-Fi loss vs `onStreamStopped` recovery fix, extended `sanitizeLogMessage` release redaction (IPv4, IPv6, UUID, Session ID, PC name), and un-gated `Log.*`/`printStackTrace()` cleanup.
  - [`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt), [`MirrorScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/MirrorScreen.kt), [`DeveloperScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/DeveloperScreen.kt), [`CommonComponents.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/components/CommonComponents.kt), [`MainAppScaffold.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/MainAppScaffold.kt), [`AndroidManifest.xml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/AndroidManifest.xml), [`P2pDiagnostics.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/diagnostic/P2pDiagnostics.kt): `rememberUpdatedState` inside `AndroidView`, `FILL_CROP` `wrapContentHeight`, live `MirrorScreen` scaling, index-`0` log scroll, release JSON redaction + `EXTRA_IS_SENSITIVE` clipboard flag, `Role.Switch` semantics, `rememberSaveable`, `uiMode` `configChanges`, and `usesCleartextTraffic="false"`.
  - [`UibcManager.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcManager.kt), [`AdbBridge.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/AdbBridge.cs), [`MpegTsMuxer.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/MpegTsMuxer.cs), [`Program.cs`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/usb-sender/Program.cs), [`gradle-wrapper.properties`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/gradle/wrapper/gradle-wrapper.properties): Pen descriptor dispatch (`HidType.SINGLE_TOUCH`), instance-guarded UIBC `finally`, safe `ArgumentList` + async stderr in `AdbBridge`, real MPEG-2 CRC-32 in PAT/PMT, `TryPopRtspMessage`-based RTSP handshake framing in `Program.cs`, and Gradle `8.14.8` wrapper upgrade with `distributionSha256Sum`.
- **Verification**:
  - **VERIFIED**: `71` release unit tests pass (`0` failures), `lintDebug` (`0` errors), `assembleDebug`, `assembleRelease`, and `dotnet build` (`0` warnings, `0` errors) pass on Gradle `8.14.8`.
  - **PENDING DEVICE TEST**: `OnePlus Pad 2 (<device-serial>)` was not connected via USB at handoff; hardware audio/UIBC/streaming re-validation awaits cable attach.


### Production Release v1.4.0: Wired USB Suite, Windows System Tray & Audit Hardening
- **Version**: `1.4.0` (versionCode 5)
- **Release Branch**: `main`
- **Git Tag**: [`v1.4.0`](https://github.com/abhi200110/Second_Screen/releases/tag/v1.4.0)
- **Artifacts**: `release/SecondScreen-v1.4.0.apk` + `release/SecondScreenUsbSender-win-x64/`
- **Included Features & Fixes**:
  - **Three-Mode Wired USB Transport (`WIRED_USB`)**: Driverless AOA 2.0 WinUSB (`SSU2` bulk endpoint muxer), Zero-ADB USB Tethering (RNDIS / CDC-NCM), and ADB USB Tunneling (`adb forward/reverse`), with strict loopback/subnet peer admission and clean `TEARDOWN` recovery.
  - **Windows `.NET 10` Companion & System Tray Auto-Connector (`tools/usb-sender/`)**: DXGI + Media Foundation H.264 encoder with `SSU2`/MPEG-TS framing, reverse UIBC touch/stylus/mouse `SendInput` (x64 `40`-byte `INPUT` struct), and background `NotifyIcon` tray watcher (`--tray`) with **Run at Windows Sign-In**.
  - **Comprehensive Audit Remediation & Hardening**: Fixed H.264 `0x41` P-frame false HEVC detection, `RtspServer` M6 async crash/session preemption/`CSeq` serialization, `RtpReceiver` RFC 3550 validation, `AudioPlayer` multi-ADTS/4B LPCM framing & worker join teardown, `FullscreenPlayerScreen`/`MirrorScreen` live scaling & `rememberUpdatedState`, release log/JSON redaction, and Gradle `8.14.8` wrapper with SHA-256 verification.

### GitHub Actions CI & Automated Release Publishing (`feature/github-release-workflow`)
- **Continuous Integration ([`ci.yml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/.github/workflows/ci.yml))**:
  - Runs on `push` and `pull_request` targeting `dev` / `main` (and `workflow_dispatch`) with least-privilege `contents: read`.
  - **`android-ci` (`ubuntu-latest`)**: Sets up JDK 17 + Gradle, executes `./gradlew test lint assembleDebug assembleRelease --no-daemon`, and uploads test/lint HTML & XML reports.
  - **`windows-companion-ci` (`windows-latest`)**: Sets up `.NET 10.0.x` SDK and verifies `dotnet build tools/usb-sender/SecondScreenUsbSender.csproj -c Release`.
- **Automated Release Publisher ([`release.yml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/.github/workflows/release.yml))**:
  - Triggers automatically on `v*` tag pushes (`push: tags: ['v*']`) or manually via `workflow_dispatch` (accepting an existing `tag` input such as `v1.4.0` and `prerelease` toggle).
  - **`build-android`**: Checks out the target tag, runs `./gradlew test lint assembleRelease --no-daemon`, `zipalign`s and signs `SecondScreen-<tag>.apk` via `apksigner` using repository Secrets (`RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`) or an ephemeral CI keystore fallback when secrets are unset.
  - **`build-windows`**: Publishes `SecondScreenUsbSender` for `win-x64` (`net10.0-windows`), bundles `secondscreen-aoa.inf` and `README.md`, and compresses `SecondScreenUsbSender-<tag>-win-x64.zip`.
  - **`publish-release`** (`permissions: contents: write`): Generates `SHA256SUMS.txt` and release notes (using `release/RELEASE_NOTES_<tag>.md` or GitHub generated notes), and idempotently creates or updates the GitHub Release via `gh release create` / `gh release upload --clobber`.
- **Wrapper Permissions**: Marked `gradlew` executable (`100755`) in Git index for Linux CI runners.
- **GitHub Release Status**: `v1.4.0` published via GitHub Actions `workflow_dispatch` ([run 47510409720](https://github.com/abhi200110/Second_Screen/actions/runs/47510409720)) with `SecondScreen-v1.4.0.apk`, `SecondScreenUsbSender-v1.4.0-win-x64.zip`, and `SHA256SUMS.txt` attached.

### Hardware & Integration Validation (`v1.4.0` on Physical OnePlus Pad 2)
- **Device**: `OnePlus Pad 2` (`OPD2403`, serial `<device-serial>`), Android `16`, Build `OPD2403_16.0.5.1302(EX01)`
- **Regression Suite**: `./gradlew.bat test lint --no-daemon` (`71` release unit tests, `0` failures, `0` skipped; `lint` pass) and `dotnet build tools/usb-sender/SecondScreenUsbSender.csproj -c Release` (`0` warnings, `0` errors).
- **Release APK Startup & UI (`com.example.pad2display`)**: `SecondScreenService` foreground active (`foregroundId=1001`); verified navigation across `Overview`, `Session`, `Mirror`, and `Settings` tabs and `Wi-Fi Router (MS-MICE)` / `Direct 802.11 P2P` / `Wired USB` mode switches with zero `FATAL` or `AndroidRuntime` crashes.
- **Wireless `[MS-MICE]` Over Wi-Fi (`<tablet-lan-ip>`)**: Verified `MdnsAdvertiser.wlan0` registration (`_display._tcp` & `_miracast._tcp` on port `7250` with `wfd_ctrl_port=7236` and `container_id`) and executed full `SOURCE_READY` (`0x01`) -> reverse RTSP TCP connect -> `M1` -> `M2` -> `M3` -> `M4` -> `M5` -> `M6` (`Session: 98765432`) -> `M7` -> sink `SET_PARAMETER wfd_idr_request` -> `M16` Keep-Alive -> `TEARDOWN` handshake.
- **Wired USB & UIBC (`ADB` Tunnel + `--tray`)**: Verified `1920x1080 @ 60 FPS` (`367` frames, reconnect `242` frames, `--tray --mode auto` `226` frames) and `3000x2120 @ 60 FPS` (`158` frames), confirming simultaneous `ESTABLISHED` sockets on `:7236` (RTSP), `:19001` (Media), and `:50000` (UIBC reverse TCP), plus `SurfaceView` `NATIVE_WINDOW_API_MEDIA` (`api:3`) attach/detach and `BufferPoolAccessor2.0` (`425/430` recycle/alloc).
- **Workspace Cleanup**: Added `release/` and `*.idsig` to [`.gitignore`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/.gitignore) (`fix/ignore-release-artifacts`).
- **Pending Interactive-Only Checks**: Live desktop DXGI visual rendering & speaker audio playback (background shell sessions see invalid DXGI handle), live Windows `Win + K` casting session, and AOA 2.0 WinUSB (`VID_18D1&PID_2D00`) INF binding.

### Wireless Stability, FPS/Resolution, Battery & App-Close Lifecycle (`feature/wireless-stability-battery-lifecycle`)
- **Clean App-Close Shutdown ([`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt))**:
  - Switched `onStartCommand` to `START_NOT_STICKY` and implemented `onTaskRemoved(rootIntent)` + `shutdownService()`, tearing down mDNS advertising, MICE/RTSP/RTP/TCP/AOA sockets, `MediaCodec`, and `AudioPlayer`, releasing all locks, removing notification (`STOP_FOREGROUND_REMOVE`), and calling `stopSelf()` so closing the app stops everything immediately.
  - Added an **Exit** action (`ACTION_STOP`) to the persistent notification.
- **Zero-Wasted-Battery Optimizations ([`MainActivity.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/MainActivity.kt), [`MiceDiscoveryService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/mice/MiceDiscoveryService.kt), [`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt), [`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt))**:
  - Restricted `WifiP2pManager.discoverPeers()` 40s scans strictly to visible foreground + `ConnectionState.DISCOVERING`, eliminating off-channel 802.11 scans during active Wi-Fi Direct streaming and idle backgrounding.
  - Skipped redundant app `MulticastLock` on API 33+ (where `NsdService` already manages it) and stopped mDNS advertising during active wireless `STREAMING`.
  - Replaced `VideoDecoder` `inputQueue.poll(20ms)` busy-waiting (50 wakeups/sec) with interruptible `runInterruptible { inputQueue.take() }`.
  - Paced watchdog polling (`2s` active streaming / `5s` idle), throttled notification updates to `10s`, and fixed smooth `roundToInt()` FPS updates.
- **Wireless Stability, True 60 FPS & Resync (`ResolutionPreference.kt`, `RtpReceiver.kt`, `VideoDecoder.kt`, `RtspServer.kt`, `AndroidManifest.xml`)**:
  - Added `<uses-permission android:name="android.permission.WAKE_LOCK" />` (`fix/wifi-lock-wake-permission`) and `WifiManager.WIFI_MODE_FULL_LOW_LATENCY` lock acquired strictly during active wireless streaming and released immediately on teardown/stop.
  - Elevated `RtpReceiver` receive buffer to `6 MB`, set `trafficClass = 0xB8` (DSCP EF), and elevated UDP thread priority (`THREAD_PRIORITY_URGENT_DISPLAY`).
  - Upgraded WFD H.264 level bitmask to `1f` (Levels 3.1–4.2) for `FHD_1080P`, `WUXGA_1200P`, and `AUTO_MULTI` (`0f` for `HD_720P`), persisted chosen `ResolutionPreference` in `SharedPreferences`, added `KEY_PRIORITY = 0` + `KEY_OPERATING_RATE = 120` hints, tightened decoder queue cap to `24` frames with `awaitingKeyframe` IDR resync, and increased RTSP `soTimeout` to `45s`.
- **Verification**:
  - `.\gradlew.bat test lint assembleDebug assembleRelease --no-daemon`: `BUILD SUCCESSFUL` (`73` release unit tests, `0` failures, `0` skipped; `lint` pass).
  - Verified live on `OnePlus Pad 2 (<device-serial>)`: zero duplicate `Pad2MiceMulticastLock` entries on Android 16, `MS-MICE` M3 `wfd_video_formats: 40 00 02 1f ...` (`[MS-MICE E2E PASS]`), `Exit` notification PendingIntent present, and `cmd activity stack remove` (`onTaskRemoved`) confirmed zero remaining services, ports (`:7236`/`:7250`), mDNS advertisers, or notifications.
  - **Live Wi-Fi 1080p60 RTP Test**: Streamed `590` Media Foundation H.264 frames (`766` RTP PT=33 UDP packets over Wi-Fi `:19000`); `dumpsys wifi` verified `WifiLock{SecondScreen:WirelessStreamLock type=4}` (`Current operation mode: 4`) actively held mid-stream and completely released on `TEARDOWN`; mDNS advertising paused mid-stream and restored on standby; `c2.qti.avc.decoder` decoded `1920x1088` with `discardFps=0`.

### Direct P2P Listen Mode & WFD Beacon Discovery Fix (`fix/p2p-discovery-wfd-listening`)
- **P2P Listen Mode & Honest WFD Beacon Reporting ([`P2pDiagnostics.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/diagnostic/P2pDiagnostics.kt), [`MainActivity.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/MainActivity.kt), [`HomeScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/HomeScreen.kt))**:
  - Added Android 13+ `WifiP2pManager.startListening()` / `stopListening()` and Android 14+ `getListenState()` (`mListenStarted = true`) so the tablet continuously answers Windows `Win + K` 802.11 P2P Probe Requests while `Direct P2P` + `DISCOVERING` (even when dimmed), while pausing active 40s `discoverPeers()` scans off-screen and stopping both immediately on `CONNECTING` / `STREAMING`.
  - Fixed `configureWfdSink(enable)` `SecurityException` handler: stopped falsely reporting `onResult(true)` when `WfdShellHelper` (`UID 2000`) is inactive; now queries `requestDeviceInfo()` (`inspectDeviceWfdEnabled`) so `isWfdBeaconActive` and UI status accurately distinguish active WFD IE vs missing `UID 2000` helper.
  - Added `isLocationEnabled` state inspection (`LocationManager.isLocationEnabled`).
- **One-Command P2P Beacon Helper ([`tools/enable-wfd-p2p.ps1`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/enable-wfd-p2p.ps1))**:
  - Automatically cleans duplicate `WfdShellHelper` processes, launches a single detached `UID 2000` `app_process` WFD Sink channel, verifies `dumpsys wifip2p` (`mDiscoveryStarted`, `mListenStarted`), and checks PC Miracast drivers + active VPN adapters (`utun*`).
  - Kept `startListening()` strictly inside the app (`com.example.pad2display`) rather than `WfdShellHelper` (`systemContext`) to prevent `WorkSource` mismatches in `WifiP2pServiceImpl`.
- **Verification**:
  - `.\gradlew.bat test lint assembleDebug assembleRelease --no-daemon`: `BUILD SUCCESSFUL` (`74` release unit tests, `0` failures, `0` skipped; `lint` pass).
  - Live on `OnePlus Pad 2 (<device-serial>)` + Windows PC: verified `P2P Listen + WFD Beacon active (:7236) • Ready for Win + K` in UI, `mDiscoveryStarted true`, `mListenStarted true`, `app_process` (`UID 2000`) active, and Windows `ProjectionManager.GetDeviceSelector()` (`Win + K`) + `WiFiDirectDevice` watchers both discovered **`OnePlus Pad 2 | addr=<p2p-mac> | present=True | svcs=Miracast`**.

### Pre-v1.4.1 Code Review & Audit Fix Remediation (`fix/audit-v1.4.1-findings`)
- **Service Shutdown-to-Reopen Lifecycle Fix ([`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt))**:
  - Added `resumeFromShutdownIfNeeded()` + `resolveServiceResume()` in `onStartCommand(ACTION_START / ACTION_USB_ACCESSORY_ATTACHED)` so re-launching the app before `stopSelf()` completes re-arms `startForegroundServiceNotification()`, `_isDiscoverable = true`, and `startWatchdog()` instead of risking `ForegroundServiceDidNotStartInTimeException` or a dead watchdog.
- **Media Pipeline Concurrency & Decoder Compatibility ([`RtpReceiver.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/RtpReceiver.kt), [`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt))**:
  - Saved and restored `Dispatchers.IO` worker thread priority (`Process.getThreadPriority` -> `finally` restore) in `RtpReceiver` so exiting an RTP stream does not leave shared pool threads pinned at `THREAD_PRIORITY_URGENT_DISPLAY`.
  - Extracted `buildDecoderFormat()` in `VideoDecoder` and added a single-retry fallback without `KEY_OPERATING_RATE = 120` (releasing native codec on fallback failure) for 60Hz-capped SoC decoders.
- **Wi-Fi Direct Listen State, Tooling & Compiler Hygiene ([`P2pDiagnostics.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/diagnostic/P2pDiagnostics.kt), [`MainActivity.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/MainActivity.kt), [`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt), [`HomeScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/HomeScreen.kt), [`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt), [`WfdShellHelper.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/shell/WfdShellHelper.kt), [`tools/enable-wfd-p2p.ps1`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/tools/enable-wfd-p2p.ps1))**:
  - Separated `startListening()`/`configureWfdSink()` from `isActivityStarted` scan-loop churn in `MainActivity.kt`, replaced deprecated `NetworkInfo` usage in `P2pDiagnostics.kt` with `WifiP2pManager.EXTRA_WIFI_P2P_INFO`, added permission-checked `syncListenState()` on `stopListening` failure, and added `formatWfdStatusAfterSecurityException()` so disabling WFD in-app accurately notes when `UID 2000` `WfdShellHelper` still holds the beacon.
  - Migrated `ArrowBack`/`ArrowForward`/`VolumeUp`/`VolumeOff` icons to `Icons.AutoMirrored.Filled.*`, added `view.performClick()` in short-tap UIBC handling, documented API 26–30/shell `@Suppress("DEPRECATION")` usages cleanly (0 Kotlin compiler warnings), validated `$apkPath` and replaced dead `WFD enabled` grep check with live `pgrep -f '[W]fdShellHelper'` PID verification in `tools/enable-wfd-p2p.ps1`.
- **Tests & Verification**:
  - Added `testServiceResumeFromShutdownRestoresForegroundWatchdogAndDiscoverable` and `testWfdFallbackStatusReportsActiveShellBeaconWhenAppDisables` in [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt).
  - `.\gradlew.bat test lint assembleDebug assembleRelease --no-daemon`: `BUILD SUCCESSFUL` (`32` unit tests in Debug & Release, `0` skipped, `0` failures, `0` errors; `lint`: `0` errors; `0` Kotlin compiler deprecation warnings).
  - Live device check on `OnePlus Pad 2 (<device-serial>)`: installed debug APK, confirmed foreground service (`foregroundId=1001`) + non-exported service security enforcement, and verified `tools\enable-wfd-p2p.ps1 -Serial <device-serial>` exited `0` (`UID 2000 PID 13874`).

### Production Release v1.4.1: Wireless Stability, Direct P2P Listen Fix & Audit Hardening (`fix/release-v1.4.1`)
- **Version**: `1.4.1` (`versionCode = 6` in [`app/build.gradle.kts`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/build.gradle.kts#L15-L16))
- **Release Branch**: `main`
- **Git Tag**: [`v1.4.1`](https://github.com/abhi200110/Second_Screen/releases/tag/v1.4.1)
- **Summary of Release Changes**:
  - **Wireless 1080p60 / 1200p60 & Stability**: `WAKE_LOCK` + `WIFI_MODE_FULL_LOW_LATENCY` lock, WFD H.264 Level 4.2 (`1f`) masks, `6 MB` DSCP EF RTP receive buffer, persisted `ResolutionPreference`, interruptible `VideoDecoder` queue (`24`-frame IDR cap + 120fps operating-rate fallback), `45s` RTSP `soTimeout`, and clean `onTaskRemoved()` / notification **Exit** teardown.
  - **Direct P2P Discovery (`Win + K`)**: Android 13+ `startListening()` / `stopListening()` + `getListenState()`, honest `requestDeviceInfo` WFD beacon verification, and `tools/enable-wfd-p2p.ps1` helper.
  - **Audit Remediation**: Service shutdown-to-reopen lifecycle recovery (`resumeFromShutdownIfNeeded()`), `RtpReceiver` `Dispatchers.IO` priority restoration, Activity-churn-free P2P listen lifecycle, and deprecation/accessibility lint cleanups.

### Wireless-Only Cleanup: Removed Wired USB & Windows Companion (`feature/remove-wired-usb-companion`)
- **Removed Windows Companion & CI/Release Jobs**:
  - Deleted `tools/usb-sender/` (`.NET 10` USB sender CLI/tray utility, AOA WinUSB INF, and README).
  - Removed `windows-companion-ci` from [`.github/workflows/ci.yml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/.github/workflows/ci.yml) and `build-windows` / `SecondScreenUsbSender-*.zip` packaging from [`.github/workflows/release.yml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/.github/workflows/release.yml).
- **Removed Android Wired USB Pipeline & UI**:
  - Deleted `AoaAccessoryTransport.kt`, `AoaMultiplexer.kt`, `TcpMediaReceiver.kt`, and `app/src/main/res/xml/accessory_filter.xml`.
  - Removed USB accessory manifest entries from [`AndroidManifest.xml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/AndroidManifest.xml) and `WIRED_USB` from [`MirrorConnectionMode.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/MirrorConnectionMode.kt) (keeping strictly `INFRASTRUCTURE_MICE` Wi-Fi Router and `DIRECT_P2P` Wi-Fi Direct).
  - Simplified [`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt), [`MainActivity.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/MainActivity.kt), [`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt), [`NetworkMonitor.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/NetworkMonitor.kt), [`MainAppScaffold.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/MainAppScaffold.kt), [`HomeScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/HomeScreen.kt), and [`DeveloperScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/DeveloperScreen.kt) to wireless Miracast (`Win + K`) only.
- **Tests & Verification**:
  - Updated [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt) for 2 wireless modes, loopback/subnet checks, RTSP URL scope, and standard UDP clean `TEARDOWN`.
  - `.\gradlew.bat test lint assembleDebug assembleRelease --no-daemon`: `BUILD SUCCESSFUL` (`29` unit tests in Debug & Release, `0` failures, `0` skipped; `lint`: `0` errors).
  - Live hardware smoke test on `OnePlus Pad 2 (<device-serial>)`: `adb install -r app-debug.apk` succeeded (`28s`), launched `MainActivity`, confirmed `SecondScreenService` foreground active (`foregroundId=1001`) with zero `FATAL` or `AndroidRuntime` errors.

### Production Release v1.5.0: Streamlined Wireless-Only Receiver (`fix/release-v1.5.0`)
- **Version**: `1.5.0` (`versionCode = 7` in [`app/build.gradle.kts`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/build.gradle.kts#L15-L16))
- **Release Branch**: `main`
- **Git Tag**: [`v1.5.0`](https://github.com/abhi200110/Second_Screen/releases/tag/v1.5.0)
- **Live Windows 11 `Win + K` Hardware Verification (`OnePlus Pad 2` / `<device-serial>`)**:
  - `uiautomator` verified 2-mode UI (`Wi-Fi Router`, `Direct P2P`) with zero `Wired USB` elements.
  - Real Windows 11 `MSMiracastSource/10.00.26100.9974` (`192.168.137.1:7236`, Session `1328242865`) streamed **`4,801+` frames** at **`[1920*1280]`** (`inputFps=60, outputFps=60, renderFps=60, discardFps=0`) via `c2.qti.avc.decoder` with `WifiLock type=4` (`WIFI_MODE_FULL_LOW_LATENCY`) held cleanly and bidirectional `M16` Keep-Alive probes (`200 OK`).
  - Verified `WLAN · 5 GHz (MS-MICE)` startup and TCP `:7250` reachability from Windows PC (`<pc-lan-ip> -> <tablet-lan-ip>:7250`).

### Milestone 13 & 14: In-Player Display Controls & Latency Profiles (`feature/m13-m14-display-latency-profiles`)
- **Latency Profiles ([`ResolutionPreference.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/ResolutionPreference.kt), [`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt), [`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt), [`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt))**:
  - Added `LatencyProfile` (`ULTRA_LOW_LATENCY`: 4-frame queue / 25 Mbps; `BALANCED`: 16-frame queue / 35 Mbps; `QUALITY`: 36-frame queue / 50 Mbps).
  - Updated `VideoDecoder` to dynamically enforce `_latencyProfile.value.maxQueueFrames` (trimming backlog and requesting an IDR keyframe if tightened mid-stream) and wired `RtspServer` M3 `microsoft_max_bitrate` to `latencyProfile.maxBitrateKbps`.
  - Persisted selection in `secondscreen_prefs` (`KEY_LATENCY_PROFILE`) and exposed `latencyProfile: StateFlow<LatencyProfile>` + `setLatencyProfile()`.
- **In-Player Rotation Lock & Brightness Slider ([`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt), [`MainAppScaffold.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/MainAppScaffold.kt), [`SettingsScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/SettingsScreen.kt))**:
  - Added `DisplayRotationLock` (`AUTO`, `LANDSCAPE`, `REVERSE_LANDSCAPE`, `PORTRAIT`) applied via `Activity.requestedOrientation` while fullscreen streaming is visible and cleanly restored to `SCREEN_ORIENTATION_UNSPECIFIED` on `onDispose`.
  - Added a window-scoped `Slider` (`0.05f..1.0f` + `Auto` reset toggle) updating `window.attributes.screenBrightness` cleanly with zero `WRITE_SETTINGS` permissions and automatic `BRIGHTNESS_OVERRIDE_NONE` restoration on exit.
  - Added Latency Profile, Rotation Lock, and Brightness controls in a 2-row compact glassmorphic overlay (pausing auto-hide while interacting) plus a **Latency Profile** selector in `SettingsScreen`.
- **Tests & Verification**:
  - Added `testLatencyProfileThresholdsAndLiveQueueTrim`, `testRtspMicrosoftMaxBitrateReflectsLatencyProfile`, and `testDisplayRotationLockEntriesComplete` in [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt).
  - `.\gradlew.bat test lint assembleDebug assembleRelease --no-daemon`: `BUILD SUCCESSFUL` (`32` unit tests in [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt) / `76` total per variant, `0` skipped, `0` failures; `lint` `0` errors).
  - Live `Win + K` `com.example.pad2display` stream was active on `OnePlus Pad 2 (<device-serial>)` at verification time; left undisturbed so hardware UI testing of the new player overlay awaits restarting onto the new build.

### M13–M14 Code Review Remediation (`fix/m13-m14-review-fixes`)
- **UI Side-Effect & Brightness Fixes ([`MainAppScaffold.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/MainAppScaffold.kt), [`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt))**:
  - **F-01**: Separated `LaunchedEffect(context, isPlayerVisible, rotationLock)` and `LaunchedEffect(context, isPlayerVisible, playerBrightness)` from `DisposableEffect(context, isPlayerVisible)` so dragging the in-player brightness slider or changing rotation lock never triggers `onDispose` (`BRIGHTNESS_OVERRIDE_NONE` / `SCREEN_ORIENTATION_UNSPECIFIED`) mid-drag.
  - **F-04**: Replaced hardcoded `0.7f` brightness fallback when transitioning from `"Auto"` with `readCurrentScreenBrightness(context)` (`Settings.System.SCREEN_BRIGHTNESS / 255f`, `0.5f` safe fallback) and increased the Material 3 `Slider` height from `28.dp` to `36.dp` to prevent vertical thumb clipping.
- **Decoder Lock-Free Profile Switching & Honesty Copy ([`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt), [`ResolutionPreference.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/ResolutionPreference.kt), [`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt))**:
  - **F-02**: Replaced `@Synchronized` on `VideoDecoder.setLatencyProfile()` with a dedicated lightweight `queueStateLock` guarding `awaitingKeyframe` / `inputQueue` transitions across `setLatencyProfile()`, `decodeAccessUnit()`, and `releaseCodec()`, preventing UI-thread contention against `MediaCodec` lifecycle operations while invoking `onRequestKeyframe` outside locks.
  - **F-03 / F-05**: Clarified in `LatencyProfile.description`, the player Latency dropdown, and active-session service logs that queue cap updates immediately while M3 `microsoft_max_bitrate` (`25` / `35` / `50 Mbps`) applies on next connect; added `LatencyProfile.fromName()` fallback helper for `loadSavedLatencyProfile()`.
- **Tests & Verification**:
  - Added `testLatencyProfileFromNameAndQueueResetAfterIdr` in [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt).
  - `.\gradlew.bat test lint assembleDebug assembleRelease --no-daemon`: `BUILD SUCCESSFUL` (`77` unit tests per variant — `33` in `ProtocolTest`, `10` `AudioTest`, `7` `HevcTest`, `4` `NetworkRecoveryTest`, `6` `StylusTest`, `17` `UibcTest`, `0` failed, `0` skipped; `lint`: `0` errors, `30` pre-existing warnings).
  - **Live Hardware & `Win + K` E2E Verification (`OnePlus Pad 2` / `<device-serial>`)**:
    - Installed `com.example.pad2display.debug`, verified `SecondScreenService` foreground (`foregroundId=1001`), mDNS `_display._tcp` & `_miracast._tcp` on port `7250`, and Settings Latency Profile switching + `secondscreen_prefs.xml` persistence (`ULTRA_LOW_LATENCY` / `BALANCED`).
    - Confirmed live Windows `Win + K` streaming (`192.168.137.1:7236`, Session `1852069280`, `17,701+` frames displayed via `c2.qti.avc.decoder` with `M16` Keep-Alive probes `200 OK`) and user-verified in-player Rotation Lock, smooth Brightness Slider, and Latency Profile overlay behavior.

### Production Release v1.6.0: In-Player Display Controls & Latency Profiles (`fix/release-v1.6.0`)
- **Version**: `1.6.0` (`versionCode = 8` in [`app/build.gradle.kts`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/build.gradle.kts#L15-L16))
- **Release Branch**: `main`
- **Git Tag**: [`v1.6.0`](https://github.com/abhi200110/Second_Screen/releases/tag/v1.6.0)
- **Summary of Release Changes**:
  - **In-Player Display Controls (M13)**: Fullscreen Rotation Lock (`Auto`, `Landscape`, `Reverse Landscape`, `Portrait`) and window-scoped Brightness Slider (`0.05f..1.0f` seeded from system brightness + `Auto` reset) with leak-free `LaunchedEffect` / `DisposableEffect` teardown.
  - **Latency Profiles (M14)**: `Ultra-Low Latency` (`4` frames / `25 Mbps`), `Balanced` (`16` frames / `35 Mbps`), and `Quality (3K)` (`36` frames / `50 Mbps`) persisted in `secondscreen_prefs`, lock-free `queueStateLock` trimming in `VideoDecoder`, and `[MS-WFDPE]` `microsoft_max_bitrate` M3 negotiation.
  - **Verification**: `77` unit tests passing per variant (`0` skipped, `0` failed), `0` lint errors, and confirmed live `OnePlus Pad 2` + Windows `Win + K` E2E streaming.

### Wireless P2P UIBC Touch Remediation (`fix/p2p-uibc-touch`)
- **Multi-Homed P2P UIBC Routing ([`NetworkMonitor.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/NetworkMonitor.kt), [`UibcManager.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcManager.kt), [`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt), [`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt))**:
  - Extracted shared `NetworkMonitor.bindSocketToDestinationNetwork(context, socket, destIp)` so both `RtspServer` and `UibcManager` bind outgoing sockets to the matching local CIDR interface AND Android `Network.bindSocket()` (preferring subnet match and falling back to `p2p*`), preventing `wlan0` policy misrouting in `DIRECT_P2P` while leaving loopback (`127.0.0.1`) and MS-MICE (`wlan0`) untouched.
- **UIBC Connection Lifecycle & Protocol Fixes ([`UibcManager.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcManager.kt), [`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt))**:
  - Made `UibcManager.connect()` idempotent for an active or in-progress `remoteIp:port` under `connectLock` so post-`PLAY` `onUibcNegotiated` verification never cancels an in-flight M4 TCP connect or HID descriptor flush; drained stale queued events on `disconnect()` and guarded worker exit state updates by job/socket identity.
  - Added `SingleTouch/USB` to M3 `hidc_cap_list` for pen descriptor parity, tracked `uibcSettingEnabled` + `input_category_list` (`HIDC` vs `GENERIC`) across split or post-`PLAY` `SET_PARAMETER` messages (`M4`/`M14`), and dispatched `UibcProtocol.buildGenericTouchEvent` when `GENERIC` is negotiated without `HIDC`.
- **Player Touch State Sync & Link Visibility ([`MainAppScaffold.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/MainAppScaffold.kt), [`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt))**:
  - Unified `MainAppScaffold` touch state directly with `uibcState.isTouchEnabled` / `service?.setTouchEnabled(...)` and updated the fullscreen player banner & button to display `"Touch: No Link"` / `"Connecting…"` when `!uibcState.isConnected`.
- **Live Hardware Diagnosis & HIDC Absolute Mouse Support ([`UibcProtocol.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcProtocol.kt), [`UibcManager.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcManager.kt))**:
  - Verified on Windows 11 (`MSMiracastSource/10.00.26100.10248`) + physical `OnePlus Pad 2 (<device-serial>)` over Direct P2P: `GENERIC`-only M3 (`hidc_cap_list=none`) causes Windows to skip opening port `50000`, `MultiTouch` with Feature Report `0x55` causes `WUDFHost`/`VHF` to surprise-remove the touchscreen (`CM_PROB_PHANTOM`) because UIBC cannot serve `GET_FEATURE`, and `MultiTouch` without Feature Report leaves `cMaxContacts = 0` so `win32k` ignores touch reports.
  - Added `WINDOWS_MOUSE_REPORT_DESCRIPTOR` + `buildHidcAbsoluteMouseReportPacket` (`HidType.MOUSE`, 3 buttons + 15-bit `0..32767` X/Y without requiring Feature Reports or Scan Time) and routed HIDC touch, drag, click, and right-click through Absolute Mouse while preserving `SINGLE_TOUCH` pen and `GENERIC` fallback.
- **Code Review Fixes ([`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt), [`UibcManager.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcManager.kt), [`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt))**:
  - Separated `longPressTriggered` from `isDragging` in `FullscreenPlayerScreen.kt` so post-right-click finger movement/lift does not emit stray `MOUSE_MOVE` or `LEFT_MOUSE_UP_TOUCH_UP` events onto open Windows context menus.
  - Tracked `gestureJob` and `activeHidcConfigured` in `UibcManager.kt` so `disconnectLocked()` cancels in-flight click/right-click coroutines, re-checks connection state after delays, differentiates `MOVE`/`HOVER` logging, and re-negotiates descriptors cleanly if `useHidcInput` changes.
  - Handled explicit `input_category_list=none` and `generic_cap_list=none` symmetrically in `RtspServer.kt` alongside `hidc_cap_list=none`.
- **Tests**: Added `testHidcAbsoluteMouseReportPacketFraming`, `testUibcManagerHidcAbsoluteMouseFlowDispatchesDescriptorsAndReports`, `testUibcManagerIdempotentConnectAvoidsDoubleSocketChurn`, `testUibcManagerGenericOnlyCategorySendsGenericTouchWithoutHidcDescriptors`, and `testRtspSplitEnableAndPortNegotiationWithCategoryParsing` in [`UibcTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/UibcTest.kt), plus fixed an accept-thread scheduling race in [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt).
  - `.\gradlew.bat test lint assembleDebug assembleRelease --no-daemon`: `BUILD SUCCESSFUL` (`82` unit tests per variant — `22` `UibcTest`, `33` `ProtocolTest`, `10` `AudioTest`, `7` `HevcTest`, `4` `NetworkRecoveryTest`, `6` `StylusTest`, `0` failures, `0` skipped; `lint`: `0` errors, `30` warnings; physical P2P Absolute Mouse E2E hardware verification pending user confirmation).









### Code Review Audit Remediation (`fix/p2p-uibc-touch`)
- **Service, Networking, RTSP & MICE Fixes ([`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt), [`NetworkMonitor.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/NetworkMonitor.kt), [`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt), [`MiceServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/mice/MiceServer.kt), [`MiceDiscoveryService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/mice/MiceDiscoveryService.kt))**:
  - **H1**: Cleared `rtspServer.expectedPeerIp = null` in `resetActiveMediaPipeline()` so stale MS-MICE peer pins never reject subsequent Direct P2P or new-peer connections.
  - **H3**: Added `isLikelyP2pDestination()` (`192.168.49.*` / `192.168.137.*`) and `preferP2p: Boolean = false` to `NetworkMonitor` socket-binding helpers; passed `preferP2p = true` from `onP2pConnected()` so off-subnet MS-MICE LAN traffic is never pinned to `p2p0`.
  - **M2**: Extended `sanitizeLogMessage()` to redact `Source='[^']*'` and unquoted `SOURCE_READY from .+?(?= \()` in release logs and exported diagnostics JSON.
  - **M4**: Guarded UIBC activation in `RtspServer` (`SET_PARAMETER` and post-`PLAY`) so `onUibcNegotiated` runs only when `uibcUseHidc || uibcUseGeneric` (otherwise invokes `onUibcDisabled`); removed unimplemented `Gesture/USB, RemoteControl/USB` from M3 `hidc_cap_list`.
  - **M6**: Tracked connected client sockets in `MiceServer` via `ConcurrentHashMap.newKeySet<Socket>()` and closed/cleared them immediately in `stop()` using direct `hasNext()`/`next()`/`remove()` iteration (avoiding Kotlin `toList()`'s `size == 1` race against concurrent `handleClient` removal that threw `NoSuchElementException` under `testReleaseUnitTest`).
  - **L1 / L2 / L5**: Replaced `@Volatile pendingUnregisterCount` with `AtomicInteger` and guarded `restartAdvertising()` against post-stop re-registration in `MiceDiscoveryService`; set `activeRemoteIp` immediately on `accept()` in `RtspServer`; replaced hardcoded `"OnePlus Pad 2"` in `restartActiveMode()` with `Settings.Global.DEVICE_NAME` / `Build.MODEL` fallback.
- **UIBC & Media Pipeline Fixes ([`UibcManager.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcManager.kt), [`UibcProtocol.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcProtocol.kt), [`AudioPlayer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/AudioPlayer.kt), [`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt), [`RtpReceiver.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/RtpReceiver.kt))**:
  - **H2**: Gated `UibcManager.sendStylusEvent()` on `useHidcInput` (Generic tip down/up fallback, skipping hover in Generic-only mode) and gated `sendKeyEvent()` HIDC/Generic emits independently.
  - **H4**: Serialized `AudioPlayer` `MediaCodec` operations under `codecLock` (copying decoded PCM before releasing the lock), added safe `writePcmSafe()`, and swapped the new `AudioTrack` before retiring the old one on sample-rate changes.
  - **M1**: Split `VideoDecoder.releaseCodec()` / `resetSession()` / `initCodec()` into `detachCodecLocked()` and lock-free `finishReleaseCodec()` so `runBlocking` worker joins never run while holding `synchronized(this)`; added `length` bounds check in `decodeAccessUnit()`.
  - **M3**: Switched `UibcManager.updateState()` and stylus state updates to atomic `_state.update { ... }` and drained stale `eventChannel` packets right before marking connected.
  - **L3 / L5**: Placed `UibcInputCategory.GENERIC.value` in `octet1` (matching WFD Spec §4.11.1 Table 4-4) in `UibcProtocol`; set `soTimeout = 1000` in `RtpReceiver` to reset `bitrateMbps` to `0.0` during packet stalls.
- **Compose UI & Lint Cleanup ([`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt), [`MainAppScaffold.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/MainAppScaffold.kt), [`SettingsScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/SettingsScreen.kt), [`SessionScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/SessionScreen.kt), [`DeveloperScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/DeveloperScreen.kt), [`HomeScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/HomeScreen.kt), [`NavTab.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/NavTab.kt), [`TopBar.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/components/TopBar.kt), [`CommonComponents.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/components/CommonComponents.kt))**:
  - **M5 / L5**: Cancelled `longPressJob` on `surfaceDestroyed`, 3-finger toggle, and touch disable; re-checked UIBC connection before haptic/right-click; fixed 3-finger toggle to trigger once per gesture (`pointerCount == 3`); cached `setVideoDimensions` calls; passed `inRange = false` on stylus `ACTION_CANCEL`; silenced `ClickableViewAccessibility`; replaced hardcoded `"OnePlus Pad 2"` in `HomeScreen` with dynamic device name lookup.
  - **L4 / Lint**: Removed unused screen parameters, legacy `NavTab` aliases, and unused `CommonComponents` wrappers; wrapped `Settings.Global.getString` in `HomeScreen` with `try/catch`; reordered `modifier: Modifier = Modifier` parameters across `TopBar`, `CommonComponents`, `DeveloperScreen`, and `MirrorScreen` (`ModifierParameter` warnings reduced `13` → `0`).
- **Theme, Resource Polish & RTP Telemetry ([`Theme.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/Theme.kt), [`MainActivity.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/MainActivity.kt), [`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt), [`RtpReceiver.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/RtpReceiver.kt))**:
  - Persisted `ThemeState.themeMode` in `secondscreen_prefs` (loaded in `MainActivity.onCreate()`, saved from `TopBar.kt` and `SettingsScreen.kt`).
  - Removed legacy `Visily*` color aliases from `Theme.kt` and migrated `FullscreenPlayerScreen.kt` to `LovableDarkColors.*`.
  - Moved `workspace_display.jpg` → `drawable-nodpi/`, moved `ic_launcher*.xml` from `mipmap-anydpi-v26/` → `mipmap-anydpi/`, and added `<monochrome>` adaptive icon layers.
  - Added RFC 3550 `packetsLost` / `packetsOutOfOrder` tracking (including `65535 → 0` rollover and `SocketTimeoutException` flush) in `RtpReceiver.kt`.
- **Verification**:
  - Added regression tests across [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt) (+5, incl. `testRtpReceiverTracksLossOutOfOrderAndRollover`), [`UibcTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/UibcTest.kt) (+3), and [`AudioTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/AudioTest.kt) (+1); updated `testRtspSplitEnableAndPortNegotiationWithCategoryParsing` to assert `onUibcDisabled` on clearing all categories.
  - `.\gradlew.bat clean test lint assembleDebug assembleRelease`: `BUILD SUCCESSFUL` (`91` unit tests per variant — `38` `ProtocolTest`, `25` `UibcTest`, `11` `AudioTest`, `7` `HevcTest`, `4` `NetworkRecoveryTest`, `6` `StylusTest`; `0` failures, `0` skipped; `lint`: `0` errors, `12` warnings down from `30` — zero app-code/resource/UI warnings; only SDK/dependency versions and expected `PrivateApi` remain).
  - **OnePlus Pad 2 (`<device-serial>`, Android 17 / SDK 37) Smoke Test & Live Windows 11 Direct P2P Verification**: Installed `app-debug.apk`, cold-launched `MainActivity` (`899 ms`), verified `SecondScreenService` foreground (`types=0x12`), TCP listeners `:7236` & `:7250`, dynamic device name `OnePlus Pad 2` registered for both `_display._tcp` and `_miracast._tcp` on port `7250`, and `0` `AndroidRuntime:E` crashes. Live Windows 11 (`MSMiracastSource/10.00.26100.10248`) Direct P2P (`<tablet-p2p-ip>` ↔ `192.168.137.1`) verified `Session 38256686`, RTSP `:7236` `ESTAB` with bidirectional M16 keep-alives (`200 OK`), UIBC `:50000` `ESTAB`, `c2.qti.avc.decoder` `1920x1080 (16:9)` (`inputFps=60, outputFps=60, renderFps=60, discardFps=0`, `8,401+` frames, `53,693+` RTP pkts @ `2.9 Mbps`), and `48 kHz` Stereo `FLAG_LOW_LATENCY` `AudioTrack` (`state:started`, `mutedState:none`). (Visual UIBC touch/drag/stylus confirmation on Windows and MS-MICE ↔ Direct P2P switch check pending user confirmation.)

### Pen / Stylus Latency & Jank Fixes (`fix/p2p-uibc-touch`)
- **Live Diagnosis on OnePlus Pad 2 (`<device-serial>`, Android 17 / SDK 37, Windows 11 Direct P2P)**:
  - Observed `33.76%` janky frames (`95` Slow UI thread, `387` High input latency, `99th percentile 113 ms`, `53%` CPU / `28%` kernel) and 12 `wfd_idr_request` dispatches in ~50 s (`CSeq 50–66`) with FPS dips (`60 → 11 → 0 → 8`).
- **Targeted Fixes ([`UibcManager.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/UibcManager.kt), [`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt), [`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt), [`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt), [`ResolutionPreference.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/ResolutionPreference.kt), [`NetworkMonitor.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/NetworkMonitor.kt), [`HomeScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/HomeScreen.kt), [`DeveloperScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/DeveloperScreen.kt), [`SessionScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/SessionScreen.kt))**:
  - **UIBC & Stylus (`UibcManager`, `FullscreenPlayerScreen`)**: Wrapped UIBC output stream in `BufferedOutputStream(1024)` so burst `flush()` genuinely coalesces writes; set `trafficClass = 0xB8` (DSCP EF); separated UI event throttle (`80 ms`, clamped pressure, immediate `HOVER ↔ DOWN ↔ UP` via `lastStylusDown`) from writer-local `lastCounterPublishMs` with drain-flush so final `packetsSent` never drops; added single-pointer stylus fast path, palm/multi-touch `ACTION_POINTER_DOWN`/`ACTION_POINTER_UP` stylus lift handling + `longPressJob` cancellation, and `60 Hz` `ACTION_HOVER_MOVE` throttling.
  - **Decoder & RTSP (`VideoDecoder`, `RtspServer`, `ResolutionPreference`)**: Raised `inputJob`/`outputJob` to `Process.THREAD_PRIORITY_URGENT_DISPLAY` (tid-guarded restore); retried `dequeueInputBuffer` (`4×` IDR / `2×` P-frame) and resynced via `awaitingKeyframe` + IDR on drop; moved overflow `log()` outside `queueStateLock`; raised `requestIdrFrame()` cooldown `350 ms → 2000 ms` (`force` override); updated `PAD2_3K_NATIVE` level mask `07 → 1f`; gated `microsoft_video_codecs` emission on explicit query key; capped `microsoft_max_bitrate` to `12 Mbps` when on `2.4 GHz`.
  - **Network Band & Loss Telemetry (`NetworkMonitor`, `HomeScreen`, `DeveloperScreen`, `SessionScreen`)**: Populated `frequencyMhz`, `linkSpeedMbps`, `rssiDbm`, `is24Ghz`, and `bandLabel` from `WifiInfo`; replaced hardcoded `"WLAN · 5 GHz (MS-MICE)"` with live band + `2.4 GHz` warning banner; exposed `packetsLost`, `packetsOutOfOrder`, `frequencyMhz`, `wifiBand`, and `linkSpeedMbps` in `DeveloperScreen`, diagnostics JSON, and `SessionScreen`.
- **Verification**:
  - Added `testUibcManagerRapidBurstPublishesFinalPacketCountAndDiscreteStylusTransitions` ([`UibcTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/UibcTest.kt)) and `test24GhzBitrateCapAndPad2LevelMaskAndCodecKeyGate` ([`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt)).
  - `.\gradlew.bat test lint assembleDebug assembleRelease`: `BUILD SUCCESSFUL` (`93` unit tests per variant, `0` failures, `0` skipped; `lint`: `0` errors, `12` warnings).

### Fullscreen Overlay Auto-Hide & Remaining Fixes (`fix/p2p-uibc-touch`)
- **Overlay Auto-Hide & Notification-Bar Reveal ([`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt), [`MainAppScaffold.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/MainAppScaffold.kt))**:
  - Configured immersive fullscreen (`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`) hiding status & navigation bars, restored on exit.
  - Overlay pill starts visible briefly on entry (`4 s`), then auto-hides completely along with expanded controls; ordinary canvas taps, drawing, stylus strokes, and 3-finger touches never re-show it.
  - Reveals again **only** when accessing/pulling down the notification bar via `WindowInsetsCompat.Type.statusBars()` transition, `OnWindowFocusChangeListener` (notification shade pull-down), or a downward finger swipe from the top `48.dp` edge (suppressing premature Windows drag slop until resolved); auto-hide pauses while menus, brightness slider, or shade are open.
  - Added live `2.4 GHz` & `packetsLost` amber dot + badge on both the compact overlay pill and expanded controls bar.
- **Remaining Code & Protocol Fixes**:
  - **Touch / Palm Router ([`FullscreenInputRouter.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/uibc/FullscreenInputRouter.kt))**: Extracted JVM-testable `StylusPalmStateMachine` and `FullscreenOverlayGesture.isTopEdgeRevealSwipe(...)` and wired both into `FullscreenPlayerScreen.kt`.
  - **RTP Reorder Recovery ([`RtpReceiver.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/RtpReceiver.kt))**: Replaced inline seq tracking with zero-allocation `RtpSequenceTracker` (64-packet reorder bitmask) that decrements `totalLost` when a late out-of-order packet fills a gap and drops in-window duplicates; added optional `onRtpPacket(..., markerBit)` hook and one-shot debug log when `M=1` is observed on PT=33.
  - **TS Marker-Bit Hook ([`TsDemuxer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/TsDemuxer.kt))**: Added opt-in `flushOnMarker: Boolean = false` and `processRtpPayload(..., markerBit)` (kept `false` by default until live Windows PT=33 capture confirms `M=1` marks end-of-frame).
  - **Decoder Overflow Refinement ([`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt))**: On queue overflow, trims strictly before the newest queued IDR keyframe when present instead of wiping the queue and locking `awaitingKeyframe = true`.
  - **Hardware HEVC Gate ([`RtspServer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/rtsp/RtspServer.kt), [`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt))**: Added `isHevcSupported` callback backed by `MediaCodecList` hardware-decoder check before advertising `microsoft_video_codecs: 01 00000003`.
- **Verification**:
  - Added 7 new tests (`testRtpSequenceTrackerRecoveryDuplicatesAndWraparound`, `testTsDemuxerFlushOnMarkerOptIn`, `testVideoDecoderOverflowPreservesQueuedIdr`, `testRtspHevcCapabilityGatedByHardwareSupport` in [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt); `testStylusPalmStateMachineLiftingStylusWithPalmDown`, `testStylusPalmStateMachineCancelsFingerLongPressOnStylus`, `testTopEdgeRevealSwipeDetection` in [`StylusTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/StylusTest.kt)); updated `testRtpReceiverTracksLossOutOfOrderAndRollover` to assert `packetsLost == 1L` after OOO recovery.
  - `.\gradlew.bat test lint assembleDebug assembleRelease`: `BUILD SUCCESSFUL` (`100` unit tests per variant — `ProtocolTest`: 43, `UibcTest`: 26, `AudioTest`: 11, `StylusTest`: 9, `HevcTest`: 7, `NetworkRecoveryTest`: 4; `0` failures, `0` errors, `0` skipped; `lint`: `0` errors, `12` warnings).

### Live Hardware Low-Latency Decoder, Burst Overflow & Full-Screen Top-Edge Reveal (`fix/p2p-uibc-touch`)
- **Hardware Findings on OnePlus Pad 2 (`<device-serial>`, Android 17 / SDK 37)**:
  - Baseline live stream improved significantly after previous batch: jank `33.76% → 10.75%`, 90th UI frame `57–113 ms → 29 ms`, app CPU `53% → 24.1%`, `0` crashes, `0` `no decoder input buffer`, and `0` RTP `M=1` marker bits observed (confirming `flushOnMarker = false` default is correct for Windows 11 `MSMiracastSource`).
  - Remaining lag root causes confirmed via `dumpsys media.player` / `media.metrics` / logcat: `MediaCodec.createDecoderByType()` chose `c2.qti.avc.decoder` (`low-latency.on=0`, `frame-rate=1`, `num-output-slots=15`, `latency.avg=31.4 ms`, `max=1,215 ms`) instead of Qualcomm's `c2.qti.avc.decoder.low_latency`; `16/16` burst overflow with IDR at index `0` caused `11` overflows in `6 ms` + `21` `wfd_idr_request`s (FPS dips `59 → 15–22 FPS`); top-edge reveal swipe missed the top black letterbox bar in `FIT` mode because it was attached only to `SurfaceView`.
- **Minimal, Zero-Polling Fixes**:
  - [`VideoDecoder.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/VideoDecoder.kt): Added `findPreferredLowLatencyDecoderName()` preferring `*.low_latency` / `FEATURE_LowLatency` hardware decoders (with clean fallback to `createDecoderByType()`, caching `preferredName` before `release()`); set `MediaFormat.KEY_FRAME_RATE = 60`; absorbed transient Wi-Fi bursts up to `minOf(60, maxQueueFrames + 12)` when an IDR sits at queue index `0` instead of dropping the GOP/spamming IDRs; rate-limited overflow logging to 1/sec (`logOverflowThrottled`).
  - [`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt): Added passive `PointerEventPass.Initial` `pointerInput` listener on the outer full-screen root `Box` so downward finger swipes from the top `48.dp` edge work even across black letterbox bars in `FIT` mode with zero polling or normal-touch interference.
  - Updated `testVideoDecoderOverflowPreservesQueuedIdr` in [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt) to assert IDR-at-head burst absorption without `awaitingKeyframe` or IDR spam.
- **Verification**:
  - `.\gradlew.bat test lint assembleDebug assembleRelease`: `BUILD SUCCESSFUL` (`100` unit tests per variant, `0` failures, `0` errors, `0` skipped; `lint`: `0` errors, `12` warnings).
  - **OnePlus Pad 2 (`<device-serial>`, Android 17 / SDK 37, Windows 11 Direct P2P `1920×1080` @ 2.4 GHz)**:
    - Confirmed `c2.qti.avc.decoder.low_latency` active with `frame-rate=60`, `0` crashes, `0` errors, `0` dropped input buffers, and `[RTP] Observed RTP Marker bit (M=1) on PT=33 stream` (`flushOnMarker` remains `false` until end-of-frame alignment is confirmed).
    - **Balanced (16-frame queue + `.low_latency`)**: sustained **`59.4–59.8 FPS`**, `1` startup overflow (`0` steady), `2` IDRs (`0` steady), `gfxinfo` `11.87%` jank (`24 ms` p90 / `42 ms` p95 / `200 ms` p99 / `14 ms` GPU p99), UI thread `< 1%` CPU.
    - **Ultra-Low Latency (4-frame queue + `.low_latency`)**: confirmed active in `secondscreen_prefs.xml`; `57.8–58.9 FPS` between 2.4 GHz clumps, brief dips (`37–43 FPS`) on `4/4` clump overflows (`5` logged / `5` suppressed, `4` IDRs). (Recommendation: `Balanced` on 2.4 GHz, `Ultra-Low Latency` + `720p` on 2.4 GHz or `1080p` on 5 GHz.)

### Production Release v1.6.1: Low-Latency Decoder, Stylus/UIBC Hardening & Auto-Hide Overlay (`fix/release-v1.6.1`)
- **Version**: `1.6.1` (`versionCode = 9` in [`app/build.gradle.kts`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/build.gradle.kts#L15-L16))
- **Release Branch**: `main`
- **Git Tag**: [`v1.6.1`](https://github.com/abhi200110/Second_Screen/releases/tag/v1.6.1)
- **Summary**: Integrates `fix/p2p-uibc-touch` (P2P socket binding, HIDC absolute mouse & stylus/palm routing, security/concurrency hardening, 2.4 GHz telemetry & bitrate cap, hardware low-latency decoder selection with `KEY_FRAME_RATE = 60`, burst-overflow IDR protection, RTP OOO loss recovery, hardware HEVC capability gate, theme persistence, lint cleanup, and auto-hiding fullscreen overlay pill revealed via notification bar / top-edge swipe).
- **Verification**: `100` unit tests passing per variant (`0` failures, `0` skipped), `0` lint errors (`12` warnings), clean debug + release builds, and live OnePlus Pad 2 + Windows 11 Direct P2P verification (`59.4–59.8 FPS` steady in `Balanced` + `c2.qti.avc.decoder.low_latency`).

### Repo Hygiene & Privacy Rules (`chore/repo-hygiene`)
- Scrubbed local Windows user path, ADB device serial, P2P MAC, and LAN/P2P DHCP IPs from [`GEMINI.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/GEMINI.md) and [`README.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/README.md) (`0` remaining matches outside unit tests).
- Tightened [`.gitignore`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/.gitignore) (`.kotlin/`, `.env`, `.env.*`, `google-services.json`, `*.p12`, `*.pfx`, `*.pem`, `*.key`, `*.hprof`, `*.pcap`, `*.zip`) and removed unreferenced `tablet_screen.png` (`465 KB`).
- Added explicit Repo Privacy & Hygiene rules to [`.agents/rules/git-workflow.md`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/.agents/rules/git-workflow.md) (Sections 8 & 17) and this context file.

### Post-v1.6.1 Hardening & Modernization Series (Integrated into `dev`)
1. **`chore/verify-rtp-marker-flush`**: Added zero-overhead one-shot RTP `M=1` vs next-`PUSI` alignment probe (`onMarkerProbeResult`) in [`TsDemuxer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/TsDemuxer.kt) wired to `SecondScreenService.addLog()` + `testTsDemuxerMarkerAlignmentProbe` (`flushOnMarker` remains `false` pending live 200-sample probe confirmation).
2. **`chore/supply-chain-ci`**: Enabled `dependencyLocking { lockAllConfigurations() }` in [`app/build.gradle.kts`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/build.gradle.kts), generated `app/gradle.lockfile` + `settings-gradle.lockfile`, and added least-privilege `osv-scan` (`google/osv-scanner-action/.github/workflows/osv-scanner-reusable.yml@v2.8.1`, `upload-sarif: false`) to [`.github/workflows/ci.yml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/.github/workflows/ci.yml).
3. **`chore/sdk-36-upgrade`**: Upgraded `compileSdk` & `targetSdk` `34 → 36` (keeping AGP `8.13.2`, Gradle `8.14.8`, Kotlin `2.0.20`), enabled `enableEdgeToEdge()` synced with `ThemeState` in [`MainActivity.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/MainActivity.kt), removed deprecated bar color items in [`themes.xml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/res/values/themes.xml), added status-bar/cutout insets to [`TopBar.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/components/TopBar.kt), replaced `ViewCompat.setOnApplyWindowInsetsListener(LocalView.current)` in [`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt) with Compose `WindowInsets.statusBars`, and added `displayCutoutPadding()`. Cleared `OldTargetApi` lint warning.
4. **`refactor/i18n-strings`**: Extracted user-facing UI strings across `NavTab`, `TopBar`, `MainAppScaffold`, `HomeScreen`, `SessionScreen`, `MirrorScreen`, and `SettingsScreen` into [`strings.xml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/res/values/strings.xml). (`DeveloperScreen` raw telemetry/JSON and protocol tokens left unchanged intentionally.)
5. **Local Branch Pruning**: Removed merged local branches cleanly via `git branch -d` (kept `main`, `dev`, and `origin` untouched).
- **Verification**: `.\gradlew.bat test lint assembleDebug assembleRelease`: `BUILD SUCCESSFUL` (`101` unit tests per variant, `0` failures, `0` errors, `0` skipped; `lint`: `0` errors, `11` warnings). Note: live OnePlus Pad 2 hardware re-test of SDK 36 edge-to-edge/cutouts/theme icons and the 200-sample `M=1` probe output awaits next install/cast.

### Post-Dev Review Fixes (`fix/post-dev-review`)
- **Round 1 Review (`4294632b`) → Parallel Fix Agents (`ab9afc4e`, `d5e290ec`) → Round 2 Review (`4137cd0a`, `PASS WITH NOTES` + final `MainActivity` fix)**:
  - **Selective Gradle Locking ([`app/build.gradle.kts`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/build.gradle.kts))**: Excluded `_internal-*`, `kotlinNative`, and `kotlinBuildToolsApi` host/UTP configs from locking (`app/gradle.lockfile` shrunk `247 → 112` lines, `0` `netty`/`grpc`/`gson:2.8` entries); removed orphaned `settings-gradle.lockfile`.
  - **Marker Probe Hardening ([`TsDemuxer.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/media/TsDemuxer.kt), [`SecondScreenService.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/service/SecondScreenService.kt), [`ProtocolTest.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/test/java/com/example/pad2display/ProtocolTest.kt))**: Invoked `onMarkerProbeResult` outside `synchronized(this)`, ignored duplicate continuation TS packets and CC discontinuities in probe stats, shortened release log line below `120` chars, and added `testTsDemuxerMarkerProbeSkipsDuplicatesAndDiscontinuity` (asserts `!Thread.holdsLock(demuxer)`).
  - **Edge-to-Edge, Cutouts & i18n ([`FullscreenPlayerScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/FullscreenPlayerScreen.kt), [`MainActivity.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/MainActivity.kt), [`MainAppScaffold.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/MainAppScaffold.kt), [`SessionScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/SessionScreen.kt), [`SettingsScreen.kt`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/java/com/example/pad2display/ui/SettingsScreen.kt), [`strings.xml`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/src/main/res/values/strings.xml))**: Forced white system-bar icons over black fullscreen canvas with restore in `onDispose`, changed `MainActivity` icon sync from `SideEffect` to `LaunchedEffect(useLightSystemBarIcons)` so recompositions cannot clobber fullscreen icons, wrapped `statusBars.getTop(density) > 0` in `derivedStateOf`, added horizontal `displayCutout` insets to `Scaffold`, converted `String`-based segmented controls to `Boolean`, and suppressed `Typos` on `.ps1` in `strings.xml`.
- **Verification**: `.\gradlew.bat test lint assembleDebug assembleRelease`: `BUILD SUCCESSFUL` (`102` unit tests per variant, `0` failures, `0` errors, `0` skipped; `lint`: `0` errors, `10` warnings). Live OnePlus Pad 2 check confirmed dual-install conflict (`com.example.pad2display` release holding `:7236` vs `com.example.pad2display.debug` getting `EADDRINUSE`) and dead `WfdShellHelper` (restarted UID 2000 PID cleanly via `tools/enable-wfd-p2p.ps1`).

### Production Release v1.7.0: SDK 36 Edge-to-Edge, Supply-Chain CI & i18n (`fix/release-v1.7.0`)
- **Version**: `1.7.0` (`versionCode = 10` in [`app/build.gradle.kts`](file:///D:/CODE_PLAYGROUND/SCREEN_MIRROR/app/build.gradle.kts#L15-L16))
- **Release Branch**: `main`
- **Git Tag**: [`v1.7.0`](https://github.com/abhi200110/Second_Screen/releases/tag/v1.7.0)
- **Summary**: Upgrades `compileSdk`/`targetSdk` `34 → 36` with full edge-to-edge + cutout inset support and theme-synced status-bar icons; adds selective Gradle dependency locking (`app/gradle.lockfile`) and least-privilege SHA-pinned `osv-scanner-action` (`v2.8.1`) in CI; extracts Compose UI strings into `strings.xml` with `Boolean`-backed segmented controls; hardens `TsDemuxer` one-shot `M=1` marker alignment probe; scrubs local identifiers and tightens repo privacy rules & `.gitignore`.
- **Verification**: GitHub Actions CI run `52305533942` (`5b7a5ac`): **`Android Test, Lint & Build` `success`**, **`OSV Vulnerability Scan` `success` (`0` CVEs)**; `102/102` unit tests per variant, `0` lint errors (`10` warnings). Live OnePlus Pad 2 (`<device-serial>`, Android 17 / SDK 37) verified `EDGE_TO_EDGE_ENFORCED` + `layoutInDisplayCutoutMode=always`, Light/Dark `TopBar` contrast and clearance above `84 px` status bar, borderless `3000×2120` fullscreen, and `9,901+` frames rendered at `1920×1280` (`c2.qti.avc.decoder.low_latency`, `0` overflows, `0` steady IDRs, `19 ms` p90 UI, `11 ms` p99 GPU, `7.76%` legacy jank).
