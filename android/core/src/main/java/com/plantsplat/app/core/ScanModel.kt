package com.plantsplat.app.core

import java.util.Locale

/** Pinhole intrinsics of the saved (CPU) image, in pixels. Origin = top-left pixel corner convention used by ARCore. */
data class Intrinsics(
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
    val width: Int,
    val height: Int,
) {
    /** Key used to de-duplicate cameras (autofocus can change focal length very slightly). */
    fun key(): String = String.format(Locale.US, "%.1f_%.1f_%.1f_%.1f_%d_%d", fx, fy, cx, cy, width, height)

    /**
     * Projects a point given in CV camera coordinates (+Z forward). Returns (u, v) or null if behind the camera.
     */
    fun projectCv(xc: Double, yc: Double, zc: Double): DoubleArray? {
        if (zc <= 1e-6) return null
        return doubleArrayOf(fx * xc / zc + cx, fy * yc / zc + cy)
    }

    fun inside(u: Double, v: Double, margin: Double = 0.0): Boolean =
        u >= margin && v >= margin && u <= width - 1 - margin && v <= height - 1 - margin
}

/** A 2D observation of an ARCore feature point in one keyframe (pixel coordinates in that keyframe's image). */
data class Observation(val pointId: Int, val u: Double, val v: Double)

/** Everything we know about one saved keyframe. */
class KeyframeRecord(
    val index: Int,
    val imageName: String,
    val timestampNs: Long,
    val tRelMs: Long,
    /** Raw ARCore camera pose: tx, ty, tz, qx, qy, qz, qw (GL camera convention, sensor orientation). */
    val poseRaw: DoubleArray,
    val c2wGl: Mat4,
    val intrinsics: Intrinsics,
    val sharpness: Double,
    val observations: List<Observation>,
) {
    /** Set to true by the image writer once the JPEG is safely on disk. Only those frames are exported. */
    @Volatile
    var imageOk: Boolean = false

    val c2wCv: Mat4 get() = c2wGl * Mat4.GL_TO_CV
    val w2cCv: Mat4 get() = c2wCv.rigidInverse()
    val position: DoubleArray get() = c2wGl.translation()
}

/** Tunables for keyframe selection. Defaults are tuned for a potted plant at 0.3–1.0 m. */
data class RecorderConfig(
    val maxDurationMs: Long = 120_000L,
    val maxKeyframes: Int = 300,
    /** Minimum camera travel between keyframes. */
    val minTranslationM: Double = 0.04,
    /** ...or minimum rotation between keyframes. */
    val minRotationDeg: Double = 6.0,
    /** Hard rate limit (≈6.6 fps max). */
    val minIntervalMs: Long = 150L,
    /** A candidate is rejected as blurry if its sharpness < ratio × running average. */
    val blurRejectRatio: Double = 0.55,
    /** Never reject more than this many consecutive candidates (prevents starving in low light). */
    val maxConsecutiveBlurRejects: Int = 4,
)
