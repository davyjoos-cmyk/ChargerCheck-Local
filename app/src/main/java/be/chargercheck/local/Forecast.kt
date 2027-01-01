package be.chargercheck.local

import java.util.Calendar

// Hoe lang gaat de batterij mee, en hoe verandert ze? Geen Android-afhankelijkheden.

/** De lopende ontlading. [exact]: het loskoppelen zelf is gezien, niet pas een later moment. */
data class Discharge(
    val start: Long, val startLevel: Int, val exact: Boolean, val onMs: Long = 0, val offMs: Long = 0,
    val startMah: Double? = null
) {
    fun percentPerHour(now: Long, level: Int): Double? {
        val hours = (now - start) / Session.HOUR_MS
        val used = startLevel - level
        return if (hours >= 0.5 && used >= 3) used / hours else null
    }
}

/** Volgende toestand van de ontlading na een meting; null zolang er een lader aanhangt. */
fun nextDischarge(
    current: Discharge?, plugged: Boolean, wasPlugged: Boolean, now: Long, level: Int, mah: Double? = null
): Discharge? = when {
    plugged || level < 0 -> null
    // Gestegen niveau: er is intussen ongezien geladen.
    current == null || level > current.startLevel -> Discharge(now, level, wasPlugged, startMah = mah)
    else -> current
}

data class RuntimeEstimate(val label: String, val percentPerHour: Double, val confidence: Confidence) {
    fun msLeft(level: Int): Long = (level / percentPerHour * Session.HOUR_MS).toLong()
}

/** Verbruik in mA van de laatste vijf minuten, of null met minder dan 20 seconden aan metingen. */
fun currentDrain(history: List<Reading>): Double? {
    val now = history.lastOrNull()?.at ?: return null
    val recent = history.takeLastWhile { !it.plugged && now - it.at <= 300_000 }
    if (recent.isEmpty() || now - recent.first().at < 20_000) return null
    val average = -(recent.mapNotNull { it.milliAmps }.takeIf { it.isNotEmpty() } ?: return null).average()
    return average.takeIf { it > 5 }
}

/** Schattingen van de resterende tijd, de meest bruikbare eerst. */
fun runtimes(
    level: Int, now: Long, discharge: Discharge?, days: List<Day>, drainMa: Double?, capacityMah: Double?
): List<RuntimeEstimate> {
    val result = ArrayList<RuntimeEstimate>()
    discharge?.percentPerHour(now, level)?.let {
        val hours = (now - discharge.start) / Session.HOUR_MS
        result.add(RuntimeEstimate(
            if (discharge.exact) "Zoals sinds het loskoppelen" else "Zoals sinds de eerste meting", it,
            if (hours >= 3) Confidence.HIGH else Confidence.MEDIUM
        ))
    }
    if (capacityMah != null) {
        val ms = days.sumOf { it.onMs + it.offMs }
        val mah = days.sumOf { it.onMah + it.offMah }
        if (ms >= 6 * Session.HOUR_MS && mah > 0) {
            result.add(RuntimeEstimate("Zoals je gemiddelde dag", mah / (ms / Session.HOUR_MS) * 100 / capacityMah, Confidence.MEDIUM))
        }
        drainMa?.let { result.add(RuntimeEstimate("Zoals de laatste minuten", it * 100 / capacityMah, Confidence.LOW)) }
        val onMs = days.sumOf { it.onMs }
        val onMah = days.sumOf { it.onMah }
        if (onMs >= Session.HOUR_MS && onMah > 0) {
            result.add(RuntimeEstimate("Met het scherm voortdurend aan", onMah / (onMs / Session.HOUR_MS) * 100 / capacityMah, Confidence.MEDIUM))
        }
    }
    return result
}

/** Eerstvolgende 23 uur of 7 uur dat minstens een uur weg is. */
fun nextCheckpoint(now: Long): Long {
    val time = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    do {
        time.add(Calendar.HOUR_OF_DAY, 1)
    } while (time.timeInMillis - now < 3_600_000 || time.get(Calendar.HOUR_OF_DAY) !in listOf(7, 23))
    return time.timeInMillis
}

// ---- Capaciteit en slijtage ----

