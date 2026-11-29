package com.plantsplat.app.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.plantsplat.app.core.CategoryTraits
import com.plantsplat.app.core.SegmentTraits
import com.plantsplat.app.core.TraitSummary
import com.plantsplat.app.data.ScanRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

private val GRID_MM = listOf(1.0, 1.5, 2.0)
private const val DEFAULT_GRID_MM = 1.5

/**
 * Phase 5: height (cm), volume (cm3), surface area (cm2), convex hull ("canopy") volume and area, and one-sided
 * leaf area of every segment, and the same per category (height = mean, the rest = totals). Measured on the phone from the segment files;
 * results are kept in traits.json / traits.csv next to the model and re-measured after the segments change.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TraitsScreen(repository: ScanRepository, scanId: String, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var traits by remember { mutableStateOf<JSONObject?>(null) }
    var gridMm by remember { mutableStateOf(DEFAULT_GRID_MM) }
    var progressText by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val context = LocalContext.current

    fun measure(mm: Double) {
        if (progressText != null) return
        error = null
        progressText = "Preparing…"
        progress = 0f
        scope.launch {
            val r = withContext(Dispatchers.Default) {
                runCatching {
                    repository.measureTraits(scanId, mm) { k, n, name ->
                        progress = if (n > 0) k.toFloat() / n else 0f
                        progressText = if (k < n) "Measuring $name (${k + 1} of $n)…" else "Saving…"
                    }
                }
            }
            progressText = null
            r.onSuccess { traits = it }.onFailure { error = it.message ?: it.toString() }
        }
    }

    // show stored traits if they belong to the current segments, otherwise measure now
    LaunchedEffect(scanId) {
        val (t, seg) = withContext(Dispatchers.IO) { repository.traitsInfo(scanId) to repository.segmentInfo(scanId) }
        loaded = true
        when {
            seg == null || (seg.optJSONArray("segments")?.length() ?: 0) == 0 ->
                error = "There are no segments yet: make them first (Segment (box · lasso))."
            t != null && t.has("categories") && t.optString("segments_saved_at") == seg.optString("saved_at") &&
                seg.optInt("rule_version", 1) >= ScanRepository.SEGMENT_RULE_VERSION -> {
                traits = t
                gridMm = t.optDouble("voxel_mm", DEFAULT_GRID_MM)
            }
            else -> measure(gridMm)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Traits") },
                navigationIcon = { TextButton(onClick = onDone) { Text("←") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val t = traits
            if (t != null && !t.optBoolean("scaled", false)) {
                Text(
                    "Not scaled: these numbers are in model units, not real cm. Apply a scale first (3D viewer · scale).",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                )
            }
            progressText?.let {
                Text(it, style = MaterialTheme.typography.titleSmall)
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (!loaded) Text("Loading…")

            val segs = t?.optJSONArray("segments")
            if (segs != null && segs.length() > 0) {
                val rows = (0 until segs.length()).map { segs.getJSONObject(it) }
                Text("By category", style = MaterialTheme.typography.titleMedium)
                CategoryTable(TraitSummary.byCategory(rows.map { it.toSegmentTraits() }))
                Text("Each segment", style = MaterialTheme.typography.titleMedium)
                rows.forEach { TraitCard(it) }
            }

            Text("Surface grid", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                GRID_MM.forEach { mm ->
                    FilterChip(
                        selected = gridMm == mm, enabled = progressText == null,
                        onClick = { gridMm = mm }, label = { Text(String.format(Locale.US, "%.1f mm", mm)) },
                    )
                }
            }
            Button(
                onClick = { measure(gridMm) }, enabled = progressText == null && error?.startsWith("There are no") != true,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (t == null) "Measure" else "Measure again") }
            OutlinedButton(
                onClick = {
                    sharing = true
                    scope.launch {
                        try {
                            val zip = withContext(Dispatchers.IO) { repository.exportResultsZip(scanId) }
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", zip)
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "application/zip"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                putExtra(Intent.EXTRA_SUBJECT, "${AppInfo.NAME} results: $scanId")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(send, "Share results of $scanId"))
                        } catch (e: Exception) {
                            Toast.makeText(context, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                        } finally {
                            sharing = false
                        }
                    }
                },
                enabled = t != null && progressText == null && !sharing,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (sharing) "Zipping…" else "Share results (ZIP)") }

            Text(
                "How it is measured: the segment's splats are turned into a closed surface (where they cover 50 %). " +
                    "Height = from the lowest to the highest splat of that surface, along gravity (for a plant whose box " +
                    "starts at the soil: height above the soil). Volume = enclosed by the surface; an object's unseen " +
                    "underside is closed at its lowest point, so a closed object such as a pot with soil counts as solid. " +
                    "Surface area = area of the surface. Convex hull = the smallest convex shape around it (canopy " +
                    "volume). Leaves are thin, so their surface wraps both sides: one-sided leaf area ≈ half the surface " +
                    "area, and their volume mostly reflects the grid size, so for a plant the convex hull volume is " +
                    "usually the one to use. A finer grid follows small parts better and takes longer.",
                style = MaterialTheme.typography.bodySmall, color = EditorGrey,
            )
            Text(
                "Saved next to the model: traits.csv (per segment), traits_by_category.csv, traits.json and a surface " +
                    "mesh (mesh_NN_<name>.ply) per segment. Share results sends them, with the models and segments, " +
                    "as one ZIP (email, Drive, a PC …). Distances between two points: 3D viewer · scale.",
                style = MaterialTheme.typography.bodySmall, color = EditorGrey,
            )
        }
    }
}

private fun JSONObject.toSegmentTraits() = SegmentTraits(
    optString("name"), optString("category"), optDouble("height_cm"), optDouble("volume_cm3"),
    optDouble("surface_area_cm2"), optDouble("hull_volume_cm3").takeIf { !it.isNaN() },
    optDouble("hull_area_cm2").takeIf { !it.isNaN() }, optDouble("leaf_area_one_side_cm2"),
)

private fun cm(v: Double) = if (v.isNaN()) "–" else String.format(Locale.US, "%.1f cm", v)
private fun cm2(v: Double) = if (v.isNaN()) "–" else String.format(Locale.US, "%,.1f cm²", v)
private fun cm3(v: Double) = if (v.isNaN()) "–" else String.format(Locale.US, "%,.1f cm³", v)

/** Every trait of one segment, one row each. */
@Composable
private fun TraitCard(o: JSONObject) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val c = runCatching { android.graphics.Color.parseColor(o.optString("color")) }.getOrNull()
                Text("●", color = c?.let { Color(it) } ?: Color.Gray, modifier = Modifier.width(20.dp))
                Text(o.optString("name"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text("${o.optString("category")} · ${o.optString("kind")}", style = MaterialTheme.typography.bodySmall, color = EditorGrey)
            }
            TraitRow("Height", cm(o.optDouble("height_cm")))
            TraitRow("Volume", cm3(o.optDouble("volume_cm3")))
            TraitRow("Surface area", cm2(o.optDouble("surface_area_cm2")))
            TraitRow("Convex hull volume", cm3(o.optDouble("hull_volume_cm3")))
            TraitRow("Convex hull area", cm2(o.optDouble("hull_area_cm2")))
            TraitRow("One-sided leaf area", cm2(o.optDouble("leaf_area_one_side_cm2")))
            Text(
                if (o.optBoolean("thin")) {
                    "Thin (leaves): the volume mostly reflects the grid; for a plant's volume use the convex hull volume."
                } else "Not thin: the one-sided leaf area (half the surface area) only means something for leaves.",
                style = MaterialTheme.typography.bodySmall, color = EditorGrey,
            )
            Text(
                String.format(
                    Locale.US, "%,d splats · %.1f mm grid · %,d triangles · %.1f s",
                    o.optInt("splats"), o.optDouble("voxel_mm"), o.optInt("triangles"), o.optDouble("seconds"),
                ),
                style = MaterialTheme.typography.bodySmall, color = EditorGrey,
            )
        }
    }
}

