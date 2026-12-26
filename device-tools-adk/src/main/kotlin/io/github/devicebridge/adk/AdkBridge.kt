package io.github.devicebridge.adk

import com.google.adk.kt.tools.FunctionTool
import com.google.adk.kt.tools.ToolContext
import com.google.adk.kt.types.FunctionDeclaration
import com.google.adk.kt.types.Schema
import com.google.adk.kt.types.Type
import io.github.devicebridge.core.ConfirmationPolicy
import io.github.devicebridge.core.DeviceToolsConfig
import io.github.devicebridge.core.JsonValue
import io.github.devicebridge.core.ToolCall
import io.github.devicebridge.core.ToolRegistry
import io.github.devicebridge.core.ToolSpec
import io.github.devicebridge.core.toPlain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 把一个设备工具包装成 ADK 的 FunctionTool。
 *
 * ADK 只负责「让模型看见并选中工具 + 原生 HITL 确认」，真正的参数解码、权限门禁、
 * 超时、结果裁剪与审计全部复用 ToolRegistry.invoke，因此同一份工具在 ADK /
 * 自定义 Agent Loop / MCP 网关里行为一致。
 */
class DeviceFunctionTool(
    private val registry: ToolRegistry,
    private val spec: ToolSpec,
) : FunctionTool(
    name = spec.name,
    description = spec.description,
    requiresConfirmation = spec.requireConfirmation,
) {

    override fun declaration(): FunctionDeclaration = FunctionDeclaration(
        name = name,
        description = description,
        parameters = Schema(
            type = Type.OBJECT,
            properties = spec.params.associate { it.name to it.toAdkSchema() },
            required = spec.params.filter { it.required }.map { it.name },
        ),
    )

    override suspend fun execute(context: ToolContext, args: Map<String, Any?>): Any =
        withContext(Dispatchers.IO) {
            val call = ToolCall(
                name = spec.name,
                arguments = JsonValue.Obj(args.mapValues { (_, v) -> JsonValue.of(v) }),
                caller = "adk",
            )
            @Suppress("UNCHECKED_CAST")
            (registry.invoke(call).toJson().toPlain() as? Map<String, Any?>) ?: emptyMap<String, Any?>()
        }
}

/**
 * `LlmAgent(..., tools = registry.asAdkTools())`
 *
 * 关键修复：HITL 只能有一个主人。若 registry 仍用 REQUIRE_TOKEN，模型会被要求
 * 自己带 confirm_token 重试，而 ADK 的 ToolConfirmation 并不会把 token 塞回 args，
 * 结果是「确认了也执行不了」。这里自动构造一个 DELEGATE_TO_ADK 策略的有效副本，
 * 让 ADK 的 requiresConfirmation 独占确认流程；权限门禁、审计、超时等配置原样保留。
 */
fun ToolRegistry.asAdkTools(): List<FunctionTool> {
    val effective: ToolRegistry =
        if (config.confirmationPolicy == ConfirmationPolicy.DELEGATE_TO_ADK) {
            this
        } else {
            ToolRegistry.Builder(
                runtime,
                config.copy(confirmationPolicy = ConfirmationPolicy.DELEGATE_TO_ADK),
            ).registerAll(specs()).build()
        }
    return effective.specs().map { DeviceFunctionTool(effective, it) }
}

/** 供宿主自检：当前 registry 接 ADK 时是否会额外创建有效副本。 */
fun DeviceToolsConfig.needsAdkPolicyOverride(): Boolean =
    confirmationPolicy != ConfirmationPolicy.DELEGATE_TO_ADK
