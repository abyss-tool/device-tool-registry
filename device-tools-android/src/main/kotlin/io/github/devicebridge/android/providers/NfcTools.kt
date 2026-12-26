package io.github.devicebridge.android.providers

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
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

/** 宿主 Activity 在 onNewIntent 里调用 `NfcHolder.accept(intent)` 即可让 Agent 读取标签。 */
object NfcHolder {
    @Volatile
    var lastIntent: Intent? = null

    fun accept(intent: Intent?) {
        if (intent?.action in setOf(NfcAdapter.ACTION_NDEF_DISCOVERED, NfcAdapter.ACTION_TAG_DISCOVERED, NfcAdapter.ACTION_TECH_DISCOVERED)) {
            lastIntent = intent
        }
    }
}

@DeviceToolSet("nfc")
class NfcTools(private val runtime: DeviceRuntime<*>) {

    @DeviceTool(
        name = "get_nfc_state",
        description = "读取 NFC 硬件与开关状态。用户问「能刷公交卡吗」「NFC 开了没」时调用。",
        group = "nfc",
        permissions = [AndroidPermissions.NFC],
    )
    fun getNfcState(): ToolResult = deviceResult {
        val adapter = NfcAdapter.getDefaultAdapter(runtime.app)
        ToolResult.ok(jObj {
            "available" to (adapter != null)
            "enabled" to (adapter?.isEnabled == true)
            "has_pending_tag" to (NfcHolder.lastIntent != null)
        })
    }

    @DeviceTool(
        name = "read_ndef_tag",
        description = "读取最近一次刷入的 NFC NDEF 标签内容。用户说「读一下刚刷的标签」时调用；需要宿主把前台 Intent 交给 NfcHolder.accept。",
        group = "nfc",
        permissions = [AndroidPermissions.NFC],
    )
    fun readNdefTag(
        @DeviceParam(name = "clear_after_read", description = "读完后是否清空缓存", defaultValue = "true", optional = true)
        clearAfterRead: Boolean? = true,
    ): ToolResult = deviceResult {
        val intent = NfcHolder.lastIntent
            ?: return@deviceResult ToolResult.unsupported("No NFC tag intent captured yet; forward onNewIntent to NfcHolder.accept()")
        val raw = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
        val messages = raw?.mapNotNull { it as? NdefMessage }.orEmpty()
        val records = messages.flatMap { it.records.asList() }
        if (clearAfterRead == true) NfcHolder.lastIntent = null
        ToolResult.ok(jObj {
            "message_count" to messages.size
            "records" to JsonValue.Arr(records.map { r ->
                jObj {
                    "tnf" to r.tnf
                    "type" to String(r.type, Charsets.UTF_8)
                    "payload" to String(r.payload, Charsets.UTF_8)
                }
            })
        })
    }
}
