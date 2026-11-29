package com.plantsplat.app.core

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale
import kotlin.math.sqrt

/**
 * Writes a captured scan as a ready-to-train 3D Gaussian Splatting dataset. No SfM/COLMAP run is needed:
 * camera poses come straight from ARCore's visual-inertial tracking (metric, gravity-aligned).
 *
 * Output layout (inside the scan directory, next to images/):
 *   sparse/0/cameras.{txt,bin}    COLMAP PINHOLE cameras
 *   sparse/0/images.{txt,bin}     COLMAP world->camera poses (OpenCV convention) + 2D observations
 *   sparse/0/points3D.{txt,bin}   ARCore feature points with tracks (used to initialise the Gaussians)
 *   transforms.json               Nerfstudio format (camera->world, OpenGL convention) + ply_file_path
 *   points3D.ply                  Same points as a coloured PLY (metres)
 *   frames.csv                    Raw per-frame ARCore pose, timestamp, intrinsics, sharpness
 *   scan.json                     Metadata + quality summary
 */
object DatasetWriter {

    data class Summary(
        val images: Int,
        val cameras: Int,
        val points: Int,
        val medianReprojErrorPx: Double,
        val p90ReprojErrorPx: Double,
        val meanTrackLength: Double,
    )

    private class Cam(val id: Int, val intr: Intrinsics)

    private class Pt(
        val colmapId: Long,
        val arId: Int,
        val e: PointAccumulator.Entry,
        val track: MutableList<IntArray> = ArrayList(), // (imageId, point2DIdx)
        var error: Double = 0.0,
    )

