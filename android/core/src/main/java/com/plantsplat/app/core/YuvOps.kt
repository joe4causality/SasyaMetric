package com.plantsplat.app.core

/**
 * A copy of one YUV_420_888 camera image (ARCore CPU image), detached from the android.media.Image so the
 * image can be closed immediately on the GL thread and the heavy work done on a background thread.
 * Each plane is copied verbatim with its own row/pixel strides.
 */
class YuvFrame(
    val width: Int,
    val height: Int,
    val y: ByteArray,
    val yRowStride: Int,
    val u: ByteArray,
    val v: ByteArray,
    val uvRowStride: Int,
    val uvPixelStride: Int,
) {
    fun luma(px: Int, py: Int): Int = y[py * yRowStride + px].toInt() and 0xFF

    /** Returns packed 0xRRGGBB at an integer pixel (BT.601 full-range, as used by Android cameras). */
    fun rgbAt(px: Int, py: Int): Int {
        val yy = luma(px, py).toDouble()
        val uvIdx = (py / 2) * uvRowStride + (px / 2) * uvPixelStride
        val uu = (u[uvIdx].toInt() and 0xFF) - 128.0
        val vv = (v[uvIdx].toInt() and 0xFF) - 128.0
        val r = (yy + 1.402 * vv).toInt().coerceIn(0, 255)
        val g = (yy - 0.344136 * uu - 0.714136 * vv).toInt().coerceIn(0, 255)
        val b = (yy + 1.772 * uu).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    /** Interleaves into NV21 (Y plane, then V/U pairs) — the layout android.graphics.YuvImage expects. */
    fun toNv21(): ByteArray {
        val ySize = width * height
        val out = ByteArray(ySize + 2 * ((width + 1) / 2) * ((height + 1) / 2))
        for (row in 0 until height) System.arraycopy(y, row * yRowStride, out, row * width, width)
        var o = ySize
        val cw = width / 2
        val ch = height / 2
        for (row in 0 until ch) {
            var idx = row * uvRowStride
            for (col in 0 until cw) {
                out[o++] = v[idx]
                out[o++] = u[idx]
                idx += uvPixelStride
            }
        }
        return out
    }

    /**
     * Focus/motion-blur score: variance of the 4-neighbour Laplacian of luma, sampled every [step] pixels over the
     * central 60% of the frame. Higher = sharper. Only meaningful relative to other frames of the same scan.
     */
    fun sharpness(step: Int = 4): Double {
        val x0 = (width * 0.2).toInt().coerceAtLeast(1)
        val x1 = (width * 0.8).toInt().coerceAtMost(width - 2)
        val y0 = (height * 0.2).toInt().coerceAtLeast(1)
        val y1 = (height * 0.8).toInt().coerceAtMost(height - 2)
        var n = 0
        var sum = 0.0
        var sum2 = 0.0
        var py = y0
        while (py <= y1) {
            var px = x0
            val row = py * yRowStride
            while (px <= x1) {
                val c = y[row + px].toInt() and 0xFF
                val l = y[row + px - 1].toInt() and 0xFF
                val r = y[row + px + 1].toInt() and 0xFF
                val t = y[row - yRowStride + px].toInt() and 0xFF
                val b = y[row + yRowStride + px].toInt() and 0xFF
                val lap = (4 * c - l - r - t - b).toDouble()
                sum += lap
                sum2 += lap * lap
                n++
                px += step
            }
            py += step
        }
        if (n == 0) return 0.0
        val mean = sum / n
        return sum2 / n - mean * mean
    }
}
