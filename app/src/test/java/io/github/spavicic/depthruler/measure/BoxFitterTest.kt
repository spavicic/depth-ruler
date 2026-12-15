package io.github.spavicic.depthruler.measure

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class BoxFitterTest {

    /** Regular volume grid of an L×W×H box, yawed about +Y and translated. */
    private fun syntheticBox(l: Double, w: Double, h: Double, yawDeg: Double, origin: Vec3, n: Int = 11): List<Vec3> {
        val yaw = Math.toRadians(yawDeg)
        val c = cos(yaw)
        val s = sin(yaw)
        val pts = ArrayList<Vec3>()
        for (i in 0 until n) for (j in 0 until n) for (k in 0 until n) {
            val u = -l / 2 + l * i / (n - 1)
            val v = -w / 2 + w * j / (n - 1)
            val y = h * k / (n - 1)
            pts += Vec3(origin.x + u * c - v * s, origin.y + y, origin.z + u * s + v * c)
        }
        return pts
    }

    @Test
    fun recoversDimensionsOfRotatedBox() {
        val origin = Vec3(1.2, -0.8, -2.5)
        val box = BoxFitter.fitUpright(syntheticBox(0.40, 0.20, 0.30, 30.0, origin), trim = 0.0)!!
        assertEquals(0.40, box.length, 1e-6)
        assertEquals(0.20, box.width, 1e-6)
        assertEquals(0.30, box.height, 1e-6)
        assertEquals(origin.x, box.center.x, 1e-6)
        assertEquals(origin.y + 0.15, box.center.y, 1e-6)
        assertEquals(origin.z, box.center.z, 1e-6)
    }

    @Test
    fun groundPlaneOverridesBottom() {
        val pts = syntheticBox(0.5, 0.3, 0.2, 0.0, Vec3(0.0, 0.05, 0.0))
        val box = BoxFitter.fitUpright(pts, groundY = 0.0, trim = 0.0)!!
        assertEquals(0.25, box.height, 1e-6)
    }

    @Test
    fun trimmingRejectsOutliers() {
        val pts = syntheticBox(0.4, 0.2, 0.3, 0.0, Vec3.ZERO) + Vec3(5.0, 5.0, 5.0)
        val box = BoxFitter.fitUpright(pts, trim = 0.01)!!
        assertEquals(0.30, box.height, 0.05)
    }

    @Test
    fun yawFollowsLongSide() {
        val box = BoxFitter.fitUpright(syntheticBox(0.40, 0.20, 0.30, 30.0, Vec3.ZERO), trim = 0.0)!!
        // Yaw is defined modulo pi (a box has no front/back).
        val d = Math.floorMod(Math.round(Math.toDegrees(box.yawRad) * 1e6), 180_000_000L) / 1e6
        assertEquals(30.0, d, 1e-4)
    }

    /**
     * Uneven coverage: a sparse grid over the whole box plus a dense cluster near one corner
     * (e.g. one face much better covered by depth). PCA alone tilts towards the cluster and
     * inflates the footprint; the min-area rectangle of the hull does not.
     */
    @Test
    fun minAreaRectIsRobustToUnevenDensity() {
        val l = 0.40
        val w = 0.20
        val yaw = Math.toRadians(25.0)
        val c = cos(yaw)
        val s = sin(yaw)
        fun world(u: Double, v: Double, y: Double) = Vec3(u * c - v * s, y, u * s + v * c)

        val pts = ArrayList(syntheticBox(l, w, 0.30, 25.0, Vec3.ZERO, n = 5))
        for (i in 0 until 400) {
            val t = i / 399.0
            pts += world(t * l / 2, -w / 2, 0.15)          // half of one long edge
            pts += world(l / 2, -w / 2 + t * w / 2, 0.15)  // half of the adjacent short edge
        }
        val box = BoxFitter.fitUpright(pts, trim = 0.0)!!
        assertEquals(l, box.length, 1e-6)
        assertEquals(w, box.width, 1e-6)
        assertEquals(0.30, box.height, 1e-6)
    }

    @Test
    fun hullAndRectOfSquare() {
        val square = listOf(P2(0.0, 0.0), P2(1.0, 0.0), P2(1.0, 1.0), P2(0.0, 1.0), P2(0.5, 0.5), P2(0.5, 0.0))
        val hull = BoxFitter.convexHull(square)
        assertEquals(4, hull.size)
        val r = BoxFitter.minAreaRect(hull)
        assertEquals(1.0, r.along * r.across, 1e-12)
        assertEquals(0.5, r.ca, 1e-12)
        assertEquals(0.5, r.cb, 1e-12)
    }

    @Test
    fun tooFewPoints() {
        assertNull(BoxFitter.fitUpright(List(5) { Vec3.ZERO }))
    }
}
