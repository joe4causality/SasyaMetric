package com.plantsplat.app.core

import java.io.File
import kotlin.math.exp

/**
 * Robust extent of a splat model, in the model's own frame (for SasyaMetric models: metres, +Y up).
 *
 * Only splats with opacity >= [minOpacity] are counted (most faint splats are haze around the object), and each axis
 * uses the [lowPercent] / [highPercent] percentiles, so a few stray splats can't stretch the box. If fewer than
 * [MIN_USED] splats pass the opacity test, all splats are used instead.
 *
 * The Quest app uses [baseX], [min] (y) and [baseZ] to stand a model on its stand: the base point is the centre of the
 * footprint at the lowest surface (the soil or table under the pot).
 */
class SplatBounds(
    /** splats in the file */
    val count: Int,
    /** splats that were counted (opaque enough) */
    val used: Int,
    val min: DoubleArray,
    val max: DoubleArray,
    val median: DoubleArray,
) {
    val size: DoubleArray get() = DoubleArray(3) { max[it] - min[it] }
    val baseX: Double get() = (min[0] + max[0]) / 2
    val baseZ: Double get() = (min[2] + max[2]) / 2
    val height: Double get() = max[1] - min[1]

    override fun toString(): String = String.format(
        java.util.Locale.US,
        "%d splats (%d used): x %.3f..%.3f  y %.3f..%.3f  z %.3f..%.3f",
        count, used, min[0], max[0], min[1], max[1], min[2], max[2],
    )

    companion object {
        const val MIN_USED = 20

        fun read(file: File, minOpacity: Double = 0.5, lowPercent: Double = 1.0, highPercent: Double = 99.0): SplatBounds =
            of(SplatPly.open(file), minOpacity, lowPercent, highPercent)

        fun of(ply: SplatPly, minOpacity: Double = 0.5, lowPercent: Double = 1.0, highPercent: Double = 99.0): SplatBounds =
            of(ply.positions(), ply.floats("opacity"), minOpacity, lowPercent, highPercent)

        /** [xyz] = x0 y0 z0 x1 ...; [opacityLogit] = the PLY `opacity` property (a logit: opacity = sigmoid). */
        fun of(
            xyz: FloatArray,
            opacityLogit: FloatArray,
            minOpacity: Double = 0.5,
            lowPercent: Double = 1.0,
            highPercent: Double = 99.0,
        ): SplatBounds {
            val n = opacityLogit.size
            require(xyz.size == 3 * n) { "xyz has ${xyz.size} values for $n splats" }
            require(n > 0) { "model has no splats" }
            var idx = IntArray(n)
            var m = 0
            for (i in 0 until n) if (1.0 / (1.0 + exp(-opacityLogit[i].toDouble())) >= minOpacity) idx[m++] = i
            if (m < MIN_USED) { idx = IntArray(n) { it }; m = n }
            val lo = DoubleArray(3); val hi = DoubleArray(3); val med = DoubleArray(3)
            val v = DoubleArray(m)
            for (a in 0..2) {
                for (k in 0 until m) v[k] = xyz[3 * idx[k] + a].toDouble()
                v.sort()
                lo[a] = percentile(v, lowPercent)
                hi[a] = percentile(v, highPercent)
                med[a] = percentile(v, 50.0)
            }
            return SplatBounds(n, m, lo, hi, med)
        }

        /** Linear-interpolated percentile of an ascending array. */
        fun percentile(sorted: DoubleArray, p: Double): Double {
            if (sorted.size == 1) return sorted[0]
            val pos = (p.coerceIn(0.0, 100.0) / 100.0) * (sorted.size - 1)
            val i = pos.toInt().coerceAtMost(sorted.size - 2)
            val f = pos - i
            return sorted[i] * (1 - f) + sorted[i + 1] * f
        }
    }
}
