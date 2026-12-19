package com.probetemps

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.UUID

/**
 * A read-only GATT client that joins a Bluetooth connection another app on the
 * phone (TempPro or INKBIRD) already has open. Android shares one link between
 * all apps connected to the same device. This client never writes anything to the
 * thermometer: it registers locally for the notifications the official app already
 * turned on, and reads values. Reads run one at a time, as Android requires.
 */
@SuppressLint("MissingPermission") // the service checks BLUETOOTH_CONNECT before creating clients
abstract class GattClient(
    protected val context: Context,
    val device: BluetoothDevice,
    private val onDisconnected: (GattClient) -> Unit,
    private val onWrongDevice: (GattClient) -> Unit,
) {
    protected val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private val queue = ArrayDeque<BluetoothGattCharacteristic>()
    private var busy = false
    private var closed = false
    private val readTimeout = Runnable { busy = false; next() }

    abstract val tag: String
    /** Whether the device has the Bluetooth service that proves it's the right kind of thermometer. */
    protected abstract fun matches(g: BluetoothGatt): Boolean

    // For the status screen.
    @Volatile var state = "joining"
    @Volatile var messages = 0
    @Volatile var lastData = ""
    /** Count and last copy of each kind of message (by its first byte), for the Debug screen. */
    val kinds = linkedMapOf<String, Pair<Int, String>>()
    protected abstract fun onReady(g: BluetoothGatt)
    protected abstract fun onValue(uuid: UUID, value: ByteArray)

    /**
     * Whether this client rides along without holding the link. Android drops such a
     * client the moment the official app's connection ends, so the thermometer is never
     * kept busy by the widget and the app can always find it again.
     */
    @Volatile var ridesAlong = false
        private set

    /** Last time each characteristic sent a notification by itself. */
    private val lastNotify = mutableMapOf<UUID, Long>()

    protected fun notifiedWithin(uuid: UUID, ms: Long): Boolean =
        (lastNotify[uuid] ?: 0L) > System.currentTimeMillis() - ms

    fun connect() {
        gatt = connectRidingAlong()
            ?: device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE).also { ridesAlong = false }
    }

    /**
     * Android's "opportunistic" GATT client: joins an existing connection but never
     * holds it or starts one. Not public API, so it's looked up at run time; phones that
     * don't offer it fall back to a normal client (the reader then steps out regularly).
     */
    private fun connectRidingAlong(): BluetoothGatt? = runCatching {
        val m = BluetoothDevice::class.java.getMethod(
            "connectGatt", Context::class.java, Boolean::class.javaPrimitiveType, BluetoothGattCallback::class.java,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType, Handler::class.java,
        )
        m.invoke(device, context, false, callback, BluetoothDevice.TRANSPORT_LE, true, BluetoothDevice.PHY_LE_1M_MASK, null)
            as BluetoothGatt?
    }.getOrNull()?.also { ridesAlong = true }

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        gatt?.let { it.disconnect(); it.close() }
        gatt = null
    }

    protected fun char(service: UUID, uuid: UUID): BluetoothGattCharacteristic? =
        gatt?.getService(service)?.getCharacteristic(uuid)

    /** Receive this characteristic's notifications. Local only: nothing is sent to the thermometer. */
    protected fun listen(ch: BluetoothGattCharacteristic) {
        gatt?.setCharacteristicNotification(ch, true)
    }

    protected fun read(ch: BluetoothGattCharacteristic) {
        if (ch.properties and BluetoothGattCharacteristic.PROPERTY_READ == 0) return
        queue.addLast(ch)
        if (!busy) next()
    }

    private fun next() {
        handler.removeCallbacks(readTimeout)
        while (queue.isNotEmpty()) {
            if (gatt?.readCharacteristic(queue.removeFirst()) == true) {
                busy = true
                handler.postDelayed(readTimeout, 3000)
                return
            }
        }
        busy = false
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (closed) return@post
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    Log.i(TAG, "$tag joined the connection")
                    g.discoverServices() // served from the link's cache; nothing new for the thermometer
                } else {
                    Log.i(TAG, "$tag left (status $status)")
                    onDisconnected(this@GattClient)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            handler.post {
                if (closed) return@post
                if (!matches(g)) {
                    state = "not a match"
                    onWrongDevice(this@GattClient)
                } else {
                    state = "joined"
                    onReady(g)
                }
            }
        }

        // Android 13+
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            deliver(ch.uuid, value, readDone = true)
        }

        @Deprecated("Android 12 and older")
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33) deliver(ch.uuid, ch.value ?: ByteArray(0), readDone = true)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            deliver(ch.uuid, value, readDone = false)
        }

        @Deprecated("Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33) deliver(ch.uuid, ch.value ?: ByteArray(0), readDone = false)
        }
    }

    private fun deliver(uuid: UUID, value: ByteArray, readDone: Boolean) {
        val copy = value.copyOf()
        handler.post {
            if (closed) return@post
            if (!readDone) lastNotify[uuid] = System.currentTimeMillis()
            if (copy.isNotEmpty()) {
                messages++
                lastData = copy.joinToString(" ") { "%02x".format(it) }
                val kind = "%02x".format(copy[0])
                if (kind in kinds || kinds.size < 16) kinds[kind] = ((kinds[kind]?.first ?: 0) + 1) to lastData
                onValue(uuid, copy)
            }
            if (readDone) { busy = false; next() }
        }
    }

    companion object {
        const val TAG = "ProbeTemps"
    }
}
