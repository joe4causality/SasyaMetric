package com.plantsplat.app.core

import kotlin.math.sqrt

/** One reference: two picked points (model / ARCore frame, metres) and the real distance between them in whole mm. */
class ScalePair(val a: DoubleArray, val b: DoubleArray, val realMm: Int) {
    val modelMm: Double
        get() = 1000 * sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]))

    /** Real / model length: multiply model lengths by this to get real lengths. */
    val scale: Double get() = realMm / modelMm

    fun toMap(): Map<String, Any> = linkedMapOf(
        "a" to a.toList(), "b" to b.toList(), "model_mm" to modelMm, "real_mm" to realMm, "scale" to scale,
    )
}

/** Turning reference distances into a scale factor and a rescaled model. */
object SplatScale {
    const val MIN_MM = 10
    const val MAX_MM = 2000
    /** ARCore's metric scale is usually within a few per cent; a correction outside this range suggests a mis-pick. */
    const val USUAL_LOW = 0.8
    const val USUAL_HIGH = 1.25

    /** Whole millimetres between [MIN_MM] and [MAX_MM], or null. */
    fun parseMm(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in MIN_MM..MAX_MM }

    /** Mean of the pairs' scale factors. */
    fun combined(pairs: List<ScalePair>): Double {
        require(pairs.isNotEmpty()) { "no reference pairs" }
        return pairs.sumOf { it.scale } / pairs.size
    }

    /** Spread of the pairs' factors as (max - min) / mean in per cent (0 for one pair). */
    fun spreadPercent(pairs: List<ScalePair>): Double =
        if (pairs.size < 2) 0.0 else (pairs.maxOf { it.scale } - pairs.minOf { it.scale }) / combined(pairs) * 100

    fun unusual(s: Double) = s < USUAL_LOW || s > USUAL_HIGH

    /** Row-major 4x4 similarity transform p' = s (p - pivot): ARCore frame -> scaled frame (metres, origin at pivot). */
    fun matrix(s: Double, pivot: DoubleArray): List<List<Double>> = listOf(
        listOf(s, 0.0, 0.0, -s * pivot[0]),
        listOf(0.0, s, 0.0, -s * pivot[1]),
        listOf(0.0, 0.0, s, -s * pivot[2]),
        listOf(0.0, 0.0, 0.0, 1.0),
    )
}
