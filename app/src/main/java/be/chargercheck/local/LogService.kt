package be.chargercheck.local

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

/**
 * Logt laadbeurten zolang "Automatisch loggen" aanstaat. Zonder lader wacht de service enkel op
 * signalen van lader, scherm, netwerk en geluid: er wordt dan niets gepold en het toestel slaapt gewoon.
 */
class LogService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var stopSoundWatch: () -> Unit

    private val ticker = object : Runnable {
        @SuppressLint("WakelockTimeout")
        override fun run() {
            val reading = Hub.sample()
            if (reading != null) Hub.listener?.invoke(reading)
            notifications().notify(ID, content(reading))
            if (reading != null && (reading.plugged || Hub.tracker.current != null || Hub.measuring)) {
                wakeLock.acquire(LOG_MS * 4)
                handler.postDelayed(this, if (Hub.measuring) MEASURE_MS else LOG_MS)
            } else if (wakeLock.isHeld) {
                wakeLock.release()
            }
        }
    }

    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> Hub.markUsage(screenOn = true)
                Intent.ACTION_SCREEN_OFF -> Hub.markUsage(screenOn = false)
                Intent.ACTION_BATTERY_CHANGED -> Hub.noteLevel(
                    intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                    intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                )
                else -> {
                    Hub.markUsage(isScreenOn())
                    restartTicker()
                }
            }
        }
    }

    /** Alleen het soort netwerk, geen naam of locatie. */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: android.net.Network, capabilities: NetworkCapabilities) {
            Hub.networkChanged(
                when {
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Network.WIFI
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Network.MOBILE
                    else -> Network.UNKNOWN
                },
                isScreenOn()
            )
        }

        override fun onLost(network: android.net.Network) = Hub.networkChanged(Network.NONE, isScreenOn())
    }

    override fun onCreate() {
        super.onCreate()
        Hub.init(this)
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ChargerCheck:log")
        wakeLock.setReferenceCounted(false)

        val channel = NotificationChannel(CHANNEL, "Laadbeurten loggen", NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        notifications().createNotificationChannel(channel)

        registerReceiver(events, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        })
        connectivity().registerDefaultNetworkCallback(networkCallback, handler)
        stopSoundWatch = Hub.reader.soundWatch.start(handler) { Hub.markUsage(isScreenOn()) }
        Hub.serviceRunning(this, true)
        Hub.markUsage(isScreenOn())
    }

    // Verplicht na elke startForegroundService, ook als de service al draait.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val content = content(Hub.history.lastOrNull())
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID, content, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ID, content)
        }
        restartTicker()
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        unregisterReceiver(events)
        connectivity().unregisterNetworkCallback(networkCallback)
        stopSoundWatch()
        Hub.networkChanged(Network.UNKNOWN, isScreenOn())
        if (wakeLock.isHeld) wakeLock.release()
        Hub.serviceRunning(this, false)
        Hub.flush()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun connectivity() = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private fun isScreenOn() = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    private fun restartTicker() {
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun content(r: Reading?): Notification {
        val session = Hub.tracker.current
        return when {
            Hub.measuring -> notification("Meting bezig", "${signed(r?.watts, 1)} W")
            r == null || !r.plugged || session == null ->
                notification("Wacht op lader", "Loggen start zodra je een lader aansluit")
            r.full -> notification("Batterij vol", "Geladen: ${number(session.mah, 0)} mAh")
            else -> notification(
                "${signed(r.watts, 1)} W · ${r.level} %",
                "${signed(r.milliAmps, 0)} mA · geladen: ${number(session.mah, 0)} mAh"
            )
        }
    }

    private fun notification(title: String, text: String): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_bolt)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()

    private fun notifications() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    companion object {
        private const val CHANNEL = "log"
        private const val ID = 1
        private const val LOG_MS = 5_000L
        private const val MEASURE_MS = 1_000L

        /** Start of stopt de service volgens de instelling. */
        fun apply(context: Context) {
            Hub.init(context)
            val intent = Intent(context, LogService::class.java)
            if (Hub.autoLog || Hub.measuring) context.startForegroundService(intent) else context.stopService(intent)
        }

        /** Na een meting; start niets, want dat mag niet als de app niet zichtbaar is. */
        fun measuringDone(context: Context) {
            Hub.measuring = false
            if (!Hub.autoLog) context.stopService(Intent(context, LogService::class.java))
        }
    }
}

/** Hervat het loggen na een herstart van het toestel of een update van de app. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Hub.init(context)
                if (Hub.autoLog) LogService.apply(context)
            }
        }
    }
}
