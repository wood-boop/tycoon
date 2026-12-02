#!/usr/bin/env bash
# typecheck.sh —— 用 kotlin-compiler-embeddable + android.jar 对移植源码做类型检查。
#
# 说明：本机是 arm64 proot，没有 Android SDK/build-tools（aapt2、d8 只有 x86_64 版），
# 出不了 APK。这个脚本只验证 Kotlin 能否编译通过。
#
# 用法：
#   tools/typecheck.sh                # 检查 app/src/main/java
#   tools/typecheck.sh some/Dir       # 指定目录
set -euo pipefail

REPO_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
T="${TOOLCHAIN:-/root/workspace/toolchain}"
SRC="${1:-$REPO_ROOT/app/src/main/java}"
OUT="$REPO_ROOT/build/typecheck"

[ -f "$T/android.jar" ] || { echo "缺 $T/android.jar，先跑 tools/setup-typecheck.sh" >&2; exit 2; }
[ -f "$T/libs/kotlin-compiler-embeddable.jar" ] || { echo "缺 kotlin 编译器，先跑 tools/setup-typecheck.sh" >&2; exit 2; }

# 编译期 classpath：android.jar + 所有依赖（去掉编译器自身与插件）
LIBCP="$(ls "$T"/libs/*.jar | grep -v kotlin-compiler-embeddable | grep -v serialization-plugin | tr '\n' ':')"
PLUGIN="$T/libs/serialization-plugin.jar"

rm -rf "$OUT" && mkdir -p "$OUT"

# 编译器自身的 classpath 直接给 libs/*（含 trove4j、coroutines）
java -Xmx2g -cp "$T/libs/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 \
  -classpath "$T/android.jar:$LIBCP" \
  -Xplugin="$PLUGIN" \
  -d "$OUT" "$SRC"

echo "[ok] 编译通过，产物：$OUT（$(find "$OUT" -name '*.class' | wc -l) 个 class）"
