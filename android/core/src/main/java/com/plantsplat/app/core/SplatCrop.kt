package com.plantsplat.app.core

import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Upright crop box in the ARCore world frame (metres, +Y up = gravity). [size] is along the box's own axes:
 * x' and z' horizontal (world X and Z rotated by [yawDeg] about +Y), y vertical.
 */
data class CropBox(val center: DoubleArray, val size: DoubleArray, val yawDeg: Double) {
    private val c = cos(Math.toRadians(yawDeg))
    private val s = sin(Math.toRadians(yawDeg))

    /** World point -> box coordinates (x', y, z') relative to the centre. */
    fun localX(x: Double, z: Double) = c * (x - center[0]) - s * (z - center[2])
    fun localZ(x: Double, z: Double) = s * (x - center[0]) + c * (z - center[2])

    fun contains(x: Double, y: Double, z: Double): Boolean =
        abs(localX(x, z)) <= size[0] / 2 && abs(y - center[1]) <= size[1] / 2 && abs(localZ(x, z)) <= size[2] / 2

    /** The box moved by (dx, dy, dz) along its own axes x', y, z'. */
    fun moved(dx: Double, dy: Double, dz: Double): CropBox = CropBox(
        doubleArrayOf(center[0] + c * dx + s * dz, center[1] + dy, center[2] - s * dx + c * dz), size.copyOf(), yawDeg,
    )

    /** The box with size along axis [axis] (0 = x', 1 = y, 2 = z') set to [metres] (at least 1 cm). */
    fun withSize(axis: Int, metres: Double): CropBox =
        CropBox(center.copyOf(), size.copyOf().also { it[axis] = max(0.01, metres) }, yawDeg)

    /** The box rotated about its own vertical axis; yaw is kept in (-180, 180]. */
    fun rotated(deltaDeg: Double): CropBox {
        var y = (yawDeg + deltaDeg) % 360.0
        if (y > 180.0) y -= 360.0
        if (y <= -180.0) y += 360.0
        return CropBox(center.copyOf(), size.copyOf(), y)
    }

    /** Centre of the box relative to point [p], along the box axes (x', y, z'). */
    fun offsetFrom(p: DoubleArray): DoubleArray = doubleArrayOf(-localX(p[0], p[2]), center[1] - p[1], -localZ(p[0], p[2]))

    /** Full precision, so a saved box reproduces the crop exactly (e.g. with tools/crop_model.py --box). */
    fun toMap(): Map<String, Any> = mapOf("center" to center.toList(), "size" to size.toList(), "yaw_deg" to yawDeg)

    /** Short form for PLY header comments. */
    fun describe(): String =
        "center ${center.map { round4(it) }} size ${size.map { round4(it) }} yaw_deg ${Math.round(yawDeg * 10) / 10.0}"

    override fun equals(other: Any?) = other is CropBox && center.contentEquals(other.center) &&
        size.contentEquals(other.size) && yawDeg == other.yawDeg
    override fun hashCode() = 31 * (31 * center.contentHashCode() + size.contentHashCode()) + yawDeg.hashCode()

    companion object {
        private fun round4(v: Double) = Math.round(v * 10_000) / 10_000.0
    }
}

data class CropResult(
    val box: CropBox,
    val source: String,
    val focus: DoubleArray?,
    val totalSplats: Int,
    val keptSplats: Int,
    val keptOpaqueSplats: Int,
    val warnings: List<String>,
    val modelFile: String,
    val croppedFile: String,
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "frame" to "ARCore world: metres, +Y up (gravity). Box axes: x', z' = world X, Z rotated by yaw_deg about +Y.",
        "box" to box.toMap(),
        "source" to source,
        "focus_point" to focus?.map { Math.round(it * 10_000) / 10_000.0 },
        "splats_total" to totalSplats,
        "splats_in_box" to keptSplats,
        "opaque_splats_in_box" to keptOpaqueSplats,
        "model" to modelFile,
        "cropped_model" to croppedFile,
        "warnings" to warnings,
    )
}

