package com.plantsplat.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DatasetWriterTest {

    @Test
    fun rigidInverseIsInverse() {
        val m = SyntheticScan.lookAtC2wGl(doubleArrayOf(0.3, 0.4, 0.2), doubleArrayOf(0.0, 0.0, -0.5), 37.0)
        assertTrue(Mat4.approxEquals(m * m.rigidInverse(), Mat4.identity(), 1e-12))
    }

    @Test
    fun syntheticScanExportsConsistentDataset() {
        val dir: File = Files.createTempDirectory("plantsplat").toFile()
        val r = SyntheticScan.run(File(dir, "scan_synthetic"))
        assertTrue("quaternion round trip", r.maxQuatRoundTripErr < 1e-9)
        assertTrue("GL vs CV projection mismatch ${r.maxGlPathDiffPx}px", r.maxGlPathDiffPx < 1e-6)
        assertEquals(72, r.summary.images)
        assertTrue(r.summary.points > 500)
        assertTrue("reprojection ${r.summary.medianReprojErrorPx}", r.summary.medianReprojErrorPx < 1e-4)
        for (name in listOf("cameras", "images", "points3D")) {
            assertTrue(File(r.dir, "sparse/0/$name.txt").length() > 0)
            assertTrue(File(r.dir, "sparse/0/$name.bin").length() > 0)
        }
        assertTrue(File(r.dir, "transforms.json").readText().contains("\"transform_matrix\""))
        val coverage = r.recorder.coverage.fractions()
        assertTrue("coverage ${coverage.toList()}", coverage[3] > 0.9)
    }

    @Test
    fun nanAndMovedArcorePointsAreDropped() {
        val dir: File = Files.createTempDirectory("plantsplat").toFile()
        val r = SyntheticScan.run(File(dir, "scan_corrupt"), corrupt = true)
        val pts = File(r.dir, "sparse/0/points3D.txt").readText()
        assertTrue("NaN leaked into points3D.txt", !pts.contains("NaN"))
        assertTrue(!File(r.dir, "points3D.ply").readText().contains("NaN"))
        assertTrue("reprojection ${r.summary.medianReprojErrorPx}", r.summary.medianReprojErrorPx < 1e-4)
        val scanJson = File(r.dir, "scan.json").readText()
        assertTrue(scanJson, scanJson.contains("\"points_dropped_reprojection_outliers\": 5"))
    }

    @Test
    fun yuvColorAndNv21() {
        // 4x2 image, uniform mid-grey luma with neutral chroma -> grey RGB, NV21 length = w*h*1.5
        val w = 4; val h = 2
        val f = YuvFrame(w, h, ByteArray(w * h) { 128.toByte() }, w, ByteArray(4) { 128.toByte() }, ByteArray(4) { 128.toByte() }, 4, 2)
        assertEquals(0x808080, f.rgbAt(1, 1))
        assertEquals(w * h * 3 / 2, f.toNv21().size)
    }
}
