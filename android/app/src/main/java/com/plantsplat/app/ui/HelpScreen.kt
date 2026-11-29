package com.plantsplat.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.RawRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.plantsplat.app.R
import java.util.Locale

/** One chapter of a help video: where it starts, what it shows, and the app step it belongs to (for the jump chips). */
data class Chapter(val startS: Int, val title: String, val step: String? = null)

/**
 * The help videos built into the app (res/raw), so they play without internet.
 * Made from the full-quality videos in data/video with tools/video/make_app_videos.sh;
 * its keyframe list must match the chapter starts below.
 */
enum class HelpVideo(
    val title: String,
    val summary: String,
    @RawRes val raw: Int,
    @DrawableRes val poster: Int,
    val durationS: Int,
    val chapters: List<Chapter>,
) {
    TUTORIAL(
        title = "Step-by-step tutorial",
        summary = "From a phone video to plant traits: every step in the app, with how each one works underneath.",
        raw = R.raw.help_tutorial,
        poster = R.drawable.help_tutorial_poster,
        durationS = 283,
        chapters = listOf(
            Chapter(0, "Introduction: what you need"),
            Chapter(12, "The five steps"),
            Chapter(28, "Install, Home and About"),
            Chapter(44, "Set up the scene", "Capture"),
            Chapter(64, "Capture: three slow loops", "Capture"),
            Chapter(86, "How it works: camera tracking (ARCore)"),
            Chapter(101, "Train the 3D model", "Train"),
            Chapter(122, "How it works: 3D Gaussian splatting"),
            Chapter(147, "Crop: keep the plant, drop the room", "Crop"),
            Chapter(166, "Scale to real units", "Scale"),
            Chapter(193, "Segment each object (box · lasso)", "Segment"),
            Chapter(224, "Measure traits", "Traits"),
            Chapter(254, "Results on your PC", "Export"),
            Chapter(268, "Developer and publication"),
        ),
    ),
    PROMO(
        title = "SasyaMetric in 30 seconds",
        summary = "What the app does and who made it, in short.",
        raw = R.raw.help_promo,
        poster = R.drawable.help_promo_poster,
        durationS = 30,
        chapters = emptyList(),
    ),
}

/** Help tab: the two videos (with jumps to each step of the tutorial) and a written quick start. */
@Composable
fun HelpContent(modifier: Modifier = Modifier, onPlay: (HelpVideo, Int) -> Unit) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "The videos are part of the app and play without internet. Tap Full screen in the player to watch in landscape.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        VideoCard(HelpVideo.TUTORIAL, onPlay)
        VideoCard(HelpVideo.PROMO, onPlay)
        QuickStart()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoCard(video: HelpVideo, onPlay: (HelpVideo, Int) -> Unit) {
    val jumps = video.chapters.filter { it.step != null }.distinctBy { it.step }
    Card(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clickable { onPlay(video, 0) }) {
            Image(
                painterResource(video.poster),
                contentDescription = video.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            PlayBadge(Modifier.align(Alignment.Center))
            Text(
                formatClock(video.durationS * 1000),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Column(Modifier.padding(16.dp)) {
            Text(video.title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(video.summary, style = MaterialTheme.typography.bodyMedium)
            if (jumps.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Jump to a step", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    jumps.forEach { c ->
                        AssistChip(
                            onClick = { onPlay(video, c.startS) },
                            label = { Text("${c.step} · ${formatClock(c.startS * 1000)}") },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickStart() {
    val steps = listOf(
        "Capture" to "Tap New scan, put the pot on a textured mat with a ruler next to it, tap the pot to set the centre, " +
            "then record three slow loops (low, about 30°, from above). 60–110 s is ideal.",
        "Train" to "Open the scan and train the 3D model (3D Gaussian splatting). Standard takes about 27 min on a Pixel 9 " +
            "and keeps running with the screen off.",
        "Crop" to "Edit crop box: keep the plant and pot, drop the room.",
        "Scale" to "3D viewer · scale: tap Pick points, tap both ends of the ruler, type the real distance (whole mm), " +
            "tap Add reference, then Apply scale. Back on the scan screen, Save 3D model copies the cropped, scaled " +
            "model (.ply) to Download/PLY_${AppInfo.NAME}, for other apps and VR headsets.",
        "Segment" to "Segment (box · lasso): one segment per object, each with a category (Plant, Weed, Pot …).",
        "Traits" to "Traits: height, volume, surface area, convex hull volume and area, and one-sided leaf area, " +
            "for each segment and each category.",
        "Export" to "Everything is saved with the scan on the phone. On a PC, tools/pull_model.sh copies the models, " +
            "segments and trait tables.",
    )
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Quick start", style = MaterialTheme.typography.titleMedium)
            steps.forEachIndexed { i, (name, text) ->
                Row {
                    Box(
                        Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${i + 1}",
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.labelLarge)
                        Text(text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

/** Round "play" badge drawn over a poster. */
@Composable
internal fun PlayBadge(modifier: Modifier = Modifier) {
    Box(
        modifier.size(64.dp).clip(CircleShape).background(Color(0x99000000)),
        contentAlignment = Alignment.Center,
    ) {
        PlayPauseIcon(playing = false, modifier = Modifier.size(28.dp))
    }
}

/** Play triangle, or pause bars when [playing]; drawn, so it needs no icon library or font glyph. */
@Composable
internal fun PlayPauseIcon(playing: Boolean, modifier: Modifier = Modifier, color: Color = Color.White) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (playing) {
            val bw = w * 0.22f
            drawRect(color, Offset(w * 0.2f, h * 0.15f), Size(bw, h * 0.7f))
            drawRect(color, Offset(w * 0.58f, h * 0.15f), Size(bw, h * 0.7f))
        } else {
            val p = Path().apply {
                moveTo(w * 0.28f, h * 0.14f)
                lineTo(w * 0.88f, h * 0.5f)
                lineTo(w * 0.28f, h * 0.86f)
                close()
            }
            drawPath(p, color)
        }
    }
}

/** m:ss */
internal fun formatClock(ms: Int): String {
    val s = ms.coerceAtLeast(0) / 1000
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}
