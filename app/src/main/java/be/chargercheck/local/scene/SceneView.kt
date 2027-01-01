package be.chargercheck.local.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import be.chargercheck.local.Hub
import java.nio.ByteBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * De 3D-ruimte achter de pagina's. Tekent alleen als er iets beweegt, op hoogstens het gekozen aantal beelden
 * per seconde, en verlaagt zelf de resolutie als het toestel niet volgt.
 */
@SuppressLint("ViewConstructor")
class SceneView(context: Context, private val backdrop: Boolean, private val onFail: () -> Unit) :
    GLSurfaceView(context), Choreographer.FrameCallback, SensorEventListener {

    // ---- Ingesteld door de pagina's ----

    val stages = arrayOfNulls<StageView>(4)
    var level = 0f
    var watts = 0f
    var plugged = false
        set(value) {
            if (value && !field && known) pluggedAt = SystemClock.uptimeMillis()
            field = value
            known = true
        }
    var temperature = 25f
    var capacity = 1f
    var cockpit = false
    var peak = 0f
    var scaleTop = 20f
    var bars = FloatArray(0)
    var barSelected = -1

    /** Stilzetten tijdens metingen: er wordt dan niets meer getekend. */
    var frozen = false
        set(value) {
            if (field == value) return
            field = value
            report()
            wake()
        }

    // ---- Toestand ----

    private var known = false
    private var pluggedAt = -100_000L
    private var tab = 0
    private var from = 0f
    private var changedAt = -10_000L
    private var fromBox: StageBox? = null
    private val boxes = arrayOfNulls<StageBox>(4)
    private var yaw = 0f
    private var yawSpeed = 0f
    private var draggedAt = 0L
    var barScroll = 0f
        private set
    private var barSpeed = 0f
    private var tiltX = 0f
    private var tiltY = 0f
    private var restY: Float? = null
    private var activeUntil = 0L
    private var running = false
    private var posted = false
    private var lastFrame = 0L
    private var lastDraw = 0L

    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val renderer = Drawing()

    @Volatile
    private var state = SceneState(0f, StageBox(0f, 0f, 1f, 1f), backdrop)

    @Volatile
    private var expectedMs = 16.7

    private var scale = SCALES[0]

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 0, 0, 0)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun attach(index: Int, stage: StageView) {
        stages[index] = stage
        val timeline = index == LOG
        stage.onDrag = { pixels ->
            if (timeline) moveBars(pixels) else yaw += pixels / width * 4.5f
            draggedAt = SystemClock.uptimeMillis()
            wake()
        }
        stage.onRelease = { pixels ->
            if (timeline) barSpeed = pixels else yawSpeed = pixels / width * 4.5f
            wake()
        }
    }

    /** Camera naar een ander tabblad. */
    fun show(index: Int) {
        if (index == tab) return
        from = station(SystemClock.uptimeMillis())
        fromBox = state.stage
        tab = index
        changedAt = SystemClock.uptimeMillis()
        yaw = 0f
        yawSpeed = 0f
        stages[index]?.reveal()
        wake()
    }

    /** Nummer van de staaf onder [x] op het podium, of null. */
    fun barAt(x: Float): Int? {
        val stage = stages[LOG] ?: return null
        val units = (x - stage.width / 2f) / unitPixels(stage)
        val i = Math.round(barScroll - units / SceneRenderer.BAR_STEP)
        return i.takeIf { it in 0 until bars.size / 3 }
    }

    private fun unitPixels(stage: StageView): Float =
        stage.height / maxOf(SceneRenderer.LOG_HEIGHT, SceneRenderer.LOG_WIDTH * stage.height / stage.width).toFloat()

    private fun moveBars(pixels: Float) {
        val stage = stages[LOG] ?: return
        val last = (bars.size / 3 - 1).coerceAtLeast(0)
        barScroll = (barScroll + pixels / unitPixels(stage) / SceneRenderer.BAR_STEP).coerceIn(0f, last.toFloat())
    }

    // ---- Aan en uit ----

    fun start() {
        onResume()
        running = true
        sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        report()
        wake()
    }

    fun stop() {
        running = false
        sensors.unregisterListener(this)
        Choreographer.getInstance().removeFrameCallback(this)
        posted = false
        // Gewoon gesloten is geen crash, ook niet voor het eerste beeld.
        Style.trying = false
        report()
        onPause()
    }

    /** Het logboek weet zo wanneer de beelden zelf stroom verbruikten. */
    private fun report() = Hub.sceneChanged(this, running && !frozen)

    /** Even op volle snelheid, bv. na een aanraking of nieuwe waarden. */
    fun wake() {
        activeUntil = SystemClock.uptimeMillis() + ACTIVE_MS
        if (!running || posted) return
        posted = true
        lastFrame = 0
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyScale()
        wake()
    }

    private fun applyScale() {
        if (width > 0) holder.setFixedSize((width * scale).toInt(), (height * scale).toInt())
    }

    /**
     * Maakt zelf de opening in het venster waar de 3D-beelden door te zien zijn. Android doet dat pas na een
     * bevestiging die bij twee snelle wijzigingen van de resolutie kan wegvallen; dan bleef er een zwart vlak.
     */
    override fun dispatchDraw(canvas: Canvas) {
        if (renderer.frames > 0) canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        super.dispatchDraw(canvas)
    }

    private fun slower() {
        val next = SCALES.firstOrNull { it < scale } ?: return
        scale = next
        applyScale()
    }

    // ---- Elk beeld ----

    private fun station(now: Long): Float {
        val t = ((now - changedAt) / MOVE_MS).coerceIn(0f, 1f)
        val smooth = t * t * t * (t * (t * 6 - 15) + 10)
        return from + (tab - from) * smooth
    }

    private fun box(index: Int): StageBox {
        val stage = stages[index]
        if (stage != null && stage.isShown && stage.width > 0) {
            val here = IntArray(2)
            val mine = IntArray(2)
            stage.getLocationInWindow(here)
            getLocationInWindow(mine)
            boxes[index] = StageBox(
                (here[0] - mine[0]).toFloat(), (here[1] - mine[1]).toFloat(), stage.width.toFloat(), stage.height.toFloat()
            )
        }
        return boxes[index] ?: StageBox(0f, height * 0.18f, width.toFloat(), height * 0.35f)
    }

    override fun doFrame(nanos: Long) {
        posted = false
        if (!running || width == 0) return
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 0.016f else ((nanos - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
        lastFrame = nanos
        glide(dt)

        if (renderer.frames < 3) Log.d(TAG, "vraag ${renderer.frames} $width backdrop $backdrop") // TIJDELIJK
        val goal = box(tab)
        val moving = now - changedAt < MOVE_MS
        val part = if (tab.toFloat() == from) 1f else (station(now) - from) / (tab - from)
        val stage = if (moving) (fromBox ?: goal).towards(goal, part) else goal
        val visible = backdrop || moving || stage.y + stage.height > 0 && stage.y < height

        val rate = rate(now, moving, visible)
        if (nanos - lastDraw >= 1e9 / rate * 0.9) {
            lastDraw = nanos
            expectedMs = 1000.0 / rate
            state = SceneState(
                station(now), stage, backdrop, level, watts, plugged, temperature, capacity, cockpit, peak, scaleTop,
                yaw, tiltX, tiltY, (now - pluggedAt) / 1000f, bars, barScroll, barSelected
            )
            requestRender()
            stages[tab]?.tilt(tiltX, tiltY)
        }
        // Stilgezet: dit was het laatste beeld.
        if (frozen && !moving) return
        posted = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun rate(now: Long, moving: Boolean, visible: Boolean): Int {
        val chosen = if (power.isPowerSaveMode) minOf(30, Style.rate) else Style.rate
        val flowing = plugged && abs(watts) > 0.5f && !backdrop
        return when {
            moving || now < activeUntil || now - pluggedAt < 2_000 -> chosen
            !visible -> minOf(12, chosen)
            flowing -> chosen
            else -> minOf(20, chosen)
        }
    }

    /** Uitrollen na het slepen; de batterij draait daarna rustig terug naar voren. */
    private fun glide(dt: Float) {
        yaw += yawSpeed * dt
        yawSpeed *= exp(-dt * 2.2f)
        if (yaw != 0f && SystemClock.uptimeMillis() - draggedAt > 2_500) {
            // Langs de kortste weg terug, ook na enkele volle draaien.
            val turn = (2 * Math.PI).toFloat()
            yaw = (yaw - Math.round(yaw / turn) * turn) * exp(-dt * 1.5f)
            if (abs(yaw) < 0.01f) yaw = 0f else activeUntil = maxOf(activeUntil, SystemClock.uptimeMillis() + 100)
        }
        if (abs(barSpeed) > 20) {
            moveBars(barSpeed * dt)
            barSpeed *= exp(-dt * 3.5f)
        }
        if (abs(yawSpeed) > 0.1f || abs(barSpeed) > 20) activeUntil = maxOf(activeUntil, SystemClock.uptimeMillis() + 300)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = -event.values[0] / SensorManager.GRAVITY_EARTH
        val y = event.values[1] / SensorManager.GRAVITY_EARTH
        // De gewone kijkhoek verschilt per persoon: volg die traag, toon alleen het verschil.
        val rest = restY?.let { it + (y - it) * 0.004f } ?: y
        restY = rest
        val newX = tiltX + (x.coerceIn(-0.8f, 0.8f) - tiltX) * 0.2f
        val newY = tiltY + ((y - rest).coerceIn(-0.8f, 0.8f) - tiltY) * 0.2f
        if (abs(newX - tiltX) + abs(newY - tiltY) > 0.004f && !frozen) wake()
        tiltX = newX
        tiltY = newY
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // ---- Tekenthread ----

    private inner class Drawing : Renderer {
        private val scene = SceneRenderer(::drawFace)
        private var failed = false
        private var last = 0L
        private var slow = 0
        @Volatile
        var frames = 0

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) = guard { scene.init() }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) = guard {
            scene.resize(width, height)
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    holder.surface.setFrameRate(Style.rate.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "Beeldsnelheid niet ingesteld", e)
                }
            }
        }

        override fun onDrawFrame(gl: GL10?) = guard {
            val now = System.nanoTime()
            val dt = if (last == 0L) 0.016 else (now - last) / 1e9
            last = now
            scene.draw(state, this@SceneView.width, this@SceneView.height, dt)
            if (++frames == 20) post { Style.trying = false }
            if (frames == 2) postInvalidate()
            if (frames in listOf(1, 2, 10, 50)) Log.d(TAG, "beeld $frames ${this@SceneView.width}x${this@SceneView.height} schaal $scale backdrop $backdrop") // TIJDELIJK
            // Blijft het toestel achter, dan een lagere resolutie.
            slow = if (dt * 1000 > expectedMs * 1.6 && dt < 1) slow + 1 else maxOf(0, slow - 2)
            if (slow > 25 && frames > 60) {
                slow = -30
                post { slower() }
            }
        }

        private fun guard(work: () -> Unit) {
            if (failed) return
            try {
                work()
            } catch (e: RuntimeException) {
                failed = true
                Log.e(TAG, "3D-beeld mislukt", e)
                post(onFail)
            }
        }
    }

    /** Streepjes en cijfers van de wattmeter. */
    private fun drawFace(top: Float): ByteBuffer {
        val size = SceneRenderer.FACE
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = size * 0.062f
            typeface = context.hudDisplay()
        }
        val c = size / 2f
        for (i in 0..50) {
            val a = SceneRenderer.GAUGE_START + SceneRenderer.GAUGE_SWEEP * i / 50
            val long = i % 10 == 0
            val x = cos(a).toFloat()
            val y = sin(a).toFloat()
            paint.strokeWidth = size * if (long) 0.009f else 0.004f
            val inner = c * if (long) 0.70f else 0.755f
            canvas.drawLine(c + x * inner, c + y * inner, c + x * c * 0.80f, c + y * c * 0.80f, paint)
            if (long) canvas.drawText("${(top * i / 50).toInt()}", c + x * c * 0.57f, c + y * c * 0.57f + size * 0.024f, paint)
        }
        val raw = ByteBuffer.allocate(bitmap.rowBytes * size)
        bitmap.copyPixelsToBuffer(raw)
        val result = ByteBuffer.allocateDirect(size * size)
        for (y in 0 until size) result.put(raw.array(), y * bitmap.rowBytes, size)
        bitmap.recycle()
        result.rewind()
        return result
    }

    private companion object {
        const val TAG = "ChargerCheck"
        const val LOG = 3
        const val MOVE_MS = 850f
        const val ACTIVE_MS = 3_000L
        val SCALES = listOf(0.75f, 0.6f, 0.48f, 0.38f)
    }
}
