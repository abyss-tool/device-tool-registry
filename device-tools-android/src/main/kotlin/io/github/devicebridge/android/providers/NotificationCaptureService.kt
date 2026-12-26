package io.github.devicebridge.android.providers

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.devicebridge.core.JsonValue
import io.github.devicebridge.core.jObj

/**
 * 可选组件：库不会把它合并进宿主 Manifest。宿主若需要「读取通知」类工具，
 * 自行在 AndroidManifest.xml 声明本服务并引导用户在设置里开启通知访问权。
 *
 * <service android:name="io.github.devicebridge.android.providers.NotificationCaptureService"
 *          android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"
 *          android:exported="true">
 *   <intent-filter><action android:name="android.service.notification.NotificationListenerService" /></intent-filter>
 * </service>
 */
class NotificationCaptureService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val extras = sbn.notification.extras
        push(jObj {
            "package" to sbn.packageName
            "title" to (extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "")
            "text" to (extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "")
            "posted_millis" to sbn.postTime
            "ongoing" to ((sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        })
    }

    companion object {
        private const val MAX_CACHED = 100
        private val recent = ArrayDeque<JsonValue>()

        @Synchronized
        private fun push(value: JsonValue) {
            recent.addFirst(value)
            while (recent.size > MAX_CACHED) recent.removeLast()
        }

        @Synchronized
        fun snapshot(limit: Int): JsonValue.Arr = JsonValue.Arr(recent.take(limit))
    }
}
