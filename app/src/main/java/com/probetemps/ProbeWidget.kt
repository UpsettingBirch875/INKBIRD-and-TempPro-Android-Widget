package com.probetemps

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateFormat
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import java.util.Date

/**
 * The Home screen widget: INKBIRD probes on the left, TempPro's on the right in
 * orange, up to 8 a column. Probe (food) temps only; the grill readings are left out.
 * Tapping a thermometer's section opens its own app (TempPro or INKBIRD); the
 * widget then reads along on the connection that app opens.
 */
class ProbeWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        if (!ProbeStore.running) ProbeStore.load(ctx)
        ids.forEach { mgr.updateAppWidget(it, build(ctx)) }
    }

    companion object {
        private const val MUTED = 0xFF7D8594.toInt()
        private const val DIM = 0xFF4A5060.toInt()
        private const val LIVE_DOT = 0xFF3DDC84.toInt()

        private val IB_ROWS = intArrayOf(R.id.ib_row1, R.id.ib_row2, R.id.ib_row3, R.id.ib_row4,
            R.id.ib_row5, R.id.ib_row6, R.id.ib_row7, R.id.ib_row8)
        private val IB_LABELS = intArrayOf(R.id.ib_label1, R.id.ib_label2, R.id.ib_label3, R.id.ib_label4,
            R.id.ib_label5, R.id.ib_label6, R.id.ib_label7, R.id.ib_label8)
        private val IB_TEMPS = intArrayOf(R.id.ib_temp1, R.id.ib_temp2, R.id.ib_temp3, R.id.ib_temp4,
            R.id.ib_temp5, R.id.ib_temp6, R.id.ib_temp7, R.id.ib_temp8)
        private val TS_ROWS = intArrayOf(R.id.ts_row1, R.id.ts_row2, R.id.ts_row3, R.id.ts_row4,
            R.id.ts_row5, R.id.ts_row6, R.id.ts_row7, R.id.ts_row8)
        private val TS_LABELS = intArrayOf(R.id.ts_label1, R.id.ts_label2, R.id.ts_label3, R.id.ts_label4,
            R.id.ts_label5, R.id.ts_label6, R.id.ts_label7, R.id.ts_label8)
        private val TS_TEMPS = intArrayOf(R.id.ts_temp1, R.id.ts_temp2, R.id.ts_temp3, R.id.ts_temp4,
            R.id.ts_temp5, R.id.ts_temp6, R.id.ts_temp7, R.id.ts_temp8)
        private val TS_ALARMS = intArrayOf(R.id.ts_alarm1, R.id.ts_alarm2, R.id.ts_alarm3, R.id.ts_alarm4,
            R.id.ts_alarm5, R.id.ts_alarm6, R.id.ts_alarm7, R.id.ts_alarm8)

        /** Rows shown when neither column needs more; up to [Custom.MAX_ROWS] when one does. */
        private const val BASE_ROWS = 4

        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ProbeWidget::class.java))
            if (ids.isEmpty()) return
            val views = build(ctx)
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private fun build(ctx: Context): RemoteViews {
            Custom.init(ctx)
            val v = RemoteViews(ctx.packageName, R.layout.widget_probes)
            val devices = ProbeStore.all().toMap()
            val newest = devices.values.filter { it.status == ProbeStore.Status.LIVE }.maxOfOrNull { it.updatedAt } ?: 0
            v.setTextViewText(R.id.version, "v${BuildConfig.VERSION_NAME}")
            v.setTextViewText(
                R.id.updated,
                if (newest > 0) "Updated ${DateFormat.getTimeFormat(ctx).format(Date(newest))}" else ""
            )

            val inkbird = devices.getValue(ProbeStore.INKBIRD)
            val temppro = devices.getValue(ProbeStore.TEMPPRO)
            val ibRows = Rows.of(ProbeStore.INKBIRD, inkbird)
            val tsRows = Rows.of(ProbeStore.TEMPPRO, temppro)
            // Both columns get the same number of rows so they line up; more than 4 only
            // when a column has more probes, with smaller text to fit.
            val count = maxOf(BASE_ROWS, ibRows.size, tsRows.size).coerceAtMost(Custom.MAX_ROWS)
            column(
                v, ProbeStore.INKBIRD, inkbird, ibRows, count, R.id.ib_title, R.id.ib_dot, R.id.ib_msg,
                IB_ROWS, IB_LABELS, IB_TEMPS, null,
            )
            column(
                v, ProbeStore.TEMPPRO, temppro, tsRows, count, R.id.ts_title, R.id.ts_dot, R.id.ts_msg,
                TS_ROWS, TS_LABELS, TS_TEMPS, TS_ALARMS,
            )

            click(ctx, v, R.id.area_inkbird, ProbeStore.INKBIRD, 2)
            click(ctx, v, R.id.area_temppro, ProbeStore.TEMPPRO, 1)
            return v
        }

        private fun column(
            v: RemoteViews, key: String, d: ProbeStore.Device, shown: List<Rows.Row>, count: Int,
            title: Int, dot: Int, msg: Int,
            rows: IntArray, labels: IntArray, temps: IntArray, alarms: IntArray?,
        ) {
            // Text sizes for 4 rows, 5-6 rows, 7-8 rows: label, temp, alarm.
            val size = when {
                count <= BASE_ROWS -> floatArrayOf(12f, 22f, 11f)
                count <= 6 -> floatArrayOf(11f, 16f, 10f)
                else -> floatArrayOf(10f, 13f, 9f)
            }
            val color = Custom.color(key)
            v.setTextViewText(title, Custom.title(key))
            v.setTextColor(title, color)
            val live = d.status == ProbeStore.Status.LIVE
            v.setTextColor(dot, if (live) LIVE_DOT else DIM)
            val message = when {
                !live -> "Tap to open ${d.appName}"
                shown.isEmpty() -> "Waiting for a probe"
                else -> null
            }
            v.setViewVisibility(msg, if (message != null) View.VISIBLE else View.GONE)
            v.setTextViewText(msg, message ?: "")
            for (i in rows.indices) {
                val r = shown.getOrNull(i)
                if (message != null || i >= count) { v.setViewVisibility(rows[i], View.GONE); continue }
                // Unused rows keep their space so both columns' rows line up.
                if (r == null) { v.setViewVisibility(rows[i], View.INVISIBLE); continue }
                v.setViewVisibility(rows[i], View.VISIBLE)
                v.setTextViewTextSize(labels[i], TypedValue.COMPLEX_UNIT_SP, size[0])
                v.setTextViewTextSize(temps[i], TypedValue.COMPLEX_UNIT_SP, size[1])
                alarms?.let { v.setTextViewTextSize(it[i], TypedValue.COMPLEX_UNIT_SP, size[2]) }
                v.setTextViewText(labels[i], r.label)
                v.setTextViewText(temps[i], r.tipC?.let { temp(it) } ?: "—")
                v.setTextColor(temps[i], when {
                    r.tipC == null -> DIM
                    r.alarmHit -> Rows.ALARM_HIT_COLOR
                    else -> color
                })
                if (alarms != null) {
                    val text = r.alarmText
                    v.setViewVisibility(alarms[i], if (text != null) View.VISIBLE else View.GONE)
                    v.setTextViewText(alarms[i], text ?: "")
                    v.setTextColor(alarms[i], if (r.alarmHit) Rows.ALARM_HIT_COLOR else Rows.ALARM_COLOR)
                }
            }
        }

        /** "165°F" with the unit set smaller. */
        private fun temp(c: Double): CharSequence {
            val s = ProbeStore.format(c)
            val sb = SpannableStringBuilder(s)
            val unit = s.indexOf('°')
            if (unit >= 0) sb.setSpan(RelativeSizeSpan(0.55f), unit, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return sb
        }

        private fun click(ctx: Context, v: RemoteViews, area: Int, key: String, req: Int) {
            v.setOnClickPendingIntent(area, PendingIntent.getActivity(
                ctx, req,
                Intent(ctx, LaunchActivity::class.java).putExtra(LaunchActivity.EXTRA_KEY, key),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            ))
        }
    }
}
