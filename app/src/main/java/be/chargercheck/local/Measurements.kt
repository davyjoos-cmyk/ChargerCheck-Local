package be.chargercheck.local

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

// Rekenlogica zonder Android-afhankelijkheden.

/** Eén meting. [at] loopt monotoon (voor tijdsverschillen), [clock] is de kloktijd. */
data class Reading(
    val at: Long,
    val clock: Long,
    val status: Int = -1,
    val plug: Int = 0,
    val charging: Boolean = false,
    val full: Boolean = false,
    val level: Int = -1,
    val volts: Double? = null,
    val milliAmps: Double? = null,
    val raw: Int? = null,
    val temperature: Double? = null,
    val health: Int = -1,
    val technology: String? = null,
    val cycles: Int? = null,
    val remainingMah: Double? = null,
    val maxInputAmps: Double? = null,
    val maxInputVolts: Double? = null,
    val systemTimeToFullMs: Long? = null,
    val systemTimeLeftMs: Long? = null,
    val thermalStatus: Int? = null,
    val screenOn: Boolean? = null,
    val sound: Sound? = null,
    /** De 3D-beelden stonden op het scherm en verbruikten zelf stroom. */
    val styled: Boolean = false
) {
    val plugged: Boolean get() = plug != 0
    val watts: Double? get() = if (volts != null && milliAmps != null) volts * milliAmps / 1000 else null

    /** Volle capaciteit uit de ladingsteller. Onder 20 % is de afrondingsfout te groot. */
    val capacityMah: Double?
        get() = if (remainingMah != null && level >= 20) remainingMah * 100 / level else null
}

/** Speelt er geluid, en langs waar? */
enum class Sound { SILENT, DEVICE, BLUETOOTH }

/** Een laadbeurt, van aansluiten tot uittrekken. */
class Session(val start: Long, val startLevel: Int) {
    var end = start
    var endLevel = startLevel
    var plug = 0
    var mah = 0.0
    var wh = 0.0
    var chargeMs = 0L
    var idleMs = 0L
    var idleMaMs = 0.0
    var maxWatts = 0.0
    var maxTemperature: Double? = null
    var fullAt: Long? = null
    val curveMs = LongArray(101)
    val curveWattMs = DoubleArray(101)
    val curveTempMs = DoubleArray(101)

    var maxWattsAt = 0L
    var maxWattsLevel = -1
    var inputAmps: Double? = null
    var inputVolts: Double? = null

    /** Gekoppelde lader; [chargerConfirmed] is false zolang het een gok van de app is. */
    var chargerId: String? = null
    var chargerConfirmed = false

    /** Batterijniveau waarop het toestel vermoedelijk door warmte begon af te remmen. */
    var throttledAtLevel: Int? = null
    var smoothWatts = 0.0
    var peakWatts = 0.0

    var series = Series()

    // Vermogen met het scherm aan en uit, onder 75 % en zonder de opbouw van de eerste minuut.
    val screenOn = ScreenPart()
    val screenOff = ScreenPart()

    /** Tijd met de 3D-beelden op het scherm. */
    var styledMs = 0L

    /** Tijd per soort geluid, in de volgorde van [Sound]. */
    val soundMs = LongArray(3)
    val playedMs: Long get() = soundMs[Sound.DEVICE.ordinal] + soundMs[Sound.BLUETOOTH.ordinal]

    /** Stand van de ladingsteller van het toestel, in mAh. */
    var startCounter: Double? = null
    var endCounter: Double? = null

    /** Volle capaciteit volgens de teller op het einde van de beurt. */
    val counterCapacity: Double?
        get() = endCounter?.let { if (endLevel >= 20) it * 100 / endLevel else null }

    val averageWatts: Double get() = if (chargeMs > 0) wh * HOUR_MS / chargeMs else 0.0
    val idleMilliAmps: Double? get() = if (idleMs > 0) idleMaMs / idleMs else null

    /** Gemiddeld vermogen bij dit batterijpercentage, of null zonder meting. */
    fun curveAt(level: Int): Double? =
        if (curveMs[level] > 0) curveWattMs[level] / curveMs[level] else null

    fun temperatureAt(level: Int): Double? =
        if (curveMs[level] > 0 && curveTempMs[level] > 0) curveTempMs[level] / curveMs[level] else null

    /** Aandeel van de tijd dat echt gemeten is; laag als de app tussendoor stilstond. */
    val coverage: Double
        get() = (chargeMs + idleMs).toDouble() / (end - start).coerceAtLeast(1)

    companion object {
        const val HOUR_MS = 3_600_000.0
    }
}

