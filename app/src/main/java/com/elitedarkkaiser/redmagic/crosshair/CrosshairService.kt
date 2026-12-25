package com.elitedarkkaiser.redmagic.crosshair

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.elitedarkkaiser.redmagic.AppNotice
import com.elitedarkkaiser.redmagic.gametrigger.TriggerDisplay
import com.elitedarkkaiser.redmagic.gametrigger.TriggerDisplayState
import com.elitedarkkaiser.redmagic.ui.Icons
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Keeps the crosshair over the chosen games. It is a window of its own, which touches go through,
 * drawn once and then left alone: nothing here runs with the game's frames.
 */
class CrosshairService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler
    private val screens = ScreensUp()

    private val overlay by lazy { TriggerDisplay.windowContext(this) }
    private val windows by lazy { overlay.getSystemService(WindowManager::class.java) }

    /** The game that is up, or null. */
    private var game: String? = null

    /** Hidden with the button or from the notification, until it is asked for or the game is left. */
    private var hidden = false
    private var screenOn = true
    private var mark: CrosshairView? = null
    private var button: TextView? = null
    private var dragging = false

    /** The screen the button was last placed on. */
    private var buttonScreen: TriggerDisplayState? = null

    @Volatile private var looking = false

    private val look = object : Runnable {
        override fun run() {
            val games = Crosshair.games(this@CrosshairService)
            val up = runCatching { screens.look(this@CrosshairService) }.getOrDefault(emptySet())
            val found = up.firstOrNull { it in games }
            main.post { if (looking) gameSeen(found) }
            // Stopped while it looked, it must not start itself over.
            if (looking) worker.postDelayed(this, LOOK_MS)
        }
    }

    // Kept in a field: the preferences hold their listeners weakly.
    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> update() }

    /** Permission given, or taken back, in Android's settings. */
    private val access = AppOpsManager.OnOpChangedListener { _, _ -> main.post { update() } }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action == Intent.ACTION_SCREEN_ON
            update()
        }
    }

    private val turned = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) {
            // Also sent for a new refresh rate, which moves nothing.
            if (id != Display.DEFAULT_DISPLAY || button == null) return
            placeButton()
            // The window's own idea of the screen can follow a moment later.
            main.removeCallbacks(settle)
            main.postDelayed(settle, 400L)
        }
    }
    private val settle = Runnable { placeButton() }

    override fun onCreate() {
        super.onCreate()
        if (!AppNotice.hold(this)) return
        status = STARTING
        instance = this
        thread = HandlerThread("crosshair").apply { start() }
        worker = Handler(thread.looper)
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        Crosshair.prefs(this).registerOnSharedPreferenceChangeListener(changed)
        ContextCompat.registerReceiver(this, screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        getSystemService(DisplayManager::class.java).registerDisplayListener(turned, main)
        getSystemService(AppOpsManager::class.java).run {
            startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, access)
            startWatchingMode(AppOpsManager.OPSTR_GET_USAGE_STATS, packageName, access)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!::thread.isInitialized) return START_NOT_STICKY
        when (intent?.action) {
            TURN_OFF -> Crosshair.setEnabled(this, false)
            TOGGLE -> hidden = !hidden
        }
        if (!Crosshair.enabled(this)) { AppNotice.end(this); return START_NOT_STICKY }
        update()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        // Refused by Android, before any of what follows was set up.
        if (!::thread.isInitialized) { super.onDestroy(); return }
        instance = null
        looking = false
        Crosshair.prefs(this).unregisterOnSharedPreferenceChangeListener(changed)
        runCatching { unregisterReceiver(screen) }
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(turned)
        getSystemService(AppOpsManager::class.java).stopWatchingMode(access)
        main.removeCallbacksAndMessages(null)
        thread.quitSafely()
        removeMark()
        removeButton()
        status = null
        AppNotice.released(this)
        super.onDestroy()
    }

    /** Looks for a game only while there is somebody to see it, and one is called for. */
    private fun setLooking(on: Boolean) {
        if (looking == on) return
        looking = on
        worker.removeCallbacks(look)
        if (on) worker.post(look) else game = null
    }

    private fun gameSeen(found: String?) {
        if (found == game) return
        game = found
        hidden = false
        update()
    }

    private fun update() {
        if (instance !== this || !Crosshair.enabled(this)) return
        val everywhere = Crosshair.everywhere(this)
        setLooking(screenOn && !everywhere)
        val allowed = Settings.canDrawOverlays(this)
        val wanted = allowed && screenOn && (everywhere || game != null)
        if (!wanted && !everywhere) hidden = false
        // Without its button there would be little left to bring it back with.
        if (button != null && !Crosshair.button(this)) hidden = false
        if (wanted && !hidden) showMark() else removeMark()
        if (wanted && Crosshair.button(this)) showButton() else removeButton()
        val now = when {
            !allowed || !Crosshair.hasAccess(this) -> NO_ACCESS
            wanted && hidden -> HIDDEN
            wanted -> SHOWING
            Crosshair.games(this).isEmpty() -> "No games yet"
            else -> "Waiting for a game"
        }
        if (now != status) {
            status = now
            AppNotice.refresh(this)
        }
    }

    // ---- the windows -------------------------------------------------------------------------

    private fun params(side: Int, flags: Int) = WindowManager.LayoutParams(side, side,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT).apply {
        // The whole panel, as a game has it, and not what the bars and the camera leave.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun showMark() {
        val looks = Crosshair.look(this)
        val existing = mark
        val view = existing ?: CrosshairView(overlay, looks).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        view.look = looks
        val (x, y) = Crosshair.shift(this)
        val place = params(view.side, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
            title = "Crosshair"
            gravity = Gravity.CENTER
            this.x = x
            this.y = y
            alpha = (looks.opacity / 100f).coerceAtMost(touchableOpacity())
        }
        if (existing != null) runCatching { windows.updateViewLayout(view, place) }
        else runCatching { windows.addView(view, place) }.onSuccess { mark = view }
            .onFailure { android.util.Log.w(TAG, "The crosshair could not be shown", it) }
    }

    private fun removeMark() {
        mark?.let { runCatching { windows.removeViewImmediate(it) } }
        mark = null
    }

    /** See [Crosshair.MAX_OPACITY]. */
    private fun touchableOpacity(): Float = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch ?: DEFAULT_TOUCHABLE
    else 1f

    @SuppressLint("ClickableViewAccessibility")
    private fun showButton() {
        val existing = button
        if (existing != null) { drawButton(existing); return }
        val view = TextView(overlay).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            textSize = 17f
            typeface = Icons.typeface(this@CrosshairService)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(150, 20, 20, 24))
                setStroke(dp(1), Color.argb(90, 255, 255, 255))
            }
            setOnClickListener { hidden = !hidden; update() }
        }
        drawButton(view)
        // At the edge of the screen, dragging it would otherwise be Android's back gesture.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
        }
        val place = buttonPlace()
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        view.setOnTouchListener { v, event ->
            val now = v.layoutParams as WindowManager.LayoutParams
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY; startX = now.x; startY = now.y; dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) dragging = true
                    if (dragging) {
                        val (roomX, roomY) = buttonRoom()
                        now.x = (startX + dx).roundToInt().coerceIn(0, roomX)
                        now.y = (startY + dy).roundToInt().coerceIn(0, roomY)
                        runCatching { windows.updateViewLayout(v, now) }
                    }
                }
                MotionEvent.ACTION_UP -> if (dragging) saveButton(now) else v.performClick()
                MotionEvent.ACTION_CANCEL -> if (dragging) saveButton(now)
            }
            true
        }
        runCatching { windows.addView(view, place) }.onSuccess { button = view }
            .onFailure { android.util.Log.w(TAG, "The hide button could not be shown", it) }
    }

    private fun drawButton(view: TextView) {
        view.text = if (hidden) Icons.HIDE else Icons.TARGET
        view.setTextColor(Color.argb(if (hidden) 150 else 230, 255, 255, 255))
        view.contentDescription = if (hidden) "Show crosshair" else "Hide crosshair"
    }

    private fun saveButton(at: WindowManager.LayoutParams) {
        dragging = false
        val (roomX, roomY) = buttonRoom()
        Crosshair.setButtonAt(this, at.x / roomX.toFloat(), at.y / roomY.toFloat())
    }

    private fun buttonRoom(): Pair<Int, Int> {
        val screen = TriggerDisplay.read(this)
        return (screen.width - dp(BUTTON_DP)).coerceAtLeast(1) to (screen.height - dp(BUTTON_DP)).coerceAtLeast(1)
    }

    private fun buttonPlace() = params(dp(BUTTON_DP), WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_SPLIT_TOUCH).apply {
        title = "Crosshair button"
        buttonScreen = TriggerDisplay.read(this@CrosshairService)
        gravity = Gravity.TOP or Gravity.START
        val (roomX, roomY) = buttonRoom()
        val (partX, partY) = Crosshair.buttonAt(this@CrosshairService)
        x = (roomX * partX).roundToInt()
        y = (roomY * partY).roundToInt()
    }

    /** Puts the button back in its place on a screen that has been turned, unless a finger has it. */
    private fun placeButton() {
        val view = button ?: return
        val screen = TriggerDisplay.read(this)
        if (dragging || screen == buttonScreen) return
        runCatching { windows.updateViewLayout(view, buttonPlace()) }
    }

    private fun removeButton() {
        button?.let { runCatching { windows.removeViewImmediate(it) } }
        button = null
        dragging = false
    }

    private fun dp(value: Int) = (value * overlay.resources.displayMetrics.density).roundToInt()

    companion object {
        private const val TAG = "RedmagicCrosshair"
        private const val TOGGLE = "toggle"
        private const val TURN_OFF = "turn_off"
        private const val LOOK_MS = 1_500L
        private const val BUTTON_DP = 40
        private const val DEFAULT_TOUCHABLE = 0.8f

        private var instance: CrosshairService? = null

        /** What it is doing, in a word or two, or null while it is not running. */
        @Volatile var status: String? = null
            private set

        /** The two of those for while there is something to hide or to show again, and what is wrong. */
        const val SHOWING = "On screen"
        const val HIDDEN = "Hidden"
        const val NO_ACCESS = "Needs permission"
        private const val STARTING = "Starting"

        /** For the notification's buttons: hides it or shows it again, and turns it off. */
        fun toggleIntent(context: Context) = asks(context, 1, TOGGLE)
        fun offIntent(context: Context) = asks(context, 2, TURN_OFF)

        private fun asks(context: Context, code: Int, what: String) = PendingIntent.getService(context, code,
            Intent(context, CrosshairService::class.java).setAction(what),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        /** Brings it up where it is switched on, or takes it down. Never throws. */
        fun sync(context: Context) {
            if (!Crosshair.enabled(context)) { instance?.let(AppNotice::end); return }
            if (instance != null) { refresh(); return }
            runCatching { AppNotice.start(context, CrosshairService::class.java) }
                .onFailure { android.util.Log.w(TAG, "The crosshair could not be started", it) }
        }

        /** Looks again now: something outside its own settings has changed. */
        fun refresh() { instance?.update() }
    }
}
