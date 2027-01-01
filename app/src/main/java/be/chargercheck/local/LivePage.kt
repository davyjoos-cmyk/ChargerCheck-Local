package be.chargercheck.local

import android.app.AlertDialog
import android.content.Intent
import android.os.BatteryManager
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import be.chargercheck.local.scene.Corner
import be.chargercheck.local.scene.Figure
import be.chargercheck.local.scene.SceneView
import be.chargercheck.local.scene.StageView
import be.chargercheck.local.scene.Style

/** Tabblad Live: alle actuele waarden, de grafiek en de stroomcorrectie. */
class LivePage(private val activity: MainActivity, private val scene: SceneView?) {
    private val normalizer get() = Hub.reader.normalizer
    private var selfTest: ArrayList<Reading>? = null

    private val warning: TextView = activity.findViewById(R.id.warning)
    private val current: TextView = activity.findViewById(R.id.current)
    private val power: TextView = activity.findViewById(R.id.power)
    private val speed: TextView = activity.findViewById(R.id.speed)
    private val dial = DialView(activity)
    private val stage: StageView? = scene?.let { StageView(activity, 350) }
    private val panel = ChartPanel(activity, activity.findViewById(R.id.chart_holder))

    private val rows: ViewGroup = activity.findViewById(R.id.rows)
    private val level = row(R.string.battery_level,
        "Het batterijpercentage zoals Android het doorgeeft. Fabrikanten ronden dit af en laten het soms wat afwijken van de echte lading.")
    private val status = row(R.string.charging_status,
        "Not charging betekent: aangesloten, maar het toestel laadt bewust niet, bv. door batterijbescherming of warmte.")
    private val plug = row(R.string.plug_type,
        "USB betekent dat het toestel een gewone USB-poort ziet, zoals die van een computer. Een echte lader verschijnt als Wall Charger.")
    private val charger = row(R.string.charger, "") { pickCharger() }
    private val why = row(R.string.why_speed, "") { explainSpeed() }
    private val timeLeft = row(R.string.time_left, "") { explainTimeLeft() }
    private val checkpoint = row(R.string.time_left,
        "Het verwachte batterijpercentage op dat moment, als je het toestel blijft gebruiken zoals nu en niet laadt.")
    private val timeTo80 = row(R.string.time_to_80,
        "Berekend uit je huidige vermogen en je eerdere laadbeurten. Hoe meer beurten in het logboek, hoe betrouwbaarder.")
    private val timeToFull = row(R.string.time_to_full,
        "De schatting van Android zelf als je toestel die geeft. Anders berekend uit je vermogen en eerdere laadbeurten.")
    private val in15 = row(R.string.in_15_min,
        "Het verwachte batterijpercentage na een kwartier laden aan het huidige tempo.")
    private val charged = row(R.string.charged_session,
        "Wat er sinds het aansluiten in de batterij ging: de stroom, opgeteld over de tijd.")
    private val voltage = row(R.string.voltage,
        "De spanning van de batterij, niet die van de lader. Bij een lithiumcel ongeveer 3,5 V leeg tot 4,5 V vol. " +
            "Android ververst ze trager dan de stroom.")
    private val temperature = row(R.string.temperature,
        "Vanaf 40 °C kleurt de waarde oranje, vanaf 45 °C rood. Warmte tijdens het laden versnelt de slijtage.")
    private val thermal = row(R.string.thermal_status,
        "Hoe sterk Android het toestel afremt door warmte, van Normal tot Shutdown. Beschikbaar vanaf Android 10.")
    private val health = row(R.string.health,
        "Een ruwe status van het toestel. Good zegt niets over slijtage: kijk daarvoor in het tabblad Batterij.")
    private val capacity = row(R.string.capacity,
        "Hoeveel lading een volle batterij nu bevat, tegenover een nieuwe. De capaciteitstest in het tabblad Batterij " +
            "is nauwkeuriger dan de teller van het toestel.")
    private val cycles = row(R.string.cycles,
        "Het aantal volledige laadcycli. Veel toestellen geven dit niet door aan apps, zeker voor Android 14.")
    private val technology = row(R.string.technology, "Het type batterij, zoals de fabrikant het invulde.")
    private val maxInput = row(R.string.max_input,
        "De hoogste invoer die toestel en lader volgens Android afspraken. Bij snelladers van de fabrikant zelf klopt dit vaak niet.")
    private val idle = row(R.string.idle_current,
        "De gemiddelde stroom terwijl de batterij vol is en de lader blijft hangen. Rond 0 mA voedt de lader het toestel rechtstreeks.")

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
    private val test = settings.addRow("Zelftest", "Starten") { startSelfTest() }

