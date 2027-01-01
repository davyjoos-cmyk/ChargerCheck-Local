package be.chargercheck.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

enum class Category(val label: String) {
    WALL("Stopcontact"), CAR("Autolader"), POWERBANK("Powerbank"), WIRELESS("Draadloos"), USB("Computer of USB-poort")
}

class Charger(
    val id: String,
    var name: String,
    var category: Category = Category.WALL,
    var watts: Double? = null,
    var ports: List<String> = emptyList(),
    var powerbankMah: Int? = null
)

/** Een bewaarde meting van een lader, poort en kabel. */
class ChargerTest(
    val time: Long,
    var chargerId: String,
    var port: String,
    var cable: String,
    val stats: Stats,
    val runs: Int = 1,
    val plug: Int = 0,
    val inputAmps: Double? = null,
    val inputVolts: Double? = null,
    val screenOff: Boolean = false,
    val sound: Boolean = false
)

/** Resultaat van een experiment, in gewone tekst. */
class Experiment(val time: Long, val title: String, val text: String)

/** Bewaart alles lokaal: laadbeurten in SQLite, de kleinere lijsten als JSON. Lezen en wijzigen op de main thread. */
class Store(context: Context) {
    private val dir = context.filesDir
    private val writer = Executors.newSingleThreadExecutor()
    private val database = Database(context)

    val chargers: MutableList<Charger> = readList("chargers.json", ::chargerFrom)
    val tests: MutableList<ChargerTest> = readList("tests.json", ::testFrom)
    val experiments: MutableList<Experiment> = readList("experiments.json", ::experimentFrom)
    val days: MutableList<Day> = readList("days.json", ::dayFrom)
    val discharges: MutableList<DischargeRecord> = readList("discharges.json", ::dischargeFrom)
    val sessions: MutableList<Session> = loadSessions()

    /** Stijgt bij elke wijziging aan laders of laadbeurten, zodat schermen weten dat ze moeten vernieuwen. */
    var revision = 0
        private set

    init {
        importOldSessions()
        // chargerFor maakte tijdens het lezen laders aan voor metingen uit versie 1.1.
        if (chargers.isNotEmpty() && !File(dir, "chargers.json").exists()) {
            saveChargers()
            saveTests()
        }
    }

    // ---- Laders en metingen ----

    fun charger(id: String?): Charger? = chargers.firstOrNull { it.id == id }

    fun chargerName(id: String?): String = charger(id)?.name ?: "Verwijderde lader"

    fun saveChargers() {
        revision++
        write("chargers.json", chargers.map(::toJson))
    }

    fun removeCharger(charger: Charger) {
        chargers.remove(charger)
        tests.removeAll { it.chargerId == charger.id }
        sessions.filter { it.chargerId == charger.id }.forEach {
            it.chargerId = null
            it.chargerConfirmed = false
            saveSession(it)
        }
        saveChargers()
        saveTests()
    }

    fun addTest(test: ChargerTest) {
        tests.add(test)
        saveTests()
    }

    fun removeTest(test: ChargerTest) {
        tests.remove(test)
        saveTests()
    }

    fun addExperiment(title: String, text: String): Experiment {
        val experiment = Experiment(System.currentTimeMillis(), title, text)
        experiments.add(0, experiment)
        while (experiments.size > MAX_EXPERIMENTS) experiments.removeAt(experiments.size - 1)
        saveExperiments()
        return experiment
    }

    fun removeExperiment(experiment: Experiment) {
        experiments.remove(experiment)
        saveExperiments()
    }

    fun saveTests() = write("tests.json", tests.map(::toJson))
    private fun saveExperiments() = write("experiments.json", experiments.map(::toJson))

    // ---- Dagen ----

    fun day(date: Int): Day = days.firstOrNull { it.date == date } ?: Day(date).also {
        days.add(0, it)
        while (days.size > MAX_DAYS) days.removeAt(days.size - 1)
    }

    fun addDischarge(record: DischargeRecord) {
        discharges.add(0, record)
        while (discharges.size > MAX_DISCHARGES) discharges.removeAt(discharges.size - 1)
        write("discharges.json", discharges.map(::toJson))
    }

    fun saveDays() = write("days.json", days.map(::toJson))

