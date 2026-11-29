package com.plantsplat.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.plantsplat.app.data.ScanRepository
import com.plantsplat.app.train.NativeTrainer
import com.plantsplat.app.train.TrainProfile
import com.plantsplat.app.train.TrainStatus
import com.plantsplat.app.train.TrainingRepository
import com.plantsplat.app.train.TrainingService
import com.plantsplat.app.train.formatEta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

private val Grey = Color(0xFF8A938C)

/** Folder in the phone's Download folder for "Save 3D model": PLY_SasyaMetric (or PLY_SasyaARmetric). */
private val DOWNLOAD_FOLDER = "PLY_${AppInfo.NAME}"

/** Step 2 of the pipeline: train the 3D Gaussian splat model on the phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrainCard(
    repository: ScanRepository,
    scanId: String,
    onModelChanged: () -> Unit,
    onEditCrop: () -> Unit,
    onOpenViewer: () -> Unit,
    onOpenSegments: () -> Unit,
    onOpenTraits: () -> Unit,
) {
    val context = LocalContext.current
    val status by TrainingRepository.status.collectAsStateWithLifecycle()
    var profile by rememberSaveable { mutableStateOf(TrainProfile.STANDARD) }
    var model by remember { mutableStateOf<JSONObject?>(null) }
    var modelReload by remember { mutableStateOf(0) }
    var cropping by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Loading the native library (~tens of MB) happens off the main thread.
    val libError by produceState<String?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { NativeTrainer.loadError }
    }

    val mine: TrainStatus? = status?.takeIf { it.scanId == scanId }
    val otherActive = status?.let { it.active && it.scanId != scanId } == true

    /** Result of the last "Save 3D model": true + where it went, or false + the error. Cleared when the model changes. */
    var saveResult by remember(scanId, model) { mutableStateOf<Pair<Boolean, String>?>(null) }

    LaunchedEffect(scanId, mine?.phase, modelReload) {
        model = withContext(Dispatchers.IO) { repository.modelInfo(scanId) }
        if (mine?.phase == "done") onModelChanged()
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Train either way; without the permission the progress notification is simply hidden.
        TrainingService.start(context, scanId, profile)
    }
    val startTraining = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            TrainingService.start(context, scanId, profile)
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("3D model (Gaussian splatting)", style = MaterialTheme.typography.titleMedium)

            model?.let { m ->
                Text(
                    String.format(
                        Locale.US, "✓ %s · %,d splats · %s profile · %.0f min on %s · %.0f MB",
                        m.optString("model_file"), m.optInt("splats"),
                        TrainProfile.entries.firstOrNull { it.name == m.optString("profile") }?.label ?: m.optString("profile"),
                        m.optDouble("wall_seconds", 0.0) / 60.0, m.optString("device"), m.optLong("model_bytes") / 1e6,
                    ),
                    color = MaterialTheme.colorScheme.primary,
                )
                CropInfo(
                    m, cropping, busy = mine?.active == true,
                    onCrop = {
                        cropping = true
                        scope.launch {
                            withContext(Dispatchers.IO) { runCatching { repository.cropModel(scanId) } }
                            cropping = false
                            modelReload++
                            onModelChanged()
                        }
                    },
                    onEdit = onEditCrop,
                )
                val scale = m.optJSONObject("scale")
                Text(
                    if (scale != null) {
                        String.format(
                            Locale.US, "📏 Scaled ×%.4f from %d reference(s)",
                            scale.optDouble("scale"), scale.optJSONArray("references")?.length() ?: 0,
                        )
                    } else "📏 Not scaled yet: open the viewer, pick two points and enter their real distance",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (scale != null) MaterialTheme.colorScheme.primary else Grey,
                )
                Button(onClick = onOpenViewer, enabled = mine?.active != true) { Text("3D viewer · scale") }
                // Save 3D model: the cropped, scaled model to Download/PLY_<app name>/ for other apps (file managers,
                // AnExplorer, Drive, headset viewers)
                val canSave = scale?.optString("scaled_model")?.isNotEmpty() == true
                OutlinedButton(
                    onClick = {
                        saving = true
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                runCatching { repository.saveModelToDownloads(scanId, DOWNLOAD_FOLDER) }
                            }
                            saving = false
                            saveResult = r.fold(
                                onSuccess = {
                                    true to String.format(
                                        Locale.US, "✓ Saved to %s (%.1f MB). Open it with Files, AnExplorer or Drive.",
                                        it.path, it.bytes / 1e6,
                                    )
                                },
                                onFailure = { false to "Could not save the 3D model: ${it.message ?: it}" },
                            )
                        }
                    },
                    enabled = canSave && !saving && mine?.active != true,
                ) { Text(if (saving) "Saving…" else "Save 3D model") }
                Text(
                    saveResult?.second ?: if (canSave) {
                        "Copies the cropped, scaled model (.ply, true size) to Download/$DOWNLOAD_FOLDER on this phone"
                    } else "Save 3D model: crop and scale the model first",
                    style = MaterialTheme.typography.bodySmall,
                    color = when (saveResult?.first) {
                        true -> MaterialTheme.colorScheme.primary
                        false -> MaterialTheme.colorScheme.error
                        null -> Grey
                    },
                )
                val segs = m.optJSONObject("segments")?.optJSONArray("segments")
                Text(
                    if (segs != null && segs.length() > 0) {
                        "🧩 Segments: " + (0 until segs.length()).joinToString(" · ") { k ->
                            val o = segs.getJSONObject(k)
                            String.format(Locale.US, "%s (%,d)", o.optString("name"), o.optInt("splats"))
                        }
                    } else "🧩 No segments yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (segs != null && segs.length() > 0) MaterialTheme.colorScheme.primary else Grey,
                )
                Button(onClick = onOpenSegments, enabled = mine?.active != true) { Text("Segment (box · lasso)") }
                val traits = m.optJSONObject("traits")?.optJSONArray("segments")
                val hasSegs = segs != null && segs.length() > 0
                Text(
                    if (traits != null && traits.length() > 0) {
                        "📐 " + (0 until traits.length()).joinToString(" · ") { k ->
                            val o = traits.getJSONObject(k)
                            String.format(
                                Locale.US, "%s: %.1f cm, %,.0f cm³, %,.0f cm²", o.optString("name"),
                                o.optDouble("height_cm"), o.optDouble("volume_cm3"), o.optDouble("surface_area_cm2"),
                            )
                        }
                    } else if (hasSegs) "📐 Traits not measured yet (or the segments changed)" else "📐 Traits: make segments first",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (traits != null && traits.length() > 0) MaterialTheme.colorScheme.primary else Grey,
                )
                Button(onClick = onOpenTraits, enabled = mine?.active != true && hasSegs) { Text("Traits (height · volume · area)") }
            }

            if (mine != null && mine.active) {
                Text(
                    when (mine.phase) {
                        "starting" -> "Starting the GPU…"
                        "loading" -> "Loading images…"
                        else -> "Training · ${mine.profile.label} profile"
                    },
                )
                LinearProgressIndicator(progress = { mine.fraction }, modifier = Modifier.fillMaxWidth())
                val elapsedMin = (System.currentTimeMillis() - mine.startedAtMs) / 60_000.0
                Text(
                    String.format(
                        Locale.US, "Step %,d / %,d · %.1f steps/s · %s · %,d splats · %.0f min elapsed",
                        mine.iter, mine.total, mine.stepsPerSecond, formatEta(mine), mine.splats, elapsedMin,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "You can leave the app or turn the screen off – training continues (see the notification). " +
                        "Keep the phone on the charger for long runs.",
                    style = MaterialTheme.typography.bodySmall, color = Grey,
                )
                OutlinedButton(onClick = { TrainingService.cancel(context) }) { Text("Cancel training") }
            } else {
                when (mine?.phase) {
                    "error" -> Text("Training failed: ${mine.message}", color = MaterialTheme.colorScheme.error)
                    "cancelled" -> Text("Training cancelled.", color = Grey)
                    "done" -> Text(
                        String.format(Locale.US, "Finished: %,d splats in %.0f min.", mine.splats, mine.trainSeconds / 60.0),
                    )
                    else -> Unit
                }
                libError?.let {
                    Text(
                        "The on-device trainer library is missing from this build. On the PC run: " +
                            "bash tools/build_train_native.sh, then bash tools/build_android.sh --install\n($it)",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TrainProfile.entries.forEach { p ->
                        FilterChip(selected = profile == p, onClick = { profile = p }, label = { Text(p.label) })
                    }
                }
                Text(
                    String.format(
                        Locale.US, "%s · %,d steps · %d px · est. %s on a Pixel 9",
                        profile.note, profile.steps, profile.maxRes, profile.estimate,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = startTraining, enabled = !otherActive && libError == null) {
                    Text(if (model != null) "Retrain 3D model" else "Train 3D model")
                }
                if (otherActive) {
                    Text("Another scan is training (${status?.scanId}).", style = MaterialTheme.typography.bodySmall, color = Grey)
                }
            }
        }
    }
}

