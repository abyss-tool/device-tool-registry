# 架构说明

## 分层

```
┌──────────────────────────────────────────────────────────────┐
│ 宿主 Agent                                                    │
│  ADK LlmAgent / 自定义 Agent Loop / MCP 网关 / 单测           │
└───────────────┬──────────────────────────────────────────────┘
                │ tools = registry.asAdkTools()
                │ 或 registry.installInto(agentRuntime)
┌───────────────▼──────────────────────────────────────────────┐
│ 适配层 device-tools-adk（可选）                                │
│  DeviceFunctionTool : FunctionTool                             │
│  AgentRuntime SPI（框架无关）                                   │
└───────────────┬──────────────────────────────────────────────┘
                │ registry.invoke(ToolCall)
┌───────────────▼──────────────────────────────────────────────┐
│ 内核 device-tools-core（纯 JVM，零依赖）                        │
│  ToolRegistry / ToolSpec / ParamSpec / ToolType / ToolResult    │
│  DeviceToolsConfig / ToolAuditSink / Json / ToolFuture          │
│  ReflectiveToolScanner（反射回退，纯 JVM 可直接单测）            │
└───────┬───────────────────────────────────┬──────────────────┘
        │ KSP 生成的静态 ToolSpec 列表        │ RUNTIME 注解扫描
┌───────▼───────────────────┐       ┌───────▼──────────────────┐
│ device-tools-ksp           │       │ 零构建插件回退路径         │
│ 编译期校验 + finish() 聚合  │       │ 不依赖 kotlin-reflect      │
│ （零反射、R8 友好）         │       │ onSkip 回调注入平台日志    │
└───────┬───────────────────┘       └───────┬──────────────────┘
        └────────────────┬──────────────────┘
                         │
┌────────────────────────▼─────────────────────────────────────┐
│ device-tools-android                                          │
│  AndroidDeviceRuntime(platformContext)                         │
│  15 × @DeviceToolSet provider（50 × @DeviceTool）              │
│  DeviceTools.install() / requiredPermissions() / manifestSnippet│
└────────────────────────┬─────────────────────────────────────┘
                         │
                Android Framework APIs
   SensorManager / BatteryManager / ConnectivityManager /
   ClipboardManager / ContentResolver(MediaStore/Calendar/Contacts) /
   TelephonyManager / BluetoothAdapter / NfcAdapter / NotificationManager
```

## 为什么 core 要纯 JVM

1. 注解、Schema 生成、参数解码、权限策略、HITL、超时、审计这些逻辑与 Android SDK 无关，
   放在 JVM 层可以直接 `kotlinc` 编译并跑断言（见 `CoreSelfTest.kt`，70 项对抗式断言，
   其中 12 项真实驱动反射回退路径）。
2. 平台耦合收敛到一个接口：

   ```kotlin
   interface DeviceRuntime<out C> {
       val platformContext: C
       val sdkInt: Int
       fun hasPermission(permission: String): Boolean
       fun hasSystemFeature(feature: String): Boolean
       fun nowMillis(): Long
       fun isMainThread(): Boolean
   }
   ```

   Android 实现是 `AndroidDeviceRuntime : DeviceRuntime<Context>`；将来做 Robolectric 测试、
   桌面模拟器或 Kotlin Multiplatform 都只需换一个实现。
3. `core` 自带零依赖 JSON（`Json.parse` / `Json.stringify` / `jObj`），不引入
   `kotlinx.serialization`，避免宿主依赖冲突。

## 类型安全的边界

模型只看得到 `name + description + parameters(JSON Schema)`，看不到 Kotlin 签名。
因此类型安全分三段：

| 阶段 | 负责方 | 做的事 |
| --- | --- | --- |
| 编译期 | KSP | 校验返回类型、参数类型白名单、枚举值、默认值 JSON、工具名唯一性、描述非空 |
| 注册期 | `ToolRegistry.Builder` | 校验工具名/参数名格式、参数重复、required 与 default 互斥、按 config 过滤 |
| 调用期 | `ToolType.decode` | 把模型 JSON 解成 Kotlin 原生值；非法枚举/类型 → `INVALID_ARGUMENTS` |

`ToolResult` 统一封装成功与所有失败态，handler 内部再抛异常也会被 `invoke` 兜底成
`Failure(PLATFORM_ERROR, ...)`，Agent 循环不会因为一次传感器异常而中断。

## 双注册路径的取舍

- **KSP 路径**是默认与推荐路径：编译期就能发现「某个工具忘了写描述」「默认值不是 JSON」
  这类只有上线后才暴露的问题；生成的是普通 Kotlin 代码，R8 可安全收缩，运行时零反射。
