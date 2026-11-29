package com.plantsplat.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.media.MediaPlayer
import android.net.Uri
import android.view.SurfaceHolder
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay

/**
 * Plays one help video from res/raw with the platform VideoView (no extra library).
 * Portrait: the player on top, the chapter list below (tap a chapter to jump there).
 * Full screen: landscape, system bars hidden; Back or "Exit full screen" returns to portrait.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoScreen(video: HelpVideo, startS: Int, onBack: () -> Unit) {
    val state = rememberSaveable(video, saver = PlayerState.Saver) { PlayerState(startS * 1000, playWhenReady = true) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val activity = LocalContext.current.findActivity()

    // full screen = landscape without system bars; the activity handles orientation changes itself (manifest
    // configChanges), so the player keeps playing while the screen turns
    DisposableEffect(fullscreen, activity) {
        if (activity != null) setFullscreen(activity, fullscreen)
        onDispose { if (activity != null && fullscreen) setFullscreen(activity, false) }
    }
    BackHandler(enabled = fullscreen) { fullscreen = false }

    // leaving the app: remember where we were and pause (the VideoView lets go of its player when its surface goes)
    LifecycleResumeEffect(state) {
        onPauseOrDispose { state.pause() }
    }

    // follow the playback position
    LaunchedEffect(state) {
        while (true) {
            state.poll()
            delay(200)
        }
    }

    Column(Modifier.fillMaxSize().background(if (fullscreen) Color.Black else MaterialTheme.colorScheme.background)) {
        if (!fullscreen) {
            TopAppBar(
                title = { Text(video.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { TextButton(onClick = onBack) { Text("←") } },
            )
        }
        // the same player node in both layouts, so the video never restarts
        Player(
            video, state, fullscreen,
            onFullscreen = { fullscreen = it },
            modifier = if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        )
        if (!fullscreen) Details(video, state, Modifier.weight(1f).navigationBarsPadding())
    }
}

/** What the player is doing; position and play/pause survive a configuration change. */
@Stable
class PlayerState(startMs: Int, playWhenReady: Boolean) {
    var positionMs by mutableIntStateOf(startMs)
    var durationMs by mutableIntStateOf(0)
    /** What the user asked for (the player may still be preparing). */
    var playWhenReady by mutableStateOf(playWhenReady)
    var isPlaying by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    internal var view: VideoView? = null
    /** The prepared player, for exact seeks; null while there is none (not ready yet, or released with the surface). */
    internal var player: MediaPlayer? = null

    /** Jump to [ms]. Exact (closest frame) once the player is ready; otherwise it is applied when it gets ready. */
    fun seekTo(ms: Int) {
        val d = durationMs
        positionMs = if (d > 0) ms.coerceIn(0, d) else ms.coerceAtLeast(0)
        val p = player ?: return
        val exact = runCatching { p.seekTo(positionMs.toLong(), MediaPlayer.SEEK_CLOSEST) }.isSuccess
        if (!exact) view?.seekTo(positionMs)
    }

    fun play() {
        if (durationMs > 0 && positionMs >= durationMs - 300) seekTo(0) // ended: start again
        playWhenReady = true
        error = null
        view?.start() // VideoView starts as soon as it is prepared, if it isn't yet
    }

    fun pause() {
        poll()
        playWhenReady = false
        view?.pause()
        isPlaying = false
    }

    fun toggle() = if (playWhenReady) pause() else play()

    internal fun poll() {
        val v = view ?: return
        val playing = v.isPlaying
        if (playing && v.duration > 0) positionMs = v.currentPosition
        isPlaying = playing
        v.keepScreenOn = playing
    }

    internal fun onPrepared(mp: MediaPlayer) {
        player = mp
        durationMs = mp.duration
        if (positionMs > 0) seekTo(positionMs)
        if (playWhenReady) view?.start()
    }

    companion object {
        val Saver = listSaver<PlayerState, Any>(
            save = { listOf(it.positionMs, it.playWhenReady) },
            restore = { PlayerState(it[0] as Int, it[1] as Boolean) },
        )
    }
}

