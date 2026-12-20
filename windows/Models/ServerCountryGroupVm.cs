using System.ComponentModel;
using System.Runtime.CompilerServices;
using Brush = System.Windows.Media.Brush;

namespace WindRay.Models;

public sealed class ServerNodeRowVm : INotifyPropertyChanged
{
    public required ServerProfile Profile { get; init; }
    public required string NodeTitle { get; init; }
    public required string ProtocolText { get; init; }
    public string IspCompatText { get; init; } = "";
    public bool HasIspCompatText => !string.IsNullOrWhiteSpace(IspCompatText);
    public bool IsIspWarn { get; init; }

    // Color-graded traffic multiplier (low = emerald green -> 1x = calm teal -> medium = amber -> high = orange -> very high = crimson)
    public required string MultiplierText { get; init; }
    public required Brush MultiplierForeground { get; init; }
    public required Brush MultiplierBackground { get; init; }
    public required Brush MultiplierBorderBrush { get; init; }

    // Favorite star
    public bool IsFavorite => Profile.IsFavorite;
    public required Brush StarFillBrush { get; init; }
    public required Brush StarStrokeBrush { get; init; }

    // Dimmed but NEVER locked when Timeout (LatencyMs == 0)
    public bool IsTimeoutDimmed { get; init; }
    public bool IsLightForest { get; init; }
    public double RowOpacity => IsTimeoutDimmed ? 0.56 : 1.0;

    // Live ping & manual single-server ping state
    public int LatencyMs { get; init; } = -1;
    public bool IsTestingPing => LatencyMs == -2;
    public required string PingDisplayText { get; init; }
    public required Brush PingForeground { get; init; }
    public Brush? SignalGoodBrush { get; init; }
    public Brush? SignalUnlitBrush { get; init; }

    // Connect button styling (Primary Forest Green vs Clean Secondary Surface)
    public bool IsActiveConnected { get; init; }
    public bool IsPrimaryAction { get; init; }
    public required string ActionButtonText { get; init; }
    public required Brush ActionBtnBackground { get; init; }
    public required Brush ActionBtnBorderBrush { get; init; }
    public required Brush ActionBtnForeground { get; init; }
    public bool IsLastVisibleInGroup { get; init; }

    // Theme tokens passed down for clean row dividers & text
    public required Brush PrimaryTextBrush { get; init; }
    public required Brush SecondaryTextBrush { get; init; }
    public required Brush RowDividerBrush { get; init; }
    public required Brush RowHoverBrush { get; init; }

    public event PropertyChangedEventHandler? PropertyChanged;
    public void NotifyFavoriteChanged() => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(IsFavorite)));
}

public sealed class ServerCountryGroupVm : INotifyPropertyChanged
{
    public required string CountryCode { get; init; }
    public required string CountryName { get; init; }
    public required string ServerCountText { get; init; }
    public required string BestPingText { get; init; }
    public int BestLatencyMs { get; init; } = -1;
    public required Brush BestPingForeground { get; init; }
    public Brush? SignalGoodBrush { get; init; }
    public Brush? SignalUnlitBrush { get; init; }
    public bool IsLightForest { get; init; }
    public bool HasActiveConnection { get; init; }

    public required List<ServerNodeRowVm> AllNodes { get; init; }
    public int InitialVisibleCap { get; init; } = 3;

    // Theme brushes for adaptive Light/Dark Forest UI
    public required Brush PrimaryTextBrush { get; init; }
    public required Brush SecondaryTextBrush { get; init; }
    public required Brush CountryDividerBrush { get; init; }
    public required Brush CountryHoverBrush { get; init; }
    public required Brush ExpandedContainerBackground { get; init; }
    public required Brush ExpandedContainerBorder { get; init; }
    public required Brush MoreBtnForeground { get; init; }

    private bool _isExpanded;
    public bool IsExpanded
    {
        get => _isExpanded;
        set
        {
            if (_isExpanded == value) return;
            _isExpanded = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(ChevronPathData));
        }
    }

    private bool _showAllNodes;
    public bool ShowAllNodes
    {
        get => _showAllNodes;
        set
        {
            if (_showAllNodes == value) return;
            _showAllNodes = value;
            RefreshVisibleNodes();
            OnPropertyChanged();
            OnPropertyChanged(nameof(HasMoreFooter));
            OnPropertyChanged(nameof(MoreFooterText));
            OnPropertyChanged(nameof(MoreChevronPathData));
        }
    }

    public List<ServerNodeRowVm> VisibleNodes { get; private set; } = [];

    public int HiddenCount => Math.Max(0, AllNodes.Count - InitialVisibleCap);
    public bool CanCollapseMore => AllNodes.Count > InitialVisibleCap;
    public bool HasMoreFooter => CanCollapseMore;
    public bool IsPersian { get; init; } = true;

    public string MoreFooterText => ShowAllNodes
        ? (IsPersian ? "نمایش کمتر" : "Show fewer")
        : (IsPersian ? UiDigitLocalizer.Digits($"نمایش {HiddenCount} سرور دیگر") : $"Show {HiddenCount} more servers");

    public string MoreChevronPathData => ShowAllNodes
        ? "M 3,10 L 7,6 L 11,10"
        : "M 3,6 L 7,10 L 11,6";

    public string ChevronPathData => IsExpanded
        ? "M 4,11 L 9,6 L 14,11"
        : "M 4,6.5 L 9,11.5 L 14,6.5";

    public void RefreshVisibleNodes()
    {
        if (ShowAllNodes || AllNodes.Count <= InitialVisibleCap)
            VisibleNodes = AllNodes.ToList();
        else
            VisibleNodes = AllNodes.Take(InitialVisibleCap).ToList();

        OnPropertyChanged(nameof(VisibleNodes));
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? prop = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(prop));
}
