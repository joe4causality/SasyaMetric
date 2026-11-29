package com.plantsplat.app.core

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.cbrt
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Triangle mesh: vertices x0 y0 z0 ..., triangles a0 b0 c0 ... (counter-clockwise seen from outside). */
class TraitMesh(val vertices: FloatArray, val triangles: IntArray) {
    val vertexCount: Int get() = vertices.size / 3
    val triangleCount: Int get() = triangles.size / 3
}

/**
 * Traits of one segment, in the units of the model (metres for a scaled model).
 *
 * @property heightM        vertical extent (+Y = up, gravity) of the splats that form the shape: [topY] - [bottomY]
 * @property surfaceHeightM vertical extent of the surface (a little more: the surface lies just outside the splats)
 * @property volumeM3       volume enclosed by the surface
 * @property areaM2         area of the surface
 * @property voxelVolumeM3  number of inside voxels x voxel volume (close to [volumeM3])
 * @property hullVolumeM3   convex hull ("canopy") volume of the surface, null if it could not be computed
 * @property thin           mostly thin sheets (leaves): the surface wraps both sides, [leafAreaOneSideM2] = area / 2
 */
class TraitResult(
    val splats: Int,
    val usedSplats: Int,
    val voxelM: Double,
    val grid: IntArray,
    val heightM: Double,
    val bottomY: Double,
    val topY: Double,
    val surfaceHeightM: Double,
    val volumeM3: Double,
    val areaM2: Double,
    val voxelVolumeM3: Double,
    val hullVolumeM3: Double?,
    val hullAreaM2: Double?,
    val thin: Boolean,
    val leafAreaOneSideM2: Double,
    val removedPercent: Double,
    val filledVoxels: Int,
    val shapeSplats: Int,
    val mesh: TraitMesh,
    val millis: Long,
)

/**
 * Phase 5: height, volume and surface area of a segment from its Gaussian splats.
 *
 *  1. Opacity field on a voxel grid: O(x) = 1 - prod_i (1 - a_i exp(-d^T S_i^-1 d / 2)), with every splat
 *     flattened to a disk (its smallest axis set to 0) and widened by (voxel / 2)^2 so it is not missed between grid
 *     points.
 *  2. Inside = O >= 0.5. Small disconnected fragments (< 0.5 % of the inside voxels, floaters) are dropped.
 *  3. Closed hollows are filled: empty space that cannot be reached from the sides or the top is inside. The object
 *     is taken to stand on its lowest point: the ground plane [GROUND_SEAL_M] above it closes the unseen underside
 *     (so a pot with soil is measured as a solid, not as a thin shell).
 *  4. Surface: surface nets on the field (closed, oriented). Area = sum of triangle areas; volume = divergence
 *     theorem. Height = vertical extent of the centres of the splats that form the shape (the surface itself lies
 *     a voxel or so outside them, so it reads slightly taller).
 *  5. Convex hull of the surface vertices for the canopy volume and area.
 */
object SplatTraits {
    const val ISO_OPACITY = 0.5
    const val DEFAULT_VOXEL_M = 0.0015
    const val MAX_VOXELS = 4_000_000
    const val MIN_ALPHA = 0.01f
    const val FRAGMENT_FRACTION = 0.005
    const val GROUND_SEAL_M = 0.003
    /** volume / (area x voxel) below this = mostly thin sheets (a sheet gives about 0.55). */
    const val THIN_RATIO = 1.5
    private const val MAX_REACH_M = 0.05

