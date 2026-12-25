package com.elitedarkkaiser.redmagic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.elitedarkkaiser.redmagic.parts.PartsService
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneLive
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger

/**
 * The app's one notification. Every service that has to show one shows this, all under the same id,
 * and it carries the quick controls: see [QuickControls] for what can be set from it and
 * [NoticeLook] for how it is drawn.
 *
 * It is up while any of those services runs, and all the time if the user has asked for that. No
 * service writes in it. Each keeps what it is doing where it can be read, and asks for a [refresh]
 * when that changes; what is shown is put together here from all of them, on a thread of its own.
 */
internal object AppNotice {
    private const val TAG = "RedmagicNotice"
    private const val CHANNEL = "quick_controls"
    private const val ID = 4701

    /** From when each service had a notification to itself. */
    private val OLD_CHANNELS = listOf(
        "auto_fan_service_channel", "fan_led_service_channel", "background_features", "magic_key_root",
        "device_parts", "game_trigger_editor", "game_trigger_runtime", "crosshair"
    )

    /** How long a run of changes is gathered for before they are drawn. */
    private const val SETTLE_MS = 250L

    /** Android drops what is posted faster than five times a second, and the last one with it. */
    private const val GAP_MS = 220L

    /** Long enough for Android to have put this up for a service, or taken it down with the last one. */
    private const val GONE_MS = 700L

    /** How long the reason something could not be done is shown for. */
    private const val PROBLEM_MS = 20_000L

    /** The services it is up for. */
    private val holders = CopyOnWriteArraySet<Service>()

    /**
     * The services that have been asked for and have not shown it yet, and whether they are to stop
     * again once they have. Android ends the app if one is stopped before that.
     */
    private val starting = HashMap<Class<*>, Boolean>()

    private val pen by lazy { Handler(HandlerThread("notice").apply { start() }.looper) }
    private val asking = Any()

    /** When it is next to be drawn, or [NEVER]. Under [asking]. */
    private var due = NEVER
    private const val NEVER = Long.MAX_VALUE

    /** Counts what makes it have to be drawn whether or not it would look the same. */
    private val changes = AtomicInteger(1)

    // Only on the pen's thread.
    private var drawnChange = 0
    private var drawnState: NoticeState? = null
    private var postedAt = 0L

    /** The last one drawn, for a service that starts while it is up. */
    @Volatile private var last: Notification? = null

    @Volatile private var problem: String? = null
    @Volatile private var problemUntil = 0L

    /** The phone's temperature by automatic fan control, and by the device controls, in Celsius. */
    @Volatile private var fanTemperature: Float? = null
    @Volatile private var skinTemperature: Float? = null

    /** The temperature has changed since it was last drawn for it. */
    @Volatile private var unseen = false

    /** How fast the fan was last seen to be set, to tell when that has changed. */
    @Volatile private var seenFan = -1

    // Kept in a field so that it is one and the same each time.
    private var fanWatcher: Runnable? = null

    /** Once, as the app starts. Puts it back up if it is wanted: ending the app may have taken it down. */
    fun start(c: Context) {
        val app = c.applicationContext
        // Before any service is up: a channel in use cannot be deleted.
        app.getSystemService(NotificationManager::class.java)?.let { manager ->
            OLD_CHANNELS.forEach { runCatching { manager.deleteNotificationChannel(it) } }
        }
        fanWatcher = Runnable {
            // The lights and the fan's speed are told of here too, and many times a minute.
            val now = PhoneLive.fanNow ?: -1
            if (now != seenFan) {
                seenFan = now
                refresh(app)
            }
        }.also(PhoneLive::watch)
        refresh(app)
    }

    // ---- For the services ----------------------------------------------------------------------

    /** Starts a service that calls [hold]. Throws if Android refuses to. */
    fun start(c: Context, kind: Class<out Service>, with: Intent = Intent(c, kind)) {
        synchronized(starting) { if (kind in starting || holders.none { it.javaClass == kind }) starting[kind] = false }
        try {
            c.startForegroundService(with)
        } catch (e: RuntimeException) {
            synchronized(starting) { starting -= kind }
            throw e
        }
    }

