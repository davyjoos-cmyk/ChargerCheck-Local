package be.chargercheck.local.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.TypedValue
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import be.chargercheck.local.R
import be.chargercheck.local.dp
import kotlin.math.abs

enum class Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, MIDDLE }

/** Een zwevend cijfer met een klein onderschrift. */
class Figure(val corner: Corner, val value: String, val label: String, val color: Int = R.color.text_primary)

/**
 * Doorzichtige plek in een pagina waarachter het 3D-model staat. Tekent zelf alleen de scherpe cijfers.
 * Horizontaal slepen gaat naar [onDrag], verticaal slepen blijft gewoon scrollen.
 */
class StageView(context: Context, private val heightDp: Int) : View(context) {
    var onDrag: (pixels: Float) -> Unit = {}
    var onRelease: (pixelsPerSecond: Float) -> Unit = {}
    var onTap: (x: Float) -> Unit = {}

    private var figures = listOf<Figure>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var speed: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var dragging = false

    init {
        isClickable = true
    }

    fun show(new: List<Figure>) {
        figures = new
        contentDescription = new.joinToString(", ") { "${it.value} ${it.label}" }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), context.dp(heightDp))

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                speed = VelocityTracker.obtain()
                downX = event.x
                downY = event.y
                lastX = event.x
                dragging = false
                onRelease(0f)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(event.x - downX)
                if (!dragging && dx > slop && dx > abs(event.y - downY)) {
                    dragging = true
                    lastX = event.x
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) onDrag(event.x - lastX)
                if (dragging) lastX = event.x
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    speed?.computeCurrentVelocity(1000)
                    onRelease(speed?.xVelocity ?: 0f)
                } else if (abs(event.x - downX) < slop && abs(event.y - downY) < slop) {
                    downX = event.x
                    performClick()
                }
            }
        }
        speed?.addMovement(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            speed?.recycle()
            speed = null
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTap(downX)
        return true
    }

    private fun sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    override fun onDraw(canvas: Canvas) {
        val side = context.dp(4).toFloat()
        for (f in figures) {
            val middle = f.corner == Corner.MIDDLE
            val left = f.corner == Corner.TOP_LEFT || f.corner == Corner.BOTTOM_LEFT
            val top = f.corner == Corner.TOP_LEFT || f.corner == Corner.TOP_RIGHT
            val room = width * if (middle) 0.5f else 0.42f
            val big = sp(if (middle) 28f else 22f)
            val small = sp(13f)
            val x = if (middle) width / 2f else if (left) side else width - side
            val y = when {
                middle -> height / 2f + height * 0.235f
                top -> context.dp(6) + big
                else -> height - context.dp(12) - small * 1.4f
            }
            paint.textAlign = if (middle) Paint.Align.CENTER else if (left) Paint.Align.LEFT else Paint.Align.RIGHT
            paint.setShadowLayer(context.dp(6).toFloat(), 0f, 0f, Color.BLACK)
            write(canvas, f.value, x, y, big, f.color, room)
            write(canvas, f.label, x, y + small * 1.35f, small, R.color.text_secondary, room)
            paint.clearShadowLayer()
            if (middle) continue
            // Dun lijntje dat het cijfer aan de rand vastzet.
            paint.color = context.getColor(f.color)
            paint.alpha = 130
            val line = context.dp(34).toFloat()
            val bar = y + small * 1.75f
            canvas.drawRect(if (left) x else x - line, bar, if (left) x + line else x, bar + context.dp(1), paint)
        }
    }

    /** Lange teksten krimpen tot ze passen. */
    private fun write(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, room: Float) {
        paint.textSize = size
        val wide = paint.measureText(text)
        if (wide > room) paint.textSize = size * room / wide
        paint.color = context.getColor(color)
        paint.isFakeBoldText = size > sp(20f)
        canvas.drawText(text, x, y, paint)
    }
}
