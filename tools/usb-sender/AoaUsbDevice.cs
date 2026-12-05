using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using Microsoft.Win32.SafeHandles;

namespace SecondScreenUsbSender;

/// <summary>
/// Direct Windows SetupAPI + WinUSB wrapper for Android Open Accessory (AOA 2.0).
/// Implements:
/// - Safe OEM VID allowlisting before sending vendor AOA control transfers (51/52/53)
/// - Composite AOA interface verification (bInterfaceClass=0xFF, SubClass=0xFF, Protocol=0x00)
/// - x64-accurate SP_DEVICE_INTERFACE_DETAIL_DATA_W layout and FILE_FLAG_OVERLAPPED handle flags
/// - 64 KB buffered Bulk IN reader with PIPE_TRANSFER_TIMEOUT (500ms) idle timeout handling
/// - Chunked (<= 256 KB) synchronized Bulk OUT writes and WinUsb_AbortPipe teardown
/// </summary>
internal sealed class AoaUsbDevice : IDisposable
{
    public const ushort GoogleAoaVid = 0x18D1;
    public const ushort AoaPidMin = 0x2D00;
    public const ushort AoaPidMax = 0x2D05;

    private static readonly HashSet<ushort> AllowedAndroidOemVids = new()
    {
        0x18D1, // Google / Nexus / Pixel / AOA
        0x22D9, // OnePlus / OPPO
        0x2A70, // OnePlus
        0x04E8, // Samsung
        0x2717, // Xiaomi
        0x0BB4, // HTC
        0x1004, // LG
        0x0FCE, // Sony
        0x22B8, // Motorola
        0x12D1, // Huawei
        0x17EF, // Lenovo
        0x0B05, // ASUS
        0x05C6, // Qualcomm Android dev devices
    };

    private static readonly Guid[] SearchInterfaceGuids =
    {
        new("F72FE0D4-CBCB-407D-8814-9ED673D0DD6B"), // Google / Android WinUSB Class GUID
        new("E3A64592-4B73-4F8B-A3E1-99142F10A6B8"), // SecondScreen AOA WinUSB INF GUID
        new("A5DCBF10-6530-11D2-901F-00C04FB951ED"), // GUID_DEVINTERFACE_USB_DEVICE
    };

    private static readonly Regex VidPidRegex = new(
        @"vid_([0-9a-f]{4})&pid_([0-9a-f]{4})",
        RegexOptions.IgnoreCase | RegexOptions.Compiled);

    private const int ReadBufferCapacity = 65536; // 64 KB (multiple of 512 and 1024)
    private const int WriteChunkLimit = 262144;   // 256 KB
    private const uint PipeTransferTimeoutPolicy = 3;
    private const uint RawIoPolicy = 7;

    private readonly SafeFileHandle _fileHandle;
    private readonly IntPtr _winUsbHandle;
    private readonly byte _bulkInPipe;
    private readonly byte _bulkOutPipe;
    private readonly object _writeLock = new();
    private readonly object _ioCountLock = new();
    private readonly ManualResetEventSlim _idleEvent = new(true);
    private readonly byte[] _rxBuf = new byte[ReadBufferCapacity];
    private int _rxPos;
    private int _rxLen;
    private int _activeIoCount;
    private int _disposed;

    public string DevicePath { get; }

    private AoaUsbDevice(string devicePath, SafeFileHandle fileHandle, IntPtr winUsbHandle, byte bulkInPipe, byte bulkOutPipe)
    {
        DevicePath = devicePath;
        _fileHandle = fileHandle;
        _winUsbHandle = winUsbHandle;
        _bulkInPipe = bulkInPipe;
        _bulkOutPipe = bulkOutPipe;
    }

    public static bool IsAnyAoaInterfaceEnumerated()
    {
        foreach (var path in EnumerateUsbDevicePaths())
        {
            if (TryParseVidPid(path, out var vid, out var pid) &&
                vid == GoogleAoaVid && pid >= AoaPidMin && pid <= AoaPidMax)
            {
                return true;
            }
        }
        return false;
    }

