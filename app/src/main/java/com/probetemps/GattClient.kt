package com.probetemps

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.UUID

/**
 * A small wrapper around BluetoothGatt that runs one operation at a time
 * (Android drops a request if another is still in flight) and hands every
 * incoming value to [onValue] on the main thread.
 */
@SuppressLint("MissingPermission") // permissions are checked before the service starts
abstract class GattClient(
    protected val context: Context,
    val device: BluetoothDevice,
    private val onDisconnected: (GattClient) -> Unit,
) {
    protected val handler = Handler(Looper.getMainLooper())
    protected var gatt: BluetoothGatt? = null
    private val queue = ArrayDeque<() -> Boolean>()
    private var busy = false
    private var closed = false
    private val opTimeout = Runnable { Log.w(TAG, "op timed out"); busy = false; next() }

    abstract val tag: String
    protected abstract fun onReady(g: BluetoothGatt)
    protected abstract fun onValue(uuid: UUID, value: ByteArray)

    fun connect() {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        gatt?.let { it.disconnect(); it.close() }
        gatt = null
    }

    // ---- queue ----
    private fun enqueue(op: () -> Boolean) {
        handler.post {
            queue.addLast(op)
            if (!busy) next()
        }
    }

    private fun next() {
        handler.removeCallbacks(opTimeout)
        while (queue.isNotEmpty()) {
            val op = queue.removeFirst()
            if (op()) {
                busy = true
                handler.postDelayed(opTimeout, 3000)
                return
            }
        }
        busy = false
    }

    private fun opDone() = handler.post { busy = false; next() }

    protected fun char(service: UUID, uuid: UUID): BluetoothGattCharacteristic? =
        gatt?.getService(service)?.getCharacteristic(uuid)

    protected fun enableNotify(ch: BluetoothGattCharacteristic) = enqueue {
        val g = gatt ?: return@enqueue false
        val props = ch.properties
        val notify = props and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
        val indicate = props and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
        if (!notify && !indicate) return@enqueue false
        g.setCharacteristicNotification(ch, true)
        val cccd = ch.getDescriptor(CCCD) ?: return@enqueue false
        val value = if (notify) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            cccd.value = value
            @Suppress("DEPRECATION")
            g.writeDescriptor(cccd)
        }
    }

    protected fun write(ch: BluetoothGattCharacteristic, value: ByteArray) = enqueue {
        val g = gatt ?: return@enqueue false
        val type = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(ch, value, type) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            ch.writeType = type
            @Suppress("DEPRECATION")
            ch.value = value
            @Suppress("DEPRECATION")
            g.writeCharacteristic(ch)
        }
    }

    protected fun read(ch: BluetoothGattCharacteristic) = enqueue {
        gatt?.readCharacteristic(ch) ?: false
    }

    protected fun requestMtu(mtu: Int) = enqueue { gatt?.requestMtu(mtu) ?: false }

    // ---- callbacks (arrive on a binder thread; hop to main) ----
    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (closed) return@post
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    Log.i(TAG, "$tag connected")
                    handler.postDelayed({ g.discoverServices() }, 600)
                } else {
                    Log.i(TAG, "$tag disconnected (status $status)")
                    onDisconnected(this@GattClient)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            handler.post { if (!closed) onReady(g) }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = opDone().let { }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = opDone().let { }
        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) = opDone().let { }

        // Android 13+
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            deliver(ch.uuid, value); opDone()
        }

        @Deprecated("Android 12 and older")
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                deliver(ch.uuid, ch.value ?: ByteArray(0))
                opDone()
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            deliver(ch.uuid, value)
        }

        @Deprecated("Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                deliver(ch.uuid, ch.value ?: ByteArray(0))
            }
        }
    }

    private fun deliver(uuid: UUID, value: ByteArray) {
        val copy = value.copyOf()
        handler.post { if (!closed) onValue(uuid, copy) }
    }

    companion object {
        const val TAG = "ProbeTemps"
        val CCCD: UUID = short16("2902")
    }
}
