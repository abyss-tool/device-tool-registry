package io.github.devicebridge.android.providers

import android.provider.ContactsContract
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

@DeviceToolSet("contacts")
class ContactsTools(private val runtime: DeviceRuntime<*>) {

    // 惰性 getter：构造 provider 时不触碰 Android 静态字段（便于纯 JVM 扫描/测试）。
    private val uri get() = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
    private val projection get() = arrayOf(
        ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        ContactsContract.CommonDataKinds.Phone.NUMBER,
        ContactsContract.CommonDataKinds.Phone.TYPE,
    )

    @DeviceTool(
        name = "lookup_contact",
        description = "按姓名或号码片段检索联系人。用户问「张三电话多少」「这个号是谁」时调用。",
        group = "contacts",
        permissions = [AndroidPermissions.READ_CONTACTS],
    )
    fun lookupContact(
        @DeviceParam(name = "query", description = "姓名或号码片段，至少 1 个字符") query: String,
        @DeviceParam(name = "limit", description = "最多返回条数", defaultValue = "10", optional = true)
        limit: Int? = 10,
    ): ToolResult = deviceResult {
        require(query.isNotBlank() && query.length <= 80) { "query must be 1..80 chars" }
        val cap = (limit ?: 10).coerceIn(1, 50)
        val pattern = "%$query%"
        val rows = runtime.app.contentResolver.query(
            uri,
            projection,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?",
            arrayOf(pattern, pattern),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC LIMIT $cap",
        )?.use { c ->
            c.asJsonArray(cap) {
                jObj {
                    "contact_id" to colLong(it, ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                    "name" to (col(it, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME) ?: "")
                    "number" to (col(it, ContactsContract.CommonDataKinds.Phone.NUMBER) ?: "")
                    "type" to colLong(it, ContactsContract.CommonDataKinds.Phone.TYPE)
                }
            }
        }
        ToolResult.ok(jObj {
            "query" to query
            "matches" to (rows ?: JsonValue.Arr(emptyList()))
        })
    }

    @DeviceTool(
        name = "list_recent_contacts",
        description = "列出最近更新过的联系人（按联系人数），用于「最近联系过谁」一类问题。",
        group = "contacts",
        permissions = [AndroidPermissions.READ_CONTACTS],
    )
    fun listRecentContacts(
        @DeviceParam(name = "limit", description = "最多返回条数", defaultValue = "10", optional = true)
        limit: Int? = 10,
    ): ToolResult = deviceResult {
        val cap = (limit ?: 10).coerceIn(1, 50)
        val tsCol = ContactsContract.Contacts.CONTACT_LAST_UPDATED_TIMESTAMP
        val rows = runtime.app.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME, tsCol),
            "$tsCol IS NOT NULL",
            null,
            "$tsCol DESC LIMIT $cap",
        )?.use { c ->
            c.asJsonArray(cap) {
                jObj {
                    "contact_id" to colLong(it, ContactsContract.Contacts._ID)
                    "name" to (col(it, ContactsContract.Contacts.DISPLAY_NAME) ?: "")
                    "updated_millis" to colLong(it, tsCol)
                }
            }
        }
        ToolResult.ok(jObj { "contacts" to (rows ?: JsonValue.Arr(emptyList())) })
    }
}
