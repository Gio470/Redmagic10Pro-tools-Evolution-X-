package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import android.widget.LinearLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.elitedarkkaiser.redmagic.CallLightingState
import com.elitedarkkaiser.redmagic.SettingsApply
import com.elitedarkkaiser.redmagic.SettingsBackup
import com.elitedarkkaiser.redmagic.UninstallCleanup
import com.google.android.material.materialswitch.MaterialSwitch
import java.lang.ref.WeakReference
import java.util.Date

/** Settings' "Backup and reset" page. */
object BackupUi {

    /** An Activity that can put up the system's file pickers. What is picked comes back to [save] and [open]. */
    interface Host {
        fun pickBackupToSave(name: String)
        fun pickBackupToOpen()

        /** The saved lights are not the ones it holds any more. */
        fun readSavedLights()
    }

    /** The newest Activity: a change of display density replaces it in the middle of a reset. */
    private var current = WeakReference<Activity>(null)

    /** Android's own question is to be put up once the app is on screen, showing everything off. */
    private var uninstallDue = false

    fun attach(activity: Activity) { current = WeakReference(activity) }

    /** For when [activity]'s window has come to the front. */
    fun focused(activity: Activity) {
        if (!uninstallDue) return
        uninstallDue = false
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", activity.packageName, null)))
        }.onFailure { UiToast.error(activity, "Everything is off. Uninstall the app from your launcher.") }
    }

    /** Set while a restore or a reset is under way. Either can outlast the Activity it began in. */
    @Volatile private var busy = false

    fun build(page: LinearLayout, activity: Activity, m3: M3) {
        page.addView(m3.groupHeader("Backup"))
        page.addView(m3.row(
            title = "Save a backup",
            supporting = "Save your settings to a file.",
            glyph = Icons.COPY,
            onClick = {
                if (stillWorking(activity)) return@row
                val day = DateFormat.format("yyyy-MM-dd", Date())
                runCatching { (activity as? Host)?.pickBackupToSave("RedmagicTools-$day.json") }
                    .onFailure { UiToast.error(activity, "There's no file picker on this phone.") }
            }
        ))
        page.addView(m3.row(
            title = "Restore a backup",
            supporting = "Replace your settings with the ones in a file.",
            glyph = Icons.UNDO,
            onClick = {
                runCatching { (activity as? Host)?.pickBackupToOpen() }
                    .onFailure { UiToast.error(activity, "There's no file picker on this phone.") }
            }
        ))
        page.addView(m3.groupHeader("Reset"))
        page.addView(m3.row(
            title = "Turn everything off",
            supporting = "Stop every feature and undo its changes. Your setup is kept.",
            glyph = Icons.POWER,
            onClick = {
                confirm(activity, "Turn everything off?",
                    "This turns off the fan, lights, triggers and every other feature. It can take a minute.",
                    "Turn off") { reset(activity, uninstall = false) }
            }
        ))
        page.addView(m3.groupHeader("Uninstalling"))
        page.addView(cleanupRow(activity, m3))
        page.addView(m3.row(
            title = "Uninstall",
            supporting = "Turn everything off, then remove the app.",
            glyph = Icons.TRASH,
            onClick = {
                confirm(activity, "Turn off and uninstall?",
                    "Everything is turned off first, which can take a minute. Save a backup if you want to keep your settings.",
                    "Continue") { reset(activity, uninstall = true) }
            }
        ))
    }

    private fun cleanupRow(activity: Activity, m3: M3): LinearLayout {
        var settling = false
        lateinit var switch: MaterialSwitch
        switch = MaterialSwitch(activity).apply {
            isChecked = UninstallCleanup.enabled(activity)
            setOnCheckedChangeListener { _, on ->
                if (settling) return@setOnCheckedChangeListener
                isEnabled = false
                background("cleanup-switch") {
                    val ok = UninstallCleanup.setEnabled(activity.applicationContext, on)
                    activity.runOnUiThread {
                        switch.isEnabled = true
                        if (!ok) {
                            settling = true
                            switch.isChecked = !on
                            settling = false
                            UiToast.error(activity, "Couldn't change that. Check root access.")
                        }
                    }
                }
            }
        }
        return m3.row(
            title = "Clean up after uninstall",
            supporting = "A small root script undoes the app's changes once it's gone.",
            glyph = Icons.BROOM,
            trailing = switch,
            onClick = { if (switch.isEnabled) switch.toggle() }
        )
    }

    // ---- Files --------------------------------------------------------------------------------

    /** Writes a backup to [uri], which the user has just picked. */
    fun save(activity: Activity, uri: Uri) {
        if (stillWorking(activity)) return
        val app = activity.applicationContext
        background("backup-save") {
            val ok = runCatching {
                val bytes = SettingsBackup.write(app).toByteArray()
                app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
            }.isSuccess
            app.mainExecutor.execute {
                if (ok) UiToast.success(app, "Backup saved") else UiToast.error(app, "Couldn't save the backup")
            }
        }
    }

    /** Reads the file at [uri] and asks whether to go ahead with it. */
    fun open(activity: Activity, uri: Uri) {
        val app = activity.applicationContext
        background("backup-open") {
            val read = runCatching {
                val bytes = app.contentResolver.openInputStream(uri)!!.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        if (out.size() > SettingsBackup.MAX_BYTES) throw SettingsBackup.Unusable("That isn't a Redmagic Tools backup.")
                    }
                    out.toByteArray()
                }
                SettingsBackup.read(String(bytes))
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                read.fold(
                    onSuccess = { ask(activity, it) },
                    onFailure = {
                        UiToast.error(activity, (it as? SettingsBackup.Unusable)?.message ?: "Couldn't open that file")
                    }
                )
            }
        }
    }

    private fun ask(activity: Activity, contents: SettingsBackup.Contents) {
        val saved = DateFormat.getMediumDateFormat(activity).format(Date(contents.savedAt))
        val phone = if (contents.model == android.os.Build.MODEL) "" else " It's from another phone (${contents.model})."
        confirm(activity, "Restore this backup?",
            "Saved on $saved with version ${contents.version}.$phone Your current settings will be replaced.",
            "Restore") { restore(activity, contents) }
    }

    // ---- Work ---------------------------------------------------------------------------------

    private fun restore(activity: Activity, contents: SettingsBackup.Contents) {
        val app = activity.applicationContext
        if (CallLightingState.isActive(app)) {
            UiToast.error(activity, "End your call first, then restore.")
            return
        }
        work(activity, "Restoring…") {
            val problems = SettingsApply.restore(app, contents, ::settingsReplaced);
            {
                if (problems.isEmpty()) UiToast.success(app, "Settings restored")
                else UiToast.info(app, "Settings restored. ${problems.first()}", long = true)
                refresh()
            }
        }
    }

    private fun reset(activity: Activity, uninstall: Boolean) {
        val app = activity.applicationContext
        if (CallLightingState.isActive(app)) {
            UiToast.error(activity, "End your call first.")
            return
        }
        work(activity, "Turning everything off…") {
            val ok = SettingsApply.turnEverythingOff(app, ::settingsReplaced);
            {
                when {
                    !ok -> UiToast.error(app, "Couldn't undo everything. Check root access.")
                    uninstall -> {
                        uninstallDue = true
                        if (!onScreen()) UiToast.success(app, "Everything is off. Open the app to uninstall it.")
                    }
                    else -> UiToast.success(app, "Everything is off")
                }
                refresh()
            }
        }
    }

    /** Runs [task] away from the screen, and what it returns back on it. */
    private fun work(activity: Activity, message: String, task: () -> (() -> Unit)) {
        if (stillWorking(activity)) return
        busy = true
        val app = activity.applicationContext
        UiToast.info(activity, message, long = true)
        background("settings-work") {
            val after = runCatching(task).getOrElse { problem ->
                android.util.Log.w("RedmagicSettings", "Settings could not be changed", problem);
                { UiToast.error(app, "Something went wrong. Nothing more was changed.") }
            }
            busy = false
            app.mainExecutor.execute(after)
        }
    }

    private fun stillWorking(activity: Activity): Boolean {
        if (busy) UiToast.info(activity, "Still working. Give it a moment.")
        return busy
    }

    private fun alive(): Activity? = current.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    private fun onScreen(): Boolean =
        (alive() as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true

    /** Straight away, or a light changed while the phone catches up would save the old ones back. */
    private fun settingsReplaced() { (alive() as? Host)?.readSavedLights() }

    /** Every screen is drawn again from what is saved now. */
    private fun refresh() { alive()?.recreate() }

    private fun confirm(activity: Activity, title: String, text: String, action: String, onConfirm: () -> Unit) {
        lateinit var panel: Panel
        panel = M3Dialog.drawer(activity, M3Dialog.panel(activity).apply {
            addView(M3Dialog.title(activity, title))
            addView(M3Dialog.body(activity, text))
            addView(M3Dialog.buttonRow(activity,
                M3Dialog.textButton(activity, "Cancel") { panel.dismiss() },
                M3Dialog.filledButton(activity, action) { panel.dismiss(); onConfirm() }))
        })
    }

    private fun background(name: String, task: () -> Unit) = Thread(task, name).start()
}
