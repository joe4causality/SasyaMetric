package com.plantsplat.app.core

import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generates a synthetic "ARCore" scan of a plant-like point set and exports it with [DatasetWriter].
 * Camera poses are built in the OpenGL convention exactly as ARCore's Camera.getPose() reports them
 * (including the 90° roll you get when the phone is held in portrait and the sensor image is landscape),
 * and every exported 2D observation is cross-checked against an independent GL-style projection.
 */
object SyntheticScan {

    class Result(
        val dir: File,
        val recorder: ScanRecorder,
        val summary: DatasetWriter.Summary,
        val c2wGlInput: List<Mat4>,
        val maxGlPathDiffPx: Double,
        val maxQuatRoundTripErr: Double,
    )

    val INTR = Intrinsics(fx = 1450.0, fy = 1452.5, cx = 962.25, cy = 538.75, width = 1920, height = 1080)
    val CENTER = doubleArrayOf(0.10, -0.05, -0.60)

    private fun sub(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
    private fun cross(a: DoubleArray, b: DoubleArray) =
        doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    private fun norm(a: DoubleArray): DoubleArray {
        val n = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); return doubleArrayOf(a[0] / n, a[1] / n, a[2] / n)
    }

    /** OpenGL look-at camera-to-world (camera looks down -Z, +Y up), then rolled about the view axis. */
    fun lookAtC2wGl(eye: DoubleArray, target: DoubleArray, rollDeg: Double): Mat4 {
        val f = norm(sub(target, eye))
        val r = norm(cross(f, doubleArrayOf(0.0, 1.0, 0.0)))
        val u = cross(r, f)
        val m = Mat4.identity()
        for (i in 0 until 3) { m[i, 0] = r[i]; m[i, 1] = u[i]; m[i, 2] = -f[i]; m[i, 3] = eye[i] }
        val a = Math.toRadians(rollDeg)
        val rz = Mat4.identity().apply { this[0, 0] = cos(a); this[0, 1] = -sin(a); this[1, 0] = sin(a); this[1, 1] = cos(a) }
        return m * rz
    }

    /**
     * @param corrupt if true, mimics two real ARCore behaviours seen on a Pixel 9: points 0-4 are reported as NaN
     *                in frames 20-25, and points 5-9 are re-estimated 5 cm away from frame 40 on (outliers).
     */
    fun run(dir: File, nFrames: Int = 72, seed: Long = 7L, corrupt: Boolean = false): Result {
        val rnd = java.util.Random(seed)
        // Plant-like point set: a "stem + canopy" cylinder above a "pot rim" ring and some table points.
        val world = ArrayList<DoubleArray>()
        repeat(500) {
            val a = rnd.nextDouble() * 2 * PI; val rr = 0.12 * sqrt(rnd.nextDouble()); val h = 0.05 + 0.30 * rnd.nextDouble()
            world.add(doubleArrayOf(CENTER[0] + rr * cos(a), CENTER[1] + h, CENTER[2] + rr * sin(a)))
        }
        repeat(150) {
            val a = rnd.nextDouble() * 2 * PI
            world.add(doubleArrayOf(CENTER[0] + 0.08 * cos(a), CENTER[1] + 0.05, CENTER[2] + 0.08 * sin(a)))
        }
        repeat(200) {
            val a = rnd.nextDouble() * 2 * PI; val rr = 0.1 + 0.4 * rnd.nextDouble()
            world.add(doubleArrayOf(CENTER[0] + rr * cos(a), CENTER[1] - 0.10, CENTER[2] + rr * sin(a)))
        }
        val ids = IntArray(world.size) { 1000 + it * 3 }
        val xyzc = FloatArray(world.size * 4)
        world.forEachIndexed { i, p ->
            xyzc[4 * i] = p[0].toFloat(); xyzc[4 * i + 1] = p[1].toFloat(); xyzc[4 * i + 2] = p[2].toFloat(); xyzc[4 * i + 3] = 0.8f
        }

        val target = doubleArrayOf(CENTER[0], CENTER[1] + 0.15, CENTER[2])
        val recorder = ScanRecorder(RecorderConfig(minIntervalMs = 0))
        recorder.setCenter(target)
        recorder.start(0L)
        val inputs = ArrayList<Mat4>()
        var maxDiff = 0.0
        var maxQuatErr = 0.0
        val perRing = nFrames / 3
        for (k in 0 until nFrames) {
            // Three orbits (side, oblique, top-down), interleaved; az centred in each 15° coverage sector.
            val az = 2 * PI * ((k / 3) + 0.5) / perRing
            val el = Math.toRadians(listOf(10.0, 32.0, 60.0)[k % 3])
            val rad = 0.55
            val eye = doubleArrayOf(
                target[0] + rad * sin(az) * cos(el), target[1] + rad * sin(el), target[2] + rad * cos(az) * cos(el),
            )
            // Portrait phone: sensor "up" points sideways in world -> roll ±90° about the view axis.
            val c2w = lookAtC2wGl(eye, target, rollDeg = if (k % 2 == 0) -90.0 else -84.0)
            inputs.add(c2w)
            val qwxyz = Mat4.rotationToQuatWxyz(c2w)
            val poseRaw = doubleArrayOf(c2w[0, 3], c2w[1, 3], c2w[2, 3], qwxyz[1], qwxyz[2], qwxyz[3], qwxyz[0])
            val back = Mat4.fromPose(poseRaw[0], poseRaw[1], poseRaw[2], poseRaw[3], poseRaw[4], poseRaw[5], poseRaw[6])
            for (i in 0 until 16) maxQuatErr = max(maxQuatErr, abs(back.m[i] - c2w.m[i]))

            if (corrupt && k in 20..25) for (i in 0 until 5) xyzc[4 * i] = Float.NaN
            if (corrupt && k == 26) for (i in 0 until 5) xyzc[4 * i] = world[i][0].toFloat()
            if (corrupt && k == 40) for (i in 5 until 10) xyzc[4 * i] = (world[i][0] + 0.05).toFloat()
            val rec = recorder.addKeyframe(k * 200_000_000L, poseRaw, INTR, 100.0, ids, xyzc, world.size)
            rec.imageOk = true

            // Independent GL-path projection: camera looks down -Z, image v grows downward.
            val w2cGl = c2w.rigidInverse()
            for (o in rec.observations) {
                val j = (o.pointId - 1000) / 3 // same float32-rounded coordinates ARCore would report
                val pc = w2cGl.transformPoint(xyzc[4 * j].toDouble(), xyzc[4 * j + 1].toDouble(), xyzc[4 * j + 2].toDouble())
                val u = INTR.cx + INTR.fx * pc[0] / -pc[2]
                val v = INTR.cy - INTR.fy * pc[1] / -pc[2]
                maxDiff = max(maxDiff, max(abs(u - o.u), abs(v - o.v)))
            }
        }
        dir.mkdirs()
        val summary = DatasetWriter.write(
            dir, recorder,
            mapOf("scan_id" to dir.name, "device_model" to "synthetic", "app_version" to "test"),
        )
        return Result(dir, recorder, summary, inputs, maxDiff, maxQuatErr)
    }
}
