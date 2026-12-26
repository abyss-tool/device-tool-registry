package io.github.devicebridge.android.providers

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import io.github.devicebridge.android.app
import io.github.devicebridge.android.deviceResult
import io.github.devicebridge.core.DeviceParam
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceTool
import io.github.devicebridge.core.DeviceToolSet
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj

@DeviceToolSet("clipboard")
class ClipboardTools(private val runtime: DeviceRuntime<*>) {

    private val clipboard: ClipboardManager
        get() = runtime.app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    @DeviceTool(
        name = "copy_text",
        description = "把文本写入系统剪贴板。用户说「复制这段」「帮我记一下这个号码」时调用。",
        group = "clipboard",
    )
    fun copyText(
        @DeviceParam(name = "text", description = "要复制的文本，最长 10000 字符") text: String,
    ): ToolResult = deviceResult {
        require(text.length <= 10_000) { "text exceeds 10000 chars" }
        clipboard.setPrimaryClip(ClipData.newPlainText("agent", text))
        ToolResult.ok(jObj { "copied_chars" to text.length })
    }

    @DeviceTool(
        name = "read_clipboard",
        description = "读取系统剪贴板当前的纯文本内容。用户问「我刚才复制了什么」时调用；后台读取可能被系统拒绝。",
        group = "clipboard",
    )
    fun readClipboard(): ToolResult = deviceResult {
        val item = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        val text = item?.text?.toString()
        ToolResult.ok(jObj {
            "has_text" to (text != null)
            "text" to (text ?: "")
        })
    }

    @DeviceTool(
        name = "clear_clipboard",
        description = "清空系统剪贴板。用户明确要求「清掉剪贴板」时调用。",
        group = "clipboard",
    )
    fun clearClipboard(): ToolResult = deviceResult {
        clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        ToolResult.ok(jObj { "cleared" to true })
    }
}
