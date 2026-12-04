using System.Diagnostics;

namespace SecondScreenUsbSender;

/// <summary>
/// Manages ADB executable discovery and USB port forwarding tunnels:
/// - adb forward tcp:7236 tcp:7236  (RTSP control channel)
/// - adb forward tcp:19001 tcp:19001 (Framed MPEG-TS video/audio stream)
/// - adb reverse tcp:50000 tcp:50000 (Reverse UIBC touch/mouse/stylus channel)
/// </summary>
internal static class AdbBridge
{
    public static string? FindAdbExecutable()
    {
        var localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        var sdkAdb = Path.Combine(localAppData, "Android", "Sdk", "platform-tools", "adb.exe");
        if (File.Exists(sdkAdb))
        {
            return sdkAdb;
        }

        var pathDirs = (Environment.GetEnvironmentVariable("PATH") ?? string.Empty).Split(Path.PathSeparator);
        foreach (var dir in pathDirs)
        {
            if (string.IsNullOrWhiteSpace(dir)) continue;
            var candidate = Path.Combine(dir.Trim(), "adb.exe");
            if (File.Exists(candidate))
            {
                return candidate;
            }
        }
        return null;
    }

    public static List<string> ListConnectedDeviceSerials(string adbPath)
    {
        var result = RunAdb(adbPath, "devices");
        var serials = new List<string>();
        foreach (var rawLine in result.StdOut.Split('\n', StringSplitOptions.RemoveEmptyEntries))
        {
            var line = rawLine.Trim();
            if (line.StartsWith("List of devices", StringComparison.OrdinalIgnoreCase)) continue;
            var parts = line.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
            if (parts.Length >= 2 && parts[1] == "device")
            {
                serials.Add(parts[0]);
            }
        }
        return serials;
    }

    public static void SetupUsbTunnels(string adbPath, string? serial, int rtspPort = 7236, int mediaPort = 19001, int uibcPort = 50000)
    {
        var prefix = string.IsNullOrWhiteSpace(serial) ? string.Empty : $"-s {serial} ";
        EnsureSuccess(adbPath, $"{prefix}forward tcp:{rtspPort} tcp:{rtspPort}");
        EnsureSuccess(adbPath, $"{prefix}forward tcp:{mediaPort} tcp:{mediaPort}");
        EnsureSuccess(adbPath, $"{prefix}reverse tcp:{uibcPort} tcp:{uibcPort}");
    }

    public static void RemoveUsbTunnels(string adbPath, string? serial, int rtspPort = 7236, int mediaPort = 19001, int uibcPort = 50000)
    {
        var prefix = string.IsNullOrWhiteSpace(serial) ? string.Empty : $"-s {serial} ";
        TryRunAdb(adbPath, $"{prefix}forward --remove tcp:{rtspPort}");
        TryRunAdb(adbPath, $"{prefix}forward --remove tcp:{mediaPort}");
        TryRunAdb(adbPath, $"{prefix}reverse --remove tcp:{uibcPort}");
    }

    private static void EnsureSuccess(string adbPath, string args)
    {
        var res = RunAdb(adbPath, args);
        if (res.ExitCode != 0)
        {
            throw new InvalidOperationException($"adb {args} failed (exit {res.ExitCode}): {res.StdErr} {res.StdOut}".Trim());
        }
    }

    private static void TryRunAdb(string adbPath, string args)
    {
        try { RunAdb(adbPath, args); } catch { }
    }

    private static (int ExitCode, string StdOut, string StdErr) RunAdb(string adbPath, string args)
    {
        using var proc = new Process
        {
            StartInfo = new ProcessStartInfo
            {
                FileName = adbPath,
                Arguments = args,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            }
        };
        proc.Start();
        var stdout = proc.StandardOutput.ReadToEnd();
        var stderr = proc.StandardError.ReadToEnd();
        proc.WaitForExit(5000);
        return (proc.ExitCode, stdout, stderr);
    }
}
