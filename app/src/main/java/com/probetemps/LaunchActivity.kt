package com.probetemps

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * Invisible step behind a widget tap (and the one-time setup icon). It asks for the
 * Bluetooth permission the first time, starts the widget's background reader, then
 * opens the thermometer's own app. It has no screen of its own.
 */
class LaunchActivity : Activity() {

    private val key get() = intent.getStringExtra(EXTRA_KEY)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val missing = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) proceed() else requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        proceed()
    }

    private fun proceed() {
        val btOk = Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (btOk) {
            ProbeService.start(this)
        } else {
            Toast.makeText(this, "The widget needs the Nearby devices permission to read the thermometers", Toast.LENGTH_LONG).show()
        }

        val k = key
        if (k == null) {
            // Opened from the setup icon: nothing to open, just point to the widget.
            Toast.makeText(this, "Ready. Add the Probe Temps widget to your Home screen.", Toast.LENGTH_LONG).show()
        } else {
            val d = ProbeStore.get(k)
            val open = packageManager.getLaunchIntentForPackage(d.appPackage)
            if (open != null) startActivity(open)
            else Toast.makeText(this, "${d.appName} isn't installed", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    companion object {
        const val EXTRA_KEY = "key"
    }
}
