package com.plantsplat.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class SplatSegmentsTest {

    private fun box(cx: Double, cy: Double, cz: Double, size: Double) =
        CropBox(doubleArrayOf(cx, cy, cz), doubleArrayOf(size, size, size), 0.0)

    /** Points on a line x = 0.005, 0.015 ... 0.995 (y = z = 0): never exactly on a box face. */
    private val line = FloatArray(300).also { for (i in 0 until 100) it[3 * i] = (i * 0.01 + 0.005).toFloat() }

    @Test
    fun newestBoxWins() {
        val big = box(0.25, 0.0, 0.0, 0.5)    // x 0.00 .. 0.50
        val small = box(0.2, 0.0, 0.0, 0.1)   // x 0.15 .. 0.25, made later: carved out of "big"
        val labels = SplatSegments.assign(line, listOf(big, small))
        assertEquals(0, labels[10]); assertEquals(1, labels[20]); assertEquals(0, labels[40]); assertEquals(-1, labels[60])
        val c = SplatSegments.counts(labels, 2)
        assertEquals(10, c[1])                // x = 0.155 .. 0.245
        assertEquals(50 - 10, c[0])           // x = 0.005 .. 0.495 minus the carved part
        // the other order: the big box made last takes everything
        val again = SplatSegments.counts(SplatSegments.assign(line, listOf(small, big)), 2)
        assertEquals(0, again[0]); assertEquals(50, again[1])
    }

    @Test
    fun namesNumbersAndColours() {
        assertEquals("Plant", SplatSegments.cleanCategory("  Plant  "))
        assertEquals("Leaf 2a", SplatSegments.cleanCategory("Leaf   2a!?"))
        assertEquals(null, SplatSegments.cleanCategory("  !!  "))
        assertEquals(SplatSegments.MAX_CATEGORY_LENGTH, SplatSegments.cleanCategory("x".repeat(50))!!.length)
        val b = box(0.0, 0.0, 0.0, 0.1)
        val segs = listOf(Segment(1, "Plant", 1, 0, b), Segment(2, "Pot", 1, 0, b), Segment(3, "Plant", 2, 0, b))
        assertEquals(3, SplatSegments.nextNumber(segs, "Plant"))
        assertEquals(3, SplatSegments.nextNumber(segs, "plant"))
        assertEquals(1, SplatSegments.nextNumber(segs, "Weed"))
        assertEquals(4, SplatSegments.nextId(segs))
        assertEquals("Plant 2", segs[2].name)
        assertEquals("seg_03_Plant_2.ply", SplatSegments.fileName(2, segs[2]))
        assertEquals("seg_01_My_leaf-1_3.ply", SplatSegments.fileName(0, Segment(9, "My leaf-1", 3, 0, b)))
        assertEquals(SplatSegments.PALETTE[0], SplatSegments.colorFor(1))
        assertEquals(SplatSegments.PALETTE[0], SplatSegments.colorFor(1 + SplatSegments.PALETTE.size))
        assertEquals("#29B6F6", Segment(1, "Plant", 1, SplatSegments.colorFor(1), b).toMap()["color"])
    }

    @Test
    fun oneFilePerSegmentWithExactlyItsSplats() {
        val dir = Files.createTempDirectory("plantsplat_seg").toFile()
        val src = File(dir, "m.ply")
        DataOutputStream(FileOutputStream(src)).use { out ->
            out.write("ply\nformat binary_little_endian 1.0\nelement vertex 100\nproperty float x\nproperty float y\nproperty float z\nproperty float opacity\nend_header\n".toByteArray())
            val bb = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until 100) { bb.clear(); bb.putFloat(line[3 * i]); bb.putFloat(0f); bb.putFloat(0f); bb.putFloat(i.toFloat()); out.write(bb.array()) }
        }
        val segs = listOf(
            Segment(1, "Plant", 1, SplatSegments.colorFor(1), box(0.25, 0.0, 0.0, 0.5)),
            Segment(2, "Pot", 1, SplatSegments.colorFor(2), box(0.2, 0.0, 0.0, 0.1)),
            Segment(3, "Weed", 1, SplatSegments.colorFor(3), box(5.0, 0.0, 0.0, 0.1)), // empty
        )
        val labels = SplatSegments.assignSegments(SplatPly.open(src).positions(), segs)
        val files = SplatSegments.writeFiles(src, labels, segs, dir)
        assertEquals(listOf("seg_01_Plant_1.ply", "seg_02_Pot_1.ply", "seg_03_Weed_1.ply"), files.map { it.name })
        val plant = SplatPly.open(files[0]); val pot = SplatPly.open(files[1]); val weed = SplatPly.open(files[2])
        assertEquals(40, plant.count); assertEquals(10, pot.count); assertEquals(0, weed.count)
        // the opacity field carries the original index: no splat in two files, all labelled ones present
        val ids = (plant.floats("opacity").toList() + pot.floats("opacity").toList()).map { it.toInt() }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals((0 until 100).filter { labels[it] >= 0 }.toSet(), ids.toSet())
        assertTrue(pot.comments.any { it.startsWith("SasyaMetric segment: Pot 1") })
    }

    @Test
    fun renderTintsSegmentsAndDimsTheRest() {
        val cloud = SplatCloud(floatArrayOf(0f, 0f, 0f, 0.2f, 0f, 0f, -0.2f, 0f, 0f), intArrayOf(0x808080, 0x808080, 0x808080))
        val frame = box(0.0, 0.0, 0.0, 0.1)
        val red = 0xFFFF0000.toInt()
        val px = 100
        val img = CropPreview.render(
            cloud, frame, CropPreview.View.TOP, px, 1.0,
            style = intArrayOf(CropPreview.STYLE_FULL, red, CropPreview.STYLE_DIM), outline = false,
        )
        assertEquals(0xFF808080.toInt(), img[50 * px + 50])                     // full colour
        val t = img[50 * px + 70]                                                // tinted towards red
        assertTrue((t shr 16 and 255) > 200 && (t shr 8 and 255) < 100)
        val d = img[50 * px + 30]                                                // dimmed
        assertTrue((d shr 16 and 255) < 80)
        assertTrue("no outline", img.none { it == CropPreview.BOX_COLOR })
    }

    // ---------------------------------------------------------------------------------------------- lasso

    private fun camera(eye: DoubleArray, roll: Double = 0.0): OrbitCamera {
        // OrbitCamera looking at the origin from [eye] (yaw/pitch from the eye position)
        val r = kotlin.math.sqrt(eye[0] * eye[0] + eye[1] * eye[1] + eye[2] * eye[2])
        return OrbitCamera().apply {
            width = 1000; height = 1000; target = doubleArrayOf(0.0, 0.0, 0.0); distance = r
            yawDeg = Math.toDegrees(kotlin.math.atan2(eye[0], eye[2]))
            pitchDeg = Math.toDegrees(kotlin.math.asin(eye[1] / r))
        }
    }

    /** Square outline of half-size [h] px around screen point (cx, cy). */
    private fun square(cx: Float, cy: Float, h: Float) = floatArrayOf(cx - h, cy - h, cx + h, cy - h, cx + h, cy + h, cx - h, cy + h)

    private fun lasso(mode: LassoOp.Mode, cam: OrbitCamera, poly: FloatArray) =
        LassoOp(mode, cam.view(), cam.focalPx(), cam.width, cam.height, poly)

    @Test
    fun lassoInsideTest() {
        val sq = floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 10f)
        assertTrue(LassoOp.insidePolygon(5f, 5f, sq))
        assertTrue(!LassoOp.insidePolygon(15f, 5f, sq))
        val l = floatArrayOf(0f, 0f, 10f, 0f, 10f, 4f, 4f, 4f, 4f, 10f, 0f, 10f) // L shape
        assertTrue(LassoOp.insidePolygon(2f, 8f, l)); assertTrue(!LassoOp.insidePolygon(8f, 8f, l))

        // camera 1 m in front (+Z) looking at the origin: the origin is at the screen centre
        val front = camera(doubleArrayOf(0.0, 0.0, 1.0))
        val op = lasso(LassoOp.Mode.ADD, front, square(500f, 500f, 100f))
        val f = front.focalPx() // 100 px at 1 m depth = 100 / f metres
        assertTrue(op.contains(0.0, 0.0, 0.0))
        assertTrue(op.contains(0.9 * 100 / f, 0.0, 0.0))
        assertTrue(!op.contains(1.1 * 100 / f, 0.0, 0.0))
        assertTrue("same direction, further away: still inside (all depths)", op.contains(0.0, 0.0, -5.0))
        assertTrue("behind the camera: never", !op.contains(0.0, 0.0, 2.0))
    }

    @Test
    fun segmentSelectionWithBoxAndLasso() {
        val front = camera(doubleArrayOf(0.0, 0.0, 1.0))
        val top = camera(doubleArrayOf(0.0, 1.0, 0.0001))
        val f = front.focalPx()
        val box = CropBox(doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(0.4, 0.4, 0.4), 0.0)
        val hole = lasso(LassoOp.Mode.REMOVE, front, square(500f, 500f, (0.05 * f).toFloat())) // x, y in +-5 cm
        val seg = Segment(1, "Plant", 1, 0, box, listOf(hole))
        assertEquals("box+lasso", seg.kind)
        assertTrue(seg.selects(0.15, 0.0, 0.0))
        assertTrue("removed: inside the lasso at any depth", !seg.selects(0.0, 0.0, 0.15) && !seg.selects(0.0, 0.0, -0.15))

        // lasso only: add from the front (x, y in +-10 cm, all z), keep inside from the top (x, z in +-10 cm)
        val add = lasso(LassoOp.Mode.ADD, front, square(500f, 500f, (0.10 * f).toFloat()))
        val top10 = (0.10 * top.focalPx()).toFloat()
        val keep = lasso(LassoOp.Mode.KEEP_INSIDE, top, square(500f, 500f, top10))
        val only = Segment(2, "Leaf", 1, 0, null, listOf(add, keep))
        assertEquals("lasso", only.kind)
        assertTrue(only.selects(0.05, 0.05, 0.05))
        assertTrue("outside the first outline", !only.selects(0.3, 0.0, 0.0))
        assertTrue("trimmed by the second (top) outline", !only.selects(0.0, 0.0, 0.3))
        assertTrue("never selected without a box or an Add", !Segment(3, "X", 1, 0, null, listOf(keep)).selects(0.0, 0.0, 0.0))
        // a box limits the segment: an Add outline reaching past the box adds nothing outside it
        val small = CropBox(doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(0.1, 0.1, 0.1), 0.0)
        val boxed = Segment(4, "Pot", 1, 0, small, listOf(hole, add))
        assertTrue("re-added inside the box", boxed.selects(0.0, 0.0, 0.03))
        assertTrue("not added outside the box", !boxed.selects(0.0, 0.0, -0.3) && !boxed.selects(0.08, 0.0, 0.0))

        // newest wins across box and lasso segments
        val pts = floatArrayOf(0f, 0f, 0f, 0.15f, 0f, 0f, 0.3f, 0f, 0f)
        val labels = SplatSegments.assignSegments(pts, listOf(Segment(1, "Pot", 1, 0, box), only))
        assertEquals(listOf(1, 0, -1), labels.toList())
        val m = only.toMap()
        assertEquals("lasso", m["kind"]); assertEquals(null, m["box"])
        @Suppress("UNCHECKED_CAST")
        val ops = m["lasso"] as List<Map<String, Any>>
        assertEquals(listOf("add", "keep_inside"), ops.map { it["mode"] })
        assertEquals(LassoOp.Mode.KEEP_INSIDE, LassoOp.modeOf("keep_inside"))
    }

    @Test
    fun displayColorsAndArea() {
        val rgba = floatArrayOf(0.5f, 0.5f, 0.5f, 0.9f, 0.5f, 0.5f, 0.5f, 0.9f, 0.5f, 0.5f, 0.5f, 0.9f)
        val labels = intArrayOf(0, 1, -1)
        val red = 0xFF0000
        val edit = SplatSegments.displayColors(rgba, labels, 0, listOf(red, red))
        assertEquals(0.5f, edit[0], 1e-6f) // edited segment: natural colour
        assertEquals(0.35f * 0.5f + 0.65f, edit[4], 1e-6f); assertEquals(0.35f * 0.5f, edit[5], 1e-6f) // tinted
        assertEquals(0.2f, edit[8], 1e-6f); assertEquals(0.9f, edit[11], 1e-6f) // dimmed, opacity kept
        val overview = SplatSegments.displayColors(rgba, labels, -1, listOf(red, red))
        assertEquals(0.35f * 0.5f + 0.65f, overview[0], 1e-6f); assertEquals(0.5f, overview[8], 1e-6f)
        assertEquals(100.0, SplatSegments.polygonArea(floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 10f)), 1e-9)
        assertEquals(100.0, SplatSegments.polygonArea(floatArrayOf(0f, 0f, 0f, 10f, 10f, 10f, 10f, 0f)), 1e-9)
    }
}
