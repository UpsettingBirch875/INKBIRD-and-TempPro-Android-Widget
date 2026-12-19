package com.probetemps

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.widget.RemoteViews
import java.util.Date

/**
 * The Home screen widget: both thermometers, one line per probe.
 * Tapping a thermometer's section opens its own app (Temp Pro or INKBIRD); the
 * widget then reads along on the connection that app opens.
 */
class ProbeWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        if (!ProbeStore.running) ProbeStore.load(ctx)
        ids.forEach { mgr.updateAppWidget(it, build(ctx)) }
    }

    companion object {
        private const val MUTED = 0xFF9AA3B2.toInt()
        private const val ACCENT = 0xFFFF8A3D.toInt()

        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ProbeWidget::class.java))
            if (ids.isEmpty()) return
            val views = build(ctx)
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private fun build(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_probes)
            val devices = ProbeStore.all().toMap()
            val live = devices.values.filter { it.status == ProbeStore.Status.LIVE }
            v.setTextViewText(
                R.id.updated,
                live.maxOfOrNull { it.updatedAt }?.takeIf { it > 0 }
                    ?.let { DateFormat.getTimeFormat(ctx).format(Date(it)) } ?: ""
            )

            fun section(key: String, title: Int, status: Int, probes: Int, area: Int, req: Int) {
                val d = devices.getValue(key)
                v.setTextViewText(title, d.title)
                v.setTextViewText(status, if (d.status == ProbeStore.Status.LIVE) "Live" else "")
                v.setTextViewText(probes, probeText(d))
                v.setOnClickPendingIntent(area, PendingIntent.getActivity(
                    ctx, req,
                    Intent(ctx, LaunchActivity::class.java).putExtra(LaunchActivity.EXTRA_KEY, key),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                ))
            }
            section(ProbeStore.TEMPSPIKE, R.id.title1, R.id.status1, R.id.probes1, R.id.area1, 1)
            section(ProbeStore.INKBIRD, R.id.title2, R.id.status2, R.id.probes2, R.id.area2, 2)
            return v
        }

        private fun probeText(d: ProbeStore.Device): CharSequence {
            val sb = SpannableStringBuilder()
            val shown = d.probes.filter { it.present }
            if (d.status != ProbeStore.Status.LIVE || shown.isEmpty()) {
                val msg = if (d.status == ProbeStore.Status.LIVE) "No probes in use" else "Tap to open ${d.appName}"
                sb.append(msg, ForegroundColorSpan(MUTED), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                return sb
            }
            shown.forEachIndexed { i, p ->
                if (i > 0) sb.append("\n")
                sb.append("P${p.number}  ", ForegroundColorSpan(MUTED), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val start = sb.length
                sb.append(ProbeStore.format(p.tipC))
                sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(1.35f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (p.ambientC != null) {
                    sb.append("   ")
                    sb.append("grill ${ProbeStore.format(p.ambientC)}", ForegroundColorSpan(ACCENT), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            return sb
        }
    }
}
