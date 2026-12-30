package be.chargercheck.local

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
import java.util.Locale

class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private val normalizer = CurrentNormalizer()
    private lateinit var prefs: SharedPreferences
    private lateinit var batteryManager: BatteryManager
    private var sysfsCycles: Int? = null

    private lateinit var currentView: TextView
    private lateinit var powerView: TextView
    private lateinit var speedView: TextView
    private lateinit var voltageView: TextView
    private lateinit var levelView: TextView
    private lateinit var plugView: TextView
    private lateinit var statusView: TextView
    private lateinit var temperatureView: TextView
    private lateinit var healthView: TextView
    private lateinit var cyclesView: TextView
    private lateinit var technologyView: TextView
    private lateinit var rawView: TextView
    private lateinit var unitView: TextView
    private lateinit var signView: TextView

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, REFRESH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        batteryManager = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        loadSettings()

        currentView = findViewById(R.id.current)
        powerView = findViewById(R.id.power)
        speedView = findViewById(R.id.speed)

        val rows = findViewById<ViewGroup>(R.id.rows)
        levelView = addRow(rows, R.string.battery_level)
        statusView = addRow(rows, R.string.charging_status)
        plugView = addRow(rows, R.string.plug_type)
        voltageView = addRow(rows, R.string.voltage)
        temperatureView = addRow(rows, R.string.temperature)
        healthView = addRow(rows, R.string.health)
        cyclesView = addRow(rows, R.string.cycles)
        technologyView = addRow(rows, R.string.technology)

        val settings = findViewById<ViewGroup>(R.id.settings)
        rawView = addRow(settings, R.string.raw_value)
        unitView = addRow(settings, R.string.unit) {
            normalizer.unitMode = next(normalizer.unitMode, UnitMode.values())
        }
        signView = addRow(settings, R.string.sign) {
            normalizer.signMode = next(normalizer.signMode, SignMode.values())
        }
    }

    // Alleen uitlezen zolang de app zichtbaar is.
    override fun onStart() {
        super.onStart()
        sysfsCycles = readSysfsCycles()
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        saveSettings()
        super.onStop()
    }

    private fun refresh() {
        // Sticky broadcast: zonder receiver krijg je meteen de laatste batterijstatus.
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return

        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plug = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING
        val plugged = plug != 0

        val millivolts = battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val volts = if (millivolts > 0) millivolts / 1000.0 else null

        val raw = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val milliAmps =
            if (raw == Int.MIN_VALUE) null else normalizer.toMilliAmps(raw, plugged, charging)
        val watts = if (volts != null && milliAmps != null) volts * milliAmps / 1000.0 else null

        currentView.text = milliAmps?.let { format("%+.0f mA", it) } ?: NONE
        powerView.text = watts?.let { format("%+.1f W", it) } ?: NONE
        speedView.setText(speedLabel(status, plugged, watts))
        voltageView.text = volts?.let { format("%.2f V", it) } ?: NONE

        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        levelView.text = if (level >= 0 && scale > 0) "${level * 100 / scale} %" else NONE

        temperatureView.text =
            if (battery.hasExtra(BatteryManager.EXTRA_TEMPERATURE)) {
                format("%.1f °C", battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0)
            } else {
                NONE
            }

        statusView.setText(statusLabel(status))
        plugView.setText(plugLabel(plug))
        healthView.setText(healthLabel(battery.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)))
        cyclesView.text =
            (intentCycles(battery) ?: sysfsCycles)?.toString() ?: getString(R.string.not_supported)
        technologyView.text =
            battery.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() } ?: NONE

        rawView.text = if (raw == Int.MIN_VALUE) getString(R.string.not_supported) else raw.toString()
        showSettings()
    }

    private fun showSettings() {
        val unit = if (normalizer.usesMicro) "µA" else "mA"
        unitView.text = if (normalizer.unitMode == UnitMode.AUTO) "Auto ($unit)" else unit
        signView.setText(
            when (normalizer.signMode) {
                SignMode.AUTO -> R.string.sign_auto
                SignMode.NORMAL -> R.string.sign_normal
                SignMode.INVERTED -> R.string.sign_inverted
            }
        )
    }

    /** Schatting op basis van het vermogen dat de batterij in gaat, niet het vermogen van de lader. */
    private fun speedLabel(status: Int, plugged: Boolean, watts: Double?): Int = when {
        status == BatteryManager.BATTERY_STATUS_FULL -> R.string.speed_full
        !plugged -> R.string.speed_unplugged
        watts == null -> R.string.unknown
        watts < 0 -> R.string.speed_draining
        status != BatteryManager.BATTERY_STATUS_CHARGING -> R.string.speed_idle
        watts < 5 -> R.string.speed_slow
        watts < 15 -> R.string.speed_standard
        watts < 40 -> R.string.speed_fast
        else -> R.string.speed_ultra
    }

    private fun statusLabel(status: Int): Int = when (status) {
        BatteryManager.BATTERY_STATUS_CHARGING -> R.string.status_charging
        BatteryManager.BATTERY_STATUS_DISCHARGING -> R.string.status_discharging
        BatteryManager.BATTERY_STATUS_FULL -> R.string.status_full
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> R.string.status_not_charging
        else -> R.string.unknown
    }

    private fun plugLabel(plug: Int): Int = when (plug) {
        0 -> R.string.plug_none
        BatteryManager.BATTERY_PLUGGED_AC -> R.string.plug_ac
        BatteryManager.BATTERY_PLUGGED_USB -> R.string.plug_usb
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> R.string.plug_wireless
        BatteryManager.BATTERY_PLUGGED_DOCK -> R.string.plug_dock
        else -> R.string.unknown
    }

    private fun healthLabel(health: Int): Int = when (health) {
        BatteryManager.BATTERY_HEALTH_GOOD -> R.string.health_good
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> R.string.health_overheat
        BatteryManager.BATTERY_HEALTH_DEAD -> R.string.health_dead
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> R.string.health_over_voltage
        BatteryManager.BATTERY_HEALTH_COLD -> R.string.health_cold
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> R.string.health_failure
        else -> R.string.unknown
    }

    /** Android 14+. 0 of lager telt als "niet gemeld": dat is ook de standaardwaarde zonder ondersteuning. */
    private fun intentCycles(battery: Intent): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return battery.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it > 0 }
    }

    /** De meeste toestellen blokkeren dit bestand voor gewone apps; dan is het resultaat null. */
    private fun readSysfsCycles(): Int? = try {
        File("/sys/class/power_supply/battery/cycle_count")
            .readText().trim().toIntOrNull()?.takeIf { it > 0 }
    } catch (e: Exception) {
        null
    }

    private fun addRow(parent: ViewGroup, label: Int, onTap: (() -> Unit)? = null): TextView {
        val row = layoutInflater.inflate(R.layout.row, parent, false)
        row.findViewById<TextView>(R.id.label).setText(label)
        if (onTap != null) {
            row.setBackgroundResource(R.drawable.tap_background)
            row.setOnClickListener(View.OnClickListener {
                onTap()
                refresh()
            })
        }
        parent.addView(row)
        return row.findViewById(R.id.value)
    }

    private fun <T : Enum<T>> next(current: T, all: Array<T>): T = all[(current.ordinal + 1) % all.size]

    private fun format(pattern: String, value: Double): String =
        String.format(Locale.getDefault(), pattern, value)

    private fun loadSettings() {
        normalizer.unitMode =
            UnitMode.values().getOrElse(prefs.getInt("unitMode", 0)) { UnitMode.AUTO }
        normalizer.signMode =
            SignMode.values().getOrElse(prefs.getInt("signMode", 0)) { SignMode.AUTO }
        normalizer.microDetected = prefs.getBoolean("micro", false)
        normalizer.seenPositive = prefs.getBoolean("positive", false)
        normalizer.seenNegative = prefs.getBoolean("negative", false)
        if (prefs.contains("inverted")) {
            normalizer.invertedDetected = prefs.getBoolean("inverted", false)
        }
    }

    private fun saveSettings() {
        val editor = prefs.edit()
            .putInt("unitMode", normalizer.unitMode.ordinal)
            .putInt("signMode", normalizer.signMode.ordinal)
            .putBoolean("micro", normalizer.microDetected)
            .putBoolean("positive", normalizer.seenPositive)
            .putBoolean("negative", normalizer.seenNegative)
        normalizer.invertedDetected?.let { editor.putBoolean("inverted", it) }
        editor.apply()
    }

    private companion object {
        const val REFRESH_MS = 1000L
        const val NONE = "–"
    }
}