    /**
     * @param geometryCov covariances used for the shape (6 per splat), normally [SplatModel.flatCovariances]
     * @param voxelM      voxel size in model units (metres for a scaled model); made coarser if the grid gets too big
     */
    fun measure(
        m: SplatModel,
        geometryCov: FloatArray = m.cov,
        voxelM: Double = DEFAULT_VOXEL_M,
        withHull: Boolean = true,
    ): TraitResult {
        val t0 = System.currentTimeMillis()
        val used = (0 until m.n).filter { m.rgba[4 * it + 3] >= MIN_ALPHA }
        require(used.isNotEmpty()) { "the segment has no visible splats" }

        // grid: bounds of what can reach the 0.5 level, plus padding; coarser voxels if the grid would be too big
        var h = voxelM
        var lo: DoubleArray
        var dims: IntArray
        while (true) {
            val s2 = h * h / 4
            lo = DoubleArray(3) { Double.MAX_VALUE }
            val hi = DoubleArray(3) { -Double.MAX_VALUE }
            for (i in used) {
                val a = m.rgba[4 * i + 3]
                for (k in 0..2) {
                    val c = m.pos[3 * i + k].toDouble()
                    val sd = sqrt(geometryCov[6 * i + diag(k)] + s2)
                    val r = if (a >= 0.5f) min(1.2 * sd, MAX_REACH_M) else 0.0
                    lo[k] = min(lo[k], c - r); hi[k] = max(hi[k], c + r)
                }
            }
            for (k in 0..2) { lo[k] -= 3 * h; hi[k] += 3 * h }
            dims = IntArray(3) { ceil((hi[it] - lo[it]) / h).toInt() + 1 }
            val total = dims[0].toLong() * dims[1] * dims[2]
            if (total <= MAX_VOXELS) break
            h *= cbrt(total.toDouble() / MAX_VOXELS) * 1.02
        }
        val nx = dims[0]; val ny = dims[1]; val nz = dims[2]
        val total = nx * ny * nz
        fun idx(x: Int, y: Int, z: Int) = x + nx * (y + ny * z)

        // 1. opacity field, stored as F = -ln(1 - O) (sum over splats); inside: F >= ln 2
        val f = FloatArray(total)
        val s2 = h * h / 4
        val inv = DoubleArray(6)
        for (i in used) {
            val a = m.rgba[4 * i + 3].toDouble()
            val c = DoubleArray(6) { geometryCov[6 * i + it].toDouble() }
            c[0] += s2; c[3] += s2; c[5] += s2
            if (!invert(c, inv)) continue
            val px = m.pos[3 * i].toDouble(); val py = m.pos[3 * i + 1].toDouble(); val pz = m.pos[3 * i + 2].toDouble()
            val ex = min(3 * sqrt(c[0]), MAX_REACH_M); val ey = min(3 * sqrt(c[3]), MAX_REACH_M); val ez = min(3 * sqrt(c[5]), MAX_REACH_M)
            val x0 = max(0, ceil((px - ex - lo[0]) / h).toInt()); val x1 = min(nx - 1, floor((px + ex - lo[0]) / h).toInt())
            val y0 = max(0, ceil((py - ey - lo[1]) / h).toInt()); val y1 = min(ny - 1, floor((py + ey - lo[1]) / h).toInt())
            val z0 = max(0, ceil((pz - ez - lo[2]) / h).toInt()); val z1 = min(nz - 1, floor((pz + ez - lo[2]) / h).toInt())
            for (z in z0..z1) {
                val dz = lo[2] + z * h - pz
                for (y in y0..y1) {
                    val dy = lo[1] + y * h - py
                    val qyz = inv[3] * dy * dy + 2 * inv[4] * dy * dz + inv[5] * dz * dz
                    val bx = 2 * (inv[1] * dy + inv[2] * dz)
                    var k = idx(x0, y, z)
                    for (x in x0..x1) {
                        val dx = lo[0] + x * h - px
                        val q = inv[0] * dx * dx + bx * dx + qyz
                        if (q < 9.0) {
                            val o = min(0.99, a * exp(-0.5 * q))
                            f[k] += (-ln(1 - o)).toFloat()
                        }
                        k++
                    }
                }
            }
        }
        val iso = (-ln(1 - ISO_OPACITY)).toFloat()
        // the two outer layers of the grid are always outside, so the surface is closed
        for (z in 0 until nz) for (y in 0 until ny) for (x in 0 until nx) {
            if (x <= 1 || y <= 1 || z <= 1 || x >= nx - 2 || y >= ny - 2 || z >= nz - 2) f[idx(x, y, z)] = 0f
        }

        // 2. drop small fragments (26-connected components)
        val mark = ByteArray(total) // 1 = inside (solid), 2 = visited / outside, 3 = filled hollow
        var solid = 0
        for (k in 0 until total) if (f[k] >= iso) { mark[k] = 1; solid++ }
        require(solid > 0) { "nothing in the segment is opaque enough to form a surface" }
        val queue = IntArray(total)
        val compStart = IntList(); val compSize = IntList()
        val order = IntArray(solid)
        var ordered = 0
        val label = ByteArray(total) // 1 = labelled
        for (s in 0 until total) {
            if (mark[s] != 1.toByte() || label[s] != 0.toByte()) continue
            compStart.add(ordered)
            var head = 0; var tail = 0
            queue[tail++] = s; label[s] = 1
            while (head < tail) {
                val k = queue[head++]
                order[ordered++] = k
                val x = k % nx; val y = (k / nx) % ny; val z = k / (nx * ny)
                for (dz in -1..1) for (dy in -1..1) for (dx in -1..1) {
                    val xx = x + dx; val yy = y + dy; val zz = z + dz
                    if (xx < 0 || yy < 0 || zz < 0 || xx >= nx || yy >= ny || zz >= nz) continue
                    val j = idx(xx, yy, zz)
                    if (mark[j] == 1.toByte() && label[j] == 0.toByte()) { label[j] = 1; queue[tail++] = j }
                }
            }
            compSize.add(tail)
        }
        var largest = 0
        for (c in 0 until compSize.size) largest = max(largest, compSize[c])
        val minKeep = min(largest, max(8, (FRAGMENT_FRACTION * solid).roundToInt()))
        var removed = 0
        for (c in 0 until compSize.size) {
            if (compSize[c] >= minKeep) continue
            for (j in compStart[c] until compStart[c] + compSize[c]) {
                val k = order[j]; mark[k] = 0; f[k] = 0f; removed++
            }
        }

        // 3. fill closed hollows: flood the outside (6-connected) from the sides and the top, above the ground seal
        var yLow = ny
        for (k in 0 until total) if (mark[k] == 1.toByte()) yLow = min(yLow, (k / nx) % ny)
        val ySeal = min(ny - 1, yLow + (GROUND_SEAL_M / h).roundToInt())
        var head = 0; var tail = 0
        fun seed(x: Int, y: Int, z: Int) {
            val k = idx(x, y, z)
            if (mark[k] == 0.toByte()) { mark[k] = 2; queue[tail++] = k }
        }
        for (y in ySeal until ny) for (z in 0 until nz) { seed(0, y, z); seed(nx - 1, y, z) }
        for (y in ySeal until ny) for (x in 0 until nx) { seed(x, y, 0); seed(x, y, nz - 1) }
        for (z in 0 until nz) for (x in 0 until nx) seed(x, ny - 1, z)
        while (head < tail) {
            val k = queue[head++]
            val x = k % nx; val y = (k / nx) % ny; val z = k / (nx * ny)
            if (x > 0) seed(x - 1, y, z)
            if (x < nx - 1) seed(x + 1, y, z)
            if (y > ySeal) seed(x, y - 1, z)
            if (y < ny - 1) seed(x, y + 1, z)
            if (z > 0) seed(x, y, z - 1)
            if (z < nz - 1) seed(x, y, z + 1)
        }
        val fillValue = 2 * iso
        var filled = 0
        for (z in 1 until nz - 1) for (y in max(ySeal, 1) until ny - 1) for (x in 1 until nx - 1) {
            val k = idx(x, y, z)
            if (mark[k] == 0.toByte()) { mark[k] = 3; f[k] = max(f[k], fillValue); filled++ }
        }
        // below the seal: continue hollow columns straight down to the lowest layer
        for (y in min(ySeal, ny - 1) - 1 downTo max(yLow, 1)) for (z in 1 until nz - 1) for (x in 1 until nx - 1) {
            val k = idx(x, y, z)
            if (mark[k] == 0.toByte() && mark[idx(x, y + 1, z)] == 3.toByte()) { mark[k] = 3; f[k] = max(f[k], fillValue); filled++ }
        }
        var inside = 0
        for (k in 0 until total) if (mark[k] == 1.toByte() || mark[k] == 3.toByte()) inside++

        // 4. surface nets
        val mesh = surfaceNets(f, nx, ny, nz, iso, lo, h)
        var area = 0.0; var vol = 0.0
        val cx = lo[0] + nx * h / 2; val cy = lo[1] + ny * h / 2; val cz = lo[2] + nz * h / 2
        val v = mesh.vertices; val t = mesh.triangles
        for (j in 0 until t.size / 3) {
            val a = 3 * t[3 * j]; val b = 3 * t[3 * j + 1]; val c = 3 * t[3 * j + 2]
            val ax = v[a] - cx; val ay = v[a + 1] - cy; val az = v[a + 2] - cz
            val bx = v[b] - cx; val by = v[b + 1] - cy; val bz = v[b + 2] - cz
            val qx = v[c] - cx; val qy = v[c + 1] - cy; val qz = v[c + 2] - cz
            vol += (ax * (by * qz - bz * qy) + ay * (bz * qx - bx * qz) + az * (bx * qy - by * qx)) / 6
            val ux = bx - ax; val uy = by - ay; val uz = bz - az
            val wx = qx - ax; val wy = qy - ay; val wz = qz - az
            val nxx = uy * wz - uz * wy; val nyy = uz * wx - ux * wz; val nzz = ux * wy - uy * wx
            area += sqrt(nxx * nxx + nyy * nyy + nzz * nzz) / 2
        }
        var top = -Double.MAX_VALUE; var bottom = Double.MAX_VALUE
        for (j in 0 until mesh.vertexCount) { val y = v[3 * j + 1].toDouble(); top = max(top, y); bottom = min(bottom, y) }

        // 5. convex hull of the surface
        val hull = if (withHull) runCatching { ConvexHull.compute(DoubleArray(v.size) { v[it].toDouble() }) }.getOrNull() else null

        // height: splats that make up the kept shape (centre in an inside voxel) - their centres lie on the object
        var shapeSplats = 0
        var cTop = -Double.MAX_VALUE; var cBottom = Double.MAX_VALUE
        for (i in used) {
            val x = ((m.pos[3 * i] - lo[0]) / h).roundToInt(); val y = ((m.pos[3 * i + 1] - lo[1]) / h).roundToInt()
            val z = ((m.pos[3 * i + 2] - lo[2]) / h).roundToInt()
            if (x < 0 || y < 0 || z < 0 || x >= nx || y >= ny || z >= nz) continue
            val mk = mark[idx(x, y, z)]
            if (mk != 1.toByte()) continue
            shapeSplats++
            cTop = max(cTop, m.pos[3 * i + 1].toDouble()); cBottom = min(cBottom, m.pos[3 * i + 1].toDouble())
        }

        val thin = area > 0 && vol / (area * h) < THIN_RATIO
        return TraitResult(
            splats = m.n, usedSplats = used.size, voxelM = h, grid = intArrayOf(nx, ny, nz),
            heightM = if (shapeSplats > 0) cTop - cBottom else 0.0,
            bottomY = if (shapeSplats > 0) cBottom else bottom, topY = if (shapeSplats > 0) cTop else top,
            surfaceHeightM = if (mesh.vertexCount > 0) top - bottom else 0.0,
            volumeM3 = vol, areaM2 = area, voxelVolumeM3 = inside * h * h * h,
            hullVolumeM3 = hull?.volume, hullAreaM2 = hull?.area,
            thin = thin, leafAreaOneSideM2 = area / 2,
            removedPercent = if (solid > 0) 100.0 * removed / solid else 0.0, filledVoxels = filled,
            shapeSplats = shapeSplats, mesh = mesh, millis = System.currentTimeMillis() - t0,
        )
    }

