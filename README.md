# Device Tool Registry（device-tool-registry）

> **仓库来源**：元宝分享链 https://yb.tencent.com/s/XD59oksgSPZM （「设备能力桥接」）交付的 `device-tool-registry` v0.1.1 审查修复版，
> 落库到 `abyss-tool`。原包用 kotlinc 脚本验证、未走 Gradle；本仓库补齐 Gradle 工程配置（JDK 17 工具链、Lint 门禁）并以 GitHub Actions 为准。


> 把 Android 系统能力**声明式地**批量暴露成类型安全的 Agent 工具，让任意 ADK / function-calling
> Agent 通过一行依赖获得完整设备控制面——不依赖 ADB 外部控制，也不需要手动注册几十个原生工具。

现有做法要么是 `ghost-in-the-droid` 式的 ADB 外挂（脱离 App 进程、权限模型别扭），要么像
`andagent` 那样在单体应用里手写 30+ 设备工具与 28 个文件/媒体工具，复用成本高。
本库把中间层抽出来：**注解声明 → 编译期生成 Schema → 统一注册表 → 多框架适配**。

当前版本 `0.1.1`（对抗式审查修复版）：15 个能力组、**50 个 `@DeviceTool`**、4 个默认关闭的写操作、
10 个二次确认门禁、22 个权限门禁。完整清单见 [docs/TOOL_CATALOG.md](docs/TOOL_CATALOG.md)。

> 本轮做过一轮逐文件暴力审查，修掉 3 个会导致真机崩溃/功能失效的 P0、8 个安全语义缺陷和
> 8 个健壮性问题（含 `CompletableFuture` 在 minSdk 23 不可用、审计绕过、ADK 双重 HITL 死锁、
> 旧设备权限死锁、NaN 污染 JSON、整数静默截断等）。完整问题清单、修复与**残留风险**见
> [docs/AUDIT.md](docs/AUDIT.md)。

---

## 1. 一行接入

```kotlin
// Application / Activity 里
val registry = DeviceTools.install(context)
```

`registry` 就是完整的设备控制面：

```kotlin
registry.names()                  // List<String>，当前生效的工具名
registry.functionToolsSchema()    // OpenAI tools 数组（JsonValue）
registry.declarations()           // Gemini / ADK FunctionDeclaration 风格
val call = ToolCall("get_battery_status")
registry.invoke(call)                    // 同步
registry.invokeAsync(call)               // → ToolFuture，get() 自带超时，全链路 Java API 1
registry.invokeAsync(call) { result -> } // 回调版，调用线程不阻塞，推荐 Agent Loop 使用
```

挂到 ADK Kotlin：

```kotlin
dependencies {
    implementation("io.github.devicebridge:device-tools-android:0.1.1")
    implementation("io.github.devicebridge:device-tools-adk:0.1.1")
    implementation("com.google.adk:google-adk-kotlin-core-android:1.0.0")
}

val agent = LlmAgent(
    name = "device_agent",
    model = Gemini(name = "gemini-flash-latest", apiKey = apiKey),
    instruction = Instruction("你可以直接查询设备状态并操作系统能力。"),
    tools = registry.asAdkTools(),   // ← 一行
)
```

不接 ADK 也能用：

```kotlin
val runtime = InMemoryAgentRuntime()          // 或你自己的 AgentRuntime 实现
registry.installInto(runtime)
runtime.dispatch("get_device_info", emptyMap())
```

---

## 2. 模块

| 模块 | 作用 | 依赖 |
| --- | --- | --- |
| `device-tools-core` | 注解、类型系统、JSON、注册表、门禁、审计。**纯 JVM，零第三方依赖** | 无 |
| `device-tools-ksp` | 编译期校验 `@DeviceTool` 并生成 `GeneratedDeviceTools`（零反射） | core + KSP API |
| `device-tools-android` | 15 组设备能力实现、`AndroidDeviceRuntime`、反射回退、一行入口 | core + KSP |
| `device-tools-adk` | `FunctionTool` 适配 + 框架无关的 `AgentRuntime` SPI | core + ADK（compileOnly） |
| `sample` | 可直接安装的演示 App | android |

`core` 不引用 `android.content.Context`，因此注解、Schema 生成、参数解码、权限策略、
超时、审计都能在 JVM 上单测；Android SDK 只出现在 `device-tools-android`。

---

## 3. 声明式工具长什么样

