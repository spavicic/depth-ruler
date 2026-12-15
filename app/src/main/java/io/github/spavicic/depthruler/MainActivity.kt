package io.github.spavicic.depthruler

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.ar.core.ArCoreApk
import com.google.ar.core.RecordingConfig
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.PlaybackFailedException
import com.google.ar.core.exceptions.RecordingFailedException
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import io.github.spavicic.depthruler.ar.ArRenderer
import io.github.spavicic.depthruler.ar.ArSessionConfig
import io.github.spavicic.depthruler.ar.MeasureController
import io.github.spavicic.depthruler.ar.RecordingStore
import io.github.spavicic.depthruler.ar.SessionMode
import io.github.spavicic.depthruler.ar.SessionUi
import io.github.spavicic.depthruler.ui.DepthRulerTheme
import io.github.spavicic.depthruler.ui.MeasureScreen
import io.github.spavicic.depthruler.ui.SessionActions
import java.io.File

/**
 * Owns the ARCore session lifecycle: camera permission -> ARCore install -> Session -> resume/pause,
 * plus MP4 recording and playback. Switching between live and playback recreates the session.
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
    private lateinit var store: RecordingStore
    private val sessionUi = mutableStateOf(SessionUi())
    /** Dataset to play when the session is (re)created; null = live camera. */
    private var playbackFile: File? = null

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) fatalMessage.value = "Camera permission is required to measure."
            // On grant, onResume() runs again and creates the session.
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = RecordingStore(this)
        sessionUi.value = SessionUi(recordings = store.list())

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
                val ui by sessionUi
                MeasureScreen(
                    surfaceView = surfaceView,
                    state = state,
                    fatalMessage = fatal ?: ui.message,
                    sessionUi = ui,
                    sessionActions = sessionActions,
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
        // RecordingConfig.setAutoStopOnPause(true) finalizes the file when the session pauses.
        if (sessionUi.value.mode == SessionMode.RECORDING) {
            sessionUi.value = sessionUi.value.copy(mode = SessionMode.LIVE, file = null)
        }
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
            playbackFile?.let { file ->
                try {
                    // Must be set while the session is paused (i.e. before the first resume).
                    newSession.setPlaybackDatasetUri(Uri.fromFile(file))
                } catch (e: PlaybackFailedException) {
                    newSession.close()
                    playbackFile = null
                    sessionUi.value = sessionUi.value.copy(
                        mode = SessionMode.LIVE,
                        file = null,
                        message = "Cannot play ${file.name}: ${e.message}",
                    )
                    return false
                }
            }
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

    // --- Recording & playback (main thread) ---

    private val sessionActions by lazy {
        SessionActions(
            startRecording = ::startRecording,
            stopRecording = ::stopRecording,
            showRecordings = { show ->
                sessionUi.value = sessionUi.value.copy(showRecordings = show, recordings = store.list())
            },
            play = { file -> restartSession(file) },
            share = ::shareRecording,
            delete = ::deleteRecording,
            goLive = { restartSession(null) },
        )
    }

    private fun startRecording() {
        val s = session ?: return
        if (sessionUi.value.mode != SessionMode.LIVE) return
        val file = store.newFile()
        try {
            val config = RecordingConfig(s)
                .setMp4DatasetUri(Uri.fromFile(file))
                .setAutoStopOnPause(true)
            s.startRecording(config)
            sessionUi.value = sessionUi.value.copy(
                mode = SessionMode.RECORDING,
                file = file,
                recordingSince = SystemClock.elapsedRealtime(),
                message = null,
            )
        } catch (e: RecordingFailedException) {
            sessionUi.value = sessionUi.value.copy(message = "Recording failed: ${e.message}")
        }
    }

    private fun stopRecording() {
        try {
            session?.stopRecording()
        } catch (e: RecordingFailedException) {
            sessionUi.value = sessionUi.value.copy(message = "Stop recording failed: ${e.message}")
        }
        sessionUi.value = sessionUi.value.copy(mode = SessionMode.LIVE, file = null, recordings = store.list())
    }

    /** Recreates the session, either live ([file] == null) or replaying [file]. */
    private fun restartSession(file: File?) {
        if (sessionUi.value.mode == SessionMode.RECORDING) stopRecording()
        surfaceView.onPause() // blocks until the GL thread has paused
        session?.pause()
        closeSession()

        playbackFile = file
        sessionUi.value = sessionUi.value.copy(
            mode = if (file != null) SessionMode.PLAYBACK else SessionMode.LIVE,
            file = file,
            showRecordings = false,
            message = null,
        )
        // If the dataset cannot be opened, createSession() clears playbackFile; fall back to live.
        if (!createSession() && !(file != null && playbackFile == null && createSession())) return
        try {
            session?.resume()
        } catch (e: CameraNotAvailableException) {
            fatalMessage.value = "Camera not available. Close other camera apps and retry."
            closeSession()
            return
        }
        surfaceView.onResume()
    }

    private fun shareRecording(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("video/mp4")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, file.name))
    }

    private fun deleteRecording(file: File) {
        if (file == sessionUi.value.file) return // in use
        file.delete()
        sessionUi.value = sessionUi.value.copy(recordings = store.list())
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