    /**
     * Shows it for [service], which Android wants of one within seconds of starting it: call from
     * onCreate. False if Android refused, as it can for one it brings back by itself while the app
     * is out of sight, and then [service] has been told to stop.
     */
    fun hold(service: Service, stopIfRefused: Boolean = true): Boolean {
        val app = service.applicationContext
        holders += service
        val shown = runCatching {
            channel(app)
            // At once, and so whatever there is. The right one follows.
            service.startForeground(ID, last ?: NoticeLook.plain(app, CHANNEL))
        }.onFailure { Log.w(TAG, "${service.javaClass.simpleName} may not run in the background", it) }.isSuccess
        val unwanted = synchronized(starting) { starting.remove(service.javaClass) } == true
        if (shown) {
            // Which has also brought it back if it had been swiped away.
            QuickControls.setDismissed(app, false)
            redraw(app)
            // Android puts up what it was given in its own time, which can be after the next one.
            pen.postDelayed({ redraw(app) }, GONE_MS)
            if (unwanted) end(service)
        } else {
            holders -= service
            if (stopIfRefused || unwanted) service.stopSelf()
        }
        return shown
    }

    /** Ends [service] from inside it. */
    fun end(service: Service) {
        letGo(service)
        service.stopSelf()
    }

    /** Ends the service of this kind, if it is running. */
    fun stop(c: Context, kind: Class<out Service>) {
        synchronized(starting) {
            if (kind in starting) {
                starting[kind] = true
                return
            }
        }
        holders.firstOrNull { it.javaClass == kind }?.let(::letGo)
        c.stopService(Intent(c, kind))
    }

    /** Call from onDestroy, however the service came to be stopped. */
    fun released(service: Service) {
        holders -= service
        redraw(service.applicationContext)
        // Stopped by something other than the two above, it may have taken this down with it, which
        // Android gets round to a moment later.
        if (holders.isEmpty()) bringBack(service.applicationContext, GONE_MS)
    }

    /**
     * Has the notification outlast [service] where it is to stay up: Android takes it down with the
     * last service it belongs to, and it would go from under the finger that switched that off.
     */
    private fun letGo(service: Service) {
        if (!holders.remove(service) || holders.isNotEmpty() || !QuickControls.enabled(service)) return
        runCatching { service.stopForeground(Service.STOP_FOREGROUND_DETACH) }
    }

    /** What automatic fan control has just read, or null once it no longer looks. */
    fun fanTemperature(c: Context, celsius: Float?) = readings(c) { fanTemperature = celsius }

    /** The same from the device controls, for while automatic fan control is off. */
    fun skinTemperature(c: Context, celsius: Float?) = readings(c) { skinTemperature = celsius }

    private inline fun readings(c: Context, change: () -> Unit) {
        val before = temperature(c)
        change()
        if (temperature(c) != before) unseen = true
        // With the screen off there is nobody to see it, and both look again when it comes on.
        if (unseen && HardwareScreenPolicy.isScreenInteractive(c)) {
            unseen = false
            refresh(c)
        }
    }

    /** The phone's temperature as the app shows it, or null while nothing is measuring it. */
    fun temperature(c: Context): String? {
        // Asked of the services too: a reading can land as the one that took it goes.
        val celsius = fanTemperature.takeIf { AutoFanService.running }
            ?: skinTemperature.takeIf { holders.any { it is PartsService } } ?: return null
        return TempFormat.formatDisplayTempFromF(celsius * 9f / 5f + 32f, isUseFahrenheitStorage(c)).replace("°", " °")
    }

    // ---- For what is shown ---------------------------------------------------------------------

    /**
     * Draws it again if what it shows has changed. Safe to call for any change at all, and from any
     * thread: a run of calls becomes one redraw, and one that would look the same is not posted.
     * Does not bring back a notification that was swiped away.
     */
    fun refresh(c: Context) = ask(c.applicationContext, SETTLE_MS)

