package com.plantsplat.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.plantsplat.app.data.ScanInfo
import com.plantsplat.app.data.ScanRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Bottom-bar tabs of the home screen. */
const val HOME_SCANS = 0
const val HOME_HELP = 1
const val HOME_ABOUT = 2

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    repository: ScanRepository,
    tab: Int, // HOME_SCANS, HOME_HELP or HOME_ABOUT; kept by the caller so it survives opening a video
    onTab: (Int) -> Unit,
    onNewScan: () -> Unit,
    onOpenScan: (String) -> Unit,
    onPlayVideo: (HelpVideo, Int) -> Unit,
) {
    var scans by remember { mutableStateOf<List<ScanInfo>?>(null) }
    LaunchedEffect(Unit) { scans = withContext(Dispatchers.IO) { repository.list() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (tab) {
                            HOME_HELP -> "Help"
                            HOME_ABOUT -> "About ${AppInfo.NAME}"
                            else -> "${AppInfo.NAME} — 3D plant phenotyping"
                        },
                    )
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == HOME_SCANS, onClick = { onTab(HOME_SCANS) },
                    icon = { Text("🌱") }, label = { Text("Scans") },
                )
                NavigationBarItem(
                    selected = tab == HOME_HELP, onClick = { onTab(HOME_HELP) },
                    icon = { Text("?", fontWeight = FontWeight.Bold) }, label = { Text("Help") },
                )
                NavigationBarItem(
                    selected = tab == HOME_ABOUT, onClick = { onTab(HOME_ABOUT) },
                    icon = { Text("ⓘ") }, label = { Text("About") },
                )
            }
        },
        floatingActionButton = {
            if (tab == HOME_SCANS) ExtendedFloatingActionButton(onClick = onNewScan) { Text("●  New scan") }
        },
    ) { padding ->
        val list = scans
        when {
            tab == HOME_HELP -> HelpContent(Modifier.padding(padding), onPlay = onPlayVideo)
            tab == HOME_ABOUT -> AboutContent(repository, Modifier.padding(padding))
            list == null -> Unit
            list.isEmpty() -> EmptyState(Modifier.padding(padding))
            else -> LazyColumn(
                contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(padding).fillMaxSize(),
            ) {
                items(list, key = { it.id }) { scan -> ScanCard(scan) { onOpenScan(scan.id) } }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScanCard(scan: ScanInfo, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp)) {
            Text(scan.id, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            if (!scan.complete) {
                Text("Incomplete capture (no scan.json) — open to delete", color = Color(0xFFFF8A65))
            } else {
                Text(
                    String.format(
                        Locale.US, "%d keyframes · %d points · %.0f s · %s · coverage %.0f%%",
                        scan.keyframes, scan.points, scan.durationMs / 1000.0, scan.imageSize, scan.coverageOverall * 100,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusChip("Captured", scan.status("captured"))
                    StatusChip("3DGS", scan.status("trained"))
                    StatusChip("Scaled", scan.status("scaled"))
                    StatusChip("Segmented", scan.status("segmented"))
                    StatusChip("Traits", scan.status("measured"))
                }
            }
        }
    }
}

@Composable
fun StatusChip(label: String, done: Boolean) {
    Text(
        (if (done) "✓ " else "○ ") + label,
        color = if (done) MaterialTheme.colorScheme.primary else Color(0xFF8A938C),
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun EmptyState(modifier: Modifier) {
    Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("No scans yet", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text(
            "Tips for a good capture:\n" +
                "• Even, diffuse light; avoid direct sun and moving shadows.\n" +
                "• Put the pot on a textured mat or newspaper so tracking has features.\n" +
                "• Tap the pot to set the centre, then press record.\n" +
                "• Walk 3 slow loops: low (side), ~30°, and from above. 60–110 s is ideal.\n" +
                "• Keep 30–60 cm from the plant; keep the whole plant in view.\n" +
                "• Don't touch the plant — leaves must not move during capture.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
