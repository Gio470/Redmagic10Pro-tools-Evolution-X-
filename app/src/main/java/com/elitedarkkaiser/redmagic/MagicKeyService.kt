package com.elitedarkkaiser.redmagic

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneLive
import java.util.concurrent.Executors

/** A blocking read of the slider's switch input, independent of Nubia's missing stock handler. */
class MagicKeyService : Service() {
    private val actions = Executors.newSingleThreadExecutor { task -> Thread(task, "magic-key-action").apply { isDaemon = true } }
    private lateinit var runner: MagicKeyRunner
    @Volatile private var running = true
    private var refused = false
    @Volatile private var child: Process? = null
    @Volatile private var readerPid: Int? = null
    private var monitor: Thread? = null
    /** Where the slider is, 0 or 1, or -1 until that has been read. */
    @Volatile private var position = -1
    private lateinit var dispatch: MagicKeyDispatch
    private var applied: MagicKeyConfig? = null

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        runner = MagicKeyRunner(this)
        dispatch = MagicKeyDispatch({ task -> actions.execute(task) }, ::configuration,
            change = { config, on ->
                runCatching { runner.change(config.mode, on, config.app) }
                    .onSuccess { report(MagicKeyRuntime.LISTENING) }
                    .onFailure { report(it.message ?: "Could not run the selected action") }
            }, release = { runner.release() })
        refused = !AppNotice.hold(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (refused) return START_NOT_STICKY
        if (!MagicKeyRuntime.wanted(this)) { AppNotice.end(this); return START_NOT_STICKY }
        val config = configuration() ?: return START_NOT_STICKY
        // What was reported last was about the action before.
        if (config != applied && readerPid != null) report(MagicKeyRuntime.LISTENING)
        applied = config
        dispatch.configure(config)
        holdPerformance()
        if (monitor == null) {
            MagicKeyRuntime.status = "Starting slider listener"
            monitor = Thread({ readSlider() }, "magic-key-input").apply { isDaemon = true; start() }
        }
        return START_STICKY
    }

    private fun readSlider() {
        try {
            check(MagicKeyRuntime.root(UninstallCleanup.writeMagicKey() +
                "\nsettings put system ${UninstallCleanup.MAGIC_KEY_SETTING} 0") != null) { "Root access wasn't available" }
            val dump = MagicKeyRuntime.root("getevent -p") ?: error("Could not read input devices")
            val device = MagicKeyInput.device(dump) ?: error("No supported Magic Key slider input found")
            MagicKeyRuntime.input = "${device.name} (${device.path})"
            val edges = MagicKeyInput.Edges(device.initial)
            // The phone model shows where the slider is, whichever way round it is set to work.
            PhoneLive.magicKeySet(device.initial == 1)
            position = device.initial
            // Nothing is launched at startup, but what a slide back has to undo may have been missed.
            if (sliderOn()) holdPerformance() else dispatch.event(false)
            val process = ProcessBuilder("su", "-c", "echo MAGIC_PID \u0024\u0024; exec getevent -lt ${device.path}")
                .redirectErrorStream(true).start()
            child = process
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    if (!running) return@forEach
                    if (line.startsWith("MAGIC_PID ")) {
                        readerPid = line.substringAfter(' ').trim().toIntOrNull()?.takeIf { it > 1 }
                        report(MagicKeyRuntime.LISTENING)
                    } else if (line.contains("Permission denied", true) || line.contains("could not open", true)) {
                        error(line.take(160))
                    } else MagicKeyInput.value(line)?.let { value ->
                        PhoneLive.magicKeySet(value == 1)
                        position = value
                        edges.update(value, MagicKeyRuntime.reversed(this))?.let { on ->
                            dispatch.event(on)
                        }
                    }
                }
            }
            if (running) error("Slider input reader stopped")
        } catch (e: Throwable) {
            if (running) { report(e.message ?: "Slider input failed"); AppNotice.end(this) }
        }
    }

    private fun sliderOn() = position >= 0 && (position == 1) != MagicKeyRuntime.reversed(this)

    /** Performance mode is held for as long as the slider is on, from before this was started too. */
    private fun holdPerformance() {
        if (MagicKeyRuntime.mode(this) == MagicKeyMode.PERFORMANCE && sliderOn() &&
            !com.elitedarkkaiser.redmagic.parts.PartsRuntime.magicOn) dispatch.event(true)
    }

    private fun report(message: String) {
        if (!running) return
        MagicKeyRuntime.status = message
        MagicKeyRuntime.problem = message.takeIf { it != MagicKeyRuntime.LISTENING }
        AppNotice.refresh(this)
    }

    private fun configuration(): MagicKeyConfig? {
        val mode = MagicKeyRuntime.mode(this)
        return if (mode == MagicKeyMode.DISABLED) null else
            MagicKeyConfig(mode, savedMagicKeyAppPackageStorage(this), MagicKeyRuntime.reversed(this))
    }

    override fun onDestroy() {
        running = false
        dispatch.stop()
        child?.destroyForcibly()
        val pid = readerPid
        if (pid != null) Thread({ MagicKeyRuntime.root(
            "case \u0024(cat /proc/$pid/cmdline 2>/dev/null) in *getevent*) kill $pid ;; esac") }, "magic-key-stop").start()
        actions.execute { runner.close() }
        actions.shutdown()
        MagicKeyRuntime.problem = null
        AppNotice.released(this)
        super.onDestroy()
    }
}
