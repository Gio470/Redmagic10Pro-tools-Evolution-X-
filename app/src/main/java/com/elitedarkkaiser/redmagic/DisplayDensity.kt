package com.elitedarkkaiser.redmagic

import android.content.Context
import java.io.File

/** Display density, over the `wm density` shell command. */
object DisplayDensity {

    /**
     * Set while a change is awaiting confirmation. MainActivity declares density changes as handled
     * so the confirmation dialog survives the one it causes; outside that window it recreates
     * itself as before, so changing display size in Android's own settings still rebuilds the UI at
     * the new scale instead of leaving it drawn for the old one.
     */
    @Volatile
    var confirmInProgress: Boolean = false

    private const val KEEP_FLAG = "/data/local/tmp/rmcc_dpi_keep"
    private const val WATCHDOG = "/data/local/tmp/rmcc_dpi_watchdog.sh"

    private const val OVERRIDE = "\$(wm density 2>/dev/null | sed -n 's/^Override density: //p')"

    /** Keeps what the app has just set, as the phone reads it back. */
    private const val RECORD = "echo \"$OVERRIDE\" > ${UninstallCleanup.DENSITY_NOW}"

    /**
     * For before a change: writes down the density to go back to, unless what is set is the app's
     * own doing and that has been written down already. The watchdog's file without a record is
     * from a version that kept none, and what was set before it is not known.
     */
    private val REMEMBER = "cur=$OVERRIDE\nwas=\n" +
        "if [ -f $WATCHDOG ] && [ ! -f ${UninstallCleanup.DENSITY_NOW} ]; then was=reset\n" +
        "elif [ ! -f ${UninstallCleanup.Note.DENSITY.path} ] || " +
        "[ \"\$cur\" != \"\$(cat ${UninstallCleanup.DENSITY_NOW} 2>/dev/null)\" ]; then was=\${cur:-reset}; fi\n" +
        "if [ -n \"\$was\" ]; then\n${UninstallCleanup.writeDensity(OVERRIDE)}\nfi"

    /** [current] is what the display is using now; [physical] is the panel's own density. */
    data class State(val physical: Int, val current: Int) {
        val isOverridden: Boolean get() = current != physical
    }

    /**
     * `wm density` prints "Physical density: N" and, only when one is set, "Override density: N".
     * A missing override line means the display is running at its physical density.
     */
    fun read(): State? {
        val out = RootShell.execForOutput("wm density") ?: return null
        val physical = Regex("Physical density:\\s*(\\d+)").find(out)?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        val override = Regex("Override density:\\s*(\\d+)").find(out)?.groupValues?.get(1)?.toIntOrNull()
        return State(physical = physical, current = override ?: physical)
    }

    /**
     * Applies [dpi] and arms a revert to [previous] in [revertAfterSeconds], unless [keep] is
     * called first.
     */
    fun apply(context: Context, dpi: Int, previous: State, revertAfterSeconds: Int): Boolean {
        val revert = revertCommand(previous)
        val script = """
            #!/system/bin/sh
            sleep $revertAfterSeconds
            [ -f $KEEP_FLAG ] || { $revert; $RECORD; }
            rm -f $KEEP_FLAG
        """.trimIndent()

        val staged = File(context.cacheDir, "rmcc_dpi_watchdog.sh")
        return runCatching {
            staged.writeText(script)
            RootShell.exec(
                "$REMEMBER\nrm -f $KEEP_FLAG; " +
                    "cp '${staged.absolutePath}' $WATCHDOG; chmod 755 $WATCHDOG; " +
                    "wm density $dpi; $RECORD; " +
                    "nohup sh $WATCHDOG >/dev/null 2>&1 &"
            )
        }.getOrDefault(false)
    }

    /** Confirms the change, so the armed revert lapses instead of firing. */
    fun keep(): Boolean = RootShell.exec("touch $KEEP_FLAG")

    /** Reverts now, and disarms the watchdog so it does not apply the same thing again later. */
    fun revert(previous: State): Boolean =
        RootShell.exec("touch $KEEP_FLAG; ${revertCommand(previous)} && { $RECORD; }")

    /** Clears any override outright, back to the panel's own density. */
    fun reset(): Boolean = RootShell.exec(
        "touch $KEEP_FLAG\n$REMEMBER\nwm density reset && { $RECORD; rm -f $WATCHDOG; }"
    )

    private fun revertCommand(previous: State): String =
        if (previous.isOverridden) "wm density ${previous.current}" else "wm density reset"
}
