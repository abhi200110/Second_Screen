using System.Diagnostics;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;

namespace SecondScreenUsbSender;

/// <summary>
/// SecondScreen Wired USB Companion Sender for Windows 10/11.
///
/// Tunnels RTSP (tcp:7236), MPEG-TS Video (tcp:19001), and reverse UIBC Touch (tcp:50000)
/// over USB-C via Android Debug Bridge (ADB) with zero Wi-Fi dependency.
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
        var bitrateMbps = ParseIntArg(args, "--bitrate", 16);
        var monitorIdx = ParseIntArg(args, "--monitor", 0);
        var requestedWidth = ParseIntArg(args, "--width", 1920);
        var requestedHeight = ParseIntArg(args, "--height", 1080);
        var serialArg = ParseStringArg(args, "--serial");
        var probeSeconds = ParseIntArg(args, "--seconds", 0);

        var adbPath = AdbBridge.FindAdbExecutable();
        if (adbPath == null)
        {
            Console.Error.WriteLine("ERROR: adb.exe not found in PATH or %LOCALAPPDATA%\\Android\\Sdk\\platform-tools.");
            return 1;
        }

        var serials = AdbBridge.ListConnectedDeviceSerials(adbPath);
        if (serials.Count == 0)
        {
            Console.Error.WriteLine("ERROR: No authorized Android device connected over USB. Enable USB Debugging and connect cable.");
            return 1;
        }

        var serial = !string.IsNullOrWhiteSpace(serialArg) ? serialArg : serials[0];
        Console.WriteLine($"Using Android device: {serial} (adb: {adbPath})");

        var screens = Screen.AllScreens;
        var targetScreen = screens[Math.Clamp(monitorIdx, 0, screens.Length - 1)];
        Console.WriteLine($"Capturing monitor #{monitorIdx}: {targetScreen.Bounds.Width}x{targetScreen.Bounds.Height} -> encoding {requestedWidth}x{requestedHeight} @ {fps} FPS ({bitrateMbps} Mbps)");

        AdbBridge.SetupUsbTunnels(adbPath, serial, RtspPort, MediaPort, UibcPort);
        Console.WriteLine($"ADB USB tunnels active: forward tcp:{RtspPort}, forward tcp:{MediaPort}, reverse tcp:{UibcPort}");

        using var cts = new CancellationTokenSource();
        Console.CancelKeyPress += (_, e) => { e.Cancel = true; cts.Cancel(); };
        if (probeSeconds > 0) cts.CancelAfter(TimeSpan.FromSeconds(probeSeconds));

        using var uibcServer = new UibcInputServer(UibcPort, targetScreen.Bounds);
        uibcServer.Start();

        try
        {
            await RunUsbSessionAsync(targetScreen.Bounds, requestedWidth, requestedHeight, fps, bitrateMbps * 1_000_000, uibcServer, cts.Token);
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
            AdbBridge.RemoveUsbTunnels(adbPath, serial, RtspPort, MediaPort, UibcPort);
        }

        return 0;
    }

    private static async Task RunUsbSessionAsync(
        System.Drawing.Rectangle captureBounds,
        int width,
        int height,
        int fps,
        int bitrateBps,
        UibcInputServer uibcServer,
        CancellationToken ct)
    {
        using var rtspClient = new TcpClient { NoDelay = true };
        Console.WriteLine($"Connecting RTSP over USB to 127.0.0.1:{RtspPort}...");
        await rtspClient.ConnectAsync("127.0.0.1", RtspPort, ct);
        var rtspStream = rtspClient.GetStream();
        var rxBuf = new StringBuilder();
        var cseq = 1;

        // M1 OPTIONS
        await SendRtspAsync(rtspStream, $"OPTIONS * RTSP/1.0\r\nCSeq: {cseq++}\r\nRequire: org.wfa.wfd1.0\r\n\r\n", ct);
        var m2 = await ReadUntilAsync(rtspStream, rxBuf, "OPTIONS * RTSP/1.0", ct);
        var m2Cseq = ExtractCSeq(m2[m2.IndexOf("OPTIONS * RTSP/1.0", StringComparison.Ordinal)..]);
        rxBuf.Clear();

        // M2 200 OK
        await SendRtspAsync(rtspStream,
            $"RTSP/1.0 200 OK\r\nCSeq: {m2Cseq}\r\nPublic: org.wfa.wfd1.0, SETUP, PLAY, TEARDOWN, GET_PARAMETER, SET_PARAMETER\r\n\r\n", ct);

        // M3 GET_PARAMETER
        const string m3Body = "wfd_video_formats\r\nwfd_audio_codecs\r\nwfd_client_rtp_ports\r\nwfd_uibc_capability\r\n";
        await SendRtspAsync(rtspStream,
            $"GET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: {cseq++}\r\nContent-Type: text/parameters\r\nContent-Length: {m3Body.Length}\r\n\r\n{m3Body}", ct);
        var m3Resp = await ReadUntilAsync(rtspStream, rxBuf, "wfd_client_rtp_ports", ct);
        rxBuf.Clear();
        Console.WriteLine("M3 capabilities exchanged with Android Sink.");

        // M4 SET_PARAMETER (enable UIBC over reverse tcp:50000)
        var m4Body =
            $"wfd_presentation_URL: rtsp://127.0.0.1/wfd1.0/streamid=0 none\r\n" +
            $"wfd_client_rtp_ports: RTP/AVP/TCP;unicast {MediaPort} 0 mode=play\r\n" +
            $"wfd_uibc_capability: input_category_list=HIDC;generic_cap_list=none;hidc_cap_list=Keyboard/USB, Mouse/USB, MultiTouch/USB;port={UibcPort}\r\n" +
            $"wfd_uibc_setting: enable\r\n";
        var m4Cseq = cseq++;
        await SendRtspAsync(rtspStream,
            $"SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: {m4Cseq}\r\nContent-Type: text/parameters\r\nContent-Length: {m4Body.Length}\r\n\r\n{m4Body}", ct);
        await ReadUntilAsync(rtspStream, rxBuf, $"CSeq: {m4Cseq}", ct);
        rxBuf.Clear();

        // M5 Trigger SETUP
        const string m5Body = "wfd_trigger_method: SETUP\r\n";
        var m5Cseq = cseq++;
        await SendRtspAsync(rtspStream,
            $"SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: {m5Cseq}\r\nContent-Type: text/parameters\r\nContent-Length: {m5Body.Length}\r\n\r\n{m5Body}", ct);
        await ReadUntilAsync(rtspStream, rxBuf, "Transport:", ct);
        await Task.Delay(50, ct);
        var m6Idx = rxBuf.ToString().IndexOf("SETUP ", StringComparison.Ordinal);
        var m6Cseq = ExtractCSeq(rxBuf.ToString()[m6Idx..]);
        rxBuf.Clear();

        // M6 200 OK
        await SendRtspAsync(rtspStream,
            $"RTSP/1.0 200 OK\r\nCSeq: {m6Cseq}\r\nSession: 88776655\r\nTransport: RTP/AVP/TCP;unicast;client_port={MediaPort};server_port={MediaPort}\r\n\r\n", ct);
        await ReadUntilAsync(rtspStream, rxBuf, "PLAY ", ct);
        await Task.Delay(50, ct);
        var m7Idx = rxBuf.ToString().IndexOf("PLAY ", StringComparison.Ordinal);
        var m7Cseq = ExtractCSeq(rxBuf.ToString()[m7Idx..]);
        rxBuf.Clear();

        // M7 200 OK -> Android switches to Wired USB streaming & listens on tcp:19001
        await SendRtspAsync(rtspStream,
            $"RTSP/1.0 200 OK\r\nCSeq: {m7Cseq}\r\nSession: 88776655\r\nRange: npt=now-\r\n\r\n", ct);
        Console.WriteLine("RTSP handshake complete (M1-M7)! Starting H.264 encoder & USB stream...");

        await Task.Delay(350, ct);
        using var mediaClient = new TcpClient { NoDelay = true, SendBufferSize = 2 * 1024 * 1024 };
        await mediaClient.ConnectAsync("127.0.0.1", MediaPort, ct);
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

        try { await SendRtspAsync(rtspStream, $"TEARDOWN rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: {cseq}\r\nSession: 88776655\r\n\r\n", CancellationToken.None); } catch { }
        await rtspPump;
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