    /** Index of the diagonal element k (xx, yy, zz) in the 6-value covariance layout xx xy xz yy yz zz. */
    private fun diag(k: Int) = when (k) { 0 -> 0; 1 -> 3; else -> 5 }

    /** Inverse of a symmetric 3x3 (xx xy xz yy yz zz); false if singular. */
    private fun invert(c: DoubleArray, out: DoubleArray): Boolean {
        val a = c[0]; val b = c[1]; val cc = c[2]; val d = c[3]; val e = c[4]; val g = c[5]
        val i00 = d * g - e * e; val i01 = cc * e - b * g; val i02 = b * e - cc * d
        val det = a * i00 + b * i01 + cc * i02
        if (!(det > 0)) return false
        out[0] = i00 / det; out[1] = i01 / det; out[2] = i02 / det
        out[3] = (a * g - cc * cc) / det; out[4] = (b * cc - a * e) / det; out[5] = (a * d - b * b) / det
        return true
    }

    /**
     * Surface nets on grid values [f] (inside: f >= [iso]): one vertex per cell that the surface crosses (mean of the
     * edge crossings), one quad per grid edge with a sign change, oriented with the normal pointing outside.
     */
    fun surfaceNets(f: FloatArray, nx: Int, ny: Int, nz: Int, iso: Float, lo: DoubleArray, h: Double): TraitMesh {
        val cnx = nx - 1; val cny = ny - 1; val cnz = nz - 1
        val cell = IntArray(cnx * cny * cnz) { -1 }
        val verts = ArrayList<Float>()
        var vertexCount = 0
        fun at(x: Int, y: Int, z: Int) = f[x + nx * (y + ny * z)]
        val corner = FloatArray(8)
        for (z in 0 until cnz) for (y in 0 until cny) for (x in 0 until cnx) {
            var mask = 0
            for (c in 0 until 8) {
                val v = at(x + (c and 1), y + ((c shr 1) and 1), z + ((c shr 2) and 1))
                corner[c] = v
                if (v >= iso) mask = mask or (1 shl c)
            }
            if (mask == 0 || mask == 255) continue
            var sx = 0.0; var sy = 0.0; var sz = 0.0; var n = 0
            for (e in EDGES) {
                val a = e[0]; val b = e[1]
                val ia = (mask shr a) and 1; val ib = (mask shr b) and 1
                if (ia == ib) continue
                val va = corner[a]; val vb = corner[b]
                val t = ((iso - va) / (vb - va)).toDouble().coerceIn(0.0, 1.0)
                sx += (a and 1) + t * ((b and 1) - (a and 1))
                sy += ((a shr 1) and 1) + t * (((b shr 1) and 1) - ((a shr 1) and 1))
                sz += ((a shr 2) and 1) + t * (((b shr 2) and 1) - ((a shr 2) and 1))
                n++
            }
            verts += (lo[0] + (x + sx / n) * h).toFloat()
            verts += (lo[1] + (y + sy / n) * h).toFloat()
            verts += (lo[2] + (z + sz / n) * h).toFloat()
            cell[x + cnx * (y + cny * z)] = vertexCount++
        }
        val vertices = FloatArray(verts.size) { verts[it] }
        val tris = IntList()
        fun cellAt(x: Int, y: Int, z: Int) = cell[x + cnx * (y + cny * z)]
        fun quad(c0: Int, c1: Int, c2: Int, c3: Int, flip: Boolean) {
            if (c0 < 0 || c1 < 0 || c2 < 0 || c3 < 0) return
            val q = if (flip) intArrayOf(c0, c3, c2, c1) else intArrayOf(c0, c1, c2, c3)
            // split along the shorter diagonal
            val d02 = dist2(vertices, q[0], q[2]); val d13 = dist2(vertices, q[1], q[3])
            if (d02 <= d13) {
                tris.add(q[0]); tris.add(q[1]); tris.add(q[2]); tris.add(q[0]); tris.add(q[2]); tris.add(q[3])
            } else {
                tris.add(q[1]); tris.add(q[2]); tris.add(q[3]); tris.add(q[1]); tris.add(q[3]); tris.add(q[0])
            }
        }
        for (z in 1 until nz - 1) for (y in 1 until ny - 1) for (x in 1 until nx - 1) {
            val inside = at(x, y, z) >= iso
            // edge along +x: cells around it in the (y, z) plane; normal +x when this voxel is inside
            if (x < nx - 1 && inside != (at(x + 1, y, z) >= iso)) {
                quad(cellAt(x, y - 1, z - 1), cellAt(x, y, z - 1), cellAt(x, y, z), cellAt(x, y - 1, z), !inside)
            }
            // edge along +y: (z, x) plane
            if (y < ny - 1 && inside != (at(x, y + 1, z) >= iso)) {
                quad(cellAt(x - 1, y, z - 1), cellAt(x - 1, y, z), cellAt(x, y, z), cellAt(x, y, z - 1), !inside)
            }
            // edge along +z: (x, y) plane
            if (z < nz - 1 && inside != (at(x, y, z + 1) >= iso)) {
                quad(cellAt(x - 1, y - 1, z), cellAt(x, y - 1, z), cellAt(x, y, z), cellAt(x - 1, y, z), !inside)
            }
        }
        return TraitMesh(vertices, tris.toIntArray())
    }

