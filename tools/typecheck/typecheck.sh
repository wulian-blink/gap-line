#!/usr/bin/env bash
# 本机（无 Android SDK）资源自检 + 核心断言 + 全量 app 类型检查。
#
# 依赖版本不再写死在脚本里：由 tools/typecheck/resolve_versions.py 统一读取
# gradle/libs.versions.toml 与 Compose BOM POM 解析，和 CI 构建保持同源。
#
# 注意：只由 tools/typecheck/run.sh 加 flock 调用；直接单独调用时请自行确保无并发。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CACHE="${CACHE:-$HOME/.cache/gaokao-typecheck}"
MAVEN_GOOGLE=("https://dl.google.com/dl/android/maven2" "https://maven.aliyun.com/repository/google")
MAVEN_CENTRAL=("https://repo1.maven.org/maven2" "https://maven.aliyun.com/repository/public")

mkdir -p "$CACHE/libs" "$CACHE/aar" "$CACHE/poms"

need() { command -v "$1" >/dev/null 2>&1 || { echo "缺少依赖：$1（需要 node 与 python3）" >&2; exit 1; }; }
need node; need python3; need java

fetch() {
  local dest="$1" rel="$2"; shift 2
  if [ -f "$dest" ] && [ -s "$dest" ]; then return 0; fi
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

# ---------- 1. 解析版本与依赖坐标 ----------
python3 "$ROOT/tools/typecheck/resolve_versions.py" "$ROOT" "$CACHE" > "$CACHE/resolved-versions.json"
KOTLIN_VERSION="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["kotlin"])' "$CACHE/resolved-versions.json")"
COROUTINES_VERSION="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["coroutines"])' "$CACHE/resolved-versions.json")"
ANDROID_PLATFORM="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["android_platform"])' "$CACHE/resolved-versions.json")"
export KOTLIN_VERSION COROUTINES_VERSION

printf '%s' "$KOTLIN_VERSION" > "$CACHE/kotlin-compiler-version.txt"
printf '%s' "$COROUTINES_VERSION" > "$CACHE/coroutines-version.txt"

# ---------- 2. 编译器本体与插件 ----------
fetch "$CACHE/kotlin-compiler-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-compiler/$KOTLIN_VERSION/kotlin-compiler-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/kotlin-stdlib-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-stdlib/$KOTLIN_VERSION/kotlin-stdlib-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/kotlin-reflect-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-reflect/$KOTLIN_VERSION/kotlin-reflect-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/kotlin-script-runtime-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-script-runtime/$KOTLIN_VERSION/kotlin-script-runtime-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar" "org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/$COROUTINES_VERSION/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/trove4j.jar" "org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/annotations.jar" "org/jetbrains/annotations/24.1.0/annotations-24.1.0.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/aar/plugin-compose-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-compose-compiler-plugin/$KOTLIN_VERSION/kotlin-compose-compiler-plugin-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/aar/plugin-serialization-$KOTLIN_VERSION.jar" "org/jetbrains/kotlin/kotlin-serialization-compiler-plugin/$KOTLIN_VERSION/kotlin-serialization-compiler-plugin-$KOTLIN_VERSION.jar" "${MAVEN_CENTRAL[@]}"

# ---------- 3. android.jar ----------
ANDROID_JAR="$CACHE/android-$ANDROID_PLATFORM.jar"
if [ ! -f "$ANDROID_JAR" ]; then
  fetch "$CACHE/platform-$ANDROID_PLATFORM.zip" "android/repository/platform-${ANDROID_PLATFORM}_r01.zip" "https://dl.google.com"
  python3 - "$CACHE" "$ANDROID_PLATFORM" "$ANDROID_JAR" <<'PY'
import sys, zipfile, shutil, os
cache, plat, out = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(os.path.join(cache, "platform-%s.zip" % plat)) as z:
    for name in z.namelist():
        if name.endswith("/android.jar"):
            with z.open(name) as src, open(out, "wb") as dst:
                shutil.copyfileobj(src, dst)
            break
PY
fi
# 供纯 JVM 单测加载 Compose Snapshot 类符号使用（android.jar 必须放在 classpath 最后）
printf '%s' "$ANDROID_PLATFORM" > "$CACHE/android-platform.txt"

# ---------- 4. AAR / JAR 下载与解包（只按本轮解析清单生成 classpath） ----------
mapfile -t AARS < <(python3 -c 'import json,sys; [print(x) for x in json.load(open(sys.argv[1]))["aar"]]' "$CACHE/resolved-versions.json")
mapfile -t JARS < <(python3 -c 'import json,sys; [print(x) for x in json.load(open(sys.argv[1]))["jar"]]' "$CACHE/resolved-versions.json")

for rel in "${AARS[@]}"; do
  fetch "$CACHE/aar/$(basename "$rel")" "$rel" "${MAVEN_GOOGLE[@]}"
done
for rel in "${JARS[@]}"; do
  fetch "$CACHE/aar/$(basename "$rel")" "$rel" "${MAVEN_GOOGLE[@]}" "${MAVEN_CENTRAL[@]}"
done

python3 - "$CACHE" <<'PY'
import sys, os, zipfile, glob
cache = sys.argv[1]
libs = os.path.join(cache, "libs")
os.makedirs(libs, exist_ok=True)
for f in glob.glob(os.path.join(cache, "aar", "*")):
    base = os.path.basename(f)
    if base.endswith(".jar") and not base.startswith("plugin-"):
        target = os.path.join(libs, base)
        if not os.path.exists(target):
            import shutil; shutil.copy(f, target)
    elif base.endswith(".aar"):
        target = os.path.join(libs, base[:-4] + ".jar")
        if os.path.exists(target):
            continue
        with zipfile.ZipFile(f) as z:
            if "classes.jar" in z.namelist():
                import shutil
                with z.open("classes.jar") as src, open(target, "wb") as dst:
                    shutil.copyfileobj(src, dst)
PY

# 严格生成 classpath 文件列表，并清掉 libs/ 下不属于本轮清单的旧 jar
python3 - "$CACHE" "$ANDROID_JAR" <<'PY'
import sys, json, os
cache, android_jar = sys.argv[1], sys.argv[2]
data = json.load(open(os.path.join(cache, "resolved-versions.json")))
names = set()
for rel in data["aar"]:
    b = os.path.basename(rel)
    names.add(b[:-4] + ".jar" if b.endswith(".aar") else b)
for rel in data["jar"]:
    names.add(os.path.basename(rel))

libs_dir = os.path.join(cache, "libs")
for fn in os.listdir(libs_dir):
    if fn.endswith(".jar") and fn not in names:
        os.remove(os.path.join(libs_dir, fn))

ordered = sorted(names)
lines = [os.path.join(libs_dir, n) for n in ordered]
with open(os.path.join(cache, "libs-classpath.txt"), "w") as f:
    f.write(":".join(lines))
PY

STDLIB_JAR="$CACHE/kotlin-stdlib-$KOTLIN_VERSION.jar"
COROUTINES_JAR="$CACHE/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar"
COMPILER_CP="$CACHE/kotlin-compiler-$KOTLIN_VERSION.jar:$STDLIB_JAR:$COROUTINES_JAR:$CACHE/kotlin-reflect-$KOTLIN_VERSION.jar:$CACHE/kotlin-script-runtime-$KOTLIN_VERSION.jar:$CACHE/trove4j.jar:$CACHE/annotations.jar"

LIBS_CP="$STDLIB_JAR:$COROUTINES_JAR:$(cat "$CACHE/libs-classpath.txt"):$ANDROID_JAR"

kc() { java -Xmx2g -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler "$@"; }

# 严格编译（退出码非 0 立即失败并打印完整日志）
compile_strict() {
  local out="$1"; shift
  rm -rf "$out"; mkdir -p "$out"
  local log="$out-compile.log"
  if ! kc -d "$out" "$@" >"$log" 2>&1; then
    echo "== kotlinc 编译失败 ==" >&2
    cat "$log" >&2
    exit 1
  fi
}

# ---------- 5. 资源自检 ----------
echo "==> [1/4] 资源与清单/R 桩自检"
python3 "$ROOT/tools/typecheck/rescheck.py" "$ROOT/app/src/main/res"

# ---------- 6. core 断言 ----------
echo "==> [2/4] core 规则引擎断言"
compile_strict "$CACHE/out-core" \
  "$ROOT/core/src/main/kotlin/com/gaokao/score/core/" \
  "$ROOT/core/src/test/kotlin/com/gaokao/score/core/CoreSpec.kt" \
  "$ROOT/core/src/test/kotlin/com/gaokao/score/core/VerifyMain.kt" \
  -classpath "$STDLIB_JAR" -no-stdlib -no-reflect -jvm-target 17
java -cp "$CACHE/out-core:$STDLIB_JAR" com.gaokao.score.core.VerifyMain

# ---------- 7. app 类型检查（严格 0 error，warning 也直接报错逼清理） ----------
echo "==> [3/4] app 类型检查（Compose + 小组件 + 数据层）"
rm -rf "$CACHE/out-app"; mkdir -p "$CACHE/out-app"
LOG="$CACHE/app-compile.log"
if ! kc "$ROOT/app/src/main/kotlin" "$ROOT/tools/typecheck/R.kt" \
   -classpath "$LIBS_CP:$CACHE/out-core" \
   -Xplugin="$CACHE/aar/plugin-compose-$KOTLIN_VERSION.jar" \
   -Xplugin="$CACHE/aar/plugin-serialization-$KOTLIN_VERSION.jar" \
   -no-stdlib -no-reflect -jvm-target 17 \
   -d "$CACHE/out-app" > "$LOG" 2>&1; then
  cat "$LOG" >&2
  echo "类型检查编译失败" >&2
  exit 1
fi
# 过滤掉无害的注解 jar 缺失噪音后，任何 Kotlin warning 都不放过
WARNS=$(grep 'warning:' "$LOG" | grep -v 'unable to find' || true)
if [ -n "$WARNS" ]; then
  echo "发现 Kotlin 编译警告（要求保持 0 warning）：" >&2
  echo "$WARNS" | head -30 >&2
  exit 1
fi
echo "app 类型检查通过，生成 $(find "$CACHE/out-app" -name '*.class' | wc -l) 个 class（0 warning）"

# ---------- 8. 类型检查单测源码（确保 CI 的 JUnit 壳与被测断言在本地也类型兼容） ----------
echo "==> [4/4] 单元测试源码类型检查（CoreSpec / EntryStateSpec / DataSpec）"
fetch "$CACHE/junit-4.13.2.jar" "junit/junit/4.13.2/junit-4.13.2.jar" "${MAVEN_CENTRAL[@]}"
fetch "$CACHE/hamcrest-core-1.3.jar" "org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar" "${MAVEN_CENTRAL[@]}"
compile_strict "$CACHE/out-app-tests" \
  "$ROOT/app/src/test/kotlin/com/gaokao/score/app/data/DataSpec.kt" \
  "$ROOT/app/src/test/kotlin/com/gaokao/score/app/data/DataSpecTest.kt" \
  "$ROOT/app/src/test/kotlin/com/gaokao/score/app/ui/entry/EntryStateSpec.kt" \
  "$ROOT/app/src/test/kotlin/com/gaokao/score/app/ui/entry/EntryStateTest.kt" \
  -classpath "$LIBS_CP:$CACHE/out-app:$CACHE/out-core:$CACHE/junit-4.13.2.jar:$CACHE/hamcrest-core-1.3.jar" \
  -Xfriend-paths="$CACHE/out-app,$CACHE/out-core" \
  -Xplugin="$CACHE/aar/plugin-serialization-$KOTLIN_VERSION.jar" \
  -no-stdlib -no-reflect -jvm-target 17
echo "单测源码类型检查通过"
