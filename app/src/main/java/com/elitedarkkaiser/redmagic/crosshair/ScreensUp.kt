package com.elitedarkkaiser.redmagic.crosshair

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.SystemClock

/**
 * Which apps have a screen up, from Android's own usage events: a look costs next to nothing, where
 * asking a root shell once a second does not. An app in a small window over a game leaves the game
 * up, since the game's screen is not paused by it.
 *
 * Not for more than one thread at a time.
 */
internal class ScreensUp {
    private class Screen(var up: Boolean = false, var resumedAt: Long = 0L, var pausedAt: Long = 0L,
        var stoppedAt: Long = 0L)

    private val screens = mutableMapOf<Pair<String, String>, Screen>()
    private var lookedAt = 0L

    private data class Seen(val type: Int, val pkg: String, val name: String, val at: Long)

    /** The events of the last few seconds, which the next look goes over again. */
    private val seen = mutableSetOf<Seen>()

    fun look(context: Context): Set<String> {
        val usage = context.getSystemService(UsageStatsManager::class.java) ?: return emptySet()
        val now = System.currentTimeMillis()
        val first = lookedAt == 0L
        // The first look goes back far enough to find a game that has been open for hours, but not
        // past the last restart. The rest go back a little further than the last one, for an event
        // written down late.
        val from = if (first) now - minOf(FIRST_LOOK_MS, SystemClock.elapsedRealtime())
            else minOf(lookedAt, now) - OVERLAP_MS
        val events = usage.queryEvents(from, now) ?: return up()
        lookedAt = now
        seen.removeAll { it.at < from }
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            see(event.eventType, event.packageName ?: continue, event.className.orEmpty(), event.timeStamp)
        }
        return up()
    }

    private fun up(): Set<String> = screens.filterValues { it.up }.keys.map { it.first }.toSet()

    private fun see(type: Int, pkg: String, name: String, at: Long) {
        if (!seen.add(Seen(type, pkg, name, at))) return
        // Android itself starting over ends every screen, and leaves no word of them.
        if (type == SHUTDOWN || type == STARTUP) { screens.clear(); return }
        if (type != RESUMED && type != PAUSED && type != STOPPED) return
        val screen = screens.getOrPut(pkg to name) { Screen() }
        when (type) {
            RESUMED -> { screen.up = true; screen.resumedAt = at }
            PAUSED -> { screen.up = false; screen.pausedAt = at }
            // All that an app which was ended leaves, with no pause before it. But a screen that
            // opened another of its own kind stops a moment after the new one has come up, and
            // both have the one name: that stop is not the new one's.
            STOPPED -> {
                val opened = screen.pausedAt != 0L && screen.resumedAt - screen.pausedAt in 0L..HANDOVER_MS &&
                    // The old one had stopped already: the one screen was left and come back to.
                    screen.stoppedAt !in screen.pausedAt until screen.resumedAt
                if (!opened || at - screen.resumedAt > HANDOVER_MS) screen.up = false
                screen.stoppedAt = at
            }
        }
    }

    private companion object {
        // UsageEvents.Event's own numbers. The first two were named MOVE_TO_FOREGROUND and
        // MOVE_TO_BACKGROUND before Android 10.
        const val RESUMED = 1
        const val PAUSED = 2
        const val STOPPED = 23
        const val SHUTDOWN = 26
        const val STARTUP = 27
        const val HANDOVER_MS = 10_000L
        const val FIRST_LOOK_MS = 6 * 60 * 60 * 1000L
        const val OVERLAP_MS = 3_000L
    }
}
