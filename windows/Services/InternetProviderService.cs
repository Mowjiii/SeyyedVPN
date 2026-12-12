using System.Buffers.Binary;
using System.IO;
using System.Net.Http;
using System.Windows.Media.Imaging;
using System.Net;
using System.Net.NetworkInformation;
using Application = System.Windows.Application;

namespace WindRay.Services;

internal sealed record InternetProvider(string Id, string PersianName, string EnglishName)
{
    public string Name(string language) => language == "fa" ? PersianName : EnglishName;

    public Uri LogoUri => InternetProviderService.AssetUri($"{Id}.png");
}

internal sealed record InternetProviderLogo(BitmapSource Image, bool IsCustom);

internal static class InternetProviderService
{
    private sealed record AddressRange(byte[] First, byte[] Last, InternetProvider Provider);

    private const int LogoMaxBytes = 384 * 1024;
    private static readonly HttpClient LogoHttp = BackendApiClient.CreateResilientHttpClient(TimeSpan.FromSeconds(6));
    private static readonly Lazy<Dictionary<string, InternetProvider>> ProvidersById = new(LoadProviders);
    private static readonly Lazy<Dictionary<int, AddressRange[]>> Ranges = new(LoadRanges);

    public static InternetProvider? FindById(string? id) =>
        !string.IsNullOrWhiteSpace(id) && ProvidersById.Value.TryGetValue(id.Trim().ToLowerInvariant(), out var p)
            ? p
            : null;

    public static async Task<InternetProviderLogo?> FetchLogoAsync(InternetProvider provider, CancellationToken ct)
    {
        try
        {
            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
            timeout.CancelAfter(TimeSpan.FromSeconds(6));
            string url = $"{BackendApiClient.ApiBaseUrl}/api/v1/client/internet-providers/{provider.Id}/logo";
            using var response = await LogoHttp.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, timeout.Token).ConfigureAwait(false);
            if (!response.IsSuccessStatusCode || response.Content.Headers.ContentType?.MediaType != "image/png" ||
                response.Content.Headers.ContentLength > LogoMaxBytes)
                return null;

            await using var stream = await response.Content.ReadAsStreamAsync(timeout.Token).ConfigureAwait(false);
            using var png = new MemoryStream();
            var buffer = new byte[8192];
            int count;
            while ((count = await stream.ReadAsync(buffer, timeout.Token).ConfigureAwait(false)) > 0)
            {
                if (png.Length + count > LogoMaxBytes)
                    return null;
                png.Write(buffer, 0, count);
            }
            var header = png.GetBuffer();
            if (png.Length < 33 || !header.AsSpan(0, 8).SequenceEqual(new byte[] { 137, 80, 78, 71, 13, 10, 26, 10 }) ||
                BinaryPrimitives.ReadUInt32BigEndian(header.AsSpan(16, 4)) is 0 or > 256 ||
                BinaryPrimitives.ReadUInt32BigEndian(header.AsSpan(20, 4)) is 0 or > 256)
                return null;

            png.Position = 0;
            var bitmap = BitmapFrame.Create(png, BitmapCreateOptions.None, BitmapCacheOption.OnLoad);
            bitmap.Freeze();
            bool isCustom = response.Headers.TryGetValues("X-SeyyedVPN-Logo", out var sources) &&
                sources.Contains("custom", StringComparer.OrdinalIgnoreCase);
            return new InternetProviderLogo(bitmap, isCustom);
        }
        catch (Exception ex) when (ex is HttpRequestException or IOException or OperationCanceledException or FormatException or NotSupportedException)
        {
            return null;
        }
    }

    public static InternetProvider? FindByAddress(string publicIp)
    {
        if (!IPAddress.TryParse(publicIp, out var address))
            return null;

        byte[] bytes = (address.IsIPv4MappedToIPv6 ? address.MapToIPv4() : address).GetAddressBytes();
        if (!Ranges.Value.TryGetValue(bytes.Length, out var ranges))
            return null;

        int low = 0;
        int high = ranges.Length - 1;
        while (low <= high)
        {
            int middle = low + (high - low) / 2;
            var range = ranges[middle];
            if (bytes.AsSpan().SequenceCompareTo(range.First) < 0)
                high = middle - 1;
            else if (bytes.AsSpan().SequenceCompareTo(range.Last) > 0)
                low = middle + 1;
            else
                return range.Provider;
        }

        return null;
    }

    // Ignore tunnel adapters so starting a VPN doesn't invalidate the physical connection's result.
    public static string PhysicalNetworkKey()
    {
        try
        {
            var adapters = NetworkInterface.GetAllNetworkInterfaces()
                .Where(adapter => adapter.OperationalStatus == OperationalStatus.Up &&
                    adapter.NetworkInterfaceType is not (NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) &&
                    !CoreProcessService.IsVirtualOrTunAdapter(adapter))
                .Select(adapter =>
                {
                    var properties = adapter.GetIPProperties();
                    var gateways = properties.GatewayAddresses.Select(gateway => gateway.Address)
                        .Where(address => !address.Equals(IPAddress.Any) && !address.Equals(IPAddress.IPv6Any))
                        .Select(address => address.ToString()).Order(StringComparer.Ordinal).ToArray();
                    var addresses = properties.UnicastAddresses.Select(item => item.Address)
                        .Where(address => address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork)
                        .Select(address => address.ToString()).Order(StringComparer.Ordinal);
                    return gateways.Length == 0
                        ? ""
                        : $"{adapter.Id}:{string.Join(",", gateways)}:{string.Join(",", addresses)}";
                })
                .Where(key => key.Length != 0);
            return string.Join("|", adapters.Order(StringComparer.Ordinal));
        }
        catch (NetworkInformationException)
        {
            return "";
        }
    }

    private static Dictionary<string, InternetProvider> LoadProviders() =>
        ReadRows("providers.tsv")
            .ToDictionary(row => row[0], row => new InternetProvider(row[0], row[1], row[2]), StringComparer.OrdinalIgnoreCase);

    private static Dictionary<int, AddressRange[]> LoadRanges()
    {
        var providers = ProvidersById.Value;
        return ReadRows("ranges.tsv")
            .Select(row => new AddressRange(
                IPAddress.Parse(row[0]).GetAddressBytes(),
                IPAddress.Parse(row[1]).GetAddressBytes(),
                providers[row[2]]))
            .GroupBy(range => range.First.Length)
            .ToDictionary(group => group.Key, group => group.ToArray());
    }

    internal static Uri AssetUri(string fileName)
    {
        string assembly = typeof(InternetProviderService).Assembly.GetName().Name!;
        return new Uri($"pack://application:,,,/{assembly};component/Assets/InternetProviders/{fileName}");
    }

    private static IEnumerable<string[]> ReadRows(string fileName)
    {
        using var stream = Application.GetResourceStream(AssetUri(fileName)).Stream;
        using var reader = new StreamReader(stream);
        while (reader.ReadLine() is { } line)
        {
            if (line.Length > 0 && line[0] != '#')
                yield return line.Split('\t');
        }
    }
}
