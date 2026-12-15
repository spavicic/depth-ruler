package io.github.spavicic.depthruler.ar

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.SessionPausedException
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * GL render loop: session.update() -> camera background -> measurement state.
 * The session is owned by the Activity and read through [sessionProvider].
 */
class ArRenderer(
    private val controller: MeasureController,
    private val sessionProvider: () -> Session?,
    private val rotationProvider: () -> Int,
) : GLSurfaceView.Renderer {

    private val background = BackgroundRenderer()
    private var width = 0
    private var height = 0
    private var viewportChanged = false
    private var boundSession: Session? = null

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        background.createOnGlThread()
        boundSession = null // new GL context -> new texture, rebind
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        this.width = width
        this.height = height
        viewportChanged = true
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val session = sessionProvider() ?: return
        if (width == 0 || height == 0) return

        if (session !== boundSession) {
            session.setCameraTextureName(background.textureId)
            boundSession = session
            viewportChanged = true
        }
        if (viewportChanged) {
            session.setDisplayGeometry(rotationProvider(), width, height)
            viewportChanged = false
        }

        try {
            val frame = session.update()
            background.draw(frame)
            controller.onFrame(session, frame, width, height)
        } catch (e: SessionPausedException) {
            // Race between Activity.onPause and the last GL frame; ignore.
        } catch (e: CameraNotAvailableException) {
            controller.reportError("Camera not available. Restart the app.")
        } catch (t: Throwable) {
            Log.e(TAG, "Frame failed", t)
        }
    }

    private companion object {
        const val TAG = "ArRenderer"
    }
}
