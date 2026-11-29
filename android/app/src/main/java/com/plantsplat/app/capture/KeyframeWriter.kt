package com.plantsplat.app.capture

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import android.util.Log
import com.plantsplat.app.core.KeyframeRecord
import com.plantsplat.app.core.PointAccumulator
import com.plantsplat.app.core.YuvFrame
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Copies a YUV_420_888 image into a [YuvFrame] so the ARCore image can be closed immediately. */
fun Image.toYuvFrame(): YuvFrame {
    require(format == ImageFormat.YUV_420_888) { "Unexpected camera image format $format" }
    fun ByteBuffer.copyAll(): ByteArray {
        val b = duplicate()
        b.rewind()
        return ByteArray(b.remaining()).also { b.get(it) }
    }
    val yP = planes[0]
    val uP = planes[1]
    val vP = planes[2]
    // YUV_420_888 guarantees U and V share row stride and pixel stride; Y pixel stride is always 1.
    return YuvFrame(
        width = width, height = height,
        y = yP.buffer.copyAll(), yRowStride = yP.rowStride,
        u = uP.buffer.copyAll(), v = vP.buffer.copyAll(),
        uvRowStride = uP.rowStride, uvPixelStride = uP.pixelStride,
    )
}

/**
 * Encodes keyframes to JPEG on a single background thread and samples feature-point colours from them.
 * The GL thread never blocks on disk I/O; [pending] lets the capture loop apply back-pressure.
 */
class KeyframeWriter(
    private val imagesDir: File,
    private val points: PointAccumulator,
    private val jpegQuality: Int = 92,
) {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "keyframe-writer").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    val pending = AtomicInteger(0)
    val written = AtomicInteger(0)

    @Volatile
    var lastError: String? = null
        private set

    fun submit(record: KeyframeRecord, yuv: YuvFrame) {
        pending.incrementAndGet()
        executor.execute {
            try {
                val yuvImage = YuvImage(yuv.toNv21(), ImageFormat.NV21, yuv.width, yuv.height, null)
                val tmp = File(imagesDir, record.imageName + ".part")
                FileOutputStream(tmp).use { os ->
                    check(yuvImage.compressToJpeg(Rect(0, 0, yuv.width, yuv.height), jpegQuality, os)) { "JPEG encode failed" }
                }
                check(tmp.renameTo(File(imagesDir, record.imageName))) { "rename failed for ${record.imageName}" }
                for (o in record.observations) {
                    val c = yuv.rgbAt(o.u.toInt(), o.v.toInt())
                    points.addColor(o.pointId, (c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
                }
                record.imageOk = true
                written.incrementAndGet()
            } catch (t: Throwable) {
                lastError = t.message
                Log.e(TAG, "Failed to write ${record.imageName}", t)
            } finally {
                pending.decrementAndGet()
            }
        }
    }

    /** Waits for all queued frames to be written. Returns false on timeout. */
    fun drainAndShutdown(timeoutMs: Long = 60_000): Boolean {
        executor.shutdown()
        return executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)
    }

    companion object {
        private const val TAG = "KeyframeWriter"
    }
}