- **反射路径**的意义是「零构建插件也能跑」。它不依赖 `kotlin-reflect`（Android 上体积大、
  与 Kotlin 版本强绑定），只用 `java.lang.reflect` + RUNTIME 注解。代价是参数名必须显式写
  `@DeviceParam(name = "...")`，且丢失编译期校验。审查后扫描器已下沉到纯 JVM 的 core
  （日志通过 `onSkip` 回调注入），因此这条路径现在有 12 条真实运行时断言覆盖，
  不再是「只编译过、没跑过」的代码。

两条路径都构造 `ToolSpec` → 同一个 `Builder` → 同一个 `ToolRegistry`，因此权限、确认、
超时、审计行为完全一致。`DeviceTools.install()` 用 `Class.forName` 探测生成类，探测失败即回退。

## 一次调用的完整时序

1. 模型产出 `ToolCall(name, arguments: JsonObj, confirmToken?)`。
2. 查表；未注册 → `UNKNOWN_TOOL` 并附带前 20 个可用工具名（帮助模型自我纠正）。
3. `config.isEnabled` 已在注册时过滤（分组、禁用名单、dangerous、minSdk/maxSdk）。
4. 权限检查：`STRICT` 下缺权限返回 `NeedsPermission(permissions, rationale)`；
   `BEST_EFFORT` 交给工具自己降级。
5. HITL：`REQUIRE_TOKEN` 下首次返回一次性 token；二次携带且匹配才执行（token 用后即焚）。
6. `ParamSpec.type.decode(raw, default)` 逐参数解码，收集到 `ToolInvocationContext.decoded`。
7. `handler.handle(ctx)`；`invokeAsync` 用 `FutureTask` + 定时看门狗实现单工具超时，
   超时返回结构化 `TIMEOUT`（不抛异常），回调版不阻塞调用线程。全部只用 `java.util.concurrent` API 1。
8. 异常映射成 `PERMISSION_DENIED / UNSUPPORTED_ON_DEVICE / INVALID_ARGUMENTS / PLATFORM_ERROR`。
9. 结果按 `maxResultChars` 裁剪，超长返回 `truncated + preview`。
10. **所有出口统一 `finish()`**：严格截断 → 写 `ToolAuditEvent`（可脱敏，含被拦截调用的
    `PERMISSION_DENIED` / `CONFIRMATION_REQUIRED` 等错误码）→ 返回 `ToolResult.toJson()`。

## 扩展点

- **加一个工具**：在 `providers/` 新建或扩展 `@DeviceToolSet` 类，写一个返回 `ToolResult` 的
  `@DeviceTool` 函数即可；KSP 会自动把它加进静态表。若该 provider 是新增文件，记得同步
  `DeviceTools.defaultProviders()`（`scripts/verify.py` 会检查这一点）。
- **加一个能力组**：`enabledGroups` 直接按 `group` 字符串开关，无需改注册表。
- **换 Agent 框架**：实现 `AgentRuntime.register/dispatch`，或仿照 `DeviceFunctionTool`
  写一个新适配类；不要绕过 `ToolRegistry.invoke`，否则会丢失门禁。
- **换平台能力**：实现 `DeviceRuntime<C>`，把 `platformContext` 换成任意宿主对象。
- **接 Android 16 AppFunctions**：新增 `device-tools-appfunctions` 模块，把 `ToolSpec.schema()`
  转成平台 `@AppFunctionSerializable` 数据类，复用现有 handler。

## 与 andagent / ADB 方案的差异

| 维度 | ADB 外部控制 | andagent 单体应用 | 本库 |
| --- | --- | --- | --- |
| 进程边界 | 外部 PC/服务 | App 内 | App 内 |
| 工具定义 | 命令脚本 | 手写注册 | 声明式注解 + 生成 |
| 复用成本 | 高（需设备连接） | 高（拷贝代码） | 一行依赖 |
| 类型安全 | 无 | 依赖手写 | 编译期 + 调用期 |
| 权限模型 | shell 权限 | App 权限 | App 权限，库不注入 |
| 可测试性 | 弱 | 需真机 | core 纯 JVM 可单测 |

## 审查修复（v0.1.1）

`docs/AUDIT.md` 记录了一轮逐文件暴力审查：3 个 P0（真机崩溃级）、8 个 P1（安全/语义）、
8 个 P2（健壮性）问题及修复。对架构影响最大的三处：

1. **core 的并发层全部降到 Java API 1**：`CompletableFuture` / `orTimeout` / `ForkJoinPool`
   在 `minSdk=23` 不可用，改为 `FutureTask` + `ScheduledExecutorService` + `ToolFuture`。
2. **审计收口**：`invoke()` 的所有提前 return 统一经过 `finish()`，被拦截的调用不再漏审计。
3. **HITL 单一归属**：`asAdkTools()` 自动创建 `DELEGATE_TO_ADK` 有效副本，ADK 与库不再同时
   要求确认；`LEGACY_RULES` 成为权限版本换算的单一事实源。

这些不变量已写进 `scripts/verify.py`，回归会被静态校验直接拦下。
