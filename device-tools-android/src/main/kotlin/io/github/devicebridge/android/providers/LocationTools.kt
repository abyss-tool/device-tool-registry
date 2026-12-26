package io.github.devicebridge.android.providers

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import io.github.devicebridge.android.app
import io.github.devicebridge.android.deviceResult
import io.github.devicebridge.core.AndroidPermissions
import io.github.devicebridge.core.DeviceParam
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceTool
import io.github.devicebridge.core.DeviceToolSet
import io.github.devicebridge.core.JsonValue
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj

@DeviceToolSet("location")
class LocationTools(private val runtime: DeviceRuntime<*>) {

    private val manager: LocationManager
        get() = runtime.app.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    @DeviceTool(
        name = "get_last_location",
        description = "读取系统缓存的最近一次定位（经纬度、精度、时间、来源）。用户问「我在哪」「现在位置」时调用；不发起持续定位。",
        group = "location",
        permissions = [AndroidPermissions.ACCESS_FINE_LOCATION, AndroidPermissions.ACCESS_COARSE_LOCATION],
    )
    // 权限由宿主 Manifest 声明（库本身不注入任何 uses-permission，见模块 Manifest 的设计说明）；
    // 缺失时系统抛 SecurityException，由 deviceResult 统一转成 PERMISSION_DENIED 结构化结果。
    @android.annotation.SuppressLint("MissingPermission")
    fun getLastLocation(
        @DeviceParam(
            name = "provider",
            description = "定位来源，不传则依次尝试 gps/network/passive",
            enumValues = ["gps", "network", "passive", "fused"],
            optional = true,
        ) provider: String? = null,
    ): ToolResult = deviceResult {
        val candidates = listOfNotNull(provider, "gps", "network", "passive", "fused").distinct()
        val found: Pair<String, Location>? = candidates.firstNotNullOfOrNull { name ->
            runCatching { manager.getLastKnownLocation(name)?.let { name to it } }.getOrNull()
        }
        if (found == null) {
            return@deviceResult ToolResult.ok(jObj {
                "available" to false
                "hint" to "No cached location; ask the user to open a map app once."
            })
        }
        val (source, loc) = found
        ToolResult.ok(jObj {
            "available" to true
            "provider" to source
            "latitude" to loc.latitude
            "longitude" to loc.longitude
            "accuracy_m" to (if (loc.hasAccuracy()) loc.accuracy.toDouble() else -1.0)
            "altitude_m" to (if (loc.hasAltitude()) loc.altitude else 0.0)
            "time_millis" to loc.time
            "elapsed_realtime_millis" to (if (Build.VERSION.SDK_INT >= 17) loc.elapsedRealtimeNanos / 1_000_000 else 0L)
        })
    }

    @DeviceTool(
        name = "list_location_providers",
        description = "列出设备可用/全部的定位提供者及其状态。",
        group = "location",
    )
    fun listLocationProviders(): ToolResult = deviceResult {
        val all = manager.allProviders
        ToolResult.ok(jObj {
            "all" to JsonValue.Arr(all.map { JsonValue.Str(it) })
            "enabled" to JsonValue.Arr(all.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
                .map { JsonValue.Str(it) })
        })
    }
}
