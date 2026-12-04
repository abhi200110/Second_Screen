using System.Drawing;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;

namespace SecondScreenUsbSender;

/// <summary>
/// Receives WFD UIBC HIDC & Generic packets from Android over `adb reverse tcp:50000 tcp:50000`
/// and injects touch/mouse actions onto the captured Windows display bounds via Win32 SendInput.
/// </summary>
internal sealed class UibcInputServer : IDisposable
{
    private readonly int _port;
    private readonly Rectangle _targetMonitorBounds;
    private readonly CancellationTokenSource _cts = new();
    private TcpListener? _listener;
    private Task? _acceptTask;
    private bool _isLeftButtonDown;

    public long EventsInjected { get; private set; }

    public UibcInputServer(int port, Rectangle targetMonitorBounds)
    {
        _port = port;
        _targetMonitorBounds = targetMonitorBounds;
    }

    public void Start()
    {
        _listener = new TcpListener(IPAddress.Loopback, _port);
        _listener.Start();
        _acceptTask = Task.Run(() => AcceptLoopAsync(_cts.Token));
    }

    private async Task AcceptLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && _listener != null)
        {
            try
            {
                var client = await _listener.AcceptTcpClientAsync(ct);
                client.NoDelay = true;
                _ = Task.Run(() => HandleClientAsync(client, ct), ct);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch
            {
                if (!ct.IsCancellationRequested) await Task.Delay(200, ct);
            }
        }
    }

    private async Task HandleClientAsync(TcpClient client, CancellationToken ct)
    {
        using (client)
        {
            var stream = client.GetStream();
            var hdr = new byte[4];
            var body = new byte[4096];

            while (!ct.IsCancellationRequested)
            {
                if (!await ReadExactAsync(stream, hdr, 4, ct)) break;
                var category = hdr[1] & 0x0F;
                var totalLen = (hdr[2] << 8) | hdr[3];
                if (totalLen < 4 || totalLen > body.Length + 4) break;

                var remaining = totalLen - 4;
                if (!await ReadExactAsync(stream, body, remaining, ct)) break;

                var timestampOffset = (hdr[0] & 0x10) != 0 ? 2 : 0;
                if (category == 1 && remaining >= timestampOffset + 5) // HIDC
                {
                    HandleHidc(body.AsSpan(timestampOffset, remaining - timestampOffset));
                }
            }
        }
    }

    private void HandleHidc(ReadOnlySpan<byte> payload)
    {
        if (payload.Length < 5) return;
        var hidType = payload[1];
        var usage = payload[2];
        var hidLen = (payload[3] << 8) | payload[4];
        if (usage != 0 || payload.Length < 5 + hidLen) return; // Ignore descriptors (usage=1)

        var report = payload.Slice(5, hidLen);
        if (hidType == 3 && report.Length >= 8) // MultiTouch HID report
        {
            var status = report[1];
            var tipDown = (status & 0x01) != 0;
            var rawX = report[3] | (report[4] << 8);
            var rawY = report[5] | (report[6] << 8);

            InjectAbsolutePointer(rawX / 32767.0, rawY / 32767.0, tipDown);
        }
        else if (hidType == 1 && report.Length >= 4) // Mouse HID report
        {
            var buttons = report[0];
            var dx = (sbyte)report[1];
            var dy = (sbyte)report[2];
            InjectMouseRelative(buttons, dx, dy);
        }
    }

    private void InjectAbsolutePointer(double normX, double normY, bool isDown)
    {
        var virtLeft = GetSystemMetrics(76 /* SM_XVIRTUALSCREEN */);
        var virtTop = GetSystemMetrics(77 /* SM_YVIRTUALSCREEN */);
        var virtW = Math.Max(1, GetSystemMetrics(78 /* SM_CXVIRTUALSCREEN */));
        var virtH = Math.Max(1, GetSystemMetrics(79 /* SM_CYVIRTUALSCREEN */));

        var pixelX = _targetMonitorBounds.X + Math.Clamp(normX, 0.0, 1.0) * _targetMonitorBounds.Width;
        var pixelY = _targetMonitorBounds.Y + Math.Clamp(normY, 0.0, 1.0) * _targetMonitorBounds.Height;

        var absX = (int)Math.Round(((pixelX - virtLeft) * 65535.0) / virtW);
        var absY = (int)Math.Round(((pixelY - virtTop) * 65535.0) / virtH);

        uint flags = MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK;
        if (isDown && !_isLeftButtonDown)
        {
            flags |= MOUSEEVENTF_LEFTDOWN;
            _isLeftButtonDown = true;
        }
        else if (!isDown && _isLeftButtonDown)
        {
            flags |= MOUSEEVENTF_LEFTUP;
            _isLeftButtonDown = false;
        }

        SendMouseInput(absX, absY, flags);
        EventsInjected++;
    }

    private void InjectMouseRelative(byte buttons, int dx, int dy)
    {
        uint flags = MOUSEEVENTF_MOVE;
        if ((buttons & 0x02) != 0) flags |= MOUSEEVENTF_RIGHTDOWN;
        else if ((buttons & 0x02) == 0 && dx == 0 && dy == 0) flags |= MOUSEEVENTF_RIGHTUP;
        SendMouseInput(dx, dy, flags);
        EventsInjected++;
    }

    private static void SendMouseInput(int dx, int dy, uint flags)
    {
        var input = new INPUT
        {
            type = 0, // INPUT_MOUSE
            mi = new MOUSEINPUT { dx = dx, dy = dy, dwFlags = flags }
        };
        SendInput(1, new[] { input }, Marshal.SizeOf<INPUT>());
    }

    private static async Task<bool> ReadExactAsync(NetworkStream stream, byte[] buf, int count, CancellationToken ct)
    {
        var read = 0;
        while (read < count)
        {
            var n = await stream.ReadAsync(buf.AsMemory(read, count - read), ct);
            if (n <= 0) return false;
            read += n;
        }
        return true;
    }

    public void Dispose()
    {
        _cts.Cancel();
        try { _listener?.Stop(); } catch { }
        _cts.Dispose();
    }

    private const uint MOUSEEVENTF_MOVE = 0x0001;
    private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    private const uint MOUSEEVENTF_LEFTUP = 0x0004;
    private const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
    private const uint MOUSEEVENTF_RIGHTUP = 0x0010;
    private const uint MOUSEEVENTF_VIRTUALDESK = 0x4000;
    private const uint MOUSEEVENTF_ABSOLUTE = 0x8000;

    [DllImport("user32.dll")]
    private static extern int GetSystemMetrics(int nIndex);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT
    {
        public uint type;
        public MOUSEINPUT mi;
        private long _pad; // Matches largest union member (KEYBDINPUT/HARDWAREINPUT) on 64-bit Windows
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }
}
