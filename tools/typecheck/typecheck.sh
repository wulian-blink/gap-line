#!/usr/bin/env bash
# 本机（无 Android SDK）类型检查 + 规则引擎单元测试。
#
# 原理：用 kotlinc 直接编译，classpath 用「android.jar + 从 AAR 里抽出来的 classes.jar」，
# 再挂上 compose / serialization 两个编译器插件；R 用 tools/typecheck/R.kt 的桩。
# 这样能查出 90% 的编译错误（API 用错、参数不匹配、少 import），
# 查不到的只有：资源引用是否正确（aapt2 的事）、Manifest 合并、dex/打包。
#
# 用法：
#   tools/typecheck/typecheck.sh          # 首次会下载依赖（约 200MB，缓存在 $CACHE）
#   CACHE=/tmp/tc tools/typecheck/typecheck.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CACHE="${CACHE:-$HOME/.cache/gaokao-typecheck}"
MIRROR_PUBLIC="https://maven.aliyun.com/repository/public"
MIRROR_GOOGLE="https://maven.aliyun.com/repository/google"

mkdir -p "$CACHE/libs" "$CACHE/aar"

need() { command -v "$1" >/dev/null 2>&1 || { echo "缺少依赖：$1（需要 node 与 python3）"; exit 1; }; }
need node; need python3; need java

# ---------- 1. 编译器本体 ----------
fetch() { # url dest
  if [ -f "$2" ]; then return 0; fi
  echo "下载 $(basename "$2") ..."
  node -e '
    const fs=require("fs");
    (async()=>{
      const r=await fetch(process.argv[1]);
      if(!r.ok){console.error("HTTP",r.status);process.exit(1);}
      fs.writeFileSync(process.argv[2],Buffer.from(await r.arrayBuffer()));
    })();
  ' "$1" "$2"
}

fetch "$MIRROR_PUBLIC/org/jetbrains/kotlin/kotlin-compiler/2.0.20/kotlin-compiler-2.0.20.jar" "$CACHE/kotlin-compiler.jar"
fetch "$MIRROR_PUBLIC/org/jetbrains/kotlin/kotlin-stdlib/2.0.20/kotlin-stdlib-2.0.20.jar" "$CACHE/libs-android-stdlib.jar"
fetch "$MIRROR_PUBLIC/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.8.0/kotlinx-coroutines-core-jvm-1.8.0.jar" "$CACHE/coroutines-core.jar"
fetch "$MIRROR_PUBLIC/org/jetbrains/kotlin/kotlin-reflect/2.0.20/kotlin-reflect-2.0.20.jar" "$CACHE/reflect.jar"
fetch "$MIRROR_PUBLIC/org/jetbrains/kotlin/kotlin-script-runtime/2.0.20/kotlin-script-runtime-2.0.20.jar" "$CACHE/script-runtime.jar"
fetch "$MIRROR_PUBLIC/org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar" "$CACHE/trove4j.jar"
fetch "$MIRROR_PUBLIC/org/jetbrains/annotations/24.1.0/annotations-24.1.0.jar" "$CACHE/annotations.jar"
fetch "$MIRROR_PUBLIC/org/jetbrains/kotlin/kotlin-compose-compiler-plugin/2.0.20/kotlin-compose-compiler-plugin-2.0.20.jar" "$CACHE/aar/plugin-compose.jar"
fetch "$MIRROR_PUBLIC/org/jetbrains/kotlin/kotlin-serialization-compiler-plugin/2.0.20/kotlin-serialization-compiler-plugin-2.0.20.jar" "$CACHE/aar/plugin-serialization.jar"

# ---------- 2. android.jar ----------
if [ ! -f "$CACHE/android.jar" ]; then
  fetch "https://dl.google.com/android/repository/platform-34-ext7_r03.zip" "$CACHE/platform-34.zip"
  python3 - "$CACHE" <<'PY'
import sys, zipfile, shutil, os
cache = sys.argv[1]
with zipfile.ZipFile(os.path.join(cache, "platform-34.zip")) as z:
    for name in z.namelist():
        if name.endswith("/android.jar"):
            with z.open(name) as src, open(os.path.join(cache, "android.jar"), "wb") as dst:
                shutil.copyfileobj(src, dst)
            break
