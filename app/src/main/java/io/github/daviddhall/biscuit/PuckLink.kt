package io.github.daviddhall.biscuit

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.UUID

/**
 * One Bluetooth link to one puck. Everything runs on the main thread.
 *
 * A press made while disconnected is kept, the link is made, and then the press is sent. Only the latest such press is
 * kept, so impatient taps don't reach the TV in a burst. Presses older than [PRESS_LIFETIME_MS] are dropped, so a TV
 * never reacts to something pressed long ago.
 *
 * It only ever uses the puck the user said yes to. [find] looks for another one, which counts for nothing until [keep]; until then
 * the old one stays saved. Pucks have no name or number to show, so blinking is how the user tells which one was found.
 *
 * A code must never stop halfway: the puck keeps the first part and spoils what follows. So leaving waits until the code
 * is out, and if the link breaks anyway, [PuckMessage.cleanUp] goes ahead of the next press. Not sooner: it can set off what
 * the puck still holds, and a TV that turns on because the app was opened is worse than one that does it at a press.
 *
 * The caller must hold BLUETOOTH_SCAN and BLUETOOTH_CONNECT before calling anything here.
 */
class PuckLink(context: Context, private val radio: Radio, private val listener: Listener) {

    enum class State { OFF, SCANNING, CONNECTING, READY }

    interface Listener {
        fun onState(state: State)

        /** Comes right after [onState] has reported [State.OFF]. */
        fun onProblem(problem: Problem)

        /** The press kept for when the link is up, or null once it has been dropped for being too old. */
        fun onWaiting(label: String?)
        fun onInfo(battery: Int?, firmware: String?)

        /** A whole code or blink has gone out. */
        fun onSent()
        fun onLog(line: String)
    }

    /** [pieces] is asked for when the press goes out. [done] hears once whether all of it did. */
    private class Press(val label: String, val uuid: UUID, pieces: () -> List<ByteArray>, val done: (Boolean) -> Unit) {
        val at = SystemClock.elapsedRealtime()
        val chunks by lazy(LazyThreadSafetyMode.NONE, pieces)
        var next = 0
        /** At least one piece was handed to Android, so the puck may have it. */
        var started = false
        var isCleanUp = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("puck", Context.MODE_PRIVATE)

    private var line: Radio.Line? = null
    private val waiting = ArrayDeque<Press>()
    private val toRead = ArrayDeque<UUID>()
    private var busy = false
    private var refusals = 0
    private var attempts = 0
    private var lastCodeAt = 0L
    private var leaveBy = 0L
    private var leaving = false
    private var startedAt = 0L
    private var battery: Int? = null
    private var firmware: String? = null
    private var told: Pair<Int?, String?>? = null

    /** Looking for a puck to use, or connected to one the user hasn't said yes to yet. */
    var finding = false
        private set
    private val rejected = mutableSetOf<String>()
    /** Answered, but can't do what a puck does. Something else may use the same name or service. */
    private val notPucks = mutableSetOf<String>()
    private val heard = mutableMapOf<String, Int>()
    /** The puck being tried while [finding]. */
    private var candidate: String? = null

    private val saved get() = prefs.getString(KEY_ADDRESS, null)

    /** The user has a puck, connected or not. */
    val hasPuck get() = saved != null

    var state = State.OFF
        private set(value) {
            field = value
            listener.onState(value)
        }

    /** Connected with nothing waiting to go out. */
    val idle get() = state == State.READY && waiting.isEmpty() && !busy

    fun connect() {
        stay()
        if (state != State.OFF) return
        if (!radio.isOn) return giveUp(Problem.BLUETOOTH_OFF, "Bluetooth is off. Turn it on and try again.")
        if (finding) return search()
        startConnecting(saved ?: return giveUp(Problem.NO_PUCK, "No puck chosen yet"))
    }

    /** Looks for a puck other than the one in use. */
    fun find() {
        restart()
        finding = true
        rejected.clear()
        connect()
    }

