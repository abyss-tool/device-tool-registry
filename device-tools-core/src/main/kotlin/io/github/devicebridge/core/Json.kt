package io.github.devicebridge.core

/** 极简 JSON 值模型：core 不引入 kotlinx.serialization，保证 JVM/Android 双端零额外依赖。 */
sealed interface JsonValue {
    data class Obj(val values: Map<String, JsonValue>) : JsonValue {
        operator fun get(key: String): JsonValue? = values[key]
        fun keys(): Set<String> = values.keys
    }

    data class Arr(val items: List<JsonValue>) : JsonValue
    data class Str(val value: String) : JsonValue
    data class Num(val value: Number) : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    object Null : JsonValue

    companion object {
        fun of(any: Any?): JsonValue = when (any) {
            null -> Null
            is JsonValue -> any
            is String -> Str(any)
            is Boolean -> Bool(any)
            // NaN / Infinity 不是合法 JSON，直接降级为 null，绝不把 "NaN" 喂给模型。
            is Double -> if (any.isFinite()) Num(any) else Null
            is Float -> if (any.isFinite()) Num(any) else Null
            is Int -> Num(any)
            is Long -> Num(any)
            is Number -> Num(any)
            is Map<*, *> -> Obj(LinkedHashMap<String, JsonValue>().apply {
                any.forEach { (k, v) -> put(k.toString(), of(v)) }
            })
            is Iterable<*> -> Arr(any.map { of(it) })
            is Array<*> -> Arr(any.map { of(it) })
            else -> Str(any.toString())
        }
    }
}

class JsonParseException(message: String) : IllegalArgumentException(message)

object Json {
    fun parse(text: String): JsonValue {
        val parser = Parser(text)
        val value = parser.readValue()
        parser.skipWhitespace()
        if (!parser.atEnd()) throw JsonParseException("Trailing content at ${parser.pos}")
        return value
    }

    fun stringify(value: JsonValue): String = buildString { appendJson(value, this) }

    private fun appendJson(value: JsonValue, out: StringBuilder) {
        when (value) {
            is JsonValue.Null -> out.append("null")
            is JsonValue.Bool -> out.append(if (value.value) "true" else "false")
            is JsonValue.Num -> out.append(normalizeNumber(value.value))
            is JsonValue.Str -> appendString(value.value, out)
            is JsonValue.Arr -> {
                out.append('[')
                value.items.forEachIndexed { i, v -> if (i > 0) out.append(','); appendJson(v, out) }
                out.append(']')
            }
            is JsonValue.Obj -> {
                out.append('{')
                var first = true
                value.values.forEach { (k, v) ->
                    if (!first) out.append(','); first = false
                    appendString(k, out); out.append(':'); appendJson(v, out)
                }
                out.append('}')
            }
        }
    }

    private fun normalizeNumber(n: Number): String = when (n) {
        is Double, is Float -> {
            val d = n.toDouble()
            when {
                !d.isFinite() -> "null"
                // 超出 Long 范围时保留科学计数法，绝不 toLong() 饱和成错误数值。
                d % 1.0 == 0.0 && d >= -9.223372036854776E18 && d <= 9.223372036854776E18 ->
                    d.toLong().toString()
                else -> n.toString()
            }
        }
        else -> n.toString()
    }