    init {
        if (Style.supported(activity)) {
            settings.addRow("Stijl", if (scene != null) "Unreal" else "Gewoon") {
                Style.trying = false
                Style.unreal = scene == null
                activity.recreate()
            }
        }
        if (scene != null) {
            lateinit var rate: TextView
            rate = settings.addRow("Beelden per seconde", "${Style.rate}") {
                Style.rate = Style.RATES[(Style.RATES.indexOf(Style.rate) + 1) % Style.RATES.size]
                rate.text = "${Style.rate}"
            }
            settings.addNote("Meer beelden bewegen vloeiender, maar verbruiken meer. Tijdens metingen staan de beelden stil.")
        }
    }

    init {
        dial.gauge = Hub.prefs.getBoolean("gauge", false)
        fun swap() {
            dial.gauge = !dial.gauge
            Hub.prefs.edit().putBoolean("gauge", dial.gauge).apply()
            activity.refresh()
        }
        activity.findViewById<ViewGroup>(R.id.dial_holder).apply {
            addView(dial)
            setOnClickListener { swap() }
        }
        if (scene != null && stage != null) {
            // De 3D-batterij vervangt de ring en de grote cijfers.
            activity.findViewById<View>(R.id.main_figures).visibility = View.GONE
            (warning.parent as ViewGroup).addView(stage, 1)
            scene.attach(0, stage)
            stage.onTap = { swap() }
        }
        activity.findViewById<View>(R.id.fullscreen).setOnClickListener {
            activity.startActivity(Intent(activity, FullscreenActivity::class.java))
        }
    }

    fun update(r: Reading) {
        current.text = "${signed(r.milliAmps, 0)} mA"
        power.text = "${signed(r.watts, 1)} W"
        val predictor = Hub.predictor()
        val typical = predictor.typicalWatts(r.level)
        val session = Hub.tracker.current
        val reason = speedReasons(r, session, typical, Hub.stability.isUnstable(r.at)).first()
        val slow = r.charging && r.watts != null && (r.watts!! < 10 || typical != null && r.watts!! < typical * 0.6)
        val left = Hub.runtimes(r).firstOrNull()
        speed.text = when {
            slow -> "${text(speedLabel(r))}\n$reason"
            left != null -> "${text(speedLabel(r))}\nNog ongeveer ${duration(left.msLeft(r.level))}, tot ${moment(r.clock + left.msLeft(r.level))}"
            else -> text(speedLabel(r))
        }
        showTimeLeft(r, left)
        for (row in listOf(charger, why, timeTo80, timeToFull, in15, charged, maxInput, idle)) row.showRow(r.plugged)
        why.text = if (r.plugged) "Bekijken" else NONE
        charger.text = when {
            session == null -> NONE
            else -> Hub.chargerLabel(session) ?: "Onbekend"
        }

        level.text = if (r.level >= 0) "${r.level} %" else NONE
        status.setText(statusLabel(r.status))
        plug.setText(plugLabel(r.plug))
        showPredictions(r, predictor)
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
        runSelfTest(r)
        design.text = Hub.reader.designMah?.let { "$it mAh" } ?: "Tik om in te vullen"

        warning.showIf(warnings(r).joinToString("\n"))
        showDial(r, predictor, left)
        panel.show()
    }

