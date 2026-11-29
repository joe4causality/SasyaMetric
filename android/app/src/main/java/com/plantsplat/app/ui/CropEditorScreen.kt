package com.plantsplat.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import com.plantsplat.app.core.CropBox
import com.plantsplat.app.core.CropPreview
import com.plantsplat.app.core.SplatCloud
import com.plantsplat.app.core.SplatCrop
import com.plantsplat.app.core.SplatPly
import com.plantsplat.app.data.ScanRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.max

/** Everything the crop editor needs, loaded once. */
private class CropEditorData(
    val focus: DoubleArray,
    val positions: FloatArray,
    val opacityLogit: FloatArray,
    val cloud: SplatCloud,
    val initialBox: CropBox,
    val initialSource: String,
    val photos: List<EditorPhoto>,
    val unitScale: Double,
) {
    val total: Int get() = positions.size / 3

    companion object {
        /** Blocking: reads the full model, the scan's cameras and four photos. */
        fun load(repository: ScanRepository, scanId: String): CropEditorData {
            val model = repository.modelFile(scanId) ?: throw IllegalStateException("this scan has no trained model yet")
            val focus = repository.focusPoint(scanId) ?: throw IllegalStateException("scan.json has no focus point (scan_center)")
            val ply = SplatPly.open(model)
            val pos = ply.positions()
            val logit = ply.floats("opacity")
            val cloud = SplatCloud.load(ply, focus)
            val box = repository.cropBox(scanId) ?: SplatCrop.defaultBox(focus)
            val source = repository.modelInfo(scanId)?.optJSONObject("crop")?.optString("source")
                ?.takeIf { it.isNotEmpty() } ?: SplatCrop.SOURCE_DEFAULT
            val s = repository.scaleInfo(scanId)?.optDouble("scale")?.takeIf { !it.isNaN() && it > 0 } ?: 1.0
            return CropEditorData(focus, pos, logit, cloud, box, source, loadEditorPhotos(File(repository.root, scanId), focus), s)
        }
    }
}

