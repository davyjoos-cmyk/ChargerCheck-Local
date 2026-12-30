package be.chargercheck.local

import kotlin.math.abs

enum class UnitMode { AUTO, MICRO, MILLI }
enum class SignMode { AUTO, NORMAL, INVERTED }

/**
 * Zet de ruwe waarde van BATTERY_PROPERTY_CURRENT_NOW om naar mA,
 * met plus = batterij laadt en min = batterij ontlaadt.
 *
 * Eenheid (AUTO): Android schrijft µA voor, maar sommige toestellen geven mA.
 * Een waarde die in mA onmogelijk hoog zou zijn, bewijst dat het µA is.
 *
 * Teken (AUTO): zonder lader ontlaadt de batterij altijd. Is de ruwe waarde dan
 * positief, dan draait dit toestel het teken om. Geeft het toestel nooit een
 * ander teken, dan bepaalt de laadstatus het teken.
 */
class CurrentNormalizer {
    var unitMode = UnitMode.AUTO
    var signMode = SignMode.AUTO

    // Geleerde eigenschappen van het toestel; MainActivity bewaart ze.
    var microDetected = false
    var seenPositive = false
    var seenNegative = false
    var invertedDetected: Boolean? = null

    private var streakSign = 0
    private var streak = 0

    val usesMicro: Boolean
        get() = when (unitMode) {
            UnitMode.AUTO -> microDetected
            UnitMode.MICRO -> true
            UnitMode.MILLI -> false
        }

    fun toMilliAmps(raw: Int, plugged: Boolean, charging: Boolean): Double {
        val limit = if (charging) MAX_CHARGE_MA else MAX_OTHER_MA
        if (abs(raw.toLong()) > limit) microDetected = true

        val milli = if (usesMicro) raw / 1000.0 else raw.toDouble()
        learnSign(milli, plugged)

        return when (signMode) {
            SignMode.NORMAL -> milli
            SignMode.INVERTED -> -milli
            SignMode.AUTO -> autoSign(milli, plugged, charging)
        }
    }

    private fun autoSign(milli: Double, plugged: Boolean, charging: Boolean): Double {
        val inverted = invertedDetected
        return when {
            !plugged -> -abs(milli)
            seenPositive && seenNegative && inverted != null -> if (inverted) -milli else milli
            charging -> abs(milli)
            else -> milli
        }
    }

    private fun learnSign(milli: Double, plugged: Boolean) {
        if (abs(milli) < NOISE_MA) return
        if (milli > 0) seenPositive = true else seenNegative = true

        if (plugged) {
            streak = 0
            return
        }
        // Pas na enkele gelijke metingen: vlak na het uittrekken kan de stroom nog oud zijn.
        val sign = if (milli > 0) 1 else -1
        streak = if (sign == streakSign) streak + 1 else 1
        streakSign = sign
        if (streak >= STABLE_SAMPLES) invertedDetected = sign > 0
    }

    private companion object {
        const val MAX_CHARGE_MA = 30_000L
        const val MAX_OTHER_MA = 10_000L
        const val NOISE_MA = 20.0
        const val STABLE_SAMPLES = 5
    }
}
