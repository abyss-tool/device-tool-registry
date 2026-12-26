package io.github.devicebridge.core

enum class ErrorCode {
    UNKNOWN_TOOL,
    TOOL_DISABLED,
    INVALID_ARGUMENTS,
    PERMISSION_DENIED,
    CONFIRMATION_REQUIRED,
    UNSUPPORTED_ON_DEVICE,
    TIMEOUT,
    PLATFORM_ERROR,
    INTERNAL_ERROR,
}

/**
 * 所有设备工具统一返回此类型：不向模型抛异常，让 Agent 可以基于结构化状态继续决策
 * （例如先去申请权限，再重试同一个 call）。
 */
sealed class ToolResult {
    data class Success(
        val data: JsonValue,
        val displayText: String = "",
        val metadata: Map<String, String> = emptyMap(),
    ) : ToolResult()

    data class Failure(
        val code: ErrorCode,
        val message: String,
        val retryable: Boolean = false,
        val cause: String? = null,
    ) : ToolResult()

    data class NeedsPermission(
        val permissions: List<String>,
        val rationale: String,
    ) : ToolResult()

    data class NeedsConfirmation(
        val token: String,
        val prompt: String,
    ) : ToolResult()

    data class Unsupported(val reason: String) : ToolResult()

    companion object {
        fun ok(data: JsonValue, displayText: String = ""): ToolResult = Success(data, displayText)
        fun ok(block: JsonObjectBuilder.() -> Unit): ToolResult = Success(jObj(block))
        fun fail(code: ErrorCode, message: String, retryable: Boolean = false): ToolResult =
            Failure(code, message, retryable)

        fun permission(permissions: List<String>, rationale: String): ToolResult =
            NeedsPermission(permissions, rationale)

        fun unsupported(reason: String): ToolResult = Unsupported(reason)
    }

    /** 转成模型可见的 JSON 对象，始终带 `status` 字段。 */
    fun toJson(): JsonValue.Obj = when (this) {
        is Success -> jObj {
            "status" to "ok"
            "data" to data
            if (displayText.isNotEmpty()) "display_text" to displayText
            if (metadata.isNotEmpty()) "metadata" to JsonValue.of(metadata)
        }
        is Failure -> jObj {
            "status" to "error"
            "error_code" to code.name
            "message" to message
            "retryable" to retryable
            if (cause != null) "cause" to cause
        }
        is NeedsPermission -> jObj {
            "status" to "permission_required"
            "permissions" to jArr(*permissions.toTypedArray())
            "rationale" to rationale
        }
        is NeedsConfirmation -> jObj {
            "status" to "confirmation_required"
            "confirm_token" to token
            "prompt" to prompt
        }
        is Unsupported -> jObj {
            "status" to "unsupported"
            "reason" to reason
        }
    }

    fun isSuccess(): Boolean = this is Success
}
