# 设备工具目录（自动生成）

> 由 `scripts/gen_catalog.py` 从 `@DeviceTool` 注解直接抽取，共 **50** 个工具、**15** 个能力组。修改源码后重新生成，勿手写。

| 能力组 | 工具名 | 模型可见描述 | 门禁 |
| --- | --- | --- | --- |
| `actions` | `open_url` | 用系统浏览器打开一个 http/https 链接。用户说「打开这个网页」时调用。 | 需二次确认 |
| `actions` | `set_alarm` | 通过系统时钟应用预设定一个闹钟（打开确认界面，不静默写入）。用户说「早上 7 点叫我」时调用。 | 需二次确认 |
| `actions` | `share_text` | 打开系统分享面板分享一段文本。用户说「把这段发出去」「分享给朋友」时调用。 | 需二次确认 |
| `actions` | `vibrate` | 让手机振动一小段时间，用于静默提示。 | 权限 |
| `apps` | `get_app_info` | 查询单个包名对应的应用版本、安装时间与是否可启动。 | — |
| `apps` | `launch_app` | 按包名启动一个应用。用户明确说「打开微信」「帮我启动相机」时调用。 | 需二次确认 |
| `apps` | `list_installed_apps` | 列出已安装应用（名称、包名、是否系统应用、是否可启动）。用户问「装了哪些 App」时调用；Android 11+ 需 <queries> 声明。 | — |
| `apps` | `open_system_settings` | 打开系统设置面板（Wi-Fi、蓝牙、定位、电池、通知等）。用户说「帮我打开蓝牙设置」时调用。 | 需二次确认 |
| `bluetooth` | `get_bluetooth_state` | 读取蓝牙开关状态与本机蓝牙名称/地址。用户问「蓝牙开了没」时调用。 | 权限 |
| `bluetooth` | `is_bluetooth_available` | 判断设备是否具备蓝牙硬件。用户问「这手机有蓝牙吗」时调用。 | — |
| `bluetooth` | `list_paired_devices` | 列出已配对蓝牙设备的名称、地址与类型。用户问「连过哪些耳机」时调用。 | 权限 |
| `calendar` | `delete_event` | 按 event_id 删除一条日程。用户明确要求删除时调用；默认关闭，需显式开启 dangerous 工具。 | dangerous（默认关闭）, 需二次确认, 权限 |
| `calendar` | `insert_event` | 在日历中新建一条日程。用户明确说「帮我加个日程/提醒」时调用；默认关闭，需显式开启 dangerous 工具。 | dangerous（默认关闭）, 需二次确认, 权限 |
| `calendar` | `list_calendars` | 列出设备上的日历账户与可写状态。插入日程前先调用它拿到 calendar_id。 | 权限 |
| `calendar` | `query_events` | 查询未来 N 天内的日程。用户问「明天有什么安排」「这周会议」时调用。 | 权限 |
| `clipboard` | `clear_clipboard` | 清空系统剪贴板。用户明确要求「清掉剪贴板」时调用。 | — |
| `clipboard` | `copy_text` | 把文本写入系统剪贴板。用户说「复制这段」「帮我记一下这个号码」时调用。 | — |
| `clipboard` | `read_clipboard` | 读取系统剪贴板当前的纯文本内容。用户问「我刚才复制了什么」时调用；后台读取可能被系统拒绝。 | — |
| `contacts` | `list_recent_contacts` | 列出最近更新过的联系人（按联系人数），用于「最近联系过谁」一类问题。 | 权限 |
| `contacts` | `lookup_contact` | 按姓名或号码片段检索联系人。用户问「张三电话多少」「这个号是谁」时调用。 | 权限 |
| `device` | `get_device_info` | 读取手机型号、厂商、系统版本与 SDK 等级。用户问「这是什么手机」「系统几」时调用。 | — |
| `device` | `get_display_metrics` | 读取屏幕分辨率、密度与物理尺寸参数。做 UI 适配或截图规划时调用。 | — |
| `device` | `get_memory_info` | 读取当前可用内存、总内存与低内存状态。用户问「手机卡不卡」「还剩多少内存」时调用。 | — |
| `device` | `get_storage_info` | 读取应用数据分区的可用/总空间，以及外部存储状态。用户问「空间够不够」时调用。 | — |
| `files` | `delete_app_file` | 删除应用私有目录中的文件。默认关闭，需显式开启 dangerous 工具。 | dangerous（默认关闭）, 需二次确认 |
| `files` | `list_app_files` | 列出应用私有目录里的文件与子目录。Agent 用它管理自己的草稿、缓存与中间产物。 | — |
| `files` | `read_app_file` | 按相对路径读取应用私有目录中的 UTF-8 文本文件。 | — |
| `files` | `write_app_file` | 把文本写入应用私有目录（可追加）。用于让 Agent 跨轮次保存笔记与状态，不影响外部存储。 | — |
| `location` | `get_last_location` | 读取系统缓存的最近一次定位（经纬度、精度、时间、来源）。用户问「我在哪」「现在位置」时调用；不发起持续定位。 | 权限 |
| `location` | `list_location_providers` | 列出设备可用/全部的定位提供者及其状态。 | — |
| `media` | `get_media_summary` | 统计共享媒体库里图片/音频/视频的条数，用于快速回答「相册里有多少张照片」。 | 权限 |
| `media` | `query_audio` | 查询共享媒体库里的音频文件（标题、艺术家、时长、Uri）。用户问「本地有哪些音乐」时调用。 | 权限 |
| `media` | `query_images` | 按时间倒序查询共享媒体库里的图片（文件名、尺寸、时间、Uri）。用户问「最近拍了什么照片」时调用。 | 权限 |
| `media` | `query_video` | 查询共享媒体库里的视频文件（文件名、时长、尺寸、Uri）。 | 权限 |
| `nfc` | `get_nfc_state` | 读取 NFC 硬件与开关状态。用户问「能刷公交卡吗」「NFC 开了没」时调用。 | 权限 |
| `nfc` | `read_ndef_tag` | 读取最近一次刷入的 NFC NDEF 标签内容。用户说「读一下刚刷的标签」时调用；需要宿主把前台 Intent 交给 NfcHolder.accept。 | 权限 |
| `notification` | `cancel_notification` | 按 ID 撤销本应用发出的一条通知。 | — |
| `notification` | `get_notification_policy` | 读取本应用通知是否被允许、当前勿扰模式等级。 | — |
| `notification` | `list_captured_notifications` | 读取本应用通知监听器缓存到的最近通知摘要。需要用户在系统设置里授予通知访问权，并声明 NotificationCaptureService。 | — |
| `notification` | `post_notification` | 在通知栏发一条本地通知。用户说「提醒我一下」「发个通知」时调用；不会读取他人通知。 | 权限 |
| `power` | `get_battery_status` | 读取电量百分比、充电状态与充电方式。用户问「还有多少电」「在充电吗」时调用。 | — |
| `power` | `get_network_status` | 读取当前网络是否联网、是否验证通过、是否走 Wi-Fi/蜂窝/计费网络。用户问「有网吗」「走的是流量吗」时调用。 | 权限 |
| `power` | `get_wifi_info` | 读取当前 Wi-Fi 连接状态、SSID 与信号强度。用户问「连的哪个 Wi-Fi」时调用；Android 10+ 需定位权限才能拿 SSID。 | 权限 |
| `sensors` | `get_sensor_summary` | 按类别统计传感器数量，快速判断设备是否支持运动/环境感知。 | — |
| `sensors` | `list_sensors` | 列出设备上所有传感器及厂商、量程、分辨率。用户问「手机有哪些传感器」时调用。 | — |
| `sensors` | `read_sensor_once` | 读取一次指定传感器的实时读数。用户问「现在光线多亮」「手机在动吗」「朝向如何」时调用。 | — |
| `telephony` | `dial_number` | 打开系统拨号盘并预填号码（不会直接拨出）。用户说「打给某某」「拨这个号」时调用。 | 需二次确认 |
| `telephony` | `get_subscription_info` | 列出双卡设备的活跃订阅信息（卡槽、运营商、号码，号码可能为空）。 | 权限 |
| `telephony` | `get_telephony_info` | 读取运营商、SIM 状态、漫游与网络制式。用户问「用的哪家卡」「漫游了吗」时调用。 | 权限 |
| `telephony` | `send_sms` | 直接发送一条短信。仅在用户明确给出收件人和内容并要求发送时调用；默认关闭，需显式开启 dangerous 工具。 | dangerous（默认关闭）, 需二次确认, 权限 |

