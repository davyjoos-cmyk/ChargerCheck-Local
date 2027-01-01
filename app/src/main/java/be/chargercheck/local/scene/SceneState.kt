package be.chargercheck.local.scene

/** Plaats van het model op het scherm, in pixels vanaf linksboven. */
data class StageBox(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun towards(o: StageBox, t: Float) = StageBox(
        x + (o.x - x) * t, y + (o.y - y) * t, width + (o.width - width) * t, height + (o.height - height) * t
    )
}

/** Alles wat één beeld nodig heeft. De schermthread maakt het, de tekenthread leest het. */
class SceneState(
    /** Plaats van de camera: 0 Live, 1 Testen, 2 Batterij, 3 Logboek; tussenwaarden tijdens het overgaan. */
    val station: Float,
    val stage: StageBox,
    /** Zonder modellen: alleen de ruimte zelf, voor het volledige scherm met de grafiek. */
    val backdrop: Boolean = false,
    val level: Float = 0f,
    val watts: Float = 0f,
    val plugged: Boolean = false,
    val temperature: Float = 25f,
    /** Resterende capaciteit, 0 tot 1. */
    val capacity: Float = 1f,
    /** Wattmeter in plaats van batterij. */
    val cockpit: Boolean = false,
    val peak: Float = 0f,
    val scaleTop: Float = 20f,
    val yaw: Float = 0f,
    val tiltX: Float = 0f,
    val tiltY: Float = 0f,
    /** Seconden sinds het aansluiten van een lader. */
    val sincePlug: Float = 100f,
    /** Per laadbeurt: beginniveau, eindniveau, vermogen van 0 tot 1. Nieuwste eerst. */
    val bars: FloatArray = FloatArray(0),
    val barScroll: Float = 0f,
    val barSelected: Int = -1
)
