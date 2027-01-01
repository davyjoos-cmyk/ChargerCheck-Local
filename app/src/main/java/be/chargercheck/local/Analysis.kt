package be.chargercheck.local

import java.util.Calendar
import kotlin.math.abs

// Conclusies uit metingen en laadbeurten. Geen Android-afhankelijkheden.

enum class Confidence(val label: String) { HIGH("hoog"), MEDIUM("matig"), LOW("laag") }

data class Estimate(val value: Double, val confidence: Confidence)

private const val DAY_MS = 86_400_000L
private const val CELL_VOLTS = 3.87

// ---- Voorspellen ----

/**
 * Voorspelt het laadverloop. Het vermogen per batterijpercentage komt uit eerdere beurten,
 * geschaald naar het huidige vermogen; zonder geschiedenis uit een algemene laadcurve.
 */
class Predictor(sessions: List<Session>, private val capacityMah: Double?) {
    private val shape = arrayOfNulls<Double>(101)
    val confidence: Confidence

    init {
        val useful = sessions.filter { it.endLevel - it.startLevel >= 10 }.take(20)
        for (level in 0..100) {
            val ms = useful.sumOf { it.curveMs[level] }
            if (ms > 0) shape[level] = useful.sumOf { it.curveWattMs[level] } / ms
        }
        confidence = when {
            useful.size >= 5 -> Confidence.HIGH
            useful.size >= 2 -> Confidence.MEDIUM
            else -> Confidence.LOW
        }
    }

    fun typicalWatts(level: Int): Double? = shape.getOrNull(level)

    fun timeTo(from: Int, target: Int, wattsNow: Double): Long? {
        if (from >= target || wattsNow < 0.5) return null
        val perPercent = whPerPercent() ?: return null
        return (from until target)
            .sumOf { perPercent / (wattsNow * relative(it, from)) * Session.HOUR_MS }.toLong()
    }

    fun levelAfter(from: Int, ms: Long, wattsNow: Double): Int? {
        if (wattsNow < 0.5) return null
        val perPercent = whPerPercent() ?: return null
        var left = ms.toDouble()
        var level = from
        while (level < 100) {
            left -= perPercent / (wattsNow * relative(level, from)) * Session.HOUR_MS
            if (left < 0) break
            level++
        }
        return level
    }

    private fun whPerPercent() = capacityMah?.let { it * CELL_VOLTS / 1000 / 100 }

    private fun relative(level: Int, from: Int): Double {
        val here = shape[level]
        val reference = shape[from]
        val value = if (here != null && reference != null && reference > 0.5) {
            here / reference
        } else {
            generic(level) / generic(from)
        }
        return value.coerceIn(0.03, 10.0)
    }

    private fun generic(level: Int): Double = when {
        level <= 60 -> 1.0
        level <= 90 -> 1.0 - (level - 60) / 30.0 * 0.65
        else -> 0.35 - (level - 90) / 10.0 * 0.2
    }
}

// ---- Interne weerstand ----

/** R = helling van spanning tegenover stroom. Gebruikt alleen momenten waarop de spanning vernieuwd is. */
class ResistanceEstimator {
    private val points = ArrayDeque<Reading>()
    private var lastVolts: Double? = null

    /** Geeft een schatting in mΩ zodra de stroom genoeg gewisseld heeft. */
    fun add(r: Reading): Double? {
        val volts = r.volts ?: return null
        if (r.milliAmps == null || volts == lastVolts) return null
        lastVolts = volts
        points.addLast(r)
        while (r.at - points.first().at > 180_000 || abs(points.first().level - r.level) > 1) points.removeFirst()
        if (points.size < 8) return null

        val amps = points.map { it.milliAmps!! / 1000 }
        val voltages = points.map { it.volts!! }
        val meanA = amps.average()
        val meanV = voltages.average()
        val sxx = amps.sumOf { (it - meanA) * (it - meanA) }
        val syy = voltages.sumOf { (it - meanV) * (it - meanV) }
        val sxy = amps.indices.sumOf { (amps[it] - meanA) * (voltages[it] - meanV) }
        if (sxx / points.size < 0.04 || syy <= 0) return null
        val milliOhm = sxy / sxx * 1000
        val fit = sxy * sxy / (sxx * syy)
        if (fit < 0.7 || milliOhm !in 10.0..600.0) return null
        points.clear()
        return milliOhm
    }
}

fun resistanceEstimate(values: List<Double>): Estimate? {
    if (values.isEmpty()) return null
    val confidence = when {
        values.size >= 10 -> Confidence.HIGH
        values.size >= 4 -> Confidence.MEDIUM
        else -> Confidence.LOW
    }
    return Estimate(values.sorted()[values.size / 2], confidence)
}

