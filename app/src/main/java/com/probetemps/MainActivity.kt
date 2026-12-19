package com.probetemps

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.Date

/**
 * "Probe Debug": the app icon's screen. Shows the same probe temps as the widget,
 * with a Debug button for the reader's status and a gear for Settings.
 * The widget works the same whether or not this screen is ever opened.
 */
class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var cards: LinearLayout
    private lateinit var updated: android.widget.TextView
    private val onChange: () -> Unit = { handler.post { render() } }
    private val tick = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 2_000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Custom.init(this)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            fitsSystemWindows = true
        }

        // Top bar: title and the settings gear.
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            pad(this@MainActivity, 20, 12)
        }
        bar.addView(text("Probe Debug", 22f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_settings)
            background = null
            contentDescription = "Settings"
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(bar)

        cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(this@MainActivity, 16, 0) }
        root.addView(ScrollView(this).apply { addView(cards) }, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            pad(this@MainActivity, 16, 12)
        }
        updated = text("", 12f, MUTED).apply { gravity = Gravity.CENTER_HORIZONTAL }
        bottom.addView(updated)
        bottom.addView(Button(this).apply {
            text = "Debug"
            setOnClickListener { showDebug() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(bottom)

        setContentView(root)
        askPermissions()
    }

    override fun onResume() {
        super.onResume()
        ProbeStore.addListener(onChange)
        handler.post(tick)
    }

    override fun onPause() {
        ProbeStore.removeListener(onChange)
        handler.removeCallbacks(tick)
        super.onPause()
    }

    private fun askPermissions() {
        val missing = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) startReader() else requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        startReader()
    }

    private fun startReader() {
        val ok = Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (ok) runCatching { ProbeService.start(this) }
        render()
    }

    private fun render() {
        if (!::cards.isInitialized) return
        if (!ProbeStore.running) ProbeStore.load(this)
        cards.removeAllViews()
        card(ProbeStore.INKBIRD, slots = (1..Custom.PROBES_PER_COLUMN).toList())
        val tp = ProbeStore.get(ProbeStore.TEMPPRO)
        card(ProbeStore.TEMPPRO, slots = tp.probes.filter { it.present }.map { it.number })

        val newest = ProbeStore.all().map { it.second }.filter { it.status == ProbeStore.Status.LIVE }
            .maxOfOrNull { it.updatedAt } ?: 0
        updated.text = when {
            Build.VERSION.SDK_INT >= 31 &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED ->
                "Allow Nearby devices for Probe Debug in your phone's settings"
            newest > 0 -> "Updated ${DateFormat.getTimeFormat(this).format(Date(newest))}"
            else -> ""
        }
    }

    private fun card(key: String, slots: List<Int>) {
        val d = ProbeStore.get(key)
        val color = Custom.color(key)
        val live = d.status == ProbeStore.Status.LIVE
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_bg)
            pad(this@MainActivity, 18, 14)
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(Custom.title(key), 16f, color, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(text(if (live) "● Live" else "● Not connected", 13f, if (live) 0xFF3DDC84.toInt() else MUTED))
        c.addView(head)

        when {
            !live -> c.addView(text("Open the ${d.appName} app and connect your thermometer.", 14f, MUTED).apply {
                setPadding(0, dp(10), 0, dp(4))
            })
            slots.isEmpty() -> c.addView(text("Connected. Waiting for a probe.", 14f, MUTED).apply {
                setPadding(0, dp(10), 0, dp(4))
            })
            else -> slots.forEach { n ->
                val p = d.probes.firstOrNull { it.number == n }
                val has = p != null && p.present && p.tipC != null
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(10), 0, 0)
                }
                row.addView(text(Custom.probeLabel(key, n), 15f, MUTED), LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(text(if (has) ProbeStore.format(p!!.tipC) else "—", 24f, if (has) color else MUTED, bold = true))
                c.addView(row)
            }
        }
        cards.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }
}
