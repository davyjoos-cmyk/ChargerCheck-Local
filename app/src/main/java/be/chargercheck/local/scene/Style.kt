package be.chargercheck.local.scene

import android.app.ActivityManager
import android.content.Context
import be.chargercheck.local.Hub

/** De gekozen stijl: gewoon, of met de 3D-ruimte achter alle schermen. */
object Style {
    /** Beelden per seconde waaruit je kunt kiezen. */
    val RATES = listOf(30, 60, 120)

    var unreal: Boolean
        get() = Hub.prefs.getBoolean("unreal", true)
        set(value) = Hub.prefs.edit().putBoolean("unreal", value).apply()

    var rate: Int
        get() = Hub.prefs.getInt("sceneRate", 60)
        set(value) = Hub.prefs.edit().putInt("sceneRate", value).apply()

    fun supported(context: Context): Boolean =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
            .deviceConfigurationInfo.reqGlEsVersion >= 0x30000

    fun active(context: Context) = unreal && supported(context)

    /** Staat aan zolang de eerste beelden nog niet gelukt zijn; zo zet een crash de stijl vanzelf uit. */
    var trying: Boolean
        get() = Hub.prefs.getBoolean("sceneTrying", false)
        set(value) {
            Hub.prefs.edit().putBoolean("sceneTrying", value).commit()
        }
}
