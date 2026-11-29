package com.plantsplat.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plantsplat.app.core.CropBox
import com.plantsplat.app.core.CropPreview
import com.plantsplat.app.core.SplatCloud
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Shared parts of the box editors (crop box and segment boxes).

internal val STEPS_MM = intArrayOf(1, 10, 50)
internal val STEPS_DEG = intArrayOf(1, 5, 15)
internal const val VIEW_PX = 450
internal const val MAX_SIZE_M = 3.0
internal val EditorGrey = Color(0xFF8A938C)
internal val BoxYellow = Color(CropPreview.BOX_COLOR)
internal val AxisX = Color(0xFFE53935)
internal val AxisY = Color(0xFF43A047)
internal val AxisZ = Color(0xFF42A5F5)
internal val AXIS_COLORS = listOf(AxisX, AxisY, AxisZ)
internal val AXIS_NAMES = listOf("x′", "y", "z′")
internal val VIEWS = listOf(CropPreview.View.TOP, CropPreview.View.SIDE, CropPreview.View.ISO)

internal fun viewLabel(v: CropPreview.View) = when (v) {
    CropPreview.View.TOP -> "Top"
    CropPreview.View.SIDE -> "Side (front)"
    CropPreview.View.ISO -> "Isometric"
}

/** Millimetres shown for a model length in metres; [unitScale] = applied scale factor (1 if not scaled). */
internal fun mm(m: Double, unitScale: Double = 1.0): Int = (m * 1000 * unitScale).roundToInt()

internal fun signedMm(m: Double, unitScale: Double = 1.0): String = String.format(Locale.US, "%+d mm", mm(m, unitScale))

/**
 * Renders the three views (blocking; call on a background thread). Views are centred on [focus] and show the box
 * with some room around it, but never less than [minExtentM] across (0.8 m for crops, less for small segment boxes).
 */
internal fun renderBoxViews(
    cloud: SplatCloud, box: CropBox, focus: DoubleArray, style: IntArray? = null, outline: Boolean = true,
    minExtentM: Double = 0.8,
): Map<CropPreview.View, IntArray> {
    val o = box.offsetFrom(focus)
    val reach = (0..2).maxOf { abs(o[it]) + box.size[it] / 2 }
    val extent = max(minExtentM, 2.3 * reach)
    return VIEWS.associateWith { CropPreview.render(cloud, box, it, VIEW_PX, extent, focus, focus, style, outline) }
}

internal fun toImageBitmaps(px: Map<CropPreview.View, IntArray>): Map<CropPreview.View, ImageBitmap> =
    px.mapValues { (_, p) -> Bitmap.createBitmap(p, VIEW_PX, VIEW_PX, Bitmap.Config.ARGB_8888).asImageBitmap() }

/** One photo of the scan, turned upright, with what is needed to draw boxes on it. */
internal class EditorPhoto(
    val name: String,
    val image: ImageBitmap,
    val c2w: DoubleArray,
    val quarterTurns: Int,
    val scale: Double, // image pixels per camera pixel
    val camW: Double,
    val camH: Double,
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
) {
    /** Camera pixel -> pixel of the upright, downscaled image. */
    fun toImage(uv: DoubleArray): Offset {
        val r = CropPreview.rotatePoint(uv[0], uv[1], camW, camH, quarterTurns)
        return Offset((r[0] * scale).toFloat(), (r[1] * scale).toFloat())
    }
}

/** Four photos from different sides of [focus], decoded at 1/4 size and turned upright (blocking). */
internal fun loadEditorPhotos(scanDir: File, focus: DoubleArray): List<EditorPhoto> = runCatching {
    val t = JSONObject(File(scanDir, "transforms.json").readText())
    val frames = t.getJSONArray("frames")
    val c2ws = (0 until frames.length()).map { i ->
        val m = frames.getJSONObject(i).getJSONArray("transform_matrix")
        DoubleArray(16) { k -> m.getJSONArray(k / 4).getDouble(k % 4) }
    }
    val camW = t.optDouble("w", 1920.0)
    val camH = t.optDouble("h", 1080.0)
    CropPreview.pickFrames(c2ws.map { doubleArrayOf(it[3], it[7], it[11]) }, focus).mapNotNull { i ->
        val file = File(scanDir, frames.getJSONObject(i).getString("file_path"))
        val raw = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = 4 })
            ?: return@mapNotNull null
        val k = CropPreview.upQuarterTurns(c2ws[i])
        val upright = if (k == 0) raw else {
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(90f * k) }, true)
        }
        EditorPhoto(
            file.name, upright.asImageBitmap(), c2ws[i], k, raw.width / camW, camW, camH,
            t.getDouble("fl_x"), t.getDouble("fl_y"), t.getDouble("cx"), t.getDouble("cy"),
        )
    }
}.getOrDefault(emptyList())