/**
 * Crops a trained splat model to an upright box. Works for any object:
 *  - default: a 500 mm cube centred on the focus point (scan.json "scan_center", where the capture was aimed);
 *  - manual: any box set in the crop editor;
 *  - fit (optional, on request): tight box around an object standing on a surface, see [fitBox]. Only this mode
 *    reports "cut" warnings, because only here the object is known.
 * Same algorithms as tools/crop_model.py (keep them in step). "Opaque" = opacity > 0.5, i.e. opacity logit > 0.
 */
object SplatCrop {
    const val VOXEL = 0.01
    const val DEFAULT_SIZE_M = 0.5
    const val SOURCE_DEFAULT = "default_cube"
    const val SOURCE_MANUAL = "manual"
    const val SOURCE_FIT = "fit"
    const val FOCUS_OUTSIDE = "The focus point is outside the crop box: the scanned object is probably cut off"
    private const val SEARCH_R = 0.40
    private const val MAX_GROW_R = 0.35

    /** 500 mm cube (or [sizeM]) centred on the focus point, axes along the ARCore world X/Z. */
    fun defaultBox(focus: DoubleArray, sizeM: Double = DEFAULT_SIZE_M) =
        CropBox(focus.copyOf(), doubleArrayOf(sizeM, sizeM, sizeM), 0.0)

    fun cropFile(model: File, out: File, box: CropBox, source: String, focus: DoubleArray? = null): CropResult {
        val ply = SplatPly.open(model)
        val pos = ply.positions()
        val logit = ply.floats("opacity")
        val keep = BooleanArray(ply.count)
        var keptOpaque = 0
        for (i in 0 until ply.count) {
            keep[i] = box.contains(pos[3 * i].toDouble(), pos[3 * i + 1].toDouble(), pos[3 * i + 2].toDouble())
            if (keep[i] && logit[i] > 0f) keptOpaque++
        }
        val kept = ply.writeSubset(out, keep, listOf("Cropped by SasyaMetric ($source): box ${box.describe()}"))
        val warnings = ArrayList<String>()
        if (focus != null && !box.contains(focus[0], focus[1], focus[2])) warnings += FOCUS_OUTSIDE
        if (source == SOURCE_FIT && focus != null) {
            warnings += runCatching { faceWarnings(pos, logit, box, supportY(pos, logit, focus)) }.getOrDefault(emptyList())
        }
        return CropResult(box, source, focus?.copyOf(), ply.count, kept, keptOpaque, warnings, model.name, out.name)
    }

    /** Number of splat centres inside [box] (positions as x0 y0 z0 x1 ...). */
    fun countInside(pos: FloatArray, box: CropBox): Int {
        var n = 0
        for (i in 0 until pos.size / 3) {
            if (box.contains(pos[3 * i].toDouble(), pos[3 * i + 1].toDouble(), pos[3 * i + 2].toDouble())) n++
        }
        return n
    }

    /**
     * Optional tight box around an object standing on a surface, grown from the focus point:
     *  1. support surface = densest 1 cm layer of opaque splats within 0.30 m of the focus point, at or below it;
     *  2. object = opaque splats above it, connected (1 cm voxels, 2-voxel gaps allowed) to the focus point;
     *  3. box = smallest-footprint rotation about +Y, full extent + [margin], bottom = support - 1 cm.
     * Throws IllegalArgumentException if no surface or object is found.
     */
    fun fitBox(pos: FloatArray, logit: FloatArray, focus: DoubleArray, margin: Double = 0.02): CropBox =
        suggestBox(pos, logit, focus, supportY(pos, logit, focus), margin).first

