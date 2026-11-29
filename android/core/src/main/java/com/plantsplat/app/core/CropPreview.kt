package com.plantsplat.app.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A reduced point set of a splat model for previews: positions (x0 y0 z0 ...) and colours (0xRRGGBB). */
class SplatCloud(val pos: FloatArray, val rgb: IntArray) {
    val size: Int get() = rgb.size

    companion object {
        private const val SH_C0 = 0.28209479177387814

        /**
         * Splats with opacity above ~0.18 (logit > -1.5) within [radiusM] of [focus] (horizontally) and
         * [radiusM] vertically; evenly subsampled to at most [maxPoints]. Colour = SH DC term.
         */
        fun load(ply: SplatPly, focus: DoubleArray, radiusM: Double = 1.0, maxPoints: Int = 60_000): SplatCloud {
            val p = ply.positions()
            val op = ply.floats("opacity")
            val dc = if ("f_dc_0" in ply.properties) arrayOf(ply.floats("f_dc_0"), ply.floats("f_dc_1"), ply.floats("f_dc_2")) else null
            val idx = ArrayList<Int>()
            for (i in 0 until ply.count) {
                if (op[i] <= -1.5f) continue
                val x = p[3 * i].toDouble(); val y = p[3 * i + 1].toDouble(); val z = p[3 * i + 2].toDouble()
                if (hypot(x - focus[0], z - focus[2]) <= radiusM && abs(y - focus[1]) <= radiusM) idx += i
            }
            val step = max(1, (idx.size + maxPoints - 1) / maxPoints)
            val chosen = idx.filterIndexed { k, _ -> k % step == 0 }
            val pos = FloatArray(chosen.size * 3)
            val rgb = IntArray(chosen.size)
            chosen.forEachIndexed { j, i ->
                for (a in 0..2) pos[3 * j + a] = p[3 * i + a]
                rgb[j] = if (dc == null) 0xC8C8C8 else {
                    fun ch(v: Float) = ((0.5 + SH_C0 * v).coerceIn(0.0, 1.0) * 255).roundToInt()
                    (ch(dc[0][i]) shl 16) or (ch(dc[1][i]) shl 8) or ch(dc[2][i])
                }
            }
            return SplatCloud(pos, rgb)
        }
    }
}

/** Pictures for the crop editor. All maths in the ARCore world frame (metres, +Y up); cameras are OpenGL c2w. */
object CropPreview {
    enum class View { TOP, SIDE, ISO }

    /** The 12 edges of a box as pairs of indices into [boxCorners] (corner index bits: x' = 4, y = 2, z' = 1). */
    val EDGES = arrayOf(
        intArrayOf(0, 1), intArrayOf(2, 3), intArrayOf(4, 5), intArrayOf(6, 7), intArrayOf(0, 2), intArrayOf(1, 3),
        intArrayOf(4, 6), intArrayOf(5, 7), intArrayOf(0, 4), intArrayOf(1, 5), intArrayOf(2, 6), intArrayOf(3, 7),
    )

    private const val BG = 0xFF282828.toInt()

