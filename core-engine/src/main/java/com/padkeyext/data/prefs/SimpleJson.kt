package com.padkeyext.data.prefs

import java.util.Locale

/**
 * Hardened zero-dependency pure-Kotlin JSON parser & serializer that runs identically on Android
 * runtime AND pure JVM unit tests (where Android's `org.json.*` is stubbed out).
 *
 * Security & correctness guarantees:
 * - Enforces [MAX_DEPTH] (64) nesting cap to prevent malicious deep payloads from triggering
 *   `StackOverflowError`.
 * - Preserves integer numbers as [Long] (never coerces integers like `23` to `23.0`).
 * - Properly handles RFC 8259 escapes (`\"`, `\\`, `\/`, `\b`, `\f`, `\n`, `\r`, `\t`, `\uXXXX`)
 *   and emits compact raw UTF-8 strings (`ensure_ascii=False`) compatible with `scripts/sign_manifest.py`.
 */
object SimpleJson {

    const val MAX_DEPTH = 64

    fun parseObject(raw: String, maxDepth: Int = MAX_DEPTH): Map<String, Any?>? {
        val v = parse(raw, maxDepth)
        @Suppress("UNCHECKED_CAST")
        return v as? Map<String, Any?>
    }

    fun parseArray(raw: String, maxDepth: Int = MAX_DEPTH): List<Any?>? {
        val v = parse(raw, maxDepth)
        @Suppress("UNCHECKED_CAST")
        return v as? List<Any?>
    }

    fun parse(raw: String, maxDepth: Int = MAX_DEPTH): Any? {
        val effectiveMaxDepth = maxDepth.coerceAtLeast(1)
        val p = Parser(raw, effectiveMaxDepth)
        val res = runCatching { p.parseValue(0) }.getOrNull() ?: return null
        p.skipWs()
        return if (p.isAtEnd) res else null
    }

    fun escapeString(s: String): String {
        val sb = StringBuilder(s.length + 8)
        appendEscapedString(sb, s)
        return sb.toString()
    }

    fun appendEscapedString(sb: StringBuilder, s: String) {
        for (ch in s) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format(Locale.ROOT, "\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
    }

    /**
     * Compact RFC 8259 JSON serializer (raw UTF-8, no extra whitespace).
     * When [sortKeys] is true, object keys are emitted in lexicographical UTF-16 order.
     */
    fun stringify(value: Any?, sortKeys: Boolean = false): String {
        val sb = StringBuilder(256)
        writeJsonValue(sb, value, sortKeys)
        return sb.toString()
    }

    private fun writeJsonValue(sb: StringBuilder, value: Any?, sortKeys: Boolean) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Double -> if (value.isNaN() || value.isInfinite()) sb.append("null") else sb.append(value)
            is Float -> if (value.isNaN() || value.isInfinite()) sb.append("null") else sb.append(value)
            is Number -> sb.append(value)
            is CharSequence -> {
                sb.append('"')
                appendEscapedString(sb, value.toString())
                sb.append('"')
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                if (sortKeys) {
                    val sortedEntries = value.entries
                        .filter { it.key != null }
                        .sortedBy { it.key.toString() }
                    for ((k, v) in sortedEntries) {
                        if (!first) sb.append(',')
                        first = false
                        sb.append('"')
                        appendEscapedString(sb, k.toString())
                        sb.append("\":")
                        writeJsonValue(sb, v, sortKeys = true)
                    }
                } else {
                    for ((k, v) in value) {
                        if (k == null) continue
                        if (!first) sb.append(',')
                        first = false
                        sb.append('"')
                        appendEscapedString(sb, k.toString())
                        sb.append("\":")
                        writeJsonValue(sb, v, sortKeys = false)
                    }
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (el in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeJsonValue(sb, el, sortKeys)
                }
                sb.append(']')
            }
            is Array<*> -> {
                sb.append('[')
                value.forEachIndexed { idx, el ->
                    if (idx > 0) sb.append(',')
                    writeJsonValue(sb, el, sortKeys)
                }
                sb.append(']')
            }
            else -> {
                sb.append('"')
                appendEscapedString(sb, value.toString())
                sb.append('"')
            }
        }
    }

    // ---- Typed Value Helpers ----

    fun optString(obj: Map<String, Any?>, key: String, default: String = ""): String =
        (obj[key] as? String) ?: default

    fun optLong(obj: Map<String, Any?>, key: String, default: Long = 0L): Long =
        when (val v = obj[key]) {
            is Long -> v
            is Int -> v.toLong()
            is Short -> v.toLong()
            is Byte -> v.toLong()
            is Number -> v.toLong()
            is String -> v.trim().toLongOrNull() ?: default
            else -> default
        }

