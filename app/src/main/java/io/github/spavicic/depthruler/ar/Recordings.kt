package io.github.spavicic.depthruler.ar

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SessionMode { LIVE, RECORDING, PLAYBACK }

/** Session-level UI state owned by MainActivity (main thread). */
data class SessionUi(
    val mode: SessionMode = SessionMode.LIVE,
    /** File being recorded or played back. */
    val file: File? = null,
    /** SystemClock.elapsedRealtime() at recording start. */
    val recordingSince: Long = 0L,
    val recordings: List<File> = emptyList(),
    val showRecordings: Boolean = false,
    val message: String? = null,
)

/**
 * ARCore MP4 datasets (camera video + IMU + ARCore metadata), stored in app-specific external
 * storage so they can be copied over USB:
 *   Android/data/io.github.spavicic.depthruler/files/recordings/
 */
class RecordingStore(context: Context) {

    val dir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "recordings").apply { mkdirs() }

    fun newFile(): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return File(dir, "rec-$stamp.mp4")
    }

    /** Newest first; empty or unfinished files are skipped. */
    fun list(): List<File> =
        dir.listFiles { f -> f.isFile && f.extension == "mp4" && f.length() > 0 }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
}