// ---- Laders herkennen ----

/** Wat bekend is van een lader: stekkertype, invoer (als het toestel die meldt) en watt per batterijpercentage. */
class ChargerProfile(
    val chargerId: String?, val plug: Int, val amps: Double?, val volts: Double?, val curve: Map<Int, Double>
)

data class Guess(val chargerId: String, val certain: Boolean)

fun Session.profile() = ChargerProfile(
    chargerId, plug, inputAmps, inputVolts,
    (0..100).filter { curveMs[it] >= 10_000 }.associateWith { curveAt(it)!! }
)

/** Gemiddeld verschil in vermogen op dezelfde plaatsen van de laadcurve; null zonder overlap. */
fun curveGap(a: Map<Int, Double>, b: Map<Int, Double>): Double? {
    val gaps = a.entries.mapNotNull { (level, watts) ->
        val near = b.keys.minByOrNull { abs(it - level) }
        if (near == null || abs(near - level) > 4) null else relativeGap(watts, b[near])
    }
    return if (gaps.isEmpty()) null else gaps.average()
}

/** Zoekt de bekende lader die het best past. Geeft niets terug als twee laders te veel op elkaar lijken. */
fun guessCharger(now: ChargerProfile, known: List<ChargerProfile>): Guess? {
    val distances = known.filter { it.chargerId != null && it.plug == now.plug }
        .mapNotNull { k ->
            val power = curveGap(now.curve, k.curve) ?: return@mapNotNull null
            val terms = listOfNotNull(power, relativeGap(now.amps, k.amps), relativeGap(now.volts, k.volts))
            k.chargerId!! to terms.average()
        }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, all) -> all.sorted().take(3).average() }
        .entries.sortedBy { it.value }
    val best = distances.firstOrNull() ?: return null
    if (best.value > 0.18) return null
    val margin = distances.getOrNull(1)?.let { it.value - best.value }
    if (margin != null && margin < 0.05) return null
    return Guess(best.key, margin != null && margin >= 0.15)
}

private fun relativeGap(a: Double?, b: Double?): Double? =
    if (a == null || b == null || maxOf(a, b) <= 0) null else abs(a - b) / maxOf(a, b)

// ---- Waarom deze snelheid ----

fun speedReasons(r: Reading, session: Session?, typicalWatts: Double?, unstable: Boolean): List<String> {
    val watts = r.watts
    if (!r.plugged || watts == null) return listOf("Er is geen lader aangesloten.")
    if (r.full) return listOf("De batterij is vol.")
    val reasons = ArrayList<String>()
    if (unstable) reasons.add("De verbinding valt telkens kort weg: controleer kabel, stekker en laadpoort.")
    if (watts < 0) reasons.add("Het toestel verbruikt meer dan de lader levert.")
    session?.throttledAtLevel?.let {
        reasons.add("Bij $it % zakte het vermogen terwijl de batterij warm was: het toestel remt vermoedelijk af.")
    }
    if ((r.temperature ?: 0.0) >= 40 || (r.thermalStatus ?: 0) >= 2) {
        reasons.add("Het toestel is warm. Dan verlaagt het de laadstroom om de batterij te sparen.")
    }
    if (r.level >= 80) reasons.add("Boven 80 % bouwt elk toestel het laden af. Dat is normaal.")
    if (r.plug == 2) reasons.add("Android ziet een gewone USB-poort, geen lader. Die levert meestal maar enkele watts.")
    if (r.plug == 4) reasons.add("Draadloos laden is trager dan met een kabel, en de plaatsing telt mee.")
    val input = if (r.maxInputAmps != null && r.maxInputVolts != null) r.maxInputAmps * r.maxInputVolts else null
    if (input != null && input < 12) {
        reasons.add("Het toestel meldt een maximale invoer van ${input.toInt()} W: lader of kabel laat niet meer toe.")
    }
    if (typicalWatts != null && typicalWatts > 3 && watts < typicalWatts * 0.6 && reasons.isEmpty()) {
        reasons.add(
            "Trager dan gewoonlijk bij ${r.level} %: nu ${watts.toInt()} W, eerder gemiddeld " +
                "${typicalWatts.toInt()} W. Probeer een andere kabel of lader."
        )
    }
    if (reasons.isEmpty()) reasons.add("Er is geen rem zichtbaar: dit is wat lader, kabel en toestel samen aankunnen.")
    return reasons
}

// ---- Batterijgezondheid ----