    fun write(
        dir: File,
        recorder: ScanRecorder,
        meta: Map<String, Any?>,
        minObservations: Int = 2,
        maxPointErrorPx: Double = 10.0,
    ): Summary {
        val frames = recorder.keyframes.filter { it.imageOk }
        require(frames.isNotEmpty()) { "No keyframes with saved images" }
        val sparse = File(dir, "sparse/0").apply { mkdirs() }

        // ---- cameras (deduplicated intrinsics) ----
        val camByKey = LinkedHashMap<String, Cam>()
        val frameCam = frames.map { f -> camByKey.getOrPut(f.intrinsics.key()) { Cam(camByKey.size + 1, f.intrinsics) } }

        // ---- candidate points: finite position, seen in >= minObservations saved keyframes ----
        val all = recorder.points.snapshot()
        val snapshot = all.filterValues { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() }
        val droppedNonFinite = all.size - snapshot.size
        val obsCount = HashMap<Int, Int>()
        for (f in frames) for (o in f.observations) if (o.pointId in snapshot) obsCount[o.pointId] = (obsCount[o.pointId] ?: 0) + 1
        var minObs = minObservations
        if (obsCount.values.count { it >= minObs } < 50) minObs = 1

        // ---- mean reprojection error of each candidate's final position over all its observations ----
        val errSum = HashMap<Int, Double>()
        val errN = HashMap<Int, Int>()
        for (f in frames) {
            val w2c = f.w2cCv
            for (o in f.observations) {
                val e = snapshot[o.pointId] ?: continue
                if ((obsCount[o.pointId] ?: 0) < minObs) continue
                val pc = w2c.transformPoint(e.x, e.y, e.z)
                val uv = f.intrinsics.projectCv(pc[0], pc[1], pc[2])
                val err = if (uv == null) 1e6 else {
                    val du = uv[0] - o.u; val dv = uv[1] - o.v
                    sqrt(du * du + dv * dv)
                }
                errSum[o.pointId] = (errSum[o.pointId] ?: 0.0) + err
                errN[o.pointId] = (errN[o.pointId] ?: 0) + 1
            }
        }
        val meanErr = errN.mapValues { (id, n) -> errSum.getValue(id) / n }
        // Points ARCore moved a lot after observing them are unreliable seeds: drop them (unless too few would remain).
        var keepIds = meanErr.filterValues { it <= maxPointErrorPx }.keys
        if (keepIds.size < 50) keepIds = meanErr.keys
        val droppedOutliers = meanErr.size - keepIds.size

        val pts = LinkedHashMap<Int, Pt>()
        var nextId = 1L
        for (id in keepIds.sorted()) pts[id] = Pt(nextId++, id, snapshot.getValue(id), error = meanErr.getValue(id))

        // ---- per-image 2D observations + tracks ----
        val imagePoints = ArrayList<List<Pair<Observation, Pt>>>(frames.size)
        for ((i, f) in frames.withIndex()) {
            val imageId = i + 1
            val list = ArrayList<Pair<Observation, Pt>>()
            for (o in f.observations) {
                val p = pts[o.pointId] ?: continue
                p.track.add(intArrayOf(imageId, list.size))
                list.add(o to p)
            }
            imagePoints.add(list)
        }

        writeCamerasTxt(File(sparse, "cameras.txt"), camByKey.values)
        writeCamerasBin(File(sparse, "cameras.bin"), camByKey.values)
        writeImagesTxt(File(sparse, "images.txt"), frames, frameCam, imagePoints)
        writeImagesBin(File(sparse, "images.bin"), frames, frameCam, imagePoints)
        writePointsTxt(File(sparse, "points3D.txt"), pts.values)
        writePointsBin(File(sparse, "points3D.bin"), pts.values)
        writePly(File(dir, "points3D.ply"), pts.values)
        writeTransformsJson(File(dir, "transforms.json"), frames)
        writeFramesCsv(File(dir, "frames.csv"), frames)

        val allErr = pts.values.filter { it.track.isNotEmpty() }.map { it.error }.sorted()
        val summary = Summary(
            images = frames.size,
            cameras = camByKey.size,
            points = pts.size,
            medianReprojErrorPx = if (allErr.isEmpty()) Double.NaN else allErr[allErr.size / 2],
            p90ReprojErrorPx = if (allErr.isEmpty()) Double.NaN else allErr[((allErr.size - 1) * 0.9).toInt()],
            meanTrackLength = if (pts.isEmpty()) 0.0 else pts.values.sumOf { it.track.size }.toDouble() / pts.size,
        )

        val cov = recorder.coverage.fractions()
        val scanJson = LinkedHashMap<String, Any?>(meta)
        scanJson["format_version"] = 1
        scanJson["coordinate_frame"] = "ARCore world: metres, right-handed, +Y up (gravity aligned). " +
            "transforms.json uses OpenGL camera axes; COLMAP files use OpenCV camera axes."
        scanJson["scan_center"] = recorder.coverage.center?.toList()
        scanJson["num_keyframes"] = summary.images
        scanJson["num_cameras"] = summary.cameras
        scanJson["num_points"] = summary.points
        scanJson["image_width"] = frames.first().intrinsics.width
        scanJson["image_height"] = frames.first().intrinsics.height
        scanJson["capture_duration_ms"] = frames.last().tRelMs
        scanJson["blur_rejected_candidates"] = recorder.blurRejected
        scanJson["coverage"] = mapOf(
            "side_0_20deg" to cov[0], "oblique_20_45deg" to cov[1], "top_45_90deg" to cov[2], "overall" to cov[3],
            "median_camera_distance_m" to recorder.coverage.medianRadius(),
        )
        scanJson["quality"] = mapOf(
            "median_reprojection_error_px" to summary.medianReprojErrorPx,
            "p90_reprojection_error_px" to summary.p90ReprojErrorPx,
            "mean_track_length" to summary.meanTrackLength,
            "points_dropped_nonfinite" to droppedNonFinite,
            "points_dropped_reprojection_outliers" to droppedOutliers,
            "max_point_reprojection_error_px" to maxPointErrorPx,
        )
        scanJson["status"] = mapOf("captured" to true, "trained" to false, "scaled" to false, "segmented" to false)
        File(dir, "scan.json").writeText(Json.write(scanJson))
        return summary
    }

    // ------------------------------------------------------------------ COLMAP text

