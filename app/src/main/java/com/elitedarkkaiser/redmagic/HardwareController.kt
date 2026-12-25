package com.elitedarkkaiser.redmagic

import com.elitedarkkaiser.redmagic.state.LedState
import com.elitedarkkaiser.redmagic.ui.phone3d.LedMotion
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneLive
import java.util.concurrent.ConcurrentHashMap

object HardwareController {

    private val recentHardwareWrites = ConcurrentHashMap<String, Long>()
    private const val DUPLICATE_WRITE_SKIP_MS = 2_000L

    /**
     * The last few hundred hardware writes, kept in memory so they can be read back from inside the
     * app -- Settings has a button that copies this out.
     *
     * logcat would do the same job, but only for someone with adb or a terminal on the phone. This
     * needs no tooling at all: reproduce whatever the hardware is doing, tap the button, paste.
     */
    private val writeLog = ArrayDeque<String>()
    private const val WRITE_LOG_MAX = 400

    private fun note(line: String) {
        synchronized(writeLog) {
            writeLog.addLast(line)
            while (writeLog.size > WRITE_LOG_MAX) writeLog.removeFirst()
        }
    }

    /** The log as text, oldest first, for the clipboard. */
    fun writeLogSnapshot(): String = synchronized(writeLog) {
        if (writeLog.isEmpty()) "(no hardware writes recorded yet)"
        else writeLog.joinToString("\n")
    }

    /** A line of its own in that log, for what explains writes that were not made. */
    internal fun remark(text: String) {
        val line = "${stamp()} NOTE       $text"
        note(line)
        android.util.Log.i("RedmagicWrite", line)
    }

