using System.Drawing;
using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;
using System.Windows.Forms;
using Microsoft.Win32;

namespace SecondScreenUsbSender;

/// <summary>
/// Windows System Tray auto-connector running NotifyIcon on a dedicated STA thread.
/// Watches for Android devices over AOA WinUSB, USB Tethering (RNDIS/NCM), or ADB
/// and launches/recovers mirror sessions automatically with zero terminal commands.
/// </summary>
internal static class TrayWatchRunner
{
    private const string MutexName = "Local\\SecondScreenUsbSenderTray";
    private const string RunRegistrySubKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RunValueName = "SecondScreenUsbSender";

    public static async Task<int> RunAsync(SenderOptions initialOptions)
    {
        using var singleInstance = new Mutex(false, MutexName, out var createdNew);
        if (!createdNew)
        {
            Console.WriteLine("[Tray] SecondScreen USB Sender Tray is already running.");
            return 0;
        }

        using var appCts = new CancellationTokenSource();
        CancellationTokenSource? sessionCts = null;
        var stateLock = new object();
        var options = initialOptions;
        var paused = false;
        var retryNowSignal = new SemaphoreSlim(0, 1);

        Control? uiInvoker = null;
        NotifyIcon? notifyIcon = null;
        ToolStripMenuItem? statusMenuItem = null;
        ToolStripMenuItem? disconnectItem = null;
        ToolStripMenuItem? pauseResumeItem = null;
        var staReady = new ManualResetEventSlim(false);
        Exception? staStartupError = null;

        void PostUi(Action action)
        {
            var ctrl = uiInvoker;
            if (ctrl == null || ctrl.IsDisposed || !ctrl.IsHandleCreated) return;
            try
            {
                ctrl.BeginInvoke(action);
            }
            catch { }
        }

        void UpdateUiState(string statusText, string tooltipText, bool streaming)
        {
            PostUi(() =>
            {
                if (notifyIcon != null)
                {
                    notifyIcon.Text = tooltipText.Length <= 63 ? tooltipText : tooltipText[..63];
                }
                if (statusMenuItem != null)
                {
                    statusMenuItem.Text = $"Status: {statusText}";
                }
                if (disconnectItem != null)
                {
                    disconnectItem.Enabled = streaming;
                }
                if (pauseResumeItem != null)
                {
                    bool isCurrentlyPaused;
                    lock (stateLock) { isCurrentlyPaused = paused; }
                    pauseResumeItem.Text = isCurrentlyPaused ? "Resume Auto-Connect" : "Pause Auto-Connect";
                }
            });
        }

        void TriggerImmediateRetry()
        {
            lock (stateLock)
            {
                paused = false;
            }
            try { retryNowSignal.Release(); } catch (SemaphoreFullException) { }
        }

        void CancelActiveSession(bool pauseAuto)
        {
            lock (stateLock)
            {
                if (pauseAuto) paused = true;
                try { sessionCts?.Cancel(); } catch { }
            }
        }

        var staThread = new Thread(() =>
        {
            Icon? ownedIcon = null;
            IntPtr hIcon = IntPtr.Zero;
            try
            {
                Application.SetHighDpiMode(HighDpiMode.PerMonitorV2);
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);

                uiInvoker = new Control();
                _ = uiInvoker.Handle;

                hIcon = CreateTrayIconHandle();
                ownedIcon = Icon.FromHandle(hIcon);

                var menu = new ContextMenuStrip();
                statusMenuItem = new ToolStripMenuItem("Status: Watching USB...") { Enabled = false };
                var connectNowItem = new ToolStripMenuItem("Connect / Retry Now", null, (_, _) => TriggerImmediateRetry());
                disconnectItem = new ToolStripMenuItem("Disconnect Session", null, (_, _) => CancelActiveSession(pauseAuto: true))
                {
                    Enabled = false
                };
                pauseResumeItem = new ToolStripMenuItem("Pause Auto-Connect", null, (_, _) =>
                {
                    lock (stateLock)
                    {
                        paused = !paused;
                        if (paused)
                        {
                            try { sessionCts?.Cancel(); } catch { }
                        }
                        else
                        {
                            try { retryNowSignal.Release(); } catch (SemaphoreFullException) { }
                        }
                    }
                    UpdateUiState(paused ? "Paused" : "Watching USB...", "SecondScreen USB Sender", false);
                });

                var modeMenu = new ToolStripMenuItem("Transport Mode");
                void AddModeItem(string label, string modeValue)
                {
                    var item = new ToolStripMenuItem(label) { Checked = options.Mode == modeValue };
                    item.Click += (_, _) =>
                    {
                        lock (stateLock)
                        {
                            options = options with { Mode = modeValue };
                            foreach (ToolStripMenuItem child in modeMenu.DropDownItems)
                            {
                                child.Checked = ReferenceEquals(child, item);
                            }
                            try { sessionCts?.Cancel(); } catch { }
                        }
                        TriggerImmediateRetry();
                    };
                    modeMenu.DropDownItems.Add(item);
                }
                AddModeItem("Auto (AOA -> Tether -> ADB)", "auto");
                AddModeItem("Driverless AOA (WinUSB)", "aoa");
                AddModeItem("USB Tethering (RNDIS/NCM)", "tether");
                AddModeItem("ADB Tunnel", "adb");

                var resMenu = new ToolStripMenuItem("Resolution");
                void AddResItem(string label, int w, int h)
                {
                    var item = new ToolStripMenuItem(label) { Checked = options.Width == w && options.Height == h };
                    item.Click += (_, _) =>
                    {
                        lock (stateLock)
                        {
                            options = options with { Width = w, Height = h };
                            foreach (ToolStripMenuItem child in resMenu.DropDownItems)
                            {
                                child.Checked = ReferenceEquals(child, item);
                            }
                            try { sessionCts?.Cancel(); } catch { }
                        }
                        TriggerImmediateRetry();
                    };
                    resMenu.DropDownItems.Add(item);
                }
                AddResItem("1920x1080 (Full HD)", 1920, 1080);
                AddResItem("3000x2120 (OnePlus Pad 2 3K)", 3000, 2120);
                AddResItem("1920x1200 (16:10)", 1920, 1200);

                var startupItem = new ToolStripMenuItem("Run at Windows Sign-In")
                {
                    Checked = IsRunAtStartupEnabled(),
                    CheckOnClick = true
                };
                startupItem.CheckedChanged += (_, _) =>
                {
                    SenderOptions snapshot;
                    lock (stateLock) { snapshot = options; }
                    SetRunAtStartup(startupItem.Checked, snapshot);
                    startupItem.Checked = IsRunAtStartupEnabled();
                };

                var exitItem = new ToolStripMenuItem("Exit", null, (_, _) =>
                {
                    CancelActiveSession(pauseAuto: true);
                    appCts.Cancel();
                    if (notifyIcon != null) notifyIcon.Visible = false;
                    Application.ExitThread();
                });

                menu.Items.Add(statusMenuItem);
                menu.Items.Add(new ToolStripSeparator());
                menu.Items.Add(connectNowItem);
                menu.Items.Add(disconnectItem);
                menu.Items.Add(pauseResumeItem);
                menu.Items.Add(new ToolStripSeparator());
                menu.Items.Add(modeMenu);
                menu.Items.Add(resMenu);
                menu.Items.Add(startupItem);
                menu.Items.Add(new ToolStripSeparator());
                menu.Items.Add(exitItem);

                notifyIcon = new NotifyIcon
                {
                    Icon = ownedIcon,
                    Text = "SecondScreen USB Sender — Watching USB",
                    ContextMenuStrip = menu,
                    Visible = true
                };
                notifyIcon.DoubleClick += (_, _) => TriggerImmediateRetry();

                staReady.Set();
                Application.Run();
            }
            catch (Exception ex)
            {
                staStartupError = ex;
                staReady.Set();
            }
            finally
            {
                if (notifyIcon != null)
                {
                    notifyIcon.Visible = false;
                    notifyIcon.Dispose();
                }
                ownedIcon?.Dispose();
                if (hIcon != IntPtr.Zero)
                {
                    DestroyIcon(hIcon);
                }
                uiInvoker?.Dispose();
            }
        });
        staThread.SetApartmentState(ApartmentState.STA);
        staThread.IsBackground = false;
        staThread.Start();