    // ---- Laadbeurten ----

    fun addSession(session: Session) {
        sessions.add(0, session)
        while (sessions.size > MAX_SESSIONS) removeSession(sessions.last())
        saveSession(session)
    }

    fun saveSession(session: Session) {
        revision++
        val values = ContentValues().apply {
            put("start", session.start)
            put("data", toJson(session).toString())
            put("series", seriesJson(session.series).toString())
        }
        // Zonder geladen verloop de bestaande kolom behouden.
        if (session.series.size == 0) values.remove("series")
        writer.execute {
            val db = database.writableDatabase
            val changed = db.update("session", values, "start = ?", arrayOf(session.start.toString()))
            if (changed == 0) db.insert("session", null, values)
        }
    }

    fun removeSession(session: Session) {
        revision++
        sessions.remove(session)
        writer.execute {
            database.writableDatabase.delete("session", "start = ?", arrayOf(session.start.toString()))
        }
    }

    /** Het tijdsverloop wordt pas gelezen als het nodig is. */
    fun series(session: Session): Series {
        if (session.series.size > 0) return session.series
        database.readableDatabase
            .query("session", arrayOf("series"), "start = ?", arrayOf(session.start.toString()), null, null, null)
            .use { if (it.moveToFirst() && !it.isNull(0)) session.series = seriesFrom(JSONObject(it.getString(0))) }
        return session.series
    }

    private fun loadSessions(): MutableList<Session> {
        val result = ArrayList<Session>()
        database.readableDatabase
            .query("session", arrayOf("data"), null, null, null, null, "start DESC")
            .use { while (it.moveToNext()) result.add(sessionFrom(JSONObject(it.getString(0)))) }
        return result
    }

    /** Versie 1.1 bewaarde de beurten in één JSON-bestand. */
    private fun importOldSessions() {
        val old = File(dir, "sessions.json")
        if (!old.exists()) return
        val known = sessions.mapTo(HashSet()) { it.start }
        readList("sessions.json", ::sessionFrom).filter { it.start !in known }.forEach {
            sessions.add(it)
            saveSession(it)
        }
        sessions.sortByDescending { it.start }
        writer.execute { old.renameTo(File(dir, "sessions-1.1.json")) }
    }

    /** De lopende laadbeurt, zodat die een herstart van de app overleeft. */
    fun loadOpen(): Session? = readList("open.json") { o ->
        sessionFrom(o).apply { o.optJSONObject("series")?.let { series = seriesFrom(it) } }
    }.firstOrNull()

    fun saveOpen(session: Session?) =
        write("open.json", listOfNotNull(session).map { toJson(it).put("series", seriesJson(it.series)) })

