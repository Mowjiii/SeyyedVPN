using System.Diagnostics;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Principal;
using System.Text;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace WindRay.Services;

public static class LanShareQrService
{
    private const string FirewallRuleName = "SeyyedVPN_LAN_Share";

    private static readonly (int TotalCodewords, int EccPerBlock, int NumBlocks)[] VersionTableL =
    [
        (0, 0, 0),       // unused index 0
        (26, 7, 1),      // v1: 21x21, 19 data bytes (max 17 UTF-8 bytes)
        (44, 10, 1),     // v2: 25x25, 34 data bytes (max 32 UTF-8 bytes)
        (70, 15, 1),     // v3: 29x29, 55 data bytes (max 53 UTF-8 bytes)
        (100, 20, 1),    // v4: 33x33, 80 data bytes (max 78 UTF-8 bytes)
        (134, 26, 1),    // v5: 37x37, 108 data bytes (max 106 UTF-8 bytes)
        (172, 18, 2)     // v6: 41x41, 136 data bytes (max 134 UTF-8 bytes)
    ];

    public static bool IsRunningAsAdmin()
    {
        try
        {
            using var identity = WindowsIdentity.GetCurrent();
            var principal = new WindowsPrincipal(identity);
            return principal.IsInRole(WindowsBuiltInRole.Administrator);
        }
        catch
        {
            return false;
        }
    }

    public static void SyncFirewallRuleIfElevated(bool enable, int port)
    {
        if (!IsRunningAsAdmin()) return;
        _ = Task.Run(() =>
        {
            try
            {
                RunNetshSilent($"advfirewall firewall delete rule name=\"{FirewallRuleName}\"");
                if (enable && port > 0)
                {
                    RunNetshSilent(
                        $"advfirewall firewall add rule name=\"{FirewallRuleName}\" dir=in action=allow protocol=TCP localport={port} remoteip=localsubnet profile=private,domain,public");
                }
            }
            catch { }
        });
    }

    public static bool RequestFirewallRuleElevated(int port)
    {
        try
        {
            if (IsRunningAsAdmin())
            {
                RunNetshSilent($"advfirewall firewall delete rule name=\"{FirewallRuleName}\"");
                RunNetshSilent(
                    $"advfirewall firewall add rule name=\"{FirewallRuleName}\" dir=in action=allow protocol=TCP localport={port} remoteip=localsubnet profile=private,domain,public");
                return true;
            }

            string cmdArgs =
                $"/c netsh advfirewall firewall delete rule name=\"{FirewallRuleName}\" >nul 2>&1 & " +
                $"netsh advfirewall firewall add rule name=\"{FirewallRuleName}\" dir=in action=allow protocol=TCP localport={port} remoteip=localsubnet profile=private,domain,public";
            var psi = new ProcessStartInfo("cmd.exe", cmdArgs)
            {
                Verb = "runas",
                UseShellExecute = true,
                WindowStyle = ProcessWindowStyle.Hidden
            };
            using var proc = Process.Start(psi);
            proc?.WaitForExit(8000);
            return proc?.ExitCode == 0;
        }
        catch
        {
            return false;
        }
    }

