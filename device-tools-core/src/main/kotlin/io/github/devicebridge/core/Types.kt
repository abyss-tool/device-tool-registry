package io.github.devicebridge.core

/** 参数类型系统：KSP 编译期由 Kotlin 类型推导，反射路径由 KType 推导，运行时统一解码。 */
sealed class ToolType {
    abstract val jsonType: String

    object TBool : ToolType() { override val jsonType = "boolean" }
    object TInt : ToolType() { override val jsonType = "integer" }
    object TLong : ToolType() { override val jsonType = "integer" }
    object TFloat : ToolType() { override val jsonType = "number" }
    object TDouble : ToolType() { override val jsonType = "number" }
    object TString : ToolType() { override val jsonType = "string" }
    data class TEnum(val values: List<String>) : ToolType() { override val jsonType = "string" }
    data class TList(val element: ToolType) : ToolType() { override val jsonType = "array" }
    data class TMap(val value: ToolType) : ToolType() { override val jsonType = "object" }
    object TJson : ToolType() { override val jsonType = "object" }

    /** 把模型传来的 JSON 值解码成 Kotlin 实参；任何不合法都抛 [ToolArgumentException]。 */
    fun decode(raw: JsonValue?, fallback: JsonValue? = null): Any? {
        val v = if (raw == null || raw is JsonValue.Null) fallback else raw
        if (v == null || v is JsonValue.Null) return null
        return when (this) {
            TBool -> (v as? JsonValue.Bool)?.value ?: mismatch(v, "boolean")
            TString, is TEnum -> {
                val s = (v as? JsonValue.Str)?.value ?: mismatch(v, "string")
                if (this is TEnum && s !in values) {
                    throw ToolArgumentException("Value '$s' is not one of $values")
                }
                s
            }
            TInt -> {
                val txt = integerText(v)
                txt.toIntOrNull() ?: throw ToolArgumentException("'$txt' is not a valid Int (or out of range)")
            }
            TLong -> {
                val txt = integerText(v)
                txt.toLongOrNull() ?: throw ToolArgumentException("'$txt' is not a valid Long (or out of range)")
            }
            TFloat -> {
                val d = floating(v)
                if (d < -Float.MAX_VALUE || d > Float.MAX_VALUE) {
                    throw ToolArgumentException("Number out of Float range")
                }
                d.toFloat()
            }
            TDouble -> floating(v)
            is TList -> {
                val arr = v as? JsonValue.Arr ?: mismatch(v, "array")
                arr.items.map { element.decode(it) }
            }
            is TMap -> {
                val obj = v as? JsonValue.Obj ?: mismatch(v, "object")
                obj.values.mapValues { (_, item) -> value.decode(item) }
            }
            TJson -> v
        }
    }

    private fun number(v: JsonValue): Number = (v as? JsonValue.Num)?.value ?: mismatch(v, "number")

    /** 整数参数只接受可无损表示的数值，避免 3.7 被悄悄变成 3、1e22 被饱和成 Long.MAX_VALUE。 */
    private fun integerText(v: JsonValue): String {
        val n = number(v)
        val txt = n.toString()
        if (n is Double || n is Float) {
            val d = n.toDouble()
            if (!d.isFinite() || d % 1.0 != 0.0) {
                throw ToolArgumentException("Expected an integer but got '$txt'")
            }
            return try {
                java.math.BigDecimal.valueOf(d).longValueExact().toString()
            } catch (e: ArithmeticException) {
                throw ToolArgumentException("Integer out of Long range: '$txt'")
            }
        }
        return txt
    }

    private fun floating(v: JsonValue): Double {
        val d = number(v).toDouble()
        if (!d.isFinite()) throw ToolArgumentException("Expected a finite number")
        return d
    }

    private fun mismatch(v: JsonValue, expected: String): Nothing =
        throw ToolArgumentException("Expected $expected but got ${Json.stringify(v)}")

    /** 生成 OpenAI / Gemini / ADK 通用的 JSON Schema 片段。 */
    fun schema(description: String, enumHint: List<String> = emptyList()): JsonValue.Obj {
        val self: ToolType = this
        return jObj {
            "type" to jsonType
            if (description.isNotEmpty()) "description" to description
            when (self) {
                TLong -> "format" to "int64"
                is TEnum -> "enum" to jArr(*self.values.toTypedArray())
                is TList -> "items" to self.element.schema("")
                is TMap -> "additionalProperties" to self.value.schema("")
                else -> {}
            }
            if (enumHint.isNotEmpty() && self !is TEnum) "enum" to jArr(*enumHint.toTypedArray())
        }
    }
}

class ToolArgumentException(message: String) : IllegalArgumentException(message)

data class ParamSpec(
    val name: String,
    val type: ToolType,
    val description: String = "",
    val required: Boolean = true,
    val defaultValue: JsonValue? = null,
    val enumValues: List<String> = emptyList(),
) {
    fun schema(): JsonValue.Obj = type.schema(description, enumValues)
}

data class ToolSpec(
    val name: String,
    val description: String,
    val group: String = "general",
    val params: List<ParamSpec> = emptyList(),
    val permissions: List<String> = emptyList(),
    val dangerous: Boolean = false,
    val requireConfirmation: Boolean = false,
    val enabledByDefault: Boolean = true,
    val minSdk: Int = 23,
    val maxSdk: Int = 9999,
    val timeoutMs: Long = 10_000L,
    val maxResultChars: Int = 16_000,
    val source: String = "generated",
    val handler: ToolHandler,
) {
    fun schema(): JsonValue.Obj = jObj {
        "type" to "object"
        "properties" to jObj {
            params.forEach { p -> values[p.name] = p.schema() }
        }
        val required = params.filter { it.required }.map { it.name }
        if (required.isNotEmpty()) "required" to jArr(*required.toTypedArray())
    }
}

fun interface ToolHandler {
    fun handle(context: ToolInvocationContext): ToolResult
}

data class ToolCall(
    val name: String,
    val arguments: JsonValue.Obj = JsonValue.Obj(emptyMap()),
    val callId: String = "",
    /** 二次调用时带上 [ToolResult.NeedsConfirmation.token] 以放行 HITL 门禁。 */
    val confirmToken: String? = null,
    val caller: String = "agent",
)

/**
 * 平台抽象。core 不引用 android.content.Context；Android 侧实现为
 * `AndroidDeviceRuntime : DeviceRuntime<Context>`。
 */
interface DeviceRuntime<out C> {
    val platformContext: C
    val sdkInt: Int
    fun hasPermission(permission: String): Boolean
    fun hasSystemFeature(feature: String): Boolean
    fun nowMillis(): Long
    fun isMainThread(): Boolean
}

/** 传入 handler 的上下文：已解码的类型安全实参 + 平台运行时。 */
class ToolInvocationContext(
    val call: ToolCall,
    val spec: ToolSpec,
    val runtime: DeviceRuntime<*>,
    val config: DeviceToolsConfig,
    val decoded: Map<String, Any?>,
) {
    inline fun <reified T> arg(name: String): T {
        val value = decoded[name]
            ?: throw ToolArgumentException("Missing required parameter '$name'")
        if (value !is T) throw ToolArgumentException("Parameter '$name' has wrong Kotlin type")
        return value
    }

    inline fun <reified T> argOrNull(name: String): T? {
        val value = decoded[name] ?: return null
        if (value !is T) throw ToolArgumentException("Parameter '$name' has wrong Kotlin type")
        return value
    }

    fun raw(name: String): JsonValue? = call.arguments[name]
    fun all(): Map<String, Any?> = decoded
}
