package com.plantsplat.app.core

import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Accumulates ARCore feature points across frames. ARCore keeps refining a point's position while it is
 * tracked, so we keep the most recent estimate per point id. Colors are averaged over all keyframes that saw it.
 * Thread-safe: positions are updated on the GL thread, colors from the image-writer thread.
 */
class PointAccumulator {
    class Entry(
        var x: Double, var y: Double, var z: Double,
        var confidence: Float,
        var updates: Int = 0,
        var rSum: Long = 0, var gSum: Long = 0, var bSum: Long = 0, var colorSamples: Int = 0,
    ) {
        fun copy() = Entry(x, y, z, confidence, updates, rSum, gSum, bSum, colorSamples)
        fun rgb(): IntArray = if (colorSamples == 0) intArrayOf(128, 128, 128) else intArrayOf(
            (rSum / colorSamples).toInt(), (gSum / colorSamples).toInt(), (bSum / colorSamples).toInt(),
        )
    }

    private val map = HashMap<Int, Entry>()

    @Synchronized
    fun update(id: Int, x: Double, y: Double, z: Double, confidence: Float) {
        // ARCore occasionally reports NaN for a point it has lost; keep the last finite estimate instead.
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        val e = map[id]
        if (e == null) {
            map[id] = Entry(x, y, z, confidence, 1)
        } else {
            e.x = x; e.y = y; e.z = z; e.confidence = confidence; e.updates++
        }
    }

    @Synchronized
    fun addColor(id: Int, r: Int, g: Int, b: Int) {
        val e = map[id] ?: return
        e.rSum += r; e.gSum += g; e.bSum += b; e.colorSamples++
    }

    @Synchronized
    fun snapshot(): Map<Int, Entry> = map.mapValues { it.value.copy() }

    @get:Synchronized
    val size: Int get() = map.size
}

/** Rejects motion-blurred candidates relative to a running average of recent sharpness values. */
class SharpnessGate(
    private val ratio: Double,
    private val maxConsecutiveRejects: Int,
    private val alpha: Double = 0.2,
) {
    private var ema = -1.0
    private var rejects = 0

    fun accept(sharpness: Double): Boolean {
        if (ema < 0) {
            ema = sharpness
            return true
        }
        val ok = sharpness >= ratio * ema || rejects >= maxConsecutiveRejects
        ema = (1 - alpha) * ema + alpha * sharpness
        rejects = if (ok) 0 else rejects + 1
        return ok
    }
}

/**
 * Tracks which viewing directions around the scan centre have been captured:
 * 24 azimuth sectors (15° each) × 3 elevation bands (side < 20°, oblique 20–45°, top ≥ 45°).
 */
class CoverageTracker(val azimuthBins: Int = 24) {
    var center: DoubleArray? = null
        private set
    private val bins = Array(3) { BooleanArray(azimuthBins) }
    private val radii = ArrayList<Double>()

    fun setCenter(c: DoubleArray) {
        center = c.copyOf()
    }

    fun add(cameraPos: DoubleArray) {
        val c = center ?: return
        val dx = cameraPos[0] - c[0]
        val dy = cameraPos[1] - c[1]
        val dz = cameraPos[2] - c[2]
        val h = sqrt(dx * dx + dz * dz)
        val el = Math.toDegrees(atan2(dy, h))
        val az = Math.toDegrees(atan2(dx, dz)) // -180..180
        val bin = (floor((az + 180.0) / (360.0 / azimuthBins)).toInt()).coerceIn(0, azimuthBins - 1)
        bins[band(el)][bin] = true
        radii.add(sqrt(dx * dx + dy * dy + dz * dz))
    }

    fun band(elevationDeg: Double): Int = when {
        elevationDeg < 20.0 -> 0
        elevationDeg < 45.0 -> 1
        else -> 2
    }

    /** Copy of the coverage grid [band][azimuthBin]. */
    fun grid(): Array<BooleanArray> = Array(3) { bins[it].copyOf() }

    /** Fraction covered per band (side, oblique, top) and overall. */
    fun fractions(): DoubleArray {
        val per = DoubleArray(3) { b -> bins[b].count { it }.toDouble() / azimuthBins }
        return doubleArrayOf(per[0], per[1], per[2], per.average())
    }

