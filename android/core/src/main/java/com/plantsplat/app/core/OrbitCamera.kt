package com.plantsplat.app.core

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Orbit camera around a target point, world +Y up (ARCore gravity). OpenGL conventions: the camera looks down its
 * -Z axis, x right, y up. Screen pixels: x right, y down, origin top-left. Pure maths (JVM-tested); the renderer
 * takes [viewMatrixGl] / [projectionMatrixGl], the picking and the marker overlay use [ray] / [project].
 */
class OrbitCamera {
    var target = doubleArrayOf(0.0, 0.0, 0.0)
    var yawDeg = 30.0      // azimuth about +Y; 0 = camera on the +Z side of the target
    var pitchDeg = 25.0    // elevation; positive = camera above the target looking down
    var distance = 0.6
    var fovYDeg = 50.0
    var width = 1
    var height = 1

    fun eye(): DoubleArray {
        val y = Math.toRadians(yawDeg); val p = Math.toRadians(pitchDeg)
        return doubleArrayOf(
            target[0] + distance * cos(p) * sin(y),
            target[1] + distance * sin(p),
            target[2] + distance * cos(p) * cos(y),
        )
    }

    /** Focal length in pixels (vertical field of view [fovYDeg] over [height] pixels). */
    fun focalPx(): Double = (height / 2.0) / tan(Math.toRadians(fovYDeg) / 2)

    /** World -> camera, row-major 4x4. */
    fun view(): DoubleArray {
        val e = eye()
        val f = norm(doubleArrayOf(target[0] - e[0], target[1] - e[1], target[2] - e[2]))
        val r = norm(cross(f, doubleArrayOf(0.0, 1.0, 0.0)))
        val u = cross(r, f)
        return doubleArrayOf(
            r[0], r[1], r[2], -dot(r, e),
            u[0], u[1], u[2], -dot(u, e),
            -f[0], -f[1], -f[2], dot(f, e),
            0.0, 0.0, 0.0, 1.0,
        )
    }

    /** View matrix for GL (column-major floats). */
    fun viewMatrixGl(): FloatArray = transposeToFloat(view())

    /** Perspective projection for GL (column-major floats), consistent with [focalPx]. */
    fun projectionMatrixGl(near: Double = 0.005, far: Double = 50.0): FloatArray {
        val f = 1.0 / tan(Math.toRadians(fovYDeg) / 2)
        val aspect = width.toDouble() / height
        val m = doubleArrayOf(
            f / aspect, 0.0, 0.0, 0.0,
            0.0, f, 0.0, 0.0,
            0.0, 0.0, (far + near) / (near - far), 2 * far * near / (near - far),
            0.0, 0.0, -1.0, 0.0,
        )
        return transposeToFloat(m)
    }

    /** Screen pixel (x right, y down) of world point [p], or null if it is behind the camera. */
    fun project(p: DoubleArray): DoubleArray? {
        val v = view()
        val cx = v[0] * p[0] + v[1] * p[1] + v[2] * p[2] + v[3]
        val cy = v[4] * p[0] + v[5] * p[1] + v[6] * p[2] + v[7]
        val cz = v[8] * p[0] + v[9] * p[1] + v[10] * p[2] + v[11]
        if (cz > -1e-6) return null
        val f = focalPx()
        return doubleArrayOf(width / 2.0 + f * cx / -cz, height / 2.0 - f * cy / -cz)
    }

    /** Ray through screen pixel (px, py): origin (the eye) and unit direction, world frame. */
    fun ray(px: Double, py: Double): Pair<DoubleArray, DoubleArray> {
        val v = view()
        val f = focalPx()
        val dc = doubleArrayOf((px - width / 2.0) / f, -(py - height / 2.0) / f, -1.0)
        // camera -> world rotation = transpose of the view rotation
        val d = norm(doubleArrayOf(
            v[0] * dc[0] + v[4] * dc[1] + v[8] * dc[2],
            v[1] * dc[0] + v[5] * dc[1] + v[9] * dc[2],
            v[2] * dc[0] + v[6] * dc[1] + v[10] * dc[2],
        ))
        return eye() to d
    }

    /** One-finger drag: orbit around the target. */
    fun orbit(dxPx: Double, dyPx: Double) {
        yawDeg -= dxPx * 0.3
        pitchDeg = (pitchDeg + dyPx * 0.3).coerceIn(-89.0, 89.0)
    }

    /** Pinch: factor > 1 moves closer. */
    fun zoom(factor: Double) {
        distance = (distance / max(0.05, factor)).coerceIn(0.02, 20.0)
    }

    /** Two-finger drag: move the target in the view plane so the scene follows the fingers. */
    fun pan(dxPx: Double, dyPx: Double) {
        val v = view()
        val k = distance / focalPx()
        for (i in 0..2) target[i] += (-dxPx * v[i] + dyPx * v[4 + i]) * k
    }

