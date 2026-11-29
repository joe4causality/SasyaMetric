package com.sasyaarmetric.quest

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Placement maths for the model on its stand, kept free of Spatial SDK types so it is unit-tested on the PC.
 *
 * Frames: the Quest world (Spatial SDK) is metres, +Y up, right-handed; a SasyaMetric model is metres, +Y up, origin at
 * the capture's focus point. The stand entity's origin is the centre of its top face. A "yaw" is a turn about +Y in
 * degrees; yaw 0 looks along -Z, positive yaw turns to the left (counter-clockwise seen from above).
 */
object StandMath {

    /** Unit quaternion (Hamilton convention, same component order as Spatial SDK's Quaternion(w, x, y, z)). */
    class Quat(val w: Double, val x: Double, val y: Double, val z: Double) {
        operator fun times(o: Quat) = Quat(
            w * o.w - x * o.x - y * o.y - z * o.z,
            w * o.x + x * o.w + y * o.z - z * o.y,
            w * o.y - x * o.z + y * o.w + z * o.x,
            w * o.z + x * o.y - y * o.x + z * o.w,
        )

        /** This rotation applied to [v] (q v q*). */
        fun rotate(v: DoubleArray): DoubleArray {
            // t = 2 (q.xyz x v);  v' = v + w t + q.xyz x t
            val tx = 2 * (y * v[2] - z * v[1])
            val ty = 2 * (z * v[0] - x * v[2])
            val tz = 2 * (x * v[1] - y * v[0])
            return doubleArrayOf(
                v[0] + w * tx + (y * tz - z * ty),
                v[1] + w * ty + (z * tx - x * tz),
                v[2] + w * tz + (x * ty - y * tx),
            )
        }

        fun normalized(): Quat {
            val n = sqrt(w * w + x * x + y * y + z * z)
            return if (n < 1e-12) IDENTITY else Quat(w / n, x / n, y / n, z / n)
        }

        override fun toString() = "Quat(w=%.4f, x=%.4f, y=%.4f, z=%.4f)".format(w, x, y, z)

        companion object {
            val IDENTITY = Quat(1.0, 0.0, 0.0, 0.0)
        }
    }

    fun yaw(deg: Double): Quat {
        val h = Math.toRadians(deg) / 2
        return Quat(cos(h), 0.0, sin(h), 0.0)
    }

    fun aboutX(deg: Double): Quat {
        val h = Math.toRadians(deg) / 2
        return Quat(cos(h), sin(h), 0.0, 0.0)
    }

    /** Yaw that makes -Z look along the floor direction (dx, dz). */
    fun yawLookingAlong(dx: Double, dz: Double): Double = Math.toDegrees(atan2(-dx, -dz))

    /** Yaw of [q]'s -Z axis projected on the floor (pitch and roll are ignored). */
    fun yawOf(q: Quat): Double {
        val f = q.normalized().rotate(doubleArrayOf(0.0, 0.0, -1.0))
        return if (f[0] * f[0] + f[2] * f[2] < 1e-12) 0.0 else yawLookingAlong(f[0], f[2])
    }

    /** Wraps an angle to (-180, 180]. */
    fun wrapDeg(a: Double): Double {
        var r = a % 360.0
        if (r <= -180.0) r += 360.0
        if (r > 180.0) r -= 360.0
        return r
    }

    class Placement(val position: DoubleArray, val rotation: Quat)

    /**
     * Pose of the splat entity that puts the model's base point [base] (model frame, before scaling: the centre of the
     * footprint at the soil / table surface) on [standTop], turned by [standYawDeg] + [modelYawDeg] about +Y and
     * scaled by [scale] about the model origin (world = position + rotation * (scale * p)).
     *
     * [flip] adds a 180° turn about X before everything else. It undoes a splat loader that reads PLY files as y-down
     * (the usual 3DGS / COLMAP convention), which would otherwise show a y-up SasyaMetric model upside down. With
     * the right [flip] the model is upright and [base] lands exactly on the stand.
     */
    fun splatPose(
        standTop: DoubleArray,
        standYawDeg: Double,
        modelYawDeg: Double,
        scale: Double,
        base: DoubleArray,
        flip: Boolean,
    ): Placement {
        val turn = yaw(standYawDeg + modelYawDeg)
        val rotation = if (flip) turn * aboutX(180.0) else turn
        val b = turn.rotate(doubleArrayOf(base[0] * scale, base[1] * scale, base[2] * scale))
        return Placement(doubleArrayOf(standTop[0] - b[0], standTop[1] - b[1], standTop[2] - b[2]), rotation)
    }

    /**
     * Where to put the stand when the user asks for the model "in front of me": [distance] metres ahead of the head
     * along the floor, [below] metres under eye height (never lower than 5 cm above the floor), with the side of the
     * model that faced the phone at the start of the capture turned towards the user.
     * Returns the stand's top-centre position and yaw.
     */
    fun standInFront(head: DoubleArray, forward: DoubleArray, distance: Double = 0.65, below: Double = 0.40): Pair<DoubleArray, Double> {
        var fx = forward[0]; var fz = forward[2]
        val n = sqrt(fx * fx + fz * fz)
        if (n < 1e-6) { fx = 0.0; fz = -1.0 } else { fx /= n; fz /= n }
        val p = doubleArrayOf(head[0] + fx * distance, maxOf(0.05, head[1] - below), head[2] + fz * distance)
        return p to yawLookingAlong(fx, fz)
    }

    /** Panel position: [distance] ahead and [side] metres to the left of the head, slightly below eye height. */
    fun panelInFront(head: DoubleArray, forward: DoubleArray, distance: Double = 0.55, side: Double = 0.42): DoubleArray {
        var fx = forward[0]; var fz = forward[2]
        val n = sqrt(fx * fx + fz * fz)
        if (n < 1e-6) { fx = 0.0; fz = -1.0 } else { fx /= n; fz /= n }
        // left of forward (fx, fz) on the floor is (fz, -fx)
        return doubleArrayOf(head[0] + fx * distance + fz * side, head[1] - 0.12, head[2] + fz * distance - fx * side)
    }
}
