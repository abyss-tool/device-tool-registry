package io.github.devicebridge.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.KSPLogger
import io.github.devicebridge.core.ToolType
import java.io.File
import java.lang.reflect.Proxy

/**
 * 生成代码契约验证：不启动 KSP 编译器插件，直接用渲染器产出真实 provider 形态的
 * GeneratedDeviceTools.kt，再由 scripts/verify-android.sh 用 kotlinc 编译它。
 *
 * 覆盖形态：无参工具 / 必填 String / 枚举 / 可空+默认值 / dangerous / 权限 / 注入参数。
 */
private fun stub(iface: Class<*>): Any = Proxy.newProxyInstance(
    iface.classLoader, arrayOf(iface),
) { _, _, _ -> null }

@Suppress("UNCHECKED_CAST")
private fun renderer(): DeviceToolProcessor = DeviceToolProcessor(
    stub(CodeGenerator::class.java) as CodeGenerator,
    stub(KSPLogger::class.java) as KSPLogger,
)

fun main(args: Array<String>) {
    val target = if (args.isNotEmpty()) File(args[0]) else File(".verify-toolchain/generated/GeneratedDeviceTools.kt")
    val prefix = "io.github.devicebridge.android.providers."

    val models = listOf(
        ToolModel(
            owner = prefix + "PowerNetworkTools",
            function = "getBatteryStatus",
            name = "get_battery_status",
            description = "读取电量百分比与充电状态。",
            group = "power",
            permissions = emptyList(),
            dangerous = false,
            requireConfirmation = false,
            enabledByDefault = true,
            minSdk = 23,
            maxSdk = 9999,
            timeoutMs = 5_000L,
            maxResultChars = 16_000,
            params = emptyList(),
            injectContext = false,
        ),
        ToolModel(
            owner = prefix + "ClipboardTools",
            function = "copyText",
            name = "copy_text",
            description = "把文本写入系统剪贴板。",
            group = "clipboard",
            permissions = emptyList(),
            dangerous = false,
            requireConfirmation = false,
            enabledByDefault = true,
            minSdk = 23,
            maxSdk = 9999,
            timeoutMs = 10_000L,
            maxResultChars = 16_000,
            params = listOf(
                ParamModel("text", "text", "要复制的文本", ToolType.TString, false, null, emptyList()),
            ),
            injectContext = false,
        ),
        ToolModel(
            owner = prefix + "SensorTools",
            function = "readSensorOnce",
            name = "read_sensor_once",
            description = "读取一次指定传感器的实时读数。",
            group = "sensors",
            permissions = emptyList(),
            dangerous = false,
            requireConfirmation = false,
            enabledByDefault = true,
            minSdk = 23,
            maxSdk = 9999,
            timeoutMs = 6_000L,
            maxResultChars = 16_000,
            params = listOf(
                ParamModel(
                    "sensorType", "sensor_type", "传感器类型",
                    ToolType.TEnum(listOf("accelerometer", "light", "proximity")),
                    false, null, listOf("accelerometer", "light", "proximity"),
                ),
                ParamModel(
                    "timeoutMs", "timeout_ms", "等待首帧的毫秒数",
                    ToolType.TLong, true, "1500", emptyList(), optional = true,
                ),
            ),
            injectContext = false,
        ),
        ToolModel(
            owner = prefix + "TelephonyTools",
            function = "sendSms",
            name = "send_sms",
            description = "直接发送一条短信。",
            group = "telephony",
            permissions = listOf("android.permission.SEND_SMS"),
            dangerous = true,
            requireConfirmation = true,
            enabledByDefault = true,
            minSdk = 23,
            maxSdk = 9999,
            timeoutMs = 10_000L,
            maxResultChars = 16_000,
            params = listOf(
                ParamModel("number", "number", "收件人号码", ToolType.TString, false, null, emptyList()),
                ParamModel("body", "body", "短信正文", ToolType.TString, false, null, emptyList()),
            ),
            injectContext = false,
        ),
        // 注入参数形态：首参不进入 Schema，handler 里传入 runtime
        ToolModel(
            owner = "io.github.devicebridge.contract.InjectedTools",
            function = "injected",
            name = "read_clipboard_injected",
            description = "读取剪贴板（契约测试用的注入参数形态）。",
            group = "clipboard",
            permissions = emptyList(),
            dangerous = false,
            requireConfirmation = false,
            enabledByDefault = true,
            minSdk = 23,
            maxSdk = 9999,
            timeoutMs = 10_000L,
            maxResultChars = 16_000,
            params = listOf(
                ParamModel("runtime", "runtime", "", ToolType.TString, false, null, emptyList()),
            ),
            injectContext = true,
        ),
    )

    val code = renderer().renderForContract(models)
    require(code.contains("object GeneratedDeviceTools")) { "render output missing registry object" }
    require(code.contains("ToolType.TEnum")) { "render output lost enum schema" }
    require(code.contains("Json.parse(")) { "render output lost default values" }
    require(code.contains("c.argOrNull<Long>")) { "render output lost nullable accessor" }
    require(code.contains("c.arg<String>(\"text\")")) { "render output lost typed accessor" }

    target.parentFile?.mkdirs()
    target.writeText(code, Charsets.UTF_8)
    println("Generated contract file: ${target.absolutePath} (${models.size} tools, ${code.length} chars)")
}
