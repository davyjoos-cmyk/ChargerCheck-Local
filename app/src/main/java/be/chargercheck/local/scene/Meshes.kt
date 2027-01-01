package be.chargercheck.local.scene

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Driehoeken met per punt: plaats (3), normaal (3) en uv (2). */
internal class MeshData(val vertices: FloatArray, val indices: ShortArray)

internal object Meshes {
    private class Builder {
        val v = ArrayList<Float>()
        val i = ArrayList<Short>()
        val count get() = v.size / 8

        fun add(x: Double, y: Double, z: Double, nx: Double, ny: Double, nz: Double, u: Double, w: Double) {
            for (f in doubleArrayOf(x, y, z, nx, ny, nz, u, w)) v.add(f.toFloat())
        }

        /** Rooster van [rows] x [columns] punten, beginnend bij [base]. */
        fun grid(base: Int, rows: Int, columns: Int) {
            for (r in 0 until rows - 1) for (c in 0 until columns - 1) {
                val a = base + r * columns + c
                for (k in intArrayOf(a, a + 1, a + columns, a + 1, a + columns + 1, a + columns)) i.add(k.toShort())
            }
        }

        fun build() = MeshData(v.toFloatArray(), i.toShortArray())
    }

    /** Draait een profiel van (straal, hoogte) rond de y-as. Elk stuk van het profiel krijgt zijn eigen normaal. */
    fun lathe(vararg profile: Pair<Double, Double>, segments: Int = 72): MeshData {
        val b = Builder()
        val length = profile.toList().zipWithNext().sumOf { (p, q) -> hypot(q.first - p.first, q.second - p.second) }
        var done = 0.0
        for ((p, q) in profile.toList().zipWithNext()) {
            val dr = q.first - p.first
            val dy = q.second - p.second
            val l = hypot(dr, dy)
            val base = b.count
            for ((r, y, t) in listOf(Triple(p.first, p.second, done), Triple(q.first, q.second, done + l))) {
                for (s in 0..segments) {
                    val a = s * 2 * PI / segments
                    b.add(r * sin(a), y, r * cos(a), dy / l * sin(a), -dr / l, dy / l * cos(a), s.toDouble() / segments, t / length)
                }
            }
            b.grid(base, 2, segments + 1)
            done += l
        }
        return b.build()
    }

    /** Schijf met ringen, zodat golven op het oppervlak zichtbaar zijn. */
    fun disc(rings: Int = 14, segments: Int = 56): MeshData {
        val b = Builder()
        for (r in 0..rings) for (s in 0..segments) {
            val a = s * 2 * PI / segments
            val x = r.toDouble() / rings
            b.add(x * sin(a), 0.0, x * cos(a), 0.0, 1.0, 0.0, s.toDouble() / segments, x)
        }
        b.grid(0, rings + 1, segments + 1)
        return b.build()
    }

    /** Afgeronde doos. Met [unit] staan in de plaats alleen de tekens van de hoeken, voor staven van wisselende hoogte. */
    fun box(hx: Double, hy: Double, hz: Double, radius: Double, unit: Boolean = false): MeshData {
        val b = Builder()
        val steps = 3
        // Twee punten op nul, met een ander teken: daartussen ligt het vlakke deel.
        val line = (0..steps).map { -1.0 + it.toDouble() / steps to -1.0 } + (0..steps).map { it.toDouble() / steps to 1.0 }
        for (axis in 0..2) for (side in listOf(-1.0, 1.0)) {
            val base = b.count
            for ((p, sp) in line) for ((q, sq) in line) {
                val d = DoubleArray(3)
                val s = DoubleArray(3)
                d[axis] = side; s[axis] = side
                d[(axis + 1) % 3] = p; s[(axis + 1) % 3] = sp
                d[(axis + 2) % 3] = q; s[(axis + 2) % 3] = sq
                val l = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
                for (k in 0..2) d[k] /= l
                val x = if (unit) s[0] else s[0] * (hx - radius) + d[0] * radius
                val y = if (unit) s[1] else s[1] * (hy - radius) + d[1] * radius
                val z = if (unit) s[2] else s[2] * (hz - radius) + d[2] * radius
                b.add(x, y, z, d[0], d[1], d[2], x / hx * 0.5 + 0.5, y / hy * 0.5 + 0.5)
            }
            b.grid(base, line.size, line.size)
        }
        return b.build()
    }

    /** Buis langs een kromme door vier controlepunten; uv.y loopt van begin tot eind. */
    fun tube(radius: Double, a: DoubleArray, c1: DoubleArray, c2: DoubleArray, e: DoubleArray): MeshData {
        val b = Builder()
        val rows = 64
        val columns = 12
        fun at(t: Double) = DoubleArray(3) { k ->
            val u = 1 - t
            u * u * u * a[k] + 3 * u * u * t * c1[k] + 3 * u * t * t * c2[k] + t * t * t * e[k]
        }
        for (r in 0..rows) {
            val t = r.toDouble() / rows
            val p = at(t)
            val next = at(t + 0.001)
            val d = DoubleArray(3) { next[it] - p[it] }
            val l = sqrt(d.sumOf { it * it })
            for (k in 0..2) d[k] /= l
            // Twee assen loodrecht op de richting, met z als vaste hulpas.
            val sx = doubleArrayOf(d[1], -d[0], 0.0)
            val sl = sqrt(sx.sumOf { it * it }).coerceAtLeast(1e-6)
            for (k in 0..2) sx[k] /= sl
            val sy = doubleArrayOf(d[1] * sx[2] - d[2] * sx[1], d[2] * sx[0] - d[0] * sx[2], d[0] * sx[1] - d[1] * sx[0])
            for (c in 0..columns) {
                val g = c * 2 * PI / columns
                val n = DoubleArray(3) { sx[it] * cos(g) + sy[it] * sin(g) }
                b.add(p[0] + n[0] * radius, p[1] + n[1] * radius, p[2] + n[2] * radius, n[0], n[1], n[2], c.toDouble() / columns, t)
            }
        }
        b.grid(0, rows + 1, columns + 1)
        return b.build()
    }

    /** Platte ringboog in het xz-vlak, van [from] over [sweep] radialen met de klok mee. */
    fun arc(inner: Double, outer: Double, from: Double, sweep: Double, segments: Int = 120): MeshData {
        val b = Builder()
        for (r in listOf(inner to 0.0, outer to 1.0)) for (s in 0..segments) {
            val a = from + sweep * s / segments
            b.add(r.first * cos(a), 0.0, r.first * sin(a), 0.0, 1.0, 0.0, s.toDouble() / segments, r.second)
        }
        b.grid(0, 2, segments + 1)
        return b.build()
    }
}
