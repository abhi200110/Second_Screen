# Proguard rules for Pad2WirelessDisplay

# Keep standalone ADB shell helper executed via app_process (UID 2000)
-keep class com.example.pad2display.shell.WfdShellHelper {
    public static void main(java.lang.String[]);
}

# Preserve Android Wi-Fi P2P WFD hidden API reflection methods used at runtime
-dontwarn android.net.wifi.p2p.WifiP2pWfdInfo
-keepclassmembers class * implements android.net.wifi.p2p.WifiP2pManager$ActionListener {
    *;
}
