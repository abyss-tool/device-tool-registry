package io.github.devicebridge.core

import kotlin.annotation.AnnotationRetention.RUNTIME
import kotlin.annotation.AnnotationTarget.CLASS
import kotlin.annotation.AnnotationTarget.FUNCTION
import kotlin.annotation.AnnotationTarget.VALUE_PARAMETER

/**
 * Android 权限字面量。放在 core 里，使注解/KSP/注册表不依赖 Android SDK，
 * 同时让 Gradle 模块与 KSP 处理器保持纯 JVM。
 */
object AndroidPermissions {
    const val READ_CLIPBOARD = "android.permission.READ_CLIPBOARD"
    const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
    const val ACCESS_FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"
    const val ACCESS_COARSE_LOCATION = "android.permission.ACCESS_COARSE_LOCATION"
    const val READ_CALENDAR = "android.permission.READ_CALENDAR"
    const val WRITE_CALENDAR = "android.permission.WRITE_CALENDAR"
    const val READ_CONTACTS = "android.permission.READ_CONTACTS"
    const val WRITE_CONTACTS = "android.permission.WRITE_CONTACTS"
    const val READ_SMS = "android.permission.READ_SMS"
    const val SEND_SMS = "android.permission.SEND_SMS"
    const val READ_PHONE_STATE = "android.permission.READ_PHONE_STATE"
    const val READ_PHONE_NUMBERS = "android.permission.READ_PHONE_NUMBERS"
    const val BLUETOOTH = "android.permission.BLUETOOTH"
    const val BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT"
    const val BLUETOOTH_SCAN = "android.permission.BLUETOOTH_SCAN"
    const val NFC = "android.permission.NFC"
    const val ACCESS_NETWORK_STATE = "android.permission.ACCESS_NETWORK_STATE"
    const val ACCESS_WIFI_STATE = "android.permission.ACCESS_WIFI_STATE"
    const val READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES"
    const val READ_MEDIA_VIDEO = "android.permission.READ_MEDIA_VIDEO"
    const val READ_MEDIA_AUDIO = "android.permission.READ_MEDIA_AUDIO"
    const val READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
    const val WRITE_EXTERNAL_STORAGE = "android.permission.WRITE_EXTERNAL_STORAGE"
    const val QUERY_ALL_PACKAGES = "android.permission.QUERY_ALL_PACKAGES"
    const val VIBRATE = "android.permission.VIBRATE"
    const val INTERNET = "android.permission.INTERNET"
}

/**
 * 把一个 Kotlin 函数声明为设备原生工具。
 *
 * 约定（由 KSP 处理器在编译期强制校验，反射扫描器在运行时做同样校验）：
 *  - 返回类型必须是 [ToolResult]（或其子类），绝不向模型抛异常；
 *  - 领域参数只使用 [ToolType] 支持的类型；
 *  - 可选的第一个参数可标注 [InjectDeviceContext]，它会被框架注入且不进入 JSON Schema；
 *  - 函数名遵循 `^[a-z][a-z0-9_]{1,63}$`，`name` 为空时由函数名转 snake_case。
 */
@MustBeDocumented
@Target(FUNCTION)
@Retention(RUNTIME)
annotation class DeviceTool(
    val name: String = "",
    val description: String,
    val group: String = "general",
    val permissions: Array<String> = [],
    /** 敏感写操作：默认关闭，需 config.allowDangerous = true 才注册。 */
    val dangerous: Boolean = false,
    /** 对接 ADK 的 FunctionTool.requiresConfirmation / 自有 HITL 门禁。 */
    val requireConfirmation: Boolean = false,
    val enabledByDefault: Boolean = true,
    val minSdk: Int = 23,
    val maxSdk: Int = 9999,
    val timeoutMs: Long = 10_000L,
    val maxResultChars: Int = 16_000,
)

/** 参数元数据。`name` 为空时取 Kotlin 形参名。 */
@MustBeDocumented
@Target(VALUE_PARAMETER)
@Retention(RUNTIME)
annotation class DeviceParam(
    val name: String = "",
    val description: String = "",
    val enumValues: Array<String> = [],
    /** JSON 字面量字符串，例如 `10`、`"all"`、`true`；非空时该参数变为可选。 */
    val defaultValue: String = "",
    /** 显式声明可选（KSP 会结合 Kotlin 可空性判断，反射路径以此为准）。 */
    val optional: Boolean = false,
)

/** 标记由框架注入、对模型不可见的参数。必须是函数第一个参数。 */
@MustBeDocumented
@Target(VALUE_PARAMETER)
@Retention(RUNTIME)
annotation class InjectDeviceContext

/**
 * 标记一组工具提供者。KSP 会为每个被标记的类生成 `ClassName(runtime)` 构造调用，
 * 因此约定构造器唯一参数为 [DeviceRuntime]。
 */
@MustBeDocumented
@Target(CLASS)
@Retention(RUNTIME)
annotation class DeviceToolSet(val group: String = "general")
