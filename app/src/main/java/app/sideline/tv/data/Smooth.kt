package app.sideline.tv.data

import android.content.Context
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executors

/**
 * Things that keep the screen smooth:
 *  - [bg]: two low-priority threads for sorting and matching, so that work never takes time from scrolling.
 *  - [poke]/[busy]: whether the remote is being pressed right now (decorations pause, the big picture waits).
 *  - [deco]: Decorations Full / Gentle / Off (Settings).
 *  - A dropped-frames meter per screen, for Diagnostics.
 */
object Smooth {
    val bg = Executors.newFixedThreadPool(2) { r ->
        Thread({
            try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) } catch (_: Throwable) {}
            r.run()
        }, "cheesy-bg").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    // ---------------- Remote activity ----------------

    @Volatile private var lastKey = 0L
    /** Called on every remote button press. */
    fun poke() { lastKey = System.currentTimeMillis() }
    /** The remote was pressed in the last 0.7 seconds. */
    val busy: Boolean get() = System.currentTimeMillis() - lastKey < 700
    fun sinceKey(): Long = System.currentTimeMillis() - lastKey

    // ---------------- Decorations ----------------

    enum class Deco(val label: String) { FULL("Full"), GENTLE("Gentle"), OFF("Off") }
    private var sp: android.content.SharedPreferences? = null
    private val _deco = MutableStateFlow(Deco.GENTLE)
    val deco: StateFlow<Deco> = _deco

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("sideline", Context.MODE_PRIVATE)
        _deco.value = runCatching { Deco.valueOf(sp!!.getString("cheesyDeco", Deco.GENTLE.name)!!) }.getOrDefault(Deco.GENTLE)
    }
    fun setDeco(d: Deco) { _deco.value = d; sp?.edit()?.putString("cheesyDeco", d.name)?.apply() }

    // ---------------- Smoothness meter ----------------

    class Meter { @Volatile var frames = 0L; @Volatile var dropped = 0L; @Volatile var worstMs = 0L }
    private val meters = java.util.concurrent.ConcurrentHashMap<String, Meter>()
    @Volatile var screen = "Christmas"

    /** One frame drawn [ms] after the last one (only counted while the remote is in use). */
    fun frame(ms: Long) {
        if (sinceKey() > 1500 || ms <= 0 || ms > 2000) return
        val m = meters.getOrPut(screen) { Meter() }
        m.frames++
        // A 60 Hz frame is ~16.7 ms; anything over ~25 ms showed as a stutter.
        if (ms > 25) m.dropped += (ms / 16.7).toLong().coerceAtLeast(1) - 1
        if (ms > m.worstMs) m.worstMs = ms
    }

    /** "Christmas 2% dropped (worst 120 ms) · Romance …", or null before any scrolling. */
    fun summary(): String? = meters.entries.filter { it.value.frames > 30 }.sortedBy { it.key }.joinToString(" · ") { (k, m) ->
        val pct = 100.0 * m.dropped / (m.frames + m.dropped)
        "$k ${"%.0f".format(pct)}% dropped (worst ${m.worstMs} ms)"
    }.ifBlank { null }

    fun resetMeter() = meters.clear()
}
