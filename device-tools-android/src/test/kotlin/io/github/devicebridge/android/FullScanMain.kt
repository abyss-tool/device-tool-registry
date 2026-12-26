package io.github.devicebridge.android

import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceToolsConfig
import io.github.devicebridge.core.Json
import io.github.devicebridge.core.ReflectiveToolScanner
import io.github.devicebridge.core.get

/** 只用于验证反射回退路径；不调用任何 Android API，因此可在纯 JVM + android-all stub 上跑。 */
private class ScanRuntime(override val sdkInt: Int = 34) : DeviceRuntime<Any> {
    override val platformContext: Any = "scan-only"
    override fun hasPermission(permission: String) = true
    override fun hasSystemFeature(feature: String) = false
    override fun nowMillis() = 0L
    override fun isMainThread() = true
}

fun main() {
    val runtime = ScanRuntime()
    val skipped = mutableListOf<String>()
    fun scan(config: DeviceToolsConfig) = ReflectiveToolScanner.scan(
        providers = DeviceTools.defaultProviders(runtime),
        runtime = runtime,
        config = config,
        onSkip = { where, error -> skipped += "$where: ${error.message}" },
    )

    // 默认配置恰好过滤掉 4 个 dangerous 工具；显式放行后应恢复全部 50 个。
    val strict = scan(DeviceToolsConfig())
    check(strict.names().size == 46) { "Default config should expose 46 tools, got ${strict.names().size}" }
    check(strict.specs().none { it.dangerous }) { "dangerous tools leaked into default registry" }

    val registry = scan(DeviceToolsConfig(allowDangerous = true))
    check(skipped.isEmpty()) { "Reflected declarations were skipped:\n${skipped.joinToString("\n")}" }
    check(registry.names().size == 50) { "Expected 50 device tools, got ${registry.names().size}" }
    check(registry.names().size == registry.names().toSet().size) { "Duplicate tool names" }
    check(registry.specs().count { it.dangerous } == 4) { "Expected 4 dangerous tools" }

    registry.specs().forEach { spec ->
        check(spec.description.isNotBlank()) { "${spec.name} has empty description" }
        check(Json.parse(Json.stringify(spec.schema()))["type"] != null) { "${spec.name} schema invalid" }
        check(spec.source == "reflect") { "${spec.name} lost its source tag" }
        spec.params.forEach { p ->
            check(p.name.isNotBlank()) { "${spec.name} has a blank param name" }
        }
    }

    val permissionCount = registry.specs().flatMap { it.permissions }.distinct().size
    val dangerous = registry.specs().count { it.dangerous }
    val confirm = registry.specs().count { it.requireConfirmation }
    println(
        "Full reflective scan OK: ${registry.names().size} tools, " +
            "${registry.specs().sumOf { it.params.size }} params, " +
            "$permissionCount permissions, $dangerous dangerous, $confirm confirmation-gated",
    )
}