    private static void RunNetshSilent(string args)
    {
        try
        {
            var psi = new ProcessStartInfo("netsh", args)
            {
                CreateNoWindow = true,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            using var p = Process.Start(psi);
            p?.WaitForExit(4000);
        }
        catch { }
    }

    public static (string BestIp, string BestAdapter, List<(string Ip, string Label)> Candidates) DetectLanAddresses(bool isFa)
    {
        var list = new List<(string Ip, string Label, int Priority)>();
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

                string name = ni.Name ?? "";
                string desc = ni.Description ?? "";
                string combined = $"{name} {desc}".ToLowerInvariant();

                if (combined.Contains("sing-box") ||
                    combined.Contains("wintun") ||
                    combined.Contains("windray") ||
                    combined.Contains("seyyedvpn") ||
                    combined.Contains("wireguard") ||
                    combined.Contains("tap-windows") ||
                    combined.Contains("zerotier") ||
                    combined.Contains("tailscale"))
                {
                    continue;
                }

                var props = ni.GetIPProperties();
                bool hasGateway = props.GatewayAddresses.Any(g =>
                    g.Address.AddressFamily == AddressFamily.InterNetwork &&
                    !g.Address.ToString().StartsWith("0."));

                foreach (var ua in props.UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    string ip = ua.Address.ToString();
                    if (ip.StartsWith("127.") || ip.StartsWith("169.254.") || ip.StartsWith("172.19.0.") || ip.StartsWith("10.10.14."))
                        continue;

                    bool isVirtualSwitch = combined.Contains("vethernet") || combined.Contains("wsl") ||
                                           combined.Contains("vmware") || combined.Contains("virtualbox") ||
                                           combined.Contains("hyper-v");
                    if (isVirtualSwitch) continue;

                    bool isHotspot = ip.StartsWith("192.168.137.") ||
                                     combined.Contains("wi-fi direct") ||
                                     combined.Contains("hosted network") ||
                                     combined.Contains("local area connection*");

                    int prio;
                    string tag;
                    if (isHotspot)
                    {
                        prio = 100;
                        tag = isFa ? "هات‌اسپات ویندوز" : "Windows Hotspot";
                    }
                    else if (ni.NetworkInterfaceType == NetworkInterfaceType.Wireless80211)
                    {
                        prio = hasGateway ? 95 : 80;
                        tag = "Wi-Fi";
                    }
                    else if (ni.NetworkInterfaceType is NetworkInterfaceType.Ethernet or NetworkInterfaceType.GigabitEthernet)
                    {
                        prio = hasGateway ? 90 : 75;
                        tag = isFa ? "کابل شبکه (LAN)" : "Ethernet LAN";
                    }
                    else
                    {
                        prio = hasGateway ? 70 : 50;
                        tag = string.IsNullOrWhiteSpace(name) ? "LAN" : name;
                    }

                    if (!list.Any(x => x.Ip == ip))
                        list.Add((ip, tag, prio));
                }
            }
        }
        catch { }

        var ordered = list.OrderByDescending(x => x.Priority).ToList();
        if (ordered.Count == 0)
        {
            string fallbackLabel = isFa ? "شبکه وای‌فای یافت نشد" : "No Wi-Fi / LAN detected";
            return ("192.168.1.100", fallbackLabel, [("192.168.1.100", fallbackLabel)]);
        }