    fun optInt(obj: Map<String, Any?>, key: String, default: Int = 0): Int =
        when (val v = obj[key]) {
            is Int -> v
            is Long -> v.toInt()
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull() ?: default
            else -> default
        }

    fun optBoolean(obj: Map<String, Any?>, key: String, default: Boolean = false): Boolean =
        when (val v = obj[key]) {
            is Boolean -> v
            is String -> v.trim().toBooleanStrictOrNull() ?: default
            else -> default
        }

    @Suppress("UNCHECKED_CAST")
    fun optObject(obj: Map<String, Any?>, key: String): Map<String, Any?>? =
        obj[key] as? Map<String, Any?>

    fun optArray(obj: Map<String, Any?>, key: String): List<Any?>? =
        obj[key] as? List<Any?>

    private class Parser(private val s: String, private val maxDepth: Int) {
        private var pos = 0
        val isAtEnd: Boolean get() = pos >= s.length

        fun skipWs() {
            while (pos < s.length && isJsonWhitespace(s[pos])) pos++
        }

        private fun isJsonWhitespace(ch: Char): Boolean =
            ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch.isWhitespace()

        fun parseValue(depth: Int): Any? {
            skipWs()
            if (pos >= s.length) throw IllegalArgumentException("EOF")
            return when (s[pos]) {
                '{' -> parseObjectInternal(depth)
                '[' -> parseArrayInternal(depth)
                '"' -> parseStringInternal()
                't', 'f' -> parseBooleanInternal()
                'n' -> parseNullInternal()
                '-', in '0'..'9' -> parseNumberInternal()
                else -> throw IllegalArgumentException("Unexpected char ${s[pos]} at $pos")
            }
        }

        private fun parseObjectInternal(depth: Int): Map<String, Any?> {
            val nextDepth = depth + 1
            if (nextDepth > maxDepth) {
                throw IllegalArgumentException("JSON nesting depth exceeds $maxDepth")
            }
            pos++ // '{'
            skipWs()
            val map = LinkedHashMap<String, Any?>()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (pos < s.length) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') throw IllegalArgumentException("Expected key string at $pos")
                val key = parseStringInternal()
                skipWs()
                if (pos >= s.length || s[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
                pos++
                val value = parseValue(nextDepth)
                map[key] = value
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                    continue
                }
                if (pos < s.length && s[pos] == '}') {
                    pos++
                    return map
                }
                throw IllegalArgumentException("Expected ',' or '}' at $pos")
            }
            throw IllegalArgumentException("Unterminated object")
        }

        private fun parseArrayInternal(depth: Int): List<Any?> {
            val nextDepth = depth + 1
            if (nextDepth > maxDepth) {
                throw IllegalArgumentException("JSON nesting depth exceeds $maxDepth")
            }
            pos++ // '['
            skipWs()
            val list = ArrayList<Any?>()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (pos < s.length) {
                list.add(parseValue(nextDepth))
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                    continue
                }
                if (pos < s.length && s[pos] == ']') {
                    pos++
                    return list
                }
                throw IllegalArgumentException("Expected ',' or ']' at $pos")
            }
            throw IllegalArgumentException("Unterminated array")
        }

        private fun parseStringInternal(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val ch = s[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= s.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw IllegalArgumentException("Bad unicode escape")
                                val hex = s.substring(pos, pos + 4)
                                val codeUnit = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid hex escape \\u$hex")
                                sb.append(codeUnit.toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape \\$esc")
                        }
                    }
                    ch.code < 0x20 -> throw IllegalArgumentException("Unescaped control char ${ch.code} at ${pos - 1}")
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseBooleanInternal(): Boolean {
            return when {
                s.startsWith("true", pos) -> {
                    pos += 4
                    true
                }
                s.startsWith("false", pos) -> {
                    pos += 5
                    false
                }
                else -> throw IllegalArgumentException("Invalid boolean at $pos")
            }
        }

        private fun parseNullInternal(): Any? {
            if (s.startsWith("null", pos)) {
                pos += 4
                return null
            }
            throw IllegalArgumentException("Invalid null at $pos")
        }

        private fun parseNumberInternal(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            if (pos >= s.length || s[pos] !in '0'..'9') {
                throw IllegalArgumentException("Invalid number at $start")
            }
            while (pos < s.length && s[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < s.length && s[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= s.length || s[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid fraction at $pos")
                }
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                if (pos >= s.length || s[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid exponent at $pos")
                }
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val token = s.substring(start, pos)
            return if (isFloat) {
                val d = token.toDouble()
                if (!d.isFinite()) throw IllegalArgumentException("Non-finite number $token")
                d
            } else {
                token.toLong()
            }
        }
    }
}
