#!/usr/bin/env bash
# 录入状态机 + DraftCoordinator 离线校验（与 CI JUnit 共用 EntryStateSpec）。
# 严格模式：kotlinc 退出码非 0 立即失败；classpath 精确列出（不吃缓存残留的旧 jar）。
set -euo pipefail
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../checklib/common.sh"
need_cache

OUT="$CACHE/out-entrycheck"
compile_strict "$OUT" \
  "$ROOT/core/src/main/kotlin/com/gaokao/score/core/" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/Models.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/Mappers.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/DataMigrations.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/AppDataValidator.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/BackupCodec.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/data/DataState.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/ui/entry/EntryDraftState.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/ui/entry/DraftCoordinator.kt" \
  "$ROOT/app/src/main/kotlin/com/gaokao/score/app/ui/entry/WheelSlots.kt" \
  "$ROOT/app/src/test/kotlin/com/gaokao/score/app/ui/entry/EntryStateSpec.kt" \
  "$ROOT/tools/entrycheck/EntryCheck.kt" \
  -classpath "$LIBS_CP" \
  -Xplugin="$CACHE/aar/plugin-serialization-$KOTLIN_VERSION.jar" \
  -no-stdlib -no-reflect -jvm-target 17

java -cp "$OUT:$LIBS_CP" com.gaokao.score.app.ui.entry.EntryCheck