    /**
     * For the moments the user would expect it back: the app being opened, the phone starting, the
     * setting changing. Those also bring it back after it has been swiped away.
     */
    fun sync(c: Context) {
        val app = c.applicationContext
        QuickControls.setDismissed(app, false)
        bringBack(app, 0L)
        refresh(app)
    }

    /** A tap on it has been seen to. [why] says why not, if it could not be. */
    fun answered(c: Context, why: String?) {
        val app = c.applicationContext
        problem = why
        problemUntil = SystemClock.uptimeMillis() + PROBLEM_MS
        // Now, and whatever it looks like: somebody is waiting to see something happen.
        changes.incrementAndGet()
        ask(app, 0L)
        if (why != null) pen.postDelayed({ ask(app, 0L) }, PROBLEM_MS + 50L)
    }

    /** What went wrong with the last tap, for a while after it. */
    fun problem(): String? = problem?.takeIf { it.isNotBlank() && SystemClock.uptimeMillis() < problemUntil }

    /** The user swiped it away. It stays away until [sync], or until another service starts. */
    fun onDismissed(c: Context) {
        val app = c.applicationContext
        QuickControls.setDismissed(app, true)
        // One posted before word of the swipe got here has put it back up, and it has to go on
        // showing what is so.
        pen.postDelayed({
            if (QuickControls.dismissed(app) && isUp(app) == true) {
                QuickControls.setDismissed(app, false)
                redraw(app)
            }
        }, SETTLE_MS)
    }

    private fun redraw(app: Context) {
        changes.incrementAndGet()
        refresh(app)
    }

    /** Draws it whatever it looks like if it is not up, a while from now. */
    private fun bringBack(app: Context, delay: Long) {
        pen.postDelayed({ if (isUp(app) == false) redraw(app) }, delay)
    }

    /** Whether it is up now, or null if Android does not say. */
    private fun isUp(app: Context): Boolean? = runCatching {
        app.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == ID }
    }.getOrNull()

    /** Has it drawn within [delay]. Something that is to be drawn sooner takes this along. */
    private fun ask(app: Context, delay: Long) {
        synchronized(asking) {
            val at = SystemClock.uptimeMillis() + delay
            if (due <= at) return
            due = at
            pen.removeCallbacksAndMessages(asking)
            pen.postAtTime({ draw(app) }, asking, at)
        }
    }

    private fun draw(app: Context) {
        synchronized(asking) { due = NEVER }
        runCatching {
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            val state = NoticeState.read(app)
            // Up for a service, or because it is to stay up and has something to offer.
            val wanted = holders.isNotEmpty() || QuickControls.enabled(app) && !state.empty
            if (!wanted || !manager.areNotificationsEnabled()) {
                // Android ignores this for as long as a service still has it.
                manager.cancel(ID)
                drawnState = null
                last = null
                return
            }
            if (QuickControls.dismissed(app)) return
            val change = changes.get()
            if (change == drawnChange && state == drawnState) return
            val wait = postedAt + GAP_MS - SystemClock.uptimeMillis()
            if (wait > 0L) return ask(app, wait)

            channel(app)
            val notification = runCatching { NoticeLook.full(app, CHANNEL, state) }.getOrElse {
                Log.w(TAG, "The notification could not be drawn", it)
                NoticeLook.plain(app, CHANNEL, state)
            }
            manager.notify(ID, notification)
            last = notification
            postedAt = SystemClock.uptimeMillis()
            drawnState = state
            drawnChange = change
        }.onFailure { Log.w(TAG, "The notification could not be posted", it) }
    }

    /** Ahead of anything that is posted in it: Android ends an app whose service names one there is not. */
    private fun channel(c: Context) {
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Redmagic Tools", NotificationManager.IMPORTANCE_LOW).apply {
                description = "What the app is doing, and its quick controls"
                setShowBadge(false)
            }
        )
    }
}
