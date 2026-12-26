package io.github.devicebridge.android.providers

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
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

@Suppress("MissingPermission", "DEPRECATION")
@DeviceToolSet("bluetooth")
class BluetoothTools(private val runtime: DeviceRuntime<*>) {

    @DeviceTool(
        name = "is_bluetooth_available",
        description = "判断设备是否具备蓝牙硬件。用户问「这手机有蓝牙吗」时调用。",
        group = "bluetooth",
    )
    fun isBluetoothAvailable(): ToolResult = deviceResult {
        ToolResult.ok(jObj { "available" to (BluetoothAdapter.getDefaultAdapter() != null) })
    }

    @DeviceTool(
        name = "get_bluetooth_state",
        description = "读取蓝牙开关状态与本机蓝牙名称/地址。用户问「蓝牙开了没」时调用。",
        group = "bluetooth",
        permissions = [AndroidPermissions.BLUETOOTH_CONNECT],
    )
    fun getBluetoothState(): ToolResult = deviceResult {
        val adapter = BluetoothAdapter.getDefaultAdapter()
            ?: return@deviceResult ToolResult.unsupported("No Bluetooth hardware")
        ToolResult.ok(jObj {
            "enabled" to adapter.isEnabled
            "state" to adapter.state
            "name" to (adapter.name ?: "")
            "scan_mode" to adapter.scanMode
        })
    }

    @DeviceTool(
        name = "list_paired_devices",
        description = "列出已配对蓝牙设备的名称、地址与类型。用户问「连过哪些耳机」时调用。",
        group = "bluetooth",
        permissions = [AndroidPermissions.BLUETOOTH_CONNECT],
    )
    fun listPairedDevices(
        @DeviceParam(name = "limit", description = "最多返回条数", defaultValue = "30", optional = true)
        limit: Int? = 30,
    ): ToolResult = deviceResult {
        val adapter = BluetoothAdapter.getDefaultAdapter()
            ?: return@deviceResult ToolResult.unsupported("No Bluetooth hardware")
        val devices = (adapter.bondedDevices ?: emptySet()).take((limit ?: 30).coerceIn(1, 100))
        ToolResult.ok(jObj {
            "count" to devices.size
            "devices" to JsonValue.Arr(devices.map { d ->
                jObj {
                    "name" to (d.name ?: "<unknown>")
                    "address" to d.address
                    "type" to when (d.type) {
                        BluetoothDevice.DEVICE_TYPE_LE -> "le"
                        BluetoothDevice.DEVICE_TYPE_CLASSIC -> "classic"
                        BluetoothDevice.DEVICE_TYPE_DUAL -> "dual"
                        else -> "unknown"
                    }
                    "bond_state" to d.bondState
                }
            })
        })
    }
}
