package io.github.devicebridge.core

import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

private val TOOL_NAME = Regex("^[a-z][a-z0-9_]{1,63}$")
private val PARAM_NAME = Regex("^[a-z][a-z0-9_]{0,47}$")

/**
 * 轻量 Future。刻意只依赖 java.util.concurrent 的 API 1 类，**不使用 CompletableFuture**：
 * 后者在 Android API 24 才加入，orTimeout 更是 Java 9 API，在 minSdk 23 上会直接
 * NoSuchMethodError。get() 永不抛超时异常，统一返回结构化 ToolResult。
 */
class ToolFuture internal constructor(
    private val task: FutureTask<ToolResult>,
    private val timeoutMs: Long,
    private val toolName: String,
) {
    /** 阻塞等待（含超时保护）。建议放到后台线程或直接用 [ToolRegistry.invokeAsync] 回调版。 */
    fun get(): ToolResult = try {
        task.get(timeoutMs, TimeUnit.MILLISECONDS)
    } catch (e: TimeoutException) {
        task.cancel(true)
        ToolResult.fail(ErrorCode.TIMEOUT, "工具 $toolName 超过 ${timeoutMs}ms 超时", retryable = true)
    } catch (e: CancellationException) {
        ToolResult.fail(ErrorCode.TIMEOUT, "工具 $toolName 已取消", retryable = true)
    } catch (e: ExecutionException) {
        ToolResult.fail(ErrorCode.INTERNAL_ERROR, e.cause?.message ?: "Invocation failed")
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        ToolResult.fail(ErrorCode.INTERNAL_ERROR, "Interrupted while waiting for $toolName")
    }

    fun cancel(mayInterruptIfRunning: Boolean = true): Boolean = task.cancel(mayInterruptIfRunning)
    fun isDone(): Boolean = task.isDone
    fun isCancelled(): Boolean = task.isCancelled
}

/**
 * 设备原生工具注册表。KSP 生成的静态注册表与反射扫描器产出同一类型，
 * 因此宿主可以在「零反射」与「零构建插件」之间自由切换。
 */