    private fun appendString(s: String, out: StringBuilder) {
        out.append('"')
        s.forEach { ch ->
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (ch.code < 0x20) out.append("\\u%04x".format(ch.code)) else out.append(ch)
            }
        }
        out.append('"')
    }

    private class Parser(private val text: String) {
        var pos: Int = 0
            private set

        fun atEnd(): Boolean = pos >= text.length
        fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun readValue(): JsonValue {
            skipWhitespace()
            if (atEnd()) throw JsonParseException("Unexpected end of JSON")
            return when (text[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> JsonValue.Str(readString())
                't' -> { expect("true"); JsonValue.Bool(true) }
                'f' -> { expect("false"); JsonValue.Bool(false) }
                'n' -> { expect("null"); JsonValue.Null }
                else -> readNumber()
            }
        }

        private fun expect(literal: String) {
            if (!text.startsWith(literal, pos)) throw JsonParseException("Expected '$literal' at $pos")
            pos += literal.length
        }

        private fun readObject(): JsonValue.Obj {
            pos++ // {
            val map = LinkedHashMap<String, JsonValue>()
            skipWhitespace()
            if (pos < text.length && text[pos] == '}') { pos++; return JsonValue.Obj(map) }
            while (true) {
                skipWhitespace()
                if (pos >= text.length || text[pos] != '"') throw JsonParseException("Expected key at $pos")
                val key = readString()
                skipWhitespace()
                if (pos >= text.length || text[pos] != ':') throw JsonParseException("Expected ':' at $pos")
                pos++
                map[key] = readValue()
                skipWhitespace()
                if (pos >= text.length) throw JsonParseException("Unclosed object")
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return JsonValue.Obj(map) }
                    else -> throw JsonParseException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun readArray(): JsonValue.Arr {
            pos++ // [
            val list = ArrayList<JsonValue>()
            skipWhitespace()
            if (pos < text.length && text[pos] == ']') { pos++; return JsonValue.Arr(list) }
            while (true) {
                list.add(readValue())
                skipWhitespace()
                if (pos >= text.length) throw JsonParseException("Unclosed array")
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return JsonValue.Arr(list) }
                    else -> throw JsonParseException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun readString(): String {
            pos++ // opening quote
            val out = StringBuilder()
            while (pos < text.length) {
                val ch = text[pos++]
                when {
                    ch == '"' -> return out.toString()
                    ch == '\\' -> {
                        if (pos >= text.length) throw JsonParseException("Dangling escape")
                        when (val esc = text[pos++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                if (pos + 4 > text.length) throw JsonParseException("Bad unicode escape")
                                out.append(text.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw JsonParseException("Bad escape \\$esc")
                        }
                    }
                    ch.code < 0x20 -> throw JsonParseException("Control char in string")
                    else -> out.append(ch)
                }
            }
            throw JsonParseException("Unclosed string")
        }

        private fun readNumber(): JsonValue.Num {
            val start = pos
            if (text[pos] == '-') pos++
            while (pos < text.length && text[pos].isDigit()) pos++
            var floating = false
            if (pos < text.length && text[pos] == '.') {
                floating = true; pos++
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                floating = true; pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            val raw = text.substring(start, pos)
            if (raw.isEmpty() || raw == "-") throw JsonParseException("Bad number at $start")
            val n: Number = if (floating) {
                val d = raw.toDoubleOrNull() ?: throw JsonParseException("Bad number '$raw'")
                if (!d.isFinite()) throw JsonParseException("Number out of range '$raw'")
                d
            } else {
                raw.toLongOrNull()
                    ?: raw.toDoubleOrNull()?.takeIf { it.isFinite() }
                    ?: throw JsonParseException("Bad number or out of range '$raw'")
            }
            return JsonValue.Num(n)
        }
    }
}

/** `jObj { "battery" to 87; "charging" to true }` */
class JsonObjectBuilder {
    val values = LinkedHashMap<String, JsonValue>()
    infix fun String.to(value: JsonValue) { values[this] = value }
    infix fun String.to(value: String) { values[this] = JsonValue.Str(value) }
    infix fun String.to(value: Number) { values[this] = JsonValue.Num(value) }
    infix fun String.to(value: Boolean) { values[this] = JsonValue.Bool(value) }
    infix fun String.to(value: Any?) { values[this] = JsonValue.of(value) }
}

fun jObj(block: JsonObjectBuilder.() -> Unit): JsonValue.Obj =
    JsonValue.Obj(JsonObjectBuilder().apply(block).values)

fun jArr(vararg items: Any?): JsonValue.Arr = JsonValue.Arr(items.map { JsonValue.of(it) })

/** 任意 JsonValue 都可按键取值；非对象返回 null，避免到处显式 cast。 */
operator fun JsonValue.get(key: String): JsonValue? = (this as? JsonValue.Obj)?.get(key)

/** 转成可直接交给 LLM / ADK 的 JSON-native 结构（Map/List/基础类型）。 */
fun JsonValue.toPlain(): Any? = when (this) {
    is JsonValue.Obj -> values.mapValues { (_, v) -> v.toPlain() }
    is JsonValue.Arr -> items.map { it.toPlain() }
    is JsonValue.Str -> value
    is JsonValue.Num -> when (val n = value) {
        is Double -> if (n.isFinite()) n else null
        is Float -> if (n.isFinite()) n else null
        else -> n
    }
    is JsonValue.Bool -> value
    JsonValue.Null -> null
}

val JsonValue.asStringOrNull: String? get() = (this as? JsonValue.Str)?.value
val JsonValue.asBooleanOrNull: Boolean? get() = (this as? JsonValue.Bool)?.value
val JsonValue.asNumberOrNull: Number? get() = (this as? JsonValue.Num)?.value
val JsonValue.asIntOrNull: Int? get() = asNumberOrNull?.toInt()
val JsonValue.asLongOrNull: Long? get() = asNumberOrNull?.toLong()
val JsonValue.asDoubleOrNull: Double? get() = asNumberOrNull?.toDouble()
val JsonValue.asObjOrNull: JsonValue.Obj? get() = this as? JsonValue.Obj
val JsonValue.asArrOrNull: JsonValue.Arr? get() = this as? JsonValue.Arr