    private class Database(context: Context) : SQLiteOpenHelper(context, "chargercheck.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) =
            db.execSQL("CREATE TABLE session (start INTEGER PRIMARY KEY, data TEXT NOT NULL, series TEXT)")

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    // ---- JSON ----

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

    private fun <T : Any> readList(name: String, parse: (JSONObject) -> T): MutableList<T> = try {
        val array = JSONArray(String(AtomicFile(File(dir, name)).readFully()))
        // Een onleesbaar item overslaan, zodat de rest van de lijst behouden blijft.
        (0 until array.length()).mapNotNullTo(ArrayList()) { i ->
            try {
                parse(array.getJSONObject(i))
            } catch (e: org.json.JSONException) {
                null
            }
        }
    } catch (e: Exception) {
        ArrayList()
    }

    private fun toJson(c: Charger) = JSONObject()
        .put("id", c.id).put("name", c.name).put("category", c.category.name)
        .putOpt("watts", c.watts).put("ports", JSONArray(c.ports)).putOpt("mah", c.powerbankMah)

    private fun chargerFrom(o: JSONObject) = Charger(
        o.getString("id"), o.getString("name"),
        Category.values().firstOrNull { it.name == o.optString("category") } ?: Category.WALL,
        o.number("watts"),
        o.optJSONArray("ports")?.let { a -> (0 until a.length()).map(a::getString) } ?: emptyList(),
        if (o.has("mah")) o.getInt("mah") else null
    )

    private fun toJson(t: ChargerTest) = JSONObject()
        .put("time", t.time).put("chargerId", t.chargerId).put("port", t.port).put("cable", t.cable)
        .put("ma", t.stats.milliAmps).put("w", t.stats.watts).put("maxW", t.stats.maxWatts)
        .put("v", t.stats.volts).put("spread", t.stats.spreadPercent).put("dips", t.stats.dips)
        .put("level", t.stats.level).putOpt("temp", t.stats.temperature)
        .put("runs", t.runs).put("plug", t.plug).putOpt("inA", t.inputAmps).putOpt("inV", t.inputVolts)
        .put("screenOff", t.screenOff).put("sound", t.sound)

    private fun testFrom(o: JSONObject) = ChargerTest(
        o.getLong("time"),
        if (o.has("chargerId")) o.getString("chargerId") else chargerFor(o.getString("charger"), o.number("rated")).id,
        o.optString("port"), o.getString("cable"),
        Stats(
            o.getDouble("ma"), o.getDouble("w"), o.getDouble("maxW"), o.getDouble("v"),
            o.getDouble("spread"), o.getInt("dips"), o.getInt("level"), o.number("temp")
        ),
        o.optInt("runs", 1), o.optInt("plug"), o.number("inA"), o.number("inV"),
        o.optBoolean("screenOff"), o.optBoolean("sound")
    )

    /** Versie 1.1 bewaarde alleen de naam van de lader. */
    private fun chargerFor(name: String, watts: Double?): Charger =
        chargers.firstOrNull { it.name == name }
            ?: Charger("oud-${chargers.size + 1}", name, watts = watts).also { chargers.add(it) }

    private fun toJson(e: Experiment) =
        JSONObject().put("time", e.time).put("title", e.title).put("text", e.text)

    private fun experimentFrom(o: JSONObject) =
        Experiment(o.getLong("time"), o.getString("title"), o.getString("text"))

    private fun toJson(d: Day) = JSONObject()
        .put("date", d.date).put("onMah", d.onMah).put("onMs", d.onMs)
        .put("offMah", d.offMah).put("offMs", d.offMs)
        .put("nightMah", d.nightMah).put("nightMs", d.nightMs).put("hotMs", d.hotMs)
        .put("netMah", JSONArray(d.netMah.toList())).put("netMs", JSONArray(d.netMs.toList()))
        .put("soundMah", JSONArray(d.soundMah.toList())).put("soundMs", JSONArray(d.soundMs.toList()))
        .put("nightSoundMs", d.nightSoundMs)
        .put("styleMah", JSONArray(d.styleMah.toList())).put("styleMs", JSONArray(d.styleMs.toList()))

    private fun dayFrom(o: JSONObject) = Day(o.getInt("date")).apply {
        onMah = o.getDouble("onMah")
        onMs = o.getLong("onMs")
        offMah = o.getDouble("offMah")
        offMs = o.getLong("offMs")
        nightMah = o.getDouble("nightMah")
        nightMs = o.getLong("nightMs")
        hotMs = o.getLong("hotMs")
        for (i in netMs.indices) {
            netMah[i] = o.optJSONArray("netMah")?.optDouble(i, 0.0) ?: 0.0
            netMs[i] = o.optJSONArray("netMs")?.optLong(i) ?: 0
        }
        for (i in soundMs.indices) {
            soundMah[i] = o.optJSONArray("soundMah")?.optDouble(i, 0.0) ?: 0.0
            soundMs[i] = o.optJSONArray("soundMs")?.optLong(i) ?: 0
        }
        nightSoundMs = o.optLong("nightSoundMs", -1)
        for (i in styleMs.indices) {
            styleMah[i] = o.optJSONArray("styleMah")?.optDouble(i, 0.0) ?: 0.0
            styleMs[i] = o.optJSONArray("styleMs")?.optLong(i) ?: 0
        }
    }

    private fun toJson(d: DischargeRecord) = JSONObject()
        .put("start", d.start).put("end", d.end).put("from", d.startLevel).put("to", d.endLevel)
        .putOpt("mah", d.mah).put("onMs", d.onMs).put("offMs", d.offMs)

    private fun dischargeFrom(o: JSONObject) = DischargeRecord(
        o.getLong("start"), o.getLong("end"), o.getInt("from"), o.getInt("to"),
        o.number("mah"), o.getLong("onMs"), o.getLong("offMs")
    )

    private fun toJson(p: ScreenPart) = JSONArray().put(p.ms).put(p.wattMs).put(p.levelMs)

    private fun read(p: ScreenPart, a: JSONArray?) {
        if (a == null) return
        p.ms = a.getLong(0)
        p.wattMs = a.getDouble(1)
        p.levelMs = a.getDouble(2)
    }

    private fun toJson(s: Session): JSONObject {
        val curve = JSONArray()
        for (level in 0..100) {
            if (s.curveMs[level] > 0) {
                curve.put(
                    JSONArray().put(level).put(s.curveMs[level]).put(s.curveWattMs[level]).put(s.curveTempMs[level])
                )
            }
        }
        return JSONObject()
            .put("start", s.start).put("startLevel", s.startLevel)
            .put("end", s.end).put("endLevel", s.endLevel).put("plug", s.plug)
            .put("mah", s.mah).put("wh", s.wh).put("chargeMs", s.chargeMs)
            .put("idleMs", s.idleMs).put("idleMaMs", s.idleMaMs).put("maxW", s.maxWatts)
            .put("maxWAt", s.maxWattsAt).put("maxWLevel", s.maxWattsLevel)
            .putOpt("maxTemp", s.maxTemperature).putOpt("fullAt", s.fullAt)
            .putOpt("inA", s.inputAmps).putOpt("inV", s.inputVolts)
            .putOpt("charger", s.chargerId).put("confirmed", s.chargerConfirmed)
            .putOpt("throttled", s.throttledAtLevel).put("curve", curve)
            .put("on", toJson(s.screenOn)).put("off", toJson(s.screenOff))
            .put("sound", JSONArray(s.soundMs.toList())).put("styled", s.styledMs)
            .putOpt("counter0", s.startCounter).putOpt("counter1", s.endCounter)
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
        maxWattsAt = o.optLong("maxWAt")
        maxWattsLevel = o.optInt("maxWLevel", -1)
        maxTemperature = o.number("maxTemp")
        fullAt = if (o.has("fullAt")) o.getLong("fullAt") else null
        inputAmps = o.number("inA")
        inputVolts = o.number("inV")
        chargerId = if (o.has("charger")) o.getString("charger") else null
        chargerConfirmed = o.optBoolean("confirmed")
        throttledAtLevel = if (o.has("throttled")) o.getInt("throttled") else null
        read(screenOn, o.optJSONArray("on"))
        read(screenOff, o.optJSONArray("off"))
        for (i in soundMs.indices) soundMs[i] = o.optJSONArray("sound")?.optLong(i) ?: 0
        styledMs = o.optLong("styled")
        startCounter = o.number("counter0")
        endCounter = o.number("counter1")
        val curve = o.getJSONArray("curve")
        for (i in 0 until curve.length()) {
            val point = curve.getJSONArray(i)
            val level = point.getInt(0)
            curveMs[level] = point.getLong(1)
            curveWattMs[level] = point.getDouble(2)
            curveTempMs[level] = point.optDouble(3, 0.0)
        }
    }

    private fun seriesJson(s: Series): JSONObject {
        val points = JSONArray()
        for (i in 0 until s.size) {
            val point = JSONArray().put(s.offsets[i]).put(Math.round(s.watts[i] * 100) / 100.0).put(s.levels[i])
            if (!s.temperatures[i].isNaN()) point.put(s.temperatures[i])
            points.put(point)
        }
        return JSONObject().put("step", s.stepMs).put("points", points)
    }

    private fun seriesFrom(o: JSONObject) = Series(o.getLong("step")).apply {
        val points = o.getJSONArray("points")
        for (i in 0 until points.length()) {
            val p = points.getJSONArray(i)
            offsets.add(p.getLong(0))
            watts.add(p.getDouble(1))
            levels.add(p.getInt(2))
            temperatures.add(p.optDouble(3, Double.NaN))
        }
    }

    private fun JSONObject.number(key: String): Double? = if (isNull(key)) null else getDouble(key)

    private companion object {
        const val MAX_SESSIONS = 2000
        const val MAX_EXPERIMENTS = 50
        const val MAX_DAYS = 400
        const val MAX_DISCHARGES = 300
    }
}