/** Traits per category: one column per category; height = mean of its segments, the rest = totals. */
@Composable
private fun CategoryTable(cats: List<CategoryTraits>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp).horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CategoryLine(cats, "", bold = true) { it.category }
            CategoryLine(cats, "Segments") { "${it.segments}" }
            CategoryLine(cats, "Height (cm)") { String.format(Locale.US, "%.1f", it.heightMeanCm) }
            if (cats.any { it.segments > 1 }) {
                CategoryLine(cats, "  range (cm)") {
                    if (it.segments > 1) String.format(Locale.US, "%.1f–%.1f", it.heightMinCm, it.heightMaxCm) else ""
                }
            }
            CategoryLine(cats, "Volume (cm³)") { String.format(Locale.US, "%,.1f", it.volumeCm3) }
            CategoryLine(cats, "Surface area (cm²)") { String.format(Locale.US, "%,.1f", it.areaCm2) }
            CategoryLine(cats, "Convex hull vol. (cm³)") { String.format(Locale.US, "%,.1f", it.hullVolumeCm3) }
            CategoryLine(cats, "Convex hull area (cm²)") { String.format(Locale.US, "%,.1f", it.hullAreaCm2) }
            CategoryLine(cats, "One-sided leaf area (cm²)") { String.format(Locale.US, "%,.1f", it.leafAreaOneSideCm2) }
        }
    }
    Text(
        "Height: mean of the category's segments. Other rows: totals over its segments (convex hulls are added up " +
            "segment by segment). Saved as traits_by_category.csv.",
        style = MaterialTheme.typography.bodySmall, color = EditorGrey,
    )
}

@Composable
private fun CategoryLine(cats: List<CategoryTraits>, name: String, bold: Boolean = false, value: (CategoryTraits) -> String) {
    Row {
        Text(name, Modifier.width(150.dp), style = MaterialTheme.typography.bodyMedium)
        cats.forEach { c ->
            Text(
                value(c), Modifier.width(96.dp), textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun TraitRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
    }
}