/** Capaciteit uit een beurt die onder 25 % begon en tot vol liep: geladen mAh per procent. */
fun measuredCapacity(s: Session): Double? {
    val full = s.fullAt ?: return null
    if (s.startLevel !in 0..25 || s.mah <= 0) return null
    if (s.chargeMs < (full - s.start) * 0.95) return null
    return s.mah * 100 / (100 - s.startLevel)
}

data class HealthScore(val score: Int, val lines: List<String>, val confidence: Confidence)

/** Eigen maatstaf: 80 punten capaciteit, 10 warmte, 10 diepe ontladingen. */
fun healthScore(
    capacityPercent: Double?, capacityMeasured: Boolean, hotHoursMonth: Double, deepDischarges: Int
): HealthScore? {
    if (capacityPercent == null || capacityPercent !in 30.0..130.0) return null
    val capacityPoints = minOf(capacityPercent, 100.0) * 0.8
    val heatPoints = (10 - hotHoursMonth / 2).coerceIn(0.0, 10.0)
    val deepPoints = (10.0 - deepDischarges).coerceIn(0.0, 10.0)
    return HealthScore(
        (capacityPoints + heatPoints + deepPoints + 0.5).toInt(),
        listOf(
            "Capaciteit ${capacityPercent.toInt()} % van nieuw: ${capacityPoints.toInt()} van 80 punten",
            "Warmte, ${hotHoursMonth.toInt()} uur boven 40 °C in 30 dagen: ${heatPoints.toInt()} van 10",
            "Diepe ontladingen, $deepDischarges in 90 dagen: ${deepPoints.toInt()} van 10"
        ),
        if (capacityMeasured) Confidence.MEDIUM else Confidence.LOW
    )
}

/** Aangesloten bij 10 % of minder: het laagste punt van die ontlading. */
fun deepDischarges(sessions: List<Session>, now: Long): Int =
    sessions.count { it.startLevel in 0..10 && now - it.start <= 90 * DAY_MS }

fun tips(sessions: List<Session>, hotHoursMonth: Double, now: Long): List<String> {
    val recent = sessions.filter { now - it.start <= 30 * DAY_MS }
    if (recent.size < 5) return listOf("Tips volgen na 5 laadbeurten in 30 dagen (nu ${recent.size}).")
    val result = ArrayList<String>()
    val deep = recent.count { it.startLevel in 0..10 }
    if (deep >= 2) result.add("Je liet de batterij $deep keer tot 10 % of lager zakken. Aansluiten rond 20 % spaart haar.")
    val high = recent.count { it.endLevel >= 95 }
    if (high * 2 > recent.size) {
        result.add("$high van ${recent.size} beurten gingen tot boven 95 %. Stoppen rond 80 % vertraagt de slijtage.")
    }
    val idleHours = recent.sumOf { it.idleMs } / Session.HOUR_MS
    if (idleHours >= 10) result.add("De lader bleef ${idleHours.toInt()} uur aangesloten nadat de batterij vol was.")
    if (hotHoursMonth >= 2) {
        result.add("De batterij was ${hotHoursMonth.toInt()} uur warmer dan 40 °C. Laad zonder hoesje en niet in de zon.")
    }
    val throttled = recent.count { it.throttledAtLevel != null }
    if (throttled >= 2) result.add("Bij $throttled beurten remde warmte het laden vermoedelijk af. Koeler laden gaat dan sneller.")
    return result.ifEmpty { listOf("Je laadt batterijvriendelijk: geen aandachtspunten in de laatste 30 dagen.") }
}

fun chargingRhythm(sessions: List<Session>): String? {
    if (sessions.size < 5) return null
    val hours = IntArray(24)
    sessions.forEach { hours[calendar(it.start).get(Calendar.HOUR_OF_DAY)]++ }
    val best = (0..23).maxByOrNull { hours[it] * 2 + hours[(it + 1) % 24] * 3 + hours[(it + 2) % 24] * 2 }!!
    val count = hours[best] + hours[(best + 1) % 24] + hours[(best + 2) % 24]
    val from = sessions.map { it.startLevel }.average().toInt()
    val to = sessions.map { it.endLevel }.average().toInt()
    return "Meestal gestart tussen $best en ${if (best == 21) 24 else (best + 3) % 24} uur ($count van ${sessions.size} beurten), " +
        "gemiddeld van $from naar $to %."
}

/** kWh uit het stopcontact per jaar, met 80 % rendement van lader en toestel samen. */
fun yearlyKwh(sessions: List<Session>, now: Long): Double? {
    val first = sessions.minOfOrNull { it.start } ?: return null
    val days = (now - first).toDouble() / DAY_MS
    if (days < 7) return null
    return sessions.sumOf { maxOf(it.wh, 0.0) } / 1000 / 0.8 / days * 365
}

