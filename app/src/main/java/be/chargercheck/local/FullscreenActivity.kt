package be.chargercheck.local

import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import be.chargercheck.local.scene.SceneView
import be.chargercheck.local.scene.Style
import be.chargercheck.local.scene.HudActivity
import be.chargercheck.local.scene.asValue
import be.chargercheck.local.scene.newText

/** De gekozen grafiek liggend en schermvullend, met grote cijfers die van op afstand leesbaar zijn. */
class FullscreenActivity : HudActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var panel: ChartPanel
    private lateinit var level: TextView
    private lateinit var watts: TextView
    private lateinit var amps: TextView
    private lateinit var heat: TextView
    private var scene: SceneView? = null

    private val ticker = object : Runnable {
        override fun run() {
            Hub.sample()?.let(::update)
            handler.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Hub.init(this)
        unreal = Style.active(this)
        if (unreal) setTheme(R.style.AppTheme_Unreal)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (!unreal) setBackgroundColor(getColor(R.color.background))
            setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun figure(color: Int) = newText(this).asValue().also {
            it.setTextColor(getColor(color))
            it.setAutoSizeTextTypeUniformWithConfiguration(16, 38, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            it.maxLines = 1
            it.gravity = Gravity.CENTER_VERTICAL
            it.fontFeatureSettings = "tnum"
            header.addView(it, LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(12) })
        }
        level = figure(R.color.text_primary)
        watts = figure(R.color.accent)
        amps = figure(R.color.second_line)
        heat = figure(R.color.text_primary)
        header.addView(Button(this).apply {
            text = getString(R.string.close)
            setPadding(dp(20), 0, dp(20), 0)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)))
        root.addView(header)

        val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(holder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        panel = ChartPanel(this, holder, compact = true)
        val frame = FrameLayout(this)
        frame.addView(root)
        setContentView(frame)
        if (unreal) scene = addScene(frame, backdrop = true)
        // Weg van de camera-uitsparing blijven, ook als de balken verborgen zijn.
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 28) insets.displayCutout?.let {
                view.setPadding(dp(24) + it.safeInsetLeft, dp(12), dp(24) + it.safeInsetRight, dp(12))
            }
            insets
        }
        hideBars()
    }

    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    override fun onStart() {
        super.onStart()
        handler.post(ticker)
        scene?.start()
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        scene?.stop()
        Hub.flush()
        super.onStop()
    }

    private fun update(r: Reading) {
        level.text = "${r.level} %"
        watts.text = "${signed(r.watts, 1)} W"
        amps.text = "${signed(r.milliAmps, 0)} mA"
        heat.text = r.temperature?.let { "${number(it, 1)} °C" } ?: NONE
        heat.setTextColor(getColor(LivePage.temperatureColor(r.temperature)))
        panel.show()
        scene?.let {
            it.watts = (r.watts ?: 0.0).toFloat()
            it.plugged = r.plugged
            it.temperature = (r.temperature ?: 25.0).toFloat()
        }
    }
}
