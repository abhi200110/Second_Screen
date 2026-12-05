using System.Drawing;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;

namespace SecondScreenUsbSender;

/// <summary>
/// Real-time Windows Desktop H.264 encoder backed by Windows Media Foundation
/// (MS H.264 MFT with low-latency zero-B-frame tuning). Requires zero third-party DLLs.
/// </summary>
internal sealed class MfH264Encoder : IDisposable
{
    private const uint MfVersion = 0x00020070;
    private const int MfETransformNeedMoreInput = unchecked((int)0xC00D6D72);
    private const int MfETransformStreamChange = unchecked((int)0xC00D6D61);

    private static readonly Guid ClsidCmsH264EncoderMft = new("6ca50344-051a-4ded-9779-a43305165e35");
    private static readonly Guid MfMediaTypeVideo = new("73646976-0000-0010-8000-00aa00389b71");
    private static readonly Guid MfVideoFormatH264 = new("34363248-0000-0010-8000-00aa00389b71");
    private static readonly Guid MfVideoFormatNv12 = new("3231564E-0000-0010-8000-00aa00389b71");

    private static readonly Guid MfMtMajorType = new("48eba18e-f8c9-4687-bf11-0a74c9f96a8f");
    private static readonly Guid MfMtSubtype = new("f7e34c9a-42e8-4714-b74b-cb29d72c35e5");
    private static readonly Guid MfMtAvgBitrate = new("20332624-fb0d-4d9e-bd0d-cbf6786c102e");
    private static readonly Guid MfMtInterlaceMode = new("e2724bb8-e676-4806-b4b2-a8d6efb44ccd");
    private static readonly Guid MfMtFrameSize = new("1652c33d-d6b2-4012-b834-72030849a37d");
    private static readonly Guid MfMtFrameRate = new("c459a2e8-3d2c-4e44-b132-fee5156c7bb0");
    private static readonly Guid MfMtPixelAspectRatio = new("c6376a1e-8d0a-4027-be45-6d9a0ad39bb6");
    private static readonly Guid MfMtMpeg2Profile = new("ad76a80b-2d5c-4e0b-b375-64e520137036");

    private static readonly Guid CodecApiAvLowLatencyMode = new("9c27891a-ed7a-40e1-88e8-b22727a024ee");
    private static readonly Guid CodecApiAvEncMpvDefaultBPictureCount = new("8d390aac-dc5c-4200-b57f-814d04babab2");
    private static readonly Guid CodecApiAvEncVideoForceKeyFrame = new("398c1b98-8353-475a-9ef2-8f265d260345");
    private static readonly Guid CodecApiAvEncCommonRateControlMode = new("1c0608e9-370c-4710-8a58-cb6181c42423");

    private readonly int _width;
    private readonly int _height;
    private readonly int _fps;
    private readonly int _nv12Size;
    private readonly byte[] _nv12Buffer;
    private readonly Bitmap _captureBmp;
    private readonly Graphics _captureGraphics;

    private IMFTransform? _mft;
    private ICodecAPI? _codecApi;
    private bool _mfStarted;
    private bool _hasCapturedFrame;
    private bool _warnedCaptureFallback;
    private long _frameIndex;
    private volatile bool _forceKeyframe;

    public int Width => _width;
    public int Height => _height;

    public MfH264Encoder(int width, int height, int fps = 30, int bitrateBps = 12_000_000)
    {
        // Enforce H.264 macroblock alignment (multiple of 16)
        _width = (width + 15) & ~15;
        _height = (height + 15) & ~15;
        _fps = Math.Clamp(fps, 15, 60);
        _nv12Size = _width * _height * 3 / 2;
        _nv12Buffer = new byte[_nv12Size];
        _captureBmp = new Bitmap(_width, _height, PixelFormat.Format32bppArgb);
        _captureGraphics = Graphics.FromImage(_captureBmp);
        _captureGraphics.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.Bilinear;

        InitMediaFoundation(_fps, bitrateBps);
    }

    public void RequestKeyFrame() => _forceKeyframe = true;

