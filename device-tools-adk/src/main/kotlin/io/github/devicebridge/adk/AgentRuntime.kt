package io.github.devicebridge.adk

import io.github.devicebridge.core.JsonValue
import io.github.devicebridge.core.ToolCall
import io.github.devicebridge.core.ToolRegistry
import io.github.devicebridge.core.ToolSpec
import io.github.devicebridge.core.toPlain

/** 与任意 function-calling 运行时对接的最小协议（不依赖 ADK）。 */
data class AgentToolBinding(
    val name: String,
    val description: String,
    val parameters: JsonValue.Obj,
    val dangerous: Boolean,
    val requireConfirmation: Boolean,
    val invoke: (Map<String, Any?>) -> Map<String, Any?>,
)

interface AgentRuntime {
    fun register(tools: List<AgentToolBinding>)
    fun dispatch(name: String, args: Map<String, Any?>): Map<String, Any?>?
}

/** 可直接用于单测、自定义 Agent 循环或服务端转发的内存实现。 */
class InMemoryAgentRuntime : AgentRuntime {
    private val tools = LinkedHashMap<String, AgentToolBinding>()

    override fun register(tools: List<AgentToolBinding>) {
        tools.forEach { this.tools[it.name] = it }
    }

    override fun dispatch(name: String, args: Map<String, Any?>): Map<String, Any?>? =
        tools[name]?.invoke(args)

    fun names(): List<String> = tools.keys.toList()

    fun declarations(): JsonValue.Arr = JsonValue.Arr(tools.values.map {
        JsonValue.Obj(
            mapOf(
                "name" to JsonValue.Str(it.name),
                "description" to JsonValue.Str(it.description),
                "parameters" to it.parameters,
            ),
        )
    })
}

fun ToolSpec.toBinding(registry: ToolRegistry): AgentToolBinding = AgentToolBinding(
    name = name,
    description = description,
    parameters = schema(),
    dangerous = dangerous,
    requireConfirmation = requireConfirmation,
    invoke = { args ->
        val call = ToolCall(
            name = name,
            arguments = JsonValue.Obj(args.mapValues { (_, v) -> JsonValue.of(v) }),
            caller = "generic-runtime",
        )
        @Suppress("UNCHECKED_CAST")
        (registry.invoke(call).toJson().toPlain() as? Map<String, Any?>) ?: emptyMap()
    },
)

fun ToolRegistry.asAgentBindings(): List<AgentToolBinding> =
    specs().map { it.toBinding(this) }

/** 一行把设备控制面挂到任意运行时，返回 registry 便于继续接 ADK。 */
fun ToolRegistry.installInto(runtime: AgentRuntime): ToolRegistry {
    runtime.register(asAgentBindings())
    return this
}