        return (
            ordered[0].Ip,
            ordered[0].Label,
            ordered.Select(x => (x.Ip, x.Label)).ToList()
        );
    }

    public static BitmapSource CreateQrBitmapSource(string content, int targetPixels = 220)
    {
        bool[,] matrix = EncodeQrMatrix(content);
        int modules = matrix.GetLength(0);
        int quiet = 3;
        int totalModules = modules + quiet * 2;
        int scale = Math.Max(4, targetPixels / totalModules);
        int imgSize = totalModules * scale;

        byte[] pixels = new byte[imgSize * imgSize * 4]; // BGRA32
        // Clean crisp white background so phone cameras scan instantly in both Dark & Light modes
        for (int i = 0; i < pixels.Length; i += 4)
        {
            pixels[i] = 255;     // B
            pixels[i + 1] = 255; // G
            pixels[i + 2] = 255; // R
            pixels[i + 3] = 255; // A
        }

        for (int r = 0; r < modules; r++)
        {
            for (int c = 0; c < modules; c++)
            {
                if (!matrix[r, c]) continue;

                bool isFinderCenter =
                    (r >= 2 && r <= 4 && c >= 2 && c <= 4) ||
                    (r >= 2 && r <= 4 && c >= modules - 5 && c <= modules - 3) ||
                    (r >= modules - 5 && r <= modules - 3 && c >= 2 && c <= 4);

                // Finder centers get subtle deep indigo-emerald accent (#1E1B4B), outer modules deep slate (#0F172A)
                byte bCol = isFinderCenter ? (byte)0x6E : (byte)0x2A;
                byte gCol = isFinderCenter ? (byte)0x28 : (byte)0x17;
                byte rCol = isFinderCenter ? (byte)0x31 : (byte)0x0F;

                int startY = (r + quiet) * scale;
                int startX = (c + quiet) * scale;
                for (int py = 0; py < scale; py++)
                {
                    int rowOffset = (startY + py) * imgSize * 4;
                    for (int px = 0; px < scale; px++)
                    {
                        int idx = rowOffset + (startX + px) * 4;
                        pixels[idx] = bCol;
                        pixels[idx + 1] = gCol;
                        pixels[idx + 2] = rCol;
                        pixels[idx + 3] = 255;
                    }
                }
            }
        }

        var bmp = BitmapSource.Create(
            imgSize, imgSize, 96, 96,
            PixelFormats.Bgra32, null, pixels, imgSize * 4);
        bmp.Freeze();
        return bmp;
    }

    public static bool[,] EncodeQrMatrix(string text)
    {
        byte[] payload = Encoding.UTF8.GetBytes(string.IsNullOrEmpty(text) ? "http://127.0.0.1:15808" : text);
        if (payload.Length > 134)
            payload = payload[..134];

        int ver = 1;
        while (ver < 6)
        {
            var vt = VersionTableL[ver];
            int dataCapBytes = vt.TotalCodewords - (vt.EccPerBlock * vt.NumBlocks);
            if (payload.Length + 2 <= dataCapBytes) break;
            ver++;
        }

        var info = VersionTableL[ver];
        int totalDataBytes = info.TotalCodewords - (info.EccPerBlock * info.NumBlocks);

        // 1. Build Byte-Mode bitstream (0100 + 8-bit length + UTF-8 bytes + terminator + 0xEC/0x11 pad)
        var bits = new List<bool>(totalDataBytes * 8);
        AppendBits(bits, 0b0100, 4);
        AppendBits(bits, payload.Length, 8);
        foreach (byte b in payload)
            AppendBits(bits, b, 8);

        int capacityBits = totalDataBytes * 8;
        int termLen = Math.Min(4, capacityBits - bits.Count);
        AppendBits(bits, 0, termLen);
        while (bits.Count % 8 != 0)
            bits.Add(false);

        byte[] dataBytes = new byte[totalDataBytes];
        for (int i = 0; i < bits.Count / 8; i++)
        {
            int val = 0;
            for (int bit = 0; bit < 8; bit++)
                val = (val << 1) | (bits[i * 8 + bit] ? 1 : 0);
            dataBytes[i] = (byte)val;
        }
        for (int i = bits.Count / 8, p = 0; i < totalDataBytes; i++, p++)
            dataBytes[i] = (p % 2 == 0) ? (byte)0xEC : (byte)0x11;

        // 2. Reed-Solomon ECC & Block Interleaving
        int dataPerBlock = totalDataBytes / info.NumBlocks;
        byte[] gen = RsComputeGenerator(info.EccPerBlock);
        var dataBlocks = new byte[info.NumBlocks][];
        var eccBlocks = new byte[info.NumBlocks][];
        for (int b = 0; b < info.NumBlocks; b++)
        {
            dataBlocks[b] = new byte[dataPerBlock];
            Array.Copy(dataBytes, b * dataPerBlock, dataBlocks[b], 0, dataPerBlock);
            eccBlocks[b] = RsComputeRemainder(dataBlocks[b], gen);
        }

        var finalCodewords = new List<byte>(info.TotalCodewords);
        for (int i = 0; i < dataPerBlock; i++)
            for (int b = 0; b < info.NumBlocks; b++)
                finalCodewords.Add(dataBlocks[b][i]);
        for (int i = 0; i < info.EccPerBlock; i++)
            for (int b = 0; b < info.NumBlocks; b++)
                finalCodewords.Add(eccBlocks[b][i]);

        // 3. Place Function Patterns on size x size grid
        int size = 17 + 4 * ver;
        bool[,] baseModules = new bool[size, size];
        bool[,] isFunction = new bool[size, size];

        DrawFinderPattern(baseModules, isFunction, 0, 0);
        DrawFinderPattern(baseModules, isFunction, 0, size - 7);
        DrawFinderPattern(baseModules, isFunction, size - 7, 0);

        for (int i = 8; i < size - 8; i++)
        {
            bool dark = (i % 2 == 0);
            baseModules[6, i] = dark;
            isFunction[6, i] = true;
            baseModules[i, 6] = dark;
            isFunction[i, 6] = true;
        }

        if (ver >= 2)
            DrawAlignmentPattern(baseModules, isFunction, size - 7, size - 7);

        // Dark module + reserve Format Information modules
        baseModules[size - 8, 8] = true;
        isFunction[size - 8, 8] = true;
        for (int i = 0; i <= 8; i++)
        {
            isFunction[8, i] = true;
            isFunction[i, 8] = true;
        }
        for (int i = 0; i < 8; i++)
            isFunction[8, size - 1 - i] = true;
        for (int i = 0; i < 7; i++)
            isFunction[size - 1 - i, 8] = true;

        // 4. Zig-zag Data Bit Placement
        int bitIdx = 0;
        int totalBits = finalCodewords.Count * 8;
        bool upward = true;
        for (int right = size - 1; right >= 1; right -= 2)
        {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++)
            {
                int r = upward ? (size - 1 - vert) : vert;
                for (int j = 0; j < 2; j++)
                {
                    int c = right - j;
                    if (isFunction[r, c]) continue;
                    bool dark = false;
                    if (bitIdx < totalBits)
                    {
                        byte cw = finalCodewords[bitIdx >> 3];
                        dark = ((cw >> (7 - (bitIdx & 7))) & 1) != 0;
                        bitIdx++;
                    }
                    baseModules[r, c] = dark;
                }
            }
            upward = !upward;
        }

        // 5. Evaluate 8 Masks & Pick Lowest Penalty Score
        bool[,]? bestGrid = null;
        int bestPenalty = int.MaxValue;
        for (int mask = 0; mask < 8; mask++)
        {
            bool[,] candidate = (bool[,])baseModules.Clone();
            ApplyMask(candidate, isFunction, mask);
            DrawFormatBits(candidate, mask);
            int pen = ComputePenalty(candidate);
            if (pen < bestPenalty)
            {
                bestPenalty = pen;
                bestGrid = candidate;
            }
        }

        return bestGrid!;
    }

    private static void AppendBits(List<bool> bits, int val, int len)
    {
        for (int i = len - 1; i >= 0; i--)
            bits.Add(((val >> i) & 1) != 0);
    }

    private static void DrawFinderPattern(bool[,] mod, bool[,] fn, int topRow, int leftCol)
    {
        int size = mod.GetLength(0);
        for (int dr = -1; dr <= 7; dr++)
        {
            int r = topRow + dr;
            if (r < 0 || r >= size) continue;
            for (int dc = -1; dc <= 7; dc++)
            {
                int c = leftCol + dc;
                if (c < 0 || c >= size) continue;
                bool dark = dr is >= 0 and <= 6 && dc is >= 0 and <= 6 &&
                            (dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr is >= 2 and <= 4 && dc is >= 2 and <= 4));
                mod[r, c] = dark;
                fn[r, c] = true;
            }
        }
    }

    private static void DrawAlignmentPattern(bool[,] mod, bool[,] fn, int centerRow, int centerCol)
    {
        for (int dr = -2; dr <= 2; dr++)
        {
            for (int dc = -2; dc <= 2; dc++)
            {
                int dist = Math.Max(Math.Abs(dr), Math.Abs(dc));
                mod[centerRow + dr, centerCol + dc] = (dist != 1);
                fn[centerRow + dr, centerCol + dc] = true;
            }
        }
    }

    private static void ApplyMask(bool[,] mod, bool[,] fn, int mask)
    {
        int size = mod.GetLength(0);
        for (int r = 0; r < size; r++)
        {
            for (int c = 0; c < size; c++)
            {
                if (fn[r, c]) continue;
                bool invert = mask switch
                {
                    0 => (r + c) % 2 == 0,
                    1 => r % 2 == 0,
                    2 => c % 3 == 0,
                    3 => (r + c) % 3 == 0,
                    4 => ((r / 2) + (c / 3)) % 2 == 0,
                    5 => ((r * c) % 2) + ((r * c) % 3) == 0,
                    6 => (((r * c) % 2) + ((r * c) % 3)) % 2 == 0,
                    _ => (((r + c) % 2) + ((r * c) % 3)) % 2 == 0
                };
                if (invert) mod[r, c] = !mod[r, c];
            }
        }
    }

    private static void DrawFormatBits(bool[,] mod, int mask)
    {
        int size = mod.GetLength(0);
        // ECC Level L format indicator = 0b01
        int data = (0b01 << 3) | mask;
        int rem = data << 10;
        for (int i = 14; i >= 10; i--)
        {
            if (((rem >> i) & 1) != 0)
                rem ^= (0x537 << (i - 10));
        }
        int bits = ((data << 10) | rem) ^ 0x5412;
        bool GetBit(int idx) => ((bits >> idx) & 1) != 0;

        // Copy 1 (around top-left finder)
        for (int i = 0; i <= 5; i++) mod[i, 8] = GetBit(i);
        mod[7, 8] = GetBit(6);
        mod[8, 8] = GetBit(7);
        mod[8, 7] = GetBit(8);
        for (int i = 9; i < 15; i++) mod[8, 14 - i] = GetBit(i);

        // Copy 2 (top-right + bottom-left)
        for (int i = 0; i < 8; i++) mod[8, size - 1 - i] = GetBit(i);
        for (int i = 8; i < 15; i++) mod[size - 15 + i, 8] = GetBit(i);
    }

    private static int ComputePenalty(bool[,] mod)
    {
        int size = mod.GetLength(0);
        int penalty = 0;

        for (int r = 0; r < size; r++)
        {
            int runLen = 1;
            for (int c = 1; c < size; c++)
            {
                if (mod[r, c] == mod[r, c - 1])
                {
                    runLen++;
                    if (runLen == 5) penalty += 3;
                    else if (runLen > 5) penalty += 1;
                }
                else runLen = 1;
            }
        }
        for (int c = 0; c < size; c++)
        {
            int runLen = 1;
            for (int r = 1; r < size; r++)
            {
                if (mod[r, c] == mod[r - 1, c])
                {
                    runLen++;
                    if (runLen == 5) penalty += 3;
                    else if (runLen > 5) penalty += 1;
                }
                else runLen = 1;
            }
        }
        for (int r = 0; r < size - 1; r++)
        {
            for (int c = 0; c < size - 1; c++)
            {
                bool v = mod[r, c];
                if (mod[r, c + 1] == v && mod[r + 1, c] == v && mod[r + 1, c + 1] == v)
                    penalty += 3;
            }
        }
        return penalty;
    }

    private static byte GfMul(byte x, byte y)
    {
        int z = 0;
        for (int i = 7; i >= 0; i--)
        {
            z = (z << 1) ^ ((z >> 7) * 0x11D);
            z ^= ((y >> i) & 1) * x;
        }
        return (byte)z;
    }

    private static byte[] RsComputeGenerator(int degree)
    {
        byte[] result = new byte[degree];
        result[degree - 1] = 1;
        byte root = 1;
        for (int i = 0; i < degree; i++)
        {
            for (int j = 0; j < degree; j++)
            {
                result[j] = GfMul(result[j], root);
                if (j + 1 < degree)
                    result[j] ^= result[j + 1];
            }
            root = GfMul(root, 0x02);
        }
        return result;
    }

    private static byte[] RsComputeRemainder(byte[] data, byte[] generator)
    {
        byte[] result = new byte[generator.Length];
        foreach (byte b in data)
        {
            byte factor = (byte)(b ^ result[0]);
            Array.Copy(result, 1, result, 0, result.Length - 1);
            result[^1] = 0;
            for (int i = 0; i < generator.Length; i++)
                result[i] ^= GfMul(generator[i], factor);
        }
        return result;
    }
}
