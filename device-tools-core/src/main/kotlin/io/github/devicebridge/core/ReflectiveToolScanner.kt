package io.github.devicebridge.core

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type

/**
 * 无 KSP 时的回退路径：只用 Java 反射 + RUNTIME 注解，不依赖 kotlin-reflect、
 * 不依赖 Android SDK（因此可以在纯 JVM 上被真实运行测试覆盖）。
 *
 * 与 KSP 生成结果产出同一个 [ToolRegistry]，权限/HITL/超时/审计行为完全一致。
 * 限制：反射看不到 Kotlin 形参名，所以每个领域参数必须显式写 `@DeviceParam(name=...)`；
 * Kotlin 非空基本信息在 JVM 上丢失，可选性以 `optional` / `defaultValue` 为准。
 */
object ReflectiveToolScanner {

    fun scan(
        providers: List<Any>,
        runtime: DeviceRuntime<*>,
        config: DeviceToolsConfig = DeviceToolsConfig(),
        onSkip: (String, Throwable) -> Unit = { _, _ -> },
    ): ToolRegistry {
        val builder = ToolRegistry.Builder(runtime, config)
        providers.forEach { provider ->
            provider.javaClass.declaredMethods.forEach { method ->
                if (method.getAnnotation(DeviceTool::class.java) == null) return@forEach
                runCatching { register(builder, provider, method) }
                    .onFailure { onSkip("${provider.javaClass.simpleName}.${method.name}", it) }
            }
        }
        return builder.build()
    }

    private fun register(builder: ToolRegistry.Builder, provider: Any, method: Method) {
        method.isAccessible = true
        val ann = method.getAnnotation(DeviceTool::class.java)
        if (!ToolResult::class.java.isAssignableFrom(method.returnType)) {
            throw IllegalArgumentException("@DeviceTool method must return ToolResult, got ${method.returnType}")
        }

        val paramSpecs = mutableListOf<ParamSpec>()
        val binders = mutableListOf<(Map<String, Any?>) -> Any?>()
        val injectedFlags = mutableListOf<Boolean>()

        method.parameters.forEachIndexed { index, p ->
            val annotations = method.parameterAnnotations[index].toList()
            if (annotations.any { it is InjectDeviceContext }) {
                require(index == 0) { "@InjectDeviceContext must be the first parameter" }
                injectedFlags += true
                binders += { null }
                return@forEachIndexed
            }
            injectedFlags += false
            val pa = annotations.filterIsInstance<DeviceParam>().firstOrNull()
            val exposed = pa?.name?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException(
                    "Parameter #$index of ${method.name} needs @DeviceParam(name=...) in reflective mode",
                )
            val enumValues = pa.enumValues.toList().filter { it.isNotEmpty() }
            val type = javaToToolType(p.type, p.parameterizedType, enumValues)
                ?: throw IllegalArgumentException("Unsupported parameter type ${p.type} on '$exposed'")
            val defJson = pa.defaultValue.takeIf { it.isNotBlank() }?.let { text ->
                runCatching { Json.parse(text) }.getOrElse {
                    throw IllegalArgumentException("defaultValue of '$exposed' is not valid JSON: $text")
                }
            }
            val required = !pa.optional && defJson == null
            paramSpecs += ParamSpec(exposed, type, pa.description, required, defJson, enumValues)
            // Kotlin 非空原始类型在 JVM 上是 primitive；可选参数缺值时补零值，
            // 否则 Method.invoke 会因 null → int 抛 IllegalArgumentException。
            binders += { decoded ->
                val value = decoded[exposed]
                if (value == null && p.type.isPrimitive) zeroFor(p.type) else value
            }
        }

        val name = ann.name.ifEmpty { toSnakeCase(method.name) }
        val spec = ToolSpec(
            name = name,
            description = ann.description,
            group = ann.group,
            params = paramSpecs,
            permissions = ann.permissions.toList(),
            dangerous = ann.dangerous,
            requireConfirmation = ann.requireConfirmation,
            enabledByDefault = ann.enabledByDefault,
            minSdk = ann.minSdk,
            maxSdk = ann.maxSdk,
            timeoutMs = ann.timeoutMs,
            maxResultChars = ann.maxResultChars,
            source = "reflect",
            handler = ToolHandler { c ->
                val args = binders.mapIndexed { i, binder ->
                    if (injectedFlags[i]) c.runtime else binder(c.decoded)
                }.toTypedArray()
                try {
                    method.invoke(provider, *args) as? ToolResult
                        ?: ToolResult.fail(ErrorCode.INTERNAL_ERROR, "${method.name} did not return ToolResult")
                } catch (e: InvocationTargetException) {
                    val target = e.targetException
                    if (target is VirtualMachineError) throw target
                    ToolResult.Failure(
                        ErrorCode.PLATFORM_ERROR,
                        target?.message ?: "Tool threw",
                        cause = target?.javaClass?.simpleName,
                    )
                } catch (e: Throwable) {
                    ToolResult.fail(ErrorCode.INTERNAL_ERROR, e.message ?: "Invocation failed")
                }
            },
        )
        builder.register(spec)
    }

    private fun zeroFor(clazz: Class<*>): Any = when (clazz) {
        java.lang.Boolean.TYPE -> false
        java.lang.Integer.TYPE -> 0
        java.lang.Long.TYPE -> 0L
        java.lang.Float.TYPE -> 0f
        java.lang.Double.TYPE -> 0.0
        java.lang.Short.TYPE -> 0.toShort()
        java.lang.Byte.TYPE -> 0.toByte()
        java.lang.Character.TYPE -> '\u0000'
        else -> 0
    }

    private fun javaToToolType(clazz: Class<*>, generic: Type, enumValues: List<String>): ToolType? {
        if (enumValues.isNotEmpty() && clazz == String::class.java) return ToolType.TEnum(enumValues)
        return when {
            clazz == Boolean::class.javaPrimitiveType || clazz == Boolean::class.javaObjectType -> ToolType.TBool
            clazz == Int::class.javaPrimitiveType || clazz == Int::class.javaObjectType -> ToolType.TInt
            clazz == Long::class.javaPrimitiveType || clazz == Long::class.javaObjectType -> ToolType.TLong
            clazz == Float::class.javaPrimitiveType || clazz == Float::class.javaObjectType -> ToolType.TFloat
            clazz == Double::class.javaPrimitiveType || clazz == Double::class.javaObjectType -> ToolType.TDouble
            clazz == String::class.java -> ToolType.TString
            java.util.List::class.java.isAssignableFrom(clazz) -> {
                val arg = (generic as? ParameterizedType)?.actualTypeArguments?.firstOrNull()
                arg?.let { javaToToolType(erase(it), it, emptyList()) }?.let { ToolType.TList(it) }
            }
            java.util.Map::class.java.isAssignableFrom(clazz) -> {
                val arg = (generic as? ParameterizedType)?.actualTypeArguments?.getOrNull(1)
                arg?.let { javaToToolType(erase(it), it, emptyList()) }?.let { ToolType.TMap(it) }
            }
            JsonValue::class.java.isAssignableFrom(clazz) -> ToolType.TJson
            else -> null
        }
    }

    private fun erase(type: Type): Class<*> = when (type) {
        is Class<*> -> type
        is ParameterizedType -> type.rawType as? Class<*> ?: Any::class.java
        else -> Any::class.java
    }

    private fun toSnakeCase(s: String): String = buildString {
        s.forEach { ch ->
            if (ch.isUpperCase() && isNotEmpty()) append('_')
            append(ch.lowercaseChar())
        }
    }
}
