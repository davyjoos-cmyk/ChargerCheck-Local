package be.chargercheck.local

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView

class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var live: LivePage
    private lateinit var test: TestPage
    private lateinit var battery: BatteryPage
    private lateinit var log: LogPage
    private lateinit var pages: List<View>
    private lateinit var tabs: List<TextView>
    private var selected = 0

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, REFRESH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        Hub.init(this)

        val updater = Updater(this)
        findViewById<TextView>(R.id.version).text = "Versie ${Hub.versionName(this)}"
        findViewById<View>(R.id.update).setOnClickListener { updater.check() }

        live = LivePage(this)
        test = TestPage(this, findViewById(R.id.test_content))
        battery = BatteryPage(this, findViewById(R.id.battery_content))
        log = LogPage(this, findViewById(R.id.log_content))

        pages = listOf(findViewById(R.id.page_live), findViewById(R.id.page_test),
            findViewById(R.id.page_battery), findViewById(R.id.page_log))
        tabs = listOf(findViewById(R.id.tab_live), findViewById(R.id.tab_test),
            findViewById(R.id.tab_battery), findViewById(R.id.tab_log))
        tabs.forEachIndexed { i, tab -> tab.setOnClickListener { select(i) } }
        select(savedInstanceState?.getInt("tab") ?: 0)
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
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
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
    }

    private fun select(index: Int) {
        selected = index
        pages.forEachIndexed { i, page -> page.visibility = if (i == index) View.VISIBLE else View.GONE }
        tabs.forEachIndexed { i, tab ->
            tab.isSelected = i == index
            tab.setTextColor(getColor(if (i == index) R.color.accent else R.color.text_secondary))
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
