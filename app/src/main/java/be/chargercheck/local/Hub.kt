package be.chargercheck.local

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.SystemClock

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

    private var savedAt = 0L
    private var ready = false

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

        // Vangt ook onderbrekingen op die tussen twee metingen vallen. Leeft zolang het proces leeft.
        app.registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    stability.onDisconnect(SystemClock.elapsedRealtime())
                }
            },
            IntentFilter(Intent.ACTION_POWER_DISCONNECTED)
        )
    }

    fun sample(): Reading? {
        val reading = reader.read() ?: return null
        history.addLast(reading)
        while (reading.at - history.first().at > HISTORY_MS) history.removeFirst()
        stability.add(reading)
        val finished = tracker.add(reading)
        if (finished != null) store.addSession(finished)
        if (finished != null || reading.at - savedAt > SAVE_MS) flush()
        return reading
    }

    fun flush() {
        savedAt = SystemClock.elapsedRealtime()
        store.saveOpen(tracker.current)
        reader.save()
    }

    private const val HISTORY_MS = 300_000L
    private const val SAVE_MS = 60_000L
}
