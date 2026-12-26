package io.github.devicebridge.core

import java.util.concurrent.Executor

enum class PermissionPolicy {
    /** 缺权限时返回 NeedsPermission，不执行工具。 */
    STRICT,
    /** 交给工具自身降级处理（例如返回部分字段）。 */
    BEST_EFFORT,
}

enum class ConfirmationPolicy {
    /** 由本库发 token，二次调用带 token 才放行。适合通用 Agent Loop。 */
    REQUIRE_TOKEN,
    /** 库层直接放行，由 ADK FunctionTool.requiresConfirmation 负责 HITL。接 ADK 时推荐。 */
    DELEGATE_TO_ADK,
    /** 全部自动批准（仅测试环境使用）。 */
    AUTO_APPROVE,
}

data class ToolAuditEvent(
    val callId: String,
    val tool: String,
    val caller: String,
    val arguments: String,
    val startedAt: Long,
    val finishedAt: Long,
    val status: String,
    val errorCode: ErrorCode? = null,
)

fun interface ToolAuditSink {
    fun record(event: ToolAuditEvent)

    companion object {
        val NO_OP = ToolAuditSink { }
        /** 敏感参数名不落日志，例如短信正文、剪贴板内容。 */
        fun redacting(vararg sensitiveKeys: String, delegate: (ToolAuditEvent) -> Unit): ToolAuditSink =
            ToolAuditSink { event ->
                var args = event.arguments
                sensitiveKeys.forEach { key ->
                    args = Regex("\"$key\"\\s*:\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|[^,}\\]]+)")
                        .replace(args) { "\"$key\":\"<redacted>\"" }
                }
                delegate(event.copy(arguments = args))
            }
    }
}

data class DeviceToolsConfig(
    /** 为空表示注册全部 group；非空则只注册列出的 group。 */
    val enabledGroups: Set<String> = emptySet(),
    val disabledTools: Set<String> = emptySet(),
    /** 显式开启 dangerous 或 enabledByDefault=false 的工具。 */
    val explicitlyEnabledTools: Set<String> = emptySet(),
    val allowDangerous: Boolean = false,
    val permissionPolicy: PermissionPolicy = PermissionPolicy.STRICT,
    val confirmationPolicy: ConfirmationPolicy = ConfirmationPolicy.REQUIRE_TOKEN,
    /** HITL token 有效期；过期后必须重新申请。 */
    val confirmTokenTtlMs: Long = 300_000L,
    /** 未消费 token 的最大存量，防止模型丢弃 token 造成无限增长。 */
    val confirmTokenMaxEntries: Int = 256,
    val maxResultCharsOverride: Int? = null,
    val audit: ToolAuditSink = ToolAuditSink.NO_OP,
    val executor: Executor? = null,
    val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun isEnabled(spec: ToolSpec, runtime: DeviceRuntime<*>): Boolean {
        if (spec.name in disabledTools) return false
        if (runtime.sdkInt !in spec.minSdk..spec.maxSdk) return false
        if (enabledGroups.isNotEmpty() && spec.group !in enabledGroups && spec.name !in explicitlyEnabledTools) return false
        if (!spec.enabledByDefault && spec.name !in explicitlyEnabledTools) return false
        if (spec.dangerous && !allowDangerous && spec.name !in explicitlyEnabledTools) return false
        return true
    }
}
