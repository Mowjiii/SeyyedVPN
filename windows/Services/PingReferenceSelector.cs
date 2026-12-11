using System.Collections.Concurrent;

namespace WindRay.Services;

internal sealed class PingReferenceSelector
{
    internal static readonly string[] Urls =
    [
        "https://www.gstatic.com/generate_204",
        "https://cp.cloudflare.com/generate_204",
        "https://www.qualcomm.cn/generate_204"
    ];

    private sealed class Preference(string url)
    {
        public string Url { get; } = url;
    }
    private readonly ConcurrentDictionary<string, Preference> _preferred = new();

    public async Task<T?> FindAsync<T>(
        string network, int timeoutMs, Func<string, int, CancellationToken, Task<T?>> probe, CancellationToken ct)
        where T : class
    {
        _preferred.TryGetValue(network, out var previous);
        var ordered = previous is null ? Urls : [previous.Url, .. Urls.Where(url => url != previous.Url)];
        for (int i = 0; i < ordered.Length; i++)
        {
            ct.ThrowIfCancellationRequested();
            string url = ordered[i];
            int budget = AttemptBudget(timeoutMs, i, ordered.Length);
            var result = await probe(url, budget, ct);
            if (result is null)
                continue;

            if (network.Length > 0 && url != previous?.Url)
            {
                var choice = new Preference(url);
                if (previous is null)
                    _preferred.TryAdd(network, choice);
                else
                    _preferred.TryUpdate(network, choice, previous);
            }
            return result;
        }

        return null;
    }

    private static int AttemptBudget(int timeoutMs, int index, int count)
    {
        // Preserve the usual end-to-end budget while leaving time for independent fallbacks.
        int fallbackBudget = Math.Max(1, timeoutMs * 3 / 10);
        return index == 0 ? Math.Max(1, timeoutMs - (count - 1) * fallbackBudget) : fallbackBudget;
    }
}