    private fun dist2(v: FloatArray, a: Int, b: Int): Float {
        val dx = v[3 * a] - v[3 * b]; val dy = v[3 * a + 1] - v[3 * b + 1]; val dz = v[3 * a + 2] - v[3 * b + 2]
        return dx * dx + dy * dy + dz * dz
    }

    /** The 12 cube edges as corner pairs (corner c = x + 2y + 4z). */
    private val EDGES = arrayOf(
        intArrayOf(0, 1), intArrayOf(2, 3), intArrayOf(4, 5), intArrayOf(6, 7),
        intArrayOf(0, 2), intArrayOf(1, 3), intArrayOf(4, 6), intArrayOf(5, 7),
        intArrayOf(0, 4), intArrayOf(1, 5), intArrayOf(2, 6), intArrayOf(3, 7),
    )

    /** Binary little-endian PLY of the surface (vertices + triangles), to look at on the PC. */
    fun writeMeshPly(file: File, mesh: TraitMesh, comments: List<String> = emptyList()) {
        val header = buildString {
            append("ply\nformat binary_little_endian 1.0\n")
            comments.forEach { append("comment ").append(it.replace('\n', ' ')).append('\n') }
            append("element vertex ${mesh.vertexCount}\nproperty float x\nproperty float y\nproperty float z\n")
            append("element face ${mesh.triangleCount}\nproperty list uchar int vertex_indices\nend_header\n")
        }
        BufferedOutputStream(FileOutputStream(file), 1 shl 16).use { out ->
            out.write(header.toByteArray(Charsets.US_ASCII))
            val vb = ByteBuffer.allocate(12 * 4096).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until mesh.vertexCount) {
                if (vb.remaining() < 12) { out.write(vb.array(), 0, vb.position()); vb.clear() }
                vb.putFloat(mesh.vertices[3 * i]); vb.putFloat(mesh.vertices[3 * i + 1]); vb.putFloat(mesh.vertices[3 * i + 2])
            }
            out.write(vb.array(), 0, vb.position())
            val fb = ByteBuffer.allocate(13 * 4096).order(ByteOrder.LITTLE_ENDIAN)
            for (j in 0 until mesh.triangleCount) {
                if (fb.remaining() < 13) { out.write(fb.array(), 0, fb.position()); fb.clear() }
                fb.put(3); fb.putInt(mesh.triangles[3 * j]); fb.putInt(mesh.triangles[3 * j + 1]); fb.putInt(mesh.triangles[3 * j + 2])
            }
            out.write(fb.array(), 0, fb.position())
        }
    }
}
