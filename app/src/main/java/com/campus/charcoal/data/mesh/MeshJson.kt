package com.campus.charcoal.data.mesh

/**
 * Minimal, dependency-free JSON string/object helper so [MeshEnvelope] and [MeshRelayEngine]
 * serialize and parse identically on both Android and pure JVM unit tests (without android.jar stubs).
 */
internal object MeshJson {
    fun escape(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
    }

    fun quote(value: String): String = "\"${escape(value)}\""

    fun parseObject(raw: String): Map<String, Any?>? {
        val parser = Parser(raw)
        parser.skipWs()
        val result = parser.readObject() ?: return null
        parser.skipWs()
        return if (parser.isAtEnd()) result else null
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        fun readValue(): Any? {
            skipWs()
            if (isAtEnd()) return null
            return when (src[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                else -> readNumber()
            }
        }

        fun readObject(): Map<String, Any?>? {
            if (isAtEnd() || src[pos] != '{') return null
            pos++
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (!isAtEnd() && src[pos] == '}') {
                pos++
                return map
            }
            while (!isAtEnd()) {
                skipWs()
                val key = readString() ?: return null
                skipWs()
                if (isAtEnd() || src[pos] != ':') return null
                pos++
                val value = readValue()
                map[key] = value
                skipWs()
                if (isAtEnd()) return null
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> return null
                }
            }
            return null
        }

        private fun readArray(): List<Any?>? {
            if (isAtEnd() || src[pos] != '[') return null
            pos++
            val list = ArrayList<Any?>()
            skipWs()
            if (!isAtEnd() && src[pos] == ']') {
                pos++
                return list
            }
            while (!isAtEnd()) {
                val item = readValue()
                list.add(item)
                skipWs()
                if (isAtEnd()) return null
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> return null
                }
            }
            return null
        }

        private fun readString(): String? {
            if (isAtEnd() || src[pos] != '"') return null
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) return null
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) return null
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> return null
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            return null
        }

        private fun readLiteral(expected: String, value: Any?): Any? {
            if (!src.startsWith(expected, pos)) return null
            pos += expected.length
            return value
        }

        private fun readNumber(): Long? {
            val start = pos
            if (!isAtEnd() && src[pos] == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            if (pos == start) return null
            return src.substring(start, pos).toLongOrNull()
        }
    }
}