    private fun showDial(r: Reading, predictor: Predictor, left: RuntimeEstimate?) {
        val watts = r.watts ?: 0.0
        val target = if (r.level < 80) 80 else 100
        val toTarget = if (r.charging && !r.full) predictor.timeTo(r.level, target, watts) else null
        val (time, caption) = when {
            r.full -> "vol" to ""
            toTarget != null -> duration(toTarget) to "tot $target %"
            left != null -> duration(left.msLeft(r.level)) to "resterend"
            else -> NONE to ""
        }
        val color = when {
            !r.plugged && r.level <= 15 -> R.color.hot
            !r.plugged -> R.color.second_line
            watts < 0 -> R.color.warm
            watts < 10 -> R.color.second_line
            else -> R.color.accent
        }
        // Piek van deze laadbeurt, of zonder lader het hoogste verbruik van het laatste uur.
        val peak = if (r.plugged) Hub.tracker.current?.maxWatts ?: watts
        else Hub.history.filter { !it.plugged }.maxOfOrNull { Math.abs(it.watts ?: 0.0) } ?: 0.0
        dial.show(r.level, watts, maxOf(peak, Math.abs(watts)), time, caption, color)
        if (scene != null) showStage(scene, r, maxOf(peak, Math.abs(watts)), time, caption)
    }