/** Capaciteit uit een lange beurt die niet tot vol hoefde te lopen; ongeveer 3 % nauwkeurig. */
fun partialCapacity(s: Session): Double? {
    val gained = s.endLevel - s.startLevel
    if (s.startLevel < 0 || gained < 40 || s.mah <= 0 || s.coverage < 0.95) return null
    return s.mah * 100 / gained
}

data class Wear(val percentPerMonth: Double, val nowMah: Double, val monthsTo80: Double?, val points: Int)

/** Rechte lijn door de capaciteiten; pas zinvol met 6 punten over minstens 60 dagen. */
fun wear(points: List<Pair<Long, Double>>, designMah: Int): Wear? {
    if (points.size < 6) return null
    val month = 30.0 * 86_400_000
    val first = points.minOf { it.first }
    val xs = points.map { (it.first - first) / month }
    if (xs.maxOrNull()!! < 2) return null
    val ys = points.map { it.second * 100 / designMah }
    val meanX = xs.average()
    val meanY = ys.average()
    val slope = xs.indices.sumOf { (xs[it] - meanX) * (ys[it] - meanY) } / xs.sumOf { (it - meanX) * (it - meanX) }
    val now = meanY + slope * (xs.maxOrNull()!! - meanX)
    val months = if (slope < -0.05 && now > 80) (now - 80) / -slope else null
    return Wear(slope, now * designMah / 100, months, points.size)
}

/** Volledige laadcycli: opgetelde lading gedeeld door de capaciteit. */
fun equivalentCycles(sessions: List<Session>, capacityMah: Double): Double =
    sessions.sumOf { maxOf(it.mah, 0.0) } / capacityMah

// ---- Laden ----

/** Gemiddeld vermogen per tiental procenten, alleen waar genoeg gemeten is. */
fun chargeZones(sessions: List<Session>): List<Pair<Int, Double>> = (0 until 100 step 10).mapNotNull { from ->
    val levels = from until from + 10
    val ms = sessions.sumOf { s -> levels.sumOf { s.curveMs[it] } }
    val seen = levels.count { level -> sessions.any { it.curveMs[level] > 0 } }
    if (seen < 5) null else from to sessions.sumOf { s -> levels.sumOf { s.curveWattMs[it] } } / ms
}

/** Tijd van 20 naar 80 %, gemeten in beurten die dat stuk helemaal bevatten. */
fun time20to80(sessions: List<Session>): Long? {
    val full = sessions.filter { it.startLevel in 0..20 && it.endLevel >= 80 && (20 until 80).all { l -> it.curveMs[l] > 0 } }
        .map { s -> (20 until 80).sumOf { s.curveMs[it] } }.sorted()
    return full.getOrNull(full.size / 2)
}

/** Gemiddeld vermogen onder 70 % per lader, snelste eerst: lader, watt en aantal beurten. */
fun chargerRanking(sessions: List<Session>): List<Triple<String, Double, Int>> =
    sessions.filter { it.chargerId != null }.groupBy { it.chargerId!! }.mapNotNull { (id, group) ->
        val ms = group.sumOf { s -> (0 until 70).sumOf { s.curveMs[it] } }
        if (ms < 300_000) null
        else Triple(id, group.sumOf { s -> (0 until 70).sumOf { s.curveWattMs[it] } } / ms, group.size)
    }.sortedByDescending { it.second }

// ---- Verbruik ----

/** Gemiddeld verbruik in mA over een periode van datums, of null met minder dan 12 uur gegevens. */
fun averageUse(days: List<Day>, fromDate: Int, untilDate: Int): Double? {
    val period = days.filter { it.date in fromDate..untilDate }
    val ms = period.sumOf { it.onMs + it.offMs }
    if (ms < 12 * Session.HOUR_MS) return null
    return period.sumOf { it.onMah + it.offMah } / (ms / Session.HOUR_MS)
}

/** Laatste nacht tegenover de mediaan van gelijkaardige nachten ervoor, in mA. [normal] is null met minder dan 3. */
class NightComparison(val last: Double, val normal: Double?, val withSound: Boolean?) {
    val restless: Boolean get() = normal != null && last > normal * 1.5 && last - normal > 15
}

