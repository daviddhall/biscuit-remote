package dev.diypuck.remote

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import java.util.UUID

/**
 * One Bluetooth link to one puck. Everything runs on the main thread; Android's callbacks are posted to it.
 *
 * A press made while disconnected is kept, the link is made, and then the press is sent. Only the latest such press is
 * kept, so impatient taps don't reach the TV in a burst. Presses older than [PRESS_LIFETIME_MS] are dropped, so a TV
 * never reacts to something pressed long ago.
 *
 * A code must never stop halfway: the puck keeps the first part and spoils what follows. So leaving waits until the code
 * is out, and if the link breaks anyway, the next connection starts with [PuckMessage.cleanUp].
 *
 * The caller must hold BLUETOOTH_SCAN and BLUETOOTH_CONNECT before calling anything here.
 */
@SuppressLint("MissingPermission")
class PuckLink(private val context: Context, private val listener: Listener) {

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
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    private var gatt: BluetoothGatt? = null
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

    var state = State.OFF
        private set(value) {
            field = value
            listener.onState(value)
        }

    /** Connected with nothing waiting to go out. */
    val idle get() = state == State.READY && waiting.isEmpty()

    fun connect() {
        stay()
        if (state != State.OFF) return
        val bluetooth = adapter
        if (bluetooth == null || !bluetooth.isEnabled) {
            return giveUp(Problem.BLUETOOTH_OFF, "Bluetooth is off. Turn it on and try again.")
        }
        attempts = 0
        startedAt = SystemClock.elapsedRealtime()
        val saved = prefs.getString(KEY_ADDRESS, null)
        if (saved == null) return scan()
        startListening(saved)
        open(bluetooth.getRemoteDevice(saved))
    }