class ScreenPart(var ms: Long = 0, var wattMs: Double = 0.0, var levelMs: Double = 0.0) {
    val watts: Double get() = if (ms > 0) wattMs / ms else 0.0
    val level: Double get() = if (ms > 0) levelMs / ms else 0.0

    fun add(dt: Long, watt: Double, atLevel: Int) {
        ms += dt
        wattMs += watt * dt
        levelMs += atLevel.toDouble() * dt
    }
}

/** Tijdsverloop van een laadbeurt. Wordt het te lang, dan halveert de resolutie. */
class Series(var stepMs: Long = 10_000) {
    val offsets = ArrayList<Long>()
    val watts = ArrayList<Double>()
    val levels = ArrayList<Int>()
    val temperatures = ArrayList<Double>()
    val size: Int get() = offsets.size

    fun add(offset: Long, watt: Double, level: Int, temperature: Double?) {
        if (size > 0 && offset - offsets.last() < stepMs) return
        offsets.add(offset)
        watts.add(watt)
        levels.add(level)
        temperatures.add(temperature ?: Double.NaN)
        if (size > MAX_POINTS) thin()
    }

    private fun thin() {
        for (list in listOf(offsets, watts, levels, temperatures)) {
            for (i in list.lastIndex downTo 0) if (i % 2 == 1) list.removeAt(i)
        }
        stepMs *= 2
    }

    private companion object {
        const val MAX_POINTS = 240
    }
}

/** Voegt metingen samen tot laadbeurten. [add] geeft een beurt terug zodra die is afgelopen. */
class SessionTracker {
    var current: Session? = null
    private var last: Reading? = null
    private var unpluggedAt: Long? = null

    fun add(r: Reading): Session? {
        var finished: Session? = null
        current?.let {
            if (r.clock - it.end > MAX_PAUSE_MS) finished = close()
        }

        if (r.plugged) {
            unpluggedAt = null
            val session = current ?: Session(r.clock, r.level).also { current = it }
            last?.let { if (it.plugged) integrate(session, it, r) }
            session.end = r.clock
            session.endLevel = r.level
            session.plug = r.plug
            if (session.startCounter == null && session.end == session.start) session.startCounter = r.remainingMah
            session.endCounter = r.remainingMah ?: session.endCounter
            r.watts?.let { session.series.add(r.clock - session.start, it, r.level, r.temperature) }
            r.maxInputAmps?.let { session.inputAmps = maxOf(session.inputAmps ?: it, it) }
            r.maxInputVolts?.let { session.inputVolts = maxOf(session.inputVolts ?: it, it) }
            if (r.full && session.fullAt == null) session.fullAt = r.clock
            r.temperature?.let { t ->
                session.maxTemperature = maxOf(session.maxTemperature ?: t, t)
            }
        } else if (current != null) {
            // Een korte onderbreking (los contact) breekt de laadbeurt niet af.
            val since = unpluggedAt ?: r.at.also { unpluggedAt = it }
            if (r.at - since >= UNPLUG_MS) finished = close()
        }
        last = r
        return finished
    }

    private fun integrate(s: Session, a: Reading, b: Reading) {
        val dt = b.at - a.at
        if (dt <= 0 || dt > MAX_STEP_MS) return
        b.sound?.let { s.soundMs[it.ordinal] += dt }
        if (b.styled) s.styledMs += dt
        val ma = mean(a.milliAmps, b.milliAmps) ?: return
        val watts = mean(a.watts, b.watts) ?: return
        if (b.full) {
            s.idleMs += dt
            s.idleMaMs += ma * dt
            return
        }
        s.chargeMs += dt
        s.mah += ma * dt / Session.HOUR_MS
        s.wh += watts * dt / Session.HOUR_MS
        if ((b.watts ?: 0.0) > s.maxWatts) {
            s.maxWatts = b.watts ?: 0.0
            s.maxWattsAt = b.clock
            s.maxWattsLevel = b.level
        }
        detectThrottling(s, watts, dt, b)
        if (s.chargeMs > 60_000 && b.level in 0..75 && a.screenOn == b.screenOn && !a.styled && !b.styled) {
            when (b.screenOn) {
                true -> s.screenOn.add(dt, watts, b.level)
                false -> s.screenOff.add(dt, watts, b.level)
                null -> Unit
            }
        }
        if (b.level in 0..100) {
            s.curveMs[b.level] += dt
            s.curveWattMs[b.level] += watts * dt
            b.temperature?.let { s.curveTempMs[b.level] += it * dt }
        }
    }

