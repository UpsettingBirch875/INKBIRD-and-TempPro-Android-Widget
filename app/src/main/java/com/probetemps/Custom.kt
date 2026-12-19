package com.probetemps

import android.content.Context
import android.content.SharedPreferences

/**
 * The user's customisations: column names and colours, units, each probe's name and
 * icon, TempPro thermometers' nicknames, and TempPro probe alarms.
 */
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

    // ---- reading along at all ----
    /** Off = the widget leaves the thermometers completely alone (and shows nothing new). */
    fun readAlong(): Boolean = p()?.getBoolean("read_along", true) ?: true
    fun setReadAlong(on: Boolean) = p()?.edit()?.putBoolean("read_along", on)?.apply()

    // ---- units ----
    fun unit(): Unit = runCatching { Unit.valueOf(p()?.getString("unit", null) ?: "AUTO") }.getOrDefault(Unit.AUTO)
    fun setUnit(u: Unit) = p()?.edit()?.putString("unit", u.name)?.apply()

    // ---- probes ----
    // A probe is identified by its device ("scope", the hub's or thermometer's Bluetooth
    // address) and its number there, so each device has its own names, icons and alarms.
    // Settings saved before that (no scope) are the fallback.

    private fun probeKey(what: String, key: String, scope: String, n: Int) =
        if (scope.isEmpty()) "${what}_${key}_$n" else "${what}_${key}_${scope}_$n"

    private fun get(what: String, key: String, scope: String, n: Int): String? {
        val v = p()?.getString(probeKey(what, key, scope, n), null)
        // Before thermometers had their own settings, TempPro names applied to all of them.
        return v ?: if (scope.isNotEmpty()) p()?.getString(probeKey(what, key, "", n), null) else null
    }

    fun probeName(key: String, scope: String, n: Int): String = get("name", key, scope, n)?.takeIf { it.isNotBlank() } ?: "P$n"
    fun hasProbeName(key: String, scope: String, n: Int): Boolean = !get("name", key, scope, n).isNullOrBlank()
    fun setProbeName(key: String, scope: String, n: Int, v: String) =
        p()?.edit()?.putString(probeKey("name", key, scope, n), v.trim())?.apply()

    fun probeIcon(key: String, scope: String, n: Int): String = get("icon", key, scope, n) ?: ""
    fun setProbeIcon(key: String, scope: String, n: Int, v: String) =
        p()?.edit()?.putString(probeKey("icon", key, scope, n), v)?.apply()

    /**
     * "🥩 Brisket", or "P1". With [prefix] (several thermometers in one column) a probe
     * without its own name shows as "TP938 P1".
     */
    fun probeLabel(key: String, scope: String, n: Int, prefix: String? = null): String {
        val icon = probeIcon(key, scope, n)
        val name = if (prefix != null && !hasProbeName(key, scope, n)) "$prefix P$n" else probeName(key, scope, n)
        return if (icon.isEmpty()) name else "$icon $name"
    }

    // ---- alarms (TempPro probes), stored in °C as "low|high" ----
    fun alarm(scope: String, n: Int): Alarm? {
        val v = p()?.getString("alarm_${scope}_$n", null) ?: return null
        val parts = v.split("|")
        val high = parts.getOrNull(1)?.toDoubleOrNull() ?: return null
        return Alarm(parts.getOrNull(0)?.toDoubleOrNull(), high)
    }

    fun setAlarm(scope: String, n: Int, a: Alarm?) {
        val e = p()?.edit() ?: return
        if (a == null) e.remove("alarm_${scope}_$n") else e.putString("alarm_${scope}_$n", "${a.lowC ?: ""}|${a.highC}")
        e.apply()
    }

    /**
     * Give probe names and icons saved before devices had their own settings (version
     * 2.6 and earlier, one INKBIRD hub) to this device, so a second hub starts fresh.
     */
    fun adoptUnscoped(key: String, scope: String) {
        val p = p() ?: return
        val e = p.edit()
        var moved = false
        for (what in listOf("name", "icon")) for (n in 1..MAX_ROWS) {
            val old = probeKey(what, key, "", n)
            val v = p.getString(old, null) ?: continue
            if (!p.contains(probeKey(what, key, scope, n))) e.putString(probeKey(what, key, scope, n), v)
            e.remove(old)
            moved = true
        }
        if (moved) e.apply()
    }

    // ---- thermometers and hubs the widget has read ----
    fun rememberDevice(address: String, name: String?, probeSlots: Int) {
        val e = p()?.edit() ?: return
        if (!name.isNullOrBlank()) e.putString("devname_$address", name)
        if (probeSlots > (p()?.getInt("slots_$address", 0) ?: 0)) e.putInt("slots_$address", probeSlots)
        e.apply()
    }

    fun deviceModelOrNull(address: String): String? = p()?.getString("devname_$address", null)
    fun deviceModel(address: String, fallback: String = "ThermoPro"): String = deviceModelOrNull(address) ?: fallback
    fun probeSlots(address: String): Int = (p()?.getInt("slots_$address", 0) ?: 0).takeIf { it > 0 } ?: 4

    fun nickname(address: String, fallback: String = "ThermoPro"): String =
        p()?.getString("nick_$address", null)?.takeIf { it.isNotBlank() } ?: deviceModel(address, fallback)
    fun setNickname(address: String, v: String) = p()?.edit()?.putString("nick_$address", v.trim())?.apply()

    /** Most probes one widget column shows (all of a column's devices together). */
    const val MAX_ROWS = 8
}
