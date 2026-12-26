#!/usr/bin/env bash
# 数据层离线校验（迁移 / 导入 zip / 严格校验 / ScoreService），与 CI JUnit 共用 DataSpec。
set -euo pipefail
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../checklib/common.sh"
need_cache

OUT="$CACHE/out-datacheck"
compile_strict "$OUT" \
  "$ROOT/core/src/main/kotlin/com/gaokao/score/core/" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/Models.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/Mappers.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/DataMigrations.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/AppDataValidator.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/BackupCodec.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/DataState.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/ScoreService.kt" \
  "$ROOT/app/src/test/kotlin/com/gaokao/score/app/data/DataSpec.kt" \
  "$ROOT/tools/datacheck/DataCheck.kt" \
  -classpath "$LIBS_CP" \
  -Xplugin="$CACHE/aar/plugin-serialization-$KOTLIN_VERSION.jar" \
  -no-stdlib -no-reflect -jvm-target 17

java -cp "$OUT:$LIBS_CP" com.gaokao.score.app.data.DataCheck
