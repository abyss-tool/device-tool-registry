package io.github.devicebridge.core

import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private var passed = 0
private fun check(label: String, condition: Boolean) {
    if (!condition) throw AssertionError("FAILED: $label")
    passed++
    println("  PASS  $label")
}

private class FakeRuntime(
    private val granted: Set<String> = emptySet(),
    override val sdkInt: Int = 34,
) : DeviceRuntime<Any> {
    override val platformContext: Any = "fake-context"
    override fun hasPermission(permission: String) = permission in granted
    override fun hasSystemFeature(feature: String) = true
    override fun nowMillis() = 1_000L
    override fun isMainThread() = true
}

/** 反射回退路径的真实测试载体：覆盖必填/枚举/默认值/可空/注入参数各种形态。 */
class ReflectDemoTools(private val tag: String) {
    @DeviceTool(
        name = "reflect_echo",
        description = "回显文本，用于验证反射扫描路径的参数解码。",
        group = "test",
        permissions = [AndroidPermissions.READ_CLIPBOARD],
    )
    fun echo(
        @DeviceParam(name = "text", description = "文本") text: String,
        @DeviceParam(name = "count", description = "次数", defaultValue = "2", optional = true) count: Int? = 2,
        @DeviceParam(name = "mode", description = "模式", enumValues = ["a", "b"]) mode: String,
        @DeviceParam(name = "extra", description = "可选后缀", optional = true) extra: String? = null,
    ): ToolResult = ToolResult.ok(jObj {
        "out" to text.repeat(count ?: 1) + (extra ?: "")
        "mode" to mode
        "tag" to tag
    })

    @DeviceTool(name = "reflect_runtime", description = "验证 @InjectDeviceContext 注入且对模型不可见。", group = "test")
    fun withRuntime(
        @InjectDeviceContext runtime: DeviceRuntime<*>,
        @DeviceParam(name = "suffix", description = "后缀") suffix: String,
    ): ToolResult = ToolResult.ok(jObj {
        "sdk" to runtime.sdkInt
        "suffix" to suffix
    })
}

