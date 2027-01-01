package be.chargercheck.local

import android.app.Activity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Eén grafiekkaart met vier soorten: stroom, warmte, prognose en vergelijken. Live en het volledige scherm
 * gebruiken dezelfde keuzes. Met [compact] blijven de keuzeknoppen weg en vult de grafiek de hoogte.
 */
class ChartPanel(private val activity: Activity, holder: LinearLayout, compact: Boolean = false) {
    private val prefs get() = Hub.prefs
    private var kind = prefs.getInt("chartKind", 0)
    private var mode = prefs.getInt("chartMode", 0)
    private var window = prefs.getInt("chartWindow", 1)

    /** Laadbeurt om mee te vergelijken; null = het gemiddelde van alle beurten. */
    private var compareWith: Long? = prefs.getLong("chartCompare", 0).takeIf { it > 0 }

    private val title: TextView
    private val modeChips = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val windowChips = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val compareChips = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val chart = ChartView(activity)
    private val summary: TextView

    init {
        if (!compact) {
            holder.addChips(listOf("Stroom", "Warmte", "Prognose", "Vergelijk"), kind) {
                kind = it
                save()
            }
            holder.addView(modeChips)
            holder.addView(compareChips)
            holder.addView(windowChips)
            modeChips.addChips(listOf("W", "mA", "Beide"), mode) {
                mode = it
                save()
            }
            windowChips.addChips(WINDOWS.map { "$it min" }, window) {
                window = it
                save()
            }
            showCompareChips()
        }
        title = holder.addText(size = 14f, top = if (compact) 0 else 12)
        if (compact) {
            holder.addView(chart, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            holder.addView(chart)
        }
        summary = holder.addText(size = 15f, color = R.color.text_primary, top = 8)
    }

    private fun showCompareChips() {
        compareChips.removeAllViews()
        compareChips.addChips(listOf("Gemiddelde", "Andere beurt"), if (compareWith == null) 0 else 1) {
            if (it == 0) {
                compareWith = null
                save()
            } else {
                pickSession()
            }
        }
    }

    private fun save() {
        prefs.edit().putInt("chartKind", kind).putInt("chartMode", mode).putInt("chartWindow", window)
            .putLong("chartCompare", compareWith ?: 0).apply()
        show()
    }

    private fun pickSession() {
        val main = mainSession()
        val options = Hub.store.sessions.filter { it !== main && it.endLevel - it.startLevel >= 5 }.take(30)
        if (options.isEmpty()) {
            showCompareChips()
            return activity.info(null, "Er zijn nog geen andere laadbeurten om mee te vergelijken.")
        }
        android.app.AlertDialog.Builder(activity).setTitle("Vergelijken met")
            .setItems(options.map {
                "${dateTime(it.start)}, ${it.startLevel} → ${it.endLevel} %" +
                    (Hub.chargerLabel(it)?.let { name -> "\n$name" } ?: "")
            }.toTypedArray()) { _, i ->
                compareWith = options[i].start
                save()
            }
            .setOnDismissListener { showCompareChips() }
            .show()
    }

    fun show() {
        modeChips.visibility = if (kind == 0) android.view.View.VISIBLE else android.view.View.GONE
        windowChips.visibility = if (kind <= 1) android.view.View.VISIBLE else android.view.View.GONE
        compareChips.visibility = if (kind == 3) android.view.View.VISIBLE else android.view.View.GONE
        when (kind) {
            0 -> showFlow()
            1 -> showHeat()
            2 -> showForecast()
            else -> showCompare()
        }
        chart.contentDescription = "${title.text}. ${summary.text}"
    }

    // ---- Stroom en warmte ----

    private class Columns(val xs: DoubleArray, val values: List<DoubleArray>)

    /** Metingen binnen het venster, uitgedund tot hooguit 600 punten; gaten worden onderbrekingen. */
    private fun columns(vararg pick: (Reading) -> Double?): Columns? {
        val now = Hub.history.lastOrNull()?.at ?: return null
        val visible = Hub.history.filter { now - it.at <= WINDOWS[window] * 60_000L }
        val step = visible.size / 600 + 1
        val xs = ArrayList<Double>()
        val values = pick.map { ArrayList<Double>() }
        var previous = 0L
        visible.forEachIndexed { i, r ->
            if (i % step != 0 && i != visible.lastIndex) return@forEachIndexed
            if (previous != 0L && r.at - previous > GAP_MS + step * 1000L) {
                xs.add((r.at - now) / 1000.0)
                values.forEach { it.add(Double.NaN) }
            }
            xs.add((r.at - now) / 1000.0)
            pick.forEachIndexed { k, f -> values[k].add(f(r) ?: Double.NaN) }
            previous = r.at
        }
        return Columns(xs.toDoubleArray(), values.map { it.toDoubleArray() })
    }

    private fun ago(seconds: Double) = when {
        seconds > -1 -> "nu"
        seconds > -60 -> "${number(seconds, 0)} s"
        else -> "${number(seconds / 60, 1)} min"
    }

    /** In een lang venster is opschuiven per seconde niet te zien. */
    private fun flow() = if (WINDOWS[window] <= 5) 1.0 else 0.0

    private fun range(line: ChartLine): String {
        val values = line.ys.filter { !it.isNaN() }
        if (values.isEmpty()) return NONE
        return "Min ${number(values.minOrNull()!!, line.decimals)}  ·  gem. ${number(values.average(), line.decimals)}" +
            "  ·  max ${number(values.maxOrNull()!!, line.decimals)} ${line.unit}"
    }

    private fun showFlow() {
        val data = columns({ it.watts }, { it.milliAmps }) ?: return
        val power = ChartLine(data.xs, data.values[0], "W", 1)
        val current = ChartLine(data.xs, data.values[1], "mA", 0)
        val main = if (mode == 1) current else power
        title.text = listOf("Vermogen", "Stroom", "Vermogen (groen) en stroom (blauw)")[mode]
        chart.show(
            main, if (mode == 2) current else null, -WINDOWS[window] * 60.0, 0.0,
            listOf("-${WINDOWS[window]} min", "nu"), START_TEXT, ChartStyle(flow = flow()), ::ago
        )
        summary.text = range(main)
    }

    private fun showHeat() {
        val data = columns({ it.temperature }) ?: return
        val line = ChartLine(data.xs, data.values[0], "°C", 1)
        val values = line.ys.filter { !it.isNaN() }
        val low = Math.floor((values.minOrNull() ?: 20.0) / 5) * 5
        val high = maxOf(45.0, Math.ceil((values.maxOrNull() ?: 45.0) / 5) * 5)
        val step = if (high - low > 25) 10.0 else 5.0
        val ticks = generateSequence(low) { it + step }.takeWhile { it < high }.toList() + high
        title.text = "Temperatuur van de batterij (oranje 40 °C, rood 45 °C)"
        chart.show(
            line, null, -WINDOWS[window] * 60.0, 0.0, listOf("-${WINDOWS[window]} min", "nu"), START_TEXT,
            ChartStyle(ticks = ticks, limits = listOf(40.0 to R.color.warm, 45.0 to R.color.hot), flow = flow()), ::ago
        )
        summary.text = range(line)
    }

    // ---- Prognose ----

    private fun showForecast() {
        val r = Hub.history.lastOrNull() ?: return
        val past = pastLevels(r)
        val future = futureLevels(r)
        val from = past.first().first
        val to = maxOf(future.lastOrNull()?.first ?: 1.0, 1.0)
        fun clock(minutes: Double) = moment(r.clock + (minutes * 60_000).toLong())
        title.text = if (r.plugged) "Batterijniveau: geladen en verwacht" else "Batterijniveau: verbruikt en verwacht"
        chart.show(
            ChartLine(past.xs(), past.ys(), "%", 0), ChartLine(future.xs(), future.ys(), "%", 0, dashed = true),
            from, to, listOf(clock(from), clock(to)), "Prognose volgt zodra het verbruik of vermogen gekend is",
            ChartStyle(shared = true, ticks = LEVEL_TICKS, limits = if (r.plugged) listOf(80.0 to R.color.warm) else emptyList(), marker = 0.0),
            ::clock
        )
        fun reach(level: Int) = future.firstOrNull { it.second >= level }?.let { "$level % om ${clock(it.first)}" }
        summary.text = when {
            r.full -> "De batterij is vol."
            future.size < 2 -> "Nog geen prognose."
            r.plugged -> listOfNotNull(if (r.level < 80) reach(80) else null, reach(100)).joinToString("  ·  ") +
                "\nzekerheid: ${Hub.predictor().confidence.label}"
            else -> "Leeg om ${clock(future.last().first)}" +
                (Hub.runtimes(r).firstOrNull()?.let { "\nzekerheid: ${it.confidence.label}" } ?: "")
        }
    }

    /** Niveaus tot nu, in minuten voor nu. */
    private fun pastLevels(r: Reading): List<Pair<Double, Double>> {
        val session = Hub.tracker.current
        val points = ArrayList<Pair<Double, Double>>()
        if (r.plugged && session != null) {
            val series = session.series
            for (i in 0 until series.size) {
                points.add((session.start + series.offsets[i] - r.clock) / 60_000.0 to series.levels[i].toDouble())
            }
        } else {
            Hub.discharge?.let { points.add((it.start - r.clock) / 60_000.0 to it.startLevel.toDouble()) }
            val since = Hub.discharge?.start ?: 0
            Hub.history.filter { !it.plugged && it.clock > since }.filterIndexed { i, _ -> i % 30 == 0 }
                .forEach { points.add((it.clock - r.clock) / 60_000.0 to it.level.toDouble()) }
        }
        points.add(0.0 to r.level.toDouble())
        return if (points.size > 1) points else listOf(-1.0 to r.level.toDouble()) + points
    }

    private fun futureLevels(r: Reading): List<Pair<Double, Double>> {
        if (r.full || r.level < 0) return emptyList()
        if (r.plugged) return if (r.charging) Hub.predictor().path(r.level, r.watts ?: 0.0) else emptyList()
        val left = Hub.runtimes(r).firstOrNull() ?: return emptyList()
        return listOf(0.0 to r.level.toDouble(), left.msLeft(r.level) / 60_000.0 to 0.0)
    }

    private fun List<Pair<Double, Double>>.xs() = map { it.first }.toDoubleArray()
    private fun List<Pair<Double, Double>>.ys() = map { it.second }.toDoubleArray()

    // ---- Vergelijken ----

    /** De lopende beurt, of zonder lader de laatste. */
    private fun mainSession(): Session? = Hub.tracker.current ?: Hub.store.sessions.firstOrNull()

    private fun showCompare() {
        val main = mainSession()
        val other = compareWith?.let { start -> Hub.store.sessions.firstOrNull { it.start == start && it !== main } }
        val curve = main?.profile()?.curve ?: emptyMap()
        val reference = other?.profile()?.curve ?: averageCurve(Hub.store.sessions.filter { it !== main }.take(30))
        val name = main?.let { if (it === Hub.tracker.current) "Nu" else dateTime(it.start) } ?: "Laadbeurt"
        val otherName = other?.let { Hub.chargerLabel(it) ?: dateTime(it.start) } ?: "je gemiddelde"
        title.text = "$name (groen) tegenover $otherName (blauw), in W per batterijpercentage"
        val levels = curve.keys + reference.keys
        val from = (levels.minOrNull() ?: 0).toDouble()
        val to = maxOf((levels.maxOrNull() ?: 100).toDouble(), from + 1)
        chart.show(
            line(curve), line(reference), from, to, listOf("${number(from, 0)} %", "${number(to, 0)} %"),
            "Hier zijn laadbeurten in het logboek voor nodig", ChartStyle(shared = true)
        ) { "${number(it, 0)} %" }
        summary.text = verdict(curve, reference, otherName)
    }

    private fun line(curve: Map<Int, Double>): ChartLine {
        val levels = curve.keys.sorted()
        return ChartLine(
            levels.map { it.toDouble() }.toDoubleArray(), levels.map { curve[it]!! }.toDoubleArray(), "W", 1
        )
    }

    private fun verdict(curve: Map<Int, Double>, reference: Map<Int, Double>, otherName: String): String {
        val common = curve.keys.filter { it in reference }
        if (common.size < 2) return "Nog geen gelijke batterijniveaus om te vergelijken."
        val here = common.sumOf { curve[it]!! } / common.size
        val there = common.sumOf { reference[it]!! } / common.size
        val difference = (here / maxOf(there, 0.1) - 1) * 100
        val part = "Tussen ${common.minOrNull()} en ${common.maxOrNull()} %: ${number(here, 1)} W tegenover ${number(there, 1)} W. "
        return part + when {
            Math.abs(difference) < 7 -> "Dat is even snel als $otherName."
            difference > 0 -> "Dat is ${number(difference, 0)} % sneller dan $otherName."
            else -> "Dat is ${number(-difference, 0)} % trager dan $otherName."
        }
    }

    private companion object {
        val WINDOWS = listOf(1, 5, 15, 60)
        val LEVEL_TICKS = listOf(0.0, 20.0, 40.0, 60.0, 80.0, 100.0)
        const val GAP_MS = 10_000L
        const val START_TEXT = "Grafiek start na enkele seconden"
    }
}
