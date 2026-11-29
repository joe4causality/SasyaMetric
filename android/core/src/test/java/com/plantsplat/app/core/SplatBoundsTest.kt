package com.plantsplat.app.core

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class SplatBoundsTest {

    @Test
    fun percentileInterpolates() {
        val v = doubleArrayOf(0.0, 1.0, 2.0, 3.0, 4.0)
        assertEquals(0.0, SplatBounds.percentile(v, 0.0), 1e-12)
        assertEquals(2.0, SplatBounds.percentile(v, 50.0), 1e-12)
        assertEquals(4.0, SplatBounds.percentile(v, 100.0), 1e-12)
        assertEquals(0.4, SplatBounds.percentile(v, 10.0), 1e-12)
        assertEquals(7.0, SplatBounds.percentile(doubleArrayOf(7.0), 33.0), 1e-12)
    }

    /** A 20 x 10 x 30 cm opaque box with its floor at y = -0.1, faint haze far around it and two opaque outliers. */
    @Test
    fun ignoresHazeAndOutliers() {
        val rnd = Random(7)
        val xyz = ArrayList<Float>(); val op = ArrayList<Float>()
        fun add(x: Double, y: Double, z: Double, logit: Float) { xyz += x.toFloat(); xyz += y.toFloat(); xyz += z.toFloat(); op += logit }
        repeat(5000) { add(rnd.nextDouble(-0.1, 0.1), rnd.nextDouble(-0.1, 0.0), rnd.nextDouble(-0.15, 0.15), 3f) }
        repeat(3000) { add(rnd.nextDouble(-2.0, 2.0), rnd.nextDouble(-2.0, 2.0), rnd.nextDouble(-2.0, 2.0), -3f) }
        add(5.0, 5.0, 5.0, 3f); add(-5.0, -5.0, -5.0, 3f)
        val b = SplatBounds.of(xyz.toFloatArray(), op.toFloatArray(), lowPercent = 0.5, highPercent = 99.5)
        assertEquals(8002, b.count)
        assertEquals(5002, b.used)
        assertEquals(-0.1, b.min[1], 0.005)
        assertEquals(0.0, b.max[1], 0.005)
        assertEquals(0.20, b.size[0], 0.01)
        assertEquals(0.30, b.size[2], 0.01)
        assertEquals(0.0, b.baseX, 0.01)
        assertEquals(0.0, b.baseZ, 0.01)
        assertEquals(0.1, b.height, 0.01)
    }

    @Test
    fun fallsBackToAllSplatsWhenFewAreOpaque() {
        val xyz = FloatArray(30) { (it / 3).toFloat() }
        val op = FloatArray(10) { -5f }
        val b = SplatBounds.of(xyz, op, lowPercent = 0.0, highPercent = 100.0)
        assertEquals(10, b.used)
        assertEquals(0.0, b.min[0], 1e-9)
        assertEquals(9.0, b.max[1], 1e-9)
    }
}