    private fun stamp(): String =
        java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.ENGLISH)
            .format(java.util.Date())

    /** How many fan-node writes are in flight, and when the last one finished. */
    private val fanWritesInFlight = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile private var lastFanWriteAt = 0L

    /**
     * True when no fan-node write has overlapped a read that began at [readStartedAt], so what that
     * read returned still describes the fan now.
     */
    fun fanStateSettledSince(readStartedAt: Long): Boolean =
        fanWritesInFlight.get() == 0 && lastFanWriteAt < readStartedAt

    /**
     * @param group writes that land on the same node, and so overwrite each other. Repeating a
     *   write is only pointless while nothing else has touched that node since — if something has,
     *   the repeat is what puts the value back, and skipping it leaves whatever overwrote it. The
     *   fan LED save did exactly that: it applied a preset, then the service turned the LED "on"
     *   (which is a green write, there being no separate enable), then re-applied the preset — and
     *   that last write, seeing itself as a duplicate, was dropped, leaving green.
     */
    private fun execHardwareWrite(key: String, command: String, group: String? = null): Boolean {
        val fanNode = group == FAN_NODE_GROUP
        if (fanNode) fanWritesInFlight.incrementAndGet()
        try {
            val now = System.currentTimeMillis()
            val last = recentHardwareWrites[key]
            if (last != null && (now - last) < DUPLICATE_WRITE_SKIP_MS) {
                val line = "${stamp()} SKIP dup   key=$key  from=${callerTrace()}"
                note(line)
                android.util.Log.i("RedmagicWrite", line)
                return true
            }

            // Every write, recorded with what asked for it. Reading the code was not enough to find
            // what keeps switching the fan, so this says so outright.
            val ok = RootShell.exec(command)
            val line = "${stamp()} ${if (ok) "WROTE" else "FAILED"}     key=$key  cmd=[${shortened(command)}]  " +
                "from=${callerTrace()}"
            note(line)
            android.util.Log.i("RedmagicWrite", line)
            if (ok) {
                if (group != null) {
                    recentHardwareWrites.keys.removeAll { it != key && it.startsWith(group) }
                    // A light has been written to since, so the next all-off is no repeat of the last.
                    if (group in LED_GROUPS) {
                        recentHardwareWrites.remove(LED_ALL_OFF_KEY)
                        ledWrittenAt[group] = System.nanoTime()
                    }
                }
                val effects = EFFECT_WRITE.findAll(command).map { it.groupValues[1].toLong(16) }.toList()
                if (effects.isNotEmpty()) {
                    // Where the command looks first, the write may not have been needed.
                    effectsSent = if (command.startsWith("case")) effectsSent + effects else setOf(effects.last())
                }
                recentHardwareWrites[key] = now
            }
            return ok
        } finally {
            if (fanNode) {
                // Stamped even for a skipped duplicate: a skip means the node was written to this
                // value moments ago, which a read already in the air may still predate.
                lastFanWriteAt = android.os.SystemClock.uptimeMillis()
                fanWritesInFlight.decrementAndGet()
            }
        }
    }

    /** A dimmed light is some hundreds of writes in one command, and the log is read by people. */
    private fun shortened(command: String): String =
        if (command.length <= 200) command else command.take(200) + "... (${command.length} characters)"

    /**
     * The first few frames of the call stack outside this object -- who asked for a write. Cheap
     * enough at the rate these run, and the only way to tell a tap apart from a service tick when
     * both end up in the same one-line shell command.
     */
    private fun callerTrace(): String =
        Throwable().stackTrace
            .drop(1)
            .filterNot { it.className.endsWith("HardwareController") }
            .take(4)
            .joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }

    /** Every fan LED write goes to the one effect node, so they all share a group. */
    private const val FAN_LED_GROUP = "fan_led"

    /**
     * enableFan and setFanLevel both write fan_enable and the level node,
     * so each can undo the other -- which is exactly what [execHardwareWrite]'s group is for.
     */
    private const val FAN_NODE_GROUP = "fannode"

    private const val FAN_ENABLE = "/sys/kernel/fan/fan_enable"
    private const val FAN_LEVEL = "/sys/kernel/fan/fan_speed_level"
    private const val FAN_RPM = "/sys/kernel/fan/fan_speed_count"

    private const val LED_EFFECT = "/sys/class/leds/aw22xxx_led/effect"
    private const val LED_CFG = "/sys/class/leds/aw22xxx_led/cfg"
    private const val LED_REG = "/sys/class/leds/aw22xxx_led/reg"

    private const val SAR0_MODE = "/sys/class/leds/sar0/mode_operation"
    private const val SAR1_MODE = "/sys/class/leds/sar1/mode_operation"

    private const val HAPTIC_DURATION = "/sys/class/leds/vibrator/duration"
    private const val HAPTIC_GAIN = "/sys/class/leds/vibrator/gain"
    private const val HAPTIC_ACTIVATE = "/sys/class/leds/vibrator/activate"

    fun enableFan(enabled: Boolean): Boolean = com.elitedarkkaiser.redmagic.parts.CoolingOverrides.withEnabled(enabled) { forced ->
        if (forced != null) writeFanEffective(forced) else execHardwareWrite(
            "fannode_enable:$enabled", "echo ${if (enabled) 1 else 0} > $FAN_ENABLE", FAN_NODE_GROUP)
            .also { if (it) PhoneLive.fanSwitched(enabled) }
    }

    fun isFanEnabled(): Boolean {
        return RootShell.execForOutput("cat $FAN_ENABLE")?.trim() == "1"
    }

    fun setFanLevel(level: Int): Boolean = com.elitedarkkaiser.redmagic.parts.CoolingOverrides.withLevel(level) { writeFanEffective(it) }

    internal fun writeFanEffective(level: Int, force: Boolean = false): Boolean {
        val safe = level.coerceIn(0, 5)
        val cmds = if (safe == 0) {
            "echo 0 > $FAN_LEVEL; echo 0 > $FAN_ENABLE"
        } else {
            "echo 1 > $FAN_ENABLE; echo $safe > $FAN_LEVEL"
        }
        if (force) recentHardwareWrites.keys.removeAll { it.startsWith(FAN_NODE_GROUP) }
        return execHardwareWrite("fannode_level:$safe", cmds, FAN_NODE_GROUP)
            .also { if (it) PhoneLive.fanSet(safe) }
    }

    fun readFanRpm(): Int? {
        return RootShell.execForOutput("cat $FAN_RPM")?.trim()?.toIntOrNull()
    }

    fun readFanLevel(): Int? {
        return RootShell.execForOutput("cat $FAN_LEVEL")?.trim()?.toIntOrNull()?.coerceIn(0, 5)
    }


    // LED effect encoding on NX789J: OEM LightOldData protocol. The value is a hex index into the
    // driver's table of light programs. It takes those below 0x1194 and rejects the 8-digit
    // zone-prefixed values of newer phones. The fan's ring, the back logo and the shoulder
    // triggers' lights are all on this one chip, each with an off value of its own.
    private const val FAN_LED_OFF_VALUE = "2"
    /**
     * The low nibble is the colour and the rest is the effect, so a colour works under any of them.
     *
     * Colours 0-7 are the solid ones. Watching the effect node while tapping through the stock
     * app's own "presets" showed those to be colours 8-15 under one effect (0x48..0x4f, directly
     * above the solid 0x40..0x47) — so they are colours, not animations, and take any effect. They
     * are not solid ones though: see [FAN_LED_PATTERNS].
     */
    private val FAN_LED_COLOR_CODES = mapOf(
        // color index → (steady, breathe, flashing, flow, burst) hex strings
        1 to LedEffectSet("100", "30", "20", "40", "110"),  // red
        9 to LedEffectSet("101", "31", "21", "41", "111"),  // rose
        3 to LedEffectSet("107", "37", "27", "47", "117"),  // orange
        4 to LedEffectSet("102", "32", "22", "42", "112"),  // yellow
        5 to LedEffectSet("103", "33", "23", "43", "113"),  // green
        6 to LedEffectSet("105", "35", "25", "45", "115"),  // cyan
        7 to LedEffectSet("104", "34", "24", "44", "114"),  // blue
        8 to LedEffectSet("106", "36", "26", "46", "116"),  // purple
        // The upper half. Patterns rather than solids -- see [FAN_LED_PATTERNS]. Note the jump from
        // d to f: the stock row has seven, and the capture of it skipped e rather than missing it.
        101 to LedEffectSet("108", "38", "28", "48", "118"),  // pattern 1
        102 to LedEffectSet("109", "39", "29", "49", "119"),  // pattern 2
        103 to LedEffectSet("10a", "3a", "2a", "4a", "11a"),  // pattern 3
        104 to LedEffectSet("10b", "3b", "2b", "4b", "11b"),  // pattern 4
        105 to LedEffectSet("10c", "3c", "2c", "4c", "11c"),  // pattern 5
        106 to LedEffectSet("10d", "3d", "2d", "4d", "11d"),  // pattern 6
        107 to LedEffectSet("10f", "3f", "2f", "4f", "11f")   // pattern 7
    )

    /**
     * These are not single colours: the fan is a matrix, and each of them lights it in several
     * colours at once.
     */
    val FAN_LED_PATTERNS: List<Pair<Int, List<Int>>> = listOf(
        101 to listOf(9, 3, 7, 5),  // pink, orange / blue, green
        102 to listOf(8, 4, 6, 9),  // purple, yellow / cyan, pink
        103 to listOf(8, 6, 7, 9),  // purple, cyan / blue, pink
        104 to listOf(9, 7, 7, 9),  // pink and blue
        105 to listOf(8, 6, 6, 8),  // purple and cyan
        106 to listOf(6, 3, 3, 6),  // cyan and orange
        107 to listOf(4, 5, 5, 4)   // yellow and green
    )

    private data class LedEffectSet(
        val steady: String,
        val breathe: String,
        val flashing: String,
        val flow: String,
        val burst: String
    ) {
        fun pick(effectName: String): String = when (effectName.lowercase()) {
            "breathe" -> breathe
            "flashing" -> flashing
            "flow" -> flow
            "burst" -> burst
            else -> steady
        }
    }

    private fun fanLedValueFor(effectName: String, color: Int): String {
        val set = FAN_LED_COLOR_CODES[LedColor.stock(color)] ?: FAN_LED_COLOR_CODES.getValue(1)
        return set.pick(effectName)
    }

    /** The file the driver loads for an effect and colour: its fan_mode_addr table, in order. */
    internal fun fanLedFile(effectName: String, color: Int): String {
        val kind = when (effectName.lowercase()) {
            "breathe" -> 1
            "flashing" -> 2
            "flow" -> 3
            "burst" -> 4
            else -> 0
        }
        return "aw_fan${kind}_${fanLedValueFor(effectName, color).last()}.bin"
    }

    fun turnFanLedOff(): Boolean {
        return synchronized(ledLock) {
            execHardwareWrite("fan_led_enabled:false", "echo $FAN_LED_OFF_VALUE > $LED_EFFECT; echo 1 > $LED_CFG", FAN_LED_GROUP)
                .also { if (it) lit.remove(LedBrightness.Zone.FAN) }
        }.also { if (it) PhoneLive.fanLedOff() }
    }

    /**
     * The old presets, now that they are known to be the soft colours: kept only so that what is
     * already saved still lights something. Saved profiles, Game Mode, charging and call lighting
     * all store these as "preset:0x300…" strings, from back when they were written to the node
     * verbatim — which this kernel rejects outright, and is why presets never lit anything.
     */
    private val FAN_LED_PRESET_COLORS = mapOf(
        "0x3002101" to 101,
        "0x3002102" to 102,
        "0x3002103" to 103,
        "0x3002104" to 104,
        "0x3002105" to 105,
        "0x3002106" to 106,
        "0x3002107" to 107,
        // There is no eighth: the stock row holds seven. Anything saved against this one lights
        // nothing rather than lighting the wrong thing.
    )

    fun setFanLedStockPreset(effectValue: String): Boolean {
        val color = FAN_LED_PRESET_COLORS[effectValue] ?: return false
        return setFanLedEffect("flow", color)
    }

    /** Note what this does NOT do: write the fan's enable node. */
    fun setFanLedEffect(effectName: String, color: Int): Boolean {
        val zone = LedBrightness.Zone.FAN
        return synchronized(ledLock) {
            val command = lightCommand(zone, fanLedValueFor(effectName, color), fanLedFile(effectName, color), color)
            execHardwareWrite("fan_led:$effectName:$color${command.suffix}", command.text, FAN_LED_GROUP)
                .also { if (it) lit[zone] = Lit(command.full, effectName, color) }
        }.also { if (it) PhoneLive.fanLedSet(LedState(true, effectName, color), startedAt(FAN_LED_GROUP)) }
    }

    /** What lights a zone: [text] to send now, and [full], which lights it from dark. */
    private class LightCommand(val text: String, val full: String, val suffix: String)

    /** The [command] that lights a light from dark, and what it lights it with. */
    private class Lit(val command: String, val effect: String, val color: Int)

    /** What this process last lit each light with, for as long as it is lit. */
    private val lit = ConcurrentHashMap<LedBrightness.Zone, Lit>()

    /**
     * When each group of light writes last reached the chip, by [System.nanoTime]. A light starts its
     * effect from the top on each, and the driver has sent it by the time the write is back.
     */
    private val ledWrittenAt = ConcurrentHashMap<String, Long>()
    private fun startedAt(group: String): Long = ledWrittenAt[group] ?: 0L

    /** Lights dimmed or given a custom colour since the app started. They are sent whole from then on. */
    private val everRewritten = ConcurrentHashMap.newKeySet<LedBrightness.Zone>()
    private val undimmable = ConcurrentHashMap.newKeySet<LedBrightness.Zone>()

    /** Whether the last try at dimming [zone] fell back to full brightness. */
    internal fun dimmingFailed(zone: LedBrightness.Zone): Boolean = zone in undimmable

    /**
     * Lights [zone] with the driver's program [value], which it loads from [file], in [color] and at
     * the zone's brightness. For a stock colour at full that is the driver's own write and nothing
     * else. See [LedProgram] for the rest. A program that can't be read, or isn't laid out as
     * expected, is lit as it is instead: at full, and in the stock colour nearest to a custom one.
     *
     * The driver sends the original as its effect node is written and is done when that write
     * returns, so the dimmed one always lands after it. It does mean a moment at full brightness.
     * A light this process already has on is sent the rewritten program alone, and changes without
     * that. RedMagicOS lights these too, and where it has switched one off since, the chip may be
     * asleep: there the original is sent first then, as from dark. Called with [ledLock] held: two
     * programs sent at once would mix.
     */
    private fun lightCommand(
        zone: LedBrightness.Zone, value: String, file: String, color: Int
    ): LightCommand {
        val stock = "echo $value > $LED_EFFECT; echo 1 > $LED_CFG"
        val level = LedBrightness.level(zone)
        val custom = LedColor.written(color)
        if (custom == null && level == LedBrightness.FULL && zone !in everRewritten) return LightCommand(stock, stock, "")
        val pairs = LedProgram.load(file)?.let { LedProgram.pairs(it, level, custom) }
        if (pairs == null) {
            undimmable += zone
            remark("$zone left as it is: $file could not be read, or is not as expected")
            return LightCommand(stock, stock, "")
        }
        undimmable -= zone
        everRewritten += zone
        val send = "for p in ${pairs.joinToString(" ") { "'$it'" }}; do echo \"\$p\"; done > $LED_REG"
        val full = "$stock; $send"
        val change = if (!onRedMagicOs) send else
            "case \"\$(cat $LED_EFFECT) \" in *' 0x00 '*|*' 0x02 '*|*' 0x03 '*) $stock;; esac; $send"
        return LightCommand(if (lit.containsKey(zone)) change else full, full, ":$level%")
    }

    // The back logo is on the same aw22xxx chip. Its effect value is an index into the driver's
    // program table: steady loads aw_cfg0_N from 0x60, breathe aw_cfg1_N from 0x70 and flash
    // aw_cfg2_N from 0x80 (zte_led.ko cfg_mode_addr; the device tree gives each 14 colours).
    private const val BACK_LED_OFF_VALUE = "0"  // loads m_led_off.bin, which blanks the logo alone

    /**
     * The logo's writes overwrite each other as the fan's do, so they are a group for the same
     * reason: on, off and on again inside two seconds had the last dropped as a repeat of the first.
     */
    private const val LOGO_LED_GROUP = "back_led"

    /** Where an effect and colour sit in a table of programs: the logo's, or the triggers'. */
    private fun rearLedProgram(effectName: String, color: Int): Int {
        val base = when (effectName.lowercase()) {
            "breathe" -> 0x70
            "flashing" -> 0x80
            else -> 0x60
        }
        // Firmware colour order, as seen on the phone: pink, orange, yellow, green, cyan, blue, purple, red.
        val index = when (LedColor.stock(color)) {
            9 -> 0; 3 -> 1; 4 -> 2; 5 -> 3; 6 -> 4; 7 -> 5; 8 -> 6; 1 -> 7
            else -> 3
        }
        return base + index
    }

    internal fun logoLedValue(effectName: String, color: Int): String =
        "0x" + rearLedProgram(effectName, color).toString(16)

    /** The logo's file for an effect and colour, or the triggers': the two are numbered alike. */
    internal fun rearLedFile(family: String, effectName: String, color: Int): String {
        val program = rearLedProgram(effectName, color)
        return "$family${(program - 0x60) / 0x10}_${program % 0x10 + 1}.bin"
    }

    // The shoulder triggers' lights have a table of their own, 0x1000 above the logo's: steady
    // loads aw_touch0_N from 0x1060, breathe aw_touch1_N from 0x1070 and flash aw_touch2_N from
    // 0x1080 (zte_led.ko touch_mode_addr). The stock programs hold the logo's eight colours in
    // the logo's order. All of it is read out of the RedMagicOS 10.0.15 firmware, where the same
    // tables give the fan's and the logo's values as they were found on the phone.
    private const val SHOULDER_LED_TABLE = 0x1000
    private const val SHOULDER_LED_OFF_VALUE = "3"  // loads touch_led_off.bin

    /** A group for the reason the logo's writes are one. */
    private const val SHOULDER_LED_GROUP = "shoulder_led"

    internal fun shoulderLedValue(effectName: String, color: Int): String =
        "0x" + (SHOULDER_LED_TABLE + rearLedProgram(effectName, color)).toString(16)

    /**
     * Whether this process has switched the logo off since it last lit it. What it last set the
     * triggers' lights to is in [lit].
     *
     * The driver lets the chip sleep once nothing is lit, and it counts a trigger program as the
     * logo's. Read from the driver, not seen on a phone: the logo's off would then put lit triggers
     * out, and the triggers' own off would leave the chip awake over a dark logo. So each off is
     * followed by what the other light needs. Until this process has written to a light it does not
     * know its state, and leaves it alone.
     */
    @Volatile private var logoLedOff = false

    /**
     * One light write at a time: what a write is told of the other lights is then still true as it
     * runs, and no two programs are sent to the chip at once.
     */
    private val ledLock = Any()

    private const val LED_ALL_OFF_KEY = "led_all_off"
    private val LED_GROUPS = setOf(FAN_LED_GROUP, LOGO_LED_GROUP, SHOULDER_LED_GROUP)

    fun turnLogoLedOff(): Boolean {
        return synchronized(ledLock) {
            val triggers = lit[LedBrightness.Zone.TRIGGERS]?.command ?: "echo 1 > $LED_CFG"
            execHardwareWrite("back_led_enabled:false", "echo $BACK_LED_OFF_VALUE > $LED_EFFECT; $triggers", LOGO_LED_GROUP)
                .also {
                    if (it) {
                        logoLedOff = true
                        lit.remove(LedBrightness.Zone.LOGO)
                        // Lit triggers were sent their program again with it, so they started over.
                        // Not if this was skipped as a repeat, and they have been written to since.
                        if (lit.containsKey(LedBrightness.Zone.TRIGGERS) &&
                            startedAt(LOGO_LED_GROUP) > startedAt(SHOULDER_LED_GROUP)
                        ) {
                            ledWrittenAt[SHOULDER_LED_GROUP] = startedAt(LOGO_LED_GROUP)
                            PhoneLive.shoulderLedRestarted(startedAt(SHOULDER_LED_GROUP))
                        }
                    }
                }
        }.also { if (it) PhoneLive.logoLedOff() }
    }

    fun setLogoLedEffect(effectName: String, color: Int): Boolean {
        val zone = LedBrightness.Zone.LOGO
        return synchronized(ledLock) {
            val command = lightCommand(zone, logoLedValue(effectName, color),
                rearLedFile("aw_cfg", effectName, color), color)
            execHardwareWrite("back_led:$effectName:$color${command.suffix}", command.text, LOGO_LED_GROUP)
                .also {
                    if (it) {
                        logoLedOff = false
                        lit[zone] = Lit(command.full, effectName, color)
                    }
                }
        }.also { if (it) PhoneLive.logoLedSet(LedState(true, effectName, color), startedAt(LOGO_LED_GROUP)) }
    }

    fun turnShoulderLedOff(): Boolean {
        return synchronized(ledLock) {
            val logo = if (logoLedOff) "; echo $BACK_LED_OFF_VALUE > $LED_EFFECT" else ""
            execHardwareWrite("shoulder_led_enabled:false", "echo $SHOULDER_LED_OFF_VALUE > $LED_EFFECT$logo; echo 1 > $LED_CFG", SHOULDER_LED_GROUP)
                .also { if (it) lit.remove(LedBrightness.Zone.TRIGGERS) }
        }.also { if (it) PhoneLive.shoulderLedOff() }
    }

    fun setShoulderLedEffect(effectName: String, color: Int): Boolean {
        val zone = LedBrightness.Zone.TRIGGERS
        return synchronized(ledLock) {
            val command = lightCommand(zone, shoulderLedValue(effectName, color),
                rearLedFile("aw_touch", effectName, color), color)
            execHardwareWrite("shoulder_led:$effectName:$color${command.suffix}", command.text, SHOULDER_LED_GROUP)
                .also { if (it) lit[zone] = Lit(command.full, effectName, color) }
        }.also { if (it) PhoneLive.shoulderLedSet(LedState(true, effectName, color), startedAt(SHOULDER_LED_GROUP)) }
    }

    /** How long a light may run before the chip's clock and the phone's are too far apart to tell where it is. */
    private const val LED_DRIFT_NANOS = 15_000_000_000L

    /**
     * Starts over any lit effect that has been running for a while, so that where it has got to is
     * known again and the 3D phone can move with it. Blocks on a root shell.
     */
    fun restartLights() = synchronized(ledLock) {
        // RedMagicOS writes to the lights too, and may have switched one off. All there is to tell by
        // is the last value written to any of them, so only what was lit along with that is started over.
        val last = ledWrittenAt.values.maxOrNull() ?: return@synchronized
        val old = lit.filter { (zone, light) ->
            LedMotion.moves(zone, light.effect) && System.nanoTime() - startedAt(groupOf(zone)) > LED_DRIFT_NANOS &&
                (!onRedMagicOs || last - startedAt(groupOf(zone)) < LIT_TOGETHER_NANOS)
        }
        if (old.isEmpty() || (onRedMagicOs && !lastEffectIsOurs())) return@synchronized
        old.forEach { (zone, light) ->
            when (zone) {
                LedBrightness.Zone.FAN -> setFanLedEffect(light.effect, light.color)
                LedBrightness.Zone.LOGO -> setLogoLedEffect(light.effect, light.color)
                LedBrightness.Zone.TRIGGERS -> setShoulderLedEffect(light.effect, light.color)
            }
        }
    }

    /** Whether the system has a hand in the lights as well. Set as the app starts. */
    @Volatile internal var onRedMagicOs = false

    /** Lights written to this close together were lit as one. */
    private const val LIT_TOGETHER_NANOS = 2_000_000_000L

    /** What switches a light off. RedMagicOS writes the same, so it is no sign of who wrote it. */
    private val EFFECTS_OFF = setOf(BACK_LED_OFF_VALUE, FAN_LED_OFF_VALUE, SHOULDER_LED_OFF_VALUE).map { it.toLong(16) }

    /** What the effect node may read if nothing else has written to it since this process did. */
    @Volatile private var effectsSent = emptySet<Long>()
    private val EFFECT_WRITE = Regex("echo (?:0x)?([0-9a-fA-F]+) > $LED_EFFECT")

    private fun lastEffectIsOurs(): Boolean {
        val read = RootShell.execForOutput("cat $LED_EFFECT") ?: return false
        val value = Regex("0x([0-9a-fA-F]+)").find(read)?.groupValues?.get(1)?.toLongOrNull(16)
        return (value in effectsSent && value !in EFFECTS_OFF).also { if (!it) remark("lights not started over: effect reads [$read]") }
    }

    private fun groupOf(zone: LedBrightness.Zone) = when (zone) {
        LedBrightness.Zone.FAN -> FAN_LED_GROUP
        LedBrightness.Zone.LOGO -> LOGO_LED_GROUP
        LedBrightness.Zone.TRIGGERS -> SHOULDER_LED_GROUP
    }

    /** Fan, triggers and logo, the logo last: its off is the one that lets the chip sleep. */
    fun turnOffAllLeds(): Boolean {
        return synchronized(ledLock) {
            execHardwareWrite(
                LED_ALL_OFF_KEY,
                "echo $FAN_LED_OFF_VALUE > $LED_EFFECT; echo $SHOULDER_LED_OFF_VALUE > $LED_EFFECT; " +
                    "echo $BACK_LED_OFF_VALUE > $LED_EFFECT; echo 1 > $LED_CFG"
            ).also {
                if (it) {
                    lit.clear()
                    logoLedOff = true
                    // Whatever lit a light before this has been undone, so it is no repeat to light it again.
                    recentHardwareWrites.keys.removeAll { key ->
                        key.startsWith(FAN_LED_GROUP) || key.startsWith(LOGO_LED_GROUP) || key.startsWith(SHOULDER_LED_GROUP)
                    }
                }
            }
        }.also { if (it) { PhoneLive.fanLedOff(); PhoneLive.logoLedOff(); PhoneLive.shoulderLedOff() } }
    }

    fun enableTriggers(): Boolean {
        return execHardwareWrite("triggers_enabled:true", "echo 1 > $SAR0_MODE; echo 1 > $SAR1_MODE", "triggers_enabled")
    }

    fun disableTriggers(): Boolean {
        return execHardwareWrite("triggers_enabled:false", "echo 0 > $SAR0_MODE; echo 0 > $SAR1_MODE", "triggers_enabled")
    }

    fun disableSliderSystemHandling(): Boolean {
        return execHardwareWrite("slider_system_handling:false",
            UninstallCleanup.writeMagicKey() + "\nsettings put system ${UninstallCleanup.MAGIC_KEY_SETTING} 0")
    }

    fun vibrate(durationMs: Int, gain: Int): Boolean {
        val d = durationMs.coerceIn(1, 5000)
        val g = gain.coerceIn(0, 255)
        val cmd = "echo $d > $HAPTIC_DURATION; echo $g > $HAPTIC_GAIN; echo 1 > $HAPTIC_ACTIVATE"
        return RootShell.exec(cmd)
    }

    /** The thermal zone that answered last time. Resolving it costs a shell per candidate tried. */
    @Volatile private var cachedThermalPath: String? = null

    /** Fan enable, level, RPM and temperature in ONE root shell. */
    fun readFanStatus(): FanStatus {
        val thermal = cachedThermalPath ?: return FanStatus(
            enabled = isFanEnabled(),
            level = readFanLevel(),
            rpm = readFanRpm(),
            // Resolves and caches the zone, so every later pass takes the one-shell path above.
            tempC = readTemperatureC()
        )

        val lines = RootShell.execForOutput(
            "cat $FAN_ENABLE 2>/dev/null || echo x; " +
                "cat $FAN_LEVEL 2>/dev/null || echo x; " +
                "cat $FAN_RPM 2>/dev/null || echo x; " +
                "cat $thermal 2>/dev/null || echo x"
        )?.lines()?.map { it.trim() } ?: return FanStatus(false, null, null, null)

        fun at(index: Int): String? = lines.getOrNull(index)?.takeIf { it.isNotBlank() && it != "x" }

        val rawTemp = at(3)?.toFloatOrNull()
        return FanStatus(
            enabled = at(0) == "1",
            level = at(1)?.toIntOrNull()?.coerceIn(0, 5),
            rpm = at(2)?.toIntOrNull(),
            tempC = when {
                rawTemp == null -> null
                rawTemp > 1000f && rawTemp < 200000f -> rawTemp / 1000f
                rawTemp > 0f && rawTemp < 200f -> rawTemp
                else -> null
            }
        )
    }

    data class FanStatus(
        val enabled: Boolean,
        val level: Int?,
        val rpm: Int?,
        val tempC: Float?
    ) {
        val tempF: Float? get() = tempC?.let { (it * 9f / 5f) + 32f }
    }

    fun readTemperatureC(): Float? {
        val candidates = listOf(
            "/sys/class/thermal/thermal_zone0/temp",
            "/sys/class/thermal/thermal_zone1/temp",
            "/sys/class/thermal/thermal_zone2/temp",
            "/sys/class/thermal/thermal_zone3/temp",
            "/sys/devices/virtual/thermal/thermal_zone0/temp",
            "/sys/devices/virtual/thermal/thermal_zone1/temp",
            "/sys/devices/virtual/thermal/thermal_zone2/temp",
            "/sys/devices/virtual/thermal/thermal_zone3/temp"
        )

        for (path in candidates) {
            val raw = RootShell.execForOutput("cat $path 2>/dev/null")?.trim()?.toFloatOrNull() ?: continue
            if (raw > 1000f && raw < 200000f) {
                cachedThermalPath = path
                return raw / 1000f
            }
            if (raw > 0f && raw < 200f) {
                cachedThermalPath = path
                return raw
            }
        }

        return null
    }

    fun readTemperatureF(): Float? {
        val c = readTemperatureC() ?: return null
        return (c * 9f / 5f) + 32f
    }

    fun chooseFanLevelForTempF(tempF: Float, curve: String): Int {
        return when (curve.lowercase()) {
            // Never 0: it is worked out once, when picked, and nothing would start the fan again.
            "quiet" -> 1
            "turbo" -> when {
                tempF < 100f -> 4
                else -> 5
            }
            else -> when {
                tempF < 100f -> 2
                else -> 3
            }
        }
    }

    fun chooseAutoFanLevelForTempF(tempF: Float): Int {
        return when {
            tempF < 95f -> 0
            tempF < 104f -> 1
            tempF < 113f -> 2
            tempF < 122f -> 3
            tempF < 131f -> 4
            else -> 5
        }
    }

    fun applyFanCurve(curve: String): Int? {
        val tempF = readTemperatureF() ?: return null
        val level = chooseFanLevelForTempF(tempF, curve)
        setFanLevel(level)
        return level
    }

    fun readCpuModel(): String {
        val socModel = RootShell.execForOutput("getprop ro.soc.model")?.trim().orEmpty()
        if (socModel.isNotBlank()) return socModel

        val board = RootShell.execForOutput("getprop ro.board.platform")?.trim().orEmpty()
        if (board.isNotBlank()) return board

        val hardware = RootShell.execForOutput("getprop ro.hardware")?.trim().orEmpty()
        if (hardware.isNotBlank()) return hardware

        return "Unknown"
    }

}

