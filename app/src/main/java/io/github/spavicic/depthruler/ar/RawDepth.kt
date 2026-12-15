package io.github.spavicic.depthruler.ar

import android.graphics.RectF
import io.github.spavicic.depthruler.measure.Vec3
import com.google.ar.core.Frame
import com.google.ar.core.exceptions.NotYetAvailableException
import java.nio.ByteOrder

/**
 * Stage-2/3 building block: turns ARCore raw depth into world-space points.
 *
 * Raw depth is a 16-bit image in millimetres (0 = no estimate) with a matching 8-bit confidence
 * image (0–255). It is aligned with the camera texture, so texture intrinsics are scaled to the
 * depth resolution. Camera.getPose() is image-readout aligned (+X right, +Y up, -Z forward),
 * which matches the unprojection below.
 *
 * Must be called on the GL thread with the frame returned by the current Session.update().
 */
object RawDepth {

    /**
     * @param minConfidence 0–255; ~200+ keeps only reliable pixels.
     * @param stride        pixel step in both directions (depth is ~160x90–640x480 depending on device).
     * @param roi           region in normalized texture coordinates (0..1), null = whole image.
     *                      Convert from view pixels with [Frame.transformCoordinates2d]
     *                      (VIEW -> TEXTURE_NORMALIZED).
     */
    fun worldPoints(
        frame: Frame,
        minConfidence: Int = 200,
        stride: Int = 2,
        roi: RectF? = null,
    ): List<Vec3> {
        val out = ArrayList<Vec3>()
        try {
            frame.acquireRawDepthImage16Bits().use { depth ->
                frame.acquireRawDepthConfidenceImage().use { confidence ->
                    val intrinsics = frame.camera.textureIntrinsics
                    val focal = intrinsics.focalLength
                    val principal = intrinsics.principalPoint
                    val dims = intrinsics.imageDimensions

                    val w = depth.width
                    val h = depth.height
                    val sx = w.toFloat() / dims[0]
                    val sy = h.toFloat() / dims[1]
                    val fx = focal[0] * sx
                    val fy = focal[1] * sy
                    val cx = principal[0] * sx
                    val cy = principal[1] * sy

                    val dPlane = depth.planes[0]
                    val dBuf = dPlane.buffer.order(ByteOrder.nativeOrder())
                    val dRow = dPlane.rowStride
                    val dPix = dPlane.pixelStride

                    val cPlane = confidence.planes[0]
                    val cBuf = cPlane.buffer
                    val cRow = cPlane.rowStride
                    val cPix = cPlane.pixelStride

                    // Column-major 4x4, camera -> world.
                    val m = FloatArray(16)
                    frame.camera.pose.toMatrix(m, 0)

                    val x0 = ((roi?.left ?: 0f) * w).toInt().coerceIn(0, w)
                    val x1 = ((roi?.right ?: 1f) * w).toInt().coerceIn(0, w)
                    val y0 = ((roi?.top ?: 0f) * h).toInt().coerceIn(0, h)
                    val y1 = ((roi?.bottom ?: 1f) * h).toInt().coerceIn(0, h)

                    for (v in y0 until y1 step stride) {
                        for (u in x0 until x1 step stride) {
                            val conf = cBuf.get(v * cRow + u * cPix).toInt() and 0xFF
                            if (conf < minConfidence) continue
                            val mm = dBuf.getShort(v * dRow + u * dPix).toInt() and 0xFFFF
                            if (mm == 0) continue

                            val d = mm / 1000f
                            val xc = (u - cx) / fx * d
                            val yc = (cy - v) / fy * d
                            val zc = -d

                            out += Vec3(
                                (m[0] * xc + m[4] * yc + m[8] * zc + m[12]).toDouble(),
                                (m[1] * xc + m[5] * yc + m[9] * zc + m[13]).toDouble(),
                                (m[2] * xc + m[6] * yc + m[10] * zc + m[14]).toDouble(),
                            )
                        }
                    }
                }
            }
        } catch (_: NotYetAvailableException) {
            // Depth needs a few frames of motion before the first estimate.
            return emptyList()
        }
        return out
    }
}
