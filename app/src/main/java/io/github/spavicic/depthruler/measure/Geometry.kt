package io.github.spavicic.depthruler.measure

import kotlin.math.sqrt

/** Minimal double-precision 3D vector. ARCore world frame: metres, +Y up (opposite gravity). */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(this dot this)

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
    }
}

object Geometry {

    fun distance(a: Vec3, b: Vec3): Double = (a - b).length()

    /** Lengths of consecutive segments; with [closed] the last→first segment is appended. */
    fun segmentLengths(points: List<Vec3>, closed: Boolean = false): List<Double> {
        if (points.size < 2) return emptyList()
        val out = ArrayList<Double>(points.size)
        for (i in 0 until points.size - 1) out += distance(points[i], points[i + 1])
        if (closed && points.size >= 3) out += distance(points.last(), points.first())
        return out
    }

    /**
     * Area of a (near-)planar 3D polygon via Newell's method (half the length of the vector area).
     * Independent of orientation and origin; for a non-planar ring it returns the projected area
     * onto the best-fit plane, which is the sensible answer for hand-placed points.
     */
    fun polygonArea(points: List<Vec3>): Double {
        if (points.size < 3) return 0.0
        var n = Vec3.ZERO
        for (i in points.indices) {
            n += points[i] cross points[(i + 1) % points.size]
        }
        return 0.5 * n.length()
    }
}