```kotlin
@DeviceToolSet("power")
class PowerNetworkTools(private val runtime: DeviceRuntime<*>) {

    @DeviceTool(
        name = "get_battery_status",
        description = "读取电量百分比、充电状态与充电方式。用户问「还有多少电」时调用。",
        group = "power",
        permissions = [AndroidPermissions.ACCESS_NETWORK_STATE],
        minSdk = 23,
        timeoutMs = 5_000,
    )
    fun getBatteryStatus(): ToolResult = deviceResult {
        ToolResult.ok(jObj { "percent" to 87; "charging" to true })
    }
}
```

编译期（KSP）强制约束，违反即构建失败：

- 返回类型必须是 `ToolResult`，**不向模型抛异常**；
- 领域参数只允许 `Boolean / Int / Long / Float / Double / String / List / Map / JsonValue`；
- `enumValues` 只能用在 `String` 上，值域写进 JSON Schema；
- `defaultValue` 必须是合法 JSON 字面量；非空/无默认值即 `required`；
- 工具名 `^[a-z][a-z0-9_]{1,63}$`，全局唯一；`description` 不能空（模型靠它选工具）；
- `optional = true` 必须搭配可空类型或默认值；
- `@InjectDeviceContext` 只能是首参，且不进入 Schema。

KSP 产物示例（示意）：

```kotlin
ToolSpec(
    name = "read_sensor_once",
    params = listOf(
        ParamSpec("sensor_type", ToolType.TEnum(listOf("accelerometer", "light", ...)), ...),
        ParamSpec("timeout_ms", ToolType.TLong, required = false, defaultValue = Json.parse("1500")),
    ),
    handler = ToolHandler { c -> SensorTools(runtime).readSensorOnce(
        c.arg<String>("sensor_type"), c.argOrNull<Long>("timeout_ms")) },
)
```

### 两条注册路径

| 路径 | 触发条件 | 特点 |
| --- | --- | --- |
| **KSP 静态表**（默认） | `ksp(project(":device-tools-ksp"))` | 零反射、R8 友好、编译期校验 |
| **Java 反射回退** | 未启用 KSP（如直接引源码） | 仅用 RUNTIME 注解 + Java 反射，不依赖 `kotlin-reflect`；参数名需 `@DeviceParam(name=...)` |

两条路径产出**同一个 `ToolRegistry`**，`DeviceTools.install()` 自动探测：

```
Class.forName("io.github.devicebridge.generated.GeneratedDeviceTools") 成功 → 静态表
失败 → core.ReflectiveToolScanner.scan(providers, runtime, config, onSkip = { Log.w(...) })
```

`DeviceTools.isGeneratedRegistryAvailable()` 可查询当前走哪条。

---

## 4. 统一执行链路（所有框架共用）

```
模型选中工具
   ↓
ToolRegistry.invoke(ToolCall)
   ├─ 未知工具 / 已禁用        → UNKNOWN_TOOL / TOOL_DISABLED
   ├─ 权限门禁 (STRICT)        → NeedsPermission(permissions, rationale)
   ├─ 敏感操作 HITL           → NeedsConfirmation(token) → 带 token 重试才放行
   ├─ 类型安全参数解码         → ToolType.decode() 拒绝非法枚举/类型
   ├─ handler（IO 线程 + 单工具超时）
   ├─ 异常 → 结构化 Failure（绝不穿透到 Agent 循环）
   ├─ 结果长度裁剪（防上下文爆炸）
   └─ 审计事件（敏感参数脱敏后落日志）
   ↓
ToolResult.toJson() → { status, data / error_code / permissions / confirm_token, ... }
```

`ToolResult` 是密封类：`Success / Failure / NeedsPermission / NeedsConfirmation / Unsupported`。
模型拿到结构化状态后能自己决定下一步——例如先申请权限再重试，这正是 L3 Agent 循环需要的反馈。

---

## 5. 安全模型（默认最小权限）

- **库不注入任何权限**：`device-tools-android/src/main/AndroidManifest.xml` 是空 manifest。
  宿主用 `DeviceTools.requiredPermissions(registry)` / `manifestSnippet(registry)` 按需复制，
  避免「一行依赖」把短信、通讯录、日历权限悄悄合并进宿主 App。
