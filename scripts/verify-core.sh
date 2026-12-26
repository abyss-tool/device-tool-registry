#!/bin/sh
# 真编译验证：不需要 Gradle / Android SDK / JDK 17，只要 JDK 11+ 与网络。
# 下载 Kotlin 编译器与 KSP API 到 .verify-toolchain/（不进交付包），然后：
#   1) 编译 device-tools-core 全部源码 + 自测
#   2) 运行全量对抗式自测
#   3) 编译 device-tools-ksp 处理器源码
set -eu

ROOT=$(cd "$(dirname "$0")/.." >/dev/null 2>&1 && pwd -P)
TC="$ROOT/.verify-toolchain"
BASE="https://mirrors.cloud.tencent.com/nexus/repository/maven-public"
OUT="$TC/out"
KSP_OUT="$TC/ksp_out"

mkdir -p "$TC" "$OUT" "$KSP_OUT"

fetch() {
    _path="$1"
    _file=$(basename "$_path")
    if [ -s "$TC/$_file" ]; then
        echo "  cached  $_file"
        return
    fi
    echo "  fetch   $_file"
    curl -sS -f -L --max-time 180 -o "$TC/$_file" "$BASE/$_path" || {
        echo "ERROR: cannot download $_path" >&2
        echo " mirror unreachable; use Gradle instead: ./gradlew :device-tools-core:runSelfTest" >&2
        exit 1
    }
}

echo "== 1/4 prepare toolchain =="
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
    com/google/devtools/ksp/symbol-processing-common-deps/2.1.20-2.0.1/symbol-processing-common-deps-2.1.20-2.0.1.jar
do fetch "$spec"; done

CP=$(ls "$TC"/*.jar | paste -sd:)

echo "== 2/4 compile device-tools-core =="
rm -rf "$OUT" "$KSP_OUT"; mkdir -p "$OUT" "$KSP_OUT"
CORE_SRC=$(find "$ROOT/device-tools-core/src/main/kotlin" "$ROOT/device-tools-core/src/test/kotlin" -name '*.kt' | sort)
# shellcheck disable=SC2086
java -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -jvm-target 11 -no-stdlib -no-reflect -classpath "$CP" -d "$OUT" $CORE_SRC

echo "== 3/4 run core self test =="
java -cp "$OUT:$CP" io.github.devicebridge.core.CoreSelfTestKt

echo "== 4/4 compile device-tools-ksp =="
KSP_SRC=$(find "$ROOT/device-tools-ksp/src/main/kotlin" -name '*.kt' | sort)
# shellcheck disable=SC2086
java -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -jvm-target 11 -no-stdlib -no-reflect -classpath "$CP:$OUT" -d "$KSP_OUT" $KSP_SRC

echo "== 5/5 static structure check =="
python3 "$ROOT/scripts/verify.py"

echo
echo "ALL CHECKS PASSED (core compiled + self test + KSP compiled + structure verified)."
