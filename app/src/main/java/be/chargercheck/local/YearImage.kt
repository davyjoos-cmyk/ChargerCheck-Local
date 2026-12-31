package be.chargercheck.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import java.io.File
import java.text.DateFormatSymbols
import java.util.Locale

/** Tekent het jaaroverzicht als PNG van 1080 bij 1350. */
object YearImage {

    fun create(context: Context, year: Int): Uri {
        val sessions = Hub.store.sessions.filter { dateOf(it.start) / 10_000 == year }
        val bitmap = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888)
        draw(context, Canvas(bitmap), year, sessions)
        val file = File(ShareProvider.folder(context), "laadjaar-$year.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return ShareProvider.uri(context, file)
    }

    private fun draw(context: Context, canvas: Canvas, year: Int, sessions: List<Session>) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun text(value: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT) {
            paint.textSize = size
            paint.color = context.getColor(color)
            paint.textAlign = align
            canvas.drawText(value, x, y, paint)
        }
        canvas.drawColor(context.getColor(R.color.background))
        text("Mijn laadjaar $year", 70f, 140f, 68f, R.color.text_primary)
        text("ChargerCheck Local", 70f, 195f, 34f, R.color.text_secondary)

        val wh = sessions.sumOf { maxOf(it.wh, 0.0) }
        val tiles = listOf(
            "${sessions.size}" to "laadbeurten",
            "${number(wh / 1000, 1)} kWh" to "in de batterij",
            duration(sessions.sumOf { it.chargeMs }) to "geladen",
            "${number(sessions.maxOf { it.maxWatts }, 1)} W" to "hoogste vermogen",
            "${number(sessions.map { it.startLevel }.average(), 0)} %" to "gemiddeld aangesloten bij",
            (sessions.mapNotNull { it.maxTemperature }.maxOrNull()?.let { "${number(it, 1)} °C" } ?: NONE) to "hoogste temperatuur"
        )
        tiles.forEachIndexed { i, (value, label) ->
            val x = 70f + (i % 2) * 485
            val y = 250f + (i / 2) * 195
            paint.color = context.getColor(R.color.card)
            canvas.drawRoundRect(x, y, x + 455, y + 170, 28f, 28f, paint)
            text(value, x + 34, y + 80, 52f, R.color.accent)
            text(label, x + 34, y + 130, 32f, R.color.text_secondary)
        }

        text("Laadbeurten per maand", 70f, 900f, 36f, R.color.text_primary)
        val counts = IntArray(12)
        sessions.forEach { counts[dateOf(it.start) / 100 % 100 - 1]++ }
        val most = counts.maxOrNull()!!.coerceAtLeast(1)
        val names = DateFormatSymbols.getInstance(Locale.getDefault()).shortMonths
        for (month in 0 until 12) {
            val x = 70f + month * 79
            val height = 260f * counts[month] / most
            paint.color = context.getColor(R.color.accent)
            if (counts[month] > 0) {
                canvas.drawRoundRect(x, 1240 - height, x + 56, 1240f, 10f, 10f, paint)
                text("${counts[month]}", x + 28, 1228 - height, 28f, R.color.text_primary, Paint.Align.CENTER)
            }
            text(names[month].take(3), x + 28, 1285f, 28f, R.color.text_secondary, Paint.Align.CENTER)
        }
    }
}
