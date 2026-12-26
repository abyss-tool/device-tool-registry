package io.github.devicebridge.android.providers

import android.provider.MediaStore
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
import io.github.devicebridge.core.JsonValue
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj

@DeviceToolSet("media")
class MediaStoreTools(private val runtime: DeviceRuntime<*>) {

    @DeviceTool(
        name = "query_images",
        description = "按时间倒序查询共享媒体库里的图片（文件名、尺寸、时间、Uri）。用户问「最近拍了什么照片」时调用。",
        group = "media",
        permissions = [AndroidPermissions.READ_MEDIA_IMAGES],
    )
    fun queryImages(
        @DeviceParam(name = "limit", description = "最多返回条数", defaultValue = "10", optional = true)
        limit: Int? = 10,
    ): ToolResult = deviceResult {
        queryMedia("image", MediaStore.Images.Media.EXTERNAL_CONTENT_URI, limit ?: 10)
    }

    @DeviceTool(
        name = "query_audio",
        description = "查询共享媒体库里的音频文件（标题、艺术家、时长、Uri）。用户问「本地有哪些音乐」时调用。",
        group = "media",
        permissions = [AndroidPermissions.READ_MEDIA_AUDIO],
    )
    fun queryAudio(
        @DeviceParam(name = "limit", description = "最多返回条数", defaultValue = "10", optional = true)
        limit: Int? = 10,
    ): ToolResult = deviceResult {
        queryMedia("audio", MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, limit ?: 10)
    }

    @DeviceTool(
        name = "query_video",
        description = "查询共享媒体库里的视频文件（文件名、时长、尺寸、Uri）。",
        group = "media",
        permissions = [AndroidPermissions.READ_MEDIA_VIDEO],
    )
    fun queryVideo(
        @DeviceParam(name = "limit", description = "最多返回条数", defaultValue = "10", optional = true)
        limit: Int? = 10,
    ): ToolResult = deviceResult {
        queryMedia("video", MediaStore.Video.Media.EXTERNAL_CONTENT_URI, limit ?: 10)
    }

    @DeviceTool(
        name = "get_media_summary",
        description = "统计共享媒体库里图片/音频/视频的条数，用于快速回答「相册里有多少张照片」。",
        group = "media",
        permissions = [AndroidPermissions.READ_MEDIA_IMAGES, AndroidPermissions.READ_MEDIA_AUDIO, AndroidPermissions.READ_MEDIA_VIDEO],
    )
    fun getMediaSummary(): ToolResult = deviceResult {
        val counts = mediaUris().map { (kind, uri) ->
            val n = runtime.app.contentResolver.query(
                uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null,
            )?.use { it.count } ?: 0
            kind to n
        }
        ToolResult.ok(jObj {
            "counts" to jObj { counts.forEach { (k, v) -> values[k] = JsonValue.Num(v) } }
            "total" to counts.sumOf { it.second }
        })
    }

    private fun queryMedia(kind: String, uri: android.net.Uri, limit: Int): ToolResult {
        val cap = limit.coerceIn(1, 100)
        val projection = when (kind) {
            "image" -> arrayOf(
                MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT,
            )
            "audio" -> arrayOf(
                MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.TITLE,
                MediaStore.MediaColumns.ARTIST,
            )
            else -> arrayOf(
                MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT,
                MediaStore.MediaColumns.DURATION,
            )
        }
        val rows = runtime.app.contentResolver.query(
            uri, projection, null, null,
            "${MediaStore.MediaColumns.DATE_ADDED} DESC LIMIT $cap",
        )?.use { c ->
            c.asJsonArray(cap) {
                val id = colLong(it, MediaStore.MediaColumns._ID)
                jObj {
                    "kind" to kind
                    "id" to id
                    "uri" to android.content.ContentUris.withAppendedId(uri, id).toString()
                    "display_name" to (col(it, MediaStore.MediaColumns.DISPLAY_NAME) ?: "")
                    "title" to (col(it, MediaStore.MediaColumns.TITLE) ?: "")
                    "artist" to (col(it, MediaStore.MediaColumns.ARTIST) ?: "")
                    "date_added" to colLong(it, MediaStore.MediaColumns.DATE_ADDED)
                    "size_bytes" to colLong(it, MediaStore.MediaColumns.SIZE)
                    "width" to colLong(it, MediaStore.MediaColumns.WIDTH)
                    "height" to colLong(it, MediaStore.MediaColumns.HEIGHT)
                    "duration_ms" to colLong(it, MediaStore.MediaColumns.DURATION)
                }
            }
        }
        return ToolResult.ok(jObj {
            "kind" to kind
            "items" to (rows ?: JsonValue.Arr(emptyList()))
        })
    }

    private companion object {
        /** 函数而非常量：避免类初始化时就加载 MediaStore 的静态 Uri（stub/旧 SDK 下会炸）。 */
        fun mediaUris(): List<Pair<String, android.net.Uri>> = listOf(
            "images" to MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            "audio" to MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            "video" to MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        )
    }
}
