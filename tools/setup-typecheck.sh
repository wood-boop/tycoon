#!/usr/bin/env bash
# setup-typecheck.sh —— 用 Maven Central + Google 仓库搭本机 Kotlin 类型检查环境。
# （GitHub 的 kotlin-compiler.zip 在国内网络经常拉不动，这里换 kotlin-compiler-embeddable）
set -euo pipefail

T="${TOOLCHAIN:-/root/workspace/toolchain}"
M="${MAVEN_MIRROR:-https://repo1.maven.org/maven2}"
KC="${KOTLIN_VERSION:-2.0.21}"
mkdir -p "$T/libs" "$T/_dl"

dl() { # url out
  local url="$1" out="$2"
  if [ -s "$out" ]; then echo "   [skip] $(basename "$out")"; return; fi
  python3 - "$url" "$out" <<'PY'
import sys, urllib.request, shutil
url, out = sys.argv[1], sys.argv[2]
with urllib.request.urlopen(url, timeout=120) as r, open(out + ".part", "wb") as f:
    shutil.copyfileobj(r, f, 1 << 20)
import os
os.replace(out + ".part", out)
print("   [get ] %-52s %8.1f MB" % (out.rsplit('/', 1)[-1], os.path.getsize(out) / 1048576))
PY
}

echo "== 1/4 Kotlin 编译器与依赖"
dl "$M/org/jetbrains/kotlin/kotlin-compiler-embeddable/$KC/kotlin-compiler-embeddable-$KC.jar" "$T/libs/kotlin-compiler-embeddable.jar"
dl "$M/org/jetbrains/kotlin/kotlin-stdlib/$KC/kotlin-stdlib-$KC.jar"               "$T/libs/kotlin-stdlib.jar"
dl "$M/org/jetbrains/kotlin/kotlin-serialization-compiler-plugin-embeddable/$KC/kotlin-serialization-compiler-plugin-embeddable-$KC.jar" "$T/libs/serialization-plugin.jar"
dl "$M/org/jetbrains/kotlin/kotlin-script-runtime/$KC/kotlin-script-runtime-$KC.jar" "$T/libs/kotlin-script-runtime.jar" || true
dl "$M/org/jetbrains/kotlin/kotlin-reflect/1.9.24/kotlin-reflect-1.9.24.jar" "$T/libs/kotlin-reflect.jar" || true
dl "$M/org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar" "$T/libs/trove4j.jar"
dl "$M/org/jetbrains/annotations/24.0.1/annotations-24.0.1.jar" "$T/libs/jetbrains-annotations.jar"

echo "== 2/4 运行期依赖"
dl "$M/org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/1.6.3/kotlinx-serialization-json-jvm-1.6.3.jar" "$T/libs/kotlinx-serialization-json.jar"
dl "$M/org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/1.6.3/kotlinx-serialization-core-jvm-1.6.3.jar" "$T/libs/kotlinx-serialization-core.jar"
dl "$M/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.8.1/kotlinx-coroutines-core-jvm-1.8.1.jar"       "$T/libs/kotlinx-coroutines-core.jar"
dl "$M/com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.jar"                                                "$T/libs/okhttp.jar"
dl "$M/com/squareup/okio/okio-jvm/3.6.0/okio-jvm-3.6.0.jar"                                                 "$T/libs/okio.jar"
dl "$M/org/bouncycastle/bcprov-jdk18on/1.78.1/bcprov-jdk18on-1.78.1.jar"                                    "$T/libs/bcprov.jar"

echo "== 3/4 android.jar"
if [ -s "$T/android.jar" ]; then
  echo "   [skip] android.jar"
else
  ZIP="$T/_dl/platform-34.zip"
  dl "https://dl.google.com/android/repository/platform-34-ext7_r03.zip" "$ZIP"
  unzip -o -j "$ZIP" "*/android.jar" -d "$T" >/dev/null
  echo "   [ok  ] android.jar $(du -h "$T/android.jar" | cut -f1)"
fi

echo "== 4/4 校验"
ls -la "$T/libs" | sed -n '2,40p'
java -version 2>&1 | head -1
echo "完成：$T"
