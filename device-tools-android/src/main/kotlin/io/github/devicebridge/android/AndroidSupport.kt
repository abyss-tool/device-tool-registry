package io.github.devicebridge.android

import android.content.Context
import android.database.Cursor
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.ErrorCode
import io.github.devicebridge.core.JsonValue
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj
import java.util.concurrent.CancellationException

/** 所有 provider 共享的上下文取值与异常护栏。 */
val DeviceRuntime<*>.app: Context
    get() = platformContext as? Context
        ?: error("DeviceRuntime.platformContext must be an Android Context")

inline fun deviceResult(block: () -> ToolResult): ToolResult = try {
    block()
} catch (e: VirtualMachineError) {
    throw e // OOM / StackOverflow 交给宿主，不伪装成工具失败
} catch (e: CancellationException) {
    throw e // 任务取消不是工具错误
} catch (e: SecurityException) {
    ToolResult.fail(ErrorCode.PERMISSION_DENIED, e.message ?: "Permission denied", retryable = true)
} catch (e: UnsupportedOperationException) {
    ToolResult.fail(ErrorCode.UNSUPPORTED_ON_DEVICE, e.message ?: "Unsupported on this device")
} catch (e: IllegalArgumentException) {
    ToolResult.fail(ErrorCode.INVALID_ARGUMENTS, e.message ?: "Invalid argument")
} catch (e: Throwable) {
    ToolResult.Failure(
        ErrorCode.PLATFORM_ERROR,
        e.message ?: "Android API call failed",
        cause = e::class.java.simpleName,
    )
}

/** Cursor → JSON 数组，统一限制返回行数，避免一次把整个媒体库塞进上下文。 */
inline fun Cursor.asJsonArray(limit: Int, crossinline map: (Cursor) -> JsonValue): JsonValue.Arr {
    val rows = ArrayList<JsonValue>(limit.coerceAtMost(256))
    var i = 0
    val cap = limit.coerceIn(1, 256)
    while (i < cap && moveToNext()) {
        rows += runCatching { map(this) }.getOrElse { jObj { "error" to (it.message ?: "row failed") } }
        i++
    }
    return JsonValue.Arr(rows)
}

fun col(cursor: Cursor, name: String): String? {
    val idx = cursor.getColumnIndex(name)
    return if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx) else null
}

fun colLong(cursor: Cursor, name: String, fallback: Long = 0L): Long {
    val idx = cursor.getColumnIndex(name)
    return if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else fallback
}

fun colInt(cursor: Cursor, name: String, fallback: Int = 0): Int {
    val idx = cursor.getColumnIndex(name)
    return if (idx >= 0 && !cursor.isNull(idx)) cursor.getInt(idx) else fallback
}