/** Crop status of the trained model: box, kept splats, warnings; buttons to edit or (re)crop. */
@Composable
private fun CropInfo(model: JSONObject, cropping: Boolean, busy: Boolean, onCrop: () -> Unit, onEdit: () -> Unit) {
    val crop = model.optJSONObject("crop")
    if (crop != null) {
        val size = crop.optJSONObject("box")?.optJSONArray("size")
        val dims = if (size != null && size.length() == 3) {
            String.format(Locale.US, "%.0f × %.0f × %.0f mm", size.getDouble(0) * 1000, size.getDouble(2) * 1000, size.getDouble(1) * 1000)
        } else ""
        val how = when (crop.optString("source")) {
            "default_cube" -> "default cube around the focus point"
            "fit" -> "fitted to the object"
            else -> "edited"
        }
        val total = crop.optInt("splats_total")
        val kept = crop.optInt("splats_in_box")
        Text(
            String.format(
                Locale.US, "✂ Crop box %s (%s): %,d of %,d splats (%.1f %%)",
                dims, how, kept, total, if (total > 0) 100.0 * kept / total else 0.0,
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        val warnings = crop.optJSONArray("warnings")
        if (warnings != null) {
            for (i in 0 until warnings.length()) {
                Text("⚠ " + warnings.getString(i), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        OutlinedButton(onClick = onEdit, enabled = !busy) { Text("Edit crop box") }
    } else {
        model.optString("crop_error").takeIf { it.isNotEmpty() }?.let {
            Text("Crop failed: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCrop, enabled = !cropping && !busy) {
                Text(if (cropping) "Cropping…" else "Crop (500 mm cube)")
            }
            OutlinedButton(onClick = onEdit, enabled = !cropping && !busy) { Text("Edit crop box") }
        }
    }
}
