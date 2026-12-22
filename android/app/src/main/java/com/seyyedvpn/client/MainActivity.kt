package com.seyyedvpn.client

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.seyyedvpn.client.core.AiAccessState
import com.seyyedvpn.client.core.AiRadarTester
import com.seyyedvpn.client.core.AiServiceItemSnapshot
import com.seyyedvpn.client.core.BackendApi
import com.seyyedvpn.client.core.CountryDetector
import com.seyyedvpn.client.core.NetworkTester
import com.seyyedvpn.client.core.Ipv6ApnPreflight
import com.seyyedvpn.client.core.ServerAiScanSummary
import com.seyyedvpn.client.core.SessionRevokedException
import com.seyyedvpn.client.core.StorageManager
import com.seyyedvpn.client.core.SubscriptionFetcher
import com.seyyedvpn.client.core.SyncPayloadResult
import com.seyyedvpn.client.core.UsageAnalyticsManager
import com.seyyedvpn.client.core.VaultData
import com.seyyedvpn.client.core.WarpManager
import com.seyyedvpn.client.model.AnnouncementItem
import com.seyyedvpn.client.model.AppSettings
import com.seyyedvpn.client.model.CloudUsageOverview
import com.seyyedvpn.client.model.ServerProfile
import com.seyyedvpn.client.model.SubUserItem
import com.seyyedvpn.client.model.SubUsersOverview
import com.seyyedvpn.client.model.SubscriptionItem
import com.seyyedvpn.client.model.UpdateCheckInfo
import com.seyyedvpn.client.service.TunnelState
import com.seyyedvpn.client.service.VpnStateBus
import com.seyyedvpn.client.service.VpnUiSnapshot
import com.seyyedvpn.client.service.SeyyedVpnService
import com.seyyedvpn.client.ui.AiBrandLogoView
import com.seyyedvpn.client.ui.AnimatedPullUpOrbView
import com.seyyedvpn.client.ui.AnimatedWaveBackdropView
import com.seyyedvpn.client.ui.AppFonts
import com.seyyedvpn.client.ui.BottomNavIconView
import com.seyyedvpn.client.ui.CountryFlagView
import com.seyyedvpn.client.ui.CyberGlobeView
import com.seyyedvpn.client.ui.ForestIllustrationView
import com.seyyedvpn.client.ui.ForestVectorIconView
import com.seyyedvpn.client.core.InternetProvider
import com.seyyedvpn.client.core.InternetProviderLookup
import com.seyyedvpn.client.core.InternetProviderLogo
import com.seyyedvpn.client.ui.I18n
import com.seyyedvpn.client.ui.LiveSpeedSparklineView
import com.seyyedvpn.client.ui.PowerRingButtonView
import com.seyyedvpn.client.ui.ServerDockShimmerView
import com.seyyedvpn.client.ui.SignalBarsView
import com.seyyedvpn.client.ui.SlideToDisconnectView
import com.seyyedvpn.client.ui.SpeedGaugeView
import com.seyyedvpn.client.ui.VibeCartesianMode
import com.seyyedvpn.client.ui.VibeFarsiCartesianChartView
import com.seyyedvpn.client.ui.VibeFarsiDonutChartView
import com.seyyedvpn.client.ui.VibeFarsiHorizontalBarView
import com.seyyedvpn.client.ui.VibeFarsiRadialGaugeView
import com.seyyedvpn.client.ui.VibeFarsiSparklineView
import com.seyyedvpn.client.ui.dp
import com.seyyedvpn.client.ui.dpF
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class MainActivity : Activity() {

    companion object {
        private const val REQ_VPN_PERMISSION = 2001
        private const val REQ_NOTIF_PERMISSION = 2002
        private const val STATE_APN_SERVER = "pendingApnServer"
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var storage: StorageManager
    private lateinit var settings: AppSettings
    private lateinit var vault: VaultData

    private val allProfiles = mutableListOf<ServerProfile>()
    private val visibleProfiles = mutableListOf<ServerProfile>()

    private var selectedProfile: ServerProfile? = null
    private var pendingApnServerId: String? = null
    private var openingApnSettingsJob: Job? = null
    private var apnSettingsLeftApp = false
    private var apnSettingsOpenedAt = 0L
    private var apnCheckJob: Job? = null
    private var currentScreen = "Home" // "Home", "Servers", "Subs", "Logs"
    private var favFilterOnly = false
    private var searchQuery = ""
    private var ipMasked = false
    private var publicIp = "---.---.---.---"
    private var latestSnapshot = VpnUiSnapshot()

    // Auth State ("signin" or "signup" Step 1 -> Step 2) & Opening Intro Video State
    private var loginMode = "signin"
    private var signUpStep = 1
    private var introPlayedThisSession = false
    private var introHasVideoFrame = false
    private var removeSystemSplash: (() -> Unit)? = null
    private var introOverlay: FrameLayout? = null
    private var introPlayer: MediaPlayer? = null
    private var introSurface: Surface? = null
    private var introSafetyRunnable: Runnable? = null

    // Reference Design System Palette (Dark Glass & Spatial Depth + Light Mode)
    private val bgCanvas get() = if (settings.isLightTheme) "#F4F5FA" else "#090A12"
    private val bgCard get() = if (settings.isLightTheme) "#FFFFFF" else "#11131F"
    private val bgCardElevated get() = if (settings.isLightTheme) "#EFEAFE" else "#1D1838"
    private val bgInput get() = if (settings.isLightTheme) "#ECEFF6" else "#141624"
    private val borderCol get() = if (settings.isLightTheme) "#DCE0EC" else "#25283A"
    private val txtPrimary get() = if (settings.isLightTheme) "#0F172A" else "#F6F6FF"
    private val txtSecondary get() = if (settings.isLightTheme) "#334155" else "#AEB3CC"
    private val txtMuted get() = if (settings.isLightTheme) "#64748B" else "#858AA4"
    private val accentEmerald get() = if (settings.isLightTheme) "#047857" else "#4FE4BD"
    private val accentViolet get() = if (settings.isLightTheme) "#6D28D9" else "#AE94FF"
    private val accentIndigo get() = if (settings.isLightTheme) "#5B21B6" else "#8B5CFF"
    private val accentAmber get() = if (settings.isLightTheme) "#B45309" else "#FBBF24"
    private val accentRed get() = if (settings.isLightTheme) "#BE123C" else "#FB7185"

    // Root & Backdrop
    private lateinit var rootStack: FrameLayout
    private lateinit var globeView: CyberGlobeView
    private lateinit var mainContentStack: FrameLayout
    private lateinit var drawerOverlay: FrameLayout
    private lateinit var drawerBackdropView: View
    private lateinit var drawerSheetCard: FrameLayout
    private var isDrawerOpen = false
    private lateinit var tutorialOverlay: FrameLayout
    private lateinit var loginOverlay: FrameLayout

    // 7-Step Interactive Spotlight Tour Views & Targets
    private lateinit var tutorialBackdropView: SpotlightBackdropView
    private lateinit var tutorialPopupCard: LinearLayout
    private lateinit var tutorialPointerView: SpotlightPointerView
    private lateinit var tutorialStepBadge: TextView
    private lateinit var tutorialSkipBtn: TextView
    private lateinit var tutorialIconBox: FrameLayout
    private lateinit var tutorialIconText: TextView
    private lateinit var tutorialTitleText: TextView
    private lateinit var tutorialBodyText: TextView
    private lateinit var tutorialDotsRow: LinearLayout
    private lateinit var tutorialPrevBtn: TextView
    private lateinit var tutorialNextBtn: TextView
    private var isTutorialOpen = false
    private var activeTutorialStep = 1

    private lateinit var tourMenuBtn: View
    private lateinit var tourAccCard: View
    private lateinit var tourQuickRow: View
    private lateinit var tourWarpRow: View
    private lateinit var tourServerSelector: View
    private lateinit var tourServersActionBar: View
    private lateinit var tourServersSearchRow: View

    // Screen 1: Home Views
    private lateinit var homeContainer: FrameLayout
    private lateinit var langBtn: TextView
    private lateinit var themeBtn: TextView
    private lateinit var homeAccDot: View
    private lateinit var accountPillUserText: TextView
    private lateinit var accountExpPillBox: LinearLayout
    private lateinit var accountPillExpText: TextView
    private lateinit var homeQuotaText: TextView
    private lateinit var homeQuotaPctText: TextView
    private lateinit var homeQuotaFillView: View
    private var homeQuotaPctValue: Int = 15
    private var homeQuotaColorHex: String = "#4CD08A"
    private lateinit var annBanner: LinearLayout
    private lateinit var annTitleView: TextView
    private lateinit var annBodyView: TextView
    private var activeAnnId = 0

    private lateinit var timerHudPill: FrameLayout
    private lateinit var timerTextView: TextView
    private lateinit var statusDotView: View
    private lateinit var securitySubTextView: TextView
    private lateinit var powerButtonView: PowerRingButtonView
    private lateinit var statusTextView: TextView
    private lateinit var publicIpText: TextView
    private lateinit var internetProviderText: TextView
    private lateinit var internetProviderLogo: ImageView
    private val internetProviderLookup by lazy { InternetProviderLookup(applicationContext) }
    private var internetProvider: InternetProvider? = null
    private var internetProviderNetwork: Network? = null
    private var internetProviderJob: Job? = null
    private var providerLogoRequest: Job? = null
    private var providerLogoTicker: Job? = null
    private var providerLogoId: String? = null
    private var providerLogo: InternetProviderLogo? = null
    private lateinit var internetRadarSummaryPill: TextView
    private lateinit var internetStatusContainer: LinearLayout
    private lateinit var internetStatusScrollHost: LinearLayout
    private lateinit var internetStatusWindow15Btn: TextView
    private lateinit var internetStatusWindow60Btn: TextView
    private var internetStatusWindow: String = "15m"
    private var latestRouteRadar: com.seyyedvpn.client.core.RouteRadarResponse? = null
    private var internetRadarFetchJob: Job? = null
    private var radarActionBusy = false
    private var watchingInternetProvider = false
    private val internetProviderCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = scheduleInternetProviderRefresh()
        override fun onLost(network: Network) = scheduleInternetProviderRefresh()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
            scheduleInternetProviderRefresh()
    }
    private val internetDefaultNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = scheduleInternetProviderRefresh()
        override fun onLost(network: Network) = scheduleInternetProviderRefresh()
    }
    private lateinit var downSpeedText: TextView
    private lateinit var upSpeedText: TextView
    private lateinit var homeDownSparkline: LiveSpeedSparklineView
    private lateinit var homeUpSparkline: LiveSpeedSparklineView
    private lateinit var homeWaveBgView: AnimatedWaveBackdropView
    private lateinit var homeAvatarText: TextView
    private lateinit var homeShieldValueText: TextView
    private lateinit var homeSmartCard: LinearLayout
    private lateinit var homeSmartValueText: TextView
    private lateinit var homeWarpValueText: TextView
    private lateinit var bottomNavBar: LinearLayout
    private val bottomNavIndicators = LinkedHashMap<String, View>()
    private val bottomNavLabels = LinkedHashMap<String, TextView>()
    private val bottomNavIcons = LinkedHashMap<String, BottomNavIconView>()
    private val uploadSpeedRing = ArrayDeque<Long>()
    private val downloadSpeedRing = ArrayDeque<Long>()

    // Dedicated Full-Screen Live Neon Speed Test Page Views (All Servers List + Top Actions)
    private lateinit var speedTestContainer: LinearLayout
    private lateinit var stBestSpeedBtn: TextView
    private lateinit var stTestAllBtn: TextView
    private lateinit var stProgressBanner: LinearLayout
    private lateinit var stPhaseLabel: TextView
    private lateinit var stCounterLabel: TextView
    private lateinit var stStopBtn: TextView
    private lateinit var stProgressBar: ProgressBar
    private lateinit var stProgressTrack: FrameLayout
    private lateinit var stProgressFill: View
    private lateinit var stEmptyStateBox: LinearLayout
    private lateinit var stServersListView: ListView
    private lateinit var stServersAdapter: SpeedTestListAdapter
    private var stRunning = false
    private var stTestingServerId: String? = null
    private var stLivePhase: String = ""
    private val stQueuedServerIds = HashSet<String>()
    private val stCompletedServerIds = HashSet<String>()
    private var stTotalBatchCount = 0
    private var stCompletedBatchCount = 0
    private lateinit var bypassIrSwitchBg: FrameLayout
    private lateinit var bypassIrSwitchKnob: View
    private lateinit var dpiOffBtn: TextView
    private lateinit var dpiMciBtn: TextView
    private lateinit var dpiIrancellBtn: TextView
    private lateinit var dpiAutoBtn: TextView
    private lateinit var warpOffBtn: TextView
    private lateinit var warpSmartBtn: TextView
    private lateinit var warpFullBtn: TextView
    private lateinit var activeFlagView: CountryFlagView
    private lateinit var activeNameText: TextView
    private lateinit var homeAutoBestBadge: TextView
    private lateinit var homeWarpBadge: TextView
    private lateinit var activeSignalView: SignalBarsView
    private lateinit var activeMetaText: TextView
    private lateinit var sessionTrafficText: TextView
    private lateinit var homeLivePingPill: LinearLayout
    private lateinit var homeLivePingText: TextView

    // Screen 2: Server List Views + Connected Hero Card
    private lateinit var locationsContainer: LinearLayout
    private lateinit var locationsHeaderSection: View
    private lateinit var favFilterBtn: TextView

    // Interactive Swipe-Up / Pull-Down Sheet & Animated Dock State
    private var dockFloatAnimator: ObjectAnimator? = null
    private var gestureMode = 0 // 0=none, 1=home_track, 2=home_swiping_up, 3=servers_hdr_track, 4=servers_pulling_down
    private var gestureDownRawX = 0f
    private var gestureDownRawY = 0f
    private var gestureStartedOnDock = false
    private var gestureVelocity: VelocityTracker? = null
    private var isSheetTransitioning = false
    private var pageTransitionGen = 0
    private lateinit var connectedHeroCard: LinearLayout
    private lateinit var connHeroFlag: CountryFlagView
    private lateinit var connHeroName: TextView
    private lateinit var connHeroIp: TextView
    private lateinit var connHeroDown: TextView
    private lateinit var connHeroPingBox: LinearLayout
    private lateinit var connHeroSignal: SignalBarsView
    private lateinit var connHeroPing: TextView
    private lateinit var connHeroUp: TextView
    private lateinit var slideDisconnectView: SlideToDisconnectView
    private var isManualPingBusy = false
    private var pendingSmartAutoLaunch = false

    private lateinit var smartAutoBestCard: LinearLayout
    private lateinit var smartAutoIconOrb: FrameLayout
    private lateinit var smartAutoTogglePill: LinearLayout
    private lateinit var smartAutoToggleText: TextView
    private lateinit var smartAutoSwitchTrack: FrameLayout
    private lateinit var smartAutoSwitchKnob: View
    private lateinit var bestPingBtn: TextView
    private lateinit var bestSpeedBtn: TextView
    private lateinit var pingAllBtn: TextView
    private lateinit var speedAllBtn: TextView
    private lateinit var inlineSpeedBanner: LinearLayout
    private lateinit var inlineSpeedText: TextView
    private lateinit var inlineSpeedBar: ProgressBar
    private lateinit var searchBox: EditText
    private lateinit var serversListView: ListView
    private lateinit var serverAdapter: ServerListAdapter

    // Mobile Forest Server List State & Views
    private data class MobileForestTokens(
        val mainBg: String,
        val panelBg: String,
        val border: String,
        val inputBg: String,
        val cardElev: String,
        val textPrimary: String,
        val textSecondary: String,
        val expandedBg: String,
        val expandedBd: String,
        val rowDivider: String,
        val primaryBtn: String,
        val secondaryBtnBg: String,
        val secondaryBtnBd: String,
        val healthyPing: String,
        val slowPing: String,
        val signalUnlit: String,
        val switchOff: String
    )

    private data class MobileCountryGroup(
        val countryCode: String,
        val countryName: String,
        val nodes: List<ServerProfile>,
        val bestMs: Int
    )

    private val mobileCountryGroups = mutableListOf<MobileCountryGroup>()
    private val mobileExpandedCountries = HashMap<String, Boolean>()
    private val mobileShowAllCountries = HashSet<String>()
    private var mobileAnimatingExpandCode: String? = null
    private var serverListFilterMode: String = "all" // "all", "isp", "low_mult", "fav"
    private var forestPanelCollapsed: Boolean = false
    private var forestLastCheckedLabel: String = ""

    private lateinit var forestServerCountText: TextView
    private lateinit var forestLastSyncText: TextView
    private lateinit var forestFilterBtnBox: LinearLayout
    private lateinit var forestFilterBtnText: TextView
    private lateinit var forestFilterBtnIcon: ForestVectorIconView
    private lateinit var forestArtworkView: ForestIllustrationView
    private lateinit var forestPanelBodyBox: LinearLayout
    private lateinit var forestCollapseIcon: ForestVectorIconView
    private lateinit var forestStatusShieldIcon: ForestVectorIconView
    private lateinit var forestStatusText: TextView
    private lateinit var forestActiveFlag: CountryFlagView
    private lateinit var forestActiveCountryText: TextView
    private lateinit var forestActiveCityText: TextView
    private lateinit var forestConnTimerVal: TextView
    private lateinit var forestConnPingVal: TextView
    private lateinit var forestConnProtoVal: TextView
    private lateinit var forestConnIpVal: TextView
    private lateinit var forestConnSpeedRow: LinearLayout
    private lateinit var forestConnSpeedVal: TextView
    private lateinit var forestSmartSwitchTrack: FrameLayout
    private lateinit var forestSmartSwitchKnob: View
    private lateinit var forestMainActionBtn: LinearLayout
    private lateinit var forestMainActionText: TextView
    private lateinit var forestMainActionIcon: ForestVectorIconView

    // Screen 3 & 4: External Subs & Diagnostics
    private lateinit var subsContainer: LinearLayout
    private lateinit var subsListView: ListView
    private lateinit var subsAdapter: SubListAdapter

    private lateinit var logsContainer: LinearLayout
    private lateinit var logsTextView: TextView
    private lateinit var logsScrollView: ScrollView

    // Live TUN Process / App Routing & Usage Views
    private lateinit var tunAppsContainer: LinearLayout
    private lateinit var tunAppsPermBanner: LinearLayout
    private lateinit var tunAppsApplyBanner: TextView
    private lateinit var tunAppsSearchIn: EditText
    private lateinit var tunAppsLiveFilterBtn: TextView
    private lateinit var tunAppsAllFilterBtn: TextView
    private lateinit var tunAppsListView: ListView
    private lateinit var tunAppsEmptyText: TextView
    private lateinit var tunAppsAdapter: TunAppsListAdapter
    private lateinit var homeTunAppsChip: TextView
    private val visibleTunApps = mutableListOf<com.seyyedvpn.client.core.TunAppEntry>()
    private var cachedTunAppsSnapshot = listOf<com.seyyedvpn.client.core.TunAppEntry>()
    private var tunAppsLiveOnly = true
    private var tunAppsPendingHotReload = false
    private var tunAppsPollJob: Job? = null

    // Console, Smart TV & iPhone Hotspot / LAN VPN Share Views
    private lateinit var lanShareContainer: LinearLayout
    private lateinit var lanShareMasterCard: LinearLayout
    private lateinit var lanShareHeroIconOrb: FrameLayout
    private lateinit var lanShareHeroIconView: com.seyyedvpn.client.ui.LanShareVectorIconView
    private lateinit var lanShareSwitchTrack: FrameLayout
    private lateinit var lanShareSwitchThumb: View
    private lateinit var lanShareAdaptersRow: LinearLayout
    private lateinit var lanShareQrView: com.seyyedvpn.client.ui.LanShareQrView
    private lateinit var lanShareIpValueTxt: TextView
    private lateinit var lanShareHttpPortTxt: TextView
    private lateinit var lanShareSocksPortTxt: TextView
    private lateinit var lanShareCopyBtnBox: LinearLayout
    private lateinit var lanShareCopyBtnTxt: TextView
    private lateinit var lanShareCopyBtnIcon: com.seyyedvpn.client.ui.LanShareVectorIconView
    private lateinit var lanShareQrCaptionTxt: TextView
    private lateinit var lanQrModeWifiBox: LinearLayout
    private lateinit var lanQrModeWifiTxt: TextView
    private lateinit var lanQrModeWifiIcon: com.seyyedvpn.client.ui.LanShareVectorIconView
    private lateinit var lanQrModeTelegramBox: LinearLayout
    private lateinit var lanQrModeTelegramTxt: TextView
    private lateinit var lanQrModeTelegramIcon: com.seyyedvpn.client.ui.LanShareVectorIconView
    private lateinit var lanShareStepsListHost: LinearLayout
    private lateinit var lanTabConsoleBox: LinearLayout
    private lateinit var lanTabConsoleTxt: TextView
    private lateinit var lanTabConsoleIcon: com.seyyedvpn.client.ui.LanShareVectorIconView
    private lateinit var lanTabIphoneBox: LinearLayout
    private lateinit var lanTabIphoneTxt: TextView
    private lateinit var lanTabIphoneIcon: com.seyyedvpn.client.ui.LanShareVectorIconView
    private lateinit var lanTabTelegramBox: LinearLayout
    private lateinit var lanTabTelegramTxt: TextView
    private lateinit var lanTabTelegramIcon: com.seyyedvpn.client.ui.LanShareVectorIconView
    private lateinit var lanTabTvBox: LinearLayout
    private lateinit var lanTabTvTxt: TextView
    private lateinit var lanTabTvIcon: com.seyyedvpn.client.ui.LanShareVectorIconView
    private var selectedLanShareIp: String = ""
    private var lanShareGuideDeviceIdx: Int = 0
    private var lanShareTelegramQrMode: Boolean = false

    // Screen 5: AI Compatibility & IP-Rejection Radar
    private data class AiCardUiRefs(
        val card: LinearLayout,
        val logo: AiBrandLogoView,
        val statusPill: TextView,
        val detailText: TextView
    )
    private lateinit var aiRadarContainer: LinearLayout
    private lateinit var aiHeaderScorePill: TextView
    private lateinit var aiTargetFlagView: CountryFlagView
    private lateinit var aiTargetNameView: TextView
    private lateinit var aiTargetProtoView: TextView
    private lateinit var aiInlinePickerContainer: LinearLayout
    private lateinit var aiInlinePickerScroll: ScrollView
    private lateinit var aiDetectedIpView: TextView
    private lateinit var aiWarpToggleChip: TextView
    private lateinit var aiRunSingleBtn: TextView
    private lateinit var aiRunAllBtn: TextView
    private lateinit var aiClearResultsBtn: TextView
    private lateinit var aiScanStatusView: TextView
    private lateinit var aiScanProgBar: ProgressBar
    private lateinit var aiRecommendationCard: LinearLayout
    private lateinit var aiRecommendationText: TextView
    private lateinit var aiConnectRecommendedBtn: TextView
    private lateinit var aiLeaderboardSection: LinearLayout
    private lateinit var aiLeaderboardListBox: LinearLayout
    private val aiCardViews = LinkedHashMap<String, AiCardUiRefs>()
    private val aiTestedSummaries = mutableListOf<ServerAiScanSummary>()
    private var aiTargetProfile: ServerProfile? = null
    private var aiTestWithWarp = false
    private var aiRecommendUseWarp = false
    private var aiReturnScreen = "Home"
    private var aiScanJob: Job? = null

    // VibeFarsi Usage & Per-Link Consumption Analytics Views
    private lateinit var usageAnalyticsContainer: LinearLayout
    private lateinit var usageKpiTotalVal: TextView
    private lateinit var usageKpiTotalSub: TextView
    private lateinit var usageHeroSparkline: VibeFarsiSparklineView
    private lateinit var usageKpiTodayVal: TextView
    private lateinit var usageKpiTodaySub: TextView
    private lateinit var usageKpiTopFlag: CountryFlagView
    private lateinit var usageKpiTopVal: TextView
    private lateinit var usageKpiTopSub: TextView
    private lateinit var usageKpiTimeVal: TextView
    private lateinit var usageKpiTimeSub: TextView
    private lateinit var usageRange24hPill: TextView
    private lateinit var usageRange7dPill: TextView
    private lateinit var usageRange30dPill: TextView
    private lateinit var usageModeAreaPill: TextView
    private lateinit var usageModeGroupedPill: TextView
    private lateinit var usageModeStackedPill: TextView
    private lateinit var usageLegendDownWrap: LinearLayout
    private lateinit var usageLegendDownTxt: TextView
    private lateinit var usageLegendUpWrap: LinearLayout
    private lateinit var usageLegendUpTxt: TextView
    private lateinit var usageCartesianChart: VibeFarsiCartesianChartView
    private lateinit var usageDonutChart: VibeFarsiDonutChartView
    private lateinit var usageRadialGauge: VibeFarsiRadialGaugeView
    private lateinit var usageQuotaForecastTxt: TextView
    private lateinit var usageEmptyHintTxt: TextView
    private lateinit var usageRankingListBox: LinearLayout
    private var usageRangeKey = "7d"
    private var usageChartMode = VibeCartesianMode.AREA
    private var usageShowDown = true
    private var usageShowUp = true
    private var usageSelectedLinkKey: String? = null
    private var usageLiveTick = 0

    // Cloud Multi-Device & Cross-Platform Usage Views (inside Screen 6)
    private lateinit var usagePlatThisVal: TextView
    private lateinit var usagePlatThisSub: TextView
    private lateinit var usagePlatAndVal: TextView
    private lateinit var usagePlatAndSub: TextView
    private lateinit var usagePlatWinVal: TextView
    private lateinit var usagePlatWinSub: TextView
    private lateinit var usageCombinedSummaryTxt: TextView
    private lateinit var usageMyDevicesListBox: LinearLayout
    private lateinit var usageSubUsersSection: LinearLayout
    private lateinit var usageSubUsersEmptyTxt: TextView
    private lateinit var usageSubUsersListBox: LinearLayout
    private lateinit var usageDeletedSubsNoteTxt: TextView
    private var cachedCloudUsage: CloudUsageOverview? = null
    private var cloudUsageFetchBusy = false

    // Screen 7: Link-Owner Sub-Users & Quota Sharing Manager Views
    private lateinit var subUsersContainer: LinearLayout
    private lateinit var subUsersScrollView: ScrollView
    private lateinit var subPoolRawPlanView: TextView
    private lateinit var subSlotsPillView: TextView
    private lateinit var subSegPersonalView: View
    private lateinit var subSegAllocatedView: View
    private lateinit var subSegFreeView: View
    private lateinit var subOwnerShareValView: TextView
    private lateinit var subOwnerUsedSubView: TextView
    private lateinit var subAllocatedValView: TextView
    private lateinit var subAllocatedSubView: TextView
    private lateinit var subFreePoolValView: TextView
    private lateinit var subAllocatableHintView: TextView
    private lateinit var subOpenCreateModalBtn: TextView
    private lateinit var subEmptyCardView: LinearLayout
    private lateinit var subUsersListBox: LinearLayout
    private var activeSubUserEditorDialog: AlertDialog? = null
    private var subUsersActionBusy = false
    private var cachedSubUsersOverview: SubUsersOverview? = null
    private val recentSubPasswords = HashMap<String, String>()

    // Login / 2-Step Sign-Up Views
    private lateinit var loginSubtitleText: TextView
    private lateinit var loginTabSignIn: TextView
    private lateinit var loginTabSignUp: TextView
    private lateinit var signUpStepHeader: LinearLayout
    private lateinit var signUpStepBar1: View
    private lateinit var signUpStepBar2: View
    private lateinit var signUpStepBadgeText: TextView
    private lateinit var loginHintText: TextView
    private lateinit var loginCredsBox: LinearLayout
    private lateinit var loginUserLabel: TextView
    private lateinit var loginUserInput: EditText
    private lateinit var loginPassLabel: TextView
    private lateinit var loginPassInput: EditText
    private lateinit var loginStep2Box: LinearLayout
    private lateinit var signUpChosenUserText: TextView
    private lateinit var loginSubUrlInput: EditText
    private lateinit var loginSubmitBtn: TextView
    private lateinit var loginErrorText: TextView
    private lateinit var loginSwitchModeBtn: TextView

    private var clockJob: Job? = null
    private var speedTestJob: Job? = null
    private var initialSyncJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var pendingInstallApkFile: File? = null
    private var isBatchSpeedRunning = false
    private var isOpenSyncBusy = false
    private var lastOpenSyncAtMs = 0L
    private var wasStoppedInBackground = false
    private var lastStoppedAtMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingApnServerId = savedInstanceState?.getString(STATE_APN_SERVER)
        apnSettingsLeftApp = pendingApnServerId != null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { systemSplash ->
                if (introHasVideoFrame || introPlayedThisSession) {
                    systemSplash.remove()
                } else {
                    removeSystemSplash = systemSplash::remove
                }
            }
        }

        BackendApi.initDeviceContext(this)
        storage = StorageManager(this)
        settings = storage.loadSettings()
        if ((settings.uiStyle as String?).isNullOrBlank()) settings.uiStyle = "forest"
        settings.uiStyle = com.seyyedvpn.client.ThemeRemap.normalizeKey(settings.uiStyle)
        com.seyyedvpn.client.ThemeRemap.style = settings.uiStyle
        com.seyyedvpn.client.model.UiDigitLocalizer.isPersianUi = (settings.language == "fa")
        vault = storage.loadVault()

        if (vault.sessionToken.isNotBlank()) {
            if (vault.boundDeviceId.isNotBlank() && settings.deviceId != vault.boundDeviceId) {
                settings.deviceId = vault.boundDeviceId
                storage.saveSettings(settings)
            } else if (vault.boundDeviceId.isBlank()) {
                vault.boundDeviceId = settings.deviceId
                storage.saveVault(vault)
            }
        }

        rebuildCombinedProfiles()
        selectedProfile = allProfiles.firstOrNull { it.id == settings.selectedServerId }
            ?: allProfiles.firstOrNull()

        SeyyedVpnService.ensureCoreInitialized(this)

        rebuildEntireScreen()

        observeVpnState()
        startClockTicker()
        handleDeepLink(intent)

        uiScope.launch {
            val upd = BackendApi.checkUpdate(this@MainActivity, vpnTunnelConnected = latestSnapshot.state == TunnelState.CONNECTED)
            if (upd != null) {
                showAnnouncementIfNew(upd.announcements)
                if (upd.hasUpdate) showUpdateModal(upd)
            }
        }

        if (vault.sessionToken.isNotBlank() || vault.externalSubs.isNotEmpty()) {
            initialSyncJob = uiScope.launch { refreshAllLinksOnAppOpen(forceImmediate = true) }
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleDeepLink(intent)
    }

    override fun onStart() {
        super.onStart()
        watchingInternetProvider = true
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        internetProviderLookup.connectivity.registerNetworkCallback(request, internetProviderCallback)
        internetProviderLookup.connectivity.registerDefaultNetworkCallback(internetDefaultNetworkCallback)
        refreshInternetProvider(updatePublicIp = true)
        refreshProviderLogo()
        providerLogoTicker = uiScope.launch {
            while (isActive) {
                delay(60_000L)
                if (currentScreen == "Home") refreshProviderLogo()
            }
        }
        if (wasStoppedInBackground) {
            wasStoppedInBackground = false
            val closedElapsedMs = System.currentTimeMillis() - lastStoppedAtMs
            if (closedElapsedMs >= 1500L && pendingInstallApkFile == null) {
                initialSyncJob = uiScope.launch { refreshAllLinksOnAppOpen(forceImmediate = true) }
            }
        }
    }

    override fun onStop() {
        apnCheckJob?.cancel()
        watchingInternetProvider = false
        internetProviderLookup.connectivity.unregisterNetworkCallback(internetProviderCallback)
        internetProviderLookup.connectivity.unregisterNetworkCallback(internetDefaultNetworkCallback)
        internetProviderJob?.cancel()
        providerLogoTicker?.cancel()
        providerLogoRequest?.cancel()
        super.onStop()
        if (!isChangingConfigurations) {
            wasStoppedInBackground = true
            lastStoppedAtMs = System.currentTimeMillis()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_APN_SERVER, pendingApnServerId)
    }

    override fun onResume() {
        super.onResume()
        // Sync server selection if user switched servers directly inside the Home-Screen Widget
        try {
            val diskSettings = storage.loadSettings()
            if (diskSettings.selectedServerId.isNotBlank() &&
                (diskSettings.selectedServerId != settings.selectedServerId || diskSettings.smartAutoBest != settings.smartAutoBest)
            ) {
                settings.selectedServerId = diskSettings.selectedServerId
                settings.smartAutoBest = diskSettings.smartAutoBest
                if (allProfiles.isNotEmpty()) {
                    selectedProfile = allProfiles.firstOrNull { it.id == settings.selectedServerId } ?: selectedProfile
                }
                if (::homeContainer.isInitialized) {
                    updateActiveHeroCard()
                    if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
                }
            }
        } catch (_: Exception) {
        }
        val apk = pendingInstallApkFile
        if (apk != null && apk.exists()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()) {
                pendingInstallApkFile = null
                launchApkPackageInstaller(apk)
            }
        }
        if (currentScreen == "TunApps" && ::tunAppsContainer.isInitialized) {
            refreshTunAppsSnapshotAsync(fullRebuild = true)
        }

        resumeApnConnection()
    }

    override fun onPause() {
        super.onPause()
        if (pendingApnServerId != null) apnSettingsLeftApp = true
        com.seyyedvpn.client.service.SeyyedVpnWidgetProvider.refreshAll(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!introPlayedThisSession && introOverlay?.visibility == View.VISIBLE) {
            dismissIntroOverlay(immediate = false)
            return
        }
        if (isDrawerOpen && ::drawerOverlay.isInitialized && drawerOverlay.visibility == View.VISIBLE) {
            closeSideNavigationDrawer(animated = true)
            return
        }
        if (isTutorialOpen && ::tutorialOverlay.isInitialized && tutorialOverlay.visibility == View.VISIBLE) {
            if (activeTutorialStep > 1) showTutorialStep(activeTutorialStep - 1)
            else finishSpotlightTour()
            return
        }
        if (vault.sessionToken.isBlank() && loginMode == "signup" && signUpStep == 2) {
            setLoginModeUi("signup", 1)
            return
        }
        if (vault.sessionToken.isNotBlank() && currentScreen != "Home") {
            if (currentScreen == "AiRadar") {
                navigateToScreenAnimated(aiReturnScreen.ifBlank { "Home" })
            } else if (currentScreen == "TunApps") {
                exitTunAppsAndApplyIfNeeded()
            } else {
                navigateToScreenAnimated("Home")
            }
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun isPointInsideView(rawX: Float, rawY: Float, view: View): Boolean {
        if (!view.isShown || view.width <= 0 || view.height <= 0) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + view.width &&
            rawY >= loc[1] && rawY <= loc[1] + view.height
    }

    private fun recycleGestureVelocity() {
        gestureVelocity?.recycle()
        gestureVelocity = null
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!::homeContainer.isInitialized || isSheetTransitioning) {
            return super.dispatchTouchEvent(ev)
        }
        if ((::loginOverlay.isInitialized && loginOverlay.visibility == View.VISIBLE) ||
            introOverlay?.visibility == View.VISIBLE ||
            (isTutorialOpen && ::tutorialOverlay.isInitialized && tutorialOverlay.visibility == View.VISIBLE)
        ) {
            gestureMode = 0
            recycleGestureVelocity()
            return super.dispatchTouchEvent(ev)
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureMode = 0
                recycleGestureVelocity()
                if (currentScreen == "Home") {
                    val onPingOrAutoPill = (::homeLivePingPill.isInitialized && isPointInsideView(ev.rawX, ev.rawY, homeLivePingPill)) ||
                        (::homeAutoBestBadge.isInitialized && homeAutoBestBadge.visibility == View.VISIBLE && isPointInsideView(ev.rawX, ev.rawY, homeAutoBestBadge))
                    if (!onPingOrAutoPill) {
                        gestureStartedOnDock = ::tourServerSelector.isInitialized && isPointInsideView(ev.rawX, ev.rawY, tourServerSelector)
                        if (gestureStartedOnDock || ev.rawY >= dpF(88f)) {
                            gestureMode = 1
                            gestureDownRawX = ev.rawX
                            gestureDownRawY = ev.rawY
                            gestureVelocity = VelocityTracker.obtain().also { it.addMovement(ev) }
                            if (gestureStartedOnDock && ::tourServerSelector.isInitialized) {
                                dockFloatAnimator?.cancel()
                                tourServerSelector.animate().scaleX(0.986f).scaleY(0.986f).setDuration(90L).start()
                            }
                        }
                    }
                } else if (currentScreen == "Servers") {
                    if (::locationsHeaderSection.isInitialized && isPointInsideView(ev.rawX, ev.rawY, locationsHeaderSection)) {
                        gestureMode = 3
                        gestureDownRawX = ev.rawX
                        gestureDownRawY = ev.rawY
                        gestureVelocity = VelocityTracker.obtain().also { it.addMovement(ev) }
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (gestureMode != 0) {
                    gestureVelocity?.addMovement(ev)
                    val dx = abs(ev.rawX - gestureDownRawX)

                    if (gestureMode == 1 || gestureMode == 2) {
                        val dyUp = gestureDownRawY - ev.rawY // Positive = bottom-to-top upward swipe
                        if (gestureMode == 1) {
                            val trigger = if (gestureStartedOnDock) slop * 0.85f else slop * 1.45f
                            if (dyUp > trigger && dyUp > dx * 1.22f) {
                                gestureMode = 2
                                val cancelEv = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                                super.dispatchTouchEvent(cancelEv)
                                cancelEv.recycle()
                                dockFloatAnimator?.cancel()
                                if (::tourServerSelector.isInitialized) tourServerSelector.animate().cancel()
                            } else if (dx > slop * 2.1f || dyUp < -slop * 2.1f) {
                                if (gestureStartedOnDock) resetHomeDockAfterTouch()
                                gestureMode = 0
                                recycleGestureVelocity()
                            }
                        }

                        if (gestureMode == 2) {
                            val clamped = dyUp.coerceIn(0f, dpF(160f))
                            if (::tourServerSelector.isInitialized) {
                                tourServerSelector.translationY = -min(clamped * 0.48f, dpF(44f))
                                val sc = 1f + min(clamped / dpF(160f), 1f) * 0.024f
                                tourServerSelector.scaleX = sc
                                tourServerSelector.scaleY = sc
                            }
                            if (dyUp >= dpF(125f)) {
                                finishHomeSwipeGesture(open = true, dragPx = clamped)
                            }
                            return true
                        }
                    } else if (gestureMode == 3 || gestureMode == 4) {
                        val dyDown = ev.rawY - gestureDownRawY // Positive = top-to-bottom pull-down
                        if (gestureMode == 3) {
                            if (dyDown > slop * 1.25f && dyDown > dx * 1.22f) {
                                gestureMode = 4
                                val cancelEv = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                                super.dispatchTouchEvent(cancelEv)
                                cancelEv.recycle()
                                locationsContainer.animate().cancel()
                            } else if (dx > slop * 2.0f || dyDown < -slop * 2.0f) {
                                gestureMode = 0
                                recycleGestureVelocity()
                            }
                        }

                        if (gestureMode == 4) {
                            val d = dyDown.coerceAtLeast(0f)
                            val progress = (d / dpF(260f)).coerceIn(0f, 1f)
                            locationsContainer.translationY = d * 0.85f
                            locationsContainer.alpha = (1f - d / dpF(340f)).coerceIn(0.25f, 1f)

                            // Live parallax preview of Home Screen emerging underneath as user pulls down
                            homeContainer.visibility = View.VISIBLE
                            val hSc = 0.948f + progress * 0.052f
                            homeContainer.scaleX = hSc
                            homeContainer.scaleY = hSc
                            homeContainer.translationY = -dpF(14f) * (1f - progress)
                            homeContainer.alpha = 0.35f + progress * 0.65f
                            return true
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (gestureMode == 2) {
                    gestureVelocity?.addMovement(ev)
                    gestureVelocity?.computeCurrentVelocity(1000)
                    val vy = gestureVelocity?.yVelocity ?: 0f
                    val dyUp = gestureDownRawY - ev.rawY
                    val shouldOpen = ev.actionMasked == MotionEvent.ACTION_UP &&
                        (dyUp >= dpF(44f) || (dyUp >= dpF(20f) && vy < -620f))
                    finishHomeSwipeGesture(open = shouldOpen, dragPx = dyUp.coerceAtLeast(0f))
                    return true
                } else if (gestureMode == 1) {
                    if (gestureStartedOnDock) resetHomeDockAfterTouch()
                    gestureMode = 0
                    recycleGestureVelocity()
                } else if (gestureMode == 4) {
                    gestureVelocity?.addMovement(ev)
                    gestureVelocity?.computeCurrentVelocity(1000)
                    val vy = gestureVelocity?.yVelocity ?: 0f
                    val dyDown = ev.rawY - gestureDownRawY
                    val shouldClose = ev.actionMasked == MotionEvent.ACTION_UP &&
                        (dyDown >= dpF(56f) || vy > 680f)
                    gestureMode = 0
                    recycleGestureVelocity()
                    if (shouldClose) {
                        closeServersSheetAnimated()
                    } else {
                        locationsContainer.animate()
                            .translationY(0f)
                            .alpha(1f)
                            .setDuration(170L)
                            .setInterpolator(DecelerateInterpolator(1.5f))
                            .withEndAction {
                                if (currentScreen == "Servers") {
                                    homeContainer.visibility = View.GONE
                                    resetPageTransforms(homeContainer)
                                }
                            }
                            .start()
                    }
                    return true
                } else if (gestureMode == 3) {
                    gestureMode = 0
                    recycleGestureVelocity()
                }
            }
        }

        return super.dispatchTouchEvent(ev)
    }

    private fun resetHomeDockAfterTouch() {
        if (!::tourServerSelector.isInitialized) return
        tourServerSelector.animate()
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(140L)
            .withEndAction {
                if (currentScreen == "Home") startDockIdleFloat()
            }
            .start()
    }

    private fun finishHomeSwipeGesture(open: Boolean, dragPx: Float) {
        gestureMode = 0
        recycleGestureVelocity()
        if (::tourServerSelector.isInitialized) {
            tourServerSelector.animate().cancel()
            tourServerSelector.scaleX = 1f
            tourServerSelector.scaleY = 1f
            tourServerSelector.translationY = 0f
        }
        if (open) {
            openServersSheetAnimated(fromDragProgressPx = dragPx)
        } else {
            startDockIdleFloat()
        }
    }

    private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme.equals("seyyedvpn", true)) {
            val code = uri.lastPathSegment.orEmpty()
            if (code.isNotBlank() && vault.sessionToken.isBlank()) {
                setLoginModeUi("signup", 1)
                loginSubUrlInput.setText(code)
                loginHintText.text = if (settings.language == "fa") {
                    "کد اشتراک دریافت شد! ابتدا نام کاربری و رمز دلخواه خود را بسازید و در مرحله بعد ثبت‌نام را تکمیل کنید."
                } else {
                    "Subscription link detected! First choose your username & password, then confirm in Step 2."
                }
                loginHintText.visibility = View.VISIBLE
            }
        }
    }

    override fun onDestroy() {
        dismissSystemSplash()
        dockFloatAnimator?.cancel()
        recycleGestureVelocity()
        releaseIntroPlayer()
        updateDownloadJob?.cancel()
        speedTestJob?.cancel()
        aiScanJob?.cancel()
        tunAppsPollJob?.cancel()
        clockJob?.cancel()
        uiScope.cancel()
        super.onDestroy()
    }

    private fun T(key: String) = I18n.t(key, settings.language)

    private fun metricTypeface(): android.graphics.Typeface =
        if (settings.language == "fa") AppFonts.bold(this) else AppFonts.spaceBold(this)

    private fun requestNotifPermissionIfNeeded(forcePrompt: Boolean = false) {
        val push = com.seyyedvpn.client.service.SeyyedPushManager
        push.ensureChannels(this)
        if (vault.sessionToken.isNotBlank()) {
            push.tryFetchAndUploadFcmToken(this, vault.sessionToken)
        }
        if (push.hasNotificationPermission(this)) return
        if (!forcePrompt && push.wasPromptedOnce(this)) return
        push.markPromptedOnce(this)

        val isFa = settings.language == "fa"
        if (Build.VERSION.SDK_INT >= 33) {
            android.app.AlertDialog.Builder(this)
                .setTitle(if (isFa) "🔔 فعال‌سازی اعلان‌های Seyyed" else "🔔 Enable Seyyed Notifications")
                .setMessage(
                    if (isFa) "با اجازه شما، اپلیکیشن نزدیک شدن به پایان زمان یا حجم اشتراک را به‌صورت خودکار یادآوری می‌کند و اطلاعیه‌های مهم را ارسال می‌نماید."
                    else "With your permission, Seyyed will automatically remind you before your subscription or quota runs out and send important updates."
                )
                .setPositiveButton(if (isFa) "اجازه می‌دهم" else "Allow") { _, _ ->
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 9041)
                }
                .setNegativeButton(if (isFa) "فعلاً نه" else "Not now", null)
                .show()
        } else if (forcePrompt) {
            openAppNotificationSettings()
        }
    }

    private fun openAppNotificationSettings() {
        try {
            val intent = Intent().apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    action = android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
                    putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                } else {
                    action = android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                    data = android.net.Uri.parse("package:$packageName")
                }
            }
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 9041) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
            val isFa = settings.language == "fa"
            if (granted) {
                toast(if (isFa) "اعلان‌ها فعال شد ✓" else "Notifications enabled ✓")
                if (vault.sessionToken.isNotBlank()) {
                    com.seyyedvpn.client.service.SeyyedPushManager.tryFetchAndUploadFcmToken(this, vault.sessionToken)
                    uiScope.launch {
                        com.seyyedvpn.client.service.SeyyedPushManager.syncPendingNotifications(
                            this@MainActivity, vault.sessionToken, vault.account, isFa
                        )
                    }
                }
            }
        }
    }

    // ==================== BUILD ENTIRE CYBER REDESIGNED SCREEN ====================

    private fun rebuildEntireScreen(animateCrossFade: Boolean = false) {
        dockFloatAnimator?.cancel()
        if (!introPlayedThisSession && introOverlay != null) releaseIntroPlayer()
        @Suppress("DEPRECATION")
        window.statusBarColor = com.seyyedvpn.client.ThemeRemap.pc(bgCanvas)
        @Suppress("DEPRECATION")
        window.navigationBarColor = com.seyyedvpn.client.ThemeRemap.pc(bgCanvas)

        val isFa = settings.language == "fa"
        com.seyyedvpn.client.model.UiDigitLocalizer.isPersianUi = isFa

        rootStack = FrameLayout(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        globeView = CyberGlobeView(this).apply {
            isLightMode = settings.isLightTheme
            tunnelState = latestSnapshot.state
            visibility = View.GONE
        }
        rootStack.addView(globeView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val appShell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        mainContentStack = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        homeContainer = buildHomeScreen()
        locationsContainer = buildLocationsScreen()
        speedTestContainer = buildSpeedTestScreen()
        aiRadarContainer = buildAiRadarScreen()
        usageAnalyticsContainer = buildUsageAnalyticsScreen()
        subUsersContainer = buildSubUsersScreen()
        subsContainer = buildSubsScreen()
        tunAppsContainer = buildTunAppsScreen()
        lanShareContainer = buildLanShareScreen()
        internetStatusContainer = buildInternetStatusScreen()
        logsContainer = buildLogsScreen()

        mainContentStack.addView(homeContainer)
        mainContentStack.addView(locationsContainer)
        mainContentStack.addView(speedTestContainer)
        mainContentStack.addView(aiRadarContainer)
        mainContentStack.addView(usageAnalyticsContainer)
        mainContentStack.addView(subUsersContainer)
        mainContentStack.addView(subsContainer)
        mainContentStack.addView(tunAppsContainer)
        mainContentStack.addView(lanShareContainer)
        mainContentStack.addView(internetStatusContainer)
        mainContentStack.addView(logsContainer)

        bottomNavBar = buildBottomNavBar()
        appShell.addView(mainContentStack)
        appShell.addView(bottomNavBar)

        drawerOverlay = buildSideDrawerOverlay()
        tutorialOverlay = buildTutorialOverlay()
        loginOverlay = buildLoginOverlay()

        rootStack.addView(appShell)
        rootStack.addView(drawerOverlay)
        rootStack.addView(tutorialOverlay)
        rootStack.addView(loginOverlay)

        loginOverlay.visibility = if (vault.sessionToken.isBlank()) View.VISIBLE else View.GONE

        if (!introPlayedThisSession) {
            introHasVideoFrame = false
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.BLACK
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.BLACK
            val introView = buildIntroOverlay()
            introOverlay = introView
            rootStack.addView(introView)
        }

        rootStack.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            if (isTutorialOpen) {
                tutorialOverlay.post { positionTutorialSpotlight() }
            }
            insets
        }

        setContentView(rootStack)
        if (animateCrossFade) {
            rootStack.alpha = 0.5f
            rootStack.animate().alpha(1f).setDuration(195L).start()
        }

        refreshVisibleServers()
        updateBypassSwitchUi()
        updateWarpModeUi()
        updateAntiDpiModeUi()
        updateSmartAutoBestUi()
        updateActiveHeroCard()
        updateAccountPillUi()
        switchScreen(currentScreen)
        applySnapshotToHero(latestSnapshot)

        if (introPlayedThisSession && vault.sessionToken.isNotBlank()) {
            if (isTutorialOpen) {
                showTutorialStep(activeTutorialStep)
            } else if (!settings.spotlightTourDone) {
                showTutorialStep(1)
            }
        }
    }

    // ==================== SCREEN 1: REDESIGNED HERO HOME + BOTTOM NAV + GLASS SHEETS ====================

    private fun buildHomeScreen(): FrameLayout {
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme

        val shell = FrameLayout(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            clipChildren = false
            clipToPadding = false
        }

        // Full-bleed edge-to-edge living animated wave backdrop behind the entire Home screen
        homeWaveBgView = AnimatedWaveBackdropView(this).apply {
            isLightMode = isLight
            tunnelState = latestSnapshot.state
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        shell.addView(homeWaveBgView)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            clipChildren = false
            clipToPadding = false
        }

        // 1. Symmetric Top Bar: Dead-Center [S Logo + SEYYED], Start = Settings, End = Profile Avatar
        val header = FrameLayout(this).apply {
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(16f), dp(12f), dp(16f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58f))
        }

        val settingsGearBtn = TextView(this).apply {
            text = "⚙"
            gravity = Gravity.CENTER
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            background = makeRoundedBox(bgCard, borderCol, 18f)
            layoutParams = FrameLayout.LayoutParams(dp(36f), dp(36f), Gravity.START or Gravity.CENTER_VERTICAL)
            setOnClickListener { showSettingsDialog() }
        }
        header.addView(settingsGearBtn)

        val centerBrand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        val logoImg = ImageView(this).apply {
            setImageResource(R.drawable.seyyed_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(30f), dp(30f)).apply {
                marginEnd = dp(8f)
            }
        }
        val brandTitle = makeLabel("SEYYED", 17.5f, txtPrimary, bold = true).apply {
            typeface = AppFonts.spaceBold(this@MainActivity)
            letterSpacing = 0.05f
        }
        centerBrand.addView(logoImg)
        centerBrand.addView(brandTitle)
        header.addView(centerBrand)

        val avatarCircle = FrameLayout(this).apply {
            background = makeRoundedBox(if (isLight) "#EDE9FE" else "#1D1838", accentIndigo, 18f)
            layoutParams = FrameLayout.LayoutParams(dp(36f), dp(36f), Gravity.END or Gravity.CENTER_VERTICAL)
            setOnClickListener { showProfileBottomSheet() }
        }
        homeAvatarText = TextView(this).apply {
            text = (vault.account?.appUsername?.firstOrNull()?.uppercaseChar() ?: 'S').toString()
            gravity = Gravity.CENTER
            typeface = AppFonts.spaceBold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#5B21B6" else "#F6F6FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        }
        avatarCircle.addView(homeAvatarText)
        tourAccCard = avatarCircle
        header.addView(avatarCircle)
        root.addView(header)

        root.addView(View(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(borderCol))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f))
        })

        // Keep legacy detached references safely initialized for full compatibility
        langBtn = makeChip(if (isFa) "EN" else "FA", bgCard, borderCol, txtSecondary)
        themeBtn = makeChip(if (isLight) "🌙" else "☀", bgCard, borderCol, "#AE94FF")
        homeAccDot = View(this)
        accountPillUserText = makeLabel("user", 13f, txtPrimary, bold = true)
        accountExpPillBox = LinearLayout(this)
        accountPillExpText = makeLabel("", 10.5f, "#4FE4BD", bold = true)
        homeQuotaText = makeLabel("0.00 GB / ∞", 11f, txtSecondary, bold = true)
        homeQuotaPctText = makeLabel("", 10.5f, txtMuted, bold = true)
        homeQuotaFillView = View(this)
        dpiOffBtn = makeChip("", bgCard, bgCard, txtSecondary)
        dpiMciBtn = makeChip("", bgCard, bgCard, txtSecondary)
        dpiIrancellBtn = makeChip("", bgCard, bgCard, txtSecondary)
        dpiAutoBtn = makeChip("", bgCard, bgCard, txtSecondary)
        warpOffBtn = makeChip("", bgCard, bgCard, txtSecondary)
        warpSmartBtn = makeChip("", bgCard, bgCard, txtSecondary)
        warpFullBtn = makeChip("", bgCard, bgCard, txtSecondary)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(10f), dp(16f), dp(12f))
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        // Announcement Banner
        annBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBox("#246540E7", "#7B5BF2", 14f)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        val annCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        annTitleView = makeLabel("", 11.5f, "#AE94FF", bold = true)
        annBodyView = makeLabel("", 11f, txtPrimary)
        annCol.addView(annTitleView)
        annCol.addView(annBodyView)
        annBanner.addView(annCol)
        annBanner.addView(makeChip("✕", bgCard, borderCol, "#AE94FF").apply {
            setPadding(dp(7f), dp(3f), dp(7f), dp(3f))
            setOnClickListener {
                settings.dismissedAnnId = activeAnnId
                storage.saveSettings(settings)
                annBanner.visibility = View.GONE
            }
        })
        body.addView(annBanner)

        // 2. Corner Utility Row: ISP Carrier Pill (opens Radar) + Tools Drawer Button
        val utilRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val providerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(bgCard, borderCol, 12f)
            setPadding(dp(9f), dp(5f), dp(9f), dp(5f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { navigateToScreenAnimated("InternetStatus") }
        }
        internetProviderLogo = ImageView(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
            layoutParams = LinearLayout.LayoutParams(dp(26f), dp(18f)).apply { marginEnd = dp(6f) }
        }
        internetProviderText = makeLabel("", 11.2f, txtSecondary, bold = true).apply {
            maxWidth = dp(185f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        providerRow.addView(internetProviderLogo)
        providerRow.addView(internetProviderText)
        utilRow.addView(providerRow)

        utilRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(1f), 1f)
        })

        val menuBtn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = makeRoundedBox(bgCard, borderCol, 12f)
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(34f))
            addView(View(this@MainActivity).apply {
                background = makeRoundedBox(txtSecondary, txtSecondary, 1f)
                layoutParams = LinearLayout.LayoutParams(dp(15f), dp(1.8f)).apply { bottomMargin = dp(3.5f) }
            })
            addView(View(this@MainActivity).apply {
                background = makeRoundedBox("#8B5CFF", "#8B5CFF", 1f)
                layoutParams = LinearLayout.LayoutParams(dp(11f), dp(1.8f)).apply { bottomMargin = dp(3.5f) }
            })
            addView(View(this@MainActivity).apply {
                background = makeRoundedBox(txtSecondary, txtSecondary, 1f)
                layoutParams = LinearLayout.LayoutParams(dp(15f), dp(1.8f))
            })
            setOnClickListener { openSideNavigationDrawer() }
        }
        tourMenuBtn = menuBtn
        utilRow.addView(menuBtn)
        body.addView(utilRow)

        internetRadarSummaryPill = makeLabel("", 10f, txtMuted, bold = true).apply {
            visibility = View.GONE
            setOnClickListener { navigateToScreenAnimated("InternetStatus") }
        }

        // 3. Hero Status + Floating Space Grotesk Timer
        val statusBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6f), 0, dp(2f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        statusDotView = View(this).apply {
            background = makeCircle("#858AA4")
            layoutParams = LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { marginEnd = dp(6f) }
        }
        statusTextView = makeLabel(T("Disconnected"), 14.5f, txtSecondary, bold = true).apply {
            gravity = Gravity.CENTER
        }
        statusRow.addView(statusDotView)
        statusRow.addView(statusTextView)
        statusBlock.addView(statusRow)

        timerHudPill = FrameLayout(this).apply {
            background = null
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2f)
            }
        }
        timerTextView = makeLabel(com.seyyedvpn.client.model.UiDigitLocalizer.digits("00:00:00"), 35f, txtPrimary, bold = true).apply {
            typeface = metricTypeface()
            letterSpacing = if (isFa) 0.02f else 0.05f
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        timerHudPill.addView(timerTextView)
        statusBlock.addView(timerHudPill)

        securitySubTextView = makeLabel("", 11f, txtMuted, bold = false).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(1f)
            }
        }
        statusBlock.addView(securitySubTextView)
        body.addView(statusBlock)

        // 4. Center Glowing Orb Power Canvas over the Full-Bleed Animated Wave Backdrop
        val heroStage = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        powerButtonView = PowerRingButtonView(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(276f), dp(276f), Gravity.CENTER)
            setOnClickListener { onPowerButtonClicked() }
        }
        heroStage.addView(powerButtonView)

        val soundToggleChip = TextView(this).apply {
            text = if (settings.switchSoundEnabled) "🔊" else "🔇"
            alpha = if (settings.switchSoundEnabled) 0.88f else 0.45f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            background = makeRoundedBox(if (isLight) "#FFFFFF" else "#1A1E36", borderCol, 16f)
            layoutParams = FrameLayout.LayoutParams(dp(32f), dp(32f), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(4f)
                marginEnd = dp(4f)
            }
            setOnClickListener {
                settings.switchSoundEnabled = !settings.switchSoundEnabled
                storage.saveSettings(settings)
                text = if (settings.switchSoundEnabled) "🔊" else "🔇"
                alpha = if (settings.switchSoundEnabled) 0.88f else 0.45f
                if (settings.switchSoundEnabled) {
                    playPowerSwitchSound(turningOn = true)
                }
                toast(
                    if (settings.language == "fa") {
                        if (settings.switchSoundEnabled) "🔊 صدای کلید اتصال فعال شد" else "🔇 صدای کلید اتصال بی‌صدا شد"
                    } else {
                        if (settings.switchSoundEnabled) "🔊 Switch sound enabled" else "🔇 Switch sound muted"
                    }
                )
            }
        }
        heroStage.addView(soundToggleChip)
        body.addView(heroStage)

        // 5. Public IP Row (Tap copies IP; Long-press toggles privacy mask)
        publicIpText = makeLabel("🌐 ---.---.---.---", 12.2f, txtSecondary, bold = false).apply {
            typeface = AppFonts.spaceMedium(this@MainActivity)
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(12f), dp(3f), dp(12f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            setOnClickListener {
                if (!publicIp.startsWith("---")) {
                    copyTextToClipboard("Seyyed IP", publicIp)
                    toast(if (settings.language == "fa") "آی‌پی کپی شد: $publicIp" else "IP copied: $publicIp")
                } else {
                    ipMasked = !ipMasked
                    updateIpText()
                }
            }
            setOnLongClickListener {
                ipMasked = !ipMasked
                updateIpText()
                true
            }
        }
        body.addView(publicIpText)

        // 6. Active Server Card
        val serverSelector = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBox(
                if (isLight) "#FFFFFF" else "#18162C",
                if (isLight) "#DCE0EC" else "#312B54",
                18f
            )
            setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
            setOnClickListener { navigateToScreenAnimated("Servers") }
        }
        tourServerSelector = serverSelector

        activeFlagView = CountryFlagView(this).apply {
            isCircular = true
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginEnd = dp(11f) }
        }
        serverSelector.addView(activeFlagView)

        val srvInfoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val srvTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        activeNameText = makeLabel(T("NoLocation"), 14f, txtPrimary, bold = true).apply {
            gravity = Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        homeAutoBestBadge = TextView(this).apply {
            text = T("SmartAutoBadge")
            typeface = AppFonts.bold(this@MainActivity)
            includeFontPadding = false
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#4FE4BD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            background = makeRoundedBox("#224FE4BD", "#664FE4BD", 7f)
            setPadding(dp(5f), dp(1.5f), dp(5f), dp(1.5f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6f)
            }
            setOnClickListener { disableSmartAutoFromHomeBadge() }
        }
        homeActiveMultiplierBadge = TextView(this).apply {
            typeface = AppFonts.bold(this@MainActivity)
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.2f)
            setPadding(dp(8f), 0, dp(8f), 0)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(20f)).apply {
                marginStart = dp(6f)
            }
        }
        homeWarpBadge = TextView(this).apply {
            text = "⚡ WARP"
            typeface = AppFonts.spaceBold(this@MainActivity)
            includeFontPadding = false
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setTextColor(if (isLight) Color.WHITE else Color.parseColor("#FFD29D"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.2f)
            background = makePureNeonCapsule(
                if (isLight) "#FF6200" else "#3DFF6200",
                if (isLight) "#F43F5E" else "#38F43F5E",
                if (isLight) "#FF9E44" else "#FF8C24"
            )
            setPadding(dp(8f), 0, dp(8f), 0)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(20f)).apply {
                marginStart = dp(5f)
            }
        }
        activeNameText.maxWidth = dp(158f)
        srvTitleRow.addView(activeNameText)
        srvTitleRow.addView(homeActiveMultiplierBadge)
        srvTitleRow.addView(homeAutoBestBadge)
        srvTitleRow.addView(homeWarpBadge)

        val srvSubRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2f)
            }
        }
        activeMetaText = makeLabel("VLESS", 10.5f, txtMuted, bold = true).apply {
            typeface = AppFonts.spaceMedium(this@MainActivity)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val dotSep = makeLabel(" • ", 10.5f, txtMuted)
        sessionTrafficText = makeLabel(com.seyyedvpn.client.model.UiDigitLocalizer.digits("0.0 MB"), 10.5f, txtMuted, bold = false).apply {
            typeface = metricTypeface()
        }
        srvSubRow.addView(activeMetaText)
        srvSubRow.addView(dotSep)
        srvSubRow.addView(sessionTrafficText)
        srvInfoCol.addView(srvTitleRow)
        srvInfoCol.addView(srvSubRow)
        serverSelector.addView(srvInfoCol)

        homeLivePingPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox("#184FE4BD", "#444FE4BD", 11f)
            setPadding(dp(8f), dp(5f), dp(8f), dp(5f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6f)
                marginEnd = dp(6f)
            }
            setOnClickListener { manualTestActivePing() }
        }
        activeSignalView = SignalBarsView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(12f), dp(10f)).apply { marginEnd = dp(4f) }
        }
        homeLivePingText = makeLabel(T("TapTestPing"), 11f, accentEmerald, bold = true).apply {
            typeface = metricTypeface()
        }
        homeLivePingPill.addView(activeSignalView)
        homeLivePingPill.addView(homeLivePingText)
        serverSelector.addView(homeLivePingPill)

        serverSelector.addView(makeLabel(if (isFa) "‹" else "›", 19f, txtMuted, bold = true).apply {
            setPadding(dp(2f), 0, dp(2f), 0)
        })
        body.addView(serverSelector)

        // 7. Dual Live Speed Sparkline Cards (Theme-Aware Emerald & Violet + Crisp Alignment)
        val speedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }

        val dlCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 16f)
            setPadding(dp(11f), dp(9f), dp(11f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(5f)
            }
        }
        val dlTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dlTop.addView(makeLabel(if (isFa) "↓ دانلود" else "↓ Down", 10.8f, txtMuted, bold = true).apply {
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        downSpeedText = makeLabel(com.seyyedvpn.client.model.UiDigitLocalizer.digits("0.0 KB/s"), 12.4f, accentEmerald, bold = true).apply {
            typeface = metricTypeface()
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        dlTop.addView(downSpeedText)
        dlCard.addView(dlTop)
        homeDownSparkline = LiveSpeedSparklineView(this, accentEmerald).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26f)).apply {
                topMargin = dp(5f)
            }
        }
        dlCard.addView(homeDownSparkline)

        val ulCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 16f)
            setPadding(dp(11f), dp(9f), dp(11f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(5f)
            }
        }
        val ulTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        ulTop.addView(makeLabel(if (isFa) "↑ آپلود" else "↑ Up", 10.8f, txtMuted, bold = true).apply {
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        upSpeedText = makeLabel(com.seyyedvpn.client.model.UiDigitLocalizer.digits("0.0 KB/s"), 12.4f, accentViolet, bold = true).apply {
            typeface = metricTypeface()
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        ulTop.addView(upSpeedText)
        ulCard.addView(ulTop)
        homeUpSparkline = LiveSpeedSparklineView(this, accentViolet).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26f)).apply {
                topMargin = dp(5f)
            }
        }
        ulCard.addView(homeUpSparkline)

        speedRow.addView(dlCard)
        speedRow.addView(ulCard)
        body.addView(speedRow)

        // 8. Two Bottom Shortcut Cards: Smart Connect (اتصال هوشمند) + WARP (وارپ)
        // (Legacy Shield shortcut code preserved below in hidden view for future restoration)
        homeShieldValueText = TextView(this)
        val shortcutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        homeSmartCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBox(bgCard, if (settings.smartAutoBest) accentEmerald else borderCol, 16f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(5f)
            }
            setOnClickListener { toggleSmartAutoSwitchOnly() }
        }
        tourQuickRow = homeSmartCard
        val smartHomeCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        smartHomeCol.addView(makeLabel(if (isFa) "⚡ اتصال هوشمند" else "⚡ Smart Connect", 12.2f, txtPrimary, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        homeSmartValueText = makeLabel(
            if (settings.smartAutoBest) (if (isFa) "روشن • خودکار" else "On • Auto") else (if (isFa) "خاموش" else "Off"),
            10.8f,
            if (settings.smartAutoBest) accentEmerald else txtMuted,
            bold = settings.smartAutoBest
        ).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2f)
            }
        }
        smartHomeCol.addView(homeSmartValueText)
        homeSmartCard.addView(smartHomeCol)
        homeSmartCard.addView(makeLabel(if (isFa) "‹" else "›", 16f, txtMuted, bold = true))

        val warpCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 16f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(5f)
            }
            setOnClickListener { showWarpBottomSheet() }
        }
        tourWarpRow = warpCard
        val warpCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        warpCol.addView(makeLabel(if (isFa) "☁ وارپ (هوش مصنوعی)" else "☁ WARP (AI)", 11.8f, txtPrimary, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        homeWarpValueText = makeLabel(if (isFa) "خاموش" else "Off", 10.8f, txtMuted, bold = false).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2f)
            }
        }
        warpCol.addView(homeWarpValueText)
        warpCard.addView(warpCol)
        warpCard.addView(makeLabel(if (isFa) "‹" else "›", 16f, txtMuted, bold = true))

        shortcutRow.addView(homeSmartCard)
        shortcutRow.addView(warpCard)
        body.addView(shortcutRow)

        updateInternetProviderUi()
        root.addView(body)
        shell.addView(root)
        return shell
    }

    private fun buildBottomNavBar(): LinearLayout {
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        bottomNavIndicators.clear()
        bottomNavLabels.clear()
        bottomNavIcons.clear()

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#FFFFFF" else "#0C0D18"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        shell.addView(View(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(borderCol))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f))
        })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(62f))
        }

        val tabs = listOf(
            Pair("Home", if (isFa) "خانه" else "Home"),
            Pair("Servers", if (isFa) "سرورها" else "Servers"),
            Pair("SpeedTest", if (isFa) "تست سرعت" else "Speed"),
            Pair("InternetStatus", if (isFa) "رادار" else "Radar"),
            Pair("Usage", if (isFa) "مصرف" else "Usage")
        )

        for ((screenKey, label) in tabs) {
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener { navigateToScreenAnimated(screenKey) }
            }
            val indicator = View(this).apply {
                background = makeRoundedBox(accentIndigo, accentIndigo, 2f)
                layoutParams = LinearLayout.LayoutParams(dp(26f), dp(2.5f)).apply {
                    bottomMargin = dp(6f)
                }
            }
            val iconView = BottomNavIconView(this, screenKey).apply {
                iconColor = com.seyyedvpn.client.ThemeRemap.pc(txtMuted)
                layoutParams = LinearLayout.LayoutParams(dp(22f), dp(22f))
            }
            val labelTv = makeLabel(label, 10f, txtMuted, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(3f)
                }
            }
            tab.addView(indicator)
            tab.addView(iconView)
            tab.addView(labelTv)
            bottomNavIndicators[screenKey] = indicator
            bottomNavIcons[screenKey] = iconView
            bottomNavLabels[screenKey] = labelTv
            row.addView(tab)
        }

        shell.addView(row)
        return shell
    }

    private fun updateBottomNavSelection(screen: String) {
        if (!::bottomNavBar.isInitialized) return
        val primaryTabs = setOf("Home", "Servers", "SpeedTest", "InternetStatus", "Usage")
        bottomNavBar.visibility = if (screen in primaryTabs) View.VISIBLE else View.GONE
        for ((key, indicator) in bottomNavIndicators) {
            val active = (key == screen)
            indicator.visibility = if (active) View.VISIBLE else View.INVISIBLE
            indicator.background = makeRoundedBox(accentIndigo, accentIndigo, 2f)
            bottomNavIcons[key]?.let { iv ->
                iv.isActiveTab = active
                iv.iconColor = com.seyyedvpn.client.ThemeRemap.pc(if (active) accentIndigo else txtMuted)
            }
            bottomNavLabels[key]?.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (active) txtPrimary else txtMuted))
        }
    }

    private fun showShieldBottomSheet() {
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window?.setGravity(Gravity.BOTTOM)
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(if (isLight) "#FFFFFF" else "#11131F", borderCol, 24f)
            setPadding(dp(18f), dp(12f), dp(18f), dp(22f))
        }
        sheet.addView(View(this).apply {
            background = makeRoundedBox(borderCol, borderCol, 3f)
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12f)
            }
        })
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        hdr.addView(makeLabel(if (isFa) "🛡 سپر عبور هوشمند (Anti-DPI)" else "🛡 Anti-DPI Shield", 15.5f, txtPrimary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hdr.addView(makeChip(if (isFa) "راهنما ؟" else "Guide ?", bgInput, borderCol, "#AE94FF").apply {
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            setOnClickListener { showAntiDpiInfoDialog() }
        })
        sheet.addView(hdr)

        val currentNorm = when (settings.oobDpiMode.trim().lowercase()) {
            "oob", "mci", "on" -> "oob"
            "fraga", "irancell" -> "fragA"
            "auto" -> "auto"
            else -> "off"
        }
        val options = listOf(
            Triple("off", if (isFa) "خاموش (استاندارد)" else "Off (Standard)", if (isFa) "اتصال مستقیم و پایدار بدون تغییر بسته‌ها" else "Direct stable connection without packet changes"),
            Triple("auto", if (isFa) "خودکار (هوشمند)" else "Auto (Smart)", if (isFa) "تشخیص خودکار اپراتور و انتخاب بهترین سپر" else "Auto-detect carrier and pick optimal shield"),
            Triple("oob", if (isFa) "همراه اول و پیشگامان (OOB)" else "MCI & Pishgaman (OOB)", if (isFa) "تکنیک TCP OOB مخصوص فایروال همراه اول و پیشگامان" else "TCP OOB bypass for MCI & Pishgaman firewalls"),
            Triple("fragA", if (isFa) "ایرانسل و مخابرات (fragA)" else "Irancell & TCI (fragA)", if (isFa) "فرگمنت دو مرحله‌ای مخصوص ایرانسل و مخابرات" else "Multi-stage TLS fragment for Irancell & TCI")
        )
        for ((modeKey, title, desc) in options) {
            val active = (modeKey == currentNorm)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedBox(
                    if (active) bgCardElevated else bgInput,
                    if (active) "#7B5BF2" else borderCol,
                    15f
                )
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8f)
                }
                setOnClickListener {
                    setAntiDpiMode(modeKey)
                    dlg.dismiss()
                }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(makeLabel(title, 13.5f, if (active) txtPrimary else txtSecondary, bold = true))
            col.addView(makeLabel(desc, 11f, txtMuted).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2f)
                }
            })
            row.addView(col)
            if (active) {
                row.addView(makeLabel("✓", 15f, "#4FE4BD", bold = true).apply {
                    setPadding(dp(8f), 0, 0, 0)
                })
            }
            sheet.addView(row)
        }

        dlg.setContentView(sheet)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun showWarpBottomSheet() {
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window?.setGravity(Gravity.BOTTOM)
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(if (isLight) "#FFFFFF" else "#11131F", borderCol, 24f)
            setPadding(dp(18f), dp(12f), dp(18f), dp(22f))
        }
        sheet.addView(View(this).apply {
            background = makeRoundedBox(borderCol, borderCol, 3f)
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12f)
            }
        })
        sheet.addView(makeLabel(if (isFa) "☁ کلودفلر وارپ • هوش مصنوعی" else "☁ Cloudflare WARP (AI)", 15.5f, txtPrimary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        })

        val currentMode = settings.warpMode.coerceIn(0, 2)
        val options = listOf(
            Triple(0, if (isFa) "خاموش" else "Off", if (isFa) "عبور مستقیم ترافیک از آی‌پی سرور انتخابی" else "Use server IP directly without WARP chain"),
            Triple(1, if (isFa) "هوشمند (Smart WARP)" else "Smart WARP", if (isFa) "مخصوص ChatGPT، Gemini، Claude و سرویس‌های حساس به IP" else "Routes AI & IP-sensitive services via Cloudflare WARP"),
            Triple(2, if (isFa) "کامل (Full WARP)" else "Full WARP", if (isFa) "عبور تمام ترافیک خروجی از آی‌پی تمیز کلودفلر" else "Routes all outbound traffic through Cloudflare WARP")
        )
        for ((modeInt, title, desc) in options) {
            val active = (modeInt == currentMode)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedBox(
                    if (active) bgCardElevated else bgInput,
                    if (active) "#7B5BF2" else borderCol,
                    15f
                )
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8f)
                }
                setOnClickListener {
                    setWarpMode(modeInt)
                    dlg.dismiss()
                }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(makeLabel(title, 13.5f, if (active) txtPrimary else txtSecondary, bold = true))
            col.addView(makeLabel(desc, 11f, txtMuted).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2f)
                }
            })
            row.addView(col)
            if (active) {
                row.addView(makeLabel("✓", 15f, "#4FE4BD", bold = true).apply {
                    setPadding(dp(8f), 0, 0, 0)
                })
            }
            sheet.addView(row)
        }

        dlg.setContentView(sheet)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun showProfileBottomSheet() {
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        val acc = vault.account
        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window?.setGravity(Gravity.BOTTOM)
        }
        val scroll = ScrollView(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(if (isLight) "#FFFFFF" else "#11131F", borderCol, 24f)
            setPadding(dp(18f), dp(12f), dp(18f), dp(22f))
        }
        sheet.addView(View(this).apply {
            background = makeRoundedBox(borderCol, borderCol, 3f)
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12f)
            }
        })

        val accCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCardElevated, "#4A3F7A", 18f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        val accTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        val uname = acc?.appUsername?.ifBlank { acc.pgUsername } ?: "—"
        accTop.addView(makeLabel(uname, 15.5f, txtPrimary, bold = true).apply {
            typeface = AppFonts.spaceBold(this@MainActivity)
            gravity = if (isFa) (Gravity.RIGHT or Gravity.CENTER_VERTICAL) else (Gravity.LEFT or Gravity.CENTER_VERTICAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12f)
            }
        })
        val daysStr = if (acc == null || acc.expireUnix <= 0L) {
            T("UnlimitedLong")
        } else {
            val diff = (acc.expireUnix * 1000L) - System.currentTimeMillis()
            if (diff <= 0L) T("ExpiredLong")
            else "${com.seyyedvpn.client.model.UiDigitLocalizer.digits((((diff / (1000L * 3600L * 24L)) + 1L).toInt()).toString())} ${T("DaysLeftLong")}"
        }
        accTop.addView(makeChip(daysStr, if (isLight) "#18047857" else "#1F4FE4BD", if (isLight) "#55047857" else "#554FE4BD", accentEmerald).apply {
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8f)
            }
        })
        accTop.addView(makeChip("↻", bgInput, borderCol, accentViolet).apply {
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            setOnClickListener {
                dlg.dismiss()
                uiScope.launch { syncAccountSilent(notifyUser = true) }
            }
        })
        accCard.addView(accTop)

        val quotaLine = if (acc == null) "0.00 GB / ∞"
        else if (acc.totalBytes > 0L) "\u200E${SubscriptionItem.formatBytes(acc.usedBytes)} / ${SubscriptionItem.formatBytes(acc.totalBytes)}\u200E"
        else "\u200E${SubscriptionItem.formatBytes(acc.usedBytes)}\u200E / ${if (isFa) "نامحدود" else "Unlimited"}"
        val pct = if (acc != null && acc.totalBytes > 0L) ((acc.usedBytes.toDouble() / acc.totalBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100) else 15
        accCard.addView(makeLabel(quotaLine, 12f, txtSecondary, bold = true).apply {
            typeface = metricTypeface()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            }
        })
        val barTrack = FrameLayout(this).apply {
            background = makeRoundedBox(bgInput, bgInput, 4f)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6f))
        }
        val barColor = if (pct >= 90) accentRed else if (pct >= 75) accentAmber else accentEmerald
        val barFill = View(this).apply {
            background = makeRoundedBox(barColor, barColor, 4f)
            layoutParams = FrameLayout.LayoutParams(dp(12f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
        }
        barTrack.addView(barFill)
        barTrack.post {
            val w = (barTrack.width * (pct / 100f)).toInt().coerceAtLeast(dp(6f))
            barFill.layoutParams = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
        }
        accCard.addView(barTrack)

        // Hardware Device Code Copy Pill inside User Card
        val devCodePill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBox("#14818CF8", "#30818CF8", 10f)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10f)
            }
            setOnClickListener {
                copyHardwareDeviceCode()
            }
        }
        devCodePill.addView(makeLabel("🔑 ${BackendApi.hardwareDeviceCode}", 10.2f, accentViolet, bold = true).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        devCodePill.addView(makeLabel(if (isFa) "کپی کد دستگاه" else "COPY ID", 9.5f, accentIndigo, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6f)
            }
        })
        accCard.addView(devCodePill)

        sheet.addView(accCard)

        fun addActionRow(title: String, accentHex: String = txtPrimary, onClick: () -> Unit) {
            sheet.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedBox(bgInput, borderCol, 13f)
                setPadding(dp(13f), dp(12f), dp(13f), dp(12f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8f)
                }
                addView(makeLabel(title, 13.2f, accentHex, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(makeLabel(if (isFa) "‹" else "›", 16f, txtMuted, bold = true))
                setOnClickListener {
                    dlg.dismiss()
                    onClick()
                }
            })
        }

        if (acc?.isSubUser != true) {
            addActionRow(if (isFa) "📋 کپی لینک اشتراک (لینک ساب)" else "📋 Copy Subscription Link", accentEmerald) {
                val existing = vault.account?.subUrl.orEmpty().trim()
                if (existing.isNotEmpty()) {
                    copyTextToClipboard("Seyyed Sub", existing)
                    toast(if (isFa) "لینک اشتراک کپی شد ✓" else "Subscription link copied ✓")
                } else {
                    uiScope.launch {
                        syncAccountSilent(notifyUser = false)
                        val fresh = vault.account?.subUrl.orEmpty().trim()
                        if (fresh.isNotEmpty()) {
                            copyTextToClipboard("Seyyed Sub", fresh)
                            toast(if (isFa) "لینک اشتراک کپی شد ✓" else "Subscription link copied ✓")
                        } else {
                            toast(if (isFa) "لینک اشتراک برای این حساب ثبت نشده است" else "No subscription URL available")
                        }
                    }
                }
            }
            addActionRow(if (isFa) "👥 مدیریت کاربران زیرمجموعه" else "👥 Sub-Users & Sharing", accentViolet) {
                navigateToScreenAnimated("SubUsers")
            }
        }
        addActionRow(if (isFa) "💎 خرید / تمدید اشتراک (آنی)" else "💎 Buy / Renew Subscription", accentEmerald) {
            openInAppShop("renew")
        }
        addActionRow(if (isFa) "🔐 تغییر نام کاربری و رمز عبور" else "🔐 Change Username & Password") {
            showChangeCredentialsDialog()
        }
        addActionRow(if (isFa) "🚪 خروج از حساب کاربری" else "🚪 Sign Out", accentRed) {
            performLogout()
        }

        scroll.addView(sheet)
        dlg.setContentView(scroll)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    // ==================== DEDICATED FULL-LIST LIVE NEON SPEED TEST SCREEN ====================

    private fun updateSpeedTestProgressVisual(completed: Int, total: Int, phaseText: String) {
        val isFa = settings.language == "fa"
        val pct = if (total > 0) ((completed.toFloat() / total.toFloat()) * 100f).toInt().coerceIn(0, 100) else 0
        if (::stPhaseLabel.isInitialized) stPhaseLabel.text = phaseText
        if (::stCounterLabel.isInitialized) {
            stCounterLabel.text = if (total > 0) {
                if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits("$completed از $total سرور • $pct٪")
                else "$completed/$total • $pct%"
            } else {
                ""
            }
        }
        if (::stProgressBar.isInitialized) stProgressBar.progress = pct
        if (::stProgressTrack.isInitialized && ::stProgressFill.isInitialized) {
            stProgressTrack.post {
                val trackW = stProgressTrack.width
                if (trackW > 0) {
                    val targetW = ((trackW * pct) / 100f).toInt().coerceIn(if (pct > 0) dp(8f) else 0, trackW)
                    val lp = stProgressFill.layoutParams
                    lp.width = targetW
                    stProgressFill.layoutParams = lp
                }
            }
        }
    }

    private fun buildSpeedTestScreen(): LinearLayout {
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        val tk = com.seyyedvpn.client.ui.ServerListTokens.forTheme(isLight)
        val dir = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(tk.mainBg))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // ── 1. HEADER (68dp, padding 16dp): Amber Lightning + Title + Subtitle | Stop Button ──
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = dir
            minimumHeight = dp(68f)
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val boltBadge = FrameLayout(this).apply {
            background = makeRawRoundedBox(if (isLight) "#FEF3C7" else "#262014", if (isLight) "#FCD34D" else "#5E4920", 12f, 1f)
            layoutParams = LinearLayout.LayoutParams(dp(38f), dp(38f)).apply { marginEnd = dp(11f) }
        }
        boltBadge.addView(com.seyyedvpn.client.ui.ServerListVectorIconView(this, "bolt").apply {
            tintColor = Color.parseColor(tk.warning)
            layoutParams = FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER)
        })
        hdr.addView(boltBadge)

        val hdrTitleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = dir
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            }
        }
        hdrTitleCol.addView(TextView(this).apply {
            text = if (isFa) "تست سرعت سرورها" else "Server Speed Test"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21.5f)
            includeFontPadding = false
        })
        hdrTitleCol.addView(TextView(this).apply {
            text = if (isFa) "بررسی سرعت و پایداری سرورها" else "Measure server throughput & stability"
            typeface = AppFonts.regular(this@MainActivity)
            setTextColor(Color.parseColor(tk.textSecondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2f)
            }
        })
        hdr.addView(hdrTitleCol)

        // Stop Button (Section 13: visible only during active testing)
        stStopBtn = TextView(this).apply {
            text = if (isFa) "■ توقف" else "■ Stop"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(if (isLight) "#DC2626" else "#FF627B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            minimumWidth = dp(74f)
            minimumHeight = dp(36f)
            background = makeRawRoundedBox(if (isLight) "#FEE2E2" else "#301923", "#F34F69", 13f, 1.1f)
            setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
            visibility = View.GONE
            setOnClickListener { speedTestJob?.cancel() }
        }
        hdr.addView(stStopBtn)
        root.addView(hdr)

        // ── 2. PRIMARY ACTIONS (Two equal-width buttons, 48dp height, 9dp gap) ──
        val topBtnsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = dir
            setPadding(dp(16f), dp(2f), dp(16f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        stBestSpeedBtn = TextView(this).apply {
            text = if (isFa) "🚀 اتصال به بهترین سرعت" else "🚀 Connect Fastest"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f)
            gravity = Gravity.CENTER
            minimumHeight = dp(48f)
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#6240F5"), Color.parseColor("#7942F4"), Color.parseColor("#9857FF"))
            ).apply { cornerRadius = dpF(16f) }
            setPadding(dp(8f), dp(12f), dp(8f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(0, dp(48f), 1f).apply {
                marginEnd = dp(9f)
            }
            setOnClickListener {
                if (stRunning) {
                    speedTestJob?.cancel()
                } else {
                    val alreadyFastest = allProfiles
                        .filter { it.downMBps > 0.0 && it.latencyMs > 0 }
                        .maxWithOrNull(compareBy<ServerProfile> { it.downMBps }.thenByDescending { -it.latencyMs })
                    if (alreadyFastest != null) {
                        connectToForestServer(alreadyFastest)
                        toast(if (isFa) "🚀 اتصال به بهترین سرعت: ${alreadyFastest.name}" else "🚀 Connecting fastest: ${alreadyFastest.name}")
                    } else {
                        toast(if (isFa) "ابتدا تست سرعت سرورها انجام می‌شود..." else "Running speed test to find fastest server...")
                        runSpeedTestQueue(allProfiles.toList(), autoConnectFastest = true)
                    }
                }
            }
        }
        stTestAllBtn = TextView(this).apply {
            text = if (isFa) "⚡ تست سرعت کلی" else "⚡ Test All"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f)
            gravity = Gravity.CENTER
            minimumHeight = dp(48f)
            background = makeRawRoundedBox(if (isLight) "#FFFFFF" else "#1A1D2D", if (isLight) "#D8DCF0" else "#34384F", 16f, 1.1f)
            setPadding(dp(8f), dp(12f), dp(8f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(0, dp(48f), 1f)
            setOnClickListener {
                if (stRunning) speedTestJob?.cancel()
                else runSpeedTestQueue(allProfiles.toList(), autoConnectFastest = false)
            }
        }
        topBtnsRow.addView(stBestSpeedBtn)
        topBtnsRow.addView(stTestAllBtn)
        root.addView(topBtnsRow)

        // ── 3. BATCH PROGRESS CARD (Section 17-19: #141725 surface, #34384F border, 8dp purple gradient bar) ──
        stProgressBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = dir
            background = makeRawRoundedBox(if (isLight) "#FFFFFF" else "#141725", if (isLight) "#D8DCF0" else "#34384F", 16f, 1f)
            setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(16f), 0, dp(16f), dp(10f))
            }
        }
        val progTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = dir
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        stPhaseLabel = TextView(this).apply {
            text = ""
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.4f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            }
        }
        stCounterLabel = TextView(this).apply {
            text = ""
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.secondaryAccent))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
        }
        progTopRow.addView(stPhaseLabel)
        progTopRow.addView(stCounterLabel)
        stProgressBanner.addView(progTopRow)

        stProgressTrack = FrameLayout(this).apply {
            layoutDirection = dir
            background = makeRawRoundedBox(if (isLight) "#E2E6F3" else "#292D42", null, 5f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8f)).apply {
                topMargin = dp(9f)
            }
        }
        stProgressFill = View(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                if (isFa) android.graphics.drawable.GradientDrawable.Orientation.RIGHT_LEFT
                else android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#6339ED"), Color.parseColor("#A46AFF"))
            ).apply { cornerRadius = dpF(5f) }
            layoutParams = FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
        }
        stProgressTrack.addView(stProgressFill)
        stProgressBanner.addView(stProgressTrack)

        // Hidden legacy progress bar kept bound
        stProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        stProgressBanner.addView(stProgressBar)
        root.addView(stProgressBanner)

        // Empty State (Section 51)
        stEmptyStateBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(24f), dp(42f), dp(24f), dp(42f))
        }
        stEmptyStateBox.addView(TextView(this).apply {
            text = if (isFa) "در حال حاضر سروری برای تست وجود ندارد." else "No servers currently available to test."
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textSecondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
        })
        root.addView(stEmptyStateBox)

        // ── 4. SCROLLING SERVER SPEED CARDS (16dp margins, 10dp gap, 96dp bottom padding for fixed bottom nav) ──
        stServersAdapter = SpeedTestListAdapter()
        stServersListView = ListView(this).apply {
            divider = null
            dividerHeight = dp(10f)
            setPadding(dp(16f), dp(2f), dp(16f), dp(96f))
            clipToPadding = false
            adapter = stServersAdapter
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(stServersListView)
        return root
    }

    private fun syncSpeedTestScreenTarget() {
        if (::stEmptyStateBox.isInitialized) {
            stEmptyStateBox.visibility = if (allProfiles.isEmpty()) View.VISIBLE else View.GONE
        }
        if (::stServersAdapter.isInitialized) {
            stServersAdapter.notifyDataSetChanged()
        }
    }

    private fun runSpeedTestQueue(targetsRaw: List<ServerProfile>, autoConnectFastest: Boolean) {
        val isFa = settings.language == "fa"
        if (targetsRaw.isEmpty()) {
            toast(if (isFa) "در حال حاضر سروری برای تست وجود ندارد." else "No servers available")
            return
        }
        speedTestJob?.cancel()
        stRunning = true
        stStopBtn.visibility = View.VISIBLE
        stProgressBanner.visibility = View.VISIBLE
        stQueuedServerIds.clear()
        stTotalBatchCount = targetsRaw.size
        stCompletedBatchCount = 0
        targetsRaw.forEach { stQueuedServerIds.add(it.id) }
        updateSpeedTestProgressVisual(0, stTotalBatchCount, if (isFa) "در حال آماده‌سازی تست سرعت..." else "Preparing speed test...")

        speedTestJob = uiScope.launch {
            var wasCancelled = false
            try {
                ensureFreshParsedProfiles()
                val queue = targetsRaw.mapNotNull { raw ->
                    allProfiles.firstOrNull { it.id == raw.id } ?: raw
                }
                val total = queue.size
                stTotalBatchCount = total
                stCompletedBatchCount = 0
                stQueuedServerIds.clear()
                queue.forEach { stQueuedServerIds.add(it.id) }

                for ((idx, srv) in queue.withIndex()) {
                    stQueuedServerIds.remove(srv.id)
                    if (total > 1 && srv.latencyMs == 0) {
                        stCompletedBatchCount++
                        updateSpeedTestProgressVisual(stCompletedBatchCount, total, if (isFa) "رد شدن از سرور بدون پاسخ..." else "Skipping unreachable server...")
                        continue
                    }
                    stTestingServerId = srv.id
                    stLivePhase = "ping"
                    srv.isSpeedTesting = true
                    if (::stServersAdapter.isInitialized) stServersAdapter.notifyDataSetChanged()
                    val cc = srv.countryCode.ifBlank { "GL" }.uppercase(Locale.ROOT)
                    val cName = CountryDetector.getCountryName(cc, if (isFa) "fa" else "en")
                    val srvLabel = resolveMobileServerCityTitle(srv, cName, idx, isFa)
                    updateSpeedTestProgressVisual(
                        stCompletedBatchCount,
                        total,
                        if (isFa) "در حال تست پینگ $srvLabel..." else "Testing ping for $srvLabel..."
                    )

                    try {
                        val reuseActive = (latestSnapshot.state == TunnelState.CONNECTED && latestSnapshot.activeServerId == srv.id)
                        NetworkTester.runSpeedTest(srv, settings, reuseActive) { phase, dl, ul ->
                            stLivePhase = phase
                            val phaseMsg = when (phase) {
                                "ping" -> if (isFa) "در حال تست پینگ $srvLabel..." else "Testing ping: $srvLabel..."
                                "down" -> if (isFa) "در حال تست دانلود $srvLabel (${String.format(Locale.US, "%.1f", dl)} MB/s)..." else "Download $srvLabel (${String.format(Locale.US, "%.1f", dl)} MB/s)..."
                                "up" -> if (isFa) "در حال تست آپلود $srvLabel (${String.format(Locale.US, "%.1f", ul)} MB/s)..." else "Upload $srvLabel (${String.format(Locale.US, "%.1f", ul)} MB/s)..."
                                else -> if (isFa) "تکمیل تست $srvLabel ✓" else "Completed $srvLabel ✓"
                            }
                            updateSpeedTestProgressVisual(stCompletedBatchCount, total, phaseMsg)
                            if (::stServersAdapter.isInitialized) stServersAdapter.notifyDataSetChanged()
                        }
                        stCompletedServerIds.add(srv.id)
                    } finally {
                        srv.isSpeedTesting = false
                        stCompletedBatchCount++
                        updateSpeedTestProgressVisual(
                            stCompletedBatchCount,
                            total,
                            if (stCompletedBatchCount >= total) (if (isFa) "تست کامل شد ✓" else "Test completed ✓")
                            else (if (isFa) "تکمیل شد: $srvLabel" else "Done: $srvLabel")
                        )
                        if (::stServersAdapter.isInitialized) stServersAdapter.notifyDataSetChanged()
                    }
                }

                if (total > 1) {
                    allProfiles.sortWith(
                        compareByDescending<ServerProfile> { it.downMBps }
                            .thenBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
                    )
                    refreshVisibleServers()
                }
                updateSpeedTestProgressVisual(total, total, if (isFa) "تست کامل شد ✓" else "Test completed ✓")
                if (::stServersAdapter.isInitialized) stServersAdapter.notifyDataSetChanged()

                if (autoConnectFastest) {
                    val fastest = allProfiles
                        .filter { it.downMBps > 0.0 || it.latencyMs > 0 }
                        .maxWithOrNull(compareBy<ServerProfile> { it.downMBps }.thenByDescending { if (it.latencyMs > 0) -it.latencyMs else Int.MIN_VALUE })
                    if (fastest != null) {
                        connectToForestServer(fastest)
                        toast(
                            if (isFa) "🚀 اتصال به پرسرعت‌ترین سرور: ${fastest.name}"
                            else "🚀 Connecting fastest: ${fastest.name}"
                        )
                    } else {
                        toast(if (isFa) "سرور سالمی برای اتصال پیدا نشد" else "No responsive server found")
                    }
                }
            } catch (_: CancellationException) {
                wasCancelled = true
                updateSpeedTestProgressVisual(stCompletedBatchCount, stTotalBatchCount, if (isFa) "تست متوقف شد" else "Test stopped")
            } finally {
                allProfiles.forEach { it.isSpeedTesting = false }
                stRunning = false
                stTestingServerId = null
                stLivePhase = ""
                stQueuedServerIds.clear()
                stStopBtn.visibility = View.GONE
                if (::stServersAdapter.isInitialized) stServersAdapter.notifyDataSetChanged()
                if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
                delay(if (wasCancelled) 1800L else 2200L)
                if (!stRunning) stProgressBanner.visibility = View.GONE
            }
        }
    }

    private inner class SpeedTestListAdapter : BaseAdapter() {
        override fun getCount(): Int = allProfiles.size
        override fun getItem(position: Int): ServerProfile = allProfiles[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val p = getItem(position)
            val isFa = settings.language == "fa"
            val isLight = settings.isLightTheme
            val tk = com.seyyedvpn.client.ui.ServerListTokens.forTheme(isLight)
            val dir = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

            val isTestingNow = (stTestingServerId == p.id || p.isSpeedTesting)
            val isQueuedNow = stRunning && stQueuedServerIds.contains(p.id)
            val hasCompletedTest = stCompletedServerIds.contains(p.id) || p.downMBps > 0.0 || p.upMBps > 0.0
            val isConnectedHere = latestSnapshot.state == TunnelState.CONNECTED && latestSnapshot.activeServerId == p.id

            val cardBg: android.graphics.drawable.Drawable = when {
                isConnectedHere -> android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        Color.parseColor(if (isLight) "#E6FBF3" else "#103B32"),
                        Color.parseColor(if (isLight) "#F2FDF9" else "#0C1B22")
                    )
                ).apply {
                    cornerRadius = dpF(18f)
                    setStroke(dp(1.35f), Color.parseColor("#20E6AE"))
                }
                isTestingNow -> makeRawRoundedBox(if (isLight) "#F4EEFF" else "#1A1D2D", "#874CFF", 18f, 1.3f)
                else -> makeRawRoundedBox(if (isLight) "#FFFFFF" else "#141725", if (isLight) "#DCE0EE" else "#2B3044", 18f, 1f)
            }

            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = dir
                background = cardBg
                setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
            }

            // ── UPPER AREA: Flag + Server Name/Subtitle | Favorite + Test/Retest + Connect/Connected ──
            val topRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }

            val cc = p.countryCode.ifBlank { "GL" }.uppercase(Locale.ROOT)
            val cName = CountryDetector.getCountryName(cc, if (isFa) "fa" else "en")
            val displayName = resolveMobileServerCityTitle(p, cName, position, isFa)

            topRow.addView(CountryFlagView(this@MainActivity).apply {
                countryCode = cc
                isCircular = false
                trafficMultiplier = 1.0
                layoutParams = LinearLayout.LayoutParams(dp(34f), dp(25f)).apply { marginEnd = dp(10f) }
            })

            val nameCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = dir
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6f)
                }
            }
            nameCol.addView(TextView(this@MainActivity).apply {
                text = displayName
                typeface = AppFonts.bold(this@MainActivity)
                setTextColor(Color.parseColor(tk.textPrimary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val subLine = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2f)
                }
            }
            subLine.addView(TextView(this@MainActivity).apply {
                text = "$cName • ${p.protocol.uppercase(Locale.ROOT)}"
                typeface = AppFonts.regular(this@MainActivity)
                setTextColor(Color.parseColor(tk.textSecondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (isConnectedHere) {
                subLine.addView(View(this@MainActivity).apply {
                    background = makeRawRoundedBox("#20DCA5", null, 99f)
                    layoutParams = LinearLayout.LayoutParams(dp(6f), dp(6f)).apply {
                        marginStart = dp(6f)
                        marginEnd = dp(4f)
                    }
                })
                subLine.addView(TextView(this@MainActivity).apply {
                    text = if (isFa) "متصل" else "Connected"
                    typeface = AppFonts.bold(this@MainActivity)
                    setTextColor(Color.parseColor("#20DCA5"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    includeFontPadding = false
                })
            }
            nameCol.addView(subLine)
            topRow.addView(nameCol)

            // Favorite Star (Section 26 — synced with Server List)
            val starBtn = FrameLayout(this@MainActivity).apply {
                contentDescription = if (p.isFavorite) (if (isFa) "حذف از محبوب‌ها" else "Remove favorite") else (if (isFa) "افزودن به محبوب‌ها" else "Add favorite")
                layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { marginEnd = dp(4f) }
                setOnClickListener {
                    p.isFavorite = !p.isFavorite
                    uiScope.launch(Dispatchers.IO) { storage.saveVault(vault) }
                    notifyDataSetChanged()
                    refreshVisibleServers()
                }
            }
            starBtn.addView(com.seyyedvpn.client.ui.ServerListVectorIconView(this@MainActivity, "star").apply {
                filled = p.isFavorite
                tintColor = Color.parseColor(if (p.isFavorite) "#F4C45E" else tk.textMuted)
                layoutParams = FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER)
            })
            topRow.addView(starBtn)

            // Test / Retest Button (Section 29)
            val testBtn = TextView(this@MainActivity).apply {
                text = when {
                    isTestingNow -> "■"
                    hasCompletedTest -> if (isFa) "↻ مجدد" else "↻ Retest"
                    else -> if (isFa) "▶ تست" else "▶ Test"
                }
                typeface = AppFonts.bold(this@MainActivity)
                setTextColor(Color.parseColor(if (isTestingNow) "#FF627B" else tk.textPrimary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
                gravity = Gravity.CENTER
                minimumHeight = dp(32f)
                background = if (isTestingNow) {
                    makeRawRoundedBox("#301923", "#F34F69", 12f, 1f)
                } else {
                    makeRawRoundedBox(if (isLight) "#EEF1F8" else "#1C2032", if (isLight) "#D0D6EA" else "#3B405B", 12f, 1f)
                }
                setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32f)).apply {
                    marginEnd = dp(6f)
                }
                setOnClickListener {
                    if (isTestingNow) {
                        speedTestJob?.cancel()
                    } else {
                        runSpeedTestQueue(listOf(p), autoConnectFastest = false)
                    }
                }
            }
            topRow.addView(testBtn)

            // Connect / Connected Button (Sections 27-28)
            val connectBtn = TextView(this@MainActivity).apply {
                text = if (isConnectedHere) (if (isFa) "✓ متصل" else "✓ Active") else (if (isFa) "اتصال" else "Connect")
                typeface = AppFonts.bold(this@MainActivity)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                minimumWidth = dp(68f)
                minimumHeight = dp(32f)
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                    if (isConnectedHere) intArrayOf(Color.parseColor("#079B72"), Color.parseColor("#25D9A3"))
                    else intArrayOf(Color.parseColor("#6240F5"), Color.parseColor("#7942F4"), Color.parseColor("#9857FF"))
                ).apply { cornerRadius = dpF(12f) }
                setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32f))
                setOnClickListener { connectToForestServer(p) }
            }
            topRow.addView(connectBtn)
            card.addView(topRow)

            // ── LOWER AREA: 3 Equal Metric Panels (RTL order: آپلود | دانلود | پینگ — Section 31-37) ──
            val metricsGrid = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = dir
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(11f)
                }
            }

            fun buildMetricPanel(
                label: String,
                value: String,
                unit: String,
                valueHex: String,
                bgHex: String,
                bdHex: String,
                pulse: Boolean,
                marginEndDp: Float
            ): LinearLayout {
                val panel = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    minimumHeight = dp(62f)
                    background = makeRawRoundedBox(bgHex, bdHex, 13f, 1f)
                    setPadding(dp(6f), dp(7f), dp(6f), dp(7f))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (marginEndDp > 0f) marginEnd = dp(marginEndDp)
                    }
                }
                panel.addView(TextView(this@MainActivity).apply {
                    text = label
                    typeface = AppFonts.bold(this@MainActivity)
                    setTextColor(Color.parseColor(tk.textSecondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.6f)
                    includeFontPadding = false
                })
                val valView = TextView(this@MainActivity).apply {
                    text = value
                    typeface = AppFonts.spaceBold(this@MainActivity)
                    setTextColor(Color.parseColor(valueHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (value.length > 5) 12.5f else 19.5f)
                    includeFontPadding = false
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(3f)
                    }
                }
                if (pulse) {
                    ObjectAnimator.ofFloat(valView, "alpha", 1f, 0.38f, 1f).apply {
                        duration = 650L
                        repeatCount = ValueAnimator.INFINITE
                        start()
                    }
                }
                panel.addView(valView)
                panel.addView(TextView(this@MainActivity).apply {
                    text = unit.ifBlank { " " }
                    typeface = AppFonts.spaceMedium(this@MainActivity)
                    setTextColor(Color.parseColor(tk.textMuted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    includeFontPadding = false
                })
                return panel
            }

            // 1. Upload Panel (RTL start = right)
            val ulHas = p.upMBps > 0.0
            val ulVal = when {
                isTestingNow && stLivePhase == "up" -> if (ulHas) String.format(Locale.US, "%.1f", p.upMBps) else "..."
                isQueuedNow -> if (isFa) "در انتظار" else "Wait"
                ulHas -> String.format(Locale.US, "%.1f", p.upMBps)
                else -> "—"
            }
            metricsGrid.addView(buildMetricPanel(
                label = if (isFa) "↑ آپلود" else "↑ Upload",
                value = ulVal,
                unit = if (ulHas) "MB/s" else "",
                valueHex = if (ulHas || (isTestingNow && stLivePhase == "up")) (if (isLight) "#6D28D9" else "#A477FF") else tk.textMuted,
                bgHex = if (isLight) "#F5F2FF" else "#18192C",
                bdHex = if (ulHas || (isTestingNow && stLivePhase == "up")) (if (isLight) "#C4B5FD" else "#493B75") else (if (isLight) "#E2E6F2" else "#2B3044"),
                pulse = isTestingNow && stLivePhase == "up",
                marginEndDp = 7f
            ))

            // 2. Download Panel (center)
            val dlHas = p.downMBps > 0.0
            val dlVal = when {
                isTestingNow && stLivePhase == "down" -> if (dlHas) String.format(Locale.US, "%.1f", p.downMBps) else "..."
                isQueuedNow -> if (isFa) "در انتظار" else "Wait"
                dlHas -> String.format(Locale.US, "%.1f", p.downMBps)
                else -> "—"
            }
            metricsGrid.addView(buildMetricPanel(
                label = if (isFa) "↓ دانلود" else "↓ Download",
                value = dlVal,
                unit = if (dlHas) "MB/s" else "",
                valueHex = if (dlHas || (isTestingNow && stLivePhase == "down")) (if (isLight) "#059669" else "#27E4AE") else tk.textMuted,
                bgHex = if (isLight) "#ECFDF5" else "#142528",
                bdHex = if (dlHas || (isTestingNow && stLivePhase == "down")) (if (isLight) "#6EE7B7" else "#285A59") else (if (isLight) "#E2E6F2" else "#2B3044"),
                pulse = isTestingNow && stLivePhase == "down",
                marginEndDp = 7f
            ))

            // 3. Ping Panel (RTL end = left)
            val pingVal = when {
                isTestingNow && stLivePhase == "ping" -> "..."
                isQueuedNow -> if (isFa) "در انتظار" else "Wait"
                p.latencyMs > 0 -> "${p.latencyMs}"
                p.latencyMs == 0 -> if (isFa) "عدم پاسخ" else "Timeout"
                else -> "—"
            }
            val pingColor = when {
                p.latencyMs in 1..100 -> if (isLight) "#059669" else "#36E69A"
                p.latencyMs in 101..180 -> if (isLight) "#10B981" else "#5FE8A8"
                p.latencyMs in 181..300 -> if (isLight) "#D97706" else "#F4C45E"
                p.latencyMs > 300 -> if (isLight) "#EA580C" else "#F19A55"
                p.latencyMs == 0 -> if (isLight) "#DC2626" else "#F16C78"
                else -> tk.textMuted
            }
            metricsGrid.addView(buildMetricPanel(
                label = if (isFa) "⚡ پینگ" else "⚡ Ping",
                value = pingVal,
                unit = if (p.latencyMs > 0 && !isQueuedNow) "ms" else "",
                valueHex = pingColor,
                bgHex = if (isLight) "#F5F8FB" else "#151B29",
                bdHex = if (p.latencyMs > 0) (if (isLight) "#A7F3D0" else "#354C49") else (if (isLight) "#E2E6F2" else "#2B3044"),
                pulse = isTestingNow && stLivePhase == "ping",
                marginEndDp = 0f
            ))

            card.addView(metricsGrid)

            // TalkBack Accessibility Announcement (Section 52)
            card.contentDescription = if (isFa) {
                "$displayName، $cName، پروتکل ${p.protocol.uppercase(Locale.ROOT)}، پینگ $pingVal، دانلود $dlVal، آپلود $ulVal"
            } else {
                "$displayName, $cName, ${p.protocol.uppercase(Locale.ROOT)}, ping $pingVal, download $dlVal, upload $ulVal"
            }

            return card
        }
    }

    // ==================== SCREEN 2: FULL-SCREEN SERVER LIST + CONNECTED HERO CARD ====================

    private fun currentMobileForestTokens(): MobileForestTokens {
        val isLight = settings.isLightTheme
        val key = com.seyyedvpn.client.ThemeRemap.normalizeKey(settings.uiStyle)
        // Note: healthyPing & slowPing stay crisp semantic emerald / amber across ALL themes so ping bars & ms are always readable!
        return when (key to isLight) {
            "crimson" to true -> MobileForestTokens(
                "#F9F4F6", "#FFFFFF", "#EAD2DA", "#FDF8FA", "#FCE8EE",
                "#260B15", "#734B59", "#FDF0F4", "#F2C6D4", "#EFE6EA",
                "#D81B52", "#FFFFFF", "#E2BAC7", "#059669", "#D97706", "#D8B8C3", "#E2C3CE"
            )
            "crimson" to false -> MobileForestTokens(
                "#0E070A", "#180D12", "#331A24", "#140A0F", "#24121A",
                "#FDF2F5", "#B88C9B", "#12090D", "#2E1620", "#26121A",
                "#E11D48", "#231119", "#4A2232", "#34D399", "#FBBF24", "#472533", "#3B1B27"
            )
            "obsidian" to true -> MobileForestTokens(
                "#F5F6FB", "#FFFFFF", "#DFE2F2", "#F9FAFE", "#ECEAFD",
                "#14162E", "#5B6080", "#F1F0FD", "#D4D0F5", "#E4E2F5",
                "#5B3AE0", "#FFFFFF", "#CAC6EC", "#059669", "#D97706", "#C5C2E3", "#CFCDEE"
            )
            "obsidian" to false -> MobileForestTokens(
                "#0A0C14", "#131624", "#242942", "#0F121E", "#1A1E33",
                "#F6F7FF", "#939AB8", "#0E111C", "#222740", "#1D2238",
                "#6D4AFF", "#1B2035", "#323A5E", "#34D399", "#FBBF24", "#2E3554", "#282F4B"
            )
            "gold" to true -> MobileForestTokens(
                "#FAF7F0", "#FFFFFF", "#E8DCC4", "#FDFBF6", "#F7EDD8",
                "#291D09", "#756242", "#FAF1DF", "#E8D0A2", "#ECE0C8",
                "#C26D05", "#FFFFFF", "#DEC79B", "#059669", "#D97706", "#D9C7A7", "#E0CFAD"
            )
            "gold" to false -> MobileForestTokens(
                "#0E0B06", "#18130B", "#332817", "#130F08", "#221A0E",
                "#FDF9F0", "#B8A481", "#120E08", "#2B2112", "#251C0F",
                "#D97706", "#21190D", "#47361D", "#34D399", "#FBBF24", "#42331D", "#382B17"
            )
            "ocean" to true -> MobileForestTokens(
                "#F3F8FC", "#FFFFFF", "#CFE2F0", "#F8FCFE", "#E3F2FC",
                "#0C2336", "#506F88", "#E9F4FC", "#BDDCEF", "#DCEBF7",
                "#0284C7", "#FFFFFF", "#B7D5EA", "#059669", "#D97706", "#B8D0E3", "#C3DAEC"
            )
            "ocean" to false -> MobileForestTokens(
                "#070E17", "#0F1B29", "#1E354F", "#0B1520", "#15263B",
                "#F0F8FF", "#89ABC9", "#0B1420", "#1A2F47", "#17293E",
                "#0284C7", "#15263B", "#294B70", "#34D399", "#FBBF24", "#244161", "#1E3652"
            )
            "forest" to true -> MobileForestTokens(
                "#F5F9F7", "#FFFFFF", "#DCE8E2", "#F8FBFA", "#EDF4F1",
                "#142E28", "#5E746E", "#E6F2EE", "#C9E0D8", "#D3E6DF",
                "#126A53", "#FFFFFF", "#C2DAD1", "#096B52", "#B45309", "#B8CEC5", "#C9DDD5"
            )
            else -> MobileForestTokens(
                "#08110E", "#101E19", "#1F3830", "#0C1713", "#162922",
                "#F1F8F5", "#8DA69C", "#0C1713", "#1C342C", "#182E27",
                "#148064", "#172B24", "#2B4D41", "#34D399", "#FBBF24", "#27443A", "#233B33"
            )
        }
    }

    private fun makeRawRoundedBox(fillHex: String, strokeHex: String? = null, cornerDp: Float = 10f, strokeDp: Float = 1f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(cornerDp)
            setColor(Color.parseColor(fillHex))
            if (!strokeHex.isNullOrBlank()) {
                setStroke(dp(strokeDp), Color.parseColor(strokeHex))
            }
        }

    private val mobileCountryHubCities: Map<String, List<Pair<String, String>>> = mapOf(
        "DE" to listOf("فالکنشتاین" to "Falkenstein", "فرانکفورت" to "Frankfurt", "نورنبرگ" to "Nuremberg", "برلین" to "Berlin", "مونیخ" to "Munich", "دوسلدورف" to "Düsseldorf", "هامبورگ" to "Hamburg"),
        "NL" to listOf("آمستردام" to "Amsterdam", "روتردام" to "Rotterdam", "لاهه" to "The Hague", "آیندهوون" to "Eindhoven"),
        "FI" to listOf("هلسینکی" to "Helsinki", "توسولا" to "Tuusula", "تامپره" to "Tampere"),
        "GB" to listOf("لندن" to "London", "منچستر" to "Manchester", "اسلاو" to "Slough"),
        "FR" to listOf("پاریس" to "Paris", "استراسبورگ" to "Strasbourg", "مارسی" to "Marseille", "لیون" to "Lyon"),
        "US" to listOf("اشبرن" to "Ashburn", "نیویورک" to "New York", "دالاس" to "Dallas", "لس‌آنجلس" to "Los Angeles", "شیکاگو" to "Chicago"),
        "TR" to listOf("استانبول" to "Istanbul", "آنکارا" to "Ankara", "ازمیر" to "Izmir"),
        "AT" to listOf("وین" to "Vienna", "گراتس" to "Graz"),
        "CH" to listOf("زوریخ" to "Zurich", "ژنو" to "Geneva"),
        "ES" to listOf("مادرید" to "Madrid", "بارسلون" to "Barcelona"),
        "SE" to listOf("استکهلم" to "Stockholm", "گوتنبرگ" to "Gothenburg"),
        "NO" to listOf("اسلو" to "Oslo", "برگن" to "Bergen"),
        "IT" to listOf("میلان" to "Milan", "رم" to "Rome"),
        "PL" to listOf("ورشو" to "Warsaw", "کراکوف" to "Krakow"),
        "CA" to listOf("تورنتو" to "Toronto", "مونترال" to "Montreal", "ونکوور" to "Vancouver"),
        "JP" to listOf("توکیو" to "Tokyo", "اوساکا" to "Osaka"),
        "SG" to listOf("سنگاپور" to "Singapore"),
        "BE" to listOf("بروکسل" to "Brussels", "آنتورپ" to "Antwerp"),
        "DK" to listOf("کپنهاگ" to "Copenhagen"),
        "IE" to listOf("دوبلین" to "Dublin"),
        "CZ" to listOf("پراگ" to "Prague"),
        "AE" to listOf("دبی" to "Dubai", "ابوظبی" to "Abu Dhabi"),
        "KR" to listOf("سئول" to "Seoul"),
        "HK" to listOf("هنگ‌کنگ" to "Hong Kong"),
        "AU" to listOf("سیدنی" to "Sydney", "ملبورن" to "Melbourne"),
        "RO" to listOf("بخارست" to "Bucharest"),
        "BG" to listOf("صوفیه" to "Sofia"),
        "EE" to listOf("تالین" to "Tallinn"),
        "LV" to listOf("ریگا" to "Riga"),
        "LT" to listOf("ویلنیوس" to "Vilnius"),
        "UA" to listOf("کی‌یف" to "Kyiv"),
        "HU" to listOf("بوداپست" to "Budapest"),
        "GR" to listOf("آتن" to "Athens"),
        "PT" to listOf("لیسبون" to "Lisbon"),
        "RU" to listOf("مسکو" to "Moscow", "سن‌پترزبورگ" to "St. Petersburg"),
        "IN" to listOf("بمبئی" to "Mumbai"),
        "BR" to listOf("سائوپائولو" to "São Paulo"),
        "KZ" to listOf("آلماتی" to "Almaty"),
        "AZ" to listOf("باکو" to "Baku"),
        "AM" to listOf("ایروان" to "Yerevan"),
        "IQ" to listOf("بغداد" to "Baghdad"),
        "QA" to listOf("دوحه" to "Doha"),
        "BH" to listOf("منامه" to "Manama"),
        "KW" to listOf("کویت" to "Kuwait City"),
        "OM" to listOf("مسقط" to "Muscat"),
        "SA" to listOf("ریاض" to "Riyadh"),
        "CY" to listOf("لیماسول" to "Limassol"),
        "IL" to listOf("تل‌آویو" to "Tel Aviv"),
        "ZA" to listOf("ژوهانسبورگ" to "Johannesburg"),
        "IR" to listOf("تهران" to "Tehran", "شیراز" to "Shiraz")
    )

    private val mobileExplicitCityKeywords: List<Triple<String, String, String>> = listOf(
        Triple("falkenstein", "فالکنشتاین", "Falkenstein"), Triple("فالکنشتاین", "فالکنشتاین", "Falkenstein"),
        Triple("frankfurt", "فرانکفورت", "Frankfurt"), Triple("فرانکفورت", "فرانکفورت", "Frankfurt"),
        Triple("nuremberg", "نورنبرگ", "Nuremberg"), Triple("نورنبرگ", "نورنبرگ", "Nuremberg"),
        Triple("berlin", "برلین", "Berlin"), Triple("برلین", "برلین", "Berlin"),
        Triple("munich", "مونیخ", "Munich"), Triple("مونیخ", "مونیخ", "Munich"),
        Triple("amsterdam", "آمستردام", "Amsterdam"), Triple("آمستردام", "آمستردام", "Amsterdam"),
        Triple("rotterdam", "روتردام", "Rotterdam"), Triple("روتردام", "روتردام", "Rotterdam"),
        Triple("helsinki", "هلسینکی", "Helsinki"), Triple("هلسینکی", "هلسینکی", "Helsinki"),
        Triple("london", "لندن", "London"), Triple("لندن", "لندن", "London"),
        Triple("manchester", "منچستر", "Manchester"), Triple("منچستر", "منچستر", "Manchester"),
        Triple("paris", "پاریس", "Paris"), Triple("پاریس", "پاریس", "Paris"),
        Triple("marseille", "مارسی", "Marseille"), Triple("مارسی", "مارسی", "Marseille"),
        Triple("strasbourg", "استراسبورگ", "Strasbourg"), Triple("استراسبورگ", "استراسبورگ", "Strasbourg"),
        Triple("istanbul", "استانبول", "Istanbul"), Triple("استانبول", "استانبول", "Istanbul"),
        Triple("ankara", "آنکارا", "Ankara"), Triple("آنکارا", "آنکارا", "Ankara"),
        Triple("ashburn", "اشبرن", "Ashburn"), Triple("اشبرن", "اشبرن", "Ashburn"),
        Triple("new york", "نیویورک", "New York"), Triple("نیویورک", "نیویورک", "New York"),
        Triple("los angeles", "لس‌آنجلس", "Los Angeles"), Triple("لس‌آنجلس", "لس‌آنجلس", "Los Angeles"),
        Triple("dallas", "دالاس", "Dallas"), Triple("دالاس", "دالاس", "Dallas"),
        Triple("vienna", "وین", "Vienna"), Triple("وین", "وین", "Vienna"),
        Triple("zurich", "زوریخ", "Zurich"), Triple("زوریخ", "زوریخ", "Zurich"),
        Triple("geneva", "ژنو", "Geneva"), Triple("ژنو", "ژنو", "Geneva"),
        Triple("madrid", "مادرید", "Madrid"), Triple("مادرید", "مادرید", "Madrid"),
        Triple("barcelona", "بارسلون", "Barcelona"), Triple("بارسلون", "بارسلون", "Barcelona"),
        Triple("stockholm", "استکهلم", "Stockholm"), Triple("استکهلم", "استکهلم", "Stockholm"),
        Triple("oslo", "اسلو", "Oslo"), Triple("اسلو", "اسلو", "Oslo"),
        Triple("milan", "میلان", "Milan"), Triple("میلان", "میلان", "Milan"),
        Triple("warsaw", "ورشو", "Warsaw"), Triple("ورشو", "ورشو", "Warsaw"),
        Triple("toronto", "تورنتو", "Toronto"), Triple("تورنتو", "تورنتو", "Toronto"),
        Triple("tokyo", "توکیو", "Tokyo"), Triple("توکیو", "توکیو", "Tokyo"),
        Triple("singapore", "سنگاپور", "Singapore"), Triple("سنگاپور", "سنگاپور", "Singapore"),
        Triple("brussels", "بروکسل", "Brussels"), Triple("بروکسل", "بروکسل", "Brussels"),
        Triple("copenhagen", "کپنهاگ", "Copenhagen"), Triple("کپنهاگ", "کپنهاگ", "Copenhagen"),
        Triple("dublin", "دوبلین", "Dublin"), Triple("دوبلین", "دوبلین", "Dublin"),
        Triple("prague", "پراگ", "Prague"), Triple("پراگ", "پراگ", "Prague"),
        Triple("dubai", "دبی", "Dubai"), Triple("دبی", "دبی", "Dubai")
    )

    private fun pickMobileCountryHubCity(countryCode: String, zeroBasedSlot: Int, isFa: Boolean): String {
        // Never invent fake round-robin cities — only return the primary hub when GeoIP is unavailable
        val cc = countryCode.trim().uppercase(Locale.ROOT).ifBlank { "GL" }
        val hubs = mobileCountryHubCities[cc]
        if (!hubs.isNullOrEmpty()) {
            val pair = hubs[0]
            return if (isFa) pair.first else pair.second
        }
        return CountryDetector.getCountryName(cc, if (isFa) "fa" else "en")
    }

    private fun resolveMobileServerCityTitle(p: ServerProfile, countryName: String, zeroBasedSlot: Int, isFa: Boolean): String {
        val cc = p.countryCode.ifBlank { "GL" }.uppercase(Locale.ROOT)
        val raw = p.name.replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"), "").trim()
        val hay = "$raw ${p.customNameFa} ${p.customNameEn} ${p.address}".lowercase(Locale.ROOT)

        // 1) Real GeoIP city resolved from the server's actual IP
        val geoCity = if (isFa) p.cityFa.ifBlank { p.cityEn }.trim() else p.cityEn.ifBlank { p.cityFa }.trim()
        if (geoCity.isNotBlank()) return geoCity

        // 2) Explicit city keyword in custom/external link name
        for ((kw, faCity, enCity) in mobileExplicitCityKeywords) {
            if (hay.contains(kw)) {
                return if (isFa) faCity else enCity
            }
        }

        var cleaned = raw
        val cFa = CountryDetector.getCountryName(cc, "fa")
        val cEn = CountryDetector.getCountryName(cc, "en")
        for (prefix in listOf(countryName, cFa, cEn)) {
            if (prefix.isNotBlank() && cleaned.startsWith(prefix, ignoreCase = true)) {
                cleaned = cleaned.substring(prefix.length).trim(' ', '-', '–', '—', '•', '·', ':', '|', '_')
                break
            }
        }

        if (cleaned.isBlank() ||
            cleaned.all { it.isDigit() || it in '۰'..'۹' || it == '#' } ||
            cleaned.startsWith("سرور", ignoreCase = true) ||
            cleaned.startsWith("server", ignoreCase = true) ||
            cleaned.startsWith("node", ignoreCase = true) ||
            cleaned.startsWith("ipv6", ignoreCase = true)
        ) {
            return pickMobileCountryHubCity(cc, 0, isFa)
        }

        return cleaned
    }

    private fun isProfileIpv6Node(p: ServerProfile): Boolean {
        if (p.resolvedIp.contains(':')) return true
        val hay = "${p.name} ${p.customNameFa} ${p.customNameEn} ${p.address}".lowercase(Locale.ROOT)
        return hay.contains("ipv6")
    }

    private var mobileGeoLookupBusy = false
    private fun resolveMissingMobileCitiesAsync() {
        if (mobileGeoLookupBusy) return
        val missing = allProfiles.filter { it.cityFa.isBlank() && it.cityEn.isBlank() && it.address.isNotBlank() }
        if (missing.isEmpty()) return
        mobileGeoLookupBusy = true
        uiScope.launch {
            try {
                val map = BackendApi.lookupGeoIpCities(missing.map { it.address })
                if (map.isNotEmpty()) {
                    var changed = false
                    for (p in missing) {
                        val hit = map[p.address.trim().trim('[', ']').lowercase(Locale.ROOT)] ?: continue
                        if (hit.first.isNotBlank()) { p.cityFa = hit.first; changed = true }
                        if (hit.second.isNotBlank()) { p.cityEn = hit.second; changed = true }
                        if (hit.third.isNotBlank()) p.resolvedIp = hit.third
                    }
                    if (changed) refreshVisibleServers()
                }
            } finally {
                mobileGeoLookupBusy = false
            }
        }
    }

    private fun stripCountryPrefixForMobile(rawName: String, countryName: String, fallbackIdx: Int, isFa: Boolean): String {
        var cleaned = rawName
            .replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"), "")
            .trim()
        if (countryName.isNotBlank() && cleaned.startsWith(countryName, ignoreCase = true)) {
            cleaned = cleaned.substring(countryName.length).trim(' ', '-', '–', '—', '•', '·', ':', '|')
        }
        if (cleaned.isBlank() || cleaned.all { it.isDigit() || it in '۰'..'۹' || it == '#' }) {
            return countryName
        }
        return cleaned
    }

    private fun resolveProgressiveMultiplierColors(mult: Double, isLight: Boolean): Triple<String, String, String> {
        // Returns (textHex, bgHex, borderHex) — green for low multiplier, progressively warmer as multiplier increases
        return when {
            mult <= 0.85 -> if (isLight) Triple("#065F46", "#D1FAE5", "#6EE7B7") else Triple("#6EE7B7", "#14382B", "#10B981")
            mult <= 1.05 -> if (isLight) Triple("#0F766E", "#CCFBF1", "#5EEAD4") else Triple("#5EEAD4", "#133533", "#14B8A6")
            mult <= 1.55 -> if (isLight) Triple("#92400E", "#FEF3C7", "#FCD34D") else Triple("#FCD34D", "#382810", "#F59E0B")
            mult <= 2.15 -> if (isLight) Triple("#9A3412", "#FFEDD5", "#FDBA74") else Triple("#FDBA74", "#3B1F10", "#F97316")
            else -> if (isLight) Triple("#9F1239", "#FFE4E6", "#FDA4AF") else Triple("#FDA4AF", "#3D121E", "#F43F5E")
        }
    }

    private fun showForestFilterSheet() {
        val isFa = settings.language == "fa"
        val tk = currentMobileForestTokens()
        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRawRoundedBox(tk.mainBg, tk.border, 18f, 1.2f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        }
        card.addView(TextView(this).apply {
            text = if (isFa) "فیلتر سرورها" else "Filter Servers"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        })

        val options = listOf(
            "all" to (if (isFa) "همه سرورها" else "All servers"),
            "isp" to (if (isFa) "پیشنهادی اپراتور من" else "Recommended for my ISP"),
            "low_mult" to (if (isFa) "ضریب کم‌مصرف (۱× و کمتر)" else "Low multiplier (≤ 1.0×)"),
            "fav" to (if (isFa) "علاقه‌مندی‌ها" else "Favorites")
        )
        for ((modeKey, title) in options) {
            val active = (serverListFilterMode == modeKey) || (modeKey == "fav" && favFilterOnly)
            val optRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRawRoundedBox(
                    if (active) tk.expandedBg else tk.panelBg,
                    if (active) tk.primaryBtn else tk.border,
                    11f,
                    if (active) 1.3f else 1f
                )
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8f)
                }
                setOnClickListener {
                    serverListFilterMode = modeKey
                    favFilterOnly = (modeKey == "fav")
                    updateFavFilterButtonUi()
                    refreshVisibleServers()
                    dlg.dismiss()
                }
            }
            optRow.addView(TextView(this).apply {
                text = title
                typeface = if (active) AppFonts.bold(this@MainActivity) else AppFonts.regular(this@MainActivity)
                setTextColor(Color.parseColor(if (active) tk.healthyPing else tk.textPrimary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (active) {
                optRow.addView(TextView(this).apply {
                    text = "✓"
                    typeface = AppFonts.bold(this@MainActivity)
                    setTextColor(Color.parseColor(tk.primaryBtn))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                })
            }
            card.addView(optRow)
        }

        dlg.setContentView(card)
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private var serverListSortMode: String = "default" // default | ping | multiplier | fav | country
    private var serverListProtocolFilter: String = "all" // all | vless | aether | vmess | trojan | ssh
    private var serverListCompactMode: Boolean = false
    private var serverListSearchExpanded: Boolean = false
    private var savedExpandedBeforeSearch: Map<String, Boolean>? = null
    private var serverSearchDebounceRunnable: Runnable? = null
    private lateinit var serverListEmptyStateBox: LinearLayout
    private lateinit var serverListEmptyStateText: TextView
    private var serverListFilterChipStylers: (() -> Unit)? = null

    private fun showServerListOverflowMenu() {
        val isFa = settings.language == "fa"
        val tk = com.seyyedvpn.client.ui.ServerListTokens.forTheme(settings.isLightTheme)
        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRawRoundedBox(tk.elevatedSurface, tk.activeBorder, 18f, 1.15f)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        }
        card.addView(TextView(this).apply {
            text = if (isFa) "گزینه‌های لیست سرورها" else "Server List Actions"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        })
        val actions = listOf(
            (if (isFa) "تست پینگ همه" else "Test Ping All") to { pingAllAndSort() },
            (if (isFa) "به‌روزرسانی سرورها" else "Refresh Servers") to {
                uiScope.launch {
                    if (vault.sessionToken.isNotBlank()) syncAccountSilent(notifyUser = true, forceFresh = true)
                    if (vault.externalSubs.isNotEmpty()) refreshExternalSubsSilent(notifyUser = false)
                    refreshVisibleServers()
                }
                Unit
            },
            (if (isFa) "مرتب‌سازی" else "Sort Servers") to { showServerSortSheet() },
            (if (isFa) "فیلتر پروتکل" else "Filter by Protocol") to { showProtocolFilterSheet() },
            (if (isFa) "تنظیمات سرورها" else "Server Settings") to { navigateToScreenAnimated("Settings") }
        )
        for ((title, act) in actions) {
            card.addView(TextView(this).apply {
                text = title
                typeface = AppFonts.bold(this@MainActivity)
                setTextColor(Color.parseColor(tk.textPrimary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                background = makeRawRoundedBox(tk.primarySurface, tk.defaultBorder, 12f)
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(7f)
                }
                setOnClickListener {
                    dlg.dismiss()
                    act()
                }
            })
        }
        dlg.setContentView(card)
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.86f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun showServerSortSheet() {
        val isFa = settings.language == "fa"
        val tk = com.seyyedvpn.client.ui.ServerListTokens.forTheme(settings.isLightTheme)
        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRawRoundedBox(tk.elevatedSurface, tk.activeBorder, 18f, 1.15f)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        }
        card.addView(TextView(this).apply {
            text = if (isFa) "مرتب‌سازی سرورها" else "Sort Servers"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        })
        val opts = listOf(
            "default" to (if (isFa) "پیش‌فرض" else "Default"),
            "ping" to (if (isFa) "کمترین پینگ" else "Lowest Ping"),
            "multiplier" to (if (isFa) "کمترین ضریب مصرف" else "Lowest Multiplier"),
            "fav" to (if (isFa) "علاقه‌مندی‌ها" else "Favorites First"),
            "country" to (if (isFa) "نام کشور" else "Country Name")
        )
        for ((k, label) in opts) {
            val active = serverListSortMode == k
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRawRoundedBox(
                    if (active) tk.selectedServerSurface else tk.primarySurface,
                    if (active) tk.activeBorder else tk.defaultBorder,
                    12f,
                    if (active) 1.25f else 1f
                )
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(7f)
                }
                setOnClickListener {
                    serverListSortMode = k
                    refreshVisibleServers()
                    dlg.dismiss()
                }
            }
            row.addView(TextView(this).apply {
                text = label
                typeface = if (active) AppFonts.bold(this@MainActivity) else AppFonts.regular(this@MainActivity)
                setTextColor(Color.parseColor(if (active) tk.secondaryAccent else tk.textPrimary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (active) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    typeface = AppFonts.bold(this@MainActivity)
                    setTextColor(Color.parseColor(tk.primaryAccent))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                })
            }
            card.addView(row)
        }
        dlg.setContentView(card)
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.86f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun showProtocolFilterSheet() {
        val isFa = settings.language == "fa"
        val tk = com.seyyedvpn.client.ui.ServerListTokens.forTheme(settings.isLightTheme)
        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRawRoundedBox(tk.elevatedSurface, tk.activeBorder, 18f, 1.15f)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        }
        card.addView(TextView(this).apply {
            text = if (isFa) "فیلتر پروتکل" else "Filter by Protocol"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        })
        val protos = listOf(
            "all" to (if (isFa) "همه پروتکل‌ها" else "All Protocols"),
            "vless" to "VLESS",
            "aether" to "AETHER",
            "vmess" to "VMess",
            "trojan" to "Trojan",
            "ssh" to "SSH"
        )
        for ((k, label) in protos) {
            val active = serverListProtocolFilter == k
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRawRoundedBox(
                    if (active) tk.selectedServerSurface else tk.primarySurface,
                    if (active) tk.activeBorder else tk.defaultBorder,
                    12f,
                    if (active) 1.25f else 1f
                )
                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(7f)
                }
                setOnClickListener {
                    serverListProtocolFilter = k
                    refreshVisibleServers()
                    dlg.dismiss()
                }
            }
            row.addView(TextView(this).apply {
                text = label
                typeface = if (active) AppFonts.bold(this@MainActivity) else AppFonts.regular(this@MainActivity)
                setTextColor(Color.parseColor(if (active) tk.secondaryAccent else tk.textPrimary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (active) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    typeface = AppFonts.bold(this@MainActivity)
                    setTextColor(Color.parseColor(tk.primaryAccent))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                })
            }
            card.addView(row)
        }
        dlg.setContentView(card)
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.86f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun buildLocationsScreen(): LinearLayout {
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        val tk = com.seyyedvpn.client.ui.ServerListTokens.forTheme(isLight)
        val dir = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(tk.mainBg))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // Hidden compatibility views kept bound so all existing updaters & tutorial hooks remain 100% safe
        val compatHidden = LinearLayout(this).apply { visibility = View.GONE }
        favFilterBtn = TextView(this)
        connectedHeroCard = LinearLayout(this)
        connHeroFlag = CountryFlagView(this)
        connHeroName = TextView(this)
        connHeroIp = TextView(this)
        connHeroDown = TextView(this)
        connHeroPingBox = LinearLayout(this)
        connHeroSignal = SignalBarsView(this)
        connHeroPing = TextView(this)
        connHeroUp = TextView(this)
        slideDisconnectView = SlideToDisconnectView(this)
        smartAutoBestCard = LinearLayout(this)
        smartAutoIconOrb = FrameLayout(this)
        smartAutoTogglePill = LinearLayout(this)
        smartAutoToggleText = TextView(this)
        smartAutoSwitchTrack = FrameLayout(this)
        smartAutoSwitchKnob = View(this).apply { layoutParams = FrameLayout.LayoutParams(dp(12f), dp(12f)) }
        smartAutoSwitchTrack.addView(smartAutoSwitchKnob)
        bestPingBtn = TextView(this)
        bestSpeedBtn = TextView(this)
        speedAllBtn = TextView(this)
        inlineSpeedBanner = LinearLayout(this)
        inlineSpeedText = TextView(this)
        inlineSpeedBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        forestFilterBtnBox = LinearLayout(this)
        forestFilterBtnIcon = ForestVectorIconView(this, "filter")
        forestFilterBtnText = TextView(this)
        forestLastSyncText = TextView(this)
        pingAllBtn = TextView(this)
        forestArtworkView = ForestIllustrationView(this)
        forestCollapseIcon = ForestVectorIconView(this, "chevron_up")
        forestPanelBodyBox = LinearLayout(this)
        forestActiveFlag = CountryFlagView(this)
        forestStatusShieldIcon = ForestVectorIconView(this, "shield_check")
        forestStatusText = TextView(this)
        forestActiveCountryText = TextView(this)
        forestActiveCityText = TextView(this)
        forestConnTimerVal = TextView(this)
        forestConnPingVal = TextView(this)
        forestConnProtoVal = TextView(this)
        forestConnIpVal = TextView(this)
        forestConnSpeedRow = LinearLayout(this)
        forestConnSpeedVal = TextView(this)
        forestMainActionBtn = LinearLayout(this)
        forestMainActionIcon = ForestVectorIconView(this, "power")
        forestMainActionText = TextView(this)
        compatHidden.addView(favFilterBtn)
        compatHidden.addView(connectedHeroCard)
        compatHidden.addView(smartAutoBestCard)
        compatHidden.addView(inlineSpeedBanner)
        root.addView(compatHidden)

        // ── 1. MAIN HEADER (58dp, padding 16dp): Title «سرورها» + Inline Search + Search Icon + Overflow Menu + Seyyed S Logo ──
        val headerWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(tk.mainBg))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        locationsHeaderSection = headerWrap

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = dir
            minimumHeight = dp(58f)
            setPadding(dp(16f), dp(8f), dp(16f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        tourServersSearchRow = headerRow

        val titleView = TextView(this).apply {
            text = if (isFa) "سرورها" else "Servers"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(titleView)

        // Inline Search Box (hidden until Search icon is tapped; restores expansion state on close)
        val inlineSearchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = dir
            visibility = if (serverListSearchExpanded || searchQuery.isNotBlank()) View.VISIBLE else View.GONE
            background = makeRawRoundedBox(tk.primarySurface, tk.activeBorder, 12f, 1.1f)
            setPadding(dp(10f), 0, dp(8f), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(42f), 1f).apply {
                marginEnd = dp(8f)
            }
        }
        inlineSearchBox.addView(com.seyyedvpn.client.ui.ServerListVectorIconView(this, "search").apply {
            tintColor = Color.parseColor(tk.secondaryAccent)
            layoutParams = LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginEnd = dp(8f) }
        })
        searchBox = EditText(this).apply {
            hint = if (isFa) "جستجوی کشور، سرور یا پروتکل" else "Search country, server or protocol"
            setText(searchQuery)
            typeface = AppFonts.regular(this@MainActivity)
            setHintTextColor(Color.parseColor(tk.textMuted))
            setTextColor(Color.parseColor(tk.textPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            isSingleLine = true
            background = null
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val nextQ = s?.toString()?.trim().orEmpty()
                    serverSearchDebounceRunnable?.let { searchBox.removeCallbacks(it) }
                    val r = Runnable {
                        searchQuery = nextQ
                        refreshVisibleServers()
                    }
                    serverSearchDebounceRunnable = r
                    searchBox.postDelayed(r, 175L)
                }
            })
        }
        inlineSearchBox.addView(searchBox)
        val closeSearchBtn = FrameLayout(this).apply {
            contentDescription = if (isFa) "بستن جستجو" else "Close search"
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f))
        }
        closeSearchBtn.addView(com.seyyedvpn.client.ui.ServerListVectorIconView(this, "close").apply {
            tintColor = Color.parseColor(tk.textSecondary)
            layoutParams = FrameLayout.LayoutParams(dp(16f), dp(16f), Gravity.CENTER)
        })
        inlineSearchBox.addView(closeSearchBtn)
        headerRow.addView(inlineSearchBox)

        // Search Trigger Icon (44dp touch target)
        val searchIconBtn = FrameLayout(this).apply {
            contentDescription = if (isFa) "جستجو" else "Search"
            visibility = if (inlineSearchBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f))
        }
        searchIconBtn.addView(com.seyyedvpn.client.ui.ServerListVectorIconView(this, "search").apply {
            tintColor = Color.parseColor(tk.textPrimary)
            layoutParams = FrameLayout.LayoutParams(dp(22f), dp(22f), Gravity.CENTER)
        })
        searchIconBtn.setOnClickListener {
            if (savedExpandedBeforeSearch == null) {
                savedExpandedBeforeSearch = HashMap(mobileExpandedCountries)
            }
            serverListSearchExpanded = true
            titleView.visibility = View.GONE
            searchIconBtn.visibility = View.GONE
            inlineSearchBox.visibility = View.VISIBLE
            searchBox.requestFocus()
            try {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.showSoftInput(searchBox, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Exception) {}
        }
        closeSearchBtn.setOnClickListener {
            if (searchBox.text.isNotEmpty()) {
                searchBox.setText("")
            } else {
                serverListSearchExpanded = false
                inlineSearchBox.visibility = View.GONE
                titleView.visibility = View.VISIBLE
                searchIconBtn.visibility = View.VISIBLE
                savedExpandedBeforeSearch?.let { prev ->
                    mobileExpandedCountries.clear()
                    mobileExpandedCountries.putAll(prev)
                    savedExpandedBeforeSearch = null
                }
                try {
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                    imm?.hideSoftInputFromWindow(searchBox.windowToken, 0)
                } catch (_: Exception) {}
                refreshVisibleServers()
            }
        }
        headerRow.addView(searchIconBtn)

        // Existing Seyyed S Brand Logo on far left (34dp, subtle purple frame, returns home on tap)
        val brandLogoBox = FrameLayout(this).apply {
            contentDescription = "SEYYED"
            background = makeRawRoundedBox(tk.elevatedSurface, tk.activeBorder, 10f, 1.1f)
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f)).apply {
                marginStart = dp(6f)
            }
            setOnClickListener { closeServersSheetAnimated() }
        }
        brandLogoBox.addView(ImageView(this).apply {
            setImageResource(R.drawable.seyyed_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(dp(26f), dp(26f), Gravity.CENTER)
        })
        headerRow.addView(brandLogoBox)

        headerWrap.addView(headerRow)

        // ── 2. HORIZONTAL FILTER TABS (RTL: همه | محبوب | پینگ پایین | کم‌مصرف) ──
        val filterScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = dir
            setPadding(dp(16f), dp(4f), dp(16f), dp(10f))
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = dir
        }
        data class FilterTabSpec(val key: String, val label: String, val iconKey: String?)
        val filterTabs = listOf(
            FilterTabSpec("all", if (isFa) "همه" else "All", null),
            FilterTabSpec("fav", if (isFa) "محبوب" else "Favorites", "star"),
            FilterTabSpec("low_ping", if (isFa) "پینگ پایین" else "Low Ping", "signal"),
            FilterTabSpec("low_mult", if (isFa) "کم‌مصرف" else "Eco", "eco")
        )
        val tabHolders = mutableListOf<Triple<String, LinearLayout, Pair<TextView, com.seyyedvpn.client.ui.ServerListVectorIconView?>>>()
        fun refreshFilterTabsVisual() {
            val activeKey = if (serverListFilterMode in listOf("all", "fav", "low_ping", "low_mult")) serverListFilterMode else "all"
            for ((key, box, pair) in tabHolders) {
                val active = activeKey == key
                val (tv, ic) = pair
                box.background = if (active) {
                    makeRawRoundedBox(tk.primaryAccent, tk.primaryAccent, 20f)
                } else {
                    makeRawRoundedBox(tk.primarySurface, tk.defaultBorder, 20f, 1f)
                }
                val fg = if (active) Color.WHITE else Color.parseColor(tk.textSecondary)
                tv.setTextColor(fg)
                ic?.tintColor = fg
            }
        }
        serverListFilterChipStylers = { refreshFilterTabsVisual() }

        for (spec in filterTabs) {
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutDirection = dir
                minimumHeight = dp(38f)
                setPadding(dp(14f), dp(6f), dp(14f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38f)).apply {
                    marginEnd = dp(8f)
                }
            }
            val ic = spec.iconKey?.let { ik ->
                com.seyyedvpn.client.ui.ServerListVectorIconView(this, ik).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(15f), dp(15f)).apply {
                        marginEnd = dp(6f)
                    }
                }
            }
            if (ic != null) pill.addView(ic)
            val tv = TextView(this).apply {
                text = spec.label
                typeface = AppFonts.bold(this@MainActivity)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                includeFontPadding = false
            }
            pill.addView(tv)
            pill.setOnClickListener {
                serverListFilterMode = spec.key
                favFilterOnly = (spec.key == "fav")
                refreshFilterTabsVisual()
                refreshVisibleServers()
            }
            tabHolders.add(Triple(spec.key, pill, tv to ic))
            filterRow.addView(pill)
        }
        refreshFilterTabsVisual()
        filterScroll.addView(filterRow)
        headerWrap.addView(filterScroll)
        root.addView(headerWrap)

        // ── SCROLLABLE LIST HEADER: Neon 4-Tile Command Dock + Server Count & View Mode Toolbar ──
        val listHeaderWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = dir
            layoutParams = android.widget.AbsListView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        // Hidden compatibility switch views so existing updaters stay 100% safe
        forestSmartSwitchTrack = FrameLayout(this)
        forestSmartSwitchKnob = View(this).apply { layoutParams = FrameLayout.LayoutParams(dp(16f), dp(16f)) }
        forestSmartSwitchTrack.addView(forestSmartSwitchKnob)
        compatHidden.addView(forestSmartSwitchTrack)

        // ── 3. NEON 4-TILE COMMAND DOCK (تست پینگ همه | بروزرسانی | مرتب‌سازی | پروتکل) ──
        val neonDockWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = dir
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor(if (isLight) "#F5F2FF" else "#121326"),
                    Color.parseColor(if (isLight) "#EEF6FF" else "#0E1526")
                )
            ).apply {
                cornerRadius = dpF(16f)
                setStroke(dp(1f), Color.parseColor(if (isLight) "#D9CEFF" else "#3A2C6B"))
            }
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(1f), dp(2f), dp(1f), dp(10f))
            }
        }
        tourServersActionBar = neonDockWrap

        fun makeNeonCommandTile(
            emojiOrGlyph: String,
            label: String,
            glowHex: String,
            bgStartHex: String,
            bgEndHex: String,
            marginEndDp: Float,
            onClick: () -> Unit
        ): LinearLayout {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor(bgStartHex), Color.parseColor(bgEndHex))
                ).apply {
                    cornerRadius = dpF(13f)
                    setStroke(dp(1.1f), Color.parseColor(glowHex))
                }
                setPadding(dp(4f), dp(10f), dp(4f), dp(9f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (marginEndDp > 0f) marginEnd = dp(marginEndDp)
                }
                setOnClickListener {
                    animate().scaleX(0.94f).scaleY(0.94f).setDuration(80L).withEndAction {
                        animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                    }.start()
                    onClick()
                }
            }
            val iconCircle = FrameLayout(this).apply {
                background = makeRawRoundedBox(
                    if (isLight) "#FFFFFF" else "#181B30",
                    glowHex,
                    99f,
                    1.2f
                )
                layoutParams = LinearLayout.LayoutParams(dp(30f), dp(30f))
            }
            iconCircle.addView(TextView(this).apply {
                text = emojiOrGlyph
                typeface = AppFonts.bold(this@MainActivity)
                setTextColor(Color.parseColor(glowHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            })
            tile.addView(iconCircle)
            tile.addView(TextView(this).apply {
                text = label
                typeface = AppFonts.bold(this@MainActivity)
                setTextColor(Color.parseColor(tk.textPrimary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.6f)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6f)
                }
            })
            return tile
        }

        neonDockWrap.addView(makeNeonCommandTile(
            emojiOrGlyph = "⚡",
            label = if (isFa) "پینگ همه" else "Ping All",
            glowHex = if (isLight) "#059669" else "#36E69A",
            bgStartHex = if (isLight) "#ECFDF5" else "#112824",
            bgEndHex = if (isLight) "#FFFFFF" else "#0D1A1E",
            marginEndDp = 6f
        ) { pingAllAndSort() })

        neonDockWrap.addView(makeNeonCommandTile(
            emojiOrGlyph = "↻",
            label = if (isFa) "بروزرسانی" else "Refresh",
            glowHex = if (isLight) "#7B3FF2" else "#A47AFF",
            bgStartHex = if (isLight) "#F4EEFF" else "#1D1635",
            bgEndHex = if (isLight) "#FFFFFF" else "#121324",
            marginEndDp = 6f
        ) {
            uiScope.launch {
                if (vault.sessionToken.isNotBlank()) syncAccountSilent(notifyUser = true, forceFresh = true)
                if (vault.externalSubs.isNotEmpty()) refreshExternalSubsSilent(notifyUser = false)
                refreshVisibleServers()
            }
        })

        neonDockWrap.addView(makeNeonCommandTile(
            emojiOrGlyph = "↕",
            label = if (isFa) "مرتب‌سازی" else "Sort",
            glowHex = if (isLight) "#D97706" else "#F4C45E",
            bgStartHex = if (isLight) "#FFFBEB" else "#262015",
            bgEndHex = if (isLight) "#FFFFFF" else "#14141F",
            marginEndDp = 6f
        ) { showServerSortSheet() })

        neonDockWrap.addView(makeNeonCommandTile(
            emojiOrGlyph = "◈",
            label = if (isFa) "پروتکل" else "Protocol",
            glowHex = if (isLight) "#0284C7" else "#38BDF8",
            bgStartHex = if (isLight) "#F0F9FF" else "#102235",
            bgEndHex = if (isLight) "#FFFFFF" else "#0F1524",
            marginEndDp = 0f
        ) { showProtocolFilterSheet() })

        listHeaderWrap.addView(neonDockWrap)

        // ── 4. SERVER COUNT & VIEW MODE TOOLBAR (42dp): «۱۲ کشور • ۳۸ سرور» | Segmented List/Compact Switch ──
        val countToolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = dir
            minimumHeight = dp(42f)
            setPadding(dp(4f), dp(2f), dp(4f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        countToolbar.addView(com.seyyedvpn.client.ui.ServerListVectorIconView(this, "server_stack").apply {
            tintColor = Color.parseColor(tk.secondaryAccent)
            layoutParams = LinearLayout.LayoutParams(dp(17f), dp(17f)).apply { marginEnd = dp(8f) }
        })
        forestServerCountText = TextView(this).apply {
            text = if (isFa) {
                com.seyyedvpn.client.model.UiDigitLocalizer.digits("${mobileCountryGroups.size} کشور • ${allProfiles.size} سرور")
            } else {
                "${mobileCountryGroups.size} countries • ${allProfiles.size} servers"
            }
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textSecondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        countToolbar.addView(forestServerCountText)

        // Segmented View Mode Selector (Grouped Country List [default] vs Compact Flat List)
        val viewSegWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRawRoundedBox(tk.primarySurface, tk.defaultBorder, 10f)
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
        }
        val listModeBtn = FrameLayout(this).apply {
            contentDescription = if (isFa) "نمایش دسته‌بندی کشورها" else "Country list view"
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(28f))
        }
        val listModeIcon = com.seyyedvpn.client.ui.ServerListVectorIconView(this, "list_view").apply {
            layoutParams = FrameLayout.LayoutParams(dp(16f), dp(16f), Gravity.CENTER)
        }
        listModeBtn.addView(listModeIcon)

        val compactModeBtn = FrameLayout(this).apply {
            contentDescription = if (isFa) "نمایش فشرده همه سرورها" else "Compact flat view"
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(28f))
        }
        val compactModeIcon = com.seyyedvpn.client.ui.ServerListVectorIconView(this, "grid_view").apply {
            layoutParams = FrameLayout.LayoutParams(dp(16f), dp(16f), Gravity.CENTER)
        }
        compactModeBtn.addView(compactModeIcon)

        fun styleViewSegments() {
            listModeBtn.background = if (!serverListCompactMode) makeRawRoundedBox(tk.selectedServerSurface, tk.activeBorder, 8f, 0.9f) else null
            listModeIcon.tintColor = Color.parseColor(if (!serverListCompactMode) tk.secondaryAccent else tk.textMuted)
            compactModeBtn.background = if (serverListCompactMode) makeRawRoundedBox(tk.selectedServerSurface, tk.activeBorder, 8f, 0.9f) else null
            compactModeIcon.tintColor = Color.parseColor(if (serverListCompactMode) tk.secondaryAccent else tk.textMuted)
        }
        listModeBtn.setOnClickListener {
            if (serverListCompactMode) {
                serverListCompactMode = false
                styleViewSegments()
                if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
            }
        }
        compactModeBtn.setOnClickListener {
            if (!serverListCompactMode) {
                serverListCompactMode = true
                styleViewSegments()
                if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
            }
        }
        styleViewSegments()
        viewSegWrap.addView(listModeBtn)
        viewSegWrap.addView(compactModeBtn)
        countToolbar.addView(viewSegWrap)
        listHeaderWrap.addView(countToolbar)

        // Empty State Container (Section 32: Empty Favorites / No Search Results / Empty List)
        serverListEmptyStateBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            background = makeRawRoundedBox(tk.primarySurface, tk.defaultBorder, 16f)
            setPadding(dp(20f), dp(24f), dp(20f), dp(24f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12f)
            }
        }
        serverListEmptyStateText = TextView(this).apply {
            text = if (isFa) "سروری با این مشخصات پیدا نشد." else "No matching servers found."
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.parseColor(tk.textSecondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        serverListEmptyStateBox.addView(serverListEmptyStateText)
        serverListEmptyStateBox.addView(TextView(this).apply {
            text = if (isFa) "نمایش همه سرورها" else "Show all servers"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = makeRawRoundedBox(tk.primaryAccent, null, 10f)
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            setOnClickListener {
                serverListFilterMode = "all"
                serverListProtocolFilter = "all"
                favFilterOnly = false
                searchQuery = ""
                searchBox.setText("")
                serverListFilterChipStylers?.invoke()
                refreshVisibleServers()
            }
        })
        listHeaderWrap.addView(serverListEmptyStateBox)

        // ── 5. SCROLLABLE COUNTRY & SERVER LIST (with 96dp bottom inset so fixed bottom nav NEVER covers last row!) ──
        serverAdapter = ServerListAdapter()
        serversListView = ListView(this).apply {
            divider = null
            dividerHeight = 0
            setPadding(dp(14f), dp(2f), dp(14f), dp(96f))
            clipToPadding = false
            addHeaderView(listHeaderWrap, null, false)
            adapter = serverAdapter
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(serversListView)

        updateFavFilterButtonUi()
        updateMobileForestSmartSwitch()
        updateMobileForestConnectionPanel()

        return root
    }

    // ==================== SCREEN 3 & 4: EXTERNAL SUBS & DIAGNOSTICS ====================

    private fun buildSubsScreen(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(8f))
        }
        hdr.addView(makeChip(T("BackHome"), bgCardElevated, borderCol, txtPrimary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) }
            setOnClickListener { navigateToScreenAnimated("Home") }
        })
        hdr.addView(makeChip(T("UpdateAll"), bgCardElevated, borderCol, txtPrimary).apply {
            setOnClickListener { updateAllExtSubs() }
        })
        hdr.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1f), 1f) })
        hdr.addView(TextView(this).apply {
            text = T("AddExtSub")
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            background = makeAccentGradient(11f)
            setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
            setOnClickListener { showAddExtSubDialog() }
        })
        root.addView(hdr)

        subsAdapter = SubListAdapter()
        subsListView = ListView(this).apply {
            divider = null
            dividerHeight = dp(8f)
            setPadding(dp(16f), dp(6f), dp(16f), dp(16f))
            clipToPadding = false
            adapter = subsAdapter
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(subsListView)
        return root
    }

    private fun buildLogsScreen(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(8f))
        }
        hdr.addView(makeChip(T("BackHome"), bgCardElevated, borderCol, txtPrimary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) }
            setOnClickListener { navigateToScreenAnimated("Home") }
        })
        hdr.addView(TextView(this).apply {
            text = "🩺 Test Tunnel"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            background = makeAccentGradient(11f)
            setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) }
            setOnClickListener { verifyActiveTunnelNow() }
        })
        hdr.addView(makeChip("Clear", bgCardElevated, borderCol, txtPrimary).apply {
            setOnClickListener { VpnStateBus.clearLogs() }
        })
        root.addView(hdr)

        logsTextView = makeLabel("", 11f, "#A78BFA").apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
        }
        logsScrollView = ScrollView(this).apply {
            background = makeRoundedBox(bgInput, borderCol, 14f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                setMargins(dp(16f), dp(4f), dp(16f), dp(16f))
            }
            addView(logsTextView)
        }
        root.addView(logsScrollView)
        return root
    }

    // ==================== SCREEN 5: AI COMPATIBILITY & IP REJECTION RADAR ====================

    private fun buildAiRadarScreen(): LinearLayout {
        val isFa = settings.language == "fa"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // Top Chrome Header (LTR chrome consistency matching Windows v310_ai_radar)
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(16f), dp(12f), dp(16f), dp(8f))
        }
        hdr.addView(makeChip("←", bgCardElevated, borderCol, txtPrimary).apply {
            setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
            setOnClickListener { navigateToScreenAnimated(aiReturnScreen.ifBlank { "Home" }) }
        })
        hdr.addView(makeLabel(T("AiRadarTitle"), 14.5f, txtPrimary, bold = true).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        aiHeaderScorePill = makeChip("AI RADAR", "#1F818CF8", "#55818CF8", "#A78BFA").apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
        }
        hdr.addView(aiHeaderScorePill)
        root.addView(hdr)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15f), dp(2f), dp(15f), dp(18f))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // 1. Target Link & Exit IP Control Card
        val ctrlCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCardElevated, "#4D6D4AFF", 20f)
            setPadding(dp(13f), dp(12f), dp(13f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }

        val targetBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBox(bgInput, borderCol, 14f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            setOnClickListener { toggleAiInlineServerPicker() }
        }
        aiTargetFlagView = CountryFlagView(this).apply {
            countryCode = "GL"
            isCircular = false
            layoutParams = LinearLayout.LayoutParams(dp(42f), dp(28f)).apply { marginEnd = dp(10f) }
        }
        val targetInfoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) }
        }
        aiTargetNameView = makeLabel(T("NoLocation"), 13.2f, txtPrimary, bold = true).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        aiTargetProtoView = makeLabel("VLESS", 10.2f, txtMuted, bold = true).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2f) }
        }
        targetInfoCol.addView(aiTargetNameView)
        targetInfoCol.addView(aiTargetProtoView)

        val pickChip = makeChip(T("AiPickServer"), "#1F818CF8", "#4D818CF8", "#A78BFA").apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(dp(9f), dp(5f), dp(9f), dp(5f))
            isClickable = false
        }
        targetBox.addView(aiTargetFlagView)
        targetBox.addView(targetInfoCol)
        targetBox.addView(pickChip)
        ctrlCard.addView(targetBox)

        // Collapsible Inline Server Picker
        aiInlinePickerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        }
        aiInlinePickerScroll = ScrollView(this).apply {
            background = makeRoundedBox(bgInput, "#66818CF8", 13f)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(168f)).apply { topMargin = dp(6f) }
            addView(aiInlinePickerContainer)
        }
        ctrlCard.addView(aiInlinePickerScroll)

        // Exit IP + Direct/WARP Test Mode Row
        val ipModeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(9f)
                bottomMargin = dp(9f)
            }
        }
        val ipBox = FrameLayout(this).apply {
            background = makeRoundedBox(bgInput, borderCol, 11f)
            setPadding(dp(9f), dp(6.5f), dp(9f), dp(6.5f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(7f) }
        }
        aiDetectedIpView = makeLabel("🌐 IP: ---.---.---.---", 10.8f, txtSecondary, bold = true).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        ipBox.addView(aiDetectedIpView)

        aiWarpToggleChip = makeChip(T("AiModeDirect"), bgInput, borderCol, txtSecondary).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(dp(10f), dp(6.5f), dp(10f), dp(6.5f))
            setOnClickListener { toggleAiWarpTestMode() }
        }
        ipModeRow.addView(ipBox)
        ipModeRow.addView(aiWarpToggleChip)
        ctrlCard.addView(ipModeRow)

        // Action Buttons: Test This Link | Scan All Links | Clear Previous Scans
        val btnsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        aiRunSingleBtn = TextView(this).apply {
            text = T("AiBtnTestOne")
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.7f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = makeEmeraldGradient(13f)
            setPadding(dp(5f), dp(9.5f), dp(5f), dp(9.5f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f).apply { marginEnd = dp(5f) }
            setOnClickListener { onRunSingleAiAuditClicked() }
        }
        aiRunAllBtn = TextView(this).apply {
            text = T("AiBtnScanAll")
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.7f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = makeAccentGradient(13f)
            setPadding(dp(5f), dp(9.5f), dp(5f), dp(9.5f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply { marginEnd = dp(5f) }
            setOnClickListener { onRunBatchAiAuditClicked() }
        }
        aiClearResultsBtn = makeChip(T("AiBtnClear"), "#1AFB7185", "#55FB7185", "#FB7185").apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.4f)
            setPadding(dp(8.5f), dp(9.5f), dp(8.5f), dp(9.5f))
            maxLines = 1
            setOnClickListener { clearAiRadarHistory(resetToChecking = false, notifyUser = true) }
        }
        btnsRow.addView(aiRunSingleBtn)
        btnsRow.addView(aiRunAllBtn)
        btnsRow.addView(aiClearResultsBtn)
        ctrlCard.addView(btnsRow)

        aiScanStatusView = makeLabel(T("AiRadarSub"), 10.8f, txtMuted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(2f), dp(8f), dp(2f), dp(4f))
        }
        ctrlCard.addView(aiScanStatusView)

        aiScanProgBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4.5f)).apply { topMargin = dp(2f) }
        }
        ctrlCard.addView(aiScanProgBar)
        body.addView(ctrlCard)

        // 2. 2x3 Official AI Brand Matrix (ChatGPT, Gemini, Claude, Grok, Perplexity, Copilot)
        aiCardViews.clear()
        val catalog = AiRadarTester.BRAND_CATALOG
        for (rowIdx in 0 until 3) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(7f)
                }
            }
            for (colIdx in 0..1) {
                val (bId, bName, bProv) = catalog[rowIdx * 2 + colIdx]
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = makeRoundedBox(bgCard, borderCol, 16f)
                    setPadding(dp(11f), dp(10f), dp(11f), dp(10f))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx == 0) marginEnd = dp(3.5f) else marginStart = dp(3.5f)
                    }
                }
                val topBrandRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    setPadding(0, 0, 0, dp(8f))
                }
                val logoView = AiBrandLogoView(this).apply {
                    brandId = bId
                    showBadgeFrame = true
                    isLightMode = settings.isLightTheme
                    layoutParams = LinearLayout.LayoutParams(dp(38f), dp(38f)).apply { marginEnd = dp(9f) }
                }
                val nameCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                nameCol.addView(makeLabel(bName, 13.2f, txtPrimary, bold = true).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                nameCol.addView(makeLabel(bProv, 9.8f, txtMuted, bold = true).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                topBrandRow.addView(logoView)
                topBrandRow.addView(nameCol)
                card.addView(topBrandRow)

                val stPill = TextView(this).apply {
                    text = if (isFa) "تست نشده" else "Untested"
                    typeface = AppFonts.bold(this@MainActivity)
                    setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtMuted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    background = makeRoundedBox("#1464748B", "#00000000", 9f)
                    setPadding(dp(8f), dp(4.5f), dp(8f), dp(4.5f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(6f)
                    }
                }
                card.addView(stPill)

                val detText = makeLabel(if (isFa) "آماده بررسی آی‌پی" else "Ready to audit IP", 10f, txtSecondary).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                card.addView(detText)

                aiCardViews[bId] = AiCardUiRefs(card, logoView, stPill, detText)
                rowLayout.addView(card)
            }
            body.addView(rowLayout)
        }

        // 3. Smart Recommendation & 1-Click Connect Card
        aiRecommendationCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCardElevated, "#5510B981", 16f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2f)
                bottomMargin = dp(10f)
            }
        }
        aiRecommendationText = makeLabel("", 11.2f, txtPrimary, bold = true).apply {
            setLineSpacing(dpF(3f), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        aiConnectRecommendedBtn = TextView(this).apply {
            text = T("AiBtnConnectDirect")
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            background = makeAccentGradient(12f)
            setPadding(dp(10f), dp(9f), dp(10f), dp(9f))
            setOnClickListener { connectFromAiRecommendation() }
        }
        aiRecommendationCard.addView(aiRecommendationText)
        aiRecommendationCard.addView(aiConnectRecommendedBtn)
        body.addView(aiRecommendationCard)

        // 4. Multi-Server Tested Leaderboard
        aiLeaderboardSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2f)
            }
        }
        val lbHdrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), 0, dp(2f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        lbHdrRow.addView(makeLabel(T("AiLeaderboardTitle"), 12.2f, "#A78BFA", bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        lbHdrRow.addView(makeChip(T("AiBtnClear"), "#16FB7185", "#44FB7185", "#FB7185").apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            setPadding(dp(8f), dp(3.5f), dp(8f), dp(3.5f))
            setOnClickListener { clearAiRadarHistory(resetToChecking = false, notifyUser = true) }
        })
        aiLeaderboardSection.addView(lbHdrRow)
        aiLeaderboardListBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        aiLeaderboardSection.addView(aiLeaderboardListBox)
        body.addView(aiLeaderboardSection)

        scroll.addView(body)
        root.addView(scroll)
        return root
    }

    // ==================== OPENING INTRO VIDEO SPLASH & 2-MODE / 2-STEP AUTH OVERLAY ====================

    private fun dismissSystemSplash() {
        removeSystemSplash?.invoke()
        removeSystemSplash = null
    }

    private fun releaseIntroPlayer() {
        introSafetyRunnable?.let { introOverlay?.removeCallbacks(it) }
        introSafetyRunnable = null
        try {
            introPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            introPlayer?.release()
        } catch (_: Exception) {
        }
        introPlayer = null
        introSurface?.release()
        introSurface = null
    }

    private fun dismissIntroOverlay(immediate: Boolean = false) {
        if (introPlayedThisSession) return
        introPlayedThisSession = true
        dismissSystemSplash()
        releaseIntroPlayer()

        @Suppress("DEPRECATION")
        window.statusBarColor = com.seyyedvpn.client.ThemeRemap.pc(bgCanvas)
        @Suppress("DEPRECATION")
        window.navigationBarColor = com.seyyedvpn.client.ThemeRemap.pc(bgCanvas)

        val ov = introOverlay
        val finishCleanup = cleanup@{
            ov?.visibility = View.GONE
            if (ov != null && ::rootStack.isInitialized) {
                try {
                    rootStack.removeView(ov)
                } catch (_: Exception) {
                }
            }
            introOverlay = null
            if (isFinishing || isDestroyed) return@cleanup
            requestNotifPermissionIfNeeded()
            if (vault.sessionToken.isNotBlank() && !settings.spotlightTourDone && !isTutorialOpen) {
                showTutorialStep(1)
            }
        }

        if (immediate || ov == null || ov.visibility != View.VISIBLE) {
            finishCleanup()
        } else {
            ov.animate()
                .alpha(0f)
                .setDuration(340L)
                .withEndAction { finishCleanup() }
                .start()
        }
    }

    private fun buildIntroOverlay(): FrameLayout {
        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val texView = TextureView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        }

        var videoW = 720
        var videoH = 1280
        lateinit var skipBtn: TextView
        lateinit var loadingDock: LinearLayout
        lateinit var progressTrack: FrameLayout
        lateinit var progressFill: View
        lateinit var progressPctTv: TextView

        fun updateIntroProgress(ratio: Float) {
            val r = ratio.coerceIn(0f, 1f)
            val tw = progressTrack.width
            if (tw > 0) {
                val lp = progressFill.layoutParams
                val targetW = (tw * r).toInt().coerceAtLeast(if (r > 0f) dp(4f) else 0)
                if (lp.width != targetW) {
                    lp.width = targetW
                    progressFill.layoutParams = lp
                }
            }
            val pct = (r * 100f).toInt()
            progressPctTv.text = "$pct%"
        }

        fun armIntroTimeout(delayMs: Long) {
            introSafetyRunnable?.let(container::removeCallbacks)
            val safety = Runnable { dismissIntroOverlay(immediate = !introHasVideoFrame) }
            introSafetyRunnable = safety
            container.postDelayed(safety, delayMs)
        }

        fun revealIntro(player: MediaPlayer) {
            if (introOverlay !== container || introPlayer !== player || introHasVideoFrame) return
            introHasVideoFrame = true
            dismissSystemSplash()
            skipBtn.visibility = View.VISIBLE
            loadingDock.visibility = View.VISIBLE
            armIntroTimeout(10000L)
        }

        fun applyFitCenterTransform(viewW: Int, viewH: Int) {
            if (viewW <= 0 || viewH <= 0 || videoW <= 0 || videoH <= 0) return
            val viewRatio = viewW.toFloat() / viewH.toFloat()
            val videoRatio = videoW.toFloat() / videoH.toFloat()
            val scaleX: Float
            val scaleY: Float
            if (videoRatio > viewRatio) {
                scaleX = 1f
                scaleY = viewRatio / videoRatio
            } else {
                scaleX = videoRatio / viewRatio
                scaleY = 1f
            }
            val matrix = Matrix()
            matrix.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
            texView.setTransform(matrix)
        }

        texView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                applyFitCenterTransform(width, height)
                try {
                    val mp = MediaPlayer()
                    introPlayer = mp
                    introSurface = Surface(surfaceTexture).also(mp::setSurface)
                    resources.openRawResourceFd(R.raw.intro).use { afd ->
                        if (afd == null) {
                            dismissIntroOverlay(immediate = true)
                            return
                        }
                        mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    }
                    mp.isLooping = false
                    mp.setVolume(0.92f, 0.92f)
                    mp.setOnVideoSizeChangedListener { _, w, h ->
                        if (w > 0 && h > 0) {
                            videoW = w
                            videoH = h
                            applyFitCenterTransform(texView.width, texView.height)
                        }
                    }
                    mp.setOnPreparedListener { player ->
                        applyFitCenterTransform(texView.width, texView.height)
                        player.start()
                    }
                    mp.setOnInfoListener { player, event, _ ->
                        if (event != MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) return@setOnInfoListener false
                        revealIntro(player)
                        true
                    }
                    mp.setOnCompletionListener {
                        dismissIntroOverlay(immediate = false)
                    }
                    mp.setOnErrorListener { _, _, _ ->
                        dismissIntroOverlay(immediate = true)
                        true
                    }
                    mp.prepareAsync()
                } catch (_: Exception) {
                    dismissIntroOverlay(immediate = true)
                }
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                applyFitCenterTransform(width, height)
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                if (introOverlay === container) dismissIntroOverlay(immediate = true)
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                val player = introPlayer ?: return
                if (!introHasVideoFrame && player.currentPosition >= 60) revealIntro(player)
                val dur = player.duration
                if (dur > 100) {
                    updateIntroProgress(player.currentPosition.toFloat() / dur.toFloat())
                }
            }
        }
        container.addView(texView)

        skipBtn = TextView(this).apply {
            visibility = View.INVISIBLE
            text = T("SkipIntro")
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = makeRoundedBox("#401E293B", "#5594A3B8", 14f)
            setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(16f)
                rightMargin = dp(18f)
            }
            setOnClickListener { dismissIntroOverlay(immediate = false) }
        }
        container.addView(skipBtn)

        // Bottom Neon App Loading Progress Bar
        loadingDock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.INVISIBLE
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ).apply {
                leftMargin = dp(34f)
                rightMargin = dp(34f)
                bottomMargin = dp(44f)
            }
        }
        val labelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        val loadingLabelTv = TextView(this).apply {
            text = if (settings.language == "en") "Loading Seyyed..." else "در حال آماده‌سازی..."
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#C4B5FD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        progressPctTv = TextView(this).apply {
            text = "0%"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#E9D5FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        }
        labelRow.addView(loadingLabelTv)
        labelRow.addView(progressPctTv)
        loadingDock.addView(labelRow)

        progressTrack = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(com.seyyedvpn.client.ThemeRemap.pc("#26A78BFA"))
                cornerRadius = dpF(4f)
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6f))
        }
        progressFill = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    com.seyyedvpn.client.ThemeRemap.pc("#7C3AED"),
                    com.seyyedvpn.client.ThemeRemap.pc("#A855F7"),
                    com.seyyedvpn.client.ThemeRemap.pc("#38BDF8")
                )
            ).apply {
                cornerRadius = dpF(4f)
            }
            layoutParams = FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        progressTrack.addView(progressFill)
        loadingDock.addView(progressTrack)
        container.addView(loadingDock)

        armIntroTimeout(4000L)

        return container
    }

    private fun buildLoginOverlay(): FrameLayout {
        val isFa = settings.language == "fa"
        val frame = FrameLayout(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        frame.addView(CyberGlobeView(this).apply { isLightMode = settings.isLightTheme })

        val sv = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(24f))
        }

        val topTools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        topTools.addView(makeChip("FA / EN", bgCard, borderCol, "#A78BFA").apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6f) }
            setOnClickListener {
                settings.language = if (settings.language == "fa") "en" else "fa"
                storage.saveSettings(settings)
                rebuildEntireScreen(animateCrossFade = true)
            }
        })
        topTools.addView(makeChip("🎨", bgCard, borderCol, "#A78BFA").apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6f) }
            setOnClickListener {
                val order = listOf("forest", "obsidian", "gold", "ocean", "crimson")
                val curr = com.seyyedvpn.client.ThemeRemap.normalizeKey(settings.uiStyle)
                val nextStyle = order[(order.indexOf(curr).coerceAtLeast(0) + 1) % order.size]
                settings.uiStyle = nextStyle
                com.seyyedvpn.client.ThemeRemap.style = nextStyle
                storage.saveSettings(settings)
                rebuildEntireScreen(animateCrossFade = true)
            }
        })
        topTools.addView(makeChip("🌓", bgCard, borderCol, "#A78BFA").apply {
            setOnClickListener {
                settings.isLightTheme = !settings.isLightTheme
                storage.saveSettings(settings)
                rebuildEntireScreen(animateCrossFade = true)
            }
        })
        box.addView(topTools)

        // Glowing Logo Ring
        val logoRing = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox("#14818CF8", "#8B5CF6", 48f)
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            layoutParams = LinearLayout.LayoutParams(dp(96f), dp(96f)).apply { topMargin = dp(18f); bottomMargin = dp(10f) }
        }
        logoRing.addView(ImageView(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setImageResource(R.drawable.seyyed_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })
        box.addView(logoRing)

        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        brand.addView(makeLabel("SEYYED", 23f, txtPrimary, bold = true))
        brand.addView(makeLabel("VPN", 23f, "#818CF8", bold = true))
        box.addView(brand)

        loginSubtitleText = makeLabel(T("LoginSub"), 13f, txtMuted).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(0, dp(3f), 0, dp(18f))
        }
        box.addView(loginSubtitleText)

        // 2-Mode Segmented Switcher (ورود | ثبت‌نام)
        val modeBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = makeRoundedBox(bgCard, borderCol, 14f)
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14f)
            }
        }
        loginTabSignIn = makeChip(T("TabSignIn"), bgCard, bgCard, txtPrimary).apply {
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { setLoginModeUi("signin", 1) }
        }
        loginTabSignUp = makeChip(T("TabSignUp"), bgCard, bgCard, txtPrimary).apply {
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { setLoginModeUi("signup", 1) }
        }
        modeBar.addView(loginTabSignIn)
        modeBar.addView(loginTabSignUp)
        box.addView(modeBar)

        val formCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, "#4D818CF8", 20f)
            setPadding(dp(18f), dp(18f), dp(18f), dp(18f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // Sign-Up 2-Step Progress Header
        signUpStepHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14f)
            }
        }
        val barsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        signUpStepBar1 = View(this).apply {
            background = makeRoundedBox("#818CF8", "#818CF8", 3f)
            layoutParams = LinearLayout.LayoutParams(0, dp(5f), 1f)
        }
        val barGap = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8f), dp(5f))
        }
        signUpStepBar2 = View(this).apply {
            background = makeRoundedBox("#2A324B", "#2A324B", 3f)
            layoutParams = LinearLayout.LayoutParams(0, dp(5f), 1f)
        }
        barsRow.addView(signUpStepBar1)
        barsRow.addView(barGap)
        barsRow.addView(signUpStepBar2)
        signUpStepHeader.addView(barsRow)

        signUpStepBadgeText = makeLabel(T("SignUpStep1Badge"), 11.5f, "#C4B5FD", bold = true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = makeRoundedBox("#1E6366F1", "#44818CF8", 10f)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        signUpStepHeader.addView(signUpStepBadgeText)
        formCard.addView(signUpStepHeader)

        loginHintText = makeLabel("", 11.5f, "#C4B5FD").apply {
            background = makeRoundedBox("#246366F1", "#818CF8", 11f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        formCard.addView(loginHintText)

        // Credentials Box (Sign In + Sign Up Step 1)
        loginCredsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        loginUserLabel = makeLabel(T("Username"), 12f, txtSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5f)
            }
        }
        loginUserInput = makeEdit("", ltr = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        loginPassLabel = makeLabel(T("Password"), 12f, txtSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5f)
            }
        }
        loginPassInput = makeEdit("", ltr = true, password = true).apply {
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                    submitLoginFlow()
                    true
                } else false
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        com.seyyedvpn.client.core.ResilientDnsHttps.prewarmHost("api.itcenter.blog")
        loginCredsBox.addView(loginUserLabel)
        loginCredsBox.addView(loginUserInput)
        loginCredsBox.addView(loginPassLabel)
        loginCredsBox.addView(loginPassInput)
        formCard.addView(loginCredsBox)

        // Sign Up Step 2 Box (Subscription Link Binding)
        loginStep2Box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val chosenUserChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBox(bgInput, borderCol, 12f)
            setPadding(dp(11f), dp(8f), dp(11f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        val userNameWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        userNameWrap.addView(makeLabel("👤 ", 12.5f, "#818CF8"))
        signUpChosenUserText = makeLabel("username", 12.5f, txtPrimary, bold = true)
        userNameWrap.addView(signUpChosenUserText)

        val editStep1Btn = makeChip(T("BtnEditStep1"), bgCard, borderCol, txtSecondary).apply {
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            setOnClickListener { setLoginModeUi("signup", 1) }
        }
        chosenUserChip.addView(userNameWrap)
        chosenUserChip.addView(editStep1Btn)
        loginStep2Box.addView(chosenUserChip)

        val subHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            }
        }
        val subLabelView = makeLabel(T("SignUpSubLabel"), 12f, txtSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val pasteSubBtn = makeChip(T("BtnPaste"), bgCard, borderCol, "#A5B4FC").apply {
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            setOnClickListener {
                try {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clipTxt = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()?.trim().orEmpty()
                    if (clipTxt.isNotEmpty()) {
                        loginSubUrlInput.setText(clipTxt)
                        loginSubUrlInput.setSelection(clipTxt.length)
                    }
                } catch (_: Exception) {
                }
            }
        }
        subHeaderRow.addView(subLabelView)
        subHeaderRow.addView(pasteSubBtn)
        loginStep2Box.addView(subHeaderRow)

        loginSubUrlInput = makeEdit("https://...", ltr = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        loginStep2Box.addView(loginSubUrlInput)

        val subInfoBanner = makeLabel(T("SignUpSubHint"), 11f, "#6EE7B7").apply {
            background = makeRoundedBox("#1610B981", "#3310B981", 10f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            setLineSpacing(dpF(3f), 1f)
            gravity = if (isFa) Gravity.RIGHT else Gravity.LEFT
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        loginStep2Box.addView(subInfoBanner)
        formCard.addView(loginStep2Box)

        loginSubmitBtn = TextView(this).apply {
            text = T("BtnLogin")
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            background = makeAccentGradient(13f)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16f)
            }
            setOnClickListener { submitLoginFlow() }
        }
        formCard.addView(loginSubmitBtn)
        val loginShopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10f)
            }
        }
        loginShopRow.addView(TextView(this).apply {
            text = if (settings.language == "fa") "🔄 تمدید بسته قبلی" else "🔄 Renew Package"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            gravity = Gravity.CENTER
            background = makeRoundedBox("#1C0EA5E9", "#5538BDF8", 14f)
            setPadding(dp(10f), dp(11f), dp(10f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            }
            setOnClickListener {
                val subTxt = if (::loginSubUrlInput.isInitialized) loginSubUrlInput.text.toString().trim() else ""
                val usrTxt = if (::loginUserInput.isInitialized) loginUserInput.text.toString().trim() else ""
                val guess = subTxt.ifBlank { usrTxt.ifBlank { lastKickedIdentifier } }
                openInAppShop("renew", guess)
            }
        })
        loginShopRow.addView(TextView(this).apply {
            text = if (settings.language == "fa") "💎 خرید اشتراک جدید" else "💎 Buy New Plan"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#4FE4BD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            gravity = Gravity.CENTER
            background = makeRoundedBox("#1E10B981", "#5534D399", 14f)
            setPadding(dp(10f), dp(11f), dp(10f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { openInAppShop("new_account") }
        })
        formCard.addView(loginShopRow)

        loginErrorText = makeLabel("", 11.5f, "#FB7185").apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10f)
            }
        }
        formCard.addView(loginErrorText)
        box.addView(formCard)

        loginSwitchModeBtn = makeLabel(T("SwitchToSignUpPrompt"), 12f, "#A5B4FC", bold = true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(dp(12f), dp(12f), dp(12f), dp(8f))
            setOnClickListener {
                if (loginMode == "signin") setLoginModeUi("signup", 1)
                else setLoginModeUi("signin", 1)
            }
        }
        box.addView(loginSwitchModeBtn)

        val devCodePrefix = if (settings.language == "fa") "کد دستگاه:" else "Device Code:"
        val loginDevCodeChip = makeChip("🔑 $devCodePrefix ${BackendApi.hardwareDeviceCode}", "#18818CF8", "#3D818CF8", "#C4B5FD").apply {
            typeface = android.graphics.Typeface.MONOSPACE
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(dp(11f), dp(5.5f), dp(11f), dp(5.5f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(6f)
            }
            setOnClickListener { copyHardwareDeviceCode() }
        }
        box.addView(loginDevCodeChip)

        sv.addView(box)
        frame.addView(sv)
        setLoginModeUi(loginMode, signUpStep)
        return frame
    }

    private fun setLoginModeUi(mode: String, step: Int = 1) {
        val prevMode = loginMode
        val prevStep = signUpStep
        loginMode = if (mode == "signup") "signup" else "signin"
        signUpStep = if (loginMode == "signup") step.coerceIn(1, 2) else 1

        loginErrorText.visibility = View.GONE
        if (loginMode == "signin") {
            loginHintText.visibility = View.GONE
        }

        fun styleBtn(b: TextView, active: Boolean) {
            b.background = if (active) makeAccentGradient(10f) else makeRoundedBox(bgCard, bgCard, 10f)
            b.setTextColor(if (active) Color.WHITE else com.seyyedvpn.client.ThemeRemap.pc(txtPrimary))
        }

        val isSignIn = loginMode == "signin"
        styleBtn(loginTabSignIn, isSignIn)
        styleBtn(loginTabSignUp, !isSignIn)

        loginSubtitleText.text = if (isSignIn) T("LoginSub") else T("LoginSubSignUp")
        loginSwitchModeBtn.text = if (isSignIn) T("SwitchToSignUpPrompt") else T("SwitchToSignInPrompt")

        val activeGroup: View
        if (isSignIn) {
            signUpStepHeader.visibility = View.GONE
            loginCredsBox.visibility = View.VISIBLE
            loginStep2Box.visibility = View.GONE
            loginUserLabel.text = T("Username")
            loginPassLabel.text = T("Password")
            loginSubmitBtn.text = T("BtnLogin")
            activeGroup = loginCredsBox
        } else if (signUpStep == 1) {
            signUpStepHeader.visibility = View.VISIBLE
            val mutedBar = if (settings.isLightTheme) "#CBD5E1" else "#2A324B"
            signUpStepBar1.background = makeRoundedBox("#818CF8", "#818CF8", 3f)
            signUpStepBar2.background = makeRoundedBox(mutedBar, mutedBar, 3f)
            signUpStepBadgeText.text = T("SignUpStep1Badge")

            loginCredsBox.visibility = View.VISIBLE
            loginStep2Box.visibility = View.GONE
            loginUserLabel.text = T("SignUpUserLabel")
            loginPassLabel.text = T("SignUpPassLabel")
            loginSubmitBtn.text = T("BtnNextStep")
            activeGroup = loginCredsBox
        } else {
            signUpStepHeader.visibility = View.VISIBLE
            signUpStepBar1.background = makeRoundedBox("#10B981", "#10B981", 3f)
            signUpStepBar2.background = makeRoundedBox("#818CF8", "#818CF8", 3f)
            signUpStepBadgeText.text = T("SignUpStep2Badge")

            signUpChosenUserText.text = loginUserInput.text?.toString()?.trim().orEmpty()
            loginCredsBox.visibility = View.GONE
            loginStep2Box.visibility = View.VISIBLE
            loginHintText.visibility = View.GONE
            loginSubmitBtn.text = T("BtnCompleteSignUp")
            activeGroup = loginStep2Box
        }

        if (::loginOverlay.isInitialized && loginOverlay.visibility == View.VISIBLE &&
            (prevMode != loginMode || prevStep != signUpStep)
        ) {
            val forward = (loginMode == "signup" && prevMode == "signin") || (signUpStep > prevStep)
            val dir = if (settings.language == "fa") -1f else 1f
            val shift = dir * (if (forward) 1f else -1f) * dpF(24f)
            activeGroup.animate().cancel()
            activeGroup.alpha = 0.15f
            activeGroup.translationX = shift
            activeGroup.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
    }

    private fun submitLoginFlow() {
        if (!loginSubmitBtn.isEnabled) return
        val isFa = settings.language == "fa"
        loginErrorText.visibility = View.GONE
        loginSubmitBtn.isEnabled = false
        loginSubmitBtn.alpha = 0.85f
        loginUserInput.isEnabled = false
        loginPassInput.isEnabled = false
        if (::loginSubUrlInput.isInitialized) loginSubUrlInput.isEnabled = false

        loginSubmitBtn.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80L).withEndAction {
            loginSubmitBtn.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
        }.start()

        uiScope.launch {
            try {
                if (loginMode == "signin") {
                    val u = loginUserInput.text?.toString()?.trim().orEmpty()
                    val p = loginPassInput.text?.toString().orEmpty()
                    if (u.isBlank() || p.isBlank()) {
                        throw IllegalStateException(
                            if (isFa) "نام کاربری و رمز عبور را وارد کنید"
                            else "Enter username and password"
                        )
                    }
                    loginSubmitBtn.text = if (isFa) "⏳ در حال ورود و دریافت سرورها..." else "⏳ Signing in..."
                    val res = BackendApi.login(u, p, settings.deviceId)
                    onLoginCompleted(res)
                } else if (signUpStep == 1) {
                    val u = loginUserInput.text?.toString()?.trim().orEmpty()
                    val p = loginPassInput.text?.toString().orEmpty()
                    if (u.length < 3) {
                        throw IllegalStateException(
                            if (isFa) "نام کاربری باید حداقل ۳ کاراکتر باشد"
                            else "Username must be at least 3 characters"
                        )
                    }
                    if (p.length < 4) {
                        throw IllegalStateException(
                            if (isFa) "رمز عبور باید حداقل ۴ کاراکتر باشد"
                            else "Password must be at least 4 characters"
                        )
                    }
                    loginSubmitBtn.text = if (isFa) "⏳ بررسی نام کاربری..." else "⏳ Checking username..."
                    BackendApi.checkUsernameAvailable(u)
                    setLoginModeUi("signup", 2)
                    loginSubUrlInput.requestFocus()
                } else {
                    val u = loginUserInput.text?.toString()?.trim().orEmpty()
                    val p = loginPassInput.text?.toString().orEmpty()
                    val url = loginSubUrlInput.text?.toString()?.trim().orEmpty()
                    if (url.isBlank()) {
                        throw IllegalStateException(
                            if (isFa) "لطفاً لینک اشتراک (ساب) خود را وارد کنید"
                            else "Please enter your subscription URL"
                        )
                    }
                    loginSubmitBtn.text = if (isFa) "⏳ ثبت و رمزگشایی سرورها..." else "⏳ Registering..."
                    val res = BackendApi.completeSub(url, "register", u, p, settings.deviceId)
                    onLoginCompleted(res)
                }
            } catch (e: Exception) {
                val errMsg = e.message ?: "Login error"
                loginErrorText.text = errMsg
                loginErrorText.visibility = View.VISIBLE
                loginErrorText.translationX = -dpF(8f)
                loginErrorText.animate().translationX(0f).setDuration(240L).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
                toast(errMsg)
            } finally {
                loginSubmitBtn.isEnabled = true
                loginSubmitBtn.alpha = 1f
                loginUserInput.isEnabled = true
                loginPassInput.isEnabled = true
                if (::loginSubUrlInput.isInitialized) loginSubUrlInput.isEnabled = true
                loginSubmitBtn.text = when {
                    loginMode == "signin" -> T("BtnLogin")
                    signUpStep == 1 -> T("BtnNextStep")
                    else -> T("BtnCompleteSignUp")
                }
            }
        }
    }

    private fun onLoginCompleted(res: SyncPayloadResult) {
        applySyncResult(res)
        resolveMissingMobileCitiesAsync()
        loginPassInput.setText("")
        switchScreen("Home")

        homeContainer.alpha = 0.25f
        homeContainer.scaleX = 0.955f
        homeContainer.scaleY = 0.955f
        homeContainer.translationY = dpF(12f)
        homeContainer.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(285L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()

        loginOverlay.animate()
            .alpha(0f)
            .scaleX(1.045f)
            .scaleY(1.045f)
            .setDuration(250L)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .withEndAction {
                loginOverlay.visibility = View.GONE
                resetPageTransforms(loginOverlay)
                if (!settings.spotlightTourDone) {
                    showTutorialStep(1)
                }
            }
            .start()

        uiScope.launch {
            refreshIspHealthForProvider()
            refreshInternetStatusAsync(showLoading = false)
            val untested = allProfiles.filter { it.latencyMs == -1 }
            if (untested.isNotEmpty()) {
                NetworkTester.pingAll(untested, settings) { serverAdapter.notifyDataSetChanged(); updateActiveHeroCard() }
                reportAnonymousIspProbes(untested)
            }
        }
    }

    private suspend fun syncAccountSilent(notifyUser: Boolean, forceFresh: Boolean = true) {
        try {
            val res = BackendApi.syncSession(vault.sessionToken, settings.deviceId, forceFresh = forceFresh)
            applySyncResult(res)
            if (!isAccountMetadataExhausted(vault.account).first) {
                serverReportedQuotaExhausted = false
                exhaustedDialogDismissedOnce = false
                activeServiceExhaustedDialog?.dismiss()
                activeServiceExhaustedDialog = null
            }
            if (notifyUser) toast(if (settings.language == "fa") "اشتراک همگام‌سازی شد" else "Account synced")
        } catch (_: SessionRevokedException) {
            performLogout()
        } catch (e: Exception) {
            if (notifyUser) {
                toast(e.message.orEmpty())
            }
        }
    }

    private suspend fun refreshExternalSubsSilent(notifyUser: Boolean = false) {
        if (vault.externalSubs.isEmpty()) return
        var anyUpdated = false
        for (s in vault.externalSubs.toList()) {
            try {
                val prevForSub = vault.externalProfiles.filter { it.subscriptionId == s.id }
                val reserved = HashSet<String>().apply {
                    vault.accountProfiles.forEach { if (it.id.isNotBlank()) add(it.id) }
                    vault.externalProfiles.filter { it.subscriptionId != s.id }.forEach { if (it.id.isNotBlank()) add(it.id) }
                }
                val fetched = SubscriptionFetcher.fetch(s)
                ServerProfile.mergePreservingLocalState(prevForSub, fetched, reserved)
                vault.externalProfiles.removeAll { it.subscriptionId == s.id }
                vault.externalProfiles.addAll(fetched)
                anyUpdated = true
            } catch (_: Exception) {}
        }
        if (anyUpdated) {
            storage.saveVault(vault)
            rebuildCombinedProfiles()
            if (::subsAdapter.isInitialized) subsAdapter.notifyDataSetChanged()
            updateActiveHeroCard()
            updateConnectedHeroCard()
            refreshVisibleServers()
            if (notifyUser) {
                toast(if (settings.language == "fa") "تمامی ساب‌ها بروزرسانی شدند" else "Subscriptions updated")
            }
        }
    }

    private suspend fun refreshAllLinksOnAppOpen(forceImmediate: Boolean = false) {
        if (isOpenSyncBusy) return
        val now = System.currentTimeMillis()
        if (!forceImmediate && now - lastOpenSyncAtMs < 3000L) return
        if (vault.sessionToken.isBlank() && vault.externalSubs.isEmpty()) return

        isOpenSyncBusy = true
        lastOpenSyncAtMs = now
        try {
            if (vault.sessionToken.isNotBlank()) {
                syncAccountSilent(notifyUser = false, forceFresh = true)
                com.seyyedvpn.client.service.SeyyedPushManager.tryFetchAndUploadFcmToken(this, vault.sessionToken)
                uiScope.launch {
                    com.seyyedvpn.client.service.SeyyedPushManager.syncPendingNotifications(
                        this@MainActivity, vault.sessionToken, vault.account, settings.language == "fa"
                    )
                }
            }
            if (vault.externalSubs.isNotEmpty()) {
                refreshExternalSubsSilent(notifyUser = false)
            }
            VpnStateBus.appendLog("[SYNC] Subscription links updated automatically.")

            if (latestSnapshot.state == TunnelState.DISCONNECTED && !isBatchSpeedRunning) {
                val untested = allProfiles.filter { it.latencyMs == -1 }
                if (untested.isNotEmpty()) {
                    uiScope.launch {
                        NetworkTester.pingAll(untested, settings) {
                            if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
                            updateActiveHeroCard()
                        }
                        reportAnonymousIspProbes(untested)
                    }
                }
            }
        } finally {
            isOpenSyncBusy = false
        }
    }

    private var lastServersRev: Long = 0L

    private fun applySyncResult(res: SyncPayloadResult) {
        if (res.sessionToken.isNotBlank()) vault.sessionToken = res.sessionToken
        vault.account = res.account
        if (res.serversRev > 0L) lastServersRev = res.serversRev
        val reserved = HashSet<String>().apply {
            vault.externalProfiles.forEach { if (it.id.isNotBlank()) add(it.id) }
        }
        ServerProfile.mergePreservingLocalState(vault.accountProfiles, res.lockedProfiles, reserved)
        vault.boundDeviceId = settings.deviceId
        vault.accountProfiles = res.lockedProfiles.toMutableList()
        storage.saveSettings(settings)
        storage.saveVault(vault)

        rebuildCombinedProfiles()
        uiScope.launch { refreshIspHealthForProvider() }
        refreshInternetStatusAsync(showLoading = false)
        updateAccountPillUi()
        updateActiveHeroCard()
        updateConnectedHeroCard()
        refreshVisibleServers()
        showAnnouncementIfNew(res.announcements)
    }

    private fun performLogout(notifyServerLogout: Boolean = false) {
        speedTestJob?.cancel()
        aiScanJob?.cancel()
        isTutorialOpen = false
        if (::tutorialOverlay.isInitialized) tutorialOverlay.visibility = View.GONE
        val prevToken = vault.sessionToken
        val prevDevId = vault.boundDeviceId.ifBlank { settings.deviceId }
        stopVpnService()
        if (notifyServerLogout && prevToken.isNotBlank()) {
            uiScope.launch {
                BackendApi.logoutSession(prevToken, prevDevId)
            }
        }
        vault.sessionToken = ""
        vault.boundDeviceId = ""
        vault.account = null
        vault.accountProfiles.clear()
        storage.saveVault(vault)
        cachedCloudUsage = null
        cachedSubUsersOverview = null
        ispHealthByServerKey.clear()
        ispHealthProviderId = ""
        activeSubUserEditorDialog?.dismiss()
        activeSubUserEditorDialog = null
        closeSideNavigationDrawer(animated = false)
        rebuildCombinedProfiles()
        refreshVisibleServers()
        switchScreen("Home")
        setLoginModeUi("signin", 1)
        resetPageTransforms(loginOverlay)
        loginOverlay.alpha = 0f
        loginOverlay.scaleX = 0.96f
        loginOverlay.scaleY = 0.96f
        loginOverlay.visibility = View.VISIBLE
        loginOverlay.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(235L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    private fun rebuildCombinedProfiles() {
        val prevSel = selectedProfile
        allProfiles.clear()
        allProfiles.addAll(vault.accountProfiles)
        allProfiles.addAll(vault.externalProfiles)
        ServerProfile.ensureUniqueIds(allProfiles)
        CountryDetector.applyCleanCountryNames(allProfiles, settings.language)
        applyIspHealthBadgesToProfiles()

        selectedProfile = if (prevSel != null) {
            ServerProfile.findMatching(allProfiles, prevSel)
                ?: allProfiles.firstOrNull { it.id == settings.selectedServerId }
                ?: allProfiles.firstOrNull()
        } else {
            allProfiles.firstOrNull { it.id == settings.selectedServerId } ?: allProfiles.firstOrNull()
        }
    }

    private fun updateAccountPillUi() {
        if (!::accountPillUserText.isInitialized) return
        val acc = vault.account
        val isFa = settings.language == "fa"
        if (acc == null) {
            if (settings.enforceAdBlock || settings.enforceFamilySafe) {
                settings.enforceAdBlock = false
                settings.enforceFamilySafe = false
                storage.saveSettings(settings)
            }
            accountPillUserText.text = "—"
            accountPillExpText.text = T("UnlimitedLong")
            homeQuotaText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("0.00 GB / ∞")
            homeQuotaPctText.text = ""
            homeQuotaPctValue = 0
            return
        }
        if (settings.enforceAdBlock != acc.adblockEnabled || settings.enforceFamilySafe != acc.familySafeEnabled) {
            settings.enforceAdBlock = acc.adblockEnabled
            settings.enforceFamilySafe = acc.familySafeEnabled
            storage.saveSettings(settings)
        }
        accountPillUserText.text = acc.appUsername.ifBlank { acc.pgUsername }
        if (::homeAvatarText.isInitialized) {
            homeAvatarText.text = (acc.appUsername.ifBlank { acc.pgUsername }.firstOrNull()?.uppercaseChar() ?: 'S').toString()
        }

        if (acc.totalBytes > 0L) {
            val pct = ((acc.usedBytes.toDouble() / acc.totalBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)
            homeQuotaText.text = "\u200E${SubscriptionItem.formatBytes(acc.usedBytes)} / ${SubscriptionItem.formatBytes(acc.totalBytes)}\u200E"
            homeQuotaPctText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("$pct%")
            homeQuotaPctValue = pct
            homeQuotaColorHex = when {
                pct >= 90 -> "#FF5C5C"
                pct >= 75 -> "#FF9E2C"
                else -> "#4CD08A"
            }
        } else {
            homeQuotaText.text = if (isFa) {
                "\u200E${SubscriptionItem.formatBytes(acc.usedBytes)}\u200E / نامحدود"
            } else {
                "${SubscriptionItem.formatBytes(acc.usedBytes)} / Unlimited"
            }
            homeQuotaPctText.text = "∞"
            homeQuotaPctValue = 16
            homeQuotaColorHex = "#4CD08A"
        }

        val trackParent = homeQuotaFillView.parent as? View
        if (trackParent != null && trackParent.width > 0) {
            val w = (trackParent.width * (homeQuotaPctValue / 100f)).toInt().coerceAtLeast(dp(4f))
            homeQuotaFillView.background = makeRoundedBox(homeQuotaColorHex, homeQuotaColorHex, 3f)
            homeQuotaFillView.layoutParams = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
        } else {
            homeQuotaFillView.post {
                val tp = homeQuotaFillView.parent as? View ?: return@post
                if (tp.width > 0) {
                    val w = (tp.width * (homeQuotaPctValue / 100f)).toInt().coerceAtLeast(dp(4f))
                    homeQuotaFillView.background = makeRoundedBox(homeQuotaColorHex, homeQuotaColorHex, 3f)
                    homeQuotaFillView.layoutParams = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
                }
            }
        }

        if (acc.expireUnix > 0L) {
            val diff = (acc.expireUnix * 1000L) - System.currentTimeMillis()
            if (diff <= 0L) {
                accountPillExpText.text = T("ExpiredLong")
                accountPillExpText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#FF5C5C"))
                accountExpPillBox.background = makeRoundedBox("#24FF5C5C", "#66FF5C5C", 9f)
                homeAccDot.background = makeCircle("#FF5C5C")
            } else {
                val days = ((diff / (1000L * 3600L * 24L)) + 1L).toInt()
                accountPillExpText.text = "${com.seyyedvpn.client.model.UiDigitLocalizer.digits(days.toString())} ${T("DaysLeftLong")}"
                val low = days <= 5
                val fg = if (low) "#FF9E2C" else "#4CD08A"
                accountPillExpText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(fg))
                accountExpPillBox.background = makeRoundedBox(if (low) "#24FF9E2C" else "#1E4CD08A", if (low) "#66FF9E2C" else "#554CD08A", 9f)
                homeAccDot.background = makeCircle(fg)
            }
        } else {
            accountPillExpText.text = T("UnlimitedLong")
            accountPillExpText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#4CD08A"))
            accountExpPillBox.background = makeRoundedBox("#1E4CD08A", "#554CD08A", 9f)
            homeAccDot.background = makeCircle("#4CD08A")
        }
        com.seyyedvpn.client.service.SeyyedVpnWidgetProvider.refreshAll(this)
    }

    // ==================== 7-STEP INTERACTIVE SPOTLIGHT COACH-MARK POP-UP TOUR & UPDATER ====================

    private data class SpotlightStepMeta(
        val accentHex: String,
        val badgeBgHex: String,
        val icon: String,
        val titleFa: String,
        val bodyFa: String,
        val titleEn: String,
        val bodyEn: String
    )

    private fun buildTutorialOverlay(): FrameLayout {
        val isFa = settings.language == "fa"
        val overlay = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or2, ob ->
                if (isTutorialOpen && (r - l != or2 - ol || b - t != ob - ot)) {
                    post { positionTutorialSpotlight() }
                }
            }
        }

        tutorialBackdropView = SpotlightBackdropView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        overlay.addView(tutorialBackdropView)

        tutorialPopupCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(17f), dp(15f), dp(17f), dp(15f))
            elevation = dpF(14f)
            isClickable = true
        }

        // Top Row: Step Badge Pill + Skip Button
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(11f) }
        }
        tutorialStepBadge = makeLabel("گام ۱ از ۷", 10.8f, "#A78BFA", bold = true).apply {
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
        }
        val topSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        tutorialSkipBtn = makeChip(if (isFa) "رد کردن ✕" else "Skip ✕", bgInput, borderCol, txtSecondary).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
            setPadding(dp(10f), dp(4.5f), dp(10f), dp(4.5f))
            setOnClickListener { finishSpotlightTour() }
        }
        topRow.addView(tutorialStepBadge)
        topRow.addView(topSpacer)
        topRow.addView(tutorialSkipBtn)
        tutorialPopupCard.addView(topRow)

        // Icon Badge + Title Row
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(9f) }
        }
        tutorialIconBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(40f)).apply {
                marginEnd = dp(11f)
            }
        }
        tutorialIconText = makeLabel("👤", 18f, "#A78BFA", bold = true).apply {
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        }
        tutorialIconBox.addView(tutorialIconText)
        tutorialTitleText = makeLabel("", 14.2f, txtPrimary, bold = true).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleRow.addView(tutorialIconBox)
        titleRow.addView(tutorialTitleText)
        tutorialPopupCard.addView(titleRow)

        // Body Description
        tutorialBodyText = makeLabel("", 12.1f, txtSecondary, bold = false).apply {
            gravity = Gravity.START
            setLineSpacing(dpF(3.5f), 1.05f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14f) }
        }
        tutorialPopupCard.addView(tutorialBodyText)

        // Footer Row: Dynamic Progress Dots + Prev / Next Buttons
        val footerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        tutorialDotsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tutorialPrevBtn = makeChip(if (isFa) "قبلی" else "Prev", bgInput, borderCol, txtSecondary).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f)
            setPadding(dp(11f), dp(7f), dp(11f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(7f) }
            setOnClickListener {
                if (activeTutorialStep > 1) showTutorialStep(activeTutorialStep - 1)
            }
        }
        tutorialNextBtn = TextView(this).apply {
            text = if (isFa) "بعدی ←" else "Next →"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            background = makeAccentGradient(11f)
            setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
            setOnClickListener {
                if (activeTutorialStep < 7) showTutorialStep(activeTutorialStep + 1)
                else finishSpotlightTour()
            }
        }
        footerRow.addView(tutorialDotsRow)
        footerRow.addView(tutorialPrevBtn)
        footerRow.addView(tutorialNextBtn)
        tutorialPopupCard.addView(footerRow)

        overlay.addView(
            tutorialPopupCard,
            FrameLayout.LayoutParams(dp(340f), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.LEFT)
        )

        tutorialPointerView = SpotlightPointerView(this).apply {
            elevation = dpF(14f)
            translationZ = dpF(1f)
            layoutParams = FrameLayout.LayoutParams(dp(20f), dp(12f), Gravity.TOP or Gravity.LEFT)
        }
        overlay.addView(tutorialPointerView)

        return overlay
    }

    private fun toPersianDigits(num: Int): String {
        val map = charArrayOf('۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹')
        return num.toString().map { ch -> if (ch in '0'..'9') map[ch - '0'] else ch }.joinToString("")
    }

    private fun showTutorialStep(step: Int) {
        if (!::tutorialOverlay.isInitialized) return
        val total = 7
        activeTutorialStep = step.coerceIn(1, total)
        isTutorialOpen = true
        val isFa = settings.language == "fa"

        if (activeTutorialStep == 6) {
            switchScreen("Servers")
        } else {
            switchScreen("Home")
        }

        val meta = when (activeTutorialStep) {
            1 -> SpotlightStepMeta(
                "#A78BFA", "#267C5CFC", "👤",
                "وضعیت اشتراک و همگام‌سازی",
                "در این کارت نام کاربری، روزهای باقی‌مانده و حجم مصرف‌شده نمایش داده می‌شود. هر زمان سرور جدیدی اضافه شد، با زدن دکمه ↻ اشتراک و سرورهای خود را آنی بروزرسانی کنید.",
                "Account Quota & Instant Sync",
                "View your username, remaining days, and used traffic at a glance. Tap the ↻ button anytime to sync fresh servers and subscription updates instantly."
            )
            2 -> SpotlightStepMeta(
                "#34D399", "#2410B981", "⚡",
                "دکمه پاور اتصال یک‌کلیده",
                "با یک لمس روی دکمه پاور، تونل رمزنگاری‌شده به کشور انتخابی متصل می‌شود. رنگ حلقه وضعیت اتصال را نشان می‌دهد (نقره‌ای: قطع، بنفش چرخان: در حال اتصال، سبز زمردی: متصل).",
                "One-Tap Smart Power Ring",
                "Tap the central power ring to connect or disconnect your encrypted tunnel. The ring glows silver when idle, spins violet while connecting, and shines emerald when secure."
            )
            3 -> SpotlightStepMeta(
                "#34D399", "#2410B981", "⚡",
                "اتصال هوشمند (انتخاب خودکار بهترین سرور)",
                "با روشن کردن «اتصال هوشمند»، برنامه به‌صورت خودکار سریع‌ترین و پایدارترین سرور را برای اینترنت شما انتخاب می‌کند و در صورت افت سرعت یا قطعی، بی‌وقفه به سرور بهتر سوییچ می‌کند.",
                "Smart Connection (Auto Best Server)",
                "Turn on 'Smart Connect' to automatically choose the fastest, most stable server for your network with seamless failover whenever latency spikes or drops."
            )
            4 -> SpotlightStepMeta(
                "#FBBF24", "#26F59E0B", "☁",
                "سپر ضدتحریم Cloudflare WARP",
                "اگر سایتی (مثل ChatGPT، جمینای، اسپاتیفای یا دیسکورد) با آی‌پی سرور مشکل داشت، حالت «هوشمند» را روشن کنید تا سایت‌های حساس با آی‌پی تمیز کلودفلر باز شوند، یا «وارپ کامل» را برای عبور کل ترافیک بزنید.",
                "Cloudflare WARP Anti-Block Chain",
                "If sites like ChatGPT, Gemini, Reddit, or Spotify block datacenter VPN IPs, switch WARP to 'Smart' to route sensitive sites via a clean Cloudflare IP, or 'Full' for all traffic."
            )
            5 -> SpotlightStepMeta(
                "#818CF8", "#266366F1", "📡",
                "انتخاب کشور و تست پینگ زنده",
                "با لمس این نوار، لیست کشورها باز می‌شود. همچنین قبل یا بعد از اتصال، هر زمان روی کپسول بنفش «تست پینگ» بزنید، پینگ واقعی لحظه‌ای تونل دقیقاً مثل v2rayNG تست و بروزرسانی می‌شود.",
                "Country Picker & Live Tunnel Ping",
                "Tap this bar to open the server list. Before or after connecting, tap the purple Ping capsule anytime to measure real live HTTP tunnel latency on demand."
            )
            6 -> SpotlightStepMeta(
                "#2DD4BF", "#2414B8A6", "🚀",
                "مدیریت سریع سرورها و تست پینگ",
                "در نوار بالای لیست سرورها می‌توانید با یک لمس پینگ همه سرورها را بگیرید، لیست را بروزرسانی کنید، بر اساس پینگ یا ضریب مرتب کنید و پروتکل دلخواهتان را فیلتر نمایید.",
                "Quick Server Actions & Fast Ping",
                "Use the neon toolbar at the top of the Servers screen to ping all servers in seconds, refresh your list, sort by latency or multiplier, and filter by protocol."
            )
            else -> SpotlightStepMeta(
                "#C084FC", "#269333EA", "☰",
                "منوی امکانات، ساب دیگران و تنظیمات",
                "از منوی سه خط بالا به بخش «ساب دیگران» (افزودن لینک اشتراک خارجی)، «سرعت‌سنج گرافیکی»، «گزارش اتصال»، «تنظیمات پیشرفته» و اجرای دوباره همین «راهنمای برنامه» دسترسی دارید.",
                "Full Menu, External Subs & Settings",
                "Open the ☰ menu anytime for External Subscriptions, the Speedometer Studio, Connection Logs, Advanced Settings (custom WARP domains, DNS, MTU), and replaying this tutorial."
            )
        }

        val accentInt = com.seyyedvpn.client.ThemeRemap.pc(meta.accentHex)
        val cardBgHex = if (settings.isLightTheme) "#FFFFFF" else "#13182A"
        val cardBgInt = com.seyyedvpn.client.ThemeRemap.pc(cardBgHex)
        val strokePx = dpF(1.5f).toInt().coerceAtLeast(2)

        tutorialBackdropView.accentColor = accentInt
        tutorialBackdropView.dimColor = com.seyyedvpn.client.ThemeRemap.pc(if (settings.isLightTheme) "#BC0B1020" else "#D4030610")

        tutorialPopupCard.layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        tutorialPopupCard.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(20f)
            setColor(cardBgInt)
            setStroke(strokePx, accentInt)
        }

        tutorialPointerView.fillColor = cardBgInt
        tutorialPointerView.strokeColor = accentInt

        val semiAccentBorder = Color.argb(145, Color.red(accentInt), Color.green(accentInt), Color.blue(accentInt))
        tutorialStepBadge.text = if (isFa) {
            "گام ${toPersianDigits(activeTutorialStep)} از ${toPersianDigits(total)}"
        } else {
            "Step $activeTutorialStep of $total"
        }
        tutorialStepBadge.setTextColor(accentInt)
        tutorialStepBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(10f)
            setColor(com.seyyedvpn.client.ThemeRemap.pc(meta.badgeBgHex))
            setStroke(dp(1f), semiAccentBorder)
        }

        tutorialIconBox.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(12f)
            setColor(com.seyyedvpn.client.ThemeRemap.pc(meta.badgeBgHex))
            setStroke(dp(1.2f), semiAccentBorder)
        }
        tutorialIconText.text = meta.icon
        tutorialIconText.setTextColor(accentInt)
        tutorialTitleText.text = if (isFa) meta.titleFa else meta.titleEn
        tutorialBodyText.text = if (isFa) meta.bodyFa else meta.bodyEn

        tutorialSkipBtn.text = if (isFa) "رد کردن ✕" else "Skip ✕"
        tutorialPrevBtn.text = if (isFa) "قبلی" else "Prev"
        tutorialPrevBtn.visibility = if (activeTutorialStep > 1) View.VISIBLE else View.GONE
        tutorialNextBtn.text = if (activeTutorialStep < total) {
            if (isFa) "بعدی ←" else "Next →"
        } else {
            if (isFa) "شروع استفاده ✓" else "Get Started ✓"
        }

        tutorialDotsRow.removeAllViews()
        val inactiveDotCol = com.seyyedvpn.client.ThemeRemap.pc(if (settings.isLightTheme) "#CBD5E1" else "#303956")
        for (i in 1..total) {
            val active = (i == activeTutorialStep)
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpF(3.5f)
                    setColor(if (active) accentInt else inactiveDotCol)
                }
                layoutParams = LinearLayout.LayoutParams(
                    if (active) dp(18f) else dp(6.5f),
                    dp(6.5f)
                ).apply { marginEnd = dp(4.5f) }
            }
            tutorialDotsRow.addView(dot)
        }

        tutorialOverlay.visibility = View.VISIBLE
        tutorialOverlay.post { positionTutorialSpotlight() }
    }

    private fun getBoundsInTutorialOverlay(target: View): RectF {
        if (target.width <= 0 || target.height <= 0) return RectF()
        val ovLoc = IntArray(2)
        val tgLoc = IntArray(2)
        tutorialOverlay.getLocationInWindow(ovLoc)
        target.getLocationInWindow(tgLoc)
        val l = (tgLoc[0] - ovLoc[0]).toFloat()
        val t = (tgLoc[1] - ovLoc[1]).toFloat()
        return RectF(l, t, l + target.width, t + target.height)
    }

    private fun positionTutorialSpotlight() {
        if (!isTutorialOpen || !::tutorialOverlay.isInitialized || tutorialOverlay.visibility != View.VISIBLE) return
        val ow = tutorialOverlay.width
        val oh = tutorialOverlay.height
        if (ow <= 10 || oh <= 10) {
            tutorialOverlay.post { positionTutorialSpotlight() }
            return
        }

        var isCircle = false
        var cornerPx = dpF(18f)
        var pad = dpF(5f)
        val rawBounds: RectF
        val arrowTargetX: Float

        when (activeTutorialStep) {
            1 -> {
                rawBounds = getBoundsInTutorialOverlay(tourAccCard)
                cornerPx = dpF(19f)
                pad = dpF(5f)
                arrowTargetX = rawBounds.centerX()
            }
            2 -> {
                val pwr = getBoundsInTutorialOverlay(powerButtonView)
                if (pwr.isEmpty) {
                    tutorialOverlay.post { positionTutorialSpotlight() }
                    return
                }
                val r = dpF(76f)
                rawBounds = RectF(pwr.centerX() - r, pwr.centerY() - r, pwr.centerX() + r, pwr.centerY() + r)
                isCircle = true
                pad = 0f
                cornerPx = r
                arrowTargetX = rawBounds.centerX()
            }
            3 -> {
                rawBounds = getBoundsInTutorialOverlay(tourQuickRow)
                cornerPx = dpF(15f)
                pad = dpF(5f)
                arrowTargetX = rawBounds.centerX()
            }
            4 -> {
                rawBounds = getBoundsInTutorialOverlay(tourWarpRow)
                cornerPx = dpF(16f)
                pad = dpF(5f)
                arrowTargetX = rawBounds.centerX()
            }
            5 -> {
                rawBounds = getBoundsInTutorialOverlay(tourServerSelector)
                cornerPx = dpF(22f)
                pad = dpF(5f)
                val pingB = getBoundsInTutorialOverlay(homeLivePingPill)
                arrowTargetX = if (!pingB.isEmpty) pingB.centerX() else rawBounds.centerX()
            }
            6 -> {
                val r1 = getBoundsInTutorialOverlay(tourServersActionBar)
                val r2 = getBoundsInTutorialOverlay(tourServersSearchRow)
                if (r1.isEmpty && r2.isEmpty) {
                    tutorialOverlay.post { positionTutorialSpotlight() }
                    return
                }
                val union = RectF()
                if (!r1.isEmpty) union.union(r1)
                if (!r2.isEmpty) union.union(r2)
                // Inset horizontal padding (16dp) of actionBar/searchRow so ring wraps the buttons tightly
                union.left += dpF(16f)
                union.right -= dpF(16f)
                union.bottom -= dpF(4f)
                rawBounds = union
                cornerPx = dpF(16f)
                pad = dpF(6f)
                arrowTargetX = rawBounds.centerX()
            }
            else -> {
                rawBounds = getBoundsInTutorialOverlay(tourMenuBtn)
                cornerPx = dpF(14f)
                pad = dpF(5f)
                arrowTargetX = rawBounds.centerX()
            }
        }

        if (rawBounds.isEmpty || rawBounds.width() <= 0f || rawBounds.height() <= 0f) {
            tutorialOverlay.post { positionTutorialSpotlight() }
            return
        }

        val spotRect = RectF(
            (rawBounds.left - pad).coerceAtLeast(dpF(4f)),
            (rawBounds.top - pad).coerceAtLeast(dpF(4f)),
            (rawBounds.right + pad).coerceAtMost(ow - dpF(4f)),
            (rawBounds.bottom + pad).coerceAtMost(oh - dpF(4f))
        )

        tutorialBackdropView.spotRect.set(spotRect)
        tutorialBackdropView.isCircle = isCircle
        tutorialBackdropView.cornerPx = cornerPx
        tutorialBackdropView.invalidate()

        val cardW = (ow - dp(24f)).coerceAtMost(dp(384f)).coerceAtLeast(dp(260f))
        tutorialPopupCard.measure(
            View.MeasureSpec.makeMeasureSpec(cardW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(oh, View.MeasureSpec.AT_MOST)
        )
        val cardH = tutorialPopupCard.measuredHeight

        val gapPx = dp(12f)
        val spaceBelow = oh - spotRect.bottom.toInt() - dp(14f)
        val spaceAbove = spotRect.top.toInt() - dp(14f)
        val placeBelow = spaceBelow >= cardH + dp(6f) || spaceBelow >= spaceAbove

        val maxLeft = (ow - cardW - dp(12f)).coerceAtLeast(dp(12f))
        val cardLeft = (spotRect.centerX().toInt() - cardW / 2).coerceIn(dp(12f), maxLeft)
        val cardTop = if (placeBelow) {
            (spotRect.bottom.toInt() + gapPx).coerceAtMost((oh - cardH - dp(10f)).coerceAtLeast(dp(10f)))
        } else {
            (spotRect.top.toInt() - cardH - gapPx).coerceAtLeast(dp(10f))
        }

        tutorialPopupCard.layoutParams = FrameLayout.LayoutParams(
            cardW,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.LEFT
        ).apply {
            leftMargin = cardLeft
            topMargin = cardTop
        }

        val ptrW = dp(20f)
        val ptrH = dp(12f)
        val ptrLeft = (arrowTargetX.toInt() - ptrW / 2).coerceIn(
            cardLeft + dp(20f),
            (cardLeft + cardW - dp(20f) - ptrW).coerceAtLeast(cardLeft + dp(20f))
        )
        val ptrTop = if (placeBelow) {
            cardTop - ptrH + dp(2f)
        } else {
            cardTop + cardH - dp(2f)
        }

        tutorialPointerView.pointingUp = placeBelow
        tutorialPointerView.layoutParams = FrameLayout.LayoutParams(
            ptrW,
            ptrH,
            Gravity.TOP or Gravity.LEFT
        ).apply {
            leftMargin = ptrLeft
            topMargin = ptrTop
        }
        tutorialPointerView.invalidate()
    }

    private fun finishSpotlightTour() {
        isTutorialOpen = false
        settings.tutorialDone = true
        settings.spotlightTourDone = true
        storage.saveSettings(settings)
        if (::tutorialOverlay.isInitialized) {
            tutorialOverlay.visibility = View.GONE
        }
        if (currentScreen != "Home") {
            switchScreen("Home")
        }
    }

    private inner class SpotlightBackdropView(context: android.content.Context) : View(context) {
        val spotRect = RectF()
        var isCircle = false
        var cornerPx = dpF(18f)
        var accentColor = com.seyyedvpn.client.ThemeRemap.pc("#A78BFA")
        var dimColor = com.seyyedvpn.client.ThemeRemap.pc("#D4030610")

        private val fullPath = Path()
        private val spotPath = Path()
        private val haloRect = RectF()

        private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpF(8.5f)
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpF(2.2f)
        }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpF(1.5f)
            pathEffect = DashPathEffect(floatArrayOf(dpF(5.5f), dpF(3.6f)), 0f)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            dimPaint.color = dimColor
            if (spotRect.isEmpty) {
                canvas.drawRect(0f, 0f, w, h, dimPaint)
                return
            }

            fullPath.reset()
            fullPath.addRect(0f, 0f, w, h, Path.Direction.CW)
            spotPath.reset()
            if (isCircle) {
                spotPath.addCircle(spotRect.centerX(), spotRect.centerY(), spotRect.width() / 2f, Path.Direction.CW)
            } else {
                spotPath.addRoundRect(spotRect, cornerPx, cornerPx, Path.Direction.CW)
            }
            fullPath.op(spotPath, Path.Op.DIFFERENCE)
            canvas.drawPath(fullPath, dimPaint)

            glowPaint.color = Color.argb(48, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            ringPaint.color = accentColor
            haloPaint.color = Color.argb(185, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))

            val haloPad = dpF(5.5f)
            haloRect.set(
                spotRect.left - haloPad,
                spotRect.top - haloPad,
                spotRect.right + haloPad,
                spotRect.bottom + haloPad
            )

            if (isCircle) {
                val r = spotRect.width() / 2f
                canvas.drawCircle(spotRect.centerX(), spotRect.centerY(), r, glowPaint)
                canvas.drawCircle(spotRect.centerX(), spotRect.centerY(), r, ringPaint)
                canvas.drawCircle(haloRect.centerX(), haloRect.centerY(), haloRect.width() / 2f, haloPaint)
            } else {
                canvas.drawRoundRect(spotRect, cornerPx, cornerPx, glowPaint)
                canvas.drawRoundRect(spotRect, cornerPx, cornerPx, ringPaint)
                val hr = cornerPx + haloPad
                canvas.drawRoundRect(haloRect, hr, hr, haloPaint)
            }
        }
    }

    private inner class SpotlightPointerView(context: android.content.Context) : View(context) {
        var pointingUp = true
        var fillColor = com.seyyedvpn.client.ThemeRemap.pc("#13182A")
        var strokeColor = com.seyyedvpn.client.ThemeRemap.pc("#A78BFA")

        private val fillPath = Path()
        private val strokePath = Path()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpF(1.5f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            fillPaint.color = fillColor
            strokePaint.color = strokeColor

            val seam = dpF(2.2f)
            val inset = dpF(0.8f)

            fillPath.reset()
            strokePath.reset()
            if (pointingUp) {
                fillPath.moveTo(0f, h)
                fillPath.lineTo(0f, h - seam)
                fillPath.lineTo(w / 2f, inset)
                fillPath.lineTo(w, h - seam)
                fillPath.lineTo(w, h)
                fillPath.close()

                strokePath.moveTo(inset, h - seam)
                strokePath.lineTo(w / 2f, inset)
                strokePath.lineTo(w - inset, h - seam)
            } else {
                fillPath.moveTo(0f, 0f)
                fillPath.lineTo(w, 0f)
                fillPath.lineTo(w, seam)
                fillPath.lineTo(w / 2f, h - inset)
                fillPath.lineTo(0f, seam)
                fillPath.close()

                strokePath.moveTo(inset, seam)
                strokePath.lineTo(w / 2f, h - inset)
                strokePath.lineTo(w - inset, seam)
            }

            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(strokePath, strokePaint)
        }
    }

    private fun isValidDownloadedApk(apkFile: File): Boolean {
        if (!apkFile.exists() || apkFile.length() < 500_000L) return false
        return try {
            @Suppress("DEPRECATION")
            val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
            archiveInfo != null && archiveInfo.packageName == packageName
        } catch (_: Exception) {
            false
        }
    }

    private fun purgeStaleUpdateFiles(keepFile: File? = null) {
        val dirs = listOfNotNull(
            File(cacheDir, "updates"),
            externalCacheDir?.let { File(it, "updates") }
        )
        for (dir in dirs) {
            try {
                dir.listFiles()?.forEach { f ->
                    if (keepFile == null || f.absolutePath != keepFile.absolutePath) {
                        f.delete()
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun installDownloadedApkOrRequestPerm(apkFile: File) {
        if (!isValidDownloadedApk(apkFile)) {
            try { apkFile.delete() } catch (_: Exception) {}
            toast(
                if (settings.language == "fa") "فایل آپدیت ناقص است؛ لطفاً دوباره دانلود کنید"
                else "Downloaded APK is incomplete; please download again"
            )
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            pendingInstallApkFile = apkFile
            toast(
                if (settings.language == "fa") "برای نصب آپدیت، مجوز «نصب برنامه‌های ناشناس» را برای Seyyed فعال کنید"
                else "Please allow installing updates from Seyyed"
            )
            try {
                val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(permIntent)
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                } catch (e2: Exception) {
                    toast("Error: ${e2.message}")
                }
            }
            return
        }
        launchApkPackageInstaller(apkFile)
    }

    private fun launchApkPackageInstaller(apkFile: File) {
        if (vault.sessionToken.isNotBlank()) {
            vault.boundDeviceId = settings.deviceId
        }
        storage.saveSettings(settings)
        storage.saveVault(vault)

        // Primary universal installer across Xiaomi MIUI/HyperOS, Samsung OneUI, Pixel, ColorOS, Vivo, Huawei:
        // Uses FileProvider + ACTION_VIEW with explicit URI grants so the OEM's privileged system PackageInstaller
        // runs the session (avoiding MIUI/HyperOS blocking third-party PackageInstaller.Session.commit with Permission Denied).
        if (com.seyyedvpn.client.service.ApkInstallerHelper.launchSystemApkInstaller(this, apkFile)) {
            return
        }

        // Secondary fallback only for headless/custom ROMs without an ACTION_VIEW package installer Activity
        uiScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val installer = packageManager.packageInstaller
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                        setAppPackageName(packageName)
                        setSize(apkFile.length())
                    }
                    val sessionId = installer.createSession(params)
                    installer.openSession(sessionId).use { session ->
                        apkFile.inputStream().use { input ->
                            session.openWrite("seyyedvpn_update.apk", 0L, apkFile.length()).use { out ->
                                input.copyTo(out, 65536)
                                session.fsync(out)
                            }
                        }
                        val cbIntent = Intent(this@MainActivity, com.seyyedvpn.client.service.UpdateInstallReceiver::class.java).apply {
                            setPackage(packageName)
                            putExtra(com.seyyedvpn.client.service.UpdateInstallReceiver.EXTRA_APK_PATH, apkFile.absolutePath)
                        }
                        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                        val pending = PendingIntent.getBroadcast(this@MainActivity, sessionId, cbIntent, piFlags)
                        session.commit(pending.intentSender)
                    }
                }
            } catch (e: Exception) {
                toast(
                    if (settings.language == "fa") "خطا در اجرای نصب‌کننده: ${e.message}"
                    else "Installer error: ${e.message}"
                )
            }
        }
    }

    private fun showUpdateModal(upd: UpdateCheckInfo) {
        val isFa = settings.language == "fa"
        val outer = FrameLayout(this).apply {
            setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(bgCard, "#7C5CFC", 22f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        card.addView(makeLabel(T("UpdateTitle"), 15.5f, "#A78BFA", bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            }
        })

        val verChipLabel = com.seyyedvpn.client.model.UiDigitLocalizer.digits("v${upd.versionName} (${upd.versionCode})")
        val verChip = makeLabel(verChipLabel, 12f, "#C4B5FD", bold = true).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox("#1E6366F1", "#4D818CF8", 9f)
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        card.addView(verChip)

        val notes = if (isFa && upd.changelogFa.isNotBlank()) upd.changelogFa else upd.changelogEn.ifBlank { upd.changelogFa }
        card.addView(makeLabel(com.seyyedvpn.client.model.UiDigitLocalizer.digits(notes), 12.2f, txtSecondary).apply {
            setLineSpacing(dpF(3.5f), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(11f)
            }
        })

        if (upd.isForce) {
            card.addView(makeLabel(T("ForceUpdate"), 11.4f, "#FCA5A5", bold = true).apply {
                background = makeRoundedBox("#1FEF4444", "#44EF4444", 10f)
                setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(11f)
                }
            })
        }

        val smartHintView = makeLabel(
            if (isFa) "⚡ در حال بررسی پینگ و سرعت دانلود از سایت و گیت‌هاب..."
            else "⚡ Probing Site & GitHub download latency...",
            11.0f,
            "#93C5FD",
            bold = true
        ).apply {
            background = makeRoundedBox("#141E33", "#26334D", 11f)
            setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
            setLineSpacing(dpF(2.5f), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        card.addView(smartHintView)

        val dualRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(11f)
            }
        }

        val siteBtnTitle = makeLabel(
            if (isFa) "🌐 دانلود از سایت" else "🌐 Download (Site)",
            12.3f,
            "#FFFFFF",
            bold = true
        ).apply { gravity = Gravity.CENTER }

        val siteBtnMeta = makeLabel(
            if (isFa) "سرور مستقیم • بررسی..." else "Direct Server • Probing...",
            10.2f,
            "#6EE7B7",
            bold = true
        ).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(3f)
            }
        }

        val btnSiteCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = makeRoundedBox("#17243D", "#10B981", 14f)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(5f)
            }
            addView(siteBtnTitle)
            addView(siteBtnMeta)
        }

        val ghBtnTitle = makeLabel(
            if (isFa) "🐙 دانلود از گیت‌هاب" else "🐙 Download (GitHub)",
            12.3f,
            "#FFFFFF",
            bold = true
        ).apply { gravity = Gravity.CENTER }

        val ghBtnMeta = makeLabel(
            if (isFa) "GitHub CDN • بررسی..." else "GitHub CDN • Probing...",
            10.2f,
            "#C4B5FD",
            bold = true
        ).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(3f)
            }
        }

        val btnGithubCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = makeRoundedBox("#17223B", "#6366F1", 14f)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(5f)
            }
            addView(ghBtnTitle)
            addView(ghBtnMeta)
        }

        dualRow.addView(btnSiteCard)
        dualRow.addView(btnGithubCard)
        card.addView(dualRow)

        val dlStatusText = makeLabel("", 11.2f, "#6EE7B7", bold = true).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            }
        }
        card.addView(dlStatusText)

        val progressTrack = FrameLayout(this).apply {
            background = makeRoundedBox(bgInput, borderCol, 6f)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10f)).apply {
                bottomMargin = dp(12f)
            }
        }
        val progressFill = View(this).apply {
            background = makeAccentGradient(6f)
            layoutParams = FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT)
        }
        progressTrack.layoutDirection = View.LAYOUT_DIRECTION_LTR
        progressTrack.addView(progressFill)
        card.addView(progressTrack)

        val btnInstallReady = TextView(this).apply {
            text = if (isFa) "✓ نصب آپدیت دانلودشده" else "✓ Install Downloaded Update"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            background = makeAccentGradient(13f)
            setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        card.addView(btnInstallReady)

        val btnLater = TextView(this).apply {
            text = T("UpdateLater")
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            gravity = Gravity.CENTER
            background = makeRoundedBox(bgInput, borderCol, 13f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            visibility = if (upd.isForce) View.GONE else View.VISIBLE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        card.addView(btnLater)

        val supportsArm64 = Build.SUPPORTED_ABIS.any { it.equals("arm64-v8a", ignoreCase = true) }
        val siteApkUrl = upd.resolveSiteUrl()
        val githubApkUrl = upd.resolveGithubUrl(supportsArm64)

        val browserLinksRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6f)
            }
        }
        val btnBrowserSite = TextView(this).apply {
            text = if (isFa) "مرورگر (سایت)" else "Browser (Site)"
            typeface = AppFonts.regular(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
            setPadding(dp(8f), dp(6f), dp(8f), dp(2f))
        }
        val sepDot = makeLabel("•", 10.8f, "#64748B").apply {
            setPadding(dp(4f), dp(6f), dp(4f), dp(2f))
        }
        val btnBrowserGh = TextView(this).apply {
            text = if (isFa) "مرورگر (گیت‌هاب)" else "Browser (GitHub)"
            typeface = AppFonts.regular(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
            setPadding(dp(8f), dp(6f), dp(8f), dp(2f))
        }
        browserLinksRow.addView(btnBrowserSite)
        browserLinksRow.addView(sepDot)
        browserLinksRow.addView(btnBrowserGh)
        card.addView(browserLinksRow)

        outer.addView(card)

        @Suppress("DEPRECATION")
        val dialog = AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setView(outer)
            .setCancelable(!upd.isForce)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        var downloadedReadyFile: File? = null

        fun highlightSourceCard(preferGithub: Boolean?) {
            when (preferGithub) {
                true -> {
                    btnGithubCard.background = makeRoundedBox("#182E2A", "#22C55E", 14f)
                    btnSiteCard.background = makeRoundedBox("#151F34", "#334155", 14f)
                }
                false -> {
                    btnSiteCard.background = makeRoundedBox("#162E2B", "#22C55E", 14f)
                    btnGithubCard.background = makeRoundedBox("#151F34", "#334155", 14f)
                }
                null -> {
                    btnSiteCard.background = makeRoundedBox("#17243D", "#10B981", 14f)
                    btnGithubCard.background = makeRoundedBox("#17223B", "#6366F1", 14f)
                }
            }
        }

        fun setSourceCardsEnabled(enabled: Boolean) {
            btnSiteCard.isEnabled = enabled
            btnGithubCard.isEnabled = enabled
            btnSiteCard.alpha = if (enabled) 1f else 0.52f
            btnGithubCard.alpha = if (enabled) 1f else 0.52f
        }

        val probeJob = uiScope.launch {
            val vpnOn = latestSnapshot.state == TunnelState.CONNECTED
            val siteDeferred = async {
                BackendApi.probeUpdateSourceLatencyMs(siteApkUrl, isGithubSource = false, vpnTunnelConnected = vpnOn)
            }
            val ghDeferred = async {
                BackendApi.probeUpdateSourceLatencyMs(githubApkUrl, isGithubSource = true, vpnTunnelConnected = vpnOn)
            }
            val siteMs = siteDeferred.await()
            val ghMs = ghDeferred.await()

            val preferGh: Boolean? = when {
                !supportsArm64 && ghMs > 0 -> true
                siteMs > 0 && ghMs > 0 -> ghMs < siteMs
                ghMs > 0 -> true
                siteMs > 0 -> false
                else -> null
            }
            highlightSourceCard(preferGh)

            siteBtnMeta.text = if (siteMs > 0) {
                com.seyyedvpn.client.model.UiDigitLocalizer.digits(
                    if (isFa) "✓ آماده • $siteMs ms${if (preferGh == false) " ★ سریع‌تر" else ""}"
                    else "✓ Ready • $siteMs ms${if (preferGh == false) " ★ Faster" else ""}"
                )
            } else {
                if (isFa) "مستقیم بدون VPN" else "Direct Server"
            }

            ghBtnMeta.text = if (ghMs > 0) {
                com.seyyedvpn.client.model.UiDigitLocalizer.digits(
                    if (isFa) "✓ آماده • $ghMs ms${if (preferGh == true) " ★ سریع‌تر" else ""}"
                    else "✓ Ready • $ghMs ms${if (preferGh == true) " ★ Faster" else ""}"
                )
            } else {
                if (isFa) "نیاز به VPN / بک‌آپ" else "Needs VPN / Fallback"
            }

            smartHintView.text = when (preferGh) {
                false -> com.seyyedvpn.client.model.UiDigitLocalizer.digits(
                    if (isFa) "★ پیشنهاد هوشمند: «دانلود از سایت» روی اینترنت فعلی شما سریع‌تر است ($siteMs ms)"
                    else "★ Smart Pick: 'Download (Site)' is faster on your connection ($siteMs ms)"
                )
                true -> com.seyyedvpn.client.model.UiDigitLocalizer.digits(
                    if (isFa) "★ پیشنهاد هوشمند: «دانلود از گیت‌هاب» روی اتصال فعلی شما سریع‌تر است ($ghMs ms)"
                    else "★ Smart Pick: 'Download (GitHub)' is faster on your connection ($ghMs ms)"
                )
                null -> if (isFa) "هر دو منبع «سایت مستقیم» و «گیت‌هاب» فعال‌اند (با سوییچ خودکار در صورت خطا)."
                else "Both Site & GitHub sources are active with automatic failover."
            }
        }

        fun openExternalBrowserUrl(targetUrl: String) {
            if (targetUrl.isBlank()) return
            try {
                if (vault.sessionToken.isNotBlank()) {
                    vault.boundDeviceId = settings.deviceId
                }
                storage.saveSettings(settings)
                storage.saveVault(vault)
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (e: Exception) {
                toast("Error: ${e.message}")
            }
        }

        btnBrowserSite.setOnClickListener { openExternalBrowserUrl(siteApkUrl.ifBlank { githubApkUrl }) }
        btnBrowserGh.setOnClickListener { openExternalBrowserUrl(githubApkUrl.ifBlank { siteApkUrl }) }

        btnLater.setOnClickListener {
            probeJob.cancel()
            updateDownloadJob?.cancel()
            dialog.dismiss()
        }

        btnInstallReady.setOnClickListener {
            val ready = downloadedReadyFile
            if (ready != null && isValidDownloadedApk(ready)) {
                installDownloadedApkOrRequestPerm(ready)
            }
        }

        fun startDualDownload(preferGithubFirst: Boolean) {
            val ready = downloadedReadyFile
            if (ready != null && isValidDownloadedApk(ready)) {
                installDownloadedApkOrRequestPerm(ready)
                return
            }

            probeJob.cancel()
            setSourceCardsEnabled(false)
            if (upd.isForce) btnLater.isEnabled = false
            dlStatusText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#A5B4FC"))
            dlStatusText.visibility = View.VISIBLE
            progressTrack.visibility = View.VISIBLE
            progressFill.layoutParams = FrameLayout.LayoutParams(dp(8f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT)

            val updatesDir = File(cacheDir, "updates")
            val targetApk = File(updatesDir, "Seyyed-v${upd.versionName}-code${upd.versionCode}.apk")
            if (isValidDownloadedApk(targetApk)) {
                downloadedReadyFile = targetApk
                dlStatusText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#6EE7B7"))
                dlStatusText.text = if (isFa) "✓ فایل آپدیت آماده است! در حال اجرای نصب‌کننده..." else "✓ Update ready! Launching installer..."
                progressFill.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT)
                btnInstallReady.visibility = View.VISIBLE
                setSourceCardsEnabled(true)
                btnLater.isEnabled = true
                installDownloadedApkOrRequestPerm(targetApk)
                return
            }
            purgeStaleUpdateFiles()

            val plan = if (!supportsArm64) {
                // Non-arm64 devices require the universal APK from GitHub first
                listOf(githubApkUrl to true, siteApkUrl to false)
            } else if (preferGithubFirst) {
                listOf(githubApkUrl to true, siteApkUrl to false)
            } else {
                listOf(siteApkUrl to false, githubApkUrl to true)
            }

            updateDownloadJob?.cancel()
            updateDownloadJob = uiScope.launch {
                val vpnOn = latestSnapshot.state == TunnelState.CONNECTED
                var savedApk: File? = null
                var lastErr: Exception? = null

                try {
                    for ((stepIdx, pair) in plan.withIndex()) {
                        val (srcUrl, isGh) = pair
                        if (srcUrl.isBlank()) continue
                        val srcFa = if (isGh) "گیت‌هاب (GitHub)" else "سایت مستقیم"
                        val srcEn = if (isGh) "GitHub" else "Direct Site"

                        if (stepIdx > 0) {
                            progressFill.layoutParams = FrameLayout.LayoutParams(dp(8f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT)
                            dlStatusText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#FBBF24"))
                            dlStatusText.text = if (isFa) "⚠ منبع اول پاسخ نداد؛ سوییچ خودکار به دانلود از $srcFa..."
                            else "⚠ Primary source failed; switching to $srcEn..."
                        } else {
                            dlStatusText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#A5B4FC"))
                            dlStatusText.text = if (isFa) "در حال اتصال و دانلود از $srcFa..."
                            else "Connecting & downloading from $srcEn..."
                        }

                        try {
                            val dlFile = BackendApi.downloadUpdateApk(
                                downloadUrl = srcUrl,
                                destFile = targetApk,
                                isGithubSource = isGh,
                                vpnTunnelConnected = vpnOn
                            ) { pct, got, total, spd ->
                                uiScope.launch {
                                    val gotMb = got / (1024.0 * 1024.0)
                                    val totMb = if (total > 0) total / (1024.0 * 1024.0) else 0.0
                                    val trackW = progressTrack.width.takeIf { it > 0 } ?: dp(260f)
                                    val fillW = if (pct >= 0) ((trackW * pct) / 100).coerceAtLeast(dp(6f)) else (trackW / 2)
                                    progressFill.layoutParams = FrameLayout.LayoutParams(fillW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT)
                                    val spdStr = if (spd > 0.05) String.format(Locale.US, " • %.1f MB/s", spd) else ""
                                    val rawProgress = if (total > 0 && pct >= 0) {
                                        String.format(
                                            Locale.US,
                                            if (isFa) "در حال دانلود از $srcFa... %d%% (%.1f / %.1f MB)%s"
                                            else "Downloading from $srcEn... %d%% (%.1f / %.1f MB)%s",
                                            pct,
                                            gotMb,
                                            totMb,
                                            spdStr
                                        )
                                    } else {
                                        String.format(
                                            Locale.US,
                                            if (isFa) "در حال دانلود از $srcFa... %.1f MB%s"
                                            else "Downloading from $srcEn... %.1f MB%s",
                                            gotMb,
                                            spdStr
                                        )
                                    }
                                    dlStatusText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#6EE7B7"))
                                    dlStatusText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits(rawProgress)
                                }
                            }
                            if (!isValidDownloadedApk(dlFile)) {
                                try { dlFile.delete() } catch (_: Exception) {}
                                throw IllegalStateException(
                                    if (isFa) "پکیج دانلودشده معتبر یا سازگار نیست"
                                    else "Downloaded APK archive failed verification"
                                )
                            }
                            savedApk = dlFile
                            break
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (ex: Exception) {
                            lastErr = ex
                        }
                    }

                    val finalApk = savedApk ?: throw (lastErr ?: IllegalStateException("Download failed"))
                    downloadedReadyFile = finalApk
                    dlStatusText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#6EE7B7"))
                    dlStatusText.text = if (isFa) "✓ دانلود کامل شد! در حال اجرای نصب‌کننده..." else "✓ Download complete! Launching installer..."
                    btnInstallReady.visibility = View.VISIBLE
                    setSourceCardsEnabled(true)
                    btnLater.isEnabled = true
                    installDownloadedApkOrRequestPerm(finalApk)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    dlStatusText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#FB7185"))
                    dlStatusText.text = if (isFa) "خطا در دانلود: ${e.message}" else "Download failed: ${e.message}"
                    setSourceCardsEnabled(true)
                    btnLater.isEnabled = true
                }
            }
        }

        btnSiteCard.setOnClickListener { startDualDownload(preferGithubFirst = false) }
        btnGithubCard.setOnClickListener { startDualDownload(preferGithubFirst = true) }

        dialog.setOnDismissListener { probeJob.cancel() }
        dialog.show()
        animateDialogCardEntrance(card)
    }

    private fun showAnnouncementIfNew(list: List<AnnouncementItem>) {
        if (list.isEmpty()) return
        val top = list.first()
        if (top.id <= settings.dismissedAnnId) return
        activeAnnId = top.id
        val isFa = settings.language == "fa"
        annTitleView.text = if (isFa || top.titleEn.isBlank()) top.titleFa else top.titleEn
        annBodyView.text = if (isFa || top.bodyEn.isBlank()) top.bodyFa else top.bodyEn
        annBanner.visibility = View.VISIBLE
    }

    // ==================== EXTERNAL SUBSCRIPTIONS ====================

    private fun showAddExtSubDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc("#101A2D"))
            setPadding(dp(18f), dp(16f), dp(18f), dp(10f))
        }
        val nameIn = makeEdit("Name (Optional)")
        val urlIn = makeEdit("https://...", ltr = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) }
        }
        box.addView(nameIn); box.addView(urlIn)

        @Suppress("DEPRECATION")
        val extDlg = AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle(T("AddExtSub"))
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Import") { _, _ ->
                val url = urlIn.text?.toString()?.trim().orEmpty()
                val nm = nameIn.text?.toString()?.trim().orEmpty()
                if (url.startsWith("http", true)) {
                    uiScope.launch {
                        try {
                            val sub = SubscriptionItem(name = nm.ifBlank { "ExtSub ${vault.externalSubs.size + 1}" }, url = url)
                            val fetched = SubscriptionFetcher.fetch(sub)
                            vault.externalSubs.add(sub)
                            vault.externalProfiles.addAll(fetched)
                            storage.saveVault(vault)
                            rebuildCombinedProfiles()
                            subsAdapter.notifyDataSetChanged()
                            refreshVisibleServers()
                            toast("Added ${fetched.size} locked servers")
                        } catch (e: Exception) {
                            toast("Error: ${e.message}")
                        }
                    }
                }
            }
            .create()
        extDlg.show()
        animateDialogCardEntrance(box)
    }

    private fun updateAllExtSubs() {
        if (vault.externalSubs.isEmpty()) return
        uiScope.launch {
            refreshExternalSubsSilent(notifyUser = true)
        }
    }

    // ==================== VPN STATE OBSERVERS & LIVE HEARTBEAT KICK ====================

    private fun observeVpnState() {
        uiScope.launch {
            VpnStateBus.snapshot.collect { snap ->
                val prev = latestSnapshot.state
                val prevSrvId = latestSnapshot.activeServerId
                latestSnapshot = snap

                if (snap.activeServerId.isNotBlank() && snap.activeServerId != prevSrvId) {
                    allProfiles.firstOrNull { it.id == snap.activeServerId }?.let { switched ->
                        selectedProfile = switched
                        settings.selectedServerId = switched.id
                    }
                    updateActiveHeroCard()
                }

                applySnapshotToHero(snap)
                if (currentScreen == "Usage" && snap.state == TunnelState.CONNECTED) {
                    usageLiveTick++
                    if (usageLiveTick % 2 == 0) {
                        refreshUsageAnalyticsUi()
                    }
                }

                if (snap.smartSwitchNotice.isNotBlank()) {
                    val notice = snap.smartSwitchNotice
                    VpnStateBus.update { it.copy(smartSwitchNotice = "") }
                    toast(notice)
                }
                if (snap.warpFallbackNotice.isNotBlank()) {
                    val notice = snap.warpFallbackNotice
                    VpnStateBus.update { it.copy(warpFallbackNotice = "") }
                    settings.warpMode = 0
                    storage.saveSettings(settings)
                    updateWarpModeUi()
        updateAntiDpiModeUi()
                    updateActiveHeroCard()
                    toast(notice)
                }
                if (snap.quotaExhaustedReason.isNotBlank()) {
                    val reason = snap.quotaExhaustedReason
                    VpnStateBus.update { it.copy(quotaExhaustedReason = "") }
                    serverReportedQuotaExhausted = true
                    serverExhaustedReasonText = reason
                    updateAccountPillUi()
                    showServiceExhaustedDialog(reason)
                }
                if (snap.kickedReason.isNotBlank()) {
                    val reason = snap.kickedReason
                    VpnStateBus.update { it.copy(kickedReason = "") }
                    handleServerKickOnUi(reason)
                    return@collect
                }
                if (snap.state == TunnelState.CONNECTED && (prev != TunnelState.CONNECTED || snap.activeServerId != prevSrvId)) {
                    verifyActiveTunnelBackground()
                }
                serverAdapter.notifyDataSetChanged()
            }
        }
        uiScope.launch {
            VpnStateBus.logs.collect { lines ->
                logsTextView.text = lines.joinToString("\n")
                if (currentScreen == "Logs") logsScrollView.post { logsScrollView.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    private var lastKickedIdentifier: String = ""

    private fun handleServerKickOnUi(reason: String) {
        val kickedUser = vault.account?.appUsername.orEmpty().trim()
        val kickedSub = vault.account?.subUrl.orEmpty().trim()
        if (kickedUser.isNotBlank() || kickedSub.isNotBlank()) {
            lastKickedIdentifier = kickedUser.ifBlank { kickedSub }
        }
        performLogout()
        if (kickedUser.isNotBlank() && ::loginUserInput.isInitialized && loginUserInput.text.toString().isBlank()) {
            loginUserInput.setText(kickedUser)
        }
        loginHintText.text = reason
        loginHintText.visibility = View.VISIBLE
        Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
    }

    private fun applySnapshotToHero(snap: VpnUiSnapshot) {
        if (!::powerButtonView.isInitialized) return
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        powerButtonView.tunnelState = snap.state
        globeView.tunnelState = snap.state

        if (::homeWaveBgView.isInitialized) {
            homeWaveBgView.isLightMode = isLight
            homeWaveBgView.tunnelState = snap.state
        }

        if (snap.state == TunnelState.CONNECTED) {
            if (downloadSpeedRing.size >= 32) downloadSpeedRing.removeFirst()
            downloadSpeedRing.addLast(snap.downBps.coerceAtLeast(0L))
            if (uploadSpeedRing.size >= 32) uploadSpeedRing.removeFirst()
            uploadSpeedRing.addLast(snap.upBps.coerceAtLeast(0L))
            if (::homeDownSparkline.isInitialized) {
                homeDownSparkline.setHistory(if (snap.sparkline.isNotEmpty()) snap.sparkline else downloadSpeedRing.toList())
            }
            if (::homeUpSparkline.isInitialized) {
                homeUpSparkline.setHistory(uploadSpeedRing.toList())
            }
        } else {
            if (downloadSpeedRing.isNotEmpty()) downloadSpeedRing.clear()
            if (uploadSpeedRing.isNotEmpty()) uploadSpeedRing.clear()
            if (::homeDownSparkline.isInitialized) homeDownSparkline.setHistory(emptyList())
            if (::homeUpSparkline.isInitialized) homeUpSparkline.setHistory(emptyList())
        }

        when (snap.state) {
            TunnelState.CONNECTING -> {
                statusDotView.background = makeCircle(accentAmber)
                timerHudPill.background = null
                statusTextView.text = if (isFa) "در حال اتصال..." else "Connecting..."
                statusTextView.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentAmber))
                val hint = snap.connectingHint.trim()
                securitySubTextView.text = hint
                securitySubTextView.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
                securitySubTextView.visibility = if (hint.isNotEmpty()) View.VISIBLE else View.GONE
                timerTextView.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("00:00:00")
            }
            TunnelState.CONNECTED -> {
                statusDotView.background = makeCircle(accentEmerald)
                timerHudPill.background = null
                statusTextView.text = if (isFa) "متصل شدید ✓" else "Connected ✓"
                statusTextView.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentEmerald))
                securitySubTextView.text = if (isFa) "اتصال امن برقرار است" else "Encrypted tunnel active"
                securitySubTextView.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentEmerald))
                securitySubTextView.visibility = View.VISIBLE
                downSpeedText.text = "\u200E${SubscriptionItem.formatBytes(snap.downBps)}/s\u200E"
                upSpeedText.text = "\u200E${SubscriptionItem.formatBytes(snap.upBps)}/s\u200E"
                sessionTrafficText.text = "\u200E${SubscriptionItem.formatBytes(snap.sessionBytes)}\u200E"
            }
            TunnelState.ERROR -> {
                statusDotView.background = makeCircle(accentRed)
                timerHudPill.background = null
                statusTextView.text = if (isFa) "خطای اتصال" else "Connection Error"
                statusTextView.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentRed))
                val err = snap.lastError.ifBlank {
                    if (isFa) "ارتباط قطع شد یا سرور پاسخ نداد" else "Connection dropped or unreachable"
                }
                securitySubTextView.text = err
                securitySubTextView.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentRed))
                securitySubTextView.visibility = View.VISIBLE
                downSpeedText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("0.0 KB/s")
                upSpeedText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("0.0 KB/s")
            }
            TunnelState.DISCONNECTED -> {
                statusDotView.background = makeCircle(txtMuted)
                timerHudPill.background = null
                statusTextView.text = T("Disconnected")
                statusTextView.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
                securitySubTextView.visibility = View.GONE
                timerTextView.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("00:00:00")
                downSpeedText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("0.0 KB/s")
                upSpeedText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("0.0 KB/s")
            }
        }
        updateConnectedHeroCard()
    }

    private fun updateMobileForestConnectionPanel() {
        if (!::forestStatusText.isInitialized) return
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        val tk = currentMobileForestTokens()

        forestArtworkView.isLightMode = isLight
        forestArtworkView.themeKey = settings.uiStyle

        val state = latestSnapshot.state
        val activeSrv = when (state) {
            TunnelState.CONNECTED, TunnelState.CONNECTING ->
                allProfiles.firstOrNull { it.id == latestSnapshot.activeServerId } ?: selectedProfile ?: allProfiles.firstOrNull()
            else -> selectedProfile ?: allProfiles.firstOrNull()
        }

        when (state) {
            TunnelState.CONNECTED -> {
                forestStatusShieldIcon.tintColor = Color.parseColor(tk.healthyPing)
                forestStatusText.text = if (isFa) "متصل هستید" else "Connected"
                forestStatusText.setTextColor(Color.parseColor(tk.healthyPing))
                forestMainActionText.text = if (isFa) "قطع اتصال" else "Disconnect"
                forestMainActionBtn.background = makeRawRoundedBox(tk.primaryBtn, null, 11f)
                forestConnSpeedRow.visibility = View.VISIBLE
                forestConnSpeedVal.text = "${SubscriptionItem.formatBytes(latestSnapshot.downBps)}/s ↓ · ${SubscriptionItem.formatBytes(latestSnapshot.upBps)}/s ↑"
            }
            TunnelState.CONNECTING -> {
                val warnCol = Color.parseColor(tk.slowPing)
                forestStatusShieldIcon.tintColor = warnCol
                forestStatusText.text = if (isFa) "در حال اتصال..." else "Connecting..."
                forestStatusText.setTextColor(warnCol)
                forestMainActionText.text = if (isFa) "لغو اتصال" else "Cancel"
                forestMainActionBtn.background = makeRawRoundedBox(tk.primaryBtn, null, 11f)
                forestConnSpeedRow.visibility = View.GONE
                forestConnTimerVal.text = "00:00:00"
            }
            TunnelState.ERROR -> {
                val errCol = Color.parseColor(if (isLight) "#BE123C" else "#F87171")
                forestStatusShieldIcon.tintColor = errCol
                forestStatusText.text = if (isFa) "خطای اتصال" else "Connection failed"
                forestStatusText.setTextColor(errCol)
                forestMainActionText.text = if (isFa) "تلاش مجدد اتصال" else "Retry Connect"
                forestMainActionBtn.background = makeRawRoundedBox(tk.primaryBtn, null, 11f)
                forestConnSpeedRow.visibility = View.GONE
                forestConnTimerVal.text = "00:00:00"
            }
            TunnelState.DISCONNECTED -> {
                forestStatusShieldIcon.tintColor = Color.parseColor(tk.textSecondary)
                forestStatusText.text = if (isFa) "آماده اتصال" else "Ready to connect"
                forestStatusText.setTextColor(Color.parseColor(tk.textSecondary))
                forestMainActionText.text = if (isFa) "اتصال" else "Connect"
                forestMainActionBtn.background = makeRawRoundedBox(tk.primaryBtn, null, 11f)
                forestConnSpeedRow.visibility = View.GONE
                forestConnTimerVal.text = "00:00:00"
            }
        }

        if (activeSrv == null) {
            forestActiveFlag.countryCode = "GL"
            forestActiveCountryText.text = if (isFa) "بدون سرور" else "No Server"
            forestActiveCityText.text = ""
            forestConnPingVal.text = "—"
            forestConnPingVal.setTextColor(Color.parseColor(tk.textSecondary))
            forestConnProtoVal.text = "—"
            forestConnIpVal.text = "—"
            return
        }

        val cc = activeSrv.countryCode.ifBlank { "GL" }.uppercase(Locale.ROOT)
        val cName = CountryDetector.getCountryName(cc, if (isFa) "fa" else "en")
        val siblings = allProfiles.filter { it.countryCode.ifBlank { "GL" }.equals(cc, ignoreCase = true) }
        val slotIdx = siblings.indexOfFirst { it.id == activeSrv.id }.coerceAtLeast(0)
        val subCity = resolveMobileServerCityTitle(activeSrv, cName, slotIdx, isFa)
        forestActiveFlag.countryCode = cc
        forestActiveCountryText.text = cName
        forestActiveCityText.text = if (subCity.equals(cName, ignoreCase = true)) "" else "· $subCity"

        // Latin digits for technical ping / protocol / IP / timer per Forest spec Section 3
        when {
            activeSrv.latencyMs == -2 -> {
                forestConnPingVal.text = "..."
                forestConnPingVal.setTextColor(Color.parseColor(tk.textSecondary))
            }
            activeSrv.latencyMs == 0 -> {
                forestConnPingVal.text = if (isFa) "عدم پاسخ" else "Timeout"
                forestConnPingVal.setTextColor(Color.parseColor(if (isLight) "#B91C1C" else "#F87171"))
            }
            activeSrv.latencyMs > 200 -> {
                forestConnPingVal.text = "${activeSrv.latencyMs} ms"
                forestConnPingVal.setTextColor(Color.parseColor(tk.slowPing))
            }
            activeSrv.latencyMs > 0 -> {
                forestConnPingVal.text = "${activeSrv.latencyMs} ms"
                forestConnPingVal.setTextColor(Color.parseColor(tk.healthyPing))
            }
            else -> {
                forestConnPingVal.text = if (isFa) "تست پینگ" else "Test"
                forestConnPingVal.setTextColor(Color.parseColor(tk.textSecondary))
            }
        }

        val protoLabel = when (settings.warpMode) {
            2 -> "WARP Full"
            1 -> "WARP Smart"
            else -> activeSrv.protocolBadge
        }
        forestConnProtoVal.text = protoLabel

        forestConnIpVal.text = if (state == TunnelState.CONNECTED && !publicIp.startsWith("---")) {
            if (ipMasked) "•••.•••.•••.•••" else publicIp
        } else {
            "—"
        }

        if (state == TunnelState.CONNECTED && latestSnapshot.connectedSinceMs > 0L) {
            val sec = ((System.currentTimeMillis() - latestSnapshot.connectedSinceMs) / 1000L).coerceAtLeast(0L)
            val h = sec / 3600L; val m = (sec % 3600L) / 60L; val s = sec % 60L
            forestConnTimerVal.text = String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        }
    }

    private fun updateMobileForestSmartSwitch() {
        if (!::forestSmartSwitchTrack.isInitialized) return
        val tk = com.seyyedvpn.client.ui.ServerListTokens.forTheme(settings.isLightTheme)
        val on = settings.smartAutoBest
        forestSmartSwitchTrack.background = makeRawRoundedBox(if (on) tk.primaryAccent else tk.defaultBorder, null, 14f)
        val lp = forestSmartSwitchKnob.layoutParams as FrameLayout.LayoutParams
        lp.gravity = (if (on) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL
        forestSmartSwitchKnob.layoutParams = lp
    }

    private fun updateConnectedHeroCard() {
        updateMobileForestConnectionPanel()
        if (!::connectedHeroCard.isInitialized) return
        val activeSrv = allProfiles.firstOrNull { it.id == latestSnapshot.activeServerId } ?: selectedProfile
        if (latestSnapshot.state != TunnelState.CONNECTED || activeSrv == null) {
            connectedHeroCard.visibility = View.GONE
            return
        }
        connectedHeroCard.visibility = View.VISIBLE
        connHeroFlag.countryCode = activeSrv.countryCode
        connHeroFlag.trafficMultiplier = activeSrv.trafficMultiplier
        connHeroName.text = activeSrv.name
        val warpTag = when (settings.warpMode) {
            1 -> " • WARP Smart"
            2 -> " • WARP Full"
            else -> ""
        }
        val autoTag = if (settings.smartAutoBest) " • ⚡ AUTO" else ""
        connHeroIp.text = "\u2066🌐 ${if (ipMasked) "•••.•••.•••.•••" else publicIp}$warpTag$autoTag\u2069"
        applyLivePingCapsuleStyle(connHeroPingBox, connHeroPing, connHeroSignal, activeSrv.latencyMs)
        connHeroDown.text = "${SubscriptionItem.formatBytes(latestSnapshot.downBps)}/s"
        connHeroUp.text = "${SubscriptionItem.formatBytes(latestSnapshot.upBps)}/s"
    }

    private fun applyLivePingCapsuleStyle(
        pill: LinearLayout,
        label: TextView,
        signal: SignalBarsView,
        latencyMs: Int
    ) {
        signal.latencyMs = latencyMs
        val isLight = settings.isLightTheme
        when {
            latencyMs == -2 -> {
                label.text = "..."
                label.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentViolet))
                pill.background = makeRoundedBox(if (isLight) "#186D28D9" else "#1F8B5CFF", if (isLight) "#556D28D9" else "#668B5CFF", 12f)
            }
            latencyMs < 0 -> {
                label.text = T("TapTestPing")
                label.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentViolet))
                pill.background = makeRoundedBox(if (isLight) "#146D28D9" else "#188B5CFF", if (isLight) "#446D28D9" else "#448B5CFF", 12f)
            }
            latencyMs == 0 -> {
                label.text = "Timeout"
                label.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentRed))
                pill.background = makeRoundedBox(if (isLight) "#18BE123C" else "#1FFB7185", if (isLight) "#55BE123C" else "#55FB7185", 12f)
            }
            latencyMs < 180 -> {
                label.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("$latencyMs ms")
                label.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentEmerald))
                pill.background = makeRoundedBox(if (isLight) "#18047857" else "#1A4FE4BD", if (isLight) "#55047857" else "#554FE4BD", 12f)
            }
            latencyMs < 350 -> {
                label.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("$latencyMs ms")
                label.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentAmber))
                pill.background = makeRoundedBox(if (isLight) "#18B45309" else "#1AFBBF24", if (isLight) "#55B45309" else "#55FBBF24", 12f)
            }
            else -> {
                label.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("$latencyMs ms")
                label.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(accentRed))
                pill.background = makeRoundedBox(if (isLight) "#18BE123C" else "#1AFB7185", if (isLight) "#55BE123C" else "#55FB7185", 12f)
            }
        }
    }

    private fun makeWarpGradient(cornerDp: Float): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                com.seyyedvpn.client.ThemeRemap.pc("#F59E0B"),
                com.seyyedvpn.client.ThemeRemap.pc("#8B5CF6")
            )
        ).apply {
            cornerRadius = dpF(cornerDp)
            setStroke(dp(1f), Color.argb(80, 255, 255, 255))
        }
    }

    private fun updateAntiDpiModeUi() {
        if (!::dpiOffBtn.isInitialized) return
        val m = settings.oobDpiMode.trim().lowercase()
        val norm = when (m) {
            "oob", "mci", "on" -> "oob"
            "fraga", "irancell" -> "fragA"
            "auto" -> "auto"
            else -> "off"
        }
        val activeBg = makeAccentGradient(9f)
        val idleBg = makeRoundedBox("#00000000", "#00000000", 9f)
        dpiOffBtn.background = if (norm == "off") activeBg else idleBg
        dpiOffBtn.setTextColor(if (norm == "off") Color.WHITE else com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))

        dpiMciBtn.background = if (norm == "oob") makeAccentGradient(9f) else idleBg
        dpiMciBtn.setTextColor(if (norm == "oob") Color.WHITE else com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))

        dpiIrancellBtn.background = if (norm == "fragA") makeAccentGradient(9f) else idleBg
        dpiIrancellBtn.setTextColor(if (norm == "fragA") Color.WHITE else com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))

        dpiAutoBtn.background = if (norm == "auto") makeAccentGradient(9f) else idleBg
        dpiAutoBtn.setTextColor(if (norm == "auto") Color.WHITE else com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))

        if (::homeShieldValueText.isInitialized) {
            val isFa = settings.language == "fa"
            homeShieldValueText.text = when (norm) {
                "oob" -> if (isFa) "همراه اول (OOB)" else "MCI (OOB)"
                "fragA" -> if (isFa) "ایرانسل (fragA)" else "Irancell (fragA)"
                "auto" -> if (isFa) "خودکار (هوشمند)" else "Auto (Smart)"
                else -> if (isFa) "خاموش" else "Off"
            }
            homeShieldValueText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (norm == "off") txtMuted else accentEmerald))
        }
    }

    private fun setAntiDpiMode(nextMode: String) {
        if (settings.oobDpiMode.equals(nextMode, ignoreCase = true)) return
        settings.oobDpiMode = nextMode
        storage.saveSettings(settings)
        com.seyyedvpn.client.core.XrayConfigBuilder.overrideAntiDpiProfile = null
        updateAntiDpiModeUi()
        val isFa = settings.language == "fa"
        val msg = when (nextMode.lowercase()) {
            "oob" -> if (isFa) "🛡 حالت همراه اول و پیشگامان (OOB) فعال شد" else "🛡 MCI & Pishgaman (OOB) enabled"
            "fraga" -> if (isFa) "🛡 حالت ایرانسل و مخابرات (fragA) فعال شد" else "🛡 Irancell & TCI (fragA) enabled"
            "auto" -> if (isFa) "🛡 حالت تشخیص خودکار اپراتور فعال شد" else "🛡 Auto ISP Anti-DPI enabled"
            else -> if (isFa) "حالت ضد فیلترینگ خاموش شد (اتصال استاندارد)" else "Anti-DPI disabled (Standard mode)"
        }
        toast(msg)
        if (latestSnapshot.state == TunnelState.CONNECTED) {
            val activeId = latestSnapshot.activeServerId.ifBlank { selectedProfile?.id.orEmpty() }
            if (activeId.isNotBlank()) launchVpnService(activeId)
        }
    }

    private fun showAntiDpiInfoDialog() {
        val isFa = settings.language == "fa"
        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox("#F50C1022", "#6638BDF8", 22f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        }
        card.addView(TextView(this).apply {
            text = if (isFa) "🛡 راهنمای سپر عبور از فیلترینگ" else "🛡 Anti-DPI Shield Guide"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        })
        val bodyText = if (isFa) {
            "این بخش روش عبور بسته‌های اتصال از فایروال اپراتور شما را تعیین می‌کند:\n\n" +
                "• خاموش (پیش‌فرض): اتصال عادی و پایدار بدون تغییر در بسته‌ها؛ مناسب اینترنت‌هایی که اختلال DPI ندارند.\n\n" +
                "• همراه اول (OOB): تکنیک ویژه TCP OOB برای باز کردن اتصال روی اینترنت همراه اول و پیشگامان.\n\n" +
                "• ایرانسل (fragA): تکه‌تکه‌سازی چندمرحله‌ای بسته‌ها برای عبور پایدار روی اینترنت ایرانسل و مخابرات.\n\n" +
                "• خودکار: اپراتور اینترنت شما را تشخیص می‌دهد و به‌صورت هوشمند بهترین حالت را انتخاب می‌کند."
        } else {
            "Controls how encrypted traffic bypasses carrier DPI firewalls:\n\n" +
                "• Off (Default): Clean standard connection with best stability.\n\n" +
                "• MCI (OOB): Specialized TCP OOB shield for Hamrah-e-Aval & Pishgaman.\n\n" +
                "• Irancell (fragA): Multi-stage TLS fragment shield for Irancell & TCI.\n\n" +
                "• Auto: Automatically detects your carrier and selects the matching shield."
        }
        card.addView(TextView(this).apply {
            text = bodyText
            typeface = AppFonts.regular(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setLineSpacing(dpF(3f), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14f)
            }
        })
        card.addView(TextView(this).apply {
            text = if (isFa) "متوجه شدم" else "Got it"
            gravity = Gravity.CENTER
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = makeAccentGradient(12f)
            setPadding(0, dp(10f), 0, dp(10f))
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setContentView(card)
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun updateWarpModeUi() {
        if (!::warpOffBtn.isInitialized) return
        val m = settings.warpMode.coerceIn(0, 2)
        warpOffBtn.background = if (m == 0) makeAccentGradient(9f) else makeRoundedBox("#00000000", "#00000000", 9f)
        warpOffBtn.setTextColor(if (m == 0) Color.WHITE else com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))

        warpSmartBtn.background = if (m == 1) makeWarpGradient(9f) else makeRoundedBox("#00000000", "#00000000", 9f)
        warpSmartBtn.setTextColor(if (m == 1) Color.WHITE else com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))

        warpFullBtn.background = if (m == 2) makeWarpGradient(9f) else makeRoundedBox("#00000000", "#00000000", 9f)
        warpFullBtn.setTextColor(if (m == 2) Color.WHITE else com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))

        if (::homeWarpBadge.isInitialized) {
            if (m == 0) {
                homeWarpBadge.visibility = View.GONE
            } else {
                val isPlus = m == 2
                val light = settings.isLightTheme
                homeWarpBadge.visibility = View.VISIBLE
                homeWarpBadge.text = if (isPlus) "⚡ WARP+" else "⚡ WARP"
                homeWarpBadge.setTextColor(
                    if (light) Color.WHITE else Color.parseColor(if (isPlus) "#FFD29D" else "#FFE082")
                )
                homeWarpBadge.background = if (isPlus) {
                    makePureNeonCapsule(
                        if (light) "#FF6200" else "#3DFF6200",
                        if (light) "#F43F5E" else "#38F43F5E",
                        if (light) "#FF9E44" else "#FF8C24"
                    )
                } else {
                    makePureNeonCapsule(
                        if (light) "#FF7A00" else "#38FF7A00",
                        if (light) "#F59E0B" else "#30F59E0B",
                        if (light) "#FBBF24" else "#FFA726"
                    )
                }
            }
        }
        if (::homeWarpValueText.isInitialized) {
            val isFa = settings.language == "fa"
            homeWarpValueText.text = when (m) {
                1 -> if (isFa) "هوشمند" else "Smart"
                2 -> if (isFa) "کامل" else "Full"
                else -> if (isFa) "خاموش" else "Off"
            }
            homeWarpValueText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (m == 0) txtMuted else accentViolet))
        }
    }

    private fun setWarpMode(nextMode: Int) {
        val m = nextMode.coerceIn(0, 2)
        if (settings.warpMode == m) return

        val isConn = (latestSnapshot.state == TunnelState.CONNECTED)
        if (isConn && m != 0 && vault.warpAccount?.isValid != true) {
            toast(if (settings.language == "fa") "☁ در حال فعال‌سازی کلید کلودفلر WARP..." else "☁ Activating Cloudflare WARP key...")
            uiScope.launch {
                try {
                    WarpManager.ensureWarpAccount(storage, vault, forceRefresh = false, localHttpProxyPort = 10809)
                    applyWarpModeAndReload(m, isConn)
                } catch (_: Exception) {
                    toast(
                        if (settings.language == "fa") {
                            "فعالسازی وارپ انجام نشد؛ اتصال فعلی بدون قطع شدن حفظ شد"
                        } else {
                            "WARP activation failed; active connection preserved"
                        }
                    )
                }
            }
            return
        }

        applyWarpModeAndReload(m, isConn)
    }

    private fun applyWarpModeAndReload(m: Int, wasConnected: Boolean) {
        settings.warpMode = m
        storage.saveSettings(settings)
        updateWarpModeUi()
        updateAntiDpiModeUi()
        updateActiveHeroCard()

        val msg = if (settings.language == "fa") {
            when (m) {
                1 -> "☁ وارپ هوشمند فعال شد (عبور سایت‌های حساس از IP کلودفلر)"
                2 -> "☁ وارپ کامل فعال شد (عبور تمام ترافیک از زنجیره کلودفلر WARP)"
                else -> "وارپ غیرفعال شد"
            }
        } else {
            when (m) {
                1 -> "☁ Smart WARP enabled"
                2 -> "☁ Full WARP Chain enabled"
                else -> "Cloudflare WARP disabled"
            }
        }
        toast(msg)

        val shouldHotReload = wasConnected ||
            latestSnapshot.state == TunnelState.CONNECTED ||
            latestSnapshot.state == TunnelState.CONNECTING
        if (shouldHotReload) {
            val activeId = latestSnapshot.activeServerId.ifBlank { selectedProfile?.id.orEmpty() }
            if (activeId.isNotBlank()) {
                launchVpnService(activeId)
            }
        }
    }

    private fun manualTestActivePing() {
        if (isManualPingBusy) return
        val isConn = (latestSnapshot.state == TunnelState.CONNECTED)
        val target = if (isConn) {
            allProfiles.firstOrNull { it.id == latestSnapshot.activeServerId } ?: selectedProfile
        } else {
            selectedProfile
        }
        if (target == null) {
            toast(T("NoLocation"))
            return
        }

        isManualPingBusy = true
        target.latencyMs = -2
        updateActiveHeroCard()
        serverAdapter.notifyDataSetChanged()

        uiScope.launch {
            try {
                if (isConn) {
                    val delayMs = withContext(Dispatchers.IO) { SeyyedVpnService.measureActiveDelayMs() }
                    val exitIp = NetworkTester.fetchPublicIp(viaLocalHttpProxy = true)
                    if (!exitIp.startsWith("---")) {
                        publicIp = exitIp
                        updateIpText()
                    }
                    if (delayMs > 0L) {
                        target.latencyMs = delayMs.toInt()
                        toast(if (settings.language == "fa") "⚡ پینگ اتصال فعال: $delayMs ms" else "⚡ Active Ping: $delayMs ms")
                    } else {
                        target.latencyMs = 0
                        toast(if (settings.language == "fa") "پینگ اتصال: Timeout" else "Active Ping: Timeout")
                    }
                } else {
                    ensureFreshParsedProfiles()
                    val ms = NetworkTester.pingOne(target, settings)
                    target.latencyMs = ms
                    toast(if (ms > 0) "⚡ ${target.name}: $ms ms" else "${target.name}: Timeout")
                }
            } finally {
                isManualPingBusy = false
                updateActiveHeroCard()
                serverAdapter.notifyDataSetChanged()
            }
        }
    }

    private fun startClockTicker() {
        clockJob = uiScope.launch {
            var hbTick = 0
            while (isActive) {
                delay(1000L)
                if (latestSnapshot.state == TunnelState.CONNECTED && latestSnapshot.connectedSinceMs > 0L) {
                    val sec = ((System.currentTimeMillis() - latestSnapshot.connectedSinceMs) / 1000L).coerceAtLeast(0L)
                    val h = sec / 3600L; val m = (sec % 3600L) / 60L; val s = sec % 60L
                    val latinClock = String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
                    timerTextView.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits(latinClock)
                    if (::forestConnTimerVal.isInitialized) {
                        forestConnTimerVal.text = latinClock
                    }
                }
                if (vault.sessionToken.isNotBlank()) {
                    hbTick++
                    if (hbTick % 6 == 0) {
                        val hb = BackendApi.checkHeartbeat(vault.sessionToken, settings.deviceId)
                        if (hb.flushedBytes > 0L) {
                            vault.account?.let { acc ->
                                acc.usedBytes += hb.flushedBytes
                                updateAccountPillUi()
                            }
                        }
                        if (hb.quotaExhausted && vault.sessionToken.isNotBlank()) {
                            val reason = if (settings.language == "fa") {
                                hb.reasonFa.ifBlank { "سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید." }
                            } else {
                                hb.reasonEn.ifBlank { "Your service has ended. Please renew your package to reconnect." }
                            }
                            val wasActive = latestSnapshot.state == TunnelState.CONNECTED || latestSnapshot.state == TunnelState.CONNECTING
                            serverReportedQuotaExhausted = true
                            serverExhaustedReasonText = reason
                            vault.account?.let { acc ->
                                if (acc.status.equals("active", ignoreCase = true)) {
                                    acc.status = "limited"
                                    storage.saveVault(vault)
                                }
                            }
                            updateAccountPillUi()
                            if (wasActive) {
                                playPowerSwitchSound(turningOn = false)
                                stopVpnService()
                            }
                            if (activeServiceExhaustedDialog?.isShowing != true && (wasActive || !exhaustedDialogDismissedOnce)) {
                                showServiceExhaustedDialog(reason)
                            }
                        } else if (hb.shouldKick && vault.sessionToken.isNotBlank()) {
                            val reason = if (settings.language == "fa") {
                                hb.reasonFa.ifBlank { "حساب کاربری شما توسط مدیریت مسدود شد." }
                            } else {
                                hb.reasonEn.ifBlank { "Account suspended by admin." }
                            }
                            handleServerKickOnUi(reason)
                        } else if (hb.serversRev > 0L && lastServersRev != hb.serversRev) {
                            val hadPrev = lastServersRev > 0L
                            lastServersRev = hb.serversRev
                            if (hadPrev) {
                                syncAccountSilent(notifyUser = false)
                            }
                        }
                    }
                }
            }
        }
    }

    private var serverReportedQuotaExhausted = false
    private var serverExhaustedReasonText = ""
    private var exhaustedDialogDismissedOnce = false
    private var activeServiceExhaustedDialog: android.app.Dialog? = null
    private var optimisticPreLaunchActive = false

    @Volatile
    private var cachedSwitchOnPcm: ShortArray? = null
    @Volatile
    private var cachedSwitchOffPcm: ShortArray? = null

    private fun buildMechanicalSwitchPcm(turningOn: Boolean): ShortArray {
        val sampleRate = 44100
        val durationSec = if (turningOn) 0.056 else 0.050
        val count = (sampleRate * durationSec).toInt()
        val out = ShortArray(count)
        var rng = if (turningOn) -0x61C88647 else 0x7F4A7C15
        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            rng = rng xor (rng shl 13)
            rng = rng xor (rng ushr 17)
            rng = rng xor (rng shl 5)
            val noise = ((rng and 0xFFFF) / 32767.5) - 1.0

            val sample = if (turningOn) {
                val env1 = kotlin.math.exp(-t * 420.0)
                val click1 = (0.55 * noise + 0.45 * kotlin.math.sin(2.0 * Math.PI * 2650.0 * t)) * env1
                val dt2 = t - 0.011
                val click2 = if (dt2 >= 0.0) {
                    val env2 = kotlin.math.exp(-dt2 * 145.0)
                    val f2 = 1080.0 + 520.0 * kotlin.math.min(1.0, dt2 * 45.0)
                    (0.72 * kotlin.math.sin(2.0 * Math.PI * f2 * dt2) + 0.28 * kotlin.math.sin(2.0 * Math.PI * (f2 * 1.9) * dt2)) * env2
                } else 0.0
                0.56 * click1 + 0.44 * click2
            } else {
                val env1 = kotlin.math.exp(-t * 450.0)
                val click1 = (0.50 * noise + 0.50 * kotlin.math.sin(2.0 * Math.PI * 1950.0 * t)) * env1
                val dt2 = t - 0.010
                val click2 = if (dt2 >= 0.0) {
                    val env2 = kotlin.math.exp(-dt2 * 155.0)
                    val f2 = kotlin.math.max(460.0, 960.0 - 420.0 * kotlin.math.min(1.0, dt2 * 42.0))
                    kotlin.math.sin(2.0 * Math.PI * f2 * dt2) * env2
                } else 0.0
                0.50 * click1 + 0.42 * click2
            }
            val edge = kotlin.math.min(1.0, i / 50.0) * kotlin.math.min(1.0, (count - 1 - i) / 80.0)
            val pcmVal = (sample * edge * 18500.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i] = pcmVal.toShort()
        }
        return out
    }

    private fun playPowerSwitchSound(turningOn: Boolean) {
        if (!settings.switchSoundEnabled) return
        val pcm = if (turningOn) {
            cachedSwitchOnPcm ?: buildMechanicalSwitchPcm(true).also { cachedSwitchOnPcm = it }
        } else {
            cachedSwitchOffPcm ?: buildMechanicalSwitchPcm(false).also { cachedSwitchOffPcm = it }
        }
        uiScope.launch(Dispatchers.IO) {
            try {
                val attrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val fmt = android.media.AudioFormat.Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(44100)
                    .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                val track = android.media.AudioTrack(
                    attrs,
                    fmt,
                    pcm.size * 2,
                    android.media.AudioTrack.MODE_STATIC,
                    android.media.AudioManager.AUDIO_SESSION_ID_GENERATE
                )
                track.write(pcm, 0, pcm.size)
                track.play()
                delay(120L)
                runCatching { track.stop() }
                runCatching { track.release() }
            } catch (_: Exception) {
            }
        }
    }

    private fun isAccountMetadataExhausted(acc: com.seyyedvpn.client.model.AccountQuota?): Pair<Boolean, String> {
        if (acc == null) return false to ""
        val isFa = settings.language == "fa"
        val st = acc.status.trim().lowercase(Locale.US)
        val nowUnix = System.currentTimeMillis() / 1000L
        if (st == "disabled") {
            return true to (if (isFa) "سرویس شما در حال حاضر غیرفعال است؛ جهت تمدید و فعال‌سازی سرویس اقدام کنید."
            else "Your subscription is currently inactive. Please renew your service.")
        }
        if (st == "expired" || (acc.expireUnix > 0L && acc.expireUnix <= nowUnix)) {
            return true to (if (isFa) "مهلت زمانی سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید."
            else "Your subscription period has ended. Please renew your service to reconnect.")
        }
        if (st == "limited" || (acc.totalBytes > 0L && acc.usedBytes >= acc.totalBytes)) {
            return true to (if (isFa) "حجم بسته سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید."
            else "Your subscription data package has ended. Please renew your service to reconnect.")
        }
        return false to ""
    }

    private fun isCurrentAccountExhausted(): Pair<Boolean, String> {
        if (vault.sessionToken.isBlank()) return false to ""
        val (metaExh, metaMsg) = isAccountMetadataExhausted(vault.account)
        if (metaExh) return true to metaMsg
        if (serverReportedQuotaExhausted) {
            val fallback = if (settings.language == "fa") {
                "سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید."
            } else {
                "Your service has ended. Please renew your package to reconnect."
            }
            return true to serverExhaustedReasonText.ifBlank { fallback }
        }
        return false to ""
    }

    private fun showServiceExhaustedDialog(reason: String) {
        if (isFinishing || isDestroyed) return
        activeServiceExhaustedDialog?.dismiss()
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(if (isLight) "#FFFFFF" else "#12172D", "#FB7185", 24f)
            setPadding(dp(20f), dp(20f), dp(20f), dp(18f))
        }
        card.addView(makeLabel("⏳", 34f, "#FB7185", bold = true).apply {
            gravity = Gravity.CENTER
            background = makeRoundedBox("#22F43F5E", "#66FB7185", 99f)
            layoutParams = LinearLayout.LayoutParams(dp(60f), dp(60f)).apply { bottomMargin = dp(12f) }
        })
        card.addView(makeLabel(
            if (isFa) "سرویس شما به پایان رسیده است" else "Your Service Has Ended",
            16.5f, txtPrimary, bold = true
        ).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        })
        card.addView(makeLabel(
            reason.ifBlank {
                if (isFa) "حجم یا مهلت زمانی سرویس شما تمام شده است. بدون خروج از حساب کاربری می‌توانید همین الان سرویس خود را تمدید کنید."
                else "Your subscription has ended. Renew right here inside your account to reconnect immediately."
            },
            12.3f, txtSecondary
        ).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setLineSpacing(dpF(3.5f), 1f)
            setPadding(dp(4f), dp(8f), dp(4f), dp(16f))
        })

        val wrapper = FrameLayout(this).apply {
            setPadding(dp(18f), dp(12f), dp(18f), dp(12f))
            addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dlg = AlertDialog.Builder(this).setView(wrapper).create()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.setOnCancelListener { exhaustedDialogDismissedOnce = true }

        val renewBtn = TextView(this).apply {
            text = if (isFa) "💎 تمدید فوری همین سرویس" else "💎 Renew My Service Now"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.CENTER
            background = makeAccentGradient(14f)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(9f)
            }
            setOnClickListener {
                dlg.dismiss()
                openInAppShop("renew")
            }
        }
        card.addView(renewBtn)

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val recheckBtn = TextView(this).apply {
            text = if (isFa) "↻ بررسی مجدد" else "↻ Re-check"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#0284C7" else "#7DD3FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            background = makeRoundedBox(if (isLight) "#E0F2FE" else "#1C38BDF8", "#5538BDF8", 12f)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) }
            setOnClickListener {
                uiScope.launch {
                    isEnabled = false
                    text = if (isFa) "⏳..." else "⏳..."
                    syncAccountSilent(notifyUser = false, forceFresh = true)
                    if (!isAccountMetadataExhausted(vault.account).first) {
                        serverReportedQuotaExhausted = false
                        exhaustedDialogDismissedOnce = false
                        dlg.dismiss()
                        toast(if (isFa) "✅ سرویس شما فعال است؛ اکنون می‌توانید متصل شوید!" else "✅ Service is active!")
                    } else {
                        isEnabled = true
                        text = if (isFa) "↻ بررسی مجدد" else "↻ Re-check"
                        toast(if (isFa) "سرویس هنوز تمدید نشده است" else "Subscription is still expired")
                    }
                }
            }
        }
        val closeBtn = TextView(this).apply {
            text = if (isFa) "بستن" else "Close"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            background = makeRoundedBox(if (isLight) "#F1F5F9" else "#1B2038", borderCol, 12f)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                exhaustedDialogDismissedOnce = true
                dlg.dismiss()
            }
        }
        bottomRow.addView(recheckBtn)
        bottomRow.addView(closeBtn)
        card.addView(bottomRow)

        activeServiceExhaustedDialog = dlg
        dlg.show()
    }

    private fun showMultiplierConfirmDialog(profile: ServerProfile, onConfirmed: () -> Unit) {
        if (isFinishing || isDestroyed) return
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        val mult = kotlin.math.round(profile.trafficMultiplier * 100.0) / 100.0
        val multRaw = if (mult == kotlin.math.floor(mult)) "${mult.toInt()}" else String.format(Locale.US, "%.2f", mult).trimEnd('0').trimEnd('.')
        val multLoc = com.seyyedvpn.client.model.UiDigitLocalizer.digits(multRaw)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(if (isLight) "#FFFFFF" else "#12172D", "#F59E0B", 24f)
            setPadding(dp(20f), dp(20f), dp(20f), dp(18f))
        }
        card.addView(makeLabel("${multRaw}x", 18f, "#FBBF24", bold = true).apply {
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox("#24F59E0B", "#66FBBF24", 99f)
            layoutParams = LinearLayout.LayoutParams(dp(58f), dp(58f)).apply { bottomMargin = dp(12f) }
        })
        card.addView(makeLabel(
            if (isFa) "توجه: سرور با ضریب مصرف $multLoc برابر (${multRaw}x)" else "High-Multiplier Server (${multRaw}x)",
            15.8f, txtPrimary, bold = true
        ).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        })
        card.addView(makeLabel(
            if (isFa) "سرور «${profile.name}» دارای ضریب مصرف $multLoc برابر است؛ یعنی به ازای هر ۱ گیگابایت مصرف، $multLoc گیگابایت از حجم بسته شما محاسبه می‌شود.\nآیا اتصال به این سرویس را تایید می‌کنید؟"
            else "Server '${profile.name}' has a ${multRaw}x traffic multiplier (every 1 GB counts as ${multRaw} GB from your package).\nDo you confirm connecting?",
            12.2f, txtSecondary
        ).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setLineSpacing(dpF(3.5f), 1f)
            setPadding(dp(4f), dp(8f), dp(4f), dp(16f))
        })

        val wrapper = FrameLayout(this).apply {
            setPadding(dp(18f), dp(12f), dp(18f), dp(12f))
            addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dlg = AlertDialog.Builder(this).setView(wrapper).create()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val okBtn = TextView(this).apply {
            text = if (isFa) "✅ تایید اتصال" else "✅ Confirm & Connect"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            background = makeAccentGradient(13f)
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f).apply { marginEnd = dp(8f) }
            setOnClickListener {
                dlg.dismiss()
                onConfirmed()
            }
        }
        val cancelBtn = TextView(this).apply {
            text = if (isFa) "انصراف" else "Cancel"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            background = makeRoundedBox(if (isLight) "#F1F5F9" else "#1B2038", borderCol, 13f)
            setPadding(dp(10f), dp(11f), dp(10f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f)
            setOnClickListener { dlg.dismiss() }
        }
        btnRow.addView(okBtn)
        btnRow.addView(cancelBtn)
        card.addView(btnRow)
        dlg.show()
    }

    private fun triggerImmediatePowerVisualStart(target: ServerProfile?) {
        optimisticPreLaunchActive = true
        if (::powerButtonView.isInitialized) {
            powerButtonView.triggerTouchBurst(turningOn = true)
            powerButtonView.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        }
        playPowerSwitchSound(turningOn = true)
        val hint = if (settings.language == "fa") "در حال راه‌اندازی هسته..." else "Starting core..."
        VpnStateBus.update {
            it.copy(
                state = TunnelState.CONNECTING,
                activeServerId = target?.id ?: it.activeServerId,
                activeServerName = target?.name ?: it.activeServerName,
                connectingHint = hint,
                lastError = ""
            )
        }
    }

    private fun onPowerButtonClicked() {
        if (latestSnapshot.state == TunnelState.CONNECTED) {
            val sel = selectedProfile
            if (sel != null && latestSnapshot.activeServerId.isNotBlank() && sel.id != latestSnapshot.activeServerId) {
                uiScope.launch {
                    ensureFreshParsedProfiles()
                    val refreshed = ServerProfile.findMatching(allProfiles, sel) ?: sel
                    requestAndStartVpn(refreshed, fromPowerButton = true)
                }
                return
            }
            optimisticPreLaunchActive = false
            if (::powerButtonView.isInitialized) {
                powerButtonView.triggerTouchBurst(turningOn = false)
                powerButtonView.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            }
            playPowerSwitchSound(turningOn = false)
            stopVpnService()
            return
        }
        if (latestSnapshot.state == TunnelState.CONNECTING) {
            optimisticPreLaunchActive = false
            if (::powerButtonView.isInitialized) {
                powerButtonView.triggerTouchBurst(turningOn = false)
                powerButtonView.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            }
            playPowerSwitchSound(turningOn = false)
            stopVpnService()
            return
        }
        val (exhausted, exhMsg) = isCurrentAccountExhausted()
        if (exhausted) {
            if (::powerButtonView.isInitialized) powerButtonView.triggerTouchBurst(turningOn = false)
            showServiceExhaustedDialog(exhMsg)
            return
        }
        if (allProfiles.isEmpty()) {
            if (::powerButtonView.isInitialized) powerButtonView.triggerTouchBurst(turningOn = false)
            toast(if (settings.language == "fa") "ابتدا اشتراک خود را همگام‌سازی کنید" else "Sync account first")
            return
        }
        if (settings.smartAutoBest) {
            triggerImmediatePowerVisualStart(selectedProfile)
            uiScope.launch {
                ensureFreshParsedProfiles()
                requestAndStartSmartAutoVpn()
            }
            return
        }
        if (selectedProfile == null) selectedProfile = visibleProfiles.firstOrNull() ?: allProfiles.firstOrNull()
        val p = selectedProfile ?: run { toast("Sync account first"); return }
        requestAndStartVpn(p, fromPowerButton = true)
    }

    private fun requestAndStartVpn(
        profile: ServerProfile,
        returningFromApn: Boolean = false,
        fromPowerButton: Boolean = false,
        skipMultiplierConfirm: Boolean = false
    ) {
        val (exhausted, exhMsg) = isCurrentAccountExhausted()
        if (exhausted) {
            if (fromPowerButton && ::powerButtonView.isInitialized) {
                powerButtonView.triggerTouchBurst(turningOn = false)
            }
            showServiceExhaustedDialog(exhMsg)
            return
        }

        val alreadyOnSame = (latestSnapshot.state == TunnelState.CONNECTED ||
            (latestSnapshot.state == TunnelState.CONNECTING && !optimisticPreLaunchActive)) &&
            latestSnapshot.activeServerId == profile.id

        if (!skipMultiplierConfirm && !returningFromApn && !alreadyOnSame && profile.trafficMultiplier > 1.001) {
            showMultiplierConfirmDialog(profile) {
                requestAndStartVpn(
                    profile = profile,
                    returningFromApn = false,
                    fromPowerButton = fromPowerButton,
                    skipMultiplierConfirm = true
                )
            }
            return
        }

        if (fromPowerButton) {
            triggerImmediatePowerVisualStart(profile)
        }

        uiScope.launch {
            ensureFreshParsedProfiles()
            val refreshed = ServerProfile.findMatching(allProfiles, profile) ?: profile
            checkApnBeforeConnect(refreshed.id, listOf(refreshed), returningFromApn) {
                startVpnForProfile(refreshed)
            }
        }
    }

    private fun startVpnForProfile(profile: ServerProfile) {
        pendingSmartAutoLaunch = false
        selectedProfile = profile
        settings.selectedServerId = profile.id
        storage.saveSettings(settings)
        updateActiveHeroCard()

        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            @Suppress("DEPRECATION")
            startActivityForResult(prepareIntent, REQ_VPN_PERMISSION)
        } else {
            optimisticPreLaunchActive = false
            launchVpnService(profile.id)
        }
    }

    private fun requestAndStartSmartAutoVpn(returningFromApn: Boolean = false) {
        val (exhausted, exhMsg) = isCurrentAccountExhausted()
        if (exhausted) {
            optimisticPreLaunchActive = false
            VpnStateBus.update { it.copy(state = TunnelState.DISCONNECTED, connectingHint = "") }
            showServiceExhaustedDialog(exhMsg)
            return
        }
        checkApnBeforeConnect(SeyyedVpnService.SERVER_ID_SMART_AUTO, allProfiles.toList(), returningFromApn) {
            optimisticPreLaunchActive = false
            startSmartAutoVpn()
        }
    }

    private fun checkApnBeforeConnect(
        serverId: String,
        profiles: List<ServerProfile>,
        returningFromApn: Boolean,
        connect: () -> Unit
    ) {
        val isRealTunnelActive = latestSnapshot.state == TunnelState.CONNECTED ||
            (latestSnapshot.state == TunnelState.CONNECTING && !optimisticPreLaunchActive)
        if (isRealTunnelActive) {
            if (!returningFromApn) connect()
            return
        }
        apnCheckJob?.cancel()
        apnCheckJob = uiScope.launch {
            if (returningFromApn) {
                // Saving an APN can temporarily tear down the cellular connection.
                delay(1800)
            }
            val needsApn = Ipv6ApnPreflight.needsSetup(
                internetProviderLookup.connectivity, profiles.map { it.address }
            )
            val snapState = VpnStateBus.snapshot.value.state
            val blockedByRunningTunnel = snapState == TunnelState.CONNECTED ||
                (snapState == TunnelState.CONNECTING && !optimisticPreLaunchActive)
            if (isFinishing || isDestroyed || blockedByRunningTunnel) return@launch
            if (needsApn && returningFromApn) {
                optimisticPreLaunchActive = false
                VpnStateBus.update { it.copy(state = TunnelState.DISCONNECTED, connectingHint = "") }
                toast(if (settings.language == "fa") "دیتای سیم‌کارت هنوز مسیر IPv6 ندارد. تنظیم APN را بررسی کنید." else
                    "Mobile data still has no IPv6 route. Check the APN setting.")
            } else if (needsApn) {
                optimisticPreLaunchActive = false
                VpnStateBus.update { it.copy(state = TunnelState.DISCONNECTED, connectingHint = "") }
                showApnGuide(serverId)
            } else {
                connect()
            }
        }
    }

    private fun showApnGuide(serverId: String) {
        val fa = settings.language == "fa"
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (fa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(bgCardElevated, borderCol, 22f)
            setPadding(dp(18f), dp(18f), dp(18f), dp(16f))
        }
        card.addView(makeLabel(if (fa) "فعال‌سازی IPv6 سیم‌کارت" else "Enable IPv6 for mobile data",
            16f, txtPrimary, bold = true))

        val instructions = if (fa) {
            "در تنظیمات گوشی به اتصالات، سپس شبکه‌های تلفن همراه و «نام‌های نقطه دسترسی» بروید. " +
                "APN سیم‌کارت اینترنت را باز کنید. " +
                "گزینهٔ APN protocol را روی IPv4/IPv6 بگذارید، ذخیره کنید و به Seyyed برگردید."
        } else {
            "In phone settings, go to Connections, Mobile networks, then Access Point Names. " +
                "Choose the APN for your data SIM. " +
                "Set APN protocol to IPv4/IPv6, save it, then return to Seyyed."
        }
        card.addView(makeLabel(instructions, 13f, txtSecondary).apply {
            setLineSpacing(dpF(4f), 1f)
            setPadding(0, dp(8f), 0, dp(14f))
        })

        val scroll = ScrollView(this).apply {
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            addView(card, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dialog = AlertDialog.Builder(this).setView(scroll).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val openApn = makeLabel(if (fa) "باز کردن تنظیمات APN" else "Open APN settings",
            13f, "#FFFFFF", bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48f)
            background = makeAccentGradient(13f)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            setOnClickListener {
                dialog.dismiss()
                openApnSettings(serverId, phoneSettingsOnly = false)
            }
        }
        card.addView(openApn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val openPhone = makeLabel(if (fa) "تنظیمات گوشی" else "Phone settings", 13f, txtPrimary, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48f)
            background = makeRoundedBox(bgInput, borderCol, 13f)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            setOnClickListener {
                dialog.dismiss()
                openApnSettings(serverId, phoneSettingsOnly = true)
            }
        }
        card.addView(openPhone, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
        })
        dialog.setOnShowListener { animateDialogCardEntrance(card) }
        dialog.show()
    }

    private fun openApnSettings(serverId: String, phoneSettingsOnly: Boolean) {
        val actions = if (phoneSettingsOnly) {
            listOf(Settings.ACTION_SETTINGS)
        } else {
            listOf(Settings.ACTION_APN_SETTINGS, Settings.ACTION_DATA_ROAMING_SETTINGS, Settings.ACTION_SETTINGS)
        }

        openingApnSettingsJob?.cancel()
        openingApnSettingsJob = uiScope.launch {
            pendingApnServerId = serverId
            apnSettingsLeftApp = false
            for (action in actions) {
                apnSettingsOpenedAt = android.os.SystemClock.elapsedRealtime()
                try {
                    val intent = Intent(action)
                    if (action == Settings.ACTION_APN_SETTINGS) {
                        val activeSubId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            SubscriptionManager.getActiveDataSubscriptionId()
                        } else {
                            SubscriptionManager.INVALID_SUBSCRIPTION_ID
                        }
                        val subId = if (activeSubId >= 0) activeSubId else SubscriptionManager.getDefaultDataSubscriptionId()
                        if (subId >= 0) {
                            // AOSP Settings versions use different extras to select the APN's SIM.
                            intent.putExtra("sub_id", subId)
                            intent.putExtra("android.telephony.extra.SUBSCRIPTION_ID", subId)
                        }
                    }
                    startActivity(intent)
                } catch (_: android.content.ActivityNotFoundException) {
                    continue
                } catch (_: SecurityException) {
                    continue
                }

                delay(900)
                // Some Settings handlers accept the intent but immediately close or never appear.
                if (apnSettingsLeftApp || pendingApnServerId == null) return@launch
            }
            pendingApnServerId = null
            toast(if (settings.language == "fa") {
                "در تنظیمات گوشی «نام‌های نقطه دسترسی» را جست‌وجو کنید."
            } else {
                "Search your phone settings for Access Point Names."
            })
            showApnGuide(serverId)
        }
    }

    private fun resumeApnConnection() {
        val serverId = pendingApnServerId ?: return
        if (!apnSettingsLeftApp) return
        apnSettingsLeftApp = false
        if (android.os.SystemClock.elapsedRealtime() - apnSettingsOpenedAt < 650) return

        pendingApnServerId = null
        openingApnSettingsJob?.cancel()
        if (serverId == SeyyedVpnService.SERVER_ID_SMART_AUTO) {
            requestAndStartSmartAutoVpn(returningFromApn = true)
        } else {
            allProfiles.firstOrNull { it.id == serverId }?.let {
                requestAndStartVpn(it, returningFromApn = true)
            }
        }
    }

    private fun startSmartAutoVpn() {
        pendingSmartAutoLaunch = true
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            @Suppress("DEPRECATION")
            startActivityForResult(prepareIntent, REQ_VPN_PERMISSION)
        } else {
            pendingSmartAutoLaunch = false
            launchVpnService(SeyyedVpnService.SERVER_ID_SMART_AUTO)
        }
    }

    private fun notifyServiceSmartAutoRefresh() {
        if (latestSnapshot.state == TunnelState.DISCONNECTED) return
        try {
            startService(Intent(this, SeyyedVpnService::class.java).apply {
                action = SeyyedVpnService.ACTION_SMART_REFRESH
            })
        } catch (_: Exception) {
        }
    }

    private fun updateSmartAutoBestUi() {
        if (!::homeAutoBestBadge.isInitialized) return
        val on = settings.smartAutoBest
        val isLight = settings.isLightTheme

        homeAutoBestBadge.text = T("SmartAutoBadge")
        homeAutoBestBadge.visibility = if (on) View.VISIBLE else View.GONE

        if (!::smartAutoBestCard.isInitialized) return
        smartAutoToggleText.text = if (on) T("SmartAutoActivePill") else T("SmartAutoOffPill")

        val lp = smartAutoSwitchKnob.layoutParams as FrameLayout.LayoutParams
        if (on) {
            smartAutoBestCard.background = makeRoundedBox(if (isLight) "#ECFDF5" else "#1610B981", "#4CD08A", 15f)
            smartAutoIconOrb.background = makeRoundedBox("#2810B981", "#8810B981", 12f)
            smartAutoTogglePill.background = makeRoundedBox("#2210B981", "#6610B981", 10f)
            smartAutoToggleText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (isLight) "#059669" else "#4CD08A"))
            smartAutoSwitchTrack.background = makeRoundedBox("#22C55E", "#22C55E", 8f)
            smartAutoSwitchKnob.background = makeCircle("#FFFFFF")
            lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        } else {
            smartAutoBestCard.background = makeRoundedBox(bgCardElevated, "#55818CF8", 15f)
            smartAutoIconOrb.background = makeRoundedBox("#1F818CF8", "#55818CF8", 12f)
            smartAutoTogglePill.background = makeRoundedBox(bgInput, borderCol, 10f)
            smartAutoToggleText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
            smartAutoSwitchTrack.background = makeRoundedBox("#223354", "#223354", 8f)
            smartAutoSwitchKnob.background = makeCircle("#CBD5E1")
            lp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        smartAutoSwitchKnob.layoutParams = lp
        if (::homeSmartValueText.isInitialized) {
            val isFa = settings.language == "fa"
            homeSmartValueText.text = if (on) {
                if (isFa) "روشن • خودکار" else "On • Auto"
            } else {
                if (isFa) "خاموش" else "Off"
            }
            homeSmartValueText.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (on) accentEmerald else txtMuted))
            homeSmartValueText.typeface = if (on) AppFonts.bold(this) else AppFonts.regular(this)
        }
        if (::homeSmartCard.isInitialized) {
            homeSmartCard.background = makeRoundedBox(
                if (on) (if (isLight) "#ECFDF5" else "#122620") else bgCard,
                if (on) accentEmerald else borderCol,
                16f
            )
        }
        updateMobileForestSmartSwitch()
    }

    private fun disableSmartAutoFromHomeBadge() {
        settings.smartAutoBest = false
        storage.saveSettings(settings)
        updateSmartAutoBestUi()
        updateActiveHeroCard()
        notifyServiceSmartAutoRefresh()
        toast(
            if (settings.language == "fa") "اتصال هوشمند خودکار غیرفعال شد"
            else "Smart Auto-Best disabled"
        )
    }

    private fun toggleSmartAutoSwitchOnly() {
        val next = !settings.smartAutoBest
        settings.smartAutoBest = next
        storage.saveSettings(settings)
        updateSmartAutoBestUi()
        updateActiveHeroCard()
        notifyServiceSmartAutoRefresh()

        val isFa = settings.language == "fa"
        if (next) {
            toast(
                if (isFa) "⚡ اتصال هوشمند فعال شد (پایش خودکار قطعی و بهترین سرعت)"
                else "⚡ Smart Auto-Best enabled (Auto-failover & speed optimizer)"
            )
        } else {
            toast(if (isFa) "اتصال هوشمند خودکار غیرفعال شد" else "Smart Auto-Best disabled")
        }
    }

    private fun onSmartAutoBestCardClicked() {
        settings.smartAutoBest = true
        storage.saveSettings(settings)
        updateSmartAutoBestUi()
        updateActiveHeroCard()
        closeServersSheetAnimated()

        if (latestSnapshot.state == TunnelState.CONNECTED) {
            notifyServiceSmartAutoRefresh()
            toast(
                if (settings.language == "fa") "⚡ پایش هوشمند فعال شد؛ در حال بررسی وجود لینک سریع‌تر..."
                else "⚡ Smart Auto-Best active; checking for faster link..."
            )
        } else if (latestSnapshot.state == TunnelState.DISCONNECTED || latestSnapshot.state == TunnelState.ERROR) {
            if (allProfiles.isEmpty()) {
                toast(if (settings.language == "fa") "ابتدا اشتراک خود را همگام‌سازی کنید" else "Sync account first")
                return
            }
            uiScope.launch {
                ensureFreshParsedProfiles()
                requestAndStartSmartAutoVpn()
            }
        }
    }

    private var pendingReceiptCallback: ((android.net.Uri?) -> Unit)? = null
    private val REQ_SHOP_RECEIPT = 4912

    private fun openInAppShop(mode: String, initialIdentifier: String = "") {
        com.seyyedvpn.client.ui.ShopSheetManager(
            activity = this,
            apiBaseUrl = "https://api.itcenter.blog",
            isFa = settings.language == "fa",
            isLight = settings.isLightTheme,
            sessionTokenProvider = { vault.sessionToken },
            onPickReceiptImage = { cb ->
                pendingReceiptCallback = cb
                try {
                    val i = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*" }
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent.createChooser(i, "انتخاب تصویر رسید"), REQ_SHOP_RECEIPT)
                } catch (_: Exception) {
                    pendingReceiptCallback = null
                    cb(null)
                }
            },
            onRenewSuccess = {
                serverReportedQuotaExhausted = false
                exhaustedDialogDismissedOnce = false
                activeServiceExhaustedDialog?.dismiss()
                activeServiceExhaustedDialog = null
                toast(if (settings.language == "fa") "🎉 اشتراک شما تمدید و همگام‌سازی شد!" else "🎉 Subscription renewed!")
                uiScope.launch {
                    syncAccountSilent(notifyUser = false, forceFresh = true)
                }
            },
            onNewAccountSuccess = { username, password ->
                setLoginModeUi("signin", 1)
                loginUserInput.setText(username)
                loginPassInput.setText(password)
                loginSubmitBtn.performClick()
            },
            deviceIdProvider = { settings.deviceId },
            onPreLoginRenewSuccess = { loginUsername, rawIdentifier, hasAppCredentials ->
                loginErrorText.visibility = View.GONE
                if (hasAppCredentials && loginUsername.isNotBlank()) {
                    setLoginModeUi("signin", 1)
                    loginUserInput.setText(loginUsername)
                    if (loginPassInput.text.toString().isNotBlank()) {
                        loginSubmitBtn.performClick()
                    } else {
                        loginHintText.text = if (settings.language == "fa") {
                            "🎉 بسته اکانت «$loginUsername» با موفقیت تمدید و فعال شد! رمز عبور خود را بزنید تا وارد شوید."
                        } else {
                            "🎉 Account '$loginUsername' renewed! Enter your password to sign in."
                        }
                        loginHintText.visibility = View.VISIBLE
                        loginPassInput.requestFocus()
                    }
                } else {
                    setLoginModeUi("signup", 1)
                    if (rawIdentifier.contains("/sub/", ignoreCase = true) || rawIdentifier.startsWith("http", ignoreCase = true)) {
                        loginSubUrlInput.setText(rawIdentifier)
                    }
                    loginHintText.text = if (settings.language == "fa") {
                        "🎉 لینک اشتراک شما تمدید و فعال شد! یک نام کاربری و رمز عبور انتخاب کنید تا وارد اپ شوید."
                    } else {
                        "🎉 Subscription link renewed! Choose a username and password to sign in."
                    }
                    loginHintText.visibility = View.VISIBLE
                    loginUserInput.requestFocus()
                }
            }
        ).open(mode, initialIdentifier)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SHOP_RECEIPT) {
            val cb = pendingReceiptCallback
            pendingReceiptCallback = null
            cb?.invoke(if (resultCode == RESULT_OK) data?.data else null)
            return
        }
        if (requestCode == REQ_VPN_PERMISSION) {
            optimisticPreLaunchActive = false
            if (resultCode == RESULT_OK) {
                if (pendingSmartAutoLaunch) {
                    pendingSmartAutoLaunch = false
                    launchVpnService(SeyyedVpnService.SERVER_ID_SMART_AUTO)
                } else {
                    selectedProfile?.let { launchVpnService(it.id) }
                }
            } else {
                val denyErr = if (settings.language == "fa") {
                    "✕ مجوز ساخت تونل VPN تایید نشد (احتمال فعال بودن فیلترشکن دیگر در حالت Always-On)"
                } else {
                    "✕ VPN permission denied (check if another Always-On VPN is active)"
                }
                VpnStateBus.update {
                    it.copy(
                        state = TunnelState.ERROR,
                        connectingHint = "",
                        lastError = denyErr,
                        smartSwitchNotice = denyErr
                    )
                }
            }
        }
    }

    private fun launchVpnService(serverId: String) {
        val intent = Intent(this, SeyyedVpnService::class.java).apply {
            action = SeyyedVpnService.ACTION_CONNECT
            putExtra(SeyyedVpnService.EXTRA_SERVER_ID, serverId)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
    }

    private fun stopVpnService() {
        startService(Intent(this, SeyyedVpnService::class.java).apply { action = SeyyedVpnService.ACTION_DISCONNECT })
    }

    private fun verifyActiveTunnelBackground() {
        uiScope.launch {
            delay(900L)
            if (latestSnapshot.state != TunnelState.CONNECTED) return@launch
            val activeSrv = allProfiles.firstOrNull { it.id == latestSnapshot.activeServerId } ?: selectedProfile
            val delayMs = withContext(Dispatchers.IO) { SeyyedVpnService.measureActiveDelayMs() }
            if (delayMs > 0) {
                activeSrv?.latencyMs = delayMs.toInt()
                updateActiveHeroCard()
                serverAdapter.notifyDataSetChanged()
            }
            val exitIp = NetworkTester.fetchPublicIp(viaLocalHttpProxy = true)
            if (!exitIp.startsWith("---")) { publicIp = exitIp; updateIpText() }
        }
    }

    private fun verifyActiveTunnelNow() {
        if (latestSnapshot.state != TunnelState.CONNECTED) return
        uiScope.launch {
            val delayMs = withContext(Dispatchers.IO) { SeyyedVpnService.measureActiveDelayMs() }
            val exitIp = NetworkTester.fetchPublicIp(viaLocalHttpProxy = true)
            if (!exitIp.startsWith("---")) { publicIp = exitIp; updateIpText() }
            if (delayMs > 0) toast("OK: $delayMs ms • IP: $publicIp") else toast("Timeout")
        }
    }

    private fun toggleBypassIranQuick() {
        settings.bypassIran = !settings.bypassIran
        storage.saveSettings(settings)
        updateBypassSwitchUi()
        val isFa = settings.language == "fa"
        toast(
            if (settings.bypassIran) {
                if (isFa) "✓ عبور مستقیم ایران فعال شد (تمامی دامنه‌ها و آی‌پی‌های ایران مستقیم)"
                else "✓ Direct Iran Bypass enabled (All Iranian domains & IPs direct)"
            } else {
                if (isFa) "عبور مستقیم ایران غیرفعال شد (عبور کل ترافیک از VPN)"
                else "Direct Iran Bypass disabled (All traffic routed via VPN)"
            }
        )
        if ((latestSnapshot.state == TunnelState.CONNECTED || latestSnapshot.state == TunnelState.CONNECTING) && selectedProfile != null) {
            val targetId = latestSnapshot.activeServerId.ifBlank { selectedProfile!!.id }
            launchVpnService(targetId)
        }
    }

    private fun openAndroidSystemKillSwitch() {
        try {
            toast("Enable Always-on VPN & Block connections without VPN for Seyyed")
            startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
        } catch (_: Exception) {}
    }

    // ==================== PING ALL, BEST LINK & INDIVIDUAL / BATCH SPEED TEST ====================

    private suspend fun ensureFreshParsedProfiles() {
        if (initialSyncJob?.isActive == true) {
            try { initialSyncJob?.join() } catch (_: Exception) {}
        }
        if (vault.sessionToken.isNotBlank() &&
            vault.accountProfiles.any {
                (it.protocol == "vless" && (it.method == "auto" || it.method == "none") && it.security == "none") ||
                (it.method.startsWith("mlkem", ignoreCase = true) && it.network != "tcp-http")
            }) {
            syncAccountSilent(notifyUser = false)
        }
        if (vault.externalSubs.isNotEmpty() &&
            vault.externalProfiles.any { it.method.startsWith("mlkem", ignoreCase = true) && it.network != "tcp-http" }) {
            refreshExternalSubsSilent(notifyUser = false)
        }
    }

    private fun pingAllAndSort() {
        if (allProfiles.isEmpty()) return
        serverAdapter.notifyDataSetChanged()
        toast(if (settings.language == "fa") "در حال سنجش پینگ واقعی همه سرورها..." else "Measuring Real Delay (HTTP 204)...")
        uiScope.launch {
            ensureFreshParsedProfiles()
            NetworkTester.pingAll(allProfiles, settings) { serverAdapter.notifyDataSetChanged() }
            reportAnonymousIspProbes(allProfiles, force = true)
            allProfiles.sortBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
            refreshVisibleServers()
            updateActiveHeroCard()
        }
    }

    private fun connectBestByPing() {
        if (allProfiles.isEmpty()) return
        val isFa = settings.language == "fa"
        bestPingBtn.isEnabled = false
        bestSpeedBtn.isEnabled = false
        bestPingBtn.text = if (isFa) "⏳ تست پینگ جدید..." else "⏳ Fresh Ping..."
        uiScope.launch {
            try {
                speedTestJob?.cancel()
                isBatchSpeedRunning = false
                ensureFreshParsedProfiles()

                // Always clear old cached latency values and measure 100% fresh Real Delay (HTTP 204)
                allProfiles.forEach { it.latencyMs = -2 }
                serverAdapter.notifyDataSetChanged()
                toast(if (isFa) "در حال سنجش پینگ جدید تمام سرورها..." else "Measuring fresh latency across all servers...")

                NetworkTester.pingAll(allProfiles, settings) { serverAdapter.notifyDataSetChanged() }
                reportAnonymousIspProbes(allProfiles, force = true)

                allProfiles.sortBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
                refreshVisibleServers()

                val best = allProfiles.filter { it.latencyMs > 0 }.minByOrNull { it.latencyMs }
                if (best == null) {
                    toast(if (isFa) "هیچ سروری پاسخ پینگ نداد؛ اینترنت خود را بررسی کنید" else "No server responded to ping; check your connection")
                    return@launch
                }

                toast(
                    if (isFa) "⚡ بهترین پینگ جدید: ${best.name} (${best.latencyMs} ms)"
                    else "⚡ New Best Ping: ${best.name} (${best.latencyMs} ms)"
                )
                closeServersSheetAnimated()
                requestAndStartVpn(best)
            } finally {
                bestPingBtn.text = T("BestPingBtn")
                bestPingBtn.isEnabled = true
                bestSpeedBtn.isEnabled = true
            }
        }
    }

    private fun connectBestBySpeed() {
        if (allProfiles.isEmpty()) return
        val isFa = settings.language == "fa"
        bestSpeedBtn.isEnabled = false
        bestPingBtn.isEnabled = false
        bestSpeedBtn.text = if (isFa) "⏳ تست سرعت جدید..." else "⏳ Fresh Speed..."
        uiScope.launch {
            try {
                speedTestJob?.cancel()
                isBatchSpeedRunning = false
                ensureFreshParsedProfiles()

                // Step 1: Always clear ALL old cached speeds & pings so stale measurements can never win
                allProfiles.forEach {
                    it.downMBps = 0.0
                    it.upMBps = 0.0
                    it.jitterMs = -1
                    it.latencyMs = -2
                }
                serverAdapter.notifyDataSetChanged()

                inlineSpeedBanner.visibility = View.VISIBLE
                inlineSpeedBar.progress = 12
                inlineSpeedText.text = if (isFa) {
                    "مرحله ۱/۲: سنجش پینگ جدید برای یافتن سرورهای آنلاین..."
                } else {
                    "Step 1/2: Fresh ping scan to find live candidates..."
                }
                toast(inlineSpeedText.text.toString())

                NetworkTester.pingAll(allProfiles, settings) { serverAdapter.notifyDataSetChanged() }
                reportAnonymousIspProbes(allProfiles, force = true)
                allProfiles.sortBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
                refreshVisibleServers()

                // Step 2: Fresh live speed test on top 4 responsive servers
                val topCandidates = allProfiles
                    .filter { it.latencyMs > 0 }
                    .sortedBy { it.latencyMs }
                    .take(4)
                    .ifEmpty { allProfiles.take(3) }

                for ((idx, srv) in topCandidates.withIndex()) {
                    srv.isSpeedTesting = true
                    serverAdapter.notifyDataSetChanged()
                    val prefix = "[${idx + 1}/${topCandidates.size}] "
                    inlineSpeedText.text = "$prefix${srv.name} — ${T("SpeedPingPhase")}"
                    inlineSpeedBar.progress = 15 + ((idx * 85) / topCandidates.size.coerceAtLeast(1))
                    val reuseActive = (latestSnapshot.state == TunnelState.CONNECTED && latestSnapshot.activeServerId == srv.id)
                    try {
                        NetworkTester.runSpeedTest(srv, settings, reuseActive) { phase, dl, ul ->
                            srv.downMBps = kotlin.math.round(dl * 10.0) / 10.0
                            srv.upMBps = kotlin.math.round(ul * 10.0) / 10.0
                            inlineSpeedText.text = when (phase) {
                                "ping" -> "$prefix${srv.name}: ${srv.latencyText} (Jitter ${srv.jitterText})"
                                "down" -> String.format(Locale.US, "%s%s: ↓ %.1f MB/s", prefix, srv.name, dl)
                                else -> String.format(Locale.US, "%s%s: ↓ %.1f ↑ %.1f MB/s", prefix, srv.name, dl, ul)
                            }
                            serverAdapter.notifyDataSetChanged()
                        }
                    } finally {
                        srv.isSpeedTesting = false
                        serverAdapter.notifyDataSetChanged()
                    }
                }
                inlineSpeedBar.progress = 100
                inlineSpeedBanner.visibility = View.GONE

                val bestSpeed = topCandidates
                    .filter { it.downMBps > 0.0 || it.upMBps > 0.0 }
                    .sortedWith(
                        compareByDescending<ServerProfile> { it.downMBps }
                            .thenByDescending { it.upMBps }
                            .thenBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
                    )
                    .firstOrNull()
                    ?: topCandidates.firstOrNull { it.latencyMs > 0 }

                if (bestSpeed == null) {
                    toast(if (isFa) "تست سرعت ناموفق بود؛ سروری در دسترس نیست" else "Speed test found no reachable server")
                    return@launch
                }

                allProfiles.sortWith(
                    compareByDescending<ServerProfile> { it.downMBps }
                        .thenByDescending { it.upMBps }
                        .thenBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
                )
                refreshVisibleServers()

                toast(
                    String.format(
                        Locale.US,
                        if (isFa) "🚀 بهترین سرعت جدید: %s (↓ %.1f MB/s)"
                        else "🚀 New Best Speed: %s (↓ %.1f MB/s)",
                        bestSpeed.name,
                        bestSpeed.downMBps
                    )
                )
                closeServersSheetAnimated()
                requestAndStartVpn(bestSpeed)
            } finally {
                inlineSpeedBanner.visibility = View.GONE
                bestSpeedBtn.text = T("BestSpeedBtn")
                bestSpeedBtn.isEnabled = true
                bestPingBtn.isEnabled = true
            }
        }
    }

    private fun runSingleRowSpeedTest(target: ServerProfile) {
        showSpeedTestDialog(autoStartTarget = target)
    }

    // ==================== KINETIC SIDE NAVIGATION DRAWER & MODALS ====================

    private fun cleanNavTitleText(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        val sp = s.indexOf(' ')
        if (sp in 1..3 && !s[0].isLetterOrDigit()) {
            return s.substring(sp + 1).trim()
        }
        return s
    }

    private inner class DrawerVectorIconView(
        context: Context,
        private val kind: String,
        private val colorHex: String
    ) : View(context) {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val col = com.seyyedvpn.client.ThemeRemap.pc(colorHex)
            strokePaint.color = col
            strokePaint.strokeWidth = dp(1.75f).toFloat()
            fillPaint.color = col

            val sx = w / 24f
            val sy = h / 24f

            when (kind) {
                "home" -> {
                    path.reset()
                    path.moveTo(12f * sx, 2.5f * sy)
                    path.lineTo(4.5f * sx, 6f * sy)
                    path.lineTo(4.5f * sx, 12f * sy)
                    path.cubicTo(4.5f * sx, 17f * sy, 7.6f * sx, 20.8f * sy, 12f * sx, 22f * sy)
                    path.cubicTo(16.4f * sx, 20.8f * sy, 19.5f * sx, 17f * sy, 19.5f * sx, 12f * sy)
                    path.lineTo(19.5f * sx, 6f * sy)
                    path.close()
                    strokePaint.strokeWidth = dp(1.7f).toFloat()
                    canvas.drawPath(path, strokePaint)

                    path.reset()
                    path.moveTo(13f * sx, 7.2f * sy)
                    path.lineTo(9.4f * sx, 12.6f * sy)
                    path.lineTo(12.1f * sx, 12.6f * sy)
                    path.lineTo(11f * sx, 17.2f * sy)
                    path.lineTo(14.8f * sx, 11.7f * sy)
                    path.lineTo(12.1f * sx, 11.7f * sy)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
                "servers" -> {
                    val cx = 12f * sx
                    val cy = 12f * sy
                    val r = 8.6f * minOf(sx, sy)
                    canvas.drawCircle(cx, cy, r, strokePaint)
                    canvas.drawOval(RectF(cx - r * 0.52f, cy - r, cx + r * 0.52f, cy + r), strokePaint)
                    canvas.drawLine(cx - r, cy, cx + r, cy, strokePaint)
                }
                "ai" -> {
                    path.reset()
                    path.moveTo(12f * sx, 2f * sy)
                    path.lineTo(14.7f * sx, 9.3f * sy)
                    path.lineTo(22f * sx, 12f * sy)
                    path.lineTo(14.7f * sx, 14.7f * sy)
                    path.lineTo(12f * sx, 22f * sy)
                    path.lineTo(9.3f * sx, 14.7f * sy)
                    path.lineTo(2f * sx, 12f * sy)
                    path.lineTo(9.3f * sx, 9.3f * sy)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
                "usage" -> {
                    val rad = dp(1.3f).toFloat()
                    canvas.drawRoundRect(RectF(4.2f * sx, 12.5f * sy, 8.2f * sx, 20f * sy), rad, rad, fillPaint)
                    canvas.drawRoundRect(RectF(10f * sx, 5f * sy, 14f * sx, 20f * sy), rad, rad, fillPaint)
                    canvas.drawRoundRect(RectF(15.8f * sx, 8.8f * sy, 19.8f * sx, 20f * sy), rad, rad, fillPaint)
                }
                "subusers" -> {
                    canvas.drawCircle(9.2f * sx, 7.6f * sy, 3.2f * minOf(sx, sy), fillPaint)
                    path.reset()
                    path.moveTo(3.2f * sx, 19.2f * sy)
                    path.cubicTo(3.2f * sx, 15.3f * sy, 5.9f * sx, 13.4f * sy, 9.2f * sx, 13.4f * sy)
                    path.cubicTo(12.5f * sx, 13.4f * sy, 15.2f * sx, 15.3f * sy, 15.2f * sx, 19.2f * sy)
                    path.close()
                    canvas.drawPath(path, fillPaint)

                    canvas.drawCircle(16.8f * sx, 8.6f * sy, 2.4f * minOf(sx, sy), fillPaint)
                    path.reset()
                    path.moveTo(15.8f * sx, 13.8f * sy)
                    path.cubicTo(18.4f * sx, 14.1f * sy, 20.6f * sx, 15.8f * sy, 20.6f * sx, 19.2f * sy)
                    path.lineTo(16.6f * sx, 19.2f * sy)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
                "extsubs" -> {
                    canvas.drawCircle(5.5f * sx, 18.5f * sy, 2.1f * minOf(sx, sy), fillPaint)
                    canvas.drawArc(RectF(-3.5f * sx, 9.5f * sy, 14.5f * sx, 27.5f * sy), 270f, 90f, false, strokePaint)
                    canvas.drawArc(RectF(-9.5f * sx, 3.5f * sy, 20.5f * sx, 33.5f * sy), 270f, 90f, false, strokePaint)
                }
                "speed" -> {
                    canvas.drawArc(RectF(3.2f * sx, 5f * sy, 20.8f * sx, 22.6f * sy), 180f, 180f, false, strokePaint)
                    canvas.drawLine(12f * sx, 14.5f * sy, 16.8f * sx, 8.8f * sy, strokePaint)
                    canvas.drawCircle(12f * sx, 14.5f * sy, 1.8f * minOf(sx, sy), fillPaint)
                }
                "tunapps" -> {
                    val rad = dp(1.6f).toFloat()
                    canvas.drawRoundRect(RectF(3.6f * sx, 3.6f * sy, 10.4f * sx, 10.4f * sy), rad, rad, fillPaint)
                    canvas.drawRoundRect(RectF(13.6f * sx, 3.6f * sy, 20.4f * sx, 10.4f * sy), rad, rad, fillPaint)
                    canvas.drawRoundRect(RectF(3.6f * sx, 13.6f * sy, 10.4f * sx, 20.4f * sy), rad, rad, fillPaint)
                    canvas.drawRoundRect(RectF(13.6f * sx, 13.6f * sy, 20.4f * sx, 20.4f * sy), rad, rad, fillPaint)
                }
                "lanshare" -> {
                    canvas.drawArc(RectF(3.0f * sx, 5.2f * sy, 21.0f * sx, 23.2f * sy), 215f, 110f, false, strokePaint)
                    canvas.drawArc(RectF(6.5f * sx, 8.8f * sy, 17.5f * sx, 19.8f * sy), 215f, 110f, false, strokePaint)
                    canvas.drawCircle(12f * sx, 17.2f * sy, 1.8f * minOf(sx, sy), fillPaint)
                }
                "logs" -> {
                    path.reset()
                    path.moveTo(2.5f * sx, 12f * sy)
                    path.lineTo(6.8f * sx, 12f * sy)
                    path.lineTo(9.5f * sx, 5.2f * sy)
                    path.lineTo(13.8f * sx, 18.8f * sy)
                    path.lineTo(16.8f * sx, 12f * sy)
                    path.lineTo(21.5f * sx, 12f * sy)
                    canvas.drawPath(path, strokePaint)
                }
                "settings" -> {
                    canvas.drawLine(3.5f * sx, 6.5f * sy, 20.5f * sx, 6.5f * sy, strokePaint)
                    canvas.drawLine(3.5f * sx, 12f * sy, 20.5f * sx, 12f * sy, strokePaint)
                    canvas.drawLine(3.5f * sx, 17.5f * sy, 20.5f * sx, 17.5f * sy, strokePaint)
                    canvas.drawLine(8.5f * sx, 4.3f * sy, 8.5f * sx, 8.7f * sy, strokePaint)
                    canvas.drawLine(15.8f * sx, 9.8f * sy, 15.8f * sx, 14.2f * sy, strokePaint)
                    canvas.drawLine(10.2f * sx, 15.3f * sy, 10.2f * sx, 19.7f * sy, strokePaint)
                }
                "tutorial" -> {
                    path.reset()
                    path.moveTo(3.5f * sx, 5.5f * sy)
                    path.cubicTo(6.5f * sx, 4.4f * sy, 9.6f * sx, 4.8f * sy, 12f * sx, 6.8f * sy)
                    path.cubicTo(14.4f * sx, 4.8f * sy, 17.5f * sx, 4.4f * sy, 20.5f * sx, 5.5f * sy)
                    path.lineTo(20.5f * sx, 18.6f * sy)
                    path.cubicTo(17.5f * sx, 17.6f * sy, 14.4f * sx, 18f * sy, 12f * sx, 19.8f * sy)
                    path.cubicTo(9.6f * sx, 18f * sy, 6.5f * sx, 17.6f * sy, 3.5f * sx, 18.6f * sy)
                    path.close()
                    canvas.drawPath(path, strokePaint)
                    canvas.drawLine(12f * sx, 6.8f * sy, 12f * sx, 19.8f * sy, strokePaint)
                }
                "radar" -> {
                    canvas.drawCircle(12f * sx, 12f * sy, 2.2f * sx, fillPaint)
                    val r1 = RectF(6.5f * sx, 6.5f * sy, 17.5f * sx, 17.5f * sy)
                    val r2 = RectF(3.2f * sx, 3.2f * sy, 20.8f * sx, 20.8f * sy)
                    canvas.drawArc(r1, -55f, 110f, false, strokePaint)
                    canvas.drawArc(r1, 125f, 110f, false, strokePaint)
                    canvas.drawArc(r2, -55f, 110f, false, strokePaint)
                    canvas.drawArc(r2, 125f, 110f, false, strokePaint)
                }
            }
        }
    }

    private fun buildSideDrawerOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        drawerBackdropView = View(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(if (settings.isLightTheme) "#880F172A" else "#D806080E"))
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setOnClickListener { closeSideNavigationDrawer(animated = true) }
        }
        overlay.addView(drawerBackdropView)

        val screenW = resources.displayMetrics.widthPixels
        val drawerW = minOf(dp(296f), (screenW * 0.85f).toInt())

        drawerSheetCard = FrameLayout(this).apply {
            background = makeRoundedBox(bgCard, "#4D818CF8", 22f)
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            elevation = dp(18f).toFloat()
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(drawerW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT).apply {
                setMargins(dp(10f), dp(10f), dp(10f), dp(10f))
            }
        }

        // Interactive leftward swipe-to-dismiss gesture on the drawer sheet
        var touchDownX = 0f
        var touchDownY = 0f
        var swipingDrawer = false
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        drawerSheetCard.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchDownX = ev.rawX
                    touchDownY = ev.rawY
                    swipingDrawer = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - touchDownX
                    val dy = ev.rawY - touchDownY
                    if (!swipingDrawer && dx < -slop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f) {
                        swipingDrawer = true
                    }
                    if (swipingDrawer) {
                        val clamped = dx.coerceAtMost(0f)
                        drawerSheetCard.translationX = clamped
                        val progress = (1f - kotlin.math.abs(clamped) / drawerW.toFloat()).coerceIn(0.15f, 1f)
                        drawerBackdropView.alpha = progress
                        true
                    } else false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (swipingDrawer) {
                        val dx = ev.rawX - touchDownX
                        swipingDrawer = false
                        if (dx < -dp(62f)) {
                            closeSideNavigationDrawer(animated = true)
                        } else {
                            drawerSheetCard.animate()
                                .translationX(0f)
                                .setDuration(170L)
                                .setInterpolator(DecelerateInterpolator(1.5f))
                                .start()
                            drawerBackdropView.animate().alpha(1f).setDuration(170L).start()
                        }
                        true
                    } else false
                }
                else -> false
            }
        }

        overlay.addView(drawerSheetCard)
        return overlay
    }

    private fun populateSideDrawerContent(): List<View> {
        drawerSheetCard.removeAllViews()
        val isFa = settings.language == "fa"
        val light = settings.isLightTheme
        val cascadeViews = ArrayList<View>()

        drawerSheetCard.background = makeRoundedBox(bgCard, "#4D818CF8", 22f)
        drawerBackdropView.setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(if (light) "#7A0F172A" else "#DC06080E"))

        // Top Ambient Aurora Wash
        val auroraWash = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    com.seyyedvpn.client.ThemeRemap.pc("#2B6D4AFF"),
                    com.seyyedvpn.client.ThemeRemap.pc("#1438BDF8"),
                    Color.TRANSPARENT
                )
            )
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(128f), Gravity.TOP)
        }
        drawerSheetCard.addView(auroraWash)

        val innerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(13f), dp(12f), dp(13f), dp(11f))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // ROW 0: Brand Header + Rich Account Identity Card
        val hdrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(2f), 0, dp(2f), dp(10f))
            }
        }
        val logoWrap = FrameLayout(this).apply {
            background = makeRoundedBox("#226D4AFF", "#66818CF8", 11f)
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f)).apply {
                marginEnd = dp(9f)
            }
        }
        logoWrap.addView(ImageView(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setImageResource(R.drawable.seyyed_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })
        hdrRow.addView(logoWrap)

        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val brandWordRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        brandWordRow.addView(makeLabel("SEYYED", 13.8f, txtPrimary, bold = true))
        brandWordRow.addView(makeLabel("VPN", 13.8f, "#818CF8", bold = true))
        brandCol.addView(brandWordRow)

        val verNameStr = BackendApi.getInstalledVersionName(this)
        val verCodeStr = BackendApi.getInstalledVersionCode(this).toString()
        val verInfo = if (isFa) {
            "نسخه ${com.seyyedvpn.client.model.UiDigitLocalizer.digits(verNameStr)} (${com.seyyedvpn.client.model.UiDigitLocalizer.digits(verCodeStr)})"
        } else {
            "\u200Ev$verNameStr ($verCodeStr)\u200E"
        }
        brandCol.addView(makeLabel("${T("MenuTitle")} • $verInfo", 9.6f, txtMuted, bold = true))
        hdrRow.addView(brandCol)

        hdrRow.addView(makeChip("✕", bgInput, borderCol, txtSecondary).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(dp(30f), dp(30f))
            setOnClickListener { closeSideNavigationDrawer(animated = true) }
        })
        innerCol.addView(hdrRow)

        // ROW 1: Categorized Borderless Modern Navigation List inside ScrollView (App Tools & Settings Only)
        val navScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val navCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        fun makeSecHeader(title: String, topDp: Float = 2f): TextView {
            return makeLabel(title, 9.3f, txtMuted, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(dp(6f), dp(topDp), dp(6f), dp(4f))
                }
            }
        }

        fun addNavRow(
            iconKind: String,
            orbBgHex: String,
            orbBorderHex: String,
            iconColorHex: String,
            title: String,
            active: Boolean = false,
            badgeText: String? = null,
            badgeBgHex: String = "#1C38BDF8",
            badgeBorderHex: String = "#4038BDF8",
            badgeFgHex: String = "#38BDF8",
            onClick: () -> Unit
        ) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (active) makeAccentGradient(12f) else makeRoundedBox("#00000000", "#00000000", 12f)
                setPadding(dp(8f), dp(5.5f), dp(8f), dp(5.5f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(2.5f)
                }
                setOnClickListener {
                    closeSideNavigationDrawer(animated = false)
                    onClick()
                }
            }

            if (active) {
                row.addView(View(this).apply {
                    background = makeRoundedBox("#FFFFFF", "#FFFFFF", 2f)
                    layoutParams = LinearLayout.LayoutParams(dp(3.5f), dp(18f)).apply {
                        marginEnd = dp(6f)
                    }
                })
            }

            val orb = FrameLayout(this).apply {
                background = makeRoundedBox(
                    if (active) "#2EFFFFFF" else orbBgHex,
                    if (active) "#66FFFFFF" else orbBorderHex,
                    9f
                )
                layoutParams = LinearLayout.LayoutParams(dp(30f), dp(30f)).apply {
                    marginEnd = dp(9f)
                }
            }
            orb.addView(DrawerVectorIconView(this, iconKind, if (active) "#FFFFFF" else iconColorHex).apply {
                layoutParams = FrameLayout.LayoutParams(dp(15f), dp(15f), Gravity.CENTER)
            })
            row.addView(orb)

            row.addView(makeLabel(title, 11.8f, if (active) "#FFFFFF" else txtPrimary, bold = active).apply {
                if (!active) typeface = AppFonts.regular(this@MainActivity)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })

            if (!badgeText.isNullOrBlank()) {
                row.addView(makeLabel(badgeText, 8.9f, badgeFgHex, bold = true).apply {
                    typeface = metricTypeface()
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    background = makeRoundedBox(badgeBgHex, badgeBorderHex, 6f)
                    setPadding(dp(5.5f), dp(1.5f), dp(5.5f), dp(1.5f))
                })
            } else if (!active) {
                row.addView(makeLabel(if (isFa) "‹" else "›", 13f, txtMuted, bold = true).apply {
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    alpha = 0.6f
                    setPadding(dp(4f), 0, dp(2f), 0)
                })
            }

            navCol.addView(row)
            cascadeViews.add(row)
        }

        val sec1 = makeSecHeader(if (isFa) "ناوبری اصلی" else "MAIN NAVIGATION", topDp = 2f)
        navCol.addView(sec1)
        cascadeViews.add(sec1)

        val isVpnLive = latestSnapshot.state == TunnelState.CONNECTED
        addNavRow(
            iconKind = "home",
            orbBgHex = "#22818CF8",
            orbBorderHex = "#48818CF8",
            iconColorHex = "#818CF8",
            title = if (isFa) "صفحه اصلی اتصال" else "Home Connection",
            active = (currentScreen == "Home"),
            badgeText = if (isVpnLive) (if (isFa) "● متصل" else "● LIVE") else null,
            badgeBgHex = if (currentScreen == "Home") "#33000000" else "#202ACC8A",
            badgeBorderHex = if (currentScreen == "Home") "#66FFFFFF" else "#482ACC8A",
            badgeFgHex = if (currentScreen == "Home") "#6EE7B7" else (if (light) "#059669" else "#34D399")
        ) { navigateToScreenAnimated("Home") }

        addNavRow(
            iconKind = "servers",
            orbBgHex = "#2038BDF8",
            orbBorderHex = "#4838BDF8",
            iconColorHex = "#38BDF8",
            title = cleanNavTitleText(T("MenuServers")),
            active = (currentScreen == "Servers"),
            badgeText = com.seyyedvpn.client.model.UiDigitLocalizer.digits(allProfiles.size.toString()),
            badgeBgHex = "#1C38BDF8",
            badgeBorderHex = "#4038BDF8",
            badgeFgHex = if (currentScreen == "Servers") "#FFFFFF" else (if (light) "#0284C7" else "#7DD3FC")
        ) { navigateToScreenAnimated("Servers") }

        addNavRow(
            iconKind = "ai",
            orbBgHex = "#202ACC8A",
            orbBorderHex = "#482ACC8A",
            iconColorHex = "#10B981",
            title = cleanNavTitleText(T("MenuAiRadar")),
            active = (currentScreen == "AiRadar"),
            badgeText = "AI",
            badgeBgHex = "#1E2ACC8A",
            badgeBorderHex = "#442ACC8A",
            badgeFgHex = if (currentScreen == "AiRadar") "#FFFFFF" else (if (light) "#059669" else "#6EE7B7")
        ) {
            val activeSrv = allProfiles.firstOrNull { it.id == latestSnapshot.activeServerId } ?: selectedProfile ?: allProfiles.firstOrNull()
            openAiRadarForProfile(activeSrv, autoStart = false, returnScreen = "Home")
        }

        addNavRow(
            iconKind = "usage",
            orbBgHex = "#22FFA640",
            orbBorderHex = "#4DFFA640",
            iconColorHex = "#F97316",
            title = cleanNavTitleText(T("MenuUsage")),
            active = (currentScreen == "Usage")
        ) { navigateToScreenAnimated("Usage") }

        addNavRow(
            iconKind = "extsubs",
            orbBgHex = "#2060A5FA",
            orbBorderHex = "#4860A5FA",
            iconColorHex = "#3B82F6",
            title = cleanNavTitleText(T("MenuExtSubs")),
            active = (currentScreen == "Subs")
        ) { navigateToScreenAnimated("Subs") }

        // Divider + Section 2: Tools & System
        navCol.addView(View(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(borderCol))
            alpha = 0.65f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
                setMargins(dp(6f), dp(5f), dp(6f), dp(5f))
            }
        })
        val sec2 = makeSecHeader(if (isFa) "ابزارها و سامانه" else "TOOLS & SYSTEM", topDp = 0f)
        navCol.addView(sec2)
        cascadeViews.add(sec2)

        val directAppsCnt = com.seyyedvpn.client.core.TunProcessMonitor.countBypassedApps(this, settings)
        val tunAppsBadge = if (directAppsCnt > 0) {
            com.seyyedvpn.client.model.UiDigitLocalizer.digits(directAppsCnt.toString())
        } else "TUN"
        addNavRow(
            iconKind = "tunapps",
            orbBgHex = "#2010B981",
            orbBorderHex = "#4810B981",
            iconColorHex = "#10B981",
            title = cleanNavTitleText(T("MenuTunApps")),
            active = (currentScreen == "TunApps"),
            badgeText = tunAppsBadge,
            badgeBgHex = "#1E10B981",
            badgeBorderHex = "#4410B981",
            badgeFgHex = if (currentScreen == "TunApps") "#FFFFFF" else (if (light) "#059669" else "#34D399")
        ) { navigateToScreenAnimated("TunApps") }

        val lanBadgeTxt = if (settings.lanShareEnabled) (if (isFa) "فعال" else "ON") else "LAN"
        addNavRow(
            iconKind = "lanshare",
            orbBgHex = "#2038BDF8",
            orbBorderHex = "#4838BDF8",
            iconColorHex = "#38BDF8",
            title = cleanNavTitleText(T("MenuLanShare")),
            active = (currentScreen == "LanShare"),
            badgeText = lanBadgeTxt,
            badgeBgHex = if (settings.lanShareEnabled) "#2010B981" else "#1C38BDF8",
            badgeBorderHex = if (settings.lanShareEnabled) "#4D10B981" else "#4038BDF8",
            badgeFgHex = if (currentScreen == "LanShare") "#FFFFFF" else if (settings.lanShareEnabled) (if (light) "#047857" else "#6EE7B7") else (if (light) "#0284C7" else "#7DD3FC")
        ) { navigateToScreenAnimated("LanShare") }

        addNavRow(
            iconKind = "speed",
            orbBgHex = "#2022D3EE",
            orbBorderHex = "#4522D3EE",
            iconColorHex = "#06B6D4",
            title = cleanNavTitleText(T("MenuSpeed")),
            active = (currentScreen == "SpeedTest")
        ) { navigateToScreenAnimated("SpeedTest") }

        val radarOnline = latestRouteRadar?.totalOnline ?: 0
        val radarBadge = if (radarOnline > 0) com.seyyedvpn.client.model.UiDigitLocalizer.digits("$radarOnline") else null
        addNavRow(
            iconKind = "radar",
            orbBgHex = "#2010B981",
            orbBorderHex = "#4810B981",
            iconColorHex = "#34D399",
            title = if (isFa) "وضعیت اتصال اینترنت من" else "My Internet Status",
            active = (currentScreen == "InternetStatus"),
            badgeText = radarBadge,
            badgeBgHex = "#1E10B981",
            badgeBorderHex = "#4410B981",
            badgeFgHex = if (currentScreen == "InternetStatus") "#FFFFFF" else "#34D399"
        ) { navigateToScreenAnimated("InternetStatus") }

        val notifAllowed = com.seyyedvpn.client.service.SeyyedPushManager.hasNotificationPermission(this)
        addNavRow(
            iconKind = "tutorial",
            orbBgHex = "#20F59E0B",
            orbBorderHex = "#48F59E0B",
            iconColorHex = "#F59E0B",
            title = if (isFa) "اعلان‌ها و هشدار اشتراک" else "Notifications & Alerts",
            badgeText = if (notifAllowed) (if (isFa) "● فعال" else "● ON") else (if (isFa) "○ خاموش" else "○ OFF"),
            badgeBgHex = if (notifAllowed) "#2010B981" else "#20F59E0B",
            badgeBorderHex = if (notifAllowed) "#4810B981" else "#48F59E0B",
            badgeFgHex = if (notifAllowed) accentEmerald else accentAmber
        ) {
            if (notifAllowed) openAppNotificationSettings() else requestNotifPermissionIfNeeded(forcePrompt = true)
        }

        addNavRow(
            iconKind = "logs",
            orbBgHex = "#2294A3B8",
            orbBorderHex = "#4594A3B8",
            iconColorHex = "#64748B",
            title = cleanNavTitleText(T("MenuLogs")),
            active = (currentScreen == "Logs")
        ) { navigateToScreenAnimated("Logs") }

        addNavRow(
            iconKind = "settings",
            orbBgHex = "#20A78BFA",
            orbBorderHex = "#45A78BFA",
            iconColorHex = "#8B5CF6",
            title = cleanNavTitleText(T("MenuSettings"))
        ) { showSettingsDialog() }

        addNavRow(
            iconKind = "tutorial",
            orbBgHex = "#20FBBF24",
            orbBorderHex = "#45FBBF24",
            iconColorHex = "#F59E0B",
            title = cleanNavTitleText(T("MenuTutorial"))
        ) { showTutorialStep(1) }

        navScroll.addView(navCol)
        innerCol.addView(navScroll)

        // ROW 2: Pinned Footer Dock (Language + Theme + Check Update — Logout moved to User Profile)
        val footerWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        footerWrap.addView(View(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(borderCol))
            alpha = 0.7f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
                setMargins(dp(2f), dp(6f), dp(2f), dp(8f))
            }
        })
        val prefFooterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            }
        }
        prefFooterRow.addView(
            makeChip(if (isFa) "🌐 EN" else "🌐 فارسی", bgInput, borderCol, txtSecondary).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                layoutParams = LinearLayout.LayoutParams(0, dp(33f), 1f).apply { marginEnd = dp(6f) }
                setOnClickListener {
                    closeSideNavigationDrawer(animated = false)
                    settings.language = if (settings.language == "fa") "en" else "fa"
                    com.seyyedvpn.client.model.UiDigitLocalizer.isPersianUi = (settings.language == "fa")
                    storage.saveSettings(settings)
                    CountryDetector.applyCleanCountryNames(allProfiles, settings.language)
                    rebuildEntireScreen(animateCrossFade = true)
                }
            }
        )
        prefFooterRow.addView(
            makeChip(if (light) "🌙 تم تیره" else "☀ تم روشن", bgInput, borderCol, accentViolet).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                layoutParams = LinearLayout.LayoutParams(0, dp(33f), 1f)
                setOnClickListener {
                    closeSideNavigationDrawer(animated = false)
                    settings.isLightTheme = !settings.isLightTheme
                    storage.saveSettings(settings)
                    rebuildEntireScreen(animateCrossFade = true)
                }
            }
        )
        footerWrap.addView(prefFooterRow)
        footerWrap.addView(TextView(this).apply {
            text = if (isFa) "🎨 سبک ظاهری برنامه" else "🎨 App visual style"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtMuted))
            typeface = AppFonts.bold(this@MainActivity)
            gravity = Gravity.CENTER
            setPadding(0, dp(2f), 0, dp(5f))
        })
        val styleSwatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        val currentNormalizedStyle = com.seyyedvpn.client.ThemeRemap.normalizeKey(settings.uiStyle)
        listOf(
            "forest" to listOf("#126A53", "#34D399"),
            "obsidian" to listOf("#7C3AED", "#A78BFA"),
            "gold" to listOf("#F59E0B", "#B45309"),
            "ocean" to listOf("#0284C7", "#38BDF8"),
            "crimson" to listOf("#E11D48", "#FB7185")
        ).forEach { (styleKey, swCols) ->
            val styleOn = currentNormalizedStyle == styleKey
            styleSwatchRow.addView(View(this).apply {
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(android.graphics.Color.parseColor(swCols[0]), android.graphics.Color.parseColor(swCols[1]))
                ).apply {
                    cornerRadius = dp(99f).toFloat()
                    setStroke(dp(if (styleOn) 2.6f else 1f), android.graphics.Color.parseColor(if (styleOn) "#FFFFFF" else "#66FFFFFF"))
                }
                layoutParams = LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { marginStart = dp(5f); marginEnd = dp(5f) }
                setOnClickListener {
                    if (currentNormalizedStyle != styleKey) {
                        closeSideNavigationDrawer(animated = false)
                        settings.uiStyle = styleKey
                        com.seyyedvpn.client.ThemeRemap.style = styleKey
                        storage.saveSettings(settings)
                        rebuildEntireScreen(animateCrossFade = true)
                    }
                }
            })
        }
        footerWrap.addView(styleSwatchRow)
        footerWrap.addView(
            makeChip(
                if (isFa) "↻ بررسی آپدیت برنامه" else "↻ Check App Update",
                if (light) "#1610B981" else "#142ACC8A",
                if (light) "#34D399" else "#4834D399",
                if (light) "#059669" else "#6EE7B7"
            ).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(35f))
                setOnClickListener {
                    closeSideNavigationDrawer(animated = true)
                    manualCheckForUpdate()
                }
            }
        )
        innerCol.addView(footerWrap)
        cascadeViews.add(footerWrap)

        drawerSheetCard.addView(innerCol)
        return cascadeViews
    }

    private fun openSideNavigationDrawer() {
        if (!::drawerOverlay.isInitialized) return
        val cascadeTargets = populateSideDrawerContent()
        isDrawerOpen = true

        drawerOverlay.visibility = View.VISIBLE
        drawerBackdropView.animate().cancel()
        drawerSheetCard.animate().cancel()
        mainContentStack.animate().cancel()

        drawerBackdropView.alpha = 0f
        drawerBackdropView.animate()
            .alpha(1f)
            .setDuration(215L)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()

        mainContentStack.animate()
            .scaleX(0.972f)
            .scaleY(0.972f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()

        drawerSheetCard.translationX = -dp(315f).toFloat()
        drawerSheetCard.scaleX = 0.985f
        drawerSheetCard.scaleY = 0.985f
        drawerSheetCard.animate()
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(285L)
            .setInterpolator(OvershootInterpolator(0.55f))
            .start()

        val itemEase = DecelerateInterpolator(1.6f)
        for ((idx, item) in cascadeTargets.withIndex()) {
            item.animate().cancel()
            item.alpha = 0f
            item.translationX = -dp(16f).toFloat()
            item.animate()
                .alpha(1f)
                .translationX(0f)
                .setStartDelay(22L + idx * 16L)
                .setDuration(205L)
                .setInterpolator(itemEase)
                .start()
        }
    }

    private fun closeSideNavigationDrawer(animated: Boolean = true) {
        if (!::drawerOverlay.isInitialized) return
        isDrawerOpen = false
        drawerBackdropView.animate().cancel()
        drawerSheetCard.animate().cancel()
        mainContentStack.animate().cancel()

        if (!animated || drawerOverlay.visibility != View.VISIBLE) {
            mainContentStack.scaleX = 1f
            mainContentStack.scaleY = 1f
            drawerBackdropView.alpha = 0f
            drawerSheetCard.translationX = 0f
            drawerSheetCard.scaleX = 1f
            drawerSheetCard.scaleY = 1f
            drawerOverlay.visibility = View.GONE
            return
        }

        mainContentStack.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(195L)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()

        drawerBackdropView.animate()
            .alpha(0f)
            .setDuration(180L)
            .start()

        drawerSheetCard.animate()
            .translationX(-dp(310f).toFloat())
            .scaleX(0.985f)
            .scaleY(0.985f)
            .setDuration(180L)
            .setInterpolator(AccelerateInterpolator(1.3f))
            .withEndAction {
                if (!isDrawerOpen) {
                    drawerOverlay.visibility = View.GONE
                    drawerSheetCard.translationX = 0f
                    drawerSheetCard.scaleX = 1f
                    drawerSheetCard.scaleY = 1f
                }
            }
            .start()
    }

    private var isCheckingUpdateManual = false

    private fun manualCheckForUpdate() {
        if (isCheckingUpdateManual) return
        val isFa = settings.language == "fa"
        isCheckingUpdateManual = true
        toast(if (isFa) "در حال بررسی بروزرسانی..." else "Checking for updates...")
        uiScope.launch {
            try {
                val upd = BackendApi.checkUpdate(this@MainActivity, vpnTunnelConnected = latestSnapshot.state == TunnelState.CONNECTED)
                if (upd == null) {
                    toast(
                        if (isFa) "خطا در ارتباط با سرور آپدیت؛ اینترنت خود را بررسی کنید"
                        else "Could not reach update server; check your connection"
                    )
                    return@launch
                }
                showAnnouncementIfNew(upd.announcements)
                if (upd.hasUpdate) {
                    showUpdateModal(upd)
                } else {
                    val curVer = BackendApi.getInstalledVersionName(this@MainActivity)
                    toast(
                        if (isFa) "✓ برنامه شما به آخرین نسخه (v$curVer) بروز است"
                        else "✓ You are on the latest version (v$curVer)"
                    )
                }
            } finally {
                isCheckingUpdateManual = false
            }
        }
    }

    private fun showSpeedTestDialog(autoStartTarget: ServerProfile? = null) {
        val target0 = autoStartTarget ?: selectedProfile ?: visibleProfiles.firstOrNull() ?: allProfiles.firstOrNull()
        if (target0 == null) {
            toast(if (settings.language == "fa") "ابتدا یک سرور انتخاب کنید" else "Select a server first")
            return
        }
        val isFa = settings.language == "fa"

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(bgCard, "#6D4AFF", 24f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        }

        val hdrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(11f))
        }
        hdrRow.addView(makeLabel(T("SpeedTitle"), 14.5f, txtPrimary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val queueBadge = makeChip(if (target0.hasSpeedBadge) "TESTED" else "READY", "#226D4AFF", "#556D4AFF", "#A78BFA").apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
        }
        hdrRow.addView(queueBadge)
        container.addView(hdrRow)

        var activeTarget = target0
        val srvRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBox(bgInput, borderCol, 14f)
            setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        val targetFlag = CountryFlagView(this).apply {
            countryCode = target0.countryCode
            isCircular = true
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { marginEnd = dp(10f) }
        }
        val targetCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val targetNameView = makeLabel(target0.name, 13.5f, txtPrimary, bold = true).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val targetMetaView = makeLabel(target0.transportSummary, 10.2f, txtMuted).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        targetCol.addView(targetNameView)
        targetCol.addView(targetMetaView)
        val pickSrvChip = makeChip(if (isFa) "تغییر سرور ▾" else "Switch ▾", bgCard, borderCol, accentViolet).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
        }
        srvRow.addView(targetFlag)
        srvRow.addView(targetCol)
        srvRow.addView(pickSrvChip)
        container.addView(srvRow)

        // cc_ui_lab Radial Stage housing 180-Degree Semicircular SpeedGaugeView
        val gaugeStage = FrameLayout(this).apply {
            background = makeRoundedBox(bgInput, borderCol, 18f)
            setPadding(dp(8f), dp(8f), dp(8f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        val speedGauge = SpeedGaugeView(this).apply {
            isLightMode = settings.isLightTheme
            phase = if (target0.hasSpeedBadge) "done" else "idle"
            phaseLabel = if (target0.hasSpeedBadge) "PEAK DL" else "READY"
            layoutParams = FrameLayout.LayoutParams(dp(258f), dp(152f), Gravity.CENTER)
        }
        if (target0.hasSpeedBadge) speedGauge.setSpeedMBps(target0.downMBps)
        gaugeStage.addView(speedGauge)
        container.addView(gaugeStage)

        // 4 Equal Telemetry Tiles: Ping | Jitter | Download | Upload (100% Windows Parity!)
        val tilesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }

        val pingBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = makeRoundedBox(bgInput, "#444CD08A", 13f)
            setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.82f).apply { marginEnd = dp(5f) }
        }
        pingBox.addView(makeLabel("⚡ PING", 9.0f, txtMuted, bold = true).apply { gravity = Gravity.CENTER })
        val targetPingView = makeLabel(target0.latencyText, 12.8f, "#4CD08A", bold = true).apply {
            typeface = metricTypeface()
            gravity = Gravity.CENTER
            setPadding(0, dp(3f), 0, dp(1f))
        }
        pingBox.addView(targetPingView)
        pingBox.addView(makeLabel("Latency", 8.8f, txtMuted).apply { gravity = Gravity.CENTER })

        val jitterBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = makeRoundedBox(bgInput, "#44A78BFA", 13f)
            setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.82f).apply { marginEnd = dp(5f) }
        }
        jitterBox.addView(makeLabel("〰 ${T("JitterLabel")}", 9.0f, txtMuted, bold = true).apply { gravity = Gravity.CENTER })
        val targetJitterView = makeLabel(target0.jitterText, 12.8f, "#A78BFA", bold = true).apply {
            typeface = metricTypeface()
            gravity = Gravity.CENTER
            setPadding(0, dp(3f), 0, dp(1f))
        }
        jitterBox.addView(targetJitterView)
        jitterBox.addView(makeLabel("Stability", 8.8f, txtMuted).apply { gravity = Gravity.CENTER })

        val dlBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = makeRoundedBox(bgInput, "#4438BDF8", 13f)
            setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5f) }
        }
        dlBox.addView(makeLabel("↓ ${T("DownLabel")}", 9.0f, txtMuted, bold = true).apply { gravity = Gravity.CENTER })
        val dlValText = makeLabel(com.seyyedvpn.client.model.UiDigitLocalizer.digits(String.format(Locale.US, "%.1f MB/s", target0.downMBps)), 12.8f, "#38BDF8", bold = true).apply {
            typeface = metricTypeface()
            gravity = Gravity.CENTER
            setPadding(0, dp(3f), 0, dp(1f))
        }
        val dlSubText = makeLabel(com.seyyedvpn.client.model.UiDigitLocalizer.digits(String.format(Locale.US, "%.1f Mbps", target0.downMBps * 8.0)), 8.8f, txtMuted).apply {
            typeface = metricTypeface()
            gravity = Gravity.CENTER
        }
        dlBox.addView(dlValText); dlBox.addView(dlSubText)

        val ulBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = makeRoundedBox(bgInput, "#44FF8A00", 13f)
            setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        ulBox.addView(makeLabel("↑ ${T("UpLabel")}", 9.0f, txtMuted, bold = true).apply { gravity = Gravity.CENTER })
        val ulValText = makeLabel(com.seyyedvpn.client.model.UiDigitLocalizer.digits(String.format(Locale.US, "%.1f MB/s", target0.upMBps)), 12.8f, "#FF9E2C", bold = true).apply {
            typeface = metricTypeface()
            gravity = Gravity.CENTER
            setPadding(0, dp(3f), 0, dp(1f))
        }
        val ulSubText = makeLabel(com.seyyedvpn.client.model.UiDigitLocalizer.digits(String.format(Locale.US, "%.1f Mbps", target0.upMBps * 8.0)), 8.8f, txtMuted).apply {
            typeface = metricTypeface()
            gravity = Gravity.CENTER
        }
        ulBox.addView(ulValText); ulBox.addView(ulSubText)

        tilesRow.addView(pingBox); tilesRow.addView(jitterBox); tilesRow.addView(dlBox); tilesRow.addView(ulBox)
        container.addView(tilesRow)

        val phaseText = makeLabel(T("SpeedIdle"), 11.2f, txtSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(5f))
        }
        container.addView(phaseText)

        val speedProg = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5f)).apply { bottomMargin = dp(12f) }
        }
        container.addView(speedProg)

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        val btnSingle = TextView(this).apply {
            text = if (isFa) "▶ شروع تست سرعت (دریافت و ارسال)" else "▶ Start Speed Test (DL & UL)"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            gravity = Gravity.CENTER
            background = makeAccentGradient(13f)
            setPadding(dp(10f), dp(11f), dp(10f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnAll = makeChip(T("SpeedAllBtn"), bgInput, "#6D4AFF", txtPrimary).apply {
            visibility = View.GONE
        }
        actionsRow.addView(btnSingle); actionsRow.addView(btnAll)
        container.addView(actionsRow)

        @Suppress("DEPRECATION")
        val dlg = AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setView(container)
            .setCancelable(true)
            .create()

        val closeBtn = makeChip(T("BtnClose"), bgInput, borderCol, txtMuted).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                speedTestJob?.cancel()
                dlg.dismiss()
            }
        }
        container.addView(closeBtn)

        var modalRunning = false

        fun updateGaugeUi(dl: Double, ul: Double) {
            dlValText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits(String.format(Locale.US, "%.1f MB/s", dl))
            dlSubText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits(String.format(Locale.US, "%.1f Mbps", dl * 8.0))
            ulValText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits(String.format(Locale.US, "%.1f MB/s", ul))
            ulSubText.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits(String.format(Locale.US, "%.1f Mbps", ul * 8.0))
        }

        fun runModalQueue(queue: List<ServerProfile>) {
            speedTestJob?.cancel()
            modalRunning = true
            btnSingle.text = T("StopSpeed")
            btnAll.isEnabled = false
            speedTestJob = uiScope.launch {
                try {
                    ensureFreshParsedProfiles()
                    val activeQueue = queue.map { q ->
                        ServerProfile.findMatching(allProfiles, q) ?: q
                    }
                    if (activeQueue.size > 1) {
                        activeQueue.forEach {
                            it.downMBps = 0.0
                            it.upMBps = 0.0
                            it.jitterMs = -1
                        }
                        serverAdapter.notifyDataSetChanged()
                    }
                    for ((idx, srv) in activeQueue.withIndex()) {
                        if (activeQueue.size > 1 && srv.latencyMs == 0) {
                            // Skip already-known dead/Timeout servers in batch mode
                            continue
                        }
                        srv.isSpeedTesting = true
                        serverAdapter.notifyDataSetChanged()
                        val prefix = if (queue.size > 1) "[${idx + 1}/${queue.size}] " else ""
                        targetFlag.countryCode = srv.countryCode
                        targetNameView.text = srv.name
                        targetMetaView.text = srv.transportSummary
                        targetPingView.text = srv.latencyText
                        targetJitterView.text = srv.jitterText
                        queueBadge.text = if (queue.size > 1) "${idx + 1}/${queue.size}" else "TESTING"
                        updateGaugeUi(0.0, 0.0)
                        speedGauge.resetScale()
                        speedGauge.phase = "ping"
                        speedGauge.phaseLabel = "PING & JITTER"
                        phaseText.text = prefix + T("SpeedPingPhase")
                        speedProg.progress = 8

                        try {
                            val reuseActive = (latestSnapshot.state == TunnelState.CONNECTED && latestSnapshot.activeServerId == srv.id)
                            NetworkTester.runSpeedTest(srv, settings, reuseActive) { phase, dl, ul ->
                                targetPingView.text = srv.latencyText
                                targetJitterView.text = srv.jitterText
                                updateGaugeUi(dl, ul)
                                when (phase) {
                                    "ping" -> {
                                        speedGauge.phase = "ping"
                                        speedGauge.phaseLabel = if (srv.latencyMs > 0) "${srv.latencyMs} ms • J ${srv.jitterText}" else "PING & JITTER"
                                        speedGauge.setSpeedMBps(0.0)
                                        phaseText.text = prefix + T("SpeedPingPhase")
                                        speedProg.progress = 16
                                    }
                                    "down" -> {
                                        speedGauge.phase = "down"
                                        speedGauge.phaseLabel = "↓ DOWNLOAD"
                                        speedGauge.setSpeedMBps(dl)
                                        phaseText.text = prefix + T("SpeedDownPhase")
                                        speedProg.progress = (20 + dl * 3.0).toInt().coerceAtMost(56)
                                    }
                                    "up" -> {
                                        speedGauge.phase = "up"
                                        speedGauge.phaseLabel = "↑ UPLOAD"
                                        speedGauge.setSpeedMBps(ul)
                                        phaseText.text = prefix + T("SpeedUpPhase")
                                        speedProg.progress = (58 + ul * 5.0).toInt().coerceAtMost(95)
                                    }
                                    "done" -> {
                                        speedGauge.phase = "done"
                                        speedGauge.phaseLabel = "✓ PEAK DL"
                                        speedGauge.setSpeedMBps(dl)
                                        queueBadge.text = "DONE ✓"
                                        phaseText.text = prefix + T("SpeedDonePhase")
                                        speedProg.progress = 100
                                    }
                                }
                                serverAdapter.notifyDataSetChanged()
                            }
                            serverAdapter.notifyDataSetChanged()
                            updateActiveHeroCard()
                        } finally {
                            srv.isSpeedTesting = false
                            serverAdapter.notifyDataSetChanged()
                        }
                    }
                    if (queue.size > 1) {
                        allProfiles.sortWith(
                            compareByDescending<ServerProfile> { it.downMBps }
                                .thenBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
                        )
                        refreshVisibleServers()
                    }
                    speedProg.progress = 100
                    phaseText.text = T("SpeedDonePhase")
                } catch (_: CancellationException) {
                    speedGauge.phase = "idle"
                    speedGauge.phaseLabel = "STOPPED"
                    speedGauge.setSpeedMBps(0.0)
                    queueBadge.text = "IDLE"
                    phaseText.text = T("SpeedIdle")
                    speedProg.progress = 0
                } finally {
                    queue.forEach { it.isSpeedTesting = false }
                    modalRunning = false
                    btnSingle.text = if (isFa) "▶ شروع تست سرعت (دریافت و ارسال)" else "▶ Start Speed Test (DL & UL)"
                    btnAll.isEnabled = true
                    serverAdapter.notifyDataSetChanged()
                }
            }
        }

        srvRow.setOnClickListener {
            if (modalRunning || allProfiles.isEmpty()) return@setOnClickListener
            val names = allProfiles.map { srv ->
                val pTxt = if (srv.latencyMs > 0) " (${srv.latencyMs} ms)" else ""
                "${srv.name}$pTxt"
            }.toTypedArray()
            @Suppress("DEPRECATION")
            AlertDialog.Builder(
                this,
                if (settings.isLightTheme) AlertDialog.THEME_DEVICE_DEFAULT_LIGHT else AlertDialog.THEME_DEVICE_DEFAULT_DARK
            )
                .setTitle(if (isFa) "انتخاب سرور برای تست سرعت" else "Select Server to Test")
                .setItems(names) { _, which ->
                    val chosen = allProfiles.getOrNull(which) ?: return@setItems
                    activeTarget = chosen
                    targetFlag.countryCode = chosen.countryCode
                    targetNameView.text = chosen.name
                    targetMetaView.text = chosen.transportSummary
                    targetPingView.text = chosen.latencyText
                    targetJitterView.text = chosen.jitterText
                    updateGaugeUi(chosen.downMBps, chosen.upMBps)
                }
                .show()
        }

        btnSingle.setOnClickListener {
            if (modalRunning) speedTestJob?.cancel() else runModalQueue(listOf(activeTarget))
        }
        btnAll.setOnClickListener {
            val all = allProfiles.sortedBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
            if (all.isNotEmpty()) runModalQueue(all)
        }
        dlg.setOnDismissListener { speedTestJob?.cancel() }
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.show()
        animateDialogCardEntrance(container)

        if (autoStartTarget != null) {
            runModalQueue(listOf(autoStartTarget))
        }
    }

    private fun showSettingsDialog() {
        val isFa = settings.language == "fa"
        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }

            val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(bgCard, if (settings.isLightTheme) borderCol else "#558B5CF6", 24f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        }

        // Custom Header Row
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14f)
            }
        }
        val titleTv = TextView(this).apply {
            text = if (isFa) "⚙ تنظیمات Seyyed" else "⚙ Seyyed Settings"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = TextView(this).apply {
            text = "✕"
            gravity = Gravity.CENTER
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = makeRoundedBox("#1C2340", "#388B5CF6", 12f)
            layoutParams = LinearLayout.LayoutParams(dp(30f), dp(30f))
            setOnClickListener { dlg.dismiss() }
        }
        header.addView(titleTv)
        header.addView(closeBtn)
        card.addView(header)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // 2-Column DNS + MTU Row
        val netRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        val dnsCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f).apply { rightMargin = dp(8f) }
        }
        dnsCol.addView(makeLabel(if (isFa) "سرور DNS" else "Remote DNS", 10.5f, "#94A3B8").apply { setPadding(dp(4f), 0, 0, dp(4f)) })
        val dnsIn = makeEdit("8.8.8.8", ltr = true).apply { setText(settings.remoteDns) }
        dnsCol.addView(dnsIn)

        val mtuCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
        }
        mtuCol.addView(makeLabel("MTU", 10.5f, "#94A3B8").apply { setPadding(dp(4f), 0, 0, dp(4f)) })
        val mtuIn = makeEdit("1400", ltr = true).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(settings.mtu.toString())
        }
        mtuCol.addView(mtuIn)
        netRow.addView(dnsCol)
        netRow.addView(mtuCol)
        box.addView(netRow)

        // Sleek glass switch rows (replaces invisible dark CheckBoxes!)
        fun makeSwitchRow(label: String, checked: Boolean): Pair<LinearLayout, android.widget.Switch> {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedBox("#141932", "#2C8B5CF6", 14f)
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8f)
                }
            }
            val tv = TextView(this).apply {
                text = label
                typeface = AppFonts.regular(this@MainActivity)
                setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            @Suppress("UseSwitchCompatOrMaterialCode")
            val sw = android.widget.Switch(this).apply {
                isChecked = checked
                thumbDrawable?.setTint(Color.WHITE)
                trackDrawable?.setTint(if (checked) com.seyyedvpn.client.ThemeRemap.pc("#8B5CF6") else com.seyyedvpn.client.ThemeRemap.pc("#334155"))
                setOnCheckedChangeListener { _, isOn ->
                    trackDrawable?.setTint(if (isOn) com.seyyedvpn.client.ThemeRemap.pc("#8B5CF6") else com.seyyedvpn.client.ThemeRemap.pc("#334155"))
                }
            }
            row.setOnClickListener { sw.toggle() }
            row.addView(tv)
            row.addView(sw)
            return row to sw
        }

        val (lanRow, lanSw) = makeSwitchRow(if (isFa) "عبور مستقیم شبکه محلی (Bypass LAN)" else "Bypass Local Network (LAN)", settings.bypassLan)
        val (irRow, irSw) = makeSwitchRow(if (isFa) "عبور مستقیم ایران (.ir) + مخفی‌سازی از بانک‌ها" else "Bypass Iran (.ir) & Banking Apps", settings.bypassIran)
        val (radarRow, radarSw) = makeSwitchRow(if (isFa) "مشارکت ناشناس در رادار وضعیت اینترنت" else "Anonymous Internet Radar Contribution", settings.radarOptIn)
        box.addView(lanRow); box.addView(irRow); box.addView(radarRow)

        val perAppBypassBtn = makeChip(
            if (isFa) "📱 مدیریت برنامه‌های عبوری (دیما، صادرات و بانک‌ها)" else "📱 Manage Bypassed Apps (Banks & IR)",
            "#1E10B981", "#10B981", "#6EE7B7"
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2f)
                bottomMargin = dp(8f)
            }
            setOnClickListener {
                dlg.dismiss()
                navigateToScreenAnimated("TunApps")
            }
        }
        box.addView(perAppBypassBtn)

        // Copy Subscription Link Button (for main accounts)
        if (vault.account?.isSubUser != true) {
            val copySubBtn = makeChip(
                if (isFa) "📋 کپی لینک اشتراک (Subscription)" else "📋 Copy Subscription Link",
                "#1E38BDF8", "#38BDF8", "#7DD3FC"
            ).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8f)
                }
                setOnClickListener {
                    val existing = vault.account?.subUrl.orEmpty().trim()
                    if (existing.isNotEmpty()) {
                        copyTextToClipboard("Seyyed Sub", existing)
                        toast(if (isFa) "لینک اشتراک کپی شد ✓" else "Subscription link copied ✓")
                    } else if (vault.sessionToken.isNotBlank()) {
                        isEnabled = false
                        uiScope.launch {
                            try {
                                val devId = vault.boundDeviceId.ifBlank { settings.deviceId }
                                val res = BackendApi.syncSession(vault.sessionToken, devId, forceFresh = false)
                                vault.account = res.account
                                storage.saveVault(vault)
                                val fresh = res.account.subUrl.trim()
                                if (fresh.isNotEmpty()) {
                                    copyTextToClipboard("Seyyed Sub", fresh)
                                    toast(if (isFa) "لینک اشتراک کپی شد ✓" else "Subscription link copied ✓")
                                } else {
                                    toast(if (isFa) "لینک اشتراک برای این حساب ثبت نشده است" else "No subscription URL available")
                                }
                            } catch (e: Exception) {
                                toast(e.message ?: "Error")
                            } finally {
                                isEnabled = true
                            }
                        }
                    }
                }
            }
            box.addView(copySubBtn)
        }

        // Change Username & Password Button
        val changeCredsBtn = makeChip(
            if (isFa) "🔐 تغییر نام کاربری و رمز عبور" else "🔐 Change Username & Password",
            "#248B5CF6", "#8B5CF6", "#DDD6FE"
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
            setOnClickListener {
                dlg.dismiss()
                showChangeCredentialsDialog()
            }
        }
        box.addView(changeCredsBtn)

        val warpLbl = makeLabel(T("WarpCustomLabel"), 11f, "#94A3B8").apply {
            setPadding(dp(4f), dp(2f), dp(4f), dp(4f))
        }
        val warpCustomIn = makeEdit("openai.com, spotify.com", ltr = true).apply {
            setText(settings.customWarpDomains)
        }
        val refreshWarpBtn = makeChip(T("WarpRefreshBtn"), "#1FF59E0B", "#F59E0B", "#FCD34D").apply {
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8f)
                bottomMargin = dp(6f)
            }
            setOnClickListener {
                isEnabled = false
                uiScope.launch {
                    try {
                        toast(if (isFa) "در حال ساخت کلید جدید WARP..." else "Registering fresh WARP key...")
                        val acc = WarpManager.ensureWarpAccount(storage, vault, forceRefresh = true)
                        toast(if (isFa) "کلید جدید WARP ثبت شد (${acc.addressV4}) ✓" else "Fresh WARP key ready (${acc.addressV4}) ✓")
                        if (latestSnapshot.state == TunnelState.CONNECTED && settings.warpMode != 0) {
                            val activeId = latestSnapshot.activeServerId.ifBlank { selectedProfile?.id.orEmpty() }
                            if (activeId.isNotBlank()) launchVpnService(activeId)
                        }
                    } catch (e: Exception) {
                        toast(e.message ?: "WARP Error")
                    } finally {
                        isEnabled = true
                    }
                }
            }
        }
        box.addView(warpLbl); box.addView(warpCustomIn); box.addView(refreshWarpBtn)
        scroll.addView(box)
        card.addView(scroll)

        // Custom Neon Footer Buttons (Save + Cancel)
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12f)
            }
        }
        val saveBtn = TextView(this).apply {
            text = if (isFa) "ذخیره تنظیمات" else "Save Changes"
            gravity = Gravity.CENTER
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(com.seyyedvpn.client.ThemeRemap.pc("#7C3AED"), com.seyyedvpn.client.ThemeRemap.pc("#A855F7"))
            ).apply { cornerRadius = dpF(14f) }
            setPadding(0, dp(11f), 0, dp(11f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply {
                if (isFa) leftMargin = dp(8f) else rightMargin = dp(8f)
            }
            setOnClickListener {
                settings.remoteDns = dnsIn.text?.toString()?.trim().orEmpty().ifBlank { "8.8.8.8" }
                settings.mtu = mtuIn.text?.toString()?.toIntOrNull()?.coerceIn(1280, 9000) ?: 1400
                settings.bypassLan = lanSw.isChecked
                settings.bypassIran = irSw.isChecked
                settings.radarOptIn = radarSw.isChecked
                settings.customWarpDomains = warpCustomIn.text?.toString()?.trim().orEmpty()
                storage.saveSettings(settings)
                updateBypassSwitchUi()
                dlg.dismiss()
                if (latestSnapshot.state == TunnelState.CONNECTED) {
                    val activeId = latestSnapshot.activeServerId.ifBlank { selectedProfile?.id.orEmpty() }
                    if (activeId.isNotBlank()) launchVpnService(activeId)
                }
            }
        }
        val cancelBtn = TextView(this).apply {
            text = if (isFa) "انصراف" else "Cancel"
            gravity = Gravity.CENTER
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = makeRoundedBox("#181E38", "#338B5CF6", 14f)
            setPadding(0, dp(11f), 0, dp(11f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
            setOnClickListener { dlg.dismiss() }
        }
        footer.addView(saveBtn)
        footer.addView(cancelBtn)
        card.addView(footer)

        dlg.setContentView(card)
        dlg.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dlg.show()
        animateDialogCardEntrance(card)
    }

    private fun copyTextToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    }

    private fun showChangeCredentialsDialog() {
        val isFa = settings.language == "fa"
        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox("#F50C1022", "#668B5CF6", 22f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        }
        card.addView(TextView(this).apply {
            text = if (isFa) "🔐 تغییر نام کاربری و رمز عبور" else "🔐 Change Username & Password"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        })

        card.addView(makeLabel(if (isFa) "رمز عبور فعلی *" else "Current Password *", 10.8f, "#94A3B8").apply { setPadding(dp(4f), 0, 0, dp(4f)) })
        val curPwIn = makeEdit(if (isFa) "رمز عبور فعلی را وارد کنید" else "Current password", ltr = true).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        card.addView(curPwIn)

        card.addView(makeLabel(if (isFa) "نام کاربری جدید (اختیاری)" else "New Username (optional)", 10.8f, "#94A3B8").apply { setPadding(dp(4f), dp(10f), 0, dp(4f)) })
        val newUserIn = makeEdit(if (isFa) "حروف انگلیسی و عدد" else "New username", ltr = true).apply {
            setText(vault.account?.appUsername.orEmpty())
        }
        card.addView(newUserIn)

        card.addView(makeLabel(if (isFa) "رمز عبور جدید (اختیاری - حداقل ۴ کاراکتر)" else "New Password (optional - 4+ chars)", 10.8f, "#94A3B8").apply { setPadding(dp(4f), dp(10f), 0, dp(4f)) })
        val newPwIn = makeEdit(if (isFa) "اگر نمی‌خواهید عوض شود خالی بگذارید" else "Leave empty to keep current", ltr = true).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        card.addView(newPwIn)

        val errTv = TextView(this).apply {
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#F87171"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8f)
            }
        }
        card.addView(errTv)

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(14f)
            }
        }
        val submitBtn = TextView(this).apply {
            text = if (isFa) "ثبت تغییرات" else "Update"
            gravity = Gravity.CENTER
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = makeAccentGradient(13f)
            setPadding(0, dp(10f), 0, dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply {
                if (isFa) leftMargin = dp(8f) else rightMargin = dp(8f)
            }
        }
        val cancelBtn = TextView(this).apply {
            text = if (isFa) "انصراف" else "Cancel"
            gravity = Gravity.CENTER
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = makeRoundedBox("#181E38", "#338B5CF6", 13f)
            setPadding(0, dp(10f), 0, dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
            setOnClickListener { dlg.dismiss() }
        }
        submitBtn.setOnClickListener {
            val curPw = curPwIn.text?.toString().orEmpty()
            val newU = newUserIn.text?.toString()?.trim().orEmpty()
            val newPw = newPwIn.text?.toString().orEmpty()
            if (curPw.isEmpty()) {
                errTv.text = if (isFa) "رمز عبور فعلی را وارد کنید" else "Enter current password"
                errTv.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (newU.isEmpty() && newPw.isEmpty()) {
                errTv.text = if (isFa) "نام کاربری یا رمز عبور جدید را وارد کنید" else "Enter new username or password"
                errTv.visibility = View.VISIBLE
                return@setOnClickListener
            }
            submitBtn.isEnabled = false
            errTv.visibility = View.GONE
            uiScope.launch {
                try {
                    val devId = vault.boundDeviceId.ifBlank { settings.deviceId }
                    val updatedUser = BackendApi.updateAccountCredentials(vault.sessionToken, devId, curPw, newU, newPw)
                    vault.account = vault.account?.copy(appUsername = updatedUser)
                    storage.saveVault(vault)
                    updateAccountPillUi()
                    toast(if (isFa) "اطلاعات حساب با موفقیت بروزرسانی شد ✓" else "Account updated ✓")
                    dlg.dismiss()
                } catch (e: Exception) {
                    errTv.text = e.message ?: "Error"
                    errTv.visibility = View.VISIBLE
                } finally {
                    submitBtn.isEnabled = true
                }
            }
        }
        footer.addView(submitBtn)
        footer.addView(cancelBtn)
        card.addView(footer)

        dlg.setContentView(card)
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.90f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
        animateDialogCardEntrance(card)
    }

    private fun showPerAppBypassPickerDialog() {
        val isFa = settings.language == "fa"
        val entries = com.seyyedvpn.client.core.IranAppBypassDetector.listInstalledAppsForPicker(this, settings)
        val customSet = com.seyyedvpn.client.core.IranAppBypassDetector.parseCsvSet(settings.customBypassPackages)
        val excludedAutoSet = com.seyyedvpn.client.core.IranAppBypassDetector.parseCsvSet(settings.excludedAutoBypassPackages)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(bgCard, "#10B981", 20f)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        }

        val hint = makeLabel(
            if (isFa) {
                "اپ‌های تیک‌خورده کاملاً از تونل VPN خارج می‌شوند تا بانک‌ها (دیما، صادرات، بلوبانک و...) اصلاً متوجه روشن بودن فیلترشکن نشوند."
            } else {
                "Checked apps bypass the VPN completely at OS level so banking apps never detect an active VPN."
            },
            11.4f,
            txtSecondary
        ).apply {
            setLineSpacing(dpF(3f), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        root.addView(hint)

        val searchIn = makeEdit(
            if (isFa) "جستجوی نام برنامه یا پکیج (مثلاً دیما، صادرات)..." else "Search app or package...",
            ltr = false
        ).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        root.addView(searchIn)

        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(330f))
            addView(listBox)
        }
        root.addView(scroll)

        fun isCheckedNow(e: com.seyyedvpn.client.core.BypassAppEntry): Boolean {
            return customSet.contains(e.packageName) ||
                (settings.bypassIran && e.isAutoIranOrBank && !excludedAutoSet.contains(e.packageName))
        }

        fun rebuildFilteredRows(qRaw: String) {
            listBox.removeAllViews()
            val q = qRaw.trim().lowercase()
            val filtered = if (q.isEmpty()) entries else entries.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
            for (item in filtered) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = makeRoundedBox(bgInput, borderCol, 11f)
                    setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(5f)
                    }
                }
                val chk = CheckBox(this).apply {
                    isChecked = isCheckedNow(item)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) {
                            excludedAutoSet.remove(item.packageName)
                            if (!item.isAutoIranOrBank || !settings.bypassIran) {
                                customSet.add(item.packageName)
                            }
                        } else {
                            customSet.remove(item.packageName)
                            if (item.isAutoIranOrBank) {
                                excludedAutoSet.add(item.packageName)
                            }
                        }
                    }
                }
                val txtCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(6f)
                        marginEnd = dp(6f)
                    }
                }
                val badge = if (item.isAutoIranOrBank) {
                    if (isFa) " • 🏦 خودکار بانک/ایرانی" else " • 🏦 Auto IR/Bank"
                } else ""
                txtCol.addView(makeLabel("${item.label}$badge", 12.2f, txtPrimary, bold = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                txtCol.addView(makeLabel(item.packageName, 10f, txtMuted).apply {
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                row.setOnClickListener { chk.isChecked = !chk.isChecked }
                row.addView(chk)
                row.addView(txtCol)
                listBox.addView(row)
            }
        }

        rebuildFilteredRows("")
        searchIn.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                rebuildFilteredRows(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val outer = FrameLayout(this).apply {
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
            addView(root)
        }

        @Suppress("DEPRECATION")
        val dlg = AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle(if (isFa) "📱 برنامه‌های عبوری مستقیم (بدون VPN)" else "📱 Direct Bypass Apps (No VPN)")
            .setView(outer)
            .setNegativeButton(if (isFa) "انصراف" else "Cancel", null)
            .setPositiveButton(if (isFa) "ذخیره و اعمال" else "Save & Apply") { _, _ ->
                settings.customBypassPackages = com.seyyedvpn.client.core.IranAppBypassDetector.toCsv(customSet)
                settings.excludedAutoBypassPackages = com.seyyedvpn.client.core.IranAppBypassDetector.toCsv(excludedAutoSet)
                storage.saveSettings(settings)
                toast(
                    if (isFa) "لیست برنامه‌های عبوری ذخیره شد ✓"
                    else "Bypassed apps updated ✓"
                )
                if (latestSnapshot.state == TunnelState.CONNECTED) {
                    val activeId = latestSnapshot.activeServerId.ifBlank { selectedProfile?.id.orEmpty() }
                    if (activeId.isNotBlank()) launchVpnService(activeId)
                }
            }
            .create()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.show()
        animateDialogCardEntrance(root)
    }

    // ==================== AI COMPATIBILITY & IP-REJECTION RADAR CONTROLLER ====================

    private fun openAiRadarForProfile(
        target: ServerProfile?,
        autoStart: Boolean,
        returnScreen: String = "Home"
    ) {
        aiReturnScreen = returnScreen
        if (target != null) {
            aiTargetProfile = target
            if (latestSnapshot.state == TunnelState.CONNECTED && latestSnapshot.activeServerId == target.id) {
                aiTestWithWarp = (settings.warpMode != 0)
            }
        }
        ensureAiRadarReadyUi()
        navigateToScreenAnimated("AiRadar")

        if (autoStart && aiTargetProfile != null) {
            runSingleServerAiAudit(aiTargetProfile!!)
        }
    }

    private fun ensureAiRadarReadyUi() {
        if (!::aiRadarContainer.isInitialized) return
        if (aiTargetProfile == null) {
            aiTargetProfile = allProfiles.firstOrNull { it.id == latestSnapshot.activeServerId }
                ?: selectedProfile
                ?: allProfiles.firstOrNull()
        } else {
            aiTargetProfile = allProfiles.firstOrNull { it.id == aiTargetProfile?.id } ?: aiTargetProfile
        }

        updateAiWarpToggleUi()
        refreshAiTargetHeaderUi()
        rebuildAiLeaderboardRows()

        if (aiScanJob?.isActive != true) {
            val target = aiTargetProfile
            val existing = if (target != null) {
                aiTestedSummaries.firstOrNull { it.profile.id == target.id && it.usedWarp == aiTestWithWarp }
            } else null

            if (existing != null) {
                loadSummaryIntoAiMatrix(existing)
            } else {
                resetAiMatrixToIdle()
            }
        }
    }

    private fun refreshAiTargetHeaderUi() {
        if (!::aiTargetFlagView.isInitialized) return
        val p = aiTargetProfile
        if (p == null) {
            aiTargetFlagView.countryCode = "GL"
            aiTargetNameView.text = T("NoLocation")
            aiTargetProtoView.text = "—"
            return
        }
        aiTargetFlagView.countryCode = p.countryCode
        aiTargetNameView.text = p.name
        aiTargetProtoView.text = "${p.protocolBadge} • ${p.latencyText}"
    }

    private fun toggleAiInlineServerPicker() {
        if (aiScanJob?.isActive == true) return
        if (aiInlinePickerScroll.visibility == View.VISIBLE) {
            aiInlinePickerScroll.visibility = View.GONE
        } else {
            rebuildAiInlinePickerRows()
            aiInlinePickerScroll.visibility = View.VISIBLE
        }
    }

    private fun rebuildAiInlinePickerRows() {
        aiInlinePickerContainer.removeAllViews()
        for (srv in allProfiles) {
            val isPicked = aiTargetProfile?.id == srv.id
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (isPicked) {
                    makeRoundedBox(if (settings.isLightTheme) "#E7E4FF" else "#212844", "#818CF8", 11f)
                } else {
                    makeRoundedBox(bgCard, borderCol, 11f)
                }
                setPadding(dp(9f), dp(7f), dp(9f), dp(7f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4f) }
                setOnClickListener {
                    aiTargetProfile = srv
                    aiInlinePickerScroll.visibility = View.GONE
                    refreshAiTargetHeaderUi()
                    val cached = aiTestedSummaries.firstOrNull { it.profile.id == srv.id && it.usedWarp == aiTestWithWarp }
                    if (cached != null) loadSummaryIntoAiMatrix(cached) else resetAiMatrixToIdle()
                }
            }
            row.addView(CountryFlagView(this).apply {
                countryCode = srv.countryCode
                isCircular = false
                layoutParams = LinearLayout.LayoutParams(dp(34f), dp(22f)).apply { marginEnd = dp(9f) }
            })
            row.addView(makeLabel(srv.name, 12.2f, txtPrimary, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) }
            })
            row.addView(makeLabel(srv.latencyText, 10.2f, txtMuted, bold = true).apply {
                typeface = android.graphics.Typeface.MONOSPACE
            })
            aiInlinePickerContainer.addView(row)
        }
    }

    private fun toggleAiWarpTestMode() {
        if (aiScanJob?.isActive == true) return
        aiTestWithWarp = !aiTestWithWarp
        updateAiWarpToggleUi()

        val target = aiTargetProfile
        if (target != null) {
            val cached = aiTestedSummaries.firstOrNull { it.profile.id == target.id && it.usedWarp == aiTestWithWarp }
            if (cached != null) loadSummaryIntoAiMatrix(cached) else resetAiMatrixToIdle()
        }
    }

    private fun updateAiWarpToggleUi() {
        if (!::aiWarpToggleChip.isInitialized) return
        aiWarpToggleChip.text = if (aiTestWithWarp) T("AiModeWarp") else T("AiModeDirect")
        if (aiTestWithWarp) {
            aiWarpToggleChip.background = makeRoundedBox("#24F59E0B", "#88F59E0B", 11f)
            aiWarpToggleChip.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (settings.isLightTheme) "#D97706" else "#FBBF24"))
        } else {
            aiWarpToggleChip.background = makeRoundedBox(bgInput, borderCol, 11f)
            aiWarpToggleChip.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
        }
    }

    private fun resetAiMatrixToIdle() {
        if (!::aiDetectedIpView.isInitialized) return
        val isFa = settings.language == "fa"
        aiDetectedIpView.text = "🌐 IP: ---.---.---.---"
        aiHeaderScorePill.text = "AI RADAR"
        aiHeaderScorePill.background = makeRoundedBox("#1F818CF8", "#55818CF8", 11f)
        aiHeaderScorePill.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#A78BFA"))
        aiRecommendationCard.visibility = View.GONE
        aiScanStatusView.text = T("AiRadarSub")

        for ((bId, _, _) in AiRadarTester.BRAND_CATALOG) {
            applySnapshotToAiCardUi(
                AiServiceItemSnapshot(
                    brandId = bId,
                    state = AiAccessState.IDLE,
                    latencyMs = 0,
                    detailFa = if (isFa) "آماده بررسی آی‌پی" else "Ready to audit IP",
                    detailEn = "Ready to audit IP"
                )
            )
        }
    }

    private fun copyHardwareDeviceCode() {
        try {
            val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cb.setPrimaryClip(android.content.ClipData.newPlainText("Seyyed Device Code", BackendApi.hardwareDeviceCode))
            toast(
                if (settings.language == "fa") "✓ کد اختصاصی دستگاه کپی شد: ${BackendApi.hardwareDeviceCode}"
                else "✓ Device code copied: ${BackendApi.hardwareDeviceCode}"
            )
        } catch (_: Exception) {
        }
    }

    private fun clearAiRadarHistory(resetToChecking: Boolean = false, notifyUser: Boolean = false) {
        if (!resetToChecking && aiScanJob?.isActive == true) {
            aiScanJob?.cancel()
            aiScanProgBar.isIndeterminate = false
            aiScanProgBar.visibility = View.GONE
            aiRunSingleBtn.isEnabled = true
            aiRunAllBtn.isEnabled = true
            aiRunSingleBtn.text = T("AiBtnTestOne")
            aiRunAllBtn.text = T("AiBtnScanAll")
        }
        aiTestedSummaries.clear()
        if (::aiLeaderboardListBox.isInitialized) aiLeaderboardListBox.removeAllViews()
        if (::aiLeaderboardSection.isInitialized) aiLeaderboardSection.visibility = View.GONE

        if (resetToChecking) {
            if (::aiHeaderScorePill.isInitialized) {
                aiHeaderScorePill.text = if (settings.language == "fa") "⏳ در حال پایش" else "⏳ SCANNING"
                aiHeaderScorePill.background = makeRoundedBox("#1F818CF8", "#55818CF8", 11f)
                aiHeaderScorePill.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#A78BFA"))
            }
            if (::aiRecommendationCard.isInitialized) aiRecommendationCard.visibility = View.GONE
            setAiMatrixToChecking()
        } else {
            resetAiMatrixToIdle()
        }

        if (notifyUser) {
            toast(T("AiClearedToast"))
        }
    }

    private fun setAiMatrixToChecking() {
        for ((bId, _, _) in AiRadarTester.BRAND_CATALOG) {
            applySnapshotToAiCardUi(
                AiServiceItemSnapshot(
                    brandId = bId,
                    state = AiAccessState.CHECKING,
                    latencyMs = 0,
                    detailFa = "در حال تست پاسخگویی...",
                    detailEn = "Probing AI edge..."
                )
            )
        }
    }

    private fun applySnapshotToAiCardUi(snap: AiServiceItemSnapshot) {
        val refs = aiCardViews[snap.brandId] ?: return
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        refs.logo.isLightMode = isLight

        val badgeText = when (snap.state) {
            AiAccessState.CHECKING -> if (isFa) "⏳ بررسی..." else "⏳ Checking"
            AiAccessState.OPEN -> if (snap.latencyMs > 0) {
                if (isFa) "✓ آزاد • ${snap.latencyMs}ms" else "✓ Open • ${snap.latencyMs}ms"
            } else {
                if (isFa) "✓ آزاد" else "✓ Open"
            }
            AiAccessState.CHALLENGE -> if (isFa) "⚠ کپچا / حساس" else "⚠ Challenge"
            AiAccessState.REJECTED -> if (isFa) "✕ ریجکت آی‌پی" else "✕ Rejected"
            AiAccessState.IDLE -> if (isFa) "تست نشده" else "Untested"
        }

        val fgHex = when (snap.state) {
            AiAccessState.CHECKING -> "#A78BFA"
            AiAccessState.OPEN -> if (isLight) "#059669" else "#4CD08A"
            AiAccessState.CHALLENGE -> if (isLight) "#D97706" else "#FBBF24"
            AiAccessState.REJECTED -> if (isLight) "#E11D48" else "#FB7185"
            AiAccessState.IDLE -> if (isLight) "#64748B" else "#94A3B8"
        }

        val pillBgHex = when (snap.state) {
            AiAccessState.CHECKING -> "#1F8B5CF6"
            AiAccessState.OPEN -> "#1F10B981"
            AiAccessState.CHALLENGE -> "#1FF59E0B"
            AiAccessState.REJECTED -> "#1FFB7185"
            AiAccessState.IDLE -> "#1464748B"
        }

        val cardBorderHex = when (snap.state) {
            AiAccessState.CHECKING -> "#778B5CF6"
            AiAccessState.OPEN -> "#6610B981"
            AiAccessState.CHALLENGE -> "#66F59E0B"
            AiAccessState.REJECTED -> "#66FB7185"
            AiAccessState.IDLE -> borderCol
        }

        refs.card.background = makeRoundedBox(bgCard, cardBorderHex, 16f)
        refs.statusPill.text = badgeText
        refs.statusPill.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(fgHex))
        refs.statusPill.background = makeRoundedBox(pillBgHex, "#00000000", 9f)
        refs.detailText.text = if (isFa) snap.detailFa else snap.detailEn
    }

    private fun onRunSingleAiAuditClicked() {
        if (aiScanJob?.isActive == true) {
            aiScanJob?.cancel()
            return
        }
        val target = aiTargetProfile
            ?: allProfiles.firstOrNull { it.id == latestSnapshot.activeServerId }
            ?: selectedProfile
            ?: allProfiles.firstOrNull()
        if (target == null) {
            toast(T("NoLocation"))
            return
        }
        runSingleServerAiAudit(target)
    }

    private fun runSingleServerAiAudit(target: ServerProfile) {
        aiScanJob?.cancel()
        aiTargetProfile = target
        aiInlinePickerScroll.visibility = View.GONE
        refreshAiTargetHeaderUi()

        // Automatically wipe all previous cached AI scan results whenever starting a new scan
        clearAiRadarHistory(resetToChecking = true, notifyUser = false)

        val isFa = settings.language == "fa"
        aiRunSingleBtn.text = T("AiBtnStop")
        aiRunAllBtn.isEnabled = false
        aiScanProgBar.isIndeterminate = true
        aiScanProgBar.visibility = View.VISIBLE
        aiRecommendationCard.visibility = View.GONE
        aiDetectedIpView.text = if (isFa) "🌐 در حال دریافت آی‌پی خروجی..." else "🌐 Detecting exit IP..."
        aiScanStatusView.text = if (isFa) {
            "در حال تست پاسخگویی ۶ هوش مصنوعی روی «${target.name}»..."
        } else {
            "Testing 6 AI platforms via '${target.name}'..."
        }

        aiScanJob = uiScope.launch {
            try {
                ensureFreshParsedProfiles()
                val liveTarget = ServerProfile.findMatching(allProfiles, target) ?: target
                aiTargetProfile = liveTarget

                var warpAcc = vault.warpAccount
                if (aiTestWithWarp && warpAcc?.isValid != true) {
                    val activePort = if (latestSnapshot.state == TunnelState.CONNECTED) 10809 else 0
                    warpAcc = WarpManager.ensureWarpAccount(storage, vault, forceRefresh = false, localHttpProxyPort = activePort)
                }

                val canReuseActive = latestSnapshot.state == TunnelState.CONNECTED &&
                    latestSnapshot.activeServerId == liveTarget.id &&
                    ((settings.warpMode != 0) == aiTestWithWarp)

                val summary = AiRadarTester.auditServer(
                    profile = liveTarget,
                    settings = settings,
                    warpAccount = warpAcc,
                    testWithWarp = aiTestWithWarp,
                    useActiveConnectedProxy = canReuseActive,
                    onExitIpDetected = { ip, cc, usedWarp ->
                        val ccPart = if (cc.isBlank()) "" else " • $cc"
                        val wPart = if (usedWarp) " • ☁ WARP" else ""
                        aiDetectedIpView.text = "🌐 $ip$ccPart$wPart"
                    },
                    onItemUpdated = { snap ->
                        applySnapshotToAiCardUi(snap)
                    }
                )

                upsertAiSummaryAndRebuildLeaderboard(summary)
                loadSummaryIntoAiMatrix(summary)
            } catch (_: CancellationException) {
                aiScanStatusView.text = if (isFa) "پایش متوقف شد." else "AI scan stopped."
            } catch (e: Exception) {
                aiScanStatusView.text = e.message ?: "AI Radar Error"
            } finally {
                aiScanProgBar.isIndeterminate = false
                aiScanProgBar.visibility = View.GONE
                aiRunSingleBtn.text = T("AiBtnTestOne")
                aiRunAllBtn.text = T("AiBtnScanAll")
                aiRunAllBtn.isEnabled = true
            }
        }
    }

    private fun onRunBatchAiAuditClicked() {
        if (aiScanJob?.isActive == true) {
            aiScanJob?.cancel()
            return
        }
        if (allProfiles.isEmpty()) {
            toast(T("NoLocation"))
            return
        }

        aiInlinePickerScroll.visibility = View.GONE

        // Automatically wipe all previous cached AI scan results before starting a fresh batch scan
        clearAiRadarHistory(resetToChecking = true, notifyUser = false)

        val isFa = settings.language == "fa"
        aiRunAllBtn.text = T("AiBtnStop")
        aiRunSingleBtn.isEnabled = false
        aiScanProgBar.isIndeterminate = false
        aiScanProgBar.progress = 4
        aiScanProgBar.visibility = View.VISIBLE

        aiScanJob = uiScope.launch {
            try {
                ensureFreshParsedProfiles()
                var warpAcc = vault.warpAccount
                if (aiTestWithWarp && warpAcc?.isValid != true) {
                    val activePort = if (latestSnapshot.state == TunnelState.CONNECTED) 10809 else 0
                    warpAcc = WarpManager.ensureWarpAccount(storage, vault, forceRefresh = false, localHttpProxyPort = activePort)
                }

                val list = allProfiles.toList()
                for ((idx, srv) in list.withIndex()) {
                    aiTargetProfile = srv
                    refreshAiTargetHeaderUi()
                    setAiMatrixToChecking()
                    aiScanProgBar.progress = ((idx * 100) / list.size).coerceAtLeast(6)
                    aiScanStatusView.text = if (isFa) {
                        "[${idx + 1}/${list.size}] در حال تست «${srv.name}» با ۶ سرویس هوش مصنوعی..."
                    } else {
                        "[${idx + 1}/${list.size}] Auditing '${srv.name}' across 6 AI platforms..."
                    }

                    val canReuseActive = latestSnapshot.state == TunnelState.CONNECTED &&
                        latestSnapshot.activeServerId == srv.id &&
                        ((settings.warpMode != 0) == aiTestWithWarp)

                    val summary = AiRadarTester.auditServer(
                        profile = srv,
                        settings = settings,
                        warpAccount = warpAcc,
                        testWithWarp = aiTestWithWarp,
                        useActiveConnectedProxy = canReuseActive,
                        onExitIpDetected = { ip, cc, usedWarp ->
                            val ccPart = if (cc.isBlank()) "" else " • $cc"
                            val wPart = if (usedWarp) " • ☁ WARP" else ""
                            aiDetectedIpView.text = "🌐 $ip$ccPart$wPart"
                        },
                        onItemUpdated = { snap ->
                            applySnapshotToAiCardUi(snap)
                        }
                    )

                    upsertAiSummaryAndRebuildLeaderboard(summary)
                    loadSummaryIntoAiMatrix(summary)
                }

                aiScanProgBar.progress = 100
                val best = aiTestedSummaries
                    .filter { it.usedWarp == aiTestWithWarp }
                    .sortedWith(
                        compareByDescending<ServerAiScanSummary> { it.openCount }
                            .thenBy { if (it.avgLatencyMs > 0) it.avgLatencyMs else Int.MAX_VALUE }
                    )
                    .firstOrNull()

                if (best != null) {
                    aiTargetProfile = best.profile
                    refreshAiTargetHeaderUi()
                    loadSummaryIntoAiMatrix(best)
                    toast(
                        if (isFa) "✨ بهترین لینک هوش مصنوعی: ${best.profile.name} (${best.openCount}/6 آزاد)"
                        else "✨ Best AI Server: ${best.profile.name} (${best.openCount}/6 Open)"
                    )
                }
            } catch (_: CancellationException) {
                aiScanStatusView.text = if (isFa) "اسکن گروهی متوقف شد." else "Batch AI scan stopped."
            } catch (e: Exception) {
                aiScanStatusView.text = e.message ?: "AI Radar Error"
            } finally {
                aiScanProgBar.visibility = View.GONE
                aiRunSingleBtn.isEnabled = true
                aiRunSingleBtn.text = T("AiBtnTestOne")
                aiRunAllBtn.text = T("AiBtnScanAll")
            }
        }
    }

    private fun upsertAiSummaryAndRebuildLeaderboard(summary: ServerAiScanSummary) {
        aiTestedSummaries.removeAll { it.profile.id == summary.profile.id && it.usedWarp == summary.usedWarp }
        aiTestedSummaries.add(summary)
        rebuildAiLeaderboardRows()
    }

    private fun rebuildAiLeaderboardRows() {
        if (!::aiLeaderboardListBox.isInitialized) return
        aiLeaderboardListBox.removeAllViews()
        if (aiTestedSummaries.isEmpty()) {
            aiLeaderboardSection.visibility = View.GONE
            return
        }

        val sorted = aiTestedSummaries.sortedWith(
            compareByDescending<ServerAiScanSummary> { it.openCount }
                .thenByDescending { it.challengeCount }
                .thenBy { if (it.avgLatencyMs > 0) it.avgLatencyMs else Int.MAX_VALUE }
        )

        aiLeaderboardSection.visibility = View.VISIBLE
        for (item in sorted) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedBox(bgCard, borderCol, 13f)
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6f) }
                setOnClickListener {
                    aiTargetProfile = item.profile
                    aiTestWithWarp = item.usedWarp
                    updateAiWarpToggleUi()
                    refreshAiTargetHeaderUi()
                    loadSummaryIntoAiMatrix(item)
                }
            }

            row.addView(CountryFlagView(this).apply {
                countryCode = item.profile.countryCode
                isCircular = false
                layoutParams = LinearLayout.LayoutParams(dp(34f), dp(22f)).apply { marginEnd = dp(9f) }
            })

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) }
            }
            infoCol.addView(makeLabel(item.profile.name, 12.2f, txtPrimary, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            infoCol.addView(makeLabel(item.exitMetaLine, 9.5f, txtMuted, bold = true).apply {
                typeface = android.graphics.Typeface.MONOSPACE
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2f) }
            })
            row.addView(infoCol)

            // 6 Mini Official AI Brand Logos + Status Dots
            val miniStrip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(7f) }
            }
            for ((bId, _, _) in AiRadarTester.BRAND_CATALOG) {
                val miniCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(3.5f) }
                }
                miniCol.addView(AiBrandLogoView(this).apply {
                    brandId = bId
                    showBadgeFrame = false
                    isLightMode = settings.isLightTheme
                    layoutParams = LinearLayout.LayoutParams(dp(13f), dp(13f))
                })
                val dotHex = when (item.snapshots[bId]?.state) {
                    AiAccessState.OPEN -> "#4CD08A"
                    AiAccessState.CHALLENGE -> "#FBBF24"
                    AiAccessState.REJECTED -> "#FB7185"
                    else -> "#475569"
                }
                miniCol.addView(View(this).apply {
                    background = makeCircle(dotHex)
                    layoutParams = LinearLayout.LayoutParams(dp(5f), dp(5f)).apply { topMargin = dp(3f) }
                })
                miniStrip.addView(miniCol)
            }
            row.addView(miniStrip)

            val (scBg, scBd, scFg) = when {
                item.openCount == 6 -> Triple("#1F10B981", "#5510B981", "#4CD08A")
                item.openCount >= 4 -> Triple("#1FF59E0B", "#55F59E0B", "#FBBF24")
                else -> Triple("#1FFB7185", "#55FB7185", "#FB7185")
            }
            row.addView(makeChip(com.seyyedvpn.client.model.UiDigitLocalizer.digits("${item.openCount} / 6"), scBg, scBd, scFg).apply {
                typeface = metricTypeface()
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                setPadding(dp(7f), dp(4f), dp(7f), dp(4f))
            })

            aiLeaderboardListBox.addView(row)
        }
    }

    private fun loadSummaryIntoAiMatrix(summary: ServerAiScanSummary) {
        if (!::aiDetectedIpView.isInitialized) return
        val isFa = settings.language == "fa"
        val ccPart = if (summary.exitCountry.isBlank()) "" else " • ${summary.exitCountry}"
        val wPart = if (summary.usedWarp) " • ☁ WARP" else ""
        aiDetectedIpView.text = "🌐 ${summary.exitIp}$ccPart$wPart"

        aiHeaderScorePill.text = com.seyyedvpn.client.model.UiDigitLocalizer.digits("${summary.openCount} / 6 ${if (isFa) "آزاد" else "OPEN"}")
        when {
            summary.openCount == 6 -> {
                aiHeaderScorePill.background = makeRoundedBox("#1F10B981", "#5510B981", 11f)
                aiHeaderScorePill.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#4CD08A"))
            }
            summary.openCount >= 4 -> {
                aiHeaderScorePill.background = makeRoundedBox("#1FF59E0B", "#55F59E0B", 11f)
                aiHeaderScorePill.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#FBBF24"))
            }
            else -> {
                aiHeaderScorePill.background = makeRoundedBox("#1FFB7185", "#55FB7185", 11f)
                aiHeaderScorePill.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#FB7185"))
            }
        }

        for ((bId, _, _) in AiRadarTester.BRAND_CATALOG) {
            val snap = summary.snapshots[bId]
            if (snap != null) applySnapshotToAiCardUi(snap)
        }

        if (summary.exitIp == "Unreachable") {
            aiScanStatusView.text = if (isFa) {
                "این لینک در حال حاضر روی اینترنت شما پاسخ نداد."
            } else {
                "This server did not respond on your current network."
            }
            aiRecommendationCard.visibility = View.GONE
            return
        }

        aiScanStatusView.text = if (isFa) {
            "تست کامل شد • میانگین پاسخگویی هوش مصنوعی: ${summary.avgLatencyMs} ms"
        } else {
            "Audit complete • Avg AI response time: ${summary.avgLatencyMs} ms"
        }

        aiRecommendationCard.visibility = View.VISIBLE
        if (summary.openCount == 6) {
            aiRecommendUseWarp = summary.usedWarp
            aiRecommendationCard.background = makeRoundedBox(bgCardElevated, "#5510B981", 16f)
            aiRecommendationText.text = if (summary.usedWarp) {
                if (isFa) "✓ با وارپ فعال، هر ۶ هوش مصنوعی روی «${summary.profile.name}» کاملاً باز و بدون ریجکت آی‌پی هستند."
                else "✓ With WARP active, all 6 AI services are 100% open on '${summary.profile.name}'."
            } else {
                if (isFa) "✓ عالی! آی‌پی مستقیم «${summary.profile.name}» در هر ۶ هوش مصنوعی بدون ریجکت و بدون کپچا باز است."
                else "✓ Great! Direct IP of '${summary.profile.name}' is accepted by all 6 AI platforms."
            }
            aiConnectRecommendedBtn.text = if (summary.usedWarp) T("AiBtnConnectWarp") else T("AiBtnConnectDirect")
        } else if (!summary.usedWarp) {
            aiRecommendUseWarp = true
            aiRecommendationCard.background = makeRoundedBox(bgCardElevated, "#66F59E0B", 16f)
            val googleFlaggedIr = summary.snapshots["gemini"]?.let {
                it.state == com.seyyedvpn.client.core.AiAccessState.REJECTED && it.detailFa.contains("گوگل")
            } == true
            aiRecommendationText.text = if (googleFlaggedIr) {
                if (isFa) {
                    "⚠ ${summary.openCount} از ۶ سرویس باز شدند؛ اما گوگل آی‌پی این سرور را در دیتابیس خود ایران (IR) ثبت کرده و جمینای باز نمی‌شود. «تست همراه با وارپ» را امتحان کنید یا با «اسکن همه لینک‌ها» یک سرور ۶/۶ (مثل اسپانیا، ترکیه یا آلمان) انتخاب کنید."
                } else {
                    "⚠ ${summary.openCount}/6 services open, but Google GeoDB flags this server IP as Iran (IR). Test with WARP or run 'Scan All Links' to pick a clean 6/6 server."
                }
            } else {
                if (isFa) {
                    "💡 ${summary.openCount} از ۶ سرویس با آی‌پی مستقیم باز شدند. برای رفع ریجکت/کپچای بقیه سرویس‌ها، با یک کلیک همراه با «وارپ هوشمند» متصل شوید."
                } else {
                    "💡 ${summary.openCount}/6 services opened directly. Connect with Smart WARP to bypass datacenter IP blocks on the rest."
                }
            }
            aiConnectRecommendedBtn.text = T("AiBtnConnectWarp")
        } else {
            aiRecommendUseWarp = true
            aiRecommendationCard.background = makeRoundedBox(bgCardElevated, "#55818CF8", 16f)
            aiRecommendationText.text = if (isFa) {
                "⚠ حتی با وارپ روی این سرور، ${summary.openCount} از ۶ سرویس باز شدند (رنج آی‌پی وارپ این لوکیشن هم در گوگل حساس شده است). پیشنهاد می‌شود با «اسکن همه لینک‌ها» سرور ۶/۶ دیگری انتخاب کنید."
            } else {
                "⚠ With WARP on this location, ${summary.openCount}/6 AI services opened. Run 'Scan All Links' to switch to a 6/6 server."
            }
            aiConnectRecommendedBtn.text = T("AiBtnConnectWarp")
        }
    }

    private fun connectFromAiRecommendation() {
        val target = aiTargetProfile ?: selectedProfile ?: return
        if (aiRecommendUseWarp && settings.warpMode == 0) {
            settings.warpMode = 1
            storage.saveSettings(settings)
            updateWarpModeUi()
        updateAntiDpiModeUi()
        }
        selectedProfile = target
        settings.selectedServerId = target.id
        storage.saveSettings(settings)
        updateActiveHeroCard()
        navigateToScreenAnimated("Home")
        requestAndStartVpn(target)
    }

    // ==================== NAVIGATION & LIST ADAPTERS ====================

    private fun resetPageTransforms(v: View) {
        v.animate().cancel()
        v.alpha = 1f
        v.scaleX = 1f
        v.scaleY = 1f
        v.translationX = 0f
        v.translationY = 0f
    }

    private fun getScreenContainer(screen: String): View = when (screen) {
        "Servers" -> locationsContainer
        "SpeedTest" -> speedTestContainer
        "AiRadar" -> aiRadarContainer
        "Usage" -> usageAnalyticsContainer
        "SubUsers" -> subUsersContainer
        "Subs" -> subsContainer
        "TunApps" -> tunAppsContainer
        "LanShare" -> lanShareContainer
        "InternetStatus" -> internetStatusContainer
        "Logs" -> logsContainer
        else -> homeContainer
    }

    private fun getScreenRank(screen: String): Int = when (screen) {
        "Home" -> 0
        "Servers" -> 1
        "SpeedTest" -> 2
        "InternetStatus" -> 3
        "Usage" -> 4
        "AiRadar" -> 5
        "SubUsers" -> 6
        "Subs" -> 7
        "TunApps" -> 8
        "LanShare" -> 9
        "Logs" -> 10
        else -> 0
    }

    private fun animateDialogCardEntrance(card: View) {
        card.animate().cancel()
        card.alpha = 0f
        card.scaleX = 0.92f
        card.scaleY = 0.92f
        card.translationY = dpF(18f)
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(235L)
            .setInterpolator(OvershootInterpolator(1.12f))
            .start()
    }

    private fun switchScreen(screen: String) {
        pageTransitionGen++
        isSheetTransitioning = false
        currentScreen = screen

        resetPageTransforms(homeContainer)
        resetPageTransforms(locationsContainer)
        resetPageTransforms(speedTestContainer)
        resetPageTransforms(aiRadarContainer)
        resetPageTransforms(usageAnalyticsContainer)
        resetPageTransforms(subUsersContainer)
        resetPageTransforms(subsContainer)
        resetPageTransforms(tunAppsContainer)
        resetPageTransforms(lanShareContainer)
        resetPageTransforms(internetStatusContainer)
        resetPageTransforms(logsContainer)

        homeContainer.visibility = if (screen == "Home") View.VISIBLE else View.GONE
        locationsContainer.visibility = if (screen == "Servers") View.VISIBLE else View.GONE
        speedTestContainer.visibility = if (screen == "SpeedTest") View.VISIBLE else View.GONE
        aiRadarContainer.visibility = if (screen == "AiRadar") View.VISIBLE else View.GONE
        usageAnalyticsContainer.visibility = if (screen == "Usage") View.VISIBLE else View.GONE
        subUsersContainer.visibility = if (screen == "SubUsers") View.VISIBLE else View.GONE
        subsContainer.visibility = if (screen == "Subs") View.VISIBLE else View.GONE
        tunAppsContainer.visibility = if (screen == "TunApps") View.VISIBLE else View.GONE
        lanShareContainer.visibility = if (screen == "LanShare") View.VISIBLE else View.GONE
        internetStatusContainer.visibility = if (screen == "InternetStatus") View.VISIBLE else View.GONE
        logsContainer.visibility = if (screen == "Logs") View.VISIBLE else View.GONE
        updateBottomNavSelection(screen)

        setTunAppsLivePolling(screen == "TunApps")

        if (screen == "Home") {
            startDockIdleFloat()
        } else {
            dockFloatAnimator?.cancel()
            if (::tourServerSelector.isInitialized) {
                tourServerSelector.translationY = 0f
                tourServerSelector.scaleX = 1f
                tourServerSelector.scaleY = 1f
            }
        }

        if (screen == "Servers") {
            updateFavFilterButtonUi()
            updateConnectedHeroCard()
            refreshVisibleServers()
        } else if (screen == "SpeedTest") {
            syncSpeedTestScreenTarget()
        } else if (screen == "AiRadar") {
            ensureAiRadarReadyUi()
        } else if (screen == "Usage") {
            refreshUsageAnalyticsUi()
            refreshCloudUsageOverviewAsync()
        } else if (screen == "SubUsers") {
            loadSubUsersOverviewAsync()
        } else if (screen == "TunApps") {
            refreshTunAppsSnapshotAsync(fullRebuild = true)
        } else if (screen == "LanShare") {
            refreshLanShareUi()
        } else if (screen == "InternetStatus") {
            refreshInternetStatusAsync(showLoading = true)
        }
        if (screen == "Subs") subsAdapter.notifyDataSetChanged()
    }

    private fun navigateToScreenAnimated(target: String) {
        if (target == "SubUsers" && vault.account?.isSubUser == true) return
        if (target == currentScreen) {
            switchScreen(target)
            return
        }
        if (currentScreen == "Home" && target == "Servers") {
            openServersSheetAnimated()
            return
        }
        if (currentScreen == "Servers" && target == "Home") {
            closeServersSheetAnimated()
            return
        }

        val prev = currentScreen
        val outView = getScreenContainer(prev)
        val inView = getScreenContainer(target)
        val forward = getScreenRank(target) >= getScreenRank(prev)
        val dirSign = if (settings.language == "fa") -1f else 1f
        val gen = ++pageTransitionGen
        isSheetTransitioning = false
        currentScreen = target
        updateBottomNavSelection(target)

        for (v in listOf(homeContainer, locationsContainer, speedTestContainer, aiRadarContainer, usageAnalyticsContainer, subUsersContainer, subsContainer, tunAppsContainer, lanShareContainer, internetStatusContainer, logsContainer)) {
            if (v !== outView && v !== inView) {
                v.visibility = View.GONE
                resetPageTransforms(v)
            }
        }

        setTunAppsLivePolling(target == "TunApps")

        if (target != "Home") {
            dockFloatAnimator?.cancel()
            if (::tourServerSelector.isInitialized) {
                tourServerSelector.translationY = 0f
                tourServerSelector.scaleX = 1f
                tourServerSelector.scaleY = 1f
            }
        }

        if (target == "Servers") {
            updateFavFilterButtonUi()
            updateConnectedHeroCard()
            refreshVisibleServers()
        } else if (target == "SpeedTest") {
            syncSpeedTestScreenTarget()
        } else if (target == "AiRadar") {
            ensureAiRadarReadyUi()
        } else if (target == "Usage") {
            refreshUsageAnalyticsUi()
            refreshCloudUsageOverviewAsync()
        } else if (target == "SubUsers") {
            loadSubUsersOverviewAsync()
        } else if (target == "Subs") {
            subsAdapter.notifyDataSetChanged()
        } else if (target == "TunApps") {
            refreshTunAppsSnapshotAsync(fullRebuild = true)
        } else if (target == "LanShare") {
            refreshLanShareUi()
        } else if (target == "InternetStatus") {
            refreshInternetStatusAsync(showLoading = true)
        }

        val outSlideX = -dirSign * (if (forward) 1f else -1f) * dpF(38f)
        val inStartX = dirSign * (if (forward) 1f else -1f) * dpF(44f)

        outView.visibility = View.VISIBLE
        inView.visibility = View.VISIBLE

        outView.animate().cancel()
        outView.animate()
            .alpha(0f)
            .scaleX(0.962f)
            .scaleY(0.962f)
            .translationX(outSlideX)
            .setDuration(205L)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()

        inView.animate().cancel()
        inView.alpha = 0f
        inView.scaleX = 0.972f
        inView.scaleY = 0.972f
        inView.translationX = inStartX
        inView.translationY = dpF(10f)
        inView.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationX(0f)
            .translationY(0f)
            .setDuration(265L)
            .setInterpolator(DecelerateInterpolator(1.65f))
            .withEndAction {
                if (gen != pageTransitionGen) return@withEndAction
                outView.visibility = View.GONE
                resetPageTransforms(outView)
                resetPageTransforms(inView)
                if (target == "Home") startDockIdleFloat()
            }
            .start()

        if (target == "Subs") {
            subsListView.post { animateVisibleListRowsCascade(subsListView) }
        } else if (target == "Servers") {
            serversListView.post { animateVisibleListRowsCascade(serversListView) }
        }
    }

    private fun startDockIdleFloat() {
        if (!::tourServerSelector.isInitialized) return
        dockFloatAnimator?.cancel()
        tourServerSelector.scaleX = 1f
        tourServerSelector.scaleY = 1f
        dockFloatAnimator = ObjectAnimator.ofFloat(tourServerSelector, View.TRANSLATION_Y, 0f, -dpF(2.5f)).apply {
            duration = 1550L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun openServersSheetAnimated(fromDragProgressPx: Float = 0f) {
        if (isSheetTransitioning) return
        favFilterOnly = false
        val gen = ++pageTransitionGen
        currentScreen = "Servers"
        updateBottomNavSelection("Servers")
        dockFloatAnimator?.cancel()
        if (::tourServerSelector.isInitialized) {
            tourServerSelector.translationY = 0f
            tourServerSelector.scaleX = 1f
            tourServerSelector.scaleY = 1f
        }
        speedTestContainer.visibility = View.GONE
        aiRadarContainer.visibility = View.GONE
        usageAnalyticsContainer.visibility = View.GONE
        subUsersContainer.visibility = View.GONE
        subsContainer.visibility = View.GONE
        tunAppsContainer.visibility = View.GONE
        lanShareContainer.visibility = View.GONE
        logsContainer.visibility = View.GONE
        updateFavFilterButtonUi()
        updateConnectedHeroCard()
        refreshVisibleServers()

        // Shared-stage dual-page animation: Home recedes smoothly into depth underneath rising Server List!
        homeContainer.visibility = View.VISIBLE
        homeContainer.animate().cancel()
        homeContainer.animate()
            .alpha(0.22f)
            .scaleX(0.945f)
            .scaleY(0.945f)
            .translationY(-dpF(16f))
            .setDuration(270L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()

        val h = resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(dpF(500f))
        val startY = (h * 0.36f - fromDragProgressPx * 0.5f).coerceIn(dpF(65f), h * 0.42f)
        resetPageTransforms(locationsContainer)
        locationsContainer.visibility = View.VISIBLE
        locationsContainer.translationY = startY
        locationsContainer.alpha = 0.2f
        isSheetTransitioning = true
        locationsContainer.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(280L)
            .setInterpolator(DecelerateInterpolator(1.75f))
            .withEndAction {
                isSheetTransitioning = false
                if (gen == pageTransitionGen) {
                    homeContainer.visibility = View.GONE
                    resetPageTransforms(homeContainer)
                }
            }
            .start()
        serversListView.post { animateVisibleListRowsCascade(serversListView) }
    }

    private fun animateVisibleListRowsCascade(listView: ListView) {
        val count = min(listView.childCount, 9)
        for (i in 0 until count) {
            val child = listView.getChildAt(i) ?: continue
            child.animate().cancel()
            child.translationY = dpF(20f)
            child.alpha = 0f
            child.animate()
                .translationY(0f)
                .alpha(1f)
                .setStartDelay(i * 22L)
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
    }

    private fun closeServersSheetAnimated() {
        if (currentScreen != "Servers") {
            navigateToScreenAnimated("Home")
            return
        }
        if (isSheetTransitioning) return
        val gen = ++pageTransitionGen
        currentScreen = "Home"
        updateBottomNavSelection("Home")
        val h = resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(dpF(500f))
        isSheetTransitioning = true

        // Reveal Home underneath immediately and glide it forward from depth while Server List slides down!
        homeContainer.visibility = View.VISIBLE
        homeContainer.animate().cancel()
        if (homeContainer.scaleX > 0.995f) {
            homeContainer.scaleX = 0.948f
            homeContainer.scaleY = 0.948f
            homeContainer.translationY = -dpF(15f)
            homeContainer.alpha = 0.35f
        }
        homeContainer.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(245L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
        startDockIdleFloat()

        locationsContainer.animate().cancel()
        locationsContainer.animate()
            .translationY(h * 0.35f)
            .alpha(0f)
            .setDuration(205L)
            .setInterpolator(AccelerateInterpolator(1.4f))
            .withEndAction {
                isSheetTransitioning = false
                if (gen == pageTransitionGen) {
                    locationsContainer.visibility = View.GONE
                    resetPageTransforms(locationsContainer)
                    resetPageTransforms(homeContainer)
                    startDockIdleFloat()
                }
            }
            .start()
    }

    private fun updateFavFilterButtonUi() {
        if (::favFilterBtn.isInitialized) {
            favFilterBtn.background = if (favFilterOnly) makeAccentGradient(10f) else makeRoundedBox(bgCardElevated, borderCol, 10f)
            favFilterBtn.setTextColor(if (favFilterOnly) Color.WHITE else com.seyyedvpn.client.ThemeRemap.pc(txtPrimary))
        }
        if (::forestFilterBtnBox.isInitialized) {
            val tk = currentMobileForestTokens()
            val filterActive = serverListFilterMode != "all" || favFilterOnly
            forestFilterBtnBox.background = makeRawRoundedBox(
                if (filterActive) tk.expandedBg else tk.panelBg,
                if (filterActive) tk.primaryBtn else tk.border,
                10f,
                if (filterActive) 1.3f else 1f
            )
            val fg = Color.parseColor(if (filterActive) tk.healthyPing else tk.textPrimary)
            forestFilterBtnText.setTextColor(fg)
            forestFilterBtnIcon.tintColor = fg
        }
    }

    private fun refreshVisibleServers() {
        visibleProfiles.clear()
        val isFa = settings.language == "fa"
        val q = searchQuery.lowercase(Locale.ROOT)
        if (favFilterOnly && serverListFilterMode == "all") {
            serverListFilterMode = "fav"
        }
        for (p in allProfiles) {
            val cc = p.countryCode.ifBlank { "GL" }.uppercase(Locale.ROOT)
            val cNameFa = CountryDetector.getCountryName(cc, "fa").lowercase(Locale.ROOT)
            val cNameEn = CountryDetector.getCountryName(cc, "en").lowercase(Locale.ROOT)

            when (serverListFilterMode) {
                "fav" -> if (!p.isFavorite) continue
                "low_mult" -> if (p.trafficMultiplier >= 0.99) continue
                "aether" -> if (!p.protocol.equals("aether", ignoreCase = true)) continue
                "vless" -> if (!p.protocol.equals("vless", ignoreCase = true)) continue
            }
            if (serverListProtocolFilter != "all" && !p.protocol.equals(serverListProtocolFilter, ignoreCase = true)) {
                continue
            }
            if (q.isNotEmpty() &&
                !p.name.lowercase(Locale.ROOT).contains(q) &&
                !p.cityFa.lowercase(Locale.ROOT).contains(q) &&
                !p.cityEn.lowercase(Locale.ROOT).contains(q) &&
                !cc.lowercase(Locale.ROOT).contains(q) &&
                !cNameFa.contains(q) &&
                !cNameEn.contains(q) &&
                !p.protocol.lowercase(Locale.ROOT).contains(q) &&
                !p.protocolBadge.lowercase(Locale.ROOT).contains(q)
            ) {
                continue
            }
            visibleProfiles.add(p)
        }

        // Group by country and sort according to selected sort mode
        val groupedMap = LinkedHashMap<String, MutableList<ServerProfile>>()
        for (p in visibleProfiles) {
            val cc = p.countryCode.ifBlank { "GL" }.uppercase(Locale.ROOT)
            groupedMap.getOrPut(cc) { mutableListOf() }.add(p)
        }

        val effectiveSortMode = if (serverListFilterMode == "low_ping") "ping" else serverListSortMode
        val nodeComparator: Comparator<ServerProfile> = when (effectiveSortMode) {
            "multiplier" -> compareBy<ServerProfile> { if (it.trafficMultiplier > 0.0) it.trafficMultiplier else 99.0 }
                .thenBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
            "fav" -> compareByDescending<ServerProfile> { it.isFavorite }
                .thenBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
            else -> compareBy<ServerProfile> { if (it.latencyMs > 0) 0 else if (it.latencyMs == -1 || it.latencyMs == -2) 1 else 2 }
                .thenBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
        }
        if (effectiveSortMode == "ping") {
            visibleProfiles.sortWith(nodeComparator)
        }

        val builtRaw = groupedMap.map { (cc, list) ->
            val sortedNodes = list.sortedWith(nodeComparator)
            val best = sortedNodes.firstOrNull { it.latencyMs > 0 }?.latencyMs ?: Int.MAX_VALUE
            val cName = CountryDetector.getCountryName(cc, if (isFa) "fa" else "en")
            MobileCountryGroup(cc, cName, sortedNodes, best)
        }
        val built = when (effectiveSortMode) {
            "ping" -> builtRaw.sortedWith(compareBy<MobileCountryGroup> { it.bestMs }.thenByDescending { it.nodes.size })
            "multiplier" -> builtRaw.sortedWith(compareBy<MobileCountryGroup> { g -> g.nodes.minOfOrNull { it.trafficMultiplier } ?: 99.0 }.thenBy { it.bestMs })
            "fav" -> builtRaw.sortedWith(compareByDescending<MobileCountryGroup> { g -> g.nodes.count { it.isFavorite } }.thenBy { it.bestMs })
            "country" -> builtRaw.sortedBy { it.countryName }
            else -> builtRaw.sortedWith(compareByDescending<MobileCountryGroup> { it.nodes.size }.thenBy { it.bestMs }.thenBy { it.countryName })
        }

        mobileCountryGroups.clear()
        mobileCountryGroups.addAll(built)
        if (mobileExpandedCountries.isEmpty() && mobileCountryGroups.isNotEmpty()) {
            mobileExpandedCountries[mobileCountryGroups[0].countryCode] = true
        }

        if (::forestServerCountText.isInitialized) {
            val cCount = mobileCountryGroups.size
            val sCount = visibleProfiles.size
            forestServerCountText.text = if (isFa) {
                com.seyyedvpn.client.model.UiDigitLocalizer.digits("$cCount کشور • $sCount سرور")
            } else {
                "$cCount countries • $sCount servers"
            }
        }
        if (::serverListEmptyStateBox.isInitialized) {
            if (visibleProfiles.isEmpty()) {
                serverListEmptyStateBox.visibility = View.VISIBLE
                serverListEmptyStateText.text = when {
                    allProfiles.isEmpty() -> if (isFa) "در حال حاضر سروری در دسترس نیست." else "No servers currently available."
                    serverListFilterMode == "fav" -> if (isFa) "هنوز سروری به علاقه‌مندی‌ها اضافه نکرده‌اید." else "No favorite servers added yet."
                    else -> if (isFa) "سروری با این مشخصات پیدا نشد." else "No matching servers found."
                }
            } else {
                serverListEmptyStateBox.visibility = View.GONE
            }
        }
        updateMobileForestConnectionPanel()
        if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
    }

    private lateinit var homeActiveMultiplierBadge: TextView

    private fun makePureNeonCapsule(c1Hex: String, c2Hex: String, borderHex: String): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.parseColor(c1Hex), Color.parseColor(c2Hex))
        ).apply {
            cornerRadius = dpF(99f)
            setStroke(dp(1.2f), Color.parseColor(borderHex))
        }

    private fun applyNeonMultiplierStyleToView(tv: TextView, mult: Double, isFa: Boolean, isLight: Boolean) {
        val rawNum = if (kotlin.math.abs(mult - kotlin.math.round(mult)) < 0.01) {
            "${kotlin.math.round(mult).toInt()}x"
        } else {
            String.format(Locale.US, "%.1fx", mult)
        }
        val num = com.seyyedvpn.client.model.UiDigitLocalizer.digits(rawNum)
        val label: String
        val bg1: String
        val bg2: String
        val bd: String
        val fg: String
        when {
            mult <= 0.001 -> {
                label = if (isFa) "● رایگان • ۰x" else "● Free • 0x"
                bg1 = if (isLight) "#00C985" else "#3600F5A0"
                bg2 = if (isLight) "#06B6D4" else "#3000D9F5"
                bd = if (isLight) "#10E89E" else "#00F5A0"
                fg = if (isLight) "#FFFFFF" else "#67FCE8"
            }
            mult < 0.95 -> {
                label = if (isFa) "● ضریب کمتر $num" else "● Lower $num"
                bg1 = if (isLight) "#00C985" else "#3600F5A0"
                bg2 = if (isLight) "#06B6D4" else "#3000D9F5"
                bd = if (isLight) "#10E89E" else "#00F5A0"
                fg = if (isLight) "#FFFFFF" else "#67FCE8"
            }
            mult >= 2.5 -> {
                label = if (isFa) "● ضریب $num" else "● $num"
                bg1 = if (isLight) "#F43F5E" else "#3BFF2E63"
                bg2 = if (isLight) "#E11D48" else "#33E11D48"
                bd = if (isLight) "#FB7185" else "#FF4D79"
                fg = if (isLight) "#FFFFFF" else "#FFA6C1"
            }
            mult > 1.05 -> {
                label = if (isFa) "● ضریب $num" else "● $num"
                bg1 = if (isLight) "#F59E0B" else "#3BFFB800"
                bg2 = if (isLight) "#EA580C" else "#33FF6B00"
                bd = if (isLight) "#FBBF24" else "#FFD000"
                fg = if (isLight) "#FFFFFF" else "#FFE082"
            }
            else -> {
                label = if (isFa) "● بدون ضریب" else "● 1x"
                bg1 = if (isLight) "#10B981" else "#2E10B981"
                bg2 = if (isLight) "#0D9488" else "#2806B6D4"
                bd = if (isLight) "#34D399" else "#34D399"
                fg = if (isLight) "#FFFFFF" else "#6EE7B7"
            }
        }
        tv.text = label
        tv.setTextColor(Color.parseColor(fg))
        tv.background = makePureNeonCapsule(bg1, bg2, bd)
    }

    private fun updateActiveHeroCard() {
        if (!::activeFlagView.isInitialized) return
        val p = selectedProfile
        if (p == null) {
            activeFlagView.countryCode = "GL"
            activeFlagView.trafficMultiplier = 1.0
            activeNameText.text = if (settings.smartAutoBest) T("SmartAutoTitle") else T("NoLocation")
            activeMetaText.text = if (settings.smartAutoBest) {
                if (settings.language == "fa") "⚡ انتخاب خودکار پینگ و سرعت" else "⚡ Auto Ping + Speed"
            } else "---"
            if (::homeActiveMultiplierBadge.isInitialized) homeActiveMultiplierBadge.visibility = View.GONE
            applyLivePingCapsuleStyle(homeLivePingPill, homeLivePingText, activeSignalView, -1)
            updateConnectedHeroCard()
            return
        }
        val displayProfile = if (latestSnapshot.state == TunnelState.CONNECTED) {
            allProfiles.firstOrNull { it.id == latestSnapshot.activeServerId } ?: p
        } else p

        activeFlagView.countryCode = p.countryCode
        activeFlagView.trafficMultiplier = p.trafficMultiplier
        activeNameText.text = p.name
        if (::homeActiveMultiplierBadge.isInitialized) {
            homeActiveMultiplierBadge.visibility = View.VISIBLE
            applyNeonMultiplierStyleToView(homeActiveMultiplierBadge, p.trafficMultiplier, settings.language == "fa", settings.isLightTheme)
        }
        activeMetaText.text = if (settings.smartAutoBest) "⚡ AUTO • ${p.protocolBadge}" else "🔒 ${p.protocolBadge}"
        applyLivePingCapsuleStyle(homeLivePingPill, homeLivePingText, activeSignalView, displayProfile.latencyMs)
        updateConnectedHeroCard()
    }

    private fun buildMultiplierNeonPill(mult: Double, isFa: Boolean, isLight: Boolean): TextView {
        return TextView(this).apply {
            typeface = AppFonts.bold(this@MainActivity)
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.4f)
            setPadding(dp(8f), 0, dp(8f), 0)
            maxLines = 1
            applyNeonMultiplierStyleToView(this, mult, isFa, isLight)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(20f)
            ).apply {
                marginEnd = dp(6f)
            }
        }
    }

    private fun updateBypassSwitchUi() {
        if (!::bypassIrSwitchBg.isInitialized || !::bypassIrSwitchKnob.isInitialized) return
        val lp = bypassIrSwitchKnob.layoutParams as FrameLayout.LayoutParams
        if (settings.bypassIran) {
            bypassIrSwitchBg.background = makeRoundedBox("#22C55E", "#22C55E", 9f)
            bypassIrSwitchKnob.background = makeCircle("#FFFFFF")
            lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        } else {
            bypassIrSwitchBg.background = makeRoundedBox("#223354", "#223354", 9f)
            bypassIrSwitchKnob.background = makeCircle("#CBD5E1")
            lp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        bypassIrSwitchKnob.layoutParams = lp
    }

    private fun scheduleInternetProviderRefresh() {
        uiScope.launch { refreshInternetProvider() }
    }

    private fun refreshInternetProvider(updatePublicIp: Boolean = false) {
        if (!watchingInternetProvider) return
        val network = internetProviderLookup.physicalNetwork()
        if (network != internetProviderNetwork) {
            internetProviderJob?.cancel()
            internetProviderNetwork = network
            internetProvider = null
            updateInternetProviderUi()
        } else if (internetProviderJob?.isActive == true || (internetProvider != null && !updatePublicIp)) {
            return
        }
        if (network == null) return

        internetProviderJob = uiScope.launch {
            val mobile = withContext(Dispatchers.IO) { internetProviderLookup.mobileProvider(network) }
            if (mobile != null) {
                internetProvider = mobile
                updateInternetProviderUi()
            }
            val showDirectIp = updatePublicIp && latestSnapshot.state == TunnelState.DISCONNECTED
            if (mobile == null || showDirectIp) {
                val res = NetworkTester.fetchDirectIpAndIsp(network = network)
                if (showDirectIp && latestSnapshot.state == TunnelState.DISCONNECTED) {
                    publicIp = res.ip
                    updateIpText()
                }
                if (mobile == null) {
                    var resolved = withContext(Dispatchers.IO) { internetProviderLookup.findByAddress(res.ip) }
                    if (resolved == null && res.ispId.isNotBlank()) {
                        resolved = withContext(Dispatchers.IO) {
                            internetProviderLookup.findById(res.ispId)
                                ?: InternetProvider(
                                    res.ispId,
                                    res.ispNameFa.ifBlank { res.ispId },
                                    res.ispNameEn.ifBlank { res.ispId }
                                )
                        }
                    }
                    internetProvider = resolved
                    updateInternetProviderUi()
                    if (resolved == null && watchingInternetProvider) {
                        delay(2800L)
                        if (watchingInternetProvider && internetProvider == null) {
                            val retryNet = internetProviderLookup.physicalNetwork()
                            if (retryNet != null) {
                                val retryRes = NetworkTester.fetchDirectIpAndIsp(network = retryNet)
                                val retryProv = withContext(Dispatchers.IO) {
                                    internetProviderLookup.findByAddress(retryRes.ip)
                                        ?: retryRes.ispId.takeIf { it.isNotBlank() }?.let { sid ->
                                            internetProviderLookup.findById(sid)
                                                ?: InternetProvider(sid, retryRes.ispNameFa.ifBlank { sid }, retryRes.ispNameEn.ifBlank { sid })
                                        }
                                }
                                if (retryProv != null) {
                                    internetProvider = retryProv
                                    updateInternetProviderUi()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun updateInternetProviderUi() {
        if (!::internetProviderText.isInitialized) return
        val provider = internetProvider
        BackendApi.latestDetectedIspId = provider?.id.orEmpty()
        internetProviderText.text = if (provider == null) T("InternetProviderUnknown")
            else T("InternetProviderConnected").replace("{0}", provider.name(settings.language))
        internetProviderLogo.visibility = if (provider == null) View.GONE else View.VISIBLE
        updateHomeRadarSummaryUi()
        if (providerLogoId != provider?.id) {
            providerLogoId = provider?.id
            providerLogoRequest?.cancel()
            providerLogo = null
            refreshProviderLogo()
            uiScope.launch { refreshIspHealthForProvider() }
            refreshInternetStatusAsync(showLoading = false)
        } else if (provider != null && ispHealthProviderId != provider.id) {
            uiScope.launch { refreshIspHealthForProvider() }
        refreshInternetStatusAsync(showLoading = false)
            refreshInternetStatusAsync(showLoading = false)
        }
        applyInternetProviderLogo(provider, providerLogo)
    }

    private var ispHealthByServerKey = HashMap<String, com.seyyedvpn.client.core.IspHealthBadge>()
    private var ispHealthProviderId: String = ""
    private var ispHealthLastFetchMs: Long = 0L
    private var ispProbeLastSubmitMs: Long = 0L
    private var ispProbeLastIspId: String = ""

    private fun applyIspHealthBadgesToProfiles() {
        val activeIsp = internetProvider?.id.orEmpty()
        val hasMap = activeIsp.isNotBlank() &&
            ispHealthProviderId.equals(activeIsp, ignoreCase = true) &&
            ispHealthByServerKey.isNotEmpty()
        for (p in allProfiles) {
            val h = if (hasMap && p.serverKey.isNotBlank()) ispHealthByServerKey[p.serverKey] else null
            if (h != null) {
                p.ispHealthStatus = h.status
                p.ispHealthLabelFa = h.labelFa
                p.ispHealthLabelEn = h.labelEn
                p.ispHealthAvgMs = h.avgMs
            } else {
                p.ispHealthStatus = ""
                p.ispHealthLabelFa = ""
                p.ispHealthLabelEn = ""
                p.ispHealthAvgMs = 0
            }
        }
    }

    private suspend fun refreshIspHealthForProvider(force: Boolean = false) {
        val ispId = internetProvider?.id.orEmpty()
        if (ispId.isBlank() || vault.sessionToken.isBlank()) {
            if (ispHealthByServerKey.isNotEmpty()) {
                ispHealthByServerKey.clear()
                ispHealthProviderId = ""
                applyIspHealthBadgesToProfiles()
                if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
            }
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && ispHealthProviderId.equals(ispId, ignoreCase = true) && now - ispHealthLastFetchMs < 90_000L) {
            return
        }
        val map = BackendApi.fetchIspHealth(vault.sessionToken, settings.deviceId, ispId) ?: return
        if (!internetProvider?.id.equals(ispId, ignoreCase = true)) return

        ispHealthProviderId = ispId
        ispHealthLastFetchMs = android.os.SystemClock.elapsedRealtime()
        ispHealthByServerKey = HashMap(map)
        applyIspHealthBadgesToProfiles()
        if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
        com.seyyedvpn.client.service.SeyyedVpnWidgetProvider.refreshAll(this@MainActivity)
    }

    private fun reportAnonymousIspProbes(probed: List<ServerProfile>, force: Boolean = false) {
        val ispId = internetProvider?.id.orEmpty()
        if (ispId.isBlank() || vault.sessionToken.isBlank()) return
        if (latestSnapshot.state != TunnelState.DISCONNECTED) return

        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && ispProbeLastIspId.equals(ispId, ignoreCase = true) && now - ispProbeLastSubmitMs < 45_000L) {
            return
        }

        val samples = probed
            .filter { it.serverKey.isNotBlank() && it.latencyMs >= 0 }
            .map { it.serverKey to it.latencyMs }
        if (samples.isEmpty()) return

        ispProbeLastIspId = ispId
        ispProbeLastSubmitMs = now
        uiScope.launch {
            val map = BackendApi.submitIspProbes(vault.sessionToken, settings.deviceId, ispId, samples)
            if (map != null && map.isNotEmpty() && internetProvider?.id.equals(ispId, ignoreCase = true)) {
                ispHealthProviderId = ispId
                ispHealthLastFetchMs = android.os.SystemClock.elapsedRealtime()
                ispHealthByServerKey = HashMap(map)
                applyIspHealthBadgesToProfiles()
                if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
            }
        }
    }

    private val ispLogoAssetCache = HashMap<String, android.graphics.Bitmap>()

    private fun applyInternetProviderLogo(provider: InternetProvider?, logo: InternetProviderLogo?) {
        val isCustom = logo?.isCustom == true
        val backgroundColor = if (provider?.id == "hiweb") "#181E2F" else "#FFFFFF"
        internetProviderLogo.background = if (isCustom) null
            else makeRoundedBox(backgroundColor, backgroundColor, 4f)
        val padding = if (isCustom) 0 else dp(2f)
        internetProviderLogo.setPadding(padding, padding, padding, padding)
        val bitmap = logo?.bitmap ?: provider?.let { prov ->
            ispLogoAssetCache[prov.logoPath] ?: try {
                assets.open(prov.logoPath).use(BitmapFactory::decodeStream)?.also { bmp ->
                    ispLogoAssetCache[prov.logoPath] = bmp
                }
            } catch (_: Exception) {
                null
            }
        }
        internetProviderLogo.setImageBitmap(bitmap)
    }

    private fun refreshProviderLogo() {
        val provider = internetProvider ?: return
        if (!watchingInternetProvider || providerLogoRequest?.isActive == true) return
        providerLogoRequest = uiScope.launch {
            val logo = withContext(Dispatchers.IO) { internetProviderLookup.fetchLogo(provider) }
            if (logo != null && internetProvider?.id == provider.id && watchingInternetProvider) {
                providerLogo = logo
                applyInternetProviderLogo(provider, logo)
            }
        }
    }

    private fun updateIpText() {
        publicIpText.text = when {
            ipMasked -> "🌐 •••.•••.•••.•••"
            publicIp.startsWith("---") -> "🌐 $publicIp"
            else -> "🌐 $publicIp  📋"
        }
        updateConnectedHeroCard()
    }

    private fun pingSingleServerUnlocked(target: ServerProfile) {
        val isFa = settings.language == "fa"
        target.latencyMs = -2
        updateActiveHeroCard()
        if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()

        uiScope.launch {
            ensureFreshParsedProfiles()
            val isActiveConn = latestSnapshot.state == TunnelState.CONNECTED && latestSnapshot.activeServerId == target.id
            val ms = if (isActiveConn) {
                val d = withContext(Dispatchers.IO) { SeyyedVpnService.measureActiveDelayMs() }
                if (d > 0L) d.toInt() else NetworkTester.pingOne(target, settings)
            } else {
                NetworkTester.pingOne(target, settings)
            }
            target.latencyMs = ms
            refreshVisibleServers()
            updateActiveHeroCard()
            toast(
                if (ms > 0) (if (isFa) "پینگ ${target.name}: $ms ms" else "${target.name}: $ms ms")
                else (if (isFa) "${target.name}: عدم پاسخ (اتصال همچنان باز است)" else "${target.name}: Timeout (still unlocked)")
            )
        }
    }

    private fun pingCountryGroupUnlocked(group: MobileCountryGroup) {
        if (group.nodes.isEmpty()) return
        val isFa = settings.language == "fa"
        val targetIds = group.nodes.map { it.id }.toSet()
        group.nodes.forEach { it.latencyMs = -2 }
        if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
        toast(if (isFa) "در حال تست پینگ ${group.countryName}..." else "Pinging ${group.countryName}...")

        uiScope.launch {
            ensureFreshParsedProfiles()
            val liveTargets = allProfiles.filter { it.id in targetIds }.ifEmpty { group.nodes }
            liveTargets.forEach { it.latencyMs = -2 }
            if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
            NetworkTester.pingAll(liveTargets, settings) {
                if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()
            }
            refreshVisibleServers()
            updateActiveHeroCard()
        }
    }

    private fun connectToForestServer(p: ServerProfile) {
        if (settings.smartAutoBest) {
            settings.smartAutoBest = false
            updateSmartAutoBestUi()
            notifyServiceSmartAutoRefresh()
        }
        val alreadyConnectedHere = latestSnapshot.state == TunnelState.CONNECTED && latestSnapshot.activeServerId == p.id
        selectedProfile = p
        settings.selectedServerId = p.id
        storage.saveSettings(settings)
        updateActiveHeroCard()
        applySnapshotToHero(latestSnapshot)
        if (::serverAdapter.isInitialized) serverAdapter.notifyDataSetChanged()

        // Always glide smoothly back to Home Screen so user sees the live connection & power ring!
        if (currentScreen == "Servers") {
            closeServersSheetAnimated()
        } else if (currentScreen != "Home") {
            navigateToScreenAnimated("Home")
        }

        if (!alreadyConnectedHere) {
            requestAndStartVpn(p, fromPowerButton = true)
        }
    }

    private inner class ServerListAdapter : BaseAdapter() {
        override fun getCount(): Int = if (serverListCompactMode) visibleProfiles.size else mobileCountryGroups.size
        override fun getItem(position: Int): Any = if (serverListCompactMode) visibleProfiles[position] else mobileCountryGroups[position]
        override fun getItemId(position: Int): Long = position.toLong()

        private fun buildMasterServerRow(
            p: ServerProfile,
            displayTitle: String,
            dupTagNum: Int,
            isBestFastest: Boolean,
            activeId: String,
            tk: com.seyyedvpn.client.ui.ServerListTokens,
            isFa: Boolean,
            dir: Int,
            showInlineFlag: Boolean
        ): View {
            val isIpv6Node = isProfileIpv6Node(p)
            val isTimeout = p.latencyMs == 0
            val isNodeConnected = activeId.isNotBlank() && p.id == activeId
            val isSelectedNow = isNodeConnected || (selectedProfile?.id == p.id)

            val nodeRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
                minimumHeight = dp(58f)
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                background = when {
                    isNodeConnected -> makeRawRoundedBox(
                        tk.selectedServerSurface,
                        tk.success,
                        12f,
                        1.25f
                    )
                    isSelectedNow -> makeRawRoundedBox(
                        tk.selectedServerSurface,
                        tk.activeBorder,
                        12f,
                        1.15f
                    )
                    else -> makeRawRoundedBox(
                        tk.primarySurface,
                        tk.defaultBorder,
                        12f,
                        0.85f
                    )
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(4f)
                }
                // Offline/timeout servers are visually dimmed but NEVER locked
                alpha = if (isTimeout) 0.58f else 1.0f
                setOnClickListener { connectToForestServer(p) }
            }

            // 1. Circular Selection / Connected Indicator (21dp)
            val radioOrb = FrameLayout(this@MainActivity).apply {
                background = when {
                    isNodeConnected -> makeRawRoundedBox(tk.success, tk.success, 99f)
                    isSelectedNow -> makeRawRoundedBox(tk.primaryAccent, tk.primaryAccent, 99f)
                    else -> makeRawRoundedBox("#00000000", tk.offline, 99f, 1.5f)
                }
                layoutParams = LinearLayout.LayoutParams(dp(21f), dp(21f)).apply {
                    marginEnd = dp(9f)
                }
            }
            if (isNodeConnected || isSelectedNow) {
                radioOrb.addView(com.seyyedvpn.client.ui.ServerListVectorIconView(this@MainActivity, "check").apply {
                    tintColor = if (isNodeConnected && !tk.isLight) Color.parseColor("#090B15") else Color.WHITE
                    layoutParams = FrameLayout.LayoutParams(dp(13f), dp(13f), Gravity.CENTER)
                })
            }
            nodeRow.addView(radioOrb)

            // Optional inline flag in Compact Flat mode
            if (showInlineFlag) {
                nodeRow.addView(CountryFlagView(this@MainActivity).apply {
                    countryCode = p.countryCode.ifBlank { "GL" }.uppercase(Locale.ROOT)
                    isCircular = false
                    trafficMultiplier = 1.0
                    layoutParams = LinearLayout.LayoutParams(dp(24f), dp(17f)).apply {
                        marginEnd = dp(8f)
                    }
                })
            }

            // 2. Center Flexible Column (Server Name + Metadata + Multiplier + Protocol)
            val infoCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = dir
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8f)
                }
            }

            val titleLine = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
            }
            titleLine.addView(TextView(this@MainActivity).apply {
                text = displayTitle
                typeface = AppFonts.bold(this@MainActivity)
                setTextColor(Color.parseColor(tk.textPrimary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.4f)
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (dupTagNum > 0) {
                val tagStr = if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits("$dupTagNum") else "$dupTagNum"
                titleLine.addView(TextView(this@MainActivity).apply {
                    text = tagStr
                    typeface = AppFonts.bold(this@MainActivity)
                    setTextColor(Color.parseColor(if (isSelectedNow) tk.secondaryAccent else tk.textSecondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    background = makeRawRoundedBox(tk.elevatedSurface, tk.defaultBorder, 6f)
                    setPadding(dp(5.5f), dp(1f), dp(5.5f), dp(1f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(5f)
                    }
                })
            }
            if (isIpv6Node) {
                titleLine.addView(TextView(this@MainActivity).apply {
                    text = "IPv6"
                    typeface = AppFonts.spaceMedium(this@MainActivity)
                    setTextColor(Color.parseColor(if (tk.isLight) "#0284C7" else "#38BDF8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    includeFontPadding = false
                    background = makeRawRoundedBox(if (tk.isLight) "#E0F2FE" else "#12263A", if (tk.isLight) "#7DD3FC" else "#1D4D74", 5f)
                    setPadding(dp(4.5f), dp(1f), dp(4.5f), dp(1f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(5f)
                    }
                })
            }
            infoCol.addView(titleLine)

            // Line 2: Traffic Multiplier (interactive info modal) + Protocol + Real Status/Descriptor
            val metaLine = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4f)
                }
            }

            // Traffic Consumption Multiplier Badge (Section 19 — tap opens explanation modal)
            val (mFg, mBg, mBd) = com.seyyedvpn.client.ui.ServerListBadgeHelper.multiplierColors(p.trafficMultiplier, tk)
            val multStr = com.seyyedvpn.client.ui.ServerListBadgeHelper.formatMultiplier(p.trafficMultiplier)
            metaLine.addView(TextView(this@MainActivity).apply {
                text = multStr
                typeface = AppFonts.spaceBold(this@MainActivity)
                setTextColor(Color.parseColor(mFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.6f)
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                includeFontPadding = false
                gravity = Gravity.CENTER
                minimumWidth = dp(38f)
                background = makeRawRoundedBox(mBg, mBd, 9f, 1f)
                setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6f)
                }
                setOnClickListener {
                    com.seyyedvpn.client.ui.ServerListBadgeHelper.showMultiplierInfoDialog(
                        this@MainActivity,
                        p.trafficMultiplier,
                        isFa,
                        tk
                    )
                }
            })

            // Protocol Label (Section 20 — distinct muted purple outline)
            val protoTxt = when (p.protocol.uppercase(Locale.ROOT)) {
                "SHADOWSOCKS" -> "SS"
                "HYSTERIA2" -> "HY2"
                else -> p.protocol.uppercase(Locale.ROOT)
            }
            metaLine.addView(TextView(this@MainActivity).apply {
                text = protoTxt
                typeface = AppFonts.spaceMedium(this@MainActivity)
                setTextColor(Color.parseColor(tk.secondaryAccent))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                includeFontPadding = false
                background = makeRawRoundedBox(
                    if (tk.isLight) "#F3EEFF" else "#1A1630",
                    if (tk.isLight) "#D8C8FE" else "#3C2D6B",
                    7f,
                    0.9f
                )
                setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6f)
                }
            })

            // Real Secondary Descriptor (only when backed by actual state/data)
            val descriptor: Pair<String, String>? = when {
                isNodeConnected -> (if (isFa) "متصل" else "Connected") to tk.success
                !isTimeout && isBestFastest -> (if (isFa) "سریع‌ترین" else "Fastest") to tk.success
                !isTimeout && p.trafficMultiplier < 0.99 -> (if (isFa) "کم‌مصرف" else "Low usage") to tk.success
                !isTimeout && p.ispHealthStatus == "excellent" -> (if (isFa) "پایدار" else "Stable") to tk.textSecondary
                else -> null
            }
            if (descriptor != null) {
                metaLine.addView(TextView(this@MainActivity).apply {
                    text = descriptor.first
                    typeface = AppFonts.bold(this@MainActivity)
                    setTextColor(Color.parseColor(descriptor.second))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
                    includeFontPadding = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    background = makeRawRoundedBox(
                        if (tk.isLight) "#EEF2F7" else "#171C2E",
                        if (tk.isLight) "#D4DCE8" else "#2B324A",
                        6f,
                        0.8f
                    )
                    setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(2f)
                    }
                })
            }

            infoCol.addView(metaLine)
            nodeRow.addView(infoCol)

            // 3. Ping Value + 4-Bar Signal Indicator (Section 21 — LTR, tap to ping single server)
            val nodePingStr = when {
                p.latencyMs > 0 -> "${p.latencyMs} ms"
                p.latencyMs == -2 -> "..."
                p.latencyMs == 0 -> if (isFa) "عدم پاسخ" else "Timeout"
                else -> "—"
            }
            val nodePingColor = com.seyyedvpn.client.ui.ServerListBadgeHelper.pingColorHex(p.latencyMs, tk)
            val singlePingBox = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(2f)
                }
                setOnClickListener { pingSingleServerUnlocked(p) }
            }
            singlePingBox.addView(TextView(this@MainActivity).apply {
                text = nodePingStr
                typeface = AppFonts.spaceMedium(this@MainActivity)
                setTextColor(Color.parseColor(nodePingColor))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(5f)
                }
            })
            singlePingBox.addView(SignalBarsView(this@MainActivity).apply {
                latencyMs = p.latencyMs
                healthyColorOverride = Color.parseColor(tk.success)
                unlitColorOverride = Color.parseColor(tk.signalUnlit)
                layoutParams = LinearLayout.LayoutParams(dp(14f), dp(11f))
            })
            nodeRow.addView(singlePingBox)

            // 4. Independent Favorite Star Button (Section 22 — 36dp target)
            val starTouch = FrameLayout(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34f), dp(36f))
                contentDescription = if (p.isFavorite) {
                    if (isFa) "حذف از محبوب‌ها" else "Remove from favorites"
                } else {
                    if (isFa) "افزودن به محبوب‌ها" else "Add to favorites"
                }
                setOnClickListener {
                    p.isFavorite = !p.isFavorite
                    uiScope.launch(Dispatchers.IO) { storage.saveVault(vault) }
                    refreshVisibleServers()
                }
            }
            starTouch.addView(com.seyyedvpn.client.ui.ServerListVectorIconView(this@MainActivity, "star").apply {
                filled = p.isFavorite
                tintColor = Color.parseColor(if (p.isFavorite) tk.warning else tk.textMuted)
                layoutParams = FrameLayout.LayoutParams(dp(17f), dp(17f), Gravity.CENTER)
            })
            nodeRow.addView(starTouch)

            // TalkBack Accessibility Announcement (Section 28)
            nodeRow.contentDescription = if (isFa) {
                "$displayTitle، ضریب $multStr، پروتکل $protoTxt، پینگ $nodePingStr${if (isNodeConnected) "، متصل" else ""}"
            } else {
                "$displayTitle, multiplier $multStr, protocol $protoTxt, ping $nodePingStr${if (isNodeConnected) ", connected" else ""}"
            }

            return nodeRow
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val isFa = settings.language == "fa"
            val tk = com.seyyedvpn.client.ui.ServerListTokens.forTheme(settings.isLightTheme)
            val dir = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            val activeId = if (latestSnapshot.state != TunnelState.DISCONNECTED) latestSnapshot.activeServerId else ""

            // Compact Flat View Mode (Section 13)
            if (serverListCompactMode) {
                val p = visibleProfiles[position]
                val cc = p.countryCode.ifBlank { "GL" }.uppercase(Locale.ROOT)
                val cName = CountryDetector.getCountryName(cc, if (isFa) "fa" else "en")
                val title = resolveMobileServerCityTitle(p, cName, position, isFa)
                val wrap = FrameLayout(this@MainActivity).apply {
                    setPadding(0, 0, 0, dp(3f))
                }
                wrap.addView(
                    buildMasterServerRow(
                        p = p,
                        displayTitle = title,
                        dupTagNum = 0,
                        isBestFastest = position == 0 && p.latencyMs > 0,
                        activeId = activeId,
                        tk = tk,
                        isFa = isFa,
                        dir = dir,
                        showInlineFlag = true
                    )
                )
                return wrap
            }

            // Expandable Country Group Mode (Sections 14-17)
            val grp = mobileCountryGroups[position]
            val isSearching = searchQuery.isNotBlank() || serverListFilterMode != "all" || serverListProtocolFilter != "all"
            val isExpanded = isSearching || (mobileExpandedCountries[grp.countryCode] == true)
            val hasActiveInGroup = activeId.isNotBlank() && grp.nodes.any { it.id == activeId }
            val hasSelectedInGroup = hasActiveInGroup || (selectedProfile != null && grp.nodes.any { it.id == selectedProfile?.id })

            val outerItem = FrameLayout(this@MainActivity).apply {
                setPadding(0, 0, 0, dp(8f))
            }

            val containerBg = if (isExpanded) tk.expandedCountrySurface else tk.primarySurface
            val containerBorder = when {
                hasActiveInGroup -> tk.success
                isExpanded && hasSelectedInGroup -> tk.activeBorder
                hasSelectedInGroup -> tk.activeBorder
                else -> tk.defaultBorder
            }
            val containerStroke = if (hasActiveInGroup || (isExpanded && hasSelectedInGroup)) 1.3f else 1f
            val containerRadius = if (isExpanded) 18f else 16f

            val countryCard = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = dir
                background = makeRawRoundedBox(containerBg, containerBorder, containerRadius, containerStroke)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }

            // 1. Country Header Row (Section 15 — tap ONLY expands/collapses, never connects)
            val countryRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
                minimumHeight = dp(58f)
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                setOnClickListener {
                    val next = !(mobileExpandedCountries[grp.countryCode] == true)
                    mobileExpandedCountries[grp.countryCode] = next
                    if (next) mobileAnimatingExpandCode = grp.countryCode
                    notifyDataSetChanged()
                }
            }

            // Rectangular Country Flag (32x24dp)
            countryRow.addView(CountryFlagView(this@MainActivity).apply {
                countryCode = grp.countryCode
                isCircular = false
                trafficMultiplier = 1.0
                layoutParams = LinearLayout.LayoutParams(dp(32f), dp(24f)).apply {
                    marginEnd = dp(12f)
                }
            })

            // Country Name + Server Count stacked cleanly (Section 15)
            val countryTitleCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = dir
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8f)
                }
            }
            countryTitleCol.addView(TextView(this@MainActivity).apply {
                text = grp.countryName
                typeface = AppFonts.bold(this@MainActivity)
                setTextColor(Color.parseColor(tk.textPrimary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.2f)
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val subInfoLine = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2f)
                }
            }
            subInfoLine.addView(TextView(this@MainActivity).apply {
                text = if (isFa) {
                    com.seyyedvpn.client.model.UiDigitLocalizer.digits("${grp.nodes.size} سرور")
                } else {
                    "${grp.nodes.size} servers"
                }
                typeface = AppFonts.regular(this@MainActivity)
                setTextColor(Color.parseColor(tk.textSecondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                includeFontPadding = false
                maxLines = 1
            })
            val multSummary = com.seyyedvpn.client.ui.ServerListBadgeHelper.countryMultiplierSummary(grp.nodes)
            if (multSummary.isNotBlank()) {
                subInfoLine.addView(TextView(this@MainActivity).apply {
                    text = " • "
                    setTextColor(Color.parseColor(tk.textMuted))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    includeFontPadding = false
                })
                subInfoLine.addView(TextView(this@MainActivity).apply {
                    text = multSummary
                    typeface = AppFonts.spaceMedium(this@MainActivity)
                    setTextColor(Color.parseColor(tk.textSecondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    includeFontPadding = false
                })
            }
            countryTitleCol.addView(subInfoLine)
            countryRow.addView(countryTitleCol)

            // Best Valid Ping + 4-Bar Signal (Live computed from grp.nodes — tap pings all servers in this country!)
            val liveBestMs = grp.nodes.filter { it.latencyMs > 0 }.minOfOrNull { it.latencyMs } ?: Int.MAX_VALUE
            val hasPing = liveBestMs < Int.MAX_VALUE
            val anyTesting = grp.nodes.any { it.latencyMs == -2 }
            val allTimeout = grp.nodes.isNotEmpty() && grp.nodes.all { it.latencyMs == 0 }
            val countryPingText = when {
                anyTesting -> "..."
                hasPing -> "$liveBestMs ms"
                allTimeout -> if (isFa) "عدم پاسخ" else "Timeout"
                else -> "—"
            }
            val countryPingHex = when {
                anyTesting -> tk.secondaryAccent
                hasPing -> com.seyyedvpn.client.ui.ServerListBadgeHelper.pingColorHex(liveBestMs, tk)
                allTimeout -> tk.error
                else -> tk.textMuted
            }

            val countryPingTouch = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                isClickable = true
                isFocusable = true
                background = makeRawRoundedBox(
                    if (anyTesting) (if (tk.isLight) "#F1ECFF" else "#1D1736") else "#00000000",
                    if (anyTesting) tk.activeBorder else "#00000000",
                    8f,
                    0.9f
                )
                setPadding(dp(9f), dp(7f), dp(9f), dp(7f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(4f)
                }
                setOnClickListener { pingCountryGroupUnlocked(grp) }
            }
            countryPingTouch.addView(TextView(this@MainActivity).apply {
                text = countryPingText
                typeface = AppFonts.spaceMedium(this@MainActivity)
                setTextColor(Color.parseColor(countryPingHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6f)
                }
            })
            countryPingTouch.addView(SignalBarsView(this@MainActivity).apply {
                latencyMs = when {
                    anyTesting -> -2
                    hasPing -> liveBestMs
                    allTimeout -> 0
                    else -> -1
                }
                healthyColorOverride = Color.parseColor(tk.success)
                unlitColorOverride = Color.parseColor(tk.signalUnlit)
                layoutParams = LinearLayout.LayoutParams(dp(15f), dp(12f))
            })
            countryRow.addView(countryPingTouch)

            // Expand / Collapse Chevron
            countryRow.addView(com.seyyedvpn.client.ui.ServerListVectorIconView(
                this@MainActivity,
                if (isExpanded) "chevron_up" else "chevron_down"
            ).apply {
                tintColor = Color.parseColor(if (isExpanded) tk.secondaryAccent else tk.textSecondary)
                layoutParams = LinearLayout.LayoutParams(dp(16f), dp(16f))
            })

            countryCard.addView(countryRow)

            // 2. Expanded Unified Server Rows Container (Section 16 — no nested double-card clutter)
            if (isExpanded) {
                val dividerLine = View(this@MainActivity).apply {
                    setBackgroundColor(Color.parseColor(tk.divider))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
                        setMargins(dp(12f), 0, dp(12f), dp(4f))
                    }
                }
                countryCard.addView(dividerLine)

                val expandedRowsHost = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = dir
                    setPadding(dp(8f), dp(0f), dp(8f), dp(8f))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }

                if (mobileAnimatingExpandCode == grp.countryCode) {
                    mobileAnimatingExpandCode = null
                    expandedRowsHost.alpha = 0f
                    expandedRowsHost.translationY = -dpF(4f)
                    expandedRowsHost.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(190L)
                        .setInterpolator(DecelerateInterpolator(1.4f))
                        .start()
                }

                val showAll = isSearching || mobileShowAllCountries.contains(grp.countryCode)
                val initialCap = 5
                val visibleCount = if (showAll) grp.nodes.size else minOf(grp.nodes.size, initialCap)

                val rawTitles = grp.nodes.mapIndexed { idx, p ->
                    resolveMobileServerCityTitle(p, grp.countryName, idx, isFa)
                }
                val titleFreq = rawTitles.groupingBy { it.lowercase(Locale.ROOT) }.eachCount()
                val titleSeen = HashMap<String, Int>()
                val bestNodeId = grp.nodes.firstOrNull { it.latencyMs > 0 }?.id ?: grp.nodes.firstOrNull()?.id

                for (i in 0 until visibleCount) {
                    val p = grp.nodes[i]
                    val keyLow = rawTitles[i].lowercase(Locale.ROOT)
                    val dupTotal = titleFreq[keyLow] ?: 0
                    val dupTagNum = if (dupTotal > 1) {
                        val seq = (titleSeen[keyLow] ?: 0) + 1
                        titleSeen[keyLow] = seq
                        seq
                    } else 0
                    val isBestFastest = p.latencyMs > 0 && p.id == bestNodeId && i == 0

                    expandedRowsHost.addView(
                        buildMasterServerRow(
                            p = p,
                            displayTitle = rawTitles[i],
                            dupTagNum = dupTagNum,
                            isBestFastest = isBestFastest,
                            activeId = activeId,
                            tk = tk,
                            isFa = isFa,
                            dir = dir,
                            showInlineFlag = false
                        )
                    )
                }

                if (!isSearching && grp.nodes.size > initialCap) {
                    val remaining = grp.nodes.size - initialCap
                    val moreRow = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        layoutDirection = dir
                        minimumHeight = dp(40f)
                        setPadding(0, dp(8f), 0, dp(4f))
                        setOnClickListener {
                            if (showAll) mobileShowAllCountries.remove(grp.countryCode)
                            else mobileShowAllCountries.add(grp.countryCode)
                            notifyDataSetChanged()
                        }
                    }
                    moreRow.addView(TextView(this@MainActivity).apply {
                        text = if (showAll) {
                            if (isFa) "نمایش کمتر" else "Show fewer"
                        } else {
                            if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits("نمایش $remaining سرور دیگر")
                            else "Show $remaining more"
                        }
                        typeface = AppFonts.bold(this@MainActivity)
                        setTextColor(Color.parseColor(tk.secondaryAccent))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = dp(5f)
                        }
                    })
                    moreRow.addView(com.seyyedvpn.client.ui.ServerListVectorIconView(
                        this@MainActivity,
                        if (showAll) "chevron_up" else "chevron_down"
                    ).apply {
                        tintColor = Color.parseColor(tk.secondaryAccent)
                        layoutParams = LinearLayout.LayoutParams(dp(14f), dp(14f))
                    })
                    expandedRowsHost.addView(moreRow)
                }

                countryCard.addView(expandedRowsHost)
            }

            outerItem.addView(countryCard)
            return outerItem
        }
    }

    private inner class SubListAdapter : BaseAdapter() {
        override fun getCount(): Int = vault.externalSubs.size
        override fun getItem(position: Int): SubscriptionItem = vault.externalSubs[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val sub = getItem(position)
            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = makeRoundedBox(bgCard, borderCol, 16f)
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            }
            val top = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) }
            }
            tCol.addView(makeLabel(sub.name, 13.5f, txtPrimary, bold = true).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
            tCol.addView(makeLabel("🔒 ${sub.serverCount} locked servers", 11f, txtMuted).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            })
            top.addView(tCol)

            top.addView(makeChip("↻", bgInput, borderCol, "#A78BFA").apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6f) }
                setOnClickListener {
                    uiScope.launch {
                        try {
                            val prevForSub = vault.externalProfiles.filter { it.subscriptionId == sub.id }
                            val reserved = HashSet<String>().apply {
                                vault.accountProfiles.forEach { if (it.id.isNotBlank()) add(it.id) }
                                vault.externalProfiles.filter { it.subscriptionId != sub.id }.forEach { if (it.id.isNotBlank()) add(it.id) }
                            }
                            val fetched = SubscriptionFetcher.fetch(sub)
                            ServerProfile.mergePreservingLocalState(prevForSub, fetched, reserved)
                            vault.externalProfiles.removeAll { it.subscriptionId == sub.id }
                            vault.externalProfiles.addAll(fetched)
                            storage.saveVault(vault)
                            rebuildCombinedProfiles()
                            notifyDataSetChanged()
                            refreshVisibleServers()
                            toast("${sub.name} (${fetched.size})")
                        } catch (e: Exception) {
                            toast("Error: ${e.message}")
                        }
                    }
                }
            })

            top.addView(makeChip("🗑", bgInput, borderCol, "#FB7185").apply {
                setOnClickListener {
                    vault.externalSubs.remove(sub)
                    vault.externalProfiles.removeAll { it.subscriptionId == sub.id }
                    storage.saveVault(vault)
                    rebuildCombinedProfiles()
                    notifyDataSetChanged()
                    refreshVisibleServers()
                }
            })
            card.addView(top)

            val quotaRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8f), 0, dp(4f))
            }
            quotaRow.addView(makeLabel(sub.usageText, 11f, txtSecondary).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.START
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            quotaRow.addView(makeLabel(sub.expiryText, 11f, "#A78BFA", bold = true).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.END
            })
            card.addView(quotaRow)

            card.addView(ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; progress = sub.usagePercent
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5f))
            })

            return card
        }
    }

    // ==================== VIEW HELPERS ====================

    private fun makeLabel(txt: String, sp: Float, hexColor: String, bold: Boolean = false): TextView {
        return TextView(this).apply {
            text = txt
            typeface = if (bold) AppFonts.bold(this@MainActivity) else AppFonts.regular(this@MainActivity)
            includeFontPadding = false
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(hexColor))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        }
    }

    private fun makeEdit(hintTxt: String, ltr: Boolean = false, password: Boolean = false): EditText {
        return EditText(this).apply {
            hint = hintTxt
            typeface = AppFonts.regular(this@MainActivity)
            setHintTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtMuted))
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
            if (ltr) layoutDirection = View.LAYOUT_DIRECTION_LTR
            if (password) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = makeRoundedBox(bgInput, borderCol, 12f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }
    }

    private fun makeChip(label: String, bgHex: String, strokeHex: String, textHex: String): TextView {
        return TextView(this).apply {
            text = label
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            background = makeRoundedBox(bgHex, strokeHex, 11f)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
        }
    }

    private fun makeRoundedBox(bgHex: String, strokeHex: String, cornerDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(cornerDp)
            setColor(com.seyyedvpn.client.ThemeRemap.pc(bgHex))
            setStroke(dp(1f), com.seyyedvpn.client.ThemeRemap.pc(strokeHex))
        }
    }

    private fun makeAccentGradient(cornerDp: Float): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                com.seyyedvpn.client.ThemeRemap.pc("#3B5BFF"),
                com.seyyedvpn.client.ThemeRemap.pc("#6D4AFF"),
                com.seyyedvpn.client.ThemeRemap.pc("#8B5CF6")
            )
        ).apply {
            cornerRadius = dpF(cornerDp)
            setStroke(dp(1f), Color.argb(72, 255, 255, 255))
        }
    }

    private fun makeEmeraldGradient(cornerDp: Float): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                com.seyyedvpn.client.ThemeRemap.pc("#059669"),
                com.seyyedvpn.client.ThemeRemap.pc("#10B981"),
                com.seyyedvpn.client.ThemeRemap.pc("#34D399")
            )
        ).apply {
            cornerRadius = dpF(cornerDp)
            setStroke(dp(1f), Color.argb(72, 255, 255, 255))
        }
    }

    private fun makeCircle(colorHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(com.seyyedvpn.client.ThemeRemap.pc(colorHex))
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // ==================== SCREEN 6: VIBEFARSI USAGE & PER-LINK ANALYTICS ====================

    private fun buildUsageAnalyticsScreen(): LinearLayout {
        val isFa = settings.language == "fa"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // Top Chrome Header
        val header = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(14f), dp(10f), dp(14f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val backBtn = makeChip("←", bgCard, borderCol, txtPrimary).apply {
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(dp(36f), dp(36f), Gravity.START or Gravity.CENTER_VERTICAL)
            setOnClickListener { navigateToScreenAnimated("Home") }
        }
        header.addView(backBtn)

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        titleCol.addView(makeLabel(if (isFa) "آمار و نمودار جامع مصرف" else "Traffic & Link Analytics", 14.5f, txtPrimary, bold = true).apply {
            gravity = Gravity.CENTER
        })
        titleCol.addView(makeLabel(if (isFa) "پایش لحظه‌ای ترافیک کلی و پرمصرف‌ترین لینک‌ها" else "Overall timeline & per-link breakdown", 9.6f, txtMuted).apply {
            gravity = Gravity.CENTER
        })
        header.addView(titleCol)

        val resetBtn = makeChip(if (isFa) "↺ بازنشانی" else "↺ Reset", bgCard, borderCol, txtSecondary).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(if (isFa) "بازنشانی آمار مصرف" else "Reset Usage History")
                    .setMessage(if (isFa) "آیا مطمئن هستید که تمام تاریخچه و نمودارهای مصرف ثبت‌شده در برنامه صفر شود؟" else "Reset all locally recorded traffic and per-link usage history?")
                    .setPositiveButton(if (isFa) "بله، صفر شود" else "Reset") { _, _ ->
                        UsageAnalyticsManager.resetAll(this@MainActivity)
                        usageSelectedLinkKey = null
                        refreshUsageAnalyticsUi()
                        toast(if (isFa) "آمار مصرف بازنشانی شد" else "Usage history reset")
                    }
                    .setNegativeButton(if (isFa) "انصراف" else "Cancel", null)
                    .show()
            }
        }
        header.addView(resetBtn)
        root.addView(header)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(4f), dp(14f), dp(22f))
        }

        // 1. Top 2x2 VibeFarsi Summary KPI Grid
        val kpiRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        val kpiCard1 = FrameLayout(this).apply {
            background = makeRoundedBox(bgCard, borderCol, 12f)
            setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4f) }
        }
        val kpi1Col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        kpi1Col.addView(makeLabel(if (isFa) "کل مصرف ثبت‌شده" else "Total Recorded", 10.0f, txtMuted, bold = true))
        usageKpiTotalVal = makeLabel("0 MB", 14.8f, "#FFA640", bold = true).apply { setPadding(0, dp(2f), 0, dp(1f)) }
        kpi1Col.addView(usageKpiTotalVal)
        usageKpiTotalSub = makeLabel("↓ 0 MB • ↑ 0 MB", 9.4f, txtSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        kpi1Col.addView(usageKpiTotalSub)
        kpiCard1.addView(kpi1Col)
        usageHeroSparkline = VibeFarsiSparklineView(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(62f), dp(24f), Gravity.END or Gravity.TOP)
        }
        kpiCard1.addView(usageHeroSparkline)

        val kpiCard2 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 12f)
            setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4f) }
        }
        kpiCard2.addView(makeLabel(if (isFa) "مصرف امروز" else "Today's Usage", 10.0f, txtMuted, bold = true))
        usageKpiTodayVal = makeLabel("0 MB", 14.8f, "#2ACC8A", bold = true).apply { setPadding(0, dp(2f), 0, dp(1f)) }
        kpiCard2.addView(usageKpiTodayVal)
        usageKpiTodaySub = makeLabel("", 9.4f, txtSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        kpiCard2.addView(usageKpiTodaySub)
        kpiRow1.addView(kpiCard1)
        kpiRow1.addView(kpiCard2)
        content.addView(kpiRow1)

        val kpiRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        val kpiCard3 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 12f)
            setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4f) }
        }
        kpiCard3.addView(makeLabel(if (isFa) "پرمصرف‌ترین لینک" else "Most Used Link", 10.0f, txtMuted, bold = true))
        val topLinkRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3f), 0, dp(2f))
        }
        usageKpiTopFlag = CountryFlagView(this).apply {
            countryCode = "GL"
            isCircular = false
            layoutParams = LinearLayout.LayoutParams(dp(22f), dp(15f)).apply { marginEnd = dp(6f) }
        }
        usageKpiTopVal = makeLabel("—", 13.0f, txtPrimary, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        topLinkRow.addView(usageKpiTopFlag)
        topLinkRow.addView(usageKpiTopVal)
        kpiCard3.addView(topLinkRow)
        usageKpiTopSub = makeLabel("", 9.4f, "#4895EF", bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        kpiCard3.addView(usageKpiTopSub)

        val kpiCard4 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 12f)
            setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4f) }
        }
        kpiCard4.addView(makeLabel(if (isFa) "زمان اتصال و رکورد سرعت" else "Active Time & Peak", 10.0f, txtMuted, bold = true))
        usageKpiTimeVal = makeLabel("0m", 13.2f, "#A855F7", bold = true).apply {
            setPadding(0, dp(2f), 0, dp(1f))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        kpiCard4.addView(usageKpiTimeVal)
        usageKpiTimeSub = makeLabel("", 9.4f, txtSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        kpiCard4.addView(usageKpiTimeSub)
        kpiRow2.addView(kpiCard3)
        kpiRow2.addView(kpiCard4)
        content.addView(kpiRow2)

        // 1.5. Cloud Multi-Device, Cross-Platform (Android/Windows) & Owner Sub-Users Card
        val cloudCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, "#444895EF", 12f)
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        val cloudHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        val cloudTitleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        cloudTitleCol.addView(makeLabel(if (isFa) "📱💻 آمار مصرف دستگاه‌ها و پلتفرم‌ها" else "📱💻 Multi-Device & Cross-Platform Usage", 12.8f, txtPrimary, bold = true))
        cloudTitleCol.addView(makeLabel(if (isFa) "تفکیک این دستگاه، اندروید، ویندوز و مجموع کل مصرف" else "This device, Android, Windows & combined totals", 9.5f, txtMuted))
        cloudHdr.addView(cloudTitleCol)
        cloudHdr.addView(makeChip(if (isFa) "↻ همگام‌سازی" else "↻ Sync", bgCardElevated, borderCol, txtSecondary).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            setOnClickListener { refreshCloudUsageOverviewAsync(showToast = true) }
        })
        cloudCard.addView(cloudHdr)

        val platRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(7f)
            }
        }
        val platCard1 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgInput, "#442ACC8A", 10f)
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3f) }
        }
        platCard1.addView(makeLabel(if (isFa) "★ این دستگاه" else "★ This Device", 9.3f, "#2ACC8A", bold = true))
        usagePlatThisVal = makeLabel("0 MB", 12.2f, txtPrimary, bold = true).apply { setPadding(0, dp(2f), 0, dp(1f)) }
        usagePlatThisSub = makeLabel("—", 8.8f, txtMuted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        platCard1.addView(usagePlatThisVal)
        platCard1.addView(usagePlatThisSub)

        val platCard2 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgInput, "#44FFA640", 10f)
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(3f); marginEnd = dp(3f) }
        }
        platCard2.addView(makeLabel(if (isFa) "📱 اندروید" else "📱 Android", 9.3f, "#FFA640", bold = true))
        usagePlatAndVal = makeLabel("0 MB", 12.2f, txtPrimary, bold = true).apply { setPadding(0, dp(2f), 0, dp(1f)) }
        usagePlatAndSub = makeLabel("↓ 0 • ↑ 0", 8.8f, txtMuted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        platCard2.addView(usagePlatAndVal)
        platCard2.addView(usagePlatAndSub)

        val platCard3 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgInput, "#444895EF", 10f)
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(3f) }
        }
        platCard3.addView(makeLabel(if (isFa) "💻 ویندوز" else "💻 Windows", 9.3f, "#4895EF", bold = true))
        usagePlatWinVal = makeLabel("0 MB", 12.2f, txtPrimary, bold = true).apply { setPadding(0, dp(2f), 0, dp(1f)) }
        usagePlatWinSub = makeLabel("↓ 0 • ↑ 0", 8.8f, txtMuted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        platCard3.addView(usagePlatWinVal)
        platCard3.addView(usagePlatWinSub)

        platRow.addView(platCard1)
        platRow.addView(platCard2)
        platRow.addView(platCard3)
        cloudCard.addView(platRow)

        usageCombinedSummaryTxt = makeLabel("", 10.2f, "#C4B5FD", bold = true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = makeRoundedBox("#14818CF8", "#33818CF8", 9f)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        cloudCard.addView(usageCombinedSummaryTxt)

        usageMyDevicesListBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        cloudCard.addView(usageMyDevicesListBox)

        // Owner-Only Sub-Users Breakdown inside Usage Analytics
        usageSubUsersSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6f)
            }
        }
        usageSubUsersSection.addView(View(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(borderCol))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
                bottomMargin = dp(8f)
            }
        })
        val subSecHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(7f)
            }
        }
        subSecHdr.addView(makeLabel(if (isFa) "👥 آمار مصرف کاربران زیرمجموعه شما" else "👥 Your Sub-Users Consumption", 11.5f, "#A78BFA", bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        subSecHdr.addView(makeChip(if (isFa) "👥 مدیریت زیرمجموعه" else "👥 Manage", bgCardElevated, borderCol, "#C4B5FD").apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            setOnClickListener { navigateToScreenAnimated("SubUsers") }
        })
        usageSubUsersSection.addView(subSecHdr)

        usageSubUsersEmptyTxt = makeLabel(if (isFa) "هنوز کاربر زیرمجموعه‌ای نساخته‌اید." else "No sub-users created yet.", 10.0f, txtMuted).apply {
            visibility = View.GONE
            setPadding(dp(2f), 0, dp(2f), dp(4f))
        }
        usageSubUsersSection.addView(usageSubUsersEmptyTxt)

        usageSubUsersListBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        usageSubUsersSection.addView(usageSubUsersListBox)

        usageDeletedSubsNoteTxt = makeLabel("", 9.6f, "#FBBF24", bold = true).apply {
            visibility = View.GONE
            setPadding(dp(2f), dp(2f), dp(2f), 0)
        }
        usageSubUsersSection.addView(usageDeletedSubsNoteTxt)
        cloudCard.addView(usageSubUsersSection)
        content.addView(cloudCard)

        // 2. VibeFarsi Overall Traffic Timeline Card (Area | Grouped | Stacked + 24h | 7d | 30d + Interactive Legend)
        val timelineCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 12f)
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        val tlHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        val tlTitleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tlTitleCol.addView(makeLabel(if (isFa) "نمودار مصرف کلی ترافیک" else "Overall Traffic Timeline", 12.8f, txtPrimary, bold = true))
        tlTitleCol.addView(makeLabel(if (isFa) "برای مشاهده جزئیات روی نمودار بکشید" else "Touch or drag across chart to inspect", 9.6f, txtMuted))
        tlHeader.addView(tlTitleCol)

        fun makeVibeSegmentChip(label: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                typeface = AppFonts.bold(this@MainActivity)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.6f)
                setPadding(dp(7.5f), dp(4f), dp(7.5f), dp(4f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(3f)
                }
                setOnClickListener { onClick() }
            }
        }

        val rangeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        usageRange24hPill = makeVibeSegmentChip(if (isFa) "۲۴ ساعت" else "24h") { usageRangeKey = "24h"; refreshUsageAnalyticsUi() }
        usageRange7dPill = makeVibeSegmentChip(if (isFa) "۷ روز" else "7d") { usageRangeKey = "7d"; refreshUsageAnalyticsUi() }
        usageRange30dPill = makeVibeSegmentChip(if (isFa) "۳۰ روز" else "30d") { usageRangeKey = "30d"; refreshUsageAnalyticsUi() }
        rangeRow.addView(usageRange24hPill)
        rangeRow.addView(usageRange7dPill)
        rangeRow.addView(usageRange30dPill)
        tlHeader.addView(rangeRow)
        timelineCard.addView(tlHeader)

        val modeAndLegendRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        usageModeAreaPill = makeVibeSegmentChip(if (isFa) "ناحیه‌ای" else "Area") { usageChartMode = VibeCartesianMode.AREA; refreshUsageAnalyticsUi() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = 0
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(4f)
        }
        usageModeGroupedPill = makeVibeSegmentChip(if (isFa) "ستونی گروهی" else "Grouped") { usageChartMode = VibeCartesianMode.GROUPED_BAR; refreshUsageAnalyticsUi() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = 0
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(4f)
        }
        usageModeStackedPill = makeVibeSegmentChip(if (isFa) "انباشته" else "Stacked") { usageChartMode = VibeCartesianMode.STACKED_BAR; refreshUsageAnalyticsUi() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = 0
        }
        modeRow.addView(usageModeAreaPill)
        modeRow.addView(usageModeGroupedPill)
        modeRow.addView(usageModeStackedPill)
        modeAndLegendRow.addView(modeRow)

        val legendRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun makeSwatchItem(hex: String, label: String, onToggle: () -> Unit): Pair<LinearLayout, TextView> {
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
                setOnClickListener { onToggle() }
            }
            val dot = View(this).apply {
                background = makeRoundedBox(hex, hex, 3f)
                layoutParams = LinearLayout.LayoutParams(dp(9.5f), dp(9.5f)).apply { marginEnd = dp(4f) }
            }
            val tv = makeLabel(label, 9.8f, txtPrimary, bold = true)
            wrap.addView(dot)
            wrap.addView(tv)
            return wrap to tv
        }
        val (dWrap, dTv) = makeSwatchItem("#FFA640", if (isFa) "دانلود" else "Download") {
            if (usageShowDown && !usageShowUp) return@makeSwatchItem
            usageShowDown = !usageShowDown
            refreshUsageAnalyticsUi()
        }
        usageLegendDownWrap = dWrap
        usageLegendDownTxt = dTv
        val (uWrap, uTv) = makeSwatchItem("#4895EF", if (isFa) "آپلود" else "Upload") {
            if (usageShowUp && !usageShowDown) return@makeSwatchItem
            usageShowUp = !usageShowUp
            refreshUsageAnalyticsUi()
        }
        usageLegendUpWrap = uWrap
        usageLegendUpTxt = uTv
        legendRow.addView(usageLegendDownWrap)
        legendRow.addView(usageLegendUpWrap)
        modeAndLegendRow.addView(legendRow)
        timelineCard.addView(modeAndLegendRow)

        usageCartesianChart = VibeFarsiCartesianChartView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(196f))
        }
        timelineCard.addView(usageCartesianChart)
        content.addView(timelineCard)

        // 3. Dual VibeFarsi Donut Share Chart + Account Quota Radial Gauge
        val midRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        val donutCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 12f)
            setPadding(dp(11f), dp(10f), dp(11f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.12f).apply { marginEnd = dp(4f) }
        }
        donutCard.addView(makeLabel(if (isFa) "سهم مصرف هر لینک" else "Per-Link Share", 11.8f, txtPrimary, bold = true))
        donutCard.addView(makeLabel(if (isFa) "نسبت کشورها (لمس کنید)" else "Tap slice to inspect", 9.3f, txtMuted))
        usageDonutChart = VibeFarsiDonutChartView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(152f)).apply { topMargin = dp(4f) }
            onSliceSelected = { selKey ->
                usageSelectedLinkKey = selKey
                refreshUsageAnalyticsUi()
            }
        }
        donutCard.addView(usageDonutChart)

        val gaugeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 12f)
            setPadding(dp(11f), dp(10f), dp(11f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.88f).apply { marginStart = dp(4f) }
        }
        gaugeCard.addView(makeLabel(if (isFa) "وضعیت بسته اشتراک" else "Plan Quota Gauge", 11.8f, txtPrimary, bold = true))
        gaugeCard.addView(makeLabel(if (isFa) "مصرف کل اکانت در پنل" else "Account subscription quota", 9.3f, txtMuted))
        usageRadialGauge = VibeFarsiRadialGaugeView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120f)).apply { topMargin = dp(4f) }
        }
        gaugeCard.addView(usageRadialGauge)
        usageQuotaForecastTxt = makeLabel("", 9.3f, txtSecondary, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(2f), 0, 0)
        }
        gaugeCard.addView(usageQuotaForecastTxt)
        midRow.addView(donutCard)
        midRow.addView(gaugeCard)
        content.addView(midRow)

        // 4. VibeFarsi Horizontal Ranking Bar Chart & Per-Link Detailed Breakdown
        val rankCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 12f)
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        rankCard.addView(makeLabel(if (isFa) "رتبه‌بندی مصرف به تفکیک هر لینک" else "Per-Link Consumption Ranking", 12.8f, txtPrimary, bold = true))
        rankCard.addView(makeLabel(
            if (isFa) "از پرمصرف‌ترین سرور تا کم‌مصرف‌ترین به همراه دانلود، آپلود، زمان اتصال و سقف سرعت"
            else "Ranked highest to lowest with download, upload, duration & peak speed",
            9.5f,
            txtMuted
        ).apply { setPadding(0, dp(1f), 0, dp(8f)) })

        usageEmptyHintTxt = makeLabel(
            if (isFa) "هنوز مصرفی ثبت نشده است؛ به محض اتصال به هر لینک، نمودار مصرف آن سرور در اینجا تفکیک می‌شود."
            else "No link traffic recorded yet. Connect to any server to track real-time per-link consumption.",
            10.5f,
            txtMuted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(14f), dp(8f), dp(14f))
            visibility = View.GONE
        }
        rankCard.addView(usageEmptyHintTxt)

        usageRankingListBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        rankCard.addView(usageRankingListBox)
        content.addView(rankCard)

        scroll.addView(content)
        root.addView(scroll)
        return root
    }

    private fun styleVibeSegmentChipUi(tv: TextView, active: Boolean) {
        val light = settings.isLightTheme
        if (active) {
            tv.background = makeRoundedBox(if (light) "#EFECE6" else "#222534", if (light) "#551A1512" else "#66FFA640", 6f)
            tv.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (light) "#1A1512" else "#F7F7F7"))
        } else {
            tv.background = makeRoundedBox("#00000000", if (light) "#201A1512" else "#1CFFFFFF", 6f)
            tv.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (light) "#615953" else "#89898B"))
        }
    }

    private fun refreshUsageAnalyticsUi() {
        if (!::usageAnalyticsContainer.isInitialized) return
        val lang = settings.language
        val isFa = lang == "fa"
        val light = settings.isLightTheme

        UsageAnalyticsManager.syncProfilesMetadata(this, allProfiles)

        styleVibeSegmentChipUi(usageRange24hPill, usageRangeKey == "24h")
        styleVibeSegmentChipUi(usageRange7dPill, usageRangeKey == "7d")
        styleVibeSegmentChipUi(usageRange30dPill, usageRangeKey == "30d")

        styleVibeSegmentChipUi(usageModeAreaPill, usageChartMode == VibeCartesianMode.AREA)
        styleVibeSegmentChipUi(usageModeGroupedPill, usageChartMode == VibeCartesianMode.GROUPED_BAR)
        styleVibeSegmentChipUi(usageModeStackedPill, usageChartMode == VibeCartesianMode.STACKED_BAR)

        usageLegendDownWrap.alpha = if (usageShowDown) 1f else 0.42f
        usageLegendDownTxt.paintFlags = if (usageShowDown) {
            usageLegendDownTxt.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        } else {
            usageLegendDownTxt.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }
        usageLegendUpWrap.alpha = if (usageShowUp) 1f else 0.42f
        usageLegendUpTxt.paintFlags = if (usageShowUp) {
            usageLegendUpTxt.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        } else {
            usageLegendUpTxt.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }

        val snap = UsageAnalyticsManager.getSummarySnapshot(this)
        val totalAll = snap.totalDown + snap.totalUp
        val todayAll = snap.todayDown + snap.todayUp

        usageKpiTotalVal.text = UsageAnalyticsManager.formatBytesLocalized(totalAll, lang)
        usageKpiTotalSub.text = "↓ ${UsageAnalyticsManager.formatBytesLocalized(snap.totalDown, lang, true)}  •  ↑ ${UsageAnalyticsManager.formatBytesLocalized(snap.totalUp, lang, true)}"
        usageHeroSparkline.setData(snap.liveSparkline, light, "#2ACC8A")

        usageKpiTodayVal.text = UsageAnalyticsManager.formatBytesLocalized(todayAll, lang)
        usageKpiTodaySub.text = if (isFa) {
            "میانگین روزانه: ${UsageAnalyticsManager.formatBytesLocalized(snap.avgDailyBytes, lang, true)}"
        } else {
            "Daily avg: ${UsageAnalyticsManager.formatBytesLocalized(snap.avgDailyBytes, lang, true)}"
        }

        usageKpiTimeVal.text = UsageAnalyticsManager.formatDurationLocalized(snap.totalSeconds, lang)
        val sessStr = if (isFa) "${UsageAnalyticsManager.toFaDigits(snap.totalSessions.toString())} اتصال" else "${snap.totalSessions} sessions"
        val pkStr = "${UsageAnalyticsManager.formatBytesLocalized(snap.peakDownBps, lang, true)}/s"
        usageKpiTimeSub.text = if (isFa) "$sessStr • سقف: $pkStr" else "$sessStr • Peak: $pkStr"

        val ranked = UsageAnalyticsManager.getRankedLinks(this, lang, allProfiles)
        if (ranked.isNotEmpty()) {
            val top = ranked[0]
            usageKpiTopFlag.countryCode = top.countryCode
            usageKpiTopVal.text = top.name
            val pctTop = UsageAnalyticsManager.formatPercentLocalized(top.sharePercent, lang)
            usageKpiTopSub.text = if (isFa) {
                "$pctTop از کل (${UsageAnalyticsManager.formatBytesLocalized(top.totalBytes, lang, true)})"
            } else {
                "$pctTop share (${UsageAnalyticsManager.formatBytesLocalized(top.totalBytes, lang, true)})"
            }
        } else {
            val fallbackSrv = allProfiles.firstOrNull { it.id == latestSnapshot.activeServerId } ?: selectedProfile
            usageKpiTopFlag.countryCode = fallbackSrv?.countryCode ?: "GL"
            usageKpiTopVal.text = fallbackSrv?.name ?: (if (isFa) "بدون داده" else "No Data")
            usageKpiTopSub.text = if (isFa) "سهم از کل مصرف: ۰٪" else "Share of total: 0%"
        }

        val pts = UsageAnalyticsManager.getTimeSeriesPoints(this, usageRangeKey, lang)
        usageCartesianChart.setState(pts, usageChartMode, usageShowDown, usageShowUp, light, lang)

        usageDonutChart.setExternalHighlight(usageSelectedLinkKey)
        usageDonutChart.setData(ranked, light, lang)

        val acc = vault.account
        if (acc != null && acc.totalBytes > 0L) {
            val pctUsed = (acc.usedBytes.toDouble() * 100.0 / acc.totalBytes.toDouble()).coerceIn(0.0, 100.0)
            val remBytes = (acc.totalBytes - acc.usedBytes).coerceAtLeast(0L)
            val pctStr = UsageAnalyticsManager.formatPercentLocalized(pctUsed, lang)
            val usedCompact = UsageAnalyticsManager.formatBytesLocalized(acc.usedBytes, lang, true)
            usageRadialGauge.setQuota(pctUsed, pctStr, usedCompact, light)

            val remStr = UsageAnalyticsManager.formatBytesLocalized(remBytes, lang, true)
            if (snap.avgDailyBytes > 10L * 1024L * 1024L && remBytes > 0L) {
                val estDays = (remBytes / snap.avgDailyBytes).toInt().coerceIn(1, 999)
                val estStr = if (isFa) UsageAnalyticsManager.toFaDigits(estDays.toString()) else estDays.toString()
                usageQuotaForecastTxt.text = if (isFa) {
                    "مانده: $remStr (حدود $estStr روز با مصرف فعلی)"
                } else {
                    "Left: $remStr (~${estStr}d at current pace)"
                }
            } else {
                usageQuotaForecastTxt.text = if (isFa) "حجم باقیمانده بسته: $remStr" else "Remaining plan quota: $remStr"
            }
        } else {
            val usedSub = acc?.usedBytes ?: totalAll
            val usedCompact = UsageAnalyticsManager.formatBytesLocalized(usedSub, lang, true)
            usageRadialGauge.setQuota(100.0, "∞", usedCompact, light)
            usageQuotaForecastTxt.text = if (isFa) "بسته اشتراک: حجم نامحدود" else "Subscription Plan: Unlimited Traffic"
        }

        usageRankingListBox.removeAllViews()
        if (ranked.isEmpty()) {
            usageEmptyHintTxt.visibility = View.VISIBLE
        } else {
            usageEmptyHintTxt.visibility = View.GONE
            val maxLinkBytes = ranked[0].totalBytes.coerceAtLeast(1L)
            for (it in ranked) {
                val isHighlighted = (usageSelectedLinkKey != null && usageSelectedLinkKey == it.linkKey)
                val isDimmed = (usageSelectedLinkKey != null && usageSelectedLinkKey != it.linkKey)
                val strokeHex = if (isHighlighted) it.colorHex else borderCol

                val rowCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = makeRoundedBox(bgInput, strokeHex, 10f)
                    setPadding(dp(10f), dp(8.5f), dp(10f), dp(8.5f))
                    alpha = if (isDimmed) 0.55f else 1f
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(7f)
                    }
                    setOnClickListener { _ ->
                        usageSelectedLinkKey = if (usageSelectedLinkKey == it.linkKey) null else it.linkKey
                        refreshUsageAnalyticsUi()
                    }
                }

                val topLine = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(6f)
                    }
                }
                val rankBgHex = "#26" + it.colorHex.removePrefix("#")
                val rankPill = makeLabel("#${it.rank}", 9.8f, it.colorHex, bold = true).apply {
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    background = makeRoundedBox(rankBgHex, "#00000000", 6f)
                    setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(7f)
                    }
                }
                val flag = CountryFlagView(this).apply {
                    countryCode = it.countryCode
                    isCircular = false
                    layoutParams = LinearLayout.LayoutParams(dp(28f), dp(19f)).apply { marginEnd = dp(8f) }
                }
                val nameTv = makeLabel(it.name, 12.0f, txtPrimary, bold = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val totalTv = makeLabel(UsageAnalyticsManager.formatBytesLocalized(it.totalBytes, lang, true), 11.4f, txtPrimary, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(6f)
                    }
                }
                val sharePill = makeLabel(UsageAnalyticsManager.formatPercentLocalized(it.sharePercent, lang), 9.6f, it.colorHex, bold = true).apply {
                    background = makeRoundedBox(rankBgHex, "#00000000", 5f)
                    setPadding(dp(5f), dp(1.5f), dp(5f), dp(1.5f))
                }
                topLine.addView(rankPill)
                topLine.addView(flag)
                topLine.addView(nameTv)
                topLine.addView(totalTv)
                topLine.addView(sharePill)
                rowCard.addView(topLine)

                val fillRatio = (it.totalBytes.toFloat() / maxLinkBytes.toFloat()).coerceIn(0.03f, 1f)
                val downShare = if (it.totalBytes > 0L) (it.downloadBytes.toFloat() / it.totalBytes.toFloat()).coerceIn(0.05f, 1f) else 0.85f
                val hBar = VibeFarsiHorizontalBarView(this).apply {
                    configure(fillRatio, downShare, it.colorHex, isDimmed, light, isFa)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8.5f)).apply {
                        bottomMargin = dp(6f)
                    }
                }
                rowCard.addView(hBar)

                val dStr = UsageAnalyticsManager.formatBytesLocalized(it.downloadBytes, lang, true)
                val uStr = UsageAnalyticsManager.formatBytesLocalized(it.uploadBytes, lang, true)
                val durStr = UsageAnalyticsManager.formatDurationLocalized(it.connectedSeconds, lang)
                val pkLinkStr = if (it.peakDownBps > 0L) "${UsageAnalyticsManager.formatBytesLocalized(it.peakDownBps, lang, true)}/s" else "—"
                val sCntStr = if (isFa) "${UsageAnalyticsManager.toFaDigits(it.sessionCount.toString())} بار" else "${it.sessionCount}x"

                rowCard.addView(makeLabel("↓ $dStr   •   ↑ $uStr   •   ${it.protocolBadge}", 9.8f, txtSecondary).apply {
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                })
                rowCard.addView(makeLabel(
                    if (isFa) "⏱ $durStr ($sCntStr) • سقف $pkLinkStr" else "⏱ $durStr ($sCntStr) • Peak $pkLinkStr",
                    9.4f,
                    txtMuted
                ).apply { setPadding(0, dp(2f), 0, 0) })

                usageRankingListBox.addView(rowCard)
            }
        }

        applyCloudUsageOverviewToUi(cachedCloudUsage)
    }

    // ==================== CLOUD MULTI-DEVICE ANALYTICS & SCREEN 7: LINK-OWNER SUB-USERS ====================

    private fun formatGbClean(bytes: Long): String = formatSmartQuota(bytes)

    private fun trimQuotaNum(value: Double, maxDecimals: Int): String {
        val fmt = String.format(Locale.US, "%.${maxDecimals}f", value)
        return if ('.' in fmt) fmt.trimEnd('0').trimEnd('.') else fmt
    }

    private fun formatSmartQuota(bytes: Long): String {
        if (bytes <= 0L) return "\u200E${com.seyyedvpn.client.model.UiDigitLocalizer.digits("0 MB")}\u200E"
        val kb = 1024.0
        val mb = 1048576.0
        val gb = 1073741824.0
        val tb = 1099511627776.0
        val raw = when {
            bytes >= 1000L * 1073741824L -> "${trimQuotaNum(bytes / tb, 2)} TB"
            bytes >= 100L * 1073741824L -> "${trimQuotaNum(bytes / gb, 1)} GB"
            bytes >= 1073741824L -> "${trimQuotaNum(bytes / gb, 2)} GB"
            bytes >= 1048576L -> "${trimQuotaNum(bytes / mb, 1)} MB"
            else -> "${trimQuotaNum((bytes / kb).coerceAtLeast(1.0), 0)} KB"
        }
        return "\u200E${com.seyyedvpn.client.model.UiDigitLocalizer.digits(raw)}\u200E"
    }

    private fun refreshCloudUsageOverviewAsync(showToast: Boolean = false) {
        if (cloudUsageFetchBusy || vault.sessionToken.isBlank()) {
            if (::usageMyDevicesListBox.isInitialized) applyCloudUsageOverviewToUi(cachedCloudUsage)
            return
        }
        cloudUsageFetchBusy = true
        uiScope.launch {
            try {
                val devId = vault.boundDeviceId.ifBlank { settings.deviceId }
                // Flush any pending 1-5s traffic delta first so numbers are up-to-the-second
                val hb = BackendApi.checkHeartbeat(vault.sessionToken, devId)
                if (hb.flushedBytes > 0L) {
                    vault.account?.let { it.usedBytes += hb.flushedBytes; updateAccountPillUi() }
                }
                val dto = BackendApi.getCloudUsageOverview(vault.sessionToken, devId)
                if (dto != null && dto.ok) {
                    cachedCloudUsage = dto
                    if (::usageMyDevicesListBox.isInitialized) {
                        applyCloudUsageOverviewToUi(dto)
                    }
                    if (showToast) {
                        toast(if (settings.language == "fa") "آمار ابری دستگاه‌ها بروزرسانی شد" else "Cloud device analytics synced")
                    }
                } else if (::usageMyDevicesListBox.isInitialized) {
                    applyCloudUsageOverviewToUi(cachedCloudUsage)
                }
            } finally {
                cloudUsageFetchBusy = false
            }
        }
    }

    private fun applyCloudUsageOverviewToUi(dto: CloudUsageOverview?) {
        if (!::usageMyDevicesListBox.isInitialized) return
        val isFa = settings.language == "fa"
        val lang = settings.language
        val light = settings.isLightTheme
        val localSnap = UsageAnalyticsManager.getSummarySnapshot(this)
        val localTotal = localSnap.totalDown + localSnap.totalUp

        if (dto == null) {
            usagePlatThisVal.text = UsageAnalyticsManager.formatBytesLocalized(localTotal, lang, true)
            usagePlatThisSub.text = BackendApi.hardwareDeviceModel
            usagePlatAndVal.text = UsageAnalyticsManager.formatBytesLocalized(localTotal, lang, true)
            usagePlatAndSub.text = "↓ ${UsageAnalyticsManager.formatBytesLocalized(localSnap.totalDown, lang, true)} • ↑ ${UsageAnalyticsManager.formatBytesLocalized(localSnap.totalUp, lang, true)}"
            usagePlatWinVal.text = UsageAnalyticsManager.formatBytesLocalized(0L, lang, true)
            usagePlatWinSub.text = if (isFa) "↓ ۰ • ↑ ۰" else "↓ 0 • ↑ 0"
            usageCombinedSummaryTxt.text = if (isFa) {
                "🌐 مجموع کل پلتفرم‌ها (اندروید + ویندوز): ${UsageAnalyticsManager.formatBytesLocalized(localTotal, lang)}"
            } else {
                "🌐 Combined Platforms Total (Android + Windows): ${UsageAnalyticsManager.formatBytesLocalized(localTotal, lang)}"
            }
            usageMyDevicesListBox.removeAllViews()
            usageMyDevicesListBox.addView(
                buildCloudDeviceRowView(
                    title = "★ 📱 ${BackendApi.hardwareDeviceModel} (${if (isFa) "این دستگاه" else "This Device"})",
                    badge = UsageAnalyticsManager.formatBytesLocalized(localTotal, lang, true),
                    accentHex = "#2ACC8A",
                    borderHex = "#552ACC8A",
                    fillRatio = if (localTotal > 0L) 1f else 0.04f,
                    downShare = if (localTotal > 0L) (localSnap.totalDown.toFloat() / localTotal.toFloat()).coerceIn(0.05f, 1f) else 0.85f,
                    subMeta = "↓ ${UsageAnalyticsManager.formatBytesLocalized(localSnap.totalDown, lang, true)} • ↑ ${UsageAnalyticsManager.formatBytesLocalized(localSnap.totalUp, lang, true)} • ${BackendApi.hardwareDeviceCode}",
                    light = light,
                    isFa = isFa
                )
            )
            usageSubUsersSection.visibility = View.GONE
            return
        }

        var thisTotal = (dto.thisDevice?.totalBytes ?: 0L).coerceAtLeast(0L)
        var thisDown = dto.thisDevice?.downBytes ?: 0L
        var thisUp = dto.thisDevice?.upBytes ?: 0L
        if (thisTotal == 0L && localTotal > 0L) {
            thisTotal = localTotal
            thisDown = localSnap.totalDown
            thisUp = localSnap.totalUp
        }

        val andTotal = maxOf(dto.platforms.android.totalBytes, thisTotal)
        val andDown = maxOf(dto.platforms.android.downBytes, thisDown)
        val andUp = maxOf(dto.platforms.android.upBytes, thisUp)
        val winTotal = dto.platforms.windows.totalBytes
        val combinedPersonal = maxOf(dto.platforms.combined.totalBytes, andTotal + winTotal)

        usagePlatThisVal.text = UsageAnalyticsManager.formatBytesLocalized(thisTotal, lang, true)
        usagePlatThisSub.text = dto.thisDevice?.deviceModel?.ifBlank { BackendApi.hardwareDeviceModel } ?: BackendApi.hardwareDeviceModel

        usagePlatAndVal.text = UsageAnalyticsManager.formatBytesLocalized(andTotal, lang, true)
        usagePlatAndSub.text = "↓ ${UsageAnalyticsManager.formatBytesLocalized(andDown, lang, true)} • ↑ ${UsageAnalyticsManager.formatBytesLocalized(andUp, lang, true)}"

        usagePlatWinVal.text = UsageAnalyticsManager.formatBytesLocalized(winTotal, lang, true)
        usagePlatWinSub.text = "↓ ${UsageAnalyticsManager.formatBytesLocalized(dto.platforms.windows.downBytes, lang, true)} • ↑ ${UsageAnalyticsManager.formatBytesLocalized(dto.platforms.windows.upBytes, lang, true)}"

        if (dto.isSubUser) {
            val quotaTxt = if (dto.quotaBytes > 0L) {
                UsageAnalyticsManager.formatBytesLocalized(dto.quotaBytes, lang, true)
            } else {
                if (isFa) "نامحدود" else "Unlimited"
            }
            val officialUsed = maxOf(dto.usedBytes, combinedPersonal)
            usageCombinedSummaryTxt.text = if (isFa) {
                "🌐 مجموع کل مصرف شما (اندروید + ویندوز): ${UsageAnalyticsManager.formatBytesLocalized(officialUsed, lang)} از $quotaTxt"
            } else {
                "🌐 Your Combined Total (Android + Windows): ${UsageAnalyticsManager.formatBytesLocalized(officialUsed, lang)} / $quotaTxt"
            }
            usageSubUsersSection.visibility = View.GONE
        } else {
            val grandCombined = maxOf(dto.grandPlatforms?.combined ?: combinedPersonal, combinedPersonal)
            val grandAnd = maxOf(dto.grandPlatforms?.android ?: andTotal, andTotal)
            val grandWin = maxOf(dto.grandPlatforms?.windows ?: winTotal, winTotal)
            usageCombinedSummaryTxt.text = if (dto.subUsersUsage.isNotEmpty() || dto.deletedSubsUsedBytes > 0L) {
                if (isFa) {
                    "🌐 مصرف شخصی: ${UsageAnalyticsManager.formatBytesLocalized(combinedPersonal, lang)}  •  کل با زیرمجموعه: ${UsageAnalyticsManager.formatBytesLocalized(grandCombined, lang)}\n📱 کل اندروید: ${UsageAnalyticsManager.formatBytesLocalized(grandAnd, lang)}   •   💻 کل ویندوز: ${UsageAnalyticsManager.formatBytesLocalized(grandWin, lang)}"
                } else {
                    "🌐 Personal: ${UsageAnalyticsManager.formatBytesLocalized(combinedPersonal, lang, true)}  •  Grand Total w/ Sub-Users: ${UsageAnalyticsManager.formatBytesLocalized(grandCombined, lang, true)} (📱 ${UsageAnalyticsManager.formatBytesLocalized(grandAnd, lang, true)} + 💻 ${UsageAnalyticsManager.formatBytesLocalized(grandWin, lang, true)})"
                }
            } else {
                if (isFa) {
                    "🌐 مجموع کل پلتفرم‌ها (اندروید + ویندوز): ${UsageAnalyticsManager.formatBytesLocalized(combinedPersonal, lang)}"
                } else {
                    "🌐 Combined Platforms Total (Android + Windows): ${UsageAnalyticsManager.formatBytesLocalized(combinedPersonal, lang)}"
                }
            }

            // Owner-Only Sub-Users Breakdown
            usageSubUsersSection.visibility = View.VISIBLE
            usageSubUsersListBox.removeAllViews()
            if (dto.subUsersUsage.isEmpty()) {
                usageSubUsersEmptyTxt.visibility = View.VISIBLE
            } else {
                usageSubUsersEmptyTxt.visibility = View.GONE
                for (su in dto.subUsersUsage) {
                    val ratio = if (su.quotaBytes > 0L) (su.usedBytes.toFloat() / su.quotaBytes.toFloat()).coerceIn(0.03f, 1f) else 0.05f
                    val col = when {
                        su.isBlocked -> "#FB7185"
                        ratio >= 0.88f -> "#F59E0B"
                        else -> "#A78BFA"
                    }
                    val notePart = if (su.note.isNotBlank()) " (${su.note})" else ""
                    val dot = if (su.activeDevice?.isOnlineNow == true) "🟢 " else "👤 "
                    val devPart = su.activeDevice?.let {
                        " • ${if (it.platform == "android") "📱" else "💻"} ${it.deviceModel}"
                    } ?: (if (isFa) " • بدون دستگاه متصل" else " • No active device")

                    usageSubUsersListBox.addView(
                        buildCloudDeviceRowView(
                            title = "$dot${su.username}$notePart",
                            badge = "${formatGbClean(su.usedBytes)} / ${formatGbClean(su.quotaBytes)}",
                            accentHex = col,
                            borderHex = borderCol,
                            fillRatio = if (su.usedBytes > 0L) ratio else 0.02f,
                            downShare = 1f,
                            subMeta = "📱 ${if (isFa) "اندروید" else "Android"}: ${UsageAnalyticsManager.formatBytesLocalized(su.androidBytes, lang)}   •   💻 ${if (isFa) "ویندوز" else "Windows"}: ${UsageAnalyticsManager.formatBytesLocalized(su.windowsBytes, lang)}$devPart",
                            light = light,
                            isFa = isFa,
                            ltrSubMeta = false
                        )
                    )
                }
            }

            if (dto.deletedSubsUsedBytes > 0L) {
                usageDeletedSubsNoteTxt.visibility = View.VISIBLE
                usageDeletedSubsNoteTxt.text = if (isFa) {
                    "🔥 حجم مصرف‌شده توسط کاربران زیرمجموعهٔ حذف‌شده (کسرشده از اشتراک شما): ${UsageAnalyticsManager.formatBytesLocalized(dto.deletedSubsUsedBytes, lang)}"
                } else {
                    "🔥 Consumed traffic of deleted sub-users (permanently deducted): ${UsageAnalyticsManager.formatBytesLocalized(dto.deletedSubsUsedBytes, lang, true)}"
                }
            } else {
                usageDeletedSubsNoteTxt.visibility = View.GONE
            }
        }

        usageMyDevicesListBox.removeAllViews()
        var maxDevBytes = maxOf(1L, dto.myDevices.maxOfOrNull { it.totalBytes } ?: thisTotal, thisTotal)
        for (dv in dto.myDevices) {
            val isAnd = dv.platform.equals("android", ignoreCase = true)
            val icon = if (isAnd) "📱" else "💻"
            val modelName = dv.deviceModel.ifBlank { if (isAnd) "Android Phone" else "Windows PC" }
            val curTag = when {
                dv.isCurrentDevice -> if (isFa) " ★ این دستگاه" else " ★ This Device"
                dv.isOnlineNow -> if (isFa) " • آنلاین" else " • Online"
                else -> ""
            }
            val accent = when {
                dv.isCurrentDevice -> "#2ACC8A"
                isAnd -> "#FFA640"
                else -> "#4895EF"
            }
            val stroke = if (dv.isCurrentDevice) "#552ACC8A" else borderCol
            val effTotal = if (dv.isCurrentDevice) maxOf(dv.totalBytes, thisTotal) else dv.totalBytes
            val effDown = if (dv.isCurrentDevice) maxOf(dv.downBytes, thisDown) else dv.downBytes
            val effUp = if (dv.isCurrentDevice) maxOf(dv.upBytes, thisUp) else dv.upBytes
            maxDevBytes = maxOf(maxDevBytes, effTotal)
            val durPart = if (dv.connectedSeconds > 0L) "  •  ⏱ ${UsageAnalyticsManager.formatDurationLocalized(dv.connectedSeconds, "en")}" else ""

            usageMyDevicesListBox.addView(
                buildCloudDeviceRowView(
                    title = "$icon $modelName$curTag",
                    badge = UsageAnalyticsManager.formatBytesLocalized(effTotal, lang),
                    accentHex = accent,
                    borderHex = stroke,
                    fillRatio = if (effTotal > 0L) (effTotal.toFloat() / maxDevBytes.toFloat()).coerceIn(0.04f, 1f) else 0.02f,
                    downShare = if (effTotal > 0L) (effDown.toFloat() / effTotal.toFloat()).coerceIn(0.05f, 1f) else 0.85f,
                    subMeta = "↓ ${UsageAnalyticsManager.formatBytesLocalized(effDown, "en", true)}  •  ↑ ${UsageAnalyticsManager.formatBytesLocalized(effUp, "en", true)}$durPart  •  ${dv.deviceCode}",
                    light = light,
                    isFa = isFa,
                    ltrSubMeta = true
                )
            )
        }
    }

    private fun buildCloudDeviceRowView(
        title: String,
        badge: String,
        accentHex: String,
        borderHex: String,
        fillRatio: Float,
        downShare: Float,
        subMeta: String,
        light: Boolean,
        isFa: Boolean,
        ltrSubMeta: Boolean = true
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgInput, borderHex, 10f)
            setPadding(dp(9f), dp(7f), dp(9f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4f)
            }
        }
        top.addView(makeLabel(title, 11.0f, txtPrimary, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        top.addView(makeLabel(badge, 10.8f, accentHex, bold = true).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8f)
            }
        })
        card.addView(top)
        card.addView(VibeFarsiHorizontalBarView(this).apply {
            configure(fillRatio, downShare, accentHex, false, light, isFa)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6f)).apply {
                bottomMargin = dp(4f)
            }
        })
        card.addView(makeLabel(subMeta, 9.3f, txtMuted).apply {
            if (ltrSubMeta) layoutDirection = View.LAYOUT_DIRECTION_LTR
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        return card
    }

    private fun buildSubUsersScreen(): LinearLayout {
        val isFa = settings.language == "fa"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // Top Chrome Header (Matches Windows v3.5.1 1:1)
        val hdr = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(14f), dp(10f), dp(14f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        hdr.addView(makeChip("←", bgCard, borderCol, txtPrimary).apply {
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(dp(36f), dp(36f), Gravity.START or Gravity.CENTER_VERTICAL)
            setOnClickListener { navigateToScreenAnimated("Home") }
        })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        titleCol.addView(makeLabel(T("SubUsersTitle"), 14.4f, txtPrimary, bold = true).apply { gravity = Gravity.CENTER })
        titleCol.addView(makeLabel(T("SubUsersSub"), 9.4f, txtMuted).apply { gravity = Gravity.CENTER })
        hdr.addView(titleCol)

        hdr.addView(makeChip("↻", bgCard, borderCol, txtPrimary).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            layoutParams = FrameLayout.LayoutParams(dp(36f), dp(36f), Gravity.END or Gravity.CENTER_VERTICAL)
            setOnClickListener { loadSubUsersOverviewAsync(showToast = true) }
        })
        root.addView(hdr)

        subUsersScrollView = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(14f), dp(4f), dp(14f), dp(26f))
        }

        // 1. Visual Quota Pool Hero Card (3-Segment Distribution Track + 3 Compact Tiles + Create Modal CTA)
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCardElevated, "#4D6D4AFF", 20f)
            setPadding(dp(13f), dp(12f), dp(13f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }

        val heroHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(9f)
            }
        }
        val heroTitleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            }
        }
        heroTitleCol.addView(
            makeLabel(
                if (isFa) "💎 استخر حجم اشتراک شما" else "💎 Your Subscription Quota Pool",
                12.6f,
                txtPrimary,
                bold = true
            )
        )
        subPoolRawPlanView = makeLabel(
            if (isFa) "کل بسته اصلی: —" else "Main Plan: —",
            9.8f,
            txtMuted
        ).apply {
            setPadding(0, dp(2f), 0, 0)
        }
        heroTitleCol.addView(subPoolRawPlanView)
        heroHdr.addView(heroTitleCol)

        subSlotsPillView = makeChip(
            if (isFa) "ظرفیت: 0 از 3" else "Slots: 0 / 3",
            "#1F818CF8",
            "#55818CF8",
            "#C4B5FD"
        ).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
        }
        heroHdr.addView(subSlotsPillView)
        heroCard.addView(heroHdr)

        // 3-Segment Visual Quota Distribution Track
        val segTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = GradientDrawable().apply {
                cornerRadius = dp(5f).toFloat()
                setColor(com.seyyedvpn.client.ThemeRemap.pc(bgInput))
            }
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(9f)).apply {
                bottomMargin = dp(7f)
            }
        }
        subSegPersonalView = View(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc("#2ACC8A"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.25f)
        }
        subSegAllocatedView = View(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc("#FFA640"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.15f)
        }
        subSegFreeView = View(this).apply {
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc("#5538BDF8"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.60f)
        }
        segTrack.addView(subSegPersonalView)
        segTrack.addView(subSegAllocatedView)
        segTrack.addView(subSegFreeView)
        heroCard.addView(segTrack)

        // 3-Dot Legend Strip
        val legendRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        fun makeLegendDotItem(colorHex: String, text: String): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(dp(5f), 0, dp(5f), 0)
                }
                addView(View(this@MainActivity).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(com.seyyedvpn.client.ThemeRemap.pc(colorHex))
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(7f), dp(7f)).apply {
                        marginEnd = dp(4f)
                    }
                })
                addView(makeLabel(text, 9.2f, txtMuted, bold = true))
            }
        }
        legendRow.addView(makeLegendDotItem("#2ACC8A", if (isFa) "مصرف شما" else "Your Usage"))
        legendRow.addView(makeLegendDotItem("#FFA640", if (isFa) "سهم زیرمجموعه" else "Sub-Users Share"))
        legendRow.addView(makeLegendDotItem("#38BDF8", if (isFa) "آزاد و قابل اختصاص" else "Free Allocatable"))
        heroCard.addView(legendRow)

        // 3 Equal Compact Stat Tiles (Zero Multi-TB Clipping!)
        val tilesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(11f)
            }
        }

        fun makeStatTile(
            borderHex: String,
            labelColor: String,
            labelText: String,
            valOut: (TextView) -> Unit,
            subOut: (TextView) -> Unit,
            mEnd: Float = 0f,
            mStart: Float = 0f
        ): LinearLayout {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = makeRoundedBox(bgInput, borderHex, 12f)
                setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(mEnd)
                    marginStart = dp(mStart)
                }
            }
            box.addView(makeLabel(labelText, 9.2f, labelColor, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val valTv = makeLabel("—", 12.2f, txtPrimary, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2f), 0, dp(1f))
            }
            valOut(valTv)
            box.addView(valTv)
            val subTv = makeLabel("—", 8.8f, txtMuted).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            subOut(subTv)
            box.addView(subTv)
            return box
        }

        tilesRow.addView(
            makeStatTile(
                borderHex = "#3D2ACC8A",
                labelColor = "#2ACC8A",
                labelText = if (isFa) "سقف شخصی شما" else "Your Personal Cap",
                valOut = { subOwnerShareValView = it },
                subOut = { subOwnerUsedSubView = it },
                mEnd = 3f
            )
        )
        tilesRow.addView(
            makeStatTile(
                borderHex = "#3DFFA640",
                labelColor = "#FFA640",
                labelText = if (isFa) "سهم زیرمجموعه" else "Sub-Users Share",
                valOut = { subAllocatedValView = it },
                subOut = { subAllocatedSubView = it },
                mStart = 3f,
                mEnd = 3f
            )
        )
        tilesRow.addView(
            makeStatTile(
                borderHex = "#3D38BDF8",
                labelColor = "#38BDF8",
                labelText = if (isFa) "قابل اختصاص" else "Available Pool",
                valOut = { subFreePoolValView = it },
                subOut = { subAllocatableHintView = it },
                mStart = 3f
            )
        )
        heroCard.addView(tilesRow)

        subOpenCreateModalBtn = TextView(this).apply {
            text = if (isFa) "＋ ساخت کاربر زیرمجموعه جدید" else "＋ Create New Sub-User"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
            gravity = Gravity.CENTER
            background = makeAccentGradient(13f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                val dto = cachedSubUsersOverview
                if (dto != null && dto.activeSubUsersCount >= dto.maxSubUsers) {
                    toast(
                        if (settings.language == "fa")
                            "ظرفیت ساخت کاربر زیرمجموعه تکمیل است (${dto.activeSubUsersCount} از ${dto.maxSubUsers})"
                        else
                            "Sub-user slots are full (${dto.activeSubUsersCount}/${dto.maxSubUsers})"
                    )
                } else {
                    showSubUserEditorDialog(null)
                }
            }
        }
        heroCard.addView(subOpenCreateModalBtn)
        content.addView(heroCard)

        // 2. Sub-Users List Section Header
        val listHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(2f), 0, dp(2f), dp(8f))
            }
        }
        listHdr.addView(makeLabel(if (isFa) "👥 لیست کاربران زیرمجموعه شما" else "👥 Your Sub-Users", 12.3f, txtPrimary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        listHdr.addView(makeLabel(if (isFa) "🔒 قفل ۱ دیوایس فعال" else "🔒 1-Device Lock Active", 9.6f, txtMuted, bold = true))
        content.addView(listHdr)

        // Illustrated Empty-State Card
        subEmptyCardView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            background = makeRoundedBox(bgCard, borderCol, 16f)
            setPadding(dp(20f), dp(24f), dp(20f), dp(24f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        subEmptyCardView.addView(TextView(this).apply {
            text = "👥"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            gravity = Gravity.CENTER
            background = makeRoundedBox("#1A818CF8", "#44818CF8", 15f)
            layoutParams = LinearLayout.LayoutParams(dp(48f), dp(48f)).apply {
                bottomMargin = dp(10f)
            }
        })
        subEmptyCardView.addView(
            makeLabel(
                if (isFa) "هنوز کاربر زیرمجموعه‌ای ثبت نکرده‌اید" else "No sub-users created yet",
                12.4f,
                txtPrimary,
                bold = true
            ).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            }
        )
        subEmptyCardView.addView(
            makeLabel(
                if (isFa) "با دکمه بالا یک نام کاربری و حجم اختصاصی بسازید و به دوستان یا خانواده بدهید."
                else "Tap the button above to carve a dedicated username and GB quota from your plan.",
                10.3f,
                txtMuted
            ).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setPadding(0, dp(4f), 0, 0)
            }
        )
        content.addView(subEmptyCardView)

        // 3. Modern Sub-User Cards Container
        subUsersListBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        content.addView(subUsersListBox)

        subUsersScrollView.addView(content)
        root.addView(subUsersScrollView)
        return root
    }

    private fun loadSubUsersOverviewAsync(showToast: Boolean = false) {
        if (vault.account?.isSubUser == true) {
            navigateToScreenAnimated("Home")
            return
        }
        if (vault.sessionToken.isBlank()) return
        cachedSubUsersOverview?.let { applySubUsersOverviewToUi(it) }
        uiScope.launch {
            try {
                val devId = vault.boundDeviceId.ifBlank { settings.deviceId }
                val hb = BackendApi.checkHeartbeat(vault.sessionToken, devId)
                if (hb.flushedBytes > 0L) {
                    vault.account?.let { it.usedBytes += hb.flushedBytes; updateAccountPillUi() }
                }
                val dto = BackendApi.getSubUsers(vault.sessionToken, devId)
                if (dto.ok) {
                    cachedSubUsersOverview = dto
                    applySubUsersOverviewToUi(dto)
                    if (showToast) {
                        toast(if (settings.language == "fa") "لیست زیرمجموعه‌ها بروزرسانی شد" else "Sub-users list refreshed")
                    }
                }
            } catch (e: SessionRevokedException) {
                handleServerKickOnUi(e.message ?: "")
            } catch (e: Exception) {
                toast(e.message ?: "Error")
            }
        }
    }

    private fun applySubUsersOverviewToUi(dto: SubUsersOverview) {
        if (!::subUsersListBox.isInitialized) return
        val isFa = settings.language == "fa"
        val light = settings.isLightTheme

        subSlotsPillView.text = if (isFa) {
            com.seyyedvpn.client.model.UiDigitLocalizer.digits("ظرفیت: ${dto.activeSubUsersCount} از ${dto.maxSubUsers}")
        } else {
            "Slots: ${dto.activeSubUsersCount} / ${dto.maxSubUsers}"
        }

        val pWeight: Float
        val aWeight: Float
        val fWeight: Float
        if (dto.isUnlimitedPlan) {
            subPoolRawPlanView.text = if (isFa) {
                "کل بسته اصلی: نامحدود  •  مصرف کل پنل: ${formatSmartQuota(dto.rawPlanUsedBytes)}"
            } else {
                "Main Plan: Unlimited  •  Total Used: ${formatSmartQuota(dto.rawPlanUsedBytes)}"
            }
            pWeight = 0.25f
            aWeight = 0.15f
            fWeight = 0.60f
        } else {
            subPoolRawPlanView.text = if (isFa) {
                "کل بسته اصلی: ${formatSmartQuota(dto.rawPlanTotalBytes)}  •  مصرف کل پنل: ${formatSmartQuota(dto.rawPlanUsedBytes)}"
            } else {
                "Main Plan: ${formatSmartQuota(dto.rawPlanTotalBytes)}  •  Total Used: ${formatSmartQuota(dto.rawPlanUsedBytes)}"
            }
            val rawTotal = dto.rawPlanTotalBytes.coerceAtLeast(1L).toDouble()
            val p = (dto.ownerPersonalUsedBytes.toDouble() / rawTotal).coerceIn(0.03, 0.94)
            val subSum = dto.allocatedToSubsBytes + dto.deletedSubsUsedBytes
            val a = if (subSum > 0L) (subSum.toDouble() / rawTotal).coerceIn(0.04, 1.0 - p) else 0.0
            val f = (1.0 - p - a).coerceAtLeast(0.02)
            pWeight = p.toFloat()
            aWeight = a.toFloat()
            fWeight = f.toFloat()
        }
        (subSegPersonalView.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.weight = pWeight
            subSegPersonalView.layoutParams = it
        }
        (subSegAllocatedView.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.weight = aWeight
            subSegAllocatedView.layoutParams = it
        }
        (subSegFreeView.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.weight = fWeight
            subSegFreeView.layoutParams = it
        }

        // 3 Equal Compact Stat Tiles
        subOwnerShareValView.text = if (dto.isUnlimitedPlan) "∞" else formatSmartQuota(dto.ownerEffectiveTotalBytes)
        subOwnerUsedSubView.text = if (isFa) {
            "مصرف شما: ${formatSmartQuota(dto.ownerPersonalUsedBytes)}"
        } else {
            "Used: ${formatSmartQuota(dto.ownerPersonalUsedBytes)}"
        }

        subAllocatedValView.text = formatSmartQuota(dto.allocatedToSubsBytes)
        subAllocatedSubView.text = if (dto.deletedSubsUsedBytes > 0L) {
            if (isFa) "+ ${formatSmartQuota(dto.deletedSubsUsedBytes)} حذف‌شده"
            else "+ ${formatSmartQuota(dto.deletedSubsUsedBytes)} burned"
        } else {
            if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits("${dto.activeSubUsersCount} کاربر فعال")
            else "${dto.activeSubUsersCount} active users"
        }

        val remSlots = (dto.maxSubUsers - dto.activeSubUsersCount).coerceAtLeast(0)
        subFreePoolValView.text = if (dto.isUnlimitedPlan) "∞" else formatSmartQuota(dto.maxAllocatableNewBytes)
        subAllocatableHintView.text = if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits("$remSlots ظرفیت خالی") else "$remSlots slots free"

        val slotsFull = dto.activeSubUsersCount >= dto.maxSubUsers
        subOpenCreateModalBtn.alpha = if (slotsFull) 0.65f else 1.0f
        subOpenCreateModalBtn.text = if (slotsFull) {
            if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits("ظرفیت ساخت زیرمجموعه تکمیل است (${dto.activeSubUsersCount}/${dto.maxSubUsers})")
            else "Sub-User Slots Full (${dto.activeSubUsersCount}/${dto.maxSubUsers})"
        } else {
            if (isFa) "＋ ساخت کاربر زیرمجموعه جدید" else "＋ Create New Sub-User"
        }

        // Sync Owner's effective personal ceiling (e.g. 50 GB -> 40 GB) on Home card immediately
        if (!dto.isUnlimitedPlan) {
            vault.account?.let { acc ->
                acc.totalBytes = dto.ownerEffectiveTotalBytes
                acc.usedBytes = dto.ownerPersonalUsedBytes
                acc.maxSubUsers = dto.maxSubUsers
                acc.activeSubUsersCount = dto.activeSubUsersCount
                acc.allocatedToSubsBytes = dto.allocatedToSubsBytes
                acc.deletedSubsUsedBytes = dto.deletedSubsUsedBytes
                storage.saveVault(vault)
                updateAccountPillUi()
            }
        }

        subUsersListBox.removeAllViews()
        if (dto.subUsers.isEmpty()) {
            subEmptyCardView.visibility = View.VISIBLE
            return
        }
        subEmptyCardView.visibility = View.GONE

        for (su in dto.subUsers) {
            val pct = if (su.quotaBytes > 0L) (su.usedBytes.toDouble() * 100.0 / su.quotaBytes.toDouble()).coerceIn(0.0, 100.0) else 0.0
            val ratio = if (su.quotaBytes > 0L) (su.usedBytes.toFloat() / su.quotaBytes.toFloat()).coerceIn(0.02f, 1f) else 0.02f
            val exhausted = su.quotaBytes > 0L && su.usedBytes >= su.quotaBytes

            val statusTxt: String
            val statusBg: String
            val statusFg: String
            val barColor: String
            val cardBorder: String
            val avatarBg: String
            val avatarBorder: String
            when {
                su.isBlocked -> {
                    statusTxt = if (isFa) "⛔ متوقف" else "⛔ Paused"
                    statusBg = "#24FB7185"
                    statusFg = "#FB7185"
                    barColor = "#FB7185"
                    cardBorder = "#55FB7185"
                    avatarBg = "#1FFB7185"
                    avatarBorder = "#4DFB7185"
                }
                exhausted -> {
                    statusTxt = if (isFa) "⚠ اتمام حجم" else "⚠ Quota Full"
                    statusBg = "#24F59E0B"
                    statusFg = "#FBBF24"
                    barColor = "#F59E0B"
                    cardBorder = "#55F59E0B"
                    avatarBg = "#1FF59E0B"
                    avatarBorder = "#4DF59E0B"
                }
                su.activeDevice?.isOnlineNow == true -> {
                    statusTxt = if (isFa) "🟢 آنلاین" else "🟢 Online"
                    statusBg = "#222ACC8A"
                    statusFg = "#34D399"
                    barColor = "#2ACC8A"
                    cardBorder = "#4D2ACC8A"
                    avatarBg = "#1C2ACC8A"
                    avatarBorder = "#4D2ACC8A"
                }
                else -> {
                    statusTxt = if (isFa) "✓ فعال" else "✓ Active"
                    statusBg = "#1F818CF8"
                    statusFg = "#A78BFA"
                    barColor = "#818CF8"
                    cardBorder = borderCol
                    avatarBg = "#1C818CF8"
                    avatarBorder = "#44818CF8"
                }
            }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = makeRoundedBox(bgCard, cardBorder, 16f)
                setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10f)
                }
            }

            // Row 1: Avatar Initial Orb + Username/Note + Top Status Pill
            val headRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(9f)
                }
            }

            val initial = su.username.firstOrNull()?.uppercaseChar()?.toString() ?: "U"
            headRow.addView(TextView(this).apply {
                text = initial
                typeface = AppFonts.bold(this@MainActivity)
                setTextColor(com.seyyedvpn.client.ThemeRemap.pc(barColor))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                gravity = Gravity.CENTER
                background = makeRoundedBox(avatarBg, avatarBorder, 11f)
                layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f)).apply {
                    marginEnd = dp(9f)
                }
            })

            val identCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6f)
                }
            }
            val nameRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            nameRow.addView(makeLabel(su.username, 13.2f, txtPrimary, bold = true).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (su.note.isNotBlank()) {
                nameRow.addView(makeLabel(su.note, 9.4f, txtSecondary, bold = true).apply {
                    background = makeRoundedBox(bgInput, borderCol, 6f)
                    setPadding(dp(6f), dp(1.5f), dp(6f), dp(1.5f))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(6f)
                    }
                })
            }
            if (su.adblockEnabled || su.familySafeEnabled) {
                val shieldBadgeTxt = when {
                    su.familySafeEnabled && su.adblockEnabled -> if (isFa) "🛡️ سپر کودک + 🚫 ضدتبلیغ" else "🛡️ Family + 🚫 AdBlock"
                    su.familySafeEnabled -> if (isFa) "🛡️ سپر کودک" else "🛡️ Family Safe"
                    else -> if (isFa) "🚫 ضدتبلیغ" else "🚫 AdBlock"
                }
                nameRow.addView(makeLabel(shieldBadgeTxt, 8.9f, if (light) "#047857" else "#6EE7B7", bold = true).apply {
                    background = makeRoundedBox("#1E10B981", "#4D10B981", 6f)
                    setPadding(dp(6f), dp(1.5f), dp(6f), dp(1.5f))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(6f)
                    }
                })
            }
            identCol.addView(nameRow)

            val devLine = su.activeDevice?.let { dv ->
                val pIcon = if (dv.platform.equals("android", true)) "📱" else "💻"
                val mdl = dv.deviceModel.ifBlank { dv.platform }
                "🔒 $pIcon $mdl  •  ${dv.deviceCode}"
            } ?: (if (isFa) "🔓 آماده ورود در ۱ دستگاه" else "🔓 Ready for 1-device login")

            identCol.addView(makeLabel(devLine, 9.6f, txtMuted).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2f), 0, 0)
            })
            headRow.addView(identCol)

            headRow.addView(makeLabel(statusTxt, 9.6f, statusFg, bold = true).apply {
                background = makeRoundedBox(statusBg, "#00000000", 8f)
                setPadding(dp(8f), dp(3.5f), dp(8f), dp(3.5f))
            })
            card.addView(headRow)

            // Row 2: Inset Quota & 2-Tile Platform Telemetry Box
            val telemetryBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = makeRoundedBox(bgInput, borderCol, 11f)
                setPadding(dp(9f), dp(8f), dp(9f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(9f)
                }
            }

            val qHdrRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(5f)
                }
            }
            qHdrRow.addView(
                makeLabel(
                    if (isFa) "مصرف حجم اختصاصی" else "Allocated Quota Usage",
                    9.5f,
                    txtMuted,
                    bold = true
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
            )

            val qNumsWrap = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
            }
            qNumsWrap.addView(makeLabel("${formatSmartQuota(su.usedBytes)} / ${formatSmartQuota(su.quotaBytes)}", 10.8f, txtPrimary, bold = true).apply {
                typeface = metricTypeface()
            })
            qNumsWrap.addView(makeLabel(com.seyyedvpn.client.model.UiDigitLocalizer.digits("${trimQuotaNum(pct, 1)}%"), 9.4f, barColor, bold = true).apply {
                typeface = metricTypeface()
                background = makeRoundedBox(statusBg, "#00000000", 5f)
                setPadding(dp(5f), dp(1f), dp(5f), dp(1f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(6f)
                }
            })
            qHdrRow.addView(qNumsWrap)
            telemetryBox.addView(qHdrRow)

            telemetryBox.addView(VibeFarsiHorizontalBarView(this).apply {
                configure(if (su.usedBytes > 0L) ratio else 0.015f, 1f, barColor, false, light, isFa)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(7f)).apply {
                    bottomMargin = dp(7f)
                }
            })

            val platRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            fun makePlatMiniTile(label: String, valStr: String, valHex: String, isFirst: Boolean): LinearLayout {
                return LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = makeRoundedBox(bgCard, "#00000000", 7f)
                    setPadding(dp(7f), dp(4f), dp(7f), dp(4f))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (isFirst) marginEnd = dp(3f) else marginStart = dp(3f)
                    }
                    addView(makeLabel(label, 9.3f, txtMuted, bold = true).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    addView(makeLabel(valStr, 9.8f, valHex, bold = true).apply {
                        typeface = metricTypeface()
                        layoutDirection = View.LAYOUT_DIRECTION_LTR
                    })
                }
            }
            platRow.addView(makePlatMiniTile(if (isFa) "📱 اندروید" else "📱 Android", formatSmartQuota(su.androidBytes), "#FFA640", isFirst = true))
            platRow.addView(makePlatMiniTile(if (isFa) "💻 ویندوز" else "💻 Windows", formatSmartQuota(su.windowsBytes), "#4895EF", isFirst = false))
            telemetryBox.addView(platRow)
            card.addView(telemetryBox)

            // Row 3: Uniform Single-Row 5-Action Dock (Zero Ragged Wrapping!)
            val actRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            fun makeDockBtn(label: String, weight: Float, onClick: () -> Unit): TextView {
                return makeChip(label, bgCardElevated, borderCol, txtPrimary).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.6f)
                    setPadding(dp(4f), 0, dp(4f), 0)
                    layoutParams = LinearLayout.LayoutParams(0, dp(31f), weight).apply {
                        marginEnd = dp(4f)
                    }
                    setOnClickListener { onClick() }
                }
            }
            actRow.addView(makeDockBtn(if (isFa) "📋 کپی" else "📋 Copy", 0.95f) { copySubUserCreds(su) })
            actRow.addView(makeDockBtn(if (isFa) "✎ ویرایش" else "✎ Edit", 1.05f) { showSubUserEditorDialog(su) })
            actRow.addView(makeDockBtn(if (isFa) "🔓 دستگاه" else "🔓 Device", 1.15f) { releaseSubUserDevice(su) })
            val blockShortLabel = if (su.isBlocked) {
                if (isFa) "▶ فعال" else "▶ Resume"
            } else {
                if (isFa) "⏸ توقف" else "⏸ Pause"
            }
            actRow.addView(makeDockBtn(blockShortLabel, 1.05f) { toggleBlockSubUser(su) })
            actRow.addView(makeChip("🗑", "#1AFB7185", "#55FB7185", "#FB7185").apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(dp(34f), dp(31f))
                setOnClickListener { confirmDeleteSubUser(su) }
            })
            card.addView(actRow)

            subUsersListBox.addView(card)
        }
    }

    private fun generateCleanRandomSubPassword(): String {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        val sb = StringBuilder("Sv")
        val rnd = java.security.SecureRandom()
        repeat(6) {
            sb.append(alphabet[rnd.nextInt(alphabet.length)])
        }
        return sb.toString()
    }

    private fun showSubUserEditorDialog(editingItem: SubUserItem?) {
        activeSubUserEditorDialog?.dismiss()
        val isFa = settings.language == "fa"
        val light = settings.isLightTheme
        val isEdit = editingItem != null

        val modalCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox(bgCard, "#66818CF8", 22f)
            setPadding(dp(17f), dp(15f), dp(17f), dp(15f))
        }

        // Modal Header
        val hdrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        val hdrTitleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            }
        }
        hdrTitleCol.addView(
            makeLabel(
                if (isEdit) {
                    if (isFa) "✎ ویرایش کاربر «${editingItem!!.username}»" else "✎ Edit Sub-User '${editingItem!!.username}'"
                } else {
                    if (isFa) "✨ ساخت کاربر زیرمجموعه جدید" else "✨ Create New Sub-User"
                },
                13.8f,
                txtPrimary,
                bold = true
            )
        )
        hdrTitleCol.addView(
            makeLabel(
                if (isEdit) {
                    if (isFa) "تغییر حجم اختصاصی، رمز عبور یا عنوان کاربر" else "Adjust dedicated GB quota, password, or label"
                } else {
                    if (isFa) "اختصاص اکانت تک‌دیوایسی مجزا از حجم اشتراک شما" else "Carve a 1-device account from your subscription pool"
                },
                9.6f,
                txtMuted
            ).apply { setPadding(0, dp(2f), 0, 0) }
        )
        hdrRow.addView(hdrTitleCol)

        val closeXBtn = makeChip("✕", bgInput, borderCol, txtSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(dp(30f), dp(30f))
        }
        hdrRow.addView(closeXBtn)
        modalCard.addView(hdrRow)

        // Row 1: Username + Password (with equal 24dp header height so inputs align pixel-perfectly!)
        val rowCreds = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        val colUser = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4f)
            }
        }
        val userHdrWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24f)).apply {
                bottomMargin = dp(4f)
            }
        }
        userHdrWrap.addView(makeLabel(if (isFa) "نام کاربری (انگلیسی)" else "Username (a-z, 0-9)", 10.3f, txtSecondary, bold = true))
        colUser.addView(userHdrWrap)

        val modalUserInput = makeEdit("", ltr = true).apply {
            if (isEdit) {
                setText(editingItem!!.username)
                isEnabled = false
                alpha = 0.65f
            }
        }
        colUser.addView(modalUserInput)

        val colPass = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4f)
            }
        }
        val passHdrWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24f)).apply {
                bottomMargin = dp(4f)
            }
        }
        passHdrWrap.addView(
            makeLabel(
                if (isEdit) {
                    if (isFa) "رمز جدید (اختیاری)" else "New Pass (opt)"
                } else {
                    if (isFa) "رمز عبور" else "Password"
                },
                10.3f,
                txtSecondary,
                bold = true
            ).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        val modalPassInput = makeEdit("", ltr = true).apply {
            if (!isEdit) {
                setText(generateCleanRandomSubPassword())
            }
        }
        passHdrWrap.addView(makeChip(if (isFa) "🎲 خودکار" else "🎲 Auto", "#1F818CF8", "#4D818CF8", "#C4B5FD").apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.9f)
            setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
            setOnClickListener {
                val rnd = generateCleanRandomSubPassword()
                modalPassInput.setText(rnd)
                modalPassInput.setSelection(rnd.length)
            }
        })
        colPass.addView(passHdrWrap)
        colPass.addView(modalPassInput)

        rowCreds.addView(colUser)
        rowCreds.addView(colPass)
        modalCard.addView(rowCreds)

        // Row 2: Symmetric Quota GB + Person Label
        val rowQuota = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(9f)
            }
        }
        val colGb = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4f)
            }
        }
        colGb.addView(makeLabel(if (isFa) "حجم اختصاصی (GB)" else "Dedicated Quota (GB)", 10.3f, txtSecondary, bold = true).apply {
            setPadding(0, 0, 0, dp(4f))
        })
        val initialGbStr = if (isEdit) {
            trimQuotaNum(editingItem!!.quotaBytes.toDouble() / 1073741824.0, 2)
        } else {
            "10"
        }
        val modalQuotaInput = makeEdit("10", ltr = true).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            gravity = Gravity.CENTER
            typeface = AppFonts.bold(this@MainActivity)
            setText(initialGbStr)
        }
        colGb.addView(modalQuotaInput)

        val colNote = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4f)
            }
        }
        colNote.addView(makeLabel(if (isFa) "نام شخص / عنوان (اختیاری)" else "Person Label (optional)", 10.3f, txtSecondary, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, dp(4f))
        })
        val modalNoteInput = makeEdit("", ltr = false).apply {
            if (isEdit) setText(editingItem!!.note)
        }
        colNote.addView(modalNoteInput)

        rowQuota.addView(colGb)
        rowQuota.addView(colNote)
        modalCard.addView(rowQuota)

        // 5-Chip Interactive Highlighted Preset Bar (5 / 10 / 20 / 50 / 100 GB)
        val presetsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(9f)
            }
        }
        val presetValues = listOf(5.0 to "5", 10.0 to "10", 20.0 to "20", 50.0 to "50", 100.0 to "100")
        val presetChips = ArrayList<Pair<Double, TextView>>()
        for ((idx, pair) in presetValues.withIndex()) {
            val (pNum, pStr) = pair
            val chip = makeChip(com.seyyedvpn.client.model.UiDigitLocalizer.digits("$pStr GB"), bgInput, borderCol, txtSecondary).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.6f)
                setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(4f)
                }
                setOnClickListener {
                    modalQuotaInput.setText(pStr)
                    modalQuotaInput.setSelection(pStr.length)
                }
            }
            presetChips.add(pNum to chip)
            presetsRow.addView(chip)
        }
        modalCard.addView(presetsRow)

        // Live Balance Impact Preview Strip
        val livePreviewTxt = makeLabel("", 9.8f, "#34D399", bold = true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = makeRoundedBox("#142ACC8A", "#382ACC8A", 11f)
            setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        modalCard.addView(livePreviewTxt)

        fun updatePresetHighlightAndPreview() {
            val gbVal = com.seyyedvpn.client.model.UiDigitLocalizer.toAsciiDigits(modalQuotaInput.text?.toString())
                .trim().replace(',', '.').toDoubleOrNull() ?: 0.0
            for ((pNum, chip) in presetChips) {
                val active = kotlin.math.abs(gbVal - pNum) < 0.01
                if (active) {
                    chip.background = makeRoundedBox(if (light) "#EDE9FE" else "#28818CF8", "#818CF8", 11f)
                    chip.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(if (light) "#4F46E5" else "#E0E7FF"))
                } else {
                    chip.background = makeRoundedBox(bgInput, borderCol, 11f)
                    chip.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
                }
            }

            val dto = cachedSubUsersOverview
            if (gbVal <= 0.05) {
                livePreviewTxt.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#34D399"))
                livePreviewTxt.background = makeRoundedBox("#142ACC8A", "#382ACC8A", 11f)
                livePreviewTxt.text = if (isFa) {
                    "💡 حجم مورد نظر به گیگابایت را وارد یا از دکمه‌های بالا انتخاب کنید."
                } else {
                    "💡 Enter or pick a GB quota slice above."
                }
                return
            }

            val reqBytes = kotlin.math.round(gbVal * 1073741824.0).toLong()
            if (dto == null || dto.isUnlimitedPlan) {
                livePreviewTxt.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#34D399"))
                livePreviewTxt.background = makeRoundedBox("#142ACC8A", "#382ACC8A", 11f)
                livePreviewTxt.text = if (isFa) {
                    "💡 حجم اختصاصی این کاربر: ${formatSmartQuota(reqBytes)} (اشتراک اصلی شما نامحدود است)"
                } else {
                    "💡 Dedicated slice: ${formatSmartQuota(reqBytes)} (Your main plan is unlimited)"
                }
                return
            }

            val prevEditingQuota = editingItem?.quotaBytes ?: 0L
            val maxAllowed = dto.maxAllocatableNewBytes + prevEditingQuota
            if (reqBytes > maxAllowed) {
                livePreviewTxt.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#FB7185"))
                livePreviewTxt.background = makeRoundedBox("#1FFB7185", "#4DFB7185", 11f)
                livePreviewTxt.text = if (isFa) {
                    "⚠ این مقدار از سقف قابل اختصاص شما (${formatSmartQuota(maxAllowed)}) بیشتر است!"
                } else {
                    "⚠ Exceeds your maximum allocatable balance (${formatSmartQuota(maxAllowed)})!"
                }
            } else {
                val newOwnerCap = (dto.ownerEffectiveTotalBytes + prevEditingQuota - reqBytes).coerceAtLeast(0L)
                livePreviewTxt.setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#34D399"))
                livePreviewTxt.background = makeRoundedBox("#142ACC8A", "#382ACC8A", 11f)
                livePreviewTxt.text = if (isFa) {
                    "💡 پس از ثبت ${formatSmartQuota(reqBytes)}، سقف شخصی شما ${formatSmartQuota(newOwnerCap)} خواهد بود."
                } else {
                    "💡 After allocating ${formatSmartQuota(reqBytes)}, your personal cap will be ${formatSmartQuota(newOwnerCap)}."
                }
            }
        }

        modalQuotaInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updatePresetHighlightAndPreview()
            }
        })
        updatePresetHighlightAndPreview()

        // Family Safe & AdBlock Shield Card
        val shieldCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(if (light) "#ECFDF5" else "#1210B981", "#4410B981", 12f)
            setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        shieldCard.addView(
            makeLabel(
                if (isFa) "🛡️ سپر حفاظت خانواده و حذف تبلیغات برای این کاربر"
                else "🛡️ Family Safe & AdBlock Shield for this Sub-User",
                10.0f,
                if (light) "#047857" else "#6EE7B7",
                bold = true
            ).apply {
                setPadding(0, 0, 0, dp(5f))
            }
        )
        val tintList = android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(com.seyyedvpn.client.ThemeRemap.pc("#10B981"), com.seyyedvpn.client.ThemeRemap.pc(txtMuted))
        )
        val modalAdBlockChk = android.widget.CheckBox(this).apply {
            text = if (isFa) "🚫 حذف تبلیغات مزاحم و ردیاب‌ها (AdBlock Shield)" else "🚫 Block intrusive ads & trackers (AdBlock Shield)"
            typeface = AppFonts.regular(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.1f)
            buttonTintList = tintList
            isChecked = editingItem?.adblockEnabled == true
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
        }
        val modalFamilySafeChk = android.widget.CheckBox(this).apply {
            text = if (isFa) "🛡️ سپر کودک و خانواده — مسدودسازی محتوای نامناسب و فیشینگ" else "🛡️ Child & Family Safe — block adult content & phishing"
            typeface = AppFonts.regular(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.1f)
            buttonTintList = tintList
            isChecked = editingItem?.familySafeEnabled == true
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
        }
        shieldCard.addView(modalAdBlockChk)
        shieldCard.addView(modalFamilySafeChk)
        modalCard.addView(shieldCard)

        // Compact Rule Strip
        modalCard.addView(
            makeLabel(
                if (isFa) "🔒 محدود به ۱ دستگاه هم‌زمان • در صورت حذف کاربر، حجم مصرف‌شدهٔ او از اشتراک شما کسر باقی می‌ماند."
                else "🔒 1 active device at a time • Consumed traffic of deleted sub-users stays deducted.",
                9.3f,
                "#FCD34D"
            ).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                background = makeRoundedBox("#12F59E0B", "#30F59E0B", 11f)
                setPadding(dp(9f), dp(6.5f), dp(9f), dp(6.5f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12f)
                }
            }
        )

        // Submit + Cancel Buttons Row
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val submitModalBtn = TextView(this).apply {
            text = if (isEdit) {
                if (isFa) "💾 ذخیره تغییرات کاربر" else "💾 Save Changes"
            } else {
                if (isFa) "✨ ساخت کاربر و اختصاص حجم" else "✨ Create & Allocate Quota"
            }
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
            gravity = Gravity.CENTER
            background = makeAccentGradient(13f)
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(7f)
            }
        }
        val cancelModalBtn = makeChip(if (isFa) "انصراف" else "Cancel", bgCardElevated, borderCol, txtSecondary).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.0f)
            setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
        }
        actionRow.addView(submitModalBtn)
        actionRow.addView(cancelModalBtn)
        modalCard.addView(actionRow)

        val scrollWrap = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(modalCard)
        }

        @Suppress("DEPRECATION")
        val dlg = AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setView(scrollWrap)
            .setCancelable(true)
            .create()

        closeXBtn.setOnClickListener { dlg.dismiss() }
        cancelModalBtn.setOnClickListener { dlg.dismiss() }

        submitModalBtn.setOnClickListener {
            if (subUsersActionBusy || vault.sessionToken.isBlank()) return@setOnClickListener
            val uname = modalUserInput.text?.toString()?.trim()?.lowercase().orEmpty()
            val pwd = modalPassInput.text?.toString()?.trim().orEmpty()
            val note = modalNoteInput.text?.toString()?.trim().orEmpty()
            val quotaGb = com.seyyedvpn.client.model.UiDigitLocalizer.toAsciiDigits(modalQuotaInput.text?.toString())
                .trim().replace(',', '.').toDoubleOrNull()
            if (quotaGb == null || quotaGb < 0.1) {
                toast(if (isFa) "لطفاً حجم معتبر به گیگابایت (مثلاً 10) وارد کنید" else "Enter a valid GB quota (e.g. 10)")
                return@setOnClickListener
            }
            if (!isEdit) {
                if (uname.length < 3) {
                    toast(if (isFa) "نام کاربری حداقل ۳ کاراکتر انگلیسی/عدد باشد" else "Username must be at least 3 chars")
                    return@setOnClickListener
                }
                if (pwd.length < 4) {
                    toast(if (isFa) "رمز عبور حداقل ۴ کاراکتر باشد" else "Password must be at least 4 chars")
                    return@setOnClickListener
                }
            } else if (pwd.isNotEmpty() && pwd.length < 4) {
                toast(if (isFa) "رمز عبور جدید باید حداقل ۴ کاراکتر باشد" else "New password must be at least 4 chars")
                return@setOnClickListener
            }

            val adBlockOn = modalAdBlockChk.isChecked
            val familySafeOn = modalFamilySafeChk.isChecked
            subUsersActionBusy = true
            submitModalBtn.alpha = 0.6f
            uiScope.launch {
                try {
                    val devId = vault.boundDeviceId.ifBlank { settings.deviceId }
                    val dto = if (!isEdit) {
                        val created = BackendApi.createSubUser(vault.sessionToken, devId, uname, pwd, quotaGb, note, adBlockOn, familySafeOn)
                        recentSubPasswords[uname] = pwd
                        try {
                            val qBytes = kotlin.math.round(quotaGb * 1073741824.0).toLong()
                            val shieldLineFa = when {
                                familySafeOn && adBlockOn -> "\n🛡️ سپر کودک و حذف تبلیغات فعال"
                                familySafeOn -> "\n🛡️ سپر حفاظت کودک فعال"
                                adBlockOn -> "\n🚫 سپر حذف تبلیغات فعال"
                                else -> ""
                            }
                            val shieldLineEn = when {
                                familySafeOn && adBlockOn -> "\n🛡️ Family Safe & AdBlock Shield Active"
                                familySafeOn -> "\n🛡️ Family Safe Shield Active"
                                adBlockOn -> "\n🚫 AdBlock Shield Active"
                                else -> ""
                            }
                            val clip = if (isFa) {
                                "🔐 اشتراک اختصاصی Seyyed\n👤 نام کاربری: $uname\n🔑 رمز عبور: $pwd\n📦 حجم اختصاصی: ${formatSmartQuota(qBytes)}\n📱💻 قابل استفاده روی ۱ دستگاه فعال$shieldLineFa"
                            } else {
                                "🔐 Seyyed Dedicated Access\n👤 Username: $uname\n🔑 Password: $pwd\n📦 Quota: ${formatSmartQuota(qBytes)}\n📱💻 Active on 1 device at a time$shieldLineEn"
                            }
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Seyyed Sub-User", clip))
                        } catch (_: Exception) {
                        }
                        toast(if (isFa) "کاربر «$uname» ساخته شد و مشخصات کپی گردید ✓" else "Sub-user '$uname' created & copied ✓")
                        created
                    } else {
                        val updated = BackendApi.updateSubUser(vault.sessionToken, devId, editingItem!!.id, quotaGb, pwd, note, adBlockOn, familySafeOn)
                        if (pwd.isNotEmpty()) recentSubPasswords[uname] = pwd
                        toast(if (isFa) "تغییرات «$uname» ذخیره شد ✓" else "Updated '$uname' ✓")
                        updated
                    }
                    cachedSubUsersOverview = dto
                    dlg.dismiss()
                    applySubUsersOverviewToUi(dto)
                    refreshCloudUsageOverviewAsync()
                } catch (e: Exception) {
                    toast(e.message ?: "Error")
                } finally {
                    subUsersActionBusy = false
                    submitModalBtn.alpha = 1f
                }
            }
        }

        activeSubUserEditorDialog = dlg
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        animateDialogCardEntrance(modalCard)
    }

    private fun copySubUserCreds(su: SubUserItem) {
        val isFa = settings.language == "fa"
        val pwdPart = recentSubPasswords[su.username.lowercase()]
            ?: (if (isFa) "(رمز تعیین‌شده توسط شما)" else "(Password set by you)")
        val text = if (isFa) {
            "🔐 اشتراک اختصاصی Seyyed\n👤 نام کاربری: ${su.username}\n🔑 رمز عبور: $pwdPart\n📦 حجم اختصاصی: ${formatSmartQuota(su.quotaBytes)}\n📱💻 قابل استفاده روی ۱ دستگاه فعال (اندروید یا ویندوز)"
        } else {
            "🔐 Seyyed Dedicated Access\n👤 Username: ${su.username}\n🔑 Password: $pwdPart\n📦 Quota: ${formatSmartQuota(su.quotaBytes)}\n📱💻 Active on 1 device at a time (Android or Windows)"
        }
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("Seyyed Sub-User", text))
            toast(if (isFa) "مشخصات کاربر زیرمجموعه کپی شد 📋" else "Sub-user credentials copied 📋")
        } catch (_: Exception) {
        }
    }

    private fun releaseSubUserDevice(su: SubUserItem) {
        if (subUsersActionBusy || vault.sessionToken.isBlank()) return
        val isFa = settings.language == "fa"
        subUsersActionBusy = true
        uiScope.launch {
            try {
                val devId = vault.boundDeviceId.ifBlank { settings.deviceId }
                val dto = BackendApi.logoutSubUserDevice(vault.sessionToken, devId, su.id)
                cachedSubUsersOverview = dto
                applySubUsersOverviewToUi(dto)
                toast(if (isFa) "دستگاه فعال «${su.username}» آزاد شد 🔓" else "Released active device for '${su.username}' 🔓")
            } catch (e: Exception) {
                toast(e.message ?: "Error")
            } finally {
                subUsersActionBusy = false
            }
        }
    }

    private fun toggleBlockSubUser(su: SubUserItem) {
        if (subUsersActionBusy || vault.sessionToken.isBlank()) return
        val isFa = settings.language == "fa"
        subUsersActionBusy = true
        uiScope.launch {
            try {
                val devId = vault.boundDeviceId.ifBlank { settings.deviceId }
                val dto = BackendApi.toggleBlockSubUser(vault.sessionToken, devId, su.id)
                cachedSubUsersOverview = dto
                applySubUsersOverviewToUi(dto)
                toast(if (isFa) "وضعیت دسترسی «${su.username}» تغییر کرد" else "Toggled access for '${su.username}'")
            } catch (e: Exception) {
                toast(e.message ?: "Error")
            } finally {
                subUsersActionBusy = false
            }
        }
    }

    private fun confirmDeleteSubUser(su: SubUserItem) {
        if (subUsersActionBusy || vault.sessionToken.isBlank()) return
        val isFa = settings.language == "fa"
        val usedStr = formatSmartQuota(su.usedBytes)
        val freeReturnStr = formatSmartQuota((su.quotaBytes - su.usedBytes).coerceAtLeast(0L))

        val dlg = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox("#F50C1022", "#66EF4444", 22f)
            setPadding(dp(20f), dp(18f), dp(20f), dp(18f))
        }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f) }
        }
        val warnIcon = TextView(this).apply {
            text = "⚠"
            gravity = Gravity.CENTER
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#FCA5A5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = makeRoundedBox("#2AEF4444", "#55EF4444", 10f)
            layoutParams = LinearLayout.LayoutParams(dp(32f), dp(32f)).apply {
                if (isFa) leftMargin = dp(10f) else rightMargin = dp(10f)
            }
        }
        val titleTv = TextView(this).apply {
            text = if (isFa) "حذف کاربر زیرمجموعه" else "Delete Sub-User"
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        }
        hdr.addView(warnIcon); hdr.addView(titleTv)
        card.addView(hdr)

        val msgTv = TextView(this).apply {
            text = if (isFa) {
                "آیا از حذف کاربر زیرمجموعه «${su.username}» اطمینان دارید؟\n\n• حجم مصرف‌شده ($usedStr) از اشتراک کل شما کسر باقی می‌ماند.\n• حجم مصرف‌نشده ($freeReturnStr) به سهم شخصی شما بازگردانده می‌شود و اتصال او فوراً قطع می‌گردد."
            } else {
                "Delete sub-user '${su.username}'?\n\n• Already consumed traffic ($usedStr) stays deducted from your plan.\n• Unused allocated quota ($freeReturnStr) returns to your personal balance and their VPN disconnects immediately."
            }
            typeface = AppFonts.regular(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.3f)
            setLineSpacing(dpF(3f), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(16f) }
        }
        card.addView(msgTv)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val delBtn = TextView(this).apply {
            text = if (isFa) "🗑 بله، حذف شود" else "🗑 Delete"
            gravity = Gravity.CENTER
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            background = makeRoundedBox("#DC2626", "#F87171", 13f)
            setPadding(0, dp(10f), 0, dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f).apply {
                if (isFa) leftMargin = dp(8f) else rightMargin = dp(8f)
            }
            setOnClickListener {
                dlg.dismiss()
                subUsersActionBusy = true
                uiScope.launch {
                    try {
                        val devId = vault.boundDeviceId.ifBlank { settings.deviceId }
                        val dto = BackendApi.deleteSubUser(vault.sessionToken, devId, su.id)
                        cachedSubUsersOverview = dto
                        applySubUsersOverviewToUi(dto)
                        refreshCloudUsageOverviewAsync()
                        toast(if (isFa) "کاربر «${su.username}» حذف شد 🗑" else "Deleted '${su.username}' 🗑")
                    } catch (e: Exception) {
                        toast(e.message ?: "Error")
                    } finally {
                        subUsersActionBusy = false
                    }
                }
            }
        }
        val cancelBtn = TextView(this).apply {
            text = if (isFa) "انصراف" else "Cancel"
            gravity = Gravity.CENTER
            typeface = AppFonts.bold(this@MainActivity)
            setTextColor(com.seyyedvpn.client.ThemeRemap.pc("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            background = makeRoundedBox("#1B223C", "#3394A3B8", 13f)
            setPadding(0, dp(10f), 0, dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
            setOnClickListener { dlg.dismiss() }
        }
        btnRow.addView(delBtn); btnRow.addView(cancelBtn)
        card.addView(btnRow)
        dlg.setContentView(card)
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.90f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
        animateDialogCardEntrance(card)
    }

    // ==================== LIVE TUN PROCESS / APP ROUTING & USAGE STUDIO ====================

    private inner class TunCheckboxView(context: Context) : View(context) {
        var isCheckedState: Boolean = true
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val checkPath = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val inset = dpF(1.2f)
            val rad = dpF(6.5f)
            val rect = RectF(inset, inset, w - inset, h - inset)

            if (isCheckedState) {
                boxPaint.color = com.seyyedvpn.client.ThemeRemap.pc("#10B981")
                canvas.drawRoundRect(rect, rad, rad, boxPaint)
                borderPaint.color = com.seyyedvpn.client.ThemeRemap.pc("#34D399")
                borderPaint.strokeWidth = dpF(1.6f)
                canvas.drawRoundRect(rect, rad, rad, borderPaint)

                checkPaint.strokeWidth = dpF(2.2f)
                checkPath.reset()
                checkPath.moveTo(w * 0.24f, h * 0.52f)
                checkPath.lineTo(w * 0.43f, h * 0.71f)
                checkPath.lineTo(w * 0.77f, h * 0.31f)
                canvas.drawPath(checkPath, checkPaint)
            } else {
                borderPaint.color = com.seyyedvpn.client.ThemeRemap.pc(if (settings.isLightTheme) "#94A3B8" else "#64748B")
                borderPaint.strokeWidth = dpF(1.7f)
                canvas.drawRoundRect(rect, rad, rad, borderPaint)
            }
        }
    }

    private inner class TunAppsListAdapter : BaseAdapter() {
        override fun getCount(): Int = visibleTunApps.size
        override fun getItem(position: Int): com.seyyedvpn.client.core.TunAppEntry = visibleTunApps[position]
        override fun getItemId(position: Int): Long = position.toLong()

        private inner class Holder(
            val row: LinearLayout,
            val iconView: ImageView,
            val titleView: TextView,
            val liveDotView: View,
            val usageView: TextView,
            val checkView: TunCheckboxView
        )

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = getItem(position)
            val holder: Holder
            val view: View

            if (convertView == null || convertView.tag !is Holder) {
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
                }

                val iconBox = FrameLayout(this@MainActivity).apply {
                    background = makeRoundedBox(bgInput, borderCol, 10f)
                    layoutParams = LinearLayout.LayoutParams(dp(38f), dp(38f)).apply {
                        marginEnd = dp(10f)
                    }
                }
                val iconImg = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = FrameLayout.LayoutParams(dp(25f), dp(25f), Gravity.CENTER)
                }
                iconBox.addView(iconImg)
                row.addView(iconBox)

                val nameTv = makeLabel("", 12.4f, txtPrimary, bold = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8f)
                    }
                }
                row.addView(nameTv)

                val usagePill = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    background = makeRoundedBox(bgInput, borderCol, 8f)
                    setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(10f)
                    }
                }
                val dot = View(this@MainActivity).apply {
                    background = makeCircle("#10B981")
                    layoutParams = LinearLayout.LayoutParams(dp(5.5f), dp(5.5f)).apply {
                        marginEnd = dp(5f)
                    }
                }
                val usageTv = makeLabel("", 10.8f, txtSecondary, bold = true).apply {
                    typeface = metricTypeface()
                }
                usagePill.addView(dot)
                usagePill.addView(usageTv)
                row.addView(usagePill)

                val chk = TunCheckboxView(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(22f), dp(22f))
                }
                row.addView(chk)

                holder = Holder(row, iconImg, nameTv, dot, usageTv, chk)
                row.tag = holder
                view = row
            } else {
                view = convertView
                holder = convertView.tag as Holder
            }

            val rowBorder = if (item.isTunneled) "#33818CF8" else borderCol
            holder.row.background = makeRoundedBox(bgCard, rowBorder, 13f)
            holder.titleView.text = item.displayName
            holder.usageView.text = item.usageText
            holder.liveDotView.visibility = if (item.isLiveActive && item.usageBytes > 0L) View.VISIBLE else View.GONE
            holder.checkView.isCheckedState = item.isTunneled
            holder.iconView.setImageDrawable(
                com.seyyedvpn.client.core.TunProcessMonitor.loadCachedAppIcon(this@MainActivity, item.packageName)
            )

            holder.row.setOnClickListener {
                toggleTunAppSelection(item)
            }
            return view
        }
    }

    private fun buildTunAppsScreen(): LinearLayout {
        val isFa = settings.language == "fa"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // Top Chrome Header
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(16f), dp(13f), dp(16f), dp(6f))
        }
        hdr.addView(makeChip("←", bgCardElevated, borderCol, txtPrimary).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(38f), dp(38f))
            setOnClickListener { exitTunAppsAndApplyIfNeeded() }
        })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8f)
                marginEnd = dp(8f)
            }
        }
        titleCol.addView(makeLabel(T("TunAppsTitle"), 14.5f, txtPrimary, bold = true).apply {
            gravity = Gravity.CENTER
        })
        titleCol.addView(makeLabel(T("TunAppsSub"), 10.1f, txtMuted).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        hdr.addView(titleCol)
        hdr.addView(makeChip("↻", bgCardElevated, borderCol, txtPrimary).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(38f), dp(38f))
            setOnClickListener { refreshTunAppsSnapshotAsync(fullRebuild = true) }
        })
        root.addView(hdr)

        // Optional 1-Tap Usage Telemetry Permission Banner
        tunAppsPermBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBox("#1C38BDF8", "#4838BDF8", 12f)
            setPadding(dp(12f), dp(7f), dp(10f), dp(7f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(16f), dp(2f), dp(16f), dp(6f))
            }
        }
        tunAppsPermBanner.addView(makeLabel("📊 ${T("TunAppsUsagePermHint")}", 11f, txtPrimary, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            }
        })
        tunAppsPermBanner.addView(makeChip(T("TunAppsUsagePermBtn"), "#38BDF8", "#38BDF8", "#08101D").apply {
            setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
            setOnClickListener { openAndroidUsageAccessSettings() }
        })
        root.addView(tunAppsPermBanner)

        // Apply Pending Changes Banner (visible only while VPN is actively connected)
        tunAppsApplyBanner = makeLabel(T("TunAppsApplyBtn"), 11.5f, "#34D399", bold = true).apply {
            gravity = Gravity.CENTER
            background = makeRoundedBox("#1E10B981", "#5810B981", 12f)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(16f), dp(2f), dp(16f), dp(6f))
            }
            setOnClickListener { applyTunAppsHotReloadNow() }
        }
        root.addView(tunAppsApplyBanner)

        // Search Box
        tunAppsSearchIn = makeEdit("🔍 ${T("TunAppsSearchHint")}", ltr = false).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(16f), dp(2f), dp(16f), dp(7f))
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    applyTunAppsFilterToVisibleList()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        root.addView(tunAppsSearchIn)

        // Segmented Filter Pills: Live Apps | All Apps
        val segWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = makeRoundedBox(bgCard, borderCol, 11f)
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(16f), 0, dp(16f), dp(8f))
            }
        }
        tunAppsLiveFilterBtn = makeChip(T("TunAppsTabLive"), bgCard, bgCard, "#FFFFFF").apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                if (!tunAppsLiveOnly) {
                    tunAppsLiveOnly = true
                    updateTunAppsFilterPillsUi()
                    refreshTunAppsSnapshotAsync(fullRebuild = true)
                }
            }
        }
        tunAppsAllFilterBtn = makeChip(T("TunAppsTabAll"), bgCard, bgCard, txtSecondary).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                if (tunAppsLiveOnly) {
                    tunAppsLiveOnly = false
                    updateTunAppsFilterPillsUi()
                    refreshTunAppsSnapshotAsync(fullRebuild = true)
                }
            }
        }
        segWrap.addView(tunAppsLiveFilterBtn)
        segWrap.addView(tunAppsAllFilterBtn)
        root.addView(segWrap)

        // Smooth Recycled ListView
        val listFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        tunAppsAdapter = TunAppsListAdapter()
        tunAppsListView = ListView(this).apply {
            divider = null
            dividerHeight = dp(6f)
            setPadding(dp(16f), dp(2f), dp(16f), dp(16f))
            clipToPadding = false
            adapter = tunAppsAdapter
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        tunAppsEmptyText = makeLabel(
            if (isFa) "برنامه‌ای یافت نشد" else "No apps found",
            12f,
            txtMuted
        ).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        listFrame.addView(tunAppsListView)
        listFrame.addView(tunAppsEmptyText)
        root.addView(listFrame)

        updateTunAppsFilterPillsUi()
        return root
    }

    private fun updateTunAppsFilterPillsUi() {
        if (!::tunAppsLiveFilterBtn.isInitialized || !::tunAppsAllFilterBtn.isInitialized) return
        if (tunAppsLiveOnly) {
            tunAppsLiveFilterBtn.background = makeAccentGradient(8f)
            tunAppsLiveFilterBtn.setTextColor(Color.WHITE)
            tunAppsAllFilterBtn.background = makeRoundedBox("#00000000", "#00000000", 8f)
            tunAppsAllFilterBtn.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
        } else {
            tunAppsAllFilterBtn.background = makeAccentGradient(8f)
            tunAppsAllFilterBtn.setTextColor(Color.WHITE)
            tunAppsLiveFilterBtn.background = makeRoundedBox("#00000000", "#00000000", 8f)
            tunAppsLiveFilterBtn.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtSecondary))
        }
    }

    private fun setTunAppsLivePolling(active: Boolean) {
        tunAppsPollJob?.cancel()
        tunAppsPollJob = null
        if (active) {
            tunAppsPollJob = uiScope.launch {
                while (isActive && currentScreen == "TunApps") {
                    delay(3000L)
                    if (currentScreen == "TunApps") {
                        refreshTunAppsSnapshotAsync(fullRebuild = false)
                    }
                }
            }
        }
    }

    private fun refreshTunAppsSnapshotAsync(fullRebuild: Boolean) {
        if (!::tunAppsContainer.isInitialized) return
        val hasPerm = com.seyyedvpn.client.core.TunProcessMonitor.hasUsageAccessPermission(this)
        tunAppsPermBanner.visibility = if (hasPerm) View.GONE else View.VISIBLE
        tunAppsApplyBanner.visibility =
            if (tunAppsPendingHotReload && latestSnapshot.state == TunnelState.CONNECTED) View.VISIBLE else View.GONE

        val liveFlag = tunAppsLiveOnly
        uiScope.launch {
            val snap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                com.seyyedvpn.client.core.TunProcessMonitor.buildAppsSnapshot(this@MainActivity, settings, liveFlag)
            }
            cachedTunAppsSnapshot = snap
            if (fullRebuild || visibleTunApps.isEmpty()) {
                applyTunAppsFilterToVisibleList()
            } else {
                val map = snap.associateBy { it.packageName }
                var structureChanged = false
                for (cur in visibleTunApps) {
                    val upd = map[cur.packageName]
                    if (upd != null) {
                        cur.usageBytes = upd.usageBytes
                        cur.isLiveActive = upd.isLiveActive
                        cur.isTunneled = upd.isTunneled
                    } else {
                        structureChanged = true
                    }
                }
                if (structureChanged) {
                    applyTunAppsFilterToVisibleList()
                } else {
                    tunAppsAdapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun applyTunAppsFilterToVisibleList() {
        val q = tunAppsSearchIn.text?.toString()?.trim()?.lowercase().orEmpty()
        val filtered = if (q.isEmpty()) {
            cachedTunAppsSnapshot
        } else {
            cachedTunAppsSnapshot.filter {
                it.displayName.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        visibleTunApps.clear()
        visibleTunApps.addAll(filtered)
        tunAppsAdapter.notifyDataSetChanged()
        tunAppsEmptyText.visibility = if (visibleTunApps.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun toggleTunAppSelection(item: com.seyyedvpn.client.core.TunAppEntry) {
        item.isTunneled = !item.isTunneled
        val customSet = com.seyyedvpn.client.core.IranAppBypassDetector.parseCsvSet(settings.customBypassPackages)
        val excludedAutoSet = com.seyyedvpn.client.core.IranAppBypassDetector.parseCsvSet(settings.excludedAutoBypassPackages)

        if (item.isTunneled) {
            // Checked = Route through TUN
            customSet.remove(item.packageName)
            if (item.isAutoIranOrBank) {
                excludedAutoSet.add(item.packageName)
            }
        } else {
            // Unchecked = Do NOT route through TUN (Direct)
            excludedAutoSet.remove(item.packageName)
            if (!item.isAutoIranOrBank || !settings.bypassIran) {
                customSet.add(item.packageName)
            }
        }

        settings.customBypassPackages = com.seyyedvpn.client.core.IranAppBypassDetector.toCsv(customSet)
        settings.excludedAutoBypassPackages = com.seyyedvpn.client.core.IranAppBypassDetector.toCsv(excludedAutoSet)
        storage.saveSettings(settings)
        tunAppsAdapter.notifyDataSetChanged()

        if (latestSnapshot.state == TunnelState.CONNECTED) {
            tunAppsPendingHotReload = true
            tunAppsApplyBanner.visibility = View.VISIBLE
        }
    }

    private fun applyTunAppsHotReloadNow() {
        if (!tunAppsPendingHotReload) return
        tunAppsPendingHotReload = false
        tunAppsApplyBanner.visibility = View.GONE
        if (latestSnapshot.state == TunnelState.CONNECTED) {
            val isFa = settings.language == "fa"
            toast(if (isFa) "در حال بروزرسانی مسیریابی برنامه‌ها در TUN..." else "Updating TUN app routing...")
            val activeId = latestSnapshot.activeServerId.ifBlank { selectedProfile?.id.orEmpty() }
            if (activeId.isNotBlank()) launchVpnService(activeId)
        }
    }

    private fun exitTunAppsAndApplyIfNeeded() {
        val shouldReload = tunAppsPendingHotReload && latestSnapshot.state == TunnelState.CONNECTED
        tunAppsPendingHotReload = false
        if (::tunAppsApplyBanner.isInitialized) {
            tunAppsApplyBanner.visibility = View.GONE
        }
        navigateToScreenAnimated("Home")
        if (shouldReload) {
            val activeId = latestSnapshot.activeServerId.ifBlank { selectedProfile?.id.orEmpty() }
            if (activeId.isNotBlank()) launchVpnService(activeId)
        }
    }

    private fun openAndroidUsageAccessSettings() {
        try {
            val directIntent = Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                data = android.net.Uri.parse("package:$packageName")
            }
            startActivity(directIntent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    // ==================== CONSOLE, SMART TV & IPHONE HOTSPOT / LAN VPN SHARE ====================

    private fun buildLanShareScreen(): LinearLayout {
        val isFa = settings.language == "fa"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top Chrome Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(8f))
        }
        header.addView(makeChip("←", bgCardElevated, borderCol, txtPrimary).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f))
            setOnClickListener { navigateToScreenAnimated("Home") }
        })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8f)
                marginEnd = dp(8f)
            }
        }
        titleCol.addView(
            makeLabel(
                if (isFa) "اشتراک‌گذاری کنسول و شبکه" else "Console & Hotspot VPN Share",
                14.4f,
                txtPrimary,
                bold = true
            ).apply { gravity = Gravity.CENTER }
        )
        titleCol.addView(
            makeLabel(
                if (isFa) "اتصال مستقیم PS5، Xbox، آیفون و تلویزیون هوشمند از طریق وای‌فای یا هات‌اسپات"
                else "Share VPN over Wi-Fi or Phone Hotspot to PS5, Xbox, iPhone & Smart TV",
                9.8f,
                txtMuted
            ).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            }
        )
        header.addView(titleCol)
        header.addView(makeChip("↻", bgCardElevated, borderCol, txtPrimary).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f))
            setOnClickListener {
                selectedLanShareIp = ""
                refreshLanShareUi()
                toast(if (isFa) "آی‌پی شبکه و هات‌اسپات بروزرسانی شد ✓" else "Wi-Fi / Hotspot IP refreshed ✓")
            }
        })
        root.addView(header)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(15f), dp(4f), dp(15f), dp(22f))
        }

        // 1. Master Toggle Card (Clean Vector Wireless Icon + Tactile Sliding Switch)
        lanShareMasterCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 16f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
            setOnClickListener { toggleLanShareMode() }
        }

        lanShareHeroIconOrb = FrameLayout(this).apply {
            background = makeRoundedBox("#1A38BDF8", "#4038BDF8", 12f)
            layoutParams = LinearLayout.LayoutParams(dp(38f), dp(38f)).apply {
                marginEnd = dp(11f)
            }
        }
        lanShareHeroIconView = com.seyyedvpn.client.ui.LanShareVectorIconView(
            this,
            "wifi",
            com.seyyedvpn.client.ThemeRemap.pc("#38BDF8")
        ).apply {
            layoutParams = FrameLayout.LayoutParams(dp(19f), dp(19f), Gravity.CENTER)
        }
        lanShareHeroIconOrb.addView(lanShareHeroIconView)
        lanShareMasterCard.addView(lanShareHeroIconOrb)

        val masterTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10f)
            }
        }
        masterTextCol.addView(
            makeLabel(
                if (isFa) "اشتراک‌گذاری اتصال در شبکه محلی"
                else "Local Network & Hotspot Gateway",
                11.8f,
                txtPrimary,
                bold = true
            )
        )
        masterTextCol.addView(
            makeLabel(
                if (isFa) "هدایت ترافیک کنسول، آیفون و تلویزیون از طریق وای‌فای یا هات‌اسپات گوشی"
                else "Route PS5, Xbox, iOS & Smart TV traffic through this phone's VPN",
                9.5f,
                txtMuted
            ).apply { setPadding(0, dp(2.5f), 0, 0) }
        )
        lanShareMasterCard.addView(masterTextCol)

        lanShareSwitchTrack = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = makeRoundedBox("#3364748B", "#5564748B", 13f)
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            layoutParams = LinearLayout.LayoutParams(dp(46f), dp(25f))
            setOnClickListener { toggleLanShareMode() }
        }
        lanShareSwitchThumb = View(this).apply {
            background = makeRoundedBox("#CBD5E1", "#00000000", 10f)
            layoutParams = FrameLayout.LayoutParams(dp(19f), dp(19f), Gravity.START or Gravity.CENTER_VERTICAL)
        }
        lanShareSwitchTrack.addView(lanShareSwitchThumb)
        lanShareMasterCard.addView(lanShareSwitchTrack)
        body.addView(lanShareMasterCard)

        // 2. QR Code (Kept on Android as requested) + Live IP & HTTP/SOCKS5 Copyable Endpoints Card
        val qrCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 16f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }

        val adaptersScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(9f)
            }
        }
        lanShareAdaptersRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        adaptersScroll.addView(lanShareAdaptersRow)
        qrCard.addView(adaptersScroll)

        fun buildVectorTabPill(
            iconKind: String,
            label: String,
            isFirstCol: Boolean,
            onClick: () -> Unit
        ): Triple<LinearLayout, TextView, com.seyyedvpn.client.ui.LanShareVectorIconView> {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = makeRoundedBox(bgInput, borderCol, 10f)
                setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (isFirstCol) marginEnd = dp(4f) else marginStart = dp(4f)
                }
                setOnClickListener { onClick() }
            }
            val ic = com.seyyedvpn.client.ui.LanShareVectorIconView(
                this,
                iconKind,
                com.seyyedvpn.client.ThemeRemap.pc(txtSecondary)
            ).apply {
                layoutParams = LinearLayout.LayoutParams(dp(14f), dp(14f)).apply {
                    marginEnd = dp(6f)
                }
            }
            val tv = makeLabel(label, 9.6f, txtSecondary, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            box.addView(ic)
            box.addView(tv)
            return Triple(box, tv, ic)
        }

        // 2-Mode QR Selector: Wi-Fi HTTP Proxy vs Direct Telegram SOCKS5
        val qrModeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        val (wifiQrBox, wifiQrTxt, wifiQrIc) = buildVectorTabPill(
            "wifi",
            if (isFa) "بارکد شبکه و کنسول" else "Network / Console QR",
            isFirstCol = true
        ) {
            lanShareTelegramQrMode = false
            if (lanShareGuideDeviceIdx == 3) lanShareGuideDeviceIdx = 1
            refreshLanShareUi()
        }
        lanQrModeWifiBox = wifiQrBox
        lanQrModeWifiTxt = wifiQrTxt
        lanQrModeWifiIcon = wifiQrIc

        val (tgQrBox, tgQrTxt, tgQrIc) = buildVectorTabPill(
            "telegram",
            if (isFa) "اتصال مستقیم تلگرام" else "Direct Telegram QR",
            isFirstCol = false
        ) {
            lanShareTelegramQrMode = true
            lanShareGuideDeviceIdx = 3
            refreshLanShareUi()
        }
        lanQrModeTelegramBox = tgQrBox
        lanQrModeTelegramTxt = tgQrTxt
        lanQrModeTelegramIcon = tgQrIc

        qrModeRow.addView(lanQrModeWifiBox)
        qrModeRow.addView(lanQrModeTelegramBox)
        qrCard.addView(qrModeRow)

        val qrMidRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        val qrBox = FrameLayout(this).apply {
            background = makeRoundedBox("#FFFFFF", "#44818CF8", 14f)
            setPadding(dp(5f), dp(5f), dp(5f), dp(5f))
            layoutParams = LinearLayout.LayoutParams(dp(114f), dp(114f)).apply {
                marginEnd = dp(10f)
            }
        }
        lanShareQrView = com.seyyedvpn.client.ui.LanShareQrView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        qrBox.addView(lanShareQrView)
        qrMidRow.addView(qrBox)

        val endpointsCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        fun makeEndpointTile(title: String, valColor: String, onCopyClick: () -> Unit): Pair<LinearLayout, TextView> {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedBox(bgInput, borderCol, 9.5f)
                setPadding(dp(8.5f), dp(5.5f), dp(8.5f), dp(5.5f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(5f)
                }
                setOnClickListener { onCopyClick() }
            }
            tile.addView(makeLabel(title, 9.0f, txtMuted, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val vTxt = makeLabel("", 10.6f, valColor, bold = true).apply {
                typeface = AppFonts.bold(this@MainActivity)
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                maxLines = 1
            }
            tile.addView(vTxt)
            val copyIc = com.seyyedvpn.client.ui.LanShareVectorIconView(
                this,
                "copy",
                com.seyyedvpn.client.ThemeRemap.pc(valColor)
            ).apply {
                layoutParams = LinearLayout.LayoutParams(dp(12.5f), dp(12.5f)).apply {
                    marginStart = dp(6f)
                }
            }
            tile.addView(copyIc)
            return tile to vTxt
        }

        fun copyClipText(label: String, value: String, toastMsg: String) {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText(label, value))
                toast(toastMsg)
            } catch (_: Exception) {
            }
        }

        val (ipTile, ipVal) = makeEndpointTile(if (isFa) "آدرس سرور (IP)" else "Server IP", "#38BDF8") {
            val ip = selectedLanShareIp.ifBlank { "192.168.43.1" }
            copyClipText("Seyyed IP", ip, if (isFa) "آدرس سرور ($ip) کپی شد" else "Copied Server IP ($ip)")
        }
        lanShareIpValueTxt = ipVal
        endpointsCol.addView(ipTile)

        val (httpTile, httpVal) = makeEndpointTile(if (isFa) "پورت HTTP" else "HTTP Port", "#34D399") {
            copyClipText("Seyyed HTTP Port", "10809", if (isFa) "پورت HTTP (10809) کپی شد" else "Copied HTTP Port (10809)")
        }
        lanShareHttpPortTxt = httpVal
        endpointsCol.addView(httpTile)

        val (socksTile, socksVal) = makeEndpointTile(if (isFa) "پورت SOCKS5" else "SOCKS5 Port", "#A78BFA") {
            copyClipText("Seyyed SOCKS5 Port", "10808", if (isFa) "پورت SOCKS5 (10808) کپی شد" else "Copied SOCKS5 Port (10808)")
        }
        lanShareSocksPortTxt = socksVal
        endpointsCol.addView(socksTile)

        lanShareCopyBtnBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = makeAccentGradient(10f)
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                val ip = selectedLanShareIp.ifBlank { "192.168.43.1" }
                if (lanShareTelegramQrMode) {
                    val tgUrl = "https://t.me/socks?server=$ip&port=10808"
                    copyClipText("Seyyed Telegram Proxy", tgUrl, if (isFa) "لینک اتصال مستقیم تلگرام کپی شد" else "Copied direct Telegram proxy link")
                } else {
                    val ep = "$ip:10809"
                    copyClipText("Seyyed LAN Proxy", ep, if (isFa) "آدرس پراکسی ($ep) کپی شد" else "Copied proxy endpoint ($ep)")
                }
            }
        }
        lanShareCopyBtnIcon = com.seyyedvpn.client.ui.LanShareVectorIconView(
            this,
            "copy",
            Color.WHITE
        ).apply {
            layoutParams = LinearLayout.LayoutParams(dp(13.5f), dp(13.5f)).apply {
                marginEnd = dp(6f)
            }
        }
        lanShareCopyBtnTxt = makeLabel(
            if (isFa) "کپی آی‌پی و پورت" else "Copy IP & Port",
            10.0f,
            "#FFFFFF",
            bold = true
        )
        lanShareCopyBtnBox.addView(lanShareCopyBtnIcon)
        lanShareCopyBtnBox.addView(lanShareCopyBtnTxt)
        endpointsCol.addView(lanShareCopyBtnBox)

        qrMidRow.addView(endpointsCol)
        qrCard.addView(qrMidRow)

        lanShareQrCaptionTxt = makeLabel(
            if (isFa) "اسکن با دوربین گوشی دیگر • برای کنسول، آیفون و تلویزیون از پورت 10809 استفاده کنید"
            else "Scan QR with another phone • Use HTTP Port 10809 for PS5, Xbox, iOS & Smart TV",
            9.0f,
            txtMuted
        ).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(0, dp(8f), 0, 0)
        }
        qrCard.addView(lanShareQrCaptionTxt)
        body.addView(qrCard)

        // 3. Clean Vector-Tab & Numbered-Step Device Setup Guide Card
        val guideCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBox(bgCard, borderCol, 16f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        guideCard.addView(
            makeLabel(
                if (isFa) "راهنمای تنظیم دستگاه مقصد" else "Target Device Configuration",
                11.4f,
                txtPrimary,
                bold = true
            ).apply { setPadding(0, 0, 0, dp(8f)) }
        )

        fun selectGuideDevice(idx: Int) {
            lanShareGuideDeviceIdx = idx
            val wantTg = (idx == 3)
            if (lanShareTelegramQrMode != wantTg) {
                lanShareTelegramQrMode = wantTg
                refreshLanShareUi()
            } else {
                updateLanShareGuideTabsUi()
            }
        }

        val tabsRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            }
        }
        val tabsRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(9f)
            }
        }

        val (cBox, cTxt, cIc) = buildVectorTabPill("console", if (isFa) "کنسول بازی" else "PS5 / Xbox", isFirstCol = true) { selectGuideDevice(0) }
        lanTabConsoleBox = cBox; lanTabConsoleTxt = cTxt; lanTabConsoleIcon = cIc

        val (pBox, pTxt, pIc) = buildVectorTabPill("phone", if (isFa) "آیفون و موبایل" else "iPhone / iOS", isFirstCol = false) { selectGuideDevice(1) }
        lanTabIphoneBox = pBox; lanTabIphoneTxt = pTxt; lanTabIphoneIcon = pIc

        val (tBox, tTxt, tIc) = buildVectorTabPill("telegram", if (isFa) "تلگرام (SOCKS5)" else "Telegram Proxy", isFirstCol = true) { selectGuideDevice(3) }
        lanTabTelegramBox = tBox; lanTabTelegramTxt = tTxt; lanTabTelegramIcon = tIc

        val (vBox, vTxt, vIc) = buildVectorTabPill("tv", if (isFa) "تلویزیون هوشمند" else "Smart TV", isFirstCol = false) { selectGuideDevice(2) }
        lanTabTvBox = vBox; lanTabTvTxt = vTxt; lanTabTvIcon = vIc

        tabsRow1.addView(lanTabConsoleBox)
        tabsRow1.addView(lanTabIphoneBox)
        tabsRow2.addView(lanTabTelegramBox)
        tabsRow2.addView(lanTabTvBox)
        guideCard.addView(tabsRow1)
        guideCard.addView(tabsRow2)

        lanShareStepsListHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        guideCard.addView(lanShareStepsListHost)
        body.addView(guideCard)

        scroll.addView(body)
        root.addView(scroll)
        return root
    }

    private fun refreshLanShareUi() {
        if (!::lanShareContainer.isInitialized) return
        val isFa = settings.language == "fa"
        val light = settings.isLightTheme

        val (bestCand, candidates) = com.seyyedvpn.client.ui.LanShareNetworkHelper.detectLanAddresses(isFa)
        if (selectedLanShareIp.isBlank() || candidates.none { it.ip == selectedLanShareIp }) {
            selectedLanShareIp = bestCand.ip
        }

        lanShareIpValueTxt.text = selectedLanShareIp
        lanShareHttpPortTxt.text = "10809"
        lanShareSocksPortTxt.text = "10808"

        // Update Tactile Sliding Switch & Hero Wireless Orb
        val thumbLp = lanShareSwitchThumb.layoutParams as FrameLayout.LayoutParams
        if (settings.lanShareEnabled) {
            lanShareSwitchTrack.background = makeRoundedBox("#10B981", "#6EE7B7", 13f)
            thumbLp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            lanShareSwitchThumb.layoutParams = thumbLp
            lanShareSwitchThumb.background = makeRoundedBox("#FFFFFF", "#00000000", 10f)
            lanShareHeroIconOrb.background = makeRoundedBox("#2010B981", "#4D10B981", 12f)
            lanShareHeroIconView.setTint(com.seyyedvpn.client.ThemeRemap.pc("#34D399"))
            lanShareMasterCard.background = makeRoundedBox(bgCard, "#4D10B981", 16f)
        } else {
            lanShareSwitchTrack.background = makeRoundedBox(if (light) "#CBD5E1" else "#3364748B", if (light) "#94A3B8" else "#5564748B", 13f)
            thumbLp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            lanShareSwitchThumb.layoutParams = thumbLp
            lanShareSwitchThumb.background = makeRoundedBox(if (light) "#FFFFFF" else "#CBD5E1", "#00000000", 10f)
            lanShareHeroIconOrb.background = makeRoundedBox("#1A38BDF8", "#4038BDF8", 12f)
            lanShareHeroIconView.setTint(com.seyyedvpn.client.ThemeRemap.pc("#38BDF8"))
            lanShareMasterCard.background = makeRoundedBox(bgCard, borderCol, 16f)
        }

        // Clean vector-dot adapter chips (zero emojis, BiDi-safe IP span)
        lanShareAdaptersRow.removeAllViews()
        for (cand in candidates) {
            val active = cand.ip == selectedLanShareIp
            val fgHex = if (active) (if (light) "#0369A1" else "#7DD3FC") else txtSecondary
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedBox(
                    if (active) "#1F38BDF8" else bgInput,
                    if (active) "#6638BDF8" else borderCol,
                    8.5f
                )
                setPadding(dp(9f), dp(4.5f), dp(9f), dp(4.5f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6f)
                }
                setOnClickListener {
                    selectedLanShareIp = cand.ip
                    refreshLanShareUi()
                }
            }
            val dotView = View(this).apply {
                background = makeRoundedBox(if (active) "#38BDF8" else "#64748B", "#00000000", 4f)
                layoutParams = LinearLayout.LayoutParams(dp(6f), dp(6f)).apply {
                    marginEnd = dp(6f)
                }
            }
            chipRow.addView(dotView)
            chipRow.addView(makeLabel(cand.label, 9.2f, fgHex, bold = active))
            chipRow.addView(makeLabel("•", 9.2f, "#64748B").apply {
                setPadding(dp(5f), 0, dp(5f), 0)
            })
            chipRow.addView(makeLabel(cand.ip, 9.2f, fgHex, bold = active).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            })
            lanShareAdaptersRow.addView(chipRow)
        }

        val secCol = com.seyyedvpn.client.ThemeRemap.pc(txtSecondary)
        if (!lanShareTelegramQrMode) {
            lanQrModeWifiBox.background = makeAccentGradient(10f)
            lanQrModeWifiTxt.setTextColor(Color.WHITE)
            lanQrModeWifiIcon.setTint(Color.WHITE)

            lanQrModeTelegramBox.background = makeRoundedBox(bgInput, borderCol, 10f)
            lanQrModeTelegramTxt.setTextColor(secCol)
            lanQrModeTelegramIcon.setTint(secCol)
        } else {
            lanQrModeWifiBox.background = makeRoundedBox(bgInput, borderCol, 10f)
            lanQrModeWifiTxt.setTextColor(secCol)
            lanQrModeWifiIcon.setTint(secCol)

            val tgCol = com.seyyedvpn.client.ThemeRemap.pc(if (light) "#0369A1" else "#7DD3FC")
            lanQrModeTelegramBox.background = makeRoundedBox("#2438BDF8", "#7738BDF8", 10f)
            lanQrModeTelegramTxt.setTextColor(tgCol)
            lanQrModeTelegramIcon.setTint(tgCol)
        }

        lanShareCopyBtnTxt.text = if (lanShareTelegramQrMode) {
            if (isFa) "کپی لینک اتصال تلگرام" else "Copy Telegram Proxy Link"
        } else {
            if (isFa) "کپی آی‌پی و پورت" else "Copy IP & Port"
        }
        lanShareQrCaptionTxt.text = if (lanShareTelegramQrMode) {
            if (isFa) "بارکد بالا پراکسی SOCKS5 تلگرام (پورت 10808) را مستقیماً با دوربین گوشی فعال می‌کند"
            else "Scan with another phone's camera to activate Telegram SOCKS5 (Port 10808) directly"
        } else {
            if (isFa) "اسکن با دوربین گوشی • برای کنسول، آیفون و تلویزیون از پورت HTTP 10809 استفاده کنید"
            else "Scan QR with phone • Use HTTP Port 10809 for PS5, Xbox, iOS & Smart TV"
        }

        val qrPayload = if (lanShareTelegramQrMode) {
            "https://t.me/socks?server=$selectedLanShareIp&port=10808"
        } else {
            "http://$selectedLanShareIp:10809"
        }
        lanShareQrView.setQrContent(qrPayload)
        updateLanShareGuideTabsUi()
    }

    private fun updateLanShareGuideTabsUi() {
        if (!::lanShareStepsListHost.isInitialized) return
        val isFa = settings.language == "fa"
        val secCol = com.seyyedvpn.client.ThemeRemap.pc(txtSecondary)

        fun styleTab(box: LinearLayout, txt: TextView, ic: com.seyyedvpn.client.ui.LanShareVectorIconView, active: Boolean) {
            if (active) {
                box.background = makeAccentGradient(10f)
                txt.setTextColor(Color.WHITE)
                ic.setTint(Color.WHITE)
            } else {
                box.background = makeRoundedBox(bgInput, borderCol, 10f)
                txt.setTextColor(secCol)
                ic.setTint(secCol)
            }
        }
        styleTab(lanTabConsoleBox, lanTabConsoleTxt, lanTabConsoleIcon, lanShareGuideDeviceIdx == 0)
        styleTab(lanTabIphoneBox, lanTabIphoneTxt, lanTabIphoneIcon, lanShareGuideDeviceIdx == 1)
        styleTab(lanTabTvBox, lanTabTvTxt, lanTabTvIcon, lanShareGuideDeviceIdx == 2)
        styleTab(lanTabTelegramBox, lanTabTelegramTxt, lanTabTelegramIcon, lanShareGuideDeviceIdx == 3)

        val ip = selectedLanShareIp.ifBlank { "192.168.43.1" }
        val steps = when (lanShareGuideDeviceIdx) {
            0 -> if (isFa) {
                listOf(
                    "کنسول PS5 یا Xbox را به همان وای‌فای خانه یا هات‌اسپات این گوشی متصل کنید و کلید بالا را روشن بگذارید.",
                    "در تنظیمات کنسول وارد Network ❯ Set Up Internet Connection شوید و روی شبکه دکمه Options (Advanced Settings) را بزنید.",
                    "گزینه Proxy Server را روی Use گذاشته، در Address آدرس \u200E$ip\u200E و در Port عدد \u200E10809\u200E را ذخیره کنید."
                )
            } else {
                listOf(
                    "Connect your PS5 or Xbox to the same Wi-Fi (or this phone's Hotspot) and enable the switch above.",
                    "Open Console Settings ❯ Network ❯ Set Up Internet Connection ❯ Advanced Settings.",
                    "Set Proxy Server to 'Use', enter Address $ip and Port 10809, then confirm."
                )
            }
            1 -> if (isFa) {
                listOf(
                    "آیفون، آیپد یا گوشی دیگر را به همان وای‌فای یا هات‌اسپات این گوشی متصل کنید.",
                    "در آیفون وارد Settings ❯ Wi-Fi شوید، روی علامت (i) کنار نام شبکه بزنید و Configure Proxy را روی Manual بگذارید.",
                    "در کادر Server آدرس \u200E$ip\u200E و در کادر Port عدد \u200E10809\u200E را بدون رمز وارد و Save کنید."
                )
            } else {
                listOf(
                    "Connect your iPhone or phone to the same Wi-Fi (or this phone's Hotspot).",
                    "Open iOS Settings ❯ Wi-Fi ❯ tap (i) next to Wi-Fi ❯ Configure Proxy ❯ Manual.",
                    "Enter Server $ip and Port 10809 (Authentication Off) and tap Save."
                )
            }
            3 -> if (isFa) {
                listOf(
                    "تلگرام از پراکسی وای‌فای سیستم‌عامل استفاده نمی‌کند و باید روی پراکسی داخلی SOCKS5 (پورت 10808) تنظیم شود.",
                    "بارکد «اتصال مستقیم تلگرام» بالا را با دوربین گوشی دیگر اسکن کنید تا پنجره Connect Proxy مستقیماً در تلگرام باز شود.",
                    "یا به صورت دستی در تلگرام: Settings ❯ Data and Storage ❯ Proxy ❯ Add Proxy ❯ SOCKS5 ➔ سرور \u200E$ip\u200E و پورت \u200E10808\u200E."
                )
            } else {
                listOf(
                    "Telegram bypasses OS Wi-Fi HTTP proxy and uses its built-in SOCKS5 proxy (Port 10808).",
                    "Scan the 'Direct Telegram QR' above with the other phone's camera to open Connect Proxy in Telegram.",
                    "Or manually in Telegram: Settings ❯ Data and Storage ❯ Proxy ❯ Add Proxy ❯ SOCKS5 ➔ Server $ip, Port 10808."
                )
            }
            else -> if (isFa) {
                listOf(
                    "تلویزیون هوشمند (Android TV، سامسونگ، ال‌جی یا Apple TV) را به همان وای‌فای یا هات‌اسپات گوشی وصل کنید.",
                    "وارد تنظیمات شبکه تلویزیون (Network ❯ Wi-Fi Settings ❯ Proxy Settings) شوید و حالت Manual را انتخاب کنید.",
                    "آدرس هاست پراکسی را \u200E$ip\u200E و پورت را \u200E10809\u200E ثبت کنید تا یوتیوب و برنامه‌ها بدون محدودیت باز شوند."
                )
            } else {
                listOf(
                    "Connect your Smart TV (Android TV, Samsung, LG, or Apple TV) to the same Wi-Fi or Hotspot.",
                    "Open TV Network Settings ❯ Wi-Fi Details ❯ Proxy Settings ❯ Manual.",
                    "Enter Proxy Hostname $ip and Port 10809 to stream YouTube & apps unfiltered."
                )
            }
        }

        lanShareStepsListHost.removeAllViews()
        for (i in steps.indices) {
            val rowCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                background = makeRoundedBox(bgInput, borderCol, 10f)
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (i < steps.size - 1) bottomMargin = dp(6f)
                }
            }
            val badgeTxt = makeLabel(
                com.seyyedvpn.client.model.UiDigitLocalizer.digits((i + 1).toString()),
                9.4f,
                if (settings.isLightTheme) "#4338CA" else "#C4B5FD",
                bold = true
            ).apply {
                gravity = Gravity.CENTER
                background = makeRoundedBox("#22818CF8", "#4D818CF8", 11f)
                layoutParams = LinearLayout.LayoutParams(dp(21f), dp(21f)).apply {
                    topMargin = dp(1f)
                    marginEnd = dp(9f)
                }
            }
            val stepBody = makeLabel(steps[i], 10.0f, txtSecondary).apply {
                setLineSpacing(dpF(3.0f), 1f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            rowCard.addView(badgeTxt)
            rowCard.addView(stepBody)
            lanShareStepsListHost.addView(rowCard)
        }
    }

    private fun toggleLanShareMode() {
        val isFa = settings.language == "fa"
        settings.lanShareEnabled = !settings.lanShareEnabled
        storage.saveSettings(settings)
        refreshLanShareUi()
        if (isDrawerOpen) populateSideDrawerContent()

        if (latestSnapshot.state == TunnelState.CONNECTED) {
            toast(
                if (isFa) {
                    if (settings.lanShareEnabled) "در حال فعال‌سازی اشتراک‌گذاری روی شبکه..." else "در حال بستن اشتراک‌گذاری شبکه..."
                } else {
                    if (settings.lanShareEnabled) "Activating LAN/Hotspot VPN sharing..." else "Closing LAN/Hotspot VPN sharing..."
                }
            )
            val activeId = latestSnapshot.activeServerId.ifBlank { selectedProfile?.id.orEmpty() }
            if (activeId.isNotBlank()) launchVpnService(activeId)
        } else {
            toast(
                if (isFa) {
                    if (settings.lanShareEnabled) "اشتراک‌گذاری شبکه روشن شد (با اتصال VPN فعال می‌شود) ✓" else "اشتراک‌گذاری شبکه خاموش شد"
                } else {
                    if (settings.lanShareEnabled) "LAN Share enabled (active once VPN connects) ✓" else "LAN Share turned off"
                }
            )
        }
    }

    // ==================== MY INTERNET CONNECTION STATUS & ROUTE RADAR ====================

    private var selectedRadarOperatorFilter: String = "ALL"
    private val collapsedMobileRadarIsps = HashSet<String>()
    private val expandedOfflineMobileRadarIsps = HashSet<String>()

    private fun formatRadarBytesLtr(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L).toDouble()
        val raw = when {
            b >= 1024.0 * 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f TB", b / (1024.0 * 1024.0 * 1024.0 * 1024.0))
            b >= 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
            b >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
            b >= 1024.0 -> String.format(Locale.US, "%.0f KB", b / 1024.0)
            else -> "0 MB"
        }
        return "\u200E$raw\u200E"
    }

    private fun findMatchingProfileForRadarLink(lk: com.seyyedvpn.client.core.RadarActiveLink): ServerProfile? {
        if (allProfiles.isEmpty()) return null
        val sk = lk.serverKey.trim()
        if (sk.isNotEmpty()) {
            allProfiles.firstOrNull { it.serverKey.trim().equals(sk, ignoreCase = true) }?.let { return it }
            val skBase = sk.substringBefore('?')
            if (skBase.isNotEmpty()) {
                allProfiles.firstOrNull {
                    it.serverKey.isNotBlank() &&
                        it.serverKey.trim().substringBefore('?').equals(skBase, ignoreCase = true)
                }?.let { return it }
            }
        }
        val cc = lk.countryCode.trim()
        val proto = lk.protocol.trim()
        if (cc.isNotEmpty() && proto.isNotEmpty()) {
            allProfiles
                .filter { it.countryCode.equals(cc, ignoreCase = true) && it.protocol.equals(proto, ignoreCase = true) }
                .minByOrNull { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
                ?.let { return it }
        }
        if (cc.isNotEmpty()) {
            return allProfiles
                .filter { it.countryCode.equals(cc, ignoreCase = true) }
                .minByOrNull { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }
        }
        return null
    }

    private fun resolveRadarMobileServerTitle(lk: com.seyyedvpn.client.core.RadarActiveLink, slotIdx: Int, isFa: Boolean): String {
        val matched = findMatchingProfileForRadarLink(lk)
        val cc = lk.countryCode.trim().uppercase(Locale.ROOT).ifBlank { "GL" }
        val countryTitle = CountryDetector.getCountryName(cc, if (isFa) "fa" else "en")
        val baseName = if (isFa) {
            lk.nameFa.trim().ifBlank { countryTitle }
        } else {
            lk.nameEn.trim().ifBlank { countryTitle }
        }
        val city = if (matched != null) {
            resolveMobileServerCityTitle(matched, countryTitle, slotIdx, isFa)
        } else {
            pickMobileCountryHubCity(cc, slotIdx, isFa)
        }
        return if (city.isNotBlank() && !baseName.contains(city, ignoreCase = true) && !baseName.equals(city, ignoreCase = true)) {
            "$baseName · $city"
        } else {
            baseName
        }
    }

    private fun connectRadarServerDirectly(lk: com.seyyedvpn.client.core.RadarActiveLink) {
        val isFa = settings.language == "fa"
        if (allProfiles.isEmpty()) {
            toast(if (isFa) "ابتدا وارد حساب شوید تا لیست سرورها بارگذاری شود" else "Sign in first to load servers")
            return
        }
        val target = findMatchingProfileForRadarLink(lk)
        if (target == null) {
            toast(if (isFa) "این سرور در لیست اشتراک فعلی شما یافت نشد" else "Server not found in your subscription")
            return
        }
        connectToForestServer(target)
    }

    private fun buildInternetStatusScreen(): LinearLayout {
        val isFa = settings.language == "fa"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(com.seyyedvpn.client.ThemeRemap.pc(bgCanvas))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(14f), dp(12f), dp(14f), dp(6f))
        }
        val backBtn = makeLabel("←", 18f, txtPrimary, bold = true).apply {
            gravity = Gravity.CENTER
            background = makeRoundedBox(bgCard, borderCol, 12f)
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(38f)).apply { marginEnd = dp(8f) }
            setOnClickListener { navigateToScreenAnimated("Home") }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(makeLabel(
            if (isFa) "رادار اپراتورها و دیتای عبوری" else "ISP Radar & Passed Traffic",
            14.5f, txtPrimary, bold = true
        ).apply { gravity = Gravity.CENTER })
        titleCol.addView(makeLabel(
            if (isFa) "بخش‌بندی هر اپراتور، سرورهای متصل و حجم عبوری" else "Segmented ISP breakdown, active servers & passed data",
            10.2f, txtMuted
        ).apply { gravity = Gravity.CENTER })

        val refBtn = makeLabel("↻", 17f, "#A5B4FC", bold = true).apply {
            gravity = Gravity.CENTER
            background = makeRoundedBox(bgCard, borderCol, 12f)
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(38f)).apply { marginStart = dp(8f) }
            setOnClickListener { refreshInternetStatusAsync(showLoading = true) }
        }
        header.addView(backBtn)
        header.addView(titleCol)
        header.addView(refBtn)
        root.addView(header)

        // Hidden legacy window buttons preserved so existing references remain safe
        internetStatusWindow15Btn = makeLabel("", 1f, txtSecondary)
        internetStatusWindow60Btn = makeLabel("", 1f, txtSecondary)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        internetStatusScrollHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(6f), dp(14f), dp(26f))
        }
        scroll.addView(internetStatusScrollHost)
        root.addView(scroll)

        return root
    }

    private fun updateInternetStatusWindowToggleUi() {
        // Window selector unified into live operator segmentation bar
    }

    private fun updateHomeRadarSummaryUi() {
        if (!::internetRadarSummaryPill.isInitialized) return
        val isFa = settings.language == "fa"
        val r = latestRouteRadar
        val uCard = r?.userIsp
        if (uCard == null) {
            internetRadarSummaryPill.visibility = if (internetProvider != null && vault.sessionToken.isNotBlank()) View.VISIBLE else View.GONE
            internetRadarSummaryPill.text = if (isFa) "📡 مشاهده وضعیت اتصال و دیتای عبوری اپراتورها ›" else "📡 View live ISP radar & passed traffic ›"
            internetRadarSummaryPill.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(txtMuted))
            return
        }
        val msg = if (isFa) r.verdictFa else r.verdictEn
        val col = when (uCard.status) {
            "stable" -> "#34D399"
            "fair" -> "#38BDF8"
            "unstable" -> "#FBBF24"
            "outage" -> "#FB7185"
            else -> txtSecondary
        }
        val onTxt = if (uCard.onlineCount > 0) {
            if (isFa) " • ${com.seyyedvpn.client.model.UiDigitLocalizer.digits(uCard.onlineCount.toString())} متصل" else " • ${uCard.onlineCount} online"
        } else ""
        internetRadarSummaryPill.visibility = View.VISIBLE
        internetRadarSummaryPill.text = "📡 $msg$onTxt ›"
        internetRadarSummaryPill.setTextColor(com.seyyedvpn.client.ThemeRemap.pc(col))
    }

    private fun refreshInternetStatusAsync(showLoading: Boolean) {
        if (vault.sessionToken.isBlank()) return
        val isFa = settings.language == "fa"
        if (showLoading && ::internetStatusScrollHost.isInitialized && latestRouteRadar == null) {
            internetStatusScrollHost.removeAllViews()
            internetStatusScrollHost.addView(makeLabel(
                if (isFa) "⏳ در حال دریافت بخش‌بندی زنده اپراتورها و دیتای عبوری..." else "⏳ Loading segmented ISP radar & passed traffic...",
                12f, txtSecondary, bold = true
            ).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(28f), 0, dp(28f))
            })
        }
        internetRadarFetchJob?.cancel()
        internetRadarFetchJob = uiScope.launch {
            try {
                val ispId = internetProvider?.id ?: ""
                val resp = BackendApi.fetchRouteRadar(vault.sessionToken, settings.deviceId, ispId, internetStatusWindow)
                if (resp != null) {
                    latestRouteRadar = resp
                    updateHomeRadarSummaryUi()
                    if (currentScreen == "InternetStatus") {
                        renderInternetStatusContent(resp)
                    }
                } else if (showLoading && ::internetStatusScrollHost.isInitialized && currentScreen == "InternetStatus" && latestRouteRadar == null) {
                    internetStatusScrollHost.removeAllViews()
                    internetStatusScrollHost.addView(makeLabel(
                        if (isFa) "خطا در دریافت اطلاعات رادار؛ دکمه بروزرسانی (↻) را بزنید" else "Could not load radar; tap refresh (↻)",
                        12f, "#FB7185", bold = true
                    ).apply { gravity = Gravity.CENTER; setPadding(0, dp(22f), 0, dp(22f)) })
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun renderInternetStatusContent(data: com.seyyedvpn.client.core.RouteRadarResponse) {
        if (!::internetStatusScrollHost.isInitialized) return
        val isFa = settings.language == "fa"
        val isLight = settings.isLightTheme
        val dir = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        val host = internetStatusScrollHost
        host.removeAllViews()
        host.layoutDirection = dir

        fun loadIspAssetBitmap(ispId: String): android.graphics.Bitmap? = try {
            if (ispId.isBlank()) null
            else assets.open("internet_providers/$ispId.png").use(BitmapFactory::decodeStream)
        } catch (_: Exception) {
            null
        }

        val accentBg = if (isLight) "#EEF2FF" else "#1E818CF8"
        val accentBd = if (isLight) "#A5B4FC" else "#55818CF8"
        val accentFg = if (isLight) "#4338CA" else "#A5B4FC"
        val emPillBg = if (isLight) "#DCFCE7" else "#1F10B981"
        val emPillBd = if (isLight) "#86EFAC" else "#4D10B981"
        val emPillFg = if (isLight) "#047857" else "#34D399"
        val rowSurface = if (isLight) "#F8FAFC" else bgInput
        val rowSelSurface = if (isLight) "#F1F5F9" else "#1A818CF8"

        val allIsps = ArrayList<com.seyyedvpn.client.core.RadarIspCard>()
        data.userIsp?.let { allIsps.add(it) }
        for (o in data.otherIsps) {
            if (allIsps.none { it.ispId.equals(o.ispId, ignoreCase = true) }) {
                allIsps.add(o)
            }
        }

        val myIspId = data.userIsp?.ispId?.ifBlank { null } ?: internetProvider?.id.orEmpty()
        val myIspName = data.userIsp?.let { if (isFa) it.nameFa else it.nameEn }
            ?: internetProvider?.name(settings.language)
            ?: (if (isFa) "تشخیص خودکار" else "Auto-Detect")

        val grandPassed = if (data.totalPassedBytes > 0L) data.totalPassedBytes else allIsps.sumOf { it.totalPassedBytes }
        val activeIspCnt = if (data.activeIspsCount > 0) data.activeIspsCount else allIsps.count { it.onlineCount > 0 }

        // =====================================================================
        // 1. RESPONSIVE 2x2 MOBILE SUMMARY KPI GRID
        // =====================================================================
        fun makeKpiTile(title: String, mainVal: String, subVal: String, highlighted: Boolean, logoId: String = ""): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = dir
                background = makeRoundedBox(
                    if (highlighted) rowSelSurface else bgCard,
                    if (highlighted) accentBd else borderCol,
                    14f
                )
                setPadding(dp(11f), dp(10f), dp(11f), dp(10f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

                addView(makeLabel(title, 10.2f, txtMuted, bold = true).apply {
                    setPadding(0, 0, 0, dp(3f))
                })

                val valRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = dir
                }
                val bmp = if (logoId.isNotBlank()) {
                    if (logoId == providerLogoId && providerLogo != null) providerLogo!!.bitmap else loadIspAssetBitmap(logoId)
                } else null
                if (bmp != null) {
                    valRow.addView(ImageView(this@MainActivity).apply {
                        setImageBitmap(bmp)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        background = makeRoundedBox("#F8FAFC", "#22000000", 5f)
                        setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
                        layoutParams = LinearLayout.LayoutParams(dp(26f), dp(17f)).apply { marginEnd = dp(6f) }
                    })
                }
                valRow.addView(makeLabel(mainVal, 13.2f, if (highlighted) accentFg else txtPrimary, bold = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(valRow)

                addView(makeLabel(subVal, 9.8f, txtSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(3f), 0, 0)
                })
            }
        }

        val myOnline = data.userIsp?.onlineCount ?: 0
        val myPassed = data.userIsp?.totalPassedBytes ?: 0L
        val kpiRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = dir
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        val t0 = makeKpiTile(
            if (isFa) "اینترنت فعلی شما" else "Your ISP",
            myIspName,
            if (isFa) "${com.seyyedvpn.client.model.UiDigitLocalizer.digits(myOnline.toString())} متصل · ${formatRadarBytesLtr(myPassed)}"
            else "$myOnline online · ${formatRadarBytesLtr(myPassed)}",
            highlighted = true,
            logoId = myIspId
        ).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8f) }
        val t1 = makeKpiTile(
            if (isFa) "کل کاربران متصل" else "Total Connected",
            if (isFa) "${com.seyyedvpn.client.model.UiDigitLocalizer.digits(data.totalOnline.toString())} نفر متصل" else "${data.totalOnline} Connected",
            if (isFa) "در ${com.seyyedvpn.client.model.UiDigitLocalizer.digits(activeIspCnt.toString())} اپراتور فعال" else "Across $activeIspCnt active ISPs",
            highlighted = false
        )
        kpiRow1.addView(t0)
        kpiRow1.addView(t1)
        host.addView(kpiRow1)

        val kpiRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = dir
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        val t2 = makeKpiTile(
            if (isFa) "کل دیتای عبوری" else "Total Passed Data",
            formatRadarBytesLtr(grandPassed),
            if (isFa) "مجموع ترافیک عبوری سرورها" else "Cumulative server traffic",
            highlighted = false
        ).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8f) }

        val topIspName = if (data.topIspFa.isNotBlank()) (if (isFa) data.topIspFa else data.topIspEn) else "—"
        val topSub = if (data.topIspOnline > 0) {
            if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits("${data.topIspOnline} متصل (${data.topIspSharePct.toInt()}٪ سهم)")
            else "${data.topIspOnline} online (${data.topIspSharePct.toInt()}%)"
        } else (if (isFa) "در انتظار اتصال" else "Waiting")
        val t3 = makeKpiTile(
            if (isFa) "اپراتور پیشتاز" else "Top Active ISP",
            topIspName,
            topSub,
            highlighted = false,
            logoId = data.topIspId
        )
        kpiRow2.addView(t2)
        kpiRow2.addView(t3)
        host.addView(kpiRow2)

        // =====================================================================
        // 2. HORIZONTAL OPERATOR SEGMENTATION FILTER BAR
        // =====================================================================
        val visibleChipOps = allIsps.filter {
            it.ispId.equals(myIspId, ignoreCase = true) || it.onlineCount > 0 || it.totalPassedBytes > 0L
        }
        if (selectedRadarOperatorFilter !in setOf("ALL", "MOBILE", "BROADBAND") &&
            visibleChipOps.none { it.ispId.equals(selectedRadarOperatorFilter, ignoreCase = true) }
        ) {
            selectedRadarOperatorFilter = "ALL"
        }

        val chipScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = dir
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = dir
        }

        fun addFilterChip(key: String, label: String, count: Int) {
            val active = selectedRadarOperatorFilter.equals(key, ignoreCase = true)
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
                background = makeRoundedBox(
                    if (active) accentBg else bgCard,
                    if (active) accentBd else borderCol,
                    10f
                )
                setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6f)
                }
                setOnClickListener {
                    selectedRadarOperatorFilter = key
                    renderInternetStatusContent(data)
                }
            }
            chip.addView(makeLabel(label, 11.2f, if (active) accentFg else txtSecondary, bold = active))
            val cntText = if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits(count.toString()) else count.toString()
            chip.addView(makeLabel(cntText, 9.8f, if (active) accentFg else txtMuted, bold = true).apply {
                background = makeRoundedBox(if (active) accentBd else rowSurface, borderCol, 99f)
                setPadding(dp(6f), dp(1f), dp(6f), dp(1f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(6f)
                }
            })
            chipRow.addView(chip)
        }

        val mobileSum = allIsps.filter { it.category == "mobile" }.sumOf { it.onlineCount }
        val fixedSum = allIsps.filter { it.category != "mobile" }.sumOf { it.onlineCount }
        addFilterChip("ALL", if (isFa) "همه بخش‌ها" else "All Operators", data.totalOnline)
        addFilterChip("MOBILE", if (isFa) "اپراتورهای موبایل" else "Mobile", mobileSum)
        addFilterChip("BROADBAND", if (isFa) "اینترنت ثابت" else "Broadband", fixedSum)
        for (op in visibleChipOps) {
            val isMine = op.ispId.equals(myIspId, ignoreCase = true)
            val title = (if (isMine) "★ " else "") + (if (isFa) op.nameFa else op.nameEn)
            addFilterChip(op.ispId, title, op.onlineCount)
        }
        chipScroll.addView(chipRow)
        host.addView(chipScroll)

        // =====================================================================
        // 3. DEDICATED OPERATOR SECTION CARDS (بخش‌بندی کامل هر اپراتور)
        // =====================================================================
        fun addGroupHeading(titleFa: String, titleEn: String, groupOnline: Int, groupPassed: Long) {
            val hdr = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
                setPadding(dp(3f), dp(4f), dp(3f), dp(7f))
            }
            hdr.addView(makeLabel(if (isFa) titleFa else titleEn, 12.6f, txtPrimary, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val sub = if (isFa) {
                "${com.seyyedvpn.client.model.UiDigitLocalizer.digits(groupOnline.toString())} متصل · ${formatRadarBytesLtr(groupPassed)}"
            } else {
                "$groupOnline online · ${formatRadarBytesLtr(groupPassed)}"
            }
            hdr.addView(makeLabel(sub, 10.4f, txtMuted, bold = true))
            host.addView(hdr)
        }

        fun buildOperatorSectionCard(isp: com.seyyedvpn.client.core.RadarIspCard, isUserCurrent: Boolean): LinearLayout {
            val connectedLinks = isp.activeLinks
                .filter { it.onlineCount > 0 }
                .sortedWith(compareByDescending<com.seyyedvpn.client.core.RadarActiveLink> { it.onlineCount }.thenByDescending { it.passedBytes })
            val offlineLinks = isp.activeLinks
                .filter { it.onlineCount <= 0 && it.passedBytes > 0L }
                .sortedByDescending { it.passedBytes }
                .take(5)

            val isCollapsed = collapsedMobileRadarIsps.contains(isp.ispId.lowercase(Locale.ROOT))
            val sharePct = if (isp.sharePct > 0.0) isp.sharePct
            else if (data.totalOnline > 0 && isp.onlineCount > 0) (isp.onlineCount * 100.0) / data.totalOnline
            else 0.0

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = dir
                background = makeRoundedBox(
                    bgCard,
                    if (isUserCurrent) accentBd else borderCol,
                    16f
                )
                setPadding(dp(13f), dp(12f), dp(13f), dp(12f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(11f)
                }
            }

            // Section Header Top Line
            val hdrTop = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
                setOnClickListener {
                    val key = isp.ispId.lowercase(Locale.ROOT)
                    if (!collapsedMobileRadarIsps.remove(key)) collapsedMobileRadarIsps.add(key)
                    renderInternetStatusContent(data)
                }
            }
            val bmp = if (isp.ispId == providerLogoId && providerLogo != null) providerLogo!!.bitmap else loadIspAssetBitmap(isp.ispId)
            if (bmp != null) {
                hdrTop.addView(ImageView(this).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    background = makeRoundedBox("#F8FAFC", "#24000000", 7f)
                    setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
                    layoutParams = LinearLayout.LayoutParams(dp(42f), dp(26f)).apply { marginEnd = dp(10f) }
                })
            }

            val titleCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val secName = if (isFa) "بخش ${isp.nameFa}" else isp.nameEn
            val mineSuffix = if (isUserCurrent) (if (isFa) " (اینترنت شما)" else " (Your ISP)") else ""
            titleCol.addView(makeLabel(secName + mineSuffix, 13.4f, txtPrimary, bold = true))

            val catStr = if (isp.category == "mobile") (if (isFa) "اپراتور موبایل" else "Mobile") else (if (isFa) "اینترنت ثابت" else "Broadband")
            val subInfo = if (isFa) {
                com.seyyedvpn.client.model.UiDigitLocalizer.digits("$catStr · ${connectedLinks.size} سرور فعال · سهم ${String.format(Locale.US, "%.0f", sharePct)}٪")
            } else {
                "$catStr · ${connectedLinks.size} active servers · ${sharePct.toInt()}% share"
            }
            titleCol.addView(makeLabel(subInfo, 10.2f, txtMuted).apply { setPadding(0, dp(2f), 0, 0) })
            hdrTop.addView(titleCol)

            val onlineTxt = if (isFa) {
                "● ${com.seyyedvpn.client.model.UiDigitLocalizer.digits(isp.onlineCount.toString())} متصل"
            } else {
                "● ${isp.onlineCount} online"
            }
            hdrTop.addView(makeLabel(onlineTxt, 10.6f, if (isp.onlineCount > 0) emPillFg else txtMuted, bold = true).apply {
                background = makeRoundedBox(
                    if (isp.onlineCount > 0) emPillBg else rowSurface,
                    if (isp.onlineCount > 0) emPillBd else borderCol,
                    9f
                )
                setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(6f)
                }
            })
            hdrTop.addView(makeLabel(if (isCollapsed) "◂" else "▾", 13f, txtMuted, bold = true).apply {
                setPadding(dp(6f), 0, dp(2f), 0)
            })
            card.addView(hdrTop)

            // Operator Total Passed Traffic Strip
            val trafficStrip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = dir
                background = makeRoundedBox(rowSurface, borderCol, 10f)
                setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8f)
                    bottomMargin = if (isCollapsed) 0 else dp(10f)
                }
            }
            trafficStrip.addView(makeLabel(
                if (isFa) "⇅ دیتای عبوری این اپراتور:" else "⇅ Operator Passed Data:",
                10.5f, txtSecondary, bold = true
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val dlUlDetail = if (isp.totalDownBytes > 0L || isp.totalUpBytes > 0L) {
                "\u200E${formatRadarBytesLtr(isp.totalPassedBytes)}  (↓ ${formatRadarBytesLtr(isp.totalDownBytes)} · ↑ ${formatRadarBytesLtr(isp.totalUpBytes)})\u200E"
            } else {
                formatRadarBytesLtr(isp.totalPassedBytes)
            }
            trafficStrip.addView(makeLabel(dlUlDetail, 10.6f, txtPrimary, bold = true).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            })
            card.addView(trafficStrip)

            if (isCollapsed) return card

            fun buildServerRow(lk: com.seyyedvpn.client.core.RadarActiveLink, idx: Int, maxOnline: Int, isLive: Boolean): LinearLayout {
                val isFirst = isLive && idx == 0
                val matched = findMatchingProfileForRadarLink(lk)
                val isAlreadyConn = matched != null && latestSnapshot.state == TunnelState.CONNECTED && latestSnapshot.activeServerId == matched.id

                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = dir
                    alpha = if (isLive) 1.0f else 0.80f
                    background = makeRoundedBox(
                        if (isFirst) rowSelSurface else rowSurface,
                        if (isFirst) accentBd else borderCol,
                        12f
                    )
                    setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(7f)
                    }
                    setOnClickListener { connectRadarServerDirectly(lk) }
                }

                // Line 1: Rank + Flag + Server & City Name + Online Count Pill + Connect Button
                val line1 = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = dir
                }
                line1.addView(makeLabel(
                    if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits("#${idx + 1}") else "#${idx + 1}",
                    10.5f, if (isFirst) accentFg else txtMuted, bold = true
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(7f)
                    }
                })
                line1.addView(CountryFlagView(this).apply {
                    countryCode = lk.countryCode.ifBlank { "GL" }
                    layoutParams = LinearLayout.LayoutParams(dp(28f), dp(19f)).apply { marginEnd = dp(9f) }
                })
                val srvTitle = resolveRadarMobileServerTitle(lk, idx, isFa)
                line1.addView(makeLabel(srvTitle, 12.5f, txtPrimary, bold = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) }
                })

                val cntLabel = if (isLive) {
                    if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits("${lk.onlineCount} متصل") else "${lk.onlineCount} online"
                } else {
                    if (isFa) "ترافیک قبلی" else "Past"
                }
                line1.addView(makeLabel(cntLabel, 10.2f, if (isLive) emPillFg else txtMuted, bold = true).apply {
                    background = makeRoundedBox(
                        if (isLive) emPillBg else bgCard,
                        if (isLive) emPillBd else borderCol,
                        8f
                    )
                    setPadding(dp(7f), dp(3f), dp(7f), dp(3f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(6f)
                    }
                })

                val btnText = if (isAlreadyConn) (if (isFa) "متصل ✓" else "Connected") else (if (isFa) "اتصال" else "Connect")
                val connBtn = makeLabel(btnText, 10.6f, if (isFirst || isAlreadyConn) "#FFFFFF" else accentFg, bold = true).apply {
                    background = if (isFirst || isAlreadyConn) makeAccentGradient(8f) else makeRoundedBox(accentBg, accentBd, 8f)
                    setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                    setOnClickListener { connectRadarServerDirectly(lk) }
                }
                line1.addView(connBtn)
                box.addView(line1)

                // Line 2: Protocol + Multiplier on start side | Ping + Passed Data on end side
                val line2 = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = dir
                    setPadding(0, dp(6f), 0, 0)
                }
                val protoStr = lk.protocol.ifBlank { "VLESS" }.uppercase(Locale.ROOT)
                line2.addView(makeLabel("\u200E$protoStr\u200E", 10.2f, txtMuted, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(8f)
                    }
                })

                if (lk.trafficMultiplier > 0.01) {
                    val (mFg, mBg, mBd) = resolveProgressiveMultiplierColors(lk.trafficMultiplier, isLight)
                    val mTxt = if (isFa) {
                        com.seyyedvpn.client.model.UiDigitLocalizer.digits(String.format(Locale.US, "ضریب %.1f×", lk.trafficMultiplier))
                    } else {
                        String.format(Locale.US, "%.1f×", lk.trafficMultiplier)
                    }
                    line2.addView(makeLabel(mTxt, 9.8f, mFg, bold = true).apply {
                        background = makeRoundedBox(mBg, mBd, 6f)
                        setPadding(dp(6f), dp(1.5f), dp(6f), dp(1.5f))
                    })
                }

                line2.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })

                if (lk.avgMs > 0) {
                    val pingCol = if (lk.avgMs <= 185) emPillFg else "#F59E0B"
                    line2.addView(makeLabel("\u200E${lk.avgMs} ms\u200E", 10.4f, pingCol, bold = true).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = dp(9f)
                        }
                    })
                }

                val effPassed = if (lk.passedBytes > 0L) lk.passedBytes else lk.serverTotalBytes
                val passedTxt = if (lk.downBytes > 0L || lk.upBytes > 0L) {
                    "\u200E⇅ ${formatRadarBytesLtr(effPassed)}  (↓${formatRadarBytesLtr(lk.downBytes)})\u200E"
                } else {
                    "\u200E⇅ ${formatRadarBytesLtr(effPassed)}\u200E"
                }
                line2.addView(makeLabel(passedTxt, 10.4f, txtSecondary, bold = true).apply {
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                })
                box.addView(line2)

                if (isLive && maxOnline > 0) {
                    val ratio = ((lk.onlineCount.toFloat() / maxOnline.toFloat()) * 100f).coerceIn(8f, 100f)
                    val track = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutDirection = View.LAYOUT_DIRECTION_LTR
                        background = makeRoundedBox(if (isLight) "#E2E8F0" else "#1EFFFFFF", "#00000000", 2f)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3.5f)).apply {
                            topMargin = dp(7f)
                        }
                    }
                    track.addView(View(this).apply {
                        background = if (isFirst) makeAccentGradient(2f) else makeRoundedBox(emPillFg, emPillFg, 2f)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, ratio)
                    })
                    track.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (100f - ratio).coerceAtLeast(0.1f))
                    })
                    box.addView(track)
                }

                return box
            }

            if (connectedLinks.isEmpty()) {
                card.addView(makeLabel(
                    if (isFa) "در این لحظه کاربر متصلی روی این اپراتور فعال نیست." else "No active tunnel connections on this ISP right now.",
                    11f, txtMuted
                ).apply { setPadding(dp(2f), dp(2f), dp(2f), dp(4f)) })
            } else {
                val maxOn = connectedLinks.maxOf { it.onlineCount }.coerceAtLeast(1)
                for ((idx, lk) in connectedLinks.withIndex()) {
                    card.addView(buildServerRow(lk, idx, maxOn, isLive = true))
                }
            }

            if (offlineLinks.isNotEmpty()) {
                val offKey = isp.ispId.lowercase(Locale.ROOT)
                val showOff = expandedOfflineMobileRadarIsps.contains(offKey) || connectedLinks.isEmpty()
                if (connectedLinks.isNotEmpty()) {
                    val toggleLbl = if (showOff) {
                        if (isFa) "▴ بستن سرورهای دارای ترافیک قبلی" else "▴ Hide past-traffic servers"
                    } else {
                        if (isFa) com.seyyedvpn.client.model.UiDigitLocalizer.digits("▾ نمایش ${offlineLinks.size} سرور دیگر دارای دیتای عبوری")
                        else "▾ Show ${offlineLinks.size} other servers with passed traffic"
                    }
                    card.addView(makeLabel(toggleLbl, 10.6f, accentFg, bold = true).apply {
                        setPadding(dp(4f), dp(4f), dp(4f), dp(2f))
                        setOnClickListener {
                            if (!expandedOfflineMobileRadarIsps.remove(offKey)) expandedOfflineMobileRadarIsps.add(offKey)
                            renderInternetStatusContent(data)
                        }
                    })
                }
                if (showOff) {
                    for ((j, lk) in offlineLinks.withIndex()) {
                        card.addView(buildServerRow(lk, connectedLinks.size + j, 1, isLive = false))
                    }
                }
            }

            return card
        }

        fun matchesFilter(op: com.seyyedvpn.client.core.RadarIspCard): Boolean {
            return when (selectedRadarOperatorFilter) {
                "ALL" -> op.ispId.equals(myIspId, ignoreCase = true) || op.onlineCount > 0 || op.totalPassedBytes > 0L
                "MOBILE" -> op.category == "mobile" && (op.onlineCount > 0 || op.totalPassedBytes > 0L || op.ispId.equals(myIspId, ignoreCase = true))
                "BROADBAND" -> op.category != "mobile" && (op.onlineCount > 0 || op.totalPassedBytes > 0L || op.ispId.equals(myIspId, ignoreCase = true))
                else -> op.ispId.equals(selectedRadarOperatorFilter, ignoreCase = true)
            }
        }

        val filtered = allIsps.filter(::matchesFilter)
        if (selectedRadarOperatorFilter == "ALL") {
            val myOp = filtered.firstOrNull { it.ispId.equals(myIspId, ignoreCase = true) }
            if (myOp != null) {
                addGroupHeading("اپراتور اینترنت شما", "Your Current Internet Provider", myOp.onlineCount, myOp.totalPassedBytes)
                host.addView(buildOperatorSectionCard(myOp, isUserCurrent = true))
            }

            val mobileOps = filtered
                .filter { !it.ispId.equals(myIspId, ignoreCase = true) && it.category == "mobile" }
                .sortedWith(compareByDescending<com.seyyedvpn.client.core.RadarIspCard> { it.onlineCount }.thenByDescending { it.totalPassedBytes })
            if (mobileOps.isNotEmpty()) {
                addGroupHeading(
                    "بخش اپراتورهای موبایل",
                    "Mobile Carriers Breakdown",
                    mobileOps.sumOf { it.onlineCount },
                    mobileOps.sumOf { it.totalPassedBytes }
                )
                for (mop in mobileOps) {
                    host.addView(buildOperatorSectionCard(mop, isUserCurrent = false))
                }
            }

            val fixedOps = filtered
                .filter { !it.ispId.equals(myIspId, ignoreCase = true) && it.category != "mobile" }
                .sortedWith(compareByDescending<com.seyyedvpn.client.core.RadarIspCard> { it.onlineCount }.thenByDescending { it.totalPassedBytes })
            if (fixedOps.isNotEmpty()) {
                addGroupHeading(
                    "بخش اینترنت ثابت و خانگی",
                    "Home & Broadband Breakdown",
                    fixedOps.sumOf { it.onlineCount },
                    fixedOps.sumOf { it.totalPassedBytes }
                )
                for (fop in fixedOps) {
                    host.addView(buildOperatorSectionCard(fop, isUserCurrent = false))
                }
            }
        } else {
            val ordered = filtered.sortedWith(
                compareByDescending<com.seyyedvpn.client.core.RadarIspCard> { it.ispId.equals(myIspId, ignoreCase = true) }
                    .thenByDescending { it.onlineCount }
                    .thenByDescending { it.totalPassedBytes }
            )
            for (op in ordered) {
                host.addView(buildOperatorSectionCard(op, isUserCurrent = op.ispId.equals(myIspId, ignoreCase = true)))
            }
        }

        host.addView(makeLabel(
            if (isFa) "حریم خصوصی: آمار اپراتورها، سرورهای متصل و دیتای عبوری به‌صورت کاملاً ناشناس و تجمیعی محاسبه می‌شود."
            else "Privacy: ISP connection counts and passed tunnel traffic are aggregated anonymously.",
            10f, txtMuted
        ).apply { setPadding(dp(4f), dp(6f), dp(4f), dp(4f)) })
    }

    private fun tryRouteOrLinkWithSubscription(routeKey: String, targetServerKey: String?) {
        if (radarActionBusy) return
        val isFa = settings.language == "fa"
        if (allProfiles.isEmpty()) {
            toast(if (isFa) "ابتدا اشتراک یا سروری در برنامه اضافه کنید" else "No servers in your subscription")
            return
        }

        val ispName = internetProvider?.name(settings.language) ?: (if (isFa) "اینترنت فعلی" else "this network")
        if (routeKey == "ipv6_direct" && !com.seyyedvpn.client.core.Ipv6ApnPreflight.isDeviceIpv6Ready(internetProviderLookup.connectivity)) {
            @Suppress("DEPRECATION")
            AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(if (isFa) "نیاز به فعال‌سازی IPv6 در گوشی" else "IPv6 Not Active on Device")
                .setMessage(
                    if (isFa) "این مسیر روی «$ispName» جواب داده، ولی دیتای این گوشی هنوز IPv6 ندارد.\nمی‌توانید از تنظیمات APN سیم‌کارت، پروتکل APN را روی IPv4/IPv6 قرار دهید."
                    else "This route works on $ispName, but this device currently has no IPv6 route."
                )
                .setNegativeButton(if (isFa) "بستن" else "Close", null)
                .setPositiveButton(if (isFa) "باز کردن APN" else "Open APN") { _, _ ->
                    val fallbackSrv = allProfiles.firstOrNull()?.id.orEmpty()
                    openApnSettings(fallbackSrv, phoneSettingsOnly = false)
                }
                .show()
            return
        }

        radarActionBusy = true
        toast(if (isFa) "⏳ در حال بررسی سرور سازگار و تست عبور ترافیک..." else "⏳ Checking compatible server & real tunnel traffic...")
        uiScope.launch {
            try {
                ensureFreshParsedProfiles()
                val candidates: List<ServerProfile> = if (!targetServerKey.isNullOrBlank()) {
                    allProfiles.filter { it.serverKey == targetServerKey }
                } else {
                    when (routeKey) {
                        "ipv6_direct" -> allProfiles.filter { p ->
                            val (_, has6) = com.seyyedvpn.client.core.Ipv6ApnPreflight.checkHostIpSupport(internetProviderLookup.connectivity, p.address)
                            has6
                        }
                        "ipv4_direct" -> allProfiles.filter { p ->
                            val (has4, _) = com.seyyedvpn.client.core.Ipv6ApnPreflight.checkHostIpSupport(internetProviderLookup.connectivity, p.address)
                            has4
                        }
                        else -> allProfiles
                    }
                }

                val chosen = candidates.sortedBy { if (it.latencyMs > 0) it.latencyMs else Int.MAX_VALUE }.firstOrNull()
                if (chosen == null) {
                    @Suppress("DEPRECATION")
                    AlertDialog.Builder(this@MainActivity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle(if (isFa) "عدم وجود سرور سازگار" else "No Compatible Server")
                        .setMessage(
                            if (isFa) "در اشتراک فعلی شما سروری که با این مسیر/لینک سازگار باشد پیدا نشد."
                            else "Your current subscription has no server compatible with this route/link."
                        )
                        .setPositiveButton(if (isFa) "متوجه شدم" else "OK", null)
                        .show()
                    return@launch
                }

                val prevServerId = settings.selectedServerId
                val prevWarpMode = settings.warpMode
                val prevSmartAuto = settings.smartAutoBest

                selectedProfile = chosen
                settings.selectedServerId = chosen.id
                settings.smartAutoBest = false
                settings.warpMode = if (routeKey == "warp_chain") 1 else 0
                storage.saveSettings(settings)
                updateActiveHeroCard()
                updateWarpModeUi()
        updateAntiDpiModeUi()

                requestAndStartVpn(chosen)

                // Wait up to 9s for connected state, then verify real HTTP 204 inside the tunnel
                var connected = false
                val deadline = android.os.SystemClock.elapsedRealtime() + 9500L
                while (android.os.SystemClock.elapsedRealtime() < deadline) {
                    delay(350L)
                    val st = com.seyyedvpn.client.service.VpnStateBus.snapshot.value
                    if (st.state == TunnelState.CONNECTED && st.activeServerId == chosen.id) {
                        connected = true
                        break
                    }
                    if (st.state == TunnelState.ERROR) break
                }

                val verifyMs = if (connected) NetworkTester.measureWarmTunnelHttp204(10809, 5000) else 0
                val ispId = internetProvider?.id.orEmpty()
                if (settings.radarOptIn && ispId.isNotBlank() && vault.sessionToken.isNotBlank()) {
                    BackendApi.reportRouteRadar(
                        vault.sessionToken,
                        settings.deviceId,
                        ispId,
                        routeKey,
                        isOk = verifyMs > 0,
                        latencyMs = verifyMs.coerceAtLeast(0),
                        serverKey = chosen.serverKey
                    )
                }
                refreshInternetStatusAsync(showLoading = false)

                fun revertToPrevious() {
                    settings.selectedServerId = prevServerId
                    settings.warpMode = prevWarpMode
                    settings.smartAutoBest = prevSmartAuto
                    storage.saveSettings(settings)
                    selectedProfile = allProfiles.firstOrNull { it.id == prevServerId } ?: allProfiles.firstOrNull()
                    updateActiveHeroCard()
                    updateWarpModeUi()
        updateAntiDpiModeUi()
                    startService(Intent(this@MainActivity, SeyyedVpnService::class.java).apply {
                        action = SeyyedVpnService.ACTION_DISCONNECT
                    })
                }

                if (verifyMs > 0) {
                    @Suppress("DEPRECATION")
                    AlertDialog.Builder(this@MainActivity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle(if (isFa) "✅ مسیر با موفقیت جواب داد!" else "✅ Route Working!")
                        .setMessage(
                            if (isFa) "سرور «${chosen.name}» وصل شد و ترافیک واقعی با تاخیر ${com.seyyedvpn.client.model.UiDigitLocalizer.digits(verifyMs.toString())} ms عبور کرد.\nهمین تنظیم را نگه دارم؟"
                            else "Connected to ${chosen.name} and verified real tunnel traffic (${verifyMs} ms). Keep this configuration?"
                        )
                        .setNegativeButton(if (isFa) "برگرد به قبلی" else "Revert") { _, _ -> revertToPrevious() }
                        .setPositiveButton(if (isFa) "نگه‌دار ✓" else "Keep ✓", null)
                        .show()
                } else {
                    @Suppress("DEPRECATION")
                    AlertDialog.Builder(this@MainActivity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle(if (isFa) "✕ ترافیک از این مسیر عبور نکرد" else "✕ Route Test Failed")
                        .setMessage(
                            if (isFa) "سرور «${chosen.name}» نتوانست ترافیک واقعی عبور دهد و نتیجه در رادار ثبت شد."
                            else "Failed to pass real traffic through ${chosen.name}."
                        )
                        .setNegativeButton(if (isFa) "برگرد به قبلی" else "Revert") { _, _ -> revertToPrevious() }
                        .setPositiveButton(if (isFa) "بستن" else "Close", null)
                        .show()
                }
            } catch (e: Exception) {
                toast(e.message ?: "Error")
            } finally {
                radarActionBusy = false
            }
        }
    }
}
