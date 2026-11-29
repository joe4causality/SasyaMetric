package com.plantsplat.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class SplatTraitsTest {
    /** Builds a model from flat splats: (centre, unit normal) pairs, in-plane sigma [st], normal sigma [sn]. */
    private class Builder {
        val pos = ArrayList<Float>(); val cov = ArrayList<Float>(); val rgba = ArrayList<Float>()
        fun add(c: DoubleArray, nrm: DoubleArray, st: Double, sn: Double, alpha: Double = 0.9) {
            c.forEach { pos += it.toFloat() }
            val a = st * st; val b = sn * sn
            fun e(i: Int, j: Int) = (if (i == j) a else 0.0) + (b - a) * nrm[i] * nrm[j]
            listOf(e(0, 0), e(0, 1), e(0, 2), e(1, 1), e(1, 2), e(2, 2)).forEach { cov += it.toFloat() }
            rgba += 0.5f; rgba += 0.5f; rgba += 0.5f; rgba += alpha.toFloat()
        }
        fun model(): SplatModel {
            val n = pos.size / 3
            return SplatModel(n, pos.toFloatArray(), cov.toFloatArray(), DoubleArray(6 * n), rgba.toFloatArray())
        }
    }

    /** Points spread evenly on a sphere (Fibonacci). */
    private fun sphere(n: Int): List<DoubleArray> = (0 until n).map { i ->
        val y = 1 - 2 * (i + 0.5) / n
        val r = sqrt(1 - y * y)
        val t = PI * (3 - sqrt(5.0)) * i
        doubleArrayOf(r * cos(t), y, r * sin(t))
    }

    @Test
    fun surfaceNetsSphereAreaAndVolume() {
        val h = 0.0015; val r = 0.03
        val n = 50; val lo = doubleArrayOf(-n * h / 2, -n * h / 2, -n * h / 2)
        val f = FloatArray(n * n * n)
        for (z in 0 until n) for (y in 0 until n) for (x in 0 until n) {
            val px = lo[0] + x * h; val py = lo[1] + y * h; val pz = lo[2] + z * h
            f[x + n * (y + n * z)] = (1 + (r - sqrt(px * px + py * py + pz * pz)) / h).toFloat()
        }
        val m = SplatTraits.surfaceNets(f, n, n, n, 1f, lo, h)
        var area = 0.0; var vol = 0.0
        val v = m.vertices; val t = m.triangles
        for (j in 0 until m.triangleCount) {
            val a = 3 * t[3 * j]; val b = 3 * t[3 * j + 1]; val c = 3 * t[3 * j + 2]
            val ux = (v[b] - v[a]).toDouble(); val uy = (v[b + 1] - v[a + 1]).toDouble(); val uz = (v[b + 2] - v[a + 2]).toDouble()
            val wx = (v[c] - v[a]).toDouble(); val wy = (v[c + 1] - v[a + 1]).toDouble(); val wz = (v[c + 2] - v[a + 2]).toDouble()
            val cx = uy * wz - uz * wy; val cy = uz * wx - ux * wz; val cz = ux * wy - uy * wx
            area += sqrt(cx * cx + cy * cy + cz * cz) / 2
            vol += (v[a] * (v[b + 1] * v[c + 2] - v[b + 2] * v[c + 1]) + v[a + 1] * (v[b + 2] * v[c] - v[b] * v[c + 2]) +
                v[a + 2] * (v[b] * v[c + 1] - v[b + 1] * v[c])) / 6.0
        }
        val area0 = 4 * PI * r * r; val vol0 = 4.0 / 3 * PI * r * r * r
        println("sphere r 30 mm, voxel 1.5 mm: area ${area / area0}, volume ${vol / vol0} of exact")
        assertEquals("area", 1.0, area / area0, 0.02)
        assertEquals("volume (positive = outward normals)", 1.0, vol / vol0, 0.02)
    }

    @Test
    fun closedSplatShellIsMeasuredAsASolid() {
        val r = 0.04
        val b = Builder()
        for (p in sphere(6000)) b.add(doubleArrayOf(r * p[0], r * p[1] + 0.1, r * p[2]), p, 0.0012, 0.0001)
        val t = SplatTraits.measure(b.model())
        val rOut = sqrt(t.areaM2 / (4 * PI))
        println(String.format("sphere shell r 40 mm: area %.1f cm2, volume %.1f cm3, height %.1f mm, outer r %.2f mm, voxel %.2f mm, %d ms",
            t.areaM2 * 1e4, t.volumeM3 * 1e6, t.heightM * 1e3, rOut * 1e3, t.voxelM * 1e3, t.millis))
        // the surface lies just outside the splats (about a voxel): never inside, at most 2.5 mm out
        assertTrue("outer radius ${rOut * 1e3} mm", rOut > r && rOut < r + 0.0025)
        assertEquals("volume of a solid ball with that area", 1.0, t.volumeM3 / (4.0 / 3 * PI * rOut * rOut * rOut), 0.03)
        assertEquals("height of the splats", 2 * r, t.heightM, 0.001)
        assertTrue("surface height a little more", t.surfaceHeightM > t.heightM && t.surfaceHeightM < t.heightM + 0.005)
        assertTrue("a ball is not thin", !t.thin)
        assertTrue("hollow inside was filled", t.filledVoxels > 0)
        assertNotNull(t.hullVolumeM3)
        assertEquals("hull of a ball ~ the ball", 1.0, t.hullVolumeM3!! / t.volumeM3, 0.04)
    }

    @Test
    fun openBottomPotIsClosedByTheGround() {
        val r = 0.05; val hgt = 0.08
        val b = Builder()
        val st = 0.0012
        // side wall
        var z = 0.0
        while (z <= hgt) {
            var a = 0.0
            while (a < 2 * PI) {
                b.add(doubleArrayOf(r * cos(a), z, r * sin(a)), doubleArrayOf(cos(a), 0.0, sin(a)), st, 0.0001); a += 0.002 / r
            }
            z += 0.002
        }
        // soil surface on top (no bottom: the underside is never seen)
        var x = -r
        while (x <= r) {
            var zz = -r
            while (zz <= r) {
                if (x * x + zz * zz < r * r) b.add(doubleArrayOf(x, hgt, zz), doubleArrayOf(0.0, 1.0, 0.0), st, 0.0001)
                zz += 0.002
            }
            x += 0.002
        }
        val t = SplatTraits.measure(b.model())
        val v0 = PI * r * r * hgt
        println(String.format("pot r 50 mm h 80 mm: volume %.1f cm3 (cylinder %.1f), area %.1f cm2, height %.1f mm, %d ms",
            t.volumeM3 * 1e6, v0 * 1e6, t.areaM2 * 1e4, t.heightM * 1e3, t.millis))
        // solid (not a 1-2 cm3 shell): a little more than the cylinder, as the surface lies just outside the splats
        val ratio = t.volumeM3 / v0
        assertTrue("solid volume ratio $ratio", ratio > 1.0 && ratio < 1.15)
        assertTrue("thick, not thin", !t.thin)
        assertEquals("height of the splats", hgt, t.heightM, 0.003)
        val a0 = 2 * PI * r * hgt + 2 * PI * r * r // wall + soil + closed base
        val ar = t.areaM2 / a0
        assertTrue("closed surface area ratio $ar", ar > 1.0 && ar < 1.12)
    }

    @Test
    fun thinLeafGivesOneSidedArea() {
        val b = Builder()
        var x = -0.03
        while (x <= 0.03) {
            var z = -0.02
            while (z <= 0.02) { b.add(doubleArrayOf(x, 0.2, z), doubleArrayOf(0.0, 1.0, 0.0), 0.0012, 0.0001); z += 0.0015 }
            x += 0.0015
        }
        // a small floater 10 cm above: must be dropped as a fragment
        b.add(doubleArrayOf(0.0, 0.3, 0.0), doubleArrayOf(0.0, 1.0, 0.0), 0.001, 0.001, 0.95)
        val t = SplatTraits.measure(b.model())
        println(String.format("leaf 60 x 40 mm: area %.1f cm2, one side %.1f cm2, volume %.2f cm3, height %.1f mm, thin %b, removed %.2f %%",
            t.areaM2 * 1e4, t.leafAreaOneSideM2 * 1e4, t.volumeM3 * 1e6, t.heightM * 1e3, t.thin, t.removedPercent))
        assertTrue("thin", t.thin)
        // 24 cm2 plus the rim of the sheet (perimeter x thickness, counted half)
        assertTrue("one-sided leaf area", t.leafAreaOneSideM2 * 1e4 > 24.0 && t.leafAreaOneSideM2 * 1e4 < 30.0)
        assertTrue("floater dropped: the leaf is flat", t.heightM < 0.001 && t.surfaceHeightM < 0.005)
        assertTrue(t.removedPercent > 0)
    }

    @Test
    fun convexHullOfKnownShapes() {
        val rnd = Random(3)
        // cube corners + inside points
        val cube = ArrayList<Double>()
        for (c in 0 until 8) { cube += (c and 1).toDouble(); cube += ((c shr 1) and 1).toDouble(); cube += ((c shr 2) and 1).toDouble() }
        repeat(500) { repeat(3) { cube += 0.05 + 0.9 * rnd.nextDouble() } }
        val h1 = ConvexHull.compute(cube.toDoubleArray())!!
        assertEquals(1.0, h1.volume, 1e-9); assertEquals(6.0, h1.area, 1e-9)
        // a grid: many coplanar points on every face
        val grid = ArrayList<Double>()
        for (i in 0..10) for (j in 0..10) for (k in 0..10) { grid += i / 10.0; grid += j / 10.0; grid += k / 10.0 }
        val h2 = ConvexHull.compute(grid.toDoubleArray())!!
        assertEquals(1.0, h2.volume, 1e-9); assertEquals(6.0, h2.area, 1e-9)
        // points on a sphere
        val sp = ArrayList<Double>()
        for (p in sphere(3000)) p.forEach { sp += it }
        val h3 = ConvexHull.compute(sp.toDoubleArray())!!
        assertEquals(4.0 / 3 * PI, h3.volume, 0.01 * 4.0 / 3 * PI)
        assertEquals(4 * PI, h3.area, 0.01 * 4 * PI)
        assertEquals(3000, h3.vertices)
        // flat input has no hull volume
        assertEquals(null, ConvexHull.compute(doubleArrayOf(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 0.5, 0.5, 0.0)))
    }

    @Test
    fun meshPlyHasTheRightSize() {
        val mesh = TraitMesh(floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f), intArrayOf(0, 1, 2))
        val f = File.createTempFile("mesh", ".ply")
        try {
            SplatTraits.writeMeshPly(f, mesh, listOf("test"))
            val text = f.readBytes()
            val end = String(text, Charsets.US_ASCII).indexOf("end_header\n") + "end_header\n".length
            assertEquals((end + 3 * 12 + 13).toLong(), f.length())
            assertTrue(abs(1.0 - java.nio.ByteBuffer.wrap(text, end + 12, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).float) < 1e-9)
        } finally {
            f.delete()
        }
    }

    @Test
    fun categorySummary() {
        val rows = listOf(
            SegmentTraits("Plant 1", "Plant", 10.0, 30.0, 300.0, 1000.0, 500.0, 150.0),
            SegmentTraits("Pot 1", "Pot", 7.0, 400.0, 280.0, 450.0, 300.0, 140.0),
            SegmentTraits("Plant 2", "Plant", 14.0, 50.0, 400.0, null, null, 200.0),
        )
        val c = TraitSummary.byCategory(rows)
        assertEquals(listOf("Plant", "Pot"), c.map { it.category })
        val p = c[0]
        assertEquals(2, p.segments)
        assertEquals(12.0, p.heightMeanCm, 1e-9); assertEquals(10.0, p.heightMinCm, 1e-9); assertEquals(14.0, p.heightMaxCm, 1e-9)
        assertEquals(80.0, p.volumeCm3, 1e-9); assertEquals(700.0, p.areaCm2, 1e-9)
        assertEquals("missing hull counts as 0", 1000.0, p.hullVolumeCm3, 1e-9)
        assertEquals(350.0, p.leafAreaOneSideCm2, 1e-9)
        assertEquals(7.0, c[1].heightMeanCm, 1e-9)
        assertEquals(CategoryTraits.CSV_COLUMNS, c[1].toMap().keys.toList())
    }
}
