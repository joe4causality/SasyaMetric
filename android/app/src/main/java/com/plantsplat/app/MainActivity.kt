package com.plantsplat.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.plantsplat.app.capture.CaptureScreen
import com.plantsplat.app.data.ScanRepository
import com.plantsplat.app.ui.CropEditorScreen
import com.plantsplat.app.ui.FirstRunNotice
import com.plantsplat.app.ui.HOME_SCANS
import com.plantsplat.app.ui.HelpVideo
import com.plantsplat.app.ui.HomeScreen
import com.plantsplat.app.ui.PlantSplatTheme
import com.plantsplat.app.ui.ScanDetailScreen
import com.plantsplat.app.ui.SegmentScreen
import com.plantsplat.app.ui.TraitsScreen
import com.plantsplat.app.ui.VideoScreen
import com.plantsplat.app.ui.ViewerScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = ScanRepository(applicationContext)
        setContent {
            PlantSplatTheme { App(repository) }
        }
    }
}

/** Screens of the app. Home holds the Scans, Help and About tabs. */
sealed interface Screen {
    data object Home : Screen
    data object Capture : Screen
    data class Detail(val scanId: String) : Screen
    data class CropEditor(val scanId: String) : Screen
    data class Viewer(val scanId: String) : Screen
    data class Segments(val scanId: String) : Screen
    data class Traits(val scanId: String) : Screen
    data class Video(val video: HelpVideo, val startS: Int) : Screen
}

@Composable
private fun App(repository: ScanRepository) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var homeTab by rememberSaveable { mutableIntStateOf(HOME_SCANS) } // back from a video lands on the Help tab again
    // on Help or About, Back goes to the scan list first
    BackHandler(enabled = screen == Screen.Home && homeTab != HOME_SCANS) { homeTab = HOME_SCANS }
    BackHandler(enabled = screen != Screen.Home) {
        screen = when (val s = screen) {
            is Screen.CropEditor -> Screen.Detail(s.scanId)
            is Screen.Viewer -> Screen.Detail(s.scanId)
            is Screen.Segments -> Screen.Detail(s.scanId)
            is Screen.Traits -> Screen.Detail(s.scanId)
            else -> Screen.Home
        }
    }

    when (val s = screen) {
        Screen.Home -> HomeScreen(
            repository,
            tab = homeTab,
            onTab = { homeTab = it },
            onNewScan = { screen = Screen.Capture },
            onOpenScan = { screen = Screen.Detail(it) },
            onPlayVideo = { video, startS -> screen = Screen.Video(video, startS) },
        )
        Screen.Capture -> CaptureScreen(
            repository,
            onFinished = { id -> screen = Screen.Detail(id) },
            onBack = { screen = Screen.Home },
        )
        is Screen.Detail -> ScanDetailScreen(
            repository, s.scanId,
            onBack = { screen = Screen.Home },
            onEditCrop = { screen = Screen.CropEditor(s.scanId) },
            onOpenViewer = { screen = Screen.Viewer(s.scanId) },
            onOpenSegments = { screen = Screen.Segments(s.scanId) },
            onOpenTraits = { screen = Screen.Traits(s.scanId) },
        )
        is Screen.CropEditor -> CropEditorScreen(repository, s.scanId, onDone = { screen = Screen.Detail(s.scanId) })
        is Screen.Viewer -> ViewerScreen(repository, s.scanId, onDone = { screen = Screen.Detail(s.scanId) })
        is Screen.Segments -> SegmentScreen(repository, s.scanId, onDone = { screen = Screen.Detail(s.scanId) })
        is Screen.Traits -> TraitsScreen(repository, s.scanId, onDone = { screen = Screen.Detail(s.scanId) })
        is Screen.Video -> VideoScreen(s.video, s.startS, onBack = { screen = Screen.Home })
    }
    FirstRunNotice() // once: what stays on the phone + the ARCore disclosure Google requires
}
