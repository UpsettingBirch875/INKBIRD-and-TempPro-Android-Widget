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

/** The Home screen widget: both thermometers, one line per probe. */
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
            val useF = ProbeStore.useF(ctx)
            val devices = ProbeStore.all()

            val running = ProbeStore.running
            val newest = devices.maxOf { it.second.updatedAt }
            v.setTextViewText(
                R.id.updated,
                when {
                    !running -> "Tap to start"
                    ProbeStore.paused() -> "Paused"
                    newest > 0 -> DateFormat.getTimeFormat(ctx).format(Date(newest))
                    else -> "Searching"
                }
            )

            val ts = devices.first { it.first == ProbeStore.TEMPSPIKE }.second
            val ink = devices.first { it.first == ProbeStore.INKBIRD }.second
            v.setTextViewText(R.id.title1, ts.title)
            v.setTextViewText(R.id.status1, status(ts, running))
            v.setTextViewText(R.id.probes1, probes(ts, useF, running))
            v.setTextViewText(R.id.title2, ink.title)
            v.setTextViewText(R.id.status2, status(ink, running))
            v.setTextViewText(R.id.probes2, probes(ink, useF, running))

            val open = PendingIntent.getActivity(
                ctx, 0,
                Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_AUTOSTART, true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            v.setOnClickPendingIntent(R.id.root, open)
            return v
        }

        private fun status(d: ProbeStore.Device, running: Boolean): String =
            if (!running) "" else ProbeService.statusWord(d.status)

        private fun probes(d: ProbeStore.Device, useF: Boolean, running: Boolean): CharSequence {
            val sb = SpannableStringBuilder()
            val shown = d.probes.filter { it.present }
            if (shown.isEmpty()) {
                val msg = when {
                    !running -> "Not connected"
                    d.status == ProbeStore.Status.PAUSED -> "Paused for pairing"
                    d.status == ProbeStore.Status.CONNECTED -> "No probes out of the dock"
                    else -> "Looking for thermometer"
                }
                sb.append(msg, ForegroundColorSpan(MUTED), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                return sb
            }
            shown.forEachIndexed { i, p ->
                if (i > 0) sb.append("\n")
                sb.append("P${p.number}  ", ForegroundColorSpan(MUTED), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val start = sb.length
                sb.append(ProbeStore.format(p.tipC, useF))
                sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(1.35f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (p.ambientC != null) {
                    sb.append("   ")
                    sb.append("grill ${ProbeStore.format(p.ambientC, useF)}", ForegroundColorSpan(ACCENT), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            return sb
        }
    }
}
