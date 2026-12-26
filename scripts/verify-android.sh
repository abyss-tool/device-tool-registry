#!/bin/sh
# 完整真编译验证（需要网络，首次约下载 320MB 工具链与 Android/ADK stub）。
# 不依赖 Gradle / Android Studio / JDK 17：JDK 11+ 即可。
#
#   1) core 编译 + 全量对抗式自测
#   2) KSP 处理器编译 + 生成代码契约（渲染出真实 GeneratedDeviceTools.kt）
#   3) 编译生成出的注册表代码（验证 KSP 模板）
#   4) 用 API 35 android-all 编译 50 个设备工具
#   5) 在 JVM 上用反射扫描器真实注册 15 个 provider 全部 50 个工具
#   6) 用 ADK Kotlin 1.0.0 真实 AAR 编译适配层
#   7) 编译 sample
#   8) 静态结构校验
set -eu

ROOT=$(cd "$(dirname "$0")/.." >/dev/null 2>&1 && pwd -P)
TC="$ROOT/.verify-toolchain"
BASE="https://mirrors.cloud.tencent.com/nexus/repository/maven-public"

for d in core_out ksp_contract_out android_out generated_out adk_out sample_out scan_out generated adk_aar genai_aar; do
    mkdir -p "$TC/$d"
done

fetch() {
    _path="$1"
    _file=$(basename "$_path")
    [ -s "$TC/$_file" ] && { echo "  cached  $_file"; return; }
    echo "  fetch   $_file"
    curl -sS -f -L --max-time 600 -o "$TC/$_file" "$BASE/$_path" || {
        echo "ERROR: cannot download $_path" >&2; exit 1
    }
}

echo "== 1/9 prepare toolchain =="
for spec in \
    org/jetbrains/kotlin/kotlin-compiler-embeddable/2.1.20/kotlin-compiler-embeddable-2.1.20.jar \
    org/jetbrains/kotlin/kotlin-stdlib/2.1.20/kotlin-stdlib-2.1.20.jar \
    org/jetbrains/kotlin/kotlin-script-runtime/2.1.20/kotlin-script-runtime-2.1.20.jar \
    org/jetbrains/kotlin/kotlin-reflect/2.1.20/kotlin-reflect-2.1.20.jar \
    org/jetbrains/kotlin/kotlin-daemon-embeddable/2.1.20/kotlin-daemon-embeddable-2.1.20.jar \
    org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.9.0/kotlinx-coroutines-core-jvm-1.9.0.jar \
    org/jetbrains/intellij/deps/trove4j/1.0.20181211/trove4j-1.0.20181211.jar \
    org/jetbrains/annotations/24.1.0/annotations-24.1.0.jar \
    com/google/devtools/ksp/symbol-processing-api/2.1.20-2.0.1/symbol-processing-api-2.1.20-2.0.1.jar \
    com/google/devtools/ksp/symbol-processing-common-deps/2.1.20-2.0.1/symbol-processing-common-deps-2.1.20-2.0.1.jar \
    org/robolectric/android-all/15-robolectric-14663667/android-all-15-robolectric-14663667.jar \
    org/robolectric/android-all/10-robolectric-5803371/android-all-10-robolectric-5803371.jar \
    com/google/adk/google-adk-kotlin-core-android/1.0.0/google-adk-kotlin-core-android-1.0.0.aar \
    com/google/genai/google-genai-kotlin-android/1.0.0/google-genai-kotlin-android-1.0.0.aar
do fetch "$spec"; done

