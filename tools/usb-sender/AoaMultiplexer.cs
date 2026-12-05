using System.Buffers.Binary;

namespace SecondScreenUsbSender;

internal readonly record struct AoaFrame(byte Channel, byte Flags, byte[] Payload);

/// <summary>
/// Symmetric framed multiplexer ("SSU2") matching Android AoaMultiplexer.kt.
/// Header: [Magic "SSU2" (4B)] [Channel (1B)] [Flags (1B)] [Length BE (4B)] [Payload (NB)]
/// </summary>
internal static class AoaMultiplexer
{
    public const byte Magic0 = 0x53; // 'S'
    public const byte Magic1 = 0x53; // 'S'
    public const byte Magic2 = 0x55; // 'U'
    public const byte Magic3 = 0x32; // '2'
    public const int HeaderSize = 10;

    public const byte ChannelRtsp = 0x01;
    public const byte ChannelMedia = 0x02;
    public const byte ChannelUibc = 0x03;
    public const byte ChannelControl = 0x04;

    public const int MaxRtspBytes = 64 * 1024;
    public const int MaxMediaBytes = 1024 * 1024;
    public const int MaxUibcBytes = 16 * 1024;
    public const int MaxControlBytes = 4 * 1024;

    public static int MaxPayloadForChannel(byte channel) => channel switch
    {
        ChannelRtsp => MaxRtspBytes,
        ChannelMedia => MaxMediaBytes,
        ChannelUibc => MaxUibcBytes,
        ChannelControl => MaxControlBytes,
        _ => throw new IOException($"Unknown AOA channel 0x{channel:X2}")
    };

    public static byte[] EncodeFrame(byte channel, ReadOnlySpan<byte> payload, byte flags = 0x00)
    {
        var maxLen = MaxPayloadForChannel(channel);
        if (payload.Length > maxLen)
        {
            throw new IOException($"AOA channel 0x{channel:X2} payload {payload.Length} exceeds limit {maxLen}");
        }
        var buf = new byte[HeaderSize + payload.Length];
        buf[0] = Magic0;
        buf[1] = Magic1;
        buf[2] = Magic2;
        buf[3] = Magic3;
        buf[4] = channel;
        buf[5] = flags;
        BinaryPrimitives.WriteUInt32BigEndian(buf.AsSpan(6, 4), (uint)payload.Length);
        if (payload.Length > 0)
        {
            payload.CopyTo(buf.AsSpan(HeaderSize));
        }
        return buf;
    }

    public static async Task<AoaFrame?> ReadFrameAsync(Func<Memory<byte>, CancellationToken, ValueTask<int>> readFunc, CancellationToken ct)
    {
        var header = new byte[HeaderSize];
        var gotHeader = await ReadExactOrCleanEofAsync(readFunc, header, ct);
        if (!gotHeader) return null;

        if (header[0] != Magic0 || header[1] != Magic1 || header[2] != Magic2 || header[3] != Magic3)
        {
            throw new IOException($"Invalid SSU2 magic: {header[0]:X2} {header[1]:X2} {header[2]:X2} {header[3]:X2}");
        }

        var channel = header[4];
        var flags = header[5];
        var maxLen = MaxPayloadForChannel(channel);
        var rawLen = BinaryPrimitives.ReadUInt32BigEndian(header.AsSpan(6, 4));
        if (rawLen > (uint)maxLen)
        {
            throw new IOException($"AOA frame length {rawLen} exceeds channel cap {maxLen}");
        }

        var length = (int)rawLen;
        var payload = new byte[length];
        if (length > 0 && !await ReadExactBytesAsync(readFunc, payload, ct))
        {
            throw new EndOfStreamException($"Truncated SSU2 payload (expected {length} bytes)");
        }

        return new AoaFrame(channel, flags, payload);
    }

    private static async Task<bool> ReadExactOrCleanEofAsync(
        Func<Memory<byte>, CancellationToken, ValueTask<int>> readFunc,
        byte[] dst,
        CancellationToken ct)
    {
        var offset = 0;
        while (offset < dst.Length)
        {
            var n = await readFunc(dst.AsMemory(offset, dst.Length - offset), ct);
            if (n <= 0)
            {
                if (offset == 0) return false;
                throw new EndOfStreamException($"Truncated SSU2 header ({offset}/{dst.Length} bytes)");
            }
            offset += n;
        }
        return true;
    }

    private static async Task<bool> ReadExactBytesAsync(
        Func<Memory<byte>, CancellationToken, ValueTask<int>> readFunc,
        byte[] dst,
        CancellationToken ct)
    {
        var offset = 0;
        while (offset < dst.Length)
        {
            var n = await readFunc(dst.AsMemory(offset, dst.Length - offset), ct);
            if (n <= 0) return false;
            offset += n;
        }
        return true;
    }
}
