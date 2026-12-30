package be.chargercheck.local

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import kotlin.math.abs

/** Tabblad Testen: laders en kabels meten en vergelijken, en het verbruik zonder lader. */
class TestPage(private val activity: MainActivity, root: ViewGroup) {

    private enum class Kind { CHARGER, CABLE_A, CABLE_B, DRAIN }

    private var run: MeasureRun? = null
    private var kind = Kind.CHARGER
    private var cableA: ChargerTest? = null // gezet: wachten op of meten van kabel B
    private var unpluggedSeen = false

    // Opgeslagen bij de start, zodat aanpassen tijdens de meting niets verandert.
    private var chargerName = ""
    private var cableName = ""
    private var secondCableName = ""
    private var ratedWatts: Double? = null

    private val statusCard = root.addCard()
    private val statusText = statusCard.addText(size = 17f, color = R.color.text_primary, side = 20, top = 8)
    private val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal)
    private val cancel = statusCard.addButton("Stoppen", side = 20) { stop("Meting gestopt.") }

    private val form = LinearLayout(activity).also {
        it.orientation = LinearLayout.VERTICAL
        root.addView(it)
    }
    private val chargerInput: EditText
    private val cableInput: EditText
    private val secondCableInput: EditText
    private val ratedInput: EditText
    private val drainResult: android.widget.TextView
    private val results: LinearLayout

    init {
        val margin = activity.dp(20)
        statusCard.addView(progress, 1, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).also { it.setMargins(margin, activity.dp(8), margin, 0) })
        statusCard.visibility = View.GONE

        form.addText("Lader en kabel", 18f, R.color.text_primary, side = 4, top = 16)
        form.addText(
            "Meet 30 seconden met gedimd scherm. Meet laders bij een vergelijkbaar batterijniveau, " +
                "liefst onder 60 %: daarboven laadt elk toestel trager.",
            side = 4, top = 4
        )
        chargerInput = form.addInput("Naam van de lader")
        ratedInput = form.addInput("Opgegeven vermogen in W (mag leeg)", InputType.TYPE_CLASS_NUMBER)
        cableInput = form.addInput("Kabel (mag leeg)")
        form.addButton("Lader meten") { startCharger(Kind.CHARGER) }
        secondCableInput = form.addInput("Tweede kabel, voor de kabeltest")
        form.addButton("Twee kabels vergelijken") { startCharger(Kind.CABLE_A) }

        form.addText("Vergelijking", 18f, R.color.text_primary, side = 4, top = 24)
        results = form.addCard()

        form.addText("Verbruik zonder lader", 18f, R.color.text_primary, side = 4, top = 24)
        form.addText("Meet 60 seconden bij je huidige helderheid en open apps.", side = 4, top = 4)
        form.addButton("Verbruik meten") { startDrain() }
        drainResult = form.addCard().addText(color = R.color.text_primary, side = 20, top = 8)
        drainResult.setPadding(margin, 0, margin, activity.dp(8))

        chargerInput.setText(Hub.prefs.getString("charger", ""))
        cableInput.setText(Hub.prefs.getString("cable", ""))
        secondCableInput.setText(Hub.prefs.getString("cable2", ""))
        ratedInput.setText(Hub.prefs.getString("rated", ""))
        showDrain()
        showResults()
    }

    private fun startCharger(newKind: Kind) {
        val r = Hub.history.lastOrNull()
        when {
            r == null || !r.plugged -> return message("Sluit eerst de lader aan.")
            r.full -> return message("De batterij is vol. Meet bij een lager batterijniveau.")
            r.watts == null -> return message("Dit toestel geeft geen laadstroom door.")
        }
        chargerName = chargerInput.text.toString().trim().ifEmpty { "Lader ${Hub.store.tests.size + 1}" }
        cableName = cableInput.text.toString().trim()
        secondCableName = secondCableInput.text.toString().trim().ifEmpty { "Kabel B" }
        if (newKind == Kind.CABLE_A && cableName.isEmpty()) cableName = "Kabel A"
        ratedWatts = ratedInput.text.toString().toDoubleOrNull()?.takeIf { it > 0 }
        Hub.prefs.edit()
            .putString("charger", chargerInput.text.toString())
            .putString("cable", cableInput.text.toString())
            .putString("cable2", secondCableInput.text.toString())
            .putString("rated", ratedInput.text.toString())
            .apply()
        cableA = null
        begin(newKind, MeasureRun(30_000, needPlugged = true))
    }

    private fun startDrain() {
        val r = Hub.history.lastOrNull()
        if (r == null || r.plugged) return message("Trek eerst de lader uit.")
        if (r.watts == null) return message("Dit toestel geeft geen stroom door.")
        begin(Kind.DRAIN, MeasureRun(60_000, needPlugged = false))
    }

    private fun begin(newKind: Kind, newRun: MeasureRun) {
        kind = newKind
        run = newRun
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        dim(newKind != Kind.DRAIN)
        hideKeyboard()
        progress.max = newRun.totalMs.toInt()
        progress.progress = 0
        progress.visibility = View.VISIBLE
        statusText.text = "Meting start…"
        showBusy(true)
    }

    fun update(r: Reading) {
        val active = run
        if (active == null) {
            if (cableA != null) waitForSecondCable(r)
            return
        }
        active.add(r)
        when (active.state) {
            MeasureRun.State.RUNNING -> {
                progress.progress = active.elapsedMs.toInt()
                val left = (active.totalMs - active.elapsedMs + 999) / 1000
                val name = when (kind) {
                    Kind.CHARGER -> chargerName
                    Kind.CABLE_A -> cableName
                    Kind.CABLE_B -> secondCableName
                    Kind.DRAIN -> "Verbruik"
                }
                statusText.text = "$name: ${signed(r.watts, 1)} W\nNog $left s"
            }
            MeasureRun.State.DONE -> finish(active.stats())
            MeasureRun.State.FAILED -> stop(
                if (kind == Kind.DRAIN) "Meting gestopt: er is een lader aangesloten."
                else "Meting gestopt: de lader is losgekoppeld."
            )
        }
    }

    private fun finish(stats: Stats) {
        run = null
        dim(false)
        when (kind) {
            Kind.DRAIN -> {
                saveDrain(stats)
                stop(null)
            }
            Kind.CHARGER -> {
                val test = save(cableName, stats)
                stop(null)
                showDetails(test)
            }
            Kind.CABLE_A -> {
                cableA = save(cableName, stats)
                unpluggedSeen = false
                progress.visibility = View.GONE
                statusText.text = "$cableName: ${number(stats.watts, 1)} W\n\n" +
                    "Trek de kabel uit en sluit $secondCableName aan op dezelfde lader. " +
                    "De tweede meting start vanzelf."
            }
            Kind.CABLE_B -> {
                val first = cableA!!
                val second = save(secondCableName, stats)
                stop(null)
                compareCables(first, second)
            }
        }
    }

    private fun waitForSecondCable(r: Reading) {
        if (!r.plugged) {
            unpluggedSeen = true
        } else if (unpluggedSeen && r.charging) {
            begin(Kind.CABLE_B, MeasureRun(30_000, needPlugged = true))
        }
    }

    private fun save(cable: String, stats: Stats): ChargerTest {
        val test = ChargerTest(System.currentTimeMillis(), chargerName, cable, ratedWatts, stats)
        Hub.store.addTest(test)
        showResults()
        return test
    }

    private fun compareCables(a: ChargerTest, b: ChargerTest) {
        val difference = (b.stats.watts - a.stats.watts) / maxOf(abs(a.stats.watts), 0.1) * 100
        val verdict = when {
            abs(difference) < 5 -> "Geen wezenlijk verschil (minder dan 5 %)."
            difference > 0 -> "${b.cable} laadt ${number(difference, 0)} % sneller."
            else -> "${b.cable} laadt ${number(-difference, 0)} % trager."
        }
        AlertDialog.Builder(activity)
            .setTitle("Kabeltest: ${a.charger}")
            .setMessage(
                "${a.cable}: ${number(a.stats.watts, 1)} W bij ${a.stats.level} %\n" +
                    "${b.cable}: ${number(b.stats.watts, 1)} W bij ${b.stats.level} %\n\n$verdict"
            )
            .setPositiveButton("Sluiten", null)
            .show()
    }

    private fun showResults() {
        results.removeAllViews()
        val tests = Hub.store.tests.sortedByDescending { it.stats.watts }
        if (tests.isEmpty()) {
            results.addText("Nog geen metingen.", side = 20, top = 8).setPadding(
                activity.dp(20), 0, activity.dp(20), activity.dp(8)
            )
            return
        }
        for (test in tests) {
            val label = if (test.cable.isEmpty()) test.charger else "${test.charger}\n${test.cable}"
            results.addRow(label, "${number(test.stats.watts, 1)} W\nbij ${test.stats.level} %") {
                showDetails(test)
            }
        }
    }

    private fun showDetails(test: ChargerTest) {
        val s = test.stats
        val lines = listOfNotNull(
            "Vermogen: ${number(s.watts, 1)} W (max ${number(s.maxWatts, 1)} W)",
            "Stroom: ${signed(s.milliAmps, 0)} mA",
            "Spanning: ${number(s.volts, 2)} V",
            "Schommeling: ${number(s.spreadPercent, 0)} %",
            "Korte onderbrekingen: ${s.dips}".takeIf { s.dips > 0 },
            "Batterij: ${s.level} %" + (s.temperature?.let { ", ${number(it, 1)} °C" } ?: ""),
            test.ratedWatts?.let {
                "\n${number(s.watts * 100 / it, 0)} % van de opgegeven ${number(it, 0)} W. " +
                    "Dit is wat de batterij in gaat: verlies in de omzetting en het eigen verbruik " +
                    "van het toestel zijn er al af."
            }
        )
        AlertDialog.Builder(activity)
            .setTitle(listOf(test.charger, test.cable).filter { it.isNotEmpty() }.joinToString(" · "))
            .setMessage("${dateTime(test.time)}\n\n${lines.joinToString("\n")}")
            .setPositiveButton("Sluiten", null)
            .setNegativeButton("Verwijderen") { _, _ ->
                Hub.store.removeTest(test)
                showResults()
            }
            .show()
    }

    private fun saveDrain(stats: Stats) {
        val drain = abs(stats.milliAmps)
        val remaining = Hub.history.lastOrNull()?.remainingMah
            ?: Hub.reader.designMah?.let { it * stats.level / 100.0 }
        val hours = if (remaining != null && drain > 1) remaining / drain else null
        val text = "${number(drain, 0)} mA · ${number(abs(stats.watts), 2)} W\n" +
            (hours?.let { "Nog ongeveer ${duration((it * Session.HOUR_MS).toLong())} bij dit verbruik\n" } ?: "") +
            "Gemeten op ${dateTime(System.currentTimeMillis())} bij ${stats.level} %"
        Hub.prefs.edit().putString("drain", text).apply()
        showDrain()
    }

    private fun showDrain() {
        drainResult.text = Hub.prefs.getString("drain", null) ?: "Nog geen meting."
    }

    /** Stopt een lopende meting; wordt ook aangeroepen als de app uit beeld gaat. */
    fun stop(reason: String?) {
        if (run == null && statusCard.visibility != View.VISIBLE) return
        run = null
        cableA = null
        dim(false)
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showBusy(false)
        reason?.let(::message)
    }

    private fun showBusy(busy: Boolean) {
        statusCard.visibility = if (busy) View.VISIBLE else View.GONE
        form.visibility = if (busy) View.GONE else View.VISIBLE
    }

    private fun dim(on: Boolean) {
        val attributes = activity.window.attributes
        attributes.screenBrightness =
            if (on) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        activity.window.attributes = attributes
    }

    private fun hideKeyboard() {
        val manager = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        manager.hideSoftInputFromWindow(form.windowToken, 0)
    }

    private fun message(text: String) {
        AlertDialog.Builder(activity).setMessage(text).setPositiveButton("OK", null).show()
    }

    private fun ViewGroup.addInput(hint: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText =
        EditText(context).also {
            it.hint = hint
            it.inputType = type
            it.textSize = 16f
            it.setSingleLine()
            addView(it)
        }
}
