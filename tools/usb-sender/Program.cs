using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;

namespace SecondScreenUsbSender;

/// <summary>
/// SecondScreen Wired USB Companion Sender for Windows 10/11.
///
/// Supports two zero-Wi-Fi USB transports:
/// 1. USB Tethering (RNDIS/CDC-NCM) — Zero ADB / Zero USB Debugging required.
/// 2. ADB USB Tunneling (`adb forward` + `adb reverse`) over 127.0.0.1.
/// </summary>
internal static class Program
{
    private const int RtspPort = 7236;
    private const int MediaPort = 19001;
    private const int UibcPort = 50000;

    static async Task<int> Main(string[] args)
    {
        Console.WriteLine("=== SecondScreen Wired USB Sender (Windows -> Android) ===");

        var fps = ParseIntArg(args, "--fps", 60);
        var rawBitrate = ParseIntArg(args, "--bitrate", 16);
        var bitrateBps = rawBitrate > 200 ? rawBitrate : rawBitrate * 1_000_000;
        var bitrateMbps = bitrateBps / 1_000_000.0;
        var monitorIdx = ParseIntArg(args, "--monitor", 0);
        var requestedWidth = ParseIntArg(args, "--width", 1920);
        var requestedHeight = ParseIntArg(args, "--height", 1080);
        var serialArg = ParseStringArg(args, "--serial");
        var modeArg = (ParseStringArg(args, "--mode") ?? "auto").Trim().ToLowerInvariant();
        var hostArg = ParseStringArg(args, "--host");
        var probeSeconds = ParseIntArg(args, "--seconds", 0);

        if (modeArg is not ("auto" or "adb" or "tether"))
        {
            Console.Error.WriteLine($"ERROR: Unknown --mode '{modeArg}'. Expected auto, adb, or tether.");
            return 1;
        }

        string? adbPath = null;
        string? serial = null;
        bool useAdb = false;
        IPAddress targetTabletIp = IPAddress.Loopback;
        IPAddress localPcIp = IPAddress.Loopback;

        if (!string.IsNullOrWhiteSpace(hostArg))
        {
            if (modeArg == "adb")
            {
                Console.Error.WriteLine("ERROR: --host cannot be combined with --mode adb.");
                return 1;
            }
            if (!IPAddress.TryParse(hostArg, out var parsedHost))
            {
                Console.Error.WriteLine($"ERROR: Invalid --host IPv4 address '{hostArg}'.");
                return 1;
            }
            if (parsedHost.IsIPv4MappedToIPv6)
            {
                parsedHost = parsedHost.MapToIPv4();
            }
            if (parsedHost.AddressFamily != AddressFamily.InterNetwork)
            {
                Console.Error.WriteLine($"ERROR: --host must be an IPv4 address (got '{hostArg}').");
                return 1;
            }
            targetTabletIp = parsedHost;
            var resolvedLocal = UsbTetherDiscovery.ResolveLocalIpForTarget(targetTabletIp);
            if (resolvedLocal == null)
            {
                Console.Error.WriteLine($"ERROR: Cannot determine local Windows interface IP to reach {targetTabletIp}.");
                return 1;
            }
            localPcIp = resolvedLocal;
            Console.WriteLine($"Transport: USB Tethering / Direct ({localPcIp} -> {targetTabletIp})");
        }
        else if (modeArg == "tether")
        {
            var endpoint = UsbTetherDiscovery.DiscoverEndpoint();
            if (endpoint == null)
            {
                Console.Error.WriteLine("ERROR: No active USB Tethering (RNDIS / CDC-NCM) adapter found.");
                Console.Error.WriteLine("Plug USB-C cable, enable Settings -> USB tethering on tablet, or pass --host <tablet-ip>.");
                return 1;
            }
            targetTabletIp = endpoint.Value.TabletGatewayIp;
            localPcIp = endpoint.Value.LocalPcIp;
            Console.WriteLine($"Transport: USB Tethering RNDIS/NCM [{endpoint.Value.AdapterName}] ({localPcIp} -> {targetTabletIp})");
        }
        else
        {
            adbPath = AdbBridge.FindAdbExecutable();
            var serials = adbPath != null ? AdbBridge.ListConnectedDeviceSerials(adbPath) : new List<string>();
            if (adbPath != null && serials.Count > 0)
            {
                useAdb = true;
                serial = !string.IsNullOrWhiteSpace(serialArg) ? serialArg : serials[0];
                Console.WriteLine($"Transport: ADB USB Tunnel -> {serial} (adb: {adbPath})");
            }
            else if (modeArg == "adb")
            {
                Console.Error.WriteLine(adbPath == null
                    ? "ERROR: adb.exe not found in PATH or %LOCALAPPDATA%\\Android\\Sdk\\platform-tools."
                    : "ERROR: No authorized Android device connected over USB. Enable USB Debugging or use --mode tether.");
                return 1;
            }
            else
            {
                var endpoint = UsbTetherDiscovery.DiscoverEndpoint();
                if (endpoint == null)
                {
                    Console.Error.WriteLine("ERROR: Neither an authorized ADB device nor an active USB Tethering (RNDIS/NCM) interface was found.");
                    Console.Error.WriteLine("Either enable USB Tethering on tablet (no USB Debugging needed) or enable USB Debugging.");
                    return 1;
                }
                targetTabletIp = endpoint.Value.TabletGatewayIp;
                localPcIp = endpoint.Value.LocalPcIp;
                Console.WriteLine($"Transport: USB Tethering RNDIS/NCM [{endpoint.Value.AdapterName}] ({localPcIp} -> {targetTabletIp})");
            }
        }

        var screens = Screen.AllScreens;
        var targetScreen = screens[Math.Clamp(monitorIdx, 0, screens.Length - 1)];
        Console.WriteLine($"Capturing monitor #{monitorIdx}: {targetScreen.Bounds.Width}x{targetScreen.Bounds.Height} -> encoding {requestedWidth}x{requestedHeight} @ {fps} FPS ({bitrateMbps:F1} Mbps)");

        if (useAdb && adbPath != null && serial != null)
        {
            AdbBridge.SetupUsbTunnels(adbPath, serial, RtspPort, MediaPort, UibcPort);
            Console.WriteLine($"ADB USB tunnels active: forward tcp:{RtspPort}, forward tcp:{MediaPort}, reverse tcp:{UibcPort}");
        }

        using var cts = new CancellationTokenSource();
        Console.CancelKeyPress += (_, e) => { e.Cancel = true; cts.Cancel(); };
        if (probeSeconds > 0) cts.CancelAfter(TimeSpan.FromSeconds(probeSeconds));

        using var uibcServer = new UibcInputServer(UibcPort, targetScreen.Bounds, localPcIp, targetTabletIp);
        uibcServer.Start();
        Console.WriteLine($"UIBC listener scoped to {localPcIp}:{UibcPort} (allowing peer {targetTabletIp})");

        try
        {
            await RunUsbSessionAsync(
                targetTabletIp.ToString(),
                localPcIp.ToString(),
                !useAdb,
                targetScreen.Bounds,
                requestedWidth,
                requestedHeight,
                fps,
                bitrateBps,
                uibcServer,
                cts.Token);
        }
        catch (OperationCanceledException)
        {
            Console.WriteLine("Wired USB session stopped cleanly.");
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"Session error: {ex.GetType().Name}: {ex.Message}");
            return 2;
        }
        finally
        {
            if (useAdb && adbPath != null && serial != null)
            {
                AdbBridge.RemoveUsbTunnels(adbPath, serial, RtspPort, MediaPort, UibcPort);
            }
        }