fun main() {
    println("== device-tools-core adversarial self test ==")

    // ---------- 1. JSON ----------
    val parsed = Json.parse("""{"a":1,"b":[true,null,"x\u0041"],"c":"q\"\\n"}""")
    check("json object parsed", parsed is JsonValue.Obj)
    check("json nested value", parsed["b"]?.asArrOrNull?.items?.get(2)?.asStringOrNull == "xA")
    check("json roundtrip", Json.parse(Json.stringify(parsed)) == parsed)
    check("json number as int", parsed["a"]?.asIntOrNull == 1)
    check("json builder", jObj { "k" to 3; "ok" to true }.values.size == 2)
    check("NaN becomes null", JsonValue.of(Double.NaN) is JsonValue.Null)
    check("Infinity becomes null", JsonValue.of(Float.POSITIVE_INFINITY) is JsonValue.Null)
    check("Num(NaN) stringifies to null", Json.stringify(JsonValue.Num(Double.NaN)) == "null")
    check(
        "NaN never leaks toPlain",
        JsonValue.Num(Double.NaN).toPlain() == null,
    )
    check("double 3.0 renders as 3", Json.stringify(JsonValue.Num(3.0)) == "3")
    check(
        "1e400 rejected as out of range",
        runCatching { Json.parse("1e400") }.exceptionOrNull() is JsonParseException,
    )
    check(
        "trailing content rejected",
        runCatching { Json.parse("{} {}") }.exceptionOrNull() is JsonParseException,
    )

    // ---------- 2. Type decoding ----------
    check("int decode", ToolType.TInt.decode(JsonValue.Num(7)) == 7)
    check("enum decode", ToolType.TEnum(listOf("a", "b")).decode(JsonValue.Str("a")) == "a")
    check(
        "enum rejects unknown",
        runCatching { ToolType.TEnum(listOf("a")).decode(JsonValue.Str("z")) }.exceptionOrNull() is ToolArgumentException,
    )
    check("list decode typed", ToolType.TList(ToolType.TInt).decode(jArr(1, 2, 3)) == listOf(1, 2, 3))
    check("schema type", ToolType.TEnum(listOf("x")).schema("d")["type"]?.asStringOrNull == "string")
    check("schema enum", ToolType.TEnum(listOf("x", "y")).schema("d")["enum"]?.asArrOrNull?.items?.size == 2)
    check(
        "Int overflow rejected",
        runCatching { ToolType.TInt.decode(JsonValue.Num(3_000_000_000L)) }.exceptionOrNull() is ToolArgumentException,
    )
    check(
        "fraction rejected for Int",
        runCatching { ToolType.TInt.decode(JsonValue.Num(3.7)) }.exceptionOrNull() is ToolArgumentException,
    )
    check(
        "Long overflow rejected",
        runCatching { ToolType.TLong.decode(Json.parse("99999999999999999999999")) }.exceptionOrNull()
            is ToolArgumentException,
    )

    // ---------- 3. Spec + schema ----------
    val echoSpec = ToolSpec(
        name = "echo_text",
        description = "回显一段文本，用于验证参数解码。",
        group = "test",
        params = listOf(
            ParamSpec("text", ToolType.TString, "要回显的文本", required = true),
            ParamSpec("times", ToolType.TInt, "重复次数", required = false, defaultValue = JsonValue.Num(2)),
        ),
        permissions = listOf(AndroidPermissions.READ_CLIPBOARD),
        handler = ToolHandler { ctx ->
            val text = ctx.arg<String>("text")
            val times = ctx.arg<Int>("times")
            ToolResult.ok(jObj { "result" to text.repeat(times) })
        },
    )
    val echoSchema = echoSpec.schema()
    check("spec required list", echoSchema["required"]?.asArrOrNull?.items?.size == 1)
    check("spec properties", echoSchema["properties"]?.asObjOrNull?.keys() == setOf("text", "times"))

    // ---------- 4. Registry happy path ----------
    val runtime = FakeRuntime(granted = setOf(AndroidPermissions.READ_CLIPBOARD))
    val registry = ToolRegistry.Builder(runtime).register(echoSpec).build()
    check("tool registered", registry.names() == listOf("echo_text"))
    check("happy path", registry.invoke(ToolCall("echo_text", jObj { "text" to "ab" })) is ToolResult.Success)
    check(
        "success payload",
        (registry.invoke(ToolCall("echo_text", jObj { "text" to "ab" })) as ToolResult.Success)
            .data["result"]?.asStringOrNull == "abab",
    )
    check(
        "default value applied",
        (registry.invoke(ToolCall("echo_text", jObj { "text" to "z" })) as ToolResult.Success)
            .data["result"]?.asStringOrNull == "zz",
    )
    check(
        "invalid args are structured",
        (registry.invoke(ToolCall("echo_text")) as ToolResult.Failure).code == ErrorCode.INVALID_ARGUMENTS,
    )
    check("unknown tool", (registry.invoke(ToolCall("nope")) as ToolResult.Failure).code == ErrorCode.UNKNOWN_TOOL)
    check("function schema export", registry.functionToolsSchema().items.size == 1)
    check("declarations export", registry.declarations().items.size == 1)

    val gated = ToolRegistry.Builder(FakeRuntime()).register(echoSpec).build()
    val needPerm = gated.invoke(ToolCall("echo_text", jObj { "text" to "x" }))
    check("permission gate", needPerm is ToolResult.NeedsPermission)
    check("permission json", needPerm.toJson()["status"]?.asStringOrNull == "permission_required")

    // ---------- 5. 审计：所有拦截路径都必须留痕 ----------
    val events = mutableListOf<ToolAuditEvent>()
    val audited = ToolRegistry.Builder(
        FakeRuntime(granted = setOf(AndroidPermissions.READ_CLIPBOARD)),
        DeviceToolsConfig(audit = ToolAuditSink { events += it }),
    ).register(echoSpec).build()
    audited.invoke(ToolCall("nope"))
    audited.invoke(ToolCall("echo_text"))
    audited.invoke(ToolCall("echo_text", jObj { "text" to "x" }))
    check("audit covers blocked + success (3 events)", events.size == 3)
    check("audit unknown tool", events[0].errorCode == ErrorCode.UNKNOWN_TOOL)
    check("audit invalid args", events[1].errorCode == ErrorCode.INVALID_ARGUMENTS)
    check("audit success", events[2].status == "ok" && events[2].errorCode == null)

    val permEvents = mutableListOf<ToolAuditEvent>()
    ToolRegistry.Builder(FakeRuntime(), DeviceToolsConfig(audit = ToolAuditSink { permEvents += it }))
        .register(echoSpec).build().invoke(ToolCall("echo_text", jObj { "text" to "x" }))
    check(
        "audit records permission denial",
        permEvents.single().errorCode == ErrorCode.PERMISSION_DENIED &&
            permEvents.single().status == "permission_required",
    )

    val redactedEvents = mutableListOf<ToolAuditEvent>()
    ToolRegistry.Builder(
        runtime,
        DeviceToolsConfig(audit = ToolAuditSink.redacting("text") { redactedEvents += it }),
    ).register(echoSpec).build().invoke(ToolCall("echo_text", jObj { "text" to "TOP_SECRET" }))
    check(
        "audit redacts sensitive args",
        !redactedEvents.single().arguments.contains("TOP_SECRET") &&
            redactedEvents.single().arguments.contains("<redacted>"),
    )

    // ---------- 6. dangerous + HITL token ----------
    val dangerousSpec = echoSpec.copy(
        name = "wipe_data",
        dangerous = true,
        requireConfirmation = true,
        permissions = emptyList(),
        params = emptyList(),
        maxResultChars = 90,
        handler = ToolHandler { ToolResult.ok(jObj { "result" to "x".repeat(500) }) },
    )
    check("dangerous off by default", ToolRegistry.Builder(FakeRuntime()).register(dangerousSpec).build().names().isEmpty())

    var now = 0L
    var clock: () -> Long = { now }
    val hitlEvents = mutableListOf<ToolAuditEvent>()
    val hitl = ToolRegistry.Builder(
        FakeRuntime(),
        DeviceToolsConfig(
            explicitlyEnabledTools = setOf("wipe_data"),
            confirmTokenTtlMs = 1_000L,
            confirmTokenMaxEntries = 2,
            clock = clock,
            audit = ToolAuditSink { hitlEvents += it },
        ),
    ).register(dangerousSpec).build()
    val first = hitl.invoke(ToolCall("wipe_data"))
    check("confirmation required", first is ToolResult.NeedsConfirmation)
    check("audit records confirmation gate", hitlEvents.last().errorCode == ErrorCode.CONFIRMATION_REQUIRED)
    val token = (first as ToolResult.NeedsConfirmation).token
    val second = hitl.invoke(ToolCall("wipe_data", confirmToken = token))
    check("token releases call", second is ToolResult.Success)
    check("token is single use", hitl.invoke(ToolCall("wipe_data", confirmToken = token)) is ToolResult.NeedsConfirmation)
    check(
        "truncate strictly respects budget",
        Json.stringify(second.toJson()).length <= 90,
    )
    check("truncate marks preview", (second as ToolResult.Success).data["truncated"]?.asBooleanOrNull == true)

    now = 5_000L
    val expired = hitl.invoke(ToolCall("wipe_data"))
    val staleToken = (expired as ToolResult.NeedsConfirmation).token
    now = 10_000L
    check(
        "confirm token expires (TTL)",
        hitl.invoke(ToolCall("wipe_data", confirmToken = staleToken)) is ToolResult.NeedsConfirmation,
    )
    check(
        "ADK delegation skips token gate",
        ToolRegistry.Builder(
            FakeRuntime(),
            DeviceToolsConfig(
                explicitlyEnabledTools = setOf("wipe_data"),
                confirmationPolicy = ConfirmationPolicy.DELEGATE_TO_ADK,
            ),
        ).register(dangerousSpec).build().invoke(ToolCall("wipe_data")) is ToolResult.Success,
    )

    // token 容量上限：连续申请 3 次，最老 token 应被淘汰
    val capped = ToolRegistry.Builder(
        FakeRuntime(),
        DeviceToolsConfig(explicitlyEnabledTools = setOf("wipe_data"), confirmTokenMaxEntries = 2),
    ).register(dangerousSpec).build()
    val t1 = (capped.invoke(ToolCall("wipe_data")) as ToolResult.NeedsConfirmation).token
    capped.invoke(ToolCall("wipe_data"))
    capped.invoke(ToolCall("wipe_data")) // 第 3 个 token，超出 cap=2
    check(
        "oldest token evicted by capacity cap",
        capped.invoke(ToolCall("wipe_data", confirmToken = t1)) is ToolResult.NeedsConfirmation,
    )

    // ---------- 7. 异常隔离 + 异步 ----------
    val boom = echoSpec.copy(
        name = "boom_tool", permissions = emptyList(),
        handler = ToolHandler { throw IllegalStateException("sensor exploded") },
    )
    check(
        "exception becomes structured failure",
        (ToolRegistry.Builder(FakeRuntime()).register(boom).build()
            .invoke(ToolCall("boom_tool", jObj { "text" to "x" })) as ToolResult.Failure).code == ErrorCode.PLATFORM_ERROR,
    )
    val cancelled = echoSpec.copy(
        name = "cancelled_tool", permissions = emptyList(),
        handler = ToolHandler { throw CancellationException() },
    )
    check(
        "cancellation is rethrown, not swallowed",
        runCatching {
            ToolRegistry.Builder(FakeRuntime()).register(cancelled).build()
                .invoke(ToolCall("cancelled_tool", jObj { "text" to "x" }))
        }.exceptionOrNull() is CancellationException,
    )

    val slow = echoSpec.copy(
        name = "slow_tool", permissions = emptyList(), timeoutMs = 60,
        handler = ToolHandler { Thread.sleep(400); ToolResult.ok(jObj { "result" to "late" }) },
    )
    val slowRegistry = ToolRegistry.Builder(FakeRuntime()).register(slow).build()
    val future = slowRegistry.invokeAsync(ToolCall("slow_tool", jObj { "text" to "x" }))
    check("async Future timeout", (future.get() as ToolResult.Failure).code == ErrorCode.TIMEOUT)
    check("future reports done/cancel", future.isDone())

    val callbackCount = AtomicInteger(0)
    val latch = CountDownLatch(1)
    slowRegistry.invokeAsync(ToolCall("slow_tool", jObj { "text" to "x" })) {
        callbackCount.incrementAndGet()
        latch.countDown()
    }
    check("async callback fires", latch.await(2, TimeUnit.SECONDS))
    Thread.sleep(500) // 等后台 handler 跑完，确认不会二次回调
    check("async callback delivered exactly once", callbackCount.get() == 1)

    // ---------- 8. Config filters ----------
    check(
        "group filter",
        ToolRegistry.Builder(FakeRuntime(), DeviceToolsConfig(enabledGroups = setOf("other")))
            .register(echoSpec).build().names().isEmpty(),
    )
    check(
        "disabled tool",
        ToolRegistry.Builder(FakeRuntime(), DeviceToolsConfig(disabledTools = setOf("echo_text")))
            .register(echoSpec).build().names().isEmpty(),
    )
    check(
        "minSdk filter",
        ToolRegistry.Builder(FakeRuntime(sdkInt = 28)).register(echoSpec.copy(minSdk = 33)).build().names().isEmpty(),
    )

    // ---------- 9. 反射回退路径：真跑，不是只编译 ----------
    val reflectEvents = mutableListOf<ToolAuditEvent>()
    val skipped = mutableListOf<String>()
    val reflectRegistry = ReflectiveToolScanner.scan(
        providers = listOf(ReflectDemoTools("R")),
        runtime = runtime,
        config = DeviceToolsConfig(audit = ToolAuditSink { reflectEvents += it }),
        onSkip = { where, e -> skipped += "$where: ${e.message}" },
    )
    check("reflect: no skipped declarations", skipped.isEmpty())
    check("reflect: registered both tools", reflectRegistry.names().toSet() == setOf("reflect_echo", "reflect_runtime"))
    val reflectEcho = reflectRegistry["reflect_echo"]!!
    check("reflect: enum param", reflectEcho.params.first { it.name == "mode" }.type is ToolType.TEnum)
    check("reflect: default param optional", !reflectEcho.params.first { it.name == "count" }.required)
    check("reflect: required param", reflectEcho.params.first { it.name == "text" }.required)
    check(
        "reflect: injected param hidden from schema",
        reflectRegistry["reflect_runtime"]!!.params.map { it.name } == listOf("suffix"),
    )
    val reflectResult = reflectRegistry.invoke(ToolCall("reflect_echo", jObj {
        "text" to "ab"
        "mode" to "a"
    }))
    check("reflect: handler executed", reflectResult is ToolResult.Success)
    check(
        "reflect: default applied",
        (reflectResult as ToolResult.Success).data["out"]?.asStringOrNull == "abab",
    )
    check(
        "reflect: enum enforced",
        (reflectRegistry.invoke(ToolCall("reflect_echo", jObj { "text" to "x"; "mode" to "zz" }))
                as ToolResult.Failure).code == ErrorCode.INVALID_ARGUMENTS,
    )
    val injectedResult = reflectRegistry.invoke(ToolCall("reflect_runtime", jObj { "suffix" to "!" }))
    check(
        "reflect: runtime injected",
        injectedResult is ToolResult.Success &&
            (injectedResult as ToolResult.Success).data["sdk"]?.asIntOrNull == 34,
    )
    check("reflect: audit works", reflectEvents.isNotEmpty())
    check(
        "reflect: same schema shape as generated path",
        reflectRegistry.functionToolsSchema().items.size == 2 &&
            reflectRegistry.functionToolsSchema().items.all { it["type"]?.asStringOrNull == "function" },
    )

    println("== ALL $passed CHECKS PASSED ==")
}
