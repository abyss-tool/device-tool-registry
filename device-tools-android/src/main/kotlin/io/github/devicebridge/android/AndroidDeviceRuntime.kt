package io.github.devicebridge.android

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Looper
import io.github.devicebridge.core.AndroidPermissions
import io.github.devicebridge.core.DeviceRuntime

/** 新权限在旧系统上的等价声明；maxSdk 用于生成带 android:maxSdkVersion 的 Manifest 片段。 */
data class LegacyPermissionRule(val legacy: String, val maxSdk: Int)

/** 平台实现：把 Android 系统能力映射到 core 的纯 JVM 抽象。 */
class AndroidDeviceRuntime(
    override val platformContext: Context,
    private val activityProvider: () -> Activity? = { null },
) : DeviceRuntime<Context> {

    override val sdkInt: Int get() = Build.VERSION.SDK_INT

    fun activity(): Activity? = activityProvider()

    override fun hasPermission(permission: String): Boolean {
        val rule = LEGACY_RULES[permission]
        // 旧系统上新权限根本不存在：回退到等价的 legacy 权限，或直接视为已满足。
        if (rule != null && sdkInt <= rule.maxSdk) return granted(rule.legacy)
        if (permission == AndroidPermissions.POST_NOTIFICATIONS && sdkInt < 33) return true
        return granted(permission)
    }

    override fun hasSystemFeature(feature: String): Boolean =
        platformContext.packageManager.hasSystemFeature(feature)

    override fun nowMillis(): Long = System.currentTimeMillis()

    override fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    private fun granted(permission: String): Boolean =
        platformContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        /** 新增设备权限在这里登记一次，运行时回退与 Manifest 生成共用同一份事实。 */
        val LEGACY_RULES: Map<String, LegacyPermissionRule> = mapOf(
            AndroidPermissions.READ_MEDIA_IMAGES to LegacyPermissionRule(AndroidPermissions.READ_EXTERNAL_STORAGE, 32),
            AndroidPermissions.READ_MEDIA_VIDEO to LegacyPermissionRule(AndroidPermissions.READ_EXTERNAL_STORAGE, 32),
            AndroidPermissions.READ_MEDIA_AUDIO to LegacyPermissionRule(AndroidPermissions.READ_EXTERNAL_STORAGE, 32),
            AndroidPermissions.BLUETOOTH_CONNECT to LegacyPermissionRule(AndroidPermissions.BLUETOOTH, 30),
            AndroidPermissions.BLUETOOTH_SCAN to LegacyPermissionRule(AndroidPermissions.BLUETOOTH, 30),
        )

        /** Android 13 之前通知不需要运行时权限，单独列出便于宿主过滤。 */
        const val NOTIFICATIONS_SINCE_SDK = 33

        @JvmStatic
        fun legacyPermissionsFor(permission: String): List<String> =
            LEGACY_RULES[permission]?.let { listOf(it.legacy) } ?: emptyList()

        /** 当前 SDK 下真正需要运行时申请的权限：旧系统换成 legacy 项，通知权限在 33 以下免申请。 */
        @JvmStatic
        fun applicablePermissions(permissions: Iterable<String>, sdkInt: Int): List<String> {
            val all = LinkedHashSet<String>()
            permissions.forEach { p ->
                val rule = LEGACY_RULES[p]
                when {
                    rule != null && sdkInt <= rule.maxSdk -> all += rule.legacy
                    p == AndroidPermissions.POST_NOTIFICATIONS && sdkInt < NOTIFICATIONS_SINCE_SDK -> Unit
                    else -> all += p
                }
            }
            return all.toList()
        }
    }
}
