package be.chargercheck.local

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import be.chargercheck.local.scene.Corner
import be.chargercheck.local.scene.Figure
import be.chargercheck.local.scene.SceneView
import be.chargercheck.local.scene.StageView
import be.chargercheck.local.scene.asValue
import be.chargercheck.local.scene.newText
import java.text.DateFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Tabblad Logboek: automatisch loggen, kalender en laadbeurten. */
class LogPage(private val activity: MainActivity, root: ViewGroup) {
    private val autoLog: TextView
    private val killed: TextView
    private val calendar: LinearLayout
    private val listTitle: TextView
    private val list: LinearLayout

    private val month = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1) }
    private var selectedDate: Int? = null
    private var shownState = ""
    private var limit = PAGE

    /** Laadbeurt die op de tijdlijn gekozen is. */
    private var chosen: Session? = null

    init {
        root.addCard().apply {
            autoLog = addRow("Automatisch loggen", "Uit") { toggle() }
            killed = addRow("Onderbroken door systeem") { showKills() }
            addRow("Batterijbeheer van de app", "Openen") {
                activity.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
                )
            }
        }
        root.addText(
            "Aan: elke laadbeurt en je verbruik worden gelogd, ook met het scherm uit, met een melding met live watt. " +
                "Uit: alleen laadbeurten zolang de app openstaat. Op Xiaomi: zet bij Batterijbeheer " +
                "\"Automatisch starten\" aan en batterijbesparing op \"Geen beperkingen\".",
            14f, side = 4, top = 8
        )
        root.addHeading("Kalender")
        calendar = root.addCard()
        listTitle = root.addHeading("Laadbeurten")
        list = root.addCard()
        showAutoLog()
    }

    fun update() {
        val sessions = Hub.store.sessions
        val running = Hub.tracker.current
        // Alleen opnieuw opbouwen als er iets wijzigde; de lopende beurt ververst elke seconde.
        val state = "${sessions.size}|${running?.start}|$selectedDate|$limit|${Hub.kills.size}|${month.timeInMillis}|${Hub.store.revision}|${running?.chargerId}"
        if (state != shownState) {
            shownState = state
            showAutoLog()
            showCalendar(sessions)
            showList(sessions, running)
        } else if (running != null && selectedDate == null) {
            list.getChildAt(0).findViewById<TextView>(R.id.value).text = summary(running)
        }
    }

    private fun showList(sessions: List<Session>, running: Session?) {
        list.removeAllViews()
        val date = selectedDate
        val visible = if (date == null) sessions else sessions.filter { dateOf(it.start) == date }
        listTitle.text = if (date == null) "Laadbeurten" else "Laadbeurten op ${date % 100}/${date / 100 % 100}"
        if (running != null && date == null) list.addRow("Nu bezig", summary(running)) { details(running) }
        visible.take(limit).forEach { s ->
            val name = Hub.chargerLabel(s)?.let { "\n$it" } ?: ""
            val sound = if (s.playedMs >= SOUND_MS) "\nmet geluid" else ""
            list.addRow(dateTime(s.start) + name + sound, summary(s)) { details(s) }
        }
        if (visible.size > limit) {
            list.addButton("Meer tonen (${visible.size - limit})", side = 20) {
                limit += PAGE
                update()
            }
        }
        if (visible.isEmpty() && (running == null || date != null)) {
            list.addNote("Nog geen laadbeurten van minstens een minuut.")
        }
    }

    private fun showCalendar(sessions: List<Session>) {
        calendar.removeAllViews()
        val header = LinearLayout(activity)
        fun arrow(text: String, description: String, step: Int) = newText(activity).apply {
            this.text = text
            contentDescription = description
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(activity.getColor(R.color.accent))
            setBackgroundResource(R.drawable.tap_background)
            setOnClickListener {
                month.add(Calendar.MONTH, step)
                selectedDate = null
                update()
            }
        }
        val size = activity.dp(48)
        header.addView(arrow("‹", "Vorige maand", -1), size, size)
        header.addView(newText(activity).apply {
            text = SimpleDateFormat("LLLL yyyy", Locale.getDefault()).format(month.time)
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(activity.getColor(R.color.text_primary))
            asValue()
        }, LinearLayout.LayoutParams(0, size, 1f))
        header.addView(arrow("›", "Volgende maand", 1), size, size)
        calendar.addView(header)

        val counts = sessions.groupingBy { dateOf(it.start) }.eachCount()
        val grid = GridLayout(activity).apply { columnCount = 7 }
        fun cell(text: String) = newText(activity).also {
            it.text = text
            it.gravity = Gravity.CENTER
            it.textSize = 14f
            it.setTextColor(activity.getColor(R.color.text_secondary))
            grid.addView(it, GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0
                height = activity.dp(42)
                val gap = activity.dp(2)
                setMargins(gap, gap, gap, gap)
            })
        }
        val names = DateFormatSymbols.getInstance(Locale.getDefault()).shortWeekdays
        for (i in 0 until 7) cell(names[(i + 1) % 7 + 1].take(2)) // week begint op maandag
        repeat((month.get(Calendar.DAY_OF_WEEK) + 5) % 7) { cell("") }
        val base = month.get(Calendar.YEAR) * 10_000 + (month.get(Calendar.MONTH) + 1) * 100
        val today = dateOf(System.currentTimeMillis())
        for (day in 1..month.getActualMaximum(Calendar.DAY_OF_MONTH)) {
            val date = base + day
            val count = counts[date] ?: 0
            val view = cell("$day")
            if (date == today) view.setTextColor(activity.getColor(R.color.text_primary))
            if (count == 0) continue
            view.contentDescription = "$day, $count laadbeurten"
            view.setBackgroundResource(R.drawable.chip_on)
            view.setTextColor(activity.getColor(if (date == selectedDate) R.color.background else R.color.accent))
            if (date == selectedDate) view.background.mutate().setTint(activity.getColor(R.color.accent))
            view.setOnClickListener {
                selectedDate = if (selectedDate == date) null else date
                limit = PAGE
                update()
            }
        }
        calendar.addView(grid, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(activity.dp(8), 0, activity.dp(8), activity.dp(4)) })
    }

    /** Zet de beurten op de tijdlijn; nieuwste eerst, kleur volgens het gemiddelde vermogen. */
    fun showStage(scene: SceneView, stage: StageView) {
        val sessions = Hub.store.sessions.take(MAX_BARS)
        scene.bars = FloatArray(sessions.size * 3) {
            val s = sessions[it / 3]
            when (it % 3) {
                0 -> s.startLevel / 100f
                1 -> s.endLevel / 100f
                else -> (s.averageWatts / 40).toFloat().coerceIn(0f, 1f)
            }
        }
        val s = chosen?.takeIf { it in sessions }
        scene.barSelected = sessions.indexOf(s)
        stage.show(
            when {
                sessions.isEmpty() -> listOf(Figure(Corner.TOP_LEFT, "Nog leeg", "laadbeurten verschijnen hier"))
                s == null -> listOf(Figure(Corner.TOP_LEFT, "${sessions.size} beurten", "sleep, of tik op een staaf"))
                else -> listOf(
                    Figure(Corner.TOP_LEFT, dateTime(s.start), Hub.chargerLabel(s) ?: "lader onbekend"),
                    Figure(Corner.TOP_RIGHT, "${s.startLevel} → ${s.endLevel} %", "${number(s.averageWatts, 1)} W, tik voor meer", R.color.accent)
                )
            }
        )
        stage.onTap = { x ->
            val hit = scene.barAt(x)?.let(sessions::getOrNull)
            if (hit != null && hit === chosen) details(hit) else chosen = hit
            showStage(scene, stage)
            scene.wake()
        }
    }

    private fun summary(s: Session) =
        "${s.startLevel} → ${s.endLevel} %\n${number(s.mah, 0)} mAh · ${duration(s.end - s.start)}"

    fun details(s: Session) = SessionDialog(activity, s, s === Hub.tracker.current).show {
        shownState = ""
        update()
    }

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
        val count = Hub.kills.size
        killed.text = if (count == 0) "Nooit" else "$count keer"
        killed.setTextColor(activity.getColor(if (count == 0) R.color.text_primary else R.color.warm))
    }

    private fun showKills() {
        val kills = Hub.kills
        if (kills.isEmpty()) return activity.info(null, "De logservice is nog niet door het systeem gestopt.")
        AlertDialog.Builder(activity)
            .setTitle("Logservice onderbroken")
            .setMessage(
                kills.joinToString("\n") + "\n\nTijdens zo'n onderbreking ontbreken er metingen. Controleer op Xiaomi " +
                    "\"Automatisch starten\" en \"Geen beperkingen\"."
            )
            .setPositiveButton("Sluiten", null)
            .setNegativeButton("Lijst wissen") { _, _ ->
                Hub.clearKills()
                update()
            }
            .show()
    }

    private companion object {
        const val PAGE = 30
        const val MAX_BARS = 300
        const val SOUND_MS = 10 * 60_000L
    }
}