    public static AoaUsbDevice? OpenExistingAoa(Action<string>? log = null)
    {
        foreach (var path in EnumerateUsbDevicePaths())
        {
            if (!TryParseVidPid(path, out var vid, out var pid)) continue;
            if (vid != GoogleAoaVid || pid < AoaPidMin || pid > AoaPidMax) continue;

            var dev = TryOpenAoaHandle(path, log);
            if (dev != null) return dev;
        }
        return null;
    }

    public static AoaUsbDevice? TrySwitchAndOpenAoa(Action<string>? log = null, CancellationToken ct = default)
    {
        var switchedAny = false;
        var seenAndroidNonAoa = false;

        foreach (var path in EnumerateUsbDevicePaths())
        {
            ct.ThrowIfCancellationRequested();
            if (!TryParseVidPid(path, out var vid, out var pid)) continue;
            if (vid == GoogleAoaVid && pid >= AoaPidMin && pid <= AoaPidMax) continue;
            if (!AllowedAndroidOemVids.Contains(vid)) continue;

            seenAndroidNonAoa = true;
            if (!TryOpenWinUsb(path, out var fileHandle, out var winUsb)) continue;

            try
            {
                if (!QueryAoaProtocol(winUsb, out var version) || version < 1)
                {
                    continue;
                }

                log?.Invoke($"Detected AOA v{version} capable Android WinUSB interface (VID={vid:X4} PID={pid:X4}); sending accessory switch...");
                SendAoaString(winUsb, 0, "SecondScreen");
                SendAoaString(winUsb, 1, "SecondScreen Display");
                SendAoaString(winUsb, 2, "Wired USB Mirroring & Reverse Touch");
                SendAoaString(winUsb, 3, "1.0");
                SendAoaString(winUsb, 4, "https://github.com/pad2display");
                SendAoaString(winUsb, 5, "SS-AOA-0001");
                SendAoaStart(winUsb);
                switchedAny = true;
                break;
            }
            catch (Exception ex)
            {
                log?.Invoke($"AOA probe skipped on {vid:X4}:{pid:X4}: {ex.Message}");
            }
            finally
            {
                WinUsb_Free(winUsb);
                fileHandle.Dispose();
            }
        }

        if (!switchedAny)
        {
            if (seenAndroidNonAoa)
            {
                log?.Invoke("Android USB device found, but no WinUSB interface accepted AOA GET_PROTOCOL (ADB/driver may own the endpoint or WinUSB binding is missing).");
            }
            return null;
        }

        log?.Invoke("Waiting up to 10s for Android AOA device re-enumeration (VID_18D1 PID_2D00..2D05)...");
        var deadline = Environment.TickCount64 + 10_000;
        while (Environment.TickCount64 < deadline)
        {
            ct.ThrowIfCancellationRequested();
            Thread.Sleep(400);
            var existing = OpenExistingAoa(log);
            if (existing != null)
            {
                return existing;
            }
        }

        if (IsAnyAoaInterfaceEnumerated())
        {
            log?.Invoke("AOA device VID_18D1 enumerated, but Windows has not bound WinUSB to it. Right-click unknown/Android Accessory device or install tools\\usb-sender\\drivers\\secondscreen-aoa.inf.");
        }
        return null;
    }

    public async ValueTask<int> ReadBufferedAsync(Memory<byte> destination, CancellationToken ct)
    {
        if (destination.IsEmpty) return 0;

        if (_rxPos < _rxLen)
        {
            var available = Math.Min(destination.Length, _rxLen - _rxPos);
            _rxBuf.AsSpan(_rxPos, available).CopyTo(destination.Span);
            _rxPos += available;
            return available;
        }

        return await Task.Run(() =>
        {
            while (!ct.IsCancellationRequested && Volatile.Read(ref _disposed) == 0)
            {
                if (!BeginNativeIo()) return 0;
                bool ok;
                uint transferred;
                int err;
                try
                {
                    ok = WinUsb_ReadPipe(_winUsbHandle, _bulkInPipe, _rxBuf, (uint)_rxBuf.Length, out transferred, IntPtr.Zero);
                    err = ok ? 0 : Marshal.GetLastWin32Error();
                }
                finally
                {
                    EndNativeIo();
                }

                if (ok)
                {
                    if (transferred == 0)
                    {
                        continue; // USB ZLP
                    }
                    _rxPos = 0;
                    _rxLen = (int)transferred;
                    var copy = Math.Min(destination.Length, _rxLen);
                    _rxBuf.AsSpan(0, copy).CopyTo(destination.Span);
                    _rxPos = copy;
                    return copy;
                }

                if (err == 121 && Volatile.Read(ref _disposed) == 0) // ERROR_SEM_TIMEOUT (500ms pipe poll timeout)
                {
                    continue;
                }
                if (err == 995 && ct.IsCancellationRequested) // ERROR_OPERATION_ABORTED on shutdown
                {
                    return 0;
                }
                return 0;
            }
            return 0;
        }, ct);
    }

