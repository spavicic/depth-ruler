package io.github.spavicic.depthruler.ui

import android.opengl.GLSurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.spavicic.depthruler.ar.SessionUi
import io.github.spavicic.depthruler.measure.Format
import io.github.spavicic.depthruler.measure.MeasureMode
import io.github.spavicic.depthruler.measure.MeasureUiState

@Composable
fun DepthRulerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(), content = content)
}

@Composable
fun MeasureScreen(
    surfaceView: GLSurfaceView,
    state: MeasureUiState,
    fatalMessage: String?,
    sessionUi: SessionUi,
    sessionActions: SessionActions,
    onAddPoint: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onModeChange: (MeasureMode) -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Camera + overlay share the same bounds so view-pixel coordinates line up.
        AndroidView(factory = { surfaceView }, modifier = Modifier.fillMaxSize())
        MeasureOverlay(state, Modifier.fillMaxSize())

        TopBar(state, Modifier.align(Alignment.TopCenter))

        if (fatalMessage != null) {
            Text(
                fatalMessage,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(12.dp))
                    .padding(16.dp),
            )
        }

        BottomBar(
            state = state,
            sessionUi = sessionUi,
            sessionActions = sessionActions,
            onAddPoint = onAddPoint,
            onUndo = onUndo,
            onClear = onClear,
            onModeChange = onModeChange,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        RecordingsDialog(sessionUi, sessionActions)
    }
}

@Composable
private fun TopBar(state: MeasureUiState, modifier: Modifier) {
    Column(
        modifier.statusBarsPadding().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val readout = when {
            state.mode == MeasureMode.AREA && state.areaM2 != null ->
                "${Format.area(state.areaM2)} · perimeter ${Format.length(state.totalLength)}"
            state.segmentLengths.isNotEmpty() -> "Total ${Format.length(state.totalLength)}"
            else -> null
        }
        if (readout != null) {
            Text(
                readout,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(Color(0xCC000000), RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        val sub = buildList {
            state.hint?.let { add(it) }
            state.reticleDistance?.let { add("Range ${Format.length(it)}") }
            add(if (state.depthEnabled) "Depth: on" else "Depth: unsupported")
        }.joinToString("  ·  ")
        Text(sub, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun BottomBar(
    state: MeasureUiState,
    sessionUi: SessionUi,
    sessionActions: SessionActions,
    onAddPoint: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onModeChange: (MeasureMode) -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SessionBar(sessionUi, state.playbackFinished, sessionActions, Modifier.padding(bottom = 10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ModeButton("Line", state.mode == MeasureMode.LINE) { onModeChange(MeasureMode.LINE) }
            ModeButton("Area", state.mode == MeasureMode.AREA) { onModeChange(MeasureMode.AREA) }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onUndo, enabled = state.points.isNotEmpty()) { Text("Undo") }
            Button(
                onClick = onAddPoint,
                enabled = state.tracking && state.reticleHit,
                shape = CircleShape,
                modifier = Modifier.size(72.dp),
            ) { Text("+", fontSize = 28.sp) }
            TextButton(onClick = onClear, enabled = state.points.isNotEmpty()) { Text("Clear") }
        }
    }
}

@Composable
private fun ModeButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick) { Text(label) }
    else OutlinedButton(onClick = onClick) { Text(label) }
}
