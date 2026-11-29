package com.plantsplat.app.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.BaseColumns
import android.provider.MediaStore
import com.plantsplat.app.core.CategoryTraits
import com.plantsplat.app.core.CropBox
import com.plantsplat.app.core.CropResult
import com.plantsplat.app.core.Json
import com.plantsplat.app.core.LassoOp
import com.plantsplat.app.core.ScalePair
import com.plantsplat.app.core.Segment
import com.plantsplat.app.core.SplatSegments
import com.plantsplat.app.core.SplatCrop
import com.plantsplat.app.core.SplatModel
import com.plantsplat.app.core.SplatPly
import com.plantsplat.app.core.SplatScale
import com.plantsplat.app.core.SegmentTraits
import com.plantsplat.app.core.SplatTraits
import com.plantsplat.app.core.TraitSummary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Read-only view of one scan folder for the UI. */
class ScanInfo(val id: String, val dir: File, val meta: JSONObject?) {
    val complete: Boolean get() = meta != null
    val keyframes: Int get() = meta?.optInt("num_keyframes", 0) ?: 0
    val points: Int get() = meta?.optInt("num_points", 0) ?: 0
    val durationMs: Long get() = meta?.optLong("capture_duration_ms", 0) ?: 0
    val imageSize: String get() = meta?.let { "${it.optInt("image_width")}×${it.optInt("image_height")}" } ?: "–"
    val coverageOverall: Double get() = meta?.optJSONObject("coverage")?.optDouble("overall", 0.0) ?: 0.0
    val medianReprojPx: Double get() = meta?.optJSONObject("quality")?.optDouble("median_reprojection_error_px", Double.NaN) ?: Double.NaN
    fun status(key: String): Boolean = meta?.optJSONObject("status")?.optBoolean(key, false) ?: false
}

/** Where [ScanRepository.saveModelToDownloads] put a file: [path] as the user sees it, e.g. Download/PLY_SasyaMetric/x.ply. */
class SavedFile(val path: String, val bytes: Long)

/**
 * Scans live in app-internal storage: <filesDir>/scans/<scan_id>/ .
 * Pull them to a PC with tools/pull_scans.sh (adb run-as, debug builds) or share a ZIP from the app.
 */
class ScanRepository(context: Context) {
    private val appContext: Context = context.applicationContext
    companion object {
        const val CROP_JSON = "crop_box.json"
        const val CROP_ERROR = "crop_error.txt"
        const val SCALE_JSON = "scale.json"
        const val SEGMENTS_JSON = "segments.json"
        const val TRAITS_JSON = "traits.json"
        const val TRAITS_CSV = "traits.csv"
        const val TRAITS_CATEGORY_CSV = "traits_by_category.csv"
        /** 2: a box limits its segment (outlines act only inside it). Older segment files are rewritten. */
        const val SEGMENT_RULE_VERSION = 2
        private const val MAX_CATEGORIES = 50
    }

    val root: File = File(context.filesDir, "scans").apply { mkdirs() }

    /**
     * Trained models live outside the scan folders (Brush mounts the scan folder as its dataset, so extra PLY files
     * inside it could be picked up as initial splats on a retrain): <filesDir>/models/<scan_id>/run_<time>/.
     */
    val modelsRoot: File = File(context.filesDir, "models")

    /** Segment categories used so far, across all scans, most recent first. */
    private val categoriesFile = File(context.filesDir, "categories.json")
    private val exportDir = File(context.cacheDir, "exports")

    fun newScanDir(): File {
        val id = "scan_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(root, id).apply { File(this, "images").mkdirs() }
    }

