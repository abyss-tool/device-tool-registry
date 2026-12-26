package io.github.devicebridge.adk

import com.google.adk.kt.types.Schema
import com.google.adk.kt.types.Type
import io.github.devicebridge.core.ParamSpec
import io.github.devicebridge.core.ToolType

/**
 * ADK Kotlin 1.0 的 Schema 映射集中在这一处。
 * 若 ADK 后续版本调整 Schema 字段名/Type 枚举，只改本文件即可，
 * 工具实现、权限门禁与注册表完全不受影响。
 *
 * 注意：完整的类型/枚举/必填校验仍在 ToolRegistry.invoke 里执行，
 * 这里只负责给模型一份可读的调用说明书。
 */
internal fun ParamSpec.toAdkSchema(): Schema {
    // 局部 val：跨模块 public 属性无法 smart cast，用局部变量固定类型。
    val t = type
    val adkType = when (t) {
        ToolType.TBool -> Type.BOOLEAN
        ToolType.TInt, ToolType.TLong -> Type.INTEGER
        ToolType.TFloat, ToolType.TDouble -> Type.NUMBER
        ToolType.TString, is ToolType.TEnum -> Type.STRING
        is ToolType.TList -> Type.ARRAY
        is ToolType.TMap, ToolType.TJson -> Type.OBJECT
    }
    // 枚举值、可选性写进 description，避免依赖不确定的 Schema 字段。
    val hint = buildList {
        if (description.isNotBlank()) add(description)
        if (t is ToolType.TEnum) add("Allowed values: ${t.values.joinToString(", ")}")
        else if (enumValues.isNotEmpty()) add("Allowed values: ${enumValues.joinToString(", ")}")
        if (!required) add("Optional.")
        defaultValue?.let { add("Default: ${io.github.devicebridge.core.Json.stringify(it)}") }
    }.joinToString(" ")
    return Schema(type = adkType, description = hint)
}