    /** Corners in world coordinates, x0 y0 z0 ... (index bits: x' = 4, y = 2, z' = 1; bit set = + side). */
    fun boxCorners(box: CropBox): DoubleArray {
        val out = DoubleArray(24)
        val r = Math.toRadians(box.yawDeg)
        val c = kotlin.math.cos(r); val s = kotlin.math.sin(r)
        var k = 0
        for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) for (sz in intArrayOf(-1, 1)) {
            val lx = sx * box.size[0] / 2; val ly = sy * box.size[1] / 2; val lz = sz * box.size[2] / 2
            out[3 * k] = box.center[0] + c * lx + s * lz
            out[3 * k + 1] = box.center[1] + ly
            out[3 * k + 2] = box.center[2] - s * lx + c * lz
            k++
        }
        return out
    }

    /** Crop box outline colour (yellow; red, green and blue are kept for the x', y, z' axes). */
    const val BOX_COLOR = 0xFFFFD54F.toInt()

    private const val R2 = 0.7071067811865476 // 1 / sqrt(2)
    private const val R3 = 0.5773502691896258 // 1 / sqrt(3)
    private const val R6 = 0.4082482904638631 // 1 / sqrt(6)

    /**
     * View coordinates in the box axes (x', y, z'; metres, origin at the view centre) -> picture coordinates
     * (u to the right, v downwards, depth towards the viewer). The views:
     *  - TOP: looking down; +x' right, +z' (front) down the picture, +y towards the viewer;
     *  - SIDE: from the front, looking back; +x' right, +y up, +z' towards the viewer;
     *  - ISO: isometric from front-right-above; +x' right-down, +y up, +z' left-down.
     */
    fun project(view: View, x: Double, y: Double, z: Double): DoubleArray = when (view) {
        View.TOP -> doubleArrayOf(x, z, y)
        View.SIDE -> doubleArrayOf(x, -y, z)
        View.ISO -> doubleArrayOf((x - z) * R2, (x - 2 * y + z) * R6, (x + y + z) * R3)
    }

    /** Picture directions (u, v, depth) of the +x', +y and +z' unit vectors in a view, for drawing an axis frame. */
    fun axisDirections(view: View): List<DoubleArray> =
        listOf(project(view, 1.0, 0.0, 0.0), project(view, 0.0, 1.0, 0.0), project(view, 0.0, 0.0, 1.0))

    /** Picture width in metres needed to show [extentM] of scene: the isometric view spreads a cube 1.65x wider. */
    fun pictureExtent(view: View, extentM: Double): Double = if (view == View.ISO) extentM * 1.65 else extentM

    /**
     * Renders the cloud in one view, [extentM] of scene across [px] pixels, in the box's axes and centred on
     * [viewCenter] (default: the box centre; the editor uses the focus point, so that moving the box moves the
     * outline and not the scene). Splats inside the box are drawn in colour, outside ones dimmed; the box outline
     * is yellow (hidden edges dashed in the isometric view), the focus point a white cross, and the top and side
     * views get a 10 cm bar bottom left. Returns ARGB pixels, px * px.
     */
    /** Per-point styles for [render]: [STYLE_DIM], [STYLE_FULL], or an opaque ARGB colour to tint the point with. */
    const val STYLE_DIM = 0
    const val STYLE_FULL = 1

    fun render(
        cloud: SplatCloud, box: CropBox, view: View, px: Int, extentM: Double,
        focus: DoubleArray? = null, viewCenter: DoubleArray = box.center,
        style: IntArray? = null, outline: Boolean = true,
    ): IntArray {
        val img = IntArray(px * px) { BG }
        val n = cloud.size
        val u = DoubleArray(n); val v = DoubleArray(n); val depth = DoubleArray(n); val inside = BooleanArray(n)
        val hx = box.size[0] / 2; val hy = box.size[1] / 2; val hz = box.size[2] / 2
        val o = box.offsetFrom(viewCenter) // box centre in view coordinates (box axes)
        for (i in 0 until n) {
            val x = cloud.pos[3 * i].toDouble(); val y = cloud.pos[3 * i + 1].toDouble(); val z = cloud.pos[3 * i + 2].toDouble()
            val qx = box.localX(x, z); val qy = y - box.center[1]; val qz = box.localZ(x, z)
            inside[i] = abs(qx) <= hx && abs(qy) <= hy && abs(qz) <= hz
            val p = project(view, qx + o[0], qy + o[1], qz + o[2])
            u[i] = p[0]; v[i] = p[1]; depth[i] = p[2]
        }
        val scale = px / pictureExtent(view, extentM)
        val half = px / 2.0
        val order = (0 until n).sortedBy { depth[it] } // far first; nearer points overwrite
        for (i in order) {
            val iu = (u[i] * scale + half).roundToInt()
            val iv = (v[i] * scale + half).roundToInt()
            if (iu < 0 || iv < 0 || iu >= px - 1 || iv >= px - 1) continue
            val col = if (style == null) {
                if (inside[i]) cloud.rgb[i] or 0xFF000000.toInt() else dim(cloud.rgb[i])
            } else when (val st = style[i]) {
                STYLE_DIM -> dim(cloud.rgb[i])
                STYLE_FULL -> cloud.rgb[i] or 0xFF000000.toInt()
                else -> tint(cloud.rgb[i], st)
            }
            img[iv * px + iu] = col; img[iv * px + iu + 1] = col
            img[(iv + 1) * px + iu] = col; img[(iv + 1) * px + iu + 1] = col
        }
        // box outline: 12 edges; in the isometric view the edges at the hidden corner are dashed
        val cu = DoubleArray(8); val cv = DoubleArray(8); val cd = DoubleArray(8)
        var k = 0
        for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) for (sz in intArrayOf(-1, 1)) {
            val p = project(view, o[0] + sx * hx, o[1] + sy * hy, o[2] + sz * hz)
            cu[k] = p[0] * scale + half; cv[k] = p[1] * scale + half; cd[k] = p[2]
            k++
        }
        if (outline) {
            val hidden = if (view == View.ISO) (0 until 8).minBy { cd[it] } else -1
            val (back, front) = EDGES.partition { it[0] == hidden || it[1] == hidden }
            for (e in back) line(img, px, cu[e[0]], cv[e[0]], cu[e[1]], cv[e[1]], BOX_COLOR, dashed = true)
            for (e in front) line(img, px, cu[e[0]], cv[e[0]], cu[e[1]], cv[e[1]], BOX_COLOR, dashed = false)
        }
        // focus point
        if (focus != null) {
            val f = project(
                view, box.localX(focus[0], focus[2]) + o[0], focus[1] - box.center[1] + o[1], box.localZ(focus[0], focus[2]) + o[2],
            )
            val fu = (f[0] * scale + half).roundToInt(); val fv = (f[1] * scale + half).roundToInt()
            for (d in -5..5) { put(img, px, fu + d, fv, -1); put(img, px, fu, fv + d, -1) }
        }
        // 10 cm scale bar, bottom left (not in the isometric view, where lengths are foreshortened)
        if (view != View.ISO) {
            val bar = (0.10 * scale).roundToInt()
            for (t in 0 until 3) for (d in 0..bar) put(img, px, 8 + d, px - 10 + t, -1)
        }
        return img
    }

    /** 35 % of the point's colour + 65 % of the segment colour [argb]. */
    private fun tint(rgb: Int, argb: Int): Int {
        fun ch(shift: Int) = (((rgb shr shift) and 255) * 0.35 + ((argb shr shift) and 255) * 0.65).roundToInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun dim(rgb: Int): Int {
        val r = (rgb shr 16) and 255; val g = (rgb shr 8) and 255; val b = rgb and 255
        fun m(c: Int) = (c * 0.30 + 40 * 0.70).roundToInt()
        return (0xFF shl 24) or (m(r) shl 16) or (m(g) shl 8) or m(b)
    }

    private fun put(img: IntArray, px: Int, x: Int, y: Int, col: Int) {
        if (x in 0 until px && y in 0 until px) img[y * px + x] = col
    }

    /** 2-pixel line; dashed = 5 pixels on, 4 off. */
    private fun line(img: IntArray, px: Int, x0: Double, y0: Double, x1: Double, y1: Double, col: Int, dashed: Boolean) {
        val steps = max(1, max(abs(x1 - x0), abs(y1 - y0)).roundToInt())
        for (i in 0..steps) {
            if (dashed && (i % 9) >= 5) continue
            val t = i.toDouble() / steps
            val x = (x0 + t * (x1 - x0)).roundToInt(); val y = (y0 + t * (y1 - y0)).roundToInt()
            put(img, px, x, y, col); put(img, px, x + 1, y, col); put(img, px, x, y + 1, col)
        }
    }

    // ---------------------------------------------------------------------------------------------- photos

    /** Indices of [n] - 1 cameras spread in azimuth around [center] (preferring ~30° elevation) + the most top-down one. */
    fun pickFrames(camPos: List<DoubleArray>, center: DoubleArray, n: Int = 4): List<Int> {
        if (camPos.isEmpty()) return emptyList()
        val az = camPos.map { Math.toDegrees(atan2(it[2] - center[2], it[0] - center[0])).mod(360.0) }
        val el = camPos.map { Math.toDegrees(atan2(it[1] - center[1], hypot(it[0] - center[0], it[2] - center[2]))) }
        val out = LinkedHashSet<Int>()
        for (k in 0 until n - 1) {
            val target = az[0] + k * 360.0 / (n - 1)
            out += camPos.indices.minBy { i -> abs(((az[i] - target + 180).mod(360.0)) - 180) + 0.5 * abs(el[i] - 30) }
        }
        out += camPos.indices.maxBy { el[it] }
        return out.toList()
    }

    /**
     * Pixel coordinates (u0 v0 u1 v1 ...) of the 8 box corners in a camera with OpenGL c2w [c2w] (row-major 4x4)
     * and pinhole intrinsics, or null if a corner is behind or too close to the camera.
     */
    fun projectCorners(box: CropBox, c2w: DoubleArray, fx: Double, fy: Double, cx: Double, cy: Double): DoubleArray? {
        val w = boxCorners(box)
        val out = DoubleArray(16)
        for (k in 0 until 8) {
            val dx = w[3 * k] - c2w[3]; val dy = w[3 * k + 1] - c2w[7]; val dz = w[3 * k + 2] - c2w[11]
            // camera coords = R^T (p - t); R = upper-left 3x3 of c2w (columns are camera axes in world)
            val xc = c2w[0] * dx + c2w[4] * dy + c2w[8] * dz
            val yc = c2w[1] * dx + c2w[5] * dy + c2w[9] * dz
            val zc = c2w[2] * dx + c2w[6] * dy + c2w[10] * dz
            if (-zc <= 0.02) return null
            out[2 * k] = fx * xc / -zc + cx
            out[2 * k + 1] = -fy * yc / -zc + cy
        }
        return out
    }

    /** Pixel coordinates (u, v) of world point [p] in a camera, or null if it is behind the camera. */
    fun projectPoint(p: DoubleArray, c2w: DoubleArray, fx: Double, fy: Double, cx: Double, cy: Double): DoubleArray? {
        val dx = p[0] - c2w[3]; val dy = p[1] - c2w[7]; val dz = p[2] - c2w[11]
        val xc = c2w[0] * dx + c2w[4] * dy + c2w[8] * dz
        val yc = c2w[1] * dx + c2w[5] * dy + c2w[9] * dz
        val zc = c2w[2] * dx + c2w[6] * dy + c2w[10] * dz
        if (-zc <= 0.02) return null
        return doubleArrayOf(fx * xc / -zc + cx, -fy * yc / -zc + cy)
    }

    /** Clockwise quarter turns (0-3) that make world-up point up on the screen for this camera. */
    fun upQuarterTurns(c2w: DoubleArray): Int {
        // world +Y in camera coords = second row of R; image direction (x right, y down) = (x, -y)
        var dx = c2w[4]; var dy = -c2w[5]
        var best = 0; var bestScore = -dy
        for (k in 1..3) {
            val nx = -dy; val ny = dx // rotate 90° clockwise
            dx = nx; dy = ny
            if (-dy > bestScore) { bestScore = -dy; best = k }
        }
        return best
    }

    /** Maps a point in a w x h image to the image rotated by [k] clockwise quarter turns. */
    fun rotatePoint(u: Double, v: Double, w: Double, h: Double, k: Int): DoubleArray {
        var x = u; var y = v; var ww = w; var hh = h
        repeat(((k % 4) + 4) % 4) {
            val nx = hh - y; val ny = x
            x = nx; y = ny
            val t = ww; ww = hh; hh = t
        }
        return doubleArrayOf(x, y)
    }
}
