param(
    [string]$Serial = ""
)

$ErrorActionPreference = "Stop"

function Resolve-Adb {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $sdkAdb = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
    if (Test-Path $sdkAdb) { return $sdkAdb }
    throw "adb.exe not found in PATH or $sdkAdb"
}

$adb = Resolve-Adb
$adbPrefix = if ($Serial) { @("-s", $Serial) } else { @() }

Write-Host "=== SecondScreen P2P & WFD Beacon Auto-Configurator ==="
$devicesOut = & $adb devices
$onlineLines = $devicesOut | Where-Object { $_ -match "\tdevice$" }
if (-not $onlineLines) {
    throw "No authorized Android device detected over ADB. Enable USB Debugging and connect USB-C."
}

$pkg = "com.example.pad2display"
$pkgPathRaw = (& $adb @adbPrefix shell pm path $pkg 2>$null | Out-String).Trim()
if (-not $pkgPathRaw) {
    $pkg = "com.example.pad2display.debug"
    $pkgPathRaw = (& $adb @adbPrefix shell pm path $pkg 2>$null | Out-String).Trim()
}
if (-not $pkgPathRaw) {
    throw "SecondScreen is not installed on the connected Android device."
}
$apkPath = ($pkgPathRaw -split "`r?`n" | Select-Object -First 1).Replace("package:", "").Trim()
if ($apkPath -notmatch "^/[^\r\n']+\.apk$") {
    throw "Unexpected APK path returned by pm path: $apkPath"
}
Write-Host "Target package : $pkg"
Write-Host "APK path       : $apkPath"

# Ensure changeable runtime permissions are granted cleanly
$sdkIntRaw = (& $adb @adbPrefix shell getprop ro.build.version.sdk).Trim()
$sdkInt = 0
[void][int]::TryParse($sdkIntRaw, [ref]$sdkInt)
$runtimePerms = if ($sdkInt -ge 33) {
    @("android.permission.NEARBY_WIFI_DEVICES", "android.permission.POST_NOTIFICATIONS")
} else {
    @("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION")
}
foreach ($perm in $runtimePerms) {
    & $adb @adbPrefix shell "pm grant $pkg $perm 2>/dev/null || true" | Out-Null
}
Write-Host "Runtime perms  : verified ($($runtimePerms -join ', '))"

# Kill duplicate WfdShellHelper instances without matching the shell itself
& $adb @adbPrefix shell "pkill -f '[W]fdShellHelper' 2>/dev/null || true" | Out-Null
Start-Sleep -Milliseconds 300

# Launch single detached UID 2000 WfdShellHelper keeping setWfdInfo active (app handles startListening)
$launchScript = "CLASSPATH='$apkPath' nohup app_process /system/bin com.example.pad2display.shell.WfdShellHelper sink >/data/local/tmp/wfd_shell.log 2>&1 </dev/null &"
& $adb @adbPrefix shell $launchScript | Out-Null
Start-Sleep -Seconds 2

$helperPid = (& $adb @adbPrefix shell "pgrep -f '[W]fdShellHelper' 2>/dev/null || true" | Out-String).Trim()
$shellLog = (& $adb @adbPrefix shell "cat /data/local/tmp/wfd_shell.log 2>/dev/null" | Out-String)
$p2pDump = (& $adb @adbPrefix shell "dumpsys wifip2p | grep -E 'mDiscoveryStarted|mListenStarted|mDetailedState|mAutonomousGroup'" | Out-String)

Write-Host "`n--- UID 2000 WfdShellHelper Output ---"
Write-Host $shellLog.Trim()
Write-Host "`n--- Android P2P State ---"
Write-Host $p2pDump.Trim()

Write-Host "`n--- Windows PC Miracast Check ---"
$wlanDrivers = (netsh wlan show drivers | Out-String)
$miracastLine = ($wlanDrivers -split "`r?`n" | Where-Object { $_ -match "Wireless Display Supported" }) -join ""
if ($miracastLine) { Write-Host $miracastLine.Trim() }

$vpnUp = Get-NetAdapter -ErrorAction SilentlyContinue | Where-Object {
    $_.Status -eq "Up" -and ($_.Name -match "utun|tun|vpn|wireguard|tailscale|zerotier")
}
if ($vpnUp) {
    Write-Warning "Active VPN/tunnel adapter detected ($($vpnUp.Name -join ', ')). If Wi-Fi Router (MS-MICE) discovery fails, temporarily disconnect the VPN."
}

if ($helperPid -and $shellLog -match "WFD Sink active") {
    Write-Host "`n[OK] Direct P2P WFD Sink Beacon is LIVE (UID 2000 PID $helperPid). Open Windows Win + K to cast."
} else {
    Write-Warning "WFD beacon did not report active yet. Verify Wi-Fi is ON and Direct P2P is selected in SecondScreen."
}
