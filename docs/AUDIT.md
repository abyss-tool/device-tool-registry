# 暴力审查报告（v0.1.1）

> 这一轮不新增功能，只做对抗式审查：假定每个模块都是错的，逐文件找能让它**在真机上崩、
> 在安全上漏、在文档上撒谎**的地方，找到即修，并把防护固化进静态校验与运行时自测。
> 工具数量保持 50 个不变；变更集中在内核、适配层、权限清单与构建脚本。

## 0. 审查方法

| 手段 | 覆盖范围 |
| --- | --- |
| 逐文件静态审读 | 34 个 Kotlin 文件、7 个 Gradle 脚本、4 个验证脚本、2 个 Manifest、ProGuard 规则 |
| 真编译 | Kotlin 2.1.20 / KSP API 2.1.20-2.0.1 / API 35 `android-all` / **ADK Kotlin 1.0.0 真实 AAR** |
| 对抗式运行时自测 | 70 项断言（含反射回退路径真实执行） |
| API level 逐符号核对 | 以 `minSdk = 23` 为基准扫所有 `java.*` / Android API 调用 |
| 文档 ↔ 实现一致性 | README / ARCHITECTURE / TOOL_CATALOG 逐条比对代码 |
| 威胁建模 | 模型幻觉、参数注入、权限绕过、token 重放、上下文爆炸、审计绕过、HITL 死锁 |

---

## 1. P0：致命（真机崩溃或功能完全失效）

| # | 位置 | 问题 | 修复 | 验证 |
| --- | --- | --- | --- | --- |
| **P0-1** | `core/ToolRegistry.invokeAsync` | 使用 `CompletableFuture` + `orTimeout` + `ForkJoinPool.commonPool()`。`CompletableFuture` 在 **Android API 24** 才加入，`orTimeout` 是 **Java 9** API；`minSdk=23` 设备上首次调用即 `NoClassDefFoundError` / `NoSuchMethodError`。 | 全部换成 `FutureTask` + `Executors.newCachedThreadPool` + `newSingleThreadScheduledExecutor`；新增 `ToolFuture`（`get()` 自带超时且返回结构化 `TIMEOUT`）；增加不阻塞调用线程的回调重载 `invokeAsync(call, onResult)`。全链路只用 `java.util.concurrent` 的 API 1 类。 | 自测 `async Future timeout` / `async callback delivered exactly once`；`verify.py` 禁止 `CompletableFuture`、`orTimeout`、`ForkJoinPool`、`.removeIf(`、`computeIfAbsent` 出现在 core |
| **P0-2** | `gradlew` | `DEFAULT_JVM_OPTS='"-Xmx64m" "-Xms64m"'` 在 POSIX shell 里内层引号成为**字面参数**，`java` 收到 `"-Xmx64m"` 直接报 Unrecognized option，整个 Gradle 入口不可用。 | 改为 `DEFAULT_JVM_OPTS="-Xmx64m -Xms64m"`。 | `verify.py` 正则检查 `DEFAULT_JVM_OPTS` 行不得以单引号开头 |
| **P0-3** | `ksp/DeviceToolProcessor` | `process()` 单轮生成并用 `generated` 标志提前返回；KSP 多轮/增量编译时符号分批出现，会**漏掉部分工具甚至不生成文件**。 | 改为 `process()` 累积（`accumulated` / `seenFunctions` / `sourceFiles`），`override fun finish()` 聚合去重、校验、生成。 | 处理器真编译 + 生成代码契约渲染 + 生成代码二次编译；`verify.py` 检查 `override fun finish()` |

---

## 2. P1：安全与语义

