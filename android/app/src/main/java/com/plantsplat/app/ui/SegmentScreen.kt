package com.plantsplat.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.plantsplat.app.core.CropBox
import com.plantsplat.app.core.CropPreview
import com.plantsplat.app.core.LassoOp
import com.plantsplat.app.core.Segment
import com.plantsplat.app.core.SplatCloud
import com.plantsplat.app.core.SplatCrop
import com.plantsplat.app.core.SplatModel
import com.plantsplat.app.core.SplatPly
import com.plantsplat.app.core.SplatSegments
import com.plantsplat.app.data.ScanRepository
import com.plantsplat.app.viewer.SplatViewerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.sqrt

private enum class Tool { BOX, LASSO }

private val AddGreen = Color(0xFF66BB6A)
private val RemoveRed = Color(0xFFEF5350)
private val KeepCyan = Color(0xFF26C6DA)

private fun modeColor(m: LassoOp.Mode) = when (m) {
    LassoOp.Mode.ADD -> AddGreen
    LassoOp.Mode.REMOVE -> RemoveRed
    LassoOp.Mode.KEEP_INSIDE -> KeepCyan
}

private fun modeLabel(m: LassoOp.Mode) = when (m) {
    LassoOp.Mode.ADD -> "Add"
    LassoOp.Mode.REMOVE -> "Remove"
    LassoOp.Mode.KEEP_INSIDE -> "Keep inside"
}

/** Everything the segment editor needs, loaded once. */
private class SegmentData(
    val focus: DoubleArray,
    val model: SplatModel, // cropped model, ARCore frame: the frame of the boxes and lassos
    val opacityLogit: FloatArray,
    val cloud: SplatCloud,
    val cropBox: CropBox?,
    val unitScale: Double,
    val scaled: Boolean,
    val photos: List<EditorPhoto>,
    val segments: List<Segment>,
    val categories: List<String>,
) {
    val positions: FloatArray get() = model.pos
    val total: Int get() = model.n

    companion object {
        fun load(repository: ScanRepository, scanId: String): SegmentData {
            val file = repository.viewerModelFile(scanId) ?: throw IllegalStateException("this scan has no trained model yet")
            val focus = repository.focusPoint(scanId) ?: throw IllegalStateException("scan.json has no focus point (scan_center)")
            val ply = SplatPly.open(file)
            val s = repository.scaleInfo(scanId)?.optDouble("scale")?.takeIf { !it.isNaN() && it > 0 }
            return SegmentData(
                focus, SplatModel.from(ply), ply.floats("opacity"), SplatCloud.load(ply, focus), repository.cropBox(scanId),
                s ?: 1.0, s != null, loadEditorPhotos(File(repository.root, scanId), focus),
                repository.segments(scanId), repository.categories(),
            )
        }
    }
}