    /** Onder 75 % hoort het vermogen niet sterk te zakken; gebeurt dat bij een warme batterij, dan remt het toestel af. */
    private fun detectThrottling(s: Session, watts: Double, dt: Long, r: Reading) {
        s.smoothWatts += (watts - s.smoothWatts) * minOf(1.0, dt / 60_000.0)
        if (s.chargeMs < 120_000 || r.level >= 75) return
        s.peakWatts = maxOf(s.peakWatts, s.smoothWatts)
        if (s.throttledAtLevel == null && s.peakWatts > 5 && s.smoothWatts < s.peakWatts * 0.7 &&
            (r.temperature ?: 0.0) >= 39
        ) {
            s.throttledAtLevel = r.level
        }
    }

    private fun mean(a: Double?, b: Double?): Double? = if (a != null && b != null) (a + b) / 2 else null

    private fun close(): Session? {
        val s = current
        current = null
        unpluggedAt = null
        return s?.takeIf { it.chargeMs + it.idleMs >= MIN_SESSION_MS }
    }

    private companion object {
        const val MAX_PAUSE_MS = 120_000L
        const val MAX_STEP_MS = 20_000L
        const val UNPLUG_MS = 5_000L
        const val MIN_SESSION_MS = 60_000L
    }
}

/** Herkent een los contact: herhaald loskoppelen, of korte dips die zich meteen herstellen. */
class StabilityDetector {
    private val disconnects = ArrayDeque<Long>()
    private val dips = ArrayDeque<Long>()
    private val recent = ArrayDeque<Double>()
    private var dipStart: Long? = null
    var totalDips = 0
        private set

    fun onDisconnect(at: Long) {
        disconnects.addLast(at)
    }

    fun reset() {
        disconnects.clear()
        dips.clear()
        recent.clear()
        dipStart = null
    }

    fun add(r: Reading) {
        val watts = r.watts
        if (!r.charging || watts == null) {
            recent.clear()
            dipStart = null
            return
        }
        val baseline = if (recent.size >= 5) recent.sorted()[recent.size / 2] else null
        if (baseline != null && baseline > 2 && watts < baseline / 2) {
            val since = dipStart ?: r.at.also { dipStart = it }
            if (r.at - since > DIP_MS) { // geen dip maar een nieuw, lager laadniveau
                recent.clear()
                dipStart = null
            }
            return
        }
        if (dipStart != null) {
            dips.addLast(r.at)
            totalDips++
            dipStart = null
        }
        recent.addLast(watts)
        if (recent.size > 10) recent.removeFirst()
    }

    fun isUnstable(now: Long): Boolean {
        while (disconnects.isNotEmpty() && now - disconnects.first() > WINDOW_MS) disconnects.removeFirst()
        while (dips.isNotEmpty() && now - dips.first() > WINDOW_MS) dips.removeFirst()
        return disconnects.size >= 3 || dips.size >= 3
    }

    private companion object {
        const val DIP_MS = 5_000L
        const val WINDOW_MS = 60_000L
    }
}

data class Stats(
    val milliAmps: Double,
    val watts: Double,
    val maxWatts: Double,
    val volts: Double,
    val spreadPercent: Double,
    val dips: Int,
    val level: Int,
    val temperature: Double?,
    val startTemperature: Double? = null,
    /** Temperatuur per volle minuut, voor de afkoeltest. */
    val minuteTemperatures: List<Double> = emptyList()
)

/** Middelt herhaalde metingen; de schommeling is dan die tussen de metingen onderling. */
fun averageStats(all: List<Stats>): Stats {
    if (all.size == 1) return all[0]
    val watts = all.map { it.watts }
    val average = watts.average()
    return all.last().copy(
        milliAmps = all.map { it.milliAmps }.average(),
        watts = average,
        maxWatts = all.maxOf { it.maxWatts },
        volts = all.map { it.volts }.average(),
        spreadPercent = if (abs(average) > 0.1) {
            (watts.maxOrNull()!! - watts.minOrNull()!!) / abs(average) * 100
        } else {
            0.0
        },
        dips = all.sumOf { it.dips },
        startTemperature = all.first().startTemperature
    )
}

/** Is het vermogen vlak? Kijkt naar de laatste 12 s: weinig spreiding en geen duidelijke stijging of daling. */
fun isSteady(readings: List<Reading>): Boolean {
    val now = readings.lastOrNull()?.at ?: return false
    val window = readings.takeLastWhile { now - it.at <= 12_000 }
    if (window.size < 3 || now - window.first().at < 8_000) return false
    val watts = window.map { it.watts ?: return false }
    val average = watts.average()
    if (abs(average) < 0.5) return false
    val spread = (watts.maxOrNull()!! - watts.minOrNull()!!) / abs(average)
    val half = watts.size / 2
    val drift = abs(watts.takeLast(half).average() - watts.take(half).average()) / abs(average)
    return spread < 0.08 && drift < 0.03
}

