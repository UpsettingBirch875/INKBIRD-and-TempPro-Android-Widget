package com.probetemps

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Latest readings, saved so the widget can draw them even after the app process restarts. */
object ProbeStore {
    enum class Status { OFF, SEARCHING, CONNECTING, CONNECTED, LOST, PAUSED }

    data class Device(
        val title: String,
        val status: Status = Status.OFF,
        val probes: List<ProbeReading> = emptyList(),
        val updatedAt: Long = 0,
    )

    const val INKBIRD = "inkbird"
    const val TEMPSPIKE = "tempspike"

    private const val PREFS = "probe_store"
    private val listeners = mutableListOf<() -> Unit>()

    @Volatile var running = false

    /** While paused, the thermometers are left free so their own apps can connect (for example to pair a new probe). */
    @Volatile var pausedUntil = 0L
    fun paused() = pausedUntil > System.currentTimeMillis()

    private val devices = linkedMapOf(
        TEMPSPIKE to Device("TempSpike TP963"),
        INKBIRD to Device("INKBIRD ING14"),
    )

    fun all(): List<Pair<String, Device>> = synchronized(this) { devices.toList() }

    fun update(ctx: Context, key: String, change: (Device) -> Device) {
        synchronized(this) { devices[key] = change(devices.getValue(key)) }
        save(ctx)
        listeners.toList().forEach { it() }
    }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    // ---- units ----
    fun useF(ctx: Context) = ctx.getSharedPreferences(PREFS, 0).getBoolean("useF", true)
    fun setUseF(ctx: Context, v: Boolean) = ctx.getSharedPreferences(PREFS, 0).edit().putBoolean("useF", v).apply()

    fun format(c: Double?, useF: Boolean): String {
        if (c == null) return "--"
        val v = if (useF) c * 9 / 5 + 32 else c
        return "${v.roundToInt()}°${if (useF) "F" else "C"}"
    }

    // ---- persistence ----
    private fun save(ctx: Context) {
        val root = JSONObject()
        synchronized(this) {
            for ((k, d) in devices) {
                val probes = JSONArray()
                d.probes.forEach { p ->
                    probes.put(JSONObject().apply {
                        put("n", p.number)
                        p.tipC?.let { put("tip", it) }
                        p.ambientC?.let { put("amb", it) }
                        put("present", p.present)
                        p.battery?.let { put("bat", it) }
                    })
                }
                root.put(k, JSONObject().apply {
                    put("status", d.status.name)
                    put("updatedAt", d.updatedAt)
                    put("probes", probes)
                })
            }
        }
        ctx.getSharedPreferences(PREFS, 0).edit()
            .putString("devices", root.toString())
            .putBoolean("running", running)
            .apply()
    }

    fun load(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS, 0)
        val s = prefs.getString("devices", null) ?: return
        val root = runCatching { JSONObject(s) }.getOrNull() ?: return
        synchronized(this) {
            for (k in devices.keys.toList()) {
                val o = root.optJSONObject(k) ?: continue
                val arr = o.optJSONArray("probes") ?: JSONArray()
                val probes = (0 until arr.length()).map { i ->
                    val p = arr.getJSONObject(i)
                    ProbeReading(
                        number = p.optInt("n", i + 1),
                        tipC = if (p.has("tip")) p.getDouble("tip") else null,
                        ambientC = if (p.has("amb")) p.getDouble("amb") else null,
                        present = p.optBoolean("present"),
                        battery = if (p.has("bat")) p.getInt("bat") else null,
                    )
                }
                val status = runCatching { Status.valueOf(o.optString("status")) }.getOrDefault(Status.OFF)
                devices[k] = devices.getValue(k).copy(
                    status = status, probes = probes, updatedAt = o.optLong("updatedAt"),
                )
            }
        }
    }

    fun wasRunning(ctx: Context) = ctx.getSharedPreferences(PREFS, 0).getBoolean("running", false)
}
