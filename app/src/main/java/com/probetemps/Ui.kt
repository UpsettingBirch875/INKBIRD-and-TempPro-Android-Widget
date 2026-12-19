package com.probetemps

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.widget.TextView

/** Small helpers shared by the Probe Debug and Settings screens. */
internal const val BG = 0xFF11141A.toInt()
internal const val TEXT = 0xFFF2F4F7.toInt()
internal const val MUTED = 0xFF8A93A3.toInt()

internal fun Context.dp(v: Int): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

internal fun Context.text(s: CharSequence, sizeSp: Float = 15f, color: Int = TEXT, bold: Boolean = false) =
    TextView(this).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

internal fun View.pad(ctx: Context, h: Int, v: Int) = setPadding(ctx.dp(h), ctx.dp(v), ctx.dp(h), ctx.dp(v))

/** What the widget's reader can see: connections, what it joined, raw data. */
internal fun Activity.showDebug() {
    val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
        .setTitle("Debug")
        .setMessage(ProbeStore.statusText(this))
        .setPositiveButton("Done", null)
        .setNeutralButton("Refresh", null)
        .create()
    dialog.setOnShowListener {
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
            dialog.setMessage(ProbeStore.statusText(this))
        }
    }
    dialog.show()
}