        return 0;
    }

    private static async Task RunUsbSessionAsync(
        string targetIp,
        string localPcIp,
        bool isTetherMode,
        System.Drawing.Rectangle captureBounds,
        int width,
        int height,
        int fps,
        int bitrateBps,
        UibcInputServer uibcServer,
        CancellationToken ct)
    {
        using var rtspClient = new TcpClient { NoDelay = true };
        Console.WriteLine($"Connecting RTSP over USB to {targetIp}:{RtspPort}...");
        await rtspClient.ConnectAsync(targetIp, RtspPort, ct);
        var rtspStream = rtspClient.GetStream();
        var rxBuf = new StringBuilder();
        var cseq = 1;

        // M1 OPTIONS
        await SendRtspAsync(rtspStream, $"OPTIONS * RTSP/1.0\r\nCSeq: {cseq++}\r\nRequire: org.wfa.wfd1.0\r\n\r\n", ct);
        var m2 = await ReadUntilAsync(rtspStream, rxBuf, "OPTIONS * RTSP/1.0", ct);
        var m2Cseq = ExtractCSeq(SliceAfterOrThrow(m2, "OPTIONS * RTSP/1.0", "M2 OPTIONS"));
        rxBuf.Clear();

        // M2 200 OK
        await SendRtspAsync(rtspStream,
            $"RTSP/1.0 200 OK\r\nCSeq: {m2Cseq}\r\nPublic: org.wfa.wfd1.0, SETUP, PLAY, TEARDOWN, GET_PARAMETER, SET_PARAMETER\r\n\r\n", ct);

        // M3 GET_PARAMETER
        const string m3Body = "wfd_video_formats\r\nwfd_audio_codecs\r\nwfd_client_rtp_ports\r\nwfd_uibc_capability\r\n";
        await SendRtspAsync(rtspStream,
            $"GET_PARAMETER rtsp://{localPcIp}/wfd1.0 RTSP/1.0\r\nCSeq: {cseq++}\r\nContent-Type: text/parameters\r\nContent-Length: {m3Body.Length}\r\n\r\n{m3Body}", ct);
        var m3Resp = await ReadUntilAsync(rtspStream, rxBuf, "wfd_client_rtp_ports", ct);
        rxBuf.Clear();
        Console.WriteLine("M3 capabilities exchanged with Android Sink.");
        if (!m3Resp.Contains("RTP/AVP/TCP", StringComparison.OrdinalIgnoreCase))
        {
            Console.WriteLine("[WARN] Tablet advertised UDP transport instead of TCP :19001 — switch SecondScreen to 'Wired USB' mode!");
        }

        // M4 SET_PARAMETER (enable UIBC over USB channel)
        var m4Body =
            $"wfd_presentation_URL: rtsp://{localPcIp}/wfd1.0/streamid=0 none\r\n" +
            $"wfd_client_rtp_ports: RTP/AVP/TCP;unicast {MediaPort} 0 mode=play\r\n" +
            $"wfd_uibc_capability: input_category_list=HIDC;generic_cap_list=none;hidc_cap_list=Keyboard/USB, Mouse/USB, MultiTouch/USB;port={UibcPort}\r\n" +
            $"wfd_uibc_setting: enable\r\n";
        var m4Cseq = cseq++;
        await SendRtspAsync(rtspStream,
            $"SET_PARAMETER rtsp://{localPcIp}/wfd1.0 RTSP/1.0\r\nCSeq: {m4Cseq}\r\nContent-Type: text/parameters\r\nContent-Length: {m4Body.Length}\r\n\r\n{m4Body}", ct);
        await ReadUntilAsync(rtspStream, rxBuf, $"CSeq: {m4Cseq}", ct);
        rxBuf.Clear();

        // M5 Trigger SETUP
        const string m5Body = "wfd_trigger_method: SETUP\r\n";
        var m5Cseq = cseq++;
        await SendRtspAsync(rtspStream,
            $"SET_PARAMETER rtsp://{localPcIp}/wfd1.0 RTSP/1.0\r\nCSeq: {m5Cseq}\r\nContent-Type: text/parameters\r\nContent-Length: {m5Body.Length}\r\n\r\n{m5Body}", ct);
        await ReadUntilAsync(rtspStream, rxBuf, "Transport:", ct);
        await Task.Delay(50, ct);
        var m6Cseq = ExtractCSeq(SliceAfterOrThrow(rxBuf.ToString(), "SETUP ", "M6 SETUP"));
        rxBuf.Clear();

        // M6 200 OK
        await SendRtspAsync(rtspStream,
            $"RTSP/1.0 200 OK\r\nCSeq: {m6Cseq}\r\nSession: 88776655\r\nTransport: RTP/AVP/TCP;unicast;client_port={MediaPort};server_port={MediaPort}\r\n\r\n", ct);
        await ReadUntilAsync(rtspStream, rxBuf, "PLAY ", ct);
        await Task.Delay(50, ct);
        var m7Cseq = ExtractCSeq(SliceAfterOrThrow(rxBuf.ToString(), "PLAY ", "M7 PLAY"));
        rxBuf.Clear();

        // M7 200 OK -> Android switches to Wired USB streaming & listens on tcp:19001
        await SendRtspAsync(rtspStream,
            $"RTSP/1.0 200 OK\r\nCSeq: {m7Cseq}\r\nSession: 88776655\r\nRange: npt=now-\r\n\r\n", ct);
        Console.WriteLine("RTSP handshake complete (M1-M7)! Starting H.264 encoder & USB stream...");

        await Task.Delay(250, ct);
        using var mediaClient = new TcpClient { NoDelay = true, SendBufferSize = 2 * 1024 * 1024 };
        for (var attempt = 1; attempt <= 5; attempt++)
        {
            try
            {
                await mediaClient.ConnectAsync(targetIp, MediaPort, ct);
                break;
            }
            catch (SocketException) when (attempt < 5)
            {
                await Task.Delay(200, ct);
            }
        }
        var mediaStream = mediaClient.GetStream();

        using var encoder = new MfH264Encoder(width, height, fps, bitrateBps);
        var muxer = new MpegTsMuxer();

        // Background RTSP reader to handle Keep-Alive & wfd_idr_request
        var rtspPump = Task.Run(async () =>
        {
            var buf = new byte[4096];
            var incoming = new StringBuilder();
            while (!ct.IsCancellationRequested)
            {
                var n = await rtspStream.ReadAsync(buf, ct);
                if (n <= 0) break;
                incoming.Append(Encoding.UTF8.GetString(buf, 0, n));
                var text = incoming.ToString();
                if (text.Contains("\r\n\r\n", StringComparison.Ordinal))
                {
                    if (text.Contains("wfd_idr_request", StringComparison.OrdinalIgnoreCase))
                    {
                        encoder.RequestKeyFrame();
                    }
                    var reqCseq = ExtractCSeq(text);
                    if (text.Contains("GET_PARAMETER", StringComparison.Ordinal) ||
                        text.Contains("SET_PARAMETER", StringComparison.Ordinal))
                    {
                        await SendRtspAsync(rtspStream,
                            $"RTSP/1.0 200 OK\r\nCSeq: {reqCseq}\r\nSession: 88776655\r\n\r\n", ct);
                    }
                    incoming.Clear();
                }
            }
        }, ct);

        var sw = Stopwatch.StartNew();
        var frameIntervalMs = 1000.0 / fps;
        long frameCounter = 0;
        long bytesSent = 0;
        var lastReportSec = 0L;
        var checkedFirewall = false;

        try
        {
            while (!ct.IsCancellationRequested)
            {
                var frameStart = sw.Elapsed.TotalMilliseconds;
                var nal = encoder.CaptureAndEncode(captureBounds);
                if (nal != null && nal.Length > 0)
                {
                    var includePsi = (frameCounter % Math.Max(15, fps / 2)) == 0;
                    var pts90k = (long)(sw.Elapsed.TotalSeconds * 90000.0);
                    var ts = muxer.MuxVideoFrame(nal, pts90k, includePsi);
                    var framed = MpegTsMuxer.FrameForUsbTcp(ts);
                    await mediaStream.WriteAsync(framed, ct);
                    bytesSent += framed.Length;
                    frameCounter++;
                }

                var elapsedSec = (long)sw.Elapsed.TotalSeconds;
                if (!checkedFirewall && isTetherMode && elapsedSec >= 3)
                {
                    checkedFirewall = true;
                    if (!uibcServer.HasConnectedClient)
                    {
                        Console.WriteLine($"[WARN] Touch UIBC did not connect back to {localPcIp}:{UibcPort}. If Windows set the USB RNDIS adapter to Public, allow inbound TCP/{UibcPort} or switch it to Private.");
                    }
                }
                if (elapsedSec > lastReportSec)
                {
                    lastReportSec = elapsedSec;
                    var mbSent = bytesSent / (1024.0 * 1024.0);
                    Console.WriteLine($"[USB] {frameCounter} frames | {mbSent:F2} MB sent | UIBC events: {uibcServer.EventsInjected}");
                }

                var spent = sw.Elapsed.TotalMilliseconds - frameStart;
                var waitMs = (int)Math.Floor(frameIntervalMs - spent);
                if (waitMs > 1)
                {
                    await Task.Delay(waitMs, ct);
                }
            }
        }
        catch (OperationCanceledException)
        {
            // Expected on Ctrl+C or --seconds timer expiry; proceed to clean RTSP TEARDOWN
        }

        try
        {
            await SendRtspAsync(rtspStream, $"TEARDOWN rtsp://{localPcIp}/wfd1.0 RTSP/1.0\r\nCSeq: {cseq++}\r\nSession: 88776655\r\n\r\n", CancellationToken.None);
            await Task.Delay(120, CancellationToken.None);
        }
        catch { }
        try { await rtspPump; } catch { }
        Console.WriteLine("Wired USB session stopped cleanly.");
    }

    private static async Task SendRtspAsync(NetworkStream stream, string msg, CancellationToken ct)
    {
        var bytes = Encoding.UTF8.GetBytes(msg);
        await stream.WriteAsync(bytes, ct);
        await stream.FlushAsync(ct);
    }

    private static async Task<string> ReadUntilAsync(NetworkStream stream, StringBuilder rx, string marker, CancellationToken ct)
    {
        var tmp = new byte[4096];
        var deadline = DateTime.UtcNow.AddSeconds(5);
        while (!rx.ToString().Contains(marker, StringComparison.Ordinal) && DateTime.UtcNow < deadline)
        {
            var n = await stream.ReadAsync(tmp, ct);
            if (n <= 0) break;
            rx.Append(Encoding.UTF8.GetString(tmp, 0, n));
        }
        return rx.ToString();
    }

    private static string SliceAfterOrThrow(string rtsp, string marker, string stage)
    {
        var idx = rtsp.IndexOf(marker, StringComparison.Ordinal);
        if (idx < 0)
        {
            throw new InvalidOperationException($"Timed out waiting for {stage} marker '{marker}' from Android Sink.");
        }
        return rtsp[idx..];
    }

    private static string ExtractCSeq(string rtsp)
    {
        var m = Regex.Match(rtsp, @"CSeq:\s*(\d+)", RegexOptions.IgnoreCase);
        return m.Success ? m.Groups[1].Value : "1";
    }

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
