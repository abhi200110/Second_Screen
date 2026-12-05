using System.Buffers.Binary;

namespace SecondScreenUsbSender;

/// <summary>
/// Minimal MPEG-2 Transport Stream muxer packaging Annex-B H.264 frames into
/// 188-byte TS packets matching SecondScreen TsDemuxer expectations (PAT/PMT + PES 0x1011).
/// </summary>
internal sealed class MpegTsMuxer
{
    private const ushort PmtPid = 0x0100;
    private const ushort VideoPid = 0x1011;

    private byte _patCc;
    private byte _pmtCc;
    private byte _vidCc;

    public byte[] MuxVideoFrame(byte[] annexBData, long pts90Khz, bool includePsiTables)
    {
        using var ms = new MemoryStream(annexBData.Length + 1024);

        if (includePsiTables)
        {
            WritePat(ms);
            WritePmt(ms);
        }

        WriteVideoPes(ms, annexBData, pts90Khz);
        return ms.ToArray();
    }

    public static byte[] FrameForUsbTcp(byte[] tsBytes)
    {
        var framed = new byte[4 + tsBytes.Length];
        BinaryPrimitives.WriteInt32BigEndian(framed.AsSpan(0, 4), tsBytes.Length);
        Buffer.BlockCopy(tsBytes, 0, framed, 4, tsBytes.Length);
        return framed;
    }

    private void WritePat(MemoryStream ms)
    {
        Span<byte> pkt = stackalloc byte[188];
        pkt.Fill(0xFF);
        pkt[0] = 0x47;
        pkt[1] = 0x40;
        pkt[2] = 0x00;
        pkt[3] = (byte)(0x10 | (_patCc++ & 0x0F));

        // Pointer=0, table_id=0, section_len=13, ts_id=1, current=1, prog 1 -> PmtPid
        pkt[4] = 0x00;
        pkt[5] = 0x00;
        pkt[6] = 0xB0;
        pkt[7] = 13;
        pkt[8] = 0x00;
        pkt[9] = 0x01;
        pkt[10] = 0xC1;
        pkt[11] = 0x00;
        pkt[12] = 0x00;
        pkt[13] = 0x00;
        pkt[14] = 0x01;
        pkt[15] = (byte)(0xE0 | ((PmtPid >> 8) & 0x1F));
        pkt[16] = (byte)(PmtPid & 0xFF);
        WriteCrc32(pkt.Slice(5, 12), pkt.Slice(17, 4));

        ms.Write(pkt);
    }

    private void WritePmt(MemoryStream ms)
    {
        Span<byte> pkt = stackalloc byte[188];
        pkt.Fill(0xFF);
        pkt[0] = 0x47;
        pkt[1] = (byte)(0x40 | ((PmtPid >> 8) & 0x1F));
        pkt[2] = (byte)(PmtPid & 0xFF);
        pkt[3] = (byte)(0x10 | (_pmtCc++ & 0x0F));

        // 1 ES descriptor: stream_type=0x1B (H.264), PID=VideoPid (0x1011)
        const int sectionLen = 9 + 5 + 4;
        pkt[4] = 0x00;
        pkt[5] = 0x02;
        pkt[6] = (byte)(0xB0 | ((sectionLen >> 8) & 0x0F));
        pkt[7] = (byte)(sectionLen & 0xFF);
        pkt[8] = 0x00;
        pkt[9] = 0x01;
        pkt[10] = 0xC1;
        pkt[11] = 0x00;
        pkt[12] = 0x00;
        pkt[13] = (byte)(0xE0 | ((VideoPid >> 8) & 0x1F));
        pkt[14] = (byte)(VideoPid & 0xFF);
        pkt[15] = 0xF0;
        pkt[16] = 0x00;

        // Elementary stream info (H.264 = 0x1B)
        pkt[17] = 0x1B;
        pkt[18] = (byte)(0xE0 | ((VideoPid >> 8) & 0x1F));
        pkt[19] = (byte)(VideoPid & 0xFF);
        pkt[20] = 0xF0;
        pkt[21] = 0x00;

        WriteCrc32(pkt.Slice(5, 17), pkt.Slice(22, 4));

        ms.Write(pkt);
    }

    private static void WriteCrc32(ReadOnlySpan<byte> sectionData, Span<byte> dest)
    {
        uint crc = 0xFFFFFFFFu;
        foreach (var b in sectionData)
        {
            crc ^= (uint)b << 24;
            for (var bit = 0; bit < 8; bit++)
            {
                crc = (crc & 0x80000000u) != 0 ? (crc << 1) ^ 0x04C11DB7u : (crc << 1);
            }
        }
        BinaryPrimitives.WriteUInt32BigEndian(dest, crc);
    }

    private void WriteVideoPes(MemoryStream ms, byte[] annexBData, long pts90Khz)
    {
        // Build 14-byte PES header (PTS present, unbounded video PES length = 0)
        Span<byte> pesHeader = stackalloc byte[14];
        pesHeader[0] = 0x00;
        pesHeader[1] = 0x00;
        pesHeader[2] = 0x01;
        pesHeader[3] = 0xE0;
        pesHeader[4] = 0x00;
        pesHeader[5] = 0x00;
        pesHeader[6] = 0x80;
        pesHeader[7] = 0x80; // PTS flag
        pesHeader[8] = 0x05; // PTS header len
        pesHeader[9] = (byte)(0x21 | (((pts90Khz >> 30) & 0x07) << 1));
        pesHeader[10] = (byte)((pts90Khz >> 22) & 0xFF);
        pesHeader[11] = (byte)(0x01 | (((pts90Khz >> 15) & 0x07) << 1));
        pesHeader[12] = (byte)((pts90Khz >> 7) & 0xFF);
        pesHeader[13] = (byte)(0x01 | ((pts90Khz & 0x7F) << 1));

        var totalPesLen = pesHeader.Length + annexBData.Length;
        var pos = 0;
        var first = true;
        Span<byte> pkt = stackalloc byte[188];

        while (pos < totalPesLen)
        {
            var remaining = totalPesLen - pos;
            var take = Math.Min(184, remaining);

            pkt[0] = 0x47;
            pkt[1] = (byte)((first ? 0x40 : 0x00) | ((VideoPid >> 8) & 0x1F));
            pkt[2] = (byte)(VideoPid & 0xFF);

            int payloadOffset;
            if (take < 184)
            {
                var adaptTotal = 184 - take;
                pkt[3] = (byte)(0x30 | (_vidCc++ & 0x0F));
                if (adaptTotal == 1)
                {
                    pkt[4] = 0x00;
                }
                else
                {
                    pkt[4] = (byte)(adaptTotal - 1);
                    pkt[5] = 0x00;
                    pkt.Slice(6, adaptTotal - 2).Fill(0xFF);
                }
                payloadOffset = 4 + adaptTotal;
            }
            else
            {
                pkt[3] = (byte)(0x10 | (_vidCc++ & 0x0F));
                payloadOffset = 4;
            }

            var written = 0;
            if (pos < pesHeader.Length)
            {
                var hdrCopy = Math.Min(take, pesHeader.Length - pos);
                pesHeader.Slice(pos, hdrCopy).CopyTo(pkt.Slice(payloadOffset, hdrCopy));
                written += hdrCopy;
                pos += hdrCopy;
            }

            if (written < take)
            {
                var dataOffset = pos - pesHeader.Length;
                var dataCopy = take - written;
                annexBData.AsSpan(dataOffset, dataCopy).CopyTo(pkt.Slice(payloadOffset + written, dataCopy));
                pos += dataCopy;
            }

            ms.Write(pkt);
            first = false;
        }
    }
}
