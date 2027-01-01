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

    /** Er loopt een meting die met het scherm uit moet doorgaan; de service leest dan elke seconde. */
    var measuring = false

    /** Krijgt de metingen van de service zolang het scherm van de app niet zichtbaar is. */
    var listener: ((Reading) -> Unit)? = null

    var network = Network.UNKNOWN
        private set
    /** De 3D-beelden lopen; het logboek houdt die tijd apart. */
    private val scenes = HashSet<Any>()
    private var lastLevel = -1
    private var lastLevelAt = 0L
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

    private fun read() = reader.read()?.copy(styled = scenes.isNotEmpty())

    /** Bij het wisselen van scherm start het nieuwe [source] voor het oude stopt. */
    fun sceneChanged(source: Any, on: Boolean) {
        val before = scenes.isNotEmpty()
        if (on) scenes.add(source) else scenes.remove(source)
        if (before != scenes.isNotEmpty() && autoLog) reader.read()?.screenOn?.let(::markUsage)
    }

    fun sample(): Reading? {
        val reading = read() ?: return null
        val previous = history.lastOrNull()
        history.addLast(reading)
        while (reading.at - history.first().at > HISTORY_MS) history.removeFirst()
        trackDischarge(reading, previous?.plugged == true)
        noteLevel(reading.level, reading.plugged)
        if (reading.capacityMah != null) saveCounterCapacity(reading.capacityMah!!)
        stability.add(reading)
        resistance.add(reading)?.let(::saveResistance)

        val session = tracker.current
        val mah = session?.mah ?: 0.0
        val wh = session?.wh ?: 0.0
        val finished = tracker.add(reading)
        if (session != null) Powerbank.add(session.mah - mah, session.wh - wh)

        val dt = if (previous != null) reading.at - previous.at else 0
        if (dt in 1..20_000 && (reading.temperature ?: 0.0) >= HOT) store.day(dateOf(reading.clock)).hotMs += dt

        tracker.current?.let { if (it.chargerId == null) recognize(it, reading) }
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
        val r = read() ?: return
        val mah = r.remainingMah ?: reader.designMah?.let { it * r.level / 100.0 }
        usage.mark(r.clock, mah, screenOn, r.plugged, network, r.sound, r.styled)
        store.saveDays()
    }

    private fun countScreen(screenOn: Boolean, ms: Long) = updateDischarge(
        discharge?.let { if (screenOn) it.copy(onMs = it.onMs + ms) else it.copy(offMs = it.offMs + ms) }
    )

    fun networkChanged(new: Network, screenOn: Boolean) {
        if (new == network) return
        network = new
        markUsage(screenOn)
    }

    private fun trackDischarge(r: Reading, wasPlugged: Boolean) {
        val old = discharge
        if (old != null && r.plugged) {
            finishDischarge(old, r.clock, r.level, r.remainingMah)?.let(store::addDischarge)
        }
        updateDischarge(nextDischarge(old, r.plugged, wasPlugged, r.clock, r.level, r.remainingMah))
    }

    /** Merkt plotse sprongen in het percentage op; wordt ook bij elke batterijmelding van Android aangeroepen. */
    fun noteLevel(level: Int, plugged: Boolean) {
        if (level == lastLevel && !plugged) return
        val now = SystemClock.elapsedRealtime()
        if (!plugged && isJump(lastLevel, level, now - lastLevelAt)) {
            val all = (listOf("${System.currentTimeMillis()} $lastLevel $level") + jumpLines()).take(50)
            prefs.edit().putString("jumps", all.joinToString("\n")).apply()
        }
        // Tijdens het laden loopt het percentage anders; begin na het loskoppelen opnieuw.
        lastLevel = if (plugged) -1 else level
        lastLevelAt = now
    }

    private fun jumpLines() = (prefs.getString("jumps", "") ?: "").split('\n').filter { it.isNotEmpty() }

    /** Sprongen van de laatste 30 dagen: tijdstip, van en naar. */
    fun jumps(): List<Triple<Long, Int, Int>> = jumpLines().mapNotNull { line ->
        val parts = line.split(' ').mapNotNull { it.toLongOrNull() }
        if (parts.size == 3) Triple(parts[0], parts[1].toInt(), parts[2].toInt()) else null
    }.filter { System.currentTimeMillis() - it.first < 30L * 86_400_000 }

    private fun updateDischarge(new: Discharge?) {
        if (new == discharge) return
        discharge = new
        prefs.edit().putString(
            "discharge", new?.let { "${it.start} ${it.startLevel} ${if (it.exact) 1 else 0} ${it.onMs} ${it.offMs} ${it.startMah?.toLong() ?: -1}" }
        ).apply()
    }

    private fun loadDischarge(): Discharge? {
        val parts = prefs.getString("discharge", null)?.split(' ')?.mapNotNull { it.toLongOrNull() }
        if (parts == null || parts.size < 5) return null
        val mah = parts.getOrNull(5)?.takeIf { it > 0 }?.toDouble()
        return Discharge(parts[0], parts[1].toInt(), parts[2] == 1L, parts[3], parts[4], mah)
    }

    // ---- Afgeleide gegevens ----

    fun runtimes(r: Reading): List<RuntimeEstimate> {
        if (r.plugged || r.level < 1) return emptyList()
        val own = runtimes(r.level, r.clock, discharge, store.days.take(7), currentDrain(history), capacityOrDesign())
        val system = r.systemTimeLeftMs
            ?.let { RuntimeEstimate("Volgens Android", r.level * Session.HOUR_MS / it, Confidence.MEDIUM) }
            // Vlak na het loskoppelen geeft Android soms een onzinnige waarde.
            ?.takeIf { it.percentPerHour in 0.1..60.0 }
            ?: return own
        // Het eigen verloop sinds het loskoppelen is het best controleerbaar en blijft vooraan.
        val first = own.takeWhile { it.label.startsWith("Zoals sinds") }
        return first + system + own.drop(first.size)
    }

    fun capacityOrDesign(): Double? = capacity()?.value ?: reader.designMah?.toDouble()

    /**
     * Beste schatting: een volledige laadbeurt van laag tot vol, anders de ladingsteller van het toestel.
     * Gedeeltelijke beurten zijn te onnauwkeurig om alleen op te steunen, maar kunnen de teller wel bevestigen.
     */
    fun capacity(): Estimate? {
        val design = reader.designMah
        fun plausible(mah: Double) = design == null || mah / design in 0.3..1.3
        fun median(values: List<Double>) = values.sorted()[values.size / 2]
        val measured = store.sessions.mapNotNull(::measuredCapacity).filter(::plausible).take(3)
        if (measured.isNotEmpty()) {
            return Estimate(median(measured), if (measured.size >= 2) Confidence.HIGH else Confidence.MEDIUM)
        }
        val partial = store.sessions.mapNotNull(::partialCapacity).filter(::plausible).take(5)
        val counted = prefs.getFloat("counterCapacity", 0f).toDouble().takeIf { it > 0 && plausible(it) }
        if (counted != null) {
            val confirmed = partial.isNotEmpty() && median(partial) / counted in 0.9..1.1
            return Estimate(counted, if (confirmed) Confidence.MEDIUM else Confidence.LOW)
        }
        return if (partial.size >= 2) Estimate(median(partial), Confidence.LOW) else null
    }

    /** Gladgestreken: één procent afronding op het niveau geeft al enkele procenten verschil. */
    private fun saveCounterCapacity(value: Double) {
        val old = prefs.getFloat("counterCapacity", 0f)
        val new = if (old <= 0) value.toFloat() else old + (value.toFloat() - old) * 0.02f
        if (Math.abs(new - old) >= 1) prefs.edit().putFloat("counterCapacity", new).apply()
    }

    /** Gemiddeld verbruik in % per uur over de laatste dagen, of uit de laatste ontladingen. */
    fun typicalPercentPerHour(): Double? {
        val capacity = capacityOrDesign()
        val days = store.days.take(14)
        val ms = days.sumOf { it.onMs + it.offMs }
        if (capacity != null && ms >= 12 * Session.HOUR_MS) {
            return days.sumOf { it.onMah + it.offMah } / (ms / Session.HOUR_MS) * 100 / capacity
        }
        val recent = store.discharges.take(10)
        val hours = recent.sumOf { it.end - it.start } / Session.HOUR_MS
        return if (hours >= 6) recent.sumOf { it.used } / hours else null
    }

    fun predictor(): Predictor {
        val capacity = capacity()?.value ?: reader.designMah?.toDouble()
        val charger = tracker.current?.chargerId
        val key = "${store.sessions.size}|${store.revision}|$charger|${capacity?.toInt()}"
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

    private var triedAt = 0L

    /** Pas vergelijken als het vermogen vlak is: tijdens het opbouwen lijken alle laders op elkaar. */
    private fun recognize(session: Session, r: Reading) {
        if (session.chargeMs < 20_000 || r.at - triedAt < 10_000 || r.level < 0) return
        val recent = history.takeLastWhile { r.at - it.at <= 20_000 && it.charging }
        if (!isSteady(recent) && session.chargeMs < 180_000) return
        triedAt = r.at
        val watts = recent.mapNotNull { it.watts }
        if (watts.isEmpty() || watts.average() < 1) return
        val now = ChargerProfile(null, r.plug, r.maxInputAmps, r.maxInputVolts, mapOf(r.level to watts.average()))
        session.chargerId = guessCharger(now, knownChargers(r.screenOn))?.chargerId
    }

    /** Gemeten en gekozen laders. Metingen met een andere schermstand tellen niet mee: die geven een ander vermogen. */
    private fun knownChargers(screenOn: Boolean?): List<ChargerProfile> =
        store.tests.filter { screenOn == null || it.screenOff != screenOn }.map {
            ChargerProfile(it.chargerId, it.plug, it.inputAmps, it.inputVolts, mapOf(it.stats.level to it.stats.watts))
        } + store.sessions.filter { it.chargerConfirmed }.take(60).map { it.profile() }

    /** Na een nieuwe keuze of meting: oudere beurten zonder bevestigde lader opnieuw bekijken. */
    fun recognizeEarlier() {
        val known = knownChargers(null)
        for (s in store.sessions.filter { !it.chargerConfirmed }.take(60)) {
            val guess = guessCharger(s.profile(), known)?.chargerId
            if (guess != s.chargerId) {
                s.chargerId = guess
                store.saveSession(s)
            }
        }
    }

    fun confirmCharger(session: Session, chargerId: String) {
        session.chargerId = chargerId
        session.chargerConfirmed = true
        if (session !== tracker.current) store.saveSession(session)
        recognizeEarlier()
    }

    fun chargerLabel(session: Session): String? = session.chargerId?.let {
        if (session.chargerConfirmed) store.chargerName(it) else "vermoedelijk ${store.chargerName(it)}"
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