    public ValueTask WriteFrameAsync(byte channel, ReadOnlySpan<byte> payload, CancellationToken ct = default)
    {
        ct.ThrowIfCancellationRequested();
        var frame = AoaMultiplexer.EncodeFrame(channel, payload);
        WriteAll(frame);
        return ValueTask.CompletedTask;
    }

    public void WriteAll(byte[] data)
    {
        lock (_writeLock)
        {
            if (Volatile.Read(ref _disposed) != 0 || !BeginNativeIo())
            {
                throw new ObjectDisposedException(nameof(AoaUsbDevice));
            }
            try
            {
                var offset = 0;
                while (offset < data.Length)
                {
                    var chunk = Math.Min(WriteChunkLimit, data.Length - offset);
                    unsafe
                    {
                        fixed (byte* ptr = &data[offset])
                        {
                            if (!WinUsb_WritePipe(_winUsbHandle, _bulkOutPipe, (IntPtr)ptr, (uint)chunk, out var written, IntPtr.Zero))
                            {
                                var err = Marshal.GetLastWin32Error();
                                throw new IOException($"WinUsb_WritePipe failed with Win32 error {err}", new Win32Exception(err));
                            }
                            if (written == 0)
                            {
                                throw new IOException("WinUsb_WritePipe wrote 0 bytes");
                            }
                            offset += (int)written;
                        }
                    }
                }
            }
            finally
            {
                EndNativeIo();
            }
        }
    }

    private bool BeginNativeIo()
    {
        lock (_ioCountLock)
        {
            if (Volatile.Read(ref _disposed) != 0) return false;
            _activeIoCount++;
            _idleEvent.Reset();
            return true;
        }
    }

    private void EndNativeIo()
    {
        lock (_ioCountLock)
        {
            if (_activeIoCount > 0) _activeIoCount--;
            if (_activeIoCount == 0)
            {
                try { _idleEvent.Set(); } catch (ObjectDisposedException) { }
            }
        }
    }

    private static AoaUsbDevice? TryOpenAoaHandle(string path, Action<string>? log)
    {
        if (!TryOpenWinUsb(path, out var fileHandle, out var winUsb)) return null;

        try
        {
            if (!WinUsb_QueryInterfaceSettings(winUsb, 0, out var ifaceDesc))
            {
                return null;
            }

            // Composite PID_2D01 exposes AOA (FF/FF/00) plus ADB (FF/42/01). Never touch non-AOA subinterfaces!
            if (ifaceDesc.bInterfaceClass != 0xFF ||
                ifaceDesc.bInterfaceSubClass != 0xFF ||
                ifaceDesc.bInterfaceProtocol != 0x00)
            {
                return null;
            }

            byte bulkIn = 0;
            byte bulkOut = 0;
            for (byte i = 0; i < ifaceDesc.bNumEndpoints; i++)
            {
                if (!WinUsb_QueryPipe(winUsb, 0, i, out var pipe)) continue;
                if (pipe.PipeType != USBD_PIPE_TYPE.UsbdPipeTypeBulk) continue;
                if ((pipe.PipeId & 0x80) != 0 && bulkIn == 0)
                {
                    bulkIn = pipe.PipeId;
                }
                else if ((pipe.PipeId & 0x80) == 0 && bulkOut == 0)
                {
                    bulkOut = pipe.PipeId;
                }
            }

            if (bulkIn == 0 || bulkOut == 0)
            {
                return null;
            }

            uint timeoutMs = 500;
            WinUsb_SetPipePolicy(winUsb, bulkIn, PipeTransferTimeoutPolicy, 4, ref timeoutMs);
            uint writeTimeoutMs = 5000;
            WinUsb_SetPipePolicy(winUsb, bulkOut, PipeTransferTimeoutPolicy, 4, ref writeTimeoutMs);
            byte rawIo = 1;
            WinUsb_SetPipePolicyByte(winUsb, bulkIn, RawIoPolicy, 1, ref rawIo);

            var ownedHandle = fileHandle;
            var ownedWinUsb = winUsb;
            fileHandle = null!;
            winUsb = IntPtr.Zero;
            return new AoaUsbDevice(path, ownedHandle, ownedWinUsb, bulkIn, bulkOut);
        }
        catch (Exception ex)
        {
            log?.Invoke($"Failed inspecting AOA WinUSB interface: {ex.Message}");
            return null;
        }
        finally
        {
            if (winUsb != IntPtr.Zero) WinUsb_Free(winUsb);
            fileHandle?.Dispose();
        }
    }

