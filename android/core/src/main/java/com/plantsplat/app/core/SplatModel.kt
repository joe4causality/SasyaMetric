package com.plantsplat.app.core

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * A 3D Gaussian splat model in memory, ready for rendering and picking. Brush / INRIA conventions (checked in
 * Brush's brush-serde export/import): scale_* are log scales, opacity is a logit, rot_0..rot_3 = quaternion
 * (w, x, y, z), f_dc_* = SH DC coefficients (colour = 0.5 + C0 * f_dc).
 *
 * @property pos     centres, x0 y0 z0 x1 ... (metres, ARCore world frame unless the file was rescaled)
 * @property cov     3D covariances, 6 per splat: xx xy xz yy yz zz
 * @property invCov  inverse covariances, same layout (for picking)
 * @property rgba    colour (0..1) and opacity (0..1), 4 per splat
 */
class SplatModel(
    val n: Int,
    val pos: FloatArray,
    val cov: FloatArray,
    val invCov: DoubleArray,
    val rgba: FloatArray,
) {
    companion object {
        private const val SH_C0 = 0.28209479177387814

        fun from(ply: SplatPly): SplatModel {
            val n = ply.count
            val pos = ply.positions()
            val op = ply.floats("opacity")
            val s = arrayOf(ply.floats("scale_0"), ply.floats("scale_1"), ply.floats("scale_2"))
            val q = arrayOf(ply.floats("rot_0"), ply.floats("rot_1"), ply.floats("rot_2"), ply.floats("rot_3"))
            val dc = if ("f_dc_0" in ply.properties) arrayOf(ply.floats("f_dc_0"), ply.floats("f_dc_1"), ply.floats("f_dc_2")) else null
            val cov = FloatArray(6 * n)
            val inv = DoubleArray(6 * n)
            val rgba = FloatArray(4 * n)
            val r = DoubleArray(9)
            for (i in 0 until n) {
                rotation(q[0][i].toDouble(), q[1][i].toDouble(), q[2][i].toDouble(), q[3][i].toDouble(), r)
                val sx = exp(s[0][i].toDouble()); val sy = exp(s[1][i].toDouble()); val sz = exp(s[2][i].toDouble())
                covariance(r, sx * sx, sy * sy, sz * sz, i, cov, null)
                covariance(r, 1 / (sx * sx), 1 / (sy * sy), 1 / (sz * sz), i, null, inv)
                for (c in 0..2) rgba[4 * i + c] = if (dc == null) 0.8f else (0.5 + SH_C0 * dc[c][i]).coerceIn(0.0, 1.0).toFloat()
                rgba[4 * i + 3] = (1.0 / (1.0 + exp(-op[i].toDouble()))).toFloat()
            }
            return SplatModel(n, pos, cov, inv, rgba)
        }

        /**
         * Covariances with each splat flattened to a disk (smallest axis set to 0): splats on a surface are treated
         * as pieces of that surface, so the geometry does not get thicker than the splats' own extent along it.
         */
        fun flatCovariances(ply: SplatPly): FloatArray {
            val n = ply.count
            val s = arrayOf(ply.floats("scale_0"), ply.floats("scale_1"), ply.floats("scale_2"))
            val q = arrayOf(ply.floats("rot_0"), ply.floats("rot_1"), ply.floats("rot_2"), ply.floats("rot_3"))
            val cov = FloatArray(6 * n)
            val r = DoubleArray(9)
            for (i in 0 until n) {
                rotation(q[0][i].toDouble(), q[1][i].toDouble(), q[2][i].toDouble(), q[3][i].toDouble(), r)
                val v = DoubleArray(3) { exp(2.0 * s[it][i]) }
                val k = if (v[0] <= v[1] && v[0] <= v[2]) 0 else if (v[1] <= v[2]) 1 else 2
                v[k] = 0.0
                covariance(r, v[0], v[1], v[2], i, cov, null)
            }
            return cov
        }

        /** Row-major rotation matrix of quaternion (w, x, y, z); normalised here. */
        fun rotation(w0: Double, x0: Double, y0: Double, z0: Double, out: DoubleArray) {
            val l = sqrt(w0 * w0 + x0 * x0 + y0 * y0 + z0 * z0).coerceAtLeast(1e-12)
            val w = w0 / l; val x = x0 / l; val y = y0 / l; val z = z0 / l
            out[0] = 1 - 2 * (y * y + z * z); out[1] = 2 * (x * y - w * z); out[2] = 2 * (x * z + w * y)
            out[3] = 2 * (x * y + w * z); out[4] = 1 - 2 * (x * x + z * z); out[5] = 2 * (y * z - w * x)
            out[6] = 2 * (x * z - w * y); out[7] = 2 * (y * z + w * x); out[8] = 1 - 2 * (x * x + y * y)
        }

        /** R diag(a, b, c) R^T into slot [i] of [f] (floats) or [d] (doubles), 6 values: xx xy xz yy yz zz. */
        private fun covariance(r: DoubleArray, a: Double, b: Double, c: Double, i: Int, f: FloatArray?, d: DoubleArray?) {
            fun e(row: Int, col: Int) = r[3 * row] * a * r[3 * col] + r[3 * row + 1] * b * r[3 * col + 1] + r[3 * row + 2] * c * r[3 * col + 2]
            val v = doubleArrayOf(e(0, 0), e(0, 1), e(0, 2), e(1, 1), e(1, 2), e(2, 2))
            for (k in 0..5) {
                if (f != null) f[6 * i + k] = v[k].toFloat()
                if (d != null) d[6 * i + k] = v[k]
            }
        }
    }
}