/** Nachten met geluid worden alleen met nachten met geluid vergeleken, en stille met stille. */
fun nightComparison(days: List<Day>): NightComparison? {
    val nights = days.filter { it.nightMs >= 3 * Session.HOUR_MS }.sortedByDescending { it.date }
    val last = nights.firstOrNull() ?: return null
    fun rate(d: Day) = d.nightMah / (d.nightMs / Session.HOUR_MS)
    val before = nights.drop(1).filter { it.nightWithSound == last.nightWithSound }.take(14).map(::rate).sorted()
    return NightComparison(rate(last), if (before.size < 3) null else before[before.size / 2], last.nightWithSound)
}

// ---- Ontladingen ----

/** Een afgeronde ontlading, van loskoppelen tot aansluiten. */
class DischargeRecord(
    val start: Long, val end: Long, val startLevel: Int, val endLevel: Int,
    val mah: Double?, val onMs: Long, val offMs: Long
) {
    val used: Int get() = startLevel - endLevel

    /** Capaciteit volgens de ladingsteller, uit een ontlading van minstens 40 %. */
    val capacity: Double? get() = if (used >= 40 && mah != null && mah > 0) mah * 100 / used else null
}

/** Sluit de ontlading af; te korte ontladingen zeggen niets. */
fun finishDischarge(d: Discharge, now: Long, level: Int, mah: Double?): DischargeRecord? {
    if (!d.exact || d.startLevel - level < 5) return null
    val used = if (d.startMah != null && mah != null) (d.startMah - mah).takeIf { it > 0 } else null
    return DischargeRecord(d.start, now, d.startLevel, level, used, d.onMs, d.offMs)
}

/** Het percentage zakt in één keer 3 punten of meer: de batterij houdt haar spanning niet. */
fun isJump(from: Int, to: Int, ms: Long): Boolean = from in 1..100 && to >= 0 && from - to >= 3 && ms < 180_000

// ---- Conclusies ----

data class Comparison(val first: Double, val second: Double, val confidence: Confidence)

/** Laadvermogen met het scherm aan en uit binnen één beurt, bij een vergelijkbaar batterijniveau. */
fun screenEffect(s: Session): Pair<Double, Double>? {
    if (s.screenOn.ms < 60_000 || s.screenOff.ms < 60_000) return null
    if (kotlin.math.abs(s.screenOn.level - s.screenOff.level) > 15) return null
    return s.screenOn.watts to s.screenOff.watts
}

fun screenEffect(sessions: List<Session>): Comparison? {
    val pairs = sessions.mapNotNull(::screenEffect).take(20)
    if (pairs.isEmpty()) return null
    val confidence = when {
        pairs.size >= 6 -> Confidence.HIGH
        pairs.size >= 3 -> Confidence.MEDIUM
        else -> Confidence.LOW
    }
    return Comparison(pairs.map { it.first }.average(), pairs.map { it.second }.average(), confidence)
}

/** Verbruik in mA op wifi en op mobiel netwerk, minstens 2 uur van elk. */
fun networkUse(days: List<Day>, screenOn: Boolean): Comparison? {
    fun rate(network: Network): Pair<Double, Double>? {
        val i = netIndex(network, screenOn)!!
        val hours = days.sumOf { it.netMs[i] } / Session.HOUR_MS
        return if (hours < 2) null else days.sumOf { it.netMah[i] } / hours to hours
    }
    val wifi = rate(Network.WIFI) ?: return null
    val mobile = rate(Network.MOBILE) ?: return null
    return Comparison(wifi.first, mobile.first, confidenceOf(minOf(wifi.second, mobile.second)))
}

/** Verbruik in mA met het scherm uit, stil en met geluid, minstens 2 uur van elk. */
fun soundUse(days: List<Day>, vararg kinds: Sound = arrayOf(Sound.DEVICE, Sound.BLUETOOTH)): Comparison? {
    fun rate(vararg of: Sound): Pair<Double, Double>? {
        val hours = days.sumOf { d -> of.sumOf { d.soundMs[it.ordinal] } } / Session.HOUR_MS
        return if (hours < 2) null else days.sumOf { d -> of.sumOf { d.soundMah[it.ordinal] } } / hours to hours
    }
    val silent = rate(Sound.SILENT) ?: return null
    val playing = rate(*kinds) ?: return null
    return Comparison(silent.first, playing.first, confidenceOf(minOf(silent.second, playing.second)))
}

