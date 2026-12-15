package io.github.spavicic.depthruler.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.spavicic.depthruler.ar.SessionMode
import io.github.spavicic.depthruler.ar.SessionUi
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

private val RecRed = Color(0xFFE53935)

/** Callbacks for recording/playback; all run on the main thread. */
class SessionActions(
    val startRecording: () -> Unit,
    val stopRecording: () -> Unit,
    val showRecordings: (Boolean) -> Unit,
    val play: (File) -> Unit,
    val share: (File) -> Unit,
    val delete: (File) -> Unit,
    val goLive: () -> Unit,
)

@Composable
fun SessionBar(ui: SessionUi, playbackFinished: Boolean, actions: SessionActions, modifier: Modifier = Modifier) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (ui.mode) {
            SessionMode.LIVE -> {
                OutlinedButton(onClick = actions.startRecording) { Text("● Rec", color = RecRed) }
                OutlinedButton(onClick = { actions.showRecordings(true) }) { Text("Recordings") }
            }
            SessionMode.RECORDING -> {
                Button(
                    onClick = actions.stopRecording,
                    colors = ButtonDefaults.buttonColors(containerColor = RecRed),
                ) { Text("■ Stop  ${elapsedLabel(ui.recordingSince)}") }
            }
            SessionMode.PLAYBACK -> {
                Text(
                    (if (playbackFinished) "Finished: " else "▶ ") + (ui.file?.nameWithoutExtension ?: ""),
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .background(Color(0xCC000000), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                if (playbackFinished) {
                    ui.file?.let { f -> OutlinedButton(onClick = { actions.play(f) }) { Text("Replay") } }
                }
                Button(onClick = actions.goLive) { Text("Live") }
            }
        }
    }
}

@Composable
private fun elapsedLabel(since: Long): String {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(since) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    val s = ((now - since) / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

@Composable
fun RecordingsDialog(ui: SessionUi, actions: SessionActions) {
    if (!ui.showRecordings) return
    AlertDialog(
        onDismissRequest = { actions.showRecordings(false) },
        confirmButton = { TextButton(onClick = { actions.showRecordings(false) }) { Text("Close") } },
        title = { Text("Recordings") },
        text = {
            if (ui.recordings.isEmpty()) {
                Text("No recordings yet. Press ● Rec while live, move around the object, then Stop.")
            } else {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    ui.recordings.forEach { f -> RecordingRow(f, actions) }
                }
            }
        },
    )
}

@Composable
private fun RecordingRow(file: File, actions: SessionActions) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { actions.play(file) }
            .padding(vertical = 8.dp),
    ) {
        Text(file.nameWithoutExtension, fontWeight = FontWeight.Medium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                String.format(Locale.US, "%.1f MB", file.length() / 1_048_576.0),
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { actions.play(file) }) { Text("Play") }
            TextButton(onClick = { actions.share(file) }) { Text("Share") }
            TextButton(onClick = { actions.delete(file) }) { Text("Delete") }
        }
    }
}
