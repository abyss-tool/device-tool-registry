#!/usr/bin/env python3
"""纯 Python 静态校验：不需要 Android SDK / Gradle / Kotlin 编译器。

用法： python3 scripts/verify.py
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT / "device-tools-android/src/main/kotlin"
CORE = ROOT / "device-tools-core/src/main/kotlin"
KSP = ROOT / "device-tools-ksp/src/main/kotlin"
ADK = ROOT / "device-tools-adk/src/main/kotlin"

errors: list[str] = []
info: list[str] = []

NAME_RE = re.compile(r"^[a-z][a-z0-9_]{1,63}$")


def strip_literals(src: str) -> str:
    """去掉字符串/字符/行注释/块注释，只留结构字符，用于括号平衡检查。"""
    out, i, n = [], 0, len(src)
    while i < n:
        c = src[i]
        if c == "/" and i + 1 < n and src[i + 1] == "/":
            j = src.find("\n", i)
            i = n if j < 0 else j
            continue
        if c == "/" and i + 1 < n and src[i + 1] == "*":
            j = src.find("*/", i + 2)
            i = n if j < 0 else j + 2
            continue
        # Kotlin 三引号字符串：整体跳过，内部的 {} 不是结构括号
        if src.startswith('"""', i):
            j = src.find('"""', i + 3)
            i = n if j < 0 else j + 3
            continue
        if c == '"':
            i += 1
            while i < n:
                if src[i] == "\\":
                    i += 2
                    continue
                if src[i] == '"':
                    i += 1
                    break
                i += 1
            continue
        if c == "'":
            i += 1
            while i < n:
                if src[i] == "\\":
                    i += 2
                    continue
                if src[i] == "'":
                    i += 1
                    break
                i += 1
            continue
        out.append(c)
        i += 1
    return "".join(out)


def balanced(src: str) -> bool:
    s = strip_literals(src)
    pairs = {")": "(", "]": "[", "}": "{"}
    stack: list[str] = []
    for ch in s:
        if ch in "([{":
            stack.append(ch)
        elif ch in pairs:
            if not stack or stack.pop() != pairs[ch]:
                return False
    return not stack


def annotation_block(src: str, start: int) -> tuple[str, int]:
    """从 '@DeviceTool(' 起截取到配对右括号，返回 (内容, 结束下标)。"""
    depth, i, n = 0, start, len(src)
    while i < n:
        if src[i] == '"':
            i += 1
            while i < n:
                if src[i] == "\\":
                    i += 2
                    continue
                if src[i] == '"':
                    i += 1
                    break
                i += 1
            continue
        if src[i] == "(":
            depth += 1
        elif src[i] == ")":
            depth -= 1
            if depth == 0:
                return src[start:i + 1], i + 1
        i += 1
    raise ValueError("unbalanced @DeviceTool annotation")


def field(block: str, key: str) -> str | None:
    m = re.search(rf"\b{key}\s*=\s*\"((?:[^\"\\]|\\.)*)\"", block)
    return m.group(1) if m else None


