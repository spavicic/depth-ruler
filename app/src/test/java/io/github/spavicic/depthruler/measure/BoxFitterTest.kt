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
    fun tooFewPoints() {
        assertNull(BoxFitter.fitUpright(List(5) { Vec3.ZERO }))
    }
}
