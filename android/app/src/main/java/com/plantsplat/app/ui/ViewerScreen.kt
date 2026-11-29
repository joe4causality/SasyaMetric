package com.plantsplat.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.plantsplat.app.core.ScalePair
import com.plantsplat.app.core.SplatModel
import com.plantsplat.app.core.SplatPick
import com.plantsplat.app.core.SplatPly
import com.plantsplat.app.core.SplatScale
import com.plantsplat.app.data.ScanRepository
import com.plantsplat.app.viewer.SplatViewerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import kotlin.math.sqrt

private val PointA = Color(0xFF26C6DA)
private val PointB = Color(0xFFEC407A)
private val ViewerGrey = Color(0xFF8A938C)

private class ViewerData(
    val model: SplatModel,
    val fileName: String,
    val focus: DoubleArray?,
    val center: DoubleArray,
    val radius: Double,
    val scale: JSONObject?,
)

/**
 * Phase 3: 3D viewer of the (cropped) model, two-point picking, real distance in whole mm, rescale. Several
 * reference pairs can be added; their scale factors are averaged. "Apply scale" writes the rescaled model.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(repository: ScanRepository, scanId: String, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<ViewerData?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var glError by remember { mutableStateOf<String?>(null) }
    var viewer by remember { mutableStateOf<SplatViewerView?>(null) }
    var cameraTick by remember { mutableIntStateOf(0) }
    var pickMode by remember { mutableStateOf(true) }
    var pointA by remember { mutableStateOf<DoubleArray?>(null) }
    var pointB by remember { mutableStateOf<DoubleArray?>(null) }
    var mmText by remember { mutableStateOf("") }
    val pairs = remember { mutableStateListOf<ScalePair>() }
    var scaleInfo by remember { mutableStateOf<JSONObject?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(scanId) {
        withContext(Dispatchers.IO) {
            runCatching {
                val file = repository.viewerModelFile(scanId) ?: throw IllegalStateException("this scan has no trained model yet")
                val model = SplatModel.from(SplatPly.open(file))
                val focus = repository.focusPoint(scanId)
                val box = repository.cropBox(scanId)
                val center = box?.center ?: focus ?: doubleArrayOf(0.0, 0.0, 0.0)
                val radius = box?.let { 0.5 * sqrt(it.size[0] * it.size[0] + it.size[1] * it.size[1] + it.size[2] * it.size[2]) } ?: 0.3
                ViewerData(model, file.name, focus, center, radius, repository.scaleInfo(scanId))
            }
        }.onSuccess { d ->
            data = d
            scaleInfo = d.scale
            d.scale?.optJSONArray("references")?.let { refs ->
                for (k in 0 until refs.length()) {
                    val r = refs.getJSONObject(k)
                    val a = r.getJSONArray("a"); val b = r.getJSONArray("b")
                    pairs += ScalePair(
                        doubleArrayOf(a.getDouble(0), a.getDouble(1), a.getDouble(2)),
                        doubleArrayOf(b.getDouble(0), b.getDouble(1), b.getDouble(2)),
                        r.getInt("real_mm"),
                    )
                }
            }
        }.onFailure { loadError = it.message ?: it.toString() }
    }

    // hand the model to the GL view once both exist
    LaunchedEffect(data, viewer) {
        val d = data ?: return@LaunchedEffect
        viewer?.setModel(d.model, d.center, d.radius)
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
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    DisposableEffect(Unit) { onDispose { viewer?.release() } }

    val appliedScale = scaleInfo?.optDouble("scale")?.takeIf { !it.isNaN() }
    val modelMm = if (pointA != null && pointB != null) ScalePair(pointA!!, pointB!!, 100).modelMm else null
    val mm = SplatScale.parseMm(mmText)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("3D viewer · scale") },
                navigationIcon = { TextButton(onClick = onDone) { Text("←") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            // ---- 3D view with marker overlay
            Box(Modifier.fillMaxWidth().weight(0.55f)) {
                AndroidView(
                    factory = { ctx ->
                        SplatViewerView(ctx).also { v ->
                            v.onCameraChanged = { cameraTick++ }
                            v.onError = { glError = it }
                            viewer = v
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                // taps: (re)attach the callback after every recomposition so it sees the latest state
                SideEffect { viewer?.onTap = { x, y ->
                    val d = data
                    val v = viewer
                    if (pickMode && d != null && v != null && working == null) {
                        val (o, dir) = v.camera.ray(x.toDouble(), y.toDouble())
                        working = "Picking…"
                        scope.launch {
                            val hit = withContext(Dispatchers.Default) { SplatPick.pick(d.model, o, dir) }
                            working = null
                            if (hit == null) {
                                message = "No surface there - tap on the object."
                            } else {
                                message = null
                                when {
                                    pointA == null -> pointA = hit
                                    pointB == null -> pointB = hit
                                    else -> { pointA = hit; pointB = null }
                                }
                            }
                        }
                    }
                } }
                val measurer = rememberTextMeasurer()
                Canvas(Modifier.fillMaxSize()) {
                    val tick = cameraTick // redraw markers when the camera moves
                    val v = viewer ?: return@Canvas
                    if (tick < 0) return@Canvas
                    val pa = pointA?.let { v.camera.project(it) }
                    val pb = pointB?.let { v.camera.project(it) }
                    if (pa != null && pb != null) {
                        drawLine(Color.White, Offset(pa[0].toFloat(), pa[1].toFloat()), Offset(pb[0].toFloat(), pb[1].toFloat()), strokeWidth = 3f)
                    }
                    for ((p, c, name) in listOf(Triple(pa, PointA, "A"), Triple(pb, PointB, "B"))) {
                        if (p == null) continue
                        val o = Offset(p[0].toFloat(), p[1].toFloat())
                        drawCircle(c, radius = 9f, center = o, style = Stroke(width = 4f))
                        drawCircle(c, radius = 3f, center = o)
                        val label = measurer.measure(name, TextStyle(color = c, fontSize = 14.sp, fontWeight = FontWeight.Bold))
                        drawText(label, topLeft = o + Offset(10f, -label.size.height - 4f))
                    }
                    data?.focus?.let { f ->
                        v.camera.project(f)?.let { p ->
                            val o = Offset(p[0].toFloat(), p[1].toFloat())
                            drawLine(Color.White.copy(alpha = 0.7f), o - Offset(8f, 0f), o + Offset(8f, 0f), strokeWidth = 2f)
                            drawLine(Color.White.copy(alpha = 0.7f), o - Offset(0f, 8f), o + Offset(0f, 8f), strokeWidth = 2f)
                        }
                    }
                }
                Text(
                    "Drag: rotate · pinch: zoom · two fingers: pan · double tap: reset view",
                    Modifier.align(Alignment.TopStart).padding(6.dp),
                    style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.8f),
                )
                val status = loadError?.let { "Cannot open the model: $it" } ?: glError?.let { "3D view error: $it" }
                    ?: if (data == null) "Loading the model…" else null
                status?.let {
                    Text(it, Modifier.align(Alignment.Center).padding(16.dp), color = Color.White)
                }
            }

            // ---- controls
            Column(
                Modifier.weight(0.45f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                data?.let { d ->
                    Text(
                        String.format(Locale.US, "%s · %,d splats", d.fileName, d.model.n),
                        style = MaterialTheme.typography.bodySmall, color = ViewerGrey,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = pickMode, onClick = { pickMode = !pickMode }, label = { Text("Pick points") })
                    Text(
                        if (!pickMode) "Taps only move the view" else when {
                            pointA == null -> "Tap the first point (A)"
                            pointB == null -> "Tap the second point (B)"
                            else -> "Tap again to start a new pair"
                        },
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { pointA = null; pointB = null }) { Text("Clear") }
                }
                Text(
                    buildString {
                        append(if (modelMm == null) "Distance A–B: pick two points" else String.format(Locale.US, "Distance A–B in the model: %.1f mm", modelMm))
                        if (modelMm != null && appliedScale != null) {
                            append(String.format(Locale.US, "\nWith the applied scale (×%.4f): %.1f mm", appliedScale, modelMm * appliedScale))
                        }
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                OutlinedTextField(
                    value = mmText,
                    onValueChange = { t -> mmText = t.filter { it.isDigit() }.take(4) },
                    label = { Text("Real distance A–B (whole mm, ${SplatScale.MIN_MM}–${SplatScale.MAX_MM})") },
                    singleLine = true,
                    isError = mmText.isNotEmpty() && mm == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        pairs += ScalePair(pointA!!, pointB!!, mm!!)
                        pointA = null; pointB = null; mmText = ""; message = null
                    },
                    enabled = pointA != null && pointB != null && mm != null && working == null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (modelMm != null && mm != null) {
                            String.format(Locale.US, "Add reference: %.1f mm → %d mm (×%.4f)", modelMm, mm, mm / modelMm)
                        } else "Add reference",
                    )
                }

                if (pairs.isNotEmpty()) {
                    Text("References", style = MaterialTheme.typography.titleSmall)
                    pairs.forEachIndexed { k, p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                String.format(Locale.US, "%d. %.1f mm in the model → %d mm real · ×%.4f", k + 1, p.modelMm, p.realMm, p.scale),
                                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                            )
                            TextButton(onClick = { pairs.removeAt(k) }, enabled = working == null) { Text("✕") }
                        }
                    }
                    val s = SplatScale.combined(pairs)
                    val spread = SplatScale.spreadPercent(pairs)
                    Text(
                        String.format(Locale.US, "Scale factor ×%.4f", s) +
                            (if (pairs.size > 1) String.format(Locale.US, " (mean of %d, spread %.1f %%)", pairs.size, spread) else ""),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (SplatScale.unusual(s)) {
                        Text(
                            "⚠ ARCore's own scale is usually within a few per cent, so a factor this far from 1 suggests a mis-picked point or a typo.",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (spread > 3.0) {
                        Text(
                            "⚠ The references disagree by more than 3 %: re-pick the points of the odd one out.",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Button(
                        onClick = {
                            working = "Applying scale…"
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { runCatching { repository.applyScale(scanId, pairs.toList()) } }
                                working = null
                                r.onSuccess {
                                    scaleInfo = it
                                    message = null
                                    notice = String.format(Locale.US, "Scale ×%.4f applied: %s written.", it.getDouble("scale"), it.optString("scaled_model"))
                                }.onFailure { notice = null; message = "Could not apply the scale: ${it.message}" }
                            }
                        },
                        enabled = working == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(working ?: if (appliedScale != null) "Apply scale (replaces the current one)" else "Apply scale") }
                }
                appliedScale?.let {
                    Text(
                        String.format(
                            Locale.US, "Applied: ×%.4f from %d reference(s) · %s",
                            it, scaleInfo?.optJSONArray("references")?.length() ?: 0, scaleInfo?.optString("applied_at") ?: "",
                        ),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                    )
                }
                notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                Text(
                    "Tip: use the longest straight reference you can see clearly (e.g. the pot rim across, or the ruler), and " +
                        "add two or three references; picks are only as precise as the splats (a few mm).",
                    style = MaterialTheme.typography.bodySmall, color = ViewerGrey,
                )
                OutlinedButton(onClick = { viewer?.resetView() }) { Text("Reset view") }
            }
        }
    }
}
