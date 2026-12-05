using System.Drawing;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;

namespace SecondScreenUsbSender;

/// <summary>
/// Receives WFD UIBC HIDC & Generic packets from Android (via `adb reverse tcp:50000`
/// or directly over USB Tethering RNDIS/NCM) and injects touch/mouse actions onto the
/// captured Windows display bounds via Win32 SendInput.
/// </summary>
internal sealed class UibcInputServer : IDisposable
{
    private readonly int _port;
    private readonly Rectangle _targetMonitorBounds;
    private readonly IPAddress _bindAddress;
    private readonly IPAddress _allowedPeerIp;
    private readonly CancellationTokenSource _cts = new();
    private readonly object _inputLock = new();
    private TcpListener? _listener;
    private TcpClient? _activeClient;
    private Task? _acceptTask;
    private bool _isLeftButtonDown;
    private bool _isRightButtonDown;
    private long _eventsInjected;

    public long EventsInjected => Interlocked.Read(ref _eventsInjected);
    public volatile bool HasConnectedClient;

    public UibcInputServer(
        int port,
        Rectangle targetMonitorBounds,
        IPAddress? bindAddress = null,
        IPAddress? allowedPeerIp = null)
    {
        _port = port;
        _targetMonitorBounds = targetMonitorBounds;
        _bindAddress = bindAddress ?? IPAddress.Loopback;
        _allowedPeerIp = allowedPeerIp ?? IPAddress.Loopback;
    }

    public void Start()
    {
        _listener = new TcpListener(_bindAddress, _port);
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
                var remoteAddr = (client.Client.RemoteEndPoint as IPEndPoint)?.Address;
                if (remoteAddr == null || !NormalizeIpv4(remoteAddr).Equals(NormalizeIpv4(_allowedPeerIp)))
                {
                    Console.Error.WriteLine($"[UIBC] Rejected unauthorized UIBC connection from {remoteAddr}");
                    client.Dispose();
                    continue;
                }

                TcpClient? prev;
                lock (_inputLock)
                {
                    ReleaseLeftButtonIfPressedLocked();
                    prev = _activeClient;
                    _activeClient = client;
                }
                try { prev?.Dispose(); } catch { }

                client.NoDelay = true;
                HasConnectedClient = true;
                _ = HandleClientSafeAsync(client, ct);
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

    private static IPAddress NormalizeIpv4(IPAddress addr) =>
        addr.IsIPv4MappedToIPv6 ? addr.MapToIPv4() : addr;

    private async Task HandleClientSafeAsync(TcpClient client, CancellationToken ct)
    {
        try
        {
            await HandleClientAsync(client, ct);
        }
        catch (OperationCanceledException)
        {
        }
        catch (Exception ex) when (ex is IOException || ex is SocketException || ex is ObjectDisposedException)
        {
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[UIBC] Client error: {ex.Message}");
        }
        finally
        {
            lock (_inputLock)
            {
                ReleaseLeftButtonIfPressedLocked();
                if (ReferenceEquals(_activeClient, client))
                {
                    _activeClient = null;
                    HasConnectedClient = false;
                }
            }
        }
    }

    private void ReleaseLeftButtonIfPressedLocked()
    {
        if (_isLeftButtonDown)
        {
            _isLeftButtonDown = false;
            SendMouseInput(0, 0, MOUSEEVENTF_LEFTUP);
        }
        if (_isRightButtonDown)
        {
            _isRightButtonDown = false;
            SendMouseInput(0, 0, MOUSEEVENTF_RIGHTUP);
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

                InjectRawPacket(hdr, body.AsSpan(0, remaining));
            }
        }
    }

    public void InjectFullPacket(ReadOnlySpan<byte> fullPacket)
    {
        if (fullPacket.Length < 4) return;
        var totalLen = (fullPacket[2] << 8) | fullPacket[3];
        if (totalLen < 4 || totalLen > fullPacket.Length || totalLen > 4100) return;
        InjectRawPacket(fullPacket.Slice(0, 4), fullPacket.Slice(4, totalLen - 4));
    }

    public void InjectRawPacket(ReadOnlySpan<byte> hdr, ReadOnlySpan<byte> body)
    {
        if (hdr.Length < 4) return;
        var category = hdr[1] & 0x0F;
        var timestampOffset = (hdr[0] & 0x10) != 0 ? 2 : 0;
        if (category == 1 && body.Length >= timestampOffset + 5) // HIDC
        {
            HandleHidc(body.Slice(timestampOffset));
        }
    }

    public void ReleaseLeftButton()
    {
        lock (_inputLock)
        {
            ReleaseLeftButtonIfPressedLocked();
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
        else if (hidType == 2 && report.Length >= 6) // SingleTouch / Pen HID report
        {
            var status = report[1];
            var tipDown = (status & 0x01) != 0;
            var rawX = report[2] | (report[3] << 8);
            var rawY = report[4] | (report[5] << 8);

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

        lock (_inputLock)
        {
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
        }
        Interlocked.Increment(ref _eventsInjected);
    }

    private void InjectMouseRelative(byte buttons, int dx, int dy)
    {
        lock (_inputLock)
        {
            uint flags = MOUSEEVENTF_MOVE;
            var rightPressed = (buttons & 0x02) != 0;
            if (rightPressed && !_isRightButtonDown)
            {
                flags |= MOUSEEVENTF_RIGHTDOWN;
                _isRightButtonDown = true;
            }
            else if (!rightPressed && _isRightButtonDown)
            {
                flags |= MOUSEEVENTF_RIGHTUP;
                _isRightButtonDown = false;
            }
            SendMouseInput(dx, dy, flags);
        }
        Interlocked.Increment(ref _eventsInjected);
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
        TcpClient? active;
        lock (_inputLock)
        {
            ReleaseLeftButtonIfPressedLocked();
            active = _activeClient;
            _activeClient = null;
            HasConnectedClient = false;
        }
        try { active?.Dispose(); } catch { }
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
