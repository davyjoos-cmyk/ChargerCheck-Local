package be.chargercheck.local

import android.content.Intent
import android.text.InputType
import android.view.ViewGroup
import java.util.Calendar

/** Tabblad Batterij: gezondheid, verbruik, gewoonten, records en jaaroverzicht. */
class BatteryPage(private val activity: MainActivity, private val root: ViewGroup) {
    private val store get() = Hub.store
    private var shownAt = 0L

    /** Deze gegevens wijzigen traag; opnieuw opbouwen kan dus om de tien seconden. */
    fun update(r: Reading) {
        if (r.at - shownAt >= 10_000) show()
    }

    fun show() {
        val r = Hub.history.lastOrNull() ?: return
        shownAt = r.at
        root.removeAllViews()
        showHealth(r)
        showCapacityTest(r)
        showUse()
        showHabits()
        showRecords()
        showYear()
    }

    private fun showHealth(r: Reading) {
        root.addText("Gezondheid", 18f, R.color.text_primary, side = 4, top = 8)
        val card = root.addCard()
        val capacity = Hub.capacity()
        val percent = capacity?.let { c -> Hub.reader.designMah?.let { c.value * 100 / it } }
        val hot = Hub.hotHoursMonth()
        val deep = deepDischarges(store.sessions, r.clock)
        val score = healthScore(percent, capacity != null && capacity.confidence != Confidence.LOW, hot, deep)
        card.addRow(
            "Gezondheidsscore",
            score?.let { withConfidence("${it.score} op 100", it.confidence) } ?: "Te weinig gegevens"
        ) {
            activity.info(
                "Gezondheidsscore",
                (score?.lines?.joinToString("\n\n")
                    ?: "Er is nog geen bruikbare capaciteit. Doe de capaciteitstest hieronder, en vul bij Live onder " +
                    "Instellingen de capaciteit van een nieuwe batterij in.") +
                    "\n\nDit is een eigen maatstaf van deze app, geen officiële waarde."
            )
        }
        val resistance = resistanceEstimate(Hub.resistances())
        card.addRow(
            "Interne weerstand",
            resistance?.let { withConfidence("≈ ${number(it.value, 0)} mΩ", it.confidence) } ?: "Nog geen schatting"
        ) {
            activity.info(
                "Interne weerstand",
                "Hoeveel de spanning zakt als er meer stroom loopt. De app schat dit uit momenten waarop de stroom sterk " +
                    "wisselt, bv. bij het aansluiten van een lader. Vooral de trend telt: stijgt de waarde over maanden, " +
                    "dan veroudert de batterij. Een koude batterij geeft een hogere waarde."
            )
        }
        card.addRow("Boven 40 °C, 30 dagen", duration((hot * Session.HOUR_MS).toLong())) {
            activity.info("Boven 40 °C", "Geteld tijdens het laden met automatisch loggen, en zolang de app openstaat.")
        }
        card.addRow("Diepe ontladingen, 90 dagen", "$deep") {
            activity.info("Diepe ontladingen", "Hoe vaak je de lader aansloot bij 10 % of minder, volgens het logboek.")
        }
    }

    private fun showCapacityTest(r: Reading) {
        root.addHeading("Capaciteitstest")
        val card = root.addCard()
        val session = Hub.tracker.current
        val step = when {
            session != null && session.startLevel <= 25 && session.fullAt == null ->
                "Bezig: ${session.startLevel} → ${session.endLevel} %, ${number(session.mah, 0)} mAh geteld. " +
                    "Laat de lader aangesloten tot de batterij vol is."
            session?.fullAt != null && measuredCapacity(session) != null ->
                "Klaar: ${number(measuredCapacity(session)!!, 0)} mAh. Het resultaat wordt bewaard zodra je de lader uittrekt."
            r.level > 25 -> "Stap 1: gebruik je toestel tot 20 %. Nu: ${r.level} %."
            !Hub.autoLog -> "Stap 2: zet in het Logboek automatisch loggen aan, of laat de app openstaan."
            else -> "Stap 3: sluit de lader aan en laad in één keer tot 100 %."
        }
        card.addNote(step, R.color.text_primary)
        val design = Hub.reader.designMah
        val results = store.sessions.mapNotNull { s -> measuredCapacity(s)?.let { s to it } }.take(5)
        for ((s, mah) in results) {
            card.addRow(dateTime(s.start), "${number(mah, 0)} mAh" +
                (design?.let { " (${number(mah * 100 / it, 0)} %)" } ?: ""))
        }
        if (results.isEmpty()) {
            card.addNote("De app telt de lading van onder 25 % tot vol. Dat is nauwkeuriger dan de teller van het toestel.")
        }
    }

