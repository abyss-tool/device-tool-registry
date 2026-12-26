package io.github.devicebridge.android.providers

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.AlarmClock
import io.github.devicebridge.android.app
import io.github.devicebridge.android.deviceResult
import io.github.devicebridge.core.AndroidPermissions
import io.github.devicebridge.core.DeviceParam
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceTool
import io.github.devicebridge.core.DeviceToolSet
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj

@Suppress("DEPRECATION")
@DeviceToolSet("actions")
class SystemActionTools(private val runtime: DeviceRuntime<*>) {

    @DeviceTool(
        name = "set_alarm",
        description = "通过系统时钟应用预设定一个闹钟（打开确认界面，不静默写入）。用户说「早上 7 点叫我」时调用。",
        group = "actions",
        requireConfirmation = true,
    )
    fun setAlarm(
        @DeviceParam(name = "hour", description = "小时，0-23") hour: Int,
        @DeviceParam(name = "minute", description = "分钟，0-59") minute: Int,
        @DeviceParam(name = "message", description = "闹钟标签", optional = true) message: String? = null,
    ): ToolResult = deviceResult {
        require(hour in 0..23 && minute in 0..59) { "hour/minute out of range" }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!message.isNullOrBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, message.take(60))
        runtime.app.startActivity(intent)
        ToolResult.ok(jObj { "alarm_ui_opened" to true; "hour" to hour; "minute" to minute })
    }

    @DeviceTool(
        name = "share_text",
        description = "打开系统分享面板分享一段文本。用户说「把这段发出去」「分享给朋友」时调用。",
        group = "actions",
        requireConfirmation = true,
    )
    fun shareText(
        @DeviceParam(name = "text", description = "要分享的文本") text: String,
        @DeviceParam(name = "title", description = "分享面板标题", optional = true) title: String? = null,
    ): ToolResult = deviceResult {
        require(text.isNotBlank() && text.length <= 5000) { "text must be 1..5000 chars" }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (!title.isNullOrBlank()) putExtra(Intent.EXTRA_TITLE, title)
        }
        val chooser = Intent.createChooser(send, title ?: "Share via")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runtime.app.startActivity(chooser)
        ToolResult.ok(jObj { "share_opened" to true; "chars" to text.length })
    }

    @DeviceTool(
        name = "open_url",
        description = "用系统浏览器打开一个 http/https 链接。用户说「打开这个网页」时调用。",
        group = "actions",
        requireConfirmation = true,
    )
    fun openUrl(
        @DeviceParam(name = "url", description = "http 或 https 链接") url: String,
    ): ToolResult = deviceResult {
        val uri = Uri.parse(url)
        require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()) { "Only http/https URLs are allowed" }
        runtime.app.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ToolResult.ok(jObj { "opened" to true; "url" to url })
    }

    @DeviceTool(
        name = "vibrate",
        description = "让手机振动一小段时间，用于静默提示。",
        group = "actions",
        permissions = [AndroidPermissions.VIBRATE],
    )
    // 权限由宿主 Manifest 声明（库本身不注入任何 uses-permission，见模块 Manifest 的设计说明）；
    // 缺失时系统抛 SecurityException，由 deviceResult 统一转成 PERMISSION_DENIED 结构化结果。
    @android.annotation.SuppressLint("MissingPermission")
    fun vibrate(
        @DeviceParam(name = "duration_ms", description = "振动时长，50-2000 毫秒", defaultValue = "200", optional = true)
        durationMs: Long? = 200,
    ): ToolResult = deviceResult {
        val ms = (durationMs ?: 200).coerceIn(50, 2_000)
        val vibrator = runtime.app.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (!vibrator.hasVibrator()) {
            return@deviceResult ToolResult.unsupported("Device has no vibrator")
        }
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            vibrator.vibrate(ms)
        }
        ToolResult.ok(jObj { "vibrated_ms" to ms })
    }
}
