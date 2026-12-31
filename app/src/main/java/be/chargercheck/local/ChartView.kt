package be.chargercheck.local

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/** Eén lijn; NaN in [ys] onderbreekt ze. */
class ChartLine(val xs: DoubleArray, val ys: DoubleArray, val unit: String, val decimals: Int)

/**
 * Lijngrafiek met een lijn op de linkeras en optioneel een tweede op de rechteras.
 * Aanraken toont de exacte waarden op die plaats.
 */
class ChartView(context: Context) : View(context) {
    private var first: ChartLine? = null
    private var second: ChartLine? = null
    private var xMin = 0.0
    private var xMax = 1.0
    private var xLabels = listOf<String>()
    private var emptyText = ""
    private var xText: (Double) -> String = { "" }

    /** Alleen tekenen tot deze x-waarde, voor het afspelen. */
    var revealTo: Double? = null
        set(value) {
            field = value
            invalidate()
        }

    private var touchX: Float? = null
    private var downX = 0f
    private var downY = 0f
    private val clearTouch = Runnable {
        touchX = null
        invalidate()
    }

    private val path = Path()
    private val colors = intArrayOf(context.getColor(R.color.accent), context.getColor(R.color.second_line))
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = context.dp(2).toFloat()
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val grid = Paint().apply {
        strokeWidth = context.dp(1).toFloat()
        color = context.getColor(R.color.grid)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
    }
    private val labelColor = context.getColor(R.color.text_secondary)
    private val valueColor = context.getColor(R.color.text_primary)

    fun show(
        first: ChartLine, second: ChartLine?, xMin: Double, xMax: Double,
        xLabels: List<String>, emptyText: String, xText: (Double) -> String
    ) {
        this.first = first
        this.second = second
        this.xMin = xMin
        this.xMax = xMax
        this.xLabels = xLabels
        this.emptyText = emptyText
        this.xText = xText
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), context.dp(190))

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                removeCallbacks(clearTouch)
                touchX = event.x
            }
            MotionEvent.ACTION_MOVE -> {
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (abs(event.x - downX) > slop && abs(event.x - downX) > abs(event.y - downY)) {
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                touchX = event.x
            }
            else -> postDelayed(clearTouch, 4_000)
        }
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val main = first
        val values = main?.ys?.filter { !it.isNaN() } ?: emptyList()
        if (main == null || values.size < 2) {
            label.color = labelColor
            label.textAlign = Paint.Align.CENTER
            canvas.drawText(emptyText, width / 2f, height / 2f, label)
            return
        }
        val top = label.textSize * 2.6f
        val bottom = height - label.textSize * 1.8f
        val leftAxis = Axis(values, fromZero = true)
        val extra = second?.takeIf { s -> s.ys.count { !it.isNaN() } >= 2 }
        // Temperatuur vanaf nul tekenen zou elk verschil platdrukken.
        val rightAxis = extra?.let { s -> Axis(s.ys.filter { !it.isNaN() }, fromZero = s.unit != "°C") }

        val left = leftAxis.width() + context.dp(8)
        val right = width - (rightAxis?.let { it.width() + context.dp(8) } ?: context.dp(2).toFloat())
        fun x(value: Double) = (left + (value - xMin) / (xMax - xMin) * (right - left)).toFloat()

        for ((i, tick) in leftAxis.ticks.withIndex()) {
            val y = leftAxis.y(tick, top, bottom)
            grid.alpha = if (abs(tick) < 1e-9) 255 else 110
            canvas.drawLine(left, y, right, y, grid)
            label.color = if (extra != null) colors[0] else labelColor
            label.textAlign = Paint.Align.RIGHT
            canvas.drawText(leftAxis.texts[i], left - context.dp(6), y + label.textSize * 0.35f, label)
        }
        rightAxis?.let { axis ->
            label.color = colors[1]
            label.textAlign = Paint.Align.LEFT
            axis.ticks.forEachIndexed { i, tick ->
                val y = axis.y(tick, top, bottom)
                canvas.drawText(axis.texts[i], right + context.dp(6), y + label.textSize * 0.35f, label)
            }
        }
        label.color = labelColor
        xLabels.forEachIndexed { i, text ->
            label.textAlign = when (i) {
                0 -> Paint.Align.LEFT
                xLabels.lastIndex -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            val position = left + (right - left) * i / (xLabels.size - 1).coerceAtLeast(1)
            canvas.drawText(text, position, height - label.textSize * 0.3f, label)
        }

        if (extra != null) draw(canvas, extra, colors[1], ::x) { rightAxis!!.y(it, top, bottom) }
        draw(canvas, main, colors[0], ::x) { leftAxis.y(it, top, bottom) }

        touchX?.let { touch ->
            val wanted = xMin + (touch.coerceIn(left, right) - left) / (right - left) * (xMax - xMin)
            val index = main.xs.indices.filter { !main.ys[it].isNaN() && main.xs[it] >= xMin }
                .minByOrNull { abs(main.xs[it] - wanted) } ?: return
            val px = x(main.xs[index])
            grid.alpha = 255
            canvas.drawLine(px, top, px, bottom, grid)
            line.style = Paint.Style.FILL
            line.color = colors[0]
            canvas.drawCircle(px, leftAxis.y(main.ys[index], top, bottom), context.dp(4).toFloat(), line)

            var text = "${xText(main.xs[index])}: ${number(main.ys[index], main.decimals)} ${main.unit}"
            extra?.let { e ->
                val near = e.xs.indices.filter { !e.ys[it].isNaN() }.minByOrNull { abs(e.xs[it] - main.xs[index]) }
                if (near != null) text += "  ·  ${number(e.ys[near], e.decimals)} ${e.unit}"
            }
            label.color = valueColor
            label.textAlign = Paint.Align.CENTER
            val half = label.measureText(text) / 2
            canvas.drawText(text, px.coerceIn(half, maxOf(half, width - half)), label.textSize * 1.1f, label)
        }
    }

    private inner class Axis(values: List<Double>, fromZero: Boolean) {
        val ticks: List<Double> = if (fromZero) {
            axisTicks(values.minOrNull()!!, values.maxOrNull()!!)
        } else {
            val low = Math.floor(values.minOrNull()!! / 5) * 5
            val high = maxOf(Math.ceil(values.maxOrNull()!! / 5) * 5, low + 10)
            listOf(low, (low + high) / 2, high)
        }
        val texts = ticks.map { number(it, if (ticks.all { t -> abs(t - Math.rint(t)) < 1e-9 }) 0 else 1) }
        fun width() = texts.maxOf { label.measureText(it) }
        fun y(value: Double, top: Float, bottom: Float) =
            (bottom - (value - ticks.first()) / (ticks.last() - ticks.first()) * (bottom - top)).toFloat()
    }

    private fun draw(canvas: Canvas, data: ChartLine, color: Int, x: (Double) -> Float, y: (Double) -> Float) {
        val limit = revealTo ?: Double.MAX_VALUE
        path.reset()
        var drawing = false
        for (i in data.xs.indices) {
            if (data.ys[i].isNaN() || data.xs[i] < xMin || data.xs[i] > limit) {
                drawing = false
            } else if (drawing) {
                path.lineTo(x(data.xs[i]), y(data.ys[i]))
            } else {
                path.moveTo(x(data.xs[i]), y(data.ys[i]))
                drawing = true
            }
        }
        line.style = Paint.Style.STROKE
        line.color = color
        canvas.drawPath(path, line)
    }
}
