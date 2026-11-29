package com.plantsplat.app.core

import java.io.File

/**
 * A lasso drawn on the 3D view, stored with the camera it was drawn from so that it can be re-applied to any model
 * in the same (ARCore) frame. A splat is "inside" if its centre projects inside the outline - at any depth.
 *
 * @property view    world -> camera, row-major 4x4 (OpenGL camera: looks down -Z)
 * @property polygon outline in screen pixels (x right, y down), x0 y0 x1 y1 ...
 */
class LassoOp(
    val mode: Mode,
    val view: DoubleArray,
    val focalPx: Double,
    val width: Int,
    val height: Int,
    val polygon: FloatArray,
) {
    enum class Mode(val key: String) { ADD("add"), REMOVE("remove"), KEEP_INSIDE("keep_inside") }

    private val minX = polygon.filterIndexed { i, _ -> i % 2 == 0 }.minOrNull() ?: 0f
    private val maxX = polygon.filterIndexed { i, _ -> i % 2 == 0 }.maxOrNull() ?: 0f
    private val minY = polygon.filterIndexed { i, _ -> i % 2 == 1 }.minOrNull() ?: 0f
    private val maxY = polygon.filterIndexed { i, _ -> i % 2 == 1 }.maxOrNull() ?: 0f

    /** True if world point (x, y, z) is in front of the camera and projects inside the outline. */
    fun contains(x: Double, y: Double, z: Double): Boolean {
        val v = view
        val cz = v[8] * x + v[9] * y + v[10] * z + v[11]
        if (cz > -1e-6) return false
        val cx = v[0] * x + v[1] * y + v[2] * z + v[3]
        val cy = v[4] * x + v[5] * y + v[6] * z + v[7]
        val px = (width / 2.0 + focalPx * cx / -cz).toFloat()
        val py = (height / 2.0 - focalPx * cy / -cz).toFloat()
        if (px < minX || px > maxX || py < minY || py > maxY) return false
        return insidePolygon(px, py, polygon)
    }

    /** View matrix as 4 rows, outline as [x, y] pairs; full precision so a reloaded outline selects the same splats. */
    fun toMap(): Map<String, Any> = linkedMapOf(
        "mode" to mode.key,
        "view_row_major" to (0 until 4).map { r -> (0 until 4).map { c -> view[4 * r + c] } },
        "focal_px" to focalPx, "width" to width, "height" to height,
        "polygon_px" to (0 until polygon.size / 2).map { k -> listOf(polygon[2 * k], polygon[2 * k + 1]) },
    )

    companion object {
        fun modeOf(key: String): Mode = Mode.entries.firstOrNull { it.key == key } ?: Mode.ADD

        /** Even-odd rule. */
        fun insidePolygon(x: Float, y: Float, p: FloatArray): Boolean {
            val n = p.size / 2
            if (n < 3) return false
            var inside = false
            var j = n - 1
            for (i in 0 until n) {
                val xi = p[2 * i]; val yi = p[2 * i + 1]; val xj = p[2 * j]; val yj = p[2 * j + 1]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
            return inside
        }
    }
}

/**
 * One manually segmented object, with a category and a running number within that category ("Plant 2"). Its
 * selection is an optional upright box (ARCore world frame, like the crop box) refined by lasso operations in
 * order: Add puts what is inside the outline in, Remove takes it out, Keep inside drops what is outside.
 * A box limits the segment: outlines only act inside it (so an outline never pulls in the table or the background
 * behind the box); without a box, outlines alone select.
 */
data class Segment(
    val id: Int,
    val category: String,
    val number: Int,
    val color: Int,
    val box: CropBox?,
    val lasso: List<LassoOp> = emptyList(),
) {
    val name: String get() = "$category $number"

    val kind: String
        get() = when {
            box != null && lasso.isNotEmpty() -> "box+lasso"
            box != null -> "box"
            else -> "lasso"
        }

    /** True if this segment's own selection (ignoring other segments) contains the point. */
    fun selects(x: Double, y: Double, z: Double): Boolean {
        val inBox = box?.contains(x, y, z)
        if (inBox == false) return false // the box limits the segment
        var inside = inBox ?: false
        for (op in lasso) {
            when (op.mode) {
                LassoOp.Mode.ADD -> if (!inside && op.contains(x, y, z)) inside = true
                LassoOp.Mode.REMOVE -> if (inside && op.contains(x, y, z)) inside = false
                LassoOp.Mode.KEEP_INSIDE -> if (inside && !op.contains(x, y, z)) inside = false
            }
        }
        return inside
    }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "id" to id, "name" to name, "category" to category, "number" to number,
        "color" to String.format("#%06X", color and 0xFFFFFF), "kind" to kind,
        "box" to box?.toMap(), "lasso" to lasso.map { it.toMap() },
    )
}

/**
 * Manual segmentation with boxes and lassos. Every splat belongs to at most one segment: the NEWEST segment (last in
 * the list) whose selection contains the splat centre. So a large box can be made first and smaller ones "carved"
 * out of it later.
 */
object SplatSegments {
    /** Segment colours (no yellow: that is the colour of the box being edited). */
    val PALETTE = intArrayOf(
        0xFF29B6F6.toInt(), 0xFFEF5350.toInt(), 0xFF66BB6A.toInt(), 0xFFAB47BC.toInt(), 0xFFFFA726.toInt(),
        0xFF26A69A.toInt(), 0xFFEC407A.toInt(), 0xFF8D6E63.toInt(), 0xFF7E57C2.toInt(), 0xFF9CCC65.toInt(),
    )
    const val MAX_CATEGORY_LENGTH = 30