        staReady.Wait();
        if (staStartupError != null)
        {
            Console.Error.WriteLine($"[Tray] Failed to start UI thread: {staStartupError.Message}");
            return 1;
        }

        ConsoleCancelEventHandler ctrlCHandler = (_, e) =>
        {
            e.Cancel = true;
            appCts.Cancel();
            PostUi(() => Application.ExitThread());
        };
        Console.CancelKeyPress += ctrlCHandler;

        if (initialOptions.Seconds > 0)
        {
            _ = Task.Run(async () =>
            {
                try
                {
                    await Task.Delay(TimeSpan.FromSeconds(initialOptions.Seconds), appCts.Token);
                    appCts.Cancel();
                    PostUi(() => Application.ExitThread());
                }
                catch { }
            });
        }

        Console.WriteLine("[Tray] Watching USB ports for OnePlus Pad 2 (AOA / Tether / ADB)...");
        var backoffSec = 2;

        try
        {
            while (!appCts.IsCancellationRequested)
            {
                SenderOptions currentOpts;
                bool isPaused;
                lock (stateLock)
                {
                    currentOpts = options;
                    isPaused = paused;
                }

                if (isPaused)
                {
                    UpdateUiState("Paused", "SecondScreen USB Sender — Paused", false);
                    await WaitPollOrSignalAsync(retryNowSignal, 2000, appCts.Token);
                    continue;
                }

                using var activeCts = CancellationTokenSource.CreateLinkedTokenSource(appCts.Token);
                lock (stateLock)
                {
                    sessionCts = activeCts;
                }

                try
                {
                    UpdateUiState("Probing USB...", "SecondScreen — Scanning USB...", false);
                    var outcome = await Program.RunSingleCycleAsync(
                        currentOpts,
                        silentNotFound: true,
                        onStreamingStarted: desc => UpdateUiState(desc, $"SecondScreen — {desc}", true),
                        ct: activeCts.Token);

                    if (outcome == Program.SessionOutcome.Completed)
                    {
                        backoffSec = 2;
                        UpdateUiState("Standby (USB Idle)", "SecondScreen — Ready", false);
                        await WaitPollOrSignalAsync(retryNowSignal, 2000, appCts.Token);
                    }
                    else
                    {
                        // Back off cleanly when waiting for permission or cable attach
                        UpdateUiState($"Waiting USB ({backoffSec}s)", "SecondScreen — Plug USB-C", false);
                        await WaitPollOrSignalAsync(retryNowSignal, backoffSec * 1000, appCts.Token);
                        backoffSec = Math.Min(15, backoffSec + 2);
                    }
                }
                catch (OperationCanceledException) when (appCts.IsCancellationRequested)
                {
                    break;
                }
                catch (OperationCanceledException)
                {
                    backoffSec = 2;
                    UpdateUiState("Disconnected", "SecondScreen — Ready", false);
                    await WaitPollOrSignalAsync(retryNowSignal, 1000, appCts.Token);
                }
                catch (Exception ex)
                {
                    Console.Error.WriteLine($"[Tray] Watch cycle error: {ex.Message}");
                    UpdateUiState("Retry queued", "SecondScreen — Reconnecting", false);
                    await WaitPollOrSignalAsync(retryNowSignal, backoffSec * 1000, appCts.Token);
                    backoffSec = Math.Min(30, backoffSec * 2);
                }
                finally
                {
                    lock (stateLock)
                    {
                        if (ReferenceEquals(sessionCts, activeCts)) sessionCts = null;
                    }
                }
            }
        }
        finally
        {
            Console.CancelKeyPress -= ctrlCHandler;
            PostUi(() => Application.ExitThread());
            staThread.Join(3000);
        }

