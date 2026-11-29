package com.plantsplat.app.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 3D convex hull (quickhull) for the canopy-volume trait: volume and surface area of the smallest convex shape that
 * contains the points. Triangular faces, no face merging; near-coplanar points (within a tolerance scaled to the
 * point cloud) count as inside.
 */
object ConvexHull {
    class Result(val volume: Double, val area: Double, val faces: Int, val vertices: Int)

    /** Hull of points x0 y0 z0 x1 ...; null if the points are (nearly) flat or collinear. */
    fun compute(p: DoubleArray): Result? {
        val n = p.size / 3
        if (n < 4) return null
        var span = 0.0
        val lo = DoubleArray(3) { Double.MAX_VALUE }
        val hi = DoubleArray(3) { -Double.MAX_VALUE }
        val loI = IntArray(3); val hiI = IntArray(3)
        for (i in 0 until n) for (k in 0..2) {
            val v = p[3 * i + k]
            if (v < lo[k]) { lo[k] = v; loI[k] = i }
            if (v > hi[k]) { hi[k] = v; hiI[k] = i }
        }
        var axis = 0
        for (k in 0..2) { val s = hi[k] - lo[k]; if (s > span) { span = s; axis = k } }
        if (span <= 0) return null
        val eps = 1e-9 * span * 3
        val h = Hull(p, eps)
        // initial tetrahedron
        val i0 = loI[axis]; val i1 = hiI[axis]
        var i2 = -1; var best = 0.0
        for (i in 0 until n) {
            val d = h.lineDist2(i0, i1, i)
            if (d > best) { best = d; i2 = i }
        }
        if (i2 < 0 || best <= eps * eps) return null
        var i3 = -1; best = 0.0
        val nrm = h.normal(i0, i1, i2)
        val off = nrm[0] * p[3 * i0] + nrm[1] * p[3 * i0 + 1] + nrm[2] * p[3 * i0 + 2]
        for (i in 0 until n) {
            val d = abs(nrm[0] * p[3 * i] + nrm[1] * p[3 * i + 1] + nrm[2] * p[3 * i + 2] - off)
            if (d > best) { best = d; i3 = i }
        }
        if (i3 < 0 || best <= eps) return null
        return h.build(i0, i1, i2, i3)
    }

    private class Hull(val p: DoubleArray, val eps: Double) {
        // faces: vertex indices a, b, c (counter-clockwise seen from outside), plane n . x = d
        val fa = IntList(); val fb = IntList(); val fc = IntList()
        val fn = DoubleList(); val fd = DoubleList()
        val alive = ArrayList<Boolean>()
        val outside = ArrayList<IntList?>()
        val edges = HashMap<Long, Int>() // directed edge u->v -> face

        fun lineDist2(a: Int, b: Int, i: Int): Double {
            val ux = p[3 * b] - p[3 * a]; val uy = p[3 * b + 1] - p[3 * a + 1]; val uz = p[3 * b + 2] - p[3 * a + 2]
            val vx = p[3 * i] - p[3 * a]; val vy = p[3 * i + 1] - p[3 * a + 1]; val vz = p[3 * i + 2] - p[3 * a + 2]
            val cx = uy * vz - uz * vy; val cy = uz * vx - ux * vz; val cz = ux * vy - uy * vx
            val l2 = ux * ux + uy * uy + uz * uz
            return if (l2 == 0.0) 0.0 else (cx * cx + cy * cy + cz * cz) / l2
        }

        fun normal(a: Int, b: Int, c: Int): DoubleArray {
            val ux = p[3 * b] - p[3 * a]; val uy = p[3 * b + 1] - p[3 * a + 1]; val uz = p[3 * b + 2] - p[3 * a + 2]
            val vx = p[3 * c] - p[3 * a]; val vy = p[3 * c + 1] - p[3 * a + 1]; val vz = p[3 * c + 2] - p[3 * a + 2]
            val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            return if (l == 0.0) doubleArrayOf(0.0, 0.0, 0.0) else doubleArrayOf(nx / l, ny / l, nz / l)
        }

        fun dist(f: Int, i: Int): Double =
            fn[3 * f] * p[3 * i] + fn[3 * f + 1] * p[3 * i + 1] + fn[3 * f + 2] * p[3 * i + 2] - fd[f]

        fun key(u: Int, v: Int) = (u.toLong() shl 32) or (v.toLong() and 0xFFFFFFFFL)

        fun addFace(a: Int, b: Int, c: Int): Int {
            val f = alive.size
            val nrm = normal(a, b, c)
            fa.add(a); fb.add(b); fc.add(c)
            fn.add(nrm[0]); fn.add(nrm[1]); fn.add(nrm[2])
            fd.add(nrm[0] * p[3 * a] + nrm[1] * p[3 * a + 1] + nrm[2] * p[3 * a + 2])
            alive.add(true); outside.add(null)
            for ((u, v) in arrayOf(a to b, b to c, c to a)) {
                if (edges.put(key(u, v), f) != null) throw IllegalStateException("hull topology")
            }
            return f
        }

        fun removeFace(f: Int) {
            alive[f] = false
            val a = fa[f]; val b = fb[f]; val c = fc[f]
            edges.remove(key(a, b)); edges.remove(key(b, c)); edges.remove(key(c, a))
        }

        fun assign(i: Int, faces: IntList): Boolean {
            for (k in 0 until faces.size) {
                val f = faces[k]
                if (alive[f] && dist(f, i) > eps) {
                    val o = outside[f] ?: IntList().also { outside[f] = it }
                    o.add(i)
                    return true
                }
            }
            return false
        }

