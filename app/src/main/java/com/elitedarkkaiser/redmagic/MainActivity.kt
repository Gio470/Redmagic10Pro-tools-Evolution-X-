package com.elitedarkkaiser.redmagic

import androidx.activity.ComponentActivity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.color.MaterialColors
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.foundation.background
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.elitedarkkaiser.redmagic.state.LedState
import com.elitedarkkaiser.redmagic.ui.M3
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassBarScaffold
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassBottomBarColors
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassBottomBarTab

class MainActivity : ComponentActivity(), NotificationAccess.Host, CallLightingPermission.Host,
    com.elitedarkkaiser.redmagic.ui.BackupUi.Host {

    private var useFahrenheit = true
    private var fanPowerEnabled = false
    private var statusRefreshIntervalMs = RefreshIntervals.DEFAULT_STATUS_MS

    private lateinit var curveStatusText: TextView
    private lateinit var fanPowerSwitch: android.widget.CompoundButton
    // Move the two Cooling switches without re-running what a tap on them does -- see
    // CoolingTabUi.Refs.setFanPowerChecked.
    private var setFanPowerChecked: (Boolean) -> Unit = {}
    private var setAutoCurveChecked: (Boolean) -> Unit = {}
    private var syncFanLevel: (Int) -> Unit = {}
    private var stepFanLevel: (Int) -> Unit = {}
    private var fanLevel: () -> Int = { 0 }
    private var refreshCurveSelection: (String) -> Unit = {}
    private var setCurveControlsEnabled: (Boolean) -> Unit = {}
    private var applyFanEnabledState: (Boolean) -> Unit = {}

    // Live CPU/RAM readouts on Home. Nullable rather than lateinit: the Home tab is rebuilt
    // whenever the theme changes, so these are re-pointed, and refreshStatus can land in between.
    private var homeStatsRefs: com.elitedarkkaiser.redmagic.ui.HomeTabUi.Refs? = null

    private var lastDisplayedRpm: Int = -1

    private var hardwareTabBuilt = false
    private var softwareTabBuilt = false
    private var redMagicOsTabBuilt = false
    private var settingsTabBuilt = false

    // Hardware tabs are gated behind root + a confirmed RedMagic 10 Pro: refreshStatus() keeps
    // these in sync with a live check, and any change while looking at a non-Home tab re-applies
    // the gate immediately.
    private var rootAvailable = false
    private var rootCheckedThisLaunch = false
    private var proAvailable = false
    private var currentTab = "home"

    /** False while the first-run guide is all this Activity shows, and the tabs do not exist. */
    private var mainUiLaunched = false

    private val settingsBackCallback =
        object : androidx.activity.OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                switchTab(bottomBarTabs[bottomBarSelectedIndex.intValue])
            }
        }

    private var headerRef: TextView? = null
    private lateinit var homeTab: LinearLayout
    private lateinit var hardwareTab: LinearLayout
    private lateinit var softwareTab: LinearLayout
    private lateinit var redMagicOsTab: LinearLayout
    private lateinit var settingsTab: LinearLayout
    private var magicKeyStatusLabelRef: TextView? = null

    private var dialogRefreshFanLed: (() -> Unit)? = null

    private var selectedCurve = "balanced"
    private var autoFanCurveEnabled = false

    private var fanLedEnabled = false
    private var fanLedEffect = "steady"
    private var fanLedColor = 1

    private var logoLedEnabled = false
    private var logoLedEffect = "steady"
    private var logoLedColor = 1

    private var shoulderLedEnabled = false
    private var shoulderLedEffect = "breathe"
    private var shoulderLedColor = 8

    // Read fresh on every access, so a Pure Black toggle's refreshTabColors() picks up the new
    // surface colours immediately. Cached, they would stay whatever they were when first read.
    private val bgColor: Int get() = m3.surface
    private val panelColor: Int get() = m3.surfaceContainerLow


    private val textPrimary: Int get() = m3.onSurface
    private val textSecondary: Int get() = m3.onSurfaceVariant

    /** Material 3 Expressive tokens + component builders; see ui/M3.kt. */
    private val m3 by lazy { M3(this) }

    private var pendingPhoneStateResult: ((Boolean) -> Unit)? = null
    private val phoneStatePermissionLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
            pendingPhoneStateResult?.invoke(granted)
            pendingPhoneStateResult = null
        }

    private var pendingNotificationResult: ((Boolean) -> Unit)? = null
    private val notificationPermissionLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { _ ->
            // Whether one would be shown, which is what was wanted, and not only whether this
            // permission was given: the app can be silenced in the system's settings as well.
            pendingNotificationResult?.invoke(NotificationAccess.allowed(this))
            pendingNotificationResult = null
        }

    // Straight to the page's own code and not to a callback kept here: the picker can outlive
    // this Activity, and what was picked then comes to the next one.
    private val backupToSave =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) com.elitedarkkaiser.redmagic.ui.BackupUi.save(this, uri)
        }
    private val backupToOpen =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) com.elitedarkkaiser.redmagic.ui.BackupUi.open(this, uri)
        }

    override fun pickBackupToSave(name: String) = backupToSave.launch(name)

    /** Any file: not every place files are kept knows this kind by its name. */
    override fun pickBackupToOpen() = backupToOpen.launch(arrayOf("*/*"))

    /**
     * Puts Android's own question about notifications to the user. Android 13 and later ask it,
     * and stop asking once it has been refused twice, in which case this reports straight back.
     */
    override fun requestNotifications(onResult: (Boolean) -> Unit) {
        if (NotificationAccess.granted(this)) {
            onResult(NotificationAccess.allowed(this))
            return
        }
        pendingNotificationResult = onResult
        notificationPermissionLauncher.launch(NotificationAccess.PERMISSION)
    }

    /** Call lighting's permission, for the setup guide's list as for the page that needs it. */
    override fun requestPhoneState(onResult: (Boolean) -> Unit) = ensurePhoneStatePermission(onResult)

    /**
     * A change made from the notification. The fan's switches are held in memory here as well as
     * saved, and the status pass writes what it holds back to the saved copy, so what is held has
     * to be read again before the next pass, not after it. The lights are held here too.
     */
    private val quickControlsApplied: () -> Unit = {
        runOnUiThread {
            if (!isDestroyed && homeStatsRefs != null) {
                fanPowerEnabled = isFanPowerEnabledStorage(this)
                readSavedLights()
                if (hardwareTabBuilt) {
                    restoreFanCurveUiState()
                    setFanPowerChecked(fanPowerEnabled)
                    applyFanEnabledState(fanPowerEnabled)
                } else {
                    autoFanCurveEnabled = isAutoFanEnabledStorage(this)
                }
                // Coming back to the app reads it all anyway. A performance mode moves the fan a
                // little after it is set.
                if (onScreen) refreshAfterFanChange()
            }
        }
    }

    /** Automatic fan control has moved the fan, which the page would otherwise show a while later. */
    private val autoFanMoved: () -> Unit = { if (onScreen) refreshAfterFanChange() }

    private val statusRefreshHandler = Handler(Looper.getMainLooper())

    private val fanSettled = Runnable { if (onScreen) refreshStatus() }

    /** Now, and twice more: the fan takes some seconds to get to its new speed. */
    private fun refreshAfterFanChange() {
        refreshStatus()
        statusRefreshHandler.removeCallbacks(fanSettled)
        if (!onScreen) return
        statusRefreshHandler.postDelayed(fanSettled, 2_000L)
        statusRefreshHandler.postDelayed(fanSettled, 5_000L)
    }

    /** The glass controls over the bar, and what keeps them on the page that is open. */
    private val glassControls = com.elitedarkkaiser.redmagic.ui.glassbar.GlassControls()
    private val pageControls by lazy {
        com.elitedarkkaiser.redmagic.ui.PageControls(
            this, glassControls,
            com.elitedarkkaiser.redmagic.ui.glassbar.GlassControls.Fan(
                level = { fanLevel() },
                step = { by -> stepFanLevel(by) }
            ),
            fanByHand = { fanPowerEnabled },
            fanAutomatic = { autoFanCurveEnabled },
            lights = { lightCards }
        )
    }

    /** The three lights' cards and Game Mode's switch, as the Hardware tab was last built. */
    private var lightCards: List<com.elitedarkkaiser.redmagic.ui.IconifyGrid.Item> = emptyList()
    private val hardwareCards = mutableMapOf<String, com.elitedarkkaiser.redmagic.ui.IconifyGrid.Item>()
    private var gameModeMaster: com.elitedarkkaiser.redmagic.ui.IconifyGrid.Master? = null
    private val homeQuickMenu by lazy { quickMenu() }

    /**
     * Which run of the status loop is current. Bumped by [startStatusRefreshLoop] so a pass still
     * in flight when the interval changes doesn't schedule a second loop alongside the new one.
     */
    private var statusLoopGeneration = 0

    /** The loop runs while the app is on the screen, once it has been started. */
    private var statusLoopWanted = false
    @Volatile private var onScreen = false
    private val readinessRequests = java.util.concurrent.atomic.AtomicLong()

    /** Reposts itself only once the pass it started has finished, rather than on a fixed clock. */
    private val statusRefreshRunnable = Runnable { refreshStatus(scheduleNext = true) }

    // Processor and memory poll on their own periods: they are plain file reads, so they can run
    // far faster than the root-shell status poll above, and the user sets each one separately.
    private val cpuRefreshRunnable = object : Runnable {
        override fun run() {
            refreshCpuStats()
            statusRefreshHandler.postDelayed(this, RefreshIntervals.cpu(this@MainActivity).toLong())
        }
    }
    private val memoryRefreshRunnable = object : Runnable {
        override fun run() {
            refreshMemoryStats()
            statusRefreshHandler.postDelayed(
                this, RefreshIntervals.memory(this@MainActivity).toLong()
            )
        }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.elitedarkkaiser.redmagic.ui.ThemePrefs.applyNightMode(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.elitedarkkaiser.redmagic.ui.BackupUi.attach(this)
        FreshInstallDefaults.prepare(this)

        // The baseline for onConfigurationChanged: without it the first change of any kind reads
        // as a scale change and rebuilds.
        resources.configuration.let {
            lastDensityDpi = it.densityDpi
            lastFontScale = it.fontScale
        }

        applyFullScreen()

        // Back has to bring the user out of Settings -- otherwise the only way back to the app is to
        // leave and return. Enabled only while settings is showing, so back is left alone everywhere
        // else rather than being intercepted and re-dispatched.
        onBackPressedDispatcher.addCallback(this, settingsBackCallback)

        initDefaultTriggerMappingsStorage(this)

        // A new install opens on the guide, and the app is not built until the guide has been
        // gone through. Building it is what first asks for root, and the guide is where it is
        // said what root is for.
        if (com.elitedarkkaiser.redmagic.ui.FirstRunGuide.pending(this)) {
            val opened = com.elitedarkkaiser.redmagic.ui.FirstRunGuide.start(
                this, fresh = savedInstanceState == null
            ) { openAfterGuide() }
            // One that could not be put up is skipped, and the app opens as it always has.
            if (opened) return
        }

        DeviceScanActions.runBackgroundScan(this)

        // No blocking root/permission dialogs on launch: Home's status line and System status card,
        // and the hardware tabs' own root/device gate, cover that in-line instead.
        launchMainUi()
        if (savedInstanceState == null) com.elitedarkkaiser.redmagic.ui.StartupSplash.show(this)
        // The guide, opened again from Settings, when this Activity was rebuilt under it.
        com.elitedarkkaiser.redmagic.ui.FirstRunGuide.restore(this, recreated = savedInstanceState != null)
    }

    /** Builds the app once the first-run guide has been gone through. */
    private fun openAfterGuide() {
        if (isDestroyed || mainUiLaunched) return
        DeviceScanActions.runBackgroundScan(this)
        launchMainUi()
        // What onResume does for a screen that is there when it runs, which this one was not.
        homeStatsRefs?.compat?.beginCheck()
        refreshStatus()
    }

    /**
     * Hides the status bar and lets the window draw edge to edge, so the app owns the whole screen
     * except the system navigation.
     *
     * Edge-to-edge has to come with it: hiding the bar alone would leave the window still fitted
     * to where it used to be, so the app would gain nothing but an empty strip. The bar stays
     * reachable — a swipe from the top shows it transiently, then it slides away again.
     */
    private fun applyFullScreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.statusBars())
        }
    }

    /**
     * Makes this Activity's light/dark half match Settings' theme mode without recreating it.
     *
     * The wanted night bits -- forced by the setting, or the system's own for System -- are written
     * into this Activity's resources, and the theme is re-based so its attributes resolve against
     * them. Returns true if the mode actually changed. [rebase] re-bases even when the resources
     * already match, which is the case after the system has delivered a uiMode change itself.
     */
    private fun syncNightMode(rebase: Boolean): Boolean {
        val mask = android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val wanted = when (com.elitedarkkaiser.redmagic.ui.ThemePrefs.themeMode(this)) {
            com.elitedarkkaiser.redmagic.ui.ThemePrefs.MODE_DARK -> android.content.res.Configuration.UI_MODE_NIGHT_YES
            com.elitedarkkaiser.redmagic.ui.ThemePrefs.MODE_LIGHT -> android.content.res.Configuration.UI_MODE_NIGHT_NO
            else -> android.content.res.Resources.getSystem().configuration.uiMode and mask
        }
        val current = resources.configuration
        val changed = (current.uiMode and mask) != wanted
        if (changed) {
            val updated = android.content.res.Configuration(current).apply {
                uiMode = (uiMode and mask.inv()) or wanted
            }
            @Suppress("DEPRECATION")
            resources.updateConfiguration(updated, resources.displayMetrics)
        }
        if (changed || rebase) {
            theme.rebase()
            com.elitedarkkaiser.redmagic.ui.Palette.invalidate()
            val light = wanted == android.content.res.Configuration.UI_MODE_NIGHT_NO
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightNavigationBars = light
                isAppearanceLightStatusBars = light
            }
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(m3.surface))
        }
        return changed
    }

    /** The scale the UI's pixel sizes were worked out at, to notice when it actually moves. */
    private var lastDensityDpi = 0
    private var lastFontScale = 0f

    override fun onResume() {
        super.onResume()
        HardwareServiceActions.ensureAutoFan(this)
        HardwareServiceActions.ensureBackground(this)
        MagicKeyRuntime.sync(this)
        com.elitedarkkaiser.redmagic.parts.PartsRuntime.sync(this)
        // Back up if it is wanted and was swiped away, or was only now allowed.
        AppNotice.sync(this)
        if (homeStatsRefs != null) {
            homeStatsRefs?.compat?.beginCheck()
            refreshStatus()
        }
    }

    /** Reflow density changes and refresh the app palette when system configuration changes. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)

        val scaleChanged =
            newConfig.densityDpi != lastDensityDpi || newConfig.fontScale != lastFontScale
        lastDensityDpi = newConfig.densityDpi
        lastFontScale = newConfig.fontScale

        if (!scaleChanged) {
            // A system light/dark switch lands here too (uiMode is declared handled). The theme
            // is re-based on it, or on the forced mode the app's own setting asks for.
            runCatching { syncNightMode(rebase = true) }
            // An overlay change lands here rather than as a restart now. The app's own palette is
            // generated in process, but its seed can be the system accent (dynamic colour), so the
            // cache is dropped and the tabs repaint -- the same path the appearance settings use.
            com.elitedarkkaiser.redmagic.ui.Palette.invalidate()
            // The tabs do not exist while the first-run guide is all there is.
            if (mainUiLaunched) refreshTabColors()
            // The guide, where it is up, was drawn in the colours and at the size just left.
            com.elitedarkkaiser.redmagic.ui.FirstRunGuide.rebuild(this)
            return
        }
        if (DisplayDensity.confirmInProgress) return
        recreate()
    }

    /**
     * Re-hides the bar when the window comes back to the foreground. Returning from another app,
     * or from a dialog that took focus, otherwise leaves the status bar on screen for good.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyFullScreen()
            com.elitedarkkaiser.redmagic.ui.BackupUi.focused(this)
            followMagicKey()
        }
    }

    /** Restoring a backup can change it with this on screen behind it. */
    private fun followMagicKey() {
        val label = magicKeyStatusLabelRef ?: return
        val now = "Current: ${MagicKeyRuntime.mode(this).label}"
        // Until its setting has first been read, the label says something else.
        if (label.text.startsWith("Current: ") && label.text.toString() != now) label.text = now
    }

    private fun startStatusRefreshLoop() {
        statusLoopWanted = true
        stopStatusRefreshLoop()
        if (!onScreen) return
        statusRefreshHandler.postDelayed(statusRefreshRunnable, statusRefreshIntervalMs.toLong())
        statusRefreshHandler.postDelayed(cpuRefreshRunnable, RefreshIntervals.cpu(this).toLong())
        statusRefreshHandler.postDelayed(memoryRefreshRunnable, RefreshIntervals.memory(this).toLong())
    }

    /** Also ends a pass that is under way, which would otherwise ask for the next one. */
    private fun stopStatusRefreshLoop() {
        statusLoopGeneration++
        statusRefreshHandler.removeCallbacks(statusRefreshRunnable)
        statusRefreshHandler.removeCallbacks(cpuRefreshRunnable)
        statusRefreshHandler.removeCallbacks(memoryRefreshRunnable)
    }

    override fun onStart() {
        super.onStart()
        onScreen = true
        if (statusLoopWanted) startStatusRefreshLoop()
        pageControls.setOnScreen(true)
    }

    /** Nobody is looking at the readings, and each one costs a root shell. */
    override fun onStop() {
        onScreen = false
        stopStatusRefreshLoop()
        pageControls.setOnScreen(false)
        super.onStop()
    }

    override fun onDestroy() {
        statusRefreshHandler.removeCallbacks(statusRefreshRunnable)
        statusRefreshHandler.removeCallbacks(cpuRefreshRunnable)
        statusRefreshHandler.removeCallbacks(memoryRefreshRunnable)
        statusRefreshHandler.removeCallbacks(fanSettled)
        barSettleHandler.removeCallbacks(settleBar)
        pageControls.detach()
        // Both keep this Activity by reference until told it has gone.
        com.elitedarkkaiser.redmagic.ui.PageHost.detach(this)
        com.elitedarkkaiser.redmagic.ui.SettingsTabUi.detach(this)
        if (QuickControls.onApplied === quickControlsApplied) QuickControls.onApplied = null
        if (AutoFanService.onLevelSet === autoFanMoved) AutoFanService.onLevelSet = null
        super.onDestroy()
    }

    private fun showMagicKeyAppPicker() {
        MagicKeyAppPickerDialog.show(this, magicKeyStatusLabelRef) { pkg, label ->
            launchWithMagicKey(pkg, label)
        }
    }

    private fun launchWithMagicKey(pkg: String, label: String) {
        MagicKeyActions.applyLaunchAppMode(
            activity = this,
            pkg = pkg,
            label = label,
            statusLabel = magicKeyStatusLabelRef ?: return,
            refreshStatus = { refreshStatus() }
        )
    }

    private fun applyFanLedSelection(effect: String, color: Int) {
        when {
            // The rotation is a running loop rather than a single write, and the service is what
            // runs it — starting it is how the dialog previews one.
            color == FanLedCycle.CYCLE_COLOR -> HardwareServiceActions.startFanLed(this)
            effect.startsWith("preset:") -> applyFanPreset(effect.removePrefix("preset:"))
            else -> HardwareController.setFanLedEffect(effect, color)
        }
    }

    override fun readSavedLights() {
        readSavedFanLight()
        readSavedLogoLight()
        readSavedShoulderLight()
    }

    private fun readSavedFanLight() {
        val state = savedFanLedStateStorage(this)
        fanLedEnabled = state.enabled
        fanLedEffect = state.effect
        fanLedColor = state.color
    }

    private fun readSavedLogoLight() {
        val state = savedLogoLedStateStorage(this)
        logoLedEnabled = state.enabled
        logoLedEffect = state.effect
        logoLedColor = state.color
    }

    private fun readSavedShoulderLight() {
        val state = savedShoulderLedStateStorage(this)
        shoulderLedEnabled = state.enabled
        shoulderLedEffect = state.effect
        shoulderLedColor = state.color
    }

    private fun launchMainUi() {
        mainUiLaunched = true
        fanPowerEnabled = isFanPowerEnabledStorage(this)
        autoFanCurveEnabled = isAutoFanEnabledStorage(this)
        QuickControls.onApplied = quickControlsApplied
        AutoFanService.onLevelSet = autoFanMoved
        statusRefreshIntervalMs = RefreshIntervals.status(this)

        com.elitedarkkaiser.redmagic.ui.CardStyle.load(this)
        dockedBarState.value = com.elitedarkkaiser.redmagic.ui.ThemePrefs.useDockedBar(this)
        edgeBlurState.value = com.elitedarkkaiser.redmagic.ui.ThemePrefs.useEdgeBlur(this)
        backgroundTypeState.value = runCatching {
            com.elitedarkkaiser.redmagic.ui.backgrounds.BackgroundType.valueOf(
                com.elitedarkkaiser.redmagic.ui.ThemePrefs.backgroundAnimation(this)
            )
        }.getOrDefault(com.elitedarkkaiser.redmagic.ui.backgrounds.BackgroundType.NONE)

        MainUiStartup.applySavedHardwareState(
            applySavedFanLedStateOnLaunch = { readSavedFanLight() },
            applySavedLogoLedStateOnLaunch = { readSavedLogoLight() },
            applySavedShoulderLedStateOnLaunch = { readSavedShoulderLight() },
            setUseFahrenheit = { value -> useFahrenheit = value },
            isUseFahrenheitSaved = { isUseFahrenheitStorage(this) }
        )
        // Opening the app writes nothing to the lights itself, but the service that keeps them may
        // have been ended since they were set.
        HardwareServiceActions.ensureFanLed(this)
        // Android switches Accessibility off for an app it has had to stop, and Game Mode with it.
        if (MasterSwitches.gameModeEnabled(this) && hasCachedRootAccessStorage(this)) GameModeActions.ensureAccess(this) { }

        val result = MainUiLauncher.launch(
            activity = this,
            dp = { value -> dp(value) },
            createHomeTab = { createHomeTab() },
            buildHeader = { screenHeader() },
            wrapWithGlassBar = { contentView -> glassBarHost(contentView) },
            onScrollDelta = { dy, y -> onContentScrollDelta(dy, y) }
        )

        // The bar becomes the way out of a page while one is open, so it has to be told.
        com.elitedarkkaiser.redmagic.ui.PageHost.onOpenPageChanged(this) { title ->
            openPageTitleState.value = title
            // A change of page starts with the bar out, as a change of tab does: a page opens,
            // and is rebuilt, at its top, and coming back from one is arriving on a screen again.
            barSettleHandler.removeCallbacks(settleBar)
            barCollapse.settle(collapsed = false)
            pageControls.pageChanged()
            if (tabsOutOfDate) barSettleHandler.post { if (tabsOutOfDate && !isDestroyed) refreshTabColors() }
        }
        // A page's own scrolling folds the bar the way the tabs' does.
        com.elitedarkkaiser.redmagic.ui.PageHost.onPageScrolled(this) { dy, y ->
            onContentScrollDelta(dy, y)
        }

        headerRef = result.header
        homeTab = result.homeTab
        hardwareTab = result.hardwareTab
        softwareTab = result.softwareTab
        redMagicOsTab = result.redMagicOsTab
        settingsTab = result.settingsTab

        // An optimistic seed from the last known state, so an already-qualified device doesn't
        // flash the hardware-tab gate before the first live refreshStatus() check (below) lands
        // and corrects it either way.
        rootAvailable = hasCachedRootAccessStorage(this)
        proAvailable = isRedMagic10ProStorage(this)

        switchTab("home")
        statusRefreshHandler.postDelayed({
            refreshStatus()
            startStatusRefreshLoop()
        }, 2500L)

        // Fail-safe for the loading overlay. The first refresh blocks on RootShell.hasRoot(),
        // which waits on the superuser prompt and sits there as long as the user takes to answer
        // it -- or forever if they never do. Clear the overlay regardless once that has had time
        // to land, so the worst case is stale "--" values rather than a spinner that never stops.
        statusRefreshHandler.postDelayed({ isInitialStatusLoad.value = false }, 12_000L)
        // Do not start background services just because the UI opened.
        // Game Mode starts from selected-app foreground events.
        // Charging Mode starts from boot, plug state, or explicit toggle.
    }

    /** Home's quick menu is there only once what it does would work. */
    private fun showQuickMenu() {
        glassControls.quick = homeQuickMenu.takeIf { currentTab == "home" && rootAvailable && proAvailable }
    }

    private fun quickMenu(): List<com.elitedarkkaiser.redmagic.ui.glassbar.GlassControls.Quick> {
        val balanced = com.elitedarkkaiser.redmagic.parts.PerformanceProfile.BALANCED
        val performance = com.elitedarkkaiser.redmagic.parts.PerformanceProfile.PERFORMANCE
        fun lit() = fanLedEnabled || logoLedEnabled || shoulderLedEnabled
        fun raised() = com.elitedarkkaiser.redmagic.parts.PartsPrefs.profile(this) != balanced
        fun fanRunsItself() = fanPowerEnabled && autoFanCurveEnabled
        fun item(glyph: String, label: () -> String, run: () -> Unit) =
            com.elitedarkkaiser.redmagic.ui.glassbar.GlassControls.Quick(glyph, label, run)
        /** Off this thread, since both of these wait on a root shell. */
        fun set(group: QuickControls.Group, value: String, done: String) {
            Thread {
                val why = QuickControls.set(this, group.key, value)
                if (why == null) com.elitedarkkaiser.redmagic.ui.UiToast.info(this, done) else com.elitedarkkaiser.redmagic.ui.UiToast.error(this, why)
            }.start()
        }
        return listOf(
            item(com.elitedarkkaiser.redmagic.ui.Icons.LED, { if (lit()) "Lights off" else "Lights on" }) { setAllLights(!lit()) },
            item(com.elitedarkkaiser.redmagic.ui.Icons.FAN, { if (fanRunsItself()) "Fan full speed" else "Fan automatic" }) {
                if (fanRunsItself()) set(QuickControls.Group.FAN, "5", "Fan at full speed")
                else set(QuickControls.Group.FAN, QuickControls.FAN_AUTO, "Fan on automatic")
            },
            item(com.elitedarkkaiser.redmagic.ui.Icons.PERF, { if (raised()) balanced.label else performance.label }) {
                val to = if (raised()) balanced else performance
                set(QuickControls.Group.PERFORMANCE, to.key, "${to.label} mode")
            },
            item(com.elitedarkkaiser.redmagic.ui.Icons.GAME_MODE,
                { if (MasterSwitches.gameModeEnabled(this)) "Game Mode off" else "Game Mode on" }) {
                val on = !MasterSwitches.gameModeEnabled(this)
                // Through its own switch where there is one, so that the switch is right too.
                val master = gameModeMaster.takeIf { hardwareTabBuilt }
                if (master != null && master.enabled() && master.read() != on) master.write(on)
                else MasterSwitches.setGameModeEnabled(this, on)
            }
        )
    }

    /** Every light off, or back on: the ones that were on when they were last switched off here. */
    private fun setAllLights(on: Boolean) {
        NormalLights.switchAll(this, on)
        readSavedLights()
        lightsSwitched {
            applyFanLedPreviewIfEnabled()
            applyLogoLedPreviewIfEnabled()
            applyShoulderLedPreviewIfEnabled()
        }
    }

    /** Off this thread, as each write waits on a root shell. */
    private fun lightsSwitched(write: () -> Unit) = HardwareServiceActions.write {
        write()
        runOnUiThread {
            if (fanLedEnabled || logoLedEnabled || shoulderLedEnabled) HardwareServiceActions.startFanLed(this)
            else HardwareServiceActions.stopFanLed(this)
            giveLightsBack()
        }
    }

    private val lightsQueued = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Shows a light as it has just been picked. Picks faster than it can be written are skipped, bar the last. */
    private fun showLight(name: String, write: () -> Unit) {
        if (!lightsQueued.add(name)) return
        HardwareServiceActions.write {
            lightsQueued.remove(name)
            write()
        }
    }

    /** The normal lights can be set while something else has them, which then puts its own on again. */
    private fun giveLightsBack() {
        when (LedOwnership.current(this)) {
            LedOwner.CHARGING -> HardwareServiceActions.write { ChargingLedState.applyChargingProfile(applicationContext) }
            LedOwner.CALL -> HardwareServiceActions.startCallLighting(this)
            LedOwner.GAME_MODE -> GameModeActions.refresh(this)
            LedOwner.NORMAL -> Unit
        }
    }

    private fun restoreFanCurveUiState() {
        selectedCurve = selectedCurveStorage(this)
        autoFanCurveEnabled = isAutoFanEnabledStorage(this)
        setAutoCurveChecked(autoFanCurveEnabled)

        if (autoFanCurveEnabled) {
            curveStatusText.text = "Automatic fan curve on"
        } else {
            curveStatusText.text = "$selectedCurve curve · manual"
        }

        refreshCurveSelection(selectedCurve)
        updateManualCurveUiState()
    }

    private fun createHomeTab(): LinearLayout {
        val result = com.elitedarkkaiser.redmagic.ui.HomeTabUi.create(
            com.elitedarkkaiser.redmagic.ui.HomeTabDeps(
                scrollTabContainer = { scrollTabContainer() },
                openFeature = { title -> openFeature(title) },
                isRedMagic10Pro = { isRedMagic10ProStorage(this) },
                deviceCompatModelSummary = { deviceScanModelStorage(this) },
                hasRootAccess = { rootAvailable.takeIf { rootCheckedThisLaunch } },
                recheckDeviceCompatibility = { recheckDeviceCompatibility() },
                setLight = { light, on ->
                    when (light) {
                        0 -> switchFanLight(on)
                        1 -> switchLogoLight(on)
                        else -> switchTriggerLights(on)
                    }
                },
                setFan = { level, done -> setFanFromHome(level, done) },
                lastFanLevel = { lastFanLevelStorage(this) }
            )
        )

        homeStatsRefs = result.refs
        // Room for the quick menu's button, over the end of what is on this tab.
        result.view.apply { setPadding(paddingLeft, paddingTop, paddingRight, paddingBottom + dp(56)) }

        return result.view
    }

    /** The way the quick controls set it, which every page that shows the fan already follows. */
    private fun setFanFromHome(level: Int, done: () -> Unit) = HardwareServiceActions.write {
        val why = QuickControls.set(
            this, QuickControls.Group.FAN.key, if (level > 0) level.toString() else QuickControls.FAN_OFF
        )
        if (why != null) com.elitedarkkaiser.redmagic.ui.UiToast.error(this, why)
        // Behind what the change itself has to say, and before the fan is read again after it.
        runOnUiThread {
            done()
            if (!isDestroyed) refreshAfterFanChange()
        }
    }

    private fun switchFanLight(on: Boolean) {
        fanLedEnabled = on
        saveFanLedStateStorage(this, LedState(on, fanLedEffect, fanLedColor))
        lightsSwitched { applyFanLedPreviewIfEnabled() }
    }

    private fun switchLogoLight(on: Boolean) {
        logoLedEnabled = on
        saveLogoLedStateStorage(this, LedState(on, logoLedEffect, logoLedColor))
        lightsSwitched { applyLogoLedPreviewIfEnabled() }
    }

    private fun switchTriggerLights(on: Boolean) {
        shoulderLedEnabled = on
        saveShoulderLedStateStorage(this, LedState(on, shoulderLedEffect, shoulderLedColor))
        lightsSwitched { applyShoulderLedPreviewIfEnabled() }
    }

    /** From Home, to where that is set. Back goes to Hardware. */
    private fun openFeature(title: String) {
        switchTab("hardware")
        if (!hardwareTabBuilt) return
        // The key's own switch is still being read when the tab has only just been made.
        hardwareCards[title]?.takeIf { if (title == "Magic Key") MagicKeyRuntime.wanted(this) else it.master?.read() != false }
            ?.let { com.elitedarkkaiser.redmagic.ui.PageHost.openFrom(it) }
    }

    private fun coolingTabDeps(container: LinearLayout): com.elitedarkkaiser.redmagic.ui.CoolingTabDeps {
        return com.elitedarkkaiser.redmagic.ui.CoolingTabDeps(
                scrollTabContainer = { container },


                getSelectedCurve = { selectedCurve },
                setSelectedCurve = { value -> selectedCurve = value },
                setSelectedCurveSaved = { value -> saveSelectedCurveStorage(this, value) },

                getAutoFanCurveEnabled = { autoFanCurveEnabled },
                setAutoFanCurveEnabled = { value -> autoFanCurveEnabled = value },
                setAutoFanEnabledSaved = { value -> saveAutoFanEnabledStorage(this, value) },

                getFanPowerEnabled = { fanPowerEnabled },
                setFanPowerEnabled = { value -> fanPowerEnabled = value },
                saveFanPowerEnabled = { value -> saveFanPowerEnabledStorage(this, value) },

                startAutoFanService = { HardwareServiceActions.startAutoFan(this) },
                stopAutoFanService = { HardwareServiceActions.stopAutoFan(this) },
                refreshStatus = { refreshStatus() },
                fanChanged = { refreshAfterFanChange() },
                updateManualCurveUiState = { updateManualCurveUiState() }
            )
    }

    private fun assignCoolingRefs(refs: com.elitedarkkaiser.redmagic.ui.CoolingTabUi.Refs) {
        curveStatusText = refs.curveStatusText
        fanLevel = refs.fanLevel
        fanPowerSwitch = refs.fanPowerSwitch
        setFanPowerChecked = refs.setFanPowerChecked
        setAutoCurveChecked = refs.setAutoCurveChecked
        syncFanLevel = refs.syncFanLevel
        stepFanLevel = refs.stepFanLevel
        // What the fan was last found at, until it is next read: a step is from where it stands.
        QuickControls.observedFanLevel(this)?.let(syncFanLevel)
        refreshCurveSelection = refs.refreshCurveSelection
        setCurveControlsEnabled = refs.setCurveControlsEnabled
        applyFanEnabledState = refs.applyFanEnabledState
    }

    private fun applyFanLedPreviewIfEnabled() {
        if (fanLedEnabled) {
            applyFanLedSelection(fanLedEffect, fanLedColor)
        } else {
            HardwareController.turnFanLedOff()
        }
    }

    private fun applyLogoLedPreviewIfEnabled() =
        LedPreview.apply(LiveLedPreview.Zone.LOGO, LedState(logoLedEnabled, logoLedEffect, logoLedColor))

    private fun applyShoulderLedPreviewIfEnabled() =
        LedPreview.apply(LiveLedPreview.Zone.SHOULDER, LedState(shoulderLedEnabled, shoulderLedEffect, shoulderLedColor))

    /** Hardware, which is now all of it: cooling, the Magic Key and triggers, and lighting. */
    private fun createHardwareTab(): LinearLayout {
        val container = scrollTabContainer()

        assignCoolingRefs(com.elitedarkkaiser.redmagic.ui.CoolingTabUi.create(coolingTabDeps(container)))

        addHardwareSections(container)
        val lightingCards = addLightingSections(container)
        lightCards = lightingCards

        // Each master-switch section as one of Iconify's home cards, opening it as a page.
        com.elitedarkkaiser.redmagic.ui.SectionPages.convert(this, container,
            lightingCards + com.elitedarkkaiser.redmagic.ui.GameTriggerUi.card(this) +
                com.elitedarkkaiser.redmagic.ui.HardwareCards.additional(this),
            decorate = { item ->
                if (item.title == "Game Mode") gameModeMaster = item.master
                com.elitedarkkaiser.redmagic.ui.HardwareCards.decorate(this, item)
                    .also { hardwareCards[item.title] = it }
            })

        return container
    }

    /** The Magic Key, triggers and haptics. */
    private fun addHardwareSections(container: LinearLayout) {
        magicKeyStatusLabelRef = com.elitedarkkaiser.redmagic.ui.HardwareTabUi.create(
            this,
            com.elitedarkkaiser.redmagic.ui.HardwareTabDeps(
                scrollTabContainer = { container },

                showTriggerSetupDialog = { onChanged -> TriggerSetupDialog.show(this, onChanged) },
                enableTriggersAndService = { refused ->
                    HardwareServiceActions.startTriggers(this)
                    HardwareServiceActions.write {
                        val ok = HardwareController.enableTriggers()
                        runOnUiThread {
                            // Said only when it worked, and only if it is still wanted.
                            if (!ok) {
                                HardwareServiceActions.stopTriggers(this)
                                com.elitedarkkaiser.redmagic.ui.UiToast.error(
                                    this, "Couldn't turn on the triggers. Check root access."
                                )
                                refused()
                            } else if (TriggerRootService.active) {
                                Toast.makeText(this, "Triggers enabled", Toast.LENGTH_SHORT).show()
                            }
                            refreshStatus()
                        }
                    }
                },
                disableTriggersAndService = {
                    HardwareServiceActions.stopTriggers(this)
                    refreshStatus()
                    Toast.makeText(this, "Triggers disabled", Toast.LENGTH_SHORT).show()
                },
                isTriggersEnabled = { HardwareServiceActions.triggersWanted(this) },
                testHaptic = {
                    // At the strength the slider is set to, or the test would feel nothing like
                    // what the triggers actually do.
                    val strength = HapticStrength.get(this)
                    Thread {
                        HardwareController.vibrate(
                            durationMs = 100,
                            gain = HapticStrength.scale(220, strength)
                        )
                    }.start()
                    Toast.makeText(
                        this,
                        if (strength <= HapticStrength.OFF) "Strength is off"
                        else "Haptic test sent",
                        Toast.LENGTH_SHORT
                    ).show()
                },

                readMagicKeyModeLabel = { MagicKeyActions.readModeLabel(this) },
                applyMagicKeyMode = { label, statusLabel ->
                    MagicKeyActions.applyMode(
                        activity = this,
                        label = label,
                        statusLabel = statusLabel,
                        refreshStatus = { refreshStatus() }
                    )
                },
                disableMagicKeyMode = { statusLabel ->
                    MagicKeyActions.disableMode(
                        activity = this,
                        statusLabel = statusLabel,
                        refreshStatus = { refreshStatus() }
                    )
                },
                resolveMagicKeyAppLabel = { pkg -> MagicKeyActions.resolveAppLabel(this, pkg) },
                savedMagicKeyAppPackage = { savedMagicKeyAppPackageStorage(this) },
                showMagicKeyAppPicker = { showMagicKeyAppPicker() },
                launchAppWithMagicKey = { pkg -> launchWithMagicKey(pkg, MagicKeyActions.resolveAppLabel(this, pkg)) }
            )
        )
    }

    /** LED zones, Game Mode, call lighting and charging mode. */
    private fun addLightingSections(container: LinearLayout): List<com.elitedarkkaiser.redmagic.ui.IconifyGrid.Item> =
        com.elitedarkkaiser.redmagic.ui.LightingTabUi.create(
            this,
            com.elitedarkkaiser.redmagic.ui.LightingTabDeps(
                scrollTabContainer = { container },
                getFanLedEnabled = { fanLedEnabled },
                setFanLedEnabled = { enabled -> switchFanLight(enabled) },
                getLogoLedEnabled = { logoLedEnabled },
                setLogoLedEnabled = { enabled -> switchLogoLight(enabled) },
                getShoulderLedEnabled = { shoulderLedEnabled },
                setShoulderLedEnabled = { enabled -> switchTriggerLights(enabled) },
                getGameModeEnabled = { MasterSwitches.gameModeEnabled(this) },
                setGameModeEnabled = { enabled, refused -> MasterSwitches.setGameModeEnabled(this, enabled, refused) },
                showFanLedDialog = { showFanLedDialog() },
                showLogoLedDialog = { showLogoLedDialog() },
                showShoulderLedDialog = { showShoulderLedDialog() },
                showGameModeAppPicker = { showGamePickerDialogUI(this) {} },
                gameModeEditor = {
                    GameModeUi.editor(this, getSavedGameModeProfileStorage(this)) { profile ->
                        saveGameModeProfileStorage(this, profile)
                        GameModeActions.refresh(this)
                    }
                },
                gameModeAppsSummary = { gameModeAppsSummaryStorage(this) },

                getChargingLedEnabled = { ChargingLedState.isEnabled(this) },
                setChargingLedEnabled = { enabled ->
                    ChargingLedState.setEnabled(this, enabled)
                    HardwareServiceActions.startChargingMode(this)
                },
                chargingEditor = { ChargingLedActions.editor(this) },
                getCallLightingEnabled = { CallLightingState.isEnabled(this) },
                setCallLightingEnabled = { enabled, refused ->
                    CallLightingState.setEnabled(this, enabled)
                    if (enabled) {
                        // The service watches the phone, which needs READ_PHONE_STATE granted at
                        // runtime -- starting it without that used to crash the app on create.
                        ensurePhoneStatePermission { granted ->
                            if (granted) {
                                HardwareServiceActions.startCallLighting(this)
                            } else {
                                CallLightingState.setEnabled(this, false)
                                com.elitedarkkaiser.redmagic.ui.UiToast.error(
                                    this,
                                    "Call lighting needs phone permission"
                                )
                                refused()
                            }
                        }
                    } else {
                        HardwareServiceActions.endCallLighting(this)
                    }
                },
                getPauseFanDuringCalls = { CallLightingState.shouldPauseFanDuringCalls(this) },
                setPauseFanDuringCalls = { enabled ->
                    CallLightingState.setPauseFanDuringCalls(this, enabled)
                    // A call that is going on follows at once.
                    if (CallLightingState.isActive(this)) HardwareServiceActions.startCallLighting(this)
                },
                callLightingEditor = { CallLightingProfileUi.editor(this) }
            )
        )

    private fun createSettingsTab(): LinearLayout {
        return com.elitedarkkaiser.redmagic.ui.SettingsTabUi.create(
            com.elitedarkkaiser.redmagic.ui.SettingsTabDeps(
                scrollTabContainer = { scrollTabContainer() },
                activity = { this },

                // Switched in place: the night bits go into this Activity's resources, the theme is
                // re-based on them, and the tabs repaint -- no restart.
                restartForTheme = {
                    val switched = runCatching { syncNightMode(rebase = false) }
                    when {
                        switched.isFailure -> recreate()
                        switched.getOrDefault(false) -> refreshTabColors()
                    }
                },
                onBarStyleChanged = { value -> dockedBarState.value = value },
                onEdgeBlurChanged = { value -> edgeBlurState.value = value },
                onBackgroundAnimationChanged = { type -> backgroundTypeState.value = type },
                onPureBlackChanged = { refreshTabColors() },
                onPaletteChanged = {
                    com.elitedarkkaiser.redmagic.ui.Palette.invalidate()
                    refreshTabColors()
                },

                getUseFahrenheit = { useFahrenheit },
                setUseFahrenheit = { value -> useFahrenheit = value },
                saveUseFahrenheit = { value -> saveUseFahrenheitStorage(this, value) },
                refreshStatus = { refreshStatus() },
                onRefreshIntervalsChanged = {
                    statusRefreshIntervalMs = RefreshIntervals.status(this)
                    startStatusRefreshLoop()
                }
            )
        ).view
    }

    /**
     * Gets READ_PHONE_STATE, then reports back on the main thread.
     *
     * Root first, because this app has it and it costs no dialog; the ordinary runtime prompt is
     * the fallback. [onResult] runs either way, so the caller can put its switch back if refused.
     */
    private fun ensurePhoneStatePermission(onResult: (Boolean) -> Unit) {
        if (CallLightingPermission.granted(this)) {
            onResult(true)
            return
        }
        Thread {
            // Only where root has been given already. Asking for it here would put the root
            // manager's question in front of someone who asked for something else.
            val viaRoot = hasCachedRootAccessStorage(this) && CallLightingPermission.grantWithRoot(this)
            runOnUiThread {
                if (viaRoot) {
                    onResult(true)
                } else {
                    pendingPhoneStateResult = onResult
                    phoneStatePermissionLauncher.launch(CallLightingPermission.PERMISSION)
                }
            }
        }.start()
    }

    private fun createSoftwareTab(): LinearLayout {
        return com.elitedarkkaiser.redmagic.ui.SoftwareTabUi.create(
            com.elitedarkkaiser.redmagic.ui.SoftwareTabDeps(
                scrollTabContainer = { scrollTabContainer() },
                activity = { this },
                redMagicOs = HardwareController.onRedMagicOs,
                rebuild = {
                    if (!isFinishing && !isDestroyed) {
                        softwareTabBuilt = false
                        if (currentTab == "software") switchTab(currentTab)
                    }
                }
            )
        ).view
    }

    private fun createRedMagicOsTab(): LinearLayout =
        com.elitedarkkaiser.redmagic.ui.RedMagicOsTabUi.create(this, scrollTabContainer()) {
            if (!isFinishing && !isDestroyed) {
                redMagicOsTabBuilt = false
                if (currentTab == "redmagicos") switchTab(currentTab)
            }
        }

    private fun lightPageClosed() {
        if (fanLedEnabled || logoLedEnabled || shoulderLedEnabled) startLightsAfterPage()
        else HardwareServiceActions.stopFanLed(this)
        // After whatever was picked last has been written.
        if (!com.elitedarkkaiser.redmagic.ui.PageHost.swappingOut) {
            HardwareServiceActions.write { runOnUiThread { giveLightsBack() } }
        }
    }

    /**
     * Has the service write the lights again, as closing a light's page does. Not on the way to
     * another light's page: everything has been written as it was picked, and writing it all again
     * takes long enough to hold up the page coming in.
     */
    private fun startLightsAfterPage() {
        if (com.elitedarkkaiser.redmagic.ui.PageHost.swappingOut) HardwareServiceActions.ensureFanLed(this)
        else HardwareServiceActions.startFanLed(this)
    }

    private fun showLogoLedDialog() {
        LogoLedDialogUi.show(this, LedState(logoLedEnabled, logoLedEffect, logoLedColor),
            onChanged = { state ->
                logoLedEffect = state.effect
                logoLedColor = state.color
                saveLogoLedStateStorage(this, LedState(logoLedEnabled, logoLedEffect, logoLedColor))
                showLight("logo") { applyLogoLedPreviewIfEnabled() }
            },
            onClosed = { lightPageClosed() })
    }

    private fun showShoulderLedDialog() {
        ShoulderLedDialogUi.show(this, LedState(shoulderLedEnabled, shoulderLedEffect, shoulderLedColor),
            onChanged = { state ->
                shoulderLedEffect = state.effect
                shoulderLedColor = state.color
                saveShoulderLedStateStorage(this, LedState(shoulderLedEnabled, shoulderLedEffect, shoulderLedColor))
                showLight("shoulder") { applyShoulderLedPreviewIfEnabled() }
            },
            onClosed = { lightPageClosed() })
    }

    private fun showFanLedDialog() {
        FanLedDialogUi.showFanLedDialog(
            activity = this,
            currentEffect = { fanLedEffect },
            currentColor = { fanLedColor },
            setEffect = { value -> fanLedEffect = value },
            setColor = { value -> fanLedColor = value },
            applyPreviewIfEnabled = { showLight("fan") { applyFanLedPreviewIfEnabled() } },
            saveState = { saveFanLedStateStorage(this, LedState(fanLedEnabled, fanLedEffect, fanLedColor)) },
            onClosed = { lightPageClosed() },
            setDialogRefresh = { callback -> dialogRefreshFanLed = callback },
            deps = FanLedDialogUi.Deps(
                colorDot = { colorId, hex, onClick -> colorDot(colorId, hex, onClick) },
                colorDotDrawable = { hex, selected -> colorDotDrawable(hex, selected) }
            )
        )
    }

    private fun applyFanPreset(effectValue: String) {
        fanLedColor = -1

        HardwareController.setFanLedStockPreset(effectValue)
        runOnUiThread { dialogRefreshFanLed?.invoke() }
    }

    private fun colorDot(colorId: Int, hex: String, onClick: () -> Unit): View {
        return View(this).apply {
            val size = dp(42)
            layoutParams = LinearLayout.LayoutParams(size, size)
            background = colorDotDrawable(hex, fanLedColor == colorId)
            setOnClickListener { onClick() }
        }
    }

    /**
     * An LED colour swatch. The fill is the LED's own colour -- data, not theme -- but the ring
     * marking the selected one is onSurface, which contrasts with the page in either theme where
     * the white it used to be vanished on a light one.
     */
    private fun colorDotDrawable(hex: String, selected: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(hex))
            setStroke(dp(3), if (selected) m3.onSurface else Color.TRANSPARENT)
        }
    }

    /**
     * Swaps [oldTab] for [newTab] at the same position in the shared content column rather than
     * at a hardcoded index — that column also holds the screen-title header and the other tabs,
     * so positions aren't fixed.
     */
    private fun replaceTab(oldTab: LinearLayout, newTab: LinearLayout): LinearLayout {
        val parent = oldTab.parent as ViewGroup
        val index = parent.indexOfChild(oldTab)
        parent.removeViewAt(index)
        parent.addView(newTab, index)
        return newTab
    }

    /** The tabs are to be built again once the page over them has closed. */
    private var tabsOutOfDate = false

    /**
     * Rebuilds every tab's Views from scratch so a colour-only appearance change (Pure Black)
     * takes effect immediately.
     */
    private fun refreshTabColors() {
        // A page that a card opened works the switches and sliders of the tab it came from. Built
        // again under it, the tab would have new ones, and the page would be left with the old.
        // A Settings page is drawn again along with its tab, and has to be: it is where colours change.
        tabsOutOfDate = currentTab != "settings" &&
            com.elitedarkkaiser.redmagic.ui.PageHost.cardPageOpen(this)
        if (tabsOutOfDate) {
            appearanceVersion.intValue++
            return
        }
        homeStatsRefs?.closeDrawer?.invoke()
        homeTab = replaceTab(homeTab, createHomeTab())
        hardwareTabBuilt = false
        softwareTabBuilt = false
        redMagicOsTabBuilt = false
        settingsTabBuilt = false
        switchTab(currentTab)
        refreshStatus()
        appearanceVersion.intValue++
    }

    private fun switchTab(tab: String) {
        currentTab = tab

        // Every hardware tab needs root on a confirmed RedMagic 10 Pro; without either, show a
        // gate instead of building the real UI (which would just fail silently on the wrong
        // hardware or without permission). Leaving xTabBuilt false means the real tab gets built
        // fresh the next time it's opened with both available.
        val gated = tab != "home" && (!rootAvailable || !proAvailable)

        when (tab) {
            "hardware" -> {
                if (gated) {
                    hardwareTab = replaceTab(hardwareTab, createRootGateTab("Hardware"))
                    hardwareTabBuilt = false
                } else if (!hardwareTabBuilt) {
                    hardwareTab = replaceTab(hardwareTab, createHardwareTab())
                    hardwareTabBuilt = true
                    restoreFanCurveUiState()
                }
            }

            "settings" -> {
                if (!settingsTabBuilt) {
                    settingsTab = replaceTab(settingsTab, createSettingsTab())
                    settingsTabBuilt = true
                }
            }

            "software" -> {
                if (gated) {
                    softwareTab = replaceTab(softwareTab, createRootGateTab("Software"))
                    softwareTabBuilt = false
                } else if (!softwareTabBuilt) {
                    softwareTab = replaceTab(softwareTab, createSoftwareTab())
                    softwareTabBuilt = true
                }
            }

            "redmagicos" -> {
                if (gated) {
                    redMagicOsTab = replaceTab(redMagicOsTab, createRootGateTab("RedMagic OS"))
                    redMagicOsTabBuilt = false
                } else if (!redMagicOsTabBuilt) {
                    redMagicOsTab = replaceTab(redMagicOsTab, createRedMagicOsTab())
                    redMagicOsTabBuilt = true
                }
            }

        }

        homeTab.visibility = if (tab == "home") View.VISIBLE else View.GONE
        hardwareTab.visibility = if (tab == "hardware") View.VISIBLE else View.GONE
        softwareTab.visibility = if (tab == "software") View.VISIBLE else View.GONE
        redMagicOsTab.visibility = if (tab == "redmagicos") View.VISIBLE else View.GONE
        settingsTab.visibility = if (tab == "settings") View.VISIBLE else View.GONE

        animateTabIn(tab)

        headerRef?.text = screenTitles[tab] ?: "Redmagic Tools"
        // Settings is not one of these, so the index stays where it was: that is the tab Back
        // returns to.
        val barIndex = bottomBarTabs.indexOf(tab)
        if (barIndex >= 0) bottomBarSelectedIndex.intValue = barIndex
        settingsBackCallback.isEnabled = tab == "settings"
        isOnSettingsTab.value = tab == "settings"
        showQuickMenu()
        // A new screen starts with the bar out, whatever the last one's scrolling left it as.
        barSettleHandler.removeCallbacks(settleBar)
        barCollapse.settle(collapsed = false)
    }

    /**
     * The order the destinations sit in, which is what decides which way a switch moves.
     *
     * Settings is last, as it is in the bar.
     */
    private val tabOrder = listOf("home", "hardware", "software", "redmagicos", "settings")

    /** Where the last switch left us, so the next one knows its direction. */
    private var lastTabIndex = 0

    /** Slides the newly shown tab in from the side it came from. */
    private fun animateTabIn(tab: String) {
        val index = tabOrder.indexOf(tab)
        if (index < 0) return
        val previous = lastTabIndex
        lastTabIndex = index
        if (index == previous) return

        val view = when (tab) {
            "hardware" -> hardwareTab
            "software" -> softwareTab
            "redmagicos" -> redMagicOsTab
            "settings" -> settingsTab
            else -> homeTab
        }
        val from = if (index > previous) dp(28).toFloat() else -dp(28).toFloat()
        // On Settings' motion intensity springs: Q-bouncy runs past centre and settles back.
        com.elitedarkkaiser.redmagic.ui.MotionPrefs.slideIn(view, from)
    }

    /**
     * Stands in for a hardware tab's real UI while it's gated — M3 Expressive style. Reads
     * rootAvailable/proAvailable directly since it's always (re)built right after they change.
     */
    private fun createRootGateTab(tabLabel: String): LinearLayout {
        val container = scrollTabContainer()

        val gateTitle = if (!proAvailable) "Unsupported device" else "Root access required"
        val gateBody = when {
            !proAvailable && !rootAvailable -> "Needs a RedMagic 10 Pro with root."
            !proAvailable -> "$tabLabel is only supported on the RedMagic 10 Pro."
            else -> "Needs root. Grant it, then recheck from Home."
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(32), dp(24), dp(32))
            background = m3.cardShape(m3.rowSurface, M3.Metrics.groupCorner)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(24) }

            addView(com.elitedarkkaiser.redmagic.ui.ShapeChip(this@MainActivity,
                com.elitedarkkaiser.redmagic.ui.Icons.XMARK, m3.errorContainer, m3.onErrorContainer, 28f,
                com.elitedarkkaiser.redmagic.ui.CardShape.SOFT_BURST), LinearLayout.LayoutParams(dp(64), dp(64)))

            addView(TextView(this@MainActivity).apply {
                text = gateTitle
                gravity = Gravity.CENTER
                m3.styleText(this, M3.Type.titleLarge, m3.onSurface)
                setPadding(0, dp(24), 0, dp(8))
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))

            addView(TextView(this@MainActivity).apply {
                text = gateBody
                gravity = Gravity.CENTER
                m3.styleText(this, M3.Type.bodyMedium, m3.onSurfaceVariant)
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))

            addView(View(this@MainActivity), LinearLayout.LayoutParams(1, dp(24)))

            addView(m3.button(
                "Go to Home", M3.ButtonKind.Tonal, M3.ButtonSize.Medium
            ) { switchTab("home") }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        container.addView(card)
        return container
    }

    // Tab identifiers in the order the glass bar displays/drags across them. RedMagic OS is there
    // only on RedMagic OS.
    private val bottomBarTabs by lazy {
        listOfNotNull("home", "hardware", "software", "redmagicos".takeIf { HardwareController.onRedMagicOs })
    }
    private val screenTitles = mapOf(
        "home" to "Redmagic Tools",
        "hardware" to "Hardware",
        "software" to "Software",
        "redmagicos" to "RedMagic OS",
        "settings" to "Settings"
    )

    /**
     * The large top app bar's title -- headlineLarge -- naming the current screen, on the 16dp
     * keyline the content under it starts from. PageHost titles a page the same way, at the same
     * height, so moving between a tab and a page never moves the title.
     */
    private fun screenHeader(): TextView {
        return TextView(this).apply {
            // Iconify's expanded top app bar title: 32sp SemiBold (titleLarge scaled up).
            m3.styleText(this, M3.Type.headlineLarge, m3.onSurface)
            setPadding(dp(8), dp(4), dp(8), dp(24))
        }
    }
    private val bottomBarSelectedIndex = mutableIntStateOf(0)

    /**
     * True while Settings is the visible tab. Kept apart from [bottomBarSelectedIndex], which goes
     * on saying which tab Back returns to -- read by the bar to mark Settings as the picked tab.
     */
    private val isOnSettingsTab = mutableStateOf(false)

    /**
     * How far the tab bar has folded down to the one bubble it leaves, whichever style of bar it
     * is. The content scroll says where it should be heading, and the bar follows on a spring.
     */
    private val barCollapse = com.elitedarkkaiser.redmagic.ui.glassbar.BarCollapseState()

    /** Which way the content last moved, which decides where the bar settles. */
    private var barScrollingDown = false

    private val barSettleHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Runs once the content has been still for [BAR_SETTLE_DELAY_MS]: a finger lifted, or a fling
     * run out. A bar left part way finishes the way the scroll was going, unless the scroll had
     * barely asked for it, in which case it goes back.
     */
    private val settleBar = Runnable {
        val heading = barCollapse.target
        barCollapse.settle(
            collapsed = if (barScrollingDown) heading > 0.25f else heading > 0.75f
        )
    }

    private fun onContentScrollDelta(deltaPx: Int, scrollY: Int) {
        if (deltaPx == 0) return
        barSettleHandler.removeCallbacks(settleBar)
        // Back at the top there is nothing left to make room for, so the bar comes out.
        if (scrollY <= dp(8)) {
            barCollapse.settle(collapsed = false)
            return
        }
        barScrollingDown = deltaPx > 0
        barCollapse.scrollBy(deltaPx / resources.displayMetrics.density)
        barSettleHandler.postDelayed(settleBar, BAR_SETTLE_DELAY_MS)
    }

    /**
     * Settings options that only affect the glass-bar Compose layer (see glassBarHost) rather
     * than any of this app's hand-drawn Views. Read live by that Compose content instead of the
     * plain ThemePrefs value it used to read once, so toggling either updates the screen
     * immediately.
     */
    private val edgeBlurState = mutableStateOf(true)
    private val backgroundTypeState =
        mutableStateOf(com.elitedarkkaiser.redmagic.ui.backgrounds.BackgroundType.NONE)

    /**
     * Bumped by [refreshTabColors] purely so the glass bar's Compose content (see glassBarHost)
     * recomposes alongside the hand-drawn tabs it rebuilds -- its own colours are plain (non-State)
     * property reads, so without this nothing would tell that Compose tree a Pure Black toggle had
     * changed them, and it would keep showing whatever it first composed with until the next
     * genuine recreate().
     */
    private val appearanceVersion = mutableIntStateOf(0)

    /**
     * True until the first [refreshStatus] pass lands. Home renders "--" placeholders until then,
     * so the loading overlay covers exactly that window and nothing after it: later refreshes
     * update values in place and must not flash the overlay again.
     */
    private val isInitialStatusLoad = mutableStateOf(true)

    /** Which bottom bar is drawn; swapped live from Settings. */
    private val dockedBarState = mutableStateOf(false)

    /** What the loading screen says it is waiting on. */
    private val loadingMessageState = mutableStateOf("Starting up…")

    /**
     * The name of the page open over the tabs, or null when none is.
     *
     * Drives the bottom bar's back mode: while a page is open the bar stops being a tab row and
     * becomes the way out of it, carrying the page's name. Kept by
     * [PageHost][com.elitedarkkaiser.redmagic.ui.PageHost], which is what opens and closes them.
     */
    private val openPageTitleState = mutableStateOf<String?>(null)

    /**
     * Wraps the app's classic-View content in a Compose host so the glass bar can record it into
     * the backdrop layer it samples — the bar only refracts content that lives inside its own
     * Compose tree (see GlassBarScaffold).
     */
    private fun glassBarHost(contentView: View): View {
        return ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                // Read only to subscribe this composition to it -- see appearanceVersion's own
                // doc for why a plain read (the value itself is unused) is what forces the colours
                // below to be recomputed after a Pure Black toggle.
                appearanceVersion.intValue
                val colors = GlassBottomBarColors(
                    background = ComposeColor(bgColor),
                    container = ComposeColor(panelColor),
                    // The vivid accent rather than the plain one: this is the colour that has to
                    // tell a selected tab from two unselected ones, and a tonal primary is too
                    // close to onSurface in a dark palette to do it. See M3.primaryVivid.
                    accent = ComposeColor(m3.primaryVivid),
                    onSurface = ComposeColor(textPrimary),
                    onSurfaceVariant = ComposeColor(textSecondary),
                    // Derived from the resolved surface rather than the night-mode flag, so it
                    // still holds when Material You recolours the theme from the wallpaper.
                    isLightTheme = MaterialColors.isColorLight(bgColor),
                    secondaryAccent = ComposeColor(m3.secondary),
                    tertiaryAccent = ComposeColor(m3.tertiary),
                    // What Dynamic tint colours the glass with: the accent as the theme has it.
                    tintSource = ComposeColor(m3.primary),
                    onButtonOn = ComposeColor(m3.onPrimary)
                )
                GlassBarScaffold(
                    contentView = contentView,
                    backgroundType = backgroundTypeState.value,
                    isBlurEnabled = com.elitedarkkaiser.redmagic.ui.GlassPrefs.on,
                    // Home is the only tab that shows loading placeholders.
                    isLoading = {
                        isInitialStatusLoad.value && bottomBarSelectedIndex.intValue == 0
                    },
                    collapse = barCollapse,
                    onSettings = {
                        // A tab like the others: pressed again from Settings, it stays there.
                        if (!isOnSettingsTab.value) {
                            com.elitedarkkaiser.redmagic.ui.UiSounds.play(
                                this@MainActivity, com.elitedarkkaiser.redmagic.ui.UiSounds.Sound.TAB
                            )
                            com.elitedarkkaiser.redmagic.ui.UiHaptics.perform(
                                window.decorView, com.elitedarkkaiser.redmagic.ui.UiHaptics.Kind.NAV
                            )
                            switchTab("settings")
                        }
                    },
                    isOnSettings = { isOnSettingsTab.value },
                    dockedBar = { dockedBarState.value },
                    edgeBlur = { edgeBlurState.value },
                    loadingMessage = { loadingMessageState.value },
                    effects = { com.elitedarkkaiser.redmagic.ui.GlassPrefs.now },
                    backTitle = { openPageTitleState.value },
                    controls = glassControls,
                    onBack = {
                        com.elitedarkkaiser.redmagic.ui.UiHaptics.perform(
                            window.decorView, com.elitedarkkaiser.redmagic.ui.UiHaptics.Kind.TAP
                        )
                        com.elitedarkkaiser.redmagic.ui.PageHost.popTop(this@MainActivity)
                    },
                    // One per entry in bottomBarTabs, in the same order: onSelected indexes
                    // straight into that list, so a bar with more tabs than the list has walks off
                    // the end of it.
                    tabs = listOfNotNull(
                        GlassBottomBarTab(
                            com.elitedarkkaiser.redmagic.ui.Icons.HOME, "Home"
                        ),
                        GlassBottomBarTab(
                            com.elitedarkkaiser.redmagic.ui.Icons.HARDWARE, "Hardware"
                        ),
                        // laptop-code: the nearest thing the set has to the screen-with-<\/> this
                        // tab was given, and now from the same font as every other icon rather
                        // than the one hand-authored vector it used to need.
                        GlassBottomBarTab(
                            com.elitedarkkaiser.redmagic.ui.Icons.SOFTWARE, "Software"
                        ),
                        GlassBottomBarTab(
                            "", "RedMagic OS", com.elitedarkkaiser.redmagic.ui.glassbar.RedMagicMark
                        ).takeIf { "redmagicos" in bottomBarTabs }
                    ),
                    selectedIndex = { bottomBarSelectedIndex.intValue },
                    onSelected = { index ->
                        // The bar reports its index again when it is moved to the one already
                        // showing; only a real change of tab makes a sound.
                        if (bottomBarSelectedIndex.intValue != index || isOnSettingsTab.value) {
                            com.elitedarkkaiser.redmagic.ui.UiSounds.play(
                                this@MainActivity, com.elitedarkkaiser.redmagic.ui.UiSounds.Sound.TAB
                            )
                            com.elitedarkkaiser.redmagic.ui.UiHaptics.perform(
                                window.decorView, com.elitedarkkaiser.redmagic.ui.UiHaptics.Kind.NAV
                            )
                        }
                        bottomBarSelectedIndex.intValue = index
                        switchTab(bottomBarTabs[index])
                    },
                    colors = colors
                )
            }
        }
    }

    private fun updateManualCurveUiState() {
        setCurveControlsEnabled(!autoFanCurveEnabled)
    }

    private fun refreshStatus(scheduleNext: Boolean = false) {
        val generation = statusLoopGeneration
        val request = readinessRequests.incrementAndGet()
        Thread {
          try {
            // A live check every cycle, not just an OR against the cache — the cache alone would
            // latch "granted" forever the moment it was ever true, even after root is revoked in
            // Magisk/KernelSU later. Keeping the cache in sync (not only ever writing true) makes
            // it a fresh "last known" value again rather than a one-way ratchet.
            if (isInitialStatusLoad.value) {
                runOnUiThread { loadingMessageState.value = "Checking root access…" }
            }
            val rooted = RootShell.hasRoot()
            val isPro = isRedMagic10ProStorage(this)
            if (rooted && isPro) FreshInstallDefaults.initializeDeviceControls(this)
            if (rooted) UninstallCleanup.sync(this)
            setCachedRootAccessStorage(this, rooted)
            val compatModelSummary = deviceScanModelStorage(this)
            // The fan's enable node is not the master switch, and reading it as one is what made
            // the Cooling tab fight itself: setFanLevel(0) writes `0 > fan_enable` as well as the
            // level, so a fan sitting at level 0 -- a perfectly ordinary place for it, and
            // where automatic control parks it below 95F -- reads back as "off". Taken as intent
            // that switched the master off, which stood auto mode down with it.
            val fanReadStartedAt = android.os.SystemClock.uptimeMillis()
            val fan = HardwareController.readFanStatus()
            val fanEnabled = fan.enabled
            val fanLevel = fan.level ?: 0
            val forcedCooling = com.elitedarkkaiser.redmagic.parts.CoolingOverrides.floor > 0
            // Automatic control stops the fan by itself too, and is only on with the fan on.
            val fanIntent = if (forcedCooling) fanPowerEnabled else if (isAutoFanEnabledStorage(this)) true else if (fanLevel > 0) fanEnabled else fanPowerEnabled
            // Kept in sync rather than only ever written true, so the fan being switched off from
            // outside the app (Magic Key, another root tool) is picked up rather than latched past
            // -- but never from a reading a write has already overtaken, or the app persists the
            // state from before the user's own tap and restores it on the next launch.
            if (!forcedCooling && com.elitedarkkaiser.redmagic.parts.CoolingOverrides.floor == 0 && HardwareController.fanStateSettledSince(fanReadStartedAt)) {
                saveFanPowerEnabledStorage(this, fanIntent)
            }
            val rpmRaw = fan.rpm
            val tempF = fan.tempF
            runOnUiThread {
                if (request != readinessRequests.get() || isFinishing || isDestroyed) return@runOnUiThread
                // As read, not evened out over the passes: they are too far apart for that, and it
                // went on showing a speed for minutes after the fan had stopped.
                val rpm = if (!fanEnabled || fan.level == 0) 0
                    else rpmRaw ?: lastDisplayedRpm.takeIf { it >= 0 }

                if (rpm != null) lastDisplayedRpm = rpm
                // For the Hardware tab's cards, which read the poll rather than run their own.
                com.elitedarkkaiser.redmagic.ui.LiveHardware.update(
                    rpm,
                    tempF?.let { TempFormat.formatDisplayTempFromF(it, useFahrenheit) },
                    fanLevel,
                    if (forcedCooling) fanEnabled else fanIntent
                )

                homeStatsRefs?.phone?.let { phone ->
                    phone.showTemperature(tempF, tempF?.let { TempFormat.formatDisplayTempFromF(it, useFahrenheit) } ?: "--")
                    phone.showRpm(rpm)
                    // As below: not from a reading that a change has overtaken.
                    if (HardwareController.fanStateSettledSince(fanReadStartedAt)) {
                        val chosen = com.elitedarkkaiser.redmagic.parts.CoolingOverrides.chosenUnderFloor()
                        phone.showFan(
                            if (forcedCooling) fanEnabled else fanIntent, fanLevel,
                            automatic = isAutoFanEnabledStorage(this) || (chosen != null && chosen < fanLevel)
                        )
                    }
                }

                // Checked again here rather than reused from the worker thread: a write can land
                // in the gap between the read finishing and this reaching the front of the main
                // thread's queue, and it is this assignment -- not the read -- that moves the
                // control. RPM and temperature above are not gated: they are readings in their own
                // right, not a control the app is about to write back to the hardware.
                if (!forcedCooling && com.elitedarkkaiser.redmagic.parts.CoolingOverrides.floor == 0 && HardwareController.fanStateSettledSince(fanReadStartedAt)) {
                    syncFanLevel(fanLevel)
                    // A level set by hand is saved nowhere, so the notification
                    // is told what the fan was found at. Free when it has not changed.
                    QuickControls.onFanObserved(this, fanLevel)

                    if (::fanPowerSwitch.isInitialized) {
                        fanPowerEnabled = fanIntent
                        setFanPowerChecked(fanIntent)
                        applyFanEnabledState(fanIntent)
                    }
                }

                // While something else holds the fan up, the level underneath is the one chosen.
                if (forcedCooling) com.elitedarkkaiser.redmagic.parts.CoolingOverrides.chosenUnderFloor()?.let(syncFanLevel)

                pageControls.sync()
                applyHeroState(rooted, isPro)
                updateDeviceCompatUi(isPro, compatModelSummary, rooted)
                setGateState(rooted, isPro)

                // Set after the values above are on screen, so the overlay only starts fading
                // once there is real content behind it to fade onto.
                isInitialStatusLoad.value = false
            }
          } finally {
            // From the end of the pass, so the interval is a gap between passes rather than a
            // schedule they can fall behind. Only for the loop's own pass, and only while it is
            // still the current loop.
            if (scheduleNext) {
                statusRefreshHandler.post {
                    if (generation == statusLoopGeneration) {
                        statusRefreshHandler.postDelayed(
                            statusRefreshRunnable, statusRefreshIntervalMs.toLong()
                        )
                    }
                }
            }
          }
        }.start()
    }

    /** Re-scans device model/root state on demand (the line under the phone's name on Home). */
    private fun recheckDeviceCompatibility() {
        homeStatsRefs?.compat?.beginCheck()
        val request = readinessRequests.incrementAndGet()
        Thread {
            val report = DeviceCapabilityScanner.scan()
            saveDeviceCapabilityReportStorage(this, report)
            val rooted = RootShell.hasRoot()
            if (rooted && report.isRedMagic10Pro) FreshInstallDefaults.initializeDeviceControls(this)
            setCachedRootAccessStorage(this, rooted)

            runOnUiThread {
                if (request != readinessRequests.get() || isFinishing || isDestroyed) return@runOnUiThread
                updateDeviceCompatUi(report.isRedMagic10Pro, deviceScanModelStorage(this), rooted)
                applyHeroState(rooted, report.isRedMagic10Pro)
                setGateState(rooted, report.isRedMagic10Pro)
            }
        }.start()
    }

    private fun updateDeviceCompatUi(isPro: Boolean, modelSummary: String, rooted: Boolean) {
        // Device and root results from one live check are applied together.
        val compat = homeStatsRefs?.compat ?: return
        compat.applyStatus(isPro, if (isPro) "RedMagic 10 Pro" else modelSummary, rooted)
    }

    /**
     * Tracks whether hardware tabs should be gated, re-applying the gate immediately if root or
     * the RedMagic 10 Pro check is lost or regained while the user is already on a non-Home tab.
     */
    private fun setGateState(rooted: Boolean, isPro: Boolean) {
        val changed = rooted != rootAvailable || isPro != proAvailable
        val rootJustGranted = rooted && (!rootCheckedThisLaunch || !rootAvailable)
        rootCheckedThisLaunch = true
        rootAvailable = rooted
        proAvailable = isPro
        if (rootJustGranted) {
            refreshCpuStats()
            refreshMemoryStats()
        }
        if (changed && currentTab != "home") switchTab(currentTab)
        showQuickMenu()
    }

    /** A tab's content column. The tabs share MainUiLauncher's scroller, so this one does not scroll. */
    private fun scrollTabContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    /**
     * Home's Processor card, on its own poll.
     *
     * CPU load is null until two reads have happened -- it is a delta -- so the first pass after
     * launch shows "--" for usage while the rest of the card is already live.
     */
    private fun refreshCpuStats() {
        if (homeStatsRefs == null || !rootCheckedThisLaunch || !rootAvailable) return
        Thread {
            val cpu = SystemStats.readCpu()
            runOnUiThread {
                val refs = homeStatsRefs ?: return@runOnUiThread

                refs.cpuUsageValue.text = cpu.usagePercent?.let { "$it%" } ?: "--"
                // Only real readings: the first pass has no previous sample to difference against
                // and returns null, and feeding that in as a zero would draw a trough that never
                // happened.
                cpu.usagePercent?.let { refs.cpuSparkline.push(it / 100f) }
                refs.cpuDetail.text = listOfNotNull(
                    cpu.soc.takeIf { it != "Unknown" },
                    "${cpu.cores} cores",
                    cpu.arch,
                    cpu.governor
                ).joinToString(" · ")

                // Rebuilt rather than updated in place: the cluster count is fixed once the kernel
                // is up, but the first pass is what discovers it, so there is nothing to update on
                // that one.
                if (refs.cpuClusters.childCount != cpu.clusters.size) {
                    refs.cpuClusters.removeAllViews()
                    cpu.clusters.forEachIndexed { index, cluster ->
                        refs.cpuClusters.addView(
                            com.elitedarkkaiser.redmagic.ui.HomeTabUi.clusterRow(this, m3, index, cluster)
                        )
                    }
                } else {
                    cpu.clusters.forEachIndexed { index, cluster ->
                        val row = refs.cpuClusters.getChildAt(index) as? LinearLayout
                            ?: return@forEachIndexed
                        com.elitedarkkaiser.redmagic.ui.HomeTabUi.updateClusterRow(row, cluster)
                    }
                }
            }
        }.start()
    }

    /** Home's Memory card, on its own poll. */
    private fun refreshMemoryStats() {
        if (homeStatsRefs == null || !rootCheckedThisLaunch || !rootAvailable) return
        Thread {
            val memory = SystemStats.readMemory(this)
            runOnUiThread {
                val refs = homeStatsRefs ?: return@runOnUiThread

                refs.ramValue.text = "${memory.usedPercent}%"
                val used = SystemStats.formatBytes(memory.usedBytes)
                val total = SystemStats.formatBytes(memory.totalBytes)
                refs.ramDetail.text = "$used\nof $total"
                refs.ramRowValue.text = "$used / $total · ${memory.usedPercent}%"
                refs.ramRowBar.setPercent(memory.usedPercent)

                refs.swapValue.text = if (memory.swapTotalBytes <= 0L) {
                    "Not configured"
                } else {
                    "${SystemStats.formatBytes(memory.swapUsedBytes)} / " +
                        "${SystemStats.formatBytes(memory.swapTotalBytes)} · " +
                        "${memory.swapUsedPercent}%"
                }
                refs.swapBar.setPercent(memory.swapUsedPercent)
            }
        }.start()
    }

    /**
     * Shows or hides Home's readings as root and device compatibility change.
     *
     * Temperature and fan speed are read from sysfs nodes that need root, and are specific to this
     * phone -- without both there is nothing behind them, so they go rather than sit there reading
     * "--". The System status card uses the same facts; it is told them by
     * [updateDeviceCompatUi] rather than here, so there is one path in.
     */
    private fun applyHeroState(rooted: Boolean, isPro: Boolean) {
        homeStatsRefs?.setAvailability?.invoke(rooted, isPro)
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

}

/** How long the content has to be still before a bar left part way is sent to one end. */
private const val BAR_SETTLE_DELAY_MS = 90L