class ToolRegistry private constructor(
    private val byName: Map<String, ToolSpec>,
    val runtime: DeviceRuntime<*>,
    val config: DeviceToolsConfig,
) {
    private data class PendingConfirmation(val tool: String, val createdAt: Long, val sequence: Long)

    /** token → 待确认项。带 TTL、单调序号与容量上限，避免模型丢弃 token 造成无限增长。 */
    private val confirmTokens = ConcurrentHashMap<String, PendingConfirmation>()
    private val confirmSequence = java.util.concurrent.atomic.AtomicLong(0)

    fun specs(): List<ToolSpec> = byName.values.toList()

    fun names(): List<String> = byName.keys.toList()

    operator fun get(name: String): ToolSpec? = byName[name]

    /** OpenAI / 通用 function-calling 的 tools 数组。 */
    fun functionToolsSchema(): JsonValue.Arr = JsonValue.Arr(byName.values.map { spec ->
        jObj {
            "type" to "function"
            "function" to jObj {
                "name" to spec.name
                "description" to spec.description
                "parameters" to spec.schema()
            }
        }
    })

    /** Gemini / ADK FunctionDeclaration 风格的扁平声明。 */
    fun declarations(): JsonValue.Arr = JsonValue.Arr(byName.values.map { spec ->
        jObj {
            "name" to spec.name
            "description" to spec.description
            "parameters" to spec.schema()
        }
    })

    /**
     * 同步调用。所有出口（含被拦截的调用）都经过 [finish]，保证审计无遗漏、
     * 异常不穿透、结果长度受控。建议在后台线程调用，或直接用 [invokeAsync]。
     */
    fun invoke(call: ToolCall): ToolResult {
        val started = config.clock()
        val spec = byName[call.name]
            ?: return finish(call, null, started, ToolResult.fail(
                ErrorCode.UNKNOWN_TOOL,
                "Unknown tool '${call.name}'. Available: ${byName.keys.take(20)}",
            ))

        val missing = spec.permissions.filterNot { runtime.hasPermission(it) }
        if (missing.isNotEmpty() && config.permissionPolicy == PermissionPolicy.STRICT) {
            return finish(call, spec, started, ToolResult.permission(missing, "工具 ${spec.name} 需要以下权限：$missing"))
        }

        if (spec.requireConfirmation && config.confirmationPolicy == ConfirmationPolicy.REQUIRE_TOKEN) {
            pruneConfirmations(started)
            val token = call.confirmToken
            val pending = token?.let { confirmTokens[it] }
            val valid = pending != null && pending.tool == spec.name &&
                started - pending.createdAt <= config.confirmTokenTtlMs
            if (!valid) {
                if (token != null) confirmTokens.remove(token)
                val fresh = "cfm_" + UUID.randomUUID().toString().replace("-", "").take(20)
                confirmTokens[fresh] = PendingConfirmation(spec.name, started, confirmSequence.incrementAndGet())
                return finish(call, spec, started, ToolResult.NeedsConfirmation(
                    fresh, "即将执行敏感操作 ${spec.name}，请确认后带上 confirm_token 重试",
                ))
            }
            confirmTokens.remove(token) // 用后即焚，防重放
        }

        val decoded = LinkedHashMap<String, Any?>()
        try {
            spec.params.forEach { p ->
                val value = p.type.decode(call.arguments[p.name], p.defaultValue)
                if (value == null && p.required) {
                    throw ToolArgumentException("Missing required parameter '${p.name}'")
                }
                decoded[p.name] = value
            }
        } catch (e: ToolArgumentException) {
            return finish(call, spec, started,
                ToolResult.fail(ErrorCode.INVALID_ARGUMENTS, e.message ?: "Invalid arguments"))
        }

        val context = ToolInvocationContext(call, spec, runtime, config, decoded)
        val result = try {
            spec.handler.handle(context)
        } catch (e: VirtualMachineError) {
            throw e // OOM / StackOverflow 不吞，交给宿主
        } catch (e: CancellationException) {
            throw e // 协程/任务取消不应伪装成工具失败
        } catch (e: ToolArgumentException) {
            ToolResult.fail(ErrorCode.INVALID_ARGUMENTS, e.message ?: "Bad argument")
        } catch (e: SecurityException) {
            ToolResult.fail(ErrorCode.PERMISSION_DENIED, e.message ?: "Permission denied", retryable = true)
        } catch (e: UnsupportedOperationException) {
            ToolResult.fail(ErrorCode.UNSUPPORTED_ON_DEVICE, e.message ?: "Unsupported")
        } catch (e: Throwable) {
            ToolResult.Failure(
                ErrorCode.PLATFORM_ERROR,
                e.message ?: "Tool failed",
                retryable = false,
                cause = e::class.java.simpleName,
            )
        }
        return finish(call, spec, started, result)
    }

    /** 返回一个已启动的 Future；get() 自带超时保护。全链路 Java API 1，minSdk 23 可用。 */
    fun invokeAsync(call: ToolCall): ToolFuture {
        val timeout = byName[call.name]?.timeoutMs ?: 10_000L
        val task = FutureTask(Callable { invoke(call) })
        (config.executor ?: defaultExecutor).execute(task)
        return ToolFuture(task, timeout, call.name)
    }

    /**
     * 真·异步回调版：执行与超时看门狗都在后台，调用线程立即返回，且只回调一次。
     * 适合 Agent Loop / ADK 这类不能阻塞的事件循环。
     */
    fun invokeAsync(call: ToolCall, onResult: (ToolResult) -> Unit) {
        val timeout = byName[call.name]?.timeoutMs ?: 10_000L
        val once = AtomicBoolean(false)
        fun deliver(result: ToolResult) {
            if (once.compareAndSet(false, true)) onResult(result)
        }
        val watchdog = timeoutScheduler.schedule({
            deliver(ToolResult.fail(
                ErrorCode.TIMEOUT, "工具 ${call.name} 超过 ${timeout}ms 超时", retryable = true,
            ))
        }, timeout, TimeUnit.MILLISECONDS)
        (config.executor ?: defaultExecutor).execute {
            val result = try {
                invoke(call)
            } catch (e: VirtualMachineError) {
                throw e
            } catch (t: Throwable) {
                ToolResult.fail(ErrorCode.INTERNAL_ERROR, t.message ?: "Invocation failed")
            }
            watchdog.cancel(false)
            deliver(result)
        }
    }

    /** 唯一收口：截断 → 审计 → 返回。任何提前 return 都必须走这里。 */
    private fun finish(call: ToolCall, spec: ToolSpec?, started: Long, raw: ToolResult): ToolResult {
        val final = if (spec == null) raw else truncate(raw, config.maxResultCharsOverride ?: spec.maxResultChars)
        config.audit.record(
            ToolAuditEvent(
                callId = call.callId,
                tool = spec?.name ?: call.name,
                caller = call.caller,
                arguments = Json.stringify(call.arguments),
                startedAt = started,
                finishedAt = config.clock(),
                status = when (final) {
                    is ToolResult.Success -> "ok"
                    is ToolResult.Failure -> "error"
                    is ToolResult.NeedsPermission -> "permission_required"
                    is ToolResult.NeedsConfirmation -> "confirmation_required"
                    is ToolResult.Unsupported -> "unsupported"
                },
                errorCode = when (final) {
                    is ToolResult.Failure -> final.code
                    is ToolResult.NeedsPermission -> ErrorCode.PERMISSION_DENIED
                    is ToolResult.NeedsConfirmation -> ErrorCode.CONFIRMATION_REQUIRED
                    is ToolResult.Unsupported -> ErrorCode.UNSUPPORTED_ON_DEVICE
                    is ToolResult.Success -> null
                },
            ),
        )
        return final
    }

    private fun pruneConfirmations(now: Long) {
        // 不用 Collection.removeIf（Java 8 / Android API 24），改用 Iterator.remove。
        val iterator = confirmTokens.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value.createdAt > config.confirmTokenTtlMs) iterator.remove()
        }
        val cap = config.confirmTokenMaxEntries.coerceAtLeast(1)
        if (confirmTokens.size > cap) {
            // sequence 保证「最早签发」确定，createdAt 在高频调用下可能同毫秒而抖动。
            confirmTokens.entries
                .sortedBy { it.value.sequence }
                .take(confirmTokens.size - cap)
                .forEach { confirmTokens.remove(it.key) }
        }
    }

    /** 严格保证最终 JSON 长度 <= maxChars，循环折半裁剪预览，必要时降级为极简结果。 */
    private fun truncate(result: ToolResult, maxChars: Int): ToolResult {
        if (result !is ToolResult.Success) return result
        val text = Json.stringify(result.toJson())
        val budget = maxChars.coerceAtLeast(64)
        if (text.length <= budget) return result
        var preview = text.take((budget - 120).coerceAtLeast(0))
        var wrapped = wrapPreview(preview, text.length)
        while (Json.stringify(wrapped.toJson()).length > budget && preview.length > 1) {
            preview = preview.take(preview.length / 2)
            wrapped = wrapPreview(preview, text.length)
        }
        // 极端小预算：连最小包装都放不下时，只保留 truncated 标记。
        if (Json.stringify(wrapped.toJson()).length > budget) {
            wrapped = ToolResult.Success(jObj { "truncated" to true })
        }
        return wrapped
    }

    /** 不写 displayText：它会占掉 ~30 字符却只是给模型看的提示，截断场景优先保预算。 */
    private fun wrapPreview(preview: String, original: Int): ToolResult.Success = ToolResult.Success(
        jObj {
            "truncated" to true
            "original_chars" to original
            "preview" to preview
        },
    )

    class Builder(
        private val runtime: DeviceRuntime<*>,
        private val config: DeviceToolsConfig = DeviceToolsConfig(),
    ) {
        private val specs = LinkedHashMap<String, ToolSpec>()

        fun register(spec: ToolSpec): Builder = apply {
            require(TOOL_NAME.matches(spec.name)) { "Illegal tool name '${spec.name}'" }
            require(spec.description.isNotBlank()) { "Tool '${spec.name}' needs a description for the model" }
            require(spec.name !in specs) { "Duplicate tool '${spec.name}'" }
            val paramNames = spec.params.map { it.name }
            require(paramNames.size == paramNames.toSet().size) { "Duplicate parameters in '${spec.name}'" }
            spec.params.forEach { p ->
                require(PARAM_NAME.matches(p.name)) { "Illegal parameter name '${p.name}' in '${spec.name}'" }
                require(!(p.required && p.defaultValue != null)) {
                    "Parameter '${p.name}' cannot be required and have a default at once"
                }
            }
            if (config.isEnabled(spec, runtime)) specs[spec.name] = spec
        }

        fun registerAll(items: Iterable<ToolSpec>): Builder = apply { items.forEach { register(it) } }

        fun build(): ToolRegistry = ToolRegistry(LinkedHashMap(specs), runtime, config)
    }

    private companion object {
        /** daemon 线程，避免阻止 JVM / Android 进程退出。 */
        private fun factory(name: String) = ThreadFactory { runnable ->
            Thread(runnable, name).apply { isDaemon = true }
        }

        private val defaultExecutor: Executor = Executors.newCachedThreadPool(factory("dtr-tool"))
        private val timeoutScheduler: ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor(factory("dtr-timeout"))
    }
}
