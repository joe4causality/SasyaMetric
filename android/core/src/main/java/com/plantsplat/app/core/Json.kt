package com.plantsplat.app.core

/** Minimal JSON serializer (keeps the core module free of Android's org.json so it runs in JVM tests). */
object Json {
    fun write(value: Any?, indent: Int = 2): String = StringBuilder().also { append(it, value, indent, 0) }.toString()

    private fun append(sb: StringBuilder, v: Any?, indent: Int, level: Int) {
        when (v) {
            null -> sb.append("null")
            is String -> appendString(sb, v)
            is Boolean -> sb.append(v)
            is Double -> if (v.isFinite()) sb.append(v.toString()) else sb.append("null")
            is Float -> if (v.isFinite()) sb.append(v.toDouble().toString()) else sb.append("null")
            is Number -> sb.append(v.toString())
            is DoubleArray -> append(sb, v.toList(), indent, level)
            is IntArray -> append(sb, v.toList(), indent, level)
            is Map<*, *> -> {
                if (v.isEmpty()) { sb.append("{}"); return }
                sb.append("{")
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(",")
                    first = false
                    newline(sb, indent, level + 1)
                    appendString(sb, k.toString())
                    sb.append(if (indent > 0) ": " else ":")
                    append(sb, value, indent, level + 1)
                }
                newline(sb, indent, level)
                sb.append("}")
            }
            is Iterable<*> -> {
                val list = v.toList()
                if (list.isEmpty()) { sb.append("[]"); return }
                // Keep short numeric rows (e.g. matrix rows) on one line for readability.
                val inline = list.all { it is Number } && list.size <= 4
                sb.append("[")
                list.forEachIndexed { i, item ->
                    if (i > 0) sb.append(if (inline) ", " else ",")
                    if (!inline) newline(sb, indent, level + 1)
                    append(sb, item, indent, level + 1)
                }
                if (!inline) newline(sb, indent, level)
                sb.append("]")
            }
            else -> appendString(sb, v.toString())
        }
    }

    private fun newline(sb: StringBuilder, indent: Int, level: Int) {
        if (indent <= 0) return
        sb.append('\n')
        repeat(indent * level) { sb.append(' ') }
    }

    private fun appendString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') sb.append(String.format("\\u%04x", ch.code)) else sb.append(ch)
            }
        }
        sb.append('"')
    }
}
