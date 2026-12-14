using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Net.WebSockets;

namespace WindRay.Services;

/// <summary>
/// Lightweight in-process local TCP -> WebSocket/TLS (ws:// / wss://) bridge so Sing-Box's native
/// SSH outbound can tunnel transparently over WebSocket + TLS with zero external binaries on Windows.
/// </summary>
public sealed class SshWsBridge : IDisposable
{
    private readonly string _remoteHost;
    private readonly int _remotePort;
    private readonly bool _useTls;
    private readonly string _wsPath;
    private readonly string _sniHost;
    private readonly bool _allowInsecure;
    private readonly TcpListener _listener;
    private readonly CancellationTokenSource _cts = new();
    private bool _disposed;

    public int LocalPort { get; }

    public SshWsBridge(
        string remoteHost,
        int remotePort,
        bool useTls,
        string wsPath,
        string? sniHost = null,
        bool allowInsecure = false)
    {
        _remoteHost = remoteHost.Trim();
        _remotePort = remotePort > 0 ? remotePort : (useTls ? 443 : 80);
        _useTls = useTls;
        _wsPath = string.IsNullOrWhiteSpace(wsPath) ? "/ssh-ws" : (wsPath.StartsWith('/') ? wsPath : "/" + wsPath);
        _sniHost = string.IsNullOrWhiteSpace(sniHost) ? _remoteHost : sniHost.Trim();
        _allowInsecure = allowInsecure;

        _listener = new TcpListener(IPAddress.Loopback, 0);
        _listener.Start();
        LocalPort = ((IPEndPoint)_listener.LocalEndpoint).Port;

        _ = Task.Run(AcceptLoopAsync);
    }

    private async Task AcceptLoopAsync()
    {
        try
        {
            while (!_cts.IsCancellationRequested)
            {
                var client = await _listener.AcceptTcpClientAsync(_cts.Token);
                _ = Task.Run(() => PipeConnectionAsync(client, _cts.Token));
            }
        }
        catch { }
    }

    private async Task PipeConnectionAsync(TcpClient tcp, CancellationToken ct)
    {
        using (tcp)
        using (var ws = new ClientWebSocket())
        {
            try
            {
                tcp.NoDelay = true;
                ws.Options.KeepAliveInterval = TimeSpan.FromSeconds(20);
                ws.Options.SetRequestHeader("Host", _sniHost);
                ws.Options.SetRequestHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36");

                if (_useTls && _allowInsecure)
                {
                    ws.Options.RemoteCertificateValidationCallback = (_, _, _, _) => true;
                }

                string scheme = _useTls ? "wss" : "ws";
                string hostPart = _remoteHost.Contains(':') && !_remoteHost.StartsWith('[')
                    ? $"[{_remoteHost}]"
                    : _remoteHost;
                var uri = new Uri($"{scheme}://{hostPart}:{_remotePort}{_wsPath}");

                using var connectCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                connectCts.CancelAfter(TimeSpan.FromSeconds(12));
                await ws.ConnectAsync(uri, connectCts.Token);

                using var netStream = tcp.GetStream();
                using var linkCts = CancellationTokenSource.CreateLinkedTokenSource(ct);

                var tcpToWs = Task.Run(async () =>
                {
                    var buf = new byte[32 * 1024];
                    try
                    {
                        while (!linkCts.IsCancellationRequested && ws.State == WebSocketState.Open)
                        {
                            int n = await netStream.ReadAsync(buf, linkCts.Token);
                            if (n <= 0) break;
                            await ws.SendAsync(new ArraySegment<byte>(buf, 0, n), WebSocketMessageType.Binary, true, linkCts.Token);
                        }
                    }
                    catch { }
                    finally { try { linkCts.Cancel(); } catch { } }
                }, linkCts.Token);

                var wsToTcp = Task.Run(async () =>
                {
                    var buf = new byte[32 * 1024];
                    try
                    {
                        while (!linkCts.IsCancellationRequested && ws.State == WebSocketState.Open)
                        {
                            var res = await ws.ReceiveAsync(new ArraySegment<byte>(buf), linkCts.Token);
                            if (res.MessageType == WebSocketMessageType.Close) break;
                            if (res.Count > 0)
                                await netStream.WriteAsync(buf.AsMemory(0, res.Count), linkCts.Token);
                        }
                    }
                    catch { }
                    finally { try { linkCts.Cancel(); } catch { } }
                }, linkCts.Token);

                await Task.WhenAny(tcpToWs, wsToTcp);
                try { linkCts.Cancel(); } catch { }
                try
                {
                    if (ws.State == WebSocketState.Open)
                        await ws.CloseOutputAsync(WebSocketCloseStatus.NormalClosure, "", CancellationToken.None);
                }
                catch { }
            }
            catch { }
        }
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        try { _cts.Cancel(); } catch { }
        try { _listener.Stop(); } catch { }
        try { _cts.Dispose(); } catch { }
    }
}
