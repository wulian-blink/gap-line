#!/usr/bin/env bash
# 本机（无 Android SDK）类型检查 + 规则引擎单元测试。
#
# 原理：用 kotlinc 直接编译，classpath 用「android.jar + 从 AAR 里抽出来的 classes.jar」，
# 再挂上 compose / serialization 两个编译器插件；R 用 tools/typecheck/R.kt 的桩。
# 这样能查出 90% 的编译错误（API 用错、参数不匹配、少 import）。
# 资源这一层另外用 tools/typecheck/rescheck.py 兜住「重复声明 / 悬空引用」两类，
# 剩下的 Manifest 合并、aapt2 真编译、dex/打包仍只能由 CI 发现。
#
# 用法：
#   tools/typecheck/typecheck.sh          # 首次会下载依赖（约 200MB，缓存在 $CACHE）
#   CACHE=/tmp/tc tools/typecheck/typecheck.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CACHE="${CACHE:-$HOME/.cache/gaokao-typecheck}"
# 官方源优先：新版本（compose 1.13.x、core 1.19.x 这类）在镜像上常滞后几天，镜像只作兜底。
MAVEN_GOOGLE=("https://dl.google.com/dl/android/maven2" "https://maven.aliyun.com/repository/google")
MAVEN_CENTRAL=("https://repo1.maven.org/maven2" "https://maven.aliyun.com/repository/public")

mkdir -p "$CACHE/libs" "$CACHE/aar"

need() { command -v "$1" >/dev/null 2>&1 || { echo "缺少依赖：$1（需要 node 与 python3）"; exit 1; }; }
need node; need python3; need java

# ---------- 1. 下载器 ----------
# fetch <dest> <相对路径> <镜像基址...>
fetch() {
  local dest="$1" rel="$2"; shift 2
  if [ -f "$dest" ]; then return 0; fi
  local base
  for base in "$@"; do
    if node -e '
      const fs=require("fs");
      (async()=>{
        const [url,out]=process.argv.slice(1);
        try{
          const r=await fetch(url);
          if(!r.ok){process.exit(1);}
          fs.writeFileSync(out+".part",Buffer.from(await r.arrayBuffer()));
          fs.renameSync(out+".part",out);
        }catch(e){process.exit(1);}
      })();
    ' "$base/$rel" "$dest" 2>/dev/null; then
      return 0
    fi
  done
  echo "下载失败：$rel" >&2
  return 1
}

# ---------- 2. 编译器本体 ----------
# 缓存文件名一律带版本号：升级 Kotlin 后如果复用旧的 kotlin-compiler.jar，
# 会出现"module was compiled with an incompatible version of Kotlin"这种假失败。
KOTLIN_VERSION="2.5.0"
COROUTINES_VERSION="1.11.0"
fetch "$CACHE/kotlin-compiler-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-compiler/$KOTLIN_VERSION/kotlin-compiler-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/kotlin-stdlib-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-stdlib/$KOTLIN_VERSION/kotlin-stdlib-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/kotlin-reflect-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-reflect/$KOTLIN_VERSION/kotlin-reflect-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/kotlin-script-runtime-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-script-runtime/$KOTLIN_VERSION/kotlin-script-runtime-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar" "org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/$COROUTINES_VERSION/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/trove4j.jar" "org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/annotations.jar" "org/jetbrains/annotations/24.1.0/annotations-24.1.0.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/aar/plugin-compose-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-compose-compiler-plugin/$KOTLIN_VERSION/kotlin-compose-compiler-plugin-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/aar/plugin-serialization-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-serialization-compiler-plugin/$KOTLIN_VERSION/kotlin-serialization-compiler-plugin-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"

