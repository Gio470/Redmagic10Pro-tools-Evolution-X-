package com.elitedarkkaiser.redmagic.ui.phone3d

import android.content.Context
import com.elitedarkkaiser.redmagic.FanLedCycle
import com.elitedarkkaiser.redmagic.savedFanLedStateStorage
import com.elitedarkkaiser.redmagic.savedLogoLedStateStorage
import com.elitedarkkaiser.redmagic.savedShoulderLedStateStorage
import com.elitedarkkaiser.redmagic.state.LedState
import com.elitedarkkaiser.redmagic.ui.ThemePrefs
import java.util.concurrent.CopyOnWriteArraySet

/**
 * What the phone's fan and lights were last told to do, and where its Magic Key is, for the 3D
 * model to show.
 *
 * HardwareController notes every write that reaches the hardware here, whichever feature asked for
 * it, and the status poll adds what it reads back from the fan. Until either has spoken for a
 * light, [seed] fills it in from what was last saved. MagicKeyService says where the key is while
 * it is listening to it.
 */
internal object PhoneLive {
    @Volatile var fanOn = false
        private set
    @Volatile var fanLevel = 0
        private set

    /** As last read, or null since the fan was last written to: a reading from before is stale. */
    @Volatile var rpm: Int? = null
        private set
    @Volatile var fanLed = LedState()
        private set
    @Volatile var logoLed = LedState()
        private set

    /** The shoulder triggers' lights. */
    @Volatile var shoulderLed = LedState()
        private set

    /**
     * When each light was last sent its program, by [System.nanoTime], which is when it began its
     * effect. 0 until this process has lit it.
     */
    @Volatile var fanLedSince = 0L
        private set
    @Volatile var logoLedSince = 0L
        private set
    @Volatile var shoulderLedSince = 0L
        private set

    /** Whether the Magic Key is pushed towards the cameras. Null until it has been read. */
    @Volatile var magicKeyUp: Boolean? = null
        private set

    /** Which of its finishes the model wears, as chosen in Settings. */
    @Volatile var finish = PhoneFinish.LIGHTSPEED
        private set

    /** When the fan was last written to, by [System.nanoTime]. */
    @Volatile private var fanWrittenAt = 0L

    /** Whether anything has been heard of the fan yet: until then the two above are made up. */
    @Volatile private var fanKnown = false

    /** The level the fan runs at, 0 for a fan that is off, or null while that is not known. */
    val fanNow: Int? get() = if (!fanKnown) null else if (fanOn) fanLevel else 0
    private var finishKnown = false
    private var fanLedKnown = false
    private var logoLedKnown = false
    private var shoulderLedKnown = false
    private val watchers = CopyOnWriteArraySet<Runnable>()

    /** [watcher] runs, on whatever thread made the change, each time something here changes. */
    fun watch(watcher: Runnable) { watchers += watcher }
    fun unwatch(watcher: Runnable) { watchers -= watcher }

    @Synchronized
    fun seed(context: Context) {
        if (!finishKnown) { finish = ThemePrefs.phoneFinish(context); finishKnown = true }
        if (!fanLedKnown) {
            // A rotation is shown one written colour at a time, so the fan on screen changes only
            // when the real one does. Until its first step is written, that is where it starts.
            val saved = savedFanLedStateStorage(context)
            fanLed = if (saved.color != FanLedCycle.CYCLE_COLOR) saved
            else saved.copy(color = FanLedCycle.colors(context).first())
            fanLedKnown = true
        }
        if (!logoLedKnown) { logoLed = savedLogoLedStateStorage(context); logoLedKnown = true }
        if (!shoulderLedKnown) { shoulderLed = savedShoulderLedStateStorage(context); shoulderLedKnown = true }
    }

    /** Another finish was chosen: saves it, and every phone on screen changes to it. */
    @Synchronized
    fun finishSet(context: Context, finish: PhoneFinish) {
        ThemePrefs.setPhoneFinish(context, finish)
        finishKnown = true
        if (finish == this.finish) return
        this.finish = finish
        changed()
    }

    /** The fan's level was written; 0 switches it off. */
    fun fanSet(level: Int) {
        fanLevel = level
        fanOn = level > 0
        rpm = null
        fanKnown = true
        fanWrittenAt = System.nanoTime()
        changed()
    }

    /** The fan was switched without its level being touched. */
    fun fanSwitched(on: Boolean) {
        fanOn = on
        rpm = null
        fanKnown = true
        fanWrittenAt = System.nanoTime()
        changed()
    }

    /**
     * What the status poll read. A reading that lands just after a write was most likely taken
     * before it, and would turn the fan back to what it was until the next one.
     */
    fun fanRead(on: Boolean, level: Int, rpm: Int?) {
        if (fanWrittenAt != 0L && System.nanoTime() - fanWrittenAt < STALE_READ_NANOS) return
        if (fanKnown && on == fanOn && level == fanLevel && rpm == this.rpm) return
        fanKnown = true
        fanOn = on
        fanLevel = level
        this.rpm = rpm
        changed()
    }

    /** The fan's light was sent [state]'s program at [since]. The same for the other two, below. */
    @Synchronized
    fun fanLedSet(state: LedState, since: Long = fanLedSince) {
        fanLedKnown = true
        fanLedSince = since
        if (state == fanLed) return
        fanLed = state
        changed()
    }

    @Synchronized
    fun fanLedOff() = fanLedSet(fanLed.copy(enabled = false))

    @Synchronized
    fun logoLedSet(state: LedState, since: Long = logoLedSince) {
        logoLedKnown = true
        logoLedSince = since
        if (state == logoLed) return
        logoLed = state
        changed()
    }

    @Synchronized
    fun logoLedOff() = logoLedSet(logoLed.copy(enabled = false))

    @Synchronized
    fun shoulderLedSet(state: LedState, since: Long = shoulderLedSince) {
        shoulderLedKnown = true
        shoulderLedSince = since
        if (state == shoulderLed) return
        shoulderLed = state
        changed()
    }

    @Synchronized
    fun shoulderLedOff() = shoulderLedSet(shoulderLed.copy(enabled = false))

    /** The triggers' lights were started over as they were, at [since]. */
    @Synchronized
    fun shoulderLedRestarted(since: Long) { shoulderLedSince = since }

    fun magicKeySet(up: Boolean) {
        if (magicKeyUp == up) return
        magicKeyUp = up
        changed()
    }

    /** A light's brightness was set. The model asks [com.elitedarkkaiser.redmagic.LedBrightness] for it. */
    fun brightnessSet() = changed()

    private fun changed() = watchers.forEach { it.run() }

    private const val STALE_READ_NANOS = 1_500_000_000L
}