def main() -> int:
    all_kt = sorted(
        p for p in ROOT.rglob("*.kt")
        if not any(part.startswith(".") or part == "build" for part in p.relative_to(ROOT).parts)
    )
    if not all_kt:
        errors.append("no Kotlin sources found")
    for f in all_kt:
        if not balanced(f.read_text(encoding="utf-8")):
            errors.append(f"unbalanced braces/brackets: {f.relative_to(ROOT)}")

    # ---- 对抗式不变量：这些是上一轮审查抓到并修掉的问题，禁止回归 ----
    core_text_all = "\n".join(p.read_text(encoding="utf-8") for p in CORE.rglob("*.kt"))
    # 只看代码行：注释里出现「不使用 X」这类说明是允许的。
    core_code = "\n".join(
        line for line in core_text_all.splitlines()
        if not line.lstrip().startswith(("*", "//", "/*"))
    )
    for banned in ["CompletableFuture", ".orTimeout(", "ForkJoinPool", ".removeIf(", ".computeIfAbsent("]:
        if banned in core_code:
            errors.append(
                f"core must not use Java8/Android24+ API '{banned}' (minSdk=23)"
            )
    if "import android." in core_text_all or "import androidx." in core_text_all:
        errors.append("core must stay pure-JVM: no Android imports")
    if (ANDROID / "io/github/devicebridge/android/ReflectiveToolScanner.kt").exists():
        errors.append("duplicate ReflectiveToolScanner in android module; core owns it now")

    gradlew = (ROOT / "gradlew").read_text(encoding="utf-8")
    gradlew_line = re.search(r"^DEFAULT_JVM_OPTS=(.*)$", gradlew, re.M)
    if gradlew_line and gradlew_line.group(1).strip().startswith("'"):
        errors.append("gradlew DEFAULT_JVM_OPTS has nested quotes; java would receive literal quotes")

    selftest = (
        ROOT / "device-tools-core/src/test/kotlin/io/github/devicebridge/core/CoreSelfTest.kt"
    ).read_text(encoding="utf-8")
    if "|| true" in selftest:
        errors.append("CoreSelfTest contains a tautological assertion (|| true)")

    # core 关键类型必须齐全
    core_text = core_text_all
    for symbol in [
        "annotation class DeviceTool", "annotation class DeviceParam",
        "annotation class InjectDeviceContext", "annotation class DeviceToolSet",
        "class ToolRegistry", "sealed class ToolResult", "sealed class ToolType",
        "interface DeviceRuntime", "data class DeviceToolsConfig",
        "fun jObj(", "object Json",
    ]:
        if symbol not in core_text:
            errors.append(f"core missing: {symbol}")

    # 提取全部 @DeviceTool
    tools: list[dict] = []
    for f in sorted((ANDROID / "io/github/devicebridge/android/providers").rglob("*.kt")):
        src = f.read_text(encoding="utf-8")
        if "@DeviceTool(" in src and "@DeviceToolSet" not in src:
            errors.append(f"provider without @DeviceToolSet: {f.name}")
        for m in re.finditer(r"@DeviceTool\(", src):
            try:
                block, end = annotation_block(src, m.start())
            except ValueError as e:
                errors.append(f"{f.name}: {e}")
                continue
            name = field(block, "name")
            desc = field(block, "description")
            group = field(block, "group") or "general"
            dangerous = "dangerous = true" in block
            confirm = "requireConfirmation = true" in block
            perms = re.findall(r'"(android\.permission\.[A-Z_]+)"', block)
            consts = re.findall(r"AndroidPermissions\.([A-Z_]+)", block)

            # 注解之后最近的 fun 必须返回 ToolResult
            tail = src[end:]
            fn = re.search(r"\bfun\s+(\w+)\s*\(", tail)
            ret = re.search(r"\bfun\s+\w+\s*\(.*?\)\s*:\s*([\w.]+)", tail, re.S)
            if not fn or not ret or ret.group(1) != "ToolResult":
                errors.append(f"{f.name}: tool '{name}' must be a fun returning ToolResult")

            tools.append({
                "file": f.name, "name": name or "", "func": fn.group(1) if fn else "",
                "desc": desc or "", "group": group, "dangerous": dangerous,
                "confirm": confirm, "perms": perms, "consts": consts,
            })

    # 唯一性 / 命名 / 描述
    seen: dict[str, str] = {}
    for t in tools:
        if not NAME_RE.match(t["name"]):
            errors.append(f"{t['file']}: bad tool name '{t['name']}'")
        if not t["desc"].strip():
            errors.append(f"{t['file']}: tool '{t['name']}' has empty description")
        if t["name"] in seen:
            errors.append(f"duplicate tool name '{t['name']}' in {seen[t['name']]} and {t['file']}")
        seen[t["name"]] = t["file"]

    # 权限常量必须都在 AndroidPermissions 中定义
    permissions_src = (CORE / "io/github/devicebridge/core/Annotations.kt").read_text(encoding="utf-8")
    declared_consts = set(re.findall(r"const val ([A-Z_]+)\s*=", permissions_src))
    for t in tools:
        for c in t["consts"]:
            if c not in declared_consts:
                errors.append(f"{t['file']}: unknown AndroidPermissions.{c} on '{t['name']}'")

    # 所有 provider 都要出现在默认清单里
    device_tools = (ANDROID / "io/github/devicebridge/android/DeviceTools.kt").read_text(encoding="utf-8")
    for f in sorted((ANDROID / "io/github/devicebridge/android/providers").rglob("*.kt")):
        cls = re.search(r"@DeviceToolSet\([^)]*\)\s*class\s+(\w+)", f.read_text(encoding="utf-8"))
        if cls and cls.group(1) not in ("NotificationCaptureService",) and f"{cls.group(1)}(runtime)" not in device_tools:
            errors.append(f"provider {cls.group(1)} missing in DeviceTools.defaultProviders()")

    # ADK / KSP / sample 关键入口
    checks = {
        "ksp provider": (KSP / "io/github/devicebridge/ksp/DeviceToolProcessor.kt", "class DeviceToolProcessorProvider"),
        "ksp service": (ROOT / "device-tools-ksp/src/main/resources/META-INF/services/com.google.devtools.ksp.processing.SymbolProcessorProvider", "DeviceToolProcessorProvider"),
        "adk bridge": (ADK / "io/github/devicebridge/adk/AdkBridge.kt", "fun ToolRegistry.asAdkTools()"),
        "adk HITL fix": (ADK / "io/github/devicebridge/adk/AdkBridge.kt", "ConfirmationPolicy.DELEGATE_TO_ADK"),
        "adk spi": (ADK / "io/github/devicebridge/adk/AgentRuntime.kt", "interface AgentRuntime"),
        "core reflect scanner": (CORE / "io/github/devicebridge/core/ReflectiveToolScanner.kt", "object ReflectiveToolScanner"),
        "ksp multi-round": (KSP / "io/github/devicebridge/ksp/DeviceToolProcessor.kt", "override fun finish()"),
        "unified audit exit": (CORE / "io/github/devicebridge/core/ToolRegistry.kt", "private fun finish("),
        "legacy permission rules": (ANDROID / "io/github/devicebridge/android/AndroidDeviceRuntime.kt", "LEGACY_RULES"),
        "manifest legacy output": (ANDROID / "io/github/devicebridge/android/DeviceTools.kt", "android:maxSdkVersion"),
        "audit report": (ROOT / "docs/AUDIT.md", "P0"),
        "full reflective scan driver": (ROOT / "device-tools-android/src/test/kotlin/io/github/devicebridge/android/FullScanMain.kt", "Full reflective scan OK"),
        "sample": (ROOT / "sample/src/main/kotlin/io/github/devicebridge/sample/MainActivity.kt", "DeviceTools.install("),
        "gradle android module": (ROOT / "device-tools-android/build.gradle.kts", "ksp(project(\":device-tools-ksp\"))"),
        "gradle adk module": (ROOT / "device-tools-adk/build.gradle.kts", "google.adk.kotlin.core.android"),
        "settings": (ROOT / "settings.gradle.kts", "include(\":device-tools-adk\")"),
        "manifest": (ROOT / "device-tools-android/src/main/AndroidManifest.xml", "manifest"),
    }
    for label, (path, needle) in checks.items():
        if not path.exists() or needle not in path.read_text(encoding="utf-8"):
            errors.append(f"{label} check failed ({path.relative_to(ROOT)})")

    groups = sorted({t["group"] for t in tools})
    info.append(f"Kotlin files checked      : {len(all_kt)}")
    info.append(f"@DeviceTool declarations : {len(tools)}")
    info.append(f"groups                   : {', '.join(groups)}")
    info.append(f"dangerous (opt-in)       : {sum(1 for t in tools if t['dangerous'])}")
    info.append(f"confirmation-gated       : {sum(1 for t in tools if t['confirm'])}")
    info.append(f"permission-gated         : {sum(1 for t in tools if t['perms'] or t['consts'])}")

    print("== device-tool-registry static verification ==")
    for line in info:
        print("  " + line)
    if errors:
        print(f"\nFAILED with {len(errors)} error(s):")
        for e in errors:
            print("  - " + e)
        return 1
    print("\nOK: all structural checks passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