    fun supportY(pos: FloatArray, logit: FloatArray, c: DoubleArray): Double {
        val lo = c[1] - 0.60
        val bins = IntArray(63)
        val ys = ArrayList<Double>()
        for (i in logit.indices) {
            if (logit[i] <= 0f) continue
            val x = pos[3 * i].toDouble(); val y = pos[3 * i + 1].toDouble(); val z = pos[3 * i + 2].toDouble()
            if (hypot(x - c[0], z - c[2]) >= 0.30 || y >= c[1] + 0.02 || y <= lo) continue
            ys += y
            val k = floor((y - lo) / 0.01).toInt()
            if (k in bins.indices) bins[k]++
        }
        require(ys.size >= 50) { "too few opaque splats near the scan centre to find the surface under the object" }
        var best = 0
        for (k in bins.indices) if (bins[k] > bins[best]) best = k
        val from = lo + (best - 1) * 0.01
        val to = lo + (best + 2) * 0.01
        val layer = ys.filter { it >= from && it < to }.sorted()
        return if (layer.size % 2 == 1) layer[layer.size / 2] else (layer[layer.size / 2 - 1] + layer[layer.size / 2]) / 2
    }

    private fun key(kx: Int, ky: Int, kz: Int): Long =
        ((kx + (1 shl 20)).toLong() shl 42) or ((ky + (1 shl 20)).toLong() shl 21) or (kz + (1 shl 20)).toLong()

    /** Indices (into the opaque-above-support list) of points connected to the scan centre column. */
    internal fun growCluster(pts: DoubleArray, n: Int, seedX: Double, seedZ: Double): IntArray {
        val vox = HashMap<Long, MutableList<Int>>()
        val kx = IntArray(n); val ky = IntArray(n); val kz = IntArray(n)
        var rMin = Double.MAX_VALUE
        for (i in 0 until n) {
            kx[i] = floor(pts[3 * i] / VOXEL).toInt()
            ky[i] = floor(pts[3 * i + 1] / VOXEL).toInt()
            kz[i] = floor(pts[3 * i + 2] / VOXEL).toInt()
            vox.getOrPut(key(kx[i], ky[i], kz[i])) { ArrayList() }.add(i)
            rMin = min(rMin, hypot(pts[3 * i] - seedX, pts[3 * i + 2] - seedZ))
        }
        require(n > 0 && rMin <= 0.08) { "no opaque splats above the support surface within 8 cm of the scan centre" }
        val startR = max(0.05, rMin + 0.02)
        val seen = HashSet<Long>()
        val queue = ArrayDeque<IntArray>()
        for (i in 0 until n) {
            if (hypot(pts[3 * i] - seedX, pts[3 * i + 2] - seedZ) <= startR) {
                if (seen.add(key(kx[i], ky[i], kz[i]))) queue.add(intArrayOf(kx[i], ky[i], kz[i]))
            }
        }
        while (queue.isNotEmpty()) {
            val k = queue.removeFirst()
            for (dx in -2..2) for (dy in -2..2) for (dz in -2..2) {
                if (dx == 0 && dy == 0 && dz == 0) continue
                val nx = k[0] + dx; val ny = k[1] + dy; val nz = k[2] + dz
                val nk = key(nx, ny, nz)
                if (nk in seen || nk !in vox) continue
                if (hypot((nx + 0.5) * VOXEL - seedX, (nz + 0.5) * VOXEL - seedZ) > MAX_GROW_R) continue
                seen.add(nk)
                queue.add(intArrayOf(nx, ny, nz))
            }
        }
        return seen.flatMap { vox[it]!! }.sorted().toIntArray()
    }

