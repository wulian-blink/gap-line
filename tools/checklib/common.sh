#!/usr/bin/env bash
# 共享的本机 kotlinc 调用辅助：严格检查编译器退出码（绝不 `|| true` 吞掉失败），
# 精确 classpath（只吃 typecheck.sh 的期望清单文件，避免旧 jar 污染）。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CACHE="${CACHE:-$HOME/.cache/gaokao-typecheck}"
export ROOT CACHE

need_cache() {
  if [ ! -f "$CACHE/libs-classpath.txt" ] || [ ! -f "$CACHE/kotlin-compiler-version.txt" ]; then
    echo "本地编译器/依赖缓存尚未初始化，请先运行 tools/typecheck/run.sh" >&2
    exit 1
  fi
  KOTLIN_VERSION="$(cat "$CACHE/kotlin-compiler-version.txt")"
  COROUTINES_VERSION="$(cat "$CACHE/coroutines-version.txt")"
  STDLIB_JAR="$CACHE/kotlin-stdlib-$KOTLIN_VERSION.jar"
  COROUTINES_JAR="$CACHE/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar"
  COMPILER_CP="$CACHE/kotlin-compiler-$KOTLIN_VERSION.jar:$STDLIB_JAR:$COROUTINES_JAR:$CACHE/kotlin-reflect-$KOTLIN_VERSION.jar:$CACHE/kotlin-script-runtime-$KOTLIN_VERSION.jar:$CACHE/trove4j.jar:$CACHE/annotations.jar"
  # 注意 android.jar 必须放在最后：它内含 coroutines 的类桩，放在前面会覆盖真正的 coroutines jar。
  LIBS_CP="$STDLIB_JAR:$COROUTINES_JAR:$(cat "$CACHE/libs-classpath.txt"):$CACHE/android-37.1.jar"
  export KOTLIN_VERSION STDLIB_JAR COROUTINES_JAR COMPILER_CP LIBS_CP
}

kc() { java -Xmx2g -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler "$@"; }

# 用法：run_kc <输出目录> <源码/目录...>（额外参数通过环境数组不好传，改用 -classpath 之前的内容）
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
