package io.github.spavicic.depthruler.measure

enum class MeasureMode { LINE, AREA }

/** A world point projected into view pixels. [visible] is false when it is behind the camera. */
data class ScreenPoint(val x: Float, val y: Float, val visible: Boolean)

data class MeasureUiState(
    val tracking: Boolean = false,
    val hint: String? = "Starting camera…",
    val depthEnabled: Boolean = false,
    val mode: MeasureMode = MeasureMode.LINE,
    /** Placed points, in view pixels. */
    val points: List<ScreenPoint> = emptyList(),
    /** Segment lengths in metres; in AREA mode with >= 3 points includes the closing segment. */
    val segmentLengths: List<Double> = emptyList(),
    val areaM2: Double? = null,
    /** Whether the centre reticle currently hits a surface. */
    val reticleHit: Boolean = false,
    /** Camera-to-surface distance at the reticle, metres. */
    val reticleDistance: Double? = null,
    /** Live "rubber band" from the last point to the reticle. */
    val livePoint: ScreenPoint? = null,
    val liveLength: Double? = null,
    /** Playback dataset reached its end (session keeps the last frame). */
    val playbackFinished: Boolean = false,
) {
    val totalLength: Double get() = segmentLengths.sum()
}
