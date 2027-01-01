package be.chargercheck.local

import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.ScrollView

/** Details van een laadbeurt: laadcurve, gegevens, lader en afspelen. */
class SessionDialog(private val activity: MainActivity, private val s: Session, private val running: Boolean) {
    private val content = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(16), activity.dp(8), activity.dp(16), 0)
    }

    fun show(onDelete: () -> Unit) {
        content.addText("Vermogen (groen) en temperatuur (blauw) per batterijpercentage")
        showCurve()
        content.addText(details(), color = R.color.text_primary, top = 8)
        val chargerRow = content.addRow("Lader", chargerText())
        (chargerRow.parent as android.view.View).setOnClickListener {
            activity.pickCharger {
                Hub.confirmCharger(s, it.id)
                chargerRow.text = chargerText()
            }
        }
        val replay = if (Hub.store.series(s).size >= 3) addReplay() else null

        val dialog = AlertDialog.Builder(activity)
            .setTitle(if (running) "Nu bezig" else dateTime(s.start))
            .setView(ScrollView(activity).apply { addView(content) })
            .setPositiveButton("Sluiten", null)
            .setOnDismissListener { replay?.stop() }
        if (!running) {
            dialog.setNegativeButton("Verwijderen") { _, _ ->
                Hub.store.removeSession(s)
                onDelete()
            }
        }
        dialog.show()
    }

    private fun showCurve() {
        val levels = (0..100).filter { s.curveAt(it) != null }
        val from = levels.firstOrNull() ?: 0
        val to = maxOf(levels.lastOrNull() ?: 100, from + 1)
        val xs = levels.map { it.toDouble() }.toDoubleArray()
        val chart = ChartView(activity)
        chart.show(
            ChartLine(xs, levels.map { s.curveAt(it)!! }.toDoubleArray(), "W", 1),
            ChartLine(xs, levels.map { s.temperatureAt(it) ?: Double.NaN }.toDoubleArray(), "°C", 1),
            from.toDouble(), to.toDouble(), listOf("$from %", "$to %"), "Curve vanaf 2 % verschil"
        ) { "${number(it, 0)} %" }
        chart.contentDescription = "Laadcurve van $from tot $to procent"
        content.addView(chart)
    }

    private fun details() = listOfNotNull(
        "Batterij: ${s.startLevel} → ${s.endLevel} %",
        "Aangesloten: ${duration(s.end - s.start)}",
        s.fullAt?.let { "Vol na: ${duration(it - s.start)}" },
        "Geladen: ${number(s.mah, 0)} mAh, ${number(s.wh, 1)} Wh",
        "Gemiddeld: ${number(s.averageWatts, 1)} W",
        "Snelste moment: ${number(s.maxWatts, 1)} W" +
            if (s.maxWattsLevel >= 0) " bij ${s.maxWattsLevel} %, om ${clockTime(s.maxWattsAt)}" else "",
        screenEffect(s)?.let { (on, off) -> "Scherm aan: ${number(on, 1)} W, scherm uit: ${number(off, 1)} W" },
        soundText(),
        "Unreal-stijl op het scherm: ${duration(s.styledMs)}".takeIf { s.styledMs >= 60_000 },
        counterText(),
        s.maxTemperature?.let { "Hoogste temperatuur: ${number(it, 1)} °C" },
        s.throttledAtLevel?.let { "Vermoedelijk afgeremd door warmte vanaf $it %" },
        s.idleMilliAmps?.let { "Ruststroom na vol: ${signed(it, 0)} mA" },
        "Type: ${activity.getString(LivePage.plugLabel(s.plug))}",
        if (s.coverage < 0.9 && !running) {
            "Slechts ${number(s.coverage * 100, 0)} % van de tijd gemeten: de app werd onderbroken."
        } else {
            null
        }
    ).joinToString("\n")

    private fun soundText(): String? {
        if (s.playedMs < 60_000) return null
        val bluetooth = s.soundMs[Sound.BLUETOOTH.ordinal]
        return "Geluid gespeeld: ${duration(s.playedMs)}" + when {
            bluetooth < 60_000 -> ""
            s.playedMs - bluetooth < 60_000 -> ", via Bluetooth"
            else -> ", waarvan ${duration(bluetooth)} via Bluetooth"
        }
    }

    private fun counterText(): String? {
        val gained = (s.endCounter ?: return null) - (s.startCounter ?: return null)
        return if (gained > 0) "Teller van het toestel: +${number(gained, 0)} mAh" else null
    }

    private fun chargerText() = when {
        s.chargerId == null -> "Kiezen"
        else -> Hub.chargerLabel(s)!!
    }

    private inner class Replay(private val chart: ChartView, private val series: Series) : Runnable {
        val caption = content.addText("", color = R.color.text_primary, top = 4)
        private var frame = FRAMES

        init {
            caption.minLines = 2
        }

        fun play() {
            stop()
            frame = 0
            run()
        }

        fun stop() {
            chart.removeCallbacks(this)
        }

        override fun run() {
            val position = series.offsets.last() * frame / FRAMES
            val i = series.offsets.indexOfLast { it <= position }.coerceAtLeast(0)
            chart.revealTo = position / 60_000.0
            val temperature = series.temperatures[i].takeIf { !it.isNaN() }?.let { ", ${number(it, 1)} °C" } ?: ""
            caption.text = "${clockTime(s.start + position)}: ${series.levels[i]} %\n${number(series.watts[i], 1)} W$temperature"
            if (frame++ < FRAMES) chart.postDelayed(this, FRAME_MS) else chart.revealTo = null
        }
    }

    private fun addReplay(): Replay {
        val series = Hub.store.series(s)
        val xs = series.offsets.map { it / 60_000.0 }.toDoubleArray()
        content.addText("Verloop in de tijd", top = 16)
        val chart = ChartView(activity)
        chart.show(
            ChartLine(xs, series.watts.toDoubleArray(), "W", 1),
            ChartLine(xs, series.temperatures.toDoubleArray(), "°C", 1),
            0.0, maxOf(xs.last(), 0.1), listOf("0 min", duration(series.offsets.last())), ""
        ) { "${number(it, 0)} min" }
        content.addView(chart)
        val replay = Replay(chart, series)
        content.addButton("Afspelen") { replay.play() }
        return replay
    }

    private companion object {
        const val FRAMES = 160
        const val FRAME_MS = 50L
    }
}