        fun build(i0: Int, i1: Int, i2: Int, i3: Int): Result? {
            val n = p.size / 3
            // orient the first face away from i3
            val nrm = normal(i0, i1, i2)
            val side = nrm[0] * (p[3 * i3] - p[3 * i0]) + nrm[1] * (p[3 * i3 + 1] - p[3 * i0 + 1]) + nrm[2] * (p[3 * i3 + 2] - p[3 * i0 + 2])
            val (a, b, c) = if (side < 0) Triple(i0, i1, i2) else Triple(i0, i2, i1)
            val first = IntList()
            first.add(addFace(a, b, c)); first.add(addFace(a, i3, b)); first.add(addFace(b, i3, c)); first.add(addFace(c, i3, a))
            for (i in 0 until n) {
                if (i == i0 || i == i1 || i == i2 || i == i3) continue
                assign(i, first)
            }
            val stack = IntList()
            for (k in 0 until first.size) if (outside[first[k]] != null) stack.add(first[k])
            var guard = 0
            while (stack.size > 0) {
                val f = stack.removeLast()
                if (!alive[f]) continue
                val pts = outside[f] ?: continue
                if (++guard > 50 * n + 1000) throw IllegalStateException("hull did not converge")
                // farthest point
                var eye = -1; var far = eps
                for (k in 0 until pts.size) { val d = dist(f, pts[k]); if (d > far) { far = d; eye = pts[k] } }
                if (eye < 0) { outside[f] = null; continue }
                // visible faces (connected to f) and the horizon
                val visible = IntList()
                val isVisible = HashSet<Int>()
                val todo = IntList(); todo.add(f); isVisible.add(f)
                while (todo.size > 0) {
                    val g = todo.removeLast()
                    visible.add(g)
                    for ((u, v) in arrayOf(fa[g] to fb[g], fb[g] to fc[g], fc[g] to fa[g])) {
                        val nb = edges[key(v, u)] ?: throw IllegalStateException("hull topology")
                        if (nb !in isVisible && dist(nb, eye) > eps) { isVisible.add(nb); todo.add(nb) }
                    }
                }
                val horizonU = IntList(); val horizonV = IntList()
                for (k in 0 until visible.size) {
                    val g = visible[k]
                    for ((u, v) in arrayOf(fa[g] to fb[g], fb[g] to fc[g], fc[g] to fa[g])) {
                        val nb = edges[key(v, u)]!!
                        if (nb !in isVisible) { horizonU.add(u); horizonV.add(v) }
                    }
                }
                val orphans = IntList()
                for (k in 0 until visible.size) {
                    val g = visible[k]
                    outside[g]?.let { o -> for (j in 0 until o.size) if (o[j] != eye) orphans.add(o[j]) }
                    outside[g] = null
                    removeFace(g)
                }
                val created = IntList()
                for (k in 0 until horizonU.size) created.add(addFace(horizonU[k], horizonV[k], eye))
                for (k in 0 until orphans.size) assign(orphans[k], created)
                for (k in 0 until created.size) if (outside[created[k]] != null) stack.add(created[k])
            }
            // volume and area relative to an inside point
            val cx = (p[3 * i0] + p[3 * i1] + p[3 * i2] + p[3 * i3]) / 4
            val cy = (p[3 * i0 + 1] + p[3 * i1 + 1] + p[3 * i2 + 1] + p[3 * i3 + 1]) / 4
            val cz = (p[3 * i0 + 2] + p[3 * i1 + 2] + p[3 * i2 + 2] + p[3 * i3 + 2]) / 4
            var vol = 0.0; var area = 0.0; var faces = 0
            val used = HashSet<Int>()
            for (f in alive.indices) {
                if (!alive[f]) continue
                faces++
                val a = fa[f]; val b = fb[f]; val c = fc[f]
                used.add(a); used.add(b); used.add(c)
                val ax = p[3 * a] - cx; val ay = p[3 * a + 1] - cy; val az = p[3 * a + 2] - cz
                val bx = p[3 * b] - cx; val by = p[3 * b + 1] - cy; val bz = p[3 * b + 2] - cz
                val qx = p[3 * c] - cx; val qy = p[3 * c + 1] - cy; val qz = p[3 * c + 2] - cz
                vol += (ax * (by * qz - bz * qy) + ay * (bz * qx - bx * qz) + az * (bx * qy - by * qx)) / 6
                val ux = bx - ax; val uy = by - ay; val uz = bz - az
                val vx = qx - ax; val vy = qy - ay; val vz = qz - az
                val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
                area += sqrt(nx * nx + ny * ny + nz * nz) / 2
            }
            return Result(max(0.0, vol), area, faces, used.size)
        }
    }
}

/** Growable int list without boxing. */
internal class IntList(capacity: Int = 16) {
    private var a = IntArray(capacity)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(a.size * 2)
        a[size++] = v
    }

    operator fun get(i: Int) = a[i]
    fun removeLast(): Int = a[--size]
    fun clear() { size = 0 }
    fun toIntArray(): IntArray = a.copyOf(size)
}

/** Growable double list without boxing. */
internal class DoubleList(capacity: Int = 16) {
    private var a = DoubleArray(capacity)
    var size = 0
        private set

    fun add(v: Double) {
        if (size == a.size) a = a.copyOf(a.size * 2)
        a[size++] = v
    }

    operator fun get(i: Int) = a[i]
    fun toDoubleArray(): DoubleArray = a.copyOf(size)
}
