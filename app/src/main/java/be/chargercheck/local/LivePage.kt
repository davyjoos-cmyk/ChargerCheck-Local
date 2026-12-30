package be.chargercheck.local

import android.app.AlertDialog
import android.os.BatteryManager
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView

/** Tabblad Live: alle actuele waarden, de grafiek en de stroomcorrectie. */
class LivePage(private val activity: MainActivity) {
    private val normalizer get() = Hub.reader.normalizer
    private var chartInMilliAmps = false

    private val warning: TextView = activity.findViewById(R.id.warning)
    private val current: TextView = activity.findViewById(R.id.current)
    private val power: TextView = activity.findViewById(R.id.power)
    private val speed: TextView = activity.findViewById(R.id.speed)
    private val chartTitle: TextView = activity.findViewById(R.id.chart_title)
    private val chartSummary: TextView = activity.findViewById(R.id.chart_summary)
    private val chart = ChartView(activity)

    private val rows: ViewGroup = activity.findViewById(R.id.rows)
    private val level = row(R.string.battery_level)
    private val status = row(R.string.charging_status)
    private val plug = row(R.string.plug_type)
    private val timeToFull = row(R.string.time_to_full)
    private val charged = row(R.string.charged_session)
    private val voltage = row(R.string.voltage)
    private val temperature = row(R.string.temperature)
    private val thermal = row(R.string.thermal_status)
    private val health = row(R.string.health)
    private val capacity = row(R.string.capacity)
    private val cycles = row(R.string.cycles)
    private val technology = row(R.string.technology)
    private val maxInput = row(R.string.max_input)
    private val idle = row(R.string.idle_current)

    private val settings: ViewGroup = activity.findViewById(R.id.settings)
    private val raw = settings.addRow(text(R.string.raw_value))
    private val unit = settings.addRow(text(R.string.unit)) {
        normalizer.unitMode = next(normalizer.unitMode, UnitMode.values())
        activity.refresh()
    }
    private val sign = settings.addRow(text(R.string.sign)) {
        normalizer.signMode = next(normalizer.signMode, SignMode.values())
        activity.refresh()
    }
    private val design = settings.addRow(text(R.string.design_capacity)) { askDesignCapacity() }

    init {
        activity.findViewById<ViewGroup>(R.id.chart_holder).addView(chart)
        activity.findViewById<View>(R.id.chart_card).setOnClickListener {
            chartInMilliAmps = !chartInMilliAmps
            showChart()
        }
    }

    fun update(r: Reading) {
        current.text = "${signed(r.milliAmps, 0)} mA"
        power.text = "${signed(r.watts, 1)} W"
        speed.setText(speedLabel(r))

        level.text = if (r.level >= 0) "${r.level} %" else NONE
        status.setText(statusLabel(r.status))
        plug.setText(plugLabel(r.plug))
        timeToFull.text = timeToFullMs(r)?.let { (ms, exact) ->
            if (exact) duration(ms) else "≈ ${duration(ms)}"
        } ?: NONE
        val session = Hub.tracker.current
        charged.text = session?.let { "${number(it.mah, 0)} mAh · ${number(it.wh, 1)} Wh" } ?: NONE
        voltage.text = r.volts?.let { "${number(it, 2)} V" } ?: NONE
        temperature.text = r.temperature?.let { "${number(it, 1)} °C" } ?: NONE
        temperature.setTextColor(activity.getColor(temperatureColor(r.temperature)))
        thermal.text = r.thermalStatus?.let(::thermalLabel) ?: text(R.string.not_supported)
        health.setText(healthLabel(r.health))
        capacity.text = capacityText(r)
        cycles.text = r.cycles?.toString() ?: text(R.string.not_supported)
        technology.text = r.technology ?: NONE
        maxInput.text = maxInputText(r)
        idle.text = session?.idleMilliAmps?.let { "${signed(it, 0)} mA" } ?: NONE

        raw.text = r.raw?.toString() ?: text(R.string.not_supported)
        val unitName = if (normalizer.usesMicro) "µA" else "mA"
        unit.text = if (normalizer.unitMode == UnitMode.AUTO) "Auto ($unitName)" else unitName
        sign.setText(
            when (normalizer.signMode) {
                SignMode.AUTO -> R.string.sign_auto
                SignMode.NORMAL -> R.string.sign_normal
                SignMode.INVERTED -> R.string.sign_inverted
            }
        )
        design.text = Hub.reader.designMah?.let { "$it mAh" } ?: "Tik om in te vullen"

        warning.showIf(warnings(r).joinToString("\n"))
        showChart()
    }

    private fun warnings(r: Reading): List<String> = listOfNotNull(
        r.temperature?.let {
            when {
                it >= HOT -> "Batterij te warm (${number(it, 1)} °C). Koppel de lader los en laat afkoelen."
                it >= WARM -> "Batterij wordt warm (${number(it, 1)} °C)."
                else -> null
            }
        },
        "Lader te zwak: de batterij loopt leeg terwijl hij aangesloten is."
            .takeIf { isChargerTooWeak(Hub.history) },
        "Onstabiele verbinding: controleer kabel, stekker en laadpoort."
            .takeIf { Hub.stability.isUnstable(r.at) }
    )