    private fun showUse() {
        root.addHeading("Verbruik zonder lader")
        val card = root.addCard()
        val days = store.days.take(7)
        val capacity = Hub.capacity()?.value ?: Hub.reader.designMah?.toDouble()
        fun rate(mah: Double, ms: Long): String {
            if (ms < 600_000) return "Nog te weinig gegevens"
            val perHour = mah / (ms / Session.HOUR_MS)
            return "${number(perHour, 0)} mA gemiddeld" +
                (capacity?.let { "\n${number(perHour * 100 / it, 1)} % per uur" } ?: "")
        }
        card.addRow("Scherm aan", rate(days.sumOf { it.onMah }, days.sumOf { it.onMs }))
        card.addRow("Scherm uit", rate(days.sumOf { it.offMah }, days.sumOf { it.offMs }))
        val nights = days.filter { it.nightMs >= 3 * 3_600_000L }
        card.addRow("Per nacht, 0 tot 6 uur", if (nights.isEmpty()) "Nog geen nacht gemeten" else {
            val mah = nights.map { it.nightMah * 6 * 3_600_000 / it.nightMs }.average()
            "${number(mah, 0)} mAh" + (capacity?.let { "\n${number(mah * 100 / it, 1)} %" } ?: "")
        })
        card.addNote(
            if (Hub.autoLog) "Gemiddelde van de laatste 7 dagen met gegevens."
            else "Zet in het Logboek automatisch loggen aan om dit te meten."
        )
    }

    private fun showHabits() {
        val now = System.currentTimeMillis()
        root.addHeading("Tips en gewoonten")
        val card = root.addCard()
        tips(store.sessions, Hub.hotHoursMonth(), now).forEach { card.addNote(it, R.color.text_primary) }
        card.addRow("Laadritme", if (chargingRhythm(store.sessions) == null) "Vanaf 5 beurten" else "Bekijken") {
            activity.info("Laadritme", chargingRhythm(store.sessions) ?: "Er zijn minstens 5 laadbeurten nodig.")
        }
        val price = Hub.prefs.getFloat("price", 0f).toDouble()
        val kwh = yearlyKwh(store.sessions, now)
        card.addRow("Laadkosten per jaar", when {
            price <= 0 -> "Tik voor je prijs per kWh"
            kwh == null -> "Vanaf 7 dagen logboek"
            else -> "≈ € ${number(kwh * price, 2)}\n${number(kwh, 1)} kWh"
        }) {
            activity.askText(
                "Prijs per kWh in euro", if (price > 0) number(price, 3) else "",
                InputType.TYPE_CLASS_TEXT
            ) {
                val value = it.replace(',', '.').toFloatOrNull()
                if (value != null && value in 0.01f..5f) {
                    Hub.prefs.edit().putFloat("price", value).apply()
                    show()
                } else {
                    activity.info(null, "Vul een prijs in zoals 0,35.")
                }
            }
        }
        card.addNote("Kosten berekend met 80 % rendement van lader en toestel samen.")
    }

    private fun showRecords() {
        root.addHeading("Records")
        val card = root.addCard()
        val best = records(store.sessions)
        if (best.longest == null) {
            card.addNote("Records verschijnen na je eerste laadbeurt.")
            return
        }
        fun add(label: String, s: Session?, value: (Session) -> String) {
            if (s != null) card.addRow(label, "${value(s)}\n${dateTime(s.start)}") { activity.showSession(s) }
        }
        add("Hoogste vermogen", best.highestWatts) { "${number(it.maxWatts, 1)} W" }
        add("Snelste beurt", best.fastest) { "${number(percentPerHour(it), 0)} % per uur" }
        add("Langste beurt", best.longest) { duration(it.end - it.start) }
        add("Warmste beurt", best.hottest) { "${number(it.maxTemperature!!, 1)} °C" }
        add("Meeste lading", best.mostCharged) { "${number(it.mah, 0)} mAh" }
    }

    private fun showYear() {
        val year = Calendar.getInstance().get(Calendar.YEAR)
        root.addHeading("Jaaroverzicht")
        root.addButton("Afbeelding van $year delen") {
            if (store.sessions.none { dateOf(it.start) / 10_000 == year }) {
                activity.info(null, "Er zijn nog geen laadbeurten in $year.")
                return@addButton
            }
            val uri = YearImage.create(activity, year)
            activity.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                        .apply { clipData = android.content.ClipData.newRawUri(null, uri) }
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    "Jaaroverzicht delen"
                )
            )
        }
    }
}