    private void InitMediaFoundation(int fps, int bitrateBps)
    {
        ThrowIfFailed(MFStartup(MfVersion, 0), "MFStartup");
        _mfStarted = true;

        var type = Type.GetTypeFromCLSID(ClsidCmsH264EncoderMft)
            ?? throw new InvalidOperationException("Failed to resolve CLSID_CMSH264EncoderMFT");
        _mft = (IMFTransform)(Activator.CreateInstance(type)
            ?? throw new InvalidOperationException("Failed to create MS H.264 MFT"));

        _codecApi = _mft as ICodecAPI;
        if (_codecApi != null)
        {
            TrySetCodecBool(_codecApi, CodecApiAvLowLatencyMode, true);
            TrySetCodecUInt(_codecApi, CodecApiAvEncMpvDefaultBPictureCount, 0);
            TrySetCodecUInt(_codecApi, CodecApiAvEncCommonRateControlMode, 3); // CBR / VBR unconstrained cleanly
        }

        ThrowIfFailed(MFCreateMediaType(out var outType), "MFCreateMediaType out");
        try
        {
            outType.SetGUID(MfMtMajorType, MfMediaTypeVideo);
            outType.SetGUID(MfMtSubtype, MfVideoFormatH264);
            outType.SetUINT32(MfMtAvgBitrate, (uint)bitrateBps);
            outType.SetUINT64(MfMtFrameSize, PackUInt32Pair((uint)_width, (uint)_height));
            outType.SetUINT64(MfMtFrameRate, PackUInt32Pair((uint)fps, 1));
            outType.SetUINT32(MfMtInterlaceMode, 2); // Progressive
            outType.SetUINT64(MfMtPixelAspectRatio, PackUInt32Pair(1, 1));
            outType.SetUINT32(MfMtMpeg2Profile, 66); // Constrained Baseline
            ThrowIfFailed(_mft.SetOutputType(0, outType, 0), "SetOutputType H264");
        }
        finally
        {
            Marshal.ReleaseComObject(outType);
        }

        ThrowIfFailed(MFCreateMediaType(out var inType), "MFCreateMediaType in");
        try
        {
            inType.SetGUID(MfMtMajorType, MfMediaTypeVideo);
            inType.SetGUID(MfMtSubtype, MfVideoFormatNv12);
            inType.SetUINT64(MfMtFrameSize, PackUInt32Pair((uint)_width, (uint)_height));
            inType.SetUINT64(MfMtFrameRate, PackUInt32Pair((uint)fps, 1));
            inType.SetUINT32(MfMtInterlaceMode, 2);
            inType.SetUINT64(MfMtPixelAspectRatio, PackUInt32Pair(1, 1));
            ThrowIfFailed(_mft.SetInputType(0, inType, 0), "SetInputType NV12");
        }
        finally
        {
            Marshal.ReleaseComObject(inType);
        }

        ThrowIfFailed(_mft.ProcessMessage(0x10000000 /* MFT_MESSAGE_NOTIFY_BEGIN_STREAMING */, IntPtr.Zero), "BeginStreaming");
        ThrowIfFailed(_mft.ProcessMessage(0x10000003 /* MFT_MESSAGE_NOTIFY_START_OF_STREAM */, IntPtr.Zero), "StartOfStream");
    }

