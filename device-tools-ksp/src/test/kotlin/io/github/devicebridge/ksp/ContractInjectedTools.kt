package io.github.devicebridge.contract

import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj

/** 仅用于验证 KSP 生成器对 @InjectDeviceContext 首参的调用代码可编译。 */
class InjectedTools(private val runtime: DeviceRuntime<*>) {
    fun injected(runtime: DeviceRuntime<*>): ToolResult = ToolResult.ok(jObj {
        "injected" to true
        "runtime_type" to (runtime.platformContext?.let { it::class.java.simpleName } ?: "null")
    })
}
