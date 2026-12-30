package be.chargercheck.local

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/** Een bewaarde meting van een lader met kabel. */
class ChargerTest(
    val time: Long,
    val charger: String,
    val cable: String,
    val ratedWatts: Double?,
    val stats: Stats
)

/** Bewaart metingen en laadbeurten als JSON in de privémap van de app. */
class Store(context: Context) {
    private val dir = context.filesDir
    private val writer = Executors.newSingleThreadExecutor()

    val tests: MutableList<ChargerTest> = readList("tests.json", ::testFrom)
    val sessions: MutableList<Session> = readList("sessions.json", ::sessionFrom)

    fun addTest(test: ChargerTest) {
        tests.add(test)
        saveTests()
    }

    fun removeTest(test: ChargerTest) {
        tests.remove(test)
        saveTests()
    }

    fun addSession(session: Session) {
        sessions.add(0, session)
        while (sessions.size > MAX_SESSIONS) sessions.removeAt(sessions.size - 1)
        saveSessions()
    }

    fun removeSession(session: Session) {
        sessions.remove(session)
        saveSessions()
    }

    /** De lopende laadbeurt, zodat die een herstart van de app overleeft. */
    fun loadOpen(): Session? = readList("open.json", ::sessionFrom).firstOrNull()

    fun saveOpen(session: Session?) = write("open.json", listOfNotNull(session).map(::toJson))

    private fun saveTests() = write("tests.json", tests.map(::toJson))
    private fun saveSessions() = write("sessions.json", sessions.map(::toJson))

    private fun write(name: String, items: List<JSONObject>) {
        val bytes = JSONArray(items).toString().toByteArray()
        writer.execute {
            val file = AtomicFile(File(dir, name))
            var stream: java.io.FileOutputStream? = null
            try {
                stream = file.startWrite()
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (e: java.io.IOException) {
                stream?.let { file.failWrite(it) }
            }
        }
    }

    private fun <T> readList(name: String, parse: (JSONObject) -> T): MutableList<T> = try {
        val array = JSONArray(String(AtomicFile(File(dir, name)).readFully()))
        (0 until array.length()).mapTo(ArrayList()) { parse(array.getJSONObject(it)) }
    } catch (e: Exception) {
        ArrayList()
    }

    private fun toJson(t: ChargerTest) = JSONObject()
        .put("time", t.time).put("charger", t.charger).put("cable", t.cable)
        .putOpt("rated", t.ratedWatts)
        .put("ma", t.stats.milliAmps).put("w", t.stats.watts).put("maxW", t.stats.maxWatts)
        .put("v", t.stats.volts).put("spread", t.stats.spreadPercent).put("dips", t.stats.dips)
        .put("level", t.stats.level).putOpt("temp", t.stats.temperature)

    private fun testFrom(o: JSONObject) = ChargerTest(
        o.getLong("time"), o.getString("charger"), o.getString("cable"), o.number("rated"),
        Stats(
            o.getDouble("ma"), o.getDouble("w"), o.getDouble("maxW"), o.getDouble("v"),
            o.getDouble("spread"), o.getInt("dips"), o.getInt("level"), o.number("temp")
        )
    )

    private fun toJson(s: Session): JSONObject {
        val curve = JSONArray()
        for (level in 0..100) {
            if (s.curveMs[level] > 0) {
                curve.put(JSONArray().put(level).put(s.curveMs[level]).put(s.curveWattMs[level]))
            }
        }
        return JSONObject()
            .put("start", s.start).put("startLevel", s.startLevel)
            .put("end", s.end).put("endLevel", s.endLevel).put("plug", s.plug)
            .put("mah", s.mah).put("wh", s.wh).put("chargeMs", s.chargeMs)
            .put("idleMs", s.idleMs).put("idleMaMs", s.idleMaMs).put("maxW", s.maxWatts)
            .putOpt("maxTemp", s.maxTemperature).putOpt("fullAt", s.fullAt).put("curve", curve)
    }

    private fun sessionFrom(o: JSONObject) = Session(o.getLong("start"), o.getInt("startLevel")).apply {
        end = o.getLong("end")
        endLevel = o.getInt("endLevel")
        plug = o.getInt("plug")
        mah = o.getDouble("mah")
        wh = o.getDouble("wh")
        chargeMs = o.getLong("chargeMs")
        idleMs = o.getLong("idleMs")
        idleMaMs = o.getDouble("idleMaMs")
        maxWatts = o.getDouble("maxW")
        maxTemperature = o.number("maxTemp")
        fullAt = if (o.has("fullAt")) o.getLong("fullAt") else null
        val curve = o.getJSONArray("curve")
        for (i in 0 until curve.length()) {
            val point = curve.getJSONArray(i)
            curveMs[point.getInt(0)] = point.getLong(1)
            curveWattMs[point.getInt(0)] = point.getDouble(2)
        }
    }

    private fun JSONObject.number(key: String): Double? = if (has(key)) getDouble(key) else null

    private companion object {
        const val MAX_SESSIONS = 100
    }
}