rm -rf "$TC"/core_out/* "$TC"/ksp_contract_out/* "$TC"/android_out/* \
       "$TC"/generated_out/* "$TC"/adk_out/* "$TC"/sample_out/* \
       "$TC"/scan_out/* "$TC"/generated/* 2>/dev/null || true

(cd "$TC/adk_aar" && unzip -o -q ../google-adk-kotlin-core-android-1.0.0.aar classes.jar) 2>/dev/null
cp "$TC/adk_aar/classes.jar" "$TC/adk-classes.jar"
(cd "$TC/genai_aar" && unzip -o -q ../google-genai-kotlin-android-1.0.0.aar classes.jar) 2>/dev/null
cp "$TC/genai_aar/classes.jar" "$TC/genai-classes.jar"

CP=$(ls "$TC"/*.jar | grep -v android-all | paste -sd:)
AND="$TC/android-all-15-robolectric-14663667.jar"
# 运行时用 Java 8 字节码的 API 29 stub：API 35 stub 是 Java 17 字节码，JDK 11 加载不了。
AND10="$TC/android-all-10-robolectric-5803371.jar"
KOTLINC="org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"
KC="java -cp $CP $KOTLINC -jvm-target 11 -no-stdlib -no-reflect"

echo "== 2/9 compile + run device-tools-core =="
CORE_SRC=$(find "$ROOT/device-tools-core/src/main/kotlin" "$ROOT/device-tools-core/src/test/kotlin" -name '*.kt' | sort)
# shellcheck disable=SC2086
$KC -classpath "$CP" -d "$TC/core_out" $CORE_SRC
java -cp "$TC/core_out:$CP" io.github.devicebridge.core.CoreSelfTestKt

echo "== 3/9 compile KSP processor + generator contract =="
KSP_SRC=$(find "$ROOT/device-tools-ksp/src/main/kotlin" "$ROOT/device-tools-ksp/src/test/kotlin" -name '*.kt' | sort)
# shellcheck disable=SC2086
$KC -classpath "$CP:$TC/core_out" -d "$TC/ksp_contract_out" $KSP_SRC
java -cp "$TC/ksp_contract_out:$TC/core_out:$CP" \
    io.github.devicebridge.ksp.GeneratorContractMainKt "$TC/generated/GeneratedDeviceTools.kt"

echo "== 4/9 compile 50 Android device tools against API 35 =="
ANDROID_SRC=$(find "$ROOT/device-tools-android/src/main/kotlin" -name '*.kt' | sort)
# shellcheck disable=SC2086
$KC -classpath "$CP:$TC/core_out:$AND" -d "$TC/android_out" $ANDROID_SRC

echo "== 5/9 compile the KSP-generated registry =="
CONTRACT_HELPER=$(find "$ROOT/device-tools-ksp/src/test/kotlin" -name 'ContractInjectedTools.kt')
# shellcheck disable=SC2086
$KC -classpath "$CP:$TC/core_out:$TC/android_out:$AND" -d "$TC/generated_out" \
    "$TC/generated/GeneratedDeviceTools.kt" $CONTRACT_HELPER

echo "== 6/9 full reflective scan of the 15 real providers on JVM =="
SCAN_DRIVER="$ROOT/device-tools-android/src/test/kotlin/io/github/devicebridge/android/FullScanMain.kt"
# shellcheck disable=SC2086
$KC -classpath "$CP:$TC/core_out:$TC/android_out:$AND" -d "$TC/scan_out" $SCAN_DRIVER
java -cp "$TC/scan_out:$TC/android_out:$TC/core_out:$CP:$AND10" \
    io.github.devicebridge.android.FullScanMainKt

echo "== 7/9 compile ADK adapter against ADK Kotlin 1.0.0 =="
ADK_SRC=$(find "$ROOT/device-tools-adk/src/main/kotlin" -name '*.kt' | sort)
# shellcheck disable=SC2086
$KC -classpath "$CP:$TC/core_out:$AND" -d "$TC/adk_out" $ADK_SRC

echo "== 8/9 compile sample =="
SAMPLE_SRC=$(find "$ROOT/sample/src/main/kotlin" -name '*.kt' | sort)
# shellcheck disable=SC2086
$KC -classpath "$CP:$TC/core_out:$TC/android_out:$AND" -d "$TC/sample_out" $SAMPLE_SRC

echo "== 9/9 static structure check =="
python3 "$ROOT/scripts/verify.py"

echo
echo "ALL CHECKS PASSED"
echo "  core compiled + full adversarial self test"
echo "  KSP processor compiled + generated registry compiled"
echo "  Android module (50 tools) compiled against API 35"
echo "  full reflective scan: 15 providers / 50 tools on JVM"
echo "  ADK adapter compiled against ADK Kotlin 1.0.0"
echo "  sample compiled"
