package com.sasyaarmetric.quest

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class StandMathTest {

    private fun world(p: StandMath.Placement, scale: Double, v: DoubleArray, loaderFlip: Boolean): DoubleArray {
        // what the headset shows: loader conversion first (if any), then the entity's scale, rotation and position
        val loaded = if (loaderFlip) doubleArrayOf(v[0], -v[1], -v[2]) else v
        val r = p.rotation.rotate(doubleArrayOf(loaded[0] * scale, loaded[1] * scale, loaded[2] * scale))
        return doubleArrayOf(p.position[0] + r[0], p.position[1] + r[1], p.position[2] + r[2])
    }

    @Test
    fun yawTurnsMinusZToTheLeft() {
        val v = StandMath.yaw(90.0).rotate(doubleArrayOf(0.0, 0.0, -1.0))
        assertArrayEquals(doubleArrayOf(-1.0, 0.0, 0.0), v, 1e-12)
        assertEquals(90.0, StandMath.yawLookingAlong(-1.0, 0.0), 1e-12)
        assertEquals(0.0, StandMath.yawLookingAlong(0.0, -1.0), 1e-12)
    }

    @Test
    fun yawOfRecoversYawAndIgnoresTilt() {
        val rnd = Random(3)
        repeat(200) {
            val y = rnd.nextDouble(-179.0, 179.0)
            assertEquals(y, StandMath.yawOf(StandMath.yaw(y)), 1e-9)
            val tilted = StandMath.yaw(y) * StandMath.aboutX(rnd.nextDouble(-30.0, 30.0))
            assertEquals(y, StandMath.yawOf(tilted), 1e-9)
        }
        assertEquals(-170.0, StandMath.wrapDeg(190.0), 1e-12)
        assertEquals(180.0, StandMath.wrapDeg(-180.0), 1e-12)
    }

    @Test
    fun quaternionProductComposes() {
        val a = StandMath.yaw(30.0); val b = StandMath.aboutX(40.0)
        val v = doubleArrayOf(0.3, -0.2, 0.9)
        assertArrayEquals(a.rotate(b.rotate(v)), (a * b).rotate(v), 1e-12)
    }

    /** The base point lands on the stand top for any yaw and scale, with or without a y-down loader (flip set to match). */
    @Test
    fun basePointSitsOnTheStand() {
        val rnd = Random(11)
        val base = doubleArrayOf(-0.0157, -0.133, -0.0034)
        for (loaderFlip in listOf(false, true)) repeat(100) {
            val top = doubleArrayOf(rnd.nextDouble(-2.0, 2.0), rnd.nextDouble(0.0, 1.5), rnd.nextDouble(-2.0, 2.0))
            val s = rnd.nextDouble(0.2, 12.0)
            val p = StandMath.splatPose(top, rnd.nextDouble(-180.0, 180.0), rnd.nextDouble(-180.0, 180.0), s, base, flip = loaderFlip)
            assertArrayEquals(top, world(p, s, base, loaderFlip), 1e-9)
            // the model stays upright: a point 10 cm above the base is 10 cm * s above the stand
            val up = world(p, s, doubleArrayOf(base[0], base[1] + 0.1, base[2]), loaderFlip)
            assertArrayEquals(doubleArrayOf(top[0], top[1] + 0.1 * s, top[2]), up, 1e-9)
        }
    }

    @Test
    fun wrongFlipShowsTheModelUpsideDown() {
        val base = doubleArrayOf(0.0, -0.1, 0.0)
        val p = StandMath.splatPose(doubleArrayOf(0.0, 1.0, 0.0), 0.0, 0.0, 1.0, base, flip = false)
        // y-down loader, flip not set: the soil ends up 20 cm above the stand and the plant hangs down from it
        val soil = world(p, 1.0, base, loaderFlip = true)
        val above = world(p, 1.0, doubleArrayOf(0.0, 0.0, 0.0), loaderFlip = true) // 10 cm above the soil
        assertEquals(1.2, soil[1], 1e-12)
        assertEquals(1.1, above[1], 1e-12)
    }

    @Test
    fun standAndPanelInFront() {
        val head = doubleArrayOf(0.5, 1.6, 2.0)
        val (pos, yaw) = StandMath.standInFront(head, doubleArrayOf(0.0, -0.3, -2.0))
        assertArrayEquals(doubleArrayOf(0.5, 1.2, 2.0 - 0.65), pos, 1e-12)
        assertEquals(0.0, yaw, 1e-12)
        // the model's +Z side (towards the phone at capture start) faces the user
        val plusZ = StandMath.yaw(yaw).rotate(doubleArrayOf(0.0, 0.0, 1.0))
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 1.0), plusZ, 1e-12)
        val panel = StandMath.panelInFront(head, doubleArrayOf(0.0, 0.0, -1.0))
        assertArrayEquals(doubleArrayOf(0.5 - 0.42, 1.6 - 0.12, 2.0 - 0.55), panel, 1e-12)
        // seated low: stand stays above the floor
        assertEquals(0.05, StandMath.standInFront(doubleArrayOf(0.0, 0.3, 0.0), doubleArrayOf(1.0, 0.0, 0.0)).first[1], 1e-12)
    }
}