PY
fi

# ---------- 3. AndroidX / Compose AAR ----------
AARS=(
  "androidx/core/core-ktx/1.13.1/core-ktx-1.13.1.aar"
  "androidx/core/core/1.13.1/core-1.13.1.aar"
  "androidx/activity/activity-compose/1.9.2/activity-compose-1.9.2.aar"
  "androidx/activity/activity/1.9.2/activity-1.9.2.aar"
  "androidx/lifecycle/lifecycle-runtime-ktx-android/2.8.6/lifecycle-runtime-ktx-android-2.8.6.aar"
  "androidx/lifecycle/lifecycle-runtime-android/2.8.6/lifecycle-runtime-android-2.8.6.aar"
  "androidx/lifecycle/lifecycle-runtime-compose-android/2.8.6/lifecycle-runtime-compose-android-2.8.6.aar"
  "androidx/lifecycle/lifecycle-viewmodel-compose-android/2.8.6/lifecycle-viewmodel-compose-android-2.8.6.aar"
  "androidx/lifecycle/lifecycle-viewmodel-android/2.8.6/lifecycle-viewmodel-android-2.8.6.aar"
  "androidx/datastore/datastore-preferences-android/1.1.1/datastore-preferences-android-1.1.1.aar"
  "androidx/datastore/datastore-android/1.1.1/datastore-android-1.1.1.aar"
  "androidx/datastore/datastore-core-android/1.1.1/datastore-core-android-1.1.1.aar"
  "androidx/savedstate/savedstate/1.2.1/savedstate-1.2.1.aar"
  "androidx/compose/ui/ui-android/1.7.2/ui-android-1.7.2.aar"
  "androidx/compose/ui/ui-graphics-android/1.7.2/ui-graphics-android-1.7.2.aar"
  "androidx/compose/ui/ui-tooling-preview-android/1.7.2/ui-tooling-preview-android-1.7.2.aar"
  "androidx/compose/ui/ui-text-android/1.7.2/ui-text-android-1.7.2.aar"
  "androidx/compose/ui/ui-unit-android/1.7.2/ui-unit-android-1.7.2.aar"
  "androidx/compose/ui/ui-geometry-android/1.7.2/ui-geometry-android-1.7.2.aar"
  "androidx/compose/ui/ui-util-android/1.7.2/ui-util-android-1.7.2.aar"
  "androidx/compose/foundation/foundation-android/1.7.2/foundation-android-1.7.2.aar"
  "androidx/compose/foundation/foundation-layout-android/1.7.2/foundation-layout-android-1.7.2.aar"
  "androidx/compose/animation/animation-android/1.7.2/animation-android-1.7.2.aar"
  "androidx/compose/animation/animation-core-android/1.7.2/animation-core-android-1.7.2.aar"
  "androidx/compose/material3/material3-android/1.3.0/material3-android-1.3.0.aar"
  "androidx/compose/material/material-icons-extended-android/1.7.2/material-icons-extended-android-1.7.2.aar"
  "androidx/compose/material/material-icons-core-android/1.7.2/material-icons-core-android-1.7.2.aar"
  "androidx/compose/runtime/runtime-android/1.7.2/runtime-android-1.7.2.aar"
  "androidx/compose/runtime/runtime-saveable-android/1.7.2/runtime-saveable-android-1.7.2.aar"
)
for rel in "${AARS[@]}"; do
  fetch "$MIRROR_GOOGLE/$rel" "$CACHE/aar/$(basename "$rel")"
done

# 非 AAR 的 jar（KMP 产出的 jvm 变体）
JARS=(
  "androidx/annotation/annotation-jvm/1.8.0/annotation-jvm-1.8.0.jar"
  "androidx/collection/collection-jvm/1.4.4/collection-jvm-1.4.4.jar"
  "androidx/lifecycle/lifecycle-common-jvm/2.8.6/lifecycle-common-jvm-2.8.6.jar"
  "androidx/datastore/datastore-preferences-core-jvm/1.1.1/datastore-preferences-core-jvm-1.1.1.jar"
)
for rel in "${JARS[@]}"; do
  fetch "$MIRROR_GOOGLE/$rel" "$CACHE/aar/$(basename "$rel")"