    private fun writeCamerasTxt(file: File, cams: Collection<Cam>) = file.bufferedWriter().use { w ->
        w.write("# Camera list with one line of data per camera:\n")
        w.write("#   CAMERA_ID, MODEL, WIDTH, HEIGHT, PARAMS[]\n")
        w.write("# Number of cameras: ${cams.size}\n")
        for (c in cams) {
            val k = c.intr
            w.write("${c.id} PINHOLE ${k.width} ${k.height} ${k.fx} ${k.fy} ${k.cx} ${k.cy}\n")
        }
    }

    private fun writeImagesTxt(
        file: File, frames: List<KeyframeRecord>, cams: List<Cam>, imagePoints: List<List<Pair<Observation, Pt>>>,
    ) = file.bufferedWriter().use { w ->
        w.write("# Image list with two lines of data per image:\n")
        w.write("#   IMAGE_ID, QW, QX, QY, QZ, TX, TY, TZ, CAMERA_ID, NAME\n")
        w.write("#   POINTS2D[] as (X, Y, POINT3D_ID)\n")
        w.write("# Number of images: ${frames.size}\n")
        for ((i, f) in frames.withIndex()) {
            val w2c = f.w2cCv
            val q = Mat4.rotationToQuatWxyz(w2c)
            val t = w2c.translation()
            w.write("${i + 1} ${q[0]} ${q[1]} ${q[2]} ${q[3]} ${t[0]} ${t[1]} ${t[2]} ${cams[i].id} ${f.imageName}\n")
            w.write(imagePoints[i].joinToString(" ") { (o, p) -> "${o.u} ${o.v} ${p.colmapId}" })
            w.write("\n")
        }
    }

    private fun writePointsTxt(file: File, pts: Collection<Pt>) = file.bufferedWriter().use { w ->
        w.write("# 3D point list with one line of data per point:\n")
        w.write("#   POINT3D_ID, X, Y, Z, R, G, B, ERROR, TRACK[] as (IMAGE_ID, POINT2D_IDX)\n")
        w.write("# Number of points: ${pts.size}\n")
        for (p in pts) {
            val c = p.e.rgb()
            w.write("${p.colmapId} ${p.e.x} ${p.e.y} ${p.e.z} ${c[0]} ${c[1]} ${c[2]} ${p.error}")
            for (t in p.track) w.write(" ${t[0]} ${t[1]}")
            w.write("\n")
        }
    }

    // ------------------------------------------------------------------ COLMAP binary (little endian)

    private class LeOut(os: OutputStream) : AutoCloseable {
        private val out = BufferedOutputStream(os, 1 shl 16)
        fun u8(v: Int) = out.write(v and 0xFF)
        fun i32(v: Int) { for (s in 0 until 32 step 8) out.write((v ushr s) and 0xFF) }
        fun i64(v: Long) { for (s in 0 until 64 step 8) out.write(((v ushr s) and 0xFF).toInt()) }
        fun f64(v: Double) = i64(java.lang.Double.doubleToRawLongBits(v))
        fun cstr(s: String) { out.write(s.toByteArray(Charsets.UTF_8)); out.write(0) }
        override fun close() = out.close()
    }

    private const val PINHOLE_MODEL_ID = 1

    private fun writeCamerasBin(file: File, cams: Collection<Cam>) = LeOut(FileOutputStream(file)).use { o ->
        o.i64(cams.size.toLong())
        for (c in cams) {
            o.i32(c.id); o.i32(PINHOLE_MODEL_ID); o.i64(c.intr.width.toLong()); o.i64(c.intr.height.toLong())
            o.f64(c.intr.fx); o.f64(c.intr.fy); o.f64(c.intr.cx); o.f64(c.intr.cy)
        }
    }