    private static bool TryOpenWinUsb(string devicePath, out SafeFileHandle fileHandle, out IntPtr winUsbHandle)
    {
        winUsbHandle = IntPtr.Zero;
        fileHandle = CreateFileW(
            devicePath,
            GENERIC_READ | GENERIC_WRITE,
            FILE_SHARE_READ | FILE_SHARE_WRITE,
            IntPtr.Zero,
            OPEN_EXISTING,
            FILE_FLAG_OVERLAPPED,
            IntPtr.Zero);

        if (fileHandle.IsInvalid)
        {
            fileHandle.Dispose();
            return false;
        }

        if (!WinUsb_Initialize(fileHandle, out winUsbHandle))
        {
            winUsbHandle = IntPtr.Zero;
            fileHandle.Dispose();
            return false;
        }
        return true;
    }

    private static bool QueryAoaProtocol(IntPtr winUsb, out ushort version)
    {
        version = 0;
        var buf = new byte[2];
        var setup = new WINUSB_SETUP_PACKET
        {
            RequestType = 0xC0, // Vendor IN Device
            Request = 51,       // AOA GET_PROTOCOL
            Value = 0,
            Index = 0,
            Length = 2
        };
        if (!WinUsb_ControlTransfer(winUsb, setup, buf, 2, out var len, IntPtr.Zero) || len < 2)
        {
            return false;
        }
        version = (ushort)(buf[0] | (buf[1] << 8));
        return version >= 1;
    }

    private static void SendAoaString(IntPtr winUsb, ushort index, string value)
    {
        var utf8 = Encoding.UTF8.GetBytes(value + "\0");
        var setup = new WINUSB_SETUP_PACKET
        {
            RequestType = 0x40, // Vendor OUT Device
            Request = 52,       // AOA SEND_STRING
            Value = 0,
            Index = index,
            Length = (ushort)utf8.Length
        };
        if (!WinUsb_ControlTransfer(winUsb, setup, utf8, (uint)utf8.Length, out _, IntPtr.Zero))
        {
            throw new Win32Exception(Marshal.GetLastWin32Error());
        }
    }

    private static void SendAoaStart(IntPtr winUsb)
    {
        var setup = new WINUSB_SETUP_PACKET
        {
            RequestType = 0x40,
            Request = 53, // AOA START
            Value = 0,
            Index = 0,
            Length = 0
        };
        if (!WinUsb_ControlTransfer(winUsb, setup, Array.Empty<byte>(), 0, out _, IntPtr.Zero))
        {
            throw new Win32Exception(Marshal.GetLastWin32Error());
        }
    }

