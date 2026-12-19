package com.probetemps

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The app screen: start/stop reading, switch °F/°C, and see the live readings. */
class MainActivity : Activity() {

    private lateinit var readings: TextView
    private lateinit var startStop: Button
    private lateinit var units: Button

    private val refresh: () -> Unit = { runOnUiThread { render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ProbeStore.running) ProbeStore.load(this)

        val pad = (20 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        col.addView(TextView(this).apply {
            text = "Probe Temps"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = "Reads your TempSpike TP963 and INKBIRD ING14 over Bluetooth and shows " +
                "the temps on your Home screen widget.\n\n" +
                "Close the Temp Pro and INKBIRD apps first: each thermometer talks to one app at a time."
            textSize = 15f
            setPadding(0, pad / 2, 0, pad)
        })
        startStop = Button(this).apply { setOnClickListener { toggle() } }
        col.addView(startStop, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        units = Button(this).apply {
            setOnClickListener {
                ProbeStore.setUseF(this@MainActivity, !ProbeStore.useF(this@MainActivity))
                ProbeWidget.updateAll(this@MainActivity)
                render()
            }
        }
        col.addView(units, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        readings = TextView(this).apply {
            textSize = 17f
            setPadding(0, pad, 0, pad)
            gravity = Gravity.START
        }
        col.addView(readings)
        col.addView(TextView(this).apply {
            text = "To add the widget: touch and hold your Home screen, tap Widgets, then find Probe Temps."
            textSize = 14f
            alpha = 0.7f
        })
        setContentView(ScrollView(this).apply { addView(col) })

        if (intent.getBooleanExtra(EXTRA_AUTOSTART, false) && !ProbeStore.running) start()
    }

    override fun onResume() {
        super.onResume()
        ProbeStore.addListener(refresh)
        render()
    }

    override fun onPause() {
        ProbeStore.removeListener(refresh)
        super.onPause()
    }

    private fun render() {
        val useF = ProbeStore.useF(this)
        startStop.text = if (ProbeStore.running) "Stop reading" else "Start reading"
        units.text = if (useF) "Showing °F (tap for °C)" else "Showing °C (tap for °F)"
        readings.text = ProbeStore.all().joinToString("\n\n") { (_, d) ->
            val head = "${d.title}: ${if (ProbeStore.running) ProbeService.statusWord(d.status) else "Off"}"
            val lines = d.probes.filter { it.present }.joinToString("\n") { p ->
                val grill = p.ambientC?.let { "   grill ${ProbeStore.format(it, useF)}" } ?: ""
                val bat = p.battery?.let { "   battery $it%" } ?: ""
                "  Probe ${p.number}: ${ProbeStore.format(p.tipC, useF)}$grill$bat"
            }
            if (lines.isEmpty()) head else "$head\n$lines"
        }
    }

    private fun toggle() {
        if (ProbeStore.running) {
            ProbeService.stop(this)
            render()
        } else start()
    }

    // ---- permissions ----
    private fun neededPermissions(): List<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            list += Manifest.permission.BLUETOOTH_SCAN
            list += Manifest.permission.BLUETOOTH_CONNECT
        } else {
            list += Manifest.permission.ACCESS_FINE_LOCATION
            list += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
        return list.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    @SuppressLint("MissingPermission")
    private fun start() {
        val missing = neededPermissions()
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQ_PERMS)
            return
        }
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter != null && !adapter.isEnabled) {
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_BT)
            return
        }
        ProbeService.start(this)
        startStop.postDelayed({ render() }, 300)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode != REQ_PERMS) return
        val btOk = permissions.indices.all { i ->
            permissions[i] == Manifest.permission.POST_NOTIFICATIONS || results[i] == PackageManager.PERMISSION_GRANTED
        }
        if (btOk) start() else readings.text =
            "Bluetooth permission is needed to read the thermometers. You can allow it in Settings, Apps, Probe Temps, Permissions."
    }

    @Deprecated("simple use")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_BT && resultCode == RESULT_OK) start()
    }

    companion object {
        const val EXTRA_AUTOSTART = "autostart"
        private const val REQ_PERMS = 1
        private const val REQ_BT = 2
    }
}