    fun medianRadius(): Double {
        if (radii.isEmpty()) return Double.NaN
        val s = radii.sorted()
        return s[s.size / 2]
    }
}

/**
 * Core capture state machine, independent of Android/ARCore types so it can be unit tested.
 * Call order per camera frame (GL thread):
 *   1. wantsKeyframe(t, c2w)          -> cheap pose-based check
 *   2. acceptSharpness(sharpness)     -> blur gate (only for candidates)
 *   3. addKeyframe(...)               -> stores record + feature-point observations
 */
class ScanRecorder(val config: RecorderConfig = RecorderConfig()) {
    val keyframes = ArrayList<KeyframeRecord>()
    val points = PointAccumulator()
    val coverage = CoverageTracker()
    private val gate = SharpnessGate(config.blurRejectRatio, config.maxConsecutiveBlurRejects)
    private var startNs = -1L

    var blurRejected = 0
        private set

    fun setCenter(c: DoubleArray) = coverage.setCenter(c)

    fun start(timestampNs: Long) {
        startNs = timestampNs
    }

    fun elapsedMs(timestampNs: Long): Long = if (startNs < 0) 0 else (timestampNs - startNs) / 1_000_000L

    fun isFull(timestampNs: Long): Boolean =
        keyframes.size >= config.maxKeyframes || elapsedMs(timestampNs) >= config.maxDurationMs

    fun wantsKeyframe(timestampNs: Long, c2wGl: Mat4): Boolean {
        if (startNs < 0 || isFull(timestampNs)) return false
        val last = keyframes.lastOrNull() ?: return true
        val dtMs = (timestampNs - last.timestampNs) / 1_000_000L
        if (dtMs < config.minIntervalMs) return false
        val moved = Mat4.distance(c2wGl.translation(), last.position)
        val turned = Mat4.rotationAngleDeg(c2wGl, last.c2wGl)
        return moved >= config.minTranslationM || turned >= config.minRotationDeg
    }

    fun acceptSharpness(sharpness: Double): Boolean {
        val ok = gate.accept(sharpness)
        if (!ok) blurRejected++
        return ok
    }

    /**
     * @param poseRaw    ARCore camera pose (tx, ty, tz, qx, qy, qz, qw) — Camera.getPose(), GL convention.
     * @param pointIds   ARCore point-cloud ids for this frame.
     * @param pointXyzc  Packed x, y, z, confidence for each id (world frame).
     */
    fun addKeyframe(
        timestampNs: Long,
        poseRaw: DoubleArray,
        intrinsics: Intrinsics,
        sharpness: Double,
        pointIds: IntArray,
        pointXyzc: FloatArray,
        pointCount: Int,
    ): KeyframeRecord {
        val c2w = Mat4.fromPose(poseRaw[0], poseRaw[1], poseRaw[2], poseRaw[3], poseRaw[4], poseRaw[5], poseRaw[6])
        val w2cCv = (c2w * Mat4.GL_TO_CV).rigidInverse()
        val obs = ArrayList<Observation>(pointCount)
        for (i in 0 until pointCount) {
            val id = pointIds[i]
            val x = pointXyzc[4 * i].toDouble()
            val y = pointXyzc[4 * i + 1].toDouble()
            val z = pointXyzc[4 * i + 2].toDouble()
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            points.update(id, x, y, z, pointXyzc[4 * i + 3])
            val pc = w2cCv.transformPoint(x, y, z)
            val uv = intrinsics.projectCv(pc[0], pc[1], pc[2]) ?: continue
            if (intrinsics.inside(uv[0], uv[1], margin = 1.0)) obs.add(Observation(id, uv[0], uv[1]))
        }
        val idx = keyframes.size
        val rec = KeyframeRecord(
            index = idx,
            imageName = String.format(java.util.Locale.US, "frame_%05d.jpg", idx),
            timestampNs = timestampNs,
            tRelMs = elapsedMs(timestampNs),
            poseRaw = poseRaw.copyOf(),
            c2wGl = c2w,
            intrinsics = intrinsics,
            sharpness = sharpness,
            observations = obs,
        )
        keyframes.add(rec)
        coverage.add(rec.position)
        return rec
    }
}
