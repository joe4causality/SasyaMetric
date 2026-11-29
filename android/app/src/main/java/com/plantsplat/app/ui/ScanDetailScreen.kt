package com.plantsplat.app.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.plantsplat.app.data.ScanInfo
import com.plantsplat.app.data.ScanRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanDetailScreen(
    repository: ScanRepository,
    scanId: String,
    onBack: () -> Unit,
    onEditCrop: () -> Unit,
    onOpenViewer: () -> Unit,
    onOpenSegments: () -> Unit,
    onOpenTraits: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scan by remember { mutableStateOf<ScanInfo?>(null) }
    var sizeMb by remember { mutableStateOf(0.0) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(scanId, reload) {
        val (info, mb) = withContext(Dispatchers.IO) { repository.get(scanId) to repository.sizeBytes(scanId) / 1e6 }
        scan = info
        sizeMb = mb
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(scanId) },
                navigationIcon = { TextButton(onClick = onBack) { Text("←") } },
            )
        },
    ) { padding ->
        val s = scan
        if (s == null) {
            Text("Loading…", Modifier.padding(padding).padding(16.dp))
        } else Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Capture", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    if (!s.complete) {
                        Text("This capture did not finish (app closed or crashed). Delete it and capture again.")
                    } else {
                        val m = s.meta!!
                        val cov = m.optJSONObject("coverage")
                        Text(
                            String.format(
                                Locale.US,
                                "Keyframes: %d   Points: %d\nDuration: %.0f s   Image: %s\nSize on device: %.0f MB\n" +
                                    "Coverage — side %.0f%%, oblique %.0f%%, top %.0f%%\nMedian camera distance: %.2f m\n" +
                                    "Device: %s %s\nCamera: %s",
                                s.keyframes, s.points, s.durationMs / 1000.0, s.imageSize, sizeMb,
                                (cov?.optDouble("side_0_20deg") ?: 0.0) * 100,
                                (cov?.optDouble("oblique_20_45deg") ?: 0.0) * 100,
                                (cov?.optDouble("top_45_90deg") ?: 0.0) * 100,
                                cov?.optDouble("median_camera_distance_m") ?: Double.NaN,
                                m.optString("device_manufacturer"), m.optString("device_model"),
                                m.optString("arcore_camera_config"),
                            ),
                        )
                    }
                }
            }

            if (s.complete) {
                QualityCard(s)
                TrainCard(
                    repository, scanId, onModelChanged = { reload++ }, onEditCrop = onEditCrop,
                    onOpenViewer = onOpenViewer, onOpenSegments = onOpenSegments, onOpenTraits = onOpenTraits,
                )
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pipeline", style = MaterialTheme.typography.titleMedium)
                    PipelineStep("1. Capture multi-view video + ARCore poses", done = s.complete, phase = null)
                    PipelineStep("2. Train 3D Gaussian Splatting on-device", done = s.status("trained"), phase = null)
                    PipelineStep("3. Pick 2 points + enter real distance (mm) → rescale", done = s.status("scaled"), phase = null)
                    PipelineStep("4. Manual 3D segmentation with categories (box, lasso)", done = s.status("segmented"), phase = null)
                    PipelineStep("5. Height, volume, surface area per segment (+ distances in the viewer)", done = s.status("measured"), phase = null)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    enabled = s.complete && !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val zip = withContext(Dispatchers.IO) { repository.exportZip(scanId) }
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", zip)
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/zip"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(send, "Share $scanId"))
                            } catch (e: Exception) {
                                Toast.makeText(context, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(if (busy) "Zipping…" else "Share ZIP") }
                OutlinedButton(onClick = { confirmDelete = true }) { Text("Delete") }
            }
            Text(
                "Dataset folder: ${s.dir.absolutePath}\nShare ZIP sends the whole scan; with the development build, " +
                    "tools/pull_scans.sh copies it to a PC (USB debugging).",
                style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A938C),
            )
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete $scanId?") },
            text = { Text("Images, poses and all results for this scan will be removed from the phone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        withContext(Dispatchers.IO) { repository.delete(scanId) }
                        onBack()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun QualityCard(s: ScanInfo) {
    val m = s.meta!!
    val cov = m.optJSONObject("coverage")?.optDouble("overall", 0.0) ?: 0.0
    val reproj = s.medianReprojPx
    val checks = listOf(
        Triple("Keyframes ≥ 80", s.keyframes >= 80, "${s.keyframes}"),
        Triple("Initial points ≥ 300", s.points >= 300, "${s.points}"),
        Triple("View coverage ≥ 60%", cov >= 0.6, String.format(Locale.US, "%.0f%%", cov * 100)),
        Triple("Pose consistency (median reprojection < 2 px)", !reproj.isNaN() && reproj < 2.0, String.format(Locale.US, "%.2f px", reproj)),
    )
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Quality checks", style = MaterialTheme.typography.titleMedium)
            checks.forEach { (label, ok, value) ->
                Text(
                    (if (ok) "✓ " else "⚠ ") + "$label — $value",
                    color = if (ok) MaterialTheme.colorScheme.primary else Color(0xFFFFB74D),
                )
            }
        }
    }
}

@Composable
private fun PipelineStep(label: String, done: Boolean, phase: Int?) {
    Text(
        (if (done) "✓ " else "○ ") + label + if (!done && phase != null) "  (coming in Phase $phase)" else "",
        color = if (done) MaterialTheme.colorScheme.primary else Color(0xFFB0B8B2),
    )
}
