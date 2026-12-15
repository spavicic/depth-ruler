package io.github.spavicic.depthruler.ar

import android.opengl.Matrix
import io.github.spavicic.depthruler.measure.Geometry
import io.github.spavicic.depthruler.measure.MeasureMode
import io.github.spavicic.depthruler.measure.MeasureUiState
import io.github.spavicic.depthruler.measure.ScreenPoint
import io.github.spavicic.depthruler.measure.Vec3
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.PlaybackStatus
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.RecordingStatus
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Owns the measurement anchors. UI calls the command methods from the main thread; all ARCore work
 * happens in [onFrame] on the GL thread. State is published once per frame.
 */
class MeasureController {

    private sealed interface Command {
        data object AddPoint : Command
        data object Undo : Command
        data object Clear : Command
        data class SetMode(val mode: MeasureMode) : Command
    }

    private val commands = ConcurrentLinkedQueue<Command>()
    private val _state = MutableStateFlow(MeasureUiState())
    val state: StateFlow<MeasureUiState> = _state.asStateFlow()

    @Volatile
    var depthEnabled: Boolean = false

    // GL-thread state.
    private val anchors = ArrayList<Anchor>()
    private var mode = MeasureMode.LINE
    private val view = FloatArray(16)
    private val proj = FloatArray(16)
    private val viewProj = FloatArray(16)
    private val world4 = FloatArray(4)
    private val clip4 = FloatArray(4)

    // --- UI thread API ---
    fun addPoint() { commands.add(Command.AddPoint) }
    fun undo() { commands.add(Command.Undo) }
    fun clear() { commands.add(Command.Clear) }
    fun setMode(mode: MeasureMode) { commands.add(Command.SetMode(mode)) }

    /** Call when the session is closed; anchors become invalid. */
    fun reset() {
        commands.clear()
        anchors.clear()
        _state.value = MeasureUiState(mode = mode)
    }

    fun reportError(message: String) {
        _state.value = _state.value.copy(tracking = false, hint = message)
    }

    // --- GL thread ---
    fun onFrame(session: Session, frame: Frame, viewWidth: Int, viewHeight: Int) {
        val camera = frame.camera
        val tracking = camera.trackingState == TrackingState.TRACKING
        val hit = if (tracking) hitTest(frame, camera, viewWidth / 2f, viewHeight / 2f) else null

        while (true) {
            when (val cmd = commands.poll() ?: break) {
                Command.AddPoint -> hit?.let { anchors += it.createAnchor() }
                Command.Undo -> anchors.removeLastOrNull()?.detach()
                Command.Clear -> {
                    anchors.forEach { it.detach() }
                    anchors.clear()
                }
                is Command.SetMode -> mode = cmd.mode
            }
        }
        anchors.removeAll { it.trackingState == TrackingState.STOPPED }

        camera.getViewMatrix(view, 0)
        camera.getProjectionMatrix(proj, 0, NEAR_M, FAR_M)
        Matrix.multiplyMM(viewProj, 0, proj, 0, view, 0)

        val world = anchors.map { it.pose.toVec3() }
        val closed = mode == MeasureMode.AREA
        val hitWorld = hit?.hitPose?.toVec3()
        val showLive = hitWorld != null && world.isNotEmpty()

        _state.value = MeasureUiState(
            tracking = tracking,
            hint = hintFor(session, camera, tracking),
            depthEnabled = depthEnabled,
            mode = mode,
            points = world.map { project(it, viewWidth, viewHeight) },
            segmentLengths = Geometry.segmentLengths(world, closed),
            areaM2 = if (closed && world.size >= 3) Geometry.polygonArea(world) else null,
            reticleHit = hit != null,
            reticleDistance = hit?.distance?.toDouble(),
            livePoint = if (showLive) project(hitWorld!!, viewWidth, viewHeight) else null,
            liveLength = if (showLive) Geometry.distance(world.last(), hitWorld!!) else null,
            playbackFinished = session.playbackStatus == PlaybackStatus.FINISHED,
        )
    }

    /** First usable hit along the ray: plane inside its polygon and facing the camera, depth point, or oriented feature point. */
    private fun hitTest(frame: Frame, camera: Camera, x: Float, y: Float): HitResult? =
        frame.hitTest(x, y).firstOrNull { hit ->
            when (val t = hit.trackable) {
                is Plane -> t.isPoseInPolygon(hit.hitPose) && cameraAbovePlane(hit.hitPose, camera.pose)
                is DepthPoint -> true
                is Point -> t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL
                else -> false
            }
        }

    private fun cameraAbovePlane(planePose: Pose, cameraPose: Pose): Boolean {
        val normal = FloatArray(3)
        planePose.getTransformedAxis(1, 1f, normal, 0)
        val d = (cameraPose.tx() - planePose.tx()) * normal[0] +
            (cameraPose.ty() - planePose.ty()) * normal[1] +
            (cameraPose.tz() - planePose.tz()) * normal[2]
        return d > 0f
    }

    private fun project(p: Vec3, w: Int, h: Int): ScreenPoint {
        world4[0] = p.x.toFloat(); world4[1] = p.y.toFloat(); world4[2] = p.z.toFloat(); world4[3] = 1f
        Matrix.multiplyMV(clip4, 0, viewProj, 0, world4, 0)
        val cw = clip4[3]
        if (cw <= 1e-6f) return ScreenPoint(0f, 0f, visible = false)
        val nx = clip4[0] / cw
        val ny = clip4[1] / cw
        return ScreenPoint((nx + 1f) * 0.5f * w, (1f - ny) * 0.5f * h, visible = true)
    }

    private fun hintFor(session: Session, camera: Camera, tracking: Boolean): String? {
        if (session.recordingStatus == RecordingStatus.IO_ERROR) return "Recording failed (I/O error)"
        if (session.playbackStatus == PlaybackStatus.IO_ERROR) return "Playback failed (I/O error)"
        if (!tracking) {
            return when (camera.trackingFailureReason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> "Too dark – find better lighting"
                TrackingFailureReason.EXCESSIVE_MOTION -> "Moving too fast – slow down"
                TrackingFailureReason.INSUFFICIENT_FEATURES -> "Aim at a textured surface"
                TrackingFailureReason.CAMERA_UNAVAILABLE -> "Camera unavailable"
                TrackingFailureReason.BAD_STATE -> "Tracking lost – restart the app"
                else -> "Move the phone slowly to start tracking"
            }
        }
        val hasPlane = session.getAllTrackables(Plane::class.java)
            .any { it.trackingState == TrackingState.TRACKING }
        return if (!hasPlane && !depthEnabled) "Move slowly to detect surfaces" else null
    }

    private fun Pose.toVec3() = Vec3(tx().toDouble(), ty().toDouble(), tz().toDouble())

    private companion object {
        const val NEAR_M = 0.05f
        const val FAR_M = 100f
    }
}
