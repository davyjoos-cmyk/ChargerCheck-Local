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
        // De lopende schermtijd meetellen; zonder service zijn de tussenliggende uren onbekend.
        if (Hub.autoLog) Hub.markUsage(screenOn = true)
        root.removeAllViews()
        showHealth(r)
        showCapacityTest(r)
        showUse()
        showDischarge(r)
        showTrends()
        showChargeAnalysis()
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
        val jumps = Hub.jumps()
        if (percent != null) {
            val advice = replacementAdvice(percent, capacity!!.confidence, r.cycles, Hub.typicalPercentPerHour(), jumps.size)
            card.addRow("Vervangadvies", advice.title) { activity.info(advice.title, advice.text) }
        }
        card.addRow("Plotse sprongen, 30 dagen", if (jumps.isEmpty()) "Geen gezien" else "${jumps.size}") {
            activity.info("Plotse sprongen", (if (jumps.isEmpty()) "" else jumps.take(10).joinToString("\n") { (time, from, to) ->
                "${dateTime(time)}: van $from naar $to %"
            } + "\n\n") + "Zakt het percentage in één keer 3 punten of meer, dan kan de batterij haar spanning niet goed " +
                "vasthouden. Een enkele keer zegt weinig; herhaaldelijk wijst op slijtage. Vraagt automatisch loggen.")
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
        val discharged = store.discharges.mapNotNull { d -> d.capacity?.let { d to it } }.take(3)
        for ((d, mah) in discharged) {
            card.addRow("Ontladen, ${dateTime(d.end)}", "${number(mah, 0)} mAh" +
                (design?.let { " (${number(mah * 100 / it, 0)} %)" } ?: "")) {
                activity.info("Capaciteit uit het ontladen", "Van ${d.startLevel} naar ${d.endLevel} % verbruikte je " +
                    "${number(d.mah ?: 0.0, 0)} mAh volgens de teller van het toestel. Dit is een controle op de laadtest. " +
                    "Liggen beide ver uiteen, dan is de teller of het percentage niet goed geijkt.")
            }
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
        addNetwork(card)
        addSound(card, capacity)
        addStyle(card)
        card.addNote(
            if (Hub.autoLog) "Gemiddelde van de laatste 7 dagen met gegevens."
            else "Zet in het Logboek automatisch loggen aan om dit te meten."
        )
    }

    private fun addNetwork(card: ViewGroup) {
        val days = store.days.take(30)
        val off = networkUse(days, screenOn = false)
        val on = networkUse(days, screenOn = true)
        fun text(c: Comparison) = "wifi ${number(c.first, 0)} mA, mobiel ${number(c.second, 0)} mA"
        card.addRow("Wifi of mobiel, scherm uit", off?.let { withConfidence(text(it), it.confidence) } ?: "Vanaf 2 uur van elk") {
            activity.info(
                "Wifi tegenover mobiel netwerk",
                listOfNotNull(
                    off?.let { "Scherm uit: ${text(it)}." }, on?.let { "Scherm aan: ${text(it)}." },
                    "Uit je logboek van de laatste 30 dagen. Dit is een verband, geen bewijs: op mobiel netwerk ben je meestal " +
                        "onderweg, met ander gebruik en soms een zwak signaal. Met het scherm uit is de vergelijking het zuiverst."
                ).joinToString("\n\n")
            )
        }
    }

    private fun addSound(card: ViewGroup, capacity: Double?) {
        val days = store.days.take(30)
        val all = soundUse(days)
        fun text(c: Comparison) = "stil ${number(c.first, 0)} mA, geluid ${number(c.second, 0)} mA"
        card.addRow("Muziek of geluid, scherm uit", all?.let { withConfidence(text(it), it.confidence) } ?: "Vanaf 2 uur van elk") {
            activity.info(
                "Muziek of geluid",
                listOfNotNull(
                    all?.let { c ->
                        val extra = c.second - c.first
                        if (extra <= 0) "Geluid afspelen kost bij jou geen meetbaar extra verbruik."
                        else "Een uur luisteren met het scherm uit kost ongeveer ${number(extra, 0)} mAh extra" +
                            (capacity?.let { ", of ${number(extra * 100 / it, 1)} % van je batterij." } ?: ".")
                    },
                    soundUse(days, Sound.BLUETOOTH)?.let { "Via Bluetooth: ${number(it.second, 0)} mA in totaal." },
                    soundUse(days, Sound.DEVICE)?.let { "Via het toestel zelf of een kabel: ${number(it.second, 0)} mA in totaal." },
                    "Uit je logboek van de laatste 30 dagen, alleen zonder lader: tijdens het laden is dit verbruik niet " +
                        "apart te meten. De app ziet enkel of er geluid speelt en of dat via Bluetooth gaat, niet welke app of " +
                        "welk nummer."
                ).joinToString("\n\n")
            )
        }
    }

    private fun addStyle(card: ViewGroup) {
        val use = styleUse(store.days.take(30))
        card.addRow("Unreal-stijl, scherm aan", use?.let {
            withConfidence("zonder ${number(it.first, 0)} mA, met ${number(it.second, 0)} mA", it.confidence)
        } ?: "Vanaf 30 min van elk") {
            activity.info("Unreal-stijl", "Verbruik met het scherm aan, zonder en met de 3D-beelden van deze app. Het stuk " +
                "zonder is al je andere gebruik samen, dus dit is een ruwe vergelijking. Bij het laden telt tijd met " +
                "3D-beelden niet mee in de vergelijking van scherm aan en uit.\n\nMinder verbruik: kies bij Live onder " +
                "Instellingen minder beelden per seconde, of de stijl Gewoon.")
        }
    }

    private fun showDischarge(r: Reading) {
        root.addHeading("Deze ontlading")
        val card = root.addCard()
        val d = Hub.discharge
        if (r.plugged || d == null) {
            card.addNote("Verschijnt zodra je de lader uittrekt.")
            return
        }
        card.addRow(if (d.exact) "Losgekoppeld" else "Eerste meting", "${sinceText(d.start)}\nbij ${d.startLevel} %")
        card.addRow("Verbruikt", "${d.startLevel - r.level} % in ${duration(r.clock - d.start)}" +
            (d.percentPerHour(r.clock, r.level)?.let { "\n${number(it, 1)} % per uur" } ?: ""))
        if (d.onMs + d.offMs > 0) card.addRow("Scherm aan", duration(d.onMs))
        Hub.runtimes(r).forEach {
            card.addRow(it.label, "tot ${moment(r.clock + it.msLeft(r.level))}\n${duration(it.msLeft(r.level))}")
        }
    }

    private fun sinceText(clock: Long) =
        if (dateOf(clock) == dateOf(System.currentTimeMillis())) clockTime(clock) else dateTime(clock)

    private fun showTrends() {
        root.addHeading("Trends")
        val card = root.addCard()
        val now = System.currentTimeMillis()
        fun daysAgo(days: Int) = dateOf(now - days * 86_400_000L)

        val week = averageUse(store.days, daysAgo(6), daysAgo(0))
        val before = averageUse(store.days, daysAgo(13), daysAgo(7))
        card.addRow("Verbruik deze week", when {
            week == null -> "Vanaf 12 uur gegevens"
            before == null -> "${number(week, 0)} mA gemiddeld"
            else -> "${number(week, 0)} mA gemiddeld\n${signed((week / before - 1) * 100, 0)} % tegenover vorige week"
        }) {
            activity.info("Verbruik deze week", "Gemiddelde stroom zonder lader, scherm aan en uit samen. Een sterke stijging " +
                "wijst op ander gebruik, of op een app die meer op de achtergrond doet.")
        }
        val night = nightComparison(store.days)
        val kind = when (night?.withSound) {
            true -> "\nnacht met geluid"
            false -> "\nnacht zonder geluid"
            null -> ""
        }
        card.addRow("Laatste nacht", when {
            night == null -> "Nog geen nacht gemeten"
            night.normal == null -> "${number(night.last, 0)} mA$kind,\nvergelijken vanaf 4 zulke nachten"
            else -> "${number(night.last, 0)} mA, normaal ${number(night.normal, 0)}$kind" +
                if (night.restless) ",\nonrustiger dan gewoonlijk" else ""
        }) {
            activity.info("Laatste nacht", "Vergelijkt het verbruik met het scherm uit, tussen 0 en 6 uur, met je vorige " +
                "nachten zonder lader. Nachten met minstens een half uur geluid vergelijkt de app alleen met elkaar. Is het plots veel hoger, dan hield een app het toestel wakker. Kijk dan in het batterijverbruik " +
                "van Android welke app dat was.")
        }

        val design = Hub.reader.designMah
        val points = design?.let { wearPoints(store.sessions, it) } ?: emptyList()
        val wear = design?.let { wear(points, it) }
        card.addRow("Slijtage", when {
            wear == null -> "Na 2 maanden en 6 beurten\n(nu ${points.size})"
            wear.percentPerMonth >= -0.05 -> "Geen meetbare daling"
            else -> "${number(-wear.percentPerMonth, 2)} % per maand"
        }) {
            activity.info("Slijtage", "Een rechte lijn door de capaciteit na elke laadbeurt, volgens de teller van het toestel. " +
                "Geeft je toestel die niet, dan uit beurten van minstens 40 %. Pas na enkele maanden is de trend betrouwbaar.")
        }
        if (wear != null) {
            card.addRow("80 % van nieuw rond", wear.monthsTo80?.let {
                if (it > 60) "Later dan 5 jaar" else java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.getDefault())
                    .format(java.util.Date(now + (it * 30 * 86_400_000L).toLong()))
            } ?: "Niet te voorspellen") {
                activity.info("80 % van nieuw", "Vanaf ongeveer 80 % merk je duidelijk dat de batterij korter meegaat. Dat is " +
                    "het gebruikelijke moment om ze te vervangen. De datum trekt de huidige trend door.")
            }
        }
        val capacity = Hub.capacityOrDesign()
        card.addRow("Laadcycli in logboek", when {
            capacity == null || store.sessions.isEmpty() -> "Nog geen gegevens"
            else -> number(equivalentCycles(store.sessions, capacity), 1)
        }) {
            activity.info("Laadcycli", "Alle geladen mAh gedeeld door de capaciteit: twee keer 50 % is één cyclus. Telt vanaf je " +
                "eerste laadbeurt in deze app.")
        }
    }

    private fun showChargeAnalysis() {
        root.addHeading("Laadanalyse")
        val card = root.addCard()
        val zones = chargeZones(store.sessions)
        val best = zones.maxByOrNull { it.second }
        card.addRow("Snelste laadzone",
            best?.let { (from, watts) -> "$from tot ${from + 10} %\n${number(watts, 1)} W" } ?: "Nog geen gegevens") {
            activity.info("Vermogen per zone", if (zones.isEmpty()) "Er zijn eerst laadbeurten nodig." else
                zones.joinToString("\n") { (from, watts) -> "$from tot ${from + 10} %: ${number(watts, 1)} W" } +
                    "\n\nWeinig tijd? Laad dan in de snelste zone en trek de lader uit waar het vermogen zakt.")
        }
        card.addRow("Van 20 naar 80 %", time20to80(store.sessions)?.let { duration(it) } ?: "Na een beurt van 20 tot 80 %")
        val screen = screenEffect(store.sessions)
        card.addRow("Scherm tijdens het laden", screen?.let {
            withConfidence("aan ${number(it.first, 1)} W, uit ${number(it.second, 1)} W", it.confidence)
        } ?: "Na een beurt met beide") {
            activity.info("Scherm tijdens het laden", (screen?.let {
                val gain = (it.second / maxOf(it.first, 0.1) - 1) * 100
                if (gain > 5) "Met het scherm uit laadt je toestel ${number(gain, 0)} % sneller.\n\n"
                else "Het scherm maakt bij jou weinig verschil.\n\n"
            } ?: "") + "Komt uit laadbeurten waarin het scherm minstens een minuut aan en een minuut uit was, onder 75 % en " +
                "bij een vergelijkbaar batterijniveau. Dat gebeurt vanzelf met automatisch loggen.")
        }
        val ranking = chargerRanking(store.sessions)
        card.addRow("Snelste lader in logboek", ranking.firstOrNull()?.let { (id, watts, _) ->
            "${store.chargerName(id)}\n${number(watts, 1)} W"
        } ?: "Koppel laders aan je beurten") {
            activity.info("Laders in het logboek", if (ranking.isEmpty()) {
                "Kies bij een laadbeurt welke lader je gebruikte, of meet hem in Testen. Daarna herkent de app hem meestal zelf."
            } else {
                ranking.joinToString("\n") { (id, watts, count) ->
                    "${store.chargerName(id)}: ${number(watts, 1)} W ($count ${if (count == 1) "beurt" else "beurten"})"
                } + "\n\nGemiddeld vermogen onder 70 %, over echte laadbeurten."
            })
        }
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
