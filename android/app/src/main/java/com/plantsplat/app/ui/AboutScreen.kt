package com.plantsplat.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.ar.core.ArCoreApk
import com.plantsplat.app.BuildConfig
import com.plantsplat.app.R
import com.plantsplat.app.data.ScanRepository
import com.plantsplat.app.train.NativeTrainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

/** About the app: version, developer, publication, what it does, data and privacy, measurement notes, components. */
object AppInfo {
    /** "SasyaMetric" or "SasyaARmetric" (build flavor, see app/build.gradle.kts). */
    val NAME: String = BuildConfig.APP_NAME
    val TAGLINE: String = BuildConfig.APP_TAGLINE
    const val DEVELOPER = "Joe Johnson, PhD"
    const val AFFILIATION = "Texas A&M University"
    const val EMAIL = "joe4robotics@gmail.com"
    const val ARTICLE_URL = "https://www.sciencedirect.com/science/article/pii/S2772375526008932"
    const val ARTICLE_TITLE = "Neural scene reconstruction and 3D spatial analysis for high-throughput phytomorphology " +
        "of shoot and root structures in complex mixed-species systems"
    const val ARTICLE_AUTHORS = "Joe Johnson, Purushottam Gyawali, and Muthukumar Bagavathiannan"
    const val ARTICLE_SOURCE = "Smart Agricultural Technology (Elsevier), 2026"
    val version: String get() = "${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})"
}

@Composable
fun AboutContent(repository: ScanRepository, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var storage by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var arcore by remember { mutableStateOf<String?>(null) }
    var engineReady by remember { mutableStateOf<Boolean?>(null) }
    var showPolicy by remember { mutableStateOf(false) }
    if (showPolicy) PrivacyPolicyDialog(onDismiss = { showPolicy = false })
    LaunchedEffect(Unit) {
        storage = withContext(Dispatchers.IO) { repository.storageSummary() }
        engineReady = withContext(Dispatchers.IO) { NativeTrainer.loadError == null } // loads the .so off the main thread
        // ARCore may answer "checking" first: ask again for a few seconds
        repeat(10) {
            val a = runCatching { ArCoreApk.getInstance().checkAvailability(context) }.getOrNull()
            arcore = a?.let { arcoreText(it) } ?: "unknown"
            if (a == null || !a.isTransient) return@LaunchedEffect
            delay(500)
        }
    }

    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section(AppInfo.NAME) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painterResource(R.drawable.sasyametric_logo),
                    contentDescription = "${AppInfo.NAME} logo: a peacock feather made of crops",
                    modifier = Modifier.size(72.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("3D plant phenotyping on the phone", style = MaterialTheme.typography.titleSmall)
                    Text(
                        AppInfo.TAGLINE,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Line("Version", AppInfo.version)
            Line("Build", BuildConfig.BUILD_TYPE)
            Line("3DGS engine", "Brush ${BuildConfig.BRUSH_COMMIT}")
        }

        Section("Developer") {
            Text(AppInfo.DEVELOPER, style = MaterialTheme.typography.titleMedium)
            Text(AppInfo.AFFILIATION, style = MaterialTheme.typography.bodyLarge)
            Text(AppInfo.EMAIL, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
            OutlinedButton(onClick = {
                open(
                    context,
                    Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${AppInfo.EMAIL}")).putExtra(
                        Intent.EXTRA_SUBJECT, "${AppInfo.NAME} ${AppInfo.version}",
                    ),
                    "No email app found",
                )
            }) { Text("Email the developer") }
        }

        Section("Publication") {
            Text(AppInfo.ARTICLE_TITLE, style = MaterialTheme.typography.titleMedium)
            Text(AppInfo.ARTICLE_AUTHORS, style = MaterialTheme.typography.bodyMedium)
            Text(AppInfo.ARTICLE_SOURCE, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
            Text(AppInfo.ARTICLE_URL, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            OutlinedButton(onClick = {
                open(context, Intent(Intent.ACTION_VIEW, Uri.parse(AppInfo.ARTICLE_URL)), "No web browser found")
            }) { Text("Open the article") }
            Note("If you use ${AppInfo.NAME} results in research, please cite this article.")
        }

        Section("What it does") {
            Body(
                "1. Capture: a multi-view video (up to 120 s) with ARCore camera poses.\n" +
                    "2. Train: a 3D Gaussian Splatting model, on the phone.\n" +
                    "3. Scale: pick two points and enter their real distance (10–2000 mm, whole mm).\n" +
                    "4. Segment: box and lasso selection, with categories (reuse one or add a new one).\n" +
                    "5. Traits per segment and per category: height (cm), volume (cm³), surface area (cm²), " +
                    "convex hull volume and area, one-sided leaf area; distances between two points in the 3D viewer.",
            )
        }

        Section("Data and privacy") {
            Body(Privacy.SUMMARY)
            Text(Privacy.ARCORE_NOTICE, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            storage?.let { (n, bytes) ->
                Line("Stored", String.format(Locale.US, "%d scan(s), %.1f MB", n, bytes / 1e6))
            }
            OutlinedButton(onClick = { showPolicy = true }) { Text("Privacy policy") }
            OutlinedButton(onClick = { openUrl(context, Privacy.ARCORE_DATA_URL) }) { Text("How ARCore handles your data") }
            Note(
                "Results per model: traits.csv, traits_by_category.csv, traits.json, segment and surface PLY files. " +
                    "Traits screen · Share results sends them as a ZIP (with the development build, " +
                    "tools/pull_model.sh copies them to a PC). Scan screen · Save 3D model copies the cropped, scaled " +
                    "model (.ply) to Download/PLY_${AppInfo.NAME} on this phone.",
            )
        }

        Section("Measurement notes") {
            Body(
                "• Real units need a scale (step 3); unscaled results are in model units.\n" +
                    "• Height and convex hull are robust. Surface area, one-sided leaf area and volume depend on the " +
                    "surface grid: use the same grid for everything you compare.\n" +
                    "• Leaves are thin: their volume mostly reflects the grid, so use the convex hull volume for a plant.\n" +
                    "• Check the results against hand measurements before relying on them.",
            )
            Note("Research software, provided as is, without warranty.")
        }

        Section("This device") {
            Line("Phone", "${Build.MANUFACTURER} ${Build.MODEL}")
            Line("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            Line("ARCore", arcore ?: "checking…")
            Line("Training engine", when (engineReady) { null -> "checking…"; true -> "ready"; false -> "not available" })
            Note("Needs Android 11+, Google Play Services for AR (ARCore) and a Vulkan GPU (arm64).")
        }

        Section("Open-source components") {
            Body(
                "• Brush (3D Gaussian Splatting training, Apache-2.0), commit ${BuildConfig.BRUSH_COMMIT}\n" +
                    "• Google ARCore SDK (camera tracking)\n" +
                    "• Kotlin, Jetpack Compose and AndroidX (Apache-2.0)",
            )
        }
    }
}

private fun arcoreText(a: ArCoreApk.Availability): String = when {
    a == ArCoreApk.Availability.SUPPORTED_INSTALLED -> "installed"
    a == ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD -> "needs an update"
    a == ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED -> "not installed"
    a.isUnknown -> "checking…"
    else -> "not supported on this phone"
}

private fun open(context: Context, intent: Intent, failure: String) {
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.width(130.dp), style = MaterialTheme.typography.bodyMedium, color = EditorGrey)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = EditorGrey)