| # | 位置 | 问题 | 修复 | 验证 |
| --- | --- | --- | --- | --- |
| **P1-1** | `core/ToolRegistry.invoke` | `UNKNOWN_TOOL` / `NeedsPermission` / `NeedsConfirmation` / `INVALID_ARGUMENTS` 全部**提前 return，不写审计事件**。被拦截的调用恰恰是最需要留痕的（模型试探危险工具）。 | 唯一收口 `finish(call, spec, started, raw)`：截断 → 写 `ToolAuditEvent` → 返回；`errorCode` 补全 `PERMISSION_DENIED` / `CONFIRMATION_REQUIRED` / `UNSUPPORTED_ON_DEVICE`。 | 6 条审计断言：未知工具、参数错误、成功、权限拒绝、确认门禁、脱敏 |
| **P1-2** | `core/ToolRegistry.confirmTokens` | `ConcurrentHashMap<String,String>` **只增不减**：模型拿到 token 后丢弃即永久驻留；token 无有效期。 | `PendingConfirmation(tool, createdAt, sequence)`；`confirmTokenTtlMs`（默认 5 分钟）+ `confirmTokenMaxEntries`（默认 256）+ **单调序列号**确定性淘汰（同毫秒签发不再抖动）；token 用后即焚。 | `confirm token expires (TTL)` / `oldest token evicted by capacity cap` / `token is single use` |
| **P1-3** | `adk/AdkBridge.asAdkTools` | **双重 HITL 死锁**：registry 默认 `REQUIRE_TOKEN` 要求模型自己带 `confirm_token` 重试，而 `DeviceFunctionTool(requiresConfirmation=true)` 走的是 ADK 的 `ToolConfirmation` 协议，不会把 token 塞回 args → 用户确认后仍返回 `confirmation_required`。 | `asAdkTools()` 自动构造 `DELEGATE_TO_ADK` 策略的**有效副本**，让 ADK 独占确认流程；权限/审计/超时等配置原样保留；提供 `needsAdkPolicyOverride()` 自检。 | 自测 `ADK delegation skips token gate`；适配层对 ADK 1.0.0 真实 AAR 编译 |
| **P1-4** | `android/AndroidDeviceRuntime` + `DeviceTools` | **旧设备权限死锁且文档撒谎**：`READ_MEDIA_*` / `BLUETOOTH_CONNECT|SCAN` 在旧系统回退到 `READ_EXTERNAL_STORAGE` / `BLUETOOTH`，但 `requiredPermissions()` 只吐出新权限，宿主按它生成 Manifest 后旧设备 `checkSelfPermission(legacy)` 永远 DENIED，工具永久卡在授权态；README 却写「不会让工具永远停在授权态」。 | 建立单一事实源 `LEGACY_RULES`（含 `maxSdk`）；`applicablePermissions()` 按 SDK 换算运行时申请项；`manifestSnippet()` 输出带 `android:maxSdkVersion` 的 legacy 声明；`requiredPermissions()` 只返回当前 SDK 适用项；文档改写。 | Android 模块对 API 35 编译；`verify.py` 检查 `LEGACY_RULES` 与 `android:maxSdkVersion` |
| **P1-5** | `core/Json` | `Json.stringify(Num(Double.NaN))` 输出 `NaN`（**非法 JSON**）；`Json.parse("1e400")` 得到 `Infinity`。传感器分辨率、温度一旦非有限就会污染模型上下文。 | `JsonValue.of` / `toPlain` / `normalizeNumber` / `Parser.readNumber` 四处拦截：非有限降级 `null` 或抛 `JsonParseException`。 | 5 条断言（NaN / Infinity / `1e400` / `toPlain` / `3.0`） |
| **P1-6** | `core/Types.ToolType.decode` | 整数**静默截断**：`3e9` → `toInt()` 饱和、`1e22` → `Long.MAX_VALUE`、`3.7` → `3`。模型传错数值会执行错误动作而不报错。 | `integerText()` 用 `BigDecimal.longValueExact()` 精确校验范围与小数；`normalizeNumber` 对超出 Long 范围的 Double 保留科学计数法而非 `toLong()`。 | 3 条断言（Int 溢出 / 小数注入 / Long 溢出） |
| **P1-7** | `core/ToolRegistry` + `android/AndroidSupport` | `catch (Throwable)` 把 `OutOfMemoryError`、`CancellationException` 伪装成 `PLATFORM_ERROR`，上层无法区分「工具失败」与「任务取消/虚拟机异常」。 | `VirtualMachineError` 与 `CancellationException` 一律重抛。 | `cancellation is rethrown, not swallowed` |
| **P1-8** | `core/ToolRegistry.truncate` | `text.take(maxChars - 160)` 包装后仍可能**超过** `maxChars`（`display_text` 额外占 ~30 字符）。 | 循环折半裁剪 + 去掉 `displayText` + 极简兜底，硬性保证最终 JSON 长度 ≤ 预算。 | `truncate strictly respects budget` |

---

## 3. P2：健壮性与一致性