    /// <summary>
    /// Captures the specified screen bounds, converts BGRA -> NV12, and returns encoded Annex-B H.264 bytes.
    /// </summary>
    public byte[]? CaptureAndEncode(Rectangle captureBounds)
    {
        if (_mft == null) return null;

        try
        {
            if (captureBounds.Width == _width && captureBounds.Height == _height)
            {
                _captureGraphics.CopyFromScreen(captureBounds.X, captureBounds.Y, 0, 0, captureBounds.Size, CopyPixelOperation.SourceCopy);
            }
            else
            {
                using var raw = new Bitmap(captureBounds.Width, captureBounds.Height, PixelFormat.Format32bppArgb);
                using (var g = Graphics.FromImage(raw))
                {
                    g.CopyFromScreen(captureBounds.X, captureBounds.Y, 0, 0, captureBounds.Size, CopyPixelOperation.SourceCopy);
                }
                _captureGraphics.DrawImage(raw, 0, 0, _width, _height);
            }
            _hasCapturedFrame = true;
        }
        catch (System.ComponentModel.Win32Exception ex)
        {
            if (!_warnedCaptureFallback)
            {
                _warnedCaptureFallback = true;
                Console.WriteLine($"[WARN] Desktop screen capture unavailable ({ex.Message}). Run from an interactive Windows desktop terminal (not a background runner) to mirror your live screen.");
            }
            // Expected on lock screen, UAC secure desktop, or non-interactive sessions.
            // Preserve last frame if available, or render a valid standby frame so H.264 stays live.
            if (!_hasCapturedFrame)
            {
                DrawStandbyFrame();
            }
        }

        ConvertBitmapToNv12(_captureBmp, _nv12Buffer, _width, _height);

        if (_forceKeyframe && _codecApi != null)
        {
            _forceKeyframe = false;
            TrySetCodecUInt(_codecApi, CodecApiAvEncVideoForceKeyFrame, 1);
        }

        var frameDuration100Ns = 10_000_000L / _fps;
        var sampleTime100Ns = _frameIndex++ * frameDuration100Ns;

        ThrowIfFailed(MFCreateSample(out var sample), "MFCreateSample");
        try
        {
            ThrowIfFailed(MFCreateMemoryBuffer((uint)_nv12Size, out var mediaBuffer), "MFCreateMemoryBuffer");
            try
            {
                ThrowIfFailed(mediaBuffer.Lock(out var ptr, out _, out _), "Lock input buffer");
                try
                {
                    Marshal.Copy(_nv12Buffer, 0, ptr, _nv12Size);
                }
                finally
                {
                    mediaBuffer.Unlock();
                }
                ThrowIfFailed(mediaBuffer.SetCurrentLength((uint)_nv12Size), "SetCurrentLength");
                ThrowIfFailed(sample.AddBuffer(mediaBuffer), "AddBuffer");
            }
            finally
            {
                Marshal.ReleaseComObject(mediaBuffer);
            }

            sample.SetSampleTime(sampleTime100Ns);
            sample.SetSampleDuration(frameDuration100Ns);

            var hrIn = _mft.ProcessInput(0, sample, 0);
            if (hrIn < 0) ThrowIfFailed(hrIn, "ProcessInput");
        }
        finally
        {
            Marshal.ReleaseComObject(sample);
        }

        return DrainOutput();
    }

    private byte[]? DrainOutput()
    {
        if (_mft == null) return null;
        ThrowIfFailed(_mft.GetOutputStreamInfo(0, out var outInfo), "GetOutputStreamInfo");
        var providesSamples = (outInfo.dwFlags & 0x00000100 /* MFT_OUTPUT_STREAM_PROVIDES_SAMPLES */) != 0;

        using var ms = new MemoryStream();
        while (true)
        {
            var dataBuf = new MFT_OUTPUT_DATA_BUFFER();
            IMFSample? allocSample = null;
            IMFMediaBuffer? allocBuf = null;

            if (!providesSamples)
            {
                ThrowIfFailed(MFCreateSample(out allocSample), "MFCreateSample out");
                var outSize = Math.Max(outInfo.cbSize, (uint)(_width * _height));
                ThrowIfFailed(MFCreateMemoryBuffer(outSize, out allocBuf), "MFCreateMemoryBuffer out");
                allocSample.AddBuffer(allocBuf);
                dataBuf.pSample = Marshal.GetIUnknownForObject(allocSample);
            }

            try
            {
                var hr = _mft.ProcessOutput(0, 1, ref dataBuf, out _);
                if (hr == MfETransformNeedMoreInput)
                {
                    break;
                }
                if (hr == MfETransformStreamChange)
                {
                    if (_mft.GetOutputAvailableType(0, 0, out var newType) >= 0)
                    {
                        _mft.SetOutputType(0, newType, 0);
                        Marshal.ReleaseComObject(newType);
                    }
                    continue;
                }
                if (hr < 0)
                {
                    ThrowIfFailed(hr, "ProcessOutput");
                }

                if (dataBuf.pSample != IntPtr.Zero)
                {
                    var outSample = (IMFSample)Marshal.GetObjectForIUnknown(dataBuf.pSample);
                    try
                    {
                        ThrowIfFailed(outSample.ConvertToContiguousBuffer(out var contBuf), "ConvertToContiguousBuffer");
                        try
                        {
                            ThrowIfFailed(contBuf.Lock(out var outPtr, out _, out var curLen), "Lock output");
                            try
                            {
                                if (curLen > 0)
                                {
                                    var chunk = new byte[curLen];
                                    Marshal.Copy(outPtr, chunk, 0, (int)curLen);
                                    ms.Write(chunk);
                                }
                            }
                            finally
                            {
                                contBuf.Unlock();
                            }
                        }
                        finally
                        {
                            Marshal.ReleaseComObject(contBuf);
                        }
                    }
                    finally
                    {
                        Marshal.ReleaseComObject(outSample);
                    }
                }
            }
            finally
            {
                if (dataBuf.pSample != IntPtr.Zero) Marshal.Release(dataBuf.pSample);
                if (dataBuf.pEvents != IntPtr.Zero) Marshal.Release(dataBuf.pEvents);
                if (allocBuf != null) Marshal.ReleaseComObject(allocBuf);
                if (allocSample != null) Marshal.ReleaseComObject(allocSample);
            }
        }

        return ms.Length > 0 ? ms.ToArray() : null;
    }

