package be.chargercheck.local.scene

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import be.chargercheck.local.R
import be.chargercheck.local.dp
import be.chargercheck.local.themed

/** Gebruikt dit scherm de Unreal-stijl? */
fun Context.hud(): Boolean = themed(R.attr.cardBackground) == R.drawable.card_glass

fun Context.hudDisplay(): Typeface = resources.getFont(R.font.hud_display)
fun Context.hudFont(): Typeface = resources.getFont(R.font.hud)

/** Mengt twee kleuren; [part] 0 geeft de eerste. */
internal fun blend(a: Int, b: Int, part: Float): Int {
    fun mix(shift: Int) = ((a shr shift and 255) * (1 - part) + (b shr shift and 255) * part).toInt() shl shift
    return mix(24) or mix(16) or mix(8) or mix(0)
}

/** Metalen verloop over één regel: van licht bovenaan naar donkerder onderaan, zonder harde lijn door de letters. */
internal fun metal(color: Int, top: Float, height: Float, mode: Shader.TileMode) = LinearGradient(
    0f, top, 0f, top + height,
    intArrayOf(blend(color, Color.WHITE, 0.8f), blend(color, Color.WHITE, 0.2f), blend(color, Color.BLACK, 0.30f)),
    floatArrayOf(0.20f, 0.52f, 0.92f), mode
)

enum class TextRole { PLAIN, VALUE, TITLE }

/** Tekst van de Unreal-stijl: metalen verloop en gloed voor waarden, een lichtbalk bij titels. Blijft vlijmscherp. */
@SuppressLint("AppCompatCustomView")
class HudText(context: Context, attrs: AttributeSet? = null) : TextView(context, attrs) {
    var role = TextRole.PLAIN
        set(value) {
            field = value
            when (value) {
                TextRole.TITLE -> {
                    typeface = context.hudDisplay()
                    isAllCaps = true
                    letterSpacing = 0.06f
                    // Het brede lettertype neemt meer plaats in dan het gewone.
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize * 0.84f)
                    setPaddingRelative(paddingStart + context.dp(14), paddingTop, paddingEnd, paddingBottom)
                }
                TextRole.VALUE -> typeface = Typeface.create(context.hudFont(), Typeface.BOLD)
                TextRole.PLAIN -> Unit
            }
            invalidate()
        }

    init {
        // Dialogen van Android leggen zelf een lettertype op; ook daar hoort dat van het spel.
        typeface = Typeface.create(context.hudFont(), typeface?.style ?: Typeface.NORMAL)
    }

    private val mark = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private var key = 0L

    override fun onDraw(canvas: Canvas) {
        val color = currentTextColor
        if (role != TextRole.PLAIN) {
            val now = color.toLong() shl 20 xor lineHeight.toLong()
            if (now != key) {
                key = now
                paint.shader = metal(color, 0f, lineHeight.toFloat(), Shader.TileMode.REPEAT)
            }
        }
        if (role != TextRole.PLAIN || color == context.getColor(R.color.accent)) {
            paint.setShadowLayer(context.dp(if (role == TextRole.TITLE) 8 else 5).toFloat(), 0f, 0f, glow(color))
        } else {
            paint.clearShadowLayer()
        }
        super.onDraw(canvas)
        if (role == TextRole.TITLE) drawMark(canvas)
    }

    /** Wit licht geeft een groene gloed, zoals de randen van de panelen. */
    private fun glow(color: Int): Int {
        val neutral = color == context.getColor(R.color.text_primary)
        return (if (neutral) context.getColor(R.color.accent) else color) and 0xFFFFFF or if (neutral) 0x66000000 else -0x67000000
    }

    private fun drawMark(canvas: Canvas) {
        val accent = context.getColor(R.color.accent)
        val side = paddingLeft - context.dp(14).toFloat()
        val high = textSize * 0.95f
        val top = paddingTop + (lineHeight - high) / 2
        val lean = context.dp(4).toFloat()
        line.shader = null
        line.color = accent
        for (i in 0..1) {
            val x = side + i * context.dp(5)
            val wide = context.dp(if (i == 0) 3 else 1).toFloat()
            mark.reset()
            mark.moveTo(x + lean, top)
            mark.lineTo(x + lean + wide, top)
            mark.lineTo(x + wide, top + high)
            mark.lineTo(x, top + high)
            mark.close()
            canvas.drawPath(mark, line)
        }
        // Uitdovende lijn van de titel tot de rand.
        val from = paddingLeft + (layout?.getLineWidth(0) ?: 0f) + context.dp(12)
        if (width - from < context.dp(30)) return
        line.shader = LinearGradient(from, 0f, width.toFloat(), 0f, accent and 0xFFFFFF or -0x60000000, accent and 0xFFFFFF, Shader.TileMode.CLAMP)
        val y = top + high * 0.55f
        canvas.drawRect(from, y, width.toFloat(), y + context.dp(1), line)
    }
}

/** Scherm dat in de Unreal-stijl alle tekst uit de lay-outs als [HudText] aanmaakt. */
abstract class HudActivity : Activity() {
    protected var unreal = false

    override fun onCreateView(parent: View?, name: String, context: Context, attrs: AttributeSet): View? = when {
        unreal && name == "TextView" -> HudText(context, attrs)
        else -> super.onCreateView(parent, name, context, attrs)
    }
}

fun newText(context: Context): TextView = if (context.hud()) HudText(context) else TextView(context)

fun TextView.asTitle() = apply { (this as? HudText)?.role = TextRole.TITLE }
fun TextView.asValue() = apply { (this as? HudText)?.role = TextRole.VALUE }

/** Eén regel in hoofdletters die krimpt als ze niet past, voor tabs. */
fun TextView.asTab() {
    if (!context.hud()) return
    typeface = Typeface.create(context.hudFont(), Typeface.BOLD)
    isAllCaps = true
    maxLines = 1
    setPadding(context.dp(4), 0, context.dp(4), 0)
    setAutoSizeTextTypeUniformWithConfiguration(9, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
}
