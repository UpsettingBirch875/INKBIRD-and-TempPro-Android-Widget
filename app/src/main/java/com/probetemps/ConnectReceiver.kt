package com.probetemps

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Android announces each new Bluetooth link. When TempPro or INKBIRD connects to a
 * thermometer (however you opened that app), this starts the widget's reader so it
 * can read along. Android allows a background reader to start from this broadcast.
 */
class ConnectReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED || ProbeStore.running) return
        if (Build.VERSION.SDK_INT >= 31 &&
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return
        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        val name = runCatching { device?.name }.getOrNull()
        ProbeStore.load(ctx) // also loads remembered addresses, for a thermometer Android lost the name of
        if (Ing14Protocol.isNameMatch(name) || ThermoProClient.isNameMatch(name) ||
            (device != null && ProbeStore.keyForAddress(device.address) != null)
        ) {
            runCatching { ProbeService.start(ctx) }
        }
    }
}
