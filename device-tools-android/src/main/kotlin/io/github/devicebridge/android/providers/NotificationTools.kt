package io.github.devicebridge.android.providers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import io.github.devicebridge.android.app
import io.github.devicebridge.android.deviceResult
import io.github.devicebridge.core.AndroidPermissions
import io.github.devicebridge.core.DeviceParam
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceTool
import io.github.devicebridge.core.DeviceToolSet
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj

@DeviceToolSet("notification")
class NotificationTools(private val runtime: DeviceRuntime<*>) {

    private val manager: NotificationManager
        get() = runtime.app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @DeviceTool(
        name = "post_notification",
        description = "在通知栏发一条本地通知。用户说「提醒我一下」「发个通知」时调用；不会读取他人通知。",
        group = "notification",
        permissions = [AndroidPermissions.POST_NOTIFICATIONS],
    )
    fun postNotification(
        @DeviceParam(name = "title", description = "通知标题") title: String,
        @DeviceParam(name = "body", description = "通知正文") body: String,
        @DeviceParam(name = "channel_id", description = "通知渠道 ID（Android 8+）", defaultValue = "\"agent\"", optional = true)
        channelId: String? = "agent",
        @DeviceParam(name = "notification_id", description = "通知 ID，用于后续撤销", defaultValue = "4201", optional = true)
        notificationId: Int? = 4201,
    ): ToolResult = deviceResult {
        require(title.length <= 120 && body.length <= 500) { "title/body too long" }
        val channel = channelId ?: "agent"
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(channel, "Agent", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(runtime.app, channel)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(runtime.app)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .build()
        val id = notificationId ?: 4201
        manager.notify(id, notification)
        ToolResult.ok(jObj { "posted" to true; "notification_id" to id })
    }

    @DeviceTool(
        name = "cancel_notification",
        description = "按 ID 撤销本应用发出的一条通知。",
        group = "notification",
    )
    fun cancelNotification(
        @DeviceParam(name = "notification_id", description = "通知 ID") notificationId: Int,
    ): ToolResult = deviceResult {
        manager.cancel(notificationId)
        ToolResult.ok(jObj { "cancelled" to true; "notification_id" to notificationId })
    }

    @DeviceTool(
        name = "list_captured_notifications",
        description = "读取本应用通知监听器缓存到的最近通知摘要。需要用户在系统设置里授予通知访问权，并声明 NotificationCaptureService。",
        group = "notification",
    )
    fun listCapturedNotifications(
        @DeviceParam(name = "limit", description = "最多返回条数", defaultValue = "20", optional = true)
        limit: Int? = 20,
    ): ToolResult = deviceResult {
        ToolResult.ok(jObj {
            "notifications" to NotificationCaptureService.snapshot((limit ?: 20).coerceIn(1, 50))
            "hint" to "Empty list means the notification listener is not enabled yet."
        })
    }

    @DeviceTool(
        name = "get_notification_policy",
        description = "读取本应用通知是否被允许、当前勿扰模式等级。",
        group = "notification",
    )
    fun getNotificationPolicy(): ToolResult = deviceResult {
        val enabled = if (Build.VERSION.SDK_INT >= 24) manager.areNotificationsEnabled() else true
        val filter = if (Build.VERSION.SDK_INT >= 23) manager.currentInterruptionFilter else -1
        ToolResult.ok(jObj {
            "notifications_enabled" to enabled
            "interruption_filter" to filter
        })
    }
}
