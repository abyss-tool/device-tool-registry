package io.github.devicebridge.android.providers

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.provider.Settings
import io.github.devicebridge.android.app
import io.github.devicebridge.android.deviceResult
import io.github.devicebridge.core.DeviceParam
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceTool
import io.github.devicebridge.core.DeviceToolSet
import io.github.devicebridge.core.JsonValue
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj

@Suppress("DEPRECATION")
@DeviceToolSet("apps")
class AppTools(private val runtime: DeviceRuntime<*>) {

    private val pm: PackageManager get() = runtime.app.packageManager

    @DeviceTool(
        name = "list_installed_apps",
        description = "列出已安装应用（名称、包名、是否系统应用、是否可启动）。用户问「装了哪些 App」时调用；Android 11+ 需 <queries> 声明。",
        group = "apps",
    )
    fun listInstalledApps(
        @DeviceParam(name = "include_system", description = "是否包含系统应用", defaultValue = "false", optional = true)
        includeSystem: Boolean? = false,
        @DeviceParam(name = "limit", description = "最多返回条数", defaultValue = "50", optional = true)
        limit: Int? = 50,
    ): ToolResult = deviceResult {
        val cap = (limit ?: 50).coerceIn(1, 200)
        val list = pm.getInstalledPackages(0)
            .asSequence()
            .filter { includeSystem == true || !it.isSystemApp() }
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
            .take(cap)
            .map { pi ->
                jObj {
                    "package" to pi.packageName
                    "name" to (pi.applicationInfo?.let { pm.getApplicationLabel(it).toString() } ?: pi.packageName)
                    "version" to (pi.versionName ?: "")
                    "system" to pi.isSystemApp()
                }
            }
            .toList()
        ToolResult.ok(jObj { "count" to list.size; "apps" to JsonValue.Arr(list) })
    }

    @DeviceTool(
        name = "get_app_info",
        description = "查询单个包名对应的应用版本、安装时间与是否可启动。",
        group = "apps",
    )
    fun getAppInfo(
        @DeviceParam(name = "package_name", description = "应用包名") packageName: String,
    ): ToolResult = deviceResult {
        val pi: PackageInfo = try {
            pm.getPackageInfo(packageName, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            return@deviceResult ToolResult.fail(io.github.devicebridge.core.ErrorCode.INVALID_ARGUMENTS, "Package not found: $packageName")
        }
        ToolResult.ok(jObj {
            "package" to pi.packageName
            "version" to (pi.versionName ?: "")
            "first_install_millis" to pi.firstInstallTime
            "last_update_millis" to pi.lastUpdateTime
            "target_sdk" to (pi.applicationInfo?.targetSdkVersion ?: -1)
            "launchable" to (pm.getLaunchIntentForPackage(packageName) != null)
        })
    }

    @DeviceTool(
        name = "launch_app",
        description = "按包名启动一个应用。用户明确说「打开微信」「帮我启动相机」时调用。",
        group = "apps",
        requireConfirmation = true,
    )
    fun launchApp(
        @DeviceParam(name = "package_name", description = "应用包名") packageName: String,
    ): ToolResult = deviceResult {
        val intent = pm.getLaunchIntentForPackage(packageName)
            ?: return@deviceResult ToolResult.fail(io.github.devicebridge.core.ErrorCode.INVALID_ARGUMENTS, "No launch intent for $packageName")
        runtime.app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ToolResult.ok(jObj { "launched" to true; "package" to packageName })
    }

    @DeviceTool(
        name = "open_system_settings",
        description = "打开系统设置面板（Wi-Fi、蓝牙、定位、电池、通知等）。用户说「帮我打开蓝牙设置」时调用。",
        group = "apps",
        requireConfirmation = true,
    )
    fun openSystemSettings(
        @DeviceParam(
            name = "screen",
            description = "目标设置页",
            enumValues = ["home", "wifi", "bluetooth", "location", "battery", "notifications", "apps", "display"],
        ) screen: String,
    ): ToolResult = deviceResult {
        val action = when (screen) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "notifications" -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (screen == "notifications") {
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, runtime.app.packageName)
        }
        runtime.app.startActivity(intent)
        ToolResult.ok(jObj { "opened" to true; "screen" to screen })
    }

    private fun PackageInfo.isSystemApp(): Boolean =
        applicationInfo?.let { (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 } ?: false
}