class Records(
    val highestWatts: Session?, val fastest: Session?, val longest: Session?,
    val hottest: Session?, val mostCharged: Session?
)

fun records(sessions: List<Session>): Records = Records(
    highestWatts = sessions.maxByOrNull { it.maxWatts },
    fastest = sessions.filter { it.endLevel - it.startLevel >= 10 }.maxByOrNull { percentPerHour(it) },
    longest = sessions.maxByOrNull { it.end - it.start },
    hottest = sessions.filter { it.maxTemperature != null }.maxByOrNull { it.maxTemperature!! },
    mostCharged = sessions.maxByOrNull { it.mah }
)

fun percentPerHour(s: Session): Double =
    if (s.chargeMs > 0) (s.endLevel - s.startLevel) * Session.HOUR_MS / s.chargeMs else 0.0

// ---- Verbruik per dag ----

/** Verbruik zonder lader en warmte, per kalenderdag. */
class Day(val date: Int) {
    var onMah = 0.0
    var onMs = 0L
    var offMah = 0.0
    var offMs = 0L
    var nightMah = 0.0
    var nightMs = 0L
    var hotMs = 0L

    // Verbruik per soort netwerk, scherm uit en aan: zie [netIndex].
    val netMah = DoubleArray(4)
    val netMs = LongArray(4)

    // Verbruik per soort geluid met het scherm uit, in de volgorde van [Sound].
    val soundMah = DoubleArray(3)
    val soundMs = LongArray(3)

    // Verbruik met het scherm aan, zonder en met 3D-beelden.
    val styleMah = DoubleArray(2)
    val styleMs = LongArray(2)

    /** Deel van de nacht met geluid; -1 als dat niet gemeten is (vóór versie 1.5). */
    var nightSoundMs = -1L

    /** Was dit een nacht met geluid? Een half uur inslapen met muziek telt ook mee. */
    val nightWithSound: Boolean? get() = if (nightSoundMs < 0) null else nightSoundMs >= 30 * 60_000
}

enum class Network { UNKNOWN, NONE, WIFI, MOBILE }

/** Plaats in de netwerktellers van een dag, of null als dit netwerk niet meetelt. */
fun netIndex(network: Network, screenOn: Boolean): Int? = when (network) {
    Network.WIFI -> if (screenOn) 1 else 0
    Network.MOBILE -> if (screenOn) 3 else 2
    else -> null
}

/**
 * Verdeelt het verbruik over scherm aan, scherm uit en nacht (0 tot 6 uur). Kijkt alleen naar
 * de ladingsteller bij elke wissel van scherm, netwerk, geluid of lader, dus er hoeft niets gepold te worden.
 */
class UsageMeter(
    private val dayOf: (Int) -> Day,
    private val onUse: (screenOn: Boolean, ms: Long) -> Unit = { _, _ -> }
) {
    private class Mark(
        val clock: Long, val mah: Double, val screenOn: Boolean, val plugged: Boolean, val network: Network,
        val sound: Sound?, val styled: Boolean
    )

    private var last: Mark? = null

    fun mark(
        clock: Long, mah: Double?, screenOn: Boolean, plugged: Boolean, network: Network = Network.UNKNOWN,
        sound: Sound? = null, styled: Boolean = false
    ) {
        val previous = last
        last = mah?.let { Mark(clock, it, screenOn, plugged, network, sound, styled) }
        if (previous == null || mah == null || previous.plugged) return
        val ms = clock - previous.clock
        val used = previous.mah - mah
        if (ms !in 1..DAY_MS || used < 0) return

        onUse(previous.screenOn, ms)
        val day = dayOf(dateOf(clock))
        netIndex(previous.network, previous.screenOn)?.let {
            day.netMah[it] += used
            day.netMs[it] += ms
        }
        if (previous.screenOn) {
            day.onMah += used
            day.onMs += ms
            val i = if (previous.styled) 1 else 0
            day.styleMah[i] += used
            day.styleMs[i] += ms
        } else {
            day.offMah += used
            day.offMs += ms
            val night = nightOverlap(previous.clock, clock)
            day.nightMs += night
            day.nightMah += used * night / ms
            previous.sound?.let {
                day.soundMah[it.ordinal] += used
                day.soundMs[it.ordinal] += ms
                // Een nacht die al liep voor het geluid gemeten werd, blijft onbekend.
                if (night > 0 && (day.nightSoundMs >= 0 || day.nightMs == night)) {
                    day.nightSoundMs = maxOf(day.nightSoundMs, 0) + if (it == Sound.SILENT) 0 else night
                }
            }
        }
    }

    private fun nightOverlap(from: Long, to: Long): Long {
        val midnight = calendar(to).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return (minOf(to, midnight + 6 * 3_600_000L) - maxOf(from, midnight)).coerceAtLeast(0)
    }
}