    /** Frames a sphere of [radius] around [center] from the default viewing direction. */
    fun frame(center: DoubleArray, radius: Double) {
        target = center.copyOf()
        yawDeg = 30.0
        pitchDeg = 25.0
        val half = Math.toRadians(fovYDeg) / 2
        val aspect = width.toDouble() / max(1, height)
        val fit = if (aspect < 1) kotlin.math.atan(tan(half) * aspect) else half
        distance = (radius / sin(min(half, fit)) * 1.1).coerceIn(0.05, 20.0)
    }

    companion object {
        fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        fun cross(a: DoubleArray, b: DoubleArray) =
            doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
        fun norm(a: DoubleArray): DoubleArray {
            val l = sqrt(dot(a, a)).coerceAtLeast(1e-12)
            return doubleArrayOf(a[0] / l, a[1] / l, a[2] / l)
        }
        private fun transposeToFloat(m: DoubleArray) = FloatArray(16) { i -> m[(i % 4) * 4 + i / 4].toFloat() }
    }
}

/** Back-to-front order of splats for a view, by a 16-bit counting sort on camera-space depth. Reuses its buffers. */
class DepthSorter(private val pos: FloatArray, val n: Int) {
    private val depth = FloatArray(n)
    private val keys = IntArray(n)
    private val counts = IntArray(65536)

    /** Fills [out] (size n) with splat indices, farthest first. [view] is row-major world -> camera. */
    fun sort(view: DoubleArray, out: IntArray) {
        if (n == 0) return
        val a = view[8]; val b = view[9]; val c = view[10]; val d = view[11]
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
        for (i in 0 until n) {
            val z = (a * pos[3 * i] + b * pos[3 * i + 1] + c * pos[3 * i + 2] + d).toFloat() // camera z: more negative = farther
            depth[i] = z
            if (z < lo) lo = z
            if (z > hi) hi = z
        }
        val scale = if (hi > lo) 65535.0 / (hi - lo) else 0.0
        counts.fill(0)
        for (i in 0 until n) {
            val k = ((depth[i] - lo) * scale).toInt().coerceIn(0, 65535)
            keys[i] = k
            counts[k]++
        }
        var sum = 0
        for (k in 0 until 65536) { val c0 = counts[k]; counts[k] = sum; sum += c0 }
        for (i in 0 until n) out[counts[keys[i]]++] = i
    }
}

/** Picks the visible surface along a ray through a splat model. */
object SplatPick {
    /**
     * Walks the splats the ray passes (within 3 sigma) in order of distance, accumulating opacity
     * alpha_i = opacity_i * exp(-0.5 m_i^2) (m_i = Mahalanobis distance of the ray at its closest approach), and
     * returns the point where the accumulated opacity first reaches [threshold] - the surface as rendered, so faint
     * floaters in front are passed through. Null if the ray hits nothing.
     */
    fun pick(m: SplatModel, o: DoubleArray, d: DoubleArray, threshold: Double = 0.5): DoubleArray? {
        val ts = ArrayList<Double>()
        val alphas = ArrayList<Double>()
        for (i in 0 until m.n) {
            val dx = o[0] - m.pos[3 * i]; val dy = o[1] - m.pos[3 * i + 1]; val dz = o[2] - m.pos[3 * i + 2]
            // quick reject: farther from the ray than 3 sigma of the largest axis (trace bounds the largest eigenvalue)
            val along = dx * d[0] + dy * d[1] + dz * d[2]
            val perp2 = dx * dx + dy * dy + dz * dz - along * along
            val tr = (m.cov[6 * i] + m.cov[6 * i + 3] + m.cov[6 * i + 5]).toDouble()
            if (perp2 > 9 * tr) continue
            val a = m.invCov[6 * i]; val b = m.invCov[6 * i + 1]; val c = m.invCov[6 * i + 2]
            val e = m.invCov[6 * i + 3]; val f = m.invCov[6 * i + 4]; val g = m.invCov[6 * i + 5]
            val sdx = a * d[0] + b * d[1] + c * d[2]
            val sdy = b * d[0] + e * d[1] + f * d[2]
            val sdz = c * d[0] + f * d[1] + g * d[2]
            val dd = d[0] * sdx + d[1] * sdy + d[2] * sdz
            if (dd <= 0) continue
            val dD = dx * sdx + dy * sdy + dz * sdz
            val dDD = dx * (a * dx + b * dy + c * dz) + dy * (b * dx + e * dy + f * dz) + dz * (c * dx + f * dy + g * dz)
            val t = -dD / dd
            val m2 = dDD - dD * dD / dd
            if (t <= 0 || m2 > 9) continue
            val alpha = m.rgba[4 * i + 3] * kotlin.math.exp(-0.5 * m2)
            if (alpha < 0.005) continue
            ts += t
            alphas += alpha
        }
        val order = ts.indices.sortedBy { ts[it] }
        var transmittance = 1.0
        for (k in order) {
            transmittance *= 1 - alphas[k].coerceAtMost(0.99)
            if (1 - transmittance >= threshold) {
                val t = ts[k]
                return doubleArrayOf(o[0] + t * d[0], o[1] + t * d[1], o[2] + t * d[2])
            }
        }
        return null
    }
}