    private void DrawStandbyFrame()
    {
        _captureGraphics.Clear(Color.FromArgb(14, 23, 42));
        using var accentBrush = new SolidBrush(Color.FromArgb(56, 189, 248));
        using var textBrush = new SolidBrush(Color.FromArgb(241, 245, 249));
        using var subBrush = new SolidBrush(Color.FromArgb(148, 163, 184));
        using var titleFont = new Font("Segoe UI", 28, FontStyle.Bold);
        using var subFont = new Font("Segoe UI", 16, FontStyle.Regular);
        _captureGraphics.DrawString("SecondScreen USB — Desktop Capture Unavailable", titleFont, textBrush, 80, _height / 2f - 70);
        _captureGraphics.DrawString("Unlock Windows or run from an interactive VS Code / Windows Terminal.", subFont, subBrush, 80, _height / 2f - 18);
        var barX = (int)((_frameIndex * 18) % Math.Max(1, _width - 360));
        _captureGraphics.FillRectangle(accentBrush, barX, _height / 2 + 40, 360, 10);
    }

    private static unsafe void ConvertBitmapToNv12(Bitmap bmp, byte[] nv12, int width, int height)
    {
        var rect = new Rectangle(0, 0, width, height);
        var data = bmp.LockBits(rect, ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
        try
        {
            var srcBase = (byte*)data.Scan0;
            var stride = data.Stride;
            fixed (byte* dstBase = nv12)
            {
                var uvBase = dstBase + (width * height);
                for (var y = 0; y < height; y++)
                {
                    var srcRow = srcBase + (y * stride);
                    var yRow = dstBase + (y * width);
                    var evenY = (y & 1) == 0;
                    var uvRow = evenY ? uvBase + ((y >> 1) * width) : null;

                    for (var x = 0; x < width; x++)
                    {
                        var b = srcRow[x * 4 + 0];
                        var g = srcRow[x * 4 + 1];
                        var r = srcRow[x * 4 + 2];

                        // BT.601 studio swing Y
                        var luma = ((66 * r + 129 * g + 25 * b + 128) >> 8) + 16;
                        yRow[x] = (byte)Math.Clamp(luma, 0, 255);

                        if (evenY && (x & 1) == 0)
                        {
                            var u = ((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128;
                            var v = ((112 * r - 94 * g - 18 * b + 128) >> 8) + 128;
                            uvRow![x + 0] = (byte)Math.Clamp(u, 0, 255);
                            uvRow[x + 1] = (byte)Math.Clamp(v, 0, 255);
                        }
                    }
                }
            }
        }
        finally
        {
            bmp.UnlockBits(data);
        }
    }

    private static ulong PackUInt32Pair(uint high, uint low) => ((ulong)high << 32) | low;

    private static void TrySetCodecBool(ICodecAPI api, Guid prop, bool val)
    {
        try
        {
            object v = val;
            api.SetValue(prop, ref v);
        }
        catch { }
    }

    private static void TrySetCodecUInt(ICodecAPI api, Guid prop, uint val)
    {
        try
        {
            object v = val;
            api.SetValue(prop, ref v);
        }
        catch { }
    }

    private static void ThrowIfFailed(int hr, string op)
    {
        if (hr < 0)
        {
            throw new COMException($"MediaFoundation {op} failed: 0x{hr:X8}", hr);
        }
    }

    public void Dispose()
    {
        if (_mft != null)
        {
            try { _mft.ProcessMessage(0x00000001 /* MFT_MESSAGE_NOTIFY_END_OF_STREAM */, IntPtr.Zero); } catch { }
            try { Marshal.ReleaseComObject(_mft); } catch { }
            _mft = null;
            _codecApi = null;
        }
        if (_mfStarted)
        {
            try { MFShutdown(); } catch { }
            _mfStarted = false;
        }
        _captureGraphics.Dispose();
        _captureBmp.Dispose();
    }

    [DllImport("mfplat.dll")]
    private static extern int MFStartup(uint version, uint dwFlags);

    [DllImport("mfplat.dll")]
    private static extern int MFShutdown();

    [DllImport("mfplat.dll")]
    private static extern int MFCreateMediaType(out IMFMediaType ppMFType);

    [DllImport("mfplat.dll")]
    private static extern int MFCreateSample(out IMFSample ppIMFSample);

    [DllImport("mfplat.dll")]
    private static extern int MFCreateMemoryBuffer(uint cbMaxLength, out IMFMediaBuffer ppBuffer);

    [StructLayout(LayoutKind.Sequential)]
    private struct MFT_OUTPUT_STREAM_INFO
    {
        public uint dwFlags;
        public uint cbSize;
        public uint cbAlignment;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MFT_OUTPUT_DATA_BUFFER
    {
        public uint dwStreamID;
        public IntPtr pSample;
        public uint dwStatus;
        public IntPtr pEvents;
    }

    [ComImport, Guid("2cd2d921-c447-44a7-a13c-4adabfc247e3"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMFAttributes
    {
        [PreserveSig] int GetItem(in Guid guidKey, IntPtr pValue);
        [PreserveSig] int GetItemType(in Guid guidKey, out int pType);
        [PreserveSig] int CompareItem(in Guid guidKey, IntPtr value, out bool pbResult);
        [PreserveSig] int Compare(IMFAttributes pTheirs, int matchType, out bool pbResult);
        [PreserveSig] int GetUINT32(in Guid guidKey, out uint punValue);
        [PreserveSig] int GetUINT64(in Guid guidKey, out ulong punValue);
        [PreserveSig] int GetDouble(in Guid guidKey, out double pfValue);
        [PreserveSig] int GetGUID(in Guid guidKey, out Guid pguidValue);
        [PreserveSig] int GetStringLength(in Guid guidKey, out uint pcchLength);
        [PreserveSig] int GetString(in Guid guidKey, IntPtr pwszValue, uint cchBufSize, out uint pcchLength);
        [PreserveSig] int GetAllocatedString(in Guid guidKey, out IntPtr ppwszValue, out uint pcchLength);
        [PreserveSig] int GetBlobSize(in Guid guidKey, out uint pcbBlobSize);
        [PreserveSig] int GetBlob(in Guid guidKey, IntPtr pBuf, uint cbBufSize, out uint pcbBlobSize);
        [PreserveSig] int GetAllocatedBlob(in Guid guidKey, out IntPtr ppBuf, out uint pcbSize);
        [PreserveSig] int GetUnknown(in Guid guidKey, in Guid riid, out IntPtr ppv);
        [PreserveSig] int SetItem(in Guid guidKey, IntPtr value);
        [PreserveSig] int DeleteItem(in Guid guidKey);
        [PreserveSig] int DeleteAllItems();
        [PreserveSig] int SetUINT32(in Guid guidKey, uint unValue);
        [PreserveSig] int SetUINT64(in Guid guidKey, ulong unValue);
        [PreserveSig] int SetDouble(in Guid guidKey, double fValue);
        [PreserveSig] int SetGUID(in Guid guidKey, in Guid guidValue);
        [PreserveSig] int SetString(in Guid guidKey, [MarshalAs(UnmanagedType.LPWStr)] string wszValue);
        [PreserveSig] int SetBlob(in Guid guidKey, IntPtr pBuf, uint cbBufSize);
        [PreserveSig] int SetUnknown(in Guid guidKey, [MarshalAs(UnmanagedType.IUnknown)] object pUnknown);
        [PreserveSig] int LockStore();
        [PreserveSig] int UnlockStore();
        [PreserveSig] int GetCount(out uint pcItems);
        [PreserveSig] int GetItemByIndex(uint unIndex, out Guid pguidKey, IntPtr pValue);
        [PreserveSig] int CopyAllItems(IMFAttributes pDest);
    }

    [ComImport, Guid("44ae0fa8-ea31-4109-8d2e-4cae4997c555"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMFMediaType
    {
        [PreserveSig] int GetItem(in Guid guidKey, IntPtr pValue);
        [PreserveSig] int GetItemType(in Guid guidKey, out int pType);
        [PreserveSig] int CompareItem(in Guid guidKey, IntPtr value, out bool pbResult);
        [PreserveSig] int Compare(IMFAttributes pTheirs, int matchType, out bool pbResult);
        [PreserveSig] int GetUINT32(in Guid guidKey, out uint punValue);
        [PreserveSig] int GetUINT64(in Guid guidKey, out ulong punValue);
        [PreserveSig] int GetDouble(in Guid guidKey, out double pfValue);
        [PreserveSig] int GetGUID(in Guid guidKey, out Guid pguidValue);
        [PreserveSig] int GetStringLength(in Guid guidKey, out uint pcchLength);
        [PreserveSig] int GetString(in Guid guidKey, IntPtr pwszValue, uint cchBufSize, out uint pcchLength);
        [PreserveSig] int GetAllocatedString(in Guid guidKey, out IntPtr ppwszValue, out uint pcchLength);
        [PreserveSig] int GetBlobSize(in Guid guidKey, out uint pcbBlobSize);
        [PreserveSig] int GetBlob(in Guid guidKey, IntPtr pBuf, uint cbBufSize, out uint pcbBlobSize);
        [PreserveSig] int GetAllocatedBlob(in Guid guidKey, out IntPtr ppBuf, out uint pcbSize);
        [PreserveSig] int GetUnknown(in Guid guidKey, in Guid riid, out IntPtr ppv);
        [PreserveSig] int SetItem(in Guid guidKey, IntPtr value);
        [PreserveSig] int DeleteItem(in Guid guidKey);
        [PreserveSig] int DeleteAllItems();
        [PreserveSig] int SetUINT32(in Guid guidKey, uint unValue);
        [PreserveSig] int SetUINT64(in Guid guidKey, ulong unValue);
        [PreserveSig] int SetDouble(in Guid guidKey, double fValue);
        [PreserveSig] int SetGUID(in Guid guidKey, in Guid guidValue);
        [PreserveSig] int SetString(in Guid guidKey, [MarshalAs(UnmanagedType.LPWStr)] string wszValue);
        [PreserveSig] int SetBlob(in Guid guidKey, IntPtr pBuf, uint cbBufSize);
        [PreserveSig] int SetUnknown(in Guid guidKey, [MarshalAs(UnmanagedType.IUnknown)] object pUnknown);
        [PreserveSig] int LockStore();
        [PreserveSig] int UnlockStore();
        [PreserveSig] int GetCount(out uint pcItems);
        [PreserveSig] int GetItemByIndex(uint unIndex, out Guid pguidKey, IntPtr pValue);
        [PreserveSig] int CopyAllItems(IMFAttributes pDest);
        [PreserveSig] int GetMajorType(out Guid pguidMajorType);
        [PreserveSig] int IsCompressedFormat(out bool pfCompressed);
        [PreserveSig] int IsEqual(IMFMediaType pIMediaType, out uint pdwFlags);
        [PreserveSig] int GetRepresentation(Guid guidRepresentation, out IntPtr ppvRepresentation);
        [PreserveSig] int FreeRepresentation(Guid guidRepresentation, IntPtr pvRepresentation);
    }

    [ComImport, Guid("045fa593-8799-42b8-bc8d-8968c6453507"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMFMediaBuffer
    {
        [PreserveSig] int Lock(out IntPtr ppbBuffer, out uint pcbMaxLength, out uint pcbCurrentLength);
        [PreserveSig] int Unlock();
        [PreserveSig] int GetCurrentLength(out uint pcbCurrentLength);
        [PreserveSig] int SetCurrentLength(uint cbCurrentLength);
        [PreserveSig] int GetMaxLength(out uint pcbMaxLength);
    }

    [ComImport, Guid("c40a00f2-b93a-4d80-ae8c-5a1c634f58e4"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMFSample
    {
        [PreserveSig] int GetItem(in Guid guidKey, IntPtr pValue);
        [PreserveSig] int GetItemType(in Guid guidKey, out int pType);
        [PreserveSig] int CompareItem(in Guid guidKey, IntPtr value, out bool pbResult);
        [PreserveSig] int Compare(IMFAttributes pTheirs, int matchType, out bool pbResult);
        [PreserveSig] int GetUINT32(in Guid guidKey, out uint punValue);
        [PreserveSig] int GetUINT64(in Guid guidKey, out ulong punValue);
        [PreserveSig] int GetDouble(in Guid guidKey, out double pfValue);
        [PreserveSig] int GetGUID(in Guid guidKey, out Guid pguidValue);
        [PreserveSig] int GetStringLength(in Guid guidKey, out uint pcchLength);
        [PreserveSig] int GetString(in Guid guidKey, IntPtr pwszValue, uint cchBufSize, out uint pcchLength);
        [PreserveSig] int GetAllocatedString(in Guid guidKey, out IntPtr ppwszValue, out uint pcchLength);
        [PreserveSig] int GetBlobSize(in Guid guidKey, out uint pcbBlobSize);
        [PreserveSig] int GetBlob(in Guid guidKey, IntPtr pBuf, uint cbBufSize, out uint pcbBlobSize);
        [PreserveSig] int GetAllocatedBlob(in Guid guidKey, out IntPtr ppBuf, out uint pcbSize);
        [PreserveSig] int GetUnknown(in Guid guidKey, in Guid riid, out IntPtr ppv);
        [PreserveSig] int SetItem(in Guid guidKey, IntPtr value);
        [PreserveSig] int DeleteItem(in Guid guidKey);
        [PreserveSig] int DeleteAllItems();
        [PreserveSig] int SetUINT32(in Guid guidKey, uint unValue);
        [PreserveSig] int SetUINT64(in Guid guidKey, ulong unValue);
        [PreserveSig] int SetDouble(in Guid guidKey, double fValue);
        [PreserveSig] int SetGUID(in Guid guidKey, in Guid guidValue);
        [PreserveSig] int SetString(in Guid guidKey, [MarshalAs(UnmanagedType.LPWStr)] string wszValue);
        [PreserveSig] int SetBlob(in Guid guidKey, IntPtr pBuf, uint cbBufSize);
        [PreserveSig] int SetUnknown(in Guid guidKey, [MarshalAs(UnmanagedType.IUnknown)] object pUnknown);
        [PreserveSig] int LockStore();
        [PreserveSig] int UnlockStore();
        [PreserveSig] int GetCount(out uint pcItems);
        [PreserveSig] int GetItemByIndex(uint unIndex, out Guid pguidKey, IntPtr pValue);
        [PreserveSig] int CopyAllItems(IMFAttributes pDest);
        [PreserveSig] int GetSampleFlags(out uint pdwSampleFlags);
        [PreserveSig] int SetSampleFlags(uint dwSampleFlags);
        [PreserveSig] int GetSampleTime(out long phnsSampleTime);
        [PreserveSig] int SetSampleTime(long hnsSampleTime);
        [PreserveSig] int GetSampleDuration(out long phnsSampleDuration);
        [PreserveSig] int SetSampleDuration(long hnsSampleDuration);
        [PreserveSig] int GetBufferCount(out uint pdwBufferCount);
        [PreserveSig] int GetBufferByIndex(uint dwIndex, out IMFMediaBuffer ppBuffer);
        [PreserveSig] int ConvertToContiguousBuffer(out IMFMediaBuffer ppBuffer);
        [PreserveSig] int AddBuffer(IMFMediaBuffer pBuffer);
        [PreserveSig] int RemoveBufferByIndex(uint dwIndex);
        [PreserveSig] int RemoveAllBuffers();
        [PreserveSig] int GetTotalLength(out uint pcbTotalLength);
        [PreserveSig] int CopyToBuffer(IntPtr pBuffer, uint cbBuffer);
    }

    [ComImport, Guid("bf94c121-5b05-4e6f-8000-ba598961414d"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMFTransform
    {
        [PreserveSig] int GetStreamLimits(out uint pdwInputMinimum, out uint pdwInputMaximum, out uint pdwOutputMinimum, out uint pdwOutputMaximum);
        [PreserveSig] int GetStreamCount(out uint pcInputStreams, out uint pcOutputStreams);
        [PreserveSig] int GetStreamIDs(uint dwInputIDArraySize, IntPtr pdwInputIDs, uint dwOutputIDArraySize, IntPtr pdwOutputIDs);
        [PreserveSig] int GetInputStreamInfo(uint dwInputStreamID, out ulong pStreamInfo);
        [PreserveSig] int GetOutputStreamInfo(uint dwOutputStreamID, out MFT_OUTPUT_STREAM_INFO pStreamInfo);
        [PreserveSig] int GetAttributes(out IMFAttributes pAttributes);
        [PreserveSig] int GetInputStreamAttributes(uint dwInputStreamID, out IMFAttributes pAttributes);
        [PreserveSig] int GetOutputStreamAttributes(uint dwOutputStreamID, out IMFAttributes pAttributes);
        [PreserveSig] int DeleteInputStream(uint dwStreamID);
        [PreserveSig] int AddInputStreams(uint cStreams, IntPtr adwStreamIDs);
        [PreserveSig] int GetInputAvailableType(uint dwInputStreamID, uint dwTypeIndex, out IMFMediaType ppType);
        [PreserveSig] int GetOutputAvailableType(uint dwOutputStreamID, uint dwTypeIndex, out IMFMediaType ppType);
        [PreserveSig] int SetInputType(uint dwInputStreamID, IMFMediaType pType, uint dwFlags);
        [PreserveSig] int SetOutputType(uint dwOutputStreamID, IMFMediaType pType, uint dwFlags);
        [PreserveSig] int GetInputCurrentType(uint dwInputStreamID, out IMFMediaType ppType);
        [PreserveSig] int GetOutputCurrentType(uint dwOutputStreamID, out IMFMediaType ppType);
        [PreserveSig] int GetInputStatus(uint dwInputStreamID, out uint pdwFlags);
        [PreserveSig] int GetOutputStatus(out uint pdwFlags);
        [PreserveSig] int GetOutputBounds(out long phnsLowerBound, out long phnsUpperBound);
        [PreserveSig] int ProcessEvent(uint dwInputStreamID, IntPtr pEvent);
        [PreserveSig] int ProcessMessage(uint eMessage, IntPtr ulParam);
        [PreserveSig] int ProcessInput(uint dwInputStreamID, IMFSample pSample, uint dwFlags);
        [PreserveSig] int ProcessOutput(uint dwFlags, uint cOutputBufferCount, ref MFT_OUTPUT_DATA_BUFFER pOutputSamples, out uint pdwStatus);
    }

    [ComImport, Guid("901db4c7-31ce-41a2-85dc-8fa0bf41b8da"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface ICodecAPI
    {
        [PreserveSig] int IsSupported(in Guid Api);
        [PreserveSig] int IsModifiable(in Guid Api);
        [PreserveSig] int GetParameterRange(in Guid Api, out object ValueMin, out object ValueMax, out object SteppingDelta);
        [PreserveSig] int GetParameterValues(in Guid Api, out IntPtr Values, out uint ValuesCount);
        [PreserveSig] int GetDefaultValue(in Guid Api, out object Value);
        [PreserveSig] int GetValue(in Guid Api, out object Value);
        [PreserveSig] int SetValue(in Guid Api, [In] ref object Value);
        [PreserveSig] int RegisterForEvent(in Guid Api, IntPtr userData);
        [PreserveSig] int UnregisterForEvent(in Guid Api);
        [PreserveSig] int SetAllDefaults();
        [PreserveSig] int SetValueWithNotify(in Guid Api, [In] ref object Value, out IntPtr ChangedParam, out uint ChangedParamCount);
        [PreserveSig] int SetAllDefaultsWithNotify(out IntPtr ChangedParam, out uint ChangedParamCount);
        [PreserveSig] int GetAllSettings(IntPtr pStream);
        [PreserveSig] int SetAllSettings(IntPtr pStream);
        [PreserveSig] int SetAllSettingsWithNotify(IntPtr pStream, out IntPtr ChangedParam, out uint ChangedParamCount);
    }
}
