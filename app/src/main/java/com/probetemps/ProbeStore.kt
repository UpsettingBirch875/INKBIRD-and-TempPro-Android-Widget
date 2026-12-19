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

    const val TEMPPRO = "temppro"
    const val INKBIRD = "inkbird"

    private const val PREFS = "probe_store"
    private val listeners = mutableListOf<() -> Unit>()

    @Volatile var running = false

    private val devices = linkedMapOf(
        TEMPPRO to Device("TempPro", "TempPro", "cn.com.adsmart.wifibbq"),
        INKBIRD to Device("INKBIRD", "INKBIRD", "com.inkbird.inkbirdapp"),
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

    /** °F or °C as chosen in Settings; by default °F in the countries that use it. */
    fun useF(): Boolean = when (Custom.unit()) {
        Custom.Unit.F -> true
        Custom.Unit.C -> false
        Custom.Unit.AUTO -> Locale.getDefault().country in setOf("US", "LR", "MM", "BS", "BZ", "KY", "PW", "FM", "MH")
    }

    fun format(c: Double?): String {
        if (c == null) return "--"
        val f = useF()
        val v = if (f) c * 9 / 5 + 32 else c
        return "${v.roundToInt()}°${if (f) "F" else "C"}"
    }

    // ---- thermometers' Bluetooth addresses, remembered once they've sent readings ----
    @Volatile private var addresses: Map<String, String>? = null   // address -> brand key
    private var appContext: Context? = null

    private fun addressMap(ctx: Context): Map<String, String> = addresses ?: run {
        val p = ctx.getSharedPreferences(PREFS, 0)
        devices.keys.flatMap { k -> (p.getStringSet("addrs_$k", emptySet()) ?: emptySet()).map { it to k } }
            .toMap().also { addresses = it }
    }

    /** Which brand had this address before, if either. */
    fun keyForAddress(address: String): String? = appContext?.let { addressMap(it)[address] }

    fun rememberAddress(ctx: Context, key: String, address: String) {
        appContext = ctx.applicationContext
        val current = addressMap(ctx)
        if (current[address] == key) return
        // The first INKBIRD hub keeps the probe names set when there could be only one.
        if (key == INKBIRD && current.values.none { it == INKBIRD }) Custom.adoptUnscoped(INKBIRD, address)
        val updated = current + (address to key)
        addresses = updated
        ctx.getSharedPreferences(PREFS, 0).edit()
            .putStringSet("addrs_$key", updated.filterValues { it == key }.keys)
            .apply()
    }

    /** Thermometers of this brand the widget has read before, in a fixed order. */
    fun knownAddresses(ctx: Context, key: String): List<String> =
        addressMap(ctx).filterValues { it == key }.keys.sorted()

    /** Stop treating this address as a thermometer (Settings, "Remove"). */
    fun forgetAddress(ctx: Context, address: String) {
        val current = addressMap(ctx)
        val key = current[address] ?: return
        val updated = current - address
        addresses = updated
        ctx.getSharedPreferences(PREFS, 0).edit()
            .putStringSet("addrs_$key", updated.filterValues { it == key }.keys)
            .apply()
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
                        if (p.source.isNotEmpty()) put("src", p.source)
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
        Custom.init(ctx)
        knownAddresses(ctx, INKBIRD).firstOrNull()?.let { Custom.adoptUnscoped(INKBIRD, it) }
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
                        source = p.optString("src", ""),
                    )
                }
                val status = runCatching { Status.valueOf(o.optString("status")) }.getOrDefault(Status.OFF)
                devices[k] = devices.getValue(k).copy(status = status, probes = probes, updatedAt = o.optLong("updatedAt"))
            }
        }
    }
}
