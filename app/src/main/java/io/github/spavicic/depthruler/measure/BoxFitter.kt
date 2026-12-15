package io.github.spavicic.depthruler.measure

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Gravity-aligned oriented bounding box: vertical axis is world +Y, footprint rotated by [yawRad]
 * about Y. [length] >= [width] by construction.
 */
data class UprightBox(
    val length: Double,
    val width: Double,
    val height: Double,
    val center: Vec3,
    val yawRad: Double,
)

/**
 * Stage-3 building block: fit an upright box to an object's point cloud
 * (e.g. raw-depth points inside a segmentation mask, ground plane removed).
 *
 * Footprint orientation comes from 2D PCA on X/Z, extents from trimmed quantiles so that
 * isolated depth outliers do not inflate the box.
 *
 * Known limitation: PCA is biased when only one or two faces are visible. A min-area rectangle
 * (rotating calipers on the footprint hull) is the next step.
 */
object BoxFitter {

    /**
     * @param groundY known support-plane height (e.g. from the ARCore plane under the object);
     *                when null the lower trimmed quantile of Y is used.
     * @param trim    fraction trimmed at each end of every axis, 0.0–0.2.
     */
    fun fitUpright(points: List<Vec3>, groundY: Double? = null, trim: Double = 0.02): UprightBox? {
        if (points.size < 10) return null
        require(trim in 0.0..0.2) { "trim must be within 0.0..0.2" }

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
        // Angle of the principal eigenvector of the 2x2 footprint covariance.
        val yaw = 0.5 * atan2(2.0 * sxz, sxx - szz)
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
        us.sort(); vs.sort(); ys.sort()

        val uLo = quantile(us, trim)
        val uHi = quantile(us, 1.0 - trim)
        val vLo = quantile(vs, trim)
        val vHi = quantile(vs, 1.0 - trim)
        val bottom = groundY ?: quantile(ys, trim)
        val top = quantile(ys, 1.0 - trim)

        val uMid = (uLo + uHi) / 2.0
        val vMid = (vLo + vHi) / 2.0
        val center = Vec3(
            x = mx + uMid * c - vMid * s,
            y = (bottom + top) / 2.0,
            z = mz + uMid * s + vMid * c,
        )
        val du = uHi - uLo
        val dv = vHi - vLo
        return UprightBox(
            length = max(du, dv),
            width = min(du, dv),
            height = top - bottom,
            center = center,
            yawRad = if (du >= dv) yaw else yaw + Math.PI / 2.0,
        )
    }

    /** Nearest-rank quantile on a sorted array. */
    internal fun quantile(sorted: DoubleArray, q: Double): Double {
        val idx = (q * (sorted.size - 1)).let { Math.round(it).toInt() }.coerceIn(0, sorted.size - 1)
        return sorted[idx]
    }
}
