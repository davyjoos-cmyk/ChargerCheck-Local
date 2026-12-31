package be.chargercheck.local

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import android.provider.Settings

/** Gedeelde toestand van scherm en logservice. Alleen gebruiken vanaf de main thread. */
object Hub {
    lateinit var prefs: SharedPreferences
        private set
    lateinit var reader: BatteryReader
        private set
    lateinit var store: Store
        private set

    val tracker = SessionTracker()
    val stability = StabilityDetector()
    val history = ArrayDeque<Reading>()
    var discharge: Discharge? = null
        private set
    var disconnects = 0
        private set

    private val resistance = ResistanceEstimator()
    private val usage = UsageMeter({ store.day(it) }, ::countScreen)
    private var savedAt = 0L
    private var ready = false

    private var predictor: Predictor? = null
    private var predictorKey = ""

    var autoLog: Boolean
        get() = prefs.getBoolean("autoLog", false)
        set(value) = prefs.edit().putBoolean("autoLog", value).apply()

    fun init(context: Context) {
        if (ready) return
        ready = true
        val app = context.applicationContext
        prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        reader = BatteryReader(app, prefs)
        store = Store(app)
        tracker.current = store.loadOpen()
        discharge = loadDischarge()
        detectKill(app)

        // Vangt ook onderbrekingen op die tussen twee metingen vallen. Leeft zolang het proces leeft.
        app.registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    disconnects++
                    stability.onDisconnect(SystemClock.elapsedRealtime())
                }
            },
            IntentFilter(Intent.ACTION_POWER_DISCONNECTED)
        )
    }

    fun sample(): Reading? {
        val reading = reader.read() ?: return null
        val previous = history.lastOrNull()
        history.addLast(reading)
        while (reading.at - history.first().at > HISTORY_MS) history.removeFirst()
        updateDischarge(nextDischarge(discharge, reading.plugged, previous?.plugged == true, reading.clock, reading.level))
        stability.add(reading)
        resistance.add(reading)?.let(::saveResistance)

        val session = tracker.current
        val mah = session?.mah ?: 0.0
        val wh = session?.wh ?: 0.0
        val finished = tracker.add(reading)
        if (session != null) Powerbank.add(session.mah - mah, session.wh - wh)

        val dt = if (previous != null) reading.at - previous.at else 0
        if (dt in 1..20_000 && (reading.temperature ?: 0.0) >= HOT) store.day(dateOf(reading.clock)).hotMs += dt

        tracker.current?.let { if (it.chargerId == null && it.chargeMs >= 60_000) recognize(it, reading) }
        if (finished != null) store.addSession(finished)
        if (finished != null || reading.at - savedAt > SAVE_MS) flush()
        return reading
    }

    fun flush() {
        savedAt = SystemClock.elapsedRealtime()
        store.saveOpen(tracker.current)
        store.saveDays()
        reader.save()
        Powerbank.save()
    }

    /** Verbruik bijhouden bij elke wissel van scherm of lader. */
    fun markUsage(screenOn: Boolean) {
        val r = reader.read() ?: return
        val mah = r.remainingMah ?: reader.designMah?.let { it * r.level / 100.0 }
        usage.mark(r.clock, mah, screenOn, r.plugged)
        store.saveDays()
    }

    private fun countScreen(screenOn: Boolean, ms: Long) = updateDischarge(
        discharge?.let { if (screenOn) it.copy(onMs = it.onMs + ms) else it.copy(offMs = it.offMs + ms) }
    )

    private fun updateDischarge(new: Discharge?) {
        if (new == discharge) return
        discharge = new
        prefs.edit().putString(
            "discharge", new?.let { "${it.start} ${it.startLevel} ${if (it.exact) 1 else 0} ${it.onMs} ${it.offMs}" }
        ).apply()
    }

    private fun loadDischarge(): Discharge? {
        val parts = prefs.getString("discharge", null)?.split(' ')?.mapNotNull { it.toLongOrNull() }
        if (parts == null || parts.size != 5) return null
        return Discharge(parts[0], parts[1].toInt(), parts[2] == 1L, parts[3], parts[4])
    }

    // ---- Afgeleide gegevens ----

    fun runtimes(r: Reading): List<RuntimeEstimate> {
        if (r.plugged || r.level < 1) return emptyList()
        val own = runtimes(r.level, r.clock, discharge, store.days.take(7), currentDrain(history), capacityOrDesign())
        val system = r.systemTimeLeftMs
            ?.let { RuntimeEstimate("Volgens Android", r.level * Session.HOUR_MS / it, Confidence.MEDIUM) }
            ?: return own
        // Het eigen verloop sinds het loskoppelen is het best controleerbaar en blijft vooraan.
        val first = own.takeWhile { it.label.startsWith("Zoals sinds") }
        return first + system + own.drop(first.size)
    }

    fun capacityOrDesign(): Double? = capacity()?.value ?: reader.designMah?.toDouble()

    /** Gemeten capaciteit als die er is, anders de ladingsteller, mits geloofwaardig. */
    fun capacity(): Estimate? {
        val design = reader.designMah
        fun plausible(mah: Double) = design == null || mah / design in 0.3..1.3
        val measured = store.sessions.mapNotNull(::measuredCapacity).filter(::plausible).take(3)
        if (measured.isNotEmpty()) {
            return Estimate(
                measured.sorted()[measured.size / 2],
                if (measured.size >= 2) Confidence.HIGH else Confidence.MEDIUM
            )
        }
        val partial = store.sessions.mapNotNull(::partialCapacity).filter(::plausible).take(5)
        if (partial.size >= 2) return Estimate(partial.sorted()[partial.size / 2], Confidence.MEDIUM)
        val counted = history.lastOrNull()?.capacityMah ?: return null
        return if (plausible(counted)) Estimate(counted, Confidence.LOW) else null
    }

    fun predictor(): Predictor {
        val capacity = capacity()?.value ?: reader.designMah?.toDouble()
        val charger = tracker.current?.chargerId
        val key = "${store.sessions.size}|$charger|${capacity?.toInt()}"
        predictor?.let { if (key == predictorKey) return it }
        val same = store.sessions.filter { charger != null && it.chargerId == charger }
        predictorKey = key
        return Predictor(same.ifEmpty { store.sessions }, capacity).also { predictor = it }
    }

    fun hotHoursMonth(): Double {
        val from = dateOf(System.currentTimeMillis() - 30L * 86_400_000)
        return store.days.filter { it.date >= from }.sumOf { it.hotMs } / Session.HOUR_MS
    }

    fun resistances(): List<Double> =
        (prefs.getString("resistance", "") ?: "").split(' ').mapNotNull { it.toDoubleOrNull() }

    private fun saveResistance(value: Double) {
        val all = (resistances() + value).takeLast(20)
        prefs.edit().putString("resistance", all.joinToString(" ") { it.toInt().toString() }).apply()
    }

    private fun recognize(session: Session, r: Reading) {
        if (r.level >= 80 || r.watts == null) return
        val now = Fingerprint(null, r.plug, r.maxInputAmps, r.maxInputVolts, session.averageWatts, r.level)
        val known = store.tests.map {
            Fingerprint(it.chargerId, it.plug, it.inputAmps, it.inputVolts, it.stats.watts, it.stats.level)
        } + store.sessions.filter { it.chargerConfirmed }.map {
            Fingerprint(it.chargerId, it.plug, it.inputAmps, it.inputVolts, it.averageWatts, it.startLevel)
        }
        session.chargerId = guessCharger(now, known)?.chargerId
    }

    // ---- Bewaken van de logservice ----

    /** De service zet dit bij het starten en wist het bij netjes stoppen. */
    fun serviceRunning(context: Context, running: Boolean) {
        prefs.edit().putBoolean("svcAlive", running)
            .putInt("svcBoot", bootCount(context)).putLong("svcVersion", versionCode(context))
            .apply()
    }

    val kills: List<String> get() = (prefs.getString("kills", "") ?: "").split('\n').filter { it.isNotEmpty() }

    fun clearKills() = prefs.edit().remove("kills").apply()

    /** Een nieuw proces terwijl de service nog "aan" stond, zonder herstart of update: ze is afgebroken. */
    private fun detectKill(context: Context) {
        val unexpected = prefs.getBoolean("svcAlive", false) && autoLog &&
            prefs.getInt("svcBoot", 0) == bootCount(context) &&
            prefs.getLong("svcVersion", 0) == versionCode(context)
        prefs.edit().putBoolean("svcAlive", false).apply()
        if (!unexpected) return
        var time = System.currentTimeMillis()
        var reason = "onbekende reden"
        if (Build.VERSION.SDK_INT >= 30) {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            manager.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()?.let {
                time = it.timestamp
                reason = when (it.reason) {
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "te weinig geheugen"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "gestopt door gebruiker of batterijbeheer"
                    ApplicationExitInfo.REASON_SIGNALED -> "afgebroken door het systeem"
                    ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "fout in de app"
                    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "te veel verbruik volgens het systeem"
                    else -> "gestopt door het systeem"
                }
            }
        }
        prefs.edit().putString("kills", (listOf("${dateTime(time)}: $reason") + kills).take(20).joinToString("\n")).apply()
    }

    private fun bootCount(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    @Suppress("DEPRECATION")
    fun versionCode(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode.toLong()

    fun versionName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    const val HOT = 40.0
    private const val HISTORY_MS = 3_600_000L
    private const val SAVE_MS = 60_000L
}

/** Powerbanktest: telt op wat de batterij in gaat, over meerdere laadbeurten heen. */
object Powerbank {
    private val prefs get() = Hub.prefs
    val chargerId: String? get() = prefs.getString("pbId", null)
    val running: Boolean get() = prefs.getBoolean("pbRunning", false)
    var mah = -1.0
        get() {
            if (field < 0) field = prefs.getFloat("pbMah", 0f).toDouble()
            return field
        }
        private set
    var wh = -1.0
        get() {
            if (field < 0) field = prefs.getFloat("pbWh", 0f).toDouble()
            return field
        }
        private set

    fun start(id: String) {
        mah = 0.0
        wh = 0.0
        prefs.edit().putString("pbId", id).putBoolean("pbRunning", true).apply()
        save()
    }

    fun pause(paused: Boolean) = prefs.edit().putBoolean("pbRunning", !paused).apply()

    fun stop() = prefs.edit().remove("pbId").putBoolean("pbRunning", false).apply()

    fun add(addedMah: Double, addedWh: Double) {
        if (!running || addedMah <= 0) return
        mah += addedMah
        wh += addedWh
    }

    fun save() {
        if (chargerId != null) prefs.edit().putFloat("pbMah", mah.toFloat()).putFloat("pbWh", wh.toFloat()).apply()
    }
}