# ---------- 3. android.jar（跟着 compileSdk 走：37.1 -> platforms;android-37.1） ----------
# 文件名带版本：换 compileSdk 时不能复用旧的 android.jar（否则类型检查会对着旧 API 通过）
ANDROID_JAR="$CACHE/android-37.1.jar"
if [ ! -f "$ANDROID_JAR" ]; then
  fetch "$CACHE/platform-37.1.zip" "android/repository/platform-37.1_r01.zip" "https://dl.google.com"
  python3 - "$CACHE" "$ANDROID_JAR" <<'PY'
import sys, zipfile, shutil, os
cache, out = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(os.path.join(cache, "platform-37.1.zip")) as z:
    for name in z.namelist():
        if name.endswith("/android.jar"):
            with z.open(name) as src, open(out, "wb") as dst:
                shutil.copyfileobj(src, dst)
            break
PY
fi

# ---------- 4. AndroidX / Compose AAR（版本必须和 gradle/libs.versions.toml 对齐） ----------
AARS=(
  "androidx/core/core-ktx/1.19.1/core-ktx-1.19.1.aar"
  "androidx/core/core/1.19.1/core-1.19.1.aar"
  "androidx/activity/activity-compose/1.13.0/activity-compose-1.13.0.aar"
  "androidx/activity/activity/1.13.0/activity-1.13.0.aar"
  "androidx/lifecycle/lifecycle-runtime-ktx-android/2.11.1/lifecycle-runtime-ktx-android-2.11.1.aar"
  "androidx/lifecycle/lifecycle-runtime-android/2.11.1/lifecycle-runtime-android-2.11.1.aar"
  "androidx/lifecycle/lifecycle-runtime-compose-android/2.11.1/lifecycle-runtime-compose-android-2.11.1.aar"
  "androidx/lifecycle/lifecycle-viewmodel-compose-android/2.11.1/lifecycle-viewmodel-compose-android-2.11.1.aar"
  "androidx/lifecycle/lifecycle-viewmodel-android/2.11.1/lifecycle-viewmodel-android-2.11.1.aar"
  "androidx/datastore/datastore-preferences-android/1.3.0/datastore-preferences-android-1.3.0.aar"
  "androidx/datastore/datastore-android/1.3.0/datastore-android-1.3.0.aar"
  "androidx/datastore/datastore-core-android/1.3.0/datastore-core-android-1.3.0.aar"
  # savedstate 1.5 是 KMP 工程：根坐标的 aar 里**没有 classes.jar**（只有 manifest 和
  # license），真正带 class 的是 -android 变体。以前写的是根坐标，等于什么都没解出来，
  # 只是恰好复用了上一版依赖残留的 savedstate-1.2.1.jar 才"看起来能过"。
  "androidx/savedstate/savedstate-android/1.5.0/savedstate-android-1.5.0.aar"
  # activity 1.13 的 ComponentActivity 实现了 NavigationEventDispatcherOwner，
  # 少了这个 AAR 会报"cannot access androidx.navigationevent.*"
  "androidx/navigationevent/navigationevent-android/1.2.0/navigationevent-android-1.2.0.aar"
  "androidx/core/core-viewtree/1.0.0/core-viewtree-1.0.0.aar"
  "androidx/tracing/tracing/1.0.0/tracing-1.0.0.aar"
  "androidx/compose/ui/ui-android/1.13.1/ui-android-1.13.1.aar"
  "androidx/compose/ui/ui-graphics-android/1.13.1/ui-graphics-android-1.13.1.aar"
  "androidx/compose/ui/ui-tooling-preview-android/1.13.1/ui-tooling-preview-android-1.13.1.aar"
  "androidx/compose/ui/ui-text-android/1.13.1/ui-text-android-1.13.1.aar"
  "androidx/compose/ui/ui-unit-android/1.13.1/ui-unit-android-1.13.1.aar"
  "androidx/compose/ui/ui-geometry-android/1.13.1/ui-geometry-android-1.13.1.aar"
  "androidx/compose/ui/ui-util-android/1.13.1/ui-util-android-1.13.1.aar"
  "androidx/compose/foundation/foundation-android/1.13.1/foundation-android-1.13.1.aar"
  "androidx/compose/foundation/foundation-layout-android/1.13.1/foundation-layout-android-1.13.1.aar"
  "androidx/compose/animation/animation-android/1.13.1/animation-android-1.13.1.aar"
  "androidx/compose/animation/animation-core-android/1.13.1/animation-core-android-1.13.1.aar"
  "androidx/compose/material3/material3-android/1.5.0/material3-android-1.5.0.aar"
  "androidx/compose/material/material-icons-extended-android/1.7.8/material-icons-extended-android-1.7.8.aar"
  "androidx/compose/material/material-icons-core-android/1.7.8/material-icons-core-android-1.7.8.aar"
  "androidx/compose/runtime/runtime-android/1.13.1/runtime-android-1.13.1.aar"
  "androidx/compose/runtime/runtime-saveable-android/1.13.1/runtime-saveable-android-1.13.1.aar"
)
for rel in "${AARS[@]}"; do
  fetch "$CACHE/aar/$(basename "$rel")" "$rel" "${MAVEN_GOOGLE[@]}"
