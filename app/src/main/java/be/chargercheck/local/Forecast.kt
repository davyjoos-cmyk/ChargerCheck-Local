package be.chargercheck.local

import java.util.Calendar

// Hoe lang gaat de batterij mee, en hoe verandert ze? Geen Android-afhankelijkheden.

/** De lopende ontlading. [exact]: het loskoppelen zelf is gezien, niet pas een later moment. */
data class Discharge(
    val start: Long, val startLevel: Int, val exact: Boolean, val onMs: Long = 0, val offMs: Long = 0
) {
    fun percentPerHour(now: Long, level: Int): Double? {
        val hours = (now - start) / Session.HOUR_MS
        val used = startLevel - level
        return if (hours >= 0.5 && used >= 3) used / hours else null
    }
}

/** Volgende toestand van de ontlading na een meting; null zolang er een lader aanhangt. */
fun nextDischarge(current: Discharge?, plugged: Boolean, wasPlugged: Boolean, now: Long, level: Int): Discharge? = when {
    plugged || level < 0 -> null
    // Gestegen niveau: er is intussen ongezien geladen.
    current == null || level > current.startLevel -> Discharge(now, level, wasPlugged)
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

/** Laatste nacht tegenover de mediaan van de nachten ervoor, in mA. */
fun nightComparison(days: List<Day>): Pair<Double, Double>? {
    val nights = days.filter { it.nightMs >= 3 * Session.HOUR_MS }.sortedByDescending { it.date }
        .map { it.nightMah / (it.nightMs / Session.HOUR_MS) }
    if (nights.size < 4) return null
    val before = nights.drop(1).take(14).sorted()
    return nights[0] to before[before.size / 2]
}
