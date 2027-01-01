package be.chargercheck.local

import android.app.AlertDialog
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import be.chargercheck.local.scene.Corner
import be.chargercheck.local.scene.Figure
import be.chargercheck.local.scene.newText
import kotlin.math.abs

/** Tabblad Testen: laders, poorten en kabels vergelijken, powerbanktest en experimenten. */
class TestPage(private val activity: MainActivity, root: ViewGroup) {

    private enum class Gate { AUTO, BUTTON, REPLUG }

    /** Eén meetfase. [gate] bepaalt hoe ze begint: vanzelf, met een knop, of na opnieuw aansluiten. */
    private class Phase(
        val label: String,
        val durationMs: Long,
        val plugged: Boolean,
        val dim: Boolean = true,
        val gate: Gate = Gate.AUTO,
        val prompt: String = "",
        val onStart: () -> Unit = {},
        val onEnd: () -> Unit = {},
        val waitSteady: Boolean = false,
        val screenOff: Boolean = false
    )

    private class Job(val phases: List<Phase>, val onDone: (List<Stats>) -> Unit) {
        val stats = ArrayList<Stats>()
        var run: MeasureRun? = null
        var unpluggedSeen = false
        val phase get() = phases[stats.size]
    }

    /** Meldt dat een meting begint of eindigt: de 3D-beelden vallen dan stil. */
    var onBusy: (Boolean) -> Unit = {}

    private val store get() = Hub.store
    private var job: Job? = null
    private var plugTest: PlugTest? = null

    @Volatile
    private var stressing = false

    private var charger: Charger? = store.charger(Hub.prefs.getString("testCharger", null))
    private var port = Hub.prefs.getString("testPort", "") ?: ""
    private var cable = Hub.prefs.getString("cable", "") ?: ""
    private var screenOff = Hub.prefs.getBoolean("testScreenOff", true)
    private var triple = Hub.prefs.getBoolean("triple", false)

    // ---- Schermdelen ----