done

# 非 AAR 的 jar（KMP 产出的 jvm 变体）
JARS=(
  "androidx/annotation/annotation-jvm/1.11.0/annotation-jvm-1.11.0.jar"
  "androidx/collection/collection-jvm/1.7.0/collection-jvm-1.7.0.jar"
  "androidx/lifecycle/lifecycle-common-jvm/2.11.1/lifecycle-common-jvm-2.11.1.jar"
  "androidx/datastore/datastore-preferences-core-jvm/1.3.0/datastore-preferences-core-jvm-1.3.0.jar"
)
for rel in "${JARS[@]}"; do
  fetch "$CACHE/aar/$(basename "$rel")" "$rel" "${MAVEN_GOOGLE[@]}"
done
fetch "$CACHE/aar/serialization-json.jar" "org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/1.13.0/kotlinx-serialization-json-jvm-1.13.0.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/aar/serialization-core.jar" "org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/1.13.0/kotlinx-serialization-core-jvm-1.13.0.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/aar/coroutines-android.jar" "org/jetbrains/kotlinx/kotlinx-coroutines-android/1.11.0/kotlinx-coroutines-android-1.11.0.jar" "${MAVEN_CENTRAL[@]}"

# ---------- 5. AAR -> classes.jar ----------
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

STDLIB_JAR="$CACHE/kotlin-stdlib-$KOTLIN_VERSION.jar"
COROUTINES_JAR="$CACHE/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar"
COMPILER_CP="$CACHE/kotlin-compiler-$KOTLIN_VERSION.jar:$STDLIB_JAR:$COROUTINES_JAR:$CACHE/kotlin-reflect-$KOTLIN_VERSION.jar:$CACHE/kotlin-script-runtime-$KOTLIN_VERSION.jar:$CACHE/trove4j.jar:$CACHE/annotations.jar"

