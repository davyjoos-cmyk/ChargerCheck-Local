package be.chargercheck.local

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.LinearGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import be.chargercheck.local.scene.hud
import be.chargercheck.local.scene.hudFont
import kotlin.math.abs

/** Eén lijn; NaN in [ys] onderbreekt ze. */
class ChartLine(
    val xs: DoubleArray, val ys: DoubleArray, val unit: String, val decimals: Int, val dashed: Boolean = false
)

/** Extra's op de grafiek. Met [shared] staan beide lijnen op de linkeras. */
class ChartStyle(
    val shared: Boolean = false,
    val ticks: List<Double>? = null,
    /** Horizontale grenzen: hoogte en kleur. */
    val limits: List<Pair<Double, Int>> = emptyList(),
    /** Verticale lijn, bv. op "nu". */
    val marker: Double? = null,
    /** Hoeveel de x-as per seconde opschuift; de neonstijl laat de lijn dan vloeiend meelopen. */
    val flow: Double = 0.0
)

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
    private var style = ChartStyle()

    /** Alleen tekenen tot deze x-waarde, voor het afspelen. */
    var revealTo: Double? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Gloeiende lijnen bij de Unreal-stijl. */
    private val neon = context.hud()
    private var shownAt = 0L

    private var touchX: Float? = null
    private var downX = 0f
    private var downY = 0f
    private val clearTouch = Runnable {
        touchX = null
        invalidate()
    }

    private val path = Path()
    private val fill = Path()
    private val shade = Paint()
    private val dash = DashPathEffect(floatArrayOf(context.dp(6).toFloat(), context.dp(5).toFloat()), 0f)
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
    private val labelFont = if (neon) context.hudFont() else null
    private val labelColor = context.getColor(R.color.text_secondary)
    private val valueColor = context.getColor(R.color.text_primary)

    fun show(
        first: ChartLine, second: ChartLine?, xMin: Double, xMax: Double,
        xLabels: List<String>, emptyText: String, style: ChartStyle = ChartStyle(), xText: (Double) -> String
    ) {
        this.style = style
        shownAt = SystemClock.uptimeMillis()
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
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(heightMeasureSpec)
            else context.dp(190)
        )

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
        if (labelFont != null) label.typeface = labelFont
        val main = first
        val sharedValues = if (style.shared) second?.ys?.filter { !it.isNaN() } ?: emptyList() else emptyList()
        val values = (main?.ys?.filter { !it.isNaN() } ?: emptyList()) + sharedValues
        if (main == null || values.size < 2) {
            label.color = labelColor
            label.textAlign = Paint.Align.CENTER
            canvas.drawText(emptyText, width / 2f, height / 2f, label)
            return
        }
        val top = label.textSize * 2.6f
        val bottom = height - label.textSize * 1.8f
        val leftAxis = Axis(values, fromZero = true, style.ticks)
        val extra = second?.takeIf { s -> s.ys.count { !it.isNaN() } >= 2 }
        // Temperatuur vanaf nul tekenen zou elk verschil platdrukken.
        val rightAxis = extra?.takeIf { !style.shared }?.let { s -> Axis(s.ys.filter { !it.isNaN() }, fromZero = s.unit != "°C") }

        val left = leftAxis.width() + context.dp(8)
        val right = width - (rightAxis?.let { it.width() + context.dp(8) } ?: context.dp(2).toFloat())
        fun x(value: Double) = (left + (value - xMin) / (xMax - xMin) * (right - left)).toFloat()

        for ((i, tick) in leftAxis.ticks.withIndex()) {
            val y = leftAxis.y(tick, top, bottom)
            grid.alpha = if (abs(tick) < 1e-9) 255 else 110
            canvas.drawLine(left, y, right, y, grid)
            label.color = if (rightAxis != null) colors[0] else labelColor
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
        for ((value, color) in style.limits) {
            if (value < leftAxis.ticks.first() || value > leftAxis.ticks.last()) continue
            line.style = Paint.Style.STROKE
            line.color = context.getColor(color)
            line.pathEffect = dash
            path.reset()
            path.moveTo(left, leftAxis.y(value, top, bottom))
            path.lineTo(right, leftAxis.y(value, top, bottom))
            canvas.drawPath(path, line)
            line.pathEffect = null
        }
        style.marker?.let {
            grid.alpha = 255
            canvas.drawLine(x(it), top, x(it), bottom, grid)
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

        // Het nieuwste punt schuift in één seconde naar binnen in plaats van te springen.
        val late = if (neon && style.flow > 0) (1 - (SystemClock.uptimeMillis() - shownAt) / 1000.0).coerceIn(0.0, 1.0) else 0.0
        val slide = late * style.flow
        canvas.save()
        canvas.clipRect(left, 0f, right, height.toFloat())
        if (extra != null) draw(canvas, extra, colors[1], { x(it + slide) }, bottom) { (rightAxis ?: leftAxis).y(it, top, bottom) }
        draw(canvas, main, colors[0], { x(it + slide) }, bottom) { leftAxis.y(it, top, bottom) }
        canvas.restore()
        if (late > 0 && isShown) postInvalidateDelayed(33)

        touchX?.let { touch ->
            val wanted = xMin + (touch.coerceIn(left, right) - left) / (right - left) * (xMax - xMin)
            fun nearest(data: ChartLine) = data.xs.indices.filter { !data.ys[it].isNaN() && data.xs[it] >= xMin }
                .minByOrNull { abs(data.xs[it] - wanted) }
            // Bij een prognose ligt de tweede lijn naast de eerste: toon dan de lijn onder de vinger.
            val other = extra?.takeIf { style.shared }
            val otherIndex = other?.let(::nearest)
            val mainIndex = nearest(main)
            if (other != null && otherIndex != null &&
                (mainIndex == null || abs(other.xs[otherIndex] - wanted) < abs(main.xs[mainIndex] - wanted) - 1e-9)
            ) {
                drawTouch(canvas, other, otherIndex, colors[1], null, leftAxis, x(other.xs[otherIndex]), top, bottom)
                return
            }
            drawTouch(canvas, main, mainIndex ?: return, colors[0], extra, leftAxis, x(main.xs[mainIndex]), top, bottom)
        }
    }

    private fun drawTouch(
        canvas: Canvas, main: ChartLine, index: Int, color: Int, extra: ChartLine?, leftAxis: Axis,
        px: Float, top: Float, bottom: Float
    ) {
        grid.alpha = 255
        canvas.drawLine(px, top, px, bottom, grid)
        line.style = Paint.Style.FILL
        line.color = color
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

    /** Brede doorschijnende lijnen onder de echte lijn, en licht dat naar beneden uitdooft. */
    private fun glow(canvas: Canvas, data: ChartLine, color: Int, start: Float, end: Pair<Float, Float>?, bottom: Float) {
        // Alleen onder een lijn uit één stuk; met gaten zou de vulling oversteken.
        if (end != null && !data.dashed && data.ys.none { it.isNaN() }) {
            fill.set(path)
            fill.lineTo(end.first, bottom)
            fill.lineTo(start, bottom)
            fill.close()
            shade.shader = LinearGradient(0f, 0f, 0f, bottom, color and 0xFFFFFF or 0x58000000, color and 0xFFFFFF, Shader.TileMode.CLAMP)
            canvas.drawPath(fill, shade)
        }
        val width = line.strokeWidth
        for ((wide, alpha) in GLOW) {
            line.strokeWidth = width * wide
            line.alpha = alpha
            canvas.drawPath(path, line)
        }
        if (end != null && !data.dashed) {
            line.strokeWidth = width * 4.5f
            line.alpha = 120
            canvas.drawPoint(end.first, end.second, line)
        }
        line.strokeWidth = width
        line.alpha = 255
    }

    private inner class Axis(values: List<Double>, fromZero: Boolean, fixed: List<Double>? = null) {
        val ticks: List<Double> = if (fixed != null) {
            fixed
        } else if (fromZero) {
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

    private fun draw(canvas: Canvas, data: ChartLine, color: Int, x: (Double) -> Float, bottom: Float, y: (Double) -> Float) {
        val limit = revealTo ?: Double.MAX_VALUE
        path.reset()
        var drawing = false
        var start = 0f
        var end: Pair<Float, Float>? = null
        for (i in data.xs.indices) {
            if (data.ys[i].isNaN() || data.xs[i] < xMin || data.xs[i] > limit) {
                drawing = false
            } else if (drawing) {
                path.lineTo(x(data.xs[i]), y(data.ys[i]))
                end = x(data.xs[i]) to y(data.ys[i])
            } else {
                path.moveTo(x(data.xs[i]), y(data.ys[i]))
                start = x(data.xs[i])
                drawing = true
            }
        }
        line.style = Paint.Style.STROKE
        line.color = color
        line.pathEffect = if (data.dashed) dash else null
        if (neon) glow(canvas, data, color, start, end, bottom)
        canvas.drawPath(path, line)
        line.pathEffect = null
    }

    private companion object {
        /** Breedte tegenover de lijn, en doorzichtigheid. */
        val GLOW = listOf(8f to 14, 5f to 26, 2.8f to 60)
    }
}
