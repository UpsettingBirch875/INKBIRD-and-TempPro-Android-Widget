package com.probetemps

/** What a column shows, worked out once for both the widget and the Probe Debug screen. */
object Rows {
    const val ALARM_COLOR = 0xFFFFD166.toInt()
    const val ALARM_HIT_COLOR = 0xFFFF5A5F.toInt()

    data class Row(val label: String, val tipC: Double?, val alarm: Alarm?) {
        val alarmHit: Boolean get() = tipC != null && alarm?.reached(tipC) == true
        /** "⏰ 203°" or "⏰ 150–250°"; a bell once the alarm has gone off. */
        val alarmText: String? get() = alarm?.let { a ->
            val range = if (a.lowC != null) "${short(a.lowC)}–${short(a.highC)}" else short(a.highC)
            "${if (alarmHit) "🔔" else "⏰"} $range"
        }
    }

    private fun short(c: Double) = ProbeStore.format(c).removeSuffix("F").removeSuffix("C")

    fun of(key: String, d: ProbeStore.Device): List<Row> = when (key) {
        // INKBIRD: all 4 hub slots, always in place. An empty slot has no temp.
        ProbeStore.INKBIRD -> (1..Custom.PROBES_PER_COLUMN).map { n ->
            val p = d.probes.firstOrNull { it.number == n && it.present }
            Row(Custom.probeLabel(key, "", n), p?.tipC, null)
        }
        // TempPro: every probe its thermometers have reported, each with its own alarm.
        else -> {
            val shown = d.probes.filter { it.present }
            val several = shown.map { it.source }.distinct().size > 1
            shown.map { p ->
                val prefix = if (several && p.source.isNotEmpty()) Custom.nickname(p.source) else null
                Row(
                    Custom.probeLabel(key, p.source, p.number, prefix),
                    p.tipC,
                    if (p.source.isNotEmpty()) Custom.alarm(p.source, p.number) else null,
                )
            }
        }
    }
}