    /** The user says the puck that was found is theirs. */
    fun keep() {
        if (!finding || state != State.READY) return
        prefs.edit().putString(KEY_ADDRESS, candidate).apply()
        finding = false
        state = State.READY
    }

    /** Not this one: look on, without it. */
    fun reject() {
        candidate?.let(rejected::add)
        restart()
        connect()
    }

    /** Back to the puck in use, if there is one. */
    fun stopFinding() {
        if (!finding) return
        restart()
        finding = false
        state = State.OFF
        if (hasPuck) connect()
    }

    private fun restart() {
        shutDown()
        candidate = null
        if (state != State.OFF) state = State.OFF
        forgetInfo()
    }

    private fun forgetInfo() {
        battery = null
        firmware = null
        told = null
        listener.onInfo(null, null)
    }

    /** Lets go of the puck, after what was already pressed has gone out. [connect] calls it off. */
    fun disconnect() {
        if (state == State.READY && !leaving) {
            leaving = true
            leaveBy = SystemClock.elapsedRealtime() + LEAVE_MS
        }
        leave.run()
    }

    private val leave = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            // Android says "written" a little before the last pieces are really in the air.
            val allOut = waiting.isEmpty() && now - lastCodeAt >= SETTLE_MS
            if (state == State.READY && !allOut && now < leaveBy) {
                main.postDelayed(this, 50)
                return
            }
            shutDown(allOut)
            val wasFinding = finding
            finding = false
            if (state != State.OFF || wasFinding) state = State.OFF
        }
    }

    private fun stay() {
        leaving = false
        main.removeCallbacks(leave)
    }

    /** Forgets a press that is still waiting for the link. For when the screen it was made on is gone. */
    fun cancelWaiting() {
        if (state == State.READY || waiting.isEmpty()) return
        listener.onLog("${waiting.last().label} dropped, another screen was opened")
        main.removeCallbacks(waitedTooLong)
        dropWaiting()
        listener.onWaiting(null)
    }

    /** Android has turned Bluetooth off, which ends any link or search without always saying so. */
    fun bluetoothOff() = giveUp(Problem.BLUETOOTH_OFF, "Bluetooth was turned off")

    fun blink() = press(Press("Blink", ALERT, { listOf(byteArrayOf(2)) }) {})

    /** [message] is asked for when it goes out, after every earlier press has been reported as done. */
    fun send(label: String, done: (Boolean) -> Unit = {}, message: () -> ByteArray) {
        if (finding) return done(false)   // never through a puck the user hasn't said yes to
        press(Press(label, IR_CODE, { PuckMessage.chunks(message()) }, done))
    }

    private fun press(press: Press) {
        if (state == State.READY) {
            waiting.addLast(press)
            pump()
            return
        }
        waiting.lastOrNull()?.let { listener.onLog("${it.label} replaced by a newer tap while connecting") }
        dropWaiting()
        waiting.addLast(press)
        showWaiting(press)
        connect()
    }

    private fun showWaiting(press: Press) {
        listener.onWaiting(press.label)
        main.removeCallbacks(waitedTooLong)
        main.postDelayed(waitedTooLong, (press.at + PRESS_LIFETIME_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0))
    }

    private fun dropWaiting() {
        val dropped = waiting.toList()
        waiting.clear()
        dropped.forEach { it.done(false) }
    }

    private val waitedTooLong = Runnable {
        if (state == State.READY || waiting.isEmpty()) return@Runnable
        listener.onLog("${waiting.last().label} dropped, pressed too long ago")
        dropWaiting()
        listener.onWaiting(null)
    }

    // --- finding the puck ---

    private var scanning: AutoCloseable? = null

    private val scanTimeout = Runnable {
        if (state != State.SCANNING) return@Runnable
        val nothingNew = saved in heard || heard.keys.any { it in rejected }
        giveUp(if (nothingNew) Problem.NO_OTHER else Problem.NOT_FOUND, if (nothingNew) "No other puck found" else "No puck found")
    }

    private fun search() {
        state = State.SCANNING
        listener.onLog("Looking for a puck")
        heard.clear()
        scan()
    }

    private val scanAgain = Runnable { if (state == State.SCANNING) scan() }

    private fun scan() {
        scanning = radio.scan(null, { address, signal ->
            if (state == State.SCANNING) {
                val first = strongest() == null
                heard[address] = signal
                // The nearest is most likely the one that's meant, so give the others a moment too.
                if (first && strongest() != null) {
                    main.removeCallbacks(scanTimeout)
                    main.postDelayed(pick, PICK_MS)
                }
            }
        }, { error ->
            if (error == TOO_MANY_SCANS && state == State.SCANNING) {
                listener.onLog("Android wants a pause between searches")
                stopScan()
                main.postDelayed(scanAgain, SCAN_PAUSE_MS)
            } else if (state == State.SCANNING) {
                giveUp(Problem.NOT_FOUND, "Scan failed (error $error)")
            }
        })
            ?: return giveUp(Problem.BLUETOOTH_OFF, "Bluetooth is off")
        main.postDelayed(scanTimeout, SCAN_MS)
    }

    private fun strongest() = heard.filterKeys { it != saved && it !in rejected && it !in notPucks }.maxByOrNull { it.value }

    private val pick = Runnable {
        val (address, signal) = strongest() ?: return@Runnable
        if (state != State.SCANNING) return@Runnable
        stopScan()
        listener.onLog("Found a puck, signal $signal dBm" + if (heard.size > 1) ", ${heard.size} in reach" else "")
        candidate = address
        startConnecting(address)
    }

    private fun stopScan() {
        main.removeCallbacks(scanTimeout)
        main.removeCallbacks(pick)
        main.removeCallbacks(scanAgain)
        scanning?.close()
        scanning = null
    }

    // --- connecting ---

    /**
     * Scanning for the puck while connecting to it seemed to get through sooner. The puck announces itself only every
     * 1.2 s and the phone misses many of those. The results aren't used. Typical wait
     * over 7 connections each: 5.3 s without it, 2.8 s with it.
     */
    private var listening: AutoCloseable? = null

    private fun startListening(address: String) {
        listening = radio.scan(address, { _, _ -> }, { })
    }

    private fun stopListening() {
        listening?.close()
        listening = null
    }

    private val connectTimeout = Runnable { if (state == State.CONNECTING) retry("no answer") }

    private fun startConnecting(address: String) {
        attempts = 0
        startedAt = SystemClock.elapsedRealtime()
        startListening(address)
        open(address)
    }

    private fun open(address: String) {
        attempts++
        triedAt = SystemClock.elapsedRealtime()
        state = State.CONNECTING
        busy = false
        toRead.clear()
        main.postDelayed(connectTimeout, ANSWER_MS)
        line = radio.open(address, events)
    }

    private var triedAt = 0L
    private var openAgain: Runnable? = null

    private fun retry(why: String) {
        val address = line?.address
        closeLine()
        if (address != null && SystemClock.elapsedRealtime() - startedAt < KEEP_TRYING_MS) {
            listener.onLog("Connection attempt $attempts failed ($why), trying again")
            // An attempt that fails at once would fail a hundred times over.
            if (SystemClock.elapsedRealtime() - triedAt > 200) return open(address)
            openAgain = Runnable { if (state == State.CONNECTING) open(address) }.also { main.postDelayed(it, 300) }
        } else {
            giveUp(if (finding) Problem.WONT_CONNECT else Problem.NO_ANSWER, "Could not connect ($why)")
        }
    }

    private fun giveUp(problem: Problem, message: String) {
        shutDown()
        listener.onLog(message)
        state = State.OFF
        listener.onProblem(problem)
    }

    /** [clean] means that everything sent has surely arrived. */
    private fun shutDown(clean: Boolean = false) {
        stay()
        if (!clean) rememberCut()
        if (finding) forgetInfo()
        stopScan()
        stopListening()
        closeLine()
        dropWaiting()
        main.removeCallbacks(waitedTooLong)
    }

    /** Notes that this puck may hold part of a code. Kept on the phone, because the puck doesn't forget it either. */
    private fun rememberCut() {
        val address = line?.address ?: return
        if (state == State.READY && SystemClock.elapsedRealtime() - lastCodeAt < CUT_MS) prefs.edit().putString(KEY_CUT, address).apply()
    }

    private fun closeLine() {
        main.removeCallbacks(connectTimeout)
        main.removeCallbacks(noReply)
        openAgain?.let(main::removeCallbacks)
        line?.close()
        line = null
        busy = false
        refusals = 0
        lastCodeAt = 0   // the next line may be to another puck
    }

    private val events = object : Radio.Events {
        override fun onConnected() {
            // The puck answered, so give the service list its own time.
            main.removeCallbacks(connectTimeout)
            main.postDelayed(connectTimeout, SERVICES_MS)
            if (line?.listServices() != true) retry("could not list services")
        }

        override fun onClosed(status: Int) = if (state == State.CONNECTING) retry("status $status") else dropped("status $status")

        override fun onServices(status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return retry("service list failed, status $status")
            val puck = line ?: return
            if (!puck.has(IR_CODE) || !puck.has(ALERT)) {
                // The user's own puck is one, so Android must have got its list wrong.
                if (!finding) return retry("incomplete service list")
                notPucks += puck.address
                return giveUp(Problem.NOT_A_PUCK, "That device is not a puck we understand")
            }
            main.removeCallbacks(connectTimeout)
            stopListening()
            listener.onLog("Connected in ${SystemClock.elapsedRealtime() - startedAt} ms")
            state = State.READY
            toRead.addAll(listOf(BATTERY, FIRMWARE))
            pump()
        }

        override fun onWritten(status: Int) {
            replied()
            val press = waiting.firstOrNull() ?: return
            if (status != BluetoothGatt.GATT_SUCCESS) return dropped("${press.label} failed, status $status")
            if (++press.next == press.chunks.size) {
                waiting.removeFirst()
                val bytes = press.chunks.sumOf { it.size }
                listener.onLog("Sent ${press.label}: $bytes bytes, ${SystemClock.elapsedRealtime() - press.at} ms after the tap")
                if (!press.isCleanUp) listener.onSent()
                press.done(true)
            }
            pump()
        }

        override fun onRead(part: UUID, value: ByteArray, status: Int) = readDone(part, value, status)
    }

    private fun cleanUp() = Press("clean-up", IR_CODE, { PuckMessage.cleanUp }) { if (it) prefs.edit().remove(KEY_CUT).apply() }
        .apply { isCleanUp = true }

    /** The link broke, or stopped working, which comes to the same thing: only a new one is sure to work. */
    private fun dropped(why: String) {
        listener.onLog("Link closed ($why). The next press reconnects.")
        if (leaving) {
            shutDown()
            finding = false
            state = State.OFF
            return
        }
        if (finding) return giveUp(Problem.WONT_CONNECT, "Lost the puck that was found")
        rememberCut()
        closeLine()
        state = State.OFF
        val now = SystemClock.elapsedRealtime()
        waiting.removeAll { it.isCleanUp }   // the next press adds a new one
        // Not sent again: the puck may have got nearly all of it, and twice "power" is worse than none.
        waiting.firstOrNull()?.takeIf { it.started }?.let {
            waiting.removeFirst()
            listener.onLog("${it.label} was cut off part way")
            it.done(false)
        }
        while (waiting.size > 1 || waiting.firstOrNull()?.let { now - it.at > PRESS_LIFETIME_MS } == true) {
            val old = waiting.removeFirst()
            listener.onLog("${old.label} dropped, the link was lost before it went out")
            old.done(false)
        }
        waiting.firstOrNull()?.let {
            connect()
            // connect() gives up at once when Bluetooth is off, which drops the press.
            if (waiting.isNotEmpty()) showWaiting(it)
        }
    }

    private val noReply = Runnable { if (state == State.READY && busy) dropped("Android never answered") }

    private fun waitForReply() {
        busy = true
        main.postDelayed(noReply, REPLY_MS)
    }

    private fun replied() {
        busy = false
        refusals = 0
        main.removeCallbacks(noReply)
    }

    private fun readDone(uuid: UUID, value: ByteArray, status: Int) {
        replied()
        if (status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty()) {
            if (uuid == BATTERY) battery = value[0].toInt() and 0xFF
            if (uuid == FIRMWARE) firmware = value.toString(Charsets.US_ASCII).trim('\u0000', ' ')
        }
        pump()
    }

    /** Android allows one Bluetooth operation at a time. Presses go first, then battery and version reads. */
    private fun pump() {
        val puck = line ?: return
        if (busy || state != State.READY) return
        val now = SystemClock.elapsedRealtime()
        while (waiting.firstOrNull()?.let { !it.started && now - it.at > PRESS_LIFETIME_MS } == true) {
            val old = waiting.removeFirst()
            listener.onLog("${old.label} dropped, pressed too long ago")
            old.done(false)
        }
        if (waiting.firstOrNull()?.let { it.uuid == IR_CODE && !it.started && !it.isCleanUp } == true && prefs.getString(KEY_CUT, null) == puck.address) {
            waiting.addFirst(cleanUp())
        }
        val press = waiting.firstOrNull()
        if (press != null) {
            if (press.chunks.sumOf { it.size } > PuckMessage.PUCK2_MAX_BYTES && !press.isCleanUp) {
                waiting.removeFirst()
                listener.onLog("${press.label} is too long; the PUCK 2 drops anything over ${PuckMessage.PUCK2_MAX_BYTES} bytes")
                press.done(false)
                main.post { pump() }
                return
            }
            val result = puck.write(press.uuid, press.chunks[press.next])
            if (result == BluetoothStatusCodes.SUCCESS) {
                press.started = true
                if (press.uuid == IR_CODE) lastCodeAt = now
                waitForReply()
            } else if (++refusals <= MOST_REFUSALS) {
                // Refused pieces never left the phone, so the same one can be offered again.
                busy = true
                main.postDelayed({
                    if (puck === line) {
                        busy = false
                        pump()
                    }
                }, 50)
            } else {
                dropped("${press.label} could not be sent, code $result")
            }
            return
        }
        while (!busy && toRead.isNotEmpty()) if (puck.read(toRead.removeFirst())) waitForReply()
        val info = battery to firmware
        if (!busy && info != told && info != (null to null)) {
            told = info
            listener.onInfo(battery, firmware)
        }
    }

    private companion object {
        const val KEY_ADDRESS = "address"
        /** The address of a puck that may hold part of a code. */
        const val KEY_CUT = "cut"
        const val SCAN_MS = 12_000L
        const val PICK_MS = 2_500L
        /** ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY: Android allows five searches in 30 seconds. */
        const val TOO_MANY_SCANS = 6
        const val SCAN_PAUSE_MS = 5_000L
        /** Starting over is quick, and a stuck attempt rarely recovers by waiting longer. */
        const val ANSWER_MS = 3_000L
        const val KEEP_TRYING_MS = 30_000L
        const val SERVICES_MS = 5_000L
        const val PRESS_LIFETIME_MS = 15_000L
        /** Replies come within a few milliseconds, so this long without one means it won't come. */
        const val REPLY_MS = 4_000L
        const val MOST_REFUSALS = 10
        const val SETTLE_MS = 300L
        const val LEAVE_MS = 2_000L
        /** A lost link is noticed some seconds late, so a code sent this shortly before may not have arrived. */
        const val CUT_MS = 10_000L

        val IR_CODE: UUID = UUID.fromString("0783b03e-8535-b5a0-7140-a304d2495cba")
        val ALERT: UUID = short("2a06")
        val BATTERY: UUID = short("2a19")
        val FIRMWARE: UUID = short("2a26")

        fun short(id: String): UUID = UUID.fromString("0000$id-0000-1000-8000-00805f9b34fb")
    }
}
