package be.chargercheck.local

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val NONE = "–"

fun number(value: Double, decimals: Int): String =
    String.format(Locale.getDefault(), "%.${decimals}f", value)

fun signed(value: Double?, decimals: Int): String =
    if (value == null) NONE else String.format(Locale.getDefault(), "%+.${decimals}f", value)

fun duration(ms: Long): String {
    val minutes = (ms + 30_000) / 60_000
    return if (minutes >= 60) "${minutes / 60} u ${minutes % 60} min" else "$minutes min"
}

fun dateTime(clock: Long): String =
    SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(clock))

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

fun TextView.showIf(text: String?) {
    visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    this.text = text
}

fun ViewGroup.addCard(): LinearLayout = LinearLayout(context).also {
    it.orientation = LinearLayout.VERTICAL
    it.setBackgroundResource(R.drawable.card)
    it.setPadding(0, context.dp(6), 0, context.dp(6))
    addView(it, block(12))
}

fun ViewGroup.addText(
    text: String = "",
    size: Float = 15f,
    color: Int = R.color.text_secondary,
    side: Int = 0,
    top: Int = 0
): TextView = TextView(context).also {
    it.text = text
    it.textSize = size
    it.setTextColor(context.getColor(color))
    it.setPadding(context.dp(side), 0, context.dp(side), 0)
    addView(it, block(top))
}

fun ViewGroup.addButton(text: String, side: Int = 0, onTap: () -> Unit): Button = Button(context).also {
    it.text = text
    it.setOnClickListener { onTap() }
    addView(it, block(12).apply {
        marginStart = context.dp(side)
        marginEnd = context.dp(side)
        bottomMargin = context.dp(8)
    })
}

/** Rij met label links en waarde rechts; geeft het waardeveld terug. */
fun ViewGroup.addRow(label: String, value: String = NONE, onTap: (() -> Unit)? = null): TextView {
    val row = LayoutInflater.from(context).inflate(R.layout.row, this, false)
    row.findViewById<TextView>(R.id.label).text = label
    if (onTap != null) {
        row.setBackgroundResource(R.drawable.tap_background)
        row.setOnClickListener { onTap() }
    }
    addView(row)
    return row.findViewById<TextView>(R.id.value).also { it.text = value }
}

private fun ViewGroup.block(top: Int) = LinearLayout.LayoutParams(
    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
).also { it.topMargin = context.dp(top) }