    fun list(): List<ScanInfo> =
        root.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.name }?.map { load(it) } ?: emptyList()

    fun get(id: String): ScanInfo? = File(root, id).takeIf { it.isDirectory }?.let { load(it) }

    private fun load(dir: File): ScanInfo {
        val f = File(dir, "scan.json")
        val json = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull() else null
        return ScanInfo(dir.name, dir, json)
    }

    fun delete(id: String): Boolean {
        File(modelsRoot, id).deleteRecursively()
        return File(root, id).deleteRecursively()
    }

    /** A fresh, empty output folder for one training run. */
    fun newModelRunDir(id: String): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(File(modelsRoot, id), "run_$stamp").apply { mkdirs() }
    }

    /** Folder of the committed model (the newest run with a train.json), or null. */
    private fun modelRunDir(id: String): File? = File(modelsRoot, id).listFiles()
        ?.filter { File(it, "train.json").isFile }
        ?.maxByOrNull { it.name }

    /**
     * train.json of the committed model plus "model_path"/"model_bytes", and, if the model has been cropped,
     * "crop" (crop_box.json), "crop_path" and "crop_bytes"; "crop_error" if the last crop attempt failed.
     * Null if the scan has no trained model.
     */
    fun modelInfo(id: String): JSONObject? {
        val run = modelRunDir(id) ?: return null
        val info = runCatching { JSONObject(File(run, "train.json").readText()) }.getOrNull() ?: return null
        val ply = File(run, info.optString("model_file"))
        if (!ply.isFile) return null
        info.put("model_path", ply.absolutePath).put("model_bytes", ply.length())
        val cropJson = File(run, CROP_JSON)
        if (cropJson.isFile) {
            runCatching { JSONObject(cropJson.readText()) }.getOrNull()?.let { crop ->
                val cropPly = File(run, crop.optString("cropped_model"))
                if (cropPly.isFile) {
                    info.put("crop", crop).put("crop_path", cropPly.absolutePath).put("crop_bytes", cropPly.length())
                }
            }
        }
        File(run, CROP_ERROR).takeIf { it.isFile }?.let { info.put("crop_error", it.readText()) }
        File(run, SCALE_JSON).takeIf { it.isFile }?.let { f ->
            runCatching { JSONObject(f.readText()) }.getOrNull()?.let { info.put("scale", it) }
        }
        File(run, SEGMENTS_JSON).takeIf { it.isFile }?.let { f ->
            runCatching { JSONObject(f.readText()) }.getOrNull()?.let { info.put("segments", it) }
        }
        File(run, TRAITS_JSON).takeIf { it.isFile }?.let { f ->
            runCatching { JSONObject(f.readText()) }.getOrNull()?.let { info.put("traits", it) }
        }
        return info
    }

    /** The focus point of a scan (scan.json "scan_center": where the capture was aimed), or null. */
    fun focusPoint(id: String): DoubleArray? = runCatching {
        val c = JSONObject(File(File(root, id), "scan.json").readText()).getJSONArray("scan_center")
        doubleArrayOf(c.getDouble(0), c.getDouble(1), c.getDouble(2))
    }.getOrNull()

    /** The full (uncropped) model file of the committed model, or null. */
    fun modelFile(id: String): File? {
        val run = modelRunDir(id) ?: return null
        val train = runCatching { JSONObject(File(run, "train.json").readText()) }.getOrNull() ?: return null
        return File(run, train.optString("model_file")).takeIf { it.isFile }
    }

    /** The box of the current crop (crop_box.json), or null if the model has not been cropped. */
    fun cropBox(id: String): CropBox? {
        val run = modelRunDir(id) ?: return null
        return runCatching {
            val b = JSONObject(File(run, CROP_JSON).readText()).getJSONObject("box")
            val c = b.getJSONArray("center"); val sz = b.getJSONArray("size")
            CropBox(
                doubleArrayOf(c.getDouble(0), c.getDouble(1), c.getDouble(2)),
                doubleArrayOf(sz.getDouble(0), sz.getDouble(1), sz.getDouble(2)),
                b.optDouble("yaw_deg", 0.0),
            )
        }.getOrNull()
    }

    /**
     * Crops the committed model to [box], or by default to a 500 mm cube centred on the focus point. Writes
     * <model>_crop.ply and crop_box.json next to the model (the full model is kept) and records the crop in
     * scan.json. [source] is SplatCrop.SOURCE_DEFAULT / SOURCE_MANUAL / SOURCE_FIT. Blocking (about a second on the
     * phone) - call from a background thread. On failure the reason is saved as crop_error.txt (shown on the scan
     * screen) and the exception is rethrown.
     */
    @Synchronized
    fun cropModel(id: String, box: CropBox? = null, source: String = SplatCrop.SOURCE_DEFAULT): CropResult {
        val run = modelRunDir(id) ?: throw IllegalStateException("$id has no trained model")
        val errorFile = File(run, CROP_ERROR)
        try {
            val model = modelFile(id) ?: throw IllegalStateException("model file of $id is missing")
            val focus = focusPoint(id)
            val useBox = box ?: SplatCrop.defaultBox(focus ?: throw IllegalStateException("scan.json has no scan_center"))
            val out = File(run, model.nameWithoutExtension + "_crop.ply")
            val result = SplatCrop.cropFile(model, out, useBox, if (box == null) SplatCrop.SOURCE_DEFAULT else source, focus)
            File(run, CROP_JSON).writeText(Json.write(result.toMap()))
            errorFile.delete()
            // a scale applied earlier carries over to the new crop
            scaleInfo(id)?.let { old ->
                runCatching {
                    val p = old.getJSONArray("pivot")
                    writeScaled(id, run, out, old.getDouble("scale"), doubleArrayOf(p.getDouble(0), p.getDouble(1), p.getDouble(2)), old)
                }.onFailure { android.util.Log.w("ScanRepository", "Could not re-apply the scale to the new crop", it) }
            }
            val metaFile = File(File(root, id), "scan.json")
            val meta = JSONObject(metaFile.readText())
            val status = meta.optJSONObject("status") ?: JSONObject()
            status.put("cropped", true)
            meta.put("status", status)
            meta.put("crop", JSONObject(Json.write(result.toMap())).put("model_dir", "models/$id/${run.name}"))
            metaFile.writeText(meta.toString(2))
            regenerateSegments(id)
            return result
        } catch (e: Exception) {
            runCatching { errorFile.writeText(e.message ?: e.toString()) }
            throw e
        }
    }

    /** The model to view and pick on: the cropped model if there is one, else the full model (ARCore frame). */
    fun viewerModelFile(id: String): File? {
        val run = modelRunDir(id) ?: return null
        val crop = runCatching { JSONObject(File(run, CROP_JSON).readText()).getString("cropped_model") }.getOrNull()
        return crop?.let { File(run, it) }?.takeIf { it.isFile } ?: modelFile(id)
    }

    /** The scaled model (scale.json "scaled_model": the cropped model, scaled to true size), or null if not scaled. */
    fun scaledModelFile(id: String): File? {
        val run = modelRunDir(id) ?: return null
        val name = scaleInfo(id)?.optString("scaled_model")?.takeIf { it.isNotEmpty() } ?: return null
        return File(run, name).takeIf { it.isFile }
    }

    /**
     * Save 3D model: copies the cropped and scaled model to the phone's public Download/[folder]/ as
     * <scan_id>_<model>.ply (e.g. scan_20261123_225517_splat_6000_crop_scaled.ply), where file managers, AnExplorer,
     * Drive and other apps can open it. Saving the same scan again replaces the earlier copy instead of adding
     * "(1)" copies. Uses MediaStore, so no storage permission is needed (Android 10+). The copy stays when the app is
     * uninstalled; after a reinstall Android no longer counts it as this app's, and a new save gets a "(1)" name.
     * Blocking: call from a background thread.
     */
    fun saveModelToDownloads(id: String, folder: String): SavedFile {
        val src = scaledModelFile(id) ?: throw IllegalStateException("Crop and scale the model first")
        val name = "${id}_${src.name}"
        val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$folder/"
        val resolver = appContext.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        // an earlier copy saved by this app (the query only sees this app's own downloads) is overwritten
        val existing = resolver.query(
            collection, arrayOf(BaseColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(relPath, name), null,
        )?.use { c -> if (c.moveToFirst()) ContentUris.withAppendedId(collection, c.getLong(0)) else null }
        val uri = existing ?: resolver.insert(
            collection,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream") // keeps the .ply name as given
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            },
        ) ?: throw IOException("Android did not create $relPath$name")
        try {
            if (existing != null) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }, null, null)
            }
            val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("cannot write $relPath$name")
            out.use { o -> src.inputStream().use { it.copyTo(o, 1 shl 16) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            if (existing == null) runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        // Android may have changed the name (e.g. "(1)" when a file of that name belongs to an earlier install)
        val finalName = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: name
        return SavedFile(relPath + finalName, src.length())
    }

    /** scale.json of the committed model, or null if no scale has been applied. */
    fun scaleInfo(id: String): JSONObject? {
        val f = modelRunDir(id)?.let { File(it, SCALE_JSON) }?.takeIf { it.isFile } ?: return null
        return runCatching { JSONObject(f.readText()) }.getOrNull()
    }

    /**
     * Applies the mean scale factor of [pairs] (real / model distance): writes <viewer model>_scaled.ply with
     * p' = s (p - focus point) - true scale, metres, origin at the focus point, axes as ARCore (+Y up) - plus
     * scale.json, and records it in scan.json. Blocking; call from a background thread.
     */
    @Synchronized
    fun applyScale(id: String, pairs: List<ScalePair>): JSONObject {
        require(pairs.isNotEmpty()) { "add at least one reference distance" }
        val run = modelRunDir(id) ?: throw IllegalStateException("$id has no trained model")
        val src = viewerModelFile(id) ?: throw IllegalStateException("model file of $id is missing")
        val pivot = focusPoint(id) ?: doubleArrayOf(
            (pairs[0].a[0] + pairs[0].b[0]) / 2, (pairs[0].a[1] + pairs[0].b[1]) / 2, (pairs[0].a[2] + pairs[0].b[2]) / 2,
        )
        val s = SplatScale.combined(pairs)
        val warnings = ArrayList<String>()
        if (SplatScale.unusual(s)) {
            warnings += String.format(
                Locale.US, "Scale factor x%.3f is outside %.2f-%.2f: check the picked points and the distance",
                s, SplatScale.USUAL_LOW, SplatScale.USUAL_HIGH,
            )
        }
        val spread = SplatScale.spreadPercent(pairs)
        if (spread > 3.0) warnings += String.format(Locale.US, "The references disagree by %.1f %%: re-pick the points", spread)
        val info = JSONObject(Json.write(linkedMapOf(
            "scale" to s,
            "references" to pairs.map { it.toMap() },
            "spread_percent" to spread,
            "pivot" to pivot.toList(),
            "frame" to "Scaled model: metres, origin at the focus point (scan_center), axes = ARCore world (+Y up = gravity). " +
                "p_scaled = scale * (p_arcore - pivot). Picked points in 'references' are in the ARCore frame.",
            "transform_row_major" to SplatScale.matrix(s, pivot),
            "applied_at" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()),
            "warnings" to warnings,
        )))
        val written = writeScaled(id, run, src, s, pivot, info)
        regenerateSegments(id)
        return written
    }

    /** Writes the scaled copy of [src] and scale.json (from [info] + file names), and updates scan.json. */
    private fun writeScaled(id: String, run: File, src: File, s: Double, pivot: DoubleArray, info: JSONObject): JSONObject {
        val dst = File(run, src.nameWithoutExtension + "_scaled.ply")
        run.listFiles { f -> f.name.endsWith("_scaled.ply") && f != dst }?.forEach { it.delete() }
        SplatPly.open(src).writeScaled(
            dst, s, pivot,
            listOf(String.format(Locale.US, "Rescaled by SasyaMetric: scale %.6f about the focus point %s; origin = focus point, metres, +Y up", s, pivot.toList())),
        )
        info.put("source_model", src.name).put("scaled_model", dst.name)
        File(run, SCALE_JSON).writeText(info.toString(2))
        val metaFile = File(File(root, id), "scan.json")
        if (metaFile.isFile) {
            val meta = JSONObject(metaFile.readText())
            val status = meta.optJSONObject("status") ?: JSONObject()
            status.put("scaled", true)
            meta.put("status", status)
            meta.put("scale", JSONObject(info.toString()).put("model_dir", "models/$id/${run.name}"))
            metaFile.writeText(meta.toString(2))
        }
        return info
    }

    // ------------------------------------------------------------------------------------------------ segments

    fun categories(): List<String> = runCatching {
        val a = JSONArray(categoriesFile.readText())
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    /** Puts [name] first in the category list (case-insensitive, no duplicates). */
    @Synchronized
    fun rememberCategory(name: String) {
        val list = listOf(name) + categories().filterNot { it.equals(name, ignoreCase = true) }
        categoriesFile.writeText(JSONArray(list.take(MAX_CATEGORIES)).toString())
    }

    /** The scan's segments (segments.json), in creation order; empty if none. */
    fun segments(id: String): List<Segment> {
        val run = modelRunDir(id) ?: return emptyList()
        val f = File(run, SEGMENTS_JSON).takeIf { it.isFile } ?: return emptyList()
        return runCatching {
            val a = JSONObject(f.readText()).getJSONArray("segments")
            (0 until a.length()).map { k ->
                val o = a.getJSONObject(k)
                val box = o.optJSONObject("box")?.let { b ->
                    val c = b.getJSONArray("center"); val sz = b.getJSONArray("size")
                    CropBox(
                        doubleArrayOf(c.getDouble(0), c.getDouble(1), c.getDouble(2)),
                        doubleArrayOf(sz.getDouble(0), sz.getDouble(1), sz.getDouble(2)),
                        b.optDouble("yaw_deg", 0.0),
                    )
                }
                val ops = o.optJSONArray("lasso")
                Segment(
                    o.getInt("id"), o.getString("category"), o.getInt("number"),
                    android.graphics.Color.parseColor(o.getString("color")),
                    box,
                    if (ops == null) emptyList() else (0 until ops.length()).map { j -> lassoFrom(ops.getJSONObject(j)) },
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun lassoFrom(o: JSONObject): LassoOp {
        val rows = o.getJSONArray("view_row_major")
        val view = DoubleArray(16) { rows.getJSONArray(it / 4).getDouble(it % 4) }
        val pts = o.getJSONArray("polygon_px")
        val poly = FloatArray(2 * pts.length()) { pts.getJSONArray(it / 2).getDouble(it % 2).toFloat() }
        return LassoOp(
            LassoOp.modeOf(o.getString("mode")), view, o.getDouble("focal_px"), o.getInt("width"), o.getInt("height"), poly,
        )
    }

    /** segments.json of the committed model, or null. */
    fun segmentInfo(id: String): JSONObject? {
        val f = modelRunDir(id)?.let { File(it, SEGMENTS_JSON) }?.takeIf { it.isFile } ?: return null
        return runCatching { JSONObject(f.readText()) }.getOrNull()
    }

    /**
     * Saves [segments]: assigns every splat of the cropped model (the frame of the boxes and lassos) to the newest
     * segment whose selection contains it, writes one PLY per segment from the scaled model (or the cropped model if
     * not scaled yet), and records everything in segments.json and scan.json. Blocking; call from a background thread.
     */
    @Synchronized
    fun saveSegments(id: String, segments: List<Segment>): JSONObject {
        val run = modelRunDir(id) ?: throw IllegalStateException("$id has no trained model")
        val boxFrame = viewerModelFile(id) ?: throw IllegalStateException("model file of $id is missing")
        val scale = scaleInfo(id)
        val scaled = scale?.optString("scaled_model")?.takeIf { it.isNotEmpty() }?.let { File(run, it) }?.takeIf { it.isFile }
        val source = scaled ?: boxFrame
        val ply = SplatPly.open(boxFrame)
        val labels = SplatSegments.assignSegments(ply.positions(), segments)
        val logit = ply.floats("opacity")
        val counts = SplatSegments.counts(labels, segments.size)
        val opaque = IntArray(segments.size)
        for (i in labels.indices) if (labels[i] >= 0 && logit[i] > 0f) opaque[labels[i]]++
        run.listFiles { f -> f.name.startsWith("seg_") && f.name.endsWith(".ply") }?.forEach { it.delete() }
        clearTraits(run) // measured on the old segments
        val files = if (segments.isEmpty()) emptyList() else SplatSegments.writeFiles(source, labels, segments, run)
        val text = Json.write(linkedMapOf(
            "rule" to "Each splat belongs to the newest segment (last in the list) whose selection contains its centre. " +
                "Selection: inside the box (if any), then each lasso step in order - add: inside the outline is added; " +
                "remove: inside the outline is taken out; keep_inside: outside the outline is dropped. A box limits its " +
                "segment: outlines only act inside it.",
            "rule_version" to SEGMENT_RULE_VERSION,
            "boxes_frame" to "ARCore world: metres, +Y up (same frame as the crop box). Box axes: x', z' = world X, Z rotated by yaw_deg about +Y.",
            "lasso_frame" to "view_row_major: ARCore world -> camera (OpenGL camera, looks down -Z). A point (x, y, z) in " +
                "camera coordinates (z < 0) is at pixel (width/2 + focal_px*x/-z, height/2 - focal_px*y/-z), y down; it is " +
                "inside if that pixel is inside polygon_px (even-odd rule), at any depth.",
            "files_frame" to if (scaled != null) {
                "Scaled model: metres (true scale), origin at the focus point, +Y up"
            } else "ARCore world, not scaled yet (apply a scale for real units)",
            "scale" to scale?.optDouble("scale"),
            "labelled_model" to boxFrame.name,
            "source_model" to source.name,
            "splats_total" to labels.size,
            "splats_assigned" to counts.sum(),
            "segments" to segments.mapIndexed { k, seg ->
                seg.toMap() + mapOf("splats" to counts[k], "opaque_splats" to opaque[k], "file" to files[k].name)
            },
            "saved_at" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()),
        ))
        // written as is (not through org.json) so outlines stay one [x, y] pair per line
        File(run, SEGMENTS_JSON).writeText(text)
        val info = JSONObject(text)
        val metaFile = File(File(root, id), "scan.json")
        if (metaFile.isFile) {
            val meta = JSONObject(metaFile.readText())
            val status = meta.optJSONObject("status") ?: JSONObject()
            status.put("segmented", segments.isNotEmpty())
            status.put("measured", false)
            meta.put("status", status)
            meta.remove("traits")
            meta.put("segments", JSONArray(segments.mapIndexed { k, seg ->
                JSONObject().put("name", seg.name).put("category", seg.category).put("kind", seg.kind)
                    .put("splats", counts[k]).put("file", files[k].name)
            }))
            metaFile.writeText(meta.toString(2))
        }
        return info
    }

    // ------------------------------------------------------------------------------------------------- traits

    private fun clearTraits(run: File) {
        File(run, TRAITS_JSON).delete()
        File(run, TRAITS_CSV).delete()
        File(run, TRAITS_CATEGORY_CSV).delete()
        run.listFiles { f -> f.name.startsWith("mesh_") && f.name.endsWith(".ply") }?.forEach { it.delete() }
    }

    /** traits.json of the committed model, or null if the segments have not been measured (since their last change). */
    fun traitsInfo(id: String): JSONObject? {
        val f = modelRunDir(id)?.let { File(it, TRAITS_JSON) }?.takeIf { it.isFile } ?: return null
        return runCatching { JSONObject(f.readText()) }.getOrNull()
    }

    /**
     * Phase 5: measures height, volume, surface area, convex hull and one-sided leaf area of every segment (see
     * [SplatTraits]) and sums them per category ([TraitSummary]); writes traits.json, traits.csv,
     * traits_by_category.csv and one surface mesh PLY per segment (mesh_NN_<name>.ply) into the model folder. Values
     * are in cm, cm2 and cm3 (real units once the model is scaled). Blocking; call from a background thread.
     *
     * @param onProgress (segment index, number of segments, segment name) before each segment
     */
    @Synchronized
    fun measureTraits(id: String, voxelMm: Double, onProgress: (Int, Int, String) -> Unit = { _, _, _ -> }): JSONObject {
        val run = modelRunDir(id) ?: throw IllegalStateException("$id has no trained model")
        var seg = segmentInfo(id) ?: throw IllegalStateException("there are no segments yet")
        if (seg.optInt("rule_version", 1) < SEGMENT_RULE_VERSION) {
            saveSegments(id, segments(id)) // segment files from an older rule: rewrite them first
            seg = segmentInfo(id) ?: throw IllegalStateException("could not update the segments")
        }
        val list = seg.optJSONArray("segments") ?: JSONArray()
        if (list.length() == 0) throw IllegalStateException("there are no segments yet")
        clearTraits(run)
        val scale = scaleInfo(id)
        val scaled = seg.optString("source_model") == scale?.optString("scaled_model")
        val rows = ArrayList<Map<String, Any?>>()
        for (k in 0 until list.length()) {
            val o = list.getJSONObject(k)
            val name = o.optString("name")
            onProgress(k, list.length(), name)
            val file = File(run, o.optString("file"))
            val ply = SplatPly.open(file)
            val r = SplatTraits.measure(SplatModel.from(ply), SplatModel.flatCovariances(ply), voxelMm / 1000.0)
            val mesh = File(run, "mesh_" + file.name.removePrefix("seg_"))
            SplatTraits.writeMeshPly(mesh, r.mesh, listOf("SasyaMetric surface of $name (Phase 5, ${String.format(Locale.US, "%.2f", r.voxelM * 1000)} mm grid)"))
            fun cm(v: Double) = Math.round(v * 100 * 1000) / 1000.0
            fun cm2(v: Double) = Math.round(v * 1e4 * 100) / 100.0
            fun cm3(v: Double) = Math.round(v * 1e6 * 100) / 100.0
            rows += linkedMapOf(
                "id" to o.optInt("id"), "name" to name, "category" to o.optString("category"),
                "number" to o.optInt("number"), "kind" to o.optString("kind", "box"), "color" to o.optString("color"),
                "height_cm" to cm(r.heightM),
                "volume_cm3" to cm3(r.volumeM3),
                "surface_area_cm2" to cm2(r.areaM2),
                "hull_volume_cm3" to r.hullVolumeM3?.let { cm3(it) },
                "hull_area_cm2" to r.hullAreaM2?.let { cm2(it) },
                "thin" to r.thin,
                "leaf_area_one_side_cm2" to cm2(r.leafAreaOneSideM2),
                "voxel_volume_cm3" to cm3(r.voxelVolumeM3),
                "surface_height_cm" to cm(r.surfaceHeightM),
                "bottom_y_cm" to cm(r.bottomY), "top_y_cm" to cm(r.topY),
                "voxel_mm" to Math.round(r.voxelM * 1e5) / 100.0,
                "splats" to r.splats, "shape_splats" to r.shapeSplats,
                "fragments_removed_percent" to Math.round(r.removedPercent * 100) / 100.0,
                "hollow_voxels_filled" to r.filledVoxels,
                "vertices" to r.mesh.vertexCount, "triangles" to r.mesh.triangleCount,
                "seconds" to r.millis / 1000.0,
                "file" to file.name, "mesh_file" to mesh.name,
            )
        }
        onProgress(list.length(), list.length(), "")
        val categories = TraitSummary.byCategory(rows.map { r ->
            SegmentTraits(
                r["name"] as String, r["category"] as String, r["height_cm"] as Double, r["volume_cm3"] as Double,
                r["surface_area_cm2"] as Double, r["hull_volume_cm3"] as Double?, r["hull_area_cm2"] as Double?,
                r["leaf_area_one_side_cm2"] as Double,
            )
        })
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date())
        val text = Json.write(linkedMapOf(
            "units" to linkedMapOf("height" to "cm", "volume" to "cm3", "area" to "cm2"),
            "scaled" to scaled,
            "scale" to scale?.optDouble("scale"),
            "note" to if (scaled) "Real units (scaled model)." else "NOT SCALED: model units, not real centimetres.",
            "voxel_mm" to voxelMm,
            "method" to linkedMapOf(
                "surface" to "Opacity field of the segment's splats (each flattened to a disk, widened by half a voxel), " +
                    "surface at ${SplatTraits.ISO_OPACITY} opacity; fragments under ${SplatTraits.FRAGMENT_FRACTION * 100} % " +
                    "dropped; closed hollows filled, the underside closed by the ground plane " +
                    "${SplatTraits.GROUND_SEAL_M * 1000} mm above the lowest point; surface nets mesh.",
                "height" to "Vertical extent (+Y up, gravity) of the centres of the splats that form the surface.",
                "volume" to "Volume enclosed by the surface (divergence theorem). For thin parts (leaves) it is about " +
                    "area x grid size and not a plant volume: use hull_volume_cm3 (convex hull, canopy volume).",
                "surface_area" to "Area of the surface. A thin leaf is wrapped on both sides: leaf_area_one_side_cm2 = " +
                    "surface_area_cm2 / 2 (includes the leaf rims), given for every segment, meaningful when thin = true.",
                "thin" to "volume / (area x voxel) < ${SplatTraits.THIN_RATIO}: mostly thin sheets.",
            ),
            "segments_saved_at" to seg.optString("saved_at"),
            "measured_at" to now,
            "segments" to rows,
            "categories_note" to "Per category: height = mean (min, max) of its segments; the other traits are totals " +
                "(hull totals = sum of each segment's own convex hull).",
            "categories" to categories.map { it.toMap() },
        ))
        File(run, TRAITS_JSON).writeText(text)
        val cols = listOf(
            "name", "category", "number", "kind", "height_cm", "volume_cm3", "surface_area_cm2", "hull_volume_cm3",
            "hull_area_cm2", "leaf_area_one_side_cm2", "thin", "voxel_volume_cm3", "voxel_mm", "splats", "file", "mesh_file",
        )
        File(run, TRAITS_CSV).writeText(buildString {
            append("scan_id,scaled,").append(cols.joinToString(",")).append('\n')
            for (r in rows) {
                append(id).append(',').append(scaled).append(',')
                append(cols.joinToString(",") { c -> csv(r[c]) }).append('\n')
            }
        })
        File(run, TRAITS_CATEGORY_CSV).writeText(buildString {
            append("scan_id,scaled,").append(CategoryTraits.CSV_COLUMNS.joinToString(",")).append('\n')
            for (c in categories) {
                val m = c.toMap()
                append(id).append(',').append(scaled).append(',')
                append(CategoryTraits.CSV_COLUMNS.joinToString(",") { k -> csv(m[k]) }).append('\n')
            }
        })
        val metaFile = File(File(root, id), "scan.json")
        if (metaFile.isFile) {
            val meta = JSONObject(metaFile.readText())
            val status = meta.optJSONObject("status") ?: JSONObject()
            status.put("measured", true)
            meta.put("status", status)
            meta.put("traits", JSONArray(rows.map { r ->
                JSONObject().put("name", r["name"]).put("height_cm", r["height_cm"])
                    .put("volume_cm3", r["volume_cm3"]).put("surface_area_cm2", r["surface_area_cm2"])
            }))
            metaFile.writeText(meta.toString(2))
        }
        return JSONObject(text)
    }

    private fun csv(v: Any?): String {
        val t = v?.toString() ?: ""
        return if (t.any { it == ',' || it == '"' || it == '\n' }) "\"" + t.replace("\"", "\"\"") + "\"" else t
    }

    /** Rewrites the segment files after the crop or the scale changed (the boxes stay as they are). */
    private fun regenerateSegments(id: String) {
        val run = modelRunDir(id) ?: return
        if (!File(run, SEGMENTS_JSON).isFile) return
        runCatching { saveSegments(id, segments(id)) }
            .onFailure { android.util.Log.w("ScanRepository", "Could not update the segment files", it) }
    }

    /** Keeps [runDir] as the scan's model (older runs are deleted) and records it in scan.json. */
    @Synchronized
    fun commitModelRun(id: String, runDir: File, info: JSONObject) {
        File(modelsRoot, id).listFiles()?.filter { it.isDirectory && it != runDir }?.forEach { it.deleteRecursively() }
        val meta = File(File(root, id), "scan.json")
        if (meta.isFile) {
            val json = JSONObject(meta.readText())
            val status = json.optJSONObject("status") ?: JSONObject()
            status.put("trained", true)
            status.put("cropped", false) // a new model replaces any earlier crop and scale
            status.put("scaled", false)
            status.put("segmented", false)
            status.put("measured", false)
            json.put("status", status)
            json.remove("crop")
            json.remove("scale")
            json.remove("segments")
            json.remove("traits")
            json.put("training", JSONObject(info.toString()).put("model_dir", "models/$id/${runDir.name}"))
            meta.writeText(json.toString(2))
        }
    }

    /** Number of scans and the bytes used by all scans and models. */
    fun storageSummary(): Pair<Int, Long> {
        val bytes = listOf(root, modelsRoot).sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        return (root.listFiles()?.count { it.isDirectory } ?: 0) to bytes
    }

    fun sizeBytes(id: String): Long = File(root, id).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /**
     * Zips the results of a scan's current model into the cache, for sharing: everything in the model folder
     * (trained, cropped and scaled models, crop / scale / segment settings, segment PLYs, surface meshes,
     * traits.json, traits.csv, traits_by_category.csv) plus scan.json. Lets Play users get results off the phone
     * without adb. Blocking — call from Dispatchers.IO.
     */
    fun exportResultsZip(id: String): File {
        val run = modelRunDir(id) ?: throw IllegalStateException("$id has no trained model yet")
        exportDir.mkdirs()
        exportDir.listFiles()?.forEach { it.delete() }
        val out = File(exportDir, "${id}_results.zip")
        val base = "${id}_results/"
        ZipOutputStream(FileOutputStream(out).buffered(1 shl 16)).use { zip ->
            zip.setLevel(Deflater.DEFAULT_COMPRESSION) // PLY and CSV compress well
            File(File(root, id), "scan.json").takeIf { it.isFile }?.let { zipFile(zip, it, base + "scan.json") }
            run.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }.sortedBy { it.path }.forEach { f ->
                zipFile(zip, f, base + f.relativeTo(run).invariantSeparatorsPath)
            }
        }
        return out
    }

    private fun zipFile(zip: ZipOutputStream, f: File, name: String) {
        zip.putNextEntry(ZipEntry(name))
        f.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    /** Zips a scan into the cache (shared through FileProvider). Blocking — call from Dispatchers.IO. */
    fun exportZip(id: String): File {
        val src = File(root, id)
        exportDir.mkdirs()
        exportDir.listFiles()?.forEach { it.delete() }
        val out = File(exportDir, "$id.zip")
        ZipOutputStream(FileOutputStream(out).buffered(1 shl 16)).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED) // JPEGs barely compress; favour speed
            src.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }.forEach { f ->
                zip.putNextEntry(ZipEntry("$id/" + f.relativeTo(src).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return out
    }
}
