package io.github.spavicic.depthruler

import android.Manifest
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import io.github.spavicic.depthruler.ar.ArRenderer
import io.github.spavicic.depthruler.ar.ArSessionConfig
import io.github.spavicic.depthruler.ar.MeasureController
import io.github.spavicic.depthruler.ui.DepthRulerTheme
import io.github.spavicic.depthruler.ui.MeasureScreen

/**
 * Owns the ARCore session lifecycle: camera permission -> ARCore install -> Session -> resume/pause.
 * Rendering and measurement run on the GLSurfaceView thread (see [ArRenderer]).
 */
class MainActivity : ComponentActivity() {

    private val controller = MeasureController()
    private lateinit var surfaceView: GLSurfaceView

    @Volatile
    private var session: Session? = null
    private var installRequested = false
    private var permissionRequested = false
    private val fatalMessage = mutableStateOf<String?>(null)

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) fatalMessage.value = "Camera permission is required to measure."
            // On grant, onResume() runs again and creates the session.
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val renderer = ArRenderer(
            controller = controller,
            sessionProvider = { session },
            rotationProvider = this::displayRotation,
        )
        surfaceView = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setWillNotDraw(false)
        }

        setContent {
            DepthRulerTheme {
                val state by controller.state.collectAsStateWithLifecycle()
                val fatal by fatalMessage
                MeasureScreen(
                    surfaceView = surfaceView,
                    state = state,
                    fatalMessage = fatal,
                    onAddPoint = controller::addPoint,
                    onUndo = controller::undo,
                    onClear = controller::clear,
                    onModeChange = controller::setMode,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (session == null && !createSession()) return

        try {
            session?.resume()
        } catch (e: CameraNotAvailableException) {
            fatalMessage.value = "Camera not available. Close other camera apps and retry."
            closeSession()
            return
        }
        surfaceView.onResume()
    }

    override fun onPause() {
        super.onPause()
        if (session != null) {
            // Stop the GL thread first so no frame calls update() on a paused session.
            surfaceView.onPause()
            session?.pause()
        }
    }

    override fun onDestroy() {
        closeSession()
        super.onDestroy()
    }

    /** @return true when a session exists after the call. */
    private fun createSession(): Boolean {
        if (!hasCameraPermission()) {
            if (!permissionRequested) {
                permissionRequested = true
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
            return false
        }
        return try {
            when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    installRequested = true
                    return false // onResume() is called again after the install flow.
                }
                ArCoreApk.InstallStatus.INSTALLED -> Unit
            }
            val newSession = Session(this)
            controller.depthEnabled = ArSessionConfig.configure(newSession)
            session = newSession
            fatalMessage.value = null
            true
        } catch (e: UnavailableException) {
            fatalMessage.value = when (e) {
                is UnavailableUserDeclinedInstallationException -> "Google Play Services for AR is required."
                is UnavailableArcoreNotInstalledException -> "Please install Google Play Services for AR."
                is UnavailableApkTooOldException -> "Please update Google Play Services for AR."
                is UnavailableSdkTooOldException -> "Please update this app."
                is UnavailableDeviceNotCompatibleException -> "This device does not support AR."
                else -> "AR is not available: ${e.message}"
            }
            false
        }
    }

    private fun closeSession() {
        session?.close()
        session = null
        controller.reset()
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun displayRotation(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: 0
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }
}
