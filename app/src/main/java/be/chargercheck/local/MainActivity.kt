package be.chargercheck.local

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import be.chargercheck.local.scene.Corner
import be.chargercheck.local.scene.Figure
import be.chargercheck.local.scene.SceneView
import be.chargercheck.local.scene.StageView
import be.chargercheck.local.scene.HudActivity
import be.chargercheck.local.scene.Style
import be.chargercheck.local.scene.asTab
import be.chargercheck.local.scene.asTitle

class MainActivity : HudActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var live: LivePage
    private lateinit var test: TestPage
    private lateinit var battery: BatteryPage
    private lateinit var log: LogPage
    private lateinit var pages: List<View>
    private lateinit var tabs: List<TextView>
    private var selected = 0
    private var scene: SceneView? = null
    private var benchStage: StageView? = null
    private var batteryStage: StageView? = null
    private var logStage: StageView? = null

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, REFRESH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Hub.init(this)
        val crashed = Style.trying
        if (crashed) {
            Style.trying = false
            Style.unreal = false
        }
        unreal = Style.active(this)
        if (unreal) setTheme(R.style.AppTheme_Unreal)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        if (unreal) scene = addScene(findViewById(R.id.root), backdrop = false)
        if (crashed) info("Stijl teruggezet", "De 3D-beelden startten de vorige keer niet goed. De app staat weer op de " +
            "gewone stijl. Opnieuw proberen kan bij Live, onder Instellingen.")

        val updater = Updater(this)
        findViewById<TextView>(R.id.version).text = "Versie ${Hub.versionName(this)}"
        findViewById<View>(R.id.update).setOnClickListener { updater.check() }

        live = LivePage(this, scene)
        test = TestPage(this, below(R.id.test_content, 1, 270) { benchStage = it })
        battery = BatteryPage(this, below(R.id.battery_content, 2, 245) { batteryStage = it })
        log = LogPage(this, below(R.id.log_content, 3, 300) { logStage = it })
        test.onBusy = { scene?.frozen = it }

        pages = listOf(findViewById(R.id.page_live), findViewById(R.id.page_test),
            findViewById(R.id.page_battery), findViewById(R.id.page_log))
        tabs = listOf(findViewById(R.id.tab_live), findViewById(R.id.tab_test),
            findViewById(R.id.tab_battery), findViewById(R.id.tab_log))
        tabs.forEach { it.asTab() }
        if (unreal) findViewById<TextView>(R.id.app_title).asTitle().apply {
            maxLines = 1
            setPaddingRelative(paddingStart, 0, dp(10), 0)
            setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            layoutParams = layoutParams.apply { width = ViewGroup.LayoutParams.MATCH_PARENT }
        }
        tabs.forEachIndexed { i, tab -> tab.setOnClickListener { select(i) } }
        select(savedInstanceState?.getInt("tab") ?: 0)
    }

    /** Pagina-inhoud, in de Unreal-stijl onder een podium voor het 3D-model. */
    private fun below(id: Int, index: Int, height: Int, keep: (StageView) -> Unit): ViewGroup {
        val page = findViewById<LinearLayout>(id)
        val scene = scene ?: return page
        val stage = StageView(this, height)
        keep(stage)
        scene.attach(index, stage)
        page.addView(stage)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            page.addView(this)
        }
    }

    private fun showScene(r: Reading) {
        val scene = scene ?: return
        scene.level = r.level.coerceAtLeast(0).toFloat()
        scene.watts = (r.watts ?: 0.0).toFloat()
        scene.plugged = r.plugged
        scene.temperature = (r.temperature ?: 25.0).toFloat()
        val percent = Hub.capacity()?.let { c -> Hub.reader.designMah?.let { c.value * 100 / it } }
        scene.capacity = ((percent ?: 100.0) / 100).toFloat().coerceIn(0.05f, 1f)
        when (selected) {
            1 -> benchStage?.show(test.figures(r))
            2 -> batteryStage?.show(listOfNotNull(
                Figure(Corner.TOP_LEFT, percent?.let { "${number(it, 0)} %" } ?: NONE, "capaciteit over"),
                Figure(Corner.TOP_RIGHT, r.temperature?.let { "${number(it, 1)} °C" } ?: NONE, "temperatuur",
                    LivePage.temperatureColor(r.temperature)),
                r.cycles?.let { Figure(Corner.BOTTOM_LEFT, "$it", "laadcycli") }
            ))
            3 -> logStage?.let { log.showStage(scene, it) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", selected)
    }

    // Elke seconde uitlezen, alleen zolang de app zichtbaar is.
    override fun onStart() {
        super.onStart()
        Hub.listener = null
        if (Hub.autoLog) LogService.apply(this)
        handler.post(ticker)
        scene?.start()
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        scene?.stop()
        // Een meting met het scherm uit loopt door; de service levert dan de metingen.
        if (test.runsInBackground) Hub.listener = test::update else test.stop(null)
        Hub.flush()
        super.onStop()
    }

    override fun onDestroy() {
        Hub.listener = null
        test.stop(null)
        super.onDestroy()
    }

    fun refresh() {
        val reading = Hub.sample() ?: return
        test.update(reading)
        if (selected == 0) live.update(reading)
        if (selected == 2) battery.update(reading)
        if (selected == 3) log.update()
        showScene(reading)
    }

    private fun select(index: Int) {
        val changed = selected != index
        selected = index
        scene?.show(index)
        pages.forEachIndexed { i, page -> page.visibility = if (i == index) View.VISIBLE else View.GONE }
        tabs.forEachIndexed { i, tab ->
            tab.isSelected = i == index
            tab.setTextColor(getColor(if (i == index) R.color.accent else R.color.text_secondary))
        }
        if (scene != null && changed) {
            pages[index].alpha = 0f
            pages[index].animate().alpha(1f).setStartDelay(150).setDuration(350).start()
        }
        refresh()
        if (index == 1) test.chargersChanged()
        if (index == 2) battery.show()
    }

    fun showSession(s: Session) = log.details(s)

    private companion object {
        const val REFRESH_MS = 1000L
    }
}