| # | 问题 | 修复 |
| --- | --- | --- |
| **P2-1** | `ReflectiveToolScanner` 位于 android 模块并直接调 `android.util.Log`，**从未被真实运行验证**（之前只编译过）。 | 下沉到纯 JVM `core`，`onSkip` 回调注入；Android 侧只包一层 `Log.w`。新增 12 条运行时断言，覆盖枚举 / 默认值 / 可空 / `@InjectDeviceContext` 注入 / schema 形状 / 审计。 |
| **P2-2** | 反射路径对 Kotlin 非空原始类型（如 `Int`）的可选参数传 `null` 给 `Method.invoke` 会抛 `IllegalArgumentException`。 | `zeroFor(clazz)` 补零值。 |
| **P2-3** | 反射路径未校验 `@DeviceTool` 方法的返回类型，只在调用时 `as? ToolResult` 静默降级。 | `register()` 里用 `isAssignableFrom` 提前校验，违规即 `onSkip`。 |
| **P2-4** | `requiredPermissions()` 把**展开后的** legacy 项再喂给 `applicablePermissions()`，导致 Android 13+ 多申请 `READ_EXTERNAL_STORAGE`。 | 从原始权限集合按 SDK 换算，不二次展开。 |
| **P2-5** | 自测里出现 `\|\| true` 恒真断言与 `isFailure` 宽松兜底（自欺式测试）。 | 删除，改为精确判定；`verify.py` 禁止 `\|\| true`。 |
| **P2-6** | 文档中「33 项自测」「`invokeAsync` 返回 CompletableFuture」等描述过时。 | README / ARCHITECTURE 全文同步。 |
| **P2-7** | `verify.py` 的括号平衡检查不认识 Kotlin 三引号字符串，对合法源码误报。 | `strip_literals()` 先整体跳过 `"""` 块。 |
| **P2-8** | `gradlew` 缺 jar 时提示不够明确。 | 提示改为可直接执行的 `sh scripts/verify-android.sh`。 |
| **P2-9** | `ContactsTools` 的实例字段 `uri` / `projection`、`MediaStoreTools` companion 的 `MEDIA_URIS` 在**构造 provider 时**就触发 Android 静态类初始化，纯 JVM 根本加载不了 provider，全量反射扫描无从谈起。 | 改为惰性 getter / 函数；provider 构造不再触碰 Android 静态字段（对 KSP 生成代码的类初始化也更友好）。 |
| **P2-10** | 全量反射扫描驱动最初断言「默认配置应有 50 个工具」，实际 46 个——4 个 `dangerous` 工具被正确过滤，是**断言写错**而不是实现错。 | 驱动改成同时验证两种配置：默认 46（无 dangerous 泄漏）、`allowDangerous=true` 时 50（含 4 个 dangerous），把过滤行为变成一条正面证据。 |

---

## 4. 对抗性检查清单（逐项结论）

| 攻击面 / 故障 | 结果 | 防护位置 |
| --- | --- | --- |
| 模型幻觉出不存在的工具名 | 返回 `UNKNOWN_TOOL` + 前 20 个可用名，便于自我纠正；已留痕 | `ToolRegistry.finish` |
| 缺必填参数 / 类型不符 | `INVALID_ARGUMENTS`，**不执行 handler** | `ParamSpec.type.decode` |
| 非法枚举值 | 拒绝，枚举值写进 JSON Schema | `ToolType.TEnum` |
| 数值溢出 / 小数注入 / `1e400` | 精确拒绝，不静默饱和 | `integerText` / `Json.Parser` |
| 路径穿越 `../../` | `canonicalFile` 锁死在应用私有 `filesDir` | `FilesTools.resolve` |
| 权限缺失仍想执行 | `NeedsPermission`，handler 不运行 | `invoke` 权限门禁 |
| 未授权调用危险工具 | 注册期即过滤（dangerous 默认关闭） | `DeviceToolsConfig.isEnabled` |
| token 重放 | 用后即焚 | `confirmTokens.remove` |
| token 长期囤积 | TTL + 容量淘汰（确定性） | `pruneConfirmations` |
| 一次查询把媒体库塞进上下文 | 行数上限 + `maxResultChars` 硬截断 | `asJsonArray` / `truncate` |
| 传感器 / ContentResolver 卡死 | 单工具 `timeoutMs` + 看门狗，调用线程不阻塞 | `ToolFuture` / `invokeAsync(call, onResult)` |
| 工具内部抛异常 | 结构化 `Failure`，不击穿 Agent 循环 | `invoke` / `deviceResult` |
| OOM / 任务取消 | 重抛，不伪装成工具失败 | 同上 |
| 绕过审计（走提前 return） | 所有出口统一 `finish` | `ToolRegistry` |
| 日志泄露短信正文 / 剪贴板 | `ToolAuditSink.redacting` | `Config` |
| ADK 与库双重确认死锁 | 自动让权给 ADK | `asAdkTools` |
| 旧设备权限永久卡住 | `LEGACY_RULES` + `maxSdkVersion` | `AndroidDeviceRuntime` / `DeviceTools` |
| 反射路径丢参数名 | 强制 `@DeviceParam(name=...)`，缺失即跳过 | `ReflectiveToolScanner` |
| KSP 多轮漏符号 | `process` 累积 + `finish` 聚合 | `DeviceToolProcessor` |