    fun suggestBox(pos: FloatArray, logit: FloatArray, c: DoubleArray, supportY: Double, margin: Double): Pair<CropBox, Int> {
        val sel = ArrayList<Int>()
        for (i in logit.indices) {
            if (logit[i] <= 0f) continue
            val x = pos[3 * i].toDouble(); val y = pos[3 * i + 1].toDouble(); val z = pos[3 * i + 2].toDouble()
            if (y > supportY + 0.01 && hypot(x - c[0], z - c[2]) < SEARCH_R) sel += i
        }
        val pts = DoubleArray(sel.size * 3)
        sel.forEachIndexed { j, i -> for (a in 0..2) pts[3 * j + a] = pos[3 * i + a].toDouble() }
        val cluster = growCluster(pts, sel.size, c[0], c[2])
        require(cluster.size >= 30) { "plant cluster too small (${cluster.size} opaque splats)" }

        var best: DoubleArray? = null // area, yaw, lox, hix, loz, hiz
        for (deg in 0 until 90) {
            val cs = cos(Math.toRadians(deg.toDouble())); val sn = sin(Math.toRadians(deg.toDouble()))
            var lox = Double.MAX_VALUE; var hix = -Double.MAX_VALUE; var loz = Double.MAX_VALUE; var hiz = -Double.MAX_VALUE
            for (j in cluster) {
                val x = pts[3 * j]; val z = pts[3 * j + 2]
                val qx = cs * x - sn * z; val qz = sn * x + cs * z
                lox = min(lox, qx); hix = max(hix, qx); loz = min(loz, qz); hiz = max(hiz, qz)
            }
            val area = (hix - lox) * (hiz - loz)
            if (best == null || area < best[0]) best = doubleArrayOf(area, deg.toDouble(), lox, hix, loz, hiz)
        }
        val b = best!!
        var hiY = -Double.MAX_VALUE
        for (j in cluster) hiY = max(hiY, pts[3 * j + 1])
        val yaw = b[1]
        val lox = b[2] - margin; val hix = b[3] + margin; val loz = b[4] - margin; val hiz = b[5] + margin
        val bottom = supportY - 0.01
        val top = hiY + margin
        val cxl = (lox + hix) / 2; val czl = (loz + hiz) / 2
        val cs = cos(Math.toRadians(yaw)); val sn = sin(Math.toRadians(yaw))
        val center = doubleArrayOf(cs * cxl + sn * czl, (bottom + top) / 2, -sn * cxl + cs * czl)
        return CropBox(center, doubleArrayOf(hix - lox, top - bottom, hiz - loz), yaw) to cluster.size
    }

    /** Opaque splats just outside a side or top face (above the support surface): possible cut leaves. */
    fun faceWarnings(pos: FloatArray, logit: FloatArray, box: CropBox, supportY: Double, shell: Double = 0.03): List<String> {
        val h = doubleArrayOf(box.size[0] / 2, box.size[1] / 2, box.size[2] / 2)
        val counts = IntArray(5) // +x', -x', +z', -z', top
        var insideN = 0
        for (i in logit.indices) {
            if (logit[i] <= 0f) continue
            val x = pos[3 * i].toDouble(); val y = pos[3 * i + 1].toDouble(); val z = pos[3 * i + 2].toDouble()
            if (y <= supportY + 0.01) continue
            val q = doubleArrayOf(box.localX(x, z), y - box.center[1], box.localZ(x, z))
            if (abs(q[0]) <= h[0] && abs(q[1]) <= h[1] && abs(q[2]) <= h[2]) { insideN++; continue }
            fun within(ax: Int) = (0..2).filter { it != ax }.all { abs(q[it]) <= h[it] }
            if (within(0) && abs(q[0]) > h[0] && abs(q[0]) <= h[0] + shell) counts[if (q[0] > 0) 0 else 1]++
            if (within(2) && abs(q[2]) > h[2] && abs(q[2]) <= h[2] + shell) counts[if (q[2] > 0) 2 else 3]++
            if (within(1) && q[1] > h[1] && q[1] <= h[1] + shell) counts[4]++
        }
        val names = listOf("+x'", "-x'", "+z'", "-z'", "y (top)")
        return counts.indices.filter { counts[it] > max(15.0, 0.02 * insideN) }.map {
            "${counts[it]} opaque splats within ${(shell * 100).toInt()} cm outside face ${names[it]}: check for a cut leaf"
        }
    }
}
