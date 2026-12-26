package io.github.devicebridge.android.providers

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import io.github.devicebridge.android.app
import io.github.devicebridge.android.deviceResult
import io.github.devicebridge.core.AndroidPermissions
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceTool
import io.github.devicebridge.core.DeviceToolSet
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj

@DeviceToolSet("power")
class PowerNetworkTools(private val runtime: DeviceRuntime<*>) {

    @DeviceTool(
        name = "get_battery_status",
        description = "读取电量百分比、充电状态与充电方式。用户问「还有多少电」「在充电吗」时调用。",
        group = "power",
    )
    fun getBatteryStatus(): ToolResult = deviceResult {
        val app = runtime.app
        val bm = app.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val sticky = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        ToolResult.ok(jObj {
            "percent" to bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            "sticky_percent" to if (scale > 0) level * 100 / scale else -1
            "charging" to (plugged != 0)
            "plugged" to when (plugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> "ac"
                BatteryManager.BATTERY_PLUGGED_USB -> "usb"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
                else -> "none"
            }
            "health" to (sticky?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1)
            "temperature_c" to (sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        })
    }

    @DeviceTool(
        name = "get_network_status",
        description = "读取当前网络是否联网、是否验证通过、是否走 Wi-Fi/蜂窝/计费网络。用户问「有网吗」「走的是流量吗」时调用。",
        group = "power",
        permissions = [AndroidPermissions.ACCESS_NETWORK_STATE],
    )
    // 权限由宿主 Manifest 声明（库本身不注入任何 uses-permission）；缺失时 SecurityException → PERMISSION_DENIED。
    @android.annotation.SuppressLint("MissingPermission")
    fun getNetworkStatus(): ToolResult = deviceResult {
        val cm = runtime.app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        ToolResult.ok(jObj {
            "available" to (network != null)
            "internet" to (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
            "validated" to (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
            "wifi" to (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
            "cellular" to (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true)
            "metered" to (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true)
            "vpn" to (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true)
        })
    }

    @DeviceTool(
        name = "get_wifi_info",
        description = "读取当前 Wi-Fi 连接状态、SSID 与信号强度。用户问「连的哪个 Wi-Fi」时调用；Android 10+ 需定位权限才能拿 SSID。",
        group = "power",
        permissions = [AndroidPermissions.ACCESS_WIFI_STATE, AndroidPermissions.ACCESS_FINE_LOCATION],
    )
    fun getWifiInfo(): ToolResult = deviceResult {
        val wm = runtime.app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val info = wm.connectionInfo
        ToolResult.ok(jObj {
            "wifi_enabled" to wm.isWifiEnabled
            "connected" to (info?.networkId != -1 && info != null)
            "ssid" to (info?.ssid ?: "<unknown>")
            "rssi" to (info?.rssi ?: 0)
            "link_speed_mbps" to (info?.linkSpeed ?: 0)
        })
    }
}
