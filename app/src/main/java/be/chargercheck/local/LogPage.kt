package be.chargercheck.local

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView

/** Tabblad Logboek: automatisch loggen, laadbeurten en hun laadcurve. */
class LogPage(private val activity: MainActivity, root: ViewGroup) {

    private val autoLog = root.addCard().let { card ->
        val value = card.addRow("Automatisch loggen", "Uit") { toggle() }
        card.addRow("Batterijbeheer van de app", "Openen") {
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
            )
        }
        value
    }
    private val list: LinearLayout
    private var shownCount = -1

    init {
        root.addText(
            "Aan: elke laadbeurt wordt gelogd, ook met het scherm uit, met een melding met live watt. " +
                "Uit: alleen zolang de app openstaat. Op Xiaomi: zet bij Batterijbeheer " +
                "\"Automatisch starten\" aan en batterijbesparing op \"Geen beperkingen\".",
            14f, side = 4, top = 8
        )
        root.addText("Laadbeurten", 18f, R.color.text_primary, side = 4, top = 24)
        list = root.addCard()
        showAutoLog()
    }

    fun update() {
        // De lijst wijzigt zelden; alleen de lopende beurt verandert elke seconde.
        val sessions = Hub.store.sessions
        val running = Hub.tracker.current
        val count = sessions.size * 2 + if (running != null) 1 else 0
        if (count != shownCount) {
            shownCount = count
            list.removeAllViews()
            if (running != null) list.addRow("Nu bezig", summary(running)) { showDetails(running, true) }
            sessions.forEach { s -> list.addRow(dateTime(s.start), summary(s)) { showDetails(s, false) } }
            if (count == 0) {
                list.addText("Nog geen laadbeurten van minstens een minuut.", side = 20, top = 8)
                    .setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(8))
            }
        } else if (running != null) {
            list.getChildAt(0).findViewById<android.widget.TextView>(R.id.value).text = summary(running)
        }
    }

    private fun summary(s: Session) =
        "${s.startLevel} → ${s.endLevel} %\n${number(s.mah, 0)} mAh · ${duration(s.end - s.start)}"

    private fun toggle() {
        Hub.autoLog = !Hub.autoLog
        if (Hub.autoLog && Build.VERSION.SDK_INT >= 33) {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        LogService.apply(activity)
        showAutoLog()
    }

    private fun showAutoLog() {
        autoLog.text = if (Hub.autoLog) "Aan" else "Uit"
    }

    private fun showDetails(s: Session, running: Boolean) {
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), 0)
        }
        content.addText("Laadcurve: vermogen in W per batterijpercentage")
        val chart = ChartView(activity)
        content.addView(chart)
        val levels = (0..100).filter { s.curveAt(it) != null }
        val from = levels.firstOrNull() ?: 0
        val to = maxOf(levels.lastOrNull() ?: 100, from + 1)
        chart.show(
            levels.map { it.toDouble() }.toDoubleArray(),
            levels.map { s.curveAt(it)!! }.toDoubleArray(),
            from.toDouble(), to.toDouble(), listOf("$from %", "$to %"),
            "Curve vanaf 2 % verschil"
        )
        chart.contentDescription = "Laadcurve van $from tot $to procent"

        val lines = listOfNotNull(
            "Batterij: ${s.startLevel} → ${s.endLevel} %",
            "Aangesloten: ${duration(s.end - s.start)}",
            s.fullAt?.let { "Vol na: ${duration(it - s.start)}" },
            "Geladen: ${number(s.mah, 0)} mAh, ${number(s.wh, 1)} Wh",
            "Vermogen: gemiddeld ${number(s.averageWatts, 1)} W, max ${number(s.maxWatts, 1)} W",
            s.maxTemperature?.let { "Hoogste temperatuur: ${number(it, 1)} °C" },
            s.idleMilliAmps?.let { "Ruststroom na vol: ${signed(it, 0)} mA" },
            "Type: ${activity.getString(LivePage.plugLabel(s.plug))}"
        )
        content.addText(lines.joinToString("\n"), color = R.color.text_primary, top = 12)

        val dialog = AlertDialog.Builder(activity)
            .setTitle(if (running) "Nu bezig" else dateTime(s.start))
            .setView(ScrollView(activity).apply { addView(content) })
            .setPositiveButton("Sluiten", null)
        if (!running) {
            dialog.setNegativeButton("Verwijderen") { _, _ ->
                Hub.store.removeSession(s)
                update()
            }
        }
        dialog.show()
    }
}
