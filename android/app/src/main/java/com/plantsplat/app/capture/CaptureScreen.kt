package com.plantsplat.app.capture

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.plantsplat.app.data.ScanRepository
import java.util.Locale

private val Green = Color(0xFF7AC74F)
private val Panel = Color(0xB3000000)

@Composable
fun CaptureScreen(repository: ScanRepository, onFinished: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPermission = it }
    LaunchedEffect(Unit) { if (!hasPermission) launcher.launch(Manifest.permission.CAMERA) }

    if (hasPermission) {
        CaptureContent(context as Activity, repository, onFinished, onBack)
    } else {
        Column(
            Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Camera permission is needed to capture the plant.", color = Color.White)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("Grant permission") }
            TextButton(onClick = onBack) { Text("Back") }
        }
    }
}

@Composable
private fun CaptureContent(
    activity: Activity,
    repository: ScanRepository,
    onFinished: (String) -> Unit,
    onBack: () -> Unit,
) {
    val controller = remember { ArCaptureController(activity, repository) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> controller.onResume()
                Lifecycle.Event.ON_PAUSE -> controller.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.onPause()
            controller.close()
        }
    }

    val ui by controller.state.collectAsStateWithLifecycle()

    LaunchedEffect(ui.phase, ui.scanId) {
        val id = ui.scanId
        if (ui.phase == CapturePhase.DONE && id != null) onFinished(id)
    }
    // While recording, Back stops and saves instead of discarding the capture.
    BackHandler(enabled = ui.phase == CapturePhase.RECORDING) { controller.stopRecording() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { controller.surfaceView }, modifier = Modifier.fillMaxSize())

        // Scan-centre marker projected from 3D.
        ui.centerScreen?.let { p ->
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Green, radius = 22.dp.toPx(), center = Offset(p.x, p.y), style = Stroke(3.dp.toPx()))
                drawCircle(Green, radius = 4.dp.toPx(), center = Offset(p.x, p.y))
            }
        }

        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            TopPanel(ui)
            Spacer(Modifier.weight(1f))
            BottomPanel(ui, controller)
        }

        if (ui.phase == CapturePhase.FINALIZING) {
            Box(Modifier.fillMaxSize().background(Color(0xCC000000)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Green)
                    Spacer(Modifier.height(12.dp))
                    Text("Writing images, poses and points…", color = Color.White)
                }
            }
        }

        if (ui.phase == CapturePhase.ERROR) {
            AlertDialog(
                onDismissRequest = onBack,
                confirmButton = { TextButton(onClick = onBack) { Text("Back") } },
                title = { Text("Capture problem") },
                text = { Text(ui.error ?: "Unknown error") },
            )
        }
    }
}

@Composable
private fun TopPanel(ui: CaptureUiState) {
    Column(
        Modifier.fillMaxWidth().padding(12.dp).background(Panel, RoundedCornerShape(12.dp)).padding(12.dp),
    ) {
        Text(ui.hint, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        if (ui.phase == CapturePhase.RECORDING) {
            Spacer(Modifier.height(8.dp))
            val remaining = ((ui.maxDurationMs - ui.elapsedMs).coerceAtLeast(0) / 1000).toInt()
            LinearProgressIndicator(
                progress = { (ui.elapsedMs.toFloat() / ui.maxDurationMs).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = if (remaining <= 15) Color(0xFFFF7043) else Green,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                String.format(
                    Locale.US, "%s / %s   •   %d keyframes (%d saved)   •   %d points   •   %d blurry skipped",
                    mmss(ui.elapsedMs), mmss(ui.maxDurationMs), ui.keyframes, ui.savedFrames, ui.points, ui.blurRejected,
                ),
                color = Color.White, fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun BottomPanel(ui: CaptureUiState, controller: ArCaptureController) {
    Row(
        Modifier.fillMaxWidth().padding(12.dp).background(Panel, RoundedCornerShape(16.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CoverageRing(ui.coverageGrid, Modifier.size(96.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                String.format(Locale.US, "side %d%% · mid %d%% · top %d%%",
                    (ui.coverage[0] * 100).toInt(), (ui.coverage[1] * 100).toInt(), (ui.coverage[2] * 100).toInt()),
                color = Color.White, fontSize = 10.sp,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (ui.phase != CapturePhase.RECORDING) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Autofocus", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(checked = ui.autofocus, onCheckedChange = { controller.setAutofocus(it) })
                }
                Text(ui.cameraInfo, color = Color(0xFFBDBDBD), fontSize = 10.sp)
            } else {
                Text("Keep the plant inside the frame.\nMove slowly; avoid fast turns.", color = Color.White, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        val recording = ui.phase == CapturePhase.RECORDING
        val canStart = ui.phase == CapturePhase.READY && ui.centerSet
        Button(
            onClick = { if (recording) controller.stopRecording() else controller.startRecording() },
            enabled = recording || canStart,
            shape = CircleShape,
            modifier = Modifier.size(72.dp),
            colors = ButtonDefaults.buttonColors(containerColor = if (recording) Color(0xFFD32F2F) else Color(0xFFE53935)),
        ) {
            Text(if (recording) "■" else "●", fontSize = 26.sp, color = Color.White)
        }
    }
}

/**
 * Top-down coverage map: outer ring = side views (<20°), middle = oblique (20–45°), inner = top-down (>45°).
 * Each ring has 24 sectors of 15°; a sector turns green once a keyframe was captured from that direction.
 */
@Composable
fun CoverageRing(grid: List<List<Boolean>>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val r = size.minDimension / 2f
        val stroke = r * 0.22f
        val radii = listOf(r - stroke * 0.5f, r - stroke * 1.6f, r - stroke * 2.7f)
        for (band in 0 until 3) {
            val rr = radii[band]
            val sectors = grid.getOrNull(band) ?: continue
            val sweep = 360f / sectors.size
            sectors.forEachIndexed { i, covered ->
                drawArc(
                    color = if (covered) Green else Color(0x55FFFFFF),
                    startAngle = -90f + i * sweep + 1f,
                    sweepAngle = sweep - 2f,
                    useCenter = false,
                    topLeft = Offset(center.x - rr, center.y - rr),
                    size = Size(rr * 2, rr * 2),
                    style = Stroke(width = stroke * 0.85f),
                )
            }
        }
    }
}

private fun mmss(ms: Long): String {
    val s = (ms / 1000).toInt()
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}
