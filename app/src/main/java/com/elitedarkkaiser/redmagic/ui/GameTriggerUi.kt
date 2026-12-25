package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elitedarkkaiser.redmagic.R
import com.elitedarkkaiser.redmagic.gametrigger.*
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassControls
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassItem
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassRow
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.UUID

/** The game library and each game's page of targets, triggers and layouts. */
object GameTriggerUi {
    /** The same hardware card as Display density, opening the library directly. */
    fun card(activity: Activity) = IconifyGrid.Item(
        title = "Game trigger mapping",
        subtitle = "L/R targets, layouts and controls for each game",
        glyph = Icons.TRIGGERS,
        master = IconifyGrid.Master(
            read = { NativeTgkStorage.enabled(activity) },
            write = { NativeTgkStorage.setEnabled(activity, it) }
        ),
        onClick = { show(activity) }
    )

    // ---- The library ---------------------------------------------------------------------------

    fun show(activity: Activity) {
        TriggerRuntimeService.sync(activity)
        val m3 = M3(activity)
        val content = column(activity)
        lateinit var rebuild: () -> Unit
        rebuild = {
            content.removeAllViews()
            val profiles = NativeTgkStorage.readProfiles(activity)
            val master = NativeTgkStorage.enabled(activity)
            content.addView(statusCard(activity, m3, master, profiles))
            content.addView(m3.groupHeader("Games"))
            if (profiles.isEmpty()) {
                content.addView(IconifyKit.infoBlock(activity,
                    "Add a game, then drag L and R onto its on-screen buttons."))
            }
            profiles.forEach { profile ->
                content.addView(gameRow(activity, m3, profile) {
                    showGame(activity, profile.packageName, rebuild)
                })
            }
            m3.connectRows(content)
            m3.tintWidgets(content)
        }
        val add = GlassControls.Action(Icons.PLUS, "Add a game") {
            pickGame(activity) { pkg, label ->
                val existing = NativeTgkStorage.getProfile(activity, pkg)
                if (existing != null || NativeTgkStorage.saveProfile(activity, NativeTgkProfile(pkg, label))) {
                    rebuild()
                    showGame(activity, pkg, rebuild)
                } else UiToast.error(activity, "Couldn't add this game")
            }
        }
        val glass = PageGlass("Game trigger mapping", IconifyGrid.Master(
            read = { NativeTgkStorage.enabled(activity) },
            write = { NativeTgkStorage.setEnabled(activity, it); rebuild() }
        ), add)
        rebuild()
        val handle = showPage(activity, "Game trigger mapping",
            "Turn shoulder-trigger presses into taps in your games.", content, glass)
        watch(activity, handle, rebuild)
        TriggerSetup.ensure(activity) { if (!activity.isDestroyed && handle.isShowing) rebuild() }
    }