/**
 * Phase 4: manual 3D segmentation with boxes and lassos. Each segment = a category + running number ("Plant 2") +
 * a selection: an optional upright box, refined by outlines drawn on the 3D view (Add / Remove / Keep inside, each
 * through the whole depth). A splat belongs to the newest segment whose selection contains it. Saving writes one
 * PLY per segment.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SegmentScreen(repository: ScanRepository, scanId: String, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<SegmentData?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    val segments = remember { mutableStateListOf<Segment>() }
    val categories = remember { mutableStateListOf<String>() }
    // editing: index of the segment being edited (segments.size = a new one, held in pending)
    var editIndex by remember { mutableStateOf<Int?>(null) }
    var pending by remember { mutableStateOf<Segment?>(null) }
    var editBox by remember { mutableStateOf<CropBox?>(null) }
    var lastBox by remember { mutableStateOf<CropBox?>(null) } // restored when the box is switched back on
    val editLasso = remember { mutableStateListOf<LassoOp>() }
    var tool by remember { mutableStateOf(Tool.BOX) }
    var lassoMode by remember { mutableStateOf(LassoOp.Mode.ADD) }
    var drawMode by remember { mutableStateOf(false) }
    var stroke by remember { mutableStateOf<FloatArray?>(null) }
    var stepIndex by remember { mutableIntStateOf(1) }
    var views by remember { mutableStateOf<Map<CropPreview.View, ImageBitmap>>(emptyMap()) }
    var counts by remember { mutableStateOf(IntArray(0)) }
    var enlarged by remember { mutableStateOf<CropPreview.View?>(null) }
    var photoIndex by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var showNew by remember { mutableStateOf(false) }
    var newTool by remember { mutableStateOf(Tool.BOX) }
    var confirmDelete by remember { mutableStateOf<Int?>(null) }
    // 3D view (lasso tool)
    var viewer by remember { mutableStateOf<SplatViewerView?>(null) }
    var shownIn by remember { mutableStateOf<SplatViewerView?>(null) } // view that has the model
    var savedView by remember { mutableStateOf<DoubleArray?>(null) } // target xyz, yaw, pitch, distance
    var cameraTick by remember { mutableIntStateOf(0) }
    var glError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(scanId) {
        withContext(Dispatchers.IO) { runCatching { SegmentData.load(repository, scanId) } }
            .onSuccess { d -> data = d; segments.addAll(d.segments); categories.addAll(d.categories) }
            .onFailure { loadError = it.message ?: it.toString() }
    }

    /** The segment being edited, with the box and outlines as they are now. */
    fun editedSegment(): Segment? {
        val i = editIndex ?: return null
        val base = if (i == segments.size) pending else segments.getOrNull(i)
        return base?.copy(box = editBox, lasso = editLasso.toList())
    }

    /** Segments in label order (the edited one replaced by its current state, a new one appended). */
    fun currentSegments(): List<Segment> {
        val i = editIndex
        val e = editedSegment()
        if (i == null || e == null) return segments.toList()
        return if (i == segments.size) segments + e else segments.mapIndexed { k, s -> if (k == i) e else s }
    }

    fun startEditing(index: Int, s: Segment, startTool: Tool) {
        editIndex = index
        editBox = s.box
        lastBox = s.box
        editLasso.clear(); editLasso.addAll(s.lasso)
        tool = startTool
        lassoMode = if (s.box != null && s.lasso.isEmpty()) LassoOp.Mode.KEEP_INSIDE else LassoOp.Mode.ADD
        drawMode = false
        stroke = null
        message = null
    }

    fun stopEditing() {
        editIndex = null; pending = null; editBox = null; lastBox = null
        editLasso.clear(); drawMode = false; stroke = null; tool = Tool.BOX
    }

    // Live counts, views and 3D colours.
    LaunchedEffect(data, segments.toList(), editIndex, editBox, editLasso.toList(), tool, shownIn) {
        val d = data ?: return@LaunchedEffect
        delay(50)
        val list = currentSegments()
        val colors = list.map { it.color }
        val current = editIndex
        val gl = shownIn.takeIf { tool == Tool.LASSO && current != null }
        val frame = editBox ?: d.cropBox ?: SplatCrop.defaultBox(d.focus)
        val outline = current != null && editBox != null
        val result = withContext(Dispatchers.Default) {
            val labels = SplatSegments.assignSegments(d.positions, list)
            val c = SplatSegments.counts(labels, list.size)
            if (gl != null) {
                val rgba = SplatSegments.displayColors(d.model.rgba, labels, current ?: -1, colors)
                Triple(c, SplatModel(d.model.n, d.model.pos, d.model.cov, d.model.invCov, rgba), null)
            } else {
                val cloudLabels = SplatSegments.assignSegments(d.cloud.pos, list)
                val style = IntArray(cloudLabels.size) { j ->
                    val l = cloudLabels[j]
                    when {
                        current != null && l == current -> CropPreview.STYLE_FULL
                        l >= 0 -> colors[l]
                        current != null -> CropPreview.STYLE_DIM
                        else -> CropPreview.STYLE_FULL
                    }
                }
                Triple(c, null, renderBoxViews(d.cloud, frame, d.focus, style, outline = outline, minExtentM = 0.3))
            }
        }
        counts = result.first
        result.second?.let { gl?.setColors(it) }
        result.third?.let { views = toImageBitmaps(it) }
    }

    // hand the model to the 3D view once both exist; keep the last camera position
    LaunchedEffect(data, viewer) {
        val d = data ?: return@LaunchedEffect
        val v = viewer ?: return@LaunchedEffect
        val keep = savedView
        val frameBox = editBox ?: d.cropBox
        val center = frameBox?.center ?: d.focus
        val radius = frameBox?.let { 0.5 * sqrt(it.size[0] * it.size[0] + it.size[1] * it.size[1] + it.size[2] * it.size[2]) } ?: 0.3
        v.setModel(d.model, center, radius)
        if (keep != null) v.setView(doubleArrayOf(keep[0], keep[1], keep[2]), keep[3], keep[4], keep[5])
        shownIn = v
    }

    // pause / resume the GL thread with the screen
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewer) {
        val v = viewer
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> v?.onPause()
                Lifecycle.Event.ON_RESUME -> v?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun save(newList: List<Segment>, after: () -> Unit) {
        working = "Saving…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { repository.saveSegments(scanId, newList) } }
            working = null
            r.onSuccess {
                segments.clear(); segments.addAll(newList)
                message = null
                after()
            }.onFailure { message = "Could not save the segments: ${it.message}" }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (editIndex != null) "Segment selection" else "Segments") },
                navigationIcon = { TextButton(onClick = { if (editIndex != null) stopEditing() else onDone() }) { Text("←") } },
            )
        },
    ) { padding ->
        val d = data
        if (d == null) {
            Text(
                loadError?.let { "Cannot open the segments: $it" } ?: "Loading the model and photos…",
                Modifier.padding(padding).padding(16.dp),
            )
            return@Scaffold
        }
        val u = d.unitScale
        val enabled = working == null
        val i = editIndex
        val editing = i != null
        val b = editBox
        val edited = editedSegment()
        val editedCount = if (i != null) counts.getOrElse(i) { 0 } else 0
        val lassoView = editing && tool == Tool.LASSO

        Column(Modifier.padding(padding).fillMaxSize()) {
            // ---- fixed: tool, views, legend, status
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (editing) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Tool", style = MaterialTheme.typography.titleSmall)
                        FilterChip(
                            selected = tool == Tool.BOX, enabled = enabled,
                            onClick = { tool = Tool.BOX; drawMode = false; stroke = null }, label = { Text("Box") },
                        )
                        FilterChip(
                            selected = tool == Tool.LASSO, enabled = enabled,
                            onClick = { tool = Tool.LASSO }, label = { Text("Lasso") },
                        )
                    }
                }
                if (lassoView) {
                    Box(Modifier.fillMaxWidth().height(360.dp)) {
                        AndroidView(
                            factory = { ctx ->
                                SplatViewerView(ctx).also { v ->
                                    v.onCameraChanged = {
                                        cameraTick++
                                        val c = v.camera
                                        savedView = doubleArrayOf(c.target[0], c.target[1], c.target[2], c.yawDeg, c.pitchDeg, c.distance)
                                    }
                                    v.onError = { glError = it }
                                    viewer = v
                                }
                            },
                            onRelease = { v ->
                                v.release()
                                if (viewer === v) viewer = null
                                if (shownIn === v) shownIn = null
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        // (re)attach the callbacks after every recomposition so they see the latest state
                        SideEffect {
                            viewer?.drawMode = drawMode
                            viewer?.onStroke = { pts, done ->
                                val v = viewer
                                when {
                                    pts == null -> stroke = null
                                    !done -> stroke = pts
                                    else -> {
                                        stroke = null
                                        if (v != null && pts.size >= 6 && SplatSegments.polygonArea(pts) >= 400.0) {
                                            val c = v.camera
                                            editLasso.add(LassoOp(lassoMode, c.view(), c.focalPx(), c.width, c.height, pts))
                                            message = null
                                        } else {
                                            message = "Outline too small: draw a closed loop around the part you mean."
                                        }
                                    }
                                }
                            }
                        }
                        Canvas(Modifier.fillMaxSize()) {
                            val tick = cameraTick // redraw the box when the camera moves
                            val v = shownIn ?: return@Canvas
                            if (tick < 0) return@Canvas
                            b?.let { box ->
                                val w = CropPreview.boxCorners(box)
                                val p = Array(8) { k -> v.camera.project(doubleArrayOf(w[3 * k], w[3 * k + 1], w[3 * k + 2])) }
                                for (e in CropPreview.EDGES) {
                                    val p0 = p[e[0]] ?: continue
                                    val p1 = p[e[1]] ?: continue
                                    drawLine(
                                        BoxYellow.copy(alpha = 0.8f),
                                        Offset(p0[0].toFloat(), p0[1].toFloat()), Offset(p1[0].toFloat(), p1[1].toFloat()),
                                        strokeWidth = 3f,
                                    )
                                }
                            }
                            stroke?.let { s ->
                                if (s.size >= 4) {
                                    val path = Path()
                                    path.moveTo(s[0], s[1])
                                    for (k in 1 until s.size / 2) path.lineTo(s[2 * k], s[2 * k + 1])
                                    val col = modeColor(lassoMode)
                                    drawPath(path, col, style = Stroke(width = 5f))
                                    drawLine(
                                        col.copy(alpha = 0.7f), Offset(s[s.size - 2], s[s.size - 1]), Offset(s[0], s[1]),
                                        strokeWidth = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)),
                                    )
                                }
                            }
                        }
                        Text(
                            if (drawMode) "Draw: trace a loop around the part · ${modeLabel(lassoMode)}"
                            else "Drag: rotate · pinch: zoom · two fingers: pan · double tap: reset",
                            Modifier.align(Alignment.TopStart).padding(6.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (drawMode) modeColor(lassoMode) else Color.White.copy(alpha = 0.8f),
                        )
                        glError?.let {
                            Text("3D view error: $it", Modifier.align(Alignment.Center).padding(16.dp), color = Color.White)
                        }
                    }
                    Text(
                        "Full colour: in this segment · coloured: other segments · dimmed: not assigned · yellow: this box",
                        style = MaterialTheme.typography.bodySmall, color = EditorGrey,
                    )
                } else {
                    BoxViewsHeader(views, enlarged) { enlarged = it }
                    Text(
                        if (editing) {
                            "Yellow: this segment's box · full colour: in this segment · coloured: other segments · " +
                                "dimmed: not assigned · arrows: + direction of the controls"
                        } else "Colours: segments · natural colour: not assigned · white +: focus point · tap a view to enlarge",
                        style = MaterialTheme.typography.bodySmall, color = EditorGrey,
                    )
                }
                Text(
                    if (edited != null) {
                        val parts = mutableListOf(String.format(Locale.US, "Editing %s · %,d splats", edited.name, editedCount))
                        b?.let { parts += String.format(Locale.US, "box %d × %d × %d mm", mm(it.size[0], u), mm(it.size[2], u), mm(it.size[1], u)) }
                        if (editLasso.isNotEmpty()) parts += "${editLasso.size} outline(s)"
                        parts.joinToString(" · ")
                    } else String.format(Locale.US, "%d segment(s) · %,d of %,d splats assigned", segments.size, counts.sum(), d.total),
                    style = MaterialTheme.typography.titleSmall,
                )
            }

            // ---- scrolling
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!d.scaled) {
                    Text(
                        "Not scaled yet: sizes are in model mm and the segment files will not be in real units. " +
                            "Apply a scale first (3D viewer · scale) for measurements.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                }
                if (i != null && edited != null) {
                    if (tool == Tool.BOX) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (b != null) "Use a box" else "No box: outlines alone select this segment",
                                Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                            )
                            Switch(
                                checked = b != null, enabled = enabled,
                                onCheckedChange = { on ->
                                    if (on) editBox = lastBox ?: initialBox(d)
                                    else { lastBox = editBox; editBox = null }
                                },
                            )
                        }
                        if (b != null) {
                            BoxControls(b, d.focus, u, stepIndex, { stepIndex = it }, enabled) { change -> editBox = editBox?.let(change) }
                            Text("Start from", style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { editBox = d.cropBox ?: SplatCrop.defaultBox(d.focus) }, enabled = enabled) {
                                    Text("Crop box")
                                }
                                OutlinedButton(onClick = { editBox = initialBox(d) }, enabled = enabled) { Text("200 mm cube") }
                                OutlinedButton(
                                    onClick = {
                                        working = "Fitting…"
                                        scope.launch {
                                            val r = withContext(Dispatchers.Default) {
                                                runCatching { SplatCrop.fitBox(d.positions, d.opacityLogit, d.focus) }
                                            }
                                            r.onSuccess { editBox = it; message = null }
                                                .onFailure { message = "Fit to object did not work here: ${it.message}" }
                                            working = null
                                        }
                                    },
                                    enabled = enabled,
                                ) { Text("Fit") }
                            }
                            if (editLasso.isNotEmpty()) {
                                Text(
                                    "${editLasso.size} outline(s) also refine this box (Lasso tool).",
                                    style = MaterialTheme.typography.bodySmall, color = EditorGrey,
                                )
                            }
                            PhotoBrowser(
                                d.photos, photoIndex, { photoIndex = it }, b, d.focus,
                                others = segments.filterIndexed { k, _ -> k != i }.mapNotNull { s -> s.box?.let { it to Color(s.color) } },
                                title = "Photo (yellow: this box; other segments' boxes in their colours)",
                            )
                        } else {
                            Text(
                                if (editLasso.isEmpty()) "Switch to the Lasso tool and draw an Add outline around the object."
                                else "${editLasso.size} outline(s) select this segment (Lasso tool).",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    } else {
                        LassoControls(
                            mode = lassoMode, onMode = { lassoMode = it },
                            drawMode = drawMode, onDrawMode = { drawMode = it; stroke = null },
                            steps = editLasso, hasBox = b != null, enabled = enabled,
                            onUndo = { if (editLasso.isNotEmpty()) editLasso.removeAt(editLasso.size - 1) },
                            onClear = { editLasso.clear() },
                            onEditBox = { tool = Tool.BOX; drawMode = false; stroke = null },
                        )
                    }
                    message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (editedCount == 0) {
                        Text(
                            "Nothing is selected yet" + if (b == null) ": draw an Add outline or switch the box on." else ".",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { stopEditing() }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("Cancel") }
                        Button(
                            onClick = {
                                val newList = segments.toMutableList()
                                if (i == segments.size) newList += edited else newList[i] = edited
                                save(newList) { stopEditing() }
                            },
                            enabled = enabled && editedCount > 0,
                            modifier = Modifier.weight(1f),
                        ) { Text(working ?: "Done") }
                    }
                } else {
                    segments.forEachIndexed { k, s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("●", color = Color(s.color), modifier = Modifier.width(20.dp))
                            Text(
                                String.format(Locale.US, "%s · %s · %,d splats", s.name, s.kind, counts.getOrElse(k) { 0 }),
                                Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                            )
                            TextButton(
                                onClick = { startEditing(k, s, if (s.box == null) Tool.LASSO else Tool.BOX) },
                                enabled = enabled,
                            ) { Text("Edit") }
                            TextButton(onClick = { confirmDelete = k }, enabled = enabled) { Text("✕") }
                        }
                    }
                    if (segments.isEmpty()) {
                        Text(
                            "No segments yet. Tap New segment, pick or add a category, then select the object with a box, " +
                                "a lasso, or both.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Button(onClick = { showNew = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("New segment") }
                    Text(
                        "A splat belongs to the newest segment that selects it, so you can make a large segment first and " +
                            "carve smaller ones out of it. Box: for a plant, put the bottom of its box at the soil surface so " +
                            "the pot and table are not counted. Lasso: outlines drawn on the 3D view add, remove or keep " +
                            "what is inside them, through the whole depth (only inside the box, if the segment has one). Saved segments are written as one PLY each" +
                            (if (d.scaled) " from the scaled model (real units)." else "."),
                        style = MaterialTheme.typography.bodySmall, color = EditorGrey,
                    )
                    message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    PhotoBrowser(
                        d.photos, photoIndex, { photoIndex = it }, null, d.focus,
                        others = segments.mapNotNull { s -> s.box?.let { it to Color(s.color) } },
                    )
                }
            }
        }

        if (showNew) {
            var chosen by remember { mutableStateOf<String?>(null) }
            var typed by remember { mutableStateOf("") }
            val category = chosen ?: SplatSegments.cleanCategory(typed)
            val known = (categories + segments.map { it.category }).distinctBy { it.lowercase() }
            AlertDialog(
                onDismissRequest = { showNew = false },
                title = { Text("New segment") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (known.isNotEmpty()) {
                            Text("Use a category", style = MaterialTheme.typography.titleSmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                known.forEach { c ->
                                    FilterChip(selected = chosen == c, onClick = { chosen = c; typed = "" }, label = { Text(c) })
                                }
                            }
                        }
                        OutlinedTextField(
                            value = typed,
                            onValueChange = { typed = it.take(SplatSegments.MAX_CATEGORY_LENGTH); chosen = null },
                            label = { Text(if (known.isEmpty()) "Category (e.g. Plant, Weed, Pot)" else "…or add a new category") },
                            singleLine = true,
                        )
                        category?.let {
                            val existing = known.firstOrNull { k -> k.equals(it, ignoreCase = true) } ?: it
                            Text(
                                "Will be named: $existing ${SplatSegments.nextNumber(segments, existing)}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Text("Select it with", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = newTool == Tool.BOX, onClick = { newTool = Tool.BOX }, label = { Text("Box") })
                            FilterChip(selected = newTool == Tool.LASSO, onClick = { newTool = Tool.LASSO }, label = { Text("Lasso") })
                        }
                        Text(
                            if (newTool == Tool.BOX) "Starts with a 200 mm box at the focus point; outlines can refine it later."
                            else "Starts empty: draw outlines on the 3D view. A box can be added later.",
                            style = MaterialTheme.typography.bodySmall, color = EditorGrey,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = category != null,
                        onClick = {
                            val name = known.firstOrNull { k -> k.equals(category, ignoreCase = true) } ?: category!!
                            val id = SplatSegments.nextId(segments)
                            val box = if (newTool == Tool.BOX) initialBox(d) else null
                            val s = Segment(id, name, SplatSegments.nextNumber(segments, name), SplatSegments.colorFor(id), box)
                            pending = s
                            startEditing(segments.size, s, newTool)
                            showNew = false
                            if (categories.none { it.equals(name, ignoreCase = true) }) categories.add(0, name)
                            scope.launch(Dispatchers.IO) { runCatching { repository.rememberCategory(name) } }
                        },
                    ) { Text("Create") }
                },
                dismissButton = { TextButton(onClick = { showNew = false }) { Text("Cancel") } },
            )
        }

        confirmDelete?.let { k ->
            val s = segments.getOrNull(k)
            if (s != null) {
                AlertDialog(
                    onDismissRequest = { confirmDelete = null },
                    title = { Text("Delete ${s.name}?") },
                    text = { Text("Its selection and segment file are removed; the model itself is not changed.") },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmDelete = null
                            save(segments.filterIndexed { j, _ -> j != k }) {}
                        }) { Text("Delete") }
                    },
                    dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Keep") } },
                )
            }
        }
    }
}

