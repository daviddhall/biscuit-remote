package io.github.daviddhall.biscuit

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
import java.util.UUID

/**
 * What [PuckLink] needs from the phone's Bluetooth, and nothing more. Test builds can swap in a pretend one that misbehaves.
 * Everything is called, and answers, on the main thread.
 */
interface Radio {
    val isOn: Boolean

    /** Listens for pucks, or only for the one with this [address]. Null when Bluetooth is off. Close it to stop. */
    fun scan(address: String?, onHeard: (address: String, signal: Int) -> Unit, onFailed: (Int) -> Unit): AutoCloseable?

    fun open(address: String, events: Events): Line

    /** One connection. After [close] it reports nothing any more. */
    interface Line {
        val address: String
        fun listServices(): Boolean
        fun has(part: UUID): Boolean

        /** Returns [BluetoothStatusCodes.SUCCESS] or why not. */
        fun write(part: UUID, piece: ByteArray): Int
        fun read(part: UUID): Boolean
        fun close()
    }

    interface Events {
        fun onConnected()
        fun onClosed(status: Int)
        fun onServices(status: Int)
        fun onWritten(status: Int)
        fun onRead(part: UUID, value: ByteArray, status: Int)
    }
}

/** The caller must hold BLUETOOTH_SCAN and BLUETOOTH_CONNECT before calling anything here. */
@SuppressLint("MissingPermission")
class PhoneRadio(private val context: Context) : Radio {

    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    /** As they came out of the scan, because Android may need more than the address to reach one it doesn't know. */
    private val heard = mutableMapOf<String, BluetoothDevice>()

    override val isOn get() = adapter?.isEnabled == true

    override fun scan(address: String?, onHeard: (String, Int) -> Unit, onFailed: (Int) -> Unit): AutoCloseable? {
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return null
        val filters = if (address != null) listOf(ScanFilter.Builder().setDeviceAddress(address).build()) else listOf(
            // Either is enough. Other models (PUCKmed, PUCKpro) have the same service under another name.
            ScanFilter.Builder().setDeviceName(NAME).build(),
            ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val callback = object : ScanCallback() {
            var closed = false

            override fun onScanResult(callbackType: Int, result: ScanResult) {
                main.post {
                    if (closed) return@post
                    heard[result.device.address] = result.device
                    onHeard(result.device.address, result.rssi)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                main.post { if (!closed) onFailed(errorCode) }
            }
        }
        scanner.startScan(filters, settings, callback)
        return AutoCloseable {
            callback.closed = true
            adapter?.bluetoothLeScanner?.stopScan(callback)
        }
    }

    override fun open(address: String, events: Radio.Events): Radio.Line = PhoneLine(address, events)

    private inner class PhoneLine(override val address: String, private val events: Radio.Events) : BluetoothGattCallback(), Radio.Line {
        private var closed = false
        private val gatt: BluetoothGatt? = (heard[address] ?: adapter?.getRemoteDevice(address))
            ?.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)

        private fun onMain(block: () -> Unit) {
            main.post { if (!closed) block() }
        }

        override fun listServices() = gatt?.discoverServices() == true

        override fun has(part: UUID) = find(part) != null

        private fun find(part: UUID) = gatt?.services?.firstNotNullOfOrNull { it.getCharacteristic(part) }

        @Suppress("DEPRECATION")   // Android 12 only has the old way
        override fun write(part: UUID, piece: ByteArray): Int {
            val line = gatt ?: return BluetoothStatusCodes.ERROR_UNKNOWN
            val target = find(part) ?: return BluetoothStatusCodes.ERROR_UNKNOWN
            val type = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return line.writeCharacteristic(target, piece, type)
            target.writeType = type
            target.value = piece
            return if (line.writeCharacteristic(target)) BluetoothStatusCodes.SUCCESS else BluetoothStatusCodes.ERROR_UNKNOWN
        }

        override fun read(part: UUID) = find(part)?.let { gatt?.readCharacteristic(it) } == true

        override fun close() {
            closed = true
            gatt?.disconnect()
            gatt?.close()
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = onMain {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) events.onConnected()
            else events.onClosed(status)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = onMain {
            // Faster link while in use; the puck may ask for a slower one later.
            if (status == BluetoothGatt.GATT_SUCCESS) g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            events.onServices(status)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = onMain { events.onWritten(status) }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            onMain { events.onRead(c.uuid, value, status) }

        /** Android 12 calls this one instead. */
        @Deprecated("Replaced in Android 13")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            val value = c.value?.copyOf() ?: ByteArray(0)
            onMain { events.onRead(c.uuid, value, status) }
        }
    }

    private companion object {
        const val NAME = "PUCK"
        val SERVICE: UUID = UUID.fromString("0783b03e-8535-b5a0-7140-a304d2495cb7")
    }
}
