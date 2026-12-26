package io.github.devicebridge.sample

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.devicebridge.android.DeviceTools
import io.github.devicebridge.core.DeviceToolsConfig
import io.github.devicebridge.core.Json
import io.github.devicebridge.core.ToolAuditSink
import io.github.devicebridge.core.ToolCall
import io.github.devicebridge.core.ToolRegistry
import io.github.devicebridge.core.jObj

class MainActivity : Activity() {

    private lateinit var registry: ToolRegistry
    private lateinit var output: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // ① 一行依赖 = 完整设备控制面
        registry = DeviceTools.install(
            context = this,
            config = DeviceToolsConfig(
                allowDangerous = false,
                audit = ToolAuditSink.redacting("body", "text", "content", "query") { event ->
                    Log.d("DeviceBridge", "${event.tool} ${event.status} ${event.finishedAt - event.startedAt}ms ${event.arguments}")
                },
            ),
            activityProvider = { this },
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 48, 24, 24)
        }
        output = TextView(this).apply {
            text = "已注册 ${registry.names().size} 个设备工具\n" +
                "生成路径(KSP): ${DeviceTools.isGeneratedRegistryAvailable()}\n\n" +
                registry.names().joinToString("\n") { "· $it" }
            textSize = 13f
            setTextColor(Color.rgb(40, 44, 52))
        }
        val scroll = ScrollView(this).apply { addView(output) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(Button(this).apply {
            text = "查询设备信息"
            setOnClickListener { call("get_device_info") }
        })
        root.addView(Button(this).apply {
            text = "查询电量"
            setOnClickListener { call("get_battery_status") }
        })
        root.addView(Button(this).apply {
            text = "读取剪贴板"
            setOnClickListener { call("read_clipboard") }
        })
        root.addView(Button(this).apply {
            text = "申请示例权限"
            setOnClickListener {
                val missing = DeviceTools.requiredPermissions(registry)
                    .filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
                if (missing.isEmpty()) toast("无需申请") else requestPermissions(missing.toTypedArray(), 1001)
            }
        })
        root.addView(Button(this).apply {
            text = "导出 OpenAI tools schema"
            setOnClickListener {
                output.text = Json.stringify(registry.functionToolsSchema()).take(4000)
            }
        })
        root.addView(TextView(this).apply {
            text = "接入 ADK：\nval agent = LlmAgent(..., tools = registry.asAdkTools())\n" +
                "（需额外依赖 device-tools-adk）"
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 24, 0, 0)
            textSize = 12f
        })
        setContentView(root)
    }

    private fun call(name: String, block: (io.github.devicebridge.core.JsonObjectBuilder.() -> Unit)? = null) {
        val args = if (block == null) jObj {} else jObj(block)
        val result = registry.invoke(ToolCall(name, args, callId = "sample-${System.currentTimeMillis()}"))
        output.text = "→ $name\n${Json.stringify(result.toJson())}"
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
