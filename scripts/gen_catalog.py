#!/usr/bin/env python3
"""从 @DeviceTool 注解生成 docs/TOOL_CATALOG.md。用法： python3 scripts/gen_catalog.py"""
from __future__ import annotations

import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from verify import ROOT, ANDROID, CORE, annotation_block, field  # noqa: E402

perm_source = (CORE / "io/github/devicebridge/core/Annotations.kt").read_text(encoding="utf-8")
CONST_TO_LITERAL = dict(
    re.findall(r'const val ([A-Z_]+)\s*=\s*"(android\.permission\.[A-Z_]+)"', perm_source)
)

# 单一事实源：直接解析 AndroidDeviceRuntime.LEGACY_RULES，不在此处重复硬编码。
runtime_source = (
    ANDROID / "io/github/devicebridge/android/AndroidDeviceRuntime.kt"
).read_text(encoding="utf-8")
LEGACY: dict[str, int] = {}
for new_const, legacy_const, max_sdk in re.findall(
    r"AndroidPermissions\.([A-Z_]+) to LegacyPermissionRule\(AndroidPermissions\.([A-Z_]+), (\d+)\)",
    runtime_source,
):
    legacy = CONST_TO_LITERAL.get(legacy_const, legacy_const)
    LEGACY[legacy] = max(LEGACY.get(legacy, 0), int(max_sdk))

rows = []
for f in sorted((ANDROID / "io/github/devicebridge/android/providers").rglob("*.kt")):
    src = f.read_text(encoding="utf-8")
    for m in re.finditer(r"@DeviceTool\(", src):
        block, _ = annotation_block(src, m.start())
        literal = re.findall(r'"(android\.permission\.[A-Z_]+)"', block)
        consts = re.findall(r"AndroidPermissions\.([A-Z_]+)", block)
        perms = sorted(set(literal + [CONST_TO_LITERAL[c] for c in consts if c in CONST_TO_LITERAL]))
        rows.append({
            "group": field(block, "group") or "general",
            "name": field(block, "name") or "",
            "description": field(block, "description") or "",
            "dangerous": "dangerous = true" in block,
            "confirm": "requireConfirmation = true" in block,
            "perms": perms,
            "file": f.name,
        })
rows.sort(key=lambda r: (r["group"], r["name"]))

out = [
    "# 设备工具目录（自动生成）",
    "",
    f"> 由 `scripts/gen_catalog.py` 从 `@DeviceTool` 注解直接抽取，共 **{len(rows)}** 个工具、"
    f"**{len(set(r['group'] for r in rows))}** 个能力组。修改源码后重新生成，勿手写。",
    "",
    "| 能力组 | 工具名 | 模型可见描述 | 门禁 |",
    "| --- | --- | --- | --- |",
]
for r in rows:
    flags = []
    if r["dangerous"]:
        flags.append("dangerous（默认关闭）")
    if r["confirm"]:
        flags.append("需二次确认")
    if r["perms"]:
        flags.append("权限")
    out.append(f"| `{r['group']}` | `{r['name']}` | {r['description']} | {', '.join(flags) or '—'} |")

out += ["", "## 按组汇总", "", "| 能力组 | 工具数 | 源文件 |", "| --- | --- | --- |"]
for g in sorted({r["group"] for r in rows}):
    grp = [r for r in rows if r["group"] == g]
    files = sorted({r["file"] for r in grp})
    out.append(f"| `{g}` | {len(grp)} | {', '.join(f'`{x}`' for x in files)} |")

out += [
    "",
    "## 权限清单（宿主按需声明）",
    "",
    "库本身**不声明任何权限**。以下为工具注解里出现的权限字面量，宿主用 "
    "`DeviceTools.requiredPermissions(registry)` / `manifestSnippet(registry)` 按需取用：",
    "",
    "```xml",
]
all_perms = sorted({p for r in rows for p in r["perms"]})
out += [f'<uses-permission android:name="{p}" />' for p in all_perms]
out += [
    "```",
    "",
    "### 旧系统兼容权限（同样由脚本从 `LEGACY_RULES` 推导）",
    "",
    "Android 13+ 的 `POST_NOTIFICATIONS` / `READ_MEDIA_*` 与 Android 12+ 的 "
    "`BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` 在旧设备上会回退到下列 legacy 权限。"
    "**只声明上面的新权限会让旧设备永远卡在授权态**，宿主请用 "
    "`DeviceTools.manifestSnippet(registry)` 一并声明；`requiredPermissions(registry)` "
    "只返回当前 SDK 真正需要运行时申请的权限。",
    "",
    "```xml",
]
out += [
    f'<uses-permission android:name="{name}" android:maxSdkVersion="{max_sdk}" />'
    for name, max_sdk in sorted(LEGACY.items())
]
out += ["```", ""]

target = ROOT / "docs/TOOL_CATALOG.md"
target.write_text("\n".join(out) + "\n", encoding="utf-8")
print(f"wrote {target.relative_to(ROOT)}: {len(rows)} tools, {len(all_perms)} permissions")
