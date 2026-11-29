package com.plantsplat.app.core

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Binary little-endian PLY with one `vertex` element, as written by Brush / INRIA 3DGS (x y z, scales, opacity
 * logit, rotation, SH coefficients). The file is memory-mapped, so large models don't need Java heap; only the
 * properties that are asked for are copied out. [writeSubset] copies whole vertex records byte for byte, so every
 * property survives a crop unchanged.
 */
class SplatPly private constructor(
    val file: File,
    val headerLines: List<String>,
    val count: Int,
    val stride: Int,
    private val dataOffset: Long,
    private val floatOffsets: Map<String, Int>,
    private val buffer: MappedByteBuffer,
) {
    val properties: Set<String> get() = floatOffsets.keys
    val comments: List<String> get() = headerLines.filter { it.startsWith("comment ") }.map { it.removePrefix("comment ") }

    /** One float property for all vertices. */
    fun floats(name: String): FloatArray {
        val off = floatOffsets[name] ?: throw IllegalArgumentException("${file.name}: no float property '$name'")
        val out = FloatArray(count)
        val base = dataOffset.toInt() + off
        for (i in 0 until count) out[i] = buffer.getFloat(base + i * stride)
        return out
    }

    /** Positions as x0 y0 z0 x1 y1 z1 ... */
    fun positions(): FloatArray {
        val x = floats("x"); val y = floats("y"); val z = floats("z")
        val out = FloatArray(count * 3)
        for (i in 0 until count) { out[3 * i] = x[i]; out[3 * i + 1] = y[i]; out[3 * i + 2] = z[i] }
        return out
    }

    /**
     * Writes the vertices with keep[i] == true to [dst], with the same header plus [comment] lines and the new count.
     * Runs of consecutive kept vertices are copied with one channel transfer each.
     */
    fun writeSubset(dst: File, keep: BooleanArray, comment: List<String> = emptyList()): Int {
        require(keep.size == count) { "keep mask has ${keep.size} entries for $count vertices" }
        val kept = keep.count { it }
        val header = StringBuilder()
        for (line in headerLines) {
            if (line.startsWith("element vertex")) {
                comment.forEach { header.append("comment ").append(it.replace('\n', ' ')).append('\n') }
                header.append("element vertex ").append(kept).append('\n')
            } else {
                header.append(line).append('\n')
            }
        }
        val tmp = File(dst.parentFile, dst.name + ".part")
        RandomAccessFile(file, "r").use { raf ->
            FileOutputStream(tmp).use { fos ->
                fos.write(header.toString().toByteArray(Charsets.US_ASCII))
                val src = raf.channel
                val out = fos.channel
                var i = 0
                while (i < count) {
                    if (!keep[i]) { i++; continue }
                    var j = i
                    while (j < count && keep[j]) j++
                    var pos = dataOffset + i.toLong() * stride
                    var remaining = (j - i).toLong() * stride
                    while (remaining > 0) {
                        val n = src.transferTo(pos, remaining, out)
                        if (n <= 0) throw java.io.IOException("short copy from ${file.name}")
                        pos += n; remaining -= n
                    }
                    i = j
                }
            }
        }
        if (!tmp.renameTo(dst)) { dst.delete(); if (!tmp.renameTo(dst)) throw java.io.IOException("cannot write $dst") }
        return kept
    }

    /**
     * Writes all vertices with positions transformed to s * (p - pivot) and log-scales increased by ln(s) (each
     * splat's size scales by s too); rotations, opacities and colours are unchanged. [comment] lines are added.
     */
    fun writeScaled(dst: File, s: Double, pivot: DoubleArray, comment: List<String> = emptyList()): Int {
        require(s > 0 && s.isFinite()) { "scale factor must be positive" }
        val xyz = listOf("x", "y", "z").map { floatOffsets[it] ?: throw IllegalArgumentException("no $it") }
        val scaleOffsets = listOf("scale_0", "scale_1", "scale_2").mapNotNull { floatOffsets[it] }
        val logS = kotlin.math.ln(s)
        val header = StringBuilder()
        for (line in headerLines) {
            if (line.startsWith("element vertex")) comment.forEach { header.append("comment ").append(it.replace('\n', ' ')).append('\n') }
            header.append(line).append('\n')
        }
        val tmp = File(dst.parentFile, dst.name + ".part")
        java.io.BufferedOutputStream(FileOutputStream(tmp), 1 shl 16).use { out ->
            out.write(header.toString().toByteArray(Charsets.US_ASCII))
            val rec = ByteArray(stride)
            val bb = java.nio.ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN)
            val src = buffer.duplicate()
            for (i in 0 until count) {
                (src as java.nio.Buffer).position(dataOffset.toInt() + i * stride)
                src.get(rec, 0, stride)
                for (a in 0..2) bb.putFloat(xyz[a], ((bb.getFloat(xyz[a]) - pivot[a]) * s).toFloat())
                for (o in scaleOffsets) bb.putFloat(o, (bb.getFloat(o) + logS).toFloat())
                out.write(rec)
            }
        }
        if (!tmp.renameTo(dst)) { dst.delete(); if (!tmp.renameTo(dst)) throw java.io.IOException("cannot write $dst") }
        return count
    }

    companion object {
        private val SIZES = mapOf(
            "char" to 1, "int8" to 1, "uchar" to 1, "uint8" to 1, "short" to 2, "int16" to 2, "ushort" to 2,
            "uint16" to 2, "int" to 4, "int32" to 4, "uint" to 4, "uint32" to 4, "float" to 4, "float32" to 4,
            "double" to 8, "float64" to 8,
        )

        fun open(file: File): SplatPly {
            RandomAccessFile(file, "r").use { raf ->
                val headerLines = ArrayList<String>()
                val line = StringBuilder()
                var offset = 0L
                while (true) {
                    val b = raf.read()
                    if (b < 0) throw IllegalArgumentException("${file.name}: PLY header has no end_header")
                    offset++
                    if (b == '\n'.code) {
                        val t = line.toString().trimEnd('\r')
                        headerLines += t
                        line.setLength(0)
                        if (t == "end_header") break
                        if (headerLines.size > 2000) throw IllegalArgumentException("${file.name}: PLY header too long")
                    } else {
                        line.append(b.toChar())
                    }
                }
                if (headerLines.firstOrNull() != "ply") throw IllegalArgumentException("${file.name}: not a PLY file")
                var count = -1
                var stride = 0
                var inVertex = false
                val floats = LinkedHashMap<String, Int>()
                for (h in headerLines) {
                    val p = h.trim().split(Regex("\\s+"))
                    when (p[0]) {
                        "format" -> if (p.getOrNull(1) != "binary_little_endian") {
                            throw IllegalArgumentException("${file.name}: PLY format ${p.getOrNull(1)} not supported")
                        }
                        "element" -> {
                            if (count >= 0 && p[1] != "vertex") break // later elements are ignored
                            if (p[1] != "vertex") throw IllegalArgumentException("${file.name}: first element is ${p[1]}")
                            count = p[2].toInt(); inVertex = true
                        }
                        "property" -> if (inVertex) {
                            if (p[1] == "list") throw IllegalArgumentException("${file.name}: list properties not supported")
                            val size = SIZES[p[1]] ?: throw IllegalArgumentException("${file.name}: unknown type ${p[1]}")
                            if (size == 4 && (p[1] == "float" || p[1] == "float32")) floats[p[2]] = stride
                            stride += size
                        }
                    }
                }
                if (count < 0) throw IllegalArgumentException("${file.name}: no vertex element")
                for (needed in listOf("x", "y", "z", "opacity")) {
                    if (needed !in floats) throw IllegalArgumentException("${file.name}: no float property '$needed'")
                }
                val need = offset + count.toLong() * stride
                if (raf.length() < need) {
                    throw IllegalArgumentException("${file.name}: truncated (${raf.length()} of $need bytes)")
                }
                val buf = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, need)
                buf.order(ByteOrder.LITTLE_ENDIAN)
                return SplatPly(file, headerLines, count, stride, offset, floats, buf)
            }
        }
    }
}