    private val statusCard = root.addCard()
    private val statusText = statusCard.addNote("", R.color.text_primary).also { it.textSize = 17f }
    private val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal)
    private val next: Button
    private val form = LinearLayout(activity)
    private val setup: LinearLayout
    private val portsButton: Button
    private val results: LinearLayout
    private val powerbank: LinearLayout
    private val powerbankText: TextView
    private val experiments: LinearLayout

    init {
        val margin = activity.dp(20)
        statusCard.addView(progress, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).also { it.setMargins(margin, activity.dp(4), margin, 0) })
        next = statusCard.addButton("Meting starten", side = 20) { job?.let(::beginPhase) }
        statusCard.addButton("Stoppen", side = 20) { stop("Meting gestopt.") }
        statusCard.visibility = View.GONE

        form.orientation = LinearLayout.VERTICAL
        root.addView(form)

        form.addText("Lader en kabel meten", 18f, R.color.text_primary, side = 4, top = 8)
        form.addText(
            "Wacht tot het vermogen stabiel is en meet dan 30 seconden. Met het scherm uit is de meting het nauwkeurigst: " +
                "veel toestellen laden trager zolang het scherm aan is. Meet liefst onder 60 %.",
            side = 4, top = 4
        )
        setup = form.addCard()
        form.addButton("Lader meten") { measureCharger() }
        form.addButton("Twee kabels vergelijken") { compareCables() }
        portsButton = form.addButton("Alle poorten vergelijken") { comparePorts() }

        form.addHeading("Vergelijking")
        results = form.addCard()

        form.addHeading("Powerbanktest")
        powerbank = form.addCard()
        powerbankText = newText(activity)

        form.addHeading("Experimenten")
        form.addCard().apply {
            addRow("Verbruik zonder lader", "60 s") { drain() }
            addRow("Hoesje: warmte met en zonder", "2 × 10 min") { caseTest() }
            addRow("Wifi of mobiele data", "2 × 60 s") { networkTest() }
            addRow("Zaklamp", "2 × 45 s") { torchTest() }
            addRow("Processor onder belasting", "2 × 45 s") { stressTest() }
            addRow("Afkoelen na het laden", "15 min") { coolTest() }
            addRow("Stekker en kabel bewegen", "vrij") { startPlugTest() }
        }
        experiments = form.addCard()

        // Versie 1.1 bewaarde alleen de laatste verbruiksmeting.
        Hub.prefs.getString("drain", null)?.let {
            store.addExperiment("Verbruik zonder lader", it)
            Hub.prefs.edit().remove("drain").apply()
        }
        showSetup()
        showResults()
        showPowerbank()
        showExperiments()
    }

    // ---- Opstelling ----

    private fun showSetup() {
        setup.removeAllViews()
        setup.addRow("Lader", charger?.name ?: "Kiezen") {
            activity.pickCharger {
                charger = it
                port = ""
                saveSetup()
            }
        }
        charger?.let { c ->
            if (c.ports.isNotEmpty()) {
                setup.addRow("Poort", port.ifEmpty { "Kiezen" }) {
                    activity.choose("Welke poort?", c.ports) {
                        port = c.ports[it]
                        saveSetup()
                    }
                }
            }
            setup.addRow("Lader bewerken", c.category.label) { manage(c) }
        }
        setup.addRow("Kabel", cable.ifEmpty { "Niet ingevuld" }) {
            pickCable("Welke kabel?") {
                cable = it
                saveSetup()
            }
        }
        setup.addRow("Scherm tijdens meten", if (screenOff) "Uit" else "Gedimd") {
            screenOff = !screenOff
            saveSetup()
        }
        setup.addRow("Drie keer meten", if (triple) "Aan" else "Uit") {
            triple = !triple
            saveSetup()
        }
        portsButton.visibility = if ((charger?.ports?.size ?: 0) >= 2) View.VISIBLE else View.GONE
    }

    private fun saveSetup() {
        Hub.prefs.edit().putString("testCharger", charger?.id).putString("testPort", port)
            .putString("cable", cable).putBoolean("triple", triple)
            .putBoolean("testScreenOff", screenOff).apply()
        showSetup()
    }

    private fun manage(c: Charger) = activity.choose(c.name, listOf("Bewerken", "Verwijderen")) { i ->
        if (i == 0) {
            activity.editCharger(c) {
                if (port !in it.ports) port = ""
                saveSetup()
                showResults()
                showPowerbank()
            }
        } else {
            AlertDialog.Builder(activity)
                .setMessage("${c.name} en alle metingen ermee verwijderen?")
                .setPositiveButton("Verwijderen") { _, _ ->
                    store.removeCharger(c)
                    charger = null
                    port = ""
                    if (Powerbank.chargerId == c.id) Powerbank.stop()
                    saveSetup()
                    showResults()
                    showPowerbank()
                }
                .setNegativeButton("Annuleren", null)
                .show()
        }
    }

    private fun pickCable(title: String, onPick: (String) -> Unit) {
        val known = store.tests.map { it.cable }.filter { it.isNotEmpty() }.distinct().sorted()
        if (known.isEmpty()) return activity.askText(title, "", onDone = onPick)
        activity.choose(title, known + "Andere kabel" + "Niet invullen") { i ->
            when (i) {
                known.size -> activity.askText(title, "", onDone = onPick)
                known.size + 1 -> onPick("")
                else -> onPick(known[i])
            }
        }
    }

    // ---- Laders, kabels en poorten ----

    private fun readyToCharge(): Boolean {
        val r = Hub.history.lastOrNull()
        val problem = when {
            charger == null -> "Kies eerst een lader."
            r == null || !r.plugged -> "Sluit eerst de lader aan."
            r.full -> "De batterij is vol. Meet bij een lager batterijniveau."
            r.watts == null -> "Dit toestel geeft geen laadstroom door."
            else -> null
        }
        problem?.let { activity.info(null, it) }
        return problem == null
    }

    private fun repeats(label: String, gate: Gate = Gate.AUTO, prompt: String = ""): List<Phase> {
        val count = if (triple) 3 else 1
        return (1..count).map {
            Phase(
                if (count > 1) "$label, meting $it van $count" else label, 30_000, plugged = true,
                gate = if (it == 1) gate else Gate.AUTO, prompt = prompt,
                waitSteady = true, screenOff = screenOff
            )
        }
    }

    private fun measureCharger() {
        if (!readyToCharge()) return
        val c = charger!!
        start(repeats(c.name)) { stats ->
            // Wie een lader meet, zegt meteen welke lader eraan hangt: daar leert de herkenning van.
            val test = save(c, port, cable, stats)
            Hub.tracker.current?.let { Hub.confirmCharger(it, c.id) }
            showTest(test)
        }
    }

    private fun compareCables() {
        if (!readyToCharge()) return
        val c = charger!!
        val firstCable = cable.ifEmpty { "Kabel A" }
        pickCable("Tweede kabel") { picked ->
            val secondCable = picked.ifEmpty { "Kabel B" }
            val phases = repeats(firstCable) + repeats(
                secondCable, Gate.REPLUG,
                "Trek de kabel uit en sluit $secondCable aan op dezelfde lader. De meting start vanzelf."
            )
            start(phases) { stats ->
                val half = stats.size / 2
                val a = save(c, port, firstCable, stats.take(half))
                val b = save(c, port, secondCable, stats.drop(half))
                showComparison("Kabeltest: ${c.name}", listOf(firstCable to a, secondCable to b))
            }
        }
    }

    private fun comparePorts() {
        if (!readyToCharge()) return
        val c = charger!!
        val phases = c.ports.flatMapIndexed { i, name ->
            repeats("Poort $name", if (i == 0) Gate.BUTTON else Gate.REPLUG,
                if (i == 0) "Steek de kabel in poort $name van ${c.name} en tik op de knop."
                else "Verplaats dezelfde kabel naar poort $name. De meting start vanzelf.")
        }
        start(phases) { stats ->
            val per = stats.size / c.ports.size
            val tests = c.ports.mapIndexed { i, name -> name to save(c, name, cable, stats.drop(i * per).take(per)) }
            showComparison("Poorten van ${c.name}", tests)
        }
    }

    private fun save(c: Charger, port: String, cable: String, stats: List<Stats>): ChargerTest {
        val r = Hub.history.last()
        val test = ChargerTest(
            System.currentTimeMillis(), c.id, port, cable, averageStats(stats), stats.size,
            r.plug, r.maxInputAmps, r.maxInputVolts, screenOff,
            r.sound != null && r.sound != Sound.SILENT
        )
        store.addTest(test)
        showResults()
        return test
    }

    private fun showComparison(title: String, tests: List<Pair<String, ChargerTest>>) {
        val best = tests.maxByOrNull { it.second.stats.watts }!!
        val worst = tests.minByOrNull { it.second.stats.watts }!!
        val difference = (best.second.stats.watts - worst.second.stats.watts) /
            maxOf(abs(best.second.stats.watts), 0.1) * 100
        val levels = tests.map { it.second.stats.level }
        val verdict = if (difference < 5) "Geen wezenlijk verschil (minder dan 5 %)."
        else "${best.first} is het snelst. ${worst.first} levert ${number(difference, 0)} % minder."
        activity.info(title, tests.joinToString("\n") { (name, t) ->
            "$name: ${number(t.stats.watts, 1)} W bij ${t.stats.level} %"
        } + "\n\n$verdict" + (levelWarning(levels)?.let { "\n\n$it" } ?: ""))
    }

    private fun levelWarning(levels: List<Int>): String? {
        val low = levels.minOrNull() ?: return null
        val high = levels.maxOrNull()!!
        return if (high - low > 15 || (high >= 75 && low < 65)) {
            "Let op: gemeten tussen $low en $high %. Een vollere batterij laadt trager, dus dit vergelijkt niet eerlijk."
        } else {
            null
        }
    }

    private fun describe(t: ChargerTest) =
        listOf(t.port.takeIf { it.isNotEmpty() }?.let { "poort $it" } ?: "", t.cable)
            .filter { it.isNotEmpty() }.joinToString(" · ")

    private fun showResults() {
        results.removeAllViews()
        val tests = store.tests.sortedByDescending { it.stats.watts }
        if (tests.isEmpty()) {
            results.addNote("Nog geen metingen.")
            return
        }
        val fair = tests.filter { it.stats.level < 70 }
        fair.firstOrNull()?.takeIf { fair.size >= 2 }?.let {
            val details = describe(it).let { d -> if (d.isEmpty()) "" else " ($d)" }
            results.addNote(
                "Beste combinatie: ${store.chargerName(it.chargerId)}$details, ${number(it.stats.watts, 1)} W.",
                R.color.accent
            )
        }
        levelWarning(tests.map { it.stats.level })?.let { results.addNote(it, R.color.warm) }
        val most = maxOf(tests.first().stats.watts, 0.1)
        for (category in Category.values()) {
            val group = tests.filter { (store.charger(it.chargerId)?.category ?: Category.WALL) == category }
            if (group.isEmpty()) continue
            results.addNote(category.label).textSize = 13f
            for (t in group) {
                val details = describe(t)
                results.addRow(
                    store.chargerName(t.chargerId) + if (details.isEmpty()) "" else "\n$details",
                    "${number(t.stats.watts, 1)} W\nbij ${t.stats.level} %, scherm ${if (t.screenOff) "uit" else "aan"}"
                ) { showTest(t) }
                val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal)
                bar.max = 1000
                bar.progress = (t.stats.watts / most * 1000).toInt().coerceIn(0, 1000)
                results.addView(bar, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(8)
                ).also { it.setMargins(activity.dp(20), 0, activity.dp(20), activity.dp(8)) })
            }
        }
    }

    private fun showTest(t: ChargerTest) {
        val s = t.stats
        val rated = store.charger(t.chargerId)?.watts
        val lines = listOfNotNull(
            "Vermogen: ${number(s.watts, 1)} W (max ${number(s.maxWatts, 1)} W)",
            "Stroom: ${signed(s.milliAmps, 0)} mA",
            "Spanning: ${number(s.volts, 2)} V",
            if (t.runs > 1) "Verschil tussen ${t.runs} metingen: ${number(s.spreadPercent, 0)} %"
            else "Schommeling: ${number(s.spreadPercent, 0)} %",
            "Korte onderbrekingen: ${s.dips}".takeIf { s.dips > 0 },
            "Scherm: ${if (t.screenOff) "uit" else "aan, gedimd"}",
            "Er speelde geluid tijdens het meten".takeIf { t.sound },
            "Batterij: ${s.level} %" + (s.temperature?.let { ", ${number(it, 1)} °C" } ?: ""),
            rated?.let {
                "\n${number(s.watts * 100 / it, 0)} % van de opgegeven ${number(it, 0)} W. Dit is wat de batterij " +
                    "in gaat: omzettingsverlies en eigen verbruik van het toestel zijn er al af."
            }
        )
        AlertDialog.Builder(activity)
            .setTitle(store.chargerName(t.chargerId))
            .setMessage(
                "${dateTime(t.time)}${describe(t).let { if (it.isEmpty()) "" else "\n$it" }}\n\n${lines.joinToString("\n")}"
            )
            .setPositiveButton("Sluiten", null)
            .setNegativeButton("Verwijderen") { _, _ ->
                store.removeTest(t)
                showResults()
            }
            .setNeutralButton("Wijzigen") { _, _ -> editTest(t) }
            .show()
    }

    /** Een meting achteraf verbeteren: naam van de lader, een andere lader of een andere kabel. */
    private fun editTest(t: ChargerTest) {
        val current = store.charger(t.chargerId)
        val name = store.chargerName(t.chargerId)
        val options = listOf("Naam en gegevens van $name", "Andere lader kiezen", "Kabel wijzigen")
        activity.choose("Meting wijzigen", options) { i ->
            when (i) {
                0 -> if (current != null) activity.editCharger(current) { chargersChanged() }
                1 -> activity.pickCharger {
                    if (it.id != t.chargerId) t.port = ""
                    t.chargerId = it.id
                    store.saveTests()
                    chargersChanged()
                }
                else -> pickCable("Welke kabel?") {
                    t.cable = it
                    store.saveTests()
                    showResults()
                }
            }
        }
    }

    /** Laders kunnen ook vanuit Live of het Logboek gewijzigd zijn. */
    fun chargersChanged() {
        if (port !in (charger?.ports ?: emptyList())) port = ""
        showSetup()
        showResults()
        showPowerbank()
    }

    // ---- Powerbank ----

    private fun showPowerbank() {
        powerbank.removeAllViews()
        val active = store.charger(Powerbank.chargerId)
        if (active == null) {
            powerbank.addNote(
                "Telt hoeveel een powerbank echt in je batterij krijgt, ook over meerdere laadbeurten. Laad hem eerst " +
                    "volledig op. Zet in het Logboek automatisch loggen aan, dan mag de app dicht."
            )
            powerbank.addButton("Powerbanktest starten", side = 20) {
                val banks = store.chargers.filter { it.category == Category.POWERBANK }
                if (banks.isEmpty()) {
                    activity.info(null, "Voeg bij Lader eerst je powerbank toe, met als soort Powerbank.")
                } else {
                    activity.choose("Welke powerbank?", banks.map { it.name }) {
                        Powerbank.start(banks[it].id)
                        showPowerbank()
                    }
                }
            }
            return
        }
        (powerbankText.parent as? ViewGroup)?.removeView(powerbankText)
        powerbankText.textSize = 15f
        powerbankText.setTextColor(activity.getColor(R.color.text_primary))
        powerbankText.setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(8))
        powerbank.addView(powerbankText)
        updatePowerbank()
        powerbank.addButton(if (Powerbank.running) "Pauzeren (andere lader)" else "Hervatten", side = 20) {
            Powerbank.pause(Powerbank.running)
            showPowerbank()
        }
        powerbank.addButton("Powerbank is leeg: afronden", side = 20) {
            store.addExperiment("Powerbanktest: ${active.name}", powerbankResult(active))
            Powerbank.stop()
            showPowerbank()
            showExperiments()
        }
    }

    private fun updatePowerbank() {
        val active = store.charger(Powerbank.chargerId) ?: return
        powerbankText.text = "${active.name}${if (Powerbank.running) "" else " (gepauzeerd)"}\n${powerbankResult(active)}"
    }

    private fun powerbankResult(c: Charger): String {
        val base = "${number(Powerbank.mah, 0)} mAh, ${number(Powerbank.wh, 1)} Wh in je batterij"
        // De capaciteit op een powerbank geldt voor de cellen, bij 3,7 V.
        val rated = c.powerbankMah?.let { it * 3.7 / 1000 } ?: return base
        return "$base\n${number(Powerbank.wh * 100 / rated, 0)} % van de opgegeven ${number(rated, 0)} Wh. " +
            "Door omzettingsverlies is 60 tot 75 % normaal."
    }

    // ---- Experimenten ----

    private fun explain(title: String, text: String, begin: () -> Unit) {
        AlertDialog.Builder(activity).setTitle(title).setMessage(text)
            .setPositiveButton("Starten") { _, _ -> begin() }
            .setNegativeButton("Annuleren", null)
            .show()
    }

    private fun needs(plugged: Boolean): Boolean {
        val r = Hub.history.lastOrNull()
        val problem = when {
            r?.watts == null -> "Dit toestel geeft geen stroom door."
            plugged && !r.plugged -> "Sluit eerst de lader aan."
            !plugged && r.plugged -> "Trek eerst de lader uit."
            else -> null
        }
        problem?.let { activity.info(null, it) }
        return problem == null
    }

    private fun finishExperiment(title: String, text: String) {
        store.addExperiment(title, text)
        showExperiments()
        activity.info(title, text)
    }

    private fun drain() = explain("Verbruik zonder lader", "Meet bij je huidige helderheid en open apps.") {
        if (needs(plugged = false)) {
            start(listOf(Phase("Verbruik", 60_000, plugged = false, dim = false))) { (s) ->
                val used = abs(s.milliAmps)
                val remaining = Hub.history.lastOrNull()?.remainingMah
                    ?: Hub.reader.designMah?.let { it * s.level / 100.0 }
                val hours = if (remaining != null && used > 1) remaining / used else null
                finishExperiment("Verbruik zonder lader", "${number(used, 0)} mA, ${number(abs(s.watts), 2)} W" +
                    (hours?.let { "\nNog ongeveer ${duration((it * Session.HOUR_MS).toLong())} bij dit verbruik" } ?: ""))
            }
        }
    }

    private fun caseTest() = explain(
        "Hoesjestest",
        "Meet 10 minuten laden met hoesje en 10 minuten zonder. Laat het toestel ertussen afkoelen tot de " +
            "begintemperatuur, anders is de vergelijking niet eerlijk. Begin onder 60 %."
    ) {
        if (needs(plugged = true)) {
            start(listOf(
                Phase("Met hoesje", 600_000, plugged = true),
                Phase("Zonder hoesje", 600_000, plugged = true, gate = Gate.BUTTON,
                    prompt = "Haal het hoesje eraf en laat het toestel afkoelen. Sluit de lader weer aan en start.")
            )) { (a, b) ->
                fun rise(s: Stats) = (s.temperature ?: 0.0) - (s.startTemperature ?: 0.0)
                val gap = abs((a.startTemperature ?: 0.0) - (b.startTemperature ?: 0.0))
                finishExperiment("Hoesjestest",
                    "Met hoesje: ${signed(rise(a), 1)} °C, ${number(a.watts, 1)} W\n" +
                        "Zonder hoesje: ${signed(rise(b), 1)} °C, ${number(b.watts, 1)} W" +
                        if (gap > 2) "\nLet op: de begintemperatuur verschilde ${number(gap, 1)} °C." else "")
            }
        }
    }

    private fun networkTest() = explain(
        "Wifi of mobiele data",
        "Meet eerst met wifi, dan met mobiele data. Voor een echt verschil speel je beide keren dezelfde video in " +
            "gesplitst scherm; in rust is het verschil klein."
    ) {
        if (needs(plugged = false)) {
            start(listOf(
                Phase("Met wifi", 60_000, plugged = false, dim = false, gate = Gate.BUTTON,
                    prompt = "Zet wifi aan en start de meting."),
                Phase("Met mobiele data", 60_000, plugged = false, dim = false, gate = Gate.BUTTON,
                    prompt = "Zet wifi uit en mobiele data aan. Wacht even op de verbinding en start.")
            )) { (a, b) -> compareUse("Wifi of mobiele data", "Wifi" to a, "Mobiele data" to b) }
        }
    }

    private fun torchTest() = explain("Zaklamp", "Meet 45 seconden zonder en 45 seconden met de zaklamp.") {
        val manager = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val camera = try {
            manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: Exception) {
            null
        }
        fun torch(on: Boolean) {
            try {
                manager.setTorchMode(camera!!, on)
            } catch (e: Exception) {
                // Camera in gebruik door een andere app: de meting toont dan gewoon geen verschil.
            }
        }
        if (camera == null) {
            activity.info(null, "Dit toestel heeft geen zaklamp.")
        } else if (needs(plugged = false)) {
            start(listOf(
                Phase("Zonder zaklamp", 45_000, plugged = false),
                Phase("Met zaklamp", 45_000, plugged = false, onStart = { torch(true) }, onEnd = { torch(false) })
            )) { (a, b) -> compareUse("Zaklamp", "Uit" to a, "Aan" to b) }
        }
    }

    private fun stressTest() = explain(
        "Processor onder belasting",
        "Meet 45 seconden in rust en 45 seconden met alle kernen op vol vermogen. Het toestel wordt warm; bij 45 °C " +
            "stopt de test vanzelf."
    ) {
        if (needs(plugged = false)) {
            start(listOf(
                Phase("In rust", 45_000, plugged = false),
                Phase("Onder belasting", 45_000, plugged = false, onStart = ::startStress, onEnd = { stressing = false })
            )) { (a, b) ->
                compareUse("Processor onder belasting", "Rust" to a, "Belast" to b,
                    "Temperatuur: ${signed((b.temperature ?: 0.0) - (a.startTemperature ?: 0.0), 1)} °C")
            }
        }
    }

    private fun startStress() {
        stressing = true
        repeat(Runtime.getRuntime().availableProcessors()) {
            Thread {
                var x = 1.0
                while (stressing) x = Math.sqrt(x * 1.0001 + 1)
            }.apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY // het scherm moet blijven reageren
            }.start()
        }
    }

    private fun compareUse(title: String, a: Pair<String, Stats>, b: Pair<String, Stats>, extra: String? = null) {
        val first = abs(a.second.watts)
        val second = abs(b.second.watts)
        finishExperiment(title, listOfNotNull(
            "${a.first}: ${number(first, 2)} W, ${number(abs(a.second.milliAmps), 0)} mA",
            "${b.first}: ${number(second, 2)} W, ${number(abs(b.second.milliAmps), 0)} mA",
            "Verschil: ${signed(second - first, 2)} W", extra
        ).joinToString("\n"))
    }

    private fun coolTest() = explain(
        "Afkoelen na het laden",
        "Volgt 15 minuten hoe snel de batterij afkoelt. Start vlak na het loskoppelen, met het toestel op een koele plek."
    ) {
        if (needs(plugged = false)) {
            start(listOf(Phase("Afkoelen", 900_000, plugged = false))) { (s) ->
                val points = s.minuteTemperatures
                val steps = listOf(0, 5, 10).mapNotNull { m -> points.getOrNull(m)?.let { "na $m min: ${number(it, 1)} °C" } }
                finishExperiment("Afkoelen na het laden",
                    (steps + "na 15 min: ${s.temperature?.let { number(it, 1) } ?: NONE} °C").joinToString("\n"))
            }
        }
    }

    private fun showExperiments() {
        experiments.removeAllViews()
        experiments.visibility = if (store.experiments.isEmpty()) View.GONE else View.VISIBLE
        for (e in store.experiments.take(10)) {
            experiments.addRow(e.title, "${e.text.lineSequence().first()}\n${dateTime(e.time)}") {
                AlertDialog.Builder(activity).setTitle(e.title).setMessage("${dateTime(e.time)}\n\n${e.text}")
                    .setPositiveButton("Sluiten", null)
                    .setNegativeButton("Verwijderen") { _, _ ->
                        store.removeExperiment(e)
                        showExperiments()
                    }
                    .show()
            }
        }
    }

    // ---- Stekkertest ----

    /** Leest vier keer per seconde en piept bij elke onderbreking. */
    private inner class PlugTest : Runnable {
        private val startCount = Hub.disconnects
        private val detector = StabilityDetector()
        private var heard = startCount
        private var dips = 0
        private val tone = try {
            ToneGenerator(AudioManager.STREAM_MUSIC, 80)
        } catch (e: RuntimeException) {
            null
        }

        override fun run() {
            if (plugTest !== this) return
            val r = Hub.reader.read()
            if (r != null) {
                detector.add(r)
                if (Hub.disconnects > heard || detector.totalDips > dips) {
                    heard = Hub.disconnects
                    dips = detector.totalDips
                    tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
                }
                statusText.text = "Beweeg voorzichtig de stekker en de kabel, stuk voor stuk.\n\n" +
                    "${signed(r.watts, 1)} W${if (r.plugged) "" else " (losgekoppeld)"}\n" +
                    "Losgekoppeld: ${heard - startCount} keer\nKorte dips: $dips"
            }
            statusText.postDelayed(this, 250)
        }

        fun close() {
            tone?.release()
            val losses = heard - startCount
            finishExperiment("Stekkertest", "Losgekoppeld: $losses keer, korte dips: $dips\n" +
                if (losses + dips == 0) "De verbinding bleef stabiel."
                else "Er is een zwakke plek. Probeer een andere kabel; blijft het, reinig dan de laadpoort.")
        }
    }

    private fun startPlugTest() = explain(
        "Stekkertest", "De app piept bij elke onderbreking terwijl jij de kabel beweegt. Tik op Stoppen als je klaar bent."
    ) {
        if (needs(plugged = true)) {
            showBusy(true)
            progress.visibility = View.GONE
            next.visibility = View.GONE
            val test = PlugTest()
            plugTest = test
            test.run()
        }
    }

    // ---- Verloop van een meting ----

    private fun start(phases: List<Phase>, onDone: (List<Stats>) -> Unit) {
        val newJob = Job(phases, onDone)
        job = newJob
        if (runsInBackground) {
            Hub.measuring = true
            LogService.apply(activity)
        } else {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        showBusy(true)
        prepare(newJob)
    }

    val runsInBackground: Boolean get() = job?.phases?.any { it.screenOff } == true

    private fun soundPlaying() = Hub.reader.soundWatch.now() != Sound.SILENT

    /** Het scherm staat uit, dus kijken kan niet. Speelt er muziek, dan alleen trillen. */
    private fun signal() {
        if (soundPlaying()) return vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 250, 500, 250, 500), -1))
        val tone = try {
            ToneGenerator(AudioManager.STREAM_MUSIC, 90)
        } catch (e: RuntimeException) {
            null
        }
        tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
        statusText.postDelayed({ tone?.release() }, 1_000)
        vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    @Suppress("DEPRECATION")
    private fun vibrate(effect: VibrationEffect) =
        (activity.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).vibrate(effect)

    /** Begint de volgende fase, of wacht op de knop of op een andere kabel. */
    private fun prepare(j: Job) {
        val phase = j.phase
        j.unpluggedSeen = false
        if (phase.gate == Gate.AUTO) return beginPhase(j)
        dim(false)
        progress.visibility = View.GONE
        next.visibility = if (phase.gate == Gate.BUTTON) View.VISIBLE else View.GONE
        showPrompt(j, Hub.history.lastOrNull())
    }

    private fun showPrompt(j: Job, r: Reading?) {
        val previous = j.stats.lastOrNull()?.let { "${j.phases[j.stats.size - 1].label}: ${number(abs(it.watts), 1)} W\n\n" } ?: ""
        val temperature = r?.temperature?.let { "\n\nBatterij nu: ${number(it, 1)} °C" } ?: ""
        val begin = j.stats.firstOrNull()?.startTemperature?.let { " (begin: ${number(it, 1)} °C)" } ?: ""
        statusText.text = previous + j.phase.prompt + if (j.phase.gate == Gate.BUTTON) temperature + begin else ""
    }

    private fun beginPhase(j: Job) {
        val phase = j.phase
        val r = Hub.history.lastOrNull()
        if (r != null && r.plugged != phase.plugged) {
            activity.info(null, if (phase.plugged) "Sluit eerst de lader aan." else "Trek eerst de lader uit.")
            return
        }
        val run = MeasureRun(phase.durationMs, phase.plugged, phase.waitSteady, phase.screenOff)
        j.run = run
        phase.onStart()
        dim(phase.dim)
        progress.max = run.totalMs.toInt()
        progress.progress = 0
        progress.visibility = View.VISIBLE
        next.visibility = View.GONE
        statusText.text = "${phase.label}: meting start…"
    }

    /** Cijfers boven de testbank. */
    fun figures(r: Reading): List<Figure> = listOfNotNull(
        Figure(Corner.TOP_LEFT, charger?.name ?: "Geen lader gekozen", port.ifEmpty { "lader" }),
        Figure(Corner.TOP_RIGHT, "${signed(r.watts, 1)} W", if (r.plugged) "in de batterij" else "verbruik", R.color.accent),
        cable.takeIf { it.isNotEmpty() }?.let { Figure(Corner.BOTTOM_LEFT, it, "kabel") }
    )

    fun update(r: Reading) {
        if (Powerbank.running) updatePowerbank()
        val j = job ?: return
        val run = j.run
        if (run == null) {
            if (j.phase.gate == Gate.BUTTON) return showPrompt(j, r)
            if (!r.plugged) j.unpluggedSeen = true else if (j.unpluggedSeen && r.charging) beginPhase(j)
            return
        }
        if (stressing && (r.temperature ?: 0.0) >= 45) return stop("Gestopt: de batterij is 45 °C.")
        run.add(r)
        when (run.state) {
            MeasureRun.State.RUNNING -> {
                progress.isIndeterminate = run.stage == MeasureRun.Stage.SETTLING && j.phase.waitSteady
                progress.progress = run.elapsedMs.toInt()
                if (run.stage == MeasureRun.Stage.SCREEN) {
                    statusText.text = "${j.phase.label}\n${signed(r.watts, 1)} W met het scherm aan\n\n" +
                        "Zet nu het scherm uit met de aan/uit-knop. Je " +
                        (if (soundPlaying()) "voelt drie trillingen" else "hoort een signaal en voelt een trilling") + " als de " +
                        "meting klaar is, meestal na 1 à 2 minuten."
                    return
                }
                if (run.stage == MeasureRun.Stage.SETTLING && j.phase.waitSteady) {
                    statusText.text = "${j.phase.label}\n${signed(r.watts, 1)} W\nWachten tot het vermogen stabiel is…"
                    return
                }
                val left = (run.totalMs - run.elapsedMs + 999) / 1000
                val time = if (left >= 90) "${left / 60} min ${left % 60} s" else "$left s"
                val temperature = r.temperature?.let { ", ${number(it, 1)} °C" } ?: ""
                statusText.text = "${j.phase.label}\n${signed(r.watts, 1)} W$temperature\nNog $time"
            }
            MeasureRun.State.DONE -> {
                j.phase.onEnd()
                j.run = null
                j.stats.add(run.stats())
                val screenWasOff = runsInBackground
                if (j.stats.size < j.phases.size) {
                    if (screenWasOff && j.phase.gate != Gate.AUTO) signal()
                    return prepare(j)
                }
                if (screenWasOff) signal()
                job = null
                finishBusy()
                j.onDone(j.stats)
            }
            MeasureRun.State.FAILED -> stop(
                if (r.watts == null) "Meting gestopt: het toestel gaf geen stroom door."
                else if (j.phase.plugged) "Meting gestopt: de lader is losgekoppeld."
                else "Meting gestopt: er is een lader aangesloten."
            )
        }
    }

    /** Stopt een lopende meting; wordt ook aangeroepen als de app uit beeld gaat. */
    fun stop(reason: String?) {
        plugTest?.let {
            plugTest = null
            finishBusy()
            it.close()
            return
        }
        val j = job ?: return
        if (runsInBackground && isScreenOff()) signal()
        if (j.run != null) j.phase.onEnd()
        job = null
        finishBusy()
        if (reason != null) activity.info(null, reason)
    }

    private fun isScreenOff() = Hub.history.lastOrNull()?.screenOn == false

    private fun finishBusy() {
        if (Hub.measuring) LogService.measuringDone(activity)
        progress.isIndeterminate = false
        dim(false)
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showBusy(false)
    }

    private fun showBusy(busy: Boolean) {
        onBusy(busy)
        statusCard.visibility = if (busy) View.VISIBLE else View.GONE
        form.visibility = if (busy) View.GONE else View.VISIBLE
    }

    private fun dim(on: Boolean) {
        val attributes = activity.window.attributes
        attributes.screenBrightness =
            if (on) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        activity.window.attributes = attributes
    }
}
