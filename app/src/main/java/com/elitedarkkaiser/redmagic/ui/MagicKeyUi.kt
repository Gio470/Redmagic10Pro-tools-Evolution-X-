package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elitedarkkaiser.redmagic.MagicKeyMode
import com.elitedarkkaiser.redmagic.MagicKeyRuntime
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassItem
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassRow
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneHero
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneScene
import kotlinx.coroutines.delay

/**
 * What is on the Magic Key's page: the key on the phone, what it does now, everything it can do as
 * glass buttons, and which way it is slid. The bar's power button turns it on and off.
 */
internal class MagicKeyUi(
    private val activity: Activity,
    /** The app to open is picked first; the rest are set at once. */
    private val onPick: (Action) -> Unit,
    /** Told what the key is set to when that was changed elsewhere, as by the settings being restored. */
    private val onMode: (String) -> Unit
) {
    /** [mode] is the label the saved action is read back as; [short] is its name on a button. */
    enum class Action(val mode: String, val title: String, val short: String, val glyph: String) {
        CAMERA("Camera", "Camera", "Camera", Icons.CAMERA),
        GAME_SPACE("GameSpace", "Game Space", "Games", Icons.GAME_SPACE),
        FLASHLIGHT("Flashlight", "Flashlight", "Flashlight", Icons.FLASHLIGHT),
        SOUND("Sound Mode", "Sound mode", "Sound", Icons.SOUND_MODE),
        RECORDER("Voice Recorder", "Voice recorder", "Recorder", Icons.RECORDER),
        PERFORMANCE("Performance mode", "Performance mode", "Performance", Icons.PERF),
        APP("Launch App", "Launch an app", "App", Icons.LAUNCH_APP)
    }

    private val m3 = M3(activity)
    private val ink = glassInk(m3)
    private var action by mutableStateOf<Action?>(null)
    private var app by mutableStateOf<String?>(null)
    private var ready by mutableStateOf(false)
    private var reversed by mutableStateOf(MagicKeyRuntime.reversed(activity))
    private var problem by mutableStateOf<String?>(null)
    private var problemSeen = 0

    private val appName = TextView(activity)
    private val appIcon = ImageView(activity).apply {
        layoutParams = LinearLayout.LayoutParams(m3.dp(36), m3.dp(36))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val appRow = m3.row("App", supportingView = appName, glyph = Icons.LAUNCH_APP, trailing = appIcon,
        onClick = { if (ready) onPick(Action.APP) })

    /** The key's setting has been read, so it can be changed. */
    fun ready() { ready = true }

    /** [mode] is what the key is set to, and [label] and [packageName] the app it opens. */
    fun show(mode: String, label: String?, packageName: String?) {
        val next = Action.entries.firstOrNull { it.mode == mode }
        // What went wrong was about the action before.
        if (next != action || label != app) { problem = null; problemSeen = 0 }
        action = next
        app = label
        appName.text = label ?: "Choose an app"
        appIcon.setImageDrawable(packageName?.let {
            runCatching { activity.packageManager.getApplicationIcon(it) }.getOrNull()
        })
        appRow.visibility = if (action == Action.APP) View.VISIBLE else View.GONE
    }

    fun addTo(page: ViewGroup) {
        // The key on the phone's side, which slides when the real one is pushed.
        PhoneHero.preview(activity, PhoneScene.Shot.KEY)?.let { page.addView(it.view) }
        page.addView(GameTriggerUi.glassCard(activity, m3) {
            LaunchedEffect(Unit) { watch() }
            val now = action
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText(if (!ready) "Checking…" else now?.title ?: "Off",
                    style = TextStyle(Color(m3.onSurface), 22.sp, FontWeight.Bold))
                BasicText(problem ?: says(now),
                    style = TextStyle(Color(if (problem != null) m3.error else m3.onSurfaceVariant), 14.sp))
                Spacer(Modifier.height(2.dp))
                fun buttons(actions: List<Action>) = actions.map {
                    GlassItem(it.title, it.glyph, it.short, it == now, enabled = ready, choice = true) { onPick(it) }
                }
                GlassRow(buttons(Action.entries.take(4)), ink, height = 64.dp, stacked = true)
                GlassRow(buttons(Action.entries.drop(4)), ink, height = 64.dp, stacked = true)
            }
        })
        page.addView(appRow)
        page.addView(m3.groupHeader("Direction"))
        page.addView(GameTriggerUi.glassCard(activity, m3) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fun way(name: String, glyph: String, down: Boolean) =
                    GlassItem(name, glyph, name, reversed == down, choice = true) {
                        reversed = down
                        MagicKeyRuntime.setReversed(activity, down)
                    }
                GlassRow(listOf(
                    way("Slide up", Icons.ARROW_UP, down = false),
                    way("Slide down", Icons.ARROW_DOWN, down = true)
                ), ink)
                BasicText("Up is towards the cameras.", style = TextStyle(Color(m3.onSurfaceVariant), 13.sp))
            }
        })
    }

    private fun says(action: Action?): String {
        val way = if (reversed) "down" else "up"
        return when (action) {
            null -> "Pick what the key does to turn it on."
            Action.CAMERA -> "Slide $way to open the camera."
            Action.GAME_SPACE -> "Slide $way to open Game Space."
            Action.FLASHLIGHT -> "Slide $way for the flashlight, back to turn it off."
            Action.SOUND -> "Slide $way for vibrate, back to undo it."
            Action.RECORDER -> "Slide $way to open the voice recorder."
            Action.PERFORMANCE -> "Your performance mode is on while the key is $way."
            Action.APP -> "Slide $way to open ${app ?: "an app"}."
        }
    }

    /** Says what is wrong once it has been so for a few looks, as it is for a moment while the key starts. */
    private suspend fun watch() {
        while (true) {
            val mode = MagicKeyRuntime.mode(activity)
            if (ready && mode.label != (action?.mode ?: MagicKeyMode.DISABLED.label)) onMode(mode.label)
            val status = MagicKeyRuntime.status
            if (status == MagicKeyRuntime.LISTENING || action == null) { problemSeen = 0; problem = null }
            else if (++problemSeen >= 4) problem = status
            delay(1000)
        }
    }
}