    private static List<string> EnumerateUsbDevicePaths()
    {
        var results = new List<string>();
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        foreach (var guid in SearchInterfaceGuids)
        {
            var g = guid;
            var devInfo = SetupDiGetClassDevsW(ref g, IntPtr.Zero, IntPtr.Zero, DIGCF_PRESENT | DIGCF_DEVICEINTERFACE);
            if (devInfo == IntPtr.Zero || devInfo == new IntPtr(-1)) continue;

            try
            {
                var ifaceData = new SP_DEVICE_INTERFACE_DATA
                {
                    cbSize = (uint)Marshal.SizeOf<SP_DEVICE_INTERFACE_DATA>()
                };

                for (uint index = 0; SetupDiEnumDeviceInterfaces(devInfo, IntPtr.Zero, ref g, index, ref ifaceData); index++)
                {
                    uint requiredSize = 0;
                    SetupDiGetDeviceInterfaceDetailW(devInfo, ref ifaceData, IntPtr.Zero, 0, out requiredSize, IntPtr.Zero);
                    if (requiredSize <= 4 || requiredSize > 4096) continue;

                    var detailBuf = Marshal.AllocHGlobal((int)requiredSize);
                    try
                    {
                        Marshal.WriteInt32(detailBuf, 0, IntPtr.Size == 8 ? 8 : 6);
                        if (SetupDiGetDeviceInterfaceDetailW(devInfo, ref ifaceData, detailBuf, requiredSize, out _, IntPtr.Zero))
                        {
                            var path = Marshal.PtrToStringUni(IntPtr.Add(detailBuf, 4));
                            if (!string.IsNullOrWhiteSpace(path) && seen.Add(path))
                            {
                                results.Add(path);
                            }
                        }
                    }
                    finally
                    {
                        Marshal.FreeHGlobal(detailBuf);
                    }
                }
            }
            finally
            {
                SetupDiDestroyDeviceInfoList(devInfo);
            }
        }
        return results;
    }

    private static bool TryParseVidPid(string path, out ushort vid, out ushort pid)
    {
        vid = 0;
        pid = 0;
        var m = VidPidRegex.Match(path);
        if (!m.Success) return false;
        return ushort.TryParse(m.Groups[1].Value, System.Globalization.NumberStyles.HexNumber, null, out vid) &&
               ushort.TryParse(m.Groups[2].Value, System.Globalization.NumberStyles.HexNumber, null, out pid);
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0) return;
        try
        {
            if (_winUsbHandle != IntPtr.Zero)
            {
                WinUsb_AbortPipe(_winUsbHandle, _bulkInPipe);
                WinUsb_AbortPipe(_winUsbHandle, _bulkOutPipe);
            }
        }
        catch { }

        // Wait for any active WinUsb_ReadPipe / WinUsb_WritePipe P/Invoke calls to unwind before freeing native handles
        try { _idleEvent.Wait(2000); } catch { }