        return 0;
    }

    private static async Task WaitPollOrSignalAsync(SemaphoreSlim signal, int delayMs, CancellationToken ct)
    {
        try
        {
            await signal.WaitAsync(delayMs, ct);
        }
        catch (OperationCanceledException) { }
    }

    private static bool IsRunAtStartupEnabled()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunRegistrySubKey, writable: false);
            return key?.GetValue(RunValueName) is string s && !string.IsNullOrWhiteSpace(s);
        }
        catch
        {
            return false;
        }
    }

    private static void SetRunAtStartup(bool enable, SenderOptions opts)
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunRegistrySubKey, writable: true);
            if (key == null) return;
            if (!enable)
            {
                key.DeleteValue(RunValueName, throwOnMissingValue: false);
                return;
            }

            var procPath = Environment.ProcessPath;
            if (string.IsNullOrWhiteSpace(procPath)) return;
            var trayArgs = $"--tray --mode {opts.Mode} --width {opts.Width} --height {opts.Height} --fps {opts.Fps}";
            var cmdLine = procPath.EndsWith("dotnet.exe", StringComparison.OrdinalIgnoreCase)
                ? $"\"{procPath}\" \"{typeof(Program).Assembly.Location}\" {trayArgs}"
                : $"\"{procPath}\" {trayArgs}";
            key.SetValue(RunValueName, cmdLine, RegistryValueKind.String);
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[Tray] Failed updating startup registry entry: {ex.Message}");
        }
    }

    private static IntPtr CreateTrayIconHandle()
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Color.Transparent);
            using var bgBrush = new SolidBrush(Color.FromArgb(16, 185, 129));
            using var framePen = new Pen(Color.White, 2.2f);
            g.FillEllipse(bgBrush, 1, 1, 30, 30);
            g.DrawRectangle(framePen, 7, 9, 18, 12);
            g.DrawLine(framePen, 12, 24, 20, 24);
        }
        return bmp.GetHicon();
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool DestroyIcon(IntPtr hIcon);
}