done
fetch "$MIRROR_PUBLIC/org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/1.7.3/kotlinx-serialization-json-jvm-1.7.3.jar" "$CACHE/aar/serialization-json.jar"
fetch "$MIRROR_PUBLIC/org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/1.7.3/kotlinx-serialization-core-jvm-1.7.3.jar" "$CACHE/aar/serialization-core.jar"
fetch "$MIRROR_PUBLIC/org/jetbrains/kotlinx/kotlinx-coroutines-android/1.8.1/kotlinx-coroutines-android-1.8.1.jar" "$CACHE/aar/coroutines-android.jar"

# ---------- 4. AAR -> classes.jar ----------
python3 - "$CACHE" <<'PY'
import sys, os, zipfile, glob, shutil
cache = sys.argv[1]
libs = os.path.join(cache, "libs")
os.makedirs(libs, exist_ok=True)
for f in glob.glob(os.path.join(cache, "aar", "*")):
    base = os.path.basename(f)
    if base.endswith(".jar"):
        shutil.copy(f, os.path.join(libs, base))
    elif base.endswith(".aar"):
        target = os.path.join(libs, base[:-4] + ".jar")
        if os.path.exists(target):
            continue
        with zipfile.ZipFile(f) as z:
            if "classes.jar" in z.namelist():
                with z.open("classes.jar") as src, open(target, "wb") as dst:
                    shutil.copyfileobj(src, dst)
PY

COMPILER_CP="$CACHE/kotlin-compiler.jar:$CACHE/libs-android-stdlib.jar:$CACHE/coroutines-core.jar:$CACHE/reflect.jar:$CACHE/script-runtime.jar:$CACHE/trove4j.jar:$CACHE/annotations.jar"
LIBS_CP="$CACHE/android.jar:$CACHE/libs-android-stdlib.jar:$CACHE/coroutines-core.jar:$(ls "$CACHE"/libs/*.jar | tr '\n' ':')"
LIBS_CP="${LIBS_CP%:}"

kc() { java -Xmx2g -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler "$@"; }

# ---------- 5. core：编译 + 跑规则引擎断言 ----------
echo "==> [1/2] core 规则引擎"
rm -rf "$CACHE/out-core"; mkdir -p "$CACHE/out-core"
kc "$ROOT/core/src/main/kotlin/com/gaokao/score/core/" \
   "$ROOT/core/src/test/kotlin/com/gaokao/score/core/CoreSpec.kt" \
   "$ROOT/core/src/test/kotlin/com/gaokao/score/core/VerifyMain.kt" \
   -classpath "$CACHE/libs-android-stdlib.jar" -no-stdlib -no-reflect -jvm-target 17 \
   -d "$CACHE/out-core" 2>&1 | grep -v 'unable to find' || true
java -cp "$CACHE/out-core:$CACHE/libs-android-stdlib.jar" com.gaokao.score.core.VerifyMain

# ---------- 6. app：类型检查 ----------
echo "==> [2/2] app 类型检查（Compose + 小组件 + 数据层）"
rm -rf "$CACHE/out-app"; mkdir -p "$CACHE/out-app"
LOG="$CACHE/app-compile.log"
kc "$ROOT/app/src/main/kotlin" "$ROOT/tools/typecheck/R.kt" \
   -classpath "$LIBS_CP:$CACHE/out-core" \
   -Xplugin="$CACHE/aar/plugin-compose.jar" \
   -Xplugin="$CACHE/aar/plugin-serialization.jar" \
   -no-stdlib -no-reflect -jvm-target 17 \
   -d "$CACHE/out-app" 2>&1 | grep -v 'unable to find' > "$LOG" || true
ERRS=$(grep -c 'error:' "$LOG" || true)
if [ "$ERRS" != "0" ]; then
  grep 'error:' "$LOG" | head -40
  echo "类型检查失败：$ERRS 个错误"
  exit 1
fi
echo "app 类型检查通过，生成 $(find "$CACHE/out-app" -name '*.class' | wc -l) 个 class"