# ---------- 6. classpath 只由「本轮清单」拼，不用 ls 通配 ----------
# $CACHE/libs 是跨版本复用的，里面会残留旧版本（material3-android-1.3.0.jar、
# foundation-1.7.2.jar …）。以前这里是 ls libs/*.jar 全量拼接，而字典序把
# 1.3.0 排在 1.5.0 前面 —— 于是 material3 的 1.5 新 API（MotionScheme、
# MaterialExpressiveTheme）在类型检查里"不存在"，而 1.3 的老 API 却"存在"。
# 这是假红也是假绿：本机能过的东西 CI 可能过不了，反之亦然。
# 现在按 AARS/JARS 清单生成期望列表，顺手删掉残留的旧 jar。
# AAR 解出来叫 x.jar，原本就是 jar 的保持原名 —— 两种情况都要照顾到。
jar_name() {
  local b; b="$(basename "$1")"
  case "$b" in
    *.aar) printf '%s\n' "${b%.aar}.jar" ;;
    *) printf '%s\n' "$b" ;;
  esac
}
# 另外还有几个不走 AAR 清单、直接 fetch 进来的 jar（自定义文件名），也要一起算进来，
# 否则会被下面的清理当成残留删掉 —— 表现是 kotlinx.serialization 整片 unresolved。
EXTRA_JARS=("serialization-json.jar" "serialization-core.jar" "coroutines-android.jar")
EXPECTED_NAMES="$(
  {
    for rel in "${AARS[@]}" "${JARS[@]}"; do jar_name "$rel"; done
    printf '%s\n' "${EXTRA_JARS[@]}"
  } | sort -u
)"
for f in "$CACHE"/libs/*.jar; do
  [ -e "$f" ] || continue
  if ! printf '%s\n' "$EXPECTED_NAMES" | grep -qxF "$(basename "$f")"; then
    rm -f -- "$f"
  fi
done
LIBS_CP="$ANDROID_JAR:$STDLIB_JAR:$COROUTINES_JAR"
while IFS= read -r name; do
  [ -n "$name" ] || continue
  LIBS_CP="$LIBS_CP:$CACHE/libs/$name"
done <<< "$EXPECTED_NAMES"

kc() { java -Xmx2g -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler "$@"; }

# ---------- 7. 资源自检（零依赖，先跑：它最便宜，报错也最好懂） ----------
echo "==> [1/3] 资源自检（重复声明 / 悬空引用）"
python3 "$ROOT/tools/typecheck/rescheck.py" "$ROOT/app/src/main/res"

# ---------- 8. core：编译 + 跑规则引擎断言 ----------
echo "==> [2/3] core 规则引擎"
rm -rf "$CACHE/out-core"; mkdir -p "$CACHE/out-core"
kc "$ROOT/core/src/main/kotlin/com/gaokao/score/core/" \
   "$ROOT/core/src/test/kotlin/com/gaokao/score/core/CoreSpec.kt" \
   "$ROOT/core/src/test/kotlin/com/gaokao/score/core/VerifyMain.kt" \
   -classpath "$STDLIB_JAR" -no-stdlib -no-reflect -jvm-target 17 \
   -d "$CACHE/out-core" 2>&1 | grep -v 'unable to find' || true
java -cp "$CACHE/out-core:$STDLIB_JAR" com.gaokao.score.core.VerifyMain

# ---------- 9. app：类型检查 ----------
echo "==> [3/3] app 类型检查（Compose + 小组件 + 数据层）"
rm -rf "$CACHE/out-app"; mkdir -p "$CACHE/out-app"
LOG="$CACHE/app-compile.log"
kc "$ROOT/app/src/main/kotlin" "$ROOT/tools/typecheck/R.kt" \
   -classpath "$LIBS_CP:$CACHE/out-core" \
   -Xplugin="$CACHE/aar/plugin-compose-$KOTLIN_VERSION.jar" \
   -Xplugin="$CACHE/aar/plugin-serialization-$KOTLIN_VERSION.jar" \
   -no-stdlib -no-reflect -jvm-target 17 \
   -d "$CACHE/out-app" 2>&1 | grep -v 'unable to find' > "$LOG" || true
ERRS=$(grep -c 'error:' "$LOG" || true)
if [ "$ERRS" != "0" ]; then
  grep 'error:' "$LOG" | head -40
  echo "类型检查失败：$ERRS 个错误"
  exit 1
fi
WARNS=$(grep -c 'warning:' "$LOG" || true)
echo "app 类型检查通过，生成 $(find "$CACHE/out-app" -name '*.class' | wc -l) 个 class（warning $WARNS 条）"
if [ "$WARNS" != "0" ]; then
  grep 'warning:' "$LOG" | sed 's#^$ROOT/##' | head -40
fi
