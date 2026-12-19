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

    /**
     * A column's rows: every probe of every device in it, in a fixed order (by device,
     * then probe), at most [Custom.MAX_ROWS]. INKBIRD devices show all their probe slots,
     * so an empty slot keeps its place with no temp. TempPro thermometers show the probes
     * they've reported, each with its alarm. With several devices in a column, a probe
     * without its own name is shown with its device's nickname, like "ING14 P1".
     */
    fun of(key: String, d: ProbeStore.Device): List<Row> {
        val inkbird = key == ProbeStore.INKBIRD
        val shown = if (inkbird) d.probes else d.probes.filter { it.present }
        val sources = shown.map { it.source }.distinct()
        val names = deviceNames(sources)
        return shown.take(Custom.MAX_ROWS).map { p ->
            val prefix = if (sources.size > 1 && p.source.isNotEmpty()) names[p.source] else null
            Row(
                Custom.probeLabel(key, p.source, p.number, prefix),
                if (inkbird && !p.present) null else p.tipC,
                if (!inkbird && p.source.isNotEmpty()) Custom.alarm(p.source, p.number) else null,
            )
        }
    }

    /** Each device's nickname; two with the same one (two ING14 hubs) become "ING14 1" and "ING14 2". */
    private fun deviceNames(sources: List<String>): Map<String, String> {
        val nick = sources.associateWith { Custom.nickname(it) }
        return nick.mapValues { (src, n) ->
            val same = sources.filter { nick[it] == n }
            if (same.size > 1) "$n ${same.indexOf(src) + 1}" else n
        }
    }
}
