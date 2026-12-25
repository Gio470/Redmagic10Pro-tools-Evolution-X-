package com.elitedarkkaiser.redmagic.gametrigger

import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.view.Display
import androidx.core.content.ContextCompat
import com.elitedarkkaiser.redmagic.AppNotice
import com.elitedarkkaiser.redmagic.PermissionActions
import com.elitedarkkaiser.redmagic.crosshair.ScreensUp
import java.util.concurrent.Executors

/** Native mapping uses root foreground detection even when Android unbinds accessibility. */
class TriggerRuntimeService : Service() {
    data class Playing(val packageName: String, val game: String, val orientation: NativeTgkOrientation)

    private val main = Handler(Looper.getMainLooper())
    private var hint: String? = null
    private var hintAt = 0L
    private val monitor = TriggerForeground(main) { reconcile() }
    private val screens = ScreensUp()
    private val looker = Executors.newSingleThreadExecutor()
    private var looking = false

    /** The apps that have a screen up. Null where that cannot be told. */
    private var appsUp: Set<String>? = null
    private val tick = object : Runnable {
        override fun run() {
            if (!wanted(this@TriggerRuntimeService)) { AppNotice.end(this@TriggerRuntimeService); return }
            look()
            reconcile()
            main.postDelayed(this, 1_000L)
        }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                hint = null
                monitor.stop()
                // An open editor stays, hidden, with what has been placed so far.
                GameTrigger.foregroundUnavailable(this@TriggerRuntimeService)
            } else reconcile()
        }
    }
    private val display = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) {
            if (id == Display.DEFAULT_DISPLAY) GameTrigger.onConfigurationChanged(this@TriggerRuntimeService)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        startFailure = null
        if (!AppNotice.hold(this)) {
            instance = null
            startFailure = "Android refused it in the background"
            return
        }
        ContextCompat.registerReceiver(this, screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        getSystemService(DisplayManager::class.java).registerDisplayListener(display, main)
        GameTrigger.recover(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (instance !== this) return START_NOT_STICKY
        if (!wanted(this)) { AppNotice.end(this); return START_NOT_STICKY }
        main.removeCallbacks(tick)
        main.post(tick)
        return START_STICKY
    }

    private fun mapped(): Set<String> = NativeTgkStorage.readProfiles(this)
        .filter { it.enabled && it.hasAnyCompleteMapping() }.mapTo(HashSet()) { it.packageName }

    private fun look() {
        if (looking || !monitorAllowed()) return
        // Android tells of this profile's apps only, and a game may be a clone or in a work profile.
        if (!PermissionActions.hasUsageStatsPermission(this) ||
            getSystemService(UserManager::class.java).userProfiles.size > 1) { appsUp = null; return }
        looking = true
        looker.execute {
            val up = runCatching { screens.look(this) }.getOrNull()
            main.post {
                looking = false
                if (instance !== this) return@post
                if (up != appsUp) { appsUp = up; reconcile() }
            }
        }
    }

    private fun monitorAllowed() = getSystemService(PowerManager::class.java)?.isInteractive == true

    private fun reconcile() {
        if (!monitorAllowed()) {
            monitor.stop()
            return
        }
        val recentHint = hint?.takeIf { SystemClock.elapsedRealtime() - hintAt in 0L..2_500L }
        // A root shell each second, so only while a mapped game may be the one in front.
        val games = mapped()
        val up = appsUp
        val useful = TriggerEditorService.isEditing() ||
            games.isNotEmpty() && (up == null || games.any { it in up } || recentHint in games)
        if (useful) monitor.start() else monitor.stop()
        val root = monitor.current()
        val pkg = if (useful) root ?: recentHint else null
        val orientation = GameTrigger.currentOrientation(this)
        val profile = pkg?.let { NativeTgkStorage.getProfile(this, it) }?.takeIf {
            NativeTgkStorage.enabled(this) && it.enabled && it.hasCompleteMapping(orientation) && !TriggerEditorService.isEditing()
        }
        val now = profile?.let { Playing(it.packageName, it.appLabel, orientation) }
        if (now != playing) {
            playing = now
            AppNotice.refresh(this)
        }
        if (pkg != null) GameTrigger.onForeground(this, pkg,
            if (root != null) "Root top-resumed activity" else "Accessibility windows")
        else GameTrigger.foregroundUnavailable(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        GameTrigger.onConfigurationChanged(this)
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        // Refused by Android, before any of what follows was set up.
        if (instance !== this) { looker.shutdown(); super.onDestroy(); return }
        instance = null
        main.removeCallbacksAndMessages(null)
        monitor.stop()
        unregisterReceiver(screen)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(display)
        GameTrigger.stop(this)
        GameTrigger.shutdownHelper()
        looker.shutdown()
        playing = null
        AppNotice.released(this)
        super.onDestroy()
    }

    companion object {
        @Volatile private var instance: TriggerRuntimeService? = null
        @Volatile private var startFailure: String? = null
        fun isRunning() = instance != null

        /** The mapped game that is in front, and the way up it is, or null. */
        @Volatile var playing: Playing? = null
            private set

        /** For the notification's button: places the targets of [playing] over it, from inside the game. */
        fun editIntent(context: Context, playing: Playing): PendingIntent = PendingIntent.getForegroundService(context, 243,
            Intent(context, TriggerEditorService::class.java).putExtra("package", playing.packageName)
                .putExtra("orientation", playing.orientation.name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        private fun wanted(context: Context) = NativeTgkStorage.enabled(context) || TriggerEditorService.isEditing()
        fun sync(context: Context) {
            if (!wanted(context)) {
                AppNotice.stop(context, TriggerRuntimeService::class.java)
                return
            }
            if (isRunning()) return
            runCatching { AppNotice.start(context, TriggerRuntimeService::class.java) }
                .onFailure { startFailure = it.message ?: it.javaClass.simpleName }
        }
        fun accessibilityHint(context: Context, pkg: String) {
            sync(context)
            instance?.let { runtime -> runtime.main.post {
                // The lock screen and its keyboard are not what an open editor was left for.
                if (runtime.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return@post
                runtime.hint = pkg
                runtime.hintAt = SystemClock.elapsedRealtime()
                runtime.reconcile()
            } }
        }
        fun diagnostics() = "Mapping runtime: " + if (isRunning()) "running (root; accessibility optional)"
            else "stopped" + (startFailure?.let { "; $it" } ?: "")
    }
}