    private fun showStage(scene: SceneView, r: Reading, peak: Double, time: String, caption: String) {
        scene.cockpit = dial.gauge
        scene.peak = peak.toFloat()
        scene.scaleTop = DialView.scaleFor(peak).toFloat()
        val flow = "${signed(r.milliAmps, 0)} mA"
        val heat = r.temperature?.let { "${number(it, 1)} °C" } ?: NONE
        val heatColor = temperatureColor(r.temperature)
        stage?.show(
            if (dial.gauge) listOf(
                Figure(Corner.MIDDLE, "${signed(r.watts, 1)} W", "piek ${number(peak, if (peak < 10) 1 else 0)} W", R.color.accent),
                Figure(Corner.BOTTOM_LEFT, "${r.level} %", flow), Figure(Corner.BOTTOM_RIGHT, heat, "batterij", heatColor)
            ) else listOf(
                Figure(Corner.TOP_LEFT, "${r.level} %", "batterij"),
                Figure(Corner.TOP_RIGHT, "${signed(r.watts, 1)} W", flow, R.color.accent),
                Figure(Corner.BOTTOM_LEFT, heat, "temperatuur", heatColor),
                Figure(Corner.BOTTOM_RIGHT, time, caption.ifEmpty { "status" })
            )
        )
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

    private fun showPredictions(r: Reading, predictor: Predictor) {
        val watts = r.watts
        if (!r.charging || r.full || watts == null || r.level < 0) {
            timeTo80.text = NONE
            timeToFull.text = NONE
            in15.text = NONE
            return
        }
        fun inTime(ms: Long) = "${duration(ms)}, om ${moment(r.clock + ms)}"
        timeTo80.text = if (r.level >= 80) "Bereikt" else {
            predictor.timeTo(r.level, 80, watts)?.let { withConfidence(inTime(it), predictor.confidence) } ?: NONE
        }
        timeToFull.text = r.systemTimeToFullMs?.let { "${inTime(it)}\nvolgens Android" }
            ?: predictor.timeTo(r.level, 100, watts)?.let { withConfidence(inTime(it), predictor.confidence) }
            ?: NONE
        in15.text = predictor.levelAfter(r.level, 900_000, watts)
            ?.let { withConfidence("$it % (+${it - r.level})", predictor.confidence) } ?: NONE
    }

    private fun showTimeLeft(r: Reading, left: RuntimeEstimate?) {
        timeLeft.showRow(!r.plugged)
        checkpoint.showRow(!r.plugged && left != null)
        if (r.plugged) return
        if (left == null) {
            timeLeft.text = "Wordt berekend…"
            return
        }
        val ms = left.msLeft(r.level)
        timeLeft.text = withConfidence("${duration(ms)}, tot ${moment(r.clock + ms)}", left.confidence)
        val time = nextCheckpoint(r.clock)
        val expected = r.level - left.percentPerHour * (time - r.clock) / Session.HOUR_MS
        (checkpoint.parent as ViewGroup).findViewById<TextView>(R.id.label).text = "Level at ${clockTime(time)}"
        checkpoint.text = if (expected >= 1) "≈ ${number(expected, 0)} %" else "Leeg voor dat uur"
        checkpoint.setTextColor(activity.getColor(if (expected >= 15) R.color.text_primary else R.color.warm))
    }

    private fun explainTimeLeft() {
        val r = Hub.history.lastOrNull() ?: return
        val all = Hub.runtimes(r)
        if (all.isEmpty()) {
            return activity.info("Resterende tijd", "Laat de app nog even openstaan zonder lader, dan volgt een schatting.")
        }
        activity.info("Resterende tijd", all.joinToString("\n\n") {
            val ms = it.msLeft(r.level)
            "${it.label}\n${duration(ms)}, tot ${moment(r.clock + ms)} (${number(it.percentPerHour, 1)} % per uur)"
        } + "\n\nDe bovenste schatting staat op het scherm. Ze wordt beter naarmate je langer zonder lader bent, " +
            "en met automatisch loggen kent de app ook je gemiddelde dag.")
    }

    private fun explainSpeed() {
        val r = Hub.history.lastOrNull() ?: return
        val reasons = speedReasons(
            r, Hub.tracker.current, Hub.predictor().typicalWatts(r.level), Hub.stability.isUnstable(r.at)
        )
        activity.info("Waarom deze snelheid?", reasons.joinToString("\n\n"))
    }

    private fun pickCharger() {
        val session = Hub.tracker.current
            ?: return activity.info(null, "Sluit eerst een lader aan. Laders toevoegen doe je in het tabblad Testen.")
        activity.pickCharger {
            Hub.confirmCharger(session, it.id)
            activity.refresh()
        }
    }

    private fun startSelfTest() {
        if (selfTest == null) selfTest = ArrayList()
    }

    private fun runSelfTest(r: Reading) {
        val readings = selfTest ?: return
        readings.add(r)
        test.text = "Bezig, nog ${SELF_TEST_COUNT - readings.size} s"
        if (readings.size < SELF_TEST_COUNT) return
        selfTest = null
        test.text = "Starten"
        val result = selfTest(
            readings, normalizer.seenPositive, normalizer.seenNegative,
            normalizer.signMode != SignMode.AUTO || normalizer.invertedDetected != null, Hub.reader.designMah
        )
        activity.info("Zelftest", result.joinToString("\n\n") { (check, line) -> "${check.mark}  $line" })
    }

    private fun capacityText(r: Reading): String {
        val capacity = Hub.capacity() ?: return when {
            r.remainingMah == null -> text(R.string.not_supported)
            r.capacityMah == null -> "Vanaf 20 % geladen"
            else -> "Onbetrouwbare waarde van toestel"
        }
        val share = Hub.reader.designMah?.let { " (${number(capacity.value * 100 / it, 0)} %)" } ?: ""
        return withConfidence("≈ ${number(capacity.value, 0)} mAh$share", capacity.confidence)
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

    private fun row(label: Int, explanation: String, onTap: (() -> Unit)? = null) =
        rows.addRow(text(label), onTap = onTap ?: { activity.info(text(label), explanation) })
    private fun text(id: Int) = activity.getString(id)
    private fun <T : Enum<T>> next(value: T, all: Array<T>): T = all[(value.ordinal + 1) % all.size]

    companion object {
        private const val WARM = 40.0
        private const val HOT = 45.0
        private const val SELF_TEST_COUNT = 10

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
