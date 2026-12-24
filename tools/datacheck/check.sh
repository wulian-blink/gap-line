#!/usr/bin/env bash
# 数据层离线校验（迁移 / 导入校验 / ScoreService 排序与日期）。
# 与 CI 里的 JUnit 用例共用 app/src/test/.../DataSpec.kt。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CACHE="${CACHE:-$HOME/.cache/gaokao-typecheck}"
OUT="${OUT:-$CACHE/out-datacheck}"

KOTLIN_VERSION="2.5.0"
COROUTINES_VERSION="1.11.0"
COMPILER_CP="$CACHE/kotlin-compiler-$KOTLIN_VERSION.jar:$CACHE/kotlin-stdlib-$KOTLIN_VERSION.jar:$CACHE/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar:$CACHE/kotlin-reflect-$KOTLIN_VERSION.jar:$CACHE/kotlin-script-runtime-$KOTLIN_VERSION.jar:$CACHE/trove4j.jar:$CACHE/annotations.jar"
LIBS_CP="$CACHE/android-37.1.jar:$CACHE/kotlin-stdlib-$KOTLIN_VERSION.jar:$CACHE/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar:$(ls "$CACHE"/libs/*.jar | tr '\n' ':')"
LIBS_CP="${LIBS_CP%:}"

kc() { java -Xmx2g -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler "$@"; }

rm -rf "$OUT"; mkdir -p "$OUT"
kc "$ROOT/core/src/main/kotlin/com/gaokao/score/core/" \
   "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/Models.kt" \
   "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/Mappers.kt" \
   "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/DataMigrations.kt" \
   "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/AppDataValidator.kt" \
   "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/ScoreService.kt" \
   "$ROOT/app/src/test/kotlin/com/gaokao/score/app/data/DataSpec.kt" \
   "$ROOT/tools/datacheck/DataCheck.kt" \
   -classpath "$LIBS_CP" \
   -Xplugin="$CACHE/aar/plugin-serialization-$KOTLIN_VERSION.jar" \
   -no-stdlib -no-reflect -jvm-target 17 \
   -d "$OUT" 2>&1 | grep -v 'unable to find' || true

java -cp "$OUT:$LIBS_CP" com.gaokao.score.app.data.DataCheck