- **危险写操作默认关闭**：`send_sms` / `insert_event` / `delete_event` / `delete_app_file`
  标注 `dangerous = true`，必须 `DeviceToolsConfig(allowDangerous = true)` 或
  `explicitlyEnabledTools` 显式开启。
- **Human-in-the-loop，且只有一个主人**：10 个工具带 `requireConfirmation`。通用
  `AgentRuntime` 下默认 `REQUIRE_TOKEN`（一次性 token，用后即焚、带 TTL 与容量上限）；
  接 ADK 时 `asAdkTools()` 会**自动**切到 `DELEGATE_TO_ADK` 有效副本，让 ADK 原生
  `ToolConfirmation` 独占确认流程，避免「用户确认了却还要求 token」的死锁。
- **版本兼容的权限回退（含 Manifest）**：Android 13+ 的 `POST_NOTIFICATIONS` / `READ_MEDIA_*`、
  Android 12+ 的 `BLUETOOTH_CONNECT/SCAN` 在旧系统上回退到 legacy 权限；
  `LEGACY_RULES` 是单一事实源，`manifestSnippet()` 会自动输出带 `android:maxSdkVersion`
  的 legacy 声明，`requiredPermissions()` 只返回当前 SDK 真正要申请的权限。
- **审计无遗漏**：未知工具、参数错误、权限拒绝、确认门禁、成功，**所有出口**统一走
  `finish()` 写 `ToolAuditEvent`；拦截事件带 `PERMISSION_DENIED` / `CONFIRMATION_REQUIRED` 等错误码。
- **输入硬化**：NaN/Infinity 降级为 `null`（绝不产出非法 JSON）；整数用
  `BigDecimal.longValueExact()` 校验，拒绝溢出、小数与 `1e400` 这类越界数值，杜绝静默截断。
- **异常分级**：`VirtualMachineError` 与 `CancellationException` 重抛，不伪装成工具失败。
- **Android API 级兼容**：core 只用 `java.util.concurrent` 的 API 1 类，禁止
  `CompletableFuture` / `orTimeout` / `removeIf` 等 API 24+ 调用（由 `verify.py` 强制检查）。
- **最小副作用优先**：拨号只打开拨号盘（`ACTION_DIAL`）、闹钟只打开系统确认页、
  分享只弹系统面板；短信发送是唯一「静默写」且三重门禁。
- **路径穿越防护**：`FilesTools` 所有路径经 `canonicalFile` 校验，锁死在应用私有 `filesDir`。
- **审计脱敏**：`ToolAuditSink.redacting("body", "text", "content", "query")` 避免把短信正文、
  剪贴板内容写进日志。
- **上下文预算**：每个工具有 `maxResultChars`，媒体/联系人/日历查询统一限制返回行数。

---

## 6. 配置速查

```kotlin
val config = DeviceToolsConfig(
    enabledGroups = setOf("device", "power", "sensors"),  // 白名单分组
    disabledTools = setOf("read_clipboard"),              // 单项禁用
    explicitlyEnabledTools = setOf("send_sms"),           // 显式放行危险/默认关闭项
    allowDangerous = false,
    permissionPolicy = PermissionPolicy.STRICT,           // 或 BEST_EFFORT
    confirmationPolicy = ConfirmationPolicy.REQUIRE_TOKEN,// 或 DELEGATE_TO_ADK / AUTO_APPROVE
    confirmTokenTtlMs = 300_000L,                        // HITL token 有效期
    confirmTokenMaxEntries = 256,                        // 未消费 token 上限
    maxResultCharsOverride = 8_000,
    audit = ToolAuditSink.redacting("body", "text") { ev -> Log.d("Agent", ev.toString()) },
)
val registry = DeviceTools.install(context, config) { thisActivity }
```

`Activity` 由 `activityProvider` 惰性提供，便于后续扩展运行时权限申请，而不会把 Activity
泄漏进单例。

---

## 7. 构建与验证

### Gradle（需要 JDK 17 + Android SDK 35）

```bash
./gradlew :device-tools-core:runSelfTest        # 纯 JVM 对抗式自测，70 项断言
./gradlew :device-tools-ksp:runGeneratorContract # 渲染生成代码契约样本
./gradlew :sample:assembleDebug
./gradlew printToolSurface                     # 统计 @DeviceTool 数量
```

> `gradle/wrapper/gradle-wrapper.jar` 是二进制文件，未随源码打包。首次执行任一
> `gradle wrapper --gradle-version 8.11.1` 生成，或从 Gradle 发行版复制即可。