        lock (_writeLock)
        {
            try
            {
                if (_winUsbHandle != IntPtr.Zero)
                {
                    WinUsb_Free(_winUsbHandle);
                }
            }
            catch { }
            try { _fileHandle.Dispose(); } catch { }
            _idleEvent.Dispose();
        }
    }

    private const uint DIGCF_PRESENT = 0x00000002;
    private const uint DIGCF_DEVICEINTERFACE = 0x00000010;
    private const uint GENERIC_READ = 0x80000000;
    private const uint GENERIC_WRITE = 0x40000000;
    private const uint FILE_SHARE_READ = 0x00000001;
    private const uint FILE_SHARE_WRITE = 0x00000002;
    private const uint OPEN_EXISTING = 3;
    private const uint FILE_FLAG_OVERLAPPED = 0x40000000;

    [StructLayout(LayoutKind.Sequential)]
    private struct SP_DEVICE_INTERFACE_DATA
    {
        public uint cbSize;
        public Guid InterfaceClassGuid;
        public uint Flags;
        public IntPtr Reserved;
    }

    [StructLayout(LayoutKind.Sequential, Pack = 1)]
    private struct WINUSB_SETUP_PACKET
    {
        public byte RequestType;
        public byte Request;
        public ushort Value;
        public ushort Index;
        public ushort Length;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct USB_INTERFACE_DESCRIPTOR
    {
        public byte bLength;
        public byte bDescriptorType;
        public byte bInterfaceNumber;
        public byte bAlternateSetting;
        public byte bNumEndpoints;
        public byte bInterfaceClass;
        public byte bInterfaceSubClass;
        public byte bInterfaceProtocol;
        public byte iInterface;
    }

    private enum USBD_PIPE_TYPE
    {
        UsbdPipeTypeControl = 0,
        UsbdPipeTypeIsochronous = 1,
        UsbdPipeTypeBulk = 2,
        UsbdPipeTypeInterrupt = 3
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct WINUSB_PIPE_INFORMATION
    {
        public USBD_PIPE_TYPE PipeType;
        public byte PipeId;
        public ushort MaximumPacketSize;
        public byte Interval;
    }

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern IntPtr SetupDiGetClassDevsW(
        ref Guid classGuid, IntPtr enumerator, IntPtr hwndParent, uint flags);

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern bool SetupDiEnumDeviceInterfaces(
        IntPtr deviceInfoSet, IntPtr deviceInfoData, ref Guid interfaceClassGuid,
        uint memberIndex, ref SP_DEVICE_INTERFACE_DATA deviceInterfaceData);

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern bool SetupDiGetDeviceInterfaceDetailW(
        IntPtr deviceInfoSet, ref SP_DEVICE_INTERFACE_DATA deviceInterfaceData,
        IntPtr deviceInterfaceDetailData, uint deviceInterfaceDetailDataSize,
        out uint requiredSize, IntPtr deviceInfoData);

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern bool SetupDiDestroyDeviceInfoList(IntPtr deviceInfoSet);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern SafeFileHandle CreateFileW(
        string lpFileName, uint dwDesiredAccess, uint dwShareMode, IntPtr lpSecurityAttributes,
        uint dwCreationDisposition, uint dwFlagsAndAttributes, IntPtr hTemplateFile);

    [DllImport("winusb.dll", SetLastError = true)]
    private static extern bool WinUsb_Initialize(SafeFileHandle deviceHandle, out IntPtr interfaceHandle);

    [DllImport("winusb.dll", SetLastError = true)]
    private static extern bool WinUsb_Free(IntPtr interfaceHandle);

    [DllImport("winusb.dll", SetLastError = true)]
    private static extern bool WinUsb_QueryInterfaceSettings(
        IntPtr interfaceHandle, byte alternateInterfaceNumber, out USB_INTERFACE_DESCRIPTOR usbAltInterfaceDescriptor);

    [DllImport("winusb.dll", SetLastError = true)]
    private static extern bool WinUsb_QueryPipe(
        IntPtr interfaceHandle, byte alternateInterfaceNumber, byte pipeIndex, out WINUSB_PIPE_INFORMATION pipeInformation);

    [DllImport("winusb.dll", SetLastError = true)]
    private static extern bool WinUsb_SetPipePolicy(
        IntPtr interfaceHandle, byte pipeID, uint policyType, uint valueLength, ref uint value);

    [DllImport("winusb.dll", EntryPoint = "WinUsb_SetPipePolicy", SetLastError = true)]
    private static extern bool WinUsb_SetPipePolicyByte(
        IntPtr interfaceHandle, byte pipeID, uint policyType, uint valueLength, ref byte value);

    [DllImport("winusb.dll", SetLastError = true)]
    private static extern bool WinUsb_ControlTransfer(
        IntPtr interfaceHandle, WINUSB_SETUP_PACKET setupPacket,
        [In, Out] byte[] buffer, uint bufferLength, out uint lengthTransferred, IntPtr overlapped);

    [DllImport("winusb.dll", SetLastError = true)]
    private static extern bool WinUsb_ReadPipe(
        IntPtr interfaceHandle, byte pipeID, byte[] buffer, uint bufferLength, out uint lengthTransferred, IntPtr overlapped);

    [DllImport("winusb.dll", SetLastError = true)]
    private static extern bool WinUsb_WritePipe(
        IntPtr interfaceHandle, byte pipeID, IntPtr buffer, uint bufferLength, out uint lengthTransferred, IntPtr overlapped);

    [DllImport("winusb.dll", SetLastError = true)]
    private static extern bool WinUsb_AbortPipe(IntPtr interfaceHandle, byte pipeID);
}
