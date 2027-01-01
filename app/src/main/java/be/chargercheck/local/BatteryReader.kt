package be.chargercheck.local

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import java.io.File

/** Leest de batterijstatus uit en onthoudt wat over dit toestel geleerd is. */
class BatteryReader(private val context: Context, private val prefs: SharedPreferences) {

    val normalizer = CurrentNormalizer()
    private val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val soundWatch = SoundWatch(context)
    private val sysfsCycles: Int? by lazy { readSysfsCycles() }

    /** Capaciteit van een nieuwe batterij: zelf ingevuld, of zoals het toestel die opgeeft. */
    var designMah: Int?
        get() = prefs.getInt("designMah", 0).takeIf { it > 0 } ?: systemDesignMah
        set(value) = prefs.edit().putInt("designMah", value ?: 0).apply()

    private val systemDesignMah: Int? by lazy { readSystemDesignMah() }

    init {
        normalizer.unitMode = UnitMode.values().getOrElse(prefs.getInt("unitMode", 0)) { UnitMode.AUTO }
        normalizer.signMode = SignMode.values().getOrElse(prefs.getInt("signMode", 0)) { SignMode.AUTO }
        normalizer.microDetected = prefs.getBoolean("micro", false)
        normalizer.seenPositive = prefs.getBoolean("positive", false)
        normalizer.seenNegative = prefs.getBoolean("negative", false)
        if (prefs.contains("inverted")) {
            normalizer.invertedDetected = prefs.getBoolean("inverted", false)
        }
    }

    fun save() {
        val editor = prefs.edit()
            .putInt("unitMode", normalizer.unitMode.ordinal)
            .putInt("signMode", normalizer.signMode.ordinal)
            .putBoolean("micro", normalizer.microDetected)
            .putBoolean("positive", normalizer.seenPositive)
            .putBoolean("negative", normalizer.seenNegative)
        normalizer.invertedDetected?.let { editor.putBoolean("inverted", it) }
        editor.apply()
    }

    fun read(): Reading? {
        // Sticky broadcast: zonder receiver krijg je meteen de laatste batterijstatus.
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null

        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plug = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING
        val levelRaw = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val level = if (levelRaw >= 0 && scale > 0) levelRaw * 100 / scale else -1
        val raw = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            .takeIf { it != Int.MIN_VALUE }

        return Reading(
            at = SystemClock.elapsedRealtime(),
            clock = System.currentTimeMillis(),
            status = status,
            plug = plug,
            charging = charging,
            full = status == BatteryManager.BATTERY_STATUS_FULL || (level == 100 && plug != 0 && !charging),
            level = level,
            volts = battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0).takeIf { it > 0 }?.let { it / 1000.0 },
            milliAmps = raw?.let { normalizer.toMilliAmps(it, plug != 0, charging) },
            raw = raw,
            temperature = if (battery.hasExtra(BatteryManager.EXTRA_TEMPERATURE)) {
                battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
            } else {
                null
            },
            health = battery.getIntExtra(BatteryManager.EXTRA_HEALTH, -1),
            technology = battery.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() },
            cycles = intentCycles(battery) ?: sysfsCycles,
            remainingMah = remainingMah(),
            // Niet gedocumenteerd door Android, maar veel toestellen vullen ze in (µA en µV).
            maxInputAmps = battery.getIntExtra("max_charging_current", 0).takeIf { it > 0 }?.let { it / 1e6 },
            maxInputVolts = battery.getIntExtra("max_charging_voltage", 0).takeIf { it > 0 }?.let { it / 1e6 },
            systemTimeToFullMs = systemTimeToFull(charging),
            systemTimeLeftMs = systemTimeLeft(plug != 0),
            thermalStatus = if (Build.VERSION.SDK_INT >= 29) powerManager.currentThermalStatus else null,
            screenOn = powerManager.isInteractive,
            sound = soundWatch.now()
        )
    }

    /** Officieel µAh; waarden tot 30 000 kunnen enkel mAh zijn (behalve bij een vrijwel lege batterij). */
    private fun remainingMah(): Double? {
        val value = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        return when {
            value <= 0 -> null
            value <= 30_000 -> value.toDouble()
            else -> value / 1000.0
        }
    }

    private fun systemTimeLeft(plugged: Boolean): Long? {
        if (plugged || Build.VERSION.SDK_INT < 31) return null
        return try {
            powerManager.batteryDischargePrediction?.toMillis()?.takeIf { it > 0 }
        } catch (e: RuntimeException) {
            null
        }
    }

    private fun systemTimeToFull(charging: Boolean): Long? {
        if (!charging || Build.VERSION.SDK_INT < 28) return null
        return batteryManager.computeChargeTimeRemaining().takeIf { it > 0 }
    }

    /** Android 14+. 0 of lager telt als "niet gemeld": dat is ook de standaardwaarde zonder ondersteuning. */
    private fun intentCycles(battery: Intent): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return battery.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it > 0 }
    }

    /** De meeste toestellen blokkeren dit bestand voor gewone apps; dan is het resultaat null. */
    private fun readSysfsCycles(): Int? = try {
        File("/sys/class/power_supply/battery/cycle_count")
            .readText().trim().toIntOrNull()?.takeIf { it > 0 }
    } catch (e: Exception) {
        null
    }

    /** Verborgen Android-klasse; lukt dit niet, dan kan de gebruiker de waarde zelf invullen. */
    @SuppressLint("PrivateApi")
    private fun readSystemDesignMah(): Int? = try {
        val type = Class.forName("com.android.internal.os.PowerProfile")
        val profile = type.getConstructor(Context::class.java).newInstance(context)
        (type.getMethod("getBatteryCapacity").invoke(profile) as Double).toInt().takeIf { it >= 1000 }
    } catch (e: Throwable) {
        null
    }
}