/** Verbruik in mA met het scherm aan, zonder en met de 3D-beelden, minstens een half uur van elk. */
fun styleUse(days: List<Day>): Comparison? {
    val hours = (0..1).map { i -> days.sumOf { it.styleMs[i] } / Session.HOUR_MS }
    if (hours.any { it < 0.5 }) return null
    val rate = (0..1).map { i -> days.sumOf { it.styleMah[i] } / hours[i] }
    return Comparison(rate[0], rate[1], confidenceOf(hours.minOrNull()!! * 4))
}

private fun confidenceOf(hours: Double) =
    if (hours >= 40) Confidence.HIGH else if (hours >= 12) Confidence.MEDIUM else Confidence.LOW

/** Punten voor de slijtagelijn, uit één soort bron: bronnen mengen geeft sprongen die geen slijtage zijn. */
fun wearPoints(sessions: List<Session>, designMah: Int): List<Pair<Long, Double>> {
    fun points(source: (Session) -> Double?) = sessions
        .mapNotNull { s -> source(s)?.let { s.start to it } }.filter { it.second / designMah in 0.3..1.3 }
    val counter = points { it.counterCapacity }
    return if (counter.size >= 6) counter else points { measuredCapacity(it) ?: partialCapacity(it) }
}

class Advice(val title: String, val text: String)

/** [percentPerHour] is het gemiddelde verbruik met de huidige batterij. */
fun replacementAdvice(
    capacityPercent: Double, confidence: Confidence, cycles: Int?, percentPerHour: Double?, jumps: Int
): Advice {
    val title = when {
        capacityPercent < 90 && jumps >= 2 || capacityPercent < 70 -> "Vervangen aangeraden"
        capacityPercent < 80 -> "Vervangen loont"
        jumps >= 2 -> "Laat de batterij nakijken"
        capacityPercent < 87 -> "Nog niet nodig, hou in de gaten"
        else -> "Niet nodig"
    }
    val lines = ArrayList<String>()
    lines.add("Je batterij houdt nog ongeveer ${capacityPercent.toInt()} % van haar oorspronkelijke lading vast.")
    if (cycles != null) lines.add("Het toestel telt $cycles laadcycli.")
    if (jumps > 0) lines.add("Het percentage maakte de laatste 30 dagen $jumps keer een plotse sprong. Dat wijst op slijtage.")
    if (percentPerHour != null && percentPerHour > 0.2) {
        val now = 100 / percentPerHour
        val fresh = now * 100 / capacityPercent
        if (fresh - now >= 0.5) {
            lines.add(
                "Van vol tot leeg haal je nu ongeveer ${now.toInt()} uur. Met een nieuwe batterij wordt dat ongeveer " +
                    "${fresh.toInt()} uur, bij hetzelfde gebruik."
            )
        }
    }
    if (confidence == Confidence.LOW) {
        lines.add("De capaciteit is nog onzeker. Laad een keer van onder 25 % tot vol voor je beslist.")
    }
    return Advice(title, lines.joinToString("\n\n"))
}

/** Verwacht verloop van het batterijniveau: minuten vanaf nu en percentage, tot vol of leeg. */
fun Predictor.path(level: Int, wattsNow: Double): List<Pair<Double, Double>> =
    listOf(0.0 to level.toDouble()) + (level + 1..100).mapNotNull { target ->
        timeTo(level, target, wattsNow)?.let { it / 60_000.0 to target.toDouble() }
    }

/** Gemiddeld vermogen per batterijpercentage over meerdere beurten. */
fun averageCurve(sessions: List<Session>): Map<Int, Double> = (0..100).mapNotNull { level ->
    val ms = sessions.sumOf { it.curveMs[level] }
    if (ms < 10_000) null else level to sessions.sumOf { it.curveWattMs[level] } / ms
}.toMap()