## 按组汇总

| 能力组 | 工具数 | 源文件 |
| --- | --- | --- |
| `actions` | 4 | `SystemActionTools.kt` |
| `apps` | 4 | `AppTools.kt` |
| `bluetooth` | 3 | `BluetoothTools.kt` |
| `calendar` | 4 | `CalendarTools.kt` |
| `clipboard` | 3 | `ClipboardTools.kt` |
| `contacts` | 2 | `ContactsTools.kt` |
| `device` | 4 | `DeviceInfoTools.kt` |
| `files` | 4 | `FilesTools.kt` |
| `location` | 2 | `LocationTools.kt` |
| `media` | 4 | `MediaStoreTools.kt` |
| `nfc` | 2 | `NfcTools.kt` |
| `notification` | 4 | `NotificationTools.kt` |
| `power` | 3 | `PowerNetworkTools.kt` |
| `sensors` | 3 | `SensorTools.kt` |
| `telephony` | 4 | `TelephonyTools.kt` |

## 权限清单（宿主按需声明）

库本身**不声明任何权限**。以下为工具注解里出现的权限字面量，宿主用 `DeviceTools.requiredPermissions(registry)` / `manifestSnippet(registry)` 按需取用：

```xml
<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
<uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.NFC" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.READ_CALENDAR" />
<uses-permission android:name="android.permission.READ_CONTACTS" />
<uses-permission android:name="android.permission.READ_MEDIA_AUDIO" />
<uses-permission android:name="android.permission.READ_MEDIA_IMAGES" />
<uses-permission android:name="android.permission.READ_MEDIA_VIDEO" />
<uses-permission android:name="android.permission.READ_PHONE_NUMBERS" />
<uses-permission android:name="android.permission.READ_PHONE_STATE" />
<uses-permission android:name="android.permission.SEND_SMS" />
<uses-permission android:name="android.permission.VIBRATE" />
<uses-permission android:name="android.permission.WRITE_CALENDAR" />
```

### 旧系统兼容权限（同样由脚本从 `LEGACY_RULES` 推导）

Android 13+ 的 `POST_NOTIFICATIONS` / `READ_MEDIA_*` 与 Android 12+ 的 `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` 在旧设备上会回退到下列 legacy 权限。**只声明上面的新权限会让旧设备永远卡在授权态**，宿主请用 `DeviceTools.manifestSnippet(registry)` 一并声明；`requiredPermissions(registry)` 只返回当前 SDK 真正需要运行时申请的权限。

```xml
<uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />
<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" android:maxSdkVersion="32" />
```