    /** What mapping is doing right now. The bar's power button turns all of it on and off. */
    private fun statusCard(activity: Activity, m3: M3, master: Boolean, profiles: List<NativeTgkProfile>): View {
        val ready = profiles.count { it.enabled && it.hasAnyCompleteMapping() }
        val (fill, ink) = m3.homeCardColors(if (master) M3.HomeTint.Primary else M3.HomeTint.Neutral)
        return LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = m3.cardShape(fill, M3.Shape.extraLarge)
            setPadding(m3.dp(20), m3.dp(18), m3.dp(20), m3.dp(18))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = m3.dp(M3.Space.md); bottomMargin = m3.dp(M3.Space.sm) }
            addView(ShapeIcon(activity, Icons.TRIGGERS, CardShape.forGlyph(Icons.TRIGGERS), false)
                .apply { setOn(master, animate = false) },
                LinearLayout.LayoutParams(m3.dp(48), m3.dp(48)).apply { marginEnd = m3.dp(14) })
            addView(column(activity).apply {
                addView(text(activity, if (master) "Mapping is on" else "Mapping is off", M3.Type.titleLarge, ink))
                addView(text(activity, when {
                    !master -> "Turn it on with the power button below."
                    ready == 0 -> "No game is ready yet."
                    ready == 1 -> "1 game ready"
                    else -> "$ready games ready"
                }, M3.Type.bodyMedium, m3.onSurfaceVariant))
                if (master) addView(text(activity, GameTrigger.lastMessage, M3.Type.bodySmall, m3.onSurfaceVariant)
                    .apply { setPadding(0, m3.dp(4), 0, 0) })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    /** One game: its icon, name and state, and where its targets are each way round. */
    private fun gameRow(activity: Activity, m3: M3, profile: NativeTgkProfile, open: () -> Unit): View {
        val state = when {
            !profile.hasAnyCompleteMapping() -> "Needs targets"
            !profile.enabled -> "Off"
            else -> "Ready"
        }
        val pictures = ComposeView(activity).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setContent {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TargetPicture(profile.mappingFor(NativeTgkOrientation.LANDSCAPE), true, m3,
                        Modifier.size(57.dp, 27.dp), small = true)
                    TargetPicture(profile.mappingFor(NativeTgkOrientation.PORTRAIT), false, m3,
                        Modifier.size(20.dp, 42.dp), small = true)
                }
            }
        }
        val row = m3.row(profile.appLabel, "$state · ${profile.activeLayout()?.name ?: "Default"}",
            trailing = pictures, onClick = open)
        row.addView(ImageView(activity).apply {
            setImageDrawable(runCatching { activity.packageManager.getApplicationIcon(profile.packageName) }
                .getOrElse { activity.getDrawable(android.R.drawable.sym_def_app_icon) })
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, 0, LinearLayout.LayoutParams(m3.dp(40), m3.dp(40)).apply { marginEnd = m3.dp(16) })
        return row
    }

    // ---- A game --------------------------------------------------------------------------------

    private fun showGame(activity: Activity, packageName: String, onChanged: () -> Unit) {
        val initial = NativeTgkStorage.getProfile(activity, packageName) ?: return
        val m3 = M3(activity)
        // The page stays as it is and follows this, so that its glass can move from one to the next.
        var profile by mutableStateOf(initial)
        var landscape by mutableStateOf(initial.hasCompleteMapping(NativeTgkOrientation.LANDSCAPE) ||
            !initial.hasCompleteMapping(NativeTgkOrientation.PORTRAIT))
        lateinit var handle: Panel
        lateinit var glass: PageGlass
        var left by mutableStateOf(true)
        val content = column(activity)
        lateinit var off: View
        lateinit var haptics: MaterialSwitch
        // What the page was last built in. It is built again only when that has changed.
        fun colors() = listOf(m3.surface, m3.rowSurface, m3.onSurface, m3.primary)
        lateinit var builtIn: List<Int>
        lateinit var build: () -> Unit

        fun orientation() = if (landscape) NativeTgkOrientation.LANDSCAPE else NativeTgkOrientation.PORTRAIT
        fun action(): GlassControls.Action {
            val verb = if (profile.hasCompleteMapping(orientation())) "Edit" else "Place"
            return GlassControls.Action(Icons.TARGET, "$verb ${orientation().name.lowercase()}") {
                editTargets(activity, profile, orientation())
            }
        }
        fun refresh() {
            NativeTgkStorage.getProfile(activity, packageName)?.let { profile = it }
            // Later, since it can be one of the page's own buttons that asked.
            if (builtIn != colors()) content.post { if (builtIn != colors()) build() }
            off.visibility = if (profile.enabled && !NativeTgkStorage.enabled(activity)) View.VISIBLE else View.GONE
            if (haptics.isChecked != profile.hapticsEnabled) haptics.isChecked = profile.hapticsEnabled
            glass.action = action()
        }
        fun save(change: (NativeTgkProfile) -> NativeTgkProfile) {
            if (!NativeTgkStorage.updateProfile(activity, packageName, change)) UiToast.error(activity, "Couldn't save this change")
            GameTrigger.refresh(activity)
            refresh()
            onChanged()
        }
        glass = PageGlass(initial.appLabel, IconifyGrid.Master(
            read = { NativeTgkStorage.getProfile(activity, packageName)?.enabled == true },
            write = { on -> save { it.copy(enabled = on) } }
        ), action())

        build = {
            builtIn = colors()
            val ink = glassInk(m3)
            content.removeAllViews()
            off = IconifyKit.infoBlock(activity, "Mapping is off for all games. Save & enable turns it on.")
            haptics = MaterialSwitch(activity)
            content.addView(off)
            content.addView(m3.groupHeader("Targets"))
            content.addView(glassCard(activity, m3) {
                Targets(profile, landscape, m3, ink, open = { editTargets(activity, profile, orientation()) }) {
                    landscape = it
                    refresh()
                }
            })
            content.addView(m3.groupHeader("Triggers"))
            content.addView(glassCard(activity, m3) {
                // Told apart here and not when a button calls back: another finger can have changed it.
                val side = left
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TriggerSides(side, ink) { left = it }
                    TriggerActions(side,
                        if (side) profile.effectiveLeftBehavior() else profile.effectiveRightBehavior(),
                        if (side) profile.effectiveLeftRapidFireCount() else profile.effectiveRightRapidFireCount(),
                        ink, Color(m3.onSurfaceVariant)
                    ) { behavior, count -> save { it.withTriggerBehavior(side, behavior, count) } }
                }
            })
            content.addView(m3.groupHeader("Layouts"))
            content.addView(glassCard(activity, m3) {
                LayoutRows(profile.layouts, profile.activeLayoutId, ink,
                    onPick = { layout -> save { now -> if (now.layouts.any { it.id == layout.id }) now.copy(activeLayoutId = layout.id) else now } },
                    onCopy = { save(::copyLayout) },
                    onRename = { renameLayout(activity, profile, ::save) },
                    onRemove = { removeLayout(activity, profile, ::save) })
            })
            content.addView(m3.groupHeader("While playing"))
            haptics.isChecked = profile.hapticsEnabled
            haptics.setOnCheckedChangeListener { _, on -> if (on != profile.hapticsEnabled) save { it.copy(hapticsEnabled = on) } }
            content.addView(m3.row("Haptics", "Vibrate on each trigger press", glyph = Icons.HAPTICS, trailing = haptics))
            content.addView(m3.row("Remove game", "Delete its layouts and targets", glyph = Icons.TRASH, onClick = {
                MaterialAlertDialogBuilder(activity).setTitle("Remove ${initial.appLabel}?")
                    .setMessage("Its layouts and L/R targets will be deleted.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Remove") { _, _ ->
                        NativeTgkStorage.removeProfile(activity, packageName)
                        GameTrigger.refresh(activity)
                        handle.dismiss()
                    }.show()
            }))
            m3.connectRows(content)
            m3.tintWidgets(content)
            refresh()
        }
        build()
        handle = showPage(activity, initial.appLabel, "Targets, triggers and layouts for this game.", content, glass)
        watch(activity, handle, ::refresh, onChanged)
    }

