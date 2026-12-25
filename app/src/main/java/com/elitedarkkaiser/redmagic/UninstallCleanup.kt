package com.elitedarkkaiser.redmagic

import android.content.Context
import com.elitedarkkaiser.redmagic.parts.PartsPrefs
import com.elitedarkkaiser.redmagic.storage.AppPrefs
import java.io.File

/**
 * Undoing what the app has changed on the phone outside its own data.
 *
 * Android tells an app nothing about its own removal, so this is left to two root scripts kept
 * where uninstalling does not reach: `undo.sh` puts everything back, and `watch.sh`, which the
 * root manager starts with the phone, sleeps until the app is gone and then runs it.
 *
 * Most of it the script can undo by itself. What needs to be known from before a change is written
 * down as the change is made, as a note: a small script of its own that puts that one thing back.
 */
object UninstallCleanup {
    private const val DIR = "/data/adb/redmagic_tools"
    private const val NOTES = "$DIR/undo.d"
    private const val WATCHER = "/data/adb/service.d/redmagic_tools.sh"
    internal const val ENABLED = "cleanup_on_uninstall"
    private const val END = "REDMAGIC_NOTE_END"

    const val MAGIC_KEY_SETTING = "fourth_physical_key_function_value"

    /** The things that have a note, by what it is called. */
    enum class Note(val file: String) {
        MAGIC_KEY("magic_key"),
        DENSITY("density"),
        ALWAYS_ON("always_on"),
        GMS("gms"),
        GMS_SETTINGS("gms_settings");

        val path: String get() = "$NOTES/$file.sh"
    }

    /** The display density as this app last left it. Next to the note about it, which goes by it. */
    const val DENSITY_NOW = "$NOTES/density.now"

