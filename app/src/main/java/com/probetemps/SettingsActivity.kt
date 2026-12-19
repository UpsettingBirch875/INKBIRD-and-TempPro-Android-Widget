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
 * Settings: units, each column's name and colour, and each probe's name and icon.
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

        for (n in 1..Custom.PROBES_PER_COLUMN) {
            label("Probe $n")
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val current = Custom.probeName(key, n)
            val name = field(if (current == "P$n") "" else current, "P$n")
            val icon = spinner(Custom.ICONS.map { it.label }, Custom.ICONS.indexOfFirst { it.value == Custom.probeIcon(key, n) })
            row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(icon, LinearLayout.LayoutParams(dp(170), -2))
            saves += {
                Custom.setProbeName(key, n, name.text.toString())
                Custom.setProbeIcon(key, n, Custom.ICONS[icon.selectedItemPosition.coerceAtLeast(0)].value)
            }
            list.addView(row)
        }
    }

    private fun confirmReset() {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Reset all settings?")
            .setMessage("Names, colours, icons and the unit go back to how they were at install.")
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

    private fun spinner(items: List<String>, selected: Int) = Spinner(this).apply {
        adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_item, items).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        setSelection(selected.coerceAtLeast(0))
    }
}
