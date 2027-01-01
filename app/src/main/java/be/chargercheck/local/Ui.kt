package be.chargercheck.local

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import be.chargercheck.local.scene.SceneView
import be.chargercheck.local.scene.Style
import be.chargercheck.local.scene.asTitle
import be.chargercheck.local.scene.asValue
import be.chargercheck.local.scene.newText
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

/** "18:54", "morgen 07:10" of "za 09:30". */
fun moment(clock: Long): String = when (dateOf(clock)) {
    dateOf(System.currentTimeMillis()) -> clockTime(clock)
    dateOf(System.currentTimeMillis() + 86_400_000) -> "morgen ${clockTime(clock)}"
    else -> SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(clock))
}

fun TextView.showRow(visible: Boolean) {
    (parent as View).visibility = if (visible) View.VISIBLE else View.GONE
}

fun clockTime(clock: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(clock))

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

/** Zoekt op wat de gekozen stijl voor dit attribuut gebruikt. */
fun Context.themed(attribute: Int): Int =
    android.util.TypedValue().also { theme.resolveAttribute(attribute, it, true) }.resourceId

fun TextView.showIf(text: String?) {
    visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    this.text = text
}

fun ViewGroup.addCard(): LinearLayout = LinearLayout(context).also {
    it.orientation = LinearLayout.VERTICAL
    it.setBackgroundResource(context.themed(R.attr.cardBackground))
    it.setPadding(0, context.dp(6), 0, context.dp(6))
    addView(it, block(12))
}

fun ViewGroup.addText(
    text: String = "",
    size: Float = 15f,
    color: Int = R.color.text_secondary,
    side: Int = 0,
    top: Int = 0
): TextView = newText(context).also {
    it.text = text
    it.textSize = size
    it.setTextColor(context.getColor(color))
    it.setPadding(context.dp(side), 0, context.dp(side), 0)
    if (size >= 18f) it.asTitle()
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
    return row.findViewById<TextView>(R.id.value).asValue().also { it.text = value }
}

private fun ViewGroup.block(top: Int) = LinearLayout.LayoutParams(
    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
).also { it.topMargin = context.dp(top) }

/** Rij keuzeknoppen; [onSelect] krijgt de gekozen plaats. */
fun ViewGroup.addChips(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val row = LinearLayout(context).apply { isBaselineAligned = false }
    val chips = options.map { newText(context).apply { text = it } }
    fun mark(index: Int) = chips.forEachIndexed { i, chip ->
        chip.isSelected = i == index
        chip.setBackgroundResource(context.themed(if (i == index) R.attr.chipOn else R.attr.chipOff))
        chip.setTextColor(context.getColor(if (i == index) R.color.accent else R.color.text_secondary))
    }
    chips.forEachIndexed { i, chip ->
        chip.gravity = Gravity.CENTER
        chip.textSize = 14f
        chip.maxLines = 1
        chip.setPadding(context.dp(6), 0, context.dp(6), 0)
        chip.setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        chip.setOnClickListener {
            mark(i)
            onSelect(i)
        }
        row.addView(chip, LinearLayout.LayoutParams(0, context.dp(46), 1f).apply {
            if (i > 0) marginStart = context.dp(6)
        })
    }
    mark(selected)
    addView(row, block(8))
}

fun ViewGroup.addHeading(text: String) = addText(text, 18f, R.color.text_primary, side = 4, top = 24).also {
    // Leesbaar boven de 3D-beelden; op een effen achtergrond is dit niet te zien.
    it.setShadowLayer(context.dp(5).toFloat(), 0f, 0f, context.getColor(R.color.black))
}

/** Tekst binnen een kaart, met dezelfde marges als de rijen. */
fun ViewGroup.addNote(text: String, color: Int = R.color.text_secondary): TextView =
    addText(text, color = color).also {
        it.setPadding(context.dp(20), context.dp(8), context.dp(20), context.dp(8))
    }

fun Context.info(title: String?, text: String) {
    AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("Sluiten", null).show()
}

fun Context.askText(title: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT, onDone: (String) -> Unit) {
    val input = EditText(this)
    input.inputType = type
    input.setSingleLine()
    input.setText(value)
    input.setSelection(value.length)
    AlertDialog.Builder(this).setTitle(title).setView(padded(input))
        .setPositiveButton("Opslaan") { _, _ -> onDone(input.text.toString().trim()) }
        .setNegativeButton("Annuleren", null)
        .show()
}

fun Context.padded(view: View): View = FrameLayout(this).apply {
    setPadding(dp(20), dp(8), dp(20), 0)
    addView(view)
}

fun Context.choose(title: String, options: List<String>, onPick: (Int) -> Unit) {
    AlertDialog.Builder(this).setTitle(title)
        .setItems(options.toTypedArray()) { _, i -> onPick(i) }
        .setNegativeButton("Annuleren", null)
        .show()
}

fun withConfidence(text: String, confidence: Confidence) = "$text\nzekerheid: ${confidence.label}"

/** Zet de 3D-ruimte achter alles in [root]. Lukt tekenen niet, dan gaat de app terug naar de gewone stijl. */
fun Activity.addScene(root: ViewGroup, backdrop: Boolean): SceneView {
    if (Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(false)
    } else {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
    Style.trying = true
    val scene = SceneView(this, backdrop) {
        Style.trying = false
        Style.unreal = false
        recreate()
    }
    root.addView(scene, 0)
    return scene
}
