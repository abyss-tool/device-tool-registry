package io.github.devicebridge.android.providers

import android.content.ContentUris
import android.content.ContentValues
import android.provider.CalendarContract
import io.github.devicebridge.android.app
import io.github.devicebridge.android.asJsonArray
import io.github.devicebridge.android.col
import io.github.devicebridge.android.colLong
import io.github.devicebridge.android.deviceResult
import io.github.devicebridge.core.AndroidPermissions
import io.github.devicebridge.core.DeviceParam
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceTool
import io.github.devicebridge.core.DeviceToolSet
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj

@DeviceToolSet("calendar")
class CalendarTools(private val runtime: DeviceRuntime<*>) {

    @DeviceTool(
        name = "list_calendars",
        description = "列出设备上的日历账户与可写状态。插入日程前先调用它拿到 calendar_id。",
        group = "calendar",
        permissions = [AndroidPermissions.READ_CALENDAR],
    )
    fun listCalendars(): ToolResult = deviceResult {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.IS_PRIMARY,
        )
        val rows = runtime.app.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI, projection, null, null, null,
        )?.use { c ->
            c.asJsonArray(50) {
                jObj {
                    "calendar_id" to colLong(it, CalendarContract.Calendars._ID)
                    "display_name" to (col(it, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME) ?: "")
                    "account" to (col(it, CalendarContract.Calendars.ACCOUNT_NAME) ?: "")
                    "is_primary" to (colLong(it, CalendarContract.Calendars.IS_PRIMARY) == 1L)
                }
            }
        }
        ToolResult.ok(jObj { "calendars" to (rows ?: io.github.devicebridge.core.JsonValue.Arr(emptyList())) })
    }

    @DeviceTool(
        name = "query_events",
        description = "查询未来 N 天内的日程。用户问「明天有什么安排」「这周会议」时调用。",
        group = "calendar",
        permissions = [AndroidPermissions.READ_CALENDAR],
    )
    fun queryEvents(
        @DeviceParam(name = "days_ahead", description = "向前查询的天数", defaultValue = "7", optional = true)
        daysAhead: Int? = 7,
        @DeviceParam(name = "limit", description = "最多返回条数", defaultValue = "20", optional = true)
        limit: Int? = 20,
    ): ToolResult = deviceResult {
        val days = (daysAhead ?: 7).coerceIn(1, 365)
        val cap = (limit ?: 20).coerceIn(1, 100)
        val now = System.currentTimeMillis()
        val until = now + days * 86_400_000L
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.CALENDAR_ID,
        )
        val rows = runtime.app.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            projection,
            "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?",
            arrayOf(now.toString(), until.toString()),
            "${CalendarContract.Events.DTSTART} ASC LIMIT $cap",
        )?.use { c ->
            c.asJsonArray(cap) {
                jObj {
                    "event_id" to colLong(it, CalendarContract.Events._ID)
                    "title" to (col(it, CalendarContract.Events.TITLE) ?: "(no title)")
                    "start_millis" to colLong(it, CalendarContract.Events.DTSTART)
                    "end_millis" to colLong(it, CalendarContract.Events.DTEND)
                    "location" to (col(it, CalendarContract.Events.EVENT_LOCATION) ?: "")
                    "calendar_id" to colLong(it, CalendarContract.Events.CALENDAR_ID)
                }
            }
        }
        ToolResult.ok(jObj {
            "days_ahead" to days
            "events" to (rows ?: io.github.devicebridge.core.JsonValue.Arr(emptyList()))
        })
    }

    @DeviceTool(
        name = "insert_event",
        description = "在日历中新建一条日程。用户明确说「帮我加个日程/提醒」时调用；默认关闭，需显式开启 dangerous 工具。",
        group = "calendar",
        permissions = [AndroidPermissions.WRITE_CALENDAR],
        dangerous = true,
        requireConfirmation = true,
    )
    fun insertEvent(
        @DeviceParam(name = "calendar_id", description = "目标日历 ID，可用 list_calendars 获取") calendarId: Long,
        @DeviceParam(name = "title", description = "日程标题") title: String,
        @DeviceParam(name = "start_millis", description = "开始时间，Unix 毫秒") startMillis: Long,
        @DeviceParam(name = "end_millis", description = "结束时间，Unix 毫秒") endMillis: Long,
        @DeviceParam(name = "description", description = "备注", optional = true) description: String? = null,
    ): ToolResult = deviceResult {
        require(title.isNotBlank() && title.length <= 200) { "title must be 1..200 chars" }
        require(endMillis > startMillis) { "end_millis must be after start_millis" }
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, description ?: "")
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
        }
        val uri = runtime.app.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return@deviceResult ToolResult.fail(io.github.devicebridge.core.ErrorCode.PLATFORM_ERROR, "Calendar insert returned null")
        ToolResult.ok(jObj { "created" to true; "event_uri" to uri.toString() })
    }

    @DeviceTool(
        name = "delete_event",
        description = "按 event_id 删除一条日程。用户明确要求删除时调用；默认关闭，需显式开启 dangerous 工具。",
        group = "calendar",
        permissions = [AndroidPermissions.WRITE_CALENDAR],
        dangerous = true,
        requireConfirmation = true,
    )
    fun deleteEvent(
        @DeviceParam(name = "event_id", description = "要删除的事件 ID") eventId: Long,
    ): ToolResult = deviceResult {
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        val count = runtime.app.contentResolver.delete(uri, null, null)
        ToolResult.ok(jObj { "deleted" to (count > 0); "event_id" to eventId })
    }
}