    private fun showChart() {
        val history = Hub.history
        val now = history.lastOrNull()?.at ?: return
        val xs = ArrayList<Double>()
        val ys = ArrayList<Double>()
        var previous = 0L
        for (r in history) {
            if (previous != 0L && r.at - previous > GAP_MS) {
                xs.add((r.at - now) / 1000.0)
                ys.add(Double.NaN)
            }
            xs.add((r.at - now) / 1000.0)
            ys.add((if (chartInMilliAmps) r.milliAmps else r.watts) ?: Double.NaN)
            previous = r.at
        }
        chart.show(
            xs.toDoubleArray(), ys.toDoubleArray(), -WINDOW_S, 0.0,
            listOf("-5 min", "-2,5 min", "nu"), "Grafiek start na enkele seconden"
        )

        chartTitle.text = if (chartInMilliAmps) "Stroom in mA (tik voor W)" else "Vermogen in W (tik voor mA)"
        val valid = ys.filter { !it.isNaN() }
        if (valid.isEmpty()) {
            chartSummary.text = NONE
            return
        }
        val decimals = if (chartInMilliAmps) 0 else 1
        val summary = "Min ${number(valid.minOrNull()!!, decimals)}  ·  " +
            "gem. ${number(valid.average(), decimals)}  ·  max ${number(valid.maxOrNull()!!, decimals)}"
        chartSummary.text = summary
        chart.contentDescription = "${chartTitle.text}. $summary"
    }

    private fun capacityText(r: Reading): String {
        if (r.remainingMah == null) return text(R.string.not_supported)
        val mah = r.capacityMah ?: return "Vanaf 20 % geladen"
        val percent = Hub.reader.designMah?.let { mah * 100 / it }
        return when {
            percent == null -> "≈ ${number(mah, 0)} mAh"
            // Zo'n afwijking komt van een foute ladingsteller, niet van slijtage.
            percent !in 30.0..130.0 -> "Onbetrouwbare waarde van toestel"
            else -> "≈ ${number(mah, 0)} mAh (${number(percent, 0)} %)"
        }
    }

    private fun maxInputText(r: Reading): String {
        val amps = r.maxInputAmps
        val volts = r.maxInputVolts
        return when {
            !r.plugged -> NONE
            amps != null && volts != null -> "${number(volts, 1)} V · ${number(amps, 2)} A"
            amps != null -> "${number(amps, 2)} A"
            else -> text(R.string.not_supported)
        }
    }

    private fun askDesignCapacity() {
        val input = EditText(activity)
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.hint = "mAh, bv. 5000"
        Hub.reader.designMah?.let { input.setText(it.toString()) }
        AlertDialog.Builder(activity)
            .setTitle("Capaciteit van een nieuwe batterij")
            .setView(input)
            .setPositiveButton("Opslaan") { _, _ ->
                Hub.reader.designMah = input.text.toString().toIntOrNull()?.takeIf { it in 500..50_000 }
                activity.refresh()
            }
            .setNegativeButton("Annuleren", null)
            .show()
    }

    /** Schatting op basis van het vermogen dat de batterij in gaat, niet het vermogen van de lader. */
    private fun speedLabel(r: Reading): Int {
        val watts = r.watts
        return when {
            r.status == BatteryManager.BATTERY_STATUS_FULL -> R.string.speed_full
            !r.plugged -> R.string.speed_unplugged
            watts == null -> R.string.unknown
            watts < 0 -> R.string.speed_draining
            !r.charging -> R.string.speed_idle
            watts < 5 -> R.string.speed_slow
            watts < 15 -> R.string.speed_standard
            watts < 40 -> R.string.speed_fast
            else -> R.string.speed_ultra
        }
    }

    private fun statusLabel(status: Int): Int = when (status) {
        BatteryManager.BATTERY_STATUS_CHARGING -> R.string.status_charging
        BatteryManager.BATTERY_STATUS_DISCHARGING -> R.string.status_discharging
        BatteryManager.BATTERY_STATUS_FULL -> R.string.status_full
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> R.string.status_not_charging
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

    private fun thermalLabel(status: Int): String =
        listOf("Normal", "Light throttling", "Moderate throttling", "Severe", "Critical", "Emergency", "Shutdown")
            .getOrElse(status) { text(R.string.unknown) }

    private fun row(label: Int) = rows.addRow(text(label))
    private fun text(id: Int) = activity.getString(id)
    private fun <T : Enum<T>> next(value: T, all: Array<T>): T = all[(value.ordinal + 1) % all.size]

    companion object {
        private const val WARM = 40.0
        private const val HOT = 45.0
        private const val WINDOW_S = 300.0
        private const val GAP_MS = 10_000L

        fun temperatureColor(value: Double?): Int = when {
            value == null || value < WARM -> R.color.text_primary
            value < HOT -> R.color.warm
            else -> R.color.hot
        }

        fun plugLabel(plug: Int): Int = when (plug) {
            0 -> R.string.plug_none
            BatteryManager.BATTERY_PLUGGED_AC -> R.string.plug_ac
            BatteryManager.BATTERY_PLUGGED_USB -> R.string.plug_usb
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> R.string.plug_wireless
            BatteryManager.BATTERY_PLUGGED_DOCK -> R.string.plug_dock
            else -> R.string.unknown
        }
    }
}
