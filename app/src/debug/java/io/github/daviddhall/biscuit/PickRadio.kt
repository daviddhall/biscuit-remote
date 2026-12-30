package io.github.daviddhall.biscuit

import android.app.Activity
import android.bluetooth.BluetoothStatusCodes
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
import java.util.UUID

/**
 * Test builds can run without a puck: `am start ... --es puck near`. The choice is kept in files/puck, also after a restart, and
 * can be changed while the app is open: `run-as io.github.daviddhall.biscuit sh -c 'echo weak > files/puck'`. `--es puck real` ends it.
 */
fun pickRadio(activity: Activity): Radio {
    val choice = File(activity.filesDir, "puck")
    activity.intent.getStringExtra("puck")?.let { if (it == "real") choice.delete() else choice.writeText(it) }
    if (!choice.exists()) return PhoneRadio(activity.applicationContext)
    ScreenWatcher(activity).run()
    return PretendRadio(choice)
}

/** Logs what can be read on the screen, and where, each time it changes. tools/journey.py uses it. */
private class ScreenWatcher(private val activity: Activity) : Runnable {
    private var last = ""

    override fun run() {
        if (activity.isDestroyed) return
        val words = buildList { read(activity.window.decorView, this) }.joinToString("\u001f")
        if (words != last) {
            last = words
            // The log cuts lines at about 4000 bytes.
            val parts = words.chunked(1200)
            parts.forEachIndexed { i, part -> Log.i("Screen", "${i + 1}/${parts.size}|${part.replace("\n", " ")}") }
        }
        activity.window.decorView.postDelayed(this, 100)
    }

    private fun read(view: View, into: MutableList<String>) {
        if (view.visibility != View.VISIBLE || view.alpha == 0f) return
        val spoken = view.contentDescription ?: (view as? TextView)?.let { it.text.ifEmpty { it.hint ?: "" } }
        if (!spoken.isNullOrEmpty()) {
            val at = IntArray(2).also(view::getLocationOnScreen)
            into += "${at[0] + view.width / 2},${at[1] + view.height / 2},$spoken"
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) read(view.getChildAt(i), into)
    }
}

/** Pucks that behave as the real one does, on its good and bad days. What they do is logged under "Room". */
private class PretendRadio(private val choice: File) : Radio {

    /** [misses] is how many connection attempts go unanswered before one works. [hearAfter]: ms of listening until it is heard. */
    private class Puck(val name: String, val address: String, val signal: Int, val hearAfter: Long, val misses: Int, val battery: Int = 91)

    private val main = Handler(Looper.getMainLooper())
    /** Attempts since the last time it worked. */
    private val tried = mutableMapOf<String, Int>()
    private var connected: String? = null
    private val scans = mutableListOf<Long>()

    private val scene get() = choice.readText().trim()

    private val pucks: List<Puck> get() = when (scene) {
        "near" -> listOf(Puck("A", A, -55, 700, 0))
        "slow" -> listOf(Puck("A", A, -73, 5_000, 3))          // a normal bad day: 5 s to hear it, the fourth attempt works
        "weak" -> listOf(Puck("A", A, -84, 9_000, 1000))       // heard, but it never answers
        "low" -> listOf(Puck("A", A, -60, 700, 0, battery = 9))
        "two" -> listOf(Puck("A", A, -55, 700, 0), Puck("B", B, -70, 1_500, 1))
        "neighbour" -> listOf(Puck("B, the neighbour's", B, -88, 400, 0), Puck("A", A, -55, 1_600, 0))
        "late" -> listOf(Puck("A", A, -80, 10_500, 0))         // heard just before the search ends
        "wrong" -> listOf(Puck("X, not a puck", X, -40, 300, 0), Puck("A", A, -55, 700, 0))
        "cut" -> listOf(Puck("A", A, -55, 700, 0))             // the link breaks halfway through every code
        "neighbour-only" -> listOf(Puck("B, the neighbour's", B, -88, 400, 0))
        else -> emptyList()                                    // "none", "off"
    }

    private fun room(what: String) = Log.i("Room", what).let { }

