using System.Diagnostics;
using System.Drawing;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading.Channels;
using System.Windows.Forms;

namespace SecondScreenUsbSender;

internal readonly record struct SenderOptions(
    string Mode,
    int MonitorIndex,
    int Width,
    int Height,
    int Fps,
    int BitrateBps,
    int Seconds,
    string? HostArg,
    string? SerialArg,
    bool Tray);

/// <summary>
/// SecondScreen Wired USB Companion Sender for Windows 10/11.
///
/// Supports three zero-Wi-Fi USB transports:
/// 1. Driverless AOA 2.0 + WinUSB (VID_18D1 PID_2D00..2D05 SSU2 bulk endpoints) — Zero ADB / Zero Tethering.
/// 2. USB Tethering (RNDIS/CDC-NCM) — Zero ADB / Zero USB Debugging required.
/// 3. ADB USB Tunneling (`adb forward` + `adb reverse`) over 127.0.0.1.
/// </summary>
internal static class Program
{
    internal enum SessionOutcome
    {
        Completed,
        NoDeviceFound
    }

    private const int RtspPort = 7236;
    private const int MediaPort = 19001;
    private const int UibcPort = 50000;

    [STAThread]
    static async Task<int> Main(string[] args)
    {
        Console.WriteLine("=== SecondScreen Wired USB Sender (Windows -> Android) ===");

        var fps = ParseIntArg(args, "--fps", 60);
        var rawBitrate = ParseIntArg(args, "--bitrate", 16);
        var bitrateBps = rawBitrate > 200 ? rawBitrate : rawBitrate * 1_000_000;
        var monitorIdx = ParseIntArg(args, "--monitor", 0);
        var requestedWidth = ParseIntArg(args, "--width", 1920);
        var requestedHeight = ParseIntArg(args, "--height", 1080);
        var serialArg = ParseStringArg(args, "--serial");
        var modeArg = (ParseStringArg(args, "--mode") ?? "auto").Trim().ToLowerInvariant();
        var hostArg = ParseStringArg(args, "--host");
        var probeSeconds = ParseIntArg(args, "--seconds", 0);
        var trayMode = HasFlag(args, "--tray");

        if (modeArg is not ("auto" or "aoa" or "tether" or "adb"))
        {
            Console.Error.WriteLine($"ERROR: Unknown --mode '{modeArg}'. Expected auto, aoa, tether, or adb.");
            return 1;
        }

        var options = new SenderOptions(
            Mode: modeArg,
            MonitorIndex: monitorIdx,
            Width: requestedWidth,
            Height: requestedHeight,
            Fps: fps,
            BitrateBps: bitrateBps,
            Seconds: probeSeconds,
            HostArg: hostArg,
            SerialArg: serialArg,
            Tray: trayMode);

        if (trayMode)
        {
            return await TrayWatchRunner.RunAsync(options);
        }

        using var cts = new CancellationTokenSource();
        ConsoleCancelEventHandler handler = (_, e) => { e.Cancel = true; cts.Cancel(); };
        Console.CancelKeyPress += handler;
        if (probeSeconds > 0) cts.CancelAfter(TimeSpan.FromSeconds(probeSeconds));

        try
        {
            var outcome = await RunSingleCycleAsync(options, silentNotFound: false, onStreamingStarted: null, cts.Token);
            return outcome == SessionOutcome.Completed ? 0 : 1;
        }
        catch (OperationCanceledException)
        {
            Console.WriteLine("Wired USB session stopped cleanly.");
            return 0;
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"Session error: {ex.GetType().Name}: {ex.Message}");
            return 2;
        }
        finally
        {
            Console.CancelKeyPress -= handler;
        }
    }

    internal static async Task<SessionOutcome> RunSingleCycleAsync(
        SenderOptions opts,
        bool silentNotFound,
        Action<string>? onStreamingStarted,
        CancellationToken ct)
    {
        var screens = Screen.AllScreens;
        if (screens.Length == 0)
        {
            if (!silentNotFound) Console.Error.WriteLine("ERROR: No active desktop display monitor found to capture.");
            return SessionOutcome.NoDeviceFound;
        }
        var targetScreen = screens[Math.Clamp(opts.MonitorIndex, 0, screens.Length - 1)];
        var captureBounds = targetScreen.Bounds;
        var bitrateMbps = opts.BitrateBps / 1_000_000.0;
        Action<string> log = Console.WriteLine;

        if (!string.IsNullOrWhiteSpace(opts.HostArg))
        {
            if (opts.Mode is "adb" or "aoa")
            {
                Console.Error.WriteLine($"ERROR: --host cannot be combined with --mode {opts.Mode}.");
                return SessionOutcome.NoDeviceFound;
            }
            if (!IPAddress.TryParse(opts.HostArg, out var parsedHost))
            {
                Console.Error.WriteLine($"ERROR: Invalid --host IPv4 address '{opts.HostArg}'.");
                return SessionOutcome.NoDeviceFound;
            }
            if (parsedHost.IsIPv4MappedToIPv6) parsedHost = parsedHost.MapToIPv4();
            if (parsedHost.AddressFamily != AddressFamily.InterNetwork)
            {
                Console.Error.WriteLine($"ERROR: --host must be an IPv4 address (got '{opts.HostArg}').");
                return SessionOutcome.NoDeviceFound;
            }
            var resolvedLocal = UsbTetherDiscovery.ResolveLocalIpForTarget(parsedHost);
            if (resolvedLocal == null)
            {
                Console.Error.WriteLine($"ERROR: Cannot determine local Windows interface IP to reach {parsedHost}.");
                return SessionOutcome.NoDeviceFound;
            }

            Console.WriteLine($"Transport: USB Tethering / Direct ({resolvedLocal} -> {parsedHost})");
            Console.WriteLine($"Capturing monitor #{opts.MonitorIndex}: {captureBounds.Width}x{captureBounds.Height} -> {opts.Width}x{opts.Height} @ {opts.Fps} FPS ({bitrateMbps:F1} Mbps)");
            onStreamingStarted?.Invoke($"Streaming Tether ({parsedHost})");
            await RunTcpSessionAsync(parsedHost, resolvedLocal, isTetherMode: true, captureBounds, opts, ct);
            return SessionOutcome.Completed;
        }

        if (opts.Mode == "aoa")
        {
            using var aoa = AoaUsbDevice.OpenExistingAoa(log) ?? AoaUsbDevice.TrySwitchAndOpenAoa(log, ct);
            if (aoa == null)
            {
                if (!silentNotFound)
                {
                    Console.Error.WriteLine("ERROR: No AOA WinUSB device found or switched.");
                    Console.Error.WriteLine("Plug USB-C cable directly, open SecondScreen in 'Wired USB' mode, and ensure WinUSB is bound (tools\\usb-sender\\drivers\\secondscreen-aoa.inf).");
                }
                return SessionOutcome.NoDeviceFound;
            }

            Console.WriteLine($"Transport: AOA 2.0 WinUSB ({aoa.DevicePath})");
            Console.WriteLine($"Capturing monitor #{opts.MonitorIndex}: {captureBounds.Width}x{captureBounds.Height} -> {opts.Width}x{opts.Height} @ {opts.Fps} FPS ({bitrateMbps:F1} Mbps)");
            onStreamingStarted?.Invoke($"Streaming AOA ({opts.Width}x{opts.Height})");
            await RunAoaSessionAsync(aoa, captureBounds, opts, ct);
            return SessionOutcome.Completed;
        }

        if (opts.Mode == "tether")
        {
            var endpoint = UsbTetherDiscovery.DiscoverEndpoint();
            if (endpoint == null)
            {
                if (!silentNotFound)
                {
                    Console.Error.WriteLine("ERROR: No active USB Tethering (RNDIS / CDC-NCM) adapter found.");
                    Console.Error.WriteLine("Plug USB-C cable, enable Settings -> USB tethering on tablet, or pass --host <tablet-ip>.");
                }
                return SessionOutcome.NoDeviceFound;
            }

            Console.WriteLine($"Transport: USB Tethering RNDIS/NCM [{endpoint.Value.AdapterName}] ({endpoint.Value.LocalPcIp} -> {endpoint.Value.TabletGatewayIp})");
            Console.WriteLine($"Capturing monitor #{opts.MonitorIndex}: {captureBounds.Width}x{captureBounds.Height} -> {opts.Width}x{opts.Height} @ {opts.Fps} FPS ({bitrateMbps:F1} Mbps)");
            onStreamingStarted?.Invoke($"Streaming Tether ({endpoint.Value.TabletGatewayIp})");
            await RunTcpSessionAsync(endpoint.Value.TabletGatewayIp, endpoint.Value.LocalPcIp, isTetherMode: true, captureBounds, opts, ct);
            return SessionOutcome.Completed;
        }

        if (opts.Mode == "adb")
        {
            var adbPath = AdbBridge.FindAdbExecutable();
            var serials = adbPath != null ? AdbBridge.ListConnectedDeviceSerials(adbPath) : new List<string>();
            if (adbPath == null || serials.Count == 0)
            {
                if (!silentNotFound)
                {
                    Console.Error.WriteLine(adbPath == null
                        ? "ERROR: adb.exe not found in PATH or %LOCALAPPDATA%\\Android\\Sdk\\platform-tools."
                        : "ERROR: No authorized Android device connected over USB. Enable USB Debugging or use --mode tether / --mode aoa.");
                }
                return SessionOutcome.NoDeviceFound;
            }

            var serial = !string.IsNullOrWhiteSpace(opts.SerialArg) ? opts.SerialArg : serials[0];
            await RunAdbSessionAsync(adbPath, serial, captureBounds, opts, onStreamingStarted, ct);
            return SessionOutcome.Completed;
        }

        // AUTO priority (safe non-destructive ordering):
        // 1) Already-enumerated AOA device (VID_18D1 PID_2D00..2D05)
        using (var existingAoa = AoaUsbDevice.OpenExistingAoa(log))
        {
            if (existingAoa != null)
            {
                Console.WriteLine($"Transport: AOA 2.0 WinUSB ({existingAoa.DevicePath})");
                Console.WriteLine($"Capturing monitor #{opts.MonitorIndex}: {captureBounds.Width}x{captureBounds.Height} -> {opts.Width}x{opts.Height} @ {opts.Fps} FPS ({bitrateMbps:F1} Mbps)");
                onStreamingStarted?.Invoke($"Streaming AOA ({opts.Width}x{opts.Height})");
                await RunAoaSessionAsync(existingAoa, captureBounds, opts, ct);
                return SessionOutcome.Completed;
            }
        }

        // 2) Active USB Tethering (RNDIS / NCM)
        var tetherEndpoint = UsbTetherDiscovery.DiscoverEndpoint();
        if (tetherEndpoint != null)
        {
            Console.WriteLine($"Transport: USB Tethering RNDIS/NCM [{tetherEndpoint.Value.AdapterName}] ({tetherEndpoint.Value.LocalPcIp} -> {tetherEndpoint.Value.TabletGatewayIp})");
            Console.WriteLine($"Capturing monitor #{opts.MonitorIndex}: {captureBounds.Width}x{captureBounds.Height} -> {opts.Width}x{opts.Height} @ {opts.Fps} FPS ({bitrateMbps:F1} Mbps)");
            onStreamingStarted?.Invoke($"Streaming Tether ({tetherEndpoint.Value.TabletGatewayIp})");
            await RunTcpSessionAsync(tetherEndpoint.Value.TabletGatewayIp, tetherEndpoint.Value.LocalPcIp, isTetherMode: true, captureBounds, opts, ct);
            return SessionOutcome.Completed;
        }

        // 3) Authorized ADB (never hijack ADB when adb.exe owns the interface!)
        var autoAdb = AdbBridge.FindAdbExecutable();
        var autoSerials = autoAdb != null ? AdbBridge.ListConnectedDeviceSerials(autoAdb) : new List<string>();
        if (autoAdb != null && autoSerials.Count > 0)
        {
            var serial = !string.IsNullOrWhiteSpace(opts.SerialArg) ? opts.SerialArg : autoSerials[0];
            await RunAdbSessionAsync(autoAdb, serial, captureBounds, opts, onStreamingStarted, ct);
            return SessionOutcome.Completed;
        }

        // 4) Non-AOA Android WinUSB switch (51/52/53) when neither tether nor ADB is present
        using (var switchedAoa = AoaUsbDevice.TrySwitchAndOpenAoa(silentNotFound ? null : log, ct))
        {
            if (switchedAoa != null)
            {
                Console.WriteLine($"Transport: AOA 2.0 WinUSB ({switchedAoa.DevicePath})");
                Console.WriteLine($"Capturing monitor #{opts.MonitorIndex}: {captureBounds.Width}x{captureBounds.Height} -> {opts.Width}x{opts.Height} @ {opts.Fps} FPS ({bitrateMbps:F1} Mbps)");
                onStreamingStarted?.Invoke($"Streaming AOA ({opts.Width}x{opts.Height})");
                await RunAoaSessionAsync(switchedAoa, captureBounds, opts, ct);
                return SessionOutcome.Completed;
            }
        }

        if (!silentNotFound)
        {
            Console.Error.WriteLine("ERROR: No AOA WinUSB device, USB Tethering interface, or authorized ADB device was found.");
            Console.Error.WriteLine("Options: Enable USB Tethering on tablet, run with tray watching AOA WinUSB, or enable USB Debugging.");
        }
        return SessionOutcome.NoDeviceFound;
    }

    private static async Task RunAdbSessionAsync(
        string adbPath,
        string serial,
        Rectangle captureBounds,
        SenderOptions opts,
        Action<string>? onStreamingStarted,
        CancellationToken ct)
    {
        Console.WriteLine($"Transport: ADB USB Tunnel -> {serial} (adb: {adbPath})");
        Console.WriteLine($"Capturing monitor #{opts.MonitorIndex}: {captureBounds.Width}x{captureBounds.Height} -> {opts.Width}x{opts.Height} @ {opts.Fps} FPS ({opts.BitrateBps / 1_000_000.0:F1} Mbps)");
        AdbBridge.SetupUsbTunnels(adbPath, serial, RtspPort, MediaPort, UibcPort);
        Console.WriteLine($"ADB USB tunnels active: forward tcp:{RtspPort}, forward tcp:{MediaPort}, reverse tcp:{UibcPort}");
        onStreamingStarted?.Invoke($"Streaming ADB ({serial})");

        try
        {
            await RunTcpSessionAsync(IPAddress.Loopback, IPAddress.Loopback, isTetherMode: false, captureBounds, opts, ct);
        }
        finally
        {
            AdbBridge.RemoveUsbTunnels(adbPath, serial, RtspPort, MediaPort, UibcPort);
        }
    }

    private static async Task RunTcpSessionAsync(
        IPAddress targetTabletIp,
        IPAddress localPcIp,
        bool isTetherMode,
        Rectangle captureBounds,
        SenderOptions opts,
        CancellationToken ct)
    {
        using var uibcServer = new UibcInputServer(UibcPort, captureBounds, localPcIp, targetTabletIp);
        uibcServer.Start();
        Console.WriteLine($"UIBC listener scoped to {localPcIp}:{UibcPort} (allowing peer {targetTabletIp})");

        using var rtspClient = new TcpClient { NoDelay = true };
        Console.WriteLine($"Connecting RTSP over USB to {targetTabletIp}:{RtspPort}...");
        await rtspClient.ConnectAsync(targetTabletIp, RtspPort, ct);
        var rtspStream = rtspClient.GetStream();
        TcpClient? mediaClient = null;
        NetworkStream? mediaStream = null;
        var tmpBuf = new byte[4096];

        try
        {
            await RunMiracastSessionCoreAsync(
                localRtspIp: localPcIp.ToString(),
                captureBounds: captureBounds,
                width: opts.Width,
                height: opts.Height,
                fps: opts.Fps,
                bitrateBps: opts.BitrateBps,
                uibcServer: uibcServer,
                transportLabel: isTetherMode ? "Tether" : "ADB",
                sendRtsp: async (msg, token) =>
                {
                    var bytes = Encoding.UTF8.GetBytes(msg);
                    await rtspStream.WriteAsync(bytes, token);
                    await rtspStream.FlushAsync(token);
                },
                readRtspChunk: async token =>
                {
                    var n = await rtspStream.ReadAsync(tmpBuf, token);
                    return n > 0 ? Encoding.UTF8.GetString(tmpBuf, 0, n) : null;
                },
                prepareMediaAfterM7: async token =>
                {
                    await Task.Delay(250, token);
                    mediaClient = new TcpClient { NoDelay = true, SendBufferSize = 2 * 1024 * 1024 };
                    for (var attempt = 1; attempt <= 5; attempt++)
                    {
                        try
                        {
                            await mediaClient.ConnectAsync(targetTabletIp, MediaPort, token);
                            break;
                        }
                        catch (SocketException) when (attempt < 5)
                        {
                            await Task.Delay(200, token);
                        }
                    }
                    mediaStream = mediaClient.GetStream();
                },
                sendTsBytes: async (tsBytes, token) =>
                {
                    if (mediaStream == null) throw new IOException("Media stream not initialized");
                    var framed = MpegTsMuxer.FrameForUsbTcp(tsBytes);
                    await mediaStream.WriteAsync(framed, token);
                    return framed.Length;
                },
                afterHandshakeSecondCheck: () =>
                {
                    if (isTetherMode && !uibcServer.HasConnectedClient)
                    {
                        Console.WriteLine($"[WARN] Touch UIBC did not connect back to {localPcIp}:{UibcPort}. If Windows set the USB RNDIS adapter to Public, allow inbound TCP/{UibcPort} or switch it to Private.");
                    }
                },
                afterTeardown: null,
                ct: ct);
        }
        finally
        {
            try { mediaClient?.Dispose(); } catch { }
        }
    }

    private static async Task RunAoaSessionAsync(
        AoaUsbDevice aoa,
        Rectangle captureBounds,
        SenderOptions opts,
        CancellationToken ct)
    {
        // Loopback UIBC injector only (no TCP :50000 socket bound in AOA mode!)
        using var uibcInjector = new UibcInputServer(UibcPort, captureBounds);
        var rtspIncoming = Channel.CreateBounded<string>(new BoundedChannelOptions(64)
        {
            SingleWriter = true,
            SingleReader = true,
            FullMode = BoundedChannelFullMode.Wait
        });

        using var sessionCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        using var readerCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        var usbReaderTask = Task.Run(async () =>
        {
            try
            {
                while (!readerCts.IsCancellationRequested)
                {
                    var frame = await AoaMultiplexer.ReadFrameAsync(aoa.ReadBufferedAsync, readerCts.Token);
                    if (frame == null) break;

                    switch (frame.Value.Channel)
                    {
                        case AoaMultiplexer.ChannelRtsp:
                            var text = Encoding.UTF8.GetString(frame.Value.Payload);
                            if (text.StartsWith("TEARDOWN ", StringComparison.OrdinalIgnoreCase))
                            {
                                Console.WriteLine("[AOA] Peer sent RTSP TEARDOWN — stopping stream...");
                                sessionCts.Cancel();
                            }
                            await rtspIncoming.Writer.WriteAsync(text, readerCts.Token);
                            break;
                        case AoaMultiplexer.ChannelUibc:
                            uibcInjector.InjectFullPacket(frame.Value.Payload);
                            break;
                        case AoaMultiplexer.ChannelControl:
                            var ctrl = Encoding.UTF8.GetString(frame.Value.Payload).Trim();
                            Console.WriteLine($"[AOA CTRL] {ctrl}");
                            if (ctrl.Equals("TEARDOWN", StringComparison.OrdinalIgnoreCase) ||
                                ctrl.Equals("RESET", StringComparison.OrdinalIgnoreCase))
                            {
                                sessionCts.Cancel();
                            }
                            break;
                    }
                }
            }
            catch (OperationCanceledException) { }
            catch (Exception ex)
            {
                Console.Error.WriteLine($"[AOA] Reader loop exited: {ex.Message}");
            }
            finally
            {
                sessionCts.Cancel();
                rtspIncoming.Writer.TryComplete();
            }
        }, CancellationToken.None);

        try
        {
            await RunMiracastSessionCoreAsync(
                localRtspIp: "127.0.0.1",
                captureBounds: captureBounds,
                width: opts.Width,
                height: opts.Height,
                fps: opts.Fps,
                bitrateBps: opts.BitrateBps,
                uibcServer: uibcInjector,
                transportLabel: "AOA",
                sendRtsp: async (msg, token) =>
                {
                    var bytes = Encoding.UTF8.GetBytes(msg);
                    await aoa.WriteFrameAsync(AoaMultiplexer.ChannelRtsp, bytes, token);
                },
                readRtspChunk: async token =>
                {
                    try
                    {
                        return await rtspIncoming.Reader.ReadAsync(token);
                    }
                    catch (ChannelClosedException)
                    {
                        return null;
                    }
                },
                prepareMediaAfterM7: async token =>
                {
                    // Yield cleanly so Android RtspServer completes onStreamStarted / tsDemuxer.reset() before CH_MEDIA
                    await Task.Delay(200, token);
                },
                sendTsBytes: async (tsBytes, token) =>
                {
                    if (tsBytes.Length > AoaMultiplexer.MaxMediaBytes)
                    {
                        Console.WriteLine($"[WARN] Skipping oversized AOA TS frame ({tsBytes.Length} bytes)");
                        return 0;
                    }
                    await aoa.WriteFrameAsync(AoaMultiplexer.ChannelMedia, tsBytes, token);
                    return tsBytes.Length;
                },
                afterHandshakeSecondCheck: null,
                afterTeardown: async () =>
                {
                    try
                    {
                        await aoa.WriteFrameAsync(AoaMultiplexer.ChannelControl, "TEARDOWN"u8, CancellationToken.None);
                    }
                    catch { }
                },
                ct: sessionCts.Token);
        }
        finally
        {
            uibcInjector.ReleaseLeftButton();
            readerCts.Cancel();
            try { await usbReaderTask; } catch { }
        }
    }

    private static async Task RunMiracastSessionCoreAsync(
        string localRtspIp,
        Rectangle captureBounds,
        int width,
        int height,
        int fps,
        int bitrateBps,
        UibcInputServer uibcServer,
        string transportLabel,
        Func<string, CancellationToken, Task> sendRtsp,
        Func<CancellationToken, Task<string?>> readRtspChunk,
        Func<CancellationToken, Task> prepareMediaAfterM7,
        Func<byte[], CancellationToken, Task<int>> sendTsBytes,
        Action? afterHandshakeSecondCheck,
        Func<Task>? afterTeardown,
        CancellationToken ct)
    {
        var rxBuf = new StringBuilder();
        var cseq = 1;

        // M1 OPTIONS
        await sendRtsp($"OPTIONS * RTSP/1.0\r\nCSeq: {cseq++}\r\nRequire: org.wfa.wfd1.0\r\n\r\n", ct);
        var m2 = await ReadRtspMessageMatchingAsync(readRtspChunk, rxBuf, m => m.StartsWith("OPTIONS * RTSP/1.0", StringComparison.Ordinal), "M2 OPTIONS", ct);
        var m2Cseq = ExtractCSeq(m2);

        // M2 200 OK
        await sendRtsp(
            $"RTSP/1.0 200 OK\r\nCSeq: {m2Cseq}\r\nPublic: org.wfa.wfd1.0, SETUP, PLAY, TEARDOWN, GET_PARAMETER, SET_PARAMETER\r\n\r\n", ct);

        // M3 GET_PARAMETER
        const string m3Body = "wfd_video_formats\r\nwfd_audio_codecs\r\nwfd_client_rtp_ports\r\nwfd_uibc_capability\r\n";
        var m3Cseq = cseq++;
        await sendRtsp(
            $"GET_PARAMETER rtsp://{localRtspIp}/wfd1.0 RTSP/1.0\r\nCSeq: {m3Cseq}\r\nContent-Type: text/parameters\r\nContent-Length: {m3Body.Length}\r\n\r\n{m3Body}", ct);
        var m3Resp = await ReadRtspMessageMatchingAsync(readRtspChunk, rxBuf, m => m.Contains("wfd_client_rtp_ports", StringComparison.Ordinal), "M3 Response", ct);
        Console.WriteLine($"[{transportLabel}] M3 capabilities exchanged with Android Sink.");
        if (!m3Resp.Contains("RTP/AVP/TCP", StringComparison.OrdinalIgnoreCase))
        {
            Console.WriteLine($"[WARN] Tablet advertised UDP transport instead of TCP — switch SecondScreen to 'Wired USB' mode!");
        }

        // M4 SET_PARAMETER (enable UIBC over USB channel)
        var m4Body =
            $"wfd_presentation_URL: rtsp://{localRtspIp}/wfd1.0/streamid=0 none\r\n" +
            $"wfd_client_rtp_ports: RTP/AVP/TCP;unicast {MediaPort} 0 mode=play\r\n" +
            $"wfd_uibc_capability: input_category_list=HIDC;generic_cap_list=none;hidc_cap_list=Keyboard/USB, Mouse/USB, MultiTouch/USB;port={UibcPort}\r\n" +
            $"wfd_uibc_setting: enable\r\n";
        var m4Cseq = cseq++;
        await sendRtsp(
            $"SET_PARAMETER rtsp://{localRtspIp}/wfd1.0 RTSP/1.0\r\nCSeq: {m4Cseq}\r\nContent-Type: text/parameters\r\nContent-Length: {m4Body.Length}\r\n\r\n{m4Body}", ct);
        await ReadRtspMessageMatchingAsync(readRtspChunk, rxBuf, m => m.Contains($"CSeq: {m4Cseq}", StringComparison.Ordinal), "M4 200 OK", ct);

        // M5 Trigger SETUP
        const string m5Body = "wfd_trigger_method: SETUP\r\n";
        var m5Cseq = cseq++;
        await sendRtsp(
            $"SET_PARAMETER rtsp://{localRtspIp}/wfd1.0 RTSP/1.0\r\nCSeq: {m5Cseq}\r\nContent-Type: text/parameters\r\nContent-Length: {m5Body.Length}\r\n\r\n{m5Body}", ct);
        var m6Req = await ReadRtspMessageMatchingAsync(readRtspChunk, rxBuf, m => m.StartsWith("SETUP ", StringComparison.Ordinal), "M6 SETUP", ct);
        var m6Cseq = ExtractCSeq(m6Req);

        // M6 200 OK
        await sendRtsp(
            $"RTSP/1.0 200 OK\r\nCSeq: {m6Cseq}\r\nSession: 88776655\r\nTransport: RTP/AVP/TCP;unicast;client_port={MediaPort};server_port={MediaPort}\r\n\r\n", ct);
        var m7Req = await ReadRtspMessageMatchingAsync(readRtspChunk, rxBuf, m => m.StartsWith("PLAY ", StringComparison.Ordinal), "M7 PLAY", ct);
        var m7Cseq = ExtractCSeq(m7Req);

        // M7 200 OK
        await sendRtsp(
            $"RTSP/1.0 200 OK\r\nCSeq: {m7Cseq}\r\nSession: 88776655\r\nRange: npt=now-\r\n\r\n", ct);
        Console.WriteLine($"[{transportLabel}] RTSP handshake complete (M1-M7)! Starting H.264 encoder...");

        await prepareMediaAfterM7(ct);

        using var encoder = new MfH264Encoder(width, height, fps, bitrateBps);
        var muxer = new MpegTsMuxer();
        using var streamStopCts = CancellationTokenSource.CreateLinkedTokenSource(ct);

        var rtspPump = Task.Run(async () =>
        {
            var incoming = new StringBuilder(rxBuf.ToString());
            while (!streamStopCts.IsCancellationRequested)
            {
                var chunk = await readRtspChunk(streamStopCts.Token);
                if (chunk == null) break;
                incoming.Append(chunk);
                if (incoming.Length > 128 * 1024)
                {
                    incoming.Clear();
                    continue;
                }
                while (TryPopRtspMessage(incoming, out var msg))
                {
                    if (msg.Contains("wfd_idr_request", StringComparison.OrdinalIgnoreCase))
                    {
                        encoder.RequestKeyFrame();
                    }
                    if (msg.StartsWith("TEARDOWN ", StringComparison.OrdinalIgnoreCase))
                    {
                        streamStopCts.Cancel();
                        break;
                    }
                    if (msg.StartsWith("GET_PARAMETER ", StringComparison.OrdinalIgnoreCase) ||
                        msg.StartsWith("SET_PARAMETER ", StringComparison.OrdinalIgnoreCase))
                    {
                        var reqCseq = ExtractCSeq(msg);
                        await sendRtsp(
                            $"RTSP/1.0 200 OK\r\nCSeq: {reqCseq}\r\nSession: 88776655\r\n\r\n", streamStopCts.Token);
                    }
                }
            }
        }, streamStopCts.Token);

        var sw = Stopwatch.StartNew();
        var frameIntervalMs = 1000.0 / fps;
        long frameCounter = 0;
        long bytesSent = 0;
        var lastReportSec = 0L;
        var checkedAfter3s = false;

        try
        {
            while (!streamStopCts.IsCancellationRequested)
            {
                var frameStart = sw.Elapsed.TotalMilliseconds;
                var nal = encoder.CaptureAndEncode(captureBounds);
                if (nal != null && nal.Length > 0)
                {
                    var includePsi = (frameCounter % Math.Max(15, fps / 2)) == 0;
                    var pts90k = (long)(sw.Elapsed.TotalSeconds * 90000.0);
                    var ts = muxer.MuxVideoFrame(nal, pts90k, includePsi);
                    var sent = await sendTsBytes(ts, streamStopCts.Token);
                    bytesSent += sent;
                    frameCounter++;
                }

                var elapsedSec = (long)sw.Elapsed.TotalSeconds;
                if (!checkedAfter3s && elapsedSec >= 3)
                {
                    checkedAfter3s = true;
                    afterHandshakeSecondCheck?.Invoke();
                }
                if (elapsedSec > lastReportSec)
                {
                    lastReportSec = elapsedSec;
                    var mbSent = bytesSent / (1024.0 * 1024.0);
                    Console.WriteLine($"[{transportLabel}] {frameCounter} frames | {mbSent:F2} MB sent | UIBC events: {uibcServer.EventsInjected}");
                }

                var spent = sw.Elapsed.TotalMilliseconds - frameStart;
                var waitMs = (int)Math.Floor(frameIntervalMs - spent);
                if (waitMs > 1)
                {
                    await Task.Delay(waitMs, streamStopCts.Token);
                }
            }
        }
        catch (OperationCanceledException)
        {
            // Expected on disconnect/timeout; proceed to clean TEARDOWN
        }

        streamStopCts.Cancel();
        try
        {
            await sendRtsp($"TEARDOWN rtsp://{localRtspIp}/wfd1.0 RTSP/1.0\r\nCSeq: {cseq++}\r\nSession: 88776655\r\n\r\n", CancellationToken.None);
            if (afterTeardown != null)
            {
                await afterTeardown();
            }
            await Task.Delay(120, CancellationToken.None);
        }
        catch { }
        try { await rtspPump; } catch { }
        Console.WriteLine($"[{transportLabel}] Wired USB session stopped cleanly.");
    }

    private static async Task<string> ReadRtspMessageMatchingAsync(
        Func<CancellationToken, Task<string?>> readChunk,
        StringBuilder rx,
        Func<string, bool> predicate,
        string stage,
        CancellationToken ct)
    {
        var deadline = DateTime.UtcNow.AddSeconds(5);
        while (DateTime.UtcNow < deadline)
        {
            while (TryPopRtspMessage(rx, out var msg))
            {
                if (predicate(msg))
                {
                    return msg;
                }
            }
            using var sliceCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            sliceCts.CancelAfter(TimeSpan.FromSeconds(5));
            var chunk = await readChunk(sliceCts.Token);
            if (chunk == null) break;
            rx.Append(chunk);
        }
        throw new InvalidOperationException($"Timed out waiting for {stage} from Android Sink.");
    }

    private static bool TryPopRtspMessage(StringBuilder incoming, out string message)
    {
        message = string.Empty;
        var text = incoming.ToString();
        var hdrEnd = text.IndexOf("\r\n\r\n", StringComparison.Ordinal);
        if (hdrEnd < 0) return false;

        var headerSection = text[..hdrEnd];
        var contentLength = ExtractContentLength(headerSection);
        var bodyStart = hdrEnd + 4;
        if (contentLength == 0)
        {
            message = text[..bodyStart];
            incoming.Remove(0, bodyStart);
            return true;
        }

        var remainingText = text[bodyStart..];
        if (Encoding.UTF8.GetByteCount(remainingText) < contentLength)
        {
            return false;
        }

        var consumedChars = 0;
        var byteTotal = 0;
        while (consumedChars < remainingText.Length && byteTotal < contentLength)
        {
            var charBytes = Encoding.UTF8.GetByteCount(remainingText.AsSpan(consumedChars, 1));
            if (byteTotal + charBytes > contentLength) break;
            byteTotal += charBytes;
            consumedChars++;
        }

        message = text[..(bodyStart + consumedChars)];
        incoming.Remove(0, bodyStart + consumedChars);
        return true;
    }

    private static int ExtractContentLength(string headers)
    {
        var m = Regex.Match(headers, @"Content-Length:\s*(\d+)", RegexOptions.IgnoreCase);
        if (!m.Success || !int.TryParse(m.Groups[1].Value, out var len)) return 0;
        return Math.Clamp(len, 0, 65536);
    }

    private static string ExtractCSeq(string rtsp)
    {
        var m = Regex.Match(rtsp, @"CSeq:\s*(\d+)", RegexOptions.IgnoreCase);
        return m.Success ? m.Groups[1].Value : "1";
    }

    private static bool HasFlag(string[] args, string flag) =>
        args.Any(a => a.Equals(flag, StringComparison.OrdinalIgnoreCase));

    private static int ParseIntArg(string[] args, string name, int fallback)
    {
        for (var i = 0; i < args.Length - 1; i++)
        {
            if (args[i].Equals(name, StringComparison.OrdinalIgnoreCase) && int.TryParse(args[i + 1], out var v))
                return v;
        }
        return fallback;
    }

    private static string? ParseStringArg(string[] args, string name)
    {
        for (var i = 0; i < args.Length - 1; i++)
        {
            if (args[i].Equals(name, StringComparison.OrdinalIgnoreCase))
                return args[i + 1];
        }
        return null;
    }
}
