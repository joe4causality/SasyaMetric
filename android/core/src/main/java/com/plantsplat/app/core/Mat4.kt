package com.plantsplat.app.core

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Small row-major 4x4 matrix used for rigid camera transforms.
 *
 * Pure Kotlin (no Android imports) so it can be unit-tested on the JVM.
 *
 * Conventions used throughout the app:
 *  - World frame  = ARCore world frame: metres, right-handed, +Y up (gravity aligned).
 *  - "GL camera"  = ARCore / OpenGL / Nerfstudio camera: +X right, +Y up, looking down -Z.
 *  - "CV camera"  = OpenCV / COLMAP camera: +X right, +Y down, looking down +Z.
 *  - c2w          = camera-to-world transform (columns are the camera axes in world).
 *  - w2c          = world-to-camera transform (what COLMAP stores in images.txt).
 */
class Mat4(val m: DoubleArray = DoubleArray(16)) {

    init {
        require(m.size == 16) { "Mat4 needs 16 values" }
    }

    operator fun get(r: Int, c: Int): Double = m[r * 4 + c]

    operator fun set(r: Int, c: Int, v: Double) {
        m[r * 4 + c] = v
    }

    operator fun times(o: Mat4): Mat4 {
        val out = DoubleArray(16)
        for (r in 0 until 4) for (c in 0 until 4) {
            var s = 0.0
            for (k in 0 until 4) s += m[r * 4 + k] * o.m[k * 4 + c]
            out[r * 4 + c] = s
        }
        return Mat4(out)
    }

    /** Applies the transform to a 3D point (w = 1). */
    fun transformPoint(x: Double, y: Double, z: Double): DoubleArray = doubleArrayOf(
        m[0] * x + m[1] * y + m[2] * z + m[3],
        m[4] * x + m[5] * y + m[6] * z + m[7],
        m[8] * x + m[9] * y + m[10] * z + m[11],
    )

    /** Inverse of a rigid transform [R|t]: [R^T | -R^T t]. */
    fun rigidInverse(): Mat4 {
        val out = Mat4.identity()
        for (r in 0 until 3) for (c in 0 until 3) out[r, c] = this[c, r]
        val tx = this[0, 3]
        val ty = this[1, 3]
        val tz = this[2, 3]
        for (r in 0 until 3) out[r, 3] = -(out[r, 0] * tx + out[r, 1] * ty + out[r, 2] * tz)
        return out
    }

    fun translation(): DoubleArray = doubleArrayOf(this[0, 3], this[1, 3], this[2, 3])

    fun rows(): List<List<Double>> = (0 until 4).map { r -> (0 until 4).map { c -> this[r, c] } }

    fun copy(): Mat4 = Mat4(m.copyOf())

    companion object {
        fun identity(): Mat4 = Mat4().apply { this[0, 0] = 1.0; this[1, 1] = 1.0; this[2, 2] = 1.0; this[3, 3] = 1.0 }

        /** Flips camera Y and Z axes. c2w_cv = c2w_gl * GL_TO_CV (and vice versa — it is its own inverse). */
        val GL_TO_CV: Mat4 = Mat4().apply { this[0, 0] = 1.0; this[1, 1] = -1.0; this[2, 2] = -1.0; this[3, 3] = 1.0 }

        /** Builds a rigid transform from a translation and a unit quaternion (Hamilton, x,y,z,w — ARCore order). */
        fun fromPose(tx: Double, ty: Double, tz: Double, qx: Double, qy: Double, qz: Double, qw: Double): Mat4 {
            val n = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
            val x = qx / n
            val y = qy / n
            val z = qz / n
            val w = qw / n
            val out = Mat4.identity()
            out[0, 0] = 1 - 2 * (y * y + z * z); out[0, 1] = 2 * (x * y - z * w); out[0, 2] = 2 * (x * z + y * w)
            out[1, 0] = 2 * (x * y + z * w); out[1, 1] = 1 - 2 * (x * x + z * z); out[1, 2] = 2 * (y * z - x * w)
            out[2, 0] = 2 * (x * z - y * w); out[2, 1] = 2 * (y * z + x * w); out[2, 2] = 1 - 2 * (x * x + y * y)
            out[0, 3] = tx; out[1, 3] = ty; out[2, 3] = tz
            return out
        }

        /**
         * Rotation part -> unit quaternion in COLMAP order (qw, qx, qy, qz), with qw >= 0.
         * Shepperd's method (numerically stable for all rotations).
         */
        fun rotationToQuatWxyz(a: Mat4): DoubleArray {
            val m00 = a[0, 0]; val m01 = a[0, 1]; val m02 = a[0, 2]
            val m10 = a[1, 0]; val m11 = a[1, 1]; val m12 = a[1, 2]
            val m20 = a[2, 0]; val m21 = a[2, 1]; val m22 = a[2, 2]
            val tr = m00 + m11 + m22
            var w: Double; var x: Double; var y: Double; var z: Double
            if (tr > 0) {
                val s = sqrt(tr + 1.0) * 2
                w = 0.25 * s; x = (m21 - m12) / s; y = (m02 - m20) / s; z = (m10 - m01) / s
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt(1.0 + m00 - m11 - m22) * 2
                w = (m21 - m12) / s; x = 0.25 * s; y = (m01 + m10) / s; z = (m02 + m20) / s
            } else if (m11 > m22) {
                val s = sqrt(1.0 + m11 - m00 - m22) * 2
                w = (m02 - m20) / s; x = (m01 + m10) / s; y = 0.25 * s; z = (m12 + m21) / s
            } else {
                val s = sqrt(1.0 + m22 - m00 - m11) * 2
                w = (m10 - m01) / s; x = (m02 + m20) / s; y = (m12 + m21) / s; z = 0.25 * s
            }
            val n = sqrt(w * w + x * x + y * y + z * z)
            w /= n; x /= n; y /= n; z /= n
            if (w < 0) { w = -w; x = -x; y = -y; z = -z }
            return doubleArrayOf(w, x, y, z)
        }

        /** Angle (degrees) of the relative rotation between the rotation parts of a and b. */
        fun rotationAngleDeg(a: Mat4, b: Mat4): Double {
            // trace(Ra^T Rb)
            var tr = 0.0
            for (i in 0 until 3) for (k in 0 until 3) tr += a[k, i] * b[k, i]
            val c = ((tr - 1.0) / 2.0).coerceIn(-1.0, 1.0)
            return Math.toDegrees(acos(c))
        }

        fun distance(a: DoubleArray, b: DoubleArray): Double {
            val dx = a[0] - b[0]; val dy = a[1] - b[1]; val dz = a[2] - b[2]
            return sqrt(dx * dx + dy * dy + dz * dz)
        }

        fun approxEquals(a: Mat4, b: Mat4, tol: Double = 1e-9): Boolean =
            a.m.indices.all { abs(a.m[it] - b.m[it]) <= tol }
    }
}
