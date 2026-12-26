package io.github.devicebridge.android.providers

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import io.github.devicebridge.android.app
import io.github.devicebridge.android.deviceResult
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceTool
import io.github.devicebridge.core.DeviceToolSet
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj

@DeviceToolSet("device")
class DeviceInfoTools(private val runtime: DeviceRuntime<*>) {

    @DeviceTool(
        name = "get_device_info",
        description = "读取手机型号、厂商、系统版本与 SDK 等级。用户问「这是什么手机」「系统几」时调用。",
        group = "device",
    )
    fun getDeviceInfo(): ToolResult = deviceResult {
        ToolResult.ok(jObj {
            "manufacturer" to Build.MANUFACTURER
            "brand" to Build.BRAND
            "model" to Build.MODEL
            "device" to Build.DEVICE
            "android_release" to Build.VERSION.RELEASE
            "sdk_int" to Build.VERSION.SDK_INT
            "hardware" to Build.HARDWARE
            "host_app" to runtime.app.packageName
            "is_emulator" to (Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("Emulator"))
        })
    }

    @DeviceTool(
        name = "get_memory_info",
        description = "读取当前可用内存、总内存与低内存状态。用户问「手机卡不卡」「还剩多少内存」时调用。",
        group = "device",
    )
    fun getMemoryInfo(): ToolResult = deviceResult {
        val am = runtime.app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        ToolResult.ok(jObj {
            "available_mb" to info.availMem / 1024 / 1024
            "total_mb" to info.totalMem / 1024 / 1024
            "threshold_mb" to info.threshold / 1024 / 1024
            "low_memory" to info.lowMemory
        })
    }

    @DeviceTool(
        name = "get_display_metrics",
        description = "读取屏幕分辨率、密度与物理尺寸参数。做 UI 适配或截图规划时调用。",
        group = "device",
    )
    fun getDisplayMetrics(): ToolResult = deviceResult {
        val dm = runtime.app.resources.displayMetrics
        ToolResult.ok(jObj {
            "width_px" to dm.widthPixels
            "height_px" to dm.heightPixels
            "density" to dm.density.toDouble()
            "density_dpi" to dm.densityDpi
            "xdpi" to dm.xdpi.toDouble()
            "ydpi" to dm.ydpi.toDouble()
            "scaled_density" to dm.scaledDensity.toDouble()
        })
    }

    @DeviceTool(
        name = "get_storage_info",
        description = "读取应用数据分区的可用/总空间，以及外部存储状态。用户问「空间够不够」时调用。",
        group = "device",
    )
    fun getStorageInfo(): ToolResult = deviceResult {
        val stat = StatFs(runtime.app.filesDir.absolutePath)
        val block = stat.blockSizeLong
        ToolResult.ok(jObj {
            "available_mb" to stat.availableBlocksLong * block / 1024 / 1024
            "total_mb" to stat.blockCountLong * block / 1024 / 1024
            "external_state" to Environment.getExternalStorageState()
        })
    }
}