/** The three views side by side (or one enlarged); tap to enlarge / shrink. */
@Composable
internal fun BoxViewsHeader(
    views: Map<CropPreview.View, ImageBitmap>, enlarged: CropPreview.View?, onEnlarge: (CropPreview.View?) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (enlarged != null) {
            ViewPanel(
                views[enlarged], enlarged, "${viewLabel(enlarged)} · tap to shrink",
                Modifier.fillMaxWidth(0.82f).align(Alignment.CenterHorizontally),
            ) { onEnlarge(null) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (v in VIEWS) ViewPanel(views[v], v, viewLabel(v), Modifier.weight(1f)) { onEnlarge(v) }
            }
        }
    }
}

/** One rendered view with its axis frame in the bottom-right corner. */
@Composable
internal fun ViewPanel(image: ImageBitmap?, view: CropPreview.View, label: String, modifier: Modifier, onClick: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val dirs = remember(view) { CropPreview.axisDirections(view) }
    Column(modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Color(0xFF282828))) {
            if (image != null) Image(bitmap = image, contentDescription = label, modifier = Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                val len = size.minDimension * 0.13f
                drawAxisFrame(measurer, dirs, Offset(size.width - len * 1.45f, size.height - len * 1.25f), len)
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

/** Arrows for +x' (red), +y (green), +z' (blue); an axis pointing at the viewer is drawn as ⊙, away as ⊗. */
internal fun DrawScope.drawAxisFrame(measurer: TextMeasurer, dirs: List<DoubleArray>, origin: Offset, len: Float) {
    dirs.forEachIndexed { i, d ->
        val color = AXIS_COLORS[i]
        val style = TextStyle(color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        val label = measurer.measure(AXIS_NAMES[i], style)
        if (hypot(d[0], d[1]) < 0.1) {
            val r = len * 0.30f
            drawCircle(color, radius = r, center = origin, style = Stroke(width = 2.5f))
            if (d[2] > 0) {
                drawCircle(color, radius = r * 0.35f, center = origin)
            } else {
                val k = r * 0.6f
                drawLine(color, origin + Offset(-k, -k), origin + Offset(k, k), strokeWidth = 2.5f)
                drawLine(color, origin + Offset(-k, k), origin + Offset(k, -k), strokeWidth = 2.5f)
            }
            drawText(label, topLeft = origin + Offset(-r - label.size.width - 2f, -r - label.size.height + 4f))
        } else {
            val ux = (d[0] / hypot(d[0], d[1])).toFloat()
            val uy = (d[1] / hypot(d[0], d[1])).toFloat()
            val end = origin + Offset((d[0] * len).toFloat(), (d[1] * len).toFloat())
            arrow(origin, end, color, 3f)
            val c = end + Offset(ux * (label.size.width * 0.5f + 4f), uy * (label.size.height * 0.5f + 2f))
            drawText(label, topLeft = c - Offset(label.size.width / 2f, label.size.height / 2f))
        }
    }
}

internal fun DrawScope.arrow(start: Offset, end: Offset, color: Color, width: Float) {
    drawLine(color, start, end, strokeWidth = width)
    val dir = end - start
    val l = dir.getDistance()
    if (l < 2f) return
    val ux = dir.x / l; val uy = dir.y / l
    val h = min(12f, l * 0.35f)
    val base = end - Offset(ux * h, uy * h)
    drawLine(color, end, base + Offset(-uy * h * 0.55f, ux * h * 0.55f), strokeWidth = width)
    drawLine(color, end, base - Offset(-uy * h * 0.55f, ux * h * 0.55f), strokeWidth = width)
}

/**
 * A photo with [box] (yellow, with axis arrows from its centre; null = none), [others] (each in its colour, thinner)
 * and the focus point (white +).
 */
@Composable
internal fun PhotoWithBox(photo: EditorPhoto, box: CropBox?, focus: DoubleArray, others: List<Pair<CropBox, Color>> = emptyList()) {
    val measurer = rememberTextMeasurer()
    fun corners(b: CropBox) = CropPreview.projectCorners(b, photo.c2w, photo.fx, photo.fy, photo.cx, photo.cy)
    val mainCorners = box?.let { corners(it) }
    val otherCorners = others.map { (b, c) -> corners(b) to c }
    val focusUv = CropPreview.projectPoint(focus, photo.c2w, photo.fx, photo.fy, photo.cx, photo.cy)
    val centerUv = box?.let { CropPreview.projectPoint(it.center, photo.c2w, photo.fx, photo.fy, photo.cx, photo.cy) }
    val axisEnds = box?.let { b ->
        // axis arrows from the box centre: 10 cm, or less for a small box
        val len = min(0.10, 0.35 * b.size.min())
        listOf(b.moved(len, 0.0, 0.0), b.moved(0.0, len, 0.0), b.moved(0.0, 0.0, len))
            .map { CropPreview.projectPoint(it.center, photo.c2w, photo.fx, photo.fy, photo.cx, photo.cy) }
    } ?: emptyList()
    val aspect = photo.image.width.toFloat() / photo.image.height
    val canvasModifier = if (aspect < 1f) {
        Modifier.height(320.dp).aspectRatio(aspect, matchHeightConstraintsFirst = true)
    } else {
        Modifier.fillMaxWidth().aspectRatio(aspect)
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(canvasModifier) {
            drawImage(photo.image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
            val k = size.width / photo.image.width
            for ((c, color) in otherCorners) {
                if (c == null) continue
                val pts = (0 until 8).map { photo.toImage(doubleArrayOf(c[2 * it], c[2 * it + 1])) * k }
                for (e in CropPreview.EDGES) drawLine(color = color, start = pts[e[0]], end = pts[e[1]], strokeWidth = 2f)
            }
            if (mainCorners != null) {
                val pts = (0 until 8).map { photo.toImage(doubleArrayOf(mainCorners[2 * it], mainCorners[2 * it + 1])) * k }
                for (e in CropPreview.EDGES) drawLine(color = BoxYellow, start = pts[e[0]], end = pts[e[1]], strokeWidth = 3f)
            }
            if (focusUv != null) {
                val p = photo.toImage(focusUv) * k
                drawLine(color = Color.White, start = p - Offset(14f, 0f), end = p + Offset(14f, 0f), strokeWidth = 3f)
                drawLine(color = Color.White, start = p - Offset(0f, 14f), end = p + Offset(0f, 14f), strokeWidth = 3f)
            }
            if (centerUv != null) {
                val c0 = photo.toImage(centerUv) * k
                axisEnds.forEachIndexed { i, uv ->
                    if (uv != null) {
                        val end = photo.toImage(uv) * k
                        arrow(c0, end, AXIS_COLORS[i], 4f)
                        val label = measurer.measure(
                            AXIS_NAMES[i], TextStyle(color = AXIS_COLORS[i], fontSize = 12.sp, fontWeight = FontWeight.Bold),
                        )
                        drawText(label, topLeft = end + Offset(4f, -label.size.height.toFloat()))
                    }
                }
            }
        }
        if (box != null && mainCorners == null) {
            Text("The box is behind the camera in this photo", Modifier.padding(8.dp), color = Color.White)
        }
    }
}

/** A photo with ◀ ▶ to switch between the scan's photos. */
@Composable
internal fun PhotoBrowser(
    photos: List<EditorPhoto>, index: Int, onIndex: (Int) -> Unit, box: CropBox?, focus: DoubleArray,
    others: List<Pair<CropBox, Color>> = emptyList(), title: String = "Photo",
) {
    if (photos.isEmpty()) return
    val i = index.coerceIn(0, photos.size - 1)
    val photo = photos[i]
    Text(title, style = MaterialTheme.typography.titleSmall)
    PhotoWithBox(photo, box, focus, others)
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onIndex((i + photos.size - 1) % photos.size) }) { Text("◀") }
        Text(
            "Photo ${i + 1} of ${photos.size} · ${photo.name}", Modifier.weight(1f),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = { onIndex((i + 1) % photos.size) }) { Text("▶") }
    }
}

@Composable
internal fun StepRow(
    label: String, value: String, enabled: Boolean, axisColor: Color?, onMinus: () -> Unit, onPlus: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("●", color = axisColor ?: Color.Transparent, modifier = Modifier.width(16.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(
            onClick = onMinus, enabled = enabled, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(48.dp, 40.dp),
        ) { Text("−") }
        Text(value, Modifier.width(92.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(
            onClick = onPlus, enabled = enabled, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(48.dp, 40.dp),
        ) { Text("+") }
    }
}

/**
 * Step chips and the position / size / rotation controls of a box. Values are shown in mm; [unitScale] is the applied
 * scale factor (1 if the model is not scaled), so with a scale they are real millimetres and each step is a real
 * 1 / 10 / 50 mm. [onEdit] receives a change to apply to the box.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BoxControls(
    box: CropBox, focus: DoubleArray, unitScale: Double, stepIndex: Int, onStepIndex: (Int) -> Unit,
    enabled: Boolean, onEdit: ((CropBox) -> CropBox) -> Unit,
) {
    val stepM = STEPS_MM[stepIndex] / 1000.0 / unitScale
    val stepDeg = STEPS_DEG[stepIndex].toDouble()
    val maxM = MAX_SIZE_M / unitScale
    val offset = box.offsetFrom(focus)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        STEPS_MM.forEachIndexed { k, v ->
            FilterChip(selected = stepIndex == k, onClick = { onStepIndex(k) }, label = { Text("$v mm") })
        }
    }
    Text(
        "Step for each tap (rotation: ${STEPS_DEG.joinToString(" / ")}°)" +
            if (unitScale != 1.0) " · real mm (model scaled ×${String.format(Locale.US, "%.4f", unitScale)})" else "",
        style = MaterialTheme.typography.bodySmall, color = EditorGrey,
    )

    Text("Position (centre, from the focus point)", style = MaterialTheme.typography.titleSmall)
    StepRow("Left ↔ right (x′)", signedMm(offset[0], unitScale), enabled, AxisX,
        { onEdit { it.moved(-stepM, 0.0, 0.0) } }, { onEdit { it.moved(stepM, 0.0, 0.0) } })
    StepRow("Down ↔ up (y)", signedMm(offset[1], unitScale), enabled, AxisY,
        { onEdit { it.moved(0.0, -stepM, 0.0) } }, { onEdit { it.moved(0.0, stepM, 0.0) } })
    StepRow("Back ↔ front (z′)", signedMm(offset[2], unitScale), enabled, AxisZ,
        { onEdit { it.moved(0.0, 0.0, -stepM) } }, { onEdit { it.moved(0.0, 0.0, stepM) } })

    Text("Size", style = MaterialTheme.typography.titleSmall)
    StepRow("Width (x′)", "${mm(box.size[0], unitScale)} mm", enabled, AxisX,
        { onEdit { it.withSize(0, it.size[0] - stepM) } }, { onEdit { it.withSize(0, min(maxM, it.size[0] + stepM)) } })
    StepRow("Height (y)", "${mm(box.size[1], unitScale)} mm", enabled, AxisY,
        { onEdit { it.withSize(1, it.size[1] - stepM) } }, { onEdit { it.withSize(1, min(maxM, it.size[1] + stepM)) } })
    StepRow("Depth (z′)", "${mm(box.size[2], unitScale)} mm", enabled, AxisZ,
        { onEdit { it.withSize(2, it.size[2] - stepM) } }, { onEdit { it.withSize(2, min(maxM, it.size[2] + stepM)) } })

    Text("Rotation about the vertical (y)", style = MaterialTheme.typography.titleSmall)
    Text(
        "The views are drawn in the box's own axes, so the box stays square and the scene turns the other way.",
        style = MaterialTheme.typography.bodySmall, color = EditorGrey,
    )
    StepRow("Turn (+ = anticlockwise from above)", String.format(Locale.US, "%.0f°", box.yawDeg), enabled, null,
        { onEdit { it.rotated(-stepDeg) } }, { onEdit { it.rotated(stepDeg) } })
}