### 不依赖 Android SDK 的验证

```bash
python3 scripts/verify.py            # 全部 Kotlin 源码的结构/命名/覆盖校验
python3 scripts/gen_catalog.py       # 从注解重新生成 docs/TOOL_CATALOG.md
sh scripts/verify-core.sh            # 轻量：core 真编译 + 70 项自测 + KSP 处理器真编译
sh scripts/verify-android.sh         # 完整：首次下载约 320MB 工具链/API35+29/ADK stub，全链路真编译
```

`verify-android.sh` 的 9 个步骤（无需 Gradle / Android Studio / JDK 17）：

1. `device-tools-core` 编译并运行 **70 项对抗式自测**（含反射回退路径真实执行）；
2. `device-tools-ksp` 处理器 + 生成代码契约测试编译运行，渲染出真实的 `GeneratedDeviceTools.kt`；
3. **把生成出的注册表代码再编译一遍**（验证 KSP 模板，含必填 String / 枚举 / 可空默认值 / dangerous / 注入参数）；
4. 用 API 35 stub 编译 **50 个设备工具**（仅 3 个平台弃用警告）；
5. **在 JVM 上用反射扫描器真实注册 15 个 provider 的全部 50 个工具**（默认 46 / 显式放行 50，49 参数、17 权限、4 dangerous、10 确认门禁，与静态统计逐项吻合）；
6. 用 **ADK Kotlin 1.0.0 真实 AAR** 编译 `device-tools-adk`；
7. 编译 `sample`；
8. 静态结构校验；
9. 汇总。

本仓库已跑完 `verify-android.sh` 全链路，**9/9 通过**。但编译通过不等于生产可用：
真机运行、KSP 插件端到端全量扫描、ADK `AgentRunner` 完整循环、通知监听器授权等仍未覆盖，
逐条残留风险写在 [docs/AUDIT.md](docs/AUDIT.md) 第 6 节，没有包装成「全部已验证」。

---

## 8. 已知限制与路线图

- **ADK 版本适配点**：`device-tools-adk` 的 `AdkSchemaMapper` / `AdkBridge` 已用
  **ADK Kotlin 1.0.0 真实 AAR** 编译验证（`ToolContext` 位于 `com.google.adk.kt.tools`）。
  ADK 后续若调整 `FunctionTool` / `Schema` / `Type` 签名，只需改这两个文件，
  core 与 50 个工具实现不受影响。该模块是可选适配层，不影响主库使用。
- **通知读取**：`NotificationCaptureService` 需要宿主自行在 Manifest 声明并在系统设置里
  授予通知访问权；库不会自动合并这个 `service`（示例 Manifest 里以注释形式给出）。
- **SSID / 后台剪贴板**：Android 10+ 读 Wi-Fi SSID 需要定位权限；后台读剪贴板可能被系统拒绝，
  工具会返回空值而非崩溃。
- **AppFunctions**：Android 16 的平台级 `@AppFunctionDeclaration` 是另一条演进路线，
  后续可增加一个 `device-tools-appfunctions` 适配模块，把同一份 `ToolSpec` 导出为平台函数。
- **持续传感器流**：当前 `read_sensor_once` 是单次采样；长时监听建议以 `Flow` 工具
  或前台服务形式扩展，避免阻塞 Agent 循环。
- **运行时权限申请**：目前缺权限返回 `NeedsPermission` 由宿主处理；可补一个
  `ActivityResultContracts.RequestMultiplePermissions()` 桥接，实现「模型请求 → 弹窗 → 自动重试」。

---

## 9. 目录

```
device-tool-registry/
├── device-tools-core/          # 纯 JVM 内核 + 70 项对抗式自测
├── device-tools-ksp/           # 编译期校验与代码生成
├── device-tools-android/       # 50 个设备工具 + 一行入口
│   └── providers/              # 15 个能力组，每组一个文件
├── device-tools-adk/           # ADK FunctionTool + 通用 AgentRuntime SPI
├── sample/                     # 演示 App
├── docs/
│   ├── ARCHITECTURE.md
│   ├── AUDIT.md                 # 暴力审查报告与残留风险
│   └── TOOL_CATALOG.md         # 自动生成
└── scripts/                    # verify.py / gen_catalog.py /
                                # verify-core.sh / verify-android.sh
```

MIT License，见 [LICENSE](LICENSE)。
