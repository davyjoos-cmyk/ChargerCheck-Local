package be.chargercheck.local

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Ring rond het batterijpercentage, of een wattmeter met naald en een streepje op de piek. */
class DialView(context: Context) : View(context) {
    /** false = ring, true = wattmeter. */
    var gauge = false

    private var level = 0
    private var watts = 0.0
    private var peak = 0.0
    private var time = ""
    private var caption = ""
    private var color = context.getColor(R.color.accent)

    private val arc = RectF()
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    fun show(level: Int, watts: Double, peak: Double, time: String, caption: String, color: Int) {
        this.level = level.coerceIn(0, 100)
        this.watts = watts
        this.peak = peak
        this.time = time
        this.caption = caption
        this.color = context.getColor(color)
        contentDescription = if (gauge) "Wattmeter: ${number(abs(watts), 1)} watt, piek ${number(peak, 1)} watt"
        else "Batterij $level procent. $time $caption"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height).toFloat()
        val thick = size * 0.085f
        val radius = size / 2 - thick
        val cx = width / 2f
        val cy = height / 2f
        arc.set(cx - radius, cy - radius, cx + radius, cy + radius)
        stroke.strokeWidth = thick
        if (gauge) drawGauge(canvas, cx, cy, radius, thick, size) else drawRing(canvas, cx, cy, size)
    }

    private fun drawRing(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        stroke.color = context.getColor(R.color.chip_off)
        canvas.drawArc(arc, 0f, 360f, false, stroke)
        stroke.color = color
        if (level > 0) canvas.drawArc(arc, -90f, 3.6f * level, false, stroke)
        write(canvas, "$level %", cx, cy + size * 0.02f, size * 0.2f, R.color.text_primary, size * 0.66f)
        write(canvas, time, cx, cy + size * 0.15f, size * 0.105f, R.color.text_primary, size * 0.66f)
        write(canvas, caption, cx, cy + size * 0.255f, size * 0.085f, R.color.text_secondary, size * 0.52f)
    }

    private fun drawGauge(canvas: Canvas, cx: Float, cy: Float, radius: Float, thick: Float, size: Float) {
        val top = scaleFor(maxOf(peak, abs(watts)))
        fun angle(value: Double) = START + SWEEP * (value / top).coerceIn(0.0, 1.0).toFloat()
        stroke.color = context.getColor(R.color.chip_off)
        canvas.drawArc(arc, START, SWEEP, false, stroke)
        stroke.color = color
        val now = abs(watts)
        if (now > 0) canvas.drawArc(arc, START, angle(now) - START, false, stroke)

        fun point(degrees: Float, distance: Float): Pair<Float, Float> {
            val radians = Math.toRadians(degrees.toDouble())
            return cx + (cos(radians) * distance).toFloat() to cy + (sin(radians) * distance).toFloat()
        }
        if (peak > 0) {
            stroke.strokeWidth = size * 0.018f
            stroke.color = context.getColor(R.color.warm)
            val (x1, y1) = point(angle(peak), radius - thick * 0.75f)
            val (x2, y2) = point(angle(peak), radius + thick * 0.75f)
            canvas.drawLine(x1, y1, x2, y2, stroke)
        }
        stroke.strokeWidth = size * 0.022f
        stroke.color = context.getColor(R.color.text_primary)
        val (tipX, tipY) = point(angle(now), radius - thick * 1.1f)
        canvas.drawLine(cx, cy, tipX, tipY, stroke)
        text.color = context.getColor(R.color.text_primary)
        canvas.drawCircle(cx, cy, size * 0.035f, text)

        write(canvas, "${number(now, 1)} W", cx, cy + size * 0.24f, size * 0.15f, R.color.text_primary, size * 0.6f)
        write(canvas, "piek ${number(peak, if (peak < 10) 1 else 0)}", cx, cy + size * 0.35f, size * 0.085f, R.color.warm, size * 0.5f)
        val (x0, y0) = point(START, radius)
        write(canvas, "0", x0, y0 + thick * 1.6f, size * 0.08f, R.color.text_secondary, size)
        val (xe, ye) = point(START + SWEEP, radius)
        write(canvas, number(top, 0), xe, ye + thick * 1.6f, size * 0.08f, R.color.text_secondary, size)
    }

    /** Tekst die binnen [room] past; lange teksten krimpen. */
    private fun write(canvas: Canvas, value: String, x: Float, y: Float, size: Float, color: Int, room: Float) {
        text.textSize = size
        val wide = text.measureText(value)
        if (wide > room) text.textSize = size * room / wide
        text.color = context.getColor(color)
        canvas.drawText(value, x, y, text)
    }

    companion object {
        /** Hoogste waarde op de schaal die bij dit vermogen past. */
        fun scaleFor(watts: Double): Double = SCALES.first { it >= watts || it == SCALES.last() }

        private const val START = 140f
        private const val SWEEP = 260f
        private val SCALES = listOf(5.0, 10.0, 20.0, 40.0, 80.0, 120.0, 240.0)
    }
}