/** Datum als getal, bv. 20261231. */
fun dateOf(clock: Long): Int = calendar(clock).let {
    it.get(Calendar.YEAR) * 10_000 + (it.get(Calendar.MONTH) + 1) * 100 + it.get(Calendar.DAY_OF_MONTH)
}

private fun calendar(clock: Long): Calendar = Calendar.getInstance().apply { timeInMillis = clock }

// ---- Zelftest ----

enum class Check(val mark: String) { OK("✓"), WARNING("!"), UNKNOWN("?") }

/** Beoordeelt een reeks metingen: kloppen eenheid, teken, spanning, temperatuur en capaciteit? */
fun selfTest(
    readings: List<Reading>, seenPositive: Boolean, seenNegative: Boolean,
    signLearned: Boolean, designMah: Int?
): List<Pair<Check, String>> {
    val r = readings.last()
    val result = ArrayList<Pair<Check, String>>()
    val currents = readings.mapNotNull { it.milliAmps }
    if (currents.isEmpty()) {
        result.add(Check.WARNING to "Stroom: je toestel geeft niets door. Vermogen en mAh werken niet.")
    } else {
        val largest = currents.maxOf { abs(it) }
        result.add(
            when {
                largest < 5 -> Check.UNKNOWN to "Eenheid: de stroom is bijna nul. Herhaal met of zonder lader."
                largest > 30_000 -> Check.WARNING to "Eenheid: ${largest.toInt()} mA is onmogelijk. Zet Eenheid op µA."
                !r.plugged && largest < 30 ->
                    Check.WARNING to "Eenheid: ${largest.toInt()} mA met het scherm aan is erg laag. Probeer mA."
                else -> Check.OK to "Eenheid: ${largest.toInt()} mA is aannemelijk."
            }
        )
        val changes = currents.zipWithNext().count { (a, b) -> a != b }
        result.add(
            if (changes >= 2) Check.OK to "Verversing: $changes nieuwe stroomwaarden in ${readings.size} metingen."
            else Check.WARNING to "Verversing: je toestel ververst de stroom traag. Meet liever langer of drie keer."
        )
    }
    result.add(
        when {
            !signLearned -> Check.UNKNOWN to "Teken: nog niet geleerd. Laat de app 5 seconden openstaan zonder lader."
            seenPositive && seenNegative -> Check.OK to "Teken: geleerd uit laden en ontladen."
            else -> Check.UNKNOWN to "Teken: je toestel gaf nog maar één teken door. De app volgt daarom de laadstatus."
        }
    )
    val volts = r.volts
    result.add(
        if (volts != null && volts in 2.8..4.7) Check.OK to "Spanning: aannemelijk voor één lithiumcel."
        else Check.WARNING to "Spanning: ${volts?.toString()?.replace('.', ',') ?: "geen"} V is ongewoon voor een telefoon."
    )
    val temperature = r.temperature
    result.add(
        if (temperature != null && temperature in -10.0..60.0) Check.OK to "Temperatuur: aannemelijk."
        else Check.WARNING to "Temperatuur: geen bruikbare waarde."
    )
    val capacity = r.capacityMah
    result.add(
        when {
            r.remainingMah == null -> Check.WARNING to "Ladingsteller: ontbreekt. Capaciteit en verbruik zijn dan ruwer."
            capacity == null -> Check.UNKNOWN to "Capaciteit: herhaal boven 20 %."
            designMah == null -> Check.UNKNOWN to "Capaciteit: vul bij Instellingen de capaciteit van een nieuwe batterij in."
            capacity / designMah !in 0.3..1.3 ->
                Check.WARNING to "Capaciteit: ${capacity.toInt()} mAh past niet bij $designMah mAh. Doe de capaciteitstest."
            else -> Check.OK to "Capaciteit: ${capacity.toInt()} mAh past bij $designMah mAh."
        }
    )
    return result
}

// ---- Updates ----

/** Buildnummer uit een tag als v1.2.17, of null. */
fun buildNumber(tag: String): Int? =
    Regex("""^v?\d+\.\d+\.(\d+)$""").find(tag.trim())?.groupValues?.get(1)?.toIntOrNull()
