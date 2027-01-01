package be.chargercheck.local.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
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
    private val display = context.hudDisplay()
    private val plain = context.hudFont()
    private var tiltX = 0f
    private var tiltY = 0f
    private var shownAt = 0L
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

    /** De diepte van de cijfers volgt de stand van het toestel. */
    fun tilt(x: Float, y: Float) {
        if (abs(x - tiltX) + abs(y - tiltY) < 0.015f) return
        tiltX = x
        tiltY = y
        invalidate()
    }

    /** Laat de cijfers zich opnieuw opbouwen, bij het openen van een tabblad. */
    fun reveal() {
        shownAt = SystemClock.uptimeMillis()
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
                else -> height - context.dp(12) - small * 1.6f
            }
            paint.textAlign = if (middle) Paint.Align.CENTER else if (left) Paint.Align.LEFT else Paint.Align.RIGHT
            solid(canvas, decode(f.value), x, y, big, context.getColor(f.color), room)
            paint.typeface = plain
            paint.letterSpacing = 0.05f
            // Met een getal erin staat er een eenheid, en mA is geen MA.
            val label = if (f.label.any { it.isDigit() }) f.label else f.label.uppercase()
            fit(label, small, room)
            paint.color = context.getColor(R.color.text_secondary)
            paint.setShadowLayer(context.dp(5).toFloat(), 0f, 0f, Color.BLACK)
            canvas.drawText(label, x, y + small * 1.55f, paint)
            paint.clearShadowLayer()
            paint.letterSpacing = 0f
            if (middle) continue
            // Dun lijntje dat het cijfer aan de rand vastzet.
            paint.color = context.getColor(f.color)
            paint.alpha = 130
            val line = context.dp(34).toFloat()
            val bar = y + small * 1.95f
            canvas.drawRect(if (left) x else x - line, bar, if (left) x + line else x, bar + context.dp(1), paint)
        }
        if (SystemClock.uptimeMillis() - shownAt < REVEAL_MS) postInvalidateDelayed(33)
    }

    /** Lange teksten krimpen tot ze passen. */
    private fun fit(text: String, size: Float, room: Float) {
        paint.textSize = size
        val wide = paint.measureText(text)
        if (wide > room) paint.textSize = size * room / wide
    }

    /** Letters met diepte: lagen achter elkaar voor de zijkant, metaal vooraan en een lichte rand. */
    private fun solid(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, room: Float) {
        paint.typeface = display
        fit(text, size * 0.88f, room)
        val high = paint.textSize
        val depth = high * 0.17f
        val dx = (0.35f - tiltX * 1.6f).coerceIn(-1f, 1f) * depth
        val dy = (0.80f + tiltY * 1.2f).coerceIn(-0.4f, 1f) * depth
        val layers = depth.toInt().coerceIn(4, 16)
        paint.color = blend(color, Color.BLACK, 0.55f)
        paint.setShadowLayer(high * 0.35f, 0f, 0f, color and 0xFFFFFF or -0x60000000)
        canvas.drawText(text, x + dx, y + dy, paint)
        paint.clearShadowLayer()
        for (i in layers downTo 1) {
            val part = i.toFloat() / layers
            paint.color = blend(color, Color.BLACK, 0.45f + 0.35f * part)
            canvas.drawText(text, x + dx * part, y + dy * part, paint)
        }
        paint.color = color
        paint.shader = metal(color, y - high * 0.86f, high, Shader.TileMode.CLAMP)
        canvas.drawText(text, x, y, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = high * 0.018f
        paint.color = blend(color, Color.WHITE, 0.7f) and 0xFFFFFF or -0x60000000
        canvas.drawText(text, x, y, paint)
        paint.style = Paint.Style.FILL
    }

    /** Bij het openen van een tabblad rollen de tekens kort door voor ze stilvallen, van links naar rechts. */
    private fun decode(text: String): String {
        val now = SystemClock.uptimeMillis()
        val done = ((now - shownAt).toFloat() / REVEAL_MS * (text.length + 3)).toInt()
        if (done >= text.length + 3) return text
        return String(CharArray(text.length) { i ->
            val c = text[i]
            if (i < done - 2 || !c.isLetterOrDigit()) c
            else if (c.isDigit()) '0' + ((now / 40 + i * 7) % 10).toInt() else CODE[((now / 40 + i * 5) % CODE.length).toInt()]
        })
    }

    private companion object {
        const val REVEAL_MS = 650L
        const val CODE = "ABCDEFHKLMNPRSTUVXZ"
    }
}