/**
 * Meting van vaste duur. Begint na een korte aanloop, of met [waitSteady] pas als het vermogen vlak is:
 * snelladers bouwen het in tientallen seconden op. Met [needScreenOff] telt enkel de tijd met het scherm uit.
 */
class MeasureRun(
    private val durationMs: Long,
    private val needPlugged: Boolean,
    private val waitSteady: Boolean = false,
    private val needScreenOff: Boolean = false
) {
    enum class State { RUNNING, DONE, FAILED }
    enum class Stage { SCREEN, SETTLING, MEASURING }

    private val samples = ArrayList<Reading>()
    private val lead = ArrayList<Reading>()
    private var stability = StabilityDetector()
    private var measuringSince: Long? = null
    private var now = 0L
    var state = State.RUNNING
        private set
    var stage = Stage.SETTLING
        private set

    val totalMs: Long get() = durationMs
    val elapsedMs: Long get() = measuringSince?.let { now - it } ?: 0

    fun add(r: Reading) {
        if (state != State.RUNNING) return
        now = r.at
        if (r.plugged != needPlugged || r.watts == null) {
            state = State.FAILED
            return
        }
        if (needScreenOff && r.screenOn == true) {
            // Scherm (weer) aan: opnieuw beginnen, want het vermogen verandert mee.
            stage = Stage.SCREEN
            lead.clear()
            samples.clear()
            stability = StabilityDetector()
            measuringSince = null
            return
        }
        val since = measuringSince
        if (since == null) {
            lead.add(r)
            val waited = now - lead.first().at
            val ready = if (waitSteady) (waited >= MIN_SETTLE_MS && isSteady(lead)) || waited >= MAX_SETTLE_MS
            else waited >= WARMUP_MS
            stage = Stage.SETTLING
            if (!ready) return
            measuringSince = now
            stage = Stage.MEASURING
        }
        samples.add(r)
        stability.add(r)
        if (elapsedMs >= durationMs) state = State.DONE
    }

    fun stats(): Stats {
        val watts = samples.map { it.watts ?: 0.0 }
        val average = watts.average()
        val deviation = sqrt(watts.map { (it - average).pow(2) }.average())
        return Stats(
            milliAmps = samples.map { it.milliAmps ?: 0.0 }.average(),
            watts = average,
            maxWatts = watts.maxOrNull() ?: 0.0,
            volts = samples.map { it.volts ?: 0.0 }.average(),
            spreadPercent = if (abs(average) > 0.1) deviation / abs(average) * 100 else 0.0,
            dips = stability.totalDips,
            level = samples.last().level,
            temperature = samples.last().temperature,
            startTemperature = samples.first().temperature,
            minuteTemperatures = samples.groupBy { (it.at - samples.first().at) / 60_000 }
                .toSortedMap().values.mapNotNull { it.first().temperature }
        )
    }

    private companion object {
        const val WARMUP_MS = 5_000L
        const val MIN_SETTLE_MS = 12_000L
        const val MAX_SETTLE_MS = 90_000L
    }
}

/** Aangesloten, maar de batterij loopt al minstens 10 s leeg. */
fun isChargerTooWeak(history: List<Reading>): Boolean {
    val now = history.lastOrNull()?.at ?: return false
    val window = history.takeLastWhile { now - it.at <= 15_000 && it.plugged && !it.full }
    if (window.size < 3 || now - window.first().at < 10_000) return false
    val values = window.mapNotNull { it.milliAmps }
    return values.isNotEmpty() && values.average() < -50
}

/** Ronde aswaarden die het bereik omvatten, met nul erbij. */
fun axisTicks(min: Double, max: Double, count: Int = 4): List<Double> {
    val low = minOf(0.0, min)
    val high = maxOf(0.0, max).let { if (it - low < 1e-9) low + 1 else it }
    val rough = (high - low) / count
    val magnitude = 10.0.pow(floor(log10(rough)))
    val step = listOf(1.0, 2.0, 5.0, 10.0).first { it * magnitude >= rough - 1e-9 } * magnitude
    val first = floor(low / step + 1e-9).toInt()
    val last = ceil(high / step - 1e-9).toInt()
    return (first..last).map { it * step }
}
