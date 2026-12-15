package io.github.spavicic.depthruler.measure

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Gravity-aligned oriented bounding box: vertical axis is world +Y, footprint rotated by [yawRad]
 * about Y (angle of the long side in the X/Z plane, atan2(dz, dx)). [length] >= [width].
 */
data class UprightBox(
    val length: Double,
    val width: Double,
    val height: Double,
    val center: Vec3,
    val yawRad: Double,
)

/** 2D point in the horizontal (X, Z) plane. */
internal data class P2(val a: Double, val b: Double)

/** Oriented rectangle: centre, angle of the first side, side lengths. */
internal data class Rect2(val ca: Double, val cb: Double, val angle: Double, val along: Double, val across: Double)

/**
 * Fits an upright box to an object's point cloud
 * (e.g. raw-depth points inside a segmentation mask, support plane removed).
 *
 * 1. Outlier rejection: trimmed quantiles per axis in a PCA-aligned footprint frame and in Y.
 * 2. Footprint: convex hull of the inliers in X/Z, then the minimum-area enclosing rectangle
 *    (rotating calipers). Unlike PCA this is not biased by uneven point density, e.g. when
 *    one face of the object is much better covered by depth than the others.
 */
object BoxFitter {

    /**
     * @param groundY known support-plane height (e.g. the ARCore plane under the object);
     *                when null the lower trimmed quantile of Y is used.
     * @param trim    fraction trimmed at each end of every axis, 0.0–0.2.
     */
    fun fitUpright(points: List<Vec3>, groundY: Double? = null, trim: Double = 0.02): UprightBox? {
        if (points.size < 10) return null
        require(trim in 0.0..0.2) { "trim must be within 0.0..0.2" }

        // --- 1. Inliers -------------------------------------------------------------------
        val mx = points.sumOf { it.x } / points.size
        val mz = points.sumOf { it.z } / points.size
        var sxx = 0.0
        var sxz = 0.0
        var szz = 0.0
        for (p in points) {
            val dx = p.x - mx
            val dz = p.z - mz
            sxx += dx * dx
            sxz += dx * dz
            szz += dz * dz
        }
        val yaw = 0.5 * atan2(2.0 * sxz, sxx - szz) // principal axis of the footprint
        val c = cos(yaw)
        val s = sin(yaw)

        val us = DoubleArray(points.size)
        val vs = DoubleArray(points.size)
        val ys = DoubleArray(points.size)
        points.forEachIndexed { i, p ->
            val dx = p.x - mx
            val dz = p.z - mz
            us[i] = dx * c + dz * s
            vs[i] = -dx * s + dz * c
            ys[i] = p.y
        }
        val uSorted = us.sortedArray()
        val vSorted = vs.sortedArray()
        val ySorted = ys.sortedArray()
        val uLo = quantile(uSorted, trim)
        val uHi = quantile(uSorted, 1.0 - trim)
        val vLo = quantile(vSorted, trim)
        val vHi = quantile(vSorted, 1.0 - trim)
        val yLo = quantile(ySorted, trim)
        val yHi = quantile(ySorted, 1.0 - trim)

        val footprint = ArrayList<P2>(points.size)
        points.forEachIndexed { i, p ->
            if (us[i] in uLo..uHi && vs[i] in vLo..vHi && ys[i] in yLo..yHi) footprint += P2(p.x, p.z)
        }
        if (footprint.size < 3) return null

        // --- 2. Minimum-area footprint rectangle ------------------------------------------
        val rect = minAreaRect(convexHull(footprint))
        val bottom = groundY ?: yLo
        val top = yHi
        val longFirst = rect.along >= rect.across
        return UprightBox(
            length = max(rect.along, rect.across),
            width = min(rect.along, rect.across),
            height = top - bottom,
            center = Vec3(rect.ca, (bottom + top) / 2.0, rect.cb),
            yawRad = if (longFirst) rect.angle else rect.angle + Math.PI / 2.0,
        )
    }

    /** Nearest-rank quantile on a sorted array. */
    internal fun quantile(sorted: DoubleArray, q: Double): Double {
        val idx = Math.round(q * (sorted.size - 1)).toInt().coerceIn(0, sorted.size - 1)
        return sorted[idx]
    }

    /** Andrew's monotone chain; counter-clockwise, collinear points dropped. */
    internal fun convexHull(points: List<P2>): List<P2> {
        val pts = points.distinct().sortedWith(compareBy<P2>({ it.a }, { it.b }))
        if (pts.size < 3) return pts

        fun cross(o: P2, p: P2, q: P2) = (p.a - o.a) * (q.b - o.b) - (p.b - o.b) * (q.a - o.a)

        val lower = ArrayList<P2>()
        for (p in pts) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0.0) {
                lower.removeAt(lower.size - 1)
            }
            lower += p
        }
        val upper = ArrayList<P2>()
        for (p in pts.asReversed()) {
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0.0) {
                upper.removeAt(upper.size - 1)
            }
            upper += p
        }
        lower.removeAt(lower.size - 1)
        upper.removeAt(upper.size - 1)
        return lower + upper
    }

    /**
     * Minimum-area enclosing rectangle of a convex polygon. One side of the optimum is collinear
     * with a hull edge, so every edge direction is tried: O(h²), fine for hulls of a few hundred
     * vertices.
     */
    internal fun minAreaRect(hull: List<P2>): Rect2 {
        var best: Rect2? = null
        var bestArea = Double.MAX_VALUE
        val n = hull.size
        for (i in 0 until n) {
            val p = hull[i]
            val q = hull[(i + 1) % n]
            val len = hypot(q.a - p.a, q.b - p.b)
            if (len < 1e-12) continue
            val ua = (q.a - p.a) / len
            val ub = (q.b - p.b) / len

            var minU = Double.POSITIVE_INFINITY
            var maxU = Double.NEGATIVE_INFINITY
            var minV = Double.POSITIVE_INFINITY
            var maxV = Double.NEGATIVE_INFINITY
            for (h in hull) {
                val u = h.a * ua + h.b * ub
                val v = -h.a * ub + h.b * ua
                if (u < minU) minU = u
                if (u > maxU) maxU = u
                if (v < minV) minV = v
                if (v > maxV) maxV = v
            }
            val area = (maxU - minU) * (maxV - minV)
            if (area < bestArea) {
                bestArea = area
                val cu = (minU + maxU) / 2.0
                val cv = (minV + maxV) / 2.0
                best = Rect2(
                    ca = cu * ua - cv * ub,
                    cb = cu * ub + cv * ua,
                    angle = atan2(ub, ua),
                    along = maxU - minU,
                    across = maxV - minV,
                )
            }
        }
        val first = hull.firstOrNull()
        return best ?: Rect2(first?.a ?: 0.0, first?.b ?: 0.0, 0.0, 0.0, 0.0)
    }
}