/** Lasso tool panel: navigate / draw, what an outline does, the list of outlines, undo and clear. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LassoControls(
    mode: LassoOp.Mode,
    onMode: (LassoOp.Mode) -> Unit,
    drawMode: Boolean,
    onDrawMode: (Boolean) -> Unit,
    steps: List<LassoOp>,
    hasBox: Boolean,
    enabled: Boolean,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onEditBox: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !drawMode, enabled = enabled, onClick = { onDrawMode(false) }, label = { Text("Turn / zoom") })
        FilterChip(selected = drawMode, enabled = enabled, onClick = { onDrawMode(true) }, label = { Text("Draw outline") })
    }
    Text("An outline will", style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LassoOp.Mode.entries.forEach { m ->
            FilterChip(
                selected = mode == m, enabled = enabled, onClick = { onMode(m) },
                label = { Text(modeLabel(m), color = if (mode == m) modeColor(m) else Color.Unspecified) },
            )
        }
    }
    Text(
        when (mode) {
            LassoOp.Mode.ADD -> "Add everything inside the outline to this segment."
            LassoOp.Mode.REMOVE -> "Take everything inside the outline out of this segment."
            LassoOp.Mode.KEEP_INSIDE -> "Keep only what is inside the outline; drop the rest of this segment."
        } + " Outlines go through the whole depth of the view" +
            if (hasBox) ", but only act inside this segment's box." else ".",
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        (if (hasBox) "Box, then " else "") + if (steps.isEmpty()) "no outlines yet" else
            steps.mapIndexed { k, s -> "${k + 1}. ${modeLabel(s.mode)}" }.joinToString(" · "),
        style = MaterialTheme.typography.bodyMedium,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onUndo, enabled = enabled && steps.isNotEmpty()) { Text("Undo outline") }
        OutlinedButton(onClick = onClear, enabled = enabled && steps.isNotEmpty()) { Text("Clear outlines") }
        TextButton(onClick = onEditBox, enabled = enabled) { Text(if (hasBox) "Edit box" else "Add a box") }
    }
    Text(
        "Turn the model so the part is clearly separated, tap Draw outline and trace a loop around it. To separate " +
            "a leaf from what is behind it, draw from two directions (e.g. top, then side with Keep inside), or keep " +
            "a box on to limit the depth.",
        style = MaterialTheme.typography.bodySmall, color = EditorGrey,
    )
}

/** Starting box for a new segment: a 200 mm (real) cube at the focus point, turned like the crop box. */
private fun initialBox(d: SegmentData): CropBox {
    val e = 0.2 / d.unitScale
    return CropBox(d.focus.copyOf(), doubleArrayOf(e, e, e), d.cropBox?.yawDeg ?: 0.0)
}