    override val isOn get() = scene != "off"

    override fun scan(address: String?, onHeard: (String, Int) -> Unit, onFailed: (Int) -> Unit): AutoCloseable? {
        if (!isOn) return null
        val token = Any()
        // Like Android: five searches in 30 seconds, and no more.
        val now = SystemClock.elapsedRealtime()
        scans.removeAll { now - it > 30_000 }
        if (scans.size >= 5) {
            room("Android refuses to search: too often")
            main.postDelayed({ onFailed(6) }, token, 5)
            return AutoCloseable { main.removeCallbacksAndMessages(token) }
        }
        scans += now
        // A puck that is connected keeps quiet.
        fun hear(puck: Puck, wait: Long) = main.postDelayed({
            if (connected != puck.address) onHeard(puck.address, puck.signal)
            again(puck, token, onHeard)
        }, token, wait)
        pucks.filter { address == null || it.address == address }.forEach { hear(it, it.hearAfter) }
        return AutoCloseable { main.removeCallbacksAndMessages(token) }
    }

    private fun again(puck: Puck, token: Any, onHeard: (String, Int) -> Unit) {
        main.postDelayed({
            if (connected != puck.address) onHeard(puck.address, puck.signal)
            again(puck, token, onHeard)
        }, token, 1_200)
    }

    override fun open(address: String, events: Radio.Events): Radio.Line = Line(address, events)

    private inner class Line(override val address: String, private val events: Radio.Events) : Radio.Line {
        private val puck = pucks.find { it.address == address }
        private var pieces = 0
        private var cleaning = 0
        private var code = byteArrayOf()

        init {
            val misses = tried.getOrDefault(address, 0)
            if (puck != null && misses >= puck.misses) later(600) {
                tried.remove(address)
                connected = address
                room("Puck ${puck.name} is connected")
                events.onConnected()
            } else {
                tried[address] = misses + 1
            }
        }

        private fun later(wait: Long, block: () -> Unit) = main.postDelayed(block, this, wait).let { }

        override fun listServices() = true.also { later(250) { events.onServices(0) } }

        override fun has(part: UUID) = address != X

        override fun write(part: UUID, piece: ByteArray): Int {
            if (piece.size == 1) room("Puck ${puck?.name}'s light comes on")
            else if (piece[0] == 0x33.toByte() && piece.getOrNull(2) == 0x33.toByte()) room("Puck ${puck?.name} sends a code to the TV")
            else if (piece[0] == 0x33.toByte() && piece.getOrNull(2) == 0x20.toByte() && ++cleaning == 1) room("Puck ${puck?.name} is being cleared of an old code")
            // A short name for each code, so a walk can tell whether two presses sent the same one.
            if (code.isNotEmpty() || piece[0] == 0x33.toByte() && piece.getOrNull(2) == 0x33.toByte()) {
                code += piece
                fun at(i: Int) = code[i].toInt() and 0xFF
                if (code.size >= 40 && code.size >= 40 + 2 * (at(21) + at(23))) {
                    room("Code %08x went out".format(code.contentHashCode()))
                    code = byteArrayOf()
                }
            }
            if (piece.size > 1 && scene == "cut" && ++pieces == 5) {
                room("The connection breaks")
                connected = null
                later(4) { events.onClosed(8) }
                return BluetoothStatusCodes.SUCCESS
            }
            later(4) { events.onWritten(0) }
            return BluetoothStatusCodes.SUCCESS
        }

        override fun read(part: UUID): Boolean {
            val battery = part.toString().startsWith("00002a19")
            later(20) { events.onRead(part, if (battery) byteArrayOf((puck?.battery ?: 0).toByte()) else "4.01".toByteArray(), 0) }
            return true
        }

        override fun close() {
            main.removeCallbacksAndMessages(this)
            if (connected == address) {
                connected = null
                room("Puck ${puck?.name} is let go")
            }
        }
    }

    private companion object {
        const val A = "A4:C1:38:00:00:0A"
        const val X = "A4:C1:38:00:00:FF"
        const val B = "A4:C1:38:00:00:0B"
    }
}
