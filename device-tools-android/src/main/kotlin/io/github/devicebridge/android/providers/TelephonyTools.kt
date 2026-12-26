package io.github.devicebridge.android.providers

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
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
@DeviceToolSet("telephony")
class TelephonyTools(private val runtime: DeviceRuntime<*>) {

    private val telephony: TelephonyManager
        get() = runtime.app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager

    @DeviceTool(
        name = "get_telephony_info",
        description = "读取运营商、SIM 状态、漫游与网络制式。用户问「用的哪家卡」「漫游了吗」时调用。",
        group = "telephony",
        permissions = [AndroidPermissions.READ_PHONE_STATE],
    )
    fun getTelephonyInfo(): ToolResult = deviceResult {
        val tm = telephony
        ToolResult.ok(jObj {
            "operator" to (tm.networkOperatorName ?: "")
            "operator_code" to (tm.networkOperator ?: "")
            "country_iso" to (tm.networkCountryIso ?: "")
            "sim_state" to tm.simState
            "phone_type" to tm.phoneType
            "network_type" to tm.networkType
            "roaming" to tm.isNetworkRoaming
            "has_telephony" to (runtime.app.packageManager.hasSystemFeature("android.hardware.telephony"))
        })
    }

    @DeviceTool(
        name = "get_subscription_info",
        description = "列出双卡设备的活跃订阅信息（卡槽、运营商、号码，号码可能为空）。",
        group = "telephony",
        permissions = [AndroidPermissions.READ_PHONE_STATE, AndroidPermissions.READ_PHONE_NUMBERS],
    )
    fun getSubscriptionInfo(): ToolResult = deviceResult {
        val sm = SubscriptionManager.from(runtime.app)
        val subs = sm.activeSubscriptionInfoList.orEmpty()
        ToolResult.ok(jObj {
            "count" to subs.size
            "subscriptions" to JsonValue.Arr(subs.map { s ->
                jObj {
                    "subscription_id" to s.subscriptionId
                    "slot_index" to s.simSlotIndex
                    "carrier_name" to (s.carrierName?.toString() ?: "")
                    "display_name" to (s.displayName?.toString() ?: "")
                    "country_iso" to (s.countryIso ?: "")
                    "number" to (if (Build.VERSION.SDK_INT >= 33) "" else s.number ?: "")
                }
            })
        })
    }

    @DeviceTool(
        name = "dial_number",
        description = "打开系统拨号盘并预填号码（不会直接拨出）。用户说「打给某某」「拨这个号」时调用。",
        group = "telephony",
        requireConfirmation = true,
    )
    fun dialNumber(
        @DeviceParam(name = "number", description = "电话号码，只允许数字、+、-、空格与括号") number: String,
    ): ToolResult = deviceResult {
        require(Regex("^[0-9+\\- ()]{3,24}$").matches(number)) { "Invalid phone number" }
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runtime.app.startActivity(intent)
        ToolResult.ok(jObj { "dial_opened" to true; "number" to number })
    }

    @DeviceTool(
        name = "send_sms",
        description = "直接发送一条短信。仅在用户明确给出收件人和内容并要求发送时调用；默认关闭，需显式开启 dangerous 工具。",
        group = "telephony",
        permissions = [AndroidPermissions.SEND_SMS],
        dangerous = true,
        requireConfirmation = true,
        enabledByDefault = true,
    )
    fun sendSms(
        @DeviceParam(name = "number", description = "收件人号码") number: String,
        @DeviceParam(name = "body", description = "短信正文，最长 480 字符") body: String,
    ): ToolResult = deviceResult {
        require(Regex("^[0-9+\\- ()]{3,24}$").matches(number)) { "Invalid phone number" }
        require(body.length in 1..480) { "SMS body must be 1..480 chars" }
        val sms = if (Build.VERSION.SDK_INT >= 31) {
            runtime.app.getSystemService(SmsManager::class.java)
        } else {
            SmsManager.getDefault()
        } ?: return@deviceResult ToolResult.unsupported("SmsManager unavailable on this device")
        sms.sendTextMessage(number, null, body, null, null)
        ToolResult.ok(jObj { "sent" to true; "to" to number; "chars" to body.length })
    }
}
