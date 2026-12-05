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
        EnsureSuccess(adbPath, BuildAdbArgs(serial, "forward", $"tcp:{rtspPort}", $"tcp:{rtspPort}"));
        EnsureSuccess(adbPath, BuildAdbArgs(serial, "forward", $"tcp:{mediaPort}", $"tcp:{mediaPort}"));
        EnsureSuccess(adbPath, BuildAdbArgs(serial, "reverse", $"tcp:{uibcPort}", $"tcp:{uibcPort}"));
    }

    public static void RemoveUsbTunnels(string adbPath, string? serial, int rtspPort = 7236, int mediaPort = 19001, int uibcPort = 50000)
    {
        TryRunAdb(adbPath, BuildAdbArgs(serial, "forward", "--remove", $"tcp:{rtspPort}"));
        TryRunAdb(adbPath, BuildAdbArgs(serial, "forward", "--remove", $"tcp:{mediaPort}"));
        TryRunAdb(adbPath, BuildAdbArgs(serial, "reverse", "--remove", $"tcp:{uibcPort}"));
    }

    private static string[] BuildAdbArgs(string? serial, params string[] rest)
    {
        if (string.IsNullOrWhiteSpace(serial)) return rest;
        var list = new string[2 + rest.Length];
        list[0] = "-s";
        list[1] = serial;
        Array.Copy(rest, 0, list, 2, rest.Length);
        return list;
    }

    private static void EnsureSuccess(string adbPath, string[] args)
    {
        var res = RunAdb(adbPath, args);
        if (res.ExitCode != 0)
        {
            throw new InvalidOperationException($"adb {string.Join(' ', args)} failed (exit {res.ExitCode}): {res.StdErr} {res.StdOut}".Trim());
        }
    }

    private static void TryRunAdb(string adbPath, string[] args)
    {
        try { RunAdb(adbPath, args); } catch { }
    }

    private static (int ExitCode, string StdOut, string StdErr) RunAdb(string adbPath, params string[] args)
    {
        var psi = new ProcessStartInfo
        {
            FileName = adbPath,
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            CreateNoWindow = true
        };
        foreach (var arg in args) psi.ArgumentList.Add(arg);

        using var proc = new Process { StartInfo = psi };
        proc.Start();
        var stdoutTask = proc.StandardOutput.ReadToEndAsync();
        var stderrTask = proc.StandardError.ReadToEndAsync();
        if (!proc.WaitForExit(5000))
        {
            try { proc.Kill(entireProcessTree: true); } catch { }
            throw new TimeoutException($"adb timed out after 5000ms: {string.Join(' ', args)}");
        }
        Task.WaitAll(new Task[] { stdoutTask, stderrTask }, 1000);
        return (proc.ExitCode, stdoutTask.Result, stderrTask.Result);
    }
}
