package be.chargercheck.local.scene

import kotlin.math.cos
import kotlin.math.sin

/** 4x4-matrix, kolom per kolom zoals OpenGL ze verwacht. */
internal class Matrix(val m: FloatArray) {
    operator fun times(o: Matrix): Matrix {
        val r = FloatArray(16)
        for (c in 0..3) for (i in 0..3) {
            var sum = 0f
            for (k in 0..3) sum += m[k * 4 + i] * o.m[c * 4 + k]
            r[c * 4 + i] = sum
        }
        return Matrix(r)
    }

    companion object {
        private fun of(vararg rows: Double) = Matrix(FloatArray(16) { rows[it % 4 * 4 + it / 4].toFloat() })

        fun move(x: Double, y: Double, z: Double) =
            of(1.0, 0.0, 0.0, x, 0.0, 1.0, 0.0, y, 0.0, 0.0, 1.0, z, 0.0, 0.0, 0.0, 1.0)

        fun turnX(a: Double) =
            of(1.0, 0.0, 0.0, 0.0, 0.0, cos(a), -sin(a), 0.0, 0.0, sin(a), cos(a), 0.0, 0.0, 0.0, 0.0, 1.0)

        fun turnY(a: Double) =
            of(cos(a), 0.0, sin(a), 0.0, 0.0, 1.0, 0.0, 0.0, -sin(a), 0.0, cos(a), 0.0, 0.0, 0.0, 0.0, 1.0)

        fun turnZ(a: Double) =
            of(cos(a), -sin(a), 0.0, 0.0, sin(a), cos(a), 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)

        /** Spiegelt in een vlak op hoogte [y]. */
        fun mirror(y: Double) =
            of(1.0, 0.0, 0.0, 0.0, 0.0, -1.0, 0.0, 2 * y, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)

        /** Camera op (x, y, z) die [pitch] radialen naar beneden kijkt. */
        fun view(x: Double, y: Double, z: Double, pitch: Double) = turnX(pitch) * move(-x, -y, -z)

        /** Perspectief met een verschoven midden, zodat het model op zijn plaats in de pagina staat. */
        fun projection(fx: Double, fy: Double, ox: Double, oy: Double, near: Double, far: Double) = of(
            fx, 0.0, -ox, 0.0, 0.0, fy, -oy, 0.0,
            0.0, 0.0, -(far + near) / (far - near), -2 * far * near / (far - near), 0.0, 0.0, -1.0, 0.0
        )
    }
}
