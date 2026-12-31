package be.chargercheck.local

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** De enige plek met netwerkverkeer: enkel GitHub, en enkel als de gebruiker op de knop tikt. */
class Updater(private val activity: Activity) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var busy = false

    fun check() {
        if (busy) return
        busy = true
        val progress = message("Zoeken naar een nieuwe versie…", null)
        background(progress) {
            // GitHub verwijst door naar de nieuwste tag. Dat kent, anders dan de API, geen limiet per IP-adres.
            val target = latestTarget()
            val tag = target.substringAfterLast('/')
            val build = buildNumber(tag) ?: error("onbekend versienummer $tag")
            val url = "$REPOSITORY/releases/download/$tag/$APK_NAME"
            val action = { progress.dismiss(); offer(tag, build, url) }
            action
        }
    }

    private fun offer(tag: String, build: Int, url: String) {
        val current = Hub.versionName(activity)
        if (build <= Hub.versionCode(activity)) {
            message("Je hebt de nieuwste versie ($current).", "Sluiten")
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Nieuwe versie: ${tag.removePrefix("v")}")
            .setMessage("Je hebt nu $current. Je metingen en logboek blijven bewaard.")
            .setPositiveButton("Downloaden") { _, _ -> download(url, build) }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun download(url: String, build: Int) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(activity)
                .setMessage("Sta eerst toe dat ChargerCheck Local apps installeert. Tik daarna opnieuw op de updateknop.")
                .setPositiveButton("Naar instellingen") { _, _ ->
                    activity.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                    )
                }
                .setNegativeButton("Annuleren", null)
                .show()
            return
        }
        busy = true
        val progress = message("Downloaden…", null)
        background(progress) {
            val file = File(ShareProvider.folder(activity), "update.apk")
            open(url).use { connection ->
                file.outputStream().use { connection.inputStream.copyTo(it) }
            }
            @Suppress("DEPRECATION")
            val info = activity.packageManager.getPackageArchiveInfo(file.path, 0)
            @Suppress("DEPRECATION")
            check(info != null && info.packageName == activity.packageName && info.versionCode == build) {
                "de download is beschadigd"
            }
            val action = { progress.dismiss(); install(file) }
            action
        }
    }

    /** Android controleert zelf of de handtekening bij de geïnstalleerde app hoort. */
    private fun install(file: File) {
        activity.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(ShareProvider.uri(activity, file), ShareProvider.APK_TYPE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    private fun background(progress: AlertDialog, work: () -> (() -> Unit)) {
        worker.execute {
            val result = try {
                work()
            } catch (e: Exception) {
                val reason = when (e) {
                    is HttpError -> "GitHub gaf een fout (${e.code}). Probeer het later opnieuw."
                    is java.io.IOException -> "Controleer je internetverbinding."
                    else -> "Reden: ${e.message}."
                }
                val action = {
                    progress.dismiss()
                    message("Updaten lukt niet. $reason", "Sluiten")
                    Unit
                }
                action
            }
            main.post {
                busy = false
                if (!activity.isDestroyed) result()
            }
        }
    }

    private class Connection(val http: HttpURLConnection) : AutoCloseable {
        val inputStream get() = http.inputStream
        override fun close() = http.disconnect()
    }

    private class HttpError(val code: Int) : java.io.IOException("HTTP $code")

    private fun latestTarget(): String {
        // Een hernoemde repository geeft eerst nog een extra doorverwijzing.
        var address = "$REPOSITORY/releases/latest"
        repeat(4) {
            val http = URL(address).openConnection() as HttpURLConnection
            http.instanceFollowRedirects = false
            http.connectTimeout = 15_000
            http.readTimeout = 15_000
            http.setRequestProperty("User-Agent", "ChargerCheckLocal")
            try {
                val location = http.getHeaderField("Location")
                if (http.responseCode !in 300..399 || location == null) throw HttpError(http.responseCode)
                address = location
            } finally {
                http.disconnect()
            }
            if ("/releases/tag/" in address) return address
        }
        error("geen release gevonden")
    }

    private fun open(address: String): Connection {
        val http = URL(address).openConnection() as HttpURLConnection
        http.connectTimeout = 15_000
        http.readTimeout = 30_000
        http.setRequestProperty("User-Agent", "ChargerCheckLocal")
        if (http.responseCode != 200) throw HttpError(http.responseCode)
        return Connection(http)
    }

    private fun message(text: String, button: String?): AlertDialog =
        AlertDialog.Builder(activity).setMessage(text)
            .apply { if (button != null) setPositiveButton(button, null) else setCancelable(false) }
            .show()

    private companion object {
        const val REPOSITORY = "https://github.com/davyjoos-cmyk/ChargerCheck-Local"
        const val APK_NAME = "ChargerCheck-Local.apk"
    }
}
