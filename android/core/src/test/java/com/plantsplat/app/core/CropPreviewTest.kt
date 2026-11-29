package com.plantsplat.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class CropPreviewTest {

    private val box = CropBox(doubleArrayOf(0.0, 0.1, 0.0), doubleArrayOf(0.2, 0.2, 0.2), 30.0)

    @Test
    fun cornersLieOnTheBox() {
        val c = CropPreview.boxCorners(box)
        for (k in 0 until 8) {
            val x = c[3 * k]; val y = c[3 * k + 1]; val z = c[3 * k + 2]
            assertEquals(0.1, kotlin.math.abs(box.localX(x, z)), 1e-12)
            assertEquals(0.1, kotlin.math.abs(y - 0.1), 1e-12)
            assertEquals(0.1, kotlin.math.abs(box.localZ(x, z)), 1e-12)
        }
    }

    @Test
    fun projectionMatchesTheVerifiedCameraConvention() {
        // Camera 0.6 m in front (+Z) looking at the box centre: the centre lands on the principal point,
        // world +X goes right, world +Y goes up (smaller v).
        val c2w = SyntheticScan.lookAtC2wGl(doubleArrayOf(0.0, 0.1, 0.6), doubleArrayOf(0.0, 0.1, 0.0), 0.0).m
        val cube = CropBox(doubleArrayOf(0.0, 0.1, 0.0), doubleArrayOf(0.2, 0.2, 0.2), 0.0)
        val uv = CropPreview.projectCorners(cube, c2w, 1000.0, 1000.0, 960.0, 540.0)!!
        val us = (0 until 8).map { uv[2 * it] }; val vs = (0 until 8).map { uv[2 * it + 1] }
        assertEquals(960.0, us.average(), 1e-9)
        assertEquals(540.0, vs.average(), 1e-9)
        // corner 4..7 have x' = +0.1 -> right of centre; corners with y = +0.1 (bit 1) -> above centre
        for (k in 0 until 8) {
            assertTrue(if (k and 4 != 0) uv[2 * k] > 960 else uv[2 * k] < 960)
            assertTrue(if (k and 2 != 0) uv[2 * k + 1] < 540 else uv[2 * k + 1] > 540)
        }
        // behind the camera -> null
        val behind = SyntheticScan.lookAtC2wGl(doubleArrayOf(0.0, 0.1, 0.6), doubleArrayOf(0.0, 0.1, 1.2), 0.0).m
        assertEquals(null, CropPreview.projectCorners(cube, behind, 1000.0, 1000.0, 960.0, 540.0))
    }

    @Test
    fun upright() {
        val eye = doubleArrayOf(0.0, 0.3, 0.6); val target = doubleArrayOf(0.0, 0.0, 0.0)
        assertEquals(0, CropPreview.upQuarterTurns(SyntheticScan.lookAtC2wGl(eye, target, 0.0).m))
        // Phone held in portrait: the camera image is rolled 90 deg; the picture needs one quarter turn.
        val k = CropPreview.upQuarterTurns(SyntheticScan.lookAtC2wGl(eye, target, 90.0).m)
        val k2 = CropPreview.upQuarterTurns(SyntheticScan.lookAtC2wGl(eye, target, -90.0).m)
        assertTrue("one quarter turn one way, three the other: $k $k2", setOf(k, k2) == setOf(1, 3))
        assertEquals(2, CropPreview.upQuarterTurns(SyntheticScan.lookAtC2wGl(eye, target, 180.0).m))
        // rotating a point: top-left corner of a 4x2 image -> top-right of the 2x4 image after one turn
        val p = CropPreview.rotatePoint(0.0, 0.0, 4.0, 2.0, 1)
        assertEquals(2.0, p[0], 1e-12); assertEquals(0.0, p[1], 1e-12)
        val q = CropPreview.rotatePoint(1.0, 0.5, 4.0, 2.0, 4)
        assertEquals(1.0, q[0], 1e-12); assertEquals(0.5, q[1], 1e-12)
    }

    @Test
    fun picksDistinctViewsAroundTheObject() {
        val cams = (0 until 36).map { i ->
            val a = Math.toRadians(i * 10.0); val el = if (i == 20) 1.0 else 0.3
            doubleArrayOf(0.6 * kotlin.math.cos(a), el, 0.6 * kotlin.math.sin(a))
        }
        val picked = CropPreview.pickFrames(cams, doubleArrayOf(0.0, 0.0, 0.0))
        assertEquals(4, picked.size)
        assertTrue(20 in picked)
        assertEquals(picked.size, picked.toSet().size)
    }

    @Test
    fun renderDimsWhatIsOutside() {
        // one red point inside the box, one green point outside
        val cloud = SplatCloud(floatArrayOf(0f, 0.1f, 0f, 0.3f, 0.1f, 0f), intArrayOf(0xFF0000, 0x00FF00))
        val cube = CropBox(doubleArrayOf(0.0, 0.1, 0.0), doubleArrayOf(0.2, 0.2, 0.2), 0.0)
        val px = 100
        val img = CropPreview.render(cloud, cube, CropPreview.View.TOP, px, 1.0)
        assertEquals(0xFFFF0000.toInt(), img[50 * px + 50])                // inside: full colour at the centre
        val outside = img[50 * px + 80]                                      // x = +0.3 m -> 30 px right
        assertTrue("outside point dimmed", outside != 0xFF00FF00.toInt() && (outside shr 8 and 255) > 40)
        assertEquals(CropPreview.BOX_COLOR, img[40 * px + 50])                // box edge at z' = -0.1 m

        // Centred on a fixed point, a box moved 0.2 m along +x' is drawn 20 px further right.
        val fixed = doubleArrayOf(0.0, 0.1, 0.0)
        val moved = CropPreview.render(cloud, cube.moved(0.2, 0.0, 0.0), CropPreview.View.TOP, px, 1.0, viewCenter = fixed)
        assertEquals(CropPreview.BOX_COLOR, moved[50 * px + 60])              // left edge at x' = +0.1 m
        assertEquals(CropPreview.BOX_COLOR, moved[50 * px + 80])              // right edge at x' = +0.3 m
        assertTrue("red point is now outside the box: dimmed", moved[50 * px + 50] != 0xFFFF0000.toInt())
        val uv = CropPreview.projectPoint(
            doubleArrayOf(0.0, 0.1, 0.0),
            SyntheticScan.lookAtC2wGl(doubleArrayOf(0.0, 0.1, 0.6), doubleArrayOf(0.0, 0.1, 0.0), 0.0).m,
            1000.0, 1000.0, 960.0, 540.0,
        )!!
        assertEquals(960.0, uv[0], 1e-9); assertEquals(540.0, uv[1], 1e-9)
    }

    @Test
    fun isometricViewAndAxisFrame() {
        val (x, y, z) = CropPreview.axisDirections(CropPreview.View.ISO)
        assertTrue("+x' right and down: ${x.toList()}", x[0] > 0 && x[1] > 0)
        assertTrue("+y straight up: ${y.toList()}", kotlin.math.abs(y[0]) < 1e-12 && y[1] < 0)
        assertTrue("+z' left and down: ${z.toList()}", z[0] < 0 && z[1] > 0)
        assertTrue("all three point towards the viewer", x[2] > 0 && y[2] > 0 && z[2] > 0)
        // projection is a rotation: unit vectors keep unit length in (u, v, depth)
        for (a in listOf(x, y, z)) assertEquals(1.0, a[0] * a[0] + a[1] * a[1] + a[2] * a[2], 1e-12)
        // top and side views: the axis that points at the viewer has no picture direction
        fun vec(e: List<Double>, a: DoubleArray) = e.indices.forEach { assertEquals(e[it], a[it], 1e-12) }
        val top = CropPreview.axisDirections(CropPreview.View.TOP)
        vec(listOf(1.0, 0.0, 0.0), top[0]); vec(listOf(0.0, 0.0, 1.0), top[1]); vec(listOf(0.0, 1.0, 0.0), top[2])
        val side = CropPreview.axisDirections(CropPreview.View.SIDE)
        vec(listOf(1.0, 0.0, 0.0), side[0]); vec(listOf(0.0, -1.0, 0.0), side[1]); vec(listOf(0.0, 0.0, 1.0), side[2])

        // a point 0.2 m along +x' from the box centre lands right of and below the centre of the picture
        val cloud = SplatCloud(floatArrayOf(0.2f, 0f, 0f), intArrayOf(0x00FF00))
        val cube = CropBox(doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(0.6, 0.6, 0.6), 0.0)
        val px = 200
        val img = CropPreview.render(cloud, cube, CropPreview.View.ISO, px, 1.0)
        val scale = px / CropPreview.pictureExtent(CropPreview.View.ISO, 1.0)
        val iu = (0.2 * x[0] * scale + px / 2.0).roundToInt(); val iv = (0.2 * x[1] * scale + px / 2.0).roundToInt()
        assertTrue("expected green at $iu,$iv", img[iv * px + iu] == 0xFF00FF00.toInt())
        assertTrue(iu > px / 2 && iv > px / 2)
        // the whole box fits in the isometric picture: all corners inside
        assertTrue(img.count { it == CropPreview.BOX_COLOR } > 200)
    }
}
