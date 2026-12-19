package com.probetemps

import android.content.Context
import android.content.SharedPreferences

/** The user's customisations: column names and colours, units, and each probe's name and icon. */
object Custom {
    private const val PREFS = "custom"
    private var prefs: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs == null) prefs = ctx.applicationContext.getSharedPreferences(PREFS, 0)
    }

    private fun p(): SharedPreferences? = prefs

    // ---- choices offered in Settings ----
    data class Choice(val label: String, val value: String)

    val ICONS = listOf(
        Choice("None", ""),
        Choice("🥩 Steak", "🥩"),
        Choice("🐄 Beef", "🐄"),
        Choice("🐖 Pork", "🐖"),
        Choice("🍖 Ribs", "🍖"),
        Choice("🐔 Chicken", "🐔"),
        Choice("🦃 Turkey", "🦃"),
        Choice("🐟 Fish", "🐟"),
        Choice("🦐 Shrimp", "🦐"),
        Choice("🌭 Sausage", "🌭"),
        Choice("🔥 Grill", "🔥"),
        Choice("🌡️ Thermometer", "🌡️"),
    )

    val COLORS = listOf(
        Choice("Orange", "#FF8A3D"),
        Choice("White", "#F2F4F7"),
        Choice("Blue", "#5AB0FF"),
        Choice("Teal", "#2EC4B6"),
        Choice("Green", "#3DDC84"),
        Choice("Yellow", "#FFD166"),
        Choice("Red", "#FF5A5F"),
        Choice("Purple", "#B48CFF"),
    )

    enum class Unit(val label: String) { AUTO("Phone's region"), F("°F"), C("°C") }

    // ---- columns ----
    private fun defaultTitle(key: String) = if (key == ProbeStore.INKBIRD) "INKBIRD" else "TempPro"
    private fun defaultColor(key: String) = if (key == ProbeStore.INKBIRD) "#F2F4F7" else "#FF8A3D"

    fun title(key: String): String = p()?.getString("title_$key", null)?.takeIf { it.isNotBlank() } ?: defaultTitle(key)
    fun setTitle(key: String, v: String) = p()?.edit()?.putString("title_$key", v.trim())?.apply()

    fun colorHex(key: String): String = p()?.getString("color_$key", null) ?: defaultColor(key)
    fun color(key: String): Int = android.graphics.Color.parseColor(colorHex(key))
    fun setColor(key: String, hex: String) = p()?.edit()?.putString("color_$key", hex)?.apply()

    // ---- units ----
    fun unit(): Unit = runCatching { Unit.valueOf(p()?.getString("unit", null) ?: "AUTO") }.getOrDefault(Unit.AUTO)
    fun setUnit(u: Unit) = p()?.edit()?.putString("unit", u.name)?.apply()

    // ---- probes ----
    fun probeName(key: String, n: Int): String = p()?.getString("name_${key}_$n", null)?.takeIf { it.isNotBlank() } ?: "P$n"
    fun setProbeName(key: String, n: Int, v: String) = p()?.edit()?.putString("name_${key}_$n", v.trim())?.apply()

    fun probeIcon(key: String, n: Int): String = p()?.getString("icon_${key}_$n", null) ?: ""
    fun setProbeIcon(key: String, n: Int, v: String) = p()?.edit()?.putString("icon_${key}_$n", v)?.apply()

    /** "🥩 Brisket", or just "P1" with no icon. */
    fun probeLabel(key: String, n: Int): String {
        val icon = probeIcon(key, n)
        val name = probeName(key, n)
        return if (icon.isEmpty()) name else "$icon $name"
    }

    const val PROBES_PER_COLUMN = 4
}
