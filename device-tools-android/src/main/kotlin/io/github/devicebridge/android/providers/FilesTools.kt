package io.github.devicebridge.android.providers

import io.github.devicebridge.android.app
import io.github.devicebridge.android.deviceResult
import io.github.devicebridge.core.DeviceParam
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceTool
import io.github.devicebridge.core.DeviceToolSet
import io.github.devicebridge.core.JsonValue
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj
import java.io.File

@DeviceToolSet("files")
class FilesTools(private val runtime: DeviceRuntime<*>) {

    /** 所有路径都被限制在应用私有 filesDir 内，拒绝 ../ 逃逸。 */
    private fun resolve(path: String): File {
        val root = runtime.app.filesDir.canonicalFile
        val target = File(root, path).canonicalFile
        require(target.path == root.path || target.path.startsWith(root.path + File.separator)) {
            "Path must stay inside the app-private filesDir"
        }
        return target
    }

    @DeviceTool(
        name = "list_app_files",
        description = "列出应用私有目录里的文件与子目录。Agent 用它管理自己的草稿、缓存与中间产物。",
        group = "files",
    )
    fun listAppFiles(
        @DeviceParam(name = "subdir", description = "相对子目录，不传表示根目录", optional = true)
        subdir: String? = null,
        @DeviceParam(name = "limit", description = "最多返回条数", defaultValue = "50", optional = true)
        limit: Int? = 50,
    ): ToolResult = deviceResult {
        val dir = resolve(subdir ?: "")
        val cap = (limit ?: 50).coerceIn(1, 200)
        val files = (dir.listFiles() ?: emptyArray()).sortedByDescending { it.lastModified() }.take(cap)
        ToolResult.ok(jObj {
            "dir" to dir.path
            "count" to files.size
            "files" to JsonValue.Arr(files.map { f ->
                jObj {
                    "name" to f.name
                    "is_dir" to f.isDirectory
                    "size_bytes" to f.length()
                    "last_modified" to f.lastModified()
                }
            })
        })
    }

    @DeviceTool(
        name = "read_app_file",
        description = "按相对路径读取应用私有目录中的 UTF-8 文本文件。",
        group = "files",
    )
    fun readAppFile(
        @DeviceParam(name = "path", description = "相对路径，例如 notes/todo.txt") path: String,
        @DeviceParam(name = "max_chars", description = "最多读取字符数", defaultValue = "4000", optional = true)
        maxChars: Int? = 4000,
    ): ToolResult = deviceResult {
        val file = resolve(path)
        if (!file.isFile) {
            return@deviceResult ToolResult.fail(io.github.devicebridge.core.ErrorCode.INVALID_ARGUMENTS, "Not a regular file: $path")
        }
        val text = file.readText(Charsets.UTF_8)
        val cap = (maxChars ?: 4000).coerceIn(1, 100_000)
        ToolResult.ok(jObj {
            "path" to path
            "chars_total" to text.length
            "truncated" to (text.length > cap)
            "content" to text.take(cap)
        })
    }

    @DeviceTool(
        name = "write_app_file",
        description = "把文本写入应用私有目录（可追加）。用于让 Agent 跨轮次保存笔记与状态，不影响外部存储。",
        group = "files",
    )
    fun writeAppFile(
        @DeviceParam(name = "path", description = "相对路径") path: String,
        @DeviceParam(name = "content", description = "UTF-8 文本内容，最长 100000 字符") content: String,
        @DeviceParam(name = "append", description = "true 追加，false 覆盖", defaultValue = "false", optional = true)
        append: Boolean? = false,
    ): ToolResult = deviceResult {
        require(content.length <= 100_000) { "content exceeds 100000 chars" }
        val file = resolve(path)
        file.parentFile?.mkdirs()
        if (append == true) file.appendText(content, Charsets.UTF_8) else file.writeText(content, Charsets.UTF_8)
        ToolResult.ok(jObj {
            "written" to true
            "path" to file.path
            "size_bytes" to file.length()
        })
    }

    @DeviceTool(
        name = "delete_app_file",
        description = "删除应用私有目录中的文件。默认关闭，需显式开启 dangerous 工具。",
        group = "files",
        dangerous = true,
        requireConfirmation = true,
    )
    fun deleteAppFile(
        @DeviceParam(name = "path", description = "相对路径") path: String,
    ): ToolResult = deviceResult {
        val file = resolve(path)
        require(file.isFile) { "Not a regular file: $path" }
        ToolResult.ok(jObj { "deleted" to file.delete(); "path" to path })
    }
}
