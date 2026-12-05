using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace SecondScreenUsbSender;

internal readonly record struct UsbTetherEndpoint(
    IPAddress LocalPcIp,
    IPAddress TabletGatewayIp,
    string AdapterName);

/// <summary>
/// Discovers Windows RNDIS / CDC-NCM USB Tethering network interfaces created by Android
/// when USB Tethering is enabled (requiring zero USB Debugging / ADB and zero third-party drivers).
/// </summary>
internal static class UsbTetherDiscovery
{
    private static readonly string[] PreferredTetherTokens =
    [
        "Remote NDIS",
        "RNDIS",
        "UsbNcm",
        "CDC NCM",
        "NCM",
        "Android"
    ];

    private static readonly string[] ExcludedAdapterTokens =
    [
        "Hyper-V",
        "vEthernet",
        "WSL",
        "VPN",
        "WireGuard",
        "TAP-",
        "TUN",
        "VMware",
        "VirtualBox",
        "Bluetooth",
        "Loopback"
    ];

    public static UsbTetherEndpoint? DiscoverEndpoint()
    {
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up ||
                nic.NetworkInterfaceType == NetworkInterfaceType.Loopback)
            {
                continue;
            }

            var combinedLabel = $"{nic.Name} {nic.Description}";
            if (ExcludedAdapterTokens.Any(t => combinedLabel.Contains(t, StringComparison.OrdinalIgnoreCase)))
            {
                continue;
            }
            if (!PreferredTetherTokens.Any(t => combinedLabel.Contains(t, StringComparison.OrdinalIgnoreCase)))
            {
                continue;
            }

            var props = nic.GetIPProperties();
            var localIpv4 = props.UnicastAddresses
                .Select(u => u.Address)
                .FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork &&
                                     !IPAddress.IsLoopback(a) &&
                                     !IsLinkLocalIpv4(a));

            var gatewayIpv4 = props.GatewayAddresses
                .Select(g => g.Address)
                .FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork &&
                                     !IPAddress.IsLoopback(a) &&
                                     !a.Equals(IPAddress.Any));

            if (localIpv4 != null && gatewayIpv4 != null)
            {
                return new UsbTetherEndpoint(localIpv4, gatewayIpv4, $"{nic.Name} ({nic.Description})");
            }
        }

        return null;
    }

    public static IPAddress? ResolveLocalIpForTarget(IPAddress targetIp)
    {
        if (IPAddress.IsLoopback(targetIp))
        {
            return IPAddress.Loopback;
        }

        // 1. Direct subnet match across active non-loopback IPv4 interfaces
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up ||
                nic.NetworkInterfaceType == NetworkInterfaceType.Loopback)
            {
                continue;
            }
            foreach (var unicast in nic.GetIPProperties().UnicastAddresses)
            {
                if (unicast.Address.AddressFamily != AddressFamily.InterNetwork ||
                    IPAddress.IsLoopback(unicast.Address) ||
                    IsLinkLocalIpv4(unicast.Address) ||
                    unicast.IPv4Mask == null ||
                    unicast.IPv4Mask.Equals(IPAddress.Any))
                {
                    continue;
                }
                if (IsSameSubnet(unicast.Address, targetIp, unicast.IPv4Mask))
                {
                    return unicast.Address;
                }
            }
        }

        // 2. Fallback: ask Windows routing table for source IP via connected UDP socket (no packets sent)
        try
        {
            using var probe = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp);
            probe.Connect(new IPEndPoint(targetIp, 7236));
            if (probe.LocalEndPoint is IPEndPoint localEp &&
                localEp.Address.AddressFamily == AddressFamily.InterNetwork &&
                !IPAddress.IsLoopback(localEp.Address) &&
                !localEp.Address.Equals(IPAddress.Any))
            {
                return localEp.Address;
            }
        }
        catch
        {
        }

        return null;
    }

    private static bool IsSameSubnet(IPAddress a, IPAddress b, IPAddress mask)
    {
        var ab = a.GetAddressBytes();
        var bb = b.GetAddressBytes();
        var mb = mask.GetAddressBytes();
        if (ab.Length != 4 || bb.Length != 4 || mb.Length != 4) return false;
        for (var i = 0; i < 4; i++)
        {
            if ((ab[i] & mb[i]) != (bb[i] & mb[i])) return false;
        }
        return true;
    }

    private static bool IsLinkLocalIpv4(IPAddress addr)
    {
        var b = addr.GetAddressBytes();
        return b.Length == 4 && b[0] == 169 && b[1] == 254;
    }
}
