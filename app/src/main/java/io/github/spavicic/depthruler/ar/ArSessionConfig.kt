package io.github.spavicic.depthruler.ar

import com.google.ar.core.Config
import com.google.ar.core.Session

object ArSessionConfig {

    /**
     * Configures the session for measuring.
     *
     * DepthMode.AUTOMATIC (rather than RAW_DEPTH_ONLY) is used because it enables depth hit-tests
     * (DepthPoint results on texture-poor surfaces) *and* still exposes raw depth + confidence.
     *
     * @return true if depth is enabled on this device.
     */
    fun configure(session: Session): Boolean {
        val depthSupported = session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
        val config = Config(session).apply {
            focusMode = Config.FocusMode.AUTO
            planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            depthMode = if (depthSupported) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
        }
        session.configure(config)
        return depthSupported
    }
}
