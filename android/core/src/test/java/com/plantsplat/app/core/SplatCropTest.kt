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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class SplatCropTest {

    private class Scene {
        val pts = ArrayList<DoubleArray>() // x y z logit
        val tags = ArrayList<String>()
        fun add(x: Double, y: Double, z: Double, logit: Double, tag: String) { pts += doubleArrayOf(x, y, z, logit); tags += tag }
    }

    /** Table at y = 0, pot (r 5 cm, 8 cm tall) + plant (leaves to r 10 cm, top 20 cm) at the origin, a bottle 25 cm away. */
    private fun scene(): Scene {
        val rnd = Random(42)
        val s = Scene()
        fun n() = (rnd.nextDouble() - 0.5) * 0.004
        for (i in 0 until 160) for (k in 0 until 160) {
            val x = -0.4 + i * 0.005; val z = -0.4 + k * 0.005
            if (x * x + z * z < 0.05 * 0.05) continue
            s.add(x, n(), z, 3.0, "table")
        }
        for (a in 0 until 60) for (h in 0 until 16) {
            val t = 2 * Math.PI * a / 60
            s.add(0.05 * cos(t), h * 0.005 + 0.002, 0.05 * sin(t), 3.0, "pot")
        }
        for (i in 0 until 300) s.add((rnd.nextDouble() - 0.5) * 0.09, 0.075 + n(), (rnd.nextDouble() - 0.5) * 0.09, 3.0, "pot")
        for (h in 0 until 30) s.add(n(), 0.08 + h * 0.003, n(), 3.0, "plant")
        for (leaf in 0 until 6) {
            val t = 2 * Math.PI * leaf / 6
            for (r in 0 until 20) for (w in -3..3) {
                val rr = 0.005 + r * 0.005
                val x = rr * cos(t) - w * 0.004 * sin(t); val z = rr * sin(t) + w * 0.004 * cos(t)
                s.add(x, 0.12 + leaf * 0.012 + rr * 0.2, z, 2.0, "plant")
            }
        }
        for (a in 0 until 40) for (h in 0 until 40) {
            val t = 2 * Math.PI * a / 40
            s.add(0.25 + 0.03 * cos(t), h * 0.005 + 0.002, 0.03 * sin(t), 3.0, "bottle")
        }
        for (i in 0 until 2000) s.add(rnd.nextDouble() * 2 - 1, rnd.nextDouble() * 2 - 1, -1.0, 3.0, "wall")
        for (i in 0 until 800) s.add(rnd.nextDouble() * 2 - 1, rnd.nextDouble() - 0.5, rnd.nextDouble() * 2 - 1, -3.0, "faint")
        return s
    }

    private val props = listOf("x", "y", "z", "scale_0", "scale_1", "scale_2", "opacity",
        "rot_0", "rot_1", "rot_2", "rot_3", "f_dc_0", "f_dc_1", "f_dc_2")

    private fun writePly(file: File, s: Scene) {
        DataOutputStream(FileOutputStream(file)).use { out ->
            val header = buildString {
                append("ply\nformat binary_little_endian 1.0\ncomment synthetic\n")
                append("element vertex ${s.pts.size}\n")
                props.forEach { append("property float $it\n") }
                append("end_header\n")
            }
            out.write(header.toByteArray(Charsets.US_ASCII))
            val bb = ByteBuffer.allocate(props.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            s.pts.forEachIndexed { i, p ->
                bb.clear()
                floatArrayOf(p[0].toFloat(), p[1].toFloat(), p[2].toFloat(), -5f, -5f, -5f, p[3].toFloat(),
                    1f, 0f, 0f, 0f, i.toFloat(), i * 0.5f, -i.toFloat()).forEach { bb.putFloat(it) }
                out.write(bb.array())
            }
        }
    }

    private fun tmp() = Files.createTempDirectory("plantsplat_crop").toFile()

    private val focus = doubleArrayOf(0.0, 0.10, 0.0)

    @Test
    fun defaultCubeIsCentredOnTheFocusPoint() {
        val dir = tmp()
        val s = scene()
        val model = File(dir, "m.ply").also { writePly(it, s) }
        val box = SplatCrop.defaultBox(focus)
        assertTrue(box.center.contentEquals(focus) && box.size.all { it == 0.5 } && box.yawDeg == 0.0)
        val r = SplatCrop.cropFile(model, File(dir, "c.ply"), box, SplatCrop.SOURCE_DEFAULT, focus)
        val expected = s.pts.count { kotlin.math.abs(it[0]) <= 0.25 && kotlin.math.abs(it[1] - 0.10) <= 0.25 && kotlin.math.abs(it[2]) <= 0.25 }
        assertEquals(expected, r.keptSplats)
        assertEquals(SplatCrop.SOURCE_DEFAULT, r.source)
        assertTrue("no cut warnings for a plain cube", r.warnings.isEmpty())
        val pos = SplatPly.open(model).positions()
        assertEquals(expected, SplatCrop.countInside(pos, box))
        assertTrue(SplatPly.open(File(dir, "c.ply")).comments.any { it.startsWith("Cropped by SasyaMetric (default_cube)") })
    }

    @Test
    fun boxEditingMovesAlongItsOwnAxes() {
        val b = CropBox(doubleArrayOf(1.0, 2.0, 3.0), doubleArrayOf(0.5, 0.5, 0.5), 90.0)
        val m = b.moved(0.1, 0.0, 0.0) // x' of a box turned 90 deg points along world -Z
        assertEquals(1.0, m.center[0], 1e-12); assertEquals(2.9, m.center[2], 1e-12)
        val off = m.offsetFrom(doubleArrayOf(1.0, 2.0, 3.0))
        assertEquals(0.1, off[0], 1e-12); assertEquals(0.0, off[1], 1e-12); assertEquals(0.0, off[2], 1e-12)
        assertEquals(-170.0, b.rotated(100.0).yawDeg, 1e-12)
        assertEquals(0.01, b.withSize(1, -1.0).size[1], 1e-12)
    }

    @Test
    fun fitBoxKeepsPotAndPlantAndDropsTheRest() {
        val dir = tmp()
        val s = scene()
        val model = File(dir, "splat_6000.ply").also { writePly(it, s) }
        val out = File(dir, "splat_6000_crop.ply")
        val ply = SplatPly.open(model)
        assertEquals("support surface", 0.0, SplatCrop.supportY(ply.positions(), ply.floats("opacity"), focus), 0.003)
        val fit = SplatCrop.fitBox(ply.positions(), ply.floats("opacity"), focus)
        val r = SplatCrop.cropFile(model, out, fit, SplatCrop.SOURCE_FIT, focus)
        val bottom = r.box.center[1] - r.box.size[1] / 2
        val top = r.box.center[1] + r.box.size[1] / 2
        assertEquals("box bottom 1 cm below the table", -0.01, bottom, 0.004)
        assertEquals("box top = highest leaf (0.20 m) + 2 cm margin", 0.22, top, 0.004)
        s.pts.forEachIndexed { i, p ->
            val inBox = r.box.contains(p[0], p[1], p[2])
            when (s.tags[i]) {
                "pot", "plant" -> assertTrue("${s.tags[i]} point $i outside the box", inBox)
                "bottle", "wall" -> assertTrue("${s.tags[i]} point $i inside the box", !inBox)
            }
        }
        assertTrue("no warnings expected: ${r.warnings}", r.warnings.isEmpty())
        assertEquals(s.pts.size, r.totalSplats)

        // The cropped file holds exactly the kept records, byte for byte, with the crop comment.
        val cropped = SplatPly.open(out)
        assertEquals(r.keptSplats, cropped.count)
        assertTrue(cropped.comments.any { it.startsWith("Cropped by SasyaMetric") })
        assertTrue(cropped.comments.contains("synthetic"))
        val src = SplatPly.open(model)
        val keepIdx = (0 until src.count).filter {
            val p = s.pts[it]; r.box.contains(p[0], p[1], p[2])
        }
        val dc0 = src.floats("f_dc_0"); val dc0c = cropped.floats("f_dc_0")
        val yc = cropped.floats("y"); val y = src.floats("y")
        keepIdx.forEachIndexed { j, i ->
            assertEquals(dc0[i], dc0c[j], 0f)
            assertEquals(y[i], yc[j], 0f)
        }
        assertEquals(props.toSet(), cropped.properties)
    }

    @Test
    fun cutCheckFlagsABoxThatCutsLeaves() {
        val dir = tmp()
        val model = File(dir, "m.ply").also { writePly(it, scene()) }
        val small = CropBox(doubleArrayOf(0.0, 0.10, 0.0), doubleArrayOf(0.10, 0.22, 0.30), 0.0)
        val ply = SplatPly.open(model)
        val w = SplatCrop.faceWarnings(ply.positions(), ply.floats("opacity"), small, 0.0)
        assertTrue("expected a warning on the x' faces: $w", w.any { it.contains("x'") })
        val r = SplatCrop.cropFile(model, File(dir, "c.ply"), small, SplatCrop.SOURCE_MANUAL, focus)
        assertTrue("manual boxes get no cut warnings", r.warnings.isEmpty())
    }

    @Test
    fun boxThatMissesTheFocusPointIsFlagged() {
        val dir = tmp()
        val model = File(dir, "m.ply").also { writePly(it, scene()) }
        val aside = SplatCrop.defaultBox(focus).moved(0.40, 0.0, 0.0).rotated(-30.0)
        val r = SplatCrop.cropFile(model, File(dir, "c.ply"), aside, SplatCrop.SOURCE_MANUAL, focus)
        assertEquals(listOf(SplatCrop.FOCUS_OUTSIDE), r.warnings)
        // the saved box has full precision, so it reproduces the crop exactly
        @Suppress("UNCHECKED_CAST")
        val center = aside.toMap()["center"] as List<Double>
        assertEquals(aside.center.toList(), center)
    }

    @Test(expected = IllegalArgumentException::class)
    fun fitWithoutSupportFails() {
        val dir = tmp()
        val s = Scene()
        for (i in 0 until 100) s.add(i * 0.01, 5.0, 0.0, 3.0, "far")
        val model = File(dir, "m.ply").also { writePly(it, s) }
        val ply = SplatPly.open(model)
        SplatCrop.fitBox(ply.positions(), ply.floats("opacity"), doubleArrayOf(0.0, 0.0, 0.0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun truncatedPlyIsRejected() {
        val dir = tmp()
        val model = File(dir, "m.ply").also { writePly(it, scene()) }
        val cut = File(dir, "cut.ply")
        cut.writeBytes(model.readBytes().copyOf(2000))
        SplatPly.open(cut)
    }
}