    /** For every splat (x0 y0 z0 ...), the index of the newest box containing it, or -1. */
    fun assign(pos: FloatArray, boxes: List<CropBox>): IntArray {
        val n = pos.size / 3
        val labels = IntArray(n) { -1 }
        for (i in 0 until n) {
            val x = pos[3 * i].toDouble(); val y = pos[3 * i + 1].toDouble(); val z = pos[3 * i + 2].toDouble()
            for (k in boxes.indices.reversed()) {
                if (boxes[k].contains(x, y, z)) { labels[i] = k; break }
            }
        }
        return labels
    }

    /** For every splat, the index of the newest segment whose selection (box and / or lasso) contains it, or -1. */
    fun assignSegments(pos: FloatArray, segments: List<Segment>): IntArray {
        val n = pos.size / 3
        val labels = IntArray(n) { -1 }
        for (i in 0 until n) {
            val x = pos[3 * i].toDouble(); val y = pos[3 * i + 1].toDouble(); val z = pos[3 * i + 2].toDouble()
            for (k in segments.indices.reversed()) {
                if (segments[k].selects(x, y, z)) { labels[i] = k; break }
            }
        }
        return labels
    }

    /**
     * Display colours (rgba 0..1, as in SplatModel) for the 3D view: while a segment is edited ([current] >= 0) it
     * keeps its natural colour, other segments are tinted with their colour and unassigned splats are dimmed;
     * otherwise ([current] = -1) every segment is tinted and unassigned splats keep their colour.
     */
    fun displayColors(rgba: FloatArray, labels: IntArray, current: Int, colors: List<Int>): FloatArray {
        val out = rgba.copyOf()
        for (i in labels.indices) {
            val l = labels[i]
            val o = 4 * i
            when {
                l >= 0 && l == current -> Unit
                l >= 0 -> {
                    val c = colors.getOrElse(l) { 0xFFFFFF }
                    out[o] = 0.35f * rgba[o] + 0.65f * ((c shr 16) and 0xFF) / 255f
                    out[o + 1] = 0.35f * rgba[o + 1] + 0.65f * ((c shr 8) and 0xFF) / 255f
                    out[o + 2] = 0.35f * rgba[o + 2] + 0.65f * (c and 0xFF) / 255f
                }
                current >= 0 -> for (k in 0..2) out[o + k] = 0.4f * rgba[o + k]
            }
        }
        return out
    }

    /** Area of a closed outline (x0 y0 x1 y1 ...), any orientation. */
    fun polygonArea(p: FloatArray): Double {
        val n = p.size / 2
        var a = 0.0
        for (i in 0 until n) {
            val j = (i + 1) % n
            a += p[2 * i].toDouble() * p[2 * j + 1] - p[2 * j].toDouble() * p[2 * i + 1]
        }
        return kotlin.math.abs(a) / 2
    }

    /** Number of splats per segment index (size [segments]). */
    fun counts(labels: IntArray, segments: Int): IntArray {
        val c = IntArray(segments)
        for (l in labels) if (l >= 0 && l < segments) c[l]++
        return c
    }

    /** Category name as typed, cleaned: trimmed, single spaces, letters / digits / space / - / _ only; null if empty. */
    fun cleanCategory(text: String): String? {
        val t = text.trim().replace(Regex("\\s+"), " ")
            .filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
            .take(MAX_CATEGORY_LENGTH).trim()
        return t.ifEmpty { null }
    }

    /** Next running number for [category] (1 for a new category). */
    fun nextNumber(segments: List<Segment>, category: String): Int =
        (segments.filter { it.category.equals(category, ignoreCase = true) }.maxOfOrNull { it.number } ?: 0) + 1

    fun nextId(segments: List<Segment>): Int = (segments.maxOfOrNull { it.id } ?: 0) + 1

    fun colorFor(id: Int): Int = PALETTE[(id - 1).mod(PALETTE.size)]

    /** File name of a segment's PLY, e.g. seg_01_Plant_2.ply. */
    fun fileName(index: Int, s: Segment): String =
        String.format("seg_%02d_%s.ply", index + 1, s.name.replace(Regex("[^A-Za-z0-9_-]+"), "_"))

    /**
     * Writes one PLY per segment from [source] (the scaled model, or the cropped model if not scaled - same splats in
     * the same order as the positions the [labels] were computed on). Returns the files, in segment order.
     */
    fun writeFiles(source: File, labels: IntArray, segments: List<Segment>, outDir: File): List<File> {
        val ply = SplatPly.open(source)
        require(ply.count == labels.size) { "${source.name} has ${ply.count} splats, labels ${labels.size}" }
        return segments.mapIndexed { k, s ->
            val out = File(outDir, fileName(k, s))
            val keep = BooleanArray(labels.size) { labels[it] == k }
            val how = listOfNotNull(s.box?.let { "box ${it.describe()}" }, s.lasso.takeIf { it.isNotEmpty() }?.let { "${it.size} lasso step(s)" })
            ply.writeSubset(out, keep, listOf("SasyaMetric segment: ${s.name} (category ${s.category}); ${how.joinToString("; ")}"))
            out
        }
    }
}
