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
import kotlin.math.ln
import kotlin.math.sqrt

class ViewerMathTest {

    /** Splat: position, log-scales, opacity logit, quaternion (w x y z), colour DC. */
    private class S(val p: DoubleArray, val logS: DoubleArray, val logit: Double, val q: DoubleArray = doubleArrayOf(1.0, 0.0, 0.0, 0.0))

    private val props = listOf("x", "y", "z", "scale_0", "scale_1", "scale_2", "opacity",
        "rot_0", "rot_1", "rot_2", "rot_3", "f_dc_0", "f_dc_1", "f_dc_2")

    private fun write(file: File, splats: List<S>) {
        DataOutputStream(FileOutputStream(file)).use { out ->
            out.write(buildString {
                append("ply\nformat binary_little_endian 1.0\ncomment test\nelement vertex ${splats.size}\n")
                props.forEach { append("property float $it\n") }
                append("end_header\n")
            }.toByteArray(Charsets.US_ASCII))
            val bb = ByteBuffer.allocate(props.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (s in splats) {
                bb.clear()
                (s.p.toList() + s.logS.toList() + listOf(s.logit) + s.q.toList() + listOf(0.5, -0.5, 1.0))
                    .forEach { bb.putFloat(it.toFloat()) }
                out.write(bb.array())
            }
        }
    }

    private fun tmp() = Files.createTempDirectory("plantsplat_viewer").toFile()

    @Test
    fun covarianceFromScaleAndRotation() {
        val dir = tmp()
        val f = File(dir, "m.ply")
        // 90 deg about +Z: x axis -> y axis. Scales (2 cm, 1 cm, 0.5 cm) -> sigma_y = 2 cm, sigma_x = 1 cm.
        val h = sqrt(0.5)
        write(f, listOf(S(doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(ln(0.02), ln(0.01), ln(0.005)), 0.0, doubleArrayOf(h, 0.0, 0.0, h))))
        val m = SplatModel.from(SplatPly.open(f))
        assertEquals(1, m.n)
        assertEquals(0.01 * 0.01, m.cov[0].toDouble(), 1e-9)   // xx
        assertEquals(0.02 * 0.02, m.cov[3].toDouble(), 1e-9)   // yy
        assertEquals(0.005 * 0.005, m.cov[5].toDouble(), 1e-9) // zz
        assertEquals(0.0, m.cov[1].toDouble(), 1e-9)
        assertEquals(1 / (0.02 * 0.02), m.invCov[3], 1e-3)
        assertEquals(0.5, m.rgba[3].toDouble(), 1e-6)            // sigmoid(0)
        assertEquals(0.5 + 0.28209479177387814 * 0.5, m.rgba[0].toDouble(), 1e-6)
    }

    @Test
    fun cameraProjectionAndRayAgree() {
        val cam = OrbitCamera().apply { width = 1080; height = 1920; target = doubleArrayOf(0.1, -0.7, -0.6); yawDeg = 40.0; pitchDeg = 30.0; distance = 0.5 }
        val c = cam.project(cam.target)!!
        assertEquals(540.0, c[0], 1e-9); assertEquals(960.0, c[1], 1e-9)
        for ((px, py) in listOf(100.0 to 200.0, 900.0 to 1700.0, 540.0 to 10.0)) {
            val (o, d) = cam.ray(px, py)
            val p = doubleArrayOf(o[0] + 0.37 * d[0], o[1] + 0.37 * d[1], o[2] + 0.37 * d[2])
            val back = cam.project(p)!!
            assertEquals(px, back[0], 1e-6); assertEquals(py, back[1], 1e-6)
        }
        // GL projection matrix agrees with the focal length: NDC x of a point = 2 px / W - 1
        val p = doubleArrayOf(0.15, -0.65, -0.62)
        val v = cam.view(); val proj = cam.projectionMatrixGl()
        val cv = DoubleArray(4) { r -> v[4 * r] * p[0] + v[4 * r + 1] * p[1] + v[4 * r + 2] * p[2] + v[4 * r + 3] }
        val clip = DoubleArray(4) { r -> (0..3).sumOf { k -> proj[k * 4 + r] * cv[k] } } // column-major
        val px = cam.project(p)!!
        assertEquals(2 * px[0] / 1080 - 1, clip[0] / clip[3], 1e-5)
        assertEquals(1 - 2 * px[1] / 1920, clip[1] / clip[3], 1e-5)
        // gestures: drag right turns the camera, zoom in halves the distance, pan follows the fingers
        // a point at the orbit centre's depth follows the fingers exactly (nearer / farther points show parallax)
        val old = cam.target.copyOf()
        val before = cam.project(old)!!
        cam.pan(50.0, -30.0)
        val after = cam.project(old)!!
        assertEquals(before[0] + 50.0, after[0], 1e-6); assertEquals(before[1] - 30.0, after[1], 1e-6)
        cam.zoom(2.0); assertEquals(0.25, cam.distance, 1e-12)
        cam.orbit(0.0, 1000.0); assertEquals(89.0, cam.pitchDeg, 1e-12)
    }

    @Test
    fun depthSortIsBackToFront() {
        val rnd = java.util.Random(3)
        val n = 5000
        val pos = FloatArray(3 * n) { (rnd.nextDouble() - 0.5).toFloat() }
        val cam = OrbitCamera().apply { width = 800; height = 600; distance = 2.0; yawDeg = 17.0; pitchDeg = 33.0 }
        val out = IntArray(n)
        DepthSorter(pos, n).sort(cam.view(), out)
        assertEquals(n, out.toSet().size)
        val v = cam.view()
        val z = out.map { i -> v[8] * pos[3 * i] + v[9] * pos[3 * i + 1] + v[10] * pos[3 * i + 2] + v[11] }
        val span = z.max() - z.min()
        for (k in 1 until n) assertTrue("order at $k", z[k] >= z[k - 1] - span / 65535 * 1.01)
    }

    @Test
    fun pickFindsTheSurfaceBehindAFaintFloater() {
        val dir = tmp()
        val splats = ArrayList<S>()
        // opaque wall at z = 0 (1 cm splats on a 1 cm grid), a faint floater at z = 0.3, a second wall at z = -0.2
        for (i in -10..10) for (j in -10..10) {
            splats += S(doubleArrayOf(i * 0.01, j * 0.01, 0.0), doubleArrayOf(ln(0.01), ln(0.01), ln(0.002)), 3.0)
            splats += S(doubleArrayOf(i * 0.01, j * 0.01, -0.2), doubleArrayOf(ln(0.01), ln(0.01), ln(0.002)), 3.0)
        }
        splats += S(doubleArrayOf(0.0, 0.0, 0.3), doubleArrayOf(ln(0.03), ln(0.03), ln(0.03)), -3.0) // opacity 0.05
        val f = File(dir, "w.ply"); write(f, splats)
        val m = SplatModel.from(SplatPly.open(f))
        val hit = SplatPick.pick(m, doubleArrayOf(0.003, 0.002, 1.0), doubleArrayOf(0.0, 0.0, -1.0))!!
        assertEquals("front wall, not the floater or the back wall", 0.0, hit[2], 0.004)
        assertEquals(0.003, hit[0], 1e-9)
        assertEquals(null, SplatPick.pick(m, doubleArrayOf(0.5, 0.5, 1.0), doubleArrayOf(0.0, 0.0, -1.0)))
    }

    @Test
    fun scalePairsAndRescaledModel() {
        val p1 = ScalePair(doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(0.098, 0.0, 0.0), 100)
        val p2 = ScalePair(doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(0.0, 0.0, 0.102), 100)
        assertEquals(98.0, p1.modelMm, 1e-9)
        assertEquals(100.0 / 98, p1.scale, 1e-12)
        assertEquals((100.0 / 98 + 100.0 / 102) / 2, SplatScale.combined(listOf(p1, p2)), 1e-12)
        assertTrue(SplatScale.spreadPercent(listOf(p1, p2)) in 3.9..4.1)
        assertEquals(null, SplatScale.parseMm("9")); assertEquals(null, SplatScale.parseMm("2001"))
        assertEquals(null, SplatScale.parseMm("12.5")); assertEquals(150, SplatScale.parseMm(" 150 "))
        assertTrue(SplatScale.unusual(1.3) && !SplatScale.unusual(1.02))

        val dir = tmp()
        val f = File(dir, "m.ply")
        write(f, listOf(
            S(doubleArrayOf(1.0, 2.0, 3.0), doubleArrayOf(-4.0, -5.0, -6.0), 1.5, doubleArrayOf(0.5, 0.5, 0.5, 0.5)),
            S(doubleArrayOf(1.1, 2.0, 2.9), doubleArrayOf(-4.5, -5.0, -6.0), -1.0),
        ))
        val out = File(dir, "scaled.ply")
        val s = 1.05
        SplatPly.open(f).writeScaled(out, s, doubleArrayOf(1.0, 2.0, 3.0), listOf("Rescaled by SasyaMetric: s = 1.05"))
        val r = SplatPly.open(out)
        assertEquals(2, r.count)
        assertTrue(r.comments.contains("Rescaled by SasyaMetric: s = 1.05") && r.comments.contains("test"))
        assertEquals(0f, r.floats("x")[0], 1e-6f); assertEquals(0.105f, r.floats("x")[1], 1e-6f)
        assertEquals(-0.105f, r.floats("z")[1], 1e-6f)
        assertEquals((-4.0 + ln(s)).toFloat(), r.floats("scale_0")[0], 1e-6f)
        assertEquals(1.5f, r.floats("opacity")[0], 0f)
        assertEquals(0.5f, r.floats("rot_2")[0], 0f)
        // distances scale by s
        val a = SplatModel.from(SplatPly.open(f)); val b = SplatModel.from(r)
        fun d(m: SplatModel) = sqrt((0..2).sumOf { k -> (m.pos[k] - m.pos[3 + k]).toDouble().let { it * it } })
        assertEquals(d(a) * s, d(b), 1e-6)
        assertEquals(a.cov[0] * s * s, b.cov[0].toDouble(), 1e-5 * a.cov[0]) // float precision
    }
}
