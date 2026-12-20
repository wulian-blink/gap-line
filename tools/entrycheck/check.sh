#!/usr/bin/env bash
# 录入状态机的离线校验（不需要 Gradle / Android SDK）。
# 断言本体在 app/src/test/.../EntryStateSpec.kt，和 CI 里的 JUnit 用例共用同一份。
# 编译器缓存在 tools/typecheck 那一套里，第一次跑之前先跑一次 tools/typecheck/run.sh 最省事。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CACHE="${CACHE:-$HOME/.cache/gaokao-typecheck}"
OUT="${OUT:-$CACHE/out-entrycheck}"

KOTLIN_VERSION="2.5.0"
COROUTINES_VERSION="1.11.0"
COMPILER_CP="$CACHE/kotlin-compiler-$KOTLIN_VERSION.jar:$CACHE/kotlin-stdlib-$KOTLIN_VERSION.jar:$CACHE/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar:$CACHE/kotlin-reflect-$KOTLIN_VERSION.jar:$CACHE/kotlin-script-runtime-$KOTLIN_VERSION.jar:$CACHE/trove4j.jar:$CACHE/annotations.jar"
LIBS_CP="$CACHE/android-37.1.jar:$CACHE/kotlin-stdlib-$KOTLIN_VERSION.jar:$CACHE/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar:$(ls "$CACHE"/libs/*.jar | tr '\n' ':')"
LIBS_CP="${LIBS_CP%:}"

kc() { java -Xmx2g -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler "$@"; }

rm -rf "$OUT"; mkdir -p "$OUT"
kc "$ROOT/core/src/main/kotlin/com/gaokao/score/core/" \
   "$ROOT/app/src/main/kotlin/com/gaokao/score/app/ui/entry/EntryDraftState.kt" \
   "$ROOT/app/src/main/kotlin/com/gaokao/score/app/ui/entry/WheelSlots.kt" \
   "$ROOT/app/src/test/kotlin/com/gaokao/score/app/ui/entry/EntryStateSpec.kt" \
   "$ROOT/tools/entrycheck/EntryCheck.kt" \
   -classpath "$LIBS_CP" -no-stdlib -no-reflect -jvm-target 17 \
   -d "$OUT" 2>&1 | grep -v 'unable to find' || true

java -cp "$OUT:$LIBS_CP" com.gaokao.score.app.ui.entry.EntryCheck