    /** The picture of where L and R are, which way round it is of, and what that means now. */
    @Composable
    private fun Targets(profile: NativeTgkProfile, landscape: Boolean, m3: M3,
        ink: com.elitedarkkaiser.redmagic.ui.glassbar.DropColors, open: () -> Unit, turn: (Boolean) -> Unit) {
        val way = if (landscape) NativeTgkOrientation.LANDSCAPE else NativeTgkOrientation.PORTRAIT
        val placed = profile.hasCompleteMapping(way)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TargetPicture(profile.mappingFor(way), landscape, m3, Modifier.fillMaxWidth().height(148.dp)
                .semantics { contentDescription = "${way.name.lowercase()} targets, ${if (placed) "placed" else "not placed"}" }
                .clickable(interactionSource = null, indication = null, onClickLabel = "Edit", onClick = open))
            GlassRow(listOf(
                GlassItem("Landscape", label = "Landscape", on = landscape, choice = true) { turn(true) },
                GlassItem("Portrait", label = "Portrait", on = !landscape, choice = true) { turn(false) }
            ), ink)
            BasicText(when {
                !placed -> "Not placed yet."
                profile.enabled -> "On when ${profile.appLabel} opens."
                else -> "Off for this game. The power button below turns it on."
            }, style = TextStyle(Color(m3.onSurfaceVariant), 13.sp))
        }
    }

    private fun copyLayout(now: NativeTgkProfile): NativeTgkProfile {
        if (now.layouts.size >= NativeTgkStorage.MAX_LAYOUTS_PER_PROFILE) return now
        val id = UUID.randomUUID().toString()
        val name = "Layout ${now.layouts.size + 1}"
        val layout = now.activeLayout()?.copy(id = id, name = name) ?: NativeTgkLayout(id, name)
        return now.copy(activeLayoutId = id, layouts = now.layouts + layout)
    }

    private fun renameLayout(activity: Activity, profile: NativeTgkProfile,
        save: ((NativeTgkProfile) -> NativeTgkProfile) -> Unit) {
        val layout = profile.activeLayout() ?: return
        lateinit var dialog: Panel
        val name = M3Dialog.textField(activity, "Layout name").apply { setText(layout.name) }
        dialog = M3Dialog.drawer(activity, M3Dialog.panel(activity).apply {
            addView(M3Dialog.header(activity, "Rename layout"))
            addView(name)
            addView(M3Dialog.buttonRow(activity,
                M3Dialog.textButton(activity, "Cancel") { dialog.dismiss() },
                M3Dialog.filledButton(activity, "Save") {
                    val text = name.text.toString().trim()
                    if (text.isBlank() || text.length > 40) name.error = "Use 1–40 characters"
                    else {
                        save { now -> now.copy(layouts = now.layouts.map {
                            if (it.id == layout.id) it.copy(name = text) else it
                        }) }
                        dialog.dismiss()
                    }
                }))
        })
    }

    private fun removeLayout(activity: Activity, profile: NativeTgkProfile,
        save: ((NativeTgkProfile) -> NativeTgkProfile) -> Unit) {
        val layout = profile.activeLayout() ?: return
        MaterialAlertDialogBuilder(activity).setTitle("Remove ${layout.name}?")
            .setMessage("Its targets and trigger settings will be deleted.")
            .setNegativeButton("Cancel", null).setPositiveButton("Remove") { _, _ ->
                save { now ->
                    val kept = now.layouts.filterNot { it.id == layout.id }
                    if (kept.isEmpty()) now else now.copy(layouts = kept,
                        activeLayoutId = if (now.activeLayoutId == layout.id) kept.first().id else now.activeLayoutId)
                }
            }.show()
    }

    private fun editTargets(activity: Activity, profile: NativeTgkProfile, orientation: NativeTgkOrientation) {
        fun open() {
            NativeTgkStorage.getProfile(activity, profile.packageName)?.let {
                TriggerEditorService.open(activity, it, orientation)
            }
        }
        if (TriggerSetup.state(activity).ready) { open(); return }
        toast(activity, "Preparing trigger permissions…")
        TriggerSetup.ensure(activity) { result ->
            if (!activity.isDestroyed) {
                if (result.state.overlay) open()
                else {
                    toast(activity, result.message)
                    activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${activity.packageName}")))
                }
            }
        }
    }

    // ---- Building blocks ----------------------------------------------------------------------

    /** A card of the page with glass on it. */
    internal fun glassCard(activity: Activity, m3: M3, content: @Composable () -> Unit): View =
        LinearLayout(activity).apply {
            background = m3.cardShape(m3.rowSurface, M3.Shape.extraLarge)
            setPadding(m3.dp(16), m3.dp(16), m3.dp(16), m3.dp(16))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = m3.dp(M3.Space.sm) }
            clipChildren = false
            clipToPadding = false
            addView(ComposeView(activity).apply { setContent(content) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    private fun column(context: Context) = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun text(context: Context, value: String, style: M3.TypeStyle, color: Int) = TextView(context).apply {
        text = value; M3(context).styleText(this, style, color)
    }
    private fun toast(context: Context, value: String) = Toast.makeText(context, value, Toast.LENGTH_SHORT).show()
    private fun showPage(activity: Activity, title: String, supporting: String, content: View, glass: PageGlass): Panel =
        M3Dialog.show(activity, M3Dialog.panel(activity).apply {
            setTag(R.id.page_glass, glass)
            addView(M3Dialog.header(activity, title, supporting))
            addView(M3Dialog.scroll(activity, content).apply { M3Dialog.scrollsUnderBar(this) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        })
    private fun watch(activity: Activity, handle: Panel, rebuild: () -> Unit, dismissed: () -> Unit = {}) {
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(current: Activity) { if (current === activity && handle.isShowing) rebuild() }
            override fun onActivityDestroyed(current: Activity) { if (current === activity) activity.application.unregisterActivityLifecycleCallbacks(this) }
            override fun onActivityCreated(current: Activity, state: android.os.Bundle?) = Unit
            override fun onActivityStarted(current: Activity) = Unit
            override fun onActivityPaused(current: Activity) = Unit
            override fun onActivityStopped(current: Activity) = Unit
            override fun onActivitySaveInstanceState(current: Activity, state: android.os.Bundle) = Unit
        }
        activity.application.registerActivityLifecycleCallbacks(callbacks)
        handle.setOnDismissListener { activity.application.unregisterActivityLifecycleCallbacks(callbacks); dismissed() }
    }

    private fun pickGame(activity: Activity, onPicked: (String, String) -> Unit) =
        AppPicker.show(activity, "Add a game", "Pick the game to map the triggers for.",
            AppPicker.Mode.Single(null) { onPicked(it.packageName, it.label) },
            filters = listOf(AppFilter.GAMES, AppFilter.ALL, AppFilter.SELECTED),
            selectedTag = "Added",
            marked = NativeTgkStorage.readProfiles(activity).map { it.packageName }.toSet())
}