/**
 * Crop box editor. Default box: 500 mm cube centred on the focus point. The box can be resized, moved along its own
 * axes and rotated about the vertical. Top, side and isometric views (fixed at the top, tap to enlarge) and a photo
 * show it live, each with an axis frame giving the + direction of the controls. "Apply crop" writes the cropped
 * model (the full model is kept).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CropEditorScreen(repository: ScanRepository, scanId: String, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<CropEditorData?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var box by remember { mutableStateOf<CropBox?>(null) }
    var source by remember { mutableStateOf(SplatCrop.SOURCE_DEFAULT) }
    var stepIndex by remember { mutableIntStateOf(1) }
    var kept by remember { mutableStateOf<Int?>(null) }
    var views by remember { mutableStateOf<Map<CropPreview.View, ImageBitmap>>(emptyMap()) }
    var enlarged by remember { mutableStateOf<CropPreview.View?>(null) }
    var photoIndex by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmOutside by remember { mutableStateOf(false) }

    LaunchedEffect(scanId) {
        withContext(Dispatchers.IO) { runCatching { CropEditorData.load(repository, scanId) } }
            .onSuccess { data = it; box = it.initialBox; source = it.initialSource }
            .onFailure { loadError = it.message ?: it.toString() }
    }

    // Live previews and splat count; restarted (debounced) on every box change.
    LaunchedEffect(box, data) {
        val d = data ?: return@LaunchedEffect
        val b = box ?: return@LaunchedEffect
        delay(50)
        val result = withContext(Dispatchers.Default) {
            SplatCrop.countInside(d.positions, b) to renderBoxViews(d.cloud, b, d.focus)
        }
        kept = result.first
        views = toImageBitmaps(result.second)
    }

    fun applyCrop(b: CropBox) {
        working = "Applying crop…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { repository.cropModel(scanId, b, source) } }
            working = null
            r.onSuccess { onDone() }.onFailure { message = "Crop failed: ${it.message}" }
        }
    }

    fun edit(change: (CropBox) -> CropBox) {
        box = box?.let(change)
        source = SplatCrop.SOURCE_MANUAL
        message = null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Crop box") },
                navigationIcon = { TextButton(onClick = onDone) { Text("←") } },
            )
        },
    ) { padding ->
        val d = data
        val b = box
        if (d == null || b == null) {
            Text(
                loadError?.let { "Cannot open the crop editor: $it" } ?: "Loading the model and photos…",
                Modifier.padding(padding).padding(16.dp),
            )
            return@Scaffold
        }
        val enabled = working == null
        val focusInside = b.contains(d.focus[0], d.focus[1], d.focus[2])
        val u = d.unitScale

        Column(Modifier.padding(padding).fillMaxSize()) {
            // ---- fixed: the three views, the legend and the count stay visible while editing
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BoxViewsHeader(views, enlarged) { enlarged = it }
                Text(
                    "Yellow: crop box (dashed: hidden edges) · white +: focus point · dimmed: removed · " +
                        "arrows: + direction of the controls (⊙ points at you) · tap a view to enlarge",
                    style = MaterialTheme.typography.bodySmall, color = EditorGrey,
                )
                Text(
                    kept?.let {
                        String.format(
                            Locale.US, "Keeps %,d of %,d splats (%.1f %%) · box %d × %d × %d mm",
                            it, d.total, 100.0 * it / max(1, d.total), mm(b.size[0], u), mm(b.size[2], u), mm(b.size[1], u),
                        )
                    } ?: "Counting…",
                    style = MaterialTheme.typography.titleSmall,
                )
                if (!focusInside) {
                    Text(
                        "⚠ The focus point (+) is outside the box, so the object you scanned is probably cut off.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            // ---- scrolling: controls and photo
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BoxControls(b, d.focus, u, stepIndex, { stepIndex = it }, enabled) { change -> edit(change) }

                PhotoBrowser(d.photos, photoIndex, { photoIndex = it }, b, d.focus, title = "Photo (arrows from the box centre)")

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { box = SplatCrop.defaultBox(d.focus); source = SplatCrop.SOURCE_DEFAULT; message = null },
                        enabled = enabled,
                    ) { Text("Reset: 500 mm cube") }
                    OutlinedButton(
                        onClick = {
                            working = "Fitting…"
                            scope.launch {
                                val r = withContext(Dispatchers.Default) {
                                    runCatching { SplatCrop.fitBox(d.positions, d.opacityLogit, d.focus) }
                                }
                                r.onSuccess { box = it; source = SplatCrop.SOURCE_FIT; message = null }
                                    .onFailure { message = "Fit to object did not work here: ${it.message}" }
                                working = null
                            }
                        },
                        enabled = enabled,
                    ) { Text("Fit to object") }
                }
                Text(
                    "Fit to object (optional): a tight box around the object standing at the focus point, with 2 cm margin.",
                    style = MaterialTheme.typography.bodySmall, color = EditorGrey,
                )
                message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Button(
                    onClick = { if (focusInside) applyCrop(b) else confirmOutside = true },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(working ?: "Apply crop") }
                Text(
                    "The full model is kept; you can come back and change the box at any time.",
                    style = MaterialTheme.typography.bodySmall, color = EditorGrey,
                )
            }
        }
        if (confirmOutside) {
            AlertDialog(
                onDismissRequest = { confirmOutside = false },
                title = { Text("Focus point outside the box") },
                text = {
                    Text(
                        "The point you aimed at while scanning is not inside this box, so the object is probably cut " +
                            "off. Apply this crop anyway?",
                    )
                },
                confirmButton = { TextButton(onClick = { confirmOutside = false; applyCrop(b) }) { Text("Apply anyway") } },
                dismissButton = { TextButton(onClick = { confirmOutside = false }) { Text("Keep editing") } },
            )
        }
    }
}
