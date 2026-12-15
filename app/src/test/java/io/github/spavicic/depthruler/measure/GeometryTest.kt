package io.github.spavicic.depthruler.measure

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class GeometryTest {

    private val eps = 1e-9

    @Test
    fun distance345() {
        assertEquals(5.0, Geometry.distance(Vec3(0.0, 0.0, 0.0), Vec3(3.0, 4.0, 0.0)), eps)
    }

    @Test
    fun segmentLengthsOpenAndClosed() {
        val sq = listOf(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 0.0, 0.0), Vec3(1.0, 0.0, 1.0), Vec3(0.0, 0.0, 1.0))
        assertEquals(listOf(1.0, 1.0, 1.0), Geometry.segmentLengths(sq))
        assertEquals(4.0, Geometry.segmentLengths(sq, closed = true).sum(), eps)
        assertEquals(emptyList<Double>(), Geometry.segmentLengths(sq.take(1)))
    }

    @Test
    fun areaOfFloorSquare() {
        val sq = listOf(Vec3(0.0, 0.0, 0.0), Vec3(2.0, 0.0, 0.0), Vec3(2.0, 0.0, 3.0), Vec3(0.0, 0.0, 3.0))
        assertEquals(6.0, Geometry.polygonArea(sq), eps)
        assertEquals(6.0, Geometry.polygonArea(sq.reversed()), eps)
    }

    @Test
    fun areaIsOrientationAndOriginInvariant() {
        // Unit square tilted 40° about X and shifted far from the origin.
        val a = Math.toRadians(40.0)
        val offset = Vec3(100.0, -5.0, 42.0)
        val sq = listOf(
            Vec3(0.0, 0.0, 0.0), Vec3(1.0, 0.0, 0.0), Vec3(1.0, sin(a), cos(a)), Vec3(0.0, sin(a), cos(a)),
        ).map { it + offset }
        assertEquals(1.0, Geometry.polygonArea(sq), 1e-9)
    }

    @Test
    fun triangleArea() {
        val t = listOf(Vec3(0.0, 0.0, 0.0), Vec3(4.0, 0.0, 0.0), Vec3(0.0, 3.0, 0.0))
        assertEquals(6.0, Geometry.polygonArea(t), eps)
    }

    @Test
    fun formatting() {
        assertEquals("42.3 cm", Format.length(0.423))
        assertEquals("1.50 m", Format.length(1.5))
        assertEquals("2500 cm²", Format.area(0.25))
        assertEquals("2.50 m²", Format.area(2.5))
    }
}