    /** Set once the scripts have been looked at since the app started. */
    @Volatile private var checked = false

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE).getBoolean(ENABLED, true)

    /** Blocking. False if the root shell refused, and then the switch is still where it was. */
    fun setEnabled(context: Context, on: Boolean): Boolean {
        if (!(if (on) install(context) else remove())) return false
        context.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(ENABLED, on).apply()
        return true
    }

    /**
     * Has the scripts in place and the watcher running, once each time the app starts. Blocking,
     * and only for when there is root.
     */
    @Synchronized
    fun sync(context: Context) {
        if (checked) return
        checked = if (enabled(context)) install(context) else true
    }

    // ---- Notes --------------------------------------------------------------------------------

    /** Commands that write [undo] down under [note]. [keep] leaves one that is already there. */
    fun write(note: Note, undo: String, keep: Boolean = false): String {
        val save = "mkdir -p $NOTES\ncat > ${note.path}.new <<'$END'\n${undo.trimEnd()}\n$END\nmv -f ${note.path}.new ${note.path}"
        return if (keep) "if [ ! -f ${note.path} ]; then\n$save\nfi" else save
    }

    /**
     * Commands that write down going back to the display density in the shell's `was`, or to the
     * panel's own for "reset". Only acts while the density is still the one this app left: a size
     * picked in Android's settings since then is not the app's to undo.
     */
    fun writeDensity(current: String): String {
        val path = Note.DENSITY.path
        return "mkdir -p $NOTES\n{ cat <<'$END'\n" +
            "[ \"$current\" = \"\$(cat \"\${0%/*}/density.now\")\" ] || exit 0\n$END\n" +
            "echo \"wm density \$was\"; } > $path.new\nmv -f $path.new $path"
    }

    /** Commands that drop [note]: what it was about has been put back. */
    fun forget(note: Note): String = "rm -f ${note.path}"

    /**
     * Commands that write down each of [settings], a table and a key, as they are now. One that is
     * not set is written down as that. Leaves a note that is already there: by then these hold
     * what the app has put in them.
     */
    fun writeSettings(note: Note, settings: List<Pair<String, String>>): String = buildString {
        append("if [ ! -f ${note.path} ]; then\nmkdir -p $NOTES\n{\n")
        settings.forEach { (table, key) ->
            append("v=\$(settings get $table $key 2>/dev/null)\n")
            // The assistant is an app's name. A digit there is what earlier versions of this app left.
            val digits = if (key == "assistant") "|0|1" else ""
            append("case \"\$v\" in null|''|*\\'*$digits) echo \"settings delete $table $key\" ;; ")
            append("*) echo \"settings put $table $key '\$v'\" ;; esac\n")
        }
        append("} > ${note.path}.new\nmv -f ${note.path}.new ${note.path}\nfi")
    }

    /**
     * Commands that write down what the Magic Key was set to do, before the app switches the
     * system's own handling of it off. Already 0 is an earlier version of this app having done
     * that, except on the stock system, where it may be what its owner chose. Anything else is
     * their choice of now, and replaces an older note. The note only acts on the app's own 0.
     */
    fun writeMagicKey(): String {
        val path = Note.MAGIC_KEY.path
        val ours = "[ \\\"\\\$(settings get system $MAGIC_KEY_SETTING)\\\" = 0 ] &&"
        return "v=\$(settings get system $MAGIC_KEY_SETTING 2>/dev/null)\n" +
            "case \"\$v\" in ''|0|*[!0-9]*) new= ;; *) new=1 ;; esac\n" +
            "if [ -n \"\$new\" ] || [ ! -f $path ]; then\nmkdir -p $NOTES\n" +
            "case \"\$v\" in\n" +
            "0) { $STOCK_SYSTEM; } || echo \"$ours settings delete system $MAGIC_KEY_SETTING\" ;;\n" +
            "''|*[!0-9]*) echo \"$ours settings delete system $MAGIC_KEY_SETTING\" ;;\n" +
            "*) echo \"$ours settings put system $MAGIC_KEY_SETTING \$v\" ;;\n" +
            "esac > $path.new\nmv -f $path.new $path\nfi"
    }

    /** Succeeds on the stock system. The same test as [DeviceCompatibility.isRedMagicOs]. */
    const val STOCK_SYSTEM = "getprop ro.build.display.id | grep -q '^RedMagicOS' || " +
        "cmd package list packages -u com.zte.mifavor.launcher 2>/dev/null | grep -qx package:com.zte.mifavor.launcher"

    // ---- The scripts --------------------------------------------------------------------------

    private fun stage(context: Context, name: String): File {
        val text = context.assets.open("cleanup/$name").bufferedReader().use { it.readText() }
        return File(context.cacheDir, "cleanup_$name").apply { writeText(text.replace("\r", "")) }
    }

    /**
     * Puts [from] at [to] in one move, so nothing ever runs half of it. By way of [DIR] and not
     * next to it: the root manager runs whatever it finds in the folder the watcher lives in.
     */
    private fun place(from: File, to: String): String {
        val half = "$DIR/${from.name}.new"
        return "cmp -s '${from.absolutePath}' $to || " +
            "{ cp '${from.absolutePath}' $half && chmod 755 $half && mv -f $half $to; } || exit 1\n"
    }

    private fun install(context: Context): Boolean = runCatching {
        val undo = stage(context, "undo.sh")
        val watch = stage(context, "watch.sh")
        RootShell.exec(buildString {
            append("mkdir -p $NOTES /data/adb/service.d || exit 1\n")
            append(place(undo, "$DIR/undo.sh"))
            append(place(watch, WATCHER))
            // Changes made before the app kept notes.
            if (!MagicKeyRuntime.wanted(context)) append("[ \"\$(settings get system $MAGIC_KEY_SETTING)\" != 0 ] || ")
            append("{ ").append(writeMagicKey()).append("\n}\n")
            if (PartsPrefs.bool(context, PartsPrefs.SUSPENDED)) append(write(Note.ALWAYS_ON, ALWAYS_ON_UNDO)).append('\n')
            if (PerfTweaksPrefs.getBoolean(context, PerfTweaksPrefs.KEY_GMS_OPTIMIZER)) {
                PerfTweaks.undoScript(context)?.let { append(write(Note.GMS, it, keep = true)).append('\n') }
                append(write(Note.GMS_SETTINGS, PerfTweaks.settingsUndo(), keep = true)).append('\n')
            }
            append("p=\$(cat $DIR/watch.pid 2>/dev/null)\n")
            // Not `||`: that would leave a shell waiting on it, and holding this one's output open.
            append("if ! grep -q redmagic_tools /proc/\$p/cmdline 2>/dev/null; then\n")
            append("setsid sh $WATCHER </dev/null >/dev/null 2>&1 &\nfi\n")
            append("exit 0")
        })
    }.getOrDefault(false)

    /** Takes the watcher away. The notes stay: the app's own reset goes by them too. */
    private fun remove(): Boolean = RootShell.exec(
        "rm -f $WATCHER\np=\$(cat $DIR/watch.pid 2>/dev/null)\n" +
            "grep -q redmagic_tools /proc/\$p/cmdline 2>/dev/null && kill \$p\n" +
            "rm -f $DIR/watch.pid\n[ ! -e $WATCHER ]"
    )

    /**
     * Runs the undo script now, with the app still here. For after the app's own switches are off,
     * or its services would set things again. Blocking, for up to a minute. False without root.
     */
    fun undoNow(context: Context): Boolean = runCatching {
        val undo = stage(context, "undo.sh")
        RootShell.exec("mkdir -p $DIR || exit 1\n${place(undo, "$DIR/undo.sh")}sh $DIR/undo.sh")
    }.getOrDefault(false)

    const val ALWAYS_ON_UNDO = "settings --user current put secure doze_always_on 1"
}
