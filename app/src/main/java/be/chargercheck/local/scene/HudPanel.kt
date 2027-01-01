package be.chargercheck.local.scene

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** Paneel met twee schuine hoeken, een lichtrand en hoekhaken, zoals in een game. */
abstract class HudPanel(
    private val cut: Float, private val top: Int, private val bottom: Int, private val edge: Int,
    private val brackets: Boolean = false
) : Drawable() {
    private val density = Resources.getSystem().displayMetrics.density
    private val shape = Path()
    private val marks = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onBoundsChange(bounds: Rect) {
        val inset = 2 * density
        val l = bounds.left + inset
        val t = bounds.top + inset
        val r = bounds.right - inset
        val b = bounds.bottom - inset
        val c = minOf(cut * density, (b - t) * 0.42f)
        shape.reset()
        shape.moveTo(l + c, t)
        shape.lineTo(r, t)
        shape.lineTo(r, b - c)
        shape.lineTo(r - c, b)
        shape.lineTo(l, b)
        shape.lineTo(l, t + c)
        shape.close()
        fill.shader = LinearGradient(0f, t, 0f, b, top, bottom, Shader.TileMode.CLAMP)
        marks.reset()
        if (!brackets) return
        val arm = 22 * density
        marks.moveTo(l, t + c + arm)
        marks.lineTo(l, t + c)
        marks.lineTo(l + c, t)
        marks.lineTo(l + c + arm, t)
        marks.moveTo(r, b - c - arm)
        marks.lineTo(r, b - c)
        marks.lineTo(r - c, b)
        marks.lineTo(r - c - arm, b)
        // Drie korte streepjes rechtsboven.
        for (i in 0..2) {
            marks.moveTo(r - (10 + i * 7) * density, t + 4 * density)
            marks.lineTo(r - (14 + i * 7) * density, t + 4 * density)
        }
    }

    override fun draw(canvas: Canvas) {
        canvas.drawPath(shape, fill)
        line.color = edge and 0xFFFFFF or 0x26000000
        line.strokeWidth = 4 * density
        canvas.drawPath(shape, line)
        line.color = edge
        line.strokeWidth = density
        canvas.drawPath(shape, line)
        if (!brackets) return
        line.color = 0xE65FE3A1.toInt()
        line.strokeWidth = 2 * density
        canvas.drawPath(marks, line)
    }

    /** Zonder dit delen alle knoppen één tekening, met de maat van de laatste. */
    private val origin = object : ConstantState() {
        override fun newDrawable(): Drawable = copy()
        override fun getChangingConfigurations() = 0
    }

    override fun getConstantState(): ConstantState = origin

    protected abstract fun copy(): HudPanel

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Deprecated("Verplicht door Drawable")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

// Android maakt deze aan vanuit de drawable-bestanden, zonder argumenten.
class HudCard : HudPanel(14f, 0xE0141D1F.toInt(), 0xEA0A0F10.toInt(), 0x6A8FEFD0, brackets = true) {
    override fun copy() = HudCard()
}

class HudDialog : HudPanel(18f, 0xFF18262A.toInt(), 0xFF0B1213.toInt(), 0x998FEFD0.toInt(), brackets = true) {
    override fun copy() = HudDialog()
}

class HudKey : HudPanel(12f, 0xD9296050.toInt(), 0xD9102A20.toInt(), 0xB05FE3A1.toInt()) {
    override fun copy() = HudKey()
}

class HudChip : HudPanel(8f, 0xB0232C2B.toInt(), 0xB0141B1B.toInt(), 0x4A9DA8A3) {
    override fun copy() = HudChip()
}

class HudChipOn : HudPanel(8f, 0xE02F7357.toInt(), 0xE0153B2C.toInt(), 0xFF5FE3A1.toInt()) {
    override fun copy() = HudChipOn()
}
