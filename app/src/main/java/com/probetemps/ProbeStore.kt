package com.probetemps

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/** Latest readings, saved so the widget can draw them even after the process restarts. */
object ProbeStore {
    /** OFF: widget reader not running. WAITING: the brand's app isn't connected. LIVE: mirroring its connection. */
    enum class Status { OFF, WAITING, LIVE }

    data class Device(
        val title: String,
        val appName: String,
        val appPackage: String,
        val status: Status = Status.OFF,
        val probes: List<ProbeReading> = emptyList(),
        val updatedAt: Long = 0,
    )

    const val TEMPSPIKE = "tempspike"
    const val INKBIRD = "inkbird"

    private const val PREFS = "probe_store"
    private val listeners = mutableListOf<() -> Unit>()

    @Volatile var running = false

    private val devices = linkedMapOf(
        TEMPSPIKE to Device("TempSpike TP963", "Temp Pro", "cn.com.adsmart.wifibbq"),
        INKBIRD to Device("INKBIRD ING14", "INKBIRD", "com.inkbird.inkbirdapp"),
    )

    fun all(): List<Pair<String, Device>> = synchronized(this) { devices.toList() }
    fun get(key: String): Device = synchronized(this) { devices.getValue(key) }

    fun update(ctx: Context, key: String, change: (Device) -> Device) {
        synchronized(this) { devices[key] = change(devices.getValue(key)) }
        save(ctx)
        listeners.toList().forEach { it() }
    }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    /** °F in the countries that use it, °C everywhere else. */
    fun useF(): Boolean = Locale.getDefault().country in setOf("US", "LR", "MM", "BS", "BZ", "KY", "PW", "FM", "MH")

    fun format(c: Double?): String {
        if (c == null) return "--"
        val f = useF()
        val v = if (f) c * 9 / 5 + 32 else c
        return "${v.roundToInt()}°${if (f) "F" else "C"}"
    }

    // ---- each thermometer's Bluetooth address, remembered once it has sent readings ----
    @Volatile private var addresses: Map<String, String>? = null

    private fun addressMap(ctx: Context): Map<String, String> = addresses ?: run {
        val p = ctx.getSharedPreferences(PREFS, 0)
        devices.keys.mapNotNull { k -> p.getString("addr_$k", null)?.let { it to k } }.toMap().also { addresses = it }
    }

    private var appContext: Context? = null

    /** Which thermometer had this address last time, if either. */
    fun keyForAddress(address: String): String? = appContext?.let { addressMap(it)[address] }

    fun rememberAddress(ctx: Context, key: String, address: String) {
        appContext = ctx.applicationContext
        val current = addressMap(ctx)
        if (current[address] == key) return
        ctx.getSharedPreferences(PREFS, 0).edit().putString("addr_$key", address).apply()
        addresses = current.filterValues { it != key } + (address to key)
    }

    // ---- what the reader sees, shown behind the Probe Temps icon ----
    @Volatile private var statusText: String? = null

    fun setStatusText(ctx: Context, text: String) {
        statusText = text
        ctx.getSharedPreferences(PREFS, 0).edit().putString("status_text", text).apply()
    }

    fun statusText(ctx: Context): String =
        statusText ?: ctx.getSharedPreferences(PREFS, 0).getString("status_text", null)
            ?: "The widget hasn't checked Bluetooth yet."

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
                    })
                }
                root.put(k, JSONObject().apply {
                    put("status", d.status.name)
                    put("updatedAt", d.updatedAt)
                    put("probes", probes)
                })
            }
        }
        ctx.getSharedPreferences(PREFS, 0).edit().putString("devices", root.toString()).apply()
    }

    fun load(ctx: Context) {
        appContext = ctx.applicationContext
        val s = ctx.getSharedPreferences(PREFS, 0).getString("devices", null) ?: return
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
                    )
                }
                val status = runCatching { Status.valueOf(o.optString("status")) }.getOrDefault(Status.OFF)
                devices[k] = devices.getValue(k).copy(status = status, probes = probes, updatedAt = o.optLong("updatedAt"))
            }
        }
    }
}
