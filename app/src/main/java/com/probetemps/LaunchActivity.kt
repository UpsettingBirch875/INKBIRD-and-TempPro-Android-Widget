package com.probetemps

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * Invisible step behind a widget tap. It asks for the Bluetooth permission the
 * first time, starts the widget's background reader, then opens the thermometer's
 * own app. (The app icon opens MainActivity, "Probe Debug", instead.)
 */
class LaunchActivity : Activity() {

    private val key get() = intent.getStringExtra(EXTRA_KEY)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val missing = missingPermissions()
        if (missing.isEmpty()) proceed() else requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        proceed()
    }

    private fun proceed() {
        if (bluetoothAllowed()) {
            ProbeService.start(this)
        } else {
            Toast.makeText(this, "The widget needs the Nearby devices permission to read the thermometers", Toast.LENGTH_LONG).show()
        }

        val k = key
        if (k != null) {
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