    private fun writeImagesBin(
        file: File, frames: List<KeyframeRecord>, cams: List<Cam>, imagePoints: List<List<Pair<Observation, Pt>>>,
    ) = LeOut(FileOutputStream(file)).use { o ->
        o.i64(frames.size.toLong())
        for ((i, f) in frames.withIndex()) {
            val w2c = f.w2cCv
            val q = Mat4.rotationToQuatWxyz(w2c)
            val t = w2c.translation()
            o.i32(i + 1)
            q.forEach { o.f64(it) }
            t.forEach { o.f64(it) }
            o.i32(cams[i].id)
            o.cstr(f.imageName)
            o.i64(imagePoints[i].size.toLong())
            for ((obs, p) in imagePoints[i]) { o.f64(obs.u); o.f64(obs.v); o.i64(p.colmapId) }
        }
    }

    private fun writePointsBin(file: File, pts: Collection<Pt>) = LeOut(FileOutputStream(file)).use { o ->
        o.i64(pts.size.toLong())
        for (p in pts) {
            val c = p.e.rgb()
            o.i64(p.colmapId); o.f64(p.e.x); o.f64(p.e.y); o.f64(p.e.z)
            o.u8(c[0]); o.u8(c[1]); o.u8(c[2])
            o.f64(p.error)
            o.i64(p.track.size.toLong())
            for (t in p.track) { o.i32(t[0]); o.i32(t[1]) }
        }
    }

    // ------------------------------------------------------------------ PLY / Nerfstudio / CSV

    private fun writePly(file: File, pts: Collection<Pt>) = file.bufferedWriter().use { w ->
        w.write("ply\nformat ascii 1.0\ncomment SasyaMetric ARCore feature points (metres, +Y up)\n")
        w.write("element vertex ${pts.size}\n")
        w.write("property float x\nproperty float y\nproperty float z\n")
        w.write("property uchar red\nproperty uchar green\nproperty uchar blue\nend_header\n")
        for (p in pts) {
            val c = p.e.rgb()
            w.write(String.format(Locale.US, "%.6f %.6f %.6f %d %d %d\n", p.e.x, p.e.y, p.e.z, c[0], c[1], c[2]))
        }
    }

    private fun writeTransformsJson(file: File, frames: List<KeyframeRecord>) {
        val k0 = frames.first().intrinsics
        val root = LinkedHashMap<String, Any?>()
        root["camera_model"] = "OPENCV"
        root["fl_x"] = k0.fx; root["fl_y"] = k0.fy; root["cx"] = k0.cx; root["cy"] = k0.cy
        root["w"] = k0.width; root["h"] = k0.height
        root["k1"] = 0.0; root["k2"] = 0.0; root["p1"] = 0.0; root["p2"] = 0.0
        root["ply_file_path"] = "points3D.ply"
        root["frames"] = frames.mapIndexed { i, f ->
            linkedMapOf(
                "file_path" to "images/${f.imageName}",
                "transform_matrix" to f.c2wGl.rows(),
                "fl_x" to f.intrinsics.fx, "fl_y" to f.intrinsics.fy,
                "cx" to f.intrinsics.cx, "cy" to f.intrinsics.cy,
                "w" to f.intrinsics.width, "h" to f.intrinsics.height,
                "colmap_im_id" to i + 1,
                "timestamp_ns" to f.timestampNs,
            )
        }
        file.writeText(Json.write(root))
    }

    private fun writeFramesCsv(file: File, frames: List<KeyframeRecord>) = file.bufferedWriter().use { w ->
        w.write("image_id,file,timestamp_ns,t_rel_ms,tx,ty,tz,qx,qy,qz,qw,fx,fy,cx,cy,width,height,sharpness,num_observations\n")
        for ((i, f) in frames.withIndex()) {
            val p = f.poseRaw
            val k = f.intrinsics
            w.write(
                "${i + 1},images/${f.imageName},${f.timestampNs},${f.tRelMs},${p[0]},${p[1]},${p[2]},${p[3]},${p[4]},${p[5]},${p[6]}," +
                    "${k.fx},${k.fy},${k.cx},${k.cy},${k.width},${k.height},${f.sharpness},${f.observations.size}\n",
            )
        }
    }
}