---

## 5. 验证证据

```
sh scripts/verify-android.sh   → 9/9 PASS
  core 编译 + 70 项对抗式自测
  KSP 处理器 + 生成代码契约渲染
  生成出的 GeneratedDeviceTools.kt 二次编译
  50 个设备工具对 API 35 编译（仅 3 个平台弃用警告）
  全量反射扫描：15 个真实 provider 在 JVM 上真实注册
      → 50 工具 / 49 参数 / 17 权限 / 4 dangerous / 10 确认门禁
      → 默认配置 46 个（4 个 dangerous 被过滤），显式放行 50 个
      → 与 verify.py 的静态统计逐项吻合，无任何声明被 onSkip 跳过
  ADK 适配层对 ADK Kotlin 1.0.0 真实 AAR 编译
  sample 编译
  verify.py 结构不变量校验
```

运行时用 Java 8 字节码的 API 29 `android-all` stub（API 35 stub 是 Java 17 字节码，
JDK 11 加载不了）；编译仍对 API 35 进行，两者互不干扰。

3 个已知弃用警告（`scaledDensity` / `getParcelableArrayExtra` / `WifiManager.connectionInfo`）
均来自平台 API 演进而非本库逻辑，已按 SDK 分支处理或仅为读取展示字段。

---

## 6. 残留风险（未覆盖，如实声明）

1. **未跑真机**：运行时权限弹窗、HITL 确认 UI、通知监听器授权、各 OEM 的 ContentResolver 列差异都只做了静态审查与编译验证。
2. **KSP 插件端到端未跑**：受限于环境没有完整 Gradle 构建链，本轮验证的是「处理器真编译 + 渲染器契约（5 种参数形态）+ 生成代码二次编译」，没有用 `kotlinc -Xplugin` 让 KSP 真正扫描 50 个源文件。缓解因素是 50 个注解已由**反射路径全量真实注册**，且生成模板被二次编译验证；但 KSP 全量扫描仍建议在 Android Studio / Gradle 环境补一次。
3. **ADK `AgentRunner` 完整循环未跑**：只验证了适配层对 1.0.0 AAR 可编译，未驱动真实 `LlmAgent` 多轮 function call。
4. **反射路径类型安全弱于 KSP**：JVM 上 Kotlin 可空信息丢失，可选性依赖 `optional` / `defaultValue`；这是刻意取舍，生产推荐 KSP 路径。
5. `ToolFuture.get()` 超时会 `cancel(true)` 中断线程；对不可中断的阻塞调用可能留下短暂后台任务。
6. 后台读剪贴板、Android 10+ 读 Wi-Fi SSID 受系统限制，工具返回空值/降级值而非错误。
7. Android 16 `AppFunctions` 平台路线尚未实现；当前库仍是 in-process Tool Registry。
8. `gradle-wrapper.jar` 二进制未随源码交付，首次使用需 `gradle wrapper --gradle-version 8.11.1`。

---

## 7. API 变更（v0.1.0 → v0.1.1）

- `invokeAsync(call)` 返回类型由 `CompletableFuture<ToolResult>` 改为 `ToolFuture`（不再依赖 API 24+）。
- 新增 `invokeAsync(call, onResult)` 回调重载，推荐 Agent Loop 使用。
- `DeviceToolsConfig` 新增 `confirmTokenTtlMs` / `confirmTokenMaxEntries`。
- `DeviceTools.requiredPermissions()` 语义改为「当前 SDK 适用」；新增 `declaredPermissions()` 与带 `maxSdkVersion` 的 `manifestSnippet()`。
- `ReflectiveToolScanner` 从 `device-tools-android` 移到 `device-tools-core`，签名增加可选 `onSkip`。
- `asAdkTools()` 会自动创建 `DELEGATE_TO_ADK` 有效副本（不再需要宿主手动配）。