    /** Forget the saved puck, so the next [connect] takes the first one it finds. */
    fun forget() {
        shutDown()
        if (state != State.OFF) state = State.OFF
        prefs.edit().remove(KEY_ADDRESS).apply()
        battery = null
        firmware = null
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
            if (state != State.OFF) state = State.OFF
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
    fun send(label: String, done: (Boolean) -> Unit = {}, message: () -> ByteArray) =
        press(Press(label, IR_CODE, { PuckMessage.chunks(message()) }, done))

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

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            main.post {
                if (state != State.SCANNING) return@post
                stopScan()
                listener.onLog("Found a puck, signal ${result.rssi} dBm")
                open(result.device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            main.post {
                if (state == State.SCANNING) giveUp(Problem.NOT_FOUND, "Scan failed (error $errorCode)")
            }
        }
    }

    private val scanTimeout = Runnable {
        if (state == State.SCANNING) giveUp(Problem.NOT_FOUND, "No puck found. Is the battery in, and is the old PUCK app closed?")
    }

    private fun scan() {
        val scanner = adapter?.bluetoothLeScanner ?: return giveUp(Problem.BLUETOOTH_OFF, "Bluetooth is off")
        state = State.SCANNING
        listener.onLog("Looking for a puck")
        // Either is enough. Other models (PUCKmed, PUCKpro) have the same service under another name.
        val filters = listOf(
            ScanFilter.Builder().setDeviceName(NAME).build(),
            ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(filters, settings, scanCallback)
        main.postDelayed(scanTimeout, SCAN_MS)
    }

    private fun stopScan() {
        main.removeCallbacks(scanTimeout)
        if (state == State.SCANNING) adapter?.bluetoothLeScanner?.stopScan(scanCallback)
    }

    // --- connecting ---

    /**
     * Scanning for the puck while connecting to it seemed to get through sooner. The puck announces itself only every
     * 1.2 s and the phone misses many of those. The results aren't used. Typical wait
     * over 7 connections each: 5.3 s without it, 2.8 s with it.
     */
    private val listening = object : ScanCallback() {}
    private var isListening = false

    private fun startListening(address: String) {
        val scanner = adapter?.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder().setDeviceAddress(address).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(listOf(filter), settings, listening)
        isListening = true
    }

    private fun stopListening() {
        if (isListening) adapter?.bluetoothLeScanner?.stopScan(listening)
        isListening = false
    }

    private val connectTimeout = Runnable { if (state == State.CONNECTING) retry("no answer") }

    private fun open(device: BluetoothDevice) {
        attempts++
        state = State.CONNECTING
        busy = false
        toRead.clear()
        main.postDelayed(connectTimeout, ANSWER_MS)
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    private fun retry(why: String) {
        val device = gatt?.device
        closeGatt()
        if (device != null && SystemClock.elapsedRealtime() - startedAt < KEEP_TRYING_MS) {
            listener.onLog("Connection attempt $attempts failed ($why), trying again")
            open(device)
        } else {
            giveUp(Problem.NO_ANSWER, "Could not connect ($why). Is the puck nearby, and is the old PUCK app closed?")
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
        stopScan()
        stopListening()
        closeGatt()
        dropWaiting()
        main.removeCallbacks(waitedTooLong)
    }

    /** Notes that this puck may hold part of a code. Kept on the phone, because the puck doesn't forget it either. */
    private fun rememberCut() {
        val address = gatt?.device?.address ?: return
        if (state == State.READY && SystemClock.elapsedRealtime() - lastCodeAt < CUT_MS) prefs.edit().putString(KEY_CUT, address).apply()
    }

    private fun closeGatt() {
        main.removeCallbacks(connectTimeout)
        main.removeCallbacks(noReply)
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        busy = false
    }

    private val callback = object : BluetoothGattCallback() {
        /** Runs [block] on the main thread, unless this link has been replaced or closed meanwhile. */
        private fun onMain(from: BluetoothGatt, block: () -> Unit) {
            main.post { if (from === gatt) block() }
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = onMain(g) {
            when {
                newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS -> {
                    // The puck answered, so give the service list its own time.
                    main.removeCallbacks(connectTimeout)
                    main.postDelayed(connectTimeout, SERVICES_MS)
                    if (!g.discoverServices()) retry("could not list services")
                }
                state == State.CONNECTING -> retry("status $status")
                else -> dropped("status $status")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = onMain(g) {
            if (status != BluetoothGatt.GATT_SUCCESS) return@onMain retry("service list failed, status $status")
            if (find(g, IR_CODE) == null || find(g, ALERT) == null) {
                prefs.edit().remove(KEY_ADDRESS).apply()
                return@onMain giveUp(Problem.NOT_A_PUCK, "That device is not a puck we understand")
            }
            main.removeCallbacks(connectTimeout)
            stopListening()
            prefs.edit().putString(KEY_ADDRESS, g.device.address).apply()
            // Faster link while in use; the puck may ask for a slower one later.
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            listener.onLog("Connected in ${SystemClock.elapsedRealtime() - startedAt} ms")
            // Before the state changes: hearing "ready" makes the setup screen ask for a blink at once.
            if (prefs.getString(KEY_CUT, null) == g.device.address) waiting.addFirst(cleanUp())
            state = State.READY
            toRead.addAll(listOf(BATTERY, FIRMWARE))
            pump()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = onMain(g) {
            replied()
            val press = waiting.firstOrNull() ?: return@onMain
            if (status != BluetoothGatt.GATT_SUCCESS) return@onMain dropped("${press.label} failed, status $status")
            if (++press.next == press.chunks.size) {
                waiting.removeFirst()
                val bytes = press.chunks.sumOf { it.size }
                listener.onLog("Sent ${press.label}: $bytes bytes, ${SystemClock.elapsedRealtime() - press.at} ms after the tap")
                if (!press.isCleanUp) listener.onSent()
                press.done(true)
            }
            pump()
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) = onMain(g) { readDone(c.uuid, value, status) }

        /** Android 12 calls this one instead. */
        @Deprecated("Replaced in Android 13")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            val value = c.value?.copyOf() ?: ByteArray(0)
            onMain(g) { readDone(c.uuid, value, status) }
        }
    }

    private fun cleanUp() = Press("clean-up", IR_CODE, { PuckMessage.cleanUp }) { if (it) prefs.edit().remove(KEY_CUT).apply() }
        .apply { isCleanUp = true }

    /** The link broke, or stopped working, which comes to the same thing: only a new one is sure to work. */
    private fun dropped(why: String) {
        listener.onLog("Link closed ($why). The next press reconnects.")
        if (leaving) {
            shutDown()
            state = State.OFF
            return
        }
        rememberCut()
        closeGatt()
        state = State.OFF
        val now = SystemClock.elapsedRealtime()
        waiting.removeAll { it.isCleanUp }   // the next link adds a new one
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
        if (toRead.isEmpty() && (battery != null || firmware != null)) listener.onInfo(battery, firmware)
        pump()
    }

    /** Android allows one Bluetooth operation at a time. Presses go first, then battery and version reads. */
    private fun pump() {
        val g = gatt ?: return
        if (busy || state != State.READY) return
        val now = SystemClock.elapsedRealtime()
        while (waiting.firstOrNull()?.let { !it.started && now - it.at > PRESS_LIFETIME_MS } == true) {
            val old = waiting.removeFirst()
            listener.onLog("${old.label} dropped, pressed too long ago")
            old.done(false)
        }
        val press = waiting.firstOrNull()
        if (press != null) {
            val target = find(g, press.uuid) ?: return
            if (press.chunks.sumOf { it.size } > PuckMessage.PUCK2_MAX_BYTES && !press.isCleanUp) {
                waiting.removeFirst()
                listener.onLog("${press.label} is too long; the PUCK 2 drops anything over ${PuckMessage.PUCK2_MAX_BYTES} bytes")
                press.done(false)
                main.post { pump() }
                return
            }
            val result = write(g, target, press.chunks[press.next])
            if (result == BluetoothStatusCodes.SUCCESS) {
                press.started = true
                if (press.uuid == IR_CODE) lastCodeAt = now
                waitForReply()
            } else if (++refusals <= MOST_REFUSALS) {
                // Refused pieces never left the phone, so the same one can be offered again.
                main.postDelayed({ if (g === gatt) pump() }, 50)
            } else {
                dropped("${press.label} could not be sent, code $result")
            }
            return
        }
        while (!busy && toRead.isNotEmpty()) if (find(g, toRead.removeFirst())?.let(g::readCharacteristic) == true) waitForReply()
    }

    @Suppress("DEPRECATION")   // Android 12 only has the old way
    private fun write(g: BluetoothGatt, target: BluetoothGattCharacteristic, piece: ByteArray): Int {
        val type = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return g.writeCharacteristic(target, piece, type)
        target.writeType = type
        target.value = piece
        return if (g.writeCharacteristic(target)) BluetoothStatusCodes.SUCCESS else BluetoothStatusCodes.ERROR_UNKNOWN
    }

    private fun find(g: BluetoothGatt, uuid: UUID): BluetoothGattCharacteristic? =
        g.services.firstNotNullOfOrNull { it.getCharacteristic(uuid) }

    private companion object {
        const val NAME = "PUCK"
        const val KEY_ADDRESS = "address"
        /** The address of a puck that may hold part of a code. */
        const val KEY_CUT = "cut"
        const val SCAN_MS = 12_000L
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

        val SERVICE: UUID = UUID.fromString("0783b03e-8535-b5a0-7140-a304d2495cb7")
        val IR_CODE: UUID = UUID.fromString("0783b03e-8535-b5a0-7140-a304d2495cba")
        val ALERT: UUID = short("2a06")
        val BATTERY: UUID = short("2a19")
        val FIRMWARE: UUID = short("2a26")

        fun short(id: String): UUID = UUID.fromString("0000$id-0000-1000-8000-00805f9b34fb")
    }
}