@Composable
private fun Player(
    video: HelpVideo,
    state: PlayerState,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    modifier: Modifier,
) {
    var controls by remember { mutableStateOf(true) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    // controls fade out after 3 s of playback without touches
    LaunchedEffect(controls, state.isPlaying, dragFraction) {
        if (controls && state.isPlaying && dragFraction == null) {
            delay(3000)
            controls = false
        }
    }

    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        // VideoView keeps the video's aspect ratio inside the space it is given; the Box centres it
        AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    setVideoURI(Uri.parse("android.resource://${ctx.packageName}/${video.raw}"))
                    setOnPreparedListener { mp -> state.onPrepared(mp) }
                    setOnCompletionListener {
                        state.playWhenReady = false
                        state.isPlaying = false
                        state.positionMs = state.durationMs
                        controls = true
                    }
                    setOnErrorListener { _, what, extra ->
                        state.error = "This video can't be played on this phone (error $what / $extra)."
                        state.player = null
                        true // no system dialog
                    }
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = Unit
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                        override fun surfaceDestroyed(holder: SurfaceHolder) { state.player = null } // VideoView releases it
                    })
                    state.view = this
                }
            },
            onRelease = { v ->
                state.player = null
                state.view = null
                v.stopPlayback()
            },
        )
        // tap anywhere on the video: show / hide the controls
        Box(
            Modifier.matchParentSize().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { controls = !controls },
        )
        state.error?.let {
            Text(it, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
        }
        if (controls || !state.playWhenReady) {
            Box(Modifier.matchParentSize().background(Color(0x59000000)))
            // full screen: keep the controls clear of a camera cutout (the system bars are hidden then)
            Box(Modifier.matchParentSize().then(if (fullscreen) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)) {
                if (fullscreen) {
                    val chapter = video.chapters.lastOrNull { it.startS * 1000 <= state.positionMs + 300 }
                    Text(
                        if (chapter != null) "${video.title} · ${chapter.title}" else video.title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.TopStart).padding(horizontal = 20.dp, vertical = 14.dp),
                    )
                }
                Box(
                    Modifier.align(Alignment.Center).size(if (fullscreen) 72.dp else 56.dp).clip(CircleShape)
                        .background(Color(0x99000000)).clickable {
                            state.toggle()
                            controls = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    PlayPauseIcon(state.playWhenReady, Modifier.size(if (fullscreen) 30.dp else 24.dp))
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val d = state.durationMs.takeIf { it > 0 } ?: (video.durationS * 1000)
                    val shownMs = dragFraction?.let { (it * d).toInt() } ?: state.positionMs
                    Text(
                        "${formatClock(shownMs)} / ${formatClock(d)}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                    Slider(
                        value = (shownMs.toFloat() / d).coerceIn(0f, 1f),
                        onValueChange = {
                            dragFraction = it
                            controls = true
                        },
                        onValueChangeFinished = {
                            dragFraction?.let { state.seekTo((it * d).toInt()) }
                            dragFraction = null
                        },
                        colors = SliderDefaults.colors(inactiveTrackColor = Color(0x66FFFFFF)),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    TextButton(onClick = { onFullscreen(!fullscreen) }) {
                        Text(if (fullscreen) "Exit full screen" else "Full screen", color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun Details(video: HelpVideo, state: PlayerState, modifier: Modifier) {
    val current = video.chapters.indexOfLast { it.startS * 1000 <= state.positionMs + 300 }
    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item {
            Column {
                Text(video.summary, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                if (video.chapters.isNotEmpty()) {
                    Text("Chapters", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(4.dp))
                } else {
                    Text(
                        "For every step in detail, watch the step-by-step tutorial on the Help tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        itemsIndexed(video.chapters) { i, c ->
            val now = i == current
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (now) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                    .clickable {
                        state.seekTo(c.startS * 1000)
                        state.play()
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    formatClock(c.startS * 1000),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(52.dp),
                )
                Text(
                    c.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                )
                if (c.step != null) {
                    Text(c.step, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun setFullscreen(activity: Activity, on: Boolean) {
    activity.requestedOrientation =
        if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
    if (on) {
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
    } else {
        bars.show(WindowInsetsCompat.Type.systemBars())
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
