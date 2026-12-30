package be.chargercheck.local

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.TypedValue
import android.view.View
import kotlin.math.abs

/** Eenvoudige lijngrafiek met één reeks. NaN in [ys] onderbreekt de lijn. */
class ChartView(context: Context) : View(context) {
    private var xs = DoubleArray(0)
    private var ys = DoubleArray(0)
    private var xMin = 0.0
    private var xMax = 1.0
    private var xLabels = listOf<String>()
    private var emptyText = ""

    private val path = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(2).toFloat()
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = context.getColor(R.color.accent)
    }
    private val grid = Paint().apply {
        strokeWidth = context.dp(1).toFloat()
        color = context.getColor(R.color.grid)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        color = context.getColor(R.color.text_secondary)
    }

    /** [xLabels] staan gelijk verdeeld onder de as. */
    fun show(
        xs: DoubleArray, ys: DoubleArray, xMin: Double, xMax: Double,
        xLabels: List<String>, emptyText: String
    ) {
        this.xs = xs
        this.ys = ys
        this.xMin = xMin
        this.xMax = xMax
        this.xLabels = xLabels
        this.emptyText = emptyText
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), context.dp(170))

    override fun onDraw(canvas: Canvas) {
        val valid = ys.filter { !it.isNaN() }
        if (valid.size < 2) {
            label.textAlign = Paint.Align.CENTER
            canvas.drawText(emptyText, width / 2f, height / 2f, label)
            return
        }

        val ticks = axisTicks(valid.minOrNull()!!, valid.maxOrNull()!!)
        val step = ticks[1] - ticks[0]
        val tickTexts = ticks.map { number(it, if (step < 1) 1 else 0) }
        val left = tickTexts.maxOf { label.measureText(it) } + context.dp(8)
        val right = width - context.dp(2).toFloat()
        val top = label.textSize
        val bottom = height - label.textSize * 1.8f

        fun x(value: Double) = (left + (value - xMin) / (xMax - xMin) * (right - left)).toFloat()
        fun y(value: Double) =
            (bottom - (value - ticks.first()) / (ticks.last() - ticks.first()) * (bottom - top)).toFloat()

        label.textAlign = Paint.Align.RIGHT
        ticks.forEachIndexed { i, tick ->
            grid.alpha = if (abs(tick) < 1e-9) 255 else 110
            canvas.drawLine(left, y(tick), right, y(tick), grid)
            canvas.drawText(tickTexts[i], left - context.dp(6), y(tick) + label.textSize * 0.35f, label)
        }
        xLabels.forEachIndexed { i, text ->
            label.textAlign = when (i) {
                0 -> Paint.Align.LEFT
                xLabels.lastIndex -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            val position = left + (right - left) * i / (xLabels.size - 1).coerceAtLeast(1)
            canvas.drawText(text, position, height - label.textSize * 0.3f, label)
        }

        path.reset()
        var drawing = false
        for (i in xs.indices) {
            if (ys[i].isNaN() || xs[i] < xMin) {
                drawing = false
            } else if (drawing) {
                path.lineTo(x(xs[i]), y(ys[i]))
            } else {
                path.moveTo(x(xs[i]), y(ys[i]))
                drawing = true
            }
        }
        canvas.drawPath(path, line)
    }
}
