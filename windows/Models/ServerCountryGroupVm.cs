using System.ComponentModel;
using System.Runtime.CompilerServices;

namespace WindRay.Models;

public sealed class ServerNodeRowVm
{
    public required ServerProfile Profile { get; init; }
    public required string NodeTitle { get; init; }
    public bool IsGroupBestPing { get; init; }
    public bool IsRowBestHighlight { get; init; }
    public string IspCompatText { get; init; } = "";
    public bool HasIspCompatText => !string.IsNullOrWhiteSpace(IspCompatText);
    public bool IsIspWarn { get; init; }
    public string ProtocolText { get; init; } = "VLESS";
    public string MultiplierText { get; init; } = "۱.۰×";
    public bool IsLowMultiplier { get; init; }
    public bool IsTimeoutDown { get; init; }
    public int LatencyMs { get; init; } = -1;
    public string PingNumberText { get; init; } = "—";
    public bool ShowPingMsUnit { get; init; }
    public bool ShowSignalBars => !IsTimeoutDown;
    public bool IsActiveConnected { get; init; }
    public bool IsPrimaryAction { get; init; }
    public string ActionButtonText { get; init; } = "اتصال";
    public bool IsLastInGroup { get; init; }
}

public sealed class ServerCountryGroupVm : INotifyPropertyChanged
{
    public required string CountryCode { get; init; }
    public required string CountryName { get; init; }
    public required string ExpandedTitle { get; init; }
    public required string CollapsedTitle { get; init; }
    public required string ExpandedSummaryText { get; init; }
    public required string CollapsedSummaryText { get; init; }
    public string BestPingValueText { get; init; } = "—";
    public string ExpandedBestPingPrefix { get; init; } = "بهترین پینگ: ";
    public bool HasReachablePing { get; init; }
    public bool AllNodesDown { get; init; }
    public bool HasActiveConnection { get; init; }
    public string ActiveInUseText { get; init; } = "در حال استفاده";
    public string QuickConnectText { get; init; } = "اتصال";
    public ServerProfile? BestConnectTarget { get; init; }
    public required List<ServerNodeRowVm> Nodes { get; init; }

    private bool _isExpanded;
    public bool IsExpanded
    {
        get => _isExpanded;
        set
        {
            if (_isExpanded == value) return;
            _isExpanded = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(IsCollapsedView));
            OnPropertyChanged(nameof(DisplayTitle));
            OnPropertyChanged(nameof(SummaryText));
            OnPropertyChanged(nameof(CanQuickConnectCollapsed));
            OnPropertyChanged(nameof(ShowActiveInUseLabel));
            OnPropertyChanged(nameof(ChevronGlyph));
        }
    }

    public bool IsCollapsedView => !IsExpanded;
    public string DisplayTitle => IsExpanded ? ExpandedTitle : CollapsedTitle;
    public string SummaryText => IsExpanded ? ExpandedSummaryText : CollapsedSummaryText;
    public bool CanQuickConnectCollapsed => !IsExpanded && !HasActiveConnection && BestConnectTarget != null && !AllNodesDown;
    public bool ShowActiveInUseLabel => !IsExpanded && HasActiveConnection;
    public string ChevronGlyph => IsExpanded ? "▾" : "◂";

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? prop = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(prop));
}
