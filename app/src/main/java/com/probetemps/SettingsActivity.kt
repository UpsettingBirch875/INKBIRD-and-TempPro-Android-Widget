package com.probetemps

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner

/**
 * Settings: units, each column's name and colour, and for each INKBIRD hub or
 * thermometer and each TempPro thermometer its nickname and its probes' names and icons
 * (and TempPro probes' alarms).
 * Changes are saved and shown on the widget as soon as you leave this screen.
 */
class SettingsActivity : Activity() {

    private lateinit var list: LinearLayout
    private val saves = mutableListOf<() -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Custom.init(this)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        build()
    }

    override fun onPause() {
        saves.forEach { it() }
        ProbeWidget.updateAll(this)
        super.onPause()
    }

    private fun build() {
        saves.clear()
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(this@SettingsActivity, 20, 8) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            fitsSystemWindows = true
        }
        root.addView(text("Settings", 22f, bold = true).apply { pad(this@SettingsActivity, 20, 16) })
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        // Reading along
        section("Widget reading")
        val reading = android.widget.Switch(this).apply {
            text = "Read along with the INKBIRD and TempPro apps"
            setTextColor(TEXT)
            isChecked = Custom.readAlong()
        }
        list.addView(reading)
        list.addView(text("Turn off to leave the thermometers completely to their apps. The widget then stops updating.", 13f, MUTED))
        saves += {
            if (reading.isChecked != Custom.readAlong()) {
                Custom.setReadAlong(reading.isChecked)
                if (reading.isChecked) runCatching { ProbeService.start(this) }
                else startService(android.content.Intent(this, ProbeService::class.java).setAction(ProbeService.ACTION_STOP))
            }
        }

        // Units
        section("Temperature unit")
        val units = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        Custom.Unit.entries.forEachIndexed { i, u ->
            units.addView(RadioButton(this).apply {
                id = 100 + i
                text = u.label
                setTextColor(TEXT)
                isChecked = Custom.unit() == u
            })
        }
        saves += { Custom.Unit.entries.getOrNull(units.checkedRadioButtonId - 100)?.let { Custom.setUnit(it) } }
        list.addView(units)

        column(ProbeStore.INKBIRD, "INKBIRD column (left)")
        column(ProbeStore.TEMPPRO, "TempPro column (right)")

        list.addView(Button(this).apply {
            text = "Reset all to defaults"
            setOnClickListener { confirmReset() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(28); bottomMargin = dp(24) })
    }

    private fun column(key: String, heading: String) {
        section(heading)

        label("Name on the widget")
        val title = field(Custom.title(key), if (key == ProbeStore.INKBIRD) "INKBIRD" else "TempPro")
        saves += { Custom.setTitle(key, title.text.toString()) }
        list.addView(title)

        label("Colour")
        val colour = spinner(Custom.COLORS.map { it.label }, Custom.COLORS.indexOfFirst { it.value == Custom.colorHex(key) })
        saves += { Custom.setColor(key, Custom.COLORS[colour.selectedItemPosition.coerceAtLeast(0)].value) }
        list.addView(colour)

        // Each hub or thermometer the widget has read gets its own settings.
        val known = ProbeStore.knownAddresses(this, key)
        if (known.isEmpty()) {
            val what = if (key == ProbeStore.INKBIRD) "INKBIRD hubs and thermometers" else "ThermoPro thermometers"
            list.addView(text("Your $what show up here once the widget has read them.", 14f, MUTED).apply {
                setPadding(0, dp(12), 0, 0)
            })
            return
        }
        known.forEach { device(key, it) }
        list.addView(text("A column shows up to ${Custom.MAX_ROWS} probes in all.", 13f, MUTED).apply {
            setPadding(0, dp(12), 0, 0)
        })
    }

    private fun device(key: String, address: String) {
        val model = Custom.deviceModel(address, if (key == ProbeStore.INKBIRD) "INKBIRD" else "ThermoPro")
        list.addView(text("$model  ·  $address", 14f, TEXT, bold = true).apply {
            setPadding(0, dp(20), 0, 0)
        })
        label("Nickname (used when several devices share the column)")
        val nick = field(if (Custom.nickname(address, model) == model) "" else Custom.nickname(address, model), model)
        saves += { Custom.setNickname(address, nick.text.toString()) }
        list.addView(nick)

        val inkbird = key == ProbeStore.INKBIRD
        val slots = Custom.probeSlots(address).coerceAtMost(if (inkbird) Custom.MAX_ROWS else ThermoProClient.MAX)
        for (n in 1..slots) probe(key, address, n, withAlarm = !inkbird)

        list.addView(Button(this).apply {
            text = if (inkbird) "Remove this device" else "Remove this thermometer"
            setOnClickListener { confirmRemove(address) }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
    }

    /** One probe: name and icon, and for TempPro its alarm. */
    private fun probe(key: String, scope: String, n: Int, withAlarm: Boolean) {
        label("Probe $n")
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val name = field(if (Custom.hasProbeName(key, scope, n)) Custom.probeName(key, scope, n) else "", "P$n")
        val icon = spinner(Custom.ICONS.map { it.label }, Custom.ICONS.indexOfFirst { it.value == Custom.probeIcon(key, scope, n) })
        row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(icon, LinearLayout.LayoutParams(dp(170), -2))
        saves += {
            Custom.setProbeName(key, scope, n, name.text.toString())
            Custom.setProbeIcon(key, scope, n, Custom.ICONS[icon.selectedItemPosition.coerceAtLeast(0)].value)
        }
        list.addView(row)
        if (withAlarm) alarm(scope, n)
    }

    /**
     * Alarm: filled in by itself when the thermometer reports its alarm; can also be set
     * here. Only shown on the widget; it doesn't change the alarm in the TempPro app.
     */
    private fun alarm(address: String, n: Int) {
        val inF = ProbeStore.useF()
        val unit = if (inF) "°F" else "°C"
        fun show(c: Double?) = c?.let { (if (inF) it * 9 / 5 + 32 else it).let { v -> "%.0f".format(v) } } ?: ""
        fun parse(s: String) = s.trim().replace(',', '.').toDoubleOrNull()?.let { if (inF) (it - 32) * 5 / 9 else it }

        val current = Custom.alarm(address, n)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(text("Alarm $unit", 13f, MUTED), LinearLayout.LayoutParams(dp(80), -2))
        val low = number(show(current?.lowC), "Low (optional)")
        val high = number(show(current?.highC), "Target")
        row.addView(low, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(high, LinearLayout.LayoutParams(0, -2, 1f))
        val startLow = low.text.toString()
        val startHigh = high.text.toString()
        saves += {
            val l = low.text.toString()
            val h = high.text.toString()
            if (l != startLow || h != startHigh) {
                val hi = parse(h)
                val lo = parse(l)
                Custom.setAlarm(address, n, hi?.let {
                    if (lo != null && lo > it) Alarm(it, lo) else Alarm(lo, it)
                })
            }
        }
        list.addView(row)
    }

    private fun confirmRemove(address: String) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Remove ${Custom.nickname(address)}?")
            .setMessage("It's added back by itself if the widget reads it again.")
            .setPositiveButton("Remove") { _, _ ->
                saves.forEach { it() } // keep other edits made on this screen
                ProbeStore.forgetAddress(this, address)
                build()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmReset() {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Reset all settings?")
            .setMessage("Names, colours, icons, alarms and the unit go back to how they were at install.")
            .setPositiveButton("Reset") { _, _ ->
                getSharedPreferences("custom", 0).edit().clear().apply()
                ProbeWidget.updateAll(this)
                build()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- building blocks ----
    private fun section(s: String) {
        list.addView(text(s, 13f, 0xFFFF8A3D.toInt(), bold = true).apply {
            isAllCaps = true
            letterSpacing = 0.08f
            setPadding(0, dp(24), 0, dp(4))
        })
    }

    private fun label(s: String) {
        list.addView(text(s, 13f, MUTED).apply { setPadding(0, dp(12), 0, 0) })
    }

    private fun field(value: String, hint: String) = EditText(this).apply {
        setText(value)
        this.hint = hint
        setTextColor(TEXT)
        setHintTextColor(MUTED)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    }

    private fun number(value: String, hint: String) = field(value, hint).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
    }

    private fun spinner(items: List<String>, selected: Int) = Spinner(this).apply {
        adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_item, items).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        setSelection(selected.coerceAtLeast(0))
    }
}
